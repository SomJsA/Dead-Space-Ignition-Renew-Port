/**
 * Host I/O wrapper for the standard-library leaderboard stats core.
 */

#pragma once

#include <cstddef>
#include <filesystem>
#include <map>
#include <mutex>
#include <optional>
#include <span>
#include <string>
#include <vector>

#include <rex/types.h>

#include "xam/leaderboard_stats_core.h"

namespace rex::xam {

class LeaderboardStore final {
 public:
  LeaderboardStore(std::filesystem::path user_content_root, u32 title_id,
                   std::u16string local_gamertag);
  ~LeaderboardStore();

  LeaderboardStore(const LeaderboardStore&) = delete;
  LeaderboardStore& operator=(const LeaderboardStore&) = delete;

  [[nodiscard]] bool WriteViews(u64 xuid, std::span<const LeaderboardViewInput> views);
  // Confirms the last committed write in this store and syncs its exact file bytes.
  // POSIX also syncs the directory chain for the published pathname.
  [[nodiscard]] std::optional<std::size_t> Flush(u64 xuid);
  [[nodiscard]] bool EncodeResults(u32 guest_buffer_address, u8* buffer, u32 buffer_size,
                                   std::span<const LeaderboardColumnSpec> specs,
                                   std::span<const u64> requested_xuids, bool by_rank, u64 pivot,
                                   u32 max_rows, u32* required_size,
                                   bool apply_title_capacity = true,
                                   bool derive_missing_columns = false);
  [[nodiscard]] std::filesystem::path GetScorePath(u64 xuid) const;

 private:
  enum class LoadStatus { kMissing, kLoaded, kUnreadable, kCommitted };

  LoadStatus EnsureLoadedLocked(u64 xuid, bool retry_unloaded = false);
  void EnsureLoadedAllLocked();
  [[nodiscard]] LoadStatus LoadLocked(u64 xuid);
  [[nodiscard]] bool SaveLocked(u64 xuid, const LeaderboardStatsCore& candidate) const;
  [[nodiscard]] static u64 CurrentFileTime();

  std::filesystem::path user_content_root_;
  u32 title_id_ = 0;
  std::mutex mutex_;
  LeaderboardStatsCore core_;
  std::map<u64, LoadStatus> loaded_xuids_;
#if !defined(_WIN32)
  std::filesystem::path directory_sync_root_;
#endif
};

}  // namespace rex::xam
