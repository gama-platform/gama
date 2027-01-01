/*******************************************************************************************************
 *
 * SpatialTransformations.java, in gama.core, is part of the source code of the GAMA modeling and simulation platform
 * (v.2025-03).
 *
 * (c) 2007-2026 UMI 209 UMMISCO IRD/SU & Partners (IRIT, MIAT, ESPACE-DEV, CTU)
 *
 * Visit https://github.com/gama-platform/gama for license information and contacts.
 *
 ********************************************************************************************************/
package gama.gaml.operators.spatial;

import java.util.ArrayList;
import java.util.Collection;
import java.util.Comparator;
import java.util.LinkedHashSet;
import java.util.List;

import org.geotools.geometry.jts.JTS;
import org.locationtech.jts.geom.Coordinate;
import org.locationtech.jts.geom.Geometry;
import org.locationtech.jts.geom.LineString;
import org.locationtech.jts.geom.MultiPolygon;
import org.locationtech.jts.geom.Polygon;
import org.locationtech.jts.geom.PrecisionModel;
import org.locationtech.jts.geom.prep.PreparedGeometry;
import org.locationtech.jts.geom.prep.PreparedGeometryFactory;
import org.locationtech.jts.operation.buffer.BufferOp;
import org.locationtech.jts.operation.buffer.BufferParameters;
import org.locationtech.jts.precision.GeometryPrecisionReducer;
import org.locationtech.jts.simplify.DouglasPeuckerSimplifier;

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
import gama.annotations.support.ITypeProvider;
import gama.annotations.support.Reason;
import gama.api.exceptions.GamaRuntimeException;
import gama.api.gaml.types.GamaType;
import gama.api.gaml.types.IType;
import gama.api.gaml.types.Types;
import gama.api.runtime.scope.IScope;
import gama.api.types.geometry.GamaPointFactory;
import gama.api.types.geometry.GamaShapeFactory;
import gama.api.types.geometry.IPoint;
import gama.api.types.geometry.IShape;
import gama.api.types.graph.IGraph;
import gama.api.types.list.GamaListFactory;
import gama.api.types.list.IList;
import gama.api.types.matrix.GamaMatrixFactory;
import gama.api.types.matrix.IMatrix;
import gama.api.types.misc.IContainer;
import gama.api.types.pair.GamaPairFactory;
import gama.api.types.pair.IPair;
import gama.api.utils.geometry.AxisAngle;
import gama.api.utils.geometry.GeometryUtils;
import gama.api.utils.geometry.IEnvelope;
import gama.api.utils.geometry.Rotation3D;
import gama.api.utils.geometry.Scaling3D;
import gama.core.topology.grid.GamaSpatialMatrix;
import gama.gaml.operators.Containers;
import gama.gaml.operators.Graphs;

/**
 * Provides GAML spatial transformation operators that alter or reinterpret an existing geometry.
 *
 * <p>Operators exposed by this class include:
 * <ul>
 *   <li><b>Scaling:</b> {@code *} / {@code scaled_by}, {@code scaled_to}</li>
 *   <li><b>Buffering:</b> {@code +} / {@code buffer} / {@code enlarged_by},
 *       {@code -} / {@code reduced_by}</li>
 *   <li><b>Rotation:</b> {@code rotated_by}, {@code rotation_composition},
 *       {@code inverse_rotation}, {@code normalized_rotation}</li>
 *   <li><b>Translation:</b> {@code translated_by}, {@code at_location}</li>
 *   <li><b>Affine / general:</b> {@code transformed_by}</li>
 *   <li><b>Topology:</b> {@code convex_hull}, {@code simplification},
 *       {@code triangulate}, {@code skeletonize}, {@code to_GAMA_CRS},
 *       {@code to_rectangles}, {@code split_lines}, {@code voronoi}</li>
 * </ul>
 *
 * <p>Usage example:
 * <pre>{@code
 * geometry big   <- circle(5) + 3;         // buffer by 3 m
 * geometry small <- square(10) - 2;        // erode by 2 m
 * geometry rot   <- square(5) rotated_by 45;
 * geometry hull  <- convex_hull(my_polygon);
 * }</pre>
 *
 * @author Alexis Drogoul, Patrick Taillandier, Arnaud Grignard and others (UMI UMMISCO IRD/SU)
 * @see IShape
 */
public class SpatialTransformations {

	/**
	 * Convex hull.
	 *
	 * @param scope
	 *            the scope
	 * @param g
	 *            the g
	 * @return the i shape
	 */
	@operator (
			value = "convex_hull",
			category = { IOperatorCategory.SPATIAL, IOperatorCategory.SP_TRANSFORMATIONS },
			concept = { IConcept.GEOMETRY, IConcept.SPATIAL_COMPUTATION, IConcept.SPATIAL_TRANSFORMATION })
	@doc (
			value = "A geometry corresponding to the convex hull of the operand.",
			examples = { @example (
					value = "convex_hull(self)",
					equals = "the convex hull of the geometry of the agent applying the operator",
					test = false) })
	@no_test
	@tests ({
			// The bounding square 10x10
			@test ("list<point> pts <- [{0, 0}, {0, 10}, {10, 10}, {10, 0}, {5, 5}]; geometry poly <- polygon(pts); geometry hull <- convex_hull(poly); hull.area = 100.0"),
			@test ("list<point> pts2 <- [{0, 0}, {0, 10}, {10, 10}, {10, 0}, {5, 5}]; geometry poly2 <- polygon(pts2); geometry hull2 <- convex_hull(poly2); length(hull2.points) = 5")
	})
	public static IShape convex_hull(final IScope scope, final IShape g) {
		return GamaShapeFactory.createFrom(g.getInnerGeometry().convexHull()).withAttributesOf(g);
	}

	/**
	 * Scaled by.
	 *
	 * @param scope
	 *            the scope
	 * @param g
	 *            the g
	 * @param coefficient
	 *            the coefficient
	 * @return the i shape
	 */
	@operator (
			value = { IKeyword.MULTIPLY, "scaled_by" },
			category = { IOperatorCategory.SPATIAL, IOperatorCategory.SP_TRANSFORMATIONS },
			concept = { IConcept.GEOMETRY, IConcept.SPATIAL_COMPUTATION, IConcept.SPATIAL_TRANSFORMATION })
	@doc (
			usages = { @usage (
					value = "if the left-hand operand is a geometry and the right-hand operand a float, returns a geometry corresponding to the left-hand operand (geometry, agent, point) scaled by the right-hand operand coefficient",
					examples = {
							// @example(value = "shape * 2",
							// equals = "a geometry corresponding to the geometry of
							// the agent applying the operator scaled by a
							// coefficient of 2",
							@example (
									value = "circle(10) * 2",
									equals = "circle(20)",
									test = false),
							@example (
									value = "(circle(10) * 2).location with_precision 9",
									equals = "(circle(20)).location with_precision 9"),
							@example (
									value = "(circle(10) * 2).height with_precision 9",
									equals = "(circle(20)).height with_precision 9",
									returnType = "float") }) })
	@tests ({
			// both dimensions are doubled, so the area is multiplied by 4
			@test ("geometry rect <- rectangle(10, 5) at_location {0, 0}; geometry scaled <- rect scaled_by 2.0; scaled.area = 200.0"),
			@test ("geometry rect2 <- rectangle(10, 5) at_location {0, 0}; geometry scaled2 <- rect2 scaled_by 2.0; scaled2.width = 20.0"),
			@test ("geometry rect3 <- rectangle(10, 5) at_location {0, 0}; geometry scaled3 <- rect3 scaled_by 2.0; scaled3.height = 10.0")
	})
	public static IShape scaled_by(final IScope scope, final IShape g, final Double coefficient) {
		SpatialCommon.requireGeometry(scope, g);
		SpatialCommon.requireFinite(scope, coefficient, "The scaling factor");
		return GamaShapeFactory.createFrom(g).withScaling(coefficient);
	}

	/**
	 * Scaled by.
	 *
	 * @param scope
	 *            the scope
	 * @param g
	 *            the g
	 * @param coefficients
	 *            the coefficients
	 * @return the i shape
	 */
	@operator (
			value = { IKeyword.MULTIPLY, "scaled_by" },
			category = { IOperatorCategory.SPATIAL, IOperatorCategory.SP_TRANSFORMATIONS },
			concept = {})
	@doc (
			usages = { @usage (
					value = "if the left-hand operand is a geometry and the right-hand operand a point, returns a geometry corresponding to the left-hand operand (geometry, agent, point) scaled by the right-hand operand coefficients in the 3 dimensions",
					examples = { @example (
							value = "shape * {0.5,0.5,2}",
							equals = "a geometry corresponding to the geometry of the agent applying the operator scaled by a coefficient of 0.5 in x, 0.5 in y and 2 in z",
							test = false) }) })
	@test ("""
			geometry g <- cube (2);\
			float v1 <- g.area * g.height; \
			g <- g * {5, 5, 5};\
			float v2 <- g.area * g.height;  \
			v1 < v2""")
	public static IShape scaled_by(final IScope scope, final IShape g, final IPoint coefficients) {
		SpatialCommon.requireGeometry(scope, g);
		SpatialCommon.requireFinitePoint(scope, coefficients, "The scaling coefficients");
		return GamaShapeFactory.createFrom(g).withScaling(Scaling3D.of(coefficients), false);
	}

	/**
	 * Scaled to.
	 *
	 * @param scope
	 *            the scope
	 * @param g
	 *            the g
	 * @param bounds
	 *            the bounds
	 * @return the i shape
	 */
	@operator (
			value = { "scaled_to" },
			category = { IOperatorCategory.SPATIAL, IOperatorCategory.SP_TRANSFORMATIONS },
			concept = { IConcept.GEOMETRY, IConcept.SPATIAL_COMPUTATION, IConcept.SPATIAL_TRANSFORMATION })
	@doc (
			value = "allows to restrict the size of a geometry so that it fits in the envelope {width, height, depth} defined by the second operand",
			examples = { @example (
					value = "shape scaled_to {10,10}",
					equals = "a geometry corresponding to the geometry of the agent applying the operator scaled so that it fits a square of 10x10",
					test = false) })
	@test ("""
			geometry g <- cube (2);\
			float v1 <- g.area * g.height; \
			g <- g scaled_to {20,20};\
			float v2 <- g.area * g.height;  \
			v1 < v2""")
	public static IShape scaled_to(final IScope scope, final IShape g, final IPoint bounds) {
		SpatialCommon.requireGeometry(scope, g);
		SpatialCommon.requireFinitePoint(scope, bounds, "The scaling bounds");
		return GamaShapeFactory.createFrom(g).withScaling(Scaling3D.of(bounds), true);
	}

	/**
	 * Enlarged by.
	 *
	 * @param scope
	 *            the scope
	 * @param g
	 *            the g
	 * @param size
	 *            the size
	 * @param numberOfSegments
	 *            the number of segments
	 * @return the i shape
	 */
	@no_fuzz_test ("never returns with an infinite distance")
	@operator (
			value = { IKeyword.PLUS, "buffer", "enlarged_by" },
			category = { IOperatorCategory.SPATIAL, IOperatorCategory.SP_TRANSFORMATIONS },
			concept = {})
	@doc (
			usages = { @usage (
					value = "if the left-hand operand is a geometry and the right-hand operands a float and an integer, returns a geometry corresponding to the left-hand operand (geometry, agent, point) enlarged by the first right-hand operand (distance), using a number of segments equal to the second right-hand operand",
					examples = { @example (
							value = "circle(5) + (5,32)",
							equals = "circle(10)",
							test = false) }) })
	@test ("(circle(5) + (5,32)).height with_precision 5 = 20.0")
	public static IShape enlarged_by(final IScope scope, final IShape g, final Double size,
			final Integer numberOfSegments) {
		if (g == null) return null;
		SpatialCommon.requireFinite(scope, size, "The buffer distance");
		if (numberOfSegments != null && numberOfSegments == BufferParameters.DEFAULT_QUADRANT_SEGMENTS)
			return enlarged_by(scope, g, size);
		final Geometry inner = g.getInnerGeometry();
		final Geometry gg = size > 0.0 && numberOfSegments > 0
				? GeometryUtils.fastRoundBuffer(inner, size, numberOfSegments)
				: inner.buffer(size, numberOfSegments);
		if (gg != null && !gg.isEmpty()) return GamaShapeFactory.createFrom(gg).withAttributesOf(g);
		return null;
	}

	/**
	 * Enlarged by.
	 *
	 * @param scope
	 *            the scope
	 * @param g
	 *            the g
	 * @param size
	 *            the size
	 * @param numberOfSegments
	 *            the number of segments
	 * @param endCap
	 *            the end cap
	 * @return the i shape
	 */
	@no_fuzz_test ("never returns with an infinite distance")
	@operator (
			value = { IKeyword.PLUS, "buffer", "enlarged_by" },
			category = { IOperatorCategory.SPATIAL, IOperatorCategory.SP_TRANSFORMATIONS },
			concept = {})
	@doc (
			usages = { @usage (
					value = "if the left-hand operand is a geometry and the right-hand operands a float, an integer and one of #round, #square or #flat, returns a geometry corresponding to the left-hand operand (geometry, agent, point) enlarged by the first right-hand operand (distance), using a number of segments equal to the second right-hand operand and a flat, square or round end cap style",
					examples = { @example (
							value = "circle(5) + (5,32,#round)",
							equals = "circle(10)",
							test = false) }) })
	@test ("(circle(5) + (5,32,#round)).height with_precision 5 = 20.0")
	public static IShape enlarged_by(final IScope scope, final IShape g, final Double size,
			final Integer numberOfSegments, final Integer endCap) {
		if (g == null) return null;
		SpatialCommon.requireFinite(scope, size, "The buffer distance");
		if (numberOfSegments != null && numberOfSegments == BufferParameters.DEFAULT_QUADRANT_SEGMENTS
				&& endCap != null && endCap == BufferParameters.CAP_ROUND)
			return enlarged_by(scope, g, size);
		final Geometry inner = g.getInnerGeometry();
		final Geometry gg = size > 0.0 && numberOfSegments > 0 && endCap == BufferParameters.CAP_ROUND
				? GeometryUtils.fastRoundBuffer(inner, size, numberOfSegments)
				: inner.buffer(size, numberOfSegments, endCap);
		if (gg != null && !gg.isEmpty()) return GamaShapeFactory.createFrom(gg).withAttributesOf(g);
		return null;
	}

	/**
	 * Enlarged by.
	 *
	 * @param scope
	 *            the scope
	 * @param g
	 *            the g
	 * @param size
	 *            the size
	 * @param numberOfSegments
	 *            the number of segments
	 * @param endCap
	 *            the end cap
	 * @param isSingleSided
	 *            the is single sided
	 * @return the i shape
	 */
	@no_fuzz_test ("never returns with an infinite distance")
	@operator (
			value = { IKeyword.PLUS, "buffer", "enlarged_by" },
			category = { IOperatorCategory.SPATIAL, IOperatorCategory.SP_TRANSFORMATIONS },
			concept = {})
	@doc (
			usages = { @usage (
					value = "if the left-hand operand is a geometry and the right-hand operands a float, an integer, one of #round, #square or #flat and a boolean, returns a geometry corresponding to the left-hand operand (geometry, agent, point) enlarged by the first right-hand operand (distance), using a number of segments equal to the second right-hand operand and a flat, square or round end cap style and single sided is the boolean is true",
					examples = { @example (
							value = "line([{10,10}, {50,50}]) + (5,32,#round, true)",
							equals = "A ploygon corresponding to the buffer generated",
							test = false) }) })
	@test ("(line([{10,10}, {50,50}]) + (5,32,#round, true)).area with_precision 1 = 282.8")
	public static IShape enlarged_by(final IScope scope, final IShape g, final Double size,
			final Integer numberOfSegments, final Integer endCap, final Boolean isSingleSided) {
		if (g == null) return null;
		SpatialCommon.requireFinite(scope, size, "The buffer distance");
		BufferParameters param = new BufferParameters(numberOfSegments, endCap);
		param.setSingleSided(isSingleSided);
		Geometry gg = BufferOp.bufferOp(g.getInnerGeometry(), size, param);
		if (gg != null && !gg.isEmpty()) return GamaShapeFactory.createFrom(gg).withAttributesOf(g);
		return null;
	}

	/**
	 * Enlarged by.
	 *
	 * @param scope
	 *            the scope
	 * @param g
	 *            the g
	 * @param size
	 *            the size
	 * @param isSingleSided
	 *            the is single sided
	 * @return the i shape
	 */
	@no_fuzz_test ("never returns with an infinite distance")
	@operator (
			value = { IKeyword.PLUS, "buffer", "enlarged_by" },
			category = { IOperatorCategory.SPATIAL, IOperatorCategory.SP_TRANSFORMATIONS },
			concept = {})
	@doc (
			usages = { @usage (
					value = "if the left-hand operand is a geometry and the right-hand operands a float and a boolean, returns a geometry corresponding to the left-hand operand (geometry, agent, point) enlarged by the first right-hand operand (distance), single sided is the boolean is true",
					examples = { @example (
							value = "line([{10,10}, {50,50}]) + (5, true)",
							equals = "A ploygon corresponding to the buffer generated",
							test = false) }) })
	@test ("(line([{10,10}, {50,50}]) + (5, true)).area with_precision 1 = 282.8")
	public static IShape enlarged_by(final IScope scope, final IShape g, final Double size,
			final Boolean isSingleSided) {
		if (g == null) return null;
		SpatialCommon.requireFinite(scope, size, "The buffer distance");
		BufferParameters param = new BufferParameters();
		param.setSingleSided(isSingleSided);
		Geometry gg = BufferOp.bufferOp(g.getInnerGeometry(), size, param);
		if (gg != null && !gg.isEmpty()) return GamaShapeFactory.createFrom(gg).withAttributesOf(g);
		return null;
	}

	/**
	 * Enlarged by.
	 *
	 * @param scope
	 *            the scope
	 * @param g
	 *            the g
	 * @param size
	 *            the size
	 * @return the i shape
	 */
	@no_fuzz_test ("never returns with an infinite distance")
	@operator (
			value = { IKeyword.PLUS, "buffer", "enlarged_by" },
			category = { IOperatorCategory.SPATIAL, IOperatorCategory.SP_TRANSFORMATIONS },
			concept = {})
	@doc (
			usages = { @usage (
					value = "if the left-hand operand is a geometry and the right-hand operand a float, returns a geometry corresponding to the left-hand operand (geometry, agent, point) enlarged by the right-hand operand distance. The number of segments used by default is 8 and the end cap style is #round",
					examples = { @example (
							value = "circle(5) + 5",
							equals = "circle(10)",
							test = false) }) },
			special_cases = {
					"A buffer distance of 0.0 returns a copy of the original geometry (no expansion).",
					"A negative distance erodes the geometry (equivalent to reduced_by); very small geometries may collapse to an empty result." })
	@tests ({
			@test ("(circle(5) + 5).height with_precision 1 = 20.0"),
			@test ("(circle(5) + 5).location with_precision 9 = (circle(10)).location with_precision 9"),
			@test ("geometry pt <- point({50, 50}); geometry buf <- pt + 10.0; buf.area > 0"),
			// A circle of radius 10 has area ~314
			@test ("geometry pt2 <- point({50, 50}); geometry buf2 <- pt2 + 10.0; (buf2.area > 310.0 and buf2.area < 320.0)")
	})
	public static IShape enlarged_by(final IScope scope, final IShape g, final Double size) {
		if (g == null) return null;
		SpatialCommon.requireFinite(scope, size, "The buffer distance");
		// Unwrap agent geometries so `self + d` / `agent - d` also stay on the exact O(1) parametric path.
		final IShape geom = g.getGeometry();
		if (geom instanceof gama.core.geometry.GamaCircleShape c && c.isExactCircle()) {
			final double newR = c.getRadius() + size;
			if (newR <= 0.0) return null;
			return new gama.core.geometry.GamaCircleShape(c.getCx(), c.getCy(), c.getCz(), newR).withAttributesOf(g);
		}
		if (size > 0.0
				&& (geom instanceof IPoint || geom instanceof gama.core.geometry.GamaPointShape ps && ps.isExactPoint())) {
			final IPoint loc = geom.getLocation();
			return GamaShapeFactory.buildCircle(size, loc).withAttributesOf(g);
		}
		if (size < 0.0 && geom instanceof gama.core.geometry.GamaRectangleShape r && r.isExactRectangle()) {
			final double nMinX = r.getMinX() - size;
			final double nMaxX = r.getMaxX() + size;
			final double nMinY = r.getMinY() - size;
			final double nMaxY = r.getMaxY() + size;
			if (nMinX >= nMaxX || nMinY >= nMaxY) return null;
			return gama.core.geometry.GamaRectangleShape.fromBounds(nMinX, nMaxX, nMinY, nMaxY, r.getCenterZ())
					.withAttributesOf(g);
		}
		final Geometry inner = g.getInnerGeometry();
		final Geometry gg = size > 0.0
				? GeometryUtils.fastRoundBuffer(inner, size, BufferParameters.DEFAULT_QUADRANT_SEGMENTS)
				: inner.buffer(size);
		if (gg != null && !gg.isEmpty()) return GamaShapeFactory.createFrom(gg).withAttributesOf(g);
		return null;
	}

	/**
	 * Reduced by.
	 *
	 * @param scope
	 *            the scope
	 * @param g
	 *            the g
	 * @param size
	 *            the size
	 * @return the i shape
	 */
	@operator (
			value = { "-", "reduced_by" },
			category = { IOperatorCategory.SPATIAL, IOperatorCategory.SP_TRANSFORMATIONS },
			concept = { IConcept.GEOMETRY, IConcept.SPATIAL_COMPUTATION, IConcept.SPATIAL_TRANSFORMATION })
	@doc (
			usages = { @usage (
					value = "if the left-hand operand is a geometry and the right-hand operand a float, returns a geometry corresponding to the left-hand operand (geometry, agent, point) reduced by the right-hand operand distance",
					examples = { @example (
							value = "shape - 5",
							equals = "a geometry corresponding to the geometry of the agent applying the operator reduced by a distance of 5",
							test = false) }) })
	@test ("(square(20) - 5).area = 100.0")
	public static IShape reduced_by(final IScope scope, final IShape g, final Double size) {
		if (g == null) return null;
		return enlarged_by(scope, g, -size);
	}

	/**
	 * @throws GamaRuntimeException
	 *             Apply a rotation (of a given angle) to the agent geometry
	 *
	 * @param args
	 *            : angle --: double, degree
	 *
	 */
	@operator (
			value = "rotated_by",
			category = { IOperatorCategory.SPATIAL, IOperatorCategory.SP_TRANSFORMATIONS },
			concept = { IConcept.GEOMETRY, IConcept.SPATIAL_COMPUTATION, IConcept.SPATIAL_TRANSFORMATION })
	@doc (
			value = "A geometry resulting from the application of a rotation by the right-hand operand angle (degree) to the left-hand operand (geometry, agent, point)",
			masterDoc = true,
			examples = { @example (
					value = "self rotated_by 45",
					equals = "the geometry resulting from a 45 degrees rotation to the geometry of the agent applying the operator.",
					test = false) },
			usages = @usage ("rotated_by is equivalent to transformed_by with a matrix built by rotation_matrix: geometry rotated_by a is equivalent to geometry transformed_by rotation_matrix(a)."),
			see = { "transformed_by", "translated_by", "rotation_matrix" })
	@test ("(( square(5) rotated_by 45).width with_precision 2 = 7.07)")
	public static IShape rotated_by(final IScope scope, final IShape g1, final Double angle) {
		if (g1 == null) return null;
		SpatialCommon.requireFinite(scope, angle, "The rotation angle");
		return GamaShapeFactory.createFrom(g1).withRotation(new AxisAngle(angle));
	}

	private static final double[][] H_FLIP = { { -1, 0, 0, 0 }, { 0, 1, 0, 0 }, { 0, 0, 1, 0 }, { 0, 0, 0, 1 } };

	private static final double[][] V_FLIP = { { 1, 0, 0, 0 }, { 0, -1, 0, 0 }, { 0, 0, 1, 0 }, { 0, 0, 0, 1 } };

	/**
	 * Applies a 4x4 homogeneous matrix to a copy of the shape, around the center of its bounding box (the translation part
	 * of the matrix is then applied). The predefined properties of the shape (depth, 3D type: sphere, cone, etc.) are
	 * kept, adapted to the transformation, or lost when the transformation is not compatible with them (shear).
	 */
	private static IShape applyMatrix(final IScope scope, final IShape g, final double[][] m) {
		if (g == null) return null;
		final IShape result = GamaShapeFactory.createFrom(g);
		final Geometry geom = result.getInnerGeometry().copy();
		result.setInnerGeometry(geom);
		result.copyShapeAttributesFrom(g);
		final IEnvelope env = g.getEnvelope();
		final double px = (env.getMinX() + env.getMaxX()) / 2, py = (env.getMinY() + env.getMaxY()) / 2;
		final IPoint location = requireLocation(scope, g);
		final double pz = Double.isNaN(location.getZ()) ? 0 : location.getZ();
		GeometryUtils.applyCoordinateFilter(geom, (final Coordinate c) -> {
			final double x = c.x - px, y = c.y - py, z = (Double.isNaN(c.z) ? 0 : c.z) - pz;
			final double nx = m[0][0] * x + m[0][1] * y + m[0][2] * z + m[0][3] + px;
			final double ny = m[1][0] * x + m[1][1] * y + m[1][2] * z + m[1][3] + py;
			final double nz = m[2][0] * x + m[2][1] * y + m[2][2] * z + m[2][3] + pz;
			c.x = nx;
			c.y = ny;
			if (!Double.isNaN(c.z) || nz != 0) { c.z = nz; }
		});
		geom.geometryChanged();
		final Double depth = g.getDepth();
		if (depth != null) {
			final double zScale = Math.sqrt(m[0][2] * m[0][2] + m[1][2] * m[1][2] + m[2][2] * m[2][2]);
			result.setDepth(depth * zScale * (m[2][2] < 0 ? -1 : 1));
		}
		if (isShear(m)) { result.losePredefinedProperty(); }
		return result;
	}

	private static IPoint requireLocation(final IScope scope, final IShape shape) {
		final IPoint location = shape.getLocation();
		if (location == null) throw GamaRuntimeException.error("The shape location must not be nil", scope);
		return location;
	}

	private static boolean isShear(final double[][] m) {
		for (int i = 0; i < 3; i++) {
			for (int j = i + 1; j < 3; j++) {
				double dot = 0, ni = 0, nj = 0;
				for (int k = 0; k < 3; k++) {
					dot += m[k][i] * m[k][j];
					ni += m[k][i] * m[k][i];
					nj += m[k][j] * m[k][j];
				}
				if (Math.abs(dot) > 1e-9 * Math.sqrt(ni * nj)) return true;
			}
		}
		return false;
	}

	private static double[][] toHomogeneous(final IScope scope, final IMatrix<?> matrix) {
		final int n = matrix.getRows(scope);
		if (n != matrix.getCols(scope) || n < 2 || n > 4) throw GamaRuntimeException.error(
				"A transformation matrix must be a 2x2, 3x3 (2D homogeneous) or 4x4 (3D homogeneous) matrix", scope);
		final double[][] m = { { 1, 0, 0, 0 }, { 0, 1, 0, 0 }, { 0, 0, 1, 0 }, { 0, 0, 0, 1 } };
		for (int r = 0; r < n; r++) {
			for (int c = 0; c < n; c++) {
				final Object o = matrix.get(scope, c, r);
				if (!(o instanceof Number)) throw GamaRuntimeException
						.error("A transformation matrix must only contain numbers", scope);
				final double v = ((Number) o).doubleValue();
				if (n == 3 && (r == 2 || c == 2)) {
					// 3x3 matrices are 2D homogeneous: [a b tx; c d ty; 0 0 1]
					if (r < 2) { m[r][3] = v; }
				} else {
					m[r][c] = v;
				}
			}
		}
		return m;
	}

	private static IMatrix<Double> fill(final IScope scope, final double[][] m) {
		final IMatrix<Double> result = GamaMatrixFactory.createFloatMatrix(m.length, m.length);
		for (int r = 0; r < m.length; r++) {
			for (int c = 0; c < m.length; c++) { result.set(scope, c, r, m[r][c]); }
		}
		return result;
	}

	@operator (
			value = "rotation_matrix",
			category = { IOperatorCategory.SPATIAL, IOperatorCategory.SP_TRANSFORMATIONS },
			concept = { IConcept.SPATIAL_COMPUTATION, IConcept.SPATIAL_TRANSFORMATION })
	@doc (
			value = "A 3x3 (2D homogeneous) matrix representing a rotation by the operand angle (in degrees) around the z axis. "
					+ "It can be used with transformed_by. geometry transformed_by rotation_matrix(a) is equivalent to geometry rotated_by a.",
			examples = { @example (
					value = "square(10) transformed_by rotation_matrix(45)",
					equals = "the same geometry as square(10) rotated_by 45",
					test = false) },
			see = { "transformed_by", "rotated_by", "scale_matrix" })
	@no_test
	public static IMatrix<Double> rotation_matrix(final IScope scope, final Double angle) {
		return rotation_matrix(scope, angle, null);
	}

	@operator (
			value = "rotation_matrix",
			category = { IOperatorCategory.SPATIAL, IOperatorCategory.SP_TRANSFORMATIONS },
			concept = { IConcept.SPATIAL_COMPUTATION, IConcept.SPATIAL_TRANSFORMATION })
	@doc (
			value = "A 4x4 (3D homogeneous) matrix representing a rotation by the first operand angle (in degrees) around the "
					+ "axis (vector) given by the second operand. It can be used with transformed_by. "
					+ "geometry transformed_by rotation_matrix(a, v) is equivalent to geometry rotated_by (a::v).",
			examples = { @example (
					value = "pyramid(10) transformed_by rotation_matrix(45, {1,0,0})",
					equals = "the same geometry as pyramid(10) rotated_by (45::{1,0,0})",
					test = false) },
			see = { "transformed_by", "rotated_by", "scale_matrix" })
	@no_test
	public static IMatrix<Double> rotation_matrix(final IScope scope, final Double angle, final IPoint axis) {
		return fill(scope, rotationArray(angle, axis));
	}

	/** Same orientation convention as rotated_by (the y axis points downwards in GAMA). */
	private static double[][] rotationArray(final Double angle, final IPoint axis) {
		final double[][] m = { { 1, 0, 0, 0 }, { 0, 1, 0, 0 }, { 0, 0, 1, 0 }, { 0, 0, 0, 1 } };
		final AxisAngle aa = new AxisAngle(axis, angle == null ? 0 : angle);
		final double norm = Math.sqrt(aa.axis().getX() * aa.axis().getX() + aa.axis().getY() * aa.axis().getY()
				+ aa.axis().getZ() * aa.axis().getZ());
		if (norm > 0) {
			final double x = aa.axis().getX() / norm, y = aa.axis().getY() / norm, z = aa.axis().getZ() / norm;
			final double rad = -Math.toRadians(aa.getAngle()), c = Math.cos(rad), s = Math.sin(rad), t = 1 - c;
			m[0][0] = t * x * x + c;
			m[0][1] = t * x * y - s * z;
			m[0][2] = t * x * z + s * y;
			m[1][0] = t * x * y + s * z;
			m[1][1] = t * y * y + c;
			m[1][2] = t * y * z - s * x;
			m[2][0] = t * x * z - s * y;
			m[2][1] = t * y * z + s * x;
			m[2][2] = t * z * z + c;
		}
		return m;
	}

	@operator (
			value = "scale_matrix",
			category = { IOperatorCategory.SPATIAL, IOperatorCategory.SP_TRANSFORMATIONS },
			concept = { IConcept.SPATIAL_COMPUTATION, IConcept.SPATIAL_TRANSFORMATION })
	@doc (
			value = "A 3x3 (2D homogeneous) matrix representing a uniform scaling by the operand coefficient. "
					+ "It can be used with transformed_by. geometry transformed_by scale_matrix(k) is equivalent to geometry scaled_by k.",
			examples = { @example (
					value = "circle(10) transformed_by scale_matrix(2)",
					equals = "the same geometry as circle(10) scaled_by 2",
					test = false) },
			see = { "transformed_by", "scaled_by", "rotation_matrix" })
	@no_test
	public static IMatrix<Double> scale_matrix(final IScope scope, final Double coefficient) {
		final double k = coefficient == null ? 1 : coefficient;
		return fill(scope, new double[][] { { k, 0, 0 }, { 0, k, 0 }, { 0, 0, 1 } });
	}

	@operator (
			value = "scale_matrix",
			category = { IOperatorCategory.SPATIAL, IOperatorCategory.SP_TRANSFORMATIONS },
			concept = { IConcept.SPATIAL_COMPUTATION, IConcept.SPATIAL_TRANSFORMATION })
	@doc (
			value = "A 4x4 (3D homogeneous) matrix representing a scaling by the operand point coefficients along the x, y and z axes "
					+ "(a negative coefficient produces a flip). It can be used with transformed_by. "
					+ "geometry transformed_by scale_matrix({kx,ky,kz}) is equivalent to geometry scaled_by {kx,ky,kz}.",
			examples = { @example (
					value = "box(10) transformed_by scale_matrix({2,1,0.5})",
					equals = "the same geometry as box(10) scaled_by {2,1,0.5}",
					test = false) },
			see = { "transformed_by", "scaled_by", "rotation_matrix" })
	@no_test
	public static IMatrix<Double> scale_matrix(final IScope scope, final IPoint coefficients) {
		final double x = coefficients == null ? 1 : coefficients.getX(), y = coefficients == null ? 1 : coefficients.getY(),
				z = coefficients == null || Double.isNaN(coefficients.getZ()) ? 1 : coefficients.getZ();
		return fill(scope, new double[][] { { x, 0, 0, 0 }, { 0, y, 0, 0 }, { 0, 0, z, 0 }, { 0, 0, 0, 1 } });
	}

	@operator (
			value = "transformed_by",
			category = { IOperatorCategory.SPATIAL, IOperatorCategory.SP_TRANSFORMATIONS },
			concept = { IConcept.GEOMETRY, IConcept.SPATIAL_COMPUTATION, IConcept.SPATIAL_TRANSFORMATION })
	@doc (
			value = "A geometry resulting from the application of a transformation matrix to the left-hand operand "
					+ "(geometry, agent, point). The matrix can be a 2x2 (linear, in x and y), a 3x3 (2D homogeneous: "
					+ "[a b tx; c d ty; 0 0 1]) or a 4x4 (3D homogeneous) matrix. The transformation is applied around the "
					+ "center of the bounding box of the geometry, which is preserved unless the matrix includes a translation. Rotations, "
					+ "flips and scalings keep the predefined 3D properties (sphere, cone, cube, etc.) of the geometry, "
					+ "which are lost for shear transformations.",
			examples = { @example (
					value = "square(10) transformed_by matrix([[-1,0],[0,1]])",
					equals = "the horizontal mirror image of the square",
					test = false) },
			see = { "horizontal_flip", "vertical_flip", "rotation_matrix", "scale_matrix", "rotated_by", "scaled_by",
					"translated_by" })
	@no_test
	public static IShape transformed_by(final IScope scope, final IShape g, final IMatrix<?> matrix) {
		if (g == null) return null;
		return applyMatrix(scope, g, toHomogeneous(scope, matrix));
	}

	@operator (
			value = "horizontal_flip",
			category = { IOperatorCategory.SPATIAL, IOperatorCategory.SP_TRANSFORMATIONS },
			concept = { IConcept.GEOMETRY, IConcept.SPATIAL_COMPUTATION, IConcept.SPATIAL_TRANSFORMATION })
	@doc (
			value = "A geometry resulting from the mirroring of the operand (geometry, agent, point) along its vertical central axis (left becomes right). The location of the geometry is preserved.",
			examples = { @example (
					value = "horizontal_flip(polyline([{0,0},{10,0},{10,5}]))",
					equals = "a polyline from {10,0} to {0,0} to {0,5}",
					test = false) },
			see = { "vertical_flip", "rotated_by" })
	@test ("horizontal_flip(polyline([{0,0},{10,0},{10,5}])).points[0] = {10,0}")
	public static IShape horizontal_flip(final IScope scope, final IShape g) {
		return applyMatrix(scope, g, H_FLIP);
	}

	@operator (
			value = "vertical_flip",
			category = { IOperatorCategory.SPATIAL, IOperatorCategory.SP_TRANSFORMATIONS },
			concept = { IConcept.GEOMETRY, IConcept.SPATIAL_COMPUTATION, IConcept.SPATIAL_TRANSFORMATION })
	@doc (
			value = "A geometry resulting from the mirroring of the operand (geometry, agent, point) along its horizontal central axis (top becomes bottom). The location of the geometry is preserved.",
			examples = { @example (
					value = "vertical_flip(polyline([{0,0},{10,0},{10,5}]))",
					equals = "a polyline from {0,5} to {10,5} to {10,0}",
					test = false) },
			see = { "horizontal_flip", "rotated_by" })
	@test ("vertical_flip(polyline([{0,0},{10,0},{10,5}])).points[0] = {0,5}")
	public static IShape vertical_flip(final IScope scope, final IShape g) {
		return applyMatrix(scope, g, V_FLIP);
	}

	/**
	 * Inverse rotation.
	 *
	 * @param scope
	 *            the scope
	 * @param rotation
	 *            the rotation
	 * @return the gama pair
	 */
	@operator (
			value = "inverse_rotation",
			category = { IOperatorCategory.SPATIAL, IOperatorCategory.SP_TRANSFORMATIONS },
			concept = { IConcept.SPATIAL_COMPUTATION, IConcept.SPATIAL_TRANSFORMATION })
	@doc (
			value = "The inverse rotation. It is a rotation around the same axis with the opposite angle.",
			masterDoc = true,
			examples = { @example (
					value = "inverse_rotation(38.0::{1,1,1})",
					equals = "-38.0::{1,1,1}",
					test = false) },
			see = { "rotation_composition, normalized_rotation" })
	@test ("inverse_rotation(38.0::{1,1,1}) = (-38.0::{1,1,1})")
	public static IPair<Double, IPoint> inverse_rotation(final IScope scope, final IPair<Double, IPoint> rotation) {
		final IPair<Double, IPoint> rot = requireRotation(scope, rotation);
		return GamaPairFactory.createWith(-rot.key(), rot.value(), Types.FLOAT, Types.POINT);
	}

	private static IPair<Double, IPoint> requireRotation(final IScope scope, final Object rotation) {
		if (!(rotation instanceof IPair<?, ?> pair) || !(pair.key() instanceof Number)
				|| !(pair.value() instanceof IPoint))
			throw GamaRuntimeException.error("A rotation must be a non-nil angle::axis pair (number::point)", scope);
		final double angle = ((Number) pair.key()).doubleValue();
		final IPoint axis = (IPoint) pair.value();
		SpatialCommon.requireFinite(scope, angle, "The rotation angle");
		SpatialCommon.requireFinitePoint(scope, axis, "The rotation axis");
		return GamaPairFactory.createWith(angle, axis, Types.FLOAT, Types.POINT);
	}

	/**
	 * Normalized rotation.
	 *
	 * @param scope
	 *            the scope
	 * @param rotation
	 *            the rotation
	 * @return the gama pair
	 */
	@operator (
			value = "normalized_rotation",
			content_type = IType.POINT,
			index_type = IType.FLOAT,
			type = IType.PAIR,
			category = { IOperatorCategory.SPATIAL, IOperatorCategory.SP_TRANSFORMATIONS },
			concept = { IConcept.SPATIAL_COMPUTATION, IConcept.SPATIAL_TRANSFORMATION })
	@doc (
			value = "The rotation normalized according to Euler formalism with a positive angle, such that each rotation has a unique set of parameters (positive angle, normalize axis rotation).",
			special_cases = { "A rotation must be a non-nil number::point pair with finite components and a non-zero axis; invalid rotations raise an error." },
			masterDoc = true,
			examples = { @example (
					value = "normalized_rotation(-38.0::{1,1,1})",
					equals = "38.0::{-0.5773502691896258,-0.5773502691896258,-0.5773502691896258}",
					test = false) },
			see = { "rotation_composition, inverse_rotation" })
	@test ("normalized_rotation(-38::{1,1,1})=(38.0::{-0.5773502691896258,-0.5773502691896258,-0.5773502691896258})")
	public static IPair<Double, IPoint> normalized_rotation(final IScope scope, final IPair rotation) {
		final IPair<Double, IPoint> rot = requireRotation(scope, rotation);
		final IPoint axis = rot.value();

		final double norm = axis.norm();
		if (norm == 0) throw GamaRuntimeException.error("The rotation axis must not be zero", scope);
		final double signum = Math.signum(rot.key());
		axis.setLocation(signum * axis.getX() / norm, signum * axis.getY() / norm, signum * axis.getZ() / norm);
		return GamaPairFactory.createWith(signum * rot.key(), axis, Types.FLOAT, Types.POINT);
	}

	/**
	 * Rotation composition.
	 *
	 * @param scope
	 *            the scope
	 * @param rotation_list
	 *            the rotation list
	 * @return the gama pair
	 */
	@operator (
			value = "rotation_composition",
			content_type = IType.POINT,
			index_type = IType.FLOAT,
			type = IType.PAIR,
			category = { IOperatorCategory.SPATIAL, IOperatorCategory.SP_TRANSFORMATIONS },
			concept = { IConcept.SPATIAL_COMPUTATION, IConcept.SPATIAL_TRANSFORMATION })
	@doc (
			value = "The rotation resulting from the composition of the rotations in the list. Rotations will be applied in the order of the list: if R=[R1,...,Rn], Rx = Rn...R1x. Angles are in degrees.",
			special_cases = { "The list must be non-nil and contain only non-nil number::point pairs with finite components; invalid rotations raise an error." },
			masterDoc = true,
			examples = { @example (
					value = "rotation_composition([38.0::{1,1,1},90.0::{1,0,0}])",
					equals = "115.22128507898105::{0.9491582126366207,0.31479943993669307,-0.0}",
					test = false) },
			see = { "inverse_rotation" })
	// public static IPair<Double, IPoint> rotation_composition(final IScope scope,
	// final GamaList<IPair<Double, IPoint>> rotation_list) {
	// Rotation3D rotation = new Rotation3D(GamaPointFactory.create(1, 0, 0), 0.0);
	// for (IPair<Double, IPoint> rot : rotation_list) {
	// rotation = rotation.applyTo(new Rotation3D(rot.value, 2 * Math.PI / 360 * rot.key));
	// }
	// return new IPair(180 / Math.PI * rotation.getAngle(), rotation.getAxis(), Types.FLOAT, Types.POINT);
	// }
	@test ("normalized_rotation(rotation_composition(38.0::{1,1,1},90.0::{1,0,0}))=normalized_rotation(115.22128507898105::{0.9491582126366207,0.0,0.31479943993669307})")
	public static IPair<Double, IPoint> rotation_composition(final IScope scope, final IList<IPair> rotation_list) {
		if (rotation_list == null) throw GamaRuntimeException.error("The list of rotations must not be nil", scope);
		// Precompute the degree-to-radians factor to avoid recomputing it per iteration
		final double DEG_TO_RAD = Math.PI / 180.0;
		Rotation3D rotation = new Rotation3D(GamaPointFactory.create(1, 0, 0), 0.0);
		for (final Object element : rotation_list) {
			final IPair<Double, IPoint> rot = requireRotation(scope, element);
			rotation = rotation.applyTo(new Rotation3D(rot.value(), DEG_TO_RAD * rot.key()));
		}
		return GamaPairFactory.createWith(180 / Math.PI * rotation.getAngle(), rotation.getAxis(), Types.FLOAT,
				Types.POINT);
	}
	
	

	/**
	 * Rotated by.
	 *
	 * @param scope
	 *            the scope
	 * @param g1
	 *            the g 1
	 * @param rotation
	 *            the rotation
	 * @param vector
	 *            the vector
	 * @return the i shape
	 */
	@operator (
			value = "rotated_by",
			category = { IOperatorCategory.SPATIAL, IOperatorCategory.SP_TRANSFORMATIONS },
			concept = { IConcept.GEOMETRY, IConcept.SPATIAL_COMPUTATION, IConcept.SPATIAL_TRANSFORMATION })
	@doc (
			value = "A geometry resulting from the application of a rotation by the operand angles (degree)"
					+ " along the operand axis (last operand) to the left-hand operand (geometry, agent, point)",
			masterDoc = true,
			examples = { @example (
					value = "rotated_by(pyramid(10),45.0, {1,0,0})",
					equals = "the geometry resulting from a 45 degrees rotation along the {1,0,0} vector to the geometry of "
							+ "the agent applying the operator.",
					test = false) },
			see = { "transformed_by", "translated_by" })
	@no_test
	public static IShape rotated_by(final IScope scope, final IShape g1, final Double rotation, final IPoint vector) {
		if (g1 == null) return null;
		if (vector == null) throw GamaRuntimeException.error("The rotation axis must not be nil", scope);
		SpatialCommon.requireFinite(scope, rotation, "The rotation angle");
		if (vector.getX() == 0d && vector.getY() == 0d && vector.getZ() == 0d) return g1;
		return GamaShapeFactory.createFrom(g1).withRotation(new AxisAngle(vector, rotation))
				.withLocation(requireLocation(scope, g1));
	}

	/**
	 * Rotated by.
	 *
	 * @param scope
	 *            the scope
	 * @param p1
	 *            the p 1
	 * @param rotation
	 *            the rotation
	 * @return the gama point
	 */
	@operator (
			value = "rotated_by",
			category = { IOperatorCategory.SPATIAL, IOperatorCategory.SP_TRANSFORMATIONS },
			concept = {})
	@doc (
			usages = {
					@usage ("When used  with a  point and  a pair angle::point, it returns a point resulting from the application of the right-hand rotation operand (angles in degree)"
							+ " to the left-hand operand point") })
	@no_test
	public static IPoint rotated_by(final IScope scope, final IPoint p1, final IPair rotation) {
		if (p1 == null) return null;
		final IPair<Double, IPoint> rot = (IPair<Double, IPoint>) GamaType.from(Types.PAIR, Types.FLOAT, Types.POINT)
				.cast(scope, rotation, null, false);
		if (rot == null || rot.key() == null || rot.value() == null)
			throw GamaRuntimeException.error("The rotation must contain a non-nil angle and axis", scope);
		final IPoint p2 = GamaPointFactory.create(p1);
		new Rotation3D(rot.value(), Math.PI / 180.0 * rot.key()).applyTo(p2);
		return p2;
	}

	/**
	 * Rotated by.
	 *
	 * @param scope
	 *            the scope
	 * @param g1
	 *            the g 1
	 * @param rotation
	 *            the rotation
	 * @return the i shape
	 */
	@operator (
			value = "rotated_by",
			category = { IOperatorCategory.SPATIAL, IOperatorCategory.SP_TRANSFORMATIONS },
			concept = { IConcept.GEOMETRY, IConcept.SPATIAL_COMPUTATION, IConcept.SPATIAL_TRANSFORMATION })
	@doc (
			examples = { @example (
					value = "rotated_by(pyramid(10),45.0::{1,0,0})",
					equals = "the geometry resulting from a 45 degrees rotation along the {1,0,0} vector to the geometry of "
							+ "the agent applying the operator.",
					test = false) },
			see = { "transformed_by", "translated_by" })
	@no_test
	public static IShape rotated_by(final IScope scope, final IShape g1, final IPair rotation) {
		final IPair<Double, IPoint> rot = (IPair<Double, IPoint>) GamaType.from(Types.PAIR, Types.FLOAT, Types.POINT)
				.cast(scope, rotation, null, false);
		if (g1 == null || rot == null) return null;
		if (rot.key() == null || rot.value() == null)
			throw GamaRuntimeException.error("The rotation must contain a non-nil angle and axis", scope);
		return GamaShapeFactory.createFrom(g1).withRotation(new AxisAngle(rot.value(), rot.key()))
				.withLocation(requireLocation(scope, g1));
	}

	/**
	 * Rotated by.
	 *
	 * @param scope
	 *            the scope
	 * @param g1
	 *            the g 1
	 * @param angle
	 *            the angle
	 * @return the i shape
	 */
	@operator (
			value = "rotated_by",
			category = { IOperatorCategory.SPATIAL, IOperatorCategory.SP_TRANSFORMATIONS },
			concept = {})
	@doc (
			usages = { @usage ("the right-hand operand representing  the angle can be a float or an integer") })
	@no_test
	@tests ({
			@test ("geometry bar <- rectangle(10, 2) at_location {5, 5}; geometry upright <- bar rotated_by 90; upright.width = 2.0"),
			@test ("geometry bar2 <- rectangle(10, 2) at_location {5, 5}; geometry upright2 <- bar2 rotated_by 90; upright2.height = 10.0"),
			// a rotation keeps the area and the location
			@test ("geometry bar3 <- rectangle(10, 2) at_location {5, 5}; geometry upright3 <- bar3 rotated_by 90; upright3.area = 20.0"),
			@test ("geometry bar4 <- rectangle(10, 2) at_location {5, 5}; geometry upright4 <- bar4 rotated_by 90; upright4.location = {5, 5}"),
			@test ("geometry bar5 <- rectangle(10, 2) at_location {5, 5}; (bar5 rotated_by 360).width = 10.0")
	})
	public static IShape rotated_by(final IScope scope, final IShape g1, final Integer angle) {
		if (g1 == null) return null;
		if (angle == null) return g1.copy(scope);
		// if ( g1.isPoint() ) { return g1.copy(scope); }
		return GamaShapeFactory.createFrom(g1).withRotation(new AxisAngle(angle.doubleValue()));

	}

	/**
	 * @throws GamaRuntimeException
	 *             Apply a affinite operation (of a given coefficient and angle)to the agent geometry. Angle is given by
	 *             the point.x ; Coefficient by the point.y
	 *
	 * @param args
	 *            : coefficient --: double; angle --: double, rad
	 *
	 */
	@operator (
			value = "transformed_by",
			category = { IOperatorCategory.SPATIAL, IOperatorCategory.SP_TRANSFORMATIONS },
			concept = { IConcept.GEOMETRY, IConcept.SPATIAL_COMPUTATION, IConcept.SPATIAL_TRANSFORMATION })
	@doc (
			value = "A geometry resulting from the application of a rotation and a scaling (right-operand : "
					+ "point {angle(degree), scale factor} of the left-hand operand (geometry, agent, point)",
			examples = { @example (
					value = "self transformed_by {45, 0.5}",
					equals = "the geometry resulting from 45 degrees rotation and 50% scaling of the geometry "
							+ "of the agent applying the operator.",
					test = false) },
			see = { "rotated_by", "translated_by" })
	@no_test
	public static IShape transformed_by(final IScope scope, final IShape g, final IPoint p) {
		if (g == null) return null;
		if (p == null) throw GamaRuntimeException.error("The transformation vector must not be nil", scope);
		return scaled_by(scope, rotated_by(scope, g, p.getX()), p.getY());
	}

	/**
	 * @throws GamaRuntimeException
	 *             Apply a translation operation (vector (dx, dy)) to the agent geometry
	 *
	 * @param args
	 *            : dx --: double; dy --: double
	 *
	 */
	@operator (
			value = "translated_by",
			category = { IOperatorCategory.SPATIAL, IOperatorCategory.SP_TRANSFORMATIONS },
			concept = { IConcept.GEOMETRY, IConcept.SPATIAL_COMPUTATION, IConcept.SPATIAL_TRANSFORMATION })
	@doc (
			value = "A geometry resulting from the application of a translation by the right-hand operand distance to the left-hand operand (geometry, agent, point)",
			examples = { @example (
					value = "self translated_by {10,10,10}",
					equals = "the geometry resulting from applying the translation to the left-hand geometry (or agent).",
					test = false) },
			see = { "rotated_by", "transformed_by" })
	@no_test
	@tests ({
			@test ("geometry rect <- rectangle(10, 5) at_location {0, 0}; geometry trans <- rect translated_by {10, 10}; trans.location = {10, 10}")
	})
	public static IShape translated_by(final IScope scope, final IShape g, final IPoint p) throws GamaRuntimeException {
		if (g == null) return null;
		if (p == null) throw GamaRuntimeException.error("The translation vector must not be nil", scope);
		return at_location(scope, g, requireLocation(scope, g).plus(p));
	}

	/**
	 * At location.
	 *
	 * @param scope
	 *            the scope
	 * @param g
	 *            the g
	 * @param p
	 *            the p
	 * @return the i shape
	 * @throws GamaRuntimeException
	 *             the gama runtime exception
	 */
	@operator (
			value = { "at_location", "translated_to" },
			category = { IOperatorCategory.SPATIAL, IOperatorCategory.SP_TRANSFORMATIONS },
			concept = { IConcept.GEOMETRY, IConcept.SPATIAL_COMPUTATION, IConcept.SPATIAL_TRANSFORMATION,
					IConcept.AGENT_LOCATION })
	@doc (
			value = "A geometry resulting from the tran of a translation to the right-hand operand point of the left-hand operand (geometry, agent, point)",
			examples = { @example (
					value = "self at_location {10, 20}",
					equals = "the geometry resulting from a translation to the location {10, 20} of the left-hand geometry (or agent).",
					test = false),
					@example (
							value = " (box({10, 10 , 5}) at_location point(50,50,0)).location.x",
							equals = "50.0",
							returnType = "float") })
	public static IShape at_location(final IScope scope, final IShape g, final IPoint p) throws GamaRuntimeException {
		if (g == null) return null;
		SpatialCommon.requireFinitePoint(scope, p, "The target location");
		return GamaShapeFactory.createFrom(g).withLocation(p);
	}

	/**
	 * Without holes.
	 *
	 * @param scope
	 *            the scope
	 * @param g
	 *            the g
	 * @return the i shape
	 */
	@operator (
			value = { "without_holes", "solid" },
			category = { IOperatorCategory.SPATIAL, IOperatorCategory.SP_TRANSFORMATIONS },
			concept = { IConcept.GEOMETRY, IConcept.SPATIAL_COMPUTATION, IConcept.SPATIAL_TRANSFORMATION,
					IConcept.AGENT_LOCATION })
	@doc (
			value = "A geometry corresponding to the operand geometry (geometry, agent, point) without its holes",
			examples = { @example (
					value = "solid(self)",
					equals = "the geometry corresponding to the geometry of the agent applying the operator without "
							+ "its holes.",
					test = false),
					@example (
							value = "without_holes(polygon([{0,50}, {0,0}, {50,0}, {50,50}, {0,50}]) - square(10) at_location {10,10}).area",
							equals = "2500.0",
							returnType = "float") })
	public static IShape without_holes(final IScope scope, final IShape g) {
		if (g == null) return null;
		final Geometry geom = g.getInnerGeometry();
		final org.locationtech.jts.geom.GeometryFactory gf = GeometryUtils.getGeometryFactory();
		Geometry result = geom;
		if (geom instanceof Polygon poly) {
			result = gf.createPolygon(gf.createLinearRing(poly.getExteriorRing().getCoordinates()), null);
		} else if (geom instanceof MultiPolygon mp) {
			final Polygon[] polys = new Polygon[mp.getNumGeometries()];
			for (int i = 0; i < polys.length; i++) {
				final Polygon p = (Polygon) mp.getGeometryN(i);
				polys[i] = gf.createPolygon(gf.createLinearRing(p.getExteriorRing().getCoordinates()), null);
			}
			result = gf.createMultiPolygon(polys);
		}
		return GamaShapeFactory.createFrom(result).withAttributesOf(g);
	}

	/**
	 * Skeletonize.
	 *
	 * @param scope
	 *            the scope
	 * @param g
	 *            the g
	 * @param clippingTolerance
	 *            the clipping tolerance
	 * @param triangulationTolerance
	 *            the triangulation tolerance
	 * @return the i list
	 */
	@operator (
			value = "skeletonize",
			content_type = IType.GEOMETRY,
			category = { IOperatorCategory.SPATIAL, IOperatorCategory.SP_TRANSFORMATIONS },
			concept = { IConcept.GEOMETRY, IConcept.SPATIAL_COMPUTATION, IConcept.SPATIAL_TRANSFORMATION })
	@doc (
			usages = {
					@usage ("It can be used with 2 additional float operands: the tolerances for the clipping and for the triangulation") })
	@no_test
	public static IList<IShape> skeletonize(final IScope scope, final IShape g, final Double clippingTolerance,
			final Double triangulationTolerance) {
		SpatialCommon.requireGeometry(scope, g);
		final List<LineString> netw =
				squeletisation(scope, g.getInnerGeometry(), triangulationTolerance, clippingTolerance, false);
		final IList<IShape> geoms = GamaListFactory.create(Types.GEOMETRY);
		for (final LineString ls : netw) { geoms.add(GamaShapeFactory.createFrom(ls)); }
		return geoms;
	}

	/**
	 * Skeletonize.
	 *
	 * @param scope
	 *            the scope
	 * @param g
	 *            the g
	 * @param clippingTolerance
	 *            the clipping tolerance
	 * @param triangulationTolerance
	 *            the triangulation tolerance
	 * @param approxiClipping
	 *            the approxi clipping
	 * @return the i list
	 */
	@operator (
			value = "skeletonize",
			content_type = IType.GEOMETRY,
			category = { IOperatorCategory.SPATIAL, IOperatorCategory.SP_TRANSFORMATIONS },
			concept = { IConcept.GEOMETRY, IConcept.SPATIAL_COMPUTATION, IConcept.SPATIAL_TRANSFORMATION })
	@doc (
			usages = {
					@usage ("It can be used with 3 additional float operands: the tolerance for the clipping, the  tolerance for the triangulation, and the approximation for the clipping.") })
	@no_test
	public static IList<IShape> skeletonize(final IScope scope, final IShape g, final Double clippingTolerance,
			final Double triangulationTolerance, final boolean approxiClipping) {
		SpatialCommon.requireGeometry(scope, g);
		final List<LineString> netw =
				squeletisation(scope, g.getInnerGeometry(), triangulationTolerance, clippingTolerance, approxiClipping);
		final IList<IShape> geoms = GamaListFactory.create(Types.GEOMETRY);
		for (final LineString ls : netw) { geoms.add(GamaShapeFactory.createFrom(ls)); }
		return geoms;
	}

	/**
	 * Skeletonize.
	 *
	 * @param scope
	 *            the scope
	 * @param g
	 *            the g
	 * @param clippingTolerance
	 *            the clipping tolerance
	 * @return the i list
	 */
	@operator (
			value = "skeletonize",
			content_type = IType.GEOMETRY,
			category = { IOperatorCategory.SPATIAL, IOperatorCategory.SP_TRANSFORMATIONS },
			concept = { IConcept.GEOMETRY, IConcept.SPATIAL_COMPUTATION, IConcept.SPATIAL_TRANSFORMATION })
	@doc (
			usages = { @usage ("It can be used with 1 additional float operand: the tolerance for the clipping.") })
	@no_test
	public static IList<IShape> skeletonize(final IScope scope, final IShape g, final Double clippingTolerance) {
		SpatialCommon.requireGeometry(scope, g);
		final List<LineString> netw = squeletisation(scope, g.getInnerGeometry(), 0.0, clippingTolerance, false);
		final IList<IShape> geoms = GamaListFactory.create(Types.GEOMETRY);
		for (final LineString ls : netw) { geoms.add(GamaShapeFactory.createFrom(ls)); }
		return geoms;
	}

	/**
	 * Skeletonize.
	 *
	 * @param scope
	 *            the scope
	 * @param g
	 *            the g
	 * @return the i list
	 */
	@operator (
			value = "skeletonize",
			content_type = IType.GEOMETRY,
			category = { IOperatorCategory.SPATIAL, IOperatorCategory.SP_TRANSFORMATIONS },
			concept = { IConcept.GEOMETRY, IConcept.SPATIAL_COMPUTATION, IConcept.SPATIAL_TRANSFORMATION })
	@doc (
			value = "A list of geometries (polylines) corresponding to the skeleton of the operand geometry (geometry, agent)",
			masterDoc = true,
			examples = { @example (
					value = "skeletonize(self)",
					equals = "the list of geometries corresponding to the skeleton of the geometry of the agent applying the operator.",
					test = false) })
	@tests ({
			@test (" // applies only to a square \n " + "length(skeletonize(square(5))) = 1"),
			@test ("geometry box <- square(10); geometry skeleton <- geometry(skeletonize(box)); skeleton != nil"),
			// The skeleton of a square is a set of line segments (multiline)
			@test ("geometry box2 <- square(10); geometry skeleton2 <- geometry(skeletonize(box2)); skeleton2.area = 0.0")
	})
	public static IList<IShape> skeletonize(final IScope scope, final IShape g) {
		SpatialCommon.requireGeometry(scope, g);
		final List<LineString> netw = squeletisation(scope, g.getInnerGeometry(), 0.0, 0.0, false);
		final IList<IShape> geoms = GamaListFactory.create(Types.GEOMETRY);
		for (final LineString ls : netw) { geoms.add(GamaShapeFactory.createFrom(ls)); }
		return geoms;
	}

	/**
	 * Squeletisation.
	 *
	 * @param scope
	 *            the scope
	 * @param geom
	 *            the geom
	 * @param toleranceTriangulation
	 *            the tolerance triangulation
	 * @param toleranceClip
	 *            the tolerance clip
	 * @param approxClipping
	 *            the approx clipping
	 * @return the list
	 */
	private static List<LineString> squeletisation(final IScope scope, final Geometry geom,
			final double toleranceTriangulation, final double toleranceClip, final boolean approxClipping) {
		final List<LineString> network = new ArrayList<>();
		final IList polys =
				GeometryUtils.triangulation(scope, geom, toleranceTriangulation, toleranceClip, approxClipping);
		final IGraph graph = Graphs.spatialLineIntersectionTriangle(scope, polys);
		final IList<IList> ccs = Graphs.connectedComponentOf(scope, graph);
		for (final IList cc : ccs) {
			if (cc.size() > 2) {
				for (final Object o : cc) {
					final IShape node = (IShape) o;
					final Coordinate[] coordsArr = GeometryUtils.extractPoints(node,
							new LinkedHashSet<>(Graphs.neighborsOf(scope, graph, node)));
					if (coordsArr != null) {
						network.add(GeometryUtils.getGeometryFactory().createLineString(coordsArr));
					}
				}
			} else if (cc.size() == 2) {
				final Coordinate[] coordsArr = GeometryUtils.extractPoints((IShape) cc.get(0), (IShape) cc.get(1));
				network.add(GeometryUtils.getGeometryFactory().createLineString(coordsArr));
			}
		}
		return network;
	}

	/**
	 * Triangulate.
	 *
	 * @param scope
	 *            the scope
	 * @param g
	 *            the g
	 * @return the i list
	 */
	@operator (
			value = { "triangulate", "to_triangles" },
			content_type = IType.GEOMETRY,
			category = { IOperatorCategory.SPATIAL, IOperatorCategory.SP_TRANSFORMATIONS },
			concept = { IConcept.GEOMETRY, IConcept.SPATIAL_COMPUTATION, IConcept.SPATIAL_TRANSFORMATION })
	@doc (
			value = "A list of geometries (triangles) corresponding to the Delaunay triangulation of the operand geometry (geometry, agent, point)",
			masterDoc = true,
			examples = { @example (
					value = "triangulate(self)",
					equals = "the list of geometries (triangles) corresponding to the Delaunay triangulation of the geometry of the agent applying the operator.",
					test = false) })
	@no_test (Reason.IMPOSSIBLE_TO_TEST)
	public static IList<IShape> triangulate(final IScope scope, final IShape g) {
		if (g == null) return null;
		return GeometryUtils.triangulation(scope, g.getInnerGeometry(), 0.0, 0.0, false);
	}

	/**
	 * Triangulate.
	 *
	 * @param scope
	 *            the scope
	 * @param g
	 *            the g
	 * @param clipTolerance
	 *            the clip tolerance
	 * @return the i list
	 */
	@operator (
			value = { "triangulate", "to_triangles" },
			content_type = IType.GEOMETRY,
			category = { IOperatorCategory.SPATIAL, IOperatorCategory.SP_TRANSFORMATIONS },
			concept = { IConcept.GEOMETRY, IConcept.SPATIAL_COMPUTATION, IConcept.SPATIAL_TRANSFORMATION })
	@doc (
			value = "A list of geometries (triangles) corresponding to the Delaunay triangulation of the operand geometry (geometry, agent, point) with the given tolerance for the clipping",
			masterDoc = true,
			examples = { @example (
					value = "triangulate(self, 0.1)",
					equals = "the list of geometries (triangles) corresponding to the Delaunay triangulation of the geometry of the agent applying the operator.",
					test = false) })
	@no_test
	public static IList<IShape> triangulate(final IScope scope, final IShape g, final Double clipTolerance) {
		if (g == null) return null;
		return GeometryUtils.triangulation(scope, g.getInnerGeometry(), 0.0, clipTolerance, false);
	}

	/**
	 * Triangulate.
	 *
	 * @param scope
	 *            the scope
	 * @param gs
	 *            the gs
	 * @return the i list
	 */
	@operator (
			value = { "triangulate", "to_triangles" },
			content_type = IType.GEOMETRY,
			category = { IOperatorCategory.SPATIAL, IOperatorCategory.SP_TRANSFORMATIONS },
			concept = { IConcept.GEOMETRY, IConcept.SPATIAL_COMPUTATION, IConcept.SPATIAL_TRANSFORMATION })
	@doc (
			value = "A list of geometries (triangles) corresponding to the Delaunay triangulation computed from the list of polylines",
			masterDoc = true,
			examples = { @example (
					value = "triangulate([line([{0,50},{100,50}]), line([{50,0},{50,100}]))",
					equals = "the list of geometries (triangles) corresponding to the Delaunay triangulation of the geometry of the agent applying the operator.",
					test = false) })
	@no_test
	@tests ({
			@test ("list<point> pts <- [{0,0}, {10,10}, {0,10}, {10,0}, {5,5}]; list<geometry> triangles <- triangulate(pts); length(triangles) > 0"),
			// Every returned geometry should be a triangle (3 points + 1 closing = 4)
			@test ("list<point> pts2 <- [{0,0}, {10,10}, {0,10}, {10,0}, {5,5}]; list<geometry> triangles2 <- triangulate(pts2); length(triangles2[0].points) = 4")
	})
	public static IList<IShape> triangulate(final IScope scope, final IList<IShape> gs) {
		if (gs == null || gs.isEmpty()) return null;
		return GeometryUtils.triangulation(scope, gs, 0.0);
	}

	/**
	 * Triangulate.
	 *
	 * @param scope
	 *            the scope
	 * @param gs
	 *            the gs
	 * @param tol
	 *            the tol
	 * @return the i list
	 */
	@operator (
			value = { "triangulate", "to_triangles" },
			content_type = IType.GEOMETRY,
			category = { IOperatorCategory.SPATIAL, IOperatorCategory.SP_TRANSFORMATIONS },
			concept = { IConcept.GEOMETRY, IConcept.SPATIAL_COMPUTATION, IConcept.SPATIAL_TRANSFORMATION })
	@doc (
			value = "A list of geometries (triangles) corresponding to the Delaunay triangulation computed from the list of polylines with the given tolerance for the triangulation",
			masterDoc = true,
			examples = { @example (
					value = "triangulate([line([{0,50},{100,50}]), line([{50,0},{50,100}], 0.01))",
					equals = "the list of geometries (triangles) corresponding to the Delaunay triangulation of the geometry of the agent applying the operator with the a tolerance of 0.01 for the triangulation.",
					test = false) })
	@no_test
	public static IList<IShape> triangulate(final IScope scope, final IList<IShape> gs, final double tol) {
		if (gs == null || gs.isEmpty()) return null;
		return GeometryUtils.triangulation(scope, gs, tol);
	}

	/**
	 * Triangulate.
	 *
	 * @param scope
	 *            the scope
	 * @param g
	 *            the g
	 * @param clipTolerance
	 *            the clip tolerance
	 * @param triangulationTolerance
	 *            the triangulation tolerance
	 * @return the i list
	 */
	@operator (
			value = { "triangulate", "to_triangles" },
			content_type = IType.GEOMETRY,
			category = { IOperatorCategory.SPATIAL, IOperatorCategory.SP_TRANSFORMATIONS },
			concept = { IConcept.GEOMETRY, IConcept.SPATIAL_COMPUTATION, IConcept.SPATIAL_TRANSFORMATION })
	@doc (
			value = "A list of geometries (triangles) corresponding to the Delaunay triangulation of the operand geometry (geometry, agent, point) with the given tolerance for the clipping and for the triangulation",
			masterDoc = true,
			examples = { @example (
					value = "triangulate(self,0.1, 1.0)",
					equals = "the list of geometries (triangles) corresponding to the Delaunay triangulation of the geometry of the agent applying the operator.",
					test = false) })
	@no_test
	public static IList<IShape> triangulate(final IScope scope, final IShape g, final Double clipTolerance,
			final Double triangulationTolerance) {
		if (g == null) return null;
		return GeometryUtils.triangulation(scope, g.getInnerGeometry(), triangulationTolerance, clipTolerance, false);
	}

	/**
	 * Triangulate.
	 *
	 * @param scope
	 *            the scope
	 * @param g
	 *            the g
	 * @param clipTolerance
	 *            the clip tolerance
	 * @param triangulationTolerance
	 *            the triangulation tolerance
	 * @param approxClip
	 *            the approx clip
	 * @return the i list
	 */
	@operator (
			value = { "triangulate", "to_triangles" },
			content_type = IType.GEOMETRY,
			category = { IOperatorCategory.SPATIAL, IOperatorCategory.SP_TRANSFORMATIONS },
			concept = { IConcept.GEOMETRY, IConcept.SPATIAL_COMPUTATION, IConcept.SPATIAL_TRANSFORMATION })
	@doc (
			value = "A list of geometries (triangles) corresponding to the Delaunay triangulation of the operand geometry (geometry, agent, point, use_approx_clipping) with the given tolerance for the clipping and for the triangulation with using an approximate clipping is the last operand is true",
			masterDoc = true,
			examples = { @example (
					value = "triangulate(self,0.1, 1.0, true)",
					equals = "the list of geometries (triangles) corresponding to the Delaunay triangulation of the geometry of the agent applying the operator.",
					test = false) })
	@no_test
	public static IList<IShape> triangulate(final IScope scope, final IShape g, final Double clipTolerance,
			final Double triangulationTolerance, final boolean approxClip) {
		if (g == null) return null;
		return GeometryUtils.triangulation(scope, g.getInnerGeometry(), triangulationTolerance, clipTolerance,
				approxClip);
	}

	/**
	 * Vornoi.
	 *
	 * @param scope
	 *            the scope
	 * @param pts
	 *            the pts
	 * @return the i list
	 */
	@operator (
			value = "voronoi",
			content_type = IType.GEOMETRY,
			category = { IOperatorCategory.SPATIAL, IOperatorCategory.SP_TRANSFORMATIONS },
			concept = { IConcept.GEOMETRY, IConcept.SPATIAL_COMPUTATION, IConcept.SPATIAL_TRANSFORMATION })
	@doc (
			value = "A list of geometries corresponding to the Voronoi diagram built from the list of points (with eventually a given  clip).",
			masterDoc = true,
			examples = { @example (
					value = "voronoi([{10,10},{50,50},{90,90},{10,90},{90,10}])",
					equals = "the list of geometries corresponding to the Voronoi Diagram built from the list of points.",
					test = false) })
	@no_test
	@tests ({
			@test ("list<point> pts <- [{0,0}, {10,10}, {0,10}, {10,0}, {5,5}]; list<geometry> voronoi_polys <- voronoi(pts); length(voronoi_polys) > 0"),
			// The number of voronoi cells should equal the number of points (mostly)
			@test ("list<point> pts2 <- [{0,0}, {10,10}, {0,10}, {10,0}, {5,5}]; list<geometry> voronoi_polys2 <- voronoi(pts2); length(voronoi_polys2) = 5")
	})
	public static IList<IShape> vornoi(final IScope scope, final IList<IPoint> pts) {
		if (pts == null) return null;
		return GeometryUtils.voronoi(scope, pts);
	}

	/**
	 * Vornoi.
	 *
	 * @param scope
	 *            the scope
	 * @param pts
	 *            the pts
	 * @param clip
	 *            the clip
	 * @return the i list
	 */
	@operator (
			value = "voronoi",
			content_type = IType.GEOMETRY,
			category = { IOperatorCategory.SPATIAL, IOperatorCategory.SP_TRANSFORMATIONS },
			concept = {})
	@doc (
			value = "A list of geometries corresponding to the Voronoi diagram built from the list of points according to the given clip",
			examples = { @example (
					value = "voronoi([{10,10},{50,50},{90,90},{10,90},{90,10}], square(300))",
					equals = "the list of geometries corresponding to the Voronoi Diagram built from the list of points with a square of 300m side size as clip.",
					test = false) })
	@no_test
	public static IList<IShape> vornoi(final IScope scope, final IList<IPoint> pts, final IShape clip) {
		if (pts == null) return null;
		return GeometryUtils.voronoi(scope, pts, clip);
	}

	/**
	 * Smooth.
	 *
	 * @param scope
	 *            the scope
	 * @param geometry
	 *            the geometry
	 * @param fit
	 *            the fit
	 * @return the i shape
	 */
	@operator (
			value = "smooth",
			content_type = IType.GEOMETRY,
			category = { IOperatorCategory.SPATIAL, IOperatorCategory.SP_TRANSFORMATIONS },
			concept = { IConcept.GEOMETRY, IConcept.SPATIAL_COMPUTATION, IConcept.SPATIAL_TRANSFORMATION })
	@doc (
			value = "Returns a 'smoothed' geometry, where straight lines are replaces by polynomial (bicubic) curves. The first parameter is the original geometry, the second is the 'fit' parameter which can be in the range 0 (loose fit) to 1 (tightest fit).",
			masterDoc = true,
			examples = { @example (
					value = "smooth(square(10), 0.0)",
					equals = "a 'rounded' square",
					test = false) })
	@no_test
	@tests ({
			@test ("geometry box <- square(10); geometry smoothed <- smooth(box, 0.5); smoothed != nil"),
			// A smoothed square usually has more points than 5 (4 corners + closing)
			@test ("geometry box2 <- square(10); geometry smoothed2 <- smooth(box2, 0.5); length(smoothed2.points) > 5")
	})
	public static IShape smooth(final IScope scope, final IShape geometry, final Double fit) {
		if (geometry == null) return null;
		final double param = fit == null ? 0d : fit < 0 ? 0d : fit > 1 ? 1d : fit;
		return GamaShapeFactory
				.createFrom(JTS.smooth(geometry.getInnerGeometry(), param, GeometryUtils.getGeometryFactory()));
	}

	/**
	 * To squares.
	 *
	 * @param scope
	 *            the scope
	 * @param geom
	 *            the geom
	 * @param dimension
	 *            the dimension
	 * @param overlaps
	 *            the overlaps
	 * @return the i list
	 */
	@no_fuzz_test ("never returns or exhausts the memory with a null or negative size")
	@operator (
			value = "to_squares",
			type = IType.LIST,
			content_type = IType.GEOMETRY,
			category = { IOperatorCategory.SPATIAL, IOperatorCategory.SP_TRANSFORMATIONS },
			concept = { IConcept.GEOMETRY, IConcept.SPATIAL_COMPUTATION, IConcept.SPATIAL_TRANSFORMATION })
	@doc (
			value = "A list of squares of the size corresponding to the given size that result from the decomposition of the geometry into squares (geometry, size, overlaps), if overlaps = true, add the squares that overlap the border of the geometry",
			examples = { @example (
					value = "to_squares(self, 10.0, true)",
					equals = "the list of squares of side size 10.0 corresponding to the discretization into squares of the geometry of the agent applying the operator. The squares overlapping the border of the geometry are kept",
					test = false) })
	@no_test
	public static IList<IShape> toSquares(final IScope scope, final IShape geom, final Double dimension,
			final boolean overlaps) {
		if (geom == null || geom.getInnerGeometry().getArea() <= 0) return GamaListFactory.create(Types.GEOMETRY);
		return GeometryUtils.discretization(geom.getInnerGeometry(), dimension, dimension, overlaps);
	}

	/**
	 * To squares.
	 *
	 * @param scope
	 *            the scope
	 * @param geom
	 *            the geom
	 * @param nbSquares
	 *            the nb squares
	 * @param overlaps
	 *            the overlaps
	 * @return the i list
	 */
	@no_fuzz_test ("never returns or exhausts the memory with a null or negative size")
	@operator (
			value = "to_squares",
			type = IType.LIST,
			content_type = IType.GEOMETRY,
			category = { IOperatorCategory.SPATIAL, IOperatorCategory.SP_TRANSFORMATIONS },
			concept = {})
	@doc (
			value = "A list of a given number of squares from the decomposition of the geometry into squares (geometry, nb_square, overlaps), if overlaps = true, add the squares that overlap the border of the geometry",
			examples = { @example (
					value = "to_squares(self, 10, true)",
					equals = "the list of 10 squares corresponding to the discretization into squares of the geometry of the agent applying the operator. The squares overlapping the border of the geometry are kept",
					test = false) })
	@no_test
	public static IList<IShape> toSquares(final IScope scope, final IShape geom, final Integer nbSquares,
			final boolean overlaps) {
		if (geom == null || geom.getInnerGeometry().getArea() <= 0) return GamaListFactory.create(Types.GEOMETRY);
		return GeometryUtils.squareDiscretization(geom.getInnerGeometry(), nbSquares, overlaps, 0.99);
	}

	/**
	 * Square discretization.
	 *
	 * @param scope
	 *            the scope
	 * @param geom
	 *            the geom
	 * @param nbSquares
	 *            the nb squares
	 * @param overlaps
	 *            the overlaps
	 * @param precision
	 *            the precision
	 * @return the i list
	 */
	@no_fuzz_test ("never returns or exhausts the memory with a null or negative size")
	@operator (
			value = "to_squares",
			type = IType.LIST,
			content_type = IType.GEOMETRY,
			category = { IOperatorCategory.SPATIAL, IOperatorCategory.SP_TRANSFORMATIONS },
			concept = {})
	@doc (
			value = "A list of a given number of squares from the decomposition of the geometry into squares (geometry, nb_square, overlaps, precision_coefficient), if overlaps = true, add the squares that overlap the border of the geometry, coefficient_precision should be close to 1.0",
			examples = { @example (
					value = "to_squares(self, 10, true, 0.99)",
					equals = "the list of 10 squares corresponding to the discretization into squares of the geometry of the agent applying the operator. The squares overlapping the border of the geometry are kept",
					test = false) })
	@no_test
	public static IList<IShape> squareDiscretization(final IScope scope, final IShape geom, final Integer nbSquares,
			final boolean overlaps, final double precision) {
		if (geom == null || geom.getInnerGeometry().getArea() <= 0) return GamaListFactory.create(Types.GEOMETRY);
		return GeometryUtils.squareDiscretization(geom.getInnerGeometry(), nbSquares, overlaps, precision);
	}

	/**
	 * To rectangle.
	 *
	 * @param scope
	 *            the scope
	 * @param geom
	 *            the geom
	 * @param dimension
	 *            the dimension
	 * @param overlaps
	 *            the overlaps
	 * @return the i list
	 */
	@no_fuzz_test ("exhausts the memory with a null size")
	@operator (
			value = "to_rectangles",
			content_type = IType.GEOMETRY,
			category = { IOperatorCategory.SPATIAL, IOperatorCategory.SP_TRANSFORMATIONS },
			concept = { IConcept.GEOMETRY, IConcept.SPATIAL_COMPUTATION, IConcept.SPATIAL_TRANSFORMATION })
	@doc (
			value = "A list of rectangles of the size corresponding to the given dimension that result from the decomposition of the geometry into rectangles (geometry, dimension, overlaps), if overlaps = true, add the rectangles that overlap the border of the geometry",
			masterDoc = true,
			examples = { @example (
					value = "to_rectangles(self, {10.0, 15.0}, true)",
					equals = "the list of rectangles of size {10.0, 15.0} corresponding to the discretization into rectangles of the geometry of the agent applying the operator. The rectangles overlapping the border of the geometry are kept",
					test = false) })
	@no_test
	public static IList<IShape> to_rectangle(final IScope scope, final IShape geom, final IPoint dimension,
			final boolean overlaps) {
		if (geom == null || geom.getInnerGeometry().getArea() <= 0) return GamaListFactory.create(Types.GEOMETRY);
		return GeometryUtils.discretization(geom.getInnerGeometry(), dimension.getX(), dimension.getY(), overlaps);
	}

	/**
	 * To rectangle.
	 *
	 * @param scope
	 *            the scope
	 * @param geom
	 *            the geom
	 * @param nbCols
	 *            the nb cols
	 * @param nbRows
	 *            the nb rows
	 * @param overlaps
	 *            the overlaps
	 * @return the i list
	 */
	@no_fuzz_test ("exhausts the memory with a null size")
	@operator (
			value = "to_rectangles",
			type = IType.LIST,
			content_type = IType.GEOMETRY,
			category = { IOperatorCategory.SPATIAL, IOperatorCategory.SP_TRANSFORMATIONS },
			concept = {})
	@doc (
			value = "A list of rectangles corresponding to the given dimension that result from the decomposition of the geometry into rectangles (geometry, nb_cols, nb_rows, overlaps) by a grid composed of the given number of columns and rows, if overlaps = true, add the rectangles that overlap the border of the geometry",
			examples = { @example (
					value = "to_rectangles(self, 5, 20, true)",
					equals = "the list of rectangles corresponding to the discretization by a grid of 5 columns and 20 rows into rectangles of the geometry of the agent applying the operator. The rectangles overlapping the border of the geometry are kept",
					test = false) })
	@no_test
	public static IList<IShape> to_rectangle(final IScope scope, final IShape geom, final int nbCols, final int nbRows,
			final boolean overlaps) {
		if (geom == null || geom.getInnerGeometry().getArea() <= 0) return GamaListFactory.create(Types.GEOMETRY);
		final IEnvelope envelope = geom.getEnvelope();
		final double x_size = envelope.getWidth() / nbCols;
		final double y_size = envelope.getHeight() / nbRows;

		return GeometryUtils.discretization(geom.getInnerGeometry(), x_size, y_size, overlaps);
	}

	/**
	 * To squares.
	 *
	 * @param scope
	 *            the scope
	 * @param geom
	 *            the geom
	 * @param dimension
	 *            the dimension
	 * @return the i list
	 */
	@no_fuzz_test ("never returns or exhausts the memory with a null or negative size")
	@operator (
			value = { "split_geometry", "to_squares" },
			content_type = IType.GEOMETRY,
			category = { IOperatorCategory.SPATIAL, IOperatorCategory.SP_TRANSFORMATIONS },
			concept = { IConcept.GEOMETRY, IConcept.SPATIAL_COMPUTATION, IConcept.SPATIAL_TRANSFORMATION })
	@doc (
			value = "A list of geometries that result from the decomposition of the geometry by square cells of the given side size (geometry, size). It can be used to split in rectangles by giving a point or 2 integer values as operand.",
			masterDoc = true,
			examples = { @example (
					value = "to_squares(self, 10.0)",
					equals = "the list of the geometries corresponding to the decomposition of the geometry by squares of side size 10.0",
					test = false) })
	@test ("length(square(10.0) split_geometry(3)) = 16")
	public static IList<IShape> toSquares(final IScope scope, final IShape geom, final Double dimension) {
		if (geom == null || geom.getInnerGeometry().getArea() <= 0) return GamaListFactory.create(Types.GEOMETRY);
		return geometryDecomposition(geom, dimension, dimension);
	}

	/**
	 * To rectangle.
	 *
	 * @param scope
	 *            the scope
	 * @param geom
	 *            the geom
	 * @param dimension
	 *            the dimension
	 * @return the i list
	 */
	@no_fuzz_test ("exhausts the memory with a null size")
	@operator (
			value = { "split_geometry", "to_rectangles" },
			content_type = IType.GEOMETRY,
			category = { IOperatorCategory.SPATIAL, IOperatorCategory.SP_TRANSFORMATIONS },
			concept = { IConcept.GEOMETRY, IConcept.SPATIAL_COMPUTATION, IConcept.SPATIAL_TRANSFORMATION })
	@doc (
			value = "A list of geometries that result from the decomposition of the geometry by rectangle cells of the given dimension (geometry, {size_x, size_y})",
			examples = { @example (
					value = "to_rectangles(self, {10.0, 15.0})",
					equals = "the list of the geometries corresponding to the decomposition of the geometry by rectangles of size 10.0, 15.0",
					test = false) })
	@test ("length(square(10.0) split_geometry({2,3})) = 20")
	public static IList<IShape> toRectangle(final IScope scope, final IShape geom, final IPoint dimension) {
		if (geom == null || geom.getInnerGeometry().getArea() <= 0) return GamaListFactory.create(Types.GEOMETRY);
		return geometryDecomposition(geom, dimension.getX(), dimension.getY());
	}

	/**
	 * To rectangle.
	 *
	 * @param scope
	 *            the scope
	 * @param geom
	 *            the geom
	 * @param nbCols
	 *            the nb cols
	 * @param nbRows
	 *            the nb rows
	 * @return the i list
	 */
	@no_fuzz_test ("exhausts the memory with a null size")
	@operator (
			value = { "split_geometry", "to_rectangles" },
			content_type = IType.GEOMETRY,
			category = { IOperatorCategory.SPATIAL, IOperatorCategory.SP_TRANSFORMATIONS },
			concept = {})
	@doc (
			value = "A list of geometries that result from the decomposition of the geometry according to a grid with the given number of rows and columns (geometry, nb_cols, nb_rows)",
			examples = { @example (
					value = "to_rectangles(self, 10,20)",
					equals = "the list of the geometries corresponding to the decomposition of the geometry of the agent applying the operator",
					test = false) })
	@test ("length(square(10.0) split_geometry(2,2)) = 4")
	public static IList<IShape> to_rectangle(final IScope scope, final IShape geom, final int nbCols,
			final int nbRows) {
		if (geom == null || geom.getInnerGeometry().getArea() <= 0) return GamaListFactory.create(Types.GEOMETRY);
		final IEnvelope envelope = geom.getEnvelope();
		final double x_size = envelope.getWidth() / nbCols;
		final double y_size = envelope.getHeight() / nbRows;

		return geometryDecomposition(geom, x_size, y_size);
	}

	/**
	 * Geometry decomposition.
	 *
	 * @param geom
	 *            the geom
	 * @param x_size
	 *            the x size
	 * @param y_size
	 *            the y size
	 * @return the i list
	 */
	private static IList<IShape> geometryDecomposition(final IShape geom, final double x_size, final double y_size) {
		final IList<IShape> geoms = GamaListFactory.create(Types.GEOMETRY);
		final double zVal = geom.getLocation().getZ();
		final IList<IShape> rects = GeometryUtils.discretization(geom.getInnerGeometry(), x_size, y_size, true);
		for (final IShape shape : rects) {
			final Geometry gg = GeometryUtils.robustIntersection(shape.getInnerGeometry(), geom.getInnerGeometry());
			if (gg != null && !gg.isEmpty()) {
				final IShape sp = GamaShapeFactory.createFrom(gg);
				final IPoint[] pts = GeometryUtils.getPointsOf(sp);
				for (int i = 0; i < pts.length; i++) {
					final IPoint gp = pts[i];
					if (zVal != gp.getZ()) { SpatialThreeD.set_z(null, sp, i, zVal); }
				}
				geoms.add(sp);
			}
		}
		return geoms;
	}

	/**
	 * To segments.
	 *
	 * @param scope
	 *            the scope
	 * @param geom
	 *            the geom
	 * @return the i list
	 */
	@operator (
			value = "to_segments",
			type = IType.LIST,
			content_type = IType.GEOMETRY,
			category = { IOperatorCategory.SPATIAL, IOperatorCategory.SP_TRANSFORMATIONS },
			concept = {})
	@doc (
			value = "A list of a segments resulting from the decomposition of the geometry (or its contours for polygons) into sgements",
			examples = { @example (
					value = "to_segments(line([{10,10},{80,10},{80,80}]))",
					equals = "[line([{10,10},{80,10}]), line([{80,10},{80,80}])]",
					test = false) })
	@no_test
	@tests ({
			@test ("geometry segment <- line([{0, 5}, {20, 5}]); length(to_segments(segment)) = 1")
	})
	public static IList<IShape> toSegments(final IScope scope, final IShape geom) {
		if (geom == null) return GamaListFactory.create(Types.GEOMETRY);
		final IList<IShape> segments = GamaListFactory.create(Types.GEOMETRY);
		if (geom.isMultiple()) {
			for (final IShape g : geom.getGeometries()) { segments.addAll(toSegments(scope, g)); }
		} else if (geom.isPoint()) {
			segments.add(GamaShapeFactory.createFrom(geom));
		} else {
			for (int i = 1; i < geom.getPoints().size(); i++) {
				final IList<IShape> points = GamaListFactory.create(Types.POINT);
				points.add(geom.getPoints().get(i - 1));
				points.add(geom.getPoints().get(i));
				segments.add(SpatialCreation.line(scope, points));
			}
		}

		return segments;
	}

	/**
	 * As hexagonal grid.
	 *
	 * @param ls
	 *            the ls
	 * @param param
	 *            the param
	 * @return the i list
	 */
	@operator (
			value = "as_hexagonal_grid",
			content_type = IType.GEOMETRY,
			category = { IOperatorCategory.SPATIAL, IOperatorCategory.SP_TRANSFORMATIONS, IOperatorCategory.GRID },
			concept = { IConcept.GEOMETRY, IConcept.SPATIAL_COMPUTATION, IConcept.SPATIAL_TRANSFORMATION,
					IConcept.GRID })
	@doc (
			value = "A list of geometries (hexagonal) corresponding to the hexagonal tesselation of the first operand geometry",
			examples = { @example (
					value = "self as_hexagonal_grid {10, 5}",
					equals = "list of geometries (hexagonal) corresponding to the hexagonal tesselation of the first operand geometry",
					test = false) },
			see = { "as_4_grid", "as_grid" })
	@no_test (Reason.IMPOSSIBLE_TO_TEST)
	public static IList<IShape> as_hexagonal_grid(final IShape ls, final IPoint param) {
		final int nbRows = (int) param.getX();
		final int nbColumns = (int) param.getY();
		final IEnvelope env = ls.getEnvelope();
		final double widthEnv = env.getWidth();
		final double heightEnv = env.getHeight();
		double xmin = env.getMinX();
		double ymin = env.getMinY();
		final double widthHex = widthEnv / (nbColumns * 0.75 + 0.25);
		final double heightHex = heightEnv / nbRows;
		final IList<IShape> geoms = GamaListFactory.create(Types.GEOMETRY);
		xmin += widthHex / 2.0;
		ymin += heightHex / 2.0;
		for (int l1 = 0; l1 < nbRows; l1++) {
			for (int c = 0; c < nbColumns; c = c + 2) {
				final IShape poly = GamaShapeFactory.buildHexagon(widthHex, heightHex,
						GamaPointFactory.create(xmin + c * widthHex * 0.75, ymin + l1 * heightHex, 0));
				if (ls.covers(poly)) { geoms.add(poly); }
			}
		}
		for (int l = 0; l < nbRows; l++) {
			for (int c1 = 1; c1 < nbColumns; c1 = c1 + 2) {
				final IShape poly1 = GamaShapeFactory.buildHexagon(widthHex, heightHex,
						GamaPointFactory.create(xmin + c1 * widthHex * 0.75, ymin + (l + 0.5) * heightHex, 0));
				if (ls.covers(poly1)) { geoms.add(poly1); }
			}
		}
		return geoms;
	}

	/**
	 * Hexagonal grid from geom.
	 *
	 * @param geom
	 *            the geom
	 * @param nbRows
	 *            the nb rows
	 * @param nbColumns
	 *            the nb columns
	 * @return the i list
	 */
	public static IList<IShape> hexagonalGridFromGeom(final IShape geom, final int nbRows, final int nbColumns) {
		final IEnvelope env = geom.getEnvelope();
		final double widthEnv = env.getWidth();
		final double heightEnv = env.getHeight();
		double xmin = env.getMinX();
		double ymin = env.getMinY();
		final double widthHex = widthEnv / (nbColumns * 0.75 + 0.25);
		final double heightHex = heightEnv / nbRows;
		final IList<IShape> geoms = GamaListFactory.create(Types.GEOMETRY);
		xmin += widthHex / 2.0;
		ymin += heightHex / 2.0;
		for (int l = 0; l < nbRows; l++) {
			for (int c = 0; c < nbColumns; c = c + 2) {
				final IShape poly = GamaShapeFactory.buildHexagon(widthHex, heightHex,
						GamaPointFactory.create(xmin + c * widthHex * 0.75, ymin + l * heightHex, 0));
				if (geom.covers(poly)) { geoms.add(poly); }
			}
		}
		for (int l = 0; l < nbRows; l++) {
			for (int c = 1; c < nbColumns; c = c + 2) {
				final IShape poly = GamaShapeFactory.buildHexagon(widthHex, heightHex,
						GamaPointFactory.create(xmin + c * widthHex * 0.75, ymin + (l + 0.5) * heightHex, 0));
				if (geom.covers(poly)) { geoms.add(poly); }
			}
		}
		return geoms;
	}

	/**
	 * As grid.
	 *
	 * @param scope
	 *            the scope
	 * @param g
	 *            the g
	 * @param dim
	 *            the dim
	 * @return the i matrix
	 * @throws GamaRuntimeException
	 *             the gama runtime exception
	 */
	@operator (
			value = "as_grid",
			content_type = IType.GEOMETRY,
			category = { IOperatorCategory.SPATIAL, IOperatorCategory.SP_TRANSFORMATIONS, IOperatorCategory.GRID },
			concept = { IConcept.GEOMETRY, IConcept.SPATIAL_COMPUTATION, IConcept.SPATIAL_TRANSFORMATION,
					IConcept.GRID })
	@doc (
			value = "A matrix of square geometries (grid with 8-neighborhood) with dimension given by the right-hand operand ({nb_cols, nb_lines}) corresponding to the square tessellation of the left-hand operand geometry (geometry, agent)",
			examples = { @example (
					value = "self as_grid {10, 5}",
					equals = "a matrix of square geometries (grid with 8-neighborhood) with 10 columns and 5 lines corresponding to the square tessellation of the geometry of the agent applying the operator.",
					test = false) },
			see = { "as_4_grid", "as_hexagonal_grid" })
	@no_test
	public static IMatrix as_grid(final IScope scope, final IShape g, final IPoint dim) throws GamaRuntimeException {
		// cols, rows
		return new GamaSpatialMatrix(scope, g, (int) dim.getX(), (int) dim.getY(), false, false, false, false, "");
	}

	/**
	 * As 4 grid.
	 *
	 * @param scope
	 *            the scope
	 * @param g
	 *            the g
	 * @param dim
	 *            the dim
	 * @return the i matrix
	 * @throws GamaRuntimeException
	 *             the gama runtime exception
	 */
	@operator (
			value = "as_4_grid",
			content_type = IType.GEOMETRY,
			category = { IOperatorCategory.SPATIAL, IOperatorCategory.SP_TRANSFORMATIONS, IOperatorCategory.GRID },
			concept = { IConcept.GEOMETRY, IConcept.SPATIAL_COMPUTATION, IConcept.SPATIAL_TRANSFORMATION,
					IConcept.GRID })
	@doc (
			value = "A matrix of square geometries (grid with 4-neighborhood) with dimension given by the right-hand operand ({nb_cols, nb_lines}) corresponding to the square tessellation of the left-hand operand geometry (geometry, agent)",
			examples = { @example (
					value = "self as_4_grid {10, 5}",
					equals = "the matrix of square geometries (grid with 4-neighborhood) with 10 columns and 5 lines corresponding to the square tessellation of the geometry of the agent applying the operator.",
					test = false) },
			see = { "as_grid", "as_hexagonal_grid" })
	@no_test
	public static IMatrix as_4_grid(final IScope scope, final IShape g, final IPoint dim) throws GamaRuntimeException {
		// cols, rows
		return new GamaSpatialMatrix(scope, g, (int) dim.getX(), (int) dim.getY(), false, true, false, false, "");
	}

	/**
	 * Split geometries.
	 *
	 * @param scope
	 *            the scope
	 * @param geom
	 *            the geom
	 * @param rates
	 *            the rates
	 * @return the i list
	 */
	@operator (
			value = "to_sub_geometries",
			content_type = IType.GEOMETRY,
			category = { IOperatorCategory.SPATIAL, IOperatorCategory.SP_TRANSFORMATIONS },
			concept = { IConcept.GEOMETRY, IConcept.SPATIAL_COMPUTATION, IConcept.SPATIAL_TRANSFORMATION })
	@doc (
			value = "A list of geometries resulting after spliting the geometry into sub-geometries.",
			masterDoc = true,
			examples = { @example (
					value = "to_sub_geometries(rectangle(10, 50), [0.1, 0.5, 0.4])",
					equals = "a list of three geometries corresponding to 3 sub-geometries",
					test = false) })
	@test ("length(to_sub_geometries(rectangle(10, 50), [0.1, 0.5, 0.4])) = 3")
	public static IList<IShape> splitGeometries(final IScope scope, final IShape geom, final IList<Double> rates) {
		if (geom == null) return GamaListFactory.create(Types.GEOMETRY);

		final double dimension = geom.getArea() / 2000.0;
		return splitGeometries(scope, geom, rates, dimension);
	}

	/**
	 * Split geometries.
	 *
	 * @param scope
	 *            the scope
	 * @param geom
	 *            the geom
	 * @param rates
	 *            the rates
	 * @param dimension
	 *            the dimension
	 * @return the i list
	 * @throws GamaRuntimeException
	 *             the gama runtime exception
	 */
	@operator (
			value = "to_sub_geometries",
			content_type = IType.GEOMETRY,
			category = { IOperatorCategory.SPATIAL, IOperatorCategory.SP_TRANSFORMATIONS },
			concept = { IConcept.GEOMETRY, IConcept.SPATIAL_COMPUTATION, IConcept.SPATIAL_TRANSFORMATION })
	@doc (
			value = "A list of geometries resulting after spliting the geometry into sub-geometries.",
			examples = { @example (
					value = "to_sub_geometries(rectangle(10, 50), [0.1, 0.5, 0.4], 1.0)",
					equals = "a list of three geometries corresponding to 3 sub-geometries using cubes of 1m size",
					test = false) })
	@no_test
	public static IList<IShape> splitGeometries(final IScope scope, final IShape geom, final IList<Double> rates,
			final Double dimension) throws GamaRuntimeException {
		if (geom == null || rates == null || rates.isEmpty()) return GamaListFactory.create(Types.GEOMETRY);
		final IList<IShape> nwGeoms = GamaListFactory.create(Types.GEOMETRY);
		if (geom.isPoint()) {
			nwGeoms.add(geom.copy(scope));
		} else if (geom.isLine()) {
			final IList<Double> translatedRates = GamaListFactory.create(Types.FLOAT);
			final Double sum = (Double) Containers.sum(scope, rates);
			double accu = 0;
			for (int i = 0; i < rates.size() - 1; i++) {
				accu += rates.get(i);
				translatedRates.add(accu / sum);
			}
			final IList<IPoint> pts = SpatialPunctal.points_along(scope, geom, translatedRates);
			IShape g = geom.copy(scope);
			for (final IPoint pt : pts) {
				final IList<IShape> shapes = SpatialOperators.split_at(scope, g, pt);
				nwGeoms.add(shapes.get(0));
				g = shapes.get(1);
			}
			nwGeoms.add(g);
		} else if (geom.getArea() > 0) {
			Comparator<IShape> comp;
			if (geom.getWidth() > geom.getHeight()) {
				comp = (o1, o2) -> Double.compare(o1.getLocation().getX(), o2.getLocation().getX());
			} else {
				comp = (o1, o2) -> Double.compare(o1.getLocation().getY(), o2.getLocation().getY());
			}
			ArrayList<IShape> listSq =
					new ArrayList<>(toSquares(scope, geom, dimension).stream().sorted(comp).toList());
			final Double sum = (Double) Containers.sum(scope, rates);
			final int totalNumber = listSq.size();
			for (final Double rate : rates) {
				final int number = Math.min((int) (rate / sum * totalNumber + 0.5), totalNumber);
				final IList<IShape> squares = GamaListFactory.create(Types.GEOMETRY);
				for (int i = 0; i < number; i++) { squares.add(listSq.remove(0)); }
				if (!squares.isEmpty()) {
					final IShape unionG = SpatialTransformations.clean(scope, SpatialOperators.union(scope, squares));
					nwGeoms.add(unionG);

				}
			}

		}
		return nwGeoms;
	}

	/**
	 * Split lines.
	 *
	 * @param scope
	 *            the scope
	 * @param geoms
	 *            the geoms
	 * @return the i list
	 * @throws GamaRuntimeException
	 *             the gama runtime exception
	 */
	@operator (
			value = "split_lines",
			content_type = IType.GEOMETRY,
			category = { IOperatorCategory.SPATIAL, IOperatorCategory.SP_TRANSFORMATIONS },
			concept = { IConcept.GEOMETRY, IConcept.SPATIAL_COMPUTATION, IConcept.SPATIAL_TRANSFORMATION })
	@doc (
			value = "A list of geometries resulting after cutting the lines at their intersections.",
			examples = { @example (
					value = "split_lines([line([{0,10}, {20,10}]), line([{0,10}, {20,10}])])",
					equals = "a list of four polylines: line([{0,10}, {10,10}]), line([{10,10}, {20,10}]), line([{10,0}, {10,10}]) and line([{10,10}, {10,20}])",
					test = false) })
	@test ("split_lines([line([{0,10}, {20,10}]), line([{10,0}, {10,20}])]) = [line([{0,10}, {10,10}]), line([{10,10}, {20,10}]), line([{10,0}, {10,10}]) , line([{10,10}, {10,20}])]")
	public static IList<IShape> split_lines(final IScope scope, final IContainer<?, IShape> geoms)
			throws GamaRuntimeException {
		if (geoms == null) throw GamaRuntimeException.error("The geometries to split must not be nil", scope);
		for (final IShape geometry : geoms.iterable(scope)) { SpatialCommon.requireGeometry(scope, geometry); }
		if (geoms.isEmpty(scope)) return GamaListFactory.create(Types.GEOMETRY);
		final IShape line = SpatialOperators.union(scope, geoms);
		final Geometry nodedLineStrings = line.getInnerGeometry();
		final IList<IShape> nwGeoms = GamaListFactory.create(Types.GEOMETRY);

		for (int i = 0, n = nodedLineStrings.getNumGeometries(); i < n; i++) {
			final Geometry g = nodedLineStrings.getGeometryN(i);
			if (g instanceof LineString) { nwGeoms.add(GamaShapeFactory.createFrom(g)); }
		}
		return nwGeoms;
	}

	/**
	 * Split lines.
	 *
	 * @param scope
	 *            the scope
	 * @param geoms
	 *            the geoms
	 * @param readAttributes
	 *            the read attributes
	 * @return the i list
	 * @throws GamaRuntimeException
	 *             the gama runtime exception
	 */
	@operator ( 
			value = "split_lines",
			content_type = IType.GEOMETRY,
			category = { IOperatorCategory.SPATIAL, IOperatorCategory.SP_TRANSFORMATIONS },
			concept = { IConcept.GEOMETRY, IConcept.SPATIAL_COMPUTATION, IConcept.SPATIAL_TRANSFORMATION })
	@doc (
			value = "A list of geometries resulting after cutting the lines at their intersections. if the last boolean operand is set to true, the split lines will import the attributes of the initial lines",
			examples = { @example (
					value = "split_lines([line([{0,10}, {20,10}]), line([{0,10}, {20,10}])])",
					equals = "a list of four polylines: line([{0,10}, {10,10}]), line([{10,10}, {20,10}]), line([{10,0}, {10,10}]) and line([{10,10}, {10,20}])",
					test = false) })
	@test ("split_lines([line({10,10}, {20,20}), line({10.0,20.0,0.0},{15.0,15.0,0.0})]) = [line ({10.0,10.0,0.0},{15.0,15.0,0.0}), line({15.0,15.0,0.0},{20.0,20.0,0.0}), line({10.0,20.0,0.0},{15.0,15.0,0.0})]")
	@test ("length(split_lines([line({10,10}, {20,20}), line({10.0,20.0,0.0},{15.0,15.0,0.0})])) = 3")
	public static IList<IShape> split_lines(final IScope scope, final IContainer<?, IShape> geoms,
			final boolean readAttributes) throws GamaRuntimeException {
		if (geoms.isEmpty(scope)) return GamaListFactory.create(Types.GEOMETRY);
		IList<IShape> lines = split_lines(scope, geoms);
		if (readAttributes) { 
			for (IShape l : geoms.listValue(scope,Types.GEOMETRY, false)) {
				IShape s = SpatialTransformations.enlarged_by(scope, l, 0.01);
				IList<? extends IShape> ls = SpatialQueries.inside(scope, lines, s); 
				for (IShape l2 : ls.listValue(scope,Types.GEOMETRY, false)) {
					l2.copyAttributesOf(l);
				}	
			}
		}
		return lines;
	}
	/**
	 * Clean. 
	 *
	 * @param scope
	 *            the scope
	 * @param g
	 *            the g
	 * @return the i shape
	 */
	@operator (
			value = "clean",
			category = { IOperatorCategory.SPATIAL, IOperatorCategory.SP_TRANSFORMATIONS },
			concept = { IConcept.GEOMETRY, IConcept.SPATIAL_COMPUTATION, IConcept.SPATIAL_TRANSFORMATION })
	@doc (
			value = "A geometry corresponding to the cleaning of the operand (geometry, agent, point)",
			comment = "The cleaning corresponds to a buffer with a distance of 0.0",
			examples = { @example (
					value = "clean(self)",
					equals = "returns the geometry resulting from the cleaning of the geometry of the agent applying the operator.",
					test = false) })
	@no_test (Reason.IMPOSSIBLE_TO_TEST)
	@tests ({
			@test ("geometry bowtie <- polygon([{0, 0}, {10, 10}, {0, 10}, {10, 0}]); geometry cleaned <- clean(bowtie); cleaned != nil"),
			@test ("geometry bowtie2 <- polygon([{0, 0}, {10, 10}, {0, 10}, {10, 0}]); geometry cleaned2 <- clean(bowtie2); cleaned2.area > 0.0")
	})
	public static IShape clean(final IScope scope, final IShape g) {

		if (g == null || g.getInnerGeometry() == null) return g;
		if (g.getInnerGeometry() instanceof Polygon)
			return GamaShapeFactory.createFrom(GeometryUtils.cleanGeometry(g.getInnerGeometry())).withAttributesOf(g);
		if (g.getInnerGeometry() instanceof MultiPolygon) {
			final MultiPolygon mp = (MultiPolygon) g.getInnerGeometry();
			final int nb = mp.getNumGeometries();
			final Polygon[] polys = new Polygon[nb];
			for (int i = 0; i < nb; i++) { polys[i] = (Polygon) GeometryUtils.cleanGeometry(mp.getGeometryN(i)); }
			return GamaShapeFactory.createFrom(GeometryUtils.getGeometryFactory().createMultiPolygon(polys))
					.withAttributesOf(g);
		}
		return g.copy(scope);
	}

	/**
	 * Clean.
	 *
	 * @param scope
	 *            the scope
	 * @param polylines
	 *            the polylines
	 * @param tolerance
	 *            the tolerance
	 * @param splitlines
	 *            the splitlines
	 * @param keepMainGraph
	 *            the keep main graph
	 * @return the i list
	 */
	@operator (
			value = "clean_network",
			content_type = ITypeProvider.CONTENT_TYPE_AT_INDEX + 1,
			category = { IOperatorCategory.SPATIAL, IOperatorCategory.SP_TRANSFORMATIONS },
			concept = { IConcept.GEOMETRY, IConcept.SPATIAL_COMPUTATION, IConcept.SPATIAL_TRANSFORMATION })
	@doc (
			value = """
					A list of polylines corresponding to the cleaning of the first operand (list of polyline geometry or agents), considering the tolerance distance given \
					by the second operand; the third operator is used to define if the operator should as well split the lines at their intersections(true to split the lines); the last operand\
					is used to specify if the operator should as well keep only the main connected component of the network. \
					Usage: clean_network(lines:list of geometries or agents, tolerance: float, split_lines: bool, keepMainConnectedComponent: bool)""",
			comment = "The cleaned set of polylines",
			examples = { @example (
					value = "clean_network(my_road_shapefile.contents, 1.0, true, false)",
					equals = "returns the list of polulines resulting from the cleaning of the geometry of the agent applying the operator with a tolerance of 1m, and splitting the lines at their intersections.",
					isExecutable = false),
					@example (
							value = "clean_network([line({10,10}, {20,20}), line({10,20},{20,10})],3.0,true,false)",
							equals = "[line({10.0,20.0,0.0},{15.0,15.0,0.0}),line({15.0,15.0,0.0},{20.0,10.0,0.0}), line({10.0,10.0,0.0},{15.0,15.0,0.0}), line({15.0,15.0,0.0},{20.0,20.0,0.0})]") })
	@test ("length(clean_network([line({10,10}, {20,20}), line({10,20},{20,10})],3.0,true,false)) = 4")
	public static IList<IShape> clean(final IScope scope, final IList<IShape> polylines, final double tolerance,
			final boolean splitlines, final boolean keepMainGraph) {
		if (polylines == null || polylines.isEmpty()) return polylines;
		for (final IShape geometry : polylines) { SpatialCommon.requireGeometry(scope, geometry); }
		final IList<IShape> geoms = polylines.copy(scope);
		geoms.removeIf(a -> !a.getGeometry().isLine());
		if (geoms.isEmpty()) return GamaListFactory.getEmptyList();

		IList<IShape> results = GamaListFactory.create();

		IList<IShape> geomsTmp = geoms.copy(scope);
		boolean modif = true;
		if (tolerance > 0) {

			while (modif) {
				for (final IShape geom : geomsTmp) {
					final IPoint ptF = geom.getPoints().firstValue(scope);
					modif = connectLine(scope, ptF, geom, true, geoms, results, tolerance);
					if (modif) {
						geomsTmp = GamaListFactory.create();
						geomsTmp.addAll(geoms);
						break;
					}
					final IPoint ptL = geom.getPoints().lastValue(scope);
					modif = connectLine(scope, ptL, geom, false, geoms, results, tolerance);
					if (modif) {
						geomsTmp = GamaListFactory.create();
						geomsTmp.addAll(geoms);
						break;
					}
					results.add(geom);
					geoms.remove(geom);
				}
			}
		} else {
			results = geomsTmp;
		}
		results.removeIf(
				a -> a.getPerimeter() == 0 || !a.getInnerGeometry().isValid() || a.getInnerGeometry().isEmpty());

		if (splitlines) {
			results = SpatialTransformations.split_lines(scope, results, true);
			results.removeIf(
					a -> !a.getInnerGeometry().isValid() || a.getInnerGeometry().isEmpty() || a.getPerimeter() == 0);
		}
		if (keepMainGraph) {
			IGraph graph = Graphs.spatialFromEdges(scope, results);
			graph = Graphs.reduceToMainconnectedComponentOf(scope, graph);
			return graph.getEdges();
		}
		return results;
	}

	/**
	 * Connect line.
	 *
	 * @param scope
	 *            the scope
	 * @param pt
	 *            the pt
	 * @param shape
	 *            the shape
	 * @param first
	 *            the first
	 * @param geoms
	 *            the geoms
	 * @param results
	 *            the results
	 * @param tolerance
	 *            the tolerance
	 * @return true, if successful
	 */
	private static boolean connectLine(final IScope scope, final IPoint pt, final IShape shape, final boolean first,
			final IList<IShape> geoms, final IList<IShape> results, final double tolerance) {
		final IList<IShape> tot = geoms.copy(scope);
		tot.addAll(results);
		tot.remove(shape);
		final IShape closest = SpatialQueries.closest_to(scope, tot, pt);
		if (closest == null || closest.intersects(shape)) return false;
		if (closest.euclidianDistanceTo(pt) <= tolerance) {
			final IPoint fp = closest.getPoints().firstValue(scope);
			if (pt.equals3D(fp)) return false;
			final IPoint lp = closest.getPoints().lastValue(scope);
			if (pt.equals3D(lp)) return false;
			if (pt.euclidianDistanceTo(fp) <= tolerance) {
				modifyPoint(scope, shape, fp, first);
				return false;
			}
			if (pt.euclidianDistanceTo(lp) > tolerance) {
				final IPoint ptS = SpatialPunctal.closest_points_with(pt, closest).get(1);
				modifyPoint(scope, shape, ptS, first);
				final IList<IShape> spliL = SpatialOperators.split_at(scope, closest, ptS);
				if (results.contains(closest)) {
					results.remove(closest);
					results.addAll(spliL);
				} else {
					geoms.remove(closest);
					geoms.addAll(spliL);
				}
				return true;
			}
			modifyPoint(scope, shape, lp, first);
		}
		return false;
	}
	

	/**
	 * Modify point.
	 *
	 * @param scope
	 *            the scope
	 * @param shape
	 *            the shape
	 * @param pt
	 *            the pt
	 * @param first
	 *            the first
	 */
	
	private static void modifyPoint(final IScope scope, final IShape shape, final IPoint pt, final boolean first) {
		final IShape geomShape = shape.getGeometry();
		if (geomShape instanceof gama.core.geometry.GamaLineShape gl && gl.isParametric()) {
			gl.setEndpoint(first, pt.getX(), pt.getY(), pt.getZ());
			return;
		}
		final Geometry g = shape.getInnerGeometry();
		if (g instanceof LineString ls) {
			final org.locationtech.jts.geom.CoordinateSequence seq = ls.getCoordinateSequence();
			final int size = seq.size();
			if (size == 0) return;
			final int index = first ? 0 : size - 1;
			seq.setOrdinate(index, org.locationtech.jts.geom.CoordinateSequence.X, pt.getX());
			seq.setOrdinate(index, org.locationtech.jts.geom.CoordinateSequence.Y, pt.getY());
			if (seq instanceof gama.api.utils.geometry.ICoordinates || seq.getDimension() >= 3) {
				seq.setOrdinate(index, org.locationtech.jts.geom.CoordinateSequence.Z, pt.getZ());
			}
			ls.geometryChanged();
			if (geomShape instanceof gama.core.geometry.GamaShape gs) { gs.invalidateGeometryCaches(); }
			return;
		}
		final org.locationtech.jts.geom.Coordinate[] coords = g.getCoordinates();
		if (coords.length == 0) return;
		final int index = first ? 0 : coords.length - 1;
		coords[index].x = pt.getX();
		coords[index].y = pt.getY();
		coords[index].z = pt.getZ();
		g.geometryChanged();
		if (geomShape instanceof gama.core.geometry.GamaShape gs) { gs.invalidateGeometryCaches(); }
	}

	/**
	 * Simplification of a geometry (Douglas-Peuker algorithm)
	 */

	@operator (
			value = "simplification",
			category = { IOperatorCategory.SPATIAL, IOperatorCategory.SP_TRANSFORMATIONS },
			concept = { IConcept.GEOMETRY, IConcept.SPATIAL_COMPUTATION, IConcept.SPATIAL_TRANSFORMATION })
	@doc (
			value = "A geometry corresponding to the simplification of the operand (geometry, agent, point) considering a tolerance distance.",
			comment = "The algorithm used for the simplification is Douglas-Peucker",
			examples = { @example (
					value = "self simplification 0.1",
					equals = "the geometry resulting from the application of the Douglas-Peuker algorithm on the geometry of the agent applying the operator with a tolerance distance of 0.1.",
					test = false) })
	@no_test (Reason.IMPOSSIBLE_TO_TEST)
	@tests ({
			// a nearly aligned vertex is removed by the simplification
			@test ("simplification(polyline([{0, 0}, {5, 0.01}, {10, 0}]), 0.5).points = [{0, 0}, {10, 0}]")
	})
	public static IShape simplification(final IScope scope, final IShape g1, final Double distanceTolerance) {
		if (g1 == null || g1.getInnerGeometry() == null) return g1;
		if (g1.isPoint()) return g1.copy(scope);
		final Geometry geomSimp = DouglasPeuckerSimplifier.simplify(g1.getInnerGeometry(), distanceTolerance);
		if (geomSimp != null && !geomSimp.isEmpty() && geomSimp.isSimple())
			return GamaShapeFactory.createFrom(geomSimp).withAttributesOf(g1);
		return g1.copy(scope);
	}

	/**
	 * With precision.
	 *
	 * @param scope
	 *            the scope
	 * @param g1
	 *            the g 1
	 * @param precision
	 *            the precision
	 * @return the i shape
	 */
	@operator (
			value = "with_precision",
			category = { IOperatorCategory.SPATIAL, IOperatorCategory.SP_TRANSFORMATIONS },
			concept = { IConcept.GEOMETRY, IConcept.SPATIAL_COMPUTATION, IConcept.SPATIAL_TRANSFORMATION })
	@doc (
			value = "A geometry corresponding to the rounding of points of the operand considering a given precison.",
			examples = { @example (
					value = "self with_precision 2",
					equals = "the geometry resulting from the rounding of points of the geometry with a precision of 0.1.",
					test = false) })
	@no_test
	public static IShape withPrecision(final IScope scope, final IShape g1, final Integer precision) {
		if (g1 == null || g1.getInnerGeometry() == null) return g1;
		final double scale = Math.pow(10, precision);
		final PrecisionModel pm = new PrecisionModel(scale);
		return GamaShapeFactory.createFrom(GeometryPrecisionReducer.reduce(g1.getInnerGeometry(), pm));
	}

}
