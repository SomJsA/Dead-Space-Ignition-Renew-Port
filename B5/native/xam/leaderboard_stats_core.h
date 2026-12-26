#pragma once

#include <array>
#include <cstddef>
#include <cstdint>
#include <map>
#include <optional>
#include <span>
#include <string>
#include <string_view>
#include <vector>

namespace rex::xam {

inline constexpr std::uint32_t kDeadSpaceIgnitionTitleId = 0x58410A7Bu;
inline constexpr std::uint32_t kLeaderboardStatsSpecSize = 136;
inline constexpr std::uint32_t kLeaderboardStatsMaxColumns = 64;
inline constexpr std::uint32_t kLeaderboardWriteViewSize = 12;
inline constexpr std::uint32_t kLeaderboardWriteColumnSize = 48;

inline constexpr std::uint32_t kLeaderboardResultsHeaderSize = 8;
inline constexpr std::uint32_t kLeaderboardResultsViewSize = 16;
inline constexpr std::uint32_t kLeaderboardResultsRowSize = 48;
inline constexpr std::uint32_t kLeaderboardResultsColumnSize = 24;
inline constexpr std::uint32_t kLeaderboardGamertagStorageSize = 16;

struct LeaderboardWritePayload {
  std::uint32_t session_object_ptr = 0;
  std::uint32_t padding = 0;
  std::uint64_t xuid = 0;
  std::uint32_t num_views = 0;
  std::uint32_t views_ptr = 0;
};

static_assert(sizeof(LeaderboardWritePayload) == 24);
static_assert(offsetof(LeaderboardWritePayload, xuid) == 8);
static_assert(offsetof(LeaderboardWritePayload, num_views) == 16);
static_assert(offsetof(LeaderboardWritePayload, views_ptr) == 20);

struct LeaderboardColumnSpec {
  std::uint32_t view_id = 0;
  std::vector<std::uint16_t> column_ids;
};

struct LeaderboardValue {
  std::uint32_t column_id = 0;
  std::uint32_t value_type = 0;
  std::uint64_t value_bits = 0;
};

struct LeaderboardViewInput {
  std::uint32_t view_id = 0;
  std::vector<LeaderboardValue> values;
  // The title's signed rating identifies a native score for this entire view.
  std::optional<std::int64_t> rating;
};

[[nodiscard]] bool ParseLeaderboardWritePayload(std::span<const std::uint8_t> bytes,
                                                LeaderboardWritePayload* out);
[[nodiscard]] bool ParseLeaderboardColumnSpec(const std::uint8_t* bytes, std::size_t size,
                                              LeaderboardColumnSpec* out);

/**
 * Pure local leaderboard model. It has no host I/O and is shared by the XAM
 * wrapper and the standalone regression tests.
 */
class LeaderboardStatsCore final {
 public:
  LeaderboardStatsCore(std::uint32_t title_id, std::u16string local_gamertag);

  [[nodiscard]] bool WriteViews(std::uint64_t xuid, std::span<const LeaderboardViewInput> views,
                                std::uint64_t submitted_filetime);
  [[nodiscard]] bool EncodeResults(std::uint32_t guest_buffer_address, std::uint8_t* buffer,
                                   std::uint32_t buffer_size,
                                   std::span<const LeaderboardColumnSpec> specs,
                                   std::span<const std::uint64_t> requested_xuids, bool by_rank,
                                   std::uint64_t pivot, std::uint32_t max_rows,
                                   std::uint32_t* required_size,
                                   bool apply_title_capacity = true,
                                   bool derive_missing_columns = false) const;

  [[nodiscard]] std::vector<std::uint8_t> Serialize(std::uint64_t xuid) const;
  [[nodiscard]] bool Deserialize(std::uint64_t xuid, std::span<const std::uint8_t> bytes);

 private:
  struct EntryKey {
    std::uint32_t view_id = 0;
    std::uint32_t column_id = 0;
    std::uint64_t xuid = 0;

    auto operator<=>(const EntryKey&) const = default;
  };

  struct Entry {
    std::uint64_t xuid = 0;
    std::uint32_t view_id = 0;
    std::uint32_t column_id = 0;
    std::uint32_t value_type = 0;
    std::uint64_t value_bits = 0;
    std::uint64_t submitted_filetime = 0;
    std::u16string gamertag;
  };

 public:
  struct SnapshotRow {
    std::uint64_t xuid = 0;
    std::uint32_t view_id = 0;
    std::uint64_t submitted_filetime = 0;
    std::u16string gamertag;
    std::vector<LeaderboardValue> values;
    std::uint32_t rank = 0;
    std::optional<std::int64_t> rating;
  };

  struct SnapshotView {
    std::uint32_t view_id = 0;
    std::uint32_t total_rows = 0;
    std::vector<std::uint16_t> column_ids;
    std::vector<SnapshotRow> rows;
  };

  [[nodiscard]] static bool EncodeSnapshots(std::uint32_t guest_buffer_address,
      std::uint8_t* buffer, std::uint32_t buffer_size, std::span<const SnapshotView> snapshots,
      std::uint32_t* required_size);

 private:
  [[nodiscard]] bool IsBetter(const Entry& candidate) const;
  [[nodiscard]] bool HasRatedRows(std::uint32_t view_id) const;
  [[nodiscard]] std::vector<SnapshotView> BuildSnapshots(
      std::span<const LeaderboardColumnSpec> specs, std::span<const std::uint64_t> requested_xuids,
      bool by_rank, std::uint64_t pivot, std::uint32_t max_rows,
      bool derive_missing_columns) const;
  [[nodiscard]] static std::uint32_t SnapshotSize(std::span<const SnapshotView> snapshots);

  std::uint32_t title_id_ = 0;
  std::u16string local_gamertag_;
  std::map<EntryKey, Entry> entries_;
};

}  // namespace rex::xam
