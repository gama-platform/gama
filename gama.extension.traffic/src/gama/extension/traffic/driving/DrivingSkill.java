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
import gama.api.exceptions.GamaRuntimeException;
import gama.api.gaml.GAML;
import gama.api.gaml.statements.IStatement;
import gama.api.gaml.symbols.Arguments;
import gama.api.gaml.types.IType;
import gama.api.gaml.types.Types;
import gama.api.kernel.agent.IAgent;
import gama.api.kernel.object.AttributeKey;
import gama.api.kernel.object.AttributeSlot;
import gama.api.kernel.object.BoolAttributeKey;
import gama.api.kernel.object.FloatAttributeKey;
import gama.api.kernel.object.IntAttributeKey;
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
				init = "0.0",
				doc = @doc ("the current acceleration of the vehicle (in m/s^2)")),
		@variable (
				name = "current_path",
				type = IType.PATH,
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
				init = "nil",
				doc = @doc ("the vehicle which is right ahead of the current vehicle.\n"
						+ "If this is set to nil, the leading vehicle does not exist or might be very far away.")),
		@variable (
				name = DrivingSkill.LEADING_DISTANCE,
				type = IType.FLOAT,
				init = "nil",
				doc = @doc ("the distance to the leading vehicle")),
		@variable (
				name = DrivingSkill.LEADING_SPEED,
				type = IType.FLOAT,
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

	/** Typed key of {@code acceleration}. */
	@attribute_key (ACCELERATION) public static final FloatAttributeKey ACCELERATION_KEY =
			new FloatAttributeKey(ACCELERATION);

	/** Typed key of {@code safety_distance_coeff}. */
	@attribute_key (SAFETY_DISTANCE_COEFF) public static final FloatAttributeKey SAFETY_DISTANCE_COEFF_KEY =
			new FloatAttributeKey(SAFETY_DISTANCE_COEFF);

	/** Typed key of {@code min_safety_distance}. */
	@attribute_key (MIN_SAFETY_DISTANCE) public static final FloatAttributeKey MIN_SAFETY_DISTANCE_KEY =
			new FloatAttributeKey(MIN_SAFETY_DISTANCE);

	/** Typed key of {@code vehicle_length}. */
	@attribute_key (VEHICLE_LENGTH) public static final FloatAttributeKey VEHICLE_LENGTH_KEY =
			new FloatAttributeKey(VEHICLE_LENGTH);

	/** Typed key of {@code speed_coeff}. */
	@attribute_key (SPEED_COEFF) public static final FloatAttributeKey SPEED_COEFF_KEY =
			new FloatAttributeKey(SPEED_COEFF);

	/** Typed key of {@code max_speed}. */
	@attribute_key (MAX_SPEED) public static final FloatAttributeKey MAX_SPEED_KEY = new FloatAttributeKey(MAX_SPEED);

	/** Typed key of {@code time_headway}. */
	@attribute_key (TIME_HEADWAY) public static final FloatAttributeKey TIME_HEADWAY_KEY =
			new FloatAttributeKey(TIME_HEADWAY);

	/** Typed key of {@code max_acceleration}. */
	@attribute_key (MAX_ACCELERATION) public static final FloatAttributeKey MAX_ACCELERATION_KEY =
			new FloatAttributeKey(MAX_ACCELERATION);

	/** Typed key of {@code max_deceleration}. */
	@attribute_key (MAX_DECELERATION) public static final FloatAttributeKey MAX_DECELERATION_KEY =
			new FloatAttributeKey(MAX_DECELERATION);

	/** Typed key of {@code delta_idm}. */
	@attribute_key (DELTA_IDM) public static final FloatAttributeKey DELTA_IDM_KEY = new FloatAttributeKey(DELTA_IDM);

	/** Typed key of {@code politeness_factor}. */
	@attribute_key (POLITENESS_FACTOR) public static final FloatAttributeKey POLITENESS_FACTOR_KEY =
			new FloatAttributeKey(POLITENESS_FACTOR);

	/** Typed key of {@code max_safe_deceleration}. */
	@attribute_key (MAX_SAFE_DECELERATION) public static final FloatAttributeKey MAX_SAFE_DECELERATION_KEY =
			new FloatAttributeKey(MAX_SAFE_DECELERATION);

	/** Typed key of {@code acc_gain_threshold}. */
	@attribute_key (ACC_GAIN_THRESHOLD) public static final FloatAttributeKey ACC_GAIN_THRESHOLD_KEY =
			new FloatAttributeKey(ACC_GAIN_THRESHOLD);

	/** Typed key of {@code acc_bias}. */
	@attribute_key (ACC_BIAS) public static final FloatAttributeKey ACC_BIAS_KEY = new FloatAttributeKey(ACC_BIAS);

	/** Typed key of {@code lane_change_cooldown}. */
	@attribute_key (LC_COOLDOWN) public static final FloatAttributeKey LC_COOLDOWN_KEY =
			new FloatAttributeKey(LC_COOLDOWN);

	/** Typed key of {@code time_since_lane_change}. */
	@attribute_key (TIME_SINCE_LC) public static final FloatAttributeKey TIME_SINCE_LC_KEY =
			new FloatAttributeKey(TIME_SINCE_LC);

	/** Typed key of {@code proba_use_linked_road}. */
	@attribute_key (PROBA_USE_LINKED_ROAD) public static final FloatAttributeKey PROBA_USE_LINKED_ROAD_KEY =
			new FloatAttributeKey(PROBA_USE_LINKED_ROAD);

	/** Typed key of {@code proba_respect_priorities}. */
	@attribute_key (PROBA_RESPECT_PRIORITIES) public static final FloatAttributeKey PROBA_RESPECT_PRIORITIES_KEY =
			new FloatAttributeKey(PROBA_RESPECT_PRIORITIES);

	/** Typed key of {@code proba_block_node}. */
	@attribute_key (PROBA_BLOCK_NODE) public static final FloatAttributeKey PROBA_BLOCK_NODE_KEY =
			new FloatAttributeKey(PROBA_BLOCK_NODE);

	/** Typed key of {@code distance_to_goal}. */
	@attribute_key (DISTANCE_TO_GOAL) public static final FloatAttributeKey DISTANCE_TO_GOAL_KEY =
			new FloatAttributeKey(DISTANCE_TO_GOAL);

	/** Typed key of {@code distance_to_current_target}. */
	@attribute_key (DISTANCE_TO_CURRENT_TARGET) public static final FloatAttributeKey DISTANCE_TO_CURRENT_TARGET_KEY =
			new FloatAttributeKey(DISTANCE_TO_CURRENT_TARGET);

	/** Typed key of {@code leading_distance}. */
	@attribute_key (LEADING_DISTANCE) public static final FloatAttributeKey LEADING_DISTANCE_KEY =
			new FloatAttributeKey(LEADING_DISTANCE);

	/** Typed key of {@code leading_speed}. */
	@attribute_key (LEADING_SPEED) public static final FloatAttributeKey LEADING_SPEED_KEY =
			new FloatAttributeKey(LEADING_SPEED);

	/** Typed key of {@code current_index}. */
	@attribute_key (CURRENT_INDEX) public static final IntAttributeKey CURRENT_INDEX_KEY =
			new IntAttributeKey(CURRENT_INDEX);

	/** Typed key of {@code lowest_lane}. */
	@attribute_key (LOWEST_LANE) public static final IntAttributeKey LOWEST_LANE_KEY = new IntAttributeKey(LOWEST_LANE);

	/** Typed key of {@code num_lanes_occupied}. */
	@attribute_key (NUM_LANES_OCCUPIED) public static final IntAttributeKey NUM_LANES_OCCUPIED_KEY =
			new IntAttributeKey(NUM_LANES_OCCUPIED);

	/** Typed key of {@code linked_lane_limit}. */
	@attribute_key (LINKED_LANE_LIMIT) public static final IntAttributeKey LINKED_LANE_LIMIT_KEY =
			new IntAttributeKey(LINKED_LANE_LIMIT);

	/** Typed key of {@code lane_change_limit}. */
	@attribute_key (LANE_CHANGE_LIMIT) public static final IntAttributeKey LANE_CHANGE_LIMIT_KEY =
			new IntAttributeKey(LANE_CHANGE_LIMIT);

	/** Typed key of {@code segment_index_on_road}. */
	@attribute_key (SEGMENT_INDEX) public static final IntAttributeKey SEGMENT_INDEX_KEY =
			new IntAttributeKey(SEGMENT_INDEX);

	/** Typed key of {@code ignore_oneway}. */
	@attribute_key (IGNORE_ONEWAY) public static final BoolAttributeKey IGNORE_ONEWAY_KEY =
			new BoolAttributeKey(IGNORE_ONEWAY);

	/** Typed key of {@code violating_oneway}. */
	@attribute_key (VIOLATING_ONEWAY) public static final BoolAttributeKey VIOLATING_ONEWAY_KEY =
			new BoolAttributeKey(VIOLATING_ONEWAY);

	/** Typed key of {@code right_side_driving}. */
	@attribute_key (RIGHT_SIDE_DRIVING) public static final BoolAttributeKey RIGHT_SIDE_DRIVING_KEY =
			new BoolAttributeKey(RIGHT_SIDE_DRIVING);

	/** Typed key of {@code final_target}. */
	@attribute_key (FINAL_TARGET) public static final AttributeKey<IAgent> FINAL_TARGET_KEY =
			new AttributeKey<>(FINAL_TARGET);

	/** Typed key of {@code current_target}. */
	@attribute_key (CURRENT_TARGET) public static final AttributeKey<IAgent> CURRENT_TARGET_KEY =
			new AttributeKey<>(CURRENT_TARGET);

	/** Typed key of {@code current_road}. */
	@attribute_key (CURRENT_ROAD) public static final AttributeKey<IAgent> CURRENT_ROAD_KEY =
			new AttributeKey<>(CURRENT_ROAD);

	/** Typed key of {@code next_road}. */
	@attribute_key (NEXT_ROAD) public static final AttributeKey<IAgent> NEXT_ROAD_KEY = new AttributeKey<>(NEXT_ROAD);

	/** Typed key of {@code leading_vehicle}. */
	@attribute_key (LEADING_VEHICLE) public static final AttributeKey<IAgent> LEADING_VEHICLE_KEY =
			new AttributeKey<>(LEADING_VEHICLE);

	/** Typed key of {@code follower}. */
	@attribute_key (FOLLOWER) public static final AttributeKey<IAgent> FOLLOWER_KEY = new AttributeKey<>(FOLLOWER);

	/** Typed key of {@code allowed_lanes}. */
	@attribute_key (ALLOWED_LANES) public static final AttributeKey<List> ALLOWED_LANES_KEY =
			new AttributeKey<>(ALLOWED_LANES);

	/** Typed key of {@code proba_respect_stops}. */
	@attribute_key (PROBA_RESPECT_STOPS) public static final AttributeKey<List> PROBA_RESPECT_STOPS_KEY =
			new AttributeKey<>(PROBA_RESPECT_STOPS);

	private final AttributeSlot<Double> accelerationSlot = attributeSlot(ACCELERATION_KEY);
	private final AttributeSlot<Double> safetyDistanceCoeffSlot = attributeSlot(SAFETY_DISTANCE_COEFF_KEY);
	private final AttributeSlot<Double> minSafetyDistanceSlot = attributeSlot(MIN_SAFETY_DISTANCE_KEY);
	private final AttributeSlot<Double> vehicleLengthSlot = attributeSlot(VEHICLE_LENGTH_KEY);
	private final AttributeSlot<Double> speedCoeffSlot = attributeSlot(SPEED_COEFF_KEY);
	private final AttributeSlot<Double> maxSpeedSlot = attributeSlot(MAX_SPEED_KEY);
	private final AttributeSlot<Double> timeHeadwaySlot = attributeSlot(TIME_HEADWAY_KEY);
	private final AttributeSlot<Double> maxAccelerationSlot = attributeSlot(MAX_ACCELERATION_KEY);
	private final AttributeSlot<Double> maxDecelerationSlot = attributeSlot(MAX_DECELERATION_KEY);
	private final AttributeSlot<Double> deltaIdmSlot = attributeSlot(DELTA_IDM_KEY);
	private final AttributeSlot<Double> politenessFactorSlot = attributeSlot(POLITENESS_FACTOR_KEY);
	private final AttributeSlot<Double> maxSafeDecelerationSlot = attributeSlot(MAX_SAFE_DECELERATION_KEY);
	private final AttributeSlot<Double> accGainThresholdSlot = attributeSlot(ACC_GAIN_THRESHOLD_KEY);
	private final AttributeSlot<Double> accBiasSlot = attributeSlot(ACC_BIAS_KEY);
	private final AttributeSlot<Double> lcCooldownSlot = attributeSlot(LC_COOLDOWN_KEY);
	private final AttributeSlot<Double> timeSinceLcSlot = attributeSlot(TIME_SINCE_LC_KEY);
	private final AttributeSlot<Double> probaUseLinkedRoadSlot = attributeSlot(PROBA_USE_LINKED_ROAD_KEY);
	private final AttributeSlot<Double> probaRespectPrioritiesSlot = attributeSlot(PROBA_RESPECT_PRIORITIES_KEY);
	private final AttributeSlot<Double> probaBlockNodeSlot = attributeSlot(PROBA_BLOCK_NODE_KEY);
	private final AttributeSlot<Double> distanceToGoalSlot = attributeSlot(DISTANCE_TO_GOAL_KEY);
	private final AttributeSlot<Double> distanceToCurrentTargetSlot = attributeSlot(DISTANCE_TO_CURRENT_TARGET_KEY);
	private final AttributeSlot<Double> leadingDistanceSlot = attributeSlot(LEADING_DISTANCE_KEY);
	private final AttributeSlot<Double> leadingSpeedSlot = attributeSlot(LEADING_SPEED_KEY);
	private final AttributeSlot<Integer> currentIndexSlot = attributeSlot(CURRENT_INDEX_KEY);
	private final AttributeSlot<Integer> lowestLaneSlot = attributeSlot(LOWEST_LANE_KEY);
	private final AttributeSlot<Integer> numLanesOccupiedSlot = attributeSlot(NUM_LANES_OCCUPIED_KEY);
	private final AttributeSlot<Integer> linkedLaneLimitSlot = attributeSlot(LINKED_LANE_LIMIT_KEY);
	private final AttributeSlot<Integer> laneChangeLimitSlot = attributeSlot(LANE_CHANGE_LIMIT_KEY);
	private final AttributeSlot<Integer> segmentIndexSlot = attributeSlot(SEGMENT_INDEX_KEY);
	private final AttributeSlot<Boolean> ignoreOnewaySlot = attributeSlot(IGNORE_ONEWAY_KEY);
	private final AttributeSlot<Boolean> violatingOnewaySlot = attributeSlot(VIOLATING_ONEWAY_KEY);
	private final AttributeSlot<Boolean> rightSideDrivingSlot = attributeSlot(RIGHT_SIDE_DRIVING_KEY);
	private final AttributeSlot<IAgent> finalTargetSlot = attributeSlot(FINAL_TARGET_KEY);
	private final AttributeSlot<IAgent> currentTargetSlot = attributeSlot(CURRENT_TARGET_KEY);
	private final AttributeSlot<IAgent> currentRoadSlot = attributeSlot(CURRENT_ROAD_KEY);
	private final AttributeSlot<IAgent> nextRoadSlot = attributeSlot(NEXT_ROAD_KEY);
	private final AttributeSlot<IAgent> leadingVehicleSlot = attributeSlot(LEADING_VEHICLE_KEY);
	private final AttributeSlot<List> allowedLanesSlot = attributeSlot(ALLOWED_LANES_KEY);
	private final AttributeSlot<List> probaRespectStopsSlot = attributeSlot(PROBA_RESPECT_STOPS_KEY);
	private static final AttributeSlot<IPath> CURRENT_PATH_UNBOUND_SLOT = AttributeSlot.bind(null, CURRENT_PATH_KEY);

	// NOTE: Due to approximations in IDM, vehicles will never have the exact
	// same location as its target.
	/** The Constant EPSILON. */
	// Therefore we consider the vehicle has reached its goal when distToGoal is
	// smaller than this threshold.
	private static final double EPSILON = 1e-2;

	/**
	 * Gets the speed.
	 *
	 * @param agent
	 *            the agent
	 * @return the speed
	 */
	public static Double getSpeed(final IAgent agent) {
		// The second condition is used when `agent` is a road_node with a stop
		// signal
		if (agent == null || !agent.hasAttribute(SPEED_KEY)) return 0.0;
		return agent.getAttribute(SPEED_KEY);
	}

	/** Uses the slot bound to this species. */
	@getter (IKeyword.SPEED)
	public Double getSpeedForDrivingSpecies(final IAgent agent) {
		// The second condition is used when `agent` is a road_node with a stop
		// signal
		if (agent == null || !speedSlot.has(agent)) return 0.0;
		return speedSlot.get(agent);
	}

	/**
	 * Sets the speed.
	 *
	 * @param vehicle
	 *            the vehicle
	 * @param speed
	 *            the speed
	 */
	public static void setSpeed(final IAgent vehicle, final double speed) {
		if (vehicle == null) return;
		vehicle.setFloat(SPEED_KEY, speed);
	}

	/** Uses the slot bound to this species. */
	@setter (IKeyword.SPEED)
	public void setSpeedForDrivingSpecies(final IAgent vehicle, final double speed) {
		if (vehicle == null) return;
		speedSlot.setFloat(vehicle, speed);
	}

	/**
	 * Sets the acceleration read only.
	 *
	 * @param vehicle
	 *            the vehicle
	 * @param val
	 *            the val
	 */
	@setter (ACCELERATION)
	public static void setAccelerationReadOnly(final IAgent vehicle, final Double val) {
		// read-only
	}

	/**
	 * Sets the acceleration.
	 *
	 * @param vehicle
	 *            the vehicle
	 * @param val
	 *            the val
	 */
	private void setAcceleration(final IAgent vehicle, final Double val) {
		accelerationSlot.set(vehicle, val);
	}

	/**
	 * Gets the max acceleration.
	 *
	 * @param vehicle
	 *            the vehicle
	 * @return the max acceleration
	 */
	public static double getMaxAcceleration(final IAgent vehicle) {
		return vehicle.getFloat(MAX_ACCELERATION_KEY);
	}

	/** Uses the slot bound to this species. */
	@getter (MAX_ACCELERATION)
	public double getMaxAccelerationForDrivingSpecies(final IAgent vehicle) {
		return maxAccelerationSlot.getFloat(vehicle);
	}

	/**
	 * Sets the max acceleration.
	 *
	 * @param vehicle
	 *            the vehicle
	 * @param val
	 *            the val
	 */
	public static void setMaxAcceleration(final IAgent vehicle, final Double val) {
		vehicle.setAttribute(MAX_ACCELERATION_KEY, val);
	}

	/** Uses the slot bound to this species. */
	@setter (MAX_ACCELERATION)
	public void setMaxAccelerationForDrivingSpecies(final IAgent vehicle, final Double val) {
		maxAccelerationSlot.set(vehicle, val);
	}

	/**
	 * Gets the max deceleration.
	 *
	 * @param vehicle
	 *            the vehicle
	 * @return the max deceleration
	 */
	public static double getMaxDeceleration(final IAgent vehicle) {
		return vehicle.getFloat(MAX_DECELERATION_KEY);
	}

	/** Uses the slot bound to this species. */
	@getter (MAX_DECELERATION)
	public double getMaxDecelerationForDrivingSpecies(final IAgent vehicle) {
		return maxDecelerationSlot.getFloat(vehicle);
	}

	/**
	 * Gets the time headway.
	 *
	 * @param vehicle
	 *            the vehicle
	 * @return the time headway
	 */
	public static double getTimeHeadway(final IAgent vehicle) {
		return vehicle.getFloat(TIME_HEADWAY_KEY);
	}

	/** Uses the slot bound to this species. */
	@getter (TIME_HEADWAY)
	public double getTimeHeadwayForDrivingSpecies(final IAgent vehicle) {
		return timeHeadwaySlot.getFloat(vehicle);
	}

	/**
	 * Gets the delta IDM.
	 *
	 * @param vehicle
	 *            the vehicle
	 * @return the delta IDM
	 */
	public static double getDeltaIDM(final IAgent vehicle) {
		return vehicle.getFloat(DELTA_IDM_KEY);
	}

	/** Uses the slot bound to this species. */
	@getter (DELTA_IDM)
	public double getDeltaIDMForDrivingSpecies(final IAgent vehicle) {
		return deltaIdmSlot.getFloat(vehicle);
	}

	/**
	 * Gets the politeness factor.
	 *
	 * @param vehicle
	 *            the vehicle
	 * @return the politeness factor
	 */
	public static double getPolitenessFactor(final IAgent vehicle) {
		return vehicle.getFloat(POLITENESS_FACTOR_KEY);
	}

	/** Uses the slot bound to this species. */
	@getter (POLITENESS_FACTOR)
	public double getPolitenessFactorForDrivingSpecies(final IAgent vehicle) {
		return politenessFactorSlot.getFloat(vehicle);
	}

	/**
	 * Gets the max safe deceleration.
	 *
	 * @param vehicle
	 *            the vehicle
	 * @return the max safe deceleration
	 */
	public static double getMaxSafeDeceleration(final IAgent vehicle) {
		return vehicle.getFloat(MAX_SAFE_DECELERATION_KEY);
	}

	/** Uses the slot bound to this species. */
	@getter (MAX_SAFE_DECELERATION)
	public double getMaxSafeDecelerationForDrivingSpecies(final IAgent vehicle) {
		return maxSafeDecelerationSlot.getFloat(vehicle);
	}

	/**
	 * Gets the acc gain threshold.
	 *
	 * @param vehicle
	 *            the vehicle
	 * @return the acc gain threshold
	 */
	public static double getAccGainThreshold(final IAgent vehicle) {
		return vehicle.getFloat(ACC_GAIN_THRESHOLD_KEY);
	}

	/** Uses the slot bound to this species. */
	@getter (ACC_GAIN_THRESHOLD)
	public double getAccGainThresholdForDrivingSpecies(final IAgent vehicle) {
		return accGainThresholdSlot.getFloat(vehicle);
	}

	/**
	 * Gets the acc bias.
	 *
	 * @param vehicle
	 *            the vehicle
	 * @return the acc bias
	 */
	public static double getAccBias(final IAgent vehicle) {
		return vehicle.getFloat(ACC_BIAS_KEY);
	}

	/** Uses the slot bound to this species. */
	@getter (ACC_BIAS)
	public double getAccBiasForDrivingSpecies(final IAgent vehicle) {
		return accBiasSlot.getFloat(vehicle);
	}

	/**
	 * Gets the time since LC.
	 *
	 * @param vehicle
	 *            the vehicle
	 * @return the time since LC
	 */
	public static double getTimeSinceLC(final IAgent vehicle) {
		return vehicle.getFloat(TIME_SINCE_LC_KEY);
	}

	/** Uses the slot bound to this species. */
	@getter (TIME_SINCE_LC)
	public double getTimeSinceLCForDrivingSpecies(final IAgent vehicle) {
		return timeSinceLcSlot.getFloat(vehicle);
	}

	/**
	 * Sets the time since LC read only.
	 *
	 * @param vehicle
	 *            the vehicle
	 * @param time
	 *            the time
	 */
	// @setter(TIME_SINCE_LC)
	public static void setTimeSinceLCReadOnly(final IAgent vehicle, final double time) {
		// read-only
	}

	/**
	 * Sets the time since LC.
	 *
	 * @param vehicle
	 *            the vehicle
	 * @param time
	 *            the time
	 */
	public static void setTimeSinceLC(final IAgent vehicle, final double time) {
		vehicle.setFloat(TIME_SINCE_LC_KEY, time);
	}

	/** Uses the slot bound to this species. */
	@setter (TIME_SINCE_LC)
	public void setTimeSinceLCForDrivingSpecies(final IAgent vehicle, final double time) {
		timeSinceLcSlot.setFloat(vehicle, time);
	}

	/**
	 * Gets the LC cooldown.
	 *
	 * @param vehicle
	 *            the vehicle
	 * @return the LC cooldown
	 */
	public static double getLCCooldown(final IAgent vehicle) {
		return vehicle.getFloat(LC_COOLDOWN_KEY);
	}

	/** Uses the slot bound to this species. */
	@getter (LC_COOLDOWN)
	public double getLCCooldownForDrivingSpecies(final IAgent vehicle) {
		return lcCooldownSlot.getFloat(vehicle);
	}

	/**
	 * Gets the speed coeff.
	 *
	 * @param vehicle
	 *            the vehicle
	 * @return the speed coeff
	 */
	public static double getSpeedCoeff(final IAgent vehicle) {
		return vehicle.getFloat(SPEED_COEFF_KEY);
	}

	/** Uses the slot bound to this species. */
	@getter (SPEED_COEFF)
	public double getSpeedCoeffForDrivingSpecies(final IAgent vehicle) {
		return speedCoeffSlot.getFloat(vehicle);
	}

	/**
	 * Sets the speed coeff.
	 *
	 * @param vehicle
	 *            the vehicle
	 * @param val
	 *            the val
	 */
	public static void setSpeedCoeff(final IAgent vehicle, final Double val) {
		vehicle.setAttribute(SPEED_COEFF_KEY, val);
	}

	/** Uses the slot bound to this species. */
	@setter (SPEED_COEFF)
	public void setSpeedCoeffForDrivingSpecies(final IAgent vehicle, final Double val) {
		speedCoeffSlot.set(vehicle, val);
	}

	/**
	 * Gets the max speed.
	 *
	 * @param vehicle
	 *            the vehicle
	 * @return the max speed
	 */
	public static double getMaxSpeed(final IAgent vehicle) {
		return vehicle.getFloat(MAX_SPEED_KEY);
	}

	/** Uses the slot bound to this species. */
	@getter (MAX_SPEED)
	public double getMaxSpeedForDrivingSpecies(final IAgent vehicle) {
		return maxSpeedSlot.getFloat(vehicle);
	}

	/**
	 * Sets the max speed.
	 *
	 * @param vehicle
	 *            the vehicle
	 * @param val
	 *            the val
	 */
	public static void setMaxSpeed(final IAgent vehicle, final Double val) {
		vehicle.setAttribute(MAX_SPEED_KEY, val);
	}

	/** Uses the slot bound to this species. */
	@setter (MAX_SPEED)
	public void setMaxSpeedForDrivingSpecies(final IAgent vehicle, final Double val) {
		maxSpeedSlot.set(vehicle, val);
	}

	/**
	 * Gets the current target.
	 *
	 * @param vehicle
	 *            the vehicle
	 * @return the current target
	 */
	public static IAgent getCurrentTarget(final IAgent vehicle) {
		return vehicle.getAttribute(CURRENT_TARGET_KEY);
	}

	/** Uses the slot bound to this species. */
	@getter (CURRENT_TARGET)
	public IAgent getCurrentTargetForDrivingSpecies(final IAgent vehicle) {
		return currentTargetSlot.get(vehicle);
	}

	/**
	 * Sets the current target.
	 *
	 * @param vehicle
	 *            the vehicle
	 * @param target
	 *            the target
	 */
	public static void setCurrentTarget(final IAgent vehicle, final IAgent target) {
		vehicle.setAttribute(CURRENT_TARGET_KEY, target);
	}

	/** Uses the slot bound to this species. */
	@setter (CURRENT_TARGET)
	public void setCurrentTargetForDrivingSpecies(final IAgent vehicle, final IAgent target) {
		currentTargetSlot.set(vehicle, target);
	}

	/**
	 * Gets the final target.
	 *
	 * @param vehicle
	 *            the vehicle
	 * @return the final target
	 */
	public static IAgent getFinalTarget(final IAgent vehicle) {
		return vehicle.getAttribute(FINAL_TARGET_KEY);
	}

	/** Uses the slot bound to this species. */
	@getter (FINAL_TARGET)
	public IAgent getFinalTargetForDrivingSpecies(final IAgent vehicle) {
		return finalTargetSlot.get(vehicle);
	}

	/**
	 * Sets the final target.
	 *
	 * @param vehicle
	 *            the vehicle
	 * @param point
	 *            the point
	 */
	public static void setFinalTarget(final IAgent vehicle, final IAgent point) {
		vehicle.setAttribute(FINAL_TARGET_KEY, point);
	}

	/** Uses the slot bound to this species. */
	@setter (FINAL_TARGET)
	public void setFinalTargetForDrivingSpecies(final IAgent vehicle, final IAgent point) {
		finalTargetSlot.set(vehicle, point);
	}

	/**
	 * Gets the current index.
	 *
	 * @param vehicle
	 *            the vehicle
	 * @return the current index
	 */
	public static Integer getCurrentIndex(final IAgent vehicle) {
		return vehicle.getAttribute(CURRENT_INDEX_KEY);
	}

	/** Uses the slot bound to this species. */
	@getter (CURRENT_INDEX)
	public Integer getCurrentIndexForDrivingSpecies(final IAgent vehicle) {
		return currentIndexSlot.get(vehicle);
	}

	/**
	 * Sets the current index.
	 *
	 * @param vehicle
	 *            the vehicle
	 * @param index
	 *            the index
	 */
	public static void setCurrentIndex(final IAgent vehicle, final Integer index) {
		vehicle.setAttribute(CURRENT_INDEX_KEY, index);
	}

	/** Uses the slot bound to this species. */
	@setter (CURRENT_INDEX)
	public void setCurrentIndexForDrivingSpecies(final IAgent vehicle, final Integer index) {
		currentIndexSlot.set(vehicle, index);
	}

	/**
	 * Gets the segment index.
	 *
	 * @param vehicle
	 *            the vehicle
	 * @return the segment index
	 */
	public static Integer getSegmentIndex(final IAgent vehicle) {
		return vehicle.getAttribute(SEGMENT_INDEX_KEY);
	}

	/** Uses the slot bound to this species. */
	@getter (SEGMENT_INDEX)
	public Integer getSegmentIndexForDrivingSpecies(final IAgent vehicle) {
		return segmentIndexSlot.get(vehicle);
	}

	/**
	 * Sets the segment index.
	 *
	 * @param vehicle
	 *            the vehicle
	 * @param index
	 *            the index
	 */
	public static void setSegmentIndex(final IAgent vehicle, final Integer index) {
		vehicle.setAttribute(SEGMENT_INDEX_KEY, index);
	}

	/** Uses the slot bound to this species. */
	@setter (SEGMENT_INDEX)
	public void setSegmentIndexForDrivingSpecies(final IAgent vehicle, final Integer index) {
		segmentIndexSlot.set(vehicle, index);
	}

	/**
	 * Gets the current path.
	 *
	 * @param vehicle
	 *            the vehicle
	 * @return the current path
	 */
	public static IPath getCurrentPath(final IAgent vehicle) {
		return vehicle.getAttribute(CURRENT_PATH_KEY);
	}

	/** Uses the slot bound to this species. */
	@getter ("current_path")
	public IPath getCurrentPathForDrivingSpecies(final IAgent vehicle) {
		return currentPathSlot.get(vehicle);
	}

	/**
	 * Sets the current path.
	 *
	 * @param vehicle
	 *            the vehicle
	 * @param path
	 *            the path
	 */
	public static void setCurrentPath(final IAgent vehicle, final IPath path) {
		setCurrentPath(vehicle, path, CURRENT_PATH_UNBOUND_SLOT);
	}

	/** Uses the slot bound to this species. */
	@setter ("current_path")
	public void setCurrentPathForDrivingSpecies(final IAgent vehicle, final IPath path) {
		setCurrentPath(vehicle, path, currentPathSlot);
	}

	private static void setCurrentPath(final IAgent vehicle, final IPath path, final AttributeSlot<IPath> slot) {
		slot.set(vehicle, path);

		if (path != null) {
			// Also set other states
			IAgent source = (IAgent) path.getStartVertex();
			IAgent target = (IAgent) path.getEndVertex();
			vehicle.setLocation(source.getLocation());
			setCurrentIndex(vehicle, -1);
			setCurrentTarget(vehicle, (IAgent) path.getVertexList().get(0));
			setFinalTarget(vehicle, target);
		}
	}

	/**
	 * Gets the targets.
	 *
	 * @param vehicle
	 *            the vehicle
	 * @return the targets
	 */
	public static List<IAgent> getTargets(final IAgent vehicle) {
		IPath path = getCurrentPath(vehicle);
		return path == null ? null : path.getVertexList();
	}

	/**
	 * Gets the proba use linked road.
	 *
	 * @param vehicle
	 *            the vehicle
	 * @return the proba use linked road
	 */
	public static double getProbaUseLinkedRoad(final IAgent vehicle) {
		return vehicle.getFloat(PROBA_USE_LINKED_ROAD_KEY);
	}

	/** Uses the slot bound to this species. */
	@getter (PROBA_USE_LINKED_ROAD)
	public double getProbaUseLinkedRoadForDrivingSpecies(final IAgent vehicle) {
		return probaUseLinkedRoadSlot.getFloat(vehicle);
	}

	/**
	 * Sets the proba use linked road.
	 *
	 * @param vehicle
	 *            the vehicle
	 * @param proba
	 *            the proba
	 */
	public static void setProbaUseLinkedRoad(final IAgent vehicle, final Double proba) {
		vehicle.setAttribute(PROBA_USE_LINKED_ROAD_KEY, proba);
	}

	/** Uses the slot bound to this species. */
	@setter (PROBA_USE_LINKED_ROAD)
	public void setProbaUseLinkedRoadForDrivingSpecies(final IAgent vehicle, final Double proba) {
		probaUseLinkedRoadSlot.set(vehicle, proba);
	}

	/**
	 * Gets the proba respect priorities.
	 *
	 * @param vehicle
	 *            the vehicle
	 * @return the proba respect priorities
	 */
	public static double getProbaRespectPriorities(final IAgent vehicle) {
		return vehicle.getFloat(PROBA_RESPECT_PRIORITIES_KEY);
	}

	/** Uses the slot bound to this species. */
	@getter (PROBA_RESPECT_PRIORITIES)
	public double getProbaRespectPrioritiesForDrivingSpecies(final IAgent vehicle) {
		return probaRespectPrioritiesSlot.getFloat(vehicle);
	}

	/**
	 * Sets the proba respect priorities.
	 *
	 * @param vehicle
	 *            the vehicle
	 * @param proba
	 *            the proba
	 */
	public static void setProbaRespectPriorities(final IAgent vehicle, final Double proba) {
		vehicle.setAttribute(PROBA_RESPECT_PRIORITIES_KEY, proba);
	}

	/** Uses the slot bound to this species. */
	@setter (PROBA_RESPECT_PRIORITIES)
	public void setProbaRespectPrioritiesForDrivingSpecies(final IAgent vehicle, final Double proba) {
		probaRespectPrioritiesSlot.set(vehicle, proba);
	}

	/**
	 * Gets the proba block node.
	 *
	 * @param vehicle
	 *            the vehicle
	 * @return the proba block node
	 */
	public static double getProbaBlockNode(final IAgent vehicle) {
		return vehicle.getFloat(PROBA_BLOCK_NODE_KEY);
	}

	/** Uses the slot bound to this species. */
	@getter (PROBA_BLOCK_NODE)
	public double getProbaBlockNodeForDrivingSpecies(final IAgent vehicle) {
		return probaBlockNodeSlot.getFloat(vehicle);
	}

	/**
	 * Sets the proba block node.
	 *
	 * @param vehicle
	 *            the vehicle
	 * @param proba
	 *            the proba
	 */
	public static void setProbaBlockNode(final IAgent vehicle, final Double proba) {
		vehicle.setAttribute(PROBA_BLOCK_NODE_KEY, proba);
	}

	/** Uses the slot bound to this species. */
	@setter (PROBA_BLOCK_NODE)
	public void setProbaBlockNodeForDrivingSpecies(final IAgent vehicle, final Double proba) {
		probaBlockNodeSlot.set(vehicle, proba);
	}

	/**
	 * Gets the probas respect stops.
	 *
	 * @param vehicle
	 *            the vehicle
	 * @return the probas respect stops
	 */
	public static List<Double> getProbasRespectStops(final IAgent vehicle) {
		return (List<Double>) vehicle.getAttribute(PROBA_RESPECT_STOPS_KEY);
	}

	/** Uses the slot bound to this species. */
	@getter (PROBA_RESPECT_STOPS)
	public List<Double> getProbasRespectStopsForDrivingSpecies(final IAgent vehicle) {
		return (List<Double>) probaRespectStopsSlot.get(vehicle);
	}

	/**
	 * Sets the probas respect stops.
	 *
	 * @param vehicle
	 *            the vehicle
	 * @param probas
	 *            the probas
	 */
	public static void setProbasRespectStops(final IAgent vehicle, final List<Boolean> probas) {
		vehicle.setAttribute(PROBA_RESPECT_STOPS_KEY, probas);
	}

	/** Uses the slot bound to this species. */
	@setter (PROBA_RESPECT_STOPS)
	public void setProbasRespectStopsForDrivingSpecies(final IAgent vehicle, final List<Boolean> probas) {
		probaRespectStopsSlot.set(vehicle, probas);
	}

	/**
	 * Checks if is using linked road.
	 *
	 * @param vehicle
	 *            the vehicle
	 * @return true, if is using linked road
	 */
	public static boolean isUsingLinkedRoad(final IAgent vehicle) {
		final IAgent currentRoad = getCurrentRoad(vehicle);
		if (currentRoad == null) return false;

		return isUsingLinkedRoad(getLowestLane(vehicle), RoadSkill.getNumLanes(currentRoad),
				getNumLanesOccupied(vehicle));
	}

	/** Computes the lane status from the vehicle's bound slots and its road. */
	@getter (USING_LINKED_ROAD)
	public boolean isUsingLinkedRoadForDrivingSpecies(final IAgent vehicle) {
		final IAgent currentRoad = currentRoadSlot.get(vehicle);
		if (currentRoad == null) return false;

		return isUsingLinkedRoad(lowestLaneSlot.getInt(vehicle), RoadSkill.getNumLanes(currentRoad),
				numLanesOccupiedSlot.get(vehicle));
	}

	private static boolean isUsingLinkedRoad(final int lowestLane, final int numLanes, final int occupied) {
		return lowestLane > numLanes - occupied;
	}

	/**
	 * Sets the using linked road.
	 *
	 * @param vehicle
	 *            the vehicle
	 * @param usingLinkedRoad
	 *            the using linked road
	 */
	@setter (USING_LINKED_ROAD)
	public static void setUsingLinkedRoad(final IAgent vehicle, final boolean usingLinkedRoad) {
		// read-only
	}

	/**
	 * Can ignore oneway.
	 *
	 * @param vehicle
	 *            the vehicle
	 * @return true, if successful
	 */
	public static boolean canIgnoreOneway(final IAgent vehicle) {
		return vehicle.getBool(IGNORE_ONEWAY_KEY);
	}

	/** Uses the slot bound to this species. */
	@getter (IGNORE_ONEWAY)
	public boolean canIgnoreOnewayForDrivingSpecies(final IAgent vehicle) {
		return ignoreOnewaySlot.getBool(vehicle);
	}

	/**
	 * Checks if is violating oneway.
	 *
	 * @param vehicle
	 *            the vehicle
	 * @return true, if is violating oneway
	 */
	public static boolean isViolatingOneway(final IAgent vehicle) {
		return vehicle.getBool(VIOLATING_ONEWAY_KEY);
	}

	/** Uses the slot bound to this species. */
	@getter (VIOLATING_ONEWAY)
	public boolean isViolatingOnewayForDrivingSpecies(final IAgent vehicle) {
		return violatingOnewaySlot.getBool(vehicle);
	}

	/**
	 * Sets the violating oneway.
	 *
	 * @param vehicle
	 *            the vehicle
	 * @param violatingOneway
	 *            the violating oneway
	 */
	public static void setViolatingOneway(final IAgent vehicle, final boolean violatingOneway) {
		vehicle.setBool(VIOLATING_ONEWAY_KEY, violatingOneway);
	}

	/** Uses the slot bound to this species. */
	@setter (VIOLATING_ONEWAY)
	public void setViolatingOnewayForDrivingSpecies(final IAgent vehicle, final boolean violatingOneway) {
		violatingOnewaySlot.setBool(vehicle, violatingOneway);
	}

	/**
	 * Gets the allowed lanes.
	 *
	 * @param vehicle
	 *            the vehicle
	 * @return the allowed lanes
	 */
	public static List<Integer> getAllowedLanes(final IAgent vehicle) {
		return (List<Integer>) vehicle.getAttribute(ALLOWED_LANES_KEY);
	}

	/** Uses the slot bound to this species. */
	@getter (ALLOWED_LANES)
	public List<Integer> getAllowedLanesForDrivingSpecies(final IAgent vehicle) {
		return (List<Integer>) allowedLanesSlot.get(vehicle);
	}

	/**
	 * Gets the linked lane limit.
	 *
	 * @param vehicle
	 *            the vehicle
	 * @return the linked lane limit
	 */
	public static int getLinkedLaneLimit(final IAgent vehicle) {
		return vehicle.getInt(LINKED_LANE_LIMIT_KEY);
	}

	/** Uses the slot bound to this species. */
	@getter (LINKED_LANE_LIMIT)
	public int getLinkedLaneLimitForDrivingSpecies(final IAgent vehicle) {
		return linkedLaneLimitSlot.getInt(vehicle);
	}

	/**
	 * Sets the linked lane limit.
	 *
	 * @param vehicle
	 *            the vehicle
	 * @param linkedLaneLimit
	 *            the linked lane limit
	 */
	public static void setLinkedLaneLimit(final IAgent vehicle, final int linkedLaneLimit) {
		vehicle.setInt(LINKED_LANE_LIMIT_KEY, linkedLaneLimit);
	}

	/** Uses the slot bound to this species. */
	@setter (LINKED_LANE_LIMIT)
	public void setLinkedLaneLimitForDrivingSpecies(final IAgent vehicle, final int linkedLaneLimit) {
		linkedLaneLimitSlot.setInt(vehicle, linkedLaneLimit);
	}

	/**
	 * Gets the lane change limit.
	 *
	 * @param vehicle
	 *            the vehicle
	 * @return the lane change limit
	 */
	public static int getLaneChangeLimit(final IAgent vehicle) {
		return vehicle.getInt(LANE_CHANGE_LIMIT_KEY);
	}

	/** Uses the slot bound to this species. */
	@getter (LANE_CHANGE_LIMIT)
	public int getLaneChangeLimitForDrivingSpecies(final IAgent vehicle) {
		return laneChangeLimitSlot.getInt(vehicle);
	}

	/**
	 * Gets the right side driving.
	 *
	 * @param vehicle
	 *            the vehicle
	 * @return the right side driving
	 */
	public static boolean getRightSideDriving(final IAgent vehicle) {
		return vehicle.getBool(RIGHT_SIDE_DRIVING_KEY);
	}

	/** Uses the slot bound to this species. */
	@getter (RIGHT_SIDE_DRIVING)
	public boolean getRightSideDrivingForDrivingSpecies(final IAgent vehicle) {
		return rightSideDrivingSlot.getBool(vehicle);
	}

	/**
	 * Sets the right side driving.
	 *
	 * @param vehicle
	 *            the vehicle
	 * @param isRight
	 *            the is right
	 */
	public static void setRightSideDriving(final IAgent vehicle, final Boolean isRight) {
		vehicle.setAttribute(RIGHT_SIDE_DRIVING_KEY, isRight);
	}

	/** Uses the slot bound to this species. */
	@setter (RIGHT_SIDE_DRIVING)
	public void setRightSideDrivingForDrivingSpecies(final IAgent vehicle, final Boolean isRight) {
		rightSideDrivingSlot.set(vehicle, isRight);
	}

	/**
	 * Gets the safety distance coeff.
	 *
	 * @param vehicle
	 *            the vehicle
	 * @return the safety distance coeff
	 */
	public static double getSafetyDistanceCoeff(final IAgent vehicle) {
		return vehicle.getFloat(SAFETY_DISTANCE_COEFF_KEY);
	}

	/** Uses the slot bound to this species. */
	@getter (SAFETY_DISTANCE_COEFF)
	public double getSafetyDistanceCoeffForDrivingSpecies(final IAgent vehicle) {
		return safetyDistanceCoeffSlot.getFloat(vehicle);
	}

	/**
	 * Sets the safety distance coeff.
	 *
	 * @param vehicle
	 *            the vehicle
	 * @param ls
	 *            the ls
	 */
	public static void setSafetyDistanceCoeff(final IAgent vehicle, final double ls) {
		vehicle.setFloat(SAFETY_DISTANCE_COEFF_KEY, ls);
	}

	/** Uses the slot bound to this species. */
	@setter (SAFETY_DISTANCE_COEFF)
	public void setSafetyDistanceCoeffForDrivingSpecies(final IAgent vehicle, final double ls) {
		safetyDistanceCoeffSlot.setFloat(vehicle, ls);
	}

	/**
	 * Gets the current road.
	 *
	 * @param vehicle
	 *            the vehicle
	 * @return the current road
	 */
	public static IAgent getCurrentRoad(final IAgent vehicle) {
		return vehicle.getAttribute(CURRENT_ROAD_KEY);
	}

	/** Uses the slot bound to this species. */
	@getter (CURRENT_ROAD)
	public IAgent getCurrentRoadForDrivingSpecies(final IAgent vehicle) {
		return currentRoadSlot.get(vehicle);
	}

	/**
	 * Sets the current road.
	 *
	 * @param vehicle
	 *            the vehicle
	 * @param road
	 *            the road
	 */
	public static void setCurrentRoad(final IAgent vehicle, final IAgent road) {
		vehicle.setAttribute(CURRENT_ROAD_KEY, road);
	}

	/** Uses the slot bound to this species. */
	@setter (CURRENT_ROAD)
	public void setCurrentRoadForDrivingSpecies(final IAgent vehicle, final IAgent road) {
		currentRoadSlot.set(vehicle, road);
	}

	/**
	 * Gets the next road.
	 *
	 * @param vehicle
	 *            the vehicle
	 * @return the next road
	 */
	public static IAgent getNextRoad(final IAgent vehicle) {
		return vehicle.getAttribute(NEXT_ROAD_KEY);
	}

	/** Uses the slot bound to this species. */
	@getter (NEXT_ROAD)
	public IAgent getNextRoadForDrivingSpecies(final IAgent vehicle) {
		return nextRoadSlot.get(vehicle);
	}

	/**
	 * Sets the next road.
	 *
	 * @param vehicle
	 *            the vehicle
	 * @param road
	 *            the road
	 */
	public static void setNextRoad(final IAgent vehicle, final IAgent road) {
		vehicle.setAttribute(NEXT_ROAD_KEY, road);
	}

	/** Uses the slot bound to this species. */
	@setter (NEXT_ROAD)
	public void setNextRoadForDrivingSpecies(final IAgent vehicle, final IAgent road) {
		nextRoadSlot.set(vehicle, road);
	}

	/**
	 * Gets the vehicle length.
	 *
	 * @param vehicle
	 *            the vehicle
	 * @return the vehicle length
	 */
	public static double getVehicleLength(final IAgent vehicle) {
		return vehicle.getFloat(VEHICLE_LENGTH_KEY);
	}

	/** Uses the slot bound to this species. */
	@getter (VEHICLE_LENGTH)
	public double getVehicleLengthForDrivingSpecies(final IAgent vehicle) {
		return vehicleLengthSlot.getFloat(vehicle);
	}

	/**
	 * Gets the lowest lane.
	 *
	 * @param vehicle
	 *            the vehicle
	 * @return the lowest lane
	 */
	public static int getLowestLane(final IAgent vehicle) {
		return vehicle.getInt(LOWEST_LANE_KEY);
	}

	/** Uses the slot bound to this species. */
	@getter (LOWEST_LANE)
	public int getLowestLaneForDrivingSpecies(final IAgent vehicle) {
		return lowestLaneSlot.getInt(vehicle);
	}

	/**
	 * Sets the lowest lane.
	 *
	 * @param vehicle
	 *            the vehicle
	 * @param lowestLane
	 *            the lowest lane
	 */
	public static void setLowestLane(final IAgent vehicle, final int lowestLane) {
		vehicle.setInt(LOWEST_LANE_KEY, lowestLane);
	}

	/** Uses the slot bound to this species. */
	@setter (LOWEST_LANE)
	public void setLowestLaneForDrivingSpecies(final IAgent vehicle, final int lowestLane) {
		lowestLaneSlot.setInt(vehicle, lowestLane);
	}

	/**
	 * Gets the distance to goal.
	 *
	 * @param vehicle
	 *            the vehicle
	 * @return the distance to goal
	 */
	public static double getDistanceToGoal(final IAgent vehicle) {
		return vehicle.getFloat(DISTANCE_TO_GOAL_KEY);
	}

	/** Uses the slot bound to this species. */
	@getter (DISTANCE_TO_GOAL)
	public double getDistanceToGoalForDrivingSpecies(final IAgent vehicle) {
		return distanceToGoalSlot.getFloat(vehicle);
	}

	/**
	 * Gets the distance to current target.
	 *
	 * @param vehicle
	 *            the vehicle
	 * @return the distance to current target
	 */
	public static double getDistanceToCurrentTarget(final IAgent vehicle) {
		return vehicle.getFloat(DISTANCE_TO_CURRENT_TARGET_KEY);
	}

	/** Uses the slot bound to this species. */
	@getter (DISTANCE_TO_CURRENT_TARGET)
	public double getDistanceToCurrentTargetForDrivingSpecies(final IAgent vehicle) {
		return distanceToCurrentTargetSlot.getFloat(vehicle);
	}

	/**
	 * Sets the distance to current target.
	 *
	 * @param vehicle
	 *            the vehicle
	 * @param dist
	 *            the dist
	 */
	public static void setDistanceToCurrentTarget(final IAgent vehicle, final double dist) {
		vehicle.setFloat(DISTANCE_TO_CURRENT_TARGET_KEY, dist);
	}

	/** Uses the slot bound to this species. */
	@setter (DISTANCE_TO_CURRENT_TARGET)
	public void setDistanceToCurrentTargetForDrivingSpecies(final IAgent vehicle, final double dist) {
		distanceToCurrentTargetSlot.setFloat(vehicle, dist);
	}

	/**
	 * Gets the min safety distance.
	 *
	 * @param vehicle
	 *            the vehicle
	 * @return the min safety distance
	 */
	public static double getMinSafetyDistance(final IAgent vehicle) {
		return vehicle.getFloat(MIN_SAFETY_DISTANCE_KEY);
	}

	/** Uses the slot bound to this species. */
	@getter (MIN_SAFETY_DISTANCE)
	public double getMinSafetyDistanceForDrivingSpecies(final IAgent vehicle) {
		return minSafetyDistanceSlot.getFloat(vehicle);
	}

	/**
	 * Sets the distance to goal.
	 *
	 * @param vehicle
	 *            the vehicle
	 * @param dg
	 *            the dg
	 */
	public static void setDistanceToGoal(final IAgent vehicle, final double dg) {
		vehicle.setFloat(DISTANCE_TO_GOAL_KEY, dg);
	}

	/** Uses the slot bound to this species. */
	@setter (DISTANCE_TO_GOAL)
	public void setDistanceToGoalForDrivingSpecies(final IAgent vehicle, final double dg) {
		distanceToGoalSlot.setFloat(vehicle, dg);
	}

	/**
	 * Gets the num lanes occupied.
	 *
	 * @param vehicle
	 *            the vehicle
	 * @return the num lanes occupied
	 */
	public static Integer getNumLanesOccupied(final IAgent vehicle) {
		return vehicle.getAttribute(NUM_LANES_OCCUPIED_KEY);
	}

	/** Uses the slot bound to this species. */
	@getter (NUM_LANES_OCCUPIED)
	public Integer getNumLanesOccupiedForDrivingSpecies(final IAgent vehicle) {
		return numLanesOccupiedSlot.get(vehicle);
	}

	/**
	 * Sets the num lanes occupied.
	 *
	 * @param vehicle
	 *            the vehicle
	 * @param value
	 *            the value
	 */
	public static void setNumLanesOccupied(final IAgent vehicle, final Integer value) {
		vehicle.setAttribute(NUM_LANES_OCCUPIED_KEY, value);
	}

	/** Uses the slot bound to this species. */
	@setter (NUM_LANES_OCCUPIED)
	public void setNumLanesOccupiedForDrivingSpecies(final IAgent vehicle, final Integer value) {
		numLanesOccupiedSlot.set(vehicle, value);
	}

	/**
	 * Gets the leading vehicle.
	 *
	 * @param vehicle
	 *            the vehicle
	 * @return the leading vehicle
	 */
	public static IAgent getLeadingVehicle(final IAgent vehicle) {
		return vehicle.getAttribute(LEADING_VEHICLE_KEY);
	}

	/** Uses the slot bound to this species. */
	@getter (LEADING_VEHICLE)
	public IAgent getLeadingVehicleForDrivingSpecies(final IAgent vehicle) {
		return leadingVehicleSlot.get(vehicle);
	}

	/**
	 * Sets the leading vehicle read only.
	 *
	 * @param vehicle
	 *            the vehicle
	 * @param leadingVehicle
	 *            the leading vehicle
	 */
	@setter (LEADING_VEHICLE)
	public static void setLeadingVehicleReadOnly(final IAgent vehicle, final IAgent leadingVehicle) {
		// read-only
	}

	/**
	 * Sets the leading vehicle.
	 *
	 * @param vehicle
	 *            the vehicle
	 * @param leadingVehicle
	 *            the leading vehicle
	 */
	public static void setLeadingVehicle(final IAgent vehicle, final IAgent leadingVehicle) {
		vehicle.setAttribute(LEADING_VEHICLE_KEY, leadingVehicle);
	}

	/**
	 * Gets the leading distance.
	 *
	 * @param vehicle
	 *            the vehicle
	 * @return the leading distance
	 */
	public static double getLeadingDistance(final IAgent vehicle) {
		return vehicle.getFloat(LEADING_DISTANCE_KEY);
	}

	/** Uses the slot bound to this species. */
	@getter (LEADING_DISTANCE)
	public double getLeadingDistanceForDrivingSpecies(final IAgent vehicle) {
		return leadingDistanceSlot.getFloat(vehicle);
	}

	/**
	 * Gets the leading speed.
	 *
	 * @param vehicle
	 *            the vehicle
	 * @return the leading speed
	 */
	public static double getLeadingSpeed(final IAgent vehicle) {
		return vehicle.getFloat(LEADING_SPEED_KEY);
	}

	/** Uses the slot bound to this species. */
	@getter (LEADING_SPEED)
	public double getLeadingSpeedForDrivingSpecies(final IAgent vehicle) {
		return leadingSpeedSlot.getFloat(vehicle);
	}

	/**
	 * Sets the leading distance read only.
	 *
	 * @param vehicle
	 *            the vehicle
	 * @param leadingDist
	 *            the leading dist
	 */
	@setter (LEADING_DISTANCE)
	public static void setLeadingDistanceReadOnly(final IAgent vehicle, final double leadingDist) {
		// read-only
	}

	/**
	 * Sets the leading distance.
	 *
	 * @param vehicle
	 *            the vehicle
	 * @param leadingDist
	 *            the leading dist
	 */
	public static void setLeadingDistance(final IAgent vehicle, final double leadingDist) {
		vehicle.setFloat(LEADING_DISTANCE_KEY, leadingDist);
	}

	/**
	 * Sets the leading speed read only.
	 *
	 * @param vehicle
	 *            the vehicle
	 * @param leadingSpeed
	 *            the leading speed
	 */
	@setter (LEADING_SPEED)
	public static void setLeadingSpeedReadOnly(final IAgent vehicle, final double leadingSpeed) {
		// read-only
	}

	/**
	 * Sets the leading speed.
	 *
	 * @param vehicle
	 *            the vehicle
	 * @param leadingSpeed
	 *            the leading speed
	 */
	public static void setLeadingSpeed(final IAgent vehicle, final double leadingSpeed) {
		vehicle.setFloat(LEADING_SPEED_KEY, leadingSpeed);
	}

	/**
	 * Sets the follower.
	 *
	 * @param vehicle
	 *            the vehicle
	 * @param follower
	 *            the follower
	 */
	public static void setFollower(final IAgent vehicle, final IAgent follower) {
		vehicle.setAttribute(FOLLOWER_KEY, follower);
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
		IAgent node = (IAgent) scope.getArg("node", IType.AGENT);
		IAgent road = (IAgent) scope.getArg("new_road", IType.AGENT);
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
		double vehicleLength = getVehicleLength(vehicle);
		ISpecies context = vehicle.getSpecies();

		// additional conditions to cross the intersection, defined by the user
		IStatement.WithArgs actionTNR = context.getAction("test_next_road");
		Arguments argsTNR = new Arguments();
		argsTNR.put("new_road", GAML.getExpressionDescriptionFactory().createConstantNoCache(newRoad));
		actionTNR.setRuntimeArgs(scope, argsTNR);
		if (!(Boolean) actionTNR.executeOn(scope)) return false;

		IAgent currentRoad = vehicle.getAttribute(CURRENT_ROAD_KEY);
		// Don't need to do these checks if the vehicle was just initialized
		if (currentRoad != null) {
			// Check traffic lights
			List<List> stops = (List<List>) node.getAttribute(RoadNodeSkill.STOP_KEY);
			// TODO: it is wrong to rescale proba of 1.0 wrt time step
			// List<Double> probasRespectStops = new ArrayList<>();
			// double timeStep =
			// scope.getSimulation().getClock().getStepInSeconds();
			// for (double p : getProbasRespectStops(vehicle)) {
			// probasRespectStops.add(rescaleProba(p, timeStep));
			// }
			List<Double> probasRespectStops = getProbasRespectStops(vehicle);
			for (int i = 0; i < stops.size(); i++) {
				Boolean stop = stops.get(i).contains(currentRoad);
				if (stop && (probasRespectStops.size() <= i || Random.opFlip(scope, probasRespectStops.get(i))))
					return false;
			}

			// Check for vehicles blocking at intersection
			// road node blocking information, which is a map: vehicle -> list
			// of blocked roads
			Map<IAgent, List<IAgent>> blockInfo = (Map<IAgent, List<IAgent>>) node.getAttribute(RoadNodeSkill.BLOCK_KEY);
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
			double probaRespectPriorities = getProbaRespectPriorities(vehicle);
			if (!Random.opFlip(scope, probaRespectPriorities)) return true;

			Boolean rightSide = getRightSideDriving(vehicle);
			List<IAgent> priorityRoads = (List<IAgent>) node.getAttribute(RoadNodeSkill.PRIORITY_ROADS_KEY);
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
			double speed = Math.max(0.5, getSpeed(vehicle));
			double safetyDistCoeff = getSafetyDistanceCoeff(vehicle);
			double distToNode = getDistanceToCurrentTarget(vehicle);
			List<IAgent> roadsIn = node.getAttribute(RoadNodeSkill.ROADS_IN_KEY);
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
					for (OrderedBidiMap<IAgent, Double> vehicleOrderMap : RoadSkill.getVehicleOrdering(otherInRoad)) {
						// The vehicle closest to the end of the road
						OrderedBidiMap<Double, IAgent> distMap = vehicleOrderMap.inverseBidiMap();
						if (distMap.isEmpty()) { continue; }
						double otherDistToNode = distMap.lastKey();
						IAgent otherVehicle = distMap.get(otherDistToNode);
						if (otherVehicle == null || otherVehicle.dead()) { continue; }
						double otherVehicleLength = getVehicleLength(otherVehicle);
						double otherSpeed = getSpeed(otherVehicle);
						if (getCurrentTarget(otherVehicle) != node) {
							// Other vehicle is actually going away from the
							// intersection
							otherSpeed = -otherSpeed;
						}
						double gap = distToNode + otherDistToNode - (vehicleLength / 2 + otherVehicleLength / 2);

						if (getSpeed(otherVehicle) > 0.0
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
		IGraph graph = (IGraph) scope.getArg("graph", IType.GRAPH);
		IList<IAgent> nodes = (IList) scope.getArg("nodes", IType.LIST);
		IAgent target = (IAgent) scope.getArg("target", IType.AGENT);
		IAgent source = (IAgent) scope.getArg("source", IType.AGENT);

		IAgent vehicle = getCurrentAgent(scope);
		IPath path;

		// allow reverse travel on road to compute path for agents on road side
		// only
		if (canIgnoreOnewayForDrivingSpecies(vehicle)) { graph.setDirected(false); }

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
			setCurrentPathForDrivingSpecies(vehicle, path);
			return path;
		}
		clearDrivingStates(scope);
		return null;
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
		GamaSpatialGraph graph = (GamaSpatialGraph) scope.getArg("graph", IType.GRAPH);
		Map<IAgent, Double> roadProba = (Map) scope.getArg("proba_roads", IType.MAP);
		if (graph == null) throw GamaRuntimeException.error("The parameter `graph` must be set", scope);

		IAgent initNode = null;
		// initialize starting location
		if (getCurrentRoadForDrivingSpecies(vehicle) == null) {
			IList<IShape> nodes = graph.getVertices();
			IShape shape = SpatialQueries.closest_to(scope, nodes, vehicle);
			initNode = shape.getAgent();
			setLocation(vehicle, initNode.getLocation());
			setCurrentTargetForDrivingSpecies(vehicle, initNode);
			setNextRoadForDrivingSpecies(vehicle, chooseNextRoadRandomly(scope, graph, initNode, roadProba));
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
		IPath path = getCurrentPathForDrivingSpecies(vehicle);
		if (path == null) {
			String msg = String.format(
					"%s is not driving because it has not been assigned a valid path. "
							+ "The action `compute_path` might have been used with the same source and target node.",
					vehicle.getName());
			throw GamaRuntimeException.warning(msg, scope);
		}
		// Initialize the first road
		if (getCurrentIndexForDrivingSpecies(vehicle) == -1) {
			setNextRoadForDrivingSpecies(vehicle, (IAgent) path.getEdgeList().get(0));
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
		IAgent newRoad = (IAgent) scope.getArg("new_road", IType.AGENT);
		int numRoadLanes = RoadSkill.getNumLanes(newRoad);
		IAgent vehicle = getCurrentAgent(scope);
		int numLanesOccupied = getNumLanesOccupiedForDrivingSpecies(vehicle);
		int currentLowestLane = getLowestLaneForDrivingSpecies(vehicle);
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
		possibleRoads.addAll(RoadNodeSkill.getRoadsOut(node));
		if (canIgnoreOnewayForDrivingSpecies(vehicle)) {
			possibleRoads.addAll(RoadNodeSkill.getRoadsIn(node));
			possibleRoads.remove(getCurrentRoadForDrivingSpecies(vehicle));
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
		List<IAgent> inRoads = (List<IAgent>) node.getAttribute(RoadNodeSkill.ROADS_IN_KEY);
		if (inRoads.size() <= 1) return;
		// list of the roads that will be blocked by this vehicle
		List<IAgent> blockedRoads = GamaListFactory.create(Types.AGENT);
		for (IAgent road : inRoads) {
			// do not block the linked road associated to the new road
			if (!road.getLocation().equals(newRoad.getLocation())) { blockedRoads.add(road); }
		}
		if (!blockedRoads.isEmpty()) {
			IAgent vehicle = getCurrentAgent(scope);
			Map<IAgent, List<IAgent>> blockInfo = (Map<IAgent, List<IAgent>>) node.getAttribute(RoadNodeSkill.BLOCK_KEY);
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
		int numLanesOccupied = getNumLanesOccupiedForDrivingSpecies(vehicle);
		int currentLowestLane = getLowestLaneForDrivingSpecies(vehicle);

		// Get all occupying lanes using `lowest_lane` and `num_lanes_occupied`
		Set<Integer> oldLanes = IntStream.range(currentLowestLane, currentLowestLane + numLanesOccupied).boxed()
				.collect(Collectors.toCollection(LinkedHashSet::new));
		Set<Integer> newLanes = IntStream.range(newLowestLane, newLowestLane + numLanesOccupied).boxed()
				.collect(Collectors.toCollection(LinkedHashSet::new));

		IAgent correctRoad = getCurrentRoadForDrivingSpecies(vehicle);
		int numLanesCorrect = RoadSkill.getNumLanes(correctRoad);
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
		setDistanceToCurrentTargetForDrivingSpecies(vehicle, newDistToCurrentTarget);
		setLowestLaneForDrivingSpecies(vehicle, newLowestLane);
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

		IAgent finalTarget = getFinalTargetForDrivingSpecies(vehicle);
		Pair<Integer, Double> laneAndAccPair;
		double remainingTime = scope.getSimulation().getClock().getStepInSeconds();
		int cnt = 0;
		while (remainingTime > 0) {
			cnt += 1;
			IPoint loc = vehicle.getLocation();
			IAgent currentTarget = getCurrentTargetForDrivingSpecies(vehicle);
			IPoint targetLoc = currentTarget.getLocation();

			if (!isDrivingRandomly
					&& getCurrentIndexForDrivingSpecies(vehicle) == currentPathSlot.get(vehicle).getEdgeList().size() - 1
					&& loc.equals(finalTarget.getLocation())) { // Final node in
				// path
				clearDrivingStates(scope);
				return true;
			}
			if (loc.equals(targetLoc)) { // Intermediate node in path
				IAgent newRoad = getNextRoadForDrivingSpecies(vehicle);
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
				IPoint srcNodeLoc = RoadSkill.getSourceNode(newRoad).getLocation();
				boolean violatingOneway = !loc.equals(srcNodeLoc);
				// check traffic lights and vehicles coming from other roads
				if (!readyToCross(scope, vehicle, currentTarget, newRoad)) {
					setSpeedForDrivingSpecies(vehicle, 0.0);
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
					setSpeedForDrivingSpecies(vehicle, newSpeed);
					double probaBlock = getProbaBlockNodeForDrivingSpecies(vehicle);
					boolean goingToBlock = Random.opFlip(scope, probaBlock);
					IAgent currentRoad = getCurrentRoadForDrivingSpecies(vehicle);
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
					int newEdgeIdx = getCurrentIndexForDrivingSpecies(vehicle) + 1;
					IPath path = getCurrentPathForDrivingSpecies(vehicle);
					newTarget = (IAgent) path.getVertexList().get(newEdgeIdx + 1);
					if (newEdgeIdx < path.getEdgeList().size() - 1) {
						nextNextRoad = (IAgent) path.getEdgeList().get(newEdgeIdx + 1);
					} else {
						nextNextRoad = null;
					}
					setCurrentIndexForDrivingSpecies(vehicle, newEdgeIdx);
				} else {
					newTarget = !violatingOneway ? RoadSkill.getTargetNode(newRoad) : RoadSkill.getSourceNode(newRoad);
					nextNextRoad = chooseNextRoadRandomly(scope, graph, newTarget, roadProba);
				}
				setNextRoadForDrivingSpecies(vehicle, nextNextRoad);
				setCurrentTargetForDrivingSpecies(vehicle, newTarget);
				setViolatingOnewayForDrivingSpecies(vehicle, violatingOneway);

				unregister(scope, vehicle);
				int newLane = laneAndAccPair.getLeft();
				RoadSkill.register(scope, vehicle, newRoad, newLane);
			} else {
				IAgent currentRoad = getCurrentRoadForDrivingSpecies(vehicle);
				int lowestLane = getLowestLaneForDrivingSpecies(vehicle);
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
		IAgent currentRoad = getCurrentRoadForDrivingSpecies(vehicle);
		IAgent currentTarget = getCurrentTargetForDrivingSpecies(vehicle);
		int currentSegment = getSegmentIndexForDrivingSpecies(vehicle);
		double distToGoal = getDistanceToGoalForDrivingSpecies(vehicle);
		boolean violatingOneway = isViolatingOnewayForDrivingSpecies(vehicle);
		IPoint loc = vehicle.getLocation();

		double speed = getSpeedForDrivingSpecies(vehicle);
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
					setLocation(vehicle, endPt);
				} else {
					vehicle.setLocation(endPt);
					final IPoint segStart = !violatingOneway ? GamaPointFactory.create(coords[currentSegment])
							: GamaPointFactory.create(coords[currentSegment + 1]);
					final Double segHeading =
							getTopology(vehicle).directionInDegreesTo(vehicle.getScope(), segStart, endPt);
					if (segHeading != null) { setHeading(vehicle, segHeading); }
				}
				setDistanceToGoalForDrivingSpecies(vehicle, 0.0);
				setDistanceToCurrentTargetForDrivingSpecies(vehicle, 0.0);
				updateVehicleOrdering(scope, newLowestLane, 0.0);
				return distToGoal < EPSILON ? time : time - distToGoal / newSpeed;
			}
			// Move to a new segment
			remainingDist -= distToGoal;
			loc = endPt;
			currentSegment = !violatingOneway ? currentSegment + 1 : currentSegment - 1;
			endPt = !violatingOneway ? GamaPointFactory.create(coords[currentSegment + 1])
					: GamaPointFactory.create(coords[currentSegment]);
			distToGoal = RoadSkill.getSegmentLengths(currentRoad).get(currentSegment);
		}

		double ratio = remainingDist / distToGoal;
		double newX = loc.getX() + ratio * (endPt.getX() - loc.getX());
		double newY = loc.getY() + ratio * (endPt.getY() - loc.getY());
		// When the vehicle has crossed one or more segments during this step, agent.getLocation()
		// is still the step-start position, not the start of the current segment. setLocation uses
		// agent.getLocation() as oldLocation for heading computation, so we first park the agent
		// silently at loc (the current segment start) so the heading is computed along this segment.
		if (!loc.equals(vehicle.getLocation())) { vehicle.setLocation(loc); }
		setLocation(vehicle, GamaPointFactory.create(newX, newY));
		setSpeedForDrivingSpecies(vehicle, newSpeed);
		setAcceleration(vehicle, accel);
		setDistanceToGoalForDrivingSpecies(vehicle, distToGoal - remainingDist);
		setSegmentIndexForDrivingSpecies(vehicle, currentSegment);

		updateVehicleOrdering(scope, newLowestLane, getDistanceToCurrentTargetForDrivingSpecies(vehicle) - distMoved);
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
		double speed = getSpeedForDrivingSpecies(vehicle) + acceleration * dt;
		return Math.max(0.0, speed);
	}

	/**
	 * Clears information after the vehicle has reached the final target in its path
	 *
	 * @param scope
	 */
	private void clearDrivingStates(final IScope scope) {
		IAgent vehicle = getCurrentAgent(scope);
		setCurrentIndexForDrivingSpecies(vehicle, -1);
		setCurrentTargetForDrivingSpecies(vehicle, null);
		setFinalTargetForDrivingSpecies(vehicle, null);
		setCurrentPathForDrivingSpecies(vehicle, null);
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
		IAgent currentRoad = getCurrentRoad(driver);
		if (currentRoad == null) return false;

		Integer lowestLane = driver.getAttribute(LOWEST_LANE_KEY);
		int numLanesOccupied = driver.getInt(NUM_LANES_OCCUPIED_KEY);
		for (int i = 0; i < numLanesOccupied; i += 1) {
			int lane = lowestLane + i;
			RoadSkill.getVehicleOrderingMap(scope, currentRoad, lane).remove(driver);
		}
		setCurrentRoad(driver, null);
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
		final IAgent target = (IAgent) scope.getArg("target", IType.GEOMETRY);
		IPath current_path = getCurrentPathForDrivingSpecies(agent);
		final IAgent finalTarget = getFinalTargetForDrivingSpecies(agent);

		if (target == null) throw GamaRuntimeException
				.create(new IllegalArgumentException("target parameter in goto_drive can not be null"), scope);

		if (finalTarget != null && !finalTarget.getLocation().equals(target.getLocation())) {
			// agent changed course, we have to recompute path

			// check if there is a given path to follow
			final IPath path = (IPath) scope.getArg("follow", IType.PATH);

			if (path != null && !current_path.equals(path)) {
				// we changed path, let's update it
				setCurrentPathForDrivingSpecies(agent, path);
				setFinalTargetForDrivingSpecies(agent, target);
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
			Object o = scope.getArg("on", IType.NONE);
			scope.getExecutionContext().putLocalVar("graph", o);
			primComputePath(scope);

		}
		return getCurrentPathForDrivingSpecies(agent);
	}

}
