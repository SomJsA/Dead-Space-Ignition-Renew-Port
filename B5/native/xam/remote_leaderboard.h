#pragma once

#include "xam/leaderboard_stats_core.h"

namespace rex::xam {
[[nodiscard]] bool RemoteLeaderboardEnabled() noexcept;
bool RemoteLeaderboardAuthenticated() noexcept;

[[nodiscard]] bool RemoteLeaderboardView(std::uint32_t view_id);
[[nodiscard]] bool WriteRemoteLeaderboard(std::uint64_t xuid,
                                           std::span<const LeaderboardViewInput> views) noexcept;
[[nodiscard]] bool FlushRemoteLeaderboard(std::uint64_t xuid) noexcept;
[[nodiscard]] std::optional<std::vector<LeaderboardStatsCore::SnapshotView>> ReadRemoteLeaderboard(
    std::span<const LeaderboardColumnSpec> specs, std::span<const std::uint64_t> xuids,
    bool by_rank, std::uint64_t pivot, std::uint32_t max_rows) noexcept;

}  // namespace rex::xam
