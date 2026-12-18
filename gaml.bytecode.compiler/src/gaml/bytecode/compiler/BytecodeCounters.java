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
 * Counts (a) interpreted fallback statement executions per GAML statement keyword and (b) interpreted operator
 * helper invocations per operator name, so a run can show where time still goes through the interpreter while the
 * bytecode accelerator is active.
 * </p>
 *
 * <p>
 * Enable with the VM argument {@code -Dgama.bytecode.counters=true}. The summary is printed to {@code stdout}
 * through a JVM shutdown hook registered by {@link BytecodeCompilerActivator}, so it appears after the run output
 * (including benchmark reports). When disabled, the hot-path cost is one static boolean read per call.
 * </p>
 *
 * <p>
 * <b>Removal instructions</b> (the whole instrumentation): delete this class, then the counter call emitted at the
 * top of {@code GamlBytecodeCompiler.emitFallbackStatement}, the {@code BytecodeCounters.operator(...)} lines in
 * {@code BytecodeRuntime.callUnary/callBinary/callTernary/callQuaternary}, and the shutdown-hook block in
 * {@code BytecodeCompilerActivator.start}.
 * </p>
 */
public final class BytecodeCounters {

	/** System property that enables the instrumentation at class-load time. */
	public static final String PROPERTY = "gama.bytecode.counters";

	private static final boolean ENABLED = Boolean.parseBoolean(System.getProperty(PROPERTY, "false"));

	/** Statement keyword -> number of interpreted fallback executions. */
	private static final Map<String, LongAdder> STATEMENTS = new ConcurrentHashMap<>();

	/** "helper opName" -> number of interpreted operator helper invocations. */
	private static final Map<String, LongAdder> OPERATORS = new ConcurrentHashMap<>();

	private BytecodeCounters() {}

	public static boolean isEnabled() {
		return ENABLED;
	}

	/**
	 * Records one execution of an interpreted statement fallback.
	 *
	 * @param keyword
	 *            the GAML keyword of the statement (never null; the compiler emits {@code "?"} for anonymous blocks)
	 */
	public static void fallback(final String keyword) {
		if (ENABLED) STATEMENTS.computeIfAbsent(keyword, k -> new LongAdder()).increment();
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
	 * Prints the accumulated counters, sorted by descending count. Called by the shutdown hook.
	 */
	public static void dump() {
		final StringBuilder sb = new StringBuilder();
		sb.append("\n================ GAML bytecode instrumentation (TEMPORARY) ================\n");
		if (STATEMENTS.isEmpty() && OPERATORS.isEmpty()) {
			sb.append("No fallback statements and no interpreted operator invocations recorded.\n");
		}
		if (!STATEMENTS.isEmpty()) {
			sb.append("\nInterpreted statement fallbacks (executions, by keyword):\n");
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