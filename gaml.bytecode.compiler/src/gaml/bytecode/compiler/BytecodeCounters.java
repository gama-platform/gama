/*******************************************************************************************************
 *
 * BytecodeCounters.java, in gaml.bytecode.compiler, is part of the source code of the GAMA modeling and
 * simulation platform (v.2025-03).
 *
 * (c) 2007-2026 UMI 209 UMMISCO IRD/SU & Partners (IRIT, MIAT, ESPACE-DEV, CTU)
 *
 * Visit https://github.com/gama-platform/gama for license information and contacts.
 *
 ********************************************************************************************************/
package gaml.bytecode.compiler;

import java.util.Comparator;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.LongAdder;

/**
 * ============================================================================ TEMPORARY INSTRUMENTATION —
 * LOCAL ONLY, DO NOT COMMIT ============================================================================
 *
 * <p>
 * (a) interpreted fallback statement executions per GAML statement keyword, (b) interpreted operator
 * helper invocations per operator name, (c) direct operator links declined at compile time per reason,
 * (d) compiled experiment step dispatches (world step and per-species batch) and (e) runtime species
 * resolutions performed by compiled statements, so a run can show where time still goes through the
 * interpreter while the bytecode accelerator is active and whether further model baking would pay off.
 * </p>
 *
 * <p>
 * Enable with the VM argument {@code -Dgama.bytecode.counters=true}. The summary is printed to {@code stdout} by
 * {@link BytecodeInstrumentation} when an experiment ends or stops and at JVM exit, so it appears right after the
 * run output (including benchmark reports). Each dump covers the data accumulated since the previous dump. When
 * disabled, the hot-path cost is one static boolean read per call.
 * {@code -Dgama.bytecode.profile=true} (the {@link BytecodeProfiler} sampling profiler) enables these counters
 * too, so one flag yields counts and timings together.
 * </p>
 *
 * <p>
 * <b>Removal instructions</b> (the whole instrumentation): delete this class, then the counter call emitted at the
 * top of {@code GamlBytecodeCompiler.emitFallbackStatement}, the {@code BytecodeCounters.declinedLink(...)} call in
 * {@code GamlBytecodeCompiler.tryEmitJavaOperator}, the {@code BytecodeCounters.operator(...)} lines in
 * {@code BytecodeRuntime.callUnary/callBinary/callTernary/callQuaternary}, the {@code BytecodeCounters.speciesLookup(...)}
 * line in {@code BytecodeRuntime.execCompiledCreate}, the {@code BytecodeCounters.experimentStep(...)} calls emitted at
 * the top of {@code GamlBytecodeCompiler.emitPopulationDispatch} and {@code GamlBytecodeCompiler.emitSpeciesStepBatch},
 * and the shutdown-hook block in {@code BytecodeCompilerActivator.start}. The companion sampling profiler lives
 * in {@link BytecodeProfiler}; its own call sites are listed in its class javadoc.
 * </p>
 */
public final class BytecodeCounters {

	/** System property that enables the instrumentation at class-load time. */
	public static final String PROPERTY = "gama.bytecode.counters";

	// TEMPORARY instrumentation: profiling implies counting, so the profile dump pairs with these tables.
	private static final boolean ENABLED = Boolean.parseBoolean(System.getProperty(PROPERTY, "false"))
			|| BytecodeProfiler.PROFILING;

	/** Statement keyword -> number of interpreted fallback executions. */
	private static final Map<String, LongAdder> STATEMENTS = new ConcurrentHashMap<>();

	/** "helper opName" -> number of interpreted operator helper invocations. */
	private static final Map<String, LongAdder> OPERATORS = new ConcurrentHashMap<>();

	/** "reason opName" -> number of direct operator links declined by the compiler. */
	private static final Map<String, LongAdder> DECLINED_LINKS = new ConcurrentHashMap<>();

	/** Dispatch kind ("world step" or "species step &lt;name&gt;") -> number of compiled experiment step dispatches. */
	private static final Map<String, LongAdder> EXPERIMENT_STEPS = new ConcurrentHashMap<>();

	/** Resolution source -> number of runtime species resolutions performed by compiled statements. */
	private static final Map<String, LongAdder> SPECIES_LOOKUPS = new ConcurrentHashMap<>();

	private BytecodeCounters() {}

	public static boolean isEnabled() {
		return ENABLED;
	}

	/** True when any table holds data since the last reset; used to skip empty dumps. */
	public static boolean hasRunData() {
		return !STATEMENTS.isEmpty() || !OPERATORS.isEmpty() || !DECLINED_LINKS.isEmpty() || !EXPERIMENT_STEPS.isEmpty()
				|| !SPECIES_LOOKUPS.isEmpty();
	}

	/**
	 * Clears every table after a dump, so a subsequent run in the same JVM starts from zero. Compile-time data
	 * (declined links) is cleared too: reloading a model recompiles it and records the declines again.
	 */
	public static void reset() {
		STATEMENTS.clear();
		OPERATORS.clear();
		DECLINED_LINKS.clear();
		EXPERIMENT_STEPS.clear();
		SPECIES_LOOKUPS.clear();
	}

	/**
	 * Records one execution of an interpreted statement fallback.
	 *
	 * @param keyword
	 *            the GAML keyword of the statement (never null; the compiler emits {@code "?"} for anonymous blocks)
	 * @param reason
	 *            the compile-time decline reason tag emitted by the compiler at the rejection site, so the dump
	 *            attributes each fallback to its cause
	 */
	public static void fallback(final String keyword, final String reason) {
		if (ENABLED) STATEMENTS.computeIfAbsent(keyword + " (" + reason + ")", k -> new LongAdder()).increment();
	}

	/**
	 * Records one interpreted operator helper invocation.
	 *
	 * @param helper
	 *            the helper category ("unary", "binary", "ternary", "quaternary")
	 * @param opName
	 *            the operator name used for error reporting
	 */
	public static void operator(final String helper, final String opName) {
		if (ENABLED) OPERATORS.computeIfAbsent(helper + " " + opName, k -> new LongAdder()).increment();
	}

	/**
	 * Records one direct operator link declined at compile time.
	 *
	 * @param opName
	 *            the operator name
	 * @param reason
	 *            why the compiler kept the interpreted helper for this operator
	 */
	public static void declinedLink(final String opName, final String reason) {
		if (ENABLED) DECLINED_LINKS.computeIfAbsent(reason + " " + opName, k -> new LongAdder()).increment();
	}

	/**
	 * Records one compiled experiment step dispatch. Only compiled batch dispatches are observed: simulations
	 * whose world step or species step stayed interpreted are not counted.
	 *
	 * @param kind
	 *            the dispatch kind ("world step" or "species step &lt;species name&gt;")
	 */
	public static void experimentStep(final String kind) {
		if (ENABLED) EXPERIMENT_STEPS.computeIfAbsent(kind, k -> new LongAdder()).increment();
	}

	/**
	 * Records one runtime species resolution performed by a compiled statement. This quantifies the species
	 * lookups that baking the species constant into generated code would remove.
	 *
	 * @param source
	 *            what performed the resolution (e.g. "create")
	 */
	public static void speciesLookup(final String source) {
		if (ENABLED) SPECIES_LOOKUPS.computeIfAbsent(source, k -> new LongAdder()).increment();
	}

	/**
	 * Prints the accumulated counters, sorted by descending count. Called by {@link BytecodeInstrumentation} at
	 * experiment end and at JVM exit.
	 */
	public static void dump() {
		final StringBuilder sb = new StringBuilder();
		sb.append("\n================ GAML bytecode instrumentation (TEMPORARY) ================\n");
		if (STATEMENTS.isEmpty() && OPERATORS.isEmpty() && DECLINED_LINKS.isEmpty() && EXPERIMENT_STEPS.isEmpty()
				&& SPECIES_LOOKUPS.isEmpty()) {
			sb.append("No fallback statements and no interpreted operator invocations recorded.\n");
		}
		if (!EXPERIMENT_STEPS.isEmpty()) {
			sb.append("\nCompiled experiment step dispatches (executions, by kind):\n");
			EXPERIMENT_STEPS.entrySet().stream().sorted(Comparator.comparingLong((Map.Entry<String, LongAdder> e) -> e.getValue().sum())
					.reversed()).forEach(e -> sb.append(String.format("  %10d  %s%n", e.getValue().sum(), e.getKey())));
		}
		if (!SPECIES_LOOKUPS.isEmpty()) {
			sb.append("\nRuntime species resolutions by compiled statements (executions, by source):\n");
			SPECIES_LOOKUPS.entrySet().stream().sorted(Comparator.comparingLong((Map.Entry<String, LongAdder> e) -> e.getValue().sum())
					.reversed()).forEach(e -> sb.append(String.format("  %10d  %s%n", e.getValue().sum(), e.getKey())));
		}
		if (!DECLINED_LINKS.isEmpty()) {
			sb.append("\nDeclined direct operator links (compile-time, by reason and operator):\n");
			DECLINED_LINKS.entrySet().stream().sorted(Comparator.comparingLong((Map.Entry<String, LongAdder> e) -> e.getValue().sum())
					.reversed()).forEach(e -> sb.append(String.format("  %10d  %s%n", e.getValue().sum(), e.getKey())));
		}
		if (!STATEMENTS.isEmpty()) {
			sb.append("\nInterpreted statement fallbacks (executions, by keyword and decline reason):\n");
			STATEMENTS.entrySet().stream().sorted(Comparator.comparingLong((Map.Entry<String, LongAdder> e) -> e.getValue().sum())
					.reversed()).forEach(e -> sb.append(String.format("  %10d  %s%n", e.getValue().sum(), e.getKey())));
		}
		if (!OPERATORS.isEmpty()) {
			sb.append("\nInterpreted operator invocations (executions, by helper and operator):\n");
			OPERATORS.entrySet().stream().sorted(Comparator.comparingLong((Map.Entry<String, LongAdder> e) -> e.getValue().sum())
					.reversed()).forEach(e -> sb.append(String.format("  %10d  %s%n", e.getValue().sum(), e.getKey())));
		}
		sb.append("===========================================================================");
		System.out.println(sb);
	}
}