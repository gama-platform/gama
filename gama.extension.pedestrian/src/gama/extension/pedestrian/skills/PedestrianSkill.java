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
import gama.annotations.doc;
import gama.annotations.example;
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
		agent.setAttribute(agent.getScope(), PEDESTRIAN_MODEL, val);
	}

	// ----------------------------------- //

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
		agent.setAttribute(agent.getScope(), PATH_DEVIATION, Math.max(0.0, Math.min(1.0, val)));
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
		agent.setAttribute(agent.getScope(), PATH_DEVIATION_RADIUS, Math.max(0.0, val));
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
	@SuppressWarnings ("unchecked")
	public boolean primWalkTo(final IScope scope) throws GamaRuntimeException {
		final IAgent agent = getCurrentAgent(scope);
		if (agent == null || agent.dead()) return false;
		IShape goal = computeTarget(scope, agent);
		if (goal == null) return false;
		IShape bounds = null;
		if (scope.hasArg(IKeyword.BOUNDS)) {
			final Object obj = scope.getArg(IKeyword.BOUNDS);
			bounds = GamaShapeFactory.castToShape(scope, obj, false);
		}
		final IContainer<Integer, IAgent> obstacles =
				getAgentsContainerFromSpecies((IList<ISpecies>) agent.getAttribute(scope, OBSTACLE_SPECIES));
		final IContainer<Integer, IAgent> pedestrians =
				getAgentsContainerFromSpecies((IList<ISpecies>) agent.getAttribute(scope, PEDESTRIAN_SPECIES));

		IPoint currentTarget = goal.getLocation();
		double maxDist = computeDistance(scope, agent);
		double realSpeed = walkWithForceModel(scope, agent, currentTarget, agent.getBool(scope, AVOID_OTHER), bounds,
				pedestrians, obstacles, maxDist);

		agent.setFloat(scope, IKeyword.REAL_SPEED, realSpeed);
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
		IPoint location = agent.getLocation().copy(scope);
		IPoint target = currentTarget.isPoint() ? currentTarget.getLocation()
				: SpatialPunctal._closest_point_to(location, currentTarget);
		target.setZ(target.getZ());
		double dist = location.distance(target);

		if (dist == 0.0) return 0.0;

		if (!currentTarget.isPoint() && bounds != null && (IShape) agent.getAttribute(scope, CURRENT_EDGE) != null) {
			IList<IShape> pts = GamaListFactory.create();
			pts.add(agent.getLocation());
			pts.add(target);
			IShape line = SpatialCreation.line(scope, pts);
			if (!bounds.covers(line)) {
				target = SpatialPunctal._closest_point_to(target, (IShape) agent.getAttribute(scope, CURRENT_EDGE));
				pts.clear();
				pts.add(agent.getLocation());
				pts.add(target);
				line = SpatialCreation.line(scope, pts);
				if (!bounds.covers(line)) {
					target = SpatialPunctal._closest_point_to(location,
							(IShape) agent.getAttribute(scope, CURRENT_EDGE));
				}

			}
		}

		IPoint velocity = null;
		if (avoidOther) {
			double distPercep = Math.max(maxDist, agent.getFloat(scope, PEDESTRIAN_CONSIDERATION_DISTANCE));
			double distPercepObst = Math.max(maxDist, agent.getFloat(scope, OBSTACLE_CONSIDERATION_DISTANCE));
			if ("simple".equals(agent.getAttribute(scope, PEDESTRIAN_MODEL))) {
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
		double proba_detour = agent.getFloat(scope, PROBA_DETOUR);
		if (!Random.opFlip(scope, 1.0 - proba_detour)
				|| location.euclidianDistanceTo(target) <= agent.getLocation().euclidianDistanceTo(target)) {
			realSpeed = agent.euclidianDistanceTo(location) / scope.getSimulation().getTimeStep(scope);
			agent.setAttribute(scope, VELOCITY, location.copy(scope).minus(agent.getLocation()));
			agent.setAttribute(scope, IKeyword.LOCATION, location);
		} else {
			agent.setAttribute(scope, VELOCITY, GamaPointFactory.create(0, 0, 0));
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

		IPoint current_velocity = ((IPoint) agent.getAttribute(scope, VELOCITY)).copy(scope);
		IPoint fsoc = GamaPointFactory.create(0, 0, 0);
		double dist = location.euclidianDistanceTo(currentTarget);
		if (dist == 0 || agent.getFloat(scope, IKeyword.SPEED) <= 0.0) return GamaPointFactory.create(0, 0, 0);
		IList<IAgent> obstacles = GamaListFactory.create(Types.AGENT);
		IList<IAgent> pedestrians = GamaListFactory.create(Types.AGENT);

		pedestrians.addAll((IList<IAgent>) SpatialQueries.at_distance(scope, pedestriansList, distPercepPedestrian));
		obstacles.addAll((IList<IAgent>) SpatialQueries.at_distance(scope, obstaclesList, distPercepObstacle));

		pedestrians.remove(agent);
		pedestrians.removeIf(IAgent::dead);
		double lambda = agent.getFloat(scope, lAMBDA_SFM);
		double gama_ = agent.getFloat(scope, GAMA_SFM);
		double A = agent.getFloat(scope, A_PEDESTRIAN_SFM);
		double n = agent.getFloat(scope, N_SFM);
		double n_prime = agent.getFloat(scope, N_PRIME_SFM);
		for (IAgent ag : pedestrians) {
			IPoint force = GamaPointFactory.create(0, 0, 0);
			double distance = agent.euclidianDistanceTo(ag);
			IPoint itoj = ag.getLocation().minus(agent.getLocation()).normalize();
			IPoint D = current_velocity.minus((IPoint) ag.getAttribute(scope, VELOCITY)).multiplyBy(lambda).add(itoj);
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
				.divideBy(dist / Math.min(agent.getFloat(scope, IKeyword.SPEED),
						dist / scope.getSimulation().getClock().getStepInSeconds()));
		IPoint fdest = desiredVelo.minus(current_velocity).dividedBy(agent.getFloat(scope, RELAXION_SFM));

		forcesMap.put(agent, fdest);
		agent.setAttribute(scope, FORCES, forcesMap);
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
		IPoint current_velocity = ((IPoint) agent.getAttribute(scope, VELOCITY)).copy(scope);
		double BWall = agent.getFloat(scope, B_OBSTACLES_SFM);
		double Bpedestrian = agent.getFloat(scope, B_PEDESTRIAN_SFM);
		double distMin = agent.getFloat(scope, MINIMAL_DISTANCE);
		double shoulderL = agent.getFloat(scope, SHOULDER_LENGTH) / 2.0 + distMin;
		IMap<IShape, IPoint> forcesMap = GamaMapFactory.create();
		double dist = location.euclidianDistanceTo(currentTarget);
		if (dist == 0 || agent.getFloat(scope, IKeyword.SPEED) <= 0.0) return GamaPointFactory.create(0, 0, 0);
		IList<IAgent> obstacles = GamaListFactory.create(Types.AGENT);
		IList<IAgent> pedestrians = GamaListFactory.create(Types.AGENT);

		obstacles.addAll((IList<IAgent>) SpatialQueries.at_distance(scope, obstaclesList, distPercepObstacle));
		pedestrians.addAll((IList<IAgent>) SpatialQueries.at_distance(scope, pedestriansList, distPercepPedestrian));

		obstacles.remove(agent);
		obstacles.removeIf(IAgent::dead);
		double lambda = agent.getFloat(scope, lAMBDA_SFM);
		double gama_ = agent.getFloat(scope, GAMA_SFM);
		double APedes = agent.getFloat(scope, A_PEDESTRIAN_SFM);
		double AWall = agent.getFloat(scope, A_OBSTACLES_SFM);

		double k = agent.getFloat(scope, K_SFM);
		double kappa = agent.getFloat(scope, KAPPA_SFM);
		IPoint ei = current_velocity.copy(scope).normalize();

		IPoint desiredVelo = currentTarget.copy(scope).minus(location)
				.divideBy(dist / Math.min(agent.getFloat(scope, IKeyword.SPEED),
						dist / scope.getSimulation().getClock().getStepInSeconds()));
		IPoint fdest = desiredVelo.minus(current_velocity).dividedBy(agent.getFloat(scope, RELAXION_SFM));

		if (ei.equals(GamaPointFactory.create())) { ei = fdest; }
		IPoint forcesPedestrian = GamaPointFactory.create();
		for (IAgent ag : pedestrians) {
			double distance = agent.getLocation().euclidianDistanceTo(ag.getLocation());
			IPoint force = GamaPointFactory.create();
			if (distance > 0) {
				double fact = APedes
						* Math.exp((shoulderL + ag.getFloat(scope, SHOULDER_LENGTH) / 2.0 - distance) / Bpedestrian);

				IPoint nij = agent.getLocation().minus(ag.getLocation());
				nij = nij.dividedBy(distance);
				double phi = SpatialPunctal.angleInDegreesBetween(scope, GamaPointFactory.create(), ei,
						nij.copy(scope).multiplyBy(-1));
				IPoint fnorm = nij.multiplyBy(fact * (lambda + (1 - lambda) * (1 + Math.cos(phi)) / 2.0));

				IPoint tij = GamaPointFactory.create(-1 * nij.getY(), nij.getX());
				IPoint ej = ((IPoint) ag.getAttribute(scope, VELOCITY)).copy(scope).normalize();
				double phiij = ei.dotProductWith(ej);
				IPoint ftang = phiij <= 0 ? tij.multiplyBy(gama_ * fnorm.norm()) : GamaPointFactory.create(0, 0, 0);
				IPoint fsoc = fnorm.add(ftang);
				force = fsoc.copy(scope);

				double omega = shoulderL + ag.getFloat(scope, SHOULDER_LENGTH) / 2.0 - distance;

				if (omega > 0) {
					IPoint fphys = GamaPointFactory.create();
					fphys = fphys.add(nij.copy(scope).multiplyBy(omega * k));
					double deltaSpeed =
							((IPoint) ag.getAttribute(scope, VELOCITY)).minus(current_velocity).dotProductWith(tij);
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
		agent.setAttribute(scope, FORCES, forcesMap);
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
		final ISpatialGraph graph = (ISpatialGraph) scope.getArg(PEDESTRIAN_GRAPH, Types.GRAPH);
		final IAgent agent = getCurrentAgent(scope);
		final boolean useGeometryTarget = agent.getBool(scope, USE_GEOMETRY_TARGET);
		IShape target = scope.getArg("target", Types.GEOMETRY);
		IShape source = agent.getLocation();
		final GraphTopology topology = (GraphTopology) graph.getTopology(scope);

		// First compute shortest path (base path).
		IPath direct = topology.pathBetween(scope, source, target);
		if (direct == null) return null;

		// Build the ordered list of IPath legs to follow.
		// path_deviation controls how many shortest-path pivots are altered.
		// path_deviation_radius controls where alternative via nodes are searched.
		final IList<IPath> pathLegs = GamaListFactory.create();
		final double pathDeviation = agent.getFloat(scope, PATH_DEVIATION);
		final double pathDeviationRadius = agent.getFloat(scope, PATH_DEVIATION_RADIUS);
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

								if (shortestPathLocations.contains(cLoc)
										|| (cLoc.euclidianDistanceTo(pivot) > pathDeviationRadius)
										|| (cLoc.euclidianDistanceTo(target.getLocation()) > pivotDistToTarget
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
				@SuppressWarnings ("unchecked") IMap<IAgent, IShape> map = (IMap<IAgent, IShape>) ((IAgent) cRoad)
						.getAttribute(scope, PedestrianRoadSkill.INTERSECTION_AREAS);

				IShape geom = null, cRoadNext = null, geomNext = null;
				if (useGeometryTarget) {
					geom = ((IShape) cRoad.getAgent().getAttribute(scope, PedestrianRoadSkill.FREE_SPACE));
					if (i < segments.size() - 1) {
						cRoadNext = currentLegPath.getRealObject(segments.get(i + 1));
						geomNext = ((IShape) cRoadNext.getAgent().getAttribute(scope, PedestrianRoadSkill.FREE_SPACE));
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
				IShape fS = ((IShape) road.getAttribute(scope, PedestrianRoadSkill.FREE_SPACE));
				if (!fS.intersects(agent.getLocation())) {
					agent.setLocation(SpatialPunctal._closest_point_to(agent.getLocation(), fS));
				}
			}
		}

		agent.setAttribute(scope, ROADS_TARGET, roadTarget);
		agent.setInt(scope, CURRENT_INDEX, 0);
		agent.setAttribute(scope, TARGETS, targets);

		agent.setAttribute(scope, FINAL_TARGET, target);
		agent.setAttribute(scope, CURRENT_TARGET, targ);

		// current_path is read-only in GAML: store it through the moving skill
		agent.setAttribute(scope, CURRENT_PATH, thePath);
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
		IAgent road = scope.getArg("current_road", Types.AGENT);
		agent.setInt(scope, CURRENT_INDEX, 0);
		agent.setAttribute(scope, CURRENT_TARGET, null);
		agent.setAttribute(scope, TARGETS, GamaListFactory.create());
		agent.setAttribute(scope, FINAL_TARGET, null);
		// Former no-op calls: release_path now really clears the (read-only) path and edge, as documented
		agent.setAttribute(scope, CURRENT_PATH, null);
		agent.setAttribute(scope, CURRENT_EDGE, null);
		agent.setFloat(scope, IKeyword.REAL_SPEED, 0.0);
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
		final IShape finalTarget = (IShape) agent.getAttribute(scope, FINAL_TARGET);
		if (finalTarget == null) return false;

		final IList<IShape> targets = (IList<IShape>) agent.getAttribute(scope, TARGETS);
		if (targets == null || targets.isEmpty()) return false;

		IPoint location = agent.getLocation().copy(scope);
		double maxDist = computeDistance(scope, agent);

		boolean movement = true;
		int maxIndex = targets.size() - 1;
		while (movement) {

			movement = false;
			int index = agent.getInt(scope, CURRENT_INDEX);
			IShape currentTarget = (IShape) agent.getAttribute(scope, CURRENT_TARGET);
			IAgent road = (IAgent) ((IMap<?, ?>) agent.getAttribute(scope, ROADS_TARGET)).get(currentTarget);

			IShape bounds = null;
			boolean avoidOther = agent.getBool(scope, AVOID_OTHER);

			if (road != null) {

				avoidOther = road.getInt(scope,
						PedestrianRoadSkill.PEDESTRIAN_ROAD_STATUS) == PedestrianRoadSkill.SIMPLE_STATUS ? false
								: avoidOther;
				bounds = ((IShape) road.getAttribute(scope, PedestrianRoadSkill.FREE_SPACE));

			}

			IContainer<Integer, IAgent> pedestrians = road == null ? GamaListFactory.create(Types.AGENT)
					: PedestrianRoadSkill.getCloseAgents(scope, road);
			IContainer<Integer, IAgent> obstacles =
					getAgentsContainerFromSpecies((IList<ISpecies>) agent.getAttribute(scope, OBSTACLE_SPECIES));

			IPoint prevLoc = location.copy(scope);
			walkWithForceModel(scope, agent, currentTarget, avoidOther, bounds, pedestrians, obstacles, maxDist);
			location = agent.getLocation();

			if (arrivedAtTarget(scope, location, currentTarget, agent.getFloat(scope, TOLERANCE_TARGET), index,
					maxIndex, targets)) {
				if (road != null) { PedestrianRoadSkill.unregister(scope, road, agent); }

				if (index < maxIndex) {
					index++;

					agent.setInt(scope, CURRENT_INDEX, index);
					agent.setAttribute(scope, CURRENT_TARGET, targets.get(index));
					road = (IAgent) ((IMap<?, ?>) agent.getAttribute(scope, ROADS_TARGET))
							.get(agent.getAttribute(scope, CURRENT_TARGET));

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
