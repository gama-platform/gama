/*******************************************************************************************************
 *
 * PolygonTriangulator.java, in gama.ui.display.opengl4, is part of the source code of the GAMA modeling and
 * simulation platform (v.2025-03).
 *
 * (c) 2007-2026 UMI 209 UMMISCO IRD/SU & Partners (IRIT, MIAT, ESPACE-DEV, CTU)
 *
 * Visit https://github.com/gama-platform/gama for license information and contacts.
 *
 ********************************************************************************************************/
package gama.ui.display.opengl4.producer;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.Comparator;
import java.util.List;

import com.google.common.cache.Cache;
import com.google.common.cache.CacheBuilder;
import org.locationtech.jts.geom.CoordinateSequence;
import org.locationtech.jts.geom.LineString;
import org.locationtech.jts.geom.Polygon;

/**
 * Pure-Java polygon triangulator (zero JOGL/GL/SWT dependencies) combining a zero-node convex fast path with a full
 * Mapbox Earcut ear-clipping implementation supporting concave outlines, collinear edges, multiple interior holes, and
 * dominant-plane projection for vertical or tilted 3D polygons.
 *
 * <p>
 * All returned coordinates are in GAMA's Y-negated OpenGL world space ({@code (x, -y, z)}). Triangle winding is
 * consistently counter-clockwise when viewed from {@code +(nx, ny, nz)}.
 * </p>
 */
public final class PolygonTriangulator {

	private static final long MAX_CACHE_WEIGHT_BYTES = 16L * 1024L * 1024L;
	private static final double EPS = 1e-12;
	private static final int Z_ORDER_THRESHOLD = 80;

	/** Dominant right-handed projection plane axis. */
	static final int AXIS_X = 0;
	static final int AXIS_Y = 1;
	static final int AXIS_Z = 2;

	private static final Triangulation EMPTY_TRIANGULATION =
			new Triangulation(new float[0], 0, new int[0], 0, 0f, 0f, 1f);

	/**
	 * Immutable triangulation result in Y-negated world space.
	 *
	 * @param xyz
	 *            packed {@code (x, y, z)} vertex positions ({@code vertexCount * 3} elements used)
	 * @param vertexCount
	 *            number of vertices stored in {@code xyz}
	 * @param indices
	 *            flat triangle index list ({@code indexCount} elements used, multiple of 3)
	 * @param indexCount
	 *            number of valid indices
	 * @param nx
	 *            unit polygon normal X (aligned with CCW triangle winding)
	 * @param ny
	 *            unit polygon normal Y (aligned with CCW triangle winding)
	 * @param nz
	 *            unit polygon normal Z (aligned with CCW triangle winding)
	 */
	public record Triangulation(float[] xyz, int vertexCount, int[] indices, int indexCount, float nx, float ny,
			float nz) {
	}

	/**
	 * Cached triangulation entry retaining dominant-plane projection bounds for planar UV generation and original
	 * winding flags for polyhedron extrusion.
	 */
	record Result(Triangulation triangulation, int axis, float minU, float minV, float widthU, float heightV,
			boolean normalNegated, boolean outerOriginallyCcw, boolean[] holesOriginallyCcw, int[] ringStarts,
			int[] ringCounts) {
	}

	private static final class CoordKey {
		final double[] data;
		final int hash;

		CoordKey(final double[] data) {
			this.data = data;
			this.hash = Arrays.hashCode(data);
		}

		int byteWeight() { return 64 + data.length * Double.BYTES; }

		@Override
		public int hashCode() { return hash; }

		@Override
		public boolean equals(final Object other) {
			return other instanceof CoordKey key && Arrays.equals(data, key.data);
		}
	}

	private static final class Node {
		final int i;
		final double x;
		final double y;
		Node prev;
		Node next;
		int z;
		Node prevZ;
		Node nextZ;
		boolean steiner;

		Node(final int i, final double x, final double y) {
			this.i = i;
			this.x = x;
			this.y = y;
		}
	}

	private static final class IntBuf {
		int[] data;
		int size;

		IntBuf(final int initialCap) {
			this.data = new int[Math.max(12, initialCap)];
		}

		void addTri(final int a, final int b, final int c) {
			if (size + 3 > data.length) {
				data = Arrays.copyOf(data, Math.max(size + 3, data.length * 2));
			}
			data[size++] = a;
			data[size++] = b;
			data[size++] = c;
		}

		int[] toArray() { return size == data.length ? data : Arrays.copyOf(data, size); }
	}

	private final Cache<CoordKey, Result> cache = CacheBuilder.newBuilder()
			.maximumWeight(MAX_CACHE_WEIGHT_BYTES)
			.weigher((final CoordKey key, final Result value) -> {
				final Triangulation t = value.triangulation();
				return key.byteWeight() + 96 + t.xyz().length * Float.BYTES + t.indices().length * Integer.BYTES;
			})
			.build();

	/**
	 * Triangulates a JTS polygon (with optional holes) in Y-negated OpenGL world space.
	 *
	 * @param polygon
	 *            source polygon (may be {@code null} or degenerate)
	 * @return triangulation with CCW triangle winding aligned to {@code (nx, ny, nz)}
	 */
	public Triangulation triangulate(final Polygon polygon) {
		final Result result = triangulateInternal(polygon);
		return result == null ? EMPTY_TRIANGULATION : result.triangulation();
	}

	/** Clears the bounded triangulation cache. */
	public void clear() {
		cache.invalidateAll();
	}

	/**
	 * Package-private entry point exposing cached planar UV bounds and ring boundaries for {@link GeometryEncoder}.
	 */
	Result triangulateInternal(final Polygon polygon) {
		if (polygon == null || polygon.isEmpty()) return null;
		final LineString exterior = polygon.getExteriorRing();
		if (exterior == null || exterior.getNumPoints() < 4) return null;

		final int rawHoleCount = polygon.getNumInteriorRing();
		final int[] ringStarts = new int[1 + rawHoleCount];
		final int[] ringCounts = new int[1 + rawHoleCount];

		// Collect unique open-ring coordinates in Y-negated space into a single key/working array.
		int totalPts = exterior.getNumPoints();
		for (int h = 0; h < rawHoleCount; h++) {
			totalPts += polygon.getInteriorRingN(h).getNumPoints();
		}

		final double[] rawCoords = new double[totalPts * 3];
		int writeVert = 0;
		final int extCount = appendOpenRingYNegated(exterior.getCoordinateSequence(), rawCoords, writeVert);
		if (extCount < 3) return null;
		ringStarts[0] = 0;
		ringCounts[0] = extCount;
		writeVert += extCount;

		int validRings = 1;
		for (int h = 0; h < rawHoleCount; h++) {
			final LineString hole = polygon.getInteriorRingN(h);
			if (hole == null || hole.getNumPoints() < 4) continue;
			final int hCount = appendOpenRingYNegated(hole.getCoordinateSequence(), rawCoords, writeVert);
			if (hCount < 3) continue;
			ringStarts[validRings] = writeVert;
			ringCounts[validRings] = hCount;
			writeVert += hCount;
			validRings++;
		}

		final double[] keyBuf = new double[1 + validRings + writeVert * 3];
		keyBuf[0] = validRings;
		for (int i = 0; i < validRings; i++) {
			keyBuf[1 + i] = ringCounts[i];
		}
		System.arraycopy(rawCoords, 0, keyBuf, 1 + validRings, writeVert * 3);
		final CoordKey key = new CoordKey(keyBuf);

		final Result cached = cache.getIfPresent(key);
		if (cached != null) return cached;

		final int[] finalStarts = validRings == ringStarts.length ? ringStarts : Arrays.copyOf(ringStarts, validRings);
		final int[] finalCounts = validRings == ringCounts.length ? ringCounts : Arrays.copyOf(ringCounts, validRings);
		final Result computed = computeTriangulation(rawCoords, writeVert, finalStarts, finalCounts);
		cache.put(key, computed);
		return computed;
	}

	private static int appendOpenRingYNegated(final CoordinateSequence seq, final double[] out, final int baseVert) {
		final int n = seq.size();
		if (n < 3) return 0;
		int count = 0;
		for (int i = 0; i < n; i++) {
			final double x = seq.getX(i);
			final double y = -seq.getY(i);
			final double rawZ = seq.getZ(i);
			final double z = Double.isNaN(rawZ) ? 0d : rawZ;
			if (count > 0) {
				final int prev = (baseVert + count - 1) * 3;
				if (Math.abs(x - out[prev]) <= EPS && Math.abs(y - out[prev + 1]) <= EPS
						&& Math.abs(z - out[prev + 2]) <= EPS) {
					continue;
				}
			}
			final int dst = (baseVert + count) * 3;
			out[dst] = x;
			out[dst + 1] = y;
			out[dst + 2] = z;
			count++;
		}
		while (count > 1) {
			final int first = baseVert * 3;
			final int last = (baseVert + count - 1) * 3;
			if (Math.abs(out[first] - out[last]) <= EPS && Math.abs(out[first + 1] - out[last + 1]) <= EPS
					&& Math.abs(out[first + 2] - out[last + 2]) <= EPS) {
				count--;
			} else {
				break;
			}
		}
		return count;
	}

	private static Result computeTriangulation(final double[] coords, final int vertexCount, final int[] ringStarts,
			final int[] ringCounts) {
		final int extCount = ringCounts[0];

		// 1. Compute Newell normal of the exterior ring.
		double nx = 0d;
		double ny = 0d;
		double nz = 0d;
		for (int i = 0; i < extCount; i++) {
			final int a = i * 3;
			final int b = ((i + 1) == extCount ? 0 : i + 1) * 3;
			final double x0 = coords[a];
			final double y0 = coords[a + 1];
			final double z0 = coords[a + 2];
			final double x1 = coords[b];
			final double y1 = coords[b + 1];
			final double z1 = coords[b + 2];
			nx += (y0 - y1) * (z0 + z1);
			ny += (z0 - z1) * (x0 + x1);
			nz += (x0 - x1) * (y0 + y1);
		}
		final double nLen = Math.sqrt(nx * nx + ny * ny + nz * nz);
		if (nLen <= EPS || !Double.isFinite(nLen)) {
			nx = 0d;
			ny = 0d;
			nz = 1d;
		} else {
			nx /= nLen;
			ny /= nLen;
			nz /= nLen;
		}

		// 2. Choose dominant right-handed 2D projection plane:
		//    AXIS_Z -> (x, y), AXIS_Y -> (z, x), AXIS_X -> (y, z).
		final double ax = Math.abs(nx);
		final double ay = Math.abs(ny);
		final double az = Math.abs(nz);
		final int axis;
		final boolean negateNormal;
		if (az >= ax && az >= ay) {
			axis = AXIS_Z;
			negateNormal = nz < 0d;
		} else if (ay >= ax) {
			axis = AXIS_Y;
			negateNormal = ny < 0d;
		} else {
			axis = AXIS_X;
			negateNormal = nx < 0d;
		}
		// Keep (nx, ny, nz) aligned with positive orientation of the chosen projection plane so CCW 2D ears yield
		// CCW 3D triangles facing +(nx, ny, nz) (and flat XY polygons face +Z in GL right-handed space).
		if (negateNormal) {
			nx = -nx;
			ny = -ny;
			nz = -nz;
		}

		final double[] uv = new double[vertexCount * 2];
		double minU = Double.POSITIVE_INFINITY;
		double minV = Double.POSITIVE_INFINITY;
		double maxU = Double.NEGATIVE_INFINITY;
		double maxV = Double.NEGATIVE_INFINITY;
		for (int i = 0; i < vertexCount; i++) {
			final int src = i * 3;
			final double u = projectU(axis, coords[src], coords[src + 1], coords[src + 2]);
			final double v = projectV(axis, coords[src], coords[src + 1], coords[src + 2]);
			uv[i * 2] = u;
			uv[i * 2 + 1] = v;
			if (i < extCount) {
				if (u < minU) minU = u;
				if (v < minV) minV = v;
				if (u > maxU) maxU = u;
				if (v > maxV) maxV = v;
			}
		}

		final float[] xyz = new float[vertexCount * 3];
		for (int i = 0; i < vertexCount * 3; i++) {
			xyz[i] = (float) coords[i];
		}

		final double extArea2 = ringSignedArea2(uv, 0, extCount);
		final boolean outerOriginallyCcw = extArea2 >= 0d;
		final int holeCount = ringStarts.length - 1;
		final boolean[] holesOriginallyCcw = new boolean[holeCount];
		for (int h = 0; h < holeCount; h++) {
			holesOriginallyCcw[h] = ringSignedArea2(uv, ringStarts[h + 1], ringCounts[h + 1]) >= 0d;
		}

		final double widthU = maxU - minU;
		final double heightV = maxV - minV;

		// 3. Convex fast path (<= 5 exterior vertices, no holes, zero Node allocation).
		if (holeCount == 0 && extCount <= 5 && Math.abs(extArea2) > EPS && isConvex(uv, extCount, outerOriginallyCcw)) {
			final int triCount = extCount - 2;
			final int[] indices = new int[triCount * 3];
			int k = 0;
			if (outerOriginallyCcw) {
				for (int i = 1; i < extCount - 1; i++) {
					indices[k++] = 0;
					indices[k++] = i;
					indices[k++] = i + 1;
				}
			} else {
				for (int i = 1; i < extCount - 1; i++) {
					indices[k++] = 0;
					indices[k++] = i + 1;
					indices[k++] = i;
				}
			}
			final Triangulation tri = new Triangulation(xyz, vertexCount, indices, indices.length, (float) nx,
					(float) ny, (float) nz);
			return new Result(tri, axis, (float) minU, (float) minV, (float) widthU, (float) heightV, negateNormal,
					outerOriginallyCcw, holesOriginallyCcw, ringStarts, ringCounts);
		}

		// 4. General Mapbox Earcut path (outer ring CCW, holes CW).
		final IntBuf triangles = new IntBuf((vertexCount + holeCount * 2) * 3);
		Node outerNode = linkedList(uv, 0, extCount, true);
		if (outerNode != null && outerNode.next != outerNode.prev) {
			if (holeCount > 0) {
				outerNode = eliminateHoles(uv, ringStarts, ringCounts, outerNode);
			}

			double zMinX = 0d;
			double zMinY = 0d;
			double invSize = 0d;
			if (vertexCount > Z_ORDER_THRESHOLD) {
				zMinX = minU;
				zMinY = minV;
				final double maxSpan = Math.max(widthU, heightV);
				invSize = maxSpan > 0d ? 32767d / maxSpan : 0d;
			}

			earcutLinked(outerNode, triangles, zMinX, zMinY, invSize, 0);
		}

		final int[] indices = triangles.toArray();
		final Triangulation tri = new Triangulation(xyz, vertexCount, indices, triangles.size, (float) nx, (float) ny,
				(float) nz);
		return new Result(tri, axis, (float) minU, (float) minV, (float) widthU, (float) heightV, negateNormal,
				outerOriginallyCcw, holesOriginallyCcw, ringStarts, ringCounts);
	}

	static double projectU(final int axis, final double x, final double y, final double z) {
		return switch (axis) {
			case AXIS_Z -> x;
			case AXIS_Y -> z;
			default -> y;
		};
	}

	static double projectV(final int axis, final double x, final double y, final double z) {
		return switch (axis) {
			case AXIS_Z -> y;
			case AXIS_Y -> x;
			default -> z;
		};
	}

	private static boolean isConvex(final double[] uv, final int count, final boolean ccw) {
		if (count < 3) return false;
		final double sign = ccw ? 1d : -1d;
		for (int i = 0; i < count; i++) {
			final int a = i * 2;
			final int b = ((i + 1) == count ? 0 : i + 1) * 2;
			final int c = ((i + 2) >= count ? i + 2 - count : i + 2) * 2;
			final double cross = (uv[b] - uv[a]) * (uv[c + 1] - uv[a + 1])
					- (uv[b + 1] - uv[a + 1]) * (uv[c] - uv[a]);
			if (cross * sign < -EPS) return false;
		}
		return true;
	}

	/** Computes twice the signed area in (u, v); positive means CCW. */
	private static double ringSignedArea2(final double[] uv, final int startVert, final int count) {
		double sum = 0d;
		final int endVert = startVert + count;
		for (int i = startVert, j = endVert - 1; i < endVert; j = i++) {
			sum += (uv[j * 2] - uv[i * 2]) * (uv[i * 2 + 1] + uv[j * 2 + 1]);
		}
		return sum;
	}

	// -------------------------------------------------------------------------
	// Mapbox Earcut implementation (CCW outer ring, CW hole rings in (u, v))
	// -------------------------------------------------------------------------

	private static Node linkedList(final double[] uv, final int startVert, final int count, final boolean wantCcw) {
		Node last = null;
		final boolean isCcw = ringSignedArea2(uv, startVert, count) > 0d;
		if (wantCcw == isCcw) {
			for (int i = 0; i < count; i++) {
				final int vi = startVert + i;
				last = insertNode(vi, uv[vi * 2], uv[vi * 2 + 1], last);
			}
		} else {
			for (int i = count - 1; i >= 0; i--) {
				final int vi = startVert + i;
				last = insertNode(vi, uv[vi * 2], uv[vi * 2 + 1], last);
			}
		}
		if (last != null && equals(last, last.next)) {
			removeNode(last);
			last = last.next;
		}
		return last;
	}

	private static Node filterPoints(final Node start, final Node endNode) {
		if (start == null) return null;
		Node end = endNode != null ? endNode : start;
		Node p = start;
		boolean again;
		do {
			again = false;
			if (!p.steiner && (equals(p, p.next) || area(p.prev, p, p.next) == 0d)) {
				removeNode(p);
				p = end = p.prev;
				if (p == p.next) break;
				again = true;
			} else {
				p = p.next;
			}
		} while (again || p != end);
		return end;
	}

	private static void earcutLinked(final Node startEar, final IntBuf triangles, final double minX, final double minY,
			final double invSize, final int pass) {
		Node ear = startEar;
		if (ear == null) return;

		if (pass == 0 && invSize != 0d) {
			indexCurve(ear, minX, minY, invSize);
		}

		Node stop = ear;
		// Ear-clipping on an N-vertex concave ring can legitimately scan O(N^2) reflex vertices across all ears;
		// a linear N*4 cap aborts mid-polygon and drops triangles on circular arcs/donuts.
		final long nodeCount = countNodes(ear);
		long maxIters = nodeCount * (nodeCount + 1L) + 16L;
		while (ear.prev != ear.next && maxIters-- > 0L) {
			final Node prev = ear.prev;
			final Node next = ear.next;
			final boolean isEarResult = invSize != 0d ? isEarHashed(ear, minX, minY, invSize) : isEar(ear);
			if (isEarResult) {
				triangles.addTri(prev.i, ear.i, next.i);
				removeNode(ear);
				// Skipping to the next vertex reduces sliver triangles.
				ear = next.next;
				stop = next.next;
				continue;
			}
			ear = next;
			if (ear == stop) {
				if (pass == 0) {
					earcutLinked(filterPoints(ear, null), triangles, minX, minY, invSize, 1);
				} else if (pass == 1) {
					ear = cureLocalIntersections(filterPoints(ear, null), triangles);
					earcutLinked(ear, triangles, minX, minY, invSize, 2);
				} else if (pass == 2) {
					splitEarcut(ear, triangles, minX, minY, invSize);
				}
				break;
			}
		}
	}

	private static int countNodes(final Node start) {
		int c = 0;
		Node p = start;
		do {
			c++;
			p = p.next;
		} while (p != start && c < 1_000_000);
		return c;
	}

	private static boolean isEar(final Node ear) {
		final Node a = ear.prev;
		final Node b = ear;
		final Node c = ear.next;
		if (area(a, b, c) >= 0d) return false; // reflex

		final double ax = a.x, bx = b.x, cx = c.x;
		final double ay = a.y, by = b.y, cy = c.y;
		final double x0 = Math.min(ax, Math.min(bx, cx));
		final double y0 = Math.min(ay, Math.min(by, cy));
		final double x1 = Math.max(ax, Math.max(bx, cx));
		final double y1 = Math.max(ay, Math.max(by, cy));

		Node p = c.next;
		while (p != a) {
			if (p.x >= x0 && p.x <= x1 && p.y >= y0 && p.y <= y1
					&& pointInTriangleExceptFirst(ax, ay, bx, by, cx, cy, p.x, p.y)
					&& area(p.prev, p, p.next) >= 0d) {
				return false;
			}
			p = p.next;
		}
		return true;
	}

	private static boolean isEarHashed(final Node ear, final double minX, final double minY, final double invSize) {
		final Node a = ear.prev;
		final Node b = ear;
		final Node c = ear.next;
		if (area(a, b, c) >= 0d) return false;

		final double ax = a.x, bx = b.x, cx = c.x;
		final double ay = a.y, by = b.y, cy = c.y;
		final double x0 = Math.min(ax, Math.min(bx, cx));
		final double y0 = Math.min(ay, Math.min(by, cy));
		final double x1 = Math.max(ax, Math.max(bx, cx));
		final double y1 = Math.max(ay, Math.max(by, cy));

		final int minZ = zOrder(x0, y0, minX, minY, invSize);
		final int maxZ = zOrder(x1, y1, minX, minY, invSize);

		Node p = ear.prevZ;
		Node n = ear.nextZ;

		while (p != null && p.z >= minZ && n != null && n.z <= maxZ) {
			if (p.x >= x0 && p.x <= x1 && p.y >= y0 && p.y <= y1 && p != a && p != c
					&& pointInTriangleExceptFirst(ax, ay, bx, by, cx, cy, p.x, p.y)
					&& area(p.prev, p, p.next) >= 0d) {
				return false;
			}
			p = p.prevZ;

			if (n.x >= x0 && n.x <= x1 && n.y >= y0 && n.y <= y1 && n != a && n != c
					&& pointInTriangleExceptFirst(ax, ay, bx, by, cx, cy, n.x, n.y)
					&& area(n.prev, n, n.next) >= 0d) {
				return false;
			}
			n = n.nextZ;
		}
		while (p != null && p.z >= minZ) {
			if (p.x >= x0 && p.x <= x1 && p.y >= y0 && p.y <= y1 && p != a && p != c
					&& pointInTriangleExceptFirst(ax, ay, bx, by, cx, cy, p.x, p.y)
					&& area(p.prev, p, p.next) >= 0d) {
				return false;
			}
			p = p.prevZ;
		}
		while (n != null && n.z <= maxZ) {
			if (n.x >= x0 && n.x <= x1 && n.y >= y0 && n.y <= y1 && n != a && n != c
					&& pointInTriangleExceptFirst(ax, ay, bx, by, cx, cy, n.x, n.y)
					&& area(n.prev, n, n.next) >= 0d) {
				return false;
			}
			n = n.nextZ;
		}
		return true;
	}

	private static Node cureLocalIntersections(final Node startInput, final IntBuf triangles) {
		Node start = startInput;
		if (start == null) return null;
		Node p = start;
		do {
			final Node a = p.prev;
			final Node b = p.next.next;
			if (!equals(a, b) && intersects(a, p, p.next, b) && locallyInside(a, b) && locallyInside(b, a)) {
				triangles.addTri(a.i, p.i, b.i);
				removeNode(p);
				removeNode(p.next);
				p = start = b;
			}
			p = p.next;
		} while (p != start);
		return filterPoints(p, null);
	}

	private static void splitEarcut(final Node start, final IntBuf triangles, final double minX, final double minY,
			final double invSize) {
		Node a = start;
		do {
			Node b = a.next.next;
			while (b != a.prev) {
				if (a.i != b.i && isValidDiagonal(a, b)) {
					Node c = splitPolygon(a, b);
					a = filterPoints(a, a.next);
					c = filterPoints(c, c.next);
					earcutLinked(a, triangles, minX, minY, invSize, 0);
					earcutLinked(c, triangles, minX, minY, invSize, 0);
					return;
				}
				b = b.next;
			}
			a = a.next;
		} while (a != start);
	}

	private static Node eliminateHoles(final double[] uv, final int[] ringStarts, final int[] ringCounts,
			final Node outerInput) {
		final List<Node> queue = new ArrayList<>(ringStarts.length - 1);
		for (int r = 1; r < ringStarts.length; r++) {
			final Node list = linkedList(uv, ringStarts[r], ringCounts[r], false);
			if (list != null) {
				if (list == list.next) {
					list.steiner = true;
				}
				queue.add(getLeftmost(list));
			}
		}
		queue.sort(Comparator.comparingDouble((final Node n) -> n.x).thenComparingDouble((final Node n) -> n.y)
				.thenComparingDouble(PolygonTriangulator::holeSlope));

		Node outerNode = outerInput;
		for (final Node hole : queue) {
			outerNode = eliminateHole(hole, outerNode);
		}
		return outerNode;
	}

	private static double holeSlope(final Node n) {
		final double dx = n.next.x - n.x;
		return dx == 0d ? Double.POSITIVE_INFINITY : (n.next.y - n.y) / dx;
	}

	private static Node eliminateHole(final Node hole, final Node outerNode) {
		final Node bridge = findHoleBridge(hole, outerNode);
		if (bridge == null) return outerNode;
		final Node bridgeReverse = splitPolygon(bridge, hole);
		filterPoints(bridgeReverse, bridgeReverse.next);
		return filterPoints(bridge, bridge.next);
	}

	private static Node findHoleBridge(final Node hole, final Node outerNode) {
		Node p = outerNode;
		final double hx = hole.x;
		final double hy = hole.y;
		double qx = Double.NEGATIVE_INFINITY;
		Node m = null;

		if (equals(hole, p)) return p;

		// Shoot horizontal ray left from hole's leftmost point to the closest outer segment.
		do {
			if (equals(hole, p.next)) return p.next;
			if (hy <= p.y && hy >= p.next.y && p.next.y != p.y) {
				final double x = p.x + (hy - p.y) * (p.next.x - p.x) / (p.next.y - p.y);
				if (x <= hx && x > qx) {
					qx = x;
					m = p.x < p.next.x ? p : p.next;
					if (x == hx) return m;
				}
			}
			p = p.next;
		} while (p != outerNode);

		if (m == null) return null;

		final Node stop = m;
		final double mx = m.x;
		final double my = m.y;
		double tanMin = Double.POSITIVE_INFINITY;
		p = m;
		do {
			if (hx >= p.x && p.x >= mx && hx != p.x
					&& pointInTriangle(hy < my ? hx : qx, hy, mx, my, hy < my ? qx : hx, hy, p.x, p.y)) {
				final double tan = Math.abs(hy - p.y) / (hx - p.x);
				if (locallyInside(p, hole) && (tan < tanMin
						|| (tan == tanMin && (p.x > m.x || (p.x == m.x && sectorContainsSector(m, p)))))) {
					m = p;
					tanMin = tan;
				}
			}
			p = p.next;
		} while (p != stop);

		return m;
	}

	private static boolean sectorContainsSector(final Node m, final Node p) {
		return area(m.prev, m, p.prev) < 0d && area(p.next, m, m.next) < 0d;
	}

	private static void indexCurve(final Node start, final double minX, final double minY, final double invSize) {
		Node p = start;
		do {
			if (p.z == 0) {
				p.z = zOrder(p.x, p.y, minX, minY, invSize);
			}
			p.prevZ = p.prev;
			p.nextZ = p.next;
			p = p.next;
		} while (p != start);
		p.prevZ.nextZ = null;
		p.prevZ = null;
		sortLinked(p);
	}

	private static Node sortLinked(final Node listInput) {
		Node list = listInput;
		int inSize = 1;
		int numMerges;
		do {
			Node p = list;
			list = null;
			Node tail = null;
			numMerges = 0;

			while (p != null) {
				numMerges++;
				Node q = p;
				int pSize = 0;
				for (int i = 0; i < inSize; i++) {
					pSize++;
					q = q.nextZ;
					if (q == null) break;
				}
				int qSize = inSize;

				while (pSize > 0 || (qSize > 0 && q != null)) {
					final Node e;
					if (pSize != 0 && (qSize == 0 || q == null || p.z <= q.z)) {
						e = p;
						p = p.nextZ;
						pSize--;
					} else {
						e = q;
						q = q.nextZ;
						qSize--;
					}
					if (tail != null) {
						tail.nextZ = e;
					} else {
						list = e;
					}
					e.prevZ = tail;
					tail = e;
				}
				p = q;
			}
			if (tail != null) {
				tail.nextZ = null;
			}
			inSize *= 2;
		} while (numMerges > 1);
		return list;
	}

	private static int zOrder(final double x0, final double y0, final double minX, final double minY,
			final double invSize) {
		int x = Math.clamp((int) ((x0 - minX) * invSize), 0, 32767);
		int y = Math.clamp((int) ((y0 - minY) * invSize), 0, 32767);
		x = (x | (x << 8)) & 0x00FF00FF;
		x = (x | (x << 4)) & 0x0F0F0F0F;
		x = (x | (x << 2)) & 0x33333333;
		x = (x | (x << 1)) & 0x55555555;
		y = (y | (y << 8)) & 0x00FF00FF;
		y = (y | (y << 4)) & 0x0F0F0F0F;
		y = (y | (y << 2)) & 0x33333333;
		y = (y | (y << 1)) & 0x55555555;
		return x | (y << 1);
	}

	private static Node getLeftmost(final Node start) {
		Node p = start;
		Node leftmost = start;
		do {
			if (p.x < leftmost.x || (p.x == leftmost.x && p.y < leftmost.y)) {
				leftmost = p;
			}
			p = p.next;
		} while (p != start);
		return leftmost;
	}

	private static boolean pointInTriangle(final double ax, final double ay, final double bx, final double by,
			final double cx, final double cy, final double px, final double py) {
		return (cx - px) * (ay - py) >= (ax - px) * (cy - py)
				&& (ax - px) * (by - py) >= (bx - px) * (ay - py)
				&& (bx - px) * (cy - py) >= (cx - px) * (by - py);
	}

	private static boolean pointInTriangleExceptFirst(final double ax, final double ay, final double bx,
			final double by, final double cx, final double cy, final double px, final double py) {
		return !(ax == px && ay == py) && pointInTriangle(ax, ay, bx, by, cx, cy, px, py);
	}

	private static boolean isValidDiagonal(final Node a, final Node b) {
		return a.next.i != b.i && a.prev.i != b.i && !intersectsPolygon(a, b)
				&& ((locallyInside(a, b) && locallyInside(b, a) && middleInside(a, b)
						&& (area(a.prev, a, b.prev) != 0d || area(a, b.prev, b) != 0d))
						|| (equals(a, b) && area(a.prev, a, a.next) > 0d && area(b.prev, b, b.next) > 0d));
	}

	/** Signed twice-area matching Mapbox Earcut convention (negative = valid convex ear in CCW outer ring). */
	private static double area(final Node p, final Node q, final Node r) {
		return (q.y - p.y) * (r.x - q.x) - (q.x - p.x) * (r.y - q.y);
	}

	private static boolean equals(final Node p1, final Node p2) {
		return p1.x == p2.x && p1.y == p2.y;
	}

	private static boolean intersects(final Node p1, final Node q1, final Node p2, final Node q2) {
		final int o1 = sign(area(p1, q1, p2));
		final int o2 = sign(area(p1, q1, q2));
		final int o3 = sign(area(p2, q2, p1));
		final int o4 = sign(area(p2, q2, q1));
		if (o1 != o2 && o3 != o4) return true;
		if (o1 == 0 && onSegment(p1, p2, q1)) return true;
		if (o2 == 0 && onSegment(p1, q2, q1)) return true;
		if (o3 == 0 && onSegment(p2, p1, q2)) return true;
		return o4 == 0 && onSegment(p2, q1, q2);
	}

	private static boolean onSegment(final Node p, final Node q, final Node r) {
		return q.x <= Math.max(p.x, r.x) && q.x >= Math.min(p.x, r.x)
				&& q.y <= Math.max(p.y, r.y) && q.y >= Math.min(p.y, r.y);
	}

	private static int sign(final double num) {
		return num > 0d ? 1 : num < 0d ? -1 : 0;
	}

	private static boolean intersectsPolygon(final Node a, final Node b) {
		Node p = a;
		do {
			if (p.i != a.i && p.next.i != a.i && p.i != b.i && p.next.i != b.i
					&& intersects(p, p.next, a, b)) {
				return true;
			}
			p = p.next;
		} while (p != a);
		return false;
	}

	private static boolean locallyInside(final Node a, final Node b) {
		return area(a.prev, a, a.next) < 0d
				? area(a, b, a.next) >= 0d && area(a, a.prev, b) >= 0d
				: area(a, b, a.prev) < 0d || area(a, a.next, b) < 0d;
	}

	private static boolean middleInside(final Node a, final Node b) {
		Node p = a;
		boolean inside = false;
		final double px = (a.x + b.x) * 0.5d;
		final double py = (a.y + b.y) * 0.5d;
		do {
			if (((p.y > py) != (p.next.y > py)) && p.next.y != p.y
					&& px < (p.next.x - p.x) * (py - p.y) / (p.next.y - p.y) + p.x) {
				inside = !inside;
			}
			p = p.next;
		} while (p != a);
		return inside;
	}

	private static Node splitPolygon(final Node a, final Node b) {
		final Node a2 = new Node(a.i, a.x, a.y);
		final Node b2 = new Node(b.i, b.x, b.y);
		final Node an = a.next;
		final Node bp = b.prev;

		a.next = b;
		b.prev = a;

		a2.next = an;
		an.prev = a2;

		b2.next = a2;
		a2.prev = b2;

		bp.next = b2;
		b2.prev = bp;

		return b2;
	}

	private static Node insertNode(final int i, final double x, final double y, final Node last) {
		final Node p = new Node(i, x, y);
		if (last == null) {
			p.prev = p;
			p.next = p;
		} else {
			p.next = last.next;
			p.prev = last;
			last.next.prev = p;
			last.next = p;
		}
		return p;
	}

	private static void removeNode(final Node p) {
		p.next.prev = p.prev;
		p.prev.next = p.next;
		if (p.prevZ != null) p.prevZ.nextZ = p.nextZ;
		if (p.nextZ != null) p.nextZ.prevZ = p.prevZ;
	}
}
