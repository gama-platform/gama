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

	/**
	 * Optional interactive 3D sub-viewport painter supported on hardware OpenGL 4 {@code #screen} chart layers. Returns
	 * {@code null} on 2D/CPU backends so {@code style: 3d} charts fall back cleanly to 2.5D cabinet-oblique projection.
	 */
	default ThreeD as3D() { return null; }

	/**
	 * Minimal 3D vector chart SPI operating in normalized chart cube space {@code [-0.5 .. +0.5]^3} (X right, Y depth,
	 * Z up), rendered inside its own depth-tested interactive sub-viewport.
	 */
	interface ThreeD {

		/** Begins an interactive 3D plot sub-viewport at {@code (plotX, plotY, plotW, plotH)} inside the chart layer. */
		void begin3DPlot(float plotX, float plotY, float plotW, float plotH, int bgRgba, int axisRgba, int gridRgba,
				int textRgba, boolean showBox, boolean showGrid, boolean isPie);

		/** Supplies axis titles and normalized {@code [0..1]} tick positions and labels for the 3D {@code AxeBox}. */
		void set3DAxes(String xTitle, float[] xTickPos, String[] xTickLabels, String yTitle, float[] yTickPos,
				String[] yTickLabels, String zTitle, float[] zTickPos, String[] zTickLabels);

		/** Emits one lit 3D triangle with per-vertex outward normals and packed RGBA8 colors. */
		void addTriangle3D(float x0, float y0, float z0, float nx0, float ny0, float nz0, int rgba0, float x1, float y1,
				float z1, float nx1, float ny1, float nz1, int rgba1, float x2, float y2, float z2, float nx2,
				float ny2, float nz2, int rgba2);

		/** Emits one lit 3D quad split into two triangles. */
		default void addQuad3D(final float x0, final float y0, final float z0, final float nx0, final float ny0,
				final float nz0, final int rgba0, final float x1, final float y1, final float z1, final float nx1,
				final float ny1, final float nz1, final int rgba1, final float x2, final float y2, final float z2,
				final float nx2, final float ny2, final float nz2, final int rgba2, final float x3, final float y3,
				final float z3, final float nx3, final float ny3, final float nz3, final int rgba3) {
			addTriangle3D(x0, y0, z0, nx0, ny0, nz0, rgba0, x1, y1, z1, nx1, ny1, nz1, rgba1, x2, y2, z2, nx2, ny2,
					nz2, rgba2);
			addTriangle3D(x0, y0, z0, nx0, ny0, nz0, rgba0, x2, y2, z2, nx2, ny2, nz2, rgba2, x3, y3, z3, nx3, ny3,
					nz3, rgba3);
		}

		/** Emits one unlit 3D line segment (for trajectories, drop-lines, and custom wireframes). */
		void drawLine3D(float x0, float y0, float z0, float x1, float y1, float z1, int rgba);

		/** Emits a lit 6-face axis-aligned 3D rectangular prism spanning {@code [x0..x1] x [y0..y1] x [z0..z1]}. */
		default void addBox3D(final float x0, final float y0, final float z0, final float x1, final float y1,
				final float z1, final int rgba) {
			final float ax0 = Math.min(x0, x1), ax1 = Math.max(x0, x1);
			final float ay0 = Math.min(y0, y1), ay1 = Math.max(y0, y1);
			final float az0 = Math.min(z0, z1), az1 = Math.max(z0, z1);
			// +Z top
			addQuad3D(ax0, ay0, az1, 0, 0, 1, rgba, ax1, ay0, az1, 0, 0, 1, rgba, ax1, ay1, az1, 0, 0, 1, rgba, ax0,
					ay1, az1, 0, 0, 1, rgba);
			// -Z bottom
			addQuad3D(ax0, ay1, az0, 0, 0, -1, rgba, ax1, ay1, az0, 0, 0, -1, rgba, ax1, ay0, az0, 0, 0, -1, rgba, ax0,
					ay0, az0, 0, 0, -1, rgba);
			// -Y front
			addQuad3D(ax0, ay0, az0, 0, -1, 0, rgba, ax1, ay0, az0, 0, -1, 0, rgba, ax1, ay0, az1, 0, -1, 0, rgba, ax0,
					ay0, az1, 0, -1, 0, rgba);
			// +Y back
			addQuad3D(ax1, ay1, az0, 0, 1, 0, rgba, ax0, ay1, az0, 0, 1, 0, rgba, ax0, ay1, az1, 0, 1, 0, rgba, ax1,
					ay1, az1, 0, 1, 0, rgba);
			// +X right
			addQuad3D(ax1, ay0, az0, 1, 0, 0, rgba, ax1, ay1, az0, 1, 0, 0, rgba, ax1, ay1, az1, 1, 0, 0, rgba, ax1,
					ay0, az1, 1, 0, 0, rgba);
			// -X left
			addQuad3D(ax0, ay1, az0, -1, 0, 0, rgba, ax0, ay0, az0, -1, 0, 0, rgba, ax0, ay0, az1, -1, 0, 0, rgba, ax0,
					ay1, az1, -1, 0, 0, rgba);
		}

		/** Emits a smooth lit 3D sphere centered at {@code (cx, cy, cz)} with radius {@code r} (in normalized cube units). */
		default void addSphere3D(final float cx, final float cy, final float cz, final float r, final int rgba) {
			final int stacks = 6;
			final int slices = 10;
			for (int i = 0; i < stacks; i++) {
				final float phi0 = (float) (-Math.PI * 0.5 + Math.PI * i / stacks);
				final float phi1 = (float) (-Math.PI * 0.5 + Math.PI * (i + 1) / stacks);
				final float cp0 = (float) Math.cos(phi0), sp0 = (float) Math.sin(phi0);
				final float cp1 = (float) Math.cos(phi1), sp1 = (float) Math.sin(phi1);
				for (int j = 0; j < slices; j++) {
					final float t0 = (float) (2.0 * Math.PI * j / slices);
					final float t1 = (float) (2.0 * Math.PI * (j + 1) / slices);
					final float ct0 = (float) Math.cos(t0), st0 = (float) Math.sin(t0);
					final float ct1 = (float) Math.cos(t1), st1 = (float) Math.sin(t1);
					final float nx00 = cp0 * ct0, ny00 = cp0 * st0, nz00 = sp0;
					final float nx10 = cp0 * ct1, ny10 = cp0 * st1, nz10 = sp0;
					final float nx11 = cp1 * ct1, ny11 = cp1 * st1, nz11 = sp1;
					final float nx01 = cp1 * ct0, ny01 = cp1 * st0, nz01 = sp1;
					addQuad3D(cx + r * nx00, cy + r * ny00, cz + r * nz00, nx00, ny00, nz00, rgba,
							cx + r * nx10, cy + r * ny10, cz + r * nz10, nx10, ny10, nz10, rgba,
							cx + r * nx11, cy + r * ny11, cz + r * nz11, nx11, ny11, nz11, rgba,
							cx + r * nx01, cy + r * ny01, cz + r * nz01, nx01, ny01, nz01, rgba);
				}
			}
		}

		/** Registers a 3D hover picking target at {@code (x, y, z)} with screen hit radius {@code radiusPx}. */
		void addPickTarget3D(float x, float y, float z, float radiusPx, String label);

		/** Finalizes and attaches the 3D chart scene payload to the active layer packet. */
		void end3DPlot();
	}
}
