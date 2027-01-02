/*******************************************************************************************************
 *
 * FramebufferPool.java, in gama.ui.display.opengl4, is part of the source code of the GAMA modeling and simulation
 * platform (v.2025-03).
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
import java.util.Random;

import com.jogamp.opengl.GL;
import com.jogamp.opengl.GL2ES2;
import com.jogamp.opengl.GL2ES3;
import com.jogamp.opengl.GL4;
import com.jogamp.opengl.GLException;

/**
 * Lazily allocates, resizes, and disposes persistent OpenGL 4.1 Core framebuffers for the 9-pass render graph.
 *
 * <p>
 * Eliminates all per-frame and per-click FBO allocation. Driver limits ({@code GL_MAX_SAMPLES},
 * {@code GL_MAX_TEXTURE_SIZE}) are queried once in {@link #initialize(GL4)}, and FBO completeness checks execute only
 * on creation or resize. When constructed without a {@link GL4StateTracker}, callers must invoke
 * {@link GL4StateTracker#resetAfterExternalDraw()} after buffer creation or resize.
 * </p>
 */
public final class FramebufferPool {

	/** Number of Dual-Kawase bloom mip levels ({@code w/2}, {@code w/4}, {@code w/8}, {@code w/16}). */
	public static final int BLOOM_LEVELS = 4;

	/** Maximum number of shadow map layers in the shadow {@code GL_TEXTURE_2D_ARRAY}. */
	public static final int MAX_SHADOW_LAYERS = UniformBuffers.MAX_SHADOWS;

	private static final int[] MAIN_DRAW_BUFFERS = { GL.GL_COLOR_ATTACHMENT0, GL2ES3.GL_COLOR_ATTACHMENT1,
			GL2ES3.GL_COLOR_ATTACHMENT2 };
	private static final int[] WBOIT_DRAW_BUFFERS = { GL.GL_COLOR_ATTACHMENT0, GL2ES3.GL_COLOR_ATTACHMENT1 };
	private static final int[] SINGLE_DRAW_BUFFER = { GL.GL_COLOR_ATTACHMENT0 };
	private static final float[] WHITE_BORDER = { 1f, 1f, 1f, 1f };

	private final GL4StateTracker stateTracker;
	private final int[] singleId = new int[1];

	private int maxSamples;
	private int maxTextureSize = 4096;
	private boolean initialized;

	// Main MSAA + Resolved Scene FBOs
	private int mainW;
	private int mainH;
	private int mainSamples;
	private int mainFbo;
	private int mainColorRbo;
	private int mainNormalRbo;
	private int mainHaloMaskRbo;
	private int mainDepthStencilRbo;

	private int resolvedFbo;
	private int resolvedColorTex;
	private int resolvedNormalTex;
	private int resolvedHaloMaskTex;
	private int resolvedDepthTex;

	// WBOIT FBO (shares resolvedDepthTex read-only)
	private int wboitW;
	private int wboitH;
	private int wboitFbo;
	private int wboitAccumTex;
	private int wboitRevealTex;
	private int wboitMainGeneration = -1;
	private int mainGeneration;

	// SSAO half-res FBO pair + 4x4 noise texture
	private int ssaoW;
	private int ssaoH;
	private int ssaoRawFbo;
	private int ssaoRawTex;
	private int ssaoBlurFbo;
	private int ssaoBlurTex;
	private int ssaoNoiseTex;

	// Halo JFA ping-pong FBO pair
	private int haloW;
	private int haloH;
	private final int[] haloFbos = new int[2];
	private final int[] haloTexs = new int[2];

	// Bloom Dual-Kawase mip pyramid
	private int bloomBaseW;
	private int bloomBaseH;
	private final int[] bloomFbos = new int[BLOOM_LEVELS];
	private final int[] bloomTexs = new int[BLOOM_LEVELS];
	private final int[] bloomWidths = new int[BLOOM_LEVELS];
	private final int[] bloomHeights = new int[BLOOM_LEVELS];

	// Shadow map array FBO
	private int shadowRes;
	private int shadowFbo;
	private int shadowTex;

	// Persistent Picking FBO
	private int pickingW;
	private int pickingH;
	private int pickingFbo;
	private int pickingTex;
	private int pickingDepthRbo;

	// Snapshot offscreen FBO
	private int snapshotW;
	private int snapshotH;
	private int snapshotFbo;
	private int snapshotColorTex;
	private int snapshotDepthRbo;

	/**
	 * Creates a framebuffer pool without a bound {@link GL4StateTracker}. Callers using a tracker must call
	 * {@link GL4StateTracker#resetAfterExternalDraw()} after allocation or resize calls.
	 */
	public FramebufferPool() {
		this(null);
	}

	/**
	 * Creates a framebuffer pool that routes temporary FBO and texture binds through {@code stateTracker}.
	 *
	 * @param stateTracker
	 *            optional per-context GL state tracker
	 */
	public FramebufferPool(final GL4StateTracker stateTracker) {
		this.stateTracker = stateTracker;
	}

	/**
	 * Queries immutable OpenGL 4.1 Core capability caps once for this context.
	 *
	 * @param gl
	 *            current GL4 context
	 */
	public void initialize(final GL4 gl) {
		if (initialized) return;
		gl.glGetIntegerv(GL2ES3.GL_MAX_SAMPLES, singleId, 0);
		maxSamples = Math.max(0, singleId[0]);

		gl.glGetIntegerv(GL.GL_MAX_TEXTURE_SIZE, singleId, 0);
		maxTextureSize = singleId[0] > 0 ? singleId[0] : 4096;

		initialized = true;
	}

	/**
	 * Ensures the main scene FBO and non-MSAA resolved textures match {@code (physW, physH, antialias)}.
	 *
	 * <p>
	 * When {@code samples == 0}, the main FBO attaches the resolved textures directly so
	 * {@link #resolveMainToTextures(GL4, GL4StateTracker)} becomes a zero-copy no-op.
	 * </p>
	 */
	public void ensureMainBuffers(final GL4 gl, final int physW, final int physH, final boolean antialias) {
		if (!initialized) {
			initialize(gl);
		}
		final int w = Math.clamp(physW, 1, maxTextureSize);
		final int h = Math.clamp(physH, 1, maxTextureSize);
		final int samples = antialias ? Math.min(4, maxSamples) : 0;

		if (mainFbo != 0 && w == mainW && h == mainH && samples == mainSamples) return;

		deleteMainBuffers(gl);
		// Tear down WBOIT whenever main depth storage is replaced so reused GL texture IDs never stay stale.
		deleteWboitBuffers(gl);
		mainGeneration++;

		mainW = w;
		mainH = h;
		mainSamples = samples;

		// Allocate resolved non-MSAA scene textures. Both mainDepthStencilRbo and resolvedDepthTex use
		// GL_DEPTH24_STENCIL8 so glBlitFramebuffer matches formats cleanly on macOS OpenGL 4.1 Core.
		resolvedColorTex = createTexture2D(gl, GL2ES3.GL_RGBA16F, w, h, GL.GL_RGBA, GL.GL_HALF_FLOAT, GL.GL_LINEAR,
				GL.GL_CLAMP_TO_EDGE);
		resolvedNormalTex = createTexture2D(gl, GL2ES3.GL_RGB10_A2, w, h, GL.GL_RGBA, GL.GL_UNSIGNED_BYTE,
				GL.GL_NEAREST, GL.GL_CLAMP_TO_EDGE);
		resolvedHaloMaskTex = createTexture2D(gl, GL.GL_RGBA8, w, h, GL.GL_RGBA, GL.GL_UNSIGNED_BYTE, GL.GL_LINEAR,
				GL.GL_CLAMP_TO_EDGE);
		resolvedDepthTex = createDepthStencilTexture2D(gl, w, h);

		resolvedFbo = genFramebuffer(gl);
		bindFramebuffer(gl, GL.GL_FRAMEBUFFER, resolvedFbo);
		gl.glFramebufferTexture2D(GL.GL_FRAMEBUFFER, GL.GL_COLOR_ATTACHMENT0, GL.GL_TEXTURE_2D, resolvedColorTex, 0);
		gl.glFramebufferTexture2D(GL.GL_FRAMEBUFFER, GL2ES3.GL_COLOR_ATTACHMENT1, GL.GL_TEXTURE_2D, resolvedNormalTex,
				0);
		gl.glFramebufferTexture2D(GL.GL_FRAMEBUFFER, GL2ES3.GL_COLOR_ATTACHMENT2, GL.GL_TEXTURE_2D, resolvedHaloMaskTex,
				0);
		gl.glFramebufferTexture2D(GL.GL_FRAMEBUFFER, GL2ES3.GL_DEPTH_STENCIL_ATTACHMENT, GL.GL_TEXTURE_2D,
				resolvedDepthTex, 0);
		gl.glDrawBuffers(MAIN_DRAW_BUFFERS.length, MAIN_DRAW_BUFFERS, 0);
		checkComplete(gl, "resolvedSceneFbo");

		if (samples == 0) {
			mainFbo = resolvedFbo;
		} else {
			mainColorRbo = createMsaaRenderbuffer(gl, GL2ES3.GL_RGBA16F, w, h, samples);
			mainNormalRbo = createMsaaRenderbuffer(gl, GL2ES3.GL_RGB10_A2, w, h, samples);
			mainHaloMaskRbo = createMsaaRenderbuffer(gl, GL.GL_RGBA8, w, h, samples);
			mainDepthStencilRbo = createMsaaRenderbuffer(gl, GL.GL_DEPTH24_STENCIL8, w, h, samples);

			mainFbo = genFramebuffer(gl);
			bindFramebuffer(gl, GL.GL_FRAMEBUFFER, mainFbo);
			gl.glFramebufferRenderbuffer(GL.GL_FRAMEBUFFER, GL.GL_COLOR_ATTACHMENT0, GL.GL_RENDERBUFFER, mainColorRbo);
			gl.glFramebufferRenderbuffer(GL.GL_FRAMEBUFFER, GL2ES3.GL_COLOR_ATTACHMENT1, GL.GL_RENDERBUFFER,
					mainNormalRbo);
			gl.glFramebufferRenderbuffer(GL.GL_FRAMEBUFFER, GL2ES3.GL_COLOR_ATTACHMENT2, GL.GL_RENDERBUFFER,
					mainHaloMaskRbo);
			gl.glFramebufferRenderbuffer(GL.GL_FRAMEBUFFER, GL2ES3.GL_DEPTH_STENCIL_ATTACHMENT, GL.GL_RENDERBUFFER,
					mainDepthStencilRbo);
			gl.glDrawBuffers(MAIN_DRAW_BUFFERS.length, MAIN_DRAW_BUFFERS, 0);
			checkComplete(gl, "mainMsaaFbo");
		}
		bindFramebuffer(gl, GL.GL_FRAMEBUFFER, 0);
	}

	/**
	 * Resolves the multisampled main FBO attachments into the non-MSAA textures. No-op when MSAA is disabled.
	 */
	public void resolveMainToTextures(final GL4 gl, final GL4StateTracker state) {
		if (mainSamples == 0 || mainFbo == 0 || resolvedFbo == 0 || mainFbo == resolvedFbo) return;

		final GL4StateTracker tracker = state != null ? state : stateTracker;
		if (tracker != null && tracker.getGL() == gl) {
			tracker.disableScissor();
			tracker.bindFramebuffer(GL2ES3.GL_READ_FRAMEBUFFER, mainFbo);
			tracker.bindFramebuffer(GL2ES3.GL_DRAW_FRAMEBUFFER, resolvedFbo);
		} else {
			gl.glDisable(GL.GL_SCISSOR_TEST);
			gl.glBindFramebuffer(GL2ES3.GL_READ_FRAMEBUFFER, mainFbo);
			gl.glBindFramebuffer(GL2ES3.GL_DRAW_FRAMEBUFFER, resolvedFbo);
		}

		// glBlitFramebuffer copies only the single selected GL_READ_BUFFER -> GL_DRAW_BUFFER pair per call.
		for (int i = 0; i < MAIN_DRAW_BUFFERS.length; i++) {
			final int attachment = MAIN_DRAW_BUFFERS[i];
			gl.glReadBuffer(attachment);
			gl.glDrawBuffer(attachment);
			gl.glBlitFramebuffer(0, 0, mainW, mainH, 0, 0, mainW, mainH, GL.GL_COLOR_BUFFER_BIT, GL.GL_NEAREST);
		}
		gl.glBlitFramebuffer(0, 0, mainW, mainH, 0, 0, mainW, mainH, GL.GL_DEPTH_BUFFER_BIT, GL.GL_NEAREST);

		gl.glReadBuffer(GL.GL_COLOR_ATTACHMENT0);
		gl.glDrawBuffers(MAIN_DRAW_BUFFERS.length, MAIN_DRAW_BUFFERS, 0);
	}

	/**
	 * Ensures the lazy WBOIT accumulation/revealage FBO matches the main framebuffer dimensions and shares its depth
	 * texture.
	 */
	public void ensureWboitBuffers(final GL4 gl) {
		requireMainSize();
		if (wboitFbo != 0 && wboitW == mainW && wboitH == mainH && wboitMainGeneration == mainGeneration) return;

		deleteWboitBuffers(gl);

		wboitW = mainW;
		wboitH = mainH;
		wboitMainGeneration = mainGeneration;

		wboitAccumTex = createTexture2D(gl, GL2ES3.GL_RGBA16F, wboitW, wboitH, GL.GL_RGBA, GL.GL_HALF_FLOAT,
				GL.GL_LINEAR, GL.GL_CLAMP_TO_EDGE);
		wboitRevealTex = createTexture2D(gl, GL2ES3.GL_R8, wboitW, wboitH, GL2ES2.GL_RED, GL.GL_UNSIGNED_BYTE,
				GL.GL_LINEAR, GL.GL_CLAMP_TO_EDGE);

		wboitFbo = genFramebuffer(gl);
		bindFramebuffer(gl, GL.GL_FRAMEBUFFER, wboitFbo);
		gl.glFramebufferTexture2D(GL.GL_FRAMEBUFFER, GL.GL_COLOR_ATTACHMENT0, GL.GL_TEXTURE_2D, wboitAccumTex, 0);
		gl.glFramebufferTexture2D(GL.GL_FRAMEBUFFER, GL2ES3.GL_COLOR_ATTACHMENT1, GL.GL_TEXTURE_2D, wboitRevealTex, 0);
		gl.glFramebufferTexture2D(GL.GL_FRAMEBUFFER, GL2ES3.GL_DEPTH_STENCIL_ATTACHMENT, GL.GL_TEXTURE_2D,
				resolvedDepthTex, 0);
		gl.glDrawBuffers(WBOIT_DRAW_BUFFERS.length, WBOIT_DRAW_BUFFERS, 0);
		checkComplete(gl, "wboitFbo");
		bindFramebuffer(gl, GL.GL_FRAMEBUFFER, 0);
	}

	/**
	 * Ensures the lazy half-resolution SSAO raw/blur FBO pair and 4×4 rotation noise texture exist.
	 */
	public void ensureSsaoBuffers(final GL4 gl) {
		requireMainSize();
		final int w = Math.max(1, mainW / 2);
		final int h = Math.max(1, mainH / 2);

		if (ssaoNoiseTex == 0) {
			ssaoNoiseTex = createSsaoNoiseTexture(gl);
		}
		if (ssaoRawFbo != 0 && ssaoW == w && ssaoH == h) return;

		deleteSsaoTargets(gl);

		ssaoW = w;
		ssaoH = h;
		ssaoRawTex = createTexture2D(gl, GL2ES3.GL_R8, w, h, GL2ES2.GL_RED, GL.GL_UNSIGNED_BYTE, GL.GL_LINEAR,
				GL.GL_CLAMP_TO_EDGE);
		ssaoBlurTex = createTexture2D(gl, GL2ES3.GL_R8, w, h, GL2ES2.GL_RED, GL.GL_UNSIGNED_BYTE, GL.GL_LINEAR,
				GL.GL_CLAMP_TO_EDGE);

		ssaoRawFbo = genFramebuffer(gl);
		bindFramebuffer(gl, GL.GL_FRAMEBUFFER, ssaoRawFbo);
		gl.glFramebufferTexture2D(GL.GL_FRAMEBUFFER, GL.GL_COLOR_ATTACHMENT0, GL.GL_TEXTURE_2D, ssaoRawTex, 0);
		gl.glDrawBuffers(1, SINGLE_DRAW_BUFFER, 0);
		checkComplete(gl, "ssaoRawFbo");

		ssaoBlurFbo = genFramebuffer(gl);
		bindFramebuffer(gl, GL.GL_FRAMEBUFFER, ssaoBlurFbo);
		gl.glFramebufferTexture2D(GL.GL_FRAMEBUFFER, GL.GL_COLOR_ATTACHMENT0, GL.GL_TEXTURE_2D, ssaoBlurTex, 0);
		gl.glDrawBuffers(1, SINGLE_DRAW_BUFFER, 0);
		checkComplete(gl, "ssaoBlurFbo");

		bindFramebuffer(gl, GL.GL_FRAMEBUFFER, 0);
	}

	/**
	 * Ensures the lazy Jump Flood Algorithm (JFA) ping-pong FBO pair matches the main framebuffer dimensions.
	 */
	public void ensureHaloBuffers(final GL4 gl) {
		requireMainSize();
		if (haloFbos[0] != 0 && haloW == mainW && haloH == mainH) return;

		deleteHaloBuffers(gl);

		haloW = mainW;
		haloH = mainH;
		for (int i = 0; i < 2; i++) {
			// JFA stores exact seed UVs in RGBA32F so HiDPI/4K viewports (>2048 px) never quantize onto neighbor texels.
			haloTexs[i] = createTexture2D(gl, GL2ES3.GL_RGBA32F, haloW, haloH, GL.GL_RGBA, GL.GL_FLOAT,
					GL.GL_NEAREST, GL.GL_CLAMP_TO_EDGE);
			haloFbos[i] = genFramebuffer(gl);
			bindFramebuffer(gl, GL.GL_FRAMEBUFFER, haloFbos[i]);
			gl.glFramebufferTexture2D(GL.GL_FRAMEBUFFER, GL.GL_COLOR_ATTACHMENT0, GL.GL_TEXTURE_2D, haloTexs[i], 0);
			gl.glDrawBuffers(1, SINGLE_DRAW_BUFFER, 0);
			checkComplete(gl, "haloFbo[" + i + "]");
		}
		bindFramebuffer(gl, GL.GL_FRAMEBUFFER, 0);
	}

	/**
	 * Ensures the lazy 4-level Dual-Kawase bloom mip pyramid ({@code w/2..w/16}) matches the main dimensions.
	 */
	public void ensureBloomBuffers(final GL4 gl) {
		requireMainSize();
		if (bloomFbos[0] != 0 && bloomBaseW == mainW && bloomBaseH == mainH) return;

		deleteBloomBuffers(gl);

		bloomBaseW = mainW;
		bloomBaseH = mainH;
		int levelW = mainW;
		int levelH = mainH;
		for (int i = 0; i < BLOOM_LEVELS; i++) {
			levelW = Math.max(1, levelW / 2);
			levelH = Math.max(1, levelH / 2);
			bloomWidths[i] = levelW;
			bloomHeights[i] = levelH;
			bloomTexs[i] = createTexture2D(gl, GL2ES3.GL_RGBA16F, levelW, levelH, GL.GL_RGBA, GL.GL_HALF_FLOAT,
					GL.GL_LINEAR, GL.GL_CLAMP_TO_EDGE);
			bloomFbos[i] = genFramebuffer(gl);
			bindFramebuffer(gl, GL.GL_FRAMEBUFFER, bloomFbos[i]);
			gl.glFramebufferTexture2D(GL.GL_FRAMEBUFFER, GL.GL_COLOR_ATTACHMENT0, GL.GL_TEXTURE_2D, bloomTexs[i], 0);
			gl.glDrawBuffers(1, SINGLE_DRAW_BUFFER, 0);
			checkComplete(gl, "bloomFbo[" + i + "]");
		}
		bindFramebuffer(gl, GL.GL_FRAMEBUFFER, 0);
	}

	/** Clamps a requested shadow-map resolution to the range supported by this GL context. */
	public int clampShadowResolution(final int resolution) {
		return Math.clamp(resolution, 256, Math.min(4096, maxTextureSize));
	}

	/**
	 * Ensures the lazy hardware-PCF shadow {@code GL_TEXTURE_2D_ARRAY} FBO matches {@code resolution}.
	 */
	public void ensureShadowBuffers(final GL4 gl, final int resolution) {
		if (!initialized) {
			initialize(gl);
		}
		final int res = clampShadowResolution(resolution);
		if (shadowFbo != 0 && shadowRes == res) return;

		deleteShadowBuffers(gl);

		shadowRes = res;
		gl.glGenTextures(1, singleId, 0);
		shadowTex = singleId[0];
		bindTexture(gl, GL2ES3.GL_TEXTURE_2D_ARRAY, shadowTex);
		gl.glTexImage3D(GL2ES3.GL_TEXTURE_2D_ARRAY, 0, GL.GL_DEPTH_COMPONENT24, res, res, MAX_SHADOW_LAYERS, 0,
				GL2ES2.GL_DEPTH_COMPONENT, GL.GL_UNSIGNED_INT, null);
		gl.glTexParameteri(GL2ES3.GL_TEXTURE_2D_ARRAY, GL.GL_TEXTURE_MIN_FILTER, GL.GL_LINEAR);
		gl.glTexParameteri(GL2ES3.GL_TEXTURE_2D_ARRAY, GL.GL_TEXTURE_MAG_FILTER, GL.GL_LINEAR);
		gl.glTexParameteri(GL2ES3.GL_TEXTURE_2D_ARRAY, GL.GL_TEXTURE_WRAP_S, GL2ES2.GL_CLAMP_TO_BORDER);
		gl.glTexParameteri(GL2ES3.GL_TEXTURE_2D_ARRAY, GL.GL_TEXTURE_WRAP_T, GL2ES2.GL_CLAMP_TO_BORDER);
		gl.glTexParameterfv(GL2ES3.GL_TEXTURE_2D_ARRAY, GL2ES2.GL_TEXTURE_BORDER_COLOR, WHITE_BORDER, 0);
		gl.glTexParameteri(GL2ES3.GL_TEXTURE_2D_ARRAY, GL2ES2.GL_TEXTURE_COMPARE_MODE,
				GL2ES2.GL_COMPARE_REF_TO_TEXTURE);
		gl.glTexParameteri(GL2ES3.GL_TEXTURE_2D_ARRAY, GL2ES2.GL_TEXTURE_COMPARE_FUNC, GL.GL_LEQUAL);
		// Unbind unit 0 GL_TEXTURE_2D_ARRAY so shadowTex is never left bound while attached to shadowFbo.
		bindTexture(gl, GL2ES3.GL_TEXTURE_2D_ARRAY, 0);

		shadowFbo = genFramebuffer(gl);
		bindFramebuffer(gl, GL.GL_FRAMEBUFFER, shadowFbo);
		gl.glFramebufferTextureLayer(GL.GL_FRAMEBUFFER, GL.GL_DEPTH_ATTACHMENT, shadowTex, 0, 0);
		gl.glDrawBuffer(GL.GL_NONE);
		gl.glReadBuffer(GL.GL_NONE);
		checkComplete(gl, "shadowFbo");
		bindFramebuffer(gl, GL.GL_FRAMEBUFFER, 0);
	}

	/**
	 * Attaches one shadow array layer as the depth target on the currently bound shadow FBO.
	 */
	public void attachShadowLayer(final GL4 gl, final int layer) {
		gl.glFramebufferTextureLayer(GL.GL_FRAMEBUFFER, GL.GL_DEPTH_ATTACHMENT, shadowTex, 0, layer);
	}

	/**
	 * Ensures the persistent {@code GL_R32UI} picking FBO matches the main framebuffer dimensions.
	 */
	public void ensurePickingBuffers(final GL4 gl) {
		requireMainSize();
		if (pickingFbo != 0 && pickingW == mainW && pickingH == mainH) return;

		deletePickingBuffers(gl);

		pickingW = mainW;
		pickingH = mainH;
		pickingTex = createTexture2D(gl, GL2ES3.GL_R32UI, pickingW, pickingH, GL2ES3.GL_RED_INTEGER, GL.GL_UNSIGNED_INT,
				GL.GL_NEAREST, GL.GL_CLAMP_TO_EDGE);

		gl.glGenRenderbuffers(1, singleId, 0);
		pickingDepthRbo = singleId[0];
		gl.glBindRenderbuffer(GL.GL_RENDERBUFFER, pickingDepthRbo);
		gl.glRenderbufferStorage(GL.GL_RENDERBUFFER, GL.GL_DEPTH_COMPONENT24, pickingW, pickingH);

		pickingFbo = genFramebuffer(gl);
		bindFramebuffer(gl, GL.GL_FRAMEBUFFER, pickingFbo);
		gl.glFramebufferTexture2D(GL.GL_FRAMEBUFFER, GL.GL_COLOR_ATTACHMENT0, GL.GL_TEXTURE_2D, pickingTex, 0);
		gl.glFramebufferRenderbuffer(GL.GL_FRAMEBUFFER, GL.GL_DEPTH_ATTACHMENT, GL.GL_RENDERBUFFER, pickingDepthRbo);
		gl.glDrawBuffers(1, SINGLE_DRAW_BUFFER, 0);
		checkComplete(gl, "pickingFbo");
		bindFramebuffer(gl, GL.GL_FRAMEBUFFER, 0);
	}

	/**
	 * Ensures the offscreen snapshot FBO matches the requested capture dimensions.
	 */
	public void ensureSnapshotBuffers(final GL4 gl, final int width, final int height) {
		if (!initialized) {
			initialize(gl);
		}
		final int w = Math.clamp(width, 1, maxTextureSize);
		final int h = Math.clamp(height, 1, maxTextureSize);
		if (snapshotFbo != 0 && snapshotW == w && snapshotH == h) return;

		deleteSnapshotBuffers(gl);

		snapshotW = w;
		snapshotH = h;
		snapshotColorTex = createTexture2D(gl, GL.GL_RGBA8, w, h, GL.GL_RGBA, GL.GL_UNSIGNED_BYTE, GL.GL_LINEAR,
				GL.GL_CLAMP_TO_EDGE);

		gl.glGenRenderbuffers(1, singleId, 0);
		snapshotDepthRbo = singleId[0];
		gl.glBindRenderbuffer(GL.GL_RENDERBUFFER, snapshotDepthRbo);
		gl.glRenderbufferStorage(GL.GL_RENDERBUFFER, GL.GL_DEPTH24_STENCIL8, w, h);

		snapshotFbo = genFramebuffer(gl);
		bindFramebuffer(gl, GL.GL_FRAMEBUFFER, snapshotFbo);
		gl.glFramebufferTexture2D(GL.GL_FRAMEBUFFER, GL.GL_COLOR_ATTACHMENT0, GL.GL_TEXTURE_2D, snapshotColorTex, 0);
		gl.glFramebufferRenderbuffer(GL.GL_FRAMEBUFFER, GL2ES3.GL_DEPTH_STENCIL_ATTACHMENT, GL.GL_RENDERBUFFER,
				snapshotDepthRbo);
		gl.glDrawBuffers(1, SINGLE_DRAW_BUFFER, 0);
		checkComplete(gl, "snapshotFbo");
		bindFramebuffer(gl, GL.GL_FRAMEBUFFER, 0);
	}

	/** Deletes every framebuffer, texture, and renderbuffer owned by this pool. */
	public void dispose(final GL4 gl) {
		if (gl != null) {
			deleteMainBuffers(gl);
			deleteWboitBuffers(gl);
			deleteSsaoTargets(gl);
			deleteTexture(gl, ssaoNoiseTex);
			deleteHaloBuffers(gl);
			deleteBloomBuffers(gl);
			deleteShadowBuffers(gl);
			deletePickingBuffers(gl);
			deleteSnapshotBuffers(gl);
		}
		ssaoNoiseTex = 0;
		maxSamples = 0;
		initialized = false;
	}

	// -------------------------------------------------------------------------
	// Handle & dimension getters
	// -------------------------------------------------------------------------

	public int getMainWidth() { return mainW; }

	public int getMainHeight() { return mainH; }

	public int getMainSamples() { return mainSamples; }

	public int getMainFbo() { return mainFbo; }

	public int getResolvedFbo() { return resolvedFbo; }

	public int getResolvedColorTex() { return resolvedColorTex; }

	public int getResolvedNormalTex() { return resolvedNormalTex; }

	public int getResolvedHaloMaskTex() { return resolvedHaloMaskTex; }

	public int getResolvedDepthTex() { return resolvedDepthTex; }

	public int getWboitFbo() { return wboitFbo; }

	public int getWboitAccumTex() { return wboitAccumTex; }

	public int getWboitRevealTex() { return wboitRevealTex; }

	public int getSsaoWidth() { return ssaoW; }

	public int getSsaoHeight() { return ssaoH; }

	public int getSsaoRawFbo() { return ssaoRawFbo; }

	public int getSsaoRawTex() { return ssaoRawTex; }

	public int getSsaoBlurFbo() { return ssaoBlurFbo; }

	public int getSsaoBlurTex() { return ssaoBlurTex; }

	public int getSsaoNoiseTex() { return ssaoNoiseTex; }

	public int getHaloFbo(final int index) { return haloFbos[index]; }

	public int getHaloTex(final int index) { return haloTexs[index]; }

	public int getBloomFbo(final int level) { return bloomFbos[level]; }

	public int getBloomTex(final int level) { return bloomTexs[level]; }

	public int getBloomWidth(final int level) { return bloomWidths[level]; }

	public int getBloomHeight(final int level) { return bloomHeights[level]; }

	public int getShadowResolution() { return sharedShadowTex != 0 ? sharedShadowRes : shadowRes; }

	public int getShadowFbo() { return shadowFbo; }

	public int getShadowTex() { return sharedShadowTex != 0 ? sharedShadowTex : shadowTex; }

	private int sharedShadowTex;
	private int sharedShadowRes;

	/**
	 * Shares an already-rendered shadow map texture array from the primary {@link FramebufferPool} so secondary
	 * picture-in-picture views receive full shadows without re-running {@code ShadowPass} or allocating shadow VRAM.
	 */
	public void setSharedShadow(final int shadowArrayTex, final int resolution) {
		this.sharedShadowTex = shadowArrayTex;
		this.sharedShadowRes = resolution;
	}

	public int getPickingFbo() { return pickingFbo; }

	public int getPickingTex() { return pickingTex; }

	public int getSnapshotFbo() { return snapshotFbo; }

	public int getSnapshotColorTex() { return snapshotColorTex; }

	public int getSnapshotWidth() { return snapshotW; }

	public int getSnapshotHeight() { return snapshotH; }

	// -------------------------------------------------------------------------
	// Internal creation & teardown helpers
	// -------------------------------------------------------------------------

	private void requireMainSize() {
		if (mainW <= 0 || mainH <= 0) {
			throw new IllegalStateException("ensureMainBuffers() must be called before dependent FBOs");
		}
	}

	private void bindFramebuffer(final GL4 gl, final int target, final int fbo) {
		if (stateTracker != null && stateTracker.getGL() == gl) {
			stateTracker.bindFramebuffer(target, fbo);
		} else {
			gl.glBindFramebuffer(target, fbo);
		}
	}

	private void bindTexture(final GL4 gl, final int target, final int textureId) {
		if (stateTracker != null && stateTracker.getGL() == gl) {
			stateTracker.bindTexture(0, target, textureId);
		} else {
			gl.glBindTexture(target, textureId);
		}
	}

	private int genFramebuffer(final GL4 gl) {
		gl.glGenFramebuffers(1, singleId, 0);
		return singleId[0];
	}

	private int createTexture2D(final GL4 gl, final int internalFormat, final int width, final int height,
			final int format, final int type, final int filter, final int wrap) {
		gl.glGenTextures(1, singleId, 0);
		final int tex = singleId[0];
		bindTexture(gl, GL.GL_TEXTURE_2D, tex);
		gl.glTexImage2D(GL.GL_TEXTURE_2D, 0, internalFormat, width, height, 0, format, type, null);
		gl.glTexParameteri(GL.GL_TEXTURE_2D, GL.GL_TEXTURE_MIN_FILTER, filter);
		gl.glTexParameteri(GL.GL_TEXTURE_2D, GL.GL_TEXTURE_MAG_FILTER, filter);
		gl.glTexParameteri(GL.GL_TEXTURE_2D, GL.GL_TEXTURE_WRAP_S, wrap);
		gl.glTexParameteri(GL.GL_TEXTURE_2D, GL.GL_TEXTURE_WRAP_T, wrap);
		return tex;
	}

	private int createDepthStencilTexture2D(final GL4 gl, final int width, final int height) {
		gl.glGenTextures(1, singleId, 0);
		final int tex = singleId[0];
		bindTexture(gl, GL.GL_TEXTURE_2D, tex);
		gl.glTexImage2D(GL.GL_TEXTURE_2D, 0, GL.GL_DEPTH24_STENCIL8, width, height, 0, GL.GL_DEPTH_STENCIL,
				GL.GL_UNSIGNED_INT_24_8, null);
		gl.glTexParameteri(GL.GL_TEXTURE_2D, GL.GL_TEXTURE_MIN_FILTER, GL.GL_NEAREST);
		gl.glTexParameteri(GL.GL_TEXTURE_2D, GL.GL_TEXTURE_MAG_FILTER, GL.GL_NEAREST);
		gl.glTexParameteri(GL.GL_TEXTURE_2D, GL.GL_TEXTURE_WRAP_S, GL.GL_CLAMP_TO_EDGE);
		gl.glTexParameteri(GL.GL_TEXTURE_2D, GL.GL_TEXTURE_WRAP_T, GL.GL_CLAMP_TO_EDGE);
		return tex;
	}

	private int createMsaaRenderbuffer(final GL4 gl, final int internalFormat, final int width, final int height,
			final int samples) {
		gl.glGenRenderbuffers(1, singleId, 0);
		final int rbo = singleId[0];
		gl.glBindRenderbuffer(GL.GL_RENDERBUFFER, rbo);
		gl.glRenderbufferStorageMultisample(GL.GL_RENDERBUFFER, samples, internalFormat, width, height);
		return rbo;
	}

	private int createSsaoNoiseTexture(final GL4 gl) {
		final FloatBuffer noise = ByteBuffer.allocateDirect(16 * 2 * Float.BYTES).order(ByteOrder.nativeOrder())
				.asFloatBuffer();
		final Random rng = new Random(0x5A01L);
		for (int i = 0; i < 16; i++) {
			final double angle = rng.nextDouble() * Math.PI * 2.0;
			noise.put((float) Math.cos(angle));
			noise.put((float) Math.sin(angle));
		}
		noise.flip();

		gl.glGenTextures(1, singleId, 0);
		final int tex = singleId[0];
		bindTexture(gl, GL.GL_TEXTURE_2D, tex);
		gl.glTexImage2D(GL.GL_TEXTURE_2D, 0, GL2ES3.GL_RG16F, 4, 4, 0, GL2ES2.GL_RG, GL.GL_FLOAT, noise);
		gl.glTexParameteri(GL.GL_TEXTURE_2D, GL.GL_TEXTURE_MIN_FILTER, GL.GL_NEAREST);
		gl.glTexParameteri(GL.GL_TEXTURE_2D, GL.GL_TEXTURE_MAG_FILTER, GL.GL_NEAREST);
		gl.glTexParameteri(GL.GL_TEXTURE_2D, GL.GL_TEXTURE_WRAP_S, GL.GL_REPEAT);
		gl.glTexParameteri(GL.GL_TEXTURE_2D, GL.GL_TEXTURE_WRAP_T, GL.GL_REPEAT);
		return tex;
	}

	private static void checkComplete(final GL4 gl, final String name) {
		final int status = gl.glCheckFramebufferStatus(GL.GL_FRAMEBUFFER);
		if (status != GL.GL_FRAMEBUFFER_COMPLETE) {
			throw new GLException(
					"Framebuffer '" + name + "' incomplete: status=0x" + Integer.toHexString(status));
		}
	}

	private void deleteMainBuffers(final GL4 gl) {
		if (mainFbo != 0 && mainFbo != resolvedFbo) {
			deleteFramebuffer(gl, mainFbo);
		}
		deleteFramebuffer(gl, resolvedFbo);
		deleteRenderbuffer(gl, mainColorRbo);
		deleteRenderbuffer(gl, mainNormalRbo);
		deleteRenderbuffer(gl, mainHaloMaskRbo);
		deleteRenderbuffer(gl, mainDepthStencilRbo);
		deleteTexture(gl, resolvedColorTex);
		deleteTexture(gl, resolvedNormalTex);
		deleteTexture(gl, resolvedHaloMaskTex);
		deleteTexture(gl, resolvedDepthTex);

		mainFbo = 0;
		resolvedFbo = 0;
		mainColorRbo = 0;
		mainNormalRbo = 0;
		mainHaloMaskRbo = 0;
		mainDepthStencilRbo = 0;
		resolvedColorTex = 0;
		resolvedNormalTex = 0;
		resolvedHaloMaskTex = 0;
		resolvedDepthTex = 0;
		mainW = 0;
		mainH = 0;
		mainSamples = 0;
	}

	private void deleteWboitBuffers(final GL4 gl) {
		deleteFramebuffer(gl, wboitFbo);
		deleteTexture(gl, wboitAccumTex);
		deleteTexture(gl, wboitRevealTex);
		wboitFbo = 0;
		wboitAccumTex = 0;
		wboitRevealTex = 0;
		wboitMainGeneration = -1;
		wboitW = 0;
		wboitH = 0;
	}

	private void deleteSsaoTargets(final GL4 gl) {
		deleteFramebuffer(gl, ssaoRawFbo);
		deleteFramebuffer(gl, ssaoBlurFbo);
		deleteTexture(gl, ssaoRawTex);
		deleteTexture(gl, ssaoBlurTex);
		ssaoRawFbo = 0;
		ssaoBlurFbo = 0;
		ssaoRawTex = 0;
		ssaoBlurTex = 0;
		ssaoW = 0;
		ssaoH = 0;
	}

	private void deleteHaloBuffers(final GL4 gl) {
		for (int i = 0; i < 2; i++) {
			deleteFramebuffer(gl, haloFbos[i]);
			deleteTexture(gl, haloTexs[i]);
			haloFbos[i] = 0;
			haloTexs[i] = 0;
		}
		haloW = 0;
		haloH = 0;
	}

	private void deleteBloomBuffers(final GL4 gl) {
		for (int i = 0; i < BLOOM_LEVELS; i++) {
			deleteFramebuffer(gl, bloomFbos[i]);
			deleteTexture(gl, bloomTexs[i]);
			bloomFbos[i] = 0;
			bloomTexs[i] = 0;
			bloomWidths[i] = 0;
			bloomHeights[i] = 0;
		}
		bloomBaseW = 0;
		bloomBaseH = 0;
	}

	private void deleteShadowBuffers(final GL4 gl) {
		deleteFramebuffer(gl, shadowFbo);
		deleteTexture(gl, shadowTex);
		shadowFbo = 0;
		shadowTex = 0;
		shadowRes = 0;
	}

	private void deletePickingBuffers(final GL4 gl) {
		deleteFramebuffer(gl, pickingFbo);
		deleteTexture(gl, pickingTex);
		deleteRenderbuffer(gl, pickingDepthRbo);
		pickingFbo = 0;
		pickingTex = 0;
		pickingDepthRbo = 0;
		pickingW = 0;
		pickingH = 0;
	}

	private void deleteSnapshotBuffers(final GL4 gl) {
		deleteFramebuffer(gl, snapshotFbo);
		deleteTexture(gl, snapshotColorTex);
		deleteRenderbuffer(gl, snapshotDepthRbo);
		snapshotFbo = 0;
		snapshotColorTex = 0;
		snapshotDepthRbo = 0;
		snapshotW = 0;
		snapshotH = 0;
	}

	private void deleteFramebuffer(final GL4 gl, final int fbo) {
		if (fbo != 0) {
			singleId[0] = fbo;
			gl.glDeleteFramebuffers(1, singleId, 0);
			if (stateTracker != null) {
				stateTracker.onFramebufferDeleted(fbo);
			}
		}
	}

	private void deleteTexture(final GL4 gl, final int tex) {
		if (tex != 0) {
			singleId[0] = tex;
			gl.glDeleteTextures(1, singleId, 0);
			if (stateTracker != null) {
				stateTracker.onTextureDeleted(tex);
			}
		}
	}

	private void deleteRenderbuffer(final GL4 gl, final int rbo) {
		if (rbo != 0) {
			singleId[0] = rbo;
			gl.glDeleteRenderbuffers(1, singleId, 0);
		}
	}
}
