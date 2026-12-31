/*******************************************************************************************************
 *
 * LayerBuilderPool.java, in gama.ui.display.opengl4, is part of the source code of the GAMA modeling and simulation
 * platform (v.2025-03).
 *
 * (c) 2007-2026 UMI 209 UMMISCO IRD/SU & Partners (IRIT, MIAT, ESPACE-DEV, CTU)
 *
 * Visit https://github.com/gama-platform/gama for license information and contacts.
 *
 ********************************************************************************************************/
package gama.ui.display.opengl4.producer;

import java.util.ArrayDeque;
import java.util.concurrent.ConcurrentHashMap;

/**
 * Bounded per-layer pool of reusable {@link LayerBuilder} instances (at most {@value #MAX_PER_LAYER} idle builders per
 * layer) so steady-state frames incur zero staging-buffer allocation churn.
 */
public final class LayerBuilderPool {

	/** Maximum number of idle builders retained per layer ID. */
	public static final int MAX_PER_LAYER = 3;

	private final ConcurrentHashMap<Integer, ArrayDeque<LayerBuilder>> pools = new ConcurrentHashMap<>();

	/** Acquires a reset {@link LayerBuilder} for {@code layerId}, allocating one only if the pool is empty. */
	public LayerBuilder acquire(final int layerId) {
		final ArrayDeque<LayerBuilder> queue = pools.get(layerId);
		if (queue != null) {
			final LayerBuilder reused;
			synchronized (queue) {
				reused = queue.pollFirst();
			}
			if (reused != null) {
				reused.reset();
				return reused;
			}
		}
		return new LayerBuilder();
	}

	/** Resets {@code builder} and returns it to {@code layerId}'s pool if under {@value #MAX_PER_LAYER}. */
	public void release(final int layerId, final LayerBuilder builder) {
		if (builder == null) return;
		builder.reset();
		final ArrayDeque<LayerBuilder> queue = pools.computeIfAbsent(layerId, _ -> new ArrayDeque<>(MAX_PER_LAYER));
		synchronized (queue) {
			if (queue.size() < MAX_PER_LAYER) {
				queue.offerLast(builder);
			}
		}
	}

	/** Drops all pooled builders for a deleted layer ID. */
	public void removeLayer(final int layerId) {
		pools.remove(layerId);
	}

	/** Clears all pooled builders across all layers. */
	public void clear() {
		pools.clear();
	}
}
