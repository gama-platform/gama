/*******************************************************************************************************
 *
 * WboitPass.java, in gama.ui.display.opengl4, is part of the source code of the GAMA modeling and simulation
 * platform (v.2025-03).
 *
 * (c) 2007-2026 UMI 209 UMMISCO IRD/SU & Partners (IRIT, MIAT, ESPACE-DEV, CTU)
 *
 * Visit https://github.com/gama-platform/gama for license information and contacts.
 *
 ********************************************************************************************************/
package gama.ui.display.opengl4.renderer.passes;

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
 * Weighted Blended Order-Independent Transparency (McGuire &amp; Bavoil 2013) pass using OpenGL 4.1 indexed buffer
 * blending ({@code glBlendFunci}) into lazy {@code RGBA16F}/{@code R8} accumulation and revealage targets, followed
 * by fullscreen compositing onto {@code resolvedFbo} attachment 0.
 *
 * <p>
 * Skipped with zero FBO allocation and zero GL calls when {@code !effects.oit()} or {@code mapOrder} is active.
 * </p>
 */
public final class WboitPass implements GL4RenderGraph.ScenePass {

	private static final int TEX_UNIT_ACCUM = 0;
	private static final int TEX_UNIT_REVEAL = 1;

	private static final int[] WBOIT_DRAW_BUFFERS = { GL.GL_COLOR_ATTACHMENT0, GL2ES3.GL_COLOR_ATTACHMENT1 };
	private static final int[] MAIN_DRAW_BUFFERS = { GL.GL_COLOR_ATTACHMENT0, GL2ES3.GL_COLOR_ATTACHMENT1,
			GL2ES3.GL_COLOR_ATTACHMENT2 };
	private static final float[] ACCUM_CLEAR = { 0f, 0f, 0f, 0f };
	private static final float[] REVEAL_CLEAR = { 1f, 1f, 1f, 1f };

	private final OpaquePass opaquePass;
	private final FieldPass fieldPass;
	private final PolylinePass polylinePass;
	private final Sdf2DPass sdf2DPass;

	private ShaderLibrary.Program compositeProgram;
	private int emptyVao;
	private boolean initialized;
	private final int[] singleId = new int[1];

	/** Creates a WBOIT pass delegating transparent accumulation draws to the four geometry passes. */
	public WboitPass(final OpaquePass opaquePass, final FieldPass fieldPass, final PolylinePass polylinePass,
			final Sdf2DPass sdf2DPass) {
		this.opaquePass = opaquePass;
		this.fieldPass = fieldPass;
		this.polylinePass = polylinePass;
		this.sdf2DPass = sdf2DPass;
	}

	/** Compiles {@code wboit_composite.frag} and allocates the zero-VBO fullscreen triangle VAO. */
	public void initialize(final GL4 gl, final ShaderLibrary shaders, final GL4StateTracker state) {
		if (initialized) return;
		compositeProgram = shaders.getOrLoad(gl, "wboit_composite", "fullscreen.vert", "wboit_composite.frag");
		state.bindProgram(compositeProgram.id());
		compositeProgram.setInt(gl, "uWboitAccum", TEX_UNIT_ACCUM);
		compositeProgram.setInt(gl, "uWboitReveal", TEX_UNIT_REVEAL);
		state.bindProgram(0);

		gl.glGenVertexArrays(1, singleId, 0);
		emptyVao = singleId[0];
		initialized = true;
	}

	@Override
	public void render(final GL4RenderGraph.RenderContext ctx) {
		if (ctx == null || ctx.frame() == null) return;
		final FrameDescriptor frame = ctx.frame();
		final EffectSettings effects = frame.effects() != null ? frame.effects() : EffectSettings.DEFAULT;
		if (!effects.oit() || frame.mapOrder()) return;

		final GL4 gl = ctx.gl();
		final GL4StateTracker state = ctx.state();
		if (!initialized) {
			initialize(gl, ctx.shaders(), state);
		}

		final FramebufferPool fbos = ctx.framebuffers();
		final int mainW = fbos.getMainWidth();
		final int mainH = fbos.getMainHeight();
		if (mainW <= 0 || mainH <= 0) return;

		fbos.ensureWboitBuffers(gl);

		final boolean restoreCull = GamaPreferences.Displays.ONLY_VISIBLE_FACES.getValue();

		// 1. Accumulate transparent geometry into RGBA16F accum + R8 reveal with shared read-only resolvedDepthTex.
		state.bindFramebuffer(GL.GL_FRAMEBUFFER, fbos.getWboitFbo());
		state.setViewport(0, 0, mainW, mainH);
		state.disableScissor();
		gl.glDrawBuffers(WBOIT_DRAW_BUFFERS.length, WBOIT_DRAW_BUFFERS, 0);
		gl.glClearBufferfv(GL2ES3.GL_COLOR, 0, ACCUM_CLEAR, 0);
		gl.glClearBufferfv(GL2ES3.GL_COLOR, 1, REVEAL_CLEAR, 0);

		state.setDepth(true, false, GL.GL_LEQUAL);
		gl.glEnable(GL.GL_BLEND);
		gl.glEnablei(GL.GL_BLEND, 0);
		gl.glBlendFunci(0, GL.GL_ONE, GL.GL_ONE);
		gl.glBlendEquationi(0, GL.GL_FUNC_ADD);
		gl.glEnablei(GL.GL_BLEND, 1);
		gl.glBlendFunci(1, GL.GL_ZERO, GL.GL_ONE_MINUS_SRC_COLOR);
		gl.glBlendEquationi(1, GL.GL_FUNC_ADD);

		try {
			if (opaquePass != null) opaquePass.renderWboit(ctx);
			if (fieldPass != null) fieldPass.renderWboit(ctx);
			if (polylinePass != null) polylinePass.renderWboit(ctx);
			if (sdf2DPass != null) sdf2DPass.renderWboit(ctx);
		} finally {
			// Restore driver blend state unconditionally (state.setBlend alone would short-circuit if cached).
			gl.glBlendEquation(GL.GL_FUNC_ADD);
			gl.glBlendFuncSeparate(GL.GL_SRC_ALPHA, GL.GL_ONE_MINUS_SRC_ALPHA, GL.GL_SRC_ALPHA,
					GL.GL_ONE_MINUS_SRC_ALPHA);
			gl.glEnablei(GL.GL_BLEND, 0);
			gl.glEnablei(GL.GL_BLEND, 1);
			gl.glEnablei(GL.GL_BLEND, 2);
			state.setBlend(true, GL.GL_SRC_ALPHA, GL.GL_ONE_MINUS_SRC_ALPHA, GL.GL_SRC_ALPHA,
					GL.GL_ONE_MINUS_SRC_ALPHA);
		}

		// 2. Composite accumulated transparency onto resolvedFbo attachment 0.
		state.bindFramebuffer(GL.GL_FRAMEBUFFER, fbos.getResolvedFbo());
		state.setViewport(0, 0, mainW, mainH);
		state.disableScissor();
		gl.glDrawBuffer(GL.GL_COLOR_ATTACHMENT0);
		state.setPolygonMode(GL2GL3.GL_FILL);
		state.setCull(false, GL.GL_BACK, GL.GL_CCW);
		state.setDepth(false, false, GL.GL_LEQUAL);
		state.setBlend(true, GL.GL_SRC_ALPHA, GL.GL_ONE_MINUS_SRC_ALPHA, GL.GL_SRC_ALPHA, GL.GL_ONE_MINUS_SRC_ALPHA);

		try {
			state.bindTexture(TEX_UNIT_ACCUM, GL.GL_TEXTURE_2D, fbos.getWboitAccumTex());
			state.bindTexture(TEX_UNIT_REVEAL, GL.GL_TEXTURE_2D, fbos.getWboitRevealTex());
			state.bindProgram(compositeProgram.id());
			state.bindVao(emptyVao);
			gl.glDrawArrays(GL.GL_TRIANGLES, 0, 3);
		} finally {
			state.bindFramebuffer(GL.GL_FRAMEBUFFER, fbos.getResolvedFbo());
			gl.glDrawBuffers(MAIN_DRAW_BUFFERS.length, MAIN_DRAW_BUFFERS, 0);
			state.setCull(restoreCull, GL.GL_BACK, GL.GL_CCW);
		}
	}

	@Override
	public void dispose(final GL4 gl) {
		if (gl != null && emptyVao != 0) {
			singleId[0] = emptyVao;
			gl.glDeleteVertexArrays(1, singleId, 0);
		}
		emptyVao = 0;
		compositeProgram = null;
		initialized = false;
	}
}
