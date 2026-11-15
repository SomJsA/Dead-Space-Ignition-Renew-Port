// ds_ignition - platform-neutral resource bridge.
//
// The generated title remains C++ because ReXGlue exposes C++ runtime types.
// Everything in this bridge is deliberately C11 so the same resource ABI is
// used by the Windows and Android hosts.
#include "common/fore_portable.h"

unsigned int ds_ignition_fore_codec_abi(void) {
  return DS_FORE_CODEC_ABI_VERSION;
}
