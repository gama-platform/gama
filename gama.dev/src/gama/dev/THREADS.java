/*******************************************************************************************************
 *
 * THREADS.java, in gama.annotations, is part of the source code of the GAMA modeling and simulation platform
 * .
 *
 * (c) 2007-2026 UMI 209 UMMISCO IRD/SU & Partners (IRIT, MIAT, TLU, CTU)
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
	 * Wait. Make the current thread wait for the specified amount of msec, and
	 * optionnaly outputs a text while it is waiting and a text in case it is
	 * interrupted
	 *
	 * @param title the title
	 * @param msec  the msec
	 * @return true, if successful
	 */
	public static boolean WAIT(final long msec, final String... texts) {
		if (msec == 0)
			return true;
		String title = null, error = null;
		if (texts.length > 0) {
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
			// Restore interrupt status so callers can observe stop/dispose signals.
			Thread.currentThread().interrupt();
			if (error != null) {
				DEBUG.ERR(error);
			}
			// e.printStackTrace();
			return false;
		}
		return true;
	}

}
