/*******************************************************************************************************
 *
 * RoadSkill.java, in gaml.extensions.traffic, is part of the source code of the GAMA modeling and simulation platform .
 *
 * (c) 2007-2024 UMI 209 UMMISCO IRD/SU & Partners (IRIT, MIAT, TLU, CTU)
 *
 * Visit https://github.com/gama-platform/gama for license information and contacts.
 *
 ********************************************************************************************************/
package gama.extension.traffic.driving;

import java.util.Collections;
import java.util.List;

import org.apache.commons.collections4.OrderedBidiMap;
import org.locationtech.jts.geom.Coordinate;
import org.locationtech.jts.geom.CoordinateSequence;
import org.locationtech.jts.geom.Geometry;
import org.locationtech.jts.geom.LineString;

import gama.annotations.action;
import gama.annotations.doc;
import gama.annotations.example;
import gama.annotations.getter;
import gama.annotations.skill;
import gama.annotations.variable;
import gama.annotations.vars;
import gama.annotations.constants.IKeyword;
import gama.annotations.support.IConcept;
import gama.annotations.support.ITypeProvider;
import gama.api.GAMA;
import gama.api.exceptions.GamaRuntimeException;
import gama.api.gaml.types.IType;
import gama.api.gaml.types.Types;
import gama.api.kernel.agent.IAgent;
import gama.api.kernel.skill.Skill;
import gama.api.runtime.scope.IScope;
import gama.api.types.geometry.IPoint;
import gama.api.types.list.GamaListFactory;
import gama.api.types.list.IList;
import gama.api.utils.geometry.GeometryUtils;
import gama.extension.traffic.driving.carfollowing.CustomDualTreeBidiMap;
import gama.gaml.operators.Containers;

/**
 * The Class RoadSkill.
 */
@vars ({ @variable (
		name = RoadSkill.ALL_AGENTS,
		type = IType.LIST,
		read_only = true,
		of = IType.AGENT,
		doc = @doc ("the list of agents on the road")),
		@variable (
				name = RoadSkill.SOURCE_NODE,
				type = IType.AGENT,
				doc = @doc ("the source node of the road")),
		@variable (
				name = RoadSkill.TARGET_NODE,
				type = IType.AGENT,
				doc = @doc ("the target node of the road")),
		@variable (
				name = RoadSkill.NUM_LANES,
				type = IType.INT,
				init = "2",
				doc = @doc ("the number of lanes")),
		@variable (
				name = RoadSkill.NUM_SEGMENTS,
				type = IType.INT,
				read_only = true,
				doc = @doc ("the number of road segments")),
		@variable (
				name = RoadSkill.LINKED_ROAD,
				type = ITypeProvider.OWNER_TYPE,
				doc = @doc ("the linked road: the lanes of this linked road will be usable by drivers on the road")),
		@variable (
				name = RoadSkill.MAXSPEED,
				type = IType.FLOAT,
				init = "50#km/#h",
				doc = @doc ("the maximal speed on the road")),
		@variable (
				name = RoadSkill.SEGMENT_LENGTHS,
				type = IType.LIST,
				doc = @doc ("stores the length of each road segment. "
						+ "The index of each element corresponds to the segment index.")),
		@variable (
				name = RoadSkill.VEHICLE_ORDERING,
				type = IType.LIST,
				depends_on = { RoadSkill.NUM_LANES },
				doc = @doc ("provides information about the ordering of vehicle on any given lane")), })

@skill (
		name = RoadSkill.ROAD_SKILL,
		concept = { IConcept.TRANSPORT, IConcept.SKILL },
		doc = @doc ("A skill for agents representing roads in traffic simulations"))
@SuppressWarnings ({ "unchecked", "rawtypes" })
public class RoadSkill extends Skill {

	/** The Constant SKILL_ROAD. */
	public static final String ROAD_SKILL = "road_skill";

	/** The Constant ALL_AGENTS. */
	// TODO: rename these two lists?
	public static final String ALL_AGENTS = "all_agents";

	/** The Constant SOURCE_NODE. */
	public static final String SOURCE_NODE = "source_node";

	/** The Constant TARGET_NODE. */
	public static final String TARGET_NODE = "target_node";

	/** The Constant MAXSPEED. */
	// TODO: rename to speed_limit
	public static final String MAXSPEED = "maxspeed";

	/** The Constant LINKED_ROAD. */
	public static final String LINKED_ROAD = "linked_road";

	/** The Constant NUM_LANES. */
	public static final String NUM_LANES = "num_lanes";

	/** The Constant NUM_SEGMENTS. */
	public static final String NUM_SEGMENTS = "num_segments";

	/** The Constant SEGMENT_LENGTHS. */
	public static final String SEGMENT_LENGTHS = "segment_lengths";

	/** The Constant VEHICLE_ORDERING. */
	public static final String VEHICLE_ORDERING = "vehicle_ordering";

	/**
	 * Gets the agents.
	 *
	 * @param agent
	 *            the agent
	 * @return the agents
	 */
	@getter (ALL_AGENTS)
	public static IList<IAgent> getAgents(final IAgent agent) {
		IList<IAgent> res = GamaListFactory.create(Types.AGENT);
		for (OrderedBidiMap<IAgent, Double> map : (List<OrderedBidiMap<IAgent, Double>>) agent
				.getAttribute(agent.getScope(), VEHICLE_ORDERING)) {
			res.addAll(map.keySet());
		}
		return Containers.remove_duplicates(GAMA.getRuntimeScope(), res);
	}

	/**
	 * Gets the num lanes total.
	 *
	 * @param road
	 *            the road
	 * @return the num lanes total
	 */
	public static int getNumLanesTotal(final IAgent road) {
		IAgent linkedRoad = (IAgent) road.getAttribute(road.getScope(), LINKED_ROAD);
		int numLanesLinked = linkedRoad != null ? linkedRoad.getInt(linkedRoad.getScope(), NUM_LANES) : 0;
		return road.getInt(road.getScope(), NUM_LANES) + numLanesLinked;
	}

	/**
	 * Gets the num segments.
	 *
	 * @param road
	 *            the road
	 * @return the num segments
	 */
	@getter (NUM_SEGMENTS)
	public static int getNumSegments(final IAgent road) {
		return GeometryUtils.getPointsOf(road).length - 1;
	}

	/**
	 * Gets the segment lengths.
	 *
	 * @param road
	 *            the road
	 * @return the segment lengths
	 */
	@getter (
			value = SEGMENT_LENGTHS)
	public static List<Double> getSegmentLengths(final IAgent road) {
		List<Double> res = (List<Double>) road.getAttribute(road.getScope(), SEGMENT_LENGTHS);
		if (res.isEmpty()) {
			Geometry geom = road.getInnerGeometry();
			if (geom == null) throw GamaRuntimeException
					.error("The shape of the road has not been initialized", GAMA.getRuntimeScope());
			if (geom instanceof LineString ls) {
				final CoordinateSequence seq = ls.getCoordinateSequence();
				final int n = seq.size();
				for (int i = 0; i < n - 1; i++) {
					res.add(Math.hypot(seq.getX(i + 1) - seq.getX(i), seq.getY(i + 1) - seq.getY(i)));
				}
			} else {
				Coordinate[] coords = geom.getCoordinates();
				for (int i = 0; i < coords.length - 1; i += 1) { res.add(coords[i].distance(coords[i + 1])); }
			}
		}
		return res;
	}

	/**
	 * Gets the total length.
	 *
	 * @param road
	 *            the road
	 * @return the total length
	 */
	public static double getTotalLength(final IAgent road) {
		List<Double> lengths = (List<Double>) road.getAttribute(road.getScope(), SEGMENT_LENGTHS);
		return lengths.stream().reduce(0.0, Double::sum);
	}

	/**
	 * Gets the vehicle ordering.
	 *
	 * @param road
	 *            the road
	 * @return the vehicle ordering
	 */
	@getter (VEHICLE_ORDERING)
	public static List<OrderedBidiMap<IAgent, Double>> getVehicleOrdering(final IAgent road) {
		List<OrderedBidiMap<IAgent, Double>> res =
				(List<OrderedBidiMap<IAgent, Double>>) road.getAttribute(road.getScope(), VEHICLE_ORDERING);
		if (res.isEmpty()) {
			for (int i = 0; i < road.getInt(road.getScope(), NUM_LANES); i += 1) {
				res.add(new CustomDualTreeBidiMap<IAgent, Double>((a, b) -> {
					int r = a.getSpeciesName().compareTo(b.getSpeciesName());
					if (r != 0) return r;
					return Integer.compare(a.getIndex(), b.getIndex());
				}, Collections.reverseOrder()));
			}
		}
		return res;
	}

	/**
	 * Helper method that allows access to the ordered maps of vehicles' longitudinal positions
	 *
	 * @param scope
	 * @param correctRoad
	 *            the road where the vehicle is supposed to be
	 * @param lane
	 *            the lane index
	 * @return the ordered tree map that corresponds to a lane on a certain road
	 */
	public static OrderedBidiMap<IAgent, Double> getVehicleOrderingMap(final IScope scope, final IAgent correctRoad,
			final int lane) {
		int numLanesTotal = getNumLanesTotal(correctRoad);
		if (lane >= numLanesTotal) {
			String msg = String.format("Trying to access lane with index %d on road %s, which only have %d valid lanes",
					lane, correctRoad.getName(), numLanesTotal);
			throw GamaRuntimeException.error(msg, scope);
		}

		int numLanesCorrect = correctRoad.getInt(scope, NUM_LANES);
		IAgent actualRoad;
		int actualLane;
		// Convert the "overflowed" lane to the correct lane index on the linked road.
		if (lane < numLanesCorrect) {
			actualRoad = correctRoad;
			actualLane = lane;
		} else {
			IAgent linkedRoad = (IAgent) correctRoad.getAttribute(scope, LINKED_ROAD);
			int numLanesLinked = linkedRoad.getInt(scope, NUM_LANES);
			actualRoad = linkedRoad;
			actualLane = numLanesCorrect + numLanesLinked - 1 - lane;
		}

		return ((List<OrderedBidiMap<IAgent, Double>>) actualRoad.getAttribute(scope, VEHICLE_ORDERING))
				.get(actualLane);
	}

	/**
	 * Prim register.
	 *
	 * @param scope
	 *            the scope
	 * @throws GamaRuntimeException
	 *             the gama runtime exception
	 */
	@action (
			name = IKeyword.REGISTER,
			doc = @doc (
					value = "register the agent on the road at the given lane",
					examples = { @example ("do register(agent: the_driver, lane: 0);") }))
	public boolean primRegister(final IScope scope,
			@doc ("the agent to register on the road.") final IAgent agent,
			@doc ("the lane index on which to register; if lane index >= number of lanes, then register on the linked road") final int lane)
			throws GamaRuntimeException {
		final IAgent road = getCurrentAgent(scope);
		return register(scope, agent, road, lane);
	}

	/**
	 * Registers the driver on the specified road and starting lane.
	 *
	 * @param scope
	 * @param vehicle
	 *            the agent to register
	 * @param road
	 *            the new road
	 * @param lowestLane
	 *            the new starting lane
	 *
	 * @throws GamaRuntimeException
	 */
	public static boolean register(final IScope scope, final IAgent vehicle, final IAgent road, final int lowestLane)
			throws GamaRuntimeException {
		if (vehicle == null) return false;

		int numLanesOccupied = vehicle.getInt(scope, DrivingSkill.NUM_LANES_OCCUPIED);
		int numSegments = road.getInt(scope, NUM_SEGMENTS);
		List<Double> lengths = (List<Double>) road.getAttribute(scope, SEGMENT_LENGTHS);
		IPoint roadEndPt = ((IAgent) road.getAttribute(scope, TARGET_NODE)).getLocation();
		IAgent currentTarget = (IAgent) vehicle.getAttribute(scope, DrivingSkill.CURRENT_TARGET);
		boolean violatingOneway = !currentTarget.getLocation().equals(roadEndPt);
		int segmentIdx = !violatingOneway ? 0 : road.getInt(scope, NUM_SEGMENTS) - 1;
		for (int i = 0; i < numLanesOccupied; i += 1) {
			int lane = lowestLane + i;
			getVehicleOrderingMap(scope, road, lane).put(vehicle, getTotalLength(road));
		}

		vehicle.setBool(scope, DrivingSkill.VIOLATING_ONEWAY, violatingOneway);
		if (!violatingOneway) {
			vehicle.setFloat(scope, DrivingSkill.DISTANCE_TO_GOAL, lengths.get(0));
		} else {
			vehicle.setFloat(scope, DrivingSkill.DISTANCE_TO_GOAL, lengths.get(numSegments - 1));
		}
		vehicle.setFloat(scope, DrivingSkill.DISTANCE_TO_CURRENT_TARGET, getTotalLength(road));
		vehicle.setAttribute(scope, DrivingSkill.CURRENT_ROAD, road);
		vehicle.setInt(scope, DrivingSkill.LOWEST_LANE, lowestLane);
		vehicle.setInt(scope, DrivingSkill.SEGMENT_INDEX, segmentIdx);
		return true;
	}

}
