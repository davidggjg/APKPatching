package io.github.davidggjg.patchwork.hook;

import android.app.Activity;
import android.app.Application;
import android.content.Context;
import android.content.SharedPreferences;
import android.content.pm.PackageInfo;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.util.Log;

import java.io.ByteArrayOutputStream;
import java.io.FileNotFoundException;
import java.io.InputStream;
import java.util.ArrayDeque;
import java.util.Calendar;
import java.util.Deque;
import java.util.List;

/**
 * Shows the popups that are due, one after the other, on whichever screen the app has in front.
 * Many apps open on a splash screen that closes itself, so a popup that loses its screen before
 * anyone answered it moves on to the next one instead of being counted as seen.
 */
final class DialogQueue implements Application.ActivityLifecycleCallbacks {
    static final String TAG = "Patchwork";
    static final String CONFIG = "patchwork/dialogs.json";
    private static final String PREFS = "patchwork_dialogs";
    /** Lets the screen settle, and most splash screens pass, before anything covers it. */
    private static final long SETTLE_MS = 700;

    private final Handler handler = new Handler(Looper.getMainLooper());
    private final Deque<DialogSpec> pending = new ArrayDeque<DialogSpec>();
    private final SharedPreferences prefs;
    private final long appVersion;
    private final Runnable showNext = new Runnable() {
        @Override
        public void run() {
            showNext();
        }
    };

    private Activity front;
    private Activity host;
    private DialogSpec showing;
    private DialogRenderer.Handle handle;

    static void start(Application app) throws Exception {
        String config;
        try {
            config = readAsset(app, CONFIG);
        } catch (FileNotFoundException none) {
            return;
        }
        DialogQueue queue = new DialogQueue(app, DialogSpec.parse(config));
        if (!queue.pending.isEmpty()) app.registerActivityLifecycleCallbacks(queue);
    }

    private DialogQueue(Application app, List<DialogSpec> specs) {
        prefs = app.getSharedPreferences(PREFS, Context.MODE_PRIVATE);
        appVersion = versionOf(app);
        int launches = prefs.getInt("launches", 0) + 1;
        prefs.edit().putInt("launches", launches).apply();

        Calendar now = Calendar.getInstance();
        for (DialogSpec spec : specs) {
            DialogRules.History history = new DialogRules.History(
                    prefs.getInt("shows_" + spec.id, 0),
                    prefs.getLong("last_" + spec.id, 0),
                    prefs.getLong("version_" + spec.id, -1),
                    prefs.getBoolean("never_" + spec.id, false));
            if (DialogRules.isDue(spec, history, launches, appVersion, now)) pending.add(spec);
        }
    }

    private void schedule() {
        handler.removeCallbacks(showNext);
        DialogSpec next = pending.peek();
        if (next != null && showing == null && front != null) {
            handler.postDelayed(showNext, Math.max(SETTLE_MS, next.delayMs));
        }
    }

    private void showNext() {
        final Activity activity = front;
        if (activity == null || activity.isFinishing() || showing != null) return;
        final DialogSpec spec = pending.poll();
        if (spec == null) return;
        try {
            showing = spec;
            host = activity;
            handle = DialogRenderer.show(activity, spec, new DialogRenderer.Listener() {
                @Override
                public void onClosed(boolean never) {
                    remember(spec, never);
                    showing = null;
                    handle = null;
                    host = null;
                    schedule();
                }
            });
        } catch (Throwable error) {
            Log.w(TAG, "Could not show " + spec.id, error);
            showing = null;
            handle = null;
            host = null;
        }
    }

    private void remember(DialogSpec spec, boolean never) {
        prefs.edit()
                .putInt("shows_" + spec.id, prefs.getInt("shows_" + spec.id, 0) + 1)
                .putLong("last_" + spec.id, System.currentTimeMillis())
                .putLong("version_" + spec.id, appVersion)
                .putBoolean("never_" + spec.id, never)
                .apply();
    }

    private void leave(Activity activity) {
        if (activity != host || showing == null) return;
        DialogSpec unanswered = showing;
        showing = null;
        host = null;
        if (handle != null) handle.discard();
        handle = null;
        pending.addFirst(unanswered);
        schedule();
    }

    @Override
    public void onActivityResumed(Activity activity) {
        front = activity;
        schedule();
    }

    @Override
    public void onActivityPaused(Activity activity) {
        if (front == activity) front = null;
        handler.removeCallbacks(showNext);
        if (activity.isFinishing()) leave(activity);
    }

    @Override
    public void onActivityDestroyed(Activity activity) {
        leave(activity);
    }

    @Override
    public void onActivityCreated(Activity activity, Bundle state) {
    }

    @Override
    public void onActivityStarted(Activity activity) {
    }

    @Override
    public void onActivityStopped(Activity activity) {
    }

    @Override
    public void onActivitySaveInstanceState(Activity activity, Bundle state) {
    }

    @SuppressWarnings("deprecation")
    private static long versionOf(Context context) {
        try {
            PackageInfo info = context.getPackageManager().getPackageInfo(context.getPackageName(), 0);
            return info.versionCode;
        } catch (Exception e) {
            return 0;
        }
    }

    private static String readAsset(Context context, String path) throws Exception {
        InputStream input = context.getAssets().open(path);
        try {
            ByteArrayOutputStream output = new ByteArrayOutputStream();
            byte[] buffer = new byte[8192];
            for (int read = input.read(buffer); read > 0; read = input.read(buffer)) output.write(buffer, 0, read);
            return output.toString("UTF-8");
        } finally {
            input.close();
        }
    }
}
