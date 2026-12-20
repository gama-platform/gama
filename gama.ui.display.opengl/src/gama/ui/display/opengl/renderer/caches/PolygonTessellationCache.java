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

	private static final class Contours {

		final double[][][] vertices;
		final int hash;
		/** Structural signature (ring count and per-ring point counts) used to match translated copies. */
		final String signature;

		Contours(final Polygon polygon, final ICoordinates exterior) {
			final List<double[][]> rings = new ArrayList<>();
			final List<double[]> points = new ArrayList<>();
			exterior.visitClockwise(points::add);
			rings.add(points.toArray(double[][]::new));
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

		@Override
		public int hashCode() { return hash; }

		@Override
		public boolean equals(final Object other) {
			return other instanceof Contours c && Arrays.deepEquals(vertices, c.vertices);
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
	private static final int MAX_IDENTITY_ENTRIES = 4096;

	private final Map<Polygon, Contours> contoursByIdentity = Collections.synchronizedMap(new IdentityHashMap<>());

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
		Contours key = contoursByIdentity.get(polygon);
		if (key == null || key.vertices.length != 1 + polygon.getNumInteriorRing()) {
			key = new Contours(polygon, exterior);
			// Fresh geometry: try to reuse the mesh of the last contours with the same structure when this one is
			// merely its translation (the moving-agent case), skipping tessellation and the content cache entirely.
			final TranslationCandidate candidate = translationCandidates.get(key.signature);
			if (candidate != null) {
				final double[] offset = translationOf(candidate.base, key);
				if (offset != null) {
					diagnostics.polygonCacheLookup(true);
					return candidate.mesh.translatedBy(offset[0], offset[1], offset[2]);
				}
			}
			if (contoursByIdentity.size() >= MAX_IDENTITY_ENTRIES) contoursByIdentity.clear();
			contoursByIdentity.put(polygon, key);
		}
		Tessellation mesh = meshes.getIfPresent(key);
		diagnostics.polygonCacheLookup(mesh != null);
		if (mesh == null) {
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
				mesh = new Tessellation(List.copyOf(primitives), (int) Math.min(Integer.MAX_VALUE, weight), !failed);
				if (!failed) { meshes.put(key, mesh); }
			} finally {
				primitives.clear();
			}
		}
		// Rebind the translation reference for this structure to the newest tessellated contours.
		if (mesh.isCacheable()) {
			if (translationCandidates.size() >= MAX_TRANSLATION_ENTRIES) translationCandidates.clear();
			translationCandidates.put(key.signature, new TranslationCandidate(key, mesh));
		}
		return mesh;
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
		contoursByIdentity.clear();
		translationCandidates.clear();
		primitives.clear();
		vertices = new double[0];
		GLU.gluDeleteTess(tessellator);
	}
}
