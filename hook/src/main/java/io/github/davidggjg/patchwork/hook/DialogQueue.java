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
import java.util.HashSet;
import java.util.List;
import java.util.Set;

/**
 * Shows the popups that are due, one after the other, on whichever screen the app has in front.
 * Many apps open on a splash screen that closes itself, so a popup that loses its screen before
 * anyone answered it moves on to the next one instead of being counted as seen.
 *
 * <p>What is due is decided again every time the app comes to the front, not only when its process
 * starts: a process can live in the background for days, and a popup that became due meanwhile, or
 * one that was edited and patched in again, still has to show. A launch is counted the same way,
 * once per time in front, so background starts do not use up "every few launches".
 */
final class DialogQueue implements Application.ActivityLifecycleCallbacks {
    static final String TAG = "Patchwork";
    static final String CONFIG = "patchwork/dialogs.json";
    private static final String PREFS = "patchwork_dialogs";
    /** Lets the screen settle, and most splash screens pass, before anything covers it. */
    private static final long SETTLE_MS = 700;
    /** How long a popup gets to actually appear before the queue stops waiting for it. */
    private static final long APPEAR_MS = 1500;

    private final Handler handler = new Handler(Looper.getMainLooper());
    private final Deque<DialogSpec> pending = new ArrayDeque<DialogSpec>();
    /** Popups already dealt with while the app has been in front, so none of them loops. */
    private final Set<String> dealtWith = new HashSet<String>();
    private final List<DialogSpec> specs;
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
    private int started;
    private int launches;

    static void start(Application app) throws Exception {
        String config;
        try {
            config = readAsset(app, CONFIG);
        } catch (FileNotFoundException none) {
            Log.w(TAG, "No popups in this app: " + CONFIG + " is missing");
            return;
        }
        List<DialogSpec> specs = DialogSpec.parse(config);
        if (!specs.isEmpty()) app.registerActivityLifecycleCallbacks(new DialogQueue(app, specs));
    }

    private DialogQueue(Application app, List<DialogSpec> specs) {
        this.specs = specs;
        prefs = app.getSharedPreferences(PREFS, Context.MODE_PRIVATE);
        appVersion = versionOf(app);
        launches = prefs.getInt("launches", 0);
    }

    /** The app came to the front: count the launch, and see what is due now. */
    private void cameToFront() {
        launches++;
        prefs.edit().putInt("launches", launches).apply();
        dealtWith.clear();
        pending.clear();
        Calendar now = Calendar.getInstance();
        for (DialogSpec spec : specs) {
            // One that is still on screen from before is not due twice
            if (showing != null && spec.historyKey().equals(showing.historyKey())) continue;
            String key = spec.historyKey();
            DialogRules.History history = new DialogRules.History(
                    prefs.getInt("shows_" + key, 0),
                    prefs.getLong("last_" + key, 0),
                    prefs.getLong("version_" + key, -1),
                    prefs.getBoolean("never_" + key, false));
            if (DialogRules.isDue(spec, history, launches, appVersion, now)) pending.add(spec);
        }
        schedule();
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
        if (activity == null || activity.isFinishing() || activity.isDestroyed() || showing != null) return;
        final DialogSpec spec = pending.poll();
        if (spec == null) return;
        dealtWith.add(spec.historyKey());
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
            watch(spec);
        } catch (Throwable error) {
            Log.w(TAG, "Could not show " + spec.id, error);
            showing = null;
            handle = null;
            host = null;
            schedule();
        }
    }

    /**
     * A popup that never made it onto the screen must not hold the queue for the rest of the
     * session. It is not counted as seen, so it can still show the next time the app opens.
     */
    private void watch(final DialogSpec spec) {
        final DialogRenderer.Handle shown = handle;
        if (shown == null) return; // A toast, which answers for itself
        handler.postDelayed(new Runnable() {
            @Override
            public void run() {
                if (showing != spec || handle != shown || shown.isShowing()) return;
                Log.w(TAG, "Popup " + spec.id + " never appeared, moving on");
                showing = null;
                handle = null;
                host = null;
                shown.discard();
                schedule();
            }
        }, APPEAR_MS);
    }

    private void remember(DialogSpec spec, boolean never) {
        String key = spec.historyKey();
        prefs.edit()
                .putInt("shows_" + key, prefs.getInt("shows_" + key, 0) + 1)
                .putLong("last_" + key, System.currentTimeMillis())
                .putLong("version_" + key, appVersion)
                .putBoolean("never_" + key, never)
                .apply();
    }

    private void leave(Activity activity) {
        if (activity != host || showing == null) return;
        DialogSpec unanswered = showing;
        showing = null;
        host = null;
        if (handle != null) handle.discard();
        handle = null;
        // It was never answered, so it is still due on the next screen
        dealtWith.remove(unanswered.historyKey());
        pending.addFirst(unanswered);
        schedule();
    }

    @Override
    public void onActivityCreated(Activity activity, Bundle state) {
    }

    @Override
    public void onActivityStarted(Activity activity) {
        if (started++ == 0) cameToFront();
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
    public void onActivityStopped(Activity activity) {
        if (started > 0) started--;
    }

    @Override
    public void onActivitySaveInstanceState(Activity activity, Bundle state) {
    }

    @Override
    public void onActivityDestroyed(Activity activity) {
        leave(activity);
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
