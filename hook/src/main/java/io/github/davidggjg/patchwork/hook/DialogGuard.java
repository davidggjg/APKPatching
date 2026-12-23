package io.github.davidggjg.patchwork.hook;

import android.app.AlertDialog;
import android.app.Dialog;
import android.app.DialogFragment;
import android.app.FragmentManager;
import android.os.SystemClock;
import android.util.Log;
import android.view.View;
import android.widget.PopupWindow;

/**
 * What the code that patches bring along shows its dialogs through. One that opens by itself is kept
 * back, as only popups the user made may do that. One the user asked for by a tap, such as a choice in
 * the settings of a patch, opens as ever. The engine puts the calls to this class in place.
 */
@SuppressWarnings({"unused", "deprecation"})
public final class DialogGuard {
    /** How long after a tap a dialog still counts as its answer, as some load something first. */
    private static final long ANSWER_MS = 30_000;
    private static volatile long lastTap = -ANSWER_MS;

    private DialogGuard() {
    }

    /** Called first thing by every listener of a patch that a tap leads to. */
    public static void tapped() {
        lastTap = SystemClock.uptimeMillis();
    }

    public static void show(Dialog dialog) {
        if (isAskedFor()) dialog.show();
        else keepBack(dialog);
    }

    public static AlertDialog show(AlertDialog.Builder builder) {
        if (isAskedFor()) return builder.show();
        AlertDialog dialog = builder.create();
        keepBack(dialog);
        return dialog;
    }

    public static void show(DialogFragment fragment, FragmentManager manager, String tag) {
        if (isAskedFor()) fragment.show(manager, tag);
        else log(fragment);
    }

    public static void showAtLocation(PopupWindow window, View parent, int gravity, int x, int y) {
        if (isAskedFor()) window.showAtLocation(parent, gravity, x, y);
        else log(window);
    }

    /** The code that wanted it shown may go on to change its buttons, which are only there once it is built. */
    private static void keepBack(Dialog dialog) {
        log(dialog);
        try {
            dialog.create();
        } catch (Throwable error) {
            Log.w(DialogQueue.TAG, "It could not be built either", error);
        }
    }

    private static void log(Object what) {
        Log.i(DialogQueue.TAG, "Kept back a dialog of a patch: " + what.getClass().getName());
    }

    private static boolean isAskedFor() {
        if (SystemClock.uptimeMillis() - lastTap < ANSWER_MS) return true;
        for (StackTraceElement frame : new Throwable().getStackTrace()) {
            if (isInput(frame.getMethodName())) return true;
        }
        return false;
    }

    /** Methods of Android that only run while it hands a touch or a key to the app. */
    static boolean isInput(String method) {
        switch (method) {
            case "performClick":
            case "performLongClick":
            case "performItemClick":
            case "dispatchTouchEvent":
            case "dispatchKeyEvent":
            case "dispatchActivityResult":
                return true;
            default:
                return false;
        }
    }
}
