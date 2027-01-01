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
import java.util.function.BooleanSupplier;
import java.util.function.Predicate;

import com.jogamp.opengl.FPSCounter;
import com.jogamp.opengl.GLAnimatorControl;
import com.jogamp.opengl.GLAutoDrawable;

import gama.api.utils.prefs.GamaPreferences;
import gama.api.utils.prefs.IPreferenceChangeListener.IPreferenceAfterChangeListener;
import gama.dev.DEBUG;
import gama.ui.shared.utils.WorkbenchHelper;

/**
 * Standalone single-thread on-demand animator driving a {@link GLAutoDrawable} with adaptive frame pacing (up to 60 Hz
 * by default, or {@link GamaPreferences.Displays#OPENGL_FPS} when {@link GamaPreferences.Displays#OPENGL_CAP_FPS} is
 * enabled), zero-spin idle parking, clean shutdown, pause/resume, and single-frame wakeup support.
 */
public final class GL4Animator implements Runnable, GLAnimatorControl, GLAnimatorControl.UncaughtExceptionHandler {

	private static final int ADAPTIVE_MAX_FPS = 60;
	private static final long ADAPTIVE_MIN_FRAME_NANOS = TimeUnit.SECONDS.toNanos(1) / ADAPTIVE_MAX_FPS;
	private static final long IDLE_PARK_NANOS = TimeUnit.MILLISECONDS.toNanos(50);

	private volatile boolean capFPS = GamaPreferences.Displays.OPENGL_CAP_FPS.getValue();
	private volatile int targetFPS = GamaPreferences.Displays.OPENGL_FPS.getValue();
	private volatile boolean paused;
	private volatile boolean stopRequested;
	private volatile Runnable beforeFrameCallback;
	private volatile BooleanSupplier pendingWorkChecker;
	private volatile Predicate<Boolean> urgentWorkChecker;
	private volatile UncaughtExceptionHandler exceptionHandler;

	private final AtomicBoolean frameRequested = new AtomicBoolean(true);
	private final AtomicBoolean singleFrameRequested = new AtomicBoolean();
	private final GLAutoDrawable window;
	private final Thread animatorThread;

	private final IPreferenceAfterChangeListener<Integer> fpsChanged = newValue -> {
		if (newValue != null) {
			targetFPS = newValue;
			wakeAnimator();
		}
	};

	private final IPreferenceAfterChangeListener<Boolean> capChanged = newValue -> {
		if (newValue != null) {
			capFPS = newValue;
			wakeAnimator();
		}
	};

	private void wakeAnimator() {
		if (animatorThread != null) {
			LockSupport.unpark(animatorThread);
		}
	}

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

	/**
	 * Installs lightweight on-demand work predicates queried on the animator thread: {@code pendingWork} reports
	 * whether a render pass is needed (pending scene delta, camera animation, or command), while {@code urgentWork}
	 * receives the current {@code capFPS} flag and reports whether synchronous work should bypass pacing.
	 */
	public void setWorkCheckers(final BooleanSupplier pendingWork, final Predicate<Boolean> urgentWork) {
		this.pendingWorkChecker = pendingWork;
		this.urgentWorkChecker = urgentWork;
		LockSupport.unpark(animatorThread);
	}

	/** Requests a render pass immediately (wakes idle parking and also renders one frame when paused). */
	public void requestFrame() {
		frameRequested.set(true);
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
		frameRequested.set(true);
		LockSupport.unpark(animatorThread);
		return true;
	}

	@Override
	public void add(final GLAutoDrawable drawable) {}

	@Override
	public void remove(final GLAutoDrawable drawable) {}

	@Override
	public void run() {
		long lastFrameStartNanos = 0L;
		try {
			while (!stopRequested) {
				try {
					final boolean realized = window.isRealized();
					// Check realized before consuming frame requests so wakeups issued while hidden are retained.
					if (!realized) {
						LockSupport.parkNanos(IDLE_PARK_NANOS);
						continue;
					}
					if (paused) {
						if (!singleFrameRequested.getAndSet(false)) {
							LockSupport.parkNanos(IDLE_PARK_NANOS);
							continue;
						}
						frameRequested.set(false);
						lastFrameStartNanos = System.nanoTime();
						runFrame();
						continue;
					}

					final boolean requested = frameRequested.getAndSet(false);
					final BooleanSupplier workCheck = pendingWorkChecker;
					final boolean hasWork = requested || workCheck == null || workCheck.getAsBoolean();
					if (!hasWork) {
						// Nothing changed on screen: park with zero GPU/CPU spin until requestFrame() wakes us.
						LockSupport.parkNanos(IDLE_PARK_NANOS);
						continue;
					}

					final boolean urgent = urgentWorkChecker != null && urgentWorkChecker.test(capFPS);
					final long frameIntervalNanos = resolveFrameIntervalNanos();
					if (!urgent && lastFrameStartNanos != 0L && frameIntervalNanos > 0L) {
						final long waitNanos = frameIntervalNanos - (System.nanoTime() - lastFrameStartNanos);
						if (waitNanos > 0L) {
							// Preserve the wakeup flag while pacing rapid bursts (e.g. high-rate mouse drags).
							if (requested) {
								frameRequested.set(true);
							}
							LockSupport.parkNanos(waitNanos);
							continue;
						}
					}

					singleFrameRequested.set(false);
					lastFrameStartNanos = System.nanoTime();
					runFrame();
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

	private void runFrame() {
		final Runnable beforeFrame = beforeFrameCallback;
		if (beforeFrame != null) {
			beforeFrame.run();
		}
		window.display();
		tickFPS();
	}

	private long resolveFrameIntervalNanos() {
		final int fps = targetFPS;
		if (capFPS && fps > 0) return TimeUnit.SECONDS.toNanos(1) / fps;
		return ADAPTIVE_MIN_FRAME_NANOS;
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
