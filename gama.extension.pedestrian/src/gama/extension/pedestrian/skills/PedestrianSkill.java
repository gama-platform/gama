/*******************************************************************************************************
 *
 * PedestrianSkill.java, in gama.extension.pedestrian, is part of the source code of the GAMA modeling and simulation
 * platform (v.2025-03).
 *
 * (c) 2007-2026 UMI 209 UMMISCO IRD/SU & Partners (IRIT, MIAT, ESPACE-DEV, CTU)
 *
 * Visit https://github.com/gama-platform/gama for license information and contacts.
 *
 ********************************************************************************************************/
package gama.extension.pedestrian.skills;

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
import gama.api.runtime.scope.IScope;
import gama.api.types.geometry.GamaPointFactory;
import gama.api.types.geometry.GamaShapeFactory;
import gama.api.types.geometry.IPoint;
import gama.api.types.geometry.IShape;
import gama.api.types.graph.IPath;
import gama.api.types.graph.ISpatialGraph;
import gama.api.types.list.GamaListFactory;
import gama.api.types.list.IList;
import gama.api.types.map.GamaMapFactory;
import gama.api.types.map.IMap;
import gama.api.types.misc.IContainer;
import gama.core.population.MetaPopulation;
import gama.core.topology.graph.GraphTopology;
import gama.gaml.operators.Maths;
import gama.gaml.operators.Random;
import gama.gaml.operators.spatial.SpatialCreation;
import gama.gaml.operators.spatial.SpatialOperators;
import gama.gaml.operators.spatial.SpatialProperties;
import gama.gaml.operators.spatial.SpatialPunctal;
import gama.gaml.operators.spatial.SpatialQueries;
import gama.gaml.skills.MovingSkill;

/**
 * The Class PedestrianSkill.
 */
@skill (
		name = "pedestrian",
		concept = { IConcept.TRANSPORT, IConcept.SKILL },
		doc = @doc ("A skill that provides agent with the ability to walk on continuous space while"
				+ " finding their way on a virtual network"))
@vars ({ @variable (
		name = "shoulder_length",
		type = IType.FLOAT,
		init = "0.45",
		doc = @doc ("The width of the pedestrian (in meters) - classic values: [0.39, 0.515]")),
		@variable (
				name = "minimal_distance",
				type = IType.FLOAT,
				init = "0.0",
				doc = @doc ("Minimal distance between pedestrians")),
		@variable (
				name = "pedestrian_consideration_distance",
				type = IType.FLOAT,
				init = "2.0",
				doc = @doc ("Distance of consideration of other pedestrians (to compute the nearby obstacles, used as distance, the max between this value and (step * speed) - classic value: 3.5m")),
		@variable (
				name = "obstacle_consideration_distance",
				type = IType.FLOAT,
				init = "2.0",
				doc = @doc ("Distance of consideration of obstacles (to compute the nearby obstacles, used as distance, the max between this value and (step * speed) - classic value: 3.5m")),
		@variable (
				name = "avoid_other",
				type = IType.BOOL,
				init = "true",
				doc = @doc ("has the pedestrian to avoid other pedestrians?")),
		@variable (
				name = "obstacle_species",
				type = IType.LIST,
				init = "[]",
				doc = @doc ("the list of species that are considered as obstacles")),
		@variable (
				name = "pedestrian_species",
				type = IType.LIST,
				init = "[]",
				doc = @doc ("the list of species that are considered as pedestrians")),
		@variable (
				name = "proba_detour",
				type = IType.FLOAT,
				init = "0.1",
				doc = @doc ("probability to accept to do a detour")),
		@variable (
				name = "A_pedestrians_SFM",
				type = IType.FLOAT,
				init = "4.5",
				doc = @doc ("Value of A in the SFM model for pedestrians - the force of repulsive interactions (classic values : mean = 4.5, std = 0.3)")),
		@variable (
				name = "A_obstacles_SFM",
				type = IType.FLOAT,
				init = "4.5",
				doc = @doc ("Value of A in the SFM model for obstacles - the force of repulsive interactions (classic values : mean = 4.5, std = 0.3)")),
		@variable (
				name = "B_pedestrians_SFM",
				type = IType.FLOAT,
				init = "2.0",
				doc = @doc ("Value of B in the SFM model for pedestrians - the range (in meters) of repulsive interactions")),
		@variable (
				name = "B_obstacles_SFM",
				type = IType.FLOAT,
				init = "2.0",
				doc = @doc ("Value of B in the SFM model for obstacles - the range (in meters) of repulsive interactions")),
		@variable (
				name = "k_SFM",
				type = IType.FLOAT,
				init = "200",
				doc = @doc ("Value of k in the SFM model: force counteracting body compression")),
		@variable (
				name = "kappa_SFM",
				type = IType.FLOAT,
				init = "400",
				doc = @doc ("Value of kappa in the SFM model: friction counteracting body compression")),
		@variable (
				name = "relaxion_SFM",
				type = IType.FLOAT,
				init = "0.54",
				doc = @doc ("Value of relaxion in the SFM model - the amount of delay time for an agent to adapt.(classic values : mean = 0.54, std = 0.05)")),
		@variable (
				name = "gama_SFM",
				type = IType.FLOAT,
				init = "0.35",
				doc = @doc ("Value of gama in the SFM model  the amount of normal social force added in tangential direction. between 0.0 and 1.0 (classic values : mean = 0.35, std = 0.01)")),
		@variable (
				name = "lambda_SFM",
				type = IType.FLOAT,
				init = "0.5",
				doc = @doc ("Value of lambda in the SFM model - the (an-)isotropy (between 0.0 and 1.0)")),
		@variable (
				name = "n_SFM",
				type = IType.FLOAT,
				init = "2.0",
				doc = @doc ("Value of n in the SFM model (classic values : mean = 2.0, std = 0.1)")),
		@variable (
				name = "n_prime_SFM",
				type = IType.FLOAT,
				init = "3.0",
				doc = @doc ("Value of n\' in the SFM model (classic values : mean = 3.0, std = 0.7)")),
		@variable (
				name = "pedestrian_model",
				type = IType.STRING,
				init = "'simple'",
				doc = @doc ("Model use for the movement of agents (Social Force Model). Can be either \"simple\" "
						+ "or \"advanced\" (default) for different versions of SFM Helbing model")),

		@variable (
				name = "velocity",
				type = IType.POINT,
				init = "{0,0,0}",
				doc = @doc ("The velocity of the pedestrian (in meters)")),
		@variable (
				name = "forces",
				type = IType.MAP,
				init = "[]",
				doc = @doc ("the map of forces")),
		@variable (
				name = "final_waypoint",
				type = IType.GEOMETRY,
				init = "nil",
				doc = @doc ("the final waypoint of the agent")),
		@variable (
				name = "current_waypoint",
				type = IType.GEOMETRY,
				init = "nil",
				doc = @doc ("the current waypoint of the agent")),
		@variable (
				name = "current_index",
				type = IType.INT,
				init = "0",
				doc = @doc ("the current index of the agent waypoint (according to the waypoint list)")),
		@variable (
				name = "waypoints",
				type = IType.LIST,
				of = IType.GEOMETRY,
				init = "[]",
				doc = @doc ("the current list of points/shape that the agent has to reach (path)")),
		@variable (
				name = "roads_waypoints",
				type = IType.MAP,
				init = "[]",
				doc = @doc ("for each waypoint, the associated road")),
		@variable (
				name = "use_geometry_waypoint",
				type = IType.BOOL,
				init = "false",
				doc = @doc ("use geometries as waypoint instead of points")),
		@variable (
				name = "tolerance_waypoint",
				type = IType.FLOAT,
				init = "1.0",
				doc = @doc ("maximum distance from a waypoint (in meters) to consider that an agent is arrived at the waypoint")),
		@variable (
				name = "path_deviation",
				type = IType.FLOAT,
				init = "0.0",
				doc = @doc ("""
						Deviation intensity (0.0-1.0) for shortest-path alteration. The value determines a fixed number of \
						intermediate vertices on the shortest path to alter: round(path_deviation * nb_intermediate_vertices). \
						0.0 means shortest path unchanged.""")),
		@variable (
				name = "path_deviation_radius",
				type = IType.FLOAT,
				init = "30.0",
				doc = @doc ("Search radius (in model units) around each selected shortest-path pivot to sample candidate via nodes. "
						+ "Candidates are constrained to avoid shortest-path vertices and to stay reasonably closer to the endpoint."))

})
public class PedestrianSkill extends MovingSkill {

	// ---------- CONSTANTS -------------- //

	/** The Constant PEDESTRIAN_MODEL. */
	// General mode of walking
	public final static String PEDESTRIAN_MODEL = "pedestrian_model";

	/** The Constant SHOULDER_LENGTH. */
	public final static String SHOULDER_LENGTH = "shoulder_length";

	/** The Constant MINIMAL_DISTANCE. */
	public final static String MINIMAL_DISTANCE = "minimal_distance";

	/** The Constant CURRENT_TARGET. */
	public final static String CURRENT_TARGET = "current_waypoint";

	/** The Constant OBSTACLE_CONSIDERATION_DISTANCE. */
	public final static String OBSTACLE_CONSIDERATION_DISTANCE = "obstacle_consideration_distance";

	/** The Constant PEDESTRIAN_CONSIDERATION_DISTANCE. */
	public final static String PEDESTRIAN_CONSIDERATION_DISTANCE = "pedestrian_consideration_distance";

	/** The Constant PROBA_DETOUR. */
	public final static String PROBA_DETOUR = "proba_detour";

	/** The Constant AVOID_OTHER. */
	public final static String AVOID_OTHER = "avoid_other";

	/** The Constant OBSTACLE_SPECIES. */
	public final static String OBSTACLE_SPECIES = "obstacle_species";

	/** The Constant PEDESTRIAN_SPECIES. */
	public final static String PEDESTRIAN_SPECIES = "pedestrian_species";

	/** The Constant VELOCITY. */
	public final static String VELOCITY = "velocity";

	/** The Constant FORCES. */
	public final static String FORCES = "forces";

	/** The Constant A_PEDESTRIAN_SFM. */
	public final static String A_PEDESTRIAN_SFM = "A_pedestrians_SFM";

	/** The Constant A_OBSTACLES_SFM. */
	public final static String A_OBSTACLES_SFM = "A_obstacles_SFM";

	/** The Constant B_PEDESTRIAN_SFM. */
	public final static String B_PEDESTRIAN_SFM = "B_pedestrians_SFM";

	/** The Constant B_OBSTACLES_SFM. */
	public final static String B_OBSTACLES_SFM = "B_obstacles_SFM";

	/** The Constant K_SFM. */
	public final static String K_SFM = "k_SFM";

	/** The Constant KAPPA_SFM. */
	public final static String KAPPA_SFM = "kappa_SFM";

	/** The Constant RELAXION_SFM. */
	public final static String RELAXION_SFM = "relaxion_SFM";

	/** The Constant GAMA_SFM. */
	public final static String GAMA_SFM = "gama_SFM";

	/** The Constant lAMBDA_SFM. */
	public final static String lAMBDA_SFM = "lambda_SFM";

	/** The Constant N_SFM. */
	public final static String N_SFM = "n_SFM";

	/** The Constant N_PRIME_SFM. */
	public final static String N_PRIME_SFM = "n_prime_SFM";

	/** The Constant CURRENT_TARGET_GEOM. */
	public final static String CURRENT_TARGET_GEOM = "current_waypoint_geom";

	/** The Constant CURRENT_INDEX. */
	public final static String CURRENT_INDEX = "current_index";

	/** The Constant FINAL_TARGET. */
	public final static String FINAL_TARGET = "final_waypoint";

	/** The Constant PEDESTRIAN_GRAPH. */
	public final static String PEDESTRIAN_GRAPH = "pedestrian_graph";

	/** The Constant TOLERANCE_TARGET. */
	public final static String TOLERANCE_TARGET = "tolerance_waypoint";

	/** The Constant USE_GEOMETRY_TARGET. */
	public final static String USE_GEOMETRY_TARGET = "use_geometry_waypoint";

	/** The Constant COMPUTE_VIRTUAL_PATH. */
	// ACTION
	public final static String COMPUTE_VIRTUAL_PATH = "compute_virtual_path";

	/** The Constant WALK. */
	public final static String WALK = "walk";

	/** The Constant WALK_TO. */
	public final static String WALK_TO = "walk_to";

	/** The Constant PATH_DEVIATION. */
	public final static String PATH_DEVIATION = "path_deviation";

	/** The Constant PATH_DEVIATION_RADIUS. */
	public final static String PATH_DEVIATION_RADIUS = "path_deviation_radius";

	// ---------- VARIABLES GETTER AND SETTER ------------- //

	/** The Constant TARGETS. */
	public final static String TARGETS = "waypoints";

	/** The Constant ROADS_TARGET. */
	public final static String ROADS_TARGET = "roads_waypoints";

	/** Typed key of {@code shoulder_length}. */
	@attribute_key (SHOULDER_LENGTH) public static final FloatAttributeKey SHOULDER_LENGTH_KEY =
			new FloatAttributeKey(SHOULDER_LENGTH);

	/** Typed key of {@code minimal_distance}. */
	@attribute_key (MINIMAL_DISTANCE) public static final FloatAttributeKey MINIMAL_DISTANCE_KEY =
			new FloatAttributeKey(MINIMAL_DISTANCE);

	/** Typed key of {@code k_SFM}. */
	@attribute_key (K_SFM) public static final FloatAttributeKey K_SFM_KEY = new FloatAttributeKey(K_SFM);

	/** Typed key of {@code kappa_SFM}. */
	@attribute_key (KAPPA_SFM) public static final FloatAttributeKey KAPPA_SFM_KEY = new FloatAttributeKey(KAPPA_SFM);

	/** Typed key of {@code n_prime_SFM}. */
	@attribute_key (N_PRIME_SFM) public static final FloatAttributeKey N_PRIME_SFM_KEY =
			new FloatAttributeKey(N_PRIME_SFM);

	/** Typed key of {@code n_SFM}. */
	@attribute_key (N_SFM) public static final FloatAttributeKey N_SFM_KEY = new FloatAttributeKey(N_SFM);

	/** Typed key of {@code obstacle_consideration_distance}. */
	@attribute_key (OBSTACLE_CONSIDERATION_DISTANCE) public static final FloatAttributeKey OBSTACLE_CONSIDERATION_DISTANCE_KEY =
			new FloatAttributeKey(OBSTACLE_CONSIDERATION_DISTANCE);

	/** Typed key of {@code pedestrian_consideration_distance}. */
	@attribute_key (PEDESTRIAN_CONSIDERATION_DISTANCE) public static final FloatAttributeKey PEDESTRIAN_CONSIDERATION_DISTANCE_KEY =
			new FloatAttributeKey(PEDESTRIAN_CONSIDERATION_DISTANCE);

	/** Typed key of {@code proba_detour}. */
	@attribute_key (PROBA_DETOUR) public static final FloatAttributeKey PROBA_DETOUR_KEY =
			new FloatAttributeKey(PROBA_DETOUR);

	/** Typed key of {@code lambda_SFM}. */
	@attribute_key (lAMBDA_SFM) public static final FloatAttributeKey lAMBDA_SFM_KEY =
			new FloatAttributeKey(lAMBDA_SFM);

	/** Typed key of {@code gama_SFM}. */
	@attribute_key (GAMA_SFM) public static final FloatAttributeKey GAMA_SFM_KEY = new FloatAttributeKey(GAMA_SFM);

	/** Typed key of {@code relaxion_SFM}. */
	@attribute_key (RELAXION_SFM) public static final FloatAttributeKey RELAXION_SFM_KEY =
			new FloatAttributeKey(RELAXION_SFM);

	/** Typed key of {@code A_pedestrians_SFM}. */
	@attribute_key (A_PEDESTRIAN_SFM) public static final FloatAttributeKey A_PEDESTRIAN_SFM_KEY =
			new FloatAttributeKey(A_PEDESTRIAN_SFM);

	/** Typed key of {@code A_obstacles_SFM}. */
	@attribute_key (A_OBSTACLES_SFM) public static final FloatAttributeKey A_OBSTACLES_SFM_KEY =
			new FloatAttributeKey(A_OBSTACLES_SFM);

	/** Typed key of {@code B_pedestrians_SFM}. */
	@attribute_key (B_PEDESTRIAN_SFM) public static final FloatAttributeKey B_PEDESTRIAN_SFM_KEY =
			new FloatAttributeKey(B_PEDESTRIAN_SFM);

	/** Typed key of {@code B_obstacles_SFM}. */
	@attribute_key (B_OBSTACLES_SFM) public static final FloatAttributeKey B_OBSTACLES_SFM_KEY =
			new FloatAttributeKey(B_OBSTACLES_SFM);

	/** Typed key of {@code tolerance_waypoint}. */
	@attribute_key (TOLERANCE_TARGET) public static final FloatAttributeKey TOLERANCE_TARGET_KEY =
			new FloatAttributeKey(TOLERANCE_TARGET);

	/** Typed key of {@code path_deviation}. */
	@attribute_key (PATH_DEVIATION) public static final FloatAttributeKey PATH_DEVIATION_KEY =
			new FloatAttributeKey(PATH_DEVIATION);

	/** Typed key of {@code path_deviation_radius}. */
	@attribute_key (PATH_DEVIATION_RADIUS) public static final FloatAttributeKey PATH_DEVIATION_RADIUS_KEY =
			new FloatAttributeKey(PATH_DEVIATION_RADIUS);

	/** Typed key of {@code avoid_other}. */
	@attribute_key (AVOID_OTHER) public static final BoolAttributeKey AVOID_OTHER_KEY =
			new BoolAttributeKey(AVOID_OTHER);

	/** Typed key of {@code use_geometry_waypoint}. */
	@attribute_key (USE_GEOMETRY_TARGET) public static final BoolAttributeKey USE_GEOMETRY_TARGET_KEY =
			new BoolAttributeKey(USE_GEOMETRY_TARGET);

	/** Typed key of {@code current_index}. */
	@attribute_key (CURRENT_INDEX) public static final IntAttributeKey CURRENT_INDEX_KEY =
			new IntAttributeKey(CURRENT_INDEX);

	/** Typed key of {@code forces}. */
	@attribute_key (FORCES) public static final AttributeKey<IMap> FORCES_KEY = new AttributeKey<>(FORCES);

	/** Typed key of {@code obstacle_species}. */
	@attribute_key (OBSTACLE_SPECIES) public static final AttributeKey<IList> OBSTACLE_SPECIES_KEY =
			new AttributeKey<>(OBSTACLE_SPECIES);

	/** Typed key of {@code pedestrian_species}. */
	@attribute_key (PEDESTRIAN_SPECIES) public static final AttributeKey<IList> PEDESTRIAN_SPECIES_KEY =
			new AttributeKey<>(PEDESTRIAN_SPECIES);

	/** Typed key of {@code current_waypoint}. */
	@attribute_key (CURRENT_TARGET) public static final AttributeKey<IShape> CURRENT_TARGET_KEY =
			new AttributeKey<>(CURRENT_TARGET);

	/** Typed key of {@code velocity}. */
	@attribute_key (VELOCITY) public static final AttributeKey<IPoint> VELOCITY_KEY = new AttributeKey<>(VELOCITY);

	/** Typed key of {@code waypoints}. */
	@attribute_key (TARGETS) public static final AttributeKey<IList> TARGETS_KEY = new AttributeKey<>(TARGETS);

	/** Typed key of {@code roads_waypoints}. */
	@attribute_key (ROADS_TARGET) public static final AttributeKey<IMap> ROADS_TARGET_KEY =
			new AttributeKey<>(ROADS_TARGET);

	/** Typed key of {@code final_waypoint}. */
	@attribute_key (FINAL_TARGET) public static final AttributeKey<IShape> FINAL_TARGET_KEY =
			new AttributeKey<>(FINAL_TARGET);

	/** Typed key of {@code pedestrian_model}. */
	@attribute_key (PEDESTRIAN_MODEL) public static final AttributeKey<String> PEDESTRIAN_MODEL_KEY =
			new AttributeKey<>(PEDESTRIAN_MODEL);

	private final AttributeSlot<Double> shoulderLengthSlot = attributeSlot(SHOULDER_LENGTH_KEY);
	private final AttributeSlot<Double> minimalDistanceSlot = attributeSlot(MINIMAL_DISTANCE_KEY);
	private final AttributeSlot<Double> kSfmSlot = attributeSlot(K_SFM_KEY);
	private final AttributeSlot<Double> kappaSfmSlot = attributeSlot(KAPPA_SFM_KEY);
	private final AttributeSlot<Double> nPrimeSfmSlot = attributeSlot(N_PRIME_SFM_KEY);
	private final AttributeSlot<Double> nSfmSlot = attributeSlot(N_SFM_KEY);
	private final AttributeSlot<Double> obstacleConsiderationDistanceSlot = attributeSlot(OBSTACLE_CONSIDERATION_DISTANCE_KEY);
	private final AttributeSlot<Double> pedestrianConsiderationDistanceSlot =
			attributeSlot(PEDESTRIAN_CONSIDERATION_DISTANCE_KEY);
	private final AttributeSlot<Double> probaDetourSlot = attributeSlot(PROBA_DETOUR_KEY);
	private final AttributeSlot<Double> lambdaSfmSlot = attributeSlot(lAMBDA_SFM_KEY);
	private final AttributeSlot<Double> gamaSfmSlot = attributeSlot(GAMA_SFM_KEY);
	private final AttributeSlot<Double> relaxionSfmSlot = attributeSlot(RELAXION_SFM_KEY);
	private final AttributeSlot<Double> aPedestrianSfmSlot = attributeSlot(A_PEDESTRIAN_SFM_KEY);
	private final AttributeSlot<Double> aObstaclesSfmSlot = attributeSlot(A_OBSTACLES_SFM_KEY);
	private final AttributeSlot<Double> bPedestrianSfmSlot = attributeSlot(B_PEDESTRIAN_SFM_KEY);
	private final AttributeSlot<Double> bObstaclesSfmSlot = attributeSlot(B_OBSTACLES_SFM_KEY);
	private final AttributeSlot<Double> toleranceTargetSlot = attributeSlot(TOLERANCE_TARGET_KEY);
	private final AttributeSlot<Double> pathDeviationSlot = attributeSlot(PATH_DEVIATION_KEY);
	private final AttributeSlot<Double> pathDeviationRadiusSlot = attributeSlot(PATH_DEVIATION_RADIUS_KEY);
	private final AttributeSlot<Boolean> avoidOtherSlot = attributeSlot(AVOID_OTHER_KEY);
	private final AttributeSlot<Boolean> useGeometryTargetSlot = attributeSlot(USE_GEOMETRY_TARGET_KEY);
	private final AttributeSlot<Integer> currentIndexSlot = attributeSlot(CURRENT_INDEX_KEY);
	private final AttributeSlot<IMap> forcesSlot = attributeSlot(FORCES_KEY);
	private final AttributeSlot<IList> obstacleSpeciesSlot = attributeSlot(OBSTACLE_SPECIES_KEY);
	private final AttributeSlot<IList> pedestrianSpeciesSlot = attributeSlot(PEDESTRIAN_SPECIES_KEY);
	private final AttributeSlot<IShape> currentTargetSlot = attributeSlot(CURRENT_TARGET_KEY);
	private final AttributeSlot<IPoint> velocitySlot = attributeSlot(VELOCITY_KEY);
	private final AttributeSlot<IList> targetsSlot = attributeSlot(TARGETS_KEY);
	private final AttributeSlot<IMap> roadsTargetSlot = attributeSlot(ROADS_TARGET_KEY);
	private final AttributeSlot<IShape> finalTargetSlot = attributeSlot(FINAL_TARGET_KEY);
	private final AttributeSlot<String> pedestrianModelSlot = attributeSlot(PEDESTRIAN_MODEL_KEY);

	/**
	 * Gets the shoulder length.
	 *
	 * @param agent
	 *            the agent
	 * @return the shoulder length
	 */
	@getter (SHOULDER_LENGTH)
	public double getShoulderLength(final IAgent agent) {
		return shoulderLengthSlot.getFloat(agent);
	}

	/**
	 * Gets the forces.
	 *
	 * @param agent
	 *            the agent
	 * @return the forces
	 */
	@SuppressWarnings ("unchecked")
	@getter (FORCES)
	public IMap<IShape, IPoint> getForces(final IAgent agent) {
		return (IMap<IShape, IPoint>) forcesSlot.get(agent);
	}

	/**
	 * Sets the shoulder length.
	 *
	 * @param agent
	 *            the agent
	 * @param s
	 *            the s
	 */
	@setter (SHOULDER_LENGTH)
	public void setShoulderLength(final IAgent agent, final double s) {
		shoulderLengthSlot.setFloat(agent, s);
	}

	/**
	 * Gets the min dist.
	 *
	 * @param agent
	 *            the agent
	 * @return the min dist
	 */
	@getter (MINIMAL_DISTANCE)
	public double getMinDist(final IAgent agent) {
		return minimalDistanceSlot.getFloat(agent);
	}

	/**
	 * Sets the min dist.
	 *
	 * @param agent
	 *            the agent
	 * @param s
	 *            the s
	 */
	@setter (MINIMAL_DISTANCE)
	public void setMinDist(final IAgent agent, final double s) {
		minimalDistanceSlot.setFloat(agent, s);
	}

	/**
	 * Gets the ksfm.
	 *
	 * @param agent
	 *            the agent
	 * @return the ksfm
	 */
	@getter (K_SFM)
	public double getKSFM(final IAgent agent) {
		return kSfmSlot.getFloat(agent);
	}

	/**
	 * Sets the KSFM.
	 *
	 * @param agent
	 *            the agent
	 * @param s
	 *            the s
	 */
	@setter (K_SFM)
	public void setKSFM(final IAgent agent, final double s) {
		kSfmSlot.setFloat(agent, s);
	}

	/**
	 * Gets the kappa SFM.
	 *
	 * @param agent
	 *            the agent
	 * @return the kappa SFM
	 */
	@getter (KAPPA_SFM)
	public double getKappaSFM(final IAgent agent) {
		return kappaSfmSlot.getFloat(agent);
	}

	/**
	 * Sets the kappa SFM.
	 *
	 * @param agent
	 *            the agent
	 * @param s
	 *            the s
	 */
	@setter (KAPPA_SFM)
	public void setKappaSFM(final IAgent agent, final double s) {
		kappaSfmSlot.setFloat(agent, s);
	}

	/**
	 * Sets the N PRIM E SFM.
	 *
	 * @param agent
	 *            the agent
	 * @param val
	 *            the val
	 */
	@setter (N_PRIME_SFM)
	public void setN_PRIME_SFM(final IAgent agent, final Double val) {
		nPrimeSfmSlot.set(agent, val);
	}

	/**
	 * Gets the n prime sfm.
	 *
	 * @param agent
	 *            the agent
	 * @return the n prime sfm
	 */
	@getter (N_PRIME_SFM)
	public Double getN_PRIME_SFM(final IAgent agent) {
		return nPrimeSfmSlot.get(agent);
	}

	/**
	 * Sets the N SFM.
	 *
	 * @param agent
	 *            the agent
	 * @param val
	 *            the val
	 */
	@setter (N_SFM)
	public void setN_SFM(final IAgent agent, final Double val) {
		nSfmSlot.set(agent, val);
	}

	/**
	 * Gets the n sfm.
	 *
	 * @param agent
	 *            the agent
	 * @return the n sfm
	 */
	@getter (N_SFM)
	public Double getN_SFM(final IAgent agent) {
		return nSfmSlot.get(agent);
	}

	/**
	 * Gets the obstacle species.
	 *
	 * @param agent
	 *            the agent
	 * @return the obstacle species
	 */
	@SuppressWarnings ("unchecked")
	@getter (OBSTACLE_SPECIES)
	public IList<ISpecies> getObstacleSpecies(final IAgent agent) {
		return (IList<ISpecies>) obstacleSpeciesSlot.get(agent);
	}

	/**
	 * Sets the obstacle species.
	 *
	 * @param agent
	 *            the agent
	 * @param os
	 *            the os
	 */
	@setter (OBSTACLE_SPECIES)
	public void setObstacleSpecies(final IAgent agent, final IList<ISpecies> os) {
		obstacleSpeciesSlot.set(agent, os);
	}

	/**
	 * Gets the pedestrian species.
	 *
	 * @param agent
	 *            the agent
	 * @return the pedestrian species
	 */
	@SuppressWarnings ("unchecked")
	@getter (PEDESTRIAN_SPECIES)
	public IList<ISpecies> getPedestrianSpecies(final IAgent agent) {
		return (IList<ISpecies>) pedestrianSpeciesSlot.get(agent);
	}

	/**
	 * Sets the pedestrian species.
	 *
	 * @param agent
	 *            the agent
	 * @param os
	 *            the os
	 */
	@setter (PEDESTRIAN_SPECIES)
	public void setPedestrianSpecies(final IAgent agent, final IList<ISpecies> os) {
		pedestrianSpeciesSlot.set(agent, os);
	}

	/**
	 * Gets the current target.
	 *
	 * @param agent
	 *            the agent
	 * @return the current target
	 */
	@getter (CURRENT_TARGET)
	public IShape getCurrentTarget(final IAgent agent) {
		return currentTargetSlot.get(agent);
	}

	/**
	 * Sets the current target.
	 *
	 * @param agent
	 *            the agent
	 * @param point
	 *            the point
	 */
	@setter (CURRENT_TARGET)
	public void setCurrentTarget(final IAgent agent, final IShape point) {
		currentTargetSlot.set(agent, point);
	}

	/**
	 * Gets the obstacle consideration distance.
	 *
	 * @param agent
	 *            the agent
	 * @return the obstacle consideration distance
	 */
	@getter (OBSTACLE_CONSIDERATION_DISTANCE)
	public Double getObstacleConsiderationDistance(final IAgent agent) {
		return obstacleConsiderationDistanceSlot.get(agent);
	}

	/**
	 * Sets the obstacle consideration distance.
	 *
	 * @param agent
	 *            the agent
	 * @param val
	 *            the val
	 */
	@setter (OBSTACLE_CONSIDERATION_DISTANCE)
	public void setObstacleConsiderationDistance(final IAgent agent, final Double val) {
		obstacleConsiderationDistanceSlot.set(agent, val);
	}

	/**
	 * Gets the pedestrian consideration distance.
	 *
	 * @param agent
	 *            the agent
	 * @return the pedestrian consideration distance
	 */
	@getter (PEDESTRIAN_CONSIDERATION_DISTANCE)
	public Double getPedestrianConsiderationDistance(final IAgent agent) {
		return pedestrianConsiderationDistanceSlot.get(agent);
	}

	/**
	 * Sets the pedestrian consideration distance.
	 *
	 * @param agent
	 *            the agent
	 * @param val
	 *            the val
	 */
	@setter (PEDESTRIAN_CONSIDERATION_DISTANCE)
	public void setPedestrianConsiderationDistance(final IAgent agent, final Double val) {
		pedestrianConsiderationDistanceSlot.set(agent, val);
	}

	/**
	 * Gets the proba detour.
	 *
	 * @param agent
	 *            the agent
	 * @return the proba detour
	 */
	@getter (PROBA_DETOUR)
	public Double getProbaDetour(final IAgent agent) {
		return probaDetourSlot.get(agent);
	}

	/**
	 * Setl AMBD A SFM.
	 *
	 * @param agent
	 *            the agent
	 * @param val
	 *            the val
	 */
	@setter (lAMBDA_SFM)
	public void setlAMBDA_SFM(final IAgent agent, final Double val) {
		lambdaSfmSlot.set(agent, val);
	}

	/**
	 * Gets the l AMBD A SFM.
	 *
	 * @param agent
	 *            the agent
	 * @return the l AMBD A SFM
	 */
	@getter (lAMBDA_SFM)
	public Double getlAMBDA_SFM(final IAgent agent) {
		return lambdaSfmSlot.get(agent);
	}

	/**
	 * Sets the GAM A SFM.
	 *
	 * @param agent
	 *            the agent
	 * @param val
	 *            the val
	 */
	@setter (GAMA_SFM)
	public void setGAMA_SFM(final IAgent agent, final Double val) {
		gamaSfmSlot.set(agent, val);
	}

	/**
	 * Gets the gama sfm.
	 *
	 * @param agent
	 *            the agent
	 * @return the gama sfm
	 */
	@getter (GAMA_SFM)
	public Double getGAMA_SFM(final IAgent agent) {
		return gamaSfmSlot.get(agent);
	}

	/**
	 * Sets the proba detour.
	 *
	 * @param agent
	 *            the agent
	 * @param val
	 *            the val
	 */
	@setter (PROBA_DETOUR)
	public void setProbaDetour(final IAgent agent, final Double val) {
		probaDetourSlot.set(agent, val);
	}

	/**
	 * Gets the relaxion sfm.
	 *
	 * @param agent
	 *            the agent
	 * @return the relaxion sfm
	 */
	@getter (RELAXION_SFM)
	public Double getRELAXION_SFM(final IAgent agent) {
		return relaxionSfmSlot.get(agent);
	}

	/**
	 * Sets the RELAXIO N SFM.
	 *
	 * @param agent
	 *            the agent
	 * @param val
	 *            the val
	 */
	@setter (RELAXION_SFM)
	public void setRELAXION_SFM(final IAgent agent, final Double val) {
		relaxionSfmSlot.set(agent, val);
	}

	/**
	 * Gets the a pedestrian SFM.
	 *
	 * @param agent
	 *            the agent
	 * @return the a pedestrian SFM
	 */
	@getter (A_PEDESTRIAN_SFM)
	public Double getAPedestrian_SFM(final IAgent agent) {
		return aPedestrianSfmSlot.get(agent);
	}

	/**
	 * Sets the A pedestrian SFM.
	 *
	 * @param agent
	 *            the agent
	 * @param val
	 *            the val
	 */
	@setter (A_PEDESTRIAN_SFM)
	public void setAPedestrian_SFM(final IAgent agent, final Double val) {
		aPedestrianSfmSlot.set(agent, val);
	}

	/**
	 * Gets the a obst SFM.
	 *
	 * @param agent
	 *            the agent
	 * @return the a obst SFM
	 */
	@getter (A_OBSTACLES_SFM)
	public Double getAObstSFM(final IAgent agent) {
		return aObstaclesSfmSlot.get(agent);
	}

	/**
	 * Sets the A obst SFM.
	 *
	 * @param agent
	 *            the agent
	 * @param val
	 *            the val
	 */
	@setter (A_OBSTACLES_SFM)
	public void setAObstSFM(final IAgent agent, final Double val) {
		aObstaclesSfmSlot.set(agent, val);
	}

	/**
	 * Gets the b sfm.
	 *
	 * @param agent
	 *            the agent
	 * @return the b sfm
	 */
	@getter (B_PEDESTRIAN_SFM)
	public Double getB_SFM(final IAgent agent) {
		return bPedestrianSfmSlot.get(agent);
	}

	/**
	 * Sets the B SFM.
	 *
	 * @param agent
	 *            the agent
	 * @param val
	 *            the val
	 */
	@setter (B_PEDESTRIAN_SFM)
	public void setB_SFM(final IAgent agent, final Double val) {
		bPedestrianSfmSlot.set(agent, val);
	}

	/**
	 * Gets the b obst SFM.
	 *
	 * @param agent
	 *            the agent
	 * @return the b obst SFM
	 */
	@getter (B_OBSTACLES_SFM)
	public Double getBObstSFM(final IAgent agent) {
		return bObstaclesSfmSlot.get(agent);
	}

	/**
	 * Sets the B obst SFM.
	 *
	 * @param agent
	 *            the agent
	 * @param val
	 *            the val
	 */
	@setter (B_OBSTACLES_SFM)
	public void setBObstSFM(final IAgent agent, final Double val) {
		bObstaclesSfmSlot.set(agent, val);
	}

	/**
	 * Gets the avoid other.
	 *
	 * @param agent
	 *            the agent
	 * @return the avoid other
	 */
	@getter (AVOID_OTHER)
	public Boolean getAvoidOther(final IAgent agent) {
		return avoidOtherSlot.get(agent);
	}

	/**
	 * Sets the avoid other.
	 *
	 * @param agent
	 *            the agent
	 * @param val
	 *            the val
	 */
	@setter (AVOID_OTHER)
	public void setAvoidOther(final IAgent agent, final Boolean val) {
		avoidOtherSlot.set(agent, val);
	}

	/**
	 * Sets the velocity.
	 *
	 * @param agent
	 *            the agent
	 * @param val
	 *            the val
	 */
	@setter (VELOCITY)
	public void setVelocity(final IAgent agent, final IPoint val) {
		velocitySlot.set(agent, val);
	}

	/**
	 * Gets the velocity.
	 *
	 * @param agent
	 *            the agent
	 * @return the velocity
	 */
	@getter (VELOCITY)
	public IPoint getVelocity(final IAgent agent) {
		return velocitySlot.get(agent);
	}

	/**
	 * Gets the tolerance target.
	 *
	 * @param agent
	 *            the agent
	 * @return the tolerance target
	 */
	@getter (TOLERANCE_TARGET)
	public double getToleranceTarget(final IAgent agent) {
		return toleranceTargetSlot.getFloat(agent);
	}

	/**
	 * Sets the tolerance target.
	 *
	 * @param agent
	 *            the agent
	 * @param s
	 *            the s
	 */
	@setter (TOLERANCE_TARGET)
	public void setToleranceTarget(final IAgent agent, final double s) {
		toleranceTargetSlot.setFloat(agent, s);
	}

	/**
	 * Gets the targets.
	 *
	 * @param agent
	 *            the agent
	 * @return the targets
	 */
	@SuppressWarnings ("unchecked")
	@getter (TARGETS)
	public IList<IShape> getTargets(final IAgent agent) {
		return (IList<IShape>) targetsSlot.get(agent);
	}

	/**
	 * Gets the roads targets.
	 *
	 * @param agent
	 *            the agent
	 * @return the roads targets
	 */
	@getter (ROADS_TARGET)
	public IMap getRoadsTargets(final IAgent agent) {
		return roadsTargetSlot.get(agent);
	}

	/**
	 * Sets the targets.
	 *
	 * @param agent
	 *            the agent
	 * @param points
	 *            the points
	 */
	@setter (TARGETS)
	public void setTargets(final IAgent agent, final IList<IShape> points) {
		targetsSlot.set(agent, points);
	}

	/**
	 * Gets the final target.
	 *
	 * @param agent
	 *            the agent
	 * @return the final target
	 */
	@getter (FINAL_TARGET)
	public IShape getFinalTarget(final IAgent agent) {
		return finalTargetSlot.get(agent);
	}

	/**
	 * Sets the final target.
	 *
	 * @param agent
	 *            the agent
	 * @param point
	 *            the point
	 */
	@setter (FINAL_TARGET)
	public void setFinalTarget(final IAgent agent, final IShape point) {
		finalTargetSlot.set(agent, point);
	}

	/**
	 * Gets the current index.
	 *
	 * @param agent
	 *            the agent
	 * @return the current index
	 */
	@getter (CURRENT_INDEX)
	public Integer getCurrentIndex(final IAgent agent) {
		return currentIndexSlot.get(agent);
	}

	/**
	 * Sets the current index.
	 *
	 * @param agent
	 *            the agent
	 * @param index
	 *            the index
	 */
	@setter (CURRENT_INDEX)
	public void setCurrentIndex(final IAgent agent, final Integer index) {
		currentIndexSlot.set(agent, index);
	}

	/**
	 * Gets the use geometry target.
	 *
	 * @param agent
	 *            the agent
	 * @return the use geometry target
	 */
	@getter (USE_GEOMETRY_TARGET)
	public Boolean getUseGeometryTarget(final IAgent agent) {
		return useGeometryTargetSlot.get(agent);
	}

	/**
	 * Sets the use geometry target.
	 *
	 * @param agent
	 *            the agent
	 * @param val
	 *            the val
	 */
	@setter (USE_GEOMETRY_TARGET)
	public void setUseGeometryTarget(final IAgent agent, final Boolean val) {
		useGeometryTargetSlot.set(agent, val);
	}

	/**
	 * Gets the pedestrian model.
	 *
	 * @param agent
	 *            the agent
	 * @return the pedestrian model
	 */
	@getter (PEDESTRIAN_MODEL)
	public String getPedestrianModel(final IAgent agent) {
		return pedestrianModelSlot.get(agent);
	}

	/**
	 * Sets the pedestrian model.
	 *
	 * @param agent
	 *            the agent
	 * @param val
	 *            the val
	 */
	@setter (PEDESTRIAN_MODEL)
	public void setPedestrianModel(final IAgent agent, final String val) {
		if (!"advanced".equals(val) && !"simple".equals(val)) throw GamaRuntimeException.error(
				"" + val + " is not a possible value for pedestrian model; possible values: ['simple', 'advanced']",
				agent.getScope());
		pedestrianModelSlot.set(agent, val);
	}

	// ----------------------------------- //

	/**
	 * Gets the path deviation.
	 *
	 * @param agent
	 *            the agent
	 * @return the path deviation factor (0.0 = no deviation, 1.0 = maximum deviation)
	 */
	@getter (PATH_DEVIATION)
	public Double getPathDeviation(final IAgent agent) {
		return pathDeviationSlot.get(agent);
	}

	/**
	 * Sets the path deviation.
	 *
	 * @param agent
	 *            the agent
	 * @param val
	 *            the deviation value, clamped to [0.0, 1.0]
	 */
	@setter (PATH_DEVIATION)
	public void setPathDeviation(final IAgent agent, final Double val) {
		pathDeviationSlot.setFloat(agent, Math.max(0.0, Math.min(1.0, val)));
	}

	/**
	 * Gets the path deviation radius.
	 *
	 * @param agent
	 *            the agent
	 * @return the radius used to search alternative via nodes around pivots
	 */
	@getter (PATH_DEVIATION_RADIUS)
	public Double getPathDeviationRadius(final IAgent agent) {
		return pathDeviationRadiusSlot.get(agent);
	}

	/**
	 * Sets the path deviation radius.
	 *
	 * @param agent
	 *            the agent
	 * @param val
	 *            the radius; clamped to >= 0
	 */
	@setter (PATH_DEVIATION_RADIUS)
	public void setPathDeviationRadius(final IAgent agent, final Double val) {
		pathDeviationRadiusSlot.setFloat(agent, Math.max(0.0, val));
	}

	/**
	 * Returns a merged container of agents for a species list using MetaPopulation.
	 */
	@SuppressWarnings ("unchecked")
	private IContainer<Integer, IAgent> getAgentsContainerFromSpecies(final IList<ISpecies> species) {
		if (species == null || species.isEmpty()) return GamaListFactory.create(Types.AGENT);
		final MetaPopulation meta = new MetaPopulation();
		for (ISpecies s : species) { meta.addPopulationSet(s); }
		return meta;
	}

	/**
	 * Prim walk to.
	 *
	 * @param scope
	 *            the scope
	 * @throws GamaRuntimeException
	 *             the gama runtime exception
	 */
	@action (
			name = WALK_TO,
			args = { @arg (
					name = "target",
					type = IType.GEOMETRY,
					optional = false,
					doc = @doc ("Move toward the target using the SFM model")),
					@arg (
							name = IKeyword.BOUNDS,
							type = IType.GEOMETRY,
							optional = true,
							doc = @doc ("the geometry (the localized entity geometry) that restrains this move (the agent moves inside this geometry")),

			},

			doc = @doc (
					value = "action to walk toward a target",
					examples = { @example ("do walk_to {10,10};") }))
	public boolean primWalkTo(final IScope scope) throws GamaRuntimeException {
		final IAgent agent = getCurrentAgent(scope);
		if (agent == null || agent.dead()) return false;
		IShape goal = computeTarget(scope, agent);
		if (goal == null) return false;
		IShape bounds = null;
		if (scope.hasArg(IKeyword.BOUNDS)) {
			final Object obj = scope.getArg(IKeyword.BOUNDS, IType.NONE);
			bounds = GamaShapeFactory.castToShape(scope, obj, false);
		}
		final IContainer<Integer, IAgent> obstacles = getAgentsContainerFromSpecies(getObstacleSpecies(agent));
		final IContainer<Integer, IAgent> pedestrians = getAgentsContainerFromSpecies(getPedestrianSpecies(agent));

		IPoint currentTarget = goal.getLocation();
		double maxDist = computeDistance(scope, agent);
		double realSpeed = walkWithForceModel(scope, agent, currentTarget, getAvoidOther(agent), bounds, pedestrians,
				obstacles, maxDist);

		setRealSpeed(agent, realSpeed);
		return true;
	}

	/**
	 * General walking dynamic with force based avoidance
	 *
	 * @param scope
	 * @param agent
	 * @param currentTarget
	 * @param avoidOther
	 * @param bounds
	 * @param pedestrianList
	 * @param obstaclesList
	 * @param maxDist
	 * @return
	 */
	public double walkWithForceModel(final IScope scope, final IAgent agent, final IShape currentTarget,
			final boolean avoidOther, final IShape bounds, final IContainer<Integer, IAgent> pedestrianList,
			final IContainer<Integer, IAgent> obstaclesList, final double maxDist) {
		IPoint location = getLocation(agent).copy(scope);
		IPoint target = currentTarget.isPoint() ? currentTarget.getLocation()
				: SpatialPunctal._closest_point_to(location, currentTarget);
		target.setZ(target.getZ());
		double dist = location.distance(target);

		if (dist == 0.0) return 0.0;

		if (!currentTarget.isPoint() && bounds != null && getCurrentEdge(agent) != null) {
			IList<IShape> pts = GamaListFactory.create();
			pts.add(agent.getLocation());
			pts.add(target);
			IShape line = SpatialCreation.line(scope, pts);
			if (!bounds.covers(line)) {
				target = SpatialPunctal._closest_point_to(target, getCurrentEdge(agent));
				pts.clear();
				pts.add(agent.getLocation());
				pts.add(target);
				line = SpatialCreation.line(scope, pts);
				if (!bounds.covers(line)) {
					target = SpatialPunctal._closest_point_to(location, getCurrentEdge(agent));
				}

			}
		}

		IPoint velocity = null;
		if (avoidOther) {
			double distPercep = Math.max(maxDist, getPedestrianConsiderationDistance(agent));
			double distPercepObst = Math.max(maxDist, getObstacleConsiderationDistance(agent));
			if ("simple".equals(getPedestrianModel(agent))) {
				velocity = avoidSFMSimple(scope, agent, location, target, distPercep, distPercepObst, pedestrianList,
						obstaclesList);

			} else {
				velocity = avoidSFM(scope, agent, location, target, distPercep, distPercepObst, pedestrianList,
						obstaclesList);

			}
			velocity = velocity.multiplyBy(dist);
		} else {
			velocity = target.copy(scope).minus(location);
		}

		IPoint tar = velocity.copy(scope).add(location);
		double distToTarget = location.euclidianDistanceTo(tar);
		if (distToTarget > 0.0) {
			double coeff = Math.min(maxDist / distToTarget, 1.0);
			if (coeff == 1.0) {
				location = tar;
			} else {
				velocity = velocity.multiplyBy(coeff);
				location = location.add(velocity);
			}
		}

		if (bounds != null && !SpatialProperties.overlaps(scope, location, bounds)) {
			location = SpatialPunctal.closest_points_with(location, bounds).get(1);
		}
		double realSpeed = 0.0;
		double proba_detour = getProbaDetour(agent);
		if (!Random.opFlip(scope, 1.0 - proba_detour)
				|| location.euclidianDistanceTo(target) <= agent.getLocation().euclidianDistanceTo(target)) {
			realSpeed = agent.euclidianDistanceTo(location) / scope.getSimulation().getTimeStep(scope);
			setVelocity(agent, location.copy(scope).minus(getLocation(agent)));
			setLocation(agent, location);
		} else {
			setVelocity(agent, GamaPointFactory.create(0, 0, 0));
		}

		return realSpeed;
	}

	/**
	 * Classical implementation of the Social Force Model (Helbing and Molnar, 1998)
	 *
	 * @param scope
	 * @param agent
	 * @param location
	 * @param currentTarget
	 * @param distPercep
	 * @param obstaclesList
	 * @return
	 */
	@SuppressWarnings ("unchecked")
	public IPoint avoidSFMSimple(final IScope scope, final IAgent agent, final IPoint location,
			final IPoint currentTarget, final double distPercepPedestrian, final double distPercepObstacle,
			final IContainer<Integer, IAgent> pedestriansList, final IContainer<Integer, IAgent> obstaclesList) {
		IMap<IShape, IPoint> forcesMap = GamaMapFactory.create();

		IPoint current_velocity = getVelocity(agent).copy(scope);
		IPoint fsoc = GamaPointFactory.create(0, 0, 0);
		double dist = location.euclidianDistanceTo(currentTarget);
		if (dist == 0 || getSpeed(agent) <= 0.0) return GamaPointFactory.create(0, 0, 0);
		IList<IAgent> obstacles = GamaListFactory.create(Types.AGENT);
		IList<IAgent> pedestrians = GamaListFactory.create(Types.AGENT);

		pedestrians.addAll((IList<IAgent>) SpatialQueries.at_distance(scope, pedestriansList, distPercepPedestrian));
		obstacles.addAll((IList<IAgent>) SpatialQueries.at_distance(scope, obstaclesList, distPercepObstacle));

		pedestrians.remove(agent);
		pedestrians.removeIf(IAgent::dead);
		double lambda = getlAMBDA_SFM(agent);
		double gama_ = getGAMA_SFM(agent);
		double A = getAPedestrian_SFM(agent);
		double n = getN_SFM(agent);
		double n_prime = getN_PRIME_SFM(agent);
		for (IAgent ag : pedestrians) {
			IPoint force = GamaPointFactory.create(0, 0, 0);
			double distance = agent.euclidianDistanceTo(ag);
			IPoint itoj = ag.getLocation().minus(agent.getLocation()).normalize();
			IPoint D = current_velocity.minus(getVelocity(ag)).multiplyBy(lambda).add(itoj);
			double D_norm = D.norm();
			double B = gama_ * D_norm;
			// With zero interaction width, the force tends to zero for separated pedestrians.
			if (B == 0.0) {
				forcesMap.put(ag, force);
				continue;
			}
			IPoint t_ = D.divideBy(D_norm);
			IPoint n_;
			if (t_.getX() == 0) {
				n_ = GamaPointFactory.create(t_.getY() > 0 ? -1 : 1, 0, 0);
			} else if (t_.getY() == 0) {
				n_ = GamaPointFactory.create(0, t_.getX() > 0 ? 1 : -1, 0);
			} else {
				double nx = -t_.getY() / t_.getX();
				double norm = Math.sqrt(nx * nx + 1);
				n_ = t_.getX() > 0 ? GamaPointFactory.create(-nx / norm, -1 / norm, 0)
						: GamaPointFactory.create(nx / norm, 1 / norm, 0);
			}
			double t_xDotitoj = t_.dotProductWith(itoj);
			t_xDotitoj = Math.max(Math.min(t_xDotitoj, 1.0), -1.0);
			double teta = Math.abs(Maths.acos(t_xDotitoj) * Math.PI / 180);
			if (teta <= Math.PI) {
				IPoint f_1 = t_.multiplyBy(Math.exp(-Math.pow(n_prime * B * teta, 2)));
				IPoint f_2 = n_.multiplyBy(Math.exp(-Math.pow(n * B * teta, 2)));
				force = f_1.add(f_2).multiplyBy(-A * Math.exp(-distance / B));
				fsoc = fsoc.add(force);
			}

			forcesMap.put(ag, force);
		}

		IPoint desiredVelo = currentTarget.copy(scope).minus(location)
				.divideBy(dist / Math.min(getSpeed(agent), dist / scope.getSimulation().getClock().getStepInSeconds()));
		IPoint fdest = desiredVelo.minus(current_velocity).dividedBy(getRELAXION_SFM(agent));

		forcesMap.put(agent, fdest);
		forcesSlot.set(agent, forcesMap);
		IPoint forces = fdest.add(fsoc);
		return current_velocity.add(forces).normalize();
	}

	/**
	 * Avoid SFM.
	 *
	 * @param scope
	 *            the scope
	 * @param agent
	 *            the agent
	 * @param location
	 *            the location
	 * @param currentTarget
	 *            the current target
	 * @param distPercepPedestrian
	 *            the dist percep pedestrian
	 * @param distPercepObstacle
	 *            the dist percep obstacle
	 * @param pedestriansList
	 *            the pedestrians list
	 * @param obstaclesList
	 *            the obstacles list
	 * @return the gama point
	 */
	@SuppressWarnings ("unchecked")
	public IPoint avoidSFM(final IScope scope, final IAgent agent, final IPoint location, final IPoint currentTarget,
			final double distPercepPedestrian, final double distPercepObstacle,
			final IContainer<Integer, IAgent> pedestriansList, final IContainer<Integer, IAgent> obstaclesList) {
		IPoint current_velocity = getVelocity(agent).copy(scope);
		double BWall = getBObstSFM(agent);
		double Bpedestrian = getB_SFM(agent);
		Double distMin = getMinDist(agent);
		double shoulderL = getShoulderLength(agent) / 2.0 + distMin;
		IMap<IShape, IPoint> forcesMap = GamaMapFactory.create();
		double dist = location.euclidianDistanceTo(currentTarget);
		if (dist == 0 || getSpeed(agent) <= 0.0) return GamaPointFactory.create(0, 0, 0);
		IList<IAgent> obstacles = GamaListFactory.create(Types.AGENT);
		IList<IAgent> pedestrians = GamaListFactory.create(Types.AGENT);

		obstacles.addAll((IList<IAgent>) SpatialQueries.at_distance(scope, obstaclesList, distPercepObstacle));
		pedestrians.addAll((IList<IAgent>) SpatialQueries.at_distance(scope, pedestriansList, distPercepPedestrian));

		obstacles.remove(agent);
		obstacles.removeIf(IAgent::dead);
		double lambda = getlAMBDA_SFM(agent);
		double gama_ = getGAMA_SFM(agent);
		double APedes = getAPedestrian_SFM(agent);
		double AWall = getAObstSFM(agent);

		double k = getKSFM(agent);
		double kappa = getKappaSFM(agent);
		IPoint ei = current_velocity.copy(scope).normalize();

		IPoint desiredVelo = currentTarget.copy(scope).minus(location)
				.divideBy(dist / Math.min(getSpeed(agent), dist / scope.getSimulation().getClock().getStepInSeconds()));
		IPoint fdest = desiredVelo.minus(current_velocity).dividedBy(getRELAXION_SFM(agent));

		if (ei.equals(GamaPointFactory.create())) { ei = fdest; }
		IPoint forcesPedestrian = GamaPointFactory.create();
		for (IAgent ag : pedestrians) {
			double distance = agent.getLocation().euclidianDistanceTo(ag.getLocation());
			IPoint force = GamaPointFactory.create();
			if (distance > 0) {
				double fact = APedes * Math.exp((shoulderL + getShoulderLength(ag) / 2.0 - distance) / Bpedestrian);

				IPoint nij = agent.getLocation().minus(ag.getLocation());
				nij = nij.dividedBy(distance);
				double phi = SpatialPunctal.angleInDegreesBetween(scope, GamaPointFactory.create(), ei,
						nij.copy(scope).multiplyBy(-1));
				IPoint fnorm = nij.multiplyBy(fact * (lambda + (1 - lambda) * (1 + Math.cos(phi)) / 2.0));

				IPoint tij = GamaPointFactory.create(-1 * nij.getY(), nij.getX());
				IPoint ej = getVelocity(ag).copy(scope).normalize();
				double phiij = ei.dotProductWith(ej);
				IPoint ftang = phiij <= 0 ? tij.multiplyBy(gama_ * fnorm.norm()) : GamaPointFactory.create(0, 0, 0);
				IPoint fsoc = fnorm.add(ftang);
				force = fsoc.copy(scope);

				double omega = shoulderL + getShoulderLength(ag) / 2.0 - distance;

				if (omega > 0) {
					IPoint fphys = GamaPointFactory.create();
					fphys = fphys.add(nij.copy(scope).multiplyBy(omega * k));
					double deltaSpeed = getVelocity(ag).minus(current_velocity).dotProductWith(tij);
					fphys = fphys.add(tij.copy(scope).multiplyBy(omega * kappa * deltaSpeed));
					force = force.add(fphys);
				}
			}
			forcesPedestrian = forcesPedestrian.add(force);
			forcesMap.put(ag, force);

		}

		IPoint forcesWall = GamaPointFactory.create();
		for (IAgent ag : obstacles) {
			double distance = agent.euclidianDistanceTo(ag);
			IPoint closest_point = null;
			IPoint fwall = GamaPointFactory.create();

			if (distance == 0) {
				closest_point =
						SpatialPunctal._closest_point_to(agent.getLocation(), ag.getGeometry().getExteriorRing(scope));
			} else {
				closest_point = SpatialPunctal._closest_point_to(agent.getLocation(), ag);
			}

			if (distance > 0) {
				double fact = AWall * Math.exp((shoulderL - distance) / BWall);
				double omega = shoulderL - distance;
				if (omega > 0) { fact += k * omega; }
				IPoint nij = agent.getLocation().minus(closest_point.getLocation());
				nij = nij.normalize();
				fwall = nij.multiplyBy(fact);

				if (omega > 0) {
					IPoint tij = GamaPointFactory.create(-1 * nij.getY(), nij.getX());
					double product = current_velocity.dotProductWith(tij);

					fwall = fwall.minus(tij.multiplyBy(omega * kappa * product));
				}
			}

			forcesWall.add(fwall);
			forcesMap.put(ag, fwall);

		}

		forcesMap.put(agent, fdest);
		forcesSlot.set(agent, forcesMap);
		IPoint forces = fdest.add(forcesPedestrian).add(forcesWall);
		return current_velocity.add(forces).normalize();
	}

	/**
	 * Prim compute virtual path.
	 *
	 * @param scope
	 *            the scope
	 * @return the i path
	 * @throws GamaRuntimeException
	 *             the gama runtime exception
	 */
	@action (
			name = COMPUTE_VIRTUAL_PATH,
			args = { @arg (
					name = PEDESTRIAN_GRAPH,
					type = IType.GRAPH,
					of = IType.GEOMETRY,
					index = IType.GEOMETRY,
					optional = false,
					doc = @doc ("the graph on which to compute the path")),
					@arg (
							name = "target",
							type = IType.GEOMETRY,
							optional = false,
							doc = @doc ("the target to reach, can be any agent")) },

			doc = @doc (
					value = "action to compute a path to a location according to a given graph",
					returns = "the computed path, return nil if no path can be taken",
					examples = { @example ("do compute_virtual_path(graph: pedestrian_network, target: any_point);") }))
	public IPath primComputeVirtualPath(final IScope scope) throws GamaRuntimeException {
		final ISpatialGraph graph = (ISpatialGraph) scope.getArg(PEDESTRIAN_GRAPH, IType.GRAPH);
		final IAgent agent = getCurrentAgent(scope);
		final boolean useGeometryTarget = getUseGeometryTarget(agent);
		IShape target = (IShape) scope.getArg("target", IType.GEOMETRY);
		IShape source = agent.getLocation();
		final GraphTopology topology = (GraphTopology) graph.getTopology(scope);

		// First compute shortest path (base path).
		IPath direct = topology.pathBetween(scope, source, target);
		if (direct == null) return null;

		// Build the ordered list of IPath legs to follow.
		// path_deviation controls how many shortest-path pivots are altered.
		// path_deviation_radius controls where alternative via nodes are searched.
		final IList<IPath> pathLegs = GamaListFactory.create();
		final double pathDeviation = getPathDeviation(agent);
		final double pathDeviationRadius = getPathDeviationRadius(agent);
		boolean detouring = false;

		if (pathDeviation > 0.0 && pathDeviationRadius > 0.0) {
			final IList<?> vertices = graph.getVertices();
			if (vertices != null && vertices.size() > 2) {
				final IList<IPoint> shortestPoints = GamaListFactory.create();
				final IList<IShape> shortestSegments = direct.getEdgeGeometry();
				for (int i = 0; i < shortestSegments.size(); i++) {
					IList<IPoint> pts = shortestSegments.get(i).getPoints();
					if (pts == null || pts.isEmpty()) { continue; }
					if (i == 0) { shortestPoints.add(pts.get(0)); }
					shortestPoints.add(pts.get(pts.size() - 1));
				}

				if (shortestPoints.size() > 2) {
					final IList<IPoint> pivots = GamaListFactory.create();
					for (int i = 1; i < shortestPoints.size() - 1; i++) { pivots.add(shortestPoints.get(i)); }
					final int nbToAlter = Math.min(pivots.size(), Math.max(0,
							(int) Math.round(scope.getRandom().between(0.0, pathDeviation) * pivots.size())));

					if (nbToAlter > 0) {
						final IList<Integer> selectedPivotIndexes = GamaListFactory.create(Types.INT);
						while (selectedPivotIndexes.size() < nbToAlter) {
							final Integer randomIndex = scope.getRandom().between(0, pivots.size() - 1);
							if (!selectedPivotIndexes.contains(randomIndex)) { selectedPivotIndexes.add(randomIndex); }
						}

						final IList<Integer> orderedPivotIndexes = GamaListFactory.create(Types.INT);
						orderedPivotIndexes.addAll(selectedPivotIndexes);
						orderedPivotIndexes.sort(Integer::compareTo);

						final IList<IPoint> shortestPathLocations = shortestPoints.copy(scope);

						final IList<IShape> viaNodes = GamaListFactory.create(Types.GEOMETRY);
						for (Integer idx : orderedPivotIndexes) {
							IPoint pivot = pivots.get(idx);
							double pivotDistToTarget = pivot.euclidianDistanceTo(target.getLocation());
							IShape selectedVia = null;

							for (int attempt = 0; attempt < 12; attempt++) {
								IShape candidate =
										(IShape) vertices.get(scope.getRandom().between(0, vertices.size() - 1));
								IPoint cLoc = candidate.getLocation();

								if (shortestPathLocations.contains(cLoc) || (cLoc.euclidianDistanceTo(pivot) > pathDeviationRadius) || (cLoc.euclidianDistanceTo(target.getLocation()) > pivotDistToTarget
										+ pathDeviationRadius * 0.5)) {
									continue;
								}

								IPath check = topology.pathBetween(scope, pivot, candidate);
								if (check == null || check.getEdgeGeometry().isEmpty()) { continue; }
								selectedVia = candidate;
								break;
							}

							if (selectedVia != null) { viaNodes.add(selectedVia); }
						}

						if (!viaNodes.isEmpty()) {
							IShape prev = source;
							boolean chainOk = true;
							for (IShape via : viaNodes) {
								IPath leg = topology.pathBetween(scope, prev, via);
								if (leg == null || leg.getEdgeGeometry().isEmpty()) {
									chainOk = false;
									break;
								}
								pathLegs.add(leg);
								prev = via;
							}
							if (chainOk) {
								IPath lastLeg = topology.pathBetween(scope, prev, target);
								if (lastLeg != null && !lastLeg.getEdgeGeometry().isEmpty()) {
									pathLegs.add(lastLeg);
									detouring = true;
								} else {
									pathLegs.clear();
								}
							} else {
								pathLegs.clear();
							}
						}
					}
				}
			}
		}

		// Fallback: direct shortest path
		if (!detouring) { pathLegs.add(direct); }

		// thePath (stored on agent) is always the first leg
		IPath thePath = pathLegs.get(0);

		// Build targets + roadTarget by processing all legs in order
		IMap<IShape, IShape> roadTarget = GamaMapFactory.create();
		IList<IShape> targets = GamaListFactory.create();

		for (IPath currentLegPath : pathLegs) {
			IList<IShape> segments = currentLegPath.getEdgeGeometry();
			for (int i = 0; i < segments.size(); i++) {
				IShape cSeg = segments.get(i);
				IShape cRoad = currentLegPath.getRealObject(cSeg);
				IMap<IAgent, IShape> map = PedestrianRoadSkill.getConnectedSegmentsIntersection((IAgent) cRoad);

				IShape geom = null, cRoadNext = null, geomNext = null;
				if (useGeometryTarget) {
					geom = PedestrianRoadSkill.getFreeSpace(cRoad.getAgent());
					if (i < segments.size() - 1) {
						cRoadNext = currentLegPath.getRealObject(segments.get(i + 1));
						geomNext = PedestrianRoadSkill.getFreeSpace(cRoadNext.getAgent());
					}
				}

				IList<IPoint> points = cSeg.getPoints();
				for (int j = 1; j < points.size(); j++) {
					IPoint pt = points.get(j);
					IShape cTarget = pt;
					if (useGeometryTarget) {
						cTarget = null;
						if (geomNext != null) {
							if (map != null && map.contains(scope, cRoadNext)) {
								cTarget = map.get(cRoadNext);
							} else {
								cTarget = SpatialOperators.inter(scope, geom, geomNext);
							}
						}
						if (cTarget == null) { cTarget = pt; }
					}
					targets.add(cTarget);
					roadTarget.put(cTarget, cRoad);
				}
			}
		}

		IShape targ = targets.get(0);
		IAgent road = (IAgent) roadTarget.get(targ);
		if (road != null) { PedestrianRoadSkill.register(scope, road, agent); }

		if (!targets.get(0).getLocation().equals(agent.getLocation())) {
			if (road == null) {
				agent.setLocation(targets.get(0).getLocation());
			} else {
				IShape fS = PedestrianRoadSkill.getFreeSpace(road);
				if (!fS.intersects(agent.getLocation())) {
					agent.setLocation(SpatialPunctal._closest_point_to(agent.getLocation(), fS));
				}
			}
		}

		roadsTargetSlot.set(agent, roadTarget);
		setCurrentIndex(agent, 0);
		setTargets(agent, targets);

		setFinalTarget(agent, target);
		setCurrentTarget(agent, targ);

		currentPathSlot.set(agent, thePath);
		return thePath;
	}

	/**
	 * Prim arrived at destination.
	 *
	 * @param scope
	 *            the scope
	 * @throws GamaRuntimeException
	 *             the gama runtime exception
	 */
	@action (
			name = "release_path",
			args = { @arg (
					name = "current_road",
					type = IType.AGENT,
					optional = true,
					doc = @doc ("current road on which the agent is located (can be nil)")), },
			doc = @doc (
					value = "clean all the interne state of the agent"))
	public boolean primArrivedAtDestination(final IScope scope) throws GamaRuntimeException {
		final IAgent agent = getCurrentAgent(scope);
		IAgent road = (IAgent) scope.getArg("current_road", IType.AGENT);
		setCurrentIndex(agent, 0);
		setCurrentTarget(agent, null);
		setTargets(agent, GamaListFactory.create());
		setFinalTarget(agent, null);
		setCurrentPath(agent, null);
		setCurrentEdge(agent, (IShape) null);
		setRealSpeed(agent, 0.0);
		if (road != null) return PedestrianRoadSkill.unregister(scope, road, agent);
		return false;
	}

	/**
	 * Prim walk.
	 *
	 * @param scope
	 *            the scope
	 * @throws GamaRuntimeException
	 *             the gama runtime exception
	 */
	@SuppressWarnings ("unchecked")
	@action (
			name = WALK,
			doc = @doc (
					value = "action to walk toward the final target using the current_path (requires to use the "
							+ COMPUTE_VIRTUAL_PATH + " action before)",
					examples = { @example ("do walk();") }))
	public boolean primWalk(final IScope scope) throws GamaRuntimeException {
		final IAgent agent = getCurrentAgent(scope);
		if (agent == null || agent.dead()) return false;
		final IShape finalTarget = getFinalTarget(agent);
		if (finalTarget == null) return false;

		final IList<IShape> targets = getTargets(agent);
		if (targets == null || targets.isEmpty()) return false;

		IPoint location = getLocation(agent).copy(scope);
		double maxDist = computeDistance(scope, agent);

		boolean movement = true;
		int maxIndex = targets.size() - 1;
		while (movement) {

			movement = false;
			int index = getCurrentIndex(agent);
			IShape currentTarget = getCurrentTarget(agent);
			IAgent road = (IAgent) getRoadsTargets(agent).get(currentTarget);

			IShape bounds = null;
			boolean avoidOther = getAvoidOther(agent);

			if (road != null) {

				avoidOther = PedestrianRoadSkill.getRoadStatus(scope, road) == PedestrianRoadSkill.SIMPLE_STATUS ? false
						: avoidOther;
				bounds = PedestrianRoadSkill.getFreeSpace(scope, road);

			}

			IContainer<Integer, IAgent> pedestrians =
					road == null ? GamaListFactory.create(Types.AGENT) : PedestrianRoadSkill.getCloseAgents(road);
			IContainer<Integer, IAgent> obstacles = getAgentsContainerFromSpecies(getObstacleSpecies(agent));

			IPoint prevLoc = location.copy(scope);
			walkWithForceModel(scope, agent, currentTarget, avoidOther, bounds, pedestrians, obstacles, maxDist);
			location = agent.getLocation();

			if (arrivedAtTarget(scope, location, currentTarget, getToleranceTarget(agent), index, maxIndex, targets)) {
				if (road != null) { PedestrianRoadSkill.unregister(scope, road, agent); }

				if (index < maxIndex) {
					index++;

					setCurrentIndex(agent, index);
					setCurrentTarget(agent, targets.get(index));
					road = (IAgent) getRoadsTargets(agent).get(getCurrentTarget(agent));

					if (road != null) { PedestrianRoadSkill.register(scope, road, agent); }

					maxDist -= location.distance(prevLoc);
					if (maxDist > 0) { movement = true; }
				} else {
					final ISpecies context = agent.getSpecies();
					final IStatement.WithArgs actionTNR = context.getAction("release_path");
					final Arguments argsTNR = new Arguments();
					argsTNR.put("current_road", GAML.getExpressionDescriptionFactory().createConstantNoCache(road));
					actionTNR.setRuntimeArgs(scope, argsTNR);

					actionTNR.executeOn(scope);

				}
			}
		}
		return true;
	}

	/**
	 * Arrived at target.
	 *
	 * @param scope
	 *            the scope
	 * @param location
	 *            the location
	 * @param currentTarget
	 *            the current target
	 * @param size
	 *            the size
	 * @param index
	 *            the index
	 * @param maxIndex
	 *            the max index
	 * @param targets
	 *            the targets
	 * @return true, if successful
	 */
	boolean arrivedAtTarget(final IScope scope, final IPoint location, final IShape currentTarget, final double size,
			final int index, final int maxIndex, final IList<IShape> targets) {
		double dist = location.euclidianDistanceTo(currentTarget);
		if (dist <= size) return true;
		return false;
	}

}
