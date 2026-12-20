/*******************************************************************************************************
 *
 * DrivingSkill.java, in gama.extension.traffic, is part of the source code of the GAMA modeling and simulation platform
 * (v.2025-03).
 *
 * (c) 2007-2026 UMI 209 UMMISCO IRD/SU & Partners (IRIT, MIAT, ESPACE-DEV, CTU)
 *
 * Visit https://github.com/gama-platform/gama for license information and contacts.
 *
 ********************************************************************************************************/
package gama.extension.traffic.driving;

import java.util.Collection;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.stream.Collectors;
import java.util.stream.IntStream;

import org.apache.commons.collections4.OrderedBidiMap;
import org.apache.commons.lang3.tuple.Pair;
import org.locationtech.jts.geom.Coordinate;

import gama.annotations.action;
import gama.annotations.arg;
import gama.annotations.doc;
import gama.annotations.example;
import gama.annotations.getter;
import gama.annotations.setter;
import gama.annotations.skill;
import gama.annotations.variable;
import gama.annotations.vars;
import gama.annotations.constants.IKeyword;
import gama.annotations.support.IConcept;
import gama.api.exceptions.GamaRuntimeException;
import gama.api.gaml.GAML;
import gama.api.gaml.statements.IStatement;
import gama.api.gaml.symbols.Arguments;
import gama.api.gaml.types.IType;
import gama.api.gaml.types.Types;
import gama.api.kernel.agent.IAgent;
import gama.api.kernel.species.ISpecies;
import gama.api.runtime.GamaExecutorService;
import gama.api.runtime.scope.IScope;
import gama.api.types.geometry.GamaPointFactory;
import gama.api.types.geometry.IPoint;
import gama.api.types.geometry.IShape;
import gama.api.types.graph.GamaPathFactory;
import gama.api.types.graph.IGraph;
import gama.api.types.graph.IPath;
import gama.api.types.list.GamaListFactory;
import gama.api.types.list.IList;
import gama.core.topology.graph.GamaSpatialGraph;
import gama.dev.DEBUG;
import gama.extension.traffic.driving.carfollowing.MOBIL;
import gama.extension.traffic.driving.carfollowing.Utils;
import gama.gaml.operators.Random;
import gama.gaml.operators.spatial.SpatialQueries;
import gama.gaml.skills.MovingSkill;

/**
 * The Class DrivingSkill.
 */
@vars ({ @variable (
		name = IKeyword.SPEED,
		type = IType.FLOAT,
		init = "0.0",
		doc = @doc ("the speed of the agent (in meter/second)")),
		@variable (
				name = DrivingSkill.ACCELERATION,
				type = IType.FLOAT,
				read_only = true,
				init = "0.0",
				doc = @doc ("the current acceleration of the vehicle (in m/s^2)")),
		@variable (
				name = MovingSkill.CURRENT_PATH,
				type = IType.PATH,
				read_only = true,
				init = "nil",
				doc = @doc ("the path which the agent is currently following")),
		@variable (
				name = DrivingSkill.FINAL_TARGET,
				type = IType.AGENT,
				init = "nil",
				doc = @doc ("the final target of the agent")),
		@variable (
				name = DrivingSkill.CURRENT_TARGET,
				type = IType.AGENT,
				init = "nil",
				doc = @doc ("the current target of the agent")),
		@variable (
				name = DrivingSkill.CURRENT_INDEX,
				type = IType.INT,
				init = "0",
				doc = @doc ("the index of the current edge (road) in the path")),
		@variable (
				name = DrivingSkill.SAFETY_DISTANCE_COEFF,
				type = IType.FLOAT,
				init = "1.0",
				doc = @doc ("the coefficient used to compute the minimum safety distance between two vehicles (according to the vehicle speed - safety_distance = max(min_safety_distance, safety_distance_coeff `*` min(self.speed, other.speed) )")),
		@variable (
				name = DrivingSkill.MIN_SAFETY_DISTANCE,
				type = IType.FLOAT,
				init = "0.5",
				doc = @doc ("the minimum distance of the vehicle's front bumper to the leading vehicle's rear bumper, "
						+ "known as the parameter s0 in the Intelligent Driver Model")),
		@variable (
				name = DrivingSkill.LOWEST_LANE,
				type = IType.INT,
				init = "0",
				doc = @doc ("the lane with the smallest index that the vehicle is in")),
		@variable (
				name = DrivingSkill.NUM_LANES_OCCUPIED,
				type = IType.INT,
				init = "1",
				doc = @doc (
						value = "the number of lanes that the vehicle occupies",
						comment = "e.g. if `num_lanes_occupied=3` and `lowest_lane=1`, the vehicle will be in lane 1, 2 and 3`")),
		@variable (
				name = DrivingSkill.VEHICLE_LENGTH,
				type = IType.FLOAT,
				init = "0.0",
				doc = @doc ("the length of the vehicle (in meters)")),
		@variable (
				name = DrivingSkill.SPEED_COEFF,
				type = IType.FLOAT,
				init = "1.0",
				doc = @doc ("speed coefficient for the speed that the vehicle want to reach (according to the max speed of the road)")),
		@variable (
				name = DrivingSkill.MAX_SPEED,
				type = IType.FLOAT,
				init = "50.0",
				doc = @doc ("the maximum speed that the vehicle can achieve. "
						+ "Known as the parameter 'v0' in the Intelligent Driver Model")),
		@variable (
				name = DrivingSkill.TIME_HEADWAY,
				type = IType.FLOAT,
				init = "1.5",
				doc = @doc ("the time gap that to the leading vehicle that the driver must maintain. "
						+ "Known as the parameter 'T' in the Intelligent Driver Model")),
		@variable (
				name = DrivingSkill.MAX_ACCELERATION,
				type = IType.FLOAT,
				init = "0.3",
				doc = @doc ("the maximum acceleration of the vehicle. "
						+ "Known as the parameter 'a' in the Intelligent Driver Model")),
		@variable (
				name = DrivingSkill.MAX_DECELERATION,
				type = IType.FLOAT,
				init = "3.0",
				doc = @doc ("the maximum deceleration of the vehicle. "
						+ "Known as the parameter 'b' in the Intelligent Driver Model")),
		@variable (
				name = DrivingSkill.DELTA_IDM,
				type = IType.FLOAT,
				init = "4.0",
				doc = @doc ("the exponent used in the computation of free-road acceleration in the Intelligent Driver Model")),
		@variable (
				name = DrivingSkill.POLITENESS_FACTOR,
				type = IType.FLOAT,
				init = "0.5",
				doc = @doc ("determines the politeness level of the vehicle when changing lanes. "
						+ "Known as the parameter 'p' in the MOBIL lane changing model")),
		@variable (
				name = DrivingSkill.MAX_SAFE_DECELERATION,
				type = IType.FLOAT,
				init = "4",
				doc = @doc ("the maximum deceleration that the vehicle is willing to induce on its back vehicle when changing lanes. "
						+ "Known as the parameter 'b_save' in the MOBIL lane changing model")),
		@variable (
				name = DrivingSkill.ACC_GAIN_THRESHOLD,
				type = IType.FLOAT,
				init = "0.2",
				doc = @doc ("""
						the minimum acceleration gain for the vehicle to switch to another lane, \
						introduced to prevent frantic lane changing. \
						Known as the parameter 'a_th' in the MOBIL lane changing model""")),
		@variable (
				name = DrivingSkill.ACC_BIAS,
				type = IType.FLOAT,
				init = "0.25",
				doc = @doc ("the bias term used for asymmetric lane changing, parameter 'a_bias' in MOBIL")),
		@variable (
				name = DrivingSkill.LC_COOLDOWN,
				type = IType.FLOAT,
				init = "4",
				doc = @doc ("the duration that a vehicle must wait before changing lanes again")),
		@variable (
				name = DrivingSkill.TIME_SINCE_LC,
				type = IType.FLOAT,
				init = "0.0",
				doc = @doc ("the elapsed time since the last lane change")),
		@variable (
				name = DrivingSkill.IGNORE_ONEWAY,
				type = IType.BOOL,
				init = "false",
				doc = @doc ("if set to `true`, the vehicle will be able to violate one-way traffic rule")),
		@variable (
				name = DrivingSkill.VIOLATING_ONEWAY,
				type = IType.BOOL,
				init = "false",
				doc = @doc ("indicates if the vehicle is moving in the wrong direction on an one-way (unlinked) road")),
		@variable (
				name = DrivingSkill.CURRENT_ROAD,
				type = IType.AGENT,
				init = "nil",
				doc = @doc ("the road which the vehicle is currently on")),
		@variable (
				name = DrivingSkill.NEXT_ROAD,
				type = IType.AGENT,
				init = "nil",
				doc = @doc ("the road which the vehicle will enter next")),
		@variable (
				name = DrivingSkill.USING_LINKED_ROAD,
				type = IType.BOOL,
				read_only = true,
				init = "false",
				doc = @doc ("indicates if the vehicle is occupying at least one lane on the linked road")),
		@variable (
				name = DrivingSkill.ALLOWED_LANES,
				type = IType.LIST,
				init = "[]",
				doc = @doc ("a list containing possible lane index values for the attribute lowest_lane")),
		@variable (
				name = DrivingSkill.LINKED_LANE_LIMIT,
				type = IType.INT,
				init = "-1",
				doc = @doc ("the maximum number of linked lanes that the vehicle can use; the default value is -1, i.e. the vehicle can use all available linked lanes")),
		@variable (
				name = DrivingSkill.LANE_CHANGE_LIMIT,
				type = IType.INT,
				init = "1",
				doc = @doc ("the maximum number of lanes that the vehicle can change during a simulation step")),
		@variable (
				name = DrivingSkill.PROBA_USE_LINKED_ROAD,
				type = IType.FLOAT,
				init = "0.0",
				doc = @doc ("probability to change to a linked lane to gain acceleration, within one second")),
		@variable (
				name = DrivingSkill.PROBA_RESPECT_PRIORITIES,
				type = IType.FLOAT,
				init = "1.0",
				doc = @doc ("probability to respect priority (right or left) laws, within one second")),
		@variable (
				name = DrivingSkill.PROBA_RESPECT_STOPS,
				type = IType.LIST,
				of = IType.FLOAT,
				init = "[]",
				doc = @doc ("probability to respect stop laws - one value for each type of stop, within one second")),
		@variable (
				name = DrivingSkill.PROBA_BLOCK_NODE,
				type = IType.FLOAT,
				init = "0.0",
				doc = @doc ("probability to block a node (do not let other vehicle cross the crossroad), within one second")),
		@variable (
				name = DrivingSkill.RIGHT_SIDE_DRIVING,
				type = IType.BOOL,
				init = "true",
				doc = @doc ("are vehicles driving on the right size of the road?")),
		@variable (
				name = DrivingSkill.DISTANCE_TO_GOAL,
				type = IType.FLOAT,
				init = "0.0",
				doc = @doc ("euclidean distance to the endpoint of the current segment")),
		@variable (
				name = DrivingSkill.DISTANCE_TO_CURRENT_TARGET,
				type = IType.FLOAT,
				init = "0.0",
				doc = @doc ("euclidean distance to the current target node")),
		@variable (
				name = DrivingSkill.SEGMENT_INDEX,
				type = IType.INT,
				init = "-1",
				doc = @doc ("current segment index of the agent on the current road ")),
		@variable (
				name = DrivingSkill.LEADING_VEHICLE,
				type = IType.AGENT,
				read_only = true,
				init = "nil",
				doc = @doc ("the vehicle which is right ahead of the current vehicle.\n"
						+ "If this is set to nil, the leading vehicle does not exist or might be very far away.")),
		@variable (
				name = DrivingSkill.LEADING_DISTANCE,
				type = IType.FLOAT,
				read_only = true,
				init = "nil",
				doc = @doc ("the distance to the leading vehicle")),
		@variable (
				name = DrivingSkill.LEADING_SPEED,
				type = IType.FLOAT,
				read_only = true,
				init = "nil",
				doc = @doc ("the speed of the leading vehicle")),
		@variable (
				name = DrivingSkill.FOLLOWER,
				type = IType.AGENT,
				init = "nil",
				doc = @doc ("the vehicle following this vehicle")) })
@SuppressWarnings ({ "unchecked", "rawtypes" })
public class DrivingSkill extends MovingSkill {

	/**
	 * The Class NewDrivingSkill.
	 */
	@skill (
			name = "driving",
			concept = { IConcept.TRANSPORT, IConcept.SKILL },
			doc = @doc ("A skill that provides driving primitives and operators"))
	public static class NewDrivingSkill extends DrivingSkill {}

	static {
		DEBUG.OFF();
	}

	/** The Constant ADVANCED_DRIVING. */
	public static final String ADVANCED_DRIVING = "advanced_driving";

	/** The Constant SAFETY_DISTANCE_COEFF. */
	public static final String SAFETY_DISTANCE_COEFF = "safety_distance_coeff";

	/** The Constant MIN_SAFETY_DISTANCE. */
	public static final String MIN_SAFETY_DISTANCE = "min_safety_distance";

	/** The Constant CURRENT_ROAD. */
	public static final String CURRENT_ROAD = "current_road";

	/** The Constant NEXT_ROAD. */
	public static final String NEXT_ROAD = "next_road";

	/** The Constant LOWEST_LANE. */
	public static final String LOWEST_LANE = "lowest_lane";

	/** The Constant DISTANCE_TO_GOAL. */
	public static final String DISTANCE_TO_GOAL = "distance_to_goal";

	/** The Constant DISTANCE_TO_CURRENT_TARGET. */
	public static final String DISTANCE_TO_CURRENT_TARGET = "distance_to_current_target";

	/** The Constant VEHICLE_LENGTH. */
	public static final String VEHICLE_LENGTH = "vehicle_length";

	/** The Constant PROBA_RESPECT_PRIORITIES. */
	public static final String PROBA_RESPECT_PRIORITIES = "proba_respect_priorities";

	/** The Constant PROBA_RESPECT_STOPS. */
	public static final String PROBA_RESPECT_STOPS = "proba_respect_stops";

	/** The Constant PROBA_BLOCK_NODE. */
	public static final String PROBA_BLOCK_NODE = "proba_block_node";

	/** The Constant PROBA_USE_LINKED_ROAD. */
	public static final String PROBA_USE_LINKED_ROAD = "proba_use_linked_road";

	/** The Constant RIGHT_SIDE_DRIVING. */
	public static final String RIGHT_SIDE_DRIVING = "right_side_driving";

	/** The Constant IGNORE_ONEWAY. */
	public static final String IGNORE_ONEWAY = "ignore_oneway";

	/** The Constant VIOLATING_ONEWAY. */
	public static final String VIOLATING_ONEWAY = "violating_oneway";

	/** The Constant ON_LINKED_ROAD. */
	public static final String ON_LINKED_ROAD = "on_linked_road";

	/** The Constant USING_LINKED_ROAD. */
	public static final String USING_LINKED_ROAD = "using_linked_road";

	/** The Constant LINKED_LANE_LIMIT. */
	public static final String LINKED_LANE_LIMIT = "linked_lane_limit";

	/** The Constant ALLOWED_LANES. */
	public static final String ALLOWED_LANES = "allowed_lanes";

	/** The Constant CURRENT_TARGET. */
	public static final String CURRENT_TARGET = "current_target";

	/** The Constant CURRENT_INDEX. */
	public static final String CURRENT_INDEX = "current_index";

	/** The Constant FINAL_TARGET. */
	public static final String FINAL_TARGET = "final_target";

	/** The Constant ACCELERATION. */
	public static final String ACCELERATION = "acceleration";

	/** The Constant MAX_ACCELERATION. */
	public static final String MAX_ACCELERATION = "max_acceleration";

	/** The Constant MAX_DECELERATION. */
	public static final String MAX_DECELERATION = "max_deceleration";

	/** The Constant TIME_HEADWAY. */
	public static final String TIME_HEADWAY = "time_headway";

	/** The Constant DELTA_IDM. */
	public static final String DELTA_IDM = "delta_idm";

	/** The Constant POLITENESS_FACTOR. */
	public static final String POLITENESS_FACTOR = "politeness_factor";

	/** The Constant MAX_SAFE_DECELERATION. */
	public static final String MAX_SAFE_DECELERATION = "max_safe_deceleration";

	/** The Constant ACC_GAIN_THRESHOLD. */
	public static final String ACC_GAIN_THRESHOLD = "acc_gain_threshold";

	/** The Constant ACC_BIAS. */
	public static final String ACC_BIAS = "acc_bias";

	/** The Constant TIME_SINCE_LC. */
	public static final String TIME_SINCE_LC = "time_since_lane_change";

	/** The Constant LC_COOLDOWN. */
	public static final String LC_COOLDOWN = "lane_change_cooldown";

	/** The Constant SPEED_COEFF. */
	public static final String SPEED_COEFF = "speed_coeff";

	/** The Constant MAX_SPEED. */
	public static final String MAX_SPEED = "max_speed";

	/** The Constant SEGMENT_INDEX. */
	public static final String SEGMENT_INDEX = "segment_index_on_road";

	/** The Constant NUM_LANES_OCCUPIED. */
	public static final String NUM_LANES_OCCUPIED = "num_lanes_occupied";

	/** The Constant LANE_CHANGE_LIMIT. */
	public static final String LANE_CHANGE_LIMIT = "lane_change_limit";

	/** The Constant LEADING_VEHICLE. */
	public static final String LEADING_VEHICLE = "leading_vehicle";

	/** The Constant LEADING_DISTANCE. */
	public static final String LEADING_DISTANCE = "leading_distance";

	/** The Constant LEADING_SPEED. */
	public static final String LEADING_SPEED = "leading_speed";

	/** The Constant FOLLOWER. */
	public static final String FOLLOWER = "follower";

	/** The Constant ACT_CHOOSE_LANE. */
	// Actions' names
	public static final String ACT_CHOOSE_LANE = "choose_lane";

	// NOTE: Due to approximations in IDM, vehicles will never have the exact
	// same location as its target.
	/** The Constant EPSILON. */
	// Therefore we consider the vehicle has reached its goal when distToGoal is
	// smaller than this threshold.
	private static final double EPSILON = 1e-2;

	/**
	 * Gets the targets.
	 *
	 * @param vehicle
	 *            the vehicle
	 * @return the targets
	 */
	public static List<IAgent> getTargets(final IAgent vehicle) {
		IPath path = (IPath) vehicle.getAttribute(vehicle.getScope(), CURRENT_PATH);
		return path == null ? null : path.getVertexList();
	}

	/**
	 * Checks if is using linked road.
	 *
	 * @param vehicle
	 *            the vehicle
	 * @return true, if is using linked road
	 */
	@getter (USING_LINKED_ROAD)
	public static boolean isUsingLinkedRoad(final IAgent vehicle) {
		final IScope scope = vehicle.getScope();
		IAgent currentRoad = (IAgent) vehicle.getAttribute(scope, CURRENT_ROAD);
		if (currentRoad == null) return false;

		int lowestLane = vehicle.getInt(scope, LOWEST_LANE);
		int numLanesCurrent = currentRoad.getInt(scope, RoadSkill.NUM_LANES);
		int numLanesOccupied = vehicle.getInt(scope, NUM_LANES_OCCUPIED);
		return lowestLane > numLanesCurrent - numLanesOccupied;
	}

	/**
	 * Prim ready to cross.
	 *
	 * @param scope
	 *            the scope
	 * @return the boolean
	 * @throws GamaRuntimeException
	 *             the gama runtime exception
	 */
	@action (
			name = "ready_to_cross",
			args = { @arg (
					name = "node",
					type = IType.AGENT,
					optional = false,
					doc = @doc ("the road node to test")),
					@arg (
							name = "new_road",
							type = IType.AGENT,
							optional = false,
							doc = @doc ("the road to test")) },
			doc = @doc (
					value = "action to test if the vehicle cross a road node to move to a new road",
					returns = "true if the vehicle can cross the road node, false otherwise",
					examples = { @example ("do ready_to_cross(node: a_node, new_road: a_road);") }))
	public Boolean primReadyToCross(final IScope scope) throws GamaRuntimeException {
		IAgent vehicle = getCurrentAgent(scope);
		IAgent node = (IAgent) scope.getArg("node", Types.AGENT);
		IAgent road = (IAgent) scope.getArg("new_road", Types.AGENT);
		return readyToCross(scope, vehicle, node, road);
	}

	/**
	 * Prim test next road.
	 *
	 * @param scope
	 *            the scope
	 * @return the boolean
	 * @throws GamaRuntimeException
	 *             the gama runtime exception
	 */
	@action (
			name = "test_next_road",
			args = { @arg (
					name = "new_road",
					type = IType.AGENT,
					optional = false,
					doc = @doc ("the road to test")) },
			doc = @doc (
					value = "action to test if the vehicle can take the given road",
					returns = "true (the vehicle can take the road) or false (the vehicle cannot take the road)",
					examples = { @example ("do test_next_road(new_road: a_road);") }))
	public Boolean primTestNextRoad(final IScope scope) throws GamaRuntimeException {
		return true;
	}

	/**
	 * Check if the vehicle is ready to cross the intersection to get to a new road, concerning: 1. Traffic lights 2.
	 * Other vehicles coming from other incoming roads
	 *
	 * @param scope
	 * @param newRoad
	 * @return true if ready, false otherwise
	 *
	 * @throws GamaRuntimeException
	 */
	public static Boolean readyToCross(final IScope scope, final IAgent vehicle, final IAgent node,
			final IAgent newRoad) throws GamaRuntimeException {
		double vehicleLength = vehicle.getFloat(scope, VEHICLE_LENGTH);
		ISpecies context = vehicle.getSpecies();

		// additional conditions to cross the intersection, defined by the user
		IStatement.WithArgs actionTNR = context.getAction("test_next_road");
		Arguments argsTNR = new Arguments();
		argsTNR.put("new_road", GAML.getExpressionDescriptionFactory().createConstantNoCache(newRoad));
		actionTNR.setRuntimeArgs(scope, argsTNR);
		if (!(Boolean) actionTNR.executeOn(scope)) return false;

		IAgent currentRoad = (IAgent) vehicle.getAttribute(scope, CURRENT_ROAD);
		// Don't need to do these checks if the vehicle was just initialized
		if (currentRoad != null) {
			// Check traffic lights
			List<List> stops = (List<List>) node.getAttribute(scope, RoadNodeSkill.STOP);
			// TODO: it is wrong to rescale proba of 1.0 wrt time step
			// List<Double> probasRespectStops = new ArrayList<>();
			// double timeStep =
			// scope.getSimulation().getClock().getStepInSeconds();
			// for (double p : getProbasRespectStops(vehicle)) {
			// probasRespectStops.add(rescaleProba(p, timeStep));
			// }
			List<Double> probasRespectStops = (List<Double>) vehicle.getAttribute(scope, PROBA_RESPECT_STOPS);
			for (int i = 0; i < stops.size(); i++) {
				Boolean stop = stops.get(i).contains(currentRoad);
				if (stop && (probasRespectStops.size() <= i || Random.opFlip(scope, probasRespectStops.get(i))))
					return false;
			}

			// Check for vehicles blocking at intersection
			// road node blocking information, which is a map: vehicle -> list
			// of blocked roads
			Map<IAgent, List<IAgent>> blockInfo =
					(Map<IAgent, List<IAgent>>) node.getAttribute(scope, RoadNodeSkill.BLOCK);
			Collection<IAgent> blockingVehicles = new LinkedHashSet<>(blockInfo.keySet());
			// check if any blocking vehicle has moved
			for (IAgent otherVehicle : blockingVehicles) {
				if (!otherVehicle.getLocation().equals(node.getLocation())) { blockInfo.remove(otherVehicle); }
			}
			// find if current road is blocked by any vehicle
			for (List<IAgent> blockedRoads : blockInfo.values()) {
				if (blockedRoads.contains(currentRoad)) return false;
			}

			// TODO: it is wrong to rescale proba of 1.0 wrt time step
			// double probaRespectPriorities =
			// rescaleProba(getProbaRespectPriorities(vehicle), timeStep);
			double probaRespectPriorities = vehicle.getFloat(scope, PROBA_RESPECT_PRIORITIES);
			if (!Random.opFlip(scope, probaRespectPriorities)) return true;

			Boolean rightSide = vehicle.getBool(scope, RIGHT_SIDE_DRIVING);
			List<IAgent> priorityRoads = (List<IAgent>) node.getAttribute(scope, RoadNodeSkill.PRIORITY_ROADS);
			boolean onPriorityRoad = priorityRoads != null && priorityRoads.contains(currentRoad);

			// ab is the line representing the direction of the vehicle
			// when moving from the current road to the next road
			List<IPoint> pts = currentRoad.getGeometry().getPoints();
			IPoint a = pts.get(pts.size() - 2); // starting point of last
			// segment of current road
			IPoint b = newRoad.getGeometry().getPoints().get(1); // end point
			// of first
			// segment
			// of new
			// road

			// Why is 0.5 a lower bound??
			double speed = Math.max(0.5, vehicle.getFloat(scope, IKeyword.SPEED));
			double safetyDistCoeff = vehicle.getFloat(scope, SAFETY_DISTANCE_COEFF);
			double distToNode = vehicle.getFloat(scope, DISTANCE_TO_CURRENT_TARGET);
			List<IAgent> roadsIn = (List) node.getAttribute(scope, RoadNodeSkill.ROADS_IN);
			for (IAgent otherInRoad : roadsIn) {
				if (otherInRoad == currentRoad) { continue; }
				List<IPoint> otherPts = otherInRoad.getGeometry().getPoints();
				// Starting point of last segment of other incoming road
				IPoint p = otherPts.get(otherPts.size() - 2);
				// Check if this road is on the right or left side of the
				// current vehicle's moving direction
				int side = Utils.sideOfPoint(a, b, p);
				boolean otherRoadIsPriortized = priorityRoads != null && priorityRoads.contains(otherInRoad);
				boolean hasPriority = onPriorityRoad && !otherRoadIsPriortized;
				boolean shouldRespectPriority = !onPriorityRoad && otherRoadIsPriortized;
				// be careful of vehicles coming from the right/left side
				if (!hasPriority && (shouldRespectPriority || rightSide && side < 0 || !rightSide && side > 0)) {
					for (OrderedBidiMap<IAgent, Double> vehicleOrderMap : (List<OrderedBidiMap<IAgent, Double>>) otherInRoad
							.getAttribute(scope, RoadSkill.VEHICLE_ORDERING)) {
						// The vehicle closest to the end of the road
						OrderedBidiMap<Double, IAgent> distMap = vehicleOrderMap.inverseBidiMap();
						if (distMap.isEmpty()) { continue; }
						double otherDistToNode = distMap.lastKey();
						IAgent otherVehicle = distMap.get(otherDistToNode);
						if (otherVehicle == null || otherVehicle.dead()) { continue; }
						double otherVehicleLength = otherVehicle.getFloat(scope, VEHICLE_LENGTH);
						double otherSpeed = otherVehicle.getFloat(scope, IKeyword.SPEED);
						if (otherVehicle.getAttribute(scope, CURRENT_TARGET) != node) {
							// Other vehicle is actually going away from the
							// intersection
							otherSpeed = -otherSpeed;
						}
						double gap = distToNode + otherDistToNode - (vehicleLength / 2 + otherVehicleLength / 2);

						if (otherVehicle.getFloat(scope, IKeyword.SPEED) > 0.0
								&& 0.5 + safetyDistCoeff * Math.max(0, speed - otherSpeed) > gap)
							return false;
					}
				}
			}
		}
		return true;
	}

	/**
	 * Prim compute path.
	 *
	 * @param scope
	 *            the scope
	 * @return the i path
	 * @throws GamaRuntimeException
	 *             the gama runtime exception
	 */
	@action (
			name = "compute_path",
			args = { @arg (
					name = "graph",
					type = IType.GRAPH,
					of = IType.GEOMETRY,
					index = IType.GEOMETRY,
					optional = false,
					doc = @doc ("the graph representing the road network")),
					@arg (
							name = "target",
							type = IType.AGENT,
							optional = true,
							doc = @doc ("the target node to reach")),
					@arg (
							name = "source",
							type = IType.AGENT,
							optional = true,
							doc = @doc ("the source node (optional, if not defined, closest node to the agent location)")),
					@arg (
							name = "nodes",
							type = IType.LIST,
							of = IType.GEOMETRY,
							optional = true,
							doc = @doc ("the nodes forming the resulting path")) },
			doc = @doc (
					value = "Action to compute the shortest path to the target node, or shortest path based on the provided list of nodes",
					returns = "the computed path, or nil if no valid path is found",
					comment = "either `nodes` or `target` must be specified",
					examples = { @example ("do compute_path(graph: road_network, target: target_node);"),
							@example ("do compute_path(graph: road_network, nodes: [node1, node5, node10]);") }))
	public IPath primComputePath(final IScope scope) throws GamaRuntimeException {
		IGraph graph = (IGraph) scope.getArg("graph", Types.GRAPH);
		IList<IAgent> nodes = (IList) scope.getArg("nodes", Types.LIST);
		IAgent target = (IAgent) scope.getArg("target", Types.AGENT);
		IAgent source = (IAgent) scope.getArg("source", Types.AGENT);

		IAgent vehicle = getCurrentAgent(scope);
		IPath path;

		// allow reverse travel on road to compute path for agents on road side
		// only
		if (vehicle.getBool(scope, IGNORE_ONEWAY)) { graph.setDirected(false); }

		if (target != null) {
			if (!graph.vertexSet().contains(target))
				throw GamaRuntimeException.error(target.getName() + " must be a vertex in the given graph", scope);

			if (source == null) {
				source = (IAgent) SpatialQueries.closest_to(scope, graph.getVertices(), vehicle);
			} else if (!graph.vertexSet().contains(source))
				throw GamaRuntimeException.error(source.getName() + " must be a vertex in the given graph", scope);
			path = graph.getPathComputer().computeShortestPathBetween(scope, source, target);
		} else if (nodes != null && !nodes.isEmpty()) {
			source = nodes.firstValue(scope);
			target = nodes.lastValue(scope);
			IList edges = GamaListFactory.create();
			for (int i = 0; i < nodes.size() - 1; i++) {
				List<Object> interEdges =
						graph.getPathComputer().computeBestRouteBetween(scope, nodes.get(i), nodes.get(i + 1));
				edges.addAll(interEdges);
			}
			path = GamaPathFactory.createFrom(graph, source, target, edges);
		} else
			throw GamaRuntimeException.error("one of `nodes` or `target` must be non nil", scope);

		// restore graph direction
		graph.setDirected(true);

		if (path != null && !path.getEdgeGeometry().isEmpty()) {
			setPathAndDrivingStates(scope, vehicle, path);
			return path;
		}
		clearDrivingStates(scope);
		return null;
	}

	/**
	 * Sets the current path of the vehicle together with the driving states that go with it: relocation at the start of
	 * the path, reset of the current index and assignment of the current and final targets. Setting the path alone is
	 * not enough: models typically gate their movement reflex on {@code final_target != nil} after calling
	 * {@code compute_path}, and the moving primitives expect a current target from the first step on.
	 * <p>
	 * This restores the side effects of the removed {@code setCurrentPath} helper, which were silently dropped when
	 * the forwarding hooks were replaced by direct scoped attribute access.
	 */
	private void setPathAndDrivingStates(final IScope scope, final IAgent vehicle, final IPath path) {
		vehicle.setAttribute(scope, CURRENT_PATH, path);
		if (path == null) {
			return;
		}
		final IAgent source = (IAgent) path.getStartVertex();
		final IAgent target = (IAgent) path.getEndVertex();
		vehicle.setLocation(source.getLocation());
		vehicle.setInt(scope, CURRENT_INDEX, -1);
		vehicle.setAttribute(scope, CURRENT_TARGET, path.getVertexList().get(0));
		vehicle.setAttribute(scope, FINAL_TARGET, target);
		// Orient the vehicle along its first path segment while setting the path, so a vehicle that
		// has not started moving yet (e.g. queued at a signal) visually faces its road instead of
		// keeping the random heading from its creation.
		final IList<?> vertices = path.getVertexList();
		if (vertices.size() > 1) {
			final IPoint next = ((IAgent) vertices.get(1)).getLocation();
			final IPoint start = source.getLocation();
			if (!start.equals(next)) {
				final Double initHeading =
						getTopology(vehicle).directionInDegreesTo(vehicle.getScope(), start, next);
				if (initHeading != null) {
					vehicle.setFloat(scope, IKeyword.HEADING, initHeading);
				}
			}
		}
	}

	/**
	 * Prim drive random.
	 *
	 * @param scope
	 *            the scope
	 * @throws GamaRuntimeException
	 *             the gama runtime exception
	 */
	@action (
			name = "drive_random",
			args = { @arg (
					name = "graph",
					type = IType.GRAPH,
					of = IType.GEOMETRY,
					index = IType.GEOMETRY,
					optional = false,
					doc = @doc ("a graph representing the road network")),
					@arg (
							name = "proba_roads",
							type = IType.MAP,
							of = IType.FLOAT,
							index = IType.AGENT,
							optional = true,
							doc = @doc ("a map containing for each road (key), the probability to be selected as next road (value)")) },
			doc = @doc (
					value = "drive on a road network, selecting the next road randomly",
					examples = { @example ("do drive_random(graph: road_network);") }))
	public boolean primDriveRandom(final IScope scope) throws GamaRuntimeException {
		IAgent vehicle = getCurrentAgent(scope);
		GamaSpatialGraph graph = (GamaSpatialGraph) scope.getArg("graph", Types.GRAPH);
		Map<IAgent, Double> roadProba = (Map) scope.getArg("proba_roads", Types.MAP);
		if (graph == null) throw GamaRuntimeException.error("The parameter `graph` must be set", scope);

		IAgent initNode = null;
		// initialize starting location
		if (vehicle.getAttribute(scope, CURRENT_ROAD) == null) {
			IList<IShape> nodes = graph.getVertices();
			IShape shape = SpatialQueries.closest_to(scope, nodes, vehicle);
			initNode = shape.getAgent();
			// Route through the setLocation setter hook (not the scoped attribute API): the raw
			// attribute write bypasses the @setter(LOCATION) hook that recomputes the heading.
			setLocation(vehicle, initNode.getLocation());
			vehicle.setAttribute(scope, CURRENT_TARGET, initNode);
			vehicle.setAttribute(scope, NEXT_ROAD, chooseNextRoadRandomly(scope, graph, initNode, roadProba));
		}

		return moveAcrossRoads(scope, true, graph, roadProba);
	}

	/**
	 * Prim drive.
	 *
	 * @param scope
	 *            the scope
	 * @throws GamaRuntimeException
	 *             the gama runtime exception
	 */
	@action (
			name = "drive",
			doc = @doc (
					value = "action to drive toward the target",
					examples = { @example ("do drive();") }))
	public boolean primDrive(final IScope scope) throws GamaRuntimeException {
		IAgent vehicle = getCurrentAgent(scope);
		IPath path = (IPath) vehicle.getAttribute(scope, CURRENT_PATH);
		if (path == null) {
			String msg = String.format(
					"%s is not driving because it has not been assigned a valid path. "
							+ "The action `compute_path` might have been used with the same source and target node.",
					vehicle.getName());
			throw GamaRuntimeException.warning(msg, scope);
		}
		// Initialize the first road
		if (vehicle.getInt(scope, CURRENT_INDEX) == -1) {
			vehicle.setAttribute(scope, NEXT_ROAD, path.getEdgeList().get(0));
		}
		return moveAcrossRoads(scope, false, null, null);
	}

	/**
	 * Prim on entering new road.
	 *
	 * @param scope
	 *            the scope
	 * @throws GamaRuntimeException
	 *             the gama runtime exception
	 */
	@action (
			name = "on_entering_new_road",
			doc = @doc ("override this if you want to do something when the vehicle enters a new road (e.g. adjust parameters)"))
	public void primOnEnteringNewRoad(final IScope scope) throws GamaRuntimeException {
		// user-defined
	}

	/**
	 * Prim external factor on remaining time.
	 *
	 * @param scope
	 *            the scope
	 * @return the double
	 * @throws GamaRuntimeException
	 *             the gama runtime exception
	 */
	@action (
			name = "external_factor_impact",
			args = { @arg (
					name = "new_road",
					type = IType.AGENT,
					optional = false,
					doc = @doc ("the road on which to the vehicle wants to go")),
					@arg (
							name = "remaining_time",
							type = IType.FLOAT,
							optional = false,
							doc = @doc ("the remaining time")) },
			doc = @doc (
					value = "action that allows to define how the remaining time is impacted by external factor",
					returns = "the remaining time",
					examples = { @example ("do external_factor_impact(new_road: a_road, remaining_time: 0.5);") }))
	public Double primExternalFactorOnRemainingTime(final IScope scope) throws GamaRuntimeException {
		return scope.getFloatArg("remaining_time");
	}

	/**
	 * Prim unregister.
	 *
	 * @param scope
	 *            the scope
	 * @throws GamaRuntimeException
	 *             the gama runtime exception
	 */
	@action (
			name = "unregister",
			doc = @doc (
					value = "remove the vehicle from its current roads",
					examples = { @example ("do unregister();") }))
	public boolean primUnregister(final IScope scope) throws GamaRuntimeException {
		IAgent vehicle = getCurrentAgent(scope);
		return unregister(scope, vehicle);
	}

	/**
	 * Prim choose lane.
	 *
	 * @param scope
	 *            the scope
	 * @return the integer
	 * @throws GamaRuntimeException
	 *             the gama runtime exception
	 */
	@action (
			name = ACT_CHOOSE_LANE,
			args = { @arg (
					name = "new_road",
					type = IType.AGENT,
					optional = false,
					doc = @doc ("the new road that's the vehicle is going to enter")) },
			doc = @doc (
					value = """
							Override this if you want to manually choose a lane when entering new road. \
							By default, the vehicle tries to stay in the current lane. \
							If the new road has fewer lanes than the current one and the current lane index is too big, \
							it tries to enter the most uppermost lane.""",
					returns = "an integer representing the lane index"))
	public Integer primChooseLane(final IScope scope) throws GamaRuntimeException {
		IAgent newRoad = (IAgent) scope.getArg("new_road", Types.AGENT);
		int numRoadLanes = newRoad.getInt(scope, RoadSkill.NUM_LANES);
		IAgent vehicle = getCurrentAgent(scope);
		int numLanesOccupied = vehicle.getInt(scope, NUM_LANES_OCCUPIED);
		int currentLowestLane = vehicle.getInt(scope, LOWEST_LANE);
		int linkedLaneLimit = Utils.computeLinkedLaneLimit(vehicle, newRoad);
		return Math.min(currentLowestLane, numRoadLanes + linkedLaneLimit - numLanesOccupied);
	}

	/**
	 * Select a random road among the outward edges of a given intersection node
	 *
	 * @param scope
	 * @param graph
	 *            the graph on which the vehicle is driving
	 * @param node
	 *            the intersection node whose outward edges will be considered
	 * @param roadProba
	 *            a map that specifies probabilities of choosing certain roads
	 * @return the selected road
	 */
	private IAgent chooseNextRoadRandomly(final IScope scope, final GamaSpatialGraph graph, final IAgent node,
			final Map<IAgent, Double> roadProba) {
		IAgent vehicle = getCurrentAgent(scope);

		IList<IAgent> possibleRoads = GamaListFactory.create();
		possibleRoads.addAll((List<IAgent>) node.getAttribute(scope, RoadNodeSkill.ROADS_OUT));
		if (vehicle.getBool(scope, IGNORE_ONEWAY)) {
			possibleRoads.addAll((List<IAgent>) node.getAttribute(scope, RoadNodeSkill.ROADS_IN));
			possibleRoads.remove(vehicle.getAttribute(scope, CURRENT_ROAD));
		}
		// Only consider roads in the specified graph
		possibleRoads.removeIf(r -> !graph.getEdges().contains(r));

		if (possibleRoads.isEmpty()) return null;
		if (possibleRoads.size() == 1) return possibleRoads.get(0);
		if (roadProba == null || roadProba.isEmpty()) return possibleRoads.anyValue(scope);
		IList<Double> distribution = GamaListFactory.create(Types.FLOAT);
		for (IAgent r : possibleRoads) {
			Double val = roadProba.get(r);
			distribution.add(val == null ? 0.0 : val);
		}
		return possibleRoads.get(Random.opRndChoice(scope, distribution));
	}

	/**
	 * Blocks vehicles crossing a given intersection from other roads, except the old road and the linked road of the
	 * new one. e.g. think of a vehicle running a redlight at a four-way junction
	 *
	 * @param scope
	 * @param currentRoad
	 *            the old road of the vehicle
	 * @param newRoad
	 *            the new road of the vehicle
	 * @param node
	 *            the intersection node whose blocking info will be updated
	 */
	public void blockIntersection(final IScope scope, final IAgent currentRoad, final IAgent newRoad,
			final IAgent node) {
		List<IAgent> inRoads = (List<IAgent>) node.getAttribute(scope, RoadNodeSkill.ROADS_IN);
		if (inRoads.size() <= 1) return;
		// list of the roads that will be blocked by this vehicle
		List<IAgent> blockedRoads = GamaListFactory.create(Types.AGENT);
		for (IAgent road : inRoads) {
			// do not block the linked road associated to the new road
			if (!road.getLocation().equals(newRoad.getLocation())) { blockedRoads.add(road); }
		}
		if (!blockedRoads.isEmpty()) {
			IAgent vehicle = getCurrentAgent(scope);
			Map<IAgent, List<IAgent>> blockInfo =
					(Map<IAgent, List<IAgent>>) node.getAttribute(scope, RoadNodeSkill.BLOCK);
			blockInfo.put(vehicle, blockedRoads);
		}
	}

	/**
	 * Updates the `vehicle_ordering` map with the new distance to target
	 *
	 * @param scope
	 * @param newLowestLane
	 *            the new lowest lane of the vehicle
	 * @param newDistToCurrentTarget
	 *            the new distance to the vehicle's current target
	 */
	private void updateVehicleOrdering(final IScope scope, final int newLowestLane,
			final double newDistToCurrentTarget) {
		IAgent vehicle = getCurrentAgent(scope);
		int numLanesOccupied = vehicle.getInt(scope, NUM_LANES_OCCUPIED);
		int currentLowestLane = vehicle.getInt(scope, LOWEST_LANE);

		// Get all occupying lanes using `lowest_lane` and `num_lanes_occupied`
		Set<Integer> oldLanes = IntStream.range(currentLowestLane, currentLowestLane + numLanesOccupied).boxed()
				.collect(Collectors.toCollection(LinkedHashSet::new));
		Set<Integer> newLanes = IntStream.range(newLowestLane, newLowestLane + numLanesOccupied).boxed()
				.collect(Collectors.toCollection(LinkedHashSet::new));

		IAgent correctRoad = (IAgent) vehicle.getAttribute(scope, CURRENT_ROAD);
		int numLanesCorrect = correctRoad.getInt(scope, RoadSkill.NUM_LANES);
		double dist;
		for (int lane : oldLanes) { RoadSkill.getVehicleOrderingMap(scope, correctRoad, lane).remove(vehicle); }
		for (int lane : newLanes) {
			if (lane < numLanesCorrect) {
				dist = newDistToCurrentTarget;
			} else {
				dist = RoadSkill.getTotalLength(correctRoad) - newDistToCurrentTarget;
			}
			RoadSkill.getVehicleOrderingMap(scope, correctRoad, lane).put(vehicle, dist);
		}
		vehicle.setFloat(scope, DISTANCE_TO_CURRENT_TARGET, newDistToCurrentTarget);
		vehicle.setInt(scope, LOWEST_LANE, newLowestLane);
	}

	/**
	 * Move across roads.
	 *
	 * @param scope
	 *            the scope
	 * @param isDrivingRandomly
	 *            the is driving randomly
	 * @param graph
	 *            the graph
	 * @param roadProba
	 *            the road proba
	 */
	private boolean moveAcrossRoads(final IScope scope, final boolean isDrivingRandomly, final GamaSpatialGraph graph,
			final Map<IAgent, Double> roadProba) {
		IAgent vehicle = getCurrentAgent(scope);
		ISpecies context = vehicle.getSpecies();
		if (GamaExecutorService.getParallelism(scope, context.getConcurrency(), GamaExecutorService.Caller.SPECIES) > 0)
			throw GamaRuntimeException.error("""
					Driving agents cannot be scheduled in parallel. \
					Remove or disable the species' parallel facet.""", scope);

		IStatement.WithArgs actionImpactEF = context.getAction("external_factor_impact");
		Arguments argsEF = new Arguments();

		IAgent finalTarget = (IAgent) vehicle.getAttribute(scope, FINAL_TARGET);
		Pair<Integer, Double> laneAndAccPair;
		double remainingTime = scope.getSimulation().getClock().getStepInSeconds();
		int cnt = 0;
		while (remainingTime > 0) {
			cnt += 1;
			IPoint loc = vehicle.getLocation();
			IAgent currentTarget = (IAgent) vehicle.getAttribute(scope, CURRENT_TARGET);
			IPoint targetLoc = currentTarget.getLocation();

			if (!isDrivingRandomly && vehicle.getInt(scope,
					CURRENT_INDEX) == ((IPath) vehicle.getAttribute(scope, CURRENT_PATH)).getEdgeList().size() - 1
					&& loc.equals(finalTarget.getLocation())) { // Final node in
				// path
				clearDrivingStates(scope);
				return true;
			}
			if (loc.equals(targetLoc)) { // Intermediate node in path
				IAgent newRoad = (IAgent) vehicle.getAttribute(scope, NEXT_ROAD);
				if (newRoad == null) {
					// Only raise the error if the modeler didn't do anything
					// about the deadend
					// right when the vehicle reached it
					if (cnt > 1) return true;
					String reason = isDrivingRandomly ? "which has no outgoing roads"
							: "because it has reached the end of the path";
					throw GamaRuntimeException.warning(
							vehicle.getName() + " stopped at " + currentTarget.getName() + ", " + reason, scope);
				}
				IPoint srcNodeLoc = ((IAgent) newRoad.getAttribute(scope, RoadSkill.SOURCE_NODE)).getLocation();
				boolean violatingOneway = !loc.equals(srcNodeLoc);
				// check traffic lights and vehicles coming from other roads
				if (!readyToCross(scope, vehicle, currentTarget, newRoad)) {
					vehicle.setFloat(scope, IKeyword.SPEED, 0.0);
					return true;
				}

				// Choose a lane on the new road
				IStatement.WithArgs actionCL = context.getAction(ACT_CHOOSE_LANE);
				Arguments argsCL = new Arguments();
				argsCL.put("new_road", GAML.getExpressionDescriptionFactory().createConstantNoCache(newRoad));
				actionCL.setRuntimeArgs(scope, argsCL);
				int lowestLane = (int) actionCL.executeOn(scope);
				laneAndAccPair = MOBIL.chooseLane(scope, vehicle, newRoad, lowestLane);
				if (laneAndAccPair == null) return false;
				double newAccel = laneAndAccPair.getRight();
				double newSpeed = computeSpeed(scope, newAccel, newRoad);
				// Check if it is possible to move onto the new road
				if (newSpeed == 0.0) {
					// TODO: this should happen once
					// double probaBlock =
					// rescaleProba(getProbaBlockNode(vehicle), timeStep);
					vehicle.setFloat(scope, IKeyword.SPEED, newSpeed);
					double probaBlock = vehicle.getFloat(scope, PROBA_BLOCK_NODE);
					boolean goingToBlock = Random.opFlip(scope, probaBlock);
					IAgent currentRoad = (IAgent) vehicle.getAttribute(scope, CURRENT_ROAD);
					if (currentRoad != null && goingToBlock) {
						blockIntersection(scope, currentRoad, newRoad, currentTarget);
					}
					return true;
				}
				IStatement.WithArgs actionOnNewRoad = context.getAction("on_entering_new_road");
				actionOnNewRoad.executeOn(scope);

				// external factor that affects remaining time when entering a
				// new road
				argsEF.put("remaining_time",
						GAML.getExpressionDescriptionFactory().createConstantNoCache(remainingTime));
				argsEF.put("new_road", GAML.getExpressionDescriptionFactory().createConstantNoCache(newRoad));
				actionImpactEF.setRuntimeArgs(scope, argsEF);
				remainingTime = (Double) actionImpactEF.executeOn(scope);
				if (remainingTime <= 0.0) return false;

				// Find the new next road in advance in order to look for
				// leaders further ahead
				IAgent newTarget;
				IAgent nextNextRoad;
				if (!isDrivingRandomly) {
					int newEdgeIdx = vehicle.getInt(scope, CURRENT_INDEX) + 1;
					newTarget = getTargets(vehicle).get(newEdgeIdx + 1);
					IPath path = (IPath) vehicle.getAttribute(scope, CURRENT_PATH);
					if (newEdgeIdx < path.getEdgeList().size() - 1) {
						nextNextRoad = (IAgent) path.getEdgeList().get(newEdgeIdx + 1);
					} else {
						nextNextRoad = null;
					}
					vehicle.setInt(scope, CURRENT_INDEX, newEdgeIdx);
				} else {
					newTarget = (IAgent) newRoad.getAttribute(scope,
							!violatingOneway ? RoadSkill.TARGET_NODE : RoadSkill.SOURCE_NODE);
					nextNextRoad = chooseNextRoadRandomly(scope, graph, newTarget, roadProba);
				}
				vehicle.setAttribute(scope, NEXT_ROAD, nextNextRoad);
				vehicle.setAttribute(scope, CURRENT_TARGET, newTarget);
				vehicle.setBool(scope, VIOLATING_ONEWAY, violatingOneway);

				unregister(scope, vehicle);
				int newLane = laneAndAccPair.getLeft();
				RoadSkill.register(scope, vehicle, newRoad, newLane);
			} else {
				IAgent currentRoad = (IAgent) vehicle.getAttribute(scope, CURRENT_ROAD);
				int lowestLane = vehicle.getInt(scope, LOWEST_LANE);
				laneAndAccPair = MOBIL.chooseLane(scope, vehicle, currentRoad, lowestLane);
			}
			int lowestLane = laneAndAccPair.getLeft();
			double accel = laneAndAccPair.getRight();
			remainingTime = moveAcrossSegments(scope, accel, remainingTime, lowestLane);
		}

		return true;
	}

	/**
	 * Prim force move.
	 *
	 * @param scope
	 *            the scope
	 * @throws GamaRuntimeException
	 *             the gama runtime exception
	 */
	@action (
			name = "force_move",
			args = { @arg (
					name = "lane",
					type = IType.INT,
					optional = false,
					doc = @doc ("the lane on which to make the agent move")),
					@arg (
							name = ACCELERATION,
							type = IType.FLOAT,
							optional = false,
							doc = @doc ("acceleration of the vehicle")),
					@arg (
							name = "time",
							type = IType.FLOAT,
							optional = false,
							doc = @doc ("time of move")) },
			doc = @doc (
					value = "move the vehicle on the selected lane using the given acceleration and duration",
					examples = { @example ("do force_move(lane: 0, acceleration: 1.0, time: 1.0);") }))
	public double primForceMove(final IScope scope) throws GamaRuntimeException {
		Integer lane = scope.getIntArg("lane");
		Double acc = scope.getFloatArg(ACCELERATION);
		Double time = scope.getFloatArg("time");
		return moveAcrossSegments(scope, acc, time, lane);
	}

	/**
	 * Moves the vehicle from segment to segment on the current road.
	 *
	 * @param scope
	 * @param accel
	 *            acceleration
	 * @param time
	 *            the amount of time available to move
	 * @param newLowestLane
	 *            the lane to move on
	 * @return the remaining amount of time in the simulation step
	 */
	public double moveAcrossSegments(final IScope scope, final double accel, final double time,
			final int newLowestLane) {
		IAgent vehicle = getCurrentAgent(scope);
		IAgent currentRoad = (IAgent) vehicle.getAttribute(scope, CURRENT_ROAD);
		IAgent currentTarget = (IAgent) vehicle.getAttribute(scope, CURRENT_TARGET);
		int currentSegment = vehicle.getInt(scope, SEGMENT_INDEX);
		double distToGoal = vehicle.getFloat(scope, DISTANCE_TO_GOAL);
		boolean violatingOneway = vehicle.getBool(scope, VIOLATING_ONEWAY);
		IPoint loc = vehicle.getLocation();

		double speed = vehicle.getFloat(scope, IKeyword.SPEED);
		double distMoved, newSpeed;
		if (speed == 0.0 && accel == 0.0) // Not moving at all
			return 0.0;
		if (speed + accel * time < 0.0) {
			// Special case when there is a stopped vehicle or traffic light
			// causing the speed to have a negative value,
			// and we don't want the vehicle to move backwards
			distMoved = -0.5 * Math.pow(speed, 2) / accel;
			newSpeed = 0.0;
		} else {
			distMoved = speed * time + 0.5 * accel * Math.pow(time, 2);
			newSpeed = computeSpeed(scope, accel, currentRoad);
		}

		double remainingDist = distMoved;
		Coordinate coords[] = currentRoad.getInnerGeometry().getCoordinates();
		IPoint endPt = !violatingOneway ? GamaPointFactory.create(coords[currentSegment + 1])
				: GamaPointFactory.create(coords[currentSegment]);
		while (remainingDist >= distToGoal || distToGoal < EPSILON) {
			if (endPt.equals(currentTarget.getLocation())) {
				// Return to the main loop in `drive` to continue moving across the intersection.
				// Use setLocation only when the position actually changes (it also updates heading).
				// When distToGoal < EPSILON the vehicle is already at endPt so setLocation would
				// compute atan2(0,0)=0 — in that case set heading explicitly from the segment coords.
				if (distToGoal >= EPSILON) {
					// Park at loc (current segment start) first so that setLocation computes
					// heading along this segment rather than from the step-start position.
					if (!loc.equals(vehicle.getLocation())) { vehicle.setLocation(loc); }
					// Route through the setLocation setter hook so the heading is recomputed
					// (the scoped attribute API write bypasses the @setter(LOCATION) hook).
					setLocation(vehicle, endPt);
				} else {
					vehicle.setLocation(endPt);
					final IPoint segStart = !violatingOneway ? GamaPointFactory.create(coords[currentSegment])
							: GamaPointFactory.create(coords[currentSegment + 1]);
					final Double segHeading =
							getTopology(vehicle).directionInDegreesTo(vehicle.getScope(), segStart, endPt);
					if (segHeading != null) { vehicle.setFloat(scope, IKeyword.HEADING, segHeading); }
				}
				vehicle.setFloat(scope, DISTANCE_TO_GOAL, 0.0);
				vehicle.setFloat(scope, DISTANCE_TO_CURRENT_TARGET, 0.0);
				updateVehicleOrdering(scope, newLowestLane, 0.0);
				return distToGoal < EPSILON ? time : time - distToGoal / newSpeed;
			}
			// Move to a new segment
			remainingDist -= distToGoal;
			loc = endPt;
			currentSegment = !violatingOneway ? currentSegment + 1 : currentSegment - 1;
			endPt = !violatingOneway ? GamaPointFactory.create(coords[currentSegment + 1])
					: GamaPointFactory.create(coords[currentSegment]);
			distToGoal =
					((List<Double>) currentRoad.getAttribute(scope, RoadSkill.SEGMENT_LENGTHS)).get(currentSegment);
		}

		double ratio = remainingDist / distToGoal;
		double newX = loc.getX() + ratio * (endPt.getX() - loc.getX());
		double newY = loc.getY() + ratio * (endPt.getY() - loc.getY());
		// When the vehicle has crossed one or more segments during this step, agent.getLocation()
		// is still the step-start position, not the start of the current segment. setLocation uses
		// agent.getLocation() as oldLocation for heading computation, so we first park the agent
		// silently at loc (the current segment start) so the heading is computed along this segment.
		if (!loc.equals(vehicle.getLocation())) { vehicle.setLocation(loc); }
		// Route through the setLocation setter hook so the heading is recomputed
		// (the scoped attribute API write bypasses the @setter(LOCATION) hook).
		// Route through the setLocation setter hook so the heading is recomputed
		// (the scoped attribute API write bypasses the @setter(LOCATION) hook).
		setLocation(vehicle, GamaPointFactory.create(newX, newY));
		vehicle.setFloat(scope, IKeyword.SPEED, newSpeed);
		vehicle.setAttribute(scope, ACCELERATION, accel);
		vehicle.setFloat(scope, DISTANCE_TO_GOAL, distToGoal - remainingDist);
		vehicle.setInt(scope, SEGMENT_INDEX, currentSegment);

		updateVehicleOrdering(scope, newLowestLane, vehicle.getFloat(scope, DISTANCE_TO_CURRENT_TARGET) - distMoved);
		return 0.0;
	}

	/**
	 * Computes the speed of the vehicle with respect to its acceleration, its maximum speed and the speed limit of the
	 * current road.
	 *
	 * @param scope
	 * @param acceleration
	 *            the acceleration for this simulation step
	 * @param road
	 *            the road which the vehicle is on
	 * @return the resulting speed
	 */
	private double computeSpeed(final IScope scope, final double acceleration, final IAgent road) {
		IAgent vehicle = getCurrentAgent(scope);

		double dt = scope.getSimulation().getClock().getStepInSeconds();
		double speed = vehicle.getFloat(scope, IKeyword.SPEED) + acceleration * dt;
		return Math.max(0.0, speed);
	}

	/**
	 * Clears information after the vehicle has reached the final target in its path
	 *
	 * @param scope
	 */
	private void clearDrivingStates(final IScope scope) {
		IAgent vehicle = getCurrentAgent(scope);
		vehicle.setInt(scope, CURRENT_INDEX, -1);
		vehicle.setAttribute(scope, CURRENT_TARGET, null);
		vehicle.setAttribute(scope, FINAL_TARGET, null);
		vehicle.setAttribute(scope, CURRENT_PATH, null);
	}

	/**
	 * Unregister.
	 *
	 * @param scope
	 *            the scope
	 * @param driver
	 *            the driver
	 * @throws GamaRuntimeException
	 *             the gama runtime exception
	 */
	public static boolean unregister(final IScope scope, final IAgent driver) throws GamaRuntimeException {
		IAgent currentRoad = (IAgent) driver.getAttribute(scope, CURRENT_ROAD);
		if (currentRoad == null) return false;

		int lowestLane = driver.getInt(scope, LOWEST_LANE);
		int numLanesOccupied = driver.getInt(scope, NUM_LANES_OCCUPIED);
		for (int i = 0; i < numLanesOccupied; i += 1) {
			int lane = lowestLane + i;
			RoadSkill.getVehicleOrderingMap(scope, currentRoad, lane).remove(driver);
		}
		driver.setAttribute(scope, CURRENT_ROAD, null);
		return true;
	}

	/**
	 * Prim goto drive.
	 *
	 * @param scope
	 *            the scope
	 * @return the i path
	 * @throws GamaRuntimeException
	 *             the gama runtime exception
	 */
	@action (
			name = "goto_drive",
			args = { @arg (
					name = "target",
					type = IType.GEOMETRY,
					optional = false,
					doc = @doc ("the entity towards which to move.")),
					@arg (
							name = IKeyword.SPEED,
							type = IType.FLOAT,
							optional = true,
							doc = @doc ("the speed to use for this move (replaces the current value of speed)")),
					@arg (
							name = "on",
							type = IType.NONE,
							optional = true,
							doc = @doc ("graph, topology, list of geometries or map of geometries that restrain this move")),
					@arg (
							name = "recompute_path",
							type = IType.BOOL,
							optional = true,
							doc = @doc ("if false, the path is not recompute even if the graph is modified (by default: true)")),
					@arg (
							name = "return_path",
							type = IType.BOOL,
							optional = true,
							doc = @doc ("if true, return the path followed (by default: false)")),
					@arg (
							name = "following",
							type = IType.PATH,
							optional = true,
							doc = @doc ("Path to follow.")) },
			doc = @doc (
					value = "moves the agent towards the target passed in the arguments.",
					returns = "optional: the path followed by the agent.",
					examples = { @example ("do goto_drive(target: one_of road, on: road_network);") }))
	public IPath primGotoDrive(final IScope scope) throws GamaRuntimeException {
		final IAgent agent = getCurrentAgent(scope);
		final IAgent target = (IAgent) scope.getArg("target", Types.GEOMETRY);
		IPath current_path = (IPath) agent.getAttribute(scope, CURRENT_PATH);
		final IAgent finalTarget = (IAgent) agent.getAttribute(scope, FINAL_TARGET);

		if (target == null) throw GamaRuntimeException
				.create(new IllegalArgumentException("target parameter in goto_drive can not be null"), scope);

		if (finalTarget != null && !finalTarget.getLocation().equals(target.getLocation())) {
			// agent changed course, we have to recompute path

			// check if there is a given path to follow
			final IPath path = (IPath) scope.getArg("follow", Types.PATH);

			if (path != null && !current_path.equals(path)) {
				// we changed path, let's update it (with the full state reset, then the explicit new final target)
				setPathAndDrivingStates(scope, agent, path);
				agent.setAttribute(scope, FINAL_TARGET, target);
				current_path = path;
			} else {
				// else we recompute path
				current_path = null;
			}
		} else if (finalTarget == null) {
			// clear current path
			current_path = null;
		}

		if (current_path != null) {
			// follow your path
			primDrive(scope);
		} else {
			// compute your path
			Object o = scope.getArg("on");
			scope.getExecutionContext().putLocalVar("graph", o);
			primComputePath(scope);

		}
		return (IPath) agent.getAttribute(scope, CURRENT_PATH);
	}

}
