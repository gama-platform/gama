/*******************************************************************************************************
 *
 * LoopStatement.java, in gama.api, is part of the source code of the GAMA modeling and simulation platform (v.2025-03).
 *
 * (c) 2007-2026 UMI 209 UMMISCO IRD/SU & Partners (IRIT, MIAT, ESPACE-DEV, CTU)
 *
 * Visit https://github.com/gama-platform/gama for license information and contacts.
 *
 ********************************************************************************************************/
package gama.gaml.statements;

import java.util.EnumSet;

import gama.annotations.doc;
import gama.annotations.example;
import gama.annotations.facet;
import gama.annotations.facets;
import gama.annotations.inside;
import gama.annotations.symbol;
import gama.annotations.usage;
import gama.annotations.constants.IKeyword;
import gama.annotations.support.IConcept;
import gama.annotations.support.ISymbolKind;
import gama.annotations.support.ITypeProvider;
import gama.api.annotations.serializer;
import gama.api.annotations.validator;
import gama.api.compilation.IInternalFacets;
import gama.api.compilation.descriptions.IDescription;
import gama.api.compilation.descriptions.IDescriptionValidator;
import gama.api.compilation.serialization.ISymbolSerializer;
import gama.api.compilation.validation.Assert;
import gama.api.constants.IGamlIssue;
import gama.api.exceptions.GamaRuntimeException;
import gama.api.gaml.expressions.IExpression;
import gama.api.gaml.expressions.IExpressionDescription;
import gama.api.gaml.statements.AbstractStatementSequence;
import gama.api.gaml.statements.IStatement.Breakable;
import gama.api.gaml.types.Cast;
import gama.api.gaml.types.IType;
import gama.api.gaml.types.Types;
import gama.api.runtime.scope.FlowStatus;
import gama.api.runtime.scope.IScope;
import gama.api.types.list.GamaListFactory;
import gama.api.types.misc.IContainer;
import gama.gaml.statements.LoopStatement.LoopSerializer;
import gama.gaml.statements.LoopStatement.LoopValidator;

// A group of commands that can be executed repeatedly.

/**
 * The Class LoopStatement.
 */

/**
 * The Class LoopStatement.
 */

/**
 * The Class LoopStatement.
 */
@symbol (
		name = IKeyword.LOOP,
		kind = ISymbolKind.SEQUENCE_STATEMENT,
		with_sequence = true,
		breakable = true,
		continuable = true,
		concept = { IConcept.LOOP })
@facets (
		value = { @facet (
				name = IKeyword.FROM,
				type = { IType.INT, IType.FLOAT },
				requires = IKeyword.TO,
				optional = true,
				doc = @doc ("an int or float expression giving the inclusive initial value, evaluated once at loop entry")),
				@facet (
						name = IKeyword.TO,
						type = { IType.INT, IType.FLOAT },
						requires = IKeyword.FROM,
						optional = true,
						doc = @doc ("an int or float expression giving the inclusive destination, evaluated once at loop entry; it is visited only if reached by the step")),
				@facet (
						name = IKeyword.STEP,
						type = { IType.INT, IType.FLOAT },
						optional = true,
						doc = @doc ("an int or float increment evaluated once at loop entry. If omitted, it is +1 for ascending bounds and -1 for descending bounds. An explicit step pointing away from the destination produces no iterations. A zero step repeats the initial value until interrupted, except that equal bounds always execute once")),
				@facet (
						name = IKeyword.NAME,
						declares_new_temp = true,
						type = ITypeProvider.INFERRED_TYPE,
						optional = true,
						doc = @doc ("a temporary variable name")),
				@facet (
						name = IKeyword.OVER,
						type = { IType.CONTAINER, IType.POINT },
						excludes = { IKeyword.WHILE, IKeyword.FROM, IKeyword.TO },
						optional = true,
						doc = @doc ("a list, point, matrix or map expression")),
				@facet (
						name = IKeyword.WHILE,
						type = IType.BOOL,
						excludes = { IKeyword.FROM, IKeyword.TO },
						optional = true,
						doc = @doc ("a boolean expression")),
				@facet (
						name = IKeyword.TIMES,
						type = IType.INT,
						excludes = { IKeyword.OVER, IKeyword.WHILE, IKeyword.FROM, IKeyword.TO },
						optional = true,
						doc = @doc ("an int expression")) },
		omissible = IKeyword.NAME)
@inside (
		kinds = { ISymbolKind.BEHAVIOR, ISymbolKind.SEQUENCE_STATEMENT, ISymbolKind.LAYER })
@doc (
		value = "Allows the agent to perform the same set of statements either a fixed number of times, while a condition is true, by progressing over a collection of elements, or along an interval of numbers. A while loop whose condition remains true, or a zero-step numeric loop with unequal bounds, can run indefinitely unless interrupted, for example by break. Such loops can block the execution of the whole model.",
		usages = { @usage (
				value = "The basic syntax for repeating a fixed number of times a set of statements is:",
				examples = { @example (
						value = "loop times: an_int_expression {",
						isExecutable = false),
						@example (
								value = "     // [statements]",
								isExecutable = false),
						@example (
								value = "}",
								isExecutable = false),
						@example (
								value = "int sumTimes <- 1;",
								isTestOnly = true),
						@example (
								value = "loop times: 3 {sumTimes <- sumTimes + sumTimes;}",
								isTestOnly = true),
						@example (
								var = "sumTimes",
								equals = "8",
								isTestOnly = true) }),
				@usage (
						value = "The basic syntax for repeating a set of statements while a condition holds is:",
						examples = { @example (
								value = "loop while: a_bool_expression {",
								isExecutable = false),
								@example (
										value = "     // [statements]",
										isExecutable = false),
								@example (
										value = "}",
										isExecutable = false),
								@example (
										value = "int sumWhile <- 1;",
										isTestOnly = true),
								@example (
										value = "loop while: (sumWhile < 5) {sumWhile <- sumWhile + sumWhile;}",
										isTestOnly = true),
								@example (
										var = "sumWhile",
										equals = "8",
										isTestOnly = true) }),
				@usage (
						value = "The basic syntax for repeating a set of statements by progressing over a container or a point is:",
						examples = { @example (
								value = "loop a_temp_var over: a_collection_expression {",
								isExecutable = false),
								@example (
										value = "     // [statements]",
										isExecutable = false),
								@example (
										value = "}",
										isExecutable = false) }),
				@usage (
						value = "A numeric loop visits an inclusive range, using +1 for ascending bounds or -1 for descending bounds when step: is omitted:",
						examples = { @example (
								value = "loop a_temp_var from: numeric_expression_1 to: numeric_expression_2 {",
								isExecutable = false),
								@example (
										value = "     // [statements]",
										isExecutable = false),
								@example (
										value = "}",
										isExecutable = false) }),
				@usage (
						value = "An explicit step keeps its sign. A positive step with descending bounds or a negative step with ascending bounds executes zero iterations. Equal bounds execute once, regardless of the step:",
						examples = { @example (
								value = "loop a_temp_var from: numeric_expression_1 to: numeric_expression_2 step: numeric_expression_3 {",
								isExecutable = false),
								@example (
										value = "     // [statements]",
										isExecutable = false),
								@example (
										value = "}",
										isExecutable = false),
								@example (
										value = "int sumFor <- 0;",
										isTestOnly = true),
								@example (
										value = "loop i from: 10 to: 30 step: 10 {sumFor <- sumFor + i;}",
										isTestOnly = true),
								@example (
										var = "sumFor",
										equals = "60",
										isTestOnly = true) }),
				@usage (
						value = "In container and numeric loops, the name facet declares a temporary variable scoped to the loop body. It takes each element or numeric value in turn. Assigning to this variable does not change the numeric loop's internal counter. For example:",
						examples = { @example (
								value = "int a <- 0;"),
								@example (
										value = "loop i over: [10, 20, 30] {"),
								@example (
										value = "     a <- a + i;"),
								@example (
										value = "} // a now equals 60"),
								@example (
										var = "a",
										equals = "60",
										isTestOnly = true) }),
				@usage (
						value = "The from:, to: and step: expressions are evaluated once before iteration; changing their source variables inside the body does not affect the current loop. The index is an int when all supplied facets are ints, otherwise a float. The destination is included only if reached without overshooting; floating-point rounding can affect this. A zero step repeats the initial value for unequal bounds until interrupted, but equal bounds execute once. A float step too small to change the counter can also prevent progress. With the automatic step, from: 0 to: -1 visits 0 and -1, so it is not an empty range. For list indices, supply step: 1 to skip empty lists, or prefer over: when indices are unnecessary:",
						examples = { @example (
								value = "list the_list <-list (species_of (self));"),
								@example (
										value = "loop i from: 0 to: length (the_list) - 1 step: 1 {"),
								@example (
										value = "     ask the_list[i] {"),
								@example (
										value = "        // ..."),
								@example (
										value = "     }"),
								@example (
										value = "} // every agent of the list is asked to do something") }),
				@usage (
						value = "Examples of numeric loop conventions:",
						examples = { @example (
								value = "loop i from: 0 to: -1 { write i; } // 0, -1",
								isExecutable = false),
								@example (
										value = "loop i from: 0 to: -1 step: 1 { write i; } // no iterations",
										isExecutable = false),
								@example (
										value = "loop i from: 0 to: 3 step: -1 { write i; } // no iterations",
										isExecutable = false),
								@example (
										value = "loop i from: 0 to: 5 step: 2 { write i; } // 0, 2, 4",
										isExecutable = false),
								@example (
										value = "loop i from: 1 to: 1 step: 0 { write i; } // 1, once",
										isExecutable = false),
								@example (
										value = "loop i from: 0 to: 1 step: 0 { write i; break; } // 0; break prevents endless repetition",
										isExecutable = false) }) })
@serializer (LoopSerializer.class)
@validator (LoopValidator.class)
@SuppressWarnings ({ "rawtypes" })
public class LoopStatement extends AbstractStatementSequence implements Breakable {

	/**
	 * The Class LoopValidator.
	 */
	public static class LoopValidator implements IDescriptionValidator<IDescription> {

		/**
		 * Method validate()
		 *
		 * @see gama.api.compilation.descriptions.IDescriptionValidator#validate(gama.api.compilation.descriptions.IDescription)
		 */
		@Override
		public void validate(final IDescription description) {
			final IExpressionDescription times = description.getFacet(TIMES);
			final IExpressionDescription over = description.getFacet(OVER);
			final IExpressionDescription from = description.getFacet(FROM);
			final IExpressionDescription cond = description.getFacet(WHILE);
			IExpressionDescription name = description.getFacet(NAME);
			if (name != null && name.isConst() && name.toString().startsWith(IInternalFacets.INTERNAL)) { name = null; }
			// See Issue #3085
			if (name != null) { Assert.nameIsValid(description); }
			if (times != null) {
				processTimes(description, name);
			} else if (over != null) {
				processOver(description, name);
			} else if (cond != null) {
				processCond(description, name);
			} else if (from != null) {
				processFromTo(description, name);
			} else {
				description.error(
						"Missing the definition of the kind of loop to perform (times, over, while, from/to)",
						IGamlIssue.MISSING_FACET);
			}
		}

		/**
		 * Process fromExpression toExpression.
		 *
		 * @param description
		 *            the description
		 * @param name
		 *            the name
		 */
		private void processFromTo(final IDescription description, final IExpressionDescription name) {
			if (name == null) {
				description.error("No variable has been declared", IGamlIssue.MISSING_NAME, NAME);
				return;
			}
		}

		/**
		 * Process fromExpression toExpression.
		 *
		 * @param description
		 *            the description
		 * @param name
		 *            the name
		 */
		private void processCond(final IDescription description, final IExpressionDescription name) {
			if (name != null) { description.error("No variable should be declared", IGamlIssue.UNUSED, WHILE, NAME); }
		}

		/**
		 * Process over.
		 *
		 * @param description
		 *            the description
		 * @param name
		 *            the name
		 */
		private void processOver(final IDescription description, final IExpressionDescription name) {
			if (name == null) { description.error("No variable has been declared", IGamlIssue.MISSING_NAME, OVER); }
		}

		/**
		 * Process times.
		 *
		 * @param description
		 *            the description
		 * @param name
		 *            the name
		 */
		private void processTimes(final IDescription description, final IExpressionDescription name) {
			if (name != null) { description.error("No variable should be declared", IGamlIssue.UNUSED, NAME); }
		}

	}

	/**
	 * The Class LoopSerializer.
	 */
	public static class LoopSerializer implements ISymbolSerializer {

		@Override
		public String serializeFacetValue(final IDescription s, final String key, final boolean includingBuiltIn) {
			if (NAME.equals(key) && (s.hasFacet(TIMES) || s.hasFacet(WHILE))) return null;
			return ISymbolSerializer.super.serializeFacetValue(s, key, includingBuiltIn);
		}

	}

	/** The executer. */
	private final LoopExecuter executer;

	/** The var name. */
	private final String varName;

	/** The status. */
	static final EnumSet<FlowStatus> BREAK_STATUSES =
			EnumSet.of(FlowStatus.BREAK, FlowStatus.RETURN, FlowStatus.DIE, FlowStatus.DISPOSE);

	/**
	 * Instantiates a new loop statement.
	 *
	 * @param desc
	 *            the desc
	 */
	public LoopStatement(final IDescription desc) {
		super(desc);
		IExpression<?> over = getFacet(IKeyword.OVER);
		IExpression<?> times = getFacet(IKeyword.TIMES);
		IExpression<?> cond = getFacet(IKeyword.WHILE);
		final boolean isWhile = cond != null;
		final boolean isList = over != null;
		IExpression<?> from = getFacet(IKeyword.FROM);
		IExpression<?> to = getFacet(IKeyword.TO);
		IExpression<?> step = getFacet(IKeyword.STEP);
		final boolean isBounded = from != null && to != null;
		@SuppressWarnings ("null") boolean isInt = isBounded && from.getGamlType() == Types.INT
				&& to.getGamlType() == Types.INT && (step == null || step.getGamlType() == Types.INT);
		final String name = desc.getName();
		varName = (desc.hasFacet(IKeyword.TIMES) || desc.hasFacet(IKeyword.WHILE))
				&& name.startsWith(IInternalFacets.INTERNAL)
				? null : name;
		executer = isWhile ? new While(cond) : isList ? new Over(over)
				: isBounded ? isInt ? new IntBounded(from, to, step) : new FloatBounded(from, to, step)
				: new Times(times);
	}

	@Override
	public void enterScope(final IScope scope) {
		// 25/02/14: Suppressed because already done in loopBody() :
		// super.enterScope(scope);

		// if (varName != null) { scope.addVarWithValue(varName, null); }
	}

	@Override
	public void leaveScope(final IScope scope) {
		// Should clear any _loop_halted status present
		// if (varName != null) { scope.removeAllVars(); }
		// scope.popLoop();
	}

	@Override
	public Object privateExecuteIn(final IScope scope) throws GamaRuntimeException {
		try {
			return executer.runIn(scope);
		} finally {
			scope.getAndClearBreakStatus();
		}
	}

	/**
	 * Loop body.
	 *
	 * @param scope
	 *            the scope
	 * @param currentValue
	 *            the var
	 * @param result
	 *            the result
	 * @return true, if successful
	 */
	protected FlowStatus loopBody(final IScope scope, final Object currentValue, final Object[] result) {
		if (scope.interrupted()) return FlowStatus.DISPOSE;
		scope.push(this);
		try {
			// We set it explicitly to the newly created scope
			if (varName != null) { scope.setVarValue(varName, currentValue, true); }
			result[0] = super.privateExecuteIn(scope);
		} finally {
			scope.pop(this);
		}
		return scope.getAndClearContinueStatus();
	}

	/**
	 * The Interface LoopExecuter.
	 */
	interface LoopExecuter {

		/**
		 * Main method for the loop executers.
		 *
		 * @param scope
		 *            the scope
		 * @return the object
		 */
		Object runIn(final IScope scope);
	}

	/**
	 * The Class Bounded.
	 */

	abstract class Bounded<T extends Number> implements LoopExecuter {
		/** The stepExpression. */
		protected final IExpression<?> fromExpression, toExpression, stepExpression;

		/** The stepExpression defined. */
		protected final boolean stepDefined;

		/** The constant step. */
		protected final T constantFrom, constantTo, constantStep;

		/**
		 * Instantiates a new bounded. Initializes the constant values of the fromExpression, toExpression and
		 * stepExpression facets if any.
		 *
		 * @param from
		 *            the from
		 * @param to
		 *            the to
		 * @param step
		 *            the step
		 * @throws GamaRuntimeException
		 *             the gama runtime exception
		 */
		Bounded(final IExpression<?> from, final IExpression<?> to, final IExpression<?> step) throws GamaRuntimeException {
			this.fromExpression = from;
			this.toExpression = to;
			this.stepExpression = step;
			this.stepDefined = step != null;
			final IScope scope = null;
			if (from.isConst()) {
				constantFrom = value(scope, from);
			} else {
				constantFrom = null;
			}
			if (to.isConst()) {
				constantTo = value(scope, to);
			} else {
				constantTo = null;
			}
			if (step == null) {
				constantStep = defaultStep();
			} else if (step.isConst()) {
				constantStep = value(scope, step);
			} else {
				constantStep = null;
			}
		}

		/**
		 * Returns the value of the expression in the scope.
		 *
		 * @param scope
		 *            the scope
		 * @param exp
		 *            the exp
		 * @return the t
		 */
		abstract T value(final IScope scope, final IExpression<?> exp);

		/**
		 * Default step.
		 *
		 * @return the t
		 */
		abstract T defaultStep();

		/**
		 * Compute from.
		 *
		 * @param scope
		 *            the scope
		 * @return the t
		 */
		T computeFrom(final IScope scope) {
			return constantFrom == null ? value(scope, fromExpression) : constantFrom;
		}

		/**
		 * Compute to.
		 *
		 * @param scope
		 *            the scope
		 * @return the t
		 */
		T computeTo(final IScope scope) {
			return constantTo == null ? value(scope, toExpression) : constantTo;
		}

		/**
		 * Compute step.
		 *
		 * @param scope
		 *            the scope
		 * @return the t
		 */
		T computeStep(final IScope scope) {
			return constantStep == null ? value(scope, stepExpression) : constantStep;
		}

		/**
		 * Step sign.
		 *
		 * @param isReverse
		 *            the is reverse
		 * @return the int
		 */
		int stepSign(final boolean isReverse) {
			return isReverse && !stepDefined ? -1 : 1;
		}

	}

	/**
	 * The Class IntBounded.
	 *
	 * <p>
	 * <b>Performance:</b> the {@link #intFrom(IScope)}, {@link #intTo(IScope)} and {@link #intStep(IScope)} helpers
	 * return primitive {@code int} values, avoiding the unboxing overhead that would result from calling the inherited
	 * {@link Bounded#computeFrom}/{@code computeTo}/{@code computeStep} methods which return boxed {@link Integer}
	 * objects.
	 * </p>
	 */
	class IntBounded extends Bounded<Integer> {

		/**
		 * Instantiates a new bounded.
		 *
		 * @throws GamaRuntimeException
		 *             the gama runtime exception
		 */
		IntBounded(final IExpression<?> from, final IExpression<?> to, final IExpression<?> step) throws GamaRuntimeException {
			super(from, to, step);
		}

		@Override
		protected Integer value(final IScope scope, final IExpression<?> exp) {
			return Cast.asInt(scope, exp.value(scope));
		}

		@Override
		Integer defaultStep() {
			return 1;
		}

		/**
		 * Returns the loop start value as a primitive {@code int}, avoiding an unbox of the inherited
		 * {@link Bounded#computeFrom(IScope)} result.
		 *
		 * @param scope
		 *            the scope
		 * @return the from value as a primitive int
		 */
		private int intFrom(final IScope scope) {
			return constantFrom != null ? constantFrom : Cast.asInt(scope, fromExpression.value(scope));
		}

		/**
		 * Returns the loop end value as a primitive {@code int}.
		 *
		 * @param scope
		 *            the scope
		 * @return the to value as a primitive int
		 */
		private int intTo(final IScope scope) {
			return constantTo != null ? constantTo : Cast.asInt(scope, toExpression.value(scope));
		}

		/**
		 * Returns the loop step value as a primitive {@code int}.
		 *
		 * @param scope
		 *            the scope
		 * @return the step value as a primitive int
		 */
		private int intStep(final IScope scope) {
			return constantStep != null ? constantStep : Cast.asInt(scope, stepExpression.value(scope));
		}

		@Override
		public Object runIn(final IScope scope) throws GamaRuntimeException {
			final int from = intFrom(scope);
			final int to = intTo(scope);
			final boolean reverse = from > to;
			final int step = intStep(scope) * stepSign(reverse);
			if (from != to && (reverse ? step > 0 : step < 0)) return null;
			Object result = null;
			// Push the loop frame once and reset it per iteration via resetLoopContext to avoid per-iteration frame churn.
			scope.push(LoopStatement.this);
			try {
				if (from == to) {
					if (!scope.interrupted()) {
						scope.resetLoopContext(LoopStatement.this, varName, from);
						result = LoopStatement.super.privateExecuteIn(scope);
						scope.getAndClearContinueStatus();
					}
					return result;
				}
				// Widen the counter so crossing an int boundary cannot wrap it back into the range.
				for (long i = from; reverse ? i >= to : i <= to; i += step) {
					if (scope.interrupted()) { break; }
					scope.resetLoopContext(LoopStatement.this, varName, (int) i);
					result = LoopStatement.super.privateExecuteIn(scope);
					final FlowStatus status = scope.getAndClearContinueStatus();
					if (status != FlowStatus.NORMAL && status != FlowStatus.CONTINUE) { break; }
				}
			} finally {
				scope.pop(LoopStatement.this);
			}
			return result;
		}

	}

	/**
	 * The Class FloatBounded.
	 *
	 * <p>
	 * <b>Performance:</b> the {@link #doubleFrom(IScope)}, {@link #doubleTo(IScope)} and {@link #doubleStep(IScope)}
	 * helpers return primitive {@code double} values, avoiding the unboxing overhead that would result from calling the
	 * inherited {@link Bounded#computeFrom}/{@code computeTo}/{@code computeStep} methods which return boxed
	 * {@link Double} objects.
	 * </p>
	 */
	class FloatBounded extends Bounded<Double> {

		/**
		 * Instantiates a new bounded.
		 *
		 * @throws GamaRuntimeException
		 *             the gama runtime exception
		 */
		FloatBounded(final IExpression<?> from, final IExpression<?> to, final IExpression<?> step) throws GamaRuntimeException {
			super(from, to, step);
		}

		@Override
		Double defaultStep() {
			return 1d;
		}

		@Override
		protected Double value(final IScope scope, final IExpression<?> exp) {
			return Cast.asFloat(scope, exp.value(scope));
		}

		/**
		 * Returns the loop start value as a primitive {@code double}, avoiding an unbox of the inherited
		 * {@link Bounded#computeFrom(IScope)} result.
		 *
		 * @param scope
		 *            the scope
		 * @return the from value as a primitive double
		 */
		private double doubleFrom(final IScope scope) {
			return constantFrom != null ? constantFrom : Cast.asFloat(scope, fromExpression.value(scope));
		}

		/**
		 * Returns the loop end value as a primitive {@code double}.
		 *
		 * @param scope
		 *            the scope
		 * @return the to value as a primitive double
		 */
		private double doubleTo(final IScope scope) {
			return constantTo != null ? constantTo : Cast.asFloat(scope, toExpression.value(scope));
		}

		/**
		 * Returns the loop step value as a primitive {@code double}.
		 *
		 * @param scope
		 *            the scope
		 * @return the step value as a primitive double
		 */
		private double doubleStep(final IScope scope) {
			return constantStep != null ? constantStep : Cast.asFloat(scope, stepExpression.value(scope));
		}

		@Override
		public Object runIn(final IScope scope) throws GamaRuntimeException {
			final double from = doubleFrom(scope);
			final double to = doubleTo(scope);
			final boolean reverse = from > to;
			final double step = doubleStep(scope) * stepSign(reverse);
			if (from != to && (reverse ? step > 0 : step < 0)) return null;
			Object result = null;
			// Push the loop frame once and reset it per iteration via resetLoopContext to avoid per-iteration frame churn.
			scope.push(LoopStatement.this);
			try {
				if (from == to) {
					if (!scope.interrupted()) {
						scope.resetLoopContext(LoopStatement.this, varName, from);
						result = LoopStatement.super.privateExecuteIn(scope);
						scope.getAndClearContinueStatus();
					}
					return result;
				}
				for (double i = from; reverse ? i >= to : i <= to; i += step) {
					if (scope.interrupted()) { break; }
					scope.resetLoopContext(LoopStatement.this, varName, i);
					result = LoopStatement.super.privateExecuteIn(scope);
					final FlowStatus status = scope.getAndClearContinueStatus();
					if (status != FlowStatus.NORMAL && status != FlowStatus.CONTINUE) { break; }
				}
			} finally {
				scope.pop(LoopStatement.this);
			}
			return result;
		}

	}

	/**
	 * The Class Over.
	 */
	class Over implements LoopExecuter {

		/** The over expression. */
		private final IExpression<?> overExpression;

		/**
		 * Instantiates a new over.
		 *
		 * @param over
		 *            the over expression (already retrieved by the caller; stored directly to avoid a redundant
		 *            {@code getFacet} call)
		 */
		Over(final IExpression<?> over) {
			overExpression = over;
		}

		@Override
		public Object runIn(final IScope scope) throws GamaRuntimeException {
			final Object obj = overExpression.value(scope);
			if (obj instanceof gama.api.kernel.agent.IPopulation<?> pop)
				return runOverArray(scope, pop.toLivingAgentsArray());
			if (obj instanceof gama.api.kernel.species.ISpecies sp) {
				final gama.api.kernel.agent.IPopulation<?> pop = sp.getPopulation(scope);
				if (pop != null) return runOverArray(scope, pop.toLivingAgentsArray());
			}
			final boolean needFrame = needsLocalScope || varName != null;
			if (obj instanceof java.util.List<?> list && list instanceof java.util.RandomAccess) {
				if (list.isEmpty()) return null;
				Object result = null;
				if (needFrame) { scope.push(LoopStatement.this); }
				try {
					for (int i = 0; i < list.size(); i++) {
						if (scope.interrupted()) { break; }
						if (needFrame) { scope.resetLoopContext(LoopStatement.this, varName, list.get(i)); }
						result = LoopStatement.super.privateExecuteIn(scope);
						final FlowStatus status = scope.getAndClearContinueStatus();
						if (status != FlowStatus.NORMAL && status != FlowStatus.CONTINUE) { break; }
					}
				} finally {
					if (needFrame) { scope.pop(LoopStatement.this); }
				}
				return result;
			}
			final Iterable list =
					!(obj instanceof IContainer c) ? GamaListFactory.castToList(scope, obj) : c.iterable(scope);
			Object result = null;
			if (needFrame) { scope.push(LoopStatement.this); }
			try {
				for (final Object each : list) {
					if (scope.interrupted()) { break; }
					if (needFrame) { scope.resetLoopContext(LoopStatement.this, varName, each); }
					result = LoopStatement.super.privateExecuteIn(scope);
					final FlowStatus status = scope.getAndClearContinueStatus();
					if (status != FlowStatus.NORMAL && status != FlowStatus.CONTINUE) { break; }
				}
			} finally {
				if (needFrame) { scope.pop(LoopStatement.this); }
			}
			return result;
		}

		private Object runOverArray(final IScope scope, final gama.api.types.geometry.IShape[] agents)
				throws GamaRuntimeException {
			if (agents == null || agents.length == 0) return null;
			Object result = null;
			final boolean needFrame = needsLocalScope || varName != null;
			if (needFrame) { scope.push(LoopStatement.this); }
			try {
				for (final gama.api.types.geometry.IShape each : agents) {
					if (scope.interrupted()) { break; }
					if (needFrame) { scope.resetLoopContext(LoopStatement.this, varName, each); }
					result = LoopStatement.super.privateExecuteIn(scope);
					final FlowStatus status = scope.getAndClearContinueStatus();
					if (status != FlowStatus.NORMAL && status != FlowStatus.CONTINUE) { break; }
				}
			} finally {
				if (needFrame) { scope.pop(LoopStatement.this); }
			}
			return result;
		}
	}

	/**
	 * The Class Times.
	 */
	class Times implements LoopExecuter {

		/** The times. */
		private final IExpression<?> timesExpression;
		/** The constant times. */
		private Integer constantTimes;

		/**
		 * Instantiates a new times.
		 *
		 * @param times
		 *            the times
		 */
		Times(final IExpression<?> times) {
			this.timesExpression = times;
			if (timesExpression.isConst()) {
				constantTimes = Types.INT.cast(null, timesExpression.getConstValue(), null, false);
			}
		}

		@Override
		public Object runIn(final IScope scope) throws GamaRuntimeException {
			final int max = constantTimes == null ? Cast.asInt(scope, timesExpression.value(scope)) : constantTimes;
			if (max <= 0) return null;
			Object result = null;
			final boolean needFrame = needsLocalScope || varName != null;
			if (needFrame) { scope.push(LoopStatement.this); }
			try {
				for (int i = 0; i < max; i++) {
					if (scope.interrupted()) { break; }
					if (needFrame) { scope.resetLoopContext(LoopStatement.this, varName, null); }
					result = LoopStatement.super.privateExecuteIn(scope);
					final FlowStatus status = scope.getAndClearContinueStatus();
					if (status != FlowStatus.NORMAL && status != FlowStatus.CONTINUE) { break; }
				}
			} finally {
				if (needFrame) { scope.pop(LoopStatement.this); }
			}
			return result;
		}

	}

	/**
	 * The Class While.
	 */
	class While implements LoopExecuter {

		/** The cond. */
		private final IExpression<?> cond;

		/**
		 * Instantiates a new while.
		 *
		 * @param cond
		 *            the cond.
		 */
		While(final IExpression<?> cond) {
			this.cond = cond;
		}

		@Override
		public Object runIn(final IScope scope) throws GamaRuntimeException {
			Object result = null;
			final boolean needFrame = needsLocalScope || varName != null;
			if (needFrame) { scope.push(LoopStatement.this); }
			try {
				while (!scope.interrupted()) {
					final Object condVal = cond.value(scope);
					if (condVal instanceof Boolean b ? !b : !Cast.asBool(scope, condVal)) { break; }
					if (varName != null) { scope.resetLoopContext(LoopStatement.this, varName, null); }
					result = LoopStatement.super.privateExecuteIn(scope);
					final FlowStatus status = scope.getAndClearContinueStatus();
					if (status != FlowStatus.NORMAL && status != FlowStatus.CONTINUE) { break; }
					// Clear body locals before the next condition evaluation so they cannot shadow outer variables.
					if (needFrame) { scope.resetLoopContext(LoopStatement.this, null, null); }
				}
			} finally {
				if (needFrame) { scope.pop(LoopStatement.this); }
			}
			return result;
		}

	}

}
