# Space Renderer architecture

Space Renderer is Planet Studios' independent terrain renderer for Planet Essentials on Minecraft Java 1.21.11 and Fabric. It is an original implementation of a section-based terrain pipeline, not a Sodium fork and not yet a complete replacement for Minecraft's renderer.

## Implemented foundations

- Revision-safe, dimension-aware section identity and lifecycle management.
- Exact vanilla section-mesh capture before Minecraft transfers or closes the compiler buffers, preserving compiled block/fluid geometry, atlas UVs, tint, packed light, normals, and quad order.
- Bounded asynchronous CPU handoff, deferred build backlog, and GPU upload preparation for the copied terrain payloads; transient worker saturation no longer drops a completed section build, and live rendering no longer races reconstructed model/fluid meshes against the exact vanilla geometry.
- Conservative visibility traversal with safe frustum fallback.
- GPU mesh ownership/cache, bounded upload handoff, render-thread uploads, fenced retirement, and explicit cache invalidation when Minecraft replaces its GPU device.
- Immutable visible-frame capture, native render-group draw plans, material-aware batching, and camera-sorted translucent indices packed into one frame-owned GPU buffer rather than one allocation per draw.
- Native terrain shader pipelines, one mapped section-uniform upload phase per group, a frame-sequence-shared uniform ring with per-group disjoint mapped ranges and 16,384 section slots, and a draw executor that resolves every captured layer pipeline before the first draw. Captured default uniforms are rebound by pipeline contract: Space Renderer requests only the `Projection` and `Fog` blocks its shader imports, rather than blindly binding every vanilla default block.
- Native 1.21.11 fog uniform integration and spherical/cylindrical fog evaluation in the Space Renderer terrain shaders; runtime visual parity still requires in-game verification.
- Vanilla render-group snapshots for attachments, atlas/lightmap, default uniforms, per-layer pipelines, explicit color/depth clear options, and viewport/scissor state revalidation at submission.
- Per-layer pipeline variants clone vanilla depth, blend, culling, write masks, polygon mode, logic ops, and polygon offset while retaining Space Renderer shader sources and vertex layout; parity diagnostics still verify the resulting state.
- Captured-state group submission API and a live, fail-closed render-group preflight hook that captures the active vanilla pass, validates target identity plus unchanged viewport/scissor state, checks exact vanilla draw identity coverage within every group layer, revalidates atlas/lightmap texture and sampler identity, and publishes missing-resource and fixed-function mismatch diagnostics.
- The live preflight exposes its validated pass snapshot only as a render-thread, callback-scoped borrowed reference; every new group preflight clears the previous reference before attempting capture, and readiness assessment must finish before the new snapshot is published.
- An experimental live submission path now connects the callback-scoped snapshot, frame-matched camera, device-aware uniform ring, and guarded draw executor. It is disabled by default and requires `-Dplanetessentials.spaceRenderer.experimentalReplacement=true`; only complete submissions and indeterminate post-submit failures cancel vanilla, while safe pre-submit failures retain vanilla. This opt-in is for controlled developer testing only, not evidence of visual parity.
- The live experimental hook uses the separately tested replacement-decision policy: skipped/pre-submission failures preserve vanilla; completed submissions cancel vanilla; indeterminate post-submission failures also cancel vanilla to avoid duplicate draws.

## Remaining work before replacement

1. Complete backend-state parity, including state not represented by the public RenderPass API.
2. Runtime-verify the experimental callback-scoped submission path across all native groups, including visual parity and whole-group cancellation behavior, before enabling it by default.
3. Verify stale-result invalidation under rebuild, unload, reload, and world transitions; delayed GPU invalidations must never evict a newer section revision.
4. Preserve all vanilla terrain semantics: fog, lightmap behavior, animated atlas updates, layer ordering, resource packs, and special render paths.
5. Validate visual parity on supported GPU drivers and with ordinary Fabric mods before enabling replacement by default.
6. Benchmark frame-time distributions, capture overhead, upload pressure, GPU memory, and translucent sorting against vanilla.
7. Complete Prism internal-name migration and release/configuration cleanup.

## Correctness rules

- Worker threads consume immutable snapshots and produce CPU-only mesh data.
- GPU creation, mutation, upload, and disposal remain on the render thread.
- Every asynchronous result is checked against its current section revision before upload, and visible-frame cache lookup also requires an exact current revision so stale meshes cannot be used while fenced invalidation is pending.
- Worker saturation is absorbed by a separately bounded deferred-build queue; stale deferred payloads are removed on rebuild, unload, and world transition.
- Delayed GPU invalidations carry revision cutoffs, so cleanup queued for an older rebuild or unload cannot evict a newer mesh or a later chunk reload.
- Unknown or incomplete visibility data must not hide terrain.
- Replaced GPU allocations remain alive until prior commands have passed a GPU fence; resources from a replaced device are retired against their owning device rather than a new device's fence queue.
- Translucent sorting and native layer ordering must match Minecraft's behavior.
- A terminal submission result must be internally consistent: completed results report a positive draw count; pre-submission failures report zero; post-submission failures report an indeterminate count.
- Vanilla remains authoritative until the full render group can be replaced without missing draws or state.

## Current stage

| Component | Status |
|---|---|
| Section manager, revision-safe invalidation, and bounded mesh scheduler | Implemented, CI passed |
| Exact vanilla compiled-mesh capture and Space Renderer-owned GPU handoff | Implemented, CI passed |
| Vanilla-compiled lighting, AO, biome tint and fluid geometry | Captured from vanilla mesh; runtime parity pending |
| Visibility graph and conservative fallback | Implemented, CI passed |
| GPU cache, upload queue and fenced retirement | Implemented, CI passed |
| Native terrain pipelines and frame-shared section uniforms | Implemented, CI passed |
| Shader-side vanilla fog integration | Implemented, CI passed; runtime visual parity pending |
| Frame snapshots and native group draw plans | Implemented, CI passed |
| Draw executor and captured-state group submission | Implemented, CI passed |
| Vanilla pass snapshots and state validation | Implemented, CI passed; runtime parity pending |
| Exact viewport/scissor capture and replay | Implemented, CI passed |
| Startup-registered vanilla-state Space Renderer pipeline variants and fixed-function parity tests | Implemented, CI passed; runtime backend parity pending |
| Shared render-pass owner for captured groups | Implemented, CI passed |
| Live render-group preflight and diagnostics | Implemented, CI passed; replacement disabled |
| Replacement decision policy and terminal-result validation | Implemented, CI passed |
| Live Space Renderer submission and guarded whole-group vanilla takeover | Implemented behind explicit experimental JVM property; runtime parity pending |
| Fabric third-sprite fluid overlays on exposed sides behind glass/leaves for water, following vanilla selection rules | Implemented, CI passed; runtime parity pending |
| Independent fluid geometry reconstruction | Retained as a standalone component; not used by the live exact-capture path |
| Animated atlas updates and broader mod-specific overlay parity | Atlas-backed geometry retained; runtime parity pending |
| Full visual parity, compatibility and performance validation | Not started |

## License boundary

Sodium's public repository currently uses PolyForm Shield 1.0.0 rather than an unrestricted permissive license. Space Renderer therefore implements general rendering concepts independently instead of copying or repackaging Sodium source code. Review the official [Sodium repository](https://github.com/CaffeineMC/sodium) and [license](https://github.com/CaffeineMC/sodium/blob/dev/LICENSE.md) before any source reuse.

GPU terrain storage is allocated only on the first valid mesh upload. Merely opening a world or initializing the renderer does not reserve the full GPU arena.


Translucent quad sorting uses 16-bit per-mesh indices. A section exceeding 16,384 quads is rejected before sorted-index allocation; a frame exceeding the 32 MiB sorted-index budget / 4,096 sorted-draw budget is also rejected before sorting and leaves vanilla authoritative. This is a deliberate bounded fallback, not a truncated draw.
