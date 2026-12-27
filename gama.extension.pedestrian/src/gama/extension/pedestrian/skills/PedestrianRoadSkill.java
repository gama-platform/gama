/*******************************************************************************************************
 *
 * PedestrianRoadSkill.java, in gama.extension.pedestrian, is part of the source code of the GAMA modeling and
 * simulation platform (v.2025-03).
 *
 * (c) 2007-2026 UMI 209 UMMISCO IRD/SU & Partners (IRIT, MIAT, ESPACE-DEV, CTU)
 *
 * Visit https://github.com/gama-platform/gama for license information and contacts.
 *
 ********************************************************************************************************/
package gama.extension.pedestrian.skills;

import java.util.Collection;
import java.util.stream.Stream;

import org.locationtech.jts.operation.buffer.BufferParameters;

import gama.annotations.action;
import gama.annotations.doc;
import gama.annotations.example;
import gama.annotations.optional;
import gama.annotations.skill;
import gama.annotations.variable;
import gama.annotations.vars;
import gama.annotations.support.IConcept;
import gama.api.exceptions.GamaRuntimeException;
import gama.api.gaml.types.GamaIntegerType;
import gama.api.gaml.types.IType;
import gama.api.gaml.types.Types;
import gama.api.kernel.agent.IAgent;
import gama.api.kernel.skill.Skill;
import gama.api.kernel.species.ISpecies;
import gama.api.runtime.scope.IScope;
import gama.api.types.geometry.GamaPointFactory;
import gama.api.types.geometry.IPoint;
import gama.api.types.geometry.IShape;
import gama.api.types.graph.IGraph;
import gama.api.types.list.GamaListFactory;
import gama.api.types.list.IList;
import gama.api.types.map.GamaMapFactory;
import gama.api.types.map.IMap;
import gama.api.types.misc.IContainer;
import gama.gaml.operators.spatial.SpatialCreation;
import gama.gaml.operators.spatial.SpatialOperators;
import gama.gaml.operators.spatial.SpatialPunctal;
import gama.gaml.operators.spatial.SpatialQueries;
import gama.gaml.operators.spatial.SpatialTransformations;
import gama.gaml.skills.MovingSkill;

/**
 * The Class PedestrianRoadSkill.
 */
@skill (
		name = PedestrianRoadSkill.PEDESTRIAN_ROAD_SKILL,
		concept = { IConcept.TRANSPORT, IConcept.SKILL },
		doc = @doc ("A skill for agents representing pedestrian roads"))
@vars ({ @variable (
		name = PedestrianRoadSkill.AGENTS_ON,
		type = IType.LIST,
		of = IType.AGENT,
		init = "[]",
		doc = @doc ("for each people on the road")),
		@variable (
				name = PedestrianRoadSkill.FREE_SPACE,
				type = IType.GEOMETRY,
				init = "nil",
				doc = @doc ("for each people on the road")),
		@variable (
				name = PedestrianRoadSkill.PEDESTRIAN_ROAD_STATUS,
				type = IType.INT,
				init = "1",
				doc = @doc ("When road status equals 1 it has 2D continuous space property for pedestrian; when equal to 2 is simply a 1D road")),
		@variable (
				name = PedestrianRoadSkill.INTERSECTION_AREAS,
				type = IType.MAP,
				init = "[]",
				doc = @doc ("map of geometries to connect segments linked to this road")),
		@variable (
				name = PedestrianRoadSkill.LINKED_PEDESTRIAN_ROADS,
				type = IType.LIST,
				of = IType.AGENT,
				init = "[]",
				doc = @doc ("the close pedestrian roads")),
		@variable (
				name = PedestrianRoadSkill.EXIT_NODES_HUB,
				type = IType.MAP,
				init = "[]",
				doc = @doc ("The exit hub (several exit connected to each road extremities) that makes it possible to reduce angular distance when travelling to connected pedestrian roads")),
		@variable (
				name = PedestrianRoadSkill.DISTANCE,
				type = IType.FLOAT,
				init = "0.0",
				internal = true,
				doc = @doc ("the maximal distance to the road used to build its free space (set by the initialize action)")) })
public class PedestrianRoadSkill extends Skill {

	/** The Constant PEDESTRIAN_ROAD_SKILL. */
	public final static String PEDESTRIAN_ROAD_SKILL = "pedestrian_road";

	/** The Constant LINKED_PEDESTRIAN_ROADS. */
	public final static String LINKED_PEDESTRIAN_ROADS = "linked_pedestrian_roads";

	/** The Constant AGENTS_ON. */
	public final static String AGENTS_ON = "agents_on";

	/** The Constant FREE_SPACE. */
	public final static String FREE_SPACE = "free_space";

	/** The Constant PEDESTRIAN_ROAD_STATUS. */
	public final static String PEDESTRIAN_ROAD_STATUS = "road_status";

	/** The Constant EXIT_NODES_HUB. */
	public final static String EXIT_NODES_HUB = "exit_nodes";

	/** The Constant DISTANCE. */
	public final static String DISTANCE = "%%distance%%";

	/** The Constant INTERSECTION_AREAS. */
	public final static String INTERSECTION_AREAS = "intersection_areas";

	/** The Constant SIMPLE_STATUS. */
	public final static int SIMPLE_STATUS = 0; // use simple goto operator on those road

	/** The Constant COMPLEX_STATUS. */
	public final static int COMPLEX_STATUS = 1; // use walk operator

	/**
	 * Gets the close agents.
	 *
	 * @param scope
	 *            the scope
	 * @param agent
	 *            the agent
	 * @return the close agents
	 */
	@SuppressWarnings ("unchecked")
	public static IList<IAgent> getCloseAgents(final IScope scope, final IAgent agent) {
		IList<IAgent> agents = GamaListFactory.create(Types.AGENT);
		agents.addAll((IList<IAgent>) agent.getAttribute(scope, AGENTS_ON));
		for (IAgent ag : (IList<IAgent>) agent.getAttribute(scope, LINKED_PEDESTRIAN_ROADS)) {
			agents.addAll((IList<IAgent>) ag.getAttribute(scope, AGENTS_ON));
		}
		return agents;
	}

	/**
	 * Prim initialize.
	 *
	 * @param scope
	 *            the scope
	 * @throws GamaRuntimeException
	 *             the gama runtime exception
	 */
	@action (
			name = "initialize",
			doc = @doc (
					value = "action to initialize the free space of roads",
					examples = { @example ("do initialize(distance: 10.0, obstacles: [building]);") }))
	@SuppressWarnings ("unchecked")
	public boolean primInitialize(final IScope scope,
			@doc ("the maximal distance to the road") @optional final Double distance,
			@doc ("the list of geometries, agents or species to consider as obstacles to remove from the free space") @optional final IContainer obstacles,
			@doc ("the distance added to the extremimity to connect to other road (in meters)") @optional final Double distance_extremity,
			@doc ("the geometries (the localized entity geometries) that restrains the agent movement (the agent moves inside this geometry") @optional final IContainer bounds,
			@doc ("if defined, keep only the part of the geometry that is visible from the location of the road considering the given obstacles") @optional final IContainer masked_by,
			@doc ("if masked_by is defined, number of triangles used to compute the visible geometries (default: 120)") @optional final Integer masked_by_precision,
			@doc ("the status (int) of the road: 1 (default) for roads where agent move on a continuous 2D space and 0 for 1D roads with queu-in queu-out like movement") @optional final Integer status)
			throws GamaRuntimeException {
		final IAgent agent = getCurrentAgent(scope);

		// The status argument is optional: when absent, fall back to the PEDESTRIAN_ROAD_STATUS attribute of the
		// agent's geometry, then to 1 (legacy behaviour of the @arg-based declaration).
		final int st;
		if (status != null) {
			st = status;
		} else if (agent.getGeometry().hasAttribute(scope, PEDESTRIAN_ROAD_STATUS)) {
			st = GamaIntegerType.staticCast(scope, agent.getGeometry().getAttribute(scope, PEDESTRIAN_ROAD_STATUS),
					null, false);
		} else {
			st = 1;
		}
		agent.setInt(scope, PEDESTRIAN_ROAD_STATUS, st);
		double distAdd = distance_extremity == null ? 0.0 : distance_extremity;
		IShape freeSpace = agent.getGeometry().copy(scope);
		freeSpace = SpatialTransformations.scaled_by(scope, freeSpace,
				(freeSpace.getPerimeter() + distAdd) / freeSpace.getPerimeter());

		if (st == COMPLEX_STATUS) {
			double dist = distance == null ? 0.0 : distance;
			agent.setAttribute(scope, DISTANCE, dist);

			if (dist > 0) {
				freeSpace = SpatialTransformations.enlarged_by(scope, freeSpace, dist,
						BufferParameters.DEFAULT_QUADRANT_SEGMENTS, BufferParameters.CAP_FLAT);
			}

			if (obstacles != null) {
				if (obstacles instanceof ISpecies) {
					IContainer<?, IShape> overlaps = SpatialQueries.overlapping(scope, obstacles, freeSpace);
					IShape obstGeom = SpatialOperators.union(scope, overlaps);
					obstGeom = SpatialTransformations.enlarged_by(scope, obstGeom, dist / 1000.0);
					freeSpace = SpatialOperators.minus(scope, freeSpace, obstGeom);
				} else {
					IList obstaclesL = obstacles.listValue(scope, Types.NO_TYPE, false);
					if (!obstaclesL.isEmpty()) {
						IList<ISpecies> speciesList = obstaclesL.get(0) instanceof ISpecies ? obstaclesL : null;
						if (speciesList != null) {
							for (ISpecies species : speciesList) {
								IContainer<?, IShape> overlaps =
										(IContainer<?, IShape>) SpatialQueries.overlapping(scope, species, freeSpace);
								IShape obstGeom = SpatialOperators.union(scope, overlaps);
								obstGeom = SpatialTransformations.enlarged_by(scope, obstGeom, dist / 1000.0);
								freeSpace = SpatialOperators.minus(scope, freeSpace, obstGeom);
							}
						} else {
							IList<IShape> obstaclesS = GamaListFactory.create();
							for (Object obj : obstaclesL) {
								if (obj instanceof IShape) { obstaclesS.add((IShape) obj); }
							}
							IContainer<?, IShape> overlaps =
									(IContainer<?, IShape>) SpatialQueries.overlapping(scope, obstaclesS, freeSpace);
							IShape obstGeom = SpatialOperators.union(scope, overlaps);
							obstGeom = SpatialTransformations.enlarged_by(scope, obstGeom, dist / 1000.0);
							freeSpace = SpatialOperators.minus(scope, freeSpace, obstGeom);

						}
					}
				}
			}

			if (bounds != null) {
				IShape bds = SpatialOperators.union(scope, bounds);
				IShape g = SpatialOperators.inter(scope, freeSpace, bds);
				if (g != null) { freeSpace = g; }
			}
			if (freeSpace == null) return false;
			if (freeSpace.getGeometries().size() > 1) {
				for (IShape g : freeSpace.getGeometries()) {
					if (agent.intersects(g)) {
						freeSpace = g;
						break;
					}
				}
			}

			if (masked_by != null) {
				Integer prec = masked_by_precision;
				if (masked_by instanceof ISpecies) {
					freeSpace = SpatialOperators.masked_by(scope, freeSpace, masked_by, prec);
				} else {
					IList maskedbyL = masked_by.listValue(scope, Types.NO_TYPE, false);
					if (!maskedbyL.isEmpty()) {
						IList<IShape> maskingShapes = GamaListFactory.create();
						IList<ISpecies> speciesList = maskedbyL.get(0) instanceof ISpecies ? maskedbyL : null;
						if (speciesList != null) {
							for (ISpecies species : speciesList) {
								maskingShapes.addAll((Collection<? extends IShape>) species.getPopulations(scope));
							}
						} else {
							for (Object obj : maskedbyL) {
								if (obj instanceof IShape) { maskingShapes.add((IShape) obj); }
							}
						}
						freeSpace = SpatialOperators.masked_by(scope, freeSpace, maskingShapes, prec);
					}
				}
			}
		}

		agent.setAttribute(scope, FREE_SPACE, freeSpace);
		return true;
	}

	/**
	 * Prim intersection areas.
	 *
	 * @param scope
	 *            the scope
	 */
	@action (
			name = "build_intersection_areas",
			doc = @doc (
					value = "Build intersection areas with connected roads",
					examples = { @example ("do build_intersection_areas(pedestrian_graph: pedestrian_network);") }))
	public boolean primIntersectionAreas(final IScope scope,
			@doc ("The pedestrian network from which to find connected corridors") final IGraph pedestrian_graph) {
		final IAgent agent = getCurrentAgent(scope);
		if (!agent.isInstanceOf(PEDESTRIAN_ROAD_SKILL, true)) throw GamaRuntimeException
				.error("Trying to manipulate agent with " + PEDESTRIAN_ROAD_SKILL + " while being " + agent, scope);
		IShape g = (IShape) agent.getAttribute(scope, FREE_SPACE);
		// The graph now arrives as a deduced typed parameter: the named call argument was previously stacked as a
		// scope variable and read back through getVarValue, which delivered the very same value.
		@SuppressWarnings ("unchecked") final IGraph<IShape, IAgent> graph = (IGraph<IShape, IAgent>) pedestrian_graph;
		IMap<IAgent, IShape> connectedComp = GamaMapFactory.create();
		IShape target = graph.getEdgeTarget(agent);
		IShape source = graph.getEdgeSource(agent);
		@SuppressWarnings ("unchecked") IList<IAgent> connectedRoads =
				(IList<IAgent>) agent.getAttribute(scope, LINKED_PEDESTRIAN_ROADS);
		for (Object obj : graph.outgoingEdgesOf(source)) {
			IAgent ag = (IAgent) obj;
			connectedComp.put(ag, SpatialOperators.inter(scope, g, (IShape) ag.getAttribute(scope, FREE_SPACE)));
		}
		for (Object obj : graph.incomingEdgesOf(source)) {
			IAgent ag = (IAgent) obj;
			connectedComp.put(ag, SpatialOperators.inter(scope, g, (IShape) ag.getAttribute(scope, FREE_SPACE)));
		}

		for (Object obj : graph.outgoingEdgesOf(target)) {
			IAgent ag = (IAgent) obj;
			connectedComp.put(ag, SpatialOperators.inter(scope, g, (IShape) ag.getAttribute(scope, FREE_SPACE)));
		}
		for (Object obj : graph.incomingEdgesOf(target)) {
			IAgent ag = (IAgent) obj;
			connectedComp.put(ag, SpatialOperators.inter(scope, g, (IShape) ag.getAttribute(scope, FREE_SPACE)));
		}

		connectedComp.remove(agent);
		for (IAgent ag : agent.getSpecies().getPopulation(scope)) {
			if (ag == agent) { continue; }
			if (((IShape) ag.getAttribute(scope, FREE_SPACE)).intersects(g)) { connectedRoads.add(ag); }
		}

		agent.setAttribute(scope, INTERSECTION_AREAS, connectedComp);
		return true;
	}

	/**
	 * Prim exit hub escape.
	 *
	 * @param scope
	 *            the scope
	 */
	@action (
			name = "build_exit_hub",
			doc = @doc (
					value = "Add exit hub to pedestrian corridor to reduce angular distance between node of the network",
					examples = {
							@example ("do build_exit_hub(pedestrian_graph: pedestrian_network, distance_between_targets: 10.0);") }))
	// pedestrian_graph is a required GAML call argument (models pass it) but the hub computation never reads the
	// graph; the parameter is kept so that existing calls keep validating and compiling.
	public boolean primExitHubEscape(final IScope scope,
			@doc ("The pedestrian network from which to find connected corridors") final IGraph pedestrian_graph,
			@doc ("min distances between 2 targets") final Double distance_between_targets) {

		// TODO : Exit hub should probably be symmetric ...
		final IAgent agent = getCurrentAgent(scope);
		if (!agent.isInstanceOf(PEDESTRIAN_ROAD_SKILL, true)) throw GamaRuntimeException
				.error("Trying to manipulate agent with " + PEDESTRIAN_ROAD_SKILL + " while being " + agent, scope);

		final Double dist = distance_between_targets;
		@SuppressWarnings ("unchecked") IMap<IPoint, IList<IPoint>> exitHub = GamaMapFactory.create();
		IShape bounds = SpatialTransformations.reduced_by(scope, (IShape) agent.getAttribute(scope, FREE_SPACE), dist);
		if (agent.getInt(scope, PEDESTRIAN_ROAD_STATUS) == SIMPLE_STATUS) {
			// AD Note: getPoints() can be a very costly operation. It'd be better to call it once.
			for (IPoint p : agent.getPoints()) {
				IPoint pt = p;
				IList<IPoint> ptL = GamaListFactory.create();
				ptL.add(pt);
				exitHub.put(pt, ptL);
			}
		} else {
			for (int i = 0; i < agent.getPoints().size(); i++) {
				IPoint pt = agent.getPoints().get(i).copy(scope);
				IPoint pp = i == 0 ? agent.getPoints().get(i + 1) : agent.getPoints().get(i - 1);
				exitHub.put(agent.getPoints().get(i), connectedRoads(scope, agent, dist, pt, pp, bounds));
			}
		}
		agent.setAttribute(scope, EXIT_NODES_HUB, exitHub);
		return true;
	}

	/**
	 * To quickly access to exit nodes from the hub. If no exit hub, will only return the exit point of the road
	 *
	 * @param currentRoad
	 * @param target
	 * @return
	 */
	@SuppressWarnings ("unchecked")
	public static IList<IPoint> getConnectedOutput(final IScope scope, final IShape currentRoad, final IPoint target) {
		if (!currentRoad.hasAttribute(scope, EXIT_NODES_HUB)) throw GamaRuntimeException
				.error("Looking for exit hub related to " + currentRoad + " but there is none", scope);
		IMap<IPoint, IList<IPoint>> exitHub =
				(IMap<IPoint, IList<IPoint>>) currentRoad.getAttribute(scope, EXIT_NODES_HUB);
		if (exitHub.containsKey(target)) return exitHub.get(target);
		return GamaListFactory.create(Types.POINT, Stream.of(target));
	}

	/**
	 * To register any agent (not necessary pedestrian agent) to be on the pedestrian road segment
	 *
	 * @param scope
	 * @param road
	 * @param pedestrian
	 */
	@SuppressWarnings ("unchecked")
	public static void register(final IScope scope, final IAgent road, final IAgent pedestrian) {
		((IList<IAgent>) road.getAttribute(scope, AGENTS_ON)).add(pedestrian);
		if (!pedestrian.getLocation().intersects((IShape) road.getAttribute(scope, FREE_SPACE))) {
			pedestrian.setLocation(SpatialPunctal._closest_point_to(pedestrian.getLocation(),
					(IShape) road.getAttribute(scope, FREE_SPACE)));
		}
		// current_edge is read-only in GAML: store it through the moving skill
		pedestrian.setAttribute(scope, MovingSkill.CURRENT_EDGE, road);
	}

	/**
	 * To unregister an agent from the set of agent on the pedestrian road segment
	 *
	 * @param scope
	 * @param road
	 * @param pedestrian
	 */
	@SuppressWarnings ("unchecked")
	public static boolean unregister(final IScope scope, final IAgent road, final IAgent pedestrian) {
		((IList<IAgent>) road.getAttribute(scope, AGENTS_ON)).remove(pedestrian);
		pedestrian.setAttribute(scope, MovingSkill.CURRENT_EDGE, null);
		return true;
	}

	/**
	 * Connected roads.
	 *
	 * @param scope
	 *            the scope
	 * @param currentRoad
	 *            the current road
	 * @param dist
	 *            the dist
	 * @param lp
	 *            the lp
	 * @param pp
	 *            the pp
	 * @param bounds
	 *            the bounds
	 * @return the i list
	 */
	/*
	 * Create exit hub for a set of connected out edges
	 */
	@SuppressWarnings ("unchecked")
	private IList<IPoint> connectedRoads(final IScope scope, final IAgent currentRoad, final Double dist,
			final IPoint lp, final IPoint pp, final IShape bounds) {
		IList<IPoint> exitConnections = GamaListFactory.create();
		exitConnections.add(lp.copy(scope));
		double distR = currentRoad.getFloat(scope, DISTANCE);
		if (distR <= 0 || bounds == null || bounds.getArea() <= 0.001) return exitConnections;

		IPoint v = lp.minus(pp);
		IPoint n = null;
		if (v.getX() == 0) {
			n = GamaPointFactory.create(1, 0);
		} else if (v.getY() == 0) {
			n = GamaPointFactory.create(0, 1);
		} else {
			double nx = -v.getY() / v.getX();
			double norm = Math.sqrt(nx * nx + 1);
			n = GamaPointFactory.create(nx / norm, 1 / norm);
		}
		n = n.multiplyBy(distR);
		IList<IShape> points = GamaListFactory.create();
		points.add(lp.minus(n));
		points.add(lp.add(n));

		IShape hole = SpatialCreation.line(scope, points);
		if (hole == null || hole.getPerimeter() <= dist) return exitConnections;

		IList<IPoint> pts = SpatialPunctal.points_on(hole, dist);
		pts.removeIf(p -> p == null || !bounds.intersects(p));
		exitConnections.addAll(pts);

		return exitConnections;
	}

}
