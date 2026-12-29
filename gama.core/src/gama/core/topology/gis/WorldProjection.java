/*******************************************************************************************************
 *
 * WorldProjection.java, in gama.core, is part of the source code of the GAMA modeling and simulation platform
 * (v.2025-03).
 *
 * (c) 2007-2026 UMI 209 UMMISCO IRD/SU & Partners (IRIT, MIAT, ESPACE-DEV, CTU)
 *
 * Visit https://github.com/gama-platform/gama for license information and contacts.
 *
 ********************************************************************************************************/
package gama.core.topology.gis;

import javax.measure.UnitConverter;

import org.locationtech.jts.geom.CoordinateFilter;
import org.locationtech.jts.geom.Geometry;

import gama.api.kernel.topology.ICoordinateReferenceSystem;
import gama.api.kernel.topology.IProjectionFactory;
import gama.api.runtime.scope.IScope;
import gama.api.utils.geometry.IEnvelope;

/**
 * The Class WorldProjection.
 */
public class WorldProjection extends Projection {

	/** The unit converter. */
	public UnitConverter unitConverter;

	/** The inverse unit converter. */
	public UnitConverter inverseUnitConverter;

	/**
	 * Instantiates a new world projection.
	 *
	 * @param scope
	 *            the scope
	 * @param crs
	 *            the crs
	 * @param env
	 *            the env
	 * @param fact
	 *            the fact
	 */
	public WorldProjection(final IScope scope, final ICoordinateReferenceSystem crs, final IEnvelope env,
			final IProjectionFactory fact) {
		super(scope, null, crs, env, fact);
	}

	@Override
	public void translate(final Geometry geom) {
		if (projectedEnv != null) {
			final double minX = projectedEnv.getMinX();
			final double heightPlusMinY = projectedEnv.getHeight() + projectedEnv.getMinY();
			geom.apply(new org.locationtech.jts.geom.CoordinateSequenceFilter() {
				@Override
				public void filter(final org.locationtech.jts.geom.CoordinateSequence seq, final int i) {
					seq.setOrdinate(i, org.locationtech.jts.geom.CoordinateSequence.X, seq.getX(i) - minX);
					seq.setOrdinate(i, org.locationtech.jts.geom.CoordinateSequence.Y, -seq.getY(i) + heightPlusMinY);
				}
				@Override public boolean isDone() { return false; }
				@Override public boolean isGeometryChanged() { return true; }
			});
			geom.geometryChanged();
		}
	}

	@Override
	public void inverseTranslate(final Geometry geom) {
		if (projectedEnv != null) {
			final double minX = projectedEnv.getMinX();
			final double heightPlusMinY = projectedEnv.getHeight() + projectedEnv.getMinY();
			geom.apply(new org.locationtech.jts.geom.CoordinateSequenceFilter() {
				@Override
				public void filter(final org.locationtech.jts.geom.CoordinateSequence seq, final int i) {
					seq.setOrdinate(i, org.locationtech.jts.geom.CoordinateSequence.X, seq.getX(i) + minX);
					seq.setOrdinate(i, org.locationtech.jts.geom.CoordinateSequence.Y, -seq.getY(i) + heightPlusMinY);
				}
				@Override public boolean isDone() { return false; }
				@Override public boolean isGeometryChanged() { return true; }
			});
			geom.geometryChanged();
		}
	}

	@Override
	public void convertUnit(final Geometry geom) {
		if (unitConverter != null) {
			geom.apply(new org.locationtech.jts.geom.CoordinateSequenceFilter() {
				@Override
				public void filter(final org.locationtech.jts.geom.CoordinateSequence seq, final int i) {
					seq.setOrdinate(i, org.locationtech.jts.geom.CoordinateSequence.X, unitConverter.convert(seq.getX(i)));
					seq.setOrdinate(i, org.locationtech.jts.geom.CoordinateSequence.Y, unitConverter.convert(seq.getY(i)));
					seq.setOrdinate(i, org.locationtech.jts.geom.CoordinateSequence.Z, unitConverter.convert(seq.getZ(i)));
				}
				@Override public boolean isDone() { return false; }
				@Override public boolean isGeometryChanged() { return true; }
			});
			geom.geometryChanged();
		}
	}

	@Override
	public void inverseConvertUnit(final Geometry geom) {
		if (inverseUnitConverter != null) {
			geom.apply(new org.locationtech.jts.geom.CoordinateSequenceFilter() {
				@Override
				public void filter(final org.locationtech.jts.geom.CoordinateSequence seq, final int i) {
					seq.setOrdinate(i, org.locationtech.jts.geom.CoordinateSequence.X, inverseUnitConverter.convert(seq.getX(i)));
					seq.setOrdinate(i, org.locationtech.jts.geom.CoordinateSequence.Y, inverseUnitConverter.convert(seq.getY(i)));
					seq.setOrdinate(i, org.locationtech.jts.geom.CoordinateSequence.Z, inverseUnitConverter.convert(seq.getZ(i)));
				}
				@Override public boolean isDone() { return false; }
				@Override public boolean isGeometryChanged() { return true; }
			});
			geom.geometryChanged();
		}
	}

	/**
	 * Update translations.
	 *
	 * @param env
	 *            the env
	 */
	public void updateTranslations(final IEnvelope env) {
		if (env != null) { projectedEnv = env; }
	}

	/**
	 * Update unit.
	 *
	 * @param uc
	 *            the unit converter
	 */
	public void updateUnit(final UnitConverter uc) {
		if (uc != null) {
			this.unitConverter = uc;
			this.inverseUnitConverter = uc.inverse();
		}
	}

}