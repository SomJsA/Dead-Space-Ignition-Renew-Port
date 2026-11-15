// ds_ignition - ReXGlue Recompiled Project

#include <rex/app/title_app.h>
#if REX_PLATFORM_ANDROID
#include <rex/memory/virtual_memory.h>
#include <rex/platform/thread.h>
#endif

#include "generated/default/ds_ignition_init.h"

class DsIgnitionApp : public rex::app::TitleApp {
 public:
  DsIgnitionApp() : TitleApp("ds_ignition", kPPCImageConfig) {}
};

#if REX_PLATFORM_ANDROID
#include <android/log.h>

namespace {
void AndroidStatus(const char* message) {
  __android_log_print(ANDROID_LOG_INFO, "HLEIG", "%s", message);
}

void AndroidError(const char* phase, const rex::Error& error) {
  __android_log_print(ANDROID_LOG_ERROR, "HLEIG", "%s failed: %s", phase,
                      error.message.c_str());
}
}  // namespace
#endif

static int ReXTitleEntry(const rex::CLIArgList& args) {
#if REX_PLATFORM_ANDROID
  rex::memory::AndroidInitialize();
  rex::platform::AndroidInitialize();
#endif
  DsIgnitionApp app;
  if (auto initialized = app.Init(args); !initialized) {
#if REX_PLATFORM_ANDROID
    AndroidError("Init", initialized.error());
#endif
    const int result = app.Shutdown();
#if REX_PLATFORM_ANDROID
    rex::platform::AndroidShutdown();
    rex::memory::AndroidShutdown();
#endif
    return result;
  }
#if REX_PLATFORM_ANDROID
  AndroidStatus("Init succeeded");
#endif
  if (auto launched = app.LaunchTitle(); !launched) {
#if REX_PLATFORM_ANDROID
    AndroidError("LaunchTitle", launched.error());
#endif
    const int result = app.Shutdown();
#if REX_PLATFORM_ANDROID
    rex::platform::AndroidShutdown();
    rex::memory::AndroidShutdown();
#endif
    return result;
  }
#if REX_PLATFORM_ANDROID
  AndroidStatus("LaunchTitle succeeded");
#endif
  app.Run();
  const int result = app.Shutdown();
#if REX_PLATFORM_ANDROID
  __android_log_print(ANDROID_LOG_INFO, "HLEIG", "Shutdown returned %d", result);
  rex::platform::AndroidShutdown();
  rex::memory::AndroidShutdown();
#endif
  return result;
}

REX_DETAIL_ENTRY_POINTS(ReXTitleEntry)
