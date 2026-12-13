/*******************************************************************************************************
 *
 * TestState.java, in gama.api, is part of the source code of the GAMA modeling and simulation platform (v.2025-03).
 *
 * (c) 2007-2026 UMI 209 UMMISCO IRD/SU & Partners (IRIT, MIAT, ESPACE-DEV, CTU)
 *
 * Visit https://github.com/gama-platform/gama for license information and contacts.
 *
 ********************************************************************************************************/
package gama.api.utils.tests;

import gama.api.runtime.scope.IScope;
import gama.api.types.color.GamaColorFactory;
import gama.api.types.color.IColor;
import gama.api.utils.interfaces.IColored;

/**
 * The Enum TestState.
 */
public enum TestState implements IColored {

	INTERRUPTED("interrupted"),
	TIMED_OUT("timeout"),
	/** The aborted. */
	ABORTED("error"),
	/** The failed. */
	FAILED("failed"),
	/** The warning. */
	WARNING("warning"),
	/** The passed. */
	PASSED("passed"),
	/** Tests and assertions whose execution was not reached. */
	NOT_RUN("not reached"),
	/** A test that ran but contained no assertions. */
	EMPTY("empty");

	/** The name. */
	private final String name;

	/**
	 * Instantiates a new test state.
	 *
	 * @param s
	 *            the s
	 */
	TestState(final String s) {
		name = s;
	}

	@Override
	public String toString() {
		return name;
	}

	public boolean isFailure() {
		return this == FAILED || this == ABORTED || this == INTERRUPTED || this == TIMED_OUT;
	}

	/**
	 * Gets the color.
	 *
	 * @return the color
	 */
	@Override
	public IColor getColor(final IScope scope) {
		return switch (this) {
			case FAILED -> GamaColorFactory.get("gamared");
			case NOT_RUN -> GamaColorFactory.get("gamablue");
			case WARNING -> GamaColorFactory.get("gamaorange");
			case PASSED -> GamaColorFactory.get("gamagreen");
			default -> GamaColorFactory.get(83, 95, 107); // GamaColors.toGamaColor(IGamaColors.NEUTRAL.color());
		};
	}
}