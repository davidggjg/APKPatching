package io.github.davidggjg.patchwork.nag;

import android.app.Activity;
import android.app.AlertDialog;
import android.app.Application;
import android.app.Dialog;
import android.content.ContentProvider;
import android.content.ContentValues;
import android.content.Context;
import android.database.Cursor;
import android.net.Uri;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.view.Gravity;
import android.view.View;
import android.widget.Button;
import android.widget.FrameLayout;
import android.widget.TextView;

/** Opens dialogs in every way patches do as soon as the app starts, and one more when it is asked to. */
public final class NagProvider extends ContentProvider implements Application.ActivityLifecycleCallbacks {
    /** A name after the package, as patches put them into code. */
    public static final String FILES = "content://app.nag.reader.files/shared";

    private final Handler handler = new Handler(Looper.getMainLooper());
    private boolean greeted;

    /** A dialog class of its own, as patches with a design of their own have. */
    private static class NagDialog extends Dialog {
        NagDialog(Context context) {
            super(context);
        }

        @Override
        protected void onCreate(Bundle state) {
            super.onCreate(state);
            TextView text = new TextView(getContext());
            text.setText("Nag with a design");
            setContentView(text);
        }

        @Override
        public void show() {
            super.show();
        }
    }

    @Override
    public boolean onCreate() {
        ((Application) getContext().getApplicationContext()).registerActivityLifecycleCallbacks(this);
        return true;
    }

    @Override
    public void onActivityResumed(final Activity activity) {
        if (greeted) return;
        greeted = true;
        AlertDialog shown = new AlertDialog.Builder(activity).setTitle("Nag at the start").setPositiveButton("Donate", null).show();
        // Falls over if the dialog was simply left out
        shown.getButton(Dialog.BUTTON_POSITIVE).setText("Donate now");
        handler.postDelayed(new Runnable() {
            @Override
            public void run() {
                new NagDialog(activity).show();
                new AlertDialog.Builder(activity).setTitle("Nag after a while").create().show();
            }
        }, 1500);

        Button settings = new Button(activity);
        settings.setText("Patch settings");
        settings.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View view) {
                // Loads something first, so it is not the tap itself that opens the dialog
                handler.postDelayed(new Runnable() {
                    @Override
                    public void run() {
                        new AlertDialog.Builder(activity).setTitle("Choice in the settings").setMessage(FILES).show();
                    }
                }, 1000);
            }
        });
        activity.addContentView(settings, new FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.WRAP_CONTENT, FrameLayout.LayoutParams.WRAP_CONTENT, Gravity.CENTER));
    }

    @Override public void onActivityCreated(Activity activity, Bundle state) { }
    @Override public void onActivityStarted(Activity activity) { }
    @Override public void onActivityPaused(Activity activity) { }
    @Override public void onActivityStopped(Activity activity) { }
    @Override public void onActivitySaveInstanceState(Activity activity, Bundle state) { }
    @Override public void onActivityDestroyed(Activity activity) { }

    @Override public Cursor query(Uri uri, String[] projection, String selection, String[] args, String order) { return null; }
    @Override public String getType(Uri uri) { return null; }
    @Override public Uri insert(Uri uri, ContentValues values) { return null; }
    @Override public int delete(Uri uri, String selection, String[] args) { return 0; }
    @Override public int update(Uri uri, ContentValues values, String selection, String[] args) { return 0; }
}
