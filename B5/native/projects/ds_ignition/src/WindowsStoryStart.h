#pragma once
// Single-player shortcut for an isolated story-tree checkpoint. Runs at the game's
// controller poll. Only the startup menus used by CampaignResume may receive input.
namespace ds_ignition::room::story_b4 {
using Time = std::chrono::steady_clock;
using Packet = TraceFrontend::Packet;
using Memory = rex::kernel::GuestMemory;
using namespace std::chrono_literals;

inline std::string Lower(std::string_view raw) {
  std::string s(raw);
  for (auto& c : s) if (c >= 'A' && c <= 'Z') c += 'a' - 'A';
  return s;
}

struct MenuState {
  unsigned title = 0, main = 0, popup = 0, save = 0, dialog = 0, selection = 0, ignition = 0;
  bool entered = false, sign_in = false, movie = false;
};
inline MenuState ReadMenu(const Memory& memory) {
  // The original script machines use a pool, so track matches by script name.
  MenuState state;
  for (unsigned i=0; i<12; ++i) {
    const auto addr = 0x830807C8u + i * 0x4Cu;
    if (ReadWord(memory,addr) != 0x82000B88u) continue;
    const auto image = ReadWord(memory,addr+8);
    const auto name = ReadWord(memory,addr+28);
    const auto pc = ReadWord(memory,addr+4);
    if (!image || name<=image || name-image>0x100000u || pc<image || pc>=name) continue;
    const auto path = memory.ReadString(name,128);
    if (!path) continue;
    const auto pos = path->find_last_of("/\\");
    const auto script = Lower(std::string_view(*path).substr(pos==std::string::npos ? 0 : pos+1));
    const auto off = pc-image;
    if (script=="titlescreen.smos" && name-image==0x1147u) {
      state.title = off;
      state.sign_in = off==0x0B1B && ReadWord(memory,pc)==0x32030B09 &&
                      ReadWord(memory,image+0x0B10)==0x8F4ABA2E;
    } else if (script=="mainmenu.smos" && name-image==0x0DC8u) state.main=off;
    else if (script=="memcard.smos" && name-image==0x0438u) state.save=off;
    else if (script=="mc_dialogs.smoh" && name-image==0x1560u) {
      state.dialog=off;
      const auto locals=ReadWord(memory,addr+12);
      if (locals) state.selection=ReadWord(memory,locals+12);
    } else if (script=="ignition.smos") state.ignition=off;
    else if (script=="popups.smos") state.popup=off;
    else if (script=="intogame.smos") state.entered=true;
    else if (script=="moviecore.smos") state.movie=true;
  }
  return state;
}

enum Step : unsigned { Idle, Title, SignIn, SaveOkay, Ignition, Continue, Prelude };
inline Step Action(const MenuState& s, bool chose_story) {
  if (s.entered) return Idle;
  if (s.title==0x0AF9 && !s.main) return Title;
  if (s.sign_in) return SignIn;
  if (s.title==0x0D49 && s.save==0x02A7 && s.dialog==0x04AE && s.selection==0x502C4C69) return SaveOkay;
  if (!s.title && s.main==0x073E && !s.ignition) return Ignition;
  if (chose_story && !s.main && s.ignition==0x023C && (s.popup==0x027C || s.popup==0x0624)) return Continue;
  return Idle;
}

class Shortcut {
  std::string event_, allowed_;
  std::mutex mutex_;
  std::atomic_bool active_{false};
  bool action_ = false, entered_ = false;
  unsigned sequence_ = 0, last_ = 0, attempts_[7]{};
  bool skip_film_=false, choice_prelude_=false;
  Step step_ = Idle;
  Time::time_point limit_{}, check_{}, press_{}, release_{};
  bool Live(Time::time_point now) {
    if (!active_) return false;
    if (now < limit_) return true;
    End("timeout");
    return false;
  }
  void End(const char* result) {
    active_=false;
    action_=false;
    std::fprintf(stderr,"HLEIG_B4_STORY end=%s target=%s\n",result,event_.c_str());
    std::fflush(stderr);
  }
  Packet Pad(unsigned buttons) {
    if (last_!=buttons) { ++sequence_; last_=buttons; }
    return Packet{0,0,0,static_cast<uint8_t>(sequence_),static_cast<uint8_t>(buttons>>8),static_cast<uint8_t>(buttons)};
  }
 public:
  Shortcut() {
    const char* event=std::getenv("HLEIG_CHECKPOINT_EVENT");
    const char* prelude=std::getenv("HLEIG_CHECKPOINT_PRELUDE");
    if (!event || !prelude || std::getenv("HLEIG_ROOM_MODE") || std::getenv("HLEIG_INPUT_TRACE")) return;
    event_=Lower(event);
    const bool choice = event_=="choice-15" || event_=="choice-2a5" || event_=="choice-2b4";
    if (event_.size()>64 || event_.find_first_not_of("abcdefghijklmnopqrstuvwxyz0123456789_-")!=std::string::npos ||
        !(event_.starts_with("comic") || event_.starts_with("hack_") || choice)) return;
    allowed_=Lower(prelude);
    if (allowed_.empty() || allowed_.size()>256 || allowed_.front()!='|' || allowed_.back()!='|') return;
    limit_=Time::now()+20s;
    active_=true;
    std::fprintf(stderr,"HLEIG_B4_STORY begin=%s\n",event_.c_str());
  }

  std::optional<Packet> Poll(const Memory& memory, bool& notify) {
    if (!active_) return {};
    const std::lock_guard lock(mutex_);
    const auto now=Time::now();
    if (!Live(now)) return {};
    if (now>=check_) {
      check_=now+25ms;
      const auto state=ReadMenu(memory);
      if (state.entered) entered_=true;
      if (choice_prelude_ && xbox_history::AtChoice(
          [&](unsigned addr){ return ReadWord(memory, addr); },
          [&](unsigned addr){ return memory.ReadString(addr, 128); })) {
        End("choice");
        return Pad(0);
      }
      const auto next=entered_ ? (state.movie && skip_film_ ? Prelude : Idle) : Action(state,attempts_[Ignition]>0);
      if (next!=step_) {
        step_=next;
        action_=false;
        release_={};
        press_=now+(step_==Prelude ? 150ms : 225ms);
      }
    }
    if (entered_ && step_!=Prelude) {
      if (last_) return Pad(0);
      return {};
    }
    if (step_!=Idle && now>=press_ && attempts_[step_]<3) {
      ++attempts_[step_];
      notify=action_=step_==Title;
      release_=now+130ms;
      press_=now+(step_==Prelude ? 430ms : 950ms);
      std::fprintf(stderr,"HLEIG_B4_STORY action=%u attempt=%u\n",unsigned(step_),attempts_[step_]);
      std::fflush(stderr);
    }
    if (step_==Idle && !last_) return {};
    return Pad(now<release_ ? (step_==Title ? 16u : 4096u) : 0);
  }
  void Board(std::string_view course) {
    if (!active_) return;
    const std::lock_guard lock(mutex_);
    if (!Live(Time::now())) return;
    const auto name = course.substr(course.find_last_of('/')+1);
    End(name.starts_with(event_+".") ? "game" : "handoff");
  }
  bool ConsumeStart() {
    if (!active_) return false;
    const std::lock_guard lock(mutex_);
    if (!Live(Time::now()) || !action_) return false;
    action_=false;
    return true;
  }
  bool Movie(std::string_view filename,bool intro) {
    if (!active_) return false;
    const std::lock_guard lock(mutex_);
    if (!Live(Time::now())) return false;
    if (intro) return !entered_;
    auto name=Lower(filename);
    if (!name.ends_with(".bik")) return false;
    name.resize(name.size()-4);
    if (name==event_) { End("film"); return false; }
    if ((event_=="choice-15" && name=="comic1_5") ||
        (event_=="choice-2a5" && name=="comic2a_5") ||
        (event_=="choice-2b4" && name=="comic2b_4")) {
      // Only the exact predecessor may trigger this moviecore path.
      choice_prelude_=true;
    }
    const bool earlier = name.starts_with("comic") && allowed_.find("|"+name+"|")!=std::string::npos;
    if (event_.starts_with("choice-") && (!choice_prelude_ || !earlier)) {
      End("other-film");
      return false;
    }
    const bool tutorial = event_.starts_with("hack_") &&
        (name=="trmanual1" || name=="trmanual2" || name=="hcmanual1" || name=="hcmanual2" ||
         name=="hcmanual3" || name=="somanual1" || name=="somanual2" || name=="somanual3");
    if (earlier || tutorial) {
      // Keep the native film player. A user-equivalent confirm is only valid inside moviecore.
      std::fprintf(stderr,"HLEIG_B4_STORY prelude=%s\n",name.c_str());
      skip_film_=true;
      attempts_[Prelude]=0;
      step_=Idle;
      check_=release_={};
      return false;
    }
    End("other-film");
    return false;
  }
};
inline Shortcut& Request() { static Shortcut request; return request; }
void BoardReady(std::string_view course) { Request().Board(course); }
bool RetireMovie(std::string_view name, bool startup) { return Request().Movie(name,startup); }
} // namespace ds_ignition::room::story_b4
