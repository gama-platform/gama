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

		private Tessellation(final List<Primitive> primitives, final int weight, final boolean cacheable) {
			this.primitives = primitives;
			this.weight = weight;
			this.cacheable = cacheable;
		}

		public int weight() { return weight; }

		public boolean isCacheable() { return cacheable; }

		public void draw(final ITesselator target) {
			for (final Primitive primitive : primitives) {
				target.beginDrawing(primitive.type());
				final double[] v = primitive.vertices();
				for (int i = 0; i < v.length; i += 3) {
					target.drawVertex(0, v[i], v[i + 1], v[i + 2]);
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
		primitives.clear();
		vertices = new double[0];
		GLU.gluDeleteTess(tessellator);
	}
}
