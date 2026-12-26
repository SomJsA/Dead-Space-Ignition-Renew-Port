#include "xam/leaderboard_store.h"

#include <algorithm>
#include <array>
#include <charconv>
#include <chrono>
#include <cstdio>
#include <format>
#include <system_error>
#include <utility>

#include <rex/logging/log_category.h>
#include <rex/platform/file.h>

#if defined(HLEIG_REMOTE_LEADERBOARD)
#include "remote_leaderboard.h"
#endif

#if defined(_WIN32)
#include <io.h>
#include <share.h>
#else
#include <fcntl.h>
#include <sys/stat.h>
#include <unistd.h>
#endif


namespace rex::xam {

namespace {

constexpr u64 kFileTimeUnixEpoch = 116444736000000000ull;

std::FILE* OpenScoreForSync(const std::filesystem::path& path) {
#if defined(_WIN32)
  std::error_code error;
  if (!std::filesystem::is_regular_file(std::filesystem::symlink_status(path, error)) || error) {
    return nullptr;
  }
  return _wfsopen(path.c_str(), L"r+b", _SH_DENYWR);
#else
  const int descriptor = open(path.c_str(), O_RDWR | O_CLOEXEC | O_NOFOLLOW | O_NONBLOCK);
  if (descriptor < 0) {
    return nullptr;
  }
  struct stat info {};
  std::FILE* file = fstat(descriptor, &info) == 0 && S_ISREG(info.st_mode)
                        ? fdopen(descriptor, "r+b")
                        : nullptr;
  if (!file) {
    close(descriptor);
  }
  return file;
#endif
}

bool VerifyAndSyncFile(const std::filesystem::path& path, std::span<const u8> bytes) {
  std::FILE* file = OpenScoreForSync(path);
  if (!file) {
    return false;
  }
  std::array<u8, 4096> buffer;
  while (!bytes.empty()) {
    const auto chunk = bytes.first(std::min(bytes.size(), buffer.size()));
    if (std::fread(buffer.data(), 1, chunk.size(), file) != chunk.size() ||
        !std::equal(chunk.begin(), chunk.end(), buffer.begin())) {
      break;
    }
    bytes = bytes.subspan(chunk.size());
  }
  const bool exact = bytes.empty() && std::fgetc(file) == EOF && !std::ferror(file);
#if defined(_WIN32)
  // _commit flushes the file handle. It does not separately flush rename metadata.
  const bool synced = exact && _commit(_fileno(file)) == 0;
#else
  const bool synced = exact && fsync(fileno(file)) == 0;
#endif
  return std::fclose(file) == 0 && synced;
}

#if !defined(_WIN32)
std::filesystem::path FindExistingDirectory(const std::filesystem::path& path) {
  std::error_code error;
  auto directory = std::filesystem::absolute(path, error);
  if (error) {
    return {};
  }
  while (!std::filesystem::is_directory(directory, error)) {
    const auto parent = directory.parent_path();
    if (parent.empty() || parent == directory) {
      return {};
    }
    directory = parent;
  }
  return directory;
}

bool SyncDirectories(const std::filesystem::path& path, const std::filesystem::path& root) {
  std::error_code error;
  auto directory = std::filesystem::absolute(path, error);
  if (error || root.empty()) {
    return false;
  }
  for (;;) {
    const int descriptor = open(directory.c_str(), O_RDONLY | O_DIRECTORY | O_CLOEXEC);
    if (descriptor < 0) {
      return false;
    }
    const bool synced = fsync(descriptor) == 0;
    if (close(descriptor) != 0 || !synced) {
      return false;
    }
    if (directory == root) {
      return true;
    }

    const auto parent = directory.parent_path();
    if (parent.empty() || parent == directory) {
      return false;
    }
    directory = parent;
  }
}
#endif

}  // namespace

LeaderboardStore::LeaderboardStore(std::filesystem::path user_content_root, u32 title_id,
                                   std::u16string local_gamertag)
    : user_content_root_(std::move(user_content_root)),
      title_id_(title_id),
      core_(title_id, std::move(local_gamertag)) {}

LeaderboardStore::~LeaderboardStore() = default;

std::filesystem::path LeaderboardStore::GetScorePath(u64 xuid) const {
  return user_content_root_ / "leaderboard" / std::format("{:08X}", title_id_) /
         std::format("{:016X}", xuid) / "stats.bin";
}

u64 LeaderboardStore::CurrentFileTime() {
  const auto since_epoch = std::chrono::system_clock::now().time_since_epoch();
  const u64 ticks =
      static_cast<u64>(std::chrono::duration_cast<std::chrono::nanoseconds>(since_epoch).count()) /
      100ull;
  return ticks + kFileTimeUnixEpoch;
}

bool LeaderboardStore::WriteViews(u64 xuid, std::span<const LeaderboardViewInput> views) {
  if (!xuid || views.empty()) {
    return false;
  }
  std::lock_guard lock(mutex_);
#if defined(HLEIG_REMOTE_LEADERBOARD)
  if (title_id_ == kDeadSpaceIgnitionTitleId && RemoteLeaderboardEnabled()) {
    return WriteRemoteLeaderboard(xuid, views);
  }
#endif
  if (EnsureLoadedLocked(xuid, true) == LoadStatus::kUnreadable) {
    return false;
  }
  LeaderboardStatsCore candidate = core_;
  if (!candidate.WriteViews(xuid, views, CurrentFileTime())) {
    return false;
  }
#if !defined(_WIN32)
  // The writer may create ancestors beyond the XUID directory on its first attempt.
  if (directory_sync_root_.empty()) {
    const auto title_directory = GetScorePath(xuid).parent_path().parent_path();
    directory_sync_root_ = FindExistingDirectory(title_directory);
  }
#endif
  if (!SaveLocked(xuid, candidate)) {
    return false;
  }
  core_ = std::move(candidate);
  loaded_xuids_.insert_or_assign(xuid, LoadStatus::kCommitted);
  return true;
}

std::optional<std::size_t> LeaderboardStore::Flush(u64 xuid) {
  std::lock_guard lock(mutex_);
#if defined(HLEIG_REMOTE_LEADERBOARD)
  if (title_id_ == kDeadSpaceIgnitionTitleId && RemoteLeaderboardEnabled()) {
    return FlushRemoteLeaderboard(xuid) ? std::optional<std::size_t>{0} : std::nullopt;
  }
#endif
  const auto found = loaded_xuids_.find(xuid);
  if (found == loaded_xuids_.end() || found->second != LoadStatus::kCommitted) {
    return std::nullopt;
  }
  const auto path = GetScorePath(xuid);
  const auto bytes = core_.Serialize(xuid);
  if (!VerifyAndSyncFile(path, bytes)) {
    REXSYS_WARN("could not verify or sync committed leaderboard file: {}", path.string());
    return std::nullopt;
  }
#if !defined(_WIN32)
  if (!SyncDirectories(path.parent_path(), directory_sync_root_)) {
    REXSYS_WARN("could not sync committed leaderboard directory chain: {}", path.string());
    return std::nullopt;
  }
#endif
  return bytes.size();
}

bool LeaderboardStore::EncodeResults(u32 guest_buffer_address, u8* buffer, u32 buffer_size,
                                     std::span<const LeaderboardColumnSpec> specs,
                                     std::span<const u64> requested_xuids, bool by_rank, u64 pivot,
                                     u32 max_rows, u32* required_size, bool apply_title_capacity,
                                     bool derive_missing_columns) {
  std::lock_guard lock(mutex_);
#if defined(HLEIG_REMOTE_LEADERBOARD)
  if (title_id_ == kDeadSpaceIgnitionTitleId && RemoteLeaderboardEnabled() && !specs.empty() &&
      std::all_of(specs.begin(), specs.end(), [](const auto& spec) {
        return RemoteLeaderboardView(spec.view_id);
      })) {
    const u64 header = kLeaderboardResultsHeaderSize + kLeaderboardResultsViewSize * specs.size();
    u64 row_bytes = 0;
    for (const auto& spec : specs) {
      row_bytes += kLeaderboardResultsRowSize +
                   kLeaderboardResultsColumnSize * spec.column_ids.size();
    }
    u32 count = std::min(max_rows, 100u);
    if (buffer && apply_title_capacity) {
      count = buffer_size > header ? static_cast<u32>(std::min<u64>(
          count, (buffer_size - header) / row_bytes)) : 0;
    }
    if (!buffer) {
      if (required_size) {
        *required_size = static_cast<u32>(header + count * row_bytes);
      }
      return false;
    }
    if (!count) {
      return LeaderboardStatsCore::EncodeSnapshots(
          guest_buffer_address, buffer, buffer_size, {}, required_size);
    }
    const auto snapshots = ReadRemoteLeaderboard(specs, requested_xuids, by_rank, pivot, count);
    return snapshots && LeaderboardStatsCore::EncodeSnapshots(
        guest_buffer_address, buffer, buffer_size, *snapshots, required_size);
  }
#endif
  const bool by_xuid = !by_rank && pivot != 0;
  if (by_xuid || (by_rank && requested_xuids.empty())) {
    // Pivot queries filter after ranking, so they need the full candidate set.
    EnsureLoadedAllLocked();
  }
  if (by_xuid) {
    EnsureLoadedLocked(pivot);
  } else {
    for (u64 xuid : requested_xuids) {
      EnsureLoadedLocked(xuid);
    }
  }
  return core_.EncodeResults(guest_buffer_address, buffer, buffer_size, specs, requested_xuids,
                             by_rank, pivot, max_rows, required_size, apply_title_capacity,
                             derive_missing_columns);
}

void LeaderboardStore::EnsureLoadedAllLocked() {
  const std::filesystem::path score_root =
      user_content_root_ / "leaderboard" / std::format("{:08X}", title_id_);
  std::error_code error;
  if (!std::filesystem::is_directory(score_root, error)) {
    return;
  }

  for (std::filesystem::directory_iterator iterator(score_root, error), end;
       !error && iterator != end; iterator.increment(error)) {
    const std::string name = iterator->path().filename().string();
    if (name.size() != 16 || iterator->path().filename() == "stats.bin") {
      continue;
    }
    u64 xuid = 0;
    const char* begin = name.data();
    const auto parsed = std::from_chars(begin, begin + name.size(), xuid, 16);
    if (parsed.ec != std::errc{} || parsed.ptr != begin + name.size() || !xuid) {
      continue;
    }
    EnsureLoadedLocked(xuid);
  }
}

LeaderboardStore::LoadStatus LeaderboardStore::EnsureLoadedLocked(u64 xuid, bool retry_unloaded) {
  if (!xuid) {
    return LoadStatus::kMissing;
  }
  const auto found = loaded_xuids_.find(xuid);
  if (found != loaded_xuids_.end() &&
      (!retry_unloaded || found->second == LoadStatus::kLoaded ||
       found->second == LoadStatus::kCommitted)) {
    return found->second;
  }
  const LoadStatus status = LoadLocked(xuid);
  loaded_xuids_.insert_or_assign(xuid, status);
  return status;
}

LeaderboardStore::LoadStatus LeaderboardStore::LoadLocked(u64 xuid) {
  const std::filesystem::path path = GetScorePath(xuid);
  std::error_code error;
  const auto status = std::filesystem::symlink_status(path, error);
  if (status.type() == std::filesystem::file_type::not_found &&
      (!error || error == std::errc::no_such_file_or_directory)) {
    return LoadStatus::kMissing;
  }
  if (error || !std::filesystem::is_regular_file(path, error)) {
    REXSYS_WARN("leaderboard store is not readable: {}", path.string());
    return LoadStatus::kUnreadable;
  }
  auto bytes = rex::platform::ReadHostFile(path);
  if (!bytes) {
    REXSYS_WARN("leaderboard store read failed for {:016X}: {}", xuid, bytes.error().message);
    return LoadStatus::kUnreadable;
  }
  if (!core_.Deserialize(xuid, *bytes)) {
    REXSYS_WARN("leaderboard store is invalid: {}", path.string());
    return LoadStatus::kUnreadable;
  }
  return LoadStatus::kLoaded;
}

bool LeaderboardStore::SaveLocked(u64 xuid, const LeaderboardStatsCore& candidate) const {
  const std::vector<u8> bytes = candidate.Serialize(xuid);
  auto written = rex::platform::WriteHostFile(GetScorePath(xuid), bytes);
  if (!written) {
    REXSYS_WARN("leaderboard store write failed for {:016X}: {}", xuid, written.error().message);
    return false;
  }
  return true;
}

}  // namespace rex::xam
