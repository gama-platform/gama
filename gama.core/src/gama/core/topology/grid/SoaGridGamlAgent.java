/*******************************************************************************************************
 *
 * SoaGridGamlAgent.java, in gama.core, is part of the source code of the GAMA modeling and simulation platform
 * (v.2025-03).
 *
 * (c) 2007-2026 UMI 209 UMMISCO IRD/SU & Partners (IRIT, MIAT, ESPACE-DEV, CTU)
 *
 * Visit https://github.com/gama-platform/gama for license information and contacts.
 *
 ********************************************************************************************************/
package gama.core.topology.grid;

import gama.api.kernel.object.AttributeLayout;
import gama.api.kernel.topology.IGridColumnStorage;
import gama.api.runtime.scope.IScope;
import gama.api.types.geometry.IPoint;
import gama.api.types.geometry.IShape;
import gama.api.utils.geometry.IEnvelope;
import gama.core.agent.GamlAgent;

/**
 * Structure-of-Arrays (SoA) grid cell agent extending {@link GamlAgent} for regular grids
 * ({@code use_regular_agents: true} or grids hosting micro-species).
 */
public final class SoaGridGamlAgent extends GamlAgent {

	private final IGridColumnStorage soa;
	final GamaSpatialMatrix grid;

	public SoaGridGamlAgent(final GridPopulation pop, final int index, final IShape geometry,
			final IGridColumnStorage soa, final GamaSpatialMatrix grid) {
		super(pop, index, geometry, false);
		this.soa = soa;
		this.grid = grid;
	}

	boolean hasLazyGeometry() { return this.geometry == null; }

	@Override
	public boolean hasStandardStep() { return true; }

	@Override
	public boolean isSlotInitialized(final int bitIndex) {
		return soa != null && soa.isSlotInitialized(getIndex(), bitIndex);
	}

	@Override
	protected boolean hasAnyInitializedSlot() {
		return soa != null && soa.hasAnyInitializedSlot(getIndex());
	}

	@Override
	protected void markSlotInitialized(final int bitIndex) {
		if (soa != null) { soa.markSlotInitialized(getIndex(), bitIndex); }
	}

	@Override
	protected void clearSlotBit(final int bitIndex) {
		if (soa != null) { soa.clearSlotBit(getIndex(), bitIndex); }
	}

	@Override
	public int getIntSlot(final int idx) { return soa.getInt(getIndex(), idx); }

	@Override
	public void setIntSlot(final int idx, final int bitIndex, final int value) {
		soa.setInt(getIndex(), idx, bitIndex, value);
	}

	@Override
	public double getDoubleSlot(final int idx) { return soa.getDouble(getIndex(), idx); }

	@Override
	public void setDoubleSlot(final int idx, final int bitIndex, final double value) {
		soa.setDouble(getIndex(), idx, bitIndex, value);
	}

	@Override
	public boolean getBoolSlot(final int idx) { return soa.getBool(getIndex(), idx); }

	@Override
	public void setBoolSlot(final int idx, final int bitIndex, final boolean value) {
		soa.setBool(getIndex(), idx, bitIndex, value);
	}

	@Override
	public Object getObjSlot(final int idx) { return soa.getObj(getIndex(), idx); }

	@Override
	public void setObjSlot(final int idx, final int bitIndex, final Object value) {
		soa.setObj(getIndex(), idx, bitIndex, value);
	}

	@Override
	public void clearSlot(final AttributeLayout.Slot slot) {
		if (soa != null) { soa.clearSlot(getIndex(), slot); }
	}

	@Override
	public void dispose() {
		if (soa != null && !dead) { soa.clearCell(getIndex()); }
		super.dispose();
	}

	@Override
	public IShape getGeometry(final IScope scope) {
		IShape g = this.geometry;
		if (g == null) {
			synchronized (this) {
				g = this.geometry;
				if (g == null) {
					g = SoaGridAgent.materializeGeometry(this, grid);
					this.geometry = g;
				}
			}
		}
		return g;
	}

	@Override
	public Type getGeometricalType() {
		final IShape g = this.geometry;
		if (g != null) return g.getGeometricalType();
		return grid.useIndividualShapes ? Type.POLYGON : grid.referenceShape.getGeometricalType();
	}

	@Override
	public IPoint getLocation() {
		final IShape g = this.geometry;
		return g != null ? g.getLocation() : SoaGridAgent.analyticalCenter(grid, getIndex());
	}

	@Override
	public IPoint getLocation(final IScope scope) {
		final IShape g = this.geometry;
		return g != null ? g.getLocation() : SoaGridAgent.analyticalCenter(grid, getIndex());
	}

	@Override
	public IPoint getCentroid() {
		final IShape g = this.geometry;
		return g != null ? g.getCentroid() : SoaGridAgent.analyticalCenter(grid, getIndex());
	}

	@Override
	public Double getArea() {
		final IShape g = this.geometry;
		return g != null ? g.getArea() : grid.cellWidth * grid.cellHeight;
	}

	@Override
	public double getPerimeter() {
		final IShape g = this.geometry;
		return g != null ? g.getPerimeter() : 2.0 * (grid.cellWidth + grid.cellHeight);
	}

	@Override
	public Double getWidth() {
		final IShape g = this.geometry;
		return g != null ? g.getWidth() : grid.cellWidth;
	}

	@Override
	public Double getHeight() {
		final IShape g = this.geometry;
		return g != null ? g.getHeight() : grid.cellHeight;
	}

	@Override
	public boolean isPoint() {
		final IShape g = this.geometry;
		return g != null && g.isPoint();
	}

	@Override
	public boolean isLine() {
		final IShape g = this.geometry;
		return g != null && g.isLine();
	}

	@Override
	public boolean isMultiple() {
		final IShape g = this.geometry;
		return g != null && g.isMultiple();
	}

	@Override
	public IEnvelope getEnvelope() {
		final IShape g = this.geometry;
		return g != null ? g.getEnvelope() : SoaGridAgent.analyticalEnvelope(grid, getIndex());
	}

	@Override
	public boolean covers(final IShape other) {
		final IShape g = this.geometry;
		if (g != null) return g.covers(other);
		if (other != null && other.isPoint())
			return SoaGridAgent.analyticalContainsPoint(grid, getIndex(), other.getLocation());
		return getGeometry(null).covers(other);
	}

	@Override
	public boolean intersects(final IShape other) {
		final IShape g = this.geometry;
		if (g != null) return g.intersects(other);
		if (other != null && other.isPoint())
			return SoaGridAgent.analyticalContainsPoint(grid, getIndex(), other.getLocation());
		return getGeometry(null).intersects(other);
	}

	@Override
	public double euclidianDistanceTo(final IPoint p) {
		final IShape g = this.geometry;
		if (g != null) return g.euclidianDistanceTo(p);
		return SoaGridAgent.analyticalDistanceToPoint(grid, getIndex(), p);
	}

	@Override
	public double euclidianDistanceTo(final IShape other) {
		final IShape g = this.geometry;
		if (g != null) return g.euclidianDistanceTo(other);
		if (other == null) return 0.0;
		if (other.isPoint()) return SoaGridAgent.analyticalDistanceToPoint(grid, getIndex(), other.getLocation());
		final double d = SoaGridAgent.analyticalDistanceToCell(grid, getIndex(), other);
		return d >= 0.0 ? d : getGeometry(null).euclidianDistanceTo(other);
	}

}
