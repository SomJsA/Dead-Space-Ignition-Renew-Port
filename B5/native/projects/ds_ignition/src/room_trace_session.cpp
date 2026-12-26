#include "room_trace_session.h"
#include "XboxHistory.h"
#include "hosted_input.h"

#include <rex/app/app.h>

#include "room_frame_link.h"
#include "room_input_capture.h"
#include "room_trace_admission.h"
#include "room_trace_frontend.h"

#include "host_scene_bridge.h"
#if defined(HLEIG_GODOT_STATE_BRIDGE)
#include "hleig_hosted_room.h"
#include "trace_route_campaign.h"
#endif

#if defined(HLEIG_GODOT_STATE_BRIDGE)
#include "system_override_state.h"
#endif

#include <algorithm>
#include <atomic>
#include <bit>
#include <charconv>
#include <chrono>
#include <cmath>
#include <cstdio>
#include <cstdlib>
#include <fstream>
#include <iomanip>
#include <limits>
#include <memory>
#include <mutex>
#include <span>
#include <string_view>
#include <utility>
#include <vector>

#include <rex/kernel/title_runtime.h>
#include <rex/kernel/object/notification_broadcaster.h>
#include <rex/logging/log_category.h>
#include <rex/platform.h>
#include <rex/ppc/hook.h>
#include <rex/xam/input.h>

#if REX_PLATFORM_ANDROID
#include <android/log.h>
#endif

REX_EXTERN(__imp__sub_824AA050);
REX_EXTERN(__imp__sub_824C19C8);
REX_EXTERN(__imp__sub_8247C7E0);
REX_EXTERN(__imp__sub_824505F0);
REX_EXTERN(__imp__sub_82459068);
REX_EXTERN(__imp__sub_8245CA38);
REX_EXTERN(__imp__sub_82126F08);
REX_EXTERN(__imp__sub_82110A18);
REX_EXTERN(__imp__sub_824B5DA8);
REX_EXTERN(__imp__XamUserGetXUID);
REX_EXTERN(__imp__sub_82453568);
REX_EXTERN(__imp__sub_8246E8A0);
REX_EXTERN(__imp__sub_82466100);
REX_EXTERN(__imp__sub_82465E18);
REX_EXTERN(__imp__sub_8240C840);
REX_EXTERN(__imp__sub_8211DEF8);
REX_EXTERN(__imp__sub_8211DE18);
#if REX_PLATFORM_ANDROID || REX_PLATFORM_WIN32 || defined(HLEIG_PORTABLE_HOSTED_TITLE)
REX_EXTERN(sub_8246C370);
REX_EXTERN(sub_8246C680);
REX_EXTERN(sub_82485050);
#endif
#if !REX_PLATFORM_ANDROID
REX_EXTERN(__imp__sub_82481618);
REX_EXTERN(__imp__sub_8247F4A8);
REX_EXTERN(__imp__sub_8246C680);
REX_EXTERN(__imp__sub_82485050);
#endif

namespace ds_ignition::room {
namespace story_b4 { void BoardReady(std::string_view course); }
namespace {
using Address = std::uint32_t;

constexpr auto kHardwareBoardUpdateCaller = 0x824A061Cu;
constexpr auto kReceiverActivationTimeCaller = 0x82463728u;
constexpr auto kBeamModelCollisionCaller = 0x82464DE4u;
constexpr auto kModelAnimationAdvance = 0x82453568u;
constexpr auto kModelAnimationPlaying = 0x82453370u;
constexpr auto kLoopForever = 0x7FFFFFFFu;

enum class RoomInput { Original, Mapped, Waiting };

std::optional<Address> TryReadWord(const rex::kernel::GuestMemory& memory, Address address) {
  std::array<std::uint8_t, 4> bytes{};
  if (!memory.CopyFrom(address, std::as_writable_bytes(std::span(bytes)))) return std::nullopt;
  return Address{bytes[0]} << 24 | Address{bytes[1]} << 16 | Address{bytes[2]} << 8 | bytes[3];
}

Address ReadWord(const rex::kernel::GuestMemory& memory, Address address) {
  return TryReadWord(memory, address).value_or(0);
}

#if REX_PLATFORM_ANDROID || REX_PLATFORM_WIN32 || defined(HLEIG_PORTABLE_HOSTED_TITLE)
constexpr Address kGameplayManager = 0x8267CD48;
constexpr Address kTraceSceneType = 0x820E7858;
constexpr Address kOriginalSceneFromManager = 0x3B0;
constexpr Address kOverrideResultReadyOffset = 332;
std::mutex campaign_skip_mutex;
std::atomic_bool campaign_skip_pending{false};
std::atomic_bool campaign_ending_requested{false};
struct TraceSession;
std::shared_ptr<TraceSession> GetActiveRoom();
using SkipClock = std::chrono::steady_clock;
// A queued UI action must survive a slow rendered frame. Scene and course
// identity still gate consumption on the original gameplay thread.
constexpr auto kLivePuzzleTimeout = std::chrono::seconds(2);
#if REX_PLATFORM_ANDROID
constexpr auto kSkipRequestTimeout = std::chrono::seconds(15);
#else
constexpr auto kSkipRequestTimeout = std::chrono::seconds(5);
#endif
struct CampaignPuzzle {
  Address scene = 0;
  std::string course;
  SkipClock::time_point observed;
};
CampaignPuzzle live_puzzle;
CampaignPuzzle skip_request;

bool IsCampaignCourse(std::string_view course) {
  return course.size() <= 64 &&
      ((course.starts_with("hardwarecrack/hack_") && course.ends_with(".crack")) ||
       (course.starts_with("softwarehack/hack_") && course.ends_with(".hack")) ||
       (course.starts_with("packetattack/hack_") && course.ends_with(".tur")));
}

bool IsSinglePlayerCampaign() {
  return !std::getenv("HLEIG_ROOM_MODE") && !GetActiveRoom();
}

bool IsFresh(const CampaignPuzzle& puzzle, SkipClock::time_point now, SkipClock::duration timeout) {
  return puzzle.scene && now - puzzle.observed < timeout;
}

Address ActiveCampaignScene(const rex::kernel::GuestMemory& memory) {
  const auto root = ReadWord(memory, kGameplayManager);
  const auto manager = root ? ReadWord(memory, root + 0x14) : 0;
  return manager ? ReadWord(memory, manager + kOriginalSceneFromManager) : 0;
}

bool TakeCampaignPuzzleSkip(const rex::kernel::GuestMemory& memory, Address scene) {
  if ((!std::getenv("HLEIG_CAMPAIGN_ASSISTANT") && !campaign_ending_requested &&
       !std::getenv("HLEIG_CHECKPOINT_EVENT") && !xbox_history::Enabled()) ||
      ActiveCampaignScene(memory) != scene || !IsSinglePlayerCampaign()) return false;
  const auto now = SkipClock::now();
  std::lock_guard lock(campaign_skip_mutex);
  if (!campaign_skip_pending && live_puzzle.scene == scene &&
      now - live_puzzle.observed < std::chrono::milliseconds(80)) return false;
  const auto course = ReadCampaignGameplayPath(memory);
  const bool eligible = course && IsCampaignCourse(*course);
  if (eligible) {
    story_b4::BoardReady(*course);
    if (xbox_history::Enabled()) xbox_history::Live().Board(*course);
  }
  bool matched = false;
  if (campaign_skip_pending) {
    const char* discard_reason = nullptr;
    if (!IsFresh(skip_request, now, kSkipRequestTimeout)) {
      discard_reason = "expired";
    } else if (scene != skip_request.scene) {
      discard_reason = "scene_changed";
    } else if (eligible) {
      matched = *course == skip_request.course;
      if (!matched) discard_reason = "course_changed";
    }
    // The active puzzle can temporarily publish no course while the presentation
    // catches up. Release the request only after a confirmed identity change or timeout.
    if (discard_reason) {
#if REX_PLATFORM_ANDROID
      __android_log_print(ANDROID_LOG_INFO, "HLEIG-ASSISTANT",
          "skip discarded reason=%s queued_course=%s active_course=%s",
          discard_reason, skip_request.course.c_str(), course ? course->c_str() : "");
#endif
      campaign_skip_pending = false;
    }
  }
  // The original save reader treats a terminal checkpoint as a completed campaign.
  // The story launcher resumes the final race and takes its normal ending transition.
  if (campaign_ending_requested && eligible && *course == "softwarehack/hack_4_1d.hack") {
    campaign_ending_requested = false;
    matched = true;
  }
  if (matched) {
    REXSYS_INFO("HLEIG_CAMPAIGN_PUZZLE_SKIP_ACCEPTED course={}", *course);
#if REX_PLATFORM_ANDROID
    __android_log_print(ANDROID_LOG_INFO, "HLEIG-ASSISTANT", "skip consumed course=%s", course->c_str());
#endif
    campaign_skip_pending = false;
    live_puzzle = {};
  } else if (eligible) {
    live_puzzle = CampaignPuzzle{scene, *course, now};
  } else if ((course && !course->empty()) || live_puzzle.scene != scene) {
    live_puzzle = {};
  }
  return matched;
}
#endif

#if defined(HLEIG_GODOT_STATE_BRIDGE)
std::string ReadTraceCourse(const rex::kernel::GuestMemory& memory) {
  const auto root = ReadWord(memory, 0x8267CD48);
  const auto state = root ? ReadWord(memory, root + 0x14) : 0;
  const auto pointer = state ? ReadWord(memory, state + 0x3bc) : 0;
  if (pointer) {
    if (auto path = memory.ReadString(pointer, HLEIG_TRACE_ROUTE_PATH_CAPACITY)) return std::move(*path);
  }
  return {};
}
#endif

#if REX_PLATFORM_ANDROID || defined(HLEIG_GODOT_STATE_BRIDGE)
// ACT2 stores every actor pose, including actors temporarily outside the tile index.
// The original checkpoint and its simulation digest keep their OVR1 layout.
bool AppendOverridePreviewActors(const rex::kernel::GuestMemory& memory, Address board,
                                 unsigned rows, unsigned even_width, std::vector<std::byte>& packet) {
  constexpr unsigned groups = 8;
  constexpr unsigned max_actors = 1024;
  const auto original_size = packet.size();
  constexpr std::array header{std::byte{'A'}, std::byte{'C'}, std::byte{'T'}, std::byte{'2'},
                              std::byte{}, std::byte{}, std::byte{}, std::byte{}};
  packet.resize(original_size + header.size());
  std::ranges::copy(header, std::span(packet).subspan(original_size).begin());
  const auto word = [](std::span<const std::byte, 4> bytes) {
    const auto get = [&bytes](std::size_t index) { return std::to_integer<Address>(bytes[index]); };
    return (get(0) << 24) | (get(1) << 16) | (get(2) << 8) | get(3);
  };
  unsigned recorded = 0;
  unsigned unplaced = 0;
  for (unsigned group = 0; group < groups; ++group) {
    const auto table = ReadWord(memory, board + 344 + group * 4);
    const auto count = ReadWord(memory, board + 376 + group * 4);
    const auto capacity = ReadWord(memory, board + 408 + group * 4);
    if (count > capacity || count > max_actors - recorded || (count && !table)) return false;
    for (unsigned slot = 0; slot < count; ++slot) {
      const auto actor = ReadWord(memory, table + slot * 4);
      std::array<std::byte, 68> raw;
      if (!actor || !memory.CopyFrom(actor, raw)) return false;
      const auto data = std::span(raw);
      if (std::to_integer<unsigned>(raw[8]) != group || word(data.subspan<60, 4>()) != slot ||
          word(data.subspan<64, 4>()) != board) return false;
      const auto row = word(data.subspan<48, 4>());
      const auto column = word(data.subspan<52, 4>());
      const auto flat = word(data.subspan<44, 4>());
      const bool placed = row < rows && column < even_width - (row & 1) &&
                          flat == row * even_width - row / 2 + column;
      if (!placed) ++unplaced;
      const auto pose = data.subspan<16, 8>();
      const auto heading = data.subspan<28, 4>();
      if (!std::isfinite(std::bit_cast<float>(word(pose.first<4>()))) ||
          !std::isfinite(std::bit_cast<float>(word(pose.last<4>()))) ||
          !std::isfinite(std::bit_cast<float>(word(heading)))) return false;
      const std::array key{static_cast<std::byte>(group), static_cast<std::byte>(!placed),
                           static_cast<std::byte>(placed ? row : 255),
                           static_cast<std::byte>(placed ? column : 255), static_cast<std::byte>(actor >> 24),
                           static_cast<std::byte>((actor >> 16) & 0xff),
                           static_cast<std::byte>((actor >> 8) & 0xff), static_cast<std::byte>(actor & 0xff)};
      const auto offset = packet.size();
      packet.resize(offset + key.size() + pose.size() + heading.size());
      auto entry = std::span(packet).subspan(offset);
      auto output = std::ranges::copy(key, entry.begin()).out;
      output = std::ranges::copy(pose, output).out;
      std::ranges::copy(heading, output);
      ++recorded;
    }
  }
  packet[original_size + 4] = static_cast<std::byte>(recorded >> 8);
  packet[original_size + 5] = static_cast<std::byte>(recorded & 0xff);
  packet[original_size + 6] = static_cast<std::byte>(unplaced >> 8);
  packet[original_size + 7] = static_cast<std::byte>(unplaced & 0xff);
  return true;
}
#endif

#if defined(HLEIG_GODOT_STATE_BRIDGE)
HleigSystemOverrideCamera ReadSystemOverrideCamera(const rex::kernel::GuestMemory& memory) {
  // This matrix pair was matched to world^-1 * clip on the original first campaign board.
  constexpr Address kGuestView = 0x8315AEB0;
  std::array<std::byte, 128> bytes;
  std::array<std::byte, 128> witness;
  if (!memory.CopyFrom(kGuestView, bytes) || !memory.CopyFrom(kGuestView, witness) || bytes != witness) return {};
  HleigSystemOverrideCamera result{};
  for (size_t i = 0; i < 32; ++i) {
    const auto at = i * 4;
    const auto value = std::bit_cast<float>((std::to_integer<uint32_t>(bytes[at]) << 24) |
       (std::to_integer<uint32_t>(bytes[at + 1]) << 16) |
       (std::to_integer<uint32_t>(bytes[at + 2]) << 8) | std::to_integer<uint32_t>(bytes[at + 3]));
    if (!std::isfinite(value)) return {};
    if (i < 16) {
      result.view[i] = value;
    } else {
      result.projection[i - 16] = value;
    }
  }
  result.valid = std::abs(result.view[15] - 1.0f) < 0.0001f &&
                 result.projection[0] != 0.0f && result.projection[5] != 0.0f;
  return result;
}

void CaptureSystemOverrideCampaign(const rex::kernel::GuestMemory& memory, Address scene) {
  HleigSystemOverrideTarget target{};
  const bool subscribed = hleig_system_override_target(&target) != 0;
  const auto board = scene ? ReadWord(memory, scene + kOverrideBoardOffset) : 0;
  const auto phase = board ? ReadWord(memory, scene + kOverridePhaseOffset) : 0;
  const auto outcome = board ? ReadWord(memory, board + kOverrideBoardStateOffset) : 0;
  const bool playing = phase == kOverridePlaying && outcome == 1;
  const bool board_finished = outcome == 2 || outcome == 3;
  const bool result = phase == kOverrideResult && board_finished;
  // Keep the active board until the original scene enters its result phase.
  if (phase == kOverridePlaying && board_finished) return;
  if (!board || ReadWord(memory, scene) != kOverrideSceneType || (!playing && !result)) {
    if (subscribed) hleig_system_override_invalidate(target.session, scene);
    return;
  }
  if (const auto course = ReadCampaignGameplayPath(memory)) {
    hleig_system_override_observe_course(course->c_str());
  }
  if (!subscribed) return;
  static thread_local std::vector<std::byte> packet;
  const uint32_t elapsed = ReadWord(memory, board + 292);
  const auto tiles = target.rows * target.even_row_width - target.rows / 2;
  if (!ReadOverrideCampaignBoard(memory, scene, board, target.path, tiles, packet)) {
    hleig_system_override_invalidate(target.session, scene);
    return;
  }
  const auto board_size = packet.size();
  if (!AppendOverridePreviewActors(memory, board, target.rows, target.even_row_width, packet)) {
    packet.resize(board_size);
  }
  const auto camera = ReadSystemOverrideCamera(memory);
  // These are the original first player's Power Spike screen aim and effect progress.
  constexpr Address kSpike = 1524;
  HleigSystemOverrideSpike spike{};
  if (playing) {
    spike.aim_x = std::bit_cast<float>(ReadWord(memory, scene + kSpike + 4));
    spike.aim_y = std::bit_cast<float>(ReadWord(memory, scene + kSpike + 8));
    spike.effect_progress = std::bit_cast<float>(ReadWord(memory, scene + kSpike + 24));
    spike.valid = std::isfinite(spike.aim_x) && std::isfinite(spike.aim_y) && std::isfinite(spike.effect_progress);
  }
  const bool same_update = ReadWord(memory, board + 292) == elapsed &&
                           ReadWord(memory, scene + kOverrideBoardOffset) == board;
  [[maybe_unused]] const int published = hleig_system_override_publish_observation(target.session, scene, board,
      playing ? HLEIG_SYSTEM_OVERRIDE_PLAYING : HLEIG_SYSTEM_OVERRIDE_RESULT,
      packet.data(), static_cast<uint32_t>(packet.size()), same_update ? &camera : nullptr,
      same_update ? &spike : nullptr);
#if defined(_WIN32)
  if (published) {
    HleigSystemOverridePad pad;
    if (hleig_system_override_scheduled_pad(target.session, 0, &pad)) {
      ds_ignition::SetHostedPadState(pad.buttons, pad.left_x, pad.left_y, pad.right_trigger);
    }
  }
#endif
}
#endif

struct TraceSession {
  TraceSession(RoomMode room_mode, std::unique_ptr<FrameLink> connection, int target_level)
      : mode(room_mode), link(std::move(connection)), frontend(room_mode, target_level) {
#if REX_PLATFORM_WIN32
    if (const auto* option = std::getenv("HLEIG_ROOM_TRACE_ASYNC_PRESENT")) {
      const auto value = std::string_view(option);
      const auto seat = link->Seat();
      poll_room_frames = mode == RoomMode::TraceRoute && link->UsesInputBuffer() &&
                         ((value == "1" && seat == 2) || (value == "host" && seat == 1));
    }
    if (poll_room_frames) {
      REXSYS_INFO("HLEIG Trace Route continues drawing during room waits in seat {}", link->Seat());
    }
#endif
#if REX_PLATFORM_ANDROID
    preview_override = mode == RoomMode::SystemOverride && HostSceneOverridePreviewEnabled();
#endif
    if (const auto* path = std::getenv("HLEIG_ROOM_FRAME_AUDIT"); path && *path) {
      audit.open(path, std::ios::out | std::ios::trunc);
      if (room_mode != RoomMode::TraceRoute && audit.is_open()) {
        board_audit.open(std::string(path) + ".board", std::ios::out | std::ios::trunc);
#if REX_PLATFORM_ANDROID
        if (preview_override) {
          actor_audit.open(std::string(path) + ".actors", std::ios::out | std::ios::trunc);
        }
#endif
      }
    }
  }

  // The guest's title thread owns the tick data. The app thread only cancels
  // the link during shutdown, including while the title awaits the peer.
  std::mutex admission_mutex;
  const RoomMode mode;
  const std::unique_ptr<FrameLink> link;
  TraceFrontend frontend;
#if defined(HLEIG_GODOT_STATE_BRIDGE)
  hleig::trace_route::Publisher trace_route_feed;
  std::mutex mp1_state_mutex;
  std::optional<HleigMp1RoomVisualStateV1> mp1_state;
#endif
  Address scene = 0;
  Address world = 0;
  Address hardware_input = 0;
  std::optional<std::array<Address, 2>> hardware_wins;
  int level = 0;
  int frame = 0;
  unsigned mapped_slots = 0;
  std::uint8_t draft = 0;
  std::optional<Frame> pair;
  std::ofstream audit, board_audit;
  std::vector<std::byte> board_audit_bytes;
#if REX_PLATFORM_ANDROID
  bool preview_override = false;
  std::chrono::steady_clock::time_point next_preview{};
  std::ofstream actor_audit;
  std::vector<std::byte> preview_packet;
#endif
  std::vector<Address> hardware_animations;
  bool completed = false;
  bool failed = false;
  bool paused = false;
  bool first_frame_after_resume = false;
  bool poll_room_frames = false;
  bool frame_requested = false;
  std::uint64_t waiting_polls = 0;

  void Fault(const char* reason) {
    if (failed) return;
    failed = true;
#if defined(HLEIG_GODOT_STATE_BRIDGE)
    if (mode == RoomMode::TraceRoute) trace_route_feed.Retire();
    if (mode == RoomMode::HardwareCrack) {
      const std::lock_guard lock(mp1_state_mutex);
      mp1_state.reset();
    }
#endif
    const auto stats = link->ReadTelemetry();
    REXSYS_ERROR("HLEIG {} room stopped at frame {} ({}, transport={})",
                 RoomModeLabel(mode), frame, reason, stats.error);
    EndRoomInputRound();
    ReportRoomFault();
    rex::app::RequestShutdown(0);
  }

  std::optional<RoomCheckpoint> ReadCheckpoint(const rex::kernel::GuestMemory& memory) const {
    switch (mode) {
      case RoomMode::TraceRoute: return ReadTraceAdmission(memory, world);
      case RoomMode::SystemOverride: return ReadOverrideCheckpoint(memory, scene, world, level);
      case RoomMode::HardwareCrack: return ReadHardwareCheckpoint(memory, hardware_input, world, level);
    }
    return {};
  }

  bool Admit(rex::kernel::GuestMemory& memory, Address caller_scene) {
    const std::lock_guard lock(admission_mutex);
    if (scene) return false;
    const bool trace = mode == RoomMode::TraceRoute;
    const auto candidate_world = ReadWord(memory, caller_scene + (trace ? 1088 : kOverrideBoardOffset));
    if (!trace && (!candidate_world || ReadWord(memory, caller_scene) != kOverrideSceneType ||
                   ReadWord(memory, caller_scene + kOverridePhaseOffset) != kOverridePlaying ||
                   ReadWord(memory, candidate_world + kOverrideBoardStateOffset) != 1)) return false;
    const auto candidate = trace
        ? ReadTraceAdmission(memory, candidate_world)
        : ReadOverrideCheckpoint(memory, caller_scene, candidate_world, ReadOverrideLevel(memory));
    if (!candidate) return false;
    RecordAdmission(caller_scene, candidate_world, *candidate);
    return true;
  }

  bool AdmitHardware(rex::kernel::GuestMemory& memory, Address caller_scene, Address board, Address input) {
    const std::lock_guard lock(admission_mutex);
    if (scene || ReadWord(memory, caller_scene) != kHardwareSceneType ||
        ReadWord(memory, board) != kHardwareBoardType ||
        (ReadWord(memory, board + kHardwareActiveOffset) >> 24) != 1) return false;
    const auto candidate = ReadHardwareCheckpoint(memory, input, board, ReadHardwareLevel(memory));
    if (!candidate) return false;
    hardware_input = input;
    ConfigureHardwareAnimations(memory, board);
    RecordAdmission(caller_scene, board, *candidate);
#if defined(HLEIG_GODOT_STATE_BRIDGE)
    PublishMp1RoomState(memory, -1);
#endif
    return true;
  }

#if defined(HLEIG_GODOT_STATE_BRIDGE)
  void PublishMp1RoomState(const rex::kernel::GuestMemory& memory, std::int32_t applied_frame) {
    if (mode != RoomMode::HardwareCrack || level != 1 || failed) return;
    HleigMp1RoomVisualStateV1 state{};
    state.room.frame = applied_frame;
    state.room.local_seat = link->Seat();
    const bool available = ReadHardwareRoomVisualPresentation(memory, scene, world, hardware_input, state);
    const std::lock_guard lock(mp1_state_mutex);
    mp1_state = available ? std::optional(state) : std::nullopt;
  }
#endif

  void ConfigureHardwareAnimations(rex::kernel::GuestMemory& memory, Address board) {
    constexpr Address grid_stride = 20;
    const auto width = ReadWord(memory, board + 0x40C);
    const auto height = ReadWord(memory, board + 0x410);
    for (Address column = 0; column < width; ++column) {
      for (Address row = 0; row < height; ++row) {
        const auto tile = ReadWord(memory, board + 0x518 + 4 * (grid_stride * column + row));
        if (!tile) continue;
        const auto type = ReadWord(memory, tile + 0x64);
        if ((type < 4 || type > 6) && (type < 13 || type > 15)) continue;
        const auto model = ReadWord(memory, tile + 96);
        const auto animation = model ? ReadWord(memory, model + 48) : 0;
        const auto vtable = animation ? ReadWord(memory, animation) : 0;
        if (!vtable || ReadWord(memory, vtable + 8) != kModelAnimationAdvance ||
            ReadWord(memory, vtable + 44) != kModelAnimationPlaying ||
            std::ranges::find(hardware_animations, animation) != hardware_animations.end()) continue;
        hardware_animations.push_back(animation);
        // The idle loop may already have played during loading. Start it at
        // the same pose because the powered clip starts from its current time.
        const auto clip = ReadWord(memory, animation + 28);
        if (clip && ReadWord(memory, clip + 40) == kLoopForever) {
          constexpr std::array<std::byte, 12> initial_times{};
          if (!memory.CopyTo(clip + 4, initial_times)) Fault("receiver animation baseline");
        }
      }
    }
    REXSYS_INFO("HLEIG Hardware Crack room synchronized {} receiver animations",
                hardware_animations.size());
  }

  void StepHardwareAnimations(PPCContext& ctx, std::uint8_t* base) const {
    // The native animation update advances one stock tick. Call it from the
    // paired board step so loading, render scheduling and pauses cannot add ticks.
    if (hardware_animations.empty()) return;
    const auto saved_fp = ctx.fpscr.GetCSR();
    PPCContext animation = ctx;
    animation.fpscr.csr = saved_fp;
    for (const auto address : hardware_animations) {
      animation.r3.u64 = address;
      __imp__sub_82453568(animation, base);
    }
    ctx.fpscr.RestoreGuestBits(saved_fp);
  }

  void RecordAdmission(Address caller_scene, Address board, const RoomCheckpoint& candidate) {
    scene = caller_scene;
    world = board;
    level = candidate.level;
    frontend.Loaded();
    if (!link->BeginLoading(level, candidate.initial_state)) {
      Fault("loading report");
    } else {
      REXSYS_INFO("HLEIG {} room loaded level {} in seat {}", RoomModeLabel(mode), level, link->Seat());
    }
  }

  bool BeginPause(rex::kernel::GuestMemory& memory) {
    const auto status = link->ReadPause();
    if (status.phase != PausePhase::Pausing || status.frame != frame - 1) return false;
    const auto checkpoint = ReadCheckpoint(memory);
    if (!checkpoint || checkpoint->level != level ||
        !link->ConfirmPause(status.frame, checkpoint->initial_state)) return false;
    REXSYS_INFO("HLEIG {} room paused boundary {}", RoomModeLabel(mode), status.frame);
    paused = true;
    EndRoomInputRound();
    return true;
  }

  void PollPause() {
    const auto status = link->ReadPause();
    if (status.phase == PausePhase::Failed) {
      Fault("pause agreement");
      return;
    }
    if (status.phase == PausePhase::Idle) {
      EndRoomInputRound();
      paused = false;
      first_frame_after_resume = true;
      REXSYS_INFO("HLEIG {} room released frame {}", RoomModeLabel(mode), frame);
      return;
    }
    TakeRoomInput();  // Keep sampling the hardware while the simulated course is frozen.
    if (TakeRoomStartPress() && status.phase == PausePhase::Paused) {
      link->RequestResume();
    }
  }

  bool WritePacket(PPCContext& ctx, rex::kernel::GuestMemory& memory, const Pad& pad) {
    const auto packet = static_cast<Address>(frame) + 1;
    std::array<std::uint8_t, 16> state{
        static_cast<std::uint8_t>(packet >> 24), static_cast<std::uint8_t>(packet >> 16),
        static_cast<std::uint8_t>(packet >> 8), static_cast<std::uint8_t>(packet)};
    std::ranges::copy(pad, state.begin() + 4);
    if (!memory.CopyTo(ctx.r1.u32 + 80, std::as_bytes(std::span(state)))) {
      Fault("title input packet");
      return false;
    }
    return true;
  }

  RoomInput MapInput(PPCContext& ctx, rex::kernel::GuestMemory& memory) {
    const auto slot = ReadWord(memory, ctx.r3.u32 + 472);
    if (slot >= 2 || failed || completed || link->ReadLoading() != LoadingState::Ready) return RoomInput::Original;
    const auto map = [&](const Pad& pad) {
      return WritePacket(ctx, memory, pad) ? RoomInput::Mapped : RoomInput::Original;
    };
    if (paused) return map(Pad{});
    if (!pair) {
      if (slot != 0) return frame_requested ? RoomInput::Waiting : RoomInput::Original;
#if REX_PLATFORM_WIN32
      if (poll_room_frames) {
        if (!frame_requested) {
          frame_requested = link->RequestBufferedFrame(frame, draft, TakeRoomStartPress());
        }
        if (frame_requested) {
          Frame ready{};
          const auto status = link->PollBufferedFrame(ready);
          if (status == FramePoll::Waiting) {
            ++waiting_polls;
            return RoomInput::Waiting;
          }
          frame_requested = false;
          if (status == FramePoll::Ready) pair = ready;
        }
      } else
#endif
      {
        auto input = link->UsesInputBuffer() ? std::optional(Pad{}) : TakeRoomInput();
        if (!input) {
          Fault("input capture");
          return RoomInput::Original;
        }
        pair = link->WaitForFrame(frame, *input, draft, TakeRoomStartPress());
      }
      if (!pair) {
        if (BeginPause(memory)) return map(Pad{});
        Fault("input exchange");
        return RoomInput::Original;
      }
      draft = 0;
    }
    const auto result = map(pair->pads[slot]);
    if (result == RoomInput::Mapped) mapped_slots |= 1u << slot;
    return result;
  }

  void RecordFrame(const rex::kernel::GuestMemory& memory, bool finished) {
    bool publish = false;
#if REX_PLATFORM_ANDROID
    if (preview_override && level == 1) {
      constexpr auto preview_period = std::chrono::microseconds(16'667);
      const auto now = std::chrono::steady_clock::now();
      publish = finished || now >= next_preview;
      if (publish) {
        // Keep the schedule phase when a tick arrives a little late.
        // Rebase after a stall so an expired schedule cannot cause a burst.
        next_preview = now - next_preview >= preview_period ? now + preview_period
                                                            : next_preview + preview_period;
      }
    }
#else
    (void)finished;
#endif
    if (!audit.is_open() && !publish) return;
    if (audit.is_open()) {
      audit << std::dec << frame << ' ' << std::hex << std::setfill('0');
      for (const auto& pad : pair->pads) {
        for (const auto byte : pad) audit << std::setw(2) << static_cast<unsigned>(byte);
      }
    }
    if (mode != RoomMode::TraceRoute) {
      auto* capture = (publish || board_audit.is_open()) ? &board_audit_bytes : nullptr;
      const auto checkpoint = mode == RoomMode::HardwareCrack
          ? ReadHardwareCheckpoint(memory, hardware_input, world, level, capture)
          : ReadOverrideCheckpoint(memory, scene, world, level, capture);
#if REX_PLATFORM_ANDROID
      if (checkpoint && publish) {
        preview_packet.resize(board_audit_bytes.size());
        std::ranges::copy(board_audit_bytes, preview_packet.begin());
        if (!AppendOverridePreviewActors(memory, world, 28, 29, preview_packet)) {
          preview_packet.resize(board_audit_bytes.size());
        }
        if (actor_audit.is_open()) {
          actor_audit << std::dec << frame << ' ' << std::hex << std::setfill('0');
          for (const auto byte : std::span(preview_packet).subspan(board_audit_bytes.size())) {
            actor_audit << std::setw(2) << std::to_integer<unsigned>(byte);
          }
          actor_audit << '\n';
        }
        std::array<std::uint8_t, 24> pads;
        const auto end = std::ranges::copy(pair->pads[0], pads.begin());
        std::ranges::copy(pair->pads[1], end.out);
        HostScenePublishOverridePreview(preview_packet, pads, frame);
      }
#endif
      if (!audit.is_open()) return;
      if (checkpoint && board_audit.is_open()) {
        board_audit << std::dec << frame << ' ' << std::hex << std::setfill('0');
        for (const auto byte : board_audit_bytes) {
          board_audit << std::setw(2) << std::to_integer<unsigned>(byte);
        }
        board_audit << '\n';
      }
      audit << ' ';
      if (checkpoint) {
        for (const auto byte : checkpoint->initial_state) audit << std::setw(2) << static_cast<unsigned>(byte);
      } else {
        audit << "invalid";
      }
      audit << '\n';
      return;
    }
    constexpr std::array<Address, 8> fields{1060, 1064, 1068, 1192, 1240, 1248, 3300, 3412};
    for (Address seat = 0; seat < 2; ++seat) {
      const auto actor = ReadWord(memory, world + 31412 + seat * 4);
      if (!actor || ReadWord(memory, actor + 1244) != seat + 1) {
        audit << " invalid";
        break;
      }
      for (const auto offset : fields) {
        audit << ' ' << std::setw(8) << ReadWord(memory, actor + offset);
      }
    }
    audit << '\n';
  }

  void PublishTraceRoute(const rex::kernel::GuestMemory& memory, Address winner) {
#if defined(HLEIG_GODOT_STATE_BRIDGE)
    if (mode != RoomMode::TraceRoute) return;
    const auto read = [&](Address address) { return TryReadWord(memory, address); };
    trace_route_feed.Publish(read, level, world, frame, winner);
#else
    (void)memory;
    (void)winner;
#endif
  }

  bool AfterStep(rex::kernel::GuestMemory& memory, std::optional<Address> winner) {
    const bool trace = mode == RoomMode::TraceRoute;
    if (failed || (trace && link->Seat() == 2 && draft != pair->draft)) {
      Fault("tailwind mismatch");
      return false;
    }
    RecordFrame(memory, winner.has_value());
    if (poll_room_frames && frame % 120 == 0) {
      REXSYS_INFO("HLEIG Trace Route applied frame {} after {} pending input polls",
                  frame, std::exchange(waiting_polls, 0));
    }
    if (std::exchange(first_frame_after_resume, false)) {
      link->ResumeFrameApplied(frame);
      REXSYS_INFO("HLEIG {} room applied resumed frame {}", RoomModeLabel(mode), frame);
    }
    if (winner) {
      const auto final = ReadCheckpoint(memory);
      if (*winner > 2 || !final || final->level != level ||
          (trace && link->Seat() == 1 && !link->PublishLastDraft(frame, draft)) ||
          !link->ConfirmResult(frame, static_cast<int>(*winner), final->initial_state)) {
        Fault("result agreement");
        return false;
      }
      PublishTraceRoute(memory, *winner);
#if defined(HLEIG_GODOT_STATE_BRIDGE)
      PublishMp1RoomState(memory, frame);
#endif
      completed = true;
      EndRoomInputRound();
      REXSYS_INFO("HLEIG {} room confirmed winner {} at frame {}", RoomModeLabel(mode), *winner, frame);
    } else if (frame == std::numeric_limits<int>::max()) {
      Fault("frame counter");
    } else {
      PublishTraceRoute(memory, 0);
#if defined(HLEIG_GODOT_STATE_BRIDGE)
      PublishMp1RoomState(memory, frame);
#endif
      if (frame == 0) REXSYS_INFO("HLEIG {} room applied paired frame 0", RoomModeLabel(mode));
      ++frame;
    }
    pair.reset();
    mapped_slots = 0;
    return true;
  }

  bool ReadyToStep(rex::kernel::GuestMemory& memory, Address board_offset) {
    const auto phase = link->ReadLoading();
    if (phase == LoadingState::Failed) Fault("loading agreement");
    if (ReadWord(memory, scene + board_offset) != world) Fault("title changed the active level");
    if (paused && !failed) {
      PollPause();
      return false;
    }
    return !failed && phase == LoadingState::Ready && mapped_slots == 3;
  }
};

std::mutex active_mutex;
std::shared_ptr<TraceSession> active;
thread_local std::weak_ptr<TraceSession> title_room;
thread_local TraceSession* running_tick = nullptr;
thread_local bool hardware_animations_managed = false;
thread_local std::shared_ptr<TraceSession> hardware_board_tick;
thread_local Address hardware_collision_tile = 0;

std::shared_ptr<TraceSession> GetActiveRoom() {
  const std::lock_guard lock(active_mutex);
  return active;
}

bool UsesHardwareAnimationClock(Address animation) {
  if (!hardware_animations_managed || !animation) return false;
  const auto session = title_room.lock();
  return session && !session->completed && !session->failed &&
         std::ranges::find(session->hardware_animations, animation) != session->hardware_animations.end();
}

void CastHardwareTile(PPCContext& ctx, std::uint8_t* base, void (*cast)(PPCContext&, std::uint8_t*)) {
  const auto previous = hardware_collision_tile;
  if (hardware_board_tick) hardware_collision_tile = ctx.r3.u32;
  cast(ctx, base);
  hardware_collision_tile = previous;
}
}  // namespace

#if defined(HLEIG_GODOT_STATE_BRIDGE)
bool ReadMp1RoomState(HleigMp1RoomStateV1& out) {
  HleigMp1RoomVisualStateV1 visual{};
  if (!ReadMp1RoomVisualState(visual)) return false;
  out = visual.room;
  return true;
}

bool ReadMp1RoomVisualState(HleigMp1RoomVisualStateV1& out) {
  const auto session = GetActiveRoom();
  if (!session) return false;
  const std::lock_guard lock(session->mp1_state_mutex);
  if (!session->mp1_state) return false;
  out = *session->mp1_state;
  return true;
}
#endif

bool StartNativeRoom() {
  const auto* setting = std::getenv("HLEIG_ROOM_MODE");
  if (!setting) return false;
  const auto name = std::string_view(setting);
  constexpr std::array modes{RoomMode::TraceRoute, RoomMode::SystemOverride, RoomMode::HardwareCrack};
  const auto selected = std::ranges::find_if(modes, [name](RoomMode mode) {
    return name == RoomModeName(mode);
  });
  if (selected == modes.end()) return false;
  const auto mode = *selected;
  auto link = FrameLink::FromEnvironment(mode, TakeRoomInput);
  if (!link) {
    ReportRoomFault();
    return false;
  }
  int target_level = 0;
  if (const auto* setting = std::getenv("HLEIG_ROOM_LEVEL")) {
    const std::string_view value(setting);
    const auto result = std::from_chars(value.data(), value.data() + value.size(), target_level);
    if (result.ec != std::errc{} || result.ptr != value.data() + value.size() ||
        target_level < 1 || target_level > 5) {
      ReportRoomFault();
      return false;
    }
  }
  const std::lock_guard lock(active_mutex);
  active = std::make_shared<TraceSession>(mode, std::move(link), target_level);
  return true;
}

void StopNativeRoom() {
  std::shared_ptr<TraceSession> ending;
  {
    const std::lock_guard lock(active_mutex);
    ending = std::exchange(active, {});
  }
  if (ending) ending->link->LeaveAndCancel();
}

#if REX_PLATFORM_ANDROID || REX_PLATFORM_WIN32 || defined(HLEIG_PORTABLE_HOSTED_TITLE)
void ConfigureCampaignAssistant() {
  std::lock_guard lock(campaign_skip_mutex);
  live_puzzle = {};
  skip_request = {};
  campaign_skip_pending = false;
  campaign_ending_requested = std::getenv("HLEIG_CAMPAIGN_PLAY_ENDING") != nullptr;
}

bool CampaignPuzzleSkipAvailable(std::string_view course) {
  const bool enabled = std::getenv("HLEIG_CAMPAIGN_ASSISTANT") != nullptr;
  const bool single_player = enabled && IsSinglePlayerCampaign();
  std::lock_guard lock(campaign_skip_mutex);
  const auto now = SkipClock::now();
  const bool pending = campaign_skip_pending && IsFresh(skip_request, now, kSkipRequestTimeout);
  const bool fresh = IsFresh(live_puzzle, now, kLivePuzzleTimeout);
  const bool matches = course.empty() || course == live_puzzle.course;
#if REX_PLATFORM_ANDROID
  if (std::getenv("HLEIG_ANDROID_CPU_CAMPAIGN")) {
    const unsigned flags = (enabled ? 1u : 0u) | (single_player ? 2u : 0u) |
        (pending ? 4u : 0u) | (fresh ? 8u : 0u) | (matches ? 16u : 0u);
    static unsigned previous = static_cast<unsigned>(-1);
    if (flags != previous) {
      previous = flags;
      __android_log_print(ANDROID_LOG_INFO, "HLEIG-ASSISTANT",
          "skip availability enabled=%d single_player=%d pending=%d fresh=%d match=%d course=%s",
          enabled, single_player, pending, fresh, matches, live_puzzle.course.c_str());
    }
  }
#endif
  return single_player && !pending && fresh && matches;
}

bool RequestCampaignPuzzleSkip(std::string_view course) {
  if (!std::getenv("HLEIG_CAMPAIGN_ASSISTANT") || !IsSinglePlayerCampaign()) return false;
  std::lock_guard lock(campaign_skip_mutex);
  const auto now = SkipClock::now();
  if (!IsFresh(live_puzzle, now, kLivePuzzleTimeout) ||
      (!course.empty() && course != live_puzzle.course)) return false;
  if (campaign_skip_pending && IsFresh(skip_request, now, kSkipRequestTimeout)) return false;
  skip_request = live_puzzle;
  skip_request.observed = now;
  campaign_skip_pending = true;
#if REX_PLATFORM_ANDROID
  __android_log_print(ANDROID_LOG_INFO, "HLEIG-ASSISTANT",
      "skip accepted for queue course=%s", skip_request.course.c_str());
#endif
  return true;
}

bool SkipHardwarePuzzle(PPCContext& ctx, std::uint8_t* base) {
  auto* memory = REX_GUEST_MEMORY();
  const auto input = ctx.r3.u32;
  if (!memory || !input || ctx.lr != 0x82484B08) return false;
  const auto scene = ReadWord(*memory, input + 12);
  const auto board = scene ? ReadWord(*memory, scene + kHardwareBoardOffset) : 0;
  if (!board || ReadWord(*memory, scene) != kHardwareSceneType ||
      ReadWord(*memory, board) != kHardwareBoardType ||
      ReadWord(*memory, board + 12) != 0 || !TakeCampaignPuzzleSkip(*memory, board)) {
    return false;
  }

  // The campaign manager tracks the board; the input dispatcher holds its wrapper.
  // Use the original single-player result and completion callbacks.
  const auto listener = ReadWord(*memory, board + 4);
  PPCContext result = ctx;
  if (listener) {
    result.r3.u64 = listener;
    result.r4.u64 = 1;
    sub_8246C370(result, base);
  } else {
    constexpr std::array success{std::byte{1}};
    if (!memory->CopyTo(board + 16, success)) return false;
  }
  PPCContext complete = ctx;
  complete.r30.u64 = board;
  complete.r3.u64 = listener ? listener : board + 916;
  complete.r4.u64 = 26;
  complete.lr = listener ? 0x82482110 : 0x82482124;
  if (listener) sub_8246C680(complete, base);
  else sub_82485050(complete, base);
  return true;
}
#endif

bool BeforeHardwareRoomInput(Address input, Address caller) {
  if (caller != 0x82484B08) return true;
  const auto session = GetActiveRoom();
  auto* memory = REX_GUEST_MEMORY();
  if (!session || session->mode != RoomMode::HardwareCrack || !memory || !input) return true;
  const auto scene = ReadWord(*memory, input + 0x0C);
  if (!scene) return true;
  const auto board = ReadWord(*memory, scene + kHardwareBoardOffset);
  if (title_room.lock() != session) {
    if (!board || !session->AdmitHardware(*memory, scene, board, input)) return true;
    title_room = session;
    hardware_animations_managed = !session->hardware_animations.empty();
  }
  if (scene != session->scene || session->completed) return true;
  if (session->failed || session->paused || !session->pair || session->mapped_slots != 3) return false;
  if (board != session->world) {
    session->Fault("title changed the active board");
    return false;
  }
  session->hardware_input = input;
  session->hardware_wins = ReadHardwareWins(*memory);
  return true;
}

bool BeforeHardwareRoomUpdate(PPCContext& ctx, std::uint8_t* base) {
  if (ctx.lr != kHardwareBoardUpdateCaller) return true;
  auto session = title_room.lock();
  auto* memory = REX_GUEST_MEMORY();
  if (!session || session->mode != RoomMode::HardwareCrack || !memory ||
      ctx.r3.u32 != session->world || session->completed) return true;
  if (!session->ReadyToStep(*memory, kHardwareBoardOffset)) return false;
  session->StepHardwareAnimations(ctx, base);
  hardware_board_tick = std::move(session);
  return true;
}

void AfterHardwareRoomUpdate(Address board, Address caller) {
  if (caller != kHardwareBoardUpdateCaller) return;
  const auto session = std::exchange(hardware_board_tick, {});
  auto* memory = REX_GUEST_MEMORY();
  if (!session || session->mode != RoomMode::HardwareCrack || !memory ||
      board != session->world || session->completed || !session->pair) return;
  session->AfterStep(*memory, std::nullopt);
}

bool BeforeHardwareRoomComplete(Address event, Address caller) {
  if (event != 26 || (caller != 0x82482110 && caller != 0x82482124)) return true;
  const auto session = title_room.lock();
  auto* memory = REX_GUEST_MEMORY();
  if (!session || session->mode != RoomMode::HardwareCrack || !memory) return true;
  if (session->completed || session->failed || !session->pair) return false;
  const auto wins = ReadHardwareWins(*memory);
  if (!wins || !session->hardware_wins) {
    session->Fault("unreadable Hardware Crack result");
    return false;
  }
  const auto first = (*wins)[0] - (*session->hardware_wins)[0];
  const auto second = (*wins)[1] - (*session->hardware_wins)[1];
  if (first > 1 || second > 1) {
    session->Fault("invalid Hardware Crack result");
    return false;
  }
  // An equal score awards both counters, or neither when both scores are zero.
  const Address winner = first == second ? 0 : first ? 1 : 2;
  return session->AfterStep(*memory, winner);
}

}  // namespace ds_ignition::room

using namespace ds_ignition::room;

#include "WindowsStoryStart.h"

REX_HOOK_RAW(sub_82126F08) {
  if (ctx.lr == 0x824C1EE0 && ctx.r3.u32 < 2 && ctx.r4.u32) {
    if (const auto session = GetActiveRoom()) {
      if (auto* memory = REX_GUEST_MEMORY()) {
        const auto state = session->frontend.ReadInput(*memory, ctx.r3.u32);
        if (state && memory->CopyTo(ctx.r4.u32, std::as_bytes(std::span(*state)))) {
          if (auto* runtime = REX_RUNTIME(); runtime && session->frontend.NotifyTitleStart()) {
            runtime->GetNotificationBroadcaster().BroadcastNotification(0x06000003, 0);
          }
          ctx.r3.u64 = 0;
          return;
        }
      }
    }
    else if (!ctx.r3.u32) {
      if (auto* memory = REX_GUEST_MEMORY()) {
        if (xbox_history::Enabled()) {
          const auto prompt = xbox_history::AtChoice(
              [&](unsigned addr){ return ReadWord(*memory, addr); },
              [&](unsigned addr){ return memory->ReadString(addr, 128); });
          xbox_history::Live().Choice(prompt);
        }
        bool notify = false;
        const auto state = story_b4::Request().Poll(*memory, notify);
        if (state && memory->CopyTo(ctx.r4.u32, std::as_bytes(std::span(*state)))) {
          if (auto* runtime = REX_RUNTIME(); runtime && notify) {
            runtime->GetNotificationBroadcaster().BroadcastNotification(0x06000003, 0);
          }
          ctx.r3.u64 = 0;
          return;
        }
      }
    }
  }
  __imp__sub_82126F08(ctx, base);
}

REX_HOOK_RAW(sub_824B5DA8) {
  if (ctx.lr == 0x824B5F60) {
    if (const auto session = GetActiveRoom(); session ? session->frontend.ConsumeTitleStart() :
                                                    story_b4::Request().ConsumeStart()) {
      if (auto* memory = REX_GUEST_MEMORY()) {
        const auto action = ctx.r3.u32;
        std::array<std::uint8_t, 16> state{};
        if (action && memory->CopyFrom(action, std::as_writable_bytes(std::span(state))) &&
            ReadWord(*memory, action) == 0) {
          // The title's Start handler stores action 3, local slot, and the
          // signed-in user's XUID after XCustomGetLastActionPress succeeds.
          PPCContext profile = ctx;
          profile.r3.u64 = 0;
          profile.r4.u64 = 7;
          profile.r5.u64 = ctx.r1.u32 - 32;
          __imp__XamUserGetXUID(profile, base);
          if (!profile.r3.u32 &&
              memory->CopyFrom(ctx.r1.u32 - 32, std::as_writable_bytes(std::span(state)).subspan(8))) {
            state[3] = 3;
            state[4] = 0;
            if (memory->CopyTo(action, std::as_bytes(std::span(state)))) {
              REXSYS_INFO("HLEIG Trace room acknowledged the title prompt");
              ctx.r3.u64 = 1;
              return;
            }
          }
        }
      }
    }
  }
  __imp__sub_824B5DA8(ctx, base);
}

REX_HOOK_RAW(sub_82110A18) {
  const auto flags = ctx.r4.u32;
  if (ctx.r3.u32 == 1 && ctx.r5.u32 && !(flags & rex::xam::kXInputFlagAnyUser) &&
      (!(flags & rex::xam::kXInputFlagAnyDevice) || (flags & rex::xam::kXInputFlagGamepad))) {
    if (const auto session = GetActiveRoom(); session && session->frontend.HasRemoteSlot()) {
      if (auto* memory = REX_GUEST_MEMORY()) {
        rex::xam::X_INPUT_CAPABILITIES capabilities{};
        capabilities.type = 1;
        capabilities.sub_type = 1;
        capabilities.gamepad.buttons = 0xF3FF;
        capabilities.gamepad.left_trigger = capabilities.gamepad.right_trigger = 255;
        capabilities.gamepad.thumb_lx = 32767;
        capabilities.gamepad.thumb_ly = 32767;
        capabilities.gamepad.thumb_rx = 32767;
        capabilities.gamepad.thumb_ry = 32767;
        if (memory->CopyTo(ctx.r5.u32, std::as_bytes(std::span(&capabilities, 1)))) {
          ctx.r3.u64 = 0;
          return;
        }
      }
    }
  }
  __imp__sub_82110A18(ctx, base);
}

REX_HOOK_RAW(sub_824AA050) {
  if (ctx.lr == 0x824C1FBC) {
    if (const auto session = title_room.lock()) {
      if (auto* memory = REX_GUEST_MEMORY()) {
        const auto mapped = session->MapInput(ctx, *memory);
        if (mapped == RoomInput::Waiting) return;
        if (mapped == RoomInput::Mapped) {
          PPCContext input = ctx;
          input.r4.u64 = ctx.r1.u32 + 80;
          __imp__sub_824C19C8(input, base);
        }
      }
    }
  }
  __imp__sub_824AA050(ctx, base);
}

REX_HOOK_RAW(sub_8247C7E0) {
  const auto session = GetActiveRoom();
  auto* memory = REX_GUEST_MEMORY();
  if (!session || session->mode != RoomMode::TraceRoute || !memory) {
    __imp__sub_8247C7E0(ctx, base);
    return;
  }
  if (title_room.lock() != session) {
    if (!session->Admit(*memory, ctx.r3.u32)) {
      __imp__sub_8247C7E0(ctx, base);
      return;
    }
    title_room = session;
  }
  if (session->completed || ctx.r3.u32 != session->scene) {
    __imp__sub_8247C7E0(ctx, base);
    return;
  }
  if (!session->ReadyToStep(*memory, 1088)) return;

  running_tick = session.get();
  __imp__sub_8247C7E0(ctx, base);
  running_tick = nullptr;
}

REX_HOOK_RAW(sub_82459068) {
  auto* session = running_tick;
  auto* memory = REX_GUEST_MEMORY();
  const auto world = ctx.r3.u32;
  const bool trace_update = memory && world && ctx.lr == 0x8247C840;
  const bool live = trace_update && session && world == session->world;
  __imp__sub_82459068(ctx, base);
#if REX_PLATFORM_ANDROID || REX_PLATFORM_WIN32 || defined(HLEIG_PORTABLE_HOSTED_TITLE)
  if (trace_update && !session && !ctx.r3.u32) {
    const auto scene = ActiveCampaignScene(*memory);
    if (scene && ReadWord(*memory, scene) == kTraceSceneType && ReadWord(*memory, scene + 1088) == world &&
        ReadWord(*memory, scene + 12) == 0 && TakeCampaignPuzzleSkip(*memory, scene)) {
      // The original scene handles result 1 as the player's win.
      ctx.r3.u64 = 1;
    }
  }
#endif
  const auto winner = ctx.r3.u32 ? std::optional(ctx.r3.u32) : std::nullopt;
  if (live && !session->AfterStep(*memory, winner)) ctx.r3.u64 = 0;
#if defined(HLEIG_GODOT_STATE_BRIDGE)
  if (trace_update && !session) {
    if (const auto active_feed = hleig_trace_route_active_session(); active_feed && !GetActiveRoom()) {
      static thread_local hleig::trace_route::CampaignPublisher campaign_feed;
      const auto read = [&](Address address) { return TryReadWord(*memory, address); };
      auto course = ReadTraceCourse(*memory);
#if REX_PLATFORM_WIN32
      static const bool audit = std::getenv("HLEIG_CAMPAIGN_TRACE_WATCH") != nullptr;
      static thread_local Address audited_world = 0;
      if (audit && audited_world != world &&
          !hleig::trace_route::CampaignCourse(course).empty()) {
        audited_world = world;
        std::fprintf(stderr, "HLEIG_CAMPAIGN_TRACE_WORLD course=%s world=%08X\n", course.c_str(),
                     static_cast<unsigned int>(world));
      }
#endif
      campaign_feed.Publish(read, active_feed, std::move(course), world, winner.value_or(0));
    }
  }
#endif
}

REX_HOOK_RAW(sub_824505F0) {
  const auto session = GetActiveRoom();
  auto* memory = REX_GUEST_MEMORY();
  const auto scene = ctx.r3.u32;
  if (!session || session->mode != RoomMode::SystemOverride || !memory) {
#if REX_PLATFORM_ANDROID || REX_PLATFORM_WIN32 || defined(HLEIG_PORTABLE_HOSTED_TITLE)
    if (!session && memory && scene && ReadWord(*memory, scene) == kOverrideSceneType &&
        ReadWord(*memory, scene + kOverridePhaseOffset) == kOverridePlaying) {
      const auto board = ReadWord(*memory, scene + kOverrideBoardOffset);
      if (board && ReadWord(*memory, board + kOverrideBoardStateOffset) == 1 &&
          TakeCampaignPuzzleSkip(*memory, scene)) {
        constexpr std::array ready{std::byte{1}};
        constexpr std::array won{std::byte{0}, std::byte{0}, std::byte{0}, std::byte{2}};
        if (!memory->CopyTo(board + kOverrideResultReadyOffset, ready) ||
            !memory->CopyTo(board + kOverrideBoardStateOffset, won)) {
          REXSYS_WARN("HLEIG campaign skip could not update the original System Override result");
        }
      }
    }
#endif
    __imp__sub_824505F0(ctx, base);
#if defined(HLEIG_GODOT_STATE_BRIDGE)
    if (memory) CaptureSystemOverrideCampaign(*memory, scene);
#endif
    return;
  }
  if (title_room.lock() != session) {
    if (!session->Admit(*memory, scene)) {
      __imp__sub_824505F0(ctx, base);
      return;
    }
    title_room = session;
  }
  if (session->completed || scene != session->scene) {
    __imp__sub_824505F0(ctx, base);
    return;
  }
  if (!session->ReadyToStep(*memory, kOverrideBoardOffset)) return;
  __imp__sub_824505F0(ctx, base);

  Address winner = 0;
  if (ReadWord(*memory, scene + kOverridePhaseOffset) == kOverrideResult) {
    // The original returns the Virus victory flag for board state 2 and
    // the Anti-Virus victory flag for board state 3.
    const auto state = ReadWord(*memory, session->world + kOverrideBoardStateOffset);
    if (state == 2 || state == 3) winner = state - 1;
    if (!winner) {
      session->Fault("unknown System Override result");
      return;
    }
  }
  session->AfterStep(*memory, winner ? std::optional(winner) : std::nullopt);
}

// Hosted builds share these entry points with the scene observer.
#if !REX_PLATFORM_ANDROID && !(REX_PLATFORM_WIN32 && defined(HLEIG_GODOT_STATE_BRIDGE))
REX_HOOK_RAW(sub_82481618) {
#if REX_PLATFORM_WIN32 || defined(HLEIG_PORTABLE_HOSTED_TITLE)
  if (SkipHardwarePuzzle(ctx, base)) return;
#endif
  if (BeforeHardwareRoomInput(ctx.r3.u32, ctx.lr)) __imp__sub_82481618(ctx, base);
}

REX_HOOK_RAW(sub_8247F4A8) {
  const auto board = ctx.r3.u32;
  const auto caller = ctx.lr;
  if (!BeforeHardwareRoomUpdate(ctx, base)) return;
  __imp__sub_8247F4A8(ctx, base);
  AfterHardwareRoomUpdate(board, caller);
}

REX_HOOK_RAW(sub_8246C680) {
  if (BeforeHardwareRoomComplete(ctx.r4.u32, ctx.lr)) __imp__sub_8246C680(ctx, base);
}

REX_HOOK_RAW(sub_82485050) {
  if (BeforeHardwareRoomComplete(ctx.r4.u32, ctx.lr)) __imp__sub_82485050(ctx, base);
}
#endif

REX_HOOK_RAW(sub_82453568) {
  if (!UsesHardwareAnimationClock(ctx.r3.u32)) __imp__sub_82453568(ctx, base);
}

REX_HOOK_RAW(sub_82466100) {
  CastHardwareTile(ctx, base, __imp__sub_82466100);
}

REX_HOOK_RAW(sub_82465E18) {
  CastHardwareTile(ctx, base, __imp__sub_82465E18);
}

REX_HOOK_RAW(sub_8240C840) {
  if (!hardware_collision_tile || ctx.lr != kBeamModelCollisionCaller) {
    __imp__sub_8240C840(ctx, base);
    return;
  }
  auto* memory = REX_GUEST_MEMORY();
  const auto type = memory ? ReadWord(*memory, hardware_collision_tile + 0x64) : 0;
  if (type != 2 && type != 3) {
    __imp__sub_8240C840(ctx, base);
    return;
  }

  // Beam tests use the board position. The presented model position can drift
  // slightly even for fixed tiles and change hits along the edge of a blocker.
  std::array<Address, 16> matrix{};
  const auto original_matrix = ctx.r4.u32;
  const auto original_stack = ctx.r1.u64;
  const auto scratch_stack = (ctx.r1.u32 - 0x90) & ~Address{15};
  const auto scratch_matrix = scratch_stack + 0x50;
  if (!memory->CopyFrom(original_matrix, std::as_writable_bytes(std::span(matrix))) ||
      !memory->CopyFrom(hardware_collision_tile + 0x50,
                        std::as_writable_bytes(std::span(matrix).subspan<12, 4>()))) {
    hardware_board_tick->Fault("unreadable beam collision transform");
    __imp__sub_8240C840(ctx, base);
    return;
  }
  if (type == 2) {
    // Mirror rotation is simulated with the board tick and rendered later.
    const auto angle = std::bit_cast<float>(ReadWord(*memory, hardware_collision_tile + 0x40));
    const auto saved_fp = ctx.fpscr.GetCSR();
    PPCContext rotation = ctx;
    rotation.fpscr.csr = saved_fp;
    rotation.r1.u32 = scratch_stack;
    rotation.f1.f64 = angle;
    __imp__sub_8211DEF8(rotation, base);
    const auto sine = std::bit_cast<Address>(static_cast<float>(rotation.f1.f64));
    rotation.f1.f64 = angle;
    __imp__sub_8211DE18(rotation, base);
    const auto cosine = std::bit_cast<Address>(static_cast<float>(rotation.f1.f64));
    ctx.fpscr.RestoreGuestBits(saved_fp);
    matrix[0] = matrix[5] = std::byteswap(cosine);
    matrix[1] = std::byteswap(sine);
    matrix[4] = std::byteswap(sine ^ 0x80000000u);
  }
  if (!memory->CopyTo(scratch_matrix, std::as_bytes(std::span(matrix)))) {
    hardware_board_tick->Fault("unwritable beam collision transform");
    __imp__sub_8240C840(ctx, base);
    return;
  }
  ctx.r1.u32 = scratch_stack;
  ctx.r4.u32 = scratch_matrix;
  __imp__sub_8240C840(ctx, base);
  ctx.r1.u64 = original_stack;
}

REX_HOOK_RAW(sub_8246E8A0) {
  const auto caller = ctx.lr;
  const auto model = ctx.r3.u32;
  __imp__sub_8246E8A0(ctx, base);
  if (caller != kReceiverActivationTimeCaller || !hardware_animations_managed || !model) return;
  const auto* memory = REX_GUEST_MEMORY();
  if (!memory) return;
  const auto animation = ReadWord(*memory, model + 48);
  if (!UsesHardwareAnimationClock(animation)) return;
  const auto clip = ReadWord(*memory, animation + 28);
  // The idle loop is cosmetic. A new powered clip starts at its beginning;
  // reversing an in-progress one-shot still uses the native animation time.
  if (clip && ReadWord(*memory, clip + 40) == kLoopForever) ctx.f1.f64 = 0.0;
}

REX_HOOK_RAW(sub_8245CA38) {
  const auto caller = ctx.lr;
  const auto actor = ctx.r3.u32;
  __imp__sub_8245CA38(ctx, base);
  auto* session = running_tick;
  if (!session || caller != 0x8245E3EC || session->failed) return;
  auto* memory = REX_GUEST_MEMORY();
  const auto slot = memory ? ReadWord(*memory, actor + 1244) : 0;
  if (slot < 1 || slot > 2) {
    session->Fault("tailwind seat");
    return;
  }
  const auto shift = (slot - 1) * 2;
  const auto local = (ctx.r3.u32 & 0xff) ? 2u : 1u;
  const auto decision = session->link->Seat() == 1 ? local : (session->pair->draft >> shift) & 3u;
  if (!decision) {
    session->Fault("tailwind branch");
    return;
  }
  ctx.r3.u64 = decision - 1;
  session->draft |= static_cast<std::uint8_t>(decision << shift);
}
