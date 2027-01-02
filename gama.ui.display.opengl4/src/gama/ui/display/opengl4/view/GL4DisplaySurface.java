/*******************************************************************************************************
 *
 * GL4DisplaySurface.java, in gama.ui.display.opengl4, is part of the source code of the GAMA modeling and
 * simulation platform (v.2025-03).
 *
 * (c) 2007-2026 UMI 209 UMMISCO IRD/SU & Partners (IRIT, MIAT, ESPACE-DEV, CTU)
 *
 * Visit https://github.com/gama-platform/gama for license information and contacts.
 *
 ********************************************************************************************************/
package gama.ui.display.opengl4.view;

import java.awt.Point;
import java.awt.Rectangle;
import java.awt.image.DataBufferInt;
import java.util.Collection;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CopyOnWriteArraySet;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicReference;

import org.eclipse.swt.SWT;
import org.eclipse.swt.events.MenuEvent;
import org.eclipse.swt.events.MenuListener;
import org.eclipse.swt.graphics.Image;
import org.eclipse.swt.widgets.Composite;
import org.eclipse.swt.widgets.Menu;

import gama.annotations.display;
import gama.annotations.doc;
import gama.api.GAMA;
import gama.api.kernel.agent.IAgent;
import gama.api.kernel.agent.IPopulation;
import gama.api.runtime.GeneralSynchronizer;
import gama.api.runtime.SystemInfo;
import gama.api.types.geometry.GamaPointFactory;
import gama.api.types.geometry.IPoint;
import gama.api.types.geometry.IShape;
import gama.api.ui.IOutput;
import gama.api.ui.displays.IDisplayData;
import gama.api.ui.displays.IDisplayData.Changes;
import gama.api.ui.displays.IDisplaySurface;
import gama.api.ui.displays.IGraphics;
import gama.api.ui.displays.IGraphicsScope;
import gama.api.ui.layers.IDrawingAttributes;
import gama.api.ui.layers.IEventLayerListener;
import gama.api.ui.layers.ILayer;
import gama.api.ui.layers.ILayerManager;
import gama.api.ui.layers.LayerCoordinates;
import gama.api.ui.layers.KeyCombination;
import gama.api.ui.layers.UserInputEvent;
import gama.api.utils.geometry.GamaEnvelopeFactory;
import gama.api.utils.geometry.IEnvelope;
import gama.api.utils.prefs.GamaPreferences;
import gama.core.outputs.display.LayerManager;
import gama.core.outputs.layers.OverlayLayer;
import gama.core.topology.filter.Different;
import gama.extension.image.GamaImage;
import gama.ui.display.opengl4.gpu.GL4Diagnostics;
import gama.ui.display.opengl4.producer.GL4Graphics;
import gama.ui.display.opengl4.producer.PickTable;
import gama.ui.display.opengl4.protocol.CameraSnapshot;
import gama.ui.display.opengl4.protocol.EffectSettings;
import gama.ui.display.opengl4.protocol.PickResult;
import gama.ui.display.opengl4.protocol.SceneMailbox;
import gama.ui.display.opengl4.protocol.ViewportCommand;
import gama.ui.display.opengl4.renderer.GL4Engine;
import gama.ui.experiment.menus.AgentsMenu;
import gama.ui.experiment.views.displays.DisplaySurfaceMenu;
import gama.ui.shared.resources.GamaIcon;
import gama.ui.shared.resources.IGamaIcons;
import gama.ui.shared.utils.DPIHelper;
import gama.ui.shared.utils.LaunchingOverlay;
import gama.ui.shared.utils.WorkbenchHelper;

/**
 * Standalone {@link IDisplaySurface.OpenGL} implementation wiring {@link GL4Graphics} (producer), {@link SceneMailbox},
 * {@link GL4Engine} (pure-GPU consumer), {@link GL4Canvas} (SWT/NEWT host), and {@link GL4CameraController}.
 */
@display (
		value = { "opengl", "3d", "3D", "opengl4" },
		viewId = GL4DisplayView.ID,
		is3D = true)
@doc ("Displays that use the OpenGL 4 core-profile renderer to display their layers in 3D")
public class GL4DisplaySurface implements IDisplaySurface.OpenGL {

	private static final long SNAPSHOT_TIMEOUT_SECONDS = 5L;
	private static final long PICK_TIMEOUT_SECONDS = 2L;
	private static final int ADAPTIVE_MAX_HZ = 60;
	private static final int ADAPTIVE_MIN_HZ = 10;
	private static final long MAX_ADAPTIVE_ENCODE_INTERVAL_NANOS = 1_000_000_000L / ADAPTIVE_MIN_HZ;
	/** Target ~10% max simulation-thread CPU budget for unsynchronized encoding: 1 / (1 + 9) = 10%. */
	private static final long ENCODE_OVERHEAD_MULTIPLIER = 9L;
	/** Keep GPU frame duty cycle around <= 50% so rendering does not contend with fast simulations. */
	private static final long GPU_HEADROOM_MULTIPLIER = 2L;

	private final IOutput.Display output;
	private final LayerManager layerManager;
	private final Composite parent;
	private final Set<IEventLayerListener> listeners = new CopyOnWriteArraySet<>();

	private final SceneMailbox mailbox;
	private final GL4Diagnostics diagnostics;
	private final GL4Graphics graphics;
	private final GL4Engine engine;
	private final GL4Canvas canvas;
	private final GL4CameraController cameraController;
	private final GL4Chart3DController chart3DController;

	private final AtomicBoolean alreadyUpdating = new AtomicBoolean();
	private final AtomicBoolean retryPending = new AtomicBoolean();
	private final AtomicReference<GeneralSynchronizer> pendingRetrySynchronizer = new AtomicReference<>();
	private final AtomicBoolean throttledUpdatePending = new AtomicBoolean();
	private final AtomicBoolean throttledCatchupScheduled = new AtomicBoolean();
	private final AtomicBoolean screenResizeRedrawScheduled = new AtomicBoolean();
	private final AtomicBoolean visibleRegionsDirty = new AtomicBoolean();
	private volatile long lastEncodeEndNanos;
	private volatile long encodeEmaNanos;
	private volatile CameraSnapshot lastCameraSnapshot;
	private volatile int lastEncodedViewW;
	private volatile int lastEncodedViewH;

	private IGraphicsScope scope;
	private volatile DisplaySurfaceMenu menuManager;
	private boolean zoomFit = true;
	private boolean scaleLocked;
	private int scaleLockReferenceDimension;
	private volatile boolean disposed;

	private volatile IPoint worldPosition;
	private volatile IPoint windowPosition = GamaPointFactory.create();

	/**
	 * Creates a standalone OpenGL 4.1 display surface backed by {@link GL4Graphics} and {@link GL4Engine}.
	 */
	public GL4DisplaySurface(final IOutput.Display output, final Object parent) {
		this.output = output;
		this.parent = (Composite) parent;
		this.output.getData().addListener(this);
		this.output.setSurface(this);
		setDisplayScope(this.output.getScope().copyForGraphics("in opengl4 display"));

		this.layerManager = new LayerManager(this, output);
		// Displays containing only non-proportional layers (e.g. charts) hide axes; empty displays keep them (#809).
		if (!layerManager.getItems().isEmpty() && !layerManager.stayProportional()) {
			output.getData().setDrawEnv(false);
		}

		this.mailbox = new SceneMailbox();
		this.diagnostics = new GL4Diagnostics();
		this.graphics = new GL4Graphics(mailbox, diagnostics);
		this.graphics.setDisplaySurface(this);
		// Attach graphics to the surface scope (matching JOGLRenderer) so #camera_up/#camera_right/#camera_orientation
		// work when evaluated from simulation reflexes outside a display drawing pass.
		if (this.scope != null) {
			this.scope.setGraphics(this.graphics);
		}

		this.engine = new GL4Engine(mailbox, diagnostics);
		this.engine.setDisplayName(output.getTitle());
		this.engine.setCameraSnapshotListener(snap -> {
			graphics.updateCameraSnapshot(snap);
			final CameraSnapshot prev = lastCameraSnapshot;
			lastCameraSnapshot = snap;
			if (prev == null || snap == null || prev.visMinX() != snap.visMinX() || prev.visMinY() != snap.visMinY()
					|| prev.visMaxX() != snap.visMaxX() || prev.visMaxY() != snap.visMaxY()) {
				visibleRegionsDirty.set(true);
			}
			// Screen-coordinate layers (native vector charts, overlays) bake layout to logical viewport pixels at
			// encode time; re-encode once on the UI thread when resized while paused (including post-init view layout).
			if (snap != null && lastEncodedViewW > 0 && lastEncodedViewH > 0
					&& (snap.logicalWidth() != lastEncodedViewW || snap.logicalHeight() != lastEncodedViewH)) {
				schedulePausedScreenResizeRedraw();
			}
		});
		this.engine.setOnSceneConsumedListener(this::onSceneConsumed);

		this.canvas = new GL4Canvas(this.parent, output.getData(), engine, output.getTitle(),
				!LaunchingOverlay.isLaunchOverlayVisible());
		this.cameraController = new GL4CameraController(output.getData(), engine, canvas, this::zoomFit,
				this::isArrowRedefined, this::isEscRedefined, this::isOverDisplayControl, this::selectionIn);
		this.chart3DController = new GL4Chart3DController(engine, canvas);
		this.cameraController.setChart3DController(chart3DController);
		this.graphics.setChart3DController(chart3DController);
		this.graphics.setSurfaceStateProvider(cameraController::getOverlayState);
		this.canvas.setBeforeFrameCallback(() -> {
			cameraController.tickAnimation();
			chart3DController.tickAnimation();
		});
		this.canvas.setWorkCheckers(this::hasPendingAnimatorWork, engine::hasUrgentWork);
		this.mailbox.setOnPublishListener(canvas::requestFrame);
		this.cameraController.hook();
		this.canvas.startAnimator();
	}

	/** Returns the standalone SWT/NEWT OpenGL 4.1 canvas. */
	public GL4Canvas getCanvas() { return canvas; }

	/** Returns the pure-GPU rendering engine. */
	public GL4Engine getEngine() { return engine; }

	/** Returns the pure-data scene producer. */
	public GL4Graphics getGraphics() { return graphics; }

	/** Returns the interactive camera/ROI/keystone controller. */
	public GL4CameraController getCameraController() { return cameraController; }

	/** Returns the active OpenGL4 {@link EffectSettings} (runtime override if set, otherwise facets + preferences). */
	public EffectSettings getEffectSettings() { return graphics.getEffectSettings(); }

	/**
	 * Toggles a single effect from the toolbar dropdown: first tries to propagate the toggle back to any writable GAML
	 * variable controlling that facet (keeping overlay UI switches synchronized); otherwise applies a sparse per-effect
	 * override without freezing unrelated GAML-driven effects.
	 */
	public void toggleEffect(final String effectKey, final boolean nextEnabled,
			final java.util.function.UnaryOperator<GL4Graphics.EffectOverrides> clearThisOverride,
			final java.util.function.UnaryOperator<GL4Graphics.EffectOverrides> applyOverride) {
		if (disposed) return;
		if (output != null && output.syncEffectToggle(effectKey, nextEnabled)) {
			if (clearThisOverride != null) {
				graphics.updateEffectOverrides(clearThisOverride);
			}
			canvas.requestFrame();
			return;
		}
		graphics.updateEffectOverrides(applyOverride);
		if (GAMA.isPaused() || (getScope() != null && getScope().isPaused()) || isAnimatorPaused()) {
			updateDisplay(true);
		} else {
			canvas.requestFrame();
		}
	}

	/** Clears all sparse toolbar overrides so every effect follows GAML facets and preferences. */
	public void resetEffectOverrides() {
		if (disposed) return;
		graphics.clearEffectOverrides();
		if (GAMA.isPaused() || (getScope() != null && getScope().isPaused()) || isAnimatorPaused()) {
			updateDisplay(true);
		} else {
			canvas.requestFrame();
		}
	}

	@Override
	public void setMenuManager(final Object menuManager) { this.menuManager = (DisplaySurfaceMenu) menuManager; }

	// -------------------------------------------------------------------------
	// Frame updates & lifecycle
	// -------------------------------------------------------------------------

	@Override
	public void updateDisplay(final boolean force, final GeneralSynchronizer synchronizer) {
		if (disposed) {
			if (synchronizer != null) {
				synchronizer.release();
			}
			return;
		}
		// Unsynchronized backpressure: skip re-encoding on the simulation thread while a SceneDelta is still queued or
		// actively rendering on the GL thread, or within the adaptive display refresh window (matching monitor cadence
		// instead of re-encoding on every 2 ms simulation step when GL4Animator runs uncapped at hundreds of FPS).
		final boolean canThrottle = !force && synchronizer == null && !GAMA.isSynchronized() && !GAMA.isPaused()
				&& !output.getData().isAutosave() && engine.hasDrawnOnce();
		if (canThrottle) {
			if (mailbox.hasPending() || engine.isDeltaInFlight()) {
				throttledUpdatePending.set(true);
				return;
			}
			final long lastEnd = lastEncodeEndNanos;
			if (lastEnd != 0L && System.nanoTime() - lastEnd < computeMinUnsyncEncodeIntervalNanos()) {
				throttledUpdatePending.set(true);
				return;
			}
		}
		boolean ownsLock = alreadyUpdating.compareAndSet(false, true);
		GeneralSynchronizer currentSync = synchronizer;
		if (!ownsLock) {
			// Store the synchronizer before setting retryPending so a draining worker never observes retryPending=true
			// with a null synchronizer.
			final GeneralSynchronizer superseded = pendingRetrySynchronizer.getAndSet(synchronizer);
			if (superseded != null && superseded != synchronizer) {
				superseded.release();
			}
			retryPending.set(true);
			if (disposed) {
				retryPending.set(false);
				final GeneralSynchronizer pending = pendingRetrySynchronizer.getAndSet(null);
				if (pending != null) {
					pending.release();
				}
				return;
			}
			// Re-check ownership in case the active updater exited between the initial CAS and retryPending.set(true).
			ownsLock = claimPendingRetry();
			if (!ownsLock) {
				if (force || isAnimatorPaused()) {
					canvas.requestFrame();
				}
				return;
			}
			currentSync = pendingRetrySynchronizer.getAndSet(null);
		}

		boolean normalExit = false;
		try {
			while (!disposed) {
				try {
					throttledUpdatePending.set(false);
					if (visibleRegionsDirty.getAndSet(false)) {
						invalidateVisibleRegions();
					}
					// Normal simulation updates (force == false) already ran refreshDynamicData() in
					// LayeredDisplayOutput.update()/triggerUpdate(); only re-refresh on direct forced redraws so
					// dynamic lights/cameras/rotations are not evaluated twice per cycle.
					if (force) {
						output.refreshDynamicData();
					}
					cameraController.setResizeScaleFactor(getResizeScaleFactor(getWidth(), getHeight()));
					cameraController.syncFromData();
					graphics.setSynchronizer(currentSync);
					lastEncodedViewW = graphics.getViewWidth();
					lastEncodedViewH = graphics.getViewHeight();
					final long encodeStart = System.nanoTime();
					layerManager.drawLayersOn(graphics);
					final long encodeEnd = System.nanoTime();
					final long encodeDuration = encodeEnd - encodeStart;
					final long prevEma = encodeEmaNanos;
					encodeEmaNanos = prevEma == 0L ? encodeDuration : (prevEma * 3L + encodeDuration) >>> 2;
					lastEncodeEndNanos = encodeEnd;
					if (force || isAnimatorPaused()) {
						canvas.requestFrame();
					}
				} finally {
					graphics.releaseUnclaimedSynchronizer(currentSync);
					currentSync = null;
				}

				if (retryPending.getAndSet(false)) {
					currentSync = pendingRetrySynchronizer.getAndSet(null);
				} else {
					alreadyUpdating.set(false);
					ownsLock = false;
					if (!claimPendingRetry()) {
						normalExit = true;
						return;
					}
					ownsLock = true;
					currentSync = pendingRetrySynchronizer.getAndSet(null);
				}
			}
			normalExit = true;
		} finally {
			if (currentSync != null) {
				currentSync.release();
			}
			if (disposed || !normalExit) {
				retryPending.set(false);
				final GeneralSynchronizer leftover = pendingRetrySynchronizer.getAndSet(null);
				if (leftover != null) {
					leftover.release();
				}
			}
			if (ownsLock) {
				alreadyUpdating.set(false);
			}
		}
	}

	private long computeMinUnsyncEncodeIntervalNanos() {
		final boolean capped = Boolean.TRUE.equals(GamaPreferences.Displays.OPENGL_CAP_FPS.getValue());
		final int ceilingHz;
		if (capped) {
			final Integer prefFps = GamaPreferences.Displays.OPENGL_FPS.getValue();
			ceilingHz = Math.clamp(prefFps != null ? prefFps : ADAPTIVE_MAX_HZ, 1, ADAPTIVE_MAX_HZ);
		} else {
			ceilingHz = ADAPTIVE_MAX_HZ;
		}
		final long ceilingInterval = 1_000_000_000L / ceilingHz;
		// Adapt unsynchronized publish rate to both simulation-thread encode cost (~10% CPU budget) and GPU frame
		// duration (<=50% GPU duty cycle), clamped to a 10 Hz floor unless the user explicitly caps lower.
		final long encodeBudgetInterval = encodeEmaNanos * ENCODE_OVERHEAD_MULTIPLIER;
		final long gpuBudgetInterval = engine.getRenderEmaNanos() * GPU_HEADROOM_MULTIPLIER;
		final long adaptiveInterval = Math.min(Math.max(encodeBudgetInterval, gpuBudgetInterval),
				MAX_ADAPTIVE_ENCODE_INTERVAL_NANOS);
		return Math.max(ceilingInterval, adaptiveInterval);
	}

	/**
	 * Queried by {@link GL4Animator} before parking; also triggers a catch-up redraw if a time-throttled update was
	 * skipped right before the simulation paused while no frame was in flight.
	 */
	private boolean hasPendingAnimatorWork() {
		if (disposed) return false;
		if (engine.hasPendingWork() || cameraController.isAnimating() || chart3DController.isAnimating()) return true;
		if (throttledUpdatePending.get() && (GAMA.isPaused() || output.isPaused())) {
			onSceneConsumed();
		}
		return false;
	}

	/**
	 * Schedules a single catch-up redraw on the UI thread if an update was throttled right before the simulation or
	 * output paused, ensuring the final paused state is always displayed without running scene encoding on the GL thread.
	 */
	private void schedulePausedScreenResizeRedraw() {
		if (disposed || (!GAMA.isPaused() && !output.isPaused()) || !hasScreenCoordinateLayer()) return;
		if (!screenResizeRedrawScheduled.compareAndSet(false, true)) return;
		WorkbenchHelper.asyncRun(() -> {
			screenResizeRedrawScheduled.set(false);
			if (disposed || (!GAMA.isPaused() && !output.isPaused()) || !hasScreenCoordinateLayer()) return;
			final CameraSnapshot snap = lastCameraSnapshot;
			if (snap != null && (snap.logicalWidth() != lastEncodedViewW || snap.logicalHeight() != lastEncodedViewH)) {
				if (layerManager != null) {
					for (final ILayer layer : layerManager.getItems()) {
						if (layer != null && layer.getData() != null
								&& layer.getData().getCoordinates() == LayerCoordinates.SCREEN) {
							layer.forceRedrawingOnce();
						}
					}
				}
				updateDisplay(true);
			}
		});
	}

	private boolean hasScreenCoordinateLayer() {
		if (layerManager == null) return false;
		for (final ILayer layer : layerManager.getItems()) {
			if (layer != null && layer.getData() != null
					&& layer.getData().getCoordinates() == LayerCoordinates.SCREEN) {
				return true;
			}
		}
		return false;
	}

	private void onSceneConsumed() {
		if (disposed || !throttledUpdatePending.get() || mailbox.hasPending() || engine.isDeltaInFlight()) return;
		if (!GAMA.isPaused() && !output.isPaused()) return;
		if (!throttledCatchupScheduled.compareAndSet(false, true)) return;
		WorkbenchHelper.asyncRun(() -> {
			throttledCatchupScheduled.set(false);
			if (disposed || (!GAMA.isPaused() && !output.isPaused())) return;
			if (throttledUpdatePending.compareAndSet(true, false)) {
				updateDisplay(true);
			}
		});
	}

	private boolean claimPendingRetry() {
		while (retryPending.get()) {
			if (disposed) {
				retryPending.set(false);
				final GeneralSynchronizer leftover = pendingRetrySynchronizer.getAndSet(null);
				if (leftover != null) {
					leftover.release();
				}
				return false;
			}
			if (!alreadyUpdating.compareAndSet(false, true)) return false;
			if (retryPending.getAndSet(false)) return true;
			alreadyUpdating.set(false);
		}
		return false;
	}

	@Override
	public void layersChanged() {
		// Retain static layer GPU allocations on visibility/property changes (O(1) toggle).
		invalidateVisibleRegions();
		if (isAnimatorPaused() && !disposed) {
			updateDisplay(true);
		}
	}

	@Override
	public void outputReloaded() {
		setDisplayScope(output.getScope().copyForGraphics("in opengl4 display"));
		if (!GamaPreferences.Runtime.ERRORS_IN_DISPLAYS.getValue() && getScope() != null) {
			getScope().disableErrorReporting();
		}
		graphics.markReload();
		lastEncodeEndNanos = 0L;
		encodeEmaNanos = 0L;
		layerManager.outputChanged();
		if (zoomFit) {
			zoomFit();
		}
		canvas.requestFrame();
	}

	@Override
	public void runAndUpdate(final Runnable r) {
		r.run();
		if (getScope() != null && getScope().isPaused()) {
			updateDisplay(true);
		}
		canvas.requestFrame();
	}

	@Override
	public void dispose() {
		if (disposed) return;
		disposed = true;
		mailbox.setOnPublishListener(null);
		output.getData().removeListener(this);
		retryPending.set(false);
		final GeneralSynchronizer pending = pendingRetrySynchronizer.getAndSet(null);
		if (pending != null) {
			pending.release();
		}
		cameraController.dispose();
		if (layerManager != null) {
			layerManager.dispose();
		}
		graphics.dispose();
		canvas.disposeNativePeer();
		menuManager = null;
		listeners.clear();
		GAMA.releaseScope(getScope());
		setDisplayScope(null);
	}

	protected void setDisplayScope(final IGraphicsScope scope) {
		if (this.scope != null) {
			GAMA.releaseScope(this.scope);
		}
		this.scope = scope;
		if (this.scope != null && this.graphics != null) {
			this.scope.setGraphics(this.graphics);
		}
	}

	// -------------------------------------------------------------------------
	// Snapshot readback
	// -------------------------------------------------------------------------

	@Override
	public GamaImage getImage(final int desiredWidth, final int desiredHeight) {
		if (disposed || desiredWidth <= 0 || desiredHeight <= 0 || !engine.hasDrawnOnce()) return null;
		final int expectedPixels;
		try {
			expectedPixels = Math.multiplyExact(desiredWidth, desiredHeight);
		} catch (final ArithmeticException e) {
			return null;
		}
		final GL4Animator animator = canvas.getAnimator();
		if (animator != null && Thread.currentThread() == animator.getThread()) return null;

		final CompletableFuture<int[]> future = new CompletableFuture<>();
		engine.enqueueCommand(new ViewportCommand.RequestSnapshot(desiredWidth, desiredHeight, future));
		canvas.requestFrame();

		final int[] bgra;
		try {
			bgra = future.get(SNAPSHOT_TIMEOUT_SECONDS, TimeUnit.SECONDS);
		} catch (final InterruptedException e) {
			Thread.currentThread().interrupt();
			return null;
		} catch (final ExecutionException | TimeoutException e) {
			return null;
		}
		if (bgra == null || bgra.length < expectedPixels) return null;

		// Packed BGRA byte order on little-endian matches BufferedImage.TYPE_INT_ARGB word layout (0xAARRGGBB).
		final GamaImage image = GamaImage.ofDimensions(desiredWidth, desiredHeight, true);
		final int[] pixels = ((DataBufferInt) image.getRaster().getDataBuffer()).getData();
		System.arraycopy(bgra, 0, pixels, 0, Math.min(pixels.length, bgra.length));
		return image;
	}

	// -------------------------------------------------------------------------
	// Camera, zoom, and scale lock
	// -------------------------------------------------------------------------

	@Override
	public void zoomIn() {
		if (output.getData().isCameraLocked() || output.getData().isCameraDynamic()) return;
		cameraController.zoom(true);
		invalidateVisibleRegions();
	}

	@Override
	public void zoomOut() {
		if (output.getData().isCameraLocked() || output.getData().isCameraDynamic()) return;
		cameraController.zoom(false);
		invalidateVisibleRegions();
	}

	@Override
	public void zoomFit() {
		cameraController.initialize();
		output.getData().resetRotation();
		output.getData().setZoomLevel(cameraController.zoomLevel(), true);
		zoomFit = true;
		invalidateVisibleRegions();
	}

	@Override
	public void toggleLock() { cameraController.toggleCameraLock(); }

	public synchronized boolean isScaleLocked() { return scaleLocked; }

	public synchronized void toggleScaleLock() {
		scaleLocked = !scaleLocked;
		scaleLockReferenceDimension = scaleLocked ? Math.min(getWidth(), getHeight()) : 0;
		cameraController.setResizeScaleFactor(getResizeScaleFactor(getWidth(), getHeight()));
	}

	public synchronized double getResizeScaleFactor(final int width, final int height) {
		if (!scaleLocked) return 1d;
		int referenceDimension = scaleLockReferenceDimension;
		if (referenceDimension <= 0) {
			referenceDimension = Math.min(width, height);
			if (referenceDimension <= 0) return 1d;
			scaleLockReferenceDimension = referenceDimension;
		}
		return (double) Math.min(width, height) / referenceDimension;
	}

	@Override
	public void focusOn(final IShape geometry) {
		if (geometry == null) return;
		cameraController.zoomFocus(geometry.getEnvelope().yNegated());
		invalidateVisibleRegions();
	}

	@Override
	public double getZoomLevel() {
		if (output.getData().getZoomLevel() == null) {
			output.getData().setZoomLevel(cameraController.zoomLevel(), true);
		}
		return output.getData().getZoomLevel();
	}

	@Override
	public void changed(final Changes property, final Object value) {
		if (disposed || property != Changes.ZOOM || !(value instanceof Double level)) return;
		cameraController.zoom(level);
		invalidateVisibleRegions();
	}

	// -------------------------------------------------------------------------
	// Dimensions & coordinate mapping
	// -------------------------------------------------------------------------

	@Override
	public int getWidth() {
		final CameraSnapshot snap = engine.getCameraSnapshot();
		if (snap != null && snap.logicalWidth() > 0) return snap.logicalWidth();
		return canvas.getLogicalDimensions()[0];
	}

	@Override
	public int getHeight() {
		final CameraSnapshot snap = engine.getCameraSnapshot();
		if (snap != null && snap.logicalHeight() > 0) return snap.logicalHeight();
		return canvas.getLogicalDimensions()[1];
	}

	@Override
	public double getEnvWidth() { return output.getData().getEnvWidth(); }

	@Override
	public double getEnvHeight() { return output.getData().getEnvHeight(); }

	@Override
	public double getDisplayWidth() { return graphics.getDisplayWidth(); }

	@Override
	public double getDisplayHeight() { return graphics.getDisplayHeight(); }

	@Override
	public IPoint getModelCoordinates() { return worldPosition; }

	@Override
	public IPoint getWindowCoordinates() { return windowPosition; }

	@Override
	public gama.api.ui.layers.IDisplayControlLayer getControlLayer() {
		final gama.api.ui.layers.IDisplayControlLayer delegate = layerManager.getControlLayer();
		if (delegate == null || chart3DController == null) return delegate;
		// Yield 3D chart plot interiors to GL4Chart3DController so orbit drags and view-preset toolbar clicks are not
		// stolen by ScreenLayerDragController, while keeping title-bar dragging and corner resizing active outside.
		return new gama.api.ui.layers.IDisplayControlLayer() {

			@Override
			public boolean containsControl(final int x, final int y) {
				if (!delegate.isControlCaptured() && chart3DController.isPointInChart3D(x, y)) return false;
				return delegate.containsControl(x, y);
			}

			@Override
			public boolean isControlCaptured() {
				return delegate.isControlCaptured();
			}

			@Override
			public boolean controlMouseDown(final int x, final int y, final int button) {
				if (!delegate.isControlCaptured() && chart3DController.isPointInChart3D(x, y)) return false;
				return delegate.controlMouseDown(x, y, button);
			}

			@Override
			public boolean controlMouseMove(final int x, final int y) {
				return delegate.controlMouseMove(x, y);
			}

			@Override
			public boolean controlMouseUp(final int x, final int y, final int button) {
				return delegate.controlMouseUp(x, y, button);
			}

			@Override
			public void cancelControlInteraction() {
				delegate.cancelControlInteraction();
			}
		};
	}

	@Override
	public void getModelCoordinatesInfo(final StringBuilder sb) {
		final String hover3D = chart3DController != null ? chart3DController.getLatestHoverText() : "";
		if (hover3D != null && !hover3D.isEmpty()) {
			sb.append(hover3D);
			return;
		}
		if (!getManager().isProvidingCoordinates() || !getManager().isProvidingWorldCoordinates()) {
			sb.append("No world coordinates");
			return;
		}
		final IPoint point = getModelCoordinates();
		final String x = point == null ? "N/A" : String.format("%5.2f", point.getX());
		final String y = point == null ? "N/A" : String.format("%5.2f", point.getY());
		sb.append(String.format("X%8s | Y%8s", x, y));
	}

	@Override
	public IPoint getModelCoordinatesFrom(final int xOnScreen, final int yOnScreen, final Point sizeInPixels,
			final Point positionInPixels) {
		final int[] phys = canvas.toPhysicalPixels(xOnScreen, yOnScreen);
		return cameraController.getWorldPositionFrom(phys[0], phys[1]).yNegated();
	}

	@Override
	public IEnvelope getVisibleRegionForLayer(final ILayer currentLayer) {
		if (currentLayer instanceof OverlayLayer) {
			return scope != null && scope.getSimulation() != null ? scope.getSimulation().getEnvelope() : null;
		}
		if (visibleRegionsDirty.getAndSet(false)) {
			invalidateVisibleRegions();
		}
		IEnvelope e = currentLayer.getData().getVisibleRegion();
		if (e == null) {
			final CameraSnapshot snap = engine.getCameraSnapshot();
			if (snap != null) {
				e = GamaEnvelopeFactory.of(snap.visMinX(), snap.visMaxX(), -snap.visMaxY(), -snap.visMinY(), 0d, 0d);
			} else {
				e = GamaEnvelopeFactory.create();
				e.expandToInclude(currentLayer.getModelCoordinatesFrom(0, 0, this));
				e.expandToInclude(currentLayer.getModelCoordinatesFrom(getWidth(), getHeight(), this));
			}
			currentLayer.getData().setVisibleRegion(e);
		}
		return e;
	}

	public void invalidateVisibleRegions() {
		for (final ILayer layer : layerManager.getItems()) {
			layer.getData().setVisibleRegion(null);
		}
	}

	// -------------------------------------------------------------------------
	// Picking, agent menus, and ROI selection
	// -------------------------------------------------------------------------

	@Override
	public Collection<IAgent> selectAgent(final int x, final int y) {
		final IPoint pp = getModelCoordinatesFrom(x, y, null, null);
		return scope.getRoot().getTopology().getNeighborsOf(scope, GamaPointFactory.create(pp.getX(), pp.getY()),
				output.getData().getMaxEnvDim() / 100d, Different.with());
	}

	@Override
	public void selectAgent(final IDrawingAttributes attributes) {
		if (disposed || menuManager == null) return;
		IAgent ag = null;
		boolean withHighlight = true;
		if (attributes != null) {
			if (attributes.getSpeciesName() != null) {
				withHighlight = false;
				final IPoint pressed = cameraController.getLastMousePressedPosition();
				final IPoint world = cameraController.getWorldPositionFrom(pressed.getX(), pressed.getY());
				final IPopulation<? extends IAgent> pop = scope.getRoot().getPopulationFor(attributes.getSpeciesName());
				if (pop != null) {
					ag = pop.getAgent(scope, GamaPointFactory.create(world.getX(), -world.getY()));
				}
			} else {
				ag = attributes.getAgentIdentifier();
			}
		}
		final int logicalX = (int) windowPosition.getX();
		final int logicalY = (int) windowPosition.getY();
		final int[] phys = canvas.toPhysicalPixels(logicalX, logicalY);
		openAgentMenu(logicalX, logicalY, cameraController.getForwardModelPositionFrom(phys[0], phys[1]), null, ag,
				withHighlight);
	}

	@Override
	public void selectAgentsAroundMouse() {
		if (disposed || menuManager == null) return;
		// Keystone editing handles clicks directly; ROI right-clicks already open the ROI menu via selectionIn.
		if (cameraController.isKeystoneMode()) return;
		final IPoint loc = windowPosition;
		final int logicalX = (int) loc.getX();
		final int logicalY = (int) loc.getY();
		final int[] phys = canvas.toPhysicalPixels(logicalX, logicalY);
		if (cameraController.isPointInsideROI(phys[0], phys[1])) return;

		final CompletableFuture<PickResult> future = new CompletableFuture<>();
		engine.enqueueCommand(new ViewportCommand.RequestPick(phys[0], phys[1], future));
		canvas.requestFrame();

		future.orTimeout(PICK_TIMEOUT_SECONDS, TimeUnit.SECONDS).whenComplete((pick, error) ->
				// Access scope, populations, and menuManager strictly on the SWT UI thread.
				WorkbenchHelper.asyncRun(() -> {
					if (disposed || menuManager == null) return;
					IAgent agent = null;
					ILayer pickedLayer = null;
					boolean withHighlight = true;
					if (error == null && pick != null && pick.hit() && pick.layerId() != PickResult.LAYER_NONE) {
						pickedLayer = graphics.resolveLayer(pick.layerId());
						if (pick.localPickId() > 0) {
							final PickTable.PickTarget target =
									graphics.resolvePick(pick.layerId(), pick.localPickId());
							if (target != null) {
								if (target.agent() != null) {
									agent = target.agent();
								} else if (target.speciesName() != null && scope != null && scope.getRoot() != null) {
									withHighlight = false;
									final IPopulation<? extends IAgent> pop =
											scope.getRoot().getPopulationFor(target.speciesName());
									if (pop != null) {
										agent = pop.getAgent(scope,
												GamaPointFactory.create(pick.worldX(), -pick.worldY()));
									}
								}
							}
						}
					}
					final IPoint forwardWorld = cameraController.getForwardModelPositionFrom(phys[0], phys[1]);
					openAgentMenu(logicalX, logicalY, forwardWorld, pickedLayer, agent, withHighlight);
				}));
	}

	private void openAgentMenu(final int logicalX, final int logicalY, final IPoint worldPos, final ILayer pickedLayer,
			final IAgent agent, final boolean withHighlight) {
		if (disposed || menuManager == null) return;
		final Runnable cleanup = agent != null ? () -> {} : () -> {
			if (!disposed) {
				updateDisplay(true);
			}
		};
		if (withHighlight) {
			menuManager.buildMenu(logicalX, logicalY, worldPos, pickedLayer, agent, cleanup,
					AgentsMenu.getHighlightActionFor(agent));
		} else {
			menuManager.buildMenu(logicalX, logicalY, worldPos, pickedLayer, agent, cleanup);
		}
	}

	@Override
	public void selectionIn(final IEnvelope env) {
		if (disposed || env == null) return;
		final IEnvelope region = GamaEnvelopeFactory.of(env);
		final IEnvelope envInWorld = GamaEnvelopeFactory.withYNegated(region);
		final IPoint location = windowPosition;
		final int x = (int) location.getX();
		final int y = (int) location.getY();
		WorkbenchHelper.asyncRun(() -> {
			if (disposed || menuManager == null || scope == null) return;
			final Collection<IAgent> agents = scope.getTopology().getSpatialIndex().allInEnvelope(scope,
					envInWorld.center(), envInWorld, new Different(), false);
			final String stickyLabel = cameraController.isStickyROI() ? "Hide region" : "Keep region visible";
			final Map<String, Runnable> actions = new LinkedHashMap<>();
			final Map<String, Image> images = new HashMap<>();
			images.put(stickyLabel, GamaIcon.named(IGamaIcons.MENU_INSPECT).image());
			images.put("Focus on region", GamaIcon.named(IGamaIcons.DISPLAY_TOOLBAR_ZOOMFIT).image());
			actions.put(stickyLabel, cameraController::toggleROI);
			actions.put("Focus on region", () -> cameraController.zoomFocus(region));
			final Menu menu = menuManager.buildROIMenu(x, y, agents, actions, images);
			menu.addMenuListener(new MenuListener() {
				@Override
				public void menuHidden(final MenuEvent e) {
					canvas.resumeAnimator();
					WorkbenchHelper.asyncRun(cameraController::cancelROI);
				}

				@Override
				public void menuShown(final MenuEvent e) {
					canvas.pauseAnimator();
				}
			});
			menu.setVisible(true);
		});
	}

	@Override
	public IEnvelope getROIDimensions() { return cameraController.getROIEnvelope(); }

	// -------------------------------------------------------------------------
	// Pause, listeners, input dispatch, and metadata
	// -------------------------------------------------------------------------

	@Override
	public void setPaused(final boolean paused) {
		if (paused) {
			canvas.pauseAnimator();
		} else {
			lastEncodeEndNanos = 0L;
			canvas.resumeAnimator();
		}
	}

	private boolean isAnimatorPaused() {
		final GL4Animator anim = canvas.getAnimator();
		return anim == null || anim.isPaused();
	}

	@Override
	public int getFPS() { return Math.round(canvas.getLastFPS()); }

	@Override
	public IGraphics getIGraphics() { return graphics; }

	@Override
	public ILayerManager getManager() { return layerManager; }

	@Override
	public IOutput.Display getOutput() { return output; }

	@Override
	public IDisplayData getData() { return output.getData(); }

	@Override
	public IGraphicsScope getScope() { return scope; }

	@Override
	public boolean isVisible() { return !disposed && canvas.getVisibleStatus(); }

	@Override
	public boolean isDisposed() { return disposed; }

	@Override
	public void setSize(final int x, final int y) {}

	@Override
	public void addListener(final IEventLayerListener listener) { listeners.add(listener); }

	@Override
	public void removeListener(final IEventLayerListener listener) { listeners.remove(listener); }

	@Override
	public Collection<IEventLayerListener> getLayerListeners() { return listeners; }

	@Override
	public void dispatchKeyEvent(final char e) {
		for (final IEventLayerListener listener : listeners) {
			listener.keyPressed(String.valueOf(e));
		}
	}

	@Override
	public void dispatchKeyCombination(final KeyCombination combination) {
		for (final IEventLayerListener listener : listeners) {
			listener.keyCombinationPressed(combination);
		}
	}

	@Override
	public void dispatchUserKeyEvent(final String key) {
		for (final IEventLayerListener listener : listeners) {
			listener.userKeyPressed(key);
		}
	}

	@Override
	public boolean hasUserMouseListeners() {
		for (final IEventLayerListener listener : listeners) {
			if (listener.listensToUserMouseEvents()) return true;
		}
		return false;
	}

	@Override
	public void dispatchUserMouseEvent(final String action, final int x, final int y, final int button) {
		if (!hasUserMouseListeners()) return;
		final UserInputEvent event = UserInputEvent.mouse(action, button, getModelCoordinatesFrom(x, y, null, null), x,
				y);
		for (final IEventLayerListener listener : listeners) {
			listener.userMouseEvent(event, x, y);
		}
	}

	@Override
	public void dispatchSpecialKeyEvent(final int e) {
		for (final IEventLayerListener listener : listeners) {
			listener.specialKeyPressed(e);
		}
	}

	@Override
	public void dispatchMouseEvent(final int swtMouseEvent, final int x, final int y) {
		for (final IEventLayerListener listener : listeners) {
			switch (swtMouseEvent) {
				case SWT.MouseDown -> listener.mouseDown(x, y, 1);
				case SWT.MouseUp -> listener.mouseUp(x, y, 1);
				case SWT.MouseMove -> listener.mouseMove(x, y);
				case SWT.DragDetect -> listener.mouseDrag(x, y, 1);
				case SWT.MouseEnter -> listener.mouseEnter(x, y);
				case SWT.MouseExit -> listener.mouseExit(x, y);
				case SWT.MenuDetect -> listener.mouseMenu(x, y);
				default -> {}
			}
		}
	}

	@Override
	public void setMousePosition(final int x, final int y) {
		windowPosition = GamaPointFactory.create(x, y);
		worldPosition = getModelCoordinatesFrom(x, y, null, null);
	}

	@Override
	public void draggedTo(final int x, final int y) {
		// Handled directly by GL4CameraController.
	}

	@Override
	public Rectangle getBoundsForRobotSnapshot() {
		var rect = WorkbenchHelper.displaySizeOf(canvas);
		if (SystemInfo.isMac()) {
			rect = DPIHelper.autoScaleUp(canvas.getMonitor(), rect);
		}
		return new Rectangle(rect.x, rect.y, rect.width, rect.height);
	}

	public Rectangle getBoundsForRegularSnapshot() {
		var rect = WorkbenchHelper.displaySizeOf(canvas);
		if (SystemInfo.isMac() || SystemInfo.isWindows()) {
			rect = DPIHelper.autoScaleUp(canvas.getMonitor(), rect);
		}
		return new Rectangle(rect.x, rect.y, rect.width, rect.height);
	}
}
