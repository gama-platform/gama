/*******************************************************************************************************
 *
 * NativeChartTheme.java, in gama.extension.charts, is part of the source code of the GAMA modeling and simulation
 * platform (v.2025-03).
 *
 * (c) 2007-2026 UMI 209 UMMISCO IRD/SU & Partners (IRIT, MIAT, ESPACE-DEV, CTU)
 *
 * Visit https://github.com/gama-platform/gama for license information and contacts.
 *
 ********************************************************************************************************/
package gama.extension.charts;

import java.awt.Font;

import gama.api.types.color.IColor;
import gama.api.ui.displays.IChartPainter;

/**
 * Color packing, perceptual lightness shading, marker rendering, and oblique 2.5D projection utilities for native GPU
 * charts.
 */
final class NativeChartTheme {

	/** Cabinet-oblique projection angle (35 degrees up-right). */
	static final float OBLIQUE_COS = (float) Math.cos(Math.toRadians(35.0));
	static final float OBLIQUE_SIN = (float) Math.sin(Math.toRadians(35.0));

	/** Sub-layer Z indices (used for deterministic world-space 3D layering). */
	static final int Z_BACKGROUND = 0;
	static final int Z_PLOT_BG = 1;
	static final int Z_FILL_BACK = 2;
	static final int Z_FILL_MID = 3;
	static final int Z_FILL_FRONT = 4;
	static final int Z_MARKER_MESH = 5;

	static final int TRANSPARENT = 0;
	static final int WHITE = IChartPainter.packRgba(255, 255, 255, 255);

	private NativeChartTheme() {}

	static int pack(final IColor color) {
		if (color == null) return 0;
		return IChartPainter.packRgba(color.red(), color.green(), color.blue(), color.alpha());
	}

	static int pack(final IColor color, final int fallbackRgba) {
		return color != null ? pack(color) : fallbackRgba;
	}

	static int alpha(final int rgba) {
		return (rgba >>> 24) & 0xFF;
	}

	static int withAlpha(final int rgba, final int a) {
		return (rgba & 0x00FFFFFF) | (Math.clamp(a, 0, 255) << 24);
	}

	static int multiplyAlpha(final int rgba, final float factor) {
		final int a = Math.clamp(Math.round(((rgba >>> 24) & 0xFF) * factor), 0, 255);
		return (rgba & 0x00FFFFFF) | (a << 24);
	}

	/** Relative perceptual luminance in {@code [0..1]}. */
	static float luminance(final int rgba) {
		final float r = (rgba & 0xFF) / 255f;
		final float g = ((rgba >>> 8) & 0xFF) / 255f;
		final float b = ((rgba >>> 16) & 0xFF) / 255f;
		return 0.2126f * r + 0.7152f * g + 0.0722f * b;
	}

	static boolean isDarkBackground(final int bgRgba) {
		return alpha(bgRgba) >= 32 && luminance(bgRgba) < 0.42f;
	}

	/**
	 * Shifts RGB toward white ({@code delta > 0}) or black ({@code delta < 0}) while preserving alpha.
	 */
	static int adjustLightness(final int rgba, final float delta) {
		int r = rgba & 0xFF;
		int g = (rgba >>> 8) & 0xFF;
		int b = (rgba >>> 16) & 0xFF;
		final int a = (rgba >>> 24) & 0xFF;
		if (delta > 0f) {
			final float t = Math.clamp(delta, 0f, 1f);
			r = Math.round(r + (255 - r) * t);
			g = Math.round(g + (255 - g) * t);
			b = Math.round(b + (255 - b) * t);
		} else if (delta < 0f) {
			final float t = 1f - Math.clamp(-delta, 0f, 1f);
			r = Math.round(r * t);
			g = Math.round(g * t);
			b = Math.round(b * t);
		}
		return IChartPainter.packRgba(Math.clamp(r, 0, 255), Math.clamp(g, 0, 255), Math.clamp(b, 0, 255), a);
	}

	/** Linearly interpolates between two packed RGBA8 colors for {@code t in [0..1]}. */
	static int lerpRgba(final int c0, final int c1, final float t) {
		final float u = Math.clamp(t, 0f, 1f);
		final int r = Math.round((c0 & 0xFF) + u * ((c1 & 0xFF) - (c0 & 0xFF)));
		final int g = Math.round(((c0 >>> 8) & 0xFF) + u * (((c1 >>> 8) & 0xFF) - ((c0 >>> 8) & 0xFF)));
		final int b = Math.round(((c0 >>> 16) & 0xFF) + u * (((c1 >>> 16) & 0xFF) - ((c0 >>> 16) & 0xFF)));
		final int a = Math.round(((c0 >>> 24) & 0xFF) + u * (((c1 >>> 24) & 0xFF) - ((c0 >>> 24) & 0xFF)));
		return IChartPainter.packRgba(r, g, b, a);
	}

	/** 2-stop or 3-stop heatmap LUT evaluation for normalized {@code t in [0..1]}. */
	static int sampleLut(final int minRgba, final int medRgba, final boolean hasMed, final int maxRgba, final float t) {
		final float u = Math.clamp(t, 0f, 1f);
		if (!hasMed) return lerpRgba(minRgba, maxRgba, u);
		return u < 0.5f ? lerpRgba(minRgba, medRgba, u * 2f) : lerpRgba(medRgba, maxRgba, (u - 0.5f) * 2f);
	}

	/** Converts AWT {@link Font} style flags to {@link IChartPainter} style flags. */
	static int toPainterFontStyle(final int awtStyle) {
		return ((awtStyle & Font.BOLD) != 0 ? IChartPainter.FONT_BOLD : 0)
				| ((awtStyle & Font.ITALIC) != 0 ? IChartPainter.FONT_ITALIC : 0);
	}

	/**
	 * Resolves a softened hairline gridline color from {@code tickColor} and {@code bgRgba} so gridlines remain crisp
	 * and legible without visually overpowering series strokes.
	 */
	static int resolveGridColor(final IColor tickColor, final int bgRgba) {
		final boolean darkBg = isDarkBackground(bgRgba);
		if (tickColor == null) {
			return darkBg ? IChartPainter.packRgba(255, 255, 255, 34) : IChartPainter.packRgba(148, 163, 184, 72);
		}
		final int raw = pack(tickColor);
		// Preserve explicit high-contrast user grid colors (e.g. tick_line_color: #white on tinted backgrounds)
		// while softening default mid-gray / black gridlines into subtle modern hairlines.
		final float lum = luminance(raw);
		if (!darkBg && lum < 0.25f) {
			return IChartPainter.packRgba(148, 163, 184, Math.min(alpha(raw), 78));
		}
		return multiplyAlpha(raw, 0.55f);
	}

	/** Resolves a clean axis baseline & tick mark color with slightly stronger presence than interior gridlines. */
	static int resolveAxisLineColor(final IColor axesColor, final int bgRgba) {
		final boolean darkBg = isDarkBackground(bgRgba);
		if (axesColor == null) {
			return darkBg ? IChartPainter.packRgba(203, 213, 225, 190) : IChartPainter.packRgba(100, 116, 139, 195);
		}
		final int raw = pack(axesColor);
		final float lum = luminance(raw);
		// Default CHART_GRID_COLOR (210, 215, 220) is light for gridlines; deepen slightly for crisp axis baselines.
		if (!darkBg && lum > 0.78f && lum < 0.90f) {
			return adjustLightness(raw, -0.24f);
		}
		return raw;
	}

	/** Resolves floating card background (for {@code onchart} legends or callouts) harmonized with {@code bgRgba}. */
	static int resolveCardBackground(final int bgRgba) {
		if (isDarkBackground(bgRgba)) {
			return IChartPainter.packRgba(24, 30, 42, 214);
		}
		if (alpha(bgRgba) > 20) {
			return withAlpha(adjustLightness(bgRgba, 0.35f), 224);
		}
		return IChartPainter.packRgba(255, 255, 255, 224);
	}

	static int resolveCardBorder(final int bgRgba) {
		return isDarkBackground(bgRgba)
				? IChartPainter.packRgba(255, 255, 255, 48)
				: IChartPainter.packRgba(100, 116, 139, 58);
	}

	/**
	 * Emits an oblique 2.5D extruded rectangular prism (front face + top face + right/left lateral face) for
	 * {@code style: 3d} bars. {@code (x, y, w, h)} is the front 2D bar rectangle in top-down pixels.
	 */
	static void emitObliqueBar(final IChartPainter painter, final float x, final float y, final float w, final float h,
			final float depthPx, final int baseRgba) {
		if (w <= 0f || h <= 0f || alpha(baseRgba) == 0) return;
		final float dx = depthPx * OBLIQUE_COS;
		final float dy = -depthPx * OBLIQUE_SIN; // up-right in top-down coordinates
		final int topRgba = adjustLightness(baseRgba, 0.16f);
		final int sideRgba = adjustLightness(baseRgba, -0.20f);

		final float x1 = x + w;
		final float y1 = y + h;

		// Keep all 3 faces strictly in Stage 1 (MeshBatch) so painter's-algorithm occlusion between adjacent 3D
		// bars/cells never leaks Stage-2 polyline strokes across a neighbor's front face.
		painter.addQuad(x1, y, sideRgba, x1 + dx, y + dy, sideRgba, x1 + dx, y1 + dy, sideRgba, x1, y1, sideRgba,
				Z_FILL_MID);
		painter.addQuad(x, y, topRgba, x + dx, y + dy, topRgba, x1 + dx, y + dy, topRgba, x1, y, topRgba, Z_FILL_MID);
		final int frontBottom = adjustLightness(baseRgba, -0.05f);
		painter.fillRectMesh(x, y, w, h, baseRgba, frontBottom, Z_FILL_FRONT);
	}

	/**
	 * Resolves a default marker shape name by cycling distinct modern shapes across series indices when no explicit
	 * {@code marker_shape:} facet was set.
	 */
	static String resolveMarkerShape(final String rawMarkerShape, final int seriesIndex) {
		if (rawMarkerShape != null && !rawMarkerShape.isEmpty() && !"default".equals(rawMarkerShape)) {
			return rawMarkerShape;
		}
		return switch (Math.floorMod(seriesIndex, 6)) {
			case 0 -> ChartDataStatement.MARKER_CIRCLE;
			case 1 -> ChartDataStatement.MARKER_SQUARE;
			case 2 -> ChartDataStatement.MARKER_DIAMOND;
			case 3 -> ChartDataStatement.MARKER_UP_TRIANGLE;
			case 4 -> ChartDataStatement.MARKER_DOWN_TRIANGLE;
			default -> ChartDataStatement.MARKER_HOR_ELLIPSE;
		};
	}

	/**
	 * Draws a single data or legend marker centered at {@code (cx, cy)} with outer radius {@code r} (in logical px).
	 * Supports all 11 GAMA {@code ChartDataStatement.MARKER_*} shapes in both filled and hollow styles.
	 */
	static void drawMarker(final IChartPainter painter, final String shapeName, final float cx, final float cy,
			final float radiusPx, final int colorRgba, final boolean filled, final int bgHaloRgba,
			final float[] polyScratch8) {
		if (radiusPx <= 0.25f || alpha(colorRgba) == 0 || ChartDataStatement.MARKER_EMPTY.equals(shapeName)) return;

		final float r = Math.max(1.2f, radiusPx);
		final float strokeW = filled ? (alpha(bgHaloRgba) > 0 && r >= 2.5f ? 1.1f : 0f) : Math.max(1.3f, r * 0.36f);
		final int fill = filled ? colorRgba : TRANSPARENT;
		final int border = filled ? (strokeW > 0f ? withAlpha(bgHaloRgba, 230) : TRANSPARENT) : colorRgba;

		switch (shapeName == null ? ChartDataStatement.MARKER_CIRCLE : shapeName) {
			case ChartDataStatement.MARKER_SQUARE ->
				painter.drawRectSdf(cx, cy, r * 0.88f, r * 0.88f, Math.min(1.2f, r * 0.25f), fill, strokeW, border);
			case ChartDataStatement.MARKER_HOR_RECTANGLE ->
				painter.drawRectSdf(cx, cy, r * 1.25f, r * 0.58f, Math.min(1.0f, r * 0.2f), fill, strokeW, border);
			case ChartDataStatement.MARKER_VERT_RECTANGLE ->
				painter.drawRectSdf(cx, cy, r * 0.58f, r * 1.25f, Math.min(1.0f, r * 0.2f), fill, strokeW, border);
			case ChartDataStatement.MARKER_HOR_ELLIPSE ->
				painter.drawEllipseSdf(cx, cy, r * 1.28f, r * 0.68f, fill, strokeW, border);
			case ChartDataStatement.MARKER_DIAMOND -> {
				final float d = r * 1.15f;
				if (filled) {
					painter.addQuad(cx, cy - d, colorRgba, cx + d, cy, colorRgba, cx, cy + d, colorRgba, cx - d, cy,
							colorRgba, Z_MARKER_MESH);
				}
				if (!filled || strokeW > 0f) {
					polyScratch8[0] = cx;
					polyScratch8[1] = cy - d;
					polyScratch8[2] = cx + d;
					polyScratch8[3] = cy;
					polyScratch8[4] = cx;
					polyScratch8[5] = cy + d;
					polyScratch8[6] = cx - d;
					polyScratch8[7] = cy;
					painter.drawPolyline(polyScratch8, 4, true, filled ? 1.0f : strokeW, border,
							IChartPainter.LINE_SOLID, true);
				}
			}
			case ChartDataStatement.MARKER_UP_TRIANGLE ->
				drawTriangleMarker(painter, cx, cy - r * 1.1f, cx + r * 1.05f, cy + r * 0.85f, cx - r * 1.05f,
						cy + r * 0.85f, colorRgba, filled, strokeW, border, polyScratch8);
			case ChartDataStatement.MARKER_DOWN_TRIANGLE ->
				drawTriangleMarker(painter, cx, cy + r * 1.1f, cx - r * 1.05f, cy - r * 0.85f, cx + r * 1.05f,
						cy - r * 0.85f, colorRgba, filled, strokeW, border, polyScratch8);
			case ChartDataStatement.MARKER_RIGHT_TRIANGLE ->
				drawTriangleMarker(painter, cx + r * 1.1f, cy, cx - r * 0.85f, cy + r * 1.05f, cx - r * 0.85f,
						cy - r * 1.05f, colorRgba, filled, strokeW, border, polyScratch8);
			case ChartDataStatement.MARKER_LEFT_TRIANGLE ->
				drawTriangleMarker(painter, cx - r * 1.1f, cy, cx + r * 0.85f, cy - r * 1.05f, cx + r * 0.85f,
						cy + r * 1.05f, colorRgba, filled, strokeW, border, polyScratch8);
			default -> painter.drawEllipseSdf(cx, cy, r, r, fill, strokeW, border);
		}
	}

	private static void drawTriangleMarker(final IChartPainter painter, final float x0, final float y0, final float x1,
			final float y1, final float x2, final float y2, final int colorRgba, final boolean filled,
			final float strokeW, final int border, final float[] polyScratch8) {
		if (filled) {
			painter.addTriangle(x0, y0, colorRgba, x1, y1, colorRgba, x2, y2, colorRgba, Z_MARKER_MESH);
		}
		if (!filled || strokeW > 0f) {
			polyScratch8[0] = x0;
			polyScratch8[1] = y0;
			polyScratch8[2] = x1;
			polyScratch8[3] = y1;
			polyScratch8[4] = x2;
			polyScratch8[5] = y2;
			painter.drawPolyline(polyScratch8, 3, true, filled ? 1.0f : strokeW, border, IChartPainter.LINE_SOLID,
					true);
		}
	}
}
