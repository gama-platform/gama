/*******************************************************************************************************
 *
 * LayerBuilder.java, in gama.ui.display.opengl4, is part of the source code of the GAMA modeling and simulation
 * platform (v.2025-03).
 *
 * (c) 2007-2026 UMI 209 UMMISCO IRD/SU & Partners (IRIT, MIAT, ESPACE-DEV, CTU)
 *
 * Visit https://github.com/gama-platform/gama for license information and contacts.
 *
 ********************************************************************************************************/
package gama.ui.display.opengl4.producer;

import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import org.joml.Matrix4f;

import gama.api.ui.layers.IDrawingAttributes;
import gama.ui.display.opengl4.gpu.VertexLayouts;
import gama.ui.display.opengl4.protocol.Chart3DScene;
import gama.ui.display.opengl4.protocol.LayerPacket;

/**
 * Reusable flat-array staging buffer collecting draw calls for a single layer between {@code beginDrawingLayer} and
 * {@code endDrawingLayer}.
 *
 * <p>
 * Steady-state frames reuse all backing primitive arrays via count resets instead of reallocating buffers. When a
 * non-null {@code releaseCallback} is supplied to {@link #buildPacket}, backing arrays are transferred zero-copy into
 * the resulting {@link LayerPacket} and must remain untouched until that callback returns this builder to its pool.
 * </p>
 */
public final class LayerBuilder {

	private static final LayerPacket.InstanceBucket[] EMPTY_INSTANCES = new LayerPacket.InstanceBucket[0];
	private static final LayerPacket.MeshBatch[] EMPTY_MESHES = new LayerPacket.MeshBatch[0];
	private static final LayerPacket.PolylineBatch[] EMPTY_POLYLINES = new LayerPacket.PolylineBatch[0];
	private static final LayerPacket.Sdf2DBatch[] EMPTY_SDF = new LayerPacket.Sdf2DBatch[0];
	private static final LayerPacket.FieldData[] EMPTY_FIELDS = new LayerPacket.FieldData[0];
	private static final LayerPacket.TextCommand[] EMPTY_TEXTS = new LayerPacket.TextCommand[0];
	private static final LayerPacket.ImageQuad[] EMPTY_IMAGES = new LayerPacket.ImageQuad[0];

	private static final int MAX_RETAINED_BUCKETS = 256;

	private static final class InstanceKey {
		int meshAssetId;
		int builtInMeshId;
		int textureAssetId;
		int altTextureAssetId;
		boolean transparent;
		boolean usesAtlasUv;

		InstanceKey() {}

		InstanceKey(final int meshAssetId, final int builtInMeshId, final int textureAssetId,
				final int altTextureAssetId, final boolean transparent, final boolean usesAtlasUv) {
			set(meshAssetId, builtInMeshId, textureAssetId, altTextureAssetId, transparent, usesAtlasUv);
		}

		InstanceKey set(final int meshAssetId, final int builtInMeshId, final int textureAssetId,
				final int altTextureAssetId, final boolean transparent, final boolean usesAtlasUv) {
			this.meshAssetId = meshAssetId;
			this.builtInMeshId = builtInMeshId;
			this.textureAssetId = textureAssetId;
			this.altTextureAssetId = altTextureAssetId;
			this.transparent = transparent;
			this.usesAtlasUv = usesAtlasUv;
			return this;
		}

		boolean matches(final int meshAssetId, final int builtInMeshId, final int textureAssetId,
				final int altTextureAssetId, final boolean transparent, final boolean usesAtlasUv) {
			return this.meshAssetId == meshAssetId && this.builtInMeshId == builtInMeshId
					&& this.textureAssetId == textureAssetId && this.altTextureAssetId == altTextureAssetId
					&& this.transparent == transparent && this.usesAtlasUv == usesAtlasUv;
		}

		@Override
		public boolean equals(final Object o) {
			if (this == o) return true;
			if (!(o instanceof InstanceKey other)) return false;
			return meshAssetId == other.meshAssetId && builtInMeshId == other.builtInMeshId
					&& textureAssetId == other.textureAssetId && altTextureAssetId == other.altTextureAssetId
					&& transparent == other.transparent && usesAtlasUv == other.usesAtlasUv;
		}

		@Override
		public int hashCode() {
			int h = meshAssetId;
			h = 31 * h + builtInMeshId;
			h = 31 * h + textureAssetId;
			h = 31 * h + altTextureAssetId;
			h = 31 * h + (transparent ? 1231 : 1237);
			h = 31 * h + (usesAtlasUv ? 1231 : 1237);
			return h;
		}
	}

	private static final class InstanceBucketBuilder {
		final int meshAssetId;
		final int builtInMeshId;
		final int textureAssetId;
		final int altTextureAssetId;
		final boolean transparent;
		final boolean usesAtlasUv;
		float[] data = new float[64 * VertexLayouts.INSTANCE_STRIDE_FLOATS];
		int count;

		InstanceBucketBuilder(final int meshAssetId, final int builtInMeshId, final int textureAssetId,
				final int altTextureAssetId, final boolean transparent, final boolean usesAtlasUv) {
			this.meshAssetId = meshAssetId;
			this.builtInMeshId = builtInMeshId;
			this.textureAssetId = textureAssetId;
			this.altTextureAssetId = altTextureAssetId;
			this.transparent = transparent;
			this.usesAtlasUv = usesAtlasUv;
		}

		void ensureCapacity(final int neededInstances) {
			final int neededFloats = neededInstances * VertexLayouts.INSTANCE_STRIDE_FLOATS;
			if (neededFloats <= data.length) return;
			data = Arrays.copyOf(data, Math.max(neededFloats, data.length * 2));
		}

		LayerPacket.InstanceBucket toBucket(final boolean copy) {
			final int usedFloats = count * VertexLayouts.INSTANCE_STRIDE_FLOATS;
			return new LayerPacket.InstanceBucket(meshAssetId, builtInMeshId, textureAssetId, altTextureAssetId,
					transparent, usesAtlasUv, copy ? Arrays.copyOf(data, usedFloats) : data, count);
		}
	}

	private static final class MeshBucketBuilder {
		final int textureAssetId;
		final boolean transparent;
		final boolean lit;
		final boolean textured;
		final boolean premultiplyTex;
		final boolean castShadow;
		ByteBuffer vertices = ByteBuffer.allocate(256 * VertexLayouts.MESH_STRIDE).order(ByteOrder.nativeOrder());
		int vertexCount;
		int[] indices = new int[512];
		int indexCount;
		int[] pickIds = new int[256];
		boolean hasPickIds;

		MeshBucketBuilder(final int textureAssetId, final boolean transparent, final boolean lit,
				final boolean textured, final boolean premultiplyTex, final boolean castShadow) {
			this.textureAssetId = textureAssetId;
			this.transparent = transparent;
			this.lit = lit;
			this.textured = textured;
			this.premultiplyTex = premultiplyTex;
			this.castShadow = castShadow;
		}

		void ensureVertexCapacity(final int neededVerts) {
			final int neededBytes = neededVerts * VertexLayouts.MESH_STRIDE;
			if (neededBytes > vertices.capacity()) {
				final int newCap = Math.max(neededBytes, vertices.capacity() * 2);
				final ByteBuffer grown = ByteBuffer.allocate(newCap).order(ByteOrder.nativeOrder());
				grown.put(vertices.array(), 0, vertexCount * VertexLayouts.MESH_STRIDE);
				vertices = grown;
			}
			if (neededVerts > pickIds.length) {
				pickIds = Arrays.copyOf(pickIds, Math.max(neededVerts, pickIds.length * 2));
			}
		}

		void ensureIndexCapacity(final int neededIndices) {
			if (neededIndices <= indices.length) return;
			indices = Arrays.copyOf(indices, Math.max(neededIndices, indices.length * 2));
		}

		void reset() {
			vertices.clear();
			vertexCount = 0;
			indexCount = 0;
			hasPickIds = false;
		}

		LayerPacket.MeshBatch toBatch(final boolean copy) {
			final byte[] vBytes = copy ? Arrays.copyOf(vertices.array(), vertexCount * VertexLayouts.MESH_STRIDE)
					: vertices.array();
			final int[] iArr = copy ? Arrays.copyOf(indices, indexCount) : indices;
			final int[] pArr = hasPickIds ? (copy ? Arrays.copyOf(pickIds, vertexCount) : pickIds) : null;
			return new LayerPacket.MeshBatch(textureAssetId, transparent, lit, textured, premultiplyTex, castShadow,
					vBytes, vertexCount, iArr, indexCount, pArr);
		}
	}

	private static final class PolylineBucketBuilder {
		final boolean transparent;
		final boolean worldSpaceWidth;
		float[] data = new float[64 * VertexLayouts.POLYLINE_STRIDE_FLOATS];
		int count;

		PolylineBucketBuilder(final boolean transparent, final boolean worldSpaceWidth) {
			this.transparent = transparent;
			this.worldSpaceWidth = worldSpaceWidth;
		}

		void ensureCapacity(final int neededSegments) {
			final int neededFloats = neededSegments * VertexLayouts.POLYLINE_STRIDE_FLOATS;
			if (neededFloats <= data.length) return;
			data = Arrays.copyOf(data, Math.max(neededFloats, data.length * 2));
		}

		LayerPacket.PolylineBatch toBatch(final boolean copy) {
			final int usedFloats = count * VertexLayouts.POLYLINE_STRIDE_FLOATS;
			return new LayerPacket.PolylineBatch(transparent, worldSpaceWidth,
					copy ? Arrays.copyOf(data, usedFloats) : data, count);
		}
	}

	private static final class SdfBucketBuilder {
		final boolean transparent;
		float[] data = new float[64 * VertexLayouts.SDF2D_STRIDE_FLOATS];
		int count;

		SdfBucketBuilder(final boolean transparent) {
			this.transparent = transparent;
		}

		void ensureCapacity(final int neededQuads) {
			final int neededFloats = neededQuads * VertexLayouts.SDF2D_STRIDE_FLOATS;
			if (neededFloats <= data.length) return;
			data = Arrays.copyOf(data, Math.max(neededFloats, data.length * 2));
		}

		LayerPacket.Sdf2DBatch toBatch(final boolean copy) {
			final int usedFloats = count * VertexLayouts.SDF2D_STRIDE_FLOATS;
			return new LayerPacket.Sdf2DBatch(transparent, copy ? Arrays.copyOf(data, usedFloats) : data, count);
		}
	}

	private final Map<InstanceKey, InstanceBucketBuilder> instanceBuckets = new LinkedHashMap<>();
	private final InstanceKey scratchInstKey = new InstanceKey();
	private final InstanceKey lastInstKey = new InstanceKey();
	private InstanceBucketBuilder lastInstBucket;

	private final Map<Long, MeshBucketBuilder> meshBuckets = new HashMap<>();
	private final List<MeshBucketBuilder> orderedMeshRuns = new ArrayList<>();
	private int orderedMeshRunCount;
	private long lastMeshKey = Long.MIN_VALUE;
	private MeshBucketBuilder lastMeshBucket;

	private final PolylineBucketBuilder[] polylineBuckets = {
			new PolylineBucketBuilder(false, false),
			new PolylineBucketBuilder(true, false),
			new PolylineBucketBuilder(false, true),
			new PolylineBucketBuilder(true, true)
	};

	private final SdfBucketBuilder[] sdfBuckets = {
			new SdfBucketBuilder(false),
			new SdfBucketBuilder(true)
	};

	private final List<LayerPacket.FieldData> fields = new ArrayList<>();
	private final List<LayerPacket.TextCommand> texts = new ArrayList<>();
	private final List<LayerPacket.ImageQuad> imageQuads = new ArrayList<>();
	private Chart3DScene chart3D;

	/** Attaches an optional interactive 3D chart payload to the current layer revision. */
	public void setChart3D(final Chart3DScene scene) { this.chart3D = scene; }
	private final PickTable pickTable = new PickTable();

	private boolean selectable;
	private boolean preserveDrawOrder;

	/** Packs instance bucket state into a collision-free 64-bit key (up to 2^29 mesh and texture assets). */
	public static long instanceBucketKey(final int meshAssetId, final int builtInMeshId, final int textureAssetId,
			final boolean transparent, final boolean usesAtlasUv) {
		final long builtIn = builtInMeshId & 0xFL;
		final long mesh = Math.max(0, meshAssetId) & 0x1FFFFFFFL;
		final long tex = Math.max(0, textureAssetId) & 0x1FFFFFFFL;
		return builtIn
				| (transparent ? (1L << 4) : 0L)
				| (usesAtlasUv ? (1L << 5) : 0L)
				| (mesh << 6)
				| (tex << 35);
	}

	/** Packs merged triangle mesh batch state into a 64-bit key (shadow casting enabled). */
	public static long meshBucketKey(final int textureAssetId, final boolean transparent, final boolean lit,
			final boolean textured, final boolean premultiplyTex) {
		return meshBucketKey(textureAssetId, transparent, lit, textured, premultiplyTex, true);
	}

	/** Packs merged triangle mesh batch state into a 64-bit key. */
	public static long meshBucketKey(final int textureAssetId, final boolean transparent, final boolean lit,
			final boolean textured, final boolean premultiplyTex, final boolean castShadow) {
		final long tex = Math.max(0, textureAssetId) & 0x07FFFFFFFFFFFFFFL;
		return (transparent ? 1L : 0L)
				| (lit ? (1L << 1) : 0L)
				| (textured ? (1L << 2) : 0L)
				| (premultiplyTex ? (1L << 3) : 0L)
				| (castShadow ? (1L << 4) : 0L)
				| (tex << 5);
	}

	/** Sets whether {@link #registerPick(IDrawingAttributes)} allocates pick IDs for this layer. */
	public void setSelectable(final boolean selectable) { this.selectable = selectable; }

	/** Returns whether picking is enabled for this layer. */
	public boolean isSelectable() { return selectable; }

	/**
	 * Enables strict painter's draw-order preservation for 2D screen/overlay layers (which render unlit with depth
	 * testing disabled), preventing opaque and translucent shapes from being reordered across hash buckets.
	 */
	public void setPreserveDrawOrder(final boolean preserveDrawOrder) { this.preserveDrawOrder = preserveDrawOrder; }

	/** Returns whether this layer preserves exact GAML submission order across opaque and translucent shapes. */
	public boolean isPreserveDrawOrder() { return preserveDrawOrder; }

	/** Registers a pick target if selectable and returns its 1-based local pick ID (or {@code 0}). */
	public int registerPick(final IDrawingAttributes attributes) {
		return selectable ? pickTable.register(attributes) : 0;
	}

	/** Returns this builder's mutable {@link PickTable}. */
	public PickTable getPickTable() { return pickTable; }

	/**
	 * Appends one 80-byte (20-float) instanced mesh record matching {@link VertexLayouts#INSTANCE_STRIDE} without an
	 * alternate lateral texture.
	 */
	public void addInstance(final int meshAssetId, final int builtInMeshId, final int textureAssetId,
			final boolean transparent, final boolean usesAtlasUv, final Matrix4f model, final int fillRgba,
			final int haloRgba, final float haloWidthPx, final float glow, final int flags, final int pickId,
			final float u0, final float v0, final float uScale, final float vScale) {
		addInstance(meshAssetId, builtInMeshId, textureAssetId, 0, transparent, usesAtlasUv, model, fillRgba, haloRgba,
				haloWidthPx, glow, flags, pickId, u0, v0, uScale, vScale);
	}

	/**
	 * Appends one 80-byte (20-float) instanced mesh record matching {@link VertexLayouts#INSTANCE_STRIDE}, supporting
	 * separate primary ({@code textureAssetId}) and lateral/side ({@code altTextureAssetId}) textures for multi-part
	 * primitives such as boxes, cylinders, cones, and pyramids.
	 */
	public void addInstance(final int meshAssetId, final int builtInMeshId, final int textureAssetId,
			final int altTextureAssetId, final boolean transparent, final boolean usesAtlasUv, final Matrix4f model,
			final int fillRgba, final int haloRgba, final float haloWidthPx, final float glow, final int flags,
			final int pickId, final float u0, final float v0, final float uScale, final float vScale) {
		final int normalizedMesh = Math.max(0, meshAssetId);
		final int normalizedTex = Math.max(0, textureAssetId);
		final int normalizedAltTex = Math.max(0, altTextureAssetId);
		final boolean effectiveTransparent = !preserveDrawOrder && transparent;
		InstanceBucketBuilder bucket = lastInstBucket;
		if (bucket == null || !lastInstKey.matches(normalizedMesh, builtInMeshId, normalizedTex, normalizedAltTex,
				effectiveTransparent, usesAtlasUv)) {
			scratchInstKey.set(normalizedMesh, builtInMeshId, normalizedTex, normalizedAltTex, effectiveTransparent,
					usesAtlasUv);
			bucket = instanceBuckets.get(scratchInstKey);
			if (bucket == null) {
				bucket = new InstanceBucketBuilder(normalizedMesh, builtInMeshId, normalizedTex, normalizedAltTex,
						effectiveTransparent, usesAtlasUv);
				instanceBuckets.put(new InstanceKey(normalizedMesh, builtInMeshId, normalizedTex, normalizedAltTex,
						effectiveTransparent, usesAtlasUv), bucket);
			}
			lastInstKey.set(normalizedMesh, builtInMeshId, normalizedTex, normalizedAltTex, effectiveTransparent,
					usesAtlasUv);
			lastInstBucket = bucket;
		}

		bucket.ensureCapacity(bucket.count + 1);
		final float[] out = bucket.data;
		final int base = bucket.count * VertexLayouts.INSTANCE_STRIDE_FLOATS;

		// Store affine 3x4 row-major transform so GLSL computes dot(row, vec4(pos, 1.0)).
		out[base] = model.m00();
		out[base + 1] = model.m10();
		out[base + 2] = model.m20();
		out[base + 3] = model.m30();

		out[base + 4] = model.m01();
		out[base + 5] = model.m11();
		out[base + 6] = model.m21();
		out[base + 7] = model.m31();

		out[base + 8] = model.m02();
		out[base + 9] = model.m12();
		out[base + 10] = model.m22();
		out[base + 11] = model.m32();

		out[base + 12] = Float.intBitsToFloat(fillRgba);
		out[base + 13] = Float.intBitsToFloat(haloRgba);
		out[base + 14] = Float.intBitsToFloat(VertexLayouts.packHalf2(haloWidthPx, glow));
		out[base + 15] = Float.intBitsToFloat((flags & ~VertexLayouts.PICK_ID_MASK) | (pickId & VertexLayouts.PICK_ID_MASK));

		out[base + 16] = u0;
		out[base + 17] = v0;
		out[base + 18] = uScale;
		out[base + 19] = vScale;
		bucket.count++;
	}

	/**
	 * Appends one packed 24-byte vertex to the merged mesh bucket identified by {@code bucketKey} and returns its
	 * bucket-local vertex index.
	 */
	public int addMeshVertex(final long bucketKey, final float x, final float y, final float z, final float nx,
			final float ny, final float nz, final int rgba8, final float u, final float v, final int pickId) {
		final MeshBucketBuilder bucket = getOrCreateMeshBucket(bucketKey);
		bucket.ensureVertexCapacity(bucket.vertexCount + 1);
		final int index = bucket.vertexCount++;
		bucket.vertices.position(index * VertexLayouts.MESH_STRIDE);
		VertexLayouts.writeMeshVertex(bucket.vertices, x, y, z, nx, ny, nz, rgba8, u, v);
		final int maskedPick = pickId & VertexLayouts.PICK_ID_MASK;
		bucket.pickIds[index] = maskedPick;
		if (maskedPick != 0) {
			bucket.hasPickIds = true;
		}
		return index;
	}

	/** Appends one indexed triangle to the merged mesh bucket identified by {@code bucketKey}. */
	public void addMeshTriangle(final long bucketKey, final int i0, final int i1, final int i2) {
		final MeshBucketBuilder bucket = getOrCreateMeshBucket(bucketKey);
		bucket.ensureIndexCapacity(bucket.indexCount + 3);
		bucket.indices[bucket.indexCount++] = i0;
		bucket.indices[bucket.indexCount++] = i1;
		bucket.indices[bucket.indexCount++] = i2;
	}

	/**
	 * Appends one 64-byte (16-float) polyline segment matching {@link VertexLayouts#POLYLINE_STRIDE}.
	 */
	public void addPolylineSegment(final boolean transparent, final boolean worldSpaceWidth, final float prevX,
			final float prevY, final float prevZ, final float ax, final float ay, final float az, final float bx,
			final float by, final float bz, final float nextX, final float nextY, final float nextZ, final int rgba8,
			final float widthPx, final float distA, final int cap, final int join, final int style,
			final boolean hasPrev, final boolean hasNext, final int pickId) {
		final int bucketIdx = ((!preserveDrawOrder && transparent) ? 1 : 0) | (worldSpaceWidth ? 2 : 0);
		final PolylineBucketBuilder bucket = polylineBuckets[bucketIdx];
		bucket.ensureCapacity(bucket.count + 1);
		final float[] out = bucket.data;
		final int base = bucket.count * VertexLayouts.POLYLINE_STRIDE_FLOATS;

		out[base] = prevX;
		out[base + 1] = prevY;
		out[base + 2] = prevZ;

		out[base + 3] = ax;
		out[base + 4] = ay;
		out[base + 5] = az;

		out[base + 6] = bx;
		out[base + 7] = by;
		out[base + 8] = bz;

		out[base + 9] = nextX;
		out[base + 10] = nextY;
		out[base + 11] = nextZ;

		final int metaW = (pickId & VertexLayouts.PICK_ID_MASK)
				| ((cap & 0x3) << VertexLayouts.POLY_CAP_SHIFT)
				| ((join & 0x3) << VertexLayouts.POLY_JOIN_SHIFT)
				| ((style & 0x3) << VertexLayouts.POLY_STYLE_SHIFT)
				| (hasPrev ? VertexLayouts.POLY_FLAG_HAS_PREV : 0)
				| (hasNext ? VertexLayouts.POLY_FLAG_HAS_NEXT : 0);

		out[base + 12] = Float.intBitsToFloat(rgba8);
		out[base + 13] = widthPx;
		out[base + 14] = distA;
		out[base + 15] = Float.intBitsToFloat(metaW);
		bucket.count++;
	}

	/**
	 * Appends one 48-byte (12-float) 2D SDF quad record matching {@link VertexLayouts#SDF2D_STRIDE}.
	 */
	public void addSdf2D(final boolean transparent, final float cx, final float cy, final float cz, final float halfW,
			final float halfH, final float cornerRadius, final float borderWidthPx, final float haloWidthPx,
			final int fillRgba, final int borderRgba, final int haloRgba, final int flags, final int pickId) {
		final SdfBucketBuilder bucket = sdfBuckets[(!preserveDrawOrder && transparent) ? 1 : 0];
		bucket.ensureCapacity(bucket.count + 1);
		final float[] out = bucket.data;
		final int base = bucket.count * VertexLayouts.SDF2D_STRIDE_FLOATS;

		out[base] = cx;
		out[base + 1] = cy;
		out[base + 2] = cz;
		out[base + 3] = halfW;

		out[base + 4] = halfH;
		out[base + 5] = cornerRadius;
		out[base + 6] = borderWidthPx;
		out[base + 7] = haloWidthPx;

		out[base + 8] = Float.intBitsToFloat(fillRgba);
		out[base + 9] = Float.intBitsToFloat(borderRgba);
		out[base + 10] = Float.intBitsToFloat(haloRgba);
		out[base + 11] = Float.intBitsToFloat((flags & ~VertexLayouts.PICK_ID_MASK) | (pickId & VertexLayouts.PICK_ID_MASK));
		bucket.count++;
	}

	/** Appends a height-field payload to this layer. */
	public void addField(final LayerPacket.FieldData field) {
		if (field != null) {
			fields.add(field);
		}
	}

	/** Appends a text command to this layer. */
	public void addText(final LayerPacket.TextCommand text) {
		if (text != null) {
			texts.add(text);
		}
	}

	/** Appends an image quad command to this layer. */
	public void addImageQuad(final LayerPacket.ImageQuad quad) {
		if (quad != null) {
			imageQuads.add(quad);
		}
	}

	/**
	 * Builds an immutable {@link LayerPacket}. When {@code releaseCallback} is non-null, backing primitive arrays are
	 * handed off zero-copy and remain owned by the packet until {@link LayerPacket#release()} fires; when {@code null},
	 * trimmed copies are produced so this builder can be reset immediately.
	 */
	public LayerPacket buildPacket(final int layerId, final long revision, final boolean appendTrace,
			final Runnable releaseCallback) {
		final boolean copy = releaseCallback == null;

		LayerPacket.InstanceBucket[] builtInstances = EMPTY_INSTANCES;
		if (!instanceBuckets.isEmpty()) {
			int nonEmpty = 0;
			for (final InstanceBucketBuilder b : instanceBuckets.values()) {
				if (b.count > 0) nonEmpty++;
			}
			if (nonEmpty > 0) {
				builtInstances = new LayerPacket.InstanceBucket[nonEmpty];
				int idx = 0;
				for (final InstanceBucketBuilder b : instanceBuckets.values()) {
					if (b.count > 0) {
						builtInstances[idx++] = b.toBucket(copy);
					}
				}
			}
		}

		LayerPacket.MeshBatch[] builtMeshes = EMPTY_MESHES;
		if (orderedMeshRunCount > 0) {
			int nonEmpty = 0;
			for (int i = 0; i < orderedMeshRunCount; i++) {
				if (orderedMeshRuns.get(i).indexCount > 0) nonEmpty++;
			}
			if (nonEmpty > 0) {
				builtMeshes = new LayerPacket.MeshBatch[nonEmpty];
				int idx = 0;
				for (int i = 0; i < orderedMeshRunCount; i++) {
					final MeshBucketBuilder b = orderedMeshRuns.get(i);
					if (b.indexCount > 0) {
						builtMeshes[idx++] = b.toBatch(copy);
					}
				}
			}
		} else if (!meshBuckets.isEmpty()) {
			int nonEmpty = 0;
			for (final MeshBucketBuilder b : meshBuckets.values()) {
				if (b.indexCount > 0) nonEmpty++;
			}
			if (nonEmpty > 0) {
				builtMeshes = new LayerPacket.MeshBatch[nonEmpty];
				int idx = 0;
				for (final MeshBucketBuilder b : meshBuckets.values()) {
					if (b.indexCount > 0) {
						builtMeshes[idx++] = b.toBatch(copy);
					}
				}
			}
		}

		int polyCount = 0;
		for (final PolylineBucketBuilder b : polylineBuckets) {
			if (b.count > 0) polyCount++;
		}
		LayerPacket.PolylineBatch[] builtPolylines = EMPTY_POLYLINES;
		if (polyCount > 0) {
			builtPolylines = new LayerPacket.PolylineBatch[polyCount];
			int idx = 0;
			for (final PolylineBucketBuilder b : polylineBuckets) {
				if (b.count > 0) {
					builtPolylines[idx++] = b.toBatch(copy);
				}
			}
		}

		int sdfCount = 0;
		for (final SdfBucketBuilder b : sdfBuckets) {
			if (b.count > 0) sdfCount++;
		}
		LayerPacket.Sdf2DBatch[] builtSdf = EMPTY_SDF;
		if (sdfCount > 0) {
			builtSdf = new LayerPacket.Sdf2DBatch[sdfCount];
			int idx = 0;
			for (final SdfBucketBuilder b : sdfBuckets) {
				if (b.count > 0) {
					builtSdf[idx++] = b.toBatch(copy);
				}
			}
		}

		final LayerPacket.FieldData[] builtFields = fields.isEmpty() ? EMPTY_FIELDS
				: fields.toArray(LayerPacket.FieldData[]::new);
		final LayerPacket.TextCommand[] builtTexts = texts.isEmpty() ? EMPTY_TEXTS
				: texts.toArray(LayerPacket.TextCommand[]::new);
		final LayerPacket.ImageQuad[] builtImages = imageQuads.isEmpty() ? EMPTY_IMAGES
				: imageQuads.toArray(LayerPacket.ImageQuad[]::new);

		return new LayerPacket(layerId, revision, appendTrace, builtInstances, builtMeshes, builtPolylines, builtSdf,
				builtFields, builtTexts, builtImages, chart3D, releaseCallback);
	}

	/** Resets all counts and clears object lists while retaining allocated primitive arrays for steady-state reuse. */
	public void reset() {
		if (instanceBuckets.size() > MAX_RETAINED_BUCKETS) {
			instanceBuckets.clear();
		} else {
			for (final InstanceBucketBuilder b : instanceBuckets.values()) {
				b.count = 0;
			}
		}
		lastInstBucket = null;

		if (meshBuckets.size() > MAX_RETAINED_BUCKETS) {
			meshBuckets.clear();
		} else {
			for (final MeshBucketBuilder b : meshBuckets.values()) {
				b.reset();
			}
		}
		if (orderedMeshRuns.size() > MAX_RETAINED_BUCKETS) {
			orderedMeshRuns.clear();
		} else {
			for (int i = 0; i < orderedMeshRunCount; i++) {
				orderedMeshRuns.get(i).reset();
			}
		}
		orderedMeshRunCount = 0;
		lastMeshKey = Long.MIN_VALUE;
		lastMeshBucket = null;

		for (final PolylineBucketBuilder b : polylineBuckets) {
			b.count = 0;
		}
		for (final SdfBucketBuilder b : sdfBuckets) {
			b.count = 0;
		}
		fields.clear();
		texts.clear();
		imageQuads.clear();
		chart3D = null;
		pickTable.clear();
		selectable = false;
		preserveDrawOrder = false;
	}

	private MeshBucketBuilder getOrCreateMeshBucket(final long bucketKey) {
		if (preserveDrawOrder) {
			// Screen overlays render unlit, blended, and without depth testing: collapse transparent/lit/shadow flags
			// and keep sequential runs whenever texture state changes so GAML painter's order is preserved.
			final long effectiveKey = bucketKey & ~((1L) | (1L << 1) | (1L << 4));
			MeshBucketBuilder bucket = lastMeshBucket;
			if (bucket == null || lastMeshKey != effectiveKey) {
				final boolean textured = (effectiveKey & (1L << 2)) != 0L;
				final boolean premultiply = (effectiveKey & (1L << 3)) != 0L;
				final int texId = (int) (effectiveKey >>> 5);
				final int runIdx = orderedMeshRunCount++;
				if (runIdx < orderedMeshRuns.size()) {
					final MeshBucketBuilder reused = orderedMeshRuns.get(runIdx);
					if (reused.textureAssetId == texId && reused.textured == textured
							&& reused.premultiplyTex == premultiply && !reused.transparent && !reused.lit
							&& !reused.castShadow) {
						bucket = reused;
					} else {
						bucket = new MeshBucketBuilder(texId, false, false, textured, premultiply, false);
						orderedMeshRuns.set(runIdx, bucket);
					}
				} else {
					bucket = new MeshBucketBuilder(texId, false, false, textured, premultiply, false);
					orderedMeshRuns.add(bucket);
				}
				lastMeshKey = effectiveKey;
				lastMeshBucket = bucket;
			}
			return bucket;
		}
		MeshBucketBuilder bucket = lastMeshBucket;
		if (bucket == null || lastMeshKey != bucketKey) {
			bucket = meshBuckets.get(bucketKey);
			if (bucket == null) {
				final boolean transparent = (bucketKey & 1L) != 0L;
				final boolean lit = (bucketKey & (1L << 1)) != 0L;
				final boolean textured = (bucketKey & (1L << 2)) != 0L;
				final boolean premultiply = (bucketKey & (1L << 3)) != 0L;
				final boolean castShadow = (bucketKey & (1L << 4)) != 0L;
				final int texId = (int) (bucketKey >>> 5);
				bucket = new MeshBucketBuilder(texId, transparent, lit, textured, premultiply, castShadow);
				meshBuckets.put(bucketKey, bucket);
			}
			lastMeshKey = bucketKey;
			lastMeshBucket = bucket;
		}
		return bucket;
	}
}
