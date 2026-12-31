/*******************************************************************************************************
 *
 * FieldEncoder.java, in gama.ui.display.opengl4, is part of the source code of the GAMA modeling and simulation
 * platform (v.2025-03).
 *
 * (c) 2007-2026 UMI 209 UMMISCO IRD/SU & Partners (IRIT, MIAT, ESPACE-DEV, CTU)
 *
 * Visit https://github.com/gama-platform/gama for license information and contacts.
 *
 ********************************************************************************************************/
package gama.ui.display.opengl4.producer;

import java.util.Locale;

import gama.api.types.color.IColor;
import gama.api.types.geometry.IPoint;
import gama.api.types.matrix.IField;
import gama.api.ui.layers.IDrawingAttributes;
import gama.api.ui.layers.IMeshColorProvider;
import gama.api.ui.layers.IMeshSmoothProvider;
import gama.api.utils.prefs.GamaPreferences;
import gama.core.outputs.layers.MeshLayerData;
import gama.gaml.statements.draw.MeshSampling;
import gama.ui.display.opengl4.gpu.VertexLayouts;
import gama.ui.display.opengl4.protocol.LayerPacket;

/**
 * Pure-data height-field encoder that compacts GAMA {@link IField} grids into {@link LayerPacket.FieldData} payloads
 * ({@code R32F}-ready elevations with {@code Float.NaN} holes and optional packed {@code RGBA8} cell colors) without
 * allocating CPU vertex, normal, or index buffers.
 *
 * <p>
 * Zero OpenGL, JOGL, SWT, or legacy {@code gama.ui.display.opengl.*} dependencies exist in this class.
 * </p>
 */
public final class FieldEncoder implements GL4Graphics.FieldEncoder {

	private static final int BLACK_RGBA = VertexLayouts.packRgba8(0, 0, 0, 255);
	private static final float CELL_LABEL_FONT_PT = 10f;

	private final TextEncoder fallbackTextEncoder = new TextEncoder();
	private final double[] rgbScratch = new double[4];

	@Override
	public void encode(final GL4Graphics graphics, final LayerBuilder builder, final IField field,
			final IDrawingAttributes attributes, final int pickId) {
		if (builder == null || field == null || attributes == null) return;

		final IPoint dim = attributes.getXYDimension();
		int sourceCols = dim != null ? (int) dim.getX() : 0;
		int sourceRows = dim != null ? (int) dim.getY() : 0;
		if (sourceCols <= 0 || sourceRows <= 0) {
			sourceCols = field.getCols(null);
			sourceRows = field.getRows(null);
		}
		if (sourceCols <= 0 || sourceRows <= 0) return;

		final double[] rawMatrix = field.getMatrix();
		final long sourceCells = (long) sourceCols * sourceRows;
		if (rawMatrix == null || rawMatrix.length < sourceCells) return;

		double noData = attributes.getNoDataValue();
		if (noData == IField.NO_NO_DATA) {
			noData = field.getNoData(null);
		}

		final int maxCells = GamaPreferences.Displays.OPENGL_MESH_MAX_CELLS.getValue();
		final int step = MeshSampling.stepFor(sourceCols, sourceRows, maxCells);
		final int cols = MeshSampling.sampledSize(sourceCols, step);
		final int rows = MeshSampling.sampledSize(sourceRows, step);
		if (cols <= 0 || rows <= 0) return;

		final long totalCells = (long) cols * rows;
		if (totalCells > Integer.MAX_VALUE) return;
		final int cellCount = (int) totalCells;

		final double[] source = step > 1 ? MeshSampling.downsample(rawMatrix, sourceCols, sourceRows, step, noData)
				: rawMatrix;
		final IMeshSmoothProvider smoother = attributes.getSmoothProvider();
		final double[] data = smoother != null ? smoother.smooth(cols, rows, source, noData, attributes.getSmooth())
				: source;
		if (data == null || data.length < cellCount) return;

		final Double rawAbove = attributes.getAbove();
		final double aboveDouble = rawAbove != null ? rawAbove.doubleValue() : MeshLayerData.ABOVE;
		final boolean hasAbove = aboveDouble != MeshLayerData.ABOVE && Double.isFinite(aboveDouble);
		final float above = hasAbove ? (float) aboveDouble : Float.NEGATIVE_INFINITY;

		final boolean hasNoData = noData != IField.NO_NO_DATA;
		final float[] heights = new float[cellCount];
		double min = Double.POSITIVE_INFINITY;
		double max = Double.NEGATIVE_INFINITY;
		for (int i = 0; i < cellCount; i++) {
			final double v = data[i];
			// Normalize no_data and non-finite entries to NaN so GLSL detects holes via isnan(h) without magic values.
			if ((hasNoData && v == noData) || !Double.isFinite(v)) {
				heights[i] = Float.NaN;
			} else {
				heights[i] = (float) v;
				if (v < min) min = v;
				if (v > max) max = v;
			}
		}

		final boolean grayscale = attributes.isGrayscaled();
		final boolean wireframe = attributes.isEmpty();
		final boolean triangulated = attributes.isTriangulated();
		final boolean lit = attributes.isLighting();
		final int textureAssetId = !grayscale && !wireframe && graphics != null
				? graphics.resolveAttributeTexture(attributes, false) : 0;
		final IColor borderColor = attributes.getBorder();
		final int borderRgba = borderColor != null ? GL4Graphics.packColor(borderColor, 1d) : 0;
		final IMeshColorProvider colorProvider = attributes.getColorProvider();

		final int[] colorsRgba = evaluateCellColors(cols, rows, sourceCols, sourceRows, step, heights, min, max,
				grayscale, wireframe, borderRgba, textureAssetId, colorProvider);

		final float worldWidth = graphics != null ? (float) graphics.getEnvWidth() : cols;
		final float worldHeight = graphics != null ? (float) graphics.getEnvHeight() : rows;
		final float zScale = attributes.getScale() != null ? attributes.getScale().floatValue() : 1f;

		final double rawIsolines = attributes.getIsolines();
		final float isolineStep;
		if (!Double.isFinite(rawIsolines) || rawIsolines == 0d) {
			isolineStep = 0f;
		} else if (rawIsolines < 0d) {
			// Negative sentinel from isolines: true requests ~10 automatic contour intervals without overflow.
			final float autoStep = max > min ? (float) (max / 10d - min / 10d) : 0f;
			isolineStep = Float.isFinite(autoStep) && autoStep > 0f ? autoStep : 0f;
		} else {
			final float explicitStep = (float) rawIsolines;
			isolineStep = Float.isFinite(explicitStep) && explicitStep > 0f ? explicitStep : 0f;
		}

		// Field heights already encode no_data as Float.NaN.
		builder.addField(new LayerPacket.FieldData(cols, rows, worldWidth, worldHeight, zScale, Float.NaN, above,
				triangulated, wireframe, lit, borderRgba, isolineStep, heights, colorsRgba, textureAssetId, pickId));

		if (attributes.isWithText() && worldWidth > 0f && worldHeight > 0f) {
			emitCellLabels(graphics, builder, cols, rows, worldWidth, worldHeight, zScale, hasAbove, above, heights,
					pickId);
		}
	}

	private int[] evaluateCellColors(final int cols, final int rows, final int sourceCols, final int sourceRows,
			final int step, final float[] heights, final double min, final double max, final boolean grayscale,
			final boolean wireframe, final int borderRgba, final int textureAssetId,
			final IMeshColorProvider colorProvider) {
		if (wireframe) {
			// Match MeshDrawer.useFillForLines: wireframe with explicit border color needs no per-cell color texture.
			if (borderRgba != 0 || colorProvider == null) return null;
		} else if (!grayscale && colorProvider == null) {
			return null;
		}

		final int cellCount = cols * rows;
		final int[] out = new int[cellCount];
		final boolean forceWhiteRgb = !wireframe && textureAssetId > 0 && !grayscale;
		final double range = max > min ? max - min : 0d;

		for (int j = 0; j < rows; j++) {
			final int rowOff = j * cols;
			final int srcY = Math.min(j * step, sourceRows - 1) * sourceCols;
			for (int i = 0; i < cols; i++) {
				final int idx = rowOff + i;
				final float h = heights[idx];
				if (Float.isNaN(h)) {
					out[idx] = 0;
					continue;
				}
				if (grayscale && !wireframe) {
					final double ratio = range > 0d ? (h - min) / range : 0.5d;
					final int v = Math.clamp((int) Math.round(ratio * 255d), 0, 255);
					out[idx] = VertexLayouts.packRgba8(v, v, v, 255);
				} else {
					final int srcIdx = srcY + Math.min(i * step, sourceCols - 1);
					rgbScratch[0] = 1d;
					rgbScratch[1] = 1d;
					rgbScratch[2] = 1d;
					rgbScratch[3] = 1d;
					final double[] c = colorProvider.getColor(srcIdx, h, min, max, rgbScratch);
					if (c == null || c.length < 4) {
						out[idx] = VertexLayouts.packRgba8(255, 255, 255, 255);
					} else if (forceWhiteRgb) {
						// Surface textures supply their own RGB; preserve only the color provider's alpha channel.
						out[idx] = packRgbaClamped(1d, 1d, 1d, c[3]);
					} else {
						out[idx] = packRgbaClamped(c[0], c[1], c[2], c[3]);
					}
				}
			}
		}
		return out;
	}

	private void emitCellLabels(final GL4Graphics graphics, final LayerBuilder builder, final int cols, final int rows,
			final float worldWidth, final float worldHeight, final float zScale, final boolean hasAbove,
			final float above, final float[] heights, final int pickId) {
		final TextEncoder textEncoder = graphics != null
				&& graphics.getTextEncoder() instanceof TextEncoder te ? te : fallbackTextEncoder;
		final float cellW = worldWidth / cols;
		final float cellH = worldHeight / rows;
		final float zLift = Math.max(1e-3f, Math.abs(zScale) * 1e-2f);

		for (int j = 0; j < rows; j++) {
			final int rowOff = j * cols;
			final float wy = -(j + 0.5f) * cellH;
			for (int i = 0; i < cols; i++) {
				final float h = heights[rowOff + i];
				if (Float.isNaN(h) || (hasAbove && h < above)) continue;
				final float wx = (i + 0.5f) * cellW;
				final float wz = h * zScale + zLift;
				textEncoder.encodeCellLabel(builder, String.format(Locale.ROOT, "%.2f", h), wx, wy, wz,
						CELL_LABEL_FONT_PT, BLACK_RGBA, pickId);
			}
		}
	}

	private static int packRgbaClamped(final double r, final double g, final double b, final double a) {
		final int ir = Double.isFinite(r) ? Math.clamp((int) Math.round(r * 255d), 0, 255) : 0;
		final int ig = Double.isFinite(g) ? Math.clamp((int) Math.round(g * 255d), 0, 255) : 0;
		final int ib = Double.isFinite(b) ? Math.clamp((int) Math.round(b * 255d), 0, 255) : 0;
		final int ia = Double.isFinite(a) ? Math.clamp((int) Math.round(a * 255d), 0, 255) : 255;
		return VertexLayouts.packRgba8(ir, ig, ib, ia);
	}
}
