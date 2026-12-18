#pragma once

#include <cstdint>

namespace ds_ignition {

struct HostedMovieEosQuery {
  std::uint64_t generation = 0;
  std::uint32_t result = 0;
};

[[gnu::visibility("hidden")]] HostedMovieEosQuery BeforeHostedMovieEosQuery(
    std::uint8_t* base, std::uint32_t vm, std::uint32_t selector,
    std::uint32_t result, std::uint32_t caller);
[[gnu::visibility("hidden")]] void AfterHostedMovieEosQuery(std::uint8_t* base,
                                                           HostedMovieEosQuery query);

}  // namespace ds_ignition
