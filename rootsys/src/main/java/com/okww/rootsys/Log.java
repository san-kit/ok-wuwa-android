package com.okww.rootsys;

/** Minimal logging to stdout/stderr with the "[rootsys]" prefix (works without logcat in app_process). */
final class Log {
    static volatile boolean verbose = System.getProperty("okww.rootsys.verbose") != null;

    private Log() {}

    static void i(String msg) {
        System.out.println("[rootsys] " + msg);
    }

    static void d(String msg) {
        if (verbose) {
            System.out.println("[rootsys] D " + msg);
        }
    }

    static void w(String msg) {
        System.err.println("[rootsys] W " + msg);
    }

    static void e(String msg) {
        System.err.println("[rootsys] E " + msg);
    }

    static void e(String msg, Throwable t) {
        System.err.println("[rootsys] E " + msg + ": " + t);
        Throwable c = t.getCause();
        int depth = 0;
        while (c != null && depth++ < 5) {
            System.err.println("[rootsys]   caused by: " + c);
            c = c.getCause();
        }
        if (verbose) {
            t.printStackTrace();
        }
    }
}
