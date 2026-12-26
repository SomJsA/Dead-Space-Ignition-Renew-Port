/**
 * @file        xam/deferred_resource.h
 * @brief       Thread-safe first-use construction for optional XAM resources
 */

#pragma once

#include <memory>
#include <mutex>
#include <utility>

namespace rex::xam {

/**
 * Holds a resource that is constructed only when first requested.
 *
 * A failed factory returning null is retried on the next request. The factory
 * runs under the resource lock, so concurrent first requests create at most one
 * value.
 */
template <typename T>
class DeferredResource final {
 public:
  DeferredResource() = default;
  ~DeferredResource() = default;

  DeferredResource(const DeferredResource&) = delete;
  DeferredResource& operator=(const DeferredResource&) = delete;

  template <typename Factory>
  [[nodiscard]] T* Get(Factory&& factory) {
    std::lock_guard lock(mutex_);
    if (!value_) {
      value_ = std::forward<Factory>(factory)();
    }
    return value_.get();
  }

  [[nodiscard]] bool HasValueForTest() const {
    std::lock_guard lock(mutex_);
    return value_ != nullptr;
  }

 private:
  mutable std::mutex mutex_;
  std::unique_ptr<T> value_;
};

}  // namespace rex::xam
