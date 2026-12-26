#pragma once
#include <cstdint>
#include <cstdlib>
#include <filesystem>
#include <fstream>
#include <mutex>
#include <string>
#include <string_view>
#include <system_error>
#include <atomic>

namespace xbox_history {
inline std::string Event(std::string_view name) {
  auto slash = name.find_last_of("/\\");
  if (slash != name.npos) name.remove_prefix(slash + 1);
  auto dot = name.find_last_of('.');
  if (dot != name.npos) name = name.substr(0, dot);
  std::string key(name);
  for (auto& ch : key) if (ch >= 'A' && ch <= 'Z') ch += 'a' - 'A';
  if (key.size() > 64 || key.find_first_not_of("abcdefghijklmnopqrstuvwxyz0123456789_-") != key.npos)
    return {};
  return key;
}

inline bool Enabled() {
  return std::getenv("HLEIG_XBOX_HISTORY") && !std::getenv("HLEIG_ROOM_MODE") &&
      !std::getenv("HLEIG_CHECKPOINT_EVENT") && !std::getenv("HLEIG_CAMPAIGN_PLAY_ENDING") &&
      !std::getenv("HLEIG_INPUT_TRACE") && !std::getenv("HLEIG_WINDOWS_CPU_CAMPAIGN") &&
      !std::getenv("HLEIG_ANDROID_CPU_CAMPAIGN");
}

inline bool Publish(const std::string& key) noexcept {
  if (!Enabled() || key.empty() || key != Event(key)) return false;
  try {
    namespace fs = std::filesystem;
    auto path = fs::u8path(std::getenv("HLEIG_XBOX_HISTORY"));
    if (!path.is_absolute()) return false;
    std::error_code ec;
    fs::create_directories(path, ec);
    if (ec || fs::is_symlink(path, ec) || ec) return false;
    auto file = path / (key + ".seen");
    if (fs::exists(file, ec) || ec) return false;
    auto temp = path / (key + ".recording");
    if (fs::is_symlink(temp, ec)) return false;
    std::ofstream stream(temp, std::ios::binary | std::ios::trunc);
    stream.write(key.data(), static_cast<std::streamsize>(key.size()));
    stream.close();
    if (!stream) return false;
    fs::rename(temp, file, ec);
    return !ec;
  } catch (...) {
    return false;
  }
}

struct Observer {
  std::mutex mutex;
  std::string movie, pending_choice, board;
  std::uint32_t handle{}, previous{}, total{}, checkpoints{};
  unsigned choice_polls{};
  bool cinematic{};
  void Start(std::string_view filename, bool accepted) {
    std::lock_guard lock(mutex);
    movie = accepted ? Event(filename) : "";
    if (!movie.starts_with("comic")) movie.clear();
    pending_choice.clear();
    choice_polls = 0;
    cinematic = !movie.empty();
    handle = previous = total = checkpoints = 0;
  }
  void Frame(std::uint32_t object, std::uint32_t count, std::uint32_t frame) {
    std::lock_guard lock(mutex);
    if (!cinematic || !object || count < 30 || count > 1000000 || !frame || frame > count) return;
    if (!handle) {
      if (frame > count / 10) { cinematic = false; return; }
      handle = object;
      total = count;
    }
    if (handle != object || count != total || frame < previous ||
        (previous && frame - previous > count / 10)) { cinematic = false; return; }
    if (frame == previous) return;
    previous = frame;
    ++checkpoints;
    if (checkpoints < 20 || frame * 100 < count * 98) return;
    cinematic = false;
    Publish(movie);
    if (movie == "comic1_5") pending_choice = "choice-15";
    if (movie == "comic2a_5") pending_choice = "choice-2a5";
    if (movie == "comic2b_4") pending_choice = "choice-2b4";
  }
  void Choice(bool visible) {
    std::lock_guard lock(mutex);
    if (pending_choice.empty()) return;
    if (!visible) { choice_polls = 0; return; }
    if (++choice_polls >= 2) {
      Publish(pending_choice);
      pending_choice.clear();
    }
  }
  void Board(std::string_view course) {
    std::lock_guard lock(mutex);
    auto key = Event(course);
    if (key.starts_with("hack_") && key != board) {
      Publish(key);
      board = key;
      pending_choice.clear();
    }
  }
};

inline Observer& Live() { static Observer observer; return observer; }
template <typename ReadWord, typename ReadString>
bool AtChoice(ReadWord word, ReadString text) {
  for (unsigned slot = 0; slot < 12; ++slot) {
    auto addr = 0x830807C8u + slot * 0x4Cu;
    if (word(addr) != 0x82000B88u) continue;
    auto pc = word(addr + 4), image = word(addr + 8), name = word(addr + 28);
    if (!image || name <= image || name - image > 0x100000u || pc < image || pc >= name ||
        pc - image != 0x979u) continue;
    auto path = text(name);
    if (path && Event(*path) == "intogame") return true;
  }
  return false;
}
}
