/*******************************************************************************************************
 *
 * CompositeKeystonePass.java, in gama.ui.display.opengl4, is part of the source code of the GAMA modeling and
 * simulation platform (v.2025-03).
 *
 * (c) 2007-2026 UMI 209 UMMISCO IRD/SU & Partners (IRIT, MIAT, ESPACE-DEV, CTU)
 *
 * Visit https://github.com/gama-platform/gama for license information and contacts.
 *
 ********************************************************************************************************/
package gama.ui.display.opengl4.renderer.passes;

import java.nio.ByteBuffer;
import java.nio.ByteOrder;

import org.joml.Matrix4f;
import org.joml.Vector3f;

import com.jogamp.opengl.GL;
import com.jogamp.opengl.GL4;
import com.jogamp.opengl.GLException;

import gama.ui.display.opengl4.gpu.FramebufferPool;
import gama.ui.display.opengl4.gpu.GL4StateTracker;
import gama.ui.display.opengl4.gpu.ShaderLibrary;
import gama.ui.display.opengl4.protocol.CameraState;
import gama.ui.display.opengl4.protocol.EffectSettings;
import gama.ui.display.opengl4.protocol.LightState;
import gama.ui.display.opengl4.renderer.GL4RenderGraph;

/**
 * Composites the resolved scene color with optional SSAO, WBOIT, JFA halo, and bloom textures, then presents either
 * directly via a zero-VBO fullscreen triangle or through an exact projective quadrilateral keystone warp
 * ({@code 0=BL, 1=TL, 2=TR, 3=BR}).
 *
 * <p>
 * Pure GPU pass: zero simulation, agent, layer, AWT, JTS, or SWT references and zero {@code glGet*} calls.
 * </p>
 */
public final class CompositeKeystonePass implements GL4RenderGraph.ScenePass {

	private static final int TEX_UNIT_SCENE = 0;
	private static final int TEX_UNIT_SSAO = 1;
	private static final int TEX_UNIT_WBOIT_ACCUM = 2;
	private static final int TEX_UNIT_WBOIT_REVEAL = 3;
	private static final int TEX_UNIT_HALO = 4;
	private static final int TEX_UNIT_BLOOM = 5;
	private static final int TEX_UNIT_NORMAL = 6;
	private static final int TEX_UNIT_DEPTH = 7;

	private static final int[] SINGLE_DRAW_BUFFER = { GL.GL_COLOR_ATTACHMENT0 };
	// Matches GamaCoordinateSequenceFactory.getKeystoneIdentity(): 0=BL, 1=TL, 2=TR, 3=BR.
	private static final float[] IDENTITY_KEYSTONE = { 0f, 0f, 0f, 1f, 1f, 1f, 1f, 0f };

	private GL4StateTracker stateTracker;
	private ShaderLibrary.Program compositeProgram;
	private ShaderLibrary.Program fxaaProgram;
	private ShaderLibrary.Program keystoneProgram;

	private int emptyVao;
	private int dummyWhiteTex;
	private int dummyBlackTex;
	private int dummyNormalTex;

	// Persistent post-composite RGBA8 (RGB + luma in A) target fed into the FXAA 3.11 edge-span pass.
	private int fxaaSrcFbo;
	private int fxaaSrcColorTex;
	private int fxaaSrcW;
	private int fxaaSrcH;

	// Intermediate anti-aliased target used only when projective keystone warping is active.
	private int keystoneFbo;
	private int keystoneColorTex;
	private int keystoneW;
	private int keystoneH;

	private int cornersLoc = -1;
	private int uvQLoc = -1;
	private GL4RenderGraph.ScenePass postCompositeOverlay;
	private final Matrix4f invProj = new Matrix4f();
	private final Vector3f tmpLightDir = new Vector3f();
	private final float[] cornersNdc = new float[8];
	private final float[] uvQ = new float[12];
	private final int[] singleId = new int[1];

	private boolean initialized;

	/** Compiles {@code composite} and {@code keystone} shaders and allocates fallback dummy textures and empty VAO. */
	public void initialize(final GL4 gl, final ShaderLibrary shaders, final GL4StateTracker state) {
		if (initialized) return;
		this.stateTracker = state;

		compositeProgram = shaders.getOrLoad(gl, "composite", "fullscreen.vert", "composite.frag");
		state.bindProgram(compositeProgram.id());
		compositeProgram.setInt(gl, "uSceneColor", TEX_UNIT_SCENE);
		compositeProgram.setInt(gl, "uSsaoTex", TEX_UNIT_SSAO);
		compositeProgram.setInt(gl, "uWboitAccum", TEX_UNIT_WBOIT_ACCUM);
		compositeProgram.setInt(gl, "uWboitReveal", TEX_UNIT_WBOIT_REVEAL);
		compositeProgram.setInt(gl, "uHaloTex", TEX_UNIT_HALO);
		compositeProgram.setInt(gl, "uBloomTex", TEX_UNIT_BLOOM);
		compositeProgram.setInt(gl, "uNormalTex", TEX_UNIT_NORMAL);
		compositeProgram.setInt(gl, "uDepthTex", TEX_UNIT_DEPTH);

		fxaaProgram = shaders.getOrLoad(gl, "fxaa", "fullscreen.vert", "fxaa.frag");
		state.bindProgram(fxaaProgram.id());
		fxaaProgram.setInt(gl, "uSourceTex", TEX_UNIT_SCENE);

		keystoneProgram = shaders.getOrLoad(gl, "keystone", "keystone.vert", "keystone.frag");
		state.bindProgram(keystoneProgram.id());
		keystoneProgram.setInt(gl, "uSourceTex", TEX_UNIT_SCENE);
		// Query "[0]" first for strict Apple OpenGL 4.1 Core driver compatibility on uniform arrays.
		cornersLoc = keystoneProgram.uniform(gl, "uCornersNdc[0]");
		if (cornersLoc < 0) cornersLoc = keystoneProgram.uniform(gl, "uCornersNdc");
		uvQLoc = keystoneProgram.uniform(gl, "uUvQ[0]");
		if (uvQLoc < 0) uvQLoc = keystoneProgram.uniform(gl, "uUvQ");
		state.bindProgram(0);

		dummyWhiteTex = createDummyTexture(gl, state, (byte) 255, (byte) 255, (byte) 255, (byte) 255);
		dummyBlackTex = createDummyTexture(gl, state, (byte) 0, (byte) 0, (byte) 0, (byte) 0);
		dummyNormalTex = createDummyTexture(gl, state, (byte) 128, (byte) 128, (byte) 255, (byte) 255);

		gl.glGenVertexArrays(1, singleId, 0);
		emptyVao = singleId[0];
		initialized = true;
	}

	/** Registers the screen-space overlay pass drawn after scene compositing (and before keystone warping). */
	public void setPostCompositeOverlay(final GL4RenderGraph.ScenePass overlayPass) {
		this.postCompositeOverlay = overlayPass;
	}

	@Override
	public void render(final GL4RenderGraph.RenderContext ctx) {
		renderToFramebuffer(ctx, 0, ctx.physW(), ctx.physH(), postCompositeOverlay);
	}

	/**
	 * Composites the scene (and applies projective keystone warping when active) into {@code targetFbo} at
	 * {@code (targetW, targetH)}. Reused directly by {@link SnapshotPass}.
	 */
	public void renderToFramebuffer(final GL4RenderGraph.RenderContext ctx, final int targetFbo, final int targetW,
			final int targetH) {
		renderToFramebuffer(ctx, targetFbo, targetW, targetH, postCompositeOverlay);
	}

	/**
	 * Composites the 3D scene into {@code targetFbo} (or intermediate keystone target), optionally runs
	 * {@code postCompositeOverlay} so screen-space UI overlays and HUDs stay crisp and unaffected by DoF, exposure,
	 * fog, outlines, or vignette, and then applies projective keystone warping when active.
	 */
	public void renderToFramebuffer(final GL4RenderGraph.RenderContext ctx, final int targetFbo, final int targetW,
			final int targetH, final GL4RenderGraph.ScenePass postCompositeOverlay) {
		if (ctx == null || ctx.frame() == null || targetW <= 0 || targetH <= 0) return;

		final GL4 gl = ctx.gl();
		final GL4StateTracker state = ctx.state();
		if (!initialized) {
			initialize(gl, ctx.shaders(), state);
		}

		final FramebufferPool fbos = ctx.framebuffers();
		final int mainW = fbos.getMainWidth();
		final int mainH = fbos.getMainHeight();
		final int sceneTex = fbos.getResolvedColorTex();
		if (mainW <= 0 || mainH <= 0 || sceneTex == 0) return;

		final boolean keystoneActive = ctx.keystoneShowHelper() || isNonIdentityKeystone(ctx.keystoneCorners8());

		state.disableScissor();
		state.setPolygonMode(com.jogamp.opengl.GL2GL3.GL_FILL);
		state.setCull(false, GL.GL_BACK, GL.GL_CCW);
		state.setDepth(false, false, GL.GL_LEQUAL);
		state.setBlend(false, GL.GL_ONE, GL.GL_ZERO);

		if (!keystoneActive) {
			ensureFxaaSourceBuffer(gl, state, mainW, mainH);
			bindAndComposite(ctx, fxaaSrcFbo, mainW, mainH, sceneTex);
			applyFxaa(gl, state, fxaaSrcColorTex, mainW, mainH, targetFbo, targetW, targetH);
			if (postCompositeOverlay != null) {
				state.bindFramebuffer(GL.GL_FRAMEBUFFER, targetFbo);
				state.setViewport(0, 0, targetW, targetH);
				gl.glDrawBuffer(targetFbo == 0 ? GL.GL_BACK : GL.GL_COLOR_ATTACHMENT0);
				try {
					postCompositeOverlay.render(ctx);
				} finally {
					state.bindFramebuffer(GL.GL_FRAMEBUFFER, targetFbo);
					state.setViewport(0, 0, targetW, targetH);
					gl.glDrawBuffer(targetFbo == 0 ? GL.GL_BACK : GL.GL_COLOR_ATTACHMENT0);
				}
			}
			return;
		}

		// Two-step keystone: composite -> FXAA into intermediate keystone texture, draw HUD overlays cleanly, then
		// projective-warp into targetFbo.
		ensureFxaaSourceBuffer(gl, state, mainW, mainH);
		ensureKeystoneBuffer(gl, state, mainW, mainH);
		bindAndComposite(ctx, fxaaSrcFbo, mainW, mainH, sceneTex);
		applyFxaa(gl, state, fxaaSrcColorTex, mainW, mainH, keystoneFbo, mainW, mainH);
		if (postCompositeOverlay != null) {
			state.bindFramebuffer(GL.GL_FRAMEBUFFER, keystoneFbo);
			state.setViewport(0, 0, mainW, mainH);
			gl.glDrawBuffer(GL.GL_COLOR_ATTACHMENT0);
			try {
				postCompositeOverlay.render(ctx);
			} finally {
				state.bindFramebuffer(GL.GL_FRAMEBUFFER, keystoneFbo);
				state.setViewport(0, 0, mainW, mainH);
				gl.glDrawBuffer(GL.GL_COLOR_ATTACHMENT0);
			}
		}

		state.disableScissor();
		state.setPolygonMode(com.jogamp.opengl.GL2GL3.GL_FILL);
		state.setCull(false, GL.GL_BACK, GL.GL_CCW);
		state.setDepth(false, false, GL.GL_LEQUAL);
		state.setBlend(false, GL.GL_ONE, GL.GL_ZERO);

		state.bindFramebuffer(GL.GL_FRAMEBUFFER, targetFbo);
		state.setViewport(0, 0, targetW, targetH);
		gl.glDrawBuffer(targetFbo == 0 ? GL.GL_BACK : GL.GL_COLOR_ATTACHMENT0);
		gl.glClearColor(0f, 0f, 0f, 1f);
		gl.glClear(GL.GL_COLOR_BUFFER_BIT);

		computeKeystoneHomography(ctx.keystoneCorners8(), cornersNdc, uvQ);
		state.bindProgram(keystoneProgram.id());
		if (cornersLoc >= 0) {
			gl.glUniform2fv(cornersLoc, 4, cornersNdc, 0);
		}
		if (uvQLoc >= 0) {
			gl.glUniform3fv(uvQLoc, 4, uvQ, 0);
		}
		state.bindTexture(TEX_UNIT_SCENE, GL.GL_TEXTURE_2D, keystoneColorTex);
		state.bindVao(emptyVao);
		gl.glDrawArrays(GL.GL_TRIANGLES, 0, 6);
	}

	@Override
	public void dispose(final GL4 gl) {
		if (gl != null) {
			deleteFxaaSourceBuffer(gl, stateTracker);
			deleteKeystoneBuffer(gl, stateTracker);
			if (emptyVao != 0) {
				singleId[0] = emptyVao;
				gl.glDeleteVertexArrays(1, singleId, 0);
			}
			deleteTexture(gl, dummyWhiteTex);
			deleteTexture(gl, dummyBlackTex);
			deleteTexture(gl, dummyNormalTex);
		}
		emptyVao = 0;
		dummyWhiteTex = 0;
		dummyBlackTex = 0;
		dummyNormalTex = 0;
		compositeProgram = null;
		fxaaProgram = null;
		keystoneProgram = null;
		stateTracker = null;
		cornersLoc = -1;
		uvQLoc = -1;
		initialized = false;
	}

	private void applyFxaa(final GL4 gl, final GL4StateTracker state, final int srcTex, final int srcW,
			final int srcH, final int targetFbo, final int targetW, final int targetH) {
		state.disableScissor();
		state.setPolygonMode(com.jogamp.opengl.GL2GL3.GL_FILL);
		state.setCull(false, GL.GL_BACK, GL.GL_CCW);
		state.setDepth(false, false, GL.GL_LEQUAL);
		state.setBlend(false, GL.GL_ONE, GL.GL_ZERO);

		state.bindFramebuffer(GL.GL_FRAMEBUFFER, targetFbo);
		state.setViewport(0, 0, targetW, targetH);
		gl.glDrawBuffer(targetFbo == 0 ? GL.GL_BACK : GL.GL_COLOR_ATTACHMENT0);

		state.bindTexture(TEX_UNIT_SCENE, GL.GL_TEXTURE_2D, srcTex);
		state.bindProgram(fxaaProgram.id());
		fxaaProgram.setVec2(gl, "uInvTexSize", 1f / Math.max(1, srcW), 1f / Math.max(1, srcH));
		state.bindVao(emptyVao);
		gl.glDrawArrays(GL.GL_TRIANGLES, 0, 3);
	}

	private void bindAndComposite(final GL4RenderGraph.RenderContext ctx, final int targetFbo, final int width,
			final int height, final int sceneTex) {
		final GL4 gl = ctx.gl();
		final GL4StateTracker state = ctx.state();
		final EffectSettings effects = ctx.frame().effects() != null ? ctx.frame().effects() : EffectSettings.DEFAULT;

		final int ssaoTex = ctx.ssaoTex();
		final int wboitAccumTex = ctx.wboitAccumTex();
		final int wboitRevealTex = ctx.wboitRevealTex();
		final int haloTex = ctx.haloTex();
		final int bloomTex = ctx.bloomTex();
		final int normalTex = ctx.framebuffers().getResolvedNormalTex();
		final int depthTex = ctx.framebuffers().getResolvedDepthTex();

		final boolean mapOrder = ctx.frame().mapOrder();
		final boolean useSsao = ssaoTex != 0 && effects.aoIntensity() > 0f;
		final boolean useWboit = wboitAccumTex != 0 && wboitRevealTex != 0;
		final boolean useHalo = haloTex != 0;
		final boolean useBloom = bloomTex != 0 && effects.bloomIntensity() > 0f;
		final boolean useOutlines = effects.outlines() && !mapOrder && normalTex != 0 && depthTex != 0;
		final boolean useFog = effects.fog() && !mapOrder && depthTex != 0;
		final boolean useRim = effects.rim() && !mapOrder && normalTex != 0 && depthTex != 0;
		final boolean useDof = effects.dof() && !mapOrder && depthTex != 0;
		final boolean useTonemap = effects.tonemap();
		final float exposure = effects.exposure();
		final float vignette = effects.vignette();

		boolean useContactShadows = false;
		if (effects.shadows() && !mapOrder && ctx.frame().lightingEnabled() && normalTex != 0 && depthTex != 0) {
			useContactShadows = resolvePrimaryLightDirView(ctx.frame().lights(), ctx.view(), tmpLightDir);
		}
		final boolean needDepth = useOutlines || useContactShadows || useFog || useRim || useDof || useTonemap
				|| Math.abs(exposure - 1f) > 1e-3f;
		final boolean needNormal = useOutlines || useContactShadows || useRim;

		state.bindFramebuffer(GL.GL_FRAMEBUFFER, targetFbo);
		state.setViewport(0, 0, width, height);
		gl.glDrawBuffer(targetFbo == 0 ? GL.GL_BACK : GL.GL_COLOR_ATTACHMENT0);

		// Keep every sampler unit bound to a valid GL_TEXTURE_2D for macOS OpenGL 4.1 Core completeness.
		state.bindTexture(TEX_UNIT_SCENE, GL.GL_TEXTURE_2D, sceneTex);
		state.bindTexture(TEX_UNIT_SSAO, GL.GL_TEXTURE_2D, useSsao ? ssaoTex : dummyWhiteTex);
		state.bindTexture(TEX_UNIT_WBOIT_ACCUM, GL.GL_TEXTURE_2D, useWboit ? wboitAccumTex : dummyBlackTex);
		state.bindTexture(TEX_UNIT_WBOIT_REVEAL, GL.GL_TEXTURE_2D, useWboit ? wboitRevealTex : dummyWhiteTex);
		state.bindTexture(TEX_UNIT_HALO, GL.GL_TEXTURE_2D, useHalo ? haloTex : dummyBlackTex);
		state.bindTexture(TEX_UNIT_BLOOM, GL.GL_TEXTURE_2D, useBloom ? bloomTex : dummyBlackTex);
		state.bindTexture(TEX_UNIT_NORMAL, GL.GL_TEXTURE_2D, needNormal ? normalTex : dummyNormalTex);
		state.bindTexture(TEX_UNIT_DEPTH, GL.GL_TEXTURE_2D, needDepth ? depthTex : dummyWhiteTex);

		state.bindProgram(compositeProgram.id());
		compositeProgram.setInt(gl, "uUseSsao", useSsao ? 1 : 0);
		compositeProgram.setFloat(gl, "uAoIntensity", effects.aoIntensity());
		compositeProgram.setInt(gl, "uUseWboit", useWboit ? 1 : 0);
		compositeProgram.setInt(gl, "uUseHalo", useHalo ? 1 : 0);
		compositeProgram.setInt(gl, "uUseBloom", useBloom ? 1 : 0);
		compositeProgram.setFloat(gl, "uBloomIntensity", effects.bloomIntensity());
		compositeProgram.setInt(gl, "uUseOutlines", useOutlines ? 1 : 0);
		if (useOutlines) {
			final int rgba = effects.outlineRgba();
			compositeProgram.setVec4(gl, "uOutlineColor", (rgba & 0xFF) / 255f, ((rgba >>> 8) & 0xFF) / 255f,
					((rgba >>> 16) & 0xFF) / 255f, ((rgba >>> 24) & 0xFF) / 255f);
			compositeProgram.setFloat(gl, "uOutlineWidthPx", Math.max(0.5f, effects.outlineWidthPx()));
		}
		compositeProgram.setInt(gl, "uUseContactShadows", useContactShadows ? 1 : 0);
		if (useContactShadows) {
			compositeProgram.setVec3(gl, "uContactLightDirView", tmpLightDir.x, tmpLightDir.y, tmpLightDir.z);
		}
		compositeProgram.setFloat(gl, "uFogDensity", useFog ? effects.fogDensity() : 0f);
		if (useFog) {
			final int fogRgba = effects.fogRgba() != 0 ? effects.fogRgba() : ctx.frame().bgRgba();
			compositeProgram.setVec3(gl, "uFogColor", (fogRgba & 0xFF) / 255f, ((fogRgba >>> 8) & 0xFF) / 255f,
					((fogRgba >>> 16) & 0xFF) / 255f);
		}
		compositeProgram.setInt(gl, "uUseTonemap", useTonemap ? 1 : 0);
		compositeProgram.setFloat(gl, "uExposure", exposure);
		compositeProgram.setFloat(gl, "uRimIntensity", useRim ? effects.rimIntensity() : 0f);
		if (useRim) {
			final int rimRgba = effects.rimRgba() != 0 ? effects.rimRgba() : EffectSettings.DEFAULT_RIM_RGBA;
			compositeProgram.setVec3(gl, "uRimColor", (rimRgba & 0xFF) / 255f, ((rimRgba >>> 8) & 0xFF) / 255f,
					((rimRgba >>> 16) & 0xFF) / 255f);
		}
		compositeProgram.setFloat(gl, "uVignette", vignette);
		compositeProgram.setFloat(gl, "uDofStrength", useDof ? effects.dofStrength() : 0f);
		if (useDof || useFog) {
			final CameraState cam = ctx.camera();
			float focusDist = Math.max(ctx.frame().maxEnvDim(), 10f);
			if (cam != null) {
				final float dx = cam.eyeX() - cam.targetX();
				final float dy = cam.eyeY() - cam.targetY();
				final float dz = cam.eyeZ() - cam.targetZ();
				final float dist = (float) Math.sqrt(dx * dx + dy * dy + dz * dz);
				if (dist > 1e-3f) {
					focusDist = dist;
				}
			}
			compositeProgram.setFloat(gl, "uFocusDistance", focusDist);
		}
		if (needDepth) {
			invProj.set(ctx.projection()).invert();
			compositeProgram.setMat4(gl, "uInvProj", invProj);
		}

		state.bindVao(emptyVao);
		gl.glDrawArrays(GL.GL_TRIANGLES, 0, 3);
	}

	private static boolean resolvePrimaryLightDirView(final LightState[] lights, final Matrix4f view,
			final Vector3f outDirView) {
		if (lights == null || lights.length == 0 || view == null) return false;
		LightState chosen = null;
		for (final LightState l : lights) {
			if (l == null || l.kind() != LightState.KIND_DIRECTIONAL) continue;
			if (l.castShadow()) {
				chosen = l;
				break;
			}
			if (chosen == null) {
				chosen = l;
			}
		}
		if (chosen == null) return false;
		outDirView.set(chosen.dx(), chosen.dy(), chosen.dz());
		if (outDirView.lengthSquared() < 1e-8f) return false;
		outDirView.normalize();
		view.transformDirection(outDirView);
		if (outDirView.lengthSquared() < 1e-8f) return false;
		outDirView.normalize();
		return true;
	}

	private static boolean isNonIdentityKeystone(final float[] corners8) {
		if (corners8 == null || corners8.length < 8) return false;
		for (int i = 0; i < 8; i++) {
			if (Math.abs(corners8[i] - IDENTITY_KEYSTONE[i]) > 1e-5f) return true;
		}
		return false;
	}

	/**
	 * Computes projective quadrilateral interpolation weights {@code (u*q, v*q, q)} matching
	 * {@code KeystoneHelper.createScreenSurface} for corners {@code 0=BL, 1=TL, 2=TR, 3=BR} in OpenGL bottom-up UV
	 * space ({@code BL=(0,0), TL=(0,1), TR=(1,1), BR=(1,0)}).
	 */
	private static void computeKeystoneHomography(final float[] corners8, final float[] outNdc, final float[] outUvQ) {
		for (int i = 0; i < 4; i++) {
			outNdc[i * 2] = corners8[i * 2] * 2f - 1f;
			outNdc[i * 2 + 1] = corners8[i * 2 + 1] * 2f - 1f;
		}
		final float p0x = outNdc[0], p0y = outNdc[1];
		final float p1x = outNdc[2], p1y = outNdc[3];
		final float p2x = outNdc[4], p2y = outNdc[5];
		final float p3x = outNdc[6], p3y = outNdc[7];

		final float ax = (p2x - p0x) * 0.5f;
		final float ay = (p2y - p0y) * 0.5f;
		final float bx = (p3x - p1x) * 0.5f;
		final float by = (p3y - p1y) * 0.5f;
		final float cross = ax * by - ay * bx;

		float q0 = 1f, q1 = 1f, q2 = 1f, q3 = 1f;
		if (Math.abs(cross) > 1e-6f) {
			final float cx = (p0x - p1x) * 0.5f;
			final float cy = (p0y - p1y) * 0.5f;
			final float s = (ax * cy - ay * cx) / cross;
			final float t = (bx * cy - by * cx) / cross;
			if (s > 1e-4f && s < 1f - 1e-4f && t > 1e-4f && t < 1f - 1e-4f) {
				q0 = 1f / (1f - t);
				q1 = 1f / (1f - s);
				q2 = 1f / t;
				q3 = 1f / s;
			}
		}

		// Corner 0 (BL): (u=0, v=0)
		outUvQ[0] = 0f;
		outUvQ[1] = 0f;
		outUvQ[2] = q0;
		// Corner 1 (TL): (u=0, v=1)
		outUvQ[3] = 0f;
		outUvQ[4] = q1;
		outUvQ[5] = q1;
		// Corner 2 (TR): (u=1, v=1)
		outUvQ[6] = q2;
		outUvQ[7] = q2;
		outUvQ[8] = q2;
		// Corner 3 (BR): (u=1, v=0)
		outUvQ[9] = q3;
		outUvQ[10] = 0f;
		outUvQ[11] = q3;
	}

	private void ensureFxaaSourceBuffer(final GL4 gl, final GL4StateTracker state, final int width, final int height) {
		if (fxaaSrcFbo != 0 && fxaaSrcW == width && fxaaSrcH == height) return;
		deleteFxaaSourceBuffer(gl, state);

		fxaaSrcW = width;
		fxaaSrcH = height;

		gl.glGenTextures(1, singleId, 0);
		fxaaSrcColorTex = singleId[0];
		state.bindTexture(TEX_UNIT_SCENE, GL.GL_TEXTURE_2D, fxaaSrcColorTex);
		gl.glTexImage2D(GL.GL_TEXTURE_2D, 0, GL.GL_RGBA8, width, height, 0, GL.GL_RGBA, GL.GL_UNSIGNED_BYTE, null);
		gl.glTexParameteri(GL.GL_TEXTURE_2D, GL.GL_TEXTURE_MIN_FILTER, GL.GL_LINEAR);
		gl.glTexParameteri(GL.GL_TEXTURE_2D, GL.GL_TEXTURE_MAG_FILTER, GL.GL_LINEAR);
		gl.glTexParameteri(GL.GL_TEXTURE_2D, GL.GL_TEXTURE_WRAP_S, GL.GL_CLAMP_TO_EDGE);
		gl.glTexParameteri(GL.GL_TEXTURE_2D, GL.GL_TEXTURE_WRAP_T, GL.GL_CLAMP_TO_EDGE);

		gl.glGenFramebuffers(1, singleId, 0);
		fxaaSrcFbo = singleId[0];
		state.bindFramebuffer(GL.GL_FRAMEBUFFER, fxaaSrcFbo);
		gl.glFramebufferTexture2D(GL.GL_FRAMEBUFFER, GL.GL_COLOR_ATTACHMENT0, GL.GL_TEXTURE_2D, fxaaSrcColorTex, 0);
		gl.glDrawBuffers(1, SINGLE_DRAW_BUFFER, 0);
		final int status = gl.glCheckFramebufferStatus(GL.GL_FRAMEBUFFER);
		if (status != GL.GL_FRAMEBUFFER_COMPLETE) {
			throw new GLException("fxaaSrcFbo incomplete: status=0x" + Integer.toHexString(status));
		}
	}

	private void deleteFxaaSourceBuffer(final GL4 gl, final GL4StateTracker state) {
		if (fxaaSrcFbo != 0) {
			singleId[0] = fxaaSrcFbo;
			gl.glDeleteFramebuffers(1, singleId, 0);
			if (state != null) {
				state.onFramebufferDeleted(fxaaSrcFbo);
			}
			fxaaSrcFbo = 0;
		}
		if (fxaaSrcColorTex != 0) {
			singleId[0] = fxaaSrcColorTex;
			gl.glDeleteTextures(1, singleId, 0);
			if (state != null) {
				state.onTextureDeleted(fxaaSrcColorTex);
			}
			fxaaSrcColorTex = 0;
		}
		fxaaSrcW = 0;
		fxaaSrcH = 0;
	}

	private void ensureKeystoneBuffer(final GL4 gl, final GL4StateTracker state, final int width, final int height) {
		if (keystoneFbo != 0 && keystoneW == width && keystoneH == height) return;
		deleteKeystoneBuffer(gl, state);

		keystoneW = width;
		keystoneH = height;

		gl.glGenTextures(1, singleId, 0);
		keystoneColorTex = singleId[0];
		state.bindTexture(TEX_UNIT_SCENE, GL.GL_TEXTURE_2D, keystoneColorTex);
		gl.glTexImage2D(GL.GL_TEXTURE_2D, 0, GL.GL_RGBA8, width, height, 0, GL.GL_RGBA, GL.GL_UNSIGNED_BYTE, null);
		gl.glTexParameteri(GL.GL_TEXTURE_2D, GL.GL_TEXTURE_MIN_FILTER, GL.GL_LINEAR);
		gl.glTexParameteri(GL.GL_TEXTURE_2D, GL.GL_TEXTURE_MAG_FILTER, GL.GL_LINEAR);
		gl.glTexParameteri(GL.GL_TEXTURE_2D, GL.GL_TEXTURE_WRAP_S, GL.GL_CLAMP_TO_EDGE);
		gl.glTexParameteri(GL.GL_TEXTURE_2D, GL.GL_TEXTURE_WRAP_T, GL.GL_CLAMP_TO_EDGE);

		gl.glGenFramebuffers(1, singleId, 0);
		keystoneFbo = singleId[0];
		state.bindFramebuffer(GL.GL_FRAMEBUFFER, keystoneFbo);
		gl.glFramebufferTexture2D(GL.GL_FRAMEBUFFER, GL.GL_COLOR_ATTACHMENT0, GL.GL_TEXTURE_2D, keystoneColorTex, 0);
		gl.glDrawBuffers(1, SINGLE_DRAW_BUFFER, 0);
		final int status = gl.glCheckFramebufferStatus(GL.GL_FRAMEBUFFER);
		if (status != GL.GL_FRAMEBUFFER_COMPLETE) {
			throw new GLException("keystoneFbo incomplete: status=0x" + Integer.toHexString(status));
		}
	}

	private void deleteKeystoneBuffer(final GL4 gl, final GL4StateTracker state) {
		if (keystoneFbo != 0) {
			singleId[0] = keystoneFbo;
			gl.glDeleteFramebuffers(1, singleId, 0);
			if (state != null) {
				state.onFramebufferDeleted(keystoneFbo);
			}
			keystoneFbo = 0;
		}
		if (keystoneColorTex != 0) {
			singleId[0] = keystoneColorTex;
			gl.glDeleteTextures(1, singleId, 0);
			if (state != null) {
				state.onTextureDeleted(keystoneColorTex);
			}
			keystoneColorTex = 0;
		}
		keystoneW = 0;
		keystoneH = 0;
	}

	private int createDummyTexture(final GL4 gl, final GL4StateTracker state, final byte r, final byte g, final byte b,
			final byte a) {
		gl.glGenTextures(1, singleId, 0);
		final int tex = singleId[0];
		final ByteBuffer px = ByteBuffer.allocateDirect(4).order(ByteOrder.nativeOrder());
		px.put(r).put(g).put(b).put(a).flip();
		state.bindTexture(TEX_UNIT_SCENE, GL.GL_TEXTURE_2D, tex);
		gl.glTexImage2D(GL.GL_TEXTURE_2D, 0, GL.GL_RGBA8, 1, 1, 0, GL.GL_RGBA, GL.GL_UNSIGNED_BYTE, px);
		gl.glTexParameteri(GL.GL_TEXTURE_2D, GL.GL_TEXTURE_MIN_FILTER, GL.GL_NEAREST);
		gl.glTexParameteri(GL.GL_TEXTURE_2D, GL.GL_TEXTURE_MAG_FILTER, GL.GL_NEAREST);
		gl.glTexParameteri(GL.GL_TEXTURE_2D, GL.GL_TEXTURE_WRAP_S, GL.GL_CLAMP_TO_EDGE);
		gl.glTexParameteri(GL.GL_TEXTURE_2D, GL.GL_TEXTURE_WRAP_T, GL.GL_CLAMP_TO_EDGE);
		return tex;
	}

	private void deleteTexture(final GL4 gl, final int tex) {
		if (tex == 0) return;
		if (stateTracker != null) {
			stateTracker.onTextureDeleted(tex);
		}
		singleId[0] = tex;
		gl.glDeleteTextures(1, singleId, 0);
	}
}
