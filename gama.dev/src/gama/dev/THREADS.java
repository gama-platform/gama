/*******************************************************************************************************
 *
 * THREADS.java, in gama.annotations, is part of the source code of the GAMA modeling and simulation platform
 * .
 *
 * (c) 2007-2024 UMI 209 UMMISCO IRD/SU & Partners (IRIT, MIAT, TLU, CTU)
 *
 * Visit https://github.com/gama-platform/gama for license information and contacts.
 *
 ********************************************************************************************************/
package gama.dev;

/**
 * The Class THREADS.
 */
public class THREADS {

	/**
	 * Wait. Make the current thread wait for the specified amount of milliseconds without varargs allocation.
	 * Restores the interrupt status if interrupted so stop/dispose signals are not lost.
	 *
	 * @param msec
	 *            the duration in milliseconds
	 * @return true if the wait completed normally, false if interrupted
	 */
	public static boolean WAIT(final long msec) {
		if (msec <= 0) return true;
		try {
			Thread.sleep(msec);
		} catch (InterruptedException e) {
			Thread.currentThread().interrupt();
			return false;
		}
		return true;
	}

	/**
	 * Wait. Make the current thread wait for the specified amount of msec, and
	 * optionnaly outputs a text while it is waiting and a text in case it is
	 * interrupted
	 *
	 * @param title the title
	 * @param msec  the msec
	 * @return true, if successful
	 */
	public static boolean WAIT(final long msec, final String... texts) {
		if (msec <= 0)
			return true;
		String title = null, error = null;
		if (texts != null && texts.length > 0) {
			title = texts[0];
			if (texts.length > 1) {
				error = texts[1];
			}
		}
		try {
			if (title != null) {
				DEBUG.OUT(title + ". Waiting " + msec + "ms.");
			}
			Thread.sleep(msec);
		} catch (InterruptedException e) {
			// Restore interrupt status so callers waiting for cancellation/shutdown observe it.
			Thread.currentThread().interrupt();
			if (error != null) {
				DEBUG.ERR(error);
			}
			return false;
		}
		return true;
	}

}
