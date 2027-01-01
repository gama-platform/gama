/*******************************************************************************************************
 *
 * GamaShape.java, in gama.core, is part of the source code of the GAMA modeling and simulation platform (v.2025-03).
 *
 * (c) 2007-2026 UMI 209 UMMISCO IRD/SU & Partners (IRIT, MIAT, ESPACE-DEV, CTU)
 *
 * Visit https://github.com/gama-platform/gama for license information and contacts.
 *
 ********************************************************************************************************/
package gama.core.geometry;

import static gama.api.gaml.types.Types.POINT;
import static gama.api.utils.geometry.GeometryUtils.getGeometryFactory;
import static gama.api.utils.geometry.GeometryUtils.rotate;
import static gama.api.utils.geometry.GeometryUtils.translate;

import org.locationtech.jts.geom.Coordinate;
import org.locationtech.jts.geom.Geometry;
import org.locationtech.jts.geom.GeometryCollection;
import org.locationtech.jts.geom.LineString;
import org.locationtech.jts.geom.Lineal;
import org.locationtech.jts.geom.MultiLineString;
import org.locationtech.jts.geom.MultiPolygon;
import org.locationtech.jts.geom.Polygon;
import org.locationtech.jts.geom.Polygonal;
import org.locationtech.jts.geom.prep.PreparedGeometry;
import org.locationtech.jts.geom.prep.PreparedGeometryFactory;
import org.locationtech.jts.operation.distance.IndexedFacetDistance;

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
import gama.api.types.map.GamaMapFactory;
import gama.api.types.map.IMap;
import gama.api.utils.geometry.AxisAngle;
import gama.api.utils.geometry.GamaCoordinateSequenceFactory;
import gama.api.utils.geometry.GamaEnvelopeFactory;
import gama.api.utils.geometry.GeometryUtils;
import gama.api.utils.geometry.ICoordinates;
import gama.api.utils.geometry.IEnvelope;
import gama.api.utils.geometry.Scaling3D;
import gama.api.utils.json.IJson;
import gama.api.utils.json.IJsonValue;
import gama.core.util.json.IJsonConstants;
import gama.core.util.json.JsonGeometryObject;
import gama.gaml.operators.Maths;

/**
 * Written by drogoul Modified on 25 ao�t 2010
 *
 *
 *
 */

/**
 * The Class GamaShape.
 *
 * @author Alexis Drogoul (alexis.drogoul@ird.fr)
 * @date 17 sept. 2023
 */

/**
 * The Class GamaShape.
 */
@SuppressWarnings ({ "unchecked", "rawtypes" })
public class GamaShape implements IShape {

	/** The geometry. */
	protected Geometry geometry;

	/**
	 * Cached perimeter of the current geometry, or a negative value when not computed yet (a valid
	 * perimeter is never negative). Geometries that do not change during a run (graph edges, the
	 * world shape, trip paths) have their perimeter read many times per cycle; recomputing it walks
	 * every coordinate. Every in-place mutation of {@link #geometry} must call
	 * {@link #invalidateGeometryCaches()}. Reads may happen from several agent threads, but the
	 * computation is deterministic, so a benign race can only duplicate the work, never corrupt it.
	 */
	private double cachedPerimeter = -1;

	/** Cached 2D area of {@link #geometry}, or a negative value when not computed yet. */
	private double cachedArea = -1;

	/** Cached bounding-box center for non-point geometries; callers receive a defensive copy. */
	private volatile IPoint cachedCenter;

	/** Cached centroid (including average Z) for non-point geometries; callers receive a defensive copy. */
	private volatile IPoint cachedCentroid;

	/**
	 * Lazily built prepared view of {@link #geometry}, used to answer repeated point-in-shape tests
	 * (for example locations against the world shape) in O(log n) instead of a full relate. Invalidated
	 * with the perimeter cache whenever the geometry changes. Prepared geometries are read-only thread-safe.
	 */
	private volatile PreparedGeometry cachedPrepared;

	/**
	 * Lazily built thread-safe {@link IndexedFacetDistance} for complex polygonal/lineal geometries,
	 * turning repeated non-point distance queries from O(V*W) brute force into R-tree branch-and-bound.
	 */
	private volatile IndexedFacetDistance cachedFacetDistance;

	/** Minimum vertex count above which {@link IndexedFacetDistance} amortizes its R-tree construction cost. */
	private static final int INDEXED_DISTANCE_THRESHOLD = 32;

	/** The extrusion/3D depth of this shape, stored directly on GamaShape so lazy subclasses do not materialize JTS. */
	protected Double depth;

	/** The explicit or cached geometrical type of this shape. */
	protected Type geometricalType;

	/**
	 * Returns a lazily built, cached {@link PreparedGeometry} for this shape's inner geometry (invalidated whenever
	 * {@link #invalidateGeometryCaches()} runs), avoiding repeated STRtree/MonotoneChain reconstruction across
	 * spatial queries.
	 */
	public PreparedGeometry getPreparedGeometry() {
		final Geometry g = getInnerGeometry();
		if (g == null) return null;
		PreparedGeometry prepared = cachedPrepared;
		if (prepared == null || prepared.getGeometry() != g) {
			prepared = PREPARED_FACTORY.prepare(g);
			cachedPrepared = prepared;
		}
		return prepared;
	}

	/**
	 * Returns a lazily built, thread-safe {@link IndexedFacetDistance} for this shape's inner geometry.
	 * Note: for {@link Polygonal} geometries, {@link IndexedFacetDistance} computes boundary-to-boundary distance
	 * only; callers must verify non-intersection first when interior containment should return {@code 0.0}.
	 */
	public IndexedFacetDistance getIndexedFacetDistance() {
		final Geometry g = getInnerGeometry();
		if (g == null || g.isEmpty()) return null;
		IndexedFacetDistance dist = cachedFacetDistance;
		if (dist == null) {
			dist = new IndexedFacetDistance(g);
			cachedFacetDistance = dist;
		}
		return dist;
	}

	private static final PreparedGeometryFactory PREPARED_FACTORY = new PreparedGeometryFactory();

	/**
	 * Drops the caches derived from the current {@link #geometry}. Must be called by every method that
	 * replaces or mutates the geometry in place, so that no derived value outlives the geometry it was
	 * computed from.
	 */
	public void invalidateGeometryCaches() {
		cachedPerimeter = -1;
		cachedArea = -1;
		cachedCenter = null;
		cachedCentroid = null;
		cachedPrepared = null;
		cachedFacetDistance = null;
	}

	/** Normalizes NaN Z values to 0.0, matching {@link gama.api.types.geometry.GamaPoint}. */
	protected static double sanitizeZ(final double z) {
		return Double.isNaN(z) ? 0.0d : z;
	}

	/**
	 * Computes the exact JTS {@link org.locationtech.jts.geom.Envelope#hashCode()} (which is what JTS
	 * {@link Geometry#hashCode()} returns) directly from bounding coordinates without allocating an Envelope or Geometry.
	 */
	protected static int envelopeHashCode(final double minX, final double maxX, final double minY, final double maxY) {
		int result = 17;
		result = 37 * result + Coordinate.hashCode(minX);
		result = 37 * result + Coordinate.hashCode(maxX);
		result = 37 * result + Coordinate.hashCode(minY);
		result = 37 * result + Coordinate.hashCode(maxY);
		return result;
	}

	/** Returns {@code true} on parametric subclasses that are currently backed by primitive fields rather than JTS. */
	public boolean isParametric() { return false; }

	/** The agent. */
	private IAgent agent;

	/** The attributes. */
	protected IMap<String, Object> attributes;

	/** The envelope of the data source this shape was built from, if any. */
	protected IEnvelope sourceEnvelope;

	/**
	 * Protected no-arg constructor for parametric subclasses that defer JTS geometry creation.
	 */
	protected GamaShape() {}

	/**
	 * Instantiates a new gama shape.
	 *
	 * @param geom
	 *            the geom
	 * @deprecated use GamaShapeFactory instead
	 */
	@Deprecated
	public GamaShape(final Geometry geom) {
		setInnerGeometry(geom);
	}

	/**
	 * Instantiates a new gama shape.
	 *
	 * @param env
	 *            the env
	 * @deprecated use GamaShapeFactory instead
	 */
	@Deprecated
	public GamaShape(final IEnvelope env) {
		this(env == null ? null : env.toGeometry());
	}

	/**
	 * Instantiates a new gama shape.
	 *
	 * @param geom
	 *            the geom
	 * @deprecated use GamaShapeFactory instead
	 */
	@Deprecated
	public GamaShape(final IShape geom) {
		this(geom, null);

	}

	/**
	 * Creates a GamaShape from a source and a (optional) geometry. If the geometry is null, the geometry of the source
	 * is used. In any case, we copy its attributes if present and if copyAttributes is true
	 *
	 * @param source
	 * @param geom
	 * @param copyAttributes
	 * @deprecated use GamaShapeFactory instead
	 */

	@Deprecated
	public GamaShape(final IShape source, final Geometry geom) {
		this(geom == null ? source.getInnerGeometry().copy() : geom);
		withAttributesOf(source);
	}

	/**
	 * With scaling. Applies a scaling to the geometry. Should only be used at construction time
	 *
	 * @author Alexis Drogoul (alexis.drogoul@ird.fr)
	 * @param scaling
	 *            the scaling
	 * @return the gama shape
	 * @date 17 sept. 2023
	 */
	@Override
	public GamaShape withScaling(final Double scaling) {
		if (scaling != null && !isPoint()) {
			final IPoint previous = getLocation();
			GeometryUtils.applyCoordinateFilter(geometry, Scaling3D.of(scaling));
			// Invalidate derived caches after mutating coordinates in place so pre-mutation values are not re-cached.
			invalidateGeometryCaches();
			setLocation(previous);
			if (is3D()) { setDepth(getDepth() * scaling); }
		}
		return this;
	}

	/**
	 * With scaling. Applies a scaling described by bounds, either as a bounding box or as factors along the axes
	 *
	 * @author Alexis Drogoul (alexis.drogoul@ird.fr)
	 * @param bounds
	 *            the bounds
	 * @param isBoundingBox
	 *            the is bounding box
	 * @return the gama shape
	 * @date 17 sept. 2023
	 */
	@Override
	public GamaShape withScaling(final Scaling3D bounds, final boolean isBoundingBox) {
		if (bounds != null && !isPoint()) {
			final IEnvelope env = getEnvelope();
			final IPoint previous = getLocation();
			if (isBoundingBox) {
				GeometryUtils.applyCoordinateFilter(geometry, bounds.asBoundingBoxIn(env));
			} else {
				GeometryUtils.applyCoordinateFilter(geometry, bounds);
			}
			// Invalidate derived caches after mutating coordinates in place so pre-mutation values are not re-cached.
			invalidateGeometryCaches();
			setLocation(previous);
			if (is3D()) { setDepth(isBoundingBox ? bounds.getZ() : getDepth() * bounds.getZ()); }
		}
		return this;
	}

	/**
	 * With rotation. Applies a (possibly null) rotation to the geometry.
	 *
	 * @author Alexis Drogoul (alexis.drogoul@ird.fr)
	 * @param rotation
	 *            the rotation
	 * @return the gama shape
	 * @date 17 sept. 2023
	 */
	@Override
	public GamaShape withRotation(final AxisAngle rotation) {
		if (!isPoint() && rotation != null) {
			final boolean track3DWinding = is3D() && !(geometry instanceof GeometryCollection);
			if (track3DWinding) {
				// Pre-normalize to match GeometryDrawing.normalize() so initially CCW rings do not flip depth on their
				// first rotation, and so subsequent flips occur symmetrically on both 90° and 270° crossings.
				GamaCoordinateSequenceFactory.pointsOf(geometry).normalizeClockwiseness();
			}
			rotate(geometry, getLocation(), rotation);
			// Invalidate derived caches after mutating coordinates in place so pre-mutation values are not re-cached.
			invalidateGeometryCaches();
			if (track3DWinding && GamaCoordinateSequenceFactory.pointsOf(geometry).normalizeClockwiseness()) {
				// Re-normalizing the ring with the same predicate as GeometryDrawing.normalize() and negating depth
				// together keeps the physical extrusion vector (normal * depth) continuous across 360° rotations.
				setDepth(-getDepth());
			}
		}
		return this;
	}

	@Override
	public boolean isMultiple() { return getInnerGeometry() instanceof GeometryCollection; }

	/**
	 * Checks if is 3d.
	 *
	 * @return true, if is 3d
	 */
	public boolean is3D() {
		return getDepth() != null;
	}

	@Override
	public IList<IShape> getGeometries() {
		final IList<IShape> result = GamaListFactory.create(Types.GEOMETRY);
		if (isMultiple()) {
			for (int i = 0, n = getInnerGeometry().getNumGeometries(); i < n; i++) {
				result.add(GamaShapeFactory.createFrom(getInnerGeometry().getGeometryN(i)));
			}
		} else {
			result.add(this);
		}
		return result;
	}

	@Override
	public boolean hasGeometry() { return geometry != null; }

	@Override
	public boolean isPoint() {
		final Geometry g = getInnerGeometry();
		if (g == null) return false;
		return g.getNumPoints() == 1;
	}

	@Override
	public boolean isLine() {
		return getInnerGeometry() instanceof LineString || getInnerGeometry() instanceof MultiLineString;
	}

	@Override
	public String stringValue(final IScope scope) {
		final Geometry g = getInnerGeometry();
		if (g == null) return "";
		return SHAPE_WRITER.write(g);
	}

	@Override
	public String serializeToGaml(final boolean includingBuiltIn) {
		if (isPoint()) return getLocation().serializeToGaml(includingBuiltIn) + " as geometry";
		if (isMultiple()) return getGeometries().serializeToGaml(includingBuiltIn) + " as geometry";
		final IList<IShape> holes = getHoles();
		// String result = "";
		StringBuilder strBuilder = new StringBuilder();
		if (getInnerGeometry() instanceof LineString) {
			strBuilder.append("polyline (");
		} else {
			strBuilder.append("polygon (");
		}
		strBuilder.append(getPoints().serializeToGaml(includingBuiltIn));
		strBuilder.append(")");

		if (holes.isEmpty()) return strBuilder.toString();

		for (final IShape g : holes) {
			strBuilder.insert(0, "("); // TODO: this is weird, are we sure this is the way we want to output this ?
			strBuilder.append(") - (");
			strBuilder.append(g.serializeToGaml(includingBuiltIn));
			strBuilder.append(")");
		}
		return strBuilder.toString();
	}

	@Override
	public String toString() {
		return getInnerGeometry().toText() + " at " + getLocation();
	}

	@Override
	public IPoint getLocation() {
		final Geometry g = getInnerGeometry();
		if (isPoint()) return (IPoint) g.getCoordinate();
		IPoint center = cachedCenter;
		if (center == null) {
			center = GamaCoordinateSequenceFactory.pointsOf(g).getCenter();
			cachedCenter = center;
		}
		// Return a defensive copy because IPoint is mutable in GAMA.
		return center == null ? null : GamaPointFactory.create(center);
	}

	@Override
	public IPoint getLocationReadOnly() {
		final Geometry g = getInnerGeometry();
		if (isPoint()) return (IPoint) g.getCoordinate();
		IPoint center = cachedCenter;
		if (center == null) {
			center = GamaCoordinateSequenceFactory.pointsOf(g).getCenter();
			cachedCenter = center;
		}
		return center;
	}

	@Override
	public IPoint setLocation(final IPoint l) {
		if (isPoint()) {
			geometry = getGeometryFactory().createPoint(l.toCoordinate());
		} else {
			translate(geometry, getLocation(), l);
		}
		// Invalidate after translate() so getLocation() above does not repopulate cachedCenter with the old center.
		invalidateGeometryCaches();
		return l;
	}

	/**
	 * Translated to.
	 *
	 * @param scope
	 *            the scope
	 * @param target
	 *            the target
	 * @return the gama shape
	 */
	@Override
	public IShape translatedTo(final IScope scope, final IPoint target) {
		final IShape result = copy(scope);
		result.setLocation(target);
		return result;
	}

	@Override
	public GamaShape getGeometry() { return this; }

	@Override
	public Double getArea() {
		// WARNING only 2D (XY) area
		if (cachedArea >= 0) return cachedArea;
		final double result = getInnerGeometry().getArea();
		if (!Double.isNaN(result)) { cachedArea = result; }
		return result;
	}

	@Override
	public Double getVolume() {
		final Double d = getDepth();
		if (d == 0) return 0d;
		final Type shapeType = getGeometricalType();
		// TODO : should put any specific shape volume calculation here !!!
		return switch (shapeType) {
			case SPHERE -> 4 / (double) 3 * Maths.PI * Maths.pow(getWidth() / 2.0, 3);
			case CONE -> 1 / (double) 3 * Maths.PI * Maths.pow(getWidth() / 2.0, 2) * d;
			case PYRAMID -> Maths.pow(getWidth(), 2) * d / 3;
			case THREED_FILE, NULL -> {
				final IEnvelope env3D = getEnvelope();
				yield env3D == null ? GamaEnvelopeFactory.of(this.getGeometry().getInnerGeometry()).getVolume()
						: env3D.getVolume();
			}
			default -> getArea() * d;
		};
	}

	@Override
	public double getPerimeter() {
		// Memoized: the perimeter only depends on the geometry, which is stable between mutations.
		// A NaN result (NaN coordinates) is never cached, so such shapes keep the uncached recompute behavior.
		if (cachedPerimeter >= 0) { return cachedPerimeter; }
		final double result;
		final Geometry g = getInnerGeometry();
		if (g instanceof GeometryCollection gc) {
			// NOTE: the accumulator is an int, truncating sub-unit perimeters of the collection members.
			// This preserves the historical (buggy) behavior exactly; the cached value keeps the same truncation.
			final int[] sum = new int[1];
			GeometryUtils.applyToInnerGeometries(gc,
					sub -> sum[0] += GamaCoordinateSequenceFactory.pointsOf(sub).getLength());
			result = sum[0];
		} else {
			final ICoordinates seq = GamaCoordinateSequenceFactory.pointsOf(g);
			result = seq.getLength();
		}
		if (Double.isNaN(result) == false) { cachedPerimeter = result; }
		return result;
	}

	@Override
	public IList<IShape> getHoles() {
		final IList<IShape> holes = GamaListFactory.create(Types.GEOMETRY);
		if (getInnerGeometry() instanceof Polygon) {
			final Polygon p = (Polygon) getInnerGeometry();
			final int n = p.getNumInteriorRing();
			for (int i = 0; i < n; i++) {
				holes.add(GamaShapeFactory
						.createFrom(getGeometryFactory().createPolygon(p.getInteriorRingN(i).getCoordinates())));
			}
		}
		return holes;
	}

	@Override
	public IPoint getCentroid() {
		final Geometry g = getInnerGeometry();
		if (g == null) return null;
		if (isPoint()) return getLocation();
		IPoint centroid = cachedCentroid;
		if (centroid == null) {
			final Coordinate c = g.getCentroid().getCoordinate();
			if (c == null) return null;
			c.z = computeAverageZOrdinate();
			centroid = GamaPointFactory.create(c);
			cachedCentroid = centroid;
		}
		// Return a defensive copy because IPoint is mutable in GAMA.
		return GamaPointFactory.create(centroid);
	}

	@Override
	public IShape getExteriorRing(final IScope scope) {

		// WARNING Only in 2D
		Geometry result = getInnerGeometry();
		if (result instanceof Polygon) {
			result = ((Polygon) result).getExteriorRing();
		} else

		if (result instanceof MultiPolygon mp) {
			final LineString lines[] = new LineString[mp.getNumGeometries()];
			for (int i = 0; i < mp.getNumGeometries(); i++) {
				lines[i] = ((Polygon) mp.getGeometryN(i)).getExteriorRing();
			}
			result = getGeometryFactory().createMultiLineString(lines);

		}
		return GamaShapeFactory.createFrom(result);
	}

	@Override
	public Double getDepth() {
		return depth;
	}

	@Override
	public void setDepth(final double depth) {
		this.depth = depth;
	}

	@Override
	public IList<IPoint> getPoints() {
		if (getInnerGeometry() == null) return GamaListFactory.create(POINT);
		return GamaListFactory.wrap(POINT, GeometryUtils.getPointsOf(getInnerGeometry()));
	}

	@Override
	public double getWidthDouble() {
		// Read JTS's cached 2D Envelope directly: avoids allocating a GamaEnvelope and (when depth > 0) a center
		// GamaPoint whose Z extent getWidth() discards.
		final Geometry g = getInnerGeometry();
		return g == null ? 0.0 : g.getEnvelopeInternal().getWidth();
	}

	@Override
	public double getHeightDouble() {
		final Geometry g = getInnerGeometry();
		return g == null ? 0.0 : g.getEnvelopeInternal().getHeight();
	}

	@Override
	public Double getWidth() {
		final Geometry g = getInnerGeometry();
		return g == null ? 0.0 : g.getEnvelopeInternal().getWidth();
	}

	@Override
	public Double getHeight() {
		final Geometry g = getInnerGeometry();
		return g == null ? 0.0 : g.getEnvelopeInternal().getHeight();
	}

	@Override
	public IEnvelope getEnvelope() {
		final Geometry g = getInnerGeometry();
		if (g == null) return null;
		final IEnvelope env = GamaEnvelopeFactory.of(g);
		// If the shape has a depth attribute but the inner geometry is flat (all Z = 0),
		// extend the envelope Z range to correctly represent the 3D extent of shapes such
		// as BOX or CUBE that store their depth as an attribute rather than in the JTS
		// geometry coordinates. Without this fix, a cube(n) world produces a flat envelope
		// that causes the OctTree to miss all agents whose Z coordinate is > 0.
		final Double d = getDepth();
		if (d != null && d > 0 && env.getDepth() == 0) {
			final double centerZ = getLocation().getZ();
			env.init(env.getMinX(), env.getMaxX(), env.getMinY(), env.getMaxY(), centerZ - d / 2.0,
					centerZ + d / 2.0);
		}
		return env;
	}

	@Override
	public IAgent getAgent() { return agent; }

	@Override
	public void setAgent(final IAgent a) { agent = a; }

	@Override
	public void setInnerGeometry(final Geometry geom) {
		if (geom == null) {
			geometry = null;
			depth = null;
			geometricalType = null;
			invalidateGeometryCaches();
			return;
		}
		if (geom.isEmpty()) // See Issue 725
			return;
		invalidateGeometryCaches();
		depth = null;
		geometricalType = null;
		if (geom instanceof GeometryCollection && geom.getNumGeometries() == 1) {
			geometry = geom.getGeometryN(0);
		} else {
			geometry = geom;
		}
	}

	@Override
	public void setGeometry(final IShape geom) {
		if (geom == null || geom == this) return;
		setInnerGeometry(geom.getInnerGeometry());
		withAttributesOf(geom);
	}

	/**
	 * Compute average Z ordinate.
	 *
	 * @return the double
	 */
	private double computeAverageZOrdinate() {
		final ICoordinates seq = GamaCoordinateSequenceFactory.pointsOf(geometry);
		final int n = seq.size();
		if (n == 0) return 0d;
		double z = 0d;
		for (int i = 0; i < n; i++) {
			final double zi = seq.getZ(i);
			if (!Double.isNaN(zi)) { z += zi; }
		}
		return z / n;
	}

	@Override
	public void dispose() {
		agent = null;
		if (attributes != null) {
			attributes.clear();
			attributes = null;
		}
	}

	@Override
	public boolean equals(final Object o) {
		if (this == o) return true;
		if (o instanceof GamaShape gs) {
			final Geometry g1 = getInnerGeometry();
			final Geometry g2 = gs.getInnerGeometry();
			// Fix a possible NPE when calling equalsExact with a null shape
			if (g2 == null) return g1 == null;
			if (g1 == null) return false;
			return g1.equalsExact(g2);
		}
		return false;
	}

	@Override
	public int hashCode() {
		final Geometry g = getInnerGeometry();
		if (g == null) return 0;
		return g.hashCode();
	}

	@Override
	public Geometry getInnerGeometry() { return geometry; }

	@Override
	public IShape copy(final IScope scope) {
		final Geometry g = getInnerGeometry();
		final IShape result = GamaShapeFactory.createFrom(g == null ? null : g.copy());
		if (result instanceof GamaShape gs) {
			gs.sourceEnvelope = sourceEnvelope;
			gs.depth = depth;
			gs.geometricalType = geometricalType;
		}
		return result;
	}

	/**
	 * Sets the envelope of the data source (e.g. a GIS file) this shape was built from. When defined, it is what the
	 * 'envelope' attribute returns, so that geometry(file).envelope is the same as envelope(file).
	 *
	 * @param env
	 *            the source envelope (may be null)
	 */
	public void setSourceEnvelope(final IEnvelope env) { sourceEnvelope = env; }

	@Override
	public IShape getGeometricEnvelope() {
		final IEnvelope env = sourceEnvelope;
		if (env == null || env.isNull()) return IShape.super.getGeometricEnvelope();
		return GamaShapeFactory.buildBox(env.getWidth(), env.getHeight(), env.getDepth(), env.center());
	}

	@Override
	public boolean covers(final IShape g) {
		final IShape target = g == null ? null : g.getGeometry();
		if (target == null || !target.hasGeometry()) return false;
		final Geometry myself = getInnerGeometry();
		if (myself == null || myself.isEmpty()) return false;
		if (target instanceof GamaPointShape ps && ps.isParametric()
				&& (myself instanceof Polygon || myself instanceof MultiPolygon))
			return GeometryUtils.pointInPolygonCovers(ps.getX(), ps.getY(), myself);
		if (target instanceof IPoint pt && (myself instanceof Polygon || myself instanceof MultiPolygon))
			return GeometryUtils.pointInPolygonCovers(pt.getX(), pt.getY(), myself);
		final Geometry other = target.getInnerGeometry();
		if (other == null || other.isEmpty()) return false;
		if (!myself.getEnvelopeInternal().covers(other.getEnvelopeInternal())) return false;
		if (other instanceof org.locationtech.jts.geom.Point pt && (myself instanceof Polygon || myself instanceof MultiPolygon))
			return GeometryUtils.pointInPolygonCovers(pt.getX(), pt.getY(), myself);
		if (myself instanceof Polygonal) {
			try {
				return getPreparedGeometry().covers(other);
			} catch (final Exception e) {
				// fall through to the robust path
			}
		}
		return GeometryUtils.robustCovers(myself, other);
	}

	@Override
	public double euclidianDistanceTo(final IShape g) {
		// WARNING Only 2D now
		final IShape target = g == null ? null : g.getGeometry();
		if (target == null) return 0.0;
		if (target instanceof IPoint pt) return euclidianDistanceTo(pt);
		if (target instanceof GamaPointShape ps && ps.isParametric()) return ps.euclidianDistanceTo(this);
		if (target instanceof GamaCircleShape cs && cs.isParametric()) return cs.euclidianDistanceTo(this);
		if (isPoint() && target.isPoint()) return target.getLocation().euclidianDistanceTo(getLocation());
		final Geometry g1 = getInnerGeometry();
		final Geometry g2 = target.getInnerGeometry();
		if (g1 == null || g2 == null || g1.isEmpty() || g2.isEmpty()) return 0.0;
		if (g1 instanceof org.locationtech.jts.geom.Point p1) {
			if (g2 instanceof LineString ls2)
				return GeometryUtils.fastPointToLineStringDistance(p1.getX(), p1.getY(), ls2);
			if (g2 instanceof Polygon || g2 instanceof MultiPolygon)
				return GeometryUtils.fastPointToPolygonDistance(p1.getX(), p1.getY(), g2);
		}
		if (g2 instanceof org.locationtech.jts.geom.Point p2) {
			if (g1 instanceof LineString ls1)
				return GeometryUtils.fastPointToLineStringDistance(p2.getX(), p2.getY(), ls1);
			if (g1 instanceof Polygon || g1 instanceof MultiPolygon)
				return GeometryUtils.fastPointToPolygonDistance(p2.getX(), p2.getY(), g1);
		}
		// Use cached IndexedFacetDistance for complex polygonal/lineal shapes. Because IndexedFacetDistance measures
		// boundary-to-boundary distance only, check intersection first whenever a polygonal operand's envelope overlaps.
		final boolean g1Complex = (g1 instanceof Polygonal || g1 instanceof Lineal)
				&& g1.getNumPoints() >= INDEXED_DISTANCE_THRESHOLD;
		final boolean g2Complex = (g2 instanceof Polygonal || g2 instanceof Lineal)
				&& g2.getNumPoints() >= INDEXED_DISTANCE_THRESHOLD;
		if (g1Complex || g2Complex) {
			if (g1.getEnvelopeInternal().intersects(g2.getEnvelopeInternal())) {
				if (g1 instanceof Polygonal && getPreparedGeometry().intersects(g2)) return 0.0;
				if (g2 instanceof Polygonal) {
					if (target instanceof GamaShape gs ? gs.getPreparedGeometry().intersects(g1) : g2.intersects(g1))
						return 0.0;
				}
			}
			return g1Complex ? getIndexedFacetDistance().distance(g2)
					: (target instanceof GamaShape gs ? gs.getIndexedFacetDistance().distance(g1)
							: IndexedFacetDistance.distance(g2, g1));
		}
		return g1.distance(g2);
	}

	@Override
	public double euclidianDistanceTo(final IPoint g) {
		// WARNING Only 2D now
		if (isPoint()) return g.euclidianDistanceTo(getLocation());
		final Geometry g1 = getInnerGeometry();
		if (g1 instanceof LineString ls)
			return GeometryUtils.fastPointToLineStringDistance(g.getX(), g.getY(), ls);
		if (g1 instanceof Polygon || g1 instanceof MultiPolygon)
			return GeometryUtils.fastPointToPolygonDistance(g.getX(), g.getY(), g1);
		return g1.distance(g.getInnerGeometry());
	}

	@Override
	public boolean intersects(final IShape g) {
		final IShape target = g == null ? null : g.getGeometry();
		if (target == null || !target.hasGeometry()) return false;
		if (target instanceof GamaCircleShape cs && cs.isParametric()) return cs.intersects(this);
		if (target instanceof GamaRectangleShape rs && rs.isParametric()) return rs.intersects(this);
		final Geometry myself = getInnerGeometry();
		if (myself == null || myself.isEmpty()) return false;
		if (target instanceof GamaPointShape ps && ps.isParametric()
				&& (myself instanceof Polygon || myself instanceof MultiPolygon))
			return GeometryUtils.pointInPolygonCovers(ps.getX(), ps.getY(), myself);
		if (target instanceof IPoint pt && (myself instanceof Polygon || myself instanceof MultiPolygon))
			return GeometryUtils.pointInPolygonCovers(pt.getX(), pt.getY(), myself);
		final Geometry other = target.getInnerGeometry();
		if (other == null || other.isEmpty()) return false;
		if (!myself.getEnvelopeInternal().intersects(other.getEnvelopeInternal())) return false;
		if (other instanceof org.locationtech.jts.geom.Point pt && (myself instanceof Polygon || myself instanceof MultiPolygon))
			return GeometryUtils.pointInPolygonCovers(pt.getX(), pt.getY(), myself);
		if (myself instanceof org.locationtech.jts.geom.Point pt && (other instanceof Polygon || other instanceof MultiPolygon))
			return GeometryUtils.pointInPolygonCovers(pt.getX(), pt.getY(), other);
		if (myself instanceof Polygonal || myself instanceof Lineal) {
			try {
				return getPreparedGeometry().intersects(other);
			} catch (final Exception e) {
				// fall through to the robust path
			}
		}
		return GeometryUtils.robustIntersects(myself, other);
	}

	@Override
	public boolean crosses(final IShape g) {
		if (g == null) return false;
		Geometry myself = getInnerGeometry();
		Geometry other = g.getInnerGeometry();
		return GeometryUtils.robustCrosses(myself, other);
	}

	@Override
	public boolean partiallyOverlaps(final IShape g) {
		if (g == null) return false;
		Geometry myself = getInnerGeometry();
		Geometry other = g.getInnerGeometry();
		return GeometryUtils.robustPartiallyOverlaps(myself, other);
	}

	@Override
	public boolean touches(final IShape g) {
		if (g == null) return false;
		Geometry myself = getInnerGeometry();
		Geometry other = g.getInnerGeometry();
		return GeometryUtils.robustTouches(myself, other);
	}

	@Override
	public IMap<String, Object> getAttributes(final boolean createIfNedeed) {
		if (attributes == null && createIfNedeed) { attributes = GamaMapFactory.create(Types.STRING, Types.NO_TYPE); }
		return attributes;
	}

	/**
	 * Method getGeometricalType()
	 *
	 * @see gama.api.types.geometry.IShape#getGeometricalType()
	 */
	@Override
	public Type getGeometricalType() {
		if (geometricalType != null) return geometricalType;
		final Geometry g = getInnerGeometry();
		if (g == null) return Type.NULL;
		final Type type = JTS_TYPES.get(g.getGeometryType());
		geometricalType = type == null ? Type.NULL : type;
		return geometricalType;
	}

	/**
	 * Invoked when a geometrical primitive undergoes an operation (like minus(), plus()) that makes it change
	 */
	@Override
	public void losePredefinedProperty() {
		if (THREED_TYPES.contains(getGeometricalType())) { setGeometricalType(Type.POLYHEDRON); }
	}

	@Override
	public void setGeometricalType(final Type t) {
		geometricalType = t;
	}

	@Override
	public IType getGamlType() { return Types.GEOMETRY; }

	@Override
	public IJsonValue serializeToJson(final IJson json) {

		try {
			JsonGeometryObject result = new JsonGeometryObject(getInnerGeometry(), json);
			result.add("inner_type", getGeometricalType().name());
			if (getAgent() != null) { result.add("agent", json.valueOf(getAgent())); }
			if (getDepth() != null) { result.add("depth", json.valueOf(getDepth())); }
			// DEBUG.LOG("GAMA: " + result.toString());
			// DEBUG.LOG("JTS : " + new GeoJsonWriter().write(getInnerGeometry()));
			return result;
		} catch (Exception e) {
			e.printStackTrace();
			return IJsonConstants.NULL;
		}
	}

}
