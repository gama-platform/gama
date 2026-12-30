/*******************************************************************************************************
 *
 * ActionCallOperator.java, in gaml.compiler, is part of the source code of the GAMA modeling and simulation platform
 * (v.2025-03).
 *
 * (c) 2007-2026 UMI 209 UMMISCO IRD/SU & Partners (IRIT, MIAT, ESPACE-DEV, CTU)
 *
 * Visit https://github.com/gama-platform/gama for license information and contacts.
 *
 ********************************************************************************************************/
package gaml.compiler.expressions;

import static gama.api.exceptions.GamaRuntimeException.error;

import gama.api.compilation.artefacts.IArtefact;
import gama.api.compilation.descriptions.IActionDescription;
import gama.api.compilation.descriptions.ITypeDescription;
import gama.api.compilation.descriptions.IVarDescriptionUser;
import gama.api.compilation.descriptions.IVariableDescription;
import gama.api.compilation.documentation.IGamlDocumentation;
import gama.api.exceptions.GamaRuntimeException;
import gama.api.gaml.expressions.IExpression;
import gama.api.gaml.expressions.IOperator;
import gama.api.gaml.statements.IStatement;
import gama.api.gaml.statements.IStatement.WithArgs;
import gama.api.gaml.symbols.Arguments;
import gama.api.gaml.types.IType;
import gama.api.kernel.agent.IAgent;
import gama.api.kernel.object.IClass;
import gama.api.kernel.object.IObject;
import gama.api.kernel.simulation.IExperimentAgent;
import gama.api.kernel.simulation.ISimulationAgent;
import gama.api.runtime.scope.IScope;
import gama.api.utils.StringUtils;
import gama.api.utils.collections.ICollector;

/**
 * ActionCallOperator – an operator expression that wraps a call to a GAML action or primitive.
 *
 * <p>
 * Instances are created during compilation and reused across simulation steps and threads, so all mutable state must be
 * thread-safe.
 * </p>
 *
 * @author drogoul 4 sept. 07
 */
public class ActionCallOperator implements IOperator<Object>, IExpression.ActionCall {

	/** The arguments passed to the action call. May be {@code null} when the action takes no arguments. */
	final Arguments parameters;

	/**
	 * The target expression evaluating to the agent on which the action is called. {@code null} means the current agent
	 * ({@code self}).
	 */
	final IExpression<?> target;

	/** The compile-time description of the action being called. Never {@code null}. */
	final IActionDescription action;

	/** Cached action name avoiding repeated delegation to {@link #action}. */
	private final String actionName;

	/** The is super invocation. */
	final boolean isSuperInvocation;

	/** True when {@link #target} is {@code self} or {@code super}, avoiding full expression evaluation. */
	private final boolean targetIsCurrent;

	/** Pre-extracted parameter names and expressions for zero-map argument evaluation. */
	private final String[] argNames;
	private final IExpression<?>[] argExprs;

	/** Monomorphic inline cache mapping the last-seen runtime {@link IClass} to its resolved action statement. */
	private record ActionCache(IClass cls, WithArgs executer) {}
	private volatile ActionCache actionCache;

	/**
	 * Creates an {@link ActionCallOperator} for an action called from within a given compilation context (used for
	 * {@code self.action()} and {@code super.action()} calls as well as standalone {@code do} statements).
	 *
	 * @param callerContext
	 *            the compile-time description that contains the call; used to determine the species type when
	 *            {@code target} is {@code null}
	 * @param action
	 *            the compile-time description of the action being called; must not be {@code null}
	 * @param target
	 *            expression evaluating to the receiver agent at runtime; {@code null} means "current agent"
	 * @param args
	 *            compiled arguments; may be {@code null} when the action accepts no arguments
	 * @param superInvocation
	 *            {@code true} when this is an {@code invoke} / {@code super.action()} call so the parent species is
	 *            used as the lookup class
	 */
	public ActionCallOperator(final IActionDescription action, final IExpression<?> target, final Arguments args,
			final boolean superInvocation) {
		this.target = target;
		this.isSuperInvocation = superInvocation;
		this.action = action;
		this.actionName = action.getName();
		this.targetIsCurrent = target instanceof SelfExpression || target instanceof SuperExpression;
		parameters = args;
		if (args != null && !args.hasEvaluatedValues() && !args.isEmpty()) {
			final java.util.ArrayList<String> names = new java.util.ArrayList<>(args.size());
			final java.util.ArrayList<IExpression<?>> exprs = new java.util.ArrayList<>(args.size());
			args.forEachFacet((name, desc) -> {
				final IExpression<?> exp = desc == null ? null : desc.getExpression();
				if (exp != null) {
					names.add(name);
					exprs.add(exp);
				}
				return true;
			});
			if (!names.isEmpty()) {
				this.argNames = names.toArray(new String[0]);
				this.argExprs = exprs.toArray(new IExpression<?>[0]);
			} else {
				this.argNames = null;
				this.argExprs = null;
			}
		} else {
			this.argNames = null;
			this.argExprs = null;
		}
	}

	@Override
	public String getName() { return actionName; }

	@Override
	public String getActionName() { return actionName; }

	@Override
	public IExpression<?> getTarget() { return target; }

	@Override
	public boolean isTargetCurrent() { return targetIsCurrent || target == null; }

	@Override
	public boolean isSuperInvocation() { return isSuperInvocation; }

	@Override
	public String[] getArgNames() { return argNames; }

	@Override
	public IExpression<?>[] getArgExprs() { return argExprs; }

	@Override
	public boolean findAny(final java.util.function.Predicate<IExpression<?>> predicate) {
		if (predicate.test(this)) return true;
		if (target != null && target.findAny(predicate)) return true;
		if (argExprs != null) {
			for (final IExpression<?> e : argExprs) {
				if (e != null && e.findAny(predicate)) return true;
			}
		}
		return false;
	}

	@Override
	public Object value(final IScope scope) throws GamaRuntimeException {
		if (scope == null) return null;

		final IObject object = getTarget(scope);

		// When a target is present, resolve the action from the actual runtime species/class of the target
		// object so that an overriding action defined in a child species or subclass is correctly dispatched
		// even when the variable holding the object was declared with a parent type (polymorphism).

		final IClass context = getClass(scope, object);
		final IStatement.WithArgs executer = getExecuter(scope, context);

		final boolean useTargetScope = scope.getRoot() instanceof IExperimentAgent && object instanceof ISimulationAgent;
		return scope.executeValue(executer, object, useTargetScope, getRuntimeArgs(scope));

	}

	/**
	 * @param scope
	 * @param context
	 * @return
	 */
	private WithArgs getExecuter(final IScope scope, final IClass context) {
		final ActionCache cached = actionCache;
		if (cached != null && cached.cls == context) return cached.executer;
		final WithArgs executer = context.getAction(actionName);
		// the executer is not available. Can happen in rare cases (like the one in Issue #3493).
		if (executer == null) {
			throw error("Action '" + actionName + "' is not available in the context of " + scope.getAgent()
					+ ". Check that it is defined for this agent; actions defined in 'global' must be called "
					+ "on the simulation (e.g. ask simulation { do " + actionName + "(); }).", scope);
		}
		actionCache = new ActionCache(context, executer);
		return executer;
	}

	/**
	 * Resolves the {@link IClass} to use for looking up the action to execute.
	 *
	 * <p>
	 * For normal calls the runtime species/class of the target object is used, which gives correct polymorphic
	 * dispatch. For {@code super} invocations the lookup class must be pinned to the <em>compile-time</em> parent class
	 * encoded in the {@code SuperExpression}'s type, not derived from the actual runtime type. Using the runtime type
	 * would always resolve to one level above the most-derived class, causing an infinite loop when the call chain
	 * spans more than two levels of inheritance (e.g. square → rectangle → shape).
	 * </p>
	 *
	 * @param scope
	 *            the current execution scope
	 * @param object
	 *            the target object
	 * @return the {@link IClass} whose {@code getAction} will be queried
	 * @throws GamaRuntimeException if the species or class cannot be resolved
	 */
	private IClass getClass(final IScope scope, final IObject object) {
		if (isSuperInvocation) {
			boolean isAgent = object instanceof IAgent;
			// The SuperExpression was typed at compile time with the parent species/class.
			// We look up that exact class by name so that nested super.foo() calls correctly
			// traverse the full inheritance chain instead of always going one level above the
			// actual runtime type (which would cause an infinite loop with 3+ levels).
			String superClassName = target.getGamlType().getSpeciesName();
			// For GAML classes (non-agent objects), getSpeciesName() may return null;
			// fall back to the type name, which is the class name.
			if (superClassName == null) { superClassName = target.getGamlType().getName(); }
			if (superClassName == null) {
				throw error("Cannot determine the super-class for " + getName(), scope);
			}
			IClass superClass =
					isAgent ? scope.getModel().getSpecies(superClassName) : scope.getModel().getClass(superClassName);
			if (superClass == null) {
				throw error("Parent " + (isAgent ? "species" : "class") + " '" + superClassName
						+ "' not found for " + getName(), scope);
			}
			return superClass;
		}
		IClass context = object.getSpecies();
		if (context == null) {
			throw error("No species/class available to execute " + getName(), scope);
		}
		return context;
	}

	/**
	 * @param scope
	 * @return
	 */
	private IObject getTarget(final IScope scope) {
		final Object val = targetIsCurrent ? scope.getCurrentObjectOrAgent() : target.value(scope);
		if (val == null) {
			throw error("Agent or object is nil.", scope);
		}
		if (!(val instanceof IObject object)) {
			throw error("Agent or object is invalid.", scope);
		}
		return object;
	}

	/**
	 * Evaluates the arguments for this call in the caller's scope.
	 *
	 * <p>
	 * A fresh copy is produced on every call because argument expressions may contain dynamic references (e.g. local
	 * variables) that must be re-evaluated against the current scope. Evaluating them before the action target is
	 * pushed also ensures references such as {@code myself.attribute} use the caller's context rather than the
	 * callee's. See issues #2943 and #2922, as well as the multiple-parallel-simulations case.
	 * </p>
	 *
	 * @param scope
	 *            the current execution scope
	 *
	 * @return evaluated {@link Arguments}, or {@code null} when this action accepts no arguments
	 */
	public Arguments getRuntimeArgs(final IScope scope) {
		if (argNames != null) {
			final int n = argNames.length;
			final Object[] values = new Object[n];
			for (int i = 0; i < n; i++) {
				values[i] = argExprs[i].value(scope);
			}
			return Arguments.ofEvaluated(argNames, values, n, parameters.getCaller());
		}
		// Skip allocating an empty Arguments copy when the call passes no arguments.
		if (parameters == null || parameters.isEmpty()) return null;
		return parameters.evaluateAgainst(scope);
	}

	@Override
	public boolean isConst() { return false; }

	@Override
	public boolean isAllowedInParameters() { return false; }

	@Override
	public String getParameterRestrictionReason() { return """
			Action calls cannot be used to initialize experiment parameters. Parameter defaults are evaluated before \
			a simulation is created, so the action has no simulation context. Use a simulation-independent \
			expression or redeclare the parameter in the experiment."""; }

	@Override
	public String getTitle() {
		final StringBuilder sb = new StringBuilder(50);
		sb.append("action ").append(getName()).append(" defined in species ");
		sb.append(target.getGamlType().getSpeciesName());
		sb.append(" returns ").append(getGamlType().getName());
		return sb.toString();
	}

	@Override
	public IGamlDocumentation getDocumentation() { return action.getDocumentation(); }

	@Override
	public String serializeToGaml(final boolean includingBuiltIn) {
		final StringBuilder sb = new StringBuilder();
		AbstractExpression.parenthesize(sb, target);
		sb.append(".");
		sb.append(literalValue()).append("(");
		argsToGaml(sb, includingBuiltIn);
		sb.append(")");
		return sb.toString();
	}

	/**
	 * Serialises all arguments as a comma-separated string of {@code name:value} pairs (or bare values for positional
	 * arguments) and appends the result to {@code sb}.
	 *
	 * <p>
	 * The method is {@code public} so that {@link gama.gaml.statements.DoStatement.DoSerializer} can delegate to it
	 * when serialising a {@code do} statement without the enclosing target prefix.
	 * </p>
	 *
	 * @param sb
	 *            the buffer to append to
	 * @param includingBuiltIn
	 *            whether to include built-in symbol names in the serialised output
	 * @return the same {@code sb} for chaining (empty string when there are no parameters)
	 */
	@Override
	public String argsToGaml(final StringBuilder sb, final boolean includingBuiltIn) {
		if (parameters == null || parameters.isEmpty()) return "";
		parameters.forEachFacet((name, expr) -> {
			if (StringUtils.isGamaNumber(name)) {
				sb.append(expr.serializeToGaml(false));
			} else {
				sb.append(name).append(":").append(expr.serializeToGaml(includingBuiltIn));
			}
			sb.append(", ");
			return true;
		});
		if (sb.length() > 0) { sb.setLength(sb.length() - 2); }
		return sb.toString();
	}

	/**
	 * Collect used vars of.
	 *
	 * @param species
	 *            the species
	 * @param alreadyProcessed
	 *            the already processed
	 * @param result
	 *            the result
	 */
	@Override
	public void collectUsedVarsOf(final ITypeDescription species,
			final ICollector<IVarDescriptionUser> alreadyProcessed, final ICollector<IVariableDescription> result) {
		if (alreadyProcessed.contains(this)) return;
		alreadyProcessed.add(this);
		if (parameters != null) {
			parameters.forEachFacet((name, exp) -> {
				final IExpression<?> expression = exp.getExpression();
				if (expression != null) { expression.collectUsedVarsOf(species, alreadyProcessed, result); }
				return true;

			});
		}
		// See https://github.com/COMOKIT/COMOKIT-Model/issues/21 . An action used in the initialization section may not
		// be correctly analyzed for dependencies.
		action.collectUsedVarsOf(species, alreadyProcessed, result);
	}

	@Override
	public void setName(final String newName) {}

	@Override
	public IType<?> getGamlType() { return action.getGamlType(); }

	@Override
	public void dispose() {
		if (parameters != null) { parameters.dispose(); }
	}

	@Override
	public String literalValue() {
		return action.getName();
	}

	@Override
	public IExpression<?> resolveAgainst(final IScope scope) {
		return new ActionCallOperator(action, target == null ? null : target.resolveAgainst(scope),
				parameters == null ? null : parameters.resolveAgainst(scope), isSuperInvocation);
	}

	@Override
	public boolean shouldBeParenthesized() {
		return true;
	}

	@Override
	public void visitSuboperators(final IOperatorVisitor visitor) {
		if (parameters != null) {
			parameters.forEachFacet((name, exp) -> {
				final IExpression<?> expr = exp.getExpression();
				if (expr instanceof IOperator<?>) { visitor.visit((IOperator<?>) expr); }
				return true;
			});
		}

	}

	@Override
	public IExpression<?> arg(final int i) {
		if (parameters == null || i < 0 || i >= parameters.size()) return null;
		return parameters.getExpr(i);
	}

	@Override
	public IArtefact getPrototype() { return null; }

}
