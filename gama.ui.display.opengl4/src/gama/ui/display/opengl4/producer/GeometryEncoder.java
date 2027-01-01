/*******************************************************************************************************
 *
 * GeometryEncoder.java, in gama.ui.display.opengl4, is part of the source code of the GAMA modeling and simulation
 * platform (v.2025-03).
 *
 * (c) 2007-2026 UMI 209 UMMISCO IRD/SU & Partners (IRIT, MIAT, ESPACE-DEV, CTU)
 *
 * Visit https://github.com/gama-platform/gama for license information and contacts.
 *
 ********************************************************************************************************/
package gama.ui.display.opengl4.producer;

import org.joml.Matrix4f;
import org.joml.Quaternionf;
import org.joml.Vector3f;
import org.locationtech.jts.geom.CoordinateSequence;
import org.locationtech.jts.geom.Envelope;
import org.locationtech.jts.geom.Geometry;
import org.locationtech.jts.geom.GeometryCollection;
import org.locationtech.jts.geom.LineString;
import org.locationtech.jts.geom.Point;
import org.locationtech.jts.geom.Polygon;

import gama.api.types.color.AdaptiveColor;
import gama.api.types.color.IColor;
import gama.api.types.geometry.IPoint;
import gama.api.types.geometry.IShape;
import gama.api.ui.layers.IDrawingAttributes;
import gama.api.utils.geometry.AxisAngle;
import gama.api.utils.geometry.GamaCoordinateSequenceFactory;
import gama.api.utils.geometry.GeometryUtils;
import gama.api.utils.geometry.Scaling3D;
import gama.ui.display.opengl4.gpu.MeshLibrary;
import gama.ui.display.opengl4.gpu.VertexLayouts;

/**
 * Pure-data JTS geometry encoder (zero JOGL/GL/SWT dependencies) converting every {@link IShape.Type} into compact
 * {@link LayerBuilder} records: universal 80-byte instances for 3D built-in primitives, 48-byte SDF2D quads for flat
 * axis-aligned untextured 2D primitives, 24-byte merged indexed triangle meshes for arbitrary polygons and extruded
 * polyhedra/plans, and 64-byte adjacency-aware polyline segments for lines and outlines.
 *
 * <p>
 * Colors are encoded strictly as object-only RGBA8 without baking {@link GL4Graphics#getCurrentLayerAlpha()}, because
 * the GPU multiplies layer opacity once via {@code LayerDescriptor.alpha()}.
 * </p>
 */
public final class GeometryEncoder implements GL4Graphics.GeometryEncoder {

	private static final int WHITE_RGBA = VertexLayouts.packRgba8(255, 255, 255, 255);
	private static final double EPS = 1e-9;

	private final PolygonTriangulator triangulator = new PolygonTriangulator();
	private final PolylineEncoder polylineEncoder = new PolylineEncoder();

	// Producer-thread scratch math objects to keep steady-state encoding allocation-free.
	private final Matrix4f scratchObjectXform = new Matrix4f();
	private final Matrix4f scratchInstanceModel = new Matrix4f();
	private final Matrix4f scratchNormalMat = new Matrix4f();
	private final Matrix4f scratchBasisMat = new Matrix4f();
	private final Vector3f scratchVec0 = new Vector3f();
	private final Vector3f scratchVec1 = new Vector3f();
	private final Vector3f scratchVec2 = new Vector3f();
	private final Vector3f scratchCenter = new Vector3f();
	private final Vector3f scratchNormal = new Vector3f();
	private final Vector3f scratchTangent = new Vector3f();
	private final Vector3f scratchBitangent = new Vector3f();
	private final Vector3f scratchEdge0 = new Vector3f();
	private final Vector3f scratchEdge1 = new Vector3f();
	private final float[] scratchRingX = new float[32];
	private final float[] scratchRingY = new float[32];
	private final float[] scratchRingZ = new float[32];
	private final Quaternionf scratchQuat = new Quaternionf();
	private boolean forceTransparentBorders;

	/** Returns the underlying polygon triangulator cache. */
	public PolygonTriangulator getTriangulator() { return triangulator; }

	@Override
	public void encode(final GL4Graphics graphics, final LayerBuilder builder, final Geometry geometry,
			final IDrawingAttributes attributes, final int pickId) {
		if (geometry == null || geometry.isEmpty() || attributes == null || builder == null) return;

		final double depth = attributes.getDepth() != null ? attributes.getDepth() : 0d;
		final IShape.Type declaredType = attributes.getType();
		final IShape.Type rootType = declaredType != null ? declaredType : GeometryUtils.getTypeOf(geometry);

		// Compute the top-level object transform once so GeometryCollection sub-parts stay rigid together.
		final boolean hasObjXform = buildObjectTransform(geometry, attributes, rootType, depth, scratchObjectXform);
		if (hasObjXform) {
			scratchNormalMat.set(scratchObjectXform).normal();
		} else {
			scratchNormalMat.identity();
		}

		final boolean empty = attributes.isEmpty();
		final IColor fillColor = attributes.getColor();
		final IColor explicitBorder = attributes.getBorder();
		final IColor effectiveBorder = empty && explicitBorder == null ? fillColor : explicitBorder;
		final int fillRgba = empty ? 0 : GL4Graphics.packColor(fillColor, 1d);
		final int borderRgba = GL4Graphics.packColor(effectiveBorder, 1d);
		final float lineWidthPx = attributes.getLineWidth() != null ? attributes.getLineWidth().floatValue() : 1f;
		final int primaryTexId = empty ? 0 : graphics.resolveAttributeTexture(attributes, 0, true);
		final int altTexId = empty ? 0 : graphics.resolveAttributeTexture(attributes, 1, true);
		final AxisAngle rot = attributes.getRotation();
		final boolean hasRot = rot != null && rot.getAngle() != 0d;
		final boolean outOfPlaneRot = isOutOfPlane(rot);

		// Route borders of translucent shapes into the transparent polyline pass so back-facing edges and borders of
		// shapes behind are depth-tested against translucent fills instead of drawing first in the opaque pass.
		forceTransparentBorders = !empty && fillRgba != 0 && isAlphaTranslucent(fillRgba);
		try {
			encodeRecursive(builder, geometry, rootType, attributes, depth, hasObjXform, empty, fillRgba, borderRgba,
					lineWidthPx, primaryTexId, altTexId, hasRot, outOfPlaneRot, graphics.getMaxEnvDim(), pickId);
		} finally {
			forceTransparentBorders = false;
		}
	}

	private void encodeRecursive(final LayerBuilder builder, final Geometry geom, final IShape.Type type,
			final IDrawingAttributes attributes, final double depth, final boolean hasObjXform, final boolean empty,
			final int fillRgba, final int borderRgba, final float lineWidthPx, final int primaryTexId,
			final int altTexId, final boolean hasRot, final boolean outOfPlaneRot, final double maxEnvDim,
			final int pickId) {
		if (geom == null || geom.isEmpty()) return;

		switch (type) {
			case SPHERE -> encodeSphere(builder, geom, depth, attributes, hasObjXform, empty, fillRgba, borderRgba,
					lineWidthPx, primaryTexId, pickId);
			case CUBE, BOX -> encodeBox(builder, geom, depth, attributes, hasObjXform, empty, fillRgba, borderRgba,
					lineWidthPx, primaryTexId, altTexId, pickId);
			case CYLINDER -> encodeCylinder(builder, geom, depth, attributes, hasObjXform, empty, fillRgba, borderRgba,
					lineWidthPx, primaryTexId, altTexId, pickId);
			case CONE -> encodeCone(builder, geom, depth, attributes, hasObjXform, empty, fillRgba, borderRgba,
					lineWidthPx, primaryTexId, altTexId, pickId);
			case PYRAMID -> encodePyramid(builder, geom, depth, attributes, hasObjXform, empty, fillRgba, borderRgba,
					lineWidthPx, primaryTexId, altTexId, pickId);
			case TEAPOT -> encodeTeapot(builder, geom, depth, attributes, hasObjXform, empty, fillRgba, borderRgba,
					lineWidthPx, primaryTexId, pickId);
			case LINECYLINDER -> encodeLineCylinder(builder, geom, depth, attributes, hasObjXform, empty, fillRgba,
					borderRgba, lineWidthPx, primaryTexId, altTexId, pickId);
			case POINT -> encodePoint(builder, geom, depth, attributes, hasObjXform, empty, fillRgba, borderRgba,
					lineWidthPx, primaryTexId, outOfPlaneRot, maxEnvDim, pickId);
			case CIRCLE -> encodeCircle(builder, geom, depth, attributes, hasObjXform, empty, fillRgba, borderRgba,
					lineWidthPx, primaryTexId, altTexId, hasRot, outOfPlaneRot, maxEnvDim, pickId);
			case SQUARE, ROUNDED -> encodeSquareOrRounded(builder, geom, type == IShape.Type.ROUNDED, depth, attributes,
					hasObjXform, empty, fillRgba, borderRgba, lineWidthPx, primaryTexId, altTexId, hasRot, outOfPlaneRot,
					maxEnvDim, pickId);
			case POLYGON, POLYHEDRON, GRIDLINE -> {
				if (geom instanceof Polygon poly) {
					if (depth != 0d) {
						encodePolyhedron(builder, poly, depth, attributes, hasObjXform, empty, fillRgba, borderRgba,
								lineWidthPx, primaryTexId, altTexId, pickId);
					} else if (type == IShape.Type.GRIDLINE && empty) {
						encodePolygonBorders(builder, poly, attributes, hasObjXform,
								borderRgba != 0 ? borderRgba : fillRgba, lineWidthPx, pickId);
					} else {
						encodePolygon(builder, poly, attributes, hasObjXform, empty, fillRgba, borderRgba, lineWidthPx,
								primaryTexId, pickId);
					}
				} else if (geom instanceof GeometryCollection gc) {
					recurseCollection(builder, gc, attributes, depth, hasObjXform, empty, fillRgba, borderRgba,
							lineWidthPx, primaryTexId, altTexId, hasRot, outOfPlaneRot, maxEnvDim, pickId);
				} else if (geom instanceof LineString ls) {
					encodePlanOrLine(builder, ls, depth, attributes, hasObjXform, empty, fillRgba, borderRgba,
							lineWidthPx, primaryTexId, pickId);
				}
			}
			case LINESTRING, LINEARRING, PLAN, POLYPLAN -> {
				if (geom instanceof GeometryCollection gc) {
					recurseCollection(builder, gc, attributes, depth, hasObjXform, empty, fillRgba, borderRgba,
							lineWidthPx, primaryTexId, altTexId, hasRot, outOfPlaneRot, maxEnvDim, pickId);
				} else {
					encodePlanOrLine(builder, geom, depth, attributes, hasObjXform, empty, fillRgba, borderRgba,
							lineWidthPx, primaryTexId, pickId);
				}
			}
			default -> {
				if (geom instanceof GeometryCollection gc) {
					recurseCollection(builder, gc, attributes, depth, hasObjXform, empty, fillRgba, borderRgba,
							lineWidthPx, primaryTexId, altTexId, hasRot, outOfPlaneRot, maxEnvDim, pickId);
				} else if (geom instanceof Polygon poly) {
					if (depth != 0d) {
						encodePolyhedron(builder, poly, depth, attributes, hasObjXform, empty, fillRgba, borderRgba,
								lineWidthPx, primaryTexId, altTexId, pickId);
					} else {
						encodePolygon(builder, poly, attributes, hasObjXform, empty, fillRgba, borderRgba, lineWidthPx,
								primaryTexId, pickId);
					}
				} else if (geom instanceof LineString ls) {
					encodePlanOrLine(builder, ls, depth, attributes, hasObjXform, empty, fillRgba, borderRgba,
							lineWidthPx, primaryTexId, pickId);
				} else if (geom instanceof Point pt) {
					encodePoint(builder, pt, depth, attributes, hasObjXform, empty, fillRgba, borderRgba, lineWidthPx,
							primaryTexId, outOfPlaneRot, maxEnvDim, pickId);
				}
			}
		}
	}

	private void recurseCollection(final LayerBuilder builder, final GeometryCollection gc,
			final IDrawingAttributes attributes, final double depth, final boolean hasObjXform, final boolean empty,
			final int fillRgba, final int borderRgba, final float lineWidthPx, final int primaryTexId,
			final int altTexId, final boolean hasRot, final boolean outOfPlaneRot, final double maxEnvDim,
			final int pickId) {
		final int n = gc.getNumGeometries();
		for (int i = 0; i < n; i++) {
			final Geometry sub = gc.getGeometryN(i);
			if (sub == null || sub.isEmpty()) continue;
			encodeRecursive(builder, sub, GeometryUtils.getTypeOf(sub), attributes, depth, hasObjXform, empty, fillRgba,
					borderRgba, lineWidthPx, primaryTexId, altTexId, hasRot, outOfPlaneRot, maxEnvDim, pickId);
		}
	}

	// -------------------------------------------------------------------------
	// 3D built-in primitive encoders (80-byte universal instance bucket)
	// -------------------------------------------------------------------------

	private void encodeSphere(final LayerBuilder builder, final Geometry geom, final double depth,
			final IDrawingAttributes attributes, final boolean hasObjXform, final boolean empty, final int fillRgba,
			final int borderRgba, final float lineWidthPx, final int texId, final int pickId) {
		final double signedRadius = depth != 0d ? depth : Math.max(geom.getEnvelopeInternal().getWidth() * 0.5d, 1e-4d);
		computeRingFrame(geom, scratchCenter, scratchNormal, scratchTangent);
		if (signedRadius < 0d) {
			// Negative depth is produced by GamaShape.withRotation when rotating past 90°: flip the frame axis
			// while keeping positive scale so outward CCW winding and lighting normals are preserved.
			scratchNormal.negate();
		}
		final float radius = (float) Math.abs(signedRadius);
		computeAlignedInstanceModel(hasObjXform, scratchCenter, scratchNormal, scratchTangent, radius, radius, radius);
		if (!empty && (fillRgba != 0 || texId > 0)) {
			// MeshLibrary.MESH_SPHERE rests on z = 0 centered at (0, 0, 1); scale by radius matches GeometryDrawer.
			emitPreparedInstance(builder, MeshLibrary.MESH_SPHERE, texId, 0, attributes, fillRgba, pickId);
		}
		// Never draw the hidden 2D JTS base circle stored inside sphere(); only emit 3D great circles in wireframe mode.
		if (empty && borderRgba != 0) {
			emitInstanceCircleRing(builder, 0, 1f, attributes, borderRgba, lineWidthPx, pickId);
			emitInstanceCircleRing(builder, 1, 1f, attributes, borderRgba, lineWidthPx, pickId);
			emitInstanceCircleRing(builder, 2, 1f, attributes, borderRgba, lineWidthPx, pickId);
		}
	}

	private void encodeBox(final LayerBuilder builder, final Geometry geom, final double depth,
			final IDrawingAttributes attributes, final boolean hasObjXform, final boolean empty, final int fillRgba,
			final int borderRgba, final float lineWidthPx, final int primaryTexId, final int altTexId,
			final int pickId) {
		final CoordinateSequence seq = primarySequence(geom);
		final double sx;
		final double sy;
		final double signedSz;
		if (seq != null && seq.size() >= 3) {
			readYNegated(seq, 0, scratchVec0);
			readYNegated(seq, 1, scratchVec1);
			readYNegated(seq, 2, scratchVec2);
			computeRingFrame(geom, scratchCenter, scratchNormal, scratchTangent);
			scratchTangent.set(scratchVec0).sub(scratchVec1);
			sx = Math.max(scratchTangent.length(), 1e-5d);
			sy = Math.max(scratchVec2.distance(scratchVec1), 1e-5d);
			signedSz = depth != 0d ? depth : sy;
		} else {
			final Envelope env = geom.getEnvelopeInternal();
			scratchCenter.set((float) env.centre().x, (float) -env.centre().y, (float) safeZ(geom));
			scratchNormal.set(0f, 0f, 1f);
			scratchTangent.set(1f, 0f, 0f);
			sx = Math.max(env.getWidth(), depth != 0d ? Math.abs(depth) : 1d);
			sy = Math.max(env.getHeight(), depth != 0d ? Math.abs(depth) : 1d);
			signedSz = depth != 0d ? depth : 1d;
		}
		if (signedSz < 0d) {
			scratchNormal.negate();
		}
		final double sz = Math.abs(signedSz);
		if (!empty && (fillRgba != 0 || primaryTexId > 0 || altTexId > 0)) {
			emitAlignedInstance(builder, MeshLibrary.MESH_CUBE, primaryTexId, altTexId, hasObjXform, scratchCenter,
					scratchNormal, scratchTangent, (float) sx, (float) sy, (float) sz, attributes, fillRgba, pickId);
		}
		if (borderRgba != 0) {
			if (geom instanceof Polygon poly) {
				encodeExtrudedBorders(builder, poly, attributes, scratchNormal, sz, hasObjXform, borderRgba,
						lineWidthPx, pickId);
			} else {
				emitOutlineForPrimitive(builder, geom, attributes, hasObjXform, borderRgba, lineWidthPx, pickId);
			}
		}
	}

	private void encodeCylinder(final LayerBuilder builder, final Geometry geom, final double depth,
			final IDrawingAttributes attributes, final boolean hasObjXform, final boolean empty, final int fillRgba,
			final int borderRgba, final float lineWidthPx, final int primaryTexId, final int altTexId,
			final int pickId) {
		final double radius = geom instanceof Polygon poly ? ringPerimeterYNegated(poly.getExteriorRing()) / (2d * Math.PI)
				: Math.max(Math.abs(depth), 1e-5d);
		final double signedHeight = depth != 0d ? depth : radius;
		computeRingFrame(geom, scratchCenter, scratchNormal, scratchTangent);
		if (signedHeight < 0d) {
			scratchNormal.negate();
		}
		final float height = (float) Math.abs(signedHeight);
		computeAlignedInstanceModel(hasObjXform, scratchCenter, scratchNormal, scratchTangent, (float) radius,
				(float) radius, height);
		if (!empty && (fillRgba != 0 || primaryTexId > 0 || altTexId > 0)) {
			emitPreparedInstance(builder, MeshLibrary.MESH_CYLINDER, primaryTexId, altTexId, attributes, fillRgba,
					pickId);
		}
		if (borderRgba != 0) {
			emitInstanceCircleRing(builder, 0, 0f, attributes, borderRgba, lineWidthPx, pickId);
			emitInstanceCircleRing(builder, 0, 1f, attributes, borderRgba, lineWidthPx, pickId);
			if (empty) {
				emitInstanceEdge(builder, 1f, 0f, 0f, 1f, 0f, 1f, attributes, borderRgba, lineWidthPx, pickId);
				emitInstanceEdge(builder, -1f, 0f, 0f, -1f, 0f, 1f, attributes, borderRgba, lineWidthPx, pickId);
				emitInstanceEdge(builder, 0f, 1f, 0f, 0f, 1f, 1f, attributes, borderRgba, lineWidthPx, pickId);
				emitInstanceEdge(builder, 0f, -1f, 0f, 0f, -1f, 1f, attributes, borderRgba, lineWidthPx, pickId);
			}
		}
	}

	private void encodeCone(final LayerBuilder builder, final Geometry geom, final double depth,
			final IDrawingAttributes attributes, final boolean hasObjXform, final boolean empty, final int fillRgba,
			final int borderRgba, final float lineWidthPx, final int primaryTexId, final int altTexId,
			final int pickId) {
		final double radius;
		if (geom instanceof Polygon poly) {
			radius = ringPerimeterYNegated(poly.getExteriorRing()) / (2d * Math.PI);
		} else {
			final CoordinateSequence seq = primarySequence(geom);
			radius = seq != null ? sequenceLengthYNegated(seq) : Math.max(Math.abs(depth), 1e-5d);
		}
		// Keep negative depth from GamaShape.withRotation instead of falling back to radius (which shrunk the cone).
		final double signedHeight = depth != 0d ? depth : radius;
		computeRingFrame(geom, scratchCenter, scratchNormal, scratchTangent);
		if (signedHeight < 0d) {
			scratchNormal.negate();
		}
		final float height = (float) Math.abs(signedHeight);
		computeAlignedInstanceModel(hasObjXform, scratchCenter, scratchNormal, scratchTangent, (float) radius,
				(float) radius, height);
		if (!empty && (fillRgba != 0 || primaryTexId > 0 || altTexId > 0)) {
			emitPreparedInstance(builder, MeshLibrary.MESH_CONE, primaryTexId, altTexId, attributes, fillRgba, pickId);
		}
		if (borderRgba != 0) {
			emitInstanceCircleRing(builder, 0, 0f, attributes, borderRgba, lineWidthPx, pickId);
			if (empty) {
				emitInstanceEdge(builder, 1f, 0f, 0f, 0f, 0f, 1f, attributes, borderRgba, lineWidthPx, pickId);
				emitInstanceEdge(builder, -1f, 0f, 0f, 0f, 0f, 1f, attributes, borderRgba, lineWidthPx, pickId);
				emitInstanceEdge(builder, 0f, 1f, 0f, 0f, 0f, 1f, attributes, borderRgba, lineWidthPx, pickId);
				emitInstanceEdge(builder, 0f, -1f, 0f, 0f, 0f, 1f, attributes, borderRgba, lineWidthPx, pickId);
			}
		}
	}

	private void encodePyramid(final LayerBuilder builder, final Geometry geom, final double depth,
			final IDrawingAttributes attributes, final boolean hasObjXform, final boolean empty, final int fillRgba,
			final int borderRgba, final float lineWidthPx, final int primaryTexId, final int altTexId,
			final int pickId) {
		final double signedSize = depth != 0d ? depth : Math.max(geom.getEnvelopeInternal().getWidth(), 1e-5d);
		computeRingFrame(geom, scratchCenter, scratchNormal, scratchTangent);
		final CoordinateSequence seq = primarySequence(geom);
		if (seq != null && seq.size() >= 2) {
			readYNegated(seq, 0, scratchVec0);
			readYNegated(seq, 1, scratchVec1);
			scratchTangent.set(scratchVec0).sub(scratchVec1);
		}
		if (signedSize < 0d) {
			scratchNormal.negate();
		}
		final float size = (float) Math.abs(signedSize);
		computeAlignedInstanceModel(hasObjXform, scratchCenter, scratchNormal, scratchTangent, size, size, size);
		if (!empty && (fillRgba != 0 || primaryTexId > 0 || altTexId > 0)) {
			emitPreparedInstance(builder, MeshLibrary.MESH_PYRAMID, primaryTexId, altTexId, attributes, fillRgba,
					pickId);
		}
		if (borderRgba != 0) {
			emitInstanceSquareRing(builder, 0f, attributes, borderRgba, lineWidthPx, pickId);
			emitInstanceEdge(builder, -0.5f, -0.5f, 0f, 0f, 0f, 1f, attributes, borderRgba, lineWidthPx, pickId);
			emitInstanceEdge(builder, 0.5f, -0.5f, 0f, 0f, 0f, 1f, attributes, borderRgba, lineWidthPx, pickId);
			emitInstanceEdge(builder, 0.5f, 0.5f, 0f, 0f, 0f, 1f, attributes, borderRgba, lineWidthPx, pickId);
			emitInstanceEdge(builder, -0.5f, 0.5f, 0f, 0f, 0f, 1f, attributes, borderRgba, lineWidthPx, pickId);
		}
	}

	private void encodeTeapot(final LayerBuilder builder, final Geometry geom, final double depth,
			final IDrawingAttributes attributes, final boolean hasObjXform, final boolean empty, final int fillRgba,
			final int borderRgba, final float lineWidthPx, final int texId, final int pickId) {
		final double signedSize = depth != 0d ? depth : Math.max(geom.getEnvelopeInternal().getWidth(), 1e-5d);
		computeCenter(geom, scratchCenter);
		scratchNormal.set(0f, 0f, signedSize < 0d ? -1f : 1f);
		scratchTangent.set(1f, 0f, 0f);
		final float size = (float) Math.abs(signedSize);
		if (!empty && (fillRgba != 0 || texId > 0)) {
			emitAlignedInstance(builder, MeshLibrary.MESH_TEAPOT, texId, 0, hasObjXform, scratchCenter, scratchNormal,
					scratchTangent, size, size, size, attributes, fillRgba, pickId);
		}
		if (borderRgba != 0) {
			emitOutlineForPrimitive(builder, geom, attributes, hasObjXform, borderRgba, lineWidthPx, pickId);
		}
	}

	private void encodeLineCylinder(final LayerBuilder builder, final Geometry geom, final double depth,
			final IDrawingAttributes attributes, final boolean hasObjXform, final boolean empty, final int fillRgba,
			final int borderRgba, final float lineWidthPx, final int primaryTexId, final int altTexId,
			final int pickId) {
		final CoordinateSequence seq = primarySequence(geom);
		if (seq == null || seq.size() < 2) return;
		final float radius = (float) (depth != 0d ? Math.abs(depth) : 1d);
		for (int i = 0, n = seq.size(); i < n - 1; i++) {
			readYNegated(seq, i, scratchVec0);
			readYNegated(seq, i + 1, scratchVec1);
			scratchNormal.set(scratchVec1).sub(scratchVec0);
			final float segLen = scratchNormal.length();
			if (segLen <= 1e-7f) continue;
			scratchNormal.mul(1f / segLen);
			computeOrthogonalTangent(scratchNormal, scratchTangent);
			if (!empty && (fillRgba != 0 || primaryTexId > 0 || altTexId > 0)) {
				emitAlignedInstance(builder, MeshLibrary.MESH_CYLINDER, primaryTexId, altTexId, hasObjXform,
						scratchVec0, scratchNormal, scratchTangent, radius, radius, segLen, attributes, fillRgba,
						pickId);
			}
			if (borderRgba != 0) {
				emitSegment(builder, attributes, hasObjXform, scratchVec0.x, scratchVec0.y, scratchVec0.z,
						scratchVec0.x, scratchVec0.y, scratchVec0.z, scratchVec1.x, scratchVec1.y, scratchVec1.z,
						scratchVec1.x, scratchVec1.y, scratchVec1.z, borderRgba, lineWidthPx, 0f, false, false,
						pickId);
			}
		}
	}

	// -------------------------------------------------------------------------
	// Flat 2D primitives (SDF2D 48-byte fast path with 3D fallback)
	// -------------------------------------------------------------------------

	private void encodePoint(final LayerBuilder builder, final Geometry geom, final double depth,
			final IDrawingAttributes attributes, final boolean hasObjXform, final boolean empty, final int fillRgba,
			final int borderRgba, final float lineWidthPx, final int texId, final boolean outOfPlaneRot,
			final double maxEnvDim, final int pickId) {
		final double baseRadius = maxEnvDim > 0d ? maxEnvDim / 800d : 0.5d;
		computeCenter(geom, scratchCenter);
		if (depth == 0d && texId <= 0 && !outOfPlaneRot) {
			float radius = (float) baseRadius;
			float cx = scratchCenter.x;
			float cy = scratchCenter.y;
			float cz = scratchCenter.z;
			if (hasObjXform) {
				scratchObjectXform.transformPosition(scratchCenter);
				cx = scratchCenter.x;
				cy = scratchCenter.y;
				cz = scratchCenter.z;
				radius *= extractUniformScale(scratchObjectXform);
			}
			emitSdf2D(builder, true, cx, cy, cz, radius, radius, 0f, empty, fillRgba, borderRgba, lineWidthPx,
					attributes, pickId);
			return;
		}
		scratchNormal.set(0f, 0f, 1f);
		scratchTangent.set(1f, 0f, 0f);
		final boolean useFill = !empty && (fillRgba != 0 || texId > 0);
		final int instRgba = useFill ? fillRgba : borderRgba;
		final int instTexId = useFill ? texId : 0;
		if (instRgba != 0 || instTexId > 0) {
			emitAlignedInstance(builder, MeshLibrary.MESH_POINT, instTexId, hasObjXform, scratchCenter, scratchNormal,
					scratchTangent, (float) baseRadius, (float) baseRadius, (float) baseRadius, attributes, instRgba,
					pickId);
		}
	}

	private void encodeCircle(final LayerBuilder builder, final Geometry geom, final double depth,
			final IDrawingAttributes attributes, final boolean hasObjXform, final boolean empty, final int fillRgba,
			final int borderRgba, final float lineWidthPx, final int primaryTexId, final int altTexId,
			final boolean hasRot, final boolean outOfPlaneRot, final double maxEnvDim, final int pickId) {
		if (depth == 0d && geom instanceof Polygon p && p.getNumInteriorRing() == 0
				&& isFlatXY(p.getExteriorRing())) {
			final Envelope env = p.getEnvelopeInternal();
			if (!env.isNull()) {
				final float rx = (float) (env.getWidth() * 0.5d);
				final float ry = (float) (env.getHeight() * 0.5d);
				if (rx > 0f && ry > 0f) {
					scratchCenter.set((float) env.centre().x, (float) -env.centre().y, (float) safeZ(p));
					if (primaryTexId <= 0 && !outOfPlaneRot) {
						float r = Math.max(rx, ry);
						if (hasObjXform) {
							scratchObjectXform.transformPosition(scratchCenter);
							r *= extractUniformScale(scratchObjectXform);
						}
						emitSdf2D(builder, true, scratchCenter.x, scratchCenter.y, scratchCenter.z, r, r, 0f, empty,
								fillRgba, borderRgba, lineWidthPx, attributes, pickId);
						return;
					}
					// Use the built-in instanced circle mesh for 3D-rotated or textured flat circles instead of
					// triangulating every polygon on the CPU.
					if (!empty && (fillRgba != 0 || primaryTexId > 0)) {
						scratchNormal.set(0f, 0f, 1f);
						scratchTangent.set(1f, 0f, 0f);
						emitAlignedInstance(builder, MeshLibrary.MESH_CIRCLE, primaryTexId, hasObjXform, scratchCenter,
								scratchNormal, scratchTangent, rx, ry, 1f, attributes, fillRgba, pickId);
					}
					if (borderRgba != 0) {
						encodePolygonBorders(builder, p, attributes, hasObjXform, borderRgba, lineWidthPx, pickId);
					}
					return;
				}
			}
		}
		if (geom instanceof Polygon poly) {
			if (depth != 0d) {
				encodePolyhedron(builder, poly, depth, attributes, hasObjXform, empty, fillRgba, borderRgba,
						lineWidthPx, primaryTexId, altTexId, pickId);
			} else {
				encodePolygon(builder, poly, attributes, hasObjXform, empty, fillRgba, borderRgba, lineWidthPx,
						primaryTexId, pickId);
			}
		} else if (geom instanceof GeometryCollection gc) {
			recurseCollection(builder, gc, attributes, depth, hasObjXform, empty, fillRgba, borderRgba, lineWidthPx,
					primaryTexId, altTexId, hasRot, outOfPlaneRot, maxEnvDim, pickId);
		} else if (geom instanceof LineString ls) {
			encodePlanOrLine(builder, ls, depth, attributes, hasObjXform, empty, fillRgba, borderRgba, lineWidthPx,
					primaryTexId, pickId);
		}
	}

	private void encodeSquareOrRounded(final LayerBuilder builder, final Geometry geom, final boolean rounded,
			final double depth, final IDrawingAttributes attributes, final boolean hasObjXform, final boolean empty,
			final int fillRgba, final int borderRgba, final float lineWidthPx, final int primaryTexId,
			final int altTexId, final boolean hasRot, final boolean outOfPlaneRot, final double maxEnvDim,
			final int pickId) {
		if (depth == 0d && primaryTexId <= 0 && !hasRot && geom instanceof Polygon poly
				&& poly.getNumInteriorRing() == 0 && poly.isRectangle() && isFlatXY(poly.getExteriorRing())) {
			final Envelope env = poly.getEnvelopeInternal();
			if (!env.isNull()) {
				scratchCenter.set((float) env.centre().x, (float) -env.centre().y, (float) safeZ(poly));
				float hw = (float) (env.getWidth() * 0.5d);
				float hh = (float) (env.getHeight() * 0.5d);
				if (hasObjXform) {
					scratchObjectXform.transformPosition(scratchCenter);
					final float s = extractUniformScale(scratchObjectXform);
					hw *= s;
					hh *= s;
				}
				final float cornerR = rounded ? Math.min(hw, hh) * 0.2f : 0f;
				emitSdf2D(builder, false, scratchCenter.x, scratchCenter.y, scratchCenter.z, hw, hh, cornerR, empty,
						fillRgba, borderRgba, lineWidthPx, attributes, pickId);
				return;
			}
		}
		if (geom instanceof Polygon poly) {
			if (depth != 0d) {
				encodePolyhedron(builder, poly, depth, attributes, hasObjXform, empty, fillRgba, borderRgba,
						lineWidthPx, primaryTexId, altTexId, pickId);
			} else {
				encodePolygon(builder, poly, attributes, hasObjXform, empty, fillRgba, borderRgba, lineWidthPx,
						primaryTexId, pickId);
			}
		} else if (geom instanceof GeometryCollection gc) {
			recurseCollection(builder, gc, attributes, depth, hasObjXform, empty, fillRgba, borderRgba, lineWidthPx,
					primaryTexId, altTexId, hasRot, outOfPlaneRot, maxEnvDim, pickId);
		}
	}

	private static void emitSdf2D(final LayerBuilder builder, final boolean circle, final float cx, final float cy,
			final float cz, final float halfW, final float halfH, final float cornerRadius, final boolean empty,
			final int fillRgba, final int borderRgba, final float lineWidthPx, final IDrawingAttributes attributes,
			final int pickId) {
		final boolean hasFill = !empty && fillRgba != 0;
		final boolean hasBorder = borderRgba != 0;
		if (!hasFill && !hasBorder) return;

		final int haloRgba = packHaloRgba(attributes);
		final float haloWidthPx = haloRgba != 0 ? resolveHaloWidth(attributes) : 0f;
		final boolean hasHalo = haloRgba != 0 && haloWidthPx > 0f;

		int flags = 0;
		if (circle) flags |= VertexLayouts.SDF_FLAG_CIRCLE;
		if (hasFill) flags |= VertexLayouts.SDF_FLAG_FILLED;
		if (hasBorder) flags |= VertexLayouts.SDF_FLAG_BORDER;
		if (hasHalo) flags |= VertexLayouts.SDF_FLAG_HALO;
		if (attributes.isSelected()) flags |= VertexLayouts.SDF_FLAG_SELECTED;
		if (attributes.isLighting()) flags |= VertexLayouts.SDF_FLAG_LIT;

		final boolean transparent = (hasFill && ((fillRgba >>> 24) & 0xFF) < 255)
				|| (hasBorder && ((borderRgba >>> 24) & 0xFF) < 255);
		builder.addSdf2D(transparent, cx, cy, cz, halfW, halfH, cornerRadius, hasBorder ? lineWidthPx : 0f,
				haloWidthPx, hasFill ? fillRgba : 0, borderRgba, haloRgba, flags, pickId);
	}

	// -------------------------------------------------------------------------
	// Polygon triangulation & Polyhedron extrusion (24-byte merged mesh bucket)
	// -------------------------------------------------------------------------

	private void encodePolygon(final LayerBuilder builder, final Polygon poly, final IDrawingAttributes attributes,
			final boolean hasObjXform, final boolean empty, final int fillRgba, final int borderRgba,
			final float lineWidthPx, final int texId, final int pickId) {
		final boolean hasFill = !empty && (fillRgba != 0 || texId > 0);
		if (hasFill) {
			final PolygonTriangulator.Result res = triangulator.triangulateInternal(poly);
			if (res != null && res.triangulation().indexCount() >= 3) {
				final int colorRgba = fillRgba != 0 ? fillRgba : WHITE_RGBA;
				final boolean transparent = isAlphaTranslucent(colorRgba);
				final boolean textured = texId > 0;
				final long bucketKey = LayerBuilder.meshBucketKey(texId, transparent, attributes.isLighting(), textured,
						false, attributes.isCastShadow());
				final PolygonTriangulator.Triangulation tri = res.triangulation();
				final float[] xyz = tri.xyz();
				final int vertCount = tri.vertexCount();

				float nx = tri.nx();
				float ny = tri.ny();
				float nz = tri.nz();
				if (hasObjXform) {
					scratchNormal.set(nx, ny, nz);
					scratchNormalMat.transformDirection(scratchNormal).normalize();
					nx = scratchNormal.x;
					ny = scratchNormal.y;
					nz = scratchNormal.z;
				}

				final float invW = res.widthU() > 1e-6f ? 1f / res.widthU() : 0f;
				final float invH = res.heightV() > 1e-6f ? 1f / res.heightV() : 0f;
				final int[] mapped = new int[vertCount];
				for (int i = 0; i < vertCount; i++) {
					final float lx = xyz[i * 3];
					final float ly = xyz[i * 3 + 1];
					final float lz = xyz[i * 3 + 2];
					float wx = lx;
					float wy = ly;
					float wz = lz;
					if (hasObjXform) {
						scratchVec0.set(lx, ly, lz);
						scratchObjectXform.transformPosition(scratchVec0);
						wx = scratchVec0.x;
						wy = scratchVec0.y;
						wz = scratchVec0.z;
					}
					final float u = textured
							? (float) ((PolygonTriangulator.projectU(res.axis(), lx, ly, lz) - res.minU()) * invW)
							: 0f;
					final float v = textured
							? (float) ((PolygonTriangulator.projectV(res.axis(), lx, ly, lz) - res.minV()) * invH)
							: 0f;
					mapped[i] = builder.addMeshVertex(bucketKey, wx, wy, wz, nx, ny, nz, colorRgba, u, v, pickId);
				}

				final int[] idx = tri.indices();
				final int idxCount = tri.indexCount();
				for (int i = 0; i + 2 < idxCount; i += 3) {
					builder.addMeshTriangle(bucketKey, mapped[idx[i]], mapped[idx[i + 1]], mapped[idx[i + 2]]);
				}
			}
		}

		if (borderRgba != 0) {
			encodePolygonBorders(builder, poly, attributes, hasObjXform, borderRgba, lineWidthPx, pickId);
		}
	}

	private void encodePolyhedron(final LayerBuilder builder, final Polygon poly, final double depth,
			final IDrawingAttributes attributes, final boolean hasObjXform, final boolean empty, final int fillRgba,
			final int borderRgba, final float lineWidthPx, final int primaryTexId, final int altTexId,
			final int pickId) {
		final PolygonTriangulator.Result res = triangulator.triangulateInternal(poly);
		if (res == null || res.triangulation().indexCount() < 3) return;
		final PolygonTriangulator.Triangulation tri = res.triangulation();

		// PolygonTriangulator flips tri.n whenever the dominant projection axis (X/Y/Z) is negative; undo that flip via
		// res.normalNegated() so extrusion always follows the ring's raw Newell normal * depth continuously across 90°/270°.
		final double effectiveDepth = res.normalNegated() ? -depth : depth;
		final float ex = (float) (tri.nx() * effectiveDepth);
		final float ey = (float) (tri.ny() * effectiveDepth);
		final float ez = (float) (tri.nz() * effectiveDepth);

		// For negative effectiveDepth, put bottom cap at +d and top cap at 0 so normals remain outward.
		final float botOffX = effectiveDepth >= 0d ? 0f : ex;
		final float botOffY = effectiveDepth >= 0d ? 0f : ey;
		final float botOffZ = effectiveDepth >= 0d ? 0f : ez;
		final float topOffX = effectiveDepth >= 0d ? ex : 0f;
		final float topOffY = effectiveDepth >= 0d ? ey : 0f;
		final float topOffZ = effectiveDepth >= 0d ? ez : 0f;

		final boolean hasFill = !empty && (fillRgba != 0 || primaryTexId > 0 || altTexId > 0);
		if (hasFill) {
			final int colorRgba = fillRgba != 0 ? fillRgba : WHITE_RGBA;
			final boolean transparent = isAlphaTranslucent(colorRgba);
			final boolean lit = attributes.isLighting();
			final float[] xyz = tri.xyz();
			final int vertCount = tri.vertexCount();
			final int[] idx = tri.indices();
			final int idxCount = tri.indexCount();

			// Caps use primary texture.
			final boolean capTextured = primaryTexId > 0;
			final long capKey = LayerBuilder.meshBucketKey(primaryTexId, transparent, lit, capTextured, false,
					attributes.isCastShadow());
			final float invW = res.widthU() > 1e-6f ? 1f / res.widthU() : 0f;
			final float invH = res.heightV() > 1e-6f ? 1f / res.heightV() : 0f;

			float tnx = tri.nx(), tny = tri.ny(), tnz = tri.nz();
			if (hasObjXform) {
				scratchNormal.set(tnx, tny, tnz);
				scratchNormalMat.transformDirection(scratchNormal).normalize();
				tnx = scratchNormal.x;
				tny = scratchNormal.y;
				tnz = scratchNormal.z;
			}
			final float bnx = -tnx, bny = -tny, bnz = -tnz;

			final int[] botMap = new int[vertCount];
			final int[] topMap = new int[vertCount];
			for (int i = 0; i < vertCount; i++) {
				final float lx = xyz[i * 3];
				final float ly = xyz[i * 3 + 1];
				final float lz = xyz[i * 3 + 2];
				final float u = capTextured
						? (float) ((PolygonTriangulator.projectU(res.axis(), lx, ly, lz) - res.minU()) * invW)
						: 0f;
				final float v = capTextured
						? (float) ((PolygonTriangulator.projectV(res.axis(), lx, ly, lz) - res.minV()) * invH)
						: 0f;

				float bx = lx + botOffX, by = ly + botOffY, bz = lz + botOffZ;
				float tx = lx + topOffX, ty = ly + topOffY, tz = lz + topOffZ;
				if (hasObjXform) {
					scratchVec0.set(bx, by, bz);
					scratchObjectXform.transformPosition(scratchVec0);
					bx = scratchVec0.x;
					by = scratchVec0.y;
					bz = scratchVec0.z;
					scratchVec0.set(tx, ty, tz);
					scratchObjectXform.transformPosition(scratchVec0);
					tx = scratchVec0.x;
					ty = scratchVec0.y;
					tz = scratchVec0.z;
				}
				botMap[i] = builder.addMeshVertex(capKey, bx, by, bz, bnx, bny, bnz, colorRgba, u, v, pickId);
				topMap[i] = builder.addMeshVertex(capKey, tx, ty, tz, tnx, tny, tnz, colorRgba, u, v, pickId);
			}
			for (int i = 0; i + 2 < idxCount; i += 3) {
				final int i0 = idx[i], i1 = idx[i + 1], i2 = idx[i + 2];
				// Bottom cap reversed winding so its normal faces -n.
				builder.addMeshTriangle(capKey, botMap[i0], botMap[i2], botMap[i1]);
				builder.addMeshTriangle(capKey, topMap[i0], topMap[i1], topMap[i2]);
			}

			// Lateral side quads use alternate texture if provided, else primary texture.
			final int sideTexId = altTexId > 0 ? altTexId : primaryTexId;
			final boolean sideTextured = sideTexId > 0;
			final long sideKey = LayerBuilder.meshBucketKey(sideTexId, transparent, lit, sideTextured, false,
					attributes.isCastShadow());
			final int[] ringStarts = res.ringStarts();
			final int[] ringCounts = res.ringCounts();
			final boolean[] holesCcw = res.holesOriginallyCcw();

			// Exterior ring walls: walk CCW so (edge x normal) points outward.
			emitExtrudedRingSides(builder, sideKey, xyz, ringStarts[0], ringCounts[0], res.outerOriginallyCcw(),
					botOffX, botOffY, botOffZ, topOffX, topOffY, topOffZ, tri.nx(), tri.ny(), tri.nz(), hasObjXform,
					colorRgba, sideTextured, pickId);

			// Interior hole walls: walk CW so (edge x normal) points inward into the hole (outward from solid).
			for (int h = 0; h < holesCcw.length; h++) {
				emitExtrudedRingSides(builder, sideKey, xyz, ringStarts[h + 1], ringCounts[h + 1], !holesCcw[h],
						botOffX, botOffY, botOffZ, topOffX, topOffY, topOffZ, tri.nx(), tri.ny(), tri.nz(), hasObjXform,
						colorRgba, sideTextured, pickId);
			}
		}

		if (borderRgba != 0) {
			scratchNormal.set(tri.nx(), tri.ny(), tri.nz());
			encodeExtrudedBorders(builder, poly, attributes, scratchNormal, effectiveDepth, hasObjXform, borderRgba,
					lineWidthPx, pickId);
		}
	}

	private void emitExtrudedRingSides(final LayerBuilder builder, final long sideKey, final float[] xyz,
			final int ringStart, final int ringCount, final boolean alreadyDesiredOrder, final float botOffX,
			final float botOffY, final float botOffZ, final float topOffX, final float topOffY, final float topOffZ,
			final float normX, final float normY, final float normZ, final boolean hasObjXform, final int colorRgba,
			final boolean textured, final int pickId) {
		for (int i = 0; i < ringCount; i++) {
			final int idxA = alreadyDesiredOrder ? ringStart + i : ringStart + (ringCount - 1 - i);
			final int nextStep = i + 1 == ringCount ? 0 : i + 1;
			final int idxB = alreadyDesiredOrder ? ringStart + nextStep : ringStart + (ringCount - 1 - nextStep);

			final float ax = xyz[idxA * 3];
			final float ay = xyz[idxA * 3 + 1];
			final float az = xyz[idxA * 3 + 2];
			final float bx = xyz[idxB * 3];
			final float by = xyz[idxB * 3 + 1];
			final float bz = xyz[idxB * 3 + 2];

			final float ex = bx - ax;
			final float ey = by - ay;
			final float ez = bz - az;
			// Outward normal = edge x extrusionNormal.
			float fnx = ey * normZ - ez * normY;
			float fny = ez * normX - ex * normZ;
			float fnz = ex * normY - ey * normX;
			final float fLen = (float) Math.sqrt(fnx * fnx + fny * fny + fnz * fnz);
			if (fLen <= 1e-7f) continue;
			fnx /= fLen;
			fny /= fLen;
			fnz /= fLen;

			float a0x = ax + botOffX, a0y = ay + botOffY, a0z = az + botOffZ;
			float b0x = bx + botOffX, b0y = by + botOffY, b0z = bz + botOffZ;
			float b1x = bx + topOffX, b1y = by + topOffY, b1z = bz + topOffZ;
			float a1x = ax + topOffX, a1y = ay + topOffY, a1z = az + topOffZ;

			if (hasObjXform) {
				scratchVec0.set(a0x, a0y, a0z);
				scratchObjectXform.transformPosition(scratchVec0);
				a0x = scratchVec0.x; a0y = scratchVec0.y; a0z = scratchVec0.z;

				scratchVec0.set(b0x, b0y, b0z);
				scratchObjectXform.transformPosition(scratchVec0);
				b0x = scratchVec0.x; b0y = scratchVec0.y; b0z = scratchVec0.z;

				scratchVec0.set(b1x, b1y, b1z);
				scratchObjectXform.transformPosition(scratchVec0);
				b1x = scratchVec0.x; b1y = scratchVec0.y; b1z = scratchVec0.z;

				scratchVec0.set(a1x, a1y, a1z);
				scratchObjectXform.transformPosition(scratchVec0);
				a1x = scratchVec0.x; a1y = scratchVec0.y; a1z = scratchVec0.z;

				scratchNormal.set(fnx, fny, fnz);
				scratchNormalMat.transformDirection(scratchNormal).normalize();
				fnx = scratchNormal.x; fny = scratchNormal.y; fnz = scratchNormal.z;
			}

			// Uploaded BufferedImages are top-down (v = 0 at top row, v = 1 at bottom row).
			final int v0 = builder.addMeshVertex(sideKey, a0x, a0y, a0z, fnx, fny, fnz, colorRgba, 0f,
					textured ? 1f : 0f, pickId);
			final int v1 = builder.addMeshVertex(sideKey, b0x, b0y, b0z, fnx, fny, fnz, colorRgba,
					textured ? 1f : 0f, textured ? 1f : 0f, pickId);
			final int v2 = builder.addMeshVertex(sideKey, b1x, b1y, b1z, fnx, fny, fnz, colorRgba,
					textured ? 1f : 0f, 0f, pickId);
			final int v3 = builder.addMeshVertex(sideKey, a1x, a1y, a1z, fnx, fny, fnz, colorRgba, 0f, 0f, pickId);
			builder.addMeshTriangle(sideKey, v0, v1, v2);
			builder.addMeshTriangle(sideKey, v0, v2, v3);
		}
	}

	// -------------------------------------------------------------------------
	// Plans, Polylines & Borders (64-byte adjacency-aware polyline segments)
	// -------------------------------------------------------------------------

	private void encodePlanOrLine(final LayerBuilder builder, final Geometry geom, final double depth,
			final IDrawingAttributes attributes, final boolean hasObjXform, final boolean empty, final int fillRgba,
			final int borderRgba, final float lineWidthPx, final int texId, final int pickId) {
		final CoordinateSequence seq = primarySequence(geom);
		if (seq == null || seq.size() < 2) return;
		final boolean closed = isClosedSequence(seq) || geom instanceof Polygon;

		if (depth != 0d) {
			final boolean hasFill = !empty && (fillRgba != 0 || texId > 0);
			if (hasFill) {
				final int colorRgba = fillRgba != 0 ? fillRgba : WHITE_RGBA;
				final boolean textured = texId > 0;
				final long key = LayerBuilder.meshBucketKey(texId, isAlphaTranslucent(colorRgba),
						attributes.isLighting(), textured, false, attributes.isCastShadow());
				final float dz = (float) depth;
				final float zBot = dz >= 0f ? 0f : dz;
				final float zTop = dz >= 0f ? dz : 0f;

				for (int i = 0, n = seq.size(); i < n - 1; i++) {
					readYNegated(seq, i, scratchVec0);
					readYNegated(seq, i + 1, scratchVec1);
					final float ex = scratchVec1.x - scratchVec0.x;
					final float ey = scratchVec1.y - scratchVec0.y;
					final float len = (float) Math.hypot(ex, ey);
					if (len <= 1e-7f) continue;
					// Match (b - a) x (0, 0, +1) = (ey, -ex, 0), matching triangle winding (v0, v1, v2).
					float fnx = ey / len;
					float fny = -ex / len;
					float fnz = 0f;

					float a0x = scratchVec0.x, a0y = scratchVec0.y, a0z = scratchVec0.z + zBot;
					float b0x = scratchVec1.x, b0y = scratchVec1.y, b0z = scratchVec1.z + zBot;
					float b1x = scratchVec1.x, b1y = scratchVec1.y, b1z = scratchVec1.z + zTop;
					float a1x = scratchVec0.x, a1y = scratchVec0.y, a1z = scratchVec0.z + zTop;
					if (hasObjXform) {
						scratchVec2.set(a0x, a0y, a0z);
						scratchObjectXform.transformPosition(scratchVec2);
						a0x = scratchVec2.x; a0y = scratchVec2.y; a0z = scratchVec2.z;
						scratchVec2.set(b0x, b0y, b0z);
						scratchObjectXform.transformPosition(scratchVec2);
						b0x = scratchVec2.x; b0y = scratchVec2.y; b0z = scratchVec2.z;
						scratchVec2.set(b1x, b1y, b1z);
						scratchObjectXform.transformPosition(scratchVec2);
						b1x = scratchVec2.x; b1y = scratchVec2.y; b1z = scratchVec2.z;
						scratchVec2.set(a1x, a1y, a1z);
						scratchObjectXform.transformPosition(scratchVec2);
						a1x = scratchVec2.x; a1y = scratchVec2.y; a1z = scratchVec2.z;
						scratchNormal.set(fnx, fny, fnz);
						scratchNormalMat.transformDirection(scratchNormal).normalize();
						fnx = scratchNormal.x; fny = scratchNormal.y; fnz = scratchNormal.z;
					}
					final int v0 = builder.addMeshVertex(key, a0x, a0y, a0z, fnx, fny, fnz, colorRgba, 0f, 0f, pickId);
					final int v1 = builder.addMeshVertex(key, b0x, b0y, b0z, fnx, fny, fnz, colorRgba,
							textured ? 1f : 0f, 0f, pickId);
					final int v2 = builder.addMeshVertex(key, b1x, b1y, b1z, fnx, fny, fnz, colorRgba,
							textured ? 1f : 0f, textured ? 1f : 0f, pickId);
					final int v3 = builder.addMeshVertex(key, a1x, a1y, a1z, fnx, fny, fnz, colorRgba, 0f,
							textured ? 1f : 0f, pickId);
					builder.addMeshTriangle(key, v0, v1, v2);
					builder.addMeshTriangle(key, v0, v2, v3);
				}
			}
			if (borderRgba != 0) {
				encodeSequencePolyline(builder, attributes, seq, closed, hasObjXform, 0f, 0f, 0f, borderRgba,
						lineWidthPx, pickId);
				encodeSequencePolyline(builder, attributes, seq, closed, hasObjXform, 0f, 0f, (float) depth, borderRgba,
						lineWidthPx, pickId);
			}
			return;
		}

		final int rgba = borderRgba != 0 ? borderRgba : fillRgba;
		if (rgba != 0) {
			encodeSequencePolyline(builder, attributes, seq, closed, hasObjXform, 0f, 0f, 0f, rgba, lineWidthPx,
					pickId);
		}
	}

	private void encodePolygonBorders(final LayerBuilder builder, final Polygon poly,
			final IDrawingAttributes attributes, final boolean hasObjXform, final int borderRgba,
			final float lineWidthPx, final int pickId) {
		encodeSequencePolyline(builder, attributes, poly.getExteriorRing().getCoordinateSequence(), true, hasObjXform,
				0f, 0f, 0f, borderRgba, lineWidthPx, pickId);
		final int holes = poly.getNumInteriorRing();
		for (int h = 0; h < holes; h++) {
			encodeSequencePolyline(builder, attributes, poly.getInteriorRingN(h).getCoordinateSequence(), true,
					hasObjXform, 0f, 0f, 0f, borderRgba, lineWidthPx, pickId);
		}
	}

	private void encodeExtrudedBorders(final LayerBuilder builder, final Polygon poly,
			final IDrawingAttributes attributes, final Vector3f unitNormal, final double depth,
			final boolean hasObjXform, final int borderRgba, final float lineWidthPx, final int pickId) {
		final float ex = (float) (unitNormal.x * depth);
		final float ey = (float) (unitNormal.y * depth);
		final float ez = (float) (unitNormal.z * depth);
		encodeSequencePolyline(builder, attributes, poly.getExteriorRing().getCoordinateSequence(), true, hasObjXform,
				0f, 0f, 0f, borderRgba, lineWidthPx, pickId);
		encodeSequencePolyline(builder, attributes, poly.getExteriorRing().getCoordinateSequence(), true, hasObjXform,
				ex, ey, ez, borderRgba, lineWidthPx, pickId);
		final int holes = poly.getNumInteriorRing();
		for (int h = 0; h < holes; h++) {
			final CoordinateSequence hs = poly.getInteriorRingN(h).getCoordinateSequence();
			encodeSequencePolyline(builder, attributes, hs, true, hasObjXform, 0f, 0f, 0f, borderRgba, lineWidthPx,
					pickId);
			encodeSequencePolyline(builder, attributes, hs, true, hasObjXform, ex, ey, ez, borderRgba, lineWidthPx,
					pickId);
		}
		// Vertical pillars connecting bottom and top exterior vertices.
		final CoordinateSequence ext = poly.getExteriorRing().getCoordinateSequence();
		final int count = ext.size() > 1 && isClosedSequence(ext) ? ext.size() - 1 : ext.size();
		for (int i = 0; i < count; i++) {
			readYNegated(ext, i, scratchVec0);
			emitSegment(builder, attributes, hasObjXform, scratchVec0.x, scratchVec0.y, scratchVec0.z, scratchVec0.x,
					scratchVec0.y, scratchVec0.z, scratchVec0.x + ex, scratchVec0.y + ey, scratchVec0.z + ez,
					scratchVec0.x + ex, scratchVec0.y + ey, scratchVec0.z + ez, borderRgba, lineWidthPx, 0f, false,
					false, pickId);
		}
	}

	private void emitOutlineForPrimitive(final LayerBuilder builder, final Geometry geom,
			final IDrawingAttributes attributes, final boolean hasObjXform, final int borderRgba,
			final float lineWidthPx, final int pickId) {
		if (geom instanceof Polygon poly) {
			encodePolygonBorders(builder, poly, attributes, hasObjXform, borderRgba, lineWidthPx, pickId);
		} else if (geom instanceof LineString ls) {
			encodeSequencePolyline(builder, attributes, ls.getCoordinateSequence(), ls.isClosed(), hasObjXform, 0f, 0f,
					0f, borderRgba, lineWidthPx, pickId);
		}
	}

	private void encodeSequencePolyline(final LayerBuilder builder, final IDrawingAttributes attributes,
			final CoordinateSequence seq, final boolean closed, final boolean hasObjXform, final float offX,
			final float offY, final float offZ, final int rgba, final float widthPx, final int pickId) {
		polylineEncoder.encodeCoordinateSequence(builder, seq, closed, hasObjXform ? scratchObjectXform : null, offX,
				offY, offZ, rgba, widthPx, PolylineEncoder.resolveCap(attributes),
				PolylineEncoder.resolveJoin(attributes), PolylineEncoder.resolveStyle(attributes), pickId,
				forceTransparentBorders);
	}

	/** Emits a polyline segment and returns its transformed world-space length for dash distance accumulation. */
	private float emitSegment(final LayerBuilder builder, final IDrawingAttributes attributes,
			final boolean hasObjXform, final float pxIn, final float pyIn, final float pzIn, final float axIn,
			final float ayIn, final float azIn, final float bxIn, final float byIn, final float bzIn, final float nxIn,
			final float nyIn, final float nzIn, final int rgba, final float widthPx, final float distA,
			final boolean hasPrev, final boolean hasNext, final int pickId) {
		float px = pxIn, py = pyIn, pz = pzIn;
		float ax = axIn, ay = ayIn, az = azIn;
		float bx = bxIn, by = byIn, bz = bzIn;
		float nx = nxIn, ny = nyIn, nz = nzIn;
		if (hasObjXform) {
			scratchVec0.set(px, py, pz);
			scratchObjectXform.transformPosition(scratchVec0);
			px = scratchVec0.x; py = scratchVec0.y; pz = scratchVec0.z;

			scratchVec0.set(ax, ay, az);
			scratchObjectXform.transformPosition(scratchVec0);
			ax = scratchVec0.x; ay = scratchVec0.y; az = scratchVec0.z;

			scratchVec0.set(bx, by, bz);
			scratchObjectXform.transformPosition(scratchVec0);
			bx = scratchVec0.x; by = scratchVec0.y; bz = scratchVec0.z;

			scratchVec0.set(nx, ny, nz);
			scratchObjectXform.transformPosition(scratchVec0);
			nx = scratchVec0.x; ny = scratchVec0.y; nz = scratchVec0.z;
		}
		builder.addPolylineSegment(forceTransparentBorders || isAlphaTranslucent(rgba), widthPx < 0f, px, py, pz, ax,
				ay, az, bx, by, bz, nx, ny, nz, rgba, widthPx, distA, PolylineEncoder.resolveCap(attributes),
				PolylineEncoder.resolveJoin(attributes), PolylineEncoder.resolveStyle(attributes), hasPrev, hasNext,
				pickId);
		final float dx = bx - ax;
		final float dy = by - ay;
		final float dz = bz - az;
		return (float) Math.sqrt(dx * dx + dy * dy + dz * dz);
	}

	// -------------------------------------------------------------------------
	// Transform & geometry frame helpers
	// -------------------------------------------------------------------------

	private boolean buildObjectTransform(final Geometry geom, final IDrawingAttributes attributes,
			final IShape.Type type, final double depth, final Matrix4f out) {
		final IPoint explicitLoc = attributes.getLocation();
		final AxisAngle rot = attributes.getRotation();
		final Scaling3D size = attributes.getSize();
		final boolean hasRot = rot != null && rot.getAngle() != 0d;
		final boolean hasSize = size != null;
		if (explicitLoc == null && !hasRot && !hasSize) {
			out.identity();
			return false;
		}

		computeCenter(geom, scratchCenter);
		final float targetX = explicitLoc != null ? (float) explicitLoc.getX() : scratchCenter.x;
		final float targetY = explicitLoc != null ? (float) -explicitLoc.getY() : scratchCenter.y;
		float targetZ = explicitLoc != null ? (float) explicitLoc.getZ() : scratchCenter.z;

		float pivotOffZ = 0f;
		if (explicitLoc == null && hasRot && depth != 0d) {
			pivotOffZ = switch (type) {
				case SPHERE -> (float) depth;
				case CYLINDER, PYRAMID, CONE, BOX, CUBE -> (float) (depth * 0.5d);
				default -> 0f;
			};
			targetZ += pivotOffZ;
		}

		float scaleFactor = 1f;
		if (hasSize) {
			final Envelope env = geom.getEnvelopeInternal();
			if (!env.isNull()) {
				final double envW = env.getWidth();
				final double envH = env.getHeight();
				final double envD = computeZSpan(geom, depth);
				double f = Double.POSITIVE_INFINITY;
				if (envW > EPS) f = Math.min(f, size.getX() / envW);
				if (envH > EPS) f = Math.min(f, size.getY() / envH);
				if (envD > EPS && size.getZ() != 0d) f = Math.min(f, size.getZ() / envD);
				if (Double.isFinite(f) && f > 0d) {
					scaleFactor = (float) f;
				}
			}
		}

		out.identity().translate(targetX, targetY, targetZ);
		GL4Graphics.applyRotation(out, rot);
		if (scaleFactor != 1f) {
			out.scale(scaleFactor, scaleFactor, scaleFactor);
		}
		out.translate(-scratchCenter.x, -scratchCenter.y, -(scratchCenter.z + pivotOffZ));
		return true;
	}

	private void emitAlignedInstance(final LayerBuilder builder, final int builtInMeshId, final int texId,
			final boolean hasObjXform, final Vector3f center, final Vector3f normal, final Vector3f tangent,
			final float sx, final float sy, final float sz, final IDrawingAttributes attributes, final int fillRgba,
			final int pickId) {
		emitAlignedInstance(builder, builtInMeshId, texId, 0, hasObjXform, center, normal, tangent, sx, sy, sz,
				attributes, fillRgba, pickId);
	}

	private void computeAlignedInstanceModel(final boolean hasObjXform, final Vector3f center, final Vector3f normal,
			final Vector3f tangent, final float sx, final float sy, final float sz) {
		buildFrameOrientation(normal, tangent, scratchQuat);
		if (hasObjXform) {
			scratchInstanceModel.set(scratchObjectXform).translate(center).rotate(scratchQuat).scale(sx, sy, sz);
		} else {
			scratchInstanceModel.identity().translate(center).rotate(scratchQuat).scale(sx, sy, sz);
		}
	}

	private void emitPreparedInstance(final LayerBuilder builder, final int builtInMeshId, final int texId,
			final int altTexId, final IDrawingAttributes attributes, final int fillRgba, final int pickId) {
		final int effectiveRgba = fillRgba != 0 ? fillRgba : WHITE_RGBA;
		final boolean transparent = isAlphaTranslucent(effectiveRgba);
		final int flags = GL4Graphics.buildInstanceFlags(attributes, Math.max(texId, altTexId), transparent);
		final int haloRgba = packHaloRgba(attributes);
		final float haloWidthPx = haloRgba != 0 ? resolveHaloWidth(attributes) : 0f;
		final float glow = resolveGlow(attributes);
		builder.addInstance(MeshLibrary.MESH_NONE, builtInMeshId, texId, altTexId, transparent, false,
				scratchInstanceModel, effectiveRgba, haloRgba, haloWidthPx, glow, flags, pickId, 0f, 0f, 1f, 1f);
	}

	private void emitAlignedInstance(final LayerBuilder builder, final int builtInMeshId, final int texId,
			final int altTexId, final boolean hasObjXform, final Vector3f center, final Vector3f normal,
			final Vector3f tangent, final float sx, final float sy, final float sz, final IDrawingAttributes attributes,
			final int fillRgba, final int pickId) {
		computeAlignedInstanceModel(hasObjXform, center, normal, tangent, sx, sy, sz);
		emitPreparedInstance(builder, builtInMeshId, texId, altTexId, attributes, fillRgba, pickId);
	}

	private void emitInstanceEdge(final LayerBuilder builder, final float x0, final float y0, final float z0,
			final float x1, final float y1, final float z1, final IDrawingAttributes attributes, final int rgba,
			final float widthPx, final int pickId) {
		scratchInstanceModel.transformPosition(scratchEdge0.set(x0, y0, z0));
		scratchInstanceModel.transformPosition(scratchEdge1.set(x1, y1, z1));
		builder.addPolylineSegment(forceTransparentBorders || isAlphaTranslucent(rgba), widthPx < 0f, scratchEdge0.x,
				scratchEdge0.y, scratchEdge0.z, scratchEdge0.x, scratchEdge0.y, scratchEdge0.z, scratchEdge1.x,
				scratchEdge1.y, scratchEdge1.z, scratchEdge1.x, scratchEdge1.y, scratchEdge1.z, rgba, widthPx, 0f,
				PolylineEncoder.resolveCap(attributes), PolylineEncoder.resolveJoin(attributes),
				PolylineEncoder.resolveStyle(attributes), false, false, pickId);
	}

	private void emitInstanceSquareRing(final LayerBuilder builder, final float z, final IDrawingAttributes attributes,
			final int rgba, final float widthPx, final int pickId) {
		transformInstancePoint(-0.5f, -0.5f, z, 0);
		transformInstancePoint(0.5f, -0.5f, z, 1);
		transformInstancePoint(0.5f, 0.5f, z, 2);
		transformInstancePoint(-0.5f, 0.5f, z, 3);
		emitClosedInstanceRing(builder, 4, attributes, rgba, widthPx, pickId);
	}

	/** Emits a 32-segment unit circle in plane {@code 0=XY, 1=XZ, 2=YZ} centered at {@code (0, 0, centerZ)}. */
	private void emitInstanceCircleRing(final LayerBuilder builder, final int plane, final float centerZ,
			final IDrawingAttributes attributes, final int rgba, final float widthPx, final int pickId) {
		final int n = scratchRingX.length;
		final double step = Math.PI * 2.0 / n;
		for (int i = 0; i < n; i++) {
			final float c = (float) Math.cos(i * step);
			final float s = (float) Math.sin(i * step);
			if (plane == 0) {
				transformInstancePoint(c, s, centerZ, i);
			} else if (plane == 1) {
				transformInstancePoint(c, 0f, centerZ + s, i);
			} else {
				transformInstancePoint(0f, c, centerZ + s, i);
			}
		}
		emitClosedInstanceRing(builder, n, attributes, rgba, widthPx, pickId);
	}

	private void transformInstancePoint(final float lx, final float ly, final float lz, final int index) {
		scratchInstanceModel.transformPosition(scratchEdge0.set(lx, ly, lz));
		scratchRingX[index] = scratchEdge0.x;
		scratchRingY[index] = scratchEdge0.y;
		scratchRingZ[index] = scratchEdge0.z;
	}

	private void emitClosedInstanceRing(final LayerBuilder builder, final int count,
			final IDrawingAttributes attributes, final int rgba, final float widthPx, final int pickId) {
		final boolean transparent = forceTransparentBorders || isAlphaTranslucent(rgba);
		final boolean worldWidth = widthPx < 0f;
		final int cap = PolylineEncoder.resolveCap(attributes);
		final int join = PolylineEncoder.resolveJoin(attributes);
		final int style = PolylineEncoder.resolveStyle(attributes);
		float dist = 0f;
		for (int i = 0; i < count; i++) {
			final int prev = (i - 1 + count) % count;
			final int next = (i + 1) % count;
			final int next2 = (i + 2) % count;
			final float ax = scratchRingX[i];
			final float ay = scratchRingY[i];
			final float az = scratchRingZ[i];
			final float bx = scratchRingX[next];
			final float by = scratchRingY[next];
			final float bz = scratchRingZ[next];
			builder.addPolylineSegment(transparent, worldWidth, scratchRingX[prev], scratchRingY[prev],
					scratchRingZ[prev], ax, ay, az, bx, by, bz, scratchRingX[next2], scratchRingY[next2],
					scratchRingZ[next2], rgba, widthPx, dist, cap, join, style, true, true, pickId);
			final float dx = bx - ax;
			final float dy = by - ay;
			final float dz = bz - az;
			dist += (float) Math.sqrt(dx * dx + dy * dy + dz * dz);
		}
	}

	static int packHaloRgba(final IDrawingAttributes attributes) {
		final IColor halo = attributes.getHaloColor();
		if (halo == null || halo == AdaptiveColor.INSTANCE) return 0;
		final int packed = GL4Graphics.packColor(halo, 1d);
		return ((packed >>> 24) & 0xFF) == 0 ? 0 : packed;
	}

	static float resolveHaloWidth(final IDrawingAttributes attributes) {
		final float w = attributes.getHaloWidth();
		return Float.isFinite(w) && w > 0f ? Math.clamp(w, 0.5f, 32f) : 0f;
	}

	static float resolveGlow(final IDrawingAttributes attributes) {
		final float glow = attributes.getGlow();
		return Float.isFinite(glow) && glow > 0f ? Math.clamp(glow, 0f, 8f) : 0f;
	}

	/** Builds a right-handed basis rotation mapping local {@code +Z} to {@code normal} and {@code +X} to {@code tangent}. */
	private void buildFrameOrientation(final Vector3f normal, final Vector3f tangent, final Quaternionf out) {
		float nzLen = normal.length();
		if (nzLen <= 1e-7f) {
			out.identity();
			return;
		}
		final float zx = normal.x / nzLen;
		final float zy = normal.y / nzLen;
		final float zz = normal.z / nzLen;

		// Orthonormalize X against Z.
		float xx = tangent.x;
		float xy = tangent.y;
		float xz = tangent.z;
		final float dot = xx * zx + xy * zy + xz * zz;
		xx -= dot * zx;
		xy -= dot * zy;
		xz -= dot * zz;
		float xLen = (float) Math.sqrt(xx * xx + xy * xy + xz * xz);
		if (xLen <= 1e-6f) {
			computeOrthogonalTangent(scratchNormal.set(zx, zy, zz), scratchBitangent);
			xx = scratchBitangent.x;
			xy = scratchBitangent.y;
			xz = scratchBitangent.z;
		} else {
			xx /= xLen;
			xy /= xLen;
			xz /= xLen;
		}

		final float yx = zy * xz - zz * xy;
		final float yy = zz * xx - zx * xz;
		final float yz = zx * xy - zy * xx;
		// JOML setFromNormalized expects orthonormal basis vectors in a dedicated scratch matrix so scratchNormalMat
		// stays intact for subsequent GeometryCollection sub-geometries.
		scratchBasisMat.identity();
		scratchBasisMat.m00(xx).m01(xy).m02(xz);
		scratchBasisMat.m10(yx).m11(yy).m12(yz);
		scratchBasisMat.m20(zx).m21(zy).m22(zz);
		out.setFromNormalized(scratchBasisMat);
	}

	private void computeRingFrame(final Geometry geom, final Vector3f centerOut, final Vector3f normalOut,
			final Vector3f tangentOut) {
		computeCenter(geom, centerOut);
		final CoordinateSequence seq = primarySequence(geom);
		if (seq == null || seq.size() < 3) {
			normalOut.set(0f, 0f, 1f);
			tangentOut.set(1f, 0f, 0f);
			return;
		}
		final int count = isClosedSequence(seq) ? seq.size() - 1 : seq.size();
		double nx = 0d, ny = 0d, nz = 0d;
		for (int i = 0; i < count; i++) {
			final int next = (i + 1 == count) ? 0 : i + 1;
			final double x0 = seq.getX(i), y0 = -seq.getY(i), z0 = safeZ(seq, i);
			final double x1 = seq.getX(next), y1 = -seq.getY(next), z1 = safeZ(seq, next);
			nx += (y0 - y1) * (z0 + z1);
			ny += (z0 - z1) * (x0 + x1);
			nz += (x0 - x1) * (y0 + y1);
		}
		final double len = Math.sqrt(nx * nx + ny * ny + nz * nz);
		if (len <= EPS) {
			normalOut.set(0f, 0f, 1f);
		} else {
			// Keep the raw Y-negated Newell normal (matching GeometryDrawer); GeometryDrawing / GamaShape.withRotation
			// already normalize closed rings, so flipping on nz < 0 here would cause 1-frame jumps on fp noise at nz ≈ 0.
			normalOut.set((float) (nx / len), (float) (ny / len), (float) (nz / len));
		}
		readYNegated(seq, 0, scratchVec0);
		tangentOut.set(centerOut).sub(scratchVec0);
		if (tangentOut.lengthSquared() <= 1e-12f) {
			computeOrthogonalTangent(normalOut, tangentOut);
		}
	}

	private static void computeCenter(final Geometry geom, final Vector3f out) {
		final CoordinateSequence seq = primarySequence(geom);
		if (seq != null && seq.size() > 0) {
			final int count = seq.size() > 1 && isClosedSequence(seq) ? seq.size() - 1 : seq.size();
			double sx = 0d, sy = 0d, sz = 0d;
			for (int i = 0; i < count; i++) {
				sx += seq.getX(i);
				sy += -seq.getY(i);
				sz += safeZ(seq, i);
			}
			out.set((float) (sx / count), (float) (sy / count), (float) (sz / count));
			return;
		}
		if (geom instanceof GeometryCollection) {
			// Match GamaShape.getLocation() and legacy GeometryObject.getCenterInto() in 3D (including Z).
			final IPoint center = GamaCoordinateSequenceFactory.pointsOf(geom).getCenter();
			if (center != null) {
				out.set((float) center.getX(), (float) -center.getY(),
						(float) (Double.isNaN(center.getZ()) ? 0d : center.getZ()));
				return;
			}
		}
		final Envelope env = geom.getEnvelopeInternal();
		if (!env.isNull()) {
			out.set((float) env.centre().x, (float) -env.centre().y, (float) safeZ(geom));
		} else {
			out.set(0f, 0f, 0f);
		}
	}

	private static double computeZSpan(final Geometry geom, final double depth) {
		double minZ = Double.POSITIVE_INFINITY;
		double maxZ = Double.NEGATIVE_INFINITY;
		final CoordinateSequence seq = primarySequence(geom);
		if (seq != null) {
			for (int i = 0, n = seq.size(); i < n; i++) {
				final double z = safeZ(seq, i);
				if (z < minZ) minZ = z;
				if (z > maxZ) maxZ = z;
			}
		}
		final double base = Double.isFinite(minZ) ? maxZ - minZ : 0d;
		return Math.max(base, Math.abs(depth));
	}

	private static void computeOrthogonalTangent(final Vector3f unitNormal, final Vector3f out) {
		if (Math.abs(unitNormal.z) < 0.9f) {
			out.set(-unitNormal.y, unitNormal.x, 0f).normalize();
		} else {
			out.set(0f, -unitNormal.z, unitNormal.y).normalize();
		}
	}

	private static CoordinateSequence primarySequence(final Geometry geom) {
		if (geom instanceof Polygon poly) return poly.getExteriorRing().getCoordinateSequence();
		if (geom instanceof LineString ls) return ls.getCoordinateSequence();
		if (geom instanceof Point pt) return pt.getCoordinateSequence();
		return null;
	}

	private static boolean isFlatXY(final LineString ring) {
		final CoordinateSequence seq = ring.getCoordinateSequence();
		if (seq.size() == 0) return true;
		final double z0 = safeZ(seq, 0);
		for (int i = 1, n = seq.size(); i < n; i++) {
			if (Math.abs(safeZ(seq, i) - z0) > 1e-6d) return false;
		}
		return true;
	}

	private static boolean isClosedSequence(final CoordinateSequence seq) {
		final int n = seq.size();
		if (n < 2) return false;
		return Math.abs(seq.getX(0) - seq.getX(n - 1)) <= EPS && Math.abs(seq.getY(0) - seq.getY(n - 1)) <= EPS
				&& Math.abs(safeZ(seq, 0) - safeZ(seq, n - 1)) <= EPS;
	}

	private static double ringPerimeterYNegated(final LineString ring) {
		return sequenceLengthYNegated(ring.getCoordinateSequence());
	}

	private static double sequenceLengthYNegated(final CoordinateSequence seq) {
		double sum = 0d;
		for (int i = 0, n = seq.size(); i < n - 1; i++) {
			final double dx = seq.getX(i + 1) - seq.getX(i);
			final double dy = seq.getY(i + 1) - seq.getY(i);
			final double dz = safeZ(seq, i + 1) - safeZ(seq, i);
			sum += Math.sqrt(dx * dx + dy * dy + dz * dz);
		}
		return sum;
	}

	private static void readYNegated(final CoordinateSequence seq, final int idx, final Vector3f out) {
		out.set((float) seq.getX(idx), (float) -seq.getY(idx), (float) safeZ(seq, idx));
	}

	private static double safeZ(final CoordinateSequence seq, final int idx) {
		final double z = seq.getZ(idx);
		return Double.isNaN(z) ? 0d : z;
	}

	private static double safeZ(final Geometry geom) {
		final var c = geom.getCoordinate();
		return c == null || Double.isNaN(c.z) ? 0d : c.z;
	}

	private static float extractUniformScale(final Matrix4f mat) {
		final float sx = (float) Math.sqrt(mat.m00() * mat.m00() + mat.m01() * mat.m01() + mat.m02() * mat.m02());
		return sx > 0f ? sx : 1f;
	}

	private static boolean isOutOfPlane(final AxisAngle rot) {
		return rot != null && rot.getAngle() != 0d
				&& (Math.abs(rot.getX()) > 1e-6d || Math.abs(rot.getY()) > 1e-6d);
	}

	private static boolean isAlphaTranslucent(final int rgba8) {
		return ((rgba8 >>> 24) & 0xFF) < 255;
	}
}
