/*******************************************************************************************************
 *
 * IChartPainter.java, in gama.api, is part of the source code of the GAMA modeling and simulation platform (v.2025-03).
 *
 * (c) 2007-2026 UMI 209 UMMISCO IRD/SU & Partners (IRIT, MIAT, ESPACE-DEV, CTU)
 *
 * Visit https://github.com/gama-platform/gama for license information and contacts.
 *
 ********************************************************************************************************/
package gama.api.ui.displays;

/**
 * Hardware-accelerated 2D vector primitive sink for native chart rendering.
 *
 * <p>
 * Coordinates use top-down logical chart pixels {@code [0..width] x [0..height]} with {@code (0, 0)} at the top-left
 * corner of the chart layer. Colors are packed as 32-bit little-endian RGBA8 words ({@code (a << 24) | (b << 16) |
 * (g << 8) | r}, matching {@link #packRgba(int, int, int, int)}) without pre-multiplying layer transparency.
 * </p>
 *
 * <p>
 * Backends render the four primitive families in deterministic back-to-front layer order:
 * </p>
 * <ol>
 * <li>2D vertex-colored triangle meshes ({@link #addTriangle}, {@link #addQuad}, {@link #fillRectMesh})</li>
 * <li>Anti-aliased polylines and segments ({@link #drawLine}, {@link #drawPolyline})</li>
 * <li>Analytic 2D signed-distance-field shapes ({@link #drawRectSdf}, {@link #drawEllipseSdf})</li>
 * <li>Signed-distance-field text ({@link #drawText})</li>
 * </ol>
 */
public interface IChartPainter {

	/** Plain font style bit mask. */
	int FONT_PLAIN = 0;

	/** Bold font style bit flag. */
	int FONT_BOLD = 1;

	/** Italic font style bit flag. */
	int FONT_ITALIC = 2;

	/** Solid stroke style. */
	int LINE_SOLID = 0;

	/** Dashed stroke style. */
	int LINE_DASHED = 1;

	/** Dotted stroke style. */
	int LINE_DOTTED = 2;

	/**
	 * Packs 8-bit RGBA components into a little-endian 32-bit RGBA8 word.
	 */
	static int packRgba(final int r, final int g, final int b, final int a) {
		return (r & 0xFF) | ((g & 0xFF) << 8) | ((b & 0xFF) << 16) | ((a & 0xFF) << 24);
	}

	/**
	 * Begins encoding a chart frame with logical dimensions {@code width x height}.
	 */
	void beginChart(int width, int height);

	/**
	 * Finishes encoding the current chart frame.
	 */
	void endChart();

	/**
	 * Emits a 2D unlit vertex-colored triangle. {@code zLayer} (>= 0) provides monotonic sub-layer depth ordering when
	 * rendered in 3D world space.
	 */
	void addTriangle(float x0, float y0, int rgba0, float x1, float y1, int rgba1, float x2, float y2, int rgba2,
			int zLayer);

	/**
	 * Emits a convex 2D quad {@code (x0,y0) -> (x1,y1) -> (x2,y2) -> (x3,y3)} split into two triangles.
	 */
	default void addQuad(final float x0, final float y0, final int rgba0, final float x1, final float y1,
			final int rgba1, final float x2, final float y2, final int rgba2, final float x3, final float y3,
			final int rgba3, final int zLayer) {
		addTriangle(x0, y0, rgba0, x1, y1, rgba1, x2, y2, rgba2, zLayer);
		addTriangle(x0, y0, rgba0, x2, y2, rgba2, x3, y3, rgba3, zLayer);
	}

	/**
	 * Emits an axis-aligned 2D rectangle filled with a vertical gradient from {@code topRgba} to {@code bottomRgba}.
	 */
	default void fillRectMesh(final float x, final float y, final float w, final float h, final int topRgba,
			final int bottomRgba, final int zLayer) {
		if (w <= 0f || h <= 0f) return;
		addQuad(x, y, topRgba, x + w, y, topRgba, x + w, y + h, bottomRgba, x, y + h, bottomRgba, zLayer);
	}

	/**
	 * Emits a single 2D anti-aliased line segment.
	 */
	void drawLine(float x0, float y0, float x1, float y1, float widthPx, int rgba, int lineStyle, boolean roundCaps);

	/**
	 * Emits a multi-point 2D anti-aliased polyline from interleaved {@code (x, y)} pairs ({@code 2 * pointCount}
	 * floats starting at index 0).
	 */
	void drawPolyline(float[] xyPairs, int pointCount, boolean closed, float widthPx, int rgba, int lineStyle,
			boolean roundCapsAndJoins);

	/**
	 * Emits an analytic 2D SDF rectangle or rounded rectangle centered at {@code (cx, cy)} with half-extents
	 * {@code (halfW, halfH)}. Pass {@code fillRgba = 0} for hollow outlines and {@code borderWidthPx = 0} for unbordered
	 * fills.
	 */
	void drawRectSdf(float cx, float cy, float halfW, float halfH, float cornerRadius, int fillRgba,
			float borderWidthPx, int borderRgba);

	/**
	 * Emits an analytic 2D SDF circle or axis-aligned ellipse centered at {@code (cx, cy)} with radii
	 * {@code (radiusX, radiusY)}.
	 */
	void drawEllipseSdf(float cx, float cy, float radiusX, float radiusY, int fillRgba, float borderWidthPx,
			int borderRgba);

	/**
	 * Emits a crisp SDF text string anchored at {@code (x, y)} where {@code anchorX} in {@code [0..1]} interpolates
	 * left-to-right and {@code anchorY} in {@code [0..1]} interpolates bottom-to-top ({@code 1 = top}, {@code 0.5 =
	 * vertical center}, {@code 0 = bottom}). {@code angleDeg} rotates counter-clockwise in degrees (e.g. {@code 90} or
	 * {@code -90} for vertical axis titles).
	 */
	void drawText(String text, float x, float y, float anchorX, float anchorY, float angleDeg, String fontFamily,
			int fontStyle, float fontSizePt, int rgba);

	/**
	 * Measures the visual ink/advance width of {@code text} in logical chart pixels for layout computation.
	 */
	float measureTextWidth(String text, String fontFamily, int fontStyle, float fontSizePt);

	/**
	 * Measures the nominal line height of the specified font in logical chart pixels.
	 */
	float measureTextHeight(String fontFamily, int fontStyle, float fontSizePt);
}
