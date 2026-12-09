# Space Renderer built-in terrain shader contract

The independent terrain shaders are registered as native Minecraft 1.21.11
`RenderPipeline` instances by `SpaceRendererTerrainPipelines`. Registration
uses Minecraft's pipeline registry and does not use Prism's shader-pack
catalog or shader runtime.

## Geometry ownership and source

Space Renderer owns its CPU mesh handoff, GPU arena/cache, visible-frame
snapshot, draw-plan construction, section uniforms, sorted translucent index
buffers, native render-pass submission, and resource retirement.

For the live terrain path, its CPU input is copied from Minecraft's completed
`SectionCompiler` meshes before vanilla transfers or closes those buffers.
The copy preserves the exact vanilla BLOCK-format vertex attributes, atlas UVs,
vertex colors/tints, packed light, normals, and quad order. Translucent sort
centers are copied from the compiler's sort state. The copied payload is then
uploaded into Space Renderer-owned GPU storage and matched to the native draw
list by section, layer, and draw identity.

The independent baked-model and fluid meshers remain available as separate
geometry-building components, but they are not mixed into the live captured
terrain cache. This avoids racing approximate reconstructed geometry against
the exact compiled mesh for the same section/layer.

## Vertex input contract

The sources consume the existing 36-byte terrain vertex stream:

| Attribute | Type | Meaning |
|---|---|---|
| `Position` | `vec3` | Section-local position |
| `UV0` | `vec2` | Block-atlas texture coordinate |
| `Color` | `vec4` | Vanilla vertex tint and color |
| `UV2` | `ivec2` | Packed block/sky light coordinates |
| `UV1` | reserved | Overlay coordinates |
| `Normal` | `vec3` | Captured normal |

The per-section std140 UBO contains one 16-byte `vec4 SectionOrigin`,
calculated as `(sectionX * 16 - cameraX, sectionY * 16 - cameraY,
sectionZ * 16 - cameraZ, 0)`. The vertex stage adds this origin before
applying Minecraft's dynamic model-view and projection uniform buffers. It
samples the live block lightmap and passes atlas coordinates and lit vertex
color to the fragment stage.

`SpaceRendererSectionUniformData` owns CPU-side encoding.
`SpaceRendererSectionUniformBuffer` uploads each vec4 into an aligned slice
of a triple-buffered mapped GPU ring. Its per-frame capacity is bounded
(default 4096 sections), and the ring rotates after submitted draws so
in-flight uniform data is not overwritten. `SpaceRendererDrawExecutor`
selects the native pipeline for each vanilla layer, binds atlas/lightmap
resources, and submits the matching vertex/index buffers. Translucent draws
use frame-owned camera-sorted short-index buffers; opaque and cutout draws use
Minecraft's sequential QUADS index buffer.

## Pipeline variants

- Solid: depth test/write, no blending.
- Cutout: alpha discard threshold 0.5.
- Translucent: blending enabled, depth writes disabled, threshold 0.01.
- Tripwire: blending enabled, threshold 0.1.

All variants use the same vertex layout, block atlas sampler, lightmap sampler,
and per-section uniform buffer. Animated block and fluid textures continue to
use Minecraft's live block atlas, rather than copied static pixel images.

## Live integration boundary

The native `ChunkSectionsToRender.renderGroup` hook has an explicit
developer-only opt-in. It preflights exact draw identity coverage, captured
render target and texture bindings, viewport/scissor state, native pipeline
parity, and resource readiness before attempting a group. The default remains
vanilla. Safe pre-submit failures retain vanilla; indeterminate failures after
GPU submission cancel vanilla to avoid drawing terrain twice.

The experimental JVM property is opt-in. With it unset, Space Renderer
does not register or compile terrain pipelines, copy section geometry, schedule
CPU preparation, upload terrain, or run per-group preflight. If optional pipeline
initialization fails even with the property set, capture remains disabled and
vanilla continues without a client-startup failure. The shared section-compile callback still serves Prism
when Prism shader packs are enabled, without duplicating Space Renderer work.
Uploads are advanced only from the render-thread chunk-render preparation hook,
with one bounded per-frame budget.

The replacement boundary is limited to native terrain section render groups.
Block-entity rendering, block-damage overlays, outlines, and other separate
Minecraft render passes remain vanilla-owned and must be confirmed unaffected.

The experimental path is not release-ready until runtime validation confirms
fog, translucent/tripwire ordering, resource reloads, mod compatibility, GPU
lifecycle, and performance. CI proves Java compilation, unit tests, and JAR
packaging only. It does not prove GPU output, visual parity, or performance on
a real driver.
