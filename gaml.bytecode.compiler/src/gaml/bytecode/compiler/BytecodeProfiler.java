/*******************************************************************************************************
 *
 * BytecodeProfiler.java, in gaml.bytecode.compiler, is part of the source code of the GAMA modeling and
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
 * Sampling profiler that complements {@link BytecodeCounters}: it quantifies <i>where time goes</i> in a run (for
 * example to confirm whether GIS/network operations dominate a model), on top of the existing bytecode runtime
 * hooks, with no new instrumentation points in gama.core or gama.api. Two complementary outputs, both printed by
 * {@link BytecodeInstrumentation} when an experiment ends or stops and at JVM exit:
 * </p>
 * <ul>
 * <li><b>Instrumented call timings</b> — cumulative wall time and average per call, measured with
 * {@code System.nanoTime} around the existing interpreted-operator invocations ({@link BytecodeRuntime}'s
 * {@code callUnary/callBinary/callTernary/callQuaternary}, one entry per operator name, so e.g. {@code
 * closest_to} or {@code closest_points_with} get their own line) and around every interpreted statement
 * fallback execution (one aggregate entry). Linked operators bypass these hooks and appear only in the sample
 * profile; the counters mode ({@code -Dgama.bytecode.counters=true}, implied here) counts interpreted calls.</li>
 * <li><b>Sampled stack profile</b> — a daemon thread samples the stack traces of runnable threads at a fixed
 * interval and buckets each sample by the leaf frame's activity category (GIS/spatial operators, JTS geometry
 * engine, network graph/pathfinding, other GAML operators, skill actions, architecture step, interpreted
 * statements, interpreter core, display/export, simulation engine), plus the hottest individual leaf frames.
 * This is wall-clock time of runnable threads (not CPU time), and it is the only place linked operator calls,
 * display refreshes and experiment-step dispatches show up.</li>
 * </ul>
 *
 * <p>
 * Enable with {@code -Dgama.bytecode.profile=true} (this also turns the {@link BytecodeCounters} on, so one flag
 * gives counts and timings together) and optionally tune the sampling interval with {@code
 * -Dgama.bytecode.profile.interval.ms} (default 10; each sample represents about that many milliseconds of
 * runnable-thread time). When the property is absent the cost is one static boolean read per hook call and no
 * sampler thread is started. Timings nest: the interpreted-operator entries are included in the interpreted
 * statements aggregate, so they must not be summed across rows.
 * </p>
 *
 * <p>
 * <b>Removal instructions</b> (with the rest of the instrumentation): delete this class, the
 * {@code BytecodeProfiler.start/stop} lines in {@code BytecodeRuntime.callUnary/callBinary/callTernary/
 * callQuaternary} and {@code BytecodeRuntime.execFallback}, the {@code || BytecodeProfiler.PROFILING} clause in
 * {@code BytecodeCounters.ENABLED}, and the profiler block in {@code BytecodeCompilerActivator.start}.
 * </p>
 */
public final class BytecodeProfiler {

	/** System property that enables profiling at class-load time (and, with it, the invocation counters). */
	public static final String PROPERTY = "gama.bytecode.profile";

	/** System property setting the sampling interval in milliseconds (default 10). */
	public static final String INTERVAL_PROPERTY = "gama.bytecode.profile.interval.ms";

	/** True when {@value #PROPERTY} is {@code true}; read as a static final so the hot path costs one field read. */
	public static final boolean PROFILING = Boolean.parseBoolean(System.getProperty(PROPERTY, "false"));

	private static final long INTERVAL_MS = Math.max(1, Long.parseLong(System.getProperty(INTERVAL_PROPERTY, "10")));

	private static final String SAMPLER_THREAD = "gaml-bytecode-profiler";

	/** Label of the single aggregate entry timing interpreted statement execution. */
	public static final String STATEMENTS_LABEL = "interpreted statements (aggregate)";

	private static final ConcurrentHashMap<String, Timings> TIMINGS = new ConcurrentHashMap<>();

	private static final ConcurrentHashMap<String, LongAdder> CATEGORIES = new ConcurrentHashMap<>();

	private static final ConcurrentHashMap<String, LongAdder> LEAVES = new ConcurrentHashMap<>();

	private static final LongAdder TOTAL_SAMPLES = new LongAdder();

	private BytecodeProfiler() {}

	/** One instrumented label: invocation count and cumulative nanoseconds. */
	private static final class Timings {
		final LongAdder calls = new LongAdder();
		final LongAdder nanos = new LongAdder();
	}

	/**
	 * Returns the start value for a measurement, or {@code 0} when profiling is disabled. Cheap when disabled:
	 * one static boolean read.
	 *
	 * @param label
	 *            the entry label; by convention the operator name for operators and {@link #STATEMENTS_LABEL}
	 *            for statements
	 */
	public static long start(final String label) {
		return PROFILING ? System.nanoTime() : 0L;
	}

	/**
	 * Accumulates one completed measurement. Must be passed the value returned by {@link #start} for the same
	 * label; a {@code 0} start value is ignored, so the disabled path costs one comparison.
	 *
	 * @param label
	 *            the entry label given to {@link #start}
	 * @param t0
	 *            the start value given to {@link #start}
	 */
	public static void stop(final String label, final long t0) {
		if (t0 == 0L) return;
		final Timings t = TIMINGS.computeIfAbsent(label, k -> new Timings());
		t.calls.increment();
		t.nanos.add(System.nanoTime() - t0);
	}

	/** True when any table holds data since the last reset; used to skip empty dumps. */
	public static boolean hasRunData() {
		return !TIMINGS.isEmpty() || !CATEGORIES.isEmpty() || !LEAVES.isEmpty() || TOTAL_SAMPLES.sum() > 0;
	}

	/** Clears every table after a dump, so a subsequent run in the same JVM starts from zero. */
	public static void reset() {
		TIMINGS.clear();
		CATEGORIES.clear();
		LEAVES.clear();
		TOTAL_SAMPLES.reset();
	}

	/** Starts the daemon sampler thread. Called once from the activator when profiling is on. */
	public static void startSampler() {
		final Thread sampler = new Thread(BytecodeProfiler::sampleLoop, SAMPLER_THREAD);
		sampler.setDaemon(true);
		sampler.start();
	}

	private static void sampleLoop() {
		try {
			while (!Thread.currentThread().isInterrupted()) {
				Thread.sleep(INTERVAL_MS);
				sample();
			}
		} catch (final InterruptedException e) {
			Thread.currentThread().interrupt();
		}
	}

	private static void sample() {
		for (final Map.Entry<Thread, StackTraceElement[]> e : Thread.getAllStackTraces().entrySet()) {
			// Only runnable threads say where time goes; waiting/blocked threads (idle UI, joins) are excluded.
			if (e.getKey().getState() != Thread.State.RUNNABLE || SAMPLER_THREAD.equals(e.getKey().getName())) continue;
			final StackTraceElement[] trace = e.getValue();
			if (trace.length == 0) continue;
			TOTAL_SAMPLES.increment();
			final StackTraceElement leaf = trace[0];
			CATEGORIES.computeIfAbsent(categoryOf(leaf), k -> new LongAdder()).increment();
			final String cls = leaf.getClassName();
			LEAVES.computeIfAbsent(cls.substring(cls.lastIndexOf('.') + 1) + "." + leaf.getMethodName(),
					k -> new LongAdder()).increment();
		}
	}

	/**
	 * Maps a leaf frame to a coarse activity category. The order matters: GIS/spatial and graph work is checked
	 * before the generic operator and engine prefixes, so an interpreted {@code closest_to} landing in JTS is
	 * still attributed to GIS.
	 */
	private static String categoryOf(final StackTraceElement frame) {
		final String c = frame.getClassName();
		if (c.startsWith("gaml.bytecode.compiler.")) return "Bytecode accelerator runtime (dispatch glue)";
		if (c.startsWith("gama.gaml.operators.spatial.")) return "GIS / spatial operators";
		if (c.startsWith("org.locationtech.jts.") || c.startsWith("gama.core.geometry."))
			return "Geometry engine (JTS)";
		if (c.startsWith("gama.core.util.graph.") || c.startsWith("gama.core.topology.graph."))
			return "Network graph / pathfinding";
		if (c.startsWith("gama.gaml.operators.")) return "Other GAML operators";
		if (c.startsWith("gama.gaml.skills.")) return "Skill actions";
		if (c.startsWith("gama.gaml.architecture.")) return "Agent architecture step";
		if (c.startsWith("gama.gaml.statements.")) return "Interpreted GAML statements";
		if (c.startsWith("gama.api.runtime.") || c.startsWith("gaml.compiler.")) return "Interpreter core (scopes, expressions)";
		if (c.startsWith("gama.core.outputs.") || c.startsWith("gama.ui.")) return "Display / export";
		if (c.startsWith("gama.core.") || c.startsWith("gama.api.")) return "Simulation engine (steps, populations, objects)";
		final String[] parts = c.split("\\.");
		return "Other (" + (parts.length >= 3 ? parts[0] + "." + parts[1] + "." + parts[2] : c) + ")";
	}

	/**
	 * Prints the instrumented timings and the sampled stack profile. Called by {@link BytecodeInstrumentation}.
	 */
	public static void dump() {
		final StringBuilder sb = new StringBuilder();
		sb.append("\n============ GAML bytecode profiling (TEMPORARY, -D").append(PROPERTY).append(") ============\n");
		boolean any = false;
		if (!TIMINGS.isEmpty()) {
			any = true;
			final long total = TIMINGS.values().stream().mapToLong(t -> t.nanos.sum()).sum();
			sb.append(
					"\nInstrumented call timings (interpreted operator calls per operator, interpreted statements aggregate):\n");
			sb.append(String.format("  %12s %12s %10s %8s  %s%n", "calls", "total ms", "avg us", "share", "label"));
			TIMINGS.entrySet().stream()
					.sorted(Comparator.comparingLong((Map.Entry<String, Timings> e) -> e.getValue().nanos.sum()).reversed())
					.forEach(e -> {
						final long n = e.getValue().nanos.sum();
						final long calls = e.getValue().calls.sum();
						sb.append(String.format("  %12d %12.1f %10.1f %7.1f%%  %s%n", calls, n / 1_000_000.0,
								calls == 0 ? 0 : n / 1000.0 / calls, total == 0 ? 0 : 100.0 * n / total, e.getKey()));
					});
			sb.append("  (rows nest: operator time is included in the statements aggregate; do not sum them)\n");
		}
		final long samples = TOTAL_SAMPLES.sum();
		if (samples > 0) {
			any = true;
			sb.append(String.format("%nSampled stack profile (%d samples of runnable threads, ~%d ms interval; wall time, not CPU):%n",
					samples, INTERVAL_MS));
			CATEGORIES.entrySet().stream()
					.sorted(Comparator.comparingLong((Map.Entry<String, LongAdder> e) -> e.getValue().sum()).reversed())
					.forEach(e -> {
						final long s = e.getValue().sum();
						sb.append(String.format("  %12d  %6.1f%%  ~%8.0f ms  %s%n", s, 100.0 * s / samples,
								s * (double) INTERVAL_MS, e.getKey()));
					});
			sb.append("\nHottest leaf frames (top 25 by samples):\n");
			LEAVES.entrySet().stream()
					.sorted(Comparator.comparingLong((Map.Entry<String, LongAdder> e) -> e.getValue().sum()).reversed())
					.limit(25).forEach(e -> sb.append(String.format("  %12d  %6.1f%%  %s%n", e.getValue().sum(),
							100.0 * e.getValue().sum() / samples, e.getKey())));
		}
		if (!any) sb.append("No profiling data recorded.\n");
		sb.append("=====================================================================================================");
		System.out.println(sb);
	}
}