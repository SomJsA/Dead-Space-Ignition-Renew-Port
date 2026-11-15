package com.hleig.xbox360;

import android.os.Bundle;
import android.view.WindowManager;
import org.libsdl.app.SDLActivity;

/** SDL3 Activity for the ReXGlue Android title shared object. */
public final class DeadSpaceIgnitionActivity extends SDLActivity {
    @Override
    protected void onCreate(Bundle state) {
        super.onCreate(state);
        getWindow().addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
    }

    @Override
    protected String getMainFunction() {
        // ReX_TITLE_APP exports the normal C entry point; SDL's sample app uses SDL_main.
        return "main";
    }

    @Override
    protected String[] getArguments() {
        String root = getFilesDir().getAbsolutePath() + "/game/x360rs_verified/58410A7B";
        return new String[] {"--title.game_root=" + root};
    }
}
