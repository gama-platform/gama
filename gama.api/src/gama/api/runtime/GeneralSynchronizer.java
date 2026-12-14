/*******************************************************************************************************
 *
 * GeneralSynchronizer.java, in gama.api, is part of the source code of the GAMA modeling and simulation platform
 * (v.2025-03).
 *
 * (c) 2007-2026 UMI 209 UMMISCO IRD/SU & Partners (IRIT, MIAT, ESPACE-DEV, CTU)
 *
 * Visit https://github.com/gama-platform/gama for license information and contacts.
 *
 ********************************************************************************************************/
package gama.api.runtime;

import java.util.concurrent.locks.AbstractQueuedSynchronizer;

/**
 * A general-purpose synchronization utility that encapsulates a {@link Semaphore} with optional maximum permit
 * control.
 * 
 * <p>
 * GeneralSynchronizer provides a simplified interface to Java's semaphore mechanism while adding the ability to cap
 * the maximum number of permits. This is useful for controlling concurrent access to resources in GAMA simulations,
 * particularly for coordinating parallel simulation execution.
 * </p>
 * 
 * <p>
 * Key features:
 * </p>
 * <ul>
 * <li>Wraps {@link Semaphore} with a cleaner API</li>
 * <li>Supports optional maximum permit limits to prevent permit accumulation</li>
 * <li>Handles InterruptedException internally for simpler client code</li>
 * <li>Provides both single and bulk acquire/release operations</li>
 * </ul>
 * 
 * <p>
 * Typical use case in GAMA: Coordinating the execution of multiple simulations where an experiment thread waits for
 * all simulation threads to complete their step before proceeding to the next cycle.
 * </p>
 * 
 * <p>
 * Usage example:
 * </p>
 * 
 * <pre>
 * // Create a synchronizer for 3 simulations with max 10 permits
 * GeneralSynchronizer sync = GeneralSynchronizer.withInitialAndMaxPermits(0, 10);
 * 
 * // In simulation threads: signal completion
 * sync.release(); // Each simulation releases when done
 * 
 * // In experiment thread: wait for all simulations
 * sync.acquire(3); // Wait for 3 permits (one from each simulation)
 * </pre>
 * 
 * @see Semaphore
 * @see SimulationRunner
 */
public class GeneralSynchronizer {

	/**
	 * Creates a synchronizer with the specified initial permits and no maximum limit.
	 * 
	 * <p>
	 * The returned synchronizer can accumulate an unlimited number of permits through successive
	 * {@link #release()} calls.
	 * </p>
	 * 
	 * @param init
	 *            the initial number of permits available (can be 0 or positive)
	 * @return a new GeneralSynchronizer with the specified initial permits and no maximum
	 */
	public static GeneralSynchronizer withInitialPermits(final int init) {
		return withInitialAndMaxPermits(init, Integer.MAX_VALUE);
	}

	/**
	 * Creates a synchronizer with the specified initial permits and a maximum permit limit.
	 * 
	 * <p>
	 * The maximum limit prevents the synchronizer from accumulating more than {@code max} permits. When the limit is
	 * reached, additional {@link #release()} calls have no effect. This is useful for preventing unbounded permit
	 * growth in scenarios where releases might outpace acquisitions.
	 * </p>
	 * 
	 * @param init
	 *            the initial number of permits available (can be 0 or positive)
	 * @param max
	 *            the maximum number of permits that can be accumulated
	 * @return a new GeneralSynchronizer with the specified initial and maximum permits
	 */
	public static GeneralSynchronizer withInitialAndMaxPermits(final int init, final int max) {
		return new GeneralSynchronizer(init, max);
	}

	/**
	 * Lock-free AQS-backed synchronizer whose permit count is atomically capped at {@link #max}.
	 * Replaces the previous {@code synchronized (this) + Semaphore} double-locking on bounded synchronizers.
	 */
	private static final class CappedSync extends AbstractQueuedSynchronizer {

		private static final long serialVersionUID = 1L;
		private final int max;

		CappedSync(final int init, final int max) {
			this.max = max;
			setState(init);
		}

		@Override
		protected int tryAcquireShared(final int acquires) {
			for (;;) {
				final int available = getState();
				final int remaining = available - acquires;
				if (remaining < 0 || compareAndSetState(available, remaining)) return remaining;
			}
		}

		@Override
		protected boolean tryReleaseShared(final int releases) {
			for (;;) {
				final int current = getState();
				if (current >= max) return false;
				final long sum = (long) current + releases;
				final int next = sum >= max ? max : (int) sum;
				if (compareAndSetState(current, next)) return true;
			}
		}
	}

	/**
	 * Constructs a new GeneralSynchronizer with the specified initial permits and maximum limit.
	 * 
	 * @param n
	 *            the initial number of permits
	 * @param max
	 *            the maximum number of permits allowed
	 */
	private GeneralSynchronizer(final int n, final int max) {
		this.sync = new CappedSync(n, max);
	}

	/** The lock-free AQS synchronizer controlling capped permit access. */
	private final CappedSync sync;

	/**
	 * Releases one permit, returning it to the synchronizer up to the configured maximum cap.
	 */
	public void release() {
		sync.releaseShared(1);
	}

	/**
	 * Acquires one permit from the synchronizer, blocking if necessary until one is available.
	 *
	 * @return {@code true} if a permit was successfully acquired; {@code false} if the calling thread was interrupted
	 *         before a permit became available
	 */
	public boolean acquire() {
		try {
			sync.acquireSharedInterruptibly(1);
			return true;
		} catch (InterruptedException e) {
			Thread.currentThread().interrupt();
			return false;
		}
	}

	/**
	 * Releases the specified number of permits, up to the maximum allowed.
	 *
	 * @param nb
	 *            the number of permits to release (non-positive values are ignored)
	 */
	public void release(final int nb) {
		if (nb <= 0) return;
		sync.releaseShared(nb);
	}

	/**
	 * Acquires the specified number of permits from the synchronizer, blocking if necessary.
	 *
	 * <p>
	 * This method blocks the calling thread until the requested number of permits become available. If the thread is
	 * interrupted while waiting, the interruption is logged, the thread's interrupt flag is restored, and
	 * {@code false} is returned so the caller can react (e.g. abort the current step) rather than silently
	 * proceeding as if all permits were acquired.
	 * </p>
	 *
	 * @param n
	 *            the number of permits to acquire
	 * @return {@code true} if all permits were successfully acquired; {@code false} if the calling thread was
	 *         interrupted before all permits became available
	 */
	public boolean acquire(final int n) {
		if (n <= 0) return true;
		try {
			sync.acquireSharedInterruptibly(n);
			return true;
		} catch (InterruptedException e) {
			Thread.currentThread().interrupt();
			return false;
		}
	}

}
