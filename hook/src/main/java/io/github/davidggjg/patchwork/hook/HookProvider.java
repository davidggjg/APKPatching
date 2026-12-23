package io.github.davidggjg.patchwork.hook;

import android.app.Application;
import android.content.ContentProvider;
import android.content.ContentValues;
import android.content.Context;
import android.database.Cursor;
import android.net.Uri;
import android.util.Log;

/**
 * The way in. Android creates the providers of an app before its first screen, so declaring this one
 * in the manifest starts the popups without changing a line of the app itself. Nothing in here may
 * ever take the host app down, whatever goes wrong.
 */
public final class HookProvider extends ContentProvider {
    @Override
    public boolean onCreate() {
        try {
            Context context = getContext();
            Context app = context == null ? null : context.getApplicationContext();
            if (app instanceof Application) DialogQueue.start((Application) app);
        } catch (Throwable error) {
            Log.w(DialogQueue.TAG, "Popups are off", error);
        }
        return true;
    }

    @Override
    public Cursor query(Uri uri, String[] projection, String selection, String[] args, String order) {
        return null;
    }

    @Override
    public String getType(Uri uri) {
        return null;
    }

    @Override
    public Uri insert(Uri uri, ContentValues values) {
        return null;
    }

    @Override
    public int delete(Uri uri, String selection, String[] args) {
        return 0;
    }

    @Override
    public int update(Uri uri, ContentValues values, String selection, String[] args) {
        return 0;
    }
}
