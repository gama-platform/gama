/*******************************************************************************************************
 *
 * OverlayStatement.java, in gama.core, is part of the source code of the GAMA modeling and simulation platform
 * (v.2025-03).
 *
 * (c) 2007-2026 UMI 209 UMMISCO IRD/SU & Partners (IRIT, MIAT, ESPACE-DEV, CTU)
 *
 * Visit https://github.com/gama-platform/gama for license information and contacts.
 *
 ********************************************************************************************************/
package gama.core.outputs.layers;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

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
import gama.api.compilation.IInternalFacets;
import gama.api.compilation.descriptions.IDescription;
import gama.api.compilation.descriptions.IStatementDescription;
import gama.api.exceptions.GamaRuntimeException;
import gama.api.gaml.expressions.IExpression;
import gama.api.gaml.types.IType;
import gama.api.runtime.scope.IScope;
import gama.api.types.color.GamaColorFactory;
import gama.api.types.color.AdaptiveColor;
import gama.api.types.color.IColor;
import gama.api.types.geometry.IPoint;
import gama.api.types.list.GamaListFactory;
import gama.api.types.list.IList;
import gama.api.ui.IOutput;
import gama.api.ui.layers.ILayer;
import gama.api.annotations.validator;

/**
 * The Class OverlayStatement.
 */
@symbol (
		name = IKeyword.OVERLAY,
		kind = ISymbolKind.LAYER,
		with_sequence = true,
		concept = { IConcept.DISPLAY })
@inside (
		symbols = IKeyword.DISPLAY)
@doc (
		value = "An overlay defaults to `coordinates: #screen`: view-relative positions below 1 in magnitude and logical pixels from 1. It is unaffected by camera movement. Its contents also default to screen coordinates, where #px is 1, at: and rectangular size: use the overlay as their reference, and geometric lengths are pixels. Omitted size fills the viewport; {1,1} is one pixel by one pixel. Negative positions count from the opposite edge. `referential: #world` fits model-unit contents proportionally into the frame, without clipping. `coordinates: #world` instead creates a camera-attached layer whose contents default to model units. Only #screen and #world are supported; there is no historical hybrid mode. Multiple overlays can be defined per display and are drawn in declaration order on top of world layers; if no explicit `name:` is given, an automatic identifier is built from the overlay's position and size (with a `#2`, `#3`, ... suffix when identical).",
		usages = { @usage (
				value = "An explicit screen HUD: fractional viewport placement, pixel height and local pixel drawings. Multiple overlays can be defined per display:",
				examples = {
						@example (
								value = "overlay coordinates: #screen position: {0.02, 0.02} size: {0.96, 80} background: #white {",
								isExecutable = false),
						@example (
								value = "    draw \"Cycle: \" + cycle at: {12, 26} color: #black font: font(\"Helvetica\", 14);",
								isExecutable = false),
						@example (
								value = "    draw circle(6) at: {12, 54} color: #red;",
								isExecutable = false),
						@example (
								value = "}",
								isExecutable = false) }),
				@usage (
						value = "A fixed screen mini-map containing model-unit drawings. Agent locations remain world coordinates; the overlay fits the environment uniformly into its frame:",
						examples = {
								@example (
										value = "overlay coordinates: #screen referential: #world position: {-216, 16} size: {200, 150} {",
										isExecutable = false),
								@example (
										value = "    draw world.shape color: #lightgray;",
										isExecutable = false),
								@example (
										value = "}",
										isExecutable = false) }),
				@usage (
				value = "The default screen mode also accepts #px, whose value is 1 in this context:",
				examples = {
							@example (
									value = "overlay position: {10#px, 10#px} size: {200#px, 100#px} background: #white border: #black rounded: true {",
									isExecutable = false),
							@example (
									value = "    draw \"Cycle: \" + cycle at: {20#px, 30#px} color: #black font: font(\"Helvetica\", 14, #bold);",
									isExecutable = false),
							@example (
									value = "    draw square(10#px) at: {20#px, 60#px} color: #red;",
									isExecutable = false),
							@example (
									value = "}",
									isExecutable = false) }),
				@usage (
						value = "Default screen placements: a semi-transparent box in the lower-right corner, or a band covering the bottom of the view:",
						examples = {
							@example (
									value = "overlay position: {-160#px, -60#px} size: {150#px, 50#px} background: #gray transparency: 0.5 { ... } // bottom-right corner",
									isExecutable = false),
							@example (
									value = "overlay position: {0, 0.9} size: {#display_width, 0.1} { ... } // band covering the bottom 10% of the view",
									isExecutable = false) }) })
@facets (
		value = { @facet (
				name = IKeyword.NAME,
				type = IType.LABEL,
				optional = true,
				doc = @doc ("Optional human-readable identifier of the overlay. When omitted, an automatic identifier is built from its position and size.")),
				@facet (
				name = LayerData.COORDINATES, type = IType.STRING,
				optional = true, doc = @doc (LayerData.COORDINATES_DOC)),
				@facet (
						name = LayerData.REFERENTIAL, type = IType.STRING,
						optional = true, doc = @doc (LayerData.REFERENTIAL_DOC)),
				@facet (
				name = IKeyword.ROUNDED,
				type = IType.BOOL,
				optional = true,
				doc = @doc ("Whether or not the rectangular shape of the overlay should be rounded. True by default")),
				@facet (
						name = IKeyword.BORDER,
						type = IType.COLOR,
						optional = true,
						doc = @doc ("Color to apply to the border of the rectangular shape of the overlay. Nil by default")),
				@facet (
						name = IKeyword.POSITION,
						type = IType.POINT,
						optional = true,
						doc = @doc (LayerData.POSITION_DOC)),
				@facet (
						name = IKeyword.SIZE,
						type = IType.POINT,
						optional = true,
						doc = @doc (LayerData.SIZE_DOC + " Screen overlays default to pixel contents; world contents are fitted proportionally into the frame. No implicit clipping is applied.")),
				@facet (
						name = IKeyword.TRANSPARENCY,
						type = IType.FLOAT,
						optional = true,
						doc = @doc ("the transparency rate of the overlay (between 0 -- opaque and 1 -- fully transparent) when it is displayed inside the view. The bottom overlay will remain at 0.75")),
				@facet (
						name = IKeyword.VISIBLE,
						type = IType.BOOL,
						optional = true,
						doc = @doc ("Defines whether this layer is visible or not")),
				@facet (
						name = LayerData.FIXED,
						type = IType.BOOL,
						optional = true,
						doc = @doc (LayerData.FIXED_DOC)),
				@facet (
						name = IKeyword.BACKGROUND,
						type = IType.COLOR,
						optional = true,
						doc = @doc ("The background color of the overlay displayed inside the view. Its alpha is preserved and combined with the layer transparency. Nil by default, so only its contents are drawn (the bottom overlay remains black).")),
				@facet (
						name = IKeyword.CAMERA,
						type = IType.STRING,
						optional = true,
						doc = @doc ("Optional name of a camera (defined with `camera` or a preset such as `#from_above`) to render as a live 3D picture-in-picture inset inside this screen overlay on OpenGL4 displays. Any overlay drawings or UI controls (`draw`, `ui_button`, ...) render crisply on top of the live camera feed.")),
				@facet (
						name = IKeyword.COLOR,
						type = { IType.LIST, IType.COLOR },
						of = IType.COLOR,
						optional = true,
						doc = @doc ("the color(s) used to display the expressions given in the 'left', 'center' and 'right' facets")) },
		omissible = IKeyword.NAME)
@validator (OverlayStatement.OverlayValidator.class)
public class OverlayStatement extends GraphicLayerStatement {

	/**
	 * Validates overlay coordinates and assigns a deterministic automatic identifier based on position and size when no
	 * explicit {@code name:} facet is provided.
	 */
	public static class OverlayValidator extends AbstractLayerStatement.CoordinatesValidator {

		@Override
		public void validate(final IStatementDescription description) {
			super.validate(description);
			if (description.hasFacet(IKeyword.CAMERA)) {
				final IExpression<?> coords = description.getFacetExpr(LayerData.COORDINATES);
				if (coords != null && coords.isConst() && "world".equals(String.valueOf(coords.getConstValue()))) {
					description.error("camera: picture-in-picture requires a screen overlay (coordinates: #screen).");
				}
			}
			final String existing = description.getLitteral(IKeyword.NAME);
			if (existing != null && !existing.isBlank() && !existing.startsWith(IInternalFacets.INTERNAL)) return;
			final String baseId = computeAutomaticId(description);
			final Set<String> used = new HashSet<>();
			final IDescription enclosing = description.getEnclosingDescription();
			if (enclosing != null) {
				enclosing.visitOwnChildren(child -> {
					if (child == description) return false;
					if (IKeyword.OVERLAY.equals(child.getKeyword())) {
						final String siblingName = child.getLitteral(IKeyword.NAME);
						if (siblingName != null && !siblingName.isBlank()) { used.add(siblingName); }
					}
					return true;
				});
			}
			description.setName(uniqueId(baseId, used));
		}

	}

	/**
	 * Builds a human-readable automatic identifier from an overlay's {@code position:} and {@code size:} facets.
	 */
	public static String computeAutomaticId(final IDescription description) {
		final String pos = formatPointFacet(description.getFacetExpr(IKeyword.POSITION), "{0, 0}");
		final String size = formatPointFacet(description.getFacetExpr(IKeyword.SIZE), "full");
		return pos + " (" + size + ")";
	}

	/**
	 * Returns {@code baseId} if unused in {@code used}, otherwise appends {@code " #2"}, {@code " #3"}, etc.
	 */
	public static String uniqueId(final String baseId, final Set<String> used) {
		if (!used.contains(baseId)) return baseId;
		int index = 2;
		String candidate = baseId + " #" + index;
		while (used.contains(candidate)) {
			index++;
			candidate = baseId + " #" + index;
		}
		return candidate;
	}

	private static String formatPointFacet(final IExpression<?> expr, final String fallback) {
		if (expr == null) return fallback;
		if (expr.isConst() && expr.getConstValue() instanceof IPoint p) {
			final String x = formatCoordinate(p.getX());
			final String y = formatCoordinate(p.getY());
			return p.getZ() == 0d ? "{" + x + ", " + y + "}"
					: "{" + x + ", " + y + ", " + formatCoordinate(p.getZ()) + "}";
		}
		final String serialized = expr.serializeToGaml(false);
		return serialized == null || serialized.isBlank() ? fallback : serialized;
	}

	private static String formatCoordinate(final double v) {
		if (Double.isFinite(v) && v == Math.rint(v) && Math.abs(v) < 1e15) return Long.toString((long) v);
		return Double.toString(v);
	}

	/** The color. */
	final IExpression<?> color;

	/** The center value. */
	String leftValue, rightValue, centerValue;

	/** The constant colors. */
	List<int[]> constantColors;

	private final boolean mayUseAdaptiveText;

	/** Omitted foregrounds default to adaptive; dynamic expressions can request it on any redraw. */
	public boolean mayUseAdaptiveText() { return mayUseAdaptiveText; }

	/**
	 * Instantiates a new overlay statement.
	 *
	 * @param desc
	 *            the desc
	 * @throws GamaRuntimeException
	 *             the gama runtime exception
	 */
	public OverlayStatement(final IDescription desc) throws GamaRuntimeException {
		super(desc);
		color = getFacet(IKeyword.COLOR);
		final boolean[] adaptive = { false };
		desc.visitOwnChildrenRecursively(child -> {
			if (!child.getKeyword().startsWith("ui_")) return true;
			final IExpression<?> foreground = child.getFacetExpr(IKeyword.COLOR);
			adaptive[0] |= foreground == null || !foreground.isConst()
					|| foreground.getConstValue() == AdaptiveColor.INSTANCE;
			return true;
		});
		mayUseAdaptiveText = adaptive[0];

		if (color != null && color.isConst()) { constantColors = computeColors(null); }
	}

	/**
	 * Compute colors.
	 *
	 * @param scope
	 *            the scope
	 * @return the list
	 */
	private List<int[]> computeColors(final IScope scope) {
		if (constantColors != null) return constantColors;
		if (color == null) return null;
		if (color.getGamlType().id() != IType.LIST) {
			final int[] rgb = computeColor(scope, color.value(scope));
			return Arrays.asList(rgb, rgb, rgb);
		}
		final IList<?> list = GamaListFactory.castToList(scope, color.value(scope));
		final List<int[]> result = new ArrayList<>();
		int i = 0;
		for (final Object o : list) {
			final int[] rgb = computeColor(scope, o);
			result.add(rgb);
			if (++i > 2) { break; }
		}
		return result;
	}

	/**
	 * Compute color.
	 *
	 * @param scope
	 *            the scope
	 * @param color
	 *            the color
	 * @return the int[]
	 */
	private static int[] computeColor(final IScope scope, final Object color) {
		final IColor c = GamaColorFactory.castToColor(scope, color);
		return new int[] { c.red(), c.green(), c.blue() };
	}

	@Override
	public LayerType getType(final IOutput output) {
		return LayerType.OVERLAY;
	}

	@Override
	public ILayer createLayer(final IOutput.Display output) {
		return new OverlayLayer(this);
	}

	@Override
	public boolean isToCreate() { return !aspect.isEmpty(); }

}
