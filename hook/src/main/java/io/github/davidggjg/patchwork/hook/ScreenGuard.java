package io.github.davidggjg.patchwork.hook;

import android.view.SurfaceView;
import android.view.Window;
import android.view.WindowManager;

/**
 * What an app that lets its screens be captured sets the flags of its windows through. All but the one
 * that blacks out screenshots go on as they are. The engine puts the calls to this class in place.
 */
@SuppressWarnings("unused")
public final class ScreenGuard {
    private static final int SECURE = WindowManager.LayoutParams.FLAG_SECURE;

    private ScreenGuard() {
    }

    public static void addFlags(Window window, int flags) {
        window.addFlags(flags & ~SECURE);
    }

    public static void setFlags(Window window, int flags, int mask) {
        window.setFlags(flags & ~SECURE, mask);
    }

    public static void setSecure(SurfaceView view, boolean secure) {
        view.setSecure(false);
    }
}
