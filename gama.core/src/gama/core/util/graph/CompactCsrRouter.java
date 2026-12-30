/*******************************************************************************************************
 *
 * CompactCsrRouter.java, in gama.core, is part of the source code of the GAMA modeling and simulation platform
 * (v.2025-03).
 *
 * (c) 2007-2026 UMI 209 UMMISCO IRD/SU & Partners (IRIT, MIAT, ESPACE-DEV, CTU)
 *
 * Visit https://github.com/gama-platform/gama for license information and contacts.
 *
 ********************************************************************************************************/
package gama.core.util.graph;

import java.util.Arrays;
import java.util.HashMap;
import java.util.Map;
import java.util.concurrent.atomic.AtomicInteger;

import gama.api.gaml.types.IType;
import gama.api.types.graph.IGraph;
import gama.api.types.graph._Edge;
import gama.api.types.list.GamaListFactory;
import gama.api.types.list.IList;

/**
 * Compact Compressed-Sparse-Row (CSR) shortest-path engine for {@link IGraph}, replacing JGraphT's HashMap- and
 * PairingHeap-heavy Dijkstra/BidirectionalDijkstra on non-negative finite weighted graphs.
 * <p>
 * Topology arrays are immutable once built and invalidated only on structural mutations. Edge weights are stored inside
 * atomic {@link WeightProfile} snapshots cached in an 8-slot LRU table keyed by {@code (weightMapRef, modVersion)},
 * so alternating {@code with_weights} across several static weight maps swaps profiles in O(1) without reallocating
 * {@code double[E]} or discarding precomputed ALT landmarks.
 * <p>
 * On graphs with at least {@value #ALT_MIN_VERTICES} vertices, each active {@link WeightProfile} lazily precomputes up
 * to {@value #ALT_NUM_LANDMARKS} farthest-point landmarks after {@value #ALT_WARMUP_QUERIES} queries and switches
 * {@link #findBidirectional} / {@link #findUnidirectional} to exact, consistent ALT (A* + Landmarks + Triangle
 * Inequality), pruning the search space while guaranteeing optimal shortest-path distances.
 */
final class CompactCsrRouter<V, E> {

	/** Maximum number of full-edge weight profiles (weights + ALT landmarks) cached per CSR topology. */
	private static final int MAX_PROFILES = 8;

	/** Minimum vertex count before lazy ALT landmark preprocessing pays off over plain bidirectional CSR Dijkstra. */
	private static final int ALT_MIN_VERTICES = 256;

	/** Queries served on a weight profile before building ALT landmarks (keeps one-shot graphs at zero overhead). */
	private static final int ALT_WARMUP_QUERIES = 4;

	/** Number of farthest-point landmarks (8 doubles = 64 bytes = 1 CPU cache line per vertex). */
	private static final int ALT_NUM_LANDMARKS = 8;

	/**
	 * Slight conservative factor on triangle-inequality bounds so IEEE-754 rounding in landmark SSSP sums can never
	 * violate consistency ({@code w(u,v) - p(u) + p(v) >= 0}) on positive edges.
	 */
	private static final double ALT_SCALE = 1.0 - 1e-11;

	/**
	 * Immutable-weight snapshot pairing a CSR {@code double[] edgeWeights} array with its lazily computed
	 * {@link AltLandmarks}. Published via a single {@code volatile} reference so queries always observe a consistent
	 * {@code (weights, landmarks)} pair even during concurrent weight switches.
	 */
	private static final class WeightProfile {
		final Object marker;
		final int modVersion;
		final double[] weights;
		final boolean invalidWeight;
		final AtomicInteger queryCount = new AtomicInteger();
		volatile AltLandmarks landmarks;

		WeightProfile(final Object marker, final int modVersion, final double[] weights, final boolean invalidWeight) {
			this.marker = marker;
			this.modVersion = modVersion;
			this.weights = weights;
			this.invalidWeight = invalidWeight;
		}
	}

	/**
	 * Vertex-interleaved landmark distance tables ({@code distFrom[v * k + i] = dist(L_i -> v)},
	 * {@code distTo[v * k + i] = dist(v -> L_i)}; aliased when undirected) so evaluating all {@code k <= 8} landmarks
	 * for a vertex touches a single 64-byte cache line.
	 */
	private static final class AltLandmarks {
		static final AltLandmarks NONE = new AltLandmarks(0, null, null);
		final int k;
		final double[] distFrom;
		final double[] distTo;

		AltLandmarks(final int k, final double[] distFrom, final double[] distTo) {
			this.k = k;
			this.distFrom = distFrom;
			this.distTo = distTo;
		}
	}

	private final boolean directed;
	private final int numVertices;
	private final int numEdges;
	private final Object[] idToEdge;
	private final Map<V, Integer> vertexToId;

	/** Forward adjacency in CSR layout: edges out of vertex u occupy [outHead[u], outHead[u + 1]). */
	private final int[] outHead;
	private final int[] outTarget;
	private final int[] outEdgeIdx;

	/** Reverse adjacency in CSR layout (aliased to forward arrays when the graph is undirected). */
	private final int[] inHead;
	private final int[] inTarget;
	private final int[] inEdgeIdx;

	/** Edge wrapper array aligned with {@link #idToEdge} for GamaGraph (enables O(E) weight refresh without HashMap probes). */
	private final _Edge<?, ?>[] idToEdgeWrapper;

	/** 8-slot LRU table of cached full-edge weight profiles (mutated only under PathComputer's monitor). */
	private final WeightProfile[] profiles = new WeightProfile[MAX_PROFILES];
	private int profileCount;

	/** Currently active weight profile (atomic pairing of edge weights and their ALT landmarks). */
	private volatile WeightProfile activeProfile;

	/** Thread-local reusable search buffers so queries allocate zero scratch arrays and never contend. */
	private static final ThreadLocal<SearchScratch> SCRATCH = ThreadLocal.withInitial(SearchScratch::new);

	private CompactCsrRouter(final boolean directed, final int numVertices, final int numEdges,
			final Object[] idToEdge, final _Edge<?, ?>[] idToEdgeWrapper, final Map<V, Integer> vertexToId,
			final int[] outHead, final int[] outTarget, final int[] outEdgeIdx, final int[] inHead,
			final int[] inTarget, final int[] inEdgeIdx, final WeightProfile initialProfile) {
		this.directed = directed;
		this.numVertices = numVertices;
		this.numEdges = numEdges;
		this.idToEdge = idToEdge;
		this.idToEdgeWrapper = idToEdgeWrapper;
		this.vertexToId = vertexToId;
		this.outHead = outHead;
		this.outTarget = outTarget;
		this.outEdgeIdx = outEdgeIdx;
		this.inHead = inHead;
		this.inTarget = inTarget;
		this.inEdgeIdx = inEdgeIdx;
		this.activeProfile = initialProfile;
		if (initialProfile.marker != null) {
			this.profiles[0] = initialProfile;
			this.profileCount = 1;
		}
	}

	/** Builds a CSR snapshot from the given graph without binding a cached weight profile key. */
	static <V, E> CompactCsrRouter<V, E> build(final IGraph<V, E> graph) {
		return build(graph, null, -1);
	}

	/**
	 * Builds a CSR snapshot from the given graph, optionally registering the initial edge weights under
	 * {@code (profileMarker, profileModVersion)} in the 8-slot profile cache.
	 */
	@SuppressWarnings ("unchecked")
	static <V, E> CompactCsrRouter<V, E> build(final IGraph<V, E> graph, final Object profileMarker,
			final int profileModVersion) {
		final boolean directed = graph.isDirected();
		final var vertexSet = graph.vertexSet();
		final int vCount = vertexSet.size();
		final Map<V, Integer> vToId = new HashMap<>((int) (vCount / 0.75f) + 1);
		int vIdx = 0;
		for (final V v : vertexSet) { vToId.put(v, vIdx++); }

		// Fast path for GamaGraph: iterate edgeMap entries directly (avoids per-edge HashMap probes).
		final int eCount;
		final Object[] edges;
		final _Edge<?, ?>[] edgeWrappers;
		final int[] srcIds;
		final int[] tgtIds;
		final double[] weights;
		boolean invalidWeight = false;

		if (graph instanceof GamaGraph<V, E> gg) {
			final Map<E, _Edge<V, E>> edgeMap = gg.getEdgeMap();
			eCount = edgeMap.size();
			edges = new Object[eCount];
			edgeWrappers = new _Edge<?, ?>[eCount];
			srcIds = new int[eCount];
			tgtIds = new int[eCount];
			weights = new double[eCount];
			int eIdx = 0;
			for (final Map.Entry<E, _Edge<V, E>> entry : edgeMap.entrySet()) {
				final E e = entry.getKey();
				final _Edge<V, E> wrapper = entry.getValue();
				edges[eIdx] = e;
				edgeWrappers[eIdx] = wrapper;
				final Integer s = vToId.get(wrapper.getSource());
				final Integer t = vToId.get(wrapper.getTarget());
				srcIds[eIdx] = s == null ? -1 : s;
				tgtIds[eIdx] = t == null ? -1 : t;
				final double w = wrapper.getWeight();
				weights[eIdx] = w;
				if (w < 0.0 || !Double.isFinite(w)) { invalidWeight = true; }
				eIdx++;
			}
		} else {
			final var edgeSet = graph.edgeSet();
			eCount = edgeSet.size();
			edges = new Object[eCount];
			edgeWrappers = null;
			srcIds = new int[eCount];
			tgtIds = new int[eCount];
			weights = new double[eCount];
			int eIdx = 0;
			for (final E e : edgeSet) {
				edges[eIdx] = e;
				final Integer s = vToId.get(graph.getEdgeSource(e));
				final Integer t = vToId.get(graph.getEdgeTarget(e));
				srcIds[eIdx] = s == null ? -1 : s;
				tgtIds[eIdx] = t == null ? -1 : t;
				final double w = graph.getEdgeWeight(e);
				weights[eIdx] = w;
				if (w < 0.0 || !Double.isFinite(w)) { invalidWeight = true; }
				eIdx++;
			}
		}

		final int[] outDeg = new int[vCount];
		final int[] inDeg = directed ? new int[vCount] : null;
		int totalOut = 0;
		for (int i = 0; i < eCount; i++) {
			final int u = srcIds[i];
			final int v = tgtIds[i];
			if (u < 0 || v < 0 || u == v) { continue; }
			outDeg[u]++;
			totalOut++;
			if (directed) {
				inDeg[v]++;
			} else {
				outDeg[v]++;
				totalOut++;
			}
		}

		final int[] outHead = new int[vCount + 1];
		for (int i = 0; i < vCount; i++) { outHead[i + 1] = outHead[i] + outDeg[i]; }
		final int[] outTarget = new int[totalOut];
		final int[] outEdgeIdx = new int[totalOut];
		final int[] outCursor = Arrays.copyOf(outHead, vCount);

		final int[] inHead;
		final int[] inTarget;
		final int[] inEdgeIdx;
		final int[] inCursor;
		if (directed) {
			inHead = new int[vCount + 1];
			for (int i = 0; i < vCount; i++) { inHead[i + 1] = inHead[i] + inDeg[i]; }
			inTarget = new int[totalOut];
			inEdgeIdx = new int[totalOut];
			inCursor = Arrays.copyOf(inHead, vCount);
		} else {
			inHead = outHead;
			inTarget = outTarget;
			inEdgeIdx = outEdgeIdx;
			inCursor = null;
		}

		for (int i = 0; i < eCount; i++) {
			final int u = srcIds[i];
			final int v = tgtIds[i];
			if (u < 0 || v < 0 || u == v) { continue; }
			final int p = outCursor[u]++;
			outTarget[p] = v;
			outEdgeIdx[p] = i;
			if (directed) {
				final int q = inCursor[v]++;
				inTarget[q] = u;
				inEdgeIdx[q] = i;
			} else {
				final int q = outCursor[v]++;
				outTarget[q] = u;
				outEdgeIdx[q] = i;
			}
		}

		final WeightProfile initial = new WeightProfile(profileMarker, profileModVersion, weights, invalidWeight);
		return new CompactCsrRouter<>(directed, vCount, eCount, edges, edgeWrappers, vToId, outHead, outTarget,
				outEdgeIdx, inHead, inTarget, inEdgeIdx, initial);
	}

	/**
	 * Attempts an O(1) swap to a previously cached full-edge {@link WeightProfile} matching
	 * {@code (marker, modVersion)}. Preserves both the {@code double[]} weights and any precomputed ALT landmarks.
	 * Must be called under {@link PathComputer}'s monitor.
	 */
	boolean tryActivateWeightProfile(final Object marker, final int modVersion) {
		if (marker == null) return false;
		final WeightProfile cur = this.activeProfile;
		if (cur.marker == marker && cur.modVersion == modVersion) return true;
		for (int i = 0; i < profileCount; i++) {
			final WeightProfile p = profiles[i];
			if (p.marker == marker) {
				if (p.modVersion == modVersion) {
					if (i < profileCount - 1) {
						System.arraycopy(profiles, i + 1, profiles, i, profileCount - 1 - i);
						profiles[profileCount - 1] = p;
					}
					this.activeProfile = p;
					return true;
				}
				// Same map mutated in place: evict stale entry.
				System.arraycopy(profiles, i + 1, profiles, i, profileCount - 1 - i);
				profiles[--profileCount] = null;
				return false;
			}
		}
		return false;
	}

	/** Evicts any cached profile associated with {@code marker} (e.g. after an in-place {@code GamaMap} mutation). */
	void evictWeightProfile(final Object marker) {
		if (marker == null) return;
		for (int i = 0; i < profileCount; i++) {
			if (profiles[i].marker == marker) {
				System.arraycopy(profiles, i + 1, profiles, i, profileCount - 1 - i);
				profiles[--profileCount] = null;
				break;
			}
		}
	}

	/** Refreshes edge weights without registering a cached profile key. */
	boolean refreshWeights(final IGraph<V, E> graph) {
		return refreshWeights(graph, null, -1);
	}

	/**
	 * Refreshes edge weights from {@code graph} without rebuilding the CSR topology arrays, stashing the resulting
	 * {@link WeightProfile} in the 8-slot LRU cache when {@code profileMarker != null}. Returns {@code false} if the
	 * graph's edge count or direction changed and a full rebuild is required.
	 */
	@SuppressWarnings ("unchecked")
	boolean refreshWeights(final IGraph<V, E> graph, final Object profileMarker, final int profileModVersion) {
		if (graph.isDirected() != directed || graph.vertexSet().size() != numVertices) return false;
		final double[] nextWeights = new double[numEdges];
		boolean invalid = false;
		if (graph instanceof GamaGraph<V, E> gg) {
			final Map<E, _Edge<V, E>> edgeMap = gg.getEdgeMap();
			if (edgeMap.size() != numEdges) return false;
			if (idToEdgeWrapper != null) {
				// Fast sequential read: PathComputer guarantees topologyVersion is unchanged when calling refreshWeights.
				for (int i = 0; i < numEdges; i++) {
					final double w = idToEdgeWrapper[i].getWeight();
					nextWeights[i] = w;
					if (w < 0.0 || !Double.isFinite(w)) { invalid = true; }
				}
			} else {
				for (int i = 0; i < numEdges; i++) {
					final _Edge<V, E> wrapper = edgeMap.get(idToEdge[i]);
					if (wrapper == null) return false;
					final double w = wrapper.getWeight();
					nextWeights[i] = w;
					if (w < 0.0 || !Double.isFinite(w)) { invalid = true; }
				}
			}
		} else {
			if (graph.edgeSet().size() != numEdges) return false;
			for (int i = 0; i < numEdges; i++) {
				final double w = graph.getEdgeWeight((E) idToEdge[i]);
				nextWeights[i] = w;
				if (w < 0.0 || !Double.isFinite(w)) { invalid = true; }
			}
		}
		final WeightProfile next = new WeightProfile(profileMarker, profileModVersion, nextWeights, invalid);
		if (profileMarker != null) {
			evictWeightProfile(profileMarker);
			if (profileCount < MAX_PROFILES) {
				profiles[profileCount++] = next;
			} else {
				System.arraycopy(profiles, 1, profiles, 0, MAX_PROFILES - 1);
				profiles[MAX_PROFILES - 1] = next;
			}
		}
		this.activeProfile = next;
		return true;
	}

	boolean hasInvalidWeight() { return activeProfile.invalidWeight; }

	/** Package-private helper for diagnostics/testing: returns active ALT landmark count (0 if not yet built). */
	int activeLandmarkCount() {
		final AltLandmarks lm = activeProfile.landmarks;
		return lm == null ? 0 : lm.k;
	}

	/** Package-private helper for diagnostics/testing: returns identity of the active weights array. */
	double[] activeWeightsArray() { return activeProfile.weights; }

	/**
	 * Returns precomputed ALT landmarks for {@code profile}, computing them lazily once {@code numVertices} and
	 * {@code profile.queryCount} cross their respective thresholds.
	 */
	private AltLandmarks getOrComputeLandmarks(final WeightProfile profile) {
		AltLandmarks lm = profile.landmarks;
		if (lm != null) return lm;
		if (numVertices < ALT_MIN_VERTICES || numEdges == 0 || profile.invalidWeight) return null;
		if (profile.queryCount.incrementAndGet() < ALT_WARMUP_QUERIES) return null;
		synchronized (profile) {
			lm = profile.landmarks;
			if (lm != null) return lm;
			lm = buildLandmarks(profile.weights);
			profile.landmarks = lm;
			return lm;
		}
	}

	/**
	 * Selects up to {@value #ALT_NUM_LANDMARKS} well-spaced landmarks on the largest weakly-connected component via
	 * farthest-point greedy selection and stores vertex-interleaved SSSP distance tables.
	 */
	private AltLandmarks buildLandmarks(final double[] weights) {
		final int n = numVertices;
		// 1. O(V + E) scan to locate a seed vertex inside the largest weakly-connected component so disconnected
		//    tiny islands cannot steal landmark slots.
		final boolean[] visited = new boolean[n];
		final int[] queue = new int[n];
		int bestSeed = -1;
		int bestSize = 0;
		for (int v = 0; v < n; v++) {
			if (visited[v]) { continue; }
			if (outHead[v] == outHead[v + 1] && (!directed || inHead[v] == inHead[v + 1])) {
				visited[v] = true;
				continue;
			}
			int head = 0;
			int tail = 0;
			visited[v] = true;
			queue[tail++] = v;
			while (head < tail) {
				final int u = queue[head++];
				for (int idx = outHead[u], end = outHead[u + 1]; idx < end; idx++) {
					final int w = outTarget[idx];
					if (!visited[w]) {
						visited[w] = true;
						queue[tail++] = w;
					}
				}
				if (directed) {
					for (int idx = inHead[u], end = inHead[u + 1]; idx < end; idx++) {
						final int w = inTarget[idx];
						if (!visited[w]) {
							visited[w] = true;
							queue[tail++] = w;
						}
					}
				}
			}
			if (tail > bestSize) {
				bestSize = tail;
				bestSeed = v;
			}
		}
		if (bestSeed < 0 || bestSize < 16) return AltLandmarks.NONE;

		final SearchScratch sc = SCRATCH.get();
		sc.ensureCapacity(n);

		// 2. Push initial landmark to the perimeter of the giant component (1 quick SSSP from bestSeed).
		final double[] probe = new double[n];
		int firstLandmark = runSssp(bestSeed, true, weights, probe, sc);
		if (firstLandmark == bestSeed && directed) {
			firstLandmark = runSssp(bestSeed, false, weights, probe, sc);
		}

		// 3. Farthest-point selection of up to K landmarks.
		final int maxK = Math.min(ALT_NUM_LANDMARKS, bestSize);
		final double[][] rawFrom = new double[maxK][];
		final double[][] rawTo = directed ? new double[maxK][] : rawFrom;
		final double[] minDist = new double[n];
		Arrays.fill(minDist, Double.POSITIVE_INFINITY);
		final boolean[] chosen = new boolean[n];

		int cur = firstLandmark;
		int actualK = 0;
		for (int i = 0; i < maxK; i++) {
			chosen[cur] = true;
			final double[] dFrom = new double[n];
			runSssp(cur, true, weights, dFrom, sc);
			rawFrom[i] = dFrom;
			final double[] dTo;
			if (directed) {
				dTo = new double[n];
				runSssp(cur, false, weights, dTo, sc);
				rawTo[i] = dTo;
			} else {
				dTo = dFrom;
			}
			actualK++;

			int nextLandmark = -1;
			double farthest = -1.0;
			for (int v = 0; v < n; v++) {
				final double dfv = dFrom[v];
				final double dtv = dTo[v];
				final double dv = dfv < dtv ? dfv : dtv;
				if (dv < minDist[v]) { minDist[v] = dv; }
				if (!chosen[v]) {
					final double md = minDist[v];
					if (md < Double.POSITIVE_INFINITY && md > farthest) {
						farthest = md;
						nextLandmark = v;
					}
				}
			}
			if (nextLandmark < 0 || farthest <= 0.0) { break; }
			cur = nextLandmark;
		}

		if (actualK == 0) return AltLandmarks.NONE;

		// 4. Interleave [v * actualK + i] so all landmark reads for a vertex fit in one 64-byte cache line.
		final double[] flatFrom = new double[n * actualK];
		for (int v = 0; v < n; v++) {
			final int base = v * actualK;
			for (int i = 0; i < actualK; i++) { flatFrom[base + i] = rawFrom[i][v]; }
		}
		final double[] flatTo;
		if (directed) {
			flatTo = new double[n * actualK];
			for (int v = 0; v < n; v++) {
				final int base = v * actualK;
				for (int i = 0; i < actualK; i++) { flatTo[base + i] = rawTo[i][v]; }
			}
		} else {
			flatTo = flatFrom;
		}
		return new AltLandmarks(actualK, flatFrom, flatTo);
	}

	/**
	 * Runs single-source Dijkstra from {@code start} (forward if {@code forward}, backward along {@code in*} otherwise),
	 * filling {@code outDist} with exact shortest distances ({@link Double#POSITIVE_INFINITY} if unreachable) and
	 * returning the farthest finite reached vertex.
	 */
	private int runSssp(final int start, final boolean forward, final double[] weights, final double[] outDist,
			final SearchScratch sc) {
		Arrays.fill(outDist, Double.POSITIVE_INFINITY);
		final int stamp = sc.nextStamp();
		final int[] settled = sc.settledF;
		final IntDoubleHeap heap = sc.heapF;
		final int[] heads = forward ? outHead : inHead;
		final int[] targets = forward ? outTarget : inTarget;
		final int[] edgeIdxs = forward ? outEdgeIdx : inEdgeIdx;

		heap.reset(stamp);
		outDist[start] = 0.0;
		heap.pushOrDecrease(start, 0.0);

		int farthestNode = start;
		double farthestDist = 0.0;
		while (heap.size > 0) {
			final int u = heap.popMin();
			if (settled[u] == stamp) { continue; }
			settled[u] = stamp;
			final double du = outDist[u];
			if (du > farthestDist) {
				farthestDist = du;
				farthestNode = u;
			}
			for (int idx = heads[u], end = heads[u + 1]; idx < end; idx++) {
				final int v = targets[idx];
				final double nd = du + weights[edgeIdxs[idx]];
				if (nd < outDist[v]) {
					outDist[v] = nd;
					heap.pushOrDecrease(v, nd);
				}
			}
		}
		return farthestNode;
	}

	/**
	 * Computes an optimal shortest path via bidirectional ALT (when landmarks are active) or bidirectional Dijkstra on
	 * flat CSR arrays. Returns {@code null} when source/target is absent from the graph or weights are invalid so
	 * callers can fall back to JGraphT's exact error/handling path.
	 */
	@SuppressWarnings ("unchecked")
	IList<E> findBidirectional(final V source, final V target, final IType<?> edgeContentType) {
		final WeightProfile profile = this.activeProfile;
		if (profile.invalidWeight) return null;
		final Integer sObj = vertexToId.get(source);
		final Integer tObj = vertexToId.get(target);
		if (sObj == null || tObj == null) return null;
		final int src = sObj;
		final int tgt = tObj;
		if (src == tgt) return GamaListFactory.create(edgeContentType);

		final AltLandmarks lm = getOrComputeLandmarks(profile);
		if (lm != null && lm.k > 0) {
			final IList<E> altResult = findBidirectionalAlt(src, tgt, profile.weights, lm, edgeContentType);
			if (altResult != null) return altResult;
		}
		return findBidirectionalPlain(src, tgt, profile.weights, edgeContentType);
	}

	/**
	 * Bidirectional ALT with consistent average potential {@code pF(v) = 0.5 * ALT_SCALE * (hF(v) - hB(v))},
	 * {@code pB(v) = -pF(v)}. Because {@code pF(v) + pB(v) == 0} identically and every active landmark distance is
	 * guaranteed finite on all unpruned vertices, reduced weights are non-negative and {@code minF + minB >= bestDist}
	 * guarantees exact shortest-path optimality.
	 * <p>
	 * Returns {@code null} only when no active landmarks cover {@code (src, tgt)} (so the caller falls back to plain
	 * bidirectional CSR Dijkstra).
	 */
	@SuppressWarnings ("unchecked")
	private IList<E> findBidirectionalAlt(final int src, final int tgt, final double[] weights, final AltLandmarks lm,
			final IType<?> edgeContentType) {
		final int k = lm.k;
		final double[] df = lm.distFrom;
		final double[] dt = lm.distTo;
		final int srcOff = src * k;
		final int tgtOff = tgt * k;

		int activeFromMask = 0;
		int activeToMask = 0;
		for (int i = 0; i < k; i++) {
			final boolean fsFin = df[srcOff + i] < Double.POSITIVE_INFINITY;
			final boolean ftFin = df[tgtOff + i] < Double.POSITIVE_INFINITY;
			// L_i reaches src but cannot reach tgt => src cannot reach tgt.
			if (fsFin && !ftFin) return GamaListFactory.create(edgeContentType);
			if (fsFin && ftFin) { activeFromMask |= 1 << i; }
			if (directed) {
				final boolean tsFin = dt[srcOff + i] < Double.POSITIVE_INFINITY;
				final boolean ttFin = dt[tgtOff + i] < Double.POSITIVE_INFINITY;
				// tgt reaches L_i but src cannot reach L_i => src cannot reach tgt.
				if (ttFin && !tsFin) return GamaListFactory.create(edgeContentType);
				if (tsFin && ttFin) { activeToMask |= 1 << i; }
			}
		}
		if (!directed) { activeToMask = activeFromMask; }
		if (activeFromMask == 0 && activeToMask == 0) return null;

		final SearchScratch sc = SCRATCH.get();
		sc.ensureCapacity(numVertices);
		final int stamp = sc.nextStamp();

		final int[] seenF = sc.seenF;
		final int[] settledF = sc.settledF;
		final double[] distF = sc.distF;
		final int[] parentVF = sc.parentVF;
		final int[] parentEF = sc.parentEF;
		final IntDoubleHeap heapF = sc.heapF;

		final int[] seenB = sc.seenB;
		final int[] settledB = sc.settledB;
		final double[] distB = sc.distB;
		final int[] parentVB = sc.parentVB;
		final int[] parentEB = sc.parentEB;
		final IntDoubleHeap heapB = sc.heapB;

		heapF.reset(stamp);
		heapB.reset(stamp);

		final double pSrc = evalPotentialF(src, k, df, dt, srcOff, tgtOff, activeFromMask, activeToMask);
		final double pTgt = evalPotentialF(tgt, k, df, dt, srcOff, tgtOff, activeFromMask, activeToMask);
		if (pSrc == Double.POSITIVE_INFINITY || pTgt == Double.POSITIVE_INFINITY)
			return GamaListFactory.create(edgeContentType);

		seenF[src] = stamp;
		distF[src] = 0.0;
		parentVF[src] = -1;
		parentEF[src] = -1;
		heapF.pushOrDecrease(src, pSrc);

		seenB[tgt] = stamp;
		distB[tgt] = 0.0;
		parentVB[tgt] = -1;
		parentEB[tgt] = -1;
		heapB.pushOrDecrease(tgt, -pTgt);

		double bestDist = Double.POSITIVE_INFINITY;
		int meeting = -1;

		while (heapF.size > 0 && heapB.size > 0) {
			final double minF = heapF.keys[0];
			final double minB = heapB.keys[0];
			if (minF + minB >= bestDist) { break; }

			if (minF <= minB) {
				final int u = heapF.popMin();
				if (settledF[u] == stamp) { continue; }
				settledF[u] = stamp;
				final double du = distF[u];
				for (int idx = outHead[u], end = outHead[u + 1]; idx < end; idx++) {
					final int v = outTarget[idx];
					final int eIdx = outEdgeIdx[idx];
					final double nd = du + weights[eIdx];
					if (seenF[v] != stamp || nd < distF[v]) {
						final double pF = evalPotentialF(v, k, df, dt, srcOff, tgtOff, activeFromMask, activeToMask);
						if (pF == Double.POSITIVE_INFINITY) { continue; }
						seenF[v] = stamp;
						distF[v] = nd;
						parentVF[v] = u;
						parentEF[v] = eIdx;
						heapF.pushOrDecrease(v, nd + pF);
						if (seenB[v] == stamp) {
							final double total = nd + distB[v];
							if (total < bestDist) {
								bestDist = total;
								meeting = v;
							}
						}
					}
				}
			} else {
				final int v = heapB.popMin();
				if (settledB[v] == stamp) { continue; }
				settledB[v] = stamp;
				final double dv = distB[v];
				for (int idx = inHead[v], end = inHead[v + 1]; idx < end; idx++) {
					final int u = inTarget[idx];
					final int eIdx = inEdgeIdx[idx];
					final double nd = dv + weights[eIdx];
					if (seenB[u] != stamp || nd < distB[u]) {
						final double pF = evalPotentialF(u, k, df, dt, srcOff, tgtOff, activeFromMask, activeToMask);
						if (pF == Double.POSITIVE_INFINITY) { continue; }
						seenB[u] = stamp;
						distB[u] = nd;
						parentVB[u] = v;
						parentEB[u] = eIdx;
						heapB.pushOrDecrease(u, nd - pF);
						if (seenF[u] == stamp) {
							final double total = distF[u] + nd;
							if (total < bestDist) {
								bestDist = total;
								meeting = u;
							}
						}
					}
				}
			}
		}

		return reconstructBidirectional(src, tgt, meeting, sc, edgeContentType);
	}

	/**
	 * Evaluates the consistent bidirectional average potential {@code pF(v) = 0.5 * ALT_SCALE * (hF(v) - hB(v))}.
	 * Returns {@link Double#POSITIVE_INFINITY} if any active landmark proves {@code v} cannot lie on a
	 * {@code src -> tgt} path (pruning dead-end sinks / unreachable sources in directed graphs).
	 */
	private double evalPotentialF(final int v, final int k, final double[] df, final double[] dt, final int srcOff,
			final int tgtOff, final int activeFromMask, final int activeToMask) {
		double hF = 0.0;
		double hB = 0.0;
		final int vOff = v * k;
		if (!directed) {
			for (int m = activeFromMask; m != 0; m &= m - 1) {
				final int i = Integer.numberOfTrailingZeros(m);
				final double dv = df[vOff + i];
				if (dv == Double.POSITIVE_INFINITY) return Double.POSITIVE_INFINITY;
				final double f = Math.abs(df[tgtOff + i] - dv);
				if (f > hF) { hF = f; }
				final double b = Math.abs(df[srcOff + i] - dv);
				if (b > hB) { hB = b; }
			}
			return 0.5 * ALT_SCALE * (hF - hB);
		}
		for (int m = activeFromMask; m != 0; m &= m - 1) {
			final int i = Integer.numberOfTrailingZeros(m);
			final double dv = df[vOff + i];
			if (dv == Double.POSITIVE_INFINITY) return Double.POSITIVE_INFINITY;
			final double f = df[tgtOff + i] - dv;
			if (f > hF) { hF = f; }
			final double b = dv - df[srcOff + i];
			if (b > hB) { hB = b; }
		}
		for (int m = activeToMask; m != 0; m &= m - 1) {
			final int i = Integer.numberOfTrailingZeros(m);
			final double dv = dt[vOff + i];
			if (dv == Double.POSITIVE_INFINITY) return Double.POSITIVE_INFINITY;
			final double f = dv - dt[tgtOff + i];
			if (f > hF) { hF = f; }
			final double b = dt[srcOff + i] - dv;
			if (b > hB) { hB = b; }
		}
		return 0.5 * ALT_SCALE * (hF - hB);
	}

	/**
	 * Evaluates the consistent forward lower bound {@code hF(v) <= dist(v -> tgt)} for unidirectional ALT.
	 * Returns {@link Double#POSITIVE_INFINITY} when an active landmark proves {@code v} cannot reach {@code tgt}.
	 */
	private double evalForwardHeuristic(final int v, final int k, final double[] df, final double[] dt,
			final int tgtOff, final int activeFromMask, final int activeToMask) {
		double hF = 0.0;
		final int vOff = v * k;
		if (!directed) {
			for (int m = activeFromMask; m != 0; m &= m - 1) {
				final int i = Integer.numberOfTrailingZeros(m);
				final double dv = df[vOff + i];
				if (dv == Double.POSITIVE_INFINITY) return Double.POSITIVE_INFINITY;
				final double f = Math.abs(df[tgtOff + i] - dv);
				if (f > hF) { hF = f; }
			}
			return ALT_SCALE * hF;
		}
		for (int m = activeFromMask; m != 0; m &= m - 1) {
			final int i = Integer.numberOfTrailingZeros(m);
			final double dv = df[vOff + i];
			if (dv == Double.POSITIVE_INFINITY) return Double.POSITIVE_INFINITY;
			final double f = df[tgtOff + i] - dv;
			if (f > hF) { hF = f; }
		}
		for (int m = activeToMask; m != 0; m &= m - 1) {
			final int i = Integer.numberOfTrailingZeros(m);
			final double dv = dt[vOff + i];
			if (dv == Double.POSITIVE_INFINITY) return Double.POSITIVE_INFINITY;
			final double f = dv - dt[tgtOff + i];
			if (f > hF) { hF = f; }
		}
		return ALT_SCALE * hF;
	}

	/** Plain bidirectional Dijkstra on flat CSR arrays (used before warmup or when no active landmarks cover OD). */
	@SuppressWarnings ("unchecked")
	private IList<E> findBidirectionalPlain(final int src, final int tgt, final double[] weights,
			final IType<?> edgeContentType) {
		final SearchScratch sc = SCRATCH.get();
		sc.ensureCapacity(numVertices);
		final int stamp = sc.nextStamp();

		final int[] seenF = sc.seenF;
		final int[] settledF = sc.settledF;
		final double[] distF = sc.distF;
		final int[] parentVF = sc.parentVF;
		final int[] parentEF = sc.parentEF;
		final IntDoubleHeap heapF = sc.heapF;

		final int[] seenB = sc.seenB;
		final int[] settledB = sc.settledB;
		final double[] distB = sc.distB;
		final int[] parentVB = sc.parentVB;
		final int[] parentEB = sc.parentEB;
		final IntDoubleHeap heapB = sc.heapB;

		heapF.reset(stamp);
		heapB.reset(stamp);

		seenF[src] = stamp;
		distF[src] = 0.0;
		parentVF[src] = -1;
		parentEF[src] = -1;
		heapF.pushOrDecrease(src, 0.0);

		seenB[tgt] = stamp;
		distB[tgt] = 0.0;
		parentVB[tgt] = -1;
		parentEB[tgt] = -1;
		heapB.pushOrDecrease(tgt, 0.0);

		double bestDist = Double.POSITIVE_INFINITY;
		int meeting = -1;

		while (heapF.size > 0 && heapB.size > 0) {
			final double minF = heapF.keys[0];
			final double minB = heapB.keys[0];
			// Standard bidirectional Dijkstra optimality stopping criterion for non-negative edge weights.
			if (minF + minB >= bestDist) { break; }

			if (minF <= minB) {
				final int u = heapF.popMin();
				if (settledF[u] == stamp) { continue; }
				settledF[u] = stamp;
				final double du = distF[u];
				for (int idx = outHead[u], end = outHead[u + 1]; idx < end; idx++) {
					final int v = outTarget[idx];
					final int eIdx = outEdgeIdx[idx];
					final double nd = du + weights[eIdx];
					if (seenF[v] != stamp || nd < distF[v]) {
						seenF[v] = stamp;
						distF[v] = nd;
						parentVF[v] = u;
						parentEF[v] = eIdx;
						heapF.pushOrDecrease(v, nd);
						if (seenB[v] == stamp) {
							final double total = nd + distB[v];
							if (total < bestDist) {
								bestDist = total;
								meeting = v;
							}
						}
					}
				}
			} else {
				final int v = heapB.popMin();
				if (settledB[v] == stamp) { continue; }
				settledB[v] = stamp;
				final double dv = distB[v];
				for (int idx = inHead[v], end = inHead[v + 1]; idx < end; idx++) {
					final int u = inTarget[idx];
					final int eIdx = inEdgeIdx[idx];
					final double nd = dv + weights[eIdx];
					if (seenB[u] != stamp || nd < distB[u]) {
						seenB[u] = stamp;
						distB[u] = nd;
						parentVB[u] = v;
						parentEB[u] = eIdx;
						heapB.pushOrDecrease(u, nd);
						if (seenF[u] == stamp) {
							final double total = distF[u] + nd;
							if (total < bestDist) {
								bestDist = total;
								meeting = u;
							}
						}
					}
				}
			}
		}

		return reconstructBidirectional(src, tgt, meeting, sc, edgeContentType);
	}

	@SuppressWarnings ("unchecked")
	private IList<E> reconstructBidirectional(final int src, final int tgt, final int meeting, final SearchScratch sc,
			final IType<?> edgeContentType) {
		if (meeting < 0) return GamaListFactory.create(edgeContentType);
		final int[] parentVF = sc.parentVF;
		final int[] parentEF = sc.parentEF;
		final int[] parentVB = sc.parentVB;
		final int[] parentEB = sc.parentEB;

		int fwdLen = 0;
		for (int cur = meeting; cur != src; cur = parentVF[cur]) {
			sc.ensurePathCapacity(fwdLen + 1);
			sc.pathBuf[fwdLen++] = parentEF[cur];
		}
		int bwdLen = 0;
		for (int cur = meeting; cur != tgt; cur = parentVB[cur]) { bwdLen++; }

		final IList<E> result = GamaListFactory.create(edgeContentType, fwdLen + bwdLen);
		for (int i = fwdLen - 1; i >= 0; i--) { result.add((E) idToEdge[sc.pathBuf[i]]); }
		for (int cur = meeting; cur != tgt; cur = parentVB[cur]) { result.add((E) idToEdge[parentEB[cur]]); }
		return result;
	}

	/**
	 * Computes an optimal shortest path via unidirectional ALT (when landmarks are active) or unidirectional Dijkstra
	 * on flat CSR arrays.
	 */
	@SuppressWarnings ("unchecked")
	IList<E> findUnidirectional(final V source, final V target, final IType<?> edgeContentType) {
		final WeightProfile profile = this.activeProfile;
		if (profile.invalidWeight) return null;
		final Integer sObj = vertexToId.get(source);
		final Integer tObj = vertexToId.get(target);
		if (sObj == null || tObj == null) return null;
		final int src = sObj;
		final int tgt = tObj;
		if (src == tgt) return GamaListFactory.create(edgeContentType);

		final double[] weights = profile.weights;
		final AltLandmarks lm = getOrComputeLandmarks(profile);

		int activeFromMask = 0;
		int activeToMask = 0;
		int k = 0;
		double[] df = null;
		double[] dt = null;
		int tgtOff = 0;
		if (lm != null && lm.k > 0) {
			k = lm.k;
			df = lm.distFrom;
			dt = lm.distTo;
			final int srcOff = src * k;
			tgtOff = tgt * k;
			for (int i = 0; i < k; i++) {
				final boolean fsFin = df[srcOff + i] < Double.POSITIVE_INFINITY;
				final boolean ftFin = df[tgtOff + i] < Double.POSITIVE_INFINITY;
				if (fsFin && !ftFin) return GamaListFactory.create(edgeContentType);
				if (fsFin && ftFin) { activeFromMask |= 1 << i; }
				if (directed) {
					final boolean tsFin = dt[srcOff + i] < Double.POSITIVE_INFINITY;
					final boolean ttFin = dt[tgtOff + i] < Double.POSITIVE_INFINITY;
					if (ttFin && !tsFin) return GamaListFactory.create(edgeContentType);
					if (tsFin && ttFin) { activeToMask |= 1 << i; }
				}
			}
			if (!directed) { activeToMask = activeFromMask; }
		}
		final boolean useAlt = activeFromMask != 0 || activeToMask != 0;

		final SearchScratch sc = SCRATCH.get();
		sc.ensureCapacity(numVertices);
		final int stamp = sc.nextStamp();

		final int[] seen = sc.seenF;
		final int[] settled = sc.settledF;
		final double[] dist = sc.distF;
		final int[] parentV = sc.parentVF;
		final int[] parentE = sc.parentEF;
		final IntDoubleHeap heap = sc.heapF;

		heap.reset(stamp);
		seen[src] = stamp;
		dist[src] = 0.0;
		parentV[src] = -1;
		parentE[src] = -1;
		final double hSrc =
				useAlt ? evalForwardHeuristic(src, k, df, dt, tgtOff, activeFromMask, activeToMask) : 0.0;
		if (hSrc == Double.POSITIVE_INFINITY) return GamaListFactory.create(edgeContentType);
		heap.pushOrDecrease(src, hSrc);

		boolean found = false;
		while (heap.size > 0) {
			final int u = heap.popMin();
			if (u == tgt) {
				found = true;
				break;
			}
			if (settled[u] == stamp) { continue; }
			settled[u] = stamp;
			final double du = dist[u];
			for (int idx = outHead[u], end = outHead[u + 1]; idx < end; idx++) {
				final int v = outTarget[idx];
				final int eIdx = outEdgeIdx[idx];
				final double nd = du + weights[eIdx];
				if (seen[v] != stamp || nd < dist[v]) {
					final double h =
							useAlt ? evalForwardHeuristic(v, k, df, dt, tgtOff, activeFromMask, activeToMask) : 0.0;
					if (h == Double.POSITIVE_INFINITY) { continue; }
					seen[v] = stamp;
					dist[v] = nd;
					parentV[v] = u;
					parentE[v] = eIdx;
					heap.pushOrDecrease(v, nd + h);
				}
			}
		}

		if (!found) return GamaListFactory.create(edgeContentType);

		int len = 0;
		for (int cur = tgt; cur != src; cur = parentV[cur]) {
			sc.ensurePathCapacity(len + 1);
			sc.pathBuf[len++] = parentE[cur];
		}
		final IList<E> result = GamaListFactory.create(edgeContentType, len);
		for (int i = len - 1; i >= 0; i--) { result.add((E) idToEdge[sc.pathBuf[i]]); }
		return result;
	}

	/**
	 * Reusable per-thread search state sized lazily to the largest queried graph.
	 */
	private static final class SearchScratch {
		int stamp = 0;
		int[] seenF = new int[0];
		int[] settledF = new int[0];
		double[] distF = new double[0];
		int[] parentVF = new int[0];
		int[] parentEF = new int[0];
		final IntDoubleHeap heapF = new IntDoubleHeap();

		int[] seenB = new int[0];
		int[] settledB = new int[0];
		double[] distB = new double[0];
		int[] parentVB = new int[0];
		int[] parentEB = new int[0];
		final IntDoubleHeap heapB = new IntDoubleHeap();

		int[] pathBuf = new int[64];

		void ensureCapacity(final int vCount) {
			if (seenF.length < vCount) {
				final int cap = Math.max(vCount, seenF.length << 1);
				seenF = new int[cap];
				settledF = new int[cap];
				distF = new double[cap];
				parentVF = new int[cap];
				parentEF = new int[cap];
				seenB = new int[cap];
				settledB = new int[cap];
				distB = new double[cap];
				parentVB = new int[cap];
				parentEB = new int[cap];
				heapF.ensureVertexCapacity(cap);
				heapB.ensureVertexCapacity(cap);
			}
		}

		void ensurePathCapacity(final int len) {
			if (pathBuf.length < len) { pathBuf = Arrays.copyOf(pathBuf, Math.max(len, pathBuf.length << 1)); }
		}

		int nextStamp() {
			if (++stamp == Integer.MAX_VALUE) {
				Arrays.fill(seenF, 0);
				Arrays.fill(settledF, 0);
				Arrays.fill(seenB, 0);
				Arrays.fill(settledB, 0);
				heapF.clearStamps();
				heapB.clearStamps();
				stamp = 1;
			}
			return stamp;
		}
	}

	/**
	 * Indexed 4-ary primitive min-heap supporting O(log_4 V) in-place decrease-key with zero object allocations.
	 */
	private static final class IntDoubleHeap {
		int size;
		int curStamp;
		int[] nodes = new int[64];
		double[] keys = new double[64];
		int[] pos = new int[0];
		int[] posStamp = new int[0];

		void ensureVertexCapacity(final int vCount) {
			if (pos.length < vCount) {
				pos = new int[vCount];
				posStamp = new int[vCount];
			}
		}

		void clearStamps() { Arrays.fill(posStamp, 0); }

		void reset(final int stamp) {
			this.size = 0;
			this.curStamp = stamp;
		}

		void pushOrDecrease(final int node, final double key) {
			if (posStamp[node] == curStamp) {
				final int p = pos[node];
				if (p >= 0) {
					keys[p] = key;
					siftUp(p);
					return;
				}
			}
			final int idx = size++;
			if (idx >= nodes.length) {
				final int next = nodes.length << 1;
				nodes = Arrays.copyOf(nodes, next);
				keys = Arrays.copyOf(keys, next);
			}
			nodes[idx] = node;
			keys[idx] = key;
			posStamp[node] = curStamp;
			pos[node] = idx;
			siftUp(idx);
		}

		int popMin() {
			final int minNode = nodes[0];
			pos[minNode] = -1;
			final int lastIdx = --size;
			if (lastIdx > 0) {
				final int lastNode = nodes[lastIdx];
				final double lastKey = keys[lastIdx];
				nodes[0] = lastNode;
				keys[0] = lastKey;
				pos[lastNode] = 0;
				siftDown(0);
			}
			return minNode;
		}

		private void siftUp(int idx) {
			final int node = nodes[idx];
			final double key = keys[idx];
			while (idx > 0) {
				final int parent = (idx - 1) >>> 2;
				final double pKey = keys[parent];
				if (key >= pKey) { break; }
				final int pNode = nodes[parent];
				nodes[idx] = pNode;
				keys[idx] = pKey;
				pos[pNode] = idx;
				idx = parent;
			}
			nodes[idx] = node;
			keys[idx] = key;
			pos[node] = idx;
		}

		private void siftDown(int idx) {
			final int node = nodes[idx];
			final double key = keys[idx];
			final int n = size;
			while (true) {
				final int first = (idx << 2) + 1;
				if (first >= n) { break; }
				final int end = Math.min(first + 4, n);
				int best = first;
				double bestKey = keys[first];
				for (int c = first + 1; c < end; c++) {
					final double ck = keys[c];
					if (ck < bestKey) {
						bestKey = ck;
						best = c;
					}
				}
				if (key <= bestKey) { break; }
				final int bNode = nodes[best];
				nodes[idx] = bNode;
				keys[idx] = bestKey;
				pos[bNode] = idx;
				idx = best;
			}
			nodes[idx] = node;
			keys[idx] = key;
			pos[node] = idx;
		}
	}
}
