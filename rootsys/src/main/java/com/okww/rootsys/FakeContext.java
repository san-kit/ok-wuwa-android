/*
 * Portions adapted from scrcpy (https://github.com/Genymobile/scrcpy),
 * Copyright (C) 2018 Genymobile, Copyright (C) 2018-2025 Romain Vimont,
 * licensed under the Apache License, Version 2.0 (http://www.apache.org/licenses/LICENSE-2.0).
 * Modified for ok-wuwa-android.
 */
package com.okww.rootsys;

import android.content.AttributionSource;
import android.content.Context;
import android.content.ContextWrapper;
import android.os.Build;

/** Context pretending to be com.android.shell. Adapted from scrcpy's FakeContext.java (content resolver part omitted). */
final class FakeContext extends ContextWrapper {

    static final String PACKAGE_NAME = "com.android.shell";
    private static final int SHELL_UID = 2000;

    private static FakeContext instance;

    static synchronized FakeContext get() {
        if (instance == null) {
            instance = new FakeContext();
        }
        return instance;
    }

    private FakeContext() {
        super(Workarounds.getSystemContext());
    }

    @Override
    public String getPackageName() {
        return PACKAGE_NAME;
    }

    @Override
    public String getOpPackageName() {
        return PACKAGE_NAME;
    }

    @Override
    public AttributionSource getAttributionSource() {
        if (Build.VERSION.SDK_INT >= 31) {
            AttributionSource.Builder builder = new AttributionSource.Builder(SHELL_UID);
            builder.setPackageName(PACKAGE_NAME);
            return builder.build();
        }
        return super.getAttributionSource();
    }

    @SuppressWarnings("unused")
    public int getDeviceId() {
        return 0;
    }

    @Override
    public Context getApplicationContext() {
        return this;
    }

    @Override
    public Context createPackageContext(String packageName, int flags) {
        return this;
    }
}
