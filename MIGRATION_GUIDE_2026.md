# GAMA 2026 — Migration Guide

> **Working draft.** This file collects migration notes during development. The edited reference
> for users is on the wiki: [Migrating from GAMA 2025-06](https://github.com/gama-platform/gama/wiki/Migrating-from-2025-06) for models and
> [Migrating Java plugins from GAMA 2025-06](https://github.com/gama-platform/gama/wiki/Migrating-plugins-from-2025-06) for plugin developers.

> **Who is this for?** Model authors, plugin developers and contributors upgrading to GAMA 2026.  
> **Baseline:** the stable [GAMA 2025-06 release (`2025.06.4`)](https://github.com/gama-platform/gama/releases/tag/2025.06.4).
> Examples distinguish required fixes, deprecated syntax and optional modernization. See the
> [changelog](CHANGELOG_2026.md) for the broader release history.

---

## Quick Navigation

| Section | Topic |
|---|---|
| [Part 0](#part-0-changelog-at-a-glance) | Changelog at a glance |
| [Part 1](#part-1-whats-new-and-why-it-matters) | What's new and why it matters |
| [Part 2](#part-2-migration-reference) | Step-by-step migration reference |
| [`type:` replacements](#replacing-type-facets) | Selector facets, action return and argument types, and typing facets to retain |
| [Automatic conversion](#10-convert-models-automatically-first) | Context-menu converter, review comments and limitations |
| [Action calls and declarations](#action-declarations-calls-and-legacy-statements) | Required fixes versus optional syntax modernization |
| [Operators and data](#110-operator-and-data-semantics) | SQL, XML, Unicode, matrices and reproducibility |
| [Experiment and simulation ownership](#experiment-and-simulation-ownership) | Populations, commands, outputs and case-by-case modeler migration guide |
| [Ownership cookbook](#cookbook-the-most-frequent-fixes-in-a-few-lines) | Minimal before/after fixes: simulation variables in experiments, experiment parameters, populations, displays, commands |
| [Presentation variables](#presentation-variables-in-experiments-migrate-to-output-locals) | Output locals, ownership, lifetime and inheritance |
| [Facet compilation contexts](#facet-compilation-contexts-for-plugin-developers) | Declaring and implementing model-context facets |

---

# Part 0: Changelog at a Glance

A high-level summary of every area that changed. Use this to quickly assess what affects your plugin.

## Core Technology & Architecture

| Change | Impact |
|---|---|
| **JDK 25** runtime/build and **Eclipse 2026-03** | Rebuild plugins; the annotation processor remains Java 21-compatible |
| New **`gama.api`** module | Public interfaces decoupled from `gama.core` implementation |
| Some constructors are no longer public | Replace direct `GamaPoint` and `GamaMap` construction with factories |
| **`Cast` utility class** reduced | Casting delegated to individual `IType` implementations |
| **`AbstractPopulation`** centralises population logic | `createAgentAt` renamed to `createAgentAtIndex` |
| **`IAgent`** now extends `IDelegatingShape` | Attribute mutation via containers is restricted |
| **Apache Fory** replaces FST for binary serialization | FST binary saves must be regenerated; no legacy reader is provided |
| **`IType.NEW_TEMP_ID` removed** | Use `@facet(declares_new_temp = true)` and explicit variable type metadata |
| Expanded built-in **`gama` platform agent** | Additive GAML actions; no migration is required unless you choose to use them |

### Binary serialization compatibility

GAMA 2026 uses Apache Fory exclusively for binary serialization and experiment recording. Existing
FST-produced simulation files and serialized objects cannot be read. Regenerate them from their source
models using GAMA 2026. If their state must be retained, export the necessary model data in a portable
format from the older GAMA version before upgrading.

Remove uses of `gama.pref_binary_serializer` from models and `-Dgama.binary.serializer` from launch
arguments. Backend selection and the `gama.extension.serialize.fst` Java packages have been removed.
Fory is supplied by `gama.dependencies`; plugins must not embed a second copy.

## GAML Language

| Change | Impact |
|---|---|
| New **`class`** and **`object`** keywords | New OOP constructs available in models |
| Rewritten Xtext parser & AST | Faster compilation; some syntax constructs changed |
| Arrow braces removed | `-> { ... }` becomes `-> ...` |
| Action calls with legacy `with:` arguments | `do move with: [distance::2]` becomes `do move(distance: 2)` |
| `image` layer renamed to `picture` | Update display blocks |
| Displays/experiments can separate identifiers and titles | Use `title:` when the UI label differs; quoted names remain accepted |
| `overlay` position/size unified in 2D and 3D | Contents drawn in model units may need `#px` |
| Display dimensions always mean logical viewport pixels | Review former zoom-dependent world-extent calculations; prefer explicit mouse-coordinate aliases |
| Optional OpenGL map ordering | Add `map_order: true` to suitable flat displays or enable the rendering preference |
| OBJ geometry buffers contain one polygon per face | Review models that relied on the former incomplete intermediate polygons |
| Chart bodies re-evaluated at every step | Dynamic legends create new series; duplicate legends no longer merge |
| Explicit `nil` for lists and maps is preserved | Use `[]` or `map([])` when an empty container is intended |
| Grid `collect` preserves spatial structure | Use `list(cell) collect expression` when a flat list is required |
| Grid attribute brackets are typed matrix reads and writes | Replace `matrix_with(cell, "attribute")` with `cell[attribute]` and `set_values` with `cell[attribute] <- matrix;` |
| Attribute brackets also support ordinary species | `species[attribute]` reads a typed list; assigning a list requires exactly one element per current agent |
| Built-in action arguments check container content/key types | Declare spatial networks as `graph<geometry, geometry>` rather than bare `graph`; review list/map argument types too |
| Explicit output owners and persistent presentation locals (draft PR) | Keep model/controller state as attributes; move output-only styling into `output` instead of relying on implicit experiment lookup |
| Explicit experiment/simulation contexts (unreleased) | Select a simulation before accessing its populations; review command owners and batch facet name resolution |
| Explicit `action` signatures use parentheses; `arg` and `set ... value:` removed | `action move(float d <- 1.0) { ... }`, `n <- 5;` |
| [`type:` selector facets deprecated](#replacing-type-facets) | `mode:`, `renderer:`, `kind:` or `device:`, depending on the statement |
| Simulation `pause` / `resume` deprecated, `paused` read-only | `ask experiment { do pause(); }`, `experiment.is_paused` |
| `pref_synchronize_quadtree`, `pref_parallel_simulations(_all)` removed | Delete them; use `parallel:` and `group_parameter_sets:` on experiments |
| Saved preference defaults | A one-time migration adopts changed defaults only when the stored value matches the 2025 default; review the migration caveat below |
| `ceil` returns `int`; geometry `envelope` attribute deprecated | Cast where a float is needed; use `envelope(geom)` |
| SQL skill renamed to `sql`; `select` returns a dataframe | Update `SQLSKILL`, result indexing and `insert` calls |
| XML contents, Unicode indices, matrix append and sampling changed | [Review data and reproducibility](#110-operator-and-data-semantics) |
| Playable packages use `.gamx`; macOS camera modifier is CMD | Rename former playable `.gamp` packages |
| Python client 2.0: `GamaBaseClient` → `GamaAsyncClient` | Use `_async` / `_awaitable` methods |
| TypeScript client 3.0 | Use `closeConnection()` and consume structured command answers |
| `gama.models` extension point removed | Ship projects under `models/<category>/` in plugins |

## Engine, UI, and Graphics

| Change | Impact |
|---|---|
| New **OpenGL 4.1** display plugin (`gama.ui.display.opengl4`) | Shader-based renderer available alongside the existing `opengl` renderer |
| New **launching overlay** | Visual improvement only, no code changes needed |
| Major model-editing addition: **Previous versions** | Browse, compare and restore saved workspace versions; no GAML migration required |
| Improved **concurrency** support | Internal threading improved; some scheduling APIs changed |
| **Copilot integration extracted** to `gama.copilot` | Install from its dedicated p2 site; no Copilot feature/module in the core reactor |

### Saved preference values and changed defaults

Before persisted values are loaded, a versioned startup migration removes a saved value only
when it exactly matches that preference's 2025 default. Customized values remain in place,
removed keys are cleaned up, and JVM `-D` values continue to override the store. Since the
2025 preferences dialog could save displayed defaults without user changes, a value that was
intentionally chosen to equal the old default cannot be distinguished and will also adopt the
new default.

Editor colors are handled per theme: if any saved syntax color differs from its 2025 default,
the migration keeps that theme's saved colors and disables the hidden "use default colors"
switch. Otherwise, matching 2025 colors are discarded and the GAMA 2026 palette applies unless
an explicit switch value already exists; in that case the existing choice is retained.
The formerly used but now unused `pref_error_text_color` and `pref_warning_text_color`
preferences are removed; the error view uses normal theme styling.

See the [complete preference comparison](https://github.com/gama-platform/gama/wiki/Preference-changes-2025-06-to-2026)
and the [detailed preference migration guide](https://github.com/gama-platform/gama/wiki/Migrating-from-2025-06#preferences-and-defaults).

---

# Part 1: What's New and Why It Matters

## Major addition to model editing: Previous versions

GAMA now brings saved model versions directly into the editing workflow. The dedicated **Previous versions**
view lets you revisit an earlier implementation, compare it with the current file, or restore it without
leaving the workbench or managing manual copies.

Open **Previous versions...** from a workspace file's navigator context menu. In a GAML editor, open the
top-right options menu and choose **Show previous versions**, immediately after **Show/Hide minimap**.
The same entry becomes **Hide previous versions** while the view is open.

Versions are always grouped by date, and the view follows the selected workspace file or active editor.
It refreshes automatically at opening, when a workspace editor becomes prominent, and when the file is saved
or otherwise changes. Opening a revision or comparison editor does not redirect the history being followed.
The compact view has no toolbar, repeated filename or column heading; its clock, calendar and version icons
match GAMA's light and dark themes.

Open a version to compare it with the current file, or use its context menu:

- **Open in text editor** opens the version separately for inspection.
- **Compare with current** displays the differences against the current workspace file.
- **Replace current** restores the selected version after overwrite confirmation, preserving the replaced
  contents in local history. This action is not offered for the current revision itself.

**No model migration is needed.** The former **Local history...** navigator item is simply renamed.
History is unlimited by application default: Eclipse's age, count and file-size retention limits are disabled,
but explicit workspace retention preferences still take precedence. Disk usage can therefore grow.
This feature uses the versions retained in the current workspace, not Git commits or an external backup;
it cannot recover versions already discarded. A file with no saved history can still open the view.
See the [changelog](CHANGELOG_2026.md#major-addition-previous-versions-for-model-editing) for the complete addition.

## Platform-agent operations

The built-in `gama` agent can now act as a small automation and diagnostics interface, including from the interactive
console when an experiment is active. Its additive actions inspect preferences, change or reset them, open model
experiments, run test experiments, validate workspace models or GAML snippets, and launch `.gamx` playable packages.
See the [platform-agent guide](https://github.com/gama-platform/gama/wiki/PlatformAgent) for GAML examples, execution
requirements, and side effects.

No existing models or Java plug-ins need to change. Preference updates are in-memory by default and restore when the
active experiment closes; pass `persist: true` only when the preference should remain changed afterwards. Opening an
experiment confirms replacement of an active experiment by default; `confirm: false` deliberately bypasses that
confirmation for scripted chaining. Model validation and test execution are synchronous actions and may take time in a
large workspace or model.

## Optional Copilot integration and pre-workbench initialization

GitHub Copilot remains optional, but its wrapper feature, integration plug-in,
dependency documentation and publishing workflow now belong to
[gama.copilot](https://github.com/gama-platform/gama.copilot). Packaged GAMA installs
`gama.feature.copilot` through **Support > Install GAMA extensions... > Install Copilot extension**, using the dedicated
p2 site <https://gama-platform.org/gama.copilot/>; use **Support > Check for updates...**
after installation. Review the normal license and trust prompts. GitHub sign-in and
Copilot entitlement are still handled by the upstream extension.
The dedicated site contains only GAMA's wrapper and integration plug-in.
p2 selects a compatible Copilot version from Microsoft's repository; platform
dependencies remain on **Eclipse 2026-03**. Installation requires access to all
three sites, and a newer Copilot requiring a newer Eclipse baseline cannot be
installed merely because it is the latest upstream release.

**Build migration:** remove references to the former core `gama.feature.copilot`
directory and `-Pcopilot` profile from custom build scripts. Build the standalone
repository using its documented Maven procedure. Custom products that explicitly
include `gama.feature.copilot` must resolve it from the dedicated p2 site rather
than expecting a feature module in the core reactor. Ordinary GAMA builds have no
Copilot dependency. Generic GAML editor support for external providers remains in
the core repository; report integration-specific issues in the standalone tracker.

**Optional integration API:** `gama.ui.application.startup` accepts contributions
of the following form:

```xml
<extension point="gama.ui.application.startup">
   <startup class="example.integration.StartupPreferences"/>
</extension>
```

The class must implement `java.lang.Runnable` and have a public no-argument
constructor. GAMA invokes it synchronously on the UI thread after creating the
display, before workspace selection or workbench creation. Keep initialization
brief and independent of contribution order; do not access the workspace or
workbench at this stage. Contribution failures are logged without preventing other
contributions from running. The Copilot integration uses this hook to seed its
configuration preferences without overwriting existing user settings.

## 1. JDK 25 & Eclipse 2026-03

GAMA's runtime and build use **Java 25** and **Eclipse 2026-03**. The annotation processor and
annotations remain compatible with **Java 21**, the JDK used by Eclipse. Java 25 enables modern
language features used throughout the engine:

- **Pattern matching for `instanceof`** — eliminates redundant casts:
  ```java
  // Old
  if (obj instanceof MyClass) { MyClass myVar = (MyClass) obj; ... }
  // New
  if (obj instanceof MyClass myVar) { ... }
  ```
- **Records, sealed classes, switch expressions** — used internally for cleaner data modelling.
- **Superior concurrency** — virtual threads and structured concurrency improve parallel simulation scheduling.

> **Action needed:** Recompile runtime plugins against JDK 25. Keep the annotation processor compatible
> with Java 21; source changes may still be necessary for the API changes described below.

---

## 2. New OOP Constructs in GAML: `class` and `object`

GAML now supports **`class`** (a lightweight, purely data-oriented structure with no lifecycle or spatial footprint) alongside the existing **`species`** (full agents with location, shape, and scheduling).

**When to use which:**

| Construct | Use when… |
|---|---|
| `species` | Agents need a location, shape, or are scheduled |
| `class` | You only need structured data (like a Java POJO) |
| `object` | You need a single instance of a `class` |

This is the first time GAML supports structured data types that are not agents — no migration is required unless you want to take advantage of this.

### Java-backed built-in classes

Plugins can contribute non-agent GAML classes using `@gaml_class`. Unlike an ordinary operator,
a class constructor accepts zero arguments: `counter c <- counter();`.

```java
import gama.annotations.*;
import gama.api.gaml.types.IType;
import gama.api.kernel.object.IClass;
import gama.api.runtime.scope.IScope;
import gama.core.object.GamlObject;

@gaml_class(name = "counter", doc = @doc("A non-agent counter."))
@vars(@variable(name = "value", type = IType.INT, init = "0",
        doc = @doc("The current count.")))
public class Counter extends GamlObject {
    private int value;

    public Counter(final IScope scope, final IClass clazz) {
        super(clazz);
    }

    @getter("value")
    public int getValue() { return value; }

    @setter("value")
    public void setValue(final int value) { this.value = value; }

    @action(name = "increment", doc = @doc("Increment this counter."))
    public Integer increment(final IScope scope) { return ++value; }
}
```

The existing annotation processor generates the registration and factory; the plugin must contribute
its generated additions through `gaml.extension`, as for species. Concrete implementations must be
public, implement `IObject`, and provide a public `(IScope, IClass)` constructor. Nested implementations
must be static. Extending `GamlObject` requires a dependency on `gama.core`; implementing `IObject`
directly requires only `gama.api`.

Java construction finishes **before** GAML attributes are initialized. Call `super(clazz)`, not the
older initializing `GamlObject(IScope, IClass, Map)` constructor, and do not initialize GAML attributes
yourself. Named arguments, `init` expressions, and type defaults are applied afterward through the
annotated setters. A getter marked `initializer = true` can provide the initial Java value when no
argument or `init` expression is given.

```gaml
counter c <- counter();
counter initialized <- counter(value: 10);
int result <- initialized.increment();

class labeled_counter parent: counter {
    string label <- "example";
}
```

The nearest registered Java superclass becomes the GAML parent; otherwise it is `object`.
Attributes, actions, and the Java instance factory are inherited by model-defined subclasses.
Abstract Java implementations can be registered without a factory, but cannot be instantiated,
including through a GAML-only subclass. A concrete Java subclass must supply the implementation.
Native classes can also be used directly as Java operator parameter and return types without a
separate `@type` declaration.

Java class and species descriptions now expose their factory through the same `getConstructor()`
accessor, replacing `getObjectConstructor()` and `getAgentConstructor()`. Both factories implement
`IConstructor<T, A, B>`: `IObjectConstructor` creates an object from `(IScope, IClass)`, while
`IAgentConstructor` creates an agent from `(IPopulation<?>, Integer)`. Species descriptions narrow
the return type to `IAgentConstructor`; its existing primitive-index `createOneAgent(population, index)`
method and constructor method references remain supported.

### Persistent shell contexts

The built-in `context` class keeps a shell alive between commands. The new
`command(string, context)` form returns the same context, whose state (current directory,
variables...) is preserved:

```gaml
context c <- context();
c <- command("cd ../includes", c);
c <- command("ls", c);
write c.result + " (" + c.status + ") in " + c.directory.path;
```

`commands` and `results` record the history, `result` and `status` describe the last command,
and `directory` is a `folder` that can also be assigned. Unlike the string forms of `command`,
a failing command does not raise an error. `c.close()` terminates the shell; the next command
starts a new one in the same directory.

---

## 3. Cleaner, Faster GAML Syntax

The Xtext grammar (`Gaml.xtext`) has been extracted into its own dedicated plugin (`gaml.grammar`) and the AST has been formalised. The result is significantly faster model compilation.

Several syntax shortcuts have also been cleaned up. See [Part 2, Section 1](#1-gaml-language-syntax-changes) for the full before/after reference.

---

## 4. New OpenGL 4.1 Display Plugin

The new **`gama.ui.display.opengl4`** plugin provides an **OpenGL 4.1 Core Profile** renderer:

- `opengl4` uses **shaders**, **VAOs** and **VBOs** instead of fixed-function APIs.
- The existing `opengl` renderer remains available; displays do not have to switch to `opengl4`.

> **Action needed for display plugin authors:** Review renderer-specific code if integrating with
> `opengl4`; code targeting the existing `opengl` renderer is not automatically required to use it.

---

## 5. New Architecture: the `gama.api` Module

The introduction of **`gama.api`** separates many shared contracts and types from `gama.core`.

**Before (GAMA 2025 and earlier):**
- Public interfaces and their implementations lived side by side in `gama.core`.
- Plugin developers ended up importing implementation classes directly.

**After (GAMA 2026):**
- `gama.api` contains interfaces (`IAgent`, `IPoint`, `IList`, …), as well as implementation
  classes and factories needed by the shared API.
- Other runtime implementations remain in `gama.core`. Plugins can depend on `gama.api` for
  shared contracts and also on `gama.core` when they need its implementation classes.

Update imports and bundle dependencies according to the classes the plugin actually uses.

See [Part 2, Section 5](#5-package-mapping-gamaapi-module) for the full import mapping.

---

## 6. Asynchronous File Saving

`save` has an opt-in `async: true` facet (#740). The first implementation covers images and
display snapshots: the value is computed synchronously, then encoded and written on a background
thread. The same mechanism can be used to speed up other file formats.

No migration is required. To support asynchronous saves in an extension's save delegate:

```java
@Override
public boolean supportsAsync() { return true; }

@Override
public void save(IScope scope, IExpression item, Object value, File file, SaveOptions options)
        throws IOException {
    if (!options.async()) { writeNow(value, file); return; }
    MyData copy = copyMutableState(scope, value); // synchronous, while the scope is valid
    MyAsyncWriter.enqueue(copy, file);            // ordered, bounded, reports its own errors
}
```

The background task must not use `IScope` and must not read agents or other mutable model
values. Preserve write order, bound queued work, and report failures explicitly. `save` rejects
`async: true` when `supportsAsync()` returns `false`, which is the default.
`SaveOptions.withAsync(boolean)` creates options with the flag set; the former canonical
constructor remains available and keeps saves synchronous. See
`gama.extension.image.AsyncImageWriter` for a reference implementation and the
[changelog](CHANGELOG_2026.md#extension-api-asynchronous-save-delegates) for the requirements.

---

# Part 2: Migration Reference

Work through each section that applies to your plugin. Each section is self-contained.

---

## 1. GAML Language Syntax Changes

These changes affect `.gaml` model files. Simple syntax replacements can often be applied globally;
changes involving ownership, state or presentation variables require reviewing their uses.

### Replacing `type:` facets

The replacement depends on **what `type:` means**. These selector facets are accepted for
compatibility but produce deprecation warnings. The [converter](#10-convert-models-automatically-first)
renames them when the file parses and marks duplicate or conflicting selectors for review.

| Declaration | GAMA 2025-06 | GAMA 2026 |
|---|---|---|
| Experiment mode | `experiment main type: gui { ... }` | `experiment main mode: gui { ... }` |
| Display renderer | `display scene type: opengl { ... }` | `display scene renderer: opengl { ... }` |
| Chart kind | `chart "Population" type: series { ... }` | `chart "Population" kind: series { ... }` |
| Light kind | `light "Sun" type: #direction;` | `light "Sun" kind: #direction;` |
| Event device | `event #mouse_click type: "default" { ... }` | `event #mouse_click device: "default" { ... }` |
| Agent inspector | `inspect "People" value: people type: agent;` | `inspect "People" value: people;` |
| Table browser | `inspect "People" value: people type: table;` | `browse "People" value: people;` |

`browse ... type: agent` and `browse ... type: table` follow the same rule: select `inspect`
or `browse` according to the value, then remove `type:`. Unknown selector values require manual review.

Other `type:` facets describe a **value's actual type**, not a selector:

| Use | Migration |
|---|---|
| Action return type | `action count type: int { ... }` → `int count() { ... }`; review container `of:` / `index:` as well |
| Body-level action argument | `arg distance type: float default: 1.0;` → `float distance <- 1.0` in the action signature |
| Local variable | `let n type: int value: 5;` remains supported; `int n <- 5;` is an optional shorter form |
| Parameter or user input | Keep the genuine typing facet, e.g. `parameter "Size" var: size type: int;` or `user_input "Size" returns: size type: int <- 10;` |

The converter handles common body-level `arg` and simple local declarations; it preserves and flags
legacy action return types and argument facets it cannot safely convert. Complex legacy `let`
declarations remain valid and are left unchanged when their types or facets are ambiguous.
It adds parentheses to explicit `action` declarations but leaves typed headers without parentheses
alone, since they can resemble non-action blocks.
For example, `arg values type: list of: int;`
becomes `list<int> values` in the signature; `arg weights type: map index: string of: float;`
can be written `map<string, float> weights`. Review `optional:` and defaults separately rather
than discarding them. Do not globally replace every occurrence of `type:`.

### Experiment and simulation ownership

**Development status:** these changes are unreleased. In GAMA 2026, **`experiment` and `simulation`
have strictly separated compile-time and runtime contexts**:

- **`simulation` (`global` / `world`)** is an individual simulation instance with its own environment
  (`shape`), clock (`cycle`, `step`, `time`), random generator (`seed`, `rng`), global attributes,
  actions, and species populations.
- **`experiment`** is the controller agent managing one or more simulations (`simulation`,
  `simulations`), execution lifecycle (`play`, `pause`, `step_once`, `step_back`, `reload`,
  `update_outputs`), and experiment-wide parameters or state.

Previously, GAML allowed implicit fallbacks in both directions: experiment code could silently read
or mutate `global` variables and species populations of the current simulation, while simulation
outputs (`output`) could silently read attributes or call actions declared on `experiment`. These
implicit cross-context lookups have been removed. Every block and facet now has a well-defined
owner (`simulation` or `experiment`), and crossing the boundary requires explicit qualification
(`simulation.x`, `experiment.y`, `myself.z`, or `ask simulation` / `ask experiment`).

#### Quick reference: default context by construct

| Construct inside `experiment` | Default context (`self`) | How to switch or qualify |
|---|---|---|
| `experiment` attributes (`init:`, `->`, `update:`), `init`, `reflex` | `experiment` | Use `simulation.attr`, `ask simulation { ... }`, or `ask simulations { ... }` when a simulation exists; batch `init` runs before automatic simulation creation |
| `action` declared in `experiment` | `experiment` (unless `actions_context: simulation` is set on the experiment) | Add `actions_context: simulation` to the `experiment` header, or use `ask simulation` inside the action |
| `parameter` | `simulation` (`of: simulation`) | Add `of: experiment` when `var:` targets an `experiment` attribute; inside `on_change:` / `{ ... }`, qualify experiment members with `experiment.` |
| `user_command` | `simulation` (`of: simulation`) | Add `of: experiment` when the command targets the experiment or iterates over `simulations` |
| `output` (displays, layers, `event`, `overlay`, `ui_*`, `monitor`, `chart`) | `simulation` (`of: simulation`) | Move display-only styling into `output`, qualify shared controller state with `experiment.`, or use `output of: experiment` (`permanent`) for experiment-level dashboards |
| `test` / `setup` inside `experiment mode: test` | `experiment` | Move `test` and `setup` blocks into `global` (recommended), or wrap body in `ask simulation { ... }` |
| Batch `until:`, `record:`, and method `minimize:` / `maximize:` | `simulation` (evaluated on each simulation) | Qualify experiment attributes with `experiment.`; other batch `method` configuration facets remain in `experiment` context |

#### Cookbook: the most frequent fixes in a few lines

The minimal model below is used by every recipe. Each recipe shows what used to compile, the
diagnostic you now get, and the smallest correct replacement. The detailed cases that follow give
more context and real examples from the model library.

```gaml
model cookbook

global {
    int nb_people <- 100;
    float infection_rate <- 0.05;
    action reset() { ask people { do die(); } create people number: nb_people; }
}

species people {}
```

**Recipe 1 — A simulation (global) variable is accessed directly in the experiment.**
These references no longer compile, because `self` is the experiment there and global attributes
are not looked up implicitly anymore.

```gaml
// Before
experiment main mode: gui {
    int initial_size <- nb_people;                 // read
    init { infection_rate <- 0.1; }                // write
    reflex log { write "Rate: " + infection_rate; }
}

// After — qualify with simulation. (the current simulation of the experiment)
experiment main mode: gui {
    int initial_size <- simulation.nb_people;
    init { simulation.infection_rate <- 0.1; }
    reflex log { write "Rate: " + simulation.infection_rate; }
}

// After — or, for several statements, run them in the simulation
experiment main mode: gui {
    init {
        ask simulation {
            infection_rate <- 0.1;
            nb_people <- 200;
        }
    }
}

// With several simulations, choose explicitly which ones are concerned
experiment main mode: gui {
    reflex sync { ask simulations { infection_rate <- 0.1; } }
}
```

**Recipe 2 — A parameter targets an experiment attribute but does not say so.**
The [translator](#10-convert-models-automatically-first) fixes this for unambiguous attributes declared
in the same file; imported or ambiguous built-in targets must be reviewed by hand.
Parameters target `global` attributes by default (`of: simulation`). For an attribute declared in the
experiment, compilation reports `No simulation attribute named speed. Use of: experiment to target the
experiment attribute`.

```gaml
// Before
experiment main mode: gui {
    float speed <- 0.1;
    parameter "Speed" var: speed min: 0.0 max: 1.0;
    parameter "Delay" var: minimum_cycle_duration;   // built-in experiment attribute
}

// After
experiment main mode: gui {
    float speed <- 0.1;
    parameter "Speed" of: experiment var: speed min: 0.0 max: 1.0;
    parameter "Delay" of: experiment var: minimum_cycle_duration;
}
```

The reverse also matters: a parameter **without** `of:` must name a `global` attribute, and its
`on_change:` / `{ ... }` block runs in the simulation. In an `of: experiment` parameter, the block runs
in the experiment, so simulation members must be qualified:

```gaml
experiment main mode: gui {
    float speed <- 0.1;
    parameter "Population" var: nb_people { do reset(); }                        // simulation context
    parameter "Speed" of: experiment var: speed { ask simulations { do reset(); } } // experiment context
}
```

**Recipe 3 — A species population is created or queried in the experiment.**
Compilation reports `The population of people belongs to a simulation. Access it in an explicit
simulation context, for example ask simulation { ... }.`

```gaml
// Before
experiment main mode: gui {
    init { create people number: 10; }
    reflex count { write length(people); }
}

// After
experiment main mode: gui {
    init { ask simulation { create people number: 10; } }
    reflex count { write length(simulation.people); }
}
```

**Recipe 4 — A display uses a variable declared in the experiment.**
Outputs run in the simulation by default. Choose depending on what the variable is for:

```gaml
// Before
experiment main mode: gui {
    rgb background_color <- #black;          // only used to draw
    float zoom <- 1.0;                       // controlled by an experiment parameter
    parameter "Zoom" var: zoom;
    output {
        display map background: background_color { camera #default distance: 100 / zoom; }
    }
}

// After
experiment main mode: gui {
    float zoom <- 1.0;
    parameter "Zoom" of: experiment var: zoom;
    output {
        rgb background_color <- #black;      // presentation-only: becomes an output local
        display map background: background_color { camera #default distance: 100 / experiment.zoom; }
    }
}
```

**Recipe 5 — A command or event controls the experiment.**
`user_command` defaults to `of: simulation`; display events and `ui_*` controls run on the output's owner
(the simulation by default).

```gaml
// Before
experiment main mode: gui {
    user_command "Reset" { ask world { do reset(); } }
    user_command "Pause all" { do pause(); }
    output { display map { event #mouse_down { do pause(); } } }
}

// After
experiment main mode: gui {
    user_command "Reset" { do reset(); }                  // already in the simulation
    user_command "Pause all" of: experiment { do pause(); }
    output { display map { event #mouse_down { experiment.pause(); } } }
}
```

**Recipe 6 — An experiment action manipulates the simulation.**
Move the action to `global` when it only concerns the model, or keep it in the experiment and add
`actions_context: simulation` when the experiment is an adapter whose actions all concern its simulation:

```gaml
// Before
experiment main mode: gui {
    action double_rate() { infection_rate <- infection_rate * 2; }
}

// After — preferred: the action belongs to the model
global {
    action double_rate() { infection_rate <- infection_rate * 2; }
}

// After — alternative: experiment actions execute in its current simulation
experiment main mode: gui actions_context: simulation {
    action double_rate() { infection_rate <- infection_rate * 2; }
}
```

Below are the concrete migration cases encountered across the GAMA model library, with before/after
examples taken directly from migrated models.

---

#### Case 1: Reading or initializing `simulation` globals from `experiment` (`init`, reflexes, attributes)

Code directly inside an `experiment` (`init`, `reflex`, or attribute initializers) runs with
`self = experiment`. It can no longer read or write `global` attributes unqualified, even for
homonymous built-in attributes such as `step` or `seed`.

**Rule:** Prefix simulation globals with `simulation.` (or wrap multiple statements in
`ask simulation { ... }`) **only when a simulation exists**. Batch experiment `init` runs
before exploration automatically creates simulations; direct `simulation` references there
now produce a warning.

*Example — `Flappy Bird.gaml` (reading `step` in an experiment attribute initializer):*
```gaml
// Before
experiment main {
    float minimum_cycle_duration <- step;
}

// After
experiment main {
    float minimum_cycle_duration <- simulation.step;
}
```

*Example — `Exploration.gaml` and `TCP Teleportation.gaml` (initializing simulation globals in `experiment init`):*
```gaml
// Before (Exploration.gaml)
experiment batch_abstract mode: batch virtual: true until: (time > end_cycle) {
    init { is_batch <- true; }
}

// After
experiment batch_abstract mode: batch virtual: true until: (time > end_cycle) {
    parameter "Batch mode" var: is_batch init: true explore: false;
}

// Before (TCP Teleportation.gaml)
experiment start {
    init {
        int nb_simul <- 3;
        simulation_id <- 0;
        seed <- 1.0;
        loop i from: 1 to: nb_simul - 1 {
            create simulation(simulation_id: i, seed: 1 + i, numberOfSimulation: nb_simul);
        }
    }
}

// After
experiment start {
    init {
        int nb_simul <- 3;
        simulation.simulation_id <- 0;
        simulation.seed <- 1.0;
        loop i from: 1 to: nb_simul - 1 {
            create simulation(simulation_id: i, seed: 1 + i, numberOfSimulation: nb_simul);
        }
    }
}
```

For an ordinary global attribute, a parameter with `init:` and `explore: false` supplies a
fixed starting value to each simulation before `global init`. Explicit `with:` or `from:`
exploration plans may still override it. The facet is especially important for boolean
parameters, which are explored by default. When omitted, existing exploration inference
remains unchanged; `explore: true` requires `among:` or both `min:` and `max:` except for
booleans. The facet must be a constant boolean.

This replaces a fixed initial value, not arbitrary experiment behavior. Move per-simulation
setup or logic depending on simulation state to `global init` or another suitable
per-simulation behavior, and review its timing rather than converting it automatically.

---

#### Case 2: Creating agents or querying model species populations in `experiment`

Ordinary model species belong to a `simulation`, not to the `experiment`. Direct `create my_species`
or population queries (`length(my_species)`, `first(my_species)`, `list(my_species)`,
`loop x over: my_species`, `ask my_species`, `my_species[i]`) in experiment context are rejected by
the compiler.

**Rule:** Enter the target simulation with `ask simulation { ... }` (or qualify the population as
`simulation.my_species`). Inside `ask simulation`, `self` is the simulation and `myself` (or
`experiment`) is the enclosing experiment.

*Example — `Soccer Experiments.gaml` and `Ant Foraging (Charts examples).gaml` (`experiment init` populating the model):*
```gaml
// Before (Ant Foraging (Charts examples).gaml)
experiment "Experiment" mode: gui {
    list<list<int>> nbants;
    list<string> statesnames;

    init {
        nbants <- list<list<int>>([]);
        statesnames <- list<string>([]);
        loop x over: (world.ant) {
            if !(statesnames contains (x.state)) {
                add [(ant count (each.state = x.state and !each.hasFood)),
                     (ant count (each.state = x.state and each.hasFood))] to: nbants;
                add (x.state) to: statesnames;
            }
        }
    }
}

// After: ask simulation for population queries; use myself (or experiment) for experiment lists
experiment "Experiment" mode: gui {
    list<list<int>> nbants;
    list<string> statesnames;

    init {
        nbants <- list<list<int>>([]);
        statesnames <- list<string>([]);
        ask simulation {
            loop x over: (ant) {
                if !(myself.statesnames contains (x.state)) {
                    add [(ant count (each.state = x.state and !each.hasFood)),
                         (ant count (each.state = x.state and each.hasFood))] to: myself.nbants;
                    add (x.state) to: myself.statesnames;
                }
            }
        }
    }
}
```

*Example — `Classes and Objects Showcase.gaml` and `Camera Definitions.gaml` (reflexes and dynamic experiment attributes):*
```gaml
// Before
experiment "Object diagnostics" mode: gui {
    point p -> first(objects).location;
    reflex diagnose when: (cycle mod 10) = 0 and cycle > 0 {
        ask painter { write name; }
    }
}

// After
experiment "Object diagnostics" mode: gui {
    point p -> first(simulation.objects).location;
    reflex diagnose when: (cycle mod 10) = 0 and cycle > 0 {
        ask simulation.painter { write name; }
    }
}
```

---

#### Case 3: `parameter` declarations (`of: simulation` by default vs `of: experiment`)

Parameters declared in an experiment now default to `of: simulation` with **no implicit fallback**
to `experiment`.
The syntax converter adds `of: experiment` when `var:` names an unambiguous attribute declared
directly in that experiment, or inherited from a parent experiment in the same model and file.
It preserves explicit `of:` facets. Where an imported model, a simulation attribute or a built-in
such as `seed` makes ownership uncertain, it leaves the parameter unchanged and inserts a
`TODO GAMA 2026` comment explaining what to check. It also marks parameter callbacks for review:
their cross-owner references depend on model behavior and cannot be rewritten reliably.
- If a `parameter` targets an attribute declared in `experiment` (including built-in experiment
  attributes like `minimum_cycle_duration` or the experiment's own `seed`), you must add
  `of: experiment`.
- For a standard simulation parameter (`of: simulation`), its `on_change:` facet or `{ ... }`
  callback block already runs in the `simulation` context: `ask simulation` is no longer needed
  there, whereas calling an experiment action like `update_outputs()` requires `experiment.`.
- Parameter defaults cannot call actions, including when a default is inherited from the targeted
  variable. Supply a simulation-independent expression explicitly in the parameter declaration,
  or redesign initialization if the action needs a simulation.

```gaml
// Before: the parameter inherits an action call as its default
global {
    int herd_size <- initial_herd_size();
    int initial_herd_size() { return 50; }
}
experiment herd mode: gui {
    parameter "Herd size" var: herd_size;
}

// After: use an equivalent simulation-independent parameter default
experiment herd mode: gui {
    parameter "Herd size" var: herd_size <- 50;
}
```

*Example — `Snake.gaml`, `Declaration of Parameters.gaml`, and `Parameters and Commands.gaml` (targeting experiment attributes):*
```gaml
// Before (Snake.gaml)
experiment snake_game mode: gui autorun: true {
    float minimum_cycle_duration <- 0.3;
    parameter "Size of the environment" var: environment_size <- 30 min: 10 max: 100;
    parameter "Game speed (0.0: fast; 1.0: slow)" var: minimum_cycle_duration <- 0.2 min: 0.0 max: 1.0;
}

// After: minimum_cycle_duration belongs to experiment
experiment snake_game mode: gui autorun: true {
    float minimum_cycle_duration <- 0.3;
    parameter "Size of the environment" var: environment_size <- 30 min: 10 max: 100;
    parameter "Game speed (0.0: fast; 1.0: slow)" of: experiment var: minimum_cycle_duration <- 0.2 min: 0.0 max: 1.0;
}
```

*Example — `Spatial Queries.gaml`, `Simplification and Buffer.gaml`, and `Circle.gaml` (parameter change callbacks):*
```gaml
// Before (Spatial Queries.gaml & Simplification and Buffer.gaml)
experiment Spatialqueries mode: gui {
    parameter "Query" var: type_query on_change: {
        ask simulation { do apply_query(); }
        do update_outputs();
    };
    parameter "Buffer value" var: buffer {
        do update_outputs();
    }
}

// After: the callback is already in simulation context; qualify experiment.update_outputs()
experiment Spatialqueries mode: gui {
    parameter "Query" var: type_query on_change: {
        do apply_query();
        experiment.update_outputs();
    };
    parameter "Buffer value" var: buffer {
        experiment.update_outputs();
    }
}
```

*Example — `Testing Restitution.gaml` (experiment parameter broadcasting to multiple simulations):*
```gaml
experiment "Test Restitution !" mode: gui {
    float wall_restitution <- 1.0 min: 0.0 max: 1.0;

    parameter "Restitution of the walls" of: experiment var: wall_restitution {
        ask simulations {
            ask wall {
                restitution <- myself.wall_restitution;
            }
        }
    }
}
```

---

#### Case 4: `user_command` and actions moved between `experiment` and `global`

Like `parameter`, `user_command` directly inside an `experiment` now defaults to `of: simulation`.
1. **Commands calling simulation actions (`global`)** no longer need `ask world { ... }` or
   `ask simulation { ... }` — call the action directly.
2. **Actions that were placed in `experiment` only to be triggered by `user_command`** while
   manipulating `global` variables (e.g. `Particle Life.gaml`, `DEM Generator.gaml`) should be moved
   to `global`.
3. **Commands that control the experiment or all `simulations`** (calling `pause`, `play`,
   `step_once`, or `ask simulations { ... }`) must declare `of: experiment`.

*Example — `Graph.gaml`, `Parameters and Commands.gaml`, and `Bullet Cone-Twist Tentacle.gaml` (removing redundant `ask world`):*
```gaml
// Before
user_command "Layout graph" {
    ask world {
        do layout_graph();
    }
}

// After: user_command runs on the simulation by default
user_command "Layout graph" {
    do layout_graph();
}
```

*Example — `Particle Life.gaml` and `DEM Generator.gaml` (moving simulation-manipulating actions from `experiment` to `global`):*
```gaml
// Before: action declared in experiment but mutating global variables
experiment ParticleLife mode: gui {
    action randomize_matrix() {
        A_0_0 <- rnd(-1.0, 1.0);
        do sync_matrix_from_vars();
    }
    user_command "Random matrix" action: randomize_matrix;
}

// After: action lives in global; user_command invokes it directly on the simulation
global {
    action randomize_matrix() {
        A_0_0 <- rnd(-1.0, 1.0);
        do sync_matrix_from_vars();
    }
}

experiment ParticleLife mode: gui {
    user_command "Random matrix" { do randomize_matrix(); }
}
```

*Example — `Testing Restitution.gaml` and `EXPERIMENT_AGENT.md` (commands that belong to the experiment):*
```gaml
experiment "Test Restitution !" mode: gui {
    user_command "  Move balls" color: rgb(133, 177, 205) of: experiment {
        ask simulations {
            ask ball { do apply(impulse: ball_impulse); }
        }
    }
    user_command "Pause" of: experiment {
        do pause;
    }
}
```

---

#### Case 5: Display `event` layers and `overlay` UI controls (`ui_button`, `ui_slider`, ...)

A standard `output { ... }` block is owned by `simulation` (`output of: simulation`). Therefore,
every `display`, `event` handler, `overlay` control (`ui_button`, `ui_slider`, `ui_switch`,
`ui_radio`), and `monitor` inside it executes directly with **`self = simulation`**:

1. **Remove redundant `ask simulation { ... }`** in `event` and `ui_*` blocks when calling `global`
   actions or modifying `global` variables.
2. **Use `experiment.` (or `ask experiment`)** when calling controller actions (`experiment.play()`,
   `experiment.pause()`, `experiment.update_outputs()`) from an event or UI control.
3. **In `monitor` or `snapshot`**, `self` is already the simulation (`value: self`,
   `snapshot(self, "My Display")`).

*Example — `Boids.gaml`, `Snake.gaml`, `Event Layer.gaml`, `Mouse Drag.gaml`, and `Display UI Controls - Interactions.gaml`:*
```gaml
// Before: redundant ask simulation inside simulation-owned display events and UI buttons
display map renderer: 2d {
    species boids;
    event #mouse_move { ask simulation { do move_goal(); } }
    overlay position: {16, 16} size: {360, 400} {
        ui_button "Scatter agents" at: {16, 48} size: {328, 30} {
            ask simulation { do scatter(); }
        }
    }
}

// After: event and ui_button blocks already execute on the simulation
display map renderer: 2d {
    species boids;
    event #mouse_move { do move_goal(); }
    overlay position: {16, 16} size: {360, 400} {
        ui_button "Scatter agents" at: {16, 48} size: {328, 30} {
            do scatter();
        }
    }
}
```

*Example — `Flappy Bird.gaml`, `Building Elevation.gaml`, `Mouse Exit and Enter.gaml`, and `Display Constants.gaml` (calling experiment actions from events):*
```gaml
// Before: unqualified experiment actions inside display events
event #mouse_down {
    do play();
}
event #mouse_exit {
    closed <- true;
    do update_outputs();
}

// After: qualify controller actions with experiment.
event #mouse_down {
    experiment.play();
}
event #mouse_exit {
    closed <- true;
    experiment.update_outputs();
}
```

---

#### Case 6: Experiment variables used in `output` / `display` — three migration patterns

Because `output { ... }` runs in the `simulation` context, it no longer sees attributes declared in
`experiment` unqualified. Depending on the role of those variables, use one of three patterns:

1. **Pattern A — Move pure presentation variables into `output { ... }` (Output Locals):**
   Fonts, palettes, colors, and UI-only flags (`has_started`) that are only used inside `output`
   should be declared directly at the top of `output { ... }` (see the dedicated
   [Presentation variables](#presentation-variables-in-experiments-migrate-to-output-locals) section
   below).
   *Models migrated this way:* `SIR with FSM Architecture.gaml`, `Accessing Fields.gaml`,
   `DEM Generator.gaml`, `Moving Agents.gaml`, `Units And Constants.gaml`, `Eroding Vulcano.gaml`,
   `Flappy Bird.gaml`, `Ant Foraging (Charts examples).gaml`.

2. **Pattern B — Keep experiment-level state in `experiment` and qualify with `experiment.` in `output`:**
   When an attribute is controlled by an `of: experiment` parameter, shared across multiple
   simulations (e.g. a shared camera zoom or light position), or initialized in `experiment init`,
   keep it in `experiment` and reference it as `experiment.attr` in displays, cameras, lights,
   graphics, and `ui_slider var: experiment.attr`.
   *Models migrated this way:* `Flow on Terrain.gaml`, `Camera Definitions.gaml`,
   `Camera Shared Zoom.gaml`, `Quadratic Linear and Constant attenuation.gaml`,
   `Traffic and Pollution.gaml`, `Corridor.gaml`, `Testing Restitution.gaml`, `Testing Steps.gaml`.

3. **Pattern C — Declare `output of: experiment { ... }` for experiment-owned displays:**
   When an entire output block is a controller-level UI (such as a custom simulation toolbar or
   standalone text/control showcase that manipulates experiment attributes and actions), add
   `of: experiment` to `output`. If such a display also needs to draw a simulation species, use an
   `agents` layer with an explicit value (`agents "Agents" value: simulation.particle;`).
   *Models migrated this way:* `Display UI Controls.gaml`,
   `Display UI Controls - Simulation Toolbar.gaml`, `Text Display.gaml`.

*Example of Pattern B — `Flow on Terrain.gaml` and `Camera Shared Zoom.gaml` (shared camera parameters across simulations):*
```gaml
experiment "Four different scales" mode: gui {
    point camera_loc <- #from_up_front;
    int distance <- 500;
    init {
        create simulation(z_scale: 0.5);
        create simulation(z_scale: 1.0);
    }
    parameter "Location of the camera" of: experiment var: camera_loc among: [#from_up_front, #from_above];
    parameter "Distance of the camera" of: experiment var: distance min: 1 max: 1000 slider: true;

    output {
        layout #split;
        display "Flow" renderer: 3d {
            camera #default location: experiment.camera_loc distance: experiment.distance dynamic: true;
            mesh cell;
        }
    }
}
```

*Example of Pattern C — `Display UI Controls - Simulation Toolbar.gaml`:*
```gaml
experiment "Simulation toolbar in the display" mode: gui {
    bool autohide <- true;
    bool show <- true;
    point location_of_controls <- {12, 12};
    point size_of_controls <- {264, 56};

    output of: experiment {
        display "Native experiment controls" renderer: opengl background: #white axes: false {
            agents "Agents" value: simulation.particle;
            event #mouse_move {
                show <- autohide ? (#mouse_location_in_display > location_of_controls)
                    and #mouse_location_in_display < location_of_controls + size_of_controls : true;
            }
        }
    }
}
```

---

#### Case 7: Comodeling — adapter experiments (`actions_context: simulation`) and coupling models

In comodeling, an adapter `experiment` imported from another model is instantiated as an experiment
agent, while the coupled model's species and globals live inside that experiment's `simulation`. Two
complementing adjustments apply:

1. **In the adapter experiment (`*_comodel.gaml` / `* Adapter.gaml`):**
   Add `actions_context: simulation` to the `experiment` header so all user actions declared in the
   adapter execute directly in the context of its current `simulation` (giving direct access to
   species like `Host`, `Building`, `road`, `prey` and model globals). Inside those actions, `self`
   is the simulation; qualify any attribute or sibling action belonging to the adapter experiment
   itself with `experiment.` (e.g. `experiment.centroid`, `experiment.set_num_S(numS)`).
2. **In the coupling model (`create` / `ask` on a comodel experiment):**
   When configuring or querying a comodel experiment instance (`create ANT.antcomodel { ... }` or
   `ask Evacuation.movecomodel { ... }`), `self` is the comodel **experiment** and `myself` is the
   coupling model's simulation. Prefix the comodel's global variables and species with `simulation.`
   (e.g. `simulation.gridsize <- 100;`, `list(simulation.building)`), and prefix the coupling
   model's own attributes with `myself.`. When stepping a comodel's simulation with
   `ask ANT.antcomodel[0].simulation { ... }`, `self` is that simulation and `myself` is the
   coupling model.

*Example — Adapter experiments (`SIR_abm_comodel.gaml` and `move_comodel.gaml`):*
```gaml
// Before (SIR_abm_comodel.gaml)
experiment ABMcomodel model: '../Legacy_models/SIR_ABM.gaml' mode: gui {
    int get_num_S() {
        return length(Host where (each.state = 0));
    }
    action set_num_S_I_R(int numS, int numI, int numR) {
        self.set_num_S(numS);
        self.set_num_I(numI);
        self.set_num_R(numR);
    }
    action set_num_S(int num) { ... }
}

// After: actions_context: simulation lets actions access Host directly;
// sibling experiment actions are called on experiment
experiment ABMcomodel model: '../Legacy_models/SIR_ABM.gaml' mode: gui actions_context: simulation {
    int get_num_S() {
        return length(Host where (each.state = 0));
    }
    action set_num_S_I_R(int numS, int numI, int numR) {
        experiment.set_num_S(numS);
        experiment.set_num_I(numI);
        experiment.set_num_R(numR);
    }
    action set_num_S(int num) { ... }
}

// Before (move_comodel.gaml)
experiment movecomodel model: '../../../Evacuation/models/Continuous Move.gaml' mode: gui {
    point centroid <- {200, 580};
    action transform_environment() {
        loop t over: list(building) {
            t.shape <- t.shape * 20;
            t.location <- (t.location * 10) + centroid;
        }
    }
}

// After: building is resolved in simulation; centroid is qualified with experiment.
experiment movecomodel model: '../../../Evacuation/models/Continuous Move.gaml' mode: gui actions_context: simulation {
    point centroid <- {200, 580};
    action transform_environment() {
        loop t over: list(building) {
            t.shape <- t.shape * 20;
            t.location <- (t.location * 10) + experiment.centroid;
        }
    }
}
```

*Example — Coupling models (`Comodel Example (Mixed Behaviors).gaml` and `Flood Evacuation Comodel.gaml`):*
```gaml
// Before (Comodel Example (Mixed Behaviors).gaml)
global {
    int number_of_ants <- 100;
    list<agent> theAnts <- [];

    init {
        create ANT.antcomodel {
            gridsize <- 100;
            ants_number <- number_of_ants;
            theAnts <- list(ant);
        }
    }
    reflex simulate_step {
        ask ANT.antcomodel[0].simulation {
            do _step_();
            theAnts <- list(ant);
        }
    }
}

// After: inside create ANT.antcomodel, self is the comodel experiment,
// simulation is its simulation, and myself is the coupling model
global {
    int number_of_ants <- 100;
    list<agent> theAnts <- [];

    init {
        create ANT.antcomodel {
            simulation.gridsize <- 100;
            simulation.ants_number <- myself.number_of_ants;
            myself.theAnts <- list(simulation.ant);
        }
    }
    reflex simulate_step {
        ask ANT.antcomodel[0].simulation {
            do _step_();
            myself.theAnts <- list(ant);
        }
    }
}
```

---

#### Case 8: Unit tests (`experiment mode: test`)

A `test` or `setup` block placed inside `experiment ... mode: test` runs in the `experiment`
context and can no longer directly create model species, access their populations, or read/write
`global` attributes without qualification. You have two migration options:

1. **Recommended — Move `setup` and `test` blocks into `global` and leave an empty test experiment
   (`experiment MyTest mode: test;`):**
   In `global`, tests run directly in the simulation context (`create my_species`, `my_species[0]`,
   `do _step_()`, and global attributes/actions work without qualification).
   *Models migrated this way:* `Ant Foraging Tests.gaml`, `TestBDI.gaml`, `BDIAdvancedTest.gaml`,
   `BDIReasoningTest.gaml`, `ActionAdvancedTest.gaml`, `PhysicsAdvancedTest.gaml`,
   `Network Interaction Tests.gaml`, `SerializeAdvancedTest.gaml`, `TrafficAdvancedTest.gaml`.
2. **Alternative — Keep `test` inside `experiment` and qualify with `ask simulation` or `simulation.`:**
   Useful when a test specifically inspects experiment parameters, creates multiple simulations, or
   tests experiment-level features.
   *Models migrated this way:* `NestingTest.gaml`, `Slicing.gaml`, `CommandContextTest.gaml`,
   `Consistency Test.gaml`, `ODE Solver Test.gaml`, `RDS Tests.gaml`.

*Example — Option 1: Moving tests to `global` (`Ant Foraging Tests.gaml` / `TestBDI.gaml`):*
```gaml
// Before
species bdi_agent control: simple_bdi;

experiment testBDI mode: test autorun: true {
    setup {
        create bdi_agent {
            do add_belief(new_predicate("test1"));
        }
    }
    test "add_beliefTest" {
        assert first(bdi_agent).has_belief(new_predicate("test1"));
    }
}

// After: tests in global run directly in the simulation context
global {
    setup {
        create bdi_agent {
            do add_belief(new_predicate("test1"));
        }
    }
    test "add_beliefTest" {
        assert first(bdi_agent).has_belief(new_predicate("test1"));
    }
}

species bdi_agent control: simple_bdi;
experiment testBDI mode: test autorun: true;
```

*Example — Option 2: Keeping tests in `experiment` with `ask simulation` or `simulation.` (`NestingTest.gaml` / `Consistency Test.gaml`):*
```gaml
// Using ask simulation for agent creation and population queries (NestingTest.gaml)
experiment NestingTest mode: test autorun: true {
    test "Micro Species Creation" {
        ask simulation {
            create macro_agent number: 1 returns: macros;
            macro_agent ma <- macros[0];
            ask ma { do create_children(); }
            assert length(ma.micro_agent) = 3;
        }
    }
}

// Qualifying global variables with simulation. (Consistency Test.gaml)
experiment consistency_test mode: test {
    test "consistency" {
        simulation.with_viz <- false;
        assert simulation.diff1 < 0.6;
        assert simulation.diff2 < 10^-3;
    }
}
```

---

#### Case 9: Batch experiments and exploration/optimization methods

In batch experiments, facet expressions are compiled and evaluated according to what they configure:
- **`until:`**, **`record:`**, and batch method **`minimize:` / `maximize:`** are compiled in the
  **model (`simulation`) context** and evaluated on each simulation as it runs or finishes. They
  access model globals directly (`cycle`, `time`, `loss`), whereas experiment attributes must be
  qualified (`experiment.offset`).
- **Exploration `outputs:`** takes simulation attribute **names** (bare identifiers or strings), not
  arbitrary expressions.
- **Other batch `method` facets** (`iter_max:`, `pop_dim:`, `tabu_list_size:`, ...) are compiled in
  the **`experiment` context**.

The [experiment guide](EXPERIMENT_AGENT.md#experiment-and-simulation-contexts) gives complete
examples, behavior before a simulation exists, multi-simulation semantics and compatibility
details. Plugin authors should also read [facet compilation contexts](#facet-compilation-contexts-for-plugin-developers).

### Presentation variables in experiments: migrate to output locals

**Development status:** implemented on the branch of draft
[PR #1313](https://github.com/gama-platform/gama/pull/1313), including commit
[`828cff24c`](https://github.com/gama-platform/gama/commit/828cff24c50f24b1e173f9d1c3418ac09a2c13cf).
This feature is not yet merged or released.

Experiment attributes often exist only to configure displays: fonts, colors, text positions,
line widths, palettes or other presentation settings. Such definitions can now be placed
directly inside `output` and `permanent`. They become **persistent lexical
locals**, not attributes of the experiment or simulation.

Declarations directly inside `display` are not supported. Put even single-display
presentation variables in the enclosing output. Display bodies contain layers and display
configuration; `image name;` always denotes a layer there, not a declaration.
Ordinary temporary declarations inside graphics blocks and event handlers remain supported.

This also provides a migration path for the stricter experiment/simulation boundaries:
plain `output { ... }` means `output of: simulation { ... }`; it no longer implicitly reads
experiment-only attributes. Do not move styling into `global` merely to satisfy that lookup
if it is only used by outputs.

Parameter declarations use the same owner selector: omitted `of:` means simulation;
`parameter "Controller setting" of: experiment var: setting;` explicitly targets an
experiment attribute. The two owners keep separate parameter namespaces, including
homonymous built-ins such as `seed`.

#### Before and after

The following historical pattern relied on experiment attributes being implicitly visible
inside simulation-facing output code:

```gaml
global {}

experiment styled mode: gui {
    font label_font <- font("Helvetica", 14);
    rgb accent <- #teal;

    output {
        display main background: accent {
            graphics labels {
                draw "Hello" font: label_font color: accent;
            }
        }
    }
}
```

When these values are presentation-only, move both the font and the color into the output:

```gaml
global {}

experiment styled mode: gui {
    output {
        font label_font <- font("Helvetica", 14);
        rgb accent <- #teal;

        display main background: accent {
            graphics labels {
                draw "Hello" font: label_font color: accent;
            }
        }
        display summary {
            graphics labels {
                draw "Summary" font: label_font;
            }
        }
    }
}
```

Both locals are available to both displays, including their header facets, layers and
inline handlers. Neither declaration creates
`experiment.label_font`, `simulation.label_font` or `self.accent`.

#### Choose storage and ownership deliberately

| Definition | Visibility and storage |
|---|---|
| Experiment attribute | Controller/model state owned by the experiment; use explicit qualification from simulation outputs |
| Output local | Visible to that output block's child displays, monitors, inspectors, browse outputs and other child declarations |
| Local inside a layer, action or handler | Ordinary temporary variable with its existing execution lifetime, not a persistent presentation local |

The enclosing output selects the initialization and execution owner:

| Output spelling | Owner and lifetime |
|---|---|
| `output { ... }` or `output of: simulation { ... }` | Independent output/local instances for each simulation |
| `output of: experiment { ... }` | The declaring experiment instance, shared across its simulations |
| `permanent { ... }` | Legacy spelling of experiment-owned output, with the same local-variable rules |

Choose the owner based on what the output does, not just on where its fonts used to be
declared. A simulation visualization should normally remain simulation-owned after moving
its styling. An experiment-wide dashboard may use `of: experiment`.
`of:` does not select a particular simulation instance. Experiment-owned species layers
cannot implicitly borrow a simulation's population; keep those layers in
`output of: simulation` unless the population is genuinely owned by the experiment.

If a value is also used by experiment actions, model behavior, parameter declarations or
external consumers, keep it as an attribute. For example, a parameter controlling a font
size still needs an attribute target; a parameter declared outside the output cannot
bind an output local:

```gaml
experiment adjustable mode: gui {
    int label_size <- 14;
    parameter "Label size" of: experiment var: label_size min: 8 max: 40;

    output {
        display main {
            graphics labels {
                draw "Hello" font: font("Helvetica", experiment.label_size);
            }
        }
    }
}
```

Likewise, keeping an experiment-owned font attribute and using
`font: experiment.label_font` is valid. Moving an attribute is optional, not an automatic
rename or a blanket requirement to remove all experiment presentation attributes.

#### Initialization, mutation and refresh

Direct declarations are initialized **once per output instance**, in declaration
order and in the selected owner's context, before evaluating its facets and child outputs.
This makes output locals available in display header facets such as `background: accent`.
An initializer may use an earlier local from the same output block.
Do not rely on forward references or dependency sorting.

Experiment-owned output locals are prepared before early layout-facet evaluation.
Consequently, they are initialized after experiment attributes but **before the
experiment's GAML `init` behavior**, rather than waiting for the first rendered frame.
Do not initialize such locals from state that is only established by that behavior.
Display refreshes and reopenings do not rerun the enclosing output's declarations.
Recreating the owner or output instance creates new local storage and reevaluates
the initializers. In particular, experiment-owned locals are not reset just because
another simulation is created.

An initializer is not a dynamic getter. A local computed from `cycle`, a random draw,
an attribute or a parameter retains its initial value until explicitly assigned.
Declarations support ordinary typed initialization and assignment, not attribute facets
such as `update:` or `function:`. Keep changing expressions in drawing/refresh facets,
or update the persistent local from code inside its lexical scope.

Inline overlay controls may bind persistent locals through `var:` and modify them from
their handlers. Ordinary transient locals remain invalid control bindings. Assignments
are visible to the other child outputs sharing that output local.

Typed defaults and nil semantics are unchanged:

```gaml
output {
    list<int> numbers;          // a new empty list, retained by this output
    map<string,int> scores;     // a new empty map, retained by this output
    list<int> missing <- nil;   // nil, not an empty list
    display main {
        graphics labels { draw string(length(numbers)); }
    }
}
```

Independent storage does not imply a deep copy of every initializer result. An initializer
that explicitly reads a shared mutable object can still introduce an alias.

#### Remote layers and callbacks

Persistent locals remain available through nested `remote_context` statements, including
`ask`, remote inline drawing code and event/control callbacks. Entering a remote context
changes `self` to the target agent, not the lexical binding of a presentation local.
The closest lexical declaration wins over an unqualified target attribute with the same
name; use `self.attribute` to explicitly access the target's attribute.

```gaml
// With particle declared in the model:
output {
    int selected_count <- 0;
    display main {
        event 'a' {
            selected_count <- 0;
            ask particle {
                selected_count <- selected_count + 1;
            }
        }
    }
}
```

Separately declared species actions/aspects, global reflexes and experiment actions do not
gain access to the caller's output locals. Move inline presentation code with its
declarations, or retain explicitly accessible attributes for code outside the output tree.
Sharing storage also does not make a parallel read-modify-write expression an atomic
reduction.

#### Experiment inheritance and overrides

Experiment inheritance copies output **declarations**, not a running parent's
local values. Each child initializes its own storage in its selected owner context.
Inherited expressions are rebound to the copied lexical declarations, rather than keeping
references to the parent's live output scope.

If the child defines its own output block, the existing merge rules apply: its same-name
local declaration replaces the inherited declaration; missing parent declarations and
outputs are copied into the child. A duplicate declaration within one block remains an
error. For example, a child can override the size used by an inherited font and display:

```gaml
experiment base mode: gui {
    output of: experiment {
        int label_size <- 14;
        font label_font <- font("Helvetica", label_size);
        display main {
            graphics labels { draw "Hello" font: label_font; }
        }
    }
}

experiment larger parent: base mode: gui {
    output of: experiment {
        int label_size <- 20;
    }
}
```

The inherited font initializer in `larger` uses its local size `20`; the parent's
declarations are unchanged. The two owner contexts are inherited/merged separately:
simulation output and experiment output are not one shared namespace.

The merge keeps the child's declarations first and appends missing inherited declarations.
There is no dependency-based reordering: a new child initializer cannot assume that a
later appended inherited local is already available. Redeclare required prerequisites
before dependent child declarations. Keep override types compatible with the inherited
expressions that use them; a different type can invalidate those expressions.

Explicit **display inheritance** (`display child parent: base`) is distinct from experiment
inheritance. It inherits display facets and layers, without creating display-local storage.
Displays in the same output share its locals; inherited layers keep their declaration-site
bindings.

#### Migration checklist

1. Find experiment attributes used only by output declarations, layers and inline callbacks.
2. Move presentation-only values into their output block, including values used by only
   one display. Move any existing direct display declarations there too.
3. Keep parameters, controller/model state and values used by separately declared
   actions/aspects as attributes, with explicit owner/receiver access where needed.
4. Review initializer order, one-time versus dynamic evaluation, and early experiment layout
   preparation before `init`.
5. Review inherited overrides, local name collisions and qualified accesses that still
   assume an agent attribute.

See the [changelog entry](CHANGELOG_2026.md#draft-follow-up-persistent-output-presentation-locals)
and [PR #1313](https://github.com/gama-platform/gama/pull/1313) for implementation status.

### Explicit container types for built-in action arguments

**Breaking change for model authors:** built-in actions now check the content and key types
declared for their container arguments. A bare `graph` declaration is no longer sufficient
when passing a network to an action expecting `graph<geometry, geometry>`, such as
`wander`'s `on` argument, driving's `compute_path`/`drive_random` graph arguments, or
pedestrian network actions.

```gaml
// Before
graph road_network;

// After
graph<geometry, geometry> road_network;
```

The first parameter is the vertex type; the second is the edge type. Use geometry types
for these spatial networks even when vertices and edges are intersection and road agents:
agents are compatible with geometry types. Graph construction is unchanged, for example:

```gaml
graph<geometry, geometry> road_network;
init {
    road_network <- as_driving_graph(road, intersection);
}
```

Update every declaration that carries the network, including globals, species attributes,
local variables and your own action parameters or return types. A later assignment of a
spatial graph does not refine a variable declared only as `graph`. An argument-type error
at a call site should therefore be fixed at the relevant declaration, not just by changing
the graph-building expression.

This is not a blanket change to all graphs: non-spatial graphs should retain their actual
vertex and edge types. The same stricter checking applies to other annotated container
arguments; declare compatible list element and map key/value types where required.

### Lists and maps: absence is not emptiness (#765)

An omitted initializer creates a new empty list or map. An explicit `nil` initializer, later assignment,
or cast preserves `nil`. These rules apply equally to locals, globals and species attributes, including
parameterized types.
Explicit nil values passed through `create ... with:` or object constructor arguments follow the same rule.

```gaml
list<int> numbers;               // a new empty list<int>
map<string,int> scores;          // a new empty map<string,int>
list<int> missing <- nil;        // nil, not []
numbers <- nil;                 // now nil
numbers <- [];                  // explicitly restore an empty list
scores <- map([]);              // explicitly create an empty map
// list(nil), map(nil), and to_list(nil) all return nil
```

An empty container is never equal to `nil`. Test `value = nil` for absence before using operations
that require a container; indexing a nil container reports a runtime error. Each omitted initializer
allocates an independent container, even for repeated executions of the same local declaration.

**Java contributors:** use `IType.createDefaultValue(scope)` for omitted initialization, not
`cast(scope, null, ...)`. `getDefault()` remains the type's fallback/nullability value.
The Java construction helpers `GamaListFactory.castToList` and `GamaMapFactory.castToMap` still
convert Java null to an empty container; they are not the GAML casts.

### Species attribute brackets and grid matrices

Attribute brackets work on any statically known species. Ordinary species produce typed lists:

```gaml
list<float> energies <- animal[energy];
animal[energy] <- energies collect (each * 0.95);
```

The list follows the species' current population order, just like `animal collect each.energy`;
it is not indexed by agent identifiers. Assignment requires a non-nil list of compatible elements
with exactly one element per current agent. Length and content type are checked before any write.
An empty population reads as an empty typed list and accepts an empty list.
Agents and values are captured before invoking setters, so setter side effects do not reorder the assignment.
The population is resolved in the caller's host context, as with ordinary species iteration.
Inherited attributes and species aliases are supported when their species type is statically known.
Grids retain the spatial matrix behavior described below.

```gaml
// Before
matrix<float> roads <- matrix_with(cell, "road");
cell set_values ("road", roads);
list<float> flat_roads <- cell collect each.road;

// After
matrix<float> roads <- cell[road];
cell[road] <- roads;
list<float> flat_roads <- list(cell) collect each.road;
// Alternatively, flatten the spatial snapshot explicitly:
list<float> flattened <- list(cell collect each.road);
```

`collect` on a statically known grid species returns a matrix with the grid's column and row
counts. `each` is a cell agent, and `result[col, row]` contains the expression's value for
the cell at `grid_x = col`, `grid_y = row`. These are zero-based grid indices, not world
coordinates. Expressions are evaluated in row-major order, once per existing cell; missing
cells receive the result content type's default value. The matrix is a snapshot, not a live
view, and container-valued attributes are not deep-copied.

The matrix element type is inferred from the expression: integer, float, boolean, color,
string and container-valued expressions retain their types. Direct accesses such as
`cell collect each.road` (including named iterators, `cell collect (c: c.road)`) use optimized
attribute extraction, as does the equivalent `cell[road]`. Arbitrary expressions use normal
per-cell evaluation, for example `cell collect (each.road * each.capacity)`.

Float attribute snapshots are backed internally by a field while retaining the inferred
`matrix<float>` type. Thus `field r <- field(cell[road]);` reuses the extracted field without
copying its values. The equivalent direct-attribute `collect` uses the same representation.
Extraction still creates a snapshot, not a live view of the grid. Field spatial accesses use
the usual field world-coordinate conventions; `[col, row]` continues to use grid indices.

In `species[attribute]`, a bare identifier naming an attribute resolves against the statically
known species, even if a caller variable has the same name. The result is a
`list<attribute_type>`, or `matrix<attribute_type>` for grids. Unknown names are compiled as ordinary index expressions and
reported as errors if they are not valid caller variables either. Numeric and coordinate
indexing are unchanged: `cell[0]` and `cell[col, row]` still select cells.
To index when names collide, qualify the caller's attribute (for example, `road[self.linked]`
inside a road agent), parenthesize the index (`road[(linked)]`), or copy it to an intermediate
variable whose name is not an attribute of the indexed species (`int road_index <- linked;`
followed by `road[road_index]`). Brackets on lists, maps and matrices keep their existing meaning.

Lists of cells, filtered grids (`cell where ...`), ordinary species, and species expressions
without a statically known grid type still produce lists. Cast the source to a list to
preserve the old flat behavior, especially before list-only operators such as
`remove_duplicates` or functions taking lists. On an existing matrix, `collect` also preserves
dimensions; it does not flatten the matrix.

Assignments to species attribute brackets check that the attribute is writable and accepts the
supplied list or matrix element type. The right-hand expression is evaluated once in the caller's context
before writing. Use separate assignments for separate attributes:

```gaml
cell[road] <- roads;
cell[color] <- colors;
```

Every matrix must have exactly the grid's dimensions; nil matrices and mismatched dimensions
raise an error before any attribute is changed. Matrix positions map directly to grid indices.
Missing cells are skipped. Writes use normal attribute setters, preserving type conversion,
constraints and change notifications, with cells visited in row-major order. Each assignment
is checked independently; errors from an individual setter do not roll back earlier writes.
Reads are snapshots: modifying a separately stored list or matrix does not update the agents until it
is assigned back. Container-valued attributes are shallowly copied, not deep-copied.

The string-based grid `matrix_with` and `set_values` operators are removed. The dimensions-based iterator
`{columns, rows} matrix_with expression` is unchanged: its `each` denotes a coordinate point,
not a cell agent.

### 1.0 Convert models automatically first

The bundled translator applies common syntax changes, not every possible legacy spelling. Commit or
back up your models, select projects, folders or files in the navigator, and choose **Convert to GAMA 2026
syntax...**. It rewrites `.gaml` and `.experiment` files **in place** (editor Undo cannot revert it).
Besides syntax, the translator replaces `permanent` with `output of: experiment` and adds
`of: experiment` when it can identify an unambiguous experiment parameter. Quoted experiment and
display names are retained rather than renamed automatically, so references and distinct names cannot
silently change.

The converter adds a general `TODO GAMA 2026` migration reminder to every processed GAML file and
additional reminders for constructs that may need manual work. These are review prompts, not proof
that a particular change is necessary or that every affected expression was found. Review the diff
and each reminder against this guide, remove the comments when finished, validate the models and run
their experiments. While comments remain, rerunning does not duplicate them; after removal, running
the converter again will add applicable reminders again. The menu is available for files requiring
either conversion or review, including mixed selections.

The converter only edits `.gaml` and `.experiment` files. Java plugins, Python and TypeScript clients, saved
simulations, OBJ data and packaged models must be reviewed separately; the general reminder points
to this guide but does not inspect or convert those artifacts.

### Action declarations, calls and legacy statements

Explicit `action` declarations require parentheses, even when empty. Older typed actions without
parentheses can still be accepted with a warning; body-level `arg` declarations are compilation
errors. Parenthesized signatures already existed in GAMA 2025-06.

```gaml
// Before
action move {
    arg target type: point;
    arg distance type: float default: 1.0;
    location <- location + (target - location) * distance;
}
int compute { return 1; }

// After
action move(point target, float distance <- 1.0) {
    location <- location + (target - location) * distance;
}
int compute() { return 1; }
```

These examples show required changes alongside optional modernization:

```gaml
// Before
do move with: [target::{0, 0}];           // legacy action arguments
do action: move with: [target::{0, 0}];
do move with: [target::{0, 0}, distance::2.0];
set n value: 5;                   // removed: compilation error
let n type: int value: 5;         // still supported
list values of: int;              // still supported
create people number: 10 with: [age::20];   // deprecated, still accepted

// After
do move(target: {0, 0});
do move(target: {0, 0});
do move(target: {0, 0}, distance: 2.0);
n <- 5;
int n <- 5;                        // optional modernization
list<int> values;                  // optional modernization
create people(age: 20) number: 10; // preferred; review before changing
```

`do move;` still parses with a warning; `do move();` is preferred. Direct argument facets such as
`do move distance: 2;` also warn: use `do move(distance: 2);`. Facets after a parenthesized `do` or
`invoke` call, such as `do move() distance: 2;`, now cause a compilation error because they were
ignored. Move action arguments inside the parentheses, separating them with commas. The converter
marks remaining facet-based calls for review rather than rewriting `with:` automatically. The
functional call and generic list forms were already available in 2025-06. Arguments now evaluate in
the caller's scope; do not rely on an evaluation order between argument expressions with side effects.

Some explicit default facets accepted by the 2025-06 grammar are no longer accepted in those
positions. The converter flags these for manual correction when found:

```gaml
// Before                         // After
if condition: ready { ... }       // if ready { ... }
return value: result;             // return result;
solve equation: growth;           // solve growth;
experiment name: main type: gui { ... } // experiment main mode: gui { ... }
```

Likewise, remove the leading `name:` from species, grid, experiment, display and action headers.
Other constructs, including reflexes and `let`, can still use `name:` as a facet; it is not
globally removed.

### 1.1 Arrow (`->`) expressions — braces removed

The outer curly braces around the expression of a `->` (computed attribute) are no longer valid.
This concerns only the expression wrapper, not statement blocks or point literals. The unbraced
form already worked in 2025-06.

```gaml
// Before
float doubled -> {value * 2};

// After
float doubled -> value * 2;
```

### 1.2 `diffuse var:` and `transition to:` remain valid

No migration is needed for either facet. `diffuse var: heat ...;` remains valid (`var:` may also
be omitted), and an FSM transition still requires `transition to: idle ...;`. The converter leaves
both unchanged.

### 1.3 `image` display layer → `picture`

The `image` keyword inside `display` blocks has been renamed to `picture` to better reflect its purpose and avoid confusion with the `image` type.

```gaml
// Before
display my_disp {
    image "background.jpg";
}

// After
display my_disp {
    picture "background.jpg";
}
```

### 1.4 Display and experiment identifiers and titles

Displays and experiments can use a **programmatic identifier** and a separate **UI label**.
Quoted names remain accepted; renaming them is optional.

```gaml
// Before
display "3 Simulations" { ... }

// After
display _3_Simulations title: "3 Simulations" { ... }
```

> **Rule of thumb:** Prefer a valid identifier (no spaces, no special characters) immediately after `display` or `experiment`, and use `title:` for the human-readable label. Quoted names remain accepted, and a `title:` is only needed when the label differs from the identifier. The converter keeps quoted names and adds a review comment. If you rename one manually, check for collisions and update references, including in headless scripts and GAMA Server clients.

### 1.5 Action `with:` arguments and map-valued facets

For action calls, move legacy `with:` arguments into the call itself:

```gaml
// Before
do my_action with: [agents::ag, values::[1, 2, 3]];

// After
do my_action(agents: ag, values: [1, 2, 3]);
```

The converter leaves action `with:` facets intact and adds a review comment: without resolving the
action's signature, it cannot distinguish a 2025-06 argument list from an actual argument named
`with`. In the latter case use `do my_action(with: [key::value]);` instead. Review computed keys,
extra facets and positional arguments as well. Parenthesized calls already existed in 2025-06.

Older block-style calls also need their `arg` values moved into the parentheses:

```gaml
// Before
do move { arg distance value: 2; }

// After
do move(distance: 2);
```

The converter flags these calls for review rather than rewriting the block.

The former `returns:` facet no longer captures a `do` result. Assign the action call instead,
using the action's return type and the appropriate receiver:

```gaml
// Before
do count returns: n;

// After
int n <- self.count();
```

The converter preserves and flags `returns:` for review.

Older action-operator forms also need an explicit receiver and functional arguments:

```gaml
// Before
int n <- self calculate [factor::2];
int m <- calculate(self, [factor::2]);

// After
int n <- self.calculate(factor: 2);
int m <- self.calculate(factor: 2);
```

The converter flags possible legacy calls involving `self` or `myself`; check other receivers too.

This is **not** a global `with:` replacement. `user_command ... with: [arg::value]` still takes
a map, and exploration `with:` can contain lists of parameter maps. `create ... with:` also
accepts a map, although it is deprecated in favor of functional creation. Leave these maps and
their `::` pairs intact unless you deliberately migrate the enclosing statement.

---

### Other layer and ownership facets

The [selector table](#replacing-type-facets) lists `type:` replacements. **Convert to GAMA 2026
syntax...** also updates these constructs in `.gaml` and `.experiment` files:

| Declaration | Before | After |
|---|---|---|
| Graphics or overlay layer | `content_coordinates:` | `referential:` |
| Experiment-owned output | `permanent { ... }` | `output of: experiment { ... }` |
| Experiment attribute parameter | `parameter "Setting" var: setting;` | `parameter "Setting" var: setting of: experiment;` |

Genuine typing facets are not renamed. The converter inserts `TODO GAMA 2026` comments beside
duplicate or conflicting facets, unresolved parameter owners and parameter callbacks, explaining
why they need review. Search for these comments, decide how each construct should behave and remove
the comments when finished. Re-running the converter does not duplicate them. If parsing fails
after the earlier rewrites, a file-level comment asks the modeller to fix the syntax and rerun;
the converter removes that comment once the file parses.

Parameter ownership is inferred only from unambiguous attribute declarations in the same experiment
or its same-file parent experiments. Where a simulation attribute has the same name, the converter
preserves the former simulation-first resolution rather than guessing; imported models and
standalone experiments require review because their simulation declarations are not in the file.
Global skills or architectures also require review because they can contribute simulation attributes.
Explicit owners are never overridden. `permanent` blocks retain their facets, contents and
experiment-wide lifetime when rewritten.
The converter also adds file-level reminders for ownership, display coordinates, container and grid
semantics, charts, controls, removed preferences, SQL, XML, string indices, matrix concatenation,
reproducibility and operators when relevant constructs are present. It marks each overlay and each
statement using `#display_width` or `#display_height` for
coordinate review. On simulation-owned outputs and commands, it also flags unqualified names that
match experiment attributes or actions declared in the file, as well as common experiment control
names. It also flags names matching same-file global attributes, actions or populations in
experiment-owned code and experiment facets. Such matches are candidates, not proven errors: local
shadowing and nested `ask` contexts can change their meaning. Choose between output locals,
`experiment.` and an experiment owner based on the intended lifetime and behavior; use an explicit
simulation reference where experiment-owned code needs simulation state.

The converter does not link imported models or resolve extension-contributed declarations. It adds
an additional output/command reminder when imports, a standalone experiment or an unresolved parent
could hide declarations, and an experiment-level reminder when imports, inheritance or global skills
and architectures may hide owner declarations. Validate compiler diagnostics and review contexts even
when no specific reference is marked; the reminders cannot identify every affected expression or
external dependency.

### 1.6 `overlay` layers — consistent position, size and contents

The `position` and `size` facets of `overlay` are now interpreted identically by 2D (java2D) and 3D (opengl) displays, and follow their documentation (issues #354, #589, #656, #997):

- Each coordinate is interpreted independently: a coordinate written with `#px` is a number of pixels of the view, a value in [0,1] (in [-1,1] for the position) is a fraction of the view, and a larger value is in model units. For instance, in `size: {2000, 32#px}`, only the height is in pixels.
- Negative positions are counted from the right (resp. bottom) border of the view.
- Small pixel sizes (e.g. `{5#px, 5#px}`) are no longer turned into a fraction of the view in 3D displays, and 3D overlays are no longer shrunk by 10%.
- Overlays are recomputed when the view is resized (e.g. after switching to full screen).
- Inside the overlay, `#px` is always one pixel of the view, whatever the size of the overlay, and model units are scaled as in the view (previously, in 2D displays, they were scaled according to the width of the overlay).
- Pixels here are logical window pixels, not physical backing pixels. OpenGL uses the native surface's actual scale when moving between monitors with different DPI; a `40#px` element keeps its logical size, although its physical pixel count can change.

```gaml
overlay position: {10#px, 10#px} size: {200#px, 100#px} background: #white {
    draw "Cycle: " + cycle at: {20#px, 30#px} color: #black;
}
```

> **Action needed:** none for overlays whose contents are drawn with `#px`. Models that draw the contents with model units in an overlay smaller than the view (e.g. `at: location / 3`) may need to express these coordinates in pixels.

---

### Display dimensions and mouse coordinates

`#display_width` and `#display_height` always describe the **visible viewport in logical pixels**,
independent of zoom, layer coordinate mode and overlay size. In graphical scopes, including `event`
callbacks, they use the originating display. Outside graphics they use the frontmost display, or
return `0` when none exists. Dimensions are read when the expression is evaluated; unlike mouse
positions, they are not captured in the event snapshot.

**Breaking behavior change:** in world contexts these constants previously described the displayed
world's pixel extent. Review calculations that relied on that extent or its variation with zoom.
Viewport dimensions multiplied by `#zoom` are not generally equivalent to the old values:
aspect-ratio fitting, letterboxing and camera projection also affect the world.
`#px` still depends on the evaluation context: it is `1` in screen contexts and converts a
logical pixel to model units in world contexts. Stored numbers do not retain coordinate metadata.

Prefer these explicit mouse names in new or migrated models:

| Referential | Preferred name | Other supported names |
|---|---|---|
| World/model units | `#mouse_location_in_world` | `#user_location`, `#user_location_in_world`, legacy `#mouse_world_location` |
| Viewport logical pixels, from the top-left | `#mouse_location_in_display` | `#user_location_in_display`, legacy `#mouse_screen_location` |

The legacy mouse names remain aliases; replacing their spelling is optional and does not change
behavior. Mouse-event callbacks read the originating event's captured position with every alias.
Viewport mouse positions are not overlay-local positions.

For example, normalize a mouse position within the viewport using matching units:

```gaml
event #mouse_move {
    point mouse = #mouse_location_in_display;
    if (#display_width > 0 and #display_height > 0) {
        write {mouse.x / #display_width, mouse.y / #display_height};
    }
}
```

Use `#mouse_location_in_world` instead for comparisons with agent locations or world geometry.
An event block does not inherit a drawing layer's referential, and ordinary point arithmetic does
not convert between world and viewport coordinates. For layer placement and contents, see the
[display-coordinate guide](gama.documentation/files/input/markdown/DisplayCoordinates.md).

---

### Map order for OpenGL displays

Flat maps and map-like environments can avoid depth-buffer conflicts between overlapping
elements by opting into **map ordering**. Both OpenGL backends then draw world layers,
traces and drawings in their existing traversal order, with later fragments covering or
blending over earlier fragments instead of competing for depth.

To enable it for a specific display, add the facet to the display declaration:

```gaml
display my_map renderer: opengl map_order: true {
    species roads;
    species buildings;
    species people;
}
```

Alternatively, enable **Displays > OpenGL Rendering Properties > In OpenGL, draw world
layers in map order instead of using 3D depth** in preferences. This applies to OpenGL
displays without an explicit `map_order:` facet, including existing models without code
changes. The preference defaults to `false`. An explicit facet takes precedence:
use `map_order: false` on a 3D display to retain depth-based rendering when the global
preference is enabled. Java2D displays are unaffected.

**Action needed to use the improvement:** choose the display facet for portable,
per-model behavior or the preference for a local default. Review drawing order first:
a later background or polygon can cover an earlier agent, regardless of elevation.
Map ordering disables depth testing and writes for world drawings, including faces and
mesh cells within a drawing; it is therefore unsuitable for scenes that depend on
physical 3D occlusion. It does not change model coordinates or camera projection, and
camera clipping still applies. Screen layers retain their existing handling. Picking
follows map order, with backend-specific limitations described in the
[display-coordinate guide](gama.documentation/files/input/markdown/DisplayCoordinates.md#map-ordering-in-opengl).

Even without map ordering, legacy OpenGL orthographic displays now use the same camera-depth
direction as perspective and OpenGL4. Existing overlapping geometry may consequently look
different; review displays that relied on the former depth behavior.

---

### OBJ geometry conversion

When an OBJ file is read as GAML geometry, its face buffer now contains **one complete polygon
per OBJ face**. Previously it also contained incomplete polygons created while collecting each
face's vertices. Models that relied on the former geometry count or those intermediate polygons
must be updated; models that only draw the OBJ file directly do not need a syntax change.
OBJ bounds are now obtained without constructing all face geometries, and invalidating the file
clears its parsed data so the next access reloads it.

---

### 1.7 Charts — body re-evaluated at every step, legends no longer identify series

The body of a `chart` was only executed once, when the chart was created; only the `value` of its data was then re-evaluated. It is now re-evaluated at every step (#403):

```gaml
chart "Rewards" kind: series {
    if (cycle > 1) { data "Instant reward" value: reward color: #blue; }   // now appears at cycle 2
    data "period " + (cycle div 10) value: reward;                       // a new series every 10 cycles
    loop g over: groups { data g.name value: g.reward; }                 // follows the current groups
}
```

- A series is identified by the statement declaring it and by its current legend. A new legend creates a new series.
- A series that is not declared at some step is **frozen** in `series`, `xy`, `scatter` and `heatmap` charts (its history is kept and it resumes if it is declared again), and **removed** in `pie`, `histogram`, `radar` and `box_whisker` charts.
- Legends are only displayed names (#785): two `data "a"` statements now produce two series (previously, the second replaced the first), and duplicated category labels are no longer merged.

> **Action needed:** none for charts whose body only contains `data`/`datalist` statements with constant legends. Charts whose legends depend on changing expressions (e.g. `data "value at " + cycle ...`) now create a new series at each change: use a constant legend to keep a single series. Models relying on duplicated legends to merge series must use a single `data` statement.

### 1.8 Execution controls: `pause`, `resume` and `paused`

Pausing and resuming are experiment controls. The simulation-side `pause` / `resume` actions are
deprecated delegates, and the simulation `paused` attribute is deprecated and read-only (assigning it
is now a compilation error; its former setter did nothing).

```gaml
// Before (in global or a species)
reflex stop when: cycle = 100 { do pause; }
reflex restart when: ready { do resume; }
paused <- true;

// After
reflex stop when: cycle = 100 { ask experiment { do pause(); } }
reflex restart when: ready { ask experiment { do play(); } }

// Reading the state
bool scheduler_paused <- experiment.is_paused;        // same as experiment.status = "PAUSED"
bool held_by_user <- simulation.is_on_user_hold;      // user-interaction hold only
```

### 1.9 Removed preferences: spatial-index synchronization and parallel simulations

These preferences no longer exist; delete reads, assignments and save/restore code that use them.

| Removed | Replacement |
|---|---|
| `gama.pref_synchronize_quadtree` | None: synchronization is now decided automatically for each simulation |
| `gama.pref_parallel_simulations` | Experiment facet `parallel:` (`false`, `true` or a maximum number of concurrent simulations) |
| `gama.pref_parallel_simulations_all` | Batch facet `group_parameter_sets:` (now `true` by default in GUI and headless) |

```gaml
// Before
global {
    init {
        gama.pref_synchronize_quadtree <- true;
        gama.pref_parallel_simulations <- false;
    }
}

// After: nothing for the spatial index; scheduling is set on the experiment
experiment explore mode: batch parallel: false group_parameter_sets: false { ... }
```

Experiments without `parallel:` now use the configured thread count (four by default), except headless
non-batch experiments. GUI batches that relied on the former default of `pref_parallel_simulations_all`
(`false`) should add `group_parameter_sets: false` to keep evaluating one parameter set at a time.

### 1.10 Operator and data semantics

**Numeric loop direction (#1361).** `from:` and `to:` remain inclusive, and an omitted
`step:` still chooses +1 for ascending bounds or -1 for descending bounds. An explicit
positive step with descending bounds, or negative step with ascending bounds, now executes
zero iterations instead of running away from the destination:

```gaml
loop i from: 0 to: -1 { write i; }          // 0, -1 (unchanged)
loop i from: 0 to: -1 step: 1 { write i; }  // no iterations (fixed)
loop i from: 0 to: 3 step: -1 { write i; }  // no iterations (fixed)
loop i from: 0 to: 5 step: 2 { write i; }   // 0, 2, 4; no forced final value
```

For potentially empty lists, use `loop item over: items` when indices are unnecessary.
Otherwise, use `loop i from: 0 to: length(items) - 1 step: 1 { ... }`.
Without the explicit positive step, an empty list gives the descending range `0, -1`,
not an empty range. Reverse indexing similarly needs an explicit `step: -1`.
Use explicit positive steps for row/column index loops over possibly empty matrices too.

Equal bounds still execute once, whatever the step. With unequal bounds, `step: 0` repeats
the initial value until interrupted, for example by `break`. The bounds and step are evaluated
once before iteration: changing their source variables or assigning to the loop variable in
the body does not change the internal progression. Use `while:` when the progression must
be controlled dynamically. Integer iteration now stops rather than wrapping around at integer
limits. Floating-point iteration still follows ordinary rounding: the destination is visited
only if reached, and a step too small to change the counter can prevent progress.

**`ceil` returns an integer.** `ceil(4.2)` is now `5` (an `int`), not `5.0`. Cast explicitly where a
float is required (`float(ceil(x))`); `ceiling` is an equivalent spelling.

**Geometry `envelope` attribute is deprecated.** Use the operator form, e.g. `envelope(shape)` instead
of `shape.envelope`.

**Mesh sources:** bare names such as `mesh terrain;` now use normal variable resolution. Ensure the
name refers to a declared field, grid or file; an unknown name is an undefined-variable error.

**Database skill:** replace `skills: [SQLSKILL]` with `skills: [sql]`.

**SQL results are dataframes** (`gama.extension.database`, including `AgentDB`). `select` no longer
returns `[column names, column types, rows]`, and `insert` replaces `columns:` / `values:` with a single
`data:` argument (a positional list, a named map, or a dataframe for batch insertion). `create ... from:`
on SQL results uses column names.

```gaml
// Before
list<list> result <- select(params: PARAMS, select: "SELECT name, age FROM people");
list<list> rows <- result[2];
do insert(params: PARAMS, into: "people", columns: ["name", "age"], values: ["Ann", 32]);

// After
dataframe result <- select(params: PARAMS, select: "SELECT name, age FROM people");
list<string> names <- result column_at "name";
list first_row <- result row_at 0;
do insert(params: PARAMS, into: "people", data: ["name"::"Ann", "age"::32]);
```

**XML:** `xml_file(...).contents` is now the root element, not a map of raw file lines. It has
`name`, `attributes`, `text` and `children` keys; child elements are maps with the same structure.

```gaml
xml_file config <- xml_file("config.xml");
map<string, unknown> root <- config.contents;
map<string, string> attributes <- map(root["attributes"]);
list<map<string, unknown>> children <- list(root["children"]);
write root["name"];
```

Update code that indexes XML by line. This representation is not lossless: comments, processing
instructions, surrounding text whitespace and mixed-content ordering are not preserved. See the
[XML example](gama.library/models/Data/Data%20Importation/models/XML%20File%20Import.gaml).

**Unicode strings:** lengths and indices now count Unicode code points, not UTF-16 code units.
Review stored indices and expected results for strings containing supplementary characters, including
uses of `length`, `at`, `index_of`, `last_index_of` and `copy_between`.

**Matrices and statistics:** `append_horizontally` now appends columns. Use `append_vertically`
if the intended result is concatenated rows. Pearson `correlation` has been corrected; review
expected results and thresholds that depended on the former calculation.

**Random reproducibility:** assigning `rng_usage` now resets and advances the generator to an
**absolute** raw-draw position instead of advancing relative to its current position. This does
not restore cached Gaussian values, and the threaded generator cannot be restored this way.
Latin-hypercube designs can also differ from 2025-06 for the same seed. Preserve old generated
plans or regenerate and revalidate them; unchanged legacy `rnd` calls retain their seeded sequences.
Nearest-neighbor ties can also consume random draws in a different order in the spatial index.

**Lists and maps:** see [absence is not emptiness](#lists-and-maps-absence-is-not-emptiness-765).
**Binary saves:** see [binary serialization compatibility](#binary-serialization-compatibility).

### 1.11 Interaction, packaging and clients

- **macOS 3D camera modifier:** in OpenGL and OpenGL4, camera navigation that used CTRL now uses
  **CMD** on macOS. CTRL becomes available to model keyboard events. Windows and Linux keep CTRL.
- **Keyboard combinations** (`event "ctrl+shift+a"`, `event #cmd + "+" + #enter`) are additive: existing
  single-key events are unchanged. The modifier set must match exactly, and the block runs on the
  output's owner like any other event (see [Case 5](#case-5-display-event-layers-and-overlay-ui-controls-ui_button-ui_slider-)).
- **Playable packages:** `.gamx` is now the playable-package extension and `.gamp` the editable
  project archive. Rename playable packages previously exported as `.gamp` to `.gamx`; their contents
  are compatible.
- **Experiment files:** standalone experiments and library examples now use `.gaml`. `.experiment`
  files remain supported.
- **Desktop server:** server mode defaults to off for new preferences. Enable **Network → Server
  mode → Enable GAMA server mode** if clients need to connect.
- **GAMA Server status options (breaking):** the `load` option `simulation_status` now controls lifecycle
  `SimulationStatus` notifications and defaults to `true` (they were previously always sent). Status-bar
  messages (`SimulationStatusInform`, `SimulationStatusError`, `SimulationStatusNeutral`) are now enabled
  with `platform_status` (default `false`). The old `status` load option is accepted only as a deprecated
  alias when `simulation_status` is unset. If you used `status` for the status bar, replace `"status": true`
  with `"platform_status": true`, or remove `"status": false` to keep lifecycle notifications enabled.
  Use `"simulation_status": false` to disable lifecycle notifications. Replace
  `simulation_status_subscribe`/`simulation_status_unsubscribe` with
  `platform_status_subscribe`/`platform_status_unsubscribe` only where they were used for status-bar forwarding.
  The `simulation_status_*` commands now apply to lifecycle notifications and can be sent by any connection.
- **Python client (`gama_client` 2.0):** `GamaBaseClient` is renamed `GamaAsyncClient`, whose
  fire-and-forget methods take an `_async` suffix. In `GamaSyncClient`, plain methods now block until the
  server answers; use the `_awaitable` variants inside `asyncio` code. Python ≥ 3.10 is required.
- **TypeScript / JavaScript client (`@gama-platform/gama-client` 3.0):** replace `disconnectGama`
  with `closeConnection()`. Command answers are `GamaMessage` objects rather than strings; update
  response handling accordingly. These client files are outside the GAML converter's scope.

---

## 2. Java Annotations — Import Path Changed

All GAML-related Java annotations have moved to **top-level** interfaces in `gama.annotations`. Update your imports accordingly.

```java
// Before
import gama.annotations.precompiler.GamlAnnotations.operator;
import gama.annotations.precompiler.GamlAnnotations.skill;

// After
import gama.annotations.operator;
import gama.annotations.skill;
```

**Complete list of affected annotations:**

`@action`, `@arg`, `@constant`, `@display`, `@doc`, `@example`, `@experiment`, `@facet`, `@facets`, `@file`, `@getter`, `@inside`, `@listener`, `@no_test`, `@operator`, `@setter`, `@skill`, `@species`, `@symbol`, `@test`, `@type`, `@usage`, `@variable`, `@vars`

**Also note:** `IKeyword` has moved:

```java
// Before
import gama.core.common.interfaces.IKeyword;

// After
import gama.annotations.constants.IKeyword;
```

### Temporary-declaring facets: replacing `NEW_TEMP_ID`

`IType.NEW_TEMP_ID` has been removed. Declaring a temporary identifier and describing its
type are now independent: set `declares_new_temp = true` on the `@facet`, then use `type`,
`of` (container contents), and `index` (container keys) to describe the variable.

```java
// Before: the compiler needed statement-specific rules to determine the variable type.
@facet(name = IKeyword.RETURNS, type = IType.NEW_TEMP_ID, optional = true)

// After: a fixed list<float>, as used by benchmark returns:.
@facet(name = IKeyword.RETURNS, declares_new_temp = true,
       type = IType.LIST, of = IType.FLOAT, optional = true)

// After: a list of the statement's selected species, as used by create returns:.
@facet(name = IKeyword.RETURNS, declares_new_temp = true,
       type = IType.LIST, of = ITypeProvider.STATEMENT_TYPE, optional = true)
```

Use `gama.api.gaml.types.IType` and `gama.annotations.support.ITypeProvider`.
Every declaring facet must specify **exactly one** outer type. `of` alone does not imply
a list: use `type = IType.LIST` explicitly. A fixed map, for example, uses
`type = IType.MAP, index = IType.STRING, of = IType.FLOAT`.

Two contextual providers can be used in any of `type`, `of`, and `index`:

| Provider | Meaning | Existing uses |
|---|---|---|
| `STATEMENT_TYPE` | The computed type of the statement, including its species/target facets | Contents of the result lists from `create`, `capture`, `release`, and `migrate` |
| `INFERRED_TYPE` | The statement's declared type, or its existing value/iteration inference when no type is declared | `let`, `loop`, `arg`, and `user_input` temporary variables |

`INFERRED_TYPE` retains nested container parameters, such as `list<list<int>>` or
`map<string, list<float>>`. Do not substitute `OWNER_TYPE`: that existing provider refers
to an owning species/operand, not the statement's computed type. Other negative provider
IDs are not supported on temporary-declaring facets.

The annotation controls identifier handling and **static typing**, not runtime assignment.
A statement implementation must still create and populate its temporary in the matching
runtime scope. For a result that must remain visible after a sequence, initialize the
variable in the enclosing frame before entering the sequence's own scope.

**Action needed:** migrate affected annotations, rebuild `gama.annotations` and
`gama.processor`, then clean/rebuild dependent bundles so their generated `GamlAdditions`
use the new metadata. Custom implementations/callers of `IArtefactFactory.createFacetArtefact`
must pass the new `declaresNewTemp` boolean; custom facet artefacts must expose their raw
content/key descriptors through `getContentTypeProvider()` and `getKeyTypeProvider()`.
Ordinary expression facets keep `declares_new_temp = false` (the default).

---

### Facet compilation contexts for plugin developers

The `context` member of `@facet` declares **where an expression is compiled**:

```java
import gama.annotations.facet;
import gama.annotations.constants.IKeyword;
import gama.api.gaml.types.IType;

@facet(name = IKeyword.MINIMIZE, type = IType.FLOAT, optional = true,
       context = facet.Context.MODEL)
```

`ENCLOSING` is the default and preserves the ordinary enclosing context. `MODEL`
resolves names and species-relative types against the enclosing model while
retaining the declaration's structural parent. It is per facet: do not switch
an entire batch method to the model context, because its configuration facets
are experiment expressions. `MODEL` does not mean “whatever simulation is
currently selected”, and is not an implicit `ask` or a runtime scope switch.
`CALLER` and `CALLEE` are not currently supported values.

The annotation processor passes non-default context metadata through
`AbstractGamlAdditions` and `IArtefactFactory` into `IArtefact.Facet`; the
compiler's `SymbolDescription.getFacetCompilationContext` uses it when
compiling ordinary expression facets. Labels are handled as labels, not as
ordinary compiled expressions. `IDescription.getEnclosingDescription()` is
still the structural parent; `getEnclosingContext()` controls expression
lookup and typing. Do not change structural ancestry merely to resolve a
facet against a model. `remote_context` is a different mechanism: it describes
the target of a remote statement and its `self`/`myself` relationship.

The symbol implementation is responsible for matching runtime evaluation to
the declared compilation context. For result facets, use the scope of the
specific simulation whose result is being collected, not the experiment scope
or a global/frontmost scope. The batch implementation evaluates fitness and
reads tracked attributes on the completed simulation's thread and scope.
`outputs:` extracts names from its list entries; it is not a general expression
evaluator. The experiment's `until:` and `record:` use the same `MODEL`
metadata, but are evaluated at their respective stop and recording points.

Optimization configuration is initialized with the batch experiment scope
through `initializeFor`, rather than the globally current scope during
construction. This occurs before the experiment's GAML `init` behavior; do not
rely on values assigned there when initializing those configuration facets.
Overrides of `initializeFor` must preserve the superclass initialization.

Rebuild the annotation processor and regenerate the declaring bundle's GAML
contributions after changing facet metadata. Existing factories and facet
artefacts default to `ENCLOSING`; a custom `IArtefactFactory` must implement
the context-aware overload and return a facet whose `getCompilationContext()`
reports `MODEL` when it supports that context. The default overload explicitly
rejects unsupported non-default contexts instead of silently compiling them as
`ENCLOSING`. Inspect generated contributions when diagnosing incremental
annotation processing.

Experiment `user_command` ownership is a separate, dynamic-by-declaration
rule: `of:` changes the command description's enclosing lookup context, its
body and its passed arguments. Its structural parent stays the experiment.
At runtime, dispatch on the selected owner and use that owner's scope; preserve
caller arguments when crossing scopes. The parameters panel dispatches on the
selected experiment or simulation executor. A simulation-scoped invocation
retains that simulation; an experiment-scoped invocation resolves the current
simulation. Do not iterate over all simulations as an implicit fallback.

The experiment's `actions_context:` is distinct from facet metadata and command
ownership. `IExperimentDescription.actionsUseSimulation` identifies eligible
direct user-action declarations; `ActionDescription.getEnclosingContext`
selects model lookup while the structural parent remains the experiment.
`ActionStatement` dispatches on the receiving experiment's current simulation
using that simulation's scope. Caller arguments must be evaluated before the
scope change; defaults are evaluated in the action context. Preserve synthetic
callbacks, built-in actions and inherited declaration contexts.

Likewise, `ExperimentAgent.getPopulationFor` no longer forwards ordinary
model-species requests to its current simulation or fabricates an empty
population. It still handles its simulation population and directly imported
comodel-experiment populations. Resolve an ordinary population through the
intended simulation agent; `SimulationAgent.getPopulationFor` preserves the
simulation's species resolution. A known invalid `create` is rejected by
`CreateStatement` validation, but dynamic requests still need the runtime
guard. See the [experiment guide](EXPERIMENT_AGENT.md#experiment-and-simulation-contexts)
for model-facing behavior and compatibility.

---

## 3. `IAgent` Interface Changes

`IAgent` has been redesigned and moved to the `gama.api` module.

### What changed

| Aspect | Before | After |
|---|---|---|
| Package | `gama.core.metamodel.agent.IAgent` | `gama.api.kernel.agent.IAgent` |
| Extends | `IShape`, `IAttributed` | `IDelegatingShape` |
| Container type | `IContainer.Addressable<String, Object>` | `IContainer.ToGet<String, Object>` |
| `getLocation()` return type | `GamaPoint` | `IPoint` |
| `setPeers()` | Abstract interface method | Empty default method |

### Practical impact

- **Do not mutate agent attributes through the container interface.** Use proper variable evaluation via `scope.evaluate(expression, agent)`.
- **Location access is now interface-typed.** If you need a concrete `GamaPoint`, cast explicitly — but prefer working with `IPoint`.
- `getGeometry()` already returned `IShape` in 2025-06. `getPeers()` still returns an `IList`; the
  usual agent implementation returns a copy. Do not rely on the default `setPeers()` to change peers.

---

## 4. Population API Changes (`AbstractPopulation`)

### New base class

Population implementations can extend `gama.core.population.AbstractPopulation`, which centralises
common logic that was previously duplicated.

### `IPopulation` API changes

| Member | Change |
|---|---|
| `IsLiving` (nested predicate class) | **Removed** — inline the predicate in your own code |
| `createAgentAt(...)` | **Renamed** to `createAgentAtIndex(...)` |
| `createOneAgent(...)` | **Added** as a default method |
| `fireAgentsAdded(...)` | No longer a default method — must be implemented explicitly |

---

## 5. Package Mapping: `gama.api` Module

> **General rule:** Update imports for classes moved to `gama.api` using the tables below. Classes
> that remain in `gama.core` retain that dependency; replacing every package prefix mechanically is unsafe.

### 5.1 GAML Types → `gama.api.gaml.types.*`

`IType`, `ITyped`, `ITypesManager`, `Signature`, `GamaActionType`, `GamaAgentType`, `GamaBoolType`, `GamaColorType`, `GamaContainerType`, `GamaDateType`, `GamaDirectoryType`, `GamaFieldType`, `GamaFileType`, `GamaFloatType`, `GamaFontType`, and all other `Gama*Type` classes.

### 5.2 Java Data Structures → `gama.api.types.*`

| Category | Interfaces & Classes |
|---|---|
| Colors | `IColor`, `GamaColor`, `GamaColorFactory` |
| Dates | `IDate`, `GamaDate`, `GamaDateInterval`, `GamaDateFactory` |
| Files | `IGamaFile`, `GamaFile`, `GenericFile` |
| Fonts | `IFont`, `GamaFont`, `GamaFontFactory` |
| Geometry | `IShape`, `IPoint`, `IDelegatingShape`, `GamaPoint`, `GamaPointFactory`, `GamaShapeFactory`, `IShapeFactory` |
| Graphs | `IGraph`, `IPath`, `GraphObject`, `GamaGraphFactory`, `GamaPathFactory` |
| Lists | `IList`, `GamaList`, `GamaPairList`, `GamaListFactory` |
| Maps | `IMap`, `GamaMap`, `GamaMapFactory` |
| Matrices | `IMatrix`, `IField`, `GamaMatrixFactory` |
| Messages | `IMessage`, `GamaMessageFactory` |
| Pairs | `IPair`, `GamaPairFactory` |
| Topology | `ITopology`, `AmorphousTopology`, `GamaTopologyFactory` |

### 5.3 Expressions and AST → `gama.api.gaml.*` & `gama.api.compilation.*`

`IExpression`, `IStatement`, `IDescription`, `ISymbolDescriptionFactory`, `IExpressionFactory`, `ISyntacticFactory`

### 5.4 UI and Displays → `gama.api.ui.*`

`IGui`, `IDialogFactory`, `IStatusDisplayer`, `IConsoleListener`, `IDisplaySurface`, `IGraphics`, `IDisplayData`, `IChart`, `ILayer`, `ICameraDefinition`, `IDrawingAttributes`

### 5.5 Core Utilities → `gama.api.utils.*`

`FileUtils`, `GamaPreferences`, `StringUtils`, `JavaUtils`, `MathUtils`, `CsvReader`, `CsvWriter`, `IJson`, `IJsonObject`, `GamaRNG`, `RandomUtils`

---

## 6. Factory Pattern — Replace Inaccessible Constructors

Some formerly public constructors are no longer accessible outside their packages. Use the
corresponding factories where a constructor has become inaccessible.

> **Why?** Factories enforce correct type metadata and scope-awareness that constructors cannot guarantee.

| Type | Before | After |
|---|---|---|
| `IMap` | `new GamaMap(10, Types.STRING, Types.INT)` | `GamaMapFactory.create(Types.STRING, Types.INT, 10)` |
| `IPoint` | `new GamaPoint(1.0, 2.0)` | `GamaPointFactory.create(1.0, 2.0)` |

`GamaList` constructors were already protected in 2025-06, and `GamaListFactory` already existed.
For typed collections, supply the appropriate element types, e.g. `GamaListFactory.create(Types.STRING)`.

---

## 7. Casting — From `Cast` to `IType`

The static `Cast` utility class has been significantly reduced. Type-specific casting methods have been removed and are now handled by the `IType` implementations directly.

> **What remains in `Cast`:** Primitive conversions — `asInt`, `asFloat`, `asString`, `asAgent` — are still available at `gama.api.gaml.types.Cast`.

| Type | Before | After |
|---|---|---|
| `IPoint` | `Cast.asPoint(scope, obj)` | `Types.POINT.cast(scope, obj, null, false)` |
| `IList` | `Cast.asList(scope, obj)` | `Types.LIST.cast(scope, obj, null, false)` |
| `IMap` | `Cast.asMap(scope, obj, copy)` | `Types.MAP.cast(scope, obj, null, copy)` |
| `IShape` | `Cast.asGeometry(scope, obj)` | `Types.GEOMETRY.cast(scope, obj, null, false)` |
| `IMatrix` | `Cast.asMatrix(scope, obj)` | `Types.MATRIX.cast(scope, obj, null, false)` |

**Parameter guide for `IType.cast(scope, obj, param, copy)`:**

| Parameter | Meaning |
|---|---|
| `scope` | The current execution scope |
| `obj` | The object to cast |
| `param` | An optional type parameter (usually `null`) |
| `copy` | `true` to return a copy, `false` to allow returning the original |

---

## 8. Contributing models from a plugin

The `gama.models` extension point has been removed. A plugin now contributes models by shipping GAMA
projects in a conventional folder structure; the category is given by the folder, not by the project
nature:

```
my.plugin/
  models/
    Library/<GAMA project>/...
    Recipes/<GAMA project>/...
    Tests/<GAMA project>/...      (also Data, Demos, Tutorials)
```

Remove the `gama.models` contribution from `plugin.xml`, move the projects under the matching
`models/<category>/` folder, and make sure `build.properties` includes `models/`. The GAMA project
nature is now `gama.workspace.nature`; former nature ids are still recognised and migrated.

---

## 9. GAMA Server configuration API

Lifecycle and status-bar forwarding are now separate settings (see
[Interaction, packaging and clients](#111-interaction-packaging-and-clients)). In `gama.api.utils.server`:

| Before | After |
|---|---|
| `IServerConfiguration.hasStatus()` | `hasPlatformStatus()` for status-bar messages; `hasSimulationStatus()` for lifecycle notifications to the loading connection |
| Sending `SimulationStatus` to `getSocket()` | Send it to every connection returned by `simulationStatusRecipients()`, which also includes other subscribers |
| `new GamaServerExperimentConfiguration(socket, expId, console, status, dialog, runtime)` | `new GamaServerExperimentConfiguration(socket, expId, console, simulationStatus, platformStatus, dialog, runtime)` |

`GamaServerExperimentConfiguration` also provides `setSimulationStatusSubscription(socket, enabled)` and
`setPlatformStatusEnabled(enabled)`; copies made with `withExpId(...)` share the subscribers.
In `gama.headless`, `GamaServerExperimentJob` and `GamaServerExperimentController` now receive the
`GamaServerExperimentConfiguration` from the `load` request instead of a socket and individual flags.
