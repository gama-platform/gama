/*******************************************************************************************************
 *
 * EffectsStatement.java, in gama.core, is part of the source code of the GAMA modeling and simulation platform
 * (v.2025-03).
 *
 * (c) 2007-2026 UMI 209 UMMISCO IRD/SU & Partners (IRIT, MIAT, ESPACE-DEV, CTU)
 *
 * Visit https://github.com/gama-platform/gama for license information and contacts.
 *
 ********************************************************************************************************/
package gama.core.outputs.layers.properties;

import gama.annotations.doc;
import gama.annotations.facet;
import gama.annotations.facets;
import gama.annotations.inside;
import gama.annotations.symbol;
import gama.annotations.constants.IKeyword;
import gama.annotations.support.IConcept;
import gama.annotations.support.ISymbolKind;
import gama.api.annotations.validator;
import gama.api.compilation.descriptions.IDescription;
import gama.api.exceptions.GamaRuntimeException;
import gama.api.gaml.expressions.IExpression;
import gama.api.gaml.expressions.IOperator;
import gama.api.gaml.expressions.IVarExpression;
import gama.api.gaml.types.Cast;
import gama.api.gaml.types.IType;
import gama.api.gaml.types.Types;
import gama.api.runtime.scope.IScope;
import gama.api.types.color.GamaColorFactory;
import gama.api.types.color.IColor;
import gama.api.types.pair.IPair;
import gama.api.ui.IOutput;
import gama.api.ui.displays.IDisplayData;
import gama.core.outputs.layers.AbstractLayerStatement;
import gama.core.outputs.layers.AbstractLayerStatement.OpenGLSpecificLayerValidator;

/**
 * Display-wide OpenGL visual and shading effects statement ({@code effects}) valid inside {@code display}. Configures
 * real-time shadows (including screen-space contact shadows), ambient occlusion (SSAO), bloom/glow, order-independent
 * transparency (WBOIT), specular highlights, adaptive screen-space outlines, atmospheric depth fog, ACES filmic tone
 * mapping, cel/toon shading, Fresnel rim highlights, and viewport vignette.
 */
@symbol (
		name = IKeyword.EFFECTS,
		kind = ISymbolKind.LAYER,
		with_sequence = false,
		unique_in_context = true,
		concept = { IConcept.DISPLAY, IConcept.THREED })
@inside (
		symbols = IKeyword.DISPLAY)
@facets (
		value = { @facet (
				name = IKeyword.DYNAMIC,
				type = IType.BOOL,
				optional = true,
				doc = @doc ("If true, effect options are re-evaluated at every step. When omitted, non-constant expressions are re-evaluated automatically.")),
				@facet (
						name = IKeyword.SHADOWS,
						type = IType.BOOL,
						optional = true,
						doc = @doc ("Enables real-time shadow mapping (with automatic screen-space contact shadows) on OpenGL displays. Defaults to the 'pref_display_opengl4_shadows' preference.")),
				@facet (
						name = IKeyword.AO,
						type = { IType.BOOL, IType.FLOAT },
						optional = true,
						doc = @doc ("Enables screen-space ambient occlusion (SSAO). `true` uses intensity 0.65; a float sets intensity in [0.0, 2.0]. Inactive when `map_order: true`.")),
				@facet (
						name = IKeyword.BLOOM,
						type = { IType.BOOL, IType.FLOAT },
						optional = true,
						doc = @doc ("Enables bloom post-processing for bright and glowing geometry. `true` uses intensity 0.5; a float sets intensity in [0.0, 4.0].")),
				@facet (
						name = IKeyword.OIT,
						type = IType.BOOL,
						optional = true,
						doc = @doc ("Enables weighted blended order-independent transparency (WBOIT). Inactive when `map_order: true`.")),
				@facet (
						name = IKeyword.SPECULAR,
						type = { IType.BOOL, IType.FLOAT },
						optional = true,
						doc = @doc ("Enables specular lighting highlights. `true` uses default intensity 1.0; a float sets intensity in [0.0, 4.0]. Defaults to the 'pref_display_opengl4_specular' preference.")),
				@facet (
						name = IKeyword.OUTLINES,
						type = { IType.BOOL, IType.COLOR },
						optional = true,
						doc = @doc ("Enables adaptive screen-space architectural depth/normal outlines across 3D geometry. `true` uses dark charcoal; an `rgb` value sets a custom outline color. Inactive when `map_order: true`.")),
				@facet (
						name = IKeyword.FOG,
						type = { IType.BOOL, IType.FLOAT, IType.COLOR, IType.PAIR },
						optional = true,
						doc = @doc ("Enables atmospheric depth fog. Accepts `true` (density 0.5 using the display background color), a float density in [0.0, 4.0], an `rgb` fog color, or a `color::density` pair. Inactive when `map_order: true`.")),
				@facet (
						name = IKeyword.TONEMAP,
						type = IType.BOOL,
						optional = true,
						doc = @doc ("Enables ACES filmic HDR tone mapping to preserve color saturation and smooth highlights under bright lighting, specular, or bloom.")),
				@facet (
						name = IKeyword.TOON,
						type = { IType.BOOL, IType.INT },
						optional = true,
						doc = @doc ("Enables cel/toon shading by quantizing diffuse lighting into discrete bands. `true` uses 4 bands; an `int` sets the band count in [2, 12] (`<= 1` disables).")),
				@facet (
						name = IKeyword.RIM,
						type = { IType.BOOL, IType.FLOAT, IType.COLOR, IType.PAIR },
						optional = true,
						doc = @doc ("Enables Fresnel rim highlighting along grazing 3D edges. Accepts `true` (white at intensity 0.45), a float intensity in [0.0, 4.0], an `rgb` tint, or a `color::intensity` pair. Inactive when `map_order: true`.")),
				@facet (
						name = IKeyword.VIGNETTE,
						type = { IType.BOOL, IType.FLOAT },
						optional = true,
						doc = @doc ("Enables subtle viewport corner darkening. `true` uses strength 0.35; a float sets strength in [0.0, 2.0].")) })
@doc (
		value = "`effects` configures display-wide OpenGL visual and shading effects (shadows, ambient occlusion, bloom, order-independent transparency, specular highlights, adaptive outlines, depth fog, HDR tone mapping, toon shading, Fresnel rim highlights, and vignette) for the enclosing `display`.",
		see = { IKeyword.DISPLAY, IKeyword.CAMERA, "light", IKeyword.ROTATION })
@validator (OpenGLSpecificLayerValidator.class)
public class EffectsStatement extends AbstractLayerStatement {

	/** Default dark charcoal outline color used when {@code outlines: true} is specified. */
	private static final IColor DEFAULT_OUTLINE_COLOR = GamaColorFactory.createWithRGBA(30, 34, 42, 220);

	private final IExpression<?> dynamicExpr;
	private final IExpression<?> shadowsExpr;
	private final IExpression<?> aoExpr;
	private final IExpression<?> bloomExpr;
	private final IExpression<?> oitExpr;
	private final IExpression<?> specularExpr;
	private final IExpression<?> outlinesExpr;
	private final IExpression<?> fogExpr;
	private final IExpression<?> tonemapExpr;
	private final IExpression<?> toonExpr;
	private final IExpression<?> rimExpr;
	private final IExpression<?> vignetteExpr;
	private final boolean hasNonConstOption;

	public EffectsStatement(final IDescription desc) throws GamaRuntimeException {
		super(desc);
		dynamicExpr = getFacet(IKeyword.DYNAMIC);
		shadowsExpr = getFacet(IKeyword.SHADOWS);
		aoExpr = getFacet(IKeyword.AO);
		bloomExpr = getFacet(IKeyword.BLOOM);
		oitExpr = getFacet(IKeyword.OIT);
		specularExpr = getFacet(IKeyword.SPECULAR);
		outlinesExpr = getFacet(IKeyword.OUTLINES);
		fogExpr = getFacet(IKeyword.FOG);
		tonemapExpr = getFacet(IKeyword.TONEMAP);
		toonExpr = getFacet(IKeyword.TOON);
		rimExpr = getFacet(IKeyword.RIM);
		vignetteExpr = getFacet(IKeyword.VIGNETTE);
		hasNonConstOption = isNonConst(shadowsExpr) || isNonConst(aoExpr) || isNonConst(bloomExpr)
				|| isNonConst(oitExpr) || isNonConst(specularExpr) || isNonConst(outlinesExpr) || isNonConst(fogExpr)
				|| isNonConst(tonemapExpr) || isNonConst(toonExpr) || isNonConst(rimExpr) || isNonConst(vignetteExpr);
	}

	@Override
	public LayerType getType(final IOutput output) {
		return LayerType.EFFECTS;
	}

	@Override
	protected boolean _init(final IScope scope) {
		return true;
	}

	@Override
	protected boolean _step(final IScope scope) {
		return true;
	}

	/** Returns {@code true} if this statement may update display effects across steps. */
	public boolean hasDynamicOptions() {
		if (dynamicExpr != null) {
			return !dynamicExpr.isConst() || Boolean.TRUE.equals(dynamicExpr.getConstValue());
		}
		return hasNonConstOption;
	}

	/** Applies all declared facets to {@code data} (called at display init and on dynamic refreshes). */
	public void apply(final IScope scope, final IDisplayData data, final boolean initial) {
		if (data == null || scope == null) return;
		if (!initial) {
			if (dynamicExpr != null && !Cast.asBool(scope, dynamicExpr.value(scope))) return;
			if (dynamicExpr == null && !hasNonConstOption) return;
		}
		if (shadowsExpr != null && (initial || !shadowsExpr.isConst() || dynamicExpr != null)) {
			data.setShadows(Cast.asBool(scope, shadowsExpr.value(scope)));
		}
		if (aoExpr != null && (initial || !aoExpr.isConst() || dynamicExpr != null)) {
			data.setAoIntensity(castIntensity(scope, aoExpr, 0.65d, 2d));
		}
		if (bloomExpr != null && (initial || !bloomExpr.isConst() || dynamicExpr != null)) {
			data.setBloomIntensity(castIntensity(scope, bloomExpr, 0.5d, 4d));
		}
		if (oitExpr != null && (initial || !oitExpr.isConst() || dynamicExpr != null)) {
			data.setOit(Cast.asBool(scope, oitExpr.value(scope)));
		}
		if (specularExpr != null && (initial || !specularExpr.isConst() || dynamicExpr != null)) {
			data.setSpecularIntensity(castIntensity(scope, specularExpr, 1.0d, 4.0d));
		}
		if (outlinesExpr != null && (initial || !outlinesExpr.isConst() || dynamicExpr != null)) {
			data.setOutlineColor(castOutlineColor(scope, outlinesExpr));
		}
		if (fogExpr != null && (initial || !fogExpr.isConst() || dynamicExpr != null)) {
			applyColorIntensity(scope, fogExpr, 0.5d, 4d, data::setFogColor, data::setFogDensity);
		}
		if (tonemapExpr != null && (initial || !tonemapExpr.isConst() || dynamicExpr != null)) {
			data.setTonemap(Cast.asBool(scope, tonemapExpr.value(scope)));
		}
		if (toonExpr != null && (initial || !toonExpr.isConst() || dynamicExpr != null)) {
			data.setToonBands(castToonBands(scope, toonExpr));
		}
		if (rimExpr != null && (initial || !rimExpr.isConst() || dynamicExpr != null)) {
			applyColorIntensity(scope, rimExpr, 0.45d, 4d, data::setRimColor, data::setRimIntensity);
		}
		if (vignetteExpr != null && (initial || !vignetteExpr.isConst() || dynamicExpr != null)) {
			data.setVignette(castIntensity(scope, vignetteExpr, 0.35d, 2d));
		}
	}

	/** Returns the raw facet expression for {@code key}, or {@code null} if not declared on this statement. */
	public IExpression<?> getEffectFacetExpr(final String key) {
		return getFacet(key);
	}

	/**
	 * Attempts to find a writable GAML variable controlling an effect toggle (direct boolean/numeric variable,
	 * ternary {@code cond ? val : off}, or {@code color::(cond ? val : off)} pair) and returns an action writing
	 * {@code enabled} to it, or {@code null} if the expression is constant or non-invertible.
	 */
	public static java.util.function.Consumer<IScope> buildToggleWriter(final IExpression<?> expr,
			final boolean enabled, final Number enabledNumericDefault) {
		if (expr == null || expr.isConst()) return null;
		// Unwrap `color::density` pair expressions (used by fog: and rim:).
		if (expr instanceof IOperator op && "::".equals(op.getName()) && op.arg(1) != null) {
			return buildToggleWriter(op.arg(1), enabled, enabledNumericDefault);
		}
		// Unwrap ternary `cond ? enabledExpr : disabledExpr`.
		if (expr instanceof IOperator op && "?".equals(op.getName()) && op.arg(0) instanceof IVarExpression<?> cond
				&& cond.getGamlType() == Types.BOOL && !cond.isNotModifiable()) {
			return scope -> cond.setVal(scope, enabled, false);
		}
		// Direct boolean variable (e.g. shadows: use_shadows).
		if (expr instanceof IVarExpression<?> varExpr && !varExpr.isNotModifiable()) {
			if (varExpr.getGamlType() == Types.BOOL) {
				return scope -> varExpr.setVal(scope, enabled, false);
			}
			if (varExpr.getGamlType() == Types.INT && enabledNumericDefault != null) {
				final int next = enabled ? enabledNumericDefault.intValue() : 0;
				return scope -> varExpr.setVal(scope, next, false);
			}
			if (varExpr.getGamlType() == Types.FLOAT && enabledNumericDefault != null) {
				final double next = enabled ? enabledNumericDefault.doubleValue() : 0d;
				return scope -> varExpr.setVal(scope, next, false);
			}
		}
		return null;
	}

	private static boolean isNonConst(final IExpression<?> expr) {
		return expr != null && !expr.isConst();
	}

	private static double castIntensity(final IScope scope, final IExpression<?> expr, final double trueDefault,
			final double max) {
		final Object value = expr.value(scope);
		if (value instanceof Boolean b) return b ? trueDefault : 0d;
		final double raw = Cast.asFloat(scope, value);
		return Double.isFinite(raw) ? Math.clamp(raw, 0d, max) : 0d;
	}

	private static IColor castOutlineColor(final IScope scope, final IExpression<?> expr) {
		final Object value = expr.value(scope);
		if (value == null) return null;
		if (value instanceof Boolean b) return b ? DEFAULT_OUTLINE_COLOR : null;
		return GamaColorFactory.castToColor(scope, value);
	}

	private static int castToonBands(final IScope scope, final IExpression<?> expr) {
		final Object value = expr.value(scope);
		if (value instanceof Boolean b) return b ? 4 : 0;
		final int raw = Cast.asInt(scope, value);
		return raw <= 1 ? 0 : Math.clamp(raw, 2, 12);
	}

	private static void applyColorIntensity(final IScope scope, final IExpression<?> expr, final double defaultStrength,
			final double maxStrength, final java.util.function.Consumer<IColor> setColor,
			final java.util.function.DoubleConsumer setStrength) {
		final Object value = expr.value(scope);
		if (value == null) {
			setColor.accept(null);
			setStrength.accept(0d);
		} else if (value instanceof Boolean b) {
			setColor.accept(null);
			setStrength.accept(b ? defaultStrength : 0d);
		} else if (value instanceof Number n) {
			final double d = n.doubleValue();
			setColor.accept(null);
			setStrength.accept(Double.isFinite(d) ? Math.clamp(d, 0d, maxStrength) : 0d);
		} else if (value instanceof IPair<?, ?> pair) {
			final IColor c = GamaColorFactory.castToColor(scope, pair.key());
			final double d = Cast.asFloat(scope, pair.value());
			setColor.accept(c);
			setStrength.accept(Double.isFinite(d) ? Math.clamp(d, 0d, maxStrength) : defaultStrength);
		} else {
			final IColor c = GamaColorFactory.castToColor(scope, value);
			setColor.accept(c);
			setStrength.accept(c != null ? defaultStrength : 0d);
		}
	}
}
