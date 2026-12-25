/*
 * Portions adapted from scrcpy (https://github.com/Genymobile/scrcpy),
 * Copyright (C) 2018 Genymobile, Copyright (C) 2018-2025 Romain Vimont,
 * licensed under the Apache License, Version 2.0 (http://www.apache.org/licenses/LICENSE-2.0).
 * Modified for ok-wuwa-android (video/ScreenCapture.java: virtual display / SurfaceControl mirroring, display monitoring).
 */
package com.okww.rootsys;

import android.graphics.PixelFormat;
import android.graphics.Rect;
import android.hardware.display.VirtualDisplay;
import android.media.Image;
import android.media.ImageReader;
import android.os.Handler;
import android.os.HandlerThread;
import android.os.IBinder;

import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;

/**
 * Continuously mirrors display 0 into an ImageReader (RGBA_8888) and hands out copies of the newest frame on demand.
 * <p>
 * Only the newest acquired {@link Image} is kept; it is copied into a fresh direct buffer when {@link #awaitFrame} or
 * {@link #latest} is called. When the display size/rotation changes, the mirror is recreated with the new oriented size.
 */
public final class ScreenCapture implements AutoCloseable {

    private static final int DISPLAY_ID = 0;
    private static final long POLL_INTERVAL_MS = 500;
    private static final String VD_NAME = "okww-capture";

    private final int maxShortSide;
    private final Object lock = new Object();

    // Accessed only on the handler thread (except in close(), after the thread is stopped)
    private HandlerThread thread;
    private Handler handler;
    private ImageReader reader;
    private VirtualDisplay virtualDisplay;
    private IBinder scDisplay;
    private Object displayListener;
    private DisplayGeometry geometry;
    private boolean useSurfaceControl;

    // Guarded by lock
    private Image latestImage;
    private long latestTimestamp;
    private int latestDisplayWidth;
    private int latestDisplayHeight;
    private long frameCount;
    private boolean closed;
    private boolean started;

    private volatile int captureWidth;
    private volatile int captureHeight;
    private volatile String method = "none";
    private volatile long lastCopyNanos;
    private volatile int lastRowStride;

    /**
     * @param maxShortSide target size of the SHORTER side of the capture (e.g. 1080 gives 2376x1080 for a 3168x1440 display;
     *                     aspect kept, even dims). Never upscales beyond the display size.
     */
    public ScreenCapture(int maxShortSide) {
        if (maxShortSide <= 0) {
            throw new IllegalArgumentException("maxShortSide must be > 0");
        }
        this.maxShortSide = maxShortSide;
    }

    /** Starts mirroring display 0 on a background HandlerThread. Blocks until the first setup attempt is done. */
    public void start() {
        synchronized (lock) {
            if (closed) {
                throw new IllegalStateException("closed");
            }
            if (started) {
                return;
            }
            started = true;
        }
        RootSys.init();
        thread = new HandlerThread("okww-capture");
        thread.start();
        handler = new Handler(thread.getLooper());
        final CountDownLatch ready = new CountDownLatch(1);
        final RuntimeException[] error = new RuntimeException[1];
        handler.post(() -> {
            try {
                DisplayGeometry g = RootSys.mainDisplay();
                if (g == null) {
                    throw new IllegalStateException("cannot read geometry of display 0");
                }
                setup(g);
                displayListener = Displays.registerDisplayListener(id -> {
                    if (id == DISPLAY_ID) {
                        checkGeometry();
                    }
                }, handler);
                handler.postDelayed(pollRunnable, POLL_INTERVAL_MS);
            } catch (RuntimeException e) {
                error[0] = e;
            } finally {
                ready.countDown();
            }
        });
        try {
            if (!ready.await(10, TimeUnit.SECONDS)) {
                Log.w("capture setup still pending after 10 s");
            }
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        }
        if (error[0] != null) {
            close();
            throw error[0];
        }
    }

    private final Runnable pollRunnable = new Runnable() {
        @Override
        public void run() {
            checkGeometry();
            Handler h = handler;
            if (h != null) {
                h.postDelayed(this, POLL_INTERVAL_MS);
            }
        }
    };

    /** Handler thread: recreates the mirror if the oriented display size changed. */
    private void checkGeometry() {
        synchronized (lock) {
            if (closed) {
                return;
            }
        }
        DisplayGeometry g = RootSys.mainDisplay();
        if (g == null || g.sameOrientationAs(geometry)) {
            return;
        }
        Log.i("display changed: " + geometry + " -> " + g + ", recreating capture");
        try {
            setup(g);
        } catch (RuntimeException e) {
            Log.e("could not recreate capture", e);
        }
    }

    static int[] computeCaptureSize(int dw, int dh, int maxShortSide) {
        int shortSide = Math.min(dw, dh);
        double scale = shortSide > maxShortSide ? (double) maxShortSide / shortSide : 1.0;
        int w = (int) Math.round(dw * scale) & ~1;
        int h = (int) Math.round(dh * scale) & ~1;
        if (w > dw) {
            w = dw & ~1;
        }
        if (h > dh) {
            h = dh & ~1;
        }
        return new int[] {Math.max(2, w), Math.max(2, h)};
    }

    /** Handler thread: (re)creates ImageReader + mirror for the given geometry. */
    private void setup(DisplayGeometry g) {
        releaseMirror();
        int[] size = computeCaptureSize(g.width, g.height, maxShortSide);
        int w = size[0];
        int h = size[1];
        geometry = g;

        final ImageReader r = ImageReader.newInstance(w, h, PixelFormat.RGBA_8888, 3);
        r.setOnImageAvailableListener(ir -> onImageAvailable(ir), handler);
        reader = r;
        captureWidth = w;
        captureHeight = h;

        Exception dmError = null;
        if (!useSurfaceControl) {
            try {
                virtualDisplay = Displays.createMirrorVirtualDisplay(VD_NAME, w, h, DISPLAY_ID, r.getSurface());
                method = "DisplayManager.createVirtualDisplay";
            } catch (Exception e) {
                dmError = e;
                Log.e("DisplayManager.createVirtualDisplay failed; available overloads:", e);
                Displays.dumpCreateVirtualDisplaySignatures();
            }
        }
        if (virtualDisplay == null) {
            try {
                scDisplay = Displays.SC.createDisplay(VD_NAME);
                int layerStack = g.layerStack >= 0 ? g.layerStack : 0;
                Displays.SC.configure(scDisplay, r.getSurface(), new Rect(0, 0, g.width, g.height), new Rect(0, 0, w, h), layerStack);
                useSurfaceControl = true;
                method = "SurfaceControl.createDisplay";
            } catch (Exception e) {
                Log.e("SurfaceControl display failed", e);
                if (scDisplay != null) {
                    Displays.SC.destroyDisplay(scDisplay);
                    scDisplay = null;
                }
                r.close();
                reader = null;
                RuntimeException ex = new IllegalStateException("could not mirror display 0 (DisplayManager: " + dmError + ", SurfaceControl: " + e + ")");
                throw ex;
            }
        }
        Log.i("capture " + w + "x" + h + " of display " + g.width + "x" + g.height + " rot=" + g.rotation + " via " + method);
    }

    /** Handler thread: releases mirror + reader and drops the held image. */
    private void releaseMirror() {
        if (virtualDisplay != null) {
            try {
                virtualDisplay.release();
            } catch (Throwable t) {
                Log.w("VirtualDisplay.release failed: " + t);
            }
            virtualDisplay = null;
        }
        if (scDisplay != null) {
            Displays.SC.destroyDisplay(scDisplay);
            scDisplay = null;
        }
        synchronized (lock) {
            if (latestImage != null) {
                latestImage.close();
                latestImage = null;
            }
        }
        if (reader != null) {
            reader.setOnImageAvailableListener(null, null);
            reader.close();
            reader = null;
        }
    }

    /** Handler thread. */
    private void onImageAvailable(ImageReader ir) {
        if (ir != reader) {
            return; // stale reader
        }
        Image img;
        try {
            img = ir.acquireLatestImage();
        } catch (IllegalStateException e) {
            // Too many images acquired: drop ours and retry once
            synchronized (lock) {
                if (latestImage != null) {
                    latestImage.close();
                    latestImage = null;
                }
            }
            try {
                img = ir.acquireLatestImage();
            } catch (IllegalStateException e2) {
                Log.w("acquireLatestImage failed: " + e2);
                return;
            }
        }
        if (img == null) {
            return;
        }
        long now = System.nanoTime();
        try {
            // Lock the buffer now (planes are created lazily and the lock/cache sync is costly), so that
            // awaitFrame() only has to copy.
            img.getPlanes();
        } catch (Throwable t) {
            Log.w("getPlanes failed: " + t);
            img.close();
            return;
        }
        DisplayGeometry g = geometry;
        synchronized (lock) {
            if (closed) {
                img.close();
                return;
            }
            if (latestImage != null) {
                latestImage.close();
            }
            latestImage = img;
            latestTimestamp = now;
            latestDisplayWidth = g.width;
            latestDisplayHeight = g.height;
            frameCount++;
            lock.notifyAll();
        }
    }

    /** Must hold lock. */
    private Frame copyLatestLocked() {
        Image img = latestImage;
        if (img == null) {
            return null;
        }
        int w = img.getWidth();
        int h = img.getHeight();
        Image.Plane plane = img.getPlanes()[0];
        ByteBuffer src = plane.getBuffer().duplicate();
        int rowStride = plane.getRowStride();
        int pixelStride = plane.getPixelStride();
        int rowBytes = w * 4;
        long c0 = System.nanoTime();
        lastRowStride = rowStride;
        ByteBuffer dst = ByteBuffer.allocateDirect(rowBytes * h).order(ByteOrder.nativeOrder());
        if (pixelStride != 4) {
            Log.w("unexpected pixelStride " + pixelStride);
        }
        if (rowStride == rowBytes) {
            src.position(0);
            src.limit(rowBytes * h);
            dst.put(src);
        } else {
            for (int y = 0; y < h; y++) {
                int off = y * rowStride;
                src.limit(off + rowBytes);
                src.position(off);
                dst.put(src);
            }
        }
        dst.clear();
        lastCopyNanos = System.nanoTime() - c0;
        return new Frame(w, h, dst, latestTimestamp, latestDisplayWidth, latestDisplayHeight);
    }

    /** Zero-copy access to the newest image plane (RGBA_8888, padded rows) while the capture lock is held. */
    public interface PlaneReader<T> {
        T read(ByteBuffer plane, int width, int height, int rowStride, long timestampNanos, int displayWidth, int displayHeight);
    }

    /**
     * Waits (up to timeoutMs) for an image newer than afterNanos (pass 0 for "whatever is latest") and hands its plane to
     * [reader] without copying. The buffer is only valid inside the callback. Returns null on timeout/close.
     */
    public <T> T awaitAndRead(long afterNanos, long timeoutMs, PlaneReader<T> reader) {
        long deadline = System.nanoTime() + TimeUnit.MILLISECONDS.toNanos(Math.max(0, timeoutMs));
        synchronized (lock) {
            while (!closed && (latestImage == null || latestTimestamp <= afterNanos)) {
                long remainingMs = TimeUnit.NANOSECONDS.toMillis(deadline - System.nanoTime());
                if (remainingMs <= 0) {
                    return null;
                }
                try {
                    lock.wait(remainingMs);
                } catch (InterruptedException e) {
                    Thread.currentThread().interrupt();
                    return null;
                }
            }
            if (closed || latestImage == null) {
                return null;
            }
            Image img = latestImage;
            Image.Plane plane = img.getPlanes()[0];
            ByteBuffer buf = plane.getBuffer().duplicate();
            buf.clear();
            lastRowStride = plane.getRowStride();
            long c0 = System.nanoTime();
            T r = reader.read(buf, img.getWidth(), img.getHeight(), plane.getRowStride(), latestTimestamp, latestDisplayWidth, latestDisplayHeight);
            lastCopyNanos = System.nanoTime() - c0;
            return r;
        }
    }

    /** Returns a copy of the newest frame whose timestamp is &gt; afterNanos, waiting up to timeoutMs; null on timeout/close. */
    public Frame awaitFrame(long afterNanos, long timeoutMs) {
        long deadline = System.nanoTime() + TimeUnit.MILLISECONDS.toNanos(Math.max(0, timeoutMs));
        synchronized (lock) {
            while (!closed && (latestImage == null || latestTimestamp <= afterNanos)) {
                long remainingMs = TimeUnit.NANOSECONDS.toMillis(deadline - System.nanoTime());
                if (remainingMs <= 0) {
                    return null;
                }
                try {
                    lock.wait(remainingMs);
                } catch (InterruptedException e) {
                    Thread.currentThread().interrupt();
                    return null;
                }
            }
            if (closed) {
                return null;
            }
            return copyLatestLocked();
        }
    }

    /** Copy of the newest frame, or null if none yet. */
    public Frame latest() {
        synchronized (lock) {
            if (closed) {
                return null;
            }
            return copyLatestLocked();
        }
    }

    public int getCaptureWidth() {
        return captureWidth;
    }

    public int getCaptureHeight() {
        return captureHeight;
    }

    /** Number of images received so far (diagnostics). */
    public long getFrameCount() {
        synchronized (lock) {
            return frameCount;
        }
    }

    /** Duration of the last frame copy in awaitFrame()/latest(), in ns (diagnostics). */
    public long getLastCopyNanos() {
        return lastCopyNanos;
    }

    /** Row stride (bytes) of the last copied image (diagnostics). */
    public int getLastRowStride() {
        return lastRowStride;
    }

    /** Mirroring method in use (diagnostics). */
    public String getMethod() {
        return method;
    }

    @Override
    public void close() {
        synchronized (lock) {
            if (closed) {
                return;
            }
            closed = true;
            lock.notifyAll();
        }
        final Handler h = handler;
        final HandlerThread t = thread;
        if (h != null && t != null) {
            final CountDownLatch done = new CountDownLatch(1);
            h.removeCallbacks(pollRunnable);
            boolean posted = h.post(() -> {
                try {
                    Displays.unregisterDisplayListener(displayListener);
                    displayListener = null;
                    releaseMirror();
                } finally {
                    done.countDown();
                }
            });
            if (posted) {
                try {
                    done.await(3, TimeUnit.SECONDS);
                } catch (InterruptedException e) {
                    Thread.currentThread().interrupt();
                }
            }
            t.quitSafely();
        }
        handler = null;
        thread = null;
    }
}
