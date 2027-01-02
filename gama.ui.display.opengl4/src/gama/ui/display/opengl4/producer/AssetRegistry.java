/*******************************************************************************************************
 *
 * AssetRegistry.java, in gama.ui.display.opengl4, is part of the source code of the GAMA modeling and simulation
 * platform (v.2025-03).
 *
 * (c) 2007-2026 UMI 209 UMMISCO IRD/SU & Partners (IRIT, MIAT, ESPACE-DEV, CTU)
 *
 * Visit https://github.com/gama-platform/gama for license information and contacts.
 *
 ********************************************************************************************************/
package gama.ui.display.opengl4.producer;

import java.awt.image.BufferedImage;
import java.awt.image.DataBufferInt;
import java.awt.image.SinglePixelPackedSampleModel;
import java.io.File;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Deque;
import java.util.HashMap;
import java.util.HashSet;
import java.util.IdentityHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

import gama.api.runtime.scope.IScope;
import gama.api.ui.displays.PixelDrawing;
import gama.api.utils.geometry.IEnvelope;
import gama.api.utils.interfaces.IImageProvider;
import gama.core.util.file.GamaGeometryFile;
import gama.core.util.file.MeshSceneData;
import gama.core.util.matrix.GamaField;
import gama.core.util.matrix.GamaFloatMatrix;
import gama.extension.image.GamaImageFile;
import gama.ui.display.opengl4.gpu.VertexLayouts;
import gama.ui.display.opengl4.protocol.AssetUpload;

/**
 * Producer-side asset decoder and integer ID registry with zero OpenGL, JOGL, or SWT dependencies.
 *
 * <p>
 * Tracks uploaded revisions for static textures and 3D meshes ({@link MeshSceneData.I3DAssetProvider}: {@code .obj} and
 * {@code .glb}/{@code .gltf}) so unchanged assets emit zero {@link AssetUpload} commands across frames. Volatile
 * textures (per-frame {@link BufferedImage} and {@link PixelDrawing} snapshots) are reference-counted across all active
 * layers (including FIFO trace histories) and unowned registrations so a {@link AssetUpload.ReleaseAsset} is emitted
 * only when the last reference disappears.
 * </p>
 */
public final class AssetRegistry {

	private static final AssetUpload[] EMPTY_UPLOADS = new AssetUpload[0];
	private static final int WHITE_RGBA = VertexLayouts.packRgba8(255, 255, 255, 255);
	private static final int NO_LAYER = Integer.MIN_VALUE;

	/**
	 * Cached GPU upload descriptor for a 3D asset ({@code .obj}, {@code .glb}, {@code .gltf}), supporting static
	 * multi-material meshes, memoized rigid node animations, and pre-baked vertex animation pose loops.
	 */
	public static final class Resolved3DAsset {
		private final int[] partMeshAssetIds;
		private final int[] partLogicalNodeIndices;
		private final boolean[] partTranslucent;
		private final float[] partEmissiveGlow;
		private final float[][] restTransforms;
		private final MeshSceneData.RigidTransformEvaluator rigidAnimator;
		private final int[][] poseFrameMeshAssetIds;
		private final double clipDurationSeconds;
		private final boolean hasMaterials;

		private double memoizedTimeSeconds = Double.NaN;
		private float[][] memoizedTransforms;

		public Resolved3DAsset(final int[] partMeshAssetIds, final int[] partLogicalNodeIndices,
				final boolean[] partTranslucent, final float[] partEmissiveGlow, final float[][] restTransforms,
				final MeshSceneData.RigidTransformEvaluator rigidAnimator, final int[][] poseFrameMeshAssetIds,
				final double clipDurationSeconds, final boolean hasMaterials) {
			this.partMeshAssetIds = partMeshAssetIds;
			this.partLogicalNodeIndices = partLogicalNodeIndices;
			this.partTranslucent = partTranslucent;
			this.partEmissiveGlow = partEmissiveGlow;
			this.restTransforms = restTransforms;
			this.rigidAnimator = rigidAnimator;
			this.poseFrameMeshAssetIds = poseFrameMeshAssetIds;
			this.clipDurationSeconds = clipDurationSeconds;
			this.hasMaterials = hasMaterials;
		}

		public int[] partMeshAssetIds() { return partMeshAssetIds; }

		public int[] partLogicalNodeIndices() { return partLogicalNodeIndices; }

		public boolean[] partTranslucent() { return partTranslucent; }

		public float[] partEmissiveGlow() { return partEmissiveGlow; }

		public float[][] restTransforms() { return restTransforms; }

		public MeshSceneData.RigidTransformEvaluator rigidAnimator() { return rigidAnimator; }

		public int[][] poseFrameMeshAssetIds() { return poseFrameMeshAssetIds; }

		public double clipDurationSeconds() { return clipDurationSeconds; }

		public boolean hasMaterials() { return hasMaterials; }

		/**
		 * Selects the GPU {@code MeshAsset} IDs to draw at {@code timeSeconds} according to {@code animationEnabled}.
		 */
		public int[] selectPartMeshIds(final boolean animationEnabled, final double timeSeconds) {
			if (poseFrameMeshAssetIds != null && poseFrameMeshAssetIds.length > 0) {
				if (!animationEnabled || clipDurationSeconds <= 1e-6d || !Double.isFinite(timeSeconds)
						|| timeSeconds <= 0d) {
					return poseFrameMeshAssetIds[0];
				}
				double wrapped = timeSeconds % clipDurationSeconds;
				if (wrapped < 0d) { wrapped += clipDurationSeconds; }
				final int frameIdx = Math.clamp(
						(int) Math.floor((wrapped / clipDurationSeconds) * poseFrameMeshAssetIds.length), 0,
						poseFrameMeshAssetIds.length - 1);
				return poseFrameMeshAssetIds[frameIdx];
			}
			return partMeshAssetIds;
		}

		/**
		 * Selects the column-major 4x4 local-to-asset node transforms at {@code timeSeconds} according to
		 * {@code animationEnabled}, memoizing the latest frame evaluation so hundreds of instances sharing one asset
		 * evaluate the hierarchy only once per frame.
		 */
		public synchronized float[][] selectPartTransforms(final boolean animationEnabled, final double timeSeconds) {
			if (animationEnabled && rigidAnimator != null && clipDurationSeconds > 1e-6d) {
				if (Double.doubleToRawLongBits(timeSeconds) == Double.doubleToRawLongBits(memoizedTimeSeconds)
						&& memoizedTransforms != null) {
					return memoizedTransforms;
				}
				final float[][] evaluated = rigidAnimator.evaluatePartTransforms(timeSeconds);
				memoizedTimeSeconds = timeSeconds;
				memoizedTransforms = evaluated;
				return evaluated;
			}
			return restTransforms;
		}
	}

	private record TextureKey(String id, boolean smooth, boolean repeating, boolean staticFrame0) {}

	private record FrameImageEntry(int assetId, boolean smooth, boolean repeating) {}

	private static final class MeshAssetEntry {
		long contentsRevision;
		Resolved3DAsset resolved;

		MeshAssetEntry(final long contentsRevision, final Resolved3DAsset resolved) {
			this.contentsRevision = contentsRevision;
			this.resolved = resolved;
		}
	}

	private static final class EnvelopeEntry {
		final IEnvelope envelope;
		final long contentsRevision;

		EnvelopeEntry(final IEnvelope envelope, final long contentsRevision) {
			this.envelope = envelope;
			this.contentsRevision = contentsRevision;
		}
	}

	private int nextAssetId = 1;
	private long nextUploadRevision = 1L;
	private int activeLayerId = NO_LAYER;

	private final Map<TextureKey, Integer> staticTextures = new HashMap<>();
	private final Map<String, MeshAssetEntry> staticMeshes = new HashMap<>();
	private final Map<String, EnvelopeEntry> envelopes = new HashMap<>();

	private final Map<BufferedImage, FrameImageEntry> frameImages = new IdentityHashMap<>();
	private final Map<PixelDrawing, Integer> framePixels = new IdentityHashMap<>();

	private final Map<Integer, Integer> volatileRefCounts = new HashMap<>();
	private final Map<Integer, Deque<Set<Integer>>> layerVolatileTextures = new HashMap<>();
	private int activeLayerMaxLen = 1;
	private Set<Integer> activeLayerNewVolatile = new HashSet<>();
	private Set<Integer> unownedOldVolatile = new HashSet<>();
	private Set<Integer> unownedNewVolatile = new HashSet<>();

	private final List<AssetUpload> pendingUploads = new ArrayList<>();

	/** Starts a new encoding frame, clearing per-frame image deduplication maps and retiring unowned volatiles. */
	public synchronized void beginFrame() {
		if (activeLayerId != NO_LAYER) {
			abortLayer(activeLayerId);
		}
		frameImages.clear();
		framePixels.clear();
		releaseVolatileSet(unownedOldVolatile);
		final Set<Integer> tmp = unownedOldVolatile;
		unownedOldVolatile = unownedNewVolatile;
		unownedNewVolatile = tmp;
		unownedNewVolatile.clear();
	}

	/** Scopes volatile texture registrations to a non-trace {@code layerId}. */
	public synchronized void beginLayer(final int layerId) {
		beginLayer(layerId, 0);
	}

	/**
	 * Scopes volatile texture registrations to {@code layerId} with a FIFO history of {@code max(1, traceCapacity)}
	 * active sets so trace frames keep their volatile textures alive until evicted.
	 */
	public synchronized void beginLayer(final int layerId, final int traceCapacity) {
		if (activeLayerId != NO_LAYER) {
			abortLayer(activeLayerId);
		}
		activeLayerId = layerId;
		activeLayerMaxLen = traceCapacity > 0 ? traceCapacity : 1;
		activeLayerNewVolatile = new HashSet<>();
	}

	/** Finalizes volatile texture ownership for {@code layerId}. */
	public synchronized void endLayer(final int layerId) {
		if (activeLayerId != layerId) return;
		final int maxLen = activeLayerMaxLen;
		final Deque<Set<Integer>> deque = layerVolatileTextures.computeIfAbsent(layerId, _ -> new ArrayDeque<>());
		if (!activeLayerNewVolatile.isEmpty()) {
			deque.addLast(activeLayerNewVolatile);
		} else if (maxLen <= 1) {
			while (!deque.isEmpty()) {
				releaseVolatileSet(deque.pollFirst());
			}
		} else if (!deque.isEmpty()) {
			deque.addLast(Set.of());
		}
		while (deque.size() > maxLen) {
			releaseVolatileSet(deque.pollFirst());
		}
		if (deque.isEmpty()) {
			layerVolatileTextures.remove(layerId);
		}
		activeLayerMaxLen = 1;
		activeLayerNewVolatile = new HashSet<>();
		activeLayerId = NO_LAYER;
	}

	/** Aborts an in-progress layer scope. */
	public synchronized void abortLayer(final int layerId) {
		if (activeLayerId != layerId) return;
		releaseVolatileSet(activeLayerNewVolatile);
		activeLayerNewVolatile = new HashSet<>();
		activeLayerMaxLen = 1;
		activeLayerId = NO_LAYER;
	}

	/** Releases all volatile texture references owned by a deleted layer. */
	public synchronized void removeLayer(final int layerId) {
		final Deque<Set<Integer>> owned = layerVolatileTextures.remove(layerId);
		if (owned != null) {
			while (!owned.isEmpty()) {
				releaseVolatileSet(owned.pollFirst());
			}
		}
	}

	public synchronized int registerImageProvider(final IScope scope, final IImageProvider provider,
			final boolean useCache, final boolean smooth, final boolean repeating) {
		return registerImageProvider(scope, provider, useCache, smooth, repeating, true);
	}

	/**
	 * Registers an {@link IImageProvider} texture and returns its asset ID ({@code 0} if unavailable). When
	 * {@code animated} is {@code false} on an animated image (e.g. {@code GamaGifFile}), freezes on frame 0 and caches
	 * it as a static GPU texture separately from live animated draws of the same file.
	 */
	public synchronized int registerImageProvider(final IScope scope, final IImageProvider provider,
			final boolean useCache, final boolean smooth, final boolean repeating, final boolean animated) {
		if (provider == null) return 0;

		if (provider instanceof PixelDrawing pd) {
			return registerPixelDrawing(pd, smooth, repeating);
		}

		if (provider.getClass() == GamaFloatMatrix.class || provider.getClass() == GamaField.class) {
			final GamaFloatMatrix matrix = (GamaFloatMatrix) provider;
			final int cols = matrix.getCols(scope);
			final int rows = matrix.getRows(scope);
			if (cols <= 0 || rows <= 0) return 0;
			final double[] data = matrix.getMatrix();
			final int size = Math.multiplyExact(cols, rows);
			final int count = Math.min(size, data.length);
			final int[] bgra = new int[size];
			for (int i = 0; i < count; i++) {
				bgra[i] = (int) data[i];
			}
			return allocateVolatileTexture(cols, rows, bgra, smooth, repeating);
		}

		final String id = provider.getId();
		final boolean providerAnimated = provider.isAnimated();
		final boolean effectivelyAnimated = animated && providerAnimated;
		final boolean staticFrame0 = !animated && providerAnimated;
		if (useCache && !effectivelyAnimated && id != null) {
			final TextureKey key = new TextureKey(id, smooth, repeating, staticFrame0);
			final Integer cached = staticTextures.get(key);
			if (cached != null) return cached.intValue();

			final BufferedImage image = provider.getImage(scope, true, animated);
			if (image == null) return 0;
			final int[] bgra = extractBgra(image);
			final int assetId = allocateAssetId();
			pendingUploads.add(new AssetUpload.TextureAsset(assetId, nextUploadRevision++, image.getWidth(),
					image.getHeight(), bgra, smooth, repeating, false));
			staticTextures.put(key, assetId);
			return assetId;
		}

		final BufferedImage image = provider.getImage(scope, useCache, animated);
		return registerBufferedImage(image, smooth, repeating);
	}

	/** Registers a {@link BufferedImage} as a volatile texture. */
	public synchronized int registerBufferedImage(final BufferedImage img, final boolean smooth) {
		return registerBufferedImage(img, smooth, false);
	}

	/** Registers a {@link BufferedImage} as a volatile texture with explicit wrap mode. */
	public synchronized int registerBufferedImage(final BufferedImage img, final boolean smooth,
			final boolean repeating) {
		if (img == null) return 0;
		final FrameImageEntry existing = frameImages.get(img);
		if (existing != null && existing.smooth == smooth && existing.repeating == repeating) {
			trackVolatile(existing.assetId);
			return existing.assetId;
		}
		final int[] bgra = extractBgra(img);
		final int assetId = allocateVolatileTexture(img.getWidth(), img.getHeight(), bgra, smooth, repeating);
		frameImages.put(img, new FrameImageEntry(assetId, smooth, repeating));
		return assetId;
	}

	private int registerStaticEmbeddedImage(final String cacheId, final BufferedImage image, final boolean smooth,
			final boolean repeating) {
		if (image == null || cacheId == null) return -1;
		final TextureKey key = new TextureKey(cacheId, smooth, repeating, false);
		final Integer cached = staticTextures.get(key);
		if (cached != null) return cached.intValue();
		final int[] bgra = extractBgra(image);
		final int assetId = allocateAssetId();
		pendingUploads.add(new AssetUpload.TextureAsset(assetId, nextUploadRevision++, image.getWidth(),
				image.getHeight(), bgra, smooth, repeating, false));
		staticTextures.put(key, assetId);
		return assetId;
	}

	/**
	 * Registers a {@link GamaGeometryFile} and returns its primary mesh asset ID ({@code 0} for non-3D files).
	 */
	public synchronized int registerGeometryFile(final IScope scope, final GamaGeometryFile file,
			final String cacheKey) {
		final Resolved3DAsset resolved = resolve3DAsset(scope, file, cacheKey);
		if (resolved == null || resolved.partMeshAssetIds().length == 0) return 0;
		return resolved.partMeshAssetIds()[0];
	}

	/**
	 * Decodes and uploads any {@link MeshSceneData.I3DAssetProvider} ({@code GamaObjFile}, {@code GamaGltfFile}) into
	 * persistent GPU mesh/texture assets, returning {@code null} for non-3D geometry files.
	 */
	public synchronized Resolved3DAsset resolve3DAsset(final IScope scope, final GamaGeometryFile file,
			final String cacheKey) {
		if (file == null) return null;
		final String key = cacheKey != null ? cacheKey : file.getDrawingCacheKey(scope);
		getEnvelope(scope, file, key);

		if (!(file instanceof MeshSceneData.I3DAssetProvider provider)) return null;

		final long contentsRevision = provider.getContentsRevision();
		final MeshAssetEntry existing = staticMeshes.get(key);
		if (existing != null && existing.contentsRevision == contentsRevision) {
			return existing.resolved;
		}

		final Set<Integer> retiredMeshIds = existing != null ? collectOwnedMeshIds(existing.resolved) : null;

		final MeshSceneData scene = provider.getMeshSceneData(scope);
		if (scene == null || scene.parts() == null || scene.parts().length == 0) {
			if (existing != null) {
				staticMeshes.remove(key);
				emitMeshReleases(retiredMeshIds);
			}
			return null;
		}

		final EncodedParts baseEncoded =
				encodeNodeParts(scope, scene.parts(), existing != null ? existing.resolved : null);
		if (baseEncoded.meshAssetIds.length == 0) {
			if (existing != null) {
				staticMeshes.remove(key);
				emitMeshReleases(retiredMeshIds);
			}
			return null;
		}

		int[][] poseMeshIds = null;
		if (scene.bakedPoseFrames() != null && scene.bakedPoseFrames().length > 0) {
			final int frameCount = scene.bakedPoseFrames().length;
			poseMeshIds = new int[frameCount][];
			poseMeshIds[0] = baseEncoded.meshAssetIds;
			for (int f = 1; f < frameCount; f++) {
				final EncodedParts frameEncoded = encodeNodeParts(scope, scene.bakedPoseFrames()[f], null);
				poseMeshIds[f] = frameEncoded.meshAssetIds.length > 0 ? frameEncoded.meshAssetIds
						: baseEncoded.meshAssetIds;
			}
		}

		final Resolved3DAsset resolved = new Resolved3DAsset(baseEncoded.meshAssetIds, baseEncoded.logicalNodeIndices,
				baseEncoded.translucentFlags, baseEncoded.emissiveGlows, baseEncoded.restTransforms,
				scene.rigidAnimator(), poseMeshIds, scene.clipDurationSeconds(), scene.hasMaterials());

		if (existing != null) {
			retiredMeshIds.removeAll(collectOwnedMeshIds(resolved));
			emitMeshReleases(retiredMeshIds);
			existing.contentsRevision = contentsRevision;
			existing.resolved = resolved;
		} else {
			staticMeshes.put(key, new MeshAssetEntry(contentsRevision, resolved));
		}
		return resolved;
	}

	private static Set<Integer> collectOwnedMeshIds(final Resolved3DAsset asset) {
		final Set<Integer> ids = new HashSet<>();
		if (asset == null) return ids;
		if (asset.partMeshAssetIds() != null) {
			for (final int id : asset.partMeshAssetIds()) {
				if (id > 0) { ids.add(id); }
			}
		}
		if (asset.poseFrameMeshAssetIds() != null) {
			for (final int[] frameIds : asset.poseFrameMeshAssetIds()) {
				if (frameIds == null) continue;
				for (final int id : frameIds) {
					if (id > 0) { ids.add(id); }
				}
			}
		}
		return ids;
	}

	private void emitMeshReleases(final Set<Integer> retiredIds) {
		if (retiredIds == null || retiredIds.isEmpty()) return;
		for (final int id : retiredIds) {
			pendingUploads.add(new AssetUpload.ReleaseAsset(id));
		}
	}

	private record EncodedParts(int[] meshAssetIds, int[] logicalNodeIndices, boolean[] translucentFlags,
			float[] emissiveGlows, float[][] restTransforms) {}

	/**
	 * Splits each {@link MeshSceneData.NodePart} into homogeneous rendering buckets (opaque body, translucent glass, or
	 * self-illuminated emissive lights) so translucent windows route to WBOIT/alpha-blend and emissive headlights are
	 * not darkened by body paint tinting.
	 */
	private EncodedParts encodeNodeParts(final IScope scope, final MeshSceneData.NodePart[] parts,
			final Resolved3DAsset previousToReuse) {
		final List<Integer> assetIds = new ArrayList<>(parts.length);
		final List<Integer> nodeIndices = new ArrayList<>(parts.length);
		final List<Boolean> transList = new ArrayList<>(parts.length);
		final List<Float> glowList = new ArrayList<>(parts.length);
		final float[][] restMats = new float[parts.length][];

		int reuseSlot = 0;
		final int[] prevIds = previousToReuse != null ? previousToReuse.partMeshAssetIds() : null;

		for (int nodeIdx = 0; nodeIdx < parts.length; nodeIdx++) {
			final MeshSceneData.NodePart part = parts[nodeIdx];
			restMats[nodeIdx] = part.restTransformColMajor16() != null ? part.restTransformColMajor16()
					: MeshSceneData.IDENTITY_MAT4;

			final List<AssetUpload.SubMesh> opaqueSubs = new ArrayList<>();
			final List<AssetUpload.SubMesh> translucentSubs = new ArrayList<>();
			final List<AssetUpload.SubMesh> emissiveSubs = new ArrayList<>();
			float maxEmissive = 0f;

			for (final MeshSceneData.PrimitiveSlice prim : part.primitives()) {
				final AssetUpload.SubMesh sub = packSubMesh(scope, prim);
				if (sub == null || sub.indexCount() <= 0) continue;
				final MeshSceneData.MaterialSlice mat = prim.material() != null ? prim.material()
						: MeshSceneData.MaterialSlice.DEFAULT_WHITE;
				final float em = Math.max(mat.emissiveR(), Math.max(mat.emissiveG(), mat.emissiveB()));
				if (em > 0.02f) {
					emissiveSubs.add(sub);
					maxEmissive = Math.max(maxEmissive, Math.clamp(em * 1.5f, 0.2f, 4.0f));
				} else if (mat.alphaBlend() || mat.a() < 0.995f) {
					translucentSubs.add(sub);
				} else {
					opaqueSubs.add(sub);
				}
			}

			if (!opaqueSubs.isEmpty()) {
				final int id = (prevIds != null && reuseSlot < prevIds.length) ? prevIds[reuseSlot++]
						: allocateAssetId();
				pendingUploads.add(new AssetUpload.MeshAsset(id, nextUploadRevision++,
						opaqueSubs.toArray(AssetUpload.SubMesh[]::new)));
				assetIds.add(id);
				nodeIndices.add(nodeIdx);
				transList.add(Boolean.FALSE);
				glowList.add(0f);
			}
			if (!emissiveSubs.isEmpty()) {
				final int id = (prevIds != null && reuseSlot < prevIds.length) ? prevIds[reuseSlot++]
						: allocateAssetId();
				pendingUploads.add(new AssetUpload.MeshAsset(id, nextUploadRevision++,
						emissiveSubs.toArray(AssetUpload.SubMesh[]::new)));
				assetIds.add(id);
				nodeIndices.add(nodeIdx);
				transList.add(Boolean.FALSE);
				glowList.add(maxEmissive);
			}
			if (!translucentSubs.isEmpty()) {
				final int id = (prevIds != null && reuseSlot < prevIds.length) ? prevIds[reuseSlot++]
						: allocateAssetId();
				pendingUploads.add(new AssetUpload.MeshAsset(id, nextUploadRevision++,
						translucentSubs.toArray(AssetUpload.SubMesh[]::new)));
				assetIds.add(id);
				nodeIndices.add(nodeIdx);
				transList.add(Boolean.TRUE);
				glowList.add(0f);
			}
		}

		final int n = assetIds.size();
		final int[] ids = new int[n];
		final int[] nodes = new int[n];
		final boolean[] trans = new boolean[n];
		final float[] glows = new float[n];
		for (int i = 0; i < n; i++) {
			ids[i] = assetIds.get(i).intValue();
			nodes[i] = nodeIndices.get(i).intValue();
			trans[i] = transList.get(i).booleanValue();
			glows[i] = glowList.get(i).floatValue();
		}
		return new EncodedParts(ids, nodes, trans, glows, restMats);
	}

	private AssetUpload.SubMesh packSubMesh(final IScope scope, final MeshSceneData.PrimitiveSlice prim) {
		if (prim == null || prim.positions() == null || prim.indices() == null) return null;
		final int vCount = prim.vertexCount();
		if (vCount <= 0 || prim.indices().length < 3) return null;

		final MeshSceneData.MaterialSlice mat =
				prim.material() != null ? prim.material() : MeshSceneData.MaterialSlice.DEFAULT_WHITE;
		final float em = Math.max(mat.emissiveR(), Math.max(mat.emissiveG(), mat.emissiveB()));
		final float cr = em > 0.02f ? Math.clamp(Math.max(mat.r(), mat.emissiveR()), 0f, 1f) : mat.r();
		final float cg = em > 0.02f ? Math.clamp(Math.max(mat.g(), mat.emissiveG()), 0f, 1f) : mat.g();
		final float cb = em > 0.02f ? Math.clamp(Math.max(mat.b(), mat.emissiveB()), 0f, 1f) : mat.b();
		final int matRgba = VertexLayouts.packRgba8(clampByte(cr * 255f), clampByte(cg * 255f), clampByte(cb * 255f),
				clampByte(mat.a() * 255f));

		int texAssetId = -1;
		if (mat.embeddedTexture() != null && mat.textureCacheId() != null) {
			texAssetId = registerStaticEmbeddedImage(mat.textureCacheId(), mat.embeddedTexture(), true, true);
		} else if (mat.externalTexturePath() != null) {
			final File f = new File(mat.externalTexturePath());
			if (f.isFile()) {
				final GamaImageFile imageFile = new GamaImageFile(null, f.getAbsolutePath());
				if (imageFile.exists(null)) {
					final int registered = registerImageProvider(scope, imageFile, true, true, true, true);
					if (registered > 0) { texAssetId = registered; }
				}
			}
		}

		final float[] pos = prim.positions();
		final float[] norm = prim.normals();
		final float[] uv = prim.uvs();
		final int[] col = prim.colorsRgba();

		final ByteBuffer buf = ByteBuffer.allocate(vCount * VertexLayouts.MESH_STRIDE).order(ByteOrder.nativeOrder());
		for (int v = 0; v < vCount; v++) {
			final int p3 = v * 3;
			final float nx = (norm != null && p3 + 2 < norm.length) ? norm[p3] : 0f;
			final float ny = (norm != null && p3 + 2 < norm.length) ? norm[p3 + 1] : 0f;
			final float nz = (norm != null && p3 + 2 < norm.length) ? norm[p3 + 2] : 1f;
			final float u = (uv != null && v * 2 + 1 < uv.length) ? uv[v * 2] : 0f;
			final float vt = (uv != null && v * 2 + 1 < uv.length) ? uv[v * 2 + 1] : 0f;
			final int vRgba = (col != null && v < col.length) ? col[v] : WHITE_RGBA;
			VertexLayouts.writeMeshVertex(buf, pos[p3], pos[p3 + 1], pos[p3 + 2], nx, ny, nz, vRgba, u, vt);
		}
		return new AssetUpload.SubMesh(texAssetId, matRgba, buf.array(), vCount, prim.indices(), prim.indices().length);
	}

	/**
	 * Returns whether the cached 3D mesh for {@code cacheKey} defines surface materials or textures.
	 */
	public synchronized boolean hasMeshMaterials(final String cacheKey) {
		if (cacheKey == null) return false;
		final MeshAssetEntry entry = staticMeshes.get(cacheKey);
		return entry != null && entry.resolved != null && entry.resolved.hasMaterials();
	}

	/** Returns and caches the envelope of {@code file}, recomputing if a 3D file's revision changed. */
	public synchronized IEnvelope getEnvelope(final IScope scope, final GamaGeometryFile file, final String cacheKey) {
		if (file == null) return null;
		final String key = cacheKey != null ? cacheKey : file.getDrawingCacheKey(scope);
		final long rev = file instanceof MeshSceneData.I3DAssetProvider p ? p.getContentsRevision() : 0L;
		final EnvelopeEntry cached = envelopes.get(key);
		if (cached != null && cached.contentsRevision == rev) return cached.envelope;
		final IEnvelope computed = file.computeEnvelope(scope);
		if (computed != null) {
			envelopes.put(key, new EnvelopeEntry(computed, rev));
		}
		return computed;
	}

	/** Drains and clears all queued {@link AssetUpload} commands for the current {@code SceneDelta}. */
	public synchronized AssetUpload[] drainPendingUploads() {
		if (pendingUploads.isEmpty()) return EMPTY_UPLOADS;
		final AssetUpload[] drained = pendingUploads.toArray(AssetUpload[]::new);
		pendingUploads.clear();
		return drained;
	}

	/** Clears all cached upload state so subsequent frames re-upload assets cleanly after a full reload. */
	public synchronized void resetAll() {
		staticTextures.clear();
		staticMeshes.clear();
		envelopes.clear();
		frameImages.clear();
		framePixels.clear();
		volatileRefCounts.clear();
		layerVolatileTextures.clear();
		activeLayerMaxLen = 1;
		activeLayerNewVolatile = new HashSet<>();
		unownedOldVolatile.clear();
		unownedNewVolatile.clear();
		pendingUploads.clear();
		activeLayerId = NO_LAYER;
	}

	private int registerPixelDrawing(final PixelDrawing pd, final boolean smooth, final boolean repeating) {
		final Integer existing = framePixels.get(pd);
		if (existing != null) {
			trackVolatile(existing.intValue());
			return existing.intValue();
		}
		final int w = pd.getCols(null);
		final int h = pd.getRows(null);
		final int size = Math.multiplyExact(w, h);
		final int[] raw = pd.getPixels();
		final int[] bgra;
		if (raw != null) {
			bgra = raw;
		} else {
			final double[] numeric = pd.getNumericPixels();
			bgra = new int[size];
			for (int i = 0; i < size; i++) {
				bgra[i] = (int) numeric[i];
			}
		}
		final int assetId = allocateVolatileTexture(w, h, bgra, smooth, repeating);
		framePixels.put(pd, assetId);
		return assetId;
	}

	private int allocateVolatileTexture(final int w, final int h, final int[] bgra, final boolean smooth,
			final boolean repeating) {
		final int assetId = allocateAssetId();
		pendingUploads.add(new AssetUpload.TextureAsset(assetId, nextUploadRevision++, w, h, bgra, smooth, repeating,
				true));
		trackVolatile(assetId);
		return assetId;
	}

	private void trackVolatile(final int assetId) {
		final Set<Integer> target = activeLayerId != NO_LAYER ? activeLayerNewVolatile : unownedNewVolatile;
		if (target.add(assetId)) {
			volatileRefCounts.merge(assetId, 1, Integer::sum);
		}
	}

	private void releaseVolatileSet(final Set<Integer> set) {
		if (set.isEmpty()) return;
		for (final int id : set) {
			final Integer count = volatileRefCounts.get(id);
			if (count == null) continue;
			if (count.intValue() <= 1) {
				volatileRefCounts.remove(id);
				pendingUploads.add(new AssetUpload.ReleaseAsset(id));
			} else {
				volatileRefCounts.put(id, count.intValue() - 1);
			}
		}
		set.clear();
	}

	private int allocateAssetId() {
		final int id = nextAssetId++;
		if (nextAssetId <= 0) {
			nextAssetId = 1;
		}
		return id;
	}

	private static int[] extractBgra(final BufferedImage image) {
		final int w = image.getWidth();
		final int h = image.getHeight();
		final int size = Math.multiplyExact(w, h);
		final var raster = image.getRaster();
		if (image.getType() == BufferedImage.TYPE_INT_ARGB && !image.isAlphaPremultiplied()
				&& raster.getDataBuffer() instanceof DataBufferInt data && data.getNumBanks() == 1
				&& raster.getSampleModel() instanceof SinglePixelPackedSampleModel sample
				&& sample.getScanlineStride() == w && raster.getSampleModelTranslateX() == 0
				&& raster.getSampleModelTranslateY() == 0) {
			final int offset = data.getOffset();
			return Arrays.copyOfRange(data.getData(), offset, offset + size);
		}
		return image.getRGB(0, 0, w, h, new int[size], 0, w);
	}

	private static int clampByte(final float value) {
		return Math.clamp(Math.round(value), 0, 255);
	}
}
