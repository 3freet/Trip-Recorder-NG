package org.triprecorderng;

import android.app.Application;
import android.content.Context;

/** Loads the language setting once for every part of the app (screen, recorder service, receivers). */
public class App extends Application {
    @Override public void attachBaseContext(Context base) {
        super.attachBaseContext(base);
        // the earliest point in a fresh process, before Android installs and publishes any ContentProvider --
        // a shell query or another app's granted Uri can cold-start one of ours with nothing else having run yet
        Diag.init(base);
    }

    @Override public void onCreate() {
        super.onCreate();
        L.init(this);
        Prefs.noteVersionForComputed(this);
    }
}
