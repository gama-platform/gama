/*******************************************************************************************************
 *
 * RoadSkill.java, in gaml.extensions.traffic, is part of the source code of the GAMA modeling and simulation
 * platform .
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
import org.locationtech.jts.geom.Geometry;

import gama.annotations.action;
import gama.annotations.arg;
import gama.annotations.attribute_key;
import gama.annotations.doc;
import gama.annotations.example;
import gama.annotations.getter;
import gama.annotations.setter;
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
import gama.api.kernel.object.AttributeKey;
import gama.api.kernel.object.AttributeSlot;
import gama.api.kernel.object.FloatAttributeKey;
import gama.api.kernel.object.IntAttributeKey;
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

	/** Typed key of {@code source_node}. */
	@attribute_key (SOURCE_NODE) public static final AttributeKey<IAgent> SOURCE_NODE_KEY =
			new AttributeKey<>(SOURCE_NODE);

	/** Typed key of {@code target_node}. */
	@attribute_key (TARGET_NODE) public static final AttributeKey<IAgent> TARGET_NODE_KEY =
			new AttributeKey<>(TARGET_NODE);

	/** Typed key of {@code linked_road}. */
	@attribute_key (LINKED_ROAD) public static final AttributeKey<IAgent> LINKED_ROAD_KEY =
			new AttributeKey<>(LINKED_ROAD);

	/** Typed key of {@code num_lanes}. */
	@attribute_key (NUM_LANES) public static final IntAttributeKey NUM_LANES_KEY = new IntAttributeKey(NUM_LANES);

	/** Typed key of {@code maxspeed}. */
	@attribute_key (MAXSPEED) public static final FloatAttributeKey MAXSPEED_KEY = new FloatAttributeKey(MAXSPEED);

	/** Typed key of {@code segment_lengths}. */
	@attribute_key (SEGMENT_LENGTHS) public static final AttributeKey<List> SEGMENT_LENGTHS_KEY =
			new AttributeKey<>(SEGMENT_LENGTHS);

	/** Typed key of {@code vehicle_ordering}. */
	@attribute_key (VEHICLE_ORDERING) public static final AttributeKey<List> VEHICLE_ORDERING_KEY =
			new AttributeKey<>(VEHICLE_ORDERING);

	private final AttributeSlot<IAgent> sourceNodeSlot = attributeSlot(SOURCE_NODE_KEY);
	private final AttributeSlot<IAgent> targetNodeSlot = attributeSlot(TARGET_NODE_KEY);
	private final AttributeSlot<IAgent> linkedRoadSlot = attributeSlot(LINKED_ROAD_KEY);
	private final AttributeSlot<Integer> numLanesSlot = attributeSlot(NUM_LANES_KEY);
	private final AttributeSlot<Double> maxspeedSlot = attributeSlot(MAXSPEED_KEY);
	private final AttributeSlot<List> segmentLengthsSlot = attributeSlot(SEGMENT_LENGTHS_KEY);
	private final AttributeSlot<List> vehicleOrderingSlot = attributeSlot(VEHICLE_ORDERING_KEY);
	private static final AttributeSlot<List> SEGMENT_LENGTHS_UNBOUND_SLOT =
			AttributeSlot.bind(null, SEGMENT_LENGTHS_KEY);
	private static final AttributeSlot<List> VEHICLE_ORDERING_UNBOUND_SLOT =
			AttributeSlot.bind(null, VEHICLE_ORDERING_KEY);

	
	/**
	 * Gets the agents.
	 *
	 * @param agent
	 *            the agent
	 * @return the agents
	 */
	public static IList<IAgent> getAgents(final IAgent agent) {
		return collectAgents(getVehicleOrdering(agent));
	}

	/** Computes the road's agents from its bound vehicle-ordering slot. */
	@getter (ALL_AGENTS)
	public IList<IAgent> getAgentsForSpecies(final IAgent agent) {
		return collectAgents(getVehicleOrderingForSpecies(agent));
	}

	private static IList<IAgent> collectAgents(final List<OrderedBidiMap<IAgent, Double>> ordering) {
		IList<IAgent> res = GamaListFactory.create(Types.AGENT);
		for (OrderedBidiMap<IAgent, Double> map : ordering) { res.addAll(map.keySet()); }
		return Containers.remove_duplicates(GAMA.getRuntimeScope(), res);
	}

	/**
	 * Sets the agents.
	 *
	 * @param agent
	 *            the agent
	 * @param agents
	 *            the agents
	 */
	@setter (ALL_AGENTS)
	public static void setAgents(final IAgent agent, final List agents) {
		// read-only
	}

	/**
	 * Gets the source node.
	 *
	 * @param agent
	 *            the agent
	 * @return the source node
	 */
	public static IAgent getSourceNode(final IAgent agent) {
		return agent.getAttribute(SOURCE_NODE_KEY);
	}

	/** Uses the slot bound to this species. */
	@getter (SOURCE_NODE)
	public IAgent getSourceNodeForSpecies(final IAgent agent) {
		return sourceNodeSlot.get(agent);
	}

	/**
	 * Sets the source node.
	 *
	 * @param agent
	 *            the agent
	 * @param nd
	 *            the nd
	 */
	public static void setSourceNode(final IAgent agent, final IAgent nd) {
		agent.setAttribute(SOURCE_NODE_KEY, nd);
	}

	/** Uses the slot bound to this species. */
	@setter (SOURCE_NODE)
	public void setSourceNodeForSpecies(final IAgent agent, final IAgent nd) {
		sourceNodeSlot.set(agent, nd);
	}

	/**
	 * Gets the target node.
	 *
	 * @param agent
	 *            the agent
	 * @return the target node
	 */
	public static IAgent getTargetNode(final IAgent agent) {
		return agent.getAttribute(TARGET_NODE_KEY);
	}

	/** Uses the slot bound to this species. */
	@getter (TARGET_NODE)
	public IAgent getTargetNodeForSpecies(final IAgent agent) {
		return targetNodeSlot.get(agent);
	}

	/**
	 * Sets the target node.
	 *
	 * @param agent
	 *            the agent
	 * @param nd
	 *            the nd
	 */
	public static void setTargetNode(final IAgent agent, final IAgent nd) {
		agent.setAttribute(TARGET_NODE_KEY, nd);
	}

	/** Uses the slot bound to this species. */
	@setter (TARGET_NODE)
	public void setTargetNodeForSpecies(final IAgent agent, final IAgent nd) {
		targetNodeSlot.set(agent, nd);
	}

	/**
	 * Gets the num lanes.
	 *
	 * @param agent
	 *            the agent
	 * @return the num lanes
	 */
	public static int getNumLanes(final IAgent agent) {
		return agent.getInt(NUM_LANES_KEY);
	}

	/** Uses the slot bound to this species. */
	@getter (NUM_LANES)
	public int getNumLanesForSpecies(final IAgent agent) {
		return numLanesSlot.getInt(agent);
	}

	/**
	 * Sets the num lanes.
	 *
	 * @param agent
	 *            the agent
	 * @param numLanes
	 *            the num lanes
	 */
	public static void setNumLanes(final IAgent agent, final int numLanes) {
		// TODO: this check should be put somewhere else
		// if (numLanes == 0) {
		// throw GamaRuntimeException.error(agent.getName() + " has zero lanes",
		// GAMA.getRuntimeScope());
		// }
		agent.setInt(NUM_LANES_KEY, numLanes);
	}

	/** Uses the slot bound to this species. */
	@setter (NUM_LANES)
	public void setNumLanesForSpecies(final IAgent agent, final int numLanes) {
		// TODO: this check should be put somewhere else
		// if (numLanes == 0) {
		// throw GamaRuntimeException.error(agent.getName() + " has zero lanes",
		// GAMA.getRuntimeScope());
		// }
		numLanesSlot.setInt(agent, numLanes);
	}

	/**
	 * Gets the num lanes total.
	 *
	 * @param road
	 *            the road
	 * @return the num lanes total
	 */
	public static int getNumLanesTotal(final IAgent road) {
		IAgent linkedRoad = getLinkedRoad(road);
		int numLanesLinked = linkedRoad != null ? getNumLanes(linkedRoad) : 0;
		return getNumLanes(road) + numLanesLinked;
	}

	/**
	 * Gets the max speed.
	 *
	 * @param agent
	 *            the agent
	 * @return the max speed
	 */
	public static Double getMaxSpeed(final IAgent agent) {
		return agent.getAttribute(MAXSPEED_KEY);
	}

	/** Uses the slot bound to this species. */
	@getter (MAXSPEED)
	public Double getMaxSpeedForSpecies(final IAgent agent) {
		return maxspeedSlot.get(agent);
	}

	/**
	 * Sets the max speed.
	 *
	 * @param agent
	 *            the agent
	 * @param sp
	 *            the sp
	 */
	public static void setMaxSpeed(final IAgent agent, final Double sp) {
		agent.setAttribute(MAXSPEED_KEY, sp);
	}

	/** Uses the slot bound to this species. */
	@setter (MAXSPEED)
	public void setMaxSpeedForSpecies(final IAgent agent, final Double sp) {
		maxspeedSlot.set(agent, sp);
	}

	/**
	 * Gets the linked road.
	 *
	 * @param agent
	 *            the agent
	 * @return the linked road
	 */
	public static IAgent getLinkedRoad(final IAgent agent) {
		return agent.getAttribute(LINKED_ROAD_KEY);
	}

	/** Uses the slot bound to this species. */
	@getter (LINKED_ROAD)
	public IAgent getLinkedRoadForSpecies(final IAgent agent) {
		return linkedRoadSlot.get(agent);
	}

	/**
	 * Sets the linked road.
	 *
	 * @param agent
	 *            the agent
	 * @param rd
	 *            the rd
	 */
	public static void setLinkedRoad(final IAgent agent, final IAgent rd) {
		agent.setAttribute(LINKED_ROAD_KEY, rd);
	}

	/** Uses the slot bound to this species. */
	@setter (LINKED_ROAD)
	public void setLinkedRoadForSpecies(final IAgent agent, final IAgent rd) {
		linkedRoadSlot.set(agent, rd);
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
	 * Sets the num segments.
	 *
	 * @param road
	 *            the road
	 * @param numSegments
	 *            the num segments
	 */
	@setter (NUM_SEGMENTS)
	public static void setNumSegments(final IAgent road, final int numSegments) {
		// read-only
	}

	/**
	 * Gets the segment lengths.
	 *
	 * @param road
	 *            the road
	 * @return the segment lengths
	 */
	public static List<Double> getSegmentLengths(final IAgent road) {
		return getSegmentLengths(road, SEGMENT_LENGTHS_UNBOUND_SLOT);
	}

	/** Uses the slot bound to this species. */
	@getter (
			value = SEGMENT_LENGTHS)
	public List<Double> getSegmentLengthsForSpecies(final IAgent road) {
		return getSegmentLengths(road, segmentLengthsSlot);
	}

	private static List<Double> getSegmentLengths(final IAgent road, final AttributeSlot<List> slot) {
		List<Double> res = (List<Double>) slot.get(road);
		if (res.isEmpty()) {
			Geometry geom = road.getInnerGeometry();
			if (road.getInnerGeometry() == null) throw GamaRuntimeException
					.error("The shape of the road has not been initialized", GAMA.getRuntimeScope());
			Coordinate[] coords = geom.getCoordinates();
			for (int i = 0; i < coords.length - 1; i += 1) { res.add(coords[i].distance(coords[i + 1])); }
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
		List<Double> lengths = getSegmentLengths(road);
		return lengths.stream().reduce(0.0, Double::sum);
	}

	/**
	 * Gets the vehicle ordering.
	 *
	 * @param road
	 *            the road
	 * @return the vehicle ordering
	 */
	public static List<OrderedBidiMap<IAgent, Double>> getVehicleOrdering(final IAgent road) {
		return getVehicleOrdering(road, VEHICLE_ORDERING_UNBOUND_SLOT);
	}

	/** Uses the slot bound to this species. */
	@getter (VEHICLE_ORDERING)
	public List<OrderedBidiMap<IAgent, Double>> getVehicleOrderingForSpecies(final IAgent road) {
		return getVehicleOrdering(road, vehicleOrderingSlot);
	}

	private static List<OrderedBidiMap<IAgent, Double>> getVehicleOrdering(final IAgent road,
			final AttributeSlot<List> slot) {
		List<OrderedBidiMap<IAgent, Double>> res =
				(List<OrderedBidiMap<IAgent, Double>>) slot.get(road);
		if (res.isEmpty()) {
			for (int i = 0; i < getNumLanes(road); i += 1) {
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
	 * Sets the vehicle ordering.
	 *
	 * @param road
	 *            the road
	 * @param list
	 *            the list
	 */
	public static void setVehicleOrdering(final IAgent road, final List<OrderedBidiMap<IAgent, Double>> list) {
		road.setAttribute(VEHICLE_ORDERING_KEY, list);
	}

	/** Uses the slot bound to this species. */
	@setter (VEHICLE_ORDERING)
	public void setVehicleOrderingForSpecies(final IAgent road, final List<OrderedBidiMap<IAgent, Double>> list) {
		vehicleOrderingSlot.set(road, list);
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

		int numLanesCorrect = getNumLanes(correctRoad);
		IAgent actualRoad;
		int actualLane;
		// Convert the "overflowed" lane to the correct lane index on the linked road.
		if (lane < numLanesCorrect) {
			actualRoad = correctRoad;
			actualLane = lane;
		} else {
			IAgent linkedRoad = getLinkedRoad(correctRoad);
			int numLanesLinked = getNumLanes(linkedRoad);
			actualRoad = linkedRoad;
			actualLane = numLanesCorrect + numLanesLinked - 1 - lane;
		}

		return getVehicleOrdering(actualRoad).get(actualLane);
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
			args = { @arg (
					name = IKeyword.AGENT,
					type = IType.AGENT,
					optional = false,
					doc = @doc ("the agent to register on the road.")),
					@arg (
							name = "lane",
							type = IType.INT,
							optional = false,
							doc = @doc ("the lane index on which to register; if lane index >= number of lanes, then register on the linked road")) },
			doc = @doc (
					value = "register the agent on the road at the given lane",
					examples = { @example ("do register(agent: the_driver, lane: 0);") }))
	public boolean primRegister(final IScope scope) throws GamaRuntimeException {
		final IAgent road = getCurrentAgent(scope);
		final IAgent driver = (IAgent) scope.getArg(IKeyword.AGENT, IType.AGENT);
		int lane = scope.getIntArg("lane");

		return register(scope, driver, road, lane);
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

		int numLanesOccupied = DrivingSkill.getNumLanesOccupied(vehicle);
		int numSegments = getNumSegments(road);
		List<Double> lengths = getSegmentLengths(road);
		IPoint roadEndPt = getTargetNode(road).getLocation();
		boolean violatingOneway = !DrivingSkill.getCurrentTarget(vehicle).getLocation().equals(roadEndPt);
		int segmentIdx = !violatingOneway ? 0 : getNumSegments(road) - 1;
		for (int i = 0; i < numLanesOccupied; i += 1) {
			int lane = lowestLane + i;
			getVehicleOrderingMap(scope, road, lane).put(vehicle, getTotalLength(road));
		}

		DrivingSkill.setViolatingOneway(vehicle, violatingOneway);
		if (!violatingOneway) {
			DrivingSkill.setDistanceToGoal(vehicle, lengths.get(0));
		} else {
			DrivingSkill.setDistanceToGoal(vehicle, lengths.get(numSegments - 1));
		}
		DrivingSkill.setDistanceToCurrentTarget(vehicle, getTotalLength(road));
		DrivingSkill.setCurrentRoad(vehicle, road);
		DrivingSkill.setLowestLane(vehicle, lowestLane);
		DrivingSkill.setSegmentIndex(vehicle, segmentIdx);
		return true;
	}

}
