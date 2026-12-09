# Space Renderer runtime validation

This document is the manual test plan for the first live Space Renderer takeover and Prism fullscreen effects. It is deliberately separate from the automated CI suite: unit tests and a successful JAR build do not prove that a graphics driver renders the scene correctly.

## Build under test

- Minecraft Java: 1.21.11
- Java: 21
- Fabric Loader: the project's supported 0.20.x line
- Fabric API: 0.141.6+1.21.11
- Planet Essentials: 0.1.0-alpha.1
- Test artifact: the JAR produced by the successful GitHub Actions run for the exact commit being tested
- Companion mods: none for the first pass

Use a separate launcher profile and a disposable test world. Back up any world before testing. Do not use a valuable survival world or a public competitive server.

## Stage 0: vanilla baseline

1. Install the exact build artifact with Fabric API.
2. Do not add shaders, resource packs, or other mods.
3. Launch without the experimental JVM property.
4. Confirm the client reaches the title screen and can enter and leave a new world.
5. Record the GPU model, driver version, operating system, display resolution, render distance, simulation distance, and baseline frame-time/FPS measurements.
6. Close the client normally and relaunch once to check for shutdown/restart problems.

The experimental replacement must remain disabled in this stage. Without the property, vanilla terrain rendering remains authoritative.

## Stage 1: enable the experimental path

Add this JVM argument to the isolated profile only:

```text
-Dplanetessentials.spaceRenderer.experimentalReplacement=true
```

Do not change any other setting between the baseline and experimental run. Enter the disposable world and inspect the scene before moving far from spawn. If terrain is missing, corrupted, flickering, or the client crashes, exit and remove the JVM argument. The property is a developer-validation switch, not a recommended everyday setting.

## Stage 2: visual correctness

Use the same locations and camera positions for baseline and experimental comparisons. Check each item separately:

- [ ] Solid terrain and chunk boundaries.
- [ ] Cutout blocks: leaves, grass, flowers, fences, and other non-solid models.
- [ ] Translucent blocks: glass, stained glass, ice, and water.
- [ ] Water surface shape, shorelines, exposed sides, underwater view, and fluid overlays.
- [ ] Animated water/lava textures over time.
- [ ] Lighting across day/night transitions and block-light sources.
- [ ] Biome tint transitions for grass, foliage, and water.
- [ ] Fog at normal and distant view ranges.
- [ ] Different render distances and camera angles.
- [ ] Chunk load/unload while moving quickly and while teleporting.
- [ ] Resource reload, world exit/re-entry, and normal client shutdown.

### Anti-aliasing checks

The built-in FXAA option is independent of the Prism shader-pack toggle. It is off by default and can be enabled from the Prism/graphics settings screen.

- [ ] Compare the same block edges with FXAA off and on.
- [ ] Check fences, leaves, diagonal model edges, and distant geometry.
- [ ] Confirm pixel-art texture details remain acceptably crisp and are not excessively softened.
- [ ] Confirm the HUD, crosshair, menus, and text are not filtered by the world pass.
- [ ] Toggle FXAA while in a world and confirm the change takes effect without a resource reload.
- [ ] Check frame-time and GPU impact at the same resolution and camera position.

FXAA is a post-process approximation, not hardware MSAA. It smooths detected high-contrast edges in the world image and may soften some fine details. It does not add geometry samples or guarantee perfect anti-aliasing on every edge.

A visually correct spawn view is not sufficient. Test multiple chunk boundaries, vertical angles, and changing world states.

## Stage 3: stability and resource lifecycle

- [ ] Explore continuously long enough to trigger repeated section rebuilds and uploads.
- [ ] Move between dimensions, then return to the original dimension.
- [ ] Change resource packs and reload resources.
- [ ] Resize the window and change display mode if supported.
- [ ] Leave and re-enter worlds repeatedly.
- [ ] Close the client normally after a session with terrain loaded.
- [ ] Repeat after a graphics-device reset or driver recovery only if such a scenario occurs naturally; do not deliberately destabilize the machine to force one.

Watch logs for Space Renderer upload failures, stale section results, invalid draw plans, snapshot mismatches, and GPU resource cleanup warnings.

## Stage 4: performance comparison

Only benchmark after correctness and stability checks pass.

1. Use the same world, location, camera path, render distance, resolution, and graphics settings.
2. Warm up the world and shaders before recording.
3. Capture multiple runs for vanilla, experimental Space Renderer, and FXAA on/off.
4. Compare median and 1% low FPS, frame-time percentiles, stutter frequency, CPU usage, GPU usage, memory use, and chunk-loading behavior.
5. Report each run, not only the best result. A higher average FPS with worse frame-time spikes is not automatically an improvement.

Do not compare against a different world, different settings, or a different mod set.

## Stage 5: compatibility expansion

Only after the clean baseline passes:

1. Add one rendering or content mod at a time.
2. Record exact mod versions and repeat the visual/stability checks relevant to that mod.
3. Test resource packs separately from shader packs.
4. Keep unsupported or untested combinations marked Unknown.
5. Do not claim broad Fabric compatibility from one passing combination.

## Failure report

For every failure, capture:

- Exact Planet Essentials commit and artifact filename.
- Minecraft, Loader, Fabric API, Java, OS, GPU, and driver versions.
- Whether the experimental JVM property was enabled.
- Whether FXAA and Prism shader packs were enabled.
- Other mods, resource packs, and shaders.
- World/dimension and exact reproduction steps.
- Expected behavior and observed behavior.
- Relevant `latest.log` or crash report.
- Screenshot or short recording for visual defects.
- Whether removing the experimental property restores vanilla rendering.

Review logs before sharing. Remove usernames, local paths, world names, server addresses, and other private information.

## Acceptance criteria

The experimental path is not ready to become the default until all of the following are true:

- No missing or duplicated terrain across the supported native render groups.
- Correct solid, cutout, translucent, fluid, fog, lighting, tint, and animated-texture behavior.
- FXAA visibly improves edge quality without unacceptable texture softness or frame-time regression.
- No reproducible crashes, stale GPU resources, or unbounded upload/cache growth.
- Device replacement and shutdown paths behave correctly.
- Compatibility limits are documented from actual tests.
- Repeated A/B benchmarks show a meaningful improvement without unacceptable frame-time or memory regressions.

Until then, keep the experimental property opt-in and keep vanilla as the default renderer.
