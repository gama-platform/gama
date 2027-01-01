/*******************************************************************************************************
 *
 * Sdf2DPass.java, in gama.ui.display.opengl4, is part of the source code of the GAMA modeling and simulation
 * platform (v.2025-03).
 *
 * (c) 2007-2026 UMI 209 UMMISCO IRD/SU & Partners (IRIT, MIAT, ESPACE-DEV, CTU)
 *
 * Visit https://github.com/gama-platform/gama for license information and contacts.
 *
 ********************************************************************************************************/
package gama.ui.display.opengl4.renderer.passes;

import java.util.Deque;
import java.util.List;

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
import gama.ui.display.opengl4.gpu.ShaderLibrary;
import gama.ui.display.opengl4.gpu.VertexLayouts;
import gama.ui.display.opengl4.protocol.FrameDescriptor;
import gama.ui.display.opengl4.protocol.LayerDescriptor;
import gama.ui.display.opengl4.renderer.GL4RenderGraph;
import gama.ui.display.opengl4.renderer.GPULayer;

/**
 * Renders instanced analytic signed-distance-field 2D primitives (circles, ellipses, rectangles, rounded rectangles)
 * with resolution-independent anti-aliasing, fill + border compositing, optional lighting, and halo-mask output.
 */
public final class Sdf2DPass implements GL4RenderGraph.LayeredPass {

	private static final int QUAD_VERTEX_COUNT = 6;
	private static final int TEX_UNIT_SHADOW = 3;
	private static final float[] WHITE_BORDER = { 1f, 1f, 1f, 1f };

	private GL4StateTracker stateTracker;
	private ShaderLibrary.Program program;
	private ShaderLibrary.Program wboitProgram;
	private int vao;
	private int dummyShadowTex;
	private boolean initialized;

	private final Matrix4f layerModel = new Matrix4f();
	private final Matrix3f layerNormalMat = new Matrix3f();
	private final int[] singleId = new int[1];

	/** Compiles {@code sdf2d.vert}/{@code sdf2d.frag}, binds the shadow sampler unit, and creates the SDF2D VAO. */
	public void initialize(final GL4 gl, final ShaderLibrary shaders, final GL4StateTracker state) {
		if (initialized) return;
		this.stateTracker = state;
		program = shaders.getOrLoad(gl, "sdf2d", "sdf2d.vert", "sdf2d.frag");
		state.bindProgram(program.id());
		program.setInt(gl, "uShadowMaps", TEX_UNIT_SHADOW);
		state.bindProgram(0);

		dummyShadowTex = createDummyShadowTexture(gl, state);
		gl.glGenVertexArrays(1, singleId, 0);
		vao = singleId[0];
		initialized = true;
	}

	@Override
	public void render(final GL4RenderGraph.RenderContext ctx, final boolean transparentPass) {
		renderInternal(ctx, transparentPass, false, null);
	}

	@Override
	public void renderLayer(final GL4RenderGraph.RenderContext ctx, final GPULayer layer) {
		if (ctx == null || layer == null || !hasAnySdf2D(layer)) return;
		renderInternal(ctx, false, false, layer);
	}

	/**
	 * Renders only transparent SDF2D batches using the lazily compiled {@code WBOIT} shader variant without modifying
	 * framebuffer, depth, or per-buffer blend state.
	 */
	public void renderWboit(final GL4RenderGraph.RenderContext ctx) {
		renderInternal(ctx, true, true, null);
	}

	private static boolean hasAnySdf2D(final GPULayer layer) {
		final LayerDescriptor desc = layer.getDescriptor();
		if (!desc.visible() || desc.alpha() <= 0.01f) return false;
		for (final GPULayer.UploadedSlice slice : layer.getSlices()) {
			if (!slice.sdf2Ds().isEmpty()) return true;
		}
		return false;
	}

	private void renderInternal(final GL4RenderGraph.RenderContext ctx, final boolean transparentPass,
			final boolean wboitMode, final GPULayer singleLayer) {
		final GL4 gl = ctx.gl();
		final GL4StateTracker state = ctx.state();
		if (!initialized) {
			initialize(gl, ctx.shaders(), state);
		}

		final FrameDescriptor frame = ctx.frame();
		if (frame == null) return;

		final boolean mapOrder = !wboitMode && frame.mapOrder();
		if (mapOrder && transparentPass) return;

		final List<GPULayer> layers = singleLayer != null ? null : ctx.scene().getVisibleWorldLayers();
		final int layerCount = singleLayer != null ? 1 : layers.size();
		if (layerCount == 0) return;

		final ShaderLibrary.Program activeProgram;
		if (wboitMode) {
			if (wboitProgram == null) {
				wboitProgram = ctx.shaders().getOrLoad(gl, "sdf2d_wboit", "sdf2d.vert", "sdf2d.frag", "WBOIT");
				state.bindProgram(wboitProgram.id());
				wboitProgram.setInt(gl, "uShadowMaps", TEX_UNIT_SHADOW);
			}
			activeProgram = wboitProgram;
		} else {
			activeProgram = program;
		}

		// Keep unit 3 bound to a valid shadow 2D array texture so macOS GL 4.1 never flags sampler mismatches.
		final int shadowTex = ctx.framebuffers().getShadowTex();
		state.bindTexture(TEX_UNIT_SHADOW, GL2ES3.GL_TEXTURE_2D_ARRAY, shadowTex != 0 ? shadowTex : dummyShadowTex);

		final boolean restoreCull = !mapOrder && GamaPreferences.Displays.ONLY_VISIBLE_FACES.getValue();
		state.setPolygonMode(GL2GL3.GL_FILL);
		state.setCull(false, GL.GL_BACK, GL.GL_CCW);
		if (!wboitMode) {
			if (mapOrder) {
				state.setDepth(false, false, GL.GL_LEQUAL);
			} else if (transparentPass) {
				state.setDepth(true, false, GL.GL_LEQUAL);
			} else {
				state.setDepth(true, true, GL.GL_LEQUAL);
			}

			// Enable straight-alpha blending on color attachment 0 only so AA fringes blend cleanly without corrupting
			// MRT normal (1) or halo-mask (2) attachments.
			state.setBlend(true, GL.GL_SRC_ALPHA, GL.GL_ONE_MINUS_SRC_ALPHA, GL.GL_SRC_ALPHA,
					GL.GL_ONE_MINUS_SRC_ALPHA);
			gl.glDisablei(GL.GL_BLEND, 1);
			gl.glDisablei(GL.GL_BLEND, 2);
		}

		try {
			state.bindProgram(activeProgram.id());
			state.bindVao(vao);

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

					final List<GPULayer.UploadedSdf2D> sdfs = slice.sdf2Ds();
					boolean layerUboUploaded = false;
					for (int i = 0; i < sdfs.size(); i++) {
						final GPULayer.UploadedSdf2D batch = sdfs.get(i);
						if (batch.quadCount() <= 0 || batch.quadVbo() == 0) continue;
						if (!shouldDrawBatch(batch.transparent(), mapOrder, transparentPass, sliceTranslucent)) {
							continue;
						}
						if (!layerUboUploaded) {
							ctx.uniformBuffers().uploadLayer(gl, layerModel, layerNormalMat, effectiveAlpha, zOffset,
									desc.layerId(), 0);
							layerUboUploaded = true;
						}
						// Rebind attributes unconditionally because recycled layer VBO handles may be reused by GL.
						VertexLayouts.configureSdf2DVao(gl, batch.quadVbo());
						gl.glDrawArraysInstanced(GL.GL_TRIANGLES, 0, QUAD_VERTEX_COUNT, batch.quadCount());
						ctx.diagnostics().recordDraw(GL4Diagnostics.PassKind.SDF, batch.quadCount());
					}
				}
			}
		} finally {
			if (!wboitMode) {
				gl.glEnablei(GL.GL_BLEND, 1);
				gl.glEnablei(GL.GL_BLEND, 2);
			}
			state.setCull(restoreCull, GL.GL_BACK, GL.GL_CCW);
		}
	}

	@Override
	public void dispose(final GL4 gl) {
		if (gl != null) {
			if (vao != 0) {
				singleId[0] = vao;
				gl.glDeleteVertexArrays(1, singleId, 0);
			}
			if (dummyShadowTex != 0) {
				if (stateTracker != null) {
					stateTracker.onTextureDeleted(dummyShadowTex);
				}
				singleId[0] = dummyShadowTex;
				gl.glDeleteTextures(1, singleId, 0);
			}
		}
		vao = 0;
		dummyShadowTex = 0;
		program = null;
		wboitProgram = null;
		stateTracker = null;
		initialized = false;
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

	private static boolean shouldDrawBatch(final boolean batchTransparent, final boolean mapOrder,
			final boolean transparentPass, final boolean sliceTranslucent) {
		if (mapOrder) return true;
		if (!transparentPass) return !sliceTranslucent && !batchTransparent;
		return sliceTranslucent || batchTransparent;
	}

	private static void computeLayerTransform(final LayerDescriptor desc, final float worldW, final float worldH,
			final Matrix4f outModel, final Matrix3f outNormal) {
		outModel.identity();
		if (desc.rotAngleDeg() != 0f) {
			final float cx = desc.offX() + worldW * desc.scaleX() * 0.5f;
			final float cy = desc.offY() - worldH * desc.scaleY() * 0.5f;
			outModel.translate(cx, cy, 0f);
			rotateSafe(outModel, desc.rotAngleDeg(), desc.rotAxisX(), desc.rotAxisY(), desc.rotAxisZ());
			outModel.translate(-cx, -cy, 0f);
		}
		outModel.translate(desc.offX(), desc.offY(), desc.offZ()).scale(desc.scaleX(), desc.scaleY(), desc.scaleZ());
		outModel.normal(outNormal);
		if (!Float.isFinite(outNormal.m00) || !Float.isFinite(outNormal.m11) || !Float.isFinite(outNormal.m22)) {
			outNormal.identity();
		}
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
