/*******************************************************************************************************
 *
 * GeometryInstrumentation.java, in gama.core, is part of the source code of the GAMA modeling and
 * simulation platform (v.2025-03).
 *
 * (c) 2007-2026 UMI 209 UMMISCO IRD/SU & Partners (IRIT, MIAT, ESPACE-DEV, CTU)
 *
 * Visit https://github.com/gama-platform/gama for license information and contacts.
 *
 ********************************************************************************************************/
package gama.core.geometry;

import java.util.Collections;
import java.util.Map;
import java.util.Set;
import java.util.WeakHashMap;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.LongAdder;

import org.locationtech.jts.geom.Geometry;

import gama.api.types.geometry.IShape;

/**
 * ============================================================================ TEMPORARY INSTRUMENTATION —
 * LOCAL ONLY, DO NOT COMMIT ============================================================================
 *
 * <p>
 * Diagnostic counters for the {@link GamaShape} caches (perimeter memoization and the prepared
 * point-intersects fast path), printed inside the bytecode instrumentation dump by
 * {@code gaml.bytecode.compiler.BytecodeInstrumentation.dumpAtRunEnd}. They answer three questions on a real
 * run: whether the memo is ever hit (and how many distinct shape instances it holds), whether the fast
 * path engages, and when it falls back (with the geometry and point class names, so the caller can tell
 * e.g. whether the world shape is a Polygon or something the gate skips).
 * </p>
 *
 * <p>
 * Enabled by the same VM arguments as the bytecode counters ({@code -Dgama.bytecode.counters=true} or
 * {@code -Dgama.bytecode.profile=true}); when disabled, the hot-path cost is one static boolean read per
 * call. The distinct-instance set is weakly keyed, so it never keeps disposed shapes alive.
 * </p>
 *
 * <p>
 * <b>Removal instructions</b> (with the rest of the instrumentation): delete this class, then the
 * {@code GeometryInstrumentation.*} lines in {@code GamaShape.getPerimeter} and
 * {@code GamaShape.intersects}, and the geometry-counter block in
 * {@code gaml.bytecode.compiler.BytecodeInstrumentation.dumpAtRunEnd}.
 * </p>
 */
public final class GeometryInstrumentation {

	private static final boolean ENABLED = Boolean.parseBoolean(System.getProperty("gama.bytecode.counters", "false"))
			|| Boolean.parseBoolean(System.getProperty("gama.bytecode.profile", "false"));

	/** Perimeter lookups answered from the memo. */
	private static final LongAdder PERIMETER_HITS = new LongAdder();

	/** Perimeter lookups that had to compute (memo empty or NaN result not cached). */
	private static final LongAdder PERIMETER_MISSES = new LongAdder();

	/** Distinct shape instances ever memoized (weak keys: never retains disposed shapes). Synchronized:
	 * agent threads record concurrently. */
	private static final Set<GamaShape> MEMOIZED_INSTANCES = Collections
			.synchronizedSet(Collections.newSetFromMap(new WeakHashMap<>()));

	/** "prepared &lt;geometry simple class&gt;" -> number of prepared views built (one per shape per geometry). */
	private static final Map<String, LongAdder> PREPARED_BUILT = new ConcurrentHashMap<>();

	/** Point-in-shape tests answered by the prepared fast path. */
	private static final LongAdder FAST_PATH_HITS = new LongAdder();

	/** "entry arg &lt;class&gt; [(single point)]" -> number of GamaShape.intersects entries by argument kind. */
	private static final Map<String, LongAdder> INTERSECTS_ENTRIES = new ConcurrentHashMap<>();

	/** "reason detail" -> number of point tests that skipped the fast path and fell back. */
	private static final Map<String, LongAdder> FALLBACKS = new ConcurrentHashMap<>();

	private GeometryInstrumentation() {}

	public static boolean isEnabled() {
		return ENABLED;
	}

	public static boolean hasRunData() {
		return PERIMETER_HITS.sum() > 0 || PERIMETER_MISSES.sum() > 0 || !PREPARED_BUILT.isEmpty()
				|| FAST_PATH_HITS.sum() > 0 || !FALLBACKS.isEmpty() || !INTERSECTS_ENTRIES.isEmpty()
				|| !MEMOIZED_INSTANCES.isEmpty();
	}

	public static void reset() {
		PERIMETER_HITS.reset();
		PERIMETER_MISSES.reset();
		PREPARED_BUILT.clear();
		FAST_PATH_HITS.reset();
		FALLBACKS.clear();
		INTERSECTS_ENTRIES.clear();
		MEMOIZED_INSTANCES.clear();
	}

	/** Records a perimeter lookup answered from the memo. */
	public static void perimeterHit() {
		if (ENABLED) PERIMETER_HITS.increment();
	}

	/** Records a perimeter computation and the shape instance that memoized it. */
	public static void perimeterMiss(final GamaShape shape) {
		if (!ENABLED) return;
		PERIMETER_MISSES.increment();
		MEMOIZED_INSTANCES.add(shape);
	}

	/** Records a prepared view build, with the geometry class that was prepared. */
	public static void preparedBuilt(final Geometry geometry) {
		if (ENABLED) PREPARED_BUILT
				.computeIfAbsent("prepared " + (geometry == null ? "?" : geometry.getClass().getSimpleName()),
						k -> new LongAdder())
				.increment();
	}

	/** Records a point test answered by the prepared fast path. */
	public static void fastPathHit() {
		if (ENABLED) FAST_PATH_HITS.increment();
	}

	/**
	 * Records every GamaShape.intersects entry with the argument class, so a dump can prove whether
	 * point-in-shape tests are dispatched here at all and with which argument kinds (a GamaPoint
	 * wrapper vs a GamaShape wrapping a single-point geometry vs a line or area argument).
	 */
	public static void intersectsEntry(final IShape g, final boolean singlePointArg) {
		if (ENABLED) INTERSECTS_ENTRIES.computeIfAbsent(
				"entry arg " + g.getClass().getSimpleName() + (singlePointArg ? " (single point)" : ""),
				k -> new LongAdder()).increment();
	}

	/**
	 * Records a point test that did not use the fast path, with the reason and concrete class names so
	 * the dump shows what the gate actually skips (e.g. whether a world shape is a Polygon or a
	 * GeometryCollection).
	 */
	public static void fallback(final String reason) {
		if (ENABLED) FALLBACKS.computeIfAbsent(reason, k -> new LongAdder()).increment();
	}

	/** Prints the geometry-counter section; called from the bytecode instrumentation dump. */
	public static void dump() {
		final long hits = PERIMETER_HITS.sum();
		final long misses = PERIMETER_MISSES.sum();
		long preparedTotal = 0;
		for (LongAdder a : PREPARED_BUILT.values()) {
			preparedTotal += a.sum();
		}
		System.out.println("[geometry caches] perimeter memo: " + hits + " hits / " + misses
				+ " computations, distinct instances memoized: " + MEMOIZED_INSTANCES.size() + " (hit ratio "
				+ (hits + misses == 0 ? "n/a" : Math.round(1000.0 * hits / (hits + misses)) / 10.0 + "%") + ")");
		System.out.println(
				"[geometry caches] intersects fast path: " + FAST_PATH_HITS.sum() + " prepared hits, " + preparedTotal
						+ " prepared builds");
		INTERSECTS_ENTRIES.entrySet().stream().sorted((a, b) -> Long.compare(b.getValue().sum(), a.getValue().sum()))
				.forEach(e -> System.out.println("[geometry caches] " + e.getKey() + ": " + e.getValue().sum()));
		PREPARED_BUILT.entrySet().stream().sorted((a, b) -> Long.compare(b.getValue().sum(), a.getValue().sum()))
				.forEach(e -> System.out.println(
						"[geometry caches] " + e.getKey() + ": " + e.getValue().sum() + " builds"));
		FALLBACKS.entrySet().stream().sorted((a, b) -> Long.compare(b.getValue().sum(), a.getValue().sum()))
				.forEach(e -> System.out.println("[geometry caches] fast-path fallback: " + e.getValue().sum() + " x "
						+ e.getKey()));
		if (hits + misses == 0 && FAST_PATH_HITS.sum() + preparedTotal == 0
				&& FALLBACKS.values().stream().mapToLong(LongAdder::sum).sum() == 0) {
			// nothing recorded at all: makes "old class still loaded" visible instead of an empty section
			System.out.println("[geometry caches] no data recorded this run (caches never exercised?)");
		}
	}
}