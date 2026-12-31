/*******************************************************************************************************
 *
 * TextEncoder.java, in gama.ui.display.opengl4, is part of the source code of the GAMA modeling and simulation
 * platform (v.2025-03).
 *
 * (c) 2007-2026 UMI 209 UMMISCO IRD/SU & Partners (IRIT, MIAT, ESPACE-DEV, CTU)
 *
 * Visit https://github.com/gama-platform/gama for license information and contacts.
 *
 ********************************************************************************************************/
package gama.ui.display.opengl4.producer;

import java.awt.Font;
import java.awt.font.FontRenderContext;
import java.util.HashMap;
import java.util.Map;

import gama.api.types.color.AdaptiveColor;
import gama.api.types.color.IColor;
import gama.api.types.font.IFont;
import gama.api.types.geometry.IPoint;
import gama.api.ui.layers.IDrawingAttributes;
import gama.api.ui.layers.LayerCoordinates;
import gama.api.utils.geometry.AxisAngle;
import gama.gaml.statements.draw.TextDrawingAttributes;
import gama.ui.display.opengl4.gpu.VertexLayouts;
import gama.ui.display.opengl4.protocol.LayerPacket;

/**
 * Pure-data encoder transforming GAMA text drawing requests into immutable {@link LayerPacket.TextCommand} entries.
 *
 * <p>
 * Splits multi-line strings on {@code \n} / {@code \r\n} into individual line commands offset vertically by line height
 * and anchor alignment (matching {@code StringObject.realizeLines} conventions), extracts {@link LayerPacket.FontSpec}
 * metadata, detects {@code #adaptive} text, and preserves object-only alpha (never baking
 * {@link GL4Graphics#getCurrentLayerAlpha()}).
 * </p>
 *
 * <p>
 * Zero OpenGL, JOGL, SWT, or legacy {@code gama.ui.display.opengl.*} dependencies exist in this class.
 * </p>
 */
public final class TextEncoder implements GL4Graphics.TextEncoder {

	private static final int WHITE_RGBA = VertexLayouts.packRgba8(255, 255, 255, 255);
	private static final String DEFAULT_FAMILY = "Default";
	private static final LayerPacket.FontSpec DEFAULT_FONT = new LayerPacket.FontSpec(DEFAULT_FAMILY, 0, 12f);
	private static final FontRenderContext LINE_FRC = new FontRenderContext(null, true, true);
	private static final int MAX_LINE_HEIGHT_CACHE = 256;

	private final Map<LayerPacket.FontSpec, Float> lineHeightCache = new HashMap<>();

	@Override
	public void encode(final GL4Graphics graphics, final LayerBuilder builder, final String text,
			final IDrawingAttributes attributes, final int pickId) {
		if (builder == null || text == null || text.isEmpty() || attributes == null) return;

		final IColor rawColor = attributes.getColor();
		final boolean adaptive = (attributes instanceof TextDrawingAttributes tda && tda.isAdaptiveDraw())
				|| rawColor == AdaptiveColor.INSTANCE;
		final int rgba = resolveTextColor(rawColor, adaptive);
		final IColor rawBorder = attributes.getBorder();
		final int borderRgba = rawBorder != null && rawBorder != AdaptiveColor.INSTANCE
				? GL4Graphics.packColor(rawBorder, 1d) : 0;
		final int haloRgba = GeometryEncoder.packHaloRgba(attributes);
		final float haloWidthPx = haloRgba != 0 ? GeometryEncoder.resolveHaloWidth(attributes) : 0f;
		final boolean wireframe = attributes.isEmpty();

		// Skip completely invisible text unless it carries adaptive contrast, a border stroke, or wireframe outline.
		if (!adaptive && rgba == 0 && borderRgba == 0 && !wireframe) return;

		final LayerPacket.FontSpec fontSpec = extractFontSpec(attributes.getFont());
		final boolean screenSpace = graphics != null
				&& (graphics.isInOverlay() || graphics.getCoordinateSystem() == LayerCoordinates.SCREEN);

		final IPoint loc = attributes.getLocation();
		final float baseX = loc != null ? (float) loc.getX() : 0f;
		// Screen layers use top-down logical pixels; world layers use OpenGL Y-negated Z-up coordinates.
		final float baseY = loc != null ? (float) (screenSpace ? loc.getY() : -loc.getY()) : 0f;
		final float baseZ = loc != null ? (float) loc.getZ() : 0f;

		final IPoint anchor = attributes.getAnchor();
		final float anchorX = anchor != null ? (float) anchor.getX() : 0f;
		final float anchorY = anchor != null ? (float) anchor.getY() : 0f;

		final AxisAngle rot = attributes.getRotation();
		final float rx = rot != null ? (float) rot.getX() : 0f;
		final float ry = rot != null ? (float) (screenSpace ? rot.getY() : -rot.getY()) : 0f;
		final float rz = rot != null ? (float) rot.getZ() : 1f;
		final float angleDeg = rot != null ? (float) (screenSpace ? rot.getAngle() : -rot.getAngle()) : 0f;

		final float depth = attributes.getDepth() != null ? attributes.getDepth().floatValue() : 0f;
		final boolean perspective = !screenSpace && attributes.isPerspective();

		// Fast path for single-line labels avoids regex splitting and AWT FontMetrics lookups.
		if (text.indexOf('\n') < 0 && text.indexOf('\r') < 0) {
			builder.addText(new LayerPacket.TextCommand(text, baseX, baseY, baseZ, anchorX, anchorY, angleDeg, rx, ry,
					rz, fontSpec, rgba, haloRgba, haloWidthPx, depth, perspective, adaptive, wireframe, borderRgba,
					pickId));
			return;
		}

		final String[] lines = text.split("\\r?\\n", -1);
		if (lines.length == 1) {
			if (!lines[0].isEmpty()) {
				builder.addText(new LayerPacket.TextCommand(lines[0], baseX, baseY, baseZ, anchorX, anchorY, angleDeg,
						rx, ry, rz, fontSpec, rgba, haloRgba, haloWidthPx, depth, perspective, adaptive, wireframe,
						borderRgba, pickId));
			}
			return;
		}

		final float lineHeightPx = getLineHeightPx(fontSpec, attributes.getFont());
		final double ppmu = screenSpace || graphics == null ? 1d
				: Math.max(1e-6d, graphics.getAbsoluteRatioBetweenPixelsAndModelsUnits());
		final float lineStep = (float) (lineHeightPx / ppmu);
		// Shift the multi-line block so anchorY=1 aligns line 0's top, 0.5 centers the block, and 0 aligns the bottom.
		final float anchorBlockBias = (lines.length - 1) * (1f - anchorY);

		for (int i = 0; i < lines.length; i++) {
			final String line = lines[i];
			if (line.isEmpty()) continue;
			final float downOffset = (i - anchorBlockBias) * lineStep;
			final float lineY = screenSpace ? baseY + downOffset : baseY - downOffset;
			builder.addText(new LayerPacket.TextCommand(line, baseX, lineY, baseZ, anchorX, anchorY, angleDeg, rx, ry,
					rz, fontSpec, rgba, haloRgba, haloWidthPx, depth, perspective, adaptive, wireframe, borderRgba,
					pickId));
		}
	}

	/**
	 * Fast helper for grid/field cell value labels ({@code text: true} in {@code FieldEncoder}).
	 *
	 * <p>
	 * Positions {@code (wx, wy, wz)} must already be in OpenGL Y-negated world coordinates ({@code (x, -y, z)}),
	 * matching all other {@link LayerBuilder} primitive methods.
	 * </p>
	 *
	 * @param builder
	 *            active layer builder
	 * @param text
	 *            label string (empty or {@code null} strings are skipped)
	 * @param wx
	 *            world X in GL coordinates
	 * @param wy
	 *            world Y in GL Y-negated coordinates
	 * @param wz
	 *            world Z in GL coordinates
	 * @param fontSizePt
	 *            font size in points
	 * @param rgba
	 *            packed little-endian RGBA8 object-only color
	 * @param pickId
	 *            local pick ID (or {@code 0})
	 */
	public void encodeCellLabel(final LayerBuilder builder, final String text, final float wx, final float wy,
			final float wz, final float fontSizePt, final int rgba, final int pickId) {
		if (builder == null || text == null || text.isEmpty() || rgba == 0) return;
		final float clampedSize = Math.max(1f, Float.isFinite(fontSizePt) ? fontSizePt : 12f);
		final LayerPacket.FontSpec fontSpec = clampedSize == 12f ? DEFAULT_FONT
				: new LayerPacket.FontSpec(DEFAULT_FAMILY, 0, clampedSize);
		builder.addText(new LayerPacket.TextCommand(text, wx, wy, wz, 0.5f, 0.5f, 0f, 0f, 0f, 1f, fontSpec, rgba, 0,
				0f, 0f, true, false, false, 0, pickId));
	}

	private static int resolveTextColor(final IColor rawColor, final boolean adaptive) {
		if (rawColor == AdaptiveColor.INSTANCE) {
			return WHITE_RGBA;
		}
		final int packed = GL4Graphics.packColor(rawColor, 1d);
		return packed == 0 && adaptive ? WHITE_RGBA : packed;
	}

	private static LayerPacket.FontSpec extractFontSpec(final IFont font) {
		if (font == null) return DEFAULT_FONT;
		final String name = font.getName();
		final String family = name != null && !name.isBlank() ? name : DEFAULT_FAMILY;
		final int awtStyle = font.getStyle();
		final int styleFlags = ((awtStyle & Font.BOLD) != 0 ? LayerPacket.FontSpec.STYLE_BOLD : 0)
				| ((awtStyle & Font.ITALIC) != 0 ? LayerPacket.FontSpec.STYLE_ITALIC : 0);
		final float sizePt = Math.max(1f, font.getSize());
		if (DEFAULT_FAMILY.equals(family) && styleFlags == 0 && sizePt == 12f) {
			return DEFAULT_FONT;
		}
		return new LayerPacket.FontSpec(family, styleFlags, sizePt);
	}

	private float getLineHeightPx(final LayerPacket.FontSpec spec, final IFont gamaFont) {
		final Float cached = lineHeightCache.get(spec);
		if (cached != null) return cached;

		Font awtFont = gamaFont != null ? gamaFont.getAwtFont() : null;
		if (awtFont == null) {
			final int awtStyle = ((spec.styleFlags() & LayerPacket.FontSpec.STYLE_BOLD) != 0 ? Font.BOLD : 0)
					| ((spec.styleFlags() & LayerPacket.FontSpec.STYLE_ITALIC) != 0 ? Font.ITALIC : 0);
			awtFont = new Font(Font.SANS_SERIF, awtStyle, Math.max(1, Math.round(spec.sizePt())))
					.deriveFont(spec.sizePt());
		}
		final float height = Math.max(1f, awtFont.getLineMetrics("Ag", LINE_FRC).getHeight());
		if (lineHeightCache.size() >= MAX_LINE_HEIGHT_CACHE) {
			lineHeightCache.clear();
		}
		lineHeightCache.put(spec, height);
		return height;
	}
}
