/*******************************************************************************************************
 *
 * SoaGridAgent.java, in gama.core, is part of the source code of the GAMA modeling and simulation platform
 * (v.2025-03).
 *
 * (c) 2007-2026 UMI 209 UMMISCO IRD/SU & Partners (IRIT, MIAT, ESPACE-DEV, CTU)
 *
 * Visit https://github.com/gama-platform/gama for license information and contacts.
 *
 ********************************************************************************************************/
package gama.core.topology.grid;

import gama.api.kernel.agent.IAgent;
import gama.api.kernel.object.AttributeLayout;
import gama.api.kernel.topology.IGridColumnStorage;
import gama.api.runtime.scope.IScope;
import gama.api.types.geometry.GamaPointFactory;
import gama.api.types.geometry.IPoint;
import gama.api.types.geometry.IShape;
import gama.api.utils.geometry.GamaEnvelopeFactory;
import gama.api.utils.geometry.IEnvelope;
import gama.core.agent.MinimalAgent;

/**
 * Lightweight Structure-of-Arrays (SoA) grid cell agent extending {@link MinimalAgent}.
 *
 * <p>
 * Eliminates per-cell attribute arrays ({@code int[]}, {@code double[]}, {@code boolean[]}, {@code Object[]}) by
 * routing all slotted attribute reads and writes directly into the owning {@link IGridColumnStorage}, and avoids
 * eagerly allocating a {@code GamaShape} / JTS {@code Polygon} / {@code GamaPoint} for rectangular grid cells by
 * computing geometric properties analytically from {@code (index % numCols, index / numCols)} and materializing the
 * cell's {@link IShape} lazily on demand.
 * </p>
 */
public final class SoaGridAgent extends MinimalAgent {

	/** Shared SoA column storage for this grid population (may be {@code null} when the species has no slotted vars). */
	private final IGridColumnStorage soa;

	/** Owning spatial matrix used for analytical cell geometry and lazy shape materialization. */
	private final GamaSpatialMatrix grid;

	/**
	 * Creates a grid cell agent backed by {@code soa}. On rectangular grids {@code geometry} is {@code null} and
	 * computed analytically until {@link #getGeometry(IScope)} is explicitly requested.
	 */
	public SoaGridAgent(final GridPopulation pop, final int index, final IShape geometry,
			final IGridColumnStorage soa, final GamaSpatialMatrix grid) {
		super(pop, index, geometry, false);
		this.soa = soa;
		this.grid = grid;
	}

	@Override
	public boolean hasStandardStep() { return true; }

	// -------------------------------------------------------------------------
	// SoA slotted attribute storage delegation
	// -------------------------------------------------------------------------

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

	// -------------------------------------------------------------------------
	// Analytical lazy cell geometry (materializes IShape only when needed)
	// -------------------------------------------------------------------------

	@Override
	public IShape getGeometry(final IScope scope) {
		IShape g = this.geometry;
		if (g == null) {
			synchronized (this) {
				g = this.geometry;
				if (g == null) {
					g = materializeGeometry(this, grid);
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
		return g != null ? g.getLocation() : analyticalCenter(grid, getIndex());
	}

	@Override
	public IPoint getLocation(final IScope scope) {
		final IShape g = this.geometry;
		return g != null ? g.getLocation() : analyticalCenter(grid, getIndex());
	}

	@Override
	public IPoint getCentroid() {
		final IShape g = this.geometry;
		return g != null ? g.getCentroid() : analyticalCenter(grid, getIndex());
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
		return g != null ? g.getEnvelope() : analyticalEnvelope(grid, getIndex());
	}

	@Override
	public boolean covers(final IShape other) {
		final IShape g = this.geometry;
		if (g != null) return g.covers(other);
		if (other != null && other.isPoint()) return analyticalContainsPoint(grid, getIndex(), other.getLocation());
		return getGeometry(null).covers(other);
	}

	@Override
	public boolean intersects(final IShape other) {
		final IShape g = this.geometry;
		if (g != null) return g.intersects(other);
		if (other != null && other.isPoint()) return analyticalContainsPoint(grid, getIndex(), other.getLocation());
		return getGeometry(null).intersects(other);
	}

	@Override
	public double euclidianDistanceTo(final IPoint p) {
		final IShape g = this.geometry;
		if (g != null) return g.euclidianDistanceTo(p);
		return analyticalDistanceToPoint(grid, getIndex(), p);
	}

	@Override
	public double euclidianDistanceTo(final IShape other) {
		final IShape g = this.geometry;
		if (g != null) return g.euclidianDistanceTo(other);
		if (other == null) return 0.0;
		if (other.isPoint()) return analyticalDistanceToPoint(grid, getIndex(), other.getLocation());
		final double d = analyticalDistanceToCell(grid, getIndex(), other);
		return d >= 0.0 ? d : getGeometry(null).euclidianDistanceTo(other);
	}

	// -------------------------------------------------------------------------
	// Shared analytical geometry helpers (also used by SoaGridGamlAgent)
	// -------------------------------------------------------------------------

	static IShape materializeGeometry(final IAgent agent, final GamaSpatialMatrix grid) {
		final IShape created = grid.createCellShape(agent.getIndex());
		created.setAgent(agent);
		return created;
	}

	static IPoint analyticalCenter(final GamaSpatialMatrix grid, final int index) {
		final int yy = index / grid.numCols;
		final int xx = index - yy * grid.numCols;
		return GamaPointFactory.create((xx + 0.5) * grid.cellWidth, (yy + 0.5) * grid.cellHeight);
	}

	static IEnvelope analyticalEnvelope(final GamaSpatialMatrix grid, final int index) {
		final int yy = index / grid.numCols;
		final int xx = index - yy * grid.numCols;
		final double minX = xx * grid.cellWidth;
		final double minY = yy * grid.cellHeight;
		return GamaEnvelopeFactory.of(minX, minX + grid.cellWidth, minY, minY + grid.cellHeight, 0.0, 0.0);
	}

	static boolean analyticalContainsPoint(final GamaSpatialMatrix grid, final int index, final IPoint p) {
		if (p == null) return false;
		final int yy = index / grid.numCols;
		final int xx = index - yy * grid.numCols;
		final double minX = xx * grid.cellWidth;
		final double minY = yy * grid.cellHeight;
		final double px = p.getX();
		final double py = p.getY();
		return px >= minX && px <= minX + grid.cellWidth && py >= minY && py <= minY + grid.cellHeight;
	}

	static double analyticalDistanceToPoint(final GamaSpatialMatrix grid, final int index, final IPoint p) {
		if (p == null) return 0.0;
		final int yy = index / grid.numCols;
		final int xx = index - yy * grid.numCols;
		final double minX = xx * grid.cellWidth;
		final double maxX = minX + grid.cellWidth;
		final double minY = yy * grid.cellHeight;
		final double maxY = minY + grid.cellHeight;
		final double px = p.getX();
		final double py = p.getY();
		final double dx = px < minX ? minX - px : px > maxX ? px - maxX : 0.0;
		final double dy = py < minY ? minY - py : py > maxY ? py - maxY : 0.0;
		return dx == 0.0 ? dy : dy == 0.0 ? dx : Math.sqrt(dx * dx + dy * dy);
	}

	/** Analytical AABB-to-AABB distance when {@code other} is an unmaterialized cell of the same rectangular grid. */
	static double analyticalDistanceToCell(final GamaSpatialMatrix grid, final int index, final IShape other) {
		final int otherIdx;
		if (other instanceof SoaGridAgent sa && sa.grid == grid && sa.geometry == null) {
			otherIdx = sa.getIndex();
		} else if (other instanceof SoaGridGamlAgent sg && sg.grid == grid && sg.hasLazyGeometry()) {
			otherIdx = sg.getIndex();
		} else {
			return -1.0;
		}
		final int y1 = index / grid.numCols;
		final int x1 = index - y1 * grid.numCols;
		final int y2 = otherIdx / grid.numCols;
		final int x2 = otherIdx - y2 * grid.numCols;
		final int gx = Math.abs(x1 - x2) - 1;
		final int gy = Math.abs(y1 - y2) - 1;
		final double dx = gx > 0 ? gx * grid.cellWidth : 0.0;
		final double dy = gy > 0 ? gy * grid.cellHeight : 0.0;
		return dx == 0.0 ? dy : dy == 0.0 ? dx : Math.sqrt(dx * dx + dy * dy);
	}

}
