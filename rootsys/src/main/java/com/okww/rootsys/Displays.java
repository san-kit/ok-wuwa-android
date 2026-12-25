/*
 * Portions adapted from scrcpy (https://github.com/Genymobile/scrcpy),
 * Copyright (C) 2018 Genymobile, Copyright (C) 2018-2025 Romain Vimont,
 * licensed under the Apache License, Version 2.0 (http://www.apache.org/licenses/LICENSE-2.0).
 * Modified for ok-wuwa-android (wrappers/DisplayManager.java + wrappers/SurfaceControl.java).
 */
package com.okww.rootsys;

import android.graphics.Rect;
import android.hardware.display.VirtualDisplay;
import android.os.Build;
import android.os.Handler;
import android.os.IBinder;
import android.view.Surface;

import java.io.BufferedReader;
import java.io.InputStreamReader;
import java.lang.reflect.Method;
import java.lang.reflect.Proxy;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/** Reflection wrappers around DisplayManagerGlobal / DisplayManager / SurfaceControl hidden APIs. */
final class Displays {

    static final long EVENT_FLAG_DISPLAY_CHANGED = 1L << 2;

    private static Object dmg; // android.hardware.display.DisplayManagerGlobal
    private static Method getDisplayInfoMethod;

    private Displays() {}

    private static synchronized Object dmg() throws ReflectiveOperationException {
        if (dmg == null) {
            Class<?> clazz = Class.forName("android.hardware.display.DisplayManagerGlobal");
            dmg = clazz.getDeclaredMethod("getInstance").invoke(null);
        }
        return dmg;
    }

    /** Geometry of the given display (logical size already accounts for rotation). Never null for display 0 unless everything fails. */
    static DisplayGeometry getGeometry(int displayId) {
        try {
            Object m = dmg();
            Method gdi;
            synchronized (Displays.class) {
                if (getDisplayInfoMethod == null) {
                    getDisplayInfoMethod = m.getClass().getMethod("getDisplayInfo", int.class);
                }
                gdi = getDisplayInfoMethod;
            }
            Object info = gdi.invoke(m, displayId);
            if (info != null) {
                Class<?> cls = info.getClass();
                int w = cls.getDeclaredField("logicalWidth").getInt(info);
                int h = cls.getDeclaredField("logicalHeight").getInt(info);
                int rot = cls.getDeclaredField("rotation").getInt(info);
                int dpi = cls.getDeclaredField("logicalDensityDpi").getInt(info);
                int ls = -1;
                try {
                    ls = cls.getDeclaredField("layerStack").getInt(info);
                } catch (NoSuchFieldException ignored) {
                    // optional
                }
                return new DisplayGeometry(w, h, rot, dpi, ls);
            }
            Log.w("getDisplayInfo(" + displayId + ") returned null, falling back to dumpsys");
        } catch (Throwable t) {
            Log.e("getDisplayInfo failed, falling back to dumpsys", t);
        }
        return fromDumpsys(displayId);
    }

    private static DisplayGeometry fromDumpsys(int displayId) {
        try {
            Process p = new ProcessBuilder("dumpsys", "display").redirectErrorStream(true).start();
            StringBuilder sb = new StringBuilder();
            try (BufferedReader r = new BufferedReader(new InputStreamReader(p.getInputStream()))) {
                String line;
                while ((line = r.readLine()) != null) {
                    sb.append(line).append('\n');
                }
            }
            p.waitFor();
            Pattern regex = Pattern.compile("^    mOverrideDisplayInfo=DisplayInfo\\{\".*?, displayId " + displayId
                    + "\\b.*?, real ([0-9]+) x ([0-9]+).*?, rotation ([0-9]+).*?, density ([0-9]+).*?, layerStack ([0-9]+)", Pattern.MULTILINE);
            Matcher mt = regex.matcher(sb);
            if (!mt.find()) {
                Log.e("Could not parse dumpsys display");
                return null;
            }
            return new DisplayGeometry(Integer.parseInt(mt.group(1)), Integer.parseInt(mt.group(2)), Integer.parseInt(mt.group(3)),
                    Integer.parseInt(mt.group(4)), Integer.parseInt(mt.group(5)));
        } catch (Throwable t) {
            Log.e("dumpsys display fallback failed", t);
            return null;
        }
    }

    /** Hidden static DisplayManager.createVirtualDisplay(String, int, int, int displayIdToMirror, Surface). */
    static VirtualDisplay createMirrorVirtualDisplay(String name, int w, int h, int displayIdToMirror, Surface surface) throws Exception {
        Method method = android.hardware.display.DisplayManager.class
                .getMethod("createVirtualDisplay", String.class, int.class, int.class, int.class, Surface.class);
        return (VirtualDisplay) method.invoke(null, name, w, h, displayIdToMirror, surface);
    }

    /** Dumps all createVirtualDisplay overloads (debugging aid when the hidden API changes). */
    static void dumpCreateVirtualDisplaySignatures() {
        for (Method m : android.hardware.display.DisplayManager.class.getDeclaredMethods()) {
            if (m.getName().contains("VirtualDisplay")) {
                Log.i("  DisplayManager." + m);
            }
        }
    }

    // ---- display listener ----

    interface Listener {
        void onDisplayChanged(int displayId);
    }

    /** Registers a DisplayListener proxy on DisplayManagerGlobal; returns an opaque handle or null. */
    static Object registerDisplayListener(Listener listener, Handler handler) {
        try {
            Object m = dmg();
            Class<?> lc = Class.forName("android.hardware.display.DisplayManager$DisplayListener");
            Object proxy = Proxy.newProxyInstance(ClassLoader.getSystemClassLoader(), new Class<?>[] {lc}, (p, method, args) -> {
                String n = method.getName();
                if ("onDisplayChanged".equals(n)) {
                    listener.onDisplayChanged((int) args[0]);
                } else if ("toString".equals(n)) {
                    return "okww.DisplayListener";
                } else if ("hashCode".equals(n)) {
                    return System.identityHashCode(p);
                } else if ("equals".equals(n)) {
                    return p == args[0];
                }
                return null;
            });
            try {
                m.getClass().getMethod("registerDisplayListener", lc, Handler.class, long.class, String.class)
                        .invoke(m, proxy, handler, EVENT_FLAG_DISPLAY_CHANGED, FakeContext.PACKAGE_NAME);
            } catch (NoSuchMethodException e) {
                try {
                    m.getClass().getMethod("registerDisplayListener", lc, Handler.class, long.class)
                            .invoke(m, proxy, handler, EVENT_FLAG_DISPLAY_CHANGED);
                } catch (NoSuchMethodException e2) {
                    m.getClass().getMethod("registerDisplayListener", lc, Handler.class).invoke(m, proxy, handler);
                }
            }
            return proxy;
        } catch (Throwable t) {
            Log.w("Could not register display listener (polling only): " + t);
            return null;
        }
    }

    static void unregisterDisplayListener(Object handle) {
        if (handle == null) {
            return;
        }
        try {
            Object m = dmg();
            Class<?> lc = Class.forName("android.hardware.display.DisplayManager$DisplayListener");
            m.getClass().getMethod("unregisterDisplayListener", lc).invoke(m, handle);
        } catch (Throwable t) {
            Log.w("Could not unregister display listener: " + t);
        }
    }

    // ---- SurfaceControl fallback ----

    static final class SC {
        private static Class<?> cls() throws ClassNotFoundException {
            return Class.forName("android.view.SurfaceControl");
        }

        static IBinder createDisplay(String name) throws Exception {
            // Secure displays can't be created with shell permissions since Android 12.
            boolean secure = Build.VERSION.SDK_INT < 30;
            return (IBinder) cls().getMethod("createDisplay", String.class, boolean.class).invoke(null, name, secure);
        }

        static void configure(IBinder display, Surface surface, Rect layerStackRect, Rect displayRect, int layerStack) throws Exception {
            Class<?> c = cls();
            c.getMethod("openTransaction").invoke(null);
            try {
                c.getMethod("setDisplaySurface", IBinder.class, Surface.class).invoke(null, display, surface);
                c.getMethod("setDisplayProjection", IBinder.class, int.class, Rect.class, Rect.class)
                        .invoke(null, display, 0, layerStackRect, displayRect);
                c.getMethod("setDisplayLayerStack", IBinder.class, int.class).invoke(null, display, layerStack);
            } finally {
                c.getMethod("closeTransaction").invoke(null);
            }
        }

        static void destroyDisplay(IBinder display) {
            try {
                cls().getMethod("destroyDisplay", IBinder.class).invoke(null, display);
            } catch (Throwable t) {
                Log.w("SurfaceControl.destroyDisplay failed: " + t);
            }
        }
    }
}
