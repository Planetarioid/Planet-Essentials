# Planet Essentials Development Roadmap

Statuses: [ ] not started, [~] in progress / needs runtime validation, [x] implemented and verified at the stated level.

## 0. Foundation
- [x] Fabric 1.21.11 / Java 21 foundation, pinned Planet Lib dependency, CI build/test and JAR verification
- [ ] Client and dedicated-server launch validation

## 1. Planet Lib and core systems
- [x] Typed Essentials API, contract validation, loaded-mod/capability discovery, standalone behavior, integration tests
- [x] Typed configuration, validation, migrations, atomic persistence, profiles, import/export
- [x] Mod discovery, capability selection, reversible integration lifecycle
- [x] Bounded diagnostics event collection and explicit export
- [~] FPS/runtime overhead, JFR/GPU profiling, and benchmark verification
- [ ] Unified feature/provider registry organized by player-facing function rather than source mod
- [ ] Unified settings, HUD-widget, keybind, lifecycle, and configuration adapter contracts
- [ ] Versioned full-client profiles covering Planet Essentials settings and supported integration settings without silently rewriting provider-owned files
- [ ] Deterministic provider selection and duplicate-feature handling across native and integrated providers
- [ ] Optional dependency detection, graceful degradation, and actionable compatibility diagnostics

## 2. Planet Prism shader engine
- [x] Immutable validated shader source bundles and SHA-256 identity
- [x] Bounded schema-1 manifest, shader pack discovery, path validation, and source budgets
- [x] Minecraft 1.21.11 GpuDevice pipeline compilation backend
- [x] Transactional shader reload, rollback, and resource lifecycle
- [x] Uniform-buffer, texel-buffer, and sampler declarations and typed binding validation
- [x] World render-stage dispatch, fullscreen draw executor, and render targets
- [x] Multi-pass post-processing graph, validation, target reuse, and final composite
- [x] Shader enable/disable and pack selection UI
- [ ] Actual GPU/driver capability detection
- [ ] In-game shader correctness and performance validation

## 3. Prism terrain rendering

### Implemented architecture
- [x] Bounded CPU terrain mesh builder and immutable extraction-to-draw handoff
- [x] Versioned full-attribute terrain payload and Minecraft vertex-format mapping
- [x] Render-thread GPU terrain upload, owned allocation lifecycle, and bounded LRU GPU cache
- [x] Bounded CPU section cache and terrain-specific shader/draw executor
- [x] Frame extraction and BEFORE_ENTITIES / BEFORE_TRANSLUCENT scheduling for cooperating providers
- [x] Revision-token section rebuild lifecycle and per-world CPU caches
- [x] Vanilla SOLID, CUTOUT, TRANSLUCENT, and TRIPWIRE SectionCompiler mesh capture
- [x] Camera-relative section transforms and section-origin GPU uniforms
- [x] Active frame-frustum snapshot and section AABB filtering
- [x] Vanilla SectionOcclusionGraph visible-section snapshot
- [x] Vanilla draw identity index mapping to section coordinates, layer, and layer-local order
- [x] Fail-open replacement gate and all-or-nothing per-layer replacement plans
- [x] Live CPU-payload to GPU-allocation readiness check, including source-hash and size parity
- [x] Per-ClientLevel replacement coordinator, GPU cache preparation, shader-generation consistency check, and chunk/world invalidation

### Still required for vanilla terrain takeover
- [x] Define and test a fail-closed vanilla render-pass state completeness contract
- [x] Instrument the exact ChunkSectionsToRender.renderGroup boundary and capture group, sampler/atlas identity, ordered draw-list snapshots, index budget, and chunk-section uniform slices
- [x] Snapshot vanilla output target/attachments, block atlas and lightmap bindings, default uniform resources, model-view matrix, per-layer pipeline identities/state, exact vanilla draw order, and revalidate viewport/scissor state
- [x] Convert observed vanilla snapshot facts into fail-closed render-state evidence and report missing facets
- [x] Connect captured render-group snapshots directly to replacement-plan preparation without suppressing vanilla draws
- [x] Capture source-backed OpenGL viewport/scissor defaults, no-stencil attachment state, and BLOCK-format overlay absence; unknown backends remain fail-closed
- [x] Add Prism-owned pass opening and exact replay of captured default uniforms and declared vanilla samplers
- [x] Clone and precompile Prism shader pipelines with captured vanilla fixed-function layer state while retaining the Prism V1 vertex format
- [x] Add draw-executor support for state-matched terrain pipeline variants
- [ ] Runtime-validate viewport/scissor defaults and attachment behavior against the active GPU backend
- [ ] Integrate pass replay and pipeline variants at the synchronous vanilla render-group boundary
- [ ] Validate draw index mapping against actual 1.21.11 runtime behavior
- [ ] Synchronous replacement hook at the vanilla render-group boundary calling the coordinator
- [ ] Whole-group vanilla fallback on any missing payload, GPU allocation, shader, state, or frame
- [ ] Runtime visual parity for opaque, cutout, translucent, and tripwire geometry
- [ ] GPU memory, resource lifetime, and performance benchmarks

### Terrain correctness and optimization
- [x] Bounded extraction frame budgets and fail-safe truncation
- [x] Vanilla translucent quad-centroid capture and camera-relative far-to-near index sorting
- [x] GPU-fenced temporary translucent index ring and tripwire-after-translucent grouping
- [~] In-game verification of translucent sorting and terrain-layer parity

## 3A. Space Renderer independent terrain engine
- [x] Revision-safe section lifecycle, bounded async mesh scheduler, immutable section snapshots
- [x] Independent baked-model meshing, packed light, ambient occlusion, biome tint, and fluid geometry
- [x] Fluid overlay sprite selection, vanilla-style voxel face culling, exposed bottom faces, and moving surface UV mapping (automated tests; visual parity still unverified)
- [x] Conservative visibility traversal and safe frustum fallback
- [x] GPU cache, bounded upload queue, render-thread upload, and fenced resource retirement
- [x] Immutable visible-frame snapshots, material-aware draw plans, translucent sorting, and native group slicing
- [x] Native terrain shader pipelines, section uniform ring, and draw executor
- [x] Captured-state group submission API
- [x] Vanilla target, atlas/lightmap, default uniform, per-layer pipeline, explicit color/depth clear options, and viewport/scissor capture, replay, and submission-time revalidation
- [x] Live native render-group preflight hook with immutable frame/coverage checks and fail-closed vanilla fallback
- [x] Snapshot validation at the native render-group boundary without suppressing vanilla
- [x] Read-only in-game renderer diagnostics for visible-frame readiness, native-group preflight, GPU cache/upload pressure, and experimental submission state
- [ ] Enable Space Renderer submission at the native render-group boundary after complete vanilla-state parity
- [ ] Full fog, overlay, animated texture, and special-block parity
- [ ] Runtime visual parity, mod compatibility, GPU validation, and benchmarks

## 4. Prism texture subsystem
- [x] Bounded resource discovery, PNG validation, async decode, immutable pixel cache, reload/shutdown lifecycle, CPU mip generation
- [x] Opt-in GPU texture adapter, mip uploads, pending NativeImage cleanup, vanilla identifier fallback API
- [~] Client GPU validation and production consumer integration
- [ ] Resource-pack coexistence, visual correctness, leak checks, and performance benchmarks

## 5. Planet client experience and settings
- [~] Main settings hub and Prism shader panel
- [x] In-game Planet hub shortcut registered to default key 0, gated to active gameplay with no open screen
- [x] Dedicated Planet Essentials entry in the pause menu, returning to the pause menu when closed
- [ ] Runtime-test keybind behavior across world states, pause/resume, inventory, trading, chat, and container screens
- [ ] Migrate every supported vanilla settings category into Planet Essentials-owned pages while preserving native Minecraft option behavior and persistence
- [ ] Redesign every incorporated vanilla setting control using reusable Planet Essentials UI components; no final vanilla-looking controls in the finished experience
- [ ] Keep vanilla settings screens as a recovery route until complete parity and in-game validation
- [ ] Registry-driven settings pages, search/filter, reset flows, accessibility, and localization
- [ ] Fixed, cohesive Planet Essentials visual system across Planet Essentials-owned screens, deferred until underlying features stabilize
- [ ] Optional FancyMenu coexistence for user-customized Minecraft main menus; no competing Planet main-menu editor or hard dependency

## 6. Unified feature and third-party integration experience
- [ ] Unified feature directory organized by capability/function, not by originating mod
- [ ] Native, deep, and compatibility integration levels with truthful per-version status
- [~] First-pass Planet HUD editor: toggle registered widgets, cycle nine anchors, adjust X/Y offsets, reset individual/all placements, persist settings, and preview layout; third-party provider integration remains planned
- [ ] Unified settings pages for exposed Planet and third-party settings
- [ ] Unified keybind manager for supported providers
- [ ] Unified profile support for Planet Essentials-owned and explicitly supported integration settings
- [ ] Optional dependency detection and graceful behavior when integrations are absent, outdated, or incompatible
- [ ] Flashback and compatible add-on integration; Planet does not build a competing replay/recording system
- [ ] Simple Voice Chat integration and unified voice interface, subject to its supported API
- [ ] Uku ecosystem integration as optional providers; do not independently duplicate features owned by Uku mods
- [ ] Respect third-party licenses, independence, and provider-owned configuration boundaries; no redistribution without permission

## 7. New client features

### Hardware and performance HUD
- [x] Best-effort Minecraft process CPU and total system CPU load sampled at one-second intervals, displayed separately, and included in local benchmark exports; unsupported readings remain unavailable
- [ ] CPU temperature where supported by the operating system/hardware
- [x] Best-effort server latency sampling from the active player-list entry, unavailable when not exposed
- [x] Optional NVIDIA GPU utilization, temperature, and VRAM provider via nvidia-smi with active-renderer matching; other vendors remain unavailable pending dedicated providers
- [x] Network latency history graph and local benchmark export, using server-provided latency when available
- [x] Keystrokes and left/right CPS HUD widgets; click counts use a rolling one-second window and never synthesize input
- [~] Keystrokes/CPS input capture, placement, and readability await in-game visual validation
- [x] Minecraft Java heap usage sampled with FPS and included in explicit local diagnostics exports
- [x] System RAM usage sampled best-effort through the operating-system management bean, displayed in the analyzer, and included in local exports; unsupported platforms report unavailable rather than fabricated values
- [x] Live FPS, process/system CPU, JVM/system-memory, server-latency, and per-frame frame-time history graphs in the Performance Analyzer; frame-time graph uses captured frame durations and marks slower frames by pacing thresholds
- [~] Performance Analyzer includes a compact GPU history graph; NVIDIA telemetry uses an optional driver query and requires an active-renderer match. Layout, sensor availability, and runtime overhead await in-game validation
- [ ] Clear unavailable-sensor states; never invent or imply unsupported sensor readings
- [x] HUD widget visibility, nine anchors, X/Y offsets, scale (0.5x-2.0x), opacity, per-widget color overrides, live preview, and portable preset serialization
- [~] HUD widget layout, color contrast, and readability await in-game visual validation; formatting and compact/graph modes remain planned

### Skin management and main-menu integration
- [ ] Full skin management: upload/import, preview, Classic/Slim model selection, saved skins, apply/change, and export
- [ ] Account-authenticated skin changes through supported Minecraft services; never collect or store Microsoft passwords/tokens in Planet
- [ ] Additional cosmetics only where supported by Minecraft services or an explicitly compatible provider
- [ ] FancyMenu optional compatibility for Minecraft main-menu layouts/backgrounds (no bundled FancyMenu code, no hard dependency)
- [ ] Verify FancyMenu coexistence with Planet Essentials-owned screens and buttons on Fabric 1.21.11
- [ ] Keep Planet Essentials UI appearance fixed and consistent; do not build player-facing theme, font, color, scale, opacity, animation, or home-screen layout editors
- [ ] Keep functional customization such as HUD widget placement/visibility and feature settings

### Server discovery and multiplayer
- [ ] Separate My Servers and Discover Servers views
- [ ] Search and filter discoverable servers
- [ ] Server detail cards with available description, version, player count, and status/latency information
- [ ] Add a discovered server to My Servers or join directly without saving
- [ ] Favorites and organization for saved servers
- [ ] Discovery backed by a documented, reliable directory/service; no fabricated server listings or availability claims

### Client utilities and organization
- [~] Planet Command Center with searchable screen navigation and quick toggles for FPS HUD, combo counter, and performance monitoring; in-game interaction validation remains pending
- [~] Screenshot manager with local browsing, filename search, newest/oldest/name sorting, and open-file/open-folder actions; image preview and organization remain planned
- [~] Resource-pack manager with search, name/active-first/ID sorting, classic priority management, and per-pack texture/sound/animation filters; in-app preview remains planned
- [~] Local waypoint manager with named coordinates, dimension labels, and same-dimension distance; map markers remain planned
- [x] Read-only world information screen for dimension, player coordinates, chunk position, facing, in-game time, and server label
- [ ] Configurable item tooltip enhan…