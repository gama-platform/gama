/*******************************************************************************************************
 *
 * PathComputer.java, in gama.core, is part of the source code of the GAMA modeling and simulation platform (v.2025-03).
 *
 * (c) 2007-2026 UMI 209 UMMISCO IRD/SU & Partners (IRIT, MIAT, ESPACE-DEV, CTU)
 *
 * Visit https://github.com/gama-platform/gama for license information and contacts.
 *
 ********************************************************************************************************/
package gama.core.util.graph;

import java.util.AbstractList;
import java.util.ArrayList;
import java.util.Collection;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.RandomAccess;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.LinkedBlockingQueue;
import java.util.concurrent.ThreadPoolExecutor;
import java.util.concurrent.TimeUnit;

import org.jgrapht.GraphPath;
import org.jgrapht.alg.interfaces.KShortestPathAlgorithm;
import org.jgrapht.alg.interfaces.ShortestPathAlgorithm;
import org.jgrapht.alg.shortestpath.BellmanFordShortestPath;
import org.jgrapht.alg.shortestpath.BhandariKDisjointShortestPaths;
import org.jgrapht.alg.shortestpath.BidirectionalDijkstraShortestPath;
import org.jgrapht.alg.shortestpath.ContractionHierarchyBidirectionalDijkstra;
import org.jgrapht.alg.shortestpath.DeltaSteppingShortestPath;
import org.jgrapht.alg.shortestpath.DijkstraShortestPath;
import org.jgrapht.alg.shortestpath.TransitNodeRoutingShortestPath;
import org.jgrapht.alg.shortestpath.YenKShortestPath;
import org.jgrapht.alg.util.Pair;
import org.jgrapht.graph.AbstractBaseGraph;
import org.jgrapht.graph.DefaultDirectedGraph;
import org.jgrapht.graph.DefaultUndirectedGraph;
import org.jgrapht.graph.DefaultWeightedEdge;
import org.jgrapht.util.SupplierUtil;

import com.google.common.collect.ImmutableList;

import gama.api.exceptions.GamaRuntimeException;
import gama.api.gaml.types.IType;
import gama.api.gaml.types.Types;
import gama.api.runtime.GamaExecutorService;
import gama.api.runtime.scope.IScope;
import gama.api.types.graph.IGraph;
import gama.api.types.graph.IPath;
import gama.api.types.graph.IPathComputer;
import gama.api.types.list.GamaListFactory;
import gama.api.types.list.IList;
import gama.api.types.map.GamaMapFactory;
import gama.api.types.map.IMap;
import gama.api.types.matrix.GamaMatrixFactory;
import gama.api.types.matrix.IMatrix;
import gama.core.topology.graph.AStar;
import gama.core.topology.graph.FloydWarshallShortestPathsGAMA;
import gama.core.topology.graph.NBAStarPathfinder;
import gama.core.util.matrix.GamaIntMatrix;

/**
 * The Class PathComputer.
 *
 * @author Alexis Drogoul (alexis.drogoul@ird.fr)
 * @param <V>
 *            the value type
 * @param <E>
 *            the element type
 * @date 30 oct. 2023
 */
public class PathComputer<V, E> implements IPathComputer<V, E> {

	/** Shared daemon executor for parallel JGraphT shortest-path algorithms (prevents per-query thread leaks). */
	private static volatile ThreadPoolExecutor sharedRoutingExecutor;

	/**
	 * Returns a shared daemon {@link ThreadPoolExecutor} sized to {@link GamaExecutorService#THREADS_NUMBER}.
	 */
	private static ThreadPoolExecutor getSharedRoutingExecutor() {
		final int targetThreads = Math.max(1, GamaExecutorService.THREADS_NUMBER.getValue());
		ThreadPoolExecutor exec = sharedRoutingExecutor;
		if (exec == null || exec.isShutdown()) {
			synchronized (PathComputer.class) {
				exec = sharedRoutingExecutor;
				if (exec == null || exec.isShutdown()) {
					exec = new ThreadPoolExecutor(targetThreads, targetThreads, 60L, TimeUnit.SECONDS,
							new LinkedBlockingQueue<>(), r -> {
								final Thread t = new Thread(r, "GAMA-GraphRouting");
								t.setDaemon(true);
								return t;
							});
					exec.allowCoreThreadTimeOut(true);
					sharedRoutingExecutor = exec;
				}
			}
		} else if (exec.getMaximumPoolSize() != targetThreads) {
			if (targetThreads > exec.getMaximumPoolSize()) {
				exec.setMaximumPoolSize(targetThreads);
				exec.setCorePoolSize(targetThreads);
			} else {
				exec.setCorePoolSize(targetThreads);
				exec.setMaximumPoolSize(targetThreads);
			}
		}
		return exec;
	}

	/**
	 * Cached suffixes share one route snapshot until a caller modifies an individual list.
	 */
	private static final class RouteSuffix<E> extends AbstractList<E> implements RandomAccess {
		private final List<E> route;
		private final int offset;
		private List<E> mutable;

		RouteSuffix(final List<E> route, final int offset) {
			this.route = route;
			this.offset = offset;
		}

		@Override
		public int size() { return mutable == null ? route.size() - offset : mutable.size(); }

		@Override
		public E get(final int index) {
			java.util.Objects.checkIndex(index, size());
			return mutable == null ? route.get(offset + index) : mutable.get(index);
		}

		private List<E> writable() {
			if (mutable == null) { mutable = new ArrayList<>(route.subList(offset, route.size())); }
			return mutable;
		}

		@Override
		public E set(final int index, final E element) { return writable().set(index, element); }

		@Override
		public void add(final int index, final E element) {
			writable().add(index, element);
			modCount++;
		}

		@Override
		public boolean addAll(final int index, final Collection<? extends E> elements) {
			final boolean changed = writable().addAll(index, elements);
			if (changed) { modCount++; }
			return changed;
		}

		@Override
		public E remove(final int index) {
			final E result = writable().remove(index);
			modCount++;
			return result;
		}

		@Override
		protected void removeRange(final int from, final int to) {
			writable().subList(from, to).clear();
			modCount++;
		}
	}

	/**
	 *
	 */
	private final IGraph<V, E> graph;

	/** The save computed shortest paths. */
	protected boolean saveComputedShortestPaths = true;

	/**
	 * Instantiates a new path computer.
	 *
	 * @author Alexis Drogoul (alexis.drogoul@ird.fr)
	 * @param gamaGraph
	 *            TODO
	 * @date 30 oct. 2023
	 */
	PathComputer(final IGraph<V, E> gamaGraph) {
		graph = gamaGraph;
	}

	/** The version. */
	protected int version = 1;

	/** The shortest path computed. */
	protected volatile Map<Pair<V, V>, IList<IList<E>>> shortestPathComputed = new ConcurrentHashMap<>();

	/**
	 * Builds the value cached for an OD pair with no route: an empty entry. A legitimate cache entry always
	 * holds at least one non-empty route (suffix entries always cover at least one edge), so an empty entry
	 * unambiguously means "no route" and is treated as a cache HIT by the lookups (see
	 * {@link #computeBestRouteBetween} and {@link #getShortestPath(Object, Object)}). Caching it stops
	 * unreachable pairs from re-running the full search on every lookup. Being part of the active generation's
	 * map, it is swapped or dropped by {@link #switchWeightsGeneration} / {@link #invalidateRoutingData} like
	 * every other entry, so a weight change that makes the pair reachable is observed.
	 */
	@SuppressWarnings("unchecked")
	private IList<IList<E>> noRouteEntry() {
		return (IList<IList<E>>) (IList<?>) GamaListFactory.create(Types.LIST);
	}

	/**
	 * Sentinel marking the active routing cache as not bound to any weight map (default weights, or after a
	 * structural invalidation).
	 */
	private static final Object NO_WEIGHTS_MARKER = new Object();

	/**
	 * Maximum number of weight-map generations kept in {@link #weightGenerations}. Routes depend on the graph
	 * weights, so a graph whose weights are switched between a few maps (e.g. one map per travel strategy applied
	 * in turn on a shared road graph) can keep one cache per map instead of recomputing everything at each switch.
	 * The least recently used generation beyond this bound is dropped, which only loses reuse, never validity.
	 */
	private static final int MAX_WEIGHT_GENERATIONS = 8;

	/**
	 * Routing caches stashed per applied weight map using reference identity ({@code ==}) and {@link GamaMap}
	 * mutation version in LRU order (index 0 is least recently used). Using flat reference arrays avoids invoking
	 * {@code Map.hashCode()} / {@code equals()} over thousands of weight-map entries on every {@code with_weights}
	 * switch. Only touched under {@code synchronized(this)}.
	 */
	private final Object[] weightGenKeys = new Object[MAX_WEIGHT_GENERATIONS];
	private final int[] weightGenModVersions = new int[MAX_WEIGHT_GENERATIONS];
	@SuppressWarnings ("unchecked")
	private final Map<Pair<V, V>, IList<IList<E>>>[] weightGenCaches = new Map[MAX_WEIGHT_GENERATIONS];
	private int weightGenCount;

	/** The weight map instance the active {@link #shortestPathComputed} cache belongs to, or {@link #NO_WEIGHTS_MARKER}. */
	private Object currentWeightsMarker = NO_WEIGHTS_MARKER;
	private int currentWeightsModVersion = -1;
	private boolean currentWeightsFullEdgeMap;


	/** The shortest path matrix. */
	protected GamaIntMatrix shortestPathMatrix = null;

	/** The Constant ONLY_FOR_DIRECTED_GRAPH. */
	public static final ImmutableList<PathComputer.KShortestPathAlgorithmEnum> ONLY_FOR_DIRECTED_GRAPH =
			ImmutableList.of(KShortestPathAlgorithmEnum.Bhandari);

	/** The path finding algo. */
	protected PathComputer.ShortestPathAlgorithmEnum pathFindingAlgo = ShortestPathAlgorithmEnum.BidirectionalDijkstra;

	/** The k path finding algo. */
	protected PathComputer.KShortestPathAlgorithmEnum kPathFindingAlgo = KShortestPathAlgorithmEnum.Yen;

	/** The optimizer. */
	private FloydWarshallShortestPathsGAMA<V, E> optimizer;

	/** Compact CSR router replacing JGraphT HashMap/PairingHeap Dijkstra on non-negative graphs. */
	private volatile CompactCsrRouter<V, E> csrRouter;
	private volatile int csrTopologyVersion = -1;
	private volatile int csrWeightsVersion = -1;
	private volatile int topologyVersion = 0;

	/** The contraction hierarchy BD. */
	protected ContractionHierarchyBidirectionalDijkstra<V, E> contractionHierarchyBD = null;

	/** The transit node routing. */
	protected TransitNodeRoutingShortestPath<V, E> transitNodeRouting = null;

	/** The linked J graph. */
	protected AbstractBaseGraph<String, Object> linkedJGraph;

	/** The from linked gto edges. */
	protected Map<Object, Object> fromLinkedGtoEdges;

	/**
	 * Gets the shortest path computed.
	 *
	 * @return the shortest path computed
	 */
	@Override
	public Map<Pair<V, V>, IList<IList<E>>> getShortestPathComputed() { return shortestPathComputed; }

	/**
	 * Gets the shortest path.
	 *
	 * @param s
	 *            the s
	 * @param t
	 *            the t
	 * @return the shortest path
	 */
	@Override
	public IList<E> getShortestPath(final V s, final V t) {
		final Pair<V, V> vp = new Pair<>(s, t);
		final IList<IList<E>> ppc = shortestPathComputed.get(vp);
		if (ppc == null) return null;
		// A cached empty entry is a stored no-route result (see noRouteEntry), not a miss: keep returning an
		// empty route here as the searches would, rather than null (null means "not computed" for this method).
		if (ppc.isEmpty()) return GamaListFactory.create(graph.getGamlType().getContentType());
		return ppc.get(0);
	}

	/**
	 * Save shortest paths.
	 *
	 * @param scope
	 *            the scope
	 * @return the gama int matrix
	 */
	/** Cached random-access vertex list and reverse index map, invalidated on version change. */
	private List<V> cachedVertices;
	private Map<V, Integer> cachedVertexIndices;
	private int cachedVerticesVersion = -1;

	private List<V> getVertexListSnapshot() {
		if (cachedVertices == null || cachedVerticesVersion != version) {
			final Set<V> vSet = graph.vertexSet();
			final List<V> list = new ArrayList<>(vSet);
			final Map<V, Integer> idxMap = new java.util.HashMap<>(list.size());
			for (int i = 0, n = list.size(); i < n; i++) { idxMap.put(list.get(i), i); }
			cachedVertices = list;
			cachedVertexIndices = idxMap;
			cachedVerticesVersion = version;
		}
		return cachedVertices;
	}

	@Override
	public GamaIntMatrix saveShortestPaths(final IScope scope) {
		final IMap<V, Integer> indexVertices = GamaMapFactory.create(graph.getGamlType().getKeyType(), Types.INT);
		final List<V> vertices = getVertexListSnapshot();
		final int nbVertices = vertices.size();

		for (int i = 0; i < nbVertices; i++) { indexVertices.put(vertices.get(i), i); }
		final GamaIntMatrix matrix =
				(GamaIntMatrix) GamaMatrixFactory.create(nbVertices, nbVertices, IType.INT);
		for (int i = 0; i < nbVertices; i++) {
			for (int j = 0; j < nbVertices; j++) { matrix.set(scope, j, i, i); }
		}
		if (optimizer != null) {
			for (int i = 0; i < nbVertices; i++) {
				final V v1 = vertices.get(i);
				for (int j = 0; j < nbVertices; j++) {
					final V v2 = vertices.get(j);
					final GraphPath<V, E> path = optimizer.getShortestPath(v1, v2);
					if (path == null || path.getEdgeList() == null || path.getEdgeList().isEmpty()) { continue; }
					matrix.set(scope, j, i,
							nextVertice(scope, path.getEdgeList().get(0), v1, indexVertices, graph.isDirected()));
				}
			}
		} else if (ShortestPathAlgorithmEnum.FloydWarshall.equals(pathFindingAlgo)) {
			optimizer = new FloydWarshallShortestPathsGAMA<>(graph);
			optimizer.lazyCalculateMatrix();
			for (int i = 0; i < nbVertices; i++) {
				for (int j = 0; j < nbVertices; j++) {
					if (i == j) { continue; }
					matrix.set(scope, j, i, optimizer.succRecur(i, j));
				}
			}
		} else {
			for (int i = 0; i < graph.getVertexMap().size(); i++) {
				final V v1 = vertices.get(i);
				for (int j = 0; j < graph.getVertexMap().size(); j++) {
					if (i == j || matrix.get(scope, j, i) != i) { continue; }
					final V v2 = vertices.get(j);
					final List<E> edges = computeBestRouteBetween(scope, v1, v2);
					// DEBUG.LOG("edges : " + edges);
					if (edges == null) { continue; }
					V source = v1;
					int s = i;
					for (final E edge : edges) {
						// DEBUG.LOG("s : " + s + " j : " + j + "
						// i: " + i);
						if (s != i && matrix.get(scope, j, s) != s) { break; }

						V target = graph.getEdgeTarget(edge);
						if (!graph.isDirected() && target == source) { target = graph.getEdgeSource(edge); }
						final Integer k = indexVertices.get(scope, target);
						// DEBUG.LOG("k : " +k);
						matrix.set(scope, j, s, k);
						s = k;
						source = target;
					}

				}
			}
		}
		return matrix;

	}

	/**
	 * Next vertice.
	 *
	 * @param scope
	 *            the scope
	 * @param edge
	 *            the edge
	 * @param source
	 *            the source
	 * @param indexVertices
	 *            the index vertices
	 * @param isDirected
	 *            the is directed
	 * @return the integer
	 */
	@SuppressWarnings ("unchecked")
	private Integer nextVertice(final IScope scope, final E edge, final V source, final IMap<V, Integer> indexVertices,
			final boolean isDirected) {
		if (isDirected) return indexVertices.get(scope, graph.getEdgeTarget(edge));

		final V target = graph.getEdgeTarget(edge);
		if (target != source) // source = target;
			return indexVertices.get(scope, target);
		return indexVertices.get(scope, graph.getEdgeSource(edge));
	}

	/**
	 * Save paths.
	 *
	 * @param M
	 *            the m
	 * @param vertices
	 *            the vertices
	 * @param nbvertices
	 *            the nbvertices
	 * @param v1
	 *            the v 1
	 * @param i
	 *            the i
	 * @param t
	 *            the t
	 * @return the i list
	 */
	@Override
	public IList savePaths(final int M[], final IList vertices, final int nbvertices, final Object v1, final int i,
			final int t) {
		IList edgesVertices = GamaListFactory.create(graph.getGamlType().getContentType());
		for (int j = 0; j < nbvertices; j++) {
			final IList<E> edges = GamaListFactory.create(graph.getGamlType().getContentType());
			final V vt = (V) vertices.get(j);
			if (v1 == vt) { continue; }
			V vc = vt;
			int previous;
			int next = M[j];
			if (j == next || next == -1) { continue; }
			do {
				final V vn = (V) vertices.get(next);

				final Set<E> eds = graph.getAllEdges(vn, vc);

				E edge = null;
				for (final E ed : eds) {
					if (edge == null || graph.getEdgeWeight(ed) < graph.getEdgeWeight(edge)) { edge = ed; }
				}
				if (edge == null) { break; }
				edges.add(0, edge);
				previous = next;
				next = M[next];
				vc = vn;
			} while (previous != i);
			final Pair vv = new Pair<>(v1, vt);
			if (!shortestPathComputed.containsKey(vv)) {
				final IList<IList<E>> ssp = GamaListFactory.create(Types.LIST.of(graph.getGamlType().getContentType()));
				ssp.add(edges);
				shortestPathComputed.put(vv, ssp);
			}
			if (j == t) { edgesVertices = edges; }
		}
		return edgesVertices;
	}

	/**
	 * Gets the shortest path from matrix.
	 *
	 * @param s
	 *            the s
	 * @param t
	 *            the t
	 * @return the shortest path from matrix
	 */
	@Override
	public IList<E> getShortestPathFromMatrix(final V s, final V t) {
		final List<V> vertices = getVertexListSnapshot();
		final IList<E> edges = GamaListFactory.create(graph.getGamlType().getContentType());
		V vs = s;
		final Integer idxSObj = cachedVertexIndices.get(vs);
		final Integer idxTObj = cachedVertexIndices.get(t);
		if (idxSObj == null || idxTObj == null) return edges;
		final int indexS = idxSObj;
		final int indexT = idxTObj;
		int previous = indexS;
		Integer next = shortestPathMatrix.get(graph.getScope(), indexT, previous);
		if (previous == next) return edges;
		do {
			if (next == -1) return GamaListFactory.create(graph.getGamlType().getContentType());
			final V vn = vertices.get(next);

			final Set<E> eds = graph.getAllEdges(vs, vn);
			E edge = null;
			for (final E ed : eds) {
				if (edge == null || graph.getEdgeWeight(ed) < graph.getEdgeWeight(edge)) { edge = ed; }
			}
			if (edge == null) return GamaListFactory.create(graph.getGamlType().getContentType());
			edges.add(edge);
			previous = next;
			next = shortestPathMatrix.get(graph.getScope(), indexT, next);
			vs = vn;
		} while (previous != indexT);
		return edges;
	}

	/**
	 * Checks if is save computed shortest paths.
	 *
	 * @author Alexis Drogoul (alexis.drogoul@ird.fr)
	 * @return true, if is save computed shortest paths
	 * @date 30 oct. 2023
	 */
	@Override
	public boolean isSaveComputedShortestPaths() { return saveComputedShortestPaths; }

	/**
	 * Sets the save computed shortest paths.
	 *
	 * @author Alexis Drogoul (alexis.drogoul@ird.fr)
	 * @param saveComputedShortestPaths
	 *            the new save computed shortest paths
	 * @date 30 oct. 2023
	 */
	@Override
	public void setSaveComputedShortestPaths(final boolean saveComputedShortestPaths) {
		this.saveComputedShortestPaths = saveComputedShortestPaths;
	}

	/**
	 * Load shortest paths.
	 *
	 * @param scope
	 *            the scope
	 * @param matrix
	 *            the matrix
	 */
	@Override
	public void loadShortestPaths(final IScope scope, final IMatrix matrix) {
		shortestPathMatrix = GamaIntMatrix.from(scope, matrix);

	}

	/**
	 * Compute shortest path between.
	 *
	 * @author Alexis Drogoul (alexis.drogoul@ird.fr)
	 * @param scope
	 *            the scope
	 * @param source
	 *            the source
	 * @param target
	 *            the target
	 * @return the i path
	 * @date 30 oct. 2023
	 */
	@Override
	public IPath<V, E, IGraph<V, E>> computeShortestPathBetween(final IScope scope, final V source, final V target) {
		return graph.pathFromEdges(scope, source, target, computeBestRouteBetween(scope, source, target));
	}

	/**
	 * Gets the shortest path.
	 *
	 * @param scope
	 *            the scope
	 * @param algo
	 *            the algo
	 * @param source
	 *            the source
	 * @param target
	 *            the target
	 * @return the shortest path
	 */
	@Override
	public IList<E> getShortestPath(final IScope scope, final ShortestPathAlgorithm<V, E> algo, final V source,
			final V target) {
		final GraphPath ph = algo.getPath(source, target);
		if (ph == null) return GamaListFactory.create(graph.getGamlType().getKeyType());
		final List<E> re = ph.getEdgeList();
		if (re == null) return GamaListFactory.create(graph.getGamlType().getKeyType());
		return GamaListFactory.<E> create(scope, graph.getGamlType().getContentType(), re);
	}

	/**
	 * Compute best route between.
	 *
	 * @author Alexis Drogoul (alexis.drogoul@ird.fr)
	 * @param scope
	 *            the scope
	 * @param source
	 *            the source
	 * @param target
	 *            the target
	 * @return the i list
	 * @date 30 oct. 2023
	 */
	@Override
	public IList<E> computeBestRouteBetween(final IScope scope, final V source, final V target) {
		if (source.equals(target)) return GamaListFactory.create(graph.getGamlType().getContentType());
		if (shortestPathMatrix != null) {
			final IList<E> edges = getShortestPathFromMatrix(source, target);
			if (saveComputedShortestPaths) { saveShortestPaths(edges, source, target); }
			return edges;
		}
		if (pathFindingAlgo == ShortestPathAlgorithmEnum.FloydWarshall) {
			if (optimizer == null) { optimizer = new FloydWarshallShortestPathsGAMA<>(graph); }
			final GraphPath<V, E> path = optimizer.getShortestPath(source, target);
			if (path == null) return GamaListFactory.create(graph.getGamlType().getContentType());
			return GamaListFactory.create(scope, graph.getGamlType().getContentType(), path.getEdgeList());
		}
		IList<IList<E>> sp = null;
		if (saveComputedShortestPaths) { sp = shortestPathComputed.get(new Pair<>(source, target)); }
		// A cached empty entry is a stored no-route result (see noRouteEntry): an unreachable pair must hit
		// instead of re-running the full search. An empty first route can only be a stored no-route result,
		// since every saved route/suffix entry always covers at least one edge.
		if (sp != null && (sp.isEmpty() || sp.get(0).isEmpty())) {
			return GamaListFactory.create(graph.getGamlType().getContentType());
		}
		IList<E> spl = null;
		if (sp == null) {
			switch (pathFindingAlgo) {
				case NBAStar: {
					final NBAStarPathfinder<V, E> p = new NBAStarPathfinder<>(graph, false);
					spl = p.search(source, target);
					break;
				}
				case NBAStarApprox: {
					final NBAStarPathfinder<V, E> p = new NBAStarPathfinder<>(graph, true);
					spl = p.search(source, target);
					break;
				}
				case AStar: {
					final AStar<V, E> astarAlgo = new AStar<>(graph, source, target);
					spl = astarAlgo.compute();
					break;
				}
				case Dijkstra: {
					final IList<E> csrPath =
							getOrUpdateCsr().findUnidirectional(source, target, graph.getGamlType().getContentType());
					spl = csrPath != null ? csrPath
							: getShortestPath(scope, new DijkstraShortestPath<>(graph), source, target);
					break;
				}
				case BellmannFord:
					spl = getShortestPath(scope, new BellmanFordShortestPath<>(graph), source, target);
					break;
				case DeltaStepping: {
					spl = getShortestPath(scope, new DeltaSteppingShortestPath<>(graph, getSharedRoutingExecutor()),
							source, target);
					break;
				}
				case TransitNodeRouting:
					if (transitNodeRouting == null) {
						transitNodeRouting = new TransitNodeRoutingShortestPath<>(graph, getSharedRoutingExecutor());
					}
					spl = getShortestPath(scope, transitNodeRouting, source, target);
					break;
				case CHBidirectionalDijkstra:
					if (contractionHierarchyBD == null) {
						contractionHierarchyBD =
								new ContractionHierarchyBidirectionalDijkstra<>(graph, getSharedRoutingExecutor());
					}
					spl = getShortestPath(scope, contractionHierarchyBD, source, target);
					break;
				case BidirectionalDijkstra: {
					final IList<E> csrPath =
							getOrUpdateCsr().findBidirectional(source, target, graph.getGamlType().getContentType());
					spl = csrPath != null ? csrPath
							: getShortestPath(scope, new BidirectionalDijkstraShortestPath<>(graph), source, target);
					break;
				}
				case null:
				default:
					break;
			}

			if (saveComputedShortestPaths) {
				if (spl == null || spl.isEmpty()) {
					// Nothing computed (no route, or no algorithm configured): cache the no-route entry so the
					// next lookup hits. Previously an empty result was stored as an entry-with-empty-route and
					// read back as a miss, so unreachable pairs were re-searched on every lookup.
					shortestPathComputed.put(new Pair<>(source, target), noRouteEntry());
				} else {
					saveShortestPaths(spl, source, target);
				}
			}
		} else {
			spl = GamaListFactory.create(scope, graph.getGamlType().getContentType(), sp.get(0));
		}
		return spl;
	}

	/**
	 * Save shortest paths.
	 *
	 * @param edges
	 *            the edges
	 * @param source
	 *            the source
	 * @param target
	 *            the target
	 */
	private void saveShortestPaths(final List<E> edges, final V source, final V target) {
		final Map<Pair<V, V>, IList<IList<E>>> cache = shortestPathComputed;
		if (edges == null || edges.isEmpty()) {
			// No route found (e.g. empty matrix branch result): cache the unambiguous empty no-route entry
			// (see noRouteEntry) instead of an entry holding an empty route, which lookups read as a miss.
			cache.put(new Pair<>(source, target), noRouteEntry());
			return;
		}
		final List<E> route = new ArrayList<>(edges);
		V s = source;
		final IList<IList<E>> spl = GamaListFactory.create(Types.LIST.of(graph.getGamlType().getContentType()));
		spl.add(GamaListFactory.wrap(graph.getGamlType().getContentType(), new RouteSuffix<>(route, 0)));
		cache.put(new Pair<>(source, target), spl);
		for (int i = 0; i < route.size() - 1; i++) {
			final E edge = route.get(i);
			V nwS = graph.getEdgeTarget(edge);
			if (!graph.isDirected() && nwS.equals(s)) { nwS = graph.getEdgeSource(edge); }
			final Pair<V, V> pp = new Pair<>(nwS, target);
			// Skip only when a real route is already stored (it must not be overwritten by another route's
			// suffix); a stored no-route entry is stale for this pair and is replaced, so it can never shadow
			// a reachable suffix within the generation.
			final IList<IList<E>> existing = cache.get(pp);
			if (existing == null || existing.isEmpty()) {
				final IList<IList<E>> spl2 = GamaListFactory.create(graph.getGamlType().getContentType());
				spl2.add(GamaListFactory.wrap(graph.getGamlType().getContentType(), new RouteSuffix<>(route, i + 1)));
				cache.put(pp, spl2);
			}
			s = nwS;

		}
	}

	/**
	 * Compute K shortest paths between.
	 *
	 * @author Alexis Drogoul (alexis.drogoul@ird.fr)
	 * @param scope
	 *            the scope
	 * @param source
	 *            the source
	 * @param target
	 *            the target
	 * @param k
	 *            the k
	 * @return the i list
	 * @date 30 oct. 2023
	 */
	@Override
	public IList<IPath<V, E, IGraph<V, E>>> computeKShortestPathsBetween(final IScope scope, final V source,
			final V target, final int k) {
		if (!graph.isDirected() && ONLY_FOR_DIRECTED_GRAPH.contains(kPathFindingAlgo)) throw GamaRuntimeException.error(
				kPathFindingAlgo.name() + " cannot be used for undirected graphs - use the Yen algorithm for that",
				scope);
		final IList<IList<E>> pathLists = computeKBestRoutesBetween(scope, source, target, k);
		final IList<IPath<V, E, IGraph<V, E>>> paths = GamaListFactory.create(Types.PATH);

		for (final IList<E> p : pathLists) {
			if (p == null) { continue; }
			paths.add(graph.pathFromEdges(scope, source, target, p));
		}
		return paths;
	}

	/**
	 * Ge kt shortest path.
	 *
	 * @param scope
	 *            the scope
	 * @param algo
	 *            the algo
	 * @param source
	 *            the source
	 * @param target
	 *            the target
	 * @param k
	 *            the k
	 * @param useLinkedGraph
	 *            the use linked graph
	 * @return the i list
	 */
	@Override
	@SuppressWarnings ("unchecked")
	public IList<IList<E>> geKtShortestPath(final IScope scope, final KShortestPathAlgorithm algo, final V source,
			final V target, final int k, final boolean useLinkedGraph) {
		final List<GraphPath<V, E>> pathsJGT = algo.getPaths(useLinkedGraph ? source.toString() : source,
				useLinkedGraph ? target.toString() : target, k);

		if (pathsJGT == null) return GamaListFactory.create(graph.getGamlType().getContentType());
		final IList<IList<E>> el = GamaListFactory.create(Types.LIST.of(graph.getGamlType().getContentType()));
		final IList<IList<E>> paths = GamaListFactory.create(Types.LIST.of(graph.getGamlType().getContentType()));

		for (final GraphPath p : pathsJGT) {
			IList<E> path = GamaListFactory.create();
			if (useLinkedGraph) {
				for (Object e : p.getEdgeList()) { path.add((E) fromLinkedGtoEdges.get(e)); }
			} else {
				path.addAll(p.getEdgeList());
			}
			paths.add(path);
			if (saveComputedShortestPaths) { el.add(path); }
		}
		if (saveComputedShortestPaths) { shortestPathComputed.put(new Pair<>(source, target), el); }
		return paths;
	}

	/**
	 * Compute K best routes between.
	 *
	 * @author Alexis Drogoul (alexis.drogoul@ird.fr)
	 * @param scope
	 *            the scope
	 * @param source
	 *            the source
	 * @param target
	 *            the target
	 * @param k
	 *            the k
	 * @return the i list
	 * @date 30 oct. 2023
	 */
	@Override
	public IList<IList<E>> computeKBestRoutesBetween(final IScope scope, final V source, final V target, final int k) {
		final Pair<V, V> pp = new Pair<>(source, target);
		final IList<IList<E>> sps = shortestPathComputed.get(pp);
		if (sps != null && sps.size() >= k) {
			IList<IList<E>> paths = GamaListFactory.create(Types.LIST.of(graph.getGamlType().getContentType()));
			for (final IList<E> sp : sps) {
				paths.add(GamaListFactory.create(scope, graph.getGamlType().getContentType(), sp));
			}
			return paths;
		}
		IList<IList<E>> paths = GamaListFactory.create(Types.LIST.of(graph.getGamlType().getContentType()));
		if (kPathFindingAlgo == KShortestPathAlgorithmEnum.Yen) {
			paths = geKtShortestPath(scope, new YenKShortestPath<>(graph), source, target, k, false);
		} else if (kPathFindingAlgo == KShortestPathAlgorithmEnum.Bhandari) {
			generateGraph();
			paths = geKtShortestPath(scope, new BhandariKDisjointShortestPaths<>(linkedJGraph), source, target, k,
					true);
		}
		return paths;

	}

	/**
	 * Generate graph.
	 */
	@SuppressWarnings ("unchecked")
	void generateGraph() {
		if (linkedJGraph != null) return;
		fromLinkedGtoEdges = GamaMapFactory.create();
		linkedJGraph = graph.isDirected()
				? new DefaultDirectedGraph(SupplierUtil.createStringSupplier(),
						SupplierUtil.createDefaultWeightedEdgeSupplier(), true)
				: new DefaultUndirectedGraph(SupplierUtil.createStringSupplier(),
						SupplierUtil.createDefaultWeightedEdgeSupplier(), true);
		for (Object v : graph.getVertices()) { linkedJGraph.addVertex(v.toString()); }
		for (E e : graph.getEdges()) {
			String s = graph.getEdgeSource(e).toString();
			String t = graph.getEdgeTarget(e).toString();
			if (s.equals(t)) { continue; }
			DefaultWeightedEdge de = (DefaultWeightedEdge) linkedJGraph.addEdge(s, t);
			linkedJGraph.setEdgeWeight(s, t, graph.getWeightOf(e));

			fromLinkedGtoEdges.put(de, e);
		}
	}

	/**
	 * Sets the shortest path algorithm.
	 *
	 * @author Alexis Drogoul (alexis.drogoul@ird.fr)
	 * @param s
	 *            the new shortest path algorithm
	 * @date 30 oct. 2023
	 */
	@Override
	public void setShortestPathAlgorithm(final String s) { pathFindingAlgo = ShortestPathAlgorithmEnum.valueOf(s); }

	/**
	 * Sets the k shortest path algorithm.
	 *
	 * @author Alexis Drogoul (alexis.drogoul@ird.fr)
	 * @param s
	 *            the new k shortest path algorithm
	 * @date 30 oct. 2023
	 */
	@Override
	public void setKShortestPathAlgorithm(final String s) { kPathFindingAlgo = KShortestPathAlgorithmEnum.valueOf(s); }

	/**
	 * Gets the version.
	 *
	 * @author Alexis Drogoul (alexis.drogoul@ird.fr)
	 * @return the version
	 * @date 30 oct. 2023
	 */
	@Override
	public int getVersion() { return version; }

	/**
	 * Sets the version.
	 *
	 * @author Alexis Drogoul (alexis.drogoul@ird.fr)
	 * @param version
	 *            the new version
	 * @date 30 oct. 2023
	 */
	@Override
	public void setVersion(final int version) {
		this.version = version;
		invalidateRoutingData();
	}

	/**
	 * Inc version.
	 *
	 * @author Alexis Drogoul (alexis.drogoul@ird.fr)
	 * @date 30 oct. 2023
	 */
	/**
	 * Returns an up-to-date {@link CompactCsrRouter}, rebuilding topology only when structural mutations occurred and
	 * refreshing edge weights in O(E) on weight-only updates.
	 */
	private CompactCsrRouter<V, E> getOrUpdateCsr() {
		CompactCsrRouter<V, E> router = csrRouter;
		if (router != null && csrTopologyVersion == topologyVersion && csrWeightsVersion == version) return router;
		synchronized (this) {
			router = csrRouter;
			final int curTv = topologyVersion;
			final int curWv = version;
			if (router != null && csrTopologyVersion == curTv && csrWeightsVersion == curWv) return router;
			final Object profileKey = currentWeightsFullEdgeMap && currentWeightsMarker != NO_WEIGHTS_MARKER
					? currentWeightsMarker : null;
			final int profileModVer = currentWeightsModVersion;
			if (router != null && csrTopologyVersion == curTv) {
				if (profileKey != null && router.tryActivateWeightProfile(profileKey, profileModVer)) {
					csrWeightsVersion = curWv;
					return router;
				}
				if (router.refreshWeights(graph, profileKey, profileModVer)) {
					csrWeightsVersion = curWv;
					return router;
				}
			}
			router = CompactCsrRouter.build(graph, profileKey, profileModVer);
			csrRouter = router;
			csrTopologyVersion = curTv;
			csrWeightsVersion = curWv;
			return router;
		}
	}

	@Override
	public void incVersion() {
		topologyVersion++;
		version++;
		invalidateRoutingData();
	}

	/**
	 * Marks a weight-only mutation (no vertices/edges/direction changed), invalidating cached routes while keeping
	 * the CSR topology arrays intact so only {@code double[] edgeWeights} is refreshed.
	 */
	public void incWeightsVersion() {
		version++;
		invalidateRoutingData();
	}

	/**
	 * Switches the routing cache to the generation of the given weight map, preserving the routes already computed
	 * under other weight maps instead of discarding them.
	 * <p>
	 * A route is only valid under the weights it was computed with. Models that alternate a few weight maps on one
	 * graph (e.g. {@code graph with_weights mapPerStrategy} applied in turn per strategy) previously paid a full
	 * recomputation at each switch because every application discarded all cached routes. Here the version still
	 * bumps and derived optimizer state is still invalidated (they embed the old weights), but each weight map keeps
	 * its own bounded route cache. Anything invalidating the graph structure or changing weights out of band still
	 * goes through {@link #invalidateRoutingData()}, which clears every generation.
	 *
	 * @param weightsMarker
	 *            the weight map instance being applied; cache identity is by reference
	 */
	public void switchWeightsGeneration(final Object weightsMarker) {
		switchWeightsGeneration(weightsMarker, -1, false);
	}

	/**
	 * Switches the routing cache and CSR weight profile identity to {@code (weightsMarker, mapModVersion)}, evicting
	 * any stale generation if the same {@link gama.api.types.map.GamaMap} was mutated in place.
	 */
	public void switchWeightsGeneration(final Object weightsMarker, final int mapModVersion,
			final boolean fullEdgeMap) {
		synchronized (this) {
			if (weightsMarker == currentWeightsMarker && mapModVersion == currentWeightsModVersion) { return; }
			final boolean mutatedSameMap = weightsMarker == currentWeightsMarker;
			if (currentWeightsMarker != NO_WEIGHTS_MARKER && !mutatedSameMap && !shortestPathComputed.isEmpty()) {
				// Update existing slot or append as MRU, evicting index 0 (LRU) if full.
				int existing = -1;
				for (int i = 0; i < weightGenCount; i++) {
					if (weightGenKeys[i] == currentWeightsMarker) {
						existing = i;
						break;
					}
				}
				if (existing >= 0) {
					for (int i = existing; i < weightGenCount - 1; i++) {
						weightGenKeys[i] = weightGenKeys[i + 1];
						weightGenModVersions[i] = weightGenModVersions[i + 1];
						weightGenCaches[i] = weightGenCaches[i + 1];
					}
					weightGenKeys[weightGenCount - 1] = currentWeightsMarker;
					weightGenModVersions[weightGenCount - 1] = currentWeightsModVersion;
					weightGenCaches[weightGenCount - 1] = shortestPathComputed;
				} else if (weightGenCount < MAX_WEIGHT_GENERATIONS) {
					weightGenKeys[weightGenCount] = currentWeightsMarker;
					weightGenModVersions[weightGenCount] = currentWeightsModVersion;
					weightGenCaches[weightGenCount] = shortestPathComputed;
					weightGenCount++;
				} else {
					for (int i = 0; i < MAX_WEIGHT_GENERATIONS - 1; i++) {
						weightGenKeys[i] = weightGenKeys[i + 1];
						weightGenModVersions[i] = weightGenModVersions[i + 1];
						weightGenCaches[i] = weightGenCaches[i + 1];
					}
					weightGenKeys[MAX_WEIGHT_GENERATIONS - 1] = currentWeightsMarker;
					weightGenModVersions[MAX_WEIGHT_GENERATIONS - 1] = currentWeightsModVersion;
					weightGenCaches[MAX_WEIGHT_GENERATIONS - 1] = shortestPathComputed;
				}
			}
			Map<Pair<V, V>, IList<IList<E>>> next = null;
			boolean evictedStale = mutatedSameMap;
			for (int i = 0; i < weightGenCount; i++) {
				if (weightGenKeys[i] == weightsMarker) {
					if (weightGenModVersions[i] == mapModVersion) {
						next = weightGenCaches[i];
					} else {
						evictedStale = true;
					}
					for (int j = i; j < weightGenCount - 1; j++) {
						weightGenKeys[j] = weightGenKeys[j + 1];
						weightGenModVersions[j] = weightGenModVersions[j + 1];
						weightGenCaches[j] = weightGenCaches[j + 1];
					}
					weightGenCount--;
					weightGenKeys[weightGenCount] = null;
					weightGenModVersions[weightGenCount] = -1;
					weightGenCaches[weightGenCount] = null;
					break;
				}
			}
			if (evictedStale && csrRouter != null) { csrRouter.evictWeightProfile(weightsMarker); }
			shortestPathComputed = next != null ? next : new ConcurrentHashMap<>();
			currentWeightsMarker = weightsMarker;
			currentWeightsModVersion = mapModVersion;
			currentWeightsFullEdgeMap = fullEdgeMap;
		}
		// Same external effect on version as incVersion: existing paths record the graph version to detect change.
		version++;
		invalidateNonCacheRoutingData();
	}

	private void invalidateRoutingData() {
		synchronized (this) {
			if (!shortestPathComputed.isEmpty()) { shortestPathComputed = new ConcurrentHashMap<>(); }
			currentWeightsMarker = NO_WEIGHTS_MARKER;
			currentWeightsModVersion = -1;
			currentWeightsFullEdgeMap = false;
			java.util.Arrays.fill(weightGenKeys, 0, weightGenCount, null);
			java.util.Arrays.fill(weightGenModVersions, 0, weightGenCount, -1);
			java.util.Arrays.fill(weightGenCaches, 0, weightGenCount, null);
			weightGenCount = 0;
		}
		invalidateNonCacheRoutingData();
	}

	private void invalidateNonCacheRoutingData() {
		optimizer = null;
		contractionHierarchyBD = null;
		transitNodeRouting = null;
		linkedJGraph = null;
		fromLinkedGtoEdges = null;
		cachedVertices = null;
		cachedVertexIndices = null;
	}

	/**
	 * Re init path finder.
	 */
	@Override
	public void reInitPathFinder() {
		optimizer = null;
	}

}