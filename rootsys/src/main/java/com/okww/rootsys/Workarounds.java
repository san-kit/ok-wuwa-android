/*
 * Portions adapted from scrcpy (https://github.com/Genymobile/scrcpy),
 * Copyright (C) 2018 Genymobile, Copyright (C) 2018-2025 Romain Vimont,
 * licensed under the Apache License, Version 2.0 (http://www.apache.org/licenses/LICENSE-2.0).
 * Modified for ok-wuwa-android.
 */
package com.okww.rootsys;

import android.app.Application;
import android.app.Instrumentation;
import android.content.Context;
import android.content.pm.ApplicationInfo;
import android.os.Build;

import java.lang.reflect.Constructor;
import java.lang.reflect.Field;
import java.lang.reflect.Method;

/**
 * Fake ActivityThread / application context so that framework classes (DisplayManager, InputManager, ...)
 * work in a bare app_process. Adapted from scrcpy's Workarounds.java.
 */
final class Workarounds {

    private static Class<?> activityThreadClass;
    private static Object activityThread;
    private static boolean applied;

    private Workarounds() {}

    static synchronized void apply() {
        if (applied) {
            return;
        }
        applied = true;
        try {
            activityThreadClass = Class.forName("android.app.ActivityThread");
            // If we are actually inside an app process, keep the real ActivityThread.
            Method current = activityThreadClass.getDeclaredMethod("currentActivityThread");
            current.setAccessible(true);
            Object existing = current.invoke(null);
            if (existing != null) {
                activityThread = existing;
                Log.d("ActivityThread already present, not faking it");
                return;
            }
            Constructor<?> ctor = activityThreadClass.getDeclaredConstructor();
            ctor.setAccessible(true);
            activityThread = ctor.newInstance();

            Field f = activityThreadClass.getDeclaredField("sCurrentActivityThread");
            f.setAccessible(true);
            f.set(null, activityThread);

            Field sys = activityThreadClass.getDeclaredField("mSystemThread");
            sys.setAccessible(true);
            sys.setBoolean(activityThread, true);
        } catch (Throwable t) {
            Log.e("Could not create fake ActivityThread", t);
            return;
        }

        if (Build.VERSION.SDK_INT >= 31) {
            // Must be done before fillAppContext() (needed to get a valid system context on some devices).
            fillConfigurationController();
        }
        if (!Build.BRAND.equalsIgnoreCase("ONYX")) {
            fillAppInfo();
        }
        fillAppContext();
    }

    private static void fillAppInfo() {
        try {
            Class<?> appBindDataClass = Class.forName("android.app.ActivityThread$AppBindData");
            Constructor<?> ctor = appBindDataClass.getDeclaredConstructor();
            ctor.setAccessible(true);
            Object appBindData = ctor.newInstance();

            ApplicationInfo applicationInfo = new ApplicationInfo();
            applicationInfo.packageName = FakeContext.PACKAGE_NAME;

            Field appInfoField = appBindDataClass.getDeclaredField("appInfo");
            appInfoField.setAccessible(true);
            appInfoField.set(appBindData, applicationInfo);

            Field bound = activityThreadClass.getDeclaredField("mBoundApplication");
            bound.setAccessible(true);
            bound.set(activityThread, appBindData);
        } catch (Throwable t) {
            Log.d("Could not fill app info: " + t);
        }
    }

    private static void fillAppContext() {
        try {
            Application app = Instrumentation.newApplication(Application.class, FakeContext.get());
            Field f = activityThreadClass.getDeclaredField("mInitialApplication");
            f.setAccessible(true);
            f.set(activityThread, app);
        } catch (Throwable t) {
            Log.d("Could not fill app context: " + t);
        }
    }

    private static void fillConfigurationController() {
        try {
            Class<?> ccClass = Class.forName("android.app.ConfigurationController");
            Class<?> atiClass = Class.forName("android.app.ActivityThreadInternal");
            Constructor<?> ctor = ccClass.getDeclaredConstructor(atiClass);
            ctor.setAccessible(true);
            Object cc = ctor.newInstance(activityThread);
            Field f = activityThreadClass.getDeclaredField("mConfigurationController");
            f.setAccessible(true);
            f.set(activityThread, cc);
        } catch (Throwable t) {
            Log.d("Could not fill configuration controller: " + t);
        }
    }

    static Context getSystemContext() {
        try {
            if (activityThreadClass == null || activityThread == null) {
                return null;
            }
            Method m = activityThreadClass.getDeclaredMethod("getSystemContext");
            m.setAccessible(true);
            return (Context) m.invoke(activityThread);
        } catch (Throwable t) {
            Log.d("Could not get system context: " + t);
            return null;
        }
    }
}
