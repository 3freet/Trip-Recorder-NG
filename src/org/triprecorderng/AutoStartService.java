package org.triprecorderng;

import android.accessibilityservice.AccessibilityService;
import android.accessibilityservice.AccessibilityServiceInfo;
import android.content.Intent;
import android.view.accessibility.AccessibilityEvent;

/**
 * An accessibility service only so that Android starts the app: the system binds it at boot, after an update and when
 * it is switched on, and BYD's "Disable background Apps" switch does not stop that. It asks for no events and cannot
 * read the screen. See {@link AutoStart}.
 */
public class AutoStartService extends AccessibilityService {
    private static volatile AutoStartService instance;

    @Override protected void onServiceConnected() {
        super.onServiceConnected();
        try {
            if (!Prefs.isMainUser()) return;
            if (!Prefs.autoStartService(this)) {
                disableSelf(); // switched off, but the entry stayed behind
                return;
            }
            AccessibilityServiceInfo info = getServiceInfo();
            if (info != null) {
                info.eventTypes = 0;
                info.flags = 0;
                setServiceInfo(info);
            }
            instance = this;
            AutoStart.startRecorder(this, "accessibility service");
        } catch (Throwable t) {
            Diag.log("auto start: service failed", t);
        }
    }

    @Override public void onAccessibilityEvent(AccessibilityEvent event) {
        // none asked for
    }

    @Override public void onInterrupt() {
        // nothing to interrupt
    }

    @Override public boolean onUnbind(Intent intent) {
        instance = null;
        return super.onUnbind(intent);
    }

    /** Removes this service from the system's list, for when the app cannot write the list itself. */
    static void turnOff() {
        AutoStartService s = instance;
        if (s != null) s.disableSelf();
    }
}
