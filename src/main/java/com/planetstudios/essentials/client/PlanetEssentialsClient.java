package com.planetstudios.essentials.client;

import com.planetstudios.essentials.EssentialsRuntime;
import com.planetstudios.essentials.PlanetEssentials;
import com.planetstudios.essentials.diagnostics.DiagnosticEventType;
import com.planetstudios.essentials.diagnostics.GpuTelemetrySampler;
import com.planetstudios.essentials.hud.HudWidgetRenderer;
import com.planetstudios.essentials.config.ServerProfileManager;
import com.planetstudios.essentials.rendering.ChunkSchedulingPolicy;
import com.planetstudios.essentials.rendering.space.SpaceRendererCaptureRuntime;
import com.planetstudios.essentials.rendering.space.SpaceRendererSectionUniformBufferRuntime;
import com.planetstudios.essentials.rendering.space.SpaceRendererTerrainPipelines;
import com.planetstudios.essentials.rendering.space.SpaceRendererVanillaPipelineCache;
import com.planetstudios.essentials.rendering.shaders.client.PrismFrameStageRegistry;
import com.planetstudios.essentials.rendering.shaders.client.PrismWorldPostProcessor;
import com.planetstudios.essentials.rendering.shaders.client.ShaderPackResourceReloadListener;
import com.planetstudios.essentials.rendering.shaders.client.ShaderPackRuntime;
import com.planetstudios.essentials.rendering.shaders.client.terrain.PrismTerrainChunkLifecycleEvents;
import com.planetstudios.essentials.textures.TextureAssetCatalog;
import com.planetstudios.essentials.textures.TextureDecodeLimits;
import com.planetstudios.essentials.textures.TextureDecodeService;
import com.planetstudios.essentials.textures.TexturePixelCache;
import com.planetstudios.essentials.textures.TextureResourceDecoder;
import com.planetstudios.essentials.textures.TextureGpuRegistrar;
import com.planetstudios.essentials.textures.TextureFallback;
import com.planetstudios.essentials.textures.TextureResourceReloadListener;
import net.fabricmc.api.ClientModInitializer;
import net.fabricmc.fabric.api.client.event.lifecycle.v1.ClientLifecycleEvents;
import net.fabricmc.fabric.api.client.networking.v1.ClientPlayConnectionEvents;
import net.fabricmc.fabric.api.client.event.lifecycle.v1.ClientTickEvents;
import com.mojang.blaze3d.platform.InputConstants;
import com.mojang.blaze3d.systems.RenderSystem;
import net.minecraft.client.KeyMapping;
import net.minecraft.client.Minecraft;
import net.minecraft.resources.Identifier;
import net.fabricmc.fabric.api.client.keybinding.v1.KeyBindingHelper;
import org.lwjgl.glfw.GLFW;

import java.util.concurrent.CompletableFuture;

public final class PlanetEssentialsClient implements ClientModInitializer {
    private static final long SLOW_TICK_THRESHOLD_NANOS = 50_000_000L;
    private static final TextureAssetCatalog TEXTURE_ASSETS = new TextureAssetCatalog();
    private static final TexturePixelCache TEXTURE_CACHE = new TexturePixelCache();
    private static final TextureDecodeService TEXTURE_DECODER =
            new TextureDecodeService(TextureDecodeLimits.DEFAULT, TEXTURE_CACHE);
    private static final KeyMapping.Category PLANET_KEY_CATEGORY = KeyMapping.Category.register(
            Identifier.fromNamespaceAndPath("planet_essentials", "client"));
    private static KeyMapping OPEN_PLANET_MENU;

    private static long tickStartedAtNanos;
    private static boolean performanceSamplingEnabledForCurrentTick;
    private static boolean eventCollectionEnabledForCurrentTick;

    @Override
    public void onInitializeClient() {
        EssentialsRuntime.initialize();
        // Register the experimental renderer's pipelines only when its
        // explicit JVM opt-in is active; the default client pays no pipeline
        // compilation cost for an unused terrain backend.
        if (SpaceRendererCaptureRuntime.isExperimentalRequested()) {
            try {
                SpaceRendererTerrainPipelines.initialize();
                SpaceRendererVanillaPipelineCache.initialize();
                SpaceRendererCaptureRuntime.markPipelinesInitialized();
            } catch (RuntimeException | LinkageError failure) {
                // A broken optional renderer must leave vanilla rendering in
                // control rather than preventing the client from starting.
                PlanetEssentials.LOGGER.error(
                        "Space Renderer pipeline initialization failed; experimental replacement is disabled",
                        failure);
            }
        }
        PrismTerrainChunkLifecycleEvents.registerFabricEvents();

        // Prism's built-in FXAA and optional shader-pack graph share the fullscreen executor.
        PrismFrameStageRegistry.registerFabricEvents();
        PrismWorldPostProcessor.register();
        ShaderPackResourceReloadListener.register();
        ShaderPackRuntime.reload(Minecraft.getInstance().getResourceManager());

        OPEN_PLANET_MENU = KeyBindingHelper.registerKeyBinding(new KeyMapping(
                "key.planet_essentials.open_menu", InputConstants.Type.KEYSYM,
                GLFW.GLFW_KEY_0, PLANET_KEY_CATEGORY));

        TextureResourceReloadListener.register(TEXTURE_ASSETS, TEXTURE_DECODER);

        ClientLifecycleEvents.CLIENT_STARTED.register(client -> record(DiagnosticEventType.CLIENT_STARTED));
        ClientLifecycleEvents.CLIENT_STOPPING.register(client -> {
            record(DiagnosticEventType.CLIENT_STOPPING);
            GpuTelemetrySampler.shutdown();
            PrismWorldPostProcessor.shutdown();
            ShaderPackRuntime.shutdown();
            SpaceRendererCaptureRuntime.shutdown();
            RenderSystem.queueFencedTask(SpaceRendererSectionUniformBufferRuntime::shutdown);
            TextureGpuRegistrar.shutdown(client);
            TEXTURE_ASSETS.clear();
            TEXTURE_DECODER.close();
        });
        ClientPlayConnectionEvents.JOIN.register((handler, sender, client) -> {
            EssentialsRuntime.sessionStatistics().start();
            HudWidgetRenderer.comboCounter().reset();
            ServerProfileManager.applyForCurrentServer(client);
            record(DiagnosticEventType.WORLD_JOINED);
        });
        ClientPlayConnectionEvents.DISCONNECT.register((handler, client) -> {
            EssentialsRuntime.sessionStatistics().stop();
            HudWidgetRenderer.comboCounter().reset();
            record(DiagnosticEventType.WORLD_LEFT);
        });

        ClientTickEvents.START_CLIENT_TICK.register(client -> {
            var config = EssentialsRuntime.config();
            boolean diagnosticsEnabled = config.diagnosticsEnabled;
            performanceSamplingEnabledForCurrentTick =
                    diagnosticsEnabled && config.performanceMonitoringEnabled;
            eventCollectionEnabledForCurrentTick =
                    diagnosticsEnabled && config.eventCollectionEnabled;
            tickStartedAtNanos = eventCollectionEnabledForCurrentTick ? System.nanoTime() : 0L;
        });

        ClientTickEvents.END_CLIENT_TICK.register(client -> {
            boolean planetMenuRequested = false;
            while (OPEN_PLANET_MENU.consumeClick()) planetMenuRequested = true;
            if (planetMenuRequested && client.screen == null
                    && client.player != null && client.level != null) {
                client.setScreen(new EssentialsScreen(null));
            }

            if (client.player != null && client.level != null) {
                ChunkSchedulingPolicy.updateLook(
                        client.player.getLookAngle().x,
                        client.player.getLookAngle().y,
                        client.player.getLookAngle().z);
                EssentialsRuntime.sessionStatistics().recordPlayerTick(
                        client.player.getX(), client.player.getY(), client.player.getZ());
            }

            if (performanceSamplingEnabledForCurrentTick && client.level != null) {
                EssentialsRuntime.performance().recordFps(Minecraft.getInstance().getFps(), currentServerLatencyMillis(client));
            }
            if (eventCollectionEnabledForCurrentTick && tickStartedAtNanos != 0L) {
                long elapsed = System.nanoTime() - tickStartedAtNanos;
                if (elapsed >= SLOW_TICK_THRESHOLD_NANOS) {
                    EssentialsRuntime.diagnosticEvents().record(
                            DiagnosticEventType.SLOW_CLIENT_TICK, elapsed / 1_000_000L);
                }
            }
            tickStartedAtNanos = 0L;
        });
    }

    public static TextureAssetCatalog.Snapshot textureAssetsSnapshot() { return TEXTURE_ASSETS.snapshot(); }

    public static CompletableFuture<com.planetstudios.essentials.textures.DecodedTexture> decodeTexture(
            Identifier resourceId) {
        return TextureResourceDecoder.decode(
                Minecraft.getInstance().getResourceManager(), resourceId, TEXTURE_DECODER);
    }

    public static CompletableFuture<Identifier> decodeAndRegisterTexture(Identifier resourceId) {
        return decodeTexture(resourceId).thenCompose(decoded ->
                TextureGpuRegistrar.register(Minecraft.getInstance(), resourceId, decoded));
    }

    public static CompletableFuture<Identifier> decodeAndRegisterTextureWithVanillaFallback(
            Identifier resourceId) {
        return TextureFallback.orElse(decodeAndRegisterTexture(resourceId), resourceId);
    }

    /** Returns server-reported latency for the local player, or -1 when unavailable. */
    private static int currentServerLatencyMillis(Minecraft client) {
        if (client.player == null || client.getConnection() == null) return -1;
        var playerInfo = client.getConnection().getPlayerInfo(client.player.getUUID());
        if (playerInfo == null) return -1;
        int latency = playerInfo.getLatency();
        return latency >= 0 && latency <= 60_000 ? latency : -1;
    }

    private static void record(DiagnosticEventType type) {
        var config = EssentialsRuntime.config();
        if (config.diagnosticsEnabled && config.eventCollectionEnabled) {
            EssentialsRuntime.diagnosticEvents().record(type);
        }
    }
}
