/*******************************************************************************************************
 *
 * GamaCircleShape.java, in gama.core, is part of the source code of the GAMA modeling and simulation platform
 * (v.2025-03).
 *
 * (c) 2007-2026 UMI 209 UMMISCO IRD/SU & Partners (IRIT, MIAT, ESPACE-DEV, CTU)
 *
 * Visit https://github.com/gama-platform/gama for license information and contacts.
 *
 ********************************************************************************************************/
package gama.core.geometry;

import org.locationtech.jts.geom.CoordinateSequence;
import org.locationtech.jts.geom.CoordinateSequenceFilter;
import org.locationtech.jts.geom.Geometry;
import org.locationtech.jts.geom.LineString;
import org.locationtech.jts.geom.MultiPolygon;
import org.locationtech.jts.geom.Point;
import org.locationtech.jts.geom.Polygon;
import org.locationtech.jts.operation.buffer.BufferParameters;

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
 * Exact circular {@link GamaShape} (covering {@code circle}, {@code sphere}, {@code cylinder}, {@code cone}, and
 * {@code teapot}) storing {@code (cx, cy, cz, radius)} directly as primitives.
 * <p>
 * Computes exact Euclidean metrics ({@code π·r²}, {@code 2·π·r}), distances, intersection, and containment in
 * {@code O(1)} (or {@code O(V)} for arbitrary JTS geometries via disk convexity and triangle-inequality distance)
 * without allocating a JTS {@link Polygon} unless {@link #getInnerGeometry()} is explicitly requested. Non-uniform XY
 * scaling or 3D tilt rotations materialize the JTS polygon and degrade smoothly to {@link GamaShape}.
 */
public class GamaCircleShape extends GamaShape {

	/** True while this shape remains an exact horizontal circle. */
	private boolean parametric = true;

	private double cx, cy, cz, radius;

	/**
	 * Creates a circle shape centered at {@code (cx, cy, cz)} with {@code radius > 0}.
	 */
	public GamaCircleShape(final double cx, final double cy, final double cz, final double radius) {
		this.cx = cx;
		this.cy = cy;
		this.cz = sanitizeZ(cz);
		this.radius = radius;
		this.geometricalType = Type.CIRCLE;
	}

	@Override
	public boolean isParametric() { return parametric; }

	/** Returns {@code true} while this shape is represented as an exact horizontal circle. */
	public boolean isExactCircle() { return parametric; }

	public double getCx() { return cx; }

	public double getCy() { return cy; }

	public double getCz() { return cz; }

	public double getRadius() { return radius; }

	boolean containsPoint(final double px, final double py) {
		final double dx = px - cx;
		final double dy = py - cy;
		return dx * dx + dy * dy <= radius * radius;
	}

	double distanceToPoint(final double px, final double py) {
		final double dx = px - cx;
		final double dy = py - cy;
		final double d = Math.sqrt(dx * dx + dy * dy) - radius;
		return d <= 0.0 ? 0.0 : d;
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
		return geometricalType != null ? geometricalType : Type.CIRCLE;
	}

	@Override
	public Geometry getInnerGeometry() {
		if (!parametric) return super.getInnerGeometry();
		Geometry g = geometry;
		if (g == null) {
			g = radius > 0.0
					? GeometryUtils.fastPointBuffer(cx, cy, cz, radius, BufferParameters.DEFAULT_QUADRANT_SEGMENTS)
					: GeometryUtils.getGeometryFactory()
							.createPoint(GamaPointFactory.create(cx, cy, cz).toCoordinate());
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
		if (geom instanceof GamaCircleShape c && c.parametric) {
			this.parametric = true;
			this.cx = c.cx;
			this.cy = c.cy;
			this.cz = c.cz;
			this.radius = c.radius;
			this.geometry = null;
			this.depth = null;
			this.geometricalType = Type.CIRCLE;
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
		return GamaPointFactory.create(cx, cy, cz);
	}

	@Override
	public IPoint setLocation(final IPoint l) {
		if (!parametric) return super.setLocation(l);
		this.cx = l.getX();
		this.cy = l.getY();
		this.cz = sanitizeZ(l.getZ());
		this.geometry = null;
		invalidateGeometryCaches();
		return l;
	}

	@Override
	public IPoint getCentroid() {
		if (!parametric) return super.getCentroid();
		return GamaPointFactory.create(cx, cy, cz);
	}

	@Override
	public GamaShape withScaling(final Double scaling) {
		if (!parametric) return super.withScaling(scaling);
		if (scaling != null) {
			this.radius *= Math.abs(scaling);
			if (is3D()) { setDepth(getDepth() * scaling); }
			this.geometry = null;
			invalidateGeometryCaches();
		}
		return this;
	}

	@Override
	public GamaShape withScaling(final Scaling3D bounds, final boolean isBoundingBox) {
		if (!parametric) return super.withScaling(bounds, isBoundingBox);
		if (bounds == null) return this;
		if (Math.abs(bounds.getX()) == Math.abs(bounds.getY())) {
			if (isBoundingBox) {
				this.radius = Math.abs(bounds.getX()) * 0.5;
				if (is3D()) { setDepth(bounds.getZ()); }
			} else {
				this.radius *= Math.abs(bounds.getX());
				if (is3D()) { setDepth(getDepth() * bounds.getZ()); }
			}
			this.geometry = null;
			invalidateGeometryCaches();
			return this;
		}
		// Non-uniform XY scaling turns the circle into an ellipse: materialize and delegate to JTS.
		getInnerGeometry();
		parametric = false;
		return super.withScaling(bounds, isBoundingBox);
	}

	@Override
	public GamaShape withRotation(final AxisAngle rotation) {
		if (!parametric || rotation == null) return super.withRotation(rotation);
		if (rotation.getAngle() == 0.0) return this;
		// Rotating a flat 2D circle around the Z axis leaves it invariant; 3D tilts degrade to JTS.
		final IPoint axis = rotation.getAxis();
		if (axis == null || (axis.getX() == 0.0 && axis.getY() == 0.0)) return this;
		getInnerGeometry();
		parametric = false;
		return super.withRotation(rotation);
	}

	@Override
	public Double getArea() {
		if (!parametric) return super.getArea();
		return Math.PI * radius * radius;
	}

	@Override
	public double getPerimeter() {
		if (!parametric) return super.getPerimeter();
		return 2.0 * Math.PI * radius;
	}

	@Override
	public double getWidthDouble() {
		if (!parametric) return super.getWidthDouble();
		return 2.0 * radius;
	}

	@Override
	public double getHeightDouble() {
		if (!parametric) return super.getHeightDouble();
		return 2.0 * radius;
	}

	@Override
	public Double getWidth() {
		if (!parametric) return super.getWidth();
		return 2.0 * radius;
	}

	@Override
	public Double getHeight() {
		if (!parametric) return super.getHeight();
		return 2.0 * radius;
	}

	@Override
	public IEnvelope getEnvelope() {
		if (!parametric) return super.getEnvelope();
		final Double d = depth;
		if (d != null && d > 0.0)
			return GamaEnvelopeFactory.of(cx - radius, cx + radius, cy - radius, cy + radius, cz - d * 0.5,
					cz + d * 0.5);
		return GamaEnvelopeFactory.of(cx - radius, cx + radius, cy - radius, cy + radius, cz, cz);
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
	public IShape copy(final IScope scope) {
		if (!parametric) return super.copy(scope);
		final GamaCircleShape copy = new GamaCircleShape(cx, cy, cz, radius);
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
		// By the triangle inequality, dist(Disk(C, r), S) = max(0, dist(C, S) - r) for any closed set S in R^2.
		if (target instanceof IPoint pt) return distanceToPoint(pt.getX(), pt.getY());
		if (target instanceof GamaPointShape ps && ps.isParametric()) return distanceToPoint(ps.getX(), ps.getY());
		if (target instanceof GamaCircleShape c && c.parametric) {
			final double dx = cx - c.cx;
			final double dy = cy - c.cy;
			final double d = Math.sqrt(dx * dx + dy * dy) - (radius + c.radius);
			return d <= 0.0 ? 0.0 : d;
		}
		if (target instanceof GamaRectangleShape r && r.isParametric())
			return Math.max(0.0, r.distanceToPoint(cx, cy) - radius);
		if (target instanceof GamaLineShape l && l.isParametric())
			return Math.max(0.0, l.distanceToPoint(cx, cy) - radius);
		final Geometry g2 = target.getInnerGeometry();
		if (g2 == null || g2.isEmpty()) return 0.0;
		final double centerDist;
		if (g2 instanceof Point p) {
			centerDist = Math.hypot(p.getX() - cx, p.getY() - cy);
		} else if (g2 instanceof LineString ls) {
			centerDist = GeometryUtils.fastPointToLineStringDistance(cx, cy, ls);
		} else if (g2 instanceof Polygon || g2 instanceof MultiPolygon) {
			centerDist = GeometryUtils.fastPointToPolygonDistance(cx, cy, g2);
		} else {
			centerDist = g2.distance(GeometryUtils.getGeometryFactory()
					.createPoint(GamaPointFactory.create(cx, cy, cz).toCoordinate()));
		}
		final double d = centerDist - radius;
		return d <= 0.0 ? 0.0 : d;
	}

	@Override
	public boolean intersects(final IShape g) {
		if (!parametric) return super.intersects(g);
		final IShape target = g == null ? null : g.getGeometry();
		if (target == null || !target.hasGeometry()) return false;
		// Disk(C, r) intersects closed set S iff dist(C, S) <= r.
		if (target instanceof IPoint pt) return containsPoint(pt.getX(), pt.getY());
		if (target instanceof GamaPointShape ps && ps.isParametric()) return containsPoint(ps.getX(), ps.getY());
		if (target instanceof GamaCircleShape c && c.parametric) {
			final double dx = cx - c.cx;
			final double dy = cy - c.cy;
			final double sumR = radius + c.radius;
			return dx * dx + dy * dy <= sumR * sumR;
		}
		if (target instanceof GamaRectangleShape r && r.isParametric())
			return r.distSqToPoint(cx, cy) <= radius * radius;
		if (target instanceof GamaLineShape l && l.isParametric())
			return l.distSqToPoint(cx, cy) <= radius * radius;
		final Geometry other = target.getInnerGeometry();
		if (other == null || other.isEmpty()) return false;
		final var env = other.getEnvelopeInternal();
		if (env.getMaxX() < cx - radius || env.getMinX() > cx + radius
				|| env.getMaxY() < cy - radius || env.getMinY() > cy + radius)
			return false;
		final double rSq = radius * radius;
		if (other instanceof Point p) return containsPoint(p.getX(), p.getY());
		if (other instanceof LineString ls) return GeometryUtils.fastPointToLineStringDistSq(cx, cy, ls) <= rSq;
		if (other instanceof Polygon || other instanceof MultiPolygon)
			return GeometryUtils.fastPointToPolygonDistSq(cx, cy, other) <= rSq;
		return euclidianDistanceTo(target) == 0.0;
	}

	@Override
	public boolean covers(final IShape g) {
		if (!parametric) return super.covers(g);
		final IShape target = g == null ? null : g.getGeometry();
		if (target == null || !target.hasGeometry()) return false;
		if (target instanceof IPoint pt) return containsPoint(pt.getX(), pt.getY());
		if (target instanceof GamaPointShape ps && ps.isParametric()) return containsPoint(ps.getX(), ps.getY());
		if (target instanceof GamaCircleShape c && c.parametric) {
			if (radius < c.radius) return false;
			final double diff = radius - c.radius;
			final double dx = cx - c.cx;
			final double dy = cy - c.cy;
			return dx * dx + dy * dy <= diff * diff;
		}
		if (target instanceof GamaRectangleShape r && r.isParametric()) {
			// Farthest corner of the rectangle from (cx, cy) maximizes |x - cx| and |y - cy| independently.
			final double dx = Math.max(Math.abs(r.getMinX() - cx), Math.abs(r.getMaxX() - cx));
			final double dy = Math.max(Math.abs(r.getMinY() - cy), Math.abs(r.getMaxY() - cy));
			return dx * dx + dy * dy <= radius * radius;
		}
		if (target instanceof GamaLineShape l && l.isParametric())
			return containsPoint(l.getX0(), l.getY0()) && containsPoint(l.getX1(), l.getY1());
		final Geometry other = target.getInnerGeometry();
		if (other == null || other.isEmpty()) return false;
		final var env = other.getEnvelopeInternal();
		if (env.getMinX() < cx - radius || env.getMaxX() > cx + radius
				|| env.getMinY() < cy - radius || env.getMaxY() > cy + radius)
			return false;
		// Because a closed disk is convex, it covers any piecewise-linear geometry iff all of its vertices lie inside.
		final double rSq = radius * radius;
		final boolean[] allInside = { true };
		other.apply(new CoordinateSequenceFilter() {
			@Override
			public void filter(final CoordinateSequence seq, final int i) {
				final double dx = seq.getX(i) - cx;
				final double dy = seq.getY(i) - cy;
				if (dx * dx + dy * dy > rSq) { allInside[0] = false; }
			}

			@Override
			public boolean isDone() { return !allInside[0]; }

			@Override
			public boolean isGeometryChanged() { return false; }
		});
		return allInside[0];
	}

	@Override
	public int hashCode() {
		if (!parametric) return super.hashCode();
		return envelopeHashCode(cx - radius, cx + radius, cy - radius, cy + radius);
	}

	@Override
	public boolean equals(final Object o) {
		if (this == o) return true;
		if (parametric && o instanceof GamaCircleShape c && c.parametric)
			return cx == c.cx && cy == c.cy && radius == c.radius;
		return super.equals(o);
	}

}
