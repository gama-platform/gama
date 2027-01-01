/*******************************************************************************************************
 *
 * SceneMailbox.java, in gama.ui.display.opengl4, is part of the source code of the GAMA modeling and simulation
 * platform (v.2025-03).
 *
 * (c) 2007-2026 UMI 209 UMMISCO IRD/SU & Partners (IRIT, MIAT, ESPACE-DEV, CTU)
 *
 * Visit https://github.com/gama-platform/gama for license information and contacts.
 *
 ********************************************************************************************************/
package gama.ui.display.opengl4.protocol;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;

/**
 * Thread-safe coalescing single-slot mailbox transferring {@link SceneDelta} updates from the producer to the GPU
 * consumer without dropping static packets, trace slices, asset lifecycle operations, or synchronization callbacks.
 */
public final class SceneMailbox {

	private volatile SceneDelta pending;
	private volatile Runnable onPublishListener;

	/** Registers a lightweight non-blocking callback invoked whenever a new {@link SceneDelta} is published. */
	public void setOnPublishListener(final Runnable listener) { this.onPublishListener = listener; }

	/**
	 * Lock-free check indicating whether an unconsumed {@link SceneDelta} is currently waiting for the GPU consumer.
	 * Used by the producer for non-synchronized backpressure so fast-stepping simulations skip redundant encoding.
	 */
	public boolean hasPending() { return pending != null; }

	/**
	 * Lock-free check indicating whether the pending {@link SceneDelta} carries a synchronous {@code onRenderedCallback}
	 * (such as synchronized stepping or forced flush) that should bypass non-capped adaptive frame pacing.
	 */
	public boolean hasSynchronizedPending() {
		final SceneDelta current = pending;
		return current != null && current.onRenderedCallback() != null;
	}

	/**
	 * Publishes an incoming {@link SceneDelta}. If a previously published delta has not yet been polled by the consumer,
	 * the two deltas are coalesced while preserving static layer packets, trace slice appends, asset uploads/releases,
	 * deleted layer IDs, and invoking any superseded {@code onRenderedCallback}.
	 *
	 * @param incoming
	 *            the new scene delta (must not be {@code null})
	 */
	public void publish(final SceneDelta incoming) {
		Objects.requireNonNull(incoming, "incoming SceneDelta must not be null");
		synchronized (this) {
			final SceneDelta prev = this.pending;
			if (prev == null) {
				this.pending = incoming;
			} else if (incoming.clearAllLayers()) {
				this.pending = incoming;
				releasePackets(prev.changedPackets());
				fireSupersededCallback(prev.onRenderedCallback(), incoming.onRenderedCallback());
			} else {
				final int[] mergedDeleted = mergeDeletedLayerIds(prev.deletedLayerIds(), incoming.deletedLayerIds());
				final AssetUpload[] mergedAssets = mergeAssets(prev.assets(), incoming.assets());
				final LayerPacket[] mergedPackets = mergePackets(prev.changedPackets(), incoming.changedPackets(),
						incoming.deletedLayerIds());

				// Preserve prev.clearAllLayers() so a reset followed by an incremental delta still clears stale GPU layers.
				this.pending = new SceneDelta(incoming.sequence(), prev.clearAllLayers(), mergedDeleted,
						incoming.frame(), incoming.layers(), mergedPackets, mergedAssets,
						incoming.onRenderedCallback());

				fireSupersededCallback(prev.onRenderedCallback(), incoming.onRenderedCallback());
			}
		}
		// Wake on-demand animator outside the mailbox monitor so consumer polling cannot contend with wakeup.
		final Runnable listener = onPublishListener;
		if (listener != null) {
			listener.run();
		}
	}

	/**
	 * Polls and clears the current pending {@link SceneDelta}, or returns {@code null} if the mailbox is empty.
	 *
	 * @return the pending delta, or {@code null}
	 */
	public synchronized SceneDelta poll() {
		final SceneDelta current = this.pending;
		this.pending = null;
		return current;
	}

	/**
	 * Clears any pending {@link SceneDelta}, releasing all held {@link LayerPacket}s and firing its
	 * {@code onRenderedCallback} if present so waiting synchronizers never deadlock.
	 */
	public synchronized void clear() {
		final SceneDelta old = this.pending;
		this.pending = null;
		if (old == null) return;
		releasePackets(old.changedPackets());
		if (old.onRenderedCallback() != null) {
			old.onRenderedCallback().run();
		}
	}

	private static int[] mergeDeletedLayerIds(final int[] prevDeleted, final int[] incomingDeleted) {
		if ((prevDeleted == null || prevDeleted.length == 0)
				&& (incomingDeleted == null || incomingDeleted.length == 0)) {
			return new int[0];
		}
		final Set<Integer> ordered = new LinkedHashSet<>();
		if (prevDeleted != null) {
			for (final int id : prevDeleted) {
				ordered.add(id);
			}
		}
		if (incomingDeleted != null) {
			for (final int id : incomingDeleted) {
				ordered.add(id);
			}
		}
		final int[] result = new int[ordered.size()];
		int i = 0;
		for (final int id : ordered) {
			result[i++] = id;
		}
		return result;
	}

	private static AssetUpload[] mergeAssets(final AssetUpload[] prevAssets, final AssetUpload[] incomingAssets) {
		if ((prevAssets == null || prevAssets.length == 0)
				&& (incomingAssets == null || incomingAssets.length == 0)) {
			return new AssetUpload[0];
		}
		final Map<Integer, AssetUpload> byId = new LinkedHashMap<>();
		if (prevAssets != null) {
			for (final AssetUpload asset : prevAssets) {
				if (asset != null) {
					byId.put(asset.assetId(), asset);
				}
			}
		}
		if (incomingAssets != null) {
			for (final AssetUpload asset : incomingAssets) {
				if (asset != null) {
					// Remove first so incoming overrides move after surviving pending assets, keeping release/upload order clean.
					byId.remove(asset.assetId());
					byId.put(asset.assetId(), asset);
				}
			}
		}
		return byId.values().toArray(AssetUpload[]::new);
	}

	private static LayerPacket[] mergePackets(final LayerPacket[] prevPackets, final LayerPacket[] incomingPackets,
			final int[] incomingDeleted) {
		final Set<Integer> deletedSet;
		if (incomingDeleted != null && incomingDeleted.length > 0) {
			deletedSet = new HashSet<>(incomingDeleted.length * 2);
			for (final int id : incomingDeleted) {
				deletedSet.add(id);
			}
		} else {
			deletedSet = Set.of();
		}

		final Map<Integer, List<LayerPacket>> byLayer = new LinkedHashMap<>();
		if (prevPackets != null) {
			for (final LayerPacket pkt : prevPackets) {
				if (pkt == null) continue;
				if (deletedSet.contains(pkt.layerId())) {
					pkt.release();
					continue;
				}
				byLayer.computeIfAbsent(pkt.layerId(), _ -> new ArrayList<>(2)).add(pkt);
			}
		}

		if (incomingPackets != null) {
			for (final LayerPacket pkt : incomingPackets) {
				if (pkt == null) continue;
				final List<LayerPacket> list = byLayer.computeIfAbsent(pkt.layerId(), _ -> new ArrayList<>(2));
				if (!pkt.appendTrace() && !list.isEmpty()) {
					for (final LayerPacket obsolete : list) {
						if (obsolete != pkt) {
							obsolete.release();
						}
					}
					list.clear();
				}
				list.add(pkt);
			}
		}

		if (byLayer.isEmpty()) return new LayerPacket[0];
		int total = 0;
		for (final List<LayerPacket> list : byLayer.values()) {
			total += list.size();
		}
		final LayerPacket[] merged = new LayerPacket[total];
		int idx = 0;
		for (final List<LayerPacket> list : byLayer.values()) {
			for (final LayerPacket pkt : list) {
				merged[idx++] = pkt;
			}
		}
		return merged;
	}

	private static void releasePackets(final LayerPacket[] packets) {
		if (packets == null) return;
		for (final LayerPacket pkt : packets) {
			if (pkt != null) {
				pkt.release();
			}
		}
	}

	private static void fireSupersededCallback(final Runnable prevCallback, final Runnable incomingCallback) {
		if (prevCallback != null && prevCallback != incomingCallback) {
			prevCallback.run();
		}
	}
}
