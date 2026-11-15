// ds_ignition - ReXGlue Recompiled Project

#include "generated/default/ds_ignition_funcs.h"

#include "common/fore_portable.h"

// Keep the resource layer available through a tiny C ABI. The generated title
// remains C++ because ReXGlue exposes C++ runtime types, while the format
// policy itself is shared with any future Android/PC front end.
extern "C" unsigned int ds_ignition_fore_codec_abi(void) {
  return DS_FORE_CODEC_ABI_VERSION;
}
