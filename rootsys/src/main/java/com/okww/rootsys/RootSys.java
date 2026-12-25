package com.okww.rootsys;

import android.os.Looper;

/** Entry point of the root system layer (screen capture + input injection from an app_process running as root/shell). */
public final class RootSys {

    private static boolean initialized;

    private RootSys() {}

    /**
     * Call once at process start on the main thread (before anything else): prepares the main Looper if needed and applies
     * scrcpy-like workarounds (fake ActivityThread / Context). Safe to call twice.
     */
    public static synchronized void init() {
        if (initialized) {
            return;
        }
        initialized = true;
        if (Looper.getMainLooper() == null) {
            try {
                Looper.prepareMainLooper();
            } catch (Throwable t) {
                Log.w("Looper.prepareMainLooper failed: " + t);
            }
        }
        Workarounds.apply();
        Log.d("init done (uid=" + android.os.Process.myUid() + ")");
    }

    /** Logical size of display 0 in its CURRENT rotation (e.g. 3168x1440 when landscape) + rotation (0..3) + densityDpi. */
    public static DisplayGeometry mainDisplay() {
        return Displays.getGeometry(0);
    }
}
