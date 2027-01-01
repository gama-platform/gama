/*******************************************************************************************************
 *
 * GeometryUtils.java, in gama.api, is part of the source code of the GAMA modeling and simulation platform (v.2025-03).
 *
 * (c) 2007-2026 UMI 209 UMMISCO IRD/SU & Partners (IRIT, MIAT, ESPACE-DEV, CTU)
 *
 * Visit https://github.com/gama-platform/gama for license information and contacts.
 *
 ********************************************************************************************************/
package gama.api.utils.geometry;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.function.Consumer;

import org.apache.commons.lang3.ArrayUtils;
import org.locationtech.jts.algorithm.Distance;
import org.locationtech.jts.algorithm.Orientation;
import org.locationtech.jts.algorithm.PointLocation;
import org.locationtech.jts.algorithm.PointLocator;
import org.locationtech.jts.geom.Coordinate;
import org.locationtech.jts.geom.CoordinateSequence;
import org.locationtech.jts.geom.CoordinateSequenceFilter;
import org.locationtech.jts.geom.Envelope;
import org.locationtech.jts.geom.Geometry;
import org.locationtech.jts.geom.GeometryCollection;
import org.locationtech.jts.geom.GeometryFactory;
import org.locationtech.jts.geom.GeometryFilter;
import org.locationtech.jts.geom.LineString;
import org.locationtech.jts.geom.LinearRing;
import org.locationtech.jts.geom.Location;
import org.locationtech.jts.geom.MultiLineString;
import org.locationtech.jts.geom.MultiPoint;
import org.locationtech.jts.geom.MultiPolygon;
import org.locationtech.jts.geom.Point;
import org.locationtech.jts.geom.Polygon;
import org.locationtech.jts.geom.PrecisionModel;
import org.locationtech.jts.geom.TopologyException;
import org.locationtech.jts.geom.impl.CoordinateArraySequenceFactory;
import org.locationtech.jts.geom.prep.PreparedGeometry;
import org.locationtech.jts.geom.prep.PreparedGeometryFactory;
import org.locationtech.jts.geom.util.GeometryFixer;
import org.locationtech.jts.io.WKTWriter;
import org.locationtech.jts.operation.buffer.BufferParameters;
import org.locationtech.jts.operation.overlayng.OverlayNG;
import org.locationtech.jts.operation.overlayng.OverlayNGRobust;
import org.locationtech.jts.precision.GeometryPrecisionReducer;
import org.locationtech.jts.simplify.DouglasPeuckerSimplifier;
import org.locationtech.jts.simplify.TopologyPreservingSimplifier;
import org.locationtech.jts.triangulate.ConformingDelaunayTriangulationBuilder;
import org.locationtech.jts.triangulate.ConstraintEnforcementException;
import org.locationtech.jts.triangulate.DelaunayTriangulationBuilder;
import org.locationtech.jts.triangulate.VoronoiDiagramBuilder;
import org.locationtech.jts.triangulate.quadedge.LocateFailureException;

import gama.api.GAMA;
import gama.api.exceptions.GamaRuntimeException;
import gama.api.gaml.types.Types;
import gama.api.runtime.scope.IScope;
import gama.api.types.geometry.GamaPointFactory;
import gama.api.types.geometry.GamaShapeFactory;
import gama.api.types.geometry.IPoint;
import gama.api.types.geometry.IShape;
import gama.api.types.geometry.IShape.Type;
import gama.api.types.list.GamaListFactory;
import gama.api.types.list.IList;
import gama.api.utils.random.IRandom;
import gama.dev.DEBUG;

/**
 * The class GamaGeometryUtils.
 *
 * @author drogoul
 * @since 14 dec. 2011
 *
 */

/**
 * The Class GeometryUtils.
 */
@SuppressWarnings ({ "unchecked", "rawtypes" })
public class GeometryUtils {

	static {
		DEBUG.OFF();
	}

	/** The Constant GEOMETRY_FACTORY. */
	public static GamaGeometryFactory GEOMETRY_FACTORY;

	/** The Constant PREPARED_GEOMETRY_FACTORY. */
	public final static PreparedGeometryFactory PREPARED_GEOMETRY_FACTORY = new PreparedGeometryFactory();

	/** The Constant pl. */
	public final static PointLocator POINT_LOCATOR = new PointLocator();

	/**
	 * Distance on polyline.
	 *
	 * @param line
	 *            the line
	 * @param pt1
	 *            the pt 1
	 * @param pt2
	 *            the pt 2
	 * @return the double
	 */
	public static Double distanceOnPolyline(final IShape line, final IPoint pt1, final IPoint pt2) {
		int indexS = 0;
		int indexT = 0;

		IList<IPoint> points = line.getPoints();
		int nbSp = points.size();
		if (nbSp == 2)
			return pt1.euclidianDistanceTo(pt2);
		else {
			double distanceS = Double.MAX_VALUE;
			double distanceT = Double.MAX_VALUE;
			for (int i = 0; i < nbSp - 1; i++) {
				final double distS = Distance.pointToSegment(pt1.toCoordinate(), points.get(i).toCoordinate(),
						points.get(i + 1).toCoordinate());
				final double distT = Distance.pointToSegment(pt2.toCoordinate(), points.get(i).toCoordinate(),
						points.get(i + 1).toCoordinate());
				if (distS < distanceS) {
					distanceS = distS;
					indexS = i;
				}
				if (distT < distanceT) {
					distanceT = distT;
					indexT = i;
				}

			}
		}
		if (indexS == indexT) return pt1.euclidianDistanceTo(pt2);
		int minI, maxI;
		IPoint source, target;

		if (indexT > indexS) {
			minI = indexS + 1;
			maxI = indexT;
			source = pt1;
			target = pt2;
		} else {
			minI = indexT + 1;
			maxI = indexS;
			source = pt2;
			target = pt1;
		}
		double distance = source.euclidianDistanceTo(points.get(minI));
		for (int i = minI; i < maxI - 1; i++) {
			IPoint pt = points.get(i);
			distance += source.euclidianDistanceTo(pt);
			source = pt;
		}
		distance += source.euclidianDistanceTo(target);
		return distance;
	}

	/**
	 * Point in geom.
	 *
	 * @param geom
	 *            the geom
	 * @param rand
	 *            the rand
	 * @return the gama point
	 */
	public static IPoint pointInGeom(final IScope scope, final Geometry geom) {
		// WARNING Only in 2D for Polygons !
		if (geom == null || geom.isEmpty()) return null;
		if (geom instanceof Point || geom.getNumPoints() < 2) {
			final Coordinate c = geom.getCoordinate();
			return c == null ? null : GamaPointFactory.create(c);
		}
		if (geom instanceof LineString ls) return pointInLineString(scope, ls);
		if (geom instanceof Polygon polygon) return pointInPolygon(scope, polygon);
		// DEBUG.OUT("Point not in Polygon but in a collection of geometries");
		if (geom instanceof GeometryCollection) {
			if (geom instanceof MultiLineString) {
				final IList<Double> distribution = GamaListFactory.create(Types.FLOAT);
				for (int i = 0; i < geom.getNumGeometries(); i++) {
					distribution.add(GamaCoordinateSequenceFactory.pointsOf(geom.getGeometryN(i)).getLength());
				}
				final int index = scope.getRandom().choiceIn(distribution);
				return pointInLineString(scope, (LineString) geom.getGeometryN(index));
			}
			if (geom instanceof MultiPolygon) {
				final IList<Double> distribution = GamaListFactory.create(Types.FLOAT);
				for (int i = 0; i < geom.getNumGeometries(); i++) { distribution.add(geom.getGeometryN(i).getArea()); }
				final int index = scope.getRandom().choiceIn(distribution);
				return pointInPolygon(scope, (Polygon) geom.getGeometryN(index));
			}
			return pointInGeom(scope, geom.getGeometryN(scope.getRandom().between(0, geom.getNumGeometries() - 1)));
		}

		return null;

	}

	/**
	 * Point in polygon.
	 *
	 * <p>
	 * Generates a uniformly distributed random point strictly inside the given polygon. When the polygon has a positive
	 * area the method decomposes it into triangles via Delaunay triangulation, selects one triangle with probability
	 * proportional to its area, and then returns a point sampled uniformly inside that triangle using barycentric
	 * coordinates. This avoids the rejection-sampling overhead of the previous bounding-box approach and handles
	 * concave shapes and polygons with holes correctly. If triangulation fails the method falls back to the classic
	 * rejection-sampling strategy. When the polygon has zero area (i.e. it is degenerate) the method intersects a
	 * vertical scan line with the polygon boundary and delegates to {@link #pointInLineString}.
	 * </p>
	 *
	 * @param scope
	 *            the current GAMA scope, used to obtain the random-number generator
	 * @param polygon
	 *            the polygon in which the point must lie; must not be {@code null}
	 * @return a random {@link IPoint} inside {@code polygon}, or {@code null} if no valid point can be produced
	 */
	/**
	 * Zero-allocation point-in-polygon location test using packed {@link GamaCoordinateSequence#locatePointInRing}
	 * directly on the exterior ring and holes, falling back to JTS only for non-GAMA coordinate sequences.
	 */
	public static int locatePointInPolygon(final double px, final double py, final Polygon polygon) {
		if (polygon == null || polygon.isEmpty()) return Location.EXTERIOR;
		final Envelope env = polygon.getEnvelopeInternal();
		if (px < env.getMinX() || px > env.getMaxX() || py < env.getMinY() || py > env.getMaxY())
			return Location.EXTERIOR;
		final int extLoc = locatePointInLinearRing(px, py, polygon.getExteriorRing());
		if (extLoc == Location.EXTERIOR) return Location.EXTERIOR;
		if (extLoc == Location.BOUNDARY) return Location.BOUNDARY;
		final int numHoles = polygon.getNumInteriorRing();
		for (int i = 0; i < numHoles; i++) {
			final LinearRing hole = polygon.getInteriorRingN(i);
			final Envelope hEnv = hole.getEnvelopeInternal();
			if (px < hEnv.getMinX() || px > hEnv.getMaxX() || py < hEnv.getMinY() || py > hEnv.getMaxY()) { continue; }
			final int hLoc = locatePointInLinearRing(px, py, hole);
			if (hLoc == Location.INTERIOR) return Location.EXTERIOR;
			if (hLoc == Location.BOUNDARY) return Location.BOUNDARY;
		}
		return Location.INTERIOR;
	}

	private static int locatePointInLinearRing(final double px, final double py, final LinearRing ring) {
		final CoordinateSequence seq = ring.getCoordinateSequence();
		if (seq instanceof GamaCoordinateSequence gcs) return gcs.locatePointInRing(px, py);
		return org.locationtech.jts.algorithm.RayCrossingCounter.locatePointInRing(new Coordinate(px, py), seq);
	}

	/**
	 * Returns {@code true} iff {@code (px, py)} lies in the interior or on the boundary of polygonal {@code geom}
	 * (zero allocations for packed {@link GamaCoordinateSequence} polygons and multipolygons).
	 */
	public static boolean pointInPolygonCovers(final double px, final double py, final Geometry geom) {
		if (geom instanceof Polygon poly) return locatePointInPolygon(px, py, poly) != Location.EXTERIOR;
		if (geom instanceof MultiPolygon mp) {
			final int n = mp.getNumGeometries();
			for (int i = 0; i < n; i++) {
				if (locatePointInPolygon(px, py, (Polygon) mp.getGeometryN(i)) != Location.EXTERIOR) return true;
			}
			return false;
		}
		return false;
	}

	/** Returns the uniform Z ordinate if all exterior-ring vertices share one Z value (NaN treated as 0), else NaN. */
	private static double uniformHorizontalZ(final Polygon polygon) {
		final CoordinateSequence seq = polygon.getExteriorRing().getCoordinateSequence();
		final int n = seq.size();
		if (n == 0) return 0.0;
		final double raw0 = seq.getZ(0);
		final double z0 = Double.isNaN(raw0) ? 0.0 : raw0;
		for (int i = 1; i < n; i++) {
			final double raw = seq.getZ(i);
			final double zi = Double.isNaN(raw) ? 0.0 : raw;
			if (zi != z0) return Double.NaN;
		}
		return z0;
	}

	private static IPoint pointInPolygon(final IScope scope, final Polygon polygon) {

		final IRandom rand = scope.getRandom();
		final Envelope env = polygon.getEnvelopeInternal();
		final double xMin = env.getMinX();
		final double xMax = env.getMaxX();
		final double yMin = env.getMinY();
		final double yMax = env.getMaxY();

		final double polyArea = polygon.getArea();
		if (polyArea > 0) {
			// Fast path for horizontal/2D polygons: avoids per-call JTS BufferOp + DelaunayTriangulationBuilder
			// (~1.3 GB/min in JFR) while keeping uniform distribution and exact 3D Z interpolation on tilted polygons.
			final double flatZ = uniformHorizontalZ(polygon);
			if (!Double.isNaN(flatZ)) {
				if (polygon.getNumInteriorRing() == 0 && polygon.isRectangle())
					return GamaPointFactory.create(rand.between(xMin, xMax), rand.between(yMin, yMax), flatZ);
				final double envArea = (xMax - xMin) * (yMax - yMin);
				if (envArea > 0.0 && polyArea >= envArea * 0.25) {
					for (int attempt = 0; attempt < 32; attempt++) {
						final double rx = rand.between(xMin, xMax);
						final double ry = rand.between(yMin, yMax);
						if (locatePointInPolygon(rx, ry, polygon) != Location.EXTERIOR)
							return GamaPointFactory.create(rx, ry, flatZ);
					}
				}
			}

			// --- triangulation-based sampling (tilted 3D or very concave/sliver polygons) ---
			// Collect all valid triangles that lie inside the polygon together with their areas.
			final List<Coordinate[]> triangles = new ArrayList<>();
			final List<Double> areas = new ArrayList<>();
			final double sizeTol = Math.sqrt(polyArea) / 100.0;
			final DelaunayTriangulationBuilder dtb = new DelaunayTriangulationBuilder();
			final PreparedGeometry buffered = PREPARED_GEOMETRY_FACTORY.create(polygon.buffer(sizeTol, 5, 0));
			final IEnvelope envBuf = GamaEnvelopeFactory.of(buffered.getGeometry());
			try {
				dtb.setSites(polygon);
				dtb.setTolerance(sizeTol);
				applyToInnerGeometries(dtb.getTriangles(getGeometryFactory()), gg -> {
					final ICoordinates cc = GamaCoordinateSequenceFactory.pointsOf(gg);
					if (cc.isCoveredBy(envBuf) && buffered.covers(gg)) {
						final Coordinate[] coords = gg.getCoordinates();
						if (coords.length >= 4) {
							// Triangle area via cross product (2-D)
							final double ax = coords[1].x - coords[0].x;
							final double ay = coords[1].y - coords[0].y;
							final double bx = coords[2].x - coords[0].x;
							final double by = coords[2].y - coords[0].y;
							final double area = Math.abs(ax * by - ay * bx) / 2.0;
							if (area > 0) {
								triangles.add(new Coordinate[] { coords[0], coords[1], coords[2] });
								areas.add(area);
							}
						}
					}
				});
			} catch (final LocateFailureException | ConstraintEnforcementException e) {
				// triangulation failed – fall through to rejection sampling below
			}

			if (!triangles.isEmpty()) {
				// Weighted selection: pick a triangle proportional to its area.
				double totalArea = 0;
				for (final double a : areas) { totalArea += a; }
				double r = rand.between(0.0, totalArea);
				int chosen = 0;
				for (int i = 0; i < areas.size(); i++) {
					r -= areas.get(i);
					if (r <= 0) {
						chosen = i;
						break;
					}
				}
				// Uniform sampling inside the chosen triangle via barycentric coordinates.
				// For uniformity: if r1 + r2 > 1 mirror the point back into the triangle.
				final Coordinate[] tri = triangles.get(chosen);
				double r1 = rand.between(0.0, 1.0);
				double r2 = rand.between(0.0, 1.0);
				if (r1 + r2 > 1.0) {
					r1 = 1.0 - r1;
					r2 = 1.0 - r2;
				}
				final double nx = tri[0].x + r1 * (tri[1].x - tri[0].x) + r2 * (tri[2].x - tri[0].x);
				final double ny = tri[0].y + r1 * (tri[1].y - tri[0].y) + r2 * (tri[2].y - tri[0].y);
				final double nz = tri[0].z + r1 * (tri[1].z - tri[0].z) + r2 * (tri[2].z - tri[0].z);
				return GamaPointFactory.create(nx, ny, Double.isNaN(nz) ? 0 : nz);
			}

			// --- fallback: rejection sampling ---
			if (polygon.getNumInteriorRing() == 0) {
				IPoint p = GamaPointFactory.create(rand.between(xMin, xMax), rand.between(yMin, yMax), 0);
				Coordinate[] coordinates = polygon.getCoordinates();
				while (!PointLocation.isInRing(p.toCoordinate(), coordinates)) {
					p.setLocation(rand.between(xMin, xMax), rand.between(yMin, yMax), 0);
				}
				return p;
			}
			final ICoordinates ucs = GamaCoordinateSequenceFactory.ofLength(1);
			ucs.setTo(rand.between(xMin, xMax), rand.between(yMin, yMax), 0);
			final Point pt = getGeometryFactory().createPoint(ucs);
			while (!polygon.intersects(pt)) {
				ucs.setTo(rand.between(xMin, xMax), rand.between(yMin, yMax), 0);
				pt.geometryChanged();
			}
			return ucs.at(0);
		}

		// DEBUG.OUT("Point in Polygon with Area = 0");
		final double x = rand.between(xMin, xMax);
		final Coordinate coord1 = new Coordinate(x, yMin);
		final Coordinate coord2 = new Coordinate(x, yMax);
		final Coordinate[] coords = { coord1, coord2 };
		LineString line = getGeometryFactory().createLineString(coords);
		try {
			line = (LineString) line.intersection(polygon);
		} catch (final Exception e) {
			final PrecisionModel pm = new PrecisionModel(PrecisionModel.FLOATING_SINGLE);
			line = (LineString) GeometryPrecisionReducer.reducePointwise(line, pm)
					.intersection(GeometryPrecisionReducer.reducePointwise(polygon, pm));
		}
		return pointInLineString(scope, line);
	}

	/**
	 * Point in geom.
	 *
	 * @param geom
	 *            the geom
	 * @param rand
	 *            the rand
	 * @return
	 */
	private static IPoint pointInLineString(final IScope scope, final LineString geom) {
		// DEBUG.OUT("Point in LineString");
		final double perimeter = GamaCoordinateSequenceFactory.pointsOf(geom).getLength();
		final double dist = perimeter * scope.getRandom().between(0.0, 1.0);
		double sumDist = 0;
		Coordinate pS = geom.getCoordinateN(0);
		for (int i = 1; i < geom.getNumPoints(); i++) {
			final Coordinate pT = geom.getCoordinateN(i);
			final double d = pS.distance3D(pT);
			if (d + sumDist >= dist) {
				final double ratio = (dist - sumDist) / d;
				final double newX = pS.x + ratio * (pT.x - pS.x);
				final double newY = pS.y + ratio * (pT.y - pS.y);
				final double newZ = pS.z + ratio * (pT.z - pS.z);
				return GamaPointFactory.create(newX, newY, newZ);
			}
			pS = pT;
			sumDist += d;
		}
		// Should not happen ...
		return null;
	}

	/**
	 * Minimise length.
	 *
	 * @param coords
	 *            the coords
	 * @return the coordinate[]
	 */
	private static Coordinate[] minimiseLength(final Coordinate[] coords) {
		final double dist1 = getGeometryFactory().createLineString(coords).getLength();
		final Coordinate[] coordstest1 = new Coordinate[3];
		coordstest1[0] = coords[0];
		coordstest1[1] = coords[2];
		coordstest1[2] = coords[1];
		final double dist2 = getGeometryFactory().createLineString(coordstest1).getLength();

		final Coordinate[] coordstest2 = new Coordinate[3];
		coordstest2[0] = coords[1];
		coordstest2[1] = coords[0];
		coordstest2[2] = coords[2];
		final double dist3 = getGeometryFactory().createLineString(coordstest2).getLength();

		if (dist1 <= dist2 && dist1 <= dist3) return coords;
		if (dist2 <= dist1 && dist2 <= dist3) return coordstest1;
		if (dist3 <= dist1 && dist3 <= dist2) return coordstest2;
		return coords;
	}

	/**
	 * Nb common points.
	 *
	 * @param p1
	 *            the p 1
	 * @param p2
	 *            the p 2
	 * @return the int
	 */
	public static int nbCommonPoints(final Geometry p1, final Geometry p2) {
		Set<Coordinate> cp = new HashSet<>();
		final Set<Coordinate> coords = new HashSet<>(Arrays.asList(p1.getCoordinates()));
		for (final Coordinate pt : p2.getCoordinates()) { if (coords.contains(pt)) { cp.add(pt); } }
		return cp.size();
	}

	/**
	 * Extract points.
	 *
	 * @param triangle
	 *            the triangle
	 * @param connectedNodes
	 *            the connected nodes
	 * @return the coordinate[]
	 */
	public static Coordinate[] extractPoints(final IShape triangle, final Set<IShape> connectedNodes) {
		final Coordinate[] coords = triangle.getInnerGeometry().getCoordinates();
		final int degree = connectedNodes.size();
		final Coordinate[] c1 = { coords[0], coords[1] };
		final Coordinate[] c2 = { coords[1], coords[2] };
		final Coordinate[] c3 = { coords[2], coords[3] };
		final LineString l1 = getGeometryFactory().createLineString(c1);
		final LineString l2 = getGeometryFactory().createLineString(c2);
		final LineString l3 = getGeometryFactory().createLineString(c3);
		final Coordinate[] pts = new Coordinate[degree];
		if (degree == 3) {
			pts[0] = l1.getCentroid().getCoordinate();
			pts[1] = l2.getCentroid().getCoordinate();
			pts[2] = l3.getCentroid().getCoordinate();
			return minimiseLength(pts);
		}
		if (degree != 2) return null;
		int cpt = 0;
		for (final IShape n : connectedNodes) {
			if (nbCommonPoints(l1, n.getInnerGeometry()) == 2) {
				pts[cpt] = l1.getCentroid().getCoordinate();
				cpt++;
			} else if (nbCommonPoints(l2, n.getInnerGeometry()) == 2) {
				pts[cpt] = l2.getCentroid().getCoordinate();
				cpt++;
			} else if (nbCommonPoints(l3, n.getInnerGeometry()) == 2) {
				pts[cpt] = l3.getCentroid().getCoordinate();
				cpt++;
			}
		}
		return pts;
	}

	/**
	 * Extract points.
	 *
	 * @param triangle1
	 *            the triangle 1
	 * @param triangle2
	 *            the triangle 2
	 * @return the coordinate[]
	 */
	public static Coordinate[] extractPoints(final IShape triangle1, final IShape triangle2) {
		final Coordinate[] coords = triangle1.getInnerGeometry().getCoordinates();
		final Coordinate[] c1 = { coords[0], coords[1] };
		final Coordinate[] c2 = { coords[1], coords[2] };
		final Coordinate[] c3 = { coords[2], coords[3] };
		final LineString l1 = getGeometryFactory().createLineString(c1);
		final LineString l2 = getGeometryFactory().createLineString(c2);
		final LineString l3 = getGeometryFactory().createLineString(c3);
		final Coordinate[] pts = new Coordinate[3];
		if (nbCommonPoints(l1, triangle2.getInnerGeometry()) == 2) {
			pts[1] = l1.getCentroid().getCoordinate();
		} else if (nbCommonPoints(l2, triangle2.getInnerGeometry()) == 2) {
			pts[1] = l2.getCentroid().getCoordinate();
		} else if (nbCommonPoints(l3, triangle2.getInnerGeometry()) == 2) { pts[1] = l3.getCentroid().getCoordinate(); }

		pts[0] = triangle1.getCentroid().toCoordinate();
		pts[2] = triangle2.getCentroid().toCoordinate();
		return pts;
	}

	/**
	 * Square discretization.
	 *
	 * @param geom
	 *            the geom
	 * @param nb_squares
	 *            the nb squares
	 * @param overlaps
	 *            the overlaps
	 * @param coeff_precision
	 *            the coeff precision
	 * @return the i list
	 */
	public static IList<IShape> squareDiscretization(final Geometry geom, final int nb_squares, final boolean overlaps,
			final double coeff_precision) {
		double size = Math.sqrt(geom.getArea() / nb_squares);
		List<IShape> rectToRemove = new ArrayList<>();
		IList<IShape> squares = discretization(geom, size, size, overlaps, rectToRemove);
		if (squares.size() < nb_squares) {
			while (squares.size() < nb_squares) {
				size *= coeff_precision;
				rectToRemove = new ArrayList<>();
				squares = discretization(geom, size, size, overlaps, rectToRemove);
			}
		} else if (squares.size() > nb_squares) {
			while (squares.size() > nb_squares) {
				size /= coeff_precision;
				final List<IShape> rectToRemove2 = new ArrayList<>();
				final IList<IShape> squares2 = discretization(geom, size, size, overlaps, rectToRemove2);
				if (squares2.size() < nb_squares) { break; }
				squares = squares2;
				rectToRemove = rectToRemove2;
			}
		}
		final int nb = squares.size();
		if (nb > nb_squares) {

			if (nb - nb_squares > rectToRemove.size()) {
				squares.removeAll(rectToRemove);
			} else {
				for (int i = 0; i < nb - nb_squares; i++) { squares.remove(rectToRemove.get(i)); }
			}
		}
		return squares;
	}

	/**
	 * Discretization.
	 *
	 * @param geom
	 *            the geom
	 * @param size_x
	 *            the size x
	 * @param size_y
	 *            the size y
	 * @param overlaps
	 *            the overlaps
	 * @return the i list
	 */
	public static IList<IShape> discretization(final Geometry geom, final double size_x, final double size_y,
			final boolean overlaps) {
		return discretization(geom, size_x, size_y, overlaps, null);
	}

	/**
	 * Discretization.
	 *
	 * @param geom
	 *            the geom
	 * @param size_x
	 *            the size x
	 * @param size_y
	 *            the size y
	 * @param overlaps
	 *            the overlaps
	 * @param borders
	 *            the borders
	 * @return the i list
	 */
	public static IList<IShape> discretization(final Geometry geom, final double size_x, final double size_y,
			final boolean overlaps, final List<IShape> borders) {
		final IList<IShape> geoms = GamaListFactory.create(Types.GEOMETRY);
		if (geom instanceof GeometryCollection gc) {
			for (int i = 0; i < gc.getNumGeometries(); i++) {
				geoms.addAll(discretization(gc.getGeometryN(i), size_x, size_y, overlaps, borders));
			}
		} else if (geom != null && !geom.isEmpty()) {
			final Envelope env = geom.getEnvelopeInternal();
			final double xMax = env.getMaxX();
			final double yMax = env.getMaxY();
			// Prepare geom once so each grid cell is tested via STRtree/MonotoneChain instead of unindexed RelateOp.
			final PreparedGeometry pg = PreparedGeometryFactory.prepare(geom);
			final GeometryFactory gf = getGeometryFactory();
			double x = env.getMinX();
			double y;
			boolean firstX = true;
			while (x < xMax) {
				y = env.getMinY();
				firstX = true;
				while (y < yMax) {
					final double x2 = x + size_x;
					final double y2 = y + size_y;
					final double[] ord = { x, y, 0.0, x2, y, 0.0, x2, y2, 0.0, x, y2, 0.0, x, y, 0.0 };
					final Geometry square = gf.createPolygon(
							gf.createLinearRing(GamaCoordinateSequenceFactory.createPacked(3, ord, false)), null);
					y = y2;
					if (!overlaps) {
						if (pg.covers(square)) {
							final IShape sq = GamaShapeFactory.createFrom(square);
							geoms.add(sq);
							if (firstX && borders != null) { borders.add(sq); }
							firstX = false;

						}
					} else if (pg.intersects(square)) {
						final IShape sq = GamaShapeFactory.createFrom(square);
						geoms.add(sq);
						if (firstX && borders != null) { borders.add(sq); }
						firstX = false;
					}
				}
				x += size_x;
			}
		}
		return geoms;
	}

	/**
	 * Voronoi.
	 *
	 * @param scope
	 *            the scope
	 * @param points
	 *            the points
	 * @return the i list
	 */
	public static IList<IShape> voronoi(final IScope scope, final IList<IPoint> points) {
		final IList<IShape> geoms = GamaListFactory.create(Types.GEOMETRY);
		final VoronoiDiagramBuilder dtb = new VoronoiDiagramBuilder();
		dtb.setClipEnvelope((Envelope) scope.getSimulation().getEnvelope());
		dtb.setSites(points);
		final GeometryCollection g = (GeometryCollection) dtb.getDiagram(getGeometryFactory());
		final int nb = g.getNumGeometries();
		for (int i = 0; i < nb; i++) {
			final Geometry gg = g.getGeometryN(i);
			geoms.add(GamaShapeFactory.createFrom(gg.intersection(scope.getSimulation().getInnerGeometry())));
		}
		return geoms;
	}

	/**
	 * Voronoi.
	 *
	 * @param scope
	 *            the scope
	 * @param points
	 *            the points
	 * @param clip
	 *            the clip
	 * @return the i list
	 */
	public static IList<IShape> voronoi(final IScope scope, final IList<IPoint> points, final IShape clip) {
		final IList<IShape> geoms = GamaListFactory.create(Types.GEOMETRY);
		final VoronoiDiagramBuilder dtb = new VoronoiDiagramBuilder();
		dtb.setClipEnvelope((Envelope) clip.getEnvelope());
		dtb.setSites(points);
		final GeometryCollection g = (GeometryCollection) dtb.getDiagram(getGeometryFactory());
		final int nb = g.getNumGeometries();
		for (int i = 0; i < nb; i++) {
			final Geometry gg = g.getGeometryN(i);
			geoms.add(GamaShapeFactory.createFrom(gg));
		}
		return geoms;
	}

	/**
	 * Triangulation.
	 *
	 * @param scope
	 *            the scope
	 * @param lines
	 *            the lines
	 * @return the i list
	 */
	public static IList<IShape> triangulation(final IScope scope, final IList<IShape> lines, final double tol) {
		final IList<IShape> geoms = GamaListFactory.create(Types.GEOMETRY);
		final ConformingDelaunayTriangulationBuilder dtb = new ConformingDelaunayTriangulationBuilder();
		dtb.setTolerance(tol);
		final Geometry points = GamaShapeFactory.geometriesToGeometry(scope, lines).getInnerGeometry();
		dtb.setSites(points);
		dtb.setConstraints(points);
		final GeometryCollection tri = (GeometryCollection) dtb.getTriangles(getGeometryFactory());
		final int nb = tri.getNumGeometries();
		for (int i = 0; i < nb; i++) {
			final Geometry gg = tri.getGeometryN(i);
			geoms.add(GamaShapeFactory.createFrom(gg));
		}
		return geoms;
	}

	/**
	 * Attempt triangulation.
	 *
	 * @param geom
	 *            the geom
	 * @param builder
	 *            the builder
	 * @param toleranceTriangulation
	 *            the tolerance triangulation
	 * @return the geometry collection
	 */
	private static GeometryCollection attemptTriangulation(final Geometry geom,
			final ConformingDelaunayTriangulationBuilder builder, final double toleranceTriangulation) {
		builder.setSites(geom);
		builder.setConstraints(geom);
		builder.setTolerance(toleranceTriangulation);
		return (GeometryCollection) builder.getTriangles(GEOMETRY_FACTORY);
	}

	/**
	 * Triangulation.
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
	 * @return the i list
	 */
	public static IList<IShape> triangulation(final IScope scope, final Geometry geom,
			final double toleranceTriangulation, final double toleranceClip, final boolean approxClipping) {
		final IList<IShape> geoms = GamaListFactory.create(Types.GEOMETRY);
		if (geom instanceof GeometryCollection gc && !(geom instanceof MultiLineString)) {
			for (int i = 0; i < gc.getNumGeometries(); i++) {
				geoms.addAll(triangulation(scope, gc.getGeometryN(i), toleranceTriangulation, toleranceClip,
						approxClipping));
			}
		} else {
			boolean toClip = !(geom instanceof LineString) && !(geom instanceof MultiLineString)
					&& !(geom instanceof MultiPoint) && !(geom instanceof Point);
			final ConformingDelaunayTriangulationBuilder dtb = new ConformingDelaunayTriangulationBuilder();
			dtb.setTolerance(toleranceTriangulation);
			GeometryCollection tri = null;
			try {
				dtb.setSites(geom);
				dtb.setConstraints(geom);

				tri = (GeometryCollection) dtb.getTriangles(getGeometryFactory());
			} catch (final LocateFailureException | ConstraintEnforcementException e) {
				final Geometry cleanedGeom = geom.buffer(0);
				try {
					tri = attemptTriangulation(cleanedGeom, dtb, toleranceTriangulation);
				} catch (final LocateFailureException | ConstraintEnforcementException e2) {
					// Try snapping microscopic floating-point slivers at the caller's tolerance BEFORE widening
					// toleranceTriangulation by +0.5 (which collapses thin features such as 0.45m pedestrian walls).
					final Geometry reducedFine =
							new GeometryPrecisionReducer(new PrecisionModel(1_000_000.0)).reduce(cleanedGeom);
					try {
						tri = attemptTriangulation(reducedFine, dtb, toleranceTriangulation);
					} catch (final LocateFailureException | ConstraintEnforcementException e3) {
						final Geometry reducedGeom =
								new GeometryPrecisionReducer(new PrecisionModel(1000.0)).reduce(cleanedGeom);
						try {
							tri = attemptTriangulation(reducedGeom, dtb, toleranceTriangulation);
						} catch (final LocateFailureException | ConstraintEnforcementException e4) {
							try {
								tri = attemptTriangulation(cleanedGeom, dtb, toleranceTriangulation + 0.5);
							} catch (final LocateFailureException | ConstraintEnforcementException e5) {
								final Geometry simplifiedGeom =
										TopologyPreservingSimplifier.simplify(reducedGeom, 0.1);
								tri = attemptTriangulation(simplifiedGeom, dtb, toleranceTriangulation);
							}
						}
					}
				}
			}
			if (tri != null) { geoms.addAll(filterGeoms(tri, geom, toClip, toleranceClip, approxClipping)); }

		}
		return geoms;
	}

	/**
	 * Filter geoms.
	 *
	 * @param geom
	 *            the geom
	 * @param clip
	 *            the clip
	 * @param sizeTol
	 *            the size tol
	 * @param approxClipping
	 *            the approx clipping
	 * @return the i list
	 */
	private static IList<IShape> filterGeoms(final GeometryCollection geom, final Geometry clip, final boolean toCLip,
			final double sizeTol, final boolean approxClipping) {
		if (geom == null) return null;
		final double elevation = GamaCoordinateSequenceFactory.pointsOf(clip).averageZ();
		final boolean setZ = elevation != 0.0;
		final IList<IShape> result = GamaListFactory.create(Types.GEOMETRY);
		final Geometry bufferClip = sizeTol != 0.0 ? clip.buffer(sizeTol, 5, 0) : clip;
		final PreparedGeometry buffered = PREPARED_GEOMETRY_FACTORY.create(bufferClip);
		final PreparedGeometry preparedClip = toCLip ? PREPARED_GEOMETRY_FACTORY.create(clip) : null;
		final Envelope env = buffered.getGeometry().getEnvelopeInternal();
		final boolean clipIsPoly = clip instanceof Polygon || clip instanceof MultiPolygon;
		final boolean bufIsPoly = bufferClip instanceof Polygon || bufferClip instanceof MultiPolygon;
		for (int i = 0; i < geom.getNumGeometries(); i++) {
			final Geometry gg = geom.getGeometryN(i);
			if (gg instanceof Polygon tri) {
				final CoordinateSequence seq = tri.getExteriorRing().getCoordinateSequence();
				if (seq.size() >= 3) {
					final double x0 = seq.getX(0), y0 = seq.getY(0);
					final double x1 = seq.getX(1), y1 = seq.getY(1);
					final double x2 = seq.getX(2), y2 = seq.getY(2);
					final double cx = (x0 + x1 + x2) / 3.0;
					final double cy = (y0 + y1 + y2) / 3.0;
					if (toCLip) {
						final boolean centroidInClip = clipIsPoly ? pointInPolygonCovers(cx, cy, clip)
								: preparedClip.covers(getGeometryFactory().createPoint(new Coordinate(cx, cy)));
						if (!centroidInClip) { continue; }
					}
					boolean cond = env.covers(cx, cy);
					if (cond && toCLip) {
						if (approxClipping) {
							if (bufIsPoly) {
								cond = pointInPolygonCovers(cx, cy, bufferClip)
										&& pointInPolygonCovers(x0, y0, bufferClip)
										&& pointInPolygonCovers(x1, y1, bufferClip)
										&& pointInPolygonCovers(x2, y2, bufferClip);
							} else {
								final GeometryFactory gf = getGeometryFactory();
								cond = buffered.covers(gf.createPoint(new Coordinate(cx, cy)))
										&& buffered.covers(gf.createPoint(new Coordinate(x0, y0)))
										&& buffered.covers(gf.createPoint(new Coordinate(x1, y1)))
										&& buffered.covers(gf.createPoint(new Coordinate(x2, y2)));
							}
						} else {
							cond = buffered.covers(gg);
						}
					}
					if (cond) {
						if (setZ) {
							final ICoordinates cc = GamaCoordinateSequenceFactory.pointsOf(gg);
							cc.setAllZ(elevation);
							gg.geometryChanged();
						}
						result.add(GamaShapeFactory.createFrom(gg));
					}
					continue;
				}
			}
			if (toCLip && !preparedClip.covers(gg.getCentroid())) { continue; }
			final Coordinate[] coord = gg.getCoordinates();
			boolean cond = env.covers(gg.getCentroid().getCoordinate());
			cond = cond && (!toCLip || (approxClipping
					? buffered.covers(gg.getCentroid())
							&& buffered.covers(getGeometryFactory().createPoint(coord[0]))
							&& buffered.covers(getGeometryFactory().createPoint(coord[1]))
							&& buffered.covers(getGeometryFactory().createPoint(coord[2]))
					: buffered.covers(gg)));
			if (cond) {
				if (setZ) {
					final ICoordinates cc = GamaCoordinateSequenceFactory.pointsOf(gg);
					cc.setAllZ(elevation);
					gg.geometryChanged();
				}
				result.add(GamaShapeFactory.createFrom(gg));
			}
		}
		return result;
	}

	/**
	 * Iterate over triangles.
	 *
	 * @param polygon
	 *            the polygon
	 * @param action
	 *            the action
	 */
	public static void iterateOverTriangles(final Polygon polygon, final Consumer<Geometry> action) {
		final double elevation = GamaCoordinateSequenceFactory.pointsOf(polygon).averageZ();
		final double sizeTol = Math.sqrt(polygon.getArea()) / 100.0;
		final DelaunayTriangulationBuilder dtb = new DelaunayTriangulationBuilder();
		final PreparedGeometry buffered = PREPARED_GEOMETRY_FACTORY.create(polygon.buffer(sizeTol, 5, 0));
		final IEnvelope env = GamaEnvelopeFactory.of(buffered.getGeometry());
		try {
			dtb.setSites(polygon);
			dtb.setTolerance(sizeTol);
			applyToInnerGeometries(dtb.getTriangles(getGeometryFactory()), gg -> {
				final ICoordinates cc = GamaCoordinateSequenceFactory.pointsOf(gg);
				if (cc.isCoveredBy(env) && buffered.covers(gg)) {
					cc.setAllZ(elevation);
					gg.geometryChanged();
					action.accept(gg);
				}
			});
		} catch (final LocateFailureException | ConstraintEnforcementException e) {
			final IScope scope = GAMA.getRuntimeScope();
			GAMA.reportAndThrowIfNeeded(scope,
					GamaRuntimeException.warning("Impossible to triangulate: " + new WKTWriter().write(polygon), scope),
					false);
			iterateOverTriangles((Polygon) DouglasPeuckerSimplifier.simplify(polygon, 0.1), action);
			return;
		}
	}

	/**
	 * Builds the geometry JTS.
	 *
	 * @param geomG
	 *            the geom G
	 * @return the geometry
	 */
	public static Geometry buildGeometryJTS(final List<List<List<IPoint>>> geomG) {
		final IShape.Type geometryType = geometryType(geomG);
		switch (geometryType) {
			case NULL:
				return null;
			case POINT:
				return buildPoint(geomG.get(0));
			case LINESTRING:
				return buildLine(geomG.get(0));
			case POLYGON:
				return buildPolygon(geomG.get(0));
			case MULTIPOINT:
				final int nb = geomG.size();
				final Point[] geoms = new Point[nb];
				for (int i = 0; i < nb; i++) { geoms[i] = (Point) buildPoint(geomG.get(i)); }
				return getGeometryFactory().createMultiPoint(geoms);
			case MULTILINESTRING:
				final int n = geomG.size();
				final LineString[] lines = new LineString[n];
				for (int i = 0; i < n; i++) { lines[i] = (LineString) buildLine(geomG.get(i)); }
				return getGeometryFactory().createMultiLineString(lines);
			case MULTIPOLYGON:
				final int n3 = geomG.size();
				final Polygon[] polys = new Polygon[n3];
				for (int i = 0; i < n3; i++) { polys[i] = (Polygon) buildPolygon(geomG.get(i)); }
				return getGeometryFactory().createMultiPolygon(polys);
			default:
				return null;
		}
	}

	/**
	 * Builds the point.
	 *
	 * @param listPoints
	 *            the list points
	 * @return the geometry
	 */
	private static Geometry buildPoint(final List<List<IPoint>> listPoints) {
		return getGeometryFactory().createPoint(listPoints.get(0).get(0).toCoordinate());
	}

	/**
	 * Builds the geometry collection.
	 *
	 * @param geoms
	 *            the geoms
	 * @return the geometry
	 */
	public static Geometry buildGeometryCollection(final List<IShape> geoms) {
		final int nb = geoms.size();
		final Geometry[] geometries = new Geometry[nb];
		for (int i = 0; i < nb; i++) { geometries[i] = geoms.get(i).getInnerGeometry(); }
		return getGeometryFactory().createGeometryCollection(geometries);

	}

	/**
	 * Builds the line.
	 *
	 * @param listPoints
	 *            the list points
	 * @return the geometry
	 */
	private static Geometry buildLine(final List<List<IPoint>> listPoints) {
		final List<IPoint> coords = listPoints.get(0);
		final int nb = coords.size();
		final Coordinate[] coordinates = new Coordinate[nb];
		for (int i = 0; i < nb; i++) { coordinates[i] = coords.get(i).toCoordinate(); }
		return getGeometryFactory().createLineString(coordinates);
	}

	/**
	 * Builds the polygon.
	 *
	 * @param listPoints
	 *            the list points
	 * @return the geometry
	 */
	private static Geometry buildPolygon(final List<List<IPoint>> listPoints) {
		final List<IPoint> coords = listPoints.get(0);
		final int nb = coords.size();
		final Coordinate[] coordinates = new Coordinate[nb];
		for (int i = 0; i < nb; i++) { coordinates[i] = coords.get(i).toCoordinate(); }
		final int nbHoles = listPoints.size() - 1;
		LinearRing[] holes = null;
		if (nbHoles > 0) {
			holes = new LinearRing[nbHoles];
			for (int i = 0; i < nbHoles; i++) {
				final List<IPoint> coordsH = listPoints.get(i + 1);
				final int nbp = coordsH.size();
				final Coordinate[] coordinatesH = new Coordinate[nbp];
				for (int j = 0; j < nbp; j++) { coordinatesH[j] = coordsH.get(j).toCoordinate(); }
				holes[i] = getGeometryFactory().createLinearRing(coordinatesH);
			}
		}
		return getGeometryFactory().createPolygon(getGeometryFactory().createLinearRing(coordinates), holes);
	}

	/**
	 * Geometry type.
	 *
	 * @param listPoints
	 *            the list points
	 * @return the i shape. type
	 */
	private static IShape.Type geometryType(final List<List<List<IPoint>>> listPoints) {
		final int size = listPoints.size();
		if (size == 0) return gama.api.types.geometry.IShape.Type.NULL;
		if (size == 1) return geometryTypeSimp(listPoints.get(0));
		final IShape.Type type = geometryTypeSimp(listPoints.get(0));
		return switch (type) {
			case POINT -> gama.api.types.geometry.IShape.Type.MULTIPOINT;
			case LINESTRING -> gama.api.types.geometry.IShape.Type.MULTILINESTRING;
			case POLYGON -> gama.api.types.geometry.IShape.Type.POLYGON;
			default -> gama.api.types.geometry.IShape.Type.NULL;
		};
	}

	/**
	 * Geometry type simp.
	 *
	 * @param listPoints
	 *            the list points
	 * @return the i shape. type
	 */
	private static IShape.Type geometryTypeSimp(final List<List<IPoint>> listPoints) {
		if (listPoints.isEmpty() || listPoints.get(0).isEmpty()) return gama.api.types.geometry.IShape.Type.NULL;
		final List<IPoint> list0 = listPoints.get(0);
		final int size0 = list0.size();
		if (size0 == 1 || size0 == 2 && list0.get(0).equals(list0.get(size0 - 1)))
			return gama.api.types.geometry.IShape.Type.POINT;
		if (!list0.get(0).equals(list0.get(listPoints.size() - 1)) || size0 < 3)
			return gama.api.types.geometry.IShape.Type.LINESTRING;
		return gama.api.types.geometry.IShape.Type.POLYGON;
	}

	/**
	 * Locs on geometry.
	 *
	 * @param geom
	 *            the geom
	 * @param distance
	 *            the distance
	 * @return the i list
	 */
	public static IList<IPoint> locsOnGeometry(final Geometry geom, final Double distance) {
		final IList<IPoint> locs = GamaListFactory.create(Types.POINT);
		if (geom instanceof Point) {
			locs.add(GamaPointFactory.create(geom.getCoordinate()));
		} else if (geom instanceof LineString ls) {
			double distCur = 0;
			final CoordinateSequence seq = ls.getCoordinateSequence();
			final int nbSp = seq.size();
			if (nbSp > 0) {
				final double z0 = seq.getZ(0);
				locs.add(GamaPointFactory.create(seq.getX(0), seq.getY(0), Double.isNaN(z0) ? 0.0 : z0));
			}
			for (int i = 0; i < nbSp - 1; i++) {
				double sx = seq.getX(i), sy = seq.getY(i);
				final double szRaw = seq.getZ(i);
				double sz = Double.isNaN(szRaw) ? 0.0 : szRaw;
				final double tx = seq.getX(i + 1), ty = seq.getY(i + 1);
				final double tzRaw = seq.getZ(i + 1);
				final double tz = Double.isNaN(tzRaw) ? 0.0 : tzRaw;
				while (true) {
					final double dx = tx - sx, dy = ty - sy, dz = tz - sz;
					final double dist = Math.sqrt(dx * dx + dy * dy + dz * dz);
					if (distance - distCur >= dist) {
						if (distance - distCur > dist) {
							distCur += dist;
						} else {
							distCur = 0;
							locs.add(GamaPointFactory.create(tx, ty, tz));
						}
						break;
					}
					final double distTravel = distance - distCur;
					final double ratio = distTravel / dist;
					sx += ratio * dx;
					sy += ratio * dy;
					sz += ratio * dz;
					locs.add(GamaPointFactory.create(sx, sy, sz));
					distCur = 0;
				}
			}
			if (locs.size() > 1 && locs.get(0).distance3D(locs.get(locs.size() - 1)) < 0.1 * distance) {
				locs.remove(locs.size() - 1);
			}
		} else if (geom instanceof Polygon poly) {
			locs.addAll(locsOnGeometry(poly.getExteriorRing(), distance));
			for (int i = 0; i < poly.getNumInteriorRing(); i++) {
				locs.addAll(locsOnGeometry(poly.getInteriorRingN(i), distance));
			}
		}
		return locs;
	}

	/**
	 * Locs along geometry.
	 *
	 * @param geom
	 *            the geom
	 * @param rates
	 *            the rates
	 * @return the i list
	 */
	public static IList<IPoint> locsAlongGeometry(final Geometry geom, final List<Double> rates) {
		final IList<IPoint> locs = GamaListFactory.create(Types.POINT);
		if (rates == null || rates.isEmpty()) return locs;
		if (geom instanceof Point) {
			for (int i = 0; i < rates.size(); i++) { locs.add(GamaPointFactory.create(geom.getCoordinate())); }
		} else if (geom instanceof LineString ls) {
			final CoordinateSequence seq = ls.getCoordinateSequence();
			final int nbSp = seq.size();
			if (nbSp <= 0) return locs;
			final double totalLength = ls.getLength();
			for (Double rate : rates) {
				if (rate > 1.0) { rate = 1.0; }
				if (rate < 0.0) { rate = 0.0; }
				if (rate == 0) {
					final double z0 = seq.getZ(0);
					locs.add(GamaPointFactory.create(seq.getX(0), seq.getY(0), Double.isNaN(z0) ? 0.0 : z0));
					continue;
				}
				if (rate == 1) {
					final double zn = seq.getZ(nbSp - 1);
					locs.add(GamaPointFactory.create(seq.getX(nbSp - 1), seq.getY(nbSp - 1),
							Double.isNaN(zn) ? 0.0 : zn));
					continue;
				}
				double distCur = 0;
				final double distance = rate * totalLength;
				for (int i = 0; i < nbSp - 1; i++) {
					final double sx = seq.getX(i), sy = seq.getY(i);
					final double szRaw = seq.getZ(i);
					final double sz = Double.isNaN(szRaw) ? 0.0 : szRaw;
					final double tx = seq.getX(i + 1), ty = seq.getY(i + 1);
					final double tzRaw = seq.getZ(i + 1);
					final double tz = Double.isNaN(tzRaw) ? 0.0 : tzRaw;
					final double dx = tx - sx, dy = ty - sy, dz = tz - sz;
					final double dist = Math.sqrt(dx * dx + dy * dy + dz * dz);
					if (distance - distCur < dist) {
						final double distTravel = distance - distCur;
						final double ratio = distTravel / dist;
						locs.add(GamaPointFactory.create(sx + ratio * dx, sy + ratio * dy, sz + ratio * dz));
						break;
					}
					if (distance - distCur <= dist) {
						locs.add(GamaPointFactory.create(tx, ty, tz));
						break;
					}
					distCur += dist;
				}
			}
		} else if (geom instanceof Polygon poly) { locs.addAll(locsAlongGeometry(poly.getExteriorRing(), rates)); }
		return locs;
	}

	// ---------------------------------------------------------------------------------------------
	// Thai.truongminh@gmail.com
	// Created date:24-Feb-2013: Process for SQL - MAP type
	// Modified: 03-Jan-2014

	/**
	 * Split at.
	 *
	 * @param g
	 *            the g
	 * @param pt
	 *            the pt
	 * @return the i list
	 */
	public static IList<IShape> split_at(final Geometry g, final IPoint pt) {
		final IList<IShape> lines = GamaListFactory.create(Types.GEOMETRY);
		// final IPoint p = GamaPointFactory.create(pt);
		if (g instanceof LineString) {
			final IPoint[] coords = getPointsOf(g);
			int indexTarget = -1;
			double distanceT = Double.MAX_VALUE;
			for (int i = 0; i < coords.length - 1; i++) {
				final double distT = Distance.pointToSegment(pt.toCoordinate(), coords[i].toCoordinate(),
						coords[i + 1].toCoordinate());
				if (distT < distanceT) {
					distanceT = distT;
					indexTarget = i;
				}
			}
			final IPoint[] coords1 = new IPoint[indexTarget + 2];
			for (int i = 0; i <= indexTarget; i++) { coords1[i] = coords[i]; }
			coords1[indexTarget + 1] = pt;
			lines.add(GamaShapeFactory.createFrom(getGeometryFactory().createLineString(coords1, false)));
			final IPoint[] coords2 = new IPoint[coords.length - indexTarget];
			coords2[0] = pt;
			for (int i = indexTarget + 1, k = 1; i < coords.length; i++, k++) { coords2[k] = coords[i]; }
			lines.add(GamaShapeFactory.createFrom(getGeometryFactory().createLineString(coords2, false)));
		} else if (g instanceof final MultiLineString ml) {
			final Point point = getGeometryFactory().createPoint(pt.toCoordinate());
			LineString geom2 = null;
			double distMin = Double.MAX_VALUE;
			for (int i = 0; i < ml.getNumGeometries(); i++) {
				final double dist = ml.getGeometryN(i).distance(point);
				if (dist <= distMin) {
					geom2 = (LineString) ml.getGeometryN(i);
					distMin = dist;
				}
			}
			return split_at(geom2, pt);
		}
		return lines;

	}

	/**
	 * @param intersect
	 * @return
	 */
	public static Type getTypeOf(final Geometry g) {
		if (g == null) return Type.NULL;
		return IShape.JTS_TYPES.get(g.getGeometryType());
	}

	/**
	 * Gets the geometry type.
	 *
	 * @param agents
	 *            the agents
	 * @return the geometry type
	 */
	public static String getGeometryStringType(final List<? extends IShape> agents) {
		String geomType = "";
		boolean isLine = false;
		for (final IShape be : agents) {
			final IShape geom = be.getGeometry();
			if (geom != null) {
				Geometry g2 = cleanAndSimplifyGeometryCollection(geom.getInnerGeometry());
				if (g2 != null) {
					if (g2.getNumGeometries() > 1) {
						if (!isLine && g2.getGeometryN(0).getClass() == Point.class) {
							geomType = Point.class.getSimpleName();
						} else if (g2.getGeometryN(0).getClass() == LineString.class) {
							geomType = LineString.class.getSimpleName();
						} else if (g2.getGeometryN(0).getClass() == Polygon.class) return Polygon.class.getSimpleName();
					} else {
						String geomTypeTmp = g2.getClass().getSimpleName();
						if (geom.getInnerGeometry() instanceof Polygon) return geomTypeTmp;
						if (!isLine) {
							if (g2 instanceof LineString) { isLine = true; }
							geomType = geomTypeTmp;
						}
					}
				}
			}

		}
		if ("DynamicLineString".equals(geomType)) { geomType = LineString.class.getSimpleName(); }
		return geomType;
	}

	/**
	 * Gets the geometry string type.
	 *
	 * @author Alexis Drogoul (alexis.drogoul@ird.fr)
	 * @param be
	 *            the be
	 * @return the geometry string type
	 * @date 30 oct. 2023
	 */
	public static String getGeometryStringType(final IShape be) {
		String geomType = "";
		boolean isLine = false;
		final IShape geom = be.getGeometry();
		if (geom != null) {
			Geometry g2 = cleanAndSimplifyGeometryCollection(geom.getInnerGeometry());
			if (g2 != null) {
				if (g2.getNumGeometries() > 1) {
					if (!isLine && g2.getGeometryN(0).getClass() == Point.class) {
						geomType = Point.class.getSimpleName();
					} else if (g2.getGeometryN(0).getClass() == LineString.class) {
						geomType = LineString.class.getSimpleName();
					} else if (g2.getGeometryN(0).getClass() == Polygon.class) return Polygon.class.getSimpleName();
				} else {
					String geomTypeTmp = g2.getClass().getSimpleName();
					if (geom.getInnerGeometry() instanceof Polygon) return geomTypeTmp;
					if (!isLine) {
						if (g2 instanceof LineString) { isLine = true; }
						geomType = geomTypeTmp;
					}
				}
			}
		}
		if ("DynamicLineString".equals(geomType)) { geomType = LineString.class.getSimpleName(); }
		return geomType;
	}

	/**
	 * Gets the points of.
	 *
	 * @param shape
	 *            the shape
	 * @return the points of
	 */
	public static IPoint[] getPointsOf(final IShape shape) {
		return getPointsOf(shape.getInnerGeometry());
	}

	/**
	 * Gets the points of.
	 *
	 * @param g
	 *            the g
	 * @return the points of
	 */
	public static IPoint[] getPointsOf(final Geometry g) {
		return GamaCoordinateSequenceFactory.pointsOf(g).toPointsArray();
	}

	/**
	 * Gets the first point of.
	 *
	 * @param shape
	 *            the shape
	 * @return the first point of
	 */
	public static IPoint getFirstPointOf(final IShape shape) {
		return shape == null ? null : getFirstPointOf(shape.getInnerGeometry());
	}

	/**
	 * Reads the first coordinate of {@code g} directly from its {@link CoordinateSequence} without calling
	 * {@link Geometry#getCoordinates()} (which would materialize packed {@link GamaCoordinateSequence} arrays).
	 */
	public static IPoint getFirstPointOf(final Geometry g) {
		if (g == null || g.isEmpty()) return null;
		if (g instanceof Point pt) {
			final CoordinateSequence seq = pt.getCoordinateSequence();
			final double z = seq.getZ(0);
			return GamaPointFactory.create(seq.getX(0), seq.getY(0), Double.isNaN(z) ? 0.0 : z);
		}
		if (g instanceof LineString ls) {
			final CoordinateSequence seq = ls.getCoordinateSequence();
			if (seq.size() == 0) return null;
			final double z = seq.getZ(0);
			return GamaPointFactory.create(seq.getX(0), seq.getY(0), Double.isNaN(z) ? 0.0 : z);
		}
		if (g instanceof Polygon p) {
			final CoordinateSequence seq = p.getExteriorRing().getCoordinateSequence();
			if (seq.size() == 0) return null;
			final double z = seq.getZ(0);
			return GamaPointFactory.create(seq.getX(0), seq.getY(0), Double.isNaN(z) ? 0.0 : z);
		}
		if (g instanceof GeometryCollection gc) {
			for (int i = 0, n = gc.getNumGeometries(); i < n; i++) {
				final IPoint pt = getFirstPointOf(gc.getGeometryN(i));
				if (pt != null) return pt;
			}
			return null;
		}
		final Coordinate c = g.getCoordinate();
		return c == null ? null : GamaPointFactory.create(c);
	}

	/**
	 * Gets the last point of.
	 *
	 * @param shape
	 *            the shape
	 * @return the last point of
	 */
	public static IPoint getLastPointOf(final IShape shape) {
		return shape == null ? null : getLastPointOf(shape.getInnerGeometry());
	}

	/**
	 * Reads the last coordinate of {@code g} directly from its {@link CoordinateSequence} without calling
	 * {@link Geometry#getCoordinates()}.
	 */
	public static IPoint getLastPointOf(final Geometry g) {
		if (g == null || g.isEmpty()) return null;
		if (g instanceof Point pt) {
			final CoordinateSequence seq = pt.getCoordinateSequence();
			final double z = seq.getZ(0);
			return GamaPointFactory.create(seq.getX(0), seq.getY(0), Double.isNaN(z) ? 0.0 : z);
		}
		if (g instanceof LineString ls) {
			final CoordinateSequence seq = ls.getCoordinateSequence();
			final int n = seq.size();
			if (n == 0) return null;
			final double z = seq.getZ(n - 1);
			return GamaPointFactory.create(seq.getX(n - 1), seq.getY(n - 1), Double.isNaN(z) ? 0.0 : z);
		}
		if (g instanceof Polygon p) {
			final CoordinateSequence seq = p.getExteriorRing().getCoordinateSequence();
			final int n = seq.size();
			if (n == 0) return null;
			final double z = seq.getZ(n - 1);
			return GamaPointFactory.create(seq.getX(n - 1), seq.getY(n - 1), Double.isNaN(z) ? 0.0 : z);
		}
		if (g instanceof GeometryCollection gc) {
			for (int i = gc.getNumGeometries() - 1; i >= 0; i--) {
				final IPoint pt = getLastPointOf(gc.getGeometryN(i));
				if (pt != null) return pt;
			}
			return null;
		}
		final Coordinate[] cc = g.getCoordinates();
		return cc.length == 0 ? null : GamaPointFactory.create(cc[cc.length - 1]);
	}

	/**
	 * Applies a GeometryComponentFilter to internal geometries. Concerns the geometries contained in multi-geometries,
	 * and the holes in polygons. Limited to one level (i.e. holes in polygons in a MultiPolygon will not be visited)
	 *
	 * @param g
	 *            the geometry to visit
	 * @param f
	 *            the filter to apply
	 */
	public static void applyToInnerGeometries(final Geometry g, final GeometryFilter f) {
		if (g instanceof Polygon) {
			applyToInnerGeometries((Polygon) g, f);
		} else if (g instanceof GeometryCollection) { applyToInnerGeometries((GeometryCollection) g, f); }
	}

	/**
	 * Apply to inner geometries.
	 *
	 * @param g
	 *            the g
	 * @param f
	 *            the f
	 */
	public static void applyToInnerGeometries(final Polygon g, final GeometryFilter f) {
		final int holes = g.getNumInteriorRing();
		if (holes == 0) return;
		for (int i = 0; i < holes; i++) { g.getInteriorRingN(i).apply(f); }
	}

	/**
	 * Apply to inner geometries.
	 *
	 * @param g
	 *            the g
	 * @param f
	 *            the f
	 */
	public static void applyToInnerGeometries(final GeometryCollection g, final GeometryFilter f) {
		final int geoms = g.getNumGeometries();
		if (geoms == 0) return;
		for (int i = 0; i < geoms; i++) {
			final Geometry sub = g.getGeometryN(i);
			sub.apply(f);
		}
	}

	/**
	 * Translate.
	 *
	 * @param geometry
	 *            the geometry
	 * @param previous
	 *            the previous
	 * @param location
	 *            the location
	 */
	public static void translate(final Geometry geometry, final IPoint previous, final IPoint location) {
		final double dx = location.getX() - previous.getX();
		final double dy = location.getY() - previous.getY();
		final double dz = location.getZ() - previous.getZ();
		translate(geometry, dx, dy, dz);
	}

	/**
	 * Translate.
	 *
	 * @param geometry
	 *            the geometry
	 * @param dx
	 *            the dx
	 * @param dy
	 *            the dy
	 * @param dz
	 *            the dz
	 */
	/**
	 * Applies a {@link org.locationtech.jts.geom.CoordinateFilter} via {@link CoordinateSequenceFilter} so packed
	 * {@link GamaCoordinateSequence} instances are updated in place without materializing {@code GamaPoint[]} arrays.
	 */
	public static void applyCoordinateFilter(final Geometry geometry,
			final org.locationtech.jts.geom.CoordinateFilter filter) {
		if (geometry == null || filter == null) return;
		// Reuse a single GamaPoint (both a JTS Coordinate and an IPoint) so GAMA CoordinateFilters that cast
		// Coordinate to IPoint (e.g. Scaling3D.Uniform) work in place without materializing the sequence.
		final Coordinate tmp = GamaPointFactory.create().toCoordinate();
		geometry.apply(new CoordinateSequenceFilter() {
			@Override
			public void filter(final CoordinateSequence seq, final int i) {
				seq.getCoordinate(i, tmp);
				filter.filter(tmp);
				seq.setOrdinate(i, CoordinateSequence.X, tmp.x);
				seq.setOrdinate(i, CoordinateSequence.Y, tmp.y);
				// GAMA ICoordinates always store 3D coordinates even when created with dimension=2 (e.g. 2D shapefiles),
				// so 3D rotations/transforms must always write Z back instead of flattening to z=0.
				if (seq instanceof ICoordinates || seq.getDimension() > 2) {
					seq.setOrdinate(i, CoordinateSequence.Z, tmp.getZ());
				}
			}

			@Override
			public boolean isDone() { return false; }

			@Override
			public boolean isGeometryChanged() { return true; }
		});
	}

	public static void translate(final Geometry geometry, final double dx, final double dy, final double dz) {
		geometry.apply(new CoordinateSequenceFilter() {
			@Override
			public void filter(final CoordinateSequence seq, final int i) {
				seq.setOrdinate(i, CoordinateSequence.X, seq.getX(i) + dx);
				seq.setOrdinate(i, CoordinateSequence.Y, seq.getY(i) + dy);
				final double z = seq.getZ(i);
				seq.setOrdinate(i, CoordinateSequence.Z, (Double.isNaN(z) ? 0.0 : z) + dz);
			}

			@Override
			public boolean isDone() { return false; }

			@Override
			public boolean isGeometryChanged() { return true; }
		});
		geometry.geometryChanged();
	}

	/**
	 * Rotate.
	 *
	 * @param geometry
	 *            the geometry
	 * @param center
	 *            the center
	 * @param rotation
	 *            the rotation
	 */
	public static void rotate(final Geometry geometry, final IPoint center, final AxisAngle rotation) {
		if (rotation == null) return;
		final Rotation3D r = new Rotation3D.CenteredOn(rotation, center);
		applyCoordinateFilter(geometry, r);
		geometry.geometryChanged();
	}

	/**
	 * Gets the y negated coordinates.
	 *
	 * @param geom
	 *            the geom
	 * @return the y negated coordinates
	 */
	public static ICoordinates getYNegatedCoordinates(final Geometry geom) {
		return GamaCoordinateSequenceFactory.pointsOf(geom).yNegated();
	}

	/**
	 * Gets the holes number.
	 *
	 * @param p
	 *            the p
	 * @return the holes number
	 */
	public static int getHolesNumber(final Geometry p) {
		return p instanceof Polygon p2 ? p2.getNumInteriorRing() : 0;
	}

	/**
	 * Geometry collection management.
	 *
	 * @param gjts
	 *            the gjts
	 * @return the geometry
	 */
	public static Geometry geometryCollectionManagement(final Geometry gjts) {
		if (!(gjts instanceof GeometryCollection gc) || gjts instanceof MultiPoint || gjts instanceof MultiLineString
				|| gjts instanceof MultiPolygon)
			return gjts;
		int dimMax = -1;
		boolean toManage = false;
		for (int i = 0; i < gc.getNumGeometries(); i++) {
			Geometry g = gc.getGeometryN(i);
			int dim = g instanceof Point ? 0 : g instanceof LineString ? 1 : 2;
			if (dimMax != -1 && dimMax != dim) { toManage = true; }
			dimMax = Math.max(dimMax, dim);

		}
		if (!toManage) return gc;
		List<Geometry> list = new ArrayList<>();
		for (int i = 0; i < gc.getNumGeometries(); i++) {
			Geometry g = gc.getGeometryN(i);
			if (g.getDimension() == dimMax) { list.add(g); }
		}
		if (list.size() == 1) return list.get(0);
		if (dimMax == 0) {
			Point[] pts = new Point[list.size()];
			for (int i = 0; i < pts.length; i++) { pts[i] = (Point) list.get(i); }
			return getGeometryFactory().createMultiPoint(pts);
		}
		if (dimMax == 1) {
			LineString[] ls = new LineString[list.size()];
			for (int i = 0; i < ls.length; i++) { ls[i] = (LineString) list.get(i); }
			return getGeometryFactory().createMultiLineString(ls);
		}
		Polygon[] ps = new Polygon[list.size()];
		for (int i = 0; i < ps.length; i++) { ps[i] = (Polygon) list.get(i); }
		return getGeometryFactory().createMultiPolygon(ps);
	}

	/**
	 * Geometry collection management. Needs to be documented ...
	 *
	 * @param gg
	 *            the gg
	 * @return the geometry
	 */
	public static Geometry cleanGeometryCollection(final Geometry gg) {
		GeometryCollection gc = gg instanceof GeometryCollection g2 ? g2 : null;
		if (gc == null) return gg;
		boolean isMultiPolygon = true;
		boolean isMultiPoint = true;
		boolean isMultiLine = true;
		final int nb = gc.getNumGeometries();

		for (int i = 0; i < nb; i++) {
			final Geometry g = gc.getGeometryN(i);
			if (!(g instanceof Polygon)) { isMultiPolygon = false; }
			if (!(g instanceof LineString)) { isMultiLine = false; }
			if (!(g instanceof Point)) { isMultiPoint = false; }
		}

		if (isMultiPolygon) {
			final Polygon[] polygons = new Polygon[nb];
			for (int i = 0; i < nb; i++) { polygons[i] = (Polygon) gc.getGeometryN(i); }
			return getGeometryFactory().createMultiPolygon(polygons);
		}
		if (isMultiLine) {
			final LineString[] lines = new LineString[nb];
			for (int i = 0; i < nb; i++) { lines[i] = (LineString) gc.getGeometryN(i); }
			return getGeometryFactory().createMultiLineString(lines);
		}
		if (isMultiPoint) {
			final Point[] points = new Point[nb];
			for (int i = 0; i < nb; i++) { points[i] = (Point) gc.getGeometryN(i); }
			return getGeometryFactory().createMultiPoint(points);
		}

		return gg;
	}

	/**
	 * Geometry collection to simple management.
	 *
	 * @param gg
	 *            the gg
	 * @return the geometry
	 */
	public static Geometry cleanAndSimplifyGeometryCollection(final Geometry gg) {
		if (gg instanceof GeometryCollection gc) {
			final int nb = gc.getNumGeometries();
			List<Polygon> polys = new ArrayList<>();
			List<LineString> lines = new ArrayList<>();
			List<Point> points = new ArrayList<>();

			for (int i = 0; i < nb; i++) {
				final Geometry g = gc.getGeometryN(i);
				switch (g) {
					case Polygon p:
						polys.add(p);
						break;
					case LineString ls:
						lines.add(ls);
						break;
					case Point p:
						points.add(p);
						break;
					case null, default:
						break;
				}
			}
			int size = polys.size();
			if (size > 0) {
				if (size == 1) return polys.get(0);
				return getGeometryFactory().createMultiPolygon(polys.toArray(new Polygon[polys.size()]));
			}
			size = lines.size();
			if (size > 0) {
				if (size == 1) return lines.get(0);
				return getGeometryFactory().createMultiLineString(lines.toArray(new LineString[lines.size()]));
			}
			size = points.size();
			if (size > 0) {
				if (size == 1) return points.get(0);
				return getGeometryFactory().createMultiPoint(points.toArray(new Point[points.size()]));
			}
		}
		return gg;
	}

	/**
	 * Fixes polygon CWS.
	 *
	 * @param g
	 *            the g
	 * @return the geometry
	 */
	public static Geometry fixesPolygonCWS(final Geometry g) {
		if (g instanceof Polygon p) {
			if (p.getNumInteriorRing() == 0) return g;
			final boolean clockwise = Orientation.isCCW(p.getExteriorRing().getCoordinateSequence());
			boolean change = false;
			final int numHoles = p.getNumInteriorRing();
			final LinearRing[] holes = new LinearRing[numHoles];
			final GeometryFactory geomFact = getGeometryFactory();
			for (int i = 0; i < numHoles; i++) {
				final LinearRing hole = p.getInteriorRingN(i);
				final CoordinateSequence seq = hole.getCoordinateSequence();
				final boolean holeCCW = Orientation.isCCW(seq);
				if ((!clockwise && !holeCCW) || (clockwise && holeCCW)) {
					change = true;
					final int n = seq.size();
					final double[] ord = new double[n * 3];
					for (int k = 0; k < n; k++) {
						final int src = n - 1 - k;
						ord[k * 3] = seq.getX(src);
						ord[k * 3 + 1] = seq.getY(src);
						final double z = seq.getZ(src);
						ord[k * 3 + 2] = Double.isNaN(z) ? 0.0 : z;
					}
					holes[i] = geomFact.createLinearRing(GamaCoordinateSequenceFactory.createPacked(3, ord, false));
				} else {
					holes[i] = hole;
				}
			}
			if (change) return geomFact.createPolygon(p.getExteriorRing(), holes);
		} else if (g instanceof GeometryCollection gc) {
			boolean change = false;
			final GeometryFactory geomFact = getGeometryFactory();
			final Geometry[] geometries = new Geometry[gc.getNumGeometries()];
			for (int i = 0; i < gc.getNumGeometries(); i++) {
				final Geometry gg = gc.getGeometryN(i);
				if (gg instanceof Polygon) {
					geometries[i] = fixesPolygonCWS(gg);
					change = true;
				} else {
					geometries[i] = gg;
				}
			}
			if (change) return geomFact.createGeometryCollection(geometries);
		}
		return g;
	}

	/**
	 * Clean geometry.
	 *
	 * @param g
	 *            the g
	 * @return the geometry
	 */
	public static Geometry cleanGeometry(final Geometry g) {
		if (g == null || g.isEmpty()) return g;
		// Use JTS 1.21 GeometryFixer instead of the legacy buffer(0) hack: preserves lines/points and fixes
		// self-intersections without distorting rings or collapsing valid shells to empty.
		final Geometry fixed = GeometryFixer.fix(g);
		if (fixed != null && !fixed.isEmpty()) return fixed;
		if (!(g instanceof Polygon p)) return GeometryUtils.getGeometryFactory().createGeometry(g);
		Geometry g3 = GeometryUtils.getGeometryFactory().createPolygon(p.getExteriorRing(), null);
		for (int i = 0; i < p.getNumInteriorRing(); i++) {
			final Geometry g4 = GeometryUtils.getGeometryFactory().createPolygon(p.getInteriorRingN(i), null);
			g3 = OverlayNGRobust.overlay(g3, g4, OverlayNG.DIFFERENCE);
		}
		return g3;
	}

	/**
	 * Touches.
	 *
	 * @author Alexis Drogoul (alexis.drogoul@ird.fr)
	 * @param g1
	 *            the g 1
	 * @param g2
	 *            the g 2
	 * @return true, if successful
	 * @date 17 sept. 2023
	 */
	/**
	 * Analytical point buffer producing a clockwise regular {@code 4 * quadrantSegments}-gon in packed {@code double[]}
	 * storage, bypassing JTS {@code BufferOp} / {@code OffsetCurveBuilder} / {@code MCIndexNoder} / {@code StrictMath.hypot}.
	 * Falls back to JTS when {@code radius <= 0} or {@code quadrantSegments <= 0}.
	 */
	public static Geometry fastPointBuffer(final Point pt, final double radius, final int quadrantSegments) {
		if (pt == null || pt.isEmpty()) return pt;
		if (radius <= 0.0 || quadrantSegments <= 0) return pt.buffer(radius, quadrantSegments);
		final Coordinate c = pt.getCoordinate();
		if (c == null) return pt.buffer(radius, quadrantSegments);
		return fastPointBuffer(c.x, c.y, c.getZ(), radius, quadrantSegments);
	}

	/**
	 * Analytical point buffer around {@code (cx, cy, cz)} producing a clockwise regular
	 * {@code 4 * quadrantSegments}-gon in packed {@code double[]} storage without allocating a temporary JTS
	 * {@link Point} or invoking JTS {@code BufferOp}. Requires {@code radius > 0} and {@code quadrantSegments > 0}.
	 */
	public static Geometry fastPointBuffer(final double cx, final double cy, final double cz, final double radius,
			final int quadrantSegments) {
		final double safeZ = Double.isNaN(cz) ? 0.0d : cz;
		final int totalSegs = quadrantSegments * 4;
		final double[] packed = new double[(totalSegs + 1) * 3];
		final double step = (2.0 * Math.PI) / totalSegs;
		// Clockwise orientation (y decreases as angle increases in GAMA's screen/math coordinate system matches JTS
		// circle buffer ring after GamaCoordinateSequence CW normalization).
		for (int i = 0, k = 0; i < totalSegs; i++, k += 3) {
			final double angle = i * step;
			packed[k] = cx + radius * Math.cos(angle);
			packed[k + 1] = cy - radius * Math.sin(angle);
			packed[k + 2] = safeZ;
		}
		packed[totalSegs * 3] = packed[0];
		packed[totalSegs * 3 + 1] = packed[1];
		packed[totalSegs * 3 + 2] = packed[2];
		final ICoordinates seq = GamaCoordinateSequenceFactory.createPacked(3, packed, true);
		final GamaGeometryFactory gf = getGeometryFactory();
		return gf.createPolygon(gf.createLinearRing(seq), null);
	}

	/**
	 * Analytical round-cap buffer for points, 2-vertex line segments (capsule), and axis-aligned rectangles (rounded
	 * box), bypassing JTS {@code BufferOp} / {@code MCIndexNoder} while matching its polygonal output and packed
	 * {@link GamaCoordinateSequence} layout. Falls back to {@code geom.buffer(radius, quadrantSegments)} otherwise.
	 */
	public static Geometry fastRoundBuffer(final Geometry geom, final double radius, final int quadrantSegments) {
		if (geom == null || geom.isEmpty()) return geom;
		if (radius <= 0.0 || quadrantSegments <= 0) return geom.buffer(radius, quadrantSegments);
		if (geom instanceof Point pt) return fastPointBuffer(pt, radius, quadrantSegments);
		if (geom instanceof LineString ls && !(geom instanceof LinearRing)) {
			final int numPts = ls.getNumPoints();
			if (numPts == 2) {
				final CoordinateSequence seq = ls.getCoordinateSequence();
				return fastSegmentRoundBuffer(seq.getX(0), seq.getY(0), seq.getZ(0), seq.getX(1), seq.getY(1), radius,
						quadrantSegments);
			}
			if (numPts >= 3 && numPts <= 128) {
				final Geometry polyBuf = fastPolylineRoundBuffer(ls.getCoordinateSequence(), radius, quadrantSegments);
				if (polyBuf != null) return polyBuf;
			}
		}
		if (geom instanceof Polygon poly && poly.getNumInteriorRing() == 0 && poly.isRectangle()) {
			final Envelope env = poly.getEnvelopeInternal();
			final double minX = env.getMinX(), maxX = env.getMaxX();
			final double minY = env.getMinY(), maxY = env.getMaxY();
			final int nPts = 4 * (quadrantSegments + 1) + 1;
			final double[] packed = new double[nPts * 3];
			final double step = (Math.PI * 0.5) / quadrantSegments;
			int k = 0;
			// Emit directly in clockwise order (matching JTS BufferOp) so createPacked needs no reversal.
			// Top-left corner: pi -> pi/2
			for (int i = 0; i <= quadrantSegments; i++) {
				final double a = Math.PI - i * step;
				packed[k++] = minX + radius * Math.cos(a);
				packed[k++] = maxY + radius * Math.sin(a);
				packed[k++] = 0.0;
			}
			// Top-right corner: pi/2 -> 0
			for (int i = 0; i <= quadrantSegments; i++) {
				final double a = Math.PI * 0.5 - i * step;
				packed[k++] = maxX + radius * Math.cos(a);
				packed[k++] = maxY + radius * Math.sin(a);
				packed[k++] = 0.0;
			}
			// Bottom-right corner: 0 -> -pi/2
			for (int i = 0; i <= quadrantSegments; i++) {
				final double a = -i * step;
				packed[k++] = maxX + radius * Math.cos(a);
				packed[k++] = minY + radius * Math.sin(a);
				packed[k++] = 0.0;
			}
			// Bottom-left corner: -pi/2 -> -pi
			for (int i = 0; i <= quadrantSegments; i++) {
				final double a = -Math.PI * 0.5 - i * step;
				packed[k++] = minX + radius * Math.cos(a);
				packed[k++] = minY + radius * Math.sin(a);
				packed[k++] = 0.0;
			}
			packed[k] = packed[0];
			packed[k + 1] = packed[1];
			packed[k + 2] = 0.0;
			final ICoordinates outSeq = GamaCoordinateSequenceFactory.createPacked(3, packed, true);
			final GamaGeometryFactory gf = getGeometryFactory();
			return gf.createPolygon(gf.createLinearRing(outSeq), null);
		}
		return geom.buffer(radius, quadrantSegments);
	}

	private static Geometry fastSegmentRoundBuffer(final double x0, final double y0, final double z0, final double x1,
			final double y1, final double radius, final int quadrantSegments) {
		final double dx = x1 - x0, dy = y1 - y0;
		final double lenSq = dx * dx + dy * dy;
		if (lenSq == 0.0) {
			return fastPointBuffer(
					getGeometryFactory().createPoint(
							GamaPointFactory.create(x0, y0, Double.isNaN(z0) ? 0.0 : z0).toCoordinate()),
					radius, quadrantSegments);
		}
		final double len = Math.sqrt(lenSq);
		final double tx = dx / len, ty = dy / len;
		final double nx = -ty, ny = tx;
		final int semiSteps = quadrantSegments * 2;
		final int nPts = 2 * (semiSteps + 1) + 1;
		final double[] packed = new double[nPts * 3];
		final double step = Math.PI / semiSteps;
		int k = 0;
		// Emit directly in JTS clockwise order starting at P1 + r*(+N) so:
		// 1) GamaCoordinateSequence CW normalization needs no reversal, and
		// 2) the closing edge [n-2] -> [n-1] runs along the left offset from P0 to P1 (matching JTS BufferOp so
		//    `draw (line([p0, p1]) + r) end_arrow: ...` places the arrowhead at P1 pointing forward along P0 -> P1).
		// Semicircle CW around (x1, y1): from left-normal (nx,ny) through front (tx,ty) to right-normal (-nx,-ny)
		// Exact endpoints (i == 0, i == semiSteps) avoid cos(pi/2) ~= 6.12e-17 drift on axis-aligned segments.
		for (int i = 0; i <= semiSteps; i++) {
			final double ca, sa;
			if (i == 0) {
				ca = 0.0;
				sa = radius;
			} else if (i == semiSteps) {
				ca = 0.0;
				sa = -radius;
			} else {
				final double angle = Math.PI * 0.5 - i * step;
				ca = Math.cos(angle) * radius;
				sa = Math.sin(angle) * radius;
			}
			packed[k++] = x1 + ca * tx + sa * nx;
			packed[k++] = y1 + ca * ty + sa * ny;
			packed[k++] = 0.0;
		}
		// Semicircle CW around (x0, y0): from right-normal (-nx,-ny) through back (-tx,-ty) to left-normal (nx,ny)
		for (int i = 0; i <= semiSteps; i++) {
			final double ca, sa;
			if (i == 0) {
				ca = 0.0;
				sa = -radius;
			} else if (i == semiSteps) {
				ca = 0.0;
				sa = radius;
			} else {
				final double angle = -Math.PI * 0.5 - i * step;
				ca = Math.cos(angle) * radius;
				sa = Math.sin(angle) * radius;
			}
			packed[k++] = x0 + ca * tx + sa * nx;
			packed[k++] = y0 + ca * ty + sa * ny;
			packed[k++] = 0.0;
		}
		packed[k] = packed[0];
		packed[k + 1] = packed[1];
		packed[k + 2] = 0.0;
		final ICoordinates outSeq = GamaCoordinateSequenceFactory.createPacked(3, packed, true);
		final GamaGeometryFactory gf = getGeometryFactory();
		return gf.createPolygon(gf.createLinearRing(outSeq), null);
	}

	/**
	 * Analytical round-cap buffer for simple, non-self-intersecting multi-segment polylines (3..128 vertices). Verifies
	 * strict non-foldback miter insets on every segment and {@code > 2 * radius} global clearance between non-adjacent
	 * segments so the output is guaranteed to be a valid, hole-free simple JTS Polygon matching
	 * {@code LineString.buffer(radius, quadrantSegments)}; returns {@code null} on hairpins, tight loops, or short
	 * inner-foldback segments so the caller falls back cleanly to JTS {@code BufferOp}.
	 */
	private static Geometry fastPolylineRoundBuffer(final CoordinateSequence seq, final double radius,
			final int quadrantSegments) {
		final int rawN = seq.size();
		final double[] px = new double[rawN];
		final double[] py = new double[rawN];
		int m = 0;
		for (int i = 0; i < rawN; i++) {
			final double x = seq.getX(i), y = seq.getY(i);
			if (m == 0 || x != px[m - 1] || y != py[m - 1]) {
				px[m] = x;
				py[m] = y;
				m++;
			}
		}
		if (m < 2) {
			final double z0 = seq.getZ(0);
			return fastPointBuffer(
					getGeometryFactory().createPoint(
							GamaPointFactory.create(px[0], py[0], Double.isNaN(z0) ? 0.0 : z0).toCoordinate()),
					radius, quadrantSegments);
		}
		if (m == 2) return fastSegmentRoundBuffer(px[0], py[0], seq.getZ(0), px[1], py[1], radius, quadrantSegments);
		// Closed polylines form an annulus with an interior hole -> let JTS BufferOp handle them.
		if (px[0] == px[m - 1] && py[0] == py[m - 1]) return null;

		final int segs = m - 1;
		final double[] len = new double[segs];
		final double[] tx = new double[segs];
		final double[] ty = new double[segs];
		final double[] nx = new double[segs];
		final double[] ny = new double[segs];
		final double[] sMinX = new double[segs];
		final double[] sMaxX = new double[segs];
		final double[] sMinY = new double[segs];
		final double[] sMaxY = new double[segs];
		for (int j = 0; j < segs; j++) {
			final double x0 = px[j], y0 = py[j], x1 = px[j + 1], y1 = py[j + 1];
			final double dx = x1 - x0, dy = y1 - y0;
			final double l = Math.hypot(dx, dy);
			if (l == 0.0 || !Double.isFinite(l)) return null;
			len[j] = l;
			final double utx = dx / l, uty = dy / l;
			tx[j] = utx;
			ty[j] = uty;
			nx[j] = -uty;
			ny[j] = utx;
			if (x0 < x1) { sMinX[j] = x0; sMaxX[j] = x1; } else { sMinX[j] = x1; sMaxX[j] = x0; }
			if (y0 < y1) { sMinY[j] = y0; sMaxY[j] = y1; } else { sMinY[j] = y1; sMaxY[j] = y0; }
		}

		// Condition A: verify moderate turns (< ~148 deg) and strictly positive inner offset lengths on every segment.
		final double[] dot = new double[segs];
		final double[] cross = new double[segs];
		final double[] inset = new double[segs];
		final double[] leftStartIns = new double[segs];
		final double[] leftEndIns = new double[segs];
		final double[] rightStartIns = new double[segs];
		final double[] rightEndIns = new double[segs];
		final double arcUnit = (Math.PI * 0.5) / quadrantSegments;
		int maxPts = (quadrantSegments * 2 + 1) * 2 + 4;
		for (int i = 1; i < segs; i++) {
			final double d = tx[i - 1] * tx[i] + ty[i - 1] * ty[i];
			final double c = tx[i - 1] * ty[i] - ty[i - 1] * tx[i];
			if (d <= -0.85) return null; // sharp hairpin -> JTS
			dot[i] = d;
			cross[i] = c;
			final double ac = Math.abs(c);
			if (ac > 1e-12) {
				final double ins = radius * ac / (1.0 + d);
				inset[i] = ins;
				if (c > 0.0) {
					leftEndIns[i - 1] = ins;
					leftStartIns[i] = ins;
				} else {
					rightEndIns[i - 1] = ins;
					rightStartIns[i] = ins;
				}
				final double theta = Math.atan2(ac, d);
				maxPts += Math.max(1, (int) Math.ceil(theta / arcUnit)) + 2;
			}
			maxPts += 2;
		}
		for (int j = 0; j < segs; j++) {
			final double limit = 0.98 * len[j];
			if (leftStartIns[j] + leftEndIns[j] >= limit || rightStartIns[j] + rightEndIns[j] >= limit) return null;
		}

		// Condition B: verify > 2*radius clearance between all non-adjacent segments (fast AABB reject first).
		final double minClear = 2.0 * radius * 1.02;
		final double minClearSq = minClear * minClear;
		for (int a = 0; a < segs - 2; a++) {
			final double aMinX = sMinX[a] - minClear, aMaxX = sMaxX[a] + minClear;
			final double aMinY = sMinY[a] - minClear, aMaxY = sMaxY[a] + minClear;
			final double ax0 = px[a], ay0 = py[a], ax1 = px[a + 1], ay1 = py[a + 1];
			for (int b = a + 2; b < segs; b++) {
				if (sMaxX[b] < aMinX || sMinX[b] > aMaxX || sMaxY[b] < aMinY || sMinY[b] > aMaxY) { continue; }
				if (segmentToSegmentDistSq(ax0, ay0, ax1, ay1, px[b], py[b], px[b + 1], py[b + 1]) <= minClearSq)
					return null;
			}
		}

		// Build exact CLOCKWISE outer boundary directly into packed [x, y, z, ...] starting at P[segs] + r*(+N[last])
		// so createPacked needs no reversal and the closing edge [n-2] -> [n-1] runs forward along the final segment
		// onto P[segs] (keeping `draw (polyline + r) end_arrow: ...` oriented forward at the end of the polyline).
		final double[] buf = new double[maxPts * 3];
		int k = 0;
		final int semiSteps = quadrantSegments * 2;
		final double semiStep = Math.PI / semiSteps;
		final int last = segs - 1;

		// 1. End semicircle CW around P[segs] from left-normal (+N[last]) through +T[last] to right-normal (-N[last])
		// Exact endpoints (s == 0, s == semiSteps) avoid cos(pi/2) ~= 6.12e-17 drift vs startX/startY.
		for (int s = 0; s <= semiSteps; s++) {
			final double ca, sa;
			if (s == 0) {
				ca = 0.0;
				sa = radius;
			} else if (s == semiSteps) {
				ca = 0.0;
				sa = -radius;
			} else {
				final double angle = Math.PI * 0.5 - s * semiStep;
				ca = Math.cos(angle) * radius;
				sa = Math.sin(angle) * radius;
			}
			k = appendDistinct(buf, k, px[segs] + ca * tx[last] + sa * nx[last],
					py[segs] + ca * ty[last] + sa * ny[last]);
		}

		// 2. Backward along RIGHT side (interior vertices segs-1 .. 1)
		for (int i = segs - 1; i >= 1; i--) {
			final double c = cross[i];
			if (c > 1e-12) {
				// Left turn -> RIGHT side is outer circular arc CW from -N[i] by -theta to -N[i-1]
				final double theta = Math.atan2(c, dot[i]);
				final int steps = Math.max(1, (int) Math.ceil(theta / arcUnit));
				final double a0 = Math.atan2(-ny[i], -nx[i]);
				final double dA = -theta / steps;
				k = appendDistinct(buf, k, px[i] - radius * nx[i], py[i] - radius * ny[i]);
				for (int s = 1; s < steps; s++) {
					final double a = a0 + s * dA;
					k = appendDistinct(buf, k, px[i] + radius * Math.cos(a), py[i] + radius * Math.sin(a));
				}
				k = appendDistinct(buf, k, px[i] - radius * nx[i - 1], py[i] - radius * ny[i - 1]);
			} else if (c < -1e-12) {
				// Right turn -> RIGHT side is inner miter point
				final double ins = inset[i];
				k = appendDistinct(buf, k, px[i] - radius * nx[i - 1] - ins * tx[i - 1],
						py[i] - radius * ny[i - 1] - ins * ty[i - 1]);
			}
		}

		// 3. Start semicircle CW around P[0] from right-normal (-N[0]) through -T[0] to left-normal (+N[0])
		for (int s = 0; s <= semiSteps; s++) {
			final double ca, sa;
			if (s == 0) {
				ca = 0.0;
				sa = -radius;
			} else if (s == semiSteps) {
				ca = 0.0;
				sa = radius;
			} else {
				final double angle = -Math.PI * 0.5 - s * semiStep;
				ca = Math.cos(angle) * radius;
				sa = Math.sin(angle) * radius;
			}
			k = appendDistinct(buf, k, px[0] + ca * tx[0] + sa * nx[0], py[0] + ca * ty[0] + sa * ny[0]);
		}

		// 4. Forward along LEFT side (interior vertices 1 .. segs-1)
		for (int i = 1; i < segs; i++) {
			final double c = cross[i];
			if (c < -1e-12) {
				// Right turn -> LEFT side is outer circular arc CW from +N[i-1] by -|theta| to +N[i]
				final double theta = Math.atan2(-c, dot[i]);
				final int steps = Math.max(1, (int) Math.ceil(theta / arcUnit));
				final double a0 = Math.atan2(ny[i - 1], nx[i - 1]);
				final double dA = -theta / steps;
				k = appendDistinct(buf, k, px[i] + radius * nx[i - 1], py[i] + radius * ny[i - 1]);
				for (int s = 1; s < steps; s++) {
					final double a = a0 + s * dA;
					k = appendDistinct(buf, k, px[i] + radius * Math.cos(a), py[i] + radius * Math.sin(a));
				}
				k = appendDistinct(buf, k, px[i] + radius * nx[i], py[i] + radius * ny[i]);
			} else if (c > 1e-12) {
				// Left turn -> LEFT side is inner miter point
				final double ins = inset[i];
				k = appendDistinct(buf, k, px[i] + radius * nx[i - 1] - ins * tx[i - 1],
						py[i] + radius * ny[i - 1] - ins * ty[i - 1]);
			}
		}

		// 5. Close ring bit-identically onto buf[0], buf[1] (required by JTS LinearRing.validateConstruction).
		if (k < 9) return null;
		final double firstX = buf[0], firstY = buf[1];
		if (Math.abs(buf[k - 3] - firstX) < 1e-12 && Math.abs(buf[k - 2] - firstY) < 1e-12) {
			k -= 3;
		}
		buf[k++] = firstX;
		buf[k++] = firstY;
		buf[k++] = 0.0;
		if (k < 12) return null;

		final double[] packed = k == buf.length ? buf : Arrays.copyOf(buf, k);
		final ICoordinates outSeq = GamaCoordinateSequenceFactory.createPacked(3, packed, true);
		final GamaGeometryFactory gf = getGeometryFactory();
		return gf.createPolygon(gf.createLinearRing(outSeq), null);
	}

	private static int appendDistinct(final double[] buf, final int k, final double x, final double y) {
		if (k >= 3 && Math.abs(buf[k - 3] - x) < 1e-12 && Math.abs(buf[k - 2] - y) < 1e-12) return k;
		buf[k] = x;
		buf[k + 1] = y;
		buf[k + 2] = 0.0;
		return k + 3;
	}

	private static double pointToSegDistSq(final double px, final double py, final double ax, final double ay,
			final double bx, final double by) {
		final double dx = bx - ax, dy = by - ay;
		final double lenSq = dx * dx + dy * dy;
		if (lenSq == 0.0) {
			final double ex = px - ax, ey = py - ay;
			return ex * ex + ey * ey;
		}
		double t = ((px - ax) * dx + (py - ay) * dy) / lenSq;
		if (t < 0.0) { t = 0.0; } else if (t > 1.0) { t = 1.0; }
		final double ex = px - (ax + t * dx), ey = py - (ay + t * dy);
		return ex * ex + ey * ey;
	}

	/**
	 * Squared 2D Euclidean distance between two line segments {@code A0-A1} and {@code B0-B1} with zero allocations.
	 */
	public static double segmentToSegmentDistSq(final double ax0, final double ay0, final double ax1, final double ay1,
			final double bx0, final double by0, final double bx1, final double by1) {
		// Proper intersection test via cross-product straddling
		final double dax = ax1 - ax0, day = ay1 - ay0;
		final double dbx = bx1 - bx0, dby = by1 - by0;
		final double c1 = dax * (by0 - ay0) - day * (bx0 - ax0);
		final double c2 = dax * (by1 - ay0) - day * (bx1 - ax0);
		final double c3 = dbx * (ay0 - by0) - dby * (ax0 - bx0);
		final double c4 = dbx * (ay1 - by0) - dby * (ax1 - bx0);
		if (((c1 > 0 && c2 < 0) || (c1 < 0 && c2 > 0)) && ((c3 > 0 && c4 < 0) || (c3 < 0 && c4 > 0))) return 0.0;
		double d = pointToSegDistSq(ax0, ay0, bx0, by0, bx1, by1);
		double d2 = pointToSegDistSq(ax1, ay1, bx0, by0, bx1, by1);
		if (d2 < d) { d = d2; }
		d2 = pointToSegDistSq(bx0, by0, ax0, ay0, ax1, ay1);
		if (d2 < d) { d = d2; }
		d2 = pointToSegDistSq(bx1, by1, ax0, ay0, ax1, ay1);
		return d2 < d ? d2 : d;
	}

	/**
	 * Returns {@code true} if {@code ring} is a strictly non-self-intersecting convex polygon ring (O(V), zero
	 * allocations). Used by {@code around()} to construct the annulus hole directly without JTS {@code OverlayOp}.
	 */
	public static boolean isConvexRing(final LinearRing ring) {
		if (ring == null) return false;
		final CoordinateSequence seq = ring.getCoordinateSequence();
		final int n = seq.size() - 1; // excluding closing duplicate vertex
		if (n < 3) return false;
		int sign = 0;
		for (int i = 0; i < n; i++) {
			final int i1 = (i + 1) % n;
			final int i2 = (i + 2) % n;
			final double x0 = seq.getX(i), y0 = seq.getY(i);
			final double x1 = seq.getX(i1), y1 = seq.getY(i1);
			final double x2 = seq.getX(i2), y2 = seq.getY(i2);
			final double cross = (x1 - x0) * (y2 - y1) - (y1 - y0) * (x2 - x1);
			if (cross > 0.0) {
				if (sign < 0) return false;
				sign = 1;
			} else if (cross < 0.0) {
				if (sign > 0) return false;
				sign = -1;
			}
		}
		return sign != 0;
	}

	/**
	 * Builds an axis-aligned rectangular polygon centered at {@code (cx, cy)} with half-extent {@code halfSize},
	 * avoiding {@code pt.buffer(halfSize).getEnvelope()}.
	 */
	public static Geometry fastPointEnvelope(final double cx, final double cy, final double halfSize) {
		final double minX = cx - halfSize, maxX = cx + halfSize;
		final double minY = cy - halfSize, maxY = cy + halfSize;
		final double[] packed = new double[] {
				minX, minY, 0.0,
				minX, maxY, 0.0,
				maxX, maxY, 0.0,
				maxX, minY, 0.0,
				minX, minY, 0.0
		};
		final ICoordinates seq = GamaCoordinateSequenceFactory.createPacked(3, packed, true);
		final GamaGeometryFactory gf = getGeometryFactory();
		return gf.createPolygon(gf.createLinearRing(seq), null);
	}

	/**
	 * Squared 2D Euclidean distance from point {@code (px, py)} to line segment {@code (ax, ay)-(bx, by)}
	 * with zero heap allocations.
	 */
	public static double pointToSegmentDistSq(final double px, final double py, final double ax, final double ay,
			final double bx, final double by) {
		return pointToSegDistSq(px, py, ax, ay, bx, by);
	}

	/**
	 * Minimum squared 2D Euclidean distance from {@code (px, py)} to a {@link CoordinateSequence}, looping directly
	 * over packed {@code double[]} storage when available to avoid virtual calls and allocations.
	 */
	private static double fastPointToSequenceDistSq(final double px, final double py, final CoordinateSequence cs) {
		if (cs instanceof GamaCoordinateSequence gcs) {
			final double[] ord = gcs.getPackedOrdinatesOrNull();
			if (ord != null) {
				final int len = ord.length;
				if (len == 0) return Double.POSITIVE_INFINITY;
				double x0 = ord[0], y0 = ord[1];
				if (len == 3) {
					final double dx = px - x0, dy = py - y0;
					return dx * dx + dy * dy;
				}
				double minSq = Double.POSITIVE_INFINITY;
				for (int k = 3; k < len; k += 3) {
					final double x1 = ord[k], y1 = ord[k + 1];
					final double distSq = pointToSegDistSq(px, py, x0, y0, x1, y1);
					if (distSq < minSq) {
						minSq = distSq;
						if (minSq == 0.0) return 0.0;
					}
					x0 = x1;
					y0 = y1;
				}
				return minSq;
			}
		}
		final int n = cs.size();
		if (n == 0) return Double.POSITIVE_INFINITY;
		double x0 = cs.getX(0), y0 = cs.getY(0);
		if (n == 1) {
			final double dx = px - x0, dy = py - y0;
			return dx * dx + dy * dy;
		}
		double minSq = Double.POSITIVE_INFINITY;
		for (int i = 1; i < n; i++) {
			final double x1 = cs.getX(i), y1 = cs.getY(i);
			final double distSq = pointToSegDistSq(px, py, x0, y0, x1, y1);
			if (distSq < minSq) {
				minSq = distSq;
				if (minSq == 0.0) return 0.0;
			}
			x0 = x1;
			y0 = y1;
		}
		return minSq;
	}

	/**
	 * Analytical 2D Euclidean squared distance from point {@code (px, py)} to a {@link LineString} (zero allocations).
	 */
	public static double fastPointToLineStringDistSq(final double px, final double py, final LineString ls) {
		return fastPointToSequenceDistSq(px, py, ls.getCoordinateSequence());
	}

	/**
	 * Analytical 2D Euclidean distance from point {@code (px, py)} to a {@link LineString}, computing squared distances
	 * over packed coordinates with a single {@link Math#sqrt} at the end (zero allocations, zero {@code StrictMath.hypot}).
	 */
	public static double fastPointToLineStringDistance(final double px, final double py, final LineString ls) {
		final double minSq = fastPointToSequenceDistSq(px, py, ls.getCoordinateSequence());
		return minSq == Double.POSITIVE_INFINITY ? Double.POSITIVE_INFINITY : Math.sqrt(minSq);
	}

	private static double pointToEnvelopeDistSq(final double px, final double py, final Envelope env) {
		double dx = 0.0;
		if (px < env.getMinX()) {
			dx = env.getMinX() - px;
		} else if (px > env.getMaxX()) {
			dx = px - env.getMaxX();
		}
		double dy = 0.0;
		if (py < env.getMinY()) {
			dy = env.getMinY() - py;
		} else if (py > env.getMaxY()) {
			dy = py - env.getMaxY();
		}
		return dx * dx + dy * dy;
	}

	private static double fastPointToPolygonDistSq(final double px, final double py, final Polygon poly) {
		if (poly == null || poly.isEmpty()) return 0.0;
		final LinearRing ext = poly.getExteriorRing();
		final Envelope env = poly.getEnvelopeInternal();
		// Outside the polygon bounding box -> guaranteed outside exterior ring, skip point-in-ring test.
		if (px < env.getMinX() || px > env.getMaxX() || py < env.getMinY() || py > env.getMaxY()) {
			return fastPointToSequenceDistSq(px, py, ext.getCoordinateSequence());
		}
		final int extLoc = locatePointInLinearRing(px, py, ext);
		if (extLoc == Location.BOUNDARY) return 0.0;
		if (extLoc == Location.EXTERIOR) return fastPointToSequenceDistSq(px, py, ext.getCoordinateSequence());
		final int numHoles = poly.getNumInteriorRing();
		for (int i = 0; i < numHoles; i++) {
			final LinearRing hole = poly.getInteriorRingN(i);
			final Envelope hEnv = hole.getEnvelopeInternal();
			if (px < hEnv.getMinX() || px > hEnv.getMaxX() || py < hEnv.getMinY() || py > hEnv.getMaxY()) { continue; }
			final int hLoc = locatePointInLinearRing(px, py, hole);
			if (hLoc == Location.BOUNDARY) return 0.0;
			// Strictly inside a disjoint valid hole -> nearest point on polygon lies on this hole's ring.
			if (hLoc == Location.INTERIOR) return fastPointToSequenceDistSq(px, py, hole.getCoordinateSequence());
		}
		return 0.0;
	}

	/**
	 * Zero-allocation squared 2D Euclidean distance from point {@code (px, py)} to a {@link Polygon} or
	 * {@link MultiPolygon}.
	 */
	public static double fastPointToPolygonDistSq(final double px, final double py, final Geometry geom) {
		if (geom == null || geom.isEmpty()) return 0.0;
		if (geom instanceof Polygon poly) return fastPointToPolygonDistSq(px, py, poly);
		if (geom instanceof MultiPolygon mp) {
			final int n = mp.getNumGeometries();
			double minSq = Double.POSITIVE_INFINITY;
			for (int i = 0; i < n; i++) {
				final Polygon poly = (Polygon) mp.getGeometryN(i);
				if (poly.isEmpty()) { continue; }
				if (minSq < Double.POSITIVE_INFINITY
						&& pointToEnvelopeDistSq(px, py, poly.getEnvelopeInternal()) >= minSq) {
					continue;
				}
				final double dSq = fastPointToPolygonDistSq(px, py, poly);
				if (dSq == 0.0) return 0.0;
				if (dSq < minSq) { minSq = dSq; }
			}
			return minSq == Double.POSITIVE_INFINITY ? 0.0 : minSq;
		}
		final double d = geom.distance(getGeometryFactory().createPoint(new Coordinate(px, py)));
		return d * d;
	}

	/**
	 * Zero-allocation 2D Euclidean distance from point {@code (px, py)} to a {@link Polygon} or {@link MultiPolygon},
	 * bypassing JTS's brute-force {@code DistanceOp} (which materializes {@code Coordinate[]} and allocates per-segment
	 * envelopes).
	 */
	public static double fastPointToPolygonDistance(final double px, final double py, final Geometry geom) {
		return Math.sqrt(fastPointToPolygonDistSq(px, py, geom));
	}

	public static boolean robustTouches(final Geometry g1, final Geometry g2) {
		if (g1 == null || g2 == null || g1.isEmpty() || g2.isEmpty()) return false;
		if (!g1.getEnvelopeInternal().intersects(g2.getEnvelopeInternal())) return false;
		try {
			return g1.touches(g2);
		} catch (final Exception e) {
			try {
				return g1.buffer(0).touches(g2.buffer(0));
			} catch (final Exception e2) {
				return false;
			}
		}
	}

	/**
	 * Robust partially overlaps.
	 *
	 * @author Alexis Drogoul (alexis.drogoul@ird.fr)
	 * @param g1
	 *            the g 1
	 * @param g2
	 *            the g 2
	 * @return true, if successful
	 * @date 17 sept. 2023
	 */
	public static boolean robustPartiallyOverlaps(final Geometry g1, final Geometry g2) {
		if (g1 == null || g2 == null || g1.isEmpty() || g2.isEmpty()) return false;
		if (!g1.getEnvelopeInternal().intersects(g2.getEnvelopeInternal())) return false;
		try {
			return g1.overlaps(g2);
		} catch (final Exception e) {
			try {
				return g1.buffer(0).overlaps(g2.buffer(0));
			} catch (final Exception e2) {
				return false;
			}
		}
	}

	/**
	 * Robust crosses.
	 *
	 * @author Alexis Drogoul (alexis.drogoul@ird.fr)
	 * @param s1
	 *            the s 1
	 * @param s1
	 *            the s 1
	 * @return true, if successful
	 * @date 17 sept. 2023
	 */
	public static boolean robustCrosses(final Geometry g1, final Geometry g2) {
		if (g1 == null || g2 == null || g1.isEmpty() || g2.isEmpty()) return false;
		if (!g1.getEnvelopeInternal().intersects(g2.getEnvelopeInternal())) return false;
		// WARNING Only 2D now
		try {
			return g1.crosses(g2);
		} catch (final TopologyException e) {
			try {
				return g1.buffer(0).crosses(g2.buffer(0));
			} catch (final TopologyException e2) {
				return false;
			}
		}
	}

	/**
	 * Robust intersects.
	 *
	 * @author Alexis Drogoul (alexis.drogoul@ird.fr)
	 * @param s1
	 *            the s 1
	 * @param s2
	 *            the s 2
	 * @return true, if successful
	 * @date 17 sept. 2023
	 */
	public static boolean robustIntersects(final Geometry g1, final Geometry g2) {
		if (g1 == null || g2 == null || g1.isEmpty() || g2.isEmpty()) return false;
		if (!g1.getEnvelopeInternal().intersects(g2.getEnvelopeInternal())) return false;
		if (g2.getNumPoints() == 1) return POINT_LOCATOR.intersects(g2.getCoordinate(), g1);
		// WARNING Only 2D now
		try {
			return g1.intersects(g2);
		} catch (final Exception e) {
			try {
				return g1.buffer(0).intersects(g2.buffer(0));
			} catch (final Exception e2) {
				return false;
			}
		}
	}

	/**
	 * Robust covers.
	 *
	 * @author Alexis Drogoul (alexis.drogoul@ird.fr)
	 * @param s1
	 *            the s 1
	 * @param s2
	 *            the s 2
	 * @return true, if successful
	 * @date 17 sept. 2023
	 */
	public static boolean robustCovers(final Geometry g1, final Geometry g2) {
		if (g1 == null || g2 == null || g1.isEmpty() || g2.isEmpty()) return false;
		if (!g1.getEnvelopeInternal().covers(g2.getEnvelopeInternal())) return false;
		if (g2.getNumPoints() == 1) return POINT_LOCATOR.intersects(g2.getCoordinate(), g1);
		// WARNING Only 2D now
		try {
			return g1.covers(g2);
		} catch (final Exception e) {
			try {
				return g1.buffer(0).covers(g2.buffer(0));
			} catch (final Exception e2) {
				return false;
			}
		}
	}

	/**
	 * @param geom1
	 * @param geom2
	 * @return
	 */
	public static Geometry robustUnion(final Geometry geom1, final Geometry geom2) {
		Geometry geom = null;
		try {
			geom = OverlayNGRobust.overlay(geom1, geom2, OverlayNG.UNION);
		} catch (final Exception e) {
			try {
				final PrecisionModel pm = new PrecisionModel(PrecisionModel.FLOATING_SINGLE);
				geom = GeometryPrecisionReducer.reducePointwise(geom1, pm)
						.union(GeometryPrecisionReducer.reducePointwise(geom2, pm));
			} catch (final Exception e1) {
				try {
					geom = geom1.buffer(0.01, 0, BufferParameters.CAP_SQUARE)
							.union(geom2.buffer(0.01, 0, BufferParameters.CAP_SQUARE));

				} catch (final Exception e2) {}
			}
		}
		return geom;
	}

	/**
	 * @param innerGeometry
	 * @param innerGeometry2
	 * @return
	 */
	public static Geometry robustIntersection(final Geometry geom1, final Geometry geom2) {
		Geometry geom = null;
		try {
			geom = OverlayNGRobust.overlay(geom1, geom2, OverlayNG.INTERSECTION);
		} catch (final Exception ex) {
			try {
				final PrecisionModel pm = new PrecisionModel(PrecisionModel.FLOATING_SINGLE);
				geom = GeometryPrecisionReducer.reducePointwise(geom1, pm)
						.intersection(GeometryPrecisionReducer.reducePointwise(geom2, pm));
			} catch (final Exception e) {
				try {
					geom = geom1.buffer(0.01, BufferParameters.DEFAULT_QUADRANT_SEGMENTS, BufferParameters.CAP_FLAT)
							.intersection(geom2.buffer(0.01, BufferParameters.DEFAULT_QUADRANT_SEGMENTS,
									BufferParameters.CAP_FLAT));
				} catch (final Exception e2) {}
			}
		}
		return geom;
	}

	/**
	 * Gets the geometry factory.
	 *
	 * @return the geometry factory
	 */
	public static GamaGeometryFactory getGeometryFactory() {
		if (GEOMETRY_FACTORY == null) { GEOMETRY_FACTORY = new GamaGeometryFactory(); }
		return GEOMETRY_FACTORY;
	}
}
