package com.hleig.xbox360;

import android.os.Bundle;
import android.util.Log;
import android.view.WindowManager;
import org.libsdl.app.SDLActivity;

/** SDL3 Activity for the ReXGlue Android title shared object. */
public final class DeadSpaceIgnitionActivity extends SDLActivity {
    @Override
    protected void onCreate(Bundle state) {
        super.onCreate(state);
        Log.i("HLEIG", "DeadSpaceIgnitionActivity created");
        getWindow().addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
    }

    @Override
    protected String getMainFunction() {
        // ReX_TITLE_APP exports the normal C entry point; SDL's sample app uses SDL_main.
        Log.i("HLEIG", "SDL main function = main");
        return "main";
    }

    @Override
    public void loadLibraries() {
        Log.i("HLEIG", "Loading SDL3 and main libraries");
        try {
            super.loadLibraries();
            Log.i("HLEIG", "SDL3 and main libraries loaded");
        } catch (Throwable error) {
            Log.e("HLEIG", "Native library load failed", error);
            throw error;
        }
    }

    @Override
    protected String[] getArguments() {
        String root = getFilesDir().getAbsolutePath() + "/x360rs_verified/58410A7B";
        Log.i("HLEIG", "SDL game root = " + root);
        return new String[] {"--title.game_root=" + root};
    }
}
