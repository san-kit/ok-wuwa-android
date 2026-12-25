/*
 * Portions adapted from scrcpy (https://github.com/Genymobile/scrcpy),
 * Copyright (C) 2018 Genymobile, Copyright (C) 2018-2025 Romain Vimont,
 * licensed under the Apache License, Version 2.0 (http://www.apache.org/licenses/LICENSE-2.0).
 * Modified for ok-wuwa-android (wrappers/InputManager.java, control/Controller.java, control/PointersState.java, device/Device.java).
 */
package com.okww.rootsys;

import android.content.Context;
import android.os.SystemClock;
import android.view.InputDevice;
import android.view.InputEvent;
import android.view.KeyCharacterMap;
import android.view.KeyEvent;
import android.view.MotionEvent;

import java.lang.reflect.InvocationTargetException;
import java.lang.reflect.Method;
import java.util.ArrayList;
import java.util.List;

/**
 * Multi-touch and key injection into display 0 through the hidden {@code InputManager.injectInputEvent}.
 * Coordinates are in LOGICAL display space of the current rotation.
 */
public final class InputInjector {

    public static final int MAX_POINTERS = 10;

    // android.hardware.input.InputManager.INJECT_INPUT_EVENT_MODE_*
    private static final int INJECT_MODE_ASYNC = 0;
    private static final int DEFAULT_DEVICE_ID = 0;

    private static final class Pointer {
        final int id;      // caller's pointer id
        final int localId; // MotionEvent pointer id (lowest free)
        float x;
        float y;

        Pointer(int id, int localId) {
            this.id = id;
            this.localId = localId;
        }
    }

    private final int displayId;
    private final Object inputManager;
    private final Method injectMethod;
    private Method setDisplayIdMethod;

    private final List<Pointer> pointers = new ArrayList<>(); // stable order (insertion)
    private final MotionEvent.PointerProperties[] props = new MotionEvent.PointerProperties[MAX_POINTERS];
    private final MotionEvent.PointerCoords[] coords = new MotionEvent.PointerCoords[MAX_POINTERS];
    private long downTime;
    private long lastPermissionLog;

    /** Injector for display 0. */
    public InputInjector() {
        RootSys.init();
        this.displayId = 0;
        Object im = null;
        try {
            im = FakeContext.get().getSystemService(Context.INPUT_SERVICE);
        } catch (Throwable t) {
            Log.w("getSystemService(input) failed: " + t);
        }
        if (im == null) {
            try {
                Method gi = android.hardware.input.InputManager.class.getDeclaredMethod("getInstance");
                gi.setAccessible(true);
                im = gi.invoke(null);
            } catch (Throwable t) {
                Log.e("InputManager.getInstance failed", t);
            }
        }
        if (im == null) {
            throw new IllegalStateException("no InputManager");
        }
        inputManager = im;
        try {
            injectMethod = android.hardware.input.InputManager.class.getMethod("injectInputEvent", InputEvent.class, int.class);
        } catch (NoSuchMethodException e) {
            throw new IllegalStateException("InputManager.injectInputEvent not found", e);
        }
        try {
            setDisplayIdMethod = InputEvent.class.getMethod("setDisplayId", int.class);
        } catch (NoSuchMethodException e) {
            Log.w("InputEvent.setDisplayId not found: " + e);
        }
        for (int i = 0; i < MAX_POINTERS; i++) {
            MotionEvent.PointerProperties p = new MotionEvent.PointerProperties();
            p.toolType = MotionEvent.TOOL_TYPE_FINGER;
            MotionEvent.PointerCoords c = new MotionEvent.PointerCoords();
            c.orientation = 0;
            c.pressure = 1f;
            c.size = 1f;
            props[i] = p;
            coords[i] = c;
        }
    }

    private boolean inject(InputEvent event) {
        if (setDisplayIdMethod != null) {
            try {
                setDisplayIdMethod.invoke(event, displayId);
            } catch (ReflectiveOperationException e) {
                Log.w("setDisplayId failed: " + e);
            }
        }
        try {
            return (boolean) injectMethod.invoke(inputManager, event, INJECT_MODE_ASYNC);
        } catch (InvocationTargetException e) {
            Throwable cause = e.getCause();
            if (cause instanceof SecurityException) {
                long now = System.currentTimeMillis();
                if (now - lastPermissionLog > 3000) {
                    Log.e("injectInputEvent denied: " + cause.getMessage());
                    lastPermissionLog = now;
                }
                return false;
            }
            Log.e("injectInputEvent failed", e);
            return false;
        } catch (ReflectiveOperationException e) {
            Log.e("injectInputEvent failed", e);
            return false;
        } finally {
            if (event instanceof MotionEvent) {
                ((MotionEvent) event).recycle();
            }
        }
    }

    private int indexOf(int pointerId) {
        for (int i = 0; i < pointers.size(); i++) {
            if (pointers.get(i).id == pointerId) {
                return i;
            }
        }
        return -1;
    }

    private int nextLocalId() {
        for (int l = 0; l < MAX_POINTERS; l++) {
            boolean used = false;
            for (Pointer p : pointers) {
                if (p.localId == l) {
                    used = true;
                    break;
                }
            }
            if (!used) {
                return l;
            }
        }
        return -1;
    }

    /** Fills props/coords from the pointer table; returns the count. */
    private int fill() {
        int n = pointers.size();
        for (int i = 0; i < n; i++) {
            Pointer p = pointers.get(i);
            props[i].id = p.localId;
            props[i].toolType = MotionEvent.TOOL_TYPE_FINGER;
            coords[i].x = p.x;
            coords[i].y = p.y;
            coords[i].pressure = 1f;
            coords[i].size = 1f;
        }
        return n;
    }

    private boolean injectMotion(int action, long now) {
        int n = fill();
        MotionEvent ev = MotionEvent.obtain(downTime, now, action, n, props, coords, 0, 0, 1f, 1f, DEFAULT_DEVICE_ID, 0,
                InputDevice.SOURCE_TOUCHSCREEN, 0);
        return inject(ev);
    }

    /** Puts a finger down. If the pointer is already down, this is a move. */
    public synchronized boolean down(int pointerId, float x, float y) {
        int idx = indexOf(pointerId);
        if (idx >= 0) {
            return move(pointerId, x, y);
        }
        if (pointers.size() >= MAX_POINTERS) {
            Log.w("too many pointers");
            return false;
        }
        Pointer p = new Pointer(pointerId, nextLocalId());
        p.x = x;
        p.y = y;
        pointers.add(p);
        idx = pointers.size() - 1;
        long now = SystemClock.uptimeMillis();
        int action;
        if (pointers.size() == 1) {
            downTime = now;
            action = MotionEvent.ACTION_DOWN;
        } else {
            action = MotionEvent.ACTION_POINTER_DOWN | (idx << MotionEvent.ACTION_POINTER_INDEX_SHIFT);
        }
        boolean ok = injectMotion(action, now);
        if (!ok && pointers.size() == 1) {
            // Nothing was delivered: forget the pointer so the state stays consistent
            pointers.remove(idx);
        }
        return ok;
    }

    /** Moves an active finger (ACTION_MOVE carrying all active pointers). */
    public synchronized boolean move(int pointerId, float x, float y) {
        int idx = indexOf(pointerId);
        if (idx < 0) {
            return false;
        }
        Pointer p = pointers.get(idx);
        p.x = x;
        p.y = y;
        return injectMotion(MotionEvent.ACTION_MOVE, SystemClock.uptimeMillis());
    }

    /** Lifts a finger (ACTION_POINTER_UP, or ACTION_UP for the last one). */
    public synchronized boolean up(int pointerId) {
        int idx = indexOf(pointerId);
        if (idx < 0) {
            return false;
        }
        int action = pointers.size() == 1 ? MotionEvent.ACTION_UP
                : MotionEvent.ACTION_POINTER_UP | (idx << MotionEvent.ACTION_POINTER_INDEX_SHIFT);
        boolean ok = injectMotion(action, SystemClock.uptimeMillis());
        pointers.remove(idx); // always forget it, even if injection failed
        return ok;
    }

    /** Lifts every active pointer with a single ACTION_CANCEL. */
    public synchronized void cancelAll() {
        if (pointers.isEmpty()) {
            return;
        }
        injectMotion(MotionEvent.ACTION_CANCEL, SystemClock.uptimeMillis());
        pointers.clear();
    }

    public boolean key(int keyCode, boolean down) {
        long now = SystemClock.uptimeMillis();
        KeyEvent ev = new KeyEvent(now, now, down ? KeyEvent.ACTION_DOWN : KeyEvent.ACTION_UP, keyCode, 0, 0,
                KeyCharacterMap.VIRTUAL_KEYBOARD, 0, 0, InputDevice.SOURCE_KEYBOARD);
        synchronized (this) {
            return inject(ev);
        }
    }

    private KeyCharacterMap charMap;

    /**
     * Types text as key events of the virtual keyboard (like scrcpy's text injection); the focused text field (e.g. the
     * game's input box above the soft keyboard) receives it. Characters without a key mapping are skipped.
     */
    public boolean text(String text) {
        if (charMap == null) {
            charMap = KeyCharacterMap.load(KeyCharacterMap.VIRTUAL_KEYBOARD);
        }
        boolean ok = true;
        for (int i = 0; i < text.length(); i++) {
            KeyEvent[] events = charMap.getEvents(new char[]{text.charAt(i)});
            if (events == null) {
                Log.w("no key mapping for character " + (int) text.charAt(i));
                ok = false;
                continue;
            }
            synchronized (this) {
                for (KeyEvent e : events) {
                    ok &= inject(KeyEvent.changeTimeRepeat(e, SystemClock.uptimeMillis(), 0));
                }
            }
        }
        return ok;
    }

    public boolean keyPress(int keyCode) {
        return key(keyCode, true) & key(keyCode, false);
    }

    /** Caller pointer ids currently down, in pointer-index order. */
    public synchronized int[] activePointers() {
        int[] r = new int[pointers.size()];
        for (int i = 0; i < r.length; i++) {
            r[i] = pointers.get(i).id;
        }
        return r;
    }
}
