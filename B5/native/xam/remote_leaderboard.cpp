#include "remote_leaderboard.h"

#include <algorithm>
#include <chrono>
#include <bit>
#include <charconv>
#include <cstdlib>
#include <format>
#include <limits>
#include <memory>
#include <mutex>
#include <string>

#define JSON_HAS_FILESYSTEM 0
#define JSON_HAS_EXPERIMENTAL_FILESYSTEM 0
#include <json.hpp>

#if defined(__ANDROID__)
#include <SDL3/SDL_system.h>
#include <jni.h>
#elif defined(_WIN32)
#include <windows.h>
#include <winhttp.h>
#endif

namespace rex::xam {
namespace {

using Json = nlohmann::json;
constexpr auto kTitle = "58410A7B";
constexpr auto kSource = "hleig-native-http-v1";
constexpr auto kTransportColumn = 65535;
constexpr auto kServerDoubleType = 3;
constexpr std::uint64_t kPositiveNormal = 0x0010000000000000ULL;
constexpr std::uint32_t kMaxTicks = 0x3FEFFFFF;
constexpr std::uint64_t kLocalXuid = 0xB13EBABEBABEBABEULL;
constexpr std::size_t kMaxResponse = 256 * 1024;

std::string_view Environment(const char* name, std::span<char> buffer) noexcept {
#if defined(_WIN32)
  const auto length = GetEnvironmentVariableA(name, buffer.data(), static_cast<DWORD>(buffer.size()));
  return length && length < buffer.size() ? std::string_view(buffer.data(), length) : std::string_view{};
#else
  (void)buffer;
  const char* value = std::getenv(name);
  return value ? value : "";
#endif
}

#if defined(__ANDROID__)
std::string Request(const char* operation, const std::string& json) {
  auto* env = static_cast<JNIEnv*>(SDL_GetAndroidJNIEnv());
  if (!env || env->PushLocalFrame(8) != JNI_OK) {
    if (env && env->ExceptionCheck()) env->ExceptionClear();
    return {};
  }
  const auto activity = static_cast<jobject>(SDL_GetAndroidActivity());
  const auto type = activity ? env->GetObjectClass(activity) : nullptr;
  const auto method = type ? env->GetMethodID(
      type, "postLeaderboard", "(Ljava/lang/String;Ljava/lang/String;)Ljava/lang/String;") : nullptr;
  const auto action = method ? env->NewStringUTF(operation) : nullptr;
  const auto data = action ? env->NewStringUTF(json.c_str()) : nullptr;
  const auto reply = data ? static_cast<jstring>(env->CallObjectMethod(activity, method, action, data))
                          : nullptr;
  std::string result;
  if (reply && !env->ExceptionCheck()) {
    if (const char* text = env->GetStringUTFChars(reply, nullptr)) {
      const auto length = env->GetStringUTFLength(reply);
      if (length > 0 && static_cast<std::size_t>(length) <= kMaxResponse) {
        result.assign(text, length);
      }
      env->ReleaseStringUTFChars(reply, text);
    }
  }
  if (env->ExceptionCheck()) env->ExceptionClear();
  env->PopLocalFrame(nullptr);
  return result;
}
#elif defined(_WIN32)
std::wstring Wide(std::string_view ascii) { return {ascii.begin(), ascii.end()}; }

struct CloseHttp {
  void operator()(void* handle) const noexcept { WinHttpCloseHandle(handle); }
};
using HttpHandle = std::unique_ptr<void, CloseHttp>;

std::string Request(const char* operation, std::string json) {
  char input[1024], device_key[65], credential[513];
  const auto origin = Wide(Environment("HLEIG_LB_ORIGIN", input));
  const auto device = Environment("HLEIG_LB_DEVICE", device_key);
  const auto token = Environment("HLEIG_LB_TOKEN", credential);
  if (device.size() != 64 || !std::ranges::all_of(token, [](char c) { return c >= 33 && c <= 126; })) {
    return {};
  }
  URL_COMPONENTSW url{};
  url.dwStructSize = sizeof(url);
  url.dwHostNameLength = static_cast<DWORD>(-1);
  url.dwUrlPathLength = static_cast<DWORD>(-1);
  url.dwExtraInfoLength = static_cast<DWORD>(-1);
  url.dwUserNameLength = static_cast<DWORD>(-1);
  url.dwPasswordLength = static_cast<DWORD>(-1);
  if (!WinHttpCrackUrl(origin.c_str(), 0, 0, &url) || !url.dwHostNameLength ||
      url.dwExtraInfoLength || url.dwUserNameLength || url.dwPasswordLength ||
      (url.nScheme != INTERNET_SCHEME_HTTP && url.nScheme != INTERNET_SCHEME_HTTPS)) {
    return {};
  }
  const std::wstring_view mount = url.dwUrlPathLength
      ? std::wstring_view(url.lpszUrlPath, url.dwUrlPathLength) : std::wstring_view{};
  const bool mounted = mount == L"/hleig" || mount == L"/hleig/";
  if (!mounted && !mount.empty() && mount != L"/") return {};
  auto host = std::wstring(url.lpszHostName, url.dwHostNameLength);
  if (host.starts_with(L"[") && host.ends_with(L"]")) {
    host = host.substr(1, host.size() - 2);
  }
  const HttpHandle session(WinHttpOpen(L"HLEIG Ignition", WINHTTP_ACCESS_TYPE_NO_PROXY,
                                      WINHTTP_NO_PROXY_NAME, WINHTTP_NO_PROXY_BYPASS, 0));
  if (!session || !WinHttpSetTimeouts(session.get(), 2000, 1500, 1500, 2000)) return {};
  const HttpHandle connection(WinHttpConnect(session.get(), host.c_str(), url.nPort, 0));
  if (!connection) return {};
  const std::wstring path = (mounted ? L"/hleig/v2/xam/" : L"/v2/xam/") + Wide(operation);
  const HttpHandle request(WinHttpOpenRequest(connection.get(), L"POST", path.c_str(), nullptr,
      WINHTTP_NO_REFERER, WINHTTP_DEFAULT_ACCEPT_TYPES,
      url.nScheme == INTERNET_SCHEME_HTTPS ? WINHTTP_FLAG_SECURE : 0));
  DWORD redirects = WINHTTP_OPTION_REDIRECT_POLICY_NEVER;
  if (!request || !WinHttpSetOption(request.get(), WINHTTP_OPTION_REDIRECT_POLICY,
                                     &redirects, sizeof(redirects))) return {};
  std::wstring headers = L"Content-Type: application/json\r\nConnection: close\r\n"
                         L"X-HLEIG-Platform: windows\r\nX-HLEIG-Device: ";
  headers += Wide(device) + L"\r\n";
  if (!token.empty()) headers += L"Authorization: Bearer " + Wide(token) + L"\r\n";
  auto bytes = static_cast<DWORD>(json.size());
  if (!WinHttpSendRequest(request.get(), headers.c_str(), static_cast<DWORD>(headers.size()),
                          json.data(), bytes, bytes, 0) || !WinHttpReceiveResponse(request.get(), nullptr)) return {};
  DWORD status = 0;
  DWORD size = sizeof(status);
  if (!WinHttpQueryHeaders(request.get(), WINHTTP_QUERY_STATUS_CODE | WINHTTP_QUERY_FLAG_NUMBER,
                           WINHTTP_HEADER_NAME_BY_INDEX, &status, &size, WINHTTP_NO_HEADER_INDEX) ||
      status != 200) return {};
  std::string result;
  char buffer[4096];
  for (;;) {
    DWORD read = 0;
    if (!WinHttpReadData(request.get(), buffer, sizeof(buffer), &read) ||
        result.size() + read > kMaxResponse) return {};
    if (!read) return result;
    result.append(buffer, read);
  }
}
#endif

Json RequestJson(const char* operation, const Json& payload) {
  auto parsed = Json::parse(Request(operation, payload.dump()), nullptr, false);
  if (!parsed.is_object() || parsed.value("title_id", "") != kTitle) {
    return {};
  }
  return parsed;
}


using Clock = std::chrono::steady_clock;
struct LoginState {
  std::mutex mutex;
  Clock::time_point until{};
  bool connected = false;
};

LoginState& State() {
  static LoginState value;
  return value;
}

void Invalidate() noexcept {
  auto& state = State();
  std::lock_guard guard(state.mutex);
  state.connected = false;
  state.until = Clock::now() + std::chrono::seconds(5);
}

Json Post(const char* operation, const Json& payload) {
  if (!RemoteLeaderboardAuthenticated()) return {};
  auto result = RequestJson(operation, payload);
  if (!result.is_object()) Invalidate();
  return result;
}

std::optional<std::uint64_t> Hex(const Json& value) {
  const auto& text = value.get_ref<const std::string&>();
  if (text.size() != 16) {
    return std::nullopt;
  }
  std::uint64_t result = 0;
  const auto parsed = std::from_chars(text.data(), text.data() + text.size(), result, 16);
  if (parsed.ec != std::errc{} || parsed.ptr != text.data() + text.size()) {
    return std::nullopt;
  }
  return result;
}

// Pack one timed attempt in a positive finite double's bits. Ordering by this
// single column compares elapsed ticks first and retains the column from that attempt.
std::optional<std::uint64_t> EncodeAttempt(const LeaderboardViewInput& view) {
  if (!RemoteLeaderboardView(view.view_id) || !view.rating || *view.rating >= 0 ||
      *view.rating < std::numeric_limits<std::int32_t>::min() || view.values.size() > 1) {
    return std::nullopt;
  }
  const auto ticks = ~static_cast<std::uint32_t>(*view.rating);
  if (ticks > kMaxTicks) {
    return std::nullopt;
  }
  std::uint32_t property = 0;
  if (!view.values.empty()) {
    const auto& value = view.values.front();
    if (value.column_id != 1 || value.value_type != 1 ||
        value.value_bits > std::numeric_limits<std::uint32_t>::max()) {
      return std::nullopt;
    }
    property = static_cast<std::uint32_t>(value.value_bits);
  }
  const std::uint64_t sort_key = ticks * 2ULL + !view.values.empty();
  return kPositiveNormal + (sort_key << 32) + property;
}

std::optional<LeaderboardStatsCore::SnapshotRow> DecodeRow(const Json& item, std::uint32_t view) {
  const auto xuid = Hex(item.at("xuid"));
  const auto rank = item.at("rank").get<std::uint64_t>();
  const auto& values = item.at("values");
  if (!xuid || !*xuid || !rank || rank > std::numeric_limits<std::uint32_t>::max() ||
      item.value("board_key", "") != kSource || !values.is_array() || values.size() != 1) {
    return std::nullopt;
  }
  const auto& value = values.front();
  const auto bits = Hex(value.at("value_bits"));
  if (value.at("column_id") != kTransportColumn || value.at("value_type") != kServerDoubleType ||
      !bits || *bits < kPositiveNormal) {
    return std::nullopt;
  }
  const std::uint64_t encoded = *bits - kPositiveNormal;
  const std::uint64_t sort_key = encoded >> 32;
  const std::uint64_t ticks = sort_key >> 1;
  if (ticks > kMaxTicks || (!(sort_key & 1) && static_cast<std::uint32_t>(encoded) != 0)) {
    return std::nullopt;
  }
  LeaderboardStatsCore::SnapshotRow row;
  row.xuid = *xuid;
  row.view_id = view;
  row.rank = static_cast<std::uint32_t>(rank);
  row.rating = std::bit_cast<std::int32_t>(~static_cast<std::uint32_t>(ticks));
  const auto& name = item.at("gamertag").get_ref<const std::string&>();
  // The wire field is UTF-8. XAM's core takes UTF-16 and re-encodes the
  // name into its 16-byte inline slot, including the terminator. Keep both
  // the old ASCII masks and every approved Han character intact.
  for (std::size_t i = 0; i < name.size() && i < 15;) {
    const auto first = static_cast<unsigned char>(name[i++]);
    if (first >= 0x20 && first < 0x7F) {
      row.gamertag.push_back(static_cast<char16_t>(first));
      continue;
    }
    if (first >= 0xE3 && first <= 0xE9 && i + 1 < name.size() && i + 1 < 15) {
      const auto second = static_cast<unsigned char>(name[i]);
      const auto third = static_cast<unsigned char>(name[i + 1]);
      const auto cp = ((first & 15) << 12) | ((second & 63) << 6) | (third & 63);
      if ((second & 0xC0) == 0x80 && (third & 0xC0) == 0x80 &&
          ((cp >= 0x3400 && cp <= 0x4DBF) || (cp >= 0x4E00 && cp <= 0x9FFF))) {
        row.gamertag.push_back(static_cast<char16_t>(cp));
        i += 2;
        continue;
      }
    }
    row.gamertag.push_back(u'?');
  }
  if (sort_key & 1) {
    row.values.push_back({1, 1, static_cast<std::uint32_t>(encoded)});
  }
  return row;
}

}  // namespace


bool RemoteLeaderboardAuthenticated() noexcept {
  if (!RemoteLeaderboardEnabled()) return false;
  auto& state = State();
  std::lock_guard guard(state.mutex);
  if (Clock::now() < state.until) return state.connected;
  state.connected = false;
  try {
    const auto login = RequestJson("login", {{"title_id", kTitle}});
    state.connected = login.is_object() && login.value("status", "") == "logged_in";
  } catch (...) {
    state.connected = false;
  }
  state.until = Clock::now() + std::chrono::seconds(state.connected ? 300 : 5);
  return state.connected;
}

bool RemoteLeaderboardEnabled() noexcept {
  char state[16];
  return Environment("HLEIG_LB_MODE", state) == "active";
}

bool RemoteLeaderboardView(std::uint32_t view_id) {
  return view_id >= 13 && view_id <= 16;
}

bool WriteRemoteLeaderboard(std::uint64_t xuid,
                            std::span<const LeaderboardViewInput> views) noexcept {
  try {
    Json records = Json::array();
    for (const auto& view : views) {
      const auto bits = EncodeAttempt(view);
      if (!bits) {
        return false;
      }
      records.push_back({{"view_id", view.view_id}, {"board_key", kSource},
                         {"values", Json::array({{{"column_id", kTransportColumn},
                                                  {"value_type", kServerDoubleType},
                                                  {"value_bits", std::format("{:016X}", *bits)}}})}});
    }
    if (xuid != kLocalXuid) return false;
    const auto result = Post("write-stats", {
        {"title_id", kTitle}, {"source", kSource}, {"views", records},
    });
    return result.is_object() && result.value("status", "") == "accepted" &&
           result.value("accepted_columns", std::size_t{0}) == views.size();
  } catch (const std::exception&) {
    return false;
  }
}

bool FlushRemoteLeaderboard(std::uint64_t xuid) noexcept {
  try {
    if (xuid != kLocalXuid) return false;
    const auto result = Post("flush-stats", {{"title_id", kTitle}});
    return result.is_object() && result.value("status", "") == "accepted" &&
           result.value("persisted", false);
  } catch (const std::exception&) {
    return false;
  }
}

std::optional<std::vector<LeaderboardStatsCore::SnapshotView>> ReadRemoteLeaderboard(
    std::span<const LeaderboardColumnSpec> specs, std::span<const std::uint64_t> xuids,
    bool by_rank, std::uint64_t pivot, std::uint32_t max_rows) noexcept {
  try {
    Json requested = Json::array();
    for (const auto& spec : specs) {
      requested.push_back({{"view_id", spec.view_id}, {"columns", {kTransportColumn}},
                           {"sort_column_id", kTransportColumn}, {"order", "asc"}});
    }
    Json payload = {{"title_id", kTitle}, {"specs", requested}, {"by_rank", by_rank},
                    {"pivot", pivot}, {"max_rows", max_rows}};
    if (!xuids.empty()) {
      auto& filter = payload["xuids"] = Json::array();
      for (const auto xuid : xuids) {
        filter.push_back(std::format("{:016X}", xuid));
      }
    }
    const auto response = Post("read-stats", payload);
    const auto owner = Hex(response.at("owner_xuid"));
    const auto& returned = response.at("views");
    if (!owner || !*owner || !returned.is_array() || returned.size() != specs.size()) {
      return std::nullopt;
    }
    std::vector<LeaderboardStatsCore::SnapshotView> output;
    for (std::size_t i = 0; i < specs.size(); ++i) {
      const auto& view = returned[i];
      const auto total = view.at("total_rows").get<std::uint64_t>();
      const auto& rows = view.at("rows");
      if (view.at("view_id") != specs[i].view_id || total > std::numeric_limits<std::uint32_t>::max() ||
          !rows.is_array() || rows.size() > max_rows || rows.size() > total) {
        return std::nullopt;
      }
      LeaderboardStatsCore::SnapshotView snapshot{
          .view_id = specs[i].view_id,
          .total_rows = static_cast<std::uint32_t>(total),
          .column_ids = specs[i].column_ids,
          .rows = {},
      };
      std::uint32_t previous_rank = 0;
      for (const auto& item : rows) {
        auto row = DecodeRow(item, snapshot.view_id);
        if (!row || row->rank <= previous_rank || row->rank > total) {
          return std::nullopt;
        }
        previous_rank = row->rank;
        if (row->xuid == *owner) row->xuid = kLocalXuid;
        snapshot.rows.push_back(std::move(*row));
      }
      if (!snapshot.rows.empty()) {
        output.push_back(std::move(snapshot));
      }
    }
    return output;
  } catch (const std::exception&) {
    return std::nullopt;
  }
}

}  // namespace rex::xam
