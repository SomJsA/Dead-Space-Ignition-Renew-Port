#pragma once

#include <algorithm>
#include <array>
#include <cstddef>
#include <cstdint>
#include <optional>

namespace rex::xam::somjs_stats {

struct IgnitionStatsPreflight {
  std::uint32_t task;
  std::uint32_t wire_address;
  std::uint32_t wire_size;
  std::uint32_t wire_title;
  std::uint32_t count;
  std::uint32_t view;
  std::uint64_t xuid;
};

inline constexpr std::uint32_t kIgnitionStatsPreflightCaller = 0x82331318;
inline constexpr std::uint32_t kIgnitionStatsPreflightApp = 0xFC;
inline constexpr std::uint32_t kIgnitionStatsPreflightMessage = 0x0005000D;

template <typename Read>
std::optional<IgnitionStatsPreflight> ReadIgnitionStatsPreflight(
    std::uint32_t caller, std::uint32_t app, std::uint32_t message, std::uint32_t stack,
    std::uint32_t overlap, std::uint32_t envelope_address, std::uint32_t envelope_size,
    std::uint64_t local_xuid, std::uint32_t pending_status, const char*& stage, Read&& read) {
  constexpr std::uint64_t kAddressSpaceSize = std::uint64_t{1} << 32;
  constexpr std::uint32_t kStackAllocationOffset = 132;
  constexpr std::uint32_t kEnvelopeStackOffset = 160;
  constexpr std::uint32_t kOverlapOffset = 44;
  constexpr std::uint32_t kWireOffset = 7788;
  constexpr std::uint32_t kScratchSize = 4096;
  constexpr std::uint32_t kWorkspaceRequestSize = kWireOffset + kScratchSize;
  const auto be32 = [](const std::uint8_t* p) {
    return (std::uint32_t{p[0]} << 24) | (std::uint32_t{p[1]} << 16) |
           (std::uint32_t{p[2]} << 8) | std::uint32_t{p[3]};
  };
  const auto le32 = [](const std::uint8_t* p) {
    return std::uint32_t{p[0]} | (std::uint32_t{p[1]} << 8) |
           (std::uint32_t{p[2]} << 16) | (std::uint32_t{p[3]} << 24);
  };

  stage = "entry";
  if (caller != kIgnitionStatsPreflightCaller || app != kIgnitionStatsPreflightApp ||
      message != kIgnitionStatsPreflightMessage || !local_xuid) {
    return std::nullopt;
  }

  stage = "envelope";
  std::array<std::uint8_t, 40> envelope{};
  if (!stack || (stack & 15) || overlap < kOverlapOffset || (overlap & 3) ||
      envelope_size != envelope.size() ||
      std::uint64_t{stack} + kEnvelopeStackOffset != envelope_address ||
      std::uint64_t{envelope_address} + envelope.size() > kAddressSpaceSize ||
      !read(envelope_address, envelope) ||
      !std::all_of(envelope.begin() + 4, envelope.end(), [](auto byte) { return byte == 0; })) {
    return std::nullopt;
  }

  stage = "workspace_provenance";
  const auto task_address = be32(envelope.data());
  std::array<std::uint8_t, 12> stack_allocation{};
  std::array<std::uint8_t, 76> task{};
  if (!task_address || (task_address & 15) ||
      !read(stack + kStackAllocationOffset, stack_allocation) ||
      be32(stack_allocation.data() + 4) != task_address ||
      be32(stack_allocation.data() + 8) != task_address ||
      std::uint64_t{task_address} + task.size() > kAddressSpaceSize || !read(task_address, task)) {
    return std::nullopt;
  }

  stage = "task_layout";
  const auto wire_address = be32(task.data() + 24);
  const auto wire_size = be32(task.data() + 28);
  const auto wire_capacity = be32(task.data() + 32);
  const auto allocation_size = be32(stack_allocation.data());
  std::array<std::uint8_t, 20> wire{};
  if (be32(task.data()) != 0x704 || be32(task.data() + 8) != 0xD ||
      be32(task.data() + 72) != overlap || wire_size != wire.size() ||
      wire_capacity < wire_size || std::uint64_t{task_address} + kWireOffset != wire_address ||
      std::uint64_t{kWorkspaceRequestSize} + wire_capacity != allocation_size ||
      std::uint64_t{task_address} + allocation_size > kAddressSpaceSize) {
    return std::nullopt;
  }
  stage = "wire_read";
  if (!read(wire_address, wire)) {
    return std::nullopt;
  }

  // The workspace allocation is independent of the title-owned score object and overlap.
  stage = "score_owner";
  const auto owner_address = overlap - kOverlapOffset;
  std::array<std::uint8_t, 72> owner{};
  const auto ranges_overlap = [task_address, allocation_size](std::uint32_t address,
                                                             std::size_t size) {
    return task_address < std::uint64_t{address} + size &&
           address < std::uint64_t{task_address} + allocation_size;
  };
  if (std::uint64_t{owner_address} + owner.size() > kAddressSpaceSize ||
      ranges_overlap(owner_address, owner.size()) ||
      ranges_overlap(stack + kStackAllocationOffset, kEnvelopeStackOffset - kStackAllocationOffset +
                                                        envelope.size()) ||
      !read(owner_address, owner) || be32(owner.data() + kOverlapOffset) != pending_status ||
      ranges_overlap(be32(owner.data() + kOverlapOffset + 20), 1)) {
    return std::nullopt;
  }

  stage = "wire_identity";
  const auto wire_title = le32(wire.data());
  const auto count = le32(wire.data() + 4);
  const auto view = le32(wire.data() + 8);
  const auto xuid = std::uint64_t{le32(wire.data() + 12)} |
                    (std::uint64_t{le32(wire.data() + 16)} << 32);
  const auto owner_xuid = (std::uint64_t{be32(owner.data() + 4)} << 32) | be32(owner.data() + 8);
  if (count != 1 || owner[24] != 1 || view < 13 || view > 16 ||
      be32(owner.data()) != view || xuid != local_xuid || owner_xuid != xuid) {
    return std::nullopt;
  }

  stage = "authorized";
  return IgnitionStatsPreflight{task_address, wire_address, wire_size, wire_title, count, view, xuid};
}

}  // namespace rex::xam::somjs_stats
