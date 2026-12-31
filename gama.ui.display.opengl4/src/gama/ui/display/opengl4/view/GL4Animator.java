/*******************************************************************************************************
 *
 * GL4Animator.java, in gama.ui.display.opengl4, is part of the source code of the GAMA modeling and simulation
 * platform (v.2025-03).
 *
 * (c) 2007-2026 UMI 209 UMMISCO IRD/SU & Partners (IRIT, MIAT, ESPACE-DEV, CTU)
 *
 * Visit https://github.com/gama-platform/gama for license information and contacts.
 *
 ********************************************************************************************************/
package gama.ui.display.opengl4.view;

import java.io.PrintStream;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.locks.LockSupport;

import com.jogamp.opengl.FPSCounter;
import com.jogamp.opengl.GLAnimatorControl;
import com.jogamp.opengl.GLAutoDrawable;

import gama.api.utils.prefs.GamaPreferences;
import gama.api.utils.prefs.IPreferenceChangeListener.IPreferenceAfterChangeListener;
import gama.dev.DEBUG;
import gama.ui.shared.utils.WorkbenchHelper;

/**
 * Standalone single-thread animator driving a {@link GLAutoDrawable} at {@link GamaPreferences.Displays#OPENGL_FPS}
 * with clean shutdown, pause/resume, and single-frame wakeup support for paused displays.
 */
public final class GL4Animator implements Runnable, GLAnimatorControl, GLAnimatorControl.UncaughtExceptionHandler {

	private final IPreferenceAfterChangeListener<Integer> fpsChanged = newValue -> {
		if (newValue != null) {
			targetFPS = newValue;
		}
	};

	private final IPreferenceAfterChangeListener<Boolean> capChanged = newValue -> {
		if (newValue != null) {
			capFPS = newValue;
		}
	};

	private volatile boolean capFPS = GamaPreferences.Displays.OPENGL_CAP_FPS.getValue();
	private volatile int targetFPS = GamaPreferences.Displays.OPENGL_FPS.getValue();
	private volatile boolean paused;
	private volatile boolean stopRequested;
	private volatile Runnable beforeFrameCallback;
	private volatile UncaughtExceptionHandler exceptionHandler;

	private final AtomicBoolean singleFrameRequested = new AtomicBoolean();
	private final GLAutoDrawable window;
	private final Thread animatorThread;

	private int fpsUpdateFramesInterval = FPSCounter.DEFAULT_FRAMES_PER_INTERVAL;
	private long fpsStartTime;
	private long fpsLastUpdateTime;
	private long fpsLastPeriod;
	private long fpsTotalDuration;
	private int fpsTotalFrames;
	private float fpsLast;
	private float fpsTotal;

	/**
	 * Creates a standalone animator attached to {@code window}.
	 *
	 * @param window
	 *            the native OpenGL drawable to drive
	 */
	public GL4Animator(final GLAutoDrawable window) {
		this(window, "GL4 Animator");
	}

	/**
	 * Creates a standalone animator attached to {@code window} with a descriptive thread name.
	 *
	 * @param window
	 *            the native OpenGL drawable to drive
	 * @param threadName
	 *            name assigned to the dedicated platform thread
	 */
	public GL4Animator(final GLAutoDrawable window, final String threadName) {
		this.window = window;
		this.window.setAnimator(this);
		this.animatorThread = Thread.ofPlatform().daemon(true).name(threadName).unstarted(this);
		GamaPreferences.Displays.OPENGL_FPS.onChange(fpsChanged);
		GamaPreferences.Displays.OPENGL_CAP_FPS.onChange(capChanged);
		setUpdateFPSFrames(FPSCounter.DEFAULT_FRAMES_PER_INTERVAL, null);
	}

	/** Installs a lightweight callback invoked on the animator thread immediately before each display pass. */
	public void setBeforeFrameCallback(final Runnable callback) { this.beforeFrameCallback = callback; }

	/** Requests one render pass even when the animator is paused (for picks, snapshots, or camera edits). */
	public void requestFrame() {
		singleFrameRequested.set(true);
		LockSupport.unpark(animatorThread);
	}

	@Override
	public void resetFPSCounter() {
		fpsStartTime = TimeUnit.NANOSECONDS.toMillis(System.nanoTime());
		fpsLastUpdateTime = fpsStartTime;
		fpsLastPeriod = 0;
		fpsTotalFrames = 0;
		fpsLast = 0f;
		fpsTotal = 0f;
		fpsTotalDuration = 0;
	}

	@Override
	public int getUpdateFPSFrames() { return fpsUpdateFramesInterval; }

	@Override
	public long getFPSStartTime() { return fpsStartTime; }

	@Override
	public long getLastFPSUpdateTime() { return fpsLastUpdateTime; }

	@Override
	public long getLastFPSPeriod() { return fpsLastPeriod; }

	@Override
	public float getLastFPS() { return fpsLast; }

	@Override
	public int getTotalFPSFrames() { return fpsTotalFrames; }

	@Override
	public long getTotalFPSDuration() { return fpsTotalDuration; }

	@Override
	public float getTotalFPS() { return fpsTotal; }

	@Override
	public void setUpdateFPSFrames(final int frames, final PrintStream out) {
		fpsUpdateFramesInterval = frames;
	}

	@Override
	public boolean isStarted() { return animatorThread.isAlive(); }

	@Override
	public Thread getThread() { return animatorThread; }

	@Override
	public boolean start() {
		stopRequested = false;
		if (!animatorThread.isAlive() && animatorThread.getState() == Thread.State.NEW) {
			resetFPSCounter();
			animatorThread.start();
			return true;
		}
		return animatorThread.isAlive();
	}

	@Override
	public boolean stop() {
		stopRequested = true;
		singleFrameRequested.set(false);
		LockSupport.unpark(animatorThread);
		if (!animatorThread.isAlive()) {
			removePreferenceListeners();
			return true;
		}
		// Never block the SWT UI thread or the animator thread itself during shutdown to prevent deadlock.
		if (WorkbenchHelper.isDisplayThread() || Thread.currentThread() == animatorThread) return true;
		try {
			animatorThread.join(2000);
		} catch (final InterruptedException e) {
			Thread.currentThread().interrupt();
		}
		return !animatorThread.isAlive();
	}

	private void removePreferenceListeners() {
		GamaPreferences.Displays.OPENGL_FPS.removeChangeListener(fpsChanged);
		GamaPreferences.Displays.OPENGL_CAP_FPS.removeChangeListener(capChanged);
	}

	@Override
	public boolean isAnimating() { return isStarted() && !paused && !stopRequested; }

	@Override
	public boolean isPaused() { return paused; }

	@Override
	public boolean pause() {
		paused = true;
		return true;
	}

	@Override
	public boolean resume() {
		paused = false;
		LockSupport.unpark(animatorThread);
		return true;
	}

	@Override
	public void add(final GLAutoDrawable drawable) {}

	@Override
	public void remove(final GLAutoDrawable drawable) {}

	@Override
	public void run() {
		try {
			while (!stopRequested) {
				final long frameStart = System.nanoTime();
				try {
					final boolean realized = window.isRealized();
					// Check realized before consuming singleFrameRequested so wakeups issued while hidden are retained.
					if (!realized) {
						LockSupport.parkNanos(TimeUnit.MILLISECONDS.toNanos(50));
						continue;
					}
					final boolean forceSingle = singleFrameRequested.getAndSet(false);
					if (paused && !forceSingle) {
						LockSupport.parkNanos(TimeUnit.MILLISECONDS.toNanos(50));
						continue;
					}
					final Runnable beforeFrame = beforeFrameCallback;
					if (beforeFrame != null) {
						beforeFrame.run();
					}
					window.display();
					tickFPS();
					final int fps = targetFPS;
					if (!paused && capFPS && fps > 0) {
						final long remaining = TimeUnit.SECONDS.toNanos(1) / fps
								- (System.nanoTime() - frameStart);
						if (remaining > 0) {
							LockSupport.parkNanos(remaining);
						}
					}
				} catch (final RuntimeException ex) {
					final UncaughtExceptionHandler handler = exceptionHandler;
					if (handler != null) {
						handler.uncaughtException(this, window, ex);
					} else {
						uncaughtException(this, window, ex);
					}
				}
			}
		} finally {
			removePreferenceListeners();
		}
	}

	@Override
	public UncaughtExceptionHandler getUncaughtExceptionHandler() {
		return exceptionHandler != null ? exceptionHandler : this;
	}

	@Override
	public void setUncaughtExceptionHandler(final UncaughtExceptionHandler handler) {
		this.exceptionHandler = handler;
	}

	@Override
	public void uncaughtException(final GLAnimatorControl animator, final GLAutoDrawable drawable,
			final Throwable cause) {
		DEBUG.ERR("Uncaught exception in GL4 animator & canvas: " + cause.getMessage(), cause);
	}

	/** Advances frame counters and recomputes rolling FPS once per configured interval. */
	public void tickFPS() {
		fpsTotalFrames++;
		if (fpsUpdateFramesInterval > 0 && fpsTotalFrames % fpsUpdateFramesInterval == 0) {
			final long now = TimeUnit.NANOSECONDS.toMillis(System.nanoTime());
			fpsLastPeriod = Math.max(now - fpsLastUpdateTime, 1L);
			fpsLast = fpsUpdateFramesInterval * 1000f / fpsLastPeriod;
			fpsTotalDuration = Math.max(now - fpsStartTime, 1L);
			fpsTotal = fpsTotalFrames * 1000f / fpsTotalDuration;
			fpsLastUpdateTime = now;
		}
	}
}
