package com.okww.rootsys;

/** Logical geometry of a display in its current rotation. */
public final class DisplayGeometry {
    public final int width;
    public final int height;
    /** Surface.ROTATION_0..ROTATION_270 (0..3). */
    public final int rotation;
    public final int densityDpi;
    /** Layer stack of the display (SurfaceControl fallback, blur layers); -1 if unknown. */
    public final int layerStack;

    public DisplayGeometry(int width, int height, int rotation, int densityDpi) {
        this(width, height, rotation, densityDpi, -1);
    }

    DisplayGeometry(int width, int height, int rotation, int densityDpi, int layerStack) {
        this.width = width;
        this.height = height;
        this.rotation = rotation;
        this.densityDpi = densityDpi;
        this.layerStack = layerStack;
    }

    /** Same oriented size and rotation (density ignored). */
    public boolean sameOrientationAs(DisplayGeometry o) {
        return o != null && o.width == width && o.height == height && o.rotation == rotation;
    }

    @Override
    public boolean equals(Object obj) {
        if (!(obj instanceof DisplayGeometry)) {
            return false;
        }
        DisplayGeometry o = (DisplayGeometry) obj;
        return o.width == width && o.height == height && o.rotation == rotation && o.densityDpi == densityDpi;
    }

    @Override
    public int hashCode() {
        return ((width * 31 + height) * 31 + rotation) * 31 + densityDpi;
    }

    @Override
    public String toString() {
        return "DisplayGeometry{" + width + "x" + height + ", rotation=" + rotation + ", dpi=" + densityDpi
                + (layerStack >= 0 ? ", layerStack=" + layerStack : "") + "}";
    }
}
