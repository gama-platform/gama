/*******************************************************************************************************
 *
 * CameraDefinition.java, in gama.core, is part of the source code of the GAMA modeling and simulation platform
 * (v.2025-03).
 *
 * (c) 2007-2026 UMI 209 UMMISCO IRD/SU & Partners (IRIT, MIAT, ESPACE-DEV, CTU)
 *
 * Visit https://github.com/gama-platform/gama for license information and contacts.
 *
 ********************************************************************************************************/
package gama.core.outputs.layers.properties;

import gama.annotations.constants.IKeyword;
import gama.api.gaml.types.Cast;
import gama.api.gaml.types.Types;
import gama.api.runtime.scope.GraphicsScope;
import gama.api.runtime.scope.IScope;
import gama.api.types.geometry.GamaPointFactory;
import gama.api.types.geometry.IPoint;
import gama.api.utils.prefs.GamaPreferences;

/**
 * The Class CameraDefinition. Holds and updates the position, target and lens of a camera from the GAML definition in
 * the "camera" statement.
 */
public class CameraDefinition extends AbstractCameraDefinition {

	static {
		// DEBUG.OFF();
	}

	/** The current. */
	GenericCameraDefinition current;

	/** The location. */
	Attribute<Object> locationAttribute;

	/** The initial location attribute. */
	final Attribute<Object> initialLocationAttribute;

	/** The target. */
	Attribute<IPoint> targetAttribute;

	/** The initial target attribute. */
	final Attribute<IPoint> initialTargetAttribute;

	/** The distance. */
	Attribute<Double> distanceAttribute;

	/** The initial distance. */
	final Attribute<Double> initialDistanceAttribute;

	/** The lens. */
	Attribute<Double> lens;

	/** The interaction. */
	Attribute<Boolean> locked;

	/** HDR exposure multiplier. */
	Attribute<Double> exposure;

	/** Depth-of-field blur strength (0 disables DoF). */
	Attribute<Double> dof;

	/**
	 * Instantiates a new camera definition.
	 *
	 * @param symbol
	 *            the symbol
	 */
	@SuppressWarnings ("unchecked")
	public CameraDefinition(final CameraStatement symbol) {
		super(symbol);
		initialLocationAttribute = locationAttribute = create(IKeyword.LOCATION, Types.NO_TYPE, null);
		initialTargetAttribute = targetAttribute = create(IKeyword.TARGET, Types.POINT, null);
		initialDistanceAttribute = distanceAttribute = create("distance", Types.FLOAT, null);
		lens = create("lens", Types.FLOAT, 45.0);
		locked = create("locked", Types.BOOL, false);
		exposure = create(IKeyword.EXPOSURE, (scope, exp) -> {
			final double v = Cast.asFloat(scope, exp.value(scope));
			return Double.isFinite(v) ? Math.clamp(v, 0.1d, 8.0d) : 1.0d;
		}, Types.FLOAT, 1.0d);
		dof = create(IKeyword.DOF, (scope, exp) -> {
			final Object val = exp.value(scope);
			if (val instanceof Boolean b) return b ? 0.5d : 0.0d;
			final double v = Cast.asFloat(scope, val);
			return Double.isFinite(v) ? Math.clamp(v, 0.0d, 2.0d) : 0.0d;
		}, Types.FLOAT, 0.0d);
	}

	@Override
	public void reset() {
		locationAttribute = initialLocationAttribute;
		targetAttribute = initialTargetAttribute;
		distanceAttribute = initialDistanceAttribute;
		current.reset();
	}

	@Override
	public void update(final IScope scope) {

		// First we determine the target.
		IPoint target = targetAttribute.get();
		if (target == null) { target = scope.getSimulation().getCentroid(); }
		// Then we determine the location
		Object temp = locationAttribute.get();
		IPoint location;
		boolean noLocation = temp == null;
		if (noLocation) { temp = GamaPreferences.Displays.OPENGL_DEFAULT_CAM.getValue(); }
		// We negate the Y ordinate coming from GAML
		target = target.yNegated();
		if (temp instanceof String pos) {
			// If it is a symbolic position
			double coeff = 1.4;
			if (scope instanceof GraphicsScope gs && gs.getGraphics() != null) {
				coeff = gs.getGraphics().getSurface().getData().getCameraDistanceCoefficient();
			}
			double w = scope.getSimulation().getWidth();
			double h = scope.getSimulation().getHeight();
			double max = Math.max(w, h) * coeff;
			location = computeLocation(pos, target, w, h, max);
		} else {
			location = GamaPointFactory.castToPoint(scope, temp);
			// The location should be a point now and we negate it as well
			location = location.yNegated();
		}

		// We determine the distance and apply it to the location if it is explicitly defined or if no location has been
		// defined
		Double d = distanceAttribute.get();
		if (d != null) {
			IPoint vector = location.minus(target).normalized().times(d);
			location = target.plus(vector);
		}

		if (current == null) {
			current = new GenericCameraDefinition(getName(), location, target);
		} else {
			current.setLocation(location);
			current.setTarget(target);
		}
		if (d != null) { current.setDistance(d); }
	}

	/**
	 * Checks if is dynamic.
	 *
	 * @return the boolean
	 */

	@Override
	public IPoint getLocation() { return current.getLocation(); }

	/**
	 * Sets the location.Comes from the OpenGL world, where the Y axis is reversed, so we store it as an attribute (to
	 * be evaluated later) where we make sure the Y ordinate is negated
	 *
	 * @param loc
	 *            the loc
	 * @return true, if changed
	 */
	@Override
	public boolean setLocation(final IPoint loc) {
		if (isLocked() || isDynamic() || loc == null) return false;
		locationAttribute = new ConstantAttribute<>(loc.yNegated());
		return current.setLocation(loc);
	}

	/**
	 * Sets the target. Comes from the OpenGL world, where the Y axis is reversed, so we store it as an attribute (to be
	 * evaluated later) where we make sure the Y ordinate is negated
	 *
	 * @param loc
	 *            the loc
	 * @return true, if successful
	 */
	@Override
	public boolean setTarget(final IPoint loc) {
		if (isLocked() || isDynamic() || loc == null) return false;
		targetAttribute = new ConstantAttribute<>(loc.yNegated());
		return current.setTarget(loc);
	}

	/**
	 * Sets the lens.
	 *
	 * @param lens
	 *            the new lens
	 */
	@Override
	public void setLens(final Double lens) { this.lens = new ConstantAttribute<>(lens == null ? 45.0 : lens); }

	@Override
	public IPoint getTarget() { return current.getTarget(); }

	@Override
	public Double getLens() { return lens.get(); }

	@Override
	public double getExposure() {
		final Double v = exposure.get();
		return v != null && Double.isFinite(v) ? Math.clamp(v, 0.1d, 8.0d) : 1.0d;
	}

	@Override
	public void setExposure(final double value) {
		this.exposure = new ConstantAttribute<>(Double.isFinite(value) ? Math.clamp(value, 0.1d, 8.0d) : 1.0d);
	}

	@Override
	public double getDof() {
		final Double v = dof.get();
		return v != null && Double.isFinite(v) ? Math.clamp(v, 0.0d, 2.0d) : 0.0d;
	}

	@Override
	public void setDof(final double value) {
		this.dof = new ConstantAttribute<>(Double.isFinite(value) ? Math.clamp(value, 0.0d, 2.0d) : 0.0d);
	}

	@Override
	protected void refreshAlways(final IScope scope) {
		exposure.refresh(IKeyword.EXPOSURE, scope);
		dof.refresh(IKeyword.DOF, scope);
	}

	@Override
	public Boolean isLocked() { return locked.get(); }

	/**
	 * Sets the interactive.
	 *
	 * @param b
	 *            the new interactive
	 */
	@Override
	public void setLocked(final Boolean b) { this.locked = new ConstantAttribute<>(b == null ? false : b); }

	@Override
	public boolean setDistance(final Double d) {
		if (isLocked() || isDynamic() || d == null) return false;
		distanceAttribute = new ConstantAttribute<>(d);
		return current.setDistance(d);
	}

	@Override
	public Double getDistance() { return current.getDistance(); }

	@Override
	public String getName() { return symbol.getName(); }

	@Override
	protected boolean getDefaultDynamicValue() { return false; }

	@Override
	protected boolean shouldRefresh() {
		return super.shouldRefresh() || current == null;
	}
}
