/*******************************************************************************************************
 *
 * StaticBodySkill.java, in gama.extension.physics, is part of the source code of the GAMA modeling and simulation
 * platform (v.2025-03).
 *
 * (c) 2007-2026 UMI 209 UMMISCO IRD/SU & Partners (IRIT, MIAT, ESPACE-DEV, CTU)
 *
 * Visit https://github.com/gama-platform/gama for license information and contacts.
 *
 ********************************************************************************************************/
package gama.extension.physics.gaml;

import java.util.HashMap;
import java.util.Map;

import gama.annotations.action;
import gama.annotations.arg;
import gama.annotations.attribute_key;
import gama.annotations.doc;
import gama.annotations.getter;
import gama.annotations.listener;
import gama.annotations.setter;
import gama.annotations.skill;
import gama.annotations.variable;
import gama.annotations.vars;
import gama.annotations.constants.IKeyword;
import gama.annotations.support.IConcept;
import gama.api.gaml.types.IType;
import gama.api.kernel.agent.IAgent;
import gama.api.kernel.object.AttributeKey;
import gama.api.kernel.object.AttributeSlot;
import gama.api.kernel.simulation.ISimulationAgent;
import gama.api.kernel.skill.Skill;
import gama.api.runtime.scope.IScope;
import gama.api.types.geometry.GamaPointFactory;
import gama.api.types.geometry.IPoint;
import gama.api.types.geometry.IShape;
import gama.api.types.pair.IPair;
import gama.extension.physics.common.IBody;
import gama.extension.physics.common.IPhysicalConstants;

/**
 * The Class StaticBodySkill.
 */
@vars ({
		// @variable (
		// name = IKeyword.LOCATION,
		// type = IType.POINT,
		// depends_on = IKeyword.SHAPE,
		// doc = @doc ("Represents the current position of the agent")),
		@variable (
				name = IPhysicalConstants.MASS,
				type = IType.FLOAT,
				init = "1.0",
				doc = { @doc ("The mass of the agent. Should be equal to 0.0 for static, motionless agents") }),
		@variable (
				name = IPhysicalConstants.ROTATION,
				type = IType.PAIR,
				of = IType.POINT,
				index = IType.FLOAT,
				init = "0.0::{0,0,1}",
				doc = { @doc ("The rotation of the physical body, expressed as a pair which key is the angle in degrees and value the axis around which it is measured") }),

		@variable (
				name = IPhysicalConstants.FRICTION,
				type = IType.FLOAT,
				init = "0.5",
				doc = { @doc ("Between 0 and 1. The coefficient of friction of the agent (how much it decelerates the agents in contact with him). Default is 0.5") }),
		@variable (
				name = IPhysicalConstants.RESTITUTION,
				type = IType.FLOAT,
				init = "0.0",
				doc = { @doc ("Between 0 and 1. The coefficient of restitution of the agent (defines the 'bounciness' of the agent). Default is 0") }),

		@variable (
				name = IPhysicalConstants.AABB,
				type = IType.GEOMETRY,
				doc = { @doc ("The axis-aligned bounding box. A box used to evaluate the probability of contacts between objects. Can be displayed as any other GAMA shapes/geometries in order to verify that the physical representation of the agent corresponds to its geometry in the model") }), })

@skill (
		name = IPhysicalConstants.STATIC_BODY,
		concept = { IConcept.SKILL, IConcept.THREED },
		doc = { @doc ("A skill allowing an agent to b a static object in a physical 3D world (if it is also registered in a model inheriting from '"
				+ IPhysicalConstants.PHYSICAL_WORLD + "'). Proposes a number of new attributes ('"
				+ IPhysicalConstants.FRICTION + "', '" + IPhysicalConstants.RESTITUTION
				+ "',...) and the actions called '" + IPhysicalConstants.CONTACT_ADDED + "'/'"
				+ IPhysicalConstants.CONTACT_REMOVED
				+ "' in order for the agent to be informed when it is in physical contact with an other. These actions will be called in turn for each colliding agent. ") })
/**
 * A class that supports the definition of agents provided with static bodies in a physical world. It comes with new
 * variables (friction, restitution, body, field, AABB, etc.) and gives the possibility to all its instances to be
 * notified when contacts occur with other instances of either 'static_body' or 'dynamic_body'
 *
 * @author Alexis Drogoul 2021
 *
 */
public class StaticBodySkill extends Skill implements IPhysicalConstants {

	/** Hidden key of the internal attribute {@code %%rigid_body%%}. */
	@attribute_key (
			value = BODY,
			hidden = true) public static final AttributeKey<IBody> BODY_KEY =
					new AttributeKey<>(BODY, true);

	/** Typed key of {@code rotation}. */
	@attribute_key (ROTATION) public static final AttributeKey<IPair> ROTATION_KEY = new AttributeKey<>(ROTATION);

	private final AttributeSlot<IBody> bodySlot = attributeSlot(BODY_KEY);

	/**
	 * Gets the body.
	 *
	 * @param agent
	 *            the agent
	 * @return the body
	 */
	protected IBody getBody(final IAgent agent) {
		IBody result = bodySlot.get(agent);
		// if it is null, the agent is not yet registered in the physical world
		// we create a temporary fake body, that can hold the initialisation of
		// variables, and that will be replaced as
		// soon as the agent is registered
		if (result == null) {
			result = new FakeBody();
			bodySlot.set(agent, result);
		}
		return result;
	}

	/**
	 * Static bodies have no mass in Bullet
	 */
	@getter (
			value = MASS,
			initializer = true)
	public Double getMass(final IAgent scope) {
		return 0d;
	}

	/**
	 * We prevent modelers from providing a mass
	 */
	@setter (MASS)
	public void setMass(final IAgent a, final Double value) {}

	/**
	 * Listens to the change in the location of the agent (whether these changes come from the model in GAML or from
	 * another plugin/skill in Java) in order to synchronize the location in GAMA with the location in Bullet
	 *
	 */
	@listener (IKeyword.LOCATION)
	public void changeInLocation(final IAgent a, final IPoint loc) {
		IBody body = getBody(a);
		if (body == null) return;
		body.setLocation(loc);
	}

	/**
	 * Change in heading.
	 *
	 * @author Alexis Drogoul (alexis.drogoul@ird.fr)
	 * @param a
	 *            the a
	 * @param loc
	 *            the loc
	 * @date 4 oct. 2023
	 */
	@listener (IKeyword.HEADING)
	public void changeInHeading(final IAgent a, final Double heading) {
		IBody body = getBody(a);
		if (body == null) return;
		IPoint p = GamaPointFactory.create();
		body.getLinearVelocity(p);
		double rad = Math.toRadians(heading);
		double speed = p.norm();
		p.setLocation(speed * Math.cos(rad), speed * Math.sin(rad), 0);
		body.setLinearVelocity(p);
	}

	/**
	 * Change in speed.
	 *
	 * @author Alexis Drogoul (alexis.drogoul@ird.fr)
	 * @param a
	 *            the a
	 * @param loc
	 *            the loc
	 * @date 4 oct. 2023
	 */
	@listener (IKeyword.SPEED)
	public void changeInSpeed(final IAgent a, final Double speed) {
		IBody body = getBody(a);
		if (body == null) return;
		if (speed <= 0) {
			body.setLinearVelocity(GamaPointFactory.create());
			return;
		}
		IPoint p = GamaPointFactory.create();
		body.getLinearVelocity(p);
		double currentSpeed = Math.atan2(p.getX(), p.getY());
		if (currentSpeed <= 0) {
			body.setLinearVelocity(GamaPointFactory.create(0.7 * speed, 0.7 * speed)); // ???
		} else {
			double ratio = speed / currentSpeed;
			p.setLocation(ratio * p.getX(), ratio * p.getY(), 0);
			body.setLinearVelocity(p);
		}
	}

	/**
	 * Gets the aabb.
	 *
	 * @param a
	 *            the a
	 * @return the aabb
	 */
	@getter (AABB)
	public IShape getAABB(final IAgent a) {
		IBody body = getBody(a);
		if (body == null) return null;
		return body.getAABB();
	}

	/**
	 * Gets the friction.
	 *
	 * @param a
	 *            the a
	 * @return the friction
	 */
	@getter (FRICTION)
	public Double getFriction(final IAgent a) {
		IBody body = getBody(a);
		if (body == null) return 00d;
		return (double) body.getFriction();
	}

	/**
	 * Sets the friction.
	 *
	 * @param a
	 *            the a
	 * @param friction
	 *            the friction
	 */
	@setter (FRICTION)
	public void setFriction(final IAgent a, final Double friction) {
		IBody body = getBody(a);
		if (body == null) return;
		body.setFriction(friction);
	}

	/**
	 * Gets the restitution.
	 *
	 * @param a
	 *            the a
	 * @return the restitution
	 */
	@getter (RESTITUTION)
	public Double getRestitution(final IAgent a) {
		IBody body = getBody(a);
		if (body == null) return 00d;
		return (double) body.getRestitution();
	}

	/**
	 * Sets the restitution.
	 *
	 * @param a
	 *            the a
	 * @param restitution
	 *            the restitution
	 */
	@setter (RESTITUTION)
	public void setRestitution(final IAgent a, final Double restitution) {
		IBody body = getBody(a);
		if (body == null) return;
		body.setRestitution(restitution);
	}

	/**
	 * Prim update geometry.
	 *
	 * @param scope
	 *            the scope
	 * @return the object
	 */
	@action (
			doc = @doc ("""
					This action must be called when the geometry of the agent changes in the simulation world and this change must be propagated to the physical world. \
					The change of location (in either worlds) or the rotation due to physical forces do not count as changes, as they are already taken into account. \
					However, a rotation in the simulation world need to be handled by calling this action. As it involves long operations (removing the agent from the physical world, \
					then reinserting it with its new shape), this action should not be called too often."""),
			name = UPDATE_BODY,
			args = {})
	public void primUpdateGeometry(final IScope scope) {
		ISimulationAgent sim = scope.getSimulation();
		if (sim instanceof PhysicalSimulationAgent) {
			((PhysicalSimulationAgent) sim).updateAgent(scope, scope.getAgent());
		}
	}

	/**
	 * Prim contact added.
	 *
	 * @param scope
	 *            the scope
	 * @return the object
	 */
	@action (
			doc = @doc ("This action can be redefined in order for the agent to implement a specific behavior when it comes into contact (collision) with another agent. "
					+ "It is automatically called by the physics simulation engine on both colliding agents. The default built-in behavior does nothing."),
			name = CONTACT_ADDED,
			args = { @arg (
					doc = @doc ("represents the other agent with which a collision has been detected"),
					name = OTHER,
					optional = false,
					type = IType.AGENT) })
	public void primContactAdded(final IScope scope) {}

	/**
	 * Prim contact destroyed.
	 *
	 * @param scope
	 *            the scope
	 * @return the object
	 */
	@action (
			doc = @doc ("This action can be redefined in order for the agent to implement a specific behavior when a previous contact with another agent is removed. "
					+ "It is automatically called by the physics simulation engine on both colliding agents. The default built-in behavior does nothing."),
			name = CONTACT_REMOVED,
			args = { @arg (
					doc = @doc ("represents the other agent with which a collision has been detected"),
					name = OTHER,
					optional = false,
					type = IType.AGENT) })
	public void primContactDestroyed(final IScope scope) {}

	/***
	 * A class used to provide a temporary body to agents before their "bullet" one is built. It allows to store the
	 * information sent by the agent and to retrieve it once their actual body is being built
	 *
	 * @author drogoul
	 *
	 */
	public class FakeBody implements IBody<Object, Object, Object, IPoint> {

		/** The values. */
		public final Map<String, Object> values = new HashMap<>();

		@Override
		public float getFriction() {
			Double result = (Double) values.get(FRICTION);
			return result != null ? result.floatValue() : 0f;
		}

		@Override
		public float getRestitution() {
			Double result = (Double) values.get(RESTITUTION);
			return result != null ? result.floatValue() : 0f;
		}

		@Override
		public float getLinearDamping() {
			Double result = (Double) values.get(DAMPING);
			return result != null ? result.floatValue() : 0f;
		}

		@Override
		public float getAngularDamping() {
			Double result = (Double) values.get(ANGULAR_DAMPING);
			return result != null ? result.floatValue() : 0f;
		}

		@Override
		public IPoint getAngularVelocity(final IPoint v) {
			IPoint result = v == null ? GamaPointFactory.create() : v;
			IPoint existing = (IPoint) values.get(ANGULAR_VELOCITY);
			if (existing == null) {
				result.setLocation(0, 0, 0);
			} else {
				result.setLocation(existing);
			}
			return result;
		}

		@Override
		public IPoint getLinearVelocity(final IPoint v) {
			IPoint result = v == null ? GamaPointFactory.create() : v;
			IPoint existing = (IPoint) values.get(VELOCITY);
			if (existing == null) {
				result.setLocation(0, 0, 0);
			} else {
				result.setLocation(existing);
			}
			return result;
		}

		@Override
		public void setCCD(final boolean v) {
			values.put("CCD", v);
		}

		@Override
		public void setFriction(final Double friction) {
			values.put(FRICTION, friction);

		}

		@Override
		public void setRestitution(final Double restitution) {
			values.put(RESTITUTION, restitution);

		}

		@Override
		public void setDamping(final Double damping) {
			values.put(DAMPING, damping);
		}

		@Override
		public void setAngularDamping(final Double damping) {
			values.put(ANGULAR_DAMPING, damping);
		}

		@Override
		public void setAngularVelocity(final IPoint p) {
			values.put(ANGULAR_VELOCITY, p);
		}

		@Override
		public void setLinearVelocity(final IPoint p) {
			values.put(VELOCITY, p);
		}

		@Override
		public void setLocation(final IPoint loc) {

		}

		@Override
		public void clearForces() {}

		@Override
		public void applyImpulse(final IPoint impulse) {}

		@Override
		public void applyTorque(final IPoint torque) {}

		@Override
		public void applyForce(final IPoint force) {}

		@Override
		public void setMass(final Double mass) {
			values.put(MASS, mass);
		}

		@Override
		public float getMass() {
			Double result = (Double) values.get(MASS);
			return result != null ? result.floatValue() : 0f;
		}

		@Override
		public IShape getAABB() { return null; }

		@Override
		public float getContactDamping() {
			Double result = (Double) values.get(CONTACT_DAMPING);
			return result != null ? result.floatValue() : 0f;
		}

		@Override
		public void setContactDamping(final Double damping) {
			values.put(CONTACT_DAMPING, damping);
		}

		@Override
		public Object getBody() { return this; }

		@Override
		public IAgent getAgent() { return null; }

		@Override
		public IPoint toVector(final IPoint v) {
			return v;
		}

		/**
		 * To gama point.
		 *
		 * @param v
		 *            the v
		 * @return the i point
		 */
		@Override
		public IPoint toGamaPoint(final IPoint v) {
			return v;
		}

		@Override
		public Object createAndInitializeBody(final Object shape, final Object world) {
			return this;
		}

	}
}
