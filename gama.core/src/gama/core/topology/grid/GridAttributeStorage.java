/*******************************************************************************************************
 *
 * GridAttributeStorage.java, in gama.core, is part of the source code of the GAMA modeling and simulation platform
 * (v.2025-03).
 *
 * (c) 2007-2026 UMI 209 UMMISCO IRD/SU & Partners (IRIT, MIAT, ESPACE-DEV, CTU)
 *
 * Visit https://github.com/gama-platform/gama for license information and contacts.
 *
 ********************************************************************************************************/
package gama.core.topology.grid;

import java.util.Arrays;

import gama.api.kernel.object.AttributeLayout;
import gama.api.kernel.topology.IGridColumnStorage;

/**
 * Concrete Structure-of-Arrays (SoA) attribute column store for a {@link GridPopulation}.
 *
 * <p>
 * Stores every slotted attribute of a grid species in a dedicated contiguous array ({@code int[N]}, {@code double[N]},
 * {@code boolean[N]}, {@code Object[N]}) indexed by cell index {@code 0 .. size - 1}, alongside per-cell initialization
 * bitmasks and a column-wide {@link #fullyInitializedMask} summary for zero-overhead fast paths.
 * </p>
 */
public final class GridAttributeStorage implements IGridColumnStorage {

	private final int size;
	private final AttributeLayout layout;
	private final int[][] intCols;
	private final double[][] doubleCols;
	private final boolean[][] boolCols;
	private final Object[][] objCols;
	private final long[] initMask0;
	private final long[][] extraInitMasks;

	/** Bitmask of slots 0..63 proven initialized on every cell (0..size-1). */
	private volatile long fullyInitializedMask;
	/** Summary flags for slots >= 64 (lazily allocated only when layout.totalCount() > 64). */
	private final boolean[] extraFullyInitialized;
	/** Set to true if any cell agent in this grid is disposed (allows SoA loops to skip per-cell dead checks). */
	private volatile boolean deadCells;

	/**
	 * Allocates contiguous SoA columns for {@code size} grid cells following {@code layout}.
	 */
	public GridAttributeStorage(final int size, final AttributeLayout layout) {
		this.size = size;
		this.layout = layout;
		final int ic = layout.intCount();
		final int dc = layout.doubleCount();
		final int bc = layout.boolCount();
		final int oc = layout.objCount();
		this.intCols = ic > 0 ? new int[ic][] : null;
		for (int i = 0; i < ic; i++) { this.intCols[i] = new int[size]; }
		this.doubleCols = dc > 0 ? new double[dc][] : null;
		for (int i = 0; i < dc; i++) { this.doubleCols[i] = new double[size]; }
		this.boolCols = bc > 0 ? new boolean[bc][] : null;
		for (int i = 0; i < bc; i++) { this.boolCols[i] = new boolean[size]; }
		this.objCols = oc > 0 ? new Object[oc][] : null;
		for (int i = 0; i < oc; i++) { this.objCols[i] = new Object[size]; }
		this.initMask0 = new long[size];
		final int total = layout.totalCount();
		if (total > 64) {
			final int extraWords = (total - 1) >>> 6;
			this.extraInitMasks = new long[extraWords][];
			for (int w = 0; w < extraWords; w++) { this.extraInitMasks[w] = new long[size]; }
			this.extraFullyInitialized = new boolean[total - 64];
		} else {
			this.extraInitMasks = null;
			this.extraFullyInitialized = null;
		}
	}

	@Override
	public int size() { return size; }

	@Override
	public AttributeLayout getLayout() { return layout; }

	@Override
	public int[] intCol(final int typedIndex) { return intCols[typedIndex]; }

	@Override
	public double[] doubleCol(final int typedIndex) { return doubleCols[typedIndex]; }

	@Override
	public boolean[] boolCol(final int typedIndex) { return boolCols[typedIndex]; }

	@Override
	public Object[] objCol(final int typedIndex) { return objCols[typedIndex]; }

	@Override
	public long[] initMask0() { return initMask0; }

	@Override
	public long fullyInitializedMask() { return fullyInitializedMask; }

	@Override
	public boolean isColumnInitialized(final int bitIndex) {
		if (bitIndex < 0) return false;
		if (bitIndex < 64) return (fullyInitializedMask & (1L << bitIndex)) != 0L;
		final int extra = bitIndex - 64;
		return extraFullyInitialized != null && extra < extraFullyInitialized.length && extraFullyInitialized[extra];
	}

	@Override
	public void markColumnInitialized(final int bitIndex) {
		if (bitIndex < 0) return;
		if (bitIndex < 64) {
			final long bit = 1L << bitIndex;
			if ((fullyInitializedMask & bit) == 0L) {
				final long[] m0 = initMask0;
				for (int i = 0; i < size; i++) { m0[i] |= bit; }
				fullyInitializedMask |= bit;
			}
		} else if (extraInitMasks != null) {
			final int extra = bitIndex - 64;
			if (extra < extraFullyInitialized.length && !extraFullyInitialized[extra]) {
				final long[] mw = extraInitMasks[(bitIndex >>> 6) - 1];
				final long bit = 1L << (bitIndex & 63);
				for (int i = 0; i < size; i++) { mw[i] |= bit; }
				extraFullyInitialized[extra] = true;
			}
		}
	}

	@Override
	public void refreshFullyInitializedMask() {
		if (size == 0) {
			fullyInitializedMask = 0L;
			if (extraFullyInitialized != null) { Arrays.fill(extraFullyInitialized, false); }
			return;
		}
		long all0 = ~0L;
		final long[] m0 = initMask0;
		for (int i = 0; i < size; i++) {
			all0 &= m0[i];
			if (all0 == 0L) { break; }
		}
		fullyInitializedMask = all0;
		if (extraInitMasks != null) {
			final int total = layout.totalCount();
			for (int w = 0; w < extraInitMasks.length; w++) {
				long allW = ~0L;
				final long[] mw = extraInitMasks[w];
				for (int i = 0; i < size; i++) {
					allW &= mw[i];
					if (allW == 0L) { break; }
				}
				final int baseBit = (w + 1) << 6;
				final int endBit = Math.min(total, baseBit + 64);
				for (int b = baseBit; b < endBit; b++) {
					extraFullyInitialized[b - 64] = (allW & (1L << (b & 63))) != 0L;
				}
			}
		}
	}

	@Override
	public boolean isSlotInitialized(final int cellIndex, final int bitIndex) {
		if (bitIndex < 64) return (initMask0[cellIndex] & (1L << bitIndex)) != 0L;
		return extraInitMasks != null
				&& (extraInitMasks[(bitIndex >>> 6) - 1][cellIndex] & (1L << (bitIndex & 63))) != 0L;
	}

	@Override
	public boolean hasAnyInitializedSlot(final int cellIndex) {
		if (initMask0[cellIndex] != 0L) return true;
		if (extraInitMasks != null) {
			for (final long[] mw : extraInitMasks) { if (mw[cellIndex] != 0L) return true; }
		}
		return false;
	}

	@Override
	public void markSlotInitialized(final int cellIndex, final int bitIndex) {
		if (bitIndex < 64) {
			final long bit = 1L << bitIndex;
			if ((initMask0[cellIndex] & bit) == 0L) { initMask0[cellIndex] |= bit; }
		} else {
			final long[] mw = extraInitMasks[(bitIndex >>> 6) - 1];
			final long bit = 1L << (bitIndex & 63);
			if ((mw[cellIndex] & bit) == 0L) { mw[cellIndex] |= bit; }
		}
	}

	@Override
	public void clearSlotBit(final int cellIndex, final int bitIndex) {
		if (bitIndex < 64) {
			final long bit = 1L << bitIndex;
			initMask0[cellIndex] &= ~bit;
			if ((fullyInitializedMask & bit) != 0L) { fullyInitializedMask &= ~bit; }
		} else if (extraInitMasks != null) {
			extraInitMasks[(bitIndex >>> 6) - 1][cellIndex] &= ~(1L << (bitIndex & 63));
			final int extra = bitIndex - 64;
			if (extra < extraFullyInitialized.length) { extraFullyInitialized[extra] = false; }
		}
	}

	@Override
	public void clearSlot(final int cellIndex, final AttributeLayout.Slot slot) {
		clearSlotBit(cellIndex, slot.bitIndex());
		if (slot.kind() == AttributeLayout.SLOT_OBJECT && objCols != null) {
			objCols[slot.typedIndex()][cellIndex] = null;
		}
	}

	@Override
	public void clearCell(final int cellIndex) {
		deadCells = true;
		if (cellIndex < 0 || cellIndex >= size) return;
		if (initMask0[cellIndex] != 0L) {
			initMask0[cellIndex] = 0L;
			fullyInitializedMask = 0L;
		}
		if (extraInitMasks != null) {
			for (final long[] mw : extraInitMasks) { mw[cellIndex] = 0L; }
			Arrays.fill(extraFullyInitialized, false);
		}
		if (objCols != null) {
			for (final Object[] col : objCols) { col[cellIndex] = null; }
		}
	}

	@Override
	public void clearAll() {
		deadCells = true;
		Arrays.fill(initMask0, 0L);
		fullyInitializedMask = 0L;
		if (extraInitMasks != null) {
			for (final long[] mw : extraInitMasks) { Arrays.fill(mw, 0L); }
			Arrays.fill(extraFullyInitialized, false);
		}
		if (objCols != null) {
			for (final Object[] col : objCols) { Arrays.fill(col, null); }
		}
	}

	@Override
	public boolean hasDeadCells() { return deadCells; }

	@Override
	public void markCellDead() { deadCells = true; }

	@Override
	public int getInt(final int cellIndex, final int typedIndex) {
		return intCols[typedIndex][cellIndex];
	}

	@Override
	public void setInt(final int cellIndex, final int typedIndex, final int bitIndex, final int value) {
		intCols[typedIndex][cellIndex] = value;
		markSlotInitialized(cellIndex, bitIndex);
	}

	@Override
	public double getDouble(final int cellIndex, final int typedIndex) {
		return doubleCols[typedIndex][cellIndex];
	}

	@Override
	public void setDouble(final int cellIndex, final int typedIndex, final int bitIndex, final double value) {
		doubleCols[typedIndex][cellIndex] = value;
		markSlotInitialized(cellIndex, bitIndex);
	}

	@Override
	public boolean getBool(final int cellIndex, final int typedIndex) {
		return boolCols[typedIndex][cellIndex];
	}

	@Override
	public void setBool(final int cellIndex, final int typedIndex, final int bitIndex, final boolean value) {
		boolCols[typedIndex][cellIndex] = value;
		markSlotInitialized(cellIndex, bitIndex);
	}

	@Override
	public Object getObj(final int cellIndex, final int typedIndex) {
		return objCols[typedIndex][cellIndex];
	}

	@Override
	public void setObj(final int cellIndex, final int typedIndex, final int bitIndex, final Object value) {
		objCols[typedIndex][cellIndex] = value;
		markSlotInitialized(cellIndex, bitIndex);
	}

}
