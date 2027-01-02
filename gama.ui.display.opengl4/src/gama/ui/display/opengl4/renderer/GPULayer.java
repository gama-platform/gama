/*******************************************************************************************************
 *
 * GPULayer.java, in gama.ui.display.opengl4, is part of the source code of the GAMA modeling and simulation
 * platform (v.2025-03).
 *
 * (c) 2007-2026 UMI 209 UMMISCO IRD/SU & Partners (IRIT, MIAT, ESPACE-DEV, CTU)
 *
 * Visit https://github.com/gama-platform/gama for license information and contacts.
 *
 ********************************************************************************************************/
package gama.ui.display.opengl4.renderer;

import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.nio.FloatBuffer;
import java.nio.IntBuffer;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Deque;
import java.util.List;

import com.jogamp.opengl.GL;
import com.jogamp.opengl.GL4;

import gama.ui.display.opengl4.gpu.GPUMemoryArena;
import gama.ui.display.opengl4.gpu.StreamingRingBuffer;
import gama.ui.display.opengl4.gpu.VertexLayouts;
import gama.ui.display.opengl4.protocol.Chart3DScene;
import gama.ui.display.opengl4.protocol.LayerDescriptor;
import gama.ui.display.opengl4.protocol.LayerPacket;

/**
 * GPU-resident state for a single display layer, holding zero simulation, agent, layer, JTS, or SWT references.
 *
 * <p>
 * <b>Paused camera orbit retention:</b> GAMA only sends a {@link LayerPacket} when a layer's content changes or the
 * simulation steps—not on every camera-orbit redraw while paused. Therefore every {@link UploadedSlice} persists in
 * GPU memory until replaced or evicted: merged triangle meshes live in {@link GPUMemoryArena}, non-trace instance /
 * polyline / SDF2D streams reuse per-layer dynamic VBOs updated via {@code glBufferSubData} (grown only when needed),
 * and trace slices own dedicated static VBOs kept in a bounded FIFO ring of size
 * {@code max(1, descriptor.traceCapacity())}.
 * </p>
 */
public final class GPULayer {

	private static final int INITIAL_STREAM_BYTES = 16 * 1024;
	private static final int MAX_IDLE_REUSABLE_VBOS = 32;

	/** GPU-resident merged indexed triangle mesh batch backed by {@link GPUMemoryArena}. */
	public record UploadedMesh(GPUMemoryArena.ArenaSlice slice, int textureAssetId, boolean transparent, boolean lit,
			boolean textured, boolean premultiplyTex, boolean castShadow) {
	}

	/** GPU-resident instanced mesh batch backed by an owned or layer-pooled VBO. */
	public record UploadedInstances(int meshAssetId, int builtInMeshId, int textureAssetId, int altTextureAssetId,
			boolean transparent, boolean usesAtlasUv, int instanceVbo, boolean ownsVbo, long byteOffset,
			int instanceCount) {
	}

	/** GPU-resident instanced polyline segment batch backed by an owned or layer-pooled VBO. */
	public record UploadedPolylines(boolean transparent, boolean worldSpaceWidth, int segmentVbo, boolean ownsVbo,
			long byteOffset, int segmentCount) {
	}

	/** GPU-resident instanced 2D SDF quad batch backed by an owned or layer-pooled VBO. */
	public record UploadedSdf2D(boolean transparent, int quadVbo, boolean ownsVbo, long byteOffset, int quadCount) {
	}

	/** Reusable layer-owned VBO avoiding per-step {@code glGenBuffers}/{@code glDeleteBuffers} churn. */
	private static final class ReusableVbo {
		int handle;
		int capacityBytes;

		ReusableVbo(final int handle, final int capacityBytes) {
			this.handle = handle;
			this.capacityBytes = capacityBytes;
		}
	}

	/** Single retained revision (or one ring entry of a trace layer). */
	public static final class UploadedSlice {
		final long revision;
		final List<UploadedMesh> meshes;
		final List<UploadedInstances> instances;
		final List<UploadedPolylines> polylines;
		final List<UploadedSdf2D> sdf2Ds;
		final LayerPacket.FieldData[] fields;
		final LayerPacket.TextCommand[] texts;
		final LayerPacket.ImageQuad[] imageQuads;
		final Chart3DScene chart3D;
		final boolean hasOpaqueHaloOrSelection;
		final boolean hasTransparentHaloOrSelection;
		final boolean hasOpaqueGlow;
		final boolean hasTransparentGlow;
		private final List<ReusableVbo> borrowedVbos;

		UploadedSlice(final long revision, final List<UploadedMesh> meshes, final List<UploadedInstances> instances,
				final List<UploadedPolylines> polylines, final List<UploadedSdf2D> sdf2Ds,
				final LayerPacket.FieldData[] fields, final LayerPacket.TextCommand[] texts,
				final LayerPacket.ImageQuad[] imageQuads, final Chart3DScene chart3D,
				final boolean hasOpaqueHaloOrSelection, final boolean hasTransparentHaloOrSelection,
				final boolean hasOpaqueGlow, final boolean hasTransparentGlow, final List<ReusableVbo> borrowedVbos) {
			this.revision = revision;
			this.meshes = meshes;
			this.instances = instances;
			this.polylines = polylines;
			this.sdf2Ds = sdf2Ds;
			this.fields = fields;
			this.texts = texts;
			this.imageQuads = imageQuads;
			this.chart3D = chart3D;
			this.hasOpaqueHaloOrSelection = hasOpaqueHaloOrSelection;
			this.hasTransparentHaloOrSelection = hasTransparentHaloOrSelection;
			this.hasOpaqueGlow = hasOpaqueGlow;
			this.hasTransparentGlow = hasTransparentGlow;
			this.borrowedVbos = borrowedVbos;
		}

		public long revision() { return revision; }

		public List<UploadedMesh> meshes() { return meshes; }

		public List<UploadedInstances> instances() { return instances; }

		public List<UploadedPolylines> polylines() { return polylines; }

		public List<UploadedSdf2D> sdf2Ds() { return sdf2Ds; }

		public LayerPacket.FieldData[] fields() { return fields; }

		public LayerPacket.TextCommand[] texts() { return texts; }

		public LayerPacket.ImageQuad[] imageQuads() { return imageQuads; }

		public Chart3DScene chart3D() { return chart3D; }

		/** Returns {@code true} if any opaque instance or SDF2D primitive in this slice emits halo/selection. */
		public boolean hasOpaqueHaloOrSelection() { return hasOpaqueHaloOrSelection; }

		/** Returns {@code true} if any instance or SDF2D primitive in this slice emits a halo or selection mask. */
		public boolean hasHaloOrSelection() { return hasOpaqueHaloOrSelection || hasTransparentHaloOrSelection; }

		/** Returns {@code true} if any opaque instance in this slice emits emissive glow into {@code oHaloMask}. */
		public boolean hasOpaqueGlow() { return hasOpaqueGlow; }

		/** Returns {@code true} if any instance in this slice emits emissive glow into {@code oHaloMask}. */
		public boolean hasGlow() { return hasOpaqueGlow || hasTransparentGlow; }

		public boolean isEmpty() {
			return meshes.isEmpty() && instances.isEmpty() && polylines.isEmpty() && sdf2Ds.isEmpty()
					&& fields.length == 0 && texts.length == 0 && imageQuads.length == 0
					&& (chart3D == null || chart3D.isEmpty());
		}

		/** Frees every arena slice and deletes every slice-owned static VBO. */
		void dispose(final GL4 gl, final GPUMemoryArena arena, final int[] singleId) {
			if (arena != null) {
				for (final UploadedMesh mesh : meshes) {
					arena.free(mesh.slice());
				}
			}
			meshes.clear();

			if (gl != null) {
				for (final UploadedInstances inst : instances) {
					if (inst.ownsVbo() && inst.instanceVbo() != 0) {
						singleId[0] = inst.instanceVbo();
						gl.glDeleteBuffers(1, singleId, 0);
					}
				}
				for (final UploadedPolylines poly : polylines) {
					if (poly.ownsVbo() && poly.segmentVbo() != 0) {
						singleId[0] = poly.segmentVbo();
						gl.glDeleteBuffers(1, singleId, 0);
					}
				}
				for (final UploadedSdf2D sdf : sdf2Ds) {
					if (sdf.ownsVbo() && sdf.quadVbo() != 0) {
						singleId[0] = sdf.quadVbo();
						gl.glDeleteBuffers(1, singleId, 0);
					}
				}
			}
			instances.clear();
			polylines.clear();
			sdf2Ds.clear();
		}
	}

	private final int layerId;
	private LayerDescriptor descriptor;
	private final Deque<UploadedSlice> slices = new ArrayDeque<>();
	private final Deque<ReusableVbo> idleVbos = new ArrayDeque<>();
	private final int[] singleId = new int[1];

	// Four independent direct scratch buffers so interleaved vertex, index, pick-ID, and float uploads never alias.
	private ByteBuffer uploadVertexBytes;
	private IntBuffer uploadIndexInts;
	private IntBuffer uploadPickInts;
	private FloatBuffer uploadFloats;

	/** Creates a GPU layer shell holding {@code descriptor}. */
	public GPULayer(final LayerDescriptor descriptor) {
		this.layerId = descriptor.layerId();
		this.descriptor = descriptor;
	}

	public int getLayerId() { return layerId; }

	public LayerDescriptor getDescriptor() { return descriptor; }

	/** Updates descriptor metadata in O(1) without touching resident GPU buffers; trims trace history if shrunk. */
	public void setDescriptor(final GL4 gl, final GPUMemoryArena arena, final LayerDescriptor descriptor) {
		this.descriptor = descriptor;
		if (descriptor.traceCapacity() > 0) {
			trimTraceTo(gl, arena, descriptor.traceCapacity());
		} else {
			trimTraceTo(gl, arena, 1);
		}
	}

	/** Returns the retained slices ordered oldest-to-newest. */
	public Deque<UploadedSlice> getSlices() { return slices; }

	/** Returns {@code true} if no slice carries any drawable geometry, field, text, or image quad. */
	public boolean isEmpty() {
		for (final UploadedSlice slice : slices) {
			if (!slice.isEmpty()) return false;
		}
		return true;
	}

	/**
	 * Computes trace fading opacity for {@code sliceIndex} (0 = oldest, {@code slices.size() - 1} = newest).
	 */
	public float sliceFadeAlpha(final int sliceIndex) {
		final int count = slices.size();
		if (!descriptor.fading() || count <= 1) return 1.0f;
		return Math.clamp((sliceIndex + 1f) / count, 0f, 1f);
	}

	/**
	 * Uploads {@code packet} either as a replacement slice or appended to this layer's trace ring.
	 *
	 * <p>
	 * Instance, polyline, and SDF2D streams are stored in persistent layer-owned reusable VBOs (non-trace) or dedicated
	 * slice-owned static VBOs (trace) rather than single-frame {@code ring} slots so repeated camera-orbit redraws
	 * while paused never observe overwritten ring-buffer memory.
	 * </p>
	 */
	public void replaceOrAppend(final GL4 gl, final GPUMemoryArena arena, final StreamingRingBuffer ring,
			final LayerPacket packet, final boolean retainStatic) {
		if (packet == null) return;
		final int traceCap = descriptor.traceCapacity();
		final boolean appendMode = packet.appendTrace() && traceCap > 0;

		if (!appendMode) {
			recycleAllSlices(gl, arena);
		}

		final List<UploadedMesh> uploadedMeshes = new ArrayList<>();
		final List<UploadedInstances> uploadedInstances = new ArrayList<>();
		final List<UploadedPolylines> uploadedPolylines = new ArrayList<>();
		final List<UploadedSdf2D> uploadedSdfs = new ArrayList<>();
		final List<ReusableVbo> borrowedVbos = appendMode ? null : new ArrayList<>();
		final boolean ownsVbo = appendMode || retainStatic;
		boolean hasOpaqueHaloOrSelection = false;
		boolean hasTransparentHaloOrSelection = false;
		boolean hasOpaqueGlow = false;
		boolean hasTransparentGlow = false;
		boolean success = false;
		try {
			final LayerPacket.MeshBatch[] meshBatches = packet.meshBatches();
			if (meshBatches != null && arena != null) {
				for (final LayerPacket.MeshBatch batch : meshBatches) {
					if (batch == null || batch.vertexCount() <= 0 || batch.indexCount() <= 0
							|| batch.vertices24B() == null || batch.indices() == null) {
						continue;
					}
					final int vBytes = Math.multiplyExact(batch.vertexCount(), VertexLayouts.MESH_STRIDE);
					final ByteBuffer vBuf = acquireVertexByteScratch(vBytes);
					vBuf.clear();
					vBuf.put(batch.vertices24B(), 0, vBytes);
					vBuf.flip();

					final IntBuffer iBuf = acquireIndexIntScratch(batch.indexCount());
					iBuf.clear();
					iBuf.put(batch.indices(), 0, batch.indexCount());
					iBuf.flip();

					IntBuffer pBuf = null;
					if (batch.optPickIds() != null && batch.optPickIds().length >= batch.vertexCount()) {
						pBuf = acquirePickIntScratch(batch.vertexCount());
						pBuf.clear();
						pBuf.put(batch.optPickIds(), 0, batch.vertexCount());
						pBuf.flip();
					}

					final GPUMemoryArena.ArenaSlice slice = arena.allocate(vBuf, iBuf, pBuf);
					uploadedMeshes.add(new UploadedMesh(slice, batch.textureAssetId(), batch.transparent(), batch.lit(),
							batch.textured(), batch.premultiplyTex(), batch.castShadow()));
				}
			}

			final LayerPacket.InstanceBucket[] instBuckets = packet.instanceBuckets();
			if (instBuckets != null && gl != null) {
				for (final LayerPacket.InstanceBucket bucket : instBuckets) {
					if (bucket == null || bucket.instanceCount() <= 0 || bucket.instanceData() == null) continue;
					final int floatCount = Math.multiplyExact(bucket.instanceCount(),
							VertexLayouts.INSTANCE_STRIDE_FLOATS);
					final float[] data = bucket.instanceData();
					final boolean isTransp = bucket.transparent();
					boolean needHalo = isTransp ? !hasTransparentHaloOrSelection : !hasOpaqueHaloOrSelection;
					boolean needGlow = isTransp ? !hasTransparentGlow : !hasOpaqueGlow;
					if (needHalo || needGlow) {
						for (int idx = 0; idx < floatCount && (needHalo || needGlow);
								idx += VertexLayouts.INSTANCE_STRIDE_FLOATS) {
							final int packedHaloGlow = Float.floatToRawIntBits(data[idx + 14]);
							if (packedHaloGlow != 0) {
								if (needHalo && Float.float16ToFloat((short) (packedHaloGlow & 0xFFFF)) > 0f) {
									if (isTransp) {
										hasTransparentHaloOrSelection = true;
									} else {
										hasOpaqueHaloOrSelection = true;
									}
									needHalo = false;
								}
								if (needGlow && Float.float16ToFloat((short) ((packedHaloGlow >>> 16) & 0xFFFF)) > 0f) {
									if (isTransp) {
										hasTransparentGlow = true;
									} else {
										hasOpaqueGlow = true;
									}
									needGlow = false;
								}
							}
							if (needHalo
									&& (Float.floatToRawIntBits(data[idx + 15]) & VertexLayouts.FLAG_SELECTED) != 0) {
								if (isTransp) {
									hasTransparentHaloOrSelection = true;
								} else {
									hasOpaqueHaloOrSelection = true;
								}
								needHalo = false;
							}
						}
					}
					final int vbo = uploadFloatStream(gl, data, floatCount, ownsVbo, borrowedVbos);
					uploadedInstances.add(new UploadedInstances(bucket.meshAssetId(), bucket.builtInMeshId(),
							bucket.textureAssetId(), bucket.altTextureAssetId(), bucket.transparent(),
							bucket.usesAtlasUv(), vbo, ownsVbo, 0L, bucket.instanceCount()));
				}
			}

			final LayerPacket.PolylineBatch[] polyBatches = packet.polylineBatches();
			if (polyBatches != null && gl != null) {
				for (final LayerPacket.PolylineBatch batch : polyBatches) {
					if (batch == null || batch.segmentCount() <= 0 || batch.segmentData() == null) continue;
					final int floatCount = Math.multiplyExact(batch.segmentCount(),
							VertexLayouts.POLYLINE_STRIDE_FLOATS);
					final int vbo = uploadFloatStream(gl, batch.segmentData(), floatCount, ownsVbo, borrowedVbos);
					uploadedPolylines.add(new UploadedPolylines(batch.transparent(), batch.worldSpaceWidth(), vbo,
							ownsVbo, 0L, batch.segmentCount()));
				}
			}

			final LayerPacket.Sdf2DBatch[] sdfBatches = packet.sdf2DBatches();
			if (sdfBatches != null && gl != null) {
				for (final LayerPacket.Sdf2DBatch batch : sdfBatches) {
					if (batch == null || batch.quadCount() <= 0 || batch.quadData() == null) continue;
					final int floatCount = Math.multiplyExact(batch.quadCount(), VertexLayouts.SDF2D_STRIDE_FLOATS);
					final float[] data = batch.quadData();
					final boolean isTransp = batch.transparent();
					final boolean needHalo = isTransp ? !hasTransparentHaloOrSelection : !hasOpaqueHaloOrSelection;
					if (needHalo) {
						for (int idx = 0; idx < floatCount; idx += VertexLayouts.SDF2D_STRIDE_FLOATS) {
							final int flags = Float.floatToRawIntBits(data[idx + 11]);
							if ((flags & VertexLayouts.SDF_FLAG_SELECTED) != 0
									|| ((flags & VertexLayouts.SDF_FLAG_HALO) != 0 && data[idx + 7] > 0f)) {
								if (isTransp) {
									hasTransparentHaloOrSelection = true;
								} else {
									hasOpaqueHaloOrSelection = true;
								}
								break;
							}
						}
					}
					final int vbo = uploadFloatStream(gl, data, floatCount, ownsVbo, borrowedVbos);
					uploadedSdfs.add(new UploadedSdf2D(batch.transparent(), vbo, ownsVbo, 0L, batch.quadCount()));
				}
			}

			final UploadedSlice slice = new UploadedSlice(packet.revision(), uploadedMeshes, uploadedInstances,
					uploadedPolylines, uploadedSdfs,
					packet.fields() != null ? packet.fields() : new LayerPacket.FieldData[0],
					packet.texts() != null ? packet.texts() : new LayerPacket.TextCommand[0],
					packet.imageQuads() != null ? packet.imageQuads() : new LayerPacket.ImageQuad[0],
					packet.chart3D(),
					hasOpaqueHaloOrSelection, hasTransparentHaloOrSelection, hasOpaqueGlow, hasTransparentGlow,
					borrowedVbos);
			slices.addLast(slice);
			success = true;

			if (appendMode) {
				trimTraceTo(gl, arena, Math.max(1, traceCap));
			}
		} finally {
			if (!success) {
				final UploadedSlice partial = new UploadedSlice(packet.revision(), uploadedMeshes, uploadedInstances,
						uploadedPolylines, uploadedSdfs, new LayerPacket.FieldData[0], new LayerPacket.TextCommand[0],
						new LayerPacket.ImageQuad[0], null, false, false, false, false, borrowedVbos);
				disposeSlice(gl, arena, partial);
			}
		}
	}

	/** Frees every slice, arena allocation, slice-owned VBO, and idle reusable VBO. */
	public void dispose(final GL4 gl, final GPUMemoryArena arena) {
		for (final UploadedSlice slice : slices) {
			slice.dispose(gl, arena, singleId);
			if (slice.borrowedVbos != null && gl != null) {
				for (final ReusableVbo vbo : slice.borrowedVbos) {
					if (vbo.handle != 0) {
						singleId[0] = vbo.handle;
						gl.glDeleteBuffers(1, singleId, 0);
						vbo.handle = 0;
					}
				}
				slice.borrowedVbos.clear();
			}
		}
		slices.clear();
		if (gl != null) {
			for (final ReusableVbo vbo : idleVbos) {
				if (vbo.handle != 0) {
					singleId[0] = vbo.handle;
					gl.glDeleteBuffers(1, singleId, 0);
					vbo.handle = 0;
				}
			}
		}
		idleVbos.clear();
		uploadVertexBytes = null;
		uploadIndexInts = null;
		uploadPickInts = null;
		uploadFloats = null;
	}

	private void trimTraceTo(final GL4 gl, final GPUMemoryArena arena, final int maxSlices) {
		while (slices.size() > maxSlices) {
			final UploadedSlice oldest = slices.pollFirst();
			if (oldest != null) {
				disposeSlice(gl, arena, oldest);
			}
		}
	}

	private void recycleAllSlices(final GL4 gl, final GPUMemoryArena arena) {
		while (!slices.isEmpty()) {
			disposeSlice(gl, arena, slices.pollFirst());
		}
	}

	private void disposeSlice(final GL4 gl, final GPUMemoryArena arena, final UploadedSlice slice) {
		slice.dispose(gl, arena, singleId);
		if (slice.borrowedVbos != null) {
			for (final ReusableVbo vbo : slice.borrowedVbos) {
				if (vbo.handle == 0) continue;
				if (idleVbos.size() < MAX_IDLE_REUSABLE_VBOS) {
					idleVbos.addLast(vbo);
				} else if (gl != null) {
					singleId[0] = vbo.handle;
					gl.glDeleteBuffers(1, singleId, 0);
					vbo.handle = 0;
				}
			}
			slice.borrowedVbos.clear();
		}
	}

	private int uploadFloatStream(final GL4 gl, final float[] src, final int floatCount, final boolean dedicatedStatic,
			final List<ReusableVbo> borrowedOut) {
		final int byteLen = Math.multiplyExact(floatCount, Float.BYTES);
		final FloatBuffer fBuf = acquireFloatScratch(floatCount);
		fBuf.clear();
		fBuf.put(src, 0, floatCount);
		fBuf.flip();

		if (dedicatedStatic) {
			gl.glGenBuffers(1, singleId, 0);
			final int vbo = singleId[0];
			gl.glBindBuffer(GL.GL_ARRAY_BUFFER, vbo);
			gl.glBufferData(GL.GL_ARRAY_BUFFER, byteLen, fBuf, GL.GL_STATIC_DRAW);
			return vbo;
		}

		ReusableVbo reusable = idleVbos.pollFirst();
		if (reusable == null) {
			gl.glGenBuffers(1, singleId, 0);
			final int initialCap = Math.max(byteLen, INITIAL_STREAM_BYTES);
			reusable = new ReusableVbo(singleId[0], initialCap);
			gl.glBindBuffer(GL.GL_ARRAY_BUFFER, reusable.handle);
			gl.glBufferData(GL.GL_ARRAY_BUFFER, initialCap, null, GL.GL_DYNAMIC_DRAW);
			gl.glBufferSubData(GL.GL_ARRAY_BUFFER, 0L, byteLen, fBuf);
		} else {
			gl.glBindBuffer(GL.GL_ARRAY_BUFFER, reusable.handle);
			if (byteLen > reusable.capacityBytes) {
				final int newCap = Math.max(byteLen, reusable.capacityBytes * 2);
				reusable.capacityBytes = newCap;
				gl.glBufferData(GL.GL_ARRAY_BUFFER, newCap, null, GL.GL_DYNAMIC_DRAW);
			}
			gl.glBufferSubData(GL.GL_ARRAY_BUFFER, 0L, byteLen, fBuf);
		}
		if (borrowedOut != null) {
			borrowedOut.add(reusable);
		}
		return reusable.handle;
	}

	private ByteBuffer acquireVertexByteScratch(final int requiredBytes) {
		if (uploadVertexBytes == null || uploadVertexBytes.capacity() < requiredBytes) {
			final int alloc = Math.max(requiredBytes, 64 * 1024);
			uploadVertexBytes = ByteBuffer.allocateDirect(alloc).order(ByteOrder.nativeOrder());
		}
		return uploadVertexBytes;
	}

	private IntBuffer acquireIndexIntScratch(final int requiredInts) {
		if (uploadIndexInts == null || uploadIndexInts.capacity() < requiredInts) {
			final int alloc = Math.max(requiredInts, 16 * 1024);
			uploadIndexInts = ByteBuffer.allocateDirect(Math.multiplyExact(alloc, Integer.BYTES))
					.order(ByteOrder.nativeOrder()).asIntBuffer();
		}
		return uploadIndexInts;
	}

	private IntBuffer acquirePickIntScratch(final int requiredInts) {
		if (uploadPickInts == null || uploadPickInts.capacity() < requiredInts) {
			final int alloc = Math.max(requiredInts, 16 * 1024);
			uploadPickInts = ByteBuffer.allocateDirect(Math.multiplyExact(alloc, Integer.BYTES))
					.order(ByteOrder.nativeOrder()).asIntBuffer();
		}
		return uploadPickInts;
	}

	private FloatBuffer acquireFloatScratch(final int requiredFloats) {
		if (uploadFloats == null || uploadFloats.capacity() < requiredFloats) {
			final int alloc = Math.max(requiredFloats, 16 * 1024);
			uploadFloats = ByteBuffer.allocateDirect(Math.multiplyExact(alloc, Float.BYTES))
					.order(ByteOrder.nativeOrder()).asFloatBuffer();
		}
		return uploadFloats;
	}
}
