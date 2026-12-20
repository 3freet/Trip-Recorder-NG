package org.triprecorderng;

import android.content.ContentProvider;
import android.content.ContentValues;
import android.content.Context;
import android.database.Cursor;
import android.net.Uri;
import android.os.Binder;
import android.os.Bundle;
import android.os.Process;

/**
 * Where the Vehicle data link's helper asks for the recorder to be started: after the head unit wakes, or after the app
 * was force-stopped. A call on a content provider from the shell user starts the app even while BYD's switch blocks its
 * broadcasts. Answers only the shell user, and only while "Start without BYD's switch" is on. See {@link AutoStart}.
 */
public final class AutoStartProvider extends ContentProvider {
    /** What the helper passes as the argument: why it asks. */
    static final String AFTER_WAKE = "after a wake";
    static final String AFTER_FORCE_STOP = "after a force stop";

    static final String AUTHORITY = "org.triprecorderng.autostart";

    @Override public boolean onCreate() {
        return true;
    }

    @Override public Bundle call(String method, String arg, Bundle extras) {
        if (Binder.getCallingUid() != Process.SHELL_UID) throw new SecurityException("shell only");
        Context c = getContext();
        if (!"start".equals(method) || !Prefs.isMainUser() || !AutoStart.wanted(c)) return null;
        AutoStart.startRecorder(c, "vehicle data link helper " + (AFTER_FORCE_STOP.equals(arg)
                ? AFTER_FORCE_STOP : AFTER_WAKE));
        Bundle out = new Bundle();
        out.putBoolean("started", true);
        return out;
    }

    @Override public Cursor query(Uri uri, String[] projection, String selection, String[] args, String sort) {
        return null;
    }

    @Override public String getType(Uri uri) {
        return null;
    }

    @Override public Uri insert(Uri uri, ContentValues values) {
        throw new UnsupportedOperationException();
    }

    @Override public int delete(Uri uri, String selection, String[] args) {
        throw new UnsupportedOperationException();
    }

    @Override public int update(Uri uri, ContentValues values, String selection, String[] args) {
        throw new UnsupportedOperationException();
    }
}
