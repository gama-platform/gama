/*******************************************************************************************************
 *
 * ShadowPass.java, in gama.ui.display.opengl4, is part of the source code of the GAMA modeling and simulation
 * platform (v.2025-03).
 *
 * (c) 2007-2026 UMI 209 UMMISCO IRD/SU & Partners (IRIT, MIAT, ESPACE-DEV, CTU)
 *
 * Visit https://github.com/gama-platform/gama for license information and contacts.
 *
 ********************************************************************************************************/
package gama.ui.display.opengl4.renderer.passes;

import java.util.Arrays;
import java.util.Deque;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

import org.joml.Matrix4f;
import org.joml.Vector3f;

import com.jogamp.opengl.GL;
import com.jogamp.opengl.GL2ES3;
import com.jogamp.opengl.GL2GL3;
import com.jogamp.opengl.GL4;

import gama.api.utils.prefs.GamaPreferences;
import gama.ui.display.opengl4.gpu.FramebufferPool;
import gama.ui.display.opengl4.gpu.GL4Diagnostics;
import gama.ui.display.opengl4.gpu.GL4StateTracker;
import gama.ui.display.opengl4.gpu.GPUMemoryArena;
import gama.ui.display.opengl4.gpu.MeshLibrary;
import gama.ui.display.opengl4.gpu.ShaderLibrary;
import gama.ui.display.opengl4.gpu.TextureAtlasManager;
import gama.ui.display.opengl4.gpu.UniformBuffers;
import gama.ui.display.opengl4.gpu.VertexLayouts;
import gama.ui.display.opengl4.protocol.EffectSettings;
import gama.ui.display.opengl4.protocol.FrameDescriptor;
import gama.ui.display.opengl4.protocol.LayerDescriptor;
import gama.ui.display.opengl4.protocol.LayerPacket;
import gama.ui.display.opengl4.protocol.LightState;
import gama.ui.display.opengl4.renderer.GL4RenderGraph;
import gama.ui.display.opengl4.renderer.GPULayer;

/**
 * Depth-only real-time shadow-mapping pass rendering up to {@link FramebufferPool#MAX_SHADOW_LAYERS} directional and
 * spot lights into the shadow {@code GL_TEXTURE_2D_ARRAY} with texel-snapped directional frusta and alpha-cutout
 * support.
 *
 * <p>
 * Pure GPU pass: zero simulation, agent, layer, AWT, JTS, or SWT references and zero {@code glGet*} calls.
 * </p>
 */
public final class ShadowPass implements GL4RenderGraph.ShadowPass {

	private static final int TEX_UNIT_DIFFUSE = 0;
	private static final int TEX_UNIT_ATLAS = 1;
	private static final int TEX_UNIT_HEIGHT = 2;
	private static final int TEX_UNIT_SHADOW = 3;

	private static final int QUAD_VERTEX_COUNT = 6;
	private static final int WHITE_RGBA = VertexLayouts.packRgba8(255, 255, 255, 255);
	private static final float[] DEPTH_CLEAR = { 1.0f };
	private static final float MIN_SPOT_FOV_RAD = (float) Math.toRadians(2.0);
	private static final float MAX_SPOT_FOV_RAD = (float) Math.toRadians(150.0);
	private static final float FALLBACK_SPOT_HALF_ANGLE_RAD = (float) Math.toRadians(75.0);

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
	private final LightState[] activeCasters = new LightState[FramebufferPool.MAX_SHADOW_LAYERS];
	private final Matrix4f lightView = new Matrix4f();
	private final Matrix4f lightProj = new Matrix4f();
	private final Matrix4f layerModel = new Matrix4f();
	private final Matrix4f quadModel = new Matrix4f();
	private final Vector3f scratchDir = new Vector3f();
	private final Vector3f scratchOrigin = new Vector3f();
	private final int[] singleId = new int[1];

	private ShaderLibrary.Program mergedProgram;
	private ShaderLibrary.Program instancedProgram;
	private ShaderLibrary.Program fieldProgram;
	private int emptyVao;
	private boolean initialized;

	/** Creates a shadow pass optionally reusing cached {@code GL_R32F} height textures from {@code fieldPass}. */
	public ShadowPass(final FieldPass fieldPass) {
		this.fieldPass = fieldPass;
	}

	/** Compiles all three shadow shader variants, binds constant sampler units, and creates the empty field VAO. */
	public void initialize(final GL4 gl, final ShaderLibrary shaders, final GL4StateTracker state) {
		if (initialized) return;

		mergedProgram = shaders.getOrLoad(gl, "shadow_merged", "shadow.vert", "shadow.frag");
		bindStaticSamplers(gl, state, mergedProgram, false);

		instancedProgram = shaders.getOrLoad(gl, "shadow_instanced", "shadow.vert", "shadow.frag", "INSTANCED");
		bindStaticSamplers(gl, state, instancedProgram, false);

		fieldProgram = shaders.getOrLoad(gl, "shadow_field", "shadow.vert", "shadow.frag", "FIELD");
		bindStaticSamplers(gl, state, fieldProgram, true);

		gl.glGenVertexArrays(1, singleId, 0);
		emptyVao = singleId[0];
		initialized = true;
	}

	@Override
	public int render(final GL4RenderGraph.RenderContext ctx, final Matrix4f[] outShadowMatrices) {
		if (ctx == null || outShadowMatrices == null) return 0;
		final FrameDescriptor frame = ctx.frame();
		if (frame == null || !frame.lightingEnabled()) return 0;

		final EffectSettings effects = frame.effects();
		if (effects == null || !effects.shadows()) return 0;

		final LightState[] lights = frame.lights();
		if (lights == null || lights.length == 0) return 0;

		final int maxSlots = Math.min(FramebufferPool.MAX_SHADOW_LAYERS, outShadowMatrices.length);
		int casterCount = 0;
		int writtenLights = 0;
		// Mirror UniformBuffers.uploadLights so shadow slot indices never diverge when > MAX_LIGHTS lights are supplied.
		for (int i = 0; i < lights.length && writtenLights < UniformBuffers.MAX_LIGHTS && casterCount < maxSlots; i++) {
			final LightState light = lights[i];
			if (light == null) {
				continue;
			}
			writtenLights++;
			if (light.castShadow()
					&& (light.kind() == LightState.KIND_DIRECTIONAL || light.kind() == LightState.KIND_SPOT)) {
				activeCasters[casterCount++] = light;
			}
		}
		if (casterCount == 0) return 0;

		final List<GPULayer> layers = ctx.scene().getVisibleWorldLayers();
		if (layers.isEmpty()) return 0;

		final GL4 gl = ctx.gl();
		final GL4StateTracker state = ctx.state();
		if (!initialized) {
			initialize(gl, ctx.shaders(), state);
		}

		final FramebufferPool fbos = ctx.framebuffers();
		fbos.ensureShadowBuffers(gl, effects.shadowResolution());
		final int shadowFbo = fbos.getShadowFbo();
		final int shadowRes = fbos.getShadowResolution();

		final TextureAtlasManager textures = ctx.textures();
		final int neutralTex = textures.getNeutralTextureId();
		final int atlasTex = textures.getAtlasTextureArrayId();

		// Unbind unit 3 before writing into the shadow array FBO to prevent read/write feedback loops on macOS GL 4.1.
		state.bindTexture(TEX_UNIT_SHADOW, GL2ES3.GL_TEXTURE_2D_ARRAY, 0);
		// Keep units 0, 1, and 2 bound to valid target-matching textures for macOS Core sampler validation.
		state.bindTexture(TEX_UNIT_DIFFUSE, GL.GL_TEXTURE_2D, neutralTex);
		state.bindTexture(TEX_UNIT_ATLAS, GL2ES3.GL_TEXTURE_2D_ARRAY, atlasTex);
		state.bindTexture(TEX_UNIT_HEIGHT, GL.GL_TEXTURE_2D, neutralTex);

		state.bindFramebuffer(GL.GL_FRAMEBUFFER, shadowFbo);
		gl.glDrawBuffer(GL.GL_NONE);
		gl.glReadBuffer(GL.GL_NONE);
		state.setViewport(0, 0, shadowRes, shadowRes);
		state.disableScissor();
		state.setPolygonMode(GL2GL3.GL_FILL);
		// Disable face culling so thin single-sided walls and Y-flipped image quads cast complete shadows.
		state.setCull(false, GL.GL_BACK, GL.GL_CCW);
		state.setDepth(true, true, GL.GL_LEQUAL);
		state.setBlend(false, GL.GL_ONE, GL.GL_ZERO);
		gl.glEnable(GL.GL_POLYGON_OFFSET_FILL);
		gl.glPolygonOffset(1.5f, 4.0f);

		final float worldW = frame.worldWidth();
		final float worldH = frame.worldHeight();
		final float maxEnvDim = frame.maxEnvDim() > 0f ? frame.maxEnvDim() : Math.max(worldW, worldH);

		try {
			for (int slot = 0; slot < casterCount; slot++) {
				final LightState light = activeCasters[slot];
				if (outShadowMatrices[slot] == null) {
					outShadowMatrices[slot] = new Matrix4f();
				}
				computeLightViewProj(light, worldW, worldH, maxEnvDim, shadowRes, outShadowMatrices[slot]);

				fbos.attachShadowLayer(gl, slot);
				gl.glClearBufferfv(GL2ES3.GL_DEPTH, 0, DEPTH_CLEAR, 0);

				renderCasters(ctx, frame, layers, outShadowMatrices[slot], neutralTex);
			}
		} finally {
			gl.glDisable(GL.GL_POLYGON_OFFSET_FILL);
			state.bindFramebuffer(GL.GL_FRAMEBUFFER, 0);
			state.setViewport(0, 0, ctx.physW(), ctx.physH());
			state.setBlend(true, GL.GL_SRC_ALPHA, GL.GL_ONE_MINUS_SRC_ALPHA, GL.GL_SRC_ALPHA,
					GL.GL_ONE_MINUS_SRC_ALPHA);
			final boolean restoreCull = !frame.mapOrder() && GamaPreferences.Displays.ONLY_VISIBLE_FACES.getValue();
			state.setCull(restoreCull, GL.GL_BACK, GL.GL_CCW);
		}
		return casterCount;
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
			if (emptyVao != 0) {
				singleId[0] = emptyVao;
				gl.glDeleteVertexArrays(1, singleId, 0);
			}
		}
		Arrays.fill(activeCasters, null);
		instancedVaos.clear();
		emptyVao = 0;
		mergedProgram = null;
		instancedProgram = null;
		fieldProgram = null;
		initialized = false;
	}

	private void renderCasters(final GL4RenderGraph.RenderContext ctx, final FrameDescriptor frame,
			final List<GPULayer> layers, final Matrix4f lightViewProj, final int neutralTex) {
		final GL4 gl = ctx.gl();
		final GL4StateTracker state = ctx.state();
		final TextureAtlasManager textures = ctx.textures();

		boolean mergedVpSet = false;
		boolean instancedVpSet = false;
		boolean fieldVpSet = false;

		for (int layerIdx = 0; layerIdx < layers.size(); layerIdx++) {
			final GPULayer layer = layers.get(layerIdx);
			final LayerDescriptor desc = layer.getDescriptor();
			if (!desc.visible() || desc.alpha() < 0.9999f) continue;

			computeLayerTransform(desc, frame.worldWidth(), frame.worldHeight(), layerModel);
			final float zOffset = frame.zFightingEnabled() && !frame.mapOrder()
					? desc.order() * frame.zFactor() * Math.max(1f, frame.maxEnvDim()) * 1e-3f : 0f;

			final Deque<GPULayer.UploadedSlice> slices = layer.getSlices();
			final boolean nonTrace = slices.size() <= 1 && desc.traceCapacity() <= 0;
			int sliceIdx = 0;
			for (final GPULayer.UploadedSlice slice : slices) {
				final float fadeAlpha = layer.sliceFadeAlpha(sliceIdx++);
				if (fadeAlpha < 0.9999f) continue;
				final float effectiveAlpha = desc.alpha() * fadeAlpha;

				boolean layerUboUploaded = false;

				// 1. Opaque merged indexed meshes.
				final List<GPULayer.UploadedMesh> meshes = slice.meshes();
				for (int i = 0; i < meshes.size(); i++) {
					final GPULayer.UploadedMesh mesh = meshes.get(i);
					final GPUMemoryArena.ArenaSlice arenaSlice = mesh.slice();
					if (!mesh.castShadow() || mesh.transparent() || arenaSlice == null || arenaSlice.indexCount() <= 0) {
						continue;
					}

					if (!layerUboUploaded) {
						ctx.uniformBuffers().uploadLayer(gl, layerModel, null, effectiveAlpha, zOffset, desc.layerId(),
								0);
						layerUboUploaded = true;
					}

					state.bindProgram(mergedProgram.id());
					if (!mergedVpSet) {
						mergedProgram.setMat4(gl, "uLightViewProj", lightViewProj);
						mergedVpSet = true;
					}
					final boolean textured = mesh.textured() && mesh.textureAssetId() > 0;
					final TextureAtlasManager.TextureHandle tex = textured ? textures.get(mesh.textureAssetId()) : null;
					bindTextureUniforms(gl, state, mergedProgram, neutralTex, tex, textured, false);

					state.bindVao(arenaSlice.vao());
					gl.glDrawElementsBaseVertex(GL.GL_TRIANGLES, arenaSlice.indexCount(), GL.GL_UNSIGNED_INT,
							(long) arenaSlice.firstIndex() * Integer.BYTES, arenaSlice.baseVertex());
					ctx.diagnostics().recordDraw(GL4Diagnostics.PassKind.SHADOW, 1);
				}

				// 2. Opaque instanced built-in & asset meshes (shader skips instances without FLAG_CAST_SHADOW).
				final List<GPULayer.UploadedInstances> instances = slice.instances();
				for (int i = 0; i < instances.size(); i++) {
					final GPULayer.UploadedInstances inst = instances.get(i);
					if (inst.transparent() || inst.instanceCount() <= 0 || inst.instanceVbo() == 0) continue;

					final MeshLibrary.GPUMesh gpuMesh = inst.meshAssetId() > 0
							? ctx.meshes().getAsset(inst.meshAssetId())
							: ctx.meshes().getBuiltIn(inst.builtInMeshId());
					if (gpuMesh == null || gpuMesh.parts() == null || gpuMesh.parts().length == 0) continue;

					state.bindProgram(instancedProgram.id());
					if (!instancedVpSet) {
						instancedProgram.setMat4(gl, "uLightViewProj", lightViewProj);
						instancedVpSet = true;
					}

					boolean tintOverridden = false;
					for (final MeshLibrary.MeshPart part : gpuMesh.parts()) {
						if (part == null || part.slice() == null || part.slice().indexCount() <= 0) continue;
						final GPUMemoryArena.ArenaSlice arenaSlice = part.slice();

						final int matRgba = part.materialRgba();
						if (matRgba != WHITE_RGBA && matRgba != 0) {
							ctx.uniformBuffers().uploadLayer(gl, layerModel, null, effectiveAlpha, zOffset,
									desc.layerId(), 0, (matRgba & 0xFF) / 255f, ((matRgba >>> 8) & 0xFF) / 255f,
									((matRgba >>> 16) & 0xFF) / 255f, ((matRgba >>> 24) & 0xFF) / 255f);
							tintOverridden = true;
							layerUboUploaded = false;
						} else if (tintOverridden || !layerUboUploaded) {
							ctx.uniformBuffers().uploadLayer(gl, layerModel, null, effectiveAlpha, zOffset,
									desc.layerId(), 0);
							tintOverridden = false;
							layerUboUploaded = true;
						}

						final int texId = part.alternateTexture() && inst.altTextureAssetId() > 0
								? inst.altTextureAssetId()
								: inst.textureAssetId() > 0 ? inst.textureAssetId() : part.materialTextureAssetId();
						final TextureAtlasManager.TextureHandle tex = texId > 0 ? textures.get(texId) : null;
						bindTextureUniforms(gl, state, instancedProgram, neutralTex, tex, texId > 0,
								inst.usesAtlasUv());

						final InstancedSlabVao entry = acquireInstancedVao(gl, state, ctx.arena(),
								arenaSlice.slabIndex(), inst.instanceVbo(), inst.byteOffset());
						state.bindVao(entry.vao);
						gl.glDrawElementsInstancedBaseVertex(GL.GL_TRIANGLES, arenaSlice.indexCount(),
								GL.GL_UNSIGNED_INT, (long) arenaSlice.firstIndex() * Integer.BYTES,
								inst.instanceCount(), arenaSlice.baseVertex());
						ctx.diagnostics().recordDraw(GL4Diagnostics.PassKind.SHADOW, inst.instanceCount());
					}
				}

				// 3. Opaque world-space image quads (alpha-cutout shadows via shadow.frag when textured).
				final LayerPacket.ImageQuad[] imageQuads = slice.imageQuads();
				if (imageQuads != null && imageQuads.length > 0) {
					final MeshLibrary.GPUMesh unitQuad = ctx.meshes().getBuiltIn(MeshLibrary.MESH_UNIT_QUAD);
					if (unitQuad != null && unitQuad.parts() != null && unitQuad.parts().length > 0) {
						final GPUMemoryArena.ArenaSlice qSlice = unitQuad.parts()[0].slice();
						for (final LayerPacket.ImageQuad quad : imageQuads) {
							if (quad == null || quad.alpha() < 0.9999f || ((quad.tintRgba() >>> 24) & 0xFF) < 255) {
								continue;
							}
							quadModel.set(layerModel).translate(quad.x(), quad.y(), quad.z());
							if (quad.rotAngleDeg() != 0f) {
								rotateSafe(quadModel, quad.rotAngleDeg(), quad.rotAxisX(), quad.rotAxisY(),
										quad.rotAxisZ());
							}
							// Match OpaquePass centering and Y-flip so top-down image alpha cutouts cast aligned shadows.
							quadModel.scale(quad.width(), -quad.height(), 1f).translate(-0.5f, -0.5f, 0f);

							final int tint = quad.tintRgba();
							ctx.uniformBuffers().uploadLayer(gl, quadModel, null, effectiveAlpha, zOffset,
									desc.layerId(), 0, (tint & 0xFF) / 255f, ((tint >>> 8) & 0xFF) / 255f,
									((tint >>> 16) & 0xFF) / 255f, ((tint >>> 24) & 0xFF) / 255f * quad.alpha());
							layerUboUploaded = false;

							state.bindProgram(mergedProgram.id());
							if (!mergedVpSet) {
								mergedProgram.setMat4(gl, "uLightViewProj", lightViewProj);
								mergedVpSet = true;
							}
							final boolean textured = quad.textureAssetId() > 0;
							final TextureAtlasManager.TextureHandle tex = textured ? textures.get(quad.textureAssetId())
									: null;
							bindTextureUniforms(gl, state, mergedProgram, neutralTex, tex, textured, false);

							state.bindVao(qSlice.vao());
							gl.glDrawElementsBaseVertex(GL.GL_TRIANGLES, qSlice.indexCount(), GL.GL_UNSIGNED_INT,
									(long) qSlice.firstIndex() * Integer.BYTES, qSlice.baseVertex());
							ctx.diagnostics().recordDraw(GL4Diagnostics.PassKind.SHADOW, 1);
						}
					}
				}

				// 4. Opaque height-field terrain reusing FieldPass's cached GL_R32F height textures.
				if (fieldPass != null) {
					final LayerPacket.FieldData[] fields = slice.fields();
					if (fields != null && fields.length > 0) {
						for (int fi = 0; fi < fields.length; fi++) {
							final LayerPacket.FieldData field = fields[fi];
							if (field == null || field.wireframe() || field.cols() <= 0 || field.rows() <= 0) {
								continue;
							}
							final int heightTex = fieldPass.getHeightTexture(desc.layerId(), slice.revision(),
									nonTrace, fi);
							if (heightTex == 0) continue;

							if (!layerUboUploaded) {
								ctx.uniformBuffers().uploadLayer(gl, layerModel, null, effectiveAlpha, zOffset,
										desc.layerId(), 0);
								layerUboUploaded = true;
							}

							state.bindProgram(fieldProgram.id());
							if (!fieldVpSet) {
								fieldProgram.setMat4(gl, "uLightViewProj", lightViewProj);
								fieldVpSet = true;
							}
							// Bind neutral diffuse texture on unit 0 and height texture on unit 2 to avoid target/unit clashes.
							state.bindTexture(TEX_UNIT_DIFFUSE, GL.GL_TEXTURE_2D, neutralTex);
							state.bindTexture(TEX_UNIT_HEIGHT, GL.GL_TEXTURE_2D, heightTex);
							fieldProgram.setInt(gl, "uUseTexture", 0);
							fieldProgram.setInt(gl, "uUseAtlas", 0);
							fieldProgram.setFloat(gl, "uAtlasLayer", 0f);
							setIvec2(gl, fieldProgram, "uGridDims", field.cols(), field.rows());
							fieldProgram.setVec2(gl, "uWorldSize", field.worldWidth(), field.worldHeight());
							fieldProgram.setFloat(gl, "uZScale", field.zScale());
							final boolean hasAbove = Float.isFinite(field.above());
							fieldProgram.setFloat(gl, "uAbove", hasAbove ? field.above() : 0f);
							fieldProgram.setInt(gl, "uHasAbove", hasAbove ? 1 : 0);
							fieldProgram.setInt(gl, "uTriangulated", field.triangulated() ? 1 : 0);

							state.bindVao(emptyVao);
							gl.glDrawArraysInstanced(GL.GL_TRIANGLES, 0, QUAD_VERTEX_COUNT,
									field.cols() * field.rows());
							ctx.diagnostics().recordDraw(GL4Diagnostics.PassKind.SHADOW, field.cols() * field.rows());
						}
					}
				}
			}
		}
	}

	private void computeLightViewProj(final LightState light, final float worldW, final float worldH,
			final float maxEnvDim, final int shadowRes, final Matrix4f out) {
		final float safeMaxDim = Math.max(maxEnvDim, 1.0f);
		if (light.kind() == LightState.KIND_DIRECTIONAL) {
			// Match GL4Graphics/lighting.glsl: directional (dx, dy, dz) points toward the light source in GL space.
			normalizeSafe(light.dx(), light.dy(), light.dz(), 0f, 0f, 1f, scratchDir);
			final float upY = Math.abs(scratchDir.z) > 0.99f ? 1f : 0f;
			final float upZ = Math.abs(scratchDir.z) > 0.99f ? 0f : 1f;

			final float cx = worldW * 0.5f;
			final float cy = -worldH * 0.5f;
			final float radius = Math.max(safeMaxDim * 0.85f, 1.0f);
			final float dist = radius * 2.0f;

			lightView.setLookAt(cx + scratchDir.x * dist, cy + scratchDir.y * dist, scratchDir.z * dist, cx, cy, 0f, 0f,
					upY, upZ);

			// Snap the world origin to exact shadow-map texel increments in light space to eliminate edge swimming.
			final float texelSize = (2.0f * radius) / Math.max(shadowRes, 1);
			lightView.transformPosition(0f, 0f, 0f, scratchOrigin);
			final float offsetX = Math.round(scratchOrigin.x / texelSize) * texelSize - scratchOrigin.x;
			final float offsetY = Math.round(scratchOrigin.y / texelSize) * texelSize - scratchOrigin.y;
			final float left = -radius - offsetX;
			final float right = radius - offsetX;
			final float bottom = -radius - offsetY;
			final float top = radius - offsetY;

			lightProj.setOrtho(left, right, bottom, top, 0.1f * radius, 4.0f * radius);
			out.set(lightProj).mul(lightView);
			return;
		}

		// Match GL4Graphics/lighting.glsl: spot (dx, dy, dz) points away from the light along the beam axis.
		normalizeSafe(light.dx(), light.dy(), light.dz(), 0f, 0f, -1f, scratchDir);
		final float upY = Math.abs(scratchDir.z) > 0.99f ? 1f : 0f;
		final float upZ = Math.abs(scratchDir.z) > 0.99f ? 0f : 1f;
		lightView.setLookAt(light.px(), light.py(), light.pz(), light.px() + scratchDir.x, light.py() + scratchDir.y,
				light.pz() + scratchDir.z, 0f, upY, upZ);

		final float halfAngle = light.spotCutoffCos() > 0f
				? (float) Math.acos(Math.clamp(light.spotCutoffCos(), 0.001f, 0.9999f))
				: FALLBACK_SPOT_HALF_ANGLE_RAD;
		final float fovRad = Math.clamp(halfAngle * 2.0f, MIN_SPOT_FOV_RAD, MAX_SPOT_FOV_RAD);
		final float near = Math.max(0.1f, safeMaxDim * 1e-3f);
		final float far = Math.max(near + 1.0f, safeMaxDim * 3.0f);
		lightProj.setPerspective(fovRad, 1.0f, near, far);
		out.set(lightProj).mul(lightView);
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
			final ShaderLibrary.Program program, final int neutralTex, final TextureAtlasManager.TextureHandle tex,
			final boolean textured, final boolean instanceHasAtlasUv) {
		final boolean validTex = textured && tex != null;
		final boolean useAtlas = validTex && tex.isAtlas();
		if (useAtlas) {
			state.bindTexture(TEX_UNIT_DIFFUSE, GL.GL_TEXTURE_2D, neutralTex);
			program.setInt(gl, "uUseTexture", 1);
			program.setInt(gl, "uUseAtlas", 1);
			program.setFloat(gl, "uAtlasLayer", tex.atlasLayer());
			program.setVec4(gl, "uAtlasUvRect", tex.u0(), tex.v0(), tex.uScale(), tex.vScale());
			if (program.uniform(gl, "uApplyAtlasUvRect") >= 0) {
				program.setInt(gl, "uApplyAtlasUvRect", instanceHasAtlasUv ? 0 : 1);
			}
		} else {
			state.bindTexture(TEX_UNIT_DIFFUSE, GL.GL_TEXTURE_2D, validTex ? tex.glTextureId() : neutralTex);
			program.setInt(gl, "uUseTexture", validTex ? 1 : 0);
			program.setInt(gl, "uUseAtlas", 0);
			program.setFloat(gl, "uAtlasLayer", 0f);
			program.setVec4(gl, "uAtlasUvRect", 0f, 0f, 1f, 1f);
			if (program.uniform(gl, "uApplyAtlasUvRect") >= 0) {
				program.setInt(gl, "uApplyAtlasUvRect", 0);
			}
		}
	}

	private static void bindStaticSamplers(final GL4 gl, final GL4StateTracker state,
			final ShaderLibrary.Program program, final boolean withHeightTex) {
		state.bindProgram(program.id());
		program.setInt(gl, "uTexture", TEX_UNIT_DIFFUSE);
		program.setInt(gl, "uAtlasTexture", TEX_UNIT_ATLAS);
		if (withHeightTex) {
			program.setInt(gl, "uHeightTex", TEX_UNIT_HEIGHT);
		}
		state.bindProgram(0);
	}

	private static void setIvec2(final GL4 gl, final ShaderLibrary.Program program, final String name, final int x,
			final int y) {
		final int loc = program.uniform(gl, name);
		if (loc >= 0) {
			gl.glUniform2i(loc, x, y);
		}
	}

	private static void normalizeSafe(final float x, final float y, final float z, final float fx, final float fy,
			final float fz, final Vector3f out) {
		final float lenSq = x * x + y * y + z * z;
		if (lenSq <= 1e-12f || !Float.isFinite(lenSq)) {
			out.set(fx, fy, fz);
		} else {
			final float inv = (float) (1.0 / Math.sqrt(lenSq));
			out.set(x * inv, y * inv, z * inv);
		}
	}

	private static void computeLayerTransform(final LayerDescriptor desc, final float worldW, final float worldH,
			final Matrix4f outModel) {
		outModel.identity();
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
}
