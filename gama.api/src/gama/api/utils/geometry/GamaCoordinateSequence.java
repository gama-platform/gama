/*******************************************************************************************************
 *
 * GamaCoordinateSequence.java, in gama.api, is part of the source code of the GAMA modeling and simulation platform
 * (v.2025-03).
 *
 * (c) 2007-2026 UMI 209 UMMISCO IRD/SU & Partners (IRIT, MIAT, ESPACE-DEV, CTU)
 *
 * Visit https://github.com/gama-platform/gama for license information and contacts.
 *
 ********************************************************************************************************/
package gama.api.utils.geometry;

import static com.google.common.collect.Iterators.forArray;
import static gama.api.utils.geometry.GamaGeometryFactory.isRing;
import static gama.api.utils.geometry.GamaGeometryFactory.signedArea;

import java.util.Arrays;
import java.util.Iterator;

import org.apache.commons.lang3.ArrayUtils;
import org.locationtech.jts.algorithm.CGAlgorithmsDD;
import org.locationtech.jts.geom.Coordinate;
import org.locationtech.jts.geom.CoordinateXY;
import org.locationtech.jts.geom.CoordinateXYM;
import org.locationtech.jts.geom.Envelope;
import org.locationtech.jts.geom.Location;

import gama.api.types.geometry.GamaPoint;
import gama.api.types.geometry.GamaPointFactory;
import gama.api.types.geometry.IPoint;
import gama.api.utils.json.IJson;
import gama.api.utils.json.IJsonArray;

/**
 * Clockwise sequence of points stored by default in a flat packed {@code double[]} array ({@code [x0, y0, z0, ...]}) to
 * eliminate per-vertex {@link GamaPoint} heap allocations across JTS geometry operations, copies, envelope scans, and
 * OpenGL rendering.
 * <p>
 * To preserve 100% backwards compatibility with callers that obtain mutable {@link GamaPoint} references via
 * {@link #getCoordinate(int)}, {@link #toPointsArray()}, {@link #at(int)}, or {@link #iterator()}, the sequence lazily
 * materializes an {@code IPoint[]} array on first object-level access (or when constructed with {@code copy == false}
 * over an existing {@code IPoint[]}), after which {@code points} becomes authoritative.
 *
 * @author A. Drogoul
 */
public class GamaCoordinateSequence implements ICoordinates {

	/** The dimension. */
	final int dimension;

	/**
	 * Packed {@code [x0, y0, z0, ...]} storage (Z normalized: NaN → 0.0, matching {@link GamaPoint}). Authoritative
	 * whenever {@link #points} is {@code null}.
	 */
	private double[] ordinates;

	/**
	 * Lazily materialized array of mutable {@link IPoint} instances. Once non-null, all reads/writes operate on this
	 * array so in-place mutations on returned {@link GamaPoint} references remain visible.
	 */
	private volatile IPoint[] points;

	/** Cached JTS {@link Coordinate} view over {@link #points}; avoids repeated allocations in JTS {@code getCoordinates()}. */
	private volatile Coordinate[] cachedCoordinateArray;

	/**
	 * Read-only zero-copy access to the packed {@code [x0, y0, z0, ...]} ordinate array when not yet materialized into
	 * {@link IPoint}s. Callers must not mutate the returned array.
	 */
	public double[] getPackedOrdinatesOrNull() {
		return points == null ? ordinates : null;
	}

	private static double sanitizeZ(final double z) {
		return Double.isNaN(z) ? 0.0d : z;
	}

	private static boolean isRingPacked(final double[] ord) {
		final int len = ord.length;
		if (len < 12) return false; // < 4 points
		return ord[0] == ord[len - 3] && ord[1] == ord[len - 2] && ord[2] == ord[len - 1];
	}

	private static double signedAreaPacked(final double[] ord) {
		final int n = ord.length / 3;
		if (n < 3) return 0.0;
		double sum = 0.0;
		final double x0 = ord[0];
		for (int i = 1; i < n - 1; i++) {
			final double x = ord[i * 3] - x0;
			final double y1 = ord[(i + 1) * 3 + 1];
			final double y2 = ord[(i - 1) * 3 + 1];
			sum += x * (y2 - y1);
		}
		return sum / 2.0;
	}

	private static void reversePacked(final double[] ord) {
		for (int i = 0, j = ord.length - 3; i < j; i += 3, j -= 3) {
			final double tx = ord[i], ty = ord[i + 1], tz = ord[i + 2];
			ord[i] = ord[j];
			ord[i + 1] = ord[j + 1];
			ord[i + 2] = ord[j + 2];
			ord[j] = tx;
			ord[j + 1] = ty;
			ord[j + 2] = tz;
		}
	}

	/**
	 * Package-private constructor taking ownership of a pre-packed {@code [x0, y0, z0, ...]} array.
	 */
	GamaCoordinateSequence(final int dimension, final double[] packed, final boolean ensureCW) {
		this.dimension = dimension;
		this.ordinates = packed;
		if (ensureCW) { ensureClockwiseness(); }
	}

	/**
	 * Creates a sequence from an array of points. The points will be cloned before being added (to prevent side
	 * effects). The order of the points will not necessarily remain the same if the sequence is a ring (as this class
	 * enforces a clockwise direction of the sequence).
	 */
	GamaCoordinateSequence(final int dimension, final Coordinate... points2) {
		this(dimension, true, points2);
	}

	/**
	 * Creates a sequence from an array of points. If copy is true, coordinates are copied into packed {@code double[]}
	 * storage without allocating {@link GamaPoint} objects.
	 */
	GamaCoordinateSequence(final int dimension, final boolean copy, final Coordinate... points2) {
		this(dimension, copy, true, points2);
	}

	/**
	 * Creates a sequence from an array of coordinates, optionally skipping clockwise enforcement (e.g. for
	 * {@code LineString}s whose vertex order is directional).
	 */
	GamaCoordinateSequence(final int dimension, final boolean copy, final boolean ensureCW,
			final Coordinate... points2) {
		this.dimension = dimension;
		if (copy) {
			final int size = points2.length;
			final double[] ord = new double[size * 3];
			for (int i = 0, k = 0; i < size; i++, k += 3) {
				final Coordinate c = points2[i];
				ord[k] = c.x;
				ord[k + 1] = c.y;
				ord[k + 2] = sanitizeZ(c.getZ());
			}
			this.ordinates = ord;
			if (ensureCW) { ensureClockwiseness(); }
		} else {
			this.points = (IPoint[]) points2;
		}
	}

	/**
	 * Instantiates a new gama coordinate sequence from {@link IPoint} instances.
	 */
	GamaCoordinateSequence(final int dimension, final boolean copy, final IPoint... points2) {
		this(dimension, copy, true, points2);
	}

	/**
	 * Instantiates a new gama coordinate sequence from {@link IPoint} instances, optionally skipping clockwise
	 * enforcement (e.g. for directional {@code LineString}s).
	 */
	GamaCoordinateSequence(final int dimension, final boolean copy, final boolean ensureCW, final IPoint... points2) {
		this.dimension = dimension;
		if (copy) {
			final int size = points2.length;
			final double[] ord = new double[size * 3];
			for (int i = 0, k = 0; i < size; i++, k += 3) {
				final IPoint p = points2[i];
				ord[k] = p.getX();
				ord[k + 1] = p.getY();
				ord[k + 2] = sanitizeZ(p.getZ());
			}
			this.ordinates = ord;
			if (ensureCW) { ensureClockwiseness(); }
		} else {
			this.points = points2;
		}
	}

	/**
	 * Creates a zero-initialized sequence of the given size in packed {@code double[]} storage (zero {@link GamaPoint}
	 * allocations).
	 */
	GamaCoordinateSequence(final int dimension, final int size) {
		this.dimension = dimension;
		this.ordinates = new double[(size < 0 ? 0 : size) * 3];
	}

	/**
	 * Materializes {@link #points} from {@link #ordinates} at most once (thread-safe via double-checked volatile
	 * publication before clearing {@link #ordinates}).
	 */
	private IPoint[] materializePoints() {
		IPoint[] pts = this.points;
		if (pts != null) return pts;
		synchronized (this) {
			pts = this.points;
			if (pts != null) return pts;
			final double[] ord = this.ordinates;
			final int n = ord.length / 3;
			pts = new IPoint[n];
			for (int i = 0, k = 0; i < n; i++, k += 3) {
				pts[i] = GamaPointFactory.create(ord[k], ord[k + 1], ord[k + 2]);
			}
			this.points = pts;
			this.ordinates = null;
			return pts;
		}
	}

	/**
	 * Returns a fresh packed {@code [x0, y0, z0, ...]} copy of this sequence's coordinates without materializing
	 * {@link GamaPoint} objects.
	 */
	public double[] copyPackedOrdinates() {
		final IPoint[] pts = this.points;
		final double[] ord = this.ordinates;
		if (pts == null && ord != null) return Arrays.copyOf(ord, ord.length);
		final IPoint[] p = pts != null ? pts : materializePoints();
		final int n = p.length;
		final double[] copy = new double[n * 3];
		for (int i = 0, k = 0; i < n; i++, k += 3) {
			final IPoint pt = p[i];
			copy[k] = pt.getX();
			copy[k + 1] = pt.getY();
			copy[k + 2] = sanitizeZ(pt.getZ());
		}
		return copy;
	}

	@Override
	public int getDimension() { return dimension; }

	/**
	 * Makes a complete independent copy of this sequence in packed {@code double[]} storage (single {@code memcpy},
	 * zero {@link GamaPoint} allocations, skipping redundant {@link #ensureClockwiseness()}).
	 */
	@Override
	public final GamaCoordinateSequence copy() {
		return new GamaCoordinateSequence(dimension, copyPackedOrdinates(), false);
	}

	@Override
	@Deprecated
	public GamaCoordinateSequence clone() {
		return copy();
	}

	@Override
	public String toString() {
		return Arrays.toString(materializePoints());
	}

	/**
	 * Returns the coordinate at {@code i}. For packed {@code double[]} storage this returns a standalone
	 * {@link GamaPoint} without materializing the entire {@code IPoint[]} array (matching JTS
	 * {@code PackedCoordinateSequence} and allowing HotSpot escape elimination on read-only JTS calls such as
	 * {@code LineString.isClosed()} / {@code getCoordinateN()}). Callers that mutate coordinates must use
	 * {@link #setOrdinate(int, int, double)}, {@link #replaceWith(int, double, double, double)}, or a
	 * {@link org.locationtech.jts.geom.CoordinateSequenceFilter}.
	 */
	@Override
	public GamaPoint getCoordinate(final int i) {
		final IPoint[] pts = this.points;
		final double[] ord = this.ordinates;
		if (pts == null && ord != null) {
			final int k = i * 3;
			return (GamaPoint) GamaPointFactory.create(ord[k], ord[k + 1], ord[k + 2]);
		}
		final IPoint[] p = pts != null ? pts : materializePoints();
		return (GamaPoint) p[i];
	}

	@Override
	public GamaPoint getCoordinateCopy(final int i) {
		final IPoint[] pts = this.points;
		final double[] ord = this.ordinates;
		if (pts == null && ord != null) {
			final int k = i * 3;
			return (GamaPoint) GamaPointFactory.create(ord[k], ord[k + 1], ord[k + 2]);
		}
		final IPoint[] p = pts != null ? pts : materializePoints();
		return ((GamaPoint) p[i]).clone();
	}

	@Override
	public void getCoordinate(final int index, final Coordinate coord) {
		final IPoint[] pts = this.points;
		final double[] ord = this.ordinates;
		if (pts == null && ord != null) {
			final int k = index * 3;
			coord.x = ord[k];
			coord.y = ord[k + 1];
			// JTS callers such as Area.ofRingSigned pass a 2D CoordinateXY (or CoordinateXYM) whose setZ() throws.
			if (!(coord instanceof CoordinateXY) && !(coord instanceof CoordinateXYM)) { coord.setZ(ord[k + 2]); }
			return;
		}
		final IPoint[] p = pts != null ? pts : materializePoints();
		coord.setCoordinate(p[index].toCoordinate());
	}

	@Override
	public double getX(final int index) {
		final IPoint[] pts = this.points;
		final double[] ord = this.ordinates;
		if (pts == null && ord != null) return ord[index * 3];
		final IPoint[] p = pts != null ? pts : materializePoints();
		return p[index].getX();
	}

	@Override
	public double getY(final int index) {
		final IPoint[] pts = this.points;
		final double[] ord = this.ordinates;
		if (pts == null && ord != null) return ord[index * 3 + 1];
		final IPoint[] p = pts != null ? pts : materializePoints();
		return p[index].getY();
	}

	@Override
	public double getZ(final int index) {
		final IPoint[] pts = this.points;
		final double[] ord = this.ordinates;
		if (pts == null && ord != null) return ord[index * 3 + 2];
		final IPoint[] p = pts != null ? pts : materializePoints();
		return p[index].getZ();
	}

	@Override
	public double getOrdinate(final int index, final int ordinateIndex) {
		final IPoint[] pts = this.points;
		final double[] ord = this.ordinates;
		if (pts == null && ord != null) {
			return switch (ordinateIndex) {
				case X -> ord[index * 3];
				case Y -> ord[index * 3 + 1];
				case Z -> ord[index * 3 + 2];
				default -> Double.NaN;
			};
		}
		final IPoint[] p = pts != null ? pts : materializePoints();
		return p[index].getOrdinate(ordinateIndex);
	}

	@Override
	public int size() {
		final IPoint[] pts = this.points;
		final double[] ord = this.ordinates;
		if (pts == null && ord != null) return ord.length / 3;
		final IPoint[] p = pts != null ? pts : materializePoints();
		return p.length;
	}

	@Override
	public void setOrdinate(final int index, final int ordinateIndex, final double value) {
		final IPoint[] pts = this.points;
		final double[] ord = this.ordinates;
		if (pts == null && ord != null) {
			final int k = index * 3;
			switch (ordinateIndex) {
				case X -> ord[k] = value;
				case Y -> ord[k + 1] = value;
				case Z -> ord[k + 2] = sanitizeZ(value);
				default -> {}
			}
			return;
		}
		final IPoint[] p = pts != null ? pts : materializePoints();
		p[index].setOrdinate(ordinateIndex, value);
	}

	@Override
	public Coordinate[] toCoordinateArray() {
		final Coordinate[] cached = this.cachedCoordinateArray;
		if (cached != null) return cached;
		final IPoint[] p = this.points != null ? this.points : materializePoints();
		final int size = p.length;
		final Coordinate[] result = new Coordinate[size];
		for (int i = 0; i < size; i++) {
			final IPoint pt = p[i];
			result[i] = pt instanceof GamaPoint g ? g.toCoordinate() : (Coordinate) pt;
		}
		this.cachedCoordinateArray = result;
		return result;
	}

	/**
	 * Zero-allocation point-in-ring test operating directly on packed {@link #ordinates} (or {@link #points} if
	 * materialized), matching JTS {@code RayCrossingCounter} boundary and double-double orientation semantics without
	 * calling {@link #toCoordinateArray()}.
	 */
	public int locatePointInRing(final double px, final double py) {
		final IPoint[] pts = this.points;
		final double[] ord = this.ordinates;
		if (pts == null && ord != null) {
			final int n = ord.length / 3;
			if (n < 4) return Location.EXTERIOR;
			int crossings = 0;
			double x1 = ord[0], y1 = ord[1];
			for (int k = 3; k < ord.length; k += 3) {
				final double x2 = ord[k], y2 = ord[k + 1];
				if (px == x1 && py == y1) return Location.BOUNDARY;
				if (y1 == y2) {
					if (py == y1 && px >= Math.min(x1, x2) && px <= Math.max(x1, x2)) return Location.BOUNDARY;
				} else {
					final double yMin = y1 < y2 ? y1 : y2;
					final double yMax = y1 < y2 ? y2 : y1;
					if (py >= yMin && py <= yMax) {
						final double xMax = x1 > x2 ? x1 : x2;
						if (px <= xMax) {
							final double xMin = x1 < x2 ? x1 : x2;
							if (px < xMin) {
								if ((y1 > py) != (y2 > py)) { crossings++; }
							} else {
								final int orient = y2 > y1
										? CGAlgorithmsDD.orientationIndex(x1, y1, x2, y2, px, py)
										: CGAlgorithmsDD.orientationIndex(x2, y2, x1, y1, px, py);
								if (orient == 0) return Location.BOUNDARY;
								if (orient > 0 && ((y1 > py) != (y2 > py))) { crossings++; }
							}
						}
					}
				}
				x1 = x2;
				y1 = y2;
			}
			return (crossings & 1) == 1 ? Location.INTERIOR : Location.EXTERIOR;
		}
		final IPoint[] p = pts != null ? pts : materializePoints();
		if (p.length < 4) return Location.EXTERIOR;
		int crossings = 0;
		double x1 = p[0].getX(), y1 = p[0].getY();
		for (int i = 1; i < p.length; i++) {
			final double x2 = p[i].getX(), y2 = p[i].getY();
			if (px == x1 && py == y1) return Location.BOUNDARY;
			if (y1 == y2) {
				if (py == y1 && px >= Math.min(x1, x2) && px <= Math.max(x1, x2)) return Location.BOUNDARY;
			} else {
				final double yMin = y1 < y2 ? y1 : y2;
				final double yMax = y1 < y2 ? y2 : y1;
				if (py >= yMin && py <= yMax) {
					final double xMax = x1 > x2 ? x1 : x2;
					if (px <= xMax) {
						final double xMin = x1 < x2 ? x1 : x2;
						if (px < xMin) {
							if ((y1 > py) != (y2 > py)) { crossings++; }
						} else {
							final int orient = y2 > y1
									? CGAlgorithmsDD.orientationIndex(x1, y1, x2, y2, px, py)
									: CGAlgorithmsDD.orientationIndex(x2, y2, x1, y1, px, py);
							if (orient == 0) return Location.BOUNDARY;
							if (orient > 0 && ((y1 > py) != (y2 > py))) { crossings++; }
						}
					}
				}
			}
			x1 = x2;
			y1 = y2;
		}
		return (crossings & 1) == 1 ? Location.INTERIOR : Location.EXTERIOR;
	}

	@Override
	public Envelope expandEnvelope(final Envelope env) {
		final IPoint[] pts = this.points;
		final double[] ord = this.ordinates;
		if (pts == null && ord != null) {
			for (int k = 0, len = ord.length; k < len; k += 3) { env.expandToInclude(ord[k], ord[k + 1]); }
			return env;
		}
		final IPoint[] p = pts != null ? pts : materializePoints();
		for (final IPoint pt : p) { env.expandToInclude((Coordinate) pt); }
		return env;
	}

	public IEnvelope expandEnvelope(final IEnvelope env) {
		final IPoint[] pts = this.points;
		final double[] ord = this.ordinates;
		if (pts == null && ord != null) {
			for (int k = 0, len = ord.length; k < len; k += 3) {
				env.expandToInclude(ord[k], ord[k + 1], ord[k + 2]);
			}
			return env;
		}
		final IPoint[] p = pts != null ? pts : materializePoints();
		for (final IPoint pt : p) { env.expandToInclude(pt); }
		return env;
	}

	@Override
	public Iterator<IPoint> iterator() {
		return forArray(materializePoints());
	}

	@Override
	public void addCenterTo(final IPoint other) {
		final IPoint[] pts = this.points;
		final double[] ord = this.ordinates;
		if (pts == null && ord != null) {
			final int n = ord.length / 3;
			final int size = isRingPacked(ord) ? n - 1 : n;
			double x = 0, y = 0, z = 0;
			for (int i = 0, k = 0; i < size; i++, k += 3) {
				x += ord[k];
				y += ord[k + 1];
				z += ord[k + 2];
			}
			other.add(x / size, y / size, z / size);
			return;
		}
		final IPoint[] p = pts != null ? pts : materializePoints();
		final int size = isRing(p) ? p.length - 1 : p.length;
		double x = 0, y = 0, z = 0;
		for (int i = 0; i < size; i++) {
			final IPoint pt = p[i];
			x += pt.getX();
			y += pt.getY();
			z += pt.getZ();
		}
		other.add(x / size, y / size, z / size);
	}

	@Override
	public ICoordinates yNegated() {
		final IPoint[] pts = this.points;
		final double[] ord = this.ordinates;
		if (pts == null && ord != null) {
			final int len = ord.length;
			final double[] out = new double[len];
			for (int dst = 0, src = len - 3; dst < len; dst += 3, src -= 3) {
				out[dst] = ord[src];
				out[dst + 1] = -ord[src + 1];
				out[dst + 2] = ord[src + 2];
			}
			return new GamaCoordinateSequence(dimension, out, false);
		}
		final IPoint[] p = pts != null ? pts : materializePoints();
		final int size = p.length;
		final double[] out = new double[size * 3];
		for (int i = 0, k = 0; i < size; i++, k += 3) {
			final IPoint pt = p[size - i - 1];
			out[k] = pt.getX();
			out[k + 1] = -pt.getY();
			out[k + 2] = sanitizeZ(pt.getZ());
		}
		return new GamaCoordinateSequence(dimension, out, false);
	}

	@Override
	public void visit(final IndexedVisitor v, final int max, final boolean clockwise) {
		final IPoint[] pts = this.points;
		final double[] ord = this.ordinates;
		if (pts == null && ord != null) {
			final int n = ord.length / 3;
			final int limit = max < 0 || max > n ? n : max;
			final boolean reversed = isRingPacked(ord) && !clockwise;
			if (reversed) {
				for (int i = limit - 1, j = 0; i >= 0; i--, j++) {
					final int k = i * 3;
					v.process(j, ord[k], ord[k + 1], ord[k + 2]);
				}
			} else {
				for (int i = 0, k = 0; i < limit; i++, k += 3) {
					v.process(i, ord[k], ord[k + 1], ord[k + 2]);
				}
			}
			return;
		}
		final IPoint[] p = pts != null ? pts : materializePoints();
		final int limit = max < 0 || max > p.length ? p.length : max;
		final boolean reversed = isRing(p) && !clockwise;
		if (reversed) {
			for (int i = limit - 1, j = 0; i >= 0; i--, j++) {
				final IPoint pt = p[i];
				v.process(j, pt.getX(), pt.getY(), pt.getZ());
			}
		} else {
			for (int i = 0; i < limit; i++) {
				final IPoint pt = p[i];
				v.process(i, pt.getX(), pt.getY(), pt.getZ());
			}
		}
	}

	@Override
	public void visit(final PairVisitor v) {
		final IPoint[] p = materializePoints();
		for (int i = 0; i < p.length - 1; i++) { v.process(p[i], p[i + 1]); }
	}

	@Override
	public void getNormal(final boolean clockwise, final double factor, final IPoint normal) {
		normal.setLocation(0, 0, 0);
		final IPoint[] pts = this.points;
		final double[] ord = this.ordinates;
		if (pts == null && ord != null) {
			final int n = ord.length / 3;
			if (n < 3) return;
			double nx = 0, ny = 0, nz = 0;
			for (int k = 0, end = (n - 1) * 3; k < end; k += 3) {
				final double x0 = ord[k], y0 = ord[k + 1], z0 = ord[k + 2];
				final double x1 = ord[k + 3], y1 = ord[k + 4], z1 = ord[k + 5];
				nx += (y0 - y1) * (z0 + z1);
				ny += (z0 - z1) * (x0 + x1);
				nz += (x0 - x1) * (y0 + y1);
			}
			if (!isRingPacked(ord)) {
				final int last = (n - 1) * 3;
				final double x0 = ord[last], y0 = ord[last + 1], z0 = ord[last + 2];
				final double x1 = ord[0], y1 = ord[1], z1 = ord[2];
				nx += (y0 - y1) * (z0 + z1);
				ny += (z0 - z1) * (x0 + x1);
				nz += (x0 - x1) * (y0 + y1);
			}
			final double norm = Math.sqrt(nx * nx + ny * ny + nz * nz);
			if (norm == 0d || Double.isNaN(norm)) {
				normal.setLocation(0, 0, clockwise ? -factor : factor);
				return;
			}
			final double div = (clockwise ? -norm : norm) / factor;
			normal.setLocation(nx / div, ny / div, nz / div);
			return;
		}
		final IPoint[] p = pts != null ? pts : materializePoints();
		if (p.length < 3) return;
		for (int i = 0; i < p.length - 1; i++) {
			final IPoint v0 = p[i];
			final IPoint v1 = p[i + 1];
			normal.add((v0.getY() - v1.getY()) * (v0.getZ() + v1.getZ()),
					(v0.getZ() - v1.getZ()) * (v0.getX() + v1.getX()),
					(v0.getX() - v1.getX()) * (v0.getY() + v1.getY()));
		}
		if (!isRing(p)) {
			final IPoint v0 = p[p.length - 1];
			final IPoint v1 = p[0];
			normal.add((v0.getY() - v1.getY()) * (v0.getZ() + v1.getZ()),
					(v0.getZ() - v1.getZ()) * (v0.getX() + v1.getX()),
					(v0.getX() - v1.getX()) * (v0.getY() + v1.getY()));
		}
		final double norm = normal.norm();
		if (norm == 0d || Double.isNaN(norm)) {
			normal.setLocation(0, 0, clockwise ? -factor : factor);
			return;
		}
		normal.divideBy((clockwise ? -norm : norm) / factor);
	}

	@Override
	public IEnvelope getEnvelopeInto(final IEnvelope envelope) {
		envelope.setToNull();
		expandEnvelope(envelope);
		return envelope;
	}

	@Override
	public double averageZ() {
		final IPoint[] pts = this.points;
		final double[] ord = this.ordinates;
		if (pts == null && ord != null) {
			final int n = ord.length / 3;
			if (n == 0) return 0d;
			double sum = 0d;
			for (int k = 2; k < ord.length; k += 3) { sum += ord[k]; }
			return sum / n;
		}
		final IPoint[] p = pts != null ? pts : materializePoints();
		if (p.length == 0) return 0d;
		double sum = 0d;
		for (final IPoint pt : p) { sum += pt.getZ(); }
		return sum / p.length;
	}

	@Override
	public ICoordinates setTo(final IPoint... points2) {
		final IPoint[] pts = this.points;
		final double[] ord = this.ordinates;
		if (pts == null && ord != null) {
			final int size = Math.min(points2.length, ord.length / 3);
			for (int i = 0, k = 0; i < size; i++, k += 3) {
				final IPoint src = points2[i];
				ord[k] = src.getX();
				ord[k + 1] = src.getY();
				ord[k + 2] = sanitizeZ(src.getZ());
			}
			ensureClockwiseness();
			return this;
		}
		final IPoint[] p = pts != null ? pts : materializePoints();
		final int size = Math.min(points2.length, p.length);
		for (int i = 0; i < size; i++) { p[i].setCoordinate(points2[i].toCoordinate()); }
		ensureClockwiseness();
		return this;
	}

	@Override
	public ICoordinates setTo(final int index, final double... points2) {
		final IPoint[] pts = this.points;
		final double[] ord = this.ordinates;
		if (pts == null && ord != null) {
			final int size = Math.min(points2.length, ord.length);
			for (int i = index; i + 2 < size; i += 3) {
				final int k = (i / 3) * 3;
				ord[k] = points2[i];
				ord[k + 1] = points2[i + 1];
				ord[k + 2] = sanitizeZ(points2[i + 2]);
			}
			ensureClockwiseness();
			return this;
		}
		final IPoint[] p = pts != null ? pts : materializePoints();
		final int size = Math.min(points2.length, p.length * 3);
		for (int i = index; i < size; i += 3) {
			final IPoint self = p[i / 3];
			self.setLocation(points2[i], points2[i + 1], points2[i + 2]);
		}
		ensureClockwiseness();
		return this;
	}

	@Override
	public ICoordinates setToQuad(final double x0, final double y0, final double z0, final double x1, final double y1,
			final double z1, final double x2, final double y2, final double z2, final double x3, final double y3,
			final double z3) {
		final double sz0 = sanitizeZ(z0), sz1 = sanitizeZ(z1), sz2 = sanitizeZ(z2), sz3 = sanitizeZ(z3);
		final IPoint[] pts = this.points;
		final double[] ord = this.ordinates;
		if (pts == null && ord != null && ord.length >= 15) {
			ord[0] = x0;
			ord[1] = y0;
			ord[2] = sz0;
			ord[3] = x1;
			ord[4] = y1;
			ord[5] = sz1;
			ord[6] = x2;
			ord[7] = y2;
			ord[8] = sz2;
			ord[9] = x3;
			ord[10] = y3;
			ord[11] = sz3;
			ord[12] = x0;
			ord[13] = y0;
			ord[14] = sz0;
			ensureClockwiseness();
			return this;
		}
		final IPoint[] p = pts != null ? pts : materializePoints();
		if (p.length >= 5) {
			p[0].setLocation(x0, y0, sz0);
			p[1].setLocation(x1, y1, sz1);
			p[2].setLocation(x2, y2, sz2);
			p[3].setLocation(x3, y3, sz3);
			p[4].setLocation(x0, y0, sz0);
			ensureClockwiseness();
			return this;
		}
		return setTo(x0, y0, z0, x1, y1, z1, x2, y2, z2, x3, y3, z3, x0, y0, z0);
	}

	@Override
	public IPoint directionBetweenLastPointAndOrigin() {
		final IPoint result = GamaPointFactory.create();
		final IPoint[] pts = this.points;
		final double[] ord = this.ordinates;
		if (pts == null && ord != null) {
			final int n = ord.length / 3;
			final double ox = ord[0], oy = ord[1], oz = ord[2];
			for (int i = n - 1; i > 0; i--) {
				final int k = i * 3;
				if (ord[k] != ox || ord[k + 1] != oy || ord[k + 2] != oz) {
					result.setLocation(ord[k] - ox, ord[k + 1] - oy, ord[k + 2] - oz).normalize();
					return result;
				}
			}
			result.setLocation(1, 0, 0);
			return result;
		}
		final IPoint[] p = pts != null ? pts : materializePoints();
		final IPoint origin = p[0];
		for (int i = p.length - 1; i > 0; i--) {
			if (!p[i].equals(origin)) {
				result.setLocation(p[i]).subtract(origin).normalize();
				return result;
			}
		}
		result.setLocation(1, 0, 0);
		return result;
	}

	@Override
	public void applyRotation(final Rotation3D rotation) {
		for (final IPoint point : materializePoints()) { rotation.applyTo(point); }
	}

	@Override
	public void replaceWith(final int i, final double x, final double y, final double z) {
		final IPoint[] pts = this.points;
		final double[] ord = this.ordinates;
		if (pts == null && ord != null) {
			final int k = i * 3;
			if (k < 0 || k + 2 >= ord.length) return;
			ord[k] = x;
			ord[k + 1] = y;
			ord[k + 2] = sanitizeZ(z);
			return;
		}
		final IPoint[] p = pts != null ? pts : materializePoints();
		if (i < 0 || i >= p.length) return;
		p[i].setLocation(x, y, z);
	}

	@Override
	public boolean isHorizontal() {
		final IPoint[] pts = this.points;
		final double[] ord = this.ordinates;
		if (pts == null && ord != null) {
			final double z = ord[2];
			for (int k = 5; k < ord.length; k += 3) { if (ord[k] != z) return false; }
			return true;
		}
		final IPoint[] p = pts != null ? pts : materializePoints();
		final double z = p[0].getZ();
		for (int i = 1; i < p.length; i++) { if (p[i].getZ() != z) return false; }
		return true;
	}

	@Override
	public double getLength() {
		final IPoint[] pts = this.points;
		final double[] ord = this.ordinates;
		if (pts == null && ord != null) {
			double result = 0;
			for (int k = 3; k < ord.length; k += 3) {
				final double dx = ord[k] - ord[k - 3];
				final double dy = ord[k + 1] - ord[k - 2];
				final double dz = ord[k + 2] - ord[k - 1];
				result += Math.sqrt(dx * dx + dy * dy + dz * dz);
			}
			return result;
		}
		final IPoint[] p = pts != null ? pts : materializePoints();
		double result = 0;
		for (int i = 1; i < p.length; i++) { result += p[i].euclidianDistanceTo(p[i - 1]); }
		return result;
	}

	@Override
	public void setAllZ(final double elevation) {
		final IPoint[] pts = this.points;
		final double[] ord = this.ordinates;
		if (pts == null && ord != null) {
			final double z = sanitizeZ(elevation);
			for (int k = 2; k < ord.length; k += 3) { ord[k] = z; }
			return;
		}
		final IPoint[] p = pts != null ? pts : materializePoints();
		for (final IPoint point : p) { point.setZ(elevation); }
	}

	@Override
	public boolean isCoveredBy(final IEnvelope env) {
		final IPoint[] pts = this.points;
		final double[] ord = this.ordinates;
		if (pts == null && ord != null) {
			final double minX = env.getMinX(), maxX = env.getMaxX();
			final double minY = env.getMinY(), maxY = env.getMaxY();
			for (int k = 0; k < ord.length; k += 3) {
				final double x = ord[k], y = ord[k + 1];
				if (x < minX || x > maxX || y < minY || y > maxY) return false;
			}
			return true;
		}
		final IPoint[] p = pts != null ? pts : materializePoints();
		for (final IPoint point : p) { if (!env.covers(point)) return false; }
		return true;
	}

	@Override
	public void visitClockwise(final VertexVisitor v) {
		final IPoint[] pts = this.points;
		final double[] ord = this.ordinates;
		if (pts == null && ord != null) {
			final int n = ord.length / 3;
			final int max = isRingPacked(ord) ? n - 1 : n;
			for (int i = 0, k = 0; i < max; i++, k += 3) { v.process(ord[k], ord[k + 1], ord[k + 2]); }
			return;
		}
		final IPoint[] p = pts != null ? pts : materializePoints();
		final int max = isRing(p) ? p.length - 1 : p.length;
		for (int i = 0; i < max; i++) {
			final IPoint pt = p[i];
			v.process(pt.getX(), pt.getY(), pt.getZ());
		}
	}

	@Override
	public void visitYNegatedCounterClockwise(final VertexVisitor v) {
		final IPoint[] pts = this.points;
		final double[] ord = this.ordinates;
		if (pts == null && ord != null) {
			final int n = ord.length / 3;
			final int max = isRingPacked(ord) ? n - 1 : n;
			for (int i = 0, k = 0; i < max; i++, k += 3) { v.process(ord[k], -ord[k + 1], ord[k + 2]); }
			return;
		}
		final IPoint[] p = pts != null ? pts : materializePoints();
		final int max = isRing(p) ? p.length - 1 : p.length;
		for (int i = 0; i < max; i++) {
			final IPoint pt = p[i];
			v.process(pt.getX(), -pt.getY(), pt.getZ());
		}
	}

	@Override
	public boolean isClockwise() {
		final IPoint[] pts = this.points;
		final double[] ord = this.ordinates;
		if (pts == null && ord != null) return signedAreaPacked(ord) > 0;
		final IPoint[] p = pts != null ? pts : materializePoints();
		return signedArea(p) > 0;
	}

	@Override
	public void completeRing() {
		final IPoint[] pts = this.points;
		final double[] ord = this.ordinates;
		if (pts == null && ord != null) {
			final int len = ord.length;
			ord[len - 3] = ord[0];
			ord[len - 2] = ord[1];
			ord[len - 1] = ord[2];
			return;
		}
		final IPoint[] p = pts != null ? pts : materializePoints();
		p[p.length - 1] = p[0];
	}

	@Override
	public void translateBy(final double x, final double y, final double z) {
		final IPoint[] pts = this.points;
		final double[] ord = this.ordinates;
		if (pts == null && ord != null) {
			final double dz = sanitizeZ(z);
			for (int k = 0; k < ord.length; k += 3) {
				ord[k] += x;
				ord[k + 1] += y;
				ord[k + 2] += dz;
			}
			return;
		}
		final IPoint[] p = pts != null ? pts : materializePoints();
		for (final IPoint pt : p) { pt.add(x, y, z); }
	}

	@Override
	public void ensureClockwiseness() {
		normalizeClockwiseness();
	}

	@Override
	public boolean normalizeClockwiseness() {
		final IPoint[] pts = this.points;
		final double[] ord = this.ordinates;
		if (pts == null && ord != null) {
			if (!isRingPacked(ord)) return false;
			// Strictly negative (< 0) avoids spuriously reversing vertical 3D rings whose XY projection has zero area.
			if (signedAreaPacked(ord) < 0) {
				reversePacked(ord);
				return true;
			}
			return false;
		}
		final IPoint[] p = pts != null ? pts : materializePoints();
		if (!isRing(p)) return false;
		if (signedArea(p) < 0) {
			ArrayUtils.reverse(p);
			this.cachedCoordinateArray = null;
			return true;
		}
		return false;
	}

	@Override
	public boolean equals(final Object object) {
		if (this == object) return true;
		if (!(object instanceof GamaCoordinateSequence other)) return false;
		final int n = size();
		if (n != other.size()) return false;
		for (int i = 0; i < n; i++) {
			if (getX(i) != other.getX(i) || getY(i) != other.getY(i) || getZ(i) != other.getZ(i)) return false;
		}
		return true;
	}

	@Override
	public int hashCode() {
		final IPoint[] pts = this.points;
		final double[] ord = this.ordinates;
		if (pts == null && ord != null) {
			// Matches Arrays.hashCode(IPoint[]) using GamaPoint.hashCode() (= Coordinate.hashCode()) so packed and
			// materialized sequences always produce identical hash codes.
			int arrHash = 1;
			for (int k = 0; k < ord.length; k += 3) {
				int ph = 17;
				ph = 37 * ph + Coordinate.hashCode(ord[k]);
				ph = 37 * ph + Coordinate.hashCode(ord[k + 1]);
				arrHash = 31 * arrHash + ph;
			}
			return arrHash;
		}
		final IPoint[] p = pts != null ? pts : materializePoints();
		return Arrays.hashCode(p);
	}

	@Override
	public IPoint at(final int i) {
		final IPoint[] p = materializePoints();
		if (i >= p.length || i < 0) return null;
		return p[i];
	}

	@Override
	public IPoint[] toPointsArray() {
		return materializePoints();
	}

	@Override
	public void reverse() {
		final IPoint[] pts = this.points;
		final double[] ord = this.ordinates;
		if (pts == null && ord != null) {
			reversePacked(ord);
			return;
		}
		final IPoint[] p = pts != null ? pts : materializePoints();
		ArrayUtils.reverse(p);
		this.cachedCoordinateArray = null;
	}

	@Override
	public IJsonArray serializeToJson(final IJson json) {
		final IJsonArray result = json.array();
		final IPoint work = GamaPointFactory.create();
		for (int i = 0, n = size(); i < n; i++) {
			getCoordinate(i, work);
			result.add(work.serializeToJson(json));
		}
		return result;
	}

}
