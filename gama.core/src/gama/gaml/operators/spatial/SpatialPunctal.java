/*******************************************************************************************************
 *
 * SpatialPunctal.java, in gama.core, is part of the source code of the GAMA modeling and simulation platform
 * (v.2025-03).
 *
 * (c) 2007-2026 UMI 209 UMMISCO IRD/SU & Partners (IRIT, MIAT, ESPACE-DEV, CTU)
 *
 * Visit https://github.com/gama-platform/gama for license information and contacts.
 *
 ********************************************************************************************************/
package gama.gaml.operators.spatial;

import org.locationtech.jts.algorithm.Centroid;
import org.locationtech.jts.algorithm.distance.DistanceToPoint;
import org.locationtech.jts.algorithm.distance.PointPairDistance;
import org.locationtech.jts.geom.Coordinate;
import org.locationtech.jts.geom.CoordinateSequence;
import org.locationtech.jts.geom.CoordinateSequenceFilter;
import org.locationtech.jts.geom.Geometry;
import org.locationtech.jts.geom.GeometryCollection;
import org.locationtech.jts.operation.distance.DistanceOp;

import gama.annotations.doc;
import gama.annotations.example;
import gama.annotations.no_test;
import gama.annotations.no_fuzz_test;
import gama.annotations.operator;
import gama.annotations.test;
import gama.annotations.tests;
import gama.annotations.usage;
import gama.annotations.support.IConcept;
import gama.annotations.support.IOperatorCategory;
import gama.annotations.support.Reason;
import gama.api.exceptions.GamaRuntimeException;
import gama.api.gaml.types.IType;
import gama.api.gaml.types.Types;
import gama.api.runtime.scope.IScope;
import gama.api.types.geometry.GamaPointFactory;
import gama.api.types.geometry.IPoint;
import gama.api.types.geometry.IShape;
import gama.api.types.list.GamaListFactory;
import gama.api.types.list.IList;
import gama.api.utils.geometry.GeometryUtils;
import gama.api.utils.random.IRandom;
import gama.core.geometry.GamaCircleShape;
import gama.core.geometry.GamaLineShape;
import gama.core.geometry.GamaPointShape;
import gama.core.geometry.GamaRectangleShape;
import gama.core.geometry.GamaShape;
import gama.gaml.operators.Maths;

/**
 * Provides GAML point-specific geometric operators for extracting and computing point locations
 * from or relative to geometries. All computation delegates to JTS (Java Topology Suite) geometry
 * algorithms internally.
 * <p>
 * Operator families provided:
 * <ul>
 *   <li><b>Centroid / Location</b>: {@code centroid}, {@code any_location_in} /
 *       {@code any_point_in} — obtain a representative point of a geometry.</li>
 *   <li><b>Boundary sampling</b>: {@code points_on}, {@code points_along} — sample equidistant or
 *       rate-based points along a geometry's boundary or skeleton.</li>
 *   <li><b>Radial placement</b>: {@code points_at} — generate points arranged radially around the
 *       calling agent at a given distance.</li>
 *   <li><b>Closest / Farthest point</b>: {@code closest_points_with}, {@code farthest_point_to} —
 *       compute the pair of nearest points between two geometries, or the vertex of a geometry
 *       farthest from a reference point.</li>
 *   <li><b>Angular measure</b>: {@code angle_between} — compute the angle formed by three
 *       points.</li>
 * </ul>
 * <p>
 * Operators that return a deterministic point from a pure geometry (e.g. {@code centroid},
 * {@code angle_between}) carry {@code @test} annotations. Operators that depend on the agent's
 * location, on randomness, or on runtime state use {@code @no_test}.
 *
 * @author Alexis Drogoul, Patrick Taillandier, Arnaud Grignard
 * @see gama.api.types.geometry.IShape
 * @see gama.api.types.geometry.IPoint
 */
public class SpatialPunctal {

	/**
	 * Centroid area.
	 *
	 * @param scope
	 *            the scope
	 * @param g
	 *            the g
	 * @return the gama point
	 */
	@operator (
			value = "centroid",
			category = { IOperatorCategory.SPATIAL, IOperatorCategory.POINT },
			concept = { IConcept.GEOMETRY, IConcept.SPATIAL_COMPUTATION, IConcept.SPATIAL_RELATION, IConcept.POINT })
	@doc (
			value = "Centroid (weighted sum of the centroids of a decomposition of the area into triangles) of the operand-geometry. Can be different to the location of the geometry",
			usages = { @usage ("Returns nil if the operand geometry is nil or has no inner JTS geometry."),
					@usage ("For a point geometry, returns the point itself as the centroid."),
					@usage ("For a line geometry, returns the midpoint weighted by segment lengths.") },
			examples = { @example (
					value = "centroid(world)",
					equals = "the centroid of the square, for example : {50.0,50.0}.",
					test = false) },
			see = { "any_location_in", "closest_points_with", "farthest_point_to", "points_at" })
	@test (" centroid(world) = {50.0, 50.0, 0.0} ")
	public static IPoint centroidArea(final IScope scope, final IShape g) {
		if (g == null || !g.hasGeometry()) return null;
		final IShape shape = g.getGeometry();
		if (shape instanceof IPoint pt) return GamaPointFactory.create(pt.getX(), pt.getY());
		if (shape instanceof GamaPointShape ps && ps.isExactPoint())
			return GamaPointFactory.create(ps.getX(), ps.getY());
		if (shape instanceof GamaRectangleShape rs && rs.isExactRectangle())
			return GamaPointFactory.create(rs.getCenterX(), rs.getCenterY());
		if (shape instanceof GamaCircleShape cs && cs.isExactCircle())
			return GamaPointFactory.create(cs.getCx(), cs.getCy());
		if (shape instanceof GamaLineShape ls && ls.isParametric())
			return GamaPointFactory.create(0.5 * (ls.getX0() + ls.getX1()), 0.5 * (ls.getY0() + ls.getY1()));
		if (shape instanceof GamaShape gs) {
			// Reuse GamaShape's memoized centroid; keep Z = 0.0 to match JTS Centroid(geom) semantics.
			final IPoint c = gs.getCentroid();
			return c == null ? null : GamaPointFactory.create(c.getX(), c.getY());
		}
		if (shape.getInnerGeometry() == null) return null;
		final Centroid cent = new Centroid(shape.getInnerGeometry());
		return GamaPointFactory.create(cent.getCentroid());
	}

	/**
	 * Any location in.
	 *
	 * @param scope
	 *            the scope
	 * @param g
	 *            the g
	 * @return the gama point
	 */
	@operator (
			value = { "any_location_in", "any_point_in" },
			category = { IOperatorCategory.SPATIAL, IOperatorCategory.POINT },
			concept = { IConcept.GEOMETRY, IConcept.SPATIAL_COMPUTATION, IConcept.SPATIAL_RELATION, IConcept.POINT })
	@doc (
			value = "A point inside (or touching) the operand-geometry.",
			usages = { @usage ("Returns nil if the operand is nil."),
					@usage ("For a point geometry, returns that point itself."),
					@usage ("The result is non-deterministic: the operator may return different interior points across calls.") },
			examples = { @example (
					value = "any_location_in(square(5))",
					equals = "a point in the square, for example : {3,4.6}.",
					test = false) },
			see = { "closest_points_with", "farthest_point_to", "points_at" })
	@no_test
	@tests ({
			// The point should be inside the square
			@test ("geometry sq <- square(10) at_location {5, 5}; point p <- any_location_in(sq); (p.x >= 0.0 and p.x <= 10.0)"),
			@test ("geometry sq2 <- square(10) at_location {5, 5}; point p2 <- any_location_in(sq2); (p2.y >= 0.0 and p2.y <= 10.0)"),
			@test ("geometry sq3 <- square(10) at_location {5, 5}; point p3 <- any_location_in(sq3); (sq3 covers p3) = true"),
			@test ("any_location_in(nil) = nil")
	})
	public static IPoint any_location_in(final IScope scope, final IShape g) {
		if (g == null || !g.hasGeometry()) return null;
		final IShape shape = g.getGeometry();
		if (shape instanceof IPoint pt) return GamaPointFactory.create(pt);
		if (shape instanceof GamaPointShape ps && ps.isExactPoint())
			return GamaPointFactory.create(ps.getX(), ps.getY(), ps.getZ());
		if (shape instanceof GamaRectangleShape rs && rs.isExactRectangle()) {
			final IRandom rand = scope.getRandom();
			final double x = rs.getCenterX() + rand.between(-rs.getHalfWidth(), rs.getHalfWidth());
			final double y = rs.getCenterY() + rand.between(-rs.getHalfHeight(), rs.getHalfHeight());
			return GamaPointFactory.create(x, y);
		}
		if (shape instanceof GamaCircleShape cs && cs.isExactCircle()) {
			// Uniform area sampling in a disk: r = R * sqrt(U), theta ~ U[0, 2*pi).
			final IRandom rand = scope.getRandom();
			final double r = cs.getRadius() * Math.sqrt(rand.between(0.0, 1.0));
			final double theta = rand.between(0.0, 2.0 * Math.PI);
			return GamaPointFactory.create(cs.getCx() + r * Math.cos(theta), cs.getCy() + r * Math.sin(theta));
		}
		if (shape instanceof GamaLineShape ls && ls.isParametric()) {
			final double t = scope.getRandom().between(0.0, 1.0);
			return GamaPointFactory.create(ls.getX0() + t * (ls.getX1() - ls.getX0()),
					ls.getY0() + t * (ls.getY1() - ls.getY0()), ls.getZ0() + t * (ls.getZ1() - ls.getZ0()));
		}
		return GeometryUtils.pointInGeom(scope, shape.getInnerGeometry());
	}

	/**
	 * Points on.
	 *
	 * @param geom
	 *            the geom
	 * @param distance
	 *            the distance
	 * @return the i list
	 */
	@no_fuzz_test ("exhausts the memory with a null or negative distance")
	@operator (
			value = { "points_on" },
			type = IType.LIST,
			content_type = IType.POINT,
			category = { IOperatorCategory.SPATIAL, IOperatorCategory.POINT },
			concept = { IConcept.GEOMETRY, IConcept.SPATIAL_COMPUTATION, IConcept.SPATIAL_RELATION, IConcept.POINT })
	@doc (
			value = "A list of points of the operand-geometry distant from each other to the float right-operand .",
			examples = { @example (
					value = " square(5) points_on(2)",
					equals = "a list of points belonging to the exterior ring of the square distant from each other of 2.",
					test = false) },
			see = { "closest_points_with", "farthest_point_to", "points_at" })
	@test ("line({0,0},{0,10}) points_on 5 = [{0.0,0.0,0.0},{0.0,5.0,0.0},{0.0,10.0,0.0}]")
	public static IList points_on(final IShape geom, final Double distance) {
		final IList<IPoint> locs = GamaListFactory.create(Types.POINT);
		if (geom.getInnerGeometry() instanceof GeometryCollection) {
			for (int i = 0; i < geom.getInnerGeometry().getNumGeometries(); i++) {
				locs.addAll(GeometryUtils.locsOnGeometry(geom.getInnerGeometry().getGeometryN(i), distance));
			}
		} else {
			locs.addAll(GeometryUtils.locsOnGeometry(geom.getInnerGeometry(), distance));
		}
		return locs;
	}

	/**
	 * Points along.
	 *
	 * @param geom
	 *            the geom
	 * @param rates
	 *            the rates
	 * @return the i list
	 */
	@operator (
			value = { "points_along" },
			type = IType.LIST,
			content_type = IType.POINT,
			category = { IOperatorCategory.SPATIAL, IOperatorCategory.POINT },
			concept = { IConcept.GEOMETRY, IConcept.SPATIAL_COMPUTATION, IConcept.SPATIAL_RELATION, IConcept.POINT })
	@doc (
			value = "A list of points along the operand-geometry given its location in terms of rate of distance from the starting points of the geometry.",
			special_cases = { "Nil geometries, nil rate lists, and nil or non-finite rates raise an error." },
			examples = { @example (
					value = " line([{10,10},{80,80}]) points_along ([0.3, 0.5, 0.9])",
					equals = "the list of following points: [{31.0,31.0,0.0},{45.0,45.0,0.0},{73.0,73.0,0.0}]",
					test = false) },
			see = { "closest_points_with", "farthest_point_to", "points_at", "points_on" })
	@test ("line({0,0},{0,10}) points_along [0.50, 0.75] = [{0.0,5.0,0.0},{0.0,7.5,0.0}]")
	public static IList points_along(final IScope scope, final IShape geom, final IList<Double> rates) {
		SpatialCommon.requireGeometry(scope, geom);
		if (rates == null) throw GamaRuntimeException.error("The list of rates must not be nil", scope);
		for (final Double rate : rates) { SpatialCommon.requireFinite(scope, rate, "Each rate"); }
		final IList<IPoint> locs = GamaListFactory.create(Types.POINT);
		if (geom.getInnerGeometry() instanceof GeometryCollection) {
			for (int i = 0; i < geom.getInnerGeometry().getNumGeometries(); i++) {
				locs.addAll(GeometryUtils.locsAlongGeometry(geom.getInnerGeometry().getGeometryN(i), rates));
			}
		} else {
			locs.addAll(GeometryUtils.locsAlongGeometry(geom.getInnerGeometry(), rates));
		}
		return locs;
	}

	public static IList points_along(final IShape geom, final IList<Double> rates) {
		return points_along(null, geom, rates);
	}

	/**
	 * Points at.
	 *
	 * @param scope
	 *            the scope
	 * @param nbLoc
	 *            the nb loc
	 * @param distance
	 *            the distance
	 * @return the i list
	 */
	@no_fuzz_test ("never returns or exhausts the memory with extreme values (found by fuzzing)")
	@operator (
			value = { "points_at" },
			content_type = IType.POINT,
			category = { IOperatorCategory.SPATIAL, IOperatorCategory.POINT },
			concept = { IConcept.GEOMETRY, IConcept.SPATIAL_COMPUTATION, IConcept.SPATIAL_RELATION, IConcept.POINT })
	@doc (
			value = "A list of left-operand number of points located at a the right-operand distance to the agent location.",
			examples = { @example (
					value = "3 points_at(20.0)",
					equals = "returns [pt1, pt2, pt3] with pt1, pt2 and pt3 located at a distance of 20.0 to the agent location",
					test = false) },
			see = { "any_location_in", "any_point_in", "closest_points_with", "farthest_point_to" })
	@no_test (Reason.IMPOSSIBLE_TO_TEST)
	public static IList<IPoint> points_at(final IScope scope, final Integer nbLoc, final Double distance) {
		if (distance == null || nbLoc == null) // scope.setStatus(ExecutionStatus.failure);
			throw GamaRuntimeException.error("Impossible to compute points_at", scope);
		final IList<IPoint> locations = GamaListFactory.create(Types.POINT);
		final IPoint loc = scope.getAgent().getLocation();
		final double angle1 = scope.getRandom().between(0, 2 * Math.PI);
		// Precompute the angular step to avoid dividing by nbLoc on every iteration
		final double angleStep = 2 * Math.PI / nbLoc;

		for (int i = 0; i < nbLoc; i++) {
			final double angle = angle1 + i * angleStep;
			locations.add(GamaPointFactory.create(loc.getX() + distance * Math.cos(angle),
					loc.getY() + distance * Math.sin(angle)));
		}
		return locations;

	}

	/**
	 * Closest points with.
	 *
	 * @param a
	 *            the a
	 * @param b
	 *            the b
	 * @return the i list
	 */
	@operator (
			value = "closest_points_with",
			type = IType.LIST,
			content_type = IType.POINT,
			category = { IOperatorCategory.SPATIAL, IOperatorCategory.POINT },
			concept = { IConcept.GEOMETRY, IConcept.SPATIAL_COMPUTATION, IConcept.SPATIAL_RELATION, IConcept.POINT })
	@doc (
			value = "A list of two closest points between the two geometries.",
			examples = { @example (
					value = "geom1 closest_points_with(geom2)",
					equals = "[pt1, pt2] with pt1 the closest point of geom1 to geom2 and pt1 the closest point of geom2 to geom1",
					isExecutable = false) },
			see = { "any_location_in", "any_point_in", "farthest_point_to", "points_at" })
	@no_test (Reason.IMPOSSIBLE_TO_TEST)
	public static IList<IPoint> closest_points_with(final IShape a, final IShape b) {
		final Coordinate[] coors = DistanceOp.nearestPoints(a.getInnerGeometry(), b.getInnerGeometry());
		return GamaListFactory.wrap(Types.POINT, GamaPointFactory.create(coors[0]), GamaPointFactory.create(coors[1]));
	}

	/**
	 * Farthest point to.
	 *
	 * @param g
	 *            the g
	 * @param p
	 *            the p
	 * @return the gama point
	 */
	@operator (
			value = "farthest_point_to",
			category = { IOperatorCategory.SPATIAL, IOperatorCategory.POINT },
			concept = { IConcept.GEOMETRY, IConcept.SPATIAL_COMPUTATION, IConcept.SPATIAL_RELATION, IConcept.POINT })
	@doc (
			value = "the farthest point of the left-operand to the left-point.",
			examples = { @example (
					value = "geom farthest_point_to(pt)",
					equals = "the farthest point of geom to pt",
					isExecutable = false) },
			see = { "any_location_in", "any_point_in", "closest_points_with", "points_at" })
	@no_test (Reason.IMPOSSIBLE_TO_TEST)
	public static IPoint farthest_point_to(final IShape g, final IPoint p) {
		if (g == null) return p.getLocation();
		if (p == null) return g.getLocation();
		final IShape shape = g.getGeometry();
		if (shape == null || !shape.hasGeometry()) return p;
		final double px = p.getX(), py = p.getY();
		if (shape instanceof IPoint pt) return GamaPointFactory.create(pt);
		if (shape instanceof GamaPointShape ps && ps.isExactPoint())
			return GamaPointFactory.create(ps.getX(), ps.getY(), ps.getZ());
		if (shape instanceof GamaLineShape ls && ls.isParametric()) {
			final double d0 = (ls.getX0() - px) * (ls.getX0() - px) + (ls.getY0() - py) * (ls.getY0() - py);
			final double d1 = (ls.getX1() - px) * (ls.getX1() - px) + (ls.getY1() - py) * (ls.getY1() - py);
			return d1 > d0 ? GamaPointFactory.create(ls.getX1(), ls.getY1(), ls.getZ1())
					: GamaPointFactory.create(ls.getX0(), ls.getY0(), ls.getZ0());
		}
		if (shape instanceof GamaRectangleShape rs && rs.isExactRectangle()) {
			final double fx = px <= rs.getCenterX() ? rs.getCenterX() + rs.getHalfWidth()
					: rs.getCenterX() - rs.getHalfWidth();
			final double fy = py <= rs.getCenterY() ? rs.getCenterY() + rs.getHalfHeight()
					: rs.getCenterY() - rs.getHalfHeight();
			return GamaPointFactory.create(fx, fy, rs.getCenterZ());
		}
		if (shape instanceof GamaCircleShape cs && cs.isExactCircle()) {
			final double dx = cs.getCx() - px, dy = cs.getCy() - py;
			final double len = Math.hypot(dx, dy);
			if (len == 0.0) return GamaPointFactory.create(cs.getCx() + cs.getRadius(), cs.getCy(), cs.getCz());
			final double scale = cs.getRadius() / len;
			return GamaPointFactory.create(cs.getCx() + dx * scale, cs.getCy() + dy * scale, cs.getCz());
		}

		final Geometry inner = shape.getInnerGeometry();
		if (inner == null || inner.isEmpty()) return p;
		final double[] best = { -1.0, 0.0, 0.0, 0.0 };
		inner.apply(new CoordinateSequenceFilter() {
			@Override
			public void filter(final CoordinateSequence seq, final int i) {
				final double x = seq.getX(i), y = seq.getY(i);
				final double dx = x - px, dy = y - py;
				final double d2 = dx * dx + dy * dy;
				if (d2 > best[0]) {
					best[0] = d2;
					best[1] = x;
					best[2] = y;
					final double z = seq.getZ(i);
					best[3] = Double.isNaN(z) ? 0.0 : z;
				}
			}

			@Override
			public boolean isDone() { return false; }

			@Override
			public boolean isGeometryChanged() { return false; }
		});
		return best[0] < 0.0 ? p : GamaPointFactory.create(best[1], best[2], best[3]);
	}

	/**
	 * @throws GamaRuntimeException
	 *             determine the closest point of a geometry to another given point.
	 *
	 * @param pt
	 *            a point
	 * @param poly
	 *            a polygon
	 */
	public static IPoint _closest_point_to(final IShape pt, final IShape geom) {
		if (pt == null) return null;
		if (geom == null) return pt.getLocation();
		final Coordinate[] cp = new DistanceOp(geom.getInnerGeometry(), pt.getInnerGeometry()).nearestPoints();
		return GamaPointFactory.create(cp[0]);
	}

	/**
	 * Closest point to.
	 *
	 * @param pt
	 *            the pt
	 * @param geom
	 *            the geom
	 * @return the gama point
	 */
	public static IPoint _closest_point_to(final IPoint pt, final IShape geom) {
		if (pt == null) return null;
		if (geom == null) return pt;
		final PointPairDistance ppd = new PointPairDistance();
		DistanceToPoint.computeDistance(geom.getInnerGeometry(), pt.toCoordinate(), ppd);
		return GamaPointFactory.create(ppd.getCoordinate(0));
	}

	/**
	 * Angle in degrees between.
	 *
	 * @param scope
	 *            the scope
	 * @param p0
	 *            the p 0
	 * @param p1
	 *            the p 1
	 * @param p2
	 *            the p 2
	 * @return the double
	 */
	@operator (
			value = "angle_between",
			category = { IOperatorCategory.SPATIAL, IOperatorCategory.POINT },
			concept = { IConcept.SPATIAL_COMPUTATION, IConcept.SPATIAL_RELATION, IConcept.POINT })
	@doc (
			value = "the angle between vectors P0P1 and P0P2 (P0, P1, P2 being the three point operands). Returns an oriented angle in 2d (no Z coordinate), and a non-oriented angle in 3d.",
			examples = { @example (
					value = "angle_between({5,5},{10,5},{5,10})",
					equals = "90") })
	@tests ({
			// the angle at the first point, between the two others, in [0, 360[
			@test ("angle_between({0, 0}, {1, 0}, {0, 1}) = 90.0"),
			@test ("angle_between({0, 0}, {1, 0}, {1, 1}) with_precision 6 = 45.0"),
			@test ("angle_between({0, 0}, {1, 0}, {-1, 0}) = 180.0"),
			@test ("angle_between({0, 0}, {1, 0}, {0, -1}) = 270.0"),
			@test ("angle_between({0, 0}, {1, 0}, {1, 0}) = 0.0")
	})
	public static Double angleInDegreesBetween(final IScope scope, final IPoint p0, final IPoint p1, final IPoint p2) {
		SpatialCommon.requireFinitePoint(scope, p0, "The angle origin");
		SpatialCommon.requireFinitePoint(scope, p1, "The first angle point");
		SpatialCommon.requireFinitePoint(scope, p2, "The second angle point");
		final double Xa = p1.getX() - p0.getX();
		final double Ya = p1.getY() - p0.getY();
		final double Za = p1.getZ() - p0.getZ();
		final double Xb = p2.getX() - p0.getX();
		final double Yb = p2.getY() - p0.getY();
		final double Zb = p2.getZ() - p0.getZ();
		if (Math.abs(Za) < 1e-12 && Math.abs(Zb) < 1e-12) {
			// 2D case, returns an oriented angle
			// Math.hypot is faster and more numerically stable than Maths.sqrt(scope, ...)
			final double Na = Math.hypot(Xa, Ya);
			final double Nb = Math.hypot(Xb, Yb);
			final double C = Maths.round((Xa * Xb + Ya * Yb) / (Na * Nb), 10);
			final double S = Xa * Yb - Ya * Xb;
			final double result = S > 0 ? Maths.acos(C) : -1 * Maths.acos(C);
			return Maths.checkHeading(result);
		}
		// 3D case, returns a non-oriented angle
		final double dot = Xa * Xb + Ya * Yb + Za * Zb;
		final double Cx = Ya * Zb - Za * Yb;
		final double Cy = Za * Xb - Xa * Zb;
		final double Cz = Xa * Yb - Ya * Xb;
		final double crossNorm = Math.sqrt(Cx * Cx + Cy * Cy + Cz * Cz);
		final double angle = Math.atan2(crossNorm, dot);
		return Math.toDegrees(angle);
	}

}
