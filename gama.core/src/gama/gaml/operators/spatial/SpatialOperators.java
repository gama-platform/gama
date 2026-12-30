/*******************************************************************************************************
 *
 * SpatialOperators.java, in gama.core, is part of the source code of the GAMA modeling and simulation platform
 * (v.2025-03).
 *
 * (c) 2007-2026 UMI 209 UMMISCO IRD/SU & Partners (IRIT, MIAT, ESPACE-DEV, CTU)
 *
 * Visit https://github.com/gama-platform/gama for license information and contacts.
 *
 ********************************************************************************************************/
package gama.gaml.operators.spatial;

import java.util.ArrayList;
import java.util.List;

import org.locationtech.jts.geom.Coordinate;
import org.locationtech.jts.geom.CoordinateSequence;
import org.locationtech.jts.geom.CoordinateSequenceFilter;
import org.locationtech.jts.geom.Envelope;
import org.locationtech.jts.geom.Geometry;
import org.locationtech.jts.geom.GeometryCollection;
import org.locationtech.jts.geom.LineString;
import org.locationtech.jts.geom.Lineal;
import org.locationtech.jts.geom.LinearRing;
import org.locationtech.jts.geom.MultiLineString;
import org.locationtech.jts.geom.MultiPoint;
import org.locationtech.jts.geom.MultiPolygon;
import org.locationtech.jts.geom.Point;
import org.locationtech.jts.geom.Polygon;
import org.locationtech.jts.geom.Polygonal;
import org.locationtech.jts.geom.PrecisionModel;
import org.locationtech.jts.geom.Puntal;
import org.locationtech.jts.geom.TopologyException;
import org.locationtech.jts.geom.prep.PreparedGeometry;
import org.locationtech.jts.geom.prep.PreparedGeometryFactory;
import org.locationtech.jts.index.hprtree.HPRtree;
import org.locationtech.jts.operation.buffer.BufferParameters;
import org.locationtech.jts.operation.overlayng.CoverageUnion;
import org.locationtech.jts.operation.overlayng.OverlayNG;
import org.locationtech.jts.operation.overlayng.OverlayNGRobust;
import org.locationtech.jts.precision.EnhancedPrecisionOp;
import org.locationtech.jts.precision.GeometryPrecisionReducer;
import org.locationtech.jts.util.AssertionFailedException;

import gama.annotations.doc;
import gama.annotations.example;
import gama.annotations.no_test;
import gama.annotations.no_fuzz_test;
import gama.annotations.operator;
import gama.annotations.test;
import gama.annotations.tests;
import gama.annotations.usage;
import gama.annotations.constants.IKeyword;
import gama.annotations.support.IConcept;
import gama.annotations.support.IOperatorCategory;
import gama.api.exceptions.GamaRuntimeException;
import gama.api.gaml.types.IType;
import gama.api.gaml.types.Types;
import gama.api.kernel.agent.IAgent;
import gama.api.runtime.scope.IScope;
import gama.api.types.geometry.GamaPointFactory;
import gama.api.types.geometry.GamaShapeFactory;
import gama.api.types.geometry.IPoint;
import gama.api.types.geometry.IShape;
import gama.api.types.list.GamaListFactory;
import gama.api.types.list.IList;
import gama.api.types.misc.IContainer;
import gama.api.utils.geometry.GamaCoordinateSequenceFactory;
import gama.api.utils.geometry.GeometryUtils;
import gama.api.utils.geometry.IEnvelope;
import gama.core.geometry.GamaCircleShape;
import gama.core.geometry.GamaPointShape;
import gama.core.geometry.GamaRectangleShape;
import gama.core.geometry.GamaShape;

/**
 * Provides GAML geometric set-algebra operators (intersection, union, difference, buffer, etc.).
 *
 * <p>The following operators are exposed by this class (among others):
 * <ul>
 *   <li>{@code inter} / {@code intersection} — geometric intersection of two shapes</li>
 *   <li>{@code union} / {@code +} — geometric union of two shapes or a list of shapes</li>
 *   <li>{@code -} / {@code minus_zone} — geometric difference of two shapes</li>
 *   <li>{@code add_point} — adds a coordinate to a geometry</li>
 *   <li>{@code masked_by} — computes the visible region from the calling agent</li>
 *   <li>{@code split_at} — splits a line at a given point</li>
 * </ul>
 *
 * <p>Buffer / erosion operations are provided by {@link SpatialTransformations} via the
 * {@code buffer} / {@code +} / {@code -} overloads on geometry operands.
 *
 * <p>Usage example:
 * <pre>{@code
 * geometry inter_geom <- square(10) inter circle(5);
 * geometry union_geom <- square(10) + circle(5);
 * geometry diff_geom  <- square(10) - circle(3);
 * }</pre>
 *
 * @author Alexis Drogoul, Patrick Taillandier and others (UMI UMMISCO IRD/SU)
 * @see IShape
 * @see GeometryUtils
 */
public class SpatialOperators {

	/**
	 * Inter.
	 *
	 * @param scope
	 *            the scope
	 * @param g1
	 *            the g 1
	 * @param g2
	 *            the g 2
	 * @return the i shape
	 */
	@operator (
			value = { "inter", "intersection" },
			category = { IOperatorCategory.SPATIAL })
	@doc (
			value = "A geometry resulting from the intersection between the two geometries",
			special_cases = {
					"Returns nil if one of the operands is nil.",
					"Returns an empty geometry (i.e. nil) if the two operands do not overlap." },
			examples = { @example (
					value = "square(10) inter circle(5)",
					equals = "circle(5)") },
			see = { "union", "+", "-" })
	@tests ({
			@test ("{10,10} inter geometry(nil) = nil")
	})
	public static IShape inter(final IScope scope, final IShape g1, final IShape g2) {
		if (g2 == null || g1 == null) return null;
		final IShape s1 = g1.getGeometry();
		final IShape s2 = g2.getGeometry();
		if (s1 == null || s2 == null || !s1.hasGeometry() || !s2.hasGeometry()) return null;
		if (s2.isPoint() && s1.covers(s2.getLocation())) return s2.copy(scope);
		if (s1.isPoint() && s2.covers(s1.getLocation())) return s1.copy(scope);
		// Exact O(1) intersection for two axis-aligned rectangles.
		if (s1 instanceof GamaRectangleShape r1 && r1.isExactRectangle()
				&& s2 instanceof GamaRectangleShape r2 && r2.isExactRectangle()) {
			final double minX = Math.max(r1.getCenterX() - r1.getHalfWidth(), r2.getCenterX() - r2.getHalfWidth());
			final double maxX = Math.min(r1.getCenterX() + r1.getHalfWidth(), r2.getCenterX() + r2.getHalfWidth());
			final double minY = Math.max(r1.getCenterY() - r1.getHalfHeight(), r2.getCenterY() - r2.getHalfHeight());
			final double maxY = Math.min(r1.getCenterY() + r1.getHalfHeight(), r2.getCenterY() + r2.getHalfHeight());
			if (minX > maxX || minY > maxY) return null;
			final double z = r1.getCenterZ();
			final IShape res;
			if (minX == maxX && minY == maxY) {
				res = GamaShapeFactory.buildPoint(GamaPointFactory.create(minX, minY, z));
			} else if (minX == maxX || minY == maxY) {
				res = GamaShapeFactory.buildLine(GamaPointFactory.create(minX, minY, z),
						GamaPointFactory.create(maxX, maxY, z));
			} else {
				res = new GamaRectangleShape(0.5 * (minX + maxX), 0.5 * (minY + maxY), z, 0.5 * (maxX - minX),
						0.5 * (maxY - minY));
			}
			res.withAttributesOf(g1);
			res.losePredefinedProperty();
			return res;
		}
		// Parametric disjointness and containment shortcuts (avoid JTS overlay when A ∩ B is empty, A, or B).
		if (isParametricOrPoint(s1) || isParametricOrPoint(s2)) {
			if (!s1.intersects(s2)) return null;
			if (s1.covers(s2)) {
				final IShape res = s2.copy(scope).withAttributesOf(g1);
				res.losePredefinedProperty();
				return res;
			}
			if (s2.covers(s1)) {
				final IShape res = s1.copy(scope).withAttributesOf(g1);
				res.losePredefinedProperty();
				return res;
			}
		}
		Geometry geom = GeometryUtils.robustIntersection(s1.getInnerGeometry(), s2.getInnerGeometry());
		if (geom == null || geom.isEmpty()) return null;
		// WARNING The attributes of the left-hand shape are kept, but not
		// those of the right-hand shape
		final IShape result = GamaShapeFactory.createFrom(geom).withAttributesOf(g1);
		result.losePredefinedProperty();
		return result;
	}

	/**
	 * Union.
	 *
	 * @param scope
	 *            the scope
	 * @param g1
	 *            the g 1
	 * @param g2
	 *            the g 2
	 * @return the i shape
	 */
	@operator (
			value = { IKeyword.PLUS, "union" },
			category = { IOperatorCategory.SPATIAL },
			concept = { IConcept.GEOMETRY, IConcept.SPATIAL_COMPUTATION })
	@doc (
			usages = @usage (
					value = "if the right-operand is a point, a geometry or an agent, returns the geometry resulting from the union between both geometries",
					examples = @example (
							value = "geom1 + geom2",
							equals = "a geometry corresponding to union between geom1 and geom2",
							isExecutable = false)))
	@no_test // test already done in Spatial tests Models
	@tests ({
			@test ("{10,10} union geometry(nil) = {10,10}")
	})
	public static IShape union(final IScope scope, final IShape g1, final IShape g2) {
		if (g1 == null) {
			if (g2 == null) return null;
			return g2.copy(scope);
		}
		if (g2 == null) return g1.copy(scope);
		final IShape s1 = g1.getGeometry();
		final IShape s2 = g2.getGeometry();
		if (s1 != null && s2 != null && s1.hasGeometry() && s2.hasGeometry()
				&& (isParametricOrPoint(s1) || isParametricOrPoint(s2))) {
			if (s1.covers(s2)) {
				final IShape res = s1.copy(scope).withAttributesOf(g1);
				res.losePredefinedProperty();
				return res;
			}
			if (s2.covers(s1)) {
				final IShape res = s2.copy(scope).withAttributesOf(g1);
				res.losePredefinedProperty();
				return res;
			}
		}
		final Geometry geom1 = g1.getInnerGeometry();
		final Geometry geom2 = g2.getInnerGeometry();
		Geometry geom = GeometryUtils.robustUnion(geom1, geom2);
		if (geom == null || geom.isEmpty()) return null;
		final IShape result = GamaShapeFactory.createFrom(geom).withAttributesOf(g1);
		result.losePredefinedProperty();
		return result;
	}

	/**
	 * Union.
	 *
	 * @param scope
	 *            the scope
	 * @param elements
	 *            the elements
	 * @return the i shape
	 */
	@operator (
			value = { "union" },
			expected_content_type = { IType.POINT, IType.GEOMETRY, IType.AGENT },
			category = { IOperatorCategory.SPATIAL },
			concept = { IConcept.GEOMETRY, IConcept.SPATIAL_COMPUTATION })
	@doc (
			usages = { @usage (
					value = "if the right-operand is a container of points, geometries or agents, returns the geometry resulting from the union all the geometries") },
			special_cases = {
					"Returns nil if the container operand is nil.",
					"Returns an empty geometry for an empty container." },
			examples = { @example (
					value = "union([geom1, geom2, geom3])",
					equals = "a geometry corresponding to union between geom1, geom2 and geom3",
					isExecutable = false) })
	@no_test // test already done in Spatial tests Models
	@tests ({
			@test ("union([line([{0,10},{20,10}]) , line([{20,10},{30,10}])]).perimeter = 30.0")
	})
	public static IShape union(final IScope scope, final IContainer<?, IShape> elements) {
		try {
			return GamaShapeFactory.castToShape(scope, elements, false);
		} catch (final GamaRuntimeException e) {
			return null;
		}
	}

	/**
	 * Minus.
	 *
	 * @param scope
	 *            the scope
	 * @param g1
	 *            the g 1
	 * @param g2
	 *            the g 2
	 * @return the i shape
	 */
	@operator (
			value = IKeyword.MINUS,
			category = { IOperatorCategory.SPATIAL },
			concept = { IConcept.GEOMETRY, IConcept.SPATIAL_COMPUTATION })
	@doc (
			usages = @usage (
					value = "if both operands are a point, a geometry or an agent, returns the geometry resulting from the difference between both geometries",
					examples = @example (
							value = "geom1 - geom2",
							equals = "a geometry corresponding to difference between geom1 and geom2",
							isExecutable = false)))
	@no_test // test already done in Spatial tests Models
	@tests ({
			@test ("geometry({10,10}) - geometry(nil) = {10,10}")
	})
	public static IShape minus(final IScope scope, final IShape g1, final IShape g2) {
		if (g1 == null || g2 == null || g1.getInnerGeometry() == null || g2.getInnerGeometry() == null) return g1;
		final Geometry res = difference(g1.getInnerGeometry(), g2.getInnerGeometry());
		if (res != null && !res.isEmpty()) {
			final IShape result = GamaShapeFactory.createFrom(res).withAttributesOf(g1);
			result.losePredefinedProperty();
			return result;
		}
		return null;
	}

	/**
	 * Minus.
	 *
	 * @param scope
	 *            the scope
	 * @param g1
	 *            the g 1
	 * @param agents
	 *            the agents
	 * @return the i shape
	 */
	@operator (
			value = IKeyword.MINUS,
			category = { IOperatorCategory.SPATIAL },
			concept = { IConcept.GEOMETRY, IConcept.SPATIAL_COMPUTATION })
	@doc (
			usages = @usage (
					value = "if the right-operand is a list of points, geometries or agents, returns the geometry resulting from the difference between the left-geometry and all of the right-geometries",
					examples = @example (
							value = "rectangle(10,10) - [circle(2), square(2)]",
							equals = "rectangle(10,10) - (circle(2) + square(2))")))
	public static IShape minus(final IScope scope, final IShape g1, final IContainer<?, IShape> agents) {
		if (g1 == null || agents == null || g1.getInnerGeometry() == null || agents.isEmpty(scope)) return g1;
		final Geometry base = g1.getInnerGeometry();
		if (base.isEmpty()) return null;
		final Envelope env1 = base.getEnvelopeInternal();
		final boolean basePolygonal = base instanceof Polygonal;
		final boolean baseLineal = base instanceof Lineal;
		final List<Geometry> overlapping = new ArrayList<>();
		for (final IShape ag : agents.iterable(scope)) {
			if (ag == null) { continue; }
			final Geometry g2 = ag.getInnerGeometry();
			if (g2 == null || g2.isEmpty()) { continue; }
			if (!env1.intersects(g2.getEnvelopeInternal())) { continue; }
			if (basePolygonal && (g2 instanceof Puntal || g2 instanceof Lineal)) { continue; }
			if (baseLineal && g2 instanceof Puntal) { continue; }
			overlapping.add(g2);
		}
		Geometry geom1;
		if (overlapping.isEmpty()) {
			geom1 = GeometryUtils.getGeometryFactory().createGeometry(base);
		} else if (overlapping.size() == 1) {
			geom1 = difference(base, overlapping.get(0));
		} else {
			// Union overlapping cutters once via OverlayNGRobust so we run a single difference instead of O(K) sequential
			// overlays; fall back to sequential difference if union fails (e.g. mixed-dimension collections).
			Geometry merged = null;
			try {
				merged = OverlayNGRobust.union(overlapping);
			} catch (final RuntimeException e) {
				merged = null;
			}
			if (merged != null && !merged.isEmpty()) {
				geom1 = difference(base, merged);
			} else {
				geom1 = GeometryUtils.getGeometryFactory().createGeometry(base);
				for (final Geometry g2 : overlapping) {
					geom1 = difference(geom1, g2);
					if (geom1 == null || geom1.isEmpty()) return null;
				}
			}
		}
		if (geom1 == null || geom1.isEmpty()) return null;
		final IShape result = GamaShapeFactory.createFrom(geom1).withAttributesOf(g1);
		result.losePredefinedProperty();
		return result;
	}

	/**
	 * Difference.
	 *
	 * @param first
	 *            the first
	 * @param g2
	 *            the g 2
	 * @return the geometry
	 */
	private static Geometry difference(final Geometry first, final Geometry g2) {
		Geometry g1 = first;
		if (g1 == null || g1.isEmpty() || g2 == null || g2.isEmpty()) return g1;
		// Fast rejections: disjoint envelopes or subtracting a strictly lower-dimensional geometry (0D/1D from 2D,
		// or 0D from 1D) leaves g1 unchanged in OGC/JTS closure-difference semantics without running OverlayOp.
		if (!g1.getEnvelopeInternal().intersects(g2.getEnvelopeInternal())) return g1.copy();
		if (g1 instanceof Polygonal && (g2 instanceof Puntal || g2 instanceof Lineal)) return g1.copy();
		if (g1 instanceof Lineal && g2 instanceof Puntal) return g1.copy();
		if (g2 instanceof GeometryCollection g2c) {
			final int nb = g2c.getNumGeometries();
			for (int i = 0; i < nb; i++) {
				g1 = difference(g1, g2c.getGeometryN(i));
				if (g1 == null || g1.isEmpty()) return null;
			}
			return g1;
		}
		try {
			return OverlayNGRobust.overlay(g1, g2, OverlayNG.DIFFERENCE);
		} catch (AssertionFailedException | TopologyException e) {
			try {
				final PrecisionModel pm = new PrecisionModel(PrecisionModel.FLOATING_SINGLE);
				return GeometryPrecisionReducer.reducePointwise(g1, pm)
						.difference(GeometryPrecisionReducer.reducePointwise(g2, pm));
			} catch (final RuntimeException e1) {
				try {
					return g1.buffer(0, 10, BufferParameters.CAP_FLAT)
							.difference(g2.buffer(0, 10, BufferParameters.CAP_FLAT));
				} catch (final TopologyException e2) {
					try {
						final PrecisionModel pm = new PrecisionModel(100000d);
						return GeometryPrecisionReducer.reduce(g1, pm)
								.difference(GeometryPrecisionReducer.reduce(g2, pm));
					} catch (final RuntimeException e3) {
						try {
							return EnhancedPrecisionOp.difference(g1, g2);
						} catch (final RuntimeException e4) {
							try {
								return g1.difference(
										g2.buffer(Math.min(0.01, g2.getArea() / 1000), 10, BufferParameters.CAP_FLAT));
							} catch (final RuntimeException last) {
								return null; // return g1; ??
							}
						}
					}
				}
			}
		}
	}

	/**
	 * Adds the point.
	 *
	 * @param scope
	 *            the scope
	 * @param g
	 *            the g
	 * @param p
	 *            the p
	 * @return the i shape
	 */
	@operator (
			value = { "add_point" },
			category = { IOperatorCategory.SPATIAL, IOperatorCategory.POINT },
			concept = { IConcept.POINT, IConcept.GEOMETRY, IConcept.SPATIAL_COMPUTATION })
	@doc (
			value = "A new geometry resulting from the addition of the right point (coordinate) to the left-hand geometry. Note that adding a point to a line or polyline will always return a closed contour. Also note that the position at which the added point will appear in the geometry is not necessarily the last one, as points are always ordered in a clockwise fashion in geometries",
			examples = { @example (
					value = "polygon([{10,10},{10,20},{20,20}]) add_point {20,10}",
					returnType = "geometry",
					equals = "polygon([{10,10},{10,20},{20,20},{20,10}])") })
	@tests ({
			@test ("(geometry(nil) add_point {20,20}) = nil"),
			@test ("({10,10} add_point point(nil)) = {10,10}"),
			@test ("({10,10} add_point {20,20}) = line([{10,10},{20,20}])"),
			@test ("(line([{10,10},{20,20}]) add_point {30,30}) = line([{10,10},{20,20},{30,30}])"),
			@test ("(line([{10,10},{20,20},{30,30}]) add_point {0,0}) = line([{0,0},{10,10},{20,20},{30,30}])"),
			@test ("(line([{10,10},{20,20},{30,30}]) add_point {25,22}) = line([{10,10},{20,20},{25,22},{30,30}])"),
			@test ("((square(10) at_location {50,50}) add_point {50,35}) = polygon([{45,55}, {55,55}, {55,45}, {50,35},{45,45}])"),
			@test ("((square(10) at_location {50,50}) add_point {50,50}) = polygon([{45,55}, {50,50}, {55,55},{55,45},{45,45}])")
	})
	public static IShape add_point(final IScope scope, final IShape g, final IPoint p) {
		if (p == null || g == null) return g;
		SpatialCommon.requireFinitePoint(scope, p, "The point to add");
		final Coordinate point = p.toCoordinate();
		final Geometry geometry = g.getInnerGeometry();
		final org.locationtech.jts.geom.GeometryFactory gf = GeometryUtils.getGeometryFactory();
		Geometry geom_Tmp = null;
		if (geometry instanceof Point) {
			final Coordinate[] coord = { geometry.getCoordinate(), point };
			geom_Tmp = gf.createLineString(coord);
		} else if (geometry instanceof MultiPoint) {
			final Coordinate[] existingCoords = geometry.getCoordinates();
			final Coordinate[] coordinates = new Coordinate[existingCoords.length + 1];
			System.arraycopy(existingCoords, 0, coordinates, 0, existingCoords.length);
			coordinates[existingCoords.length] = point;
			geom_Tmp = gf.createMultiPointFromCoords(coordinates);
		} else if (geometry instanceof LineString) {
			geom_Tmp = createLineStringWithPoint(geometry, point);
		} else if (geometry instanceof MultiLineString) {
			// find closest sub-geometry using a single shared Point object
			final Point pt = gf.createPoint(point);
			int id = -1;
			double distMin = Double.MAX_VALUE;
			final int numGeoms = geometry.getNumGeometries();
			for (int i = 0; i < numGeoms; i++) {
				final double dist = geometry.getGeometryN(i).distance(pt);
				if (dist < distMin) {
					distMin = dist;
					id = i;
				}
			}
			final LineString[] lineStrings = new LineString[numGeoms];
			for (int i = 0; i < numGeoms; i++) {
				final Geometry sub = geometry.getGeometryN(i);
				lineStrings[i] = i != id ? (LineString) sub : (LineString) createLineStringWithPoint(sub, point);
			}
			geom_Tmp = gf.createMultiLineString(lineStrings);
		} else if (geometry instanceof Polygon) {
			geom_Tmp = createPolygonWithPoint(geometry, point);
		} else if (geometry instanceof MultiPolygon) {
			// find closest sub-geometry using a single shared Point object
			final Point pt = gf.createPoint(point);
			int id = -1;
			double distMin = Double.MAX_VALUE;
			final int numGeoms = geometry.getNumGeometries();
			for (int i = 0; i < numGeoms; i++) {
				final double dist = geometry.getGeometryN(i).distance(pt);
				if (dist < distMin) {
					distMin = dist;
					id = i;
				}
			}
			final Polygon[] polygons = new Polygon[numGeoms];
			for (int i = 0; i < numGeoms; i++) {
				final Geometry sub = geometry.getGeometryN(i);
				polygons[i] = i != id ? (Polygon) sub : (Polygon) createPolygonWithPoint(sub, point);
			}
			geom_Tmp = gf.createMultiPolygon(polygons);
		}
		if (geom_Tmp != null) {
			final IShape result = GamaShapeFactory.createFrom(geom_Tmp).withAttributesOf(g);
			result.losePredefinedProperty();
			return result;
		}
		return g;
	}

	/**
	 * Creates the polygon with point.
	 *
	 * @param geometry
	 *            the geometry
	 * @param point
	 *            the point
	 * @return the geometry
	 */
	private static Geometry createPolygonWithPoint(final Geometry geometry, final Coordinate point) {
		double simpleMinLength = Double.MAX_VALUE;
		Geometry simpleMinGeom = null;
		double complexMinLength = Double.MAX_VALUE;
		Geometry complexMinGeom = null;
		final org.locationtech.jts.geom.GeometryFactory gf = GeometryUtils.getGeometryFactory();
		final Polygon poly = (Polygon) geometry;
		final Coordinate[] geomCoords = geometry.getCoordinates();
		final int nbPts = poly.getExteriorRing().getCoordinates().length;
		final int numRings = poly.getNumInteriorRing();
		final LinearRing[] lrs = new LinearRing[numRings];
		for (int i = 0; i < numRings; i++) { lrs[i] = poly.getInteriorRingN(i); }
		for (int index = 0; index <= nbPts; index++) {
			final Coordinate[] coord = new Coordinate[nbPts + 1];
			for (int i = 0; i < index; i++) { coord[i] = geomCoords[i]; }
			coord[index] = point;
			for (int i = index + 1; i < coord.length; i++) { coord[i] = geomCoords[i - 1]; }
			final Geometry g = gf.createPolygon(gf.createLinearRing(coord), lrs);
			if (g.isValid()) {
				if (simpleMinLength > g.getArea()) {
					simpleMinLength = g.getArea();
					simpleMinGeom = g;
				}
			} else if (complexMinLength > g.getArea()) {
				complexMinLength = g.getArea();
				complexMinGeom = g;
			}
		}
		if (simpleMinGeom != null) return simpleMinGeom;
		return complexMinGeom;
	}

	/**
	 * Creates the line string with point.
	 *
	 * @param geometry
	 *            the geometry
	 * @param point
	 *            the point
	 * @return the geometry
	 */
	private static Geometry createLineStringWithPoint(final Geometry geometry, final Coordinate point) {
		double simpleMinLength = Double.MAX_VALUE;
		Geometry simpleMinGeom = null;
		double complexMinLength = Double.MAX_VALUE;
		Geometry complexMinGeom = null;
		final org.locationtech.jts.geom.GeometryFactory gf = GeometryUtils.getGeometryFactory();
		final Coordinate[] geomCoords = geometry.getCoordinates();
		for (int index = 0; index <= geomCoords.length; index++) {
			final Coordinate[] coord = new Coordinate[geomCoords.length + 1];
			for (int i = 0; i < index; i++) { coord[i] = geomCoords[i]; }
			coord[index] = point;
			for (int i = index + 1; i < coord.length; i++) { coord[i] = geomCoords[i - 1]; }
			final Geometry g = gf.createLineString(coord);
			if (g.isValid()) {
				if (simpleMinLength > g.getLength()) {
					simpleMinLength = g.getLength();
					simpleMinGeom = g;
				}
			} else if (complexMinLength > g.getLength()) {
				complexMinLength = g.getLength();
				complexMinGeom = g;
			}
		}
		if (simpleMinGeom != null) return simpleMinGeom;
		return complexMinGeom;
	}

	/*
	 * private static int indexClosestSegment(final Geometry geom, final Coordinate coord) { int index = -1; final Point
	 * pt = GeometryUtils.GEOMETRY_FACTORY.createPoint(coord); double distMin = Double.MAX_VALUE; for (int i = 0; i <
	 * geom.getCoordinates().length - 1; i++) { final Coordinate cc = geom.getCoordinates()[i]; if (cc.equals(coord)) {
	 * return -1; } final Coordinate[] coordinates = new Coordinate[2]; coordinates[0] = cc; coordinates[1] =
	 * geom.getCoordinates()[i + 1]; final Geometry geom_Tmp =
	 * GeometryUtils.GEOMETRY_FACTORY.createLineString(coordinates); final double dist = geom_Tmp.distance(pt); if (dist
	 * < distMin) { distMin = dist; index = i; } } if (geom.getCoordinates()[geom.getCoordinates().length -
	 * 1].equals(coord)) { return -1; } return index; }
	 */

	/**
	 * Masked by.
	 *
	 * @param scope
	 *            the scope
	 * @param source
	 *            the source
	 * @param obstacles
	 *            the obstacles
	 * @param prec
	 *            the prec
	 * @return the i shape
	 */
	@no_fuzz_test ("never returns or exhausts the memory with extreme values (found by fuzzing)")
	@operator (
			value = "masked_by",
			category = { IOperatorCategory.SPATIAL },
			concept = { IConcept.GEOMETRY, IConcept.SPATIAL_COMPUTATION, IConcept.OBSTACLE })
	@doc (
			examples = { @example (
					value = "perception_geom masked_by obstacle_list",
					equals = "the geometry representing the part of perception_geom visible from the agent position considering the list of obstacles obstacle_list.",
					isExecutable = false) })
	@no_test
	public static IShape masked_by(final IScope scope, final IShape source, final IContainer<?, IShape> obstacles,
			final Integer prec) {
		if (source == null || !source.hasGeometry()) return null;
		final int precision = prec == null ? 120 : prec;
		final IAgent a = scope.getAgent();
		final IPoint location = a != null ? a.getLocation() : GamaPointFactory.create(0, 0);
		final IShape srcShape = source.getGeometry();
		final boolean isPoint = srcShape.isPoint();
		if (obstacles == null || obstacles.isEmpty(scope)) return source.copy(scope);

		// Pre-filter obstacles against source's bounding box; if none overlap, visibility is unoccluded.
		final IEnvelope srcEnv = srcShape.getEnvelope();
		final double sMinX = srcEnv.getMinX(), sMaxX = srcEnv.getMaxX();
		final double sMinY = srcEnv.getMinY(), sMaxY = srcEnv.getMaxY();
		final List<MaskedObstacle> filteredObst = new ArrayList<>();
		for (final IShape raw : obstacles.iterable(scope)) {
			if (raw == null || !raw.hasGeometry()) { continue; }
			final Geometry og = raw.getInnerGeometry();
			if (og == null || og.isEmpty()) { continue; }
			final Envelope oe = og.getEnvelopeInternal();
			if (oe.getMaxX() < sMinX || oe.getMinX() > sMaxX || oe.getMaxY() < sMinY || oe.getMinY() > sMaxY) {
				continue;
			}
			final IShape os = raw.getGeometry();
			final PreparedGeometry pg = os instanceof GamaShape gs
					? gs.getPreparedGeometry()
					: PreparedGeometryFactory.prepare(og);
			filteredObst.add(new MaskedObstacle(raw, pg));
		}
		if (filteredObst.isEmpty()) return source.copy(scope);

		final double lx = location.getX(), ly = location.getY(), lz = location.getZ();
		final double percepDist;
		final boolean srcIsCenteredCircle;
		if (srcShape instanceof GamaCircleShape cs && cs.isExactCircle()) {
			final double dx = cs.getCx() - lx, dy = cs.getCy() - ly;
			percepDist = Math.hypot(dx, dy) + cs.getRadius();
			srcIsCenteredCircle = Math.abs(dx) <= 1e-9 && Math.abs(dy) <= 1e-9;
		} else if (srcShape instanceof GamaRectangleShape rs && rs.isExactRectangle()) {
			final double dx = Math.abs(rs.getCenterX() - lx) + rs.getHalfWidth();
			final double dy = Math.abs(rs.getCenterY() - ly) + rs.getHalfHeight();
			percepDist = Math.hypot(dx, dy);
			srcIsCenteredCircle = false;
		} else {
			final double[] maxDistSq = { 0.0 };
			srcShape.getInnerGeometry().apply(new CoordinateSequenceFilter() {
				@Override
				public void filter(final CoordinateSequence seq, final int i) {
					final double dx = seq.getX(i) - lx, dy = seq.getY(i) - ly;
					final double d2 = dx * dx + dy * dy;
					if (d2 > maxDistSq[0]) { maxDistSq[0] = d2; }
				}

				@Override
				public boolean isDone() { return false; }

				@Override
				public boolean isGeometryChanged() { return false; }
			});
			percepDist = Math.sqrt(maxDistSq[0]);
			srcIsCenteredCircle = false;
		}

		// Index filtered obstacles in JTS 1.21 HPRtree when there are enough to amortize tree construction.
		final HPRtree obstIndex;
		if (filteredObst.size() > 4) {
			obstIndex = new HPRtree();
			for (final MaskedObstacle mo : filteredObst) {
				obstIndex.insert(mo.prepared().getGeometry().getEnvelopeInternal(), mo);
			}
			obstIndex.build();
		} else {
			obstIndex = null;
		}

		final PreparedGeometry pgSrc = srcIsCenteredCircle ? null
				: (srcShape instanceof GamaShape gs ? gs.getPreparedGeometry()
						: PreparedGeometryFactory.prepare(srcShape.getInnerGeometry()));
		final var gf = GeometryUtils.getGeometryFactory();
		final int segs = 4 * Math.max(1, precision / 4);
		final double dTheta = (2.0 * Math.PI) / segs;
		final List<IShape> geoms = new ArrayList<>(segs);
		double prevX = lx + percepDist;
		double prevY = ly;
		for (int k = 1; k <= segs; k++) {
			final double angle = k == segs ? 0.0 : -k * dTheta;
			final double curX = k == segs ? lx + percepDist : lx + percepDist * Math.cos(angle);
			final double curY = k == segs ? ly : ly + percepDist * Math.sin(angle);
			final double[] ord = { lx, ly, lz, prevX, prevY, lz, curX, curY, lz, lx, ly, lz };
			final Polygon wedgeGeom = gf.createPolygon(
					gf.createLinearRing(GamaCoordinateSequenceFactory.createPacked(3, ord, false)), null);
			prevX = curX;
			prevY = curY;

			if (srcIsCenteredCircle) {
				geoms.add(GamaShapeFactory.createFrom(wedgeGeom));
			} else if (pgSrc.intersects(wedgeGeom)) {
				if (pgSrc.covers(wedgeGeom)) {
					geoms.add(GamaShapeFactory.createFrom(wedgeGeom));
				} else {
					final IShape gg = SpatialOperators.inter(scope, source, GamaShapeFactory.createFrom(wedgeGeom));
					if (gg != null && (isPoint || !gg.isPoint())) {
						geoms.add(GamaShapeFactory
								.createFrom(GeometryUtils.geometryCollectionManagement(gg.getInnerGeometry())));
					}
				}
			}
		}

		final Geometry locG = GeometryUtils.fastPointEnvelope(lx, ly, 0.01);
		final PreparedGeometry ref = PreparedGeometryFactory.prepare(locG);
		final IList<IShape> geomsVisible = GamaListFactory.create();
		final List<IShape> hitObst = new ArrayList<>();

		for (final IShape geom : geoms) {
			final Geometry inner = geom.getInnerGeometry();
			if (inner == null) { continue; }
			hitObst.clear();
			@SuppressWarnings ("unchecked")
			final List<MaskedObstacle> candidates = obstIndex != null
					? obstIndex.query(inner.getEnvelopeInternal()) : filteredObst;
			for (int i = 0, n = candidates.size(); i < n; i++) {
				final MaskedObstacle mo = candidates.get(i);
				if (mo.prepared().intersects(inner)) { hitObst.add(mo.shape()); }
			}
			if (hitObst.isEmpty()) {
				geomsVisible.addValue(scope, geom);
			} else {
				final IShape perceptReal = difference(scope, geom, hitObst, ref);
				if (perceptReal != null && (isPoint || !perceptReal.isPoint())) {
					geomsVisible.addValue(scope, perceptReal);
				}
			}
		}

		IList<IShape> geomVisibleF = GamaListFactory.create(Types.GEOMETRY);
		for (final IShape geom : geomsVisible) {
			if (geom.getGeometries().size() > 1) {
				for (final IShape g : geom.getGeometries()) { if (g.intersects(location)) { geomVisibleF.add(g); } }
			} else {
				geomVisibleF.add(geom);
			}
		}
		boolean isPolygon = false;
		boolean isLine = false;
		for (final IShape geom : geomVisibleF) {
			isLine = isLine || geom.isLine();
			isPolygon = isPolygon || !geom.isPoint() && !geom.isLine();
		}
		final boolean isPolygonF = isPolygon;
		final boolean isLineF = isLine;

		geomVisibleF.removeIf(g -> (isPolygonF || isLineF) && g.isPoint() && isPolygonF && g.isLine());
		if (geomVisibleF.isEmpty(scope)) return null;

		// Fast path: non-overlapping radial polygonal wedges form a valid coverage that CoverageUnion dissolves in O(V).
		IShape result = null;
		if (isPolygon && !isLine && geomVisibleF.size() > 1) {
			boolean allPoly = true;
			final List<Geometry> polys = new ArrayList<>(geomVisibleF.size());
			for (final IShape s : geomVisibleF) {
				final Geometry g = s.getInnerGeometry();
				if (g instanceof Polygon || g instanceof MultiPolygon) {
					polys.add(g);
				} else {
					allPoly = false;
					break;
				}
			}
			if (allPoly) {
				try {
					final Geometry merged = CoverageUnion.union(gf.createGeometryCollection(polys.toArray(new Geometry[0])));
					if (merged != null && !merged.isEmpty()) { result = GamaShapeFactory.createFrom(merged); }
				} catch (final RuntimeException e) {
					result = null;
				}
			}
		}
		if (result == null) { result = GamaShapeFactory.castToShape(scope, geomVisibleF, false); }
		if (result == null || result.getInnerGeometry() == null) {
			geomVisibleF = geomVisibleF.stream().map(g -> SpatialTransformations.enlarged_by(scope, g, 0.1))
					.collect(GamaListFactory.toGamaList());
			result = GamaShapeFactory.castToShape(scope, geomVisibleF, false);
		}
		if (result == null || result.getInnerGeometry() == null) return null;
		if (result.getInnerGeometry() instanceof GeometryCollection) {
			result = SpatialTransformations.enlarged_by(scope, result, 0.1);
		}
		return result;
	}

	/**
	 * Difference.
	 *
	 * @param scope
	 *            the scope
	 * @param geom
	 *            the geom
	 * @param geoms
	 *            the geoms
	 * @param ref
	 *            the ref
	 * @return the i shape
	 */
	private static IShape difference(final IScope scope, final IShape geom, final List<IShape> geoms,
			final PreparedGeometry ref) {
		if (geom == null) return null;
		IShape gR = GamaShapeFactory.createFrom(geom);
		for (final IShape g : geoms) {

			if (g != null && geom.intersects(g)) {
				gR = SpatialOperators.minus(scope, gR, g);
				if (gR == null) return null;
				if (gR.getGeometries().size() > 1) {
					for (final IShape sh : gR.getGeometries()) {
						if (!ref.disjoint(sh.getInnerGeometry())) {
							gR = sh;
							break;
						}
					}
				} else if (ref.disjoint(gR.getInnerGeometry())) return null;
			}
		}

		return gR;
	}

	/**
	 * Masked by.
	 *
	 * @param scope
	 *            the scope
	 * @param source
	 *            the source
	 * @param obstacles
	 *            the obstacles
	 * @return the i shape
	 */
	@no_fuzz_test ("never returns or exhausts the memory with extreme values (found by fuzzing)")
	@operator (
			value = "masked_by",
			category = { IOperatorCategory.SPATIAL },
			concept = {})
	@doc (
			examples = { @example (
					value = "perception_geom masked_by obstacle_list",
					equals = "the geometry representing the part of perception_geom visible from the agent position considering the list of obstacles obstacle_list.",
					isExecutable = false) })
	@no_test
	public static IShape masked_by(final IScope scope, final IShape source, final IContainer<?, IShape> obstacles) {
		return masked_by(scope, source, obstacles, null);
	}

	/**
	 * Split at.
	 *
	 * @param geom
	 *            the geom
	 * @param pt
	 *            the pt
	 * @return the i list
	 */
	@operator (
			value = "split_at",
			content_type = IType.GEOMETRY,
			category = { IOperatorCategory.SPATIAL })
	@doc (
			value = "The two part of the left-operand lines split at the given right-operand point",
			usages = { @usage ("if the left-operand is a point or a polygon, returns an empty list") },
			examples = { @example (
					value = "polyline([{1,2},{4,6}]) split_at {7,6}",
					equals = "[polyline([{1.0,2.0},{7.0,6.0}]), polyline([{7.0,6.0},{4.0,6.0}])]") })
	@tests ({
			@test ("(line([{0,0},{100,0}]) split_at {50,0}) = [line([{0,0},{50,0}]), line([{50,0},{100,0}])]")
	})
	public static IList<IShape> split_at(final IScope scope, final IShape geom, final IPoint pt) {
		SpatialCommon.requireGeometry(scope, geom);
		SpatialCommon.requireFinitePoint(scope, pt, "The split point");
		final IList<IShape> lines = GamaListFactory.create(Types.GEOMETRY);
		List<Geometry> geoms = null;
		final double sx = pt.getX(), sy = pt.getY();
		final double szRaw = pt.getZ();
		final double sz = Double.isNaN(szRaw) ? 0.0 : szRaw;
		final Geometry inner = geom.getInnerGeometry();
		if (inner instanceof LineString ls) {
			geoms = splitLineAt(ls.getCoordinateSequence(), sx, sy, sz);
		} else if (inner instanceof MultiLineString ml) {
			LineString closest = (LineString) ml.getGeometryN(0);
			double distMinSq = GeometryUtils.fastPointToLineStringDistSq(sx, sy, closest);
			for (int i = 1; i < ml.getNumGeometries(); i++) {
				final LineString sub = (LineString) ml.getGeometryN(i);
				final double dSq = GeometryUtils.fastPointToLineStringDistSq(sx, sy, sub);
				if (dSq < distMinSq) {
					distMinSq = dSq;
					closest = sub;
				}
			}
			geoms = splitLineAt(closest.getCoordinateSequence(), sx, sy, sz);
		}
		if (geoms != null) { for (final Geometry g : geoms) { lines.add(GamaShapeFactory.createFrom(g)); } }
		for (final IShape li : lines) { li.copyAttributesOf(geom); }
		return lines;
	}

	public static IList<IShape> split_at(final IShape geom, final IPoint pt) {
		return split_at(null, geom, pt);
	}

	/**
	 * Builds the two sub-LineStrings that result from splitting {@code seq} at {@code (sx, sy, sz)} using packed
	 * {@link GamaCoordinateSequence} storage without calling {@link Geometry#getCoordinates()}.
	 */
	private static List<Geometry> splitLineAt(final CoordinateSequence seq, final double sx, final double sy,
			final double sz) {
		final int nb = seq.size();
		int indexTarget = 0;
		double distanceTSq = Double.MAX_VALUE;
		for (int i = 0; i < nb - 1; i++) {
			final double distSq = GeometryUtils.pointToSegmentDistSq(sx, sy, seq.getX(i), seq.getY(i),
					seq.getX(i + 1), seq.getY(i + 1));
			if (distSq < distanceTSq) {
				distanceTSq = distSq;
				indexTarget = i;
			}
		}
		final var gf = GeometryUtils.getGeometryFactory();
		final int n1 = indexTarget + 2;
		final double[] ord1 = new double[n1 * 3];
		for (int i = 0; i <= indexTarget; i++) {
			ord1[i * 3] = seq.getX(i);
			ord1[i * 3 + 1] = seq.getY(i);
			final double z = seq.getZ(i);
			ord1[i * 3 + 2] = Double.isNaN(z) ? 0.0 : z;
		}
		ord1[(indexTarget + 1) * 3] = sx;
		ord1[(indexTarget + 1) * 3 + 1] = sy;
		ord1[(indexTarget + 1) * 3 + 2] = sz;

		final int n2 = nb - indexTarget;
		final double[] ord2 = new double[n2 * 3];
		ord2[0] = sx;
		ord2[1] = sy;
		ord2[2] = sz;
		for (int i = indexTarget + 1, k = 1; i < nb; i++, k++) {
			ord2[k * 3] = seq.getX(i);
			ord2[k * 3 + 1] = seq.getY(i);
			final double z = seq.getZ(i);
			ord2[k * 3 + 2] = Double.isNaN(z) ? 0.0 : z;
		}

		final List<Geometry> result = new ArrayList<>(2);
		result.add(gf.createLineString(GamaCoordinateSequenceFactory.createPacked(3, ord1, false)));
		result.add(gf.createLineString(GamaCoordinateSequenceFactory.createPacked(3, ord2, false)));
		return result;
	}

	/** Returns {@code true} if {@code s} is an exact parametric shape or {@link IPoint}. */
	private static boolean isParametricOrPoint(final IShape s) {
		return s instanceof IPoint || (s instanceof GamaShape gs && gs.isParametric());
	}

	/** Cached obstacle entry pairing its shape and prepared JTS geometry for HPRtree lookup in {@link #masked_by}. */
	private record MaskedObstacle(IShape shape, PreparedGeometry prepared) {}

}