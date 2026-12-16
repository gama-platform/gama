/*******************************************************************************************************
 *
 * NativeBulletPhysicalWorld.java, in gaml.extensions.physics, is part of the source code of the GAMA modeling and
 * simulation platform .
 *
 * (c) 2007-2024 UMI 209 UMMISCO IRD/SU & Partners (IRIT, MIAT, TLU, CTU)
 *
 * Visit https://github.com/gama-platform/gama for license information and contacts.
 *
 ********************************************************************************************************/
package gama.extension.physics.native_version;

import java.lang.Thread.State;
import java.util.ArrayList;
import java.util.List;

import com.jme3.bullet.PhysicsSpace;
import com.jme3.bullet.collision.PersistentManifolds;
import com.jme3.bullet.collision.PhysicsCollisionObject;
import com.jme3.bullet.collision.shapes.CollisionShape;
import com.jme3.bullet.joints.ConeJoint;
import com.jme3.bullet.joints.HingeJoint;
import com.jme3.bullet.joints.PhysicsJoint;
import com.jme3.bullet.joints.Point2PointJoint;
import com.jme3.bullet.joints.SixDofJoint;
import com.jme3.bullet.joints.SliderJoint;
import com.jme3.bullet.objects.PhysicsRigidBody;
import com.jme3.math.Matrix3f;
import com.jme3.math.Quaternion;
import com.jme3.math.Vector3f;

import gama.api.kernel.agent.IAgent;
import gama.api.runtime.GeneralSynchronizer;
import gama.api.types.geometry.IPoint;
import gama.dev.DEBUG;
import gama.extension.physics.common.AbstractPhysicalWorld;
import gama.extension.physics.common.IBody;
import gama.extension.physics.common.IJointDefinition;
import gama.extension.physics.common.IShapeConverter;
import gama.extension.physics.gaml.PhysicalSimulationAgent;
import gama.extension.physics.gaml.StaticBodySkill;

/**
 * The Class NativeBulletPhysicalWorld.
 */
public class NativeBulletPhysicalWorld extends AbstractPhysicalWorld<PhysicsSpace, CollisionShape, Vector3f>
		implements INativeBulletPhysicalEntity, Runnable {

	/**
	 * The Class GamaPhysicsSpace.
	 *
	 * @author Alexis Drogoul (alexis.drogoul@ird.fr)
	 * @date 25 sept. 2023
	 */
	class GamaPhysicsSpace extends PhysicsSpace {

		/**
		 * Instantiates a new gama physics space.
		 *
		 * @author Alexis Drogoul (alexis.drogoul@ird.fr)
		 * @param dbvt
		 *            the dbvt
		 * @date 25 sept. 2023
		 */
		public GamaPhysicsSpace(final BroadphaseType dbvt) {
			super(dbvt);
		}

		@Override
		public void onContactStarted(final long manifoldId) {
			int numPoints = PersistentManifolds.countPoints(manifoldId);
			if (numPoints == 0) return;
			long bodyAId = PersistentManifolds.getBodyAId(manifoldId);
			PhysicsCollisionObject pcoA = PhysicsCollisionObject.findInstance(bodyAId);
			long bodyBId = PersistentManifolds.getBodyBId(manifoldId);
			PhysicsCollisionObject pcoB = PhysicsCollisionObject.findInstance(bodyBId);
			for (int i = 0; i < numPoints; ++i) {
				long pointId = PersistentManifolds.getPointId(manifoldId, i);
				contactListener.onContactProcessed(pcoA, pcoB, pointId);
			}

		}

	}

	static {
		DEBUG.OFF();
	}

	/** The time step. */
	volatile Double timeStep = 1d;

	/** The max sub steps. */
	volatile int maxSubSteps;

	/** The do init. */
	volatile boolean doInit = true;

	/** The do update. */
	volatile boolean doUpdate = true;

	/** The continue step. */
	volatile boolean continueStep = false;

	/** The thread. */
	Thread thread = new Thread(this);

	/** The lock. */
	volatile GeneralSynchronizer semaphore = GeneralSynchronizer.withInitialAndMaxPermits(1, 1);

	/**
	 * Local list of all registered dynamic (non-static) body wrappers. Maintained alongside the physics space to avoid
	 * allocating a new list on every call to {@link #updatePositionsAndRotations()}.
	 */
	private final List<NativeBulletBodyWrapper> dynamicBodies = new ArrayList<>();

	@Override
	public void run() {
		if (doInit) {
			world = new GamaPhysicsSpace(PhysicsSpace.BroadphaseType.DBVT);
			world.setForceUpdateAllAabbs(false);
			world.useDeterministicDispatch(true);
			setGravity(simulation.getGravity(simulation.getScope()));
			setCCD(simulation.getCCD(simulation.getScope()));
			doInit = false;
			// DEBUG.OUT("Creating world in thread " + Thread.currentThread().getName());
		}
		while (doUpdate) {
			// If the thread is interrupted while waiting, exit the loop cleanly.
			if (!semaphore.acquire()) { break; }
			PhysicsSpace world = getWorld();
			if (world != null) {
				int n = computeSubSteps(timeStep, maxSubSteps);
				if (n > 0) {
					// n fixed sub-steps of equal size, covering the whole time step
					world.setAccuracy((float) (timeStep / n) * 0.9999f);
					world.update(timeStep.floatValue(), n, false, false, true);
				} else {
					world.update(timeStep.floatValue(), 0, false, false, true);
				}
			}
			// DEBUG.OUT("Actually updating world in thread " + Thread.currentThread().getName());
			continueStep = true;
		}
	}

	/**
	 * Instantiates a new native bullet physical world. $
	 *
	 * @param physicalSimulationAgent
	 *            the physical simulation agent
	 */
	public NativeBulletPhysicalWorld(final PhysicalSimulationAgent physicalSimulationAgent) {
		super(physicalSimulationAgent);
		// Arm the semaphore so the physics thread blocks until updateEngine() triggers it.
		// If interrupted here the interrupt flag is already restored by acquire(); the
		// physics thread will break immediately on its first loop iteration.
		semaphore.acquire();
	}

	@Override
	public void updateEngine(final Double timeStep, final int maxSubSteps) {
		this.timeStep = timeStep;
		this.maxSubSteps = maxSubSteps;
		// DEBUG.OUT("Asking to update the world in thread " + Thread.currentThread().getName());
		continueStep = false;
		semaphore.release();
		while (!continueStep) { Thread.yield(); }
	}

	@Override
	protected IShapeConverter<CollisionShape, Vector3f> createShapeConverter() {
		return new NativeBulletShapeConverter();
	}

	@Override
	public PhysicsSpace createWorld() {
		if (world != null) return world;
		if (thread.getState() == State.NEW) { thread.start(); }
		while (doInit) { Thread.yield(); }
		return world;
	}

	@Override
	public void registerAgent(final IAgent agent) {
		PhysicsSpace world = getWorld();
		if (world != null) {
			NativeBulletBodyWrapper b = new NativeBulletBodyWrapper(agent, this);
			world.addCollisionObject(b.getBody());
			b.setCCD(simulation.getCCD(simulation.getScope()));
			if (!b.isStatic) { dynamicBodies.add(b); }
		}
	}

	@Override
	public void unregisterAgent(final IAgent agent) {
		Object body = agent.getAttribute(StaticBodySkill.BODY_KEY);
		PhysicsSpace world = getWorld();
		if (world != null && body instanceof NativeBulletBodyWrapper wrapper) {
			world.remove(wrapper.getBody());
			dynamicBodies.remove(wrapper);
		}
	}

	@Override
	public void setCCD(final boolean ccd) {
		if (world != null) {
			for (PhysicsRigidBody b : world.getRigidBodyList()) {
				if (b.isStatic()) { continue; }
				Object o = b.getUserObject();
				if (o instanceof IBody) { ((IBody) o).setCCD(ccd); }
			}
		}
	}

	@Override
	public void setGravity(final IPoint g) {
		PhysicsSpace world = getWorld();
		if (world != null) { world.setGravity(toVector(g)); }
	}

	@Override
	public void dispose() {
		if (world == null) return;
		// Doesnt seem to be necessary as the "CleanerThread" is running. See
		// https://hub.jmonkeyengine.org/t/solved-how-to-close-a-physics-space-to-free-up-ram/47684/9
		// world.destroy();
		// NativePhysicsObject.freeUnusedObjects();
		// CollisionSpace.physicsSpaceTL;
		doUpdate = false;
		semaphore.release();
		try {
			thread.join();
		} catch (InterruptedException e) {
			e.printStackTrace();
		}
		dynamicBodies.clear();
		world = null;
		// The goal here is to get rid of bridge Java/C++ objects as soon as possible
		System.gc();

	}

	@Override
	public void updatePositionsAndRotations() {
		int n = dynamicBodies.size();
		for (int i = 0; i < n; i++) {
			NativeBulletBodyWrapper bw = dynamicBodies.get(i);
			if (bw.body.isActive()) { bw.transferLocationAndRotationToAgent(); }
		}
	}

	@Override
	protected void updateAgentsShape() {
		// We update the agents
		for (IAgent a : updatableAgents) {
			NativeBulletBodyWrapper body = (NativeBulletBodyWrapper) a.getAttribute(StaticBodySkill.BODY_KEY);
			if (body == null) return;
			body.updateShape(getShapeConverter());
		}
		updatableAgents.clear();
	}

	/**
	 * Adds a joint to the native Bullet world.
	 *
	 * @param joint
	 *            the joint to add
	 */
	public void addJoint(final PhysicsJoint joint) {
		world.addJoint(joint);
	}

	@Override
	public Object createJoint(final IJointDefinition jointDefinition) {
		PhysicsJoint joint = convertToNativeBulletJoint(jointDefinition);
		if (joint instanceof com.jme3.bullet.joints.Constraint constraint) {
			constraint.setCollisionBetweenLinkedBodies(false);
		}
		getWorld().addJoint(joint);
		return joint;
	}

	/**
	 * Convert to native bullet joint.
	 *
	 * @param jointDefinition
	 *            the joint definition
	 * @return the physics joint
	 */
	private PhysicsJoint convertToNativeBulletJoint(final IJointDefinition jointDefinition) {
		if (!(jointDefinition.getBodyA() instanceof IAgent agentA)
				|| !(jointDefinition.getBodyB() instanceof IAgent agentB))
			throw new IllegalArgumentException("Joint bodies must be agents with physical body skills");
		Object bodyA = agentA.getAttribute(StaticBodySkill.BODY_KEY);
		Object bodyB = agentB.getAttribute(StaticBodySkill.BODY_KEY);
		if (!(bodyA instanceof NativeBulletBodyWrapper wrapperA)
				|| !(bodyB instanceof NativeBulletBodyWrapper wrapperB))
			throw new IllegalArgumentException("Both joint bodies must be registered in the physical world");
		PhysicsRigidBody first = wrapperA.getBody();
		PhysicsRigidBody second = wrapperB.getBody();
		// Make sure the bodies are where their agents are before computing the local pivots
		wrapperA.setLocation(agentA.getLocation());
		wrapperB.setLocation(agentB.getLocation());
		Vector3f anchor = toVector(jointDefinition.getAnchorPoint());
		Vector3f pivotA = toLocalPoint(first, anchor);
		Vector3f pivotB = toLocalPoint(second, anchor);
		switch (jointDefinition.getJointType()) {
			case HINGE -> {
				Vector3f axis = toVector(jointDefinition.getAxis());
				if (axis.lengthSquared() == 0) throw new IllegalArgumentException("Joint axis must be non-zero");
				axis = axis.normalize();
				HingeJoint hinge = new HingeJoint(first, second, pivotA, pivotB, toLocalAxis(first, axis),
						toLocalAxis(second, axis));
				if (jointDefinition.hasLimits()) {
					hinge.setLimit((float) jointDefinition.getLowerLimit(), (float) jointDefinition.getUpperLimit());
				}
				hinge.enableMotor(jointDefinition.getMaxMotorForce() > 0, (float) jointDefinition.getMotorSpeed(),
						(float) jointDefinition.getMaxMotorForce());
				return hinge;
			}
			case SLIDER -> {
				Vector3f axis = toVector(jointDefinition.getAxis());
				if (axis.lengthSquared() == 0) throw new IllegalArgumentException("Joint axis must be non-zero");
				axis = axis.normalize();
				SliderJoint slider = new SliderJoint(first, second, pivotA, pivotB, jointFrame(first, axis),
						jointFrame(second, axis), true);
				if (jointDefinition.hasLimits()) {
					slider.setLowerLinLimit((float) jointDefinition.getLowerLimit());
					slider.setUpperLinLimit((float) jointDefinition.getUpperLimit());
				}
				slider.setPoweredLinMotor(jointDefinition.getMaxMotorForce() > 0);
				slider.setTargetLinMotorVelocity((float) jointDefinition.getMotorSpeed());
				slider.setMaxLinMotorForce((float) jointDefinition.getMaxMotorForce());
				return slider;
			}
			case BALL_AND_SOCKET -> {
				return new Point2PointJoint(first, second, pivotA, pivotB);
			}
			case FIXED -> {
				Vector3f axis = new Vector3f(0, 0, 1);
				SixDofJoint fixed = new SixDofJoint(first, second, pivotA, pivotB, jointFrame(first, axis),
						jointFrame(second, axis), true);
				fixed.setLinearLowerLimit(new Vector3f());
				fixed.setLinearUpperLimit(new Vector3f());
				fixed.setAngularLowerLimit(new Vector3f());
				fixed.setAngularUpperLimit(new Vector3f());
				return fixed;
			}
			case CONE_TWIST -> {
				Vector3f axis = toVector(jointDefinition.getAxis());
				if (axis.lengthSquared() == 0) throw new IllegalArgumentException("Joint axis must be non-zero");
				axis = axis.normalize();
				ConeJoint cone =
						new ConeJoint(first, second, pivotA, pivotB, jointFrame(first, axis), jointFrame(second, axis));
				cone.setLimit((float) jointDefinition.getSwingLimit(), (float) jointDefinition.getSwingLimit(),
						(float) jointDefinition.getTwistLimit());
				return cone;
			}
			default -> throw new IllegalArgumentException(
					"Joint type " + jointDefinition.getJointType() + " is not supported by the native Bullet library");
		}
	}

	@Override
	public void destroyJoint(final Object joint) {
		if (joint instanceof PhysicsJoint physicsJoint && world != null) { world.removeJoint(physicsJoint); }
	}

	/**
	 * To local point.
	 *
	 * @param body
	 *            the body
	 * @param worldPoint
	 *            the world point
	 * @return the vector 3 f
	 */
	private Vector3f toLocalPoint(final PhysicsRigidBody body, final Vector3f worldPoint) {
		Vector3f offset = worldPoint.subtract(body.getPhysicsLocation(new Vector3f()));
		return body.getPhysicsRotation(new Quaternion()).inverse().toRotationMatrix().mult(offset, new Vector3f());
	}

	/**
	 * To local axis.
	 *
	 * @param body
	 *            the body
	 * @param worldAxis
	 *            the world axis
	 * @return the vector 3 f
	 */
	private Vector3f toLocalAxis(final PhysicsRigidBody body, final Vector3f worldAxis) {
		Vector3f result =
				body.getPhysicsRotation(new Quaternion()).inverse().toRotationMatrix().mult(worldAxis, new Vector3f());
		return result.normalize();
	}

	/**
	 * Joint frame.
	 *
	 * @param body
	 *            the body
	 * @param worldAxis
	 *            the world axis
	 * @return the matrix 3 f
	 */
	private Matrix3f jointFrame(final PhysicsRigidBody body, final Vector3f worldAxis) {
		Vector3f reference = Math.abs(worldAxis.z) < 0.9f ? new Vector3f(0, 0, 1) : new Vector3f(0, 1, 0);
		Vector3f second = reference.cross(worldAxis).normalize();
		Vector3f third = worldAxis.cross(second).normalize();
		Matrix3f worldBasis = new Matrix3f();
		worldBasis.fromAxes(worldAxis, second, third);
		Matrix3f inverseRotation = body.getPhysicsRotation(new Quaternion()).inverse().toRotationMatrix();
		return inverseRotation.mult(worldBasis, new Matrix3f());
	}
}
