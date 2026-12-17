/*******************************************************************************************************
 *
 * GamaSpatialGraph.java, in gama.core, is part of the source code of the GAMA modeling and simulation platform
 * (v.2025-03).
 *
 * (c) 2007-2026 UMI 209 UMMISCO IRD/SU & Partners (IRIT, MIAT, ESPACE-DEV, CTU)
 *
 * Visit https://github.com/gama-platform/gama for license information and contacts.
 *
 ********************************************************************************************************/
package gama.core.topology.graph;

import java.util.Collection;
import java.util.HashMap;
import java.util.Map;
import java.util.Set;

import org.jgrapht.Graphs;
import org.locationtech.jts.geom.Coordinate;

import gama.api.exceptions.GamaRuntimeException;
import gama.api.gaml.types.IType;
import gama.api.gaml.types.Types;
import gama.api.kernel.agent.IAgent;
import gama.api.kernel.agent.IPopulation;
import gama.api.kernel.species.ISpecies;
import gama.api.runtime.scope.IScope;
import gama.api.types.geometry.GamaPointFactory;
import gama.api.types.geometry.GamaShapeFactory;
import gama.api.types.geometry.IPoint;
import gama.api.types.geometry.IShape;
import gama.api.types.graph.GamaPathFactory;
import gama.api.types.graph.GraphEvent;
import gama.api.types.graph.IPath;
import gama.api.types.graph.ISpatialGraph;
import gama.api.types.graph.VertexRelationship;
import gama.api.types.graph._Edge;
import gama.api.types.graph.GraphEvent.GraphEventType;
import gama.api.types.list.GamaListFactory;
import gama.api.types.list.IList;
import gama.api.types.map.GamaMapFactory;
import gama.api.types.map.IMap;
import gama.api.types.misc.IContainer;
import gama.api.types.topology.ITopology;
import gama.api.utils.StringUtils;
import gama.core.util.graph.GamaGraph;
import gama.dev.DEBUG;

/**
 * The Class GamaSpatialGraph.
 */
@SuppressWarnings ({ "unchecked", "rawtypes" })
public class GamaSpatialGraph extends GamaGraph<IShape, IShape> implements ISpatialGraph, IPopulation.Listener {

	static {
		// DEBUG.OFF();
	}

	/** The topology. */
	/*
	 * Own topology of the graph. Lazily instantiated, and invalidated at each modification of the graph.
	 */
	private ITopology topology;

	/** The tolerance. */
	private double tolerance = 0;

	/** The vertices built. */
	private final Map<Integer, IShape> verticesBuilt;

	/** Lazy location-to-vertex lookup index invalidated when {@link #vertexVersion} changes. */
	private Map<IPoint, IShape> vertexLocationIndex;

	/** The {@link #vertexVersion} at which {@link #vertexLocationIndex} was built. */
	private int vertexLocationIndexVersion = -1;

	/**
	 * Finds a vertex whose location equals {@code loc} in O(1) amortized time via a lazily built index.
	 *
	 * @param loc
	 *            the query location
	 * @return the matching vertex, or {@code null} if none matches
	 */
	public IShape findVertexAtLocation(final IPoint loc) {
		if (loc == null || vertexMap.isEmpty()) return null;
		Map<IPoint, IShape> index = vertexLocationIndex;
		if (index == null || vertexLocationIndexVersion != vertexVersion) {
			index = new HashMap<>(vertexMap.size());
			for (final IShape v : vertexMap.keySet()) {
				final IPoint vLoc = v.getLocation();
				if (vLoc != null) { index.putIfAbsent(vLoc, v); }
			}
			vertexLocationIndex = index;
			vertexLocationIndexVersion = vertexVersion;
		}
		final IShape candidate = index.get(loc);
		if (candidate != null) {
			if (!(candidate instanceof IAgent) || loc.equals(candidate.getLocation())) return candidate;
			// Agent vertex moved since indexing; fall back to linear scan
			for (final IShape v : vertexMap.keySet()) {
				if (loc.equals(v.getLocation())) return v;
			}
		}
		return null;
	}

	/**
	 * Instantiates a new gama spatial graph.
	 *
	 * @param edgesOrVertices
	 *            the edges or vertices
	 * @param byEdge
	 *            the by edge
	 * @param directed
	 *            the directed
	 * @param rel
	 *            the rel
	 * @param edgesSpecies
	 *            the edges species
	 * @param scope
	 *            the scope
	 * @param nodeType
	 *            the node type
	 * @param edgeType
	 *            the edge type
	 */
	public GamaSpatialGraph(final IContainer edgesOrVertices, final boolean byEdge, final boolean directed,
			final boolean uniqueEdge, final VertexRelationship rel, final ISpecies edgesSpecies, final IScope scope,
			final IType nodeType, final IType edgeType) {
		this(scope, nodeType, edgeType);
		init(scope, edgesOrVertices, byEdge, directed, uniqueEdge, rel, edgesSpecies);
	}

	/**
	 * Instantiates a new gama spatial graph.
	 *
	 * @param edgesOrVertices
	 *            the edges or vertices
	 * @param byEdge
	 *            the by edge
	 * @param directed
	 *            the directed
	 * @param rel
	 *            the rel
	 * @param edgesSpecies
	 *            the edges species
	 * @param scope
	 *            the scope
	 * @param nodeType
	 *            the node type
	 * @param edgeType
	 *            the edge type
	 * @param tolerance
	 *            the tolerance
	 */
	public GamaSpatialGraph(final IContainer edgesOrVertices, final boolean byEdge, final boolean directed,
			final boolean uniqueEdge, final VertexRelationship rel, final ISpecies edgesSpecies, final IScope scope,
			final IType nodeType, final IType edgeType, final Double tolerance) {
		this(scope, nodeType, edgeType);
		this.tolerance = tolerance;
		init(scope, edgesOrVertices, byEdge, directed, uniqueEdge, rel, edgesSpecies, tolerance);
	}

	/**
	 * Instantiates a new gama spatial graph.
	 *
	 * @param edges
	 *            the edges
	 * @param vertices
	 *            the vertices
	 * @param scope
	 *            the scope
	 */
	public GamaSpatialGraph(final IContainer edges, final IContainer vertices, final IScope scope) {
		this(scope, vertices.getGamlType().getContentType(), edges.getGamlType().getContentType());
		init(scope, edges, vertices);
	}

	/**
	 * Instantiates a new gama spatial graph.
	 *
	 * @param scope
	 *            the scope
	 * @param nodeType
	 *            the node type
	 * @param edgeType
	 *            the edge type
	 */
	public GamaSpatialGraph(final IScope scope, final IType nodeType, final IType edgeType) {
		super(scope, nodeType, edgeType);
		verticesBuilt = new HashMap();
	}

	@Override
	public GamaSpatialGraph copy(final IScope scope) {
		final GamaSpatialGraph g = new GamaSpatialGraph(GamaListFactory.getEmptyList(), true, directed, false,
				vertexRelation, edgeSpecies, scope, type.getKeyType(), type.getContentType());

		Graphs.addAllVertices(g, this.getVertices());
		Graphs.addAllEdges(g, this, this.edgeSet());
		for (Object obj : getVertices()) { g.setVertexWeight(obj, getWeightOf(obj)); }
		for (Object obj : getEdges()) { g.setEdgeWeight(obj, getWeightOf(obj)); }
		return g;
	}

	@Override
	public IPath pathFromEdges(final IScope scope, final IShape source, final IShape target,
			final IList<IShape> edges) {
		return GamaPathFactory.createFrom(scope, getTopology(scope), source, target, edges);
		// return new GamaPath(getTopology(), (IShape) source, (IShape) target,
		// edges);
	}

	@Override
	protected void buildByVertices(final IScope scope, final IContainer<?, IShape> list, final boolean uniqueEdge) {
		Iterable<? extends IShape> shapes = list.iterable(scope);
		for (final IShape p : shapes) { super.addVertex(p); }
		for (final IShape o1 : shapes) { // Try to create automatic edges
			if (o1.getAgent() != null) { o1.getAgent().setAttribute(scope, "attached_graph", this); }
			for (final IShape o2 : shapes) {
				if (vertexRelation.equivalent(scope, o1, o2)) { continue; }
				// See issue #2945 -- do not add an edge if it already exists
				// Reverted for the moment
				if (vertexRelation.related(scope, o1, o2) && (!uniqueEdge || !containsEdge(o2, o1))) {
					addEdge(o1, o2);
				}
			}
		}
	}

	@Override
	public _SpatialEdge getEdge(final Object e) {
		return (_SpatialEdge) edgeMap.get(e);
	}

	@Override
	public _SpatialVertex getVertex(final Object v) {
		return (_SpatialVertex) vertexMap.get(v);
	}

	@Override
	protected _SpatialEdge newEdge(final Object e, final Object v1, final Object v2) throws GamaRuntimeException {
		return new _SpatialEdge(this, e, v1, v2);
	}

	@Override
	protected _SpatialVertex newVertex(final Object v) throws GamaRuntimeException {
		return new _SpatialVertex(this, v);
	}

	@Override
	public boolean addVertex(final IShape v) {
		final boolean added = super.addVertex(v);
		if (added && vertexRelation != null) {
			for (final IShape o : vertexSet()) {
				if (!vertexRelation.equivalent(graphScope, v, o) && vertexRelation.related(graphScope, v, o)) {
					addEdge(v, o);
				}
			}
		}
		return added;
	}

	@Override
	public ITopology getTopology(final IScope scope) {
		if (topology == null) { setTopology(new GraphTopology(scope, this)); }
		return topology;
	}

	/**
	 * Sets the topology.
	 *
	 * @param topology
	 *            the new topology
	 */
	protected void setTopology(final ITopology topology) { this.topology = topology; }

	/**
	 * Refresh edges.
	 */
	private void refreshEdges() {
		final Set<? extends IShape> vSet = vertexSet();
		boolean related, already;
		DEBUG.OUT("Refreshing Edges " + edgeSpecies);
		for (final IShape s1 : vSet) {
			for (final IShape s2 : vSet) {
				if (graphScope.interrupted()) return;
				if (vertexRelation.equivalent(graphScope, s1, s2)) { continue; }
				already = this.containsEdge(s1, s2);
				if ((related = vertexRelation.related(graphScope, s1, s2)) && !already) {
					addEdge(s1, s2);
				} else if (already && !related) { removeEdge(s1, s2); }
			}
		}
	}

	@Override
	protected Object generateEdgeObject(final Object v1, final Object v2) {
		if (v1 instanceof IShape && v2 instanceof IShape)
			return GamaShapeFactory.buildLink(graphScope, (IShape) v1, (IShape) v2);
		return super.generateEdgeObject(v1, v2);
	}

	@Override
	public void notifyAgentRemoved(final IScope scope, final IPopulation pop, final IAgent agent) {
		this.removeVertex(agent);
	}

	@Override
	public void notifyAgentAdded(final IScope scope, final IPopulation pop, final IAgent agent) {
		this.addVertex(agent);
	}

	@Override
	public void notifyAgentsAdded(final IScope scope, final IPopulation pop, final Collection agents) {
		for (final Object o : agents) { addVertex((IAgent) o); }
	}

	@Override
	public void notifyAgentsRemoved(final IScope scope, final IPopulation pop, final Collection agents) {
		for (final Object o : agents) { removeVertex(o); }
	}

	@Override
	public void notifyPopulationCleared(final IScope scope, final IPopulation pop) {
		removeAllVertices(vertexSet());
	}

	/**
	 * Post refresh management action.
	 *
	 * @param scope
	 *            the scope
	 */
	public void postRefreshManagementAction(final IScope scope) {
		scope.getSimulation().postEndAction(scope1 -> {
			GamaSpatialGraph.this.refreshEdges();
			return null;
		});
	}

	@Override
	public Set<IShape> vertexSet() {
		return super.vertexSet();
	}

	/**
	 * Adds the built vertex.
	 *
	 * @param vertex
	 *            the vertex
	 */
	public void addBuiltVertex(final IShape vertex) {
		verticesBuilt.put(vertex.getLocation().hashCode(), vertex);
	}

	/**
	 * Gets the built vertex.
	 *
	 * @param vertex
	 *            the vertex
	 * @return the built vertex
	 */

	public IShape getBuiltVertex(final Coordinate vertex) {
		if (tolerance == 0) return verticesBuilt.get(vertex.hashCode());
		final IShape sh = verticesBuilt.get(vertex.hashCode());
		if (sh != null) return sh;
		for (final Object v : verticesBuilt.values()) {
			if (vertex.distance3D(((IShape) v).getLocation().toCoordinate()) <= tolerance) return (IShape) v;
		}
		return null;
	}

	/**
	 * Builds the by edge with node.
	 *
	 * @param scope
	 *            the scope
	 * @param edges
	 *            the edges
	 * @param vertices
	 *            the vertices
	 */
	protected void buildByEdgeWithNode(final IScope scope, final IContainer edges, final IContainer vertices) {

		/*
		 * Do we want to have intersections that are not connected to any road ? At least put this in the next loop to
		 * avoid duplicates
		 *
		 * for (final Object ag : vertices.iterable(scope)) { super.addVertex(ag); }
		 */

		final IMap<IPoint, IShape> nodes = GamaMapFactory.create(Types.POINT, getGamlType().getKeyType());
		for (final Object ag : vertices.iterable(scope)) {
			super.addVertex(ag);
			nodes.put(((IShape) ag).getLocation(), (IShape) ag);
		}
		for (final Object p : edges.iterable(scope)) {
			final boolean addEdge = addEdgeWithNodes(scope, (IShape) p, nodes);
			if (!addEdge) { continue; }
			getEdge(p).setWeight(((IShape) p).getPerimeter());
		}
	}

	/**
	 * Adds the edge with nodes.
	 *
	 * @param scope
	 *            the scope
	 * @param e
	 *            the e
	 * @param nodes
	 *            the nodes
	 * @return true, if successful
	 */
	public boolean addEdgeWithNodes(final IScope scope, final IShape e, final IMap<IPoint, IShape> nodes) {
		if (containsEdge(e)) return false;
		final Coordinate[] coord = e.getInnerGeometry().getCoordinates();
		final IShape ptS = GamaPointFactory.create(coord[0]);
		final IShape ptT = GamaPointFactory.create(coord[coord.length - 1]);
		final IShape v1 = nodes.get(ptS);
		if (v1 == null) return false;
		final IShape v2 = nodes.get(ptT);
		if (v2 == null) return false;

		addVertex(v1);
		addVertex(v2);
		_Edge<IShape, IShape> edge;
		try {
			edge = newEdge(e, v1, v2);
		} catch (final GamaRuntimeException e1) {
			e1.addContext("Impossible to create edge from " + StringUtils.toGaml(e, false) + " in graph " + this);
			throw e1;
		}
		edgeMap.put(e, edge);
		getPathComputer().incVersion();
		dispatchEvent(scope, new GraphEvent(scope, this, e, null, GraphEventType.EDGE_ADDED));
		return true;
	}

	/**
	 * Inits the.
	 *
	 * @param scope
	 *            the scope
	 * @param edges
	 *            the edges
	 * @param vertices
	 *            the vertices
	 */
	protected void init(final IScope scope, final IContainer edges, final IContainer vertices) {
		this.directed = true;
		vertexRelation = null;
		edgeSpecies = null;
		agentEdge = true;
		buildByEdgeWithNode(scope, edges, vertices);
	}

	/**
	 * Method getSpecies(): returns the species of the edges if any.
	 *
	 * @see gama.api.utils.interfaces.IAgentFilter#getSpecies()
	 */
	@Override
	public ISpecies getSpecies() { return getEdgeSpecies(); }

	@Override
	public IPopulation<? extends IAgent> getPopulation(final IScope scope) {
		return getScope().getSimulation().getPopulationFor(getSpecies());
	}

	/**
	 * Method getAgents()
	 *
	 * @see gama.api.utils.interfaces.IAgentFilter#getAgents()
	 */
	@Override
	public IContainer<?, ? extends IAgent> getAgents(final IScope scope) {
		return getEdges();
	}

	@Override
	public boolean hasAgentList() {
		return true;
	}

	/**
	 * Method accept()
	 *
	 * @see gama.api.utils.interfaces.IAgentFilter#accept(gama.api.runtime.scope.IScope, gama.api.types.geometry.IShape,
	 *      gama.api.types.geometry.IShape)
	 */
	@Override
	public boolean accept(final IScope scope, final IShape source, final IShape a) {
		return a.getGeometry() != source.getGeometry() && containsEdge(a);
	}

	/**
	 * Method filter()
	 *
	 * @see gama.api.utils.interfaces.IAgentFilter#filter(gama.api.runtime.scope.IScope, gama.api.types.geometry.IShape,
	 *      java.util.Collection)
	 */
	@Override
	public void filter(final IScope scope, final IShape source, final Collection<? extends IShape> results) {
		results.removeIf(each -> !edgeMap.containsKey(each));
	}

	/**
	 * Gets the tolerance.
	 *
	 * @return the tolerance
	 */
	public double getTolerance() { return tolerance; }

	/**
	 * Sets the tolerance.
	 *
	 * @param tolerance
	 *            the new tolerance
	 */
	public void setTolerance(final double tolerance) { this.tolerance = tolerance; }

}
