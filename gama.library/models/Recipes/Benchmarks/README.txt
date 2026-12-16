SYSTEMATIC PERFORMANCE RECIPES - PROTOCOL 3
==========================================

Start here
----------
These recipes answer "which kind of work is slow, at which size?", not "what
is GAMA's single performance score?". Compute entries expose a Case selector;
the display entry uses separate named experiments to instantiate only its views.
Select one operation, run a small workload, then increase its size or repeated
work. "combined" cases retain useful mixed stress workloads from protocol 2.
Numbers from different cases are NOT automatically comparable.

Open models/Loops and Arithmetic.gaml and choose Benchmark for a simple start.
The default is 50 warm-up cycles, 200 measured cycles, and a report every 50
measured cycles. Defaults are practical starting points, not proof of stable
JIT performance. Very fast cases can be below the millisecond timer resolution:
increase base operations, warm-up and measurement counts before drawing conclusions.

Each console report explains the work, actual size, repetitions, timing units,
direction of improvement, progress, status and result file. START means setup
has begun, WINDOW means partial progress, RESULT means the requested cycles
have finished. Only RESULT with status=complete is a usable completed timing.
Zero elapsed time produces status=timer_resolution, never an infinite rate.
No execution results are shipped or implied by these sources.

Navigation and coverage
-----------------------
All entry files below are in models/. Stable workload IDs appear in parentheses.
The shared Benchmark Protocol.gaml is an import, not an experiment to launch.

Agent Execution.gaml (agents)
  action_calls, inline, parallel_actions
  Same bounded attribute recurrence per agent, either inline or through an
  action. Includes sequential/parallel population scheduling and loop/branch
  dispatch. Agent state is independent; no shared reduction occurs in workers.
  Final checksum reduction is outside timing. Defaults: 1000 agents x 10 updates.
  The parallel case measures GAMA's parallel scheduling policy, not a promised
  thread count; record parallelism preferences and CPU allocation in your notes.

Skills and Architectures.gaml (skills_architectures)
  reflex, fsm, wander, goto, goto3d
  Only the selected population is created. Reflex and alternating FSM states
  execute the same arithmetic; FSM additionally evaluates transitions.
  wander exercises moving; goto exercises moving with fresh random targets;
  goto3d exercises moving3D with fresh three-dimensional targets.
  Skill cases include target/random-number generation, topology updates and
  population scheduling. They are NOT pure skill-dispatch or routing timings.
  Defaults: 1000 agents x 5 operations, no display, sequential scheduling.
  Reflex/FSM checksums should agree; movement cases do different work.

Spatial Queries.gaml (spatial)
  radius, nearest, moving_radius, combined
  radius and nearest query static sites; moving_radius includes index updates
  from all moving sites. combined additionally performs nearest queries and
  circle/world intersection. Includes random query-target construction.
  Defaults: 2000 sites, 20 queries/cycle, radius 20, world side 1000.
  Size growth increases density in a FIXED area, hence radius-result allocation
  as well as index size. Moving and static cases are not isolated index lookups.
  In combined, one "query" unit means the entire multi-operation query bundle.

Grid Neighborhoods.gaml (grid)
  cell_update, neighbors4, neighbors8
  Sequential bounded-grid scheduling, local recurrence or four/eight-neighbor
  reads. Inputs read from neighbors are immutable, so the benchmark does not
  accidentally measure order-dependent asynchronous diffusion.
  Defaults: 32 x 32 cells, 5 updates/cell/cycle. Edge cells have fewer neighbors.
  Size levels approximately double AREA, not side length. Reported size is side.
  GAMA creates grids before global init: this model's START is AFTER automatic
  allocation. Grid construction/initialization is not measured or profiled by
  these cycle numbers. Invalid dimensions/allocation can fail before START.

Graph Paths.gaml (graph)
  uncached, cached, build
  A connected synthetic chain, default 100 edges and 5 operations/cycle.
  uncached and cached request the SAME endpoint pair using BidirectionalDijkstra.
  The cached case represents a hot repeated route after warm-up; with zero
  warm-up the first lookup is cold. It is not typical varied urban routing.
  build reconstructs a graph from already-created edge geometries.
  Setup, edge creation and agent movement are excluded. Cache retrieval and path
  object/edge-count handling remain included. Units are operations, not edges/s.

GIS Geometry.gaml (gis)
  area, buffer, intersection
  Reuses Data/Data Importation/includes/buildings_simple.shp and its existing
  .shx/.dbf/.prj sidecars. No copied or downloaded dataset is needed.
  The dataset path is relative to the model. Keep the library layout intact.
  Every operation scans all loaded footprints; size is the actual feature count.
  area reads cached geometry areas; buffer constructs expanded geometries;
  intersection clips against a fixed central square and reads resulting areas.
  Defaults: 5 full-dataset passes/cycle, buffer distance 1 projected world unit.
  GAMA's GIS projection preferences determine coordinates; record CRS settings.
  Only the operations axis is supported: no duplicated-feature "size" fiction.
  The file and world envelope are declared before init, following GIS import
  recipes: loading/projection can occur before START and can fail before a CSV
  exists. START precedes feature creation with size=1, units_per_cycle=0 and
  features=pending; READY supplies actual size/configuration afterward.
  Loading, reprojection, agent creation, parsing and disk/cache behavior are
  SETUP, not claimed GIS file-I/O timings. Benchmark and Replications explicitly
  restrict the axis to operations; Profile and Cases inherit that restriction.
  Invalid externally supplied axes are rejected, not silently replaced.
  Changing the dataset requires source editing and a new revision label.

Loops and Arithmetic.gaml (loops)
  indexed, over, while, aggregate, transcendentals
  The first four sum the same fixed float list using different loop forms or
  sum(). The transcendental case does sin() and sqrt(), so is NOT equivalent.
  Trigonometric inputs are in degrees. Defaults: 1000 elements x 10 repetitions.
  Includes loop dispatch and checksum accumulation; float reductions can differ
  slightly in rounding. No agents, list construction or output inside the loop.

Containers and Allocation.gaml (containers)
  copy, filter, collect, sort, map_lookup, combined
  Selects one operation on a reverse-ordered integer list or the original mixed
  copy/append/remove/filter/collect/sort/map/cast pipeline.
  Defaults: 1000 elements x 5 repetitions, 8 retained result-list slots.
  The survivor-ring slot count is now INDEPENDENT of source size, so increasing
  size does not silently square retained capacity. Increase slots explicitly
  when investigating retention. map_lookup uses a prebuilt map and includes a
  GAML loop and per-key checksum; it does not allocate/retain output lists.
  Other cases include constant-size checksum reads and survivor-ring assignment.
  "source_elements/s" is a normalization, not an equal instruction count.
  This is allocation/retention workload timing, NOT direct allocation or GC time.

Matrix Computation.gaml (matrices)
  arithmetic, transpose, reduction, combined
  Dense float matrices, default side 64, 5 repetitions. Size levels approximately
  double area (side is truncated base_side * sqrt(2^level)).
  arithmetic performs elementwise multiply/add/divide; transpose allocates a
  transposed result; reduction sums cells; combined retains the original
  transpose/arithmetic/diagonal-update/reduction pipeline.
  Includes dense temporaries and checksum reads. Not sparse operations, matrix
  multiplication, FLOPs or an equivalence comparison across these four cases.

File Output.gaml (file_output)
  buffered, direct
  Default 100 fixed "benchmark record\n" appends/cycle. Complete-cycle timing
  includes the per-cycle flush for buffered output. Only operations scale;
  size=1 represents one fixed payload format, not a measured byte count.
  Payload files are separate per run (payload_<run_id>.txt) and are left for
  inspection. High levels/long runs can produce LARGE files: remove them after
  analysis. Checksum is the number of submitted records, including warm-up.
  Includes GAML save dispatch, buffering and OS filesystem cache, NOT guaranteed
  durable storage, fsync, device bandwidth or cold-cache disk performance.
  Synchronous errors suppress completion. Deferred end-of-cycle flush failures
  are reported by GAMA itself: leave "Stop simulation at first error" enabled.

Displays and Charts.gaml (displays)
  simulation_only, 2d, opengl, charts, combined
  Default: one plateau, 500 moving particles, 4 series, 1 draw/particle/view.
  Launch Benchmark (2D), OpenGL, Charts, Combined or SimulationOnly. Only that
  experiment's views are instantiated. Settings is a virtual parameter base.
  SimulationOnly gives the same particle movement baseline, but no charts.
  charts includes series generation/history; combined activates all three views.
  The selected output is synchronized with simulation cycles. Rates are particle_steps/s,
  NOT FPS, GPU-only rendering time or a direct chart-series throughput measure.
  Use the desktop GUI and keep selected views visible with identical pixel size,
  scaling, camera, AA, VSync, GPU/driver and backend. Do not interact mid-run.
  Increase last_level to enable a stress ramp; warm-up restarts each plateau.
  Chart history and existing particles persist. A standalone level is not the
  same as that level reached through a ramp. No headless rendering claims.

Other useful recipes retain their teaching roles:
  ../System/Benchmarking.gaml demonstrates native block timings and experiment
  profiling, now with an explanatory summary and a pause after one result.
  ../System/Buffering performances.gaml demonstrates the end-of-cycle buffering
  distinction. Its single direct-then-buffered comparison is order-dependent;
  File Output is the repeated, machine-readable alternative.
  ../Spatial Topology/Agent movement/models/Goto Network.gaml demonstrates
  actual GIS network navigation and selectable routing algorithms.
  Visualization/models/OpenGL Comparison* recipes are visual correctness aids,
  not reproducible throughput scores. Do not interpret them as this protocol.

Experiments and scaling
-----------------------
Benchmark: one selected case/level in a GUI experiment (compute entries have
  no displays). Parameters include seed, counts, output directory and manual
  revision/environment notes. These notes default to "unspecified", not guesses.
Cases: compute entries run three fresh sequential simulations/case at level 0.
  Case is the only varying parameter. A singleton axis domain, where declared,
  adds no combinations. There is no case x size cross-product.
Replications: three sequential simulations/level for the default selected case.
  The four original compute entries use levels [0,1,2,3,4,5]; new entries use
  [0,1,2,3]. Fresh simulations are NOT separate JVM processes.
Operations / Stress: retained on the four original compute entries. Operations
  doubles repeated work; Stress doubles both axes (one simulation/level).
Profile: GUI experiment with native benchmark: true. Profile exports statement/
  operator timing and counts when closed, separately under models/benchmarks/.
  Profiling includes setup/warm-up and adds overhead. Its CSV rows say
  profiled=true; compare Profile only with Profile.
  For displays, Profile inherits the 2D Benchmark experiment. To profile another
  renderer, explicitly change its parent to the corresponding named experiment.

The multiplier is 2^load_level. size scales population/list/edge count, or
approximately grid/matrix area; operations scales repetitions; both scales both.
GIS and File Output use operations only. The visual model uses first/last levels
instead of native batch experiments and requires manual repeated GUI runs.

For longer runs increase warmup_cycles and measured_cycles in the helper or GUI.
300/5000 reproduces the former duration settings, NOT the former workload.
For another case/base/seed/environment in a batch, edit the corresponding global
defaults or add fixed parameters to that batch experiment before launch. Record
the edited source revision. Do not assume Benchmark GUI parameter values are
inherited by a separate batch experiment.

Stress is opt-in. Larger levels can exhaust heap/disk or make GAMA unresponsive;
GUI ranges and integer checks are not safety guarantees. No automatic downscaling,
forced GC, timeout, or hardware-dependent auto-calibration changes the workload.
Use low levels first and run only one benchmark at a time.

Measurement boundaries
-----------------------
The first global reflex observes the clock BEFORE other workload reflexes and
population stepping. Complete cycles warmup_cycles through
warmup_cycles + measured_cycles - 1 are measured. With defaults, boundaries at
cycles 50 and 250 enclose 200 workload cycles; cycle 250 records completion and
does no further workload. A partial final window uses its actual cycle count.
The agent architectures obey finished too, including FSM state bodies.

gama.machine_time is a millisecond wall clock. Intervals include scheduled work,
synchronized output (where selected), end-of-cycle flushing, background/JVM
activity and residual boundary bookkeeping. Bulk console/file report work is
outside the next interval. Setup/allocation and final checksum reductions are
excluded, except allocations explicitly inside a selected workload.
Clock granularity and wall-clock adjustments limit this method; backward
intervals abort the run, but forward jumps cannot be distinguished from pauses.
No nanosecond precision or isolated operator latency is claimed.

START is flushed before explicit workload allocation, except automatic grid
creation and declarative GIS file/envelope loading as noted above.
WINDOW rows are flushed as produced. If interrupted,
START/WINDOW rows remain useful partial evidence, but missing RESULT is NOT a
speedup. An uncatchable failure or killed process cannot emit a final failure row.
Invalid configurations issue runtime errors; reporting errors print FAILED and
set finished without a success result. Keep GAMA's stop-on-first-error enabled.
Record any runtime error/timeout/OOM alongside the files and reject that run,
even if the runtime was configured to continue after errors.

CSV contract (schema_version = 3)
---------------------------------
One UTF-8 comma-separated CSV per simulation:
  results/<workload_id>_<simulation-name>_<startup-machine-time>.csv
Display plateaus share that file, distinguished by level. run_id combines
simulation name and startup machine time; retain workload_id with it when joining.
An existing destination is rejected rather than overwritten. Run only one suite
process per output directory: collision checking is not a cross-process file lock.
Use different output directories for concurrent launches (not recommended).
Headers are written once; records append and flush without buffering.
Every field is double-quoted and embedded double quotes are doubled, preserving
commas, semicolons and line breaks in notes. Use a CSV parser, not split(",").
Do not concatenate files including repeated headers: load each with header=true.
Protocol 2 headerless files are neither overwritten nor mixed into these files.

All models use EXACTLY these columns, in this order:
  schema_version, phase, status, run_id, workload_id, case_id, gama_version,
  revision_label, environment_label, execution_mode, profiled, rng, seed,
  axis, level, size, repetitions, configuration, work_unit, units_per_cycle,
  warmup_cycles, requested_cycles, completed_cycles, elapsed_ms,
  mean_ms_per_cycle, window_cycles, window_elapsed_ms, window_mean_ms_per_cycle,
  max_cycle_ms, units_per_second, sampled_heap_MB, sampled_peak_heap_MB,
  checksum, measurement

phase: START, READY (GIS only), WINDOW, RESULT.
status: started, running, complete, timer_resolution.
execution_mode: gui/batch identifies the experiment mode, not the launcher.
  Record desktop/headless/server launcher details in environment_label.
size/repetitions/configuration: actual workload controls, defined per model above;
  there are no undocumented positional workload columns.
elapsed_ms/mean/max/rate: cumulative over measured complete cycles ONLY.
window_*: raw disjoint window counts/times, reset after each WINDOW.
  RESULT has zero window counts/times because the final window was already saved.
units_per_second = units_per_cycle * completed_cycles * 1000 / elapsed_ms.
  Units are workload-specific normalizations, never comparable across workloads.
checksum: observable result accumulated during warm-up AND measurement unless a
  final reduction is described. START may have no useful checksum yet. Compare
  checksums only within equivalent cases/configurations, allowing float tolerance.
sampled_heap_MB: JVM-wide heap estimate, not model allocation, RSS or GPU memory.
  Sampled peaks can miss short spikes. Use a profiler/GC logs for causal diagnosis.

Comparing results without fooling yourself
-------------------------------------------
1. Import all CSVs by header. Keep START/WINDOW rows for failure/progress analysis.
   For headline comparisons use phase=RESULT AND status=complete, check requested
   equals completed, and exclude any run with runtime errors.
2. Group by schema/workload/case/axis/level/size/repetitions/configuration, seed,
   warm-up/requested cycles, execution mode and profiled flag. Separate GAMA
   version/revision/environment as comparison series; do not silently pool them.
3. Keep all raw simulation repeats. For each configuration/series report repeat
   count, median mean_ms_per_cycle and min/max (or quartiles). Three repeats are
   a starting point, not strong statistics. Windows within one simulation are
   correlated samples, NOT independent replications. RESULT already supplies
   a weighted mean/max for that simulation; do not average unequal windows.
4. Compare checksums and actual workloads first. Lower ms/cycle and higher rate
   are better only for the SAME work. Plot cost against actual size, not merely
   level. Report ratios as baseline_ms / candidate_ms; do not invent absent runs.
5. Hold Java/JVM heap/GC flags, CPU/power mode, OS, background load and GAMA
   preferences fixed, or record differences in environment_label. Set
   revision_label explicitly; gama.version alone does not identify a dirty build.
   No CPU/OS/Java metadata is fabricated or inferred by these models.
   For JVM backend comparisons, record the experimental bytecode setting in
   environment_label and use separate launches. A model or species can opt out
   with @no_compilation. Backend-on is not "all Java": the standard world can
   dispatch global updates and reflexes, but still uses runtime attribute
   setters. Dynamic population scheduling and worker scopes stay live.
   Eligible species can specialize GAML bodies while task selection, BDI
   deliberation and interactive panels remain the architecture's job. A
   profile is not a timing of the normal uninstrumented fast paths.
6. Rerun complete launches to assess process/JIT variance. Reload between visual
   repeats. Fixed warm-up does not prove steady state; inspect window drift.
   Do not compare protocol 3 directly with protocol 2: defaults, focused cases,
   retention policy and output semantics deliberately changed.

Compute launch examples (after checking the installed runner's location):
  ./gama-headless.sh -batch Cases "/path/to/Loops and Arithmetic.gaml"
  ./gama-headless.sh -batch Replications "/path/to/Agent Execution.gaml"
For a selected Benchmark experiment, generate runner XML with -xml Benchmark,
then set finalStep to at least warmup_cycles + measured_cycles + 1 (251 for the
default counts). The model CSV directory is independent of headless runner output.
The common helper and any required datasets must remain accessible to the model.

Methodology and scope
---------------------
Other languages already do this well. These recipes borrow warm-up exclusion,
explicit work units, raw repeated measurements and metadata from established
benchmark practice:
  pyperf: https://pyperf.readthedocs.io/en/latest/run_benchmark.html
  JMH examples: https://github.com/openjdk/jmh/tree/master/jmh-samples
  BenchmarkTools: https://juliaci.github.io/BenchmarkTools.jl/stable/manual/
Unlike pyperf workers or JMH forks, a native GAMA batch does NOT isolate JVM
process state. These are GAMA model/workload benchmarks, not cross-language
ports, calibrated microbenchmarks or absolute language-speed comparisons.

Coverage is representative, not exhaustive: moving/moving3D, reflex/FSM,
sequential/parallel agents, continuous/grid/graph environments, local GIS
geometries, arithmetic/loops, list/map/matrix operations, file output and displays.
BDI/other decision architectures, pedestrian/traffic-specific skills, distributed
messaging/network services, raster pipelines, shapefile cold loading,
exploration optimizers and server latency are deliberately not mixed in.
They need their own dependency/data/measurement protocols.

Execution verification is pending: the revised sources have been statically
reviewed only. No tests, benchmarks, builds, model validation or UI checks were
run without user approval. GAMA 2025 portability is NOT claimed; use identical
sources and verify syntax/semantics on each version before comparing.
