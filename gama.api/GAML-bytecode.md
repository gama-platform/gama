# What the GAML bytecode backend runs

The experimental backend runs inside GAMA. A compiled model can use generated JVM methods and ordinary GAMA statements in the same cycle. The backend switch (`-Dgama.bytecode=false` to disable it) does not change the GAML model format.

| Phase | Generated path | What stays in the runtime |
|---|---|---|
| Agent members | Eligible actions, `init` blocks, aspects, task bodies, BDI plan bodies, user panels and their commands can have methods on the generated agent class. | The statement still binds arguments, checks guards and controls its scope. Draw-only aspects still call the graphics scope's draw operation. Selecting plans, waiting for user input and custom Java behavior are not compiled into the agent class. |
| World cycle | The standard world with plain reflex control can dispatch ordered global updates, reflexes and live populations. | Global writes still go through their named setters. A custom step controls whether the built-in step runs. Clock, outputs, cancellation and population hooks remain runtime operations. |
| Scheduling | Eligible `frequency:`, `schedules:` and `parallel:` expressions can run against the actual host, not the scheduled agent. Multi-reflex dispatch can run inside an architecture or on a worker scope. | Schedules are evaluated when needed, not frozen at compile time. Parallel partitioning, scope forking, joining and failure propagation remain with the executor. |
| Java operators | Eligible processor-generated registrations identify the exact public Java overload. Generated code can invoke it with a typed method handle and retain proven primitive values at the call site. | Legacy and custom registrations, lazy operands and unsupported signatures retain their registered helpers. A typed call does not guarantee JIT inlining or a speedup. |

Species methods require an eligible generated Java base and attribute layout. Member lookup checks the receiver, model, statement and command array; ordinary dispatch remains available for other receivers. GAML `@no_compilation`, tracing and benchmarking exclude the new fast paths where applicable. When comparing execution modes, compare checksums as well as timings and record the backend setting.

For plugin developers: existing operator registrations remain compatible. To opt eligible operators into direct dispatch, rebuild the annotation processor (including the Eclipse processor JAR if applicable) and regenerate the bundle's additions. The current specialization covers eager static methods with one to four reference operands; primitive Java parameters, instance methods and lazy operators are not certified. No manual edit to generated registrations is needed.

## What survives a restart

Generated executables are reusable within their resolved model, not across JVMs. Their class data contains live statements, variable descriptors and method handles from the active bundles. Copying their `.class` bytes into a cache or JAR would not restore these bindings. There is no on-disk executable cache or standalone ahead-of-time model export.

A **headless launcher JAR** is a distribution option, not an executable cache. For a trusted project already packaged as `.gamp`, use a matching installation:

```sh
gama-headless.sh -package-launcher project.gamp model.jar
java -jar model.jar /absolute/path/to/gama-headless.sh new-run-directory -until-cycle 100
```

The Java 25 launcher above is for Unix/macOS. On Windows, use `gama-headless.bat -run-launcher-package model.jar -until-cycle 100`. GAMA compiles the packaged source on launch. Include model data, resolve project links and install the required plugins in the host; external GAML paths are not rewritten. Export rejects embedded plugins, unresolved links, dependency warnings and `.gamp` files larger than 64 MiB. Only execute trusted JARs and trusted models.
