/*******************************************************************************************************
 *
 * BytecodeInstrumentation.java, in gaml.bytecode.compiler, is part of the source code of the GAMA modeling and
 * simulation platform (v.2025-03).
 *
 * (c) 2007-2026 UMI 209 UMMISCO IRD/SU & Partners (IRIT, MIAT, ESPACE-DEV, CTU)
 *
 * Visit https://github.com/gama-platform/gama for license information and contacts.
 *
 ********************************************************************************************************/
package gaml.bytecode.compiler;

import java.util.concurrent.atomic.AtomicInteger;

import gama.api.GAMA;
import gama.core.geometry.GeometryInstrumentation;

/**
 * ============================================================================ TEMPORARY INSTRUMENTATION —
 * LOCAL ONLY, DO NOT COMMIT ============================================================================
 *
 * <p>
 * Coordinates the dumps of the temporary instrumentation ({@link BytecodeCounters} and {@link BytecodeProfiler}):
 * one dump per run, printed when an experiment ends or stops and at JVM exit. The experiment-end dump matters in
 * the GUI, where the JVM usually outlives the run (a shutdown-hook-only dump is hard to see). {@link #register()}
 * installs the dump as the {@link GAMA#setExperimentEndInstrumentationHook experiment-end hook}; the experiment
 * controllers notify it when the run loop terminates.
 * </p>
 *
 * <p>
 * Each dump prints the data accumulated since the previous dump (or since JVM start), labels it with a dump number
 * and the trigger, then resets the tables so a subsequent run in the same JVM starts fresh. A trigger with no new
 * data (e.g. a JVM exit right after an experiment-end dump) prints nothing.
 * </p>
 *
 * <p>
 * <b>Removal instructions</b>: delete this class, then the instrumentation block in
 * {@link BytecodeCompilerActivator#start} that registers the shutdown hook and calls {@link #register()},
 * the {@link GAMA#notifyExperimentEndForInstrumentation()} calls in {@code DefaultExperimentController}
 * (two sites) and {@code HeadlessExperimentController} (one site), the deprecated hook block in
 * {@code gama.api.GAMA}, the {@code GeometryInstrumentation.*} lines in {@code GamaShape.getPerimeter}
 * and {@code GamaShape.intersects}, and the {@code GeometryInstrumentation} class in {@code gama.core.geometry}.
 * </p>
 */
public final class BytecodeInstrumentation {

	/** Number of dumps printed in this JVM, to label consecutive runs. */
	private static final AtomicInteger DUMPS = new AtomicInteger();

	private BytecodeInstrumentation() {}

	/** Installs the experiment-end dump hook in {@link GAMA}. Called once from the activator. */
	public static void register() {
		GAMA.setExperimentEndInstrumentationHook(() -> dumpAtRunEnd("experiment ended or stopped"));
	}

	/**
	 * Prints the counters and the profile accumulated since the last dump (or since JVM start), labels them with
	 * a dump number and the trigger, then resets the tables. Silent when no new data has been recorded, so
	 * repeated triggers do not print empty sections.
	 *
	 * @param trigger
	 *            what ended the run ("experiment ended or stopped", "JVM exit", ...)
	 */
	public static void dumpAtRunEnd(final String trigger) {
		if (!BytecodeCounters.isEnabled()) return; // profiling implies counting, so this one guard covers both
		synchronized (BytecodeInstrumentation.class) {
			if (!BytecodeCounters.hasRunData() && !BytecodeProfiler.hasRunData()
					&& !GeometryInstrumentation.hasRunData()) return;
			final int run = DUMPS.incrementAndGet();
			System.out.println("\n######## GAML bytecode instrumentation dump #" + run + " (trigger: " + trigger
					+ "; data since previous dump) ########");
			BytecodeCounters.dump();
			if (BytecodeProfiler.PROFILING) BytecodeProfiler.dump();
			if (GeometryInstrumentation.isEnabled()) GeometryInstrumentation.dump(); // TEMPORARY instrumentation, do not commit
			BytecodeCounters.reset();
			BytecodeProfiler.reset();
			GeometryInstrumentation.reset(); // TEMPORARY instrumentation, do not commit
		}
	}
}