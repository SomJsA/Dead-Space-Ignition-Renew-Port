// ds_ignition - ReXGlue Recompiled Project

#include <rex/app/title_app.h>

#include "generated/default/ds_ignition_init.h"

class DsIgnitionApp : public rex::app::TitleApp {
 public:
  DsIgnitionApp() : TitleApp("ds_ignition", kPPCImageConfig) {}
};

REX_TITLE_APP(DsIgnitionApp)
