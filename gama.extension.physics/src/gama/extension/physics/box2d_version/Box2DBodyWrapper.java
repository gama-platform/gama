/*******************************************************************************************************
 *
 * Box2DBodyWrapper.java, in gama.extension.physics, is part of the source code of the GAMA modeling and simulation
 * platform (v.2025-03).
 *
 * (c) 2007-2026 UMI 209 UMMISCO IRD/SU & Partners (IRIT, MIAT, ESPACE-DEV, CTU)
 *
 * Visit https://github.com/gama-platform/gama for license information and contacts.
 *
 ********************************************************************************************************/
package gama.extension.physics.box2d_version;

import org.jbox2d.collision.AABB;
import org.jbox2d.collision.shapes.MassData;
import org.jbox2d.collision.shapes.Shape;
import org.jbox2d.common.Rot;
import org.jbox2d.common.Vec2;
import org.jbox2d.dynamics.Body;
import org.jbox2d.dynamics.BodyDef;
import org.jbox2d.dynamics.BodyType;
import org.jbox2d.dynamics.FixtureDef;
import org.jbox2d.dynamics.World;

import gama.api.gaml.types.Types;
import gama.api.kernel.agent.IAgent;
import gama.api.types.geometry.GamaPointFactory;
import gama.api.types.geometry.GamaShapeFactory;
import gama.api.types.geometry.IPoint;
import gama.api.types.geometry.IShape;
import gama.api.types.pair.GamaPairFactory;
import gama.dev.DEBUG;
import gama.extension.physics.common.AbstractBodyWrapper;
import gama.extension.physics.common.IBody;
import gama.extension.physics.gaml.PhysicalSimulationAgent;

/**
 * The Class Box2DBodyWrapper.
 */
public class Box2DBodyWrapper extends AbstractBodyWrapper<World, Body, Shape, Vec2> implements IBox2DPhysicalEntity {

	static {
		DEBUG.OFF();
	}

	/** The tolerance. */
	static double TOLERANCE = 0.0000001;

	/** The def. */
	BodyDef def;

	/** The fixture def. */
	FixtureDef fixtureDef;

	/** The ms. */
	MassData ms;

	/**
	 * Instantiates a new box 2 D body wrapper.
	 *
	 * @param agent
	 *            the agent
	 * @param world
	 *            the world
	 */
	public Box2DBodyWrapper(final IAgent agent, final Box2DPhysicalWorld world) {
		super(agent, world);
		if (agent instanceof PhysicalSimulationAgent) {
			body.setAwake(false);
			body.setActive(false);
		}
		setLocation(agent.getLocation());

	}

	@Override
	public Body createAndInitializeBody(final Shape shape, final World world) {
		def = new BodyDef();
		fixtureDef = new FixtureDef();
		IBody previous = (IBody) agent.getAttribute(agent.getScope(), BODY);
		def.type = isStatic ? BodyType.STATIC : BodyType.DYNAMIC;
		def.allowSleep = false;
		def.userData = this;
		def.bullet = true;
		if (previous != null) {
			IPoint pointTransfer = GamaPointFactory.create();
			def.angularDamping = previous.getAngularDamping();
			def.angularVelocity = toBox2D(previous.getAngularVelocity(pointTransfer).getZ());
			def.linearDamping = previous.getLinearDamping();
			toVector(previous.getLinearVelocity(pointTransfer), def.linearVelocity);
		}
		Body newBody = world.createBody(def);
		fixtureDef.density = 1f;
		fixtureDef.shape = shape;
		if (previous != null) {
			fixtureDef.friction = previous.getFriction();
			fixtureDef.restitution = previous.getRestitution();
		}
		newBody.createFixture(fixtureDef);
		ms = new MassData();
		newBody.getMassData(ms);
		if (previous != null && !isStatic) {
			float initialMass = ms.mass;
			ms.mass = previous.getMass();
			if (initialMass > 0) { ms.I *= ms.mass / initialMass; }
			newBody.setMassData(ms);
		}
		return newBody;
	}

	@Override
	public float getMass() { return body.m_mass; }

	@Override
	public float getFriction() { return body.getFixtureList().getFriction(); }

	@Override
	public float getRestitution() { return body.getFixtureList().getRestitution(); }

	@Override
	public float getLinearDamping() { return body.m_linearDamping; }

	@Override
	public float getAngularDamping() { return body.m_angularDamping; }

	@Override
	public float getContactDamping() {
		// Doesnt exist
		return 0;
	}

	@Override
	public IPoint getAngularVelocity(final IPoint v) {
		IPoint result = v == null ? GamaPointFactory.create() : v;
		result.setLocation(0, 0, -body.getAngularVelocity());
		return result;
	}

	@Override
	public IPoint getLinearVelocity(final IPoint v) {
		return toGamaPoint(body.getLinearVelocity(), v);
	}

	@Override
	public IShape getAABB() {
		AABB aabb = body.getFixtureList().getAABB(0);
		Vec2 v = aabb.getExtents();
		return GamaShapeFactory.buildRectangle(toGama(v.x * 2), toGama(v.y * 2), toGamaPoint(body.getPosition()));
	}

	@Override
	public void setMass(final Double mass) {
		float initialMass = ms.mass;
		ms.mass = mass.floatValue();
		// Keep the moment of inertia proportional to the new mass (same density assumption used when a body is
		// recreated in createAndInitializeBody), otherwise a body explicitly assigned a mass ends up with an
		// inconsistent (too small) rotational inertia, making it spin far too easily under torque/motor forces.
		if (initialMass > 0) { ms.I *= ms.mass / initialMass; }
		body.setMassData(ms);
	}

	@Override
	public void setCCD(final boolean v) {
		// Verify this
		body.setBullet(v);
	}

	@Override
	public void setFriction(final Double friction) {
		body.getFixtureList().setFriction(friction.floatValue());

	}

	@Override
	public void setRestitution(final Double restitution) {
		DEBUG.OUT("Restitution of " + agent.getName() + " " + restitution);
		body.getFixtureList().setRestitution(restitution.floatValue());
	}

	@Override
	public void setDamping(final Double damping) {
		body.setLinearDamping(damping.floatValue());
	}

	@Override
	public void setAngularDamping(final Double damping) {
		body.setAngularDamping(damping.floatValue());
	}

	@Override
	public void setContactDamping(final Double damping) {
		// Not available
	}

	@Override
	public void setAngularVelocity(final IPoint angularVelocity) {
		body.setAngularVelocity(toBox2D(-angularVelocity.getZ()));
	}

	@Override
	public void setLinearVelocity(final IPoint linearVelocity) {
		IPoint current = GamaPointFactory.create();
		getLinearVelocity(current);
		if (!linearVelocity.equals2D(current, TOLERANCE)) { body.setLinearVelocity(toVector(linearVelocity)); }
	}

	@Override
	public void setLocation(final IPoint loc) {
		body.setTransform(toVector(loc), body.getAngle());
	}

	@Override
	public void clearForces() {
		body.setLinearVelocity(new Vec2(0, 0));
		body.setAngularVelocity(0);
	}

	@Override
	public void applyImpulse(final IPoint impulse) {
		body.applyLinearImpulse(toVector(impulse), body.getLocalCenter());
	}

	@Override
	public void applyTorque(final IPoint torque) {
		body.applyTorque(toBox2D(-torque.getZ()));
	}

	@Override
	public void applyForce(final IPoint force) {
		body.applyForceToCenter(toVector(force));
	}

	@Override
	@SuppressWarnings ("unchecked")
	public void transferLocationAndRotationToAgent() {
		Vec2 vectorTransfer = body.getPosition();
		agent.setLocation(toGamaPoint(vectorTransfer));
		Rot bodyRotation = body.getTransform().q;
		agent.setAttribute(agent.getScope(), ROTATION, GamaPairFactory.createWith(-Math.toDegrees(bodyRotation.getAngle()),
				GamaPointFactory.create(0, 0, 1), Types.FLOAT, Types.POINT));
	}

	@Override
	public float getScale() {
		// Read from physicalWorld (initialized in AbstractBodyWrapper before toVector/createAndInitializeBody) so
		// scaling is non-zero when transferring initial velocities during super(...) construction.
		return physicalWorld != null ? ((Box2DPhysicalWorld) physicalWorld).getScale() : 1f;
	}

}
