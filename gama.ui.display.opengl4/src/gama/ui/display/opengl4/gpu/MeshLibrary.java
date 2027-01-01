/*******************************************************************************************************
 *
 * MeshLibrary.java, in gama.ui.display.opengl4, is part of the source code of the GAMA modeling and simulation
 * platform (v.2025-03).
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
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

import com.jogamp.opengl.GL4;

import gama.ui.display.opengl4.protocol.AssetUpload;

/**
 * Manages built-in unit primitive meshes and uploaded static mesh assets inside a shared {@link GPUMemoryArena}.
 *
 * <p>
 * Built-in unit origins and extents match GAMA's {@code GeometryCache} conventions exactly: spheres rest on
 * {@code z = 0} centered at {@code (0, 0, 1)}, cubes/cylinders/cones/pyramids span {@code z ∈ [0, 1]}, points are
 * centered at {@code (0, 0, 0)}, and 2D shapes lie on {@code z = 0} with normal {@code (0, 0, +1)}.
 * </p>
 */
public final class MeshLibrary {

	/** Sentinel for non-mesh / custom geometry. */
	public static final int MESH_NONE = 0;

	/** Unit sphere of radius 1 centered at {@code (0, 0, 1)} (GAMA {@code GeometryCache} parity). */
	public static final int MESH_SPHERE = 1;

	/** Unit cube {@code [-0.5, 0.5] × [-0.5, 0.5] × [0, 1]} with cap and lateral sub-meshes. */
	public static final int MESH_CUBE = 2;

	/** Unit cylinder of radius 1 and height {@code z ∈ [0, 1]} with cap and lateral sub-meshes. */
	public static final int MESH_CYLINDER = 3;

	/** Unit cone of base radius 1 at {@code z = 0} and apex at {@code (0, 0, 1)}. */
	public static final int MESH_CONE = 4;

	/** Unit pyramid with base {@code [-0.5, 0.5] × [-0.5, 0.5]} at {@code z = 0} and apex at {@code (0, 0, 1)}. */
	public static final int MESH_PYRAMID = 5;

	/** Low-poly icosphere point marker of radius 1 centered at {@code (0, 0, 0)}. */
	public static final int MESH_POINT = 6;

	/** Unit square {@code [-0.5, 0.5] × [-0.5, 0.5]} at {@code z = 0}, normal {@code (0, 0, 1)}. */
	public static final int MESH_SQUARE = 7;

	/** Unit disk of radius 1 at {@code z = 0}, normal {@code (0, 0, 1)}. */
	public static final int MESH_CIRCLE = 8;

	/** Unit rounded square {@code [-0.5, 0.5] × [-0.5, 0.5]} with corner radius 0.1 at {@code z = 0}. */
	public static final int MESH_ROUNDED = 9;

	/** Smooth procedural Utah teapot normalized to height {@code z ∈ [0, 1]}. */
	public static final int MESH_TEAPOT = 10;

	/** Unit quad {@code [0, 1] × [0, 1]} at {@code z = 0} for instanced sprites, overlays, and fields. */
	public static final int MESH_UNIT_QUAD = 11;

	private static final int BUILT_IN_COUNT = MESH_UNIT_QUAD + 1;
	private static final int WHITE_RGBA = VertexLayouts.packRgba8(255, 255, 255, 255);
	private static final double TWO_PI = Math.PI * 2.0;

	/**
	 * Single drawable part of a {@link GPUMesh} residing in {@link GPUMemoryArena}.
	 *
	 * @param slice
	 *            arena allocation slice
	 * @param materialTextureAssetId
	 *            associated texture asset ID, or {@code -1} if untextured
	 * @param materialRgba
	 *            packed RGBA8 base material color
	 * @param alternateTexture
	 *            {@code true} for lateral faces that accept GAMA's alternate texture slot
	 */
	public record MeshPart(GPUMemoryArena.ArenaSlice slice, int materialTextureAssetId, int materialRgba,
			boolean alternateTexture) {
	}

	/**
	 * GPU-resident mesh composed of one or more {@link MeshPart}s.
	 *
	 * @param id
	 *            built-in mesh ID or asset ID
	 * @param revision
	 *            asset revision number ({@code 0} for built-ins)
	 * @param parts
	 *            drawable sub-mesh parts
	 */
	public record GPUMesh(int id, long revision, MeshPart[] parts) {
	}

	/**
	 * CPU-side compact 24-byte mesh builder. Package-private to allow direct geometry validation without a GL context.
	 */
	static final class RawMesh {
		private final boolean alternateTexture;
		private ByteBuffer vertices;
		private IntBuffer indices;
		private int vertexCount;
		private int indexCount;

		RawMesh(final int initialVertices, final int initialIndices, final boolean alternateTexture) {
			this.alternateTexture = alternateTexture;
			this.vertices = ByteBuffer.allocateDirect(Math.max(1, initialVertices) * VertexLayouts.MESH_STRIDE)
					.order(ByteOrder.nativeOrder());
			this.indices = ByteBuffer.allocateDirect(Math.max(1, initialIndices) * Integer.BYTES)
					.order(ByteOrder.nativeOrder()).asIntBuffer();
		}

		boolean alternateTexture() { return alternateTexture; }

		int vertexCount() { return vertexCount; }

		int indexCount() { return indexCount; }

		int addVertex(final float x, final float y, final float z, final float nx, final float ny, final float nz,
				final float u, final float v) {
			ensureVertexCapacity(vertexCount + 1);
			final int index = vertexCount++;
			VertexLayouts.writeMeshVertex(vertices, x, y, z, nx, ny, nz, WHITE_RGBA, u, v);
			return index;
		}

		void addTriangle(final int i0, final int i1, final int i2) {
			ensureIndexCapacity(indexCount + 3);
			indices.put(i0);
			indices.put(i1);
			indices.put(i2);
			indexCount += 3;
		}

		void addQuad(final int i0, final int i1, final int i2, final int i3) {
			addTriangle(i0, i1, i2);
			addTriangle(i0, i2, i3);
		}

		ByteBuffer vertexSlice() {
			final ByteBuffer view = vertices.duplicate().order(ByteOrder.nativeOrder());
			view.position(0).limit(vertexCount * VertexLayouts.MESH_STRIDE);
			return view;
		}

		IntBuffer indexSlice() {
			final IntBuffer view = indices.duplicate();
			view.position(0).limit(indexCount);
			return view;
		}

		private void ensureVertexCapacity(final int needed) {
			final int cap = vertices.capacity() / VertexLayouts.MESH_STRIDE;
			if (needed <= cap) return;
			final int newCap = Math.max(needed, cap * 2);
			final ByteBuffer grown = ByteBuffer.allocateDirect(newCap * VertexLayouts.MESH_STRIDE)
					.order(ByteOrder.nativeOrder());
			vertices.flip();
			grown.put(vertices);
			vertices = grown;
		}

		private void ensureIndexCapacity(final int needed) {
			if (needed <= indices.capacity()) return;
			final int newCap = Math.max(needed, indices.capacity() * 2);
			final IntBuffer grown = ByteBuffer.allocateDirect(newCap * Integer.BYTES).order(ByteOrder.nativeOrder())
					.asIntBuffer();
			indices.flip();
			grown.put(indices);
			indices = grown;
		}
	}

	private final GPUMemoryArena arena;
	private final GPUMesh[] builtIns = new GPUMesh[BUILT_IN_COUNT];
	private final Map<Integer, GPUMesh> assets = new HashMap<>();

	private ByteBuffer uploadVertexScratch;
	private IntBuffer uploadIndexScratch;

	/**
	 * Creates a mesh library backed by {@code arena}.
	 *
	 * @param arena
	 *            shared static GPU memory arena
	 */
	public MeshLibrary(final GPUMemoryArena arena) {
		this.arena = arena;
	}

	/**
	 * Generates and uploads all 11 built-in unit primitive meshes into {@link GPUMemoryArena}.
	 *
	 * @param gl
	 *            current GL4 context (unused directly; arena uses its attached state tracker)
	 * @param slices
	 *            circumferential subdivision count for curved primitives (clamped to at least 6)
	 */
	public void initializeBuiltIns(final GL4 gl, final int slices) {
		freeBuiltIns();
		final int segs = Math.max(6, slices);

		builtIns[MESH_SPHERE] = uploadBuiltIn(MESH_SPHERE, buildSphereParts(segs, segs, 1f, 0f, 0f, 1f));
		builtIns[MESH_CUBE] = uploadBuiltIn(MESH_CUBE, buildCubeParts());
		builtIns[MESH_CYLINDER] = uploadBuiltIn(MESH_CYLINDER, buildCylinderParts(segs));
		builtIns[MESH_CONE] = uploadBuiltIn(MESH_CONE, buildConeParts(segs));
		builtIns[MESH_PYRAMID] = uploadBuiltIn(MESH_PYRAMID, buildPyramidParts());
		builtIns[MESH_POINT] = uploadBuiltIn(MESH_POINT, buildIcosphereParts(1f, 1));
		builtIns[MESH_SQUARE] = uploadBuiltIn(MESH_SQUARE, buildSquareParts());
		builtIns[MESH_CIRCLE] = uploadBuiltIn(MESH_CIRCLE, buildCircleParts(Math.max(segs, 32)));
		builtIns[MESH_ROUNDED] = uploadBuiltIn(MESH_ROUNDED, buildRoundedParts(0.1f, 8));
		builtIns[MESH_TEAPOT] = uploadBuiltIn(MESH_TEAPOT, buildTeapotParts());
		builtIns[MESH_UNIT_QUAD] = uploadBuiltIn(MESH_UNIT_QUAD, buildUnitQuadParts());
	}

	/**
	 * Returns the built-in mesh for {@code builtInMeshId}, or {@code null} if {@link #MESH_NONE} or out of range.
	 */
	public GPUMesh getBuiltIn(final int builtInMeshId) {
		if (builtInMeshId <= MESH_NONE || builtInMeshId >= builtIns.length) return null;
		return builtIns[builtInMeshId];
	}

	/**
	 * Uploads or replaces a mesh asset revision in {@link GPUMemoryArena}, freeing any previously stored slices for the
	 * same {@code asset.assetId()}.
	 *
	 * @param gl
	 *            current GL4 context (unused directly; arena uses its attached state tracker)
	 * @param asset
	 *            mesh asset payload
	 */
	public void uploadAsset(final GL4 gl, final AssetUpload.MeshAsset asset) {
		if (asset == null) return;

		final AssetUpload.SubMesh[] subMeshes = asset.subMeshes();
		if (subMeshes != null) {
			// Validate all sub-meshes before releasing the existing revision so a malformed upload cannot destroy it.
			for (final AssetUpload.SubMesh sub : subMeshes) {
				if (sub == null || sub.vertexCount() <= 0 || sub.indexCount() <= 0 || sub.packedVertices24B() == null
						|| sub.indices() == null) {
					continue;
				}
				final int vertexBytes = Math.multiplyExact(sub.vertexCount(), VertexLayouts.MESH_STRIDE);
				if (sub.packedVertices24B().length < vertexBytes || sub.indices().length < sub.indexCount()) {
					throw new IllegalArgumentException(
							"MeshAsset " + asset.assetId() + " sub-mesh buffer smaller than declared count");
				}
			}
		}

		releaseAsset(asset.assetId());

		if (subMeshes == null || subMeshes.length == 0) return;

		final List<MeshPart> uploaded = new ArrayList<>(subMeshes.length);
		boolean success = false;
		try {
			for (final AssetUpload.SubMesh sub : subMeshes) {
				if (sub == null || sub.vertexCount() <= 0 || sub.indexCount() <= 0 || sub.packedVertices24B() == null
						|| sub.indices() == null) {
					continue;
				}
				final int vertexBytes = Math.multiplyExact(sub.vertexCount(), VertexLayouts.MESH_STRIDE);
				final int indexCount = sub.indexCount();

				final ByteBuffer vBuf = acquireVertexScratch(vertexBytes);
				vBuf.clear();
				vBuf.put(sub.packedVertices24B(), 0, vertexBytes);
				vBuf.flip();

				final IntBuffer iBuf = acquireIndexScratch(indexCount);
				iBuf.clear();
				iBuf.put(sub.indices(), 0, indexCount);
				iBuf.flip();

				final GPUMemoryArena.ArenaSlice slice = arena.allocate(vBuf, iBuf, null);
				uploaded.add(new MeshPart(slice, sub.materialTextureAssetId(), sub.materialRgba(), false));
			}
			if (!uploaded.isEmpty()) {
				assets.put(asset.assetId(),
						new GPUMesh(asset.assetId(), asset.revision(), uploaded.toArray(MeshPart[]::new)));
			}
			success = true;
		} finally {
			if (!success) {
				for (final MeshPart part : uploaded) {
					arena.free(part.slice());
				}
			}
		}
	}

	/**
	 * Releases all arena slices belonging to {@code assetId}. Idempotent for missing IDs.
	 */
	public void releaseAsset(final int assetId) {
		final GPUMesh removed = assets.remove(assetId);
		if (removed != null) {
			freeMesh(removed);
		}
	}

	/**
	 * Releases all uploaded mesh asset slices from {@link GPUMemoryArena} and clears the asset map while preserving
	 * built-in primitive meshes.
	 */
	public void releaseAllAssets() {
		for (final GPUMesh mesh : assets.values()) {
			freeMesh(mesh);
		}
		assets.clear();
	}

	/** Returns the uploaded mesh asset for {@code assetId}, or {@code null} if not loaded. */
	public GPUMesh getAsset(final int assetId) { return assets.get(assetId); }

	/** Returns the number of uploaded mesh assets currently resident. */
	public int getAssetCount() { return assets.size(); }

	/** Frees all built-in and asset slices from {@link GPUMemoryArena} and clears internal maps. */
	public void dispose() {
		freeBuiltIns();
		for (final GPUMesh mesh : assets.values()) {
			freeMesh(mesh);
		}
		assets.clear();
		uploadVertexScratch = null;
		uploadIndexScratch = null;
	}

	private GPUMesh uploadBuiltIn(final int id, final RawMesh[] rawParts) {
		final MeshPart[] parts = new MeshPart[rawParts.length];
		int count = 0;
		boolean success = false;
		try {
			for (final RawMesh raw : rawParts) {
				final GPUMemoryArena.ArenaSlice slice = arena.allocate(raw.vertexSlice(), raw.indexSlice(), null);
				parts[count++] = new MeshPart(slice, -1, WHITE_RGBA, raw.alternateTexture());
			}
			success = true;
			return new GPUMesh(id, 0L, parts);
		} finally {
			if (!success) {
				for (int i = 0; i < count; i++) {
					arena.free(parts[i].slice());
				}
			}
		}
	}

	private void freeBuiltIns() {
		for (int i = 0; i < builtIns.length; i++) {
			if (builtIns[i] != null) {
				freeMesh(builtIns[i]);
				builtIns[i] = null;
			}
		}
	}

	private void freeMesh(final GPUMesh mesh) {
		for (final MeshPart part : mesh.parts()) {
			arena.free(part.slice());
		}
	}

	private ByteBuffer acquireVertexScratch(final int bytes) {
		if (uploadVertexScratch == null || uploadVertexScratch.capacity() < bytes) {
			uploadVertexScratch = ByteBuffer.allocateDirect(Math.max(bytes, 64 * 1024))
					.order(ByteOrder.nativeOrder());
		}
		return uploadVertexScratch;
	}

	private IntBuffer acquireIndexScratch(final int count) {
		if (uploadIndexScratch == null || uploadIndexScratch.capacity() < count) {
			final int alloc = Math.max(count, 16 * 1024);
			uploadIndexScratch = ByteBuffer.allocateDirect(alloc * Integer.BYTES).order(ByteOrder.nativeOrder())
					.asIntBuffer();
		}
		return uploadIndexScratch;
	}

	// -------------------------------------------------------------------------
	// Procedural built-in mesh generators (CCW outward winding, Z-up)
	// -------------------------------------------------------------------------

	static RawMesh[] buildBuiltInRaw(final int builtInMeshId, final int slices) {
		final int segs = Math.max(6, slices);
		return switch (builtInMeshId) {
			case MESH_SPHERE -> buildSphereParts(segs, segs, 1f, 0f, 0f, 1f);
			case MESH_CUBE -> buildCubeParts();
			case MESH_CYLINDER -> buildCylinderParts(segs);
			case MESH_CONE -> buildConeParts(segs);
			case MESH_PYRAMID -> buildPyramidParts();
			case MESH_POINT -> buildIcosphereParts(1f, 1);
			case MESH_SQUARE -> buildSquareParts();
			case MESH_CIRCLE -> buildCircleParts(Math.max(segs, 32));
			case MESH_ROUNDED -> buildRoundedParts(0.1f, 8);
			case MESH_TEAPOT -> buildTeapotParts();
			case MESH_UNIT_QUAD -> buildUnitQuadParts();
			default -> throw new IllegalArgumentException("Unknown built-in mesh ID: " + builtInMeshId);
		};
	}

	static RawMesh[] buildSphereParts(final int slices, final int stacks, final float radius, final float cx,
			final float cy, final float cz) {
		final RawMesh mesh = new RawMesh((stacks + 1) * (slices + 1), stacks * slices * 6, false);
		final double dRho = Math.PI / stacks;
		final double dTheta = TWO_PI / slices;

		for (int i = 0; i <= stacks; i++) {
			final double rho = i * dRho;
			final double sinRho = Math.sin(rho);
			final double cosRho = Math.cos(rho);
			final float v = 1f - (float) i / stacks;
			for (int j = 0; j <= slices; j++) {
				final double theta = j == slices ? 0.0 : j * dTheta;
				final float nx = (float) (-Math.sin(theta) * sinRho);
				final float ny = (float) (Math.cos(theta) * sinRho);
				final float nz = (float) cosRho;
				final float u = (float) j / slices;
				mesh.addVertex(cx + nx * radius, cy + ny * radius, cz + nz * radius, nx, ny, nz, u, v);
			}
		}

		final int stride = slices + 1;
		for (int i = 0; i < stacks; i++) {
			for (int j = 0; j < slices; j++) {
				final int a = i * stride + j;
				final int b = (i + 1) * stride + j;
				final int c = (i + 1) * stride + (j + 1);
				final int d = i * stride + (j + 1);
				if (i > 0) {
					mesh.addTriangle(a, b, d);
				}
				if (i < stacks - 1) {
					mesh.addTriangle(d, b, c);
				}
			}
		}
		return new RawMesh[] { mesh };
	}

	static RawMesh[] buildCubeParts() {
		final RawMesh bottom = new RawMesh(4, 6, false);
		addFaceQuad(bottom, -0.5f, 0.5f, 0f, 0.5f, 0.5f, 0f, 0.5f, -0.5f, 0f, -0.5f, -0.5f, 0f, 0f, 0f, -1f, true);

		final RawMesh top = new RawMesh(4, 6, false);
		addFaceQuad(top, -0.5f, -0.5f, 1f, 0.5f, -0.5f, 1f, 0.5f, 0.5f, 1f, -0.5f, 0.5f, 1f, 0f, 0f, 1f, true);

		final RawMesh sides = new RawMesh(16, 24, true);
		// Uploaded BufferedImages are top-down (v = 0 at top row, v = 1 at bottom row), so walls use flipV = true.
		// +Y face
		addFaceQuad(sides, 0.5f, 0.5f, 0f, -0.5f, 0.5f, 0f, -0.5f, 0.5f, 1f, 0.5f, 0.5f, 1f, 0f, 1f, 0f, true);
		// +X face
		addFaceQuad(sides, 0.5f, -0.5f, 0f, 0.5f, 0.5f, 0f, 0.5f, 0.5f, 1f, 0.5f, -0.5f, 1f, 1f, 0f, 0f, true);
		// -Y face
		addFaceQuad(sides, -0.5f, -0.5f, 0f, 0.5f, -0.5f, 0f, 0.5f, -0.5f, 1f, -0.5f, -0.5f, 1f, 0f, -1f, 0f, true);
		// -X face
		addFaceQuad(sides, -0.5f, 0.5f, 0f, -0.5f, -0.5f, 0f, -0.5f, -0.5f, 1f, -0.5f, 0.5f, 1f, -1f, 0f, 0f, true);

		return new RawMesh[] { bottom, top, sides };
	}

	static RawMesh[] buildCylinderParts(final int slices) {
		final RawMesh bottom = buildCapDisk(slices, 1f, 0f, -1f, false);
		final RawMesh top = buildCapDisk(slices, 1f, 1f, 1f, false);

		final RawMesh walls = new RawMesh((slices + 1) * 2, slices * 6, true);
		final double dA = TWO_PI / slices;
		for (int i = 0; i <= slices; i++) {
			final double a = i == slices ? 0.0 : i * dA;
			final float x = (float) Math.sin(a);
			final float y = (float) Math.cos(a);
			final float u = (float) i / slices;
			walls.addVertex(x, y, 0f, x, y, 0f, u, 1f);
			walls.addVertex(x, y, 1f, x, y, 0f, u, 0f);
		}
		for (int i = 0; i < slices; i++) {
			final int b0 = i * 2;
			final int t0 = b0 + 1;
			final int b1 = b0 + 2;
			final int t1 = b0 + 3;
			// (sin, cos) steps clockwise around +Z, so (b0, t0, b1) yields outward normal.
			walls.addTriangle(b0, t0, b1);
			walls.addTriangle(b1, t0, t1);
		}
		return new RawMesh[] { bottom, top, walls };
	}

	static RawMesh[] buildConeParts(final int slices) {
		final RawMesh bottom = buildCapDisk(slices, 1f, 0f, -1f, false);

		final RawMesh walls = new RawMesh(slices * 2 + 1, slices * 3, true);
		final double dA = TWO_PI / slices;
		final float invSqrt2 = (float) (1.0 / Math.sqrt(2.0));
		for (int i = 0; i < slices; i++) {
			final double a0 = i * dA;
			final double a1 = (i + 1) == slices ? 0.0 : (i + 1) * dA;
			final double aMid = (i + 0.5) * dA;
			final float x0 = (float) Math.sin(a0);
			final float y0 = (float) Math.cos(a0);
			final float x1 = (float) Math.sin(a1);
			final float y1 = (float) Math.cos(a1);
			final float xm = (float) Math.sin(aMid);
			final float ym = (float) Math.cos(aMid);

			final float u0 = (float) i / slices;
			final float u1 = (float) (i + 1) / slices;
			final int v0 = walls.addVertex(x0, y0, 0f, x0 * invSqrt2, y0 * invSqrt2, invSqrt2, u0, 1f);
			final int vApex = walls.addVertex(0f, 0f, 1f, xm * invSqrt2, ym * invSqrt2, invSqrt2, (u0 + u1) * 0.5f,
					0f);
			final int v1 = walls.addVertex(x1, y1, 0f, x1 * invSqrt2, y1 * invSqrt2, invSqrt2, u1, 1f);
			walls.addTriangle(v0, vApex, v1);
		}
		return new RawMesh[] { bottom, walls };
	}

	static RawMesh[] buildPyramidParts() {
		final RawMesh bottom = new RawMesh(4, 6, false);
		addFaceQuad(bottom, -0.5f, 0.5f, 0f, 0.5f, 0.5f, 0f, 0.5f, -0.5f, 0f, -0.5f, -0.5f, 0f, 0f, 0f, -1f, true);

		final RawMesh sides = new RawMesh(12, 12, true);
		final float[][] base = { { -0.5f, -0.5f }, { 0.5f, -0.5f }, { 0.5f, 0.5f }, { -0.5f, 0.5f } };
		for (int i = 0; i < 4; i++) {
			final float[] p0 = base[i];
			final float[] p1 = base[(i + 1) & 3];
			final float ex = p1[0] - p0[0];
			final float ey = p1[1] - p0[1];
			final float ax = -p0[0];
			final float ay = -p0[1];
			final float az = 1f;
			// Outward normal = (p1 - p0) x (apex - p0)
			final float nx = ey * az;
			final float ny = -ex * az;
			final float nz = ex * ay - ey * ax;
			final float invLen = (float) (1.0 / Math.sqrt(nx * nx + ny * ny + nz * nz));
			final float fnx = nx * invLen;
			final float fny = ny * invLen;
			final float fnz = nz * invLen;

			final int v0 = sides.addVertex(p0[0], p0[1], 0f, fnx, fny, fnz, 0f, 1f);
			final int v1 = sides.addVertex(p1[0], p1[1], 0f, fnx, fny, fnz, 1f, 1f);
			final int vApex = sides.addVertex(0f, 0f, 1f, fnx, fny, fnz, 0.5f, 0f);
			sides.addTriangle(v0, v1, vApex);
		}
		return new RawMesh[] { bottom, sides };
	}

	static RawMesh[] buildIcosphereParts(final float radius, final int subdivisions) {
		final float phi = (float) ((1.0 + Math.sqrt(5.0)) * 0.5);
		final List<float[]> verts = new ArrayList<>(42);
		addNormalized(verts, -1f, phi, 0f);
		addNormalized(verts, 1f, phi, 0f);
		addNormalized(verts, -1f, -phi, 0f);
		addNormalized(verts, 1f, -phi, 0f);
		addNormalized(verts, 0f, -1f, phi);
		addNormalized(verts, 0f, 1f, phi);
		addNormalized(verts, 0f, -1f, -phi);
		addNormalized(verts, 0f, 1f, -phi);
		addNormalized(verts, phi, 0f, -1f);
		addNormalized(verts, phi, 0f, 1f);
		addNormalized(verts, -phi, 0f, -1f);
		addNormalized(verts, -phi, 0f, 1f);

		List<int[]> tris = List.of(new int[] { 0, 11, 5 }, new int[] { 0, 5, 1 }, new int[] { 0, 1, 7 },
				new int[] { 0, 7, 10 }, new int[] { 0, 10, 11 }, new int[] { 1, 5, 9 }, new int[] { 5, 11, 4 },
				new int[] { 11, 10, 2 }, new int[] { 10, 7, 6 }, new int[] { 7, 1, 8 }, new int[] { 3, 9, 4 },
				new int[] { 3, 4, 2 }, new int[] { 3, 2, 6 }, new int[] { 3, 6, 8 }, new int[] { 3, 8, 9 },
				new int[] { 4, 9, 5 }, new int[] { 2, 4, 11 }, new int[] { 6, 2, 10 }, new int[] { 8, 6, 7 },
				new int[] { 9, 8, 1 });

		for (int s = 0; s < subdivisions; s++) {
			final Map<Long, Integer> midpoints = new HashMap<>();
			final List<int[]> nextTris = new ArrayList<>(tris.size() * 4);
			for (final int[] t : tris) {
				final int ab = midpointIndex(verts, midpoints, t[0], t[1]);
				final int bc = midpointIndex(verts, midpoints, t[1], t[2]);
				final int ca = midpointIndex(verts, midpoints, t[2], t[0]);
				nextTris.add(new int[] { t[0], ab, ca });
				nextTris.add(new int[] { t[1], bc, ab });
				nextTris.add(new int[] { t[2], ca, bc });
				nextTris.add(new int[] { ab, bc, ca });
			}
			tris = nextTris;
		}

		final RawMesh mesh = new RawMesh(verts.size(), tris.size() * 3, false);
		for (final float[] n : verts) {
			final float u = (float) (0.5 + Math.atan2(n[1], n[0]) / TWO_PI);
			final float v = (float) (0.5 + Math.asin(Math.clamp(n[2], -1f, 1f)) / Math.PI);
			mesh.addVertex(n[0] * radius, n[1] * radius, n[2] * radius, n[0], n[1], n[2], u, v);
		}
		for (final int[] t : tris) {
			mesh.addTriangle(t[0], t[1], t[2]);
		}
		return new RawMesh[] { mesh };
	}

	static RawMesh[] buildSquareParts() {
		final RawMesh mesh = new RawMesh(4, 6, false);
		addFaceQuad(mesh, -0.5f, -0.5f, 0f, 0.5f, -0.5f, 0f, 0.5f, 0.5f, 0f, -0.5f, 0.5f, 0f, 0f, 0f, 1f, true);
		return new RawMesh[] { mesh };
	}

	static RawMesh[] buildCircleParts(final int slices) {
		return new RawMesh[] { buildCapDisk(slices, 1f, 0f, 1f, false) };
	}

	static RawMesh[] buildRoundedParts(final float cornerRadius, final int arcSegments) {
		final float half = 0.5f;
		final float r = Math.min(cornerRadius, half);
		final int perCorner = Math.max(4, arcSegments);
		final int perimeter = (perCorner + 1) * 4;
		final RawMesh mesh = new RawMesh(perimeter + 1, perimeter * 3, false);

		final int center = mesh.addVertex(0f, 0f, 0f, 0f, 0f, 1f, 0.5f, 0.5f);

		// Emit perimeter CCW around +Z starting from the +X/-Y corner arc.
		final float[] cornerCx = { half - r, half - r, -half + r, -half + r };
		final float[] cornerCy = { -half + r, half - r, half - r, -half + r };
		final double[] startAngle = { -Math.PI * 0.5, 0.0, Math.PI * 0.5, Math.PI };

		for (int c = 0; c < 4; c++) {
			for (int s = 0; s <= perCorner; s++) {
				final double angle = startAngle[c] + (Math.PI * 0.5) * s / perCorner;
				final float x = cornerCx[c] + r * (float) Math.cos(angle);
				final float y = cornerCy[c] + r * (float) Math.sin(angle);
				mesh.addVertex(x, y, 0f, 0f, 0f, 1f, x + 0.5f, y + 0.5f);
			}
		}

		for (int i = 0; i < perimeter; i++) {
			final int curr = 1 + i;
			final int next = 1 + ((i + 1) % perimeter);
			mesh.addTriangle(center, curr, next);
		}
		return new RawMesh[] { mesh };
	}

	static RawMesh[] buildUnitQuadParts() {
		final RawMesh mesh = new RawMesh(4, 6, false);
		addFaceQuad(mesh, 0f, 0f, 0f, 1f, 0f, 0f, 1f, 1f, 0f, 0f, 1f, 0f, 0f, 0f, 1f);
		return new RawMesh[] { mesh };
	}

	/**
	 * Builds a smooth procedural Utah teapot (body lathe, domed lid + finial knob, curved S-spout, and curved ribbon
	 * handle) normalized so the bottom rests on {@code z = 0} and the finial apex sits at {@code z = 1}.
	 */
	static RawMesh[] buildTeapotParts() {
		final List<float[]> positions = new ArrayList<>(1200);
		final List<float[]> normals = new ArrayList<>(1200);
		final List<float[]> uvs = new ArrayList<>(1200);
		final List<int[]> triangles = new ArrayList<>(1800);

		final int latheSegs = 24;

		// 1. Body lathe (flat bottom -> bulbous belly -> pinched neck -> flared lip -> inner seat under lid).
		final List<float[]> bodyProfile = new ArrayList<>();
		// Flat bottom disk with sharp corner duplicate for crisp downward normal.
		bodyProfile.add(new float[] { 0.0f, 0.0f, 0.0f, -1.0f });
		bodyProfile.add(new float[] { 0.58f, 0.0f, 0.0f, -1.0f });
		appendCubicBezierProfile(bodyProfile, 0.58, 0.00, 0.96, 0.08, 1.05, 0.36, 0.98, 0.64, 6, false);
		appendCubicBezierProfile(bodyProfile, 0.98, 0.64, 0.91, 0.89, 0.64, 0.99, 0.72, 1.15, 6, true);
		bodyProfile.add(new float[] { 0.68f, 1.17f, 0.0f, 1.0f });
		bodyProfile.add(new float[] { 0.62f, 1.15f, -0.7f, 0.7f });
		bodyProfile.add(new float[] { 0.58f, 1.08f, -1.0f, 0.0f });
		addLatheSurface(positions, normals, uvs, triangles, bodyProfile, latheSegs);

		// 2. Domed lid + finial knob.
		final List<float[]> lidProfile = new ArrayList<>();
		lidProfile.add(new float[] { 0.60f, 1.08f, 1.0f, 0.0f });
		lidProfile.add(new float[] { 0.62f, 1.14f, 0.7f, 0.7f });
		appendCubicBezierProfile(lidProfile, 0.60, 1.16, 0.52, 1.24, 0.24, 1.25, 0.12, 1.28, 4, true);
		// Knob stem & rounded finial.
		appendCubicBezierProfile(lidProfile, 0.12, 1.28, 0.06, 1.33, 0.18, 1.39, 0.15, 1.46, 3, true);
		appendCubicBezierProfile(lidProfile, 0.15, 1.46, 0.11, 1.50, 0.05, 1.52, 0.0, 1.52, 2, true);
		addLatheSurface(positions, normals, uvs, triangles, lidProfile, latheSegs);

		// 3. Curved pouring spout extending along +X.
		addSweptBezierTube(positions, normals, uvs, triangles,
				0.72, 0.34, 1.30, 0.32, 1.28, 0.90, 1.62, 1.08,
				14, 12,
				t -> 0.25f * (1f - 0.66f * (float) Math.pow(t, 0.85)) + (t > 0.88f ? 0.02f * (t - 0.88f) / 0.12f : 0f),
				0f, 0.84f);

		// 4. Curved ear-shaped handle extending along -X.
		addSweptBezierTube(positions, normals, uvs, triangles,
				-0.68, 0.92, -1.44, 1.12, -1.48, 0.26, -0.72, 0.24,
				16, 10,
				null, 0.070f, 1.35f);

		// Normalize height to [0, 1] keeping the teapot body axis centered at (0, 0).
		float minZ = Float.POSITIVE_INFINITY;
		float maxZ = Float.NEGATIVE_INFINITY;
		for (final float[] p : positions) {
			if (p[2] < minZ) {
				minZ = p[2];
			}
			if (p[2] > maxZ) {
				maxZ = p[2];
			}
		}
		final float scale = 1f / Math.max(1e-5f, maxZ - minZ);

		final RawMesh mesh = new RawMesh(positions.size(), triangles.size() * 3, false);
		for (int i = 0; i < positions.size(); i++) {
			final float[] p = positions.get(i);
			final float[] n = normals.get(i);
			final float[] uv = uvs.get(i);
			mesh.addVertex(p[0] * scale, p[1] * scale, (p[2] - minZ) * scale, n[0], n[1], n[2], uv[0], uv[1]);
		}
		for (final int[] t : triangles) {
			mesh.addTriangle(t[0], t[1], t[2]);
		}
		return new RawMesh[] { mesh };
	}

	private static void appendCubicBezierProfile(final List<float[]> profile, final double r0, final double z0,
			final double r1, final double z1, final double r2, final double z2, final double r3, final double z3,
			final int steps, final boolean skipFirst) {
		final int start = skipFirst ? 1 : 0;
		for (int i = start; i <= steps; i++) {
			final double t = (double) i / steps;
			final double r = cubic(r0, r1, r2, r3, t);
			final double z = cubic(z0, z1, z2, z3, t);
			final double dr = cubicDeriv(r0, r1, r2, r3, t);
			final double dz = cubicDeriv(z0, z1, z2, z3, t);
			// Outward normal for right-side profile walking bottom->top is (dz, -dr).
			double nr = dz;
			double nz = -dr;
			final double len = Math.hypot(nr, nz);
			if (len > 1e-8) {
				nr /= len;
				nz /= len;
			} else {
				nr = 0.0;
				nz = 1.0;
			}
			profile.add(new float[] { (float) r, (float) z, (float) nr, (float) nz });
		}
	}

	private static void addLatheSurface(final List<float[]> positions, final List<float[]> normals,
			final List<float[]> uvs, final List<int[]> triangles, final List<float[]> profile, final int slices) {
		final int baseVertex = positions.size();
		final int rings = profile.size();
		final int stride = slices + 1;

		for (int i = 0; i < rings; i++) {
			final float[] pt = profile.get(i);
			final float r = pt[0];
			final float z = pt[1];
			float nr = pt[2];
			float nz = pt[3];
			final float nLen = (float) Math.hypot(nr, nz);
			if (nLen > 1e-6f) {
				nr /= nLen;
				nz /= nLen;
			} else {
				nr = 0f;
				nz = 1f;
			}
			final float v = rings > 1 ? (float) i / (rings - 1) : 0f;

			for (int j = 0; j <= slices; j++) {
				final double theta = j == slices ? 0.0 : TWO_PI * j / slices;
				final float cos = (float) Math.cos(theta);
				final float sin = (float) Math.sin(theta);
				final float u = (float) j / slices;
				positions.add(new float[] { r * cos, r * sin, z });
				normals.add(new float[] { nr * cos, nr * sin, nz });
				uvs.add(new float[] { u, v });
			}
		}

		for (int i = 0; i < rings - 1; i++) {
			for (int j = 0; j < slices; j++) {
				final int a = baseVertex + i * stride + j;
				final int b = baseVertex + i * stride + (j + 1);
				final int c = baseVertex + (i + 1) * stride + (j + 1);
				final int d = baseVertex + (i + 1) * stride + j;
				triangles.add(new int[] { a, b, c });
				triangles.add(new int[] { a, c, d });
			}
		}
	}

	@FunctionalInterface
	private interface FloatFunction {
		float apply(float t);
	}

	private static void addSweptBezierTube(final List<float[]> positions, final List<float[]> normals,
			final List<float[]> uvs, final List<int[]> triangles,
			final double x0, final double z0, final double x1, final double z1,
			final double x2, final double z2, final double x3, final double z3,
			final int pathSteps, final int ringSegs, final FloatFunction radiusFn, final float constantRadius,
			final float yAspect) {
		final int baseVertex = positions.size();
		final int stride = ringSegs + 1;

		for (int i = 0; i <= pathSteps; i++) {
			final float t = (float) i / pathSteps;
			final double cx = cubic(x0, x1, x2, x3, t);
			final double cz = cubic(z0, z1, z2, z3, t);
			double tx = cubicDeriv(x0, x1, x2, x3, t);
			double tz = cubicDeriv(z0, z1, z2, z3, t);
			final double tLen = Math.hypot(tx, tz);
			if (tLen > 1e-8) {
				tx /= tLen;
				tz /= tLen;
			} else {
				tx = 1.0;
				tz = 0.0;
			}
			// Right-handed frame: B = (0, 1, 0), N = (-tz, 0, tx), T = (tx, 0, tz), so B x N = T.
			final double nx = -tz;
			final double nz = tx;

			final float rx = radiusFn != null ? radiusFn.apply(t) : constantRadius;
			final float ry = rx * yAspect;

			for (int j = 0; j <= ringSegs; j++) {
				final double angle = j == ringSegs ? 0.0 : TWO_PI * j / ringSegs;
				final double ca = Math.cos(angle);
				final double sa = Math.sin(angle);

				final float px = (float) (cx + nx * (rx * sa));
				final float py = (float) (ry * ca);
				final float pz = (float) (cz + nz * (rx * sa));

				// Inverse-transpose normal for elliptical cross-section.
				double vnx = nx * (sa / Math.max(1e-5f, rx));
				double vny = ca / Math.max(1e-5f, ry);
				double vnz = nz * (sa / Math.max(1e-5f, rx));
				final double nLen = Math.sqrt(vnx * vnx + vny * vny + vnz * vnz);
				vnx /= nLen;
				vny /= nLen;
				vnz /= nLen;

				positions.add(new float[] { px, py, pz });
				normals.add(new float[] { (float) vnx, (float) vny, (float) vnz });
				uvs.add(new float[] { (float) j / ringSegs, t });
			}
		}

		for (int i = 0; i < pathSteps; i++) {
			for (int j = 0; j < ringSegs; j++) {
				final int a = baseVertex + i * stride + j;
				final int b = baseVertex + (i + 1) * stride + j;
				final int c = baseVertex + (i + 1) * stride + (j + 1);
				final int d = baseVertex + i * stride + (j + 1);
				// dA x dT = N x T = +B (outward) for the right-handed (B, N, T) frame.
				triangles.add(new int[] { a, c, b });
				triangles.add(new int[] { a, d, c });
			}
		}
	}

	private static double cubic(final double p0, final double p1, final double p2, final double p3, final double t) {
		final double u = 1.0 - t;
		return u * u * u * p0 + 3.0 * u * u * t * p1 + 3.0 * u * t * t * p2 + t * t * t * p3;
	}

	private static double cubicDeriv(final double p0, final double p1, final double p2, final double p3,
			final double t) {
		final double u = 1.0 - t;
		return 3.0 * (u * u * (p1 - p0) + 2.0 * u * t * (p2 - p1) + t * t * (p3 - p2));
	}

	private static RawMesh buildCapDisk(final int slices, final float radius, final float z, final float nz,
			final boolean alternateTexture) {
		final RawMesh mesh = new RawMesh(slices + 1, slices * 3, alternateTexture);
		final int center = mesh.addVertex(0f, 0f, z, 0f, 0f, nz, 0.5f, 0.5f);
		final double dA = TWO_PI / slices;
		for (int i = 0; i < slices; i++) {
			final double a = i * dA;
			final float x = (float) Math.cos(a) * radius;
			final float y = (float) Math.sin(a) * radius;
			mesh.addVertex(x, y, z, 0f, 0f, nz, 0.5f + 0.5f * x / radius, 0.5f + 0.5f * y / radius);
		}
		for (int i = 0; i < slices; i++) {
			final int v0 = 1 + i;
			final int v1 = 1 + ((i + 1) % slices);
			if (nz >= 0f) {
				mesh.addTriangle(center, v0, v1);
			} else {
				mesh.addTriangle(center, v1, v0);
			}
		}
		return mesh;
	}

	private static void addFaceQuad(final RawMesh mesh, final float x0, final float y0, final float z0, final float x1,
			final float y1, final float z1, final float x2, final float y2, final float z2, final float x3,
			final float y3, final float z3, final float nx, final float ny, final float nz) {
		addFaceQuad(mesh, x0, y0, z0, x1, y1, z1, x2, y2, z2, x3, y3, z3, nx, ny, nz, false);
	}

	private static void addFaceQuad(final RawMesh mesh, final float x0, final float y0, final float z0, final float x1,
			final float y1, final float z1, final float x2, final float y2, final float z2, final float x3,
			final float y3, final float z3, final float nx, final float ny, final float nz, final boolean flipV) {
		final float vBot = flipV ? 1f : 0f;
		final float vTop = flipV ? 0f : 1f;
		final int i0 = mesh.addVertex(x0, y0, z0, nx, ny, nz, 0f, vBot);
		final int i1 = mesh.addVertex(x1, y1, z1, nx, ny, nz, 1f, vBot);
		final int i2 = mesh.addVertex(x2, y2, z2, nx, ny, nz, 1f, vTop);
		final int i3 = mesh.addVertex(x3, y3, z3, nx, ny, nz, 0f, vTop);
		mesh.addQuad(i0, i1, i2, i3);
	}

	private static void addNormalized(final List<float[]> verts, final float x, final float y, final float z) {
		final float invLen = (float) (1.0 / Math.sqrt(x * x + y * y + z * z));
		verts.add(new float[] { x * invLen, y * invLen, z * invLen });
	}

	private static int midpointIndex(final List<float[]> verts, final Map<Long, Integer> cache, final int a,
			final int b) {
		final int lo = Math.min(a, b);
		final int hi = Math.max(a, b);
		final long key = ((long) lo << 32) | (hi & 0xFFFFFFFFL);
		final Integer existing = cache.get(key);
		if (existing != null) return existing.intValue();
		final float[] va = verts.get(a);
		final float[] vb = verts.get(b);
		final int idx = verts.size();
		addNormalized(verts, va[0] + vb[0], va[1] + vb[1], va[2] + vb[2]);
		cache.put(key, idx);
		return idx;
	}
}
