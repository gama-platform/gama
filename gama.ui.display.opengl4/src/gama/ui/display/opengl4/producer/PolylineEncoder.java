/*******************************************************************************************************
 *
 * PolylineEncoder.java, in gama.ui.display.opengl4, is part of the source code of the GAMA modeling and simulation
 * platform (v.2025-03).
 *
 * (c) 2007-2026 UMI 209 UMMISCO IRD/SU & Partners (IRIT, MIAT, ESPACE-DEV, CTU)
 *
 * Visit https://github.com/gama-platform/gama for license information and contacts.
 *
 ********************************************************************************************************/
package gama.ui.display.opengl4.producer;

import java.util.Arrays;

import org.joml.Matrix4f;
import org.joml.Vector3f;
import org.locationtech.jts.geom.CoordinateSequence;
import org.locationtech.jts.geom.Geometry;
import org.locationtech.jts.geom.GeometryCollection;
import org.locationtech.jts.geom.LineString;
import org.locationtech.jts.geom.Polygon;

import gama.api.gaml.constants.GamlCoreConstants;
import gama.api.types.color.IColor;
import gama.api.ui.layers.IDrawingAttributes;
import gama.ui.display.opengl4.gpu.VertexLayouts;

/**
 * Pure-data encoder converting single line segments, open {@link LineString}s, closed {@link Polygon} / linear rings,
 * multi-segment geometry collections, and grid lines into adjacency-aware 64-byte {@link LayerBuilder} polyline
 * records.
 *
 * <p>
 * Preserves exact GAML {@code lineWidth} values without clamping to {@code 1.0} (negative widths encode world-space
 * thickness) and skips consecutive duplicate vertices ({@code distSq < 1e-12}). Zero JOGL, GL, SWT, or legacy
 * {@code gama.ui.display.opengl.*} dependencies exist in this class.
 * </p>
 */
public final class PolylineEncoder implements GL4Graphics.PolylineEncoder {

	private static final double DUP_DIST_SQ = 1e-12;
	private static final double EPS = 1e-9;

	private float[] dedupX = new float[64];
	private float[] dedupY = new float[64];
	private float[] dedupZ = new float[64];
	private final Vector3f scratchVec = new Vector3f();

	@Override
	public void encodeLine(final GL4Graphics graphics, final LayerBuilder builder, final double x0, final double y0,
			final double z0, final double x1, final double y1, final double z1, final IDrawingAttributes attributes,
			final int pickId) {
		if (builder == null || attributes == null) return;
		final int rgba = resolveColor(attributes);
		if (rgba == 0) return;

		final float widthRaw = resolveLineWidth(attributes);
		if (widthRaw == 0f) return;

		final double dx = x1 - x0;
		final double dy = y1 - y0;
		final double dz = z1 - z0;
		if (dx * dx + dy * dy + dz * dz < DUP_DIST_SQ) return;

		final float ax = (float) x0;
		final float ay = (float) -y0;
		final float az = safeFloatZ(z0);
		final float bx = (float) x1;
		final float by = (float) -y1;
		final float bz = safeFloatZ(z1);

		builder.addPolylineSegment(isTranslucent(rgba), widthRaw < 0f, ax, ay, az, ax, ay, az, bx, by, bz, bx, by, bz,
				rgba, widthRaw, 0f, resolveCap(attributes), resolveJoin(attributes), resolveStyle(attributes), false,
				false, pickId);
	}

	/**
	 * Encodes a {@link LineString} (open polyline or closed linear ring) with Y-negated GL coordinates and wrapped
	 * adjacency on closed rings.
	 */
	public void encodeLineString(final LayerBuilder builder, final LineString line, final Matrix4f optTransform,
			final IDrawingAttributes attributes, final int pickId) {
		if (builder == null || line == null || line.isEmpty() || attributes == null) return;
		final int rgba = resolveColor(attributes);
		if (rgba == 0) return;
		final float widthRaw = resolveLineWidth(attributes);
		if (widthRaw == 0f) return;

		final CoordinateSequence seq = line.getCoordinateSequence();
		final boolean closed = line.isClosed() || isClosedSequence(seq);
		encodeCoordinateSequence(builder, seq, closed, optTransform, 0f, 0f, 0f, rgba, widthRaw,
				resolveCap(attributes), resolveJoin(attributes), resolveStyle(attributes), pickId);
	}

	/**
	 * Encodes a closed ring (exterior or interior boundary of a polygon) with wrapped adjacency across every vertex.
	 */
	public void encodeLinearRing(final LayerBuilder builder, final LineString ring, final Matrix4f optTransform,
			final IDrawingAttributes attributes, final int pickId) {
		if (builder == null || ring == null || ring.isEmpty() || attributes == null) return;
		final int rgba = resolveColor(attributes);
		if (rgba == 0) return;
		final float widthRaw = resolveLineWidth(attributes);
		if (widthRaw == 0f) return;

		encodeCoordinateSequence(builder, ring.getCoordinateSequence(), true, optTransform, 0f, 0f, 0f, rgba, widthRaw,
				resolveCap(attributes), resolveJoin(attributes), resolveStyle(attributes), pickId);
	}

	/**
	 * Encodes all linear components and polygon rings contained in a {@link GeometryCollection} / multi-segment
	 * geometry.
	 */
	public void encodeMultiGeometry(final LayerBuilder builder, final GeometryCollection collection,
			final Matrix4f optTransform, final IDrawingAttributes attributes, final int pickId) {
		if (builder == null || collection == null || collection.isEmpty() || attributes == null) return;
		final int n = collection.getNumGeometries();
		for (int i = 0; i < n; i++) {
			final Geometry sub = collection.getGeometryN(i);
			if (sub == null || sub.isEmpty()) continue;
			if (sub instanceof GeometryCollection nested) {
				encodeMultiGeometry(builder, nested, optTransform, attributes, pickId);
			} else if (sub instanceof LineString ls) {
				encodeLineString(builder, ls, optTransform, attributes, pickId);
			} else if (sub instanceof Polygon poly) {
				encodeLinearRing(builder, poly.getExteriorRing(), optTransform, attributes, pickId);
				final int holes = poly.getNumInteriorRing();
				for (int h = 0; h < holes; h++) {
					encodeLinearRing(builder, poly.getInteriorRingN(h), optTransform, attributes, pickId);
				}
			}
		}
	}

	/**
	 * Encodes a uniform rectangular grid of {@code cols x rows} cells in Y-negated GL coordinates using flat caps and
	 * miter joins.
	 */
	public void encodeGridLines(final LayerBuilder builder, final double minX, final double minY, final double maxX,
			final double maxY, final double z, final int cols, final int rows, final int rgba8, final float widthRaw,
			final int pickId) {
		if (builder == null || cols <= 0 || rows <= 0 || rgba8 == 0 || widthRaw == 0f) return;
		final boolean transparent = isTranslucent(rgba8);
		final boolean worldWidth = widthRaw < 0f;
		final float fz = safeFloatZ(z);
		final float glMinX = (float) minX;
		final float glMaxX = (float) maxX;
		final float glTopY = (float) -minY;
		final float glBotY = (float) -maxY;
		final float dx = (float) ((maxX - minX) / cols);
		final float dy = (float) ((maxY - minY) / rows);

		for (int c = 0; c <= cols; c++) {
			final float x = glMinX + c * dx;
			builder.addPolylineSegment(transparent, worldWidth, x, glTopY, fz, x, glTopY, fz, x, glBotY, fz, x, glBotY,
					fz, rgba8, widthRaw, 0f, VertexLayouts.POLYLINE_CAP_FLAT, VertexLayouts.POLYLINE_JOIN_MITER,
					VertexLayouts.POLYLINE_STYLE_SOLID, false, false, pickId);
		}
		for (int r = 0; r <= rows; r++) {
			final float y = glTopY - r * dy;
			builder.addPolylineSegment(transparent, worldWidth, glMinX, y, fz, glMinX, y, fz, glMaxX, y, fz, glMaxX, y,
					fz, rgba8, widthRaw, 0f, VertexLayouts.POLYLINE_CAP_FLAT, VertexLayouts.POLYLINE_JOIN_MITER,
					VertexLayouts.POLYLINE_STYLE_SOLID, false, false, pickId);
		}
	}

	/**
	 * Encodes a {@link CoordinateSequence} into packed polyline segments, skipping consecutive duplicate vertices,
	 * wrapping adjacency on closed rings, and accumulating transformed world-space distance for dash patterns.
	 */
	public void encodeCoordinateSequence(final LayerBuilder builder, final CoordinateSequence seq, final boolean closed,
			final Matrix4f optTransform, final float offX, final float offY, final float offZ, final int rgba8,
			final float widthRaw, final int cap, final int join, final int style, final int pickId) {
		encodeCoordinateSequence(builder, seq, closed, optTransform, offX, offY, offZ, rgba8, widthRaw, cap, join,
				style, pickId, false);
	}

	/**
	 * Encodes a {@link CoordinateSequence} into packed polyline segments, optionally forcing the segments into the
	 * transparent polyline pass (used for opaque borders belonging to translucent shapes so they are depth-tested
	 * against the shape's fill rather than drawn ahead of it in the opaque pass).
	 */
	public void encodeCoordinateSequence(final LayerBuilder builder, final CoordinateSequence seq, final boolean closed,
			final Matrix4f optTransform, final float offX, final float offY, final float offZ, final int rgba8,
			final float widthRaw, final int cap, final int join, final int style, final int pickId,
			final boolean forceTransparent) {
		if (builder == null || seq == null || rgba8 == 0 || widthRaw == 0f) return;
		final int rawCount = seq.size();
		if (rawCount < 2) return;

		ensureDedupCapacity(rawCount);
		int count = 0;
		for (int i = 0; i < rawCount; i++) {
			float x = (float) seq.getX(i) + offX;
			float y = (float) -seq.getY(i) + offY;
			float z = safeFloatZ(seq.getZ(i)) + offZ;
			if (optTransform != null) {
				scratchVec.set(x, y, z);
				optTransform.transformPosition(scratchVec);
				x = scratchVec.x;
				y = scratchVec.y;
				z = scratchVec.z;
			}
			if (count > 0 && distSq(dedupX[count - 1], dedupY[count - 1], dedupZ[count - 1], x, y, z) < DUP_DIST_SQ) {
				continue;
			}
			dedupX[count] = x;
			dedupY[count] = y;
			dedupZ[count] = z;
			count++;
		}

		// Drop explicit closing vertex matching vertex 0 so closed wrap indexing never emits a zero-length edge.
		if (closed && count > 1
				&& distSq(dedupX[count - 1], dedupY[count - 1], dedupZ[count - 1], dedupX[0], dedupY[0], dedupZ[0])
						< DUP_DIST_SQ) {
			count--;
		}
		if (count < 2) return;

		// Require >= 3 unique vertices before wrapping prev/next so a 2-point ring does not fold 180 degrees onto itself.
		final boolean wrap = closed && count > 2;
		final int segCount = wrap ? count : count - 1;
		final boolean transparent = forceTransparent || isTranslucent(rgba8);
		final boolean worldWidth = widthRaw < 0f;

		float distA = 0f;
		for (int i = 0; i < segCount; i++) {
			final int iA = i;
			final int iB = wrap ? (i + 1) % count : i + 1;
			final boolean hasPrev = i > 0 || wrap;
			final boolean hasNext = i + 1 < segCount || wrap;
			final int iPrev = hasPrev ? (wrap ? (i - 1 + count) % count : i - 1) : iA;
			final int iNext = hasNext ? (wrap ? (i + 2) % count : i + 2) : iB;

			final float ax = dedupX[iA], ay = dedupY[iA], az = dedupZ[iA];
			final float bx = dedupX[iB], by = dedupY[iB], bz = dedupZ[iB];

			builder.addPolylineSegment(transparent, worldWidth, dedupX[iPrev], dedupY[iPrev], dedupZ[iPrev], ax, ay,
					az, bx, by, bz, dedupX[iNext], dedupY[iNext], dedupZ[iNext], rgba8, widthRaw, distA, cap, join,
					style, hasPrev, hasNext, pickId);

			distA += (float) Math.sqrt(distSq(ax, ay, az, bx, by, bz));
		}
	}

	/** Extracts stroke color from {@code attributes} (border if set, otherwise fill color) as un-premultiplied RGBA8. */
	public static int resolveColor(final IDrawingAttributes attributes) {
		final IColor color = attributes.getBorder() != null ? attributes.getBorder() : attributes.getColor();
		return GL4Graphics.packColor(color, 1d);
	}

	/**
	 * Extracts exact GAML stroke width without clamping to macOS's {@code 1.0} limit. Negative values represent
	 * world-space widths.
	 */
	public static float resolveLineWidth(final IDrawingAttributes attributes) {
		final Double lw = attributes.getLineWidth();
		if (lw == null) return 1f;
		final float value = lw.floatValue();
		return Float.isFinite(value) ? value : 1f;
	}

	/** Maps GAML {@code line_cap:} constants ({@code #round}, {@code #flat}, {@code #square}) to GPU encoding. */
	public static int resolveCap(final IDrawingAttributes attributes) {
		return switch (attributes.getLineCap()) {
			case GamlCoreConstants.flat -> VertexLayouts.POLYLINE_CAP_FLAT;
			case GamlCoreConstants.square -> VertexLayouts.POLYLINE_CAP_SQUARE;
			default -> VertexLayouts.POLYLINE_CAP_ROUND;
		};
	}

	/** Maps GAML {@code line_join:} constants ({@code #round}, {@code #miter}, {@code #bevel}) to GPU encoding. */
	public static int resolveJoin(final IDrawingAttributes attributes) {
		return switch (attributes.getLineJoin()) {
			case GamlCoreConstants.miter -> VertexLayouts.POLYLINE_JOIN_MITER;
			case GamlCoreConstants.bevel -> VertexLayouts.POLYLINE_JOIN_BEVEL;
			default -> VertexLayouts.POLYLINE_JOIN_ROUND;
		};
	}

	/** Maps GAML {@code line_style:} constants ({@code #solid}, {@code #dashed}, {@code #dotted}) to GPU encoding. */
	public static int resolveStyle(final IDrawingAttributes attributes) {
		return switch (attributes.getLineStyle()) {
			case GamlCoreConstants.dashed -> VertexLayouts.POLYLINE_STYLE_DASHED;
			case GamlCoreConstants.dotted -> VertexLayouts.POLYLINE_STYLE_DOTTED;
			default -> VertexLayouts.POLYLINE_STYLE_SOLID;
		};
	}

	private void ensureDedupCapacity(final int required) {
		if (required <= dedupX.length) return;
		final int newCap = Math.max(required, dedupX.length * 2);
		dedupX = Arrays.copyOf(dedupX, newCap);
		dedupY = Arrays.copyOf(dedupY, newCap);
		dedupZ = Arrays.copyOf(dedupZ, newCap);
	}

	private static boolean isClosedSequence(final CoordinateSequence seq) {
		final int n = seq.size();
		if (n < 2) return false;
		return Math.abs(seq.getX(0) - seq.getX(n - 1)) <= EPS && Math.abs(seq.getY(0) - seq.getY(n - 1)) <= EPS
				&& Math.abs(safeDoubleZ(seq.getZ(0)) - safeDoubleZ(seq.getZ(n - 1))) <= EPS;
	}

	private static double distSq(final float ax, final float ay, final float az, final float bx, final float by,
			final float bz) {
		final double dx = bx - ax;
		final double dy = by - ay;
		final double dz = bz - az;
		return dx * dx + dy * dy + dz * dz;
	}

	private static float safeFloatZ(final double z) {
		return Double.isNaN(z) || !Double.isFinite(z) ? 0f : (float) z;
	}

	private static double safeDoubleZ(final double z) {
		return Double.isNaN(z) || !Double.isFinite(z) ? 0d : z;
	}

	private static boolean isTranslucent(final int rgba8) {
		return ((rgba8 >>> 24) & 0xFF) < 255;
	}
}
