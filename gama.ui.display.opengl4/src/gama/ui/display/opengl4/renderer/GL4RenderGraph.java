/*******************************************************************************************************
 *
 * GL4RenderGraph.java, in gama.ui.display.opengl4, is part of the source code of the GAMA modeling and simulation
 * platform (v.2025-03).
 *
 * (c) 2007-2026 UMI 209 UMMISCO IRD/SU & Partners (IRIT, MIAT, ESPACE-DEV, CTU)
 *
 * Visit https://github.com/gama-platform/gama for license information and contacts.
 *
 ********************************************************************************************************/
package gama.ui.display.opengl4.renderer;

import java.util.HashMap;
import java.util.Iterator;
import java.util.List;
import java.util.Map;

import org.joml.Matrix4f;

import com.jogamp.opengl.GL;
import com.jogamp.opengl.GL2ES3;
import com.jogamp.opengl.GL4;

import gama.ui.display.opengl4.gpu.FramebufferPool;
import gama.ui.display.opengl4.gpu.GL4Diagnostics;
import gama.ui.display.opengl4.gpu.GL4StateTracker;
import gama.ui.display.opengl4.gpu.GPUMemoryArena;
import gama.ui.display.opengl4.gpu.MeshLibrary;
import gama.ui.display.opengl4.gpu.ShaderLibrary;
import gama.ui.display.opengl4.gpu.StreamingRingBuffer;
import gama.ui.display.opengl4.gpu.TextureAtlasManager;
import gama.ui.display.opengl4.gpu.UniformBuffers;
import gama.ui.display.opengl4.protocol.CameraState;
import gama.ui.display.opengl4.protocol.Chart3DViewState;
import gama.ui.display.opengl4.protocol.EffectSettings;
import gama.ui.display.opengl4.protocol.FrameDescriptor;
import gama.ui.display.opengl4.protocol.LayerDescriptor;
import gama.ui.display.opengl4.protocol.PickResult;
import gama.ui.display.opengl4.renderer.passes.FieldPass;
import gama.ui.display.opengl4.renderer.passes.OpaquePass;
import gama.ui.display.opengl4.renderer.passes.TextPass;

/**
 * Orchestrates the 9-pass OpenGL 4.1 Core rendering pipeline with pluggable hooks for Tasks 9–14.
 *
 * <p>
 * Pure GPU layer: zero simulation, agent, layer, JTS, or SWT references and zero {@code glGet*} calls. Until Task 12
 * installs {@link CompositeKeystonePass}, resolved color attachment 0 is blitted straight into default framebuffer 0.
 * </p>
 */
public final class GL4RenderGraph {

	/** Reusable per-frame rendering context passed to every stage of the render graph. */
	public static final class RenderContext {
		private GL4 gl;
		private GL4StateTracker state;
		private GL4Diagnostics diagnostics;
		private GPUMemoryArena arena;
		private StreamingRingBuffer ring;
		private UniformBuffers uniformBuffers;
		private ShaderLibrary shaders;
		private MeshLibrary meshes;
		private TextureAtlasManager textures;
		private FramebufferPool framebuffers;
		private GL4SceneStore scene;
		private FrameDescriptor frame;
		private CameraState camera;
		private Matrix4f view;
		private Matrix4f projection;
		private Matrix4f viewProj;
		private Matrix4f invViewProj;
		private int physW;
		private int physH;
		private int logicalW;
		private int logicalH;
		private float dpiScale;
		private float timeSeconds;
		private float effectiveZNear = 0.1f;

		// Optional post-processing textures wired by Task 14 passes for CompositeKeystonePass.
		private int ssaoTex;
		private int wboitAccumTex;
		private int wboitRevealTex;
		private int haloTex;
		private int bloomTex;

		// Active keystone state forwarded to OverlayPass, CompositeKeystonePass, and SnapshotPass.
		private float[] keystoneCorners8 = IDENTITY_KEYSTONE;
		private boolean keystoneShowHelper;
		private int keystoneSelectedCorner = -1;
		private int keystoneHoveredCorner = -1;
		private final Map<Integer, Integer> pipTextures = new HashMap<>();
		private Map<Integer, Chart3DViewState> chart3DViews;

		/** Updates all context fields in place to avoid per-frame allocations. */
		public void set(final GL4 gl, final GL4StateTracker state, final GL4Diagnostics diagnostics,
				final GPUMemoryArena arena, final StreamingRingBuffer ring, final UniformBuffers uniformBuffers,
				final ShaderLibrary shaders, final MeshLibrary meshes, final TextureAtlasManager textures,
				final FramebufferPool framebuffers, final GL4SceneStore scene, final FrameDescriptor frame,
				final CameraState camera, final Matrix4f view, final Matrix4f projection, final Matrix4f viewProj,
				final Matrix4f invViewProj, final int physW, final int physH, final int logicalW, final int logicalH,
				final float dpiScale, final float timeSeconds) {
			this.gl = gl;
			this.state = state;
			this.diagnostics = diagnostics;
			this.arena = arena;
			this.ring = ring;
			this.uniformBuffers = uniformBuffers;
			this.shaders = shaders;
			this.meshes = meshes;
			this.textures = textures;
			this.framebuffers = framebuffers;
			this.scene = scene;
			this.frame = frame;
			this.camera = camera;
			this.view = view;
			this.projection = projection;
			this.viewProj = viewProj;
			this.invViewProj = invViewProj;
			this.physW = physW;
			this.physH = physH;
			this.logicalW = logicalW;
			this.logicalH = logicalH;
			this.dpiScale = dpiScale;
			this.timeSeconds = timeSeconds;
			this.effectiveZNear = camera != null && camera.zNear() > 0f ? camera.zNear() : 0.1f;
			this.ssaoTex = 0;
			this.wboitAccumTex = 0;
			this.wboitRevealTex = 0;
			this.haloTex = 0;
			this.bloomTex = 0;
			this.keystoneCorners8 = IDENTITY_KEYSTONE;
			this.keystoneShowHelper = false;
			this.keystoneSelectedCorner = -1;
			this.keystoneHoveredCorner = -1;
			this.pipTextures.clear();
		}

		public GL4 gl() { return gl; }

		public GL4StateTracker state() { return state; }

		public GL4Diagnostics diagnostics() { return diagnostics; }

		public GPUMemoryArena arena() { return arena; }

		public StreamingRingBuffer ring() { return ring; }

		public UniformBuffers uniformBuffers() { return uniformBuffers; }

		public ShaderLibrary shaders() { return shaders; }

		public MeshLibrary meshes() { return meshes; }

		public TextureAtlasManager textures() { return textures; }

		public FramebufferPool framebuffers() { return framebuffers; }

		public GL4SceneStore scene() { return scene; }

		public FrameDescriptor frame() { return frame; }

		public CameraState camera() { return camera; }

		public Matrix4f view() { return view; }

		public Matrix4f projection() { return projection; }

		public Matrix4f viewProj() { return viewProj; }

		public Matrix4f invViewProj() { return invViewProj; }

		public int physW() { return physW; }

		public int physH() { return physH; }

		public int logicalW() { return logicalW; }

		public int logicalH() { return logicalH; }

		public float dpiScale() { return dpiScale; }

		public float timeSeconds() { return timeSeconds; }

		public float effectiveZNear() { return effectiveZNear; }

		public void setEffectiveZNear(final float effectiveZNear) { this.effectiveZNear = effectiveZNear; }

		public int ssaoTex() { return ssaoTex; }

		public void setSsaoTex(final int ssaoTex) { this.ssaoTex = ssaoTex; }

		public int wboitAccumTex() { return wboitAccumTex; }

		public void setWboitAccumTex(final int wboitAccumTex) { this.wboitAccumTex = wboitAccumTex; }

		public int wboitRevealTex() { return wboitRevealTex; }

		public void setWboitRevealTex(final int wboitRevealTex) { this.wboitRevealTex = wboitRevealTex; }

		public int haloTex() { return haloTex; }

		public void setHaloTex(final int haloTex) { this.haloTex = haloTex; }

		public int bloomTex() { return bloomTex; }

		public void setBloomTex(final int bloomTex) { this.bloomTex = bloomTex; }

		public float[] keystoneCorners8() { return keystoneCorners8; }

		public boolean keystoneShowHelper() { return keystoneShowHelper; }

		public int keystoneSelectedCorner() { return keystoneSelectedCorner; }

		public int keystoneHoveredCorner() { return keystoneHoveredCorner; }

		public void setKeystoneState(final float[] corners8, final boolean showHelper, final int selectedCorner,
				final int hoveredCorner) {
			this.keystoneCorners8 = corners8 != null && corners8.length >= 8 ? corners8 : IDENTITY_KEYSTONE;
			this.keystoneShowHelper = showHelper;
			this.keystoneSelectedCorner = selectedCorner;
			this.keystoneHoveredCorner = hoveredCorner;
		}

		public void putPipTexture(final int layerId, final int textureId) {
			if (textureId != 0) {
				pipTextures.put(layerId, textureId);
			}
		}

		public int getPipTexture(final int layerId) {
			final Integer tex = pipTextures.get(layerId);
			return tex != null ? tex.intValue() : 0;
		}

		public void setChart3DViews(final Map<Integer, Chart3DViewState> views) {
			this.chart3DViews = views;
		}

		public Chart3DViewState getChart3DView(final int layerId, final boolean isPie) {
			final Chart3DViewState vs = chart3DViews != null ? chart3DViews.get(layerId) : null;
			return vs != null ? vs : Chart3DViewState.defaultFor(layerId, isPie);
		}
	}

	/** Single-phase render-graph hook (SSAO, WBOIT, Halo/Bloom, Overlay, Composite/Keystone). */
	@FunctionalInterface
	public interface ScenePass {
		void render(RenderContext ctx);

		default void dispose(final GL4 gl) {}
	}

	/** Two-phase render-graph hook splitting opaque and transparent draws (Polyline, SDF2D, Field, Text). */
	@FunctionalInterface
	public interface LayeredPass {
		void render(RenderContext ctx, boolean transparentPass);

		/** Renders a single world layer in strict map-order (painter's order) mode. */
		default void renderLayer(final RenderContext ctx, final GPULayer layer) {}

		default void dispose(final GL4 gl) {}
	}

	/** Shadow-map pass hook (Task 13) writing light view-projection matrices and returning valid shadow count. */
	@FunctionalInterface
	public interface ShadowPass {
		int render(RenderContext ctx, Matrix4f[] outShadowMatrices);

		default void dispose(final GL4 gl) {}
	}

	/** Picking pass hook (Task 12). */
	@FunctionalInterface
	public interface PickingPass {
		PickResult pick(RenderContext ctx, int physX, int physY);

		default void dispose(final GL4 gl) {}
	}

	/** Snapshot pass hook (Task 12). */
	@FunctionalInterface
	public interface SnapshotPass {
		int[] capture(RenderContext ctx, int width, int height);

		default void dispose(final GL4 gl) {}
	}

	private static final double MAX_DEPTH_RANGE_RATIO = 1e5;
	private static final int[] MAIN_DRAW_BUFFERS = { GL.GL_COLOR_ATTACHMENT0, GL2ES3.GL_COLOR_ATTACHMENT1,
			GL2ES3.GL_COLOR_ATTACHMENT2 };
	private static final float[] NORMAL_CLEAR = { 0.5f, 0.5f, 1.0f, 1.0f };
	private static final float[] HALO_CLEAR = { 0f, 0f, 0f, 0f };
	private static final float[] DEPTH_CLEAR = { 1.0f };
	// Matches GamaCoordinateSequenceFactory.getKeystoneIdentity(): 0=BL, 1=TL, 2=TR, 3=BR.
	private static final float[] IDENTITY_KEYSTONE = { 0f, 0f, 0f, 1f, 1f, 1f, 1f, 0f };
	private static final PickResult NO_HIT = new PickResult(PickResult.LAYER_NONE, PickResult.PICK_NONE, 0f, 0f, 0f,
			false);

	private final OpaquePass opaquePass = new OpaquePass();
	private final float[] bgClear = new float[4];
	private final Matrix4f[] shadowMatrices = new Matrix4f[UniformBuffers.MAX_SHADOWS];

	// Lazy picture-in-picture (overlay camera:) framebuffer pools keyed by overlay layerId.
	private final Map<Integer, FramebufferPool> pipPools = new HashMap<>();
	private final RenderContext pipContext = new RenderContext();
	private final Matrix4f pipView = new Matrix4f();
	private final Matrix4f pipProj = new Matrix4f();
	private final Matrix4f pipViewProj = new Matrix4f();
	private final Matrix4f pipInvViewProj = new Matrix4f();

	private ShadowPass shadowPass;
	private LayeredPass polylinePass;
	private LayeredPass sdf2DPass;
	private LayeredPass fieldPass;
	private ScenePass ssaoPass;
	private ScenePass wboitPass;
	private LayeredPass textPass;
	private ScenePass haloBloomPass;
	private ScenePass overlayPass;
	private ScenePass compositeKeystonePass;
	private PickingPass pickingPass;
	private SnapshotPass snapshotPass;

	// Cached interactive keystone state forwarded to CompositeKeystonePass (Task 12).
	private final float[] keystoneCorners8 = IDENTITY_KEYSTONE.clone();
	private boolean hasCommandKeystone;
	private boolean showKeystoneHelper;
	private int keystoneSelectedCorner = -1;
	private int keystoneHoveredCorner = -1;

	public GL4RenderGraph() {
		for (int i = 0; i < shadowMatrices.length; i++) {
			shadowMatrices[i] = new Matrix4f();
		}
	}

	/** Initializes built-in passes owned by the render graph. */
	public void initialize(final GL4 gl, final ShaderLibrary shaders, final GL4StateTracker state) {
		opaquePass.initialize(gl, shaders, state);
	}

	/** Executes one complete frame through all registered passes and presents into default framebuffer 0. */
	public void renderFrame(final RenderContext ctx) {
		final GL4 gl = ctx.gl();
		final GL4StateTracker state = ctx.state();
		final FramebufferPool fbos = ctx.framebuffers();
		final FrameDescriptor frame = ctx.frame();
		if (frame == null) return;

		final EffectSettings effects = frame.effects() != null ? frame.effects() : EffectSettings.DEFAULT;
		fbos.ensureMainBuffers(gl, ctx.physW(), ctx.physH(), frame.antialias());
		final int mainW = fbos.getMainWidth();
		final int mainH = fbos.getMainHeight();

		// 1. Shadow map pass (Task 13) before main draw so shadow matrices populate LightsUBO in time.
		if (shadowPass != null && frame.lightingEnabled() && effects.shadows()) {
			final int shadowCount = shadowPass.render(ctx, shadowMatrices);
			ctx.uniformBuffers().uploadLights(gl, frame.lights(), shadowMatrices, shadowCount);
			if (shadowCount > 0 && fbos.getShadowResolution() > 0) {
				ctx.uniformBuffers().updateShadowResolution(gl, fbos.getShadowResolution());
			}
		}

		// 1b. Optional live 3D picture-in-picture overlay camera passes (share primary LightsUBO + shadow maps).
		renderPipOverlays(ctx, frame, effects);

		// 2..8. Render world scene passes for the main camera.
		renderWorldScenePasses(ctx, fbos, frame, effects, mainW, mainH);

		// 9. Final composite/keystone + crisp post-composite screen-space overlays (Task 12).
		final float[] effectiveKeystone = resolveKeystoneCorners(frame);
		ctx.setKeystoneState(effectiveKeystone, showKeystoneHelper, keystoneSelectedCorner, keystoneHoveredCorner);

		if (compositeKeystonePass instanceof gama.ui.display.opengl4.renderer.passes.CompositeKeystonePass ckp) {
			ckp.setPostCompositeOverlay(overlayPass);
			ckp.renderToFramebuffer(ctx, 0, ctx.physW(), ctx.physH(), overlayPass);
		} else {
			if (overlayPass != null) {
				state.bindFramebuffer(GL.GL_FRAMEBUFFER, fbos.getResolvedFbo());
				state.setViewport(0, 0, mainW, mainH);
				state.disableScissor();
				gl.glDrawBuffer(GL.GL_COLOR_ATTACHMENT0);
				try {
					overlayPass.render(ctx);
				} finally {
					state.bindFramebuffer(GL.GL_FRAMEBUFFER, fbos.getResolvedFbo());
					gl.glDrawBuffers(MAIN_DRAW_BUFFERS.length, MAIN_DRAW_BUFFERS, 0);
				}
			}
			if (compositeKeystonePass != null) {
				compositeKeystonePass.render(ctx);
			} else {
				blitResolvedToDefault(gl, state, fbos, ctx.physW(), ctx.physH());
			}
		}
	}

	private void renderWorldScenePasses(final RenderContext ctx, final FramebufferPool fbos,
			final FrameDescriptor frame, final EffectSettings effects, final int mainW, final int mainH) {
		final GL4 gl = ctx.gl();
		final GL4StateTracker state = ctx.state();

		// 2. Bind and clear the 3-attachment MRT main framebuffer.
		state.bindFramebuffer(GL.GL_FRAMEBUFFER, fbos.getMainFbo());
		state.setViewport(0, 0, mainW, mainH);
		state.disableScissor();
		gl.glDrawBuffers(MAIN_DRAW_BUFFERS.length, MAIN_DRAW_BUFFERS, 0);

		unpackRgba(frame.bgRgba(), bgClear);
		gl.glClearBufferfv(GL2ES3.GL_COLOR, 0, bgClear, 0);
		gl.glClearBufferfv(GL2ES3.GL_COLOR, 1, NORMAL_CLEAR, 0);
		gl.glClearBufferfv(GL2ES3.GL_COLOR, 2, HALO_CLEAR, 0);
		state.setDepthMask(true);
		gl.glClearBufferfv(GL2ES3.GL_DEPTH, 0, DEPTH_CLEAR, 0);

		final boolean mapOrder = frame.mapOrder();
		final boolean useOit = effects.oit() && !mapOrder && wboitPass != null;

		// 3. Opaque / map-order geometry passes.
		if (mapOrder) {
			opaquePass.renderWorldEnvMapOrder(ctx);
			if (fieldPass instanceof FieldPass fp) {
				fp.beginMapOrderFrame();
			}
			try {
				final List<GPULayer> worldLayers = ctx.scene().getVisibleWorldLayers();
				for (int i = 0; i < worldLayers.size(); i++) {
					final GPULayer layer = worldLayers.get(i);
					opaquePass.renderLayer(ctx, layer);
					if (fieldPass != null) fieldPass.renderLayer(ctx, layer);
					if (polylinePass != null) polylinePass.renderLayer(ctx, layer);
					if (sdf2DPass != null) sdf2DPass.renderLayer(ctx, layer);
					if (textPass != null) textPass.renderLayer(ctx, layer);
				}
			} finally {
				if (fieldPass instanceof FieldPass fp) {
					fp.endMapOrderFrame(gl, state);
				}
			}
		} else {
			opaquePass.render(ctx, false);
			if (fieldPass != null) fieldPass.render(ctx, false);
			if (polylinePass != null) polylinePass.render(ctx, false);
			if (sdf2DPass != null) sdf2DPass.render(ctx, false);

			// 4. Standard-blended transparent passes when OIT is inactive and not in map-order mode.
			if (!useOit) {
				opaquePass.renderTransparentDepthPrepass(ctx);
				opaquePass.render(ctx, true);
				if (fieldPass != null) fieldPass.render(ctx, true);
				if (polylinePass != null) polylinePass.render(ctx, true);
				if (sdf2DPass != null) sdf2DPass.render(ctx, true);
			}

			if (textPass != null) {
				textPass.render(ctx, false);
				if (!useOit) {
					textPass.render(ctx, true);
				}
			}
		}

		// 5. Resolve multisampled MRT attachments to sampleable non-MSAA textures (no-op when samples == 0).
		fbos.resolveMainToTextures(gl, state);

		// 6. Screen-space ambient occlusion (Task 14).
		if (ssaoPass != null && effects.aoIntensity() > 0f && !mapOrder) {
			ssaoPass.render(ctx);
		}

		// 7. Weighted Blended OIT transparent pass (Task 14) + transparent world text over resolved color.
		if (useOit) {
			wboitPass.render(ctx);
			if (textPass != null) {
				state.bindFramebuffer(GL.GL_FRAMEBUFFER, fbos.getResolvedFbo());
				state.setViewport(0, 0, mainW, mainH);
				state.disableScissor();
				gl.glDrawBuffer(GL.GL_COLOR_ATTACHMENT0);
				try {
					if (textPass instanceof TextPass tp) {
						tp.renderResolvedTransparent(ctx);
					} else {
						textPass.render(ctx, true);
					}
				} finally {
					state.bindFramebuffer(GL.GL_FRAMEBUFFER, fbos.getResolvedFbo());
					gl.glDrawBuffers(MAIN_DRAW_BUFFERS.length, MAIN_DRAW_BUFFERS, 0);
				}
			}
		}

		// 8. Halo JFA + Dual-Kawase Bloom (Task 14).
		if (haloBloomPass != null) {
			haloBloomPass.render(ctx);
		}
	}

	private void renderPipOverlays(final RenderContext ctx, final FrameDescriptor frame,
			final EffectSettings baseEffects) {
		if (!(compositeKeystonePass instanceof gama.ui.display.opengl4.renderer.passes.CompositeKeystonePass ckp)) {
			return;
		}
		final List<GPULayer> screenLayers = ctx.scene().getVisibleScreenLayers();
		boolean anyPip = false;
		for (int i = 0; i < screenLayers.size(); i++) {
			final LayerDescriptor d = screenLayers.get(i).getDescriptor();
			if (d.visible() && d.alpha() > 0.01f && d.pipCamera() != null && d.screenW() > 0 && d.screenH() > 0) {
				anyPip = true;
				break;
			}
		}
		final GL4 gl = ctx.gl();
		if (!anyPip) {
			if (!pipPools.isEmpty()) {
				for (final FramebufferPool p : pipPools.values()) {
					p.dispose(gl);
				}
				pipPools.clear();
			}
			return;
		}

		final GL4StateTracker state = ctx.state();
		final FramebufferPool mainFbos = ctx.framebuffers();
		final float dpi = Math.max(1f, ctx.dpiScale());

		try {
			for (int i = 0; i < screenLayers.size(); i++) {
				final LayerDescriptor desc = screenLayers.get(i).getDescriptor();
				final CameraState pipCam = desc.pipCamera();
				if (!desc.visible() || desc.alpha() <= 0.01f || pipCam == null || desc.screenW() <= 0
						|| desc.screenH() <= 0) {
					continue;
				}
				final int lw = desc.screenW();
				final int lh = desc.screenH();
				final int pw = Math.max(1, Math.round(lw * dpi));
				final int ph = Math.max(1, Math.round(lh * dpi));

				final FramebufferPool pipPool = pipPools.computeIfAbsent(desc.layerId(),
						_ -> new FramebufferPool(state));
				pipPool.setSharedShadow(mainFbos.getShadowTex(), mainFbos.getShadowResolution());
				pipPool.ensureMainBuffers(gl, pw, ph, frame.antialias());
				pipPool.ensureSnapshotBuffers(gl, pw, ph);
				final int snapFbo = pipPool.getSnapshotFbo();
				final int snapTex = pipPool.getSnapshotColorTex();
				if (snapFbo == 0 || snapTex == 0) continue;

				final float pipZNear = computePipMatrices(pipCam, frame, lw, lh);
				final EffectSettings pipEffects = baseEffects.withExposure(desc.pipExposure())
						.withDofStrength(desc.pipDof());
				final FrameDescriptor pipFrame = new FrameDescriptor(frame.bgRgba(), frame.ambientR(),
						frame.ambientG(), frame.ambientB(), frame.worldWidth(), frame.worldHeight(),
						frame.maxEnvDim(), frame.lightingEnabled(), frame.wireframe(), frame.mapOrder(),
						frame.ortho(), frame.antialias(), false, frame.drawEnv(), frame.zFactor(),
						frame.zFightingEnabled(), frame.lights(), pipEffects, false, IDENTITY_KEYSTONE, false, 0f, 0f,
						0f, 0f, 0f, false, 0f, 0f, 0f, 0f);

				final int effPw = pipPool.getMainWidth();
				final int effPh = pipPool.getMainHeight();
				ctx.uniformBuffers().uploadFrame(gl, pipView, pipProj, pipViewProj, pipInvViewProj, pipCam, pipFrame,
						effPw, effPh, lw, lh, dpi, ctx.timeSeconds(), pipZNear, false);
				if (mainFbos.getShadowTex() != 0 && mainFbos.getShadowResolution() > 0) {
					ctx.uniformBuffers().updateShadowResolution(gl, mainFbos.getShadowResolution());
				}

				pipContext.set(gl, state, ctx.diagnostics(), ctx.arena(), ctx.ring(), ctx.uniformBuffers(),
						ctx.shaders(), ctx.meshes(), ctx.textures(), pipPool, ctx.scene(), pipFrame, pipCam, pipView,
						pipProj, pipViewProj, pipInvViewProj, effPw, effPh, lw, lh, dpi, ctx.timeSeconds());
				pipContext.setEffectiveZNear(pipZNear);

				renderWorldScenePasses(pipContext, pipPool, pipFrame, pipEffects, effPw, effPh);
				ckp.renderToFramebuffer(pipContext, snapFbo, pipPool.getSnapshotWidth(), pipPool.getSnapshotHeight(),
						null);
				ctx.putPipTexture(desc.layerId(), snapTex);
			}
		} finally {
			// Dispose pools for overlays that are no longer active PiP layers.
			final Iterator<Map.Entry<Integer, FramebufferPool>> it = pipPools.entrySet().iterator();
			while (it.hasNext()) {
				final Map.Entry<Integer, FramebufferPool> entry = it.next();
				if (ctx.getPipTexture(entry.getKey()) == 0) {
					entry.getValue().dispose(gl);
					it.remove();
				}
			}
			// Restore primary camera FrameUBO before rendering the main display.
			ctx.uniformBuffers().uploadFrame(gl, ctx.view(), ctx.projection(), ctx.viewProj(), ctx.invViewProj(),
					ctx.camera(), frame, ctx.physW(), ctx.physH(), ctx.logicalW(), ctx.logicalH(), ctx.dpiScale(),
					ctx.timeSeconds(), ctx.effectiveZNear(), false);
			if (mainFbos.getShadowTex() != 0 && mainFbos.getShadowResolution() > 0) {
				ctx.uniformBuffers().updateShadowResolution(gl, mainFbos.getShadowResolution());
			}
		}
	}

	private float computePipMatrices(final CameraState cam, final FrameDescriptor frame, final int lw, final int lh) {
		final double aspect = (double) Math.max(1, lw) / Math.max(1, lh);
		final float maxDim = frame != null && frame.maxEnvDim() > 0f ? frame.maxEnvDim() : 100f;
		final float resizeScale = cam.resizeScaleFactor() > 0f ? cam.resizeScaleFactor() : 1f;

		double zNear = cam.zNear() > 0f ? cam.zNear() : maxDim / 100.0;
		double zFar = cam.zFar() > 0f ? cam.zFar() : maxDim * 100.0;
		if (zFar <= zNear) {
			zFar = zNear + maxDim * 10.0;
		}
		zNear = Math.max(zNear, zFar / MAX_DEPTH_RANGE_RATIO);

		final boolean ortho = cam.ortho() || (frame != null && frame.ortho());
		if (!ortho) {
			final double fovY = cam.fovDeg() > 0f ? cam.fovDeg() : 45.0;
			double fW;
			double fH;
			if (aspect > 1.0) {
				fH = Math.tan(fovY / 360.0 * Math.PI) * zNear;
				fW = fH * aspect;
			} else {
				fW = Math.tan(fovY / 360.0 * Math.PI) * zNear;
				fH = fW / aspect;
			}
			fW *= resizeScale;
			fH *= resizeScale;
			pipProj.setFrustum((float) -fW, (float) fW, (float) -fH, (float) fH, (float) zNear, (float) zFar);
		} else {
			final double orthoScale = resizeScale * (cam.orthoZoom() > 0f ? cam.orthoZoom() : 1f);
			if (aspect >= 1.0) {
				pipProj.setOrtho((float) (-maxDim * aspect * orthoScale), (float) (maxDim * aspect * orthoScale),
						(float) (-maxDim * orthoScale), (float) (maxDim * orthoScale), -maxDim * 10f, maxDim * 10f);
			} else {
				pipProj.setOrtho((float) (-maxDim * orthoScale), (float) (maxDim * orthoScale),
						(float) (-maxDim / aspect * orthoScale), (float) (maxDim / aspect * orthoScale),
						-maxDim * 10f, maxDim * 10f);
			}
		}

		pipView.setLookAt(cam.eyeX(), cam.eyeY(), cam.eyeZ(), cam.targetX(), cam.targetY(), cam.targetZ(), cam.upX(),
				cam.upY(), cam.upZ());
		if (cam.hasModelRotation() && cam.rotAngleDeg() != 0f) {
			pipView.translate(cam.rotCenterX(), cam.rotCenterY(), cam.rotCenterZ());
			final float ax = cam.rotAxisX();
			final float ay = cam.rotAxisY();
			final float az = cam.rotAxisZ();
			final float lenSq = ax * ax + ay * ay + az * az;
			if (lenSq > 1e-12f && Float.isFinite(lenSq)) {
				final float inv = (float) (1.0 / Math.sqrt(lenSq));
				pipView.rotate((float) Math.toRadians(cam.rotAngleDeg()), ax * inv, ay * inv, az * inv);
			}
			pipView.translate(-cam.rotCenterX(), -cam.rotCenterY(), -cam.rotCenterZ());
		}

		pipViewProj.set(pipProj).mul(pipView);
		if (Math.abs(pipViewProj.determinant()) > 1e-18f) {
			pipInvViewProj.set(pipViewProj).invert();
		} else {
			pipInvViewProj.identity();
		}
		return (float) zNear;
	}

	/** Dispatches a pick request to Task 12's {@link PickingPass}, or returns a miss when unregistered. */
	public PickResult handlePick(final RenderContext ctx, final int physX, final int physY) {
		if (pickingPass == null) return NO_HIT;
		return pickingPass.pick(ctx, physX, physY);
	}

	/** Dispatches a snapshot capture request to Task 12's {@link SnapshotPass}, or returns {@code null}. */
	public int[] handleSnapshot(final RenderContext ctx, final int width, final int height) {
		if (snapshotPass == null) return null;
		return snapshotPass.capture(ctx, width, height);
	}

	/** Stores interactive keystone state for {@link CompositeKeystonePass}. */
	public void updateKeystone(final float[] corners8, final boolean showHelper, final int selectedCorner,
			final int hoveredCorner) {
		if (corners8 != null && corners8.length >= 8) {
			System.arraycopy(corners8, 0, this.keystoneCorners8, 0, 8);
			this.hasCommandKeystone = true;
		}
		this.showKeystoneHelper = showHelper;
		this.keystoneSelectedCorner = selectedCorner;
		this.keystoneHoveredCorner = hoveredCorner;
	}

	private float[] resolveKeystoneCorners(final FrameDescriptor frame) {
		if (hasCommandKeystone || showKeystoneHelper) return keystoneCorners8;
		if (frame != null && frame.keystoneCorners8() != null && frame.keystoneCorners8().length >= 8) {
			return frame.keystoneCorners8();
		}
		return IDENTITY_KEYSTONE;
	}

	public float[] getKeystoneCorners8() { return keystoneCorners8; }

	public boolean isShowKeystoneHelper() { return showKeystoneHelper; }

	public int getKeystoneSelectedCorner() { return keystoneSelectedCorner; }

	public int getKeystoneHoveredCorner() { return keystoneHoveredCorner; }

	public OpaquePass getOpaquePass() { return opaquePass; }

	public ShadowPass getShadowPass() { return shadowPass; }

	public void setShadowPass(final ShadowPass shadowPass) { this.shadowPass = shadowPass; }

	public LayeredPass getPolylinePass() { return polylinePass; }

	public void setPolylinePass(final LayeredPass polylinePass) { this.polylinePass = polylinePass; }

	public LayeredPass getSdf2DPass() { return sdf2DPass; }

	public void setSdf2DPass(final LayeredPass sdf2DPass) { this.sdf2DPass = sdf2DPass; }

	public LayeredPass getFieldPass() { return fieldPass; }

	public void setFieldPass(final LayeredPass fieldPass) { this.fieldPass = fieldPass; }

	public ScenePass getSsaoPass() { return ssaoPass; }

	public void setSsaoPass(final ScenePass ssaoPass) { this.ssaoPass = ssaoPass; }

	public ScenePass getWboitPass() { return wboitPass; }

	public void setWboitPass(final ScenePass wboitPass) { this.wboitPass = wboitPass; }

	public LayeredPass getTextPass() { return textPass; }

	public void setTextPass(final LayeredPass textPass) { this.textPass = textPass; }

	public ScenePass getHaloBloomPass() { return haloBloomPass; }

	public void setHaloBloomPass(final ScenePass haloBloomPass) { this.haloBloomPass = haloBloomPass; }

	public ScenePass getOverlayPass() { return overlayPass; }

	public void setOverlayPass(final ScenePass overlayPass) { this.overlayPass = overlayPass; }

	public ScenePass getCompositeKeystonePass() { return compositeKeystonePass; }

	public void setCompositeKeystonePass(final ScenePass compositeKeystonePass) {
		this.compositeKeystonePass = compositeKeystonePass;
	}

	public PickingPass getPickingPass() { return pickingPass; }

	public void setPickingPass(final PickingPass pickingPass) { this.pickingPass = pickingPass; }

	public SnapshotPass getSnapshotPass() { return snapshotPass; }

	public void setSnapshotPass(final SnapshotPass snapshotPass) { this.snapshotPass = snapshotPass; }

	/** Disposes {@link OpaquePass}, picture-in-picture pools, and every registered optional pass. */
	public void dispose(final GL4 gl) {
		for (final FramebufferPool p : pipPools.values()) {
			p.dispose(gl);
		}
		pipPools.clear();
		opaquePass.dispose(gl);
		if (shadowPass != null) shadowPass.dispose(gl);
		if (polylinePass != null) polylinePass.dispose(gl);
		if (sdf2DPass != null) sdf2DPass.dispose(gl);
		if (fieldPass != null) fieldPass.dispose(gl);
		if (ssaoPass != null) ssaoPass.dispose(gl);
		if (wboitPass != null) wboitPass.dispose(gl);
		if (textPass != null) textPass.dispose(gl);
		if (haloBloomPass != null) haloBloomPass.dispose(gl);
		if (overlayPass != null) overlayPass.dispose(gl);
		if (compositeKeystonePass != null) compositeKeystonePass.dispose(gl);
		if (pickingPass != null) pickingPass.dispose(gl);
		if (snapshotPass != null) snapshotPass.dispose(gl);
	}

	private static void blitResolvedToDefault(final GL4 gl, final GL4StateTracker state, final FramebufferPool fbos,
			final int physW, final int physH) {
		final int srcW = fbos.getMainWidth();
		final int srcH = fbos.getMainHeight();
		if (srcW <= 0 || srcH <= 0 || physW <= 0 || physH <= 0) return;
		final int filter = srcW == physW && srcH == physH ? GL.GL_NEAREST : GL.GL_LINEAR;

		state.disableScissor();
		state.bindFramebuffer(GL2ES3.GL_READ_FRAMEBUFFER, fbos.getResolvedFbo());
		state.bindFramebuffer(GL2ES3.GL_DRAW_FRAMEBUFFER, 0);
		gl.glReadBuffer(GL.GL_COLOR_ATTACHMENT0);
		gl.glDrawBuffer(GL.GL_BACK);
		gl.glBlitFramebuffer(0, 0, srcW, srcH, 0, 0, physW, physH, GL.GL_COLOR_BUFFER_BIT, filter);
		state.bindFramebuffer(GL.GL_FRAMEBUFFER, 0);
	}

	private static void unpackRgba(final int rgba, final float[] out4) {
		out4[0] = (rgba & 0xFF) / 255f;
		out4[1] = ((rgba >>> 8) & 0xFF) / 255f;
		out4[2] = ((rgba >>> 16) & 0xFF) / 255f;
		out4[3] = ((rgba >>> 24) & 0xFF) / 255f;
	}
}
