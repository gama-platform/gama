/*******************************************************************************************************
 *
 * GamaGLCanvas.java, in gama.ui.display.opengl, is part of the source code of the GAMA modeling and simulation platform
 * (v.2025-03).
 *
 * (c) 2007-2026 UMI 209 UMMISCO IRD/SU & Partners (IRIT, MIAT, ESPACE-DEV, CTU)
 *
 * Visit https://github.com/gama-platform/gama for license information and contacts.
 *
 ********************************************************************************************************/
package gama.ui.display.opengl.view;

import java.io.PrintStream;
import java.util.ArrayList;
import java.util.List;

import org.eclipse.swt.SWT;
import org.eclipse.swt.events.ControlAdapter;
import org.eclipse.swt.events.ControlEvent;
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
import gama.api.utils.prefs.GamaPreferences;
import gama.dev.DEBUG;
import gama.ui.display.opengl.camera.IMultiListener;
import gama.ui.display.opengl.renderer.IOpenGLRenderer;
import gama.ui.shared.bindings.IDelegateEventsToParent;
import gama.ui.shared.resources.GamaColors;
import gama.ui.shared.utils.WorkbenchHelper;

/**
 * The Class GamaGLCanvas.
 */
public class GamaGLCanvas extends Composite implements GLAutoDrawable, IDelegateEventsToParent, FPSCounter {

	static {
		DEBUG.OFF();
	}

	/** The canvas. */
	NewtCanvasSWT canvas;

	/** The drawable. */
	GLWindow drawable;

	/** The fps delegate. */
	private volatile GamaGLAnimator animator;

	/** The detached. */
	protected boolean detached = false;

	/** The name. */
	final String name;

	/** The visible. */
	volatile boolean visible;

	/** The monitor. */
	private volatile Monitor monitor;

	/** The renderer owning this canvas. */
	private final IOpenGLRenderer renderer;

	/** GLEventListeners registered before the native peer exists. */
	private final List<GLEventListener> pendingGlListeners = new ArrayList<>();

	/** Camera listeners registered before the native peer exists. */
	private final List<IMultiListener> pendingCameraListeners = new ArrayList<>();

	/** Indicates that the native peer has just been created and not yet shown once. */
	private boolean nativePeerJustCreated;

	/** Shell owning the native peer at creation or its last reparent. */
	private Shell nativePeerShell;

	/** Guards explicit native peer shutdown so dispose paths stay idempotent. */
	private volatile boolean nativePeerDisposalRequested;

	/**
	 * Instantiates a new gama GL canvas.
	 *
	 * @param parent
	 *            the parent
	 * @param renderer
	 *            the renderer
	 * @param name
	 *            for debug purposes
	 */
	public GamaGLCanvas(final Composite parent, final IOpenGLRenderer renderer, final String name) {
		this(parent, renderer, name, true);
	}

	/**
	 * Instantiates a new gama GL canvas with a specified initial visibility.
	 *
	 * @param parent
	 *            the parent
	 * @param renderer
	 *            the renderer
	 * @param name
	 *            for debug purposes
	 * @param initiallyVisible
	 *            whether both the SWT host control and the native GL window should start visible
	 */
	public GamaGLCanvas(final Composite parent, final IOpenGLRenderer renderer, final String name,
			final boolean initiallyVisible) {
		super(parent, SWT.NONE);
		this.renderer = renderer;
		visible = initiallyVisible;
		super.setVisible(initiallyVisible);
		GamaColors.setBackground(GamaColors.get(renderer.getData().getBackgroundColor()).color(), parent, this);
		setMonitor(parent.getMonitor());
		parent.addControlListener(new ControlAdapter() {
			@Override
			public void controlMoved(final ControlEvent e) {
				DEBUG.OUT("Setting monitor for GLCanvas " + parent.getMonitor().toString());
				GamaGLCanvas.this.setMonitor(parent.getMonitor());
				GamaGLCanvas.this.fixSurfaceScaleOnWindows();
			}

			@Override
			public void controlResized(final ControlEvent e) {
				DEBUG.OUT("Setting monitor for GLCanvas " + parent.getMonitor().toString());
				GamaGLCanvas.this.setMonitor(parent.getMonitor());
				GamaGLCanvas.this.fixSurfaceScaleOnWindows();
			}
		});
		addListener(SWT.ZoomChanged, e -> {
			if (!isDisposed()) {
				setMonitor(super.getMonitor());
				if (parent != null && !parent.isDisposed()) { parent.layout(true, true); }
				fixSurfaceScaleOnWindows();
			}
		});
		this.name = name;
		parent.setLayout(new FillLayout());
		this.setLayout(new FillLayout());
		renderer.setCanvas(this);
		ensureNativePeer();
		addControlListener(new ControlAdapter() {
			@Override
			public void controlResized(final ControlEvent e) {
				/* Detached views have no title! */
				if (drawable == null) return;
				if (SystemInfo.isMac() || SystemInfo.isWindows()) {
					final var isDetached = parent.getShell().getText().length() == 0;
					if (isDetached) {
						if (!detached) {
							// DEBUG.OUT("Reparenting because of detached");
							// New peers attach directly to their first shell. Only reparent one already attached
							// elsewhere, but record detachment so that re-attaching it still reparents it.
							if (!nativePeerJustCreated || needsNativePeerReparenting()) { reparentWindow(); }
							detached = true;
						}

					} else if (detached) {
						// DEBUG.OUT("Reparenting because of attached");
						// Always reparent when coming back (e.g. exiting fullscreen), otherwise the native window
						// stays blank on macOS. See #1214
						nativePeerJustCreated = false;
						reparentWindow();
						detached = false;
					}
				}
			}
		});
		addDisposeListener(e -> disposeNativePeer());
	}

	/**
	 * Stops the animator and destroys the heavyweight NEWT window exactly once.
	 *
	 * <p>
	 * Reload can recreate several OpenGL displays immediately after hiding the previous ones. Making the native peer
	 * teardown explicit here avoids leaving JOGL/NEWT resource destruction to later implicit SWT cleanup, which can
	 * serialize the creation of the next displays on some drivers/platforms.
	 * </p>
	 */
	public void disposeNativePeer() {
		if (nativePeerDisposalRequested) return;
		nativePeerDisposalRequested = true;
		final GamaGLAnimator currentAnimator = animator;
		final GLWindow currentDrawable = drawable;
		animator = null;
		drawable = null;
		canvas = null;
		nativePeerJustCreated = false;
		nativePeerShell = null;
		final Runnable shutdown = () -> {
			if (currentAnimator != null) { currentAnimator.stop(); }
			if (currentDrawable != null) { currentDrawable.destroy(); }
		};
		if (WorkbenchHelper.isDisplayThread()) {
			Thread.ofPlatform().name("Dispose GL native peer").start(shutdown);
		} else {
			shutdown.run();
		}
	}

	/**
	 * Creates the heavyweight NEWT/SWT native peer the first time it is needed.
	 */
	private void ensureNativePeer() {
		if (drawable != null || isDisposed() || nativePeerDisposalRequested) return;
		final GLCapabilities cap = defineCapabilities();
		drawable = GLWindow.create(cap);
		drawable.setAutoSwapBufferMode(false);
		canvas = new NewtCanvasSWT(this, SWT.NO_BACKGROUND, visible ? drawable : null);
		GamaColors.setBackground(getBackground(), canvas);
		canvas.setVisible(visible);
		applySurfaceScaleOnWindows();
		final Listener nativePeerCreated = e -> {
			if (nativePeerShell == null && drawable != null && drawable.isNativeValid()) {
				nativePeerShell = canvas.getShell();
			}
			applySurfaceScaleOnWindows();
		};
		canvas.addListener(SWT.Resize, nativePeerCreated);
		canvas.addListener(SWT.Paint, nativePeerCreated);
		canvas.addListener(SWT.ZoomChanged, nativePeerCreated);
		for (final GLEventListener listener : pendingGlListeners) {
			drawable.addGLEventListener(listener);
		}
		for (final IMultiListener listener : pendingCameraListeners) {
			drawable.addKeyListener(listener);
			drawable.addMouseListener(listener);
		}
		animator = new GamaGLAnimator(drawable);
		// SWT embeds, sizes and shows the native child on its first meaningful resize or paint.
		nativePeerJustCreated = true;
		layout(true, true);
	}

	/**
	 * Returns whether the native peer was created since the last call, then clears the flag.
	 *
	 * @return {@code true} if the native peer has just been created, {@code false} otherwise
	 */
	public boolean consumeNativePeerJustCreated() {
		final boolean result = nativePeerJustCreated;
		nativePeerJustCreated = false;
		return result;
	}

	/**
	 * Sets the monitor.
	 *
	 * @param monitor
	 *            the new monitor
	 */
	protected void setMonitor(final Monitor monitor) { this.monitor = monitor; }

	/**
	 * Corrects the NEWT window pixel scale on Windows when DPI zoom is not 100%. JOGL 2.6.0's
	 * NewtCanvasSWT.updatePosSizeCheck() uses integer division to compute pixelScale (e.g. 500/400=1 at 125% zoom),
	 * causing the embedded NEWT window to be sized and positioned incorrectly. Calling setSurfaceScale() with the true
	 * fractional scale overrides the wrong value and triggers the correct Win32 SetWindowPos.
	 */
	private void applySurfaceScaleOnWindows() {
		if (!SystemInfo.isWindows() || isDisposed() || drawable == null || canvas == null || canvas.isDisposed())
			return;
		final Monitor current = super.getMonitor();
		if (current != null) { setMonitor(current); }
		float scaleX = monitor != null ? monitor.getZoom() / 100f : 1f;
		float scaleY = scaleX;
		final Rectangle clientArea = canvas.getClientArea();
		final Rectangle pixelArea = SWTAccessor.getClientAreaInPixels(canvas);
		if (clientArea.width > 0 && pixelArea.width > 0) {
			scaleX = (float) pixelArea.width / (float) clientArea.width;
		}
		if (clientArea.height > 0 && pixelArea.height > 0) {
			scaleY = (float) pixelArea.height / (float) clientArea.height;
		}
		final float[] currentScale = drawable.getCurrentSurfaceScale(new float[2]);
		if (Math.abs(currentScale[0] - scaleX) > 1e-4f || Math.abs(currentScale[1] - scaleY) > 1e-4f) {
			drawable.setSurfaceScale(new float[] { scaleX, scaleY });
		}
	}

	private void fixSurfaceScaleOnWindows() {
		if (!SystemInfo.isWindows()) return;
		if (WorkbenchHelper.isDisplayThread()) { applySurfaceScaleOnWindows(); }
		WorkbenchHelper.asyncRun(this::applySurfaceScaleOnWindows);
	}

	@Override
	public Monitor getMonitor() {
		// Reparenting into a fullscreen shell does not necessarily move or resize this control.
		if (!isDisposed() && WorkbenchHelper.isDisplayThread()) {
			final Monitor current = super.getMonitor();
			if (!current.equals(monitor)) {
				setMonitor(current);
				fixSurfaceScaleOnWindows();
			}
		}
		return monitor;
	}

	@Override
	protected void checkWidget() {}

	/**
	 * Define capabilities.
	 *
	 * @return the GL capabilities
	 * @throws GLException
	 *             the GL exception
	 */
	private GLCapabilities defineCapabilities() throws GLException {
		final GLCapabilities cap = new GLCapabilities(renderer.getOpenGLHelper().getProfile());
		cap.setDepthBits(24);
		cap.setDoubleBuffered(true);
		cap.setHardwareAccelerated(true);
		cap.setSampleBuffers(true);
		cap.setAlphaBits(8);
		cap.setNumSamples(8);
		return cap;
	}

	@Override
	public void setRealized(final boolean realized) {
		ensureNativePeer();
		drawable.setRealized(realized);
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
		if (drawable == null) return;
		drawable.swapBuffers();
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
		return drawable.setContext(newCtx, destroyPrevCtx);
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
	public int getGLEventListenerCount() { return drawable == null ? pendingGlListeners.size() : drawable.getGLEventListenerCount(); }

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
		if (drawable != null) { drawable.setGLEventListenerInitState(listener, initialized); }
	}

	@Override
	public GLEventListener disposeGLEventListener(final GLEventListener listener, final boolean remove) {
		if (drawable == null) {
			if (remove) { pendingGlListeners.remove(listener); }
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
		drawable.setAnimator(animatorControl);
	}

	@Override
	public Thread setExclusiveContextThread(final Thread t) throws GLException {
		ensureNativePeer();
		return drawable.setExclusiveContextThread(t);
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
		if (drawable != null) { drawable.flushGLRunnables(); }
	}

	@Override
	public void destroy() {
		if (drawable != null) { drawable.destroy(); }
	}

	@Override
	public void display() {
		if (drawable != null) { drawable.display(); }
	}

	@Override
	public void setAutoSwapBufferMode(final boolean enable) {
		ensureNativePeer();
		drawable.setAutoSwapBufferMode(enable);
	}

	@Override
	public boolean getAutoSwapBufferMode() { return drawable != null && drawable.getAutoSwapBufferMode(); }

	@Override
	public void setContextCreationFlags(final int flags) {
		ensureNativePeer();
		drawable.setContextCreationFlags(flags);
	}

	@Override
	public int getContextCreationFlags() { return drawable == null ? 0 : drawable.getContextCreationFlags(); }

	@Override
	public GLContext createContext(final GLContext shareWith) {
		ensureNativePeer();
		return drawable.createContext(shareWith);
	}

	@Override
	public GL getGL() { return drawable == null ? null : drawable.getGL(); }

	@Override
	public GL setGL(final GL gl) {
		ensureNativePeer();
		return drawable.setGL(gl);
	}

	@Override
	public Object getUpstreamWidget() { return drawable == null ? null : drawable.getUpstreamWidget(); }

	@Override
	public RecursiveLock getUpstreamLock() { return drawable == null ? null : drawable.getUpstreamLock(); }

	@Override
	public boolean isThreadGLCapable() { return drawable != null && drawable.isThreadGLCapable(); }

	/**
	 * Gets the NEWT window.
	 *
	 * @return the NEWT window
	 */
	public Window getNEWTWindow() { return drawable; }

	/**
	 * Returns whether moving the SWT host left its native peer attached to another shell.
	 */
	public boolean needsNativePeerReparenting() {
		return drawable != null && drawable.isNativeValid() && nativePeerShell != getShell();
	}

	/**
	 * Reparent window.
	 */
	public void reparentWindow() {
		DEBUG.OUT("Entering making GLWindow " + name + " reparent ");
		if (!visible || drawable == null || !drawable.isNativeValid()) return;
		final Window w = drawable;
		setWindowVisible(false);
		w.setFullscreen(true);
		w.setFullscreen(false);
		setWindowVisible(visible);
		nativePeerShell = getShell();
		fixSurfaceScaleOnWindows();
	}

	/**
	 * Sets the window visible.
	 *
	 * @param b
	 *            the new window visible
	 */
	public boolean setWindowVisible(final boolean b) {
		// DEBUG.OUT("Entering making GLWindow " + name + " visible " + b);
		final Window w = drawable;
		if (!w.isNativeValid()) return false;
		// DEBUG.OUT("Make GLWindow " + name + " visible: " + b);
		w.setVisible(b);
		// DEBUG.OUT("Make GLWindow " + name + " visible " + b + " succeeded");
		// surface.synchronizer.signalSurfaceIsRealized();
		return true;
	}

	@Override
	public boolean setFocus() {
		ensureNativePeer();
		if (canvas == null) return false;
		return canvas.setFocus();
	}

	/**
	 * Adds the camera listeners.
	 *
	 * @param camera
	 *            the camera
	 */
	public void addCameraListeners(final IMultiListener camera) {
		WorkbenchHelper.asyncRun(() -> {
			if (isDisposed()) return;
			if (drawable == null || canvas == null || canvas.isDisposed()) {
				if (!pendingCameraListeners.contains(camera)) { pendingCameraListeners.add(camera); }
				return;
			}
			drawable.addKeyListener(camera);
			drawable.addMouseListener(camera);
		});
	}

	/**
	 * Removes the camera listeners.
	 *
	 * @param camera
	 *            the camera
	 */
	public void removeCameraListeners(final IMultiListener camera) {
		WorkbenchHelper.asyncRun(() -> {
			if (isDisposed()) return;
			pendingCameraListeners.remove(camera);
			if (drawable == null || canvas == null || canvas.isDisposed()) return;
			drawable.removeKeyListener(camera);
			drawable.removeMouseListener(camera);
		});
	}

	@Override
	public void setUpdateFPSFrames(final int frames, final PrintStream out) {
		final GamaGLAnimator currentAnimator = animator;
		if (currentAnimator != null) { currentAnimator.setUpdateFPSFrames(frames, out); }
	}

	@Override
	public void resetFPSCounter() {
		final GamaGLAnimator currentAnimator = animator;
		if (currentAnimator != null) { currentAnimator.resetFPSCounter(); }
	}

	@Override
	public int getUpdateFPSFrames() {
		final GamaGLAnimator currentAnimator = animator;
		return currentAnimator == null ? 0 : currentAnimator.getUpdateFPSFrames();

	}

	@Override
	public long getFPSStartTime() {
		final GamaGLAnimator currentAnimator = animator;
		return currentAnimator == null ? 0L : currentAnimator.getFPSStartTime();
	}

	@Override
	public long getLastFPSUpdateTime() {
		final GamaGLAnimator currentAnimator = animator;
		return currentAnimator == null ? 0L : currentAnimator.getLastFPSUpdateTime();

	}

	@Override
	public long getLastFPSPeriod() {
		final GamaGLAnimator currentAnimator = animator;
		return currentAnimator == null ? 0L : currentAnimator.getLastFPSPeriod();
	}

	@Override
	public float getLastFPS() {
		final GamaGLAnimator currentAnimator = animator;
		return currentAnimator == null ? 0f : currentAnimator.getLastFPS();
	}

	@Override
	public int getTotalFPSFrames() {
		final GamaGLAnimator currentAnimator = animator;
		return currentAnimator == null ? 0 : currentAnimator.getTotalFPSFrames();
	}

	@Override
	public long getTotalFPSDuration() {
		final GamaGLAnimator currentAnimator = animator;
		return currentAnimator == null ? 0L : currentAnimator.getTotalFPSDuration();
	}

	@Override
	public float getTotalFPS() {
		final GamaGLAnimator currentAnimator = animator;
		return currentAnimator == null ? 0f : currentAnimator.getTotalFPS();
	}

	@Override
	public void setVisible(final boolean v) {
		// DEBUG.OUT("VISIBLE changed through composite : " + v);
		visible = v;
		if (v && getParent() != null && !getParent().isDisposed()) {
			setMonitor(getParent().getMonitor());
		}
		if (v) { ensureNativePeer(); }
		if (canvas != null && !canvas.isDisposed()) {
			if (v && canvas.getNEWTChild() == null) {
				canvas.setNEWTChild(drawable);
				if (drawable.isNativeValid()) { nativePeerShell = canvas.getShell(); }
			}
			canvas.setVisible(v);
		}
		if (drawable != null) { setWindowVisible(v); }
		if (v) { fixSurfaceScaleOnWindows(); }
		if (!isDisposed()) { super.setVisible(v); }
	}

	/**
	 * Gets the visible status.
	 *
	 * @return the visible status
	 */
	public boolean getVisibleStatus() { return visible; }

	/**
	 * Update visible status.
	 *
	 * @param v
	 *            the v
	 */
	public void updateVisibleStatus(final boolean v) {
		// DEBUG.OUT("VISIBLE changed through display : " + v);
		visible = v;
	}

	@Override
	public GamaGLAnimator getAnimator() { return animator; }

	/**
	 * Starts the animator if needed and ensures it is not paused.
	 */
	public void startAnimator() {
		if (isDisposed() || nativePeerDisposalRequested) return;
		ensureNativePeer();
		final GamaGLAnimator currentAnimator = animator;
		if (currentAnimator == null) return;
		if (!currentAnimator.isStarted()) {
			currentAnimator.start();
			if (GamaPreferences.Experimental.OPENGL_DIAGNOSTICS.getValue()) {
				DEBUG.ERR("[OpenGL animator] display=" + name + " started=" + currentAnimator.isStarted()
						+ " visible=" + visible + " realized=" + isRealized());
			}
		}
		currentAnimator.resume();
	}

	/**
	 *
	 */
	public void pauseAnimator() {
		final GamaGLAnimator currentAnimator = animator;
		if (currentAnimator != null) { currentAnimator.pause(); }
	}

	/**
	 * Resume animator.
	 */
	public void resumeAnimator() {
		final GamaGLAnimator currentAnimator = animator;
		if (currentAnimator != null) { currentAnimator.resume(); }
	}

}
