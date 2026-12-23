/*******************************************************************************************************
 *
 * MovingSkill3D.java, in gama.core, is part of the source code of the GAMA modeling and simulation platform
 * (v.2025-03).
 *
 * (c) 2007-2026 UMI 209 UMMISCO IRD/SU & Partners (IRIT, MIAT, ESPACE-DEV, CTU)
 *
 * Visit https://github.com/gama-platform/gama for license information and contacts.
 *
 ********************************************************************************************************/
package gama.gaml.skills;

import gama.annotations.action;
import gama.annotations.arg;
import gama.annotations.doc;
import gama.annotations.example;
import gama.annotations.getter;
import gama.annotations.skill;
import gama.annotations.variable;
import gama.annotations.vars;
import gama.annotations.constants.IKeyword;
import gama.annotations.support.IConcept;
import gama.api.exceptions.GamaRuntimeException;
import gama.api.gaml.types.IType;
import gama.api.kernel.agent.IAgent;
import gama.api.runtime.scope.IScope;
import gama.api.types.geometry.GamaShapeFactory;
import gama.api.types.geometry.IPoint;
import gama.api.types.geometry.IShape;
import gama.api.types.graph.IPath;
import gama.api.types.graph.ISpatialGraph;
import gama.api.types.map.IMap;
import gama.core.topology.graph.GamaSpatialGraph;
import gama.gaml.operators.Maths;

/**
 * MovingSkill3D : This class is intended to define the minimal set of behaviours required from an agent that is able to
 * move. Each member that has a meaning in GAML is annotated with the respective tags (vars, getter, setter, init,
 * action & args)
 *
 * @author Arnaud Grignard
 */

@doc ("The moving skill 3D is intended to define the minimal set of behaviours required for agents that are able to move on different topologies")
@vars ({ @variable (
		name = IKeyword.SPEED,
		type = IType.FLOAT,
		init = "1.0",
		doc = @doc ("the speed of the agent (in meter/second)")),
		@variable (
				name = IKeyword.HEADING,
				type = IType.FLOAT,
				init = "rnd(360.0)",
				doc = @doc ("the absolute heading of the agent in degrees (in the range 0-359)")),
		@variable (
				name = IKeyword.PITCH,
				type = IType.FLOAT,
				init = "rnd(360.0)",
				doc = @doc ("the absolute pitch of the agent in degrees (in the range 0-359)")),
		@variable (
				name = IKeyword.ROLL,
				type = IType.FLOAT,
				init = "rnd(360.0)",
				doc = @doc ("the absolute roll of the agent in degrees (in the range 0-359)")),
		@variable (
				name = IKeyword.DESTINATION,
				type = IType.POINT,
				depends_on = { IKeyword.SPEED, IKeyword.HEADING, IKeyword.LOCATION },
				doc = @doc ("continuously updated destination of the agent with respect to its speed and heading (read-only)")) })
@skill (
		name = IKeyword.MOVING_3D_SKILL,
		concept = { IConcept.THREED, IConcept.SKILL })
@SuppressWarnings ({ "unchecked", "rawtypes" })
public class MovingSkill3D extends MovingSkill {

	/**
	 * Gets the pitch.
	 *
	 * @param agent
	 *            the agent
	 * @return the pitch
	 */
	@getter (IKeyword.PITCH)
	public Double getPitch(final IAgent agent) {
		// Within this getter, the scoped accesses to pitch reach its storage (re-entrant accessor rule)
		final IScope scope = agent.getScope();
		if (!agent.hasAttribute(scope, IKeyword.PITCH)) {
			final double p = scope.getRandom().next() * 360;
			agent.setFloat(scope, IKeyword.PITCH, p);
			return Maths.checkHeading(p);
		}
		return Maths.checkHeading(agent.getFloat(scope, IKeyword.PITCH));
	}

	/**
	 * Gets the roll.
	 *
	 * @param agent
	 *            the agent
	 * @return the roll
	 */
	@getter (IKeyword.ROLL)
	public Double getRoll(final IAgent agent) {
		// Within this getter, the scoped accesses to roll reach its storage (re-entrant accessor rule)
		final IScope scope = agent.getScope();
		if (!agent.hasAttribute(scope, IKeyword.ROLL)) {
			final double r = scope.getRandom().next() * 360;
			agent.setFloat(scope, IKeyword.ROLL, r);
			return Maths.checkHeading(r);
		}
		return Maths.checkHeading(agent.getFloat(scope, IKeyword.ROLL));
	}

	/**
	 * Compute pitch from amplitude.
	 *
	 * @param scope
	 *            the scope
	 * @param agent
	 *            the agent
	 * @return the double
	 * @throws GamaRuntimeException
	 *             the gama runtime exception
	 */
	protected double computePitchFromAmplitude(final IScope scope, final IAgent agent, final Double amplitudeArg)
			throws GamaRuntimeException {
		// Integer division is preserved on purpose (matches the legacy scope-argument behaviour)
		final int ampl = amplitudeArg != null ? amplitudeArg.intValue() : 359;
		agent.setFloat(scope, IKeyword.PITCH, agent.getFloat(scope, IKeyword.PITCH) + scope.getRandom().between(-ampl / 2, ampl / 2));
		return agent.getFloat(scope, IKeyword.PITCH);
	}

	protected double computePitchFromAmplitude(final IScope scope, final IAgent agent) throws GamaRuntimeException {
		return computePitchFromAmplitude(scope, agent, scope.hasArg("amplitude") ? scope.getFloatArg("amplitude") : null);
	}

	/**
	 * Compute pitch.
	 *
	 * @param scope
	 *            the scope
	 * @param agent
	 *            the agent
	 * @return the double
	 * @throws GamaRuntimeException
	 *             the gama runtime exception
	 */
	protected double computePitch(final IScope scope, final IAgent agent) throws GamaRuntimeException {
		final Integer pitch = scope.hasArg(IKeyword.PITCH) ? scope.getIntArg(IKeyword.PITCH) : null;
		if (pitch != null) { agent.setFloat(scope, IKeyword.PITCH, pitch); }
		return agent.getFloat(scope, IKeyword.PITCH);
	}

	// FIXME: BOUNDS NOT WORKING YET
	// NOTE: kept as a legacy @action (not an override): the 3D 'move' exposes INT heading/pitch/roll arguments that
	// differ from the 2D MovingSkill.move signature, so it is registered as its own shadowing action.
	@action (
			name = "move",
			args = { @arg (
					name = IKeyword.SPEED,
					type = IType.FLOAT,
					optional = true,
					doc = @doc ("the speed to use for this move (replaces the current value of speed)")),
					@arg (
							name = IKeyword.HEADING,
							type = IType.INT,
							optional = true,
							doc = @doc ("int, optional, the direction to take for this move (replaces the current value of heading)")),
					@arg (
							name = IKeyword.PITCH,
							type = IType.INT,
							optional = true,
							doc = @doc ("int, optional, the direction to take for this move (replaces the current value of pitch)")),
					@arg (
							name = IKeyword.ROLL,
							type = IType.INT,
							optional = true,
							doc = @doc ("int, optional, the direction to take for this move (replaces the current value of roll)")),
					@arg (
							name = IKeyword.BOUNDS,
							type = IType.GEOMETRY,
							optional = true,
							doc = @doc ("the geometry (the localized entity geometry) that restrains this move (the agent moves inside this geometry")) },
			doc = @doc (
					examples = {
							@example ("do move(speed: speed - 10, heading: heading + rnd (30), bounds: agentA);") },
					value = "moves the agent forward, the distance being computed with respect to its speed and heading. The value of the corresponding variables are used unless arguments are passed."))
	public IPath primMoveForward(final IScope scope) throws GamaRuntimeException {
		final IAgent agent = getCurrentAgent(scope);
		final IPoint location = agent.getLocation();
		final double dist = computeDistance(scope, agent);
		final double heading = computeHeading(scope, agent);
		final double pitch = computePitch(scope, agent);
		final IPoint loc = scope.getTopology().getDestination3D(scope, location, heading, pitch, dist, true);
		if (loc == null) {
			agent.setFloat(scope, IKeyword.HEADING, heading - 180);
			agent.setFloat(scope, IKeyword.PITCH, -pitch);
		} else {
			/*
			 * final Object bounds = scope.getArg(IKeyword.BOUNDS); if ( bounds != null ) { final IShape
			 * geom = GamaGeometryType.staticCast(scope, bounds, null); if ( geom != null && geom.getInnerGeometry() !=
			 * null ) { loc = computeLocationForward(scope, dist, loc, geom.getInnerGeometry()); } }
			 */
			agent.setAttribute(scope, IKeyword.LOCATION, loc);
			agent.setFloat(scope, IKeyword.HEADING, heading);
			agent.setFloat(scope, IKeyword.PITCH, pitch);
		}
		return null;
	}

	@Override
	public boolean primMoveRandomly(final IScope scope, final Double speed, final Double amplitude, final IShape bounds,
			final ISpatialGraph on, final IMap<IShape, Double> proba_edges) throws GamaRuntimeException {

		final IAgent agent = getCurrentAgent(scope);
		final IPoint location = agent.getLocation();
		final double heading = computeHeadingFromAmplitude(scope, agent, amplitude);
		final double pitch = computePitchFromAmplitude(scope, agent, amplitude);
		final double dist = computeDistance(scope, agent, speed);
		IPoint loc = scope.getTopology().getDestination3D(scope, location, heading, pitch, dist, true);
		if (loc == null) {
			agent.setFloat(scope, IKeyword.HEADING, heading - 180);
			agent.setFloat(scope, IKeyword.PITCH, -pitch);
		} else {
			Double newHeading = null;
			if (on instanceof final GamaSpatialGraph graph) {
				IMap<IShape, Double> probaDeplacement = proba_edges;
				PathMovementHelper.MovementResult result =
						PathMovementHelper.moveAlongGraph(scope, agent, graph, dist, probaDeplacement);
				if (result != null) {
					agent.setFloat(scope, IKeyword.REAL_SPEED,
							result.travelledDistance / scope.getClock().getStepInSeconds());
					agent.setInt(scope, INDEX_ON_PATH, result.finalIndex);
					agent.setAttribute(scope, CURRENT_EDGE, result.finalEdge);
					agent.setInt(scope, INDEX_ON_PATH_SEGMENT, result.finalIndexSegment);
					agent.setInt(scope, REVERSE, result.finalReverse);
					agent.setAttribute(scope, IKeyword.LOCATION, result.finalLocation);
					agent.setFloat(scope, IKeyword.HEADING, result.computedHeading);
				}
				return true;
			}
			if (bounds != null) {
				IShape geom = GamaShapeFactory.castToShape(scope, bounds, false);

				if (geom.getGeometries().size() > 1) {
					for (final IShape g : geom.getGeometries()) {
						if (g.euclidianDistanceTo(location) < 0.01) {
							geom = g;
							break;
						}
					}
				}
				if (geom.getInnerGeometry() != null) {
					final IPoint loc2 = computeLocationForward(scope, dist, loc, geom);
					if (!loc2.equals(loc)) {
						newHeading = heading - 180;
						loc = loc2;
					}
				}
			}
			agent.setAttribute(scope, IKeyword.LOCATION, loc);

			// only used for particuler case of bounded wandering
			if (newHeading != null) {
				agent.setFloat(scope, IKeyword.HEADING, newHeading);

			}

			// WARNING Pourquoi refaire un setHeading ici ??? C'est déjà fait dans setLocation(). Et en plus celui-ci
			// est incorrect.
			// WARNING Idem pour pitch. Cf. le commentaire dans primGoto ci-dessous. Il suffirait de redéfinir
			// setLocation(agent...) avec le calcul du "vrai" heading et du "vrai" pitch résultant de la
			// destination

			agent.setFloat(scope, IKeyword.HEADING, heading);
			agent.setFloat(scope, IKeyword.PITCH, pitch);
		}
		return true;
	}

	@Override
	public IPath primGoto(final IScope scope, final IShape target, final Double speed, final Object on,
			final Boolean recompute_path, final Boolean return_path, final IMap<IShape, Double> move_weights)
			throws GamaRuntimeException {

		// WARNING Je ne vois pas l'intérêt de redéfinir cette méthode. Il suffirait de redéfinir setLocation(IAgent...)
		// dans laquelle seraient mis les calculs effectués ci-dessous sur le heading et
		// le pitch, et cette méthode serait ainsi appelée par super.primGoto()

		if (target == null) return null;
		final IAgent agent = getCurrentAgent(scope);
		final IPoint oldLocation = agent.getLocation();
		super.primGoto(scope, target, speed, on, recompute_path, return_path, move_weights);
		final IPoint newLocation = agent.getLocation();
		final IPoint diff = newLocation.minus(oldLocation);
		final double dx = diff.getX();
		final double dy = diff.getY();
		final double dz = diff.getZ();
		final int signumX = Maths.signum(dx);
		final int signumY = Maths.signum(dy);
		// Heading
		if (signumX == 0) {
			agent.setFloat(scope, IKeyword.HEADING, signumY == 0 ? 0 : signumY > 0 ? 90 : 270);
		} else {
			agent.setFloat(scope, IKeyword.HEADING, Math.atan(dy / dx) * Maths.toDeg + (signumX > 0 ? 0 : 180));
		}

		// Pitch
		if (signumX == 0 && signumY == 0) {
			final int signumZ = Maths.signum(dz);
			agent.setFloat(scope, IKeyword.PITCH, signumZ == 0 ? 0 : signumZ > 0 ? 90 : 270);
		} else {
			agent.setFloat(scope, IKeyword.PITCH, Math.atan(dz / Math.sqrt(dx * dx + dy * dy)) * Maths.toDeg);
		}

		return null;
	}
}
