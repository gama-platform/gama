/*******************************************************************************************************
 *
 * Graphs.java, in gama.core, is part of the source code of the GAMA modeling and simulation platform (v.2025-03).
 *
 * (c) 2007-2026 UMI 209 UMMISCO IRD/SU & Partners (IRIT, MIAT, ESPACE-DEV, CTU)
 *
 * Visit https://github.com/gama-platform/gama for license information and contacts.
 *
 ********************************************************************************************************/
package gama.gaml.operators;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.HashSet;
import java.util.Iterator;
import java.util.List;
import java.util.Map;
import java.util.Set;

import org.apache.commons.lang3.ArrayUtils;
import org.jgrapht.alg.clique.BronKerboschCliqueFinder;
import org.jgrapht.alg.clustering.GirvanNewmanClustering;
import org.jgrapht.alg.clustering.KSpanningTreeClustering;
import org.jgrapht.alg.clustering.LabelPropagationClustering;
import org.jgrapht.alg.connectivity.ConnectivityInspector;
import org.jgrapht.alg.drawing.FRLayoutAlgorithm2D;
import org.jgrapht.alg.drawing.IndexedFRLayoutAlgorithm2D;
import org.jgrapht.alg.drawing.model.Box2D;
import org.jgrapht.alg.drawing.model.LayoutModel2D;
import org.jgrapht.alg.drawing.model.MapLayoutModel2D;
import org.jgrapht.alg.drawing.model.Point2D;
import org.jgrapht.alg.flow.EdmondsKarpMFImpl;
import org.jgrapht.alg.interfaces.ClusteringAlgorithm.Clustering;
import org.jgrapht.alg.interfaces.MaximumFlowAlgorithm.MaximumFlow;
import org.jgrapht.generate.BarabasiAlbertGraphGenerator;
import org.jgrapht.generate.ComplementGraphGenerator;
import org.jgrapht.generate.GnmRandomGraphGenerator;
import org.jgrapht.generate.WattsStrogatzGraphGenerator;
import org.jgrapht.graph.AbstractBaseGraph;
import org.jgrapht.graph.DefaultEdge;
import org.jgrapht.graph.DirectedMultigraph;
import org.jgrapht.graph.Multigraph;
import org.jgrapht.util.SupplierUtil;
import org.locationtech.jts.geom.Coordinate;
import org.locationtech.jts.geom.CoordinateSequence;
import org.locationtech.jts.geom.Geometry;
import org.locationtech.jts.geom.Polygon;
import org.locationtech.jts.index.hprtree.HPRtree;

import gama.annotations.doc;
import gama.annotations.example;
import gama.annotations.no_test;
import gama.annotations.no_fuzz_test;
import gama.annotations.operator;
import gama.annotations.test;
import gama.annotations.tests;
import gama.annotations.usage;
import gama.annotations.constants.IKeyword;
import gama.annotations.support.IConcept;
import gama.annotations.support.IOperatorCategory;
import gama.annotations.support.ITypeProvider;
import gama.api.exceptions.GamaRuntimeException;
import gama.api.gaml.types.Cast;
import gama.api.gaml.types.IType;
import gama.api.gaml.types.Types;
import gama.api.kernel.agent.IAgent;
import gama.api.kernel.species.ISpecies;
import gama.api.kernel.topology.IGrid;
import gama.api.runtime.scope.IScope;
import gama.api.types.geometry.GamaPointFactory;
import gama.api.types.geometry.IPoint;
import gama.api.types.geometry.IShape;
import gama.api.types.graph.EdgeToAdd;
import gama.api.types.graph.GamaGraphFactory;
import gama.api.types.graph.GamaPathFactory;
import gama.api.types.graph.GraphObjectToAdd;
import gama.api.types.graph.IGraph;
import gama.api.types.graph.IPath;
import gama.api.types.graph.IPathComputer;
import gama.api.types.graph.ISpatialGraph;
import gama.api.types.graph.NodeToAdd;
import gama.api.types.graph.VertexRelationship;
import gama.api.types.list.GamaListFactory;
import gama.api.types.list.IList;
import gama.api.types.map.GamaMapFactory;
import gama.api.types.map.IMap;
import gama.api.types.matrix.IMatrix;
import gama.api.types.misc.IContainer;
import gama.api.types.pair.IPair;
import gama.api.types.topology.GamaTopologyFactory;
import gama.api.utils.collections.Collector;
import gama.api.utils.collections.ICollector;
import gama.api.utils.geometry.GeometryUtils;
import gama.api.utils.geometry.IEnvelope;
import gama.core.topology.graph.GamaSpatialGraph;
import gama.core.util.graph.EdgesToAdd;
import gama.core.util.graph.GamaGraph;
import gama.core.util.graph.GraphAlgorithmsHandmade;
import gama.core.util.graph.GraphFromAgentContainerSynchronizer;
import gama.core.util.graph.LayoutCircle;
import gama.core.util.graph.LayoutForceDirected;
import gama.core.util.graph.LayoutGrid;
import gama.core.util.graph.NodesToAdd;
import gama.gaml.operators.spatial.SpatialProperties;
import gama.gaml.operators.spatial.SpatialPunctal;
import gama.gaml.operators.spatial.SpatialRelations;
import gama.gaml.operators.spatial.SpatialTransformations;
import one.util.streamex.StreamEx;

/**
 * Provides all graph operators for the GAML language in the GAMA modeling and simulation platform.
 *
 * <p>
 * This class is the primary container for graph-related operators, organized into the following functional families:
 * </p>
 *
 * <ul>
 * <li><strong>Construction:</strong> {@code as_edge_graph}, {@code as_distance_graph}, {@code as_intersection_graph},
 * {@code directed}, {@code undirected}, {@code generate_barabasi_albert}, {@code generate_watts_strogatz},
 * {@code generate_random_graph}, {@code generate_complete_graph}, {@code spatial_graph},
 * {@code grid_cells_to_graph}</li>
 * <li><strong>Topology (layout):</strong> {@code layout_circle}, {@code layout_grid}, {@code layout_force},
 * {@code layout_force_FR}, {@code layout_force_FR_indexed} (require a rendering context &mdash; marked
 * {@code @no_test})</li>
 * <li><strong>Structure queries:</strong> {@code contains_vertex}, {@code contains_edge},
 * {@code connected_components_of}, {@code main_connected_component}, {@code successors_of}, {@code predecessors_of},
 * {@code neighbors_of}, {@code in_degree_of}, {@code out_degree_of}, {@code degree_of}, {@code in_edges_of},
 * {@code out_edges_of}, {@code edge_between}</li>
 * <li><strong>Edge/weight queries:</strong> {@code weight_of}, {@code source_of}, {@code target_of}, {@code edge},
 * {@code node}, {@code edge_betweenness}</li>
 * <li><strong>Pathfinding:</strong> {@code path_between}, {@code paths_between}, {@code max_flow_between},
 * {@code all_pairs_shortest_path}, {@code load_shortest_paths}, {@code use_cache}, {@code as_path}</li>
 * <li><strong>Graph metrics:</strong> {@code betweenness_centrality}, {@code alpha_index}, {@code beta_index},
 * {@code gamma_index}, {@code connectivity_index}, {@code nb_cycles}, {@code strahler}</li>
 * <li><strong>Clustering:</strong> {@code girvan_newman_clustering}, {@code k_spanning_tree_clustering},
 * {@code label_propagation_clustering}, {@code maximal_cliques_of}, {@code biggest_cliques_of}</li>
 * <li><strong>Maximum flow:</strong> {@code max_flow_between}</li>
 * <li><strong>Modification:</strong> {@code add_node}, {@code remove_node_from}, {@code add_edge}, {@code rewire_n},
 * {@code with_weights}, {@code with_shortest_path_algorithm}, {@code with_k_shortest_path_algorithm}</li>
 * </ul>
 *
 * <p>
 * <strong>Important behavioural notes:</strong>
 * </p>
 * <ul>
 * <li>The directed/undirected distinction affects successor/predecessor vs. neighbor queries: on an undirected graph
 * {@code successors_of} and {@code predecessors_of} are both equivalent to {@code neighbors_of}.</li>
 * <li>Path operators ({@code path_between}, {@code paths_between}, etc.) return {@code nil} when no path exists between
 * two nodes in a disconnected graph or when either node is not in the graph.</li>
 * <li>Layout operators ({@code layout_circle}, {@code layout_grid}, {@code layout_force}, {@code layout_force_FR},
 * {@code layout_force_FR_indexed}) modify vertex locations and require a spatial/rendering context — they are therefore
 * marked {@code @no_test}.</li>
 * </ul>
 *
 * <p>
 * <strong>Typical usage in GAML:</strong>
 * </p>
 *
 * <pre>{@code
 * // Build a graph from a map of point pairs
 * graph<geometry,geometry> my_graph <- as_edge_graph([{0,0}::{10,0}, {10,0}::{10,10}]);
 *
 * // Query degree of a vertex
 * int d <- my_graph in_degree_of {10,0};
 *
 * // Find shortest path
 * path p <- path_between(my_graph, {0,0}, {10,10});
 *
 * // Compute betweenness centrality
 * map<geometry,int> bc <- betweenness_centrality(my_graph);
 * }</pre>
 *
 * @author Alexis Drogoul (drogoul@ird.fr) — Modified 13 avr. 2011
 * @see gama.api.types.graph.IGraph
 * @see gama.core.util.graph.GamaGraph
 */
@SuppressWarnings ({ "unchecked", "rawtypes" })
public class Graphs {

	private static void requireGraph(final IScope scope, final IGraph graph) {
		if (graph == null) throw GamaRuntimeException.error("The graph is nil", scope);
	}

	private static void validateEndpoints(final IScope scope, final IGraph graph, final Object source,
			final Object target) {
		requireGraph(scope, graph);
		if (graph instanceof GamaSpatialGraph && (!(source instanceof IShape) || !(target instanceof IShape)))
			throw GamaRuntimeException.error("Spatial graph endpoints must be geometries or agents", scope);
	}

	private static void requireShapes(final IScope scope, final IContainer container, final String role) {
		if (container == null)
			throw GamaRuntimeException.error("The " + role + " container must not be nil", scope);
		for (final Object value : container.iterable(scope)) {
			if (!(value instanceof IShape))
				throw GamaRuntimeException.error("The " + role + " container must contain geometries or agents", scope);
		}
	}

	/**
	 * The Class IntersectionRelation.
	 */
	private static class IntersectionRelation implements VertexRelationship<IShape> {

		/** The tolerance. */
		double tolerance;

		/**
		 * Instantiates a new intersection relation.
		 *
		 * @param t
		 *            the t
		 */
		IntersectionRelation(final double t) {
			tolerance = t;
		}

		/**
		 * Related.
		 *
		 * @param scope
		 *            the scope
		 * @param p1
		 *            the p 1
		 * @param p2
		 *            the p 2
		 * @return true, if successful
		 */
		@Override
		public boolean related(final IScope scope, final IShape p1, final IShape p2) {
			if (p1 == null || p2 == null || p1.getGeometry() == null || p2.getGeometry() == null) return false;
			return SpatialProperties.intersects(SpatialTransformations.enlarged_by(scope, p1.getGeometry(), tolerance),
					SpatialTransformations.enlarged_by(scope, p2.getGeometry(), tolerance));
		}

		/**
		 * Equivalent.
		 *
		 * @param scope
		 *            the scope
		 * @param p1
		 *            the p 1
		 * @param p2
		 *            the p 2
		 * @return true, if successful
		 */
		@Override
		public boolean equivalent(final IScope scope, final IShape p1, final IShape p2) {
			if (p1 == null) return p2 == null;
			if (p2 == null || p1.getGeometry() == null) return false;
			return p2.getGeometry() != null && p1.getGeometry().equals(p2.getGeometry());
		}
	}

	/**
	 * The Class GridNeighborsRelation.
	 */
	private static class GridNeighborsRelation implements VertexRelationship<IShape> {

		/**
		 * Instantiates a new grid neighbors relation.
		 */
		GridNeighborsRelation() {}

		/**
		 * Related.
		 *
		 * @param scope
		 *            the scope
		 * @param p1
		 *            the p 1
		 * @param p2
		 *            the p 2
		 * @return true, if successful
		 */
		@Override
		public boolean related(final IScope scope, final IShape p1, final IShape p2) {
			if (!(p1 instanceof IAgent ag)) return false;
			IContainer<?, IShape> places = ag.getPopulation().getTopology().getPlaces();
			if (!(places instanceof IGrid g)) return false;
			return g.getNeighborhood().getNeighborsIn(scope, ag.getIndex(), 1).contains(p2);
		}

		/**
		 * Equivalent.
		 *
		 * @param scope
		 *            the scope
		 * @param p1
		 *            the p 1
		 * @param p2
		 *            the p 2
		 * @return true, if successful
		 */
		@Override
		public boolean equivalent(final IScope scope, final IShape p1, final IShape p2) {
			return p1 == p2;
		}
	}

	/**
	 * The Class IntersectionRelationLineTriangle.
	 */
	private static class IntersectionRelationLineTriangle implements VertexRelationship<IShape> {

		/** The optimized for triangulation. */
		final boolean optimizedForTriangulation;

		/**
		 * Instantiates a new intersection relation line triangle.
		 *
		 * @param optimizedForTriangulation
		 *            the optimized for triangulation
		 */
		IntersectionRelationLineTriangle(final boolean optimizedForTriangulation) {
			this.optimizedForTriangulation = optimizedForTriangulation;
		}

		/**
		 * Related.
		 *
		 * @param scope
		 *            the scope
		 * @param p1
		 *            the p 1
		 * @param p2
		 *            the p 2
		 * @return true, if successful
		 */
		@Override
		public boolean related(final IScope scope, final IShape p1, final IShape p2) {
			if (optimizedForTriangulation) {
				final Geometry g1 = p1.getInnerGeometry();
				final Geometry g2 = p2.getInnerGeometry();
				if (g1 instanceof Polygon poly1 && g2 instanceof Polygon poly2) {
					return trianglesShareEdge(poly1.getExteriorRing().getCoordinateSequence(),
							poly2.getExteriorRing().getCoordinateSequence());
				}
				int nb = 0;
				final Coordinate[] coord1 = g1.getCoordinates();
				final Coordinate[] coord2 = g2.getCoordinates();

				for (int i = 0; i < 3; i++) { if (ArrayUtils.contains(coord2, coord1[i])) { nb++; } }

				return nb == 2;
			}
			ICollector<IPoint> cp = Collector.getSet();
			final IPoint[] lp1 = GeometryUtils.getPointsOf(p1);
			for (final IPoint pt : GeometryUtils.getPointsOf(p2)) {
				if (ArrayUtils.contains(lp1, pt)) { cp.add(pt); }
			}

			return cp.size() == 2;
		}

		/**
		 * Equivalent.
		 *
		 * @param scope
		 *            the scope
		 * @param p1
		 *            the p 1
		 * @param p2
		 *            the p 2
		 * @return true, if successful
		 */
		@Override
		public boolean equivalent(final IScope scope, final IShape p1, final IShape p2) {
			if (optimizedForTriangulation) return p1 == p2;
			return p1 == null ? p2 == null : p1.getGeometry().equals(p2.getGeometry());
		}

	}

	/**
	 * The Class DistanceRelation.
	 */
	private static class DistanceRelation implements VertexRelationship<IShape> {

		/** The distance. */
		double distance;

		/**
		 * Instantiates a new distance relation.
		 *
		 * @param d
		 *            the d
		 */
		DistanceRelation(final double d) {
			distance = d;
		}

		/**
		 * @throws GamaRuntimeException
		 */
		@Override
		public boolean related(final IScope scope, final IShape g1, final IShape g2) {
			if (g1 == null || g2 == null) return false;
			return SpatialRelations.distance_to(scope, g1.getGeometry(), g2.getGeometry()) <= distance;
		}

		/**
		 * @throws GamaRuntimeException
		 */
		@Override
		public boolean equivalent(final IScope scope, final IShape p1, final IShape p2) {
			if (p1 == null) return p2 == null;
			return p1 == p2 || p1.getGeometry().equals(p2.getGeometry());
		}

	}

	/**
	 * Gets the agent from geom.
	 *
	 * @param path
	 *            the path
	 * @param geom
	 *            the geom
	 * @return the agent from geom
	 */
	@operator (
			value = "agent_from_geometry",
			type = IType.AGENT,
			category = { IOperatorCategory.GRAPH, IOperatorCategory.PATH },
			concept = { IConcept.GRAPH, IConcept.GEOMETRY })
	@doc (
			value = "returns the agent corresponding to given geometry (right-hand operand) in the given path (left-hand operand).",
			usages = @usage ("if the left-hand operand is nil, returns nil"),
			examples = { @example (
					value = "geometry line <- one_of(path_followed.segments);",
					isExecutable = false),
					@example (
							value = "road ag <- road(path_followed agent_from_geometry line);",
							isExecutable = false) },
			see = "path")
	@no_test
	public static IAgent getAgentFromGeom(final IPath path, final IShape geom) {
		if (path == null) return null;
		return (IAgent) path.getRealObject(geom);
	}

	/*
	 * TO DO : CHECK THE VALIDITY OF THESE OPERATORS FOR ALL VARIABLES OF PATH
	 *
	 * @operator(value = "vertices") public static IList nodesOfPath(final GamaPath path) { if ( path == null ) { return
	 * new IList(); } return path.getVertexList(); }
	 *
	 * @operator(value = "edges") public static IList edgesOfPath(final GamaPath path) { if ( path == null ) { return
	 * new IList(); } return path.getEdgeList(); }
	 */

	/**
	 * Contains vertex.
	 *
	 * @param scope
	 *            the scope
	 * @param graph
	 *            the graph
	 * @param vertex
	 *            the vertex
	 * @return the boolean
	 */
	@operator (
			value = "contains_vertex",
			type = IType.BOOL,
			category = { IOperatorCategory.GRAPH },
			concept = { IConcept.GRAPH, IConcept.NODE })
	@doc (
			value = "returns true if the graph(left-hand operand) contains the given vertex (righ-hand operand), false otherwise",
			usages = @usage ("if the left-hand operand is nil, returns false"),
			examples = { @example ("graph graphFromMap<-  as_edge_graph([{1,5}::{12,45},{12,45}::{34,56}]);"),
					@example (
							value = "graphFromMap contains_vertex {1,5}",
							equals = "true") },
			see = { "contains_edge" })
	public static Boolean containsVertex(final IScope scope, final IGraph graph, final Object vertex) {
		if (graph == null)
			throw GamaRuntimeException.error("In the contains_vertex operator, the graph should not be null!", scope);
		if (vertex instanceof NodeToAdd) return graph.containsVertex(((NodeToAdd) vertex).object());
		return graph.containsVertex(vertex);
	}

	/**
	 * Contains edge.
	 *
	 * @param scope
	 *            the scope
	 * @param graph
	 *            the graph
	 * @param edge
	 *            the edge
	 * @return the boolean
	 */
	@operator (
			value = "contains_edge",
			type = IType.BOOL,
			category = { IOperatorCategory.GRAPH },
			concept = { IConcept.GRAPH, IConcept.EDGE })
	@doc (
			value = "returns true if the graph(left-hand operand) contains the given edge (righ-hand operand), false otherwise",
			masterDoc = true,
			usages = @usage ("if the left-hand operand is nil, returns false"),
			examples = { @example ("graph graphFromMap <-  as_edge_graph([{1,5}::{12,45},{12,45}::{34,56}]);"),
					@example (
							value = "graphFromMap contains_edge link({1,5},{12,45})",
							equals = "true") },
			see = { "contains_vertex" })
	public static Boolean containsEdge(final IScope scope, final IGraph graph, final Object edge) {
		if (graph == null) throw GamaRuntimeException.error("graph is nil", scope);
		if (edge instanceof EdgeToAdd edge2) {
			if (edge2.object != null) return graph.containsEdge(edge2.object);
			if (edge2.source != null && edge2.target != null) return graph.containsEdge(edge2.source, edge2.target);

		}
		return graph.containsEdge(edge);
	}

	/**
	 * Contains edge.
	 *
	 * @param scope
	 *            the scope
	 * @param graph
	 *            the graph
	 * @param edge
	 *            the edge
	 * @return the boolean
	 */
	@operator (
			value = "contains_edge",
			type = IType.BOOL,
			category = { IOperatorCategory.GRAPH },
			concept = {})
	@doc (
			value = "returns true if the graph(left-hand operand) contains the given edge (righ-hand operand), false otherwise",
			usages = @usage (
					value = "if the right-hand operand is a pair, returns true if it exists an edge between the two elements of the pair in the graph",
					examples = { @example (
							value = "graphEpidemio contains_edge (node(0)::node(3))",
							equals = "true",
							isExecutable = false) }))
	@test ("graph<geometry, geometry> g <- directed(as_edge_graph([edge({10,5}, {20,3}), edge({10,5}, {30,30}),edge({30,30}, {80,35}),edge({80,35}, {40,60}),edge({80,35}, {10,5})]));\r\n"
			+ "(g contains_edge ({10,5}::{20,3})) = true")
	public static Boolean containsEdge(final IScope scope, final IGraph graph, final IPair edge) {
		if (graph == null) throw GamaRuntimeException.error("The graph is nil", scope);
		return graph.containsEdge(edge.key(), edge.value());
	}

	/**
	 * Source of.
	 *
	 * @param scope
	 *            the scope
	 * @param graph
	 *            the graph
	 * @param edge
	 *            the edge
	 * @return the object
	 */
	@operator (
			value = "source_of",
			type = ITypeProvider.KEY_TYPE_AT_INDEX + 1,
			category = { IOperatorCategory.GRAPH },
			concept = { IConcept.GRAPH, IConcept.EDGE, IConcept.NODE })
	@doc (
			value = "returns the source of the edge (right-hand operand) contained in the graph given in left-hand operand.",
			usages = @usage ("if the lef-hand operand (the graph) is nil, throws an Exception"),
			examples = { @example (
					value = "graph graphEpidemio <- generate_barabasi_albert( [\"edges_species\"::edge,\"vertices_specy\"::node,\"size\"::3,\"m\"::5] );",
					isExecutable = false),
					@example (
							value = "graphEpidemio source_of(edge(3))",
							equals = "node1",
							isExecutable = false),
					@example (
							value = "graph graphFromMap <-  as_edge_graph([{1,5}::{12,45},{12,45}::{34,56}]);"),
					@example (
							value = "graphFromMap source_of(link({1,5},{12,45}))",
							returnType = IKeyword.POINT,
							equals = "{1,5}") },
			see = { "target_of" })
	public static Object sourceOf(final IScope scope, final IGraph graph, final Object edge) {
		if (graph == null) throw GamaRuntimeException.error("The graph is nil", scope);
		if (graph.containsEdge(edge)) return graph.getEdgeSource(edge);
		return null;
	}

	/**
	 * Target of.
	 *
	 * @param scope
	 *            the scope
	 * @param graph
	 *            the graph
	 * @param edge
	 *            the edge
	 * @return the object
	 */
	@operator (
			value = "target_of",
			type = ITypeProvider.KEY_TYPE_AT_INDEX + 1,
			category = { IOperatorCategory.GRAPH },
			concept = { IConcept.GRAPH, IConcept.EDGE, IConcept.NODE })
	@doc (
			value = "returns the target of the edge (right-hand operand) contained in the graph given in left-hand operand.",
			usages = @usage ("if the lef-hand operand (the graph) is nil, returns nil"),
			examples = { @example (
					value = "graph graphEpidemio <- generate_barabasi_albert( [\"edges_species\"::edge,\"vertices_specy\"::node,\"size\"::3,\"m\"::5] );",
					isExecutable = false),
					@example (
							value = "graphEpidemio source_of(edge(3))",
							equals = "node1",
							isExecutable = false),
					@example ("graph graphFromMap <-  as_edge_graph([{1,5}::{12,45},{12,45}::{34,56}]);"), @example (
							value = "graphFromMap target_of(link({1,5},{12,45}))",
							equals = "{12,45}") },
			see = "source_of")
	public static Object targetOf(final IScope scope, final IGraph graph, final Object edge) {
		if (graph == null) throw GamaRuntimeException.error("The graph is nil", scope);
		if (graph.containsEdge(edge)) return graph.getEdgeTarget(edge);
		return null;
	}

	/**
	 * Weight of.
	 *
	 * @param scope
	 *            the scope
	 * @param graph
	 *            the graph
	 * @param edge
	 *            the edge
	 * @return the double
	 */
	@operator (
			value = "weight_of",
			category = { IOperatorCategory.GRAPH },
			concept = { IConcept.GRAPH, IConcept.GRAPH_WEIGHT })
	@doc (
			value = "returns the weight of the given edge (right-hand operand) contained in the graph given in right-hand operand.",
			comment = "In a localized graph, an edge has a weight by default (the distance between both vertices).",
			usages = { @usage ("if the left-operand (the graph) is nil, returns nil"),
					@usage ("if the right-hand operand is not an edge of the given graph, weight_of checks whether it is a node of the graph and tries to return its weight"),
					@usage ("if the right-hand operand is neither a node, nor an edge, returns 1.") },
			examples = { @example ("graph graphFromMap <-  as_edge_graph([{1,5}::{12,45},{12,45}::{34,56}]);"),
					@example (
							value = "graphFromMap weight_of(link({1,5},{12,45}))",
							equals = "1.0") },
			special_cases = {
					"Returns 1.0 if the element is neither an edge nor a vertex of the graph (fall-through default).",
					"In an unweighted graph, all edge and vertex weights default to 1.0 (the fixed internal default value).",
					"If the graph is a localized (spatial) graph, the default edge weight is the geometric distance between the two endpoint vertices." })
	@tests ({
			@test ("point p1 <- {0, 0}; point p2 <- {10, 10}; graph near <- as_intersection_graph([p1, p2], 20.0); float edge_weight <- weight_of(near, near.edges[0]); edge_weight > 0.0")
	})
	public static Double weightOf(final IScope scope, final IGraph graph, final Object edge) {
		if (graph == null) throw GamaRuntimeException.error("The graph is nil", scope);
		if (edge instanceof GraphObjectToAdd) {
			if (edge instanceof EdgeToAdd edge2) {
				if (edge2.object != null) return graph.getEdgeWeight(edge2.object);
				if (edge2.source != null && edge2.target != null) {
					final Object edge3 = graph.getEdge(edge2.source, edge2.target);
					return graph.getEdgeWeight(edge3);
				}
			} else if (edge instanceof NodeToAdd) return graph.getVertexWeight(((NodeToAdd) edge).object());
		}
		if (graph.containsEdge(edge)) return graph.getEdgeWeight(edge);
		if (graph.containsVertex(edge)) return graph.getVertexWeight(edge);
		return 1d;
	}

	/**
	 * In edges of.
	 *
	 * @param scope
	 *            the scope
	 * @param graph
	 *            the graph
	 * @param vertex
	 *            the vertex
	 * @return the i list
	 */
	@operator (
			value = "in_edges_of",
			type = IType.LIST,
			content_type = ITypeProvider.CONTENT_TYPE_AT_INDEX + 1,
			category = { IOperatorCategory.GRAPH },
			concept = { IConcept.GRAPH, IConcept.EDGE })
	@doc (
			value = "returns the list of the in-edges of a vertex (right-hand operand) in the graph given as left-hand operand.",
			examples = { @example (
					value = "graph graphFromMap <- graph([]);",
					isTestOnly = true),
					@example (
							value = "graphFromMap in_edges_of node({12,45})",
							equals = "[LineString]",
							test = false) },
			see = "out_edges_of")
	@test ("graph<geometry, geometry> g2 <- directed(as_edge_graph([ edge({10,5}, {30,30}), edge({30,30}, {80,35}), node ({30,30})]));\r\n"
			+ "first(link({10,5},{30,30})) = first(g2 in_edges_of {30,30})")
	public static IList inEdgesOf(final IScope scope, final IGraph graph, final Object vertex) {
		if (graph == null) throw GamaRuntimeException.error("The graph is nil", scope);
		if (graph.containsVertex(vertex))
			return GamaListFactory.create(scope, graph.getGamlType().getKeyType(), graph.incomingEdgesOf(vertex));
		return GamaListFactory.create(graph.getGamlType().getKeyType());
	}

	/**
	 * Edge between.
	 *
	 * @param scope
	 *            the scope
	 * @param graph
	 *            the graph
	 * @param verticePair
	 *            the vertice pair
	 * @return the object
	 */
	@operator (
			value = "edge_between",
			type = ITypeProvider.CONTENT_TYPE_AT_INDEX + 1,
			category = { IOperatorCategory.GRAPH, IConcept.EDGE })
	@doc (
			value = "returns the edge linking two nodes",
			examples = { @example (
					value = "graphFromMap edge_between node1::node2",
					equals = "edge1",
					isExecutable = false) },
			see = { "out_edges_of", "in_edges_of" })
	@test ("""
			graph<geometry, geometry> g <- directed(as_edge_graph([edge({10,5}, {20,3}), edge({10,5}, {30,30}),edge({30,30}, {80,35}),\
			edge({80,35}, {40,60}),edge({80,35}, {10,5}), node ({50,50})]));\r
			(g edge_between ({10,5}::{20,3})) = g.edges[0]""")
	public static Object edgeBetween(final IScope scope, final IGraph graph, final IPair verticePair) {
		if (graph == null) throw GamaRuntimeException.error("The graph is nil", scope);
		if (graph.containsVertex(verticePair.key()) && graph.containsVertex(verticePair.value()))
			return graph.getEdge(verticePair.key(), verticePair.value());
		return null;
	}

	/**
	 * Edge between.
	 *
	 * @param scope
	 *            the scope
	 * @param graph
	 *            the graph
	 * @param verticePair
	 *            the vertice pair
	 * @return the object
	 */
	@operator (
			value = "edge_between",
			type = ITypeProvider.CONTENT_TYPE_AT_INDEX + 1,
			category = { IOperatorCategory.GRAPH, IConcept.EDGE })
	@doc (
			value = "returns the edge linking two nodes",
			examples = { @example (
					value = "graphFromMap edge_between (node1,node2)",
					equals = "edge1",
					isExecutable = false) },
			see = { "out_edges_of", "in_edges_of" })
	@test ("""
			graph<geometry, geometry> g <- directed(as_edge_graph([edge({10,5}, {20,3}), edge({10,5}, {30,30}),edge({30,30}, {80,35}),\
			edge({80,35}, {40,60}),edge({80,35}, {10,5}), node ({50,50})]));\r
			(g edge_between ({10,5},{20,3})) = g.edges[0]""")
	public static Object edgeBetween(final IScope scope, final IGraph graph, final Object vertex1,
			final Object vertex2) {
		if (graph == null) throw GamaRuntimeException.error("The graph is nil", scope);
		if (graph.containsVertex(vertex1) && graph.containsVertex(vertex2)) return graph.getEdge(vertex1, vertex2);
		return null;
	}

	/**
	 * In dregree of.
	 *
	 * @param scope
	 *            the scope
	 * @param graph
	 *            the graph
	 * @param vertex
	 *            the vertex
	 * @return the int
	 */
	@operator (
			value = "in_degree_of",
			type = IType.INT,
			category = { IOperatorCategory.GRAPH },
			concept = { IConcept.GRAPH, IConcept.NODE })
	@doc (
			value = "returns the in degree of a vertex (right-hand operand) in the graph given as left-hand operand.",
			examples = { @example (
					value = "graph graphFromMap <- graph([]);",
					isTestOnly = true),
					@example (
							value = "graphFromMap in_degree_of (node(3))",
							equals = "2",
							test = false) },
			special_cases = { "Returns 0 for an isolated vertex (a vertex with no incoming edges).",
					"On an undirected graph, both in_degree_of and out_degree_of return the total degree of the vertex (number of incident edges).",
					"Returns 0 if the vertex is not present in the graph." },
			see = { "out_degree_of", "degree_of" })
	@test ("graph<geometry, geometry> g <- directed(as_edge_graph([edge({10,5}, {20,3}), edge({10,5}, {30,30}),edge({30,30}, {80,35}),edge({80,35}, {40,60}),edge({80,35}, {10,5})]));\r\n"
			+ "(g in_degree_of ({20,3})) = 1")
	public static int inDregreeOf(final IScope scope, final IGraph graph, final Object vertex) {
		if (graph == null) throw GamaRuntimeException.error("The graph is nil", scope);
		if (graph.containsVertex(vertex)) return graph.inDegreeOf(vertex);
		return 0;
	}

	/**
	 * Out edges of.
	 *
	 * @param scope
	 *            the scope
	 * @param graph
	 *            the graph
	 * @param vertex
	 *            the vertex
	 * @return the i list
	 */
	@operator (
			value = "out_edges_of",
			type = IType.LIST,
			content_type = ITypeProvider.CONTENT_TYPE_AT_INDEX + 1,
			category = { IOperatorCategory.GRAPH },
			concept = { IConcept.GRAPH, IConcept.NODE, IConcept.EDGE })
	@doc (
			value = "returns the list of the out-edges of a vertex (right-hand operand) in the graph given as left-hand operand.",
			masterDoc = true,
			examples = { @example (
					value = "graph graphFromMap <- graph([]);",
					isTestOnly = true),
					@example (
							value = "graphFromMap out_edges_of (node(3))",
							equals = "3",
							test = false) },
			see = "in_edges_of")
	@test ("graph<geometry, geometry> g <- directed(as_edge_graph([edge({10,5}, {20,3}), edge({10,5}, {30,30}),edge({30,30}, {80,35}),edge({80,35}, {40,60}),edge({80,35}, {10,5})]));\r\n"
			+ " list li <- g out_edges_of {10,5};  length(li) = 2")
	public static IList outEdgesOf(final IScope scope, final IGraph graph, final Object vertex) {
		if (graph == null) throw GamaRuntimeException.error("The graph is nil", scope);
		if (graph.containsVertex(vertex))
			return GamaListFactory.create(scope, graph.getGamlType().getContentType(), graph.outgoingEdgesOf(vertex));
		return GamaListFactory.create(graph.getGamlType().getContentType());
	}

	/**
	 * Out dregree of.
	 *
	 * @param scope
	 *            the scope
	 * @param graph
	 *            the graph
	 * @param vertex
	 *            the vertex
	 * @return the int
	 */
	@operator (
			value = "out_degree_of",
			type = IType.INT,
			category = { IOperatorCategory.GRAPH },
			concept = { IConcept.GRAPH, IConcept.NODE, IConcept.EDGE })
	@doc (
			value = "returns the out degree of a vertex (right-hand operand) in the graph given as left-hand operand.",
			examples = { @example (
					value = "graph graphFromMap <- graph([]);",
					isTestOnly = true),
					@example (
							value = "graphFromMap out_degree_of (node(3))",
							equals = "4",
							test = false) },
			special_cases = { "Returns 0 for an isolated vertex (a vertex with no outgoing edges).",
					"On an undirected graph, both out_degree_of and in_degree_of return the total degree of the vertex (number of incident edges).",
					"Returns 0 if the vertex is not present in the graph." },
			see = { "in_degree_of", "degree_of" })
	@test ("graph<geometry, geometry> g1 <- directed(as_edge_graph([ edge({10,5}, {30,30}), edge({30,30}, {80,35}), node ({30,30})]));\r\n"
			+ "g1 out_degree_of {30,30} = 1")
	@test ("graph<geometry, geometry> g2 <- directed(as_edge_graph([ edge({30,30}, {10,5}), edge({30,30}, {80,35}), node ({30,30})]));\r\n"
			+ "g2 out_degree_of {30,30} = 2")
	public static int outDregreeOf(final IScope scope, final IGraph graph, final Object vertex) {
		if (graph == null) throw GamaRuntimeException.error("The graph is nil", scope);
		if (graph.containsVertex(vertex)) return graph.outDegreeOf(vertex);
		return 0;
	}

	/**
	 * Degree of.
	 *
	 * @param scope
	 *            the scope
	 * @param graph
	 *            the graph
	 * @param vertex
	 *            the vertex
	 * @return the int
	 */
	@operator (
			value = "degree_of",
			type = IType.INT,
			category = { IOperatorCategory.GRAPH },
			concept = { IConcept.GRAPH, IConcept.NODE })
	@doc (
			value = "returns the degree (in+out) of a vertex (right-hand operand) in the graph given as left-hand operand.",
			examples = { @example (
					value = "graph graphFromMap <- graph([]);",
					isTestOnly = true),
					@example (
							value = "graphFromMap degree_of (node(3))",
							equals = "3",
							test = false) },
			see = { "in_degree_of", "out_degree_of" })
	@test ("graph<geometry, geometry> g <- directed(as_edge_graph([edge({10,5}, {20,3}), edge({10,5}, {30,30}),edge({30,30}, {80,35}),edge({80,35}, {40,60}),edge({80,35}, {10,5})]));\r\n"
			+ " (g degree_of ({10,5})) = 3")
	public static int degreeOf(final IScope scope, final IGraph graph, final Object vertex) {
		if (graph == null) throw GamaRuntimeException.error("The graph is nil", scope);
		if (graph.containsVertex(vertex)) return graph.degreeOf(vertex);
		return 0;
	}

	/**
	 * Connected component of.
	 *
	 * @param scope
	 *            the scope
	 * @param graph
	 *            the graph
	 * @return the i list
	 */
	@operator (
			value = "connected_components_of",
			type = IType.LIST,
			content_type = IType.LIST,
			category = { IOperatorCategory.GRAPH },
			concept = { IConcept.GRAPH, IConcept.NODE, IConcept.EDGE })
	@doc (
			value = "returns the connected components of a graph, i.e. the list of all vertices that are in the maximally connected component together with the specified vertex. ",
			examples = { @example (
					value = "graph my_graph <- graph([]);"),
					@example (
							value = "connected_components_of (my_graph)",
							equals = "the list of all the components as list",
							test = false) },
			see = { "alpha_index", "connectivity_index", "nb_cycles" })
	@tests ({
			@test ("""
			graph<geometry, geometry> g <- directed(as_edge_graph([edge({10,5}, {20,3}), edge({10,5}, {30,30}),edge({30,30}, {80,35}),edge({80,35}, {40,60}),edge({80,35}, {10,5})]));\r
			 list comp <- connected_components_of(g); \
			 length(comp) = 1"""),
			@test ("graph empty_graph <- graph([]); empty(connected_components_of(empty_graph))"),
			@test ("graph g2 <- as_edge_graph([line([{0, 0}, {10, 0}]), line([{10, 0}, {10, 10}]), line([{50, 50}, {60, 50}])]); length(connected_components_of(g2)) = 2")
	})
	public static IList<IList> connectedComponentOf(final IScope scope, final IGraph graph) {
		if (graph == null) throw GamaRuntimeException.error("The graph is nil", scope);

		ConnectivityInspector ci = new ConnectivityInspector(graph);
		final IList<IList> results = GamaListFactory.create(Types.LIST);
		for (final Object obj : ci.connectedSets()) {
			results.add(GamaListFactory.create(scope, graph.getGamlType().getKeyType(), (Set) obj));
		}

		return results;
	}

	/**
	 * Connected component of.
	 *
	 * @param scope
	 *            the scope
	 * @param graph
	 *            the graph
	 * @param edge
	 *            the edge
	 * @return the i list
	 */
	@operator (
			value = "connected_components_of",
			type = IType.LIST,
			content_type = IType.LIST,
			category = { IOperatorCategory.GRAPH },
			concept = { IConcept.GRAPH, IConcept.NODE, IConcept.EDGE })
	@doc (
			value = "returns the connected components of a graph, i.e. the list of all edges (if the boolean is true) or vertices (if the boolean is false) that are in the connected components. ",
			examples = { @example (
					value = "graph my_graph2 <- graph([]);"),
					@example (
							value = "connected_components_of (my_graph2, true)",
							equals = "the list of all the components as list",
							test = false) },
			see = { "alpha_index", "connectivity_index", "nb_cycles" })
	@test ("""
			graph<geometry, geometry> g <- directed(as_edge_graph([edge({10,5}, {20,3}), edge({10,5}, {30,30}),edge({30,30}, {80,35}),edge({80,35}, {40,60}),edge({80,35}, {10,5})]));\r
			 list comp <- connected_components_of(g, true); \
			 length(comp) = 1""")
	public static IList<IList> connectedComponentOf(final IScope scope, final IGraph graph, final boolean edge) {
		if (graph == null) throw GamaRuntimeException.error("The graph is nil", scope);

		ConnectivityInspector ci = new ConnectivityInspector(graph);
		final IList<IList> results = GamaListFactory.create(Types.LIST);
		for (final Object obj : ci.connectedSets()) {
			if (edge) {
				final IList edges = GamaListFactory.create(scope, graph.getGamlType().getContentType());
				for (final Object v : (Set) obj) { edges.addAll(graph.edgesOf(v)); }

				results.add(Containers.remove_duplicates(scope, edges));

			} else {
				results.add(GamaListFactory.create(scope, graph.getGamlType().getKeyType(), (Set) obj));
			}
		}
		return results;
	}

	/**
	 * Reduce to mainconnected component of.
	 *
	 * @param scope
	 *            the scope
	 * @param graph
	 *            the graph
	 * @return the i graph
	 */
	@operator (
			value = "main_connected_component",
			type = IType.GRAPH,
			category = { IOperatorCategory.GRAPH },
			concept = { IConcept.GRAPH, IConcept.NODE, IConcept.EDGE })
	@doc (
			value = "returns the sub-graph corresponding to the main connected components of the graph",
			returns = "A graph with the same vertex and edge types as the input graph, containing only its main connected component.",
			examples = { @example (
					value = "main_connected_component(my_graph)",
					isExecutable = false,
					equals = "the sub-graph corresponding to the main connected components of the graph",
					test = false) },
			see = { "connected_components_of" })
	@tests ({
			@test ("graph<geometry, geometry> g <- directed(as_edge_graph([edge({10,5}, {20,3}), edge({10,5}, {30,30}),edge({30,30}, {80,35}),edge({80,35}, {40,60}),edge({80,35}, {10,5})]));\r\n"
			+ " length(main_connected_component(g)) = 5"),
			@test ("graph empty_graph <- graph([]); empty(main_connected_component(empty_graph).vertices)"),
			@test ("graph g2 <- as_edge_graph([line([{0, 0}, {10, 0}]), line([{10, 0}, {10, 10}]), line([{50, 50}, {60, 50}])]); length(main_connected_component(g2).vertices) = 3"),
			@test ("graph g3 <- as_edge_graph([line([{0, 0}, {10, 0}]), line([{10, 0}, {10, 10}]), line([{50, 50}, {60, 50}])]); length(main_connected_component(g3).edges) = 2")
	})
	public static IGraph reduceToMainconnectedComponentOf(final IScope scope, final IGraph graph) {
		if (graph == null) throw GamaRuntimeException.error("The graph is nil", scope);

		final IList<IList> cc = connectedComponentOf(scope, graph);
		final IGraph newGraph = (IGraph) graph.copy(scope);
		IList mainCC = null;
		int size = 0;
		for (final IList c : cc) {
			if (c.size() > size) {
				size = c.size();
				mainCC = c;
			}
		}
		if (mainCC != null) {
			// Avoid mutating graph.vertexSet() (which is a live view backed by the input graph).
			final Set mainCCSet = new HashSet<>(mainCC);
			final List toRemove = new ArrayList<>();
			for (final Object v : newGraph.vertexSet()) {
				if (!mainCCSet.contains(v)) { toRemove.add(v); }
			}
			for (final Object v : toRemove) { newGraph.removeVertex(v); }
		}

		return newGraph;
	}

	/**
	 * Gets the maximal cliques.
	 *
	 * @param scope
	 *            the scope
	 * @param graph
	 *            the graph
	 * @return the maximal cliques
	 */
	@operator (
			value = "maximal_cliques_of",
			type = IType.LIST,
			content_type = IType.LIST,
			category = { IOperatorCategory.GRAPH },
			concept = { IConcept.GRAPH, IConcept.NODE, IConcept.EDGE })
	@doc (
			value = "returns the maximal cliques of a graph using the Bron-Kerbosch clique detection algorithm: A clique is maximal if it is impossible to enlarge it by adding another vertex from the graph. Note that a maximal clique is not necessarily the biggest clique in the graph. ",
			examples = { @example (
					value = "graph my_graph <- graph([]);"),
					@example (
							value = "maximal_cliques_of (my_graph)",
							equals = "the list of all the maximal cliques as list",
							test = false) },
			special_cases = { "On an empty graph (no vertices), returns an empty list.",
					"Every isolated vertex (degree 0) is itself a clique of size 1 and will appear as a singleton list in the result." },
			see = { "biggest_cliques_of" })
	@test ("graph<geometry, geometry> g <- directed(as_edge_graph([edge({10,5}, {20,3}), edge({10,5}, {30,30}),edge({30,30}, {80,35}),edge({80,35}, {40,60}),edge({80,35}, {10,5})]));\r\n"
			+ " maximal_cliques_of(g) = [[{10.0,5.0,0.0},{20.0,3.0,0.0}],[{30.0,30.0,0.0},{10.0,5.0,0.0}],[{20.0,3.0,0.0}],[{30.0,30.0,0.0},{80.0,35.0,0.0}],[{40.0,60.0,0.0},{80.0,35.0,0.0}],[{40.0,60.0,0.0}]]  ")
	public static IList<IList> getMaximalCliques(final IScope scope, final IGraph graph) {
		if (graph == null) throw GamaRuntimeException.error("The graph is nil", scope);
		final BronKerboschCliqueFinder cls = new BronKerboschCliqueFinder(graph);
		final IList<IList> results = GamaListFactory.create(Types.LIST);
		Iterator it = cls.iterator();
		while (it.hasNext()) {
			results.add(GamaListFactory.create(scope, graph.getGamlType().getKeyType(), (Set) it.next()));
		}
		return results;
	}

	/**
	 * Gets the biggest cliques.
	 *
	 * @param scope
	 *            the scope
	 * @param graph
	 *            the graph
	 * @return the biggest cliques
	 */
	@operator (
			value = "biggest_cliques_of",
			type = IType.LIST,
			content_type = IType.LIST,
			category = { IOperatorCategory.GRAPH },
			concept = { IConcept.GRAPH, IConcept.NODE, IConcept.EDGE })
	@doc (
			value = "returns the biggest cliques of a graph using the Bron-Kerbosch clique detection algorithm",
			examples = { @example (
					value = "graph my_graph <- graph([]);"),
					@example (
							value = "biggest_cliques_of (my_graph)",
							equals = "the list of the biggest cliques as list",
							test = false) },
			see = { "maximal_cliques_of" })
	@test ("graph<geometry, geometry> g <- directed(as_edge_graph([edge({10,5}, {20,3}), edge({10,5}, {30,30}),edge({30,30}, {80,35}),edge({80,35}, {40,60}),edge({80,35}, {10,5})]));\r\n"
			+ " biggest_cliques_of(g) = [[{10.0,5.0,0.0},{20.0,3.0,0.0}],[{30.0,30.0,0.0},{10.0,5.0,0.0}],[{30.0,30.0,0.0},{80.0,35.0,0.0}],[{40.0,60.0,0.0},{80.0,35.0,0.0}]]  ")
	public static IList<IList> getBiggestCliques(final IScope scope, final IGraph graph) {
		if (graph == null) throw GamaRuntimeException.error("The graph is nil", scope);
		final BronKerboschCliqueFinder cls = new BronKerboschCliqueFinder(graph);

		final IList<IList> results = GamaListFactory.create(Types.LIST);
		Iterator it = cls.maximumIterator();
		while (it.hasNext()) {
			results.add(GamaListFactory.create(scope, graph.getGamlType().getKeyType(), (Set) it.next()));
		}
		return results;
	}

	/**
	 * Nb cycles.
	 *
	 * @param scope
	 *            the scope
	 * @param graph
	 *            the graph
	 * @return the int
	 */
	@operator (
			value = "nb_cycles",
			type = IType.INT,
			category = { IOperatorCategory.GRAPH },
			concept = { IConcept.GRAPH })
	@doc (
			value = "returns the maximum number of independent cycles in a graph. This number (u) is estimated through the number of nodes (v), links (e) and of sub-graphs (p): u = e - v + p.",
			examples = { @example (
					value = "graph graphEpidemio <- graph([]);"),
					@example (
							value = "nb_cycles(graphEpidemio)",
							equals = "the number of cycles in the graph",
							test = false) },
			see = { "alpha_index", "beta_index", "gamma_index", "connectivity_index" })
	@tests ({
			@test ("graph<geometry, geometry> g <- directed(as_edge_graph([edge({10,5}, {20,3}), edge({10,5}, {30,30}),edge({30,30}, {80,35}),edge({80,35}, {40,60}),edge({80,35}, {10,5})]));\r\n"
			+ " nb_cycles(g) = 1 "),
			@test ("graph empty_graph <- graph([]); nb_cycles(empty_graph) = 0"),
			@test ("nb_cycles(as_edge_graph([line([{0, 0}, {10, 0}]), line([{10, 0}, {10, 10}])])) = 0")
	})
	public static int nbCycles(final IScope scope, final IGraph graph) {
		if (graph == null) throw GamaRuntimeException.error("The graph is nil", scope);
		final int S = graph.vertexSet().size();
		final int C = connectedComponentOf(scope, graph).size();
		final int L = graph.edgeSet().size();
		return L - S + C;
	}

	/**
	 * Alpha index.
	 *
	 * @param scope
	 *            the scope
	 * @param graph
	 *            the graph
	 * @return the double
	 */
	@operator (
			value = "alpha_index",
			category = { IOperatorCategory.GRAPH },
			concept = { IConcept.GRAPH })
	@doc (
			value = "returns the alpha index of the graph (measure of connectivity which evaluates the number of cycles in a graph in comparison with the maximum number of cycles. The higher the alpha index, the more a network is connected: alpha = nb_cycles / (2`*`S-5) - planar graph)",
			examples = { @example (
					value = "graph graphEpidemio <- graph([]);",
					isTestOnly = true),
					@example (
							value = "alpha_index(graphEpidemio)",
							equals = "the alpha index of the graph",
							test = false) },
			see = { "beta_index", "gamma_index", "nb_cycles", "connectivity_index" })
	@tests ({
			@test ("graph<geometry, geometry> g <- directed(as_edge_graph([edge({10,5}, {20,3}), edge({10,5}, {30,30}),edge({30,30}, {80,35}),edge({80,35}, {40,60}),edge({80,35}, {10,5})]));\r\n"
			+ " alpha_index(g) = 0.2 "),
			// the indexes of an empty graph are numbers
			@test ("graph empty_graph <- graph([]); is_number(alpha_index(empty_graph))")
	})
	public static double alphaIndex(final IScope scope, final IGraph graph) {
		if (graph == null) throw GamaRuntimeException.error("The graph is nil", scope);
		final int S = graph.vertexSet().size();
		return nbCycles(scope, graph) / (2.0 * S - 5);
	}

	/**
	 * Beta index.
	 *
	 * @param scope
	 *            the scope
	 * @param graph
	 *            the graph
	 * @return the double
	 */
	@operator (
			value = "beta_index",
			category = { IOperatorCategory.GRAPH },
			concept = { IConcept.GRAPH })
	@doc (
			value = "returns the beta index of the graph (Measures the level of connectivity in a graph and is expressed by the relationship between the number of links (e) over the number of nodes (v) : beta = e/v.",
			examples = { @example (
					value = "graph graphEpidemio <- graph([]);"),
					@example (
							value = "beta_index(graphEpidemio)",
							equals = "the beta index of the graph",
							test = false) },
			see = { "alpha_index", "gamma_index", "nb_cycles", "connectivity_index" })
	@tests ({
			@test ("graph<geometry, geometry> g <- directed(as_edge_graph([edge({10,5}, {20,3}), edge({10,5}, {30,30}),edge({30,30}, {80,35}),edge({80,35}, {40,60}),edge({80,35}, {10,5})]));\r\n"
			+ " beta_index(g) = 1.0 "),
			@test ("graph empty_graph <- graph([]); is_number(beta_index(empty_graph))")
	})
	public static double betaIndex(final IScope scope, final IGraph graph) {
		if (graph == null) throw GamaRuntimeException.error("The graph is nil", scope);
		// a graph without vertices has no edges either: 0 rather than the result of 0 / 0
		if (graph.vertexSet().isEmpty()) return 0.0;
		return (graph.edgeSet().size() + 0.0) / graph.vertexSet().size();
	}

	/**
	 * Gamma index.
	 *
	 * @param scope
	 *            the scope
	 * @param graph
	 *            the graph
	 * @return the double
	 */
	@operator (
			value = "gamma_index",
			category = { IOperatorCategory.GRAPH },
			concept = { IConcept.GRAPH })
	@doc (
			value = "returns the gamma index of the graph (A measure of connectivity that considers the relationship between the number of observed links and the number of possible links: gamma = e/(3 `*` (v - 2)) - for planar graph.",
			examples = { @example (
					value = "graph graphEpidemio <- graph([]);"),
					@example (
							value = "gamma_index(graphEpidemio)",
							equals = "the gamma index of the graph",
							test = false) },
			see = { "alpha_index", "beta_index", "nb_cycles", "connectivity_index" })
	@tests ({
			@test ("graph<geometry, geometry> g <- directed(as_edge_graph([edge({10,5}, {20,3}), edge({10,5}, {30,30}),edge({30,30}, {80,35}),edge({80,35}, {40,60}),edge({80,35}, {10,5})]));\r\n"
			+ " gamma_index(g) = 1.0 "),
			@test ("graph empty_graph <- graph([]); is_number(gamma_index(empty_graph))")
	})
	public static double gammaIndex(final IScope scope, final IGraph graph) {
		if (graph == null) throw GamaRuntimeException.error("The graph is nil", scope);
		return graph.edgeSet().size() / (2.0 * graph.vertexSet().size() - 5);
	}

	/**
	 * Connectivity index.
	 *
	 * @param scope
	 *            the scope
	 * @param graph
	 *            the graph
	 * @return the double
	 */
	@operator (
			value = "connectivity_index",
			category = { IOperatorCategory.GRAPH },
			concept = { IConcept.GRAPH })
	@doc (
			value = "returns a simple connectivity index. This number is estimated through the number of nodes (v) and of sub-graphs (p) : IC = (v - p) /(v - 1).",
			examples = { @example (
					value = "graph graphEpidemio <- graph([]);"),
					@example (
							value = "connectivity_index(graphEpidemio)",
							equals = "the connectivity index of the graph",
							test = false) },
			see = { "alpha_index", "beta_index", "gamma_index", "nb_cycles" })
	@test ("graph<geometry, geometry> g <- directed(as_edge_graph([edge({10,5}, {20,3}), edge({10,5}, {30,30}),edge({30,30}, {80,35}),edge({80,35}, {40,60}),edge({80,35}, {10,5})]));\r\n"
			+ " connectivity_index(g) = 1.0 ")
	public static double connectivityIndex(final IScope scope, final IGraph graph) {
		if (graph == null) throw GamaRuntimeException.error("The graph is nil", scope);
		final int S = graph.vertexSet().size();
		final int C = connectedComponentOf(scope, graph).size();
		return (S - C) / (S - 1.0);
	}

	/**
	 * Betweenness centrality.
	 *
	 * @param scope
	 *            the scope
	 * @param graph
	 *            the graph
	 * @return the i map
	 */
	@operator (
			value = "betweenness_centrality",
			type = IType.MAP,
			content_type = IType.INT,
			category = { IOperatorCategory.GRAPH },
			concept = { IConcept.GRAPH })
	@doc (
			value = "returns a map containing for each vertex (key), its betweenness centrality (value): number of shortest paths passing through each vertex ",
			examples = { @example (
					value = "graph graphEpidemio <- graph([]);"),
					@example (
							value = "betweenness_centrality(graphEpidemio)",
							equals = "the betweenness centrality index of the graph",
							test = false) },
			special_cases = {
					"Returns 0 for all vertices in a disconnected graph that belong to isolated components: no shortest path from another component can pass through them.",
					"Returns 0 for every vertex with degree 0 (isolated vertex), since no shortest path passes through it.",
					"On a graph with a single vertex and no edges, returns a map with that vertex mapped to 0." },
			see = {})
	@tests ({
			@test ("graph<geometry, geometry> g <- directed(as_edge_graph([edge({10,5}, {20,3}), edge({10,5}, {30,30}),edge({30,30}, {80,35}),edge({80,35}, {40,60}),edge({80,35}, {10,5})]));\r\n"
			+ " betweenness_centrality(g) = [{10.0,5.0,0.0}::5,{20.0,3.0,0.0}::0,{30.0,30.0,0.0}::2,{80.0,35.0,0.0}::4,{40.0,60.0,0.0}::0] "),
			@test ("graph empty_graph <- graph([]); empty(betweenness_centrality(empty_graph))")
	})
	public static IMap betweennessCentrality(final IScope scope, final IGraph graph) {
		if (graph == null) throw GamaRuntimeException.error("The graph is nil", scope);

		final IMap mapResult = GamaMapFactory.create(graph.getGamlType().getKeyType(), Types.INT);
		final IList vertices = GamaListFactory.castToList(scope, graph.vertexSet());
		for (final Object v : vertices) { mapResult.put(v, 0); }
		final boolean directed = graph.isDirected();
		for (int i = 0; i < vertices.size(); i++) {
			for (int j = directed ? 0 : i + 1; j < vertices.size(); j++) {
				final Object v1 = vertices.get(i);
				final Object v2 = vertices.get(j);
				if (v1 == v2) { continue; }
				final List edges = graph.getPathComputer().computeBestRouteBetween(scope, v1, v2);
				if (edges == null) { continue; }
				Object vc = v1;
				for (final Object edge : edges) {
					Object node = graph.getEdgeTarget(edge);

					if (node == vc) { node = graph.getEdgeSource(edge); }
					if (node != v2 && node != v1) { mapResult.put(node, (Integer) mapResult.get(node) + 1); }
					vc = node;
				}
			}
		}
		return mapResult;
	}

	/**
	 * Edge betweenness.
	 *
	 * @param scope
	 *            the scope
	 * @param graph
	 *            the graph
	 * @return the i map
	 */
	@operator (
			value = "edge_betweenness",
			type = IType.MAP,
			content_type = IType.INT,
			category = { IOperatorCategory.GRAPH },
			concept = { IConcept.GRAPH })
	@doc (
			value = "returns a map containing for each edge (key), its betweenness centrality (value): number of shortest paths passing through each edge ",
			examples = { @example (
					value = "graph graphEpidemio <- graph([]);"),
					@example (
							value = "edge_betweenness(graphEpidemio)",
							equals = "the edge betweenness index of the graph",
							test = false) },
			see = {})
	@no_test
	public static IMap edgeBetweenness(final IScope scope, final IGraph graph) {
		if (graph == null) throw GamaRuntimeException.error("The graph is nil", scope);

		final IMap mapResult = GamaMapFactory.create(graph.getGamlType().getContentType(), Types.INT);
		for (final Object v : graph.edgeSet()) { mapResult.put(v, 0); }
		final IList vertices = GamaListFactory.castToList(scope, graph.vertexSet());
		final boolean directed = graph.isDirected();
		for (int i = 0; i < vertices.size(); i++) {
			for (int j = directed ? 0 : i + 1; j < vertices.size(); j++) {
				final Object v1 = vertices.get(i);
				final Object v2 = vertices.get(j);
				if (v1 == v2) { continue; }
				final List edges = graph.getPathComputer().computeBestRouteBetween(scope, v1, v2);
				if (edges == null) { continue; }
				for (final Object edge : edges) { mapResult.put(edge, (Integer) mapResult.get(edge) + 1); }
			}
		}
		return mapResult;
	}

	/**
	 * Neighbors of.
	 *
	 * @param scope
	 *            the scope
	 * @param graph
	 *            the graph
	 * @param vertex
	 *            the vertex
	 * @return the i list
	 */
	@operator (
			value = { "neighbors_of" },
			type = IType.LIST,
			content_type = ITypeProvider.KEY_TYPE_AT_INDEX + 1,
			category = { IOperatorCategory.GRAPH },
			concept = { IConcept.GRAPH, IConcept.NODE, IConcept.NEIGHBORS })
	@doc (
			value = "returns the list of neighbors of the given vertex (right-hand operand) in the given graph (left-hand operand)",
			examples = { @example (
					value = "graphEpidemio neighbors_of (node(3))",
					equals = "[node0,node2]",
					isExecutable = false),
					@example (
							value = "graphFromMap neighbors_of node({12,45})",
							equals = "[{1.0,5.0},{34.0,56.0}]",
							isExecutable = false) },
			special_cases = { "Returns an empty list for an isolated vertex (a vertex with no incident edges).",
					"Returns an empty list if the vertex is not present in the graph.",
					"On a directed graph, returns all vertices connected by any edge (both incoming and outgoing), i.e. the union of predecessors and successors." },
			see = { "predecessors_of", "successors_of" })
	@test ("graph<geometry, geometry> g <- directed(as_edge_graph([edge({10,5}, {20,3}), edge({10,5}, {30,30}),edge({30,30}, {80,35}),edge({80,35}, {40,60}),edge({80,35}, {10,5})]));\r\n"
			+ "(g neighbors_of ({10,5}) sort_by point(each)) = [{20.0,3.0,0.0},{30.0,30.0,0.0},{80.0,35.0,0.0}]")
	public static IList neighborsOf(final IScope scope, final IGraph graph, final Object vertex) {
		if (graph == null) throw GamaRuntimeException.error("The graph is nil", scope);
		if (graph.containsVertex(vertex)) return GamaListFactory.create(scope, graph.getGamlType().getKeyType(),
				org.jgrapht.Graphs.neighborListOf(graph, vertex));
		return GamaListFactory.create(graph.getGamlType().getKeyType());
	}

	/**
	 * Predecessors of.
	 *
	 * @param scope
	 *            the scope
	 * @param graph
	 *            the graph
	 * @param vertex
	 *            the vertex
	 * @return the i list
	 */
	@operator (
			value = "predecessors_of",
			type = IType.LIST,
			content_type = ITypeProvider.KEY_TYPE_AT_INDEX + 1,
			category = { IOperatorCategory.GRAPH },
			concept = { IConcept.GRAPH, IConcept.NODE, IConcept.NEIGHBORS })
	@doc (
			value = "returns the list of predecessors (i.e. sources of in edges) of the given vertex (right-hand operand) in the given graph (left-hand operand)",
			examples = { @example (
					value = "graph graphEpidemio <- as_edge_graph([{1,5}::{12,45},{12,45}::{34,56}]);",
					isTestOnly = true),
					@example (
							value = "graphEpidemio predecessors_of ({1,5})",
							equals = "[]",
							test = false),
					@example (
							value = "graphEpidemio predecessors_of node({34,56})",
							equals = "[{12;45}]",
							test = false) },
			special_cases = { "Returns an empty list for a vertex with no incoming edges (in-degree 0).",
					"Raises an error if the graph is nil.",
					"Returns an empty list if the vertex is not present in the graph.",
					"On an undirected graph, predecessors_of is equivalent to neighbors_of (all adjacent vertices are returned)." },
			see = { "neighbors_of", "successors_of" })
	@test ("graph<geometry, geometry> g <- directed(as_edge_graph([edge({10,5}, {20,3}), edge({10,5}, {30,30}),edge({30,30}, {80,35}),edge({80,35}, {40,60}),edge({80,35}, {10,5})]));\r\n"
			+ "g predecessors_of ({10,5}) = [{80.0,35.0,0.0}]")
	public static IList predecessorsOf(final IScope scope, final IGraph graph, final Object vertex) {
		requireGraph(scope, graph);
		if (graph.containsVertex(vertex)) return GamaListFactory.create(scope, graph.getGamlType().getKeyType(),
				org.jgrapht.Graphs.predecessorListOf(graph, vertex));
		return GamaListFactory.create(graph.getGamlType().getKeyType());
	}

	/**
	 * Successors of.
	 *
	 * @param scope
	 *            the scope
	 * @param graph
	 *            the graph
	 * @param vertex
	 *            the vertex
	 * @return the i list
	 */
	@operator (
			value = "successors_of",
			content_type = ITypeProvider.KEY_TYPE_AT_INDEX + 1,
			category = { IOperatorCategory.GRAPH },
			concept = { IConcept.GRAPH, IConcept.NODE, IConcept.NEIGHBORS })
	@doc (
			value = "returns the list of successors (i.e. targets of out edges) of the given vertex (right-hand operand) in the given graph (left-hand operand)",
			examples = { @example (
					value = "graph graphEpidemio <- as_edge_graph([{1,5}::{12,45},{12,45}::{34,56}]);",
					isTestOnly = true),
					@example (
							value = "graphEpidemio successors_of ({1,5})",
							equals = "[{12,45}]"),
					@example (
							value = "graphEpidemio successors_of node({34,56})",
							equals = "[]") },
			special_cases = { "Returns an empty list for a vertex with no outgoing edges (out-degree 0).",
					"Raises an error if the graph is nil.",
					"Returns an empty list if the vertex is not present in the graph.",
					"On an undirected graph, successors_of is equivalent to neighbors_of (all adjacent vertices are returned)." },
			see = { "predecessors_of", "neighbors_of" })
	@test ("graph<geometry, geometry> g <- directed(as_edge_graph([edge({10,5}, {20,3}), edge({10,5}, {30,30}),edge({30,30}, {80,35}),edge({80,35}, {40,60}),edge({80,35}, {10,5})]));\r\n"
			+ "g successors_of ({10,5}) = [{20.0,3.0,0.0},{30.0,30.0,0.0}]")
	public static IList successorsOf(final IScope scope, final IGraph graph, final Object vertex) {
		requireGraph(scope, graph);
		if (graph.containsVertex(vertex)) return GamaListFactory.create(scope, graph.getGamlType().getKeyType(),
				org.jgrapht.Graphs.successorListOf(graph, vertex));
		return GamaListFactory.create(graph.getGamlType().getKeyType());
	}

	/**
	 * Spatial from edges.
	 *
	 * @param scope
	 *            the scope
	 * @param edges
	 *            the edges
	 * @return the i graph
	 */
	@operator (
			value = "as_edge_graph",
			content_type = ITypeProvider.CONTENT_TYPE_AT_INDEX + 1,
			index_type = IType.GEOMETRY,
			category = { IOperatorCategory.GRAPH },
			concept = { IConcept.GRAPH, IConcept.CAST, IConcept.MAP, IConcept.LIST, IConcept.EDGE })
	@doc (
			value = """
					creates a graph from the list/map of edges given as operand. A graph<vertexType, edgeType>. \
					For a list of spatial edges, vertices are derived from their endpoints and the input edge objects are used as graph edges; \
					the exact types are inferred from the input.""",
			masterDoc = true,
			usages = @usage (
					value = "if the operand is a list, the graph will be built with elements of the list as edges",
					examples = { @example (
							value = "as_edge_graph([line([{1,5},{12,45}]),line([{12,45},{34,56}])])",
							equals = "a graph with two edges and three vertices",
							test = false) }),
			see = { "as_intersection_graph", "as_distance_graph" })
	@tests ({
			@test (" graph<geometry,geometry> comp <- as_edge_graph([line([{1,5},{12,45}]),line([{12,45},{34,56}])]); "
			+ " ( ({1,5} in comp.vertices) and  ({12,45} in comp.vertices) and  ({34,56} in comp.vertices) ) "),
			@test ("empty(as_edge_graph([]).vertices)"),
			@test ("graph g <- as_edge_graph([{0, 0}::{10, 0}, {10, 10}::{0, 0}, {10, 10}::{20, 10}]); length(g.edges) = 2")
	})
	public static IGraph spatialFromEdges(final IScope scope, final IContainer edges) {
		if (edges == null) throw GamaRuntimeException.error("The edges container must not be nil", scope);
		final IGraph createdGraph = new GamaSpatialGraph(edges, true, false, false, null, null, scope, Types.GEOMETRY,
				edges.getGamlType().getContentType());
		if (Types.AGENT.equals(edges.getGamlType().getContentType())) {
			GraphFromAgentContainerSynchronizer.synchronize(scope, null, edges, createdGraph);
		}

		return createdGraph;
	}

	/**
	 * Spatial from vertices.
	 *
	 * @param scope
	 *            the scope
	 * @param vertices
	 *            the vertices
	 * @param tolerance
	 *            the tolerance
	 * @param edgeSpecies
	 *            the edge species
	 * @return the i graph
	 */
	@operator (
			value = "as_intersection_graph",
			content_type = IType.GEOMETRY,
			index_type = IType.GEOMETRY,
			category = { IOperatorCategory.GRAPH },
			concept = {})
	@doc (
			value = "creates a graph from a list of vertices (left-hand operand). An edge is created between each pair of vertices with an intersection (with a given tolerance). "
					+ "Returns a graph whose vertices have the input container's content type and whose edges are geometries, or agents of the supplied edge species when one is specified.",
			see = { "as_distance_graph", "as_edge_graph" })
	@no_test
	public static IGraph spatialFromVertices(final IScope scope, final IContainer vertices, final Double tolerance,
			final ISpecies edgeSpecies) {
		final IType edgeType = scope.getType(edgeSpecies.getName());
		final IGraph createdGraph =
				new GamaSpatialGraph(vertices, false, false, true, new IntersectionRelation(tolerance), edgeSpecies,
						scope, vertices.getGamlType().getContentType(), edgeType);

		if (Types.AGENT.equals(vertices.getGamlType().getContentType())) {
			GraphFromAgentContainerSynchronizer.synchronize(scope, vertices, edgeSpecies, createdGraph);
		}

		return createdGraph;
	}

	/**
	 * Spatial from edges.
	 *
	 * @param scope
	 *            the scope
	 * @param edges
	 *            the edges
	 * @param tolerance
	 *            the tolerance
	 * @return the i graph
	 */
	@operator (
			value = "as_edge_graph",
			content_type = ITypeProvider.CONTENT_TYPE_AT_INDEX + 1,
			index_type = IType.GEOMETRY,
			category = { IOperatorCategory.GRAPH },
			concept = { IConcept.GRAPH, IConcept.CAST, IConcept.MAP, IConcept.LIST, IConcept.EDGE })
	@doc (
			usages = @usage (
					value = """
							if the operand is a list and a tolerance (max distance in meters to consider that 2 points are the same node) is given, \
							the graph will be built with elements of the list as edges and two edges will be connected by a node if the distance between their \
							extremity (first or last points) are at distance lower or equal to the tolerance""",
					examples = { @example (
							value = "as_edge_graph([line([{1,5},{12,45}]),line([{13,45},{34,56}])],1)",
							equals = "a graph with two edges and three vertices",
							test = false) }),
			returns = "A graph<geometry, edgeType> whose vertices are derived from the spatial edge endpoints and whose edge type is inferred from the input edge container.",
			see = { "as_intersection_graph", "as_distance_graph" })
	@test (" graph<geometry,geometry> g <- as_edge_graph([line([{1,5},{12,45}]),line([{13,45},{34,56}])],1); "
			+ " [{1.0,5.0,0.0},{12.0,45.0,0.0},{34.0,56.0,0.0}] = g.vertices  ")
	public static IGraph spatialFromEdges(final IScope scope, final IContainer edges, final Double tolerance) {
		if (edges == null) throw GamaRuntimeException.error("The edges container must not be nil", scope);
		final GamaSpatialGraph createdGraph = new GamaSpatialGraph(edges, true, false, false, null, null, scope,
				Types.GEOMETRY, edges.getGamlType().getContentType(), tolerance);

		if (Types.AGENT.equals(edges.getGamlType().getContentType())) {
			GraphFromAgentContainerSynchronizer.synchronize(scope, null, edges, createdGraph);
		}

		return createdGraph;
	}

	/**
	 * Spatial from edges.
	 *
	 * @param scope
	 *            the scope
	 * @param edges
	 *            the edges
	 * @return the i graph
	 */
	@operator (
			value = "as_edge_graph",
			index_type = ITypeProvider.CONTENT_TYPE_AT_INDEX + 1,
			category = { IOperatorCategory.GRAPH },
			concept = {})
	@doc (
			usages = @usage (
					value = "if the operand is a map, the graph will be built by creating edges from pairs of the map",
					examples = @example (
							value = "as_edge_graph([{1,5}::{12,45},{12,45}::{34,56}])",
							equals = "a graph with these three vertices and two edges",
							test = false)),
			returns = "A graph whose vertices are the endpoints in the map's pairs and whose edges connect those endpoint pairs.",
			special_cases = "Raises an error if the map is nil or if its keys or values are not geometries or agents.")
	@test (" graph<geometry,geometry> g <- as_edge_graph([{1,5}::{12,45},{12,45}::{34,56}]); "
			+ " length(g.vertices) = 3 and length(g.edges) = 2")
	public static IGraph spatialFromEdges(final IScope scope, final IMap edges) {
		// Edges are represented by pairs of vertex::vertex
		if (edges == null) throw GamaRuntimeException.error("The edges map must not be nil", scope);
		requireShapes(scope, edges.getKeys(), "source endpoints");
		requireShapes(scope, edges.getValues(), "target endpoints");
		return GamaGraphFactory.createFromMap(scope, edges, true);
	}

	/**
	 * Spatial from edges.
	 *
	 * @param scope
	 *            the scope
	 * @param edges
	 *            the edges
	 * @param nodes
	 *            the nodes
	 * @return the i graph
	 */
	@operator (
			value = "as_edge_graph",
			content_type = ITypeProvider.CONTENT_TYPE_AT_INDEX + 1,
			index_type = IType.GEOMETRY,
			category = { IOperatorCategory.GRAPH },
			concept = { IConcept.GRAPH, IConcept.CAST, IConcept.MAP, IConcept.LIST, IConcept.EDGE })
	@doc (
			value = "creates a graph from the first list of edges and the list nodes",
			special_cases = "Raises an error if either container is nil or contains values other than geometries or agents.",
			masterDoc = false,
			returns = "A graph<vertexType, edgeType> using the supplied nodes as vertices and the input edge objects as edges; the exact types are inferred from the inputs.",
			see = { "as_intersection_graph", "as_distance_graph" })
	@test ("graph<geometry,geometry> comp <- as_edge_graph([line([{1,5},{12,45}]),line([{12,45},{34,56}])], [{1,5},{12,45},{34,56}]);"
			+ " ( ({1,5} in comp.vertices) and  ({12,45} in comp.vertices) and  ({34,56} in comp.vertices) ) ")
	public static IGraph spatialFromEdges(final IScope scope, final IContainer edges, final IContainer nodes) {
		requireShapes(scope, edges, "edges");
		requireShapes(scope, nodes, "nodes");
		return new GamaSpatialGraph(edges, nodes, scope);
	}

	/**
	 * Spatial from vertices.
	 *
	 * @param scope
	 *            the scope
	 * @param vertices
	 *            the vertices
	 * @param tolerance
	 *            the tolerance
	 * @return the i graph
	 */
	@operator (
			value = "as_intersection_graph",
			content_type = IType.GEOMETRY,
			index_type = ITypeProvider.CONTENT_TYPE_AT_INDEX + 1,
			category = { IOperatorCategory.GRAPH },
			concept = { IConcept.GRAPH, IConcept.NODE, IConcept.CAST })
	@doc (
			value = "creates a graph from a list of vertices (left-hand operand). An edge is created between each pair of vertices with an intersection (with a given tolerance). "
					+ "Returns a graph whose vertices have the input container's content type and whose edges are geometries, or agents of the supplied edge species when one is specified.",
			comment = "as_intersection_graph is more efficient for a list of geometries (but less accurate) than as_distance_graph.",
			examples = @example (
					value = "list(ant) as_intersection_graph 0.5",
					isExecutable = false),
			see = { "as_distance_graph", "as_edge_graph" })
	@no_test
	@tests ({
			@test ("point p1 <- {0, 0}; point p2 <- {10, 10}; graph far <- as_intersection_graph([p1, p2], 5.0); length(far.vertices) = 2"),
			@test ("point p12 <- {0, 0}; point p22 <- {10, 10}; graph far2 <- as_intersection_graph([p12, p22], 5.0); length(far2.edges) = 0"),
			@test ("point p13 <- {0, 0}; point p23 <- {10, 10}; graph near <- as_intersection_graph([p13, p23], 20.0); length(near.vertices) = 2"),
			@test ("point p14 <- {0, 0}; point p24 <- {10, 10}; graph near2 <- as_intersection_graph([p14, p24], 20.0); length(near2.edges) = 1")
	})
	public static IGraph spatialFromVertices(final IScope scope, final IContainer vertices, final Double tolerance) {
		final IGraph createdGraph =
				new GamaSpatialGraph(vertices, false, false, true, new IntersectionRelation(tolerance), null, scope,
						vertices.getGamlType().getContentType(), Types.GEOMETRY);
		if (Types.AGENT.equals(vertices.getGamlType().getContentType())) {
			GraphFromAgentContainerSynchronizer.synchronize(scope, vertices, null, createdGraph);
		}
		return createdGraph;
	}

	/**
	 * Spatial line intersection.
	 *
	 * @param scope
	 *            the scope
	 * @param vertices
	 *            the vertices
	 * @return the i graph
	 */
	public static IGraph spatialLineIntersection(final IScope scope, final IContainer vertices) {
		return new GamaSpatialGraph(vertices, false, false, false, new IntersectionRelationLineTriangle(true), null,
				scope, vertices.getGamlType().getContentType(), Types.GEOMETRY);
	}

	/**
	 * Spatial line intersection triangle.
	 *
	 * @param scope
	 *            the scope
	 * @param vertices
	 *            the vertices
	 * @return the i graph
	 */
	/** Zero-allocation check for whether two triangle rings share an edge (2 vertices in XY). */
	static boolean trianglesShareEdge(final CoordinateSequence s1, final CoordinateSequence s2) {
		if (s1.size() < 3 || s2.size() < 3) return false;
		int nb = 0;
		for (int i = 0; i < 3; i++) {
			final double x1 = s1.getX(i), y1 = s1.getY(i);
			for (int j = 0; j < 3; j++) {
				if (x1 == s2.getX(j) && y1 == s2.getY(j)) {
					nb++;
					break;
				}
			}
		}
		return nb == 2;
	}

	public static IGraph spatialLineIntersectionTriangle(final IScope scope, final IContainer vertices) {
		final IGraph g = new GamaSpatialGraph(scope, vertices.getGamlType().getContentType(), Types.GEOMETRY);
		final List<IShape> tris = new ArrayList<>();
		for (final Object o : vertices.iterable(scope)) {
			g.addVertex(o);
			if (o instanceof IShape s) { tris.add(s); }
		}
		// Index triangles in a static JTS 1.21 HPRtree to avoid O(N^2) all-pairs scanning and getCoordinates() calls.
		final HPRtree tree = new HPRtree();
		for (final IShape s : tris) {
			final Geometry geom = s.getInnerGeometry();
			if (geom != null && !geom.isEmpty()) { tree.insert(geom.getEnvelopeInternal(), s); }
		}
		tree.build();
		for (final IShape s1 : tris) {
			final Geometry g1 = s1.getInnerGeometry();
			if (g1 == null || g1.isEmpty()) { continue; }
			final CoordinateSequence seq1 = g1 instanceof Polygon p1 ? p1.getExteriorRing().getCoordinateSequence()
					: null;
			final Coordinate[] coord1 = seq1 == null ? g1.getCoordinates() : null;
			@SuppressWarnings ("unchecked")
			final List<IShape> neighbors = tree.query(g1.getEnvelopeInternal());
			for (int i = 0, n = neighbors.size(); i < n; i++) {
				final IShape s2 = neighbors.get(i);
				if (s1 == s2) { continue; }
				final Geometry g2 = s2.getInnerGeometry();
				if (seq1 != null && g2 instanceof Polygon p2) {
					if (trianglesShareEdge(seq1, p2.getExteriorRing().getCoordinateSequence())) { g.addEdge(s1, s2); }
				} else if (lineInter(coord1 != null ? coord1 : g1.getCoordinates(), g2.getCoordinates())) {
					g.addEdge(s1, s2);
				}
			}
		}
		return g;
	}

	/**
	 * Line inter.
	 *
	 * @param coord1
	 *            the coord 1
	 * @param coord2
	 *            the coord 2
	 * @return true, if successful
	 */
	static boolean lineInter(final Coordinate[] coord1, final Coordinate[] coord2) {
		int nb = 0;
		for (int i = 0; i < 3; i++) {
			final Coordinate c1 = coord1[i];
			for (int j = 0; j < 3; j++) {
				final Coordinate c2 = coord2[j];
				if (c1.x == c2.x && c1.y == c2.y) { nb++; }
			}
		}
		return nb == 2;
	}

	/**
	 * Spatial distance graph.
	 *
	 * @param scope
	 *            the scope
	 * @param vertices
	 *            the vertices
	 * @param distance
	 *            the distance
	 * @return the i graph
	 */
	@operator (
			value = "as_distance_graph",
			content_type = IType.GEOMETRY,
			index_type = ITypeProvider.CONTENT_TYPE_AT_INDEX + 1,
			category = { IOperatorCategory.GRAPH },
			concept = { IConcept.GRAPH, IConcept.NODE, IConcept.EDGE, IConcept.CAST })
	@doc (
			value = "creates a graph from a list of vertices (left-hand operand). An edge is created between each pair of vertices close enough (less than a distance, right-hand operand).",
			masterDoc = true,
			comment = "as_distance_graph is more efficient for a list of points than as_intersection_graph. "
					+ "Return a graph whose vertices have the input container's content type and whose edges are geometries, or agents of the supplied edge species when one is specified.",
			examples = @example (
					value = "list(ant) as_distance_graph 3.0",
					isExecutable = false),
			see = { "as_intersection_graph", "as_edge_graph" })
	@no_test
	public static IGraph spatialDistanceGraph(final IScope scope, final IContainer vertices, final Double distance) {
		final IGraph createdGraph = new GamaSpatialGraph(vertices, false, false, true, new DistanceRelation(distance),
				null, scope, vertices.getGamlType().getContentType(), Types.GEOMETRY);
		// TODO
		if (vertices.getGamlType().getContentType().isAgentType()) {
			GraphFromAgentContainerSynchronizer.synchronize(scope, vertices, null, createdGraph);
		}
		return createdGraph;
	}

	/**
	 * Spatial distance graph.
	 *
	 * @param scope
	 *            the scope
	 * @param vertices
	 *            the vertices
	 * @param distance
	 *            the distance
	 * @param edgeSpecies
	 *            the edge species
	 * @return the i graph
	 */
	@operator (
			value = "as_distance_graph",
			content_type = IType.GEOMETRY,
			index_type = IType.GEOMETRY,
			category = { IOperatorCategory.GRAPH },
			concept = {})
	@doc (
			value = "creates an undirected graph from a list of vertices (left-hand operand). An edge is created between each pair of vertices close enough (less than a distance, right-hand operand). "
					+ "Returns a graph whose vertices have the input container's content type and whose edges are agents of the supplied edge species.",
			see = { "as_intersection_graph", "as_edge_graph" })
	@no_test
	public static IGraph spatialDistanceGraph(final IScope scope, final IContainer vertices, final Double distance,
			final ISpecies edgeSpecies) {
		final IType edgeType = scope.getType(edgeSpecies.getName());
		final IGraph createdGraph = new GamaSpatialGraph(vertices, false, false, true, new DistanceRelation(distance),
				edgeSpecies, scope, vertices.getGamlType().getContentType(), edgeType);

		GraphFromAgentContainerSynchronizer.synchronize(scope, vertices, edgeSpecies, createdGraph);

		return createdGraph;
	}
	//
	// /**
	// * Spatial distance graph.
	// *
	// * @param scope
	// * the scope
	// * @param vertices
	// * the vertices
	// * @param params
	// * the params
	// * @return the i graph
	// */
	// @operator (
	// value = "as_distance_graph",
	// category = { IOperatorCategory.GRAPH },
	// concept = {})
	// @doc (
	// value = "creates a graph from a list of vertices (left-hand operand). An edge is created between each pair of
	// vertices close enough (less than a distance, right-hand operand).",
	// see = { "as_intersection_graph", "as_edge_graph" })
	// @no_test
	// public static IGraph spatialDistanceGraph(final IScope scope, final IContainer vertices, final IMap params) {
	// final Double distance = (Double) params.get("distance");
	// final ISpecies edgeSpecies = (ISpecies) params.get("species");
	// final IType edgeType = edgeSpecies == null ? Types.GEOMETRY : scope.getType(edgeSpecies.getName());
	// final IGraph createdGraph = new GamaSpatialGraph(vertices, false, false, new DistanceRelation(distance),
	// edgeSpecies, scope, vertices.getGamlType().getContentType(), edgeType);
	//
	// if (vertices.getGamlType().getContentType().isAgentType()) {
	// GraphFromAgentContainerSynchronizer.synchronize(scope, vertices, edgeSpecies, createdGraph);
	// }
	// return createdGraph;
	// }

	/**
	 * Spatial graph.
	 *
	 * @param scope
	 *            the scope
	 * @param vertices
	 *            the vertices
	 * @return the i graph
	 */
	@operator (
			value = "spatial_graph",
			index_type = ITypeProvider.CONTENT_TYPE_AT_INDEX + 1,
			category = { IOperatorCategory.GRAPH },
			concept = { IConcept.GRAPH, IConcept.GEOMETRY, IConcept.POINT })
	@doc (
			value = "allows to create a spatial graph from a container of vertices, without trying to wire them. "
					+ "The container can be empty. Emits an error if the contents of the container are not geometries, points or agents",
			returns = "A graph whose vertices have the input container's content type and whose edge type is geometry. This operator adds no edges.",
			see = { "graph" })
	@no_test
	public static IGraph spatial_graph(final IScope scope, final IContainer vertices) {
		return new GamaSpatialGraph(vertices, false, false, false, null, null, scope,
				vertices.getGamlType().getContentType(), Types.GEOMETRY);
	}

	/**
	 * As spatial graph.
	 *
	 * @param scope
	 *            the scope
	 * @param graph
	 *            the graph
	 * @return the i spatial graph
	 */
	@operator (
			value = "as_spatial_graph",
			index_type = ITypeProvider.CONTENT_TYPE_AT_INDEX + 1,
			category = { IOperatorCategory.GRAPH },
			concept = { IConcept.GRAPH, IConcept.GEOMETRY, IConcept.POINT })
	@doc (
			value = "Creates a spatial graph out of an arbitrary graph. If the argument is already a spatial graph, returns it unchanged. If it contains geometrical nodes or edges, they are kept unchanged",
			returns = "A spatial graph<geometry, geometry>.")
	@no_test
	public static ISpatialGraph as_spatial_graph(final IScope scope, final IGraph graph) {
		if (graph instanceof ISpatialGraph) return (ISpatialGraph) graph;
		ISpatialGraph result = new GamaSpatialGraph(scope, Types.GEOMETRY, Types.GEOMETRY);
		Map<Object, IShape> map = GamaMapFactory.create(Types.NO_TYPE, Types.GEOMETRY);
		IShape world = scope.getSimulation().getGeometry();
		graph.vertexSet().forEach(v -> {
			IShape newV = v instanceof IShape i ? i : SpatialPunctal.any_location_in(scope, world);
			newV.setAttribute(scope, IKeyword.VALUE, v);
			map.put(v, newV);
			result.addVertex(newV);
		});
		graph.edgeSet().forEach(e -> {
			Object source = graph.getEdgeSource(e);
			Object target = graph.getEdgeTarget(e);
			IShape begin = map.get(source);
			IShape end = map.get(target);
			result.addEdge(e instanceof IShape ? edge(begin, end, e) : edge(begin, end));
		});
		return result;
	}

	/**
	 * Grid cells to graph.
	 *
	 * @param scope
	 *            the scope
	 * @param vertices
	 *            the vertices
	 * @return the i graph
	 */
	@operator (
			value = "grid_cells_to_graph",
			content_type = IType.GEOMETRY,
			index_type = ITypeProvider.CONTENT_TYPE_AT_INDEX + 1,
			category = { IOperatorCategory.GRAPH },
			concept = { IConcept.GRAPH, IConcept.GRID, IConcept.CAST, IConcept.NEIGHBORS })
	@doc (
			value = "creates a graph from a list of cells (operand). An edge is created between neighbors.",
			masterDoc = true,
			returns = "A graph whose vertices have the input container's content type and whose edges are geometries, or agents of the supplied edge species when one is specified.",
			comment = "",
			examples = @example (
					value = "my_cell_graph <- grid_cells_to_graph(cells_list);",
					isExecutable = false),
			see = {})
	@no_test
	public static IGraph gridCellsToGraph(final IScope scope, final IContainer vertices) {
		final IGraph graph = new GamaSpatialGraph(vertices, false, false, false, new GridNeighborsRelation(), null,
				scope, vertices.getGamlType().getContentType(), Types.GEOMETRY);
		for (final Object e : graph.edgeSet()) { graph.setEdgeWeight(e, ((IShape) e).getPerimeter()); }
		return graph;
	}

	/**
	 * Grid cells to graph.
	 *
	 * @param scope
	 *            the scope
	 * @param vertices
	 *            the vertices
	 * @param edgeSpecies
	 *            the edge species
	 * @return the i graph
	 */
	@operator (
			value = "grid_cells_to_graph",
			content_type = IType.GEOMETRY,
			index_type = IType.GEOMETRY,
			category = { IOperatorCategory.GRAPH },
			concept = {})
	@doc (
			value = "creates a graph from a list of cells (operand). An edge is created between neighbors.",
			returns = "A graph whose vertices have the input container's content type and whose edges are agents of the supplied edge species.",
			see = { "as_intersection_graph", "as_edge_graph" })
	@no_test
	public static IGraph gridCellsToGraph(final IScope scope, final IContainer vertices, final ISpecies edgeSpecies) {
		final IType edgeType = scope.getType(edgeSpecies.getName());
		final IGraph createdGraph = new GamaSpatialGraph(vertices, false, false, false, new GridNeighborsRelation(),
				edgeSpecies, scope, vertices.getGamlType().getContentType(), edgeType);

		for (final Object e : createdGraph.edgeSet()) { createdGraph.setEdgeWeight(e, ((IShape) e).getPerimeter()); }

		return createdGraph;
	}

	/**
	 * Use cache for shortest paths.
	 *
	 * @param g
	 *            the g
	 * @param useCache
	 *            the use cache
	 * @return the i graph
	 */
	@no_fuzz_test ("acts on the outside world (files, network, clipboard, user interface, shell...)")
	@operator (
			value = "use_cache",
			category = { IOperatorCategory.GRAPH, IOperatorCategory.PATH },
			concept = { IConcept.GRAPH, IConcept.SHORTEST_PATH })
	@doc (
			value = "if the second operand is true, the operand graph will store in a cache all the previously computed shortest path (the cache be cleared if the graph is modified).",
			returns = "The same graph, with its vertex and edge types unchanged.",
			comment = "WARNING / side effect: this operator modifies the operand and does not create a new graph.",
			see = { "path_between" })
	@no_test
	public static IGraph useCacheForShortestPaths(final IGraph g, final boolean useCache) {
		g.getPathComputer().setSaveComputedShortestPaths(useCache);
		return g;
	}

	/**
	 * As directed graph.
	 *
	 * @param g
	 *            the g
	 * @return the i graph
	 */
	@operator (
			value = "directed",
			content_type = ITypeProvider.CONTENT_TYPE_AT_INDEX + 1,
			index_type = ITypeProvider.KEY_TYPE_AT_INDEX + 1,
			category = { IOperatorCategory.GRAPH },
			concept = { IConcept.GRAPH })
	@doc (
			value = "the operand graph becomes a directed graph.",
			returns = "The same graph, with its vertex and edge types unchanged.",
			comment = "WARNING / side effect: this operator modifies the operand and does not create a new graph.",
			see = { "undirected" })
	@no_test
	public static IGraph asDirectedGraph(final IGraph g) {
		g.getPathComputer().incVersion();
		return GamaGraphFactory.asDirectedGraph(g);
	}

	/**
	 * As undirected graph.
	 *
	 * @param g
	 *            the g
	 * @return the i graph
	 */
	@operator (
			value = "undirected",
			content_type = ITypeProvider.CONTENT_TYPE_AT_INDEX + 1,
			index_type = ITypeProvider.KEY_TYPE_AT_INDEX + 1,
			category = { IOperatorCategory.GRAPH },
			concept = { IConcept.GRAPH, IConcept.SHORTEST_PATH })
	@doc (
			value = "the operand graph becomes an undirected graph.",
			returns = "The same graph, with its vertex and edge types unchanged.",
			comment = "WARNING / side effect: this operator modifies the operand and does not create a new graph.",
			see = { "directed" })
	@no_test
	public static IGraph asUndirectedGraph(final IGraph g) {
		g.getPathComputer().incVersion();
		return GamaGraphFactory.asUndirectedGraph(g);
	}

	/**
	 * With weights.
	 *
	 * @param scope
	 *            the scope
	 * @param graph
	 *            the graph
	 * @param weights
	 *            the weights
	 * @return the i graph
	 */
	@operator (
			value = "with_weights",
			content_type = ITypeProvider.CONTENT_TYPE_AT_INDEX + 1,
			index_type = ITypeProvider.KEY_TYPE_AT_INDEX + 1,
			category = { IOperatorCategory.GRAPH },
			concept = { IConcept.GRAPH, IConcept.GRAPH_WEIGHT })
	@doc (
			value = "returns the graph (left-hand operand) with weight given in the map (right-hand operand).",
			masterDoc = true,
			returns = "The same graph, with its vertex and edge types unchanged.",
			comment = "WARNING / side effect: this operator modifies the operand and does not create a new graph. Routing caches are invalidated when weights change.",
			usages = @usage (
					value = "if the left-hand operand is a map, the map should contains pairs such as: vertex/edge::double",
					examples = @example (
							value = "graph_from_edges (list(ant) as_map each::one_of (list(ant))) with_weights (list(ant) as_map each::each.food)",
							isExecutable = false)))
	@no_test
	public static IGraph withWeights(final IScope scope, final IGraph graph, final IMap weights) {
		graph.setWeights(weights);
		if (!(graph instanceof GamaGraph)) {
			graph.getPathComputer().incVersion();
			graph.getPathComputer().reInitPathFinder();
		}
		return graph;
	}

	/**
	 * With weights.
	 *
	 * @param scope
	 *            the scope
	 * @param graph
	 *            the graph
	 * @param weights
	 *            the weights
	 * @return the i graph
	 */
	@operator (
			value = "with_weights",
			content_type = ITypeProvider.CONTENT_TYPE_AT_INDEX + 1,
			index_type = ITypeProvider.KEY_TYPE_AT_INDEX + 1,
			category = { IOperatorCategory.GRAPH },
			concept = {})
	@doc (
			returns = "The same graph, with its vertex and edge types unchanged.",
			usages = @usage ("if the right-hand operand is a list, assigns the n elements of the list to the n first edges. "
					+ "Note that the ordering of edges may change overtime, which can create some problems..."))
	@no_test
	public static IGraph withWeights(final IScope scope, final IGraph graph, final IList weights) {
		if (graph instanceof GamaGraph gamaGraph) {
			gamaGraph.setEdgeWeights(scope, weights);
			return graph;
		}
		// Simply a list of double... and, by default, for edges.However, the
		// ordering of edges may
		// change overtime, which can create a problem somewhere...
		final IList edges = graph.getEdges();
		final int n = edges.size();
		if (n != weights.size()) return graph;
		int i = 0;
		for (final Object edge : edges) { graph.setEdgeWeight(edge, Cast.asFloat(scope, weights.get(i++))); }
		graph.getPathComputer().incVersion();
		graph.getPathComputer().reInitPathFinder();
		return graph;
	}

	/**
	 * Sets the K shortest path algorithm.
	 *
	 * @param scope
	 *            the scope
	 * @param graph
	 *            the graph
	 * @param shortestpathAlgo
	 *            the shortestpath algo
	 * @return the i graph
	 */
	@operator (
			value = "with_k_shortest_path_algorithm",
			content_type = ITypeProvider.CONTENT_TYPE_AT_INDEX + 1,
			index_type = ITypeProvider.KEY_TYPE_AT_INDEX + 1,
			category = { IOperatorCategory.GRAPH },
			concept = { IConcept.GRAPH, IConcept.SHORTEST_PATH, IConcept.GRAPH_WEIGHT, IConcept.OPTIMIZATION,
					IConcept.ALGORITHM })
	@doc (
			value = "changes the K shortest paths computation algorithm of the given graph",
			returns = "The same graph, with its vertex and edge types unchanged.",
			comment = "the right-hand operand can be #Yen and #Bhandari to use the associated algorithm. ",
			examples = @example (
					value = "the_graph <- the_graph with_k_shortest_path_algorithm #Yen;",
					isExecutable = false))
	@no_test
	public static IGraph setKShortestPathAlgorithm(final IScope scope, final IGraph graph,
			final String shortestpathAlgo) {
		final List<String> existingAlgo = Arrays.asList(IPathComputer.KShortestPathAlgorithmEnum.values()).stream()
				.map(IPathComputer.KShortestPathAlgorithmEnum::toString).toList();
		if (!existingAlgo.contains(shortestpathAlgo)) throw GamaRuntimeException.error("The K shortest paths algorithm "
				+ shortestpathAlgo + " does not exist. Possible K shortest paths algorithms: " + existingAlgo, scope);
		graph.getPathComputer().setKShortestPathAlgorithm(shortestpathAlgo);
		return graph;
	}

	/**
	 * Sets the shortest path algorithm.
	 *
	 * @param scope
	 *            the scope
	 * @param graph
	 *            the graph
	 * @param shortestpathAlgo
	 *            the shortestpath algo
	 * @return the i graph
	 */
	@operator (
			value = "with_shortest_path_algorithm",
			content_type = ITypeProvider.CONTENT_TYPE_AT_INDEX + 1,
			index_type = ITypeProvider.KEY_TYPE_AT_INDEX + 1,
			category = { IOperatorCategory.GRAPH },
			concept = { IConcept.GRAPH, IConcept.SHORTEST_PATH, IConcept.GRAPH_WEIGHT, IConcept.OPTIMIZATION,
					IConcept.ALGORITHM })
	@doc (
			value = "changes the shortest path computation algorithm of the given graph",
			returns = "The same graph, with its vertex and edge types unchanged.",
			comment = "the right-hand operand can be #Djikstra, #BidirectionalDijkstra, #BellmannFord, #FloydWarshall, #Astar, #NBAStar, #NBAStarApprox, #DeltaStepping, #CHBidirectionalDijkstra, #TransitNodeRouting to use the associated algorithm. ",
			examples = @example (
					value = "road_network <- road_network with_shortestpath_algorithm #TransitNodeRouting;",
					isExecutable = false))
	@no_test
	public static IGraph setShortestPathAlgorithm(final IScope scope, final IGraph graph,
			final String shortestpathAlgo) {
		final List<String> existingAlgo = Arrays.asList(IPathComputer.ShortestPathAlgorithmEnum.values()).stream()
				.map(IPathComputer.ShortestPathAlgorithmEnum::toString).toList();
		if (!existingAlgo.contains(shortestpathAlgo)) throw GamaRuntimeException.error("The shortest path algorithm "
				+ shortestpathAlgo + " does not exist. Possible shortest path algorithms: " + existingAlgo, scope);
		graph.getPathComputer().setShortestPathAlgorithm(shortestpathAlgo);
		return graph;
	}

	/**
	 * Adds the node.
	 *
	 * @param g
	 *            the g
	 * @param node
	 *            the node
	 * @return the i graph
	 */
	@operator (
			value = "add_node",
			type = IType.GRAPH,
			content_type = ITypeProvider.CONTENT_TYPE_AT_INDEX + 1,
			index_type = ITypeProvider.KEY_TYPE_AT_INDEX + 1,
			category = { IOperatorCategory.GRAPH },
			concept = { IConcept.GRAPH, IConcept.NODE })
	@doc (
			comment = "WARNING / side effect: this operator modifies the operand and does not create a new graph",
			value = "adds a node in a graph.",
			special_cases = "Raises an error if the graph is nil.",
			returns = "The same graph, with its vertex and edge types unchanged, after adding the node.",
			examples = @example (
					value = "graph add_node node(0)",
					equals = "the graph, to which node(0) has been added",

					isExecutable = false),
			see = { "add_edge", "graph" })
	@test ("""
			graph<geometry, geometry> g <- directed(as_edge_graph([edge({10,5}, {20,3}), edge({10,5}, {30,30}),edge({30,30}, {80,35}),edge({80,35}, {40,60}),edge({80,35}, {10,5})]));\r
			g <- g add_node {10,40} ;\
			 length(g.vertices) = 6""")
	public static IGraph addNode(final IScope scope, final IGraph g, final IShape node) {
		requireGraph(scope, g);
		g.addVertex(node);
		return g;
	}

	/**
	 * Removes the node from.
	 *
	 * @param node
	 *            the node
	 * @param g
	 *            the g
	 * @return the i graph
	 */
	@operator (
			value = "remove_node_from",
			content_type = ITypeProvider.CONTENT_TYPE_AT_INDEX + 1,
			index_type = ITypeProvider.KEY_TYPE_AT_INDEX + 1,
			category = { IOperatorCategory.GRAPH },
			concept = { IConcept.GRAPH, IConcept.NODE })
	@doc (
			comment = "WARNING / side effect: this operator modifies the operand and does not create a new graph. All the edges containing this node are also removed.",
			value = "removes a node from a graph.",
			special_cases = "Raises an error if the graph is nil.",
			returns = "The same graph, with its vertex and edge types unchanged, after removing the node and its incident edges.",
			examples = @example (
					value = "node(0) remove_node_from graphEpidemio",
					equals = "the graph without node(0)",
					isExecutable = false))
	@test ("""
			graph<geometry, geometry> g <- directed(as_edge_graph([edge({10,5}, {20,3}), edge({10,5}, {30,30}),edge({30,30}, {80,35}),edge({80,35}, {40,60}),edge({80,35}, {10,5})]));\r
			g <- geometry({10,5}) remove_node_from g; \
			 length(g.vertices) = 4 and length(g.edges) = 2""")
	public static IGraph removeNodeFrom(final IScope scope, final IShape node, final IGraph g) {
		requireGraph(scope, g);
		g.removeVertex(node);

		return g;
	}

	/**
	 * Rewire graph.
	 *
	 * @param scope
	 *            the scope
	 * @param g
	 *            the g
	 * @param count
	 *            the count
	 * @return the i graph
	 */
	@no_fuzz_test ("never returns or exhausts the memory with extreme values (found by fuzzing)")
	@operator (
			value = "rewire_n",
			content_type = ITypeProvider.CONTENT_TYPE_AT_INDEX + 1,
			index_type = ITypeProvider.KEY_TYPE_AT_INDEX + 1,
			category = { IOperatorCategory.GRAPH },
			concept = { IConcept.GRAPH, IConcept.EDGE })
	@doc (
			comment = "WARNING / side effect: this operator modifies the operand and does not create a new graph. If there are too many edges, all the edges will be rewired.",
			value = "rewires the given count of edges.",
			returns = "The same graph, with its vertex and edge types unchanged, after rewiring edges.",
			examples = { @example (
					value = "graph graphEpidemio <- as_edge_graph([{1,5}::{12,45},{12,45}::{34,56}]);",
					isTestOnly = true),
					@example (
							value = "graphEpidemio rewire_n 10",
							equals = "the graph with 3 edges rewired",
							test = false) })
	public static IGraph rewireGraph(final IScope scope, final IGraph g, final Integer count) {
		GraphAlgorithmsHandmade.rewireGraphCount(scope, g, count);
		g.getPathComputer().incVersion();
		return g;
	}

	/**
	 * Adds the edge.
	 *
	 * @param g
	 *            the g
	 * @param nodes
	 *            the nodes
	 * @return the i graph
	 */
	@operator (
			value = "add_edge",
			type = IType.GRAPH,
			content_type = ITypeProvider.CONTENT_TYPE_AT_INDEX + 1,
			index_type = ITypeProvider.KEY_TYPE_AT_INDEX + 1,
			category = { IOperatorCategory.GRAPH },
			concept = { IConcept.GRAPH, IConcept.EDGE })
	@doc (
			comment = "WARNING / side effect: this operator modifies the operand and does not create a new graph. If the edge already exists, the graph is unchanged",
			value = "add an edge between a source vertex and a target vertex (resp. the left and the right element of the pair operand)",
			special_cases = "Raises an error if the graph or endpoint pair is nil, or if spatial graph endpoints are not geometries or agents.",
			returns = "The same graph, with its vertex and edge types unchanged, after adding the edge.",
			examples = @example (
					value = "graph <- graph add_edge (source::target);",
					isExecutable = false),
			see = { "add_node", "graph" })
	@test ("""
			graph<geometry, geometry> g <- directed(as_edge_graph([edge({10,5}, {20,3}), edge({10,5}, {30,30}),edge({30,30}, {80,35}),edge({80,35}, {40,60}),edge({80,35}, {10,5})]));\r
			g <- g add_edge ({40,60}::{50,50}); \
			 length(g.edges) = 6""")
	public static IGraph addEdge(final IScope scope, final IGraph g, final IPair nodes) {
		requireGraph(scope, g);
		if (nodes == null) throw GamaRuntimeException.error("The endpoint pair must not be nil", scope);
		validateEndpoints(scope, g, nodes.key(), nodes.value());
		g.addEdge(nodes.key(), nodes.value());
		g.getPathComputer().incVersion();
		return g;
	}

	/**
	 * Path between.
	 *
	 * @param scope
	 *            the scope
	 * @param graph
	 *            the graph
	 * @param source
	 *            the source
	 * @param target
	 *            the target
	 * @return the i path
	 * @throws GamaRuntimeException
	 *             the gama runtime exception
	 */
	@operator (
			value = "path_between",
			content_type = ITypeProvider.CONTENT_TYPE_AT_INDEX + 1,
			category = { IOperatorCategory.GRAPH, IOperatorCategory.PATH },
			concept = { IConcept.GRAPH })
	@doc (
			value = "The shortest path between a list of two objects in a graph",
			masterDoc = true,
			examples = { @example (
					value = "path_between (my_graph, ag1, ag2)",
					equals = "A path between ag1 and ag2",
					isExecutable = false) },
			special_cases = {
					"Raises an error if the graph is nil or if spatial graph endpoints are not geometries or agents.",
					"On spatial graphs, endpoints outside the vertex set attach to the nearest edges. If several edges are equally close, the least-weight reachable path among these attachments is returned; farther edges are not tried.",
					"For moving agents, a valid current_edge remains the source attachment, with eligible reverse edges considered on directed graphs.",
					"Returns nil if no path exists between the two nodes (e.g. the graph is disconnected and source/target belong to different components).",
					"On non-spatial graphs, returns nil if either the source or the target node is not present in the graph.",
					"On an empty graph (no vertices, no edges), always returns nil." })
	@test ("graph<geometry, geometry> g <- directed(as_edge_graph([edge({10,5}, {20,3}), edge({10,5}, {30,30}),edge({30,30}, {80,35}),edge({80,35}, {40,60}),edge({80,35}, {10,5})]));\r\n"
			+ " length((path_between (g, {10,5}, {50,50}))) = 1 ")
	public static IPath path_between(final IScope scope, final IGraph graph, final Object source, final Object target)
			throws GamaRuntimeException {
		validateEndpoints(scope, graph, source, target);
		if (graph instanceof GamaSpatialGraph)
			return GamaTopologyFactory.createFrom(scope, graph).pathBetween(scope, (IShape) source, (IShape) target);
		if (!graph.containsVertex(source) || !graph.containsVertex(target)) return null;
		return graph.getPathComputer().computeShortestPathBetween(scope, source, target);
	}

	/**
	 * Kpaths between.
	 *
	 * @param scope
	 *            the scope
	 * @param graph
	 *            the graph
	 * @param sourTarg
	 *            the sour targ
	 * @param k
	 *            the k
	 * @return the i list
	 * @throws GamaRuntimeException
	 *             the gama runtime exception
	 */
	@operator (
			value = "paths_between",
			type = IType.LIST,
			content_type = IType.PATH,
			category = { IOperatorCategory.GRAPH, IOperatorCategory.PATH },
			concept = { IConcept.GRAPH })
	@doc (
			value = "The K shortest paths between two vertices in a graph, including non-spatial vertices such as strings or integers.",
			special_cases = {
					"Raises an error if the graph or endpoint pair is nil, or if spatial graph endpoints are not geometries or agents.",
					"Returns an empty list if either endpoint is absent from a non-spatial graph." },
			examples = { @example (
					value = "paths_between(my_graph, ag1:: ag2, 2)",
					equals = "the 2 shortest paths (ordered by length) between ag1 and ag2",
					isExecutable = false) })
	@tests ({
			@test ("""
			graph<geometry, geometry> g <- directed(as_edge_graph([
										edge({10,5}, {20,3}),
										edge({10,5}, {30,30}),
										edge({30,30}, {80,35}),
										edge({80,35}, {40,60}),
										edge({80,35}, {10,5}),
										edge({10,5}, {80,35}),
										edge({30,30}, {85,25}),
										edge({85,35}, {80,35})
										]));
			   length((paths_between(g, {10,5}:: {80,35}, 2))) = 2

			"""),
			@test ("graph square_graph <- as_edge_graph([line([{0, 0}, {10, 0}]), line([{10, 0}, {10, 10}]), line([{0, 0}, {0, 10}]), line([{0, 10}, {10, 10}])]); list<path> two_ways <- paths_between(square_graph, {0, 0}::{10, 10}, 2); length(two_ways) = 2"),
			@test ("graph square_graph2 <- as_edge_graph([line([{0, 0}, {10, 0}]), line([{10, 0}, {10, 10}]), line([{0, 0}, {0, 10}]), line([{0, 10}, {10, 10}])]); list<path> two_ways2 <- paths_between(square_graph2, {0, 0}::{10, 10}, 2); two_ways2 all_match (length(each.edges) = 2)")
	})
	public static IList<IPath> kPathsBetween(final IScope scope, final IGraph graph, final IPair sourTarg,
			final int k) throws GamaRuntimeException {
		requireGraph(scope, graph);
		if (sourTarg == null) throw GamaRuntimeException.error("The endpoint pair must not be nil", scope);
		validateEndpoints(scope, graph, sourTarg.key(), sourTarg.value());
		if (graph instanceof GamaSpatialGraph)
			return GamaTopologyFactory.castToTopology(scope, graph, false).kPathsBetween(scope, (IShape) sourTarg.key(),
					(IShape) sourTarg.value(), k);
		if (!graph.containsVertex(sourTarg.key()) || !graph.containsVertex(sourTarg.value()))
			return GamaListFactory.create(Types.PATH);
		return graph.getPathComputer().computeKShortestPathsBetween(scope, sourTarg.key(), sourTarg.value(), k);
	}

	/**
	 * Max flow between.
	 *
	 * @param scope
	 *            the scope
	 * @param graph
	 *            the graph
	 * @param source
	 *            the source
	 * @param sink
	 *            the sink
	 * @return the i map
	 * @throws GamaRuntimeException
	 *             the gama runtime exception
	 */
	@operator (
			value = "max_flow_between",
			type = IType.LIST,
			content_type = ITypeProvider.CONTENT_TYPE_AT_INDEX + 1,
			category = { IOperatorCategory.GRAPH, IOperatorCategory.PATH },
			concept = { IConcept.GRAPH })
	@doc (
			value = "The max flow (map<edge,flow> in a graph between the source and the sink using Edmonds-Karp algorithm",
			examples = { @example (
					value = "max_flow_between(my_graph, vertice1, vertice2)",
					isExecutable = false) })
	@no_test
	public static IMap<Object, Double> maxFlowBetween(final IScope scope, final IGraph graph, final Object source,
			final Object sink) throws GamaRuntimeException {
		final EdmondsKarpMFImpl ek = new EdmondsKarpMFImpl(graph);
		final MaximumFlow<IShape> mf = ek.getMaximumFlow(source, sink);
		final IMap<Object, Double> result = GamaMapFactory.create();
		result.putAll(mf.getFlowMap());
		return result;
	}

	/**
	 * As path.
	 *
	 * @param scope
	 *            the scope
	 * @param edgesNodes
	 *            the edges nodes
	 * @param graph
	 *            the graph
	 * @return the i path
	 * @throws GamaRuntimeException
	 *             the gama runtime exception
	 */
	@operator (
			value = "as_path",
			type = IType.PATH,
			content_type = ITypeProvider.CONTENT_TYPE_AT_INDEX + 1,
			category = { IOperatorCategory.GRAPH, IOperatorCategory.PATH },
			concept = { IConcept.GRAPH, IConcept.CAST })
	@doc (
			value = "create a graph path from the list of shape",
			examples = { @example (
					value = "[road1,road2,road3] as_path my_graph",
					equals = "a path road1->road2->road3 of my_graph",
					isExecutable = false) })
	@no_test
	public static IPath as_path(final IScope scope, final IList<IShape> edgesNodes, final IGraph graph)
			throws GamaRuntimeException {
		final IPath path = GamaPathFactory.castToPath(scope, edgesNodes, null, false);
		path.setGraph(graph);
		return path;
	}

	/**
	 * Prim shortest path file.
	 *
	 * @param scope
	 *            the scope
	 * @param graph
	 *            the graph
	 * @param matrix
	 *            the matrix
	 * @return the i graph
	 * @throws GamaRuntimeException
	 *             the gama runtime exception
	 */
	@no_fuzz_test ("acts on the outside world (files, network, clipboard, user interface, shell...)")
	@operator (
			value = "load_shortest_paths",
			content_type = ITypeProvider.CONTENT_TYPE_AT_INDEX + 1,
			index_type = ITypeProvider.KEY_TYPE_AT_INDEX + 1,
			category = { IOperatorCategory.GRAPH, IOperatorCategory.PATH },
			concept = { IConcept.GRAPH, IConcept.SHORTEST_PATH })
	@doc (
			value = "put in the graph cache the computed shortest paths contained in the matrix (rows: source, columns: target)",
			returns = "The same graph, with its vertex and edge types unchanged.",
			examples = { @example (
					value = "load_shortest_paths(shortest_paths_matrix)",
					equals = "return my_graph with all the shortest paths computed",
					isExecutable = false) })
	@no_test
	public static IGraph primShortestPathFile(final IScope scope, final IGraph graph, final IMatrix matrix)
			throws GamaRuntimeException {
		if (graph == null) throw GamaRuntimeException
				.error("In the load_shortest_paths operator, the graph should not be null!", scope);
		graph.getPathComputer().loadShortestPaths(scope, matrix);
		return graph;
	}

	/**
	 * Prim all pair shortest paths.
	 *
	 * @param scope
	 *            the scope
	 * @param graph
	 *            the graph
	 * @return the gama int matrix
	 * @throws GamaRuntimeException
	 *             the gama runtime exception
	 */
	@operator (
			value = "all_pairs_shortest_path",
			type = IType.MATRIX,
			content_type = IType.INT,
			category = { IOperatorCategory.GRAPH, IOperatorCategory.PATH },
			concept = { IConcept.GRAPH, IConcept.SHORTEST_PATH })
	@doc (
			value = "returns the successor matrix of shortest paths between all node pairs (rows: source, columns: target): a cell (i,j) will thus contains the next node in the shortest path between i and j.",
			examples = { @example (
					value = "all_pairs_shortest_paths(my_graph)",
					equals = "shortest_paths_matrix will contain all pairs of shortest paths",
					isExecutable = false) })
	@no_test
	public static IMatrix primAllPairShortestPaths(final IScope scope, final IGraph graph) throws GamaRuntimeException {
		if (graph == null) throw GamaRuntimeException
				.error("In the all_pairs_shortest_paths operator, the graph should not be null!", scope);
		return graph.getPathComputer().saveShortestPaths(scope);
	}

	/**
	 * Layout force.
	 *
	 * @param scope
	 *            the scope
	 * @param graph
	 *            the graph
	 * @param bounds
	 *            the bounds
	 * @param coeffForce
	 *            the coeff force
	 * @param coolingRate
	 *            the cooling rate
	 * @param maxIteration
	 *            the max iteration
	 * @param criterion
	 *            the criterion
	 * @return the i graph
	 */
	@no_fuzz_test ("never returns or exhausts the memory with extreme values (found by fuzzing)")
	@operator (
			value = "layout_force",
			content_type = ITypeProvider.CONTENT_TYPE_AT_INDEX + 1,
			index_type = ITypeProvider.KEY_TYPE_AT_INDEX + 1,

			category = { IOperatorCategory.GRAPH },
			concept = { IConcept.GRAPH })
	@doc (
			value = "layouts a GAMA graph using Force model (in a given spatial  bound and given coeff_force, cooling_rate, max_iteration, and equilibirum criterion parameters). ",
			masterDoc = true,
			returns = "The same graph, with its vertex and edge types unchanged; vertex locations are updated by the layout.",
			special_cases = """
					usage: layoutForce(graph, bounds, coeff_force, cooling_rate, max_iteration, equilibirum criterion). graph is the graph to which \
					applied the layout;  bounds is the shape (geometry) in which the graph should be located; coeff_force is the coefficien use to compute the force, typical value is 0.4; \
					cooling rate is the decreasing coefficient of the temperature, typical value is 0.01;  max_iteration is the maximal number of iterations; equilibirum criterion is the maximal\
					distance of displacement for a vertice to be considered as in equilibrium""")
	@no_test
	public static IGraph layoutForce(final IScope scope, final IGraph graph, final IShape bounds,
			final double coeffForce, final double coolingRate, final int maxIteration, final double criterion) {
		final LayoutForceDirected sim =
				new LayoutForceDirected(graph, bounds, coeffForce, coolingRate, maxIteration, true, criterion);
		sim.startSimulation(scope);
		return graph;
	}

	/**
	 * Layout force FR.
	 *
	 * @param scope
	 *            the scope
	 * @param graph
	 *            the graph
	 * @param bounds
	 *            the bounds
	 * @param normalization_factor
	 *            the normalization factor
	 * @param maxIteration
	 *            the max iteration
	 * @return the i graph
	 */
	@no_fuzz_test ("never returns or exhausts the memory with extreme values (found by fuzzing)")
	@operator (
			value = "layout_force_FR",
			content_type = ITypeProvider.CONTENT_TYPE_AT_INDEX + 1,
			index_type = ITypeProvider.KEY_TYPE_AT_INDEX + 1,

			category = { IOperatorCategory.GRAPH },
			concept = { IConcept.GRAPH })
	@doc (
			value = "layouts a GAMA graph using Fruchterman and Reingold Force-Directed Placement Algorithm (in a given spatial bound, normalization factor and max_iteration parameters). ",
			masterDoc = true,
			returns = "The same graph, with its vertex and edge types unchanged; vertex locations are updated by the layout.",
			special_cases = """
					usage: layoutForce(graph, bounds, normalization_factor, max_iteration, equilibirum criterion). graph is the graph to which \
					applied the layout;  bounds is the shape (geometry) in which the graph should be located; normalization_factor is the normalization factor for the optimal distance, typical value is 1.0; \
					  max_iteration is the maximal number of iterations""")
	@no_test
	public static IGraph layoutForceFR(final IScope scope, final IGraph graph, final IShape bounds,
			final double normalization_factor, final int maxIteration) {
		final FRLayoutAlgorithm2D sim = new FRLayoutAlgorithm2D(maxIteration, normalization_factor,
				scope.getSimulation().getRandomGenerator().getGenerator());
		LayoutModel2D model = toModel(graph, bounds);
		sim.layout(graph, model);
		return update_loc(graph, model);
	}

	/**
	 * Indexed FR layout.
	 *
	 * @param scope
	 *            the scope
	 * @param graph
	 *            the graph
	 * @param bounds
	 *            the bounds
	 * @param theta
	 *            the theta
	 * @param normalizationFactor
	 *            the normalization factor
	 * @param maxIteration
	 *            the max iteration
	 * @return the i graph
	 */
	@operator (
			value = "layout_force_FR_indexed",
			content_type = ITypeProvider.CONTENT_TYPE_AT_INDEX + 1,
			index_type = ITypeProvider.KEY_TYPE_AT_INDEX + 1,

			category = { IOperatorCategory.GRAPH },
			concept = { IConcept.GRAPH })
	@doc (
			value = "layouts a GAMA graph using Fruchterman and Reingold Force-Directed Placement Algorithm with The Barnes-Hut indexing technique(in a given spatial bound, theta, normalization factor and max_iteration parameters). ",
			masterDoc = true,
			returns = "The same graph, with its vertex and edge types unchanged; vertex locations are updated by the layout.",
			special_cases = """
					usage: layoutForce(graph, bounds, normalization_factor, max_iteration, equilibirum criterion). graph is the graph to which \
					applied the layout;  bounds is the shape (geometry) in which the graph should be located; theta value for approximation using the Barnes-Hut technique, typical value is 0.5; normalization_factor is the normalization factor for the optimal distance, typical value is 1.0; \
					  max_iteration is the maximal number of iterations""")
	@no_test
	public static IGraph indexedFRLayout(final IScope scope, final IGraph graph, final IShape bounds,
			final double theta, final double normalizationFactor, final int maxIteration) throws GamaRuntimeException {
		if (theta < 0d || theta > 1d)
			throw GamaRuntimeException.error("Theta parameter should be between 0 and 1 (included)", scope);

		final IndexedFRLayoutAlgorithm2D sim = new IndexedFRLayoutAlgorithm2D(maxIteration, theta, normalizationFactor,
				scope.getSimulation().getRandomGenerator().getGenerator());
		LayoutModel2D model = toModel(graph, bounds);
		sim.layout(graph, model);
		return update_loc(graph, model);
	}

	/**
	 * Update loc.
	 *
	 * @param graph
	 *            the graph
	 * @param model
	 *            the model
	 * @return the i graph
	 */
	static IGraph update_loc(final IGraph graph, final LayoutModel2D model) {
		for (Object s : graph.vertexSet()) {
			if (s instanceof IShape) {
				Point2D pt = model.get(s);
				((IShape) s).setLocation(GamaPointFactory.create(pt.getX(), pt.getY()));
			}
		}
		return graph;
	}

	/**
	 * To model.
	 *
	 * @param graph
	 *            the graph
	 * @param bounds
	 *            the bounds
	 * @return the layout model 2 D
	 */
	static LayoutModel2D toModel(final IGraph graph, final IShape bounds) {
		IEnvelope env = bounds.getEnvelope();
		LayoutModel2D model =
				new MapLayoutModel2D<>(new Box2D(env.getMinY(), env.getMinY(), env.getWidth(), env.getHeight()));
		for (Object s : graph.vertexSet()) {
			if (s instanceof IShape) {
				model.put(s, new Point2D(((IShape) s).getLocation().getX(), ((IShape) s).getLocation().getY()));
			}
		}
		return model;
	}

	/**
	 * Layout force.
	 *
	 * @param scope
	 *            the scope
	 * @param graph
	 *            the graph
	 * @param bounds
	 *            the bounds
	 * @param coeffForce
	 *            the coeff force
	 * @param coolingRate
	 *            the cooling rate
	 * @param maxIteration
	 *            the max iteration
	 * @return the i graph
	 */
	@no_fuzz_test ("never returns or exhausts the memory with extreme values (found by fuzzing)")
	@operator (
			value = "layout_force",
			content_type = ITypeProvider.CONTENT_TYPE_AT_INDEX + 1,
			index_type = ITypeProvider.KEY_TYPE_AT_INDEX + 1,

			category = { IOperatorCategory.GRAPH },
			concept = { IConcept.GRAPH })
	@doc (
			value = "layouts a GAMA graph using Force model (in a given spatial  bound and given coeff_force, cooling_rate, and max_iteration parameters).",
			returns = "The same graph, with its vertex and edge types unchanged; vertex locations are updated by the layout.",
			special_cases = """
					usage: layoutForce(graph, bounds, coeff_force, cooling_rate, max_iteration). graph is the graph to which \
					applied the layout;  bounds is the shape (geometry) in which the graph should be located; coeff_force is the coefficient used to compute the force, typical value is 0.4; \
					cooling rate is the decreasing coefficient of the temperature, typical value is 0.01;  max_iteration is the maximal number of iterations\
					distance of displacement for a vertice to be considered as in equilibrium""")
	@no_test
	public static IGraph layoutForce(final IScope scope, final IGraph graph, final IShape bounds,
			final double coeffForce, final double coolingRate, final int maxIteration) {
		final LayoutForceDirected sim =
				new LayoutForceDirected(graph, bounds, coeffForce, coolingRate, maxIteration, false, 0);
		sim.startSimulation(scope);
		return graph;
	}

	/**
	 * Layout circle.
	 *
	 * @param scope
	 *            the scope
	 * @param graph
	 *            the graph
	 * @param bounds
	 *            the bounds
	 * @param shuffle
	 *            the shuffle
	 * @return the i graph
	 */
	@operator (
			value = "layout_circle",
			content_type = ITypeProvider.CONTENT_TYPE_AT_INDEX + 1,
			index_type = ITypeProvider.KEY_TYPE_AT_INDEX + 1,
			category = { IOperatorCategory.GRAPH },
			concept = { IConcept.GRAPH })
	@doc (
			value = "layouts a Gama graph on a circle with equidistance between nodes. For now there is no optimization on node ordering.",
			returns = "The same graph, with its vertex and edge types unchanged; vertex locations are updated by the layout.",
			special_cases = "Usage: layoutCircle(graph, bound, shuffle) => graph : the graph to layout, bound : the geometry to display the graph within, "
					+ "shuffle : if true shuffle the nodes, then render same ordering",
			examples = { @example (
					value = "layout_circle(graph, world.shape, false);",
					isExecutable = false) })
	@no_test
	public static IGraph layoutCircle(final IScope scope, final IGraph graph, final IShape bounds,
			final boolean shuffle) {
		final LayoutCircle layouter = new LayoutCircle(graph, bounds);
		layouter.applyLayout(scope, shuffle);
		return graph;
	}

	/**
	 * Layout grid.
	 *
	 * @param scope
	 *            the scope
	 * @param graph
	 *            the graph
	 * @param bounds
	 *            the bounds
	 * @param coeffSq
	 *            the coeff sq
	 * @return the i graph
	 */
	@no_fuzz_test ("never returns or exhausts the memory with extreme values (found by fuzzing)")
	@operator (
			value = "layout_grid",
			content_type = ITypeProvider.CONTENT_TYPE_AT_INDEX + 1,
			index_type = ITypeProvider.KEY_TYPE_AT_INDEX + 1,
			category = { IOperatorCategory.GRAPH },
			concept = { IConcept.GRAPH })
	@doc (
			value = """
					layouts a Gama graph based on a grid latice. usage: layoutForce(graph, bounds, coeff_nb_cells). graph is the graph to which\
						the layout is applied;  bounds is the shape (geometry) in which the graph should be located; coeff_nb_cells\
					the coefficient for the number of cells to locate the vertices (nb of places = coeff_nb_cells * nb of vertices).\s""",
			returns = "The same graph, with its vertex and edge types unchanged; vertex locations are updated by the layout.",
			examples = { @example (
					value = "layout_grid(graph, world.shape);",
					isExecutable = false) })
	@no_test
	public static IGraph layoutGrid(final IScope scope, final IGraph graph, final IShape bounds, final double coeffSq) {
		final LayoutGrid layouter = new LayoutGrid(graph, bounds, Math.max(1.0, coeffSq));
		layouter.applyLayout(scope);
		return graph;
	}

	/**
	 * Adjacency matrix.
	 *
	 * @param scope
	 *            the scope
	 * @param graph
	 *            the graph
	 * @return the gama float matrix
	 */
	@operator (
			value = "adjacency",
			category = { IOperatorCategory.GRAPH },
			concept = {})
	@doc (
			value = "adjacency matrix of the given graph.")
	@no_test
	public static IMatrix adjacencyMatrix(final IScope scope, final IGraph graph) {
		return graph.toMatrix(scope);
	}

	/**
	 * Strahler number.
	 *
	 * @param scope
	 *            the scope
	 * @param graph
	 *            the graph
	 * @return the i map
	 */
	@operator (
			value = "strahler",
			content_type = ITypeProvider.CONTENT_TYPE_AT_INDEX + 1,
			category = { IOperatorCategory.GRAPH, IConcept.EDGE })
	@doc (
			value = "retur for each edge, its strahler number")
	@no_test
	public static IMap strahlerNumber(final IScope scope, final IGraph graph) {
		final IMap<Object, Integer> results = GamaMapFactory.create(Types.NO_TYPE, Types.INT);
		if (graph == null || graph.isEmpty(scope)) return results;

		IGraph g = graph.getConnected() ? asDirectedGraph(graph)
				: asDirectedGraph(reduceToMainconnectedComponentOf(scope, graph));
		if (g.hasCycle()) throw GamaRuntimeException
				.error("Strahler number can only be computed for Tree (connected graph with no cycle)!", scope);

		List currentEdges = StreamEx.of(g.getEdges()).filter(a -> g.outDegreeOf(g.getEdgeTarget(a)) == 0).toList();
		while (!currentEdges.isEmpty()) {
			final List newList = new ArrayList<>();
			for (final Object e : currentEdges) {
				final List previousEdges = inEdgesOf(scope, g, g.getEdgeSource(e));
				final List nextEdges = outEdgesOf(scope, g, g.getEdgeTarget(e));
				if (nextEdges.isEmpty()) {
					results.put(e, 1);
					newList.addAll(previousEdges);
				} else {
					final boolean notCompleted = nextEdges.stream().anyMatch(a -> !results.containsKey(a));
					if (notCompleted) {
						newList.add(e);
					} else {
						final List<Integer> vals = StreamEx.of(nextEdges).map(a -> results.get(a)).toList();
						final Integer maxVal = Collections.max(vals);
						final int nbIt = Collections.frequency(vals, maxVal);
						if (nbIt > 1) {
							results.put(e, maxVal + 1);
						} else {
							results.put(e, maxVal);
						}
						newList.addAll(previousEdges);
					}
				}
			}
			currentEdges = newList;
		}
		return results;
	}

	/**
	 * Edge.
	 *
	 * @param source
	 *            the source
	 * @param target
	 *            the target
	 * @param weight
	 *            the weight
	 * @return the object
	 */
	@operator (
			value = "edge",
			type = IType.NONE, // ITypeProvider.TYPE_AT_INDEX + 1, // FIXME This is false
			category = { IOperatorCategory.GRAPH })
	@doc (
			value = "Allows to create a wrapper (of type unknown) that wraps two objects and indicates they should be considered as the source and the target of a new edge of a graph. The third (omissible) parameter indicates which weight this edge should have in the graph",
			masterDoc = true,
			comment = "Useful only in graph-related operations (addition, removal of edges, creation of graphs)")
	@no_test
	public static Object edge(final Object source, final Object target, final Double weight) {
		return edge(source, target, null, weight);
	}

	/**
	 * Edge.
	 *
	 * @param source
	 *            the source
	 * @param target
	 *            the target
	 * @param weight
	 *            the weight
	 * @return the object
	 */
	@operator (
			value = "edge",
			type = IType.NONE, // ITypeProvider.TYPE_AT_INDEX + 1, // FIXME This is
			// false
			category = { IOperatorCategory.GRAPH })
	@doc (
			value = "Allows to create a wrapper (of type unknown) that wraps two objects and indicates they should be considered as the source and the target of a new edge of a graph. The third parameter indicates which weight this edge should have in the graph")
	@no_test
	public static Object edge(final Object source, final Object target, final Integer weight) {
		return edge(source, target, null, weight);
	}

	/**
	 * Edge.
	 *
	 * @param pair
	 *            the pair
	 * @param object
	 *            the object
	 * @param weight
	 *            the weight
	 * @return the object
	 */
	@operator (
			value = "edge",
			type = ITypeProvider.TYPE_AT_INDEX + 2,
			category = { IOperatorCategory.GRAPH })
	@doc (
			value = "Allows to create a wrapper (of type unknown) that wraps a pair of objects and a third and indicates  they should respectively be considered as the source (key of the pair), the target (value of the pair) and the actual object representing an edge of a graph. The third parameter indicates which weight this edge should have in the graph")
	@no_test
	public static Object edge(final IPair pair, final Object object, final Double weight) {
		return edge(pair.key(), pair.value(), object, weight);
	}

	/**
	 * Edge.
	 *
	 * @param pair
	 *            the pair
	 * @param object
	 *            the object
	 * @param weight
	 *            the weight
	 * @return the object
	 */
	@operator (
			value = "edge",
			type = ITypeProvider.TYPE_AT_INDEX + 2,
			category = { IOperatorCategory.GRAPH })
	@doc (
			value = "Allows to create a wrapper (of type unknown) that wraps a pair of objects and a third and indicates  they should respectively be considered as the source (key of the pair), the target (value of the pair) and the actual object representing an edge of a graph. The third parameter indicates which weight this edge should have in the graph")
	@no_test
	public static Object edge(final IPair pair, final Object object, final Integer weight) {
		return edge(pair.key(), pair.value(), object, weight);
	}

	/**
	 * Edge.
	 *
	 * @param source
	 *            the source
	 * @param target
	 *            the target
	 * @return the object
	 */
	@operator (
			value = "edge",
			type = IType.NONE, // ITypeProvider.TYPE_AT_INDEX + 1
			category = { IOperatorCategory.GRAPH })
	@doc (
			value = "Allows to create a wrapper (of type unknown) that wraps two objects and indicates they should be considered as the source and the target of a new edge of a graph ")
	@no_test
	public static Object edge(final Object source, final Object target) {
		return edge(source, target, null, (Double) null);
	}

	/**
	 * Edge.
	 *
	 * @param source
	 *            the source
	 * @param target
	 *            the target
	 * @param object
	 *            the object
	 * @return the object
	 */
	@operator (
			value = "edge",
			type = ITypeProvider.TYPE_AT_INDEX + 3,
			category = { IOperatorCategory.GRAPH })
	@doc (
			value = "Allows to create a wrapper (of type unknown) that wraps three objects and indicates they should respectively be considered as the source, the target and the actual object representing an edge of a graph")
	@no_test
	public static Object edge(final Object source, final Object target, final Object object) {
		return edge(source, target, object, (Double) null);
	}

	/**
	 * Edge.
	 *
	 * @param source
	 *            the source
	 * @param target
	 *            the target
	 * @param object
	 *            the object
	 * @param weight
	 *            the weight
	 * @return the object
	 */
	@operator (
			value = "edge",
			type = ITypeProvider.TYPE_AT_INDEX + 3,
			category = { IOperatorCategory.GRAPH })
	@doc (
			value = "Allows to create a wrapper (of type unknown) that wraps two objects and indicates they should be considered as the source and the target of a new edge of a graph. The fourth parameter indicates which weight this edge should have in the graph")
	@no_test
	public static Object edge(final Object source, final Object target, final Object object, final Double weight) {
		return new EdgeToAdd(source, target, object, weight);
	}

	/**
	 * Edge.
	 *
	 * @param source
	 *            the source
	 * @param target
	 *            the target
	 * @param object
	 *            the object
	 * @param weight
	 *            the weight
	 * @return the object
	 */
	@operator (
			value = "edge",
			type = ITypeProvider.TYPE_AT_INDEX + 3,
			category = { IOperatorCategory.GRAPH })
	@doc (
			value = "Allows to create a wrapper (of type unknown) that wraps two objects and indicates they should be considered as the source and the target of a new edge of a graph. The fourth parameter indicates which weight this edge should have in the graph")
	@no_test
	public static Object edge(final Object source, final Object target, final Object object, final Integer weight) {
		return new EdgeToAdd(source, target, object, weight == null ? 0d : weight.doubleValue());
	}

	/**
	 * Edge.
	 *
	 * @param edgeObject
	 *            the edge object
	 * @param weight
	 *            the weight
	 * @return the object
	 */
	@operator (
			value = "edge",
			type = ITypeProvider.TYPE_AT_INDEX + 1,
			category = { IOperatorCategory.GRAPH })
	@doc (
			value = "Allows to create a wrapper (of type unknown) that wraps an actual object and indicates it should be considered as an edge of a graph. The second parameter indicates which weight this edge should have in the graph")
	@no_test
	public static Object edge(final Object edgeObject, final Double weight) {
		return edge(null, null, edgeObject, weight);
	}

	/**
	 * Edge.
	 *
	 * @param edgeObject
	 *            the edge object
	 * @param weight
	 *            the weight
	 * @return the object
	 */
	@operator (
			value = "edge",
			type = ITypeProvider.TYPE_AT_INDEX + 1,
			category = { IOperatorCategory.GRAPH })
	@doc (
			value = "Allows to create a wrapper (of type unknown) that wraps an actual object and indicates it should be considered as an edge of a graph. The second parameter indicates which weight this edge should have in the graph")
	@no_test
	public static Object edge(final Object edgeObject, final Integer weight) {
		return edge(null, null, edgeObject, weight);
	}

	/**
	 * Edge.
	 *
	 * @param pair
	 *            the pair
	 * @param weight
	 *            the weight
	 * @return the object
	 */
	@operator (
			value = "edge",
			type = ITypeProvider.CONTENT_TYPE_AT_INDEX + 1,
			category = { IOperatorCategory.GRAPH })
	@doc (
			value = "Allows to create a wrapper (of type unknown) that wraps a pair of objects and indicates they should be considered as the source and target of an edge. The second parameter indicates which weight this edge should have in the graph")
	@no_test
	public static Object edge(final IPair pair, final Double weight) {
		return edge(pair.key(), pair.value(), null, weight);
	}

	/**
	 * Edge.
	 *
	 * @param pair
	 *            the pair
	 * @param weight
	 *            the weight
	 * @return the object
	 */
	@operator (
			value = "edge",
			type = ITypeProvider.CONTENT_TYPE_AT_INDEX + 1,
			category = { IOperatorCategory.GRAPH })
	@doc (
			value = "Allows to create a wrapper (of type unknown) that wraps a pair of objects and indicates they should be considered as the source and target of an edge. The second parameter indicates which weight this edge should have in the graph")
	@no_test
	public static Object edge(final IPair pair, final Integer weight) {
		return edge(pair.key(), pair.value(), null, weight);
	}

	/**
	 * Edge.
	 *
	 * @param object
	 *            the object
	 * @return the object
	 */
	@operator (
			value = "edge",
			type = ITypeProvider.TYPE_AT_INDEX + 1,
			category = { IOperatorCategory.GRAPH })
	@doc (
			value = "Allows to create a wrapper (of type unknown) that wraps an actual object and indicates it should be considered as an edge of a graph")
	@no_test
	public static Object edge(final Object object) {
		return edge(null, null, object, (Double) null);
	}

	/**
	 * Edge.
	 *
	 * @param pair
	 *            the pair
	 * @return the object
	 */
	@operator (
			value = "edge",
			type = ITypeProvider.CONTENT_TYPE_AT_INDEX + 1,
			category = { IOperatorCategory.GRAPH })
	@doc (
			value = "Allows to create a wrapper (of type unknown) that wraps a pair of objects and indicates they should be considered as the source and target of an edge of a graph")
	@no_test
	public static Object edge(final IPair pair) {
		return edge(pair.key(), pair.value(), null, (Double) null);
	}

	/**
	 * Node.
	 *
	 * @param object
	 *            the object
	 * @param weight
	 *            the weight
	 * @return the object
	 */
	@operator (
			value = "node",
			type = ITypeProvider.TYPE_AT_INDEX + 1,
			category = { IOperatorCategory.GRAPH })
	@doc (
			value = "Allows to create a wrapper (of type unknown) that wraps an actual object and indicates it should be considered as a node of a graph. The second (optional) parameter indicates which weight the node should have in the graph",
			masterDoc = true,
			comment = "Useful only in graph-related operations (addition, removal of nodes, creation of graphs)")
	@no_test
	public static Object node(final Object object, final Double weight) {
		return new NodeToAdd(object, weight);
	}

	/**
	 * Node.
	 *
	 * @param nodeObject
	 *            the node object
	 * @return the object
	 */
	@operator (
			value = "node",
			type = ITypeProvider.TYPE_AT_INDEX + 1,
			category = { IOperatorCategory.GRAPH })
	@doc (
			value = "Allows to create a wrapper (of type unknown) that wraps an actual object and indicates it should be considered as a node of a graph")
	@no_test
	public static Object node(final Object nodeObject) {
		return node(nodeObject, null);
	}

	/**
	 * Nodes.
	 *
	 * @param scope
	 *            the scope
	 * @param nodes
	 *            the nodes
	 * @return the i container
	 */
	@operator (
			value = "nodes",
			type = ITypeProvider.CONTENT_TYPE_AT_INDEX + 1,
			category = { IOperatorCategory.GRAPH })
	@doc (
			value = "Allows to create a wrapper (of type list) that wraps a list of objects and indicates they should be considered as nodes of a graph")
	@no_test
	public static IContainer nodes(final IScope scope, final IContainer nodes) {
		return NodesToAdd.from(scope, nodes);
	}

	/**
	 * Edges.
	 *
	 * @param scope
	 *            the scope
	 * @param nodes
	 *            the nodes
	 * @return the i container
	 */
	@operator (
			value = "edges",
			type = ITypeProvider.CONTENT_TYPE_AT_INDEX + 1,
			category = { IOperatorCategory.GRAPH })
	@doc (
			value = "Allows to create a wrapper (of type list) that wraps a list of objects and indicates they should be considered as edges of a graph")
	@no_test
	public static IContainer edges(final IScope scope, final IContainer nodes) {
		return EdgesToAdd.from(scope, nodes);
	}

	/**
	 * TODO this version of the barabasi albert generator is too simple. Switch to the implementation of another
	 * library.
	 *
	 * @param scope
	 * @param parameters
	 * @return
	 */
	/*
	 * @operator ( value = "generate_barabasi_albert", concept = { IConcept.ALGORITHM })
	 *
	 * @doc ( value = "returns a random scale-free network (following Barabasi-Albert (BA) model).", masterDoc = true,
	 * comment =
	 * "The Barabasi-Albert (BA) model is an algorithm for generating random scale-free networks using a preferential attachment mechanism. "
	 * + "A scale-free network is a network whose degree distribution follows a power law, at least asymptotically." +
	 * "Such networks are widely observed in natural and human-made systems, including the Internet, the world wide web, citation networks, and some social networks. [From Wikipedia article]"
	 * + "The map operand should includes following elements:", // usages = { @usage
	 * ("\"vertices_specy\": the species of vertices"), // @usage ("\"edges_species\": the species of edges"), // @usage
	 * ("\"size\": the graph will contain (size + 1) nodes"), // @usage
	 * ("\"m\": the number of edges added per novel node"), // @usage
	 * ("\"synchronized\": is the graph and the species of vertices and edges synchronized?") }, usages = {
	 *
	 * @usage (value = "\"vertices_specy\": the species of vertices; \"edges_species\": the species of edges ; " +
	 * "\"size\": the graph will contain (size + 1) nodes; " + "\"m\": the number of edges added per novel node; " +
	 * "\"synchronized\": is the graph and the species of vertices and edges synchronized?", examples = { @example (
	 * value = "graph<yourNodeSpecy,yourEdgeSpecy> graphEpidemio <- generate_barabasi_albert(", isExecutable = false),
	 *
	 * @example ( value = "		yourNodeSpecy,", isExecutable = false),
	 *
	 * @example ( value = "		yourEdgeSpecy,", isExecutable = false),
	 *
	 * @example ( value = "		3,", isExecutable = false),
	 *
	 * @example ( value = "		5,", isExecutable = false),
	 *
	 * @example ( value = "		true);", isExecutable = false) })}, see = { "generate_watts_strogatz" })
	 *
	 * @no_test public static IGraph generateGraphstreamBarabasiAlbert(final IScope scope, final ISpecies
	 * vertices_specy, final ISpecies edges_species, final Integer size, final Integer m, final Boolean isSychronized) {
	 *
	 * BarabasiAlbertGraphGenerator gen = new BarabasiAlbertGraphGenerator<>(m, m, n,
	 * scope.getSimulation().getRandomGenerator()); return loadGraphWithGraphstreamFromGeneratorSource(scope,
	 * vertices_specy, edges_species, new BarabasiAlbertGenerator(m), size - 2 // nota: in // graphstream, two // nodes
	 * are already // created by // default., , isSychronized);
	 *
	 * }
	 *
	 * @operator ( value = "generate_barabasi_albert", concept = {})
	 *
	 * @doc ( value = "returns a random scale-free network (following Barabasi-Albert (BA) model).", // comment =
	 * "The Barabasi-Albert (BA) model is an algorithm for generating random scale-free networks using a preferential attachment mechanism. "
	 * // + "A scale-free network is a network whose degree distribution follows a power law, at least asymptotically."
	 * // +
	 * "Such networks are widely observed in natural and human-made systems, including the Internet, the world wide web, citation networks, and some social networks. [From Wikipedia article]"
	 * // + "The map operand should includes following elements:", // usages = { @usage
	 * ("\"agents\": list of existing node agents"), // @usage ("\"edges_species\": the species of edges"), // @usage
	 * ("\"m0\": the graph will contain (size + 1) nodes"), // @usage
	 * ("\"m\": the number of edges added per novel node"), // @usage
	 * ("\"synchronized\": is the graph and the species of vertices and edges synchronized?") }, usages = { @usage (
	 * value = "\"agents\": list of existing node agents; \"edges_species\": the species of edges; " +
	 * "\"size\": the graph will contain (size + 1) nodes; " + "\"m\": the number of edges added per novel node.",
	 * examples = { @example ( value = "graph<yourNodeSpecy,yourEdgeSpecy> graphEpidemio <- generate_barabasi_albert(",
	 * isExecutable = false),
	 *
	 * @example ( value = "		yourListOfNodes,", isExecutable = false),
	 *
	 * @example ( value = "		yourEdgeSpecy,", isExecutable = false),
	 *
	 * @example ( value = "		3,", isExecutable = false),
	 *
	 * @example ( value = "		5,", isExecutable = false),
	 *
	 * @example ( value = "		true);", isExecutable = false) })}, see = { "generate_watts_strogatz" })
	 *
	 * @no_test public static IGraph generateGraphstreamBarabasiAlbert(final IScope scope, final IContainer<?, IAgent>
	 * agents, final ISpecies edges_species, final Integer m, final Boolean isSychronized) { if (agents.isEmpty(scope))
	 * { return null; } final IList<IAgent> nodes = GamaListFactory.create(Types.AGENT);
	 * nodes.addAll(agents.listValue(scope, Types.AGENT, false)); return
	 * loadGraphWithGraphstreamFromGeneratorSource(scope, nodes, edges_species, new BarabasiAlbertGenerator(m),
	 * nodes.size() - 2 // nota: in graphstream, two nodes are already // created by default., , isSychronized);
	 *
	 * }
	 *
	 *
	 *
	 *
	 */

	@operator (
			value = "generate_barabasi_albert",
			concept = { IConcept.ALGORITHM })
	@doc (
			value = "returns a random scale-free network (following Barabasi-Albert (BA) model).",
			masterDoc = true,
			returns = "A graph<vertexType, edgeType>. The vertex and edge types are determined by the supplied node and edge species or node container; generated graph defaults are used when those are omitted.",
			comment = """
					The Barabasi-Albert (BA) model is an algorithm for generating random scale-free networks using a preferential attachment mechanism. \
					A scale-free network is a network whose degree distribution follows a power law, at least asymptotically.\
					Such networks are widely observed in natural and human-made systems, including the Internet, the world wide web, citation networks, and some social networks. [From Wikipedia article]\
					The map operand should includes following elements:""",
			usages = { @usage (
					value = """
							"nbInitNodes": number of initial nodes; \
							"nbEdgesAdded": number of edges of each new node added during the network growth; \
							"nbNodes": final number of nodes; \
							"directed": is the graph directed or not; \
							"node_species": the species of vertices; "edges_species": the species of edges""",

					examples = { @example (
							value = "graph<myVertexSpecy,myEdgeSpecy> myGraph <- generate_watts_strogatz(",
							isExecutable = false),

							@example (
									value = "			60,",
									isExecutable = false),
							@example (
									value = "			1,",
									isExecutable = false),
							@example (
									value = "			100,",
									isExecutable = false),
							@example (
									value = "		true,",
									isExecutable = false),
							@example (
									value = "			myVertexSpecies,",
									isExecutable = false),
							@example (
									value = "			myEdgeSpecies);",
									isExecutable = false) }) },
			see = { "generate_watts_strogatz" })
	@no_test
	public static IGraph generateGraphBarabasiAlbert(final IScope scope, final Integer initNbNodes,
			final Integer nbEdgesAdded, final Integer nbNodes, final Boolean directed, final ISpecies node_species,
			final ISpecies edges_species) {

		BarabasiAlbertGraphGenerator gen = new BarabasiAlbertGraphGenerator(initNbNodes, nbEdgesAdded, nbNodes,
				scope.getSimulation().getRandomGenerator().getGenerator());
		AbstractBaseGraph<String, DefaultEdge> graph = directed
				? new DirectedMultigraph(SupplierUtil.createStringSupplier(), SupplierUtil.DEFAULT_EDGE_SUPPLIER, true)
				: new Multigraph(SupplierUtil.createStringSupplier(), SupplierUtil.DEFAULT_EDGE_SUPPLIER, true);

		gen.generateGraph(graph);
		return new GamaGraph<>(scope, graph, node_species, edges_species);

	}

	/**
	 * Generate graph barabasi albert.
	 *
	 * @param scope
	 *            the scope
	 * @param nodes
	 *            the nodes
	 * @param initNbNodes
	 *            the init nb nodes
	 * @param nbEdgesAdded
	 *            the nb edges added
	 * @param directed
	 *            the directed
	 * @return the i graph
	 */
	@operator (
			value = "generate_barabasi_albert",
			concept = { IConcept.ALGORITHM })
	@doc (
			value = "returns a random scale-free network (following Barabasi-Albert (BA) model).",
			masterDoc = false,
			comment = """
					The Barabasi-Albert (BA) model is an algorithm for generating random scale-free networks using a preferential attachment mechanism. \
					A scale-free network is a network whose degree distribution follows a power law, at least asymptotically.\
					Such networks are widely observed in natural and human-made systems, including the Internet, the world wide web, citation networks, and some social networks. [From Wikipedia article]\
					The map operand should includes following elements:""",
			usages = { @usage (
					value = """
							"nbInitNodes": number of initial nodes; \
							"nodes": list of existing nodes to connect (agents or geometries); \
							"nbEdgesAdded": number of edges of each new node added during the network growth; \
							"directed": is the graph directed or not;\s""",
					examples = { @example (
							value = "graph myGraph <- generate_watts_strogatz(people, 10,1,false);",
							isExecutable = false) }) },
			see = { "generate_watts_strogatz" })
	@no_test
	public static IGraph generateGraphBarabasiAlbert(final IScope scope, final IContainer nodes,
			final Integer initNbNodes, final Integer nbEdgesAdded, final Boolean directed) {

		BarabasiAlbertGraphGenerator gen = new BarabasiAlbertGraphGenerator(initNbNodes, nbEdgesAdded,
				nodes.length(scope), scope.getSimulation().getRandomGenerator().getGenerator());
		AbstractBaseGraph<String, DefaultEdge> graph = directed
				? new DirectedMultigraph(SupplierUtil.createStringSupplier(), SupplierUtil.DEFAULT_EDGE_SUPPLIER, true)
				: new Multigraph(SupplierUtil.createStringSupplier(), SupplierUtil.DEFAULT_EDGE_SUPPLIER, true);

		gen.generateGraph(graph);
		IList l = nodes.listValue(scope, Types.NO_TYPE, false);

		IMap nodesM = GamaMapFactory.create();
		List vs = new ArrayList<>(graph.vertexSet());
		for (int i = 0; i < graph.vertexSet().size(); i++) { nodesM.put(vs.get(i), l.get(i)); }
		return new GamaGraph<>(scope, graph, nodesM);
	}

	/**
	 * Generate graph barabasi albert.
	 *
	 * @param scope
	 *            the scope
	 * @param InitNbNodes
	 *            the init nb nodes
	 * @param nbEdgesAdded
	 *            the nb edges added
	 * @param nbNodes
	 *            the nb nodes
	 * @param directed
	 *            the directed
	 * @param node_species
	 *            the node species
	 * @return the i graph
	 */
	@operator (
			value = "generate_barabasi_albert",
			concept = { IConcept.ALGORITHM })
	@doc (
			value = "returns a random scale-free network (following Barabasi-Albert (BA) model).",
			masterDoc = false,
			comment = """
					The Barabasi-Albert (BA) model is an algorithm for generating random scale-free networks using a preferential attachment mechanism. \
					A scale-free network is a network whose degree distribution follows a power law, at least asymptotically.\
					Such networks are widely observed in natural and human-made systems, including the Internet, the world wide web, citation networks, and some social networks. [From Wikipedia article]\
					The map operand should includes following elements:""",
			usages = { @usage (
					value = """
							"nbInitNodes": number of initial nodes; \
							"nbEdgesAdded": number of edges of each new node added during the network growth; \
							"nbNodes": final number of nodes; \
							"directed": is the graph directed or not; \
							"node_species": the species of vertices; "edges_species": the species of edges""",

					examples = { @example (
							value = "graph<myVertexSpecy,myEdgeSpecy> myGraph <- generate_watts_strogatz(",
							isExecutable = false),

							@example (
									value = "			60,",
									isExecutable = false),
							@example (
									value = "			1,",
									isExecutable = false),
							@example (
									value = "			100,",
									isExecutable = false),
							@example (
									value = "		true,",
									isExecutable = false),
							@example (
									value = "			myVertexSpecies);",
									isExecutable = false) }) },
			see = { "generate_watts_strogatz" })
	@no_test
	public static IGraph generateGraphBarabasiAlbert(final IScope scope, final Integer InitNbNodes,
			final Integer nbEdgesAdded, final Integer nbNodes, final Boolean directed, final ISpecies node_species) {

		return generateGraphBarabasiAlbert(scope, InitNbNodes, nbEdgesAdded, nbNodes, directed, node_species, null);
	}

	/**
	 * Generate graph barabasi albert.
	 *
	 * @param scope
	 *            the scope
	 * @param InitNbNodes
	 *            the init nb nodes
	 * @param nbEdgesAdded
	 *            the nb edges added
	 * @param nbNodes
	 *            the nb nodes
	 * @param directed
	 *            the directed
	 * @return the i graph
	 */
	@operator (
			value = "generate_barabasi_albert",
			concept = { IConcept.ALGORITHM })
	@doc (
			value = "returns a random scale-free network (following Barabasi-Albert (BA) model).",
			masterDoc = false,
			comment = """
					The Barabasi-Albert (BA) model is an algorithm for generating random scale-free networks using a preferential attachment mechanism. \
					A scale-free network is a network whose degree distribution follows a power law, at least asymptotically.\
					Such networks are widely observed in natural and human-made systems, including the Internet, the world wide web, citation networks, and some social networks. [From Wikipedia article]\
					The map operand should includes following elements:""",
			usages = { @usage (
					value = """
							"nbInitNodes": number of initial nodes; \
							"nbEdgesAdded": number of edges of each new node added during the network growth; \
							"nbNodes": final number of nodes; \
							"directed": is the graph directed or not;\s""",

					examples = { @example (
							value = "graph<myVertexSpecy,myEdgeSpecy> myGraph <- generate_watts_strogatz(",
							isExecutable = false),

							@example (
									value = "			60,",
									isExecutable = false),
							@example (
									value = "			1,",
									isExecutable = false),
							@example (
									value = "			100,",
									isExecutable = false),
							@example (
									value = "		true);",
									isExecutable = false) }) },
			see = { "generate_watts_strogatz" })
	@no_test
	public static IGraph generateGraphBarabasiAlbert(final IScope scope, final Integer InitNbNodes,
			final Integer nbEdgesAdded, final Integer nbNodes, final Boolean directed) {

		return generateGraphBarabasiAlbert(scope, InitNbNodes, nbEdgesAdded, nbNodes, directed, null, null);
	}

	/**
	 * Generate graph watts strogatz.
	 *
	 * @param scope
	 *            the scope
	 * @param nbNodes
	 *            the nb nodes
	 * @param p
	 *            the p
	 * @param k
	 *            the k
	 * @param directed
	 *            the directed
	 * @param node_species
	 *            the node species
	 * @param edges_species
	 *            the edges species
	 * @return the i graph
	 */
	@operator (
			value = "generate_watts_strogatz",
			concept = { IConcept.ALGORITHM })
	@doc (
			value = "returns a random small-world network (following Watts-Strogatz model).",
			masterDoc = true,
			returns = "A graph<vertexType, edgeType>. The vertex and edge types are determined by the supplied node and edge species or node container; generated graph defaults are used when those are omitted.",
			comment = """
					The Watts-Strogatz model is a random graph generation model that produces graphs with small-world properties, including short average path lengths and high clustering.\
					A small-world network is a type of graph in which most nodes are not neighbors of one another, but most nodes can be reached from every other by a small number of hops or steps. [From Wikipedia article]\
					The map operand should includes following elements:""",
			usages = { @usage (
					value = """
							"nbNodes": the graph will contain (size + 1) nodes (size must be greater than k); \
							"p": probability to "rewire" an edge (so it must be between 0 and 1, the parameter is often called beta in the literature); \
							"k": the base degree of each node (k must be greater than 2 and even); \
							"directed": is the graph directed or not; \
							"node_species": the species of vertices; "edges_species": the species of edges""",

					examples = { @example (
							value = "graph<myVertexSpecy,myEdgeSpecy> myGraph <- generate_watts_strogatz(",
							isExecutable = false),

							@example (
									value = "			100,",
									isExecutable = false),
							@example (
									value = "			0.3,",
									isExecutable = false),
							@example (
									value = "			5,",
									isExecutable = false),
							@example (
									value = "		true,",
									isExecutable = false),
							@example (
									value = "			myVertexSpecies,",
									isExecutable = false),
							@example (
									value = "			myEdgeSpecies);",
									isExecutable = false) }) },
			see = { "generate_barabasi_albert" })
	@no_test
	public static IGraph generateGraphWattsStrogatz(final IScope scope, final Integer nbNodes, final Double p,
			final Integer k, final Boolean directed, final ISpecies node_species, final ISpecies edges_species) {

		WattsStrogatzGraphGenerator wsg = new WattsStrogatzGraphGenerator(nbNodes, k, p, false,
				scope.getSimulation().getRandomGenerator().getGenerator());
		AbstractBaseGraph<String, DefaultEdge> graph = directed
				? new DirectedMultigraph(SupplierUtil.createStringSupplier(), SupplierUtil.DEFAULT_EDGE_SUPPLIER, true)
				: new Multigraph(SupplierUtil.createStringSupplier(), SupplierUtil.DEFAULT_EDGE_SUPPLIER, true);
		wsg.generateGraph(graph);
		return new GamaGraph<>(scope, graph, node_species, edges_species);

	}

	/**
	 * Generate graph watts strogatz.
	 *
	 * @param scope
	 *            the scope
	 * @param nbNodes
	 *            the nb nodes
	 * @param p
	 *            the p
	 * @param k
	 *            the k
	 * @param directed
	 *            the directed
	 * @param node_species
	 *            the node species
	 * @return the i graph
	 */
	@operator (
			value = "generate_watts_strogatz",
			concept = { IConcept.ALGORITHM })
	@doc (
			value = "returns a random small-world network (following Watts-Strogatz model).",
			masterDoc = false,
			comment = """
					The Watts-Strogatz model is a random graph generation model that produces graphs with small-world properties, including short average path lengths and high clustering.\
					A small-world network is a type of graph in which most nodes are not neighbors of one another, but most nodes can be reached from every other by a small number of hops or steps. [From Wikipedia article]\
					The map operand should includes following elements:""",
			usages = { @usage (
					value = """
							"nbNodes": the graph will contain (size + 1) nodes (size must be greater than k); \
							"p": probability to "rewire" an edge (so it must be between 0 and 1, the parameter is often called beta in the literature); \
							"k": the base degree of each node (k must be greater than 2 and even); \
							"directed": is the graph directed or not; \
							"node_species": the species of vertices""",

					examples = { @example (
							value = "graph<myVertexSpecy,myEdgeSpecy> myGraph <- generate_watts_strogatz(",
							isExecutable = false),

							@example (
									value = "			100,",
									isExecutable = false),
							@example (
									value = "			0.3,",
									isExecutable = false),
							@example (
									value = "			5,",
									isExecutable = false),
							@example (
									value = "		true,",
									isExecutable = false),
							@example (
									value = "			myVertexSpecies);",
									isExecutable = false) }) },
			see = { "generate_barabasi_albert" })
	@no_test
	public static IGraph generateGraphWattsStrogatz(final IScope scope, final Integer nbNodes, final Double p,
			final Integer k, final Boolean directed, final ISpecies node_species) {

		return generateGraphWattsStrogatz(scope, nbNodes, p, k, directed, node_species, null);

	}

	/**
	 * Generate graph watts strogatz.
	 *
	 * @param scope
	 *            the scope
	 * @param nbNodes
	 *            the nb nodes
	 * @param p
	 *            the p
	 * @param k
	 *            the k
	 * @param directed
	 *            the directed
	 * @return the i graph
	 */
	@operator (
			value = "generate_watts_strogatz",
			concept = { IConcept.ALGORITHM })
	@doc (
			value = "returns a random small-world network (following Watts-Strogatz model).",
			masterDoc = false,
			comment = """
					The Watts-Strogatz model is a random graph generation model that produces graphs with small-world properties, including short average path lengths and high clustering.\
					A small-world network is a type of graph in which most nodes are not neighbors of one another, but most nodes can be reached from every other by a small number of hops or steps. [From Wikipedia article]\
					The map operand should includes following elements:""",
			usages = { @usage (
					value = """
							"nbNodes": the graph will contain (size + 1) nodes (size must be greater than k); \
							"p": probability to "rewire" an edge (so it must be between 0 and 1, the parameter is often called beta in the literature); \
							"k": the base degree of each node (k must be greater than 2 and even); \
							"directed": is the graph directed or not""",

					examples = { @example (
							value = "graph<myVertexSpecy,myEdgeSpecy> myGraph <- generate_watts_strogatz(",
							isExecutable = false),

							@example (
									value = "			100,",
									isExecutable = false),
							@example (
									value = "			0.3,",
									isExecutable = false),
							@example (
									value = "			5,",
									isExecutable = false),
							@example (
									value = "		true);",
									isExecutable = false) }) },
			see = { "generate_barabasi_albert" })
	@no_test
	public static IGraph generateGraphWattsStrogatz(final IScope scope, final Integer nbNodes, final Double p,
			final Integer k, final Boolean directed) {

		return generateGraphWattsStrogatz(scope, nbNodes, p, k, directed, null, null);

	}

	/**
	 * Generate graph watts strogatz.
	 *
	 * @param scope
	 *            the scope
	 * @param nodes
	 *            the nodes
	 * @param p
	 *            the p
	 * @param k
	 *            the k
	 * @param directed
	 *            the directed
	 * @return the i graph
	 */
	@operator (
			value = "generate_watts_strogatz",
			concept = { IConcept.ALGORITHM })
	@doc (
			value = "returns a random small-world network (following Watts-Strogatz model).",
			masterDoc = false,
			comment = """
					The Watts-Strogatz model is a random graph generation model that produces graphs with small-world properties, including short average path lengths and high clustering.\
					A small-world network is a type of graph in which most nodes are not neighbors of one another, but most nodes can be reached from every other by a small number of hops or steps. [From Wikipedia article]\
					The map operand should includes following elements:""",
			usages = { @usage (
					value = """
							"nodes": the list of nodes to connect; \
							"p": probability to "rewire" an edge (so it must be between 0 and 1, the parameter is often called beta in the literature); \
							"k": the base degree of each node (k must be greater than 2 and even); \
							"directed": is the graph directed or not""",

					examples = { @example (
							value = "graph<myVertexSpecy,myEdgeSpecy> myGraph <- generate_watts_strogatz(",
							isExecutable = false),

							@example (
									value = "			people,",
									isExecutable = false),
							@example (
									value = "			0.3,",
									isExecutable = false),
							@example (
									value = "			5,",
									isExecutable = false),
							@example (
									value = "		true);",
									isExecutable = false) }) },
			see = { "generate_barabasi_albert" })
	@no_test
	public static IGraph generateGraphWattsStrogatz(final IScope scope, final IContainer nodes, final Double p,
			final Integer k, final Boolean directed) {

		WattsStrogatzGraphGenerator wsg = new WattsStrogatzGraphGenerator(nodes.length(scope), k, p, false,
				scope.getSimulation().getRandomGenerator().getGenerator());
		AbstractBaseGraph<String, DefaultEdge> graph = directed
				? new DirectedMultigraph(SupplierUtil.createStringSupplier(), SupplierUtil.DEFAULT_EDGE_SUPPLIER, true)
				: new Multigraph(SupplierUtil.createStringSupplier(), SupplierUtil.DEFAULT_EDGE_SUPPLIER, true);
		wsg.generateGraph(graph);
		IList l = nodes.listValue(scope, Types.NO_TYPE, false);
		IMap nodesM = GamaMapFactory.create();
		List vs = new ArrayList<>(graph.vertexSet());
		for (int i = 0; i < graph.vertexSet().size(); i++) { nodesM.put(vs.get(i), l.get(i)); }
		return new GamaGraph<>(scope, graph, nodesM);
	}

	/**
	 * Generate graph random.
	 *
	 * @param scope
	 *            the scope
	 * @param nbNodes
	 *            the nb nodes
	 * @param nbEdges
	 *            the nb edges
	 * @param directed
	 *            the directed
	 * @param node_species
	 *            the node species
	 * @param edges_species
	 *            the edges species
	 * @return the i graph
	 */
	@no_fuzz_test ("never returns or exhausts the memory with extreme values (found by fuzzing)")
	@operator (
			value = "generate_random_graph",
			concept = {})
	@doc (
			value = "returns a random graph.",
			masterDoc = true,
			returns = "A graph<vertexType, edgeType>. The vertex and edge types are determined by the supplied node and edge species; generated graph defaults are used when those are omitted.",
			usages = { @usage (
					value = "`nbNodes`: number of nodes to be created; `nbEdges`: number of edges to be created; `directed`: is the graph has to be directed or not;`node_species`: the species of nodes; `edges_species`: the species of edges ",
					examples = { @example (
							value = "graph<node_species,edge_species> myGraph <- generate_random_graph(",
							isExecutable = false),
							@example (
									value = "50,",
									isExecutable = false),
							@example (
									value = "100,",
									isExecutable = false),
							@example (
									value = "true,",
									isExecutable = false),
							@example (
									value = "node_species,",
									isExecutable = false),
							@example (
									value = "edge_species);",
									isExecutable = false) }) },
			see = { "generate_barabasi_albert", "generate_watts_strogatz" })
	@no_test
	public static IGraph generateGraphRandom(final IScope scope, final int nbNodes, final int nbEdges,
			final Boolean directed, final ISpecies node_species, final ISpecies edges_species) {
		AbstractBaseGraph<String, DefaultEdge> graph = directed
				? new DirectedMultigraph(SupplierUtil.createStringSupplier(), SupplierUtil.DEFAULT_EDGE_SUPPLIER, true)
				: new Multigraph(SupplierUtil.createStringSupplier(), SupplierUtil.DEFAULT_EDGE_SUPPLIER, true);
		GnmRandomGraphGenerator gen =
				new GnmRandomGraphGenerator(nbNodes, nbEdges, scope.getSimulation().getSeed().longValue());
		gen.generateGraph(graph, null);

		return new GamaGraph<>(scope, graph, node_species, edges_species);

	}

	/**
	 * Generate graph random.
	 *
	 * @param scope
	 *            the scope
	 * @param nbNodes
	 *            the nb nodes
	 * @param nbEdges
	 *            the nb edges
	 * @param directed
	 *            the directed
	 * @param node_species
	 *            the node species
	 * @return the i graph
	 */
	@no_fuzz_test ("never returns or exhausts the memory with extreme values (found by fuzzing)")
	@operator (
			value = "generate_random_graph",
			concept = {})
	@doc (
			value = "returns a random graph.",
			usages = { @usage (
					value = "`nbNodes`: number of nodes to create;`nbEdges`: number of edges to create;`directed`: is the graph directed or not;`node_species`: the species of nodes",
					examples = { @example (
							value = "graph myGraph <- generate_random_graph(",
							isExecutable = false),
							@example (
									value = "50,",
									isExecutable = false),
							@example (
									value = "100,",
									isExecutable = false),
							@example (
									value = "true,",
									isExecutable = false),
							@example (
									value = "node_species);",
									isExecutable = false) }) },
			see = { "generate_barabasi_albert", "generate_watts_strogatz" })
	@no_test
	public static IGraph generateGraphRandom(final IScope scope, final int nbNodes, final int nbEdges,
			final Boolean directed, final ISpecies node_species) {
		return generateGraphRandom(scope, nbNodes, nbEdges, directed, node_species, null);

	}

	/**
	 * Generate graph random.
	 *
	 * @param scope
	 *            the scope
	 * @param nbNodes
	 *            the nb nodes
	 * @param nbEdges
	 *            the nb edges
	 * @param directed
	 *            the directed
	 * @return the i graph
	 */
	@no_fuzz_test ("never returns or exhausts the memory with extreme values (found by fuzzing)")
	@operator (
			value = "generate_random_graph",
			concept = {})
	@doc (
			value = "returns a random graph.",
			usages = { @usage (
					value = "`nbNodes`: number of nodes to create;`nbEdges`: number of edges to create;`directed`: is the graph directed or not",
					examples = { @example (
							value = "graph myGraph <- generate_random_graph(",
							isExecutable = false),
							@example (
									value = "50,",
									isExecutable = false),
							@example (
									value = "100,",
									isExecutable = false),
							@example (
									value = "true);",
									isExecutable = false) }) },
			see = { "generate_barabasi_albert", "generate_watts_strogatz" })
	@no_test
	public static IGraph generateGraphRandom(final IScope scope, final int nbNodes, final int nbEdges,
			final Boolean directed) {
		return generateGraphRandom(scope, nbNodes, nbEdges, directed, (ISpecies) null, (ISpecies) null);

	}

	/******************************/

	@no_fuzz_test ("never returns or exhausts the memory with extreme values (found by fuzzing)")
	@operator (
			value = "generate_complete_graph",
			concept = {})
	@doc (
			value = "returns a fully connected graph.",
			masterDoc = true,
			returns = "A graph<vertexType, edgeType>. The vertex type is determined by the supplied node list or species, and the edge type by the supplied edge species; generated graph defaults are used when omitted.",
			usages = { @usage (
					value = "\"directed\": is the graph has to be directed or not;\"nodes\": the list of existing nodes; \"edges_species\": the species of edges ",
					examples = { @example (
							value = "graph<myVertexSpecy,myEdgeSpecy> myGraph <- generate_complete_graph(",
							isExecutable = false),
							@example (
									value = "true,",
									isExecutable = false),
							@example (
									value = "nodes,",
									isExecutable = false),
							@example (
									value = "edge_species);",
									isExecutable = false) }) },
			see = { "generate_barabasi_albert", "generate_watts_strogatz" })
	@no_test
	public static IGraph generateGraphComplete(final IScope scope, final Boolean directed, final IList nodes,
			final ISpecies edgeSpecies) {
		AbstractBaseGraph<String, DefaultEdge> graph = directed
				? new DirectedMultigraph(SupplierUtil.createStringSupplier(), SupplierUtil.DEFAULT_EDGE_SUPPLIER, true)
				: new Multigraph(SupplierUtil.createStringSupplier(), SupplierUtil.DEFAULT_EDGE_SUPPLIER, true);
		for (int i = 0; i < nodes.size(); i++) { graph.addVertex(i + ""); }
		ComplementGraphGenerator gen = new ComplementGraphGenerator(graph);
		gen.generateGraph(graph, null);

		return new GamaGraph<>(scope, graph, nodes, edgeSpecies);

	}

	/**
	 * Generate graph complete.
	 *
	 * @param scope
	 *            the scope
	 * @param directed
	 *            the directed
	 * @param nodes
	 *            the nodes
	 * @return the i graph
	 */
	@no_fuzz_test ("never returns or exhausts the memory with extreme values (found by fuzzing)")
	@operator (
			value = "generate_complete_graph",
			concept = {})
	@doc (
			value = "returns a fully connected graph.",
			usages = { @usage (
					value = "\"directed\": is the graph has to be directed or not;\"nodes\": the list of existing nodes",
					examples = { @example (
							value = "graph<myVertexSpecy,myEdgeSpecy> myGraph <- generate_complete_graph(",
							isExecutable = false),
							@example (
									value = "			true,",
									isExecutable = false),
							@example (
									value = "			nodes);",
									isExecutable = false) }) },
			see = { "generate_barabasi_albert", "generate_watts_strogatz" })
	@no_test
	public static IGraph generateGraphComplete(final IScope scope, final Boolean directed, final IList nodes) {
		return generateGraphComplete(scope, directed, nodes, null);
	}

	/**
	 * Generate graph complete.
	 *
	 * @param scope
	 *            the scope
	 * @param nbNodes
	 *            the nb nodes
	 * @param directed
	 *            the directed
	 * @param node_species
	 *            the node species
	 * @param edges_species
	 *            the edges species
	 * @return the i graph
	 */
	@no_fuzz_test ("never returns or exhausts the memory with extreme values (found by fuzzing)")
	@operator (
			value = "generate_complete_graph",
			concept = {})
	@doc (
			value = "returns a fully connected graph.",
			usages = { @usage (
					value = "`nbNodes`: number of nodes to create;`directed`: is the graph directed or not;`node_species`: the species of nodes; `edges_species`: the species of edges ",
					examples = { @example (
							value = "graph<myVertexSpecy,myEdgeSpecy> myGraph <- generate_complete_graph(",
							isExecutable = false),
							@example (
									value = "100,",
									isExecutable = false),
							@example (
									value = "true,",
									isExecutable = false),
							@example (
									value = "node_species,",
									isExecutable = false),
							@example (
									value = "edge_species);",
									isExecutable = false) }) },
			see = { "generate_barabasi_albert", "generate_watts_strogatz" })
	@no_test
	public static IGraph generateGraphComplete(final IScope scope, final int nbNodes, final Boolean directed,
			final ISpecies node_species, final ISpecies edges_species) {
		AbstractBaseGraph<String, DefaultEdge> graph = directed
				? new DirectedMultigraph(SupplierUtil.createStringSupplier(), SupplierUtil.DEFAULT_EDGE_SUPPLIER, true)
				: new Multigraph(SupplierUtil.createStringSupplier(), SupplierUtil.DEFAULT_EDGE_SUPPLIER, true);
		for (int i = 0; i < nbNodes; i++) { graph.addVertex("" + i); }
		ComplementGraphGenerator gen = new ComplementGraphGenerator(graph);
		gen.generateGraph(graph, null);

		return new GamaGraph<>(scope, graph, node_species, edges_species);

	}

	/**
	 * Generate graph complete.
	 *
	 * @param scope
	 *            the scope
	 * @param nbNodes
	 *            the nb nodes
	 * @param directed
	 *            the directed
	 * @param node_species
	 *            the node species
	 * @return the i graph
	 */
	@no_fuzz_test ("never returns or exhausts the memory with extreme values (found by fuzzing)")
	@operator (
			value = "generate_complete_graph",
			concept = {})
	@doc (
			value = "returns a fully connected graph.",
			usages = { @usage (
					value = "`nbNodes`: number of nodes to create;`directed`: is the graph directed or not;`node_species`: the species of nodes",
					examples = { @example (
							value = "graph myGraph <- generate_complete_graph(",
							isExecutable = false),
							@example (
									value = "			100,",
									isExecutable = false),
							@example (
									value = "			true,",
									isExecutable = false),
							@example (
									value = "			node_species);",
									isExecutable = false) }) },
			see = { "generate_barabasi_albert", "generate_watts_strogatz" })
	@no_test
	public static IGraph generateGraphComplete(final IScope scope, final int nbNodes, final Boolean directed,
			final ISpecies node_species) {
		return generateGraphComplete(scope, nbNodes, directed, node_species, null);

	}

	/**
	 * Generate graph complete.
	 *
	 * @param scope
	 *            the scope
	 * @param nbNodes
	 *            the nb nodes
	 * @param directed
	 *            the directed
	 * @return the i graph
	 */
	@no_fuzz_test ("never returns or exhausts the memory with extreme values (found by fuzzing)")
	@operator (
			value = "generate_complete_graph",
			concept = {})
	@doc (
			value = "returns a fully connected graph.",
			usages = { @usage (
					value = "`nbNodes`: number of nodes to create;`directed`: is the graph directed or not",
					examples = { @example (
							value = "graph myGraph <- generate_complete_graph(",
							isExecutable = false),
							@example (
									value = "			100,",
									isExecutable = false),
							@example (
									value = "			true);",
									isExecutable = false) }) },
			see = { "generate_barabasi_albert", "generate_watts_strogatz" })
	@no_test
	@tests ({
			@test ("graph complete <- generate_complete_graph(5, false); length(complete.vertices) = 5"),
			@test ("graph complete2 <- generate_complete_graph(5, false); length(complete2.edges) = 10")
	})
	public static IGraph generateGraphComplete(final IScope scope, final int nbNodes, final Boolean directed) {
		return generateGraphComplete(scope, nbNodes, directed, (ISpecies) null, (ISpecies) null);

	}

	/**
	 * Girvan newman clustering.
	 *
	 * @param scope
	 *            the scope
	 * @param graph
	 *            the graph
	 * @param numCLusters
	 *            the num C lusters
	 * @return the i list
	 */
	@operator (
			value = "girvan_newman_clustering",
			content_type = IType.LIST,
			content_type_content_type = ITypeProvider.KEY_TYPE_AT_INDEX + 1,
			category = { IOperatorCategory.GRAPH })
	@doc (
			value = "The Girvan�Newman algorithm is a hierarchical method used to detect communities. It detects communities by progressively removing edges from the original network."
					+ "It returns a list of list of vertices and takes as operand the graph and the number of clusters")
	@no_test
	public static IList girvanNewmanClustering(final IScope scope, final IGraph graph, final int numCLusters) {
		if (graph.getVertices().isEmpty() || graph.getEdges().isEmpty()) {
			IList<IGraph> emptyL = GamaListFactory.create(Types.GRAPH);
			emptyL.add((IGraph) graph.copy(scope));
			return emptyL;
		}

		GirvanNewmanClustering clustering = new GirvanNewmanClustering(graph, numCLusters);
		Clustering clusters = clustering.getClustering();
		IList clustersV = GamaListFactory.create(Types.LIST);
		for (Object s : clusters.getClusters()) {
			clustersV.add(GamaListFactory.create(scope, graph.getGamlType().getKeyType(), (Set) s));
		}
		return clustersV;
	}

	/**
	 * K spanning tree clustering afl.
	 *
	 * @param scope
	 *            the scope
	 * @param graph
	 *            the graph
	 * @param numCLusters
	 *            the num C lusters
	 * @return the i list
	 */
	@operator (
			value = "k_spanning_tree_clustering",
			content_type = IType.LIST,
			content_type_content_type = ITypeProvider.KEY_TYPE_AT_INDEX + 1,
			category = { IOperatorCategory.GRAPH })
	@doc (
			value = """
					The algorithm finds a minimum spanning tree T using Prim's algorithm, then executes Kruskal's\
					 algorithm only on the edges of T until k trees are formed. The resulting trees are the final\
					 clusters.\
					It returns a list of list of vertices and takes as operand the graph and the number of clusters""")
	@no_test
	@tests ({
			@test ("graph two_parts <- as_edge_graph([line([{0, 0}, {10, 0}]), line([{10, 0}, {10, 10}]), line([{50, 50}, {60, 50}]), line([{60, 50}, {60, 60}])]); list<list> by_spanning_tree <- k_spanning_tree_clustering(two_parts, 2); length(by_spanning_tree) = 2"),
			@test ("graph two_parts2 <- as_edge_graph([line([{0, 0}, {10, 0}]), line([{10, 0}, {10, 10}]), line([{50, 50}, {60, 50}]), line([{60, 50}, {60, 60}])]); list<list> by_spanning_tree2 <- k_spanning_tree_clustering(two_parts2, 2); by_spanning_tree2 all_match (length(each) = 3)")
	})
	public static IList KSpanningTreeClusteringAfl(final IScope scope, final IGraph graph, final int numCLusters) {
		if (graph.getVertices().isEmpty() || graph.getEdges().isEmpty()) {
			IList<IGraph> emptyL = GamaListFactory.create(Types.GRAPH);
			emptyL.add((IGraph) graph.copy(scope));
			return emptyL;
		}

		KSpanningTreeClustering clustering = new KSpanningTreeClustering(graph, numCLusters);
		Clustering clusters = clustering.getClustering();
		IList clustersV = GamaListFactory.create(Types.LIST);
		for (Object s : clusters.getClusters()) {
			clustersV.add(GamaListFactory.create(scope, graph.getGamlType().getKeyType(), (Set) s));
		}
		return clustersV;
	}

	/**
	 * Label propagation clustering agl.
	 *
	 * @param scope
	 *            the scope
	 * @param graph
	 *            the graph
	 * @param maxIteration
	 *            the max iteration
	 * @return the i list
	 */
	@operator (
			value = "label_propagation_clustering",
			content_type = IType.LIST,
			content_type_content_type = ITypeProvider.KEY_TYPE_AT_INDEX + 1,
			category = { IOperatorCategory.GRAPH })
	@doc (
			value = """
					The algorithm is a near linear time algorithm capable of discovering communities in large graphs.\
					 It is described in detail in the following: Raghavan, U. N., Albert, R., and Kumara, S. (2007). Near linear time algorithm to detect\r
					 * community structures in large-scale networks. Physical review E, 76(3), 036106.\
					It returns a list of list of vertices and takes as operand the graph and maximal number of iteration""")
	@no_test
	@tests ({
			@test ("graph two_parts <- as_edge_graph([line([{0, 0}, {10, 0}]), line([{10, 0}, {10, 10}]), line([{50, 50}, {60, 50}]), line([{60, 50}, {60, 60}])]); list<list> by_propagation <- label_propagation_clustering(two_parts, 10); length(by_propagation) = 2")
	})
	public static IList labelPropagationClusteringAgl(final IScope scope, final IGraph graph, final int maxIteration) {
		if (graph.getVertices().isEmpty() || graph.getEdges().isEmpty()) {
			IList<IGraph> emptyL = GamaListFactory.create(Types.GRAPH);
			emptyL.add((IGraph) graph.copy(scope));
			return emptyL;
		}

		LabelPropagationClustering clustering = new LabelPropagationClustering(graph, maxIteration,
				scope.getSimulation().getRandomGenerator().getGenerator());
		Clustering clusters = clustering.getClustering();
		IList clustersV = GamaListFactory.create(Types.LIST);
		for (Object s : clusters.getClusters()) {
			clustersV.add(GamaListFactory.create(scope, graph.getGamlType().getKeyType(), (Set) s));
		}
		return clustersV;
	}

}
