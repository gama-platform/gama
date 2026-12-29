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
import gama.api.utils.geometry.GeometryUtils;
import gama.api.utils.geometry.ICoordinates;
import gama.dev.DEBUG;
import gama.ui.display.opengl.ITesselator;
import gama.ui.display.opengl.renderer.RenderDiagnostics;

/**
 * Renderer-local CPU tessellations. Keys snapshot every contour, including Z, rather than retaining mutable JTS
 * geometries. Drawing state and texture coordinates are deliberately applied only when replaying the primitives.
 */
public final class PolygonTessellationCache implements ITesselator {

	private static final String[] SINGLE_RING_SIGNATURES = new String[256];
	static {
		for (int i = 0; i < SINGLE_RING_SIGNATURES.length; i++) { SINGLE_RING_SIGNATURES[i] = "1;" + i; }
	}

	private static final class Contours {

		final double[][][] vertices;
		final int hash;
		/** Structural signature (ring count and per-ring point counts) used to match translated copies. */
		final String signature;

		Contours(final Polygon polygon, final ICoordinates exterior) {
			final int holeCount = polygon.getNumInteriorRing();
			final List<double[]> points = new ArrayList<>(Math.max(8, exterior.size()));
			exterior.visitClockwise(points::add);
			final double[][] extRing = points.toArray(double[][]::new);
			if (holeCount == 0) {
				vertices = new double[][][] { extRing };
				hash = Arrays.deepHashCode(vertices);
				signature = extRing.length < SINGLE_RING_SIGNATURES.length
						? SINGLE_RING_SIGNATURES[extRing.length] : "1;" + extRing.length;
			} else {
				final List<double[][]> rings = new ArrayList<>(1 + holeCount);
				rings.add(extRing);
				GeometryUtils.applyToInnerGeometries(polygon, ring -> {
					points.clear();
					GamaCoordinateSequenceFactory.pointsOf(ring).visitYNegatedCounterClockwise(points::add);
					rings.add(points.toArray(double[][]::new));
				});
				vertices = rings.toArray(double[][][]::new);
				hash = Arrays.deepHashCode(vertices);
				final StringBuilder sb = new StringBuilder(16 + 8 * rings.size());
				sb.append(rings.size());
				for (final double[][] ring : rings) { sb.append(';').append(ring.length); }
				signature = sb.toString();
			}
		}

		@Override
		public int hashCode() { return hash; }

		@Override
		public boolean equals(final Object other) {
			if (this == other) return true;
			return other instanceof Contours c && hash == c.hash && vertices.length == c.vertices.length
					&& Arrays.deepEquals(vertices, c.vertices);
		}
	}

	private record Primitive(int type, double[] vertices) {}

	public static final class Tessellation {
		private final List<Primitive> primitives;
		private final int weight;
		private final boolean cacheable;
		/** Translation applied when replaying the primitives; zero for meshes tessellated at final coordinates. */
		private final double offsetX, offsetY, offsetZ;

		private Tessellation(final List<Primitive> primitives, final int weight, final boolean cacheable) {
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
			for (final Primitive primitive : primitives) {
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
	private static double[] translationOf(final Contours base, final Contours moved) {
		if (!base.signature.equals(moved.signature)) return null;
		final double[][][] a = base.vertices;
		final double[][][] b = moved.vertices;
		if (a[0].length == 0 || b[0].length == 0) return null;
		final double[] first = a[0][0];
		final double[] firstMoved = b[0][0];
		final double dx = firstMoved[0] - first[0];
		final double dy = firstMoved.length > 1 ? firstMoved[1] - first[1] : 0;
		final double dz = firstMoved.length > 2 ? firstMoved[2] - first[2] : 0;
		double tolerance = 1e-6;
		for (int r = 0; r < a.length; r++) {
			final double[][] ra = a[r];
			final double[][] rb = b[r];
			for (int p = 0; p < ra.length; p++) {
				final double[] pa = ra[p];
				final double[] pb = rb[p];
				tolerance = Math.max(tolerance, 1e-9
						* (Math.abs(pa[0]) + Math.abs(pa.length > 1 ? pa[1] : 0) + Math.abs(pa.length > 2 ? pa[2] : 0)));
				if (Math.abs(pb[0] - pa[0] - dx) > tolerance) return null;
				if (Math.abs(pb[1] - pa[1] - dy) > tolerance) return null;
				if (pa.length > 2 && Math.abs(pb[2] - pa[2] - dz) > tolerance) return null;
			}
		}
		return new double[] { dx, dy, dz };
	}

	private final GLUtessellator tessellator = GLU.gluNewTess();
	private final List<Primitive> primitives = new ArrayList<>();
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
		final Contours key = new Contours(polygon, exterior);
		// Fresh geometry: try to reuse the mesh of the last contours with the same structure when this one is
		// merely its translation (the moving-agent case), skipping tessellation and the content cache entirely.
		final TranslationCandidate candidate = translationCandidates.get(key.signature);
		if (candidate != null) {
			final double[] offset = translationOf(candidate.base, key);
			if (offset != null) {
				final Tessellation translated = candidate.mesh.translatedBy(offset[0], offset[1], offset[2]);
				storeIdentityEntry(polygon, holes, translated);
				diagnostics.polygonCacheLookup(true);
				return translated;
			}
		}
		Tessellation mesh = meshes.getIfPresent(key);
		diagnostics.polygonCacheLookup(mesh != null);
		if (mesh == null) {
			// Fast CPU triangulation for simple hole-free polygons (convex GL_TRIANGLE_FAN or pure-Java ear-clipping
			// GL_TRIANGLES), bypassing JOGL GLU.gluTess* callback overhead on 80%+ of GAMA geometries.
			final Primitive fastPrim = key.vertices.length == 1 ? tryFastTriangulate(key.vertices[0]) : null;
			if (fastPrim != null) {
				final long weight = 256L + 32L + key.vertices[0].length * 48L + 48L
						+ fastPrim.vertices().length * (long) Double.BYTES;
				mesh = new Tessellation(List.of(fastPrim), (int) Math.min(Integer.MAX_VALUE, weight), true);
				meshes.put(key, mesh);
			} else {
				primitives.clear();
				failed = false;
				try {
					GLU.gluTessBeginPolygon(tessellator, null);
					for (final double[][] ring : key.vertices) {
						GLU.gluTessBeginContour(tessellator);
						for (final double[] point : ring) { GLU.gluTessVertex(tessellator, point, 0, point); }
						GLU.gluTessEndContour(tessellator);
					}
					GLU.gluTessEndPolygon(tessellator);
					long weight = 256;
					for (final double[][] ring : key.vertices) { weight += 32L + ring.length * 48L; }
					for (final Primitive primitive : primitives) {
						weight += 48L + primitive.vertices().length * (long) Double.BYTES;
					}
					mesh = new Tessellation(List.of(primitives.toArray(Primitive[]::new)),
							(int) Math.min(Integer.MAX_VALUE, weight), !failed);
					if (!failed) { meshes.put(key, mesh); }
				} finally {
					primitives.clear();
				}
			}
		}
		if (mesh.isCacheable()) {
			storeIdentityEntry(polygon, holes, mesh);
			// Rebind the translation reference for this structure to the newest tessellated contours.
			if (translationCandidates.size() >= MAX_TRANSLATION_ENTRIES) translationCandidates.clear();
			translationCandidates.put(key.signature, new TranslationCandidate(key, mesh));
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
	private static Primitive tryFastTriangulate(final double[][] ring) {
		if (ring == null || ring.length < 3) return null;
		int m = ring.length;
		if (m > 3) {
			final double[] first = ring[0], last = ring[m - 1];
			if (first[0] == last[0] && first[1] == last[1]
					&& (first.length < 3 || last.length < 3 || first[2] == last[2])) {
				m--;
			}
		}
		if (m < 3) return null;
		if (m == 3) {
			return new Primitive(GL.GL_TRIANGLES, new double[] {
					ring[0][0], ring[0][1], ring[0].length > 2 ? ring[0][2] : 0.0,
					ring[1][0], ring[1][1], ring[1].length > 2 ? ring[1][2] : 0.0,
					ring[2][0], ring[2][1], ring[2].length > 2 ? ring[2][2] : 0.0 });
		}

		// Single pass: verify non-degenerate edges, signed area, and strict simple convexity (all turns same sign,
		// no 180-deg foldbacks, and X-monotonicity <= 2 transitions to exclude self-intersecting stars).
		int sign = 0;
		int turns = 0;
		int prevDxSign = 0, firstDxSign = 0, dxTransitions = 0;
		boolean convex = true;
		double area2 = 0.0;
		for (int i = 0; i < m; i++) {
			final double[] p0 = ring[i];
			final double[] p1 = ring[(i + 1) % m];
			final double[] p2 = ring[(i + 2) % m];
			final double dx1 = p1[0] - p0[0], dy1 = p1[1] - p0[1];
			final double dx2 = p2[0] - p1[0], dy2 = p2[1] - p1[1];
			if (dx1 == 0.0 && dy1 == 0.0) return null; // duplicate consecutive vertex -> let GLU clean
			final int dxSign = dx1 > 0.0 ? 1 : (dx1 < 0.0 ? -1 : 0);
			if (dxSign != 0) {
				if (firstDxSign == 0) { firstDxSign = dxSign; }
				else if (prevDxSign != 0 && dxSign != prevDxSign) { dxTransitions++; }
				prevDxSign = dxSign;
			}
			area2 += p0[0] * p1[1] - p1[0] * p0[1];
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
			final double[] fan = new double[m * 3];
			for (int i = 0, k = 0; i < m; i++, k += 3) {
				final double[] p = ring[i];
				fan[k] = p[0];
				fan[k + 1] = p[1];
				fan[k + 2] = p.length > 2 ? p[2] : 0.0;
			}
			return new Primitive(GL.GL_TRIANGLE_FAN, fan);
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
			final double[] a = ring[pi], b = ring[curr], c = ring[qi];
			final double ax = a[0], ay = a[1], bx = b[0], by = b[1], cx = c[0], cy = c[1];
			final double cross = (bx - ax) * (cy - by) - (by - ay) * (cx - bx);
			boolean isEar = cross * orient > 0.0;
			if (isEar) {
				final double minX = Math.min(ax, Math.min(bx, cx));
				final double maxX = Math.max(ax, Math.max(bx, cx));
				final double minY = Math.min(ay, Math.min(by, cy));
				final double maxY = Math.max(ay, Math.max(by, cy));
				for (int vi = next[qi]; vi != pi; vi = next[vi]) {
					final double[] v = ring[vi];
					final double vx = v[0], vy = v[1];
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
				tris[out++] = ax; tris[out++] = ay; tris[out++] = a.length > 2 ? a[2] : 0.0;
				tris[out++] = bx; tris[out++] = by; tris[out++] = b.length > 2 ? b[2] : 0.0;
				tris[out++] = cx; tris[out++] = cy; tris[out++] = c.length > 2 ? c[2] : 0.0;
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
		final double[] a = ring[pi], b = ring[curr], c = ring[qi];
		tris[out++] = a[0]; tris[out++] = a[1]; tris[out++] = a.length > 2 ? a[2] : 0.0;
		tris[out++] = b[0]; tris[out++] = b[1]; tris[out++] = b.length > 2 ? b[2] : 0.0;
		tris[out++] = c[0]; tris[out++] = c[1]; tris[out++] = c.length > 2 ? c[2] : 0.0;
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
