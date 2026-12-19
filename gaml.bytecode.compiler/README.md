# GAML bytecode compiler (`gaml.bytecode.compiler`)

This optional bundle compiles hot GAML behaviors and expressions to JVM bytecode. GAMA does not depend on it: without it every model is interpreted, with the same semantics. When it is installed, the runtime still interprets everything the compiler declines, and it falls back to interpretation for benchmarking and statement tracing.

## Enabling and disabling

The compiler runs only when all of the following allow it:

1. **The bundle is installed.** It is part of the `gama.feature.core` feature. Removing the bundle from an installation, or from a launch configuration, is enough to disable compilation entirely.
2. **The preference** `pref_optimize_bytecode_compilation` (*Compile hot GAML behaviors and expressions to JVM bytecode (experimental)*, default `true`) is on. It belongs to the legacy *Advanced* category, which the preferences dialog does not show. The preference is declared by the bundle, so it only exists when the bundle is installed.
3. **The JVM property** `-Dgama.bytecode=true|false`, when present, overrides the preference. Use it for deterministic comparisons. With `false`, the accelerator is not even registered for the session; the preference still exists but has no effect.
4. **The model does not declare the `@no_compilation` pragma.** The pragma disables compilation for the whole model, including its species, classes and experiments. It is recorded by the GAML compiler (`ModelDescription.setNoCompilation`) and exposed by `IClass.isBytecodeCompilationDisabled()`, so it is honoured whether or not the bundle is installed.

`-Dgama.bytecode.verify=true` additionally verifies every generated class with `ClassFile.verify` before defining it.

**Temporary instrumentation (local experiment, do not commit).** `-Dgama.bytecode.counters=true` enables
`BytecodeCounters`, which counts interpreted fallback statement executions per GAML keyword and decline reason
(rows read like `put (dot-access-on-each)`: the parenthesised reason is the compile-time tag emitted where the
compiler declined the statement — e.g. `escaped-let`, `isolated-let`, `unresolved-do`, `container-graph-container`,
`container-dot-owner-not-scope-visible`, `keyword-draw` — so each remaining fallback in a dump is attributable to
its cause), interpreted
operator invocations per operator name, declined direct operator links per reason, compiled experiment step
dispatches (one row per kind: `"world step"` and `"species step <name>"` — only steps dispatched through
compiled batches are observed, interpreted world/species steps are not counted), and runtime species
resolutions made from compiled statements (currently only `create`; this quantifies how often compiled code
still resolves a species at runtime, i.e. what baking species constants could remove), and prints the tables
when an experiment ends or stops, and at JVM exit (after the run's own output). When
the property is absent, the cost is one static boolean read per call. To remove the instrumentation, delete
`BytecodeCounters.java` and the call sites marked `TEMPORARY instrumentation`.

**Temporary profiling (local experiment, do not commit).** `-Dgama.bytecode.profile=true` enables
`BytecodeProfiler`, which answers *where time goes* rather than *what still runs interpreted*. It implies the
counters above, so one flag gives both dumps at JVM exit. Two complementary outputs:

- **Instrumented call timings** — cumulative wall time and average per call measured with `System.nanoTime`
  around the existing interpreted-operator hooks (`BytecodeRuntime.callUnary/callBinary/...`, one row per
  operator name, so `closest_to`, `closest_points_with` or `path_to` get their own lines) and around every
  interpreted statement fallback (one aggregate row). Linked operators bypass these hooks and appear only in the
  sample profile. Rows nest: operator time is included in the statements aggregate, so do not sum the rows.
- **Sampled stack profile** — a daemon thread samples the stacks of runnable threads every ~10 ms (tune with
  `-Dgama.bytecode.profile.interval.ms`) and buckets each sample by activity category: *GIS / spatial
  operators*, *Geometry engine (JTS)*, *Network graph / pathfinding*, *Other GAML operators*, *Skill actions*,
  *Agent architecture step*, *Interpreted GAML statements*, *Interpreter core*, *Display / export*, *Simulation
  engine*, plus the hottest leaf frames. This is wall time of runnable threads (not CPU time) and is the only
  place linked operator calls, display refreshes and experiment-step dispatches appear.

To profile a model, add `-Dgama.bytecode.profile=true` to the launch configuration's VM arguments (headless or
with display; no model change needed) and read the two tables printed when the experiment ends: a high combined share of *GIS /
spatial operators* + *Geometry engine (JTS)* + *Network graph / pathfinding* in the sample profile — confirmed
per operator in the timings table — means GIS work dominates and further bytecode-compiler work has little
headroom, while a large *Bytecode accelerator runtime*, *Interpreter core* or *Interpreted GAML statements*
share would point at compilation gaps instead. Remove with `BytecodeProfiler.java` and the call sites marked
`TEMPORARY profiling` (see its class javadoc for the exact list).

**When the dumps print.** `BytecodeInstrumentation` triggers a dump when an experiment ends or stops (run loop
completion in `DefaultExperimentController` / `HeadlessExperimentController`, the server-side stop condition,
and — for the GUI red stop button, which goes through close — `DefaultExperimentController.dispose()` once its
threads are joined) and at JVM exit — in the GUI the JVM usually outlives a run, so the experiment-end dump is
the one you see. Each dump is labeled with a dump number and its trigger, prints only the data accumulated
since the previous dump (or JVM start), then resets the tables: consecutive runs in the same JVM are reported
separately and the JVM-exit dump after a run-end dump prints nothing. A dump triggered by an experiment that
never ran a step records nothing; compile-time declined-link counts are cleared with each dump but are
re-recorded when a model is (re)compiled. The wiring is a deprecated hook block in `gama.api.GAMA`
(`setExperimentEndInstrumentationHook` / `notifyExperimentEndForInstrumentation`) plus four one-line calls in
the experiment controllers, all marked `TEMPORARY instrumentation (do not commit)`.

When comparing execution modes, compare checksums as well as timings and record the backend setting.

## What the backend runs

A compiled model can use generated JVM methods and ordinary GAMA statements in the same cycle. The backend does not change the GAML model format.

| Phase | Generated path | What stays in the runtime |
|---|---|---|
| Agent members | Eligible actions, `init` blocks, aspects, task bodies, BDI plan bodies, user panels and their commands can have methods on the generated agent class. | The statement still binds arguments, checks guards and controls its scope. Draw-only aspects still call the graphics scope's draw operation. Selecting plans, waiting for user input and custom Java behavior are not compiled into the agent class. |
| World cycle | The standard world with plain reflex control can dispatch ordered global updates, reflexes and live populations. | Global writes still go through their named setters. A custom step controls whether the built-in step runs. Clock, outputs, cancellation and population hooks remain runtime operations. |
| Scheduling | Eligible `frequency:`, `schedules:` and `parallel:` expressions can run against the actual host, not the scheduled agent. Multi-reflex dispatch can run inside an architecture or on a worker scope. | Schedules are evaluated when needed, not frozen at compile time. Parallel partitioning, scope forking, joining and failure propagation remain with the executor. |
| Java operators | Eligible processor-generated registrations identify the exact public Java overload, static or instance. Generated code can invoke it with a typed method handle and retain proven primitive values at the call site. Primitive Java parameters (`int`, `double`, `boolean`, `long`) are linked through the same `Cast.asInt`/`asFloat`/`asBool` coercions the interpreted helpers apply, so `nil` operands still produce `0`, `0.0` or `false` instead of an exception. For an instance-method operator (for example a `GamaField` method registered under `flatten`), the receiver argument is passed as the handle's `this` and the expression's static GAML type must be mutually assignable with the declaring class. The linked chain reproduces the interpreted lambda: a `nil` receiver raises the same "Cannot apply <method> to nil" error, an operand cast failure is wrapped with the same "on ..." suffix, and any other thrown error takes the same operator-failure path. | Legacy and custom registrations, `short`/`float` parameters, varargs, lazy operands, unsupported signatures and instance operators whose receiver type cannot be proven retain their registered helpers. A typed call does not guarantee JIT inlining or a speedup. |

Species methods require an eligible generated Java base and attribute layout. Member lookup checks the receiver, model, statement and command array; ordinary dispatch remains available for other receivers. The bare `die` statement (and `do die`) is compiled into the same primitive self-call the interpreter makes: the runtime still checks the species, runs `MinimalAgent.primDie` and applies the standard death flow, so `die` inside a compiled `loop`, `ask` or method terminates exactly as it would interpreted. Compilation of `die` is declined — and the statement interpreted — when the model redefines `die` with its own action, when the primitive's helper cannot be resolved, or when the receiver's species is not covered by the generated hierarchy.

The static form of `create` is also compiled. `create <species>`, with `number:` or `with [...]`, and with an optional per-agent `init` block, run through `BytecodeRuntime.execCompiledCreate`: it reproduces the interpreter's statement prelude (dead-target and interruption checks, invocation binding, benchmark stopwatch) and then delegates to `CreateStatement.executeOn` itself, so creation semantics — population lookup, delegate handling, scheduling, `number <= 0` yielding an empty `returns` list, and `die` inside the `init` block — are identical by construction. The species is resolved at runtime through the normal path; species constants are not baked into the generated code yet (the species-resolution counter above measures how much that could save). Compilation of a `create` statement is declined — and the statement interpreted — when it uses a `from:` source (CSV, GIS, geometry or create delegates), or creates a simulation or experiment model. Dynamic species expressions (e.g. a variable holding the species) remain compilable and resolve at runtime.

GAML `@no_compilation`, tracing and benchmarking exclude the new fast paths where applicable. When comparing execution modes, compare checksums as well as timings and record the backend setting.

For plugin developers: existing operator registrations remain compatible. To opt eligible operators into direct dispatch, rebuild the annotation processor (including the Eclipse processor JAR if applicable, per `gama.processor/Generate Processor.jardesc`) and regenerate the bundle's additions. The current specialization covers eager methods with one to four operands (receiver included for instance methods) whose Java parameters are reference types or `int`, `double`, `boolean` or `long`; `short` and `float` parameters and lazy operands are not certified. Certification of instance methods is new: registrations generated before this change carry no Java target for them, so instance operators (for example `flatten` on a field or matrix) stay interpreted until the bundle's `GamlAdditions` is regenerated with the updated processor. No manual edit to generated registrations is needed.

## Architecture

```mermaid
flowchart LR
  subgraph runtime["Runtime (gama.api, gama.core, extensions)"]
    hooks["Uniform hooks<br/>CompiledDelegate fields"]
    spi["SPI<br/>gama.api.compilation.acceleration"]
    slots["Slotted attribute storage"]
  end
  subgraph bundle["gaml.bytecode.compiler (optional)"]
    acc["BytecodeAccelerator"]
    rules["LoweringRules"]
    gen["GamlBytecodeCompiler<br/>class generators"]
  end
  hooks --> spi
  acc -- "ExecutionAcceleration.register" --> spi
  acc --> rules
  acc --> gen
  gen --> slots
```

Dependencies only go from the bundle to the runtime. The runtime knows the SPI, never the compiler.

### SPI (`gama.api.compilation.acceleration`)

| Type | Role |
|---|---|
| `IExecutionAccelerator` | The service. Every method has a no-op default returning `null`, which always means "interpret". `IExecutionAccelerator.NONE` is used until this bundle registers its accelerator. |
| `ExecutionAcceleration` | Static holder of the registered accelerator, with `register(accelerator)`, `isActive(scope, owner)` (registered, not benchmarking, not tracing, enabled for the owner and model) and fallbacks such as `constructorFor` and `evaluateSchedulingFacet`. |
| `CompiledDelegate<T>` | The field a runtime class keeps for its compiled form. It caches a result or a decline, never caches a decline while the accelerator reports an in-progress recursive compilation, and is cleared by its owner whenever the source changes or is disposed. Raw `load`/`store` let the accelerator keep its own state in it. |
| `ICompiledExpression`, `ICompiledStatement`, `CompiledSequence`, `ICompiledSpeciesStep`, `ICompiledWorldStep`, `ICompiledAgentFactory` | Entry points implemented by generated code. |

There is no extension point: GAMA has at most one accelerator. `GamaBundleLoader` looks up the `gaml.bytecode.compiler` bundle by name and starts it after all GAML additions are loaded, because compiled code links against their operators and skills. This happens in the same loader for the GUI and headless. The bundle's lazy activation policy keeps it inactive until then. Its `BytecodeCompilerActivator` always declares the bundle's preferences, so that compilation can be toggled. It then calls `ExecutionAcceleration.register`, unless `-Dgama.bytecode` is set to a value other than `true`. Without the bundle, or with that property, `NONE` remains in place and models are interpreted. A second registration is reported and ignored. `gama.api` has no compile-time dependency on the bundle.

### Hooks

A runtime class that can run compiled code keeps one `CompiledDelegate` field and, on its hot path, asks it for the compiled form, falling back to its usual code when it gets `null`. The field is cleared in `setChildren`, `dispose` and any setter of the compiled source. No map or service lookup happens per execution. Species, models and GAML classes expose a single `IClass.getAccelerationCache()` in which the accelerator keeps all its per-class state (generated factory, compiled step, scheduling facets, world program, precompilation flag); clearing it drops all compiled artefacts of the class at once.

Generated classes are hidden classes defined in this bundle's package. Their class data references the live statements, variables and method handles of the resolved model, and their hierarchy is resolved through this bundle's class loader, which sees `gama.api`, `gama.core` and the bundles they re-export. Generated agent and object subclasses only use protected constructors and slot accessors of `MinimalAgent`, `GamlAgent` and `GamlObject`.

### Lowering rules

Which runtime constructs are compiled is decided in `LoweringRules`, from public facets and getters only:

- `isSpeciesBodyCandidate`: exact statement classes whose execution reaches their child-body dispatch unchanged (actions not redirected to the simulation, `init`, aspects, species user commands without `action:`, weighted tasks, user panels and simple BDI plans).
- `allowsJvmLocalVariables`: sequences whose locals cannot be observed elsewhere (FSM blocks keep their locals in the execution context).
- `isCompilableContainer`: `add`/`put`/`remove` statements whose operands can be evaluated by compiled code. Dotted targets (`agent.attr[key] <- value`, where the attribute itself holds the container) are compilable: compiled code evaluates the same live container reference and `AbstractContainerStatement.applyEvaluated` mutates it exactly like the interpreted path, including the agent-variable writeback. Graph containers, `species#attr` indices, dotted targets rooted at an `each` variable (whose iterator binding a frameless compiled body cannot see statically) and dotted targets whose owner expression references a JVM local binding (let/loop/action-parameter local — the writeback re-resolves the owner through the scope, which cannot see such a local; the analyzer escapes those owners into the `ExecutionContext` so the interpreted statement still works) stay interpreted.
- The `arg` statement (the only true no-op placeholder; `user_input` extends the same base but is not one) executes no runtime code; compiled code inlines it as a null last-result instead of an interpreted stub.
- `isCompound`: expressions worth compiling in place.

Rules compare exact classes, never `instanceof`, so a plugin subclass that overrides execution is never lowered with its parent's semantics. Extension statements are compared by class name so that the bundle does not depend on their bundles. To add a rule:

1. Check in the statement's source that its behaviour is fully described by its public facets and getters. If private state is unavoidable, add a narrow read-only getter to the runtime class, never compiler logic.
2. Add an exact-class test to `LoweringRules`, and use it from `GamlBytecodeCompiler` or `BlockAnalyzer`.
3. Keep the interpreted path as the fallback: a rule returning `false` must always be safe.

## Slotted attribute storage

Slotted storage is a runtime feature of `gama.api` and `gama.core`; it works with or without this bundle. Its full description is in the Javadoc of `gama.api.kernel.object.AttributeLayout`; in short:

- **Purpose.** Stored attributes get fixed positions in type-segregated storage held by each instance (arrays in `MinimalAgent` and `GamlObject`, Java fields in generated subclasses) instead of a hash map, which removes hashing, boxing and per-agent map allocation.
- **Eligibility.** A declared attribute gets a slot when it has no `function:` facet and either no Java accessor, or a Java setter supplied by a skill or architecture (`AttributeDeclaration.isSlottable`). This covers plain variables and skill variables with setters such as `speed`, `heading` or `current_path`. The slot is then the *backing storage* of the accessors. Getter-only (computed) variables and the accessors of agent classes get no slot; undeclared attributes live in the instance's overflow map.
- **Internal state.** Per-agent state used only by Java code (the FSM's `%%currentState%%`, `%%enter%%` and `%%state_memory%%`, the moving skill's `%%index_on_path%%`, `%%index_on_path_segment%%` and `%%reverse%%`, the messaging mailbox, the thread, flooding and physics state, the pedestrian road's `%%distance%%`) is declared with `@variable(..., internal = true)` under a reserved `%%name%%` (`IAttributed.isInternalName`), so it gets a slot. Such names are not GAML identifiers: models can neither declare nor reference them, so they cannot collide with model attributes. They are left out of the species attribute names (`getVarNames`), inspectors, the user-control dialog, the server's species description and the `save` exports (shapefile/GeoJSON attributes, CSV, RDS); `IVariable.isInternal()` tests a declared one. They are kept in agent snapshots (`SerialisedAgent`), so save/restore, capture/release and the recorder's backward steps resume in the same state. GAML sees agents' attributes through a live view without them (`IObject.getPublicAttributes`, `PublicAttributesMap`): `agent as map`, `agent["%%x%%"]` (nil) and `put`/`add`/`remove ... in: agent` (rejected for these names) cannot read or write them, and spatial operators copying an agent's attributes to geometries leave them out. `internal = true` itself only removes the variable from the documentation.
- **Slot kinds.** `int`, `float` and `bool` attributes use primitive slots; every other type uses an object slot. Each slot has a typed index and a bit index.
- **Initialization bits.** One bit per slot records whether it holds a value. An unset slot behaves like an absent map key. A value that does not fit a primitive slot stays in the overflow map until a correctly typed value is written.
- **Inheritance.** Layouts are prefix-preserving: sub-species keep the coordinates of inherited attributes of the same kind, so slot accesses compiled for a parent remain valid.
- **Migration, serialization and inspectors.** Slot coordinates never cross layouts. `migrate`, capture and release, serialization, JSON export, inspectors and `forEachAttribute` access attributes by name through the live `SlottedAttributesMap` view, and every new instance is allocated with the layout of its own species.
- **Compiled code.** Generated agent and object subclasses store slots as Java fields. Compiled expressions read a slot directly only when the variable has no getter (`IVariable.getSlotKind()` reports no slot for accessor-backed variables) and write it directly only when it has no setter, `among:`, `min:`, `max:`, `on_change:` or listener (`isDirectSlotWritable()`); otherwise they call the variable, so Java accessors always run.

### Accessing attributes from Java

There is one way to access attributes, for every `IAttributed` (agents, objects of classes, geometries, files...), defined in `IAttributed`:

```java
Object  getAttribute(IScope scope, String name);   void setAttribute(IScope scope, String name, Object value);
boolean hasAttribute(IScope scope, String name);
double  getFloat(IScope scope, String name);       void setFloat(IScope scope, String name, double value);
int     getInt(IScope scope, String name);         void setInt(IScope scope, String name, int value);
boolean getBool(IScope scope, String name);        void setBool(IScope scope, String name, boolean value);
```

- **Agents and objects** (`IObject`, `IAgent`): the call means exactly what `obj.name` means in GAML. Reading a declared variable calls its Java getter or `function:`, or reads its storage; writing converts the value to the declared type and applies `among:`, `min:`/`max:`, the Java setter, `on_change:` and listeners. Undeclared names use the attribute map. There is no fallback to the host agent. The typed variants return `0`, `0.0` or `false` for `null` and avoid boxing on primitive slots. The name is resolved by one hash lookup in the species; compiled GAML keeps the resolved variable.
- **Inside a variable's own accessor**: while the Java getter or setter of `x` runs for an object, scoped accesses to `x` on that same object read and write its backing storage (slot or map) directly, without calling the accessor again and without notifications. A getter or setter therefore simply uses the same API (`agent.getFloat(scope, "energy")`). This guard is a per-thread accessor frame set by `AttributeDeclaration`; it covers only that variable and that object.
- **Read-only variables** (`@variable(..., read_only = true)`): models can read them but not assign them. The GAML compiler reports an error for assignments and `create ... with:`, inspectors and parameters cannot edit them, and the generated documentation and editor hovers mark them as read-only. The Java code of the skill writes them with the ordinary scoped API (`agent.setAttribute(scope, "current_path", path)`), which stores the value: no no-op setter or flag is needed. Use `constant = true` instead when the value never changes after initialization. Examples: `current_path` and `current_edge` (moving, driving), `acceleration` and `leading_*` (driving), `all_agents` and `num_segments` (roads), `mailbox`, `bands`, `current_date` and the flooding outputs.
- **Geometries and other attributed values**: plain map access; the scope may be unused.
- **Bulk operations** (`getAttributes(boolean)`, `forEachAttribute`, `copyAttributesOf`, `setAttributes`) are raw storage operations for serialization, migration, copies and inspectors.
- **Deprecated**, kept working for plugins: the no-scope `getAttribute(String)`, `getAttribute(String, Object)`, `setAttribute(String, Object)` and `hasAttribute(String)` (raw storage access on agents); `getDirectVarValue`/`setDirectVarValue` (with host fallback); `IScope.getAgentVarValue`, `setAgentVarValue` and `setAgentVariableValue`; `IClass.getVarValue` and `setVarValue`. `IScope.getVarValue`/`setVarValue` (locals and temporaries) and `getGlobalVarValue`/`setGlobalVarValue` are unchanged.

A complete skill (`EnergySkill.java`). **GAML modellers** write `species robot skills: [energy_management] { reflex work { do consume; } }`; nothing else is generated or required:

```java
@skill(name = "energy_management", doc = @doc("Stores the agent's remaining energy."))
@vars({ @variable(name = "energy", type = IType.FLOAT, init = "100.0", doc = @doc("Remaining energy in units.")),
        @variable(name = "%%consumed%%", type = IType.INT, internal = true, doc = @doc("Internal counter.")) })
public class EnergySkill extends Skill {

    @action(name = "consume", doc = @doc("Spend one unit without going below zero."))
    public void consume(final IScope scope) {
        final IAgent agent = scope.getAgent();
        agent.setFloat(scope, "energy", Math.max(0.0, agent.getFloat(scope, "energy") - 1.0));
        agent.setInt(scope, "%%consumed%%", agent.getInt(scope, "%%consumed%%") + 1);
    }
}
```

Both variables get slots. **Rule: write a Java `@getter` or `@setter` only when it implements behavior** (a side effect, a notification, a clamp or normalization not expressible in `@variable`, lazy initialization, or a value computed from other state). Never write a hook that only reads or writes the variable's own storage: without hooks, the variable is plain storage with a slot, initialized by `init:`, and read and written directly by GAML and by the scoped API. To make a variable read-only for models, declare it with `read_only = true` instead of writing a setter that ignores the value: GAML assignments are then compile errors, while the skill's Java code still writes it with `setAttribute`. Hooks are entry points for the framework only: Java code, including the skill's own actions, goes through the scoped API (`agent.setFloat(scope, IKeyword.HEADING, h)`, not `setHeading(agent, h)`), so the hook runs exactly once, and skills don't add Java wrappers such as `getSpeed(agent)` or `storeCurrentPath(agent, p)` around it. Subclasses change a variable's behavior by overriding its hook. Removing a setter that only stores and notifies means initialization writes no longer trigger `on_change:` or Java listeners; a redeclared skill variable without a setter also inherits the setter of the skill it redefines, so removing an override may restore the parent's behavior. For instance, a `@setter("energy")` that notifies a listener would run on `setFloat` from the action, and inside the setter `agent.setFloat(scope, "energy", v)` stores `v`.

### Java expression results

`IExpression<T>` describes what `value(scope)` returns in Java. For example,
`createConst(42)` produces an `IExpression<Integer>`; compiling arbitrary GAML
produces an `IExpression<?>`. `getGamlType()` still describes the GAML type, and
evaluation can still return `nil` (`null`). The bytecode evaluator retains its
erased `Object` return descriptor and existing primitive paths.

### Diagnosing attribute storage

Launch GAMA (GUI or headless) with `-Dgama.attributes.debug=true`. In Eclipse, add it to the VM arguments of the launch configuration; with an installed GAMA, add it to `Gama.ini` after `-vmargs`, or to the `java` command of the headless script. It is off by default, and works with or without this bundle.

The report goes to standard output (the Eclipse console, or the headless terminal) when an experiment is closed or reloaded. Any data left is printed when the JVM exits. Each report covers what was observed since the previous one. For each species with observed agents, and each class whose objects were created, it lists:

- every declared attribute with its type and storage: typed slot (kind, index and bit), Java getter/setter (with its skill, and the backing slot holding its value when it has one), `function:` (not stored) or other. It notes the declaring species when inherited and whether the attribute is built-in. Internal variables are listed like the others and labelled *internal*;
- the slots that were not initialized in every observed instance;
- how many instances had overflow entries, the mean and maximum number of entries, and for the 25 most frequent keys the number of instances holding each key, out of all observed instances. Each key is labelled *undeclared (dynamic)*, *undeclared (internal)* (a `%%name%%` key), *declared, not slotted* (with an extra *has Java setter* marker when the declared attribute has one: writes to such an attribute should go through its setter, which stores nothing in the overflow map, so the entry means a writer bypassed the accessor), or *declared slot, value held in overflow* (a value that didn't fit the slot's type).

Illustrative shape (not real output):

```
Agents of species 'prey' - 1000 instances observed at disposal
  Layout: 14 declared attributes; slots: 4 int, 6 float, 1 bool, 4 object
    energy                   float        slot float[0] bit 0
    location                 point        Java accessors, built-in
    speed                    float        Java accessors of MovingSkill, backing slot float[3] bit 9, built-in
    ...
    %%index_on_path%%        unknown      slot object[1] bit 13, built-in, internal
  Overflow map: 400/1000 instances (40.0%) had entries; 0.52 entries per instance, max 3
    key                      category                                 instances holding it
    target                   undeclared (dynamic)                     400/1000 (40.0%)
```

How to read it. Recurring undeclared keys with high presence are the candidates for shared indexes or dynamic slots; keys present in few instances are better kept in the map. What is and isn't counted:

- An agent is observed once, when it is disposed (death, migration or teardown), in its final state. A key added and removed during its life isn't seen. Agents still alive when the JVM exits aren't counted. A migrated agent is counted once per species it belonged to.
- Objects of classes have no disposal: they are tracked with weak references and observed when the report is printed. Objects already garbage-collected aren't observed; the created count gives the denominator.
- The report counts instances that hold a key, not reads or writes. Writes made through attribute maps go through the same storage and are therefore included.
- The statistics are global to the JVM: experiments running at the same time are mixed, and the first one closed prints the report. Only the first 64 distinct overflow keys of a species are tracked; instances holding other keys are counted separately. Agents that use an older layout are left out of the slot counts.

The diagnostics keep no instances or values, only names and counters per species, and they don't change how attributes are stored. The hooks are a static flag check when an agent is disposed and when an object is created.

## What survives a restart

Generated executables are reusable within their resolved model, not across JVMs. Their class data contains live statements, variable descriptors and method handles from the active bundles. Copying their `.class` bytes into a cache or JAR would not restore these bindings. There is no on-disk executable cache or standalone ahead-of-time model export.

The headless launcher JAR is a separate distribution option: see `gama.headless/LAUNCHER.md`.
