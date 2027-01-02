/*******************************************************************************************************
 *
 * GL4Engine.java, in gama.ui.display.opengl4, is part of the source code of the GAMA modeling and simulation
 * platform (v.2025-03).
 *
 * (c) 2007-2026 UMI 209 UMMISCO IRD/SU & Partners (IRIT, MIAT, ESPACE-DEV, CTU)
 *
 * Visit https://github.com/gama-platform/gama for license information and contacts.
 *
 ********************************************************************************************************/
package gama.ui.display.opengl4.renderer;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.concurrent.CancellationException;
import java.util.concurrent.ConcurrentLinkedQueue;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.function.Consumer;

import org.joml.Matrix4f;
import org.joml.Vector3f;
import org.joml.Vector4f;

import com.jogamp.nativewindow.NativeSurface;
import com.jogamp.opengl.GL;
import com.jogamp.opengl.GL4;
import com.jogamp.opengl.GLAutoDrawable;
import com.jogamp.opengl.GLEventListener;

import gama.api.utils.prefs.GamaPreferences;
import gama.api.utils.prefs.IPreferenceChangeListener.IPreferenceAfterChangeListener;
import gama.ui.display.opengl4.gpu.FramebufferPool;
import gama.ui.display.opengl4.gpu.GL4Diagnostics;
import gama.ui.display.opengl4.gpu.GL4StateTracker;
import gama.ui.display.opengl4.gpu.GPUMemoryArena;
import gama.ui.display.opengl4.gpu.MeshLibrary;
import gama.ui.display.opengl4.gpu.ShaderLibrary;
import gama.ui.display.opengl4.gpu.StreamingRingBuffer;
import gama.ui.display.opengl4.gpu.TextureAtlasManager;
import gama.ui.display.opengl4.gpu.UniformBuffers;
import gama.ui.display.opengl4.protocol.CameraSnapshot;
import gama.ui.display.opengl4.protocol.CameraState;
import gama.ui.display.opengl4.protocol.Chart3DViewState;
import gama.ui.display.opengl4.protocol.FrameDescriptor;
import gama.ui.display.opengl4.protocol.PickResult;
import gama.ui.display.opengl4.protocol.SceneDelta;
import gama.ui.display.opengl4.protocol.SceneMailbox;
import gama.ui.display.opengl4.protocol.ViewportCommand;
import gama.ui.display.opengl4.renderer.passes.CompositeKeystonePass;
import gama.ui.display.opengl4.renderer.passes.FieldPass;
import gama.ui.display.opengl4.renderer.passes.HaloBloomPass;
import gama.ui.display.opengl4.renderer.passes.OverlayPass;
import gama.ui.display.opengl4.renderer.passes.PickingPass;
import gama.ui.display.opengl4.renderer.passes.PolylinePass;
import gama.ui.display.opengl4.renderer.passes.Sdf2DPass;
import gama.ui.display.opengl4.renderer.passes.ShadowPass;
import gama.ui.display.opengl4.renderer.passes.SnapshotPass;
import gama.ui.display.opengl4.renderer.passes.SsaoPass;
import gama.ui.display.opengl4.renderer.passes.TextPass;
import gama.ui.display.opengl4.renderer.passes.WboitPass;

/**
 * Standalone pure-GPU OpenGL 4.1 Core renderer implementing {@link GLEventListener} with zero simulation, agent,
 * layer, JTS, or SWT dependencies.
 *
 * <p>
 * Receives immutable {@link SceneDelta} updates via {@link SceneMailbox} and interactive {@link ViewportCommand}s via
 * a lock-free queue, and publishes immutable {@link CameraSnapshot}s via {@code volatile} for O(1) cross-thread reads.
 * </p>
 */
public final class GL4Engine implements GLEventListener {

	/** Maximum ratio between far and near clipping planes preserving 24-bit depth precision (matches legacy OpenGL). */
	private static final double MAX_DEPTH_RANGE_RATIO = 1e5;
	private static final int DEFAULT_SLICES = 32;
	private static final PickResult NO_HIT = new PickResult(PickResult.LAYER_NONE, PickResult.PICK_NONE, 0f, 0f, 0f,
			false);

	private final SceneMailbox mailbox;
	private final ConcurrentLinkedQueue<ViewportCommand> commands = new ConcurrentLinkedQueue<>();
	private final GL4StateTracker stateTracker = new GL4StateTracker();
	private final GL4Diagnostics diagnostics;
	private final GPUMemoryArena arena;
	private final StreamingRingBuffer ringBuffer;
	private final UniformBuffers uniformBuffers = new UniformBuffers();
	private final ShaderLibrary shaderLibrary = new ShaderLibrary();
	private final MeshLibrary meshLibrary;
	private final TextureAtlasManager textureAtlas;
	private final FramebufferPool framebufferPool;
	private final GL4SceneStore sceneStore;
	private final GL4RenderGraph renderGraph = new GL4RenderGraph();
	private final PolylinePass polylinePass = new PolylinePass();
	private final Sdf2DPass sdf2DPass = new Sdf2DPass();
	private final FieldPass fieldPass = new FieldPass();
	private final ShadowPass shadowPass = new ShadowPass(fieldPass);
	private final SsaoPass ssaoPass = new SsaoPass();
	private final WboitPass wboitPass;
	private final HaloBloomPass haloBloomPass = new HaloBloomPass();
	private final TextPass textPass = new TextPass();
	private final PickingPass pickingPass = new PickingPass(fieldPass);
	private final OverlayPass overlayPass = new OverlayPass(textPass);
	private final CompositeKeystonePass compositeKeystonePass = new CompositeKeystonePass();
	private final SnapshotPass snapshotPass = new SnapshotPass(compositeKeystonePass);
	private final GL4RenderGraph.RenderContext renderContext = new GL4RenderGraph.RenderContext();

	// Reusable per-frame math objects to keep display() allocation-free in steady state.
	private final Matrix4f viewMat = new Matrix4f();
	private final Matrix4f projMat = new Matrix4f();
	private final Matrix4f viewProjMat = new Matrix4f();
	private final Matrix4f invViewProjMat = new Matrix4f();
	private final Vector3f scratchNear = new Vector3f();
	private final Vector3f scratchFar = new Vector3f();
	private final Vector4f scratchClip0 = new Vector4f();
	private final Vector4f scratchClip1 = new Vector4f();
	private final List<ViewportCommand.RequestPick> pendingPicks = new ArrayList<>();
	private final List<ViewportCommand.RequestSnapshot> pendingSnapshots = new ArrayList<>();
	private final Map<Integer, Chart3DViewState> chart3DViews = new HashMap<>();

	private final IPreferenceAfterChangeListener<Integer> slicesChanged = newValue -> {
		if (newValue != null) {
			desiredSlices = Math.max(6, newValue);
			notifyFrameRequested();
		}
	};

	private final AtomicInteger pendingUrgentCommands = new AtomicInteger();

	private volatile CameraSnapshot cameraSnapshot;
	private volatile Consumer<CameraSnapshot> cameraSnapshotListener;
	private volatile Runnable onSceneConsumedListener;
	private volatile Runnable frameRequestListener;
	private volatile CameraState cameraState;
	private volatile int logicalW;
	private volatile int logicalH;
	private volatile int desiredSlices = resolveSlicePreference();
	private volatile String displayName = "OpenGL4";
	private volatile boolean initialized;
	private volatile boolean hasDrawnOnce;
	private volatile boolean deltaInFlight;
	private volatile long renderEmaNanos;
	private volatile boolean disposed;

	private int builtInSlices = -1;
	private int physW = 1;
	private int physH = 1;
	private float effectiveZNear = 0.1f;
	private long startTimeNanos;

	// Optional live rotation-helper override from ViewportCommand.UpdateRotationHelper (keeps pivot helper responsive on pause).
	private boolean hasLiveRotationHelper;
	private boolean liveRotHelperActive;
	private float liveRotHelperX;
	private float liveRotHelperY;
	private float liveRotHelperZ;
	private float liveRotHelperRadius;

	/**
	 * Creates a standalone GL4 rendering engine consuming scenes from {@code mailbox}.
	 *
	 * @param mailbox
	 *            thread-safe coalescing scene mailbox (must not be {@code null})
	 * @param diagnostics
	 *            optional diagnostics collector (a fresh instance is created if {@code null})
	 */
	public GL4Engine(final SceneMailbox mailbox, final GL4Diagnostics diagnostics) {
		this.mailbox = Objects.requireNonNull(mailbox, "mailbox must not be null");
		this.diagnostics = diagnostics != null ? diagnostics : new GL4Diagnostics();
		this.arena = new GPUMemoryArena(stateTracker, this.diagnostics);
		this.ringBuffer = new StreamingRingBuffer(stateTracker, this.diagnostics);
		this.meshLibrary = new MeshLibrary(arena);
		this.textureAtlas = new TextureAtlasManager(stateTracker);
		this.framebufferPool = new FramebufferPool(stateTracker);
		this.sceneStore = new GL4SceneStore(this.diagnostics);
		this.renderGraph.setShadowPass(this.shadowPass);
		this.renderGraph.setPolylinePass(this.polylinePass);
		this.renderGraph.setSdf2DPass(this.sdf2DPass);
		this.renderGraph.setFieldPass(this.fieldPass);
		this.wboitPass = new WboitPass(this.renderGraph.getOpaquePass(), this.fieldPass, this.polylinePass,
				this.sdf2DPass);
		this.renderGraph.setSsaoPass(this.ssaoPass);
		this.renderGraph.setWboitPass(this.wboitPass);
		this.renderGraph.setHaloBloomPass(this.haloBloomPass);
		this.renderGraph.setTextPass(this.textPass);
		this.renderGraph.setPickingPass(this.pickingPass);
		this.renderGraph.setOverlayPass(this.overlayPass);
		this.renderGraph.setCompositeKeystonePass(this.compositeKeystonePass);
		this.renderGraph.setSnapshotPass(this.snapshotPass);
		GamaPreferences.Displays.DISPLAY_SLICE_NUMBER.onChange(slicesChanged);
	}

	/** Enqueues a viewport command to be processed on the GL thread at the start of the next frame. */
	public void enqueueCommand(final ViewportCommand command) {
		if (command == null) return;
		if (disposed) {
			cancelCommand(command);
			return;
		}
		if (isUrgentCommand(command)) {
			pendingUrgentCommands.incrementAndGet();
		}
		commands.offer(command);
		notifyFrameRequested();
	}

	/** Registers a lightweight callback invoked whenever commands or settings require an on-demand render frame. */
	public void setFrameRequestListener(final Runnable listener) { this.frameRequestListener = listener; }

	private void notifyFrameRequested() {
		final Runnable listener = frameRequestListener;
		if (listener != null) {
			listener.run();
		}
	}

	/** Returns {@code true} if any scene delta, viewport command, slice update, or initial frame is awaiting render. */
	public boolean hasPendingWork() {
		if (disposed) return false;
		return !initialized || (!hasDrawnOnce && sceneStore.hasScene()) || mailbox.hasPending() || !commands.isEmpty()
				|| desiredSlices != builtInSlices;
	}

	/**
	 * Returns {@code true} when urgent synchronous work (picks, snapshots, or uncapped synchronized deltas) should
	 * bypass adaptive frame pacing.
	 */
	public boolean hasUrgentWork(final boolean capFpsEnabled) {
		if (disposed) return false;
		if (pendingUrgentCommands.get() > 0) return true;
		return !capFpsEnabled && mailbox.hasSynchronizedPending();
	}

	/** Returns the exponential moving average GPU upload+render duration in nanoseconds. */
	public long getRenderEmaNanos() { return renderEmaNanos; }

	/** Returns the latest published immutable {@link CameraSnapshot} without locking. */
	public CameraSnapshot getCameraSnapshot() { return cameraSnapshot; }

	/** Registers a pure-data listener notified whenever a new {@link CameraSnapshot} is published. */
	public void setCameraSnapshotListener(final Consumer<CameraSnapshot> listener) {
		this.cameraSnapshotListener = listener;
	}

	/** Registers a lightweight hook invoked on the GL thread after a polled {@link SceneDelta} has been rendered. */
	public void setOnSceneConsumedListener(final Runnable listener) { this.onSceneConsumedListener = listener; }

	/** Updates logical viewport dimensions from the canvas on HiDPI reshape. */
	public void setLogicalDimensions(final int logicalW, final int logicalH) {
		if (logicalW > 0 && logicalH > 0 && (this.logicalW != logicalW || this.logicalH != logicalH)) {
			this.logicalW = logicalW;
			this.logicalH = logicalH;
			notifyFrameRequested();
		}
	}

	/** Sets the human-readable display name reported in diagnostics logs. */
	public void setDisplayName(final String name) {
		this.displayName = name != null && !name.isEmpty() ? name : "OpenGL4";
	}

	public boolean isInitialized() { return initialized; }

	public boolean hasDrawnOnce() { return hasDrawnOnce; }

	/** Returns {@code true} while the GL thread is actively uploading or rendering a polled {@link SceneDelta}. */
	public boolean isDeltaInFlight() { return deltaInFlight; }

	public boolean isDisposed() { return disposed; }

	public GL4RenderGraph getRenderGraph() { return renderGraph; }

	public GL4SceneStore getSceneStore() { return sceneStore; }

	public GL4Diagnostics getDiagnostics() { return diagnostics; }

	public TextPass getTextPass() { return textPass; }

	// -------------------------------------------------------------------------
	// GLEventListener lifecycle
	// -------------------------------------------------------------------------

	@Override
	public void init(final GLAutoDrawable drawable) {
		final GL4 gl = drawable.getGL().getGL4();
		// Disable VSync blocking so frame pacing is governed solely by GL4Animator's OPENGL_FPS preference (matches legacy OpenGL).
		gl.setSwapInterval(0);
		stateTracker.initializeDefaults(gl);
		uniformBuffers.initialize(gl);
		ringBuffer.initialize(gl);
		textureAtlas.initialize(gl);
		framebufferPool.initialize(gl);
		final int slices = resolveSlicePreference();
		desiredSlices = slices;
		builtInSlices = slices;
		meshLibrary.initializeBuiltIns(gl, slices);
		renderGraph.initialize(gl, shaderLibrary, stateTracker);
		polylinePass.initialize(gl, shaderLibrary, stateTracker);
		sdf2DPass.initialize(gl, shaderLibrary, stateTracker);
		fieldPass.initialize(gl, shaderLibrary, stateTracker);
		shadowPass.initialize(gl, shaderLibrary, stateTracker);
		ssaoPass.initialize(gl, shaderLibrary, stateTracker);
		wboitPass.initialize(gl, shaderLibrary, stateTracker);
		haloBloomPass.initialize(gl, shaderLibrary, stateTracker);
		textPass.initialize(gl, shaderLibrary, stateTracker);
		pickingPass.initialize(gl, shaderLibrary, stateTracker);
		overlayPass.initialize(gl, shaderLibrary, stateTracker);
		compositeKeystonePass.initialize(gl, shaderLibrary, stateTracker);
		startTimeNanos = System.nanoTime();
		physW = Math.max(1, drawable.getSurfaceWidth());
		physH = Math.max(1, drawable.getSurfaceHeight());
		if (logicalW <= 0 || logicalH <= 0) {
			logicalW = physW;
			logicalH = physH;
		}
		initialized = true;
	}

	@Override
	public void reshape(final GLAutoDrawable drawable, final int x, final int y, final int width, final int height) {
		physW = Math.max(1, width);
		physH = Math.max(1, height);
		// Derive logical dimensions directly from the reshape surface dimensions to keep HiDPI state in sync.
		final NativeSurface ns = drawable != null ? drawable.getNativeSurface() : null;
		if (ns != null) {
			final int[] logical = ns.convertToWindowUnits(new int[] { physW, physH });
			if (logical != null && logical.length >= 2 && logical[0] > 0 && logical[1] > 0) {
				logicalW = logical[0];
				logicalH = logical[1];
			} else if (logicalW <= 0 || logicalH <= 0) {
				logicalW = physW;
				logicalH = physH;
			}
		} else if (logicalW <= 0 || logicalH <= 0) {
			logicalW = physW;
			logicalH = physH;
		}
		final FrameDescriptor frame = sceneStore.getCurrentFrame();
		if (frame != null || cameraState != null) {
			final CameraState effectiveCam = effectiveCamera(frame);
			updateMatricesAndSnapshot(effectiveCam, frame);
		}
	}

	@Override
	public void display(final GLAutoDrawable drawable) {
		if (disposed) return;
		final GL4 gl = drawable.getGL().getGL4();
		stateTracker.attach(gl);
		diagnostics.beginFrame();

		pendingPicks.clear();
		pendingSnapshots.clear();
		Runnable onRenderedCallback = null;
		boolean consumedDelta = false;
		boolean ringBegun = false;

		final long renderStart = System.nanoTime();
		try {
			final int targetSlices = desiredSlices;
			if (targetSlices != builtInSlices) {
				builtInSlices = targetSlices;
				meshLibrary.initializeBuiltIns(gl, targetSlices);
			}

			drainCommands();

			final SceneDelta delta = mailbox.poll();
			if (delta != null) {
				consumedDelta = true;
				deltaInFlight = true;
				if (delta.clearAllLayers()) {
					renderEmaNanos = 0L;
				}
				onRenderedCallback = delta.onRenderedCallback();
				sceneStore.apply(gl, delta, arena, ringBuffer, meshLibrary, textureAtlas);
			}

			if (!sceneStore.hasScene()) {
				drawable.setAutoSwapBufferMode(false);
				stateTracker.bindFramebuffer(GL.GL_FRAMEBUFFER, 0);
				stateTracker.setViewport(0, 0, physW, physH);
				gl.glClearColor(1f, 1f, 1f, 1f);
				gl.glClear(GL.GL_COLOR_BUFFER_BIT | GL.GL_DEPTH_BUFFER_BIT);
				completeEmptyRequests();
				return;
			}

			drawable.setAutoSwapBufferMode(true);
			final FrameDescriptor frame = applyLiveOverlays(sceneStore.getCurrentFrame());
			final CameraState cam = effectiveCamera(frame);
			final int lw = Math.max(1, logicalW > 0 ? logicalW : physW);
			final int lh = Math.max(1, logicalH > 0 ? logicalH : physH);
			final float dpiScale = (float) physW / lw;
			final float timeSeconds = (System.nanoTime() - startTimeNanos) * 1e-9f;

			updateMatricesAndSnapshot(cam, frame);

			ringBuffer.beginFrame();
			ringBegun = true;

			uniformBuffers.bindAll(gl);
			uniformBuffers.uploadFrame(gl, viewMat, projMat, viewProjMat, invViewProjMat, cam, frame, physW, physH,
					lw, lh, dpiScale, timeSeconds, effectiveZNear, false);
			uniformBuffers.uploadLights(gl, frame.lights(), null, 0);

			renderContext.set(gl, stateTracker, diagnostics, arena, ringBuffer, uniformBuffers, shaderLibrary,
					meshLibrary, textureAtlas, framebufferPool, sceneStore, frame, cam, viewMat, projMat, viewProjMat,
					invViewProjMat, physW, physH, lw, lh, dpiScale, timeSeconds);
			renderContext.setEffectiveZNear(effectiveZNear);
			renderContext.setChart3DViews(chart3DViews);

			renderGraph.renderFrame(renderContext);

			processPendingPicks();
			processPendingSnapshots();

			// Guarantee default framebuffer 0 is bound before JOGL swaps buffers (required by macOS CALayer FBOs).
			stateTracker.bindFramebuffer(GL.GL_FRAMEBUFFER, 0);
			ringBuffer.endFrame();
			ringBegun = false;
			gl.glFlush();
			final long renderDuration = System.nanoTime() - renderStart;
			final long prevRenderEma = renderEmaNanos;
			renderEmaNanos = prevRenderEma == 0L ? renderDuration : (prevRenderEma * 3L + renderDuration) >>> 2;
			hasDrawnOnce = true;
		} catch (final RuntimeException e) {
			failPendingRequests(e);
			throw e;
		} finally {
			if (ringBegun) {
				ringBuffer.endFrame();
			}
			if (consumedDelta) {
				deltaInFlight = false;
			}
			// Always release waiting synchronizers even if rendering threw, so the simulation thread never deadlocks.
			if (onRenderedCallback != null) {
				onRenderedCallback.run();
			}
			// Notify on every frame (cheap volatile check in listener) so time-throttled updates also catch up on pause.
			final Runnable consumed = onSceneConsumedListener;
			if (consumed != null) {
				consumed.run();
			}
			diagnostics.endFrame(displayName);
		}
	}

	@Override
	public void dispose(final GLAutoDrawable drawable) {
		disposed = true;
		GamaPreferences.Displays.DISPLAY_SLICE_NUMBER.removeChangeListener(slicesChanged);
		final GL4 gl = drawable != null && drawable.getGL() != null ? drawable.getGL().getGL4() : null;
		if (gl != null) {
			stateTracker.attach(gl);
		}
		try {
			renderGraph.dispose(gl);
			sceneStore.dispose(gl, arena);
			meshLibrary.dispose();
			textureAtlas.dispose(gl);
			framebufferPool.dispose(gl);
			shaderLibrary.dispose(gl);
			uniformBuffers.dispose(gl);
			ringBuffer.dispose();
			arena.dispose();
			stateTracker.invalidate();
		} finally {
			mailbox.clear();
			cancelAllQueuedCommands();
			pendingPicks.clear();
			pendingSnapshots.clear();
			initialized = false;
		}
	}

	// -------------------------------------------------------------------------
	// Command processing
	// -------------------------------------------------------------------------

	private static int resolveSlicePreference() {
		final Integer pref = GamaPreferences.Displays.DISPLAY_SLICE_NUMBER.getValue();
		return Math.max(6, pref != null ? pref : DEFAULT_SLICES);
	}

	private void drainCommands() {
		ViewportCommand cmd;
		while ((cmd = commands.poll()) != null) {
			if (isUrgentCommand(cmd)) {
				pendingUrgentCommands.decrementAndGet();
			}
			switch (cmd) {
				case ViewportCommand.UpdateCamera update -> {
					if (update.camera() != null) {
						cameraState = update.camera();
					}
				}
				case ViewportCommand.UpdateKeystone ks ->
					renderGraph.updateKeystone(ks.corners8(), ks.showHelper(), ks.selectedCorner(),
							ks.hoveredCorner());
				case ViewportCommand.UpdateRotationHelper rh -> {
					hasLiveRotationHelper = true;
					liveRotHelperActive = rh.active();
					liveRotHelperX = rh.x();
					liveRotHelperY = rh.y();
					liveRotHelperZ = rh.z();
					liveRotHelperRadius = rh.radius();
				}
				case ViewportCommand.RequestPick pick -> pendingPicks.add(pick);
				case ViewportCommand.RequestSnapshot snap -> pendingSnapshots.add(snap);
				case ViewportCommand.UpdateChart3DView c3d -> {
					if (c3d.state() != null) {
						chart3DViews.put(c3d.state().layerId(), c3d.state());
					}
				}
			}
		}
	}

	private FrameDescriptor applyLiveOverlays(final FrameDescriptor base) {
		if (base == null || !hasLiveRotationHelper) return base;
		if (base.drawRotationHelper() == liveRotHelperActive
				&& (!liveRotHelperActive || (Float.compare(base.rotHelperX(), liveRotHelperX) == 0
						&& Float.compare(base.rotHelperY(), liveRotHelperY) == 0
						&& Float.compare(base.rotHelperZ(), liveRotHelperZ) == 0
						&& Float.compare(base.rotHelperRadius(), liveRotHelperRadius) == 0))) {
			return base;
		}
		return new FrameDescriptor(base.bgRgba(), base.ambientR(), base.ambientG(), base.ambientB(), base.worldWidth(),
				base.worldHeight(), base.maxEnvDim(), base.lightingEnabled(), base.wireframe(), base.mapOrder(),
				base.ortho(), base.antialias(), base.showFps(), base.drawEnv(), base.zFactor(),
				base.zFightingEnabled(), base.lights(), base.effects(), base.keystoneActive(), base.keystoneCorners8(),
				base.drawRoi(), base.roiMinX(), base.roiMinY(), base.roiMaxX(), base.roiMaxY(), base.roiMaxZ(),
				liveRotHelperActive, liveRotHelperX, liveRotHelperY, liveRotHelperZ, liveRotHelperRadius);
	}

	private static boolean isUrgentCommand(final ViewportCommand cmd) {
		return cmd instanceof ViewportCommand.RequestPick || cmd instanceof ViewportCommand.RequestSnapshot;
	}

	private void processPendingPicks() {
		for (int i = 0; i < pendingPicks.size(); i++) {
			final ViewportCommand.RequestPick req = pendingPicks.get(i);
			if (req.out() == null || req.out().isDone()) continue;
			try {
				req.out().complete(renderGraph.handlePick(renderContext, req.physX(), req.physY()));
			} catch (final RuntimeException e) {
				req.out().completeExceptionally(e);
			}
		}
	}

	private void processPendingSnapshots() {
		for (int i = 0; i < pendingSnapshots.size(); i++) {
			final ViewportCommand.RequestSnapshot req = pendingSnapshots.get(i);
			if (req.bgraOut() == null || req.bgraOut().isDone()) continue;
			try {
				req.bgraOut().complete(renderGraph.handleSnapshot(renderContext, req.width(), req.height()));
			} catch (final RuntimeException e) {
				req.bgraOut().completeExceptionally(e);
			}
		}
	}

	private void completeEmptyRequests() {
		for (int i = 0; i < pendingPicks.size(); i++) {
			final ViewportCommand.RequestPick req = pendingPicks.get(i);
			if (req.out() != null) {
				req.out().complete(NO_HIT);
			}
		}
		for (int i = 0; i < pendingSnapshots.size(); i++) {
			final ViewportCommand.RequestSnapshot req = pendingSnapshots.get(i);
			if (req.bgraOut() != null) {
				req.bgraOut().complete(null);
			}
		}
	}

	private void failPendingRequests(final Throwable error) {
		for (int i = 0; i < pendingPicks.size(); i++) {
			final ViewportCommand.RequestPick req = pendingPicks.get(i);
			if (req.out() != null && !req.out().isDone()) {
				req.out().completeExceptionally(error);
			}
		}
		for (int i = 0; i < pendingSnapshots.size(); i++) {
			final ViewportCommand.RequestSnapshot req = pendingSnapshots.get(i);
			if (req.bgraOut() != null && !req.bgraOut().isDone()) {
				req.bgraOut().completeExceptionally(error);
			}
		}
	}

	private void cancelAllQueuedCommands() {
		ViewportCommand cmd;
		while ((cmd = commands.poll()) != null) {
			if (isUrgentCommand(cmd)) {
				pendingUrgentCommands.decrementAndGet();
			}
			cancelCommand(cmd);
		}
	}

	private static void cancelCommand(final ViewportCommand cmd) {
		final CancellationException ex = new CancellationException("GL4Engine disposed");
		if (cmd instanceof ViewportCommand.RequestPick pick && pick.out() != null && !pick.out().isDone()) {
			pick.out().completeExceptionally(ex);
		} else if (cmd instanceof ViewportCommand.RequestSnapshot snap && snap.bgraOut() != null
				&& !snap.bgraOut().isDone()) {
			snap.bgraOut().completeExceptionally(ex);
		}
	}

	// -------------------------------------------------------------------------
	// Camera & matrix computation (matches legacy OpenGL.updatePerspective)
	// -------------------------------------------------------------------------

	private CameraState effectiveCamera(final FrameDescriptor frame) {
		final CameraState existing = cameraState;
		if (existing != null) return existing;

		final float w = frame != null && frame.worldWidth() > 0f ? frame.worldWidth() : 100f;
		final float h = frame != null && frame.worldHeight() > 0f ? frame.worldHeight() : 100f;
		final float maxDim = frame != null && frame.maxEnvDim() > 0f ? frame.maxEnvDim() : Math.max(w, h);
		final float cx = w * 0.5f;
		final float cy = -h * 0.5f;
		return new CameraState(cx, cy, maxDim * 1.5f, cx, cy, 0f, 0f, 1f, 0f, 45f, maxDim / 100f, maxDim * 100f,
				frame != null && frame.ortho(), 1f, 1f, false, 0f, 0f, 0f, 1f, cx, cy, 0f);
	}

	private void updateMatricesAndSnapshot(final CameraState cam, final FrameDescriptor frame) {
		final int lw = Math.max(1, logicalW > 0 ? logicalW : physW);
		final int lh = Math.max(1, logicalH > 0 ? logicalH : physH);
		final double aspect = (double) lw / lh;
		final float maxDim = frame != null && frame.maxEnvDim() > 0f ? frame.maxEnvDim() : 100f;
		final float worldW = frame != null && frame.worldWidth() > 0f ? frame.worldWidth() : maxDim;
		final float worldH = frame != null && frame.worldHeight() > 0f ? frame.worldHeight() : maxDim;
		final float resizeScale = cam.resizeScaleFactor() > 0f ? cam.resizeScaleFactor() : 1f;

		double zNear = cam.zNear() > 0f ? cam.zNear() : maxDim / 100.0;
		double zFar = cam.zFar() > 0f ? cam.zFar() : maxDim * 100.0;
		if (zFar <= zNear) {
			zFar = zNear + maxDim * 10.0;
		}
		// Keep zFar/zNear bounded so 24-bit depth avoids back-face wins (#973).
		zNear = Math.max(zNear, zFar / MAX_DEPTH_RANGE_RATIO);
		effectiveZNear = (float) zNear;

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
			projMat.setFrustum((float) -fW, (float) fW, (float) -fH, (float) fH, (float) zNear, (float) zFar);
		} else {
			// orthoZoom scales orthographic half-extents alongside resizeScaleFactor (1.0 matches OpenGL.updatePerspective).
			final double orthoScale = resizeScale * (cam.orthoZoom() > 0f ? cam.orthoZoom() : 1f);
			if (aspect >= 1.0) {
				projMat.setOrtho((float) (-maxDim * aspect * orthoScale), (float) (maxDim * aspect * orthoScale),
						(float) (-maxDim * orthoScale), (float) (maxDim * orthoScale), -maxDim * 10f, maxDim * 10f);
			} else {
				projMat.setOrtho((float) (-maxDim * orthoScale), (float) (maxDim * orthoScale),
						(float) (-maxDim / aspect * orthoScale), (float) (maxDim / aspect * orthoScale), -maxDim * 10f,
						maxDim * 10f);
			}
		}

		viewMat.setLookAt(cam.eyeX(), cam.eyeY(), cam.eyeZ(), cam.targetX(), cam.targetY(), cam.targetZ(), cam.upX(),
				cam.upY(), cam.upZ());
		if (cam.hasModelRotation() && cam.rotAngleDeg() != 0f) {
			viewMat.translate(cam.rotCenterX(), cam.rotCenterY(), cam.rotCenterZ());
			float ax = cam.rotAxisX();
			float ay = cam.rotAxisY();
			float az = cam.rotAxisZ();
			final float lenSq = ax * ax + ay * ay + az * az;
			if (lenSq > 1e-12f && Float.isFinite(lenSq)) {
				final float inv = (float) (1.0 / Math.sqrt(lenSq));
				viewMat.rotate((float) Math.toRadians(cam.rotAngleDeg()), ax * inv, ay * inv, az * inv);
			}
			viewMat.translate(-cam.rotCenterX(), -cam.rotCenterY(), -cam.rotCenterZ());
		}

		viewProjMat.set(projMat).mul(viewMat);
		if (Math.abs(viewProjMat.determinant()) > 1e-18f) {
			invViewProjMat.set(viewProjMat).invert();
		} else {
			invViewProjMat.identity();
		}

		final float rightX = viewMat.m00();
		final float rightY = viewMat.m10();
		final float rightZ = viewMat.m20();
		final float upX = viewMat.m01();
		final float upY = viewMat.m11();
		final float upZ = viewMat.m21();
		final float orientX = -viewMat.m02();
		final float orientY = -viewMat.m12();
		final float orientZ = -viewMat.m22();

		// Compute visible bounds on the z = 0 world plane from the four NDC corners.
		float visMinX = Float.POSITIVE_INFINITY;
		float visMinY = Float.POSITIVE_INFINITY;
		float visMaxX = Float.NEGATIVE_INFINITY;
		float visMaxY = Float.NEGATIVE_INFINITY;
		boolean anyCorner = false;
		for (int c = 0; c < 4; c++) {
			final float ndcX = (c & 1) == 0 ? -1f : 1f;
			final float ndcY = (c & 2) == 0 ? -1f : 1f;
			invViewProjMat.transformProject(ndcX, ndcY, -1f, scratchNear);
			invViewProjMat.transformProject(ndcX, ndcY, 1f, scratchFar);
			final float dz = scratchFar.z - scratchNear.z;
			if (Math.abs(dz) > 1e-6f && Float.isFinite(dz)) {
				final float t = -scratchNear.z / dz;
				final float wx = scratchNear.x + t * (scratchFar.x - scratchNear.x);
				final float wy = scratchNear.y + t * (scratchFar.y - scratchNear.y);
				if (Float.isFinite(wx) && Float.isFinite(wy)) {
					if (wx < visMinX) visMinX = wx;
					if (wx > visMaxX) visMaxX = wx;
					if (wy < visMinY) visMinY = wy;
					if (wy > visMaxY) visMaxY = wy;
					anyCorner = true;
				}
			}
		}
		if (!anyCorner) {
			visMinX = 0f;
			visMinY = -worldH;
			visMaxX = worldW;
			visMaxY = 0f;
		}

		// Estimate logical pixels per world unit along world +X and -Y axes.
		float xRatio = worldW > 0f ? lw / worldW : 1f;
		float yRatio = worldH > 0f ? lh / worldH : 1f;
		viewProjMat.transform(scratchClip0.set(0f, 0f, 0f, 1f));
		if (scratchClip0.w > 1e-5f) {
			final float ox = (scratchClip0.x / scratchClip0.w + 1f) * 0.5f * lw;
			final float oy = (1f - scratchClip0.y / scratchClip0.w) * 0.5f * lh;
			if (worldW > 0f) {
				viewProjMat.transform(scratchClip1.set(worldW, 0f, 0f, 1f));
				if (scratchClip1.w > 1e-5f) {
					final float px = (scratchClip1.x / scratchClip1.w + 1f) * 0.5f * lw;
					final float py = (1f - scratchClip1.y / scratchClip1.w) * 0.5f * lh;
					final float rx = (float) Math.hypot(px - ox, py - oy) / worldW;
					if (Float.isFinite(rx) && rx > 0f) xRatio = rx;
				}
			}
			if (worldH > 0f) {
				viewProjMat.transform(scratchClip1.set(0f, -worldH, 0f, 1f));
				if (scratchClip1.w > 1e-5f) {
					final float px = (scratchClip1.x / scratchClip1.w + 1f) * 0.5f * lw;
					final float py = (1f - scratchClip1.y / scratchClip1.w) * 0.5f * lh;
					final float ry = (float) Math.hypot(px - ox, py - oy) / worldH;
					if (Float.isFinite(ry) && ry > 0f) yRatio = ry;
				}
			}
		}

		final float[] view16 = new float[16];
		final float[] proj16 = new float[16];
		final float[] vp16 = new float[16];
		final float[] invVp16 = new float[16];
		viewMat.get(view16);
		projMat.get(proj16);
		viewProjMat.get(vp16);
		invViewProjMat.get(invVp16);

		final CameraSnapshot snap = new CameraSnapshot(cam.eyeX(), cam.eyeY(), cam.eyeZ(), cam.targetX(), cam.targetY(),
				cam.targetZ(), upX, upY, upZ, rightX, rightY, rightZ, orientX, orientY, orientZ, lw, lh, physW, physH,
				xRatio, yRatio, view16, proj16, vp16, invVp16, visMinX, visMinY, visMaxX, visMaxY);
		cameraSnapshot = snap;
		final Consumer<CameraSnapshot> listener = cameraSnapshotListener;
		if (listener != null) {
			listener.accept(snap);
		}
	}
}
