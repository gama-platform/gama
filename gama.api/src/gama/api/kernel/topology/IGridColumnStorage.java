/*******************************************************************************************************
 *
 * IGridColumnStorage.java, in gama.api, is part of the source code of the GAMA modeling and simulation platform
 * (v.2025-03).
 *
 * (c) 2007-2026 UMI 209 UMMISCO IRD/SU & Partners (IRIT, MIAT, ESPACE-DEV, CTU)
 *
 * Visit https://github.com/gama-platform/gama for license information and contacts.
 *
 ********************************************************************************************************/
package gama.api.kernel.topology;

import gama.api.kernel.object.AttributeLayout;

/**
 * Structure-of-Arrays (SoA) column store backing the slotted attributes of a grid population.
 *
 * <p>
 * Each declared slotted attribute of the grid species occupies one contiguous primitive or reference array indexed by
 * cell index ({@code 0 .. size() - 1}), eliminating per-cell slot arrays and pointer chasing during diffusion,
 * bytecode-compiled stepping, and SIMD vector updates while remaining completely transparent to GAML models.
 * </p>
 */
public interface IGridColumnStorage {

	/** Number of cells (length of every backing column array). */
	int size();

	/** Attribute layout describing the typed column indices and initialization bit indices. */
	AttributeLayout getLayout();

	/** Returns the contiguous {@code int[]} column for {@code typedIndex}. */
	int[] intCol(int typedIndex);

	/** Returns the contiguous {@code double[]} column for {@code typedIndex}. */
	double[] doubleCol(int typedIndex);

	/** Returns the contiguous {@code boolean[]} column for {@code typedIndex}. */
	boolean[] boolCol(int typedIndex);

	/** Returns the contiguous {@code Object[]} column for {@code typedIndex}. */
	Object[] objCol(int typedIndex);

	/** Returns the primary 64-bit initialization bitmask array (one {@code long} per cell). */
	long[] initMask0();

	/**
	 * Bitmask of slots {@code 0..63} proven initialized across every living cell in the grid, enabling compiled loops
	 * and diffusion kernels to hoist initialization checks outside the cell loop.
	 */
	long fullyInitializedMask();

	/** Returns {@code true} if slot {@code bitIndex} is known to be initialized across every cell. */
	boolean isColumnInitialized(int bitIndex);

	/** Records that every cell in {@code [0 .. size() - 1]} has initialized slot {@code bitIndex}. */
	void markColumnInitialized(int bitIndex);

	/** Scans the per-cell bitmasks and refreshes {@link #fullyInitializedMask()} (called after grid init). */
	void refreshFullyInitializedMask();

	/** Returns {@code true} when cell {@code cellIndex} has initialized slot {@code bitIndex}. */
	boolean isSlotInitialized(int cellIndex, int bitIndex);

	/** Returns {@code true} when cell {@code cellIndex} has any initialized slot. */
	boolean hasAnyInitializedSlot(int cellIndex);

	/** Marks slot {@code bitIndex} as initialized for cell {@code cellIndex}. */
	void markSlotInitialized(int cellIndex, int bitIndex);

	/** Clears the initialization bit of slot {@code bitIndex} for cell {@code cellIndex}. */
	void clearSlotBit(int cellIndex, int bitIndex);

	/** Clears a slot's initialization bit (and nulls object references) for cell {@code cellIndex}. */
	void clearSlot(int cellIndex, AttributeLayout.Slot slot);

	/** Clears all initialized slots and object references of cell {@code cellIndex} (called on agent disposal). */
	void clearCell(int cellIndex);

	/** Releases all object references and clears initialization state across the entire grid. */
	void clearAll();

	/** Returns {@code true} if any cell in this grid has been disposed (killed via {@code die}). */
	boolean hasDeadCells();

	/** Records that at least one cell in this grid has been disposed. */
	void markCellDead();

	/** Reads an {@code int} slot for {@code cellIndex}. */
	int getInt(int cellIndex, int typedIndex);

	/** Writes an {@code int} slot for {@code cellIndex} and marks {@code bitIndex} initialized. */
	void setInt(int cellIndex, int typedIndex, int bitIndex, int value);

	/** Reads a {@code double} slot for {@code cellIndex}. */
	double getDouble(int cellIndex, int typedIndex);

	/** Writes a {@code double} slot for {@code cellIndex} and marks {@code bitIndex} initialized. */
	void setDouble(int cellIndex, int typedIndex, int bitIndex, double value);

	/** Reads a {@code boolean} slot for {@code cellIndex}. */
	boolean getBool(int cellIndex, int typedIndex);

	/** Writes a {@code boolean} slot for {@code cellIndex} and marks {@code bitIndex} initialized. */
	void setBool(int cellIndex, int typedIndex, int bitIndex, boolean value);

	/** Reads an {@code Object} slot for {@code cellIndex}. */
	Object getObj(int cellIndex, int typedIndex);

	/** Writes an {@code Object} slot for {@code cellIndex} and marks {@code bitIndex} initialized. */
	void setObj(int cellIndex, int typedIndex, int bitIndex, Object value);

}
