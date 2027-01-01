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
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

import gama.api.runtime.scope.IScope;
import gama.api.ui.displays.PixelDrawing;
import gama.api.utils.geometry.IEnvelope;
import gama.api.utils.interfaces.IImageProvider;
import gama.core.util.file.GamaGeometryFile;
import gama.core.util.file.GamaObjFile;
import gama.core.util.matrix.GamaField;
import gama.core.util.matrix.GamaFloatMatrix;
import gama.extension.image.GamaImageFile;
import gama.ui.display.opengl4.gpu.VertexLayouts;
import gama.ui.display.opengl4.protocol.AssetUpload;

/**
 * Producer-side asset decoder and integer ID registry with zero OpenGL, JOGL, or SWT dependencies.
 *
 * <p>
 * Tracks uploaded revisions for static textures and OBJ meshes so unchanged assets emit zero {@link AssetUpload}
 * commands across frames. Volatile textures (per-frame {@link BufferedImage} and {@link PixelDrawing} snapshots) are
 * reference-counted across all active layers (including FIFO trace histories) and unowned registrations so a
 * {@link AssetUpload.ReleaseAsset} is emitted only when the last reference disappears.
 * </p>
 *
 * <p>
 * <b>Consumer ordering contract:</b> {@code GL4SceneStore} must apply {@link AssetUpload.TextureAsset} and
 * {@link AssetUpload.MeshAsset} uploads <b>before</b> applying {@code changedPackets}, and apply
 * {@link AssetUpload.ReleaseAsset} <b>after</b> applying {@code changedPackets}, so same-frame texture/mesh
 * replacements never leave a live packet referencing a deleted GPU resource.
 * </p>
 */
public final class AssetRegistry {

	private static final AssetUpload[] EMPTY_UPLOADS = new AssetUpload[0];
	private static final int WHITE_RGBA = VertexLayouts.packRgba8(255, 255, 255, 255);
	private static final int NO_LAYER = Integer.MIN_VALUE;

	private record TextureKey(String id, boolean smooth, boolean repeating) {
	}

	private record FrameImageEntry(int assetId, boolean smooth, boolean repeating) {
	}

	private record VertexKey(int posIdx, int normIdx, int texIdx) {
	}

	private static final class MeshEntry {
		final int assetId;
		long contentsRevision;
		boolean hasMaterials;

		MeshEntry(final int assetId, final long contentsRevision, final boolean hasMaterials) {
			this.assetId = assetId;
			this.contentsRevision = contentsRevision;
			this.hasMaterials = hasMaterials;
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

	private static final class SubMeshBuilder {
		final int materialTextureAssetId;
		final int materialRgba;
		final Map<VertexKey, Integer> vertexMap = new HashMap<>();
		ByteBuffer vertices = ByteBuffer.allocate(64 * VertexLayouts.MESH_STRIDE).order(ByteOrder.nativeOrder());
		int vertexCount;
		int[] indices = new int[192];
		int indexCount;

		SubMeshBuilder(final int materialTextureAssetId, final int materialRgba) {
			this.materialTextureAssetId = materialTextureAssetId;
			this.materialRgba = materialRgba;
		}

		int addVertex(final int posIdx, final int normIdx, final int texIdx, final float x, final float y,
				final float z, final float nx, final float ny, final float nz, final float u, final float v) {
			final VertexKey key = new VertexKey(posIdx, normIdx, texIdx);
			final Integer existing = vertexMap.get(key);
			if (existing != null) return existing.intValue();
			ensureVertexCapacity(vertexCount + 1);
			final int index = vertexCount++;
			VertexLayouts.writeMeshVertex(vertices, x, y, z, nx, ny, nz, WHITE_RGBA, u, v);
			vertexMap.put(key, index);
			return index;
		}

		void addTriangle(final int i0, final int i1, final int i2) {
			ensureIndexCapacity(indexCount + 3);
			indices[indexCount++] = i0;
			indices[indexCount++] = i1;
			indices[indexCount++] = i2;
		}

		AssetUpload.SubMesh build() {
			final int vertexBytes = vertexCount * VertexLayouts.MESH_STRIDE;
			final byte[] vData = Arrays.copyOf(vertices.array(), vertexBytes);
			final int[] iData = Arrays.copyOf(indices, indexCount);
			return new AssetUpload.SubMesh(materialTextureAssetId, materialRgba, vData, vertexCount, iData, indexCount);
		}

		private void ensureVertexCapacity(final int needed) {
			final int neededBytes = needed * VertexLayouts.MESH_STRIDE;
			if (neededBytes <= vertices.capacity()) return;
			final int newCap = Math.max(neededBytes, vertices.capacity() * 2);
			final ByteBuffer grown = ByteBuffer.allocate(newCap).order(ByteOrder.nativeOrder());
			grown.put(vertices.array(), 0, vertexCount * VertexLayouts.MESH_STRIDE);
			vertices = grown;
		}

		private void ensureIndexCapacity(final int needed) {
			if (needed <= indices.length) return;
			indices = Arrays.copyOf(indices, Math.max(needed, indices.length * 2));
		}
	}

	private int nextAssetId = 1;
	private long nextUploadRevision = 1L;
	private int activeLayerId = NO_LAYER;

	private final Map<TextureKey, Integer> staticTextures = new HashMap<>();
	private final Map<String, MeshEntry> staticMeshes = new HashMap<>();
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

	/**
	 * Scopes volatile texture registrations to a non-trace {@code layerId} (retaining only the latest frame's volatile
	 * textures for that layer).
	 */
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

	/**
	 * Finalizes volatile texture ownership for {@code layerId}, evicting the oldest FIFO set(s) beyond the layer's
	 * retention capacity and emitting {@link AssetUpload.ReleaseAsset} only when a texture's refcount reaches zero.
	 */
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
			// Keep FIFO frame count aligned with trace packets even when this frame drew no volatile textures.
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

	/**
	 * Aborts an in-progress layer scope, decrementing volatile refcounts acquired during it without evicting prior
	 * committed frames for {@code layerId}.
	 */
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

	/**
	 * Registers an {@link IImageProvider} texture and returns its asset ID ({@code 0} if unavailable). Static cached
	 * providers emit an upload only once until {@link #resetAll()}.
	 */
	public synchronized int registerImageProvider(final IScope scope, final IImageProvider provider,
			final boolean useCache, final boolean smooth, final boolean repeating) {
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
		if (useCache && !provider.isAnimated() && id != null) {
			final TextureKey key = new TextureKey(id, smooth, repeating);
			final Integer cached = staticTextures.get(key);
			if (cached != null) return cached.intValue();

			final BufferedImage image = provider.getImage(scope, true);
			if (image == null) return 0;
			final int[] bgra = extractBgra(image);
			final int assetId = allocateAssetId();
			pendingUploads.add(new AssetUpload.TextureAsset(assetId, nextUploadRevision++, image.getWidth(),
					image.getHeight(), bgra, smooth, repeating, false));
			staticTextures.put(key, assetId);
			return assetId;
		}

		final BufferedImage image = provider.getImage(scope, useCache);
		return registerBufferedImage(image, smooth, repeating);
	}

	/**
	 * Registers a {@link BufferedImage} as a volatile texture, deduplicating repeated references within the current
	 * frame via identity.
	 */
	public synchronized int registerBufferedImage(final BufferedImage img, final boolean smooth) {
		return registerBufferedImage(img, smooth, false);
	}

	/**
	 * Registers a {@link BufferedImage} as a volatile texture with explicit wrap mode, deduplicating within the current
	 * frame via identity.
	 */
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

	/**
	 * Registers a {@link GamaGeometryFile} asset. {@link GamaObjFile} instances are converted into indexed,
	 * vertex-deduplicated 24-byte {@link AssetUpload.MeshAsset} uploads with MTL textures registered automatically;
	 * non-OBJ geometry files cache their envelope and return {@code 0}.
	 */
	public synchronized int registerGeometryFile(final IScope scope, final GamaGeometryFile file,
			final String cacheKey) {
		if (file == null) return 0;
		final String key = cacheKey != null ? cacheKey : file.getDrawingCacheKey(scope);
		getEnvelope(scope, file, key);

		if (!(file instanceof GamaObjFile objFile)) {
			return 0;
		}

		final long contentsRevision = objFile.getContentsRevision();
		final MeshEntry existing = staticMeshes.get(key);
		if (existing != null && existing.contentsRevision == contentsRevision) {
			return existing.assetId;
		}

		objFile.loadObject(scope, true);
		final boolean hasMaterials = objFile.materials != null && !objFile.matTimings.isEmpty();
		final AssetUpload.SubMesh[] subMeshes = buildObjSubMeshes(scope, objFile);
		final int assetId = existing != null ? existing.assetId : allocateAssetId();
		final long uploadRev = nextUploadRevision++;
		if (existing != null) {
			existing.contentsRevision = contentsRevision;
			existing.hasMaterials = hasMaterials;
		} else {
			staticMeshes.put(key, new MeshEntry(assetId, contentsRevision, hasMaterials));
		}
		pendingUploads.add(new AssetUpload.MeshAsset(assetId, uploadRev, subMeshes));
		return assetId;
	}

	/**
	 * Returns whether the cached OBJ mesh for {@code cacheKey} defines MTL materials/textures. Used by
	 * {@link GL4Graphics} so newly instantiated {@link GamaObjFile} wrappers (e.g. dynamic rotations) that hit the
	 * mesh cache without reloading still preserve neutral white tint instead of falling back to {@code CORE_COLOR}.
	 */
	public synchronized boolean hasMeshMaterials(final String cacheKey) {
		if (cacheKey == null) return false;
		final MeshEntry entry = staticMeshes.get(cacheKey);
		return entry != null && entry.hasMaterials;
	}

	/** Returns and caches the envelope of {@code file}, recomputing if an OBJ file's revision changed. */
	public synchronized IEnvelope getEnvelope(final IScope scope, final GamaGeometryFile file, final String cacheKey) {
		if (file == null) return null;
		final String key = cacheKey != null ? cacheKey : file.getDrawingCacheKey(scope);
		final long rev = file instanceof GamaObjFile obj ? obj.getContentsRevision() : 0L;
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

	/**
	 * Clears all cached upload state so subsequent frames re-upload assets cleanly after a full reload. Asset IDs stay
	 * monotonic so in-flight references can never alias newly uploaded resources.
	 */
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
			// PixelDrawing arrays are immutable by contract, so pass directly without copying.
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

	private AssetUpload.SubMesh[] buildObjSubMeshes(final IScope scope, final GamaObjFile file) {
		final Map<String, SubMeshBuilder> groups = new LinkedHashMap<>();
		final int totalMats = file.matTimings.size();
		int matIdx = 0;
		int nextMatFace = -1;
		String nextMatName = null;
		String currentMatName = null;

		if (totalMats > 0 && file.materials != null) {
			final String[] timing = file.matTimings.get(0);
			nextMatName = timing[0];
			nextMatFace = Integer.parseInt(timing[1]);
		}

		final int faceCount = file.faces.size();
		for (int faceIndex = 0; faceIndex < faceCount; faceIndex++) {
			while (faceIndex == nextMatFace) {
				currentMatName = nextMatName;
				matIdx++;
				if (matIdx < totalMats) {
					final String[] timing = file.matTimings.get(matIdx);
					nextMatName = timing[0];
					nextMatFace = Integer.parseInt(timing[1]);
				} else {
					nextMatFace = -1;
				}
			}

			final int[] faceVerts = file.faces.get(faceIndex);
			if (faceVerts.length < 3) continue;
			final int[] faceNorms = file.facesNorms.get(faceIndex);
			final int[] faceTexs = file.facesTexs.get(faceIndex);

			final SubMeshBuilder builder = groups.computeIfAbsent(currentMatName,
					name -> createObjSubMeshBuilder(scope, file, name));

			boolean allHaveNormals = true;
			for (int w = 0; w < faceVerts.length; w++) {
				if (faceVerts[w] == 0 || faceNorms[w] == 0) {
					allHaveNormals = false;
					break;
				}
			}

			float flatNx = 0f;
			float flatNy = 0f;
			float flatNz = 1f;
			if (!allHaveNormals) {
				final double[] n = computeFaceNormal(file, faceVerts);
				flatNx = (float) n[0];
				flatNy = (float) n[1];
				flatNz = (float) n[2];
			}

			final int firstVert = emitObjCorner(file, builder, faceIndex, faceVerts[0], faceNorms[0], faceTexs[0],
					allHaveNormals, flatNx, flatNy, flatNz);
			if (firstVert < 0) continue;

			for (int k = 1; k < faceVerts.length - 1; k++) {
				final int v1 = emitObjCorner(file, builder, faceIndex, faceVerts[k], faceNorms[k], faceTexs[k],
						allHaveNormals, flatNx, flatNy, flatNz);
				final int v2 = emitObjCorner(file, builder, faceIndex, faceVerts[k + 1], faceNorms[k + 1],
						faceTexs[k + 1], allHaveNormals, flatNx, flatNy, flatNz);
				if (v1 >= 0 && v2 >= 0) {
					builder.addTriangle(firstVert, v1, v2);
				}
			}
		}

		final List<AssetUpload.SubMesh> result = new ArrayList<>(groups.size());
		for (final SubMeshBuilder builder : groups.values()) {
			if (builder.indexCount > 0) {
				result.add(builder.build());
			}
		}
		return result.toArray(AssetUpload.SubMesh[]::new);
	}

	private SubMeshBuilder createObjSubMeshBuilder(final IScope scope, final GamaObjFile file, final String matName) {
		int rgba = WHITE_RGBA;
		int texAssetId = -1;
		if (matName != null && file.materials != null) {
			final float[] kd = file.materials.getKd(matName);
			final float alpha = file.materials.getd(matName);
			rgba = VertexLayouts.packRgba8(clampByte(kd[0] * 255f), clampByte(kd[1] * 255f), clampByte(kd[2] * 255f),
					clampByte(alpha * 255f));
			final String mapKa = file.materials.getMapKa(matName);
			final String mapKd = file.materials.getMapKd(matName);
			final String mapd = file.materials.getMapd(matName);
			final String map = mapd != null ? mapd : mapKa != null ? mapKa : mapKd;
			if (map != null && file.mtlPath != null) {
				final File mtlFile = new File(file.mtlPath);
				final File parent = mtlFile.getParentFile();
				final File resolved = parent != null ? new File(parent, map) : new File(map);
				if (resolved.isFile()) {
					final GamaImageFile imageFile = new GamaImageFile(null, resolved.getAbsolutePath());
					if (imageFile.exists(null)) {
						final int registered = registerImageProvider(scope, imageFile, true, true, true);
						if (registered > 0) {
							texAssetId = registered;
						}
					}
				}
			}
		}
		return new SubMeshBuilder(texAssetId, rgba);
	}

	private static int emitObjCorner(final GamaObjFile file, final SubMeshBuilder builder, final int faceIndex,
			final int posIdx, final int normIdx, final int texIdx, final boolean useVertexNormal, final float flatNx,
			final float flatNy, final float flatNz) {
		if (posIdx <= 0 || posIdx > file.setOfVertex.size()) return -1;
		final double[] pos = file.setOfVertex.get(posIdx - 1);

		final float nx;
		final float ny;
		final float nz;
		final int dedupNormIdx;
		if (useVertexNormal && normIdx > 0 && normIdx <= file.setOfVertexNormals.size()) {
			final double[] norm = file.setOfVertexNormals.get(normIdx - 1);
			nx = (float) norm[0];
			ny = (float) norm[1];
			nz = (float) norm[2];
			dedupNormIdx = normIdx;
		} else {
			nx = flatNx;
			ny = flatNy;
			nz = flatNz;
			// Negative face-scoped key prevents merging vertices from differently oriented flat-shaded faces.
			dedupNormIdx = -faceIndex - 1;
		}

		float u = 0f;
		float v = 0f;
		if (texIdx > 0 && texIdx <= file.setOfVertexTextures.size()) {
			final double[] tex = file.setOfVertexTextures.get(texIdx - 1);
			u = (float) tex[0];
			double tv = tex[1];
			if (1d >= tv && -tv <= 0d) {
				tv = 1d - tv;
			} else {
				tv = Math.abs(tv);
			}
			v = (float) tv;
		}

		return builder.addVertex(posIdx, dedupNormIdx, texIdx, (float) pos[0], (float) pos[1], (float) pos[2], nx, ny,
				nz, u, v);
	}

	private static double[] computeFaceNormal(final GamaObjFile file, final int[] faceVerts) {
		int valid0 = -1;
		int valid1 = -1;
		int valid2 = -1;
		for (final int idx : faceVerts) {
			if (idx <= 0 || idx > file.setOfVertex.size()) continue;
			if (valid0 < 0) {
				valid0 = idx - 1;
			} else if (valid1 < 0) {
				valid1 = idx - 1;
			} else {
				valid2 = idx - 1;
				break;
			}
		}
		if (valid2 < 0) return new double[] { 0d, 0d, 1d };
		final double[] p0 = file.setOfVertex.get(valid0);
		final double[] p1 = file.setOfVertex.get(valid1);
		final double[] p2 = file.setOfVertex.get(valid2);
		final double e1x = p1[0] - p0[0];
		final double e1y = p1[1] - p0[1];
		final double e1z = p1[2] - p0[2];
		final double e2x = p2[0] - p0[0];
		final double e2y = p2[1] - p0[1];
		final double e2z = p2[2] - p0[2];
		final double nx = e1y * e2z - e1z * e2y;
		final double ny = e1z * e2x - e1x * e2z;
		final double nz = e1x * e2y - e1y * e2x;
		final double len = Math.sqrt(nx * nx + ny * ny + nz * nz);
		if (len <= 1e-12 || !Double.isFinite(len)) return new double[] { 0d, 0d, 1d };
		return new double[] { nx / len, ny / len, nz / len };
	}

	private static int clampByte(final float value) {
		return Math.clamp(Math.round(value), 0, 255);
	}
}
