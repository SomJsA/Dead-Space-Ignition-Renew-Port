#include "xam/leaderboard_stats_core.h"

#include <algorithm>
#include <bit>
#include <cmath>
#include <cstring>
#include <limits>
#include <map>
#include <set>
#include <utility>

namespace rex::xam {

namespace {

using u8 = std::uint8_t;
using u16 = std::uint16_t;
using u32 = std::uint32_t;
using u64 = std::uint64_t;
using i64 = std::int64_t;

constexpr std::array<u8, 8> kLegacyStoreMagic = {'H', 'L', 'B', 'M', '0', '0', '0', '1'};
constexpr std::array<u8, 8> kRatedStoreMagic = {'H', 'L', 'B', 'M', '0', '0', '0', '2'};
constexpr u32 kLegacyStoreVersion = 1;
constexpr u32 kRatedStoreVersion = 2;
constexpr u32 kStoreHeaderSize = 32;
constexpr u32 kStoreRecordSize = 64;
constexpr u32 kMaxWriteViews = 10;
constexpr u32 kMaxResultRows = 100;
constexpr u32 kTitleCapacityRowSize = 52;
constexpr u32 kTitleCapacityColumnSize = 28;
constexpr u32 kMaxGamertagChars = kLeaderboardGamertagStorageSize - 1;
constexpr u32 kStatsValueInteger = 1;
constexpr u32 kStatsValueRating = 2;
constexpr u32 kStatsValueDouble = 3;
constexpr u8 kStatsValueUnavailable = 0xFF;
// V2 stores one rating marker ahead of its native view's logical columns.
constexpr u32 kRatingColumn = 0;
constexpr double kSyntheticTraceRouteMilliseconds = 39550.0;

u16 ReadBe16(const u8* bytes) {
  return static_cast<u16>((static_cast<u16>(bytes[0]) << 8) | bytes[1]);
}

u32 ReadBe32(const u8* bytes) {
  return (static_cast<u32>(bytes[0]) << 24) | (static_cast<u32>(bytes[1]) << 16) |
         (static_cast<u32>(bytes[2]) << 8) | static_cast<u32>(bytes[3]);
}

u64 ReadBe64(const u8* bytes) {
  return (static_cast<u64>(ReadBe32(bytes)) << 32) | ReadBe32(bytes + 4);
}

u16 ReadLe16(const u8* bytes) {
  return static_cast<u16>(bytes[0] | (static_cast<u16>(bytes[1]) << 8));
}

u32 ReadLe32(const u8* bytes) {
  return static_cast<u32>(bytes[0]) | (static_cast<u32>(bytes[1]) << 8) |
         (static_cast<u32>(bytes[2]) << 16) | (static_cast<u32>(bytes[3]) << 24);
}

u64 ReadLe64(const u8* bytes) {
  return static_cast<u64>(ReadLe32(bytes)) | (static_cast<u64>(ReadLe32(bytes + 4)) << 32);
}

void WriteBe16(u8* bytes, u16 value) {
  bytes[0] = static_cast<u8>(value >> 8);
  bytes[1] = static_cast<u8>(value);
}

void WriteBe32(u8* bytes, u32 value) {
  bytes[0] = static_cast<u8>(value >> 24);
  bytes[1] = static_cast<u8>(value >> 16);
  bytes[2] = static_cast<u8>(value >> 8);
  bytes[3] = static_cast<u8>(value);
}

void WriteBe64(u8* bytes, u64 value) {
  WriteBe32(bytes, static_cast<u32>(value >> 32));
  WriteBe32(bytes + 4, static_cast<u32>(value));
}

void WriteLe16(u8* bytes, u16 value) {
  bytes[0] = static_cast<u8>(value);
  bytes[1] = static_cast<u8>(value >> 8);
}

void WriteLe32(u8* bytes, u32 value) {
  bytes[0] = static_cast<u8>(value);
  bytes[1] = static_cast<u8>(value >> 8);
  bytes[2] = static_cast<u8>(value >> 16);
  bytes[3] = static_cast<u8>(value >> 24);
}

void WriteLe64(u8* bytes, u64 value) {
  WriteLe32(bytes, static_cast<u32>(value));
  WriteLe32(bytes + 4, static_cast<u32>(value >> 32));
}

bool IsSupportedValue(u32 value_type, u64 value_bits) {
  if (value_type == kStatsValueDouble) {
    return std::isfinite(std::bit_cast<double>(value_bits));
  }
  return value_type == kStatsValueInteger && value_bits <= std::numeric_limits<u32>::max();
}

bool IsRatedTitleView(u32 title_id, u32 view_id) {
  return title_id == kDeadSpaceIgnitionTitleId && view_id >= 13 && view_id <= 64;
}

bool IsRatedColumn(const LeaderboardValue& value) {
  return ((value.column_id == 1 && value.value_type == kStatsValueInteger) ||
          (value.column_id == 2 && value.value_type == kStatsValueDouble)) &&
         IsSupportedValue(value.value_type, value.value_bits);
}

std::array<u8, kLeaderboardGamertagStorageSize> EncodeInlineGamertag(std::u16string_view input) {
  std::array<u8, kLeaderboardGamertagStorageSize> output{};
  std::size_t written = 0;
  for (std::size_t index = 0; index < input.size(); ++index) {
    u32 code_point = input[index];
    if (code_point >= 0xD800 && code_point <= 0xDBFF && index + 1 < input.size()) {
      const u32 low = input[index + 1];
      if (low >= 0xDC00 && low <= 0xDFFF) {
        code_point = 0x10000 + ((code_point - 0xD800) << 10) + (low - 0xDC00);
        ++index;
      }
    }
    if (code_point >= 0xD800 && code_point <= 0xDFFF) {
      code_point = 0xFFFD;
    }
    u8 encoded[4]{};
    std::size_t length = 0;
    if (code_point <= 0x7F) {
      encoded[0] = static_cast<u8>(code_point);
      length = 1;
    } else if (code_point <= 0x7FF) {
      encoded[0] = static_cast<u8>(0xC0 | (code_point >> 6));
      encoded[1] = static_cast<u8>(0x80 | (code_point & 0x3F));
      length = 2;
    } else if (code_point <= 0xFFFF) {
      encoded[0] = static_cast<u8>(0xE0 | (code_point >> 12));
      encoded[1] = static_cast<u8>(0x80 | ((code_point >> 6) & 0x3F));
      encoded[2] = static_cast<u8>(0x80 | (code_point & 0x3F));
      length = 3;
    } else {
      encoded[0] = static_cast<u8>(0xF0 | (code_point >> 18));
      encoded[1] = static_cast<u8>(0x80 | ((code_point >> 12) & 0x3F));
      encoded[2] = static_cast<u8>(0x80 | ((code_point >> 6) & 0x3F));
      encoded[3] = static_cast<u8>(0x80 | (code_point & 0x3F));
      length = 4;
    }
    if (written + length >= output.size()) {
      break;
    }
    std::memcpy(output.data() + written, encoded, length);
    written += length;
  }
  return output;
}

bool BetterValue(u32 lhs_type, u64 lhs_bits, u64 lhs_time, u64 lhs_xuid, u32 rhs_type, u64 rhs_bits,
                 u64 rhs_time, u64 rhs_xuid) {
  if (lhs_type != rhs_type) {
    return lhs_type == kStatsValueDouble;
  }
  if (lhs_type == kStatsValueDouble) {
    const double lhs = std::bit_cast<double>(lhs_bits);
    const double rhs = std::bit_cast<double>(rhs_bits);
    if (lhs != rhs) {
      return lhs < rhs;
    }
  } else if (static_cast<u32>(lhs_bits) != static_cast<u32>(rhs_bits)) {
    return static_cast<u32>(lhs_bits) < static_cast<u32>(rhs_bits);
  }
  if (lhs_time != rhs_time) {
    return lhs_time < rhs_time;
  }
  return lhs_xuid < rhs_xuid;
}

}  // namespace

bool ParseLeaderboardWritePayload(std::span<const u8> bytes, LeaderboardWritePayload* out) {
  if (!out || bytes.size() != sizeof(LeaderboardWritePayload)) {
    return false;
  }
  out->session_object_ptr = ReadBe32(bytes.data());
  out->padding = ReadBe32(bytes.data() + 4);
  out->xuid = ReadBe64(bytes.data() + 8);
  out->num_views = ReadBe32(bytes.data() + 16);
  out->views_ptr = ReadBe32(bytes.data() + 20);
  return out->num_views <= kMaxWriteViews && (out->num_views == 0 || out->views_ptr != 0);
}

bool ParseLeaderboardColumnSpec(const u8* bytes, size_t size, LeaderboardColumnSpec* out) {
  if (!bytes || !out || size < kLeaderboardStatsSpecSize) {
    return false;
  }
  const u32 column_count = ReadBe32(bytes + 4);
  if (column_count > kLeaderboardStatsMaxColumns) {
    return false;
  }
  out->view_id = ReadBe32(bytes);
  out->column_ids.clear();
  out->column_ids.reserve(column_count);
  for (u32 i = 0; i < column_count; ++i) {
    out->column_ids.push_back(ReadBe16(bytes + 8 + i * sizeof(u16)));
  }
  return true;
}

LeaderboardStatsCore::LeaderboardStatsCore(u32 title_id, std::u16string local_gamertag)
    : title_id_(title_id), local_gamertag_(std::move(local_gamertag)) {
  if (local_gamertag_.size() > kMaxGamertagChars) {
    local_gamertag_.resize(kMaxGamertagChars);
  }
}

bool LeaderboardStatsCore::IsBetter(const Entry& candidate) const {
  const EntryKey key{candidate.view_id, candidate.column_id, candidate.xuid};
  const auto found = entries_.find(key);
  return found == entries_.end() ||
         BetterValue(candidate.value_type, candidate.value_bits, candidate.submitted_filetime,
                     candidate.xuid, found->second.value_type, found->second.value_bits,
                     found->second.submitted_filetime, found->second.xuid);
}

bool LeaderboardStatsCore::HasRatedRows(u32 view_id) const {
  const auto first = entries_.lower_bound({view_id, kRatingColumn, 0});
  return first != entries_.end() && first->first.view_id == view_id &&
         first->first.column_id == kRatingColumn;
}

bool LeaderboardStatsCore::WriteViews(u64 xuid, std::span<const LeaderboardViewInput> views,
                                      u64 submitted_filetime) {
  if (!xuid || views.empty()) {
    return false;
  }
  std::set<u32> rated_views;
  for (const LeaderboardViewInput& view : views) {
    if (!view.rating) {
      continue;
    }
    if (!IsRatedTitleView(title_id_, view.view_id) || !rated_views.insert(view.view_id).second ||
        view.values.size() > kLeaderboardStatsMaxColumns) {
      return false;
    }
    std::set<u32> columns;
    for (const LeaderboardValue& value : view.values) {
      if (!IsRatedColumn(value) || !columns.insert(value.column_id).second) {
        return false;
      }
    }
  }

  bool saw_valid_value = false;
  for (const LeaderboardViewInput& view : views) {
    const EntryKey rating_key{view.view_id, kRatingColumn, xuid};
    if (view.rating) {
      saw_valid_value = true;
      const auto previous = entries_.find(rating_key);
      if (previous != entries_.end() &&
          *view.rating <= std::bit_cast<i64>(previous->second.value_bits)) {
        continue;
      }
      auto entry = entries_.lower_bound({view.view_id, kRatingColumn, 0});
      while (entry != entries_.end() && entry->first.view_id == view.view_id) {
        if (entry->first.xuid == xuid) {
          entry = entries_.erase(entry);
        } else {
          ++entry;
        }
      }
      const auto insert = [&](const LeaderboardValue& value) {
        entries_.emplace(
            EntryKey{view.view_id, value.column_id, xuid},
            Entry{xuid, view.view_id, value.column_id, value.value_type, value.value_bits,
                  submitted_filetime, local_gamertag_});
      };
      insert({kRatingColumn, kStatsValueRating, std::bit_cast<u64>(*view.rating)});
      for (const LeaderboardValue& value : view.values) {
        insert(value);
      }
      continue;
    }
    if (!view.view_id || view.values.empty() || view.values.size() > kLeaderboardStatsMaxColumns) {
      continue;
    }
    for (const LeaderboardValue& value : view.values) {
      if (!value.column_id || !IsSupportedValue(value.value_type, value.value_bits)) {
        continue;
      }
      saw_valid_value = true;
      if (rated_views.contains(view.view_id) || entries_.contains(rating_key)) {
        continue;
      }
      Entry candidate;
      candidate.xuid = xuid;
      candidate.view_id = view.view_id;
      candidate.column_id = value.column_id;
      candidate.value_type = value.value_type;
      candidate.value_bits = value.value_bits;
      candidate.submitted_filetime = submitted_filetime;
      candidate.gamertag = local_gamertag_;
      if (!IsBetter(candidate)) {
        continue;
      }
      entries_.insert_or_assign({candidate.view_id, candidate.column_id, candidate.xuid},
                                std::move(candidate));
    }
  }
  return saw_valid_value;
}

std::vector<LeaderboardStatsCore::SnapshotView> LeaderboardStatsCore::BuildSnapshots(
    std::span<const LeaderboardColumnSpec> specs, std::span<const u64> requested_xuids,
    bool by_rank, u64 pivot, u32 max_rows, bool derive_missing_columns) const {
  const bool by_xuid = !by_rank && pivot != 0;
  std::set<u64> allowed_xuids;
  if (!by_xuid) {
    for (u64 xuid : requested_xuids) {
      if (xuid) {
        allowed_xuids.insert(xuid);
      }
    }
  }

  std::vector<SnapshotView> snapshots;
  snapshots.reserve(specs.size());
  for (const LeaderboardColumnSpec& spec : specs) {
    if (!spec.view_id) {
      continue;
    }
    const bool rated = HasRatedRows(spec.view_id);
    std::vector<u16> column_ids = spec.column_ids;
    const auto view_begin = entries_.lower_bound({spec.view_id, kRatingColumn, 0});
    if (!rated && column_ids.empty() && derive_missing_columns) {
      std::set<u16> derived;
      for (auto it = view_begin; it != entries_.end() && it->first.view_id == spec.view_id; ++it) {
        derived.insert(static_cast<u16>(it->first.column_id));
      }
      column_ids.assign(derived.begin(), derived.end());
    }
    if (!rated && column_ids.empty()) {
      continue;
    }
    SnapshotView snapshot;
    snapshot.view_id = spec.view_id;
    snapshot.column_ids.assign(column_ids.begin(), column_ids.end());
    u32 primary_column = column_ids.empty() ? 0 : column_ids.front();
    if (spec.view_id == 64 &&
        std::find(column_ids.begin(), column_ids.end(), 2) != column_ids.end()) {
      primary_column = 2;
    }

    std::map<u64, SnapshotRow> grouped;
    for (auto it = view_begin; it != entries_.end() && it->first.view_id == spec.view_id; ++it) {
      const Entry& entry = it->second;
      const bool rating_entry = entry.column_id == kRatingColumn;
      if (rated && !rating_entry && !grouped.contains(entry.xuid)) {
        continue;
      }
      if (!rated && !by_xuid && !allowed_xuids.empty() && !allowed_xuids.contains(entry.xuid)) {
        continue;
      }
      if (!rating_entry &&
          std::find(column_ids.begin(), column_ids.end(), static_cast<u16>(entry.column_id)) ==
              column_ids.end()) {
        continue;
      }
      SnapshotRow& row = grouped[entry.xuid];
      row.xuid = entry.xuid;
      row.view_id = entry.view_id;
      row.submitted_filetime = entry.submitted_filetime;
      row.gamertag = entry.gamertag;
      if (rating_entry) {
        row.rating = std::bit_cast<i64>(entry.value_bits);
      } else {
        row.values.push_back({.column_id = entry.column_id,
                              .value_type = entry.value_type,
                              .value_bits = entry.value_bits});
      }
    }

    if (!rated && grouped.empty() && !allowed_xuids.empty() && !by_xuid) {
      SnapshotRow synthetic;
      synthetic.xuid = *allowed_xuids.begin();
      synthetic.view_id = spec.view_id;
      synthetic.submitted_filetime = 0;
      synthetic.gamertag = local_gamertag_;
      synthetic.values.push_back(
          {.column_id = primary_column,
           .value_type = kStatsValueDouble,
           .value_bits = std::bit_cast<u64>(kSyntheticTraceRouteMilliseconds)});
      grouped.emplace(synthetic.xuid, std::move(synthetic));
    }

    std::vector<SnapshotRow> rows;
    rows.reserve(grouped.size());
    for (auto& [xuid, row] : grouped) {
      if (!rated && std::none_of(row.values.begin(), row.values.end(),
                                 [primary_column](const LeaderboardValue& value) {
                                   return value.column_id == primary_column;
                                 })) {
        continue;
      }
      std::sort(row.values.begin(), row.values.end(),
                [](const LeaderboardValue& lhs, const LeaderboardValue& rhs) {
                  return lhs.column_id < rhs.column_id;
                });
      rows.push_back(std::move(row));
    }

    if (rated) {
      std::sort(rows.begin(), rows.end(), [](const SnapshotRow& lhs, const SnapshotRow& rhs) {
        if (lhs.rating != rhs.rating) {
          return lhs.rating > rhs.rating;
        }
        if (lhs.submitted_filetime != rhs.submitted_filetime) {
          return lhs.submitted_filetime < rhs.submitted_filetime;
        }
        return lhs.xuid < rhs.xuid;
      });
    } else {
      std::sort(rows.begin(), rows.end(),
                [primary_column](const SnapshotRow& lhs, const SnapshotRow& rhs) {
                  const auto value_for =
                      [primary_column](const SnapshotRow& row) -> const LeaderboardValue& {
                    return *std::find_if(row.values.begin(), row.values.end(),
                                         [primary_column](const LeaderboardValue& value) {
                                           return value.column_id == primary_column;
                                         });
                  };
                  const LeaderboardValue& lhs_value = value_for(lhs);
                  const LeaderboardValue& rhs_value = value_for(rhs);
                  return BetterValue(lhs_value.value_type, lhs_value.value_bits,
                                     lhs.submitted_filetime, lhs.xuid, rhs_value.value_type,
                                     rhs_value.value_bits, rhs.submitted_filetime, rhs.xuid);
                });
    }

    for (size_t i = 0; i < rows.size(); ++i) {
      rows[i].rank = static_cast<u32>(i + 1);
    }
    snapshot.total_rows = static_cast<u32>(rows.size());
    if (by_xuid) {
      rows.erase(
          std::remove_if(rows.begin(), rows.end(),
                         [pivot](const SnapshotRow& row) { return row.xuid != pivot; }),
          rows.end());
    }
    if (rated && !by_xuid && !allowed_xuids.empty()) {
      std::erase_if(rows, [&](const SnapshotRow& row) { return !allowed_xuids.contains(row.xuid); });
    }
    if (by_rank) {
      const u64 first_rank = pivot ? pivot : 1;
      rows.erase(rows.begin(),
                 std::lower_bound(rows.begin(), rows.end(), first_rank,
                                  [](const SnapshotRow& row, u64 rank) { return row.rank < rank; }));
    }
    const u32 row_limit = std::min(max_rows, kMaxResultRows);
    if (rows.size() > row_limit) {
      rows.resize(row_limit);
    }
    snapshot.rows = std::move(rows);
    snapshots.push_back(std::move(snapshot));
  }
  return snapshots;
}

u32 LeaderboardStatsCore::SnapshotSize(std::span<const SnapshotView> snapshots) {
  u64 size = kLeaderboardResultsHeaderSize;
  for (const SnapshotView& view : snapshots) {
    size += kLeaderboardResultsViewSize;
    size += static_cast<u64>(view.rows.size()) *
            (kLeaderboardResultsRowSize +
             static_cast<u64>(view.column_ids.size()) * kLeaderboardResultsColumnSize);
  }
  return size > std::numeric_limits<u32>::max() ? 0 : static_cast<u32>(size);
}

bool LeaderboardStatsCore::EncodeResults(u32 guest_buffer_address, u8* buffer, u32 buffer_size,
                                         std::span<const LeaderboardColumnSpec> specs,
                                         std::span<const u64> requested_xuids, bool by_rank,
                                         u64 pivot, u32 max_rows, u32* required_size,
                                         bool apply_title_capacity,
                                         bool derive_missing_columns) const {
  u32 safe_rows = std::min(max_rows, kMaxResultRows);
  if (apply_title_capacity && buffer && buffer_size != 0 && !specs.empty()) {
    const u64 fixed_size = kLeaderboardResultsHeaderSize +
                           static_cast<u64>(specs.size()) * kLeaderboardResultsViewSize;
    u64 largest_capacity_row = 0;
    for (const LeaderboardColumnSpec& spec : specs) {
      const bool rated = HasRatedRows(spec.view_id);
      largest_capacity_row =
          std::max(largest_capacity_row,
                   static_cast<u64>(rated ? kLeaderboardResultsRowSize : kTitleCapacityRowSize) +
                       static_cast<u64>(spec.column_ids.size()) *
                           (rated ? kLeaderboardResultsColumnSize : kTitleCapacityColumnSize));
    }
    if (fixed_size >= buffer_size || largest_capacity_row == 0) {
      safe_rows = 0;
    } else {
      const u64 available = buffer_size - fixed_size;
      safe_rows = std::min(safe_rows, static_cast<u32>(available / largest_capacity_row));
    }
  }
  const std::vector<SnapshotView> snapshots =
      BuildSnapshots(specs, requested_xuids, by_rank, pivot, safe_rows,
                     derive_missing_columns);
  return EncodeSnapshots(guest_buffer_address, buffer, buffer_size, snapshots, required_size);
}

bool LeaderboardStatsCore::EncodeSnapshots(u32 guest_buffer_address, u8* buffer, u32 buffer_size,
                                           std::span<const SnapshotView> snapshots,
                                           u32* required_size) {
  const u32 required = SnapshotSize(snapshots);
  if (required_size) {
    *required_size = required;
  }
  if (!required || !buffer || buffer_size < required ||
      required > std::numeric_limits<u32>::max() - guest_buffer_address) {
    return false;
  }

  std::memset(buffer, 0, required);
  WriteBe32(buffer, static_cast<u32>(snapshots.size()));
  WriteBe32(buffer + 4, guest_buffer_address + kLeaderboardResultsHeaderSize);
  u32 view_offset = kLeaderboardResultsHeaderSize;
  u32 tail_offset = kLeaderboardResultsHeaderSize +
                    static_cast<u32>(snapshots.size()) * kLeaderboardResultsViewSize;

  for (const SnapshotView& view : snapshots) {
    u8* view_bytes = buffer + view_offset;
    WriteBe32(view_bytes, view.view_id);
    WriteBe32(view_bytes + 4, view.total_rows);
    WriteBe32(view_bytes + 8, static_cast<u32>(view.rows.size()));
    WriteBe32(view_bytes + 12, guest_buffer_address + tail_offset);

    const u32 row_bytes_size = static_cast<u32>(view.rows.size()) * kLeaderboardResultsRowSize;
    const u32 columns_offset = tail_offset + row_bytes_size;
    for (std::size_t row_index = 0; row_index < view.rows.size(); ++row_index) {
      const SnapshotRow& row = view.rows[row_index];
      u8* row_bytes =
          buffer + tail_offset + static_cast<u32>(row_index) * kLeaderboardResultsRowSize;
      const u32 row_columns_offset = columns_offset + static_cast<u32>(row_index) *
                                                          static_cast<u32>(view.column_ids.size()) *
                                                          kLeaderboardResultsColumnSize;
      WriteBe64(row_bytes, row.xuid);
      WriteBe32(row_bytes + 8, row.rank);
      WriteBe32(row_bytes + 12, 0);
      WriteBe64(row_bytes + 16, std::bit_cast<u64>(row.rating.value_or(0)));
      const auto gamertag = EncodeInlineGamertag(row.gamertag);
      std::memcpy(row_bytes + 24, gamertag.data(), gamertag.size());
      WriteBe32(row_bytes + 40, static_cast<u32>(view.column_ids.size()));
      WriteBe32(row_bytes + 44, guest_buffer_address + row_columns_offset);
    }

    for (std::size_t row_index = 0; row_index < view.rows.size(); ++row_index) {
      const SnapshotRow& row = view.rows[row_index];
      for (size_t column_index = 0; column_index < view.column_ids.size(); ++column_index) {
        const u32 column_offset = columns_offset +
                                  static_cast<u32>(row_index) *
                                      static_cast<u32>(view.column_ids.size()) *
                                      kLeaderboardResultsColumnSize +
                                  static_cast<u32>(column_index) * kLeaderboardResultsColumnSize;
        u8* column_bytes = buffer + column_offset;
        const u16 column_id = view.column_ids[column_index];
        WriteBe16(column_bytes, column_id);
        const auto value = std::find_if(
            row.values.begin(), row.values.end(),
            [column_id](const LeaderboardValue& item) { return item.column_id == column_id; });
        if (value != row.values.end()) {
          column_bytes[8] = static_cast<u8>(value->value_type);
          if (row.rating && value->value_type == kStatsValueInteger) {
            WriteBe32(column_bytes + 16, static_cast<u32>(value->value_bits));
          } else {
            WriteBe64(column_bytes + 16, value->value_bits);
          }
        } else if (row.rating) {
          column_bytes[8] = kStatsValueUnavailable;
        }
      }
    }
    tail_offset += row_bytes_size + static_cast<u32>(view.rows.size() * view.column_ids.size()) *
                                        kLeaderboardResultsColumnSize;
    view_offset += kLeaderboardResultsViewSize;
  }
  return true;
}

std::vector<u8> LeaderboardStatsCore::Serialize(u64 xuid) const {
  std::vector<u8> bytes(kStoreHeaderSize, 0);
  WriteLe32(bytes.data() + 12, kStoreHeaderSize);
  WriteLe32(bytes.data() + 16, title_id_);
  u32 count = 0;
  bool rated = false;

  for (const auto& [key, entry] : entries_) {
    if (key.xuid != xuid) {
      continue;
    }
    rated = rated || key.column_id == kRatingColumn;
    const u32 gamertag_chars = static_cast<u32>(entry.gamertag.size());
    const u32 record_size = kStoreRecordSize + static_cast<u32>(gamertag_chars * sizeof(u16));
    const size_t offset = bytes.size();
    bytes.resize(offset + record_size, 0);
    u8* record = bytes.data() + offset;
    WriteLe32(record, record_size);
    WriteLe32(record + 4, entry.view_id);
    WriteLe32(record + 8, entry.column_id);
    WriteLe32(record + 12, entry.value_type);
    WriteLe64(record + 16, entry.xuid);
    WriteLe64(record + 24, entry.value_bits);
    WriteLe64(record + 32, entry.submitted_filetime);
    WriteLe32(record + 44, gamertag_chars);
    for (u32 c = 0; c < gamertag_chars; ++c) {
      WriteLe16(record + kStoreRecordSize + c * sizeof(u16), static_cast<u16>(entry.gamertag[c]));
    }
    ++count;
  }
  const auto& magic = rated ? kRatedStoreMagic : kLegacyStoreMagic;
  std::memcpy(bytes.data(), magic.data(), magic.size());
  WriteLe32(bytes.data() + 8, rated ? kRatedStoreVersion : kLegacyStoreVersion);
  WriteLe32(bytes.data() + 20, count);
  return bytes;
}

bool LeaderboardStatsCore::Deserialize(u64 xuid, std::span<const u8> bytes) {
  if (bytes.size() < kStoreHeaderSize) {
    return false;
  }
  const u32 version = ReadLe32(bytes.data() + 8);
  const u32 header_size = ReadLe32(bytes.data() + 12);
  const u32 title_id = ReadLe32(bytes.data() + 16);
  const u32 record_count = ReadLe32(bytes.data() + 20);
  const bool rated = version == kRatedStoreVersion;
  const auto& expected_magic = rated ? kRatedStoreMagic : kLegacyStoreMagic;
  if ((!rated && version != kLegacyStoreVersion) ||
      std::memcmp(bytes.data(), expected_magic.data(), expected_magic.size()) != 0 ||
      header_size != kStoreHeaderSize || title_id != title_id_) {
    return false;
  }
  if (rated && (title_id != kDeadSpaceIgnitionTitleId || !xuid ||
                ReadLe64(bytes.data() + 24) != 0 ||
                record_count > (bytes.size() - header_size) / kStoreRecordSize)) {
    return false;
  }

  std::map<EntryKey, Entry> loaded_entries;
  size_t offset = header_size;
  bool saw_rating = false;
  for (u32 i = 0; i < record_count; ++i) {
    if (kStoreRecordSize > bytes.size() - offset) {
      return false;
    }
    const u8* record = bytes.data() + offset;
    const u32 record_size = ReadLe32(record);
    if (record_size < kStoreRecordSize || record_size > bytes.size() - offset) {
      return false;
    }
    Entry entry;
    entry.view_id = ReadLe32(record + 4);
    entry.column_id = ReadLe32(record + 8);
    entry.value_type = ReadLe32(record + 12);
    entry.xuid = ReadLe64(record + 16);
    entry.value_bits = ReadLe64(record + 24);
    entry.submitted_filetime = ReadLe64(record + 32);
    const u32 gamertag_chars = ReadLe32(record + 44);
    const bool rating_entry = rated && entry.column_id == kRatingColumn &&
                              entry.value_type == kStatsValueRating &&
                              IsRatedTitleView(title_id, entry.view_id);
    const size_t expected_size = kStoreRecordSize + static_cast<size_t>(gamertag_chars) * sizeof(u16);
    if (entry.xuid != xuid || !entry.view_id || gamertag_chars > kMaxGamertagChars ||
        expected_size > record_size ||
        (!rating_entry &&
         (!entry.column_id || !IsSupportedValue(entry.value_type, entry.value_bits)))) {
      return false;
    }
    entry.gamertag.resize(gamertag_chars);
    for (u32 c = 0; c < gamertag_chars; ++c) {
      entry.gamertag[c] =
          static_cast<char16_t>(ReadLe16(record + kStoreRecordSize + c * sizeof(u16)));
    }
    const EntryKey key{entry.view_id, entry.column_id, entry.xuid};
    if (rated) {
      if (record_size != expected_size || ReadLe32(record + 40) != 0 ||
          ReadLe64(record + 48) != 0 || ReadLe64(record + 56) != 0 ||
          (!loaded_entries.empty() && key <= loaded_entries.rbegin()->first)) {
        return false;
      }
      if (rating_entry) {
        saw_rating = true;
      } else if (const auto rating = loaded_entries.find({entry.view_id, kRatingColumn, xuid});
                 rating != loaded_entries.end()) {
        const Entry& row = rating->second;
        if (entry.submitted_filetime != row.submitted_filetime || entry.gamertag != row.gamertag ||
            !IsRatedColumn({entry.column_id, entry.value_type, entry.value_bits})) {
          return false;
        }
      }
    }
    loaded_entries.insert_or_assign(key, std::move(entry));
    offset += record_size;
  }
  if (rated) {
    if (!saw_rating || offset != bytes.size()) {
      return false;
    }
    std::erase_if(entries_, [xuid](const auto& item) { return item.first.xuid == xuid; });
  }
  for (auto& [key, entry] : loaded_entries) {
    if (rated || !entries_.contains({key.view_id, kRatingColumn, xuid})) {
      entries_.insert_or_assign(key, std::move(entry));
    }
  }
  return true;
}

}  // namespace rex::xam
