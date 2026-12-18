/*******************************************************************************************************
 *
 * DrivingGraph.java, in gama.extension.traffic, is part of the source code of the GAMA modeling and simulation platform
 * (v.2025-03).
 *
 * (c) 2007-2026 UMI 209 UMMISCO IRD/SU & Partners (IRIT, MIAT, ESPACE-DEV, CTU)
 *
 * Visit https://github.com/gama-platform/gama for license information and contacts.
 *
 ********************************************************************************************************/
package gama.extension.traffic.driving;

import java.util.List;

import org.apache.commons.collections4.OrderedBidiMap;
import org.locationtech.jts.geom.Coordinate;

import gama.api.exceptions.GamaRuntimeException;
import gama.api.kernel.agent.IAgent;
import gama.api.runtime.scope.IScope;
import gama.api.types.geometry.GamaPointFactory;
import gama.api.types.geometry.IPoint;
import gama.api.types.geometry.IShape;
import gama.api.types.graph.GraphEvent;
import gama.api.types.graph._Edge;
import gama.api.types.graph.GraphEvent.GraphEventType;
import gama.api.types.map.IMap;
import gama.api.types.misc.IContainer;
import gama.api.utils.StringUtils;
import gama.core.topology.graph.GamaSpatialGraph;

/**
 * The Class DrivingGraph.
 */
public class DrivingGraph extends GamaSpatialGraph {

	/**
	 * Instantiates a new driving graph.
	 *
	 * @param edges
	 *            the edges
	 * @param vertices
	 *            the vertices
	 * @param scope
	 *            the scope
	 */
	public DrivingGraph(final IContainer edges, final IContainer vertices, final IScope scope) {
		super(scope, vertices.getGamlType().getContentType(), edges.getGamlType().getContentType());
		init(scope, edges, vertices);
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
	@SuppressWarnings ("unchecked")
	@Override
	public boolean addEdgeWithNodes(final IScope scope, final IShape e, final IMap<IPoint, IShape> nodes) {
		if (containsEdge(e)) return false;
		final Coordinate[] coord = e.getInnerGeometry().getCoordinates();
		final IShape ptS = GamaPointFactory.create(coord[0]);
		final IShape ptT = GamaPointFactory.create(coord[coord.length - 1]);
		final IShape v1 = nodes.get(ptS);
		if (v1 == null) return false;
		final IShape v2 = nodes.get(ptT);
		if (v2 == null) return false;

		if (e instanceof IAgent && ((IAgent) e).getSpecies().implementsSkill("road_skill")) {
			final IAgent roadAgent = e.getAgent();
			final IAgent source = v1.getAgent();
			final IAgent target = v2.getAgent();
			final List<IAgent> v1ro = (List<IAgent>) source.getAttribute(scope, RoadNodeSkill.ROADS_OUT);
			if (!v1ro.contains(roadAgent)) { v1ro.add(roadAgent); }
			final List<IAgent> v2ri = (List<IAgent>) target.getAttribute(scope, RoadNodeSkill.ROADS_IN);
			if (!v2ri.contains(roadAgent)) { v2ri.add(roadAgent); }
			roadAgent.setAttribute(scope, RoadSkill.SOURCE_NODE, source);
			roadAgent.setAttribute(scope, RoadSkill.TARGET_NODE, target);
			((List<OrderedBidiMap<IAgent, Double>>) roadAgent.getAttribute(scope, RoadSkill.VEHICLE_ORDERING)).clear();
		}

		addVertex(v1);
		addVertex(v2);
		_Edge<IShape, IShape> edge;
		try {
			edge = newEdge(e, v1, v2);
		} catch (final GamaRuntimeException e1) {
			e1.addContext("Impossible to create edge from " + StringUtils.toGaml(e, false) + " in graph " + this);
			throw e1;
		}
		// if ( edge == null ) { return false; }
		edgeMap.put(e, edge);
		dispatchEvent(scope, new GraphEvent(scope, this, e, null, GraphEventType.EDGE_ADDED));
		return true;
	}
}
