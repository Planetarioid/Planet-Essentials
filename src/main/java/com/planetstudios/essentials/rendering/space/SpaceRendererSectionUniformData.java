package com.planetstudios.essentials.rendering.space;

import java.nio.ByteBuffer;
import java.nio.ByteOrder;

/**
 * Std140 payload for the Space Renderer per-section uniform block.
 *
 * <p>Terrain vertex positions are section-local, so this vec4 stores the
 * section's world-space origin minus the current camera position.</p>
 */
public final class SpaceRendererSectionUniformData {
    public static final int BYTE_SIZE = 16;

    private SpaceRendererSectionUniformData() {}

    /**
     * Encodes SectionOrigin as one std140 vec4 in native byte order.
     * The final component is reserved and set to zero.
     */
    public static ByteBuffer encode(int sectionX, int sectionY, int sectionZ,
            double cameraX, double cameraY, double cameraZ) {
        ByteBuffer buffer = ByteBuffer.allocateDirect(BYTE_SIZE).order(ByteOrder.nativeOrder());
        write(buffer, 0, sectionX, sectionY, sectionZ, cameraX, cameraY, cameraZ);
        buffer.position(BYTE_SIZE);
        return buffer.flip();
    }

    /** Writes the vec4 directly into an existing mapped buffer at the supplied byte offset. */
    public static void write(ByteBuffer destination, int offset,
            int sectionX, int sectionY, int sectionZ,
            double cameraX, double cameraY, double cameraZ) {
        if (destination == null) throw new NullPointerException("destination");
        if (offset < 0 || offset > destination.limit() - BYTE_SIZE) {
            throw new IndexOutOfBoundsException("Section uniform write exceeds the mapped buffer");
        }
        if (!Double.isFinite(cameraX) || !Double.isFinite(cameraY) || !Double.isFinite(cameraZ)) {
            throw new IllegalArgumentException("Camera coordinates must be finite");
        }

        float originX = toFiniteFloat((double) sectionX * 16.0 - cameraX);
        float originY = toFiniteFloat((double) sectionY * 16.0 - cameraY);
        float originZ = toFiniteFloat((double) sectionZ * 16.0 - cameraZ);

        ByteBuffer target = destination.duplicate().order(ByteOrder.nativeOrder());
        target.position(offset);
        target.putFloat(originX);
        target.putFloat(originY);
        target.putFloat(originZ);
        target.putFloat(0.0f);
    }

    private static float toFiniteFloat(double value) {
        float converted = (float) value;
        if (!Float.isFinite(converted)) {
            throw new IllegalArgumentException("Section origin exceeds the supported float coordinate range");
        }
        return converted;
    }
}
