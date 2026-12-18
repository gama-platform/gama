/*******************************************************************************************************
 *
 * LoweringRules.java, in gaml.bytecode.compiler, is part of the source code of the GAMA modeling and simulation platform
 * (v.2025-03).
 *
 * (c) 2007-2026 UMI 209 UMMISCO IRD/SU & Partners (IRIT, MIAT, ESPACE-DEV, CTU)
 *
 * Visit https://github.com/gama-platform/gama for license information and contacts.
 *
 ********************************************************************************************************/
package gaml.bytecode.compiler;

import gama.annotations.constants.IKeyword;
import gama.api.compilation.descriptions.IDescription;
import gama.api.compilation.descriptions.IExperimentDescription;
import gama.api.gaml.expressions.IExpression;
import gama.api.gaml.expressions.IOperator;
import gama.api.gaml.expressions.IVarExpression;
import gama.api.gaml.statements.AbstractContainerStatement;
import gama.api.gaml.statements.AbstractStatementSequence;
import gama.api.gaml.statements.AbstractStatementSequenceWithArgs;
import gama.api.gaml.statements.ActionStatement;
import gama.api.gaml.types.Types;
import gama.api.kernel.object.IClass;
import gama.gaml.architecture.reflex.ReflexStatement;
import gama.gaml.statements.AspectStatement;
import gama.gaml.statements.UserCommandStatement;

/**
 * Compiler-side eligibility rules that decide which runtime statements and expressions may be lowered to bytecode.
 *
 * <p>
 * The runtime classes do not know about the compiler: they expose only public facets and getters. Every decision
 * that depends on the semantics of a particular statement class is taken here, from that public state. Rules
 * compare exact classes (never {@code instanceof}) so that a plugin subclass, which may override execution, is never
 * silently lowered with its parent's semantics. Statements from optional extension bundles are compared by name so
 * that this bundle does not depend on them.
 * </p>
 *
 * <h2>Adding a rule</h2>
 * <ol>
 * <li>Prove from the statement's source that its observable behaviour is fully described by its public facets and
 * getters (or add a narrow read-only getter to the runtime class; never compiler logic).</li>
 * <li>Add an exact-class test here and use it from {@link GamlBytecodeCompiler} or {@link BlockAnalyzer}.</li>
 * <li>Keep the interpreted path as the fallback: a rule returning {@code false} must always be safe.</li>
 * </ol>
 */
public final class LoweringRules {

	private static final String STATEMENTS_PACKAGE = "gama.gaml.statements.";

	/** Extension statements whose ordinary execution reaches their child-body dispatch unchanged. */
	private static final String WEIGHTED_TASK = "gama.extension.architectures.tasks.WeightedTaskStatement";
	private static final String USER_PANEL = "gama.extension.architectures.user.UserPanelStatement";
	private static final String SIMPLE_BDI_PLAN = "gama.extension.bdi.SimpleBdiPlanStatement";

	private LoweringRules() {}

	/**
	 * Returns true when {@code sequence} may be emitted as a method of a generated species class. Its ordinary
	 * execution must reach {@code AbstractStatementSequence.privateExecuteIn} without changing the receiver or the
	 * scope: actions redirected to the simulation, experiment commands and commands delegating to another action
	 * keep their interpreted dispatch.
	 */
	public static boolean isSpeciesBodyCandidate(final AbstractStatementSequence sequence) {
		if (sequence == null) return false;
		final Class<?> c = sequence.getClass();
		if (c == ActionStatement.class) return !((ActionStatement) sequence).isSimulationContext();
		if (c == ReflexStatement.class) return IKeyword.INIT.equals(sequence.getKeyword());
		if (c == AspectStatement.class) return true;
		if (c == UserCommandStatement.class) {
			final IDescription desc = sequence.getDescription();
			return sequence.getLiteral(IKeyword.ACTION) == null && desc != null
					&& !(desc.getEnclosingDescription() instanceof IExperimentDescription);
		}
		final String name = c.getName();
		return WEIGHTED_TASK.equals(name) || USER_PANEL.equals(name) || SIMPLE_BDI_PLAN.equals(name);
	}

	/**
	 * Returns true when locals declared in {@code sequence} cannot be observed outside its execution, so they may
	 * live in JVM local slots instead of the {@code ExecutionContext}. Extension sequences (such as FSM
	 * {@code state}/{@code enter}/{@code exit}, which share locals across blocks or persist them into
	 * {@code state_memory}) keep their locals in the execution context.
	 */
	public static boolean allowsJvmLocalVariables(final AbstractStatementSequence sequence) {
		final Class<?> c = sequence.getClass();
		if (c == AbstractStatementSequence.class || c == ActionStatement.class
				|| c == AbstractStatementSequenceWithArgs.class || c == ReflexStatement.class)
			return true;
		final String name = c.getName();
		return name.startsWith(STATEMENTS_PACKAGE) && name.indexOf('.', STATEMENTS_PACKAGE.length()) < 0;
	}

	/**
	 * Returns true when the {@code to:}, {@code at:} and {@code item:} expressions of an {@code add}, {@code put} or
	 * {@code remove} statement can be evaluated by compiled code and passed to
	 * {@link AbstractContainerStatement#applyEvaluated}. Graphs, species-attribute indices and dotted targets keep
	 * the interpreted statement, which needs the unevaluated expressions.
	 */
	public static boolean isCompilableContainer(final AbstractContainerStatement statement) {
		final IExpression<?> list = statement.getContainerExpr();
		return list != null && !list.getGamlType().isTranslatableInto(Types.GRAPH)
				&& !(statement.getIndexExpr() instanceof IVarExpression.SpeciesAttribute<?>)
				&& !(list instanceof IVarExpression<?> ve && GamlBytecodeCompiler.isDotVarAccess(ve));
	}

	/**
	 * Returns true for compound expressions (operators, dotted accesses, list/map literals, action calls). Leaf
	 * constants and plain variable reads are already single-call lookups and are never compiled in place.
	 */
	public static boolean isCompound(final IExpression<?> expression) {
		return expression instanceof IOperator<?> || expression instanceof IExpression.ActionCall
				|| expression instanceof IExpression.List || expression instanceof IExpression.Map
				|| expression instanceof IVarExpression<?> ve && GamlBytecodeCompiler.isDotVarAccess(ve);
	}

	/** Compiles {@code expression} in place when it is compound. */
	public static void precompile(final IExpression<?> expression, final IClass owner, final IClass model) {
		if (isCompound(expression)) { expression.precompile(owner, model); }
	}
}
