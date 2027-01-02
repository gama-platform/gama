/*******************************************************************************************************
 *
 * LayerPacket.java, in gama.ui.display.opengl4, is part of the source code of the GAMA modeling and simulation
 * platform (v.2025-03).
 *
 * (c) 2007-2026 UMI 209 UMMISCO IRD/SU & Partners (IRIT, MIAT, ESPACE-DEV, CTU)
 *
 * Visit https://github.com/gama-platform/gama for license information and contacts.
 *
 ********************************************************************************************************/
package gama.ui.display.opengl4.protocol;

import java.util.concurrent.atomic.AtomicBoolean;

/**
 * Immutable pure-data render packet for a single layer revision, with an idempotent {@link #release()} hook for
 * returning pooled buffers or releasing producer-side backing storage once consumed or dropped.
 */
public final class LayerPacket {

	/**
	 * Instanced mesh draw bucket (20 floats / 80 bytes per instance). {@code textureAssetId} binds to primary mesh
	 * parts (e.g. top/bottom caps) while {@code altTextureAssetId} overrides lateral/side parts tagged with
	 * {@code alternateTexture} when {@code > 0}.
	 */
	public record InstanceBucket(int meshAssetId, int builtInMeshId, int textureAssetId, int altTextureAssetId,
			boolean transparent, boolean usesAtlasUv, float[] instanceData, int instanceCount) {

		/** Float stride per instance. */
		public static final int STRIDE_FLOATS = 20;

		/** Byte stride per instance. */
		public static final int STRIDE_BYTES = 80;
	}

	/**
	 * Indexed triangle mesh batch using packed 24-byte vertices.
	 */
	public record MeshBatch(int textureAssetId, boolean transparent, boolean lit, boolean textured,
			boolean premultiplyTex, boolean castShadow, byte[] vertices24B, int vertexCount, int[] indices,
			int indexCount, int[] optPickIds) {
	}

	/**
	 * Instanced polyline segment batch (16 floats / 64 bytes per segment).
	 */
	public record PolylineBatch(boolean transparent, boolean worldSpaceWidth, float[] segmentData, int segmentCount) {

		/** Float stride per polyline segment. */
		public static final int STRIDE_FLOATS = 16;

		/** Byte stride per polyline segment. */
		public static final int STRIDE_BYTES = 64;
	}

	/**
	 * Instanced 2D signed-distance-field quad batch (12 floats / 48 bytes per quad).
	 */
	public record Sdf2DBatch(boolean transparent, float[] quadData, int quadCount) {

		/** Float stride per SDF 2D quad. */
		public static final int STRIDE_FLOATS = 12;

		/** Byte stride per SDF 2D quad. */
		public static final int STRIDE_BYTES = 48;
	}

	/**
	 * Height-field / grid rendering payload.
	 */
	public record FieldData(int cols, int rows, float worldWidth, float worldHeight, float zScale, float noData,
			float above, boolean triangulated, boolean wireframe, boolean lit, int borderRgba, float isolineStep,
			float[] heights, int[] optColorsRgba, int textureAssetId, int pickId) {
	}

	/**
	 * Pure-data font specification without AWT/SWT dependencies.
	 */
	public record FontSpec(String family, int styleFlags, float sizePt) {

		/** Bold style bit flag. */
		public static final int STYLE_BOLD = 1;

		/** Italic style bit flag. */
		public static final int STYLE_ITALIC = 2;
	}

	/**
	 * Text draw command.
	 */
	public record TextCommand(String text, float x, float y, float z, float anchorX, float anchorY, float rotAngleDeg,
			float rotAxisX, float rotAxisY, float rotAxisZ, FontSpec font, int rgba, int haloRgba, float haloWidthPx,
			float depth, boolean perspective, boolean adaptiveColor, boolean wireframe, int borderRgba, int pickId) {
	}

	/**
	 * Textured quad draw command.
	 */
	public record ImageQuad(float x, float y, float z, float width, float height, float rotAngleDeg, float rotAxisX,
			float rotAxisY, float rotAxisZ, int textureAssetId, int tintRgba, float alpha, boolean smooth, int pickId) {
	}

	private final int layerId;
	private final long revision;
	private final boolean appendTrace;
	private final InstanceBucket[] instanceBuckets;
	private final MeshBatch[] meshBatches;
	private final PolylineBatch[] polylineBatches;
	private final Sdf2DBatch[] sdf2DBatches;
	private final FieldData[] fields;
	private final TextCommand[] texts;
	private final ImageQuad[] imageQuads;
	private final Chart3DScene chart3D;
	private final Runnable releaseCallback;
	private final AtomicBoolean released = new AtomicBoolean(false);

	/**
	 * Creates a new immutable {@link LayerPacket}.
	 */
	public LayerPacket(final int layerId, final long revision, final boolean appendTrace,
			final InstanceBucket[] instanceBuckets, final MeshBatch[] meshBatches,
			final PolylineBatch[] polylineBatches, final Sdf2DBatch[] sdf2DBatches, final FieldData[] fields,
			final TextCommand[] texts, final ImageQuad[] imageQuads, final Runnable releaseCallback) {
		this(layerId, revision, appendTrace, instanceBuckets, meshBatches, polylineBatches, sdf2DBatches, fields,
				texts, imageQuads, null, releaseCallback);
	}

	/**
	 * Creates a new immutable {@link LayerPacket} with an optional 3D chart payload.
	 */
	public LayerPacket(final int layerId, final long revision, final boolean appendTrace,
			final InstanceBucket[] instanceBuckets, final MeshBatch[] meshBatches,
			final PolylineBatch[] polylineBatches, final Sdf2DBatch[] sdf2DBatches, final FieldData[] fields,
			final TextCommand[] texts, final ImageQuad[] imageQuads, final Chart3DScene chart3D,
			final Runnable releaseCallback) {
		this.layerId = layerId;
		this.revision = revision;
		this.appendTrace = appendTrace;
		this.instanceBuckets = instanceBuckets;
		this.meshBatches = meshBatches;
		this.polylineBatches = polylineBatches;
		this.sdf2DBatches = sdf2DBatches;
		this.fields = fields;
		this.texts = texts;
		this.imageQuads = imageQuads;
		this.chart3D = chart3D;
		this.releaseCallback = releaseCallback;
	}

	public int layerId() { return layerId; }

	public long revision() { return revision; }

	public boolean appendTrace() { return appendTrace; }

	public InstanceBucket[] instanceBuckets() { return instanceBuckets; }

	public MeshBatch[] meshBatches() { return meshBatches; }

	public PolylineBatch[] polylineBatches() { return polylineBatches; }

	public Sdf2DBatch[] sdf2DBatches() { return sdf2DBatches; }

	public FieldData[] fields() { return fields; }

	public TextCommand[] texts() { return texts; }

	public ImageQuad[] imageQuads() { return imageQuads; }

	public Chart3DScene chart3D() { return chart3D; }

	public Runnable releaseCallback() { return releaseCallback; }

	/**
	 * Releases producer-side buffers associated with this packet. Safe to call multiple times; the underlying callback
	 * runs at most once.
	 */
	public void release() {
		if (released.compareAndSet(false, true) && releaseCallback != null) {
			releaseCallback.run();
		}
	}
}
