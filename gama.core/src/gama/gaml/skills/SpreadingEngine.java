/*******************************************************************************************************
 *
 * SpreadingEngine.java, in gama.core, is part of the source code of the GAMA modeling and simulation platform
 * (v.2025-03).
 *
 * (c) 2007-2026 UMI 209 UMMISCO IRD/SU & Partners (IRIT, MIAT, ESPACE-DEV, CTU)
 *
 * Visit https://github.com/gama-platform/gama for license information and contacts.
 *
 ********************************************************************************************************/
package gama.gaml.skills;

import java.util.Arrays;

import org.locationtech.jts.geom.Envelope;
import org.locationtech.jts.geom.Geometry;
import org.locationtech.jts.geom.GeometryFactory;
import org.locationtech.jts.geom.prep.PreparedGeometry;
import org.locationtech.jts.geom.prep.PreparedGeometryFactory;

/**
 * The "fast bathtub" flood engine used by {@link SpreadingSkill}: a spread-limited, connectivity-constrained,
 * hysteretic level-pool on a regular raster. It only depends on JTS, so it can be exercised outside of a simulation.
 *
 * <p>
 * Two static fields are computed from the terrain, the river boundary and the open breaches:
 * <ul>
 * <li><b>spill level</b> S[c]: the lowest water level at which cell c is hydraulically connected to the river (a
 * minimax path problem);</li>
 * <li><b>front arrival</b> T[c]: the time (seconds since the engine started) at which a flood front travelling at a
 * finite celerity first reaches c (a shortest path problem). Breach corridors are time gates: water cannot cross a
 * breach before it opens.</li>
 * </ul>
 * Both are solved exactly with a priority queue (Dijkstra) and only recomputed when the terrain changes (a breach
 * opens) or the celerity changes. At each step a floodable cell is wetted to the water level L when S[c] <= L and
 * T[c] <= elapsed time; cells that become disconnected (S[c] > L) keep their last depth (trapped water).
 * </p>
 *
 * <p>
 * Cells are indexed row-major (index = row * cols + col, row 0 at the top), like the matrix of a GAMA field. Geometries
 * passed to the engine must be expressed in the same coordinate system as the raster (the GAMA world).
 * </p>
 */
public class SpreadingEngine {

	/** Value of the spill level / front fields for cells that the river can never reach. */
	public static final double UNREACHABLE = 1e9;

	/** DEM values below this threshold are considered as no-data (e.g. the -32767 SRTM sentinel). */
	public static final double NODATA_BELOW = -1000;

	/** Value written on no-data cells in the depth raster. */
	public static final double RASTER_NO_DATA = -9999;

	/** The raster dimensions. */
	public final int cols, rows, n;

	/** The raster geo-referencing (world coordinates of the top-left corner and size of a cell). */
	final double originX, originY, cellW, cellH, cellArea;

	/** Raw terrain, pit-filled terrain (lowered in breach corridors), water depth and initial water depth. */
	final double[] z, zDyn, h, h0;

	/** The static fields: spill level, geodesic distance to the nearest entry, front arrival time. */
	final double[] spill, frontDist, frontArrival;

	/** Opening time (s) of the breach that first cut a corridor cell. */
	final double[] breachOpen;

	/** Per-cell results: peak depth and hours since start at which the cell was first flooded (-1 = never). */
	final double[] peakDepth, arrivalHours;

	/** Derived rasters, recomputed lazily when read. */
	final double[] floodDepth, depthRaster;

	/** Cell flags ('dyke' marks every hard barrier, 'building' those that no breach can cut). */
	final boolean[] nodata, river, dyke, building, lake, corridor, passable;

	/** Cell index lists. */
	int[] riverCells = {}, lakeCells = {}, floodable = {}, metricCells = {};

	/** Whether the static fields must be recomputed. */
	boolean fieldsDirty = true;

	/** The celerity used for the current front field. */
	double fieldsCelerity = Double.NaN;

	/** Global indicators, updated by {@link #step}. */
	double waterLevel, floodedArea, floodVolume, peakFloodedArea, maxDepth, frontReach = -1, lastThreshold;

	/** Number of breaches opened so far and invert level of the last one. */
	int breachesOpen;

	/** The last breach invert. */
	double lastBreachInvert = Double.NaN;

	/** Number of steps executed, and the step at which the derived rasters were last computed. */
	int stepCount, floodDepthStep = -1, depthRasterStep = -1;

	/** The factory used to build cell rectangles. */
	private final GeometryFactory factory = new GeometryFactory();

	/**
	 * Builds the engine on a DEM and fills single-cell pits (a cell lower than its 4 neighbours is raised to the
	 * lowest of them).
	 *
	 * @param cols
	 *            the number of columns
	 * @param rows
	 *            the number of rows
	 * @param dem
	 *            the elevations, row-major (copied)
	 * @param demNoData
	 *            the no-data value of the DEM
	 * @param originX
	 *            the x coordinate of the left edge of the raster
	 * @param originY
	 *            the y coordinate of the top edge of the raster (y grows downwards)
	 * @param cellW
	 *            the width of a cell
	 * @param cellH
	 *            the height of a cell
	 */
	public SpreadingEngine(final int cols, final int rows, final double[] dem, final double demNoData,
			final double originX, final double originY, final double cellW, final double cellH) {
		this.cols = cols;
		this.rows = rows;
		this.n = cols * rows;
		this.originX = originX;
		this.originY = originY;
		this.cellW = cellW;
		this.cellH = cellH;
		this.cellArea = cellW * cellH;
		z = Arrays.copyOf(dem, n);
		zDyn = new double[n];
		h = new double[n];
		h0 = new double[n];
		spill = new double[n];
		frontDist = new double[n];
		frontArrival = new double[n];
		breachOpen = new double[n];
		peakDepth = new double[n];
		arrivalHours = new double[n];
		floodDepth = new double[n];
		depthRaster = new double[n];
		nodata = new boolean[n];
		river = new boolean[n];
		dyke = new boolean[n];
		building = new boolean[n];
		lake = new boolean[n];
		corridor = new boolean[n];
		passable = new boolean[n];
		Arrays.fill(breachOpen, UNREACHABLE);
		Arrays.fill(arrivalHours, -1);
		for (int i = 0; i < n; i++) { nodata[i] = z[i] < NODATA_BELOW || z[i] == demNoData; }
		for (int i = 0; i < n; i++) {
			if (nodata[i]) {
				zDyn[i] = z[i];
				continue;
			}
			final int x = i % cols, y = i / cols;
			final double ze = x < cols - 1 && !nodata[i + 1] ? z[i + 1] : z[i];
			final double zw = x > 0 && !nodata[i - 1] ? z[i - 1] : z[i];
			final double zs = y < rows - 1 && !nodata[i + cols] ? z[i + cols] : z[i];
			final double zn = y > 0 && !nodata[i - cols] ? z[i - cols] : z[i];
			final double pit = Math.min(Math.min(Math.max(0, ze - z[i]), Math.max(0, zw - z[i])),
					Math.min(Math.max(0, zn - z[i]), Math.max(0, zs - z[i])));
			zDyn[i] = z[i] + pit;
		}
	}

	// ============================================================== rasterization

	/**
	 * Returns the indices of the cells whose rectangle intersects the geometry (the semantics of the GAML
	 * 'overlapping' operator on grid cells).
	 *
	 * @param g
	 *            the geometry
	 * @return the cell indices
	 */
	public int[] cellsIntersecting(final Geometry g) {
		if (g == null || g.isEmpty()) return new int[0];
		final Envelope env = g.getEnvelopeInternal();
		final int iMin = Math.max(0, (int) Math.floor((env.getMinX() - originX) / cellW));
		final int iMax = Math.min(cols - 1, (int) Math.floor((env.getMaxX() - originX) / cellW));
		final int jMin = Math.max(0, (int) Math.floor((env.getMinY() - originY) / cellH));
		final int jMax = Math.min(rows - 1, (int) Math.floor((env.getMaxY() - originY) / cellH));
		if (iMin > iMax || jMin > jMax) return new int[0];
		final PreparedGeometry pg = PreparedGeometryFactory.prepare(g);
		final int[] result = new int[(iMax - iMin + 1) * (jMax - jMin + 1)];
		int count = 0;
		for (int j = jMin; j <= jMax; j++) {
			final double y0 = originY + j * cellH;
			for (int i = iMin; i <= iMax; i++) {
				final double x0 = originX + i * cellW;
				if (pg.intersects(factory.toGeometry(new Envelope(x0, x0 + cellW, y0, y0 + cellH)))) {
					result[count++] = j * cols + i;
				}
			}
		}
		return Arrays.copyOf(result, count);
	}

	/**
	 * Marks the cells overlapping the geometry as dyke (hard barrier until a breach cuts it). A dyke cell is never a
	 * river cell.
	 *
	 * @param g
	 *            the dyke geometry
	 */
	public void addDyke(final Geometry g) {
		for (final int i : cellsIntersecting(g)) {
			if (nodata[i]) { continue; }
			dyke[i] = true;
			river[i] = false;
		}
		fieldsDirty = true;
	}

	/**
	 * Marks the cells overlapping the geometry as building: a hard barrier like a dyke, but that no breach can cut. Must
	 * be called after the rivers have been added: a river cell is never a building cell.
	 *
	 * @param g
	 *            the building geometry
	 */
	public void addBuilding(final Geometry g) {
		for (final int i : cellsIntersecting(g)) {
			if (nodata[i] || river[i]) { continue; }
			dyke[i] = true;
			building[i] = true;
		}
		fieldsDirty = true;
	}

	/**
	 * Marks the cells overlapping the geometry as river (the boundary held at the water level).
	 *
	 * @param g
	 *            the river geometry
	 */
	public void addRiver(final Geometry g) {
		for (final int i : cellsIntersecting(g)) { if (!nodata[i] && !dyke[i]) { river[i] = true; } }
		fieldsDirty = true;
	}

	/**
	 * Marks the cells overlapping the geometry as lake and gives them an initial standing water depth. Must be called
	 * after the rivers and dykes have been added.
	 *
	 * @param g
	 *            the lake geometry
	 * @param depth
	 *            the initial depth
	 */
	public void addLake(final Geometry g, final double depth) {
		for (final int i : cellsIntersecting(g)) {
			if (nodata[i] || river[i] || dyke[i]) { continue; }
			lake[i] = true;
			h[i] = depth;
		}
	}

	/**
	 * Ends the setup: the current depths become the baseline above which floods are measured.
	 */
	public void finishSetup() {
		System.arraycopy(h, 0, h0, 0, n);
		riverCells = indicesOf(river);
		lakeCells = indicesOf(lake);
		metricCells = lakeCells;
		fieldsDirty = true;
	}

	// ============================================================== breaches

	/**
	 * Opens a breach in a dyke: the invert is set just above the lowest protected-side ground found around the dyke and
	 * a corridor is cut through the embankment. The corridor cells become passable entries whose front clock starts at
	 * the opening time. The building cells are left intact.
	 *
	 * @param g
	 *            the geometry of the dyke (or of the breach)
	 * @param searchRadius
	 *            radius around the geometry in which the invert ground level is searched
	 * @param freeboard
	 *            height of the invert above that ground level
	 * @param floorMin
	 *            the invert is never lower than this level
	 * @param cutHalfWidth
	 *            half-width of the corridor cut around the geometry
	 * @param openTime
	 *            the opening time, in seconds since the start of the engine
	 * @return the number of cells cut
	 */
	public int openBreach(final Geometry g, final double searchRadius, final double freeboard, final double floorMin,
			final double cutHalfWidth, final double openTime) {
		double ground = Double.POSITIVE_INFINITY;
		for (final int i : cellsIntersecting(g.buffer(searchRadius))) {
			if (!dyke[i] && !river[i] && !nodata[i]) { ground = Math.min(ground, zDyn[i]); }
		}
		double target;
		if (ground < Double.POSITIVE_INFINITY) {
			target = ground + freeboard;
		} else {
			double crest = Double.POSITIVE_INFINITY;
			for (final int i : cellsIntersecting(g)) {
				if (!nodata[i] && !building[i]) { crest = Math.min(crest, zDyn[i]); }
			}
			target = crest < Double.POSITIVE_INFINITY ? crest - 5 : floorMin;
		}
		target = Math.max(floorMin, target);
		int cut = 0;
		for (final int i : cellsIntersecting(cutHalfWidth > 0 ? g.buffer(cutHalfWidth) : g)) {
			if (river[i] || nodata[i] || building[i]) { continue; }
			zDyn[i] = Math.min(zDyn[i], target);
			corridor[i] = true;
			breachOpen[i] = Math.min(breachOpen[i], openTime);
			cut++;
		}
		breachesOpen++;
		lastBreachInvert = target;
		fieldsDirty = true;
		return cut;
	}

	// ============================================================== static fields

	/**
	 * Computes the spill level, front distance and front arrival fields. Entries are the land cells touching the river
	 * (front clock 0) and the breach corridors (front clock = their opening time). River, no-data and intact dyke
	 * cells are barriers.
	 *
	 * @param celerity
	 *            the front celerity in m/s
	 */
	public void computeFields(final double celerity) {
		for (int i = 0; i < n; i++) { passable[i] = !nodata[i] && (corridor[i] || !river[i] && !dyke[i]); }
		Arrays.fill(spill, UNREACHABLE);
		Arrays.fill(frontDist, UNREACHABLE);
		Arrays.fill(frontArrival, UNREACHABLE);
		for (int i = 0; i < n; i++) {
			if (!corridor[i] || !passable[i]) { continue; }
			spill[i] = zDyn[i];
			frontDist[i] = 0;
			frontArrival[i] = breachOpen[i];
		}
		// The river side must not stamp corridor cells with t = 0, otherwise that credit would leak through the breach
		// into the protected side the instant it opens
		for (final int r : riverCells) {
			final int x = r % cols, y = r / cols;
			if (x < cols - 1) { seedFromRiver(r + 1); }
			if (x > 0) { seedFromRiver(r - 1); }
			if (y < rows - 1) { seedFromRiver(r + cols); }
			if (y > 0) { seedFromRiver(r - cols); }
		}
		propagateSpill();
		propagateAdditive(frontDist, cellW, cellH, false);
		final double speed = Math.max(1e-6, celerity);
		propagateAdditive(frontArrival, cellW / speed, cellH / speed, true);

		final boolean[] metric = Arrays.copyOf(lake, n);
		int count = 0;
		for (int i = 0; i < n; i++) {
			if (passable[i] && spill[i] < UNREACHABLE / 2) {
				metric[i] = true;
				count++;
			}
		}
		floodable = new int[count];
		count = 0;
		for (int i = 0; i < n; i++) { if (passable[i] && spill[i] < UNREACHABLE / 2) { floodable[count++] = i; } }
		metricCells = indicesOf(metric);
		fieldsDirty = false;
		fieldsCelerity = celerity;
	}

	/**
	 * Seeds a land cell adjacent to the river.
	 *
	 * @param i
	 *            the cell
	 */
	private void seedFromRiver(final int i) {
		if (!passable[i] || corridor[i]) return;
		spill[i] = Math.min(spill[i], zDyn[i]);
		frontDist[i] = 0;
		frontArrival[i] = 0;
	}

	/**
	 * Minimax propagation: S[c] = min over neighbours nb of max(S[nb], zDyn[c]).
	 */
	private void propagateSpill() {
		final IndexedMinHeap heap = new IndexedMinHeap(n, spill);
		for (int i = 0; i < n; i++) { if (spill[i] < UNREACHABLE) { heap.update(i); } }
		while (!heap.isEmpty()) {
			final int u = heap.pop();
			final double su = spill[u];
			final int x = u % cols, y = u / cols;
			for (int k = 0; k < 4; k++) {
				final int v = neighbour(u, x, y, k);
				if (v < 0 || !passable[v]) { continue; }
				final double candidate = Math.max(su, zDyn[v]);
				if (candidate < spill[v]) {
					spill[v] = candidate;
					heap.update(v);
				}
			}
		}
	}

	/**
	 * Additive propagation: D[c] = min over neighbours nb of D[nb] + w, where w is the horizontal or vertical step.
	 * When gated, a corridor cell cannot be reached before its breach opens.
	 *
	 * @param dist
	 *            the field, already seeded
	 * @param wx
	 *            the cost of a horizontal step
	 * @param wy
	 *            the cost of a vertical step
	 * @param gated
	 *            whether corridor cells are time gates
	 */
	private void propagateAdditive(final double[] dist, final double wx, final double wy, final boolean gated) {
		final IndexedMinHeap heap = new IndexedMinHeap(n, dist);
		for (int i = 0; i < n; i++) { if (dist[i] < UNREACHABLE) { heap.update(i); } }
		while (!heap.isEmpty()) {
			final int u = heap.pop();
			final double du = dist[u];
			final int x = u % cols, y = u / cols;
			for (int k = 0; k < 4; k++) {
				final int v = neighbour(u, x, y, k);
				if (v < 0 || !passable[v]) { continue; }
				double candidate = du + (k < 2 ? wx : wy);
				if (gated && corridor[v] && candidate < breachOpen[v]) { candidate = breachOpen[v]; }
				if (candidate < dist[v]) {
					dist[v] = candidate;
					heap.update(v);
				}
			}
		}
	}

	/**
	 * Returns the k-th 4-neighbour (0: east, 1: west, 2: south, 3: north) of a cell, or -1 outside the raster.
	 */
	private int neighbour(final int i, final int x, final int y, final int k) {
		return switch (k) {
			case 0 -> x < cols - 1 ? i + 1 : -1;
			case 1 -> x > 0 ? i - 1 : -1;
			case 2 -> y < rows - 1 ? i + cols : -1;
			default -> y > 0 ? i - cols : -1;
		};
	}

	// ============================================================== dynamics

	/**
	 * Holds the river cells at the water level, without changing anything else (used at initialization).
	 *
	 * @param level
	 *            the water level L
	 * @param baseflow
	 *            the minimum depth kept in the channel
	 */
	public void applyRiverLevel(final double level, final double baseflow) {
		waterLevel = level;
		for (final int r : riverCells) { h[r] = Math.max(baseflow, level - zDyn[r]); }
	}

	/**
	 * Executes one step of the level-pool and updates the indicators.
	 *
	 * @param level
	 *            the water level L (river stage + datum offset)
	 * @param elapsed
	 *            the time elapsed since the start of the engine, in seconds
	 * @param frontLimit
	 *            whether the spreading is limited by the flood front
	 * @param celerity
	 *            the front celerity in m/s
	 * @param baseflow
	 *            the minimum depth kept in the river channel
	 * @param threshold
	 *            the depth above the baseline from which a cell is counted as flooded
	 */
	public void step(final double level, final double elapsed, final boolean frontLimit, final double celerity,
			final double baseflow, final double threshold) {
		if (fieldsDirty || celerity != fieldsCelerity) { computeFields(celerity); }
		applyRiverLevel(level, baseflow);
		final double front = frontLimit ? elapsed : Double.POSITIVE_INFINITY;
		frontReach = frontLimit ? celerity * elapsed : -1;
		for (final int c : floodable) {
			// h >= 0 since zDyn <= S <= L
			if (spill[c] <= level && frontArrival[c] <= front) { h[c] = level - zDyn[c]; }
		}
		final double hours = elapsed / 3600d;
		int wet = 0;
		double volume = 0, deepest = 0;
		for (final int c : metricCells) {
			final double excess = h[c] - h0[c];
			if (excess > threshold) {
				if (arrivalHours[c] < 0) { arrivalHours[c] = hours; }
				if (h[c] > peakDepth[c]) { peakDepth[c] = h[c]; }
				wet++;
				volume += excess;
				deepest = Math.max(deepest, h[c]);
			}
		}
		maxDepth = deepest;
		floodedArea = wet * cellArea;
		floodVolume = volume * cellArea;
		peakFloodedArea = Math.max(peakFloodedArea, floodedArea);
		lastThreshold = threshold;
		stepCount++;
	}

	// ============================================================== derived rasters

	/**
	 * Returns the depth above the initial baseline, max(0, h - h0), refreshed if needed.
	 */
	public double[] floodDepth() {
		if (floodDepthStep != stepCount) {
			for (int i = 0; i < n; i++) { floodDepth[i] = Math.max(0, h[i] - h0[i]); }
			floodDepthStep = stepCount;
		}
		return floodDepth;
	}

	/**
	 * Returns the export raster, refreshed if needed: the channel depth on river cells, the water depth on flooded
	 * land, 0 on dry land and {@link #RASTER_NO_DATA} on no-data cells.
	 */
	public double[] depthRaster() {
		if (depthRasterStep != stepCount) {
			for (int i = 0; i < n; i++) {
				depthRaster[i] = nodata[i] ? RASTER_NO_DATA : river[i] || h[i] - h0[i] > lastThreshold ? h[i] : 0;
			}
			depthRasterStep = stepCount;
		}
		return depthRaster;
	}

	/**
	 * Returns the indices of the true values.
	 */
	private static int[] indicesOf(final boolean[] flags) {
		int count = 0;
		for (final boolean f : flags) { if (f) { count++; } }
		final int[] result = new int[count];
		count = 0;
		for (int i = 0; i < flags.length; i++) { if (flags[i]) { result[count++] = i; } }
		return result;
	}

	/**
	 * A binary min-heap of cell indices keyed by an external array, supporting decrease-key.
	 */
	static final class IndexedMinHeap {

		/** The keys. */
		final double[] keys;

		/** The heap and the position of each cell in it (-1 when absent). */
		final int[] heap, pos;

		/** The size. */
		int size;

		/**
		 * Instantiates a new heap.
		 */
		IndexedMinHeap(final int capacity, final double[] keys) {
			this.keys = keys;
			heap = new int[capacity];
			pos = new int[capacity];
			Arrays.fill(pos, -1);
		}

		/**
		 * Inserts a cell, or moves it up after its key has decreased.
		 */
		void update(final int i) {
			if (pos[i] < 0) {
				heap[size] = i;
				pos[i] = size++;
			}
			siftUp(pos[i]);
		}

		/**
		 * Removes and returns the cell with the smallest key.
		 */
		int pop() {
			final int top = heap[0];
			pos[top] = -1;
			if (--size > 0) {
				heap[0] = heap[size];
				pos[heap[0]] = 0;
				siftDown(0);
			}
			return top;
		}

		/**
		 * Checks if is empty.
		 */
		boolean isEmpty() { return size == 0; }

		/**
		 * Sift up.
		 */
		private void siftUp(int k) {
			final int i = heap[k];
			while (k > 0) {
				final int parent = k - 1 >> 1;
				if (keys[heap[parent]] <= keys[i]) { break; }
				heap[k] = heap[parent];
				pos[heap[k]] = k;
				k = parent;
			}
			heap[k] = i;
			pos[i] = k;
		}

		/**
		 * Sift down.
		 */
		private void siftDown(int k) {
			final int i = heap[k];
			final int half = size >> 1;
			while (k < half) {
				int child = 2 * k + 1;
				if (child + 1 < size && keys[heap[child + 1]] < keys[heap[child]]) { child++; }
				if (keys[i] <= keys[heap[child]]) { break; }
				heap[k] = heap[child];
				pos[heap[k]] = k;
				k = child;
			}
			heap[k] = i;
			pos[i] = k;
		}
	}
}
