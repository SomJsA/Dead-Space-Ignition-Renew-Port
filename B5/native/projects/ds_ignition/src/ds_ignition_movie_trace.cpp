// Android movie ABI tracing and optional host playback bypass.
//
// Diagnostics and host bypass are gated by Android system properties and are
// disabled on the normal path.
#include <algorithm>
#include <array>
#include <atomic>
#include <chrono>
#include <cstdarg>
#include <cstdlib>
#include <cstdio>
#include <cstring>
#include <string_view>
#include <utility>

#if defined(_WIN32) || defined(__ANDROID__) || defined(HLEIG_PORTABLE_HOSTED_TITLE)
#include <mutex>
#include "../host-engine/native/hleig_campaign_frontend.h"
#endif
#if defined(_WIN32)
#include <windows.h>
#endif

#include <rex/ppc/hook.h>
#include <rex/memory.h>
#include <rex/memory/virtual_memory.h>

#include "host_movie_bridge.h"
#include "host_movie_script_eos.h"
#include "runtime_script_probe.h"

#if REX_PLATFORM_ANDROID && defined(HLEIG_GODOT_STATE_BRIDGE)
#include "hosted_input.h"
#endif

#if REX_PLATFORM_ANDROID
#include <android/log.h>
#include <sys/system_properties.h>
#endif

#include "XboxHistory.h"
namespace ds_ignition::room::story_b4 {
bool RetireMovie(std::string_view, bool);
}
namespace {

using Clock = std::chrono::steady_clock;

constexpr std::size_t kMaxMovieNameBytes = 256;
constexpr u32 kMovieObjectSlot = 0x8267CC58;
constexpr u32 kMovieNotifyFlag = 0x8267CC5C;
constexpr u32 kMovieActiveFlag = 0x8267CA56;
constexpr u32 kSplashRootSlot = 0x8267CD38;
constexpr u32 kUserSigninStates = 0x8267CA5C;
constexpr u32 kSplashVtable = 0x82000E60;
constexpr u32 kMaxTruthContexts = 32;
std::atomic_bool finish_story_boot_movie{false};

bool MovieTraceEnabled() {
#if REX_PLATFORM_ANDROID
  static const bool enabled = [] {
    char value[PROP_VALUE_MAX]{};
    return __system_property_get("debug.hleig.movie_trace", value) > 0 &&
           std::strcmp(value, "1") == 0;
  }();
  return enabled;
#else
  return true;
#endif
}

bool HostMovieStartupOnlyEnabled() {
#if REX_PLATFORM_ANDROID
  static const bool enabled = [] {
    char value[PROP_VALUE_MAX]{};
    return __system_property_get("debug.hleig.host_movie_startup_only", value) > 0 &&
           std::strcmp(value, "1") == 0;
  }();
  return enabled;
#else
  return false;
#endif
}

bool MovieFastForwardEnabled() {
#if REX_PLATFORM_ANDROID
  static const bool enabled = [] {
    char value[PROP_VALUE_MAX]{};
    return __system_property_get("debug.hleig.movie_fast", value) > 0 &&
           std::strcmp(value, "1") == 0;
  }();
  return enabled;
#else
  return false;
#endif
}

bool MovieStackTraceEnabled() {
#if REX_PLATFORM_ANDROID
  static const bool enabled = [] {
    char value[PROP_VALUE_MAX]{};
    return __system_property_get("debug.hleig.movie_stack_trace", value) > 0 &&
           std::strcmp(value, "1") == 0;
  }();
  return enabled;
#else
  return false;
#endif
}

bool ScriptNativeTraceEnabled() {
#if REX_PLATFORM_ANDROID
  static const bool enabled = [] {
    char value[PROP_VALUE_MAX]{};
    return __system_property_get("debug.hleig.script_native_trace", value) > 0 &&
           std::strcmp(value, "1") == 0;
  }();
  return enabled;
#else
  return false;
#endif
}

bool TryReadGuest(u8 *base, u32 address, void *data, std::size_t size) {
  if (!base || !address || !data || !size) {
    return false;
  }
  u8 *host = rex::memory::GuestPtr<u8 *>(base, address);
  std::size_t readable = 0;
  rex::memory::PageAccess access = rex::memory::PageAccess::kNoAccess;
  if (!rex::memory::QueryProtect(host, readable, access) || readable < size ||
      (static_cast<u8>(access) &
       static_cast<u8>(rex::memory::PageAccess::kReadOnly)) == 0) {
    return false;
  }
  std::memcpy(data, host, size);
  return true;
}

bool TryReadGuestU8(u8 *base, u32 address, u32 &value) {
  u8 byte = 0;
  if (!TryReadGuest(base, address, &byte, sizeof(byte))) {
    return false;
  }
  value = byte;
  return true;
}

bool TryReadGuestU32(u8 *base, u32 address, u32 &value) {
  if (!TryReadGuest(base, address, &value, sizeof(value))) {
    return false;
  }
  value = rex::byte_swap(value);
  return true;
}

std::string_view SafeMovieString(MappedString value) {
  if (!value) {
    return "<null>";
  }
  const char *text = value.GetHostPtr();
  return std::string_view(text, strnlen(text, kMaxMovieNameBytes));
}

std::string_view MovieBaseName(std::string_view path) {
  const std::size_t slash = path.find_last_of("\\/");
  return slash == std::string_view::npos ? path : path.substr(slash + 1);
}

bool IsSplashRelayMovie(std::string_view path) {
  constexpr std::string_view kEaHd = "eahd.bik";
  const std::string_view name = MovieBaseName(path);
  if (name.size() != kEaHd.size()) {
    return false;
  }
  for (std::size_t index = 0; index < name.size(); ++index) {
    char character = name[index];
    if (character >= 'A' && character <= 'Z') {
      character = static_cast<char>(character - 'A' + 'a');
    }
    if (character != kEaHd[index]) {
      return false;
    }
  }
  return true;
}

u32 ReadGuestU32(u8 *base, u32 address) {
  return static_cast<u32>(*rex::memory::GuestPtr<rex::be_u32 *>(base, address));
}

u16 ReadGuestU16(u8 *base, u32 address) {
  return static_cast<u16>(*rex::memory::GuestPtr<rex::be_u16 *>(base, address));
}

u8 ReadGuestU8(u8 *base, u32 address) {
  return *rex::memory::GuestPtr<u8 *>(base, address);
}

void WriteGuestU32(u8 *base, u32 address, u32 value) {
  *rex::memory::GuestPtr<rex::be_u32 *>(base, address) = value;
}

bool IsPlausibleGuestPointer(u32 address) {
  return address >= 0x10000 && (address & 3) == 0;
}

struct MovieSnapshot {
  u32 object = 0;
  u8 active = 0;
  u8 notify = 0;
  u32 f8 = 0;
  u32 f12 = 0;
  u32 f20 = 0;
  u32 f24 = 0;
  u32 f32 = 0;
  u32 f96 = 0;
  u32 f228 = 0;
  u32 f236 = 0;
  u32 f248 = 0;
  u32 f276 = 0;
  u32 f332 = 0;
  u32 f416 = 0;
  u32 f420 = 0;
  u32 f700 = 0;
  u32 f712 = 0;
  u32 f716 = 0;
  u32 f828 = 0;
  u32 f832 = 0;

  bool operator==(const MovieSnapshot &) const = default;
};

struct ScriptSnapshot {
  u32 context = 0;
  u32 f0 = 0;
  u32 f4 = 0;
  u32 f8 = 0;
  u32 f12 = 0;
  u32 f16 = 0;
  u32 f20 = 0;
  u32 f24 = 0;
  u32 f28 = 0;
  u32 f36 = 0;
  u8 completion_latch = 0;
  u8 skip_latch = 0;

  bool operator==(const ScriptSnapshot &) const = default;
};

struct VmSnapshot {
  u32 machine = 0;
  u32 f0 = 0;
  u32 pc = 0;
  u32 f8 = 0;
  u32 f12 = 0;
  u32 f16 = 0;
  u16 f22 = 0;
  u32 next = 0;
  u32 opcode = 0;
  u32 state = 0;
  u8 movie_active = 0;
  u8 movie_notify = 0;

  bool operator==(const VmSnapshot &) const = default;
};

MovieSnapshot ReadMovieSnapshot(u8 *base) {
  MovieSnapshot snapshot;
  snapshot.active = ReadGuestU8(base, kMovieActiveFlag);
  snapshot.notify = ReadGuestU8(base, kMovieNotifyFlag);
  snapshot.object = ReadGuestU32(base, kMovieObjectSlot);
  if (!snapshot.object) {
    return snapshot;
  }
  snapshot.f8 = ReadGuestU32(base, snapshot.object + 8);
  snapshot.f12 = ReadGuestU32(base, snapshot.object + 12);
  snapshot.f20 = ReadGuestU32(base, snapshot.object + 20);
  snapshot.f24 = ReadGuestU32(base, snapshot.object + 24);
  snapshot.f32 = ReadGuestU32(base, snapshot.object + 32);
  snapshot.f96 = ReadGuestU32(base, snapshot.object + 96);
  snapshot.f228 = ReadGuestU32(base, snapshot.object + 228);
  snapshot.f236 = ReadGuestU32(base, snapshot.object + 236);
  snapshot.f248 = ReadGuestU32(base, snapshot.object + 248);
  snapshot.f276 = ReadGuestU32(base, snapshot.object + 276);
  snapshot.f332 = ReadGuestU32(base, snapshot.object + 332);
  snapshot.f416 = ReadGuestU32(base, snapshot.object + 416);
  snapshot.f420 = ReadGuestU32(base, snapshot.object + 420);
  snapshot.f700 = ReadGuestU32(base, snapshot.object + 700);
  snapshot.f712 = ReadGuestU32(base, snapshot.object + 712);
  snapshot.f716 = ReadGuestU32(base, snapshot.object + 716);
  snapshot.f828 = ReadGuestU32(base, snapshot.object + 828);
  snapshot.f832 = ReadGuestU32(base, snapshot.object + 832);
  return snapshot;
}

ScriptSnapshot ReadScriptSnapshot(u8 *base, u32 context) {
  ScriptSnapshot snapshot;
  snapshot.context = context;
  snapshot.completion_latch = ReadGuestU8(base, 0x8267CFC6);
  snapshot.skip_latch = ReadGuestU8(base, 0x8267CFC7);
  if (!context) {
    return snapshot;
  }
  snapshot.f0 = ReadGuestU32(base, context);
  snapshot.f4 = ReadGuestU32(base, context + 4);
  snapshot.f8 = ReadGuestU32(base, context + 8);
  snapshot.f12 = ReadGuestU32(base, context + 12);
  snapshot.f16 = ReadGuestU32(base, context + 16);
  snapshot.f20 = ReadGuestU32(base, context + 20);
  snapshot.f24 = ReadGuestU32(base, context + 24);
  snapshot.f28 = ReadGuestU32(base, context + 28);
  snapshot.f36 = ReadGuestU32(base, context + 36);
  return snapshot;
}

VmSnapshot ReadVmSnapshot(u8 *base, u32 machine) {
  VmSnapshot snapshot;
  snapshot.machine = machine;
  snapshot.movie_active = ReadGuestU8(base, kMovieActiveFlag);
  snapshot.movie_notify = ReadGuestU8(base, kMovieNotifyFlag);
  if (!machine) {
    return snapshot;
  }
  snapshot.f0 = ReadGuestU32(base, machine);
  snapshot.pc = ReadGuestU32(base, machine + 4);
  snapshot.f8 = ReadGuestU32(base, machine + 8);
  snapshot.f12 = ReadGuestU32(base, machine + 12);
  snapshot.f16 = ReadGuestU32(base, machine + 16);
  snapshot.f22 = ReadGuestU16(base, machine + 22);
  snapshot.next = ReadGuestU32(base, machine + 28);
  snapshot.opcode = ReadGuestU32(base, machine + 32);
  snapshot.state = ReadGuestU32(base, machine + 36);
  return snapshot;
}

struct ScriptNativeCall {
  u32 instruction_pc = 0;
  u32 slot = 0;
  u32 flag = 0;
  u32 argc = 0;
  u32 object = 0;
  u32 vtable = 0;
  u32 callback = 0;
  std::array<u32, 16> arguments{};
};

bool ReadScriptNativeCall(u8 *base, const VmSnapshot &snapshot,
                          ScriptNativeCall &call) {
  constexpr u32 kNativeObjectTable = 0x8266C780;
  const auto decode_at = [&](u32 opcode_pc, ScriptNativeCall &decoded) {
    u32 opcode = 0;
    u32 cursor = opcode_pc + 1;
    if (!TryReadGuestU8(base, opcode_pc, opcode) || opcode != 0x22 ||
        !TryReadGuestU8(base, cursor, decoded.slot) ||
        !TryReadGuestU8(base, cursor + 1, decoded.flag) ||
        !TryReadGuestU32(base, cursor + 2, decoded.argc) ||
        decoded.flag > 1 || decoded.argc > decoded.arguments.size()) {
      return false;
    }
    decoded.instruction_pc = opcode_pc;
    cursor += 6;
    for (u32 index = 0; index < decoded.argc; ++index) {
      if (!TryReadGuestU32(base, cursor + index * 4, decoded.arguments[index])) {
        return false;
      }
    }
    if (!TryReadGuestU32(base, kNativeObjectTable + decoded.slot * 4,
                         decoded.object) ||
        !decoded.object ||
        !TryReadGuestU32(base, decoded.object, decoded.vtable) ||
        !decoded.vtable ||
        !TryReadGuestU32(base, decoded.vtable + 0x60, decoded.callback) ||
        !decoded.callback) {
      return false;
    }
    return true;
  };

  if (decode_at(snapshot.pc, call)) {
    return true;
  }
  return snapshot.pc > 1 && decode_at(snapshot.pc - 1, call);
}

std::atomic<bool> host_movie_active{false};
std::atomic<bool> host_movie_splash_relay_pending{false};
std::atomic<bool> host_movie_splash_relay_sent{false};
std::atomic<bool> host_movie_splash_relay_eligible{false};
std::atomic<bool> host_movie_has_cleaned{false};
std::atomic<u32> host_movie_machine{0};
std::atomic<u32> host_movie_context{0};
std::atomic<u32> host_script_truth_context_count{0};
std::atomic<u32> host_script_truth_contexts[kMaxTruthContexts]{};
thread_local u32 current_script_machine = 0;
thread_local u32 current_script_context = 0;

bool AndroidCampaignMovieEnabled() {
#if REX_PLATFORM_ANDROID
  const auto* value = std::getenv("HLEIG_ANDROID_CPU_CAMPAIGN");
  return value && std::strcmp(value, "1") == 0;
#else
  return false;
#endif
}

#if REX_PLATFORM_WIN32 || REX_PLATFORM_ANDROID || defined(HLEIG_PORTABLE_HOSTED_TITLE)
bool PcSubtitleClockEnabled() {
  static const bool enabled = [] {
    const char *value = std::getenv("HLEIG_PC_SUBTITLE_CLOCK");
    return value && std::strcmp(value, "1") == 0;
  }();
  return enabled;
}

std::mutex campaign_movie_mutex;
HleigCampaignMovie campaign_movie{};
bool campaign_movie_active = false;
std::atomic<bool> pc_subtitle_active{false};
std::atomic<u32> pc_subtitle_last_frame{0};

void EndPcSubtitleClock() {
  if (pc_subtitle_active.exchange(false)) {
    {
      const std::lock_guard lock(campaign_movie_mutex);
      campaign_movie_active = false;
    }
    if (PcSubtitleClockEnabled()) {
      std::fputs("HLEIG_CAPTION end\n", stdout);
      std::fflush(stdout);
    }
  }
}

void StartPcSubtitleClock(std::string_view path) {
#if REX_PLATFORM_WIN32
  const bool export_clock = GetEnvironmentVariableW(L"HLEIG_WINDOWS_CPU_CAMPAIGN", nullptr, 0) != 0;
#else
#if defined(HLEIG_PORTABLE_HOSTED_TITLE)
  const char* mode = std::getenv("HLEIG_PORTABLE_CAMPAIGN");
  const bool export_clock = mode && std::strcmp(mode, "1") == 0;
#else
  const bool export_clock = AndroidCampaignMovieEnabled();
#endif
#endif
  if (!export_clock && !PcSubtitleClockEnabled()) return;
  const auto name = MovieBaseName(path);
  if (name.empty() || name.find_first_not_of(
          "ABCDEFGHIJKLMNOPQRSTUVWXYZabcdefghijklmnopqrstuvwxyz0123456789_.") !=
          std::string_view::npos) {
    return;
  }
  if (export_clock && name.size() < sizeof(campaign_movie.name)) {
    const std::lock_guard lock(campaign_movie_mutex);
    std::memset(campaign_movie.name, 0, sizeof(campaign_movie.name));
    std::memcpy(campaign_movie.name, name.data(), name.size());
    ++campaign_movie.sequence;
    campaign_movie.milliseconds = 0;
    campaign_movie_active = true;
  }
  pc_subtitle_last_frame = 0;
  if (PcSubtitleClockEnabled()) {
    std::fprintf(stdout, "HLEIG_CAPTION start %.*s\n", static_cast<int>(name.size()),
                 name.data());
    std::fflush(stdout);
  }
  pc_subtitle_active = true;
}

void UpdatePcSubtitleClock(u8 *base, u32 handle) {
  if (!pc_subtitle_active.load(std::memory_order_relaxed) || !handle) {
    return;
  }
  u32 frame = 0;
  if (!TryReadGuestU32(base, handle + 12, frame) || !frame ||
      pc_subtitle_last_frame.exchange(frame) == frame) {
    return;
  }
  u32 numerator = 0;
  u32 denominator = 0;
  if (!TryReadGuestU32(base, handle + 20, numerator) ||
      !TryReadGuestU32(base, handle + 24, denominator) || !numerator ||
      !denominator || frame > 1000000 || denominator > 1000000) {
    return;
  }
  const u64 milliseconds = u64{frame - 1} * 1000 * denominator / numerator;
  {
    const std::lock_guard lock(campaign_movie_mutex);
    if (campaign_movie_active) campaign_movie.milliseconds = static_cast<uint32_t>(milliseconds);
  }
  if (PcSubtitleClockEnabled()) {
    std::fprintf(stdout, "HLEIG_CAPTION time %llu\n",
                 static_cast<unsigned long long>(milliseconds));
    std::fflush(stdout);
  }
}
#endif

void MovieTrace(const char *format, ...) {
#if REX_PLATFORM_ANDROID
  va_list arguments;
  va_start(arguments, format);
  __android_log_vprint(ANDROID_LOG_INFO, "HLEIG-MOVIE", format, arguments);
  va_end(arguments);
#else
  va_list arguments;
  va_start(arguments, format);
  std::vfprintf(stderr, format, arguments);
  std::fputc('\n', stderr);
  va_end(arguments);
#endif
}

constexpr u32 kMovieScriptStartReturn = 0x8243F224;
constexpr u32 kMovieScriptDispatchReturn = 0x823F1A2C;
constexpr u32 kMovieScriptSelector = 0x0B32;
constexpr u32 kMovieScriptPredicate = 0x8243E3A8;
constexpr u32 kMovieScriptThunk = 0x82476D88;
constexpr u32 kMovieScriptBank = 0x82531C30 + ((kMovieScriptSelector >> 5) & 0x7F8);
constexpr u32 kMovieScriptBankOffset = (kMovieScriptSelector << 2) & 0x3FC;
constexpr auto kMovieScriptHandoffWindow = std::chrono::seconds(8);

enum class HostedMovieScriptScope {
  kLegacy,
  kChapter3CEntry,
  kChapter3CManual,
  kChapter3CNext,
  kAct13Entry,
  kAct13Manual,
  kAct13Next,
};

HostedMovieScriptScope ScopedMovieScriptRoute(std::string_view path, u32 caller, u32 vm,
                                             u32 pending_manual_vm,
                                             [[maybe_unused]] u32 act13_manual_vm) {
  using Scope = HostedMovieScriptScope;
  if (caller != kMovieScriptStartReturn || !vm) return Scope::kLegacy;
  const auto name = MovieBaseName(path);
#if REX_PLATFORM_ANDROID && defined(HLEIG_GODOT_STATE_BRIDGE)
  if (name == "Comic1_3.bik") return Scope::kAct13Entry;
  if (name == "HCManual1.bik" && act13_manual_vm == vm) return Scope::kAct13Manual;
#endif
  if (name == "Comic1_4.bik") return Scope::kAct13Next;
  if (name == "Comic3C_1.bik") return Scope::kChapter3CEntry;
  if (name == "Comic3C_2.bik") return Scope::kChapter3CNext;
  if (name == "HCManual3.bik" && pending_manual_vm == vm) return Scope::kChapter3CManual;
  return Scope::kLegacy;
}

struct HostedMovieScriptState {
  u64 generation = 0;
  u32 instance = 0;
  u32 frames = 0;
  u32 vm = 0;
  HostedMovieScriptScope scope = HostedMovieScriptScope::kLegacy;
  Clock::time_point finished{};
  bool delivered = false;

  bool Owns(u8* base, u32 candidate) const {
    u32 active = 0, object = 0, count = 0, frame = 0;
    return candidate && candidate == instance && frames && vm &&
           TryReadGuestU32(base, kMovieObjectSlot, object) && object == instance &&
           TryReadGuestU8(base, kMovieActiveFlag, active) && active == 1 &&
           TryReadGuestU32(base, instance + 8, count) && count == frames &&
           TryReadGuestU32(base, instance + 12, frame) && frame >= 1 && frame <= count;
  }
};

thread_local HostedMovieScriptState hosted_movie_script;
thread_local u64 next_hosted_movie_generation = 0;
thread_local u32 pending_3c_manual_vm = 0;
thread_local u32 pending_act13_manual_vm = 0;

void RetireHostedMovieScript(const char* reason) {
  if (hosted_movie_script.generation && MovieTraceEnabled()) {
    MovieTrace("host script movie retired generation=%llu object=%08X reason=%s delivered=%u",
               static_cast<unsigned long long>(hosted_movie_script.generation),
               hosted_movie_script.instance, reason, hosted_movie_script.delivered ? 1 : 0);
  }
  hosted_movie_script = {};
}

bool ArmHostedMovieScript(u8* base, u32 vm, HostedMovieScriptScope scope) {
  u32 object = 0, count = 0;
  if (!vm || !TryReadGuestU32(base, kMovieObjectSlot, object) ||
      !IsPlausibleGuestPointer(object) || object > UINT32_MAX - 836 ||
      !TryReadGuestU32(base, object + 8, count) || !count) return false;
  hosted_movie_script = {++next_hosted_movie_generation, object, count, vm, scope};
  return hosted_movie_script.Owns(base, object);
}

bool ValidateMovieScriptResult(u32 result) {
  if (!IsPlausibleGuestPointer(result) || result > UINT32_MAX - 28) return false;
  const u64 begin = static_cast<u64>(result) + 20;
  const u64 movie_begin = hosted_movie_script.instance;
  if (begin < movie_begin + 836 && begin + 8 > movie_begin) return false;
  return true;
}

void TraceMovieSnapshot(const char *tag, const MovieSnapshot &snapshot) {
  MovieTrace(
      "%s object=0x%08X active=%u notify=%u "
      "+8=%u +12=%u +20=%u +24=%u +32=0x%08X +96=%u "
      "+228=%u +236=%u +248=%u +276=%u +332=%u "
      "+416=%u +420=%u +700=%u +712=%u +716=%u +828=%u +832=%u",
      tag, snapshot.object, snapshot.active, snapshot.notify, snapshot.f8,
      snapshot.f12, snapshot.f20, snapshot.f24, snapshot.f32, snapshot.f96,
      snapshot.f228, snapshot.f236, snapshot.f248, snapshot.f276,
      snapshot.f332, snapshot.f416, snapshot.f420, snapshot.f700,
      snapshot.f712, snapshot.f716, snapshot.f828, snapshot.f832);
}

void TraceScriptSnapshot(const char *tag, const ScriptSnapshot &snapshot) {
  MovieTrace("%s context=0x%08X +0=%u +4=%u +8=%u +12=%u +16=%u "
             "+20=%u +24=%u +28=%u +36=0x%08X completion_latch=%u "
             "skip_latch=%u",
             tag, snapshot.context, snapshot.f0, snapshot.f4, snapshot.f8,
             snapshot.f12, snapshot.f16, snapshot.f20, snapshot.f24,
             snapshot.f28, snapshot.f36, snapshot.completion_latch,
             snapshot.skip_latch);
}

void TraceVmSnapshot(const char *tag, const VmSnapshot &snapshot) {
  MovieTrace("%s machine=0x%08X +0=0x%08X pc=0x%08X +8=0x%08X "
             "+12=0x%08X +16=%u +22=%u next=0x%08X opcode=%u state=%u "
             "movie_active=%u movie_notify=%u",
             tag, snapshot.machine, snapshot.f0, snapshot.pc, snapshot.f8,
             snapshot.f12, snapshot.f16, snapshot.f22, snapshot.next,
             snapshot.opcode, snapshot.state, snapshot.movie_active,
             snapshot.movie_notify);
}

void TraceScriptNativeCall(const char *tag, const ScriptNativeCall &call,
                           const VmSnapshot &before, const VmSnapshot &after,
                           u32 result) {
  char arguments[16 * 9 + 1]{};
  std::size_t argument_offset = 0;
  const u32 argument_count =
      std::min(call.argc, static_cast<u32>(call.arguments.size()));
  for (u32 index = 0;
       index < argument_count && argument_offset + 9 < sizeof(arguments);
       ++index) {
    const int written = std::snprintf(
        arguments + argument_offset, sizeof(arguments) - argument_offset, "%s%08X",
        index ? "," : "", call.arguments[index]);
    if (written <= 0) {
      break;
    }
    argument_offset += static_cast<std::size_t>(written);
  }
#if REX_PLATFORM_ANDROID
  __android_log_print(
      ANDROID_LOG_INFO, "HLEIG-SCRIPT-TRACE",
      "event=script_native tag=%s machine=%08X instruction_pc=%08X before_pc=%08X "
      "after_pc=%08X slot=%u flag=%u argc=%u object=%08X vtable=%08X callback=%08X "
      "args=%s result=%08X",
      tag, before.machine, call.instruction_pc, before.pc, after.pc, call.slot,
      call.flag, call.argc, call.object, call.vtable, call.callback, arguments,
      result);
#else
  std::fprintf(
      stderr,
      "event=script_native tag=%s machine=%08X instruction_pc=%08X before_pc=%08X "
      "after_pc=%08X slot=%u flag=%u argc=%u object=%08X vtable=%08X callback=%08X "
      "args=%s result=%08X\n",
      tag, before.machine, call.instruction_pc, before.pc, after.pc, call.slot,
      call.flag, call.argc, call.object, call.vtable, call.callback, arguments,
      result);
#endif
}

void TraceGuestHex(const char *tag, u8 *base, u32 address, u32 count) {
  if (!address) {
    MovieTrace("%s address=0x00000000 <null>", tag);
    return;
  }
  char text[3 * 72 + 1]{};
  char *cursor = text;
  const u32 limit = count < 72 ? count : 72;
  for (u32 index = 0; index < limit; ++index) {
    const int written = snprintf(cursor, 4, "%02X ", ReadGuestU8(base, address + index));
    if (written != 3) {
      break;
    }
    cursor += 3;
  }
  MovieTrace("%s address=0x%08X bytes=%s", tag, address, text);
}

void TraceScriptStack(const char *tag, u8 *base, u32 machine) {
  if (!machine) {
    MovieTrace("%s machine=0x00000000", tag);
    return;
  }
  const u16 count = ReadGuestU16(base, machine + 22);
  const u32 values = ReadGuestU32(base, machine + 12);
  const u32 types = ReadGuestU32(base, machine + 16);
  MovieTrace("%s machine=0x%08X count=%u values=0x%08X types=0x%08X", tag,
             machine, count, values, types);
  const u16 start = count > 6 ? static_cast<u16>(count - 6) : 0;
  for (u16 index = start; index < count; ++index) {
    MovieTrace("%s slot=%u type=%u value=0x%08X", tag, index,
               ReadGuestU8(base, types + index),
               ReadGuestU32(base, values + index * 4));
  }
}

void TraceSplashRoot(const char *tag, u8 *base, u32 call_frame, u32 lr) {
  const u32 argument_block =
      call_frame ? ReadGuestU32(base, call_frame + 12) : 0;
  const u32 arg0 =
      argument_block ? ReadGuestU32(base, argument_block) : 0;
  const u32 root = ReadGuestU32(base, kSplashRootSlot);
  if (!root) {
    MovieTrace("%s lr=0x%08X frame=0x%08X arg0=0x%08X root=0x00000000",
               tag, lr, call_frame, arg0);
    return;
  }
  const u32 vtable = ReadGuestU32(base, root);
  const u32 engine = ReadGuestU32(base, root + 20);
  const u32 selector =
      engine ? (ReadGuestU32(base, engine + 2400) & 0xFF) : 0xFF;
  const u32 manager = ReadGuestU32(base, kUserSigninStates);
  u32 slots[4]{};
  if (manager) {
    for (u32 index = 0; index < 4; ++index) {
      slots[index] = ReadGuestU32(base, manager + 4 + index * 4);
    }
  }
  const u8 state_24 = ReadGuestU8(base, root + 24);
  const u8 state_25 = ReadGuestU8(base, root + 25);
  const u8 state_384 = ReadGuestU8(base, root + 384);
  const u8 state_385 = ReadGuestU8(base, root + 385);
  const u32 state_388 = ReadGuestU32(base, root + 388);
  MovieTrace("%s lr=0x%08X frame=0x%08X arg0=0x%08X root=0x%08X "
             "vtable=0x%08X "
             "vtable_ok=%u +24=%u +25=%u +384=%u +385=%u +388=%u "
             "+395[0..3]=%02X%02X%02X%02X engine=0x%08X selector=%u "
             "manager=0x%08X slots=%08X,%08X,%08X,%08X movie_active=%u "
             "movie_notify=%u",
             tag, lr, call_frame, arg0, root, vtable,
             vtable == kSplashVtable ? 1 : 0, state_24, state_25, state_384,
             state_385, state_388,
             ReadGuestU8(base, root + 395), ReadGuestU8(base, root + 396),
             ReadGuestU8(base, root + 397), ReadGuestU8(base, root + 398),
             engine, selector, manager, slots[0], slots[1], slots[2], slots[3],
             ReadGuestU8(base, kMovieActiveFlag),
             ReadGuestU8(base, kMovieNotifyFlag));
}

struct TruthContext {
  u32 context = 0;
  u32 arg0 = 0;
};

TruthContext FindLiveTruthContext(u8 *base, u32 preferred_context) {
  const u32 truth_count = host_script_truth_context_count.load();
  const u32 scan_count =
      truth_count < kMaxTruthContexts ? truth_count : kMaxTruthContexts;
  for (u32 index = 1; index <= scan_count; ++index) {
    const u32 slot = (truth_count - index) % kMaxTruthContexts;
    const u32 candidate = host_script_truth_contexts[slot].load();
    if (!IsPlausibleGuestPointer(candidate)) {
      continue;
    }
    const u32 inner = ReadGuestU32(base, candidate + 12);
    const u32 arg0 =
        IsPlausibleGuestPointer(inner) ? ReadGuestU32(base, inner) : 0;
    if (arg0) {
      return {candidate, arg0};
    }
  }
  if (!preferred_context) {
    return {};
  }
  constexpr u32 kScanRadius = 0x20000;
  const u32 start =
      preferred_context > kScanRadius ? preferred_context - kScanRadius : 0;
  const u32 end = preferred_context + kScanRadius;
  for (u32 candidate = start; candidate < end; candidate += 4) {
    const u32 inner = ReadGuestU32(base, candidate + 12);
    if (!IsPlausibleGuestPointer(inner)) {
      continue;
    }
    const u32 arg0 = ReadGuestU32(base, inner);
    if (arg0) {
      return {candidate, arg0};
    }
  }
  return {};
}

template <typename Fn> auto ElapsedMicroseconds(Fn &&function) {
  const auto start = Clock::now();
  const auto result = function();
  const auto elapsed = std::chrono::duration_cast<std::chrono::microseconds>(
      Clock::now() - start);
  return std::pair{result, elapsed.count()};
}

void CountDecodeCall(bool huffman) {
  static thread_local Clock::time_point window_start = Clock::now();
  static thread_local u64 transform_calls = 0;
  static thread_local u64 huffman_calls = 0;
  if (huffman) {
    ++huffman_calls;
  } else {
    ++transform_calls;
  }

  const auto now = Clock::now();
  if (now - window_start < std::chrono::seconds(1)) {
    return;
  }
  const auto elapsed =
      std::chrono::duration_cast<std::chrono::milliseconds>(now - window_start);
  MovieTrace("decode window transform=%llu huffman=%llu elapsed_ms=%lld",
             static_cast<unsigned long long>(transform_calls),
             static_cast<unsigned long long>(huffman_calls),
             static_cast<long long>(elapsed.count()));
  transform_calls = 0;
  huffman_calls = 0;
  window_start = now;
}

void CountPumpCall(bool wait_result, u64 busy_us) {
  static thread_local Clock::time_point window_start = Clock::now();
  static thread_local u64 pump_calls = 0;
  static thread_local u64 wait_calls = 0;
  static thread_local u64 ready_calls = 0;
  static thread_local u64 busy_total_us = 0;
  ++pump_calls;
  if (wait_result) {
    ++wait_calls;
  } else {
    ++ready_calls;
  }
  busy_total_us += busy_us;

  const auto now = Clock::now();
  if (now - window_start < std::chrono::seconds(1)) {
    return;
  }
  const auto elapsed =
      std::chrono::duration_cast<std::chrono::milliseconds>(now - window_start);
  MovieTrace("pump window calls=%llu wait=%llu ready=%llu busy_us=%llu "
             "elapsed_ms=%lld",
             static_cast<unsigned long long>(pump_calls),
             static_cast<unsigned long long>(wait_calls),
             static_cast<unsigned long long>(ready_calls),
             static_cast<unsigned long long>(busy_total_us),
             static_cast<long long>(elapsed.count()));
  pump_calls = 0;
  wait_calls = 0;
  ready_calls = 0;
  busy_total_us = 0;
  window_start = now;
}

} // namespace

#if REX_PLATFORM_WIN32 || REX_PLATFORM_ANDROID || defined(HLEIG_PORTABLE_HOSTED_TITLE)
#if REX_PLATFORM_WIN32
#define HLEIG_MOVIE_EXPORT __declspec(dllexport)
#else
#define HLEIG_MOVIE_EXPORT __attribute__((visibility("default")))
#endif
extern "C" HLEIG_MOVIE_EXPORT bool hleig_hosted_campaign_read_movie(HleigCampaignMovie* movie) {
  if (!movie) return false;
  const std::lock_guard lock(campaign_movie_mutex);
  if (!campaign_movie_active) return false;
  *movie = campaign_movie;
  return true;
}
#undef HLEIG_MOVIE_EXPORT
#endif

namespace ds_ignition {

void ResetHostedMoviePresentation() {
  finish_story_boot_movie = false;
  host_movie_active = false;
  host_movie_splash_relay_pending = false;
#if REX_PLATFORM_WIN32 || REX_PLATFORM_ANDROID || defined(HLEIG_PORTABLE_HOSTED_TITLE)
  EndPcSubtitleClock();
#endif
}

HostedMovieEosQuery BeforeHostedMovieEosQuery(
    u8* base, u32 vm, u32 selector, u32 result, u32 caller) {
  auto& movie = hosted_movie_script;
  if (!movie.generation || movie.finished == Clock::time_point{} ||
      selector != kMovieScriptSelector || caller != kMovieScriptDispatchReturn ||
      vm != movie.vm || Clock::now() - movie.finished >= kMovieScriptHandoffWindow ||
      !ValidateMovieScriptResult(result) ||
      !movie.Owns(base, movie.instance)) return {};
  u32 vtable = 0, entry = 0, bank = 0, callback = 0;
  if (!TryReadGuestU32(base, vm, vtable) || !IsPlausibleGuestPointer(vtable) ||
      vtable > UINT32_MAX - 16 || !TryReadGuestU32(base, vtable + 12, entry) ||
      entry != kMovieScriptThunk || !TryReadGuestU32(base, kMovieScriptBank, bank) ||
      !IsPlausibleGuestPointer(bank) || bank > UINT32_MAX - kMovieScriptBankOffset - 4 ||
      !TryReadGuestU32(base, bank + kMovieScriptBankOffset, callback) ||
      callback != kMovieScriptPredicate) return {};
  return {movie.generation, result};
}

void AfterHostedMovieEosQuery(u8* base, HostedMovieEosQuery query) {
  auto& movie = hosted_movie_script;
  if (!query.generation || query.generation != movie.generation ||
      !movie.Owns(base, movie.instance) || !ValidateMovieScriptResult(query.result)) return;
  u32 result = 0, type = 0;
  if (!TryReadGuestU32(base, query.result + 20, result) ||
      !TryReadGuestU32(base, query.result + 24, type) || type != 2 || result > 1) return;
  if (result == 0) {
    u8* target = rex::memory::GuestPtr<u8*>(base, query.result + 20);
    std::size_t writable = 0;
    auto access = rex::memory::PageAccess::kNoAccess;
    if (!rex::memory::QueryProtect(target, writable, access) || writable < sizeof(u32) ||
        (static_cast<u8>(access) & static_cast<u8>(rex::memory::PageAccess::kReadWrite)) !=
            static_cast<u8>(rex::memory::PageAccess::kReadWrite)) return;
    WriteGuestU32(base, query.result + 20, 1);
  }
  if (!movie.delivered && MovieTraceEnabled()) {
    MovieTrace("host script movie EOS delivered generation=%llu object=%08X vm=%08X context=%08X native=%u result=1",
               static_cast<unsigned long long>(movie.generation), movie.instance, movie.vm,
               query.result, result);
  }
  movie.delivered = true;
}

}  // namespace ds_ignition

REX_EXTERN(__imp__sub_824AE9B8);
REX_EXTERN(__imp__sub_824AE918);
REX_EXTERN(__imp__sub_824AE890);
REX_EXTERN(__imp__sub_824AE830);
REX_EXTERN(__imp__sub_824E5D08);
REX_EXTERN(__imp__sub_824AE768);
REX_EXTERN(__imp__sub_8243F800);
REX_EXTERN(__imp__sub_8243F820);
REX_EXTERN(__imp__sub_8243D9D0);
REX_EXTERN(__imp__sub_8243EC40);
REX_EXTERN(__imp__sub_8243EC80);
REX_EXTERN(__imp__sub_8243DE28);
REX_EXTERN(__imp__sub_8243F1F8);
REX_EXTERN(__imp__sub_824C19C8);
REX_EXTERN(__imp__sub_824C1E58);
REX_EXTERN(__imp__sub_8211E700);
REX_EXTERN(__imp__sub_823EC8B8);
REX_EXTERN(__imp__sub_823EC930);
REX_EXTERN(__imp__sub_823F0E68);
REX_EXTERN(__imp__sub_824C03E0);
REX_EXTERN(__imp__sub_8214A5A0);

REX_HOOK_RAW(sub_823F0E68) {
  const u32 machine = ctx.r3.u32;
  const bool script_native_trace = ScriptNativeTraceEnabled();
  static thread_local u32 script_native_records = 0;
  VmSnapshot native_before;
  ScriptNativeCall native_call;
  bool native_call_valid = false;
  if (script_native_trace) {
    native_before = ReadVmSnapshot(base, machine);
    native_call_valid = ReadScriptNativeCall(base, native_before, native_call);
  }
  RuntimeScriptProbeTick();
  if (!MovieTraceEnabled()) {
    __imp__sub_823F0E68(ctx, base);
    if (script_native_trace && native_call_valid && script_native_records < 128) {
      const VmSnapshot after = ReadVmSnapshot(base, machine);
      TraceScriptNativeCall("after", native_call, native_before, after,
                            ctx.r3.u32);
      ++script_native_records;
    }
    return;
  }
  static thread_local VmSnapshot last_snapshot;
  static thread_local auto last_sample = Clock::time_point{};
  static thread_local u32 transitions = 0;
  const VmSnapshot before = ReadVmSnapshot(base, machine);
  __imp__sub_823F0E68(ctx, base);
  const VmSnapshot after = ReadVmSnapshot(base, machine);
  if (script_native_trace && native_call_valid && script_native_records < 128) {
    TraceScriptNativeCall("after", native_call, native_before, after, ctx.r3.u32);
    ++script_native_records;
  }
  const auto now = Clock::now();
  const bool state_changed =
      before.state != after.state || before.movie_active != after.movie_active ||
      before.movie_notify != after.movie_notify;
  const bool script_changed =
      machine == current_script_machine &&
      (last_snapshot.machine != machine || last_snapshot.pc != after.pc ||
       last_snapshot.next != after.next);
  if (transitions < 96 &&
      (state_changed || script_changed ||
       now - last_sample >= std::chrono::seconds(1))) {
    MovieTrace("vm hook transition=%u", transitions);
    TraceVmSnapshot("vm before", before);
    if (MovieStackTraceEnabled()) {
      TraceGuestHex("vm pc window",
                    base, before.pc > 32 ? before.pc - 32 : before.pc, 64);
    }
    TraceVmSnapshot("vm after", after);
    if (MovieStackTraceEnabled() && before.next) {
      TraceGuestHex("vm next window", base, before.next, 24);
    }
    ++transitions;
    last_sample = now;
  }
  last_snapshot = after;
}

REX_HOOK_RAW(sub_8211E700) {
  if (!MovieStackTraceEnabled() || ctx.r3.u32 != current_script_machine) {
    __imp__sub_8211E700(ctx, base);
    return;
  }
  const u32 machine = ctx.r3.u32;
  static std::atomic<u32> early_calls{0};
  static std::atomic<u32> late_calls{0};
  const bool late = host_movie_has_cleaned.load();
  const u32 call = late ? late_calls.fetch_add(1, std::memory_order_relaxed)
                        : early_calls.fetch_add(1, std::memory_order_relaxed);
  const bool trace = late ? call < 128 : call < 64;
  if (trace) {
    MovieTrace("script pop enter count=%u", ctx.r4.u32);
    TraceScriptStack("script pop before", base, machine);
  }
  __imp__sub_8211E700(ctx, base);
  if (trace) {
    TraceScriptStack("script pop after", base, machine);
  }
}

REX_HOOK_RAW(sub_823EC8B8) {
  if (!MovieStackTraceEnabled() || ctx.r3.u32 != current_script_machine) {
    __imp__sub_823EC8B8(ctx, base);
    return;
  }
  const u32 machine = ctx.r3.u32;
  static std::atomic<u32> early_calls{0};
  static std::atomic<u32> late_calls{0};
  const bool late = host_movie_has_cleaned.load();
  const u32 call = late ? late_calls.fetch_add(1, std::memory_order_relaxed)
                        : early_calls.fetch_add(1, std::memory_order_relaxed);
  const bool trace = late ? call < 128 : call < 64;
  if (trace) {
    MovieTrace("script push3 value=0x%08X call=%u", ctx.r4.u32, call);
    TraceScriptStack("script push3 before", base, machine);
  }
  __imp__sub_823EC8B8(ctx, base);
  if (trace) {
    TraceScriptStack("script push3 after", base, machine);
  }
}

REX_HOOK_RAW(sub_823EC930) {
  if (!MovieStackTraceEnabled() || ctx.r3.u32 != current_script_machine) {
    __imp__sub_823EC930(ctx, base);
    return;
  }
  const u32 machine = ctx.r3.u32;
  static std::atomic<u32> early_calls{0};
  static std::atomic<u32> late_calls{0};
  const bool late = host_movie_has_cleaned.load();
  const u32 call = late ? late_calls.fetch_add(1, std::memory_order_relaxed)
                        : early_calls.fetch_add(1, std::memory_order_relaxed);
  const bool trace = late ? call < 128 : call < 64;
  if (trace) {
    MovieTrace("script push2 value=0x%08X call=%u", ctx.r4.u32, call);
    TraceScriptStack("script push2 before", base, machine);
  }
  __imp__sub_823EC930(ctx, base);
  if (trace) {
    TraceScriptStack("script push2 after", base, machine);
  }
}

REX_HOOK_RAW(sub_8243F820) {
  if (!MovieStackTraceEnabled()) {
    __imp__sub_8243F820(ctx, base);
    return;
  }
  const u32 call_frame = ctx.r4.u32;
  const u32 lr = static_cast<u32>(ctx.lr);
  TraceSplashRoot("splash enter before", base, call_frame, lr);
  __imp__sub_8243F820(ctx, base);
  TraceSplashRoot("splash enter after", base, call_frame, lr);
}

REX_HOOK_RAW(sub_8243F800) {
  if (!MovieStackTraceEnabled()) {
    __imp__sub_8243F800(ctx, base);
    return;
  }
  const u32 call_frame = ctx.r4.u32;
  const u32 lr = static_cast<u32>(ctx.lr);
  TraceSplashRoot("splash exit before", base, call_frame, lr);
  __imp__sub_8243F800(ctx, base);
  TraceSplashRoot("splash exit after", base, call_frame, lr);
}

REX_HOOK_RAW(sub_824C03E0) {
  const u32 object = ctx.r3.u32;
  if (!object) {
    __imp__sub_824C03E0(ctx, base);
    return;
  }
  const u32 engine = ReadGuestU32(base, object + 20);
  const bool bypass_signin_gate =
      engine && host_movie_splash_relay_sent.load() &&
      !host_movie_has_cleaned.load();
  if (!MovieStackTraceEnabled() && !bypass_signin_gate) {
    __imp__sub_824C03E0(ctx, base);
    return;
  }
  u32 selector = 0;
  u32 signin_state_address = 0;
  u32 original_signin_state = 0;
  if (bypass_signin_gate) {
    selector = ReadGuestU32(base, engine + 2400) & 0xFF;
    const u32 manager = ReadGuestU32(base, kUserSigninStates);
    if (selector < 4 && IsPlausibleGuestPointer(manager)) {
      signin_state_address = manager + 4 + selector * 4;
      original_signin_state = ReadGuestU32(base, signin_state_address);
      WriteGuestU32(base, signin_state_address, 0);
    }
  }
  static std::atomic<u32> calls{0};
  static std::atomic<u32> bypass_calls{0};
  const u32 call = calls.fetch_add(1, std::memory_order_relaxed);
  const u32 bypass_call =
      bypass_signin_gate
          ? bypass_calls.fetch_add(1, std::memory_order_relaxed)
          : 0;
  if (signin_state_address && bypass_call < 40 && MovieTraceEnabled()) {
    MovieTrace("splash signin gate bypass begin call=%u selector=%u "
               "state=0x%08X address=0x%08X",
               call, selector, original_signin_state, signin_state_address);
  }
  const u8 before_24 = ReadGuestU8(base, object + 24);
  const u8 before_25 = ReadGuestU8(base, object + 25);
  const u32 before_388 = ReadGuestU32(base, object + 388);
  const u8 before_384 = ReadGuestU8(base, object + 384);
  const u8 before_395 = ReadGuestU8(base, object + 395);
  const MovieSnapshot before_movie = ReadMovieSnapshot(base);
  static u8 last_24 = 0xFF;
  static u8 last_25 = 0xFF;
  static u8 last_384 = 0xFF;
  static u8 last_395 = 0xFF;
  static u32 last_388 = 0xFFFFFFFFu;
  static u32 last_movie_active = 0xFFFFFFFFu;
  const bool cleaned = host_movie_has_cleaned.load();
  static std::atomic<u32> cleaned_calls{0};
  const u32 cleaned_call =
      cleaned ? cleaned_calls.fetch_add(1, std::memory_order_relaxed) : 0;
  const bool changed =
      before_24 != last_24 || before_25 != last_25 ||
      before_384 != last_384 || before_388 != last_388 ||
      before_395 != last_395 ||
      before_movie.active != last_movie_active;
  const bool trace =
      MovieStackTraceEnabled() &&
      (call < 96 || cleaned_call < 96 || changed);
  if (trace) {
    MovieTrace("splash tick enter call=%u object=0x%08X +24=%u +25=%u "
               "+384=%u +388=%u +395=%u movie_active=%u movie_notify=%u "
               "cleaned=%u",
               call, object, before_24, before_25, before_384, before_388,
               before_395, before_movie.active, before_movie.notify,
               cleaned ? 1 : 0);
  }
  __imp__sub_824C03E0(ctx, base);
  if (signin_state_address) {
    WriteGuestU32(base, signin_state_address, original_signin_state);
    if (bypass_call < 40 && MovieTraceEnabled()) {
      MovieTrace("splash signin gate bypass end call=%u +24=%u +25=%u "
                 "+384=%u +388=%u cleaned=%u",
                 call, ReadGuestU8(base, object + 24),
                 ReadGuestU8(base, object + 25),
                 ReadGuestU8(base, object + 384),
                 ReadGuestU32(base, object + 388),
                 host_movie_has_cleaned.load() ? 1 : 0);
    }
  }
  const MovieSnapshot after_movie = ReadMovieSnapshot(base);
  if (trace) {
    MovieTrace("splash tick exit call=%u +24=%u +25=%u +384=%u +388=%u "
               "+395=%u movie_active=%u movie_notify=%u",
               call, ReadGuestU8(base, object + 24),
               ReadGuestU8(base, object + 25),
               ReadGuestU8(base, object + 384),
               ReadGuestU32(base, object + 388),
               ReadGuestU8(base, object + 395), after_movie.active,
               after_movie.notify);
  }
  last_24 = ReadGuestU8(base, object + 24);
  last_25 = ReadGuestU8(base, object + 25);
  last_384 = ReadGuestU8(base, object + 384);
  last_388 = ReadGuestU32(base, object + 388);
  last_395 = ReadGuestU8(base, object + 395);
  last_movie_active = after_movie.active;
}

REX_HOOK_RAW(sub_8214A5A0) {
#if REX_PLATFORM_ANDROID
  static const bool suppress = [] {
    char value[PROP_VALUE_MAX]{};
    if (__system_property_get("debug.hleig.signin_ui", value) > 0) {
      return std::strcmp(value, "0") != 0;
    }
    return true;
  }();
  if (suppress) {
    if (MovieTraceEnabled()) {
      MovieTrace("suppressed XamShowSigninUI; reporting local no-UI completion");
    }
    // The title treats zero as a cancelled sign-in and emits the recurring
    // status warning. A nonzero result is the local, already-signed-in path.
    ctx.r3.u64 = 1;
    return;
  }
#endif
  __imp__sub_8214A5A0(ctx, base);
}

REX_HOOK_RAW(sub_824C1E58) {
  if (MovieTraceEnabled() && ctx.r3.u32) {
    static std::atomic<u32> call_count{0};
    if (call_count.fetch_add(1, std::memory_order_relaxed) < 8) {
      MovieTrace("input manager enter object=0x%08X mode460=%u mode462=%u "
                 "r4=0x%08X r5=0x%08X",
                 ctx.r3.u32, ReadGuestU8(base, ctx.r3.u32 + 460),
                 ReadGuestU8(base, ctx.r3.u32 + 462), ctx.r4.u32, ctx.r5.u32);
    }
  }
  __imp__sub_824C1E58(ctx, base);
}

REX_HOOK_RAW(sub_824C19C8) {
#if REX_PLATFORM_ANDROID && defined(HLEIG_GODOT_STATE_BRIDGE)
  const bool observe_movie_buttons = ctx.r4.u32 && host_movie_active.load();
  const u16 movie_buttons = observe_movie_buttons ? ReadGuestU16(base, ctx.r4.u32 + 4) : 0;
#endif
  if (MovieTraceEnabled() && ctx.r4.u32) {
    const u16 buttons = ReadGuestU16(base, ctx.r4.u32 + 4);
    static std::atomic<u16> last_a_buttons{0};
    const u16 a_buttons = buttons & 0x1000;
    if (last_a_buttons.exchange(a_buttons, std::memory_order_relaxed) !=
        a_buttons) {
      MovieTrace("title input A changed buttons=0x%04X mode460=%u mode462=%u",
                 buttons, ReadGuestU8(base, ctx.r3.u32 + 460),
                 ReadGuestU8(base, ctx.r3.u32 + 462));
    }
  }
  __imp__sub_824C19C8(ctx, base);
#if REX_PLATFORM_ANDROID && defined(HLEIG_GODOT_STATE_BRIDGE)
  if (observe_movie_buttons) ds_ignition::ObserveHostedMovieButtons(movie_buttons);
#endif
}

REX_HOOK_RAW(sub_8243DE28) {
  if (MovieTraceEnabled()) {
    MovieTrace("movie completion callback enter machine=0x%08X context=0x%08X",
               ctx.r3.u32, ctx.r4.u32);
    TraceScriptSnapshot("completion callback before",
                        ReadScriptSnapshot(base, ctx.r4.u32));
  }
  __imp__sub_8243DE28(ctx, base);
  if (MovieTraceEnabled()) {
    MovieTrace("movie completion callback exit state20=0x%08X state24=0x%08X",
               ctx.r4.u32 ? ReadGuestU32(base, ctx.r4.u32 + 20) : 0,
               ctx.r4.u32 ? ReadGuestU32(base, ctx.r4.u32 + 24) : 0);
    TraceScriptSnapshot("completion callback after",
                        ReadScriptSnapshot(base, ctx.r4.u32));
  }
}

REX_HOOK_RAW(sub_8243D9D0) {
  if (MovieTraceEnabled()) {
    MovieTrace("movie completion latch enter value=%u",
               ReadGuestU8(base, 0x8267CFC6));
  }
  __imp__sub_8243D9D0(ctx, base);
  if (MovieTraceEnabled()) {
    MovieTrace("movie completion latch exit value=%u",
               ReadGuestU8(base, 0x8267CFC6));
  }
}

REX_HOOK_RAW(sub_8243EC40) {
  if (MovieTraceEnabled()) {
    MovieTrace("movie skip callback enter machine=0x%08X context=0x%08X",
               ctx.r3.u32, ctx.r4.u32);
    TraceScriptSnapshot("skip callback before",
                        ReadScriptSnapshot(base, ctx.r4.u32));
  }
  __imp__sub_8243EC40(ctx, base);
  if (MovieTraceEnabled()) {
    TraceScriptSnapshot("skip callback after",
                        ReadScriptSnapshot(base, ctx.r4.u32));
  }
}

REX_HOOK_RAW(sub_8243EC80) {
  static std::atomic<u32> call_count{0};
  const u32 call = call_count.fetch_add(1, std::memory_order_relaxed);
  if (MovieTraceEnabled() && call < 8) {
    MovieTrace("movie cleanup request call=%u active=%u notify=%u", call,
               ReadGuestU8(base, kMovieActiveFlag),
               ReadGuestU8(base, kMovieNotifyFlag));
  }
  __imp__sub_8243EC80(ctx, base);
}

REX_HOOK_RAW(sub_8243F1F8) {
  static std::atomic<u32> call_count{0};
  const u32 call = call_count.fetch_add(1, std::memory_order_relaxed);
  const bool trace = MovieTraceEnabled() && call < 8;
  const u32 machine = ctx.r3.u32;
  const u32 context = ctx.r4.u32;
  current_script_machine = machine;
  current_script_context = context;
  u32 inner = 0;
  u32 arg0 = 0;
  if (context && (MovieStackTraceEnabled() || host_movie_active.load())) {
    inner = ReadGuestU32(base, context + 12);
    arg0 = inner ? ReadGuestU32(base, inner) : 0;
    if (arg0) {
      const u32 count = host_script_truth_context_count.fetch_add(
          1, std::memory_order_relaxed);
      host_script_truth_contexts[count % kMaxTruthContexts] = context;
    }
  }
  if (trace) {
    MovieTrace(
        "script op enter n=%u lr=0x%08X r3=0x%08X r4=0x%08X "
        "inner=0x%08X arg0=0x%08X",
        call, static_cast<u32>(ctx.lr), ctx.r3.u32, context, inner, arg0);
    if (inner) {
      MovieTrace("script inner +0=0x%08X +4=0x%08X +8=0x%08X +12=0x%08X",
                 ReadGuestU32(base, inner), ReadGuestU32(base, inner + 4),
                 ReadGuestU32(base, inner + 8), ReadGuestU32(base, inner + 12));
    }
  }
  __imp__sub_8243F1F8(ctx, base);
  if (trace) {
    MovieTrace(
        "script op exit n=%u result=0x%08X machine36=0x%08X state20=0x%08X "
        "state24=0x%08X",
        call, ctx.r3.u32, ReadGuestU32(base, machine + 36),
        ReadGuestU32(base, context + 20), ReadGuestU32(base, context + 24));
    TraceScriptSnapshot("script op exit snapshot",
                        ReadScriptSnapshot(base, context));
  }
}

REX_HOOK_RAW(sub_824AE9B8) {
#if REX_PLATFORM_WIN32 || REX_PLATFORM_ANDROID || defined(HLEIG_PORTABLE_HOSTED_TITLE)
  EndPcSubtitleClock();
#endif
  host_movie_active = false;
#if REX_PLATFORM_ANDROID && defined(HLEIG_GODOT_STATE_BRIDGE)
  ds_ignition::ResetHostedMovieConfirm();
#endif
  host_movie_splash_relay_pending = false;
  host_movie_splash_relay_sent = false;
  host_movie_splash_relay_eligible = false;
  host_movie_has_cleaned = false;
  RetireHostedMovieScript("new_original_movie");
  host_script_truth_context_count = 0;
  const u32 guest_name = ctx.r3.u32;
  const u32 flags = ctx.r4.u32;
  const MappedString movie =
      guest_name ? MappedString(rex::memory::GuestPtr<char *>(base, guest_name),
                                guest_name)
                 : MappedString();
  const std::string_view name = SafeMovieString(movie);
  const bool trace = MovieTraceEnabled();
  if (trace) {
    MovieTrace("start begin guest=0x%08X flags=0x%08X name=%.*s", guest_name,
               flags, static_cast<int>(name.size()), name.data());
  }

  const bool splash = IsSplashRelayMovie(name);
#if defined(HLEIG_GODOT_STATE_BRIDGE)
#if REX_PLATFORM_WIN32
  char jump_value[2]{};
  const bool direct_jump = GetEnvironmentVariableA("HLEIG_STORY_JUMP_BOOT", jump_value,
                                                  sizeof(jump_value)) == 1 && jump_value[0] == '1';
#else
  const char* jump_value = std::getenv("HLEIG_STORY_JUMP_BOOT");
  const bool direct_jump = jump_value && std::strcmp(jump_value, "1") == 0;
#endif
#else
  const bool direct_jump = false;
#endif
  const char* room_origin = std::getenv("HLEIG_ROOM_ORIGIN");
  const bool local_room = room_origin && std::getenv("HLEIG_ROOM_MODE") &&
                          std::string_view(room_origin).starts_with("http://127.0.0.1:");
  const auto filename = MovieBaseName(name);
  if (xbox_history::Enabled()) xbox_history::Live().Start(filename, false);
  const bool boot_movie = splash ||
      (flags == 0 && (filename == "Blood.bik" || filename == "blood.bik"));
  const bool finish_boot_movie = ((direct_jump || local_room) && boot_movie) ||
      ds_ignition::room::story_b4::RetireMovie(filename, boot_movie);
  const auto scope = ScopedMovieScriptRoute(name, static_cast<u32>(ctx.lr), current_script_machine,
                                           pending_3c_manual_vm, pending_act13_manual_vm);
  pending_3c_manual_vm = 0;
  pending_act13_manual_vm = 0;
  const bool adapt_script = scope != HostedMovieScriptScope::kLegacy;
  if (!finish_boot_movie && !AndroidCampaignMovieEnabled() && HostMovieBackendEnabled() &&
      (!HostMovieStartupOnlyEnabled() || splash)) {
    // Initialize the guest object, but let the game loop continue while the
    // Android player presents asynchronously.
    __imp__sub_824AE9B8(ctx, base);
    const u32 guest_result = ctx.r3.u32;
    const bool can_start = guest_result &&
                           (!adapt_script || ArmHostedMovieScript(base, current_script_machine, scope));
    if (can_start && HostMovieStartAsync(name)) {
      host_movie_active = true;
      host_movie_splash_relay_eligible = splash;
      host_movie_machine = current_script_machine;
      host_movie_context = current_script_context;
      ctx.r3.u64 = guest_result;
      if (trace) {
        MovieTrace("guest-init host async name=%.*s result=%u",
                   static_cast<int>(name.size()), name.data(), guest_result);
      }
      return;
    }
    RetireHostedMovieScript("host_start_not_accepted");
    if (trace) {
      MovieTrace("guest-init host fallback name=%.*s result=%u",
                 static_cast<int>(name.size()), name.data(), guest_result);
    }
    return;
  }

  const auto started_at = Clock::now();
  __imp__sub_824AE9B8(ctx, base);
  const u32 result = ctx.r3.u32;
  if (finish_boot_movie && result) {
    // Retire startup movies through the original completion path.
    if (local_room && trace) {
      MovieTrace("LAN startup movie completed name=%.*s", static_cast<int>(name.size()), name.data());
    }
    finish_story_boot_movie = true;
    host_movie_active = true;
    host_movie_splash_relay_eligible = splash;
    host_movie_machine = current_script_machine;
    host_movie_context = current_script_context;
#if REX_PLATFORM_ANDROID
    __android_log_print(ANDROID_LOG_INFO, "HLEIG-HOSTED", "story_jump_boot_movie_complete=%.*s",
                        static_cast<int>(name.size()), name.data());
#else
    std::fprintf(stderr, "HLEIG_STORY_JUMP_BOOT_MOVIE_COMPLETE name=%.*s\n",
                 static_cast<int>(name.size()), name.data());
#endif
  }
#if REX_PLATFORM_WIN32 || REX_PLATFORM_ANDROID || defined(HLEIG_PORTABLE_HOSTED_TITLE)
  if (result) {
    if (!finish_boot_movie && !MovieFastForwardEnabled() && xbox_history::Enabled())
      xbox_history::Live().Start(filename, true);
    StartPcSubtitleClock(name);
  }
#endif
  if (trace) {
    const auto elapsed_us =
        std::chrono::duration_cast<std::chrono::microseconds>(Clock::now() -
                                                              started_at);
    MovieTrace("start end result=%u elapsed_us=%lld", result,
               static_cast<long long>(elapsed_us.count()));
  }
}

REX_DETOUR(sub_824E45B8, u32, (MappedString path, u32 flags)) {
  if (!MovieTraceEnabled()) {
    return original(path, flags);
  }
  const std::string_view name = SafeMovieString(path);
  const auto [result, elapsed_us] =
      ElapsedMicroseconds([&] { return original(path, flags); });
  MovieTrace("setup path_guest=0x%08X flags=0x%08X handle=0x%08X "
             "elapsed_us=%lld path=%.*s",
             path ? path.GetGuestAddress() : 0, flags, result,
             static_cast<long long>(elapsed_us), static_cast<int>(name.size()),
             name.data());
  return result;
}

REX_DETOUR(sub_824ED738, u32, (u32 object, MappedString path, u32 flags)) {
  if (!MovieTraceEnabled()) {
    return original(object, path, flags);
  }
  const std::string_view name = SafeMovieString(path);
  const auto [result, elapsed_us] =
      ElapsedMicroseconds([&] { return original(object, path, flags); });
  MovieTrace(
      "open object=0x%08X flags=0x%08X result=%u elapsed_us=%lld path=%.*s",
      object, flags, result, static_cast<long long>(elapsed_us),
      static_cast<int>(name.size()), name.data());
  return result;
}

REX_DETOUR(sub_824EA660, u32, (PPCContext & ctx)) {
  if (!MovieTraceEnabled()) {
    return original(ctx);
  }
  CountDecodeCall(false);
  return original(ctx);
}

REX_DETOUR(sub_824F12E8, void, (PPCContext & ctx)) {
  if (!MovieTraceEnabled()) {
    original(ctx);
    return;
  }
  CountDecodeCall(true);
  original(ctx);
}

REX_HOOK_RAW(sub_824E5D08) {
  const u32 handle = ctx.r3.u32;
#if REX_PLATFORM_WIN32 || REX_PLATFORM_ANDROID || defined(HLEIG_PORTABLE_HOSTED_TITLE)
  UpdatePcSubtitleClock(base, handle);
  if (xbox_history::Enabled() && !host_movie_active.load() && handle &&
      handle <= UINT32_MAX - 12 && !MovieFastForwardEnabled()) {
    u32 object=0, active=0, count=0, frame=0;
    if (TryReadGuestU32(base, kMovieObjectSlot, object) && object == handle &&
        TryReadGuestU8(base, kMovieActiveFlag, active) && active==1 &&
        TryReadGuestU32(base, handle+8, count) && TryReadGuestU32(base, handle+12, frame))
      xbox_history::Live().Frame(handle, count, frame);
  }
#endif
  if (host_movie_active.load()) {
    int state = finish_story_boot_movie.exchange(false) ? 2 : HostMoviePollState();
#if REX_PLATFORM_ANDROID && defined(HLEIG_GODOT_STATE_BRIDGE)
    if (state == kHostMovieSkipRequested &&
        (hosted_movie_script.generation || host_movie_splash_relay_eligible.load() ||
         ds_ignition::AdvanceHostedMovieConfirm())) {
      // Scoped script movies use the terminal predicate. Legacy movies wait for
      // the original input handler, while the splash has its existing callback.
      HostMovieFinishSkip();
      state = HostMoviePollState();
    }
#endif
    if (hosted_movie_script.generation && (state == 2 || state == -1)) {
      auto& current = hosted_movie_script;
      if (state == 2 && current.Owns(base, handle)) {
        if (current.finished == Clock::time_point{}) {
          current.finished = Clock::now();
          if (MovieTraceEnabled()) {
            MovieTrace("host script movie terminal generation=%llu object=%08X total=%u",
                       static_cast<unsigned long long>(current.generation), handle, current.frames);
          }
        }
        if (Clock::now() - current.finished < kMovieScriptHandoffWindow) {
          // Let the title consume its typed EOS query without restarting Bink.
          ctx.r3.u64 = 1;
          return;
        }
      }
      RetireHostedMovieScript(state == -1 ? "host_error" : "original_query_timeout_or_owner_lost");
      host_movie_active = false;
#if REX_PLATFORM_ANDROID && defined(HLEIG_GODOT_STATE_BRIDGE)
      ds_ignition::ResetHostedMovieConfirm();
#endif
      __imp__sub_824E5D08(ctx, base);
      return;
    }
    static int last_state = -2;
    if (MovieTraceEnabled() &&
        (state == 2 || state == -1 || state != last_state)) {
      MovieTrace("host wait state=%d handle=0x%08X", state, handle);
    }
    last_state = state;
    if (state == 2 || state == -1) {
      host_movie_active = false;
#if REX_PLATFORM_ANDROID && defined(HLEIG_GODOT_STATE_BRIDGE)
      ds_ignition::ResetHostedMovieConfirm();
#endif
      if (MovieTraceEnabled()) {
        MovieTrace("host asynchronous playback ended state=%d handle=0x%08X",
                   state, handle);
      }
      __imp__sub_824AE768(ctx, base);
      const bool splash_relay = host_movie_splash_relay_eligible.load();
      host_movie_splash_relay_pending = splash_relay;
      if (MovieTraceEnabled()) {
        MovieTrace("host native stop sent handle=0x%08X splash_relay=%u",
                   handle, splash_relay ? 1 : 0);
      }
      ctx.r3.u64 = splash_relay ? 1 : 0;
      return;
    }
    // BinkWait semantics: keep the guest pump waiting while the host owns
    // presentation, including the frame that observes host completion.
    ctx.r3.u64 = 1;
    return;
  }
  if (!MovieTraceEnabled()) {
    __imp__sub_824E5D08(ctx, base);
    return;
  }
  const auto [result, elapsed_us] =
      ElapsedMicroseconds([&] {
        __imp__sub_824E5D08(ctx, base);
        return ctx.r3.u32;
      });
  CountPumpCall(result != 0, static_cast<u64>(elapsed_us));
  static std::atomic<u32> last_result{0xFFFFFFFFu};
  if (last_result.exchange(result, std::memory_order_relaxed) != result) {
    MovieTrace("guest wait result=%u elapsed_us=%lld handle=0x%08X",
               result, static_cast<long long>(elapsed_us), handle);
  }
  ctx.r3.u64 = MovieFastForwardEnabled() ? 0 : result;
}

REX_HOOK_RAW(sub_824AE890) {
  if (!MovieTraceEnabled()) {
    __imp__sub_824AE890(ctx, base);
    return;
  }
  static std::atomic<u64> call_count{0};
  static MovieSnapshot last_snapshot;
  static auto last_trace = Clock::time_point{};
  const u64 call = call_count.fetch_add(1, std::memory_order_relaxed);
  const MovieSnapshot before = ReadMovieSnapshot(base);
  __imp__sub_824AE890(ctx, base);
  const MovieSnapshot after = ReadMovieSnapshot(base);
  const auto now = Clock::now();
  if (call < 4 || !(before == after) ||
      now - last_trace >= std::chrono::seconds(1)) {
    MovieTrace("notify call=%llu changed=%u",
               static_cast<unsigned long long>(call), before == after ? 0 : 1);
    if (call < 4 || !(before == after) ||
        !(after == last_snapshot)) {
      TraceMovieSnapshot("notify post snapshot", after);
    }
    last_snapshot = after;
    last_trace = now;
  }
}

REX_HOOK_RAW(sub_824AE918) {
  if (!MovieFastForwardEnabled()) {
    __imp__sub_824AE918(ctx, base);
    if (host_movie_splash_relay_pending.exchange(false)) {
      const u32 movie_context = host_movie_context.load();
      const TruthContext truth =
          FindLiveTruthContext(base, movie_context);
      const u32 relay_context =
          truth.context ? truth.context : movie_context;
      if (MovieTraceEnabled()) {
        MovieTrace(
            "host splash relay begin movie_context=0x%08X "
            "truth_context=0x%08X truth_arg0=0x%08X selected=0x%08X "
            "candidates=%u",
            movie_context, truth.context, truth.arg0, relay_context,
            host_script_truth_context_count.load());
      }
      const PPCContext saved_context = ctx;
      ctx.r4.u64 = relay_context;
      __imp__sub_8243F820(ctx, base);
      ctx = saved_context;
      ctx.r4.u64 = relay_context;
      __imp__sub_8243F800(ctx, base);
      ctx = saved_context;
      host_movie_splash_relay_sent = true;
      if (MovieTraceEnabled()) {
        TraceSplashRoot("host splash relay after", base, relay_context, 0);
      }
    }
    return;
  }
  for (int frame = 0; frame < 16; ++frame) {
    __imp__sub_824AE918(ctx, base);
  }
}

REX_DETOUR(sub_824AE7D0, u32, ()) {
  if (!MovieTraceEnabled()) {
    return original();
  }
  static std::atomic<u32> last_active{0xFFFFFFFFu};
  const u32 active = original();
#if REX_PLATFORM_WIN32 || REX_PLATFORM_ANDROID || defined(HLEIG_PORTABLE_HOSTED_TITLE)
  if (!active) {
    EndPcSubtitleClock();
  }
#endif
  if (last_active.exchange(active, std::memory_order_relaxed) != active) {
    MovieTrace("active changed value=%u", active);
  }
  return active;
}

REX_DETOUR(sub_824AE830, void, ()) {
  finish_story_boot_movie = false;
  if (hosted_movie_script.generation) {
    if (hosted_movie_script.scope == HostedMovieScriptScope::kChapter3CEntry &&
        hosted_movie_script.delivered) {
      pending_3c_manual_vm = hosted_movie_script.vm;
    }
    if (hosted_movie_script.scope == HostedMovieScriptScope::kAct13Entry &&
        hosted_movie_script.delivered) {
      pending_act13_manual_vm = hosted_movie_script.vm;
    }
#if REX_PLATFORM_ANDROID && defined(HLEIG_GODOT_STATE_BRIDGE)
    if (HostMoviePollState() == kHostMovieSkipRequested) HostMovieFinishSkip();
    ds_ignition::ResetHostedMovieConfirm();
#endif
    RetireHostedMovieScript("original_cleanup");
    host_movie_active = false;
  }
#if REX_PLATFORM_WIN32 || REX_PLATFORM_ANDROID || defined(HLEIG_PORTABLE_HOSTED_TITLE)
  EndPcSubtitleClock();
#endif
  if (!MovieTraceEnabled()) {
    original();
    host_movie_has_cleaned = true;
    return;
  }
  MovieTrace("cleanup begin");
  const auto [unused, elapsed_us] = ElapsedMicroseconds([&] {
    original();
    return 0;
  });
  (void)unused;
  host_movie_has_cleaned = true;
  MovieTrace("cleanup end elapsed_us=%lld", static_cast<long long>(elapsed_us));
}
