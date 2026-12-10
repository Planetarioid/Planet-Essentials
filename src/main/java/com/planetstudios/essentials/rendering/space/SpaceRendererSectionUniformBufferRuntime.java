package com.planetstudios.essentials.rendering.space;

import com.mojang.blaze3d.systems.GpuDevice;
import com.mojang.blaze3d.systems.RenderSystem;

import java.util.Objects;

/**
 * Owns the device-bound section-uniform ring for the lifetime of the client GPU.
 *
 * <p>The ring is created lazily on the render thread, reused across terrain
 * groups, and recreated if Minecraft replaces its active GPU device. The draw
 * executor still owns beginFrame/endFrame for each submitted group.</p>
 */
public final class SpaceRendererSectionUniformBufferRuntime {
    private static GpuDevice ownerDevice;
    private static SpaceRendererSectionUniformBuffer buffer;

    private SpaceRendererSectionUniformBufferRuntime() {}

    /** Returns the persistent arena for the currently active Minecraft device. */
    public static SpaceRendererSectionUniformBuffer acquire() {
        RenderSystem.assertOnRenderThread();
        GpuDevice currentDevice = Objects.requireNonNull(
                RenderSystem.getDevice(), "Minecraft GPU device");
        if (buffer != null && ownerDevice != currentDevice) {
            closeOwnedBuffer();
        }
        if (buffer == null) {
            buffer = new SpaceRendererSectionUniformBuffer();
            ownerDevice = currentDevice;
        }
        return buffer;
    }

    /** True when a live arena belongs to the currently active device. */
    public static boolean isReadyForCurrentDevice() {
        RenderSystem.assertOnRenderThread();
        return buffer != null && ownerDevice == RenderSystem.getDevice();
    }

    /** Retires the arena during client shutdown, after queued GPU work. */
    public static void shutdown() {
        RenderSystem.assertOnRenderThread();
        closeOwnedBuffer();
    }

    private static void closeOwnedBuffer() {
        SpaceRendererSectionUniformBuffer retiring = buffer;
        if (retiring != null) {
            // Preserve the device-bound reference until close succeeds. If a
            // mapped frame is still active or the device rejects disposal,
            // acquire/shutdown can retry on the render thread.
            retiring.close();
        }
        buffer = null;
        ownerDevice = null;
    }
}
