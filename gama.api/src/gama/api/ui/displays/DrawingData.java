/*******************************************************************************************************
 *
 * DrawingData.java, in gama.api, is part of the source code of the GAMA modeling and simulation platform (v.2025-03).
 *
 * (c) 2007-2026 UMI 209 UMMISCO IRD/SU & Partners (IRIT, MIAT, ESPACE-DEV, CTU)
 *
 * Visit https://github.com/gama-platform/gama for license information and contacts.
 *
 ********************************************************************************************************/
package gama.api.ui.displays;

import gama.annotations.constants.IKeyword;
import gama.api.exceptions.GamaRuntimeException;
import gama.api.gaml.constants.GamlCoreConstants;
import gama.api.gaml.expressions.IExpression;
import gama.api.gaml.statements.IStatement;
import gama.api.gaml.types.Cast;
import gama.api.gaml.types.IType;
import gama.api.gaml.types.Types;
import gama.api.runtime.scope.IScope;
import gama.api.types.color.GamaColorFactory;
import gama.api.types.color.IColor;
import gama.api.types.font.IFont;
import gama.api.types.geometry.GamaPointFactory;
import gama.api.types.geometry.IPoint;
import gama.api.types.list.GamaListFactory;
import gama.api.types.list.IList;
import gama.api.types.pair.GamaPairFactory;
import gama.api.types.pair.IPair;
import gama.api.ui.layers.IDrawingAttributes;
import gama.api.ui.layers.LayerCoordinates;
import gama.api.utils.AttributeHolder;
import gama.api.utils.geometry.AxisAngle;
import gama.api.utils.geometry.Rotation3D;
import gama.api.utils.prefs.GamaPreferences;

/**
 * Class DrawingData. This class contains a number of attributes to help draw geometries, pictures, files and text.
 * These attributes are supplied either by the draw statement or by the layer
 *
 * @author drogoul
 * @since 28 janv. 2016
 *
 */
@SuppressWarnings ({ "unchecked", "rawtypes" })
public class DrawingData extends AttributeHolder {

	/** The Constant DEFAULT_BORDER_COLOR. */
	static final IColor DEFAULT_BORDER_COLOR = GamaColorFactory.BLACK;

	/** Optional outer halo color and pixel width parsed from the {@code halo:} facet. */
	public record HaloSpec(IColor color, float width) {}

	/** Default halo width in pixels when {@code halo:} specifies only a color. */
	public static final float DEFAULT_HALO_WIDTH_PX = 4f;

	/** The size. */
	public final Attribute<IPoint> size;

	/** The depth. */
	public final Attribute<Double> depth;

	/** The rotation. */
	public final Attribute<AxisAngle> rotation;

	/** The location. */
	public final Attribute<IPoint> location;

	/** The anchor. */
	public final Attribute<IPoint> anchor;

	/** The empty. */
	public final Attribute<Boolean> empty;

	/** The color. */
	public final Attribute<IColor> border, color;

	/** The font. */
	public final Attribute<IFont> font;

	/** The texture. */
	public final Attribute<IList> texture;

	/** The material. */
	// final Attribute<GamaMaterial> material;

	/** The perspective. */
	public final Attribute<Boolean> perspective;

	/** The line width. */
	public final Attribute<Double> lineWidth;

	/** The lighting. */
	public final Attribute<Boolean> lighting;

	/** The precision. */
	public final Attribute<Double> precision;

	/** Optional outer halo specification (OpenGL4). */
	public final Attribute<HaloSpec> halo;

	/** Emissive glow intensity (OpenGL4). */
	public final Attribute<Double> glow;

	/** Whether this drawing casts shadows (OpenGL4). */
	public final Attribute<Boolean> castShadow;

	/** Line stroke style constant (OpenGL4). */
	public final Attribute<Integer> lineStyle;

	/** Line end cap constant (OpenGL4). */
	public final Attribute<Integer> lineCap;

	/** Line corner join constant (OpenGL4). */
	public final Attribute<Integer> lineJoin;

	/** Whether animated assets (GIF, glTF/GLB) advance their animation when drawn. */
	public final Attribute<Boolean> animation;

	/**
	 * Instantiates a new drawing data.
	 *
	 * @param symbol
	 *            the symbol
	 */
	public DrawingData(final IStatement.Draw symbol) {
		super(symbol);
		this.size = createCached(IKeyword.SIZE, this::castSize, null);
		this.lighting = create(IKeyword.LIGHTED, Types.BOOL, true);
		this.depth = create(IKeyword.DEPTH, Types.FLOAT, null);
		this.precision = create("precision", Types.FLOAT, 0.01);
		this.rotation = createCached(IKeyword.ROTATE, this::castRotation, null);
		this.anchor = createCached(IKeyword.ANCHOR, this::castAnchor, GamlCoreConstants.bottom_left);
		this.location = create(IKeyword.AT, Types.POINT, null);
		this.empty = create(IKeyword.WIREFRAME, Types.BOOL, false);
		this.border = createCached(IKeyword.BORDER, this::castBorder, null);
		this.color = createCached(IKeyword.COLOR, this::castColor, null);
		this.font = create(IKeyword.FONT, Types.FONT, GamaPreferences.Displays.DEFAULT_DISPLAY_FONT.getValue());
		this.texture = createCached(IKeyword.TEXTURE, this::castTexture, null);
		// this.material = create(IKeyword.MATERIAL, Types.MATERIAL, null);
		this.perspective = create(IKeyword.PERSPECTIVE, Types.BOOL, true);
		this.lineWidth = create(IKeyword.WIDTH, Types.FLOAT, GamaPreferences.Displays.CORE_LINE_WIDTH.getValue());
		this.halo = createCached(IKeyword.HALO, this::castHalo, null);
		this.glow = create(IKeyword.GLOW, Types.FLOAT, 0d);
		this.castShadow = create(IKeyword.CAST_SHADOW, Types.BOOL, true);
		this.lineStyle = create(IKeyword.LINE_STYLE, Types.INT, GamlCoreConstants.solid);
		this.lineCap = create(IKeyword.LINE_CAP, Types.INT, GamlCoreConstants.round);
		this.lineJoin = create(IKeyword.LINE_JOIN, Types.INT, GamlCoreConstants.round);
		this.animation = create("animation", Types.BOOL, true);
	}

	/** Uses the geometry's lighting default unless the draw statement explicitly supplies lighted:. */
	public boolean getLighting(final boolean defaultValue) {
		return symbol.hasFacet(IKeyword.LIGHTED) ? lighting.get() : defaultValue;
	}

	/**
	 * Cast size.
	 *
	 * @param scope
	 *            the scope
	 * @param exp
	 *            the exp
	 * @return the gama point
	 * @throws GamaRuntimeException
	 *             the gama runtime exception
	 */
	private IPoint castSize(final IScope scope, final IExpression<?> exp) throws GamaRuntimeException {
		if (exp.getGamlType().isNumber()) {
			final double val = Cast.asFloat(scope, exp.value(scope));
			// We do not consider the z ordinate -- see Issue #1539
			return GamaPointFactory.create(val, val, 0);
		}
		return (IPoint) exp.value(scope);
	}

	/**
	 * Cast rotation.
	 *
	 * @param scope
	 *            the scope
	 * @param exp
	 *            the exp
	 * @return the axis angle
	 * @throws GamaRuntimeException
	 *             the gama runtime exception
	 */
	private AxisAngle castRotation(final IScope scope, final IExpression<?> exp) throws GamaRuntimeException {
		if (exp.getGamlType().getGamlType() == Types.PAIR) {
			final IPair currentRotation = GamaPairFactory.castToPair(scope, exp.value(scope), true);
			return new AxisAngle(GamaPointFactory.castToPoint(scope, currentRotation.value()),
					Cast.asFloat(scope, currentRotation.key()));
		}
		return new AxisAngle(Rotation3D.PLUS_K, Cast.asFloat(scope, exp.value(scope)));
	}

	/**
	 * Cast anchor.
	 *
	 * @param scope
	 *            the scope
	 * @param exp
	 *            the exp
	 * @return the gama point
	 * @throws GamaRuntimeException
	 *             the gama runtime exception
	 */
	private IPoint castAnchor(final IScope scope, final IExpression<?> exp) throws GamaRuntimeException {
		final IPoint p = GamaPointFactory.create(GamaPointFactory.castToPoint(scope, exp.value(scope)));
		p.setX(Math.min(1d, Math.max(p.getX(), 0d)));
		p.setY(Math.min(1d, Math.max(p.getY(), 0d)));
		return p;
	}

	/**
	 * Cast texture.
	 *
	 * @param scope
	 *            the scope
	 * @param exp
	 *            the exp
	 * @return the i list
	 * @throws GamaRuntimeException
	 *             the gama runtime exception
	 */
	private IList castTexture(final IScope scope, final IExpression<?> exp) throws GamaRuntimeException {
		if (exp.getGamlType().getGamlType() == Types.LIST)
			return GamaListFactory.castToList(scope, exp.value(scope), Types.STRING, false);
		return GamaListFactory.wrap(Types.NO_TYPE, exp.value(scope));
	}

	/**
	 * Cast color.
	 *
	 * @param scope
	 *            the scope
	 * @param exp
	 *            the exp
	 * @return the gama color
	 */
	private IColor castColor(final IScope scope, final IExpression<?> exp) {
		return switch (exp.getGamlType().id()) {
			case IType.COLOR -> GamaColorFactory.castToColor(scope, exp.value(scope));
			default -> null;
		};
	}

	/**
	 * Cast border.
	 *
	 * @param scope
	 *            the scope
	 * @param exp
	 *            the exp
	 * @return the gama color
	 */
	private IColor castBorder(final IScope scope, final IExpression<?> exp) {
		if (exp.getGamlType() != Types.BOOL) return (IColor) exp.value(scope);
		final boolean hasBorder = Cast.asBool(scope, exp.value(scope));
		if (hasBorder) return DEFAULT_BORDER_COLOR;
		return null;
	}

	private HaloSpec castHalo(final IScope scope, final IExpression<?> exp) {
		final Object value = exp.value(scope);
		if (value == null) return null;
		if (value instanceof IPair<?, ?> pair) {
			final IColor c = GamaColorFactory.castToColor(scope, pair.key());
			if (c == null) return null;
			final double rawWidth = Cast.asFloat(scope, pair.value());
			final float width = Double.isFinite(rawWidth) ? (float) Math.clamp(rawWidth, 0.5d, 32d)
					: DEFAULT_HALO_WIDTH_PX;
			return new HaloSpec(c, width);
		}
		final IColor c = GamaColorFactory.castToColor(scope, value);
		return c == null ? null : new HaloSpec(c, DEFAULT_HALO_WIDTH_PX);
	}

	/** Copies optional OpenGL4 visual-effect and stroke-style attributes onto {@code attributes}. */
	public void applyVisualEffects(final IDrawingAttributes attributes) {
		if (attributes == null) return;
		final HaloSpec spec = halo.get();
		if (spec != null) {
			attributes.setHaloColor(spec.color());
			attributes.setHaloWidth(spec.width());
		}
		final Double rawGlow = glow.get();
		if (rawGlow != null && Double.isFinite(rawGlow) && rawGlow > 0d) {
			attributes.setGlow((float) Math.clamp(rawGlow, 0d, 8d));
		}
		final Boolean casts = castShadow.get();
		if (casts != null) { attributes.setCastShadow(casts); }
		final Integer style = lineStyle.get();
		if (style != null) { attributes.setLineStyle(style); }
		final Integer cap = lineCap.get();
		if (cap != null) { attributes.setLineCap(cap); }
		final Integer join = lineJoin.get();
		if (join != null) { attributes.setLineJoin(join); }
		final Boolean anim = animation.get();
		if (anim != null) { attributes.setAnimationEnabled(anim); }
	}

	private IPoint resolvedLocation, resolvedSize;

	@Override
	public void refresh(final IScope scope) {
		super.refresh(scope);
		resolvedLocation = location.get();
		resolvedSize = size.get();
		final IGraphics graphics = scope.getGraphics();
		if (graphics == null || graphics.getCoordinateSystem() != LayerCoordinates.SCREEN) return;
		if (resolvedLocation != null) {
			resolvedLocation = GamaPointFactory.create(
					LayerCoordinates.screenPosition(resolvedLocation.getX(), graphics.getContentWidth()),
					LayerCoordinates.screenPosition(resolvedLocation.getY(), graphics.getContentHeight()),
					resolvedLocation.getZ());
		}
		if (resolvedSize != null) {
			resolvedSize = GamaPointFactory.create(
					LayerCoordinates.screenLength(resolvedSize.getX(), graphics.getContentWidth()),
					LayerCoordinates.screenLength(resolvedSize.getY(), graphics.getContentHeight()),
					resolvedSize.getZ());
		}
	}

	public IPoint getLocation() { return resolvedLocation; }

	public IPoint getSize() { return resolvedSize; }

	/**
	 * Gets the anchor.
	 *
	 * @return the anchor
	 */
	public IPoint getAnchor() { return anchor.get() == null ? null : anchor.get(); }

}
