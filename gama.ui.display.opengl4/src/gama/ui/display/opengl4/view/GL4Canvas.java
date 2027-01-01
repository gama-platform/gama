/*******************************************************************************************************
 *
 * GL4Canvas.java, in gama.ui.display.opengl4, is part of the source code of the GAMA modeling and simulation
 * platform (v.2025-03).
 *
 * (c) 2007-2026 UMI 209 UMMISCO IRD/SU & Partners (IRIT, MIAT, ESPACE-DEV, CTU)
 *
 * Visit https://github.com/gama-platform/gama for license information and contacts.
 *
 ********************************************************************************************************/
package gama.ui.display.opengl4.view;

import java.io.PrintStream;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.function.BooleanSupplier;
import java.util.function.Predicate;

import org.eclipse.swt.SWT;
import org.eclipse.swt.events.ControlAdapter;
import org.eclipse.swt.events.ControlEvent;
import org.eclipse.swt.events.ControlListener;
import org.eclipse.swt.graphics.Color;
import org.eclipse.swt.graphics.Rectangle;
import org.eclipse.swt.layout.FillLayout;
import org.eclipse.swt.widgets.Composite;
import org.eclipse.swt.widgets.Listener;
import org.eclipse.swt.widgets.Monitor;
import org.eclipse.swt.widgets.Shell;

import com.jogamp.common.util.locks.RecursiveLock;
import com.jogamp.nativewindow.NativeSurface;
import com.jogamp.nativewindow.swt.SWTAccessor;
import com.jogamp.newt.Window;
import com.jogamp.newt.event.KeyListener;
import com.jogamp.newt.event.MouseListener;
import com.jogamp.newt.event.WindowAdapter;
import com.jogamp.newt.event.WindowEvent;
import com.jogamp.newt.event.WindowUpdateEvent;
import com.jogamp.newt.opengl.GLWindow;
import com.jogamp.newt.swt.NewtCanvasSWT;
import com.jogamp.opengl.FPSCounter;
import com.jogamp.opengl.GL;
import com.jogamp.opengl.GLAnimatorControl;
import com.jogamp.opengl.GLAutoDrawable;
import com.jogamp.opengl.GLCapabilities;
import com.jogamp.opengl.GLCapabilitiesImmutable;
import com.jogamp.opengl.GLContext;
import com.jogamp.opengl.GLDrawable;
import com.jogamp.opengl.GLDrawableFactory;
import com.jogamp.opengl.GLEventListener;
import com.jogamp.opengl.GLException;
import com.jogamp.opengl.GLProfile;
import com.jogamp.opengl.GLRunnable;

import gama.api.runtime.SystemInfo;
import gama.api.ui.displays.IDisplayData;
import gama.api.utils.prefs.GamaPreferences;
import gama.dev.DEBUG;
import gama.ui.display.opengl4.gpu.GL4NativeBootstrap;
import gama.ui.display.opengl4.renderer.GL4Engine;
import gama.ui.shared.bindings.IDelegateEventsToParent;
import gama.ui.shared.resources.GamaColors;
import gama.ui.shared.utils.WorkbenchHelper;

/**
 * Standalone SWT host {@link Composite} embedding a JOGL NEWT OpenGL 4.1 Core {@link GLWindow}.
 *
 * <p>
 * Keeps logical SWT/window coordinates strictly separated from physical framebuffer backing pixels across HiDPI
 * monitors, handles macOS/Windows detached/fullscreen reparenting and Windows fractional DPI correction, and performs
 * idempotent native peer teardown on dispose.
 * </p>
 */
public class GL4Canvas extends Composite implements GLAutoDrawable, IDelegateEventsToParent, FPSCounter {

	private final IDisplayData data;
	private final GL4Engine engine;
	private final String name;

	private NewtCanvasSWT canvas;
	private volatile GLWindow drawable;
	private volatile GL4Animator animator;
	private volatile Runnable beforeFrameCallback;
	private volatile BooleanSupplier pendingWorkChecker;
	private volatile Predicate<Boolean> urgentWorkChecker;

	private boolean detached;
	private volatile boolean visible;
	private volatile Monitor monitor;
	private boolean nativePeerJustCreated;
	private Shell nativePeerShell;
	private final AtomicBoolean nativePeerDisposalRequested = new AtomicBoolean();

	private final List<GLEventListener> pendingGlListeners = new ArrayList<>();
	private final List<MouseListener> pendingMouseListeners = new ArrayList<>();
	private final List<KeyListener> pendingKeyListeners = new ArrayList<>();

	/**
	 * Creates a visible standalone OpenGL 4.1 canvas hosting {@code engine}.
	 */
	public GL4Canvas(final Composite parent, final IDisplayData data, final GL4Engine engine, final String name) {
		this(parent, data, engine, name, true);
	}

	/**
	 * Creates a standalone OpenGL 4.1 canvas hosting {@code engine} with explicit initial visibility.
	 */
	public GL4Canvas(final Composite parent, final IDisplayData data, final GL4Engine engine, final String name,
			final boolean initiallyVisible) {
		super(parent, SWT.NONE);
		GL4NativeBootstrap.ensureInitialized();
		this.data = data;
		this.engine = engine;
		this.name = name != null ? name : "OpenGL4";
		this.visible = initiallyVisible;
		super.setVisible(initiallyVisible);

		final Color bgColor = resolveBackgroundColor(data);
		GamaColors.setBackground(bgColor, parent, this);
		setMonitor(parent.getMonitor());

		final ControlListener parentControlListener = new ControlAdapter() {
			@Override
			public void controlMoved(final ControlEvent e) {
				if (isDisposed() || parent.isDisposed()) return;
				setMonitor(parent.getMonitor());
				syncLogicalDimensions();
				fixSurfaceScaleOnWindows();
			}

			@Override
			public void controlResized(final ControlEvent e) {
				if (isDisposed() || parent.isDisposed()) return;
				setMonitor(parent.getMonitor());
				syncLogicalDimensions();
				fixSurfaceScaleOnWindows();
			}
		};
		parent.addControlListener(parentControlListener);

		addListener(SWT.ZoomChanged, _ -> {
			if (!isDisposed()) {
				setMonitor(super.getMonitor());
				if (!parent.isDisposed()) {
					parent.layout(true, true);
				}
				syncLogicalDimensions();
				fixSurfaceScaleOnWindows();
			}
		});

		parent.setLayout(new FillLayout());
		setLayout(new FillLayout());

		if (engine != null) {
			addGLEventListener(engine);
		}
		ensureNativePeer();

		addControlListener(new ControlAdapter() {
			@Override
			public void controlResized(final ControlEvent e) {
				syncLogicalDimensions();
				if (drawable == null || parent.isDisposed()) return;
				if (SystemInfo.isMac() || SystemInfo.isWindows()) {
					final boolean isDetached = parent.getShell().getText().isEmpty();
					if (isDetached) {
						if (!detached) {
							if (!nativePeerJustCreated || needsNativePeerReparenting()) {
								reparentWindow();
							}
							detached = true;
						}
					} else if (detached) {
						// Always reparent when re-attaching (e.g. exiting fullscreen) so macOS does not go blank (#1214).
						nativePeerJustCreated = false;
						reparentWindow();
						detached = false;
					}
				}
			}
		});

		addDisposeListener(_ -> {
			if (!parent.isDisposed()) {
				parent.removeControlListener(parentControlListener);
			}
			disposeNativePeer();
		});
	}

	private Color resolveBackgroundColor(final IDisplayData displayData) {
		if (displayData != null && displayData.getBackgroundColor() != null) {
			return GamaColors.get(displayData.getBackgroundColor()).color();
		}
		return GamaColors.system(SWT.COLOR_WHITE);
	}

	/** Returns the GL4 rendering engine attached to this canvas. */
	public GL4Engine getEngine() { return engine; }

	/** Installs a callback invoked on the animator thread before each display pass. */
	public void setBeforeFrameCallback(final Runnable callback) {
		this.beforeFrameCallback = callback;
		final GL4Animator current = animator;
		if (current != null) {
			current.setBeforeFrameCallback(callback);
		}
	}

	/** Installs on-demand work predicates forwarded to {@link GL4Animator}. */
	public void setWorkCheckers(final BooleanSupplier pendingWork, final Predicate<Boolean> urgentWork) {
		this.pendingWorkChecker = pendingWork;
		this.urgentWorkChecker = urgentWork;
		final GL4Animator current = animator;
		if (current != null) {
			current.setWorkCheckers(pendingWork, urgentWork);
		}
	}

	/**
	 * Returns current viewport dimensions in logical SWT/window units ({@code [width, height]}).
	 */
	public int[] getLogicalDimensions() {
		final GLWindow currentDrawable = drawable;
		if (currentDrawable != null && currentDrawable.isNativeValid()) {
			final int surfW = currentDrawable.getSurfaceWidth();
			final int surfH = currentDrawable.getSurfaceHeight();
			if (surfW > 0 && surfH > 0) {
				final NativeSurface ns = currentDrawable.getNativeSurface();
				if (ns != null) {
					final int[] logical = ns.convertToWindowUnits(new int[] { surfW, surfH });
					if (logical[0] > 0 && logical[1] > 0) return logical;
				}
			}
		}
		if (!isDisposed() && WorkbenchHelper.isDisplayThread()) {
			final Rectangle area = canvas != null && !canvas.isDisposed() ? canvas.getClientArea() : getClientArea();
			if (area.width > 0 && area.height > 0) return new int[] { area.width, area.height };
		}
		return new int[] { 0, 0 };
	}

	/**
	 * Converts logical SWT/window coordinates into physical framebuffer backing pixels.
	 */
	public int[] toPhysicalPixels(final int logicalX, final int logicalY) {
		final GLWindow currentDrawable = drawable;
		if (currentDrawable != null && currentDrawable.isNativeValid()) {
			final NativeSurface ns = currentDrawable.getNativeSurface();
			if (ns != null) return ns.convertToPixelUnits(new int[] { logicalX, logicalY });
		}
		return new int[] { logicalX, logicalY };
	}

	/**
	 * Converts physical framebuffer/NEWT pixel coordinates into logical SWT/window coordinates.
	 */
	public int[] toLogicalUnits(final int physX, final int physY) {
		final GLWindow currentDrawable = drawable;
		if (currentDrawable != null && currentDrawable.isNativeValid()) {
			final NativeSurface ns = currentDrawable.getNativeSurface();
			if (ns != null) return ns.convertToWindowUnits(new int[] { physX, physY });
		}
		return new int[] { physX, physY };
	}

	/**
	 * Returns the current physical-pixels-per-logical-unit ratio (e.g., {@code 2.0f} on Retina displays).
	 */
	public float getDevicePixelRatio() {
		final GLWindow currentDrawable = drawable;
		if (currentDrawable != null && currentDrawable.isNativeValid()) {
			final int surfW = currentDrawable.getSurfaceWidth();
			final int[] logical = getLogicalDimensions();
			if (surfW > 0 && logical[0] > 0) return (float) surfW / logical[0];
		}
		final Monitor currentMonitor = monitor;
		if (currentMonitor != null && currentMonitor.getZoom() > 0) return currentMonitor.getZoom() / 100f;
		return 1f;
	}

	private void syncLogicalDimensions() {
		if (engine == null) return;
		final int[] logical = getLogicalDimensions();
		if (logical[0] > 0 && logical[1] > 0) {
			engine.setLogicalDimensions(logical[0], logical[1]);
		}
	}

	/**
	 * Stops the animator and destroys the heavyweight NEWT window at most once.
	 */
	public void disposeNativePeer() {
		if (!nativePeerDisposalRequested.compareAndSet(false, true)) return;
		if (engine != null) {
			engine.setFrameRequestListener(null);
		}
		final GL4Animator currentAnimator = animator;
		final GLWindow currentDrawable = drawable;
		animator = null;
		drawable = null;
		canvas = null;
		nativePeerJustCreated = false;
		nativePeerShell = null;
		final Runnable shutdown = () -> {
			if (currentAnimator != null) {
				currentAnimator.stop();
			}
			if (currentDrawable != null) {
				currentDrawable.destroy();
			}
		};
		// Destroy off the SWT UI thread when initiated from UI disposal so driver teardown cannot deadlock.
		if (WorkbenchHelper.isDisplayThread()) {
			Thread.ofPlatform().daemon(true).name("Dispose GL4 native peer").start(shutdown);
		} else {
			shutdown.run();
		}
	}

	private void ensureNativePeer() {
		if (drawable != null || isDisposed() || nativePeerDisposalRequested.get()) return;
		if (!WorkbenchHelper.isDisplayThread()) {
			WorkbenchHelper.run(this::ensureNativePeer);
			return;
		}
		if (drawable != null || isDisposed() || nativePeerDisposalRequested.get()) return;

		final boolean antialias = data != null && data.isAntialias();
		final GLCapabilities cap = GL4NativeBootstrap.createDefaultCapabilities(antialias);
		drawable = GLWindow.create(cap);
		drawable.setAutoSwapBufferMode(false);
		canvas = new NewtCanvasSWT(this, SWT.NO_BACKGROUND, visible ? drawable : null);
		GamaColors.setBackground(getBackground(), canvas);
		canvas.setVisible(visible);
		applySurfaceScaleOnWindows();

		final Listener peerListener = _ -> {
			if (isDisposed()) return;
			if (nativePeerShell == null && drawable != null && drawable.isNativeValid() && canvas != null
					&& !canvas.isDisposed()) {
				nativePeerShell = canvas.getShell();
			}
			applySurfaceScaleOnWindows();
			syncLogicalDimensions();
			requestFrame();
		};
		canvas.addListener(SWT.Resize, peerListener);
		canvas.addListener(SWT.Paint, peerListener);
		canvas.addListener(SWT.ZoomChanged, peerListener);

		drawable.addWindowListener(new WindowAdapter() {
			@Override
			public void windowRepaint(final WindowUpdateEvent e) {
				requestFrame();
			}

			@Override
			public void windowResized(final WindowEvent e) {
				requestFrame();
			}
		});

		for (final GLEventListener listener : pendingGlListeners) {
			drawable.addGLEventListener(listener);
		}
		pendingGlListeners.clear();
		for (final MouseListener listener : pendingMouseListeners) {
			drawable.addMouseListener(listener);
		}
		pendingMouseListeners.clear();
		for (final KeyListener listener : pendingKeyListeners) {
			drawable.addKeyListener(listener);
		}
		pendingKeyListeners.clear();

		final GL4Animator newAnimator = new GL4Animator(drawable, "GL4 Animator - " + name);
		newAnimator.setBeforeFrameCallback(beforeFrameCallback);
		if (pendingWorkChecker != null || urgentWorkChecker != null) {
			newAnimator.setWorkCheckers(pendingWorkChecker, urgentWorkChecker);
		}
		animator = newAnimator;
		if (engine != null) {
			engine.setFrameRequestListener(this::requestFrame);
		}
		nativePeerJustCreated = true;
		layout(true, true);
		syncLogicalDimensions();
	}

	/**
	 * Returns whether the native peer was created since the last call, then clears the flag.
	 */
	public boolean consumeNativePeerJustCreated() {
		final boolean result = nativePeerJustCreated;
		nativePeerJustCreated = false;
		return result;
	}

	protected void setMonitor(final Monitor monitor) { this.monitor = monitor; }

	/**
	 * Corrects the NEWT window pixel scale on Windows at non-integer DPI zoom (works around integer division inside
	 * JOGL 2.6.0's {@code NewtCanvasSWT.updatePosSizeCheck()}).
	 */
	private void applySurfaceScaleOnWindows() {
		if (!SystemInfo.isWindows() || isDisposed() || drawable == null || canvas == null || canvas.isDisposed()) {
			return;
		}
		final Monitor current = super.getMonitor();
		if (current != null) {
			setMonitor(current);
		}
		float scaleX = monitor != null ? monitor.getZoom() / 100f : 1f;
		float scaleY = scaleX;
		final Rectangle clientArea = canvas.getClientArea();
		final Rectangle pixelArea = SWTAccessor.getClientAreaInPixels(canvas);
		if (clientArea.width > 0 && pixelArea.width > 0) {
			scaleX = (float) pixelArea.width / clientArea.width;
		}
		if (clientArea.height > 0 && pixelArea.height > 0) {
			scaleY = (float) pixelArea.height / clientArea.height;
		}
		final float[] currentScale = drawable.getCurrentSurfaceScale(new float[2]);
		if (Math.abs(currentScale[0] - scaleX) > 1e-4f || Math.abs(currentScale[1] - scaleY) > 1e-4f) {
			drawable.setSurfaceScale(new float[] { scaleX, scaleY });
		}
	}

	private void fixSurfaceScaleOnWindows() {
		if (!SystemInfo.isWindows()) return;
		if (WorkbenchHelper.isDisplayThread()) {
			applySurfaceScaleOnWindows();
		}
		WorkbenchHelper.asyncRun(this::applySurfaceScaleOnWindows);
	}

	@Override
	public Monitor getMonitor() {
		if (!isDisposed() && WorkbenchHelper.isDisplayThread()) {
			final Monitor current = super.getMonitor();
			if (current != null && !current.equals(monitor)) {
				setMonitor(current);
				fixSurfaceScaleOnWindows();
			}
		}
		return monitor;
	}

	@Override
	protected void checkWidget() {}

	/** Returns the embedded NEWT {@link Window}, or {@code null} before creation or after disposal. */
	public Window getNEWTWindow() { return drawable; }

	/** Returns whether moving the SWT host left its native peer attached to another shell. */
	public boolean needsNativePeerReparenting() {
		return drawable != null && drawable.isNativeValid() && !isDisposed() && nativePeerShell != getShell();
	}

	/** Reparents the embedded NEWT window onto the current SWT shell (macOS/Windows detached/fullscreen fix). */
	public void reparentWindow() {
		if (!visible || drawable == null || !drawable.isNativeValid()) return;
		final Window w = drawable;
		setWindowVisible(false);
		w.setFullscreen(true);
		w.setFullscreen(false);
		setWindowVisible(visible);
		if (!isDisposed()) {
			nativePeerShell = getShell();
		}
		syncLogicalDimensions();
		fixSurfaceScaleOnWindows();
		requestFrame();
	}

	/** Updates native NEWT window visibility when its native peer is valid. */
	public boolean setWindowVisible(final boolean b) {
		final Window w = drawable;
		if (w == null || !w.isNativeValid()) return false;
		w.setVisible(b);
		return true;
	}

	@Override
	public boolean setFocus() {
		ensureNativePeer();
		if (canvas == null || canvas.isDisposed()) return false;
		return canvas.setFocus();
	}

	/** Registers NEWT mouse and key listeners immediately or once the native peer exists. */
	public void addCameraListeners(final MouseListener mouseListener, final KeyListener keyListener) {
		WorkbenchHelper.asyncRun(() -> {
			if (isDisposed()) return;
			if (drawable == null || canvas == null || canvas.isDisposed()) {
				if (mouseListener != null && !pendingMouseListeners.contains(mouseListener)) {
					pendingMouseListeners.add(mouseListener);
				}
				if (keyListener != null && !pendingKeyListeners.contains(keyListener)) {
					pendingKeyListeners.add(keyListener);
				}
				return;
			}
			if (mouseListener != null) {
				drawable.addMouseListener(mouseListener);
			}
			if (keyListener != null) {
				drawable.addKeyListener(keyListener);
			}
		});
	}

	/** Removes previously registered NEWT mouse and key listeners. */
	public void removeCameraListeners(final MouseListener mouseListener, final KeyListener keyListener) {
		WorkbenchHelper.asyncRun(() -> {
			if (mouseListener != null) {
				pendingMouseListeners.remove(mouseListener);
			}
			if (keyListener != null) {
				pendingKeyListeners.remove(keyListener);
			}
			if (isDisposed() || drawable == null || canvas == null || canvas.isDisposed()) return;
			if (mouseListener != null) {
				drawable.removeMouseListener(mouseListener);
			}
			if (keyListener != null) {
				drawable.removeKeyListener(keyListener);
			}
		});
	}

	@Override
	public void setVisible(final boolean v) {
		visible = v;
		if (v && getParent() != null && !getParent().isDisposed()) {
			setMonitor(getParent().getMonitor());
		}
		if (v) {
			ensureNativePeer();
		}
		if (canvas != null && !canvas.isDisposed()) {
			if (v && canvas.getNEWTChild() == null && drawable != null) {
				canvas.setNEWTChild(drawable);
				if (drawable.isNativeValid()) {
					nativePeerShell = canvas.getShell();
				}
			}
			canvas.setVisible(v);
		}
		if (drawable != null) {
			setWindowVisible(v);
		}
		if (v) {
			syncLogicalDimensions();
			fixSurfaceScaleOnWindows();
			requestFrame();
		}
		if (!isDisposed()) {
			super.setVisible(v);
		}
	}

	public boolean getVisibleStatus() { return visible; }

	public void updateVisibleStatus(final boolean v) { visible = v; }

	@Override
	public GL4Animator getAnimator() { return animator; }

	/** Starts the animator thread if needed and resumes rendering. */
	public void startAnimator() {
		if (isDisposed() || nativePeerDisposalRequested.get()) return;
		ensureNativePeer();
		final GL4Animator currentAnimator = animator;
		if (currentAnimator == null) return;
		if (!currentAnimator.isStarted()) {
			currentAnimator.start();
			if (GamaPreferences.Experimental.OPENGL_DIAGNOSTICS.getValue()) {
				DEBUG.ERR("[OpenGL4 animator] display=" + name + " started=" + currentAnimator.isStarted()
						+ " visible=" + visible + " realized=" + isRealized());
			}
		}
		currentAnimator.resume();
	}

	public void pauseAnimator() {
		final GL4Animator currentAnimator = animator;
		if (currentAnimator != null) {
			currentAnimator.pause();
		}
	}

	public void resumeAnimator() {
		final GL4Animator currentAnimator = animator;
		if (currentAnimator != null) {
			currentAnimator.resume();
		}
	}

	/** Requests one render frame even if the animator is currently paused. */
	public void requestFrame() {
		final GL4Animator currentAnimator = animator;
		if (currentAnimator != null) {
			currentAnimator.requestFrame();
		}
	}

	// -------------------------------------------------------------------------
	// GLAutoDrawable delegation
	// -------------------------------------------------------------------------

	@Override
	public void setRealized(final boolean realized) {
		ensureNativePeer();
		if (drawable != null) {
			drawable.setRealized(realized);
		}
	}

	@Override
	public boolean isRealized() { return drawable != null && drawable.isRealized(); }

	@Override
	public int getSurfaceWidth() { return drawable == null ? 0 : drawable.getSurfaceWidth(); }

	@Override
	public int getSurfaceHeight() { return drawable == null ? 0 : drawable.getSurfaceHeight(); }

	@Override
	public boolean isGLOriented() { return drawable != null && drawable.isGLOriented(); }

	@Override
	public void swapBuffers() throws GLException {
		if (drawable != null) {
			drawable.swapBuffers();
		}
	}

	@Override
	public GLCapabilitiesImmutable getChosenGLCapabilities() {
		return drawable == null ? null : drawable.getChosenGLCapabilities();
	}

	@Override
	public GLCapabilitiesImmutable getRequestedGLCapabilities() {
		return drawable == null ? null : drawable.getRequestedGLCapabilities();
	}

	@Override
	public GLProfile getGLProfile() { return drawable == null ? null : drawable.getGLProfile(); }

	@Override
	public NativeSurface getNativeSurface() { return drawable == null ? null : drawable.getNativeSurface(); }

	@Override
	public long getHandle() { return drawable == null ? 0L : drawable.getHandle(); }

	@Override
	public GLDrawableFactory getFactory() { return drawable == null ? null : drawable.getFactory(); }

	@Override
	public GLDrawable getDelegatedDrawable() { return drawable == null ? null : drawable.getDelegatedDrawable(); }

	@Override
	public GLContext getContext() { return drawable == null ? null : drawable.getContext(); }

	@Override
	public GLContext setContext(final GLContext newCtx, final boolean destroyPrevCtx) {
		ensureNativePeer();
		return drawable == null ? null : drawable.setContext(newCtx, destroyPrevCtx);
	}

	@Override
	public void addGLEventListener(final GLEventListener listener) {
		if (drawable == null) {
			pendingGlListeners.add(listener);
		} else {
			drawable.addGLEventListener(listener);
		}
	}

	@Override
	public void addGLEventListener(final int index, final GLEventListener listener) throws IndexOutOfBoundsException {
		if (drawable == null) {
			pendingGlListeners.add(index, listener);
		} else {
			drawable.addGLEventListener(index, listener);
		}
	}

	@Override
	public int getGLEventListenerCount() {
		return drawable == null ? pendingGlListeners.size() : drawable.getGLEventListenerCount();
	}

	@Override
	public boolean areAllGLEventListenerInitialized() {
		return drawable == null || drawable.areAllGLEventListenerInitialized();
	}

	@Override
	public GLEventListener getGLEventListener(final int index) throws IndexOutOfBoundsException {
		return drawable == null ? pendingGlListeners.get(index) : drawable.getGLEventListener(index);
	}

	@Override
	public boolean getGLEventListenerInitState(final GLEventListener listener) {
		return drawable != null && drawable.getGLEventListenerInitState(listener);
	}

	@Override
	public void setGLEventListenerInitState(final GLEventListener listener, final boolean initialized) {
		if (drawable != null) {
			drawable.setGLEventListenerInitState(listener, initialized);
		}
	}

	@Override
	public GLEventListener disposeGLEventListener(final GLEventListener listener, final boolean remove) {
		if (drawable == null) {
			if (remove) {
				pendingGlListeners.remove(listener);
			}
			return listener;
		}
		return drawable.disposeGLEventListener(listener, remove);
	}

	@Override
	public GLEventListener removeGLEventListener(final GLEventListener listener) {
		if (drawable == null) {
			pendingGlListeners.remove(listener);
			return listener;
		}
		return drawable.removeGLEventListener(listener);
	}

	@Override
	public void setAnimator(final GLAnimatorControl animatorControl) throws GLException {
		ensureNativePeer();
		if (drawable != null) {
			drawable.setAnimator(animatorControl);
		}
	}

	@Override
	public Thread setExclusiveContextThread(final Thread t) throws GLException {
		ensureNativePeer();
		return drawable == null ? null : drawable.setExclusiveContextThread(t);
	}

	@Override
	public Thread getExclusiveContextThread() { return drawable == null ? null : drawable.getExclusiveContextThread(); }

	@Override
	public boolean invoke(final boolean wait, final GLRunnable glRunnable) throws IllegalStateException {
		return drawable != null && drawable.invoke(wait, glRunnable);
	}

	@Override
	public boolean invoke(final boolean wait, final List<GLRunnable> glRunnables) throws IllegalStateException {
		return drawable != null && drawable.invoke(wait, glRunnables);
	}

	@Override
	public void flushGLRunnables() {
		if (drawable != null) {
			drawable.flushGLRunnables();
		}
	}

	@Override
	public void destroy() {
		if (drawable != null) {
			drawable.destroy();
		}
	}

	@Override
	public void display() {
		if (drawable != null) {
			drawable.display();
		}
	}

	@Override
	public void setAutoSwapBufferMode(final boolean enable) {
		ensureNativePeer();
		if (drawable != null) {
			drawable.setAutoSwapBufferMode(enable);
		}
	}

	@Override
	public boolean getAutoSwapBufferMode() { return drawable != null && drawable.getAutoSwapBufferMode(); }

	@Override
	public void setContextCreationFlags(final int flags) {
		ensureNativePeer();
		if (drawable != null) {
			drawable.setContextCreationFlags(flags);
		}
	}

	@Override
	public int getContextCreationFlags() { return drawable == null ? 0 : drawable.getContextCreationFlags(); }

	@Override
	public GLContext createContext(final GLContext shareWith) {
		ensureNativePeer();
		return drawable == null ? null : drawable.createContext(shareWith);
	}

	@Override
	public GL getGL() { return drawable == null ? null : drawable.getGL(); }

	@Override
	public GL setGL(final GL gl) {
		ensureNativePeer();
		return drawable == null ? null : drawable.setGL(gl);
	}

	@Override
	public Object getUpstreamWidget() { return drawable == null ? null : drawable.getUpstreamWidget(); }

	@Override
	public RecursiveLock getUpstreamLock() { return drawable == null ? null : drawable.getUpstreamLock(); }

	@Override
	public boolean isThreadGLCapable() { return drawable != null && drawable.isThreadGLCapable(); }

	// -------------------------------------------------------------------------
	// FPSCounter delegation
	// -------------------------------------------------------------------------

	@Override
	public void setUpdateFPSFrames(final int frames, final PrintStream out) {
		final GL4Animator currentAnimator = animator;
		if (currentAnimator != null) {
			currentAnimator.setUpdateFPSFrames(frames, out);
		}
	}

	@Override
	public void resetFPSCounter() {
		final GL4Animator currentAnimator = animator;
		if (currentAnimator != null) {
			currentAnimator.resetFPSCounter();
		}
	}

	@Override
	public int getUpdateFPSFrames() {
		final GL4Animator currentAnimator = animator;
		return currentAnimator == null ? 0 : currentAnimator.getUpdateFPSFrames();
	}

	@Override
	public long getFPSStartTime() {
		final GL4Animator currentAnimator = animator;
		return currentAnimator == null ? 0L : currentAnimator.getFPSStartTime();
	}

	@Override
	public long getLastFPSUpdateTime() {
		final GL4Animator currentAnimator = animator;
		return currentAnimator == null ? 0L : currentAnimator.getLastFPSUpdateTime();
	}

	@Override
	public long getLastFPSPeriod() {
		final GL4Animator currentAnimator = animator;
		return currentAnimator == null ? 0L : currentAnimator.getLastFPSPeriod();
	}

	@Override
	public float getLastFPS() {
		final GL4Animator currentAnimator = animator;
		return currentAnimator == null ? 0f : currentAnimator.getLastFPS();
	}

	@Override
	public int getTotalFPSFrames() {
		final GL4Animator currentAnimator = animator;
		return currentAnimator == null ? 0 : currentAnimator.getTotalFPSFrames();
	}

	@Override
	public long getTotalFPSDuration() {
		final GL4Animator currentAnimator = animator;
		return currentAnimator == null ? 0L : currentAnimator.getTotalFPSDuration();
	}

	@Override
	public float getTotalFPS() {
		final GL4Animator currentAnimator = animator;
		return currentAnimator == null ? 0f : currentAnimator.getTotalFPS();
	}
}
