/*******************************************************************************************************
 *
 * HaloBloomPass.java, in gama.ui.display.opengl4, is part of the source code of the GAMA modeling and simulation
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
 * Combined Jump-Flood Algorithm (JFA) crisp exterior halo/selection outline pass and 4-level Dual-Kawase emissive
 * glow / bloom pyramid pass composited onto {@code resolvedFbo} attachment 0.
 *
 * <p>
 * Each sub-effect is independently zero-cost skipped (zero FBO allocation, zero GL calls) when no visible layer emits
 * halos/selection or glow and {@code bloomIntensity <= 0}.
 * </p>
 */
public final class HaloBloomPass implements GL4RenderGraph.ScenePass {

	private static final int TEX_UNIT_PRIMARY = 0;
	private static final int TEX_UNIT_HALO_MASK = 1;
	private static final int[] JFA_STEPS = { 16, 8, 4, 2, 1 };
	private static final int[] MAIN_DRAW_BUFFERS = { GL.GL_COLOR_ATTACHMENT0, GL2ES3.GL_COLOR_ATTACHMENT1,
			GL2ES3.GL_COLOR_ATTACHMENT2 };

	private GL4StateTracker stateTracker;
	private ShaderLibrary.Program haloProgram;
	private ShaderLibrary.Program downsampleProgram;
	private ShaderLibrary.Program upsampleProgram;
	private int emptyVao;
	private int dummyBlackTex;
	private boolean initialized;
	private final int[] singleId = new int[1];

	/** Compiles JFA halo and Dual-Kawase bloom shaders and allocates helper GL handles. */
	public void initialize(final GL4 gl, final ShaderLibrary shaders, final GL4StateTracker state) {
		if (initialized) return;
		this.stateTracker = state;

		haloProgram = shaders.getOrLoad(gl, "halo_jfa", "fullscreen.vert", "halo_jfa.frag");
		state.bindProgram(haloProgram.id());
		haloProgram.setInt(gl, "uJfaTex", TEX_UNIT_PRIMARY);
		haloProgram.setInt(gl, "uHaloMaskTex", TEX_UNIT_HALO_MASK);

		downsampleProgram = shaders.getOrLoad(gl, "bloom_downsample", "fullscreen.vert", "bloom_downsample.frag");
		state.bindProgram(downsampleProgram.id());
		downsampleProgram.setInt(gl, "uSourceTex", TEX_UNIT_PRIMARY);
		downsampleProgram.setInt(gl, "uHaloMaskTex", TEX_UNIT_HALO_MASK);

		upsampleProgram = shaders.getOrLoad(gl, "bloom_upsample", "fullscreen.vert", "bloom_upsample.frag");
		state.bindProgram(upsampleProgram.id());
		upsampleProgram.setInt(gl, "uSourceTex", TEX_UNIT_PRIMARY);
		state.bindProgram(0);

		dummyBlackTex = createDummyBlackTexture(gl, state);
		gl.glGenVertexArrays(1, singleId, 0);
		emptyVao = singleId[0];
		initialized = true;
	}

	@Override
	public void render(final GL4RenderGraph.RenderContext ctx) {
		if (ctx == null || ctx.frame() == null) return;
		final FrameDescriptor frame = ctx.frame();
		final EffectSettings effects = frame.effects() != null ? frame.effects() : EffectSettings.DEFAULT;
		final float bloomIntensity = effects.bloomIntensity();
		final boolean useOit = effects.oit() && !frame.mapOrder();
		final boolean doHalo = ctx.scene().hasVisibleHaloOrSelection(useOit);
		final boolean doBloom = bloomIntensity > 0f || ctx.scene().hasVisibleGlow(useOit);
		if (!doHalo && !doBloom) return;

		final GL4 gl = ctx.gl();
		final GL4StateTracker state = ctx.state();
		if (!initialized) {
			initialize(gl, ctx.shaders(), state);
		}

		final FramebufferPool fbos = ctx.framebuffers();
		final int mainW = fbos.getMainWidth();
		final int mainH = fbos.getMainHeight();
		if (mainW <= 0 || mainH <= 0) return;

		final boolean restoreCull = !frame.mapOrder() && GamaPreferences.Displays.ONLY_VISIBLE_FACES.getValue();
		state.disableScissor();
		state.setPolygonMode(GL2GL3.GL_FILL);
		state.setCull(false, GL.GL_BACK, GL.GL_CCW);
		state.setDepth(false, false, GL.GL_LEQUAL);
		state.bindVao(emptyVao);

		try {
			if (doHalo) {
				renderHaloJfa(gl, state, fbos, mainW, mainH);
			}
			if (doBloom) {
				renderDualKawaseBloom(gl, state, fbos, mainW, mainH, bloomIntensity);
			}
		} finally {
			state.setBlend(true, GL.GL_SRC_ALPHA, GL.GL_ONE_MINUS_SRC_ALPHA, GL.GL_SRC_ALPHA,
					GL.GL_ONE_MINUS_SRC_ALPHA);
			state.bindFramebuffer(GL.GL_FRAMEBUFFER, fbos.getResolvedFbo());
			gl.glDrawBuffers(MAIN_DRAW_BUFFERS.length, MAIN_DRAW_BUFFERS, 0);
			state.setCull(restoreCull, GL.GL_BACK, GL.GL_CCW);
		}
	}

	private void renderHaloJfa(final GL4 gl, final GL4StateTracker state, final FramebufferPool fbos, final int mainW,
			final int mainH) {
		final int haloMaskTex = fbos.getResolvedHaloMaskTex();
		if (haloMaskTex == 0) return;

		fbos.ensureHaloBuffers(gl);
		final float invW = 1f / mainW;
		final float invH = 1f / mainH;

		state.setViewport(0, 0, mainW, mainH);
		state.setBlend(false, GL.GL_ONE, GL.GL_ZERO);
		state.bindProgram(haloProgram.id());
		haloProgram.setVec2(gl, "uTexelSize", invW, invH);
		haloProgram.setVec2(gl, "uTexSize", mainW, mainH);

		// 1. Seed initialization into haloFbo[0].
		state.bindFramebuffer(GL.GL_FRAMEBUFFER, fbos.getHaloFbo(0));
		gl.glDrawBuffer(GL.GL_COLOR_ATTACHMENT0);
		state.bindTexture(TEX_UNIT_PRIMARY, GL.GL_TEXTURE_2D, dummyBlackTex);
		state.bindTexture(TEX_UNIT_HALO_MASK, GL.GL_TEXTURE_2D, haloMaskTex);
		haloProgram.setInt(gl, "uMode", 0);
		haloProgram.setInt(gl, "uStep", 0);
		gl.glDrawArrays(GL.GL_TRIANGLES, 0, 3);

		// 2. Ping-pong JFA flooding (step sizes 16, 8, 4, 2, 1 cover up to 32 px outline width).
		int readIdx = 0;
		int writeIdx = 1;
		haloProgram.setInt(gl, "uMode", 1);
		state.bindTexture(TEX_UNIT_HALO_MASK, GL.GL_TEXTURE_2D, dummyBlackTex);
		for (final int step : JFA_STEPS) {
			state.bindFramebuffer(GL.GL_FRAMEBUFFER, fbos.getHaloFbo(writeIdx));
			gl.glDrawBuffer(GL.GL_COLOR_ATTACHMENT0);
			state.bindTexture(TEX_UNIT_PRIMARY, GL.GL_TEXTURE_2D, fbos.getHaloTex(readIdx));
			haloProgram.setInt(gl, "uStep", step);
			gl.glDrawArrays(GL.GL_TRIANGLES, 0, 3);
			final int tmp = readIdx;
			readIdx = writeIdx;
			writeIdx = tmp;
		}

		// 3. Resolve exterior outline into haloFbo[writeIdx] so resolvedHaloMaskTex is never sampled while
		// resolvedFbo is bound as draw framebuffer (zero macOS GL 4.1 feedback-loop risk).
		state.bindFramebuffer(GL.GL_FRAMEBUFFER, fbos.getHaloFbo(writeIdx));
		gl.glDrawBuffer(GL.GL_COLOR_ATTACHMENT0);
		state.bindTexture(TEX_UNIT_PRIMARY, GL.GL_TEXTURE_2D, fbos.getHaloTex(readIdx));
		state.bindTexture(TEX_UNIT_HALO_MASK, GL.GL_TEXTURE_2D, haloMaskTex);
		haloProgram.setInt(gl, "uMode", 2);
		gl.glDrawArrays(GL.GL_TRIANGLES, 0, 3);

		// 4. Composite pre-resolved outline onto resolvedFbo attachment 0.
		state.bindFramebuffer(GL.GL_FRAMEBUFFER, fbos.getResolvedFbo());
		gl.glDrawBuffer(GL.GL_COLOR_ATTACHMENT0);
		state.setBlend(true, GL.GL_SRC_ALPHA, GL.GL_ONE_MINUS_SRC_ALPHA, GL.GL_SRC_ALPHA, GL.GL_ONE_MINUS_SRC_ALPHA);
		state.bindTexture(TEX_UNIT_PRIMARY, GL.GL_TEXTURE_2D, fbos.getHaloTex(writeIdx));
		state.bindTexture(TEX_UNIT_HALO_MASK, GL.GL_TEXTURE_2D, dummyBlackTex);
		haloProgram.setInt(gl, "uMode", 3);
		gl.glDrawArrays(GL.GL_TRIANGLES, 0, 3);
	}

	private void renderDualKawaseBloom(final GL4 gl, final GL4StateTracker state, final FramebufferPool fbos,
			final int mainW, final int mainH, final float bloomIntensity) {
		final int colorTex = fbos.getResolvedColorTex();
		final int haloMaskTex = fbos.getResolvedHaloMaskTex();
		if (colorTex == 0) return;

		fbos.ensureBloomBuffers(gl);

		// 1. Prefilter emissive mask + optional soft-thresholded bright scene highlights into bloomFbo[0].
		state.setBlend(false, GL.GL_ONE, GL.GL_ZERO);
		state.bindProgram(downsampleProgram.id());
		state.bindFramebuffer(GL.GL_FRAMEBUFFER, fbos.getBloomFbo(0));
		state.setViewport(0, 0, fbos.getBloomWidth(0), fbos.getBloomHeight(0));
		gl.glDrawBuffer(GL.GL_COLOR_ATTACHMENT0);
		state.bindTexture(TEX_UNIT_PRIMARY, GL.GL_TEXTURE_2D, colorTex);
		state.bindTexture(TEX_UNIT_HALO_MASK, GL.GL_TEXTURE_2D, haloMaskTex != 0 ? haloMaskTex : dummyBlackTex);
		downsampleProgram.setVec2(gl, "uTexelSize", 1f / mainW, 1f / mainH);
		downsampleProgram.setInt(gl, "uIsPrefilter", 1);
		downsampleProgram.setFloat(gl, "uBloomIntensity", bloomIntensity);
		gl.glDrawArrays(GL.GL_TRIANGLES, 0, 3);

		// 2. Downsample pyramid levels 1..BLOOM_LEVELS-1.
		downsampleProgram.setInt(gl, "uIsPrefilter", 0);
		state.bindTexture(TEX_UNIT_HALO_MASK, GL.GL_TEXTURE_2D, dummyBlackTex);
		for (int i = 1; i < FramebufferPool.BLOOM_LEVELS; i++) {
			final int prevW = fbos.getBloomWidth(i - 1);
			final int prevH = fbos.getBloomHeight(i - 1);
			state.bindFramebuffer(GL.GL_FRAMEBUFFER, fbos.getBloomFbo(i));
			state.setViewport(0, 0, fbos.getBloomWidth(i), fbos.getBloomHeight(i));
			gl.glDrawBuffer(GL.GL_COLOR_ATTACHMENT0);
			state.bindTexture(TEX_UNIT_PRIMARY, GL.GL_TEXTURE_2D, fbos.getBloomTex(i - 1));
			downsampleProgram.setVec2(gl, "uTexelSize", 1f / prevW, 1f / prevH);
			gl.glDrawArrays(GL.GL_TRIANGLES, 0, 3);
		}

		// 3. Upsample + additively accumulate pyramid levels BLOOM_LEVELS-2..0.
		state.setBlend(true, GL.GL_ONE, GL.GL_ONE, GL.GL_ZERO, GL.GL_ONE);
		state.bindProgram(upsampleProgram.id());
		upsampleProgram.setFloat(gl, "uIntensity", 1f);
		for (int i = FramebufferPool.BLOOM_LEVELS - 2; i >= 0; i--) {
			final int srcW = fbos.getBloomWidth(i + 1);
			final int srcH = fbos.getBloomHeight(i + 1);
			state.bindFramebuffer(GL.GL_FRAMEBUFFER, fbos.getBloomFbo(i));
			state.setViewport(0, 0, fbos.getBloomWidth(i), fbos.getBloomHeight(i));
			gl.glDrawBuffer(GL.GL_COLOR_ATTACHMENT0);
			state.bindTexture(TEX_UNIT_PRIMARY, GL.GL_TEXTURE_2D, fbos.getBloomTex(i + 1));
			upsampleProgram.setVec2(gl, "uTexelSize", 1f / srcW, 1f / srcH);
			gl.glDrawArrays(GL.GL_TRIANGLES, 0, 3);
		}

		// 4. Additively composite bloomTex[0] onto resolvedFbo attachment 0.
		final float bloomScale = bloomIntensity > 0f ? bloomIntensity : 1.0f;
		state.bindFramebuffer(GL.GL_FRAMEBUFFER, fbos.getResolvedFbo());
		state.setViewport(0, 0, mainW, mainH);
		gl.glDrawBuffer(GL.GL_COLOR_ATTACHMENT0);
		state.bindTexture(TEX_UNIT_PRIMARY, GL.GL_TEXTURE_2D, fbos.getBloomTex(0));
		upsampleProgram.setVec2(gl, "uTexelSize", 1f / fbos.getBloomWidth(0), 1f / fbos.getBloomHeight(0));
		upsampleProgram.setFloat(gl, "uIntensity", bloomScale);
		gl.glDrawArrays(GL.GL_TRIANGLES, 0, 3);
	}

	@Override
	public void dispose(final GL4 gl) {
		if (gl != null) {
			if (emptyVao != 0) {
				singleId[0] = emptyVao;
				gl.glDeleteVertexArrays(1, singleId, 0);
			}
			if (dummyBlackTex != 0) {
				if (stateTracker != null) {
					stateTracker.onTextureDeleted(dummyBlackTex);
				}
				singleId[0] = dummyBlackTex;
				gl.glDeleteTextures(1, singleId, 0);
			}
		}
		emptyVao = 0;
		dummyBlackTex = 0;
		haloProgram = null;
		downsampleProgram = null;
		upsampleProgram = null;
		stateTracker = null;
		initialized = false;
	}

	private int createDummyBlackTexture(final GL4 gl, final GL4StateTracker state) {
		gl.glGenTextures(1, singleId, 0);
		final int tex = singleId[0];
		final ByteBuffer px = ByteBuffer.allocateDirect(4).order(ByteOrder.nativeOrder());
		px.put((byte) 0).put((byte) 0).put((byte) 0).put((byte) 0).flip();
		state.bindTexture(TEX_UNIT_HALO_MASK, GL.GL_TEXTURE_2D, tex);
		gl.glTexImage2D(GL.GL_TEXTURE_2D, 0, GL.GL_RGBA8, 1, 1, 0, GL.GL_RGBA, GL.GL_UNSIGNED_BYTE, px);
		gl.glTexParameteri(GL.GL_TEXTURE_2D, GL.GL_TEXTURE_MIN_FILTER, GL.GL_NEAREST);
		gl.glTexParameteri(GL.GL_TEXTURE_2D, GL.GL_TEXTURE_MAG_FILTER, GL.GL_NEAREST);
		gl.glTexParameteri(GL.GL_TEXTURE_2D, GL.GL_TEXTURE_WRAP_S, GL.GL_CLAMP_TO_EDGE);
		gl.glTexParameteri(GL.GL_TEXTURE_2D, GL.GL_TEXTURE_WRAP_T, GL.GL_CLAMP_TO_EDGE);
		return tex;
	}
}
