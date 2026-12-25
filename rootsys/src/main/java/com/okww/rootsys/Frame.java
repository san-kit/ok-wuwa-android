package com.okww.rootsys;

import java.nio.ByteBuffer;

/** Immutable snapshot of one captured frame. */
public final class Frame {
    /** Capture size. */
    public final int width;
    public final int height;
    /** Direct buffer, tightly packed RGBA_8888 (width*4 bytes per row), position 0, limit width*height*4. */
    public final ByteBuffer rgba;
    /** System.nanoTime() when the image arrived in the ImageReader listener. */
    public final long timestampNanos;
    /** Logical display size (current rotation) at capture time, for coordinate mapping. */
    public final int displayWidth;
    public final int displayHeight;

    public Frame(int width, int height, ByteBuffer rgba, long timestampNanos, int displayWidth, int displayHeight) {
        this.width = width;
        this.height = height;
        this.rgba = rgba;
        this.timestampNanos = timestampNanos;
        this.displayWidth = displayWidth;
        this.displayHeight = displayHeight;
    }

    /** Maps a capture-space x to logical display space. */
    public float toDisplayX(float x) {
        return x * displayWidth / width;
    }

    /** Maps a capture-space y to logical display space. */
    public float toDisplayY(float y) {
        return y * displayHeight / height;
    }

    @Override
    public String toString() {
        return "Frame{" + width + "x" + height + ", display=" + displayWidth + "x" + displayHeight + ", t=" + timestampNanos + "}";
    }
}
