/*******************************************************************************************************
 *
 * PickingPass.java, in gama.ui.display.opengl4, is part of the source code of the GAMA modeling and simulation
 * platform (v.2025-03).
 *
 * (c) 2007-2026 UMI 209 UMMISCO IRD/SU & Partners (IRIT, MIAT, ESPACE-DEV, CTU)
 *
 * Visit https://github.com/gama-platform/gama for license information and contacts.
 *
 ********************************************************************************************************/
package gama.ui.display.opengl4.renderer.passes;

import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.nio.FloatBuffer;
import java.nio.IntBuffer;
import java.util.Deque;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

import org.joml.Matrix4f;
import org.joml.Vector3f;

import com.jogamp.opengl.GL;
import com.jogamp.opengl.GL2ES2;
import com.jogamp.opengl.GL2ES3;
import com.jogamp.opengl.GL2GL3;
import com.jogamp.opengl.GL4;

import gama.ui.display.opengl4.gpu.FramebufferPool;
import gama.ui.display.opengl4.gpu.GL4StateTracker;
import gama.ui.display.opengl4.gpu.GPUMemoryArena;
import gama.ui.display.opengl4.gpu.MeshLibrary;
import gama.ui.display.opengl4.gpu.ShaderLibrary;
import gama.ui.display.opengl4.gpu.UniformBuffers;
import gama.ui.display.opengl4.gpu.VertexLayouts;
import gama.ui.display.opengl4.protocol.FrameDescriptor;
import gama.ui.display.opengl4.protocol.LayerDescriptor;
import gama.ui.display.opengl4.protocol.LayerPacket;
import gama.ui.display.opengl4.protocol.PickResult;
import gama.ui.display.opengl4.renderer.GL4RenderGraph;
import gama.ui.display.opengl4.renderer.GPULayer;

/**
 * Persistent offscreen {@code GL_R32UI} GPU picking pass supporting arbitrary layer IDs via a per-pass slot table
 * ({@code slot 1..255 -> layerId}) and exact world-coordinate unprojection from depth readback.
 *
 * <p>
 * Pure GPU pass: zero simulation, agent, layer, AWT, JTS, or SWT references, zero {@code glGet*} calls, and zero
 * per-click framebuffer allocation.
 * </p>
 */
public final class PickingPass implements GL4RenderGraph.PickingPass {

	private static final int QUAD_VERTEX_COUNT = 6;
	private static final int MAX_SLOTS = 256; // slot 0 reserved for background
	private static final int[] ZERO_UINT = { 0 };
	private static final float[] DEPTH_CLEAR = { 1.0f };
	private static final PickResult NO_HIT = new PickResult(PickResult.LAYER_NONE, PickResult.PICK_WORLD, 0f, 0f, 0f,
			false);

	/** Dedicated VAO per arena slab so instanced divisor attributes (5..9) never pollute static slab VAOs. */
	private static final class InstancedSlabVao {
		final int vao;
		long slabGeneration = -1L;

		InstancedSlabVao(final int vao) {
			this.vao = vao;
		}
	}

	private final FieldPass fieldPass;
	private final Map<Integer, InstancedSlabVao> instancedVaos = new HashMap<>();
	private final int[] slotToLayerId = new int[MAX_SLOTS];
	private final IntBuffer pickIdBuf = ByteBuffer.allocateDirect(Integer.BYTES).order(ByteOrder.nativeOrder())
			.asIntBuffer();
	private final FloatBuffer depthBuf = ByteBuffer.allocateDirect(Float.BYTES).order(ByteOrder.nativeOrder())
			.asFloatBuffer();
	private final int[] singleId = new int[1];

	private final Matrix4f layerModel = new Matrix4f();
	private final Matrix4f quadModel = new Matrix4f();
	private final Matrix4f screenOrtho = new Matrix4f();
	private final Vector3f scratchWorld = new Vector3f();
	private final Vector3f scratchNear = new Vector3f();
	private final Vector3f scratchFar = new Vector3f();

	private ShaderLibrary.Program instancedProgram;
	private ShaderLibrary.Program mergedPickProgram;
	private ShaderLibrary.Program uniformProgram;
	private ShaderLibrary.Program fieldProgram;
	private ShaderLibrary.Program polyProgram;
	private ShaderLibrary.Program sdfProgram;

	private int polyVao;
	private int sdfVao;
	private int emptyVao;
	private boolean initialized;

	/** Creates a picking pass optionally sharing cached height textures with {@code fieldPass}. */
	public PickingPass(final FieldPass fieldPass) {
		this.fieldPass = fieldPass;
	}

	/** Compiles picking shader variants and allocates dedicated polyline, SDF2D, and empty VAOs. */
	public void initialize(final GL4 gl, final ShaderLibrary shaders, final GL4StateTracker state) {
		if (initialized) return;

		instancedProgram = shaders.getOrLoad(gl, "picking_mesh_instanced", "picking_mesh.vert", "picking.frag",
				"INSTANCED");
		mergedPickProgram = shaders.getOrLoad(gl, "picking_mesh_merged", "picking_mesh.vert", "picking.frag",
				"HAS_PICK_IDS");
		uniformProgram = shaders.getOrLoad(gl, "picking_mesh_uniform", "picking_mesh.vert", "picking.frag",
				"USE_UNIFORM_PICK_ID");
		fieldProgram = shaders.getOrLoad(gl, "picking_field", "field.vert", "picking.frag", "USE_UNIFORM_PICK_ID");
		state.bindProgram(fieldProgram.id());
		fieldProgram.setInt(gl, "uHeightTex", 0);
		state.bindProgram(0);

		polyProgram = shaders.getOrLoad(gl, "picking_poly", "picking_poly.vert", "picking_poly.frag");
		sdfProgram = shaders.getOrLoad(gl, "picking_sdf", "picking_sdf.vert", "picking_sdf.frag");

		gl.glGenVertexArrays(1, singleId, 0);
		polyVao = singleId[0];
		gl.glGenVertexArrays(1, singleId, 0);
		sdfVao = singleId[0];
		gl.glGenVertexArrays(1, singleId, 0);
		emptyVao = singleId[0];
		initialized = true;
	}

	@Override
	public PickResult pick(final GL4RenderGraph.RenderContext ctx, final int physX, final int physY) {
		if (ctx == null || ctx.frame() == null) return NO_HIT;

		final GL4 gl = ctx.gl();
		final GL4StateTracker state = ctx.state();
		final FramebufferPool fbos = ctx.framebuffers();
		final FrameDescriptor frame = ctx.frame();
		if (!initialized) {
			initialize(gl, ctx.shaders(), state);
		}

		final int mainW = fbos.getMainWidth();
		final int mainH = fbos.getMainHeight();
		if (mainW <= 0 || mainH <= 0) return NO_HIT;

		fbos.ensurePickingBuffers(gl);
		final int pickFbo = fbos.getPickingFbo();
		final int physW = Math.max(1, ctx.physW());
		final int physH = Math.max(1, ctx.physH());

		// Map top-down physical input pixels into the picking buffer bounds, then flip Y for GL bottom-up glReadPixels.
		final int clampedPhysX = Math.clamp(physX, 0, physW - 1);
		final int clampedPhysY = Math.clamp(physY, 0, physH - 1);
		final int readX = mainW == physW ? clampedPhysX
				: Math.clamp(Math.round((float) clampedPhysX * mainW / physW), 0, mainW - 1);
		final int topDownY = mainH == physH ? clampedPhysY
				: Math.clamp(Math.round((float) clampedPhysY * mainH / physH), 0, mainH - 1);
		final int readY = mainH - 1 - topDownY;

		state.bindFramebuffer(GL.GL_FRAMEBUFFER, pickFbo);
		state.setViewport(0, 0, mainW, mainH);
		state.disableScissor();
		state.setPolygonMode(GL2GL3.GL_FILL);
		// Disable face culling during picking so flipped ImageQuads and back-facing 2D shapes remain selectable.
		state.setCull(false, GL.GL_BACK, GL.GL_CCW);
		state.setDepth(true, true, GL.GL_LEQUAL);
		// Integer GL_R32UI attachments reject blending; disable both blend and dither while picking.
		state.setBlend(false, GL.GL_ONE, GL.GL_ZERO);
		gl.glDisable(GL.GL_DITHER);
		gl.glDrawBuffer(GL.GL_COLOR_ATTACHMENT0);
		gl.glReadBuffer(GL.GL_COLOR_ATTACHMENT0);

		int packed = 0;
		float depth = 1.0f;
		int nextSlot = 1;

		try {
			gl.glClearBufferuiv(GL2ES3.GL_COLOR, 0, ZERO_UINT, 0);
			gl.glClearBufferfv(GL2ES3.GL_DEPTH, 0, DEPTH_CLEAR, 0);

			final List<GPULayer> worldLayers = ctx.scene().getVisibleWorldLayers();
			nextSlot = renderLayers(ctx, frame, worldLayers, false, ctx.viewProj(), ctx.projection().m11(), nextSlot);

			gl.glPixelStorei(GL.GL_PACK_ALIGNMENT, 4);
			pickIdBuf.clear();
			gl.glReadPixels(readX, readY, 1, 1, GL2ES3.GL_RED_INTEGER, GL.GL_UNSIGNED_INT, pickIdBuf);
			packed = pickIdBuf.get(0);

			depthBuf.clear();
			gl.glReadPixels(readX, readY, 1, 1, GL2ES2.GL_DEPTH_COMPONENT, GL.GL_FLOAT, depthBuf);
			depth = depthBuf.get(0);

			final List<GPULayer> screenLayers = ctx.scene().getVisibleScreenLayers();
			if (nextSlot < MAX_SLOTS && hasSelectableLayer(screenLayers)) {
				// Clear depth so selectable screen-space overlays always occlude world geometry underneath,
				// while preserving the already-read worldDepth for unprojection.
				gl.glClearBufferfv(GL2ES3.GL_DEPTH, 0, DEPTH_CLEAR, 0);
				screenOrtho.setOrtho(0f, Math.max(1, ctx.logicalW()), Math.max(1, ctx.logicalH()), 0f, -1000f, 1000f);
				nextSlot = renderLayers(ctx, frame, screenLayers, true, screenOrtho, screenOrtho.m11(), nextSlot);

				pickIdBuf.clear();
				gl.glReadPixels(readX, readY, 1, 1, GL2ES3.GL_RED_INTEGER, GL.GL_UNSIGNED_INT, pickIdBuf);
				final int screenPacked = pickIdBuf.get(0);
				if (screenPacked != packed) {
					packed = screenPacked;
				}
			}

			ctx.diagnostics().recordPickingPass();
		} finally {
			gl.glEnable(GL.GL_DITHER);
			state.setBlend(true, GL.GL_SRC_ALPHA, GL.GL_ONE_MINUS_SRC_ALPHA, GL.GL_SRC_ALPHA,
					GL.GL_ONE_MINUS_SRC_ALPHA);
			state.bindFramebuffer(GL.GL_FRAMEBUFFER, 0);
			state.setViewport(0, 0, ctx.physW(), ctx.physH());
		}

		unprojectWorldOrGround(ctx.invViewProj(), clampedPhysX, clampedPhysY, physW, physH, depth, scratchWorld);

		if (packed == 0) {
			return new PickResult(PickResult.LAYER_NONE, PickResult.PICK_WORLD, scratchWorld.x, scratchWorld.y,
					scratchWorld.z, false);
		}
		final int slot = (packed >>> 24) & 0xFF;
		final int localPickId = packed & VertexLayouts.PICK_ID_MASK;
		final int layerId = slot >= 1 && slot < nextSlot ? slotToLayerId[slot] : PickResult.LAYER_NONE;
		if (layerId == PickResult.LAYER_NONE || localPickId == 0) {
			return new PickResult(PickResult.LAYER_NONE, PickResult.PICK_WORLD, scratchWorld.x, scratchWorld.y,
					scratchWorld.z, false);
		}
		return new PickResult(layerId, localPickId, scratchWorld.x, scratchWorld.y, scratchWorld.z, true);
	}

	@Override
	public void dispose(final GL4 gl) {
		if (gl != null) {
			for (final InstancedSlabVao entry : instancedVaos.values()) {
				if (entry.vao != 0) {
					singleId[0] = entry.vao;
					gl.glDeleteVertexArrays(1, singleId, 0);
				}
			}
			deleteVao(gl, polyVao);
			deleteVao(gl, sdfVao);
			deleteVao(gl, emptyVao);
		}
		instancedVaos.clear();
		polyVao = 0;
		sdfVao = 0;
		emptyVao = 0;
		instancedProgram = null;
		mergedPickProgram = null;
		uniformProgram = null;
		fieldProgram = null;
		polyProgram = null;
		sdfProgram = null;
		initialized = false;
	}

	private static boolean hasSelectableLayer(final List<GPULayer> layers) {
		for (int i = 0; i < layers.size(); i++) {
			final LayerDescriptor desc = layers.get(i).getDescriptor();
			if (desc.visible() && desc.selectable() && desc.alpha() > 0.01f) return true;
		}
		return false;
	}

	private int renderLayers(final GL4RenderGraph.RenderContext ctx, final FrameDescriptor frame,
			final List<GPULayer> layers, final boolean screenSpace, final Matrix4f viewProj, final float proj11,
			int nextSlot) {
		final GL4 gl = ctx.gl();
		final GL4StateTracker state = ctx.state();
		final UniformBuffers ubos = ctx.uniformBuffers();
		final boolean mapOrder = frame.mapOrder();

		for (int layerIdx = 0; layerIdx < layers.size() && nextSlot < MAX_SLOTS; layerIdx++) {
			final GPULayer layer = layers.get(layerIdx);
			final LayerDescriptor desc = layer.getDescriptor();
			if (!desc.visible() || !desc.selectable() || desc.alpha() <= 0.01f) continue;

			final int slot = nextSlot++;
			slotToLayerId[slot] = desc.layerId();

			computeLayerModel(desc, frame.worldWidth(), frame.worldHeight(), screenSpace, layerModel);
			final float zOffset = !screenSpace && frame.zFightingEnabled() && !mapOrder
					? desc.order() * frame.zFactor() * Math.max(1f, frame.maxEnvDim()) * 1e-3f : 0f;
			ubos.uploadLayer(gl, layerModel, null, 1f, zOffset, desc.layerId(), 0);

			final Deque<GPULayer.UploadedSlice> slices = layer.getSlices();
			final boolean nonTrace = slices.size() <= 1 && desc.traceCapacity() <= 0;
			boolean layerUboDirty = false;
			for (final GPULayer.UploadedSlice slice : slices) {
				if (layerUboDirty) {
					ubos.uploadLayer(gl, layerModel, null, 1f, zOffset, desc.layerId(), 0);
					layerUboDirty = false;
				}
				// 1. Merged meshes (only those with per-vertex pick IDs uploaded).
				final List<GPULayer.UploadedMesh> meshes = slice.meshes();
				for (int i = 0; i < meshes.size(); i++) {
					final GPULayer.UploadedMesh mesh = meshes.get(i);
					final GPUMemoryArena.ArenaSlice arenaSlice = mesh.slice();
					if (arenaSlice == null || arenaSlice.indexCount() <= 0 || !arenaSlice.hasPickIds()) continue;
					state.bindProgram(mergedPickProgram.id());
					mergedPickProgram.setMat4(gl, "uPickViewProj", viewProj);
					setUint(gl, mergedPickProgram, "uLayerSlot", slot);
					state.bindVao(arenaSlice.vao());
					gl.glDrawElementsBaseVertex(GL.GL_TRIANGLES, arenaSlice.indexCount(), GL.GL_UNSIGNED_INT,
							(long) arenaSlice.firstIndex() * Integer.BYTES, arenaSlice.baseVertex());
				}

				// 2. Instanced built-in & asset meshes.
				final List<GPULayer.UploadedInstances> instances = slice.instances();
				for (int i = 0; i < instances.size(); i++) {
					final GPULayer.UploadedInstances inst = instances.get(i);
					if (inst.instanceCount() <= 0 || inst.instanceVbo() == 0) continue;
					final MeshLibrary.GPUMesh gpuMesh = inst.meshAssetId() > 0
							? ctx.meshes().getAsset(inst.meshAssetId())
							: ctx.meshes().getBuiltIn(inst.builtInMeshId());
					if (gpuMesh == null || gpuMesh.parts() == null) continue;

					state.bindProgram(instancedProgram.id());
					instancedProgram.setMat4(gl, "uPickViewProj", viewProj);
					setUint(gl, instancedProgram, "uLayerSlot", slot);

					for (final MeshLibrary.MeshPart part : gpuMesh.parts()) {
						if (part == null || part.slice() == null || part.slice().indexCount() <= 0) continue;
						final GPUMemoryArena.ArenaSlice arenaSlice = part.slice();
						final InstancedSlabVao entry = acquireInstancedVao(gl, state, ctx.arena(),
								arenaSlice.slabIndex(), inst.instanceVbo(), inst.byteOffset());
						state.bindVao(entry.vao);
						gl.glDrawElementsInstancedBaseVertex(GL.GL_TRIANGLES, arenaSlice.indexCount(),
								GL.GL_UNSIGNED_INT, (long) arenaSlice.firstIndex() * Integer.BYTES,
								inst.instanceCount(), arenaSlice.baseVertex());
					}
				}

				// 3. Polylines expanded at screen width.
				final List<GPULayer.UploadedPolylines> polylines = slice.polylines();
				if (!polylines.isEmpty()) {
					state.bindProgram(polyProgram.id());
					polyProgram.setMat4(gl, "uPickViewProj", viewProj);
					polyProgram.setFloat(gl, "uPickProj11", proj11);
					setUint(gl, polyProgram, "uLayerSlot", slot);
					state.bindVao(polyVao);
					for (int i = 0; i < polylines.size(); i++) {
						final GPULayer.UploadedPolylines batch = polylines.get(i);
						if (batch.segmentCount() <= 0 || batch.segmentVbo() == 0) continue;
						VertexLayouts.configurePolylineVao(gl, batch.segmentVbo());
						gl.glDrawArraysInstanced(GL.GL_TRIANGLES, 0, QUAD_VERTEX_COUNT, batch.segmentCount());
					}
				}

				// 4. SDF2D quads honoring exact circle/ellipse/rounded-rect boundaries.
				final List<GPULayer.UploadedSdf2D> sdfs = slice.sdf2Ds();
				if (!sdfs.isEmpty()) {
					state.bindProgram(sdfProgram.id());
					sdfProgram.setMat4(gl, "uPickViewProj", viewProj);
					sdfProgram.setFloat(gl, "uPickProj11", proj11);
					setUint(gl, sdfProgram, "uLayerSlot", slot);
					state.bindVao(sdfVao);
					for (int i = 0; i < sdfs.size(); i++) {
						final GPULayer.UploadedSdf2D batch = sdfs.get(i);
						if (batch.quadCount() <= 0 || batch.quadVbo() == 0) continue;
						VertexLayouts.configureSdf2DVao(gl, batch.quadVbo());
						gl.glDrawArraysInstanced(GL.GL_TRIANGLES, 0, QUAD_VERTEX_COUNT, batch.quadCount());
					}
				}

				// 5. World height-fields reusing FieldPass's cached GL_R32F elevation textures.
				if (!screenSpace && fieldPass != null) {
					final LayerPacket.FieldData[] fields = slice.fields();
					if (fields != null && fields.length > 0) {
						state.bindProgram(fieldProgram.id());
						setUint(gl, fieldProgram, "uLayerSlot", slot);
						state.bindVao(emptyVao);
						for (int fi = 0; fi < fields.length; fi++) {
							final LayerPacket.FieldData field = fields[fi];
							if (field == null || field.pickId() == 0 || field.cols() <= 0 || field.rows() <= 0) {
								continue;
							}
							final int heightTex = fieldPass.getHeightTexture(desc.layerId(), slice.revision(),
									nonTrace, fi);
							if (heightTex == 0) continue;
							final boolean hasAbove = Float.isFinite(field.above());
							state.bindTexture(0, GL.GL_TEXTURE_2D, heightTex);
							fieldProgram.setInt(gl, "uCols", field.cols());
							fieldProgram.setInt(gl, "uRows", field.rows());
							fieldProgram.setVec2(gl, "uWorldSize", field.worldWidth(), field.worldHeight());
							fieldProgram.setFloat(gl, "uZScale", field.zScale());
							fieldProgram.setFloat(gl, "uAbove", hasAbove ? field.above() : 0f);
							fieldProgram.setInt(gl, "uHasAbove", hasAbove ? 1 : 0);
							fieldProgram.setInt(gl, "uTriangulated", field.triangulated() ? 1 : 0);
							setUint(gl, fieldProgram, "uUniformPickId", field.pickId());
							gl.glDrawArraysInstanced(GL.GL_TRIANGLES, 0, QUAD_VERTEX_COUNT,
									field.cols() * field.rows());
						}
					}
				}

				// 6. Image quads using unit quad geometry.
				final LayerPacket.ImageQuad[] quads = slice.imageQuads();
				if (quads != null && quads.length > 0) {
					final MeshLibrary.GPUMesh unitQuad = ctx.meshes().getBuiltIn(MeshLibrary.MESH_UNIT_QUAD);
					if (unitQuad != null && unitQuad.parts() != null && unitQuad.parts().length > 0) {
						final GPUMemoryArena.ArenaSlice qSlice = unitQuad.parts()[0].slice();
						state.bindProgram(uniformProgram.id());
						uniformProgram.setMat4(gl, "uPickViewProj", viewProj);
						setUint(gl, uniformProgram, "uLayerSlot", slot);
						state.bindVao(qSlice.vao());
						for (final LayerPacket.ImageQuad quad : quads) {
							if (quad == null || quad.pickId() == 0) continue;
							quadModel.set(layerModel).translate(quad.x(), quad.y(), quad.z());
							if (quad.rotAngleDeg() != 0f) {
								rotateSafe(quadModel, quad.rotAngleDeg(), quad.rotAxisX(), quad.rotAxisY(),
										quad.rotAxisZ());
							}
							quadModel.scale(quad.width(), -quad.height(), 1f).translate(-0.5f, -0.5f, 0f);
							ubos.uploadLayer(gl, quadModel, null, 1f, zOffset, desc.layerId(), 0);
							layerUboDirty = true;
							setUint(gl, uniformProgram, "uUniformPickId", quad.pickId());
							gl.glDrawElementsBaseVertex(GL.GL_TRIANGLES, qSlice.indexCount(), GL.GL_UNSIGNED_INT,
									(long) qSlice.firstIndex() * Integer.BYTES, qSlice.baseVertex());
						}
					}
				}
			}
		}
		return nextSlot;
	}

	private InstancedSlabVao acquireInstancedVao(final GL4 gl, final GL4StateTracker state, final GPUMemoryArena arena,
			final int slabIndex, final int instanceVbo, final long byteOffset) {
		InstancedSlabVao entry = instancedVaos.get(slabIndex);
		if (entry == null) {
			gl.glGenVertexArrays(1, singleId, 0);
			entry = new InstancedSlabVao(singleId[0]);
			instancedVaos.put(slabIndex, entry);
		}
		state.bindVao(entry.vao);

		final long slabGeneration = arena.getSlabGeneration(slabIndex);
		if (entry.slabGeneration != slabGeneration) {
			VertexLayouts.configureMeshVao(gl, arena.getVertexVbo(slabIndex), arena.getIndexVbo(slabIndex), 0);
			entry.slabGeneration = slabGeneration;
		}
		VertexLayouts.configureInstanceAttributes(gl, instanceVbo, byteOffset);
		return entry;
	}

	private void unprojectWorldOrGround(final Matrix4f invViewProj, final int physX, final int physY, final int physW,
			final int physH, final float depth, final Vector3f out) {
		out.set(0f, 0f, 0f);
		if (invViewProj == null || physW <= 0 || physH <= 0) return;

		final float ndcX = 2.0f * physX / physW - 1.0f;
		// Top-down physical pixel coordinates flip Y to match OpenGL NDC (same convention as CameraSnapshot.unproject).
		final float ndcY = 1.0f - 2.0f * physY / physH;
		if (Float.isFinite(depth) && depth >= 0f && depth < 1.0f) {
			invViewProj.transformProject(ndcX, ndcY, depth * 2.0f - 1.0f, out);
			if (Float.isFinite(out.x) && Float.isFinite(out.y) && Float.isFinite(out.z)) return;
		}

		// Background hit (depth == 1.0): intersect camera ray with the z = 0 ground plane.
		invViewProj.transformProject(ndcX, ndcY, -1.0f, scratchNear);
		invViewProj.transformProject(ndcX, ndcY, 1.0f, scratchFar);
		final float dz = scratchFar.z - scratchNear.z;
		if (Math.abs(dz) > 1e-6f && Float.isFinite(dz)) {
			final float t = -scratchNear.z / dz;
			final float wx = scratchNear.x + t * (scratchFar.x - scratchNear.x);
			final float wy = scratchNear.y + t * (scratchFar.y - scratchNear.y);
			if (Float.isFinite(wx) && Float.isFinite(wy)) {
				out.set(wx, wy, 0f);
				return;
			}
		}
		out.set(0f, 0f, 0f);
	}

	private static void computeLayerModel(final LayerDescriptor desc, final float worldW, final float worldH,
			final boolean screenSpace, final Matrix4f outModel) {
		outModel.identity();
		if (screenSpace) {
			final float sx = desc.contentIsScreen() ? 1f : (worldW > 0f ? (float) desc.screenW() / worldW : 1f);
			final float sy = desc.contentIsScreen() ? 1f : (worldH > 0f ? (float) desc.screenH() / worldH : 1f);
			// Producer encodes non-text geometry with Y negated, so -sy maps it into top-down screen pixel space.
			outModel.translate(desc.screenX(), desc.screenY(), 0f).scale(sx, -sy, 1f);
			return;
		}
		if (desc.rotAngleDeg() != 0f) {
			final float cx = desc.offX() + worldW * desc.scaleX() * 0.5f;
			final float cy = desc.offY() - worldH * desc.scaleY() * 0.5f;
			outModel.translate(cx, cy, 0f);
			rotateSafe(outModel, desc.rotAngleDeg(), desc.rotAxisX(), desc.rotAxisY(), desc.rotAxisZ());
			outModel.translate(-cx, -cy, 0f);
		}
		outModel.translate(desc.offX(), desc.offY(), desc.offZ()).scale(desc.scaleX(), desc.scaleY(), desc.scaleZ());
	}

	private static void rotateSafe(final Matrix4f target, final float angleDeg, final float ax, final float ay,
			final float az) {
		float x = ax;
		float y = ay;
		float z = az;
		final float lenSq = x * x + y * y + z * z;
		if (lenSq <= 1e-12f || !Float.isFinite(lenSq)) {
			x = 0f;
			y = 0f;
			z = 1f;
		} else if (Math.abs(lenSq - 1f) > 1e-5f) {
			final float inv = (float) (1.0 / Math.sqrt(lenSq));
			x *= inv;
			y *= inv;
			z *= inv;
		}
		target.rotate((float) Math.toRadians(angleDeg), x, y, z);
	}

	private static void setUint(final GL4 gl, final ShaderLibrary.Program program, final String name, final int value) {
		final int loc = program.uniform(gl, name);
		if (loc >= 0) {
			gl.glUniform1ui(loc, value);
		}
	}

	private void deleteVao(final GL4 gl, final int vao) {
		if (vao != 0) {
			singleId[0] = vao;
			gl.glDeleteVertexArrays(1, singleId, 0);
		}
	}
}
