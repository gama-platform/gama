/*******************************************************************************************************
 *
 * OpaquePass.java, in gama.ui.display.opengl4, is part of the source code of the GAMA modeling and simulation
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
import java.util.Deque;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

import org.joml.Matrix3f;
import org.joml.Matrix4f;

import com.jogamp.opengl.GL;
import com.jogamp.opengl.GL2ES2;
import com.jogamp.opengl.GL2ES3;
import com.jogamp.opengl.GL2GL3;
import com.jogamp.opengl.GL4;

import gama.api.utils.prefs.GamaPreferences;
import gama.ui.display.opengl4.gpu.GL4Diagnostics;
import gama.ui.display.opengl4.gpu.GL4StateTracker;
import gama.ui.display.opengl4.gpu.GPUMemoryArena;
import gama.ui.display.opengl4.gpu.MeshLibrary;
import gama.ui.display.opengl4.gpu.ShaderLibrary;
import gama.ui.display.opengl4.gpu.TextureAtlasManager;
import gama.ui.display.opengl4.gpu.VertexLayouts;
import gama.ui.display.opengl4.protocol.FrameDescriptor;
import gama.ui.display.opengl4.protocol.LayerDescriptor;
import gama.ui.display.opengl4.protocol.LayerPacket;
import gama.ui.display.opengl4.renderer.GL4RenderGraph;
import gama.ui.display.opengl4.renderer.GPULayer;

/**
 * Renders merged indexed triangle meshes, instanced built-in/asset meshes, world-space image quads, and the optional
 * world environment frame and XYZ axes into the main 3-attachment MRT framebuffer.
 *
 * <p>
 * Handles both opaque ({@code transparentPass == false}) and standard-blended transparent
 * ({@code transparentPass == true}) phases, as well as strict layer-order map mode ({@link FrameDescriptor#mapOrder()}).
 * All geometry uses CCW outward winding.
 * </p>
 */
public final class OpaquePass {

	private static final int TEX_UNIT_DIFFUSE = 0;
	private static final int TEX_UNIT_ATLAS = 1;
	private static final int TEX_UNIT_SHADOW = 3;

	private static final int WHITE_RGBA = VertexLayouts.packRgba8(255, 255, 255, 255);
	private static final int ENV_BORDER_RGBA = VertexLayouts.packRgba8(150, 150, 150, 255);
	// Official GAMA axis colors (ColorCSS: gamared, gamaorange, gamablue).
	private static final int AXIS_X_RGBA = VertexLayouts.packRgba8(217, 72, 33, 255);
	private static final int AXIS_Y_RGBA = VertexLayouts.packRgba8(244, 165, 40, 255);
	private static final int AXIS_Z_RGBA = VertexLayouts.packRgba8(22, 94, 147, 255);
	private static final int ENV_VERTEX_COUNT = 8;
	private static final float HALF_PI = (float) (Math.PI * 0.5);
	private static final float DEFAULT_AXIS_SCALE = 0.15f;

	private static final float[] WHITE_BORDER = { 1f, 1f, 1f, 1f };

	/** Dedicated VAO per arena slab so instanced divisor attributes (5..9) never pollute static slab VAOs. */
	private static final class InstancedSlabVao {
		final int vao;
		long slabGeneration = -1L;

		InstancedSlabVao(final int vao) {
			this.vao = vao;
		}
	}

	private GL4StateTracker stateTracker;
	private ShaderLibrary.Program mergedProgram;
	private ShaderLibrary.Program instancedProgram;
	private ShaderLibrary.Program wboitMergedProgram;
	private ShaderLibrary.Program wboitInstancedProgram;
	private final Map<Integer, InstancedSlabVao> instancedVaos = new HashMap<>();

	private int dummyShadowTex;
	private int envVao;
	private int envVbo;
	private float cachedEnvW = Float.NaN;
	private float cachedEnvH = Float.NaN;
	private float cachedEnvMax = Float.NaN;
	private ByteBuffer envVertexScratch;

	private final Matrix4f layerModel = new Matrix4f();
	private final Matrix3f layerNormalMat = new Matrix3f();
	private final Matrix4f quadModel = new Matrix4f();
	private final Matrix3f quadNormalMat = new Matrix3f();
	private final Matrix4f identityMat4 = new Matrix4f();
	private final Matrix3f identityMat3 = new Matrix3f();
	private final int[] singleId = new int[1];

	private boolean initialized;

	/** Compiles both scene shader variants, binds constant sampler units once, and allocates the fallback shadow texture. */
	public void initialize(final GL4 gl, final ShaderLibrary shaders, final GL4StateTracker state) {
		if (initialized) return;
		this.stateTracker = state;

		mergedProgram = shaders.getOrLoad(gl, "scene_merged", "scene.vert", "scene.frag");
		bindStaticSamplers(gl, state, mergedProgram);

		instancedProgram = shaders.getOrLoad(gl, "scene_instanced", "scene.vert", "scene.frag", "INSTANCED");
		bindStaticSamplers(gl, state, instancedProgram);

		dummyShadowTex = createDummyShadowTexture(gl, state);
		initialized = true;
	}

	/**
	 * Executes the opaque or transparent geometry pass across all visible world layers.
	 */
	public void render(final GL4RenderGraph.RenderContext ctx, final boolean transparentPass) {
		renderInternal(ctx, transparentPass, false, false, null, false);
	}

	/** Draws only the world environment frame and axes at the bottom of a map-order frame. */
	public void renderWorldEnvMapOrder(final GL4RenderGraph.RenderContext ctx) {
		if (ctx == null || ctx.frame() == null || !ctx.frame().drawEnv()) return;
		renderInternal(ctx, false, false, false, null, true);
	}

	/** Renders a single world layer's meshes, instances, and image quads in strict map-order mode. */
	public void renderLayer(final GL4RenderGraph.RenderContext ctx, final GPULayer layer) {
		if (ctx == null || layer == null || !hasMeshInstanceOrQuad(layer)) return;
		renderInternal(ctx, false, false, false, layer, false);
	}

	/**
	 * Writes closest-surface depth for translucent meshes and instances without modifying color attachments so that,
	 * when OIT is disabled, front translucent surfaces occlude internal back faces, farther translucent shapes, and
	 * borders behind them while still blending over opaque geometry underneath.
	 */
	public void renderTransparentDepthPrepass(final GL4RenderGraph.RenderContext ctx) {
		if (ctx == null || ctx.frame() == null || ctx.frame().mapOrder()) return;
		final List<GPULayer> layers = ctx.scene().getVisibleWorldLayers();
		if (!hasTransparentMeshOrInstance(layers)) return;
		renderInternal(ctx, true, false, true, null, false);
	}

	/**
	 * Renders only transparent batches using lazily compiled {@code WBOIT} shader variants without touching the active
	 * framebuffer, depth state, or per-buffer blend state configured by {@code WboitPass}.
	 */
	public void renderWboit(final GL4RenderGraph.RenderContext ctx) {
		renderInternal(ctx, true, true, false, null, false);
	}

	private static boolean hasMeshInstanceOrQuad(final GPULayer layer) {
		final LayerDescriptor desc = layer.getDescriptor();
		if (!desc.visible() || desc.alpha() <= 0.01f) return false;
		for (final GPULayer.UploadedSlice slice : layer.getSlices()) {
			if (!slice.meshes().isEmpty() || !slice.instances().isEmpty()) return true;
			final LayerPacket.ImageQuad[] quads = slice.imageQuads();
			if (quads != null && quads.length > 0) return true;
		}
		return false;
	}

	private static boolean hasTransparentMeshOrInstance(final List<GPULayer> layers) {
		for (int layerIdx = 0; layerIdx < layers.size(); layerIdx++) {
			final GPULayer layer = layers.get(layerIdx);
			final LayerDescriptor desc = layer.getDescriptor();
			if (!desc.visible() || desc.alpha() <= 0.01f) continue;
			final boolean layerTranslucent = desc.alpha() < 0.9999f;
			int sliceIdx = 0;
			for (final GPULayer.UploadedSlice slice : layer.getSlices()) {
				final float fadeAlpha = layer.sliceFadeAlpha(sliceIdx++);
				if (desc.alpha() * fadeAlpha <= 0.01f) continue;
				final boolean sliceTranslucent = layerTranslucent || fadeAlpha < 0.9999f;
				final List<GPULayer.UploadedMesh> meshes = slice.meshes();
				for (int i = 0; i < meshes.size(); i++) {
					if (sliceTranslucent || meshes.get(i).transparent()) return true;
				}
				final List<GPULayer.UploadedInstances> instances = slice.instances();
				for (int i = 0; i < instances.size(); i++) {
					if (sliceTranslucent || instances.get(i).transparent()) return true;
				}
			}
		}
		return false;
	}

	private void renderInternal(final GL4RenderGraph.RenderContext ctx, final boolean transparentPass,
			final boolean wboitMode, final boolean depthPrepass, final GPULayer singleLayer, final boolean envOnly) {
		final GL4 gl = ctx.gl();
		final GL4StateTracker state = ctx.state();
		if (!initialized) {
			initialize(gl, ctx.shaders(), state);
		}

		final FrameDescriptor frame = ctx.frame();
		if (frame == null) return;

		final boolean mapOrder = !wboitMode && frame.mapOrder();
		// In map-order mode, opaque and transparent draws execute together in strict layer order during pass 0.
		if (mapOrder && transparentPass) return;

		final List<GPULayer> layers = envOnly || singleLayer != null ? null : ctx.scene().getVisibleWorldLayers();
		final int layerCount = envOnly ? 0 : (singleLayer != null ? 1 : layers.size());
		final boolean drawEnv = frame.drawEnv() && !transparentPass && singleLayer == null;
		if (layerCount == 0 && !drawEnv) return;

		final ShaderLibrary.Program activeMerged;
		final ShaderLibrary.Program activeInstanced;
		if (wboitMode) {
			ensureWboitPrograms(gl, ctx.shaders(), state);
			activeMerged = wboitMergedProgram;
			activeInstanced = wboitInstancedProgram;
		} else {
			activeMerged = mergedProgram;
			activeInstanced = instancedProgram;
		}

		final TextureAtlasManager textures = ctx.textures();

		// Keep unit 1 (2D array) and unit 3 (shadow 2D array) bound to valid matching targets to satisfy macOS GL 4.1.
		state.bindTexture(TEX_UNIT_ATLAS, GL2ES3.GL_TEXTURE_2D_ARRAY, textures.getAtlasTextureArrayId());
		final int shadowTex = ctx.framebuffers().getShadowTex();
		state.bindTexture(TEX_UNIT_SHADOW, GL2ES3.GL_TEXTURE_2D_ARRAY, shadowTex != 0 ? shadowTex : dummyShadowTex);

		state.setPolygonMode(frame.wireframe() ? GL2GL3.GL_LINE : GL2GL3.GL_FILL);
		final boolean cullEnabled = !mapOrder && GamaPreferences.Displays.ONLY_VISIBLE_FACES.getValue();
		state.setCull(cullEnabled, GL.GL_BACK, GL.GL_CCW);

		final boolean blendPass = !wboitMode && !depthPrepass && (mapOrder || transparentPass);
		if (depthPrepass) {
			gl.glColorMask(false, false, false, false);
			state.setDepth(true, true, GL.GL_LESS);
			state.setBlend(false, GL.GL_SRC_ALPHA, GL.GL_ONE_MINUS_SRC_ALPHA);
		} else if (!wboitMode) {
			if (mapOrder) {
				state.setDepth(false, false, GL.GL_LEQUAL);
				enableColor0BlendOnly(gl, state, false);
			} else if (transparentPass) {
				state.setDepth(true, false, GL.GL_LEQUAL);
				enableColor0BlendOnly(gl, state, false);
			} else {
				state.setDepth(true, true, GL.GL_LEQUAL);
				state.setBlend(false, GL.GL_SRC_ALPHA, GL.GL_ONE_MINUS_SRC_ALPHA);
			}
		}

		boolean premulBlendActive = false;
		try {
			if (mapOrder && drawEnv) {
				drawWorldEnv(ctx, frame, activeMerged);
			}

			for (int layerIdx = 0; layerIdx < layerCount; layerIdx++) {
				final GPULayer layer = singleLayer != null ? singleLayer : layers.get(layerIdx);
				final LayerDescriptor desc = layer.getDescriptor();
				if (!desc.visible() || desc.alpha() <= 0.01f) continue;

				final boolean layerTranslucent = desc.alpha() < 0.9999f;
				computeLayerTransform(desc, frame.worldWidth(), frame.worldHeight(), layerModel, layerNormalMat);
				final float zOffset = frame.zFightingEnabled() && !mapOrder
						? desc.order() * frame.zFactor() * Math.max(1f, frame.maxEnvDim()) * 1e-3f : 0f;

				final Deque<GPULayer.UploadedSlice> slices = layer.getSlices();
				int sliceIdx = 0;
				for (final GPULayer.UploadedSlice slice : slices) {
					final float fadeAlpha = layer.sliceFadeAlpha(sliceIdx++);
					final float effectiveAlpha = desc.alpha() * fadeAlpha;
					if (effectiveAlpha <= 0.01f) continue;

					final boolean sliceTranslucent = layerTranslucent || fadeAlpha < 0.9999f;
					if (!mapOrder && !transparentPass && sliceTranslucent) continue;

					boolean layerUboUploaded = false;

					// 1. Merged indexed triangle meshes
					final List<GPULayer.UploadedMesh> meshes = slice.meshes();
					for (int i = 0; i < meshes.size(); i++) {
						final GPULayer.UploadedMesh mesh = meshes.get(i);
						if (!shouldDrawBatch(mesh.transparent(), mapOrder, transparentPass, sliceTranslucent)) {
							continue;
						}
						if (!layerUboUploaded) {
							ctx.uniformBuffers().uploadLayer(gl, layerModel, layerNormalMat, effectiveAlpha, zOffset,
									desc.layerId(), 0);
							layerUboUploaded = true;
						}
						if (!wboitMode) {
							final boolean wantPremul = blendPass && mesh.textured() && mesh.premultiplyTex();
							if (wantPremul != premulBlendActive) {
								enableColor0BlendOnly(gl, state, wantPremul);
								premulBlendActive = wantPremul;
							}
						}
						drawMergedMesh(ctx, mesh, activeMerged, wboitMode);
					}

					if (premulBlendActive) {
						enableColor0BlendOnly(gl, state, false);
						premulBlendActive = false;
					}

					// 2. Instanced built-in & asset meshes
					final List<GPULayer.UploadedInstances> instances = slice.instances();
					for (int i = 0; i < instances.size(); i++) {
						final GPULayer.UploadedInstances inst = instances.get(i);
						if (!shouldDrawBatch(inst.transparent(), mapOrder, transparentPass, sliceTranslucent)) {
							continue;
						}
						if (!layerUboUploaded) {
							ctx.uniformBuffers().uploadLayer(gl, layerModel, layerNormalMat, effectiveAlpha, zOffset,
									desc.layerId(), 0);
							layerUboUploaded = true;
						}
						layerUboUploaded = drawInstances(ctx, inst, desc, effectiveAlpha, zOffset, layerUboUploaded,
								activeInstanced);
					}

					// 3. World-space image quads (skipped in depth pre-pass so soft sprite edges do not occlude behind)
					final LayerPacket.ImageQuad[] imageQuads = depthPrepass ? null : slice.imageQuads();
					if (imageQuads != null && imageQuads.length > 0) {
						boolean restoredCull = false;
						try {
							for (final LayerPacket.ImageQuad quad : imageQuads) {
								if (quad == null) continue;
								final int tintA = (quad.tintRgba() >>> 24) & 0xFF;
								final boolean quadTransp = quad.alpha() < 0.9999f || tintA < 255;
								if (!shouldDrawBatch(quadTransp, mapOrder, transparentPass, sliceTranslucent)) {
									continue;
								}
								if (cullEnabled && !restoredCull) {
									// ImageQuads scale Y by -h to map row-0 top-down textures cleanly, flipping winding.
									state.setCull(false, GL.GL_BACK, GL.GL_CCW);
									restoredCull = true;
								}
								drawImageQuad(ctx, desc, quad, effectiveAlpha, zOffset, activeMerged);
								layerUboUploaded = false;
							}
						} finally {
							if (restoredCull) {
								state.setCull(true, GL.GL_BACK, GL.GL_CCW);
							}
						}
					}
				}
			}

			if (!mapOrder && drawEnv) {
				if (premulBlendActive) {
					enableColor0BlendOnly(gl, state, false);
					premulBlendActive = false;
				}
				drawWorldEnv(ctx, frame, activeMerged);
			}
		} finally {
			if (depthPrepass) {
				gl.glColorMask(true, true, true, true);
			}
			if (blendPass) {
				// Re-enable indexed blend on MRT attachments 1 and 2 so GL4StateTracker remains accurate for later passes.
				gl.glEnablei(GL.GL_BLEND, 1);
				gl.glEnablei(GL.GL_BLEND, 2);
				state.setBlend(true, GL.GL_SRC_ALPHA, GL.GL_ONE_MINUS_SRC_ALPHA, GL.GL_SRC_ALPHA,
						GL.GL_ONE_MINUS_SRC_ALPHA);
			}
			state.setPolygonMode(GL2GL3.GL_FILL);
		}
	}

	/** Deletes cached instanced VAOs, the world environment buffer, and the fallback shadow texture. */
	public void dispose(final GL4 gl) {
		if (gl != null) {
			for (final InstancedSlabVao entry : instancedVaos.values()) {
				if (entry.vao != 0) {
					singleId[0] = entry.vao;
					gl.glDeleteVertexArrays(1, singleId, 0);
				}
			}
			if (envVao != 0) {
				singleId[0] = envVao;
				gl.glDeleteVertexArrays(1, singleId, 0);
			}
			if (envVbo != 0) {
				singleId[0] = envVbo;
				gl.glDeleteBuffers(1, singleId, 0);
			}
			if (dummyShadowTex != 0) {
				if (stateTracker != null) {
					stateTracker.onTextureDeleted(dummyShadowTex);
				}
				singleId[0] = dummyShadowTex;
				gl.glDeleteTextures(1, singleId, 0);
			}
		}
		instancedVaos.clear();
		envVao = 0;
		envVbo = 0;
		dummyShadowTex = 0;
		cachedEnvW = Float.NaN;
		cachedEnvH = Float.NaN;
		cachedEnvMax = Float.NaN;
		envVertexScratch = null;
		mergedProgram = null;
		instancedProgram = null;
		wboitMergedProgram = null;
		wboitInstancedProgram = null;
		stateTracker = null;
		initialized = false;
	}

	private void ensureWboitPrograms(final GL4 gl, final ShaderLibrary shaders, final GL4StateTracker state) {
		if (wboitMergedProgram != null && wboitInstancedProgram != null) return;
		wboitMergedProgram = shaders.getOrLoad(gl, "scene_merged_wboit", "scene.vert", "scene.frag", "WBOIT");
		bindStaticSamplers(gl, state, wboitMergedProgram);
		wboitInstancedProgram = shaders.getOrLoad(gl, "scene_instanced_wboit", "scene.vert", "scene.frag", "INSTANCED",
				"WBOIT");
		bindStaticSamplers(gl, state, wboitInstancedProgram);
	}

	private void drawMergedMesh(final GL4RenderGraph.RenderContext ctx, final GPULayer.UploadedMesh mesh,
			final ShaderLibrary.Program program, final boolean wboitMode) {
		final GPUMemoryArena.ArenaSlice slice = mesh.slice();
		if (slice == null || slice.indexCount() <= 0) return;

		final GL4 gl = ctx.gl();
		final GL4StateTracker state = ctx.state();
		final TextureAtlasManager textures = ctx.textures();

		state.bindProgram(program.id());
		state.bindVao(slice.vao());

		final boolean textured = mesh.textured() && mesh.textureAssetId() > 0;
		final TextureAtlasManager.TextureHandle tex = textured ? textures.get(mesh.textureAssetId()) : null;
		final boolean useAtlas = tex != null && tex.isAtlas();

		int batchFlags = 0;
		if (mesh.lit()) batchFlags |= VertexLayouts.FLAG_LIT;
		if (textured) batchFlags |= VertexLayouts.FLAG_TEXTURED;
		if (!wboitMode && mesh.premultiplyTex()) batchFlags |= VertexLayouts.FLAG_PREMULTIPLY;

		program.setInt(gl, "uBatchFlags", batchFlags);
		program.setInt(gl, "uForceTextured", textured ? 1 : 0);
		program.setInt(gl, "uPremultiplyTex", !wboitMode && mesh.premultiplyTex() ? 1 : 0);
		bindTextureUniforms(gl, state, program, textures, tex, useAtlas, false);

		gl.glDrawElementsBaseVertex(GL.GL_TRIANGLES, slice.indexCount(), GL.GL_UNSIGNED_INT,
				(long) slice.firstIndex() * Integer.BYTES, slice.baseVertex());

		ctx.diagnostics().recordDraw(mesh.transparent() ? GL4Diagnostics.PassKind.TRANSPARENT
				: GL4Diagnostics.PassKind.OPAQUE, 1);
	}

	private boolean drawInstances(final GL4RenderGraph.RenderContext ctx, final GPULayer.UploadedInstances inst,
			final LayerDescriptor desc, final float effectiveAlpha, final float zOffset,
			final boolean layerUboUploadedInit, final ShaderLibrary.Program program) {
		if (inst.instanceCount() <= 0 || inst.instanceVbo() == 0) return layerUboUploadedInit;

		final MeshLibrary.GPUMesh gpuMesh = inst.meshAssetId() > 0
				? ctx.meshes().getAsset(inst.meshAssetId())
				: ctx.meshes().getBuiltIn(inst.builtInMeshId());
		if (gpuMesh == null || gpuMesh.parts() == null || gpuMesh.parts().length == 0) return layerUboUploadedInit;

		final GL4 gl = ctx.gl();
		final GL4StateTracker state = ctx.state();
		final GPUMemoryArena arena = ctx.arena();
		final TextureAtlasManager textures = ctx.textures();

		state.bindProgram(program.id());
		program.setInt(gl, "uPremultiplyTex", 0);

		boolean layerUboUploaded = layerUboUploadedInit;
		boolean tintOverridden = false;

		for (final MeshLibrary.MeshPart part : gpuMesh.parts()) {
			if (part == null || part.slice() == null || part.slice().indexCount() <= 0) continue;
			final GPUMemoryArena.ArenaSlice slice = part.slice();

			final int matRgba = part.materialRgba();
			if (matRgba != WHITE_RGBA && matRgba != 0) {
				final float tr = (matRgba & 0xFF) / 255f;
				final float tg = ((matRgba >>> 8) & 0xFF) / 255f;
				final float tb = ((matRgba >>> 16) & 0xFF) / 255f;
				final float ta = ((matRgba >>> 24) & 0xFF) / 255f;
				ctx.uniformBuffers().uploadLayer(gl, layerModel, layerNormalMat, effectiveAlpha, zOffset,
						desc.layerId(), 0, tr, tg, tb, ta);
				tintOverridden = true;
				layerUboUploaded = false;
			} else if (tintOverridden || !layerUboUploaded) {
				ctx.uniformBuffers().uploadLayer(gl, layerModel, layerNormalMat, effectiveAlpha, zOffset,
						desc.layerId(), 0);
				tintOverridden = false;
				layerUboUploaded = true;
			}

			final int texId = part.alternateTexture() && inst.altTextureAssetId() > 0 ? inst.altTextureAssetId()
					: inst.textureAssetId() > 0 ? inst.textureAssetId() : part.materialTextureAssetId();
			final TextureAtlasManager.TextureHandle tex = texId > 0 ? textures.get(texId) : null;
			final boolean useAtlas = tex != null && tex.isAtlas();

			program.setInt(gl, "uForceTextured", texId > 0 ? 1 : 0);
			bindTextureUniforms(gl, state, program, textures, tex, useAtlas, inst.usesAtlasUv());

			final InstancedSlabVao entry = acquireInstancedVao(gl, state, arena, slice.slabIndex(),
					inst.instanceVbo(), inst.byteOffset());
			state.bindVao(entry.vao);

			gl.glDrawElementsInstancedBaseVertex(GL.GL_TRIANGLES, slice.indexCount(), GL.GL_UNSIGNED_INT,
					(long) slice.firstIndex() * Integer.BYTES, inst.instanceCount(), slice.baseVertex());

			ctx.diagnostics().recordDraw(GL4Diagnostics.PassKind.INSTANCED, inst.instanceCount());
		}

		return layerUboUploaded;
	}

	private void drawImageQuad(final GL4RenderGraph.RenderContext ctx, final LayerDescriptor desc,
			final LayerPacket.ImageQuad quad, final float effectiveAlpha, final float zOffset,
			final ShaderLibrary.Program program) {
		final MeshLibrary.GPUMesh unitQuad = ctx.meshes().getBuiltIn(MeshLibrary.MESH_UNIT_QUAD);
		if (unitQuad == null || unitQuad.parts() == null || unitQuad.parts().length == 0) return;
		final GPUMemoryArena.ArenaSlice slice = unitQuad.parts()[0].slice();

		final GL4 gl = ctx.gl();
		final GL4StateTracker state = ctx.state();
		final TextureAtlasManager textures = ctx.textures();

		quadModel.set(layerModel).translate(quad.x(), quad.y(), quad.z());
		if (quad.rotAngleDeg() != 0f) {
			rotateSafe(quadModel, quad.rotAngleDeg(), quad.rotAxisX(), quad.rotAxisY(), quad.rotAxisZ());
		}
		// Center the [0,1]x[0,1] unit quad around (quad.x, quad.y) and negate height so row 0 (V=0) maps to top (+h/2).
		quadModel.scale(quad.width(), -quad.height(), 1f).translate(-0.5f, -0.5f, 0f);
		computeSafeNormalMatrix(quadModel, quadNormalMat);

		final int tint = quad.tintRgba();
		final float tr = (tint & 0xFF) / 255f;
		final float tg = ((tint >>> 8) & 0xFF) / 255f;
		final float tb = ((tint >>> 16) & 0xFF) / 255f;
		final float ta = ((tint >>> 24) & 0xFF) / 255f * quad.alpha();

		ctx.uniformBuffers().uploadLayer(gl, quadModel, quadNormalMat, effectiveAlpha, zOffset, desc.layerId(), 0, tr,
				tg, tb, ta);

		state.bindProgram(program.id());
		state.bindVao(slice.vao());

		final TextureAtlasManager.TextureHandle tex = quad.textureAssetId() > 0 ? textures.get(quad.textureAssetId())
				: null;
		final boolean useAtlas = tex != null && tex.isAtlas();
		program.setInt(gl, "uBatchFlags", quad.textureAssetId() > 0 ? VertexLayouts.FLAG_TEXTURED : 0);
		program.setInt(gl, "uForceTextured", quad.textureAssetId() > 0 ? 1 : 0);
		program.setInt(gl, "uPremultiplyTex", 0);
		bindTextureUniforms(gl, state, program, textures, tex, useAtlas, false);

		gl.glDrawElementsBaseVertex(GL.GL_TRIANGLES, slice.indexCount(), GL.GL_UNSIGNED_INT,
				(long) slice.firstIndex() * Integer.BYTES, slice.baseVertex());
		ctx.diagnostics().recordDraw(
				quad.alpha() < 0.9999f || ta < 0.9999f ? GL4Diagnostics.PassKind.TRANSPARENT
						: GL4Diagnostics.PassKind.OPAQUE,
				1);
	}

	private void drawWorldEnv(final GL4RenderGraph.RenderContext ctx, final FrameDescriptor frame,
			final ShaderLibrary.Program program) {
		final float w = frame.worldWidth();
		final float h = frame.worldHeight();
		final float maxDim = frame.maxEnvDim() > 0f ? frame.maxEnvDim() : Math.max(w, h);
		if (w <= 0f || h <= 0f) return;

		final GL4 gl = ctx.gl();
		final GL4StateTracker state = ctx.state();

		ensureEnvGeometry(gl, state, w, h, maxDim);

		ctx.uniformBuffers().uploadLayer(gl, identityMat4, identityMat3, 1f, 0f, LayerDescriptor.ID_WORLD_FRAME, 0);
		state.bindProgram(program.id());
		state.bindVao(envVao);

		program.setInt(gl, "uBatchFlags", 0);
		program.setInt(gl, "uForceTextured", 0);
		program.setInt(gl, "uPremultiplyTex", 0);
		bindTextureUniforms(gl, state, program, ctx.textures(), null, false, false);

		gl.glDrawArrays(GL.GL_LINES, 0, ENV_VERTEX_COUNT);
		ctx.diagnostics().recordDraw(GL4Diagnostics.PassKind.OPAQUE, 1);

		drawWorldAxes(ctx, frame, program, maxDim);
	}

	/**
	 * Renders GAMA's 3D XYZ arrows (gamared +X, gamaorange GAMA +Y / GL -Y, gamablue +Z) with outward-pointing cones,
	 * matching {@code AxesLayerObject} proportions and moving to the camera pivot during rotation mode.
	 */
	private void drawWorldAxes(final GL4RenderGraph.RenderContext ctx, final FrameDescriptor frame,
			final ShaderLibrary.Program program, final float maxDim) {
		final MeshLibrary.GPUMesh cylMesh = ctx.meshes().getBuiltIn(MeshLibrary.MESH_CYLINDER);
		final MeshLibrary.GPUMesh coneMesh = ctx.meshes().getBuiltIn(MeshLibrary.MESH_CONE);
		if (cylMesh == null || coneMesh == null) return;

		final GL4StateTracker state = ctx.state();
		final boolean rotMode = frame.drawRotationHelper() && frame.rotHelperRadius() > 0f;
		final float ox = rotMode ? frame.rotHelperX() : 0f;
		final float oy = rotMode ? frame.rotHelperY() : 0f;
		final float oz = rotMode ? frame.rotHelperZ() : 0f;
		final float axisScale = rotMode ? (frame.rotHelperRadius() * 2f) / Math.max(1e-4f, maxDim) : DEFAULT_AXIS_SCALE;

		final float axisLen = Math.max(1e-3f, maxDim * 0.5f * axisScale);
		final float shaftR = Math.max(1e-4f, (maxDim / 60f) * axisScale);
		final float coneR = Math.max(1e-4f, (maxDim / 20f) * axisScale);
		final float coneLen = Math.max(1e-4f, (maxDim / 8f) * axisScale);
		final float tipOffset = axisLen * 0.98f;

		if (frame.wireframe()) {
			state.setPolygonMode(GL2GL3.GL_FILL);
		}
		try {
			// X axis (+X, gamared): R_y(+90 deg) maps unit +Z to +X.
			quadModel.identity().translate(ox, oy, oz).rotateY(HALF_PI).scale(shaftR, shaftR, axisLen);
			drawAxisMesh(ctx, program, cylMesh, quadModel, AXIS_X_RGBA);
			quadModel.identity().translate(ox + tipOffset, oy, oz).rotateY(HALF_PI).scale(coneR, coneR, coneLen);
			drawAxisMesh(ctx, program, coneMesh, quadModel, AXIS_X_RGBA);

			// Y axis (GAMA +Y = GL -Y, gamaorange): R_x(+90 deg) maps unit +Z to -Y.
			quadModel.identity().translate(ox, oy, oz).rotateX(HALF_PI).scale(shaftR, shaftR, axisLen);
			drawAxisMesh(ctx, program, cylMesh, quadModel, AXIS_Y_RGBA);
			quadModel.identity().translate(ox, oy - tipOffset, oz).rotateX(HALF_PI).scale(coneR, coneR, coneLen);
			drawAxisMesh(ctx, program, coneMesh, quadModel, AXIS_Y_RGBA);

			// Z axis (+Z, gamablue): unit cylinder and cone already point along +Z.
			quadModel.identity().translate(ox, oy, oz).scale(shaftR, shaftR, axisLen);
			drawAxisMesh(ctx, program, cylMesh, quadModel, AXIS_Z_RGBA);
			quadModel.identity().translate(ox, oy, oz + tipOffset).scale(coneR, coneR, coneLen);
			drawAxisMesh(ctx, program, coneMesh, quadModel, AXIS_Z_RGBA);
		} finally {
			if (frame.wireframe()) {
				state.setPolygonMode(GL2GL3.GL_LINE);
			}
		}
	}

	private void drawAxisMesh(final GL4RenderGraph.RenderContext ctx, final ShaderLibrary.Program program,
			final MeshLibrary.GPUMesh mesh, final Matrix4f model, final int rgba) {
		final GL4 gl = ctx.gl();
		final float tr = (rgba & 0xFF) / 255f;
		final float tg = ((rgba >>> 8) & 0xFF) / 255f;
		final float tb = ((rgba >>> 16) & 0xFF) / 255f;
		final float ta = ((rgba >>> 24) & 0xFF) / 255f;
		quadNormalMat.identity();
		ctx.uniformBuffers().uploadLayer(gl, model, quadNormalMat, 1f, 0f, LayerDescriptor.ID_WORLD_AXES, 0, tr, tg, tb,
				ta);
		stateTracker.bindProgram(program.id());
		program.setInt(gl, "uBatchFlags", 0);
		program.setInt(gl, "uForceTextured", 0);
		program.setInt(gl, "uPremultiplyTex", 0);
		bindTextureUniforms(gl, stateTracker, program, ctx.textures(), null, false, false);
		for (final MeshLibrary.MeshPart part : mesh.parts()) {
			final GPUMemoryArena.ArenaSlice slice = part.slice();
			if (slice == null || slice.indexCount() <= 0) continue;
			stateTracker.bindVao(slice.vao());
			gl.glDrawElementsBaseVertex(GL.GL_TRIANGLES, slice.indexCount(), GL.GL_UNSIGNED_INT,
					(long) slice.firstIndex() * Integer.BYTES, slice.baseVertex());
			ctx.diagnostics().recordDraw(GL4Diagnostics.PassKind.OPAQUE, 1);
		}
	}

	private void ensureEnvGeometry(final GL4 gl, final GL4StateTracker state, final float w, final float h,
			final float maxDim) {
		if (envVao != 0 && w == cachedEnvW && h == cachedEnvH && maxDim == cachedEnvMax) return;

		if (envVao == 0) {
			gl.glGenVertexArrays(1, singleId, 0);
			envVao = singleId[0];
			gl.glGenBuffers(1, singleId, 0);
			envVbo = singleId[0];
		}

		final int bytes = ENV_VERTEX_COUNT * VertexLayouts.MESH_STRIDE;
		if (envVertexScratch == null) {
			envVertexScratch = ByteBuffer.allocateDirect(bytes).order(ByteOrder.nativeOrder());
		}
		envVertexScratch.clear();

		// World bounds rectangle in Y-negated GL space: (0,0,0) .. (w,-h,0).
		writeLine(envVertexScratch, 0f, 0f, 0f, w, 0f, 0f, ENV_BORDER_RGBA);
		writeLine(envVertexScratch, w, 0f, 0f, w, -h, 0f, ENV_BORDER_RGBA);
		writeLine(envVertexScratch, w, -h, 0f, 0f, -h, 0f, ENV_BORDER_RGBA);
		writeLine(envVertexScratch, 0f, -h, 0f, 0f, 0f, 0f, ENV_BORDER_RGBA);
		envVertexScratch.flip();

		state.bindVao(envVao);
		gl.glBindBuffer(GL.GL_ARRAY_BUFFER, envVbo);
		gl.glBufferData(GL.GL_ARRAY_BUFFER, bytes, envVertexScratch, GL2ES2.GL_STATIC_DRAW);

		gl.glEnableVertexAttribArray(VertexLayouts.ATTR_MESH_POS);
		gl.glVertexAttribPointer(VertexLayouts.ATTR_MESH_POS, 3, GL.GL_FLOAT, false, VertexLayouts.MESH_STRIDE,
				VertexLayouts.MESH_OFFSET_POS);
		gl.glEnableVertexAttribArray(VertexLayouts.ATTR_MESH_NORMAL);
		gl.glVertexAttribPointer(VertexLayouts.ATTR_MESH_NORMAL, 4, GL4.GL_INT_2_10_10_10_REV, true,
				VertexLayouts.MESH_STRIDE, VertexLayouts.MESH_OFFSET_NORMAL);
		gl.glEnableVertexAttribArray(VertexLayouts.ATTR_MESH_COLOR);
		gl.glVertexAttribPointer(VertexLayouts.ATTR_MESH_COLOR, 4, GL.GL_UNSIGNED_BYTE, true,
				VertexLayouts.MESH_STRIDE, VertexLayouts.MESH_OFFSET_COLOR);
		gl.glEnableVertexAttribArray(VertexLayouts.ATTR_MESH_TEXCOORD);
		gl.glVertexAttribPointer(VertexLayouts.ATTR_MESH_TEXCOORD, 2, GL.GL_HALF_FLOAT, false,
				VertexLayouts.MESH_STRIDE, VertexLayouts.MESH_OFFSET_TEXCOORD);

		cachedEnvW = w;
		cachedEnvH = h;
		cachedEnvMax = maxDim;
	}

	private static void writeLine(final ByteBuffer dst, final float x0, final float y0, final float z0, final float x1,
			final float y1, final float z1, final int rgba) {
		VertexLayouts.writeMeshVertex(dst, x0, y0, z0, 0f, 0f, 1f, rgba, 0f, 0f);
		VertexLayouts.writeMeshVertex(dst, x1, y1, z1, 0f, 0f, 1f, rgba, 0f, 0f);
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
		// Always reconfigure per-instance attributes because transient stream VBO handles can be reused by GL.
		VertexLayouts.configureInstanceAttributes(gl, instanceVbo, byteOffset);
		return entry;
	}

	private static void bindTextureUniforms(final GL4 gl, final GL4StateTracker state,
			final ShaderLibrary.Program program, final TextureAtlasManager textures,
			final TextureAtlasManager.TextureHandle tex, final boolean useAtlas, final boolean instanceHasAtlasUv) {
		if (useAtlas) {
			state.bindTexture(TEX_UNIT_DIFFUSE, GL.GL_TEXTURE_2D, textures.getNeutralTextureId());
			program.setInt(gl, "uUseAtlas", 1);
			program.setFloat(gl, "uAtlasLayer", tex.atlasLayer());
			program.setVec4(gl, "uAtlasUvRect", tex.u0(), tex.v0(), tex.uScale(), tex.vScale());
			if (program.uniform(gl, "uApplyAtlasUvRect") >= 0) {
				program.setInt(gl, "uApplyAtlasUvRect", instanceHasAtlasUv ? 0 : 1);
			}
		} else {
			final int diffuseId = tex != null ? tex.glTextureId() : textures.getNeutralTextureId();
			state.bindTexture(TEX_UNIT_DIFFUSE, GL.GL_TEXTURE_2D, diffuseId);
			program.setInt(gl, "uUseAtlas", 0);
			program.setFloat(gl, "uAtlasLayer", 0f);
			program.setVec4(gl, "uAtlasUvRect", 0f, 0f, 1f, 1f);
			if (program.uniform(gl, "uApplyAtlasUvRect") >= 0) {
				program.setInt(gl, "uApplyAtlasUvRect", 0);
			}
		}
	}

	private static void bindStaticSamplers(final GL4 gl, final GL4StateTracker state,
			final ShaderLibrary.Program program) {
		state.bindProgram(program.id());
		program.setInt(gl, "uTexture", TEX_UNIT_DIFFUSE);
		program.setInt(gl, "uAtlasTexture", TEX_UNIT_ATLAS);
		program.setInt(gl, "uShadowMaps", TEX_UNIT_SHADOW);
		state.bindProgram(0);
	}

	private static int createDummyShadowTexture(final GL4 gl, final GL4StateTracker state) {
		final int[] tex = new int[1];
		gl.glGenTextures(1, tex, 0);
		final int id = tex[0];
		state.bindTexture(TEX_UNIT_SHADOW, GL2ES3.GL_TEXTURE_2D_ARRAY, id);
		gl.glTexImage3D(GL2ES3.GL_TEXTURE_2D_ARRAY, 0, GL.GL_DEPTH_COMPONENT24, 1, 1, 1, 0,
				GL2ES2.GL_DEPTH_COMPONENT, GL.GL_UNSIGNED_INT, null);
		gl.glTexParameteri(GL2ES3.GL_TEXTURE_2D_ARRAY, GL.GL_TEXTURE_MIN_FILTER, GL.GL_LINEAR);
		gl.glTexParameteri(GL2ES3.GL_TEXTURE_2D_ARRAY, GL.GL_TEXTURE_MAG_FILTER, GL.GL_LINEAR);
		gl.glTexParameteri(GL2ES3.GL_TEXTURE_2D_ARRAY, GL.GL_TEXTURE_WRAP_S, GL2ES2.GL_CLAMP_TO_BORDER);
		gl.glTexParameteri(GL2ES3.GL_TEXTURE_2D_ARRAY, GL.GL_TEXTURE_WRAP_T, GL2ES2.GL_CLAMP_TO_BORDER);
		gl.glTexParameterfv(GL2ES3.GL_TEXTURE_2D_ARRAY, GL2ES2.GL_TEXTURE_BORDER_COLOR, WHITE_BORDER, 0);
		gl.glTexParameteri(GL2ES3.GL_TEXTURE_2D_ARRAY, GL2ES2.GL_TEXTURE_COMPARE_MODE,
				GL2ES2.GL_COMPARE_REF_TO_TEXTURE);
		gl.glTexParameteri(GL2ES3.GL_TEXTURE_2D_ARRAY, GL2ES2.GL_TEXTURE_COMPARE_FUNC, GL.GL_LEQUAL);
		return id;
	}

	private static void enableColor0BlendOnly(final GL4 gl, final GL4StateTracker state, final boolean premultiplied) {
		if (premultiplied) {
			state.setBlend(true, GL.GL_ONE, GL.GL_ONE_MINUS_SRC_ALPHA, GL.GL_ONE, GL.GL_ONE_MINUS_SRC_ALPHA);
		} else {
			state.setBlend(true, GL.GL_SRC_ALPHA, GL.GL_ONE_MINUS_SRC_ALPHA, GL.GL_SRC_ALPHA,
					GL.GL_ONE_MINUS_SRC_ALPHA);
		}
		// Keep MRT normal (1) and halo-mask (2) writes unblended so alpha < 1 never corrupts screen-space buffers.
		gl.glDisablei(GL.GL_BLEND, 1);
		gl.glDisablei(GL.GL_BLEND, 2);
	}

	private static boolean shouldDrawBatch(final boolean batchTransparent, final boolean mapOrder,
			final boolean transparentPass, final boolean sliceTranslucent) {
		if (mapOrder) return true;
		if (!transparentPass) return !sliceTranslucent && !batchTransparent;
		return sliceTranslucent || batchTransparent;
	}

	private static void computeLayerTransform(final LayerDescriptor desc, final float worldW, final float worldH,
			final Matrix4f outModel, final Matrix3f outNormal) {
		outModel.identity();
		// desc.offY() and desc.rotAngleDeg() are already Y-negated in GL space by GL4Graphics.buildLayerDescriptors().
		if (desc.rotAngleDeg() != 0f) {
			final float cx = desc.offX() + worldW * desc.scaleX() * 0.5f;
			final float cy = desc.offY() - worldH * desc.scaleY() * 0.5f;
			outModel.translate(cx, cy, 0f);
			rotateSafe(outModel, desc.rotAngleDeg(), desc.rotAxisX(), desc.rotAxisY(), desc.rotAxisZ());
			outModel.translate(-cx, -cy, 0f);
		}
		outModel.translate(desc.offX(), desc.offY(), desc.offZ()).scale(desc.scaleX(), desc.scaleY(), desc.scaleZ());
		computeSafeNormalMatrix(outModel, outNormal);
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

	private static void computeSafeNormalMatrix(final Matrix4f model, final Matrix3f outNormal) {
		model.normal(outNormal);
		if (!Float.isFinite(outNormal.m00) || !Float.isFinite(outNormal.m11) || !Float.isFinite(outNormal.m22)) {
			outNormal.identity();
		}
	}
}
