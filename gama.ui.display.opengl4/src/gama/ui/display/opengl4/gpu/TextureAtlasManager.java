/*******************************************************************************************************
 *
 * TextureAtlasManager.java, in gama.ui.display.opengl4, is part of the source code of the GAMA modeling and
 * simulation platform (v.2025-03).
 *
 * (c) 2007-2026 UMI 209 UMMISCO IRD/SU & Partners (IRIT, MIAT, ESPACE-DEV, CTU)
 *
 * Visit https://github.com/gama-platform/gama for license information and contacts.
 *
 ********************************************************************************************************/
package gama.ui.display.opengl4.gpu;

import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.nio.IntBuffer;
import java.util.ArrayDeque;
import java.util.Deque;
import java.util.HashMap;
import java.util.Iterator;
import java.util.Map;

import com.jogamp.opengl.GL;
import com.jogamp.opengl.GL2ES3;
import com.jogamp.opengl.GL2GL3;
import com.jogamp.opengl.GL4;

import gama.ui.display.opengl4.protocol.AssetUpload;

/**
 * Manages all OpenGL 4.1 Core textures for the standalone renderer with zero AWT/SWT dependencies.
 *
 * <p>
 * Small static non-repeating icons ({@code <= 256×256}) are shelf-packed with a 1-pixel extruded border into a
 * {@value #ATLAS_SIZE}×{@value #ATLAS_SIZE}×{@value #ATLAS_MAX_LAYERS} {@code GL_TEXTURE_2D_ARRAY} to avoid bilinear
 * bleeding. Deleted atlas slots are reclaimed per layer as soon as that layer becomes empty; if all atlas layers fill
 * up, additional icons overflow gracefully to the dedicated recycled {@code GL_TEXTURE_2D} pool (capped at
 * {@value #POOL_MAX_COUNT} entries / 64 MiB). When constructed without a {@link GL4StateTracker}, callers must invoke
 * {@link GL4StateTracker#resetAfterExternalDraw()} after uploads.
 * </p>
 */
public final class TextureAtlasManager {

	/** Width and height in texels of each sprite atlas array layer. */
	public static final int ATLAS_SIZE = 2048;

	/** Maximum number of layers in the {@code GL_TEXTURE_2D_ARRAY} sprite atlas. */
	public static final int ATLAS_MAX_LAYERS = 8;

	/** Maximum width or height eligible for packing into the sprite atlas. */
	public static final int ATLAS_ICON_MAX_DIM = 256;

	/** 1-pixel extruded gutter on each edge of an atlas entry to prevent bilinear bleed. */
	public static final int ATLAS_GUTTER = 1;

	/** Maximum retained byte budget for idle pooled {@code GL_TEXTURE_2D} objects (64 MiB). */
	public static final long POOL_MAX_BYTES = 64L * 1024L * 1024L;

	/** Maximum number of idle pooled {@code GL_TEXTURE_2D} objects. */
	public static final int POOL_MAX_COUNT = 16;

	/**
	 * Immutable handle describing a resident texture or sprite-atlas sub-rectangle.
	 */
	public record TextureHandle(int glTextureId, int target, float u0, float v0, float uScale, float vScale,
			int atlasLayer, boolean isAtlas, int width, int height) {
	}

	private static final class AtlasRegion {
		final int slotX;
		final int slotY;
		final int layer;
		final int width;
		final int height;
		final TextureHandle handle;

		AtlasRegion(final int slotX, final int slotY, final int layer, final int width, final int height,
				final TextureHandle handle) {
			this.slotX = slotX;
			this.slotY = slotY;
			this.layer = layer;
			this.width = width;
			this.height = height;
			this.handle = handle;
		}
	}

	private static final class ShelfLayer {
		int cursorX;
		int cursorY;
		int shelfHeight;

		void reset() {
			cursorX = 0;
			cursorY = 0;
			shelfHeight = 0;
		}
	}

	private static final class PooledTexture {
		final int glId;
		final int width;
		final int height;
		final long bytes;

		PooledTexture(final int glId, final int width, final int height) {
			this.glId = glId;
			this.width = width;
			this.height = height;
			this.bytes = (long) width * height * Integer.BYTES;
		}
	}

	private static final class ActiveEntry {
		final TextureHandle handle;
		final AtlasRegion atlasRegion; // non-null when packed in the sprite atlas
		final PooledTexture dedicated; // non-null when backed by a dedicated GL_TEXTURE_2D

		ActiveEntry(final TextureHandle handle, final AtlasRegion atlasRegion, final PooledTexture dedicated) {
			this.handle = handle;
			this.atlasRegion = atlasRegion;
			this.dedicated = dedicated;
		}
	}

	private final GL4StateTracker stateTracker;
	private final Map<Integer, ActiveEntry> activeTextures = new HashMap<>();
	private final Deque<PooledTexture> pool = new ArrayDeque<>();
	private final ShelfLayer[] shelves = new ShelfLayer[ATLAS_MAX_LAYERS];
	private final int[] layerActiveCounts = new int[ATLAS_MAX_LAYERS];
	private final int[] singleId = new int[1];

	private int neutralTextureId;
	private TextureHandle neutralHandle;
	private int atlasTextureId;
	private boolean atlasAllocated;
	private long poolBytes;
	private float maxAnisotropy = 1f;
	private boolean initialized;

	private ByteBuffer uploadScratchBytes;
	private IntBuffer uploadScratchInts;

	/**
	 * Creates a texture manager without a bound {@link GL4StateTracker}. Callers using a tracker must call
	 * {@link GL4StateTracker#resetAfterExternalDraw()} after initialization or uploads.
	 */
	public TextureAtlasManager() {
		this(null);
	}

	/**
	 * Creates a texture manager that routes texture binds through {@code stateTracker} on texture unit 0.
	 *
	 * @param stateTracker
	 *            optional per-context GL state tracker
	 */
	public TextureAtlasManager(final GL4StateTracker stateTracker) {
		this.stateTracker = stateTracker;
		for (int i = 0; i < ATLAS_MAX_LAYERS; i++) {
			shelves[i] = new ShelfLayer();
		}
	}

	/**
	 * Queries anisotropy limits once, creates the 1×1 opaque white neutral {@code GL_TEXTURE_2D}, and initializes a
	 * tiny valid 1×1×1 white placeholder for the {@code GL_TEXTURE_2D_ARRAY} sampler until the first icon is packed.
	 *
	 * @param gl
	 *            current GL4 context
	 */
	public void initialize(final GL4 gl) {
		if (initialized) return;

		maxAnisotropy = 1f;
		if (gl.isExtensionAvailable("GL_EXT_texture_filter_anisotropic")) {
			final float[] maxBuf = new float[1];
			gl.glGetFloatv(GL.GL_MAX_TEXTURE_MAX_ANISOTROPY_EXT, maxBuf, 0);
			if (Float.isFinite(maxBuf[0]) && maxBuf[0] >= 1f) {
				maxAnisotropy = maxBuf[0];
			}
		}

		final IntBuffer whitePixel = acquireScratchInts(1);
		whitePixel.clear();
		whitePixel.put(0xFFFFFFFF);
		whitePixel.flip();

		gl.glGenTextures(1, singleId, 0);
		neutralTextureId = singleId[0];
		bindTexture(gl, GL.GL_TEXTURE_2D, neutralTextureId);
		gl.glTexParameteri(GL.GL_TEXTURE_2D, GL.GL_TEXTURE_MIN_FILTER, GL.GL_LINEAR);
		gl.glTexParameteri(GL.GL_TEXTURE_2D, GL.GL_TEXTURE_MAG_FILTER, GL.GL_LINEAR);
		gl.glTexParameteri(GL.GL_TEXTURE_2D, GL.GL_TEXTURE_WRAP_S, GL.GL_CLAMP_TO_EDGE);
		gl.glTexParameteri(GL.GL_TEXTURE_2D, GL.GL_TEXTURE_WRAP_T, GL.GL_CLAMP_TO_EDGE);
		gl.glTexImage2D(GL.GL_TEXTURE_2D, 0, GL.GL_RGBA8, 1, 1, 0, GL.GL_BGRA, GL2GL3.GL_UNSIGNED_INT_8_8_8_8_REV,
				whitePixel);
		neutralHandle = new TextureHandle(neutralTextureId, GL.GL_TEXTURE_2D, 0f, 0f, 1f, 1f, 0, false, 1, 1);

		// Keep a 1×1×1 white array until the first icon triggers allocating the 2048×2048×8 atlas pages.
		whitePixel.rewind();
		gl.glGenTextures(1, singleId, 0);
		atlasTextureId = singleId[0];
		bindTexture(gl, GL2ES3.GL_TEXTURE_2D_ARRAY, atlasTextureId);
		gl.glTexParameteri(GL2ES3.GL_TEXTURE_2D_ARRAY, GL.GL_TEXTURE_MIN_FILTER, GL.GL_LINEAR);
		gl.glTexParameteri(GL2ES3.GL_TEXTURE_2D_ARRAY, GL.GL_TEXTURE_MAG_FILTER, GL.GL_LINEAR);
		gl.glTexParameteri(GL2ES3.GL_TEXTURE_2D_ARRAY, GL.GL_TEXTURE_WRAP_S, GL.GL_CLAMP_TO_EDGE);
		gl.glTexParameteri(GL2ES3.GL_TEXTURE_2D_ARRAY, GL.GL_TEXTURE_WRAP_T, GL.GL_CLAMP_TO_EDGE);
		gl.glTexImage3D(GL2ES3.GL_TEXTURE_2D_ARRAY, 0, GL.GL_RGBA8, 1, 1, 1, 0, GL.GL_BGRA,
				GL2GL3.GL_UNSIGNED_INT_8_8_8_8_REV, whitePixel);
		atlasAllocated = false;

		initialized = true;
	}

	/**
	 * Uploads or updates a BGRA texture asset either inside the sprite atlas array (for small static non-repeating
	 * icons) or as a dedicated pooled {@code GL_TEXTURE_2D}.
	 *
	 * @param gl
	 *            current GL4 context
	 * @param asset
	 *            texture asset payload
	 * @return handle pointing to the uploaded texture or atlas sub-rectangle
	 */
	public TextureHandle uploadAsset(final GL4 gl, final AssetUpload.TextureAsset asset) {
		if (!initialized) {
			initialize(gl);
		}
		if (asset == null || asset.width() <= 0 || asset.height() <= 0 || asset.bgraPixels() == null) {
			return neutralHandle;
		}
		final int w = asset.width();
		final int h = asset.height();
		if (asset.bgraPixels().length < (long) w * h) {
			return neutralHandle;
		}

		final boolean atlasEligible = w <= ATLAS_ICON_MAX_DIM && h <= ATLAS_ICON_MAX_DIM && !asset.repeating()
				&& !asset.volatileTex();
		final ActiveEntry existing = activeTextures.get(asset.assetId());

		// Fast path: update matching atlas slot or dedicated texture in place without reallocating storage.
		if (existing != null) {
			if (atlasEligible && existing.atlasRegion != null && existing.atlasRegion.width == w
					&& existing.atlasRegion.height == h) {
				uploadAtlasRegion(gl, existing.atlasRegion.slotX, existing.atlasRegion.slotY,
						existing.atlasRegion.layer, w, h, asset.bgraPixels());
				return existing.handle;
			}
			if (!atlasEligible && existing.dedicated != null && existing.dedicated.width == w
					&& existing.dedicated.height == h) {
				uploadDedicatedPixels(gl, existing.dedicated.glId, w, h, asset.bgraPixels(), asset.smooth(),
						asset.repeating(), false);
				return existing.handle;
			}
			releaseAsset(gl, asset.assetId());
		}

		if (atlasEligible) {
			final AtlasRegion region = allocateAtlasRegion(gl, w, h);
			if (region != null) {
				uploadAtlasRegion(gl, region.slotX, region.slotY, region.layer, w, h, asset.bgraPixels());
				activeTextures.put(asset.assetId(), new ActiveEntry(region.handle, region, null));
				layerActiveCounts[region.layer]++;
				return region.handle;
			}
		}

		// Dedicated pooled GL_TEXTURE_2D (large, repeating, volatile, or atlas overflow fallback).
		PooledTexture tex = takeFromPool(w, h);
		final boolean isNew = tex == null;
		if (isNew) {
			gl.glGenTextures(1, singleId, 0);
			tex = new PooledTexture(singleId[0], w, h);
		}
		uploadDedicatedPixels(gl, tex.glId, w, h, asset.bgraPixels(), asset.smooth(), asset.repeating(), isNew);
		final TextureHandle handle = new TextureHandle(tex.glId, GL.GL_TEXTURE_2D, 0f, 0f, 1f, 1f, 0, false, w, h);
		activeTextures.put(asset.assetId(), new ActiveEntry(handle, null, tex));
		return handle;
	}

	/**
	 * Releases the texture for {@code assetId}, returning dedicated textures to the bounded recycle pool and reclaiming
	 * atlas shelves once no atlas icons remain active.
	 */
	public void releaseAsset(final GL4 gl, final int assetId) {
		final ActiveEntry entry = activeTextures.remove(assetId);
		if (entry == null) return;

		if (entry.atlasRegion != null) {
			final int layer = entry.atlasRegion.layer;
			layerActiveCounts[layer] = Math.max(0, layerActiveCounts[layer] - 1);
			if (layerActiveCounts[layer] == 0) {
				shelves[layer].reset();
			}
		} else if (entry.dedicated != null) {
			returnToPool(gl, entry.dedicated);
		}
	}

	/**
	 * Releases all active texture assets (returning dedicated textures to the bounded recycle pool and deleting evicted
	 * entries), clears the active map, and resets all atlas shelves while preserving the neutral white texture, sprite
	 * atlas array, and initialized state.
	 */
	public void releaseAllAssets(final GL4 gl) {
		for (final ActiveEntry entry : activeTextures.values()) {
			if (entry.dedicated != null) {
				returnToPool(gl, entry.dedicated);
			}
		}
		activeTextures.clear();
		for (int i = 0; i < ATLAS_MAX_LAYERS; i++) {
			shelves[i].reset();
			layerActiveCounts[i] = 0;
		}
	}

	/** Returns the texture handle for {@code assetId}, or the 1×1 neutral white handle if missing. */
	public TextureHandle get(final int assetId) {
		if (assetId < 0) return neutralHandle;
		final ActiveEntry entry = activeTextures.get(assetId);
		return entry != null ? entry.handle : neutralHandle;
	}

	/** Returns the 1×1 opaque white neutral {@code GL_TEXTURE_2D} handle. */
	public int getNeutralTextureId() { return neutralTextureId; }

	/** Returns the {@code GL_TEXTURE_2D_ARRAY} sprite atlas texture handle. */
	public int getAtlasTextureArrayId() { return atlasTextureId; }

	/** Returns the number of active texture assets (atlas and dedicated). */
	public int getTextureCount() { return activeTextures.size(); }

	/**
	 * Deletes all active dedicated textures, pooled textures, the sprite atlas array, and the neutral texture.
	 */
	public void dispose(final GL4 gl) {
		if (gl != null) {
			for (final ActiveEntry entry : activeTextures.values()) {
				if (entry.dedicated != null) {
					deleteTexture(gl, entry.dedicated.glId);
				}
			}
			for (final PooledTexture pooled : pool) {
				deleteTexture(gl, pooled.glId);
			}
			deleteTexture(gl, atlasTextureId);
			deleteTexture(gl, neutralTextureId);
		}
		activeTextures.clear();
		pool.clear();
		for (int i = 0; i < ATLAS_MAX_LAYERS; i++) {
			shelves[i].reset();
			layerActiveCounts[i] = 0;
		}
		neutralTextureId = 0;
		neutralHandle = null;
		atlasTextureId = 0;
		atlasAllocated = false;
		poolBytes = 0L;
		initialized = false;
		uploadScratchBytes = null;
		uploadScratchInts = null;
	}

	private AtlasRegion allocateAtlasRegion(final GL4 gl, final int width, final int height) {
		ensureAtlasAllocated(gl);
		final int slotW = width + ATLAS_GUTTER * 2;
		final int slotH = height + ATLAS_GUTTER * 2;

		for (int layer = 0; layer < ATLAS_MAX_LAYERS; layer++) {
			final ShelfLayer shelf = shelves[layer];
			if (shelf.cursorX + slotW > ATLAS_SIZE) {
				shelf.cursorX = 0;
				shelf.cursorY += shelf.shelfHeight;
				shelf.shelfHeight = 0;
			}
			if (shelf.cursorY + slotH <= ATLAS_SIZE) {
				final int slotX = shelf.cursorX;
				final int slotY = shelf.cursorY;
				shelf.cursorX += slotW;
				if (slotH > shelf.shelfHeight) {
					shelf.shelfHeight = slotH;
				}
				final float invSize = 1f / ATLAS_SIZE;
				final float u0 = (slotX + ATLAS_GUTTER) * invSize;
				final float v0 = (slotY + ATLAS_GUTTER) * invSize;
				final float uScale = width * invSize;
				final float vScale = height * invSize;
				final TextureHandle handle = new TextureHandle(atlasTextureId, GL2ES3.GL_TEXTURE_2D_ARRAY, u0, v0,
						uScale, vScale, layer, true, width, height);
				return new AtlasRegion(slotX, slotY, layer, width, height, handle);
			}
		}
		return null;
	}

	private void ensureAtlasAllocated(final GL4 gl) {
		if (atlasAllocated) return;
		bindTexture(gl, GL2ES3.GL_TEXTURE_2D_ARRAY, atlasTextureId);
		gl.glTexParameteri(GL2ES3.GL_TEXTURE_2D_ARRAY, GL.GL_TEXTURE_MIN_FILTER, GL.GL_LINEAR);
		gl.glTexParameteri(GL2ES3.GL_TEXTURE_2D_ARRAY, GL.GL_TEXTURE_MAG_FILTER, GL.GL_LINEAR);
		gl.glTexParameteri(GL2ES3.GL_TEXTURE_2D_ARRAY, GL.GL_TEXTURE_WRAP_S, GL.GL_CLAMP_TO_EDGE);
		gl.glTexParameteri(GL2ES3.GL_TEXTURE_2D_ARRAY, GL.GL_TEXTURE_WRAP_T, GL.GL_CLAMP_TO_EDGE);
		// OpenGL 4.1 Core lacks glTexStorage3D (GL 4.2+), so allocate the 8 layers with glTexImage3D.
		gl.glTexImage3D(GL2ES3.GL_TEXTURE_2D_ARRAY, 0, GL.GL_RGBA8, ATLAS_SIZE, ATLAS_SIZE, ATLAS_MAX_LAYERS, 0,
				GL.GL_BGRA, GL2GL3.GL_UNSIGNED_INT_8_8_8_8_REV, null);
		atlasAllocated = true;
	}

	private void uploadAtlasRegion(final GL4 gl, final int slotX, final int slotY, final int layer, final int w,
			final int h, final int[] pixels) {
		final int paddedW = w + ATLAS_GUTTER * 2;
		final int paddedH = h + ATLAS_GUTTER * 2;
		final IntBuffer buf = acquireScratchInts(paddedW * paddedH);
		buf.clear();

		// Extrude 1px edge texels into the gutter so linear filtering never bleeds across neighboring icons.
		for (int dstY = 0; dstY < paddedH; dstY++) {
			final int srcY = Math.clamp(dstY - ATLAS_GUTTER, 0, h - 1);
			final int rowBase = srcY * w;
			buf.put(pixels[rowBase]);
			buf.put(pixels, rowBase, w);
			buf.put(pixels[rowBase + w - 1]);
		}
		buf.flip();

		bindTexture(gl, GL2ES3.GL_TEXTURE_2D_ARRAY, atlasTextureId);
		gl.glTexSubImage3D(GL2ES3.GL_TEXTURE_2D_ARRAY, 0, slotX, slotY, layer, paddedW, paddedH, 1, GL.GL_BGRA,
				GL2GL3.GL_UNSIGNED_INT_8_8_8_8_REV, buf);
	}

	private void uploadDedicatedPixels(final GL4 gl, final int texId, final int w, final int h, final int[] pixels,
			final boolean smooth, final boolean repeating, final boolean allocateStorage) {
		final int count = w * h;
		final IntBuffer buf = acquireScratchInts(count);
		buf.clear();
		buf.put(pixels, 0, count);
		buf.flip();

		bindTexture(gl, GL.GL_TEXTURE_2D, texId);
		final int wrap = repeating ? GL.GL_REPEAT : GL.GL_CLAMP_TO_EDGE;
		gl.glTexParameteri(GL.GL_TEXTURE_2D, GL.GL_TEXTURE_WRAP_S, wrap);
		gl.glTexParameteri(GL.GL_TEXTURE_2D, GL.GL_TEXTURE_WRAP_T, wrap);

		if (smooth) {
			gl.glTexParameteri(GL.GL_TEXTURE_2D, GL.GL_TEXTURE_MIN_FILTER, GL.GL_LINEAR_MIPMAP_LINEAR);
			gl.glTexParameteri(GL.GL_TEXTURE_2D, GL.GL_TEXTURE_MAG_FILTER, GL.GL_LINEAR);
			if (maxAnisotropy > 1f) {
				gl.glTexParameterf(GL.GL_TEXTURE_2D, GL.GL_TEXTURE_MAX_ANISOTROPY_EXT, maxAnisotropy);
			}
		} else {
			gl.glTexParameteri(GL.GL_TEXTURE_2D, GL.GL_TEXTURE_MIN_FILTER, GL.GL_NEAREST);
			gl.glTexParameteri(GL.GL_TEXTURE_2D, GL.GL_TEXTURE_MAG_FILTER, GL.GL_NEAREST);
			if (maxAnisotropy > 1f) {
				// Reset anisotropy so recycled textures previously configured with smooth=true do not retain it.
				gl.glTexParameterf(GL.GL_TEXTURE_2D, GL.GL_TEXTURE_MAX_ANISOTROPY_EXT, 1f);
			}
		}

		if (allocateStorage) {
			gl.glTexImage2D(GL.GL_TEXTURE_2D, 0, GL.GL_RGBA8, w, h, 0, GL.GL_BGRA, GL2GL3.GL_UNSIGNED_INT_8_8_8_8_REV,
					buf);
		} else {
			gl.glTexSubImage2D(GL.GL_TEXTURE_2D, 0, 0, 0, w, h, GL.GL_BGRA, GL2GL3.GL_UNSIGNED_INT_8_8_8_8_REV, buf);
		}

		if (smooth) {
			gl.glGenerateMipmap(GL.GL_TEXTURE_2D);
		}
	}

	private PooledTexture takeFromPool(final int width, final int height) {
		final Iterator<PooledTexture> it = pool.iterator();
		while (it.hasNext()) {
			final PooledTexture candidate = it.next();
			if (candidate.width == width && candidate.height == height) {
				it.remove();
				poolBytes = Math.max(0L, poolBytes - candidate.bytes);
				return candidate;
			}
		}
		return null;
	}

	private void returnToPool(final GL4 gl, final PooledTexture tex) {
		if (tex.bytes > POOL_MAX_BYTES) {
			if (gl != null) {
				deleteTexture(gl, tex.glId);
			}
			return;
		}
		while (pool.size() >= POOL_MAX_COUNT || poolBytes + tex.bytes > POOL_MAX_BYTES) {
			final PooledTexture evicted = pool.pollFirst();
			if (evicted == null) {
				break;
			}
			poolBytes = Math.max(0L, poolBytes - evicted.bytes);
			if (gl != null) {
				deleteTexture(gl, evicted.glId);
			}
		}
		pool.addLast(tex);
		poolBytes += tex.bytes;
	}

	private void deleteTexture(final GL4 gl, final int textureId) {
		if (textureId != 0) {
			singleId[0] = textureId;
			gl.glDeleteTextures(1, singleId, 0);
			if (stateTracker != null) {
				stateTracker.onTextureDeleted(textureId);
			}
		}
	}

	private void bindTexture(final GL4 gl, final int target, final int textureId) {
		if (stateTracker != null && stateTracker.getGL() == gl) {
			stateTracker.bindTexture(0, target, textureId);
		} else {
			gl.glBindTexture(target, textureId);
		}
	}

	private IntBuffer acquireScratchInts(final int count) {
		final int requiredBytes = count * Integer.BYTES;
		if (uploadScratchBytes == null || uploadScratchBytes.capacity() < requiredBytes) {
			final int allocBytes = Math.max(requiredBytes, 64 * 1024);
			uploadScratchBytes = ByteBuffer.allocateDirect(allocBytes).order(ByteOrder.nativeOrder());
			uploadScratchInts = uploadScratchBytes.asIntBuffer();
		}
		return uploadScratchInts;
	}
}
