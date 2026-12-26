#pragma once

#if defined(HLEIG_REMOTE_LEADERBOARD)

#include <optional>
#include <span>

#include <rex/types.h>

namespace rex::xam::somjs_stats {

bool NativeLeaderboardWritesEnabled() noexcept;
bool ReadNativeLeaderboardBytes(u32 address, std::span<u8> bytes) noexcept;
u32 ApplyProfileOnlineSigninGate(u32 user_index, u32 native_state,
                                 const char* source,
                                 u64 subject_xuid) noexcept;
u32 ApplyProfileOnlinePrivilegeGate(u32 user_index, u32 privilege_mask,
                                    u32 native_value,
                                    u64 subject_xuid) noexcept;
bool LeaderboardProviderEnabled() noexcept;
bool IsSyntheticLocalXuid(u64 xuid) noexcept;

}  // namespace rex::xam::somjs_stats

#endif
