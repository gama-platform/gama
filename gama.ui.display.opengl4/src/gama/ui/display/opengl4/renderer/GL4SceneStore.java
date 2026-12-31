/*******************************************************************************************************
 *
 * GL4SceneStore.java, in gama.ui.display.opengl4, is part of the source code of the GAMA modeling and simulation
 * platform (v.2025-03).
 *
 * (c) 2007-2026 UMI 209 UMMISCO IRD/SU & Partners (IRIT, MIAT, ESPACE-DEV, CTU)
 *
 * Visit https://github.com/gama-platform/gama for license information and contacts.
 *
 ********************************************************************************************************/
package gama.ui.display.opengl4.renderer;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

import com.jogamp.opengl.GL4;

import gama.ui.display.opengl4.gpu.GL4Diagnostics;
import gama.ui.display.opengl4.gpu.GPUMemoryArena;
import gama.ui.display.opengl4.gpu.MeshLibrary;
import gama.ui.display.opengl4.gpu.StreamingRingBuffer;
import gama.ui.display.opengl4.gpu.TextureAtlasManager;
import gama.ui.display.opengl4.protocol.AssetUpload;
import gama.ui.display.opengl4.protocol.FrameDescriptor;
import gama.ui.display.opengl4.protocol.LayerDescriptor;
import gama.ui.display.opengl4.protocol.LayerPacket;
import gama.ui.display.opengl4.protocol.SceneDelta;

/**
 * Pure-GPU scene cache consuming immutable {@link SceneDelta} updates on the GL thread with zero simulation, agent,
 * layer, JTS, AWT, or SWT dependencies.
 *
 * <p>
 * Strictly enforces the Task 6 asset ordering contract: {@link AssetUpload.MeshAsset} and
 * {@link AssetUpload.TextureAsset} uploads run <em>before</em> {@code changedPackets}, and
 * {@link AssetUpload.ReleaseAsset} releases run <em>after</em> {@code changedPackets}, so replaced packets never
 * observe deleted GPU asset IDs.
 * </p>
 */
public final class GL4SceneStore {

	private static final Comparator<GPULayer> BY_ORDER =
			Comparator.comparingInt((final GPULayer layer) -> layer.getDescriptor().order());

	private final GL4Diagnostics diagnostics;
	private final Map<Integer, GPULayer> layersById = new HashMap<>();
	private final List<GPULayer> visibleWorldLayers = new ArrayList<>();
	private final List<GPULayer> visibleScreenLayers = new ArrayList<>();

	private FrameDescriptor currentFrame;
	private boolean hasScene;

	/** Creates a scene store without an attached diagnostics collector. */
	public GL4SceneStore() {
		this(null);
	}

	/** Creates a scene store reporting resident mesh/texture counts to {@code diagnostics}. */
	public GL4SceneStore(final GL4Diagnostics diagnostics) {
		this.diagnostics = diagnostics;
	}

	/**
	 * Applies {@code delta} to the resident GPU scene state. Always releases every {@link LayerPacket} in
	 * {@code delta.changedPackets()} so pooled producer buffers return promptly even if an upload fails.
	 */
	public void apply(final GL4 gl, final SceneDelta delta, final GPUMemoryArena arena,
			final StreamingRingBuffer ring, final MeshLibrary meshes, final TextureAtlasManager textures) {
		if (delta == null) return;

		final LayerPacket[] changedPackets = delta.changedPackets();
		try {
			// 1. Clear all cached layers and resident assets if requested (e.g. reload).
			if (delta.clearAllLayers()) {
				clearLayers(gl, arena);
				if (meshes != null) {
					meshes.releaseAllAssets();
				}
				if (textures != null) {
					textures.releaseAllAssets(gl);
				}
			}

			// 2. Delete removed layers and free all of their arena slices and owned VBOs.
			final int[] deletedIds = delta.deletedLayerIds();
			if (deletedIds != null) {
				for (final int id : deletedIds) {
					final GPULayer removed = layersById.remove(id);
					if (removed != null) {
						removed.dispose(gl, arena);
					}
				}
			}

			// 3. Upload mesh/texture assets BEFORE applying packets so new packets see live GPU handles.
			final AssetUpload[] assets = delta.assets();
			if (assets != null) {
				for (final AssetUpload asset : assets) {
					if (asset instanceof AssetUpload.MeshAsset ma && meshes != null) {
						meshes.uploadAsset(gl, ma);
					} else if (asset instanceof AssetUpload.TextureAsset ta && textures != null) {
						textures.uploadAsset(gl, ta);
					}
				}
			}

			// 4. Update global frame state.
			if (delta.frame() != null) {
				currentFrame = delta.frame();
				hasScene = true;
			}

			// 5. Update every LayerDescriptor in O(1) without touching GPU buffers when geometry is unchanged.
			final LayerDescriptor[] descriptors = delta.layers();
			if (descriptors != null) {
				for (final LayerDescriptor desc : descriptors) {
					if (desc == null) continue;
					final GPULayer existing = layersById.get(desc.layerId());
					if (existing == null) {
						layersById.put(desc.layerId(), new GPULayer(desc));
					} else {
						existing.setDescriptor(gl, arena, desc);
					}
				}
			}

			// 6. Upload changed layer packets (always released in the outer finally block).
			if (changedPackets != null) {
				for (final LayerPacket packet : changedPackets) {
					if (packet == null) continue;
					final GPULayer layer = layersById.get(packet.layerId());
					if (layer != null) {
						layer.replaceOrAppend(gl, arena, ring, packet, layer.getDescriptor().isStatic());
					}
				}
			}

			// 7. Release retired assets AFTER packets no longer reference their IDs.
			if (assets != null) {
				for (final AssetUpload asset : assets) {
					if (asset instanceof AssetUpload.ReleaseAsset ra) {
						if (meshes != null) {
							meshes.releaseAsset(ra.assetId());
						}
						if (textures != null) {
							textures.releaseAsset(gl, ra.assetId());
						}
					}
				}
			}

			// 8. Rebuild ordered visible world/screen layer lists.
			rebuildVisibleLists();

			// 9. Record resident asset counts.
			if (diagnostics != null && meshes != null && textures != null) {
				diagnostics.recordAssetCounts(meshes.getAssetCount(), textures.getTextureCount());
			}
		} finally {
			if (changedPackets != null) {
				for (final LayerPacket packet : changedPackets) {
					if (packet != null) {
						packet.release();
					}
				}
			}
		}
	}

	/** Returns the latest {@link FrameDescriptor}, or {@code null} before any scene delta arrives. */
	public FrameDescriptor getCurrentFrame() { return currentFrame; }

	/** Returns visible world-space layers sorted by {@link LayerDescriptor#order()}. */
	public List<GPULayer> getVisibleWorldLayers() { return visibleWorldLayers; }

	/** Returns visible screen-space layers sorted by {@link LayerDescriptor#order()}. */
	public List<GPULayer> getVisibleScreenLayers() { return visibleScreenLayers; }

	/** Returns the resident {@link GPULayer} for {@code layerId}, or {@code null} if absent. */
	public GPULayer getLayer(final int layerId) { return layersById.get(layerId); }

	/** Returns {@code true} once at least one {@link FrameDescriptor} has been applied. */
	public boolean hasScene() { return hasScene; }

	/**
	 * Returns {@code true} if any visible world layer slice contains haloed or selected geometry that actually writes
	 * {@code oHaloMask}. When {@code oitActive} is {@code true}, transparent batches and translucent layers/slices are
	 * ignored because WBOIT writes accumulation/revealage buffers rather than {@code oHaloMask}.
	 */
	public boolean hasVisibleHaloOrSelection(final boolean oitActive) {
		for (int i = 0; i < visibleWorldLayers.size(); i++) {
			final GPULayer layer = visibleWorldLayers.get(i);
			final LayerDescriptor desc = layer.getDescriptor();
			if (!desc.visible() || desc.alpha() <= 0.01f) continue;
			int sliceIdx = 0;
			for (final GPULayer.UploadedSlice slice : layer.getSlices()) {
				final float effectiveAlpha = desc.alpha() * layer.sliceFadeAlpha(sliceIdx++);
				if (effectiveAlpha <= 0.01f) continue;
				if (oitActive && effectiveAlpha < 0.9999f) continue;
				if (oitActive ? slice.hasOpaqueHaloOrSelection() : slice.hasHaloOrSelection()) return true;
			}
		}
		return false;
	}

	/**
	 * Returns {@code true} if any visible world layer slice contains emissive glow geometry that actually writes
	 * {@code oHaloMask}. When {@code oitActive} is {@code true}, transparent batches and translucent layers/slices are
	 * ignored because WBOIT writes accumulation/revealage buffers rather than {@code oHaloMask}.
	 */
	public boolean hasVisibleGlow(final boolean oitActive) {
		for (int i = 0; i < visibleWorldLayers.size(); i++) {
			final GPULayer layer = visibleWorldLayers.get(i);
			final LayerDescriptor desc = layer.getDescriptor();
			if (!desc.visible() || desc.alpha() <= 0.01f) continue;
			int sliceIdx = 0;
			for (final GPULayer.UploadedSlice slice : layer.getSlices()) {
				final float effectiveAlpha = desc.alpha() * layer.sliceFadeAlpha(sliceIdx++);
				if (effectiveAlpha <= 0.01f) continue;
				if (oitActive && effectiveAlpha < 0.9999f) continue;
				if (oitActive ? slice.hasOpaqueGlow() : slice.hasGlow()) return true;
			}
		}
		return false;
	}

	/** Disposes every resident layer, freeing all arena slices and owned VBOs. */
	public void dispose(final GL4 gl, final GPUMemoryArena arena) {
		clearLayers(gl, arena);
		currentFrame = null;
		hasScene = false;
	}

	private void clearLayers(final GL4 gl, final GPUMemoryArena arena) {
		for (final GPULayer layer : layersById.values()) {
			layer.dispose(gl, arena);
		}
		layersById.clear();
		visibleWorldLayers.clear();
		visibleScreenLayers.clear();
	}

	private void rebuildVisibleLists() {
		visibleWorldLayers.clear();
		visibleScreenLayers.clear();
		for (final GPULayer layer : layersById.values()) {
			final LayerDescriptor d = layer.getDescriptor();
			if (!d.visible()) continue;
			final boolean hasFrameChrome = d.bgRgba() != 0 || d.borderRgba() != 0;
			if (layer.isEmpty() && !hasFrameChrome) continue;
			if (d.isScreen()) {
				visibleScreenLayers.add(layer);
			} else {
				visibleWorldLayers.add(layer);
			}
		}
		visibleWorldLayers.sort(BY_ORDER);
		visibleScreenLayers.sort(BY_ORDER);
	}
}
