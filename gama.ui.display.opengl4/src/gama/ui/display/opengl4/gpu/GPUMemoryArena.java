/*******************************************************************************************************
 *
 * GPUMemoryArena.java, in gama.ui.display.opengl4, is part of the source code of the GAMA modeling and simulation
 * platform (v.2025-03).
 *
 * (c) 2007-2026 UMI 209 UMMISCO IRD/SU & Partners (IRIT, MIAT, ESPACE-DEV, CTU)
 *
 * Visit https://github.com/gama-platform/gama for license information and contacts.
 *
 ********************************************************************************************************/
package gama.ui.display.opengl4.gpu;

import java.nio.ByteBuffer;
import java.nio.IntBuffer;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

import com.jogamp.opengl.GL;
import com.jogamp.opengl.GL4;

/**
 * Shared-VAO slab allocator for static and retained compact 24-byte mesh geometry in OpenGL 4.1 Core.
 *
 * <p>
 * Each standard slab holds 4 MiB of packed vertices ({@value #DEFAULT_SLAB_VERTICES} vertices) and 2 MiB of 32-bit
 * triangle indices ({@value #DEFAULT_SLAB_INDICES} indices). Per-vertex pick ID buffers are allocated lazily only for
 * slabs that receive pick IDs, sized 1:1 with the slab vertex capacity so {@code baseVertex} indexing matches across
 * both buffers. Freed ranges are coalesced immediately. Single allocations larger than a default slab receive a
 * dedicated right-sized slab that is released as soon as it becomes empty.
 * </p>
 *
 * <p>
 * Must only be accessed from the GL thread owning the attached {@link GL4StateTracker} context.
 * </p>
 */
public final class GPUMemoryArena {

	/** Default vertex capacity per standard slab ({@code 4 MiB / 24 B = 174,762} vertices). */
	public static final int DEFAULT_SLAB_VERTICES = (4 * 1024 * 1024) / VertexLayouts.MESH_STRIDE;

	/** Default index capacity per standard slab ({@code 2 MiB / 4 B = 524,288} indices). */
	public static final int DEFAULT_SLAB_INDICES = (2 * 1024 * 1024) / Integer.BYTES;

	/** Default hard VRAM budget across all slabs (128 MiB). */
	public static final long DEFAULT_MAX_BYTES = 128L * 1024L * 1024L;

	/**
	 * Immutable handle describing an allocated slice inside a slab VAO/VBO/IBO.
	 *
	 * @param slabIndex
	 *            slab slot index in this arena
	 * @param vao
	 *            OpenGL VAO bound for drawing this slice
	 * @param baseVertex
	 *            starting vertex index (for {@code glDrawElementsBaseVertex})
	 * @param vertexCount
	 *            number of vertices in the slice
	 * @param firstIndex
	 *            starting index offset in {@code int} elements (multiply by 4 for byte offset)
	 * @param indexCount
	 *            number of triangle indices in the slice
	 * @param hasPickIds
	 *            whether per-vertex pick IDs were uploaded for this slice
	 * @param byteSize
	 *            total allocated bytes attributed to this slice
	 */
	public record ArenaSlice(int slabIndex, int vao, int baseVertex, int vertexCount, int firstIndex, int indexCount,
			boolean hasPickIds, long byteSize) {
	}

	/**
	 * Sorted, disjoint, non-adjacent free-range list with immediate left/right coalescing. Package-private to allow
	 * direct verification without an OpenGL context.
	 */
	static final class FreeBlockList {

		private static final class Block {
			int start;
			int length;

			Block(final int start, final int length) {
				this.start = start;
				this.length = length;
			}
		}

		private final List<Block> blocks = new ArrayList<>();

		FreeBlockList(final int totalCapacity) {
			if (totalCapacity > 0) {
				blocks.add(new Block(0, totalCapacity));
			}
		}

		/** Returns the starting element offset for a first-fit range, or {@code -1} if none fits. */
		int allocate(final int count) {
			if (count <= 0) return -1;
			for (int i = 0; i < blocks.size(); i++) {
				final Block block = blocks.get(i);
				if (block.length >= count) {
					final int start = block.start;
					if (block.length == count) {
						blocks.remove(i);
					} else {
						block.start += count;
						block.length -= count;
					}
					return start;
				}
			}
			return -1;
		}

		/** Returns {@code [start, start + length)} to the free list and coalesces any adjacent neighbors. */
		void free(final int start, final int length) {
			if (length <= 0) return;
			final long end = (long) start + length;

			int insertIdx = 0;
			while (insertIdx < blocks.size() && blocks.get(insertIdx).start < start) {
				insertIdx++;
			}

			final Block prev = insertIdx > 0 ? blocks.get(insertIdx - 1) : null;
			final Block next = insertIdx < blocks.size() ? blocks.get(insertIdx) : null;

			if (prev != null && (long) prev.start + prev.length > start) {
				throw new IllegalStateException("Double-free or overlapping block with previous free range");
			}
			if (next != null && end > next.start) {
				throw new IllegalStateException("Double-free or overlapping block with next free range");
			}

			final boolean mergePrev = prev != null && (long) prev.start + prev.length == start;
			final boolean mergeNext = next != null && end == next.start;

			if (mergePrev && mergeNext) {
				prev.length += length + next.length;
				blocks.remove(insertIdx);
			} else if (mergePrev) {
				prev.length += length;
			} else if (mergeNext) {
				next.start = start;
				next.length += length;
			} else {
				blocks.add(insertIdx, new Block(start, length));
			}
		}

		int blockCount() { return blocks.size(); }

		int totalFree() {
			int sum = 0;
			for (final Block block : blocks) {
				sum += block.length;
			}
			return sum;
		}

		int startOf(final int index) { return blocks.get(index).start; }

		int lengthOf(final int index) { return blocks.get(index).length; }
	}

	private static final class Slab {
		final int index;
		final long generation;
		final int vao;
		final int vertexVbo;
		final int indexVbo;
		int pickVbo;
		final int vertexCapacity;
		final int indexCapacity;
		final boolean oversized;
		final FreeBlockList freeVertices;
		final FreeBlockList freeIndices;
		int usedVertices;
		int usedIndices;

		Slab(final int index, final long generation, final int vao, final int vertexVbo, final int indexVbo,
				final int pickVbo, final int vertexCapacity, final int indexCapacity, final boolean oversized) {
			this.index = index;
			this.generation = generation;
			this.vao = vao;
			this.vertexVbo = vertexVbo;
			this.indexVbo = indexVbo;
			this.pickVbo = pickVbo;
			this.vertexCapacity = vertexCapacity;
			this.indexCapacity = indexCapacity;
			this.oversized = oversized;
			this.freeVertices = new FreeBlockList(vertexCapacity);
			this.freeIndices = new FreeBlockList(indexCapacity);
		}

		boolean hasPickBuffer() { return pickVbo != 0; }

		boolean isEmpty() { return usedVertices == 0 && usedIndices == 0; }

		long byteCapacity() {
			return (long) vertexCapacity * VertexLayouts.MESH_STRIDE + (long) indexCapacity * Integer.BYTES
					+ (pickVbo != 0 ? (long) vertexCapacity * Integer.BYTES : 0L);
		}
	}

	private final GL4StateTracker stateTracker;
	private final GL4Diagnostics diagnostics;
	private final List<Slab> slabs = new ArrayList<>();
	private final Set<ArenaSlice> activeSlices = new HashSet<>();
	private final int[] singleId = new int[1];

	private long maxBytes = DEFAULT_MAX_BYTES;
	private long nextSlabGeneration = 1L;
	private long usedBytes;
	private long capacityBytes;

	/**
	 * Creates a GPU memory arena bound to the given context state tracker and optional diagnostics sink.
	 *
	 * @param stateTracker
	 *            per-context GL state tracker supplying the live {@link GL4} handle
	 * @param diagnostics
	 *            optional diagnostics recorder (may be {@code null})
	 */
	public GPUMemoryArena(final GL4StateTracker stateTracker, final GL4Diagnostics diagnostics) {
		this.stateTracker = stateTracker;
		this.diagnostics = diagnostics;
	}

	/**
	 * Updates the hard VRAM allocation cap in bytes.
	 *
	 * @param maxBytes
	 *            positive maximum byte capacity across all slabs
	 */
	public void setMaxBytes(final long maxBytes) {
		if (maxBytes <= 0L) throw new IllegalArgumentException("maxBytes must be positive: " + maxBytes);
		this.maxBytes = maxBytes;
	}

	/**
	 * Allocates and uploads a static/retained mesh slice into a shared slab VAO (or a dedicated right-sized slab if
	 * larger than the default slab capacity).
	 *
	 * @param vertices
	 *            tightly packed 24-byte mesh vertices (remaining bytes must be a positive multiple of
	 *            {@link VertexLayouts#MESH_STRIDE})
	 * @param indices
	 *            32-bit triangle indices relative to the slice's first vertex (remaining count must be positive)
	 * @param optPickIds
	 *            optional per-vertex 32-bit pick IDs matching {@code vertexCount}, or {@code null}
	 * @return handle to the uploaded slice
	 * @throws IllegalStateException
	 *             if the GL context is unavailable or the hard VRAM cap would be exceeded
	 */
	public ArenaSlice allocate(final ByteBuffer vertices, final IntBuffer indices, final IntBuffer optPickIds) {
		if (vertices == null || !vertices.hasRemaining()) {
			throw new IllegalArgumentException("vertices must be non-null and non-empty");
		}
		if (vertices.remaining() % VertexLayouts.MESH_STRIDE != 0) {
			throw new IllegalArgumentException(
					"vertices byte count must be a multiple of " + VertexLayouts.MESH_STRIDE + ": "
							+ vertices.remaining());
		}
		if (indices == null || !indices.hasRemaining()) {
			throw new IllegalArgumentException("indices must be non-null and non-empty");
		}

		final int vertexCount = vertices.remaining() / VertexLayouts.MESH_STRIDE;
		final int indexCount = indices.remaining();
		final boolean hasPickIds = optPickIds != null && optPickIds.hasRemaining();
		if (hasPickIds && optPickIds.remaining() != vertexCount) {
			throw new IllegalArgumentException("optPickIds count (" + optPickIds.remaining()
					+ ") must match vertexCount (" + vertexCount + ")");
		}

		final GL4 gl = requireGL();
		final boolean oversized = vertexCount > DEFAULT_SLAB_VERTICES || indexCount > DEFAULT_SLAB_INDICES;

		Slab slab = null;
		int baseVertex = -1;
		int firstIndex = -1;

		if (!oversized) {
			// Prefer slabs matching pick-buffer presence so non-pick slabs never allocate a pick VBO.
			for (final Slab candidate : slabs) {
				if (candidate == null || candidate.oversized || candidate.hasPickBuffer() != hasPickIds) {
					continue;
				}
				final int v = candidate.freeVertices.allocate(vertexCount);
				if (v < 0) {
					continue;
				}
				final int idx = candidate.freeIndices.allocate(indexCount);
				if (idx < 0) {
					candidate.freeVertices.free(v, vertexCount);
					continue;
				}
				slab = candidate;
				baseVertex = v;
				firstIndex = idx;
				break;
			}

			// If no matching slab has room and adding a new slab would exceed the cap, allow lazy pick attachment
			// on an existing non-pick slab with space before failing.
			if (slab == null && hasPickIds && wouldExceedCap(slabBytes(DEFAULT_SLAB_VERTICES, DEFAULT_SLAB_INDICES, true))) {
				for (final Slab candidate : slabs) {
					if (candidate == null || candidate.oversized || candidate.hasPickBuffer()) {
						continue;
					}
					final long pickBytes = (long) candidate.vertexCapacity * Integer.BYTES;
					if (wouldExceedCap(pickBytes)) {
						continue;
					}
					final int v = candidate.freeVertices.allocate(vertexCount);
					if (v < 0) {
						continue;
					}
					final int idx = candidate.freeIndices.allocate(indexCount);
					if (idx < 0) {
						candidate.freeVertices.free(v, vertexCount);
						continue;
					}
					attachLazyPickBuffer(gl, candidate, !candidate.isEmpty());
					slab = candidate;
					baseVertex = v;
					firstIndex = idx;
					break;
				}
			}
		}

		if (slab == null) {
			final int vCap = oversized ? vertexCount : DEFAULT_SLAB_VERTICES;
			final int iCap = oversized ? indexCount : DEFAULT_SLAB_INDICES;
			final long neededBytes = slabBytes(vCap, iCap, hasPickIds);
			reclaimEmptyNormalSlabsIfNeeded(gl, neededBytes);
			if (capacityBytes + neededBytes > maxBytes) {
				throw new IllegalStateException("GPUMemoryArena hard VRAM cap exceeded: used=" + usedBytes
						+ " capacity=" + capacityBytes + " requestedSlab=" + neededBytes + " max=" + maxBytes);
			}
			slab = createSlab(gl, vCap, iCap, hasPickIds, oversized);
			baseVertex = slab.freeVertices.allocate(vertexCount);
			firstIndex = slab.freeIndices.allocate(indexCount);
		}

		final long vertexByteLen = (long) vertexCount * VertexLayouts.MESH_STRIDE;
		final long indexByteLen = (long) indexCount * Integer.BYTES;

		gl.glBindBuffer(GL.GL_ARRAY_BUFFER, slab.vertexVbo);
		gl.glBufferSubData(GL.GL_ARRAY_BUFFER, (long) baseVertex * VertexLayouts.MESH_STRIDE, vertexByteLen, vertices);

		stateTracker.bindVao(slab.vao);
		gl.glBufferSubData(GL.GL_ELEMENT_ARRAY_BUFFER, (long) firstIndex * Integer.BYTES, indexByteLen, indices);

		long pickByteLen = 0L;
		if (hasPickIds) {
			pickByteLen = (long) vertexCount * Integer.BYTES;
			gl.glBindBuffer(GL.GL_ARRAY_BUFFER, slab.pickVbo);
			gl.glBufferSubData(GL.GL_ARRAY_BUFFER, (long) baseVertex * Integer.BYTES, pickByteLen, optPickIds);
		}

		slab.usedVertices += vertexCount;
		slab.usedIndices += indexCount;

		final long sliceBytes = vertexByteLen + indexByteLen + pickByteLen;
		usedBytes += sliceBytes;

		final ArenaSlice slice = new ArenaSlice(slab.index, slab.vao, baseVertex, vertexCount, firstIndex, indexCount,
				hasPickIds, sliceBytes);
		activeSlices.add(slice);
		recordStats();
		return slice;
	}

	/**
	 * Frees a previously allocated slice, coalescing its vertex/index ranges. Idempotent for {@code null} or already
	 * freed slices. Empty oversized slabs are deleted immediately.
	 *
	 * @param slice
	 *            slice handle to release
	 */
	public void free(final ArenaSlice slice) {
		if (slice == null || !activeSlices.remove(slice)) return;
		if (slice.slabIndex() < 0 || slice.slabIndex() >= slabs.size()) return;
		final Slab slab = slabs.get(slice.slabIndex());
		if (slab == null) return;

		slab.freeVertices.free(slice.baseVertex(), slice.vertexCount());
		slab.freeIndices.free(slice.firstIndex(), slice.indexCount());
		slab.usedVertices -= slice.vertexCount();
		slab.usedIndices -= slice.indexCount();
		usedBytes = Math.max(0L, usedBytes - slice.byteSize());

		if (slab.oversized && slab.isEmpty()) {
			final GL4 gl = stateTracker != null ? stateTracker.getGL() : null;
			if (gl != null) {
				deleteSlab(gl, slab);
			}
		}
		recordStats();
	}

	/**
	 * Returns the OpenGL VAO name for {@code slabIndex}.
	 *
	 * @param slabIndex
	 *            slab slot index
	 * @return OpenGL VAO handle
	 */
	public int getVao(final int slabIndex) { return requireSlab(slabIndex).vao; }

	/**
	 * Returns the OpenGL vertex buffer object name for {@code slabIndex}.
	 *
	 * @param slabIndex
	 *            slab slot index
	 * @return OpenGL VBO handle
	 */
	public int getVertexVbo(final int slabIndex) { return requireSlab(slabIndex).vertexVbo; }

	/**
	 * Returns the OpenGL element index buffer object name for {@code slabIndex}.
	 *
	 * @param slabIndex
	 *            slab slot index
	 * @return OpenGL IBO handle
	 */
	public int getIndexVbo(final int slabIndex) { return requireSlab(slabIndex).indexVbo; }

	/**
	 * Returns the monotonic generation counter of the slab at {@code slabIndex}, incremented on every new slab
	 * creation so callers can detect slab replacement even when OpenGL reuses buffer handle IDs.
	 *
	 * @param slabIndex
	 *            slab slot index
	 * @return monotonic slab generation
	 */
	public long getSlabGeneration(final int slabIndex) { return requireSlab(slabIndex).generation; }

	/** Returns total allocated bytes across all active slices. */
	public long getUsedBytes() { return usedBytes; }

	/** Returns total committed GPU buffer capacity across all live slabs. */
	public long getCapacityBytes() { return capacityBytes; }

	/**
	 * Deletes every allocated slab VAO, VBO, IBO, and optional pick-ID VBO and resets arena accounting.
	 */
	public void dispose() {
		final GL4 gl = stateTracker != null ? stateTracker.getGL() : null;
		if (gl != null) {
			stateTracker.bindVao(0);
			for (int i = 0; i < slabs.size(); i++) {
				final Slab slab = slabs.get(i);
				if (slab != null) {
					deleteSlab(gl, slab);
				}
			}
		}
		slabs.clear();
		activeSlices.clear();
		usedBytes = 0L;
		capacityBytes = 0L;
		recordStats();
	}

	private Slab createSlab(final GL4 gl, final int vertexCapacity, final int indexCapacity, final boolean withPickVbo,
			final boolean oversized) {
		gl.glGenVertexArrays(1, singleId, 0);
		final int vao = singleId[0];

		gl.glGenBuffers(1, singleId, 0);
		final int vertexVbo = singleId[0];
		gl.glBindBuffer(GL.GL_ARRAY_BUFFER, vertexVbo);
		gl.glBufferData(GL.GL_ARRAY_BUFFER, (long) vertexCapacity * VertexLayouts.MESH_STRIDE, null, GL.GL_STATIC_DRAW);

		gl.glGenBuffers(1, singleId, 0);
		final int indexVbo = singleId[0];
		stateTracker.bindVao(vao);
		gl.glBindBuffer(GL.GL_ELEMENT_ARRAY_BUFFER, indexVbo);
		gl.glBufferData(GL.GL_ELEMENT_ARRAY_BUFFER, (long) indexCapacity * Integer.BYTES, null, GL.GL_STATIC_DRAW);

		int pickVbo = 0;
		if (withPickVbo) {
			gl.glGenBuffers(1, singleId, 0);
			pickVbo = singleId[0];
			gl.glBindBuffer(GL.GL_ARRAY_BUFFER, pickVbo);
			gl.glBufferData(GL.GL_ARRAY_BUFFER, (long) vertexCapacity * Integer.BYTES, null, GL.GL_STATIC_DRAW);
		}

		VertexLayouts.configureMeshVao(gl, vertexVbo, indexVbo, pickVbo);

		int slot = -1;
		for (int i = 0; i < slabs.size(); i++) {
			if (slabs.get(i) == null) {
				slot = i;
				break;
			}
		}
		if (slot < 0) {
			slot = slabs.size();
			slabs.add(null);
		}
		final Slab slab = new Slab(slot, nextSlabGeneration++, vao, vertexVbo, indexVbo, pickVbo, vertexCapacity,
				indexCapacity, oversized);
		slabs.set(slot, slab);
		capacityBytes += slab.byteCapacity();
		return slab;
	}

	private void attachLazyPickBuffer(final GL4 gl, final Slab slab, final boolean zeroInitialize) {
		final int byteLen = Math.multiplyExact(slab.vertexCapacity, Integer.BYTES);
		gl.glGenBuffers(1, singleId, 0);
		final int pickVbo = singleId[0];
		gl.glBindBuffer(GL.GL_ARRAY_BUFFER, pickVbo);
		// Zero-fill when existing non-pick slices share this slab so their vertices read pick ID 0.
		final ByteBuffer initData = zeroInitialize ? ByteBuffer.allocateDirect(byteLen) : null;
		gl.glBufferData(GL.GL_ARRAY_BUFFER, byteLen, initData, GL.GL_STATIC_DRAW);
		slab.pickVbo = pickVbo;
		capacityBytes += byteLen;

		stateTracker.bindVao(slab.vao);
		VertexLayouts.configureMeshVao(gl, slab.vertexVbo, slab.indexVbo, pickVbo);
	}

	private void reclaimEmptyNormalSlabsIfNeeded(final GL4 gl, final long neededBytes) {
		if (capacityBytes + neededBytes <= maxBytes) return;
		for (int i = 0; i < slabs.size() && capacityBytes + neededBytes > maxBytes; i++) {
			final Slab slab = slabs.get(i);
			if (slab != null && !slab.oversized && slab.isEmpty()) {
				deleteSlab(gl, slab);
			}
		}
	}

	private void deleteSlab(final GL4 gl, final Slab slab) {
		stateTracker.bindVao(0);
		capacityBytes = Math.max(0L, capacityBytes - slab.byteCapacity());

		singleId[0] = slab.vao;
		gl.glDeleteVertexArrays(1, singleId, 0);

		singleId[0] = slab.vertexVbo;
		gl.glDeleteBuffers(1, singleId, 0);

		singleId[0] = slab.indexVbo;
		gl.glDeleteBuffers(1, singleId, 0);

		if (slab.pickVbo != 0) {
			singleId[0] = slab.pickVbo;
			gl.glDeleteBuffers(1, singleId, 0);
			slab.pickVbo = 0;
		}

		slabs.set(slab.index, null);
	}

	private boolean wouldExceedCap(final long extraBytes) { return capacityBytes + extraBytes > maxBytes; }

	private static long slabBytes(final int vertexCap, final int indexCap, final boolean withPick) {
		return (long) vertexCap * VertexLayouts.MESH_STRIDE + (long) indexCap * Integer.BYTES
				+ (withPick ? (long) vertexCap * Integer.BYTES : 0L);
	}

	private Slab requireSlab(final int slabIndex) {
		if (slabIndex < 0 || slabIndex >= slabs.size()) {
			throw new IllegalArgumentException("Invalid slab index: " + slabIndex);
		}
		final Slab slab = slabs.get(slabIndex);
		if (slab == null) {
			throw new IllegalArgumentException("Slab has been released: " + slabIndex);
		}
		return slab;
	}

	private GL4 requireGL() {
		if (stateTracker == null || stateTracker.getGL() == null) {
			throw new IllegalStateException("GPUMemoryArena requires an attached GL4 context");
		}
		return stateTracker.getGL();
	}

	private void recordStats() {
		if (diagnostics != null) {
			diagnostics.recordArenaStats(usedBytes, capacityBytes);
		}
	}
}
