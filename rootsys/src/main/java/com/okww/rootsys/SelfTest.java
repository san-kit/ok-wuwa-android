package com.okww.rootsys;

import android.graphics.Bitmap;

import java.io.BufferedOutputStream;
import java.io.FileOutputStream;
import java.io.OutputStream;
import java.nio.ByteBuffer;

/**
 * On-device smoke test:
 * {@code CLASSPATH=rootsys-test.jar app_process /system/bin com.okww.rootsys.SelfTest [out.png] [--tap]}
 */
public final class SelfTest {

    private SelfTest() {}

    public static void main(String[] args) {
        int rc = 0;
        try {
            rc = run(args);
        } catch (Throwable t) {
            Log.e("SelfTest crashed", t);
            t.printStackTrace();
            rc = 1;
        }
        System.exit(rc);
    }

    private static int run(String[] args) throws Exception {
        String out = "/data/local/tmp/okww_selftest.png";
        boolean tap = false;
        int shortSide = 1080;
        for (String a : args) {
            if ("--tap".equals(a)) {
                tap = true;
            } else if (a.startsWith("--short=")) {
                shortSide = Integer.parseInt(a.substring(8));
            } else if ("-v".equals(a)) {
                Log.verbose = true;
            } else if (!a.startsWith("--")) {
                out = a;
            }
        }
        long t0 = System.nanoTime();
        RootSys.init();
        Log.i("uid=" + android.os.Process.myUid() + " sdk=" + android.os.Build.VERSION.SDK_INT + " init " + ms(System.nanoTime() - t0) + " ms");
        DisplayGeometry g = RootSys.mainDisplay();
        Log.i("mainDisplay: " + g);

        Frame saved = null;
        try (ScreenCapture cap = new ScreenCapture(shortSide)) {
            long ts = System.nanoTime();
            cap.start();
            Log.i("capture started in " + ms(System.nanoTime() - ts) + " ms: " + cap.getCaptureWidth() + "x" + cap.getCaptureHeight()
                    + " via " + cap.getMethod());
            Frame first = cap.awaitFrame(0, 3000);
            Log.i("first frame after " + ms(System.nanoTime() - ts) + " ms: " + first);

            long end = System.nanoTime() + 3_000_000_000L;
            long last = first != null ? first.timestampNanos : 0;
            int distinct = 0;
            long totalWait = 0;
            long totalAge = 0;
            long totalCopyOnly = 0;
            long startCount = cap.getFrameCount();
            long loopStart = System.nanoTime();
            while (System.nanoTime() < end) {
                long a = System.nanoTime();
                Frame f = cap.awaitFrame(last, 500);
                long b = System.nanoTime();
                if (f == null) {
                    Log.w("awaitFrame timed out (static screen?)");
                    continue;
                }
                distinct++;
                totalWait += b - a;
                // copy time ~= time after the frame arrived (if we were already waiting) - this is "delivery latency"
                totalAge += b - f.timestampNanos;
                totalCopyOnly += cap.getLastCopyNanos();
                last = f.timestampNanos;
                saved = f;
            }
            double secs = (System.nanoTime() - loopStart) / 1e9;
            long received = cap.getFrameCount() - startCount;
            Log.i(String.format("capture %dx%d: %d distinct frames via awaitFrame in %.2f s (%.1f fps), %d images received by reader (%.1f fps)",
                    cap.getCaptureWidth(), cap.getCaptureHeight(), distinct, secs, distinct / secs, received, received / secs));
            if (distinct > 0) {
                Log.i(String.format("awaitFrame avg call latency %.2f ms, avg frame age at return (incl. copy) %.2f ms, avg copy %.2f ms (rowStride %d)",
                        totalWait / 1e6 / distinct, totalAge / 1e6 / distinct, totalCopyOnly / 1e6 / distinct, cap.getLastRowStride()));
            }
            // copy cost on its own
            if (saved != null) {
                long c0 = System.nanoTime();
                int n = 0;
                for (int i = 0; i < 10; i++) {
                    if (cap.latest() != null) {
                        n++;
                    }
                }
                if (n > 0) {
                    Log.i(String.format("latest() copy cost %.2f ms per frame", (System.nanoTime() - c0) / 1e6 / n));
                }
            }
            if (saved == null) {
                saved = first;
            }
        }

        if (saved != null) {
            save(saved, out);
        } else {
            Log.e("no frame captured");
        }

        if (tap) {
            tapTest(g);
        }
        Log.i("done");
        return saved != null ? 0 : 2;
    }

    private static void tapTest(DisplayGeometry g) throws InterruptedException {
        InputInjector inj = new InputInjector();
        float cx = g.width / 2f;
        float cy = g.height / 2f;
        boolean d = inj.down(0, cx, cy);
        Thread.sleep(60);
        boolean u = inj.up(0);
        Log.i("tap center (" + cx + "," + cy + "): down=" + d + " up=" + u);

        Thread.sleep(300);
        float x0 = g.width * 0.10f;
        float x1 = g.width * 0.90f;
        float y = g.height * 0.50f;
        boolean r0 = inj.down(0, x0, y);
        Thread.sleep(50);
        boolean m0 = inj.move(0, x0 + 5, y);
        Thread.sleep(50);
        boolean r1 = inj.down(1, x1, y);
        int[] active = inj.activePointers();
        Thread.sleep(60);
        boolean r2 = inj.up(1);
        Thread.sleep(50);
        boolean r3 = inj.up(0);
        Log.i("2-finger: p0 down=" + r0 + " p0 move=" + m0 + " p1 down=" + r1 + " (active=" + java.util.Arrays.toString(active) + ") p1 up=" + r2
                + " p0 up=" + r3 + " remaining=" + inj.activePointers().length);
    }

    private static void save(Frame f, String path) {
        ByteBuffer buf = f.rgba.duplicate();
        // Force opaque alpha for the saved image (some compositions leave alpha != 255)
        int alphaNonOpaque = 0;
        for (int i = 3; i < buf.limit(); i += 4 * 97) {
            if ((buf.get(i) & 0xff) != 0xff) {
                alphaNonOpaque++;
            }
        }
        if (alphaNonOpaque > 0) {
            Log.i("note: " + alphaNonOpaque + " sampled pixels have alpha != 255");
        }
        int center = ((f.height / 2) * f.width + f.width / 2) * 4;
        Log.i(String.format("center pixel RGBA = %d,%d,%d,%d", buf.get(center) & 0xff, buf.get(center + 1) & 0xff, buf.get(center + 2) & 0xff,
                buf.get(center + 3) & 0xff));
        try {
            Bitmap bmp = Bitmap.createBitmap(f.width, f.height, Bitmap.Config.ARGB_8888);
            buf.position(0);
            bmp.copyPixelsFromBuffer(buf);
            bmp.setHasAlpha(false);
            try (OutputStream os = new BufferedOutputStream(new FileOutputStream(path))) {
                if (!bmp.compress(Bitmap.CompressFormat.PNG, 100, os)) {
                    throw new IllegalStateException("compress returned false");
                }
            }
            bmp.recycle();
            Log.i("saved PNG " + path);
            return;
        } catch (Throwable t) {
            Log.w("PNG save failed (" + t + "), writing PPM");
        }
        String ppm = path.endsWith(".png") ? path.substring(0, path.length() - 4) + ".ppm" : path + ".ppm";
        try (OutputStream os = new BufferedOutputStream(new FileOutputStream(ppm), 1 << 16)) {
            os.write(("P6\n" + f.width + " " + f.height + "\n255\n").getBytes());
            ByteBuffer b = f.rgba.duplicate();
            byte[] row = new byte[f.width * 4];
            byte[] rgb = new byte[f.width * 3];
            for (int y = 0; y < f.height; y++) {
                b.get(row);
                for (int x = 0; x < f.width; x++) {
                    rgb[x * 3] = row[x * 4];
                    rgb[x * 3 + 1] = row[x * 4 + 1];
                    rgb[x * 3 + 2] = row[x * 4 + 2];
                }
                os.write(rgb);
            }
            Log.i("saved PPM " + ppm);
        } catch (Throwable t) {
            Log.e("PPM save failed", t);
        }
    }

    private static long ms(long nanos) {
        return nanos / 1_000_000;
    }
}
