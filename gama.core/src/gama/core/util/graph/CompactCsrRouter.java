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

import gama.api.gaml.types.IType;
import gama.api.types.graph.IGraph;
import gama.api.types.graph._Edge;
import gama.api.types.list.GamaListFactory;
import gama.api.types.list.IList;

/**
 * Compact Compressed-Sparse-Row (CSR) shortest-path engine for {@link IGraph}, replacing JGraphT's HashMap- and
 * PairingHeap-heavy Dijkstra/BidirectionalDijkstra on non-negative weighted graphs.
 * <p>
 * Topology arrays are immutable once built and invalidated only on structural mutations; edge weights live in a
 * separate {@code volatile double[]} array refreshed in O(E) on weight-only updates without rebuilding the CSR.
 * Per-query search state uses generation-stamped primitive arrays and a 4-ary indexed primitive min-heap stored in a
 * {@link ThreadLocal}, achieving zero heap allocations during search and full thread safety across concurrent queries.
 */
final class CompactCsrRouter<V, E> {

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

	/** Snapshot of edge weights aligned with {@link #idToEdge}; replaced atomically on weight refresh. */
	private volatile double[] edgeWeights;

	/** True when any edge weight is negative or NaN, signaling callers to fall back to JGraphT semantics. */
	private volatile boolean hasInvalidWeight;

	/** Thread-local reusable search buffers so queries allocate zero scratch arrays and never contend. */
	private static final ThreadLocal<SearchScratch> SCRATCH = ThreadLocal.withInitial(SearchScratch::new);

	private CompactCsrRouter(final boolean directed, final int numVertices, final int numEdges,
			final Object[] idToEdge, final _Edge<?, ?>[] idToEdgeWrapper, final Map<V, Integer> vertexToId,
			final int[] outHead, final int[] outTarget, final int[] outEdgeIdx, final int[] inHead,
			final int[] inTarget, final int[] inEdgeIdx, final double[] edgeWeights, final boolean hasInvalidWeight) {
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
		this.edgeWeights = edgeWeights;
		this.hasInvalidWeight = hasInvalidWeight;
	}

	/**
	 * Builds a CSR snapshot from the given graph.
	 */
	@SuppressWarnings ("unchecked")
	static <V, E> CompactCsrRouter<V, E> build(final IGraph<V, E> graph) {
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
				if (w < 0.0 || Double.isNaN(w)) { invalidWeight = true; }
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
				if (w < 0.0 || Double.isNaN(w)) { invalidWeight = true; }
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

		return new CompactCsrRouter<>(directed, vCount, eCount, edges, edgeWrappers, vToId, outHead, outTarget,
				outEdgeIdx, inHead, inTarget, inEdgeIdx, weights, invalidWeight);
	}

	/**
	 * Refreshes edge weights from {@code graph} without rebuilding the CSR topology arrays. Returns {@code false} if
	 * the graph's edge count or direction changed and a full rebuild is required.
	 */
	@SuppressWarnings ("unchecked")
	boolean refreshWeights(final IGraph<V, E> graph) {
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
					if (w < 0.0 || Double.isNaN(w)) { invalid = true; }
				}
			} else {
				for (int i = 0; i < numEdges; i++) {
					final _Edge<V, E> wrapper = edgeMap.get(idToEdge[i]);
					if (wrapper == null) return false;
					final double w = wrapper.getWeight();
					nextWeights[i] = w;
					if (w < 0.0 || Double.isNaN(w)) { invalid = true; }
				}
			}
		} else {
			if (graph.edgeSet().size() != numEdges) return false;
			for (int i = 0; i < numEdges; i++) {
				final double w = graph.getEdgeWeight((E) idToEdge[i]);
				nextWeights[i] = w;
				if (w < 0.0 || Double.isNaN(w)) { invalid = true; }
			}
		}
		this.hasInvalidWeight = invalid;
		this.edgeWeights = nextWeights;
		return true;
	}

	boolean hasInvalidWeight() { return hasInvalidWeight; }

	/**
	 * Computes an optimal shortest path via bidirectional Dijkstra on flat CSR arrays.
	 * Returns {@code null} when source/target is absent from the graph or weights are invalid so callers can fall back
	 * to JGraphT's exact error/handling path.
	 */
	@SuppressWarnings ("unchecked")
	IList<E> findBidirectional(final V source, final V target, final IType<?> edgeContentType) {
		if (hasInvalidWeight) return null;
		final Integer sObj = vertexToId.get(source);
		final Integer tObj = vertexToId.get(target);
		if (sObj == null || tObj == null) return null;
		final int src = sObj;
		final int tgt = tObj;
		if (src == tgt) return GamaListFactory.create(edgeContentType);

		final double[] weights = this.edgeWeights;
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

		if (meeting < 0) return GamaListFactory.create(edgeContentType);

		// Reconstruct forward prefix (meeting -> src in reverse) into scratch buffer, then append backward suffix.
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
	 * Computes an optimal shortest path via unidirectional Dijkstra on flat CSR arrays.
	 */
	@SuppressWarnings ("unchecked")
	IList<E> findUnidirectional(final V source, final V target, final IType<?> edgeContentType) {
		if (hasInvalidWeight) return null;
		final Integer sObj = vertexToId.get(source);
		final Integer tObj = vertexToId.get(target);
		if (sObj == null || tObj == null) return null;
		final int src = sObj;
		final int tgt = tObj;
		if (src == tgt) return GamaListFactory.create(edgeContentType);

		final double[] weights = this.edgeWeights;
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
		heap.pushOrDecrease(src, 0.0);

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
					seen[v] = stamp;
					dist[v] = nd;
					parentV[v] = u;
					parentE[v] = eIdx;
					heap.pushOrDecrease(v, nd);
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
