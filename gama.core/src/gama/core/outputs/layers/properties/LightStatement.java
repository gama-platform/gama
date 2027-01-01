/*******************************************************************************************************
 *
 * LightStatement.java, in gama.core, is part of the source code of the GAMA modeling and simulation platform
 * (v.2025-03).
 *
 * (c) 2007-2026 UMI 209 UMMISCO IRD/SU & Partners (IRIT, MIAT, ESPACE-DEV, CTU)
 *
 * Visit https://github.com/gama-platform/gama for license information and contacts.
 *
 ********************************************************************************************************/
package gama.core.outputs.layers.properties;

import gama.annotations.doc;
import gama.annotations.example;
import gama.annotations.facet;
import gama.annotations.facets;
import gama.annotations.inside;
import gama.annotations.symbol;
import gama.annotations.usage;
import gama.annotations.constants.IKeyword;
import gama.annotations.support.IConcept;
import gama.annotations.support.ISymbolKind;
import gama.api.annotations.validator;
import gama.api.compilation.descriptions.IDescription;
import gama.api.compilation.descriptions.IStatementDescription;
import gama.api.exceptions.GamaRuntimeException;
import gama.api.gaml.expressions.IExpression;
import gama.api.gaml.expressions.IExpressionDescription;
import gama.api.gaml.types.IType;
import gama.api.runtime.scope.IScope;
import gama.api.ui.IOutput;
import gama.api.ui.layers.ILightDefinition;
import gama.core.outputs.layers.AbstractLayerStatement;
import gama.core.outputs.layers.properties.LightStatement.LightStatementValidator;

/**
 * The Class LightStatement.
 */
@symbol (
		name = "light",
		kind = ISymbolKind.LAYER,
		with_sequence = true,
		concept = { IConcept.LIGHT, IConcept.THREED })
@inside (
		symbols = IKeyword.DISPLAY)
@validator (LightStatementValidator.class)
@facets (
		omissible = IKeyword.NAME,
		value = { @facet (
				name = IKeyword.NAME,
				type = IType.STRING,
				optional = false,
				doc = @doc ("""
						The name of the light source, must be unique (otherwise the last definition prevails). \
						Will be used to populate a menu where light sources can be easily turned on and off. Special names can be used:\
						Using the special constant #ambient will allow to redefine or control the ambient light intensity and presence\
						Using the special constant #default will replace the default directional light of the surrounding display""")),
				@facet (
						name = IKeyword.LOCATION,
						type = IType.POINT,
						optional = true,
						doc = @doc ("the location of the light (only for point and spot light) in model coordinates. Default is {0,0,20}")),
				@facet (
						name = IKeyword.KIND,
						type = IType.STRING,
						optional = true,
						doc = @doc (
								value = "the kind of light to create. A value among {#point, #direction, #spot}. Legacy `type:` is accepted with a deprecation warning.")),
				@facet (
						name = IKeyword.DIRECTION,
						type = IType.POINT,
						optional = true,
						doc = @doc ("the direction of the light (only for direction and spot light). (default value : {0.5,0.5,-1})")),
				@facet (
						name = "angle",
						type = IType.FLOAT,
						optional = true,
						doc = @doc ("the angle of the spot light in degree (only for spot light). (default value : 45)")),
				@facet (
						name = IKeyword.CONSTANT_ATTENUATION,
						type = IType.FLOAT,
						optional = true,
						doc = @doc ("the constant attenuation of the positionnal light. (default value : 0)")),

				@facet (
						name = IKeyword.LINEAR_ATTENUATION,
						type = IType.FLOAT,
						optional = true,
						doc = @doc ("the linear attenuation of the positionnal light. (default value : 0)")),
				@facet (
						name = IKeyword.QUADRATIC_ATTENUATION,
						type = IType.FLOAT,
						optional = true,
						doc = @doc ("the quadratic attenuation of the positionnal light. (default value : 0)")),
				@facet (
						name = "active",
						type = IType.BOOL,
						optional = true,
						doc = @doc ("a boolean expression telling if the light is on or off. (default value if not specified : true)")),
				@facet (
						name = IKeyword.INTENSITY,
						type = { IType.INT, IType.COLOR },
						optional = true,
						doc = @doc ("an int / rgb / rgba value to specify either the color+intensity of the light or simply its intensity. (default value if not specified can be set in the __PREFS__. If not, it is equal to: (160,160,160,255) ).")),
				@facet (
						name = "show",
						type = { IType.BOOL },
						optional = true,
						doc = @doc ("If true, draws the light source. (default value if not specified : false).")),
				@facet (
						name = IKeyword.DYNAMIC,
						type = { IType.BOOL },
						optional = true,
						doc = @doc ("specify if the parameters of the light need to be updated every cycle or treated as constants. (default value : true).")),
				@facet (
						name = IKeyword.SHADOW,
						type = IType.BOOL,
						optional = true,
						doc = @doc ("Whether this directional or spot light casts shadows on OpenGL displays. When omitted, only `#default` casts shadows when `effects shadows: true;` is active. Ignored safely on 2D displays.")),
				@facet (
						name = IKeyword.SHADOW_BIAS,
						type = IType.FLOAT,
						optional = true,
						doc = @doc ("Depth bias used when sampling this light's shadow map on OpenGL displays (default: 0.001). Ignored safely on 2D displays.")),
				@facet (
						name = IKeyword.GROUND,
						type = IType.COLOR,
						optional = true,
						doc = @doc ("Optional ground-bounce color for `#ambient` hemisphere lighting on OpenGL displays, blending smoothly from `intensity:` (sky) on upward-facing surfaces to `ground:` on downward-facing surfaces.")) })
@doc (
		value = """
				`light` allows to define diffusion lights in your 3D display. They must be given a name, which will help track them in the UI. Two names have however special meanings: #ambient, \
				which designates the ambient luminosity and color of the scene (with a default intensity of (180,180,180,255) or the value set in the Preferences) and #default, \
				which designates the default directional light applied to a scene (with a default medium intensity of (180,180,180,255) or the value set in the Preferences in the direction given by (0.5,0.5,1)). Redefining a light named #ambient or #regular \
				will then modify these default lights (for example changing their color or deactivating them). To be more precise, and given all the default values of the facets, the existence of these two lights is effectively equivalent to redefining:\
				light #ambient intensity: gama.pref_display_light_intensity; light #default kind: #direction intensity: gama.pref_display_light_intensity direction: {0.5,0.5,-1};""",
		usages = { @usage (
				value = "The general syntax is:",
				examples = { @example (
						value = "light 1 kind: #point location:{20,20,20} intensity: 255 linear_attenuation:0.01 quadratic_attenuation:0.0001 show:true dynamic:false;",
						isExecutable = false),
						@example (
								value = "light 'spot1' kind: #spot location:{20,20,20} direction:{0,0,-1} intensity: 255 angle:25 linear_attenuation:0.01 quadratic_attenuation:0.0001 show:true dynamic: false;",
								isExecutable = false),
						@example (
								value = "light 'point2' kind: #point location:{1,1,-1} intensity: 255 show:true dynamic: false;",
								isExecutable = false) }) },
		see = { IKeyword.DISPLAY })

public class LightStatement extends AbstractLayerStatement {

	/**
	 * The Class LightStatementValidator.
	 */
	public static class LightStatementValidator extends OpenGLSpecificLayerValidator {

		/**
		 * Method validate()
		 *
		 * @see gama.api.compilation.descriptions.IDescriptionValidator#validate(gama.api.compilation.descriptions.IDescription)
		 */
		@Override
		public void validate(final IStatementDescription desc) {
			super.validate(desc);

			final IExpressionDescription position = desc.getFacet(IKeyword.LOCATION);
			final IExpressionDescription direction = desc.getFacet(IKeyword.DIRECTION);
			final IExpressionDescription spotAngle = desc.getFacet(IKeyword.ANGLE);
			final IExpressionDescription linearAttenuation = desc.getFacet(IKeyword.LINEAR_ATTENUATION);
			final IExpressionDescription quadraticAttenuation = desc.getFacet(IKeyword.QUADRATIC_ATTENUATION);

			final IExpression<?> spec = desc.getFacetExpr(IKeyword.KIND);
			if (spec != null && spec.isConst()) {
				final String type = spec.literalValue();
				// light type direction
				switch (type) {
					case ILightDefinition.point: {
						if (direction != null) {
							desc.warning("a point light has no direction (only a position)", GENERAL);
						}
						if (spotAngle != null) {
							desc.warning("a point light has no spot angle (only a spot light does !)", GENERAL);
						}
						break;
					}
					case ILightDefinition.spot:
						break;
					case ILightDefinition.direction: {
						if (position != null) {
							desc.warning("a direction light has no position (only a direction)", GENERAL);
						}
						if (linearAttenuation != null) { desc.error("a direction light has no attenuation", GENERAL); }
						if (quadraticAttenuation != null) {
							desc.warning("a direction light has no attenuation", GENERAL);
						}
						break;
					}
					case ILightDefinition.ambient:
						break;
				}

			}
		}

	}

	/** The definition. */
	final LightDefinition definition;

	/**
	 * Instantiates a new light statement.
	 *
	 * @param desc
	 *            the desc
	 * @throws GamaRuntimeException
	 *             the gama runtime exception
	 */
	public LightStatement(final IDescription desc) throws GamaRuntimeException {
		super(desc);
		definition = new LightDefinition(this);
	}

	/**
	 * Inits the.
	 *
	 * @param scope
	 *            the scope
	 * @return true, if successful
	 */
	@Override
	protected boolean _init(final IScope scope) {
		definition.refresh(scope);
		return true;
	}

	/**
	 * Gets the type.
	 *
	 * @param output
	 *            the output
	 * @return the type
	 */
	@Override
	public LayerType getType(final IOutput output) {
		return LayerType.LIGHT;
	}

	/**
	 * Step.
	 *
	 * @param scope
	 *            the scope
	 * @return true, if successful
	 */
	@Override
	protected boolean _step(final IScope scope) {
		definition.refresh(scope);
		return true;
	}

	/**
	 * Gets the definition.
	 *
	 * @return the definition
	 */
	public LightDefinition getDefinition() { return definition; }

}
