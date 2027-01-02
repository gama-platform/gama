/*******************************************************************************************************
 *
 * SimulationClock.java, in gama.core, is part of the source code of the GAMA modeling and simulation platform
 * (v.2025-03).
 *
 * (c) 2007-2026 UMI 209 UMMISCO IRD/SU & Partners (IRIT, MIAT, ESPACE-DEV, CTU)
 *
 * Visit https://github.com/gama-platform/gama for license information and contacts.
 *
 ********************************************************************************************************/
package gama.core.simulation;

import java.time.DateTimeException;
import java.time.temporal.ChronoUnit;
import java.util.concurrent.locks.LockSupport;

import gama.api.exceptions.GamaRuntimeException;
import gama.api.gaml.types.GamaDateType;
import gama.api.kernel.simulation.IClock;
import gama.api.kernel.simulation.IExperimentAgent;
import gama.api.kernel.simulation.ITopLevelAgent;
import gama.api.kernel.species.IModelSpecies;
import gama.api.runtime.scope.IScope;
import gama.api.types.date.IDate;
import gama.gaml.operators.Dates;

/**
 * The class SimulationClock. Implements a clock for simulations.
 *
 * @author drogoul
 * @since 13 déc. 2011
 *
 */
/**
 * @author administrateur
 *
 */
public class SimulationClock implements IClock {

	/** Maximum single park interval so live speed-slider reductions take effect promptly during long delays. */
	private static final long MAX_PARK_NANOS = 50_000_000L;

	/** Remaining-time threshold below which coarse 70% parks switch to shorter halved parks. */
	private static final long COARSE_PARK_THRESHOLD_NANOS = 2_000_000L;

	/** Final spin-wait window absorbing OS scheduler jitter without burning noticeable CPU. */
	private static final long SPIN_THRESHOLD_NANOS = 800_000L;

	/** Upper bound on nanosecond delays so {@code deadline - System.nanoTime()} never overflows signed {@code long}. */
	private static final long MAX_DELAY_NANOS = Long.MAX_VALUE / 2L;

	/** The number of simulation cycles elapsed so far (single-writer volatile avoids LOCK XADD). */
	private volatile int cycle = 0;

	/** Model time elapsed since {@link #startingDate}, in milliseconds; used to compute {@link #currentDate} lazily. */
	protected volatile long elapsedMillis = 0L;

	/**
	 * The length (in model time) of the interval between two cycles. Default is 1 (or 1 second if time matters). Step
	 * can be smaller than 1 (to express an interval smaller than one second).
	 */
	private double step = GamaDateType.DATES_TIME_STEP.getValue();

	/** Cached {@code (long) (step * 1000)} to avoid recomputing on every cycle. */
	private long stepInMillis = (long) (step * 1000);

	/** The duration (in milliseconds) of the last cycle elapsed. */
	protected volatile long duration = 0;

	/** High-resolution monotonic duration of the last cycle, in nanoseconds. */
	protected volatile long durationNanos = 0;

	/**
	 * The total duration in milliseconds since the beginning of the simulation.
	 */
	protected volatile long totalDuration = 0;

	/** Cumulative monotonic duration across all cycles, in nanoseconds (preserves sub-ms accuracy). */
	protected volatile long totalDurationNanos = 0;

	/**
	 * Monotonic start timestamp (via {@link System#nanoTime()}) of the current cycle.
	 */
	private long start = 0;

	/** The starting date. */
	protected volatile IDate startingDate = null;

	/** Immutable pair so concurrent UI readers never observe a date paired with a different elapsed-time marker. */
	public record CachedDate(IDate startingDate, long elapsedMillis, IDate date) {}

	/** Lazily materialized current date paired atomically with its starting date and elapsed milliseconds. */
	protected volatile CachedDate cachedDate = null;

	/** The output current date as duration. */
	private final boolean outputAsDuration;

	/** The clock scope. */
	private final IScope clockScope;

	/**
	 * Instantiates a new simulation clock.
	 *
	 * @param scope
	 *            the scope
	 */
	public SimulationClock(final IScope scope) {
		final IModelSpecies model = scope.getModel();
		outputAsDuration = model == null ? true : !model.getDescription().isStartingDateDefined();
		this.clockScope = scope;
	}

	/**
	 * @throws GamaRuntimeException
	 *             Sets a new value to the cycle.
	 * @param i
	 *            the new value
	 */

	// FIXME Make setCycle() or incrementCycle() advance the other variables as
	// well, so as to allow writing
	// "cycle <- cycle + 1" in GAML and have the correct information computed.
	@Override
	public void setCycle(final int i) throws GamaRuntimeException {
		if (i < 0) throw GamaRuntimeException.error("The current cycle of a simulation cannot be negative", clockScope);
		final int previous = cycle;
		if (i < previous)
			throw GamaRuntimeException.error("The current cycle of a simulation cannot be set backwards", clockScope);
		cycle = i;
		elapsedMillis += stepInMillis * (long) (i - previous);
	}

	@Override
	public void setCycleNoCheck(final int i) throws GamaRuntimeException {
		if (i < 0) throw GamaRuntimeException.error("The current cycle of a simulation cannot be negative", clockScope);
		final int previous = cycle;
		cycle = i;
		elapsedMillis += stepInMillis * (long) (i - previous);
	}

	/**
	 * Increment cycle.
	 */
	@Override
	public void incrementCycle() {
		cycle = cycle + 1;
		elapsedMillis += stepInMillis;
	}

	/**
	 * Reset cycles.
	 */
	@Override
	public void resetCycles() {
		cycle = 0;
		elapsedMillis = 0L;
		startingDate = null;
		cachedDate = null;
	}

	/**
	 * Returns the current value of cycle
	 */
	@Override
	public int getCycle() { return cycle; }

	/**
	 * Gets the current value of time in the simulation
	 *
	 * @return a positive double
	 */
	@Override
	public double getTimeElapsedInSeconds() {
		return elapsedMillis / 1000.0;
	}

	@Override
	public void setStep(final double exp) throws GamaRuntimeException {
		if (exp <= 0) throw GamaRuntimeException
				.error("The interval between two cycles of a simulation cannot be negative or null", clockScope);
		step = exp;
		stepInMillis = (long) (exp * 1000);
	}

	/**
	 * Return the current value of step
	 *
	 * @return a positive double
	 */
	@Override
	public double getStepInSeconds() { return step; }

	/**
	 * Gets the step in millis.
	 *
	 * @return the step in millis
	 */
	@Override
	public long getStepInMillis() { return stepInMillis; }

	/**
	 * Initializes start at the beginning of a step
	 */
	@Override
	public void resetDuration() {
		start = System.nanoTime();
	}

	/**
	 * Reset total duration.
	 */
	@Override
	public void resetTotalDuration() {
		resetDuration();
		duration = 0;
		durationNanos = 0;
		totalDuration = 0;
		totalDurationNanos = 0;
	}

	/**
	 * Computes the duration using monotonic {@link System#nanoTime()} to avoid NTP jumps and sub-ms truncation.
	 */
	private void computeDuration() {
		final long elapsedNanos = start == 0L ? 0L : Math.max(0L, System.nanoTime() - start);
		durationNanos = elapsedNanos;
		totalDurationNanos += elapsedNanos;
		duration = elapsedNanos / 1_000_000L;
		totalDuration = totalDurationNanos / 1_000_000L;
	}

	/**
	 * Gets the duration (in milliseconds) of the latest cycle elapsed so far
	 *
	 * @return a duration in milliseconds
	 */
	@Override
	public long getDuration() { return duration; }

	/**
	 * Gets the average duration (in milliseconds) over
	 *
	 * @return a duration in milliseconds
	 */
	@Override
	public double getAverageDuration() {
		final int c = cycle;
		if (c == 0) return 0;
		return (totalDurationNanos / 1_000_000.0) / c;
	}

	/**
	 * Gets the total duration in milliseconds since the beginning of the current simulation.
	 *
	 * @return a duration in milliseconds
	 */
	@Override
	public long getTotalDuration() { return totalDuration; }

	/**
	 * Step.
	 *
	 * @param scope
	 *            the scope
	 */
	@Override
	public void step() {
		incrementCycle();
		computeDuration();
		waitDelay();
	}

	/**
	 * Converts a positive finite delay in milliseconds to nanoseconds, clamped to {@link #MAX_DELAY_NANOS}.
	 */
	private static long delayMillisToNanos(final double delayMs) {
		final double nanos = delayMs * 1_000_000.0;
		return nanos >= MAX_DELAY_NANOS ? MAX_DELAY_NANOS : (long) nanos;
	}

	/**
	 * Wait delay.
	 */
	@Override
	public void waitDelay() {
		double delayMs = getDelayInMilliseconds();
		if (!(delayMs > 0d) || !Double.isFinite(delayMs)) return;
		// Anchor the deadline to the monotonic cycle start so sub-ms elapsed work is preserved (avoiding
		// millisecond truncation of `duration`) and post-computeDuration overhead is accounted for.
		final long baseStart = start != 0L ? start : System.nanoTime() - durationNanos;
		final long delayNanos = delayMillisToNanos(delayMs);
		if (durationNanos >= delayNanos) return;

		long deadline = baseStart + delayNanos;
		long remaining;
		while ((remaining = deadline - System.nanoTime()) > 0L) {
			if (Thread.currentThread().isInterrupted() || clockScope.interrupted()) return;
			if (remaining > COARSE_PARK_THRESHOLD_NANOS) {
				// Park for ~70% of remaining time (capped at 50 ms): macOS timer coalescing overshoots
				// Thread.sleep / parkNanos by ~20-27%, so shrinking parks land before the deadline instead
				// of turning a 25 ms minimum_cycle_duration into 30+ ms.
				final long park = Math.min(MAX_PARK_NANOS, (remaining * 7L) / 10L);
				LockSupport.parkNanos(this, park);
				// Re-read the target delay after coarse parks so speed-slider reductions take effect promptly.
				final double updatedMs = getDelayInMilliseconds();
				if (updatedMs != delayMs) {
					delayMs = updatedMs;
					if (!(delayMs > 0d) || !Double.isFinite(delayMs)) return;
					deadline = baseStart + delayMillisToNanos(delayMs);
				}
			} else if (remaining > SPIN_THRESHOLD_NANOS) {
				LockSupport.parkNanos(this, remaining >>> 1);
			} else {
				Thread.onSpinWait();
			}
		}
	}

	/**
	 * Reset.
	 *
	 * @throws GamaRuntimeException
	 *             the gama runtime exception
	 */
	@Override
	public void reset() throws GamaRuntimeException {
		resetCycles();
		resetTotalDuration();
	}

	/**
	 * Begin cycle.
	 */
	@Override
	public void beginCycle() {
		resetDuration();
	}

	/**
	 * Gets the info appended to an existing StringBuilder
	 *
	 * @param sb
	 *            the info string builder
	 * @return the info
	 */
	@Override
	public StringBuilder getInfo(final StringBuilder sb) {
		final int c = getCycle();
		final ITopLevelAgent agent = clockScope.getRoot();
		if (agent != null) {
			sb.append(agent.getName()).append(": ").append(c).append(c <= 1 ? " cycle " : " cycles ")
					.append("elapsed ");

			try {
				IDate d = getCurrentDate();
				final String date = outputAsDuration ? Dates.asDuration(getStartingDate(), d)
						: d.toString("uuuu-MM-dd HH:mm:ss", "en");
				sb.append("[").append(date).append("]");
			} catch (final DateTimeException e) {}
		}
		return sb;
	}

	/**
	 * Gets the delay in milliseconds.
	 *
	 * @return the delay in milliseconds
	 */
	@Override
	public double getDelayInMilliseconds() {
		final IExperimentAgent agent = clockScope.getExperiment();
		return agent == null ? 0 : agent.getMinimumDurationInMillis();
	}

	/**
	 * Gets the current date, materialized lazily from {@link #startingDate} and {@link #elapsedMillis}.
	 *
	 * @return the current date
	 */
	@Override
	public IDate getCurrentDate() {
		final long elapsed = elapsedMillis;
		final IDate startDate = getStartingDate();
		final CachedDate cached = cachedDate;
		if (cached != null && cached.elapsedMillis() == elapsed && cached.startingDate() == startDate)
			return cached.date();
		final IDate computed = elapsed == 0L ? startDate : startDate.plus(elapsed, 1, ChronoUnit.MILLIS);
		cachedDate = new CachedDate(startDate, elapsed, computed);
		return computed;
	}

	/**
	 * Gets the starting date.
	 *
	 * @return the starting date
	 */
	@Override
	public IDate getStartingDate() {
		if (startingDate == null) { setStartingDate(GamaDateType.DATES_STARTING_DATE.getValue()); }
		return startingDate;
	}

	/**
	 * Sets the starting date.
	 *
	 * @param starting_date
	 *            the new starting date
	 */
	@Override
	public void setStartingDate(final IDate starting_date) {
		this.startingDate = starting_date;
		this.elapsedMillis = 0L;
		this.cachedDate = starting_date == null ? null : new CachedDate(starting_date, 0L, starting_date);
		this.cycle = 0;
	}

	/**
	 * Sets the current date.
	 *
	 * @param date
	 *            the new current date
	 */
	@Override
	public void setCurrentDate(final IDate date) {
		if (date == null) {
			cachedDate = null;
			return;
		}
		final IDate startDate = getStartingDate();
		final long ms = startDate.until(date, ChronoUnit.MILLIS);
		elapsedMillis = ms;
		cachedDate = new CachedDate(startDate, ms, date);
	}

}
