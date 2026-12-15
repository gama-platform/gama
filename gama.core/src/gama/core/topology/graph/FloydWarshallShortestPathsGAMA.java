/*******************************************************************************************************
 *
 * FloydWarshallShortestPathsGAMA.java, in gama.core, is part of the source code of the GAMA modeling and simulation
 * platform .
 *
 * (c) 2007-2026 UMI 209 UMMISCO IRD/SU & Partners (IRIT, MIAT, TLU, CTU)
 *
 * Visit https://github.com/gama-platform/gama for license information and contacts.
 *
 ********************************************************************************************************/
package gama.core.topology.graph;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

import org.jgrapht.Graph;
import org.jgrapht.GraphPath;
import org.jgrapht.alg.util.Pair;
import org.jgrapht.graph.GraphWalk;

import gama.api.GAMA;
import gama.api.types.graph.IGraph;
import gama.api.types.map.GamaMapFactory;
import gama.api.types.map.IMap;
import gama.core.util.matrix.GamaIntMatrix;

/**
 * The Class FloydWarshallShortestPathsGAMA.
 *
 * @param <V>
 *            the value type
 * @param <E>
 *            the element type
 */
// Copy of the jgrapht algorithm: just make it usable with GAMA undirected graph
public class FloydWarshallShortestPathsGAMA<V, E> {

	// TODO Look at the new implementantion of the algorithm in JGraphT 1.0.1 and try to derive from it.

	// ~ Instance fields --------------------------------------------------------

	/** The graph. */
	private final IGraph<V, E> graph;

	/** The vertices. */
	private final List<V> vertices;

	/** The index of each vertex in the distance matrices. */
	private final Map<V, Integer> vertexIndices;

	/** The n shortest paths. */
	private int nShortestPaths = 0;

	/** The diameter. */
	private double diameter = 0.0;

	/** The d. */
	private double[][] d = null;

	/** The backtrace. */
	private int[][] backtrace = null;

	/** The matrix. */
	private GamaIntMatrix matrix = null;

	/** The paths. */
	private IMap<Pair<V, V>, GraphPath<V, E>> paths = null;

	// ~ Constructors -----------------------------------------------------------

	/**
	 * Instantiates a new floyd warshall shortest paths GAMA.
	 *
	 * @param graph
	 *            the graph
	 */
	public FloydWarshallShortestPathsGAMA(final IGraph<V, E> graph) {
		this.graph = graph;
		this.vertices = new ArrayList<>(graph.getVertexMap().keySet());
		this.vertexIndices = new HashMap<>();
		for (int i = 0; i < vertices.size(); i++) { vertexIndices.put(vertices.get(i), i); }

	}

	// ~ Methods ----------------------------------------------------------------

	/**
	 * Instantiates a new floyd warshall shortest paths GAMA.
	 *
	 * @param graph
	 *            the graph
	 * @param matrix
	 *            the matrix
	 */
	public FloydWarshallShortestPathsGAMA(final IGraph<V, E> graph, final GamaIntMatrix matrix) {
		this(graph);
		this.paths = GamaMapFactory.createUnordered();
		nShortestPaths = 0;
		this.matrix = matrix;
	}

	/**
	 * @return the graph on which this algorithm operates
	 */
	public Graph<V, E> getGraph() { return graph; }

	/**
	 * @return total number of shortest paths
	 */
	public int getShortestPathsCount() {
		lazyCalculatePaths();
		return nShortestPaths;
	}

	/**
	 * Gets the d.
	 *
	 * @return the d
	 */
	public double[][] getD() { return d; }

	/**
	 * Gets the backtrace.
	 *
	 * @return the backtrace
	 */
	public int[][] getBacktrace() { return backtrace; }

	/**
	 * Calculates the matrix of all shortest paths, along with the diameter, but does not populate the paths map.
	 */
	@SuppressWarnings ("unchecked")
	public void lazyCalculateMatrix() {
		matrix = null;
		if (d != null) // already done
			return;

		final int n = vertices.size();

		// init the backtrace matrix
		backtrace = new int[n][n];
		for (int i = 0; i < n; i++) { Arrays.fill(backtrace[i], -1); }

		// initialize matrix, 0
		d = new double[n][n];
		for (int i = 0; i < n; i++) { Arrays.fill(d[i], Double.POSITIVE_INFINITY); }

		// initialize matrix, 1
		for (int i = 0; i < n; i++) { d[i][i] = 0.0; }

		// initialize matrix, 2
		final Set<E> edges = graph.edgeSet();

		for (final E edge : edges) {
			final V v1 = graph.getEdgeSource(edge);
			final V v2 = graph.getEdgeTarget(edge);

			final int v_1 = vertexIndices.getOrDefault(v1, -1);
			final int v_2 = vertexIndices.getOrDefault(v2, -1);

			d[v_1][v_2] = graph.getEdgeWeight(edge);
			if (!graph.isDirected()) { d[v_2][v_1] = graph.getEdgeWeight(edge); }
		}

		// run fw alg
		for (int k = 0; k < n; k++) {
			final double[] dk = d[k];
			for (int i = 0; i < n; i++) {
				final double[] di = d[i];
				final double dik = di[k];
				if (dik == Double.POSITIVE_INFINITY) { continue; }
				final int[] bi = backtrace[i];
				for (int j = 0; j < n; j++) {
					final double ik_kj = dik + dk[j];
					if (ik_kj < di[j]) {
						di[j] = ik_kj;
						bi[j] = k;
						if (ik_kj > diameter) { diameter = ik_kj; }
					}
				}
			}
		}
	}

	/**
	 * @return the diameter (longest of all the shortest paths) computed for the graph
	 */
	public double getDiameter() {
		lazyCalculateMatrix();
		return diameter;
	}

	/**
	 * Shortest path recur.
	 *
	 * @param edges
	 *            the edges
	 * @param v_a
	 *            the v a
	 * @param v_b
	 *            the v b
	 */
	public void shortestPathRecur(final List<E> edges, final int v_a, final int v_b) {
		final int k = backtrace[v_a][v_b];

		if (k == -1) {
			final Set<E> edgs = graph.getAllEdges(vertices.get(v_a), vertices.get(v_b));
			double minW = Double.MAX_VALUE;
			E edge = null;
			for (final E e : edgs) {
				final double ew = graph.getEdgeWeight(e);
				if (ew < minW) {
					minW = ew;
					edge = e;
				}
			}
			if (edge != null) { edges.add(edge); }
		} else {
			shortestPathRecur(edges, v_a, k);
			shortestPathRecur(edges, k, v_b);
		}
	}

	/**
	 * Succ recur.
	 *
	 * @param v_a
	 *            the v a
	 * @param v_b
	 *            the v b
	 * @return the int
	 */
	public int succRecur(final int v_a, final int v_b) {
		final int k = backtrace[v_a][v_b];
		if (k != -1) return succRecur(v_a, k);
		if (!graph.containsEdge(vertices.get(v_a), vertices.get(v_b))) return -1;
		return v_b;
	}

	/**
	 * Get the shortest path between two vertices. Note: The paths are calculated using a recursive algorithm. It *will*
	 * give problems on paths longer than the stack allows.
	 *
	 * @param a
	 *            From vertice
	 * @param b
	 *            To vertice
	 *
	 * @return the path, or null if none found
	 */
	public GraphPath<V, E> getShortestPath(final V a, final V b) {
		lazyCalculatePaths();
		return getShortestPathImpl(a, b);
	}

	/**
	 * Gets the shortest path impl.
	 *
	 * @param a
	 *            the a
	 * @param b
	 *            the b
	 * @return the shortest path impl
	 */
	private GraphPath<V, E> getShortestPathImpl(final V a, final V b) {
		final boolean cachePaths = paths != null && graph.getPathComputer().isSaveComputedShortestPaths();
		final Pair<V, V> cacheKey = cachePaths ? new Pair<>(a, b) : null;
		if (cacheKey != null) {
			final GraphPath<V, E> cached = paths.get(cacheKey);
			if (cached != null) return cached;
		}
		int v_a = vertexIndices.getOrDefault(a, -1);
		final int v_b = vertexIndices.getOrDefault(b, -1);
		if (v_a < 0 || v_b < 0) return null;
		int prev = v_a;
		final List<E> edges = new ArrayList<>();
		if (matrix != null) {
			v_a = matrix.get(GAMA.getRuntimeScope(), v_b, v_a);
			if (v_a != -1) {
				while (prev != v_b) {
					final Set<E> eds = graph.getAllEdges(vertices.get(prev), vertices.get(v_a));
					if (eds.isEmpty()) return null;
					double minW = Double.MAX_VALUE;
					E ed = null;
					for (final E e : eds) {
						final double w = graph.getEdgeWeight(e);
						if (w < minW) {
							minW = w;
							ed = e;
						}
					}
					edges.add(ed);
					if (prev != v_b) {
						prev = v_a;
						// redundant: v_a = matrix.get(GAMA.getRuntimeScope(), v_b, v_a);
					}
				}
			}
		} else {
			shortestPathRecur(edges, v_a, v_b);
		}

		// no path, return null
		if (edges.size() < 1) return null;
		final GraphWalk<V, E> path = new GraphWalk<>(graph, a, b, edges, edges.size());
		if (cacheKey != null) {
			paths.put(cacheKey, path);
			nShortestPaths++;
		}
		return path;
	}

	/**
	 * Calculate the shortest paths (not done per default)
	 */
	private void lazyCalculatePaths() {
		// already we have calculated it once.
		if (paths != null || matrix != null) return;

		lazyCalculateMatrix();

		this.paths = GamaMapFactory.createUnordered();

		nShortestPaths = 0;

	}
}

// End FloydWarshallShortestPaths.java