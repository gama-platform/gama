/*******************************************************************************************************
 *
 * ILightDefinition.java, in gama.api, is part of the source code of the GAMA modeling and simulation platform
 * (v.2025-03).
 *
 * (c) 2007-2026 UMI 209 UMMISCO IRD/SU & Partners (IRIT, MIAT, ESPACE-DEV, CTU)
 *
 * Visit https://github.com/gama-platform/gama for license information and contacts.
 *
 ********************************************************************************************************/
package gama.api.ui.layers;

import java.util.List;

import gama.annotations.constant;
import gama.annotations.doc;
import gama.annotations.support.IOperatorCategory;
import gama.api.runtime.scope.IScope;
import gama.api.types.color.IColor;
import gama.api.types.geometry.GamaPointFactory;
import gama.api.types.geometry.IPoint;
import gama.api.utils.interfaces.INamed;

/**
 * The Interface ILightDefinition.
 */
public interface ILightDefinition extends INamed {

	/** The point. */
	@constant (
			value = "point",
			category = IOperatorCategory.THREED,
			doc = @doc ("Represent the 'point' type of light")) String point = "Point light";
	/** The spot. */
	@constant (
			value = "spot",
			category = IOperatorCategory.THREED,
			doc = @doc ("Represent the 'spot' type of light")) String spot = "Spot light";
	/** The ambient. */
	@constant (
			value = "ambient",
			category = IOperatorCategory.THREED,
			doc = @doc ("Represent the 'ambient' type of light")) String ambient = "Ambient light";

	/** The direction. */
	@constant (
			value = "direction",
			category = IOperatorCategory.THREED,
			doc = @doc ("Represent the 'direction' type of light")) String direction = "Directional light";
	/** The light presets. */
	String[] LIGHT_PRESETS = List.of(point, direction, spot).toArray(new String[4]);

	/** The Constant DEFAULT_DIRECTION. */
	IPoint DEFAULT_DIRECTION = GamaPointFactory.createImmutable(0.5, 0.5, -1);

	/** The Constant DEFAULT_LOCATION. */
	IPoint DEFAULT_LOCATION = GamaPointFactory.createImmutable(0, 0, 1);

	/** The default angle. */
	Double DEFAULT_ANGLE = 45d;

	/** The default intensity. */
	// GamaColor DEFAULT_INTENSITY = new GamaColor(160, 160, 160, 255);

	/**
	 * Checks if is dynamic.
	 *
	 * @return the boolean
	 */
	default Boolean isDynamic() { return true; }

	/**
	 * Checks if is active.
	 *
	 * @return the boolean
	 */
	default Boolean isActive() { return !getIntensity().isZero(); }

	/**
	 * Checks if is drawing.
	 *
	 * @return the boolean
	 */
	default Boolean isDrawing() { return false; }

	/**
	 * Gets the direction.
	 *
	 * @return the direction
	 */
	default IPoint getDirection() { return DEFAULT_DIRECTION; }

	/**
	 * Gets the intensity.
	 *
	 * @return the intensity
	 */
	IColor getIntensity();

	/**
	 * Gets the type.
	 *
	 * @return the type
	 */
	default String getType() { return ILightDefinition.direction; }

	/**
	 * Gets the angle.
	 *
	 * @return the angle
	 */
	default double getAngle() { return DEFAULT_ANGLE; }

	/**
	 * Gets the location.
	 *
	 * @return the location
	 */
	default IPoint getLocation() { return DEFAULT_LOCATION; }

	/**
	 * Gets the name.
	 *
	 * @return the name
	 */
	@Override
	String getName();

	/**
	 * Gets the id.
	 *
	 * @return the id
	 */
	int getId();

	/**
	 * Gets the linear attenuation.
	 *
	 * @return the linear attenuation
	 */
	default double getLinearAttenuation() { return 0; }

	/**
	 * Gets the quadratic attenuation.
	 *
	 * @return the quadratic attenuation
	 */
	default double getQuadraticAttenuation() { return 0; }

	/**
	 * Gets the quadratic attenuation.
	 *
	 * @return the quadratic attenuation
	 */
	default double getConstantAttenuation() { return 1; }

	/**
	 * Refresh.
	 *
	 * @param scope
	 *            the scope
	 */
	default void refresh(final IScope scope) {}

	/**
	 * @param index
	 */
	void setId(int index);

	/** Whether this light explicitly requests shadow casting on OpenGL displays. */
	default boolean isShadowCasting() { return false; }

	/**
	 * Explicit {@code shadow:} facet override, or {@code null} when omitted so {@code #default} can inherit display
	 * {@code shadows: true}.
	 */
	default Boolean getShadowCastingOverride() { return null; }

	/** Depth bias applied during shadow sampling on OpenGL displays. */
	default double getShadowBias() { return 0.001; }

	/**
	 * Optional ground-bounce color for {@code #ambient} hemisphere lighting on OpenGL displays, or {@code null} for
	 * uniform ambient illumination.
	 */
	default IColor getGround() { return null; }

}