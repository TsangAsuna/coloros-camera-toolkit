package io.github.tsangasuna.cameratoolkit;

import android.content.ContentProvider;
import android.content.ContentValues;
import android.content.Context;
import android.content.SharedPreferences;
import android.database.Cursor;
import android.net.Uri;
import android.os.Bundle;

/**
 * Read-only config provider so the module code running inside the camera process
 * (which cannot read our private SharedPreferences directly) can fetch settings.
 */
public class PrefsProvider extends ContentProvider {

    @Override
    public boolean onCreate() {
        return true;
    }

    @Override
    public Bundle call(String method, String arg, Bundle extras) {
        Bundle out = new Bundle();
        Context ctx = getContext();
        if (ctx != null) {
            SharedPreferences p = ctx.getSharedPreferences(MainActivity.PREFS, Context.MODE_PRIVATE);
            out.putBoolean(MainActivity.KEY_HDR_OFF, p.getBoolean(MainActivity.KEY_HDR_OFF, MainActivity.DEF_HDR_OFF));
            out.putInt(MainActivity.KEY_JPEG_QUALITY, p.getInt(MainActivity.KEY_JPEG_QUALITY, MainActivity.DEF_JPEG_QUALITY));
        }
        return out;
    }

    @Override
    public Cursor query(Uri uri, String[] projection, String selection, String[] selectionArgs, String sortOrder) {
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
    public int delete(Uri uri, String selection, String[] selectionArgs) {
        return 0;
    }

    @Override
    public int update(Uri uri, ContentValues values, String selection, String[] selectionArgs) {
        return 0;
    }
}
