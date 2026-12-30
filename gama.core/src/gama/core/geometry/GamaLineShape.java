/*******************************************************************************************************
 *
 * GamaLineShape.java, in gama.core, is part of the source code of the GAMA modeling and simulation platform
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

import org.locationtech.jts.algorithm.CGAlgorithmsDD;
import org.locationtech.jts.geom.Geometry;

import gama.api.gaml.types.Types;
import gama.api.runtime.scope.IScope;
import gama.api.types.geometry.GamaPointFactory;
import gama.api.types.geometry.IPoint;
import gama.api.types.geometry.IShape;
import gama.api.types.list.GamaListFactory;
import gama.api.types.list.IList;
import gama.api.utils.geometry.AxisAngle;
import gama.api.utils.geometry.GamaCoordinateSequenceFactory;
import gama.api.utils.geometry.GamaEnvelopeFactory;
import gama.api.utils.geometry.GeometryUtils;
import gama.api.utils.geometry.IEnvelope;
import gama.api.utils.geometry.Rotation3D;
import gama.api.utils.geometry.Scaling3D;

/**
 * Lightweight 2-point line segment {@link GamaShape} (covering 2-point {@code line}, {@code plan}, and
 * {@code line_cylinder}) storing endpoints {@code (x0, y0, z0)} and {@code (x1, y1, z1)} directly as primitives and
 * materializing a JTS {@link org.locationtech.jts.geom.LineString} lazily on demand via {@link #getInnerGeometry()}.
 */
public class GamaLineShape extends GamaShape {

	/** True while this shape is represented by its two endpoints. */
	private boolean parametric = true;

	private double x0, y0, z0, x1, y1, z1;

	/**
	 * Creates a 2-point line segment between {@code (x0, y0, z0)} and {@code (x1, y1, z1)}.
	 */
	public GamaLineShape(final double x0, final double y0, final double z0, final double x1, final double y1,
			final double z1) {
		this.x0 = x0;
		this.y0 = y0;
		this.z0 = sanitizeZ(z0);
		this.x1 = x1;
		this.y1 = y1;
		this.z1 = sanitizeZ(z1);
	}

	@Override
	public boolean isParametric() { return parametric; }

	public double getX0() { return x0; }

	public double getY0() { return y0; }

	public double getZ0() { return z0; }

	public double getX1() { return x1; }

	public double getY1() { return y1; }

	public double getZ1() { return z1; }

	/** Updates either endpoint in place while preserving parametric representation. */
	public void setEndpoint(final boolean first, final double x, final double y, final double z) {
		if (first) {
			this.x0 = x;
			this.y0 = y;
			this.z0 = sanitizeZ(z);
		} else {
			this.x1 = x;
			this.y1 = y;
			this.z1 = sanitizeZ(z);
		}
		this.geometry = null;
		invalidateGeometryCaches();
	}

	double distSqToPoint(final double px, final double py) {
		return GeometryUtils.pointToSegmentDistSq(px, py, x0, y0, x1, y1);
	}

	double distanceToPoint(final double px, final double py) {
		return Math.sqrt(distSqToPoint(px, py));
	}

	boolean containsPoint(final double px, final double py) {
		final double minX = Math.min(x0, x1), maxX = Math.max(x0, x1);
		final double minY = Math.min(y0, y1), maxY = Math.max(y0, y1);
		if (px < minX || px > maxX || py < minY || py > maxY) return false;
		return CGAlgorithmsDD.orientationIndex(x0, y0, x1, y1, px, py) == 0;
	}

	@Override
	public boolean hasGeometry() { return parametric || super.hasGeometry(); }

	@Override
	public boolean isPoint() { return !parametric && super.isPoint(); }

	@Override
	public boolean isLine() { return parametric || super.isLine(); }

	@Override
	public boolean isMultiple() { return !parametric && super.isMultiple(); }

	@Override
	public Type getGeometricalType() {
		if (!parametric) return super.getGeometricalType();
		return geometricalType != null ? geometricalType : Type.LINESTRING;
	}

	@Override
	public Geometry getInnerGeometry() {
		if (!parametric) return super.getInnerGeometry();
		Geometry g = geometry;
		if (g == null) {
			final double[] ord = { x0, y0, z0, x1, y1, z1 };
			g = getGeometryFactory().createLineString(GamaCoordinateSequenceFactory.createPacked(3, ord, false));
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
		if (geom instanceof GamaLineShape l && l.parametric) {
			this.parametric = true;
			this.x0 = l.x0;
			this.y0 = l.y0;
			this.z0 = l.z0;
			this.x1 = l.x1;
			this.y1 = l.y1;
			this.z1 = l.z1;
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
		return GamaPointFactory.create((x0 + x1) * 0.5, (y0 + y1) * 0.5, (z0 + z1) * 0.5);
	}

	@Override
	public IPoint setLocation(final IPoint l) {
		if (!parametric) return super.setLocation(l);
		final double dx = l.getX() - (x0 + x1) * 0.5;
		final double dy = l.getY() - (y0 + y1) * 0.5;
		final double dz = sanitizeZ(l.getZ()) - (z0 + z1) * 0.5;
		this.x0 += dx;
		this.y0 += dy;
		this.z0 += dz;
		this.x1 += dx;
		this.y1 += dy;
		this.z1 += dz;
		this.geometry = null;
		invalidateGeometryCaches();
		return l;
	}

	@Override
	public IPoint getCentroid() {
		if (!parametric) return super.getCentroid();
		return GamaPointFactory.create((x0 + x1) * 0.5, (y0 + y1) * 0.5, (z0 + z1) * 0.5);
	}

	@Override
	public GamaShape withScaling(final Double scaling) {
		if (!parametric) return super.withScaling(scaling);
		if (scaling != null) {
			final double cx = (x0 + x1) * 0.5, cy = (y0 + y1) * 0.5, cz = (z0 + z1) * 0.5;
			final double s = scaling;
			this.x0 = cx + (x0 - cx) * s;
			this.y0 = cy + (y0 - cy) * s;
			this.z0 = cz + (z0 - cz) * s;
			this.x1 = cx + (x1 - cx) * s;
			this.y1 = cy + (y1 - cy) * s;
			this.z1 = cz + (z1 - cz) * s;
			if (is3D()) { setDepth(getDepth() * s); }
			this.geometry = null;
			invalidateGeometryCaches();
		}
		return this;
	}

	@Override
	public GamaShape withScaling(final Scaling3D bounds, final boolean isBoundingBox) {
		if (!parametric) return super.withScaling(bounds, isBoundingBox);
		if (bounds != null) {
			final double cx = (x0 + x1) * 0.5, cy = (y0 + y1) * 0.5, cz = (z0 + z1) * 0.5;
			final Scaling3D factors = isBoundingBox ? bounds.asBoundingBoxIn(getEnvelope()) : bounds;
			final double sx = factors.getX(), sy = factors.getY(), sz = factors.getZ();
			this.x0 = cx + (x0 - cx) * sx;
			this.y0 = cy + (y0 - cy) * sy;
			this.z0 = cz + (z0 - cz) * sz;
			this.x1 = cx + (x1 - cx) * sx;
			this.y1 = cy + (y1 - cy) * sy;
			this.z1 = cz + (z1 - cz) * sz;
			if (is3D()) { setDepth(isBoundingBox ? bounds.getZ() : getDepth() * bounds.getZ()); }
			this.geometry = null;
			invalidateGeometryCaches();
		}
		return this;
	}

	@Override
	public GamaShape withRotation(final AxisAngle rotation) {
		if (!parametric) return super.withRotation(rotation);
		if (rotation != null && rotation.getAngle() != 0.0) {
			final IPoint center = getLocation();
			final Rotation3D rot = new Rotation3D.CenteredOn(rotation, center);
			final IPoint p0 = GamaPointFactory.create(x0, y0, z0);
			final IPoint p1 = GamaPointFactory.create(x1, y1, z1);
			rot.applyTo(p0);
			rot.applyTo(p1);
			this.x0 = p0.getX();
			this.y0 = p0.getY();
			this.z0 = sanitizeZ(p0.getZ());
			this.x1 = p1.getX();
			this.y1 = p1.getY();
			this.z1 = sanitizeZ(p1.getZ());
			this.geometry = null;
			invalidateGeometryCaches();
		}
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
		final double dx = x1 - x0, dy = y1 - y0, dz = z1 - z0;
		return Math.sqrt(dx * dx + dy * dy + dz * dz);
	}

	@Override
	public double getWidthDouble() {
		if (!parametric) return super.getWidthDouble();
		return Math.abs(x1 - x0);
	}

	@Override
	public double getHeightDouble() {
		if (!parametric) return super.getHeightDouble();
		return Math.abs(y1 - y0);
	}

	@Override
	public Double getWidth() {
		if (!parametric) return super.getWidth();
		return Math.abs(x1 - x0);
	}

	@Override
	public Double getHeight() {
		if (!parametric) return super.getHeight();
		return Math.abs(y1 - y0);
	}

	@Override
	public IEnvelope getEnvelope() {
		if (!parametric) return super.getEnvelope();
		final double minX = Math.min(x0, x1), maxX = Math.max(x0, x1);
		final double minY = Math.min(y0, y1), maxY = Math.max(y0, y1);
		final double minZ = Math.min(z0, z1), maxZ = Math.max(z0, z1);
		final Double d = depth;
		if (d != null && d > 0.0 && minZ == maxZ)
			return GamaEnvelopeFactory.of(minX, maxX, minY, maxY, minZ - d * 0.5, maxZ + d * 0.5);
		return GamaEnvelopeFactory.of(minX, maxX, minY, maxY, minZ, maxZ);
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
		final IList<IPoint> result = GamaListFactory.create(POINT, 2);
		result.add(GamaPointFactory.create(x0, y0, z0));
		result.add(GamaPointFactory.create(x1, y1, z1));
		return result;
	}

	@Override
	public IShape copy(final IScope scope) {
		if (!parametric) return super.copy(scope);
		final GamaLineShape copy = new GamaLineShape(x0, y0, z0, x1, y1, z1);
		copy.sourceEnvelope = sourceEnvelope;
		copy.depth = depth;
		copy.geometricalType = geometricalType;
		return copy;
	}

	@Override
	public double euclidianDistanceTo(final IPoint g) {
		if (!parametric) return super.euclidianDistanceTo(g);
		return distanceToPoint(g.getX(), g.getY());
	}

	@Override
	public double euclidianDistanceTo(final IShape g) {
		if (!parametric) return super.euclidianDistanceTo(g);
		final IShape target = g == null ? null : g.getGeometry();
		if (target == null) return 0.0;
		if (target instanceof IPoint pt) return distanceToPoint(pt.getX(), pt.getY());
		if (target instanceof GamaPointShape ps && ps.isParametric()) return distanceToPoint(ps.getX(), ps.getY());
		if (target instanceof GamaCircleShape c && c.isParametric()) return c.euclidianDistanceTo(this);
		if (target instanceof GamaLineShape l && l.parametric)
			return Math.sqrt(GeometryUtils.segmentToSegmentDistSq(x0, y0, x1, y1, l.x0, l.y0, l.x1, l.y1));
		return super.euclidianDistanceTo(target);
	}

	@Override
	public boolean intersects(final IShape g) {
		if (!parametric) return super.intersects(g);
		final IShape target = g == null ? null : g.getGeometry();
		if (target == null || !target.hasGeometry()) return false;
		if (target instanceof IPoint pt) return containsPoint(pt.getX(), pt.getY());
		if (target instanceof GamaPointShape ps && ps.isParametric()) return containsPoint(ps.getX(), ps.getY());
		if (target instanceof GamaRectangleShape r && r.isParametric()) return r.intersectsSegment(x0, y0, x1, y1);
		if (target instanceof GamaCircleShape c && c.isParametric()) return c.intersects(this);
		return super.intersects(target);
	}

	@Override
	public boolean covers(final IShape g) {
		if (!parametric) return super.covers(g);
		final IShape target = g == null ? null : g.getGeometry();
		if (target == null || !target.hasGeometry()) return false;
		if (target instanceof IPoint pt) return containsPoint(pt.getX(), pt.getY());
		if (target instanceof GamaPointShape ps && ps.isParametric()) return containsPoint(ps.getX(), ps.getY());
		if (target instanceof GamaRectangleShape r && r.isParametric()) return false;
		if (target instanceof GamaCircleShape c && c.isParametric()) return false;
		return super.covers(target);
	}

	@Override
	public int hashCode() {
		if (!parametric) return super.hashCode();
		return envelopeHashCode(Math.min(x0, x1), Math.max(x0, x1), Math.min(y0, y1), Math.max(y0, y1));
	}

	@Override
	public boolean equals(final Object o) {
		if (this == o) return true;
		if (parametric && o instanceof GamaLineShape l && l.parametric)
			return x0 == l.x0 && y0 == l.y0 && x1 == l.x1 && y1 == l.y1;
		return super.equals(o);
	}

}
