/*******************************************************************************************************
 *
 * GamaRectangleShape.java, in gama.core, is part of the source code of the GAMA modeling and simulation platform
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
import gama.api.utils.geometry.IEnvelope;
import gama.api.utils.geometry.Scaling3D;

/**
 * Lightweight axis-aligned rectangular {@link GamaShape} (covering {@code rectangle}, {@code square}, {@code box},
 * {@code cube}, and {@code pyramid}) storing exact bounds {@code (minX, maxX, minY, maxY, cz)} directly as primitives
 * and materializing a JTS {@link org.locationtech.jts.geom.Polygon} lazily on demand via {@link #getInnerGeometry()}.
 * <p>
 * Storing exact bounds rather than center + half-extents prevents IEEE-754 1-ULP shrinkage when constructing envelopes
 * or intersecting rectangles. All 2D metrics, envelopes, distances, and containment predicates are mathematically
 * identical to the JTS rectangle. Non-axis-aligned rotations degrade seamlessly to JTS-backed mode in place.
 */
public class GamaRectangleShape extends GamaShape {

	/** True while this shape remains an axis-aligned rectangle. */
	private boolean parametric = true;

	private double minX, maxX, minY, maxY, cz;

	/**
	 * Creates an axis-aligned rectangle centered at {@code (cx, cy, cz)} with half-extents {@code halfW, halfH > 0}.
	 */
	public GamaRectangleShape(final double cx, final double cy, final double cz, final double halfW,
			final double halfH) {
		final double hw = Math.abs(halfW);
		final double hh = Math.abs(halfH);
		this.minX = cx - hw;
		this.maxX = cx + hw;
		this.minY = cy - hh;
		this.maxY = cy + hh;
		this.cz = sanitizeZ(cz);
	}

	/**
	 * Creates an axis-aligned rectangle directly from exact bounds {@code [minX, maxX] x [minY, maxY]} at elevation
	 * {@code cz}, preserving bit-exact envelope corners with zero ULP rounding loss.
	 */
	public static GamaRectangleShape fromBounds(final double minX, final double maxX, final double minY,
			final double maxY, final double cz) {
		final GamaRectangleShape rect = new GamaRectangleShape(0.0, 0.0, cz, 0.0, 0.0);
		rect.minX = Math.min(minX, maxX);
		rect.maxX = Math.max(minX, maxX);
		rect.minY = Math.min(minY, maxY);
		rect.maxY = Math.max(minY, maxY);
		return rect;
	}

	@Override
	public boolean isParametric() { return parametric; }

	/** Returns {@code true} while this shape is represented as an exact axis-aligned rectangle. */
	public boolean isExactRectangle() { return parametric; }

	public double getCenterX() { return 0.5 * (minX + maxX); }

	public double getCenterY() { return 0.5 * (minY + maxY); }

	public double getCenterZ() { return cz; }

	public double getHalfWidth() { return 0.5 * (maxX - minX); }

	public double getHalfHeight() { return 0.5 * (maxY - minY); }

	public double getMinX() { return minX; }

	public double getMaxX() { return maxX; }

	public double getMinY() { return minY; }

	public double getMaxY() { return maxY; }

	double getCx() { return 0.5 * (minX + maxX); }

	double getCy() { return 0.5 * (minY + maxY); }

	double getCz() { return cz; }

	double getHalfW() { return 0.5 * (maxX - minX); }

	double getHalfH() { return 0.5 * (maxY - minY); }

	boolean containsPoint(final double px, final double py) {
		return px >= minX && px <= maxX && py >= minY && py <= maxY;
	}

	double distSqToPoint(final double px, final double py) {
		final double dx = px < minX ? minX - px : px > maxX ? px - maxX : 0.0;
		final double dy = py < minY ? minY - py : py > maxY ? py - maxY : 0.0;
		return dx * dx + dy * dy;
	}

	double distanceToPoint(final double px, final double py) {
		return Math.sqrt(distSqToPoint(px, py));
	}

	/** Exact Liang-Barsky segment vs. axis-aligned box intersection test (zero allocations). */
	boolean intersectsSegment(final double x0, final double y0, final double x1, final double y1) {
		double t0 = 0.0, t1 = 1.0;
		final double dx = x1 - x0;
		final double dy = y1 - y0;
		if (dx == 0.0) {
			if (x0 < minX || x0 > maxX) return false;
		} else {
			final double inv = 1.0 / dx;
			double tx1 = (minX - x0) * inv;
			double tx2 = (maxX - x0) * inv;
			if (tx1 > tx2) {
				final double tmp = tx1;
				tx1 = tx2;
				tx2 = tmp;
			}
			if (tx1 > t0) { t0 = tx1; }
			if (tx2 < t1) { t1 = tx2; }
			if (t0 > t1) return false;
		}
		if (dy == 0.0) {
			if (y0 < minY || y0 > maxY) return false;
		} else {
			final double inv = 1.0 / dy;
			double ty1 = (minY - y0) * inv;
			double ty2 = (maxY - y0) * inv;
			if (ty1 > ty2) {
				final double tmp = ty1;
				ty1 = ty2;
				ty2 = tmp;
			}
			if (ty1 > t0) { t0 = ty1; }
			if (ty2 < t1) { t1 = ty2; }
			if (t0 > t1) return false;
		}
		return t0 <= t1;
	}

	@Override
	public boolean hasGeometry() { return parametric || super.hasGeometry(); }

	@Override
	public boolean isPoint() { return !parametric && super.isPoint(); }

	@Override
	public boolean isLine() { return !parametric && super.isLine(); }

	@Override
	public boolean isMultiple() { return !parametric && super.isMultiple(); }

	@Override
	public Type getGeometricalType() {
		if (!parametric) return super.getGeometricalType();
		return geometricalType != null ? geometricalType : Type.POLYGON;
	}

	@Override
	public Geometry getInnerGeometry() {
		if (!parametric) return super.getInnerGeometry();
		Geometry g = geometry;
		if (g == null) {
			// Match InternalGamaShapeFactory's clockwise 5-vertex rectangle ring exactly.
			final double[] packed = { minX, maxY, cz, minX, minY, cz, maxX, minY, cz, maxX, maxY, cz, minX, maxY, cz };
			final var gf = getGeometryFactory();
			g = gf.createPolygon(gf.createLinearRing(GamaCoordinateSequenceFactory.createPacked(3, packed, true)),
					null);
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
		if (geom instanceof GamaRectangleShape r && r.parametric) {
			this.parametric = true;
			this.minX = r.minX;
			this.maxX = r.maxX;
			this.minY = r.minY;
			this.maxY = r.maxY;
			this.cz = r.cz;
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
		return GamaPointFactory.create(getCenterX(), getCenterY(), cz);
	}

	@Override
	public IPoint setLocation(final IPoint l) {
		if (!parametric) return super.setLocation(l);
		final double hw = getHalfWidth();
		final double hh = getHalfHeight();
		final double lx = l.getX();
		final double ly = l.getY();
		this.minX = lx - hw;
		this.maxX = lx + hw;
		this.minY = ly - hh;
		this.maxY = ly + hh;
		this.cz = sanitizeZ(l.getZ());
		this.geometry = null;
		invalidateGeometryCaches();
		return l;
	}

	@Override
	public IPoint getCentroid() {
		if (!parametric) return super.getCentroid();
		return GamaPointFactory.create(getCenterX(), getCenterY(), cz);
	}

	@Override
	public GamaShape withScaling(final Double scaling) {
		if (!parametric) return super.withScaling(scaling);
		if (scaling != null) {
			final double factor = Math.abs(scaling);
			final double cx = getCenterX(), cy = getCenterY();
			final double hw = getHalfWidth() * factor;
			final double hh = getHalfHeight() * factor;
			this.minX = cx - hw;
			this.maxX = cx + hw;
			this.minY = cy - hh;
			this.maxY = cy + hh;
			if (is3D()) { setDepth(getDepth() * scaling); }
			this.geometry = null;
			invalidateGeometryCaches();
		}
		return this;
	}

	@Override
	public GamaShape withScaling(final Scaling3D bounds, final boolean isBoundingBox) {
		if (!parametric) return super.withScaling(bounds, isBoundingBox);
		if (bounds != null) {
			final double cx = getCenterX(), cy = getCenterY();
			final double hw, hh;
			if (isBoundingBox) {
				hw = Math.abs(bounds.getX()) * 0.5;
				hh = Math.abs(bounds.getY()) * 0.5;
				if (is3D()) { setDepth(bounds.getZ()); }
			} else {
				hw = getHalfWidth() * Math.abs(bounds.getX());
				hh = getHalfHeight() * Math.abs(bounds.getY());
				if (is3D()) { setDepth(getDepth() * bounds.getZ()); }
			}
			this.minX = cx - hw;
			this.maxX = cx + hw;
			this.minY = cy - hh;
			this.maxY = cy + hh;
			this.geometry = null;
			invalidateGeometryCaches();
		}
		return this;
	}

	@Override
	public GamaShape withRotation(final AxisAngle rotation) {
		if (!parametric || rotation == null) return super.withRotation(rotation);
		// Any non-zero rotation may tilt or turn the rectangle off-axis: materialize into JTS and degrade cleanly.
		if (rotation.getAngle() == 0.0) return this;
		getInnerGeometry();
		parametric = false;
		return super.withRotation(rotation);
	}

	@Override
	public Double getArea() {
		if (!parametric) return super.getArea();
		return (maxX - minX) * (maxY - minY);
	}

	@Override
	public double getPerimeter() {
		if (!parametric) return super.getPerimeter();
		return 2.0 * ((maxX - minX) + (maxY - minY));
	}

	@Override
	public double getWidthDouble() {
		if (!parametric) return super.getWidthDouble();
		return maxX - minX;
	}

	@Override
	public double getHeightDouble() {
		if (!parametric) return super.getHeightDouble();
		return maxY - minY;
	}

	@Override
	public Double getWidth() {
		if (!parametric) return super.getWidth();
		return maxX - minX;
	}

	@Override
	public Double getHeight() {
		if (!parametric) return super.getHeight();
		return maxY - minY;
	}

	@Override
	public IEnvelope getEnvelope() {
		if (!parametric) return super.getEnvelope();
		final Double d = depth;
		if (d != null && d > 0.0)
			return GamaEnvelopeFactory.of(minX, maxX, minY, maxY, cz - d * 0.5, cz + d * 0.5);
		return GamaEnvelopeFactory.of(minX, maxX, minY, maxY, cz, cz);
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
		final IList<IPoint> result = GamaListFactory.create(POINT, 5);
		result.add(GamaPointFactory.create(minX, maxY, cz));
		result.add(GamaPointFactory.create(minX, minY, cz));
		result.add(GamaPointFactory.create(maxX, minY, cz));
		result.add(GamaPointFactory.create(maxX, maxY, cz));
		result.add(GamaPointFactory.create(minX, maxY, cz));
		return result;
	}

	@Override
	public IShape copy(final IScope scope) {
		if (!parametric) return super.copy(scope);
		final GamaRectangleShape copy = fromBounds(minX, maxX, minY, maxY, cz);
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
		if (target instanceof GamaRectangleShape r && r.parametric) {
			final double dx = r.maxX < minX ? minX - r.maxX : r.minX > maxX ? r.minX - maxX : 0.0;
			final double dy = r.maxY < minY ? minY - r.maxY : r.minY > maxY ? r.minY - maxY : 0.0;
			return Math.sqrt(dx * dx + dy * dy);
		}
		if (target instanceof GamaCircleShape c && c.isParametric())
			return Math.max(0.0, distanceToPoint(c.getCx(), c.getCy()) - c.getRadius());
		return super.euclidianDistanceTo(target);
	}

	@Override
	public boolean covers(final IShape g) {
		if (!parametric) return super.covers(g);
		final IShape target = g == null ? null : g.getGeometry();
		if (target == null || !target.hasGeometry()) return false;
		// For an axis-aligned rectangle, R covers any non-empty geometry G iff R's AABB covers G's AABB.
		if (target instanceof IPoint pt) return containsPoint(pt.getX(), pt.getY());
		if (target instanceof GamaPointShape ps && ps.isParametric()) return containsPoint(ps.getX(), ps.getY());
		if (target instanceof GamaRectangleShape r && r.parametric)
			return r.minX >= minX && r.maxX <= maxX && r.minY >= minY && r.maxY <= maxY;
		if (target instanceof GamaCircleShape c && c.isParametric())
			return c.getCx() - c.getRadius() >= minX && c.getCx() + c.getRadius() <= maxX
					&& c.getCy() - c.getRadius() >= minY && c.getCy() + c.getRadius() <= maxY;
		if (target instanceof GamaLineShape l && l.isParametric())
			return containsPoint(l.getX0(), l.getY0()) && containsPoint(l.getX1(), l.getY1());
		final Geometry other = target.getInnerGeometry();
		if (other == null || other.isEmpty()) return false;
		final var env = other.getEnvelopeInternal();
		return env.getMinX() >= minX && env.getMaxX() <= maxX && env.getMinY() >= minY && env.getMaxY() <= maxY;
	}

	@Override
	public boolean intersects(final IShape g) {
		if (!parametric) return super.intersects(g);
		final IShape target = g == null ? null : g.getGeometry();
		if (target == null || !target.hasGeometry()) return false;
		if (target instanceof IPoint pt) return containsPoint(pt.getX(), pt.getY());
		if (target instanceof GamaPointShape ps && ps.isParametric()) return containsPoint(ps.getX(), ps.getY());
		if (target instanceof GamaRectangleShape r && r.parametric)
			return r.maxX >= minX && r.minX <= maxX && r.maxY >= minY && r.minY <= maxY;
		if (target instanceof GamaCircleShape c && c.isParametric())
			return distSqToPoint(c.getCx(), c.getCy()) <= c.getRadius() * c.getRadius();
		if (target instanceof GamaLineShape l && l.isParametric())
			return intersectsSegment(l.getX0(), l.getY0(), l.getX1(), l.getY1());
		final Geometry other = target.getInnerGeometry();
		if (other == null || other.isEmpty()) return false;
		final var env = other.getEnvelopeInternal();
		if (env.getMaxX() < minX || env.getMinX() > maxX || env.getMaxY() < minY || env.getMinY() > maxY) return false;
		// Any non-empty geometry fully inside the rectangle is guaranteed to intersect it.
		if (env.getMinX() >= minX && env.getMaxX() <= maxX && env.getMinY() >= minY && env.getMaxY() <= maxY)
			return true;
		return super.intersects(target);
	}

	@Override
	public int hashCode() {
		if (!parametric) return super.hashCode();
		return envelopeHashCode(minX, maxX, minY, maxY);
	}

	@Override
	public boolean equals(final Object o) {
		if (this == o) return true;
		if (parametric && o instanceof GamaRectangleShape r && r.parametric)
			return minX == r.minX && maxX == r.maxX && minY == r.minY && maxY == r.maxY;
		return super.equals(o);
	}

}
