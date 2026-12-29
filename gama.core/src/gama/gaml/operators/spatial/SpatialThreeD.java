/*******************************************************************************************************
 *
 * SpatialThreeD.java, in gama.core, is part of the source code of the GAMA modeling and simulation platform
 * (v.2025-03).
 *
 * (c) 2007-2026 UMI 209 UMMISCO IRD/SU & Partners (IRIT, MIAT, ESPACE-DEV, CTU)
 *
 * Visit https://github.com/gama-platform/gama for license information and contacts.
 *
 ********************************************************************************************************/
package gama.gaml.operators.spatial;

import org.locationtech.jts.geom.CoordinateSequence;
import org.locationtech.jts.geom.CoordinateSequenceFilter;
import org.locationtech.jts.geom.Geometry;

import gama.annotations.doc;
import gama.annotations.example;
import gama.annotations.operator;
import gama.annotations.test;
import gama.annotations.support.IConcept;
import gama.annotations.support.IOperatorCategory;
import gama.api.exceptions.GamaRuntimeException;
import gama.api.gaml.types.Types;
import gama.api.runtime.scope.IScope;
import gama.api.types.geometry.GamaShapeFactory;
import gama.api.types.geometry.IShape;
import gama.api.types.misc.IContainer;

/**
 * Provides GAML operators for manipulating the Z (elevation) component of geometries in
 * three-dimensional space.
 *
 * <p>Operators exposed by this class:
 * <ul>
 *   <li>{@code set_z(geometry, int, float)} — sets the Z ordinate of the <em>n</em>-th
 *       point of a geometry to the given value.</li>
 *   <li>{@code set_z(geometry, list)} — sets the Z ordinate of every point of a geometry
 *       to the corresponding value in the supplied list (in index order).</li>
 * </ul>
 *
 * <p>Both operators return a new {@link IShape} with the modified Z coordinates; the
 * original geometry is not mutated.  Out-of-bounds index accesses result in a
 * {@code GamaRuntimeException} warning rather than a silent failure.
 *
 * <p>Usage example:
 * <pre>{@code
 * geometry elevated <- set_z(triangle(3), 1, 5.0);
 * geometry terrain  <- triangle(3) set_z [0, 5, 10];
 * }</pre>
 *
 * @author Alexis Drogoul, Patrick Taillandier and others (UMI UMMISCO IRD/SU)
 * @see IShape
 */
public class SpatialThreeD {

	/**
	 * Sets the z.
	 *
	 * @param scope
	 *            the scope
	 * @param geom
	 *            the geom
	 * @param index
	 *            the index
	 * @param z
	 *            the z
	 * @return the i shape
	 */
	@operator (
			value = { "set_z" },
			category = { IOperatorCategory.SPATIAL, IOperatorCategory.THREED },
			concept = { IConcept.GEOMETRY, IConcept.SPATIAL_COMPUTATION, IConcept.POINT, IConcept.THREED })
	@doc (
			value = "Sets the z ordinate of the n-th point of a geometry to the value provided by the third argument",
			masterDoc = true,
			examples = { @example (
					value = "set_z (triangle(3), 1, 3.0)",
					test = false) },
			see = {})
	@test ("set_z (triangle(3), 1, 3.0).points[1].z = 3.0")
	public static IShape set_z(final IScope scope, final IShape geom, final Integer index, final Double z) {
		if (geom == null) return null;
		final Geometry g = geom.getInnerGeometry();
		if (g == null) return geom;
		if (index < 0 || index > g.getNumPoints() - 1)
			throw GamaRuntimeException.warning("Trying to modify a point outside the bounds of the geometry", scope);
		// Copy the geometry before mutating to avoid modifying a potentially shared JTS object
		final Geometry copy = (Geometry) g.clone();
		copy.apply(new CoordinateSequenceFilter() {

			boolean done = false;

			@Override
			public void filter(final CoordinateSequence seq, final int i) {
				if (i == index) {
					seq.setOrdinate(i, CoordinateSequence.Z, z);
					done = true;
				}
			}

			@Override
			public boolean isDone() { return done; }

			@Override
			public boolean isGeometryChanged() { return done; }
		});
		copy.geometryChanged();
		final IShape result = GamaShapeFactory.createFrom(copy).withAttributesOf(geom);
		return result;
	}

	/**
	 * Sets the z.
	 *
	 * @param scope
	 *            the scope
	 * @param geom
	 *            the geom
	 * @param coords
	 *            the coords
	 * @return the i shape
	 */
	@operator (
			value = { "set_z" },
			category = { IOperatorCategory.SPATIAL, IOperatorCategory.THREED },
			concept = {})
	@doc (
			value = "Sets the z ordinate of each point of a geometry to the value provided, in order, by the right argument",
			examples = { @example (
					value = "triangle(3) set_z [5,10,14]",
					test = false) },
			see = {})
	@test ("list<int> zzz <- (triangle(3) set_z [5,10,14]).points collect each.z; zzz[1] = 10")
	public static IShape set_z(final IScope scope, final IShape geom, final IContainer coords) {
		if (geom == null) return null;
		final Geometry g = geom.getInnerGeometry();
		if (g == null) return geom;
		if (coords == null || coords.isEmpty(scope)) return null;
		if (coords.length(scope) > g.getNumPoints())
			throw GamaRuntimeException.warning("Trying to modify a point outside the bounds of the geometry", scope);
		final double[] zs = new double[coords.length(scope)];
		int i = 0;
		for (final Object o : coords.iterable(scope)) { zs[i++] = Types.FLOAT.cast(scope, o, null, false); }
		// Copy the geometry before mutating to avoid modifying a potentially shared JTS object
		final Geometry copy = (Geometry) g.clone();
		copy.apply(new CoordinateSequenceFilter() {

			@Override
			public void filter(final CoordinateSequence seq, final int i) {
				if (i <= zs.length - 1) { seq.setOrdinate(i, CoordinateSequence.Z, zs[i]); }
			}

			@Override
			public boolean isDone() { return false; }

			@Override
			public boolean isGeometryChanged() { return true; }
		});
		copy.geometryChanged();
		return GamaShapeFactory.createFrom(copy).withAttributesOf(geom);
	}

}
