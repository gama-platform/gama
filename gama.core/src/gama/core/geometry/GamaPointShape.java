/*******************************************************************************************************
 *
 * GamaPointShape.java, in gama.core, is part of the source code of the GAMA modeling and simulation platform
 * (v.2025-03).
 *
 * (c) 2007-2026 UMI 209 UMMISCO IRD/SU & Partners (IRIT, MIAT, ESPACE-DEV, CTU)
 *
 * Visit https://github.com/gama-platform/gama for license information and contacts.
 *
 ********************************************************************************************************/
package gama.core.geometry;

import static gama.api.gaml.types.Types.POINT;
import static gama.api.utils.geometry.GeometryUtils.getGeometryFactory;

import org.locationtech.jts.geom.Geometry;
import org.locationtech.jts.geom.LineString;
import org.locationtech.jts.geom.MultiPolygon;
import org.locationtech.jts.geom.Polygon;

import gama.api.gaml.types.Types;
import gama.api.runtime.scope.IScope;
import gama.api.types.geometry.GamaPointFactory;
import gama.api.types.geometry.IPoint;
import gama.api.types.geometry.IShape;
import gama.api.types.list.GamaListFactory;
import gama.api.types.list.IList;
import gama.api.utils.geometry.AxisAngle;
import gama.api.utils.geometry.GamaEnvelopeFactory;
import gama.api.utils.geometry.GeometryUtils;
import gama.api.utils.geometry.IEnvelope;
import gama.api.utils.geometry.Scaling3D;

/**
 * Lightweight point-backed {@link GamaShape} storing {@code (x, y, z)} directly as primitives and materializing a JTS
 * {@link org.locationtech.jts.geom.Point} lazily on demand via {@link #getInnerGeometry()}.
 */
public class GamaPointShape extends GamaShape {

	/** True while this shape is represented by {@code (x, y, z)} rather than an arbitrary JTS geometry. */
	private boolean parametric = true;

	/** Coordinates (Z normalized: NaN -> 0.0). */
	private double x, y, z;

	/**
	 * Creates a point shape at {@code (x, y, z)}.
	 */
	public GamaPointShape(final double x, final double y, final double z) {
		this.x = x;
		this.y = y;
		this.z = sanitizeZ(z);
	}

	/**
	 * Creates a point shape at the location of {@code location} (or the origin if {@code null}).
	 */
	public GamaPointShape(final IPoint location) {
		if (location != null) {
			this.x = location.getX();
			this.y = location.getY();
			this.z = sanitizeZ(location.getZ());
		}
	}

	@Override
	public boolean isParametric() { return parametric; }

	/** Returns {@code true} while this shape is represented as an exact parametric point. */
	public boolean isExactPoint() { return parametric; }

	/** Primitive coordinate accessors for zero-allocation cross-shape math and sampling. */
	public double getX() { return x; }

	public double getY() { return y; }

	public double getZ() { return z; }

	@Override
	public boolean hasGeometry() { return parametric || super.hasGeometry(); }

	@Override
	public boolean isPoint() { return parametric || super.isPoint(); }

	@Override
	public boolean isLine() { return !parametric && super.isLine(); }

	@Override
	public boolean isMultiple() { return !parametric && super.isMultiple(); }

	@Override
	public Type getGeometricalType() {
		if (!parametric) return super.getGeometricalType();
		return geometricalType != null ? geometricalType : Type.POINT;
	}

	@Override
	public Geometry getInnerGeometry() {
		if (!parametric) return super.getInnerGeometry();
		Geometry g = geometry;
		if (g == null) {
			g = getGeometryFactory().createPoint(GamaPointFactory.create(x, y, z).toCoordinate());
			geometry = g;
		}
		return g;
	}

	@Override
	public void setInnerGeometry(final Geometry geom) {
		parametric = false;
		super.setInnerGeometry(geom);
	}

	@Override
	public void setGeometry(final IShape geom) {
		if (geom == null || geom == this) return;
		if (geom instanceof GamaPointShape ps && ps.parametric) {
			this.parametric = true;
			this.x = ps.x;
			this.y = ps.y;
			this.z = ps.z;
			this.geometry = null;
			this.depth = null;
			this.geometricalType = null;
			invalidateGeometryCaches();
			withAttributesOf(geom);
			return;
		}
		if (geom instanceof IPoint pt) {
			this.parametric = true;
			this.x = pt.getX();
			this.y = pt.getY();
			this.z = sanitizeZ(pt.getZ());
			this.geometry = null;
			this.depth = null;
			this.geometricalType = null;
			invalidateGeometryCaches();
			withAttributesOf(geom);
			return;
		}
		parametric = false;
		super.setGeometry(geom);
	}

	@Override
	public IPoint getLocation() {
		if (!parametric) return super.getLocation();
		return GamaPointFactory.create(x, y, z);
	}

	@Override
	public IPoint setLocation(final IPoint l) {
		if (!parametric) return super.setLocation(l);
		this.x = l.getX();
		this.y = l.getY();
		this.z = sanitizeZ(l.getZ());
		this.geometry = null;
		invalidateGeometryCaches();
		return l;
	}

	@Override
	public IPoint getCentroid() {
		if (!parametric) return super.getCentroid();
		return GamaPointFactory.create(x, y, z);
	}

	@Override
	public GamaShape withScaling(final Double scaling) {
		if (!parametric) return super.withScaling(scaling);
		return this;
	}

	@Override
	public GamaShape withScaling(final Scaling3D bounds, final boolean isBoundingBox) {
		if (!parametric) return super.withScaling(bounds, isBoundingBox);
		return this;
	}

	@Override
	public GamaShape withRotation(final AxisAngle rotation) {
		if (!parametric) return super.withRotation(rotation);
		return this;
	}

	@Override
	public Double getArea() {
		if (!parametric) return super.getArea();
		return 0.0;
	}

	@Override
	public double getPerimeter() {
		if (!parametric) return super.getPerimeter();
		return 0.0;
	}

	@Override
	public double getWidthDouble() {
		if (!parametric) return super.getWidthDouble();
		return 0.0;
	}

	@Override
	public double getHeightDouble() {
		if (!parametric) return super.getHeightDouble();
		return 0.0;
	}

	@Override
	public Double getWidth() {
		if (!parametric) return super.getWidth();
		return 0.0;
	}

	@Override
	public Double getHeight() {
		if (!parametric) return super.getHeight();
		return 0.0;
	}

	@Override
	public IEnvelope getEnvelope() {
		if (!parametric) return super.getEnvelope();
		final Double d = depth;
		if (d != null && d > 0.0) return GamaEnvelopeFactory.of(x, x, y, y, z - d * 0.5, z + d * 0.5);
		return GamaEnvelopeFactory.of(x, x, y, y, z, z);
	}

	@Override
	public IList<IShape> getHoles() {
		if (!parametric) return super.getHoles();
		return GamaListFactory.create(Types.GEOMETRY);
	}

	@Override
	public IList<IShape> getGeometries() {
		if (!parametric) return super.getGeometries();
		final IList<IShape> result = GamaListFactory.create(Types.GEOMETRY);
		result.add(this);
		return result;
	}

	@Override
	public IList<IPoint> getPoints() {
		if (!parametric) return super.getPoints();
		final IList<IPoint> result = GamaListFactory.create(POINT);
		result.add(GamaPointFactory.create(x, y, z));
		return result;
	}

	@Override
	public IShape copy(final IScope scope) {
		if (!parametric) return super.copy(scope);
		final GamaPointShape copy = new GamaPointShape(x, y, z);
		copy.sourceEnvelope = sourceEnvelope;
		copy.depth = depth;
		copy.geometricalType = geometricalType;
		return copy;
	}

	@Override
	public String serializeToGaml(final boolean includingBuiltIn) {
		if (!parametric) return super.serializeToGaml(includingBuiltIn);
		return "{" + x + "," + y + "," + z + "} as geometry";
	}

	@Override
	public double euclidianDistanceTo(final IPoint g) {
		if (!parametric) return super.euclidianDistanceTo(g);
		// Match GamaPoint.euclidianDistanceTo(IPoint), which computes 3D Euclidean distance.
		final double dx = x - g.getX();
		final double dy = y - g.getY();
		final double dz = z - sanitizeZ(g.getZ());
		return Math.sqrt(dx * dx + dy * dy + dz * dz);
	}

	@Override
	public double euclidianDistanceTo(final IShape g) {
		if (!parametric) return super.euclidianDistanceTo(g);
		final IShape target = g == null ? null : g.getGeometry();
		if (target == null) return 0.0;
		if (target instanceof IPoint pt) return euclidianDistanceTo(pt);
		if (target instanceof GamaPointShape ps && ps.parametric) {
			final double dx = x - ps.x;
			final double dy = y - ps.y;
			final double dz = z - ps.z;
			return Math.sqrt(dx * dx + dy * dy + dz * dz);
		}
		if (target instanceof GamaRectangleShape r && r.isParametric()) return r.distanceToPoint(x, y);
		if (target instanceof GamaCircleShape c && c.isParametric()) return c.distanceToPoint(x, y);
		if (target instanceof GamaLineShape l && l.isParametric()) return l.distanceToPoint(x, y);
		if (target.isPoint()) return euclidianDistanceTo(target.getLocation());
		final Geometry g2 = target.getInnerGeometry();
		if (g2 instanceof LineString ls) return GeometryUtils.fastPointToLineStringDistance(x, y, ls);
		if (g2 instanceof Polygon || g2 instanceof MultiPolygon)
			return GeometryUtils.fastPointToPolygonDistance(x, y, g2);
		return getInnerGeometry().distance(g2);
	}

	@Override
	public boolean intersects(final IShape g) {
		if (!parametric) return super.intersects(g);
		final IShape target = g == null ? null : g.getGeometry();
		if (target == null || !target.hasGeometry()) return false;
		if (target instanceof IPoint pt) return x == pt.getX() && y == pt.getY();
		if (target instanceof GamaPointShape ps && ps.parametric) return x == ps.x && y == ps.y;
		if (target instanceof GamaRectangleShape r && r.isParametric()) return r.containsPoint(x, y);
		if (target instanceof GamaCircleShape c && c.isParametric()) return c.containsPoint(x, y);
		if (target instanceof GamaLineShape l && l.isParametric()) return l.containsPoint(x, y);
		final Geometry other = target.getInnerGeometry();
		if (other == null || other.isEmpty()) return false;
		final var env = other.getEnvelopeInternal();
		if (x < env.getMinX() || x > env.getMaxX() || y < env.getMinY() || y > env.getMaxY()) return false;
		if (other instanceof Polygon || other instanceof MultiPolygon)
			return GeometryUtils.pointInPolygonCovers(x, y, other);
		return super.intersects(target);
	}

	@Override
	public boolean covers(final IShape g) {
		if (!parametric) return super.covers(g);
		final IShape target = g == null ? null : g.getGeometry();
		if (target == null || !target.hasGeometry()) return false;
		if (target instanceof IPoint pt) return x == pt.getX() && y == pt.getY();
		if (target instanceof GamaPointShape ps && ps.parametric) return x == ps.x && y == ps.y;
		if (target instanceof GamaRectangleShape r && r.isParametric()) return false;
		if (target instanceof GamaCircleShape c && c.isParametric()) return false;
		if (target instanceof GamaLineShape l && l.isParametric()) return false;
		return super.covers(target);
	}

	@Override
	public int hashCode() {
		if (!parametric) return super.hashCode();
		return envelopeHashCode(x, x, y, y);
	}

	@Override
	public boolean equals(final Object o) {
		if (this == o) return true;
		if (parametric && o instanceof GamaPointShape ps && ps.parametric) return x == ps.x && y == ps.y;
		return super.equals(o);
	}

}
