# rootsys — screen capture + input injection from app_process

This is a plain-Java Android library (`com.okww.rootsys`). It is used by the engine process, which is started with
`app_process` as root (or as the shell user). The approach and parts of the code are adapted from
[scrcpy](https://github.com/Genymobile/scrcpy) (Apache-2.0). Adapted files carry an attribution header.

## How it works

- **`RootSys.init()`** prepares the main Looper if there isn't one. It then applies scrcpy's workarounds: a fake
  `ActivityThread` with `mSystemThread=true`, a `ConfigurationController`, `AppBindData` and an initial
  `Application`, plus a `FakeContext` that poses as `com.android.shell`.
- **`RootSys.mainDisplay()`** reads `DisplayManagerGlobal.getDisplayInfo(0)` through reflection (`logicalWidth/Height`
  already include rotation). If that fails, it parses `dumpsys display`.
- **`ScreenCapture`** calls the hidden static `DisplayManager.createVirtualDisplay(name, w, h, displayIdToMirror=0,
surface)`. That mirrors display 0 into an `ImageReader` (RGBA_8888, maxImages 3) on a `HandlerThread`. If the call
  fails, it falls back to `SurfaceControl.createDisplay` / `setDisplaySurface` / `setDisplayProjection` /
  `setDisplayLayerStack`.
  - The listener calls `acquireLatestImage()` and keeps only the newest `Image`, closing the previous one. It also locks
    the planes.
  - `awaitFrame()` and `latest()` copy the image into a new, tightly packed direct `ByteBuffer`. Images on this device
    have a padded `rowStride` (9728 bytes for a 2376-pixel row), and the copy removes the padding.
  - The capture size scales the shorter side to `maxShortSide`, never upscales, and rounds both sides to even numbers.
  - Display changes are picked up by a `DisplayListener` proxy and by polling `mainDisplay()` every 500 ms. When the
    oriented size or rotation changes, the virtual display and the `ImageReader` are recreated.
  - The mirror only produces frames while screen content changes. On a static screen, `awaitFrame` times out and
    `latest()` still returns the last frame.
- **`InputInjector`** calls `InputManager.injectInputEvent(event, ASYNC)` through reflection, as scrcpy does, after
  `InputEvent.setDisplayId(0)`.
  - It keeps a table of up to 10 pointers. Each pointer has a stable order and gets the lowest free MotionEvent
    pointer id.
  - Event sequence: the first finger sends `ACTION_DOWN`; later fingers send `ACTION_POINTER_DOWN|index<<8`. Every
    `ACTION_MOVE` carries all active pointers. Lifting sends `ACTION_POINTER_UP` (or `ACTION_UP` for the last finger).
    `cancelAll()` sends a single `ACTION_CANCEL`. One `downTime` covers the whole gesture.
  - Events use `SOURCE_TOUCHSCREEN`, `TOOL_TYPE_FINGER`, pressure 1 and size 1.
  - Key events use `SOURCE_KEYBOARD` and the `VIRTUAL_KEYBOARD` device.
  - Coordinates are logical display coordinates in the current rotation, e.g. 0..3168 × 0..1440 in landscape.

## Running SelfTest

```sh
./gradlew :rootsys:assembleDebug
unzip -o rootsys/build/outputs/aar/rootsys-debug.aar classes.jar -d /tmp/rs
$ANDROID_HOME/build-tools/37.0.0/d8 --min-api 30 --output /tmp/rs/dex /tmp/rs/classes.jar --lib $ANDROID_HOME/platforms/android-36/android.jar
(cd /tmp/rs/dex && zip ../rootsys-test.jar classes.dex)
adb push /tmp/rs/rootsys-test.jar /data/local/tmp/okww/rootsys-test.jar
adb shell "su -c 'CLASSPATH=/data/local/tmp/okww/rootsys-test.jar app_process /system/bin com.okww.rootsys.SelfTest /data/local/tmp/okww/selftest.png'"
# optional args: --tap (center tap + 2-finger test), --short=720 (capture short side), -v (verbose)
```

The PNG is written with `Bitmap.compress`, which works inside app_process. If it fails, the test writes a PPM instead.

## Measured results (OnePlus 12, Android 17 / SDK 37, game in landscape 3168x1440, rotation 1)

| capture size             | frames received | avg copy, fresh frame | frame age when `awaitFrame` returns |
| ------------------------ | --------------- | --------------------- | ----------------------------------- |
| 1584x720 (`--short=720`) | 30.2 fps        | 8.5 ms                | 9.9 ms                              |
| 2376x1080 (default)      | 30.1 fps        | 13–14 ms              | 15–16 ms                            |
| 3168x1440 (full size)    | 29.7 fps        | 20 ms                 | 23.8 ms                             |

- The frame rate matches the game's render rate, about 30 fps with the current game settings. The capture adds no
  frame-rate limit of its own.
- Time to first frame: about 100–140 ms after `start()`. `RootSys.init()` takes 35–330 ms.
- Copying a frame is limited by memory bandwidth: the first read of a fresh gralloc buffer is about twice as slow as a
  repeat copy. Moving the plane lock into the listener did not help. If latency matters, use a smaller `maxShortSide`.
- Injection was checked in the open world with a center tap and a 2-finger test. Every call returned true, the game
  state was unaffected, and the camera turned slightly, so the events reached the game.

## Android 17 findings / root vs shell

- The hidden `DisplayManager.createVirtualDisplay(String,int,int,int,Surface)` still exists and works on SDK 37. The
  SurfaceControl fallback was not needed and has not been exercised on this device. Since Android 14,
  `SurfaceControl.createDisplay` has largely moved out of the framework, so the fallback probably fails there.
- **Root (uid 0, `u:r:magisk:s0`) and shell (uid 2000, plain `adb shell`) both work**, for capture and for injection,
  with the same performance. Root is not strictly required for these two features.
- The game window is not FLAG_SECURE, so the mirror shows real content (not black).
- Not tested: changing rotation while capturing. The orientation could not be changed without interacting with the
  game. The recreate path is implemented but has not run on the device.
- With `ASYNC` injection, a `true` result means the event was queued, not that a window consumed it.
