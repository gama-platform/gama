/*******************************************************************************************************
 *
 * ShapeDrawer.java, in gama.core, is part of the source code of the GAMA modeling and simulation platform (v.2025-03).
 *
 * (c) 2007-2026 UMI 209 UMMISCO IRD/SU & Partners (IRIT, MIAT, ESPACE-DEV, CTU)
 *
 * Visit https://github.com/gama-platform/gama for license information and contacts.
 *
 ********************************************************************************************************/
package gama.gaml.statements.draw;

import java.awt.geom.Rectangle2D;
import java.lang.reflect.Method;

import org.locationtech.jts.geom.Geometry;
import org.locationtech.jts.geom.GeometryCollection;
import org.locationtech.jts.geom.util.AffineTransformation;
import org.locationtech.jts.operation.buffer.BufferParameters;

import gama.api.additions.delegates.IDrawDelegate;
import gama.api.exceptions.GamaRuntimeException;
import gama.api.exceptions.GamaRuntimeFileException;
import gama.api.gaml.expressions.IExpression;
import gama.api.gaml.expressions.IOperator;
import gama.api.compilation.artefacts.IArtefact;
import gama.api.gaml.types.Cast;
import gama.api.gaml.types.GamaFileType;
import gama.api.gaml.types.IType;
import gama.api.gaml.types.Types;
import gama.api.runtime.scope.IScope;
import gama.api.types.file.IGamaFile;
import gama.api.types.geometry.GamaShapeFactory;
import gama.api.types.geometry.IPoint;
import gama.api.types.geometry.IShape;
import gama.api.ui.displays.DrawingData;
import gama.api.ui.displays.IGraphicsScope;
import gama.api.ui.displays.IGraphics;
import gama.api.ui.layers.IDrawingAttributes;
import gama.api.utils.geometry.AxisAngle;
import gama.api.utils.geometry.GamaCoordinateSequenceFactory;
import gama.api.utils.geometry.GeometryUtils;
import gama.api.utils.geometry.ICoordinates;
import gama.api.utils.geometry.IEnvelope;
import gama.api.utils.geometry.Scaling3D;
import gama.api.utils.interfaces.IImageProvider;
import gama.api.utils.prefs.GamaPreferences;
import gama.api.utils.benchmark.StopWatch;
import gama.api.GAMA;
import gama.core.geometry.GamaCircleShape;
import gama.core.geometry.GamaLineShape;
import gama.core.geometry.GamaRectangleShape;
import gama.gaml.operators.spatial.SpatialCreation;

/**
 * The Class ShapeExecuter.
 */
public class ShapeDrawer implements IDrawDelegate {

	public IDrawDelegate prepare(final IExpression<?> expression, final boolean hasArrows, final boolean hasTextures) {
		if (hasArrows || hasTextures || !(expression instanceof IOperator<?> operator)
				|| !(operator.getPrototype() instanceof IArtefact.Operator prototype)
				|| !(prototype.getJavaBase() instanceof Method method)
				|| method.getDeclaringClass() != SpatialCreation.class) return this;
		final IShape.Type type = switch (method.getName()) {
			case "circle" -> IShape.Type.CIRCLE;
			case "sphere" -> IShape.Type.SPHERE;
			case "square" -> IShape.Type.SQUARE;
			case "cube" -> IShape.Type.CUBE;
			default -> null;
		};
		final Class<?>[] parameters = method.getParameterTypes();
		if (type == null || parameters.length != 2 || parameters[0] != IScope.class
				|| parameters[1] != Double.class) return this;
		return new PrimitiveDrawer(operator, type);
	}

	private static final class PrimitiveDrawer extends ShapeDrawer {

		private final IOperator<?> operator;
		private final IShape.Type type;

		PrimitiveDrawer(final IOperator<?> operator, final IShape.Type type) {
			this.operator = operator;
			this.type = type;
		}

		@Override
		public Rectangle2D executeOn(final IGraphicsScope scope, final DrawingData data, final IExpression<?>... items) {
			final IGraphics graphics = scope.getGraphics();
			if (!graphics.supportsPrimitiveDrawing()
					|| GamaPreferences.Displays.DISPLAY_ONLY_VISIBLE.getValue()) {
				return super.executeOn(scope, data, items);
			}
			final double operand;
			try (StopWatch watch = GAMA.benchmark(scope, operator)) {
				operand = Cast.asFloat(scope, operator.arg(0).value(scope));
				if (!Double.isFinite(operand)) {
					final String quantity = type == IShape.Type.CIRCLE || type == IShape.Type.SPHERE ? "radius" : "side size";
					throw GamaRuntimeException.error("The " + operator.literalValue() + " " + quantity
							+ " must be a finite number", scope);
				}
			}
			final double scale = type == IShape.Type.SQUARE ? Math.abs(operand) : operand;
			final IPoint center = scope.getAgent().getLocation();
			if (scale <= 0d) {
				final IShape point = GamaShapeFactory.buildPoint(center);
				return graphics.drawShape(point.getInnerGeometry(), computeAttributes(scope, data, point));
			}
			final Double defaultDepth = type == IShape.Type.SPHERE || type == IShape.Type.CUBE
					? Double.valueOf(scale) : null;
			final Double depth = data.depth.get() != null ? data.depth.get() : defaultDepth;
			final IDrawingAttributes attributes = new ShapeDrawingAttributes(Scaling3D.of(data.getSize()), depth,
					data.rotation.get(), data.getLocation(), data.empty.get(), data.color.get(), data.border.get(),
					null, scope.getAgent(), type, data.lineWidth.get(), data.getLighting(true));
			data.applyVisualEffects(attributes);
			return graphics.drawPrimitive(type, scale, center, attributes);
		}
	}

	/**
	 * Execute on.
	 *
	 * @param scope
	 *            the scope
	 * @param gr
	 *            the gr
	 * @param data
	 *            the data
	 * @return the rectangle 2 D
	 * @throws GamaRuntimeException
	 *             the gama runtime exception
	 */
	@Override
	public Rectangle2D executeOn(final IGraphicsScope scope, final DrawingData data, final IExpression<?>... items)
			throws GamaRuntimeException {
		final IShape shape = GamaShapeFactory.castToShape(scope, items[0].value(scope), false);
		if (shape == null || !shape.hasGeometry()) return null;

		// Early visibility culling: skip JTS materialization and transform work for shapes outside the visible region
		if (GamaPreferences.Displays.DISPLAY_ONLY_VISIBLE.getValue() && !scope.getExperiment().isHeadless()) {
			final IEnvelope e = shape.getEnvelope();
			final IEnvelope visible = scope.getGraphics().getVisibleRegion();
			if (visible != null && !visible.intersects(e)) return null;
		}

		final IDrawingAttributes attributes = computeAttributes(scope, data, shape);

		// Fast path for parametric shapes (circle/sphere, square/cube, rectangle/box, 2-point line):
		// route directly to primitive drawing so JTS geometries are never materialized for rendering.
		final IGraphics graphics = scope.getGraphics();
		final boolean hasArrows = (items.length > 1 && items[1] != null) || (items.length > 2 && items[2] != null);
		if (!hasArrows && data.texture.get() == null && graphics.supportsPrimitiveDrawing()) {
			final IShape geomShape = shape.getGeometry();
			final IShape.Type geomType = attributes.getType();
			if (geomShape instanceof GamaCircleShape cs && cs.isExactCircle() && cs.getRadius() > 0.0
					&& (geomType == IShape.Type.CIRCLE || geomType == IShape.Type.SPHERE)) {
				return graphics.drawPrimitive(geomType, cs.getRadius(), cs.getLocation(), attributes);
			}
			if (geomShape instanceof GamaRectangleShape rs && rs.isExactRectangle() && rs.getHalfWidth() > 0.0
					&& rs.getHalfHeight() > 0.0) {
				if (rs.getHalfWidth() == rs.getHalfHeight()
						&& (geomType == IShape.Type.SQUARE || geomType == IShape.Type.CUBE)) {
					return graphics.drawPrimitive(geomType, rs.getHalfWidth() * 2.0, rs.getLocation(), attributes);
				}
				if (geomType == IShape.Type.BOX || geomType == IShape.Type.SQUARE || geomType == IShape.Type.CUBE
						|| geomType == IShape.Type.POLYGON) {
					final Rectangle2D rect = graphics.drawRectanglePrimitive(rs.getHalfWidth() * 2.0,
							rs.getHalfHeight() * 2.0, rs.getLocation(), attributes);
					if (rect != null) return rect;
				}
			}
			if (geomShape instanceof GamaLineShape ls && ls.isParametric() && geomType == IShape.Type.LINESTRING
					&& attributes.getDepth() == null) {
				final Rectangle2D rect = graphics.drawLinePrimitive(ls.getX0(), ls.getY0(), ls.getZ0(), ls.getX1(),
						ls.getY1(), ls.getZ1(), attributes);
				if (rect != null) return rect;
			}
		}

		Geometry gg = shape.getInnerGeometry();
		if (gg == null) return null;

		if (scope.getGraphics().supportsGeometryCommands()) {
			double begin = 0, end = 0;
			final IExpression<?> beginExpression = items.length > 1 ? items[1] : null;
			final IExpression<?> endExpression = items.length > 2 ? items[2] : null;
			// Collections historically use their convex hull for arrows, including the degenerate hull case.
			final boolean endpoints = beginExpression != null || endExpression != null;
			final boolean canHaveArrows = endpoints && (gg instanceof GeometryCollection
					? GeometryUtils.getPointsOf(gg).length >= 2 : gg.getNumPoints() >= 2);
			if (canHaveArrows) {
				if (endExpression != null) { end = Cast.asFloat(scope, endExpression.value(scope)); }
				if (beginExpression != null) { begin = Cast.asFloat(scope, beginExpression.value(scope)); }
			}
			addTextures(scope, attributes);
			if (begin > 0 || end > 0) { attributes.setType(IShape.Type.NULL); }
			return scope.getGraphics().drawGeometry(
					new gama.api.ui.displays.GeometryDrawing(gg, begin, end, !attributes.isEmpty()), attributes);
		}

		// Normalizing a collection's convex hull does not normalize any of its constituent geometries.
		final ICoordinates ic = gg instanceof GeometryCollection && !scope.getGraphics().is2D() ? null
				: GamaCoordinateSequenceFactory.pointsOf(gg);
		if (ic != null) { ic.ensureClockwiseness(); }

		// Java2D consumes transformed geometry; OpenGL applies these transforms during scene playback.
		if (scope.getGraphics().is2D()) {
			final IPoint center = ic.getCenter();
			final Scaling3D size = attributes.getSize();
			boolean copied = false;
			if (size != null && !shape.isPoint()) {
				final var envelope = gg.getEnvelopeInternal();
				final double xScale = envelope.getWidth() == 0 ? Double.POSITIVE_INFINITY
						: size.getX() / envelope.getWidth();
				final double yScale = envelope.getHeight() == 0 ? Double.POSITIVE_INFINITY
						: size.getY() / envelope.getHeight();
				final double scale = Math.min(xScale, yScale);
				if (Double.isFinite(scale)) {
					gg = AffineTransformation.scaleInstance(scale, scale, center.getX(), center.getY()).transform(gg);
					copied = true;
				}
			}
			final AxisAngle rot = attributes.getRotation();
			final IPoint location = attributes.getLocation();
			if (rot != null) {
				// Do this instead of copy() or clone() to avoid the exception quoted in #3602
				// Seems to work...
				if (!copied) {
					gg = gg.buffer(0.0, BufferParameters.DEFAULT_QUADRANT_SEGMENTS, BufferParameters.CAP_FLAT);
				}
				copied = true;
				// Negate the angle to match the OpenGL renderer behavior, which also negates it (see ObjectDrawer#applyRotation)
				GeometryUtils.rotate(gg, center, new AxisAngle(rot.getAxis(), -rot.getAngle()));
			}
			if (location != null) {
				if (gg.getNumPoints() == 1) {
					gg = GeometryUtils.getGeometryFactory().createPoint(location.toCoordinate());
				} else {
					// Copy only if scaling or rotation has not already copied the geometry.
					if (!copied) {
						gg = gg.buffer(0.0, BufferParameters.DEFAULT_QUADRANT_SEGMENTS, BufferParameters.CAP_FLAT);
					}
					GeometryUtils.translate(gg, center, location);
				}
			}
		}
		// Items is of length 3 , but let's verify anyway
		if (items.length > 1) {
			final Geometry withArrows = addArrows(scope, gg, items[1], items[2], !attributes.isEmpty());
			if (withArrows != gg) {
				gg = withArrows;
				attributes.setType(IShape.Type.NULL);
			}
		}
		final Geometry withTorus = addToroidalParts(scope, gg);
		if (withTorus != gg) {
			gg = withTorus;
			attributes.setType(IShape.Type.NULL);
		}

		// The textures are computed as well in advance
		addTextures(scope, attributes);
		// And we ask the IGraphics object to draw the shape
		return scope.getGraphics().drawShape(gg, attributes);
	}

	/**
	 * Compute attributes.
	 *
	 * @param scope
	 *            the scope
	 * @param data
	 *            the data
	 * @param shape
	 *            the shape
	 * @return the drawing attributes
	 */
	IDrawingAttributes computeAttributes(final IScope scope, final DrawingData data, final IShape shape) {
		Double depth = data.depth.get();
		if (depth == null) { depth = shape.getDepth(); }
		// Flat lines have no surface normal; their arrowheads must share the same unlit color.
		final boolean flatLine = shape.isLine() && (depth == null || depth == 0d);
		final IDrawingAttributes attributes = new ShapeDrawingAttributes(Scaling3D.of(data.getSize()), depth,
				data.rotation.get(), data.getLocation(), data.empty.get(), data.color.get(), /* data.getColors(), */
				data.border.get(), data.texture.get(), /* data.material.get(), */ scope.getAgent(),
				shape.getGeometricalType(), data.lineWidth.get(), data.getLighting(!flatLine));
		data.applyVisualEffects(attributes);
		return attributes;
	}

	/**
	 * @param scope
	 * @param attributes
	 */
	@SuppressWarnings ({ "unchecked", "rawtypes" })
	private void addTextures(final IScope scope, final IDrawingAttributes attributes) {
		if (attributes.getTextures() == null) return;
		attributes.getTextures().replaceAll(s -> {
			IImageProvider image = null;
			if (s instanceof IImageProvider) {
				image = (IImageProvider) s;
			} else if (s instanceof String) {
				IGamaFile file = GamaFileType.createFile(scope, (String) s, false, null);
				if (!(file instanceof IImageProvider iip) || !file.exists(scope))
					throw new GamaRuntimeFileException(scope, "Texture file not found: " + s);
				image = iip;
			}

			return image;

		});
	}

	/**
	 * @param scope
	 * @param shape
	 * @return
	 */
	private Geometry addToroidalParts(final IScope scope, final Geometry shape) {

		// final ITopology t = scope.getTopology();
		// if (t != null && t.isTorus()) {
		// final List<Geometry> geoms = t.listToroidalGeometries(shape);
		// final Geometry all = GeometryUtils.GEOMETRY_FACTORY.buildGeometry(geoms);
		// final Geometry world = scope.getSimulation().getInnerGeometry();
		// result = all.intersection(world);
		// // WARNING Does not correctly handle rotations or translations
		// }
		return shape;
	}

	/** The temp arrow list. */
	// private final List<Geometry> tempArrowList = new ArrayList<>();

	/**
	 * Adds the arrows.
	 *
	 * @param scope
	 *            the scope
	 * @param g1
	 *            the g 1
	 * @param fill
	 *            the fill
	 * @return the geometry
	 */
	private Geometry addArrows(final IScope scope, final Geometry g1, final IExpression<?> beginArrow,
			final IExpression<?> endArrow, final Boolean fill) {
		if (g1 == null || beginArrow == null && endArrow == null) return g1;
		// if (!(g1 instanceof org.locationtech.jts.geom.Lineal)) return g1;
		final IPoint[] points = GeometryUtils.getPointsOf(g1);
		final int size = points.length;
		if (size < 2) return g1;
		Geometry end = null, begin = null;
		if (endArrow != null) {
			final double width = Cast.asFloat(scope, endArrow.value(scope));
			if (width > 0) {
				end = GamaShapeFactory.buildArrow(points[size - 2], points[size - 1], width, width + width / 3, fill)
						.getInnerGeometry();
			}
		}
		if (beginArrow != null) {
			final double width = Cast.asFloat(scope, beginArrow.value(scope));
			if (width > 0) {
				begin = GamaShapeFactory.buildArrow(points[1], points[0], width, width + width / 3, fill)
						.getInnerGeometry();
			}
		}
		if (end == null) {
			if (begin == null) return g1;
			return GeometryUtils.getGeometryFactory().createCollection(g1, begin);
		}
		if (begin == null) return GeometryUtils.getGeometryFactory().createCollection(g1, end);
		return GeometryUtils.getGeometryFactory().createCollection(g1, end, begin);
	}

	/**
	 * Type drawn.
	 *
	 * @return the i type
	 */
	@Override
	public IType<?> typeDrawn() {
		return Types.GEOMETRY;
	}
}