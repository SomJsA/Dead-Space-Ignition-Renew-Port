#include "room_frame_link.h"

#include <rex/app/app.h>

#include <algorithm>
#include <charconv>
#include <chrono>
#include <condition_variable>
#include <cstdlib>
#include <deque>
#include <limits>
#include <map>
#include <mutex>
#include <random>
#include <span>
#include <string>
#include <string_view>
#include <thread>
#include <utility>
#include <vector>

#if defined(_WIN32)
#include <windows.h>
#include <winhttp.h>
#elif defined(__ANDROID__)
#include <SDL3/SDL_system.h>
#include <jni.h>
#elif defined(HLEIG_POSIX_ROOM_TRANSPORT)
#include "room_curl_transport.h"
#elif defined(HLEIG_IOS_ROOM_TRANSPORT)
#include "room_ios_transport.h"
#endif

namespace ds_ignition::room {
namespace {
using namespace std::chrono_literals;
using Clock = std::chrono::steady_clock;
using Nonce = std::array<std::uint8_t, 16>;
constexpr auto kMaxReply = 1024;
constexpr auto kResultDeadline = 12s;
constexpr auto kRoomResultDisplayTime = 5s;
// The server reserves an inactive seat for 120 seconds. Leave time to
// observe the terminal room state if the peer never returns.
constexpr auto kReconnectDeadline = 125s;
constexpr auto kWorkerSlack = 4s;
// The server owns the 300-second start deadline. Leave time to read its reply.
constexpr auto kLoadDeadline = 305s;
constexpr auto kProbePeriod = 500ms;
constexpr auto kHudStale = 2s;
constexpr auto kPadPeriod = 16667us;
constexpr auto kPrimeTimeout = 750ms;
constexpr auto kPauseRetryWindow = 1s;
constexpr int kBufferedLead = 32;
constexpr std::size_t kInputBatch = 16;
enum class Endpoint { Inputs, Loaded, Finish, Leave, State, Pause, Resume, Applied };
constexpr int kRunning = 2, kPausing = 3, kPaused = 4, kResuming = 5, kFinishing = 6;

bool AtPause(int phase) {
  return phase >= kPausing && phase <= kResuming;
}

bool Transient(int status) {
  return status == 0 || status == 408 || status == 429 || status >= 500;
}
#if defined(__ANDROID__) && defined(HLEIG_GODOT_STATE_BRIDGE)
class RoomJavaThread {
 public:
  explicit RoomJavaThread(JavaVM* vm) : vm_(vm) {
    if (!vm_) return;
    const auto status = vm_->GetEnv(reinterpret_cast<void**>(&env_), JNI_VERSION_1_6);
    if (status == JNI_OK) return;
    env_ = nullptr;
    if (status == JNI_EDETACHED && vm_->AttachCurrentThread(&env_, nullptr) == JNI_OK) {
      owns_attachment_ = true;
    }
  }
  ~RoomJavaThread() {
    if (owns_attachment_) vm_->DetachCurrentThread();
  }
  JNIEnv* Env() const { return env_; }

 private:
  JavaVM* vm_;
  JNIEnv* env_ = nullptr;
  bool owns_attachment_ = false;
};

struct HostedRoomTransport {
  JavaVM* vm = nullptr;
  jclass plugin = nullptr;
  jmethodID post = nullptr;

  ~HostedRoomTransport() {
    if (!plugin) return;
    RoomJavaThread thread(vm);
    if (auto* env = thread.Env()) env->DeleteGlobalRef(plugin);
  }
};

thread_local std::shared_ptr<HostedRoomTransport> hosted_room_transport;
#endif

struct Ticket {
  std::string origin, room, token, key;
#if defined(HLEIG_POSIX_ROOM_TRANSPORT) || defined(HLEIG_IOS_ROOM_TRANSPORT)
  std::string device_platform;
#endif
  RoomMode mode = RoomMode::TraceRoute;
  int round = 0;
  int seat = 0;
#if defined(__ANDROID__) && defined(HLEIG_GODOT_STATE_BRIDGE)
  std::shared_ptr<HostedRoomTransport> hosted;
#endif
};

struct PeerHud {
  std::mutex mutex;
  Clock::time_point received{};
  Clock::time_point pause_updated{};
  std::uint64_t rtt_us = 0;
  int error = 0;
  bool finished = false;
  PauseStatus pause;
};

PeerHud& Hud() {
  static PeerHud hud;
  return hud;
}

std::string Env(const char* key) {
#if defined(_WIN32)
  std::array<char, 1024> value{};
  const auto size = GetEnvironmentVariableA(key, value.data(), static_cast<DWORD>(value.size()));
  return size < value.size() ? std::string(value.data(), size) : std::string{};
#else
  const char* value = std::getenv(key);
  return value ? value : "";
#endif
}

bool HexValid(std::string_view v, std::size_t length) {
  return v.size() == length && std::ranges::all_of(v, [](unsigned char b) {
    return (b >= '0' && b <= '9') || (b >= 'a' && b <= 'f');
  });
}

void PublishHud(std::uint64_t rtt, int error, bool finished = false) {
  auto& hud = Hud();
  const std::lock_guard lock(hud.mutex);
  if (rtt) {
    hud.received = Clock::now();
    hud.rtt_us = rtt;
  }
  hud.error = error;
  hud.finished = finished;
  if (error || finished) hud.pause = {};
}

void PublishPause(PauseStatus status) {
  auto& hud = Hud();
  const std::lock_guard lock(hud.mutex);
  hud.pause = status;
  hud.pause_updated = Clock::now();
}

std::string Hex(std::span<const std::uint8_t> data) {
  constexpr std::string_view digits = "0123456789abcdef";
  std::string result;
  result.reserve(data.size() * 2);
  for (const auto value : data) {
    result += digits[value >> 4];
    result += digits[value & 15];
  }
  return result;
}

struct Response {
  int status = 0;
  std::vector<std::uint8_t> bytes;
};

#if defined(_WIN32)
std::wstring Wide(std::string_view value) { return {value.begin(), value.end()}; }
struct CloseHttp {
  void operator()(void* handle) const noexcept { WinHttpCloseHandle(handle); }
};
using Handle = std::unique_ptr<void, CloseHttp>;

class Transport {
 public:
  explicit Transport(const Ticket& ticket) {
    auto origin = Wide(ticket.origin);
    URL_COMPONENTSW url{};
    url.dwStructSize = sizeof(url);
    url.dwHostNameLength = url.dwUrlPathLength = url.dwExtraInfoLength =
        url.dwUserNameLength = url.dwPasswordLength = static_cast<DWORD>(-1);
    if (!WinHttpCrackUrl(origin.c_str(), 0, 0, &url) || !url.dwHostNameLength ||
        url.dwExtraInfoLength || url.dwUserNameLength || url.dwPasswordLength ||
        (url.nScheme != INTERNET_SCHEME_HTTP && url.nScheme != INTERNET_SCHEME_HTTPS)) return;
    const std::wstring_view mount = url.dwUrlPathLength
        ? std::wstring_view(url.lpszUrlPath, url.dwUrlPathLength) : std::wstring_view{};
    const bool mounted = mount == L"/hleig" || mount == L"/hleig/";
    if (!mounted && !mount.empty() && mount != L"/") return;
    if (mounted) prefix_ = L"/hleig";
    auto host = std::wstring(url.lpszHostName, url.dwHostNameLength);
    if (host.starts_with(L"[") && host.ends_with(L"]")) host = host.substr(1, host.size() - 2);
    secure_ = url.nScheme == INTERNET_SCHEME_HTTPS;
    session_.reset(WinHttpOpen(L"HLEIG Room", WINHTTP_ACCESS_TYPE_NO_PROXY,
                               WINHTTP_NO_PROXY_NAME, WINHTTP_NO_PROXY_BYPASS, 0));
    if (!session_ || !WinHttpSetTimeouts(session_.get(), 1200, 1200, 1200, 1800)) return;
    connected_.reset(WinHttpConnect(session_.get(), host.c_str(), url.nPort, 0));
    headers_ = L"Content-Type: application/json\r\nAccept: application/vnd.hleig.room-frame-v2\r\n";
    if (!ticket.token.empty()) headers_ += L"Authorization: Bearer " + Wide(ticket.token) + L"\r\n";
    if (ticket.seat == 1) {
      headers_ += L"X-HLEIG-Platform: windows\r\nX-HLEIG-Device: " + Wide(ticket.key) + L"\r\n";
    }
  }

  Response Post(Endpoint endpoint, std::string body) {
    if (!connected_) return {};
    constexpr std::array paths{
        L"/v1/rooms/inputs", L"/v1/rooms/loaded", L"/v1/rooms/finish", L"/v1/rooms/leave",
        L"/v1/rooms/state", L"/v1/rooms/pause", L"/v1/rooms/resume", L"/v1/rooms/control-applied"};
    const auto path = prefix_ + paths[static_cast<std::size_t>(endpoint)];
    Handle request(WinHttpOpenRequest(connected_.get(), L"POST", path.c_str(), nullptr,
        WINHTTP_NO_REFERER, WINHTTP_DEFAULT_ACCEPT_TYPES, secure_ ? WINHTTP_FLAG_SECURE : 0));
    DWORD redirects = WINHTTP_OPTION_REDIRECT_POLICY_NEVER;
    if (!request || !WinHttpSetOption(request.get(), WINHTTP_OPTION_REDIRECT_POLICY,
                                      &redirects, sizeof(redirects))) return {};
    auto size = static_cast<DWORD>(body.size());
    if (!WinHttpSendRequest(request.get(), headers_.c_str(), static_cast<DWORD>(headers_.size()),
                            body.data(), size, size, 0) || !WinHttpReceiveResponse(request.get(), nullptr)) return {};
    DWORD status = 0, status_size = sizeof(status);
    if (!WinHttpQueryHeaders(request.get(), WINHTTP_QUERY_STATUS_CODE | WINHTTP_QUERY_FLAG_NUMBER,
                            WINHTTP_HEADER_NAME_BY_INDEX, &status, &status_size, WINHTTP_NO_HEADER_INDEX)) return {};
    Response response{static_cast<int>(status), {}};
    if (status != 200) return response;
    std::array<std::uint8_t, kMaxReply> bytes{};
    for (;;) {
      DWORD n = 0;
      if (!WinHttpReadData(request.get(), bytes.data(), bytes.size(), &n) ||
          response.bytes.size() + n > kMaxReply) return {};
      if (!n) return response;
      response.bytes.insert(response.bytes.end(), bytes.begin(), bytes.begin() + n);
    }
  }

 private:
  Handle session_, connected_;
  bool secure_ = false;
  std::wstring headers_;
  std::wstring prefix_;
};
#elif defined(__ANDROID__)
class Transport {
 public:
  explicit Transport(const Ticket& ticket)
      : ticket_(ticket)
#if defined(HLEIG_GODOT_STATE_BRIDGE)
      , worker_jni_(ticket_.hosted ? ticket_.hosted->vm : nullptr)
#endif
  {}

  Response Post(Endpoint endpoint, const std::string& body) {
    JNIEnv* env = nullptr;
#if defined(HLEIG_GODOT_STATE_BRIDGE)
    if (ticket_.hosted) env = worker_jni_.Env();
    else
#endif
      env = static_cast<JNIEnv*>(SDL_GetAndroidJNIEnv());
    if (!env) return {};
    if (env->PushLocalFrame(8) != JNI_OK) {
      if (env->ExceptionCheck()) env->ExceptionClear();
      return {};
    }
    jobject activity = nullptr;
    jmethodID method = nullptr;
#if defined(HLEIG_GODOT_STATE_BRIDGE)
    if (ticket_.hosted) {
      method = ticket_.hosted->post;
    } else
#endif
    {
      activity = static_cast<jobject>(SDL_GetAndroidActivity());
      const auto type = activity ? env->GetObjectClass(activity) : nullptr;
      method = type ? env->GetMethodID(type, "postRoomFrame",
          "(Ljava/lang/String;Ljava/lang/String;Ljava/lang/String;ILjava/lang/String;)[B") : nullptr;
    }
    const auto origin = method ? env->NewStringUTF(ticket_.origin.c_str()) : nullptr;
    const auto token = origin ? env->NewStringUTF(ticket_.token.c_str()) : nullptr;
    const auto device = token ? env->NewStringUTF(ticket_.seat == 1 ? ticket_.key.c_str() : "") : nullptr;
    const auto data = device ? env->NewStringUTF(body.c_str()) : nullptr;
    jbyteArray reply = nullptr;
    if (data) {
#if defined(HLEIG_GODOT_STATE_BRIDGE)
      if (ticket_.hosted) {
        reply = static_cast<jbyteArray>(env->CallStaticObjectMethod(
            ticket_.hosted->plugin, method, origin, token, device, static_cast<jint>(endpoint), data));
      } else
#endif
      {
        reply = static_cast<jbyteArray>(env->CallObjectMethod(
            activity, method, origin, token, device, static_cast<jint>(endpoint), data));
      }
    }
    Response result;
    if (reply && !env->ExceptionCheck()) {
      const auto length = env->GetArrayLength(reply);
      if (length >= 2 && length <= kMaxReply + 2) {
        std::array<jbyte, kMaxReply + 2> bytes{};
        env->GetByteArrayRegion(reply, 0, length, bytes.data());
        result.status = (static_cast<std::uint8_t>(bytes[0]) << 8) | static_cast<std::uint8_t>(bytes[1]);
        result.bytes.assign(bytes.begin() + 2, bytes.begin() + length);
      }
    }
    if (env->ExceptionCheck()) env->ExceptionClear();
    env->PopLocalFrame(nullptr);
    return result;
  }

 private:
  Ticket ticket_;
#if defined(HLEIG_GODOT_STATE_BRIDGE)
  RoomJavaThread worker_jni_;
#endif
};
#elif defined(HLEIG_POSIX_ROOM_TRANSPORT) || defined(HLEIG_IOS_ROOM_TRANSPORT)
static_assert(kMaxReply == kRoomHttpReplyLimit);

class Transport {
 public:
  explicit Transport(const Ticket& ticket)
      : request_(ticket.origin, ticket.token,
                 ticket.seat == 1 ? ticket.device_platform : "",
                 ticket.seat == 1 ? ticket.key : "") {}

  Response Post(Endpoint endpoint, const std::string& body) {
    constexpr std::array paths{
        "/v1/rooms/inputs", "/v1/rooms/loaded", "/v1/rooms/finish", "/v1/rooms/leave",
        "/v1/rooms/state", "/v1/rooms/pause", "/v1/rooms/resume", "/v1/rooms/control-applied"};
    auto reply = request_.Post(paths[static_cast<std::size_t>(endpoint)], body);
    return {reply.status, std::move(reply.bytes)};
  }

 private:
#if defined(HLEIG_POSIX_ROOM_TRANSPORT)
  CurlRoomTransport request_;
#else
  IosRoomTransport request_;
#endif
};
#else
class Transport {
 public:
  explicit Transport(const Ticket&) {}
  Response Post(Endpoint, const std::string&) { return {}; }
};
#endif

bool DraftValid(std::uint8_t bits) {
  return bits <= 10 && (bits & 3) != 3;
}

int FrameNumber(const std::uint8_t* bytes) {
  const auto value = std::uint32_t(bytes[0]) << 24 | std::uint32_t(bytes[1]) << 16 |
                     std::uint32_t(bytes[2]) << 8 | bytes[3];
  return value <= 0x7fffffff ? static_cast<int>(value) : -2;
}

struct Control {
  int sequence = 0, frame = -1, action = 0, applied = 0, remaining_ms = 0;
  bool recovering = false;
};

struct Reply {
  int phase = 0;
  Control control;
  std::vector<std::pair<int, std::array<Pad, 2>>> pads;
  std::vector<std::pair<int, std::uint8_t>> drafts;
  std::vector<Nonce> probes, receipts;
};

std::optional<Reply> Decode(const Ticket& ticket, std::span<const std::uint8_t> bytes) {
  if (bytes.size() < 26 || !std::equal(bytes.begin(), bytes.begin() + 4, "HLF2") ||
      FrameNumber(bytes.data() + 4) != ticket.round || bytes[8] != ticket.seat || bytes[9] > 8) return {};
  const std::size_t pc = bytes[10], dc = bytes[11], qc = bytes[12], ac = bytes[13];
  if (pc > 16 || dc > 16 || qc > 8 || ac > 8 || bytes.size() != 26 + pc*28 + dc*5 + (qc+ac)*16) return {};
  Reply result;
  result.phase = bytes[9];
  const auto* at = bytes.data() + 14;
  for (std::size_t i = 0; i < pc; ++i, at += 28) {
    std::array<Pad, 2> pads;
    std::copy_n(at + 4, 12, pads[0].begin());
    std::copy_n(at + 16, 12, pads[1].begin());
    result.pads.emplace_back(FrameNumber(at), pads);
  }
  for (std::size_t i = 0; i < dc; ++i, at += 5) {
    if (!DraftValid(at[4])) return {};
    result.drafts.emplace_back(FrameNumber(at), at[4]);
  }
  for (auto [list, count] : {std::pair{&result.probes, qc}, std::pair{&result.receipts, ac}}) {
    for (std::size_t i = 0; i < count; ++i, at += 16) {
      Nonce value;
      std::copy_n(at, 16, value.begin());
      list->push_back(value);
    }
  }
  const auto sequence = FrameNumber(at);
  if (sequence < 0 || at[8] > 2 || at[9] > 7) return {};
  if (sequence) {
    const auto frame = FrameNumber(at + 4);
    if (frame < 0 || !at[8]) return {};
    result.control = {sequence, frame, at[8], at[9] & 3, at[10] * 256 + at[11], (at[9] & 4) != 0};
  }
  return result;
}

struct LatencyExchange {
  std::random_device random;
  std::map<Nonce, Clock::time_point> sent;
  std::vector<Nonce> echo;
  Clock::time_point next_probe{};

  void Append(std::string& body) {
    body += ",\"latency\":{\"echo\":[";
    for (const auto& nonce : echo) {
      if (body.back() != '[') body += ',';
      body += '"' + Hex(nonce) + '"';
    }
    body += ']';
    const auto now = Clock::now();
    std::erase_if(sent, [now](const auto& entry) { return now - entry.second >= 4s; });
    if (now >= next_probe) {
      Nonce nonce{};
      for (auto& value : nonce) value = static_cast<std::uint8_t>(random());
      sent[nonce] = now;
      next_probe = now + kProbePeriod;
      body += ",\"probe\":\"" + Hex(nonce) + "\"";
    }
    body += '}';
  }

  std::uint64_t Read(Reply& reply) {
    std::uint64_t rtt = 0;
    echo = std::move(reply.probes);
    for (const auto& nonce : reply.receipts) {
      if (const auto found = sent.find(nonce); found != sent.end()) {
        rtt = std::chrono::duration_cast<std::chrono::microseconds>(
            Clock::now() - found->second).count();
        sent.erase(found);
      }
    }
    return rtt;
  }
};
}  // namespace

struct FrameLink::Impl {
  struct Work {
    int frame;
    Pad local;
    std::uint8_t previous;
    bool finalize;
    bool pause;
    Clock::time_point pause_deadline{};
  };
  struct Load { int level; std::array<std::uint8_t, 32> state; };
  struct Result { int frame, winner; std::array<std::uint8_t, 32> state; };
  struct Checkpoint { int frame; std::array<std::uint8_t, 32> state; };
  struct InputWindow {
    std::deque<Pad> pending;
    std::deque<std::pair<int, Frame>> ready;
    std::deque<std::uint8_t> outgoing_drafts;
    std::deque<std::pair<int, std::uint8_t>> incoming_drafts;
    int offered = -1;
    int received = -1;
    int draft_cursor = -1;
    int phase = kRunning;
    int pause_boundary = -1;
    int prime_frames = 1;
    Clock::time_point prime_by{};
    unsigned epoch = 0;
    bool active = false;
    bool primed = false;
    bool recovering = false;
  };
  Ticket ticket;
  const PadSampler sampler;
  mutable std::mutex mutex;
  std::condition_variable_any changed;
  std::optional<Work> work;
  std::optional<Load> load;
  std::optional<Result> result_report;
  std::optional<Checkpoint> pause_report;
  PauseStatus pause_status;
  bool resume_requested = false;
  LoadingState loading = LoadingState::Idle;
  std::optional<Frame> done;
  Clock::time_point frame_deadline{};
  Telemetry telemetry;
  int consumed = -1;
  bool cancelled = false;
  bool leaving = false;
  bool result_confirmed = false;
  InputWindow window;
  std::jthread worker;
  std::jthread producer;

  explicit Impl(Ticket input, PadSampler read_pad)
      : ticket(std::move(input)), sampler(read_pad),
        worker([this](std::stop_token stop) { Run(stop); }) {
    if (sampler) producer = std::jthread([this](std::stop_token stop) { SamplePads(stop); });
  }

  std::string RoundBody() const {
    auto body = "{\"room_id\":\"" + ticket.room + "\",\"round\":" + std::to_string(ticket.round);
    if (ticket.seat == 2) body += ",\"guest_key\":\"" + ticket.key + "\"";
    return body;
  }

  bool PollingWindow() const {
    return sampler && window.active && !cancelled && !telemetry.error &&
           !result_confirmed && !result_report && !pause_report &&
           pause_status.phase == PausePhase::Idle;
  }

  bool CanSamplePad() const {
    const auto next = static_cast<std::int64_t>(window.offered) +
                      static_cast<std::int64_t>(window.pending.size()) + 1;
    return PollingWindow() && !(work && work->finalize) &&
           next <= static_cast<std::int64_t>(consumed) + kBufferedLead &&
           next <= std::numeric_limits<int>::max() &&
           (window.phase == kRunning || (window.phase == kPausing && next <= window.pause_boundary));
  }

  void SamplePads(std::stop_token stop) {
    std::unique_lock lock(mutex);
    auto next_sample = Clock::time_point{};
    while (changed.wait(lock, stop, [this] { return CanSamplePad(); })) {
      const auto epoch = window.epoch;
      if (Clock::now() < next_sample) {
        changed.wait_until(lock, stop, next_sample, [this, epoch] { return window.epoch != epoch; });
        if (stop.stop_requested()) return;
        if (!CanSamplePad()) continue;
      }
      lock.unlock();
      const auto pad = sampler();
      lock.lock();
      next_sample = Clock::now() + kPadPeriod;
      if (pad && window.epoch == epoch && CanSamplePad()) {
        window.pending.push_back(*pad);
      }
    }
  }

  void ResetWindow(int frame) {
    window.offered = window.received = window.draft_cursor = frame;
    window.pending.clear();
    window.ready.clear();
    window.outgoing_drafts.clear();
    window.incoming_drafts.clear();
    window.phase = kRunning;
    window.pause_boundary = -1;
    window.active = window.recovering = false;
    // The pause already synchronized the two seats. Release the first fresh pair
    // as soon as it arrives, without waiting for the startup buffer to fill again.
    window.primed = true;
    ++window.epoch;
  }

  bool QueueDraft(int frame, std::uint8_t value) {
    if (ticket.mode != RoomMode::TraceRoute || ticket.seat != 1 || frame <= window.draft_cursor) {
      return true;
    }
    if (window.outgoing_drafts.size() >= kBufferedLead ||
        frame != static_cast<std::int64_t>(window.draft_cursor) + 1 +
                     static_cast<std::int64_t>(window.outgoing_drafts.size())) {
      return false;
    }
    window.outgoing_drafts.push_back(value);
    return true;
  }

  bool ReceiveDrafts(const Reply& reply) {
    for (const auto& [frame, value] : reply.drafts) {
      if (frame != static_cast<std::int64_t>(window.draft_cursor) + 1) return false;
      if (ticket.seat == 1) {
        if (window.outgoing_drafts.empty() || window.outgoing_drafts.front() != value) return false;
        window.outgoing_drafts.pop_front();
      } else {
        if (window.incoming_drafts.size() >= kBufferedLead) return false;
        window.incoming_drafts.emplace_back(frame, value);
      }
      window.draft_cursor = frame;
    }
    return true;
  }

  // The title can use already received input while the worker is in a request.
  // A pending pause request takes precedence over handing out another frame.
  void DeliverBufferedFrame() {
    if (!PollingWindow() || !work || work->pause) return;
    const bool trace = ticket.mode == RoomMode::TraceRoute;
    const bool trace_host = trace && ticket.seat == 1;
    if (work->finalize) {
      if (window.draft_cursor < work->frame - 1) return;
      done = Frame{};
      work.reset();
      changed.notify_all();
      return;
    }
    if (AtPause(window.phase) && work->frame > window.pause_boundary) {
      // The guest still needs the decision for the last simulated frame.
      if (trace_host && window.draft_cursor < window.pause_boundary) return;
      pause_status = {PausePhase::Pausing, window.pause_boundary, 0, window.recovering};
      PublishPause(pause_status);
      work.reset();
      changed.notify_all();
      return;
    }
    if (window.ready.empty() || window.ready.front().first != work->frame) return;
    if (!window.primed && window.phase == kRunning &&
        window.ready.size() < static_cast<std::size_t>(window.prime_frames) &&
        Clock::now() < window.prime_by) return;
    auto frame = window.ready.front().second;
    if (trace && !trace_host) {
      if (window.incoming_drafts.empty() || window.incoming_drafts.front().first != work->frame) return;
      frame.draft = window.incoming_drafts.front().second;
      window.incoming_drafts.pop_front();
    }
    window.primed = true;
    done = frame;
    window.ready.pop_front();
    work.reset();
    changed.notify_all();
  }

  bool BeginFrame(int frame, const Pad& local, std::uint8_t previous, bool pause) {
    if (cancelled || result_confirmed || result_report || telemetry.error || work ||
        frame_deadline != Clock::time_point{} || pause_status.phase != PausePhase::Idle ||
        loading == LoadingState::Waiting || consumed == std::numeric_limits<int>::max() ||
        frame != consumed + 1 || !DraftValid(previous)) return false;
    if (sampler && !QueueDraft(frame - 1, previous)) return false;
    const auto now = Clock::now();
    frame_deadline = now + kReconnectDeadline + kWorkerSlack;
    done.reset();
    work = Work{frame, local, previous, false, pause, pause ? now + kPauseRetryWindow : Clock::time_point{}};
    if (sampler) {
      if (!std::exchange(window.active, true)) window.prime_by = now + kPrimeTimeout;
      DeliverBufferedFrame();
    }
    changed.notify_all();
    return true;
  }

  FramePoll ReadFrame(Frame& frame) {
    if (frame_deadline == Clock::time_point{}) return FramePoll::Interrupted;
    if (work && !cancelled && Clock::now() < frame_deadline) return FramePoll::Waiting;
    frame_deadline = {};
    if (cancelled) return FramePoll::Interrupted;
    if (work) {
      if (sampler) {
        work.reset();
        telemetry.error = -1;
        PublishHud(0, -1);
        changed.notify_all();
      }
      return FramePoll::Interrupted;
    }
    if (!done) return FramePoll::Interrupted;
    frame = *std::exchange(done, std::nullopt);
    ++consumed;
    if (sampler) changed.notify_all();
    return FramePoll::Ready;
  }

  void PublishLatency(LatencyExchange& latency, Reply& reply) {
    if (const auto rtt = latency.Read(reply)) {
      telemetry.last_rtt_us = rtt;
      PublishHud(rtt, 0);
    }
  }

  void PollBuffered(Transport& http, std::stop_token stop, Control& control,
                    LatencyExchange& latency) {
    std::unique_lock lock(mutex);
    if (!PollingWindow()) return;
    if (work && work->pause &&
        (window.phase != kRunning || Clock::now() >= work->pause_deadline)) {
      work->pause = false;
    }
    if (work && work->pause) {
      lock.unlock();
      const auto response = http.Post(
          Endpoint::Pause, RoundBody() + ",\"after_control\":" + std::to_string(control.sequence) + "}");
      lock.lock();
      ++telemetry.io_calls;
      if (stop.stop_requested() || !PollingWindow()) return;
      if (const auto reply = Decode(ticket, response.bytes)) {
        control = reply->control;
        window.phase = reply->phase;
        window.pause_boundary = AtPause(reply->phase) ? control.frame : -1;
        window.recovering = control.recovering;
      }
      if (!Transient(response.status) && work) work->pause = false;
      DeliverBufferedFrame();
      if (Transient(response.status)) changed.wait_for(lock, stop, 50ms, [] { return false; });
      return;
    }

    const int after = window.received;
    const int offered = window.offered;
    auto count = window.phase == kRunning ? std::min(kInputBatch, window.pending.size()) : 0;
    if (window.phase == kPausing && offered < window.pause_boundary) {
      count = std::min({kInputBatch, window.pending.size(),
                        static_cast<std::size_t>(window.pause_boundary - offered)});
    }
    if (work && work->finalize) count = 0;
    // Keep the submitted prefix immutable until acknowledged. Sampling can append more input.
    auto body = RoundBody() + ",\"after\":" + std::to_string(after) +
        ",\"wait_at_boundary\":true,\"after_control\":" + std::to_string(control.sequence) + ",\"frames\":[";
    for (std::size_t i = 0; i < count; ++i) {
      if (i) body += ',';
      body += "{\"frame\":" + std::to_string(static_cast<std::int64_t>(offered) + 1 + i) +
              ",\"pad\":\"" + Hex(window.pending[i]) + "\"}";
    }
    body += ']';
    if (ticket.mode == RoomMode::TraceRoute) {
      body += ",\"trace\":{\"after\":" + std::to_string(window.draft_cursor) + ",\"draft\":[";
      const auto draft_count = std::min(kInputBatch, window.outgoing_drafts.size());
      for (std::size_t i = 0; i < draft_count; ++i) {
        if (i) body += ',';
        body += "{\"frame\":" + std::to_string(static_cast<std::int64_t>(window.draft_cursor) + 1 + i) +
                ",\"bits\":" + std::to_string(window.outgoing_drafts[i]) + "}";
      }
      body += "]}";
    }
    latency.Append(body);
    const auto sent_at = Clock::now();
    lock.unlock();
    const auto response = http.Post(Endpoint::Inputs, body + "}");
    const auto duration = Clock::now() - sent_at;
    auto reply = Decode(ticket, response.bytes);
    lock.lock();
    ++telemetry.io_calls;
    if (!PollingWindow() || stop.stop_requested()) return;
    if (Transient(response.status)) {
      changed.wait_for(lock, stop, 40ms, [] { return false; });
      return;
    }
    if (response.status != 200 || !reply) {
      telemetry.error = response.status == 200 ? -4 : response.status;
    } else if (reply->phase != kRunning && reply->phase != kFinishing && !AtPause(reply->phase)) {
      telemetry.error = 1000 + reply->phase;
    } else if (reply->control.sequence < control.sequence ||
               (reply->control.action == 2 && reply->control.sequence > control.sequence)) {
      telemetry.error = -4;
    } else {
      control = reply->control;
      window.phase = reply->phase;
      window.pause_boundary = AtPause(reply->phase) ? control.frame : -1;
      window.recovering = control.recovering;
      if (reply->phase == kRunning || reply->phase == kPausing) {
        const auto accepted = reply->phase == kRunning ? count :
            std::min(count, static_cast<std::size_t>(std::max(0, control.frame - offered)));
        window.pending.erase(window.pending.begin(), window.pending.begin() + accepted);
        window.offered += static_cast<int>(accepted);
      }
      for (const auto& [frame, pads] : reply->pads) {
        if (frame != static_cast<std::int64_t>(window.received) + 1 ||
            window.ready.size() >= kBufferedLead) {
          telemetry.error = -4;
          break;
        }
        window.ready.emplace_back(frame, Frame{pads});
        window.received = frame;
      }
      if (!ReceiveDrafts(*reply)) telemetry.error = -4;
      if (!window.primed) {
        const auto packets = (2 * duration + kPadPeriod - 1us) / kPadPeriod;
        window.prime_frames = duration < 8ms ? 1 : static_cast<int>(
            std::clamp<std::int64_t>(packets + 2, 2, kBufferedLead - 4));
      }
      PublishLatency(latency, *reply);
    }
    if (telemetry.error) {
      work.reset();
      PublishHud(0, telemetry.error);
      changed.notify_all();
      return;
    }
    DeliverBufferedFrame();
    changed.notify_all();
    const auto idle = work ? 5ms : 12ms;
    changed.wait_for(lock, stop, idle, [this] {
      return !PollingWindow() || (work && work->pause);
    });
  }

  int WaitUntilLoaded(Transport& http, std::stop_token stop, const Load& request) {
    const auto body = RoundBody() + ",\"mode\":\"" + RoomModeName(ticket.mode) + "\",\"level\":" +
        std::to_string(request.level) + ",\"initial_state\":\"" + Hex(request.state) + "\"" +
        (sampler ? ",\"recover_stale_inputs\":true}" : "}");
    const auto expires = Clock::now() + kLoadDeadline;
    while (!stop.stop_requested() && Clock::now() < expires) {
      const auto response = http.Post(Endpoint::Loaded, body);
      {
        const std::lock_guard lock(mutex);
        ++telemetry.io_calls;
      }
      if (response.status != 200 && !Transient(response.status)) return response.status;
      if (const auto reply = Decode(ticket, response.bytes)) {
        if (reply->phase == 2) return 0;
        if (reply->phase != 1) return 1000 + reply->phase;
      }
      std::this_thread::sleep_for(150ms);
    }
    return -1;
  }

  int WaitForResult(Transport& http, std::stop_token stop, const Result& request) {
    const auto body = RoundBody() + ",\"frame\":" + std::to_string(request.frame) +
        ",\"winner\":" + std::to_string(request.winner) +
        ",\"state_hash\":\"" + Hex(request.state) + "\"}";
    const auto expires = Clock::now() + kResultDeadline;
    while (!stop.stop_requested() && Clock::now() < expires) {
      const auto response = http.Post(Endpoint::Finish, body);
      {
        const std::lock_guard lock(mutex);
        ++telemetry.io_calls;
      }
      if (response.status != 200 && !Transient(response.status)) return response.status;
      if (response.status == 200 && response.bytes.size() == 27) {
        const auto reply = Decode(ticket, std::span(response.bytes).first(26));
        if (reply && reply->phase == 7) return response.bytes.back() == 1 ? 0 : 1007;
        if (reply && reply->phase != 6) return 1000 + reply->phase;
      }
      std::this_thread::sleep_for(100ms);
    }
    return -1;
  }

  int ServicePause(Transport& http, std::stop_token stop, const Checkpoint& checkpoint,
                   Control& control) {
    const auto frame = ",\"frame\":" + std::to_string(checkpoint.frame);
    auto last_reply = Clock::now();
    int phase = kPausing;
    bool read_state = false;
    while (!stop.stop_requested() && Clock::now() - last_reply < kReconnectDeadline) {
      auto endpoint = Endpoint::State;
      auto body = RoundBody();
      if (!read_state && (phase == kPausing || phase == kResuming) &&
          !(control.applied & (1 << (ticket.seat - 1)))) {
        endpoint = Endpoint::Applied;
        body += frame + ",\"sequence\":" + std::to_string(control.sequence) +
                ",\"state_hash\":\"" + Hex(checkpoint.state) + "\"";
      } else if (!read_state && phase == kPaused) {
        const std::lock_guard lock(mutex);
        if (std::exchange(resume_requested, false)) {
          endpoint = Endpoint::Resume;
          body += frame + ",\"after_control\":" + std::to_string(control.sequence);
        }
      }
      const auto response = http.Post(endpoint, body + "}");
      {
        const std::lock_guard lock(mutex);
        ++telemetry.io_calls;
        if (endpoint == Endpoint::Resume && Transient(response.status)) {
          resume_requested = true;
        }
      }
      read_state = response.status == 409 && endpoint != Endpoint::State;
      if (response.status != 200 && !Transient(response.status) && !read_state) return response.status;
      if (const auto reply = Decode(ticket, response.bytes)) {
        phase = reply->phase;
        if (reply->control.frame != checkpoint.frame || reply->control.sequence < control.sequence) {
          return -4;
        }
        control = reply->control;
        if (phase == kRunning && control.action == 2 && control.applied == 3) return 0;
        if (!AtPause(phase)) return 1000 + phase;
        const auto status = phase == kPaused ? PausePhase::Paused :
                            phase == kResuming ? PausePhase::Resuming : PausePhase::Pausing;
        {
          const std::lock_guard lock(mutex);
          pause_status = {status, checkpoint.frame, control.remaining_ms, control.recovering};
          PublishPause(pause_status);
        }
        last_reply = Clock::now();
      }
      std::unique_lock lock(mutex);
      changed.wait_for(lock, stop, 60ms, [this, phase] { return phase == kPaused && resume_requested; });
    }
    return -1;
  }

  void Service(Transport& http, std::stop_token stop) {
    const bool trace = ticket.mode == RoomMode::TraceRoute;
    LatencyExchange latency;
    int after_draft = -1;
    Control control;
    for (;;) {
      Work request{};
      std::optional<Load> initialization;
      std::optional<Result> settlement;
      std::optional<Checkpoint> checkpoint;
      {
        std::unique_lock lock(mutex);
        if (!changed.wait(lock, stop, [this] {
              return work || load || result_report || pause_report || PollingWindow();
            }) ||
            stop.stop_requested()) return;
        initialization = std::exchange(load, std::nullopt);
        settlement = result_report;
        checkpoint = pause_report;
        if (work) request = *work;
      }
      if (initialization) {
        const auto error = WaitUntilLoaded(http, stop, *initialization);
        {
          const std::lock_guard lock(mutex);
          telemetry.error = error;
          loading = error ? LoadingState::Failed : LoadingState::Ready;
        }
        if (error && !stop.stop_requested()) PublishHud(0, error);
        continue;
      }
      if (settlement) {
        const auto error = WaitForResult(http, stop, *settlement);
        {
          const std::lock_guard lock(mutex);
          telemetry.error = error;
          result_confirmed = !error;
          result_report.reset();
        }
        if (!stop.stop_requested()) PublishHud(0, error, !error);
        changed.notify_all();
        if (!error) {
          // Give the title time to display its result before returning to the lobby.
          std::unique_lock lock(mutex);
          changed.wait_for(lock, stop, kRoomResultDisplayTime, [this] { return cancelled; });
          const bool return_to_lobby = !cancelled && !stop.stop_requested();
          lock.unlock();
          if (return_to_lobby) rex::app::RequestShutdown(0);
        }
        continue;
      }
      if (checkpoint) {
        const auto error = ServicePause(http, stop, *checkpoint, control);
        latency.sent.clear();
        latency.echo.clear();
        latency.next_probe = {};
        {
          const std::lock_guard lock(mutex);
          telemetry.error = error;
          pause_report.reset();
          resume_requested = false;
          if (sampler) ResetWindow(checkpoint->frame);
          pause_status = error ? PauseStatus{PausePhase::Failed, checkpoint->frame, 0} : PauseStatus{};
          PublishPause(error ? pause_status
                             : PauseStatus{PausePhase::Synchronizing, checkpoint->frame, 0, control.recovering});
        }
        if (error && !stop.stop_requested()) PublishHud(0, error);
        changed.notify_all();
        continue;
      }
      if (sampler) {
        PollBuffered(http, stop, control, latency);
        continue;
      }
      if (request.pause) {
        const auto body = RoundBody() + ",\"after_control\":" + std::to_string(control.sequence) + "}";
        for (int tries = 0; tries < 2 && !stop.stop_requested() && Clock::now() < request.pause_deadline; ++tries) {
          const auto response = http.Post(Endpoint::Pause, body);
          if (const auto reply = Decode(ticket, response.bytes)) control = reply->control;
          if (!Transient(response.status)) break;
        }
      }
      bool sent_input = false;
      std::optional<Frame> result;
      int pause_boundary = -1;
      int error = 0;
      const auto started = Clock::now();
      const auto expires = started + (request.finalize ? kResultDeadline : kReconnectDeadline);
      while (!stop.stop_requested() && Clock::now() < expires) {
        auto body = RoundBody() + ",\"after\":" + std::to_string(request.frame - 1) +
            ",\"wait_at_boundary\":true,\"after_control\":" + std::to_string(control.sequence);
        body += ",\"frames\":[";
        if (!sent_input && !request.finalize) {
          body += "{\"frame\":" + std::to_string(request.frame) + ",\"pad\":\"" + Hex(request.local) + "\"}";
        }
        body += ']';
        if (trace) {
          body += ",\"trace\":{\"after\":" + std::to_string(after_draft) + ",\"draft\":[";
          if (!sent_input && ticket.seat == 1 && request.frame > 0) {
            body += "{\"frame\":" + std::to_string(request.frame - 1) +
                    ",\"bits\":" + std::to_string(request.previous) + "}";
          }
          body += "]}";
        }
        latency.Append(body);
        auto response = http.Post(Endpoint::Inputs, body + "}");
        {
          std::lock_guard lock(mutex);
          ++telemetry.io_calls;
        }
        if (Transient(response.status)) {
          std::this_thread::sleep_for(Clock::now() - started < 1s ? 35ms : 200ms);
          continue;
        }
        if (response.status != 200) {
          error = response.status;
          break;
        }
        auto reply = Decode(ticket, response.bytes);
        if (reply) {
          if (reply->control.action == 2 && control.sequence < reply->control.sequence) {
            error = -4;
            break;
          }
          control = reply->control;
          sent_input = true;
          {
            const std::lock_guard lock(mutex);
            PublishLatency(latency, *reply);
          }
          // The other seat may already have reported the result of the
          // final paired frame. That frame and its draft remain readable.
          if (reply->phase != kRunning && reply->phase != kFinishing && !AtPause(reply->phase)) {
            error = 1000 + reply->phase;
            break;
          }
          auto draft = std::ranges::find(reply->drafts, request.frame, &std::pair<int, std::uint8_t>::first);
          const auto pads = std::ranges::find(reply->pads, request.frame, &std::pair<int, std::array<Pad, 2>>::first);
          if (ticket.seat == 1 && !reply->drafts.empty()) after_draft = reply->drafts.back().first;
          if (request.finalize && after_draft >= request.frame - 1) {
            result = Frame{};
            break;
          }
          if (!request.finalize && AtPause(reply->phase) && request.frame > control.frame) {
            pause_boundary = control.frame;
            break;
          }
          if (pads != reply->pads.end() && (!trace || ticket.seat == 1 || draft != reply->drafts.end())) {
            if (trace && ticket.seat == 2) after_draft = request.frame;
            result = Frame{pads->second, draft == reply->drafts.end() ? std::uint8_t{0} : draft->second};
            break;
          }
        }
        std::this_thread::sleep_for(Clock::now() - started < 1s ? 4ms : 40ms);
      }
      {
        std::lock_guard lock(mutex);
        if (pause_boundary >= 0) {
          pause_status = {PausePhase::Pausing, pause_boundary, 0};
          PublishPause(pause_status);
        }
        telemetry.error = error ? error : ((result || pause_boundary >= 0) ? 0 : -1);
        if (telemetry.error) PublishHud(0, telemetry.error);
        done = result;
        work.reset();
      }
      changed.notify_all();
    }
  }

  void Run(std::stop_token stop) {
    try {
      Transport http(ticket);
      Service(http, stop);
      bool leave;
      {
        const std::lock_guard lock(mutex);
        leave = leaving && !result_confirmed;
      }
      if (leave) http.Post(Endpoint::Leave, RoundBody() + ",\"closing_game\":true}");
    } catch (...) {
      {
        std::lock_guard lock(mutex);
        telemetry.error = -2;
        if (loading == LoadingState::Waiting) loading = LoadingState::Failed;
        if (pause_status.phase != PausePhase::Idle) {
          pause_status.phase = PausePhase::Failed;
          PublishPause(pause_status);
        }
        PublishHud(0, telemetry.error);
        load.reset();
        result_report.reset();
        pause_report.reset();
        work.reset();
      }
      changed.notify_all();
    }
  }
};

FrameLink::FrameLink(std::unique_ptr<Impl> impl) : impl_(std::move(impl)) {}
FrameLink::~FrameLink() = default;

#if defined(__ANDROID__) && defined(HLEIG_GODOT_STATE_BRIDGE)
bool BindHostedRoomFrameTransport(JNIEnv* env, jclass plugin) {
  if (!plugin || hosted_room_transport) return false;
  auto bridge = std::make_shared<HostedRoomTransport>();
  if (env->GetJavaVM(&bridge->vm) != JNI_OK) return false;
  bridge->post = env->GetStaticMethodID(plugin, "postRoomFrame",
      "(Ljava/lang/String;Ljava/lang/String;Ljava/lang/String;ILjava/lang/String;)[B");
  if (env->ExceptionCheck()) env->ExceptionClear();
  if (!bridge->post) return false;
  bridge->plugin = static_cast<jclass>(env->NewGlobalRef(plugin));
  if (env->ExceptionCheck()) env->ExceptionClear();
  if (!bridge->plugin) return false;
  hosted_room_transport = std::move(bridge);
  return true;
}

void ClearHostedRoomFrameTransport() { hosted_room_transport.reset(); }
#endif

std::unique_ptr<FrameLink> FrameLink::FromEnvironment(RoomMode mode, PadSampler sampler) {
  Ticket ticket;
  ticket.mode = mode;
#if defined(__ANDROID__) && defined(HLEIG_GODOT_STATE_BRIDGE)
  ticket.hosted = hosted_room_transport;
#endif
  ticket.origin = Env("HLEIG_ROOM_ORIGIN");
  ticket.room = Env("HLEIG_ROOM_ID");
  ticket.token = Env("HLEIG_ROOM_TOKEN");
  ticket.key = Env("HLEIG_ROOM_KEY");
  const auto round = Env("HLEIG_ROOM_ROUND");
  const auto seat = Env("HLEIG_ROOM_SEAT");
  const auto parsed = std::from_chars(round.data(), round.data()+round.size(), ticket.round);
  if (!(ticket.origin.starts_with("http://") || ticket.origin.starts_with("https://")) ||
      !HexValid(ticket.room, 32) || !HexValid(ticket.key, 64) || (seat != "1" && seat != "2") ||
      parsed.ec != std::errc{} || parsed.ptr != round.data()+round.size() || ticket.round <= 0 ||
      !std::ranges::all_of(ticket.token, [](unsigned char b) { return b >= 33 && b <= 126; })) return {};
  ticket.seat = seat[0] - '0';
#if defined(HLEIG_POSIX_ROOM_TRANSPORT) || defined(HLEIG_IOS_ROOM_TRANSPORT)
  if (ticket.seat == 1) {
    ticket.device_platform = Env("HLEIG_ROOM_DEVICE_PLATFORM");
    if (ticket.device_platform != "windows" && ticket.device_platform != "android") return {};
  }
#endif
  {
    auto& hud = Hud();
    const std::lock_guard lock(hud.mutex);
    hud.received = {};
    hud.pause_updated = {};
    hud.rtt_us = 0;
    hud.error = 0;
    hud.finished = false;
    hud.pause = {};
  }
  if (Env("HLEIG_ROOM_BUFFERED") == "0") sampler = nullptr;
  return std::unique_ptr<FrameLink>(new FrameLink(std::make_unique<Impl>(std::move(ticket), sampler)));
}

int FrameLink::Seat() const { return impl_->ticket.seat; }
bool FrameLink::UsesInputBuffer() const { return impl_->sampler != nullptr; }

bool FrameLink::BeginLoading(int level, const std::array<std::uint8_t, 32>& state) {
  const std::lock_guard lock(impl_->mutex);
  if (level < 1 || level > 255 || impl_->cancelled || impl_->telemetry.error ||
      impl_->loading != LoadingState::Idle || impl_->work || impl_->consumed != -1) return false;
  impl_->load = Impl::Load{level, state};
  impl_->loading = LoadingState::Waiting;
  impl_->changed.notify_all();
  return true;
}

LoadingState FrameLink::ReadLoading() const {
  const std::lock_guard lock(impl_->mutex);
  return impl_->loading;
}

std::optional<Frame> FrameLink::WaitForFrame(int frame, const Pad& local, std::uint8_t preceding_host_draft, bool pause) {
  std::unique_lock lock(impl_->mutex);
  if (!impl_->BeginFrame(frame, local, preceding_host_draft, pause)) return {};
  impl_->changed.wait_until(lock, impl_->frame_deadline,
                            [this] { return impl_->cancelled || !impl_->work; });
  Frame result{};
  return impl_->ReadFrame(result) == FramePoll::Ready ? std::optional(result) : std::nullopt;
}

bool FrameLink::RequestBufferedFrame(int frame, std::uint8_t preceding_host_draft, bool pause) {
  const std::lock_guard lock(impl_->mutex);
  return impl_->sampler && impl_->BeginFrame(frame, Pad{}, preceding_host_draft, pause);
}

FramePoll FrameLink::PollBufferedFrame(Frame& frame) {
  const std::lock_guard lock(impl_->mutex);
  return impl_->ReadFrame(frame);
}

PauseStatus FrameLink::ReadPause() const {
  const std::lock_guard lock(impl_->mutex);
  return impl_->pause_status;
}

bool FrameLink::ConfirmPause(int frame, const std::array<std::uint8_t, 32>& state) {
  const std::lock_guard lock(impl_->mutex);
  if (impl_->cancelled || impl_->telemetry.error || impl_->pause_report ||
      impl_->work || frame != impl_->consumed || frame != impl_->pause_status.frame ||
      impl_->pause_status.phase != PausePhase::Pausing) return false;
  impl_->pause_report = Impl::Checkpoint{frame, state};
  impl_->changed.notify_all();
  return true;
}

void FrameLink::RequestResume() {
  const std::lock_guard lock(impl_->mutex);
  if (impl_->pause_report && impl_->pause_status.phase == PausePhase::Paused) {
    impl_->resume_requested = true;
    impl_->changed.notify_all();
  }
}

void FrameLink::ResumeFrameApplied(int frame) {
  auto& hud = Hud();
  const std::lock_guard lock(hud.mutex);
  if (hud.pause.phase == PausePhase::Synchronizing && hud.pause.frame == frame - 1) {
    hud.pause = {};
    hud.pause_updated = Clock::now();
  }
}

bool FrameLink::PublishLastDraft(int frame, std::uint8_t draft) {
  std::unique_lock lock(impl_->mutex);
  if (impl_->ticket.mode != RoomMode::TraceRoute || Seat() != 1 ||
      impl_->cancelled || impl_->telemetry.error || impl_->work ||
      impl_->result_report || impl_->result_confirmed || frame != impl_->consumed ||
      frame < 0 || frame == std::numeric_limits<int>::max() || !DraftValid(draft)) {
    return false;
  }
  if (impl_->sampler && !impl_->QueueDraft(frame, draft)) return false;
  impl_->done.reset();
  impl_->work = Impl::Work{frame + 1, {}, draft, true, false};
  impl_->changed.notify_all();
  return impl_->changed.wait_for(lock, kResultDeadline + kWorkerSlack,
                                 [this] { return impl_->cancelled || !impl_->work; }) &&
         !impl_->cancelled && impl_->done.has_value();
}

bool FrameLink::ConfirmResult(int frame, int winner, const std::array<std::uint8_t, 32>& state) {
  std::unique_lock lock(impl_->mutex);
  if (impl_->cancelled || impl_->telemetry.error || impl_->work || impl_->result_report ||
      impl_->result_confirmed || frame != impl_->consumed || frame < 0 || winner < 0 || winner > 2) return false;
  impl_->result_report = Impl::Result{frame, winner, state};
  impl_->changed.notify_all();
  return impl_->changed.wait_for(lock, kResultDeadline + kWorkerSlack,
                                 [this] { return impl_->cancelled || !impl_->result_report; }) &&
         !impl_->cancelled && impl_->result_confirmed;
}

void FrameLink::LeaveAndCancel() {
  const std::lock_guard lock(impl_->mutex);
  impl_->leaving = true;
  impl_->cancelled = true;
  impl_->worker.request_stop();
  impl_->changed.notify_all();
}

Telemetry FrameLink::ReadTelemetry() const {
  const std::lock_guard lock(impl_->mutex);
  return impl_->telemetry;
}

bool RoomHudRequested() {
  return !Env("HLEIG_ROOM_ORIGIN").empty() && HexValid(Env("HLEIG_ROOM_ID"), 32);
}

void ReportRoomFault() {
  PublishHud(0, -3);
}

HudSample ReadRoomHud() {
  auto& hud = Hud();
  const std::lock_guard lock(hud.mutex);
  const auto now = Clock::now();
  if (hud.pause.phase != PausePhase::Idle && hud.pause.phase != PausePhase::Failed) {
    if (now - hud.pause_updated >= kHudStale) return {HudSample::State::TimedOut, 0, hud.pause};
    auto pause = hud.pause;
    if (pause.phase == PausePhase::Resuming && pause.remaining_ms > 0) {
      const auto elapsed_ms = std::chrono::duration_cast<std::chrono::milliseconds>(now - hud.pause_updated);
      pause.remaining_ms = std::max(0, pause.remaining_ms - static_cast<int>(elapsed_ms.count()));
      if (pause.remaining_ms == 0) pause.phase = PausePhase::Synchronizing;
    }
    return {HudSample::State::Connected, hud.rtt_us, pause};
  }
  if (hud.finished) return {HudSample::State::Finished, hud.rtt_us};
  if (hud.error) return {HudSample::State::Unavailable, 0};
  if (hud.received < hud.pause_updated && now - hud.pause_updated < kHudStale) {
    return {HudSample::State::Measuring, 0};
  }
  if (hud.received == Clock::time_point{}) return {};
  if (now - hud.received >= kHudStale) return {HudSample::State::TimedOut, 0};
  return {HudSample::State::Connected, hud.rtt_us};
}

}  // namespace ds_ignition::room
