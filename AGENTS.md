# GAMA Agent Guide

GAMA is an Eclipse 2026-03 RCP/OSGi and Xtext application built with Maven and
Tycho. See [.github/CONTRIBUTING.md](.github/CONTRIBUTING.md), especially its
guidance on runtime errors and warnings.

## Working practices

- Work in the existing checkout. Do not create worktrees, change branches,
  commit or push unless explicitly requested. Preserve unrelated local changes.
- When asked only to investigate, explain or propose, do not implement changes
  until requested.
- Do not leave newly added test files unless explicitly requested. Use focused
  existing non-UI checks where appropriate; leave UI testing to the user.
- Write code, identifiers, comments and documentation in English. Reply in the
  user's language.
- Top-level interfaces generally begin with `I`. Subinterfaces (interfaces
  declared inside another interface) do not use the `I` prefix; follow the
  existing parent-interface style.
- When changing behavior, add or update a short comment near the change if the
  reason is not evident from the code. Explain the constraint, edge case, or
  compatibility rule the change addresses, not what the code already says.

## Repository map

- `gama.annotations` defines GAML annotations; `gama.processor` generates
  registration code and tests from annotations.
- `gama.api` contains shared contracts and runtime services; `gama.core`
  implements the simulation engine and built-in GAML constructs.
- `gaml.grammar` contains the Xtext grammar and generator; `gaml.compiler`
  implements the compiler; `gama.ui.editor` provides editor features. The
  optional `gaml.bytecode.compiler` compiles
  GAML to JVM bytecode through the `gama.api.compilation.acceleration` SPI;
  GAMA must keep working by interpretation without it.
- `gama.ui.*` contains the RCP UI and display renderers; `gama.workspace`
  manages workspace models and projects.
- `gama.extension.*` contains optional extensions, `gama.library` contains
  models, `gama.headless` provides headless and server execution, and
  `gama.dev` provides development utilities.

Use current package and bundle names; do not use legacy `msi.gama.*` or
`ummisco.gama.*` package or bundle names for new code.

## Builds, generation and OSGi

- The platform builds and runs on JDK 25. `gama.annotations` and
  `gama.processor` must remain Java 21-compatible because the Eclipse annotation
  processor can run on Java 21. Use modern Java features where appropriate
  without introducing newer language features or APIs into those two bundles.
- The main reactor is `gama.parent/pom.xml`. It does not include
  `gama.annotations` or `gama.processor`: when these need rebuilding or
  installing, build them separately in that order, as in `travis/build.sh`.
  Eclipse's factory paths for `gama.api` and `gama.core` use
  `gama.processor/gama.processor.jar`; rebuild that jar when the processor
  changes. This Eclipse jar must include both processor and annotation classes,
  as specified in `gama.processor/Generate Processor.jardesc`: the factory path
  does not load `gama.annotations` separately. Do not replace it with Maven's
  processor-only jar from `gama.processor/target`.
- For a focused compile, select affected bundles and any modified upstream
  bundles explicitly: Tycho can otherwise resolve installed bundles instead of
  changed sources. Disable the Maven build cache to ensure a fresh compile. For
  example, after changes to both API and core:

  ```sh
  mvn -f gama.parent/pom.xml -pl ../gama.api,../gama.core \
    -am -DskipTests -Dmaven.build.cache.enabled=false compile
  ```

  Add `-o` only when the necessary dependencies are already cached.
- Regenerate `GamlAdditions` for bundles whose GAML annotations change; do not
  hand-edit generated registration code. Missing or incompatible API/core
  contributions can cause startup to exit with code 42.
- Declare bundle dependencies and package visibility in the relevant
  `META-INF/MANIFEST.MF`, and ensure third-party dependencies are available in
  the target platform. In particular, `gama.ui.display.opengl4` bundles and
  exports JOGL (`com.jogamp.*` / `jogamp.*`) for both OpenGL4 and the optional
  `gama.ui.display.legacy.opengl` plugin.

## GAML and runtime

- Use `IExpression<T>` when the Java evaluation result is known, and
  `IExpression<?>` for parsed GAML, dynamic operators and heterogeneous
  expression trees. The result parameter does not change `getGamlType()`,
  GAML coercion, or the possibility of `nil`.

- Inspect existing `gama.api` and `gama.core` examples before adding annotated
  constructs. Operators are `public static`; when context is needed, put
  `final IScope scope` first and use `scope.getRandom()` for simulation
  randomness. Document new operators with `@doc` and an illustrative
  `@example`; an example alone does not guarantee that a test runs.
- Skills extend `gama.api.kernel.skill.Skill`. Declare variables with `@vars`
  and `@variable`, using shared attribute-name constants in `@getter` and, for
  mutable variables, `@setter`. Actions use `@action`, accept
  `final IScope scope` and retrieve arguments from that scope.
- From Java, access attributes only through the scoped `IAttributed` API
  (`getAttribute(scope, name)`, `setAttribute`, `hasAttribute`, `getFloat`,
  `setFloat`...): on agents and objects it has GAML `obj.name` semantics, and
  inside a variable's own Java accessor it reaches that variable's storage.
  Do not use the deprecated no-scope or `*DirectVarValue`/`*AgentVarValue`
  methods in new code. Write `@getter`/`@setter` hooks only for genuine
  behavior (side effects, normalization, lazy initialization, computed
  values), never to forward to the variable's own storage; use
  `@variable(..., read_only = true)` instead of setters that ignore GAML
  writes. Hooks are framework entry points: Java code never calls them
  directly (that bypasses or duplicates their behavior) and does not add
  Java wrappers such as `getSpeed(agent)` around the scoped API. Removing a
  setter that only stores and notifies means initialization writes no longer
  trigger `on_change:` or listeners; a redeclared skill variable without a
  setter also inherits the setter of the skill it redefines
  (`TypeDescription.addOwnAttribute`). Declare per-agent skill state with
  `@variable(..., internal = true)` and a reserved `%%name%%`
  (`IAttributed.isInternalName`) so that it gets a slot, cannot collide with
  model attributes, and stays out of inspectors, attribute lists and exports.
  Filter user-facing attribute enumerations with `IVariable.isInternal()` or
  `IAttributed.withoutInternalNames`, expose agent maps to GAML through
  `IObject.getPublicAttributes()`, and keep it in `SerialisedAgent` snapshots.
- Declare skill variables that models may read but not assign with
  `@variable(..., read_only = true)` (checked by the GAML compiler and shown in
  the documentation); the skill writes them with the scoped API. Do not emulate
  read-only variables with no-op setters or thread-local flags.
- At GAML runtime, throw `GamaRuntimeException.error(...)` when an operation
  cannot safely continue. For recoverable conditions, follow the reporting and
  explicit fallback guidance in [.github/CONTRIBUTING.md](.github/CONTRIBUTING.md);
  constructing an exception does not itself report it.
- Keep experiment and simulation ownership distinct, including in
  multi-simulation and co-model contexts. Use `getEnclosingContext()` for
  expression lookup and typing, and `getEnclosingDescription()` for structural
  ancestry. Preserve caller locals, target `self` and caller `myself` in remote
  contexts; action arguments are evaluated in the caller's scope.
- Scope copies and forks can retain and synchronize execution frames. Clear
  short-lived copies/forks after their work and child tasks finish, using
  try-with-resources or `GAMA.releaseScope()`. Use `detachedCopy()` for
  long-lived scopes, or `copyForGraphics()` for graphics. Preserve persistent
  output locals and their live, description-bound storage across scope copies.
- Avoid unnecessary allocations and stream pipelines in per-agent or
  per-simulation-step hot paths; prefer primitive collections or GAMA
  `IList`/`IMap` factories where appropriate.

## Editor, UI and documentation

- Editor completion and hover must work on incomplete or uncompiled source; do
  not assume a compiled model is available. If the grammar changes, use the
  existing Xtext generator in `gaml.grammar` and review its generated artifacts.
- Update SWT widgets on the UI thread and follow existing resource lifecycle
  patterns. For backgrounds that must survive Eclipse CSS theming, use
  `GamaColors.setBackground(...)`.
- For display-coordinate changes, document defaults, units, reference frames
  and compatibility. Check the relevant renderers and keep the wiki's
  `DisplayCoordinates` and display-construction pages aligned where applicable.
- For user-visible language or behavior changes, update the relevant
  wiki documentation and, where appropriate, the wiki pages `Changelog`,
  `Migrating-from-2025-06` (models) and `Migrating-plugins-from-2025-06`
  (Java plugins). The wiki is the documentation reference. Keep migration
  converters consistent with the guide; flag intent-dependent migrations for
  modeler review rather than guessing.
