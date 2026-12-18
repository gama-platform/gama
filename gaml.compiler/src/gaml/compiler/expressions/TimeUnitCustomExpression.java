/*******************************************************************************************************
 *
 * TimeUnitCustomExpression.java, in gama.core, is part of the source code of the GAMA modeling and simulation
 * platform (v.2025-03).
 *
 * (c) 2007-2026 UMI 209 UMMISCO IRD/SU & Partners (IRIT, MIAT, ESPACE-DEV, CTU)
 *
 * Visit https://github.com/gama-platform/gama for license information and contacts.
 *
 ********************************************************************************************************/
package gaml.compiler.expressions;

import java.time.temporal.ChronoUnit;
import java.util.Set;

import gama.api.gaml.types.IType;
import gama.api.runtime.scope.IScope;
import gama.api.types.date.IDate;

/**
 * Class UnitConstantExpression.
 *
 * @author drogoul
 * @since 22 avr. 2014
 *
 */
public class TimeUnitCustomExpression extends UnitConstantExpression<Object> {

	/**
	 * Approximal query.
	 *
	 * @param date
	 *            the date
	 * @param right
	 *            the right
	 * @return the double
	 */
	public static double approximalQuery(final IDate date, final ChronoUnit right) {
		return date.until(date.plus(1l, right), ChronoUnit.SECONDS);
	}

	/** The Constant UNCOMPUTABLE_DURATIONS. */
	private static final Set<String> UNCOMPUTABLE_DURATIONS = Set.of("month", "year", "months", "years", "y");

	/** The is time dependent. */
	final boolean isTimeDependent, isMonth;

	/**
	 * Instantiates a new time unit constant expression.
	 *
	 * @param val
	 *            the val
	 * @param t
	 *            the t
	 * @param name
	 *            the name
	 * @param doc
	 *            the doc
	 * @param names
	 *            the names
	 */
	public TimeUnitCustomExpression(final Object val, final IType<?> t, final String name, final String doc,
			final String[] names) {
		super(val, t, name, doc, names);
		isTimeDependent = UNCOMPUTABLE_DURATIONS.contains(name);
		isMonth = name.startsWith("m");
	}

	@Override
	public Object _value(final IScope scope) {
		return isTimeDependent
				? approximalQuery(scope.getClock().getCurrentDate(), isMonth ? ChronoUnit.MONTHS : ChronoUnit.YEARS)
				: super._value(scope);
	}

	@Override
	public boolean isConst() { return !isTimeDependent; }

	@Override
	public boolean isAllowedInParameters() { return !isTimeDependent; }

	@Override
	public java.time.temporal.ChronoUnit getCalendarChronoUnit() {
		return isTimeDependent ? (isMonth ? ChronoUnit.MONTHS : ChronoUnit.YEARS) : null;
	}

}
