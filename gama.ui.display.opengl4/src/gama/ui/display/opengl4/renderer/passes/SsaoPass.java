/*******************************************************************************************************
 *
 * SsaoPass.java, in gama.ui.display.opengl4, is part of the source code of the GAMA modeling and simulation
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
import java.util.Random;

import org.joml.Matrix4f;

import com.jogamp.opengl.GL;
import com.jogamp.opengl.GL2ES3;
import com.jogamp.opengl.GL2GL3;
import com.jogamp.opengl.GL4;

import gama.api.utils.prefs.GamaPreferences;
import gama.ui.display.opengl4.gpu.FramebufferPool;
import gama.ui.display.opengl4.gpu.GL4StateTracker;
import gama.ui.display.opengl4.gpu.ShaderLibrary;
import gama.ui.display.opengl4.protocol.EffectSettings;
import gama.ui.display.opengl4.protocol.FrameDescriptor;
import gama.ui.display.opengl4.renderer.GL4RenderGraph;

/**
 * Half-resolution 16-sample hemisphere screen-space ambient occlusion pass with 2-pass separable depth-aware
 * bilateral blur and multiplicative application onto {@code resolvedFbo} attachment 0.
 *
 * <p>
 * Skipped with zero FBO allocation and zero GL calls when {@code aoIntensity <= 0} or {@code mapOrder} is active.
 * </p>
 */
public final class SsaoPass implements GL4RenderGraph.ScenePass {

	private static final int KERNEL_SAMPLES = 16;
	private static final int TEX_UNIT_DEPTH = 0;
	private static final int TEX_UNIT_NORMAL = 1;
	private static final int TEX_UNIT_NOISE = 2;
	private static final int TEX_UNIT_SSAO = 0;
	private static final int TEX_UNIT_BLUR_DEPTH = 1;

	private static final int[] MAIN_DRAW_BUFFERS = { GL.GL_COLOR_ATTACHMENT0, GL2ES3.GL_COLOR_ATTACHMENT1,
			GL2ES3.GL_COLOR_ATTACHMENT2 };

	private GL4StateTracker stateTracker;
	private ShaderLibrary.Program ssaoProgram;
	private ShaderLibrary.Program blurProgram;
	private int emptyVao;
	private int dummyWhiteTex;
	private boolean initialized;

	private final Matrix4f invProj = new Matrix4f();
	private final int[] singleId = new int[1];

	/** Compiles SSAO and bilateral-blur shaders, uploads the 16-sample kernel, and allocates helper GL handles. */
	public void initialize(final GL4 gl, final ShaderLibrary shaders, final GL4StateTracker state) {
		if (initialized) return;
		this.stateTracker = state;

		ssaoProgram = shaders.getOrLoad(gl, "ssao", "fullscreen.vert", "ssao.frag");
		state.bindProgram(ssaoProgram.id());
		ssaoProgram.setInt(gl, "uDepthTex", TEX_UNIT_DEPTH);
		ssaoProgram.setInt(gl, "uNormalTex", TEX_UNIT_NORMAL);
		ssaoProgram.setInt(gl, "uNoiseTex", TEX_UNIT_NOISE);
		// Query "[0]" first for strict Apple OpenGL 4.1 Core uniform-array compatibility.
		int samplesLoc = ssaoProgram.uniform(gl, "uSamples[0]");
		if (samplesLoc < 0) samplesLoc = ssaoProgram.uniform(gl, "uSamples");
		if (samplesLoc >= 0) {
			gl.glUniform3fv(samplesLoc, KERNEL_SAMPLES, buildHemisphereKernel(), 0);
		}

		blurProgram = shaders.getOrLoad(gl, "ssao_bilateral_blur", "fullscreen.vert", "bilateral_blur.frag");
		state.bindProgram(blurProgram.id());
		blurProgram.setInt(gl, "uSsaoTex", TEX_UNIT_SSAO);
		blurProgram.setInt(gl, "uDepthTex", TEX_UNIT_BLUR_DEPTH);
		state.bindProgram(0);

		dummyWhiteTex = createDummyWhiteTexture(gl, state);
		gl.glGenVertexArrays(1, singleId, 0);
		emptyVao = singleId[0];
		initialized = true;
	}

	@Override
	public void render(final GL4RenderGraph.RenderContext ctx) {
		if (ctx == null || ctx.frame() == null) return;
		final FrameDescriptor frame = ctx.frame();
		final EffectSettings effects = frame.effects() != null ? frame.effects() : EffectSettings.DEFAULT;
		final float aoIntensity = effects.aoIntensity();
		if (frame.mapOrder() || aoIntensity <= 0f) return;

		final GL4 gl = ctx.gl();
		final GL4StateTracker state = ctx.state();
		if (!initialized) {
			initialize(gl, ctx.shaders(), state);
		}

		final FramebufferPool fbos = ctx.framebuffers();
		final int depthTex = fbos.getResolvedDepthTex();
		final int normalTex = fbos.getResolvedNormalTex();
		final int mainW = fbos.getMainWidth();
		final int mainH = fbos.getMainHeight();
		if (depthTex == 0 || normalTex == 0 || mainW <= 0 || mainH <= 0) return;

		fbos.ensureSsaoBuffers(gl);
		final int ssaoW = fbos.getSsaoWidth();
		final int ssaoH = fbos.getSsaoHeight();
		if (ssaoW <= 0 || ssaoH <= 0) return;

		computeSafeInverse(ctx.projection(), invProj);
		final float maxEnv = Math.max(frame.maxEnvDim(), 1f);
		final boolean isOrtho = frame.ortho() || (ctx.camera() != null && ctx.camera().ortho());
		final float radius = isOrtho ? Math.max(0.05f, maxEnv * 0.02f) : Math.clamp(maxEnv * 0.015f, 0.25f, 25f);
		final boolean restoreCull = GamaPreferences.Displays.ONLY_VISIBLE_FACES.getValue();

		state.disableScissor();
		state.setPolygonMode(GL2GL3.GL_FILL);
		state.setCull(false, GL.GL_BACK, GL.GL_CCW);
		state.setDepth(false, false, GL.GL_LEQUAL);
		state.bindVao(emptyVao);

		try {
			// 1. Half-resolution raw SSAO into ssaoRawFbo.
			state.bindFramebuffer(GL.GL_FRAMEBUFFER, fbos.getSsaoRawFbo());
			state.setViewport(0, 0, ssaoW, ssaoH);
			gl.glDrawBuffer(GL.GL_COLOR_ATTACHMENT0);
			state.setBlend(false, GL.GL_ONE, GL.GL_ZERO);

			state.bindTexture(TEX_UNIT_DEPTH, GL.GL_TEXTURE_2D, depthTex);
			state.bindTexture(TEX_UNIT_NORMAL, GL.GL_TEXTURE_2D, normalTex);
			state.bindTexture(TEX_UNIT_NOISE, GL.GL_TEXTURE_2D, fbos.getSsaoNoiseTex());

			state.bindProgram(ssaoProgram.id());
			ssaoProgram.setMat4(gl, "uInvProj", invProj);
			ssaoProgram.setVec2(gl, "uSsaoSize", ssaoW, ssaoH);
			ssaoProgram.setFloat(gl, "uRadius", radius);
			gl.glDrawArrays(GL.GL_TRIANGLES, 0, 3);

			// 2. Horizontal depth-aware bilateral blur: ssaoRawTex -> ssaoBlurFbo.
			state.bindFramebuffer(GL.GL_FRAMEBUFFER, fbos.getSsaoBlurFbo());
			gl.glDrawBuffer(GL.GL_COLOR_ATTACHMENT0);
			state.bindTexture(TEX_UNIT_SSAO, GL.GL_TEXTURE_2D, fbos.getSsaoRawTex());
			state.bindTexture(TEX_UNIT_BLUR_DEPTH, GL.GL_TEXTURE_2D, depthTex);

			state.bindProgram(blurProgram.id());
			blurProgram.setInt(gl, "uMode", 0);
			blurProgram.setVec2(gl, "uDirection", 1f / ssaoW, 0f);
			blurProgram.setMat4(gl, "uInvProj", invProj);
			blurProgram.setFloat(gl, "uRadius", radius);
			blurProgram.setFloat(gl, "uAoIntensity", aoIntensity);
			gl.glDrawArrays(GL.GL_TRIANGLES, 0, 3);

			// 3. Vertical depth-aware bilateral blur: ssaoBlurTex -> ssaoRawFbo.
			state.bindFramebuffer(GL.GL_FRAMEBUFFER, fbos.getSsaoRawFbo());
			gl.glDrawBuffer(GL.GL_COLOR_ATTACHMENT0);
			state.bindTexture(TEX_UNIT_SSAO, GL.GL_TEXTURE_2D, fbos.getSsaoBlurTex());
			blurProgram.setVec2(gl, "uDirection", 0f, 1f / ssaoH);
			gl.glDrawArrays(GL.GL_TRIANGLES, 0, 3);

			// 4. Multiplicatively apply blurred AO onto resolvedFbo attachment 0 (bind dummy on depth unit to avoid
			// any macOS GL 4.1 feedback loop against resolvedFbo's attached resolvedDepthTex).
			state.bindFramebuffer(GL.GL_FRAMEBUFFER, fbos.getResolvedFbo());
			state.setViewport(0, 0, mainW, mainH);
			gl.glDrawBuffer(GL.GL_COLOR_ATTACHMENT0);
			state.setBlend(true, GL.GL_DST_COLOR, GL.GL_ZERO, GL.GL_ZERO, GL.GL_ONE);

			state.bindTexture(TEX_UNIT_SSAO, GL.GL_TEXTURE_2D, fbos.getSsaoRawTex());
			state.bindTexture(TEX_UNIT_BLUR_DEPTH, GL.GL_TEXTURE_2D, dummyWhiteTex);
			blurProgram.setInt(gl, "uMode", 1);
			gl.glDrawArrays(GL.GL_TRIANGLES, 0, 3);
		} finally {
			state.setBlend(true, GL.GL_SRC_ALPHA, GL.GL_ONE_MINUS_SRC_ALPHA, GL.GL_SRC_ALPHA,
					GL.GL_ONE_MINUS_SRC_ALPHA);
			state.bindFramebuffer(GL.GL_FRAMEBUFFER, fbos.getResolvedFbo());
			gl.glDrawBuffers(MAIN_DRAW_BUFFERS.length, MAIN_DRAW_BUFFERS, 0);
			state.setCull(restoreCull, GL.GL_BACK, GL.GL_CCW);
		}
	}

	@Override
	public void dispose(final GL4 gl) {
		if (gl != null) {
			if (emptyVao != 0) {
				singleId[0] = emptyVao;
				gl.glDeleteVertexArrays(1, singleId, 0);
			}
			if (dummyWhiteTex != 0) {
				if (stateTracker != null) {
					stateTracker.onTextureDeleted(dummyWhiteTex);
				}
				singleId[0] = dummyWhiteTex;
				gl.glDeleteTextures(1, singleId, 0);
			}
		}
		emptyVao = 0;
		dummyWhiteTex = 0;
		ssaoProgram = null;
		blurProgram = null;
		stateTracker = null;
		initialized = false;
	}

	private static float[] buildHemisphereKernel() {
		final float[] kernel = new float[KERNEL_SAMPLES * 3];
		final Random rng = new Random(0x55A0L);
		for (int i = 0; i < KERNEL_SAMPLES; i++) {
			float x = rng.nextFloat() * 2f - 1f;
			float y = rng.nextFloat() * 2f - 1f;
			float z = 0.1f + rng.nextFloat() * 0.9f;
			final float invLen = (float) (1.0 / Math.max(Math.sqrt(x * x + y * y + z * z), 1e-6));
			final float t = (float) i / KERNEL_SAMPLES;
			final float scale = 0.18f + 0.82f * (t * t);
			kernel[i * 3] = x * invLen * scale;
			kernel[i * 3 + 1] = y * invLen * scale;
			kernel[i * 3 + 2] = z * invLen * scale;
		}
		return kernel;
	}

	private static void computeSafeInverse(final Matrix4f src, final Matrix4f dst) {
		if (src == null) {
			dst.identity();
			return;
		}
		src.invert(dst);
		if (!Float.isFinite(dst.m00()) || !Float.isFinite(dst.m11()) || !Float.isFinite(dst.m22())
				|| !Float.isFinite(dst.m33())) {
			dst.identity();
		}
	}

	private int createDummyWhiteTexture(final GL4 gl, final GL4StateTracker state) {
		gl.glGenTextures(1, singleId, 0);
		final int tex = singleId[0];
		final ByteBuffer px = ByteBuffer.allocateDirect(4).order(ByteOrder.nativeOrder());
		px.put((byte) 255).put((byte) 255).put((byte) 255).put((byte) 255).flip();
		state.bindTexture(TEX_UNIT_BLUR_DEPTH, GL.GL_TEXTURE_2D, tex);
		gl.glTexImage2D(GL.GL_TEXTURE_2D, 0, GL.GL_RGBA8, 1, 1, 0, GL.GL_RGBA, GL.GL_UNSIGNED_BYTE, px);
		gl.glTexParameteri(GL.GL_TEXTURE_2D, GL.GL_TEXTURE_MIN_FILTER, GL.GL_NEAREST);
		gl.glTexParameteri(GL.GL_TEXTURE_2D, GL.GL_TEXTURE_MAG_FILTER, GL.GL_NEAREST);
		gl.glTexParameteri(GL.GL_TEXTURE_2D, GL.GL_TEXTURE_WRAP_S, GL.GL_CLAMP_TO_EDGE);
		gl.glTexParameteri(GL.GL_TEXTURE_2D, GL.GL_TEXTURE_WRAP_T, GL.GL_CLAMP_TO_EDGE);
		return tex;
	}
}
