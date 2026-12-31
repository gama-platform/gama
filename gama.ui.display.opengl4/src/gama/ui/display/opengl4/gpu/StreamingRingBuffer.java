/*******************************************************************************************************
 *
 * StreamingRingBuffer.java, in gama.ui.display.opengl4, is part of the source code of the GAMA modeling and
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
import java.nio.FloatBuffer;
import java.util.ArrayList;
import java.util.List;

import com.jogamp.opengl.GL;
import com.jogamp.opengl.GL2ES2;
import com.jogamp.opengl.GL4;

import gama.dev.DEBUG;

/**
 * Triple-buffered OpenGL 4.1 Core dynamic streaming VBO using per-frame buffer orphaning and unsynchronized write
 * mapping so per-frame instance, polyline, and SDF uploads never stall the GPU pipeline.
 *
 * <p>
 * <strong>OpenGL 4.1 Core constraint:</strong> without {@code GL_MAP_PERSISTENT_BIT}, drawing from a currently mapped
 * buffer raises {@code GL_INVALID_OPERATION}. Callers <strong>MUST</strong> call {@link #flush()} (or
 * {@link #endFrame()}) before issuing any GL draw call that reads from a returned {@link StreamRange} or
 * {@link StreamSlice}.
 * </p>
 *
 * <p>
 * Must only be accessed from the GL thread owning the attached {@link GL4StateTracker} context.
 * </p>
 */
public final class StreamingRingBuffer {

	/** Number of ring slots kept in flight. */
	public static final int SLOT_COUNT = 3;

	/** Initial capacity per ring slot (4 MiB). */
	public static final int INITIAL_SLOT_BYTES = 4 * 1024 * 1024;

	/** Hard upper capacity per ring slot (32 MiB). */
	public static final int MAX_SLOT_BYTES = 32 * 1024 * 1024;

	private static final int MAP_FLAGS = GL.GL_MAP_WRITE_BIT | GL.GL_MAP_UNSYNCHRONIZED_BIT;

	/**
	 * Direct-write mapped slice inside the active streaming VBO for the current frame.
	 *
	 * @param vbo
	 *            OpenGL VBO handle backing this slice
	 * @param byteOffset
	 *            aligned byte offset within {@code vbo}
	 * @param byteLength
	 *            slice length in bytes
	 * @param mappedSlice
	 *            native-order byte buffer view covering {@code [byteOffset, byteOffset + byteLength)}
	 */
	public record StreamSlice(int vbo, long byteOffset, int byteLength, ByteBuffer mappedSlice) {
	}

	/**
	 * Completed upload range inside a streaming VBO for the current frame.
	 *
	 * @param vbo
	 *            OpenGL VBO handle backing this range
	 * @param byteOffset
	 *            aligned byte offset within {@code vbo}
	 * @param byteLength
	 *            range length in bytes
	 */
	public record StreamRange(int vbo, long byteOffset, int byteLength) {
	}

	private final GL4StateTracker stateTracker;
	private final GL4Diagnostics diagnostics;
	private final int[] vbos = new int[SLOT_COUNT];
	private final int[] capacities = new int[SLOT_COUNT];
	@SuppressWarnings ("unchecked") private final List<Integer>[] retiredVbos = new List[SLOT_COUNT];
	private final int[] singleId = new int[1];

	private boolean initialized;
	private int currentSlot = SLOT_COUNT - 1;
	private int writeOffset;
	private int mappedBaseOffset;
	private long frameBytesUploaded;
	private ByteBuffer mappedBuffer;
	private FloatBuffer mappedFloatView;

	/**
	 * Creates a streaming ring buffer bound to the given state tracker and optional diagnostics recorder.
	 *
	 * @param stateTracker
	 *            per-context GL state tracker supplying the live {@link GL4} handle
	 * @param diagnostics
	 *            optional diagnostics recorder (may be {@code null})
	 */
	public StreamingRingBuffer(final GL4StateTracker stateTracker, final GL4Diagnostics diagnostics) {
		this.stateTracker = stateTracker;
		this.diagnostics = diagnostics;
		for (int i = 0; i < SLOT_COUNT; i++) {
			retiredVbos[i] = new ArrayList<>();
		}
	}

	/**
	 * Allocates the three initial streaming VBO slots using the current context from {@link GL4StateTracker}.
	 */
	public void initialize() {
		initialize(requireGL());
	}

	/**
	 * Allocates the three initial streaming VBO slots on {@code gl}.
	 *
	 * @param gl
	 *            current GL4 context
	 */
	public void initialize(final GL4 gl) {
		if (initialized) return;
		gl.glGenBuffers(SLOT_COUNT, vbos, 0);
		for (int i = 0; i < SLOT_COUNT; i++) {
			capacities[i] = INITIAL_SLOT_BYTES;
			gl.glBindBuffer(GL.GL_ARRAY_BUFFER, vbos[i]);
			gl.glBufferData(GL.GL_ARRAY_BUFFER, INITIAL_SLOT_BYTES, null, GL2ES2.GL_STREAM_DRAW);
		}
		currentSlot = SLOT_COUNT - 1;
		writeOffset = 0;
		mappedBaseOffset = 0;
		frameBytesUploaded = 0L;
		mappedBuffer = null;
		mappedFloatView = null;
		initialized = true;
	}

	/**
	 * Advances to the next ring slot, reclaims any buffers retired from this slot 3 frames earlier, resets the write
	 * cursor, and orphans the slot storage for stall-free unsynchronized mapping.
	 */
	public void beginFrame() {
		final GL4 gl = requireGL();
		if (!initialized) {
			initialize(gl);
		}
		if (mappedBuffer != null) {
			unmapCurrent(gl);
		}

		currentSlot = (currentSlot + 1) % SLOT_COUNT;
		deleteRetired(gl, currentSlot);

		writeOffset = 0;
		frameBytesUploaded = 0L;

		gl.glBindBuffer(GL.GL_ARRAY_BUFFER, vbos[currentSlot]);
		gl.glBufferData(GL.GL_ARRAY_BUFFER, capacities[currentSlot], null, GL2ES2.GL_STREAM_DRAW);
	}

	/**
	 * Reserves an aligned region of the active frame slot and returns a native-order direct-write slice.
	 *
	 * <p>
	 * Callers <strong>MUST</strong> finish writing to {@link StreamSlice#mappedSlice()} before making any subsequent
	 * {@link #reserve(int, int)}, {@link #upload(ByteBuffer, int)}, {@link #uploadFloats(float[], int, int)},
	 * {@link #flush()}, or {@link #endFrame()} call, because a later call may grow or unmap the backing VBO and
	 * invalidate the returned buffer view. Callers must also call {@link #flush()} (or {@link #endFrame()}) before
	 * drawing from the returned VBO range.
	 * </p>
	 *
	 * <p>
	 * If the slot grows mid-frame, the previous VBO is retained until this slot wraps around 3 frames later so any
	 * {@link StreamRange} returned earlier in the same frame remains valid.
	 * </p>
	 *
	 * @param byteLength
	 *            number of bytes to reserve
	 * @param alignment
	 *            required byte alignment (values {@code <= 1} impose no padding)
	 * @return reserved slice mapped for write access until the next mutating call, {@link #flush()}, or
	 *         {@link #endFrame()}
	 */
	public StreamSlice reserve(final int byteLength, final int alignment) {
		final GL4 gl = requireGL();
		ensureReady(gl);
		if (byteLength <= 0) {
			return new StreamSlice(vbos[currentSlot], 0L, 0, null);
		}
		final int alignedOffset = allocateOffset(gl, byteLength, alignment);
		final int localOffset = alignedOffset - mappedBaseOffset;
		final ByteBuffer slice = mappedBuffer.slice(localOffset, byteLength).order(ByteOrder.nativeOrder());
		frameBytesUploaded += byteLength;
		return new StreamSlice(vbos[currentSlot], alignedOffset, byteLength, slice);
	}

	/**
	 * Copies all remaining bytes from {@code src} into an aligned region of the active frame slot without advancing
	 * {@code src}'s position. Call {@link #flush()} (or {@link #endFrame()}) before drawing from the returned range.
	 *
	 * @param src
	 *            source byte buffer
	 * @param alignment
	 *            required byte alignment (values {@code <= 1} impose no padding)
	 * @return GPU buffer handle and byte range for drawing
	 */
	public StreamRange upload(final ByteBuffer src, final int alignment) {
		final GL4 gl = requireGL();
		ensureReady(gl);
		if (src == null || !src.hasRemaining()) {
			return new StreamRange(vbos[currentSlot], 0L, 0);
		}
		final int byteLength = src.remaining();
		final int alignedOffset = allocateOffset(gl, byteLength, alignment);
		final int localOffset = alignedOffset - mappedBaseOffset;
		mappedBuffer.put(localOffset, src, src.position(), byteLength);
		frameBytesUploaded += byteLength;
		return new StreamRange(vbos[currentSlot], alignedOffset, byteLength);
	}

	/**
	 * Copies {@code floatCount} floats from {@code src} starting at index 0 into an aligned region of the active frame
	 * slot. Call {@link #flush()} (or {@link #endFrame()}) before drawing from the returned range.
	 *
	 * @param src
	 *            source float array
	 * @param floatCount
	 *            number of floats to copy
	 * @param alignment
	 *            required byte alignment (values {@code <= 1} impose no padding)
	 * @return GPU buffer handle and byte range for drawing
	 */
	public StreamRange uploadFloats(final float[] src, final int floatCount, final int alignment) {
		final GL4 gl = requireGL();
		ensureReady(gl);
		if (src == null || floatCount <= 0) {
			return new StreamRange(vbos[currentSlot], 0L, 0);
		}
		if (floatCount > src.length) {
			throw new IllegalArgumentException("floatCount (" + floatCount + ") exceeds array length (" + src.length + ")");
		}
		final int byteLength = Math.multiplyExact(floatCount, Float.BYTES);
		final int alignedOffset = allocateOffset(gl, byteLength, alignment);
		final int localOffset = alignedOffset - mappedBaseOffset;
		if ((localOffset & 3) == 0) {
			mappedFloatView.put(localOffset >>> 2, src, 0, floatCount);
		} else {
			mappedBuffer.slice(localOffset, byteLength).order(ByteOrder.nativeOrder()).asFloatBuffer().put(src, 0,
					floatCount);
		}
		frameBytesUploaded += byteLength;
		return new StreamRange(vbos[currentSlot], alignedOffset, byteLength);
	}

	/**
	 * Unmaps the active streaming slot so GL 4.1 Core draw calls may safely read from previously uploaded ranges.
	 * Subsequent uploads in the same frame automatically re-map only the remaining tail subrange starting at the
	 * current write offset.
	 */
	public void flush() {
		final GL4 gl = stateTracker != null ? stateTracker.getGL() : null;
		if (mappedBuffer != null && gl != null) {
			unmapCurrent(gl);
		}
	}

	/**
	 * Unmaps the active slot if mapped, reports total bytes streamed this frame to {@link GL4Diagnostics}, and resets
	 * the per-frame upload counter.
	 */
	public void endFrame() {
		flush();
		if (diagnostics != null && frameBytesUploaded > 0L) {
			diagnostics.recordStreamingUpload(frameBytesUploaded);
		}
		frameBytesUploaded = 0L;
	}

	/**
	 * Unmaps any active mapping and deletes all active and retired streaming VBOs.
	 */
	public void dispose() {
		final GL4 gl = stateTracker != null ? stateTracker.getGL() : null;
		if (gl != null) {
			if (mappedBuffer != null) {
				unmapCurrent(gl);
			}
			for (int i = 0; i < SLOT_COUNT; i++) {
				if (vbos[i] != 0) {
					singleId[0] = vbos[i];
					gl.glDeleteBuffers(1, singleId, 0);
					vbos[i] = 0;
				}
				capacities[i] = 0;
				deleteRetired(gl, i);
			}
		} else {
			for (int i = 0; i < SLOT_COUNT; i++) {
				vbos[i] = 0;
				capacities[i] = 0;
				retiredVbos[i].clear();
			}
		}
		mappedBuffer = null;
		mappedFloatView = null;
		writeOffset = 0;
		mappedBaseOffset = 0;
		frameBytesUploaded = 0L;
		initialized = false;
	}

	private int allocateOffset(final GL4 gl, final int byteLength, final int alignment) {
		if (byteLength > MAX_SLOT_BYTES) {
			throw new IllegalArgumentException(
					"Requested streaming upload (" + byteLength + " B) exceeds MAX_SLOT_BYTES (" + MAX_SLOT_BYTES + " B)");
		}
		int alignedOffset = alignUp(writeOffset, alignment);
		final long requiredEnd = (long) alignedOffset + byteLength;
		if (requiredEnd > capacities[currentSlot]) {
			growCurrentSlot(gl, requiredEnd);
			alignedOffset = 0;
		}
		if (mappedBuffer == null) {
			// Map from alignedOffset so post-flush re-maps skip alignment padding and keep localOffset == 0.
			mapCurrent(gl, alignedOffset);
		}
		writeOffset = alignedOffset + byteLength;
		return alignedOffset;
	}

	private void growCurrentSlot(final GL4 gl, final long requiredEnd) {
		long newCap = capacities[currentSlot];
		while (newCap < requiredEnd && newCap < MAX_SLOT_BYTES) {
			newCap = Math.min(newCap * 2L, MAX_SLOT_BYTES);
		}
		if (requiredEnd > newCap) {
			throw new IllegalStateException("StreamingRingBuffer slot exceeded MAX_SLOT_BYTES (" + MAX_SLOT_BYTES
					+ " B): required=" + requiredEnd + " B");
		}
		if (mappedBuffer != null) {
			unmapCurrent(gl);
		}
		// Keep the old VBO alive until this slot wraps around 3 frames later so earlier StreamRanges stay valid.
		retiredVbos[currentSlot].add(vbos[currentSlot]);

		gl.glGenBuffers(1, singleId, 0);
		final int newVbo = singleId[0];
		vbos[currentSlot] = newVbo;
		capacities[currentSlot] = (int) newCap;
		writeOffset = 0;

		gl.glBindBuffer(GL.GL_ARRAY_BUFFER, newVbo);
		gl.glBufferData(GL.GL_ARRAY_BUFFER, newCap, null, GL2ES2.GL_STREAM_DRAW);
	}

	private void mapCurrent(final GL4 gl, final int baseOffset) {
		final int mapLength = capacities[currentSlot] - baseOffset;
		gl.glBindBuffer(GL.GL_ARRAY_BUFFER, vbos[currentSlot]);
		final ByteBuffer mapped = gl.glMapBufferRange(GL.GL_ARRAY_BUFFER, baseOffset, mapLength, MAP_FLAGS);
		if (mapped == null) {
			throw new IllegalStateException("glMapBufferRange returned null for streaming VBO offset=" + baseOffset
					+ " length=" + mapLength + " B");
		}
		mapped.order(ByteOrder.nativeOrder());
		mappedBaseOffset = baseOffset;
		mappedBuffer = mapped;
		mappedFloatView = mapped.asFloatBuffer();
	}

	private void unmapCurrent(final GL4 gl) {
		gl.glBindBuffer(GL.GL_ARRAY_BUFFER, vbos[currentSlot]);
		if (!gl.glUnmapBuffer(GL.GL_ARRAY_BUFFER)) {
			DEBUG.LOG("[OpenGL4] glUnmapBuffer returned false for streaming VBO " + vbos[currentSlot]
					+ " (buffer store may have been invalidated)");
		}
		mappedBaseOffset = 0;
		mappedBuffer = null;
		mappedFloatView = null;
	}

	private void deleteRetired(final GL4 gl, final int slot) {
		final List<Integer> retired = retiredVbos[slot];
		for (int i = 0; i < retired.size(); i++) {
			singleId[0] = retired.get(i);
			gl.glDeleteBuffers(1, singleId, 0);
		}
		retired.clear();
	}

	private void ensureReady(final GL4 gl) {
		if (!initialized) {
			initialize(gl);
		}
	}

	private GL4 requireGL() {
		if (stateTracker == null || stateTracker.getGL() == null) {
			throw new IllegalStateException("StreamingRingBuffer requires an attached GL4 context");
		}
		return stateTracker.getGL();
	}

	private static int alignUp(final int offset, final int alignment) {
		if (alignment <= 1) return offset;
		if ((alignment & (alignment - 1)) == 0) {
			final int mask = alignment - 1;
			return (offset + mask) & ~mask;
		}
		final int rem = offset % alignment;
		return rem == 0 ? offset : offset + (alignment - rem);
	}
}
