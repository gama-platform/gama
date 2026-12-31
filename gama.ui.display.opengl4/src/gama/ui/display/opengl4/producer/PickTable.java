/*******************************************************************************************************
 *
 * PickTable.java, in gama.ui.display.opengl4, is part of the source code of the GAMA modeling and simulation
 * platform (v.2025-03).
 *
 * (c) 2007-2026 UMI 209 UMMISCO IRD/SU & Partners (IRIT, MIAT, ESPACE-DEV, CTU)
 *
 * Visit https://github.com/gama-platform/gama for license information and contacts.
 *
 ********************************************************************************************************/
package gama.ui.display.opengl4.producer;

import java.util.Arrays;

import gama.api.kernel.agent.IAgent;
import gama.api.ui.layers.IDrawingAttributes;
import gama.ui.display.opengl4.gpu.VertexLayouts;

/**
 * Compact per-layer table mapping 1-based local pick IDs ({@code 0} = non-pickable) to {@link IAgent} instances or
 * grid/mesh species names without allocating wrapper objects per registered agent.
 */
public final class PickTable {

	private static final int INITIAL_CAPACITY = 64;

	/**
	 * Resolved picking target for a layer-local pick ID.
	 *
	 * @param agent
	 *            picked agent, or {@code null} when a grid/mesh species was picked
	 * @param speciesName
	 *            picked grid/mesh species name, or {@code null} when an agent was picked
	 * @param isGrid
	 *            {@code true} when {@code speciesName} identifies a grid/mesh species target
	 */
	public record PickTarget(IAgent agent, String speciesName, boolean isGrid) {
	}

	/**
	 * Immutable snapshot of a {@link PickTable} published alongside a {@code LayerPacket} so the mutable builder table
	 * can be cleared and reused immediately on subsequent frames.
	 */
	public static final class Snapshot {

		/** Shared empty snapshot for layers with no pickable entries. */
		public static final Snapshot EMPTY = new Snapshot(new Object[0], new boolean[0], 0);

		private final Object[] targets;
		private final boolean[] isGrid;
		private final int size;

		private Snapshot(final Object[] targets, final boolean[] isGrid, final int size) {
			this.targets = targets;
			this.isGrid = isGrid;
			this.size = size;
		}

		/** Returns the number of registered pick targets in this snapshot. */
		public int size() { return size; }

		/** Resolves a 1-based {@code localPickId}, returning {@code null} for {@code 0} or out-of-range IDs. */
		public PickTarget resolve(final int localPickId) {
			if (localPickId <= 0 || localPickId > size) return null;
			final int index = localPickId - 1;
			final Object target = targets[index];
			if (target instanceof IAgent agent) return new PickTarget(agent, null, false);
			if (target instanceof String speciesName) return new PickTarget(null, speciesName, isGrid[index]);
			return null;
		}
	}

	private Object[] targets = new Object[INITIAL_CAPACITY];
	private boolean[] isGrid = new boolean[INITIAL_CAPACITY];
	private int size;

	/**
	 * Registers {@code attributes} and returns its 1-based 24-bit local pick ID, or {@code 0} if {@code attributes} is
	 * {@code null}, carries neither an agent nor a species name, or exceeds the 24-bit pick ID limit
	 * ({@code 0x00FFFFFF}).
	 */
	public int register(final IDrawingAttributes attributes) {
		if (attributes == null) return 0;
		final IAgent agent = attributes.getAgentIdentifier();
		if (agent != null) return append(agent, false);
		final String speciesName = attributes.getSpeciesName();
		if (speciesName != null && !speciesName.isEmpty()) return append(speciesName, true);
		return 0;
	}

	/** Resolves a 1-based {@code localPickId}, returning {@code null} for {@code 0} or out-of-range IDs. */
	public PickTarget resolve(final int localPickId) {
		if (localPickId <= 0 || localPickId > size) return null;
		final int index = localPickId - 1;
		final Object target = targets[index];
		if (target instanceof IAgent agent) return new PickTarget(agent, null, false);
		if (target instanceof String speciesName) return new PickTarget(null, speciesName, isGrid[index]);
		return null;
	}

	/** Returns the number of registered entries. */
	public int size() { return size; }

	/** Returns whether no pick targets are registered. */
	public boolean isEmpty() { return size == 0; }

	/** Creates an immutable snapshot of the current table contents. */
	public Snapshot snapshot() {
		if (size == 0) return Snapshot.EMPTY;
		return new Snapshot(Arrays.copyOf(targets, size), Arrays.copyOf(isGrid, size), size);
	}

	/** Clears all entries and nulls out retained agent references while preserving backing array capacity. */
	public void clear() {
		if (size > 0) {
			Arrays.fill(targets, 0, size, null);
			size = 0;
		}
	}

	private int append(final Object target, final boolean grid) {
		// Reserve 0 for non-pickable objects and avoid aliasing past the 24-bit pick ID field width.
		if (size >= VertexLayouts.PICK_ID_MASK) return 0;
		if (size == targets.length) {
			final int newCap = Math.min(VertexLayouts.PICK_ID_MASK, targets.length * 2);
			targets = Arrays.copyOf(targets, newCap);
			isGrid = Arrays.copyOf(isGrid, newCap);
		}
		targets[size] = target;
		isGrid[size] = grid;
		return ++size;
	}
}
