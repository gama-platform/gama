/*******************************************************************************************************
 *
 * PolygonTessellationCache.java, in gama.ui.display.opengl, is part of the source code of the GAMA modeling and
 * simulation platform.
 *
 * (c) 2007-2026 UMI 209 UMMISCO IRD/SU & Partners (IRIT, MIAT, ESPACE-DEV, CTU)
 *
 * Visit https://github.com/gama-platform/gama for license information and contacts.
 *
 ********************************************************************************************************/
package gama.ui.display.opengl.renderer.caches;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.HashMap;
import java.util.IdentityHashMap;
import java.util.List;
import java.util.Map;

import org.locationtech.jts.geom.Polygon;

import com.google.common.cache.Cache;
import com.google.common.cache.CacheBuilder;
import com.jogamp.opengl.GL;
import com.jogamp.opengl.glu.GLU;
import com.jogamp.opengl.glu.GLUtessellator;

import gama.api.utils.geometry.GamaCoordinateSequenceFactory;
import gama.api.utils.geometry.ICoordinates;
import gama.dev.DEBUG;
import gama.ui.display.opengl.ITesselator;
import gama.ui.display.opengl.renderer.RenderDiagnostics;

/**
 * Renderer-local CPU tessellations. Keys snapshot every contour, including Z, rather than retaining mutable JTS
 * geometries. Drawing state and texture coordinates are deliberately applied only when replaying the primitives.
 */
public final class PolygonTessellationCache implements ITesselator {

	// Precomputed single-ring signatures up to 2048 vertices to avoid per-frame String concatenation on complex GIS polygons.
	private static final String[] SINGLE_RING_SIGNATURES = new String[2048];
	static {
		for (int i = 0; i < SINGLE_RING_SIGNATURES.length; i++) { SINGLE_RING_SIGNATURES[i] = "1;" + i; }
	}

	private static final class Contours {

		/** Flat packed {@code [x0, y0, z0, ...]} ordinate arrays per ring (avoids per-vertex {@code double[3]} &amp; {@code ArrayList} allocations). */
		double[][] rings;
		/** Active element count in {@code rings[0]} (equals {@code rings[0].length} for immutable stored keys; {@code <=} for the reusable probe key). */
		int extLen;
		int hash;
		/** Structural signature (ring count and per-ring point counts) used to match translated copies. */
		String signature;

		private static double sanitizeZ(final double z) {
			return Double.isNaN(z) ? 0.0d : z;
		}

		private static int ringVertexCount(final ICoordinates coords) {
			final int n = coords.size();
			if (n <= 0) return 0;
			final boolean isRing = n >= 4 && coords.getX(0) == coords.getX(n - 1)
					&& coords.getY(0) == coords.getY(n - 1)
					&& sanitizeZ(coords.getZ(0)) == sanitizeZ(coords.getZ(n - 1));
			return isRing ? n - 1 : n;
		}

		private static int fillRing(final ICoordinates coords, final boolean negateY, final double[] out) {
			final int max = ringVertexCount(coords);
			if (negateY) {
				for (int i = 0, k = 0; i < max; i++, k += 3) {
					out[k] = coords.getX(i);
					out[k + 1] = -coords.getY(i);
					out[k + 2] = sanitizeZ(coords.getZ(i));
				}
			} else {
				for (int i = 0, k = 0; i < max; i++, k += 3) {
					out[k] = coords.getX(i);
					out[k + 1] = coords.getY(i);
					out[k + 2] = sanitizeZ(coords.getZ(i));
				}
			}
			return max * 3;
		}

		private static double[] snapshotRing(final ICoordinates coords, final boolean negateY) {
			final int max = ringVertexCount(coords);
			if (max <= 0) return new double[0];
			final double[] out = new double[max * 3];
			fillRing(coords, negateY, out);
			return out;
		}

		private static int hashSlice(final double[] a, final int len) {
			int h = 1;
			for (int i = 0; i < len; i++) { h = 31 * h + Double.hashCode(a[i]); }
			return h;
		}

		/** Reusable single-ring probe key constructor (owned only by the render thread). */
		Contours() {
			this.rings = new double[][] { new double[64 * 3] };
			this.extLen = 0;
			this.hash = 32;
			this.signature = SINGLE_RING_SIGNATURES[0];
		}

		/** Immutable single-ring key constructor from an already-owned exact-length ring array. */
		Contours(final double[] ownedExtRing, final int hash, final String signature) {
			this.rings = new double[][] { ownedExtRing };
			this.extLen = ownedExtRing.length;
			this.hash = hash;
			this.signature = signature;
		}

		/** Refreshes this single-ring probe key in-place without allocating a {@code double[]} when capacity suffices. */
		void resetSingleRing(final ICoordinates exterior) {
			final int max = ringVertexCount(exterior);
			final int len = max * 3;
			double[] buf = rings[0];
			if (buf.length < len) {
				buf = new double[Math.max(len, buf.length << 1)];
				rings[0] = buf;
			}
			if (len > 0) {
				for (int i = 0, k = 0; i < max; i++, k += 3) {
					buf[k] = exterior.getX(i);
					buf[k + 1] = exterior.getY(i);
					buf[k + 2] = sanitizeZ(exterior.getZ(i));
				}
			}
			this.extLen = len;
			this.hash = hashSlice(buf, len) + 31;
			this.signature = max < SINGLE_RING_SIGNATURES.length ? SINGLE_RING_SIGNATURES[max] : "1;" + max;
		}

		/** Creates an immutable deep copy of a single-ring probe key for storage in caches. */
		Contours copyOwnedSingleRing() {
			return new Contours(Arrays.copyOf(rings[0], extLen), hash, signature);
		}

		Contours(final Polygon polygon, final ICoordinates exterior) {
			final int holeCount = polygon.getNumInteriorRing();
			final double[] extRing = snapshotRing(exterior, false);
			this.extLen = extRing.length;
			if (holeCount == 0) {
				rings = new double[][] { extRing };
				hash = hashSlice(extRing, extRing.length) + 31;
				final int vCount = extRing.length / 3;
				signature = vCount < SINGLE_RING_SIGNATURES.length
						? SINGLE_RING_SIGNATURES[vCount] : "1;" + vCount;
			} else {
				final double[][] all = new double[1 + holeCount][];
				all[0] = extRing;
				int h = 31 + hashSlice(extRing, extRing.length);
				final StringBuilder sb = new StringBuilder(16 + 8 * all.length);
				sb.append(all.length).append(';').append(extRing.length / 3);
				for (int i = 0; i < holeCount; i++) {
					final double[] holeRing =
							snapshotRing(GamaCoordinateSequenceFactory.pointsOf(polygon.getInteriorRingN(i)), true);
					all[i + 1] = holeRing;
					h = 31 * h + hashSlice(holeRing, holeRing.length);
					sb.append(';').append(holeRing.length / 3);
				}
				rings = all;
				hash = h;
				signature = sb.toString();
			}
		}

		@Override
		public int hashCode() { return hash; }

		@Override
		public boolean equals(final Object other) {
			if (this == other) return true;
			if (!(other instanceof Contours c) || hash != c.hash || rings.length != c.rings.length
					|| extLen != c.extLen)
				return false;
			if (!Arrays.equals(rings[0], 0, extLen, c.rings[0], 0, c.extLen)) return false;
			for (int i = 1; i < rings.length; i++) {
				if (!Arrays.equals(rings[i], c.rings[i])) return false;
			}
			return true;
		}
	}

	private record Primitive(int type, double[] vertices) {}

	public static final class Tessellation {
		private final Primitive[] primitives;
		private final int weight;
		private final boolean cacheable;
		/** Translation applied when replaying the primitives; zero for meshes tessellated at final coordinates. */
		private final double offsetX, offsetY, offsetZ;

		private Tessellation(final Primitive[] primitives, final int weight, final boolean cacheable) {
			this.primitives = primitives;
			this.weight = weight;
			this.cacheable = cacheable;
			this.offsetX = this.offsetY = this.offsetZ = 0;
		}

		private Tessellation(final Tessellation base, final double dx, final double dy, final double dz) {
			this.primitives = base.primitives;
			this.weight = base.weight;
			this.cacheable = base.cacheable;
			this.offsetX = dx;
			this.offsetY = dy;
			this.offsetZ = dz;
		}

		public int weight() { return weight; }

		public boolean isCacheable() { return cacheable; }

		/** A view of this mesh replayed at a translated position; the stored primitives are left untouched. */
		private Tessellation translatedBy(final double dx, final double dy, final double dz) {
			return new Tessellation(this, dx, dy, dz);
		}

		public void draw(final ITesselator target) {
			final boolean translated = offsetX != 0 || offsetY != 0 || offsetZ != 0;
			final Primitive[] prims = this.primitives;
			for (int p = 0; p < prims.length; p++) {
				final Primitive primitive = prims[p];
				target.beginDrawing(primitive.type());
				final double[] v = primitive.vertices();
				if (translated) {
					for (int i = 0; i < v.length; i += 3) {
						target.drawVertex(0, v[i] + offsetX, v[i + 1] + offsetY, v[i + 2] + offsetZ);
					}
				} else {
					for (int i = 0; i < v.length; i += 3) {
						target.drawVertex(0, v[i], v[i + 1], v[i + 2]);
					}
				}
				target.endDrawing();
			}
		}
	}

	private final Cache<Contours, Tessellation> meshes = CacheBuilder.newBuilder().maximumWeight(16 * 1024 * 1024)
			.weigher((Contours key, Tessellation mesh) -> mesh.weight()).build();

	/**
	 * Identity-keyed side table so repeated draws of the same polygon instance skip rebuilding the content snapshot
	 * (which walks every coordinate of every ring) on each frame. Geometry instances are normally replaced rather
	 * than mutated in place; a retained instance whose ring structure changed is re-snapshotted. Coordinate-level
	 * in-place edits of a retained instance are not detected, an accepted narrowing of the snapshot guarantee for
	 * the same benign cross-thread race the snapshot itself already has. The table is bounded and cleared wholesale
	 * on overflow, which only costs one re-snapshot per geometry afterwards.
	 */
	private static final int MAX_IDENTITY_ENTRIES = 16384;
	private static final long MAX_IDENTITY_WEIGHT = 16L * 1024 * 1024;

	/** Direct Polygon-identity cache entry avoiding Guava content lookup and {@code Arrays.deepEquals} on static geometries. */
	private static final class IdentityEntry {
		final int interiorCount;
		final Tessellation mesh;

		IdentityEntry(final int interiorCount, final Tessellation mesh) {
			this.interiorCount = interiorCount;
			this.mesh = mesh;
		}
	}

	private final Map<Polygon, IdentityEntry> entriesByIdentity = Collections.synchronizedMap(new IdentityHashMap<>());
	private long identityWeight;

	/**
	 * Translation reuse for moving agents: an agent whose shape does not change but whose position does rebuilds an
	 * identical set of contours translated to the new position every frame. Keeping the most recently tessellated
	 * contours per structural signature lets such a frame replay the existing mesh with an offset applied at draw
	 * time instead of re-tessellating and churning the content cache. Only exact translations (within a rounding
	 * tolerance) are accepted; rotations, scalings and shape edits fail verification and fall back to the regular
	 * path. Like the identity table, this is bounded and cleared wholesale on overflow, which only costs one extra
	 * tessellation per signature afterwards. Only touched from the render thread.
	 */
	private static final class TranslationCandidate {
		final Contours base;
		final Tessellation mesh;

		TranslationCandidate(final Contours base, final Tessellation mesh) {
			this.base = base;
			this.mesh = mesh;
		}
	}

	private static final int MAX_TRANSLATION_ENTRIES = 128;

	private final Map<String, TranslationCandidate> translationCandidates = new HashMap<>();

	/**
	 * The constant offset mapping {@code base} onto {@code moved}, or {@code null} when the two contour sets are not
	 * translations of each other. The offset is derived from the first point and every point of every ring must match
	 * it within a tolerance covering double rounding of the translated coordinates (positions are rebuilt as
	 * base + location each frame, so exact bitwise equality would miss valid translations).
	 */
	private static boolean translationOf(final Contours base, final Contours moved, final double[] outOffset) {
		if (!base.signature.equals(moved.signature)) return false;
		final double[][] a = base.rings;
		final double[][] b = moved.rings;
		if (base.extLen < 3 || moved.extLen < 3 || base.extLen != moved.extLen) return false;
		final double dx = b[0][0] - a[0][0];
		final double dy = b[0][1] - a[0][1];
		final double dz = b[0][2] - a[0][2];
		double tolerance = 1e-6;
		for (int r = 0; r < a.length; r++) {
			final double[] ra = a[r];
			final double[] rb = b[r];
			final int rLen = r == 0 ? base.extLen : ra.length;
			for (int p = 0; p < rLen; p += 3) {
				final double ax = ra[p], ay = ra[p + 1], az = ra[p + 2];
				tolerance = Math.max(tolerance, 1e-9 * (Math.abs(ax) + Math.abs(ay) + Math.abs(az)));
				if (Math.abs(rb[p] - ax - dx) > tolerance) return false;
				if (Math.abs(rb[p + 1] - ay - dy) > tolerance) return false;
				if (Math.abs(rb[p + 2] - az - dz) > tolerance) return false;
			}
		}
		outOffset[0] = dx;
		outOffset[1] = dy;
		outOffset[2] = dz;
		return true;
	}

	private final GLUtessellator tessellator = GLU.gluNewTess();
	private final List<Primitive> primitives = new ArrayList<>();
	private final Contours singleRingProbe = new Contours();
	private final double[] translationOffsetScratch = new double[3];
	private double[] vertices = new double[96];
	private int size, type;
	private boolean failed;

	public PolygonTessellationCache() {
		GLU.gluTessCallback(tessellator, GLU.GLU_TESS_BEGIN, this);
		GLU.gluTessCallback(tessellator, GLU.GLU_TESS_VERTEX, this);
		GLU.gluTessCallback(tessellator, GLU.GLU_TESS_END, this);
		GLU.gluTessCallback(tessellator, GLU.GLU_TESS_ERROR, this);
		GLU.gluTessProperty(tessellator, GLU.GLU_TESS_TOLERANCE, 0.1);
	}

	public void draw(final Polygon polygon, final ICoordinates exterior, final ITesselator target,
			final RenderDiagnostics diagnostics) {
		get(polygon, exterior, diagnostics).draw(target);
	}

	public Tessellation get(final Polygon polygon, final ICoordinates exterior, final RenderDiagnostics diagnostics) {
		final int holes = polygon.getNumInteriorRing();
		final IdentityEntry cached = entriesByIdentity.get(polygon);
		if (cached != null && cached.interiorCount == holes) {
			diagnostics.polygonCacheLookup(true);
			return cached.mesh;
		}
		// Reuse a scratch Contours key for hole-free polygons so translation hits and exact content cache hits
		// allocate zero double[] ring buffers; only copyOwnedSingleRing() allocates on a cache miss.
		final boolean useProbe = holes == 0;
		final Contours probe;
		if (useProbe) {
			singleRingProbe.resetSingleRing(exterior);
			probe = singleRingProbe;
		} else {
			probe = new Contours(polygon, exterior);
		}
		// Fresh geometry: try to reuse the mesh of the last contours with the same structure when this one is
		// merely its translation (the moving-agent case), skipping tessellation and the content cache entirely.
		final TranslationCandidate candidate = translationCandidates.get(probe.signature);
		if (candidate != null && translationOf(candidate.base, probe, translationOffsetScratch)) {
			final Tessellation translated = candidate.mesh.translatedBy(translationOffsetScratch[0],
					translationOffsetScratch[1], translationOffsetScratch[2]);
			storeIdentityEntry(polygon, holes, translated);
			diagnostics.polygonCacheLookup(true);
			return translated;
		}
		Tessellation mesh = meshes.getIfPresent(probe);
		diagnostics.polygonCacheLookup(mesh != null);
		Contours ownedKey = null;
		if (mesh == null) {
			ownedKey = useProbe ? probe.copyOwnedSingleRing() : probe;
			// Fast CPU triangulation for simple hole-free polygons (convex GL_TRIANGLE_FAN or pure-Java ear-clipping
			// GL_TRIANGLES), bypassing JOGL GLU.gluTess* callback overhead on 80%+ of GAMA geometries.
			final Primitive fastPrim = ownedKey.rings.length == 1 ? tryFastTriangulate(ownedKey.rings[0]) : null;
			if (fastPrim != null) {
				final long weight = 256L + 32L + ownedKey.rings[0].length * (long) Double.BYTES + 48L
						+ fastPrim.vertices().length * (long) Double.BYTES;
				mesh = new Tessellation(new Primitive[] { fastPrim }, (int) Math.min(Integer.MAX_VALUE, weight), true);
				meshes.put(ownedKey, mesh);
			} else {
				primitives.clear();
				failed = false;
				try {
					GLU.gluTessBeginPolygon(tessellator, null);
					for (final double[] ring : ownedKey.rings) {
						GLU.gluTessBeginContour(tessellator);
						for (int k = 0; k < ring.length; k += 3) {
							final double[] point = { ring[k], ring[k + 1], ring[k + 2] };
							GLU.gluTessVertex(tessellator, point, 0, point);
						}
						GLU.gluTessEndContour(tessellator);
					}
					GLU.gluTessEndPolygon(tessellator);
					long weight = 256;
					for (final double[] ring : ownedKey.rings) { weight += 32L + ring.length * (long) Double.BYTES; }
					for (final Primitive primitive : primitives) {
						weight += 48L + primitive.vertices().length * (long) Double.BYTES;
					}
					mesh = new Tessellation(primitives.toArray(Primitive[]::new),
							(int) Math.min(Integer.MAX_VALUE, weight), !failed);
					if (!failed) { meshes.put(ownedKey, mesh); }
				} finally {
					primitives.clear();
				}
			}
		}
		if (mesh.isCacheable()) {
			storeIdentityEntry(polygon, holes, mesh);
			if (ownedKey != null || candidate == null) {
				final Contours refKey = ownedKey != null ? ownedKey : (useProbe ? probe.copyOwnedSingleRing() : probe);
				// Rebind the translation reference for this structure to the newest tessellated contours.
				if (translationCandidates.size() >= MAX_TRANSLATION_ENTRIES) translationCandidates.clear();
				translationCandidates.put(refKey.signature, new TranslationCandidate(refKey, mesh));
			}
		}
		return mesh;
	}

	private void storeIdentityEntry(final Polygon polygon, final int holes, final Tessellation mesh) {
		synchronized (entriesByIdentity) {
			if (entriesByIdentity.size() >= MAX_IDENTITY_ENTRIES || identityWeight >= MAX_IDENTITY_WEIGHT) {
				entriesByIdentity.clear();
				identityWeight = 0;
			}
			entriesByIdentity.put(polygon, new IdentityEntry(holes, mesh));
			identityWeight += mesh.weight();
		}
	}

	/**
	 * Fast pure-Java triangulation for a simple hole-free polygon ring: emits a single {@code GL_TRIANGLE_FAN} for
	 * strictly convex rings (circles, rectangles, capsules, regular shapes) or {@code GL_TRIANGLES} via ear-clipping
	 * for simple concave rings ({@code <= 256} vertices). Returns {@code null} on degenerate/self-intersecting rings
	 * so the caller falls back seamlessly to {@code GLU.gluTess*}.
	 */
	private static Primitive tryFastTriangulate(final double[] ring) {
		if (ring == null || ring.length < 9) return null;
		int m = ring.length / 3;
		if (m > 3) {
			final int last = (m - 1) * 3;
			if (ring[0] == ring[last] && ring[1] == ring[last + 1] && ring[2] == ring[last + 2]) { m--; }
		}
		if (m < 3) return null;
		if (m == 3) {
			return new Primitive(GL.GL_TRIANGLES, m * 3 == ring.length ? ring : Arrays.copyOf(ring, 9));
		}

		// Single pass: verify non-degenerate edges, signed area, and strict simple convexity (all turns same sign,
		// no 180-deg foldbacks, and X-monotonicity <= 2 transitions to exclude self-intersecting stars).
		int sign = 0;
		int turns = 0;
		int prevDxSign = 0, firstDxSign = 0, dxTransitions = 0;
		boolean convex = true;
		double area2 = 0.0;
		for (int i = 0; i < m; i++) {
			final int i0 = i * 3;
			final int i1 = ((i + 1) % m) * 3;
			final int i2 = ((i + 2) % m) * 3;
			final double p0x = ring[i0], p0y = ring[i0 + 1];
			final double p1x = ring[i1], p1y = ring[i1 + 1];
			final double p2x = ring[i2], p2y = ring[i2 + 1];
			final double dx1 = p1x - p0x, dy1 = p1y - p0y;
			final double dx2 = p2x - p1x, dy2 = p2y - p1y;
			if (dx1 == 0.0 && dy1 == 0.0) return null; // duplicate consecutive vertex -> let GLU clean
			final int dxSign = dx1 > 0.0 ? 1 : (dx1 < 0.0 ? -1 : 0);
			if (dxSign != 0) {
				if (firstDxSign == 0) { firstDxSign = dxSign; }
				else if (prevDxSign != 0 && dxSign != prevDxSign) { dxTransitions++; }
				prevDxSign = dxSign;
			}
			area2 += p0x * p1y - p1x * p0y;
			final double cross = dx1 * dy2 - dy1 * dx2;
			if (cross > 0.0) {
				if (sign < 0) { convex = false; }
				sign = 1;
				turns++;
			} else if (cross < 0.0) {
				if (sign > 0) { convex = false; }
				sign = -1;
				turns++;
			} else if (dx1 * dx2 + dy1 * dy2 <= 0.0) {
				return null; // 180-degree spike / foldback -> GLU
			}
		}
		if (prevDxSign != 0 && firstDxSign != 0 && prevDxSign != firstDxSign) { dxTransitions++; }
		if (dxTransitions > 2) { convex = false; }
		if (Math.abs(area2) < 1e-12) return null;

		if (convex && turns >= 3) {
			return new Primitive(GL.GL_TRIANGLE_FAN, m * 3 == ring.length ? ring : Arrays.copyOf(ring, m * 3));
		}

		if (m > 256) return null;

		// Simple non-convex ring ear-clipping (preserves original ring vertex winding!).
		final double orient = area2 > 0.0 ? 1.0 : -1.0;
		final int[] prev = new int[m];
		final int[] next = new int[m];
		for (int i = 0; i < m; i++) {
			prev[i] = i == 0 ? m - 1 : i - 1;
			next[i] = i == m - 1 ? 0 : i + 1;
		}
		final double[] tris = new double[(m - 2) * 9];
		int out = 0;
		int remaining = m;
		int curr = 0;
		int stuck = 0;
		while (remaining > 3) {
			final int pi = prev[curr], qi = next[curr];
			final int pa = pi * 3, pb = curr * 3, pc = qi * 3;
			final double ax = ring[pa], ay = ring[pa + 1];
			final double bx = ring[pb], by = ring[pb + 1];
			final double cx = ring[pc], cy = ring[pc + 1];
			final double cross = (bx - ax) * (cy - by) - (by - ay) * (cx - bx);
			boolean isEar = cross * orient > 0.0;
			if (isEar) {
				final double minX = Math.min(ax, Math.min(bx, cx));
				final double maxX = Math.max(ax, Math.max(bx, cx));
				final double minY = Math.min(ay, Math.min(by, cy));
				final double maxY = Math.max(ay, Math.max(by, cy));
				for (int vi = next[qi]; vi != pi; vi = next[vi]) {
					final int pv = vi * 3;
					final double vx = ring[pv], vy = ring[pv + 1];
					if (vx < minX || vx > maxX || vy < minY || vy > maxY) { continue; }
					final double e1 = ((bx - ax) * (vy - ay) - (by - ay) * (vx - ax)) * orient;
					if (e1 < 0.0) { continue; }
					final double e2 = ((cx - bx) * (vy - by) - (cy - by) * (vx - bx)) * orient;
					if (e2 < 0.0) { continue; }
					final double e3 = ((ax - cx) * (vy - cy) - (ay - cy) * (vx - cx)) * orient;
					if (e3 >= 0.0) {
						isEar = false;
						break;
					}
				}
			}
			if (isEar) {
				tris[out++] = ax; tris[out++] = ay; tris[out++] = ring[pa + 2];
				tris[out++] = bx; tris[out++] = by; tris[out++] = ring[pb + 2];
				tris[out++] = cx; tris[out++] = cy; tris[out++] = ring[pc + 2];
				next[pi] = qi;
				prev[qi] = pi;
				remaining--;
				curr = qi;
				stuck = 0;
			} else {
				curr = qi;
				if (++stuck > remaining) return null; // self-intersecting / complex -> safe GLU fallback
			}
		}
		final int pi = prev[curr], qi = next[curr];
		final int pa = pi * 3, pb = curr * 3, pc = qi * 3;
		tris[out++] = ring[pa]; tris[out++] = ring[pa + 1]; tris[out++] = ring[pa + 2];
		tris[out++] = ring[pb]; tris[out++] = ring[pb + 1]; tris[out++] = ring[pb + 2];
		tris[out++] = ring[pc]; tris[out++] = ring[pc + 1]; tris[out++] = ring[pc + 2];
		return new Primitive(GL.GL_TRIANGLES, tris);
	}

	@Override
	public void beginDrawing(final int primitiveType) {
		type = primitiveType;
		size = 0;
	}

	@Override
	public void drawVertex(final int index, final double x, final double y, final double z) {
		if (size + 3 > vertices.length) { vertices = Arrays.copyOf(vertices, vertices.length * 2); }
		vertices[size++] = x;
		vertices[size++] = y;
		vertices[size++] = z;
	}

	@Override
	public void endDrawing() {
		primitives.add(new Primitive(type, Arrays.copyOf(vertices, size)));
	}

	@Override
	public void error(final int code) {
		failed = true;
		DEBUG.ERR("OpenGL polygon tessellation: " + new GLU().gluErrorString(code));
	}

	public void dispose() {
		meshes.invalidateAll();
		synchronized (entriesByIdentity) {
			entriesByIdentity.clear();
			identityWeight = 0;
		}
		translationCandidates.clear();
		primitives.clear();
		vertices = new double[0];
		GLU.gluDeleteTess(tessellator);
	}
}
