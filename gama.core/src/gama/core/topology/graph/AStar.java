/*******************************************************************************************************
 *
 * AStar.java, in gama.core, is part of the source code of the GAMA modeling and simulation platform .
 *
 * (c) 2007-2024 UMI 209 UMMISCO IRD/SU & Partners (IRIT, MIAT, TLU, CTU)
 *
 * Visit https://github.com/gama-platform/gama for license information and contacts.
 *
 ********************************************************************************************************/
package gama.core.topology.graph;

import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.PriorityQueue;
import java.util.Set;

import gama.api.GAMA;
import gama.api.gaml.types.Types;
import gama.api.types.geometry.IPoint;
import gama.api.types.geometry.IShape;
import gama.api.types.graph.IGraph;
import gama.api.types.graph._Edge;
import gama.api.types.graph._Vertex;
import gama.api.types.list.GamaListFactory;
import gama.api.types.list.IList;
import gama.api.types.map.GamaMapFactory;
import gama.api.utils.collections.Collector;

/**
 * The Class AStar.
 *
 * @param <V>
 *            the value type
 * @param <E>
 *            the element type
 */
public class AStar<V, E> {

	/** The graph. */
	protected IGraph<V, E> graph;

	/** The source. */
	protected V source;

	/** The target. */
	protected V target;

	/** The open map. */
	protected Map<V, ASNode> openMap = new HashMap<>();

	/** The open priority queue ordered by rank (f = g + h). */
	protected PriorityQueue<ASNode> openQueue = new PriorityQueue<>();

	/** The closed map. */
	protected Map<V, ASNode> closedMap = new HashMap<>();

	/** The result. */
	protected List<E> result;

	/** The is spatial graph. */
	protected boolean isSpatialGraph;

	/**
	 * Instantiates a new a star.
	 */
	public AStar() {}

	/**
	 * Instantiates a new a star.
	 *
	 * @param graph
	 *            the graph
	 */
	public AStar(final IGraph<V, E> graph) {
		init(graph);
	}

	/**
	 * Instantiates a new a star.
	 *
	 * @param graph
	 *            the graph
	 * @param src
	 *            the src
	 * @param trg
	 *            the trg
	 */
	public AStar(final IGraph<V, E> graph, final V src, final V trg) {
		this(graph);
		setSource(src);
		setTarget(trg);
	}

	/**
	 * Sets the source.
	 *
	 * @param node
	 *            the new source
	 */
	public void setSource(final V node) {
		cleanAll();
		source = node;
	}

	/**
	 * Sets the target.
	 *
	 * @param node
	 *            the new target
	 */
	public void setTarget(final V node) {
		cleanAll();
		target = node;
	}

	/**
	 * Inits the.
	 *
	 * @param graph
	 *            the graph
	 */
	public void init(final IGraph<V, E> graph) {
		cleanAll();
		this.graph = graph;
		isSpatialGraph = graph instanceof GamaSpatialGraph;
	}

	/**
	 * Compute.
	 *
	 * @return the i list
	 */
	public IList<E> compute() {
		if (source != null && target != null) { aStar(source, target); }
		if (result == null || result.isEmpty()) return GamaListFactory.getEmptyList();

		return GamaListFactory.create(GAMA.getRuntimeScope(), Types.NO_TYPE, result);

	}

	/**
	 * Builds the path.
	 *
	 * @param target
	 *            the target
	 * @return the i list
	 */
	public IList<E> buildPath(final ASNode target) {
		try (final Collector.AsList<E> path = Collector.getList();

				final Collector.AsList<ASNode> thePath = Collector.getList();) {
			ASNode node = target;

			while (node != null) {
				thePath.add(node);
				node = node.parent;
			}

			final int n = thePath.size();

			if (n > 1) {
				ASNode follow = thePath.items().get(n - 2);
				path.add(follow.edge);
				for (int i = n - 3; i >= 0; i--) {
					follow = thePath.items().get(i);
					path.add(follow.edge);
				}
			}

			return path.items();
		}
	}

	/**
	 * Clean all.
	 */
	protected void cleanAll() {
		openMap.clear();
		openQueue.clear();
		closedMap.clear();

		result = null;
	}

	@SuppressWarnings ("unchecked")
	protected void aStar(final V sourceNode, final V targetNode) {
		cleanAll();
		final ASNode start = new ASNode(sourceNode, null, null, 0, heuristic(sourceNode, targetNode));
		openMap.put(sourceNode, start);
		openQueue.add(start);
		final boolean directed = graph.isDirected();

		while (!openQueue.isEmpty()) {
			final ASNode current = getNextBetterNode();
			if (current == null) { break; }
			if (current.node.equals(targetNode)) {
				assert current.edge != null;
				result = buildPath(current);
				return;
			}
			openMap.remove(current.node);
			closedMap.put(current.node, current);
			final _Vertex<V, E> node = graph.getVertex(current.node);
			if (node == null) { continue; }
			relaxEdges(current, targetNode, node.getOutEdges());
			if (!directed) { relaxEdges(current, targetNode, node.getInEdges()); }
		}
	}

	@SuppressWarnings ("unchecked")
	private void relaxEdges(final ASNode current, final V targetNode, final Set<E> edges) {
		for (final E edge : edges) {
			final _Edge<V, E> eg = graph.getEdge(edge);
			if (eg == null) { continue; }
			final V next = (V) (eg.getTarget().equals(current.node) ? eg.getSource() : eg.getTarget());
			if (closedMap.containsKey(next)) { continue; }

			final double g = current.g + eg.getWeight();
			final ASNode openNode = openMap.get(next);
			if (openNode == null || g < openNode.g) {
				final double h = openNode != null ? openNode.rank - openNode.g : heuristic(next, targetNode);
				final ASNode updated = new ASNode(next, edge, current, g, h);
				openMap.put(next, updated);
				openQueue.add(updated);
			}
		}
	}

	/**
	 * Heuristic.
	 *
	 * @param node1
	 *            the node 1
	 * @param node2
	 *            the node 2
	 * @return the double
	 */
	protected double heuristic(final Object node1, final Object node2) {
		if (isSpatialGraph) {
			final IPoint pt1 = ((IShape) node1).getLocation();
			final IPoint pt2 = ((IShape) node2).getLocation();
			return pt1.distance(pt2);

		}
		return 0;
	}

	/**
	 * Gets the next better node from the priority queue, discarding stale entries whose rank was improved.
	 *
	 * @return the next better node, or {@code null} if open set is exhausted
	 */
	protected ASNode getNextBetterNode() {
		while (!openQueue.isEmpty()) {
			final ASNode candidate = openQueue.poll();
			if (!closedMap.containsKey(candidate.node) && openMap.get(candidate.node) == candidate) return candidate;
		}
		return null;
	}

	/**
	 * The Class ASNode.
	 */
	protected class ASNode implements Comparable<ASNode> {

		/** The node. */
		public V node;

		/** The parent. */
		public ASNode parent;

		/** The edge. */
		public E edge;

		/** The g. */
		public double g;

		/** The rank. */
		public double rank;

		public ASNode(final V node, final E edge, final ASNode parent, final double g, final double h) {
			this.node = node;
			this.edge = edge;
			this.parent = parent;
			this.g = g;
			this.rank = g + h;
		}

		@Override
		public int compareTo(final ASNode other) {
			return Double.compare(this.rank, other.rank);
		}
	}
}