#include "xam/somjs_provider.h"

#if defined(HLEIG_REMOTE_LEADERBOARD)

#include "xam/xam_state.h"
#include "remote_leaderboard.h"

#include <algorithm>
#include <cstdint>
#include <cstring>
#include <string>
#include <rex/kernel/types/status.h>
#include <rex/memory/virtual_memory.h>
namespace rex::xam::somjs_stats {
namespace {

constexpr std::uint64_t kGuestAddressSpaceSize = UINT64_C(1) << 32;
constexpr std::uint32_t kIgnitionTitleId = 0x58410A7B;
constexpr std::uint64_t kSyntheticLocalXuid =
    UINT64_C(0xB13EBABEBABEBABE);
constexpr std::uint32_t kLeaderboardPrivilegeCommunication = 251;
constexpr std::uint32_t kLeaderboardPrivilegeUserCreatedContent = 252;
template <bool CheckProtection>
bool ReadGuestRange(const void* context, std::uint32_t address,
                    std::uint8_t* output, std::size_t size) noexcept {
  if (context == nullptr || output == nullptr || address == 0 || size == 0) {
    return false;
  }
  if (static_cast<std::uint64_t>(size) >
      kGuestAddressSpaceSize - static_cast<std::uint64_t>(address)) {
    return false;
  }

  const auto& title = *static_cast<const XAMTitle*>(context);
  std::size_t consumed = 0;
  while (consumed < size) {
    const std::uint32_t current =
        address + static_cast<std::uint32_t>(consumed);
    const std::size_t page_remaining =
        rex::kernel::kPageSize4KiB - (current & (rex::kernel::kPageSize4KiB - 1));
    const std::size_t chunk = std::min(size - consumed, page_remaining);
    const std::uint32_t last =
        current + static_cast<std::uint32_t>(chunk - 1);
    if (!title.heap.IsAddressMapped(current) ||
        !title.heap.IsAddressMapped(last)) {
      return false;
    }
    const std::uint8_t* source =
        title.membase.TranslateVirtual<const std::uint8_t*>(current);
    if constexpr (CheckProtection) {
      // The title's binding owns both the guest heap and the host translation.
      // Probe the backing OS mapping as well because heap membership alone
      // does not mean that the particular guest page is readable.
      const std::uintptr_t page_mask = rex::memory::GetPageSize() - 1;
      const auto host = reinterpret_cast<std::uintptr_t>(source);
      const auto offset = static_cast<std::size_t>(host & page_mask);
      auto* page = reinterpret_cast<void*>(host & ~page_mask);
      std::size_t accessible = 0;
      rex::memory::PageAccess access{};
      if (source == nullptr ||
          title.membase.TranslateVirtual<const std::uint8_t*>(last) !=
              source + chunk - 1 ||
          !rex::memory::QueryProtect(page, accessible, access) ||
          (access != rex::memory::PageAccess::kReadOnly &&
           access != rex::memory::PageAccess::kReadWrite) ||
          offset > accessible || chunk > accessible - offset) {
        return false;
      }
    }
    std::memcpy(output + consumed, source, chunk);
    consumed += chunk;
  }
  return true;
}

bool Connected() noexcept {
  auto* state = FindCurrentXAM();
  return state && state->GetTitleID() == kIgnitionTitleId && RemoteLeaderboardAuthenticated();
}
}  // namespace

bool NativeLeaderboardWritesEnabled() noexcept { return Connected(); }
bool LeaderboardProviderEnabled() noexcept { return Connected(); }
bool IsSyntheticLocalXuid(u64 xuid) noexcept { return xuid == kSyntheticLocalXuid; }

bool ReadNativeLeaderboardBytes(u32 address, std::span<u8> bytes) noexcept {
  const auto* state = FindCurrentXAM();
  if (!state) return false;
  return ReadGuestRange<true>(&state->GetTitle(),
                              address, bytes.data(), bytes.size());
}

u32 ApplyProfileOnlineSigninGate(u32 user_index, u32 native_state,
                                 const char* source,
                                 u64 subject_xuid) noexcept {
  if (user_index != 0 || native_state != 1 ||
      source == nullptr || source[0] == '\0' ||
      subject_xuid != kSyntheticLocalXuid || !Connected()) {
    return native_state;
  }
  return 2;
}

u32 ApplyProfileOnlinePrivilegeGate(u32 user_index, u32 privilege_mask,
                                    u32 native_value,
                                    u64 subject_xuid) noexcept {
  if (user_index != 0 || native_value != 0 ||
      (privilege_mask != kLeaderboardPrivilegeCommunication &&
       privilege_mask != kLeaderboardPrivilegeUserCreatedContent) ||
      subject_xuid != kSyntheticLocalXuid || !Connected()) {
    return native_value;
  }
  return 1;
}

}  // namespace rex::xam::somjs_stats
#endif
