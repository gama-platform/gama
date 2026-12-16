/*******************************************************************************************************
 *
 * FsmStateStatement.java, in gama.extension.architectures, is part of the source code of the GAMA modeling and simulation platform
 * (v.2025-03).
 *
 * (c) 2007-2026 UMI 209 UMMISCO IRD/SU & Partners (IRIT, MIAT, ESPACE-DEV, CTU)
 *
 * Visit https://github.com/gama-platform/gama for license information and contacts.
 *
 ********************************************************************************************************/
package gama.extension.architectures.fsm;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;

import com.google.common.collect.FluentIterable;

import gama.annotations.doc;
import gama.annotations.example;
import gama.annotations.facet;
import gama.annotations.facets;
import gama.annotations.inside;
import gama.annotations.symbol;
import gama.annotations.usage;
import gama.annotations.constants.IKeyword;
import gama.annotations.support.ISymbolKind;
import gama.api.annotations.validator;
import gama.api.compilation.descriptions.IDescription;
import gama.api.compilation.descriptions.IDescriptionValidator;
import gama.api.compilation.descriptions.ISkillDescription;
import gama.api.compilation.descriptions.ISpeciesDescription;
import gama.api.compilation.descriptions.ITypeDescription;
import gama.api.compilation.validation.Assert;
import gama.api.constants.IGamlIssue;
import gama.api.exceptions.GamaRuntimeException;
import gama.api.gaml.GAML;
import gama.api.gaml.expressions.IExpression;
import gama.api.gaml.statements.AbstractStatementSequence;
import gama.api.gaml.statements.IStatement;
import gama.api.gaml.symbols.ISymbol;
import gama.api.gaml.types.Cast;
import gama.api.gaml.types.IType;
import gama.api.kernel.agent.IAgent;
import gama.api.runtime.scope.IScope;
import gama.api.types.map.GamaMapFactory;
import gama.api.types.map.IMap;

/**
 * The Class FsmStateStatement.
 *
 * @author drogoul
 */

@symbol (
		name = FsmStateStatement.STATE,
		kind = ISymbolKind.BEHAVIOR,
		with_sequence = true,
		unique_name = true)
@inside (
		symbols = IKeyword.FSM,
		kinds = { ISymbolKind.SPECIES, ISymbolKind.EXPERIMENT, ISymbolKind.MODEL })
@facets (
		value = { @facet (
				name = FsmStateStatement.INITIAL,
				type = IType.BOOL,
				optional = true,
				doc = @doc ("specifies whether the state is the initial one (default value = false)")),
				@facet (
						name = FsmStateStatement.FINAL,
						type = IType.BOOL,
						optional = true,
						doc = @doc ("specifies whether the state is a final one (i.e. there is no transition from this state to another state) (default value= false)")),
				@facet (
						name = IKeyword.NAME,
						type = IType.ID,
						optional = false,
						doc = @doc ("the identifier of the state")) },
		omissible = IKeyword.NAME)
@validator (FsmStateStatement.StateValidator.class)
@doc (
		value = "A state, like a reflex, can contains several statements that can be executed at each time step by the agent.",
		usages = { @usage (
				value = "Here is an exemple integrating 2 states and the statements in the FSM architecture:",
				examples = { @example (
						value = "state s_init initial: true {",
						isExecutable = false),
						@example (
								value = "	enter { ",
								isExecutable = false),
						@example (
								value = "		write \"Enter in\" + state;",
								isExecutable = false),
						@example (
								value = "	}",
								isExecutable = false),
						@example (
								value = "",
								isExecutable = false),
						@example (
								value = "	write state;",
								isExecutable = false),
						@example (
								value = "",
								isExecutable = false),
						@example (
								value = "	transition s1 when: (cycle > 2) {",
								isExecutable = false),
						@example (
								value = "		write \"transition s_init -> s1\";",
								isExecutable = false),
						@example (
								value = "	}",
								isExecutable = false),
						@example (
								value = "",
								isExecutable = false),
						@example (
								value = "	exit {",
								isExecutable = false),
						@example (
								value = "		write \"EXIT from \"+state;",
								isExecutable = false),
						@example (
								value = "	}",
								isExecutable = false),
						@example (
								value = "}",
								isExecutable = false),
						@example (
								value = "state s1 {",
								isExecutable = false),
						@example (
								value = "",
								isExecutable = false),
						@example (
								value = "	enter {write 'Enter in '+state;}",
								isExecutable = false),
						@example (
								value = "",
								isExecutable = false),
						@example (
								value = "	write state;",
								isExecutable = false),
						@example (
								value = "",
								isExecutable = false),
						@example (
								value = "	exit {write 'EXIT from '+state;}",
								isExecutable = false),
						@example (
								value = "}",
								isExecutable = false) }) },
		see = { FsmStateStatement.ENTER, FsmStateStatement.EXIT, FsmTransitionStatement.TRANSITION })
@SuppressWarnings ({ "unchecked", "rawtypes" })
public class FsmStateStatement extends AbstractStatementSequence {

	/** The Allowed architectures. */
	final static List<String> ALLOWED_ARCHITECTURES = Arrays.asList(IKeyword.USER_CONTROLLED, IKeyword.USER_FIRST,
			IKeyword.USER_INIT, IKeyword.USER_LAST, IKeyword.USER_ONLY);

	/**
	 * The Class StateValidator.
	 */
	public static class StateValidator implements IDescriptionValidator {

		/**
		 * Method validate()
		 *
		 * @see gama.api.compilation.descriptions.IDescriptionValidator#validate(gama.api.compilation.descriptions.IDescription)
		 */
		@Override
		public void validate(final IDescription description) {
			// Verify that the state is inside a species with fsm control
			final ITypeDescription species = description.getTypeContext();
			if (!species.isSpecies() && !species.isModel()) {
				description.error("A state can only be defined in a species or a model", IGamlIssue.WRONG_CONTEXT);
				return;
			}
			final String keyword = description.getKeyword();
			final ISkillDescription control = ((ISpeciesDescription) species).getControl();
			if (!FsmArchitecture.class.isAssignableFrom(control.getJavaBase())) {
				if (STATE.equals(keyword)) {
					description.error(
							"A state can only be defined in an fsm-controlled or user-controlled species or model",
							IGamlIssue.WRONG_CONTEXT);
					return;
				}
				if (control.getJavaBase() == FsmArchitecture.class) {
					description.error("A " + description.getKeyword()
							+ " can only be defined in a user-controlled species (one of" + ALLOWED_ARCHITECTURES + ")",
							IGamlIssue.WRONG_CONTEXT);
					return;
				}
			}
			if (!Assert.nameIsValid(description)) return;

			final IExpression expr = description.getFacetExpr(INITIAL);
			if (GAML.getExpressionFactory().getTrue().equals(expr)) {
				assertNoOther(description, INITIAL);
			} else {
				// See Issue #2866
				// expr = description.getFacetExpr(FINAL);
				// if (IExpressionFactory.TRUE_EXPR.equals(expr)) {
				// assertNoOther(description, FINAL);
				// } else {
				assertAtLeastOne(description, INITIAL);
				// }
			}

		}

		/**
		 * Assert no other.
		 *
		 * @param desc
		 *            the desc
		 * @param facet
		 *            the facet
		 */
		private void assertNoOther(final IDescription desc, final String facet) {
			final IDescription sd = desc.getEnclosingDescription();
			if (!(sd instanceof ISpeciesDescription isd)) return;
			for (final IDescription child : isd.getBehaviors()) {
				if (child.equals(desc) || !STATE.equals(child.getKeyword())) { continue; }
				final IExpression expr = child.getFacetExpr(facet);
				if (GAML.getExpressionFactory().getTrue().equals(expr)) {
					final String error = "Only one " + facet + " state is allowed.";
					child.error(error, IGamlIssue.DUPLICATE_DEFINITION, facet, TRUE);
				}
			}
		}

		/**
		 * Assert at least one.
		 *
		 * @param desc
		 *            the desc
		 * @param facet
		 *            the facet
		 */
		private void assertAtLeastOne(final IDescription desc, final String facet) {
			final IDescription sd = desc.getEnclosingDescription();
			if (!(sd instanceof ISpeciesDescription isd)) return;
			for (final IDescription child : isd.getBehaviors()) {
				final String s = child.getKeyword();
				if (STATE.equals(s) || USER_PANEL.equals(s)) {
					final IExpression expr = child.getFacetExpr(facet);
					if (expr == null) { continue; }
					if (GAML.getExpressionFactory().getTrue().equals(expr)) return;
				}
			}
			final String error = "No " + facet + " state defined";
			sd.error(error, IGamlIssue.MISSING_DEFINITION, sd.getUnderlyingElement(), desc.getKeyword(), facet, TRUE);
		}
	}

	/** The Constant STATE_MEMORY. */
	public static final String STATE_MEMORY = "state_memory";

	/** The Constant INITIAL. */
	public static final String INITIAL = "initial";

	/** The Constant FINAL. */
	public static final String FINAL = "final";

	/** The Constant STATE. */
	protected static final String STATE = "state";

	/** The Constant ENTER. */
	public static final String ENTER = "enter";

	/** The Constant EXIT. */
	public static final String EXIT = "exit";

	/** The enter actions. */
	private FsmEnterStatement enterActions = null;

	/** The exit actions. */
	private FsmExitStatement exitActions = null;

	/** The transitions. */
	List<FsmTransitionStatement> transitions = new ArrayList<>();

	/** The transitions size. */
	private int transitionsSize;

	/** The is initial. */
	boolean isInitial;

	/** The is final. */
	boolean isFinal;

	/**
	 * True when this state's {@code enter}, body, or {@code exit} declares local variables (or contains statements that
	 * may write scope locals), requiring {@code state_memory} persistence across ticks.
	 */
	private boolean hasStateLocals = true;

	/**
	 * Instantiates a new fsm state statement.
	 *
	 * @param desc
	 *            the desc
	 */
	public FsmStateStatement(final IDescription desc) {
		super(desc);
		setName(getLiteral(IKeyword.NAME)); // A VOIR
		isInitial = Cast.asBool(null, getLiteral(FsmStateStatement.INITIAL));
		isFinal = Cast.asBool(null, getLiteral(FsmStateStatement.FINAL));
	}

	@Override
	public void setChildren(final Iterable<? extends ISymbol> children) {
		for (final ISymbol c : children) {
			if (c instanceof FsmEnterStatement) {
				enterActions = (FsmEnterStatement) c;
			} else if (c instanceof FsmExitStatement) {
				exitActions = (FsmExitStatement) c;
			} else if (c instanceof FsmTransitionStatement) { transitions.add((FsmTransitionStatement) c); }
		}

		transitionsSize = transitions.size();
		super.setChildren(FluentIterable.from(children)
				.filter(each -> (each != enterActions && each != exitActions && !transitions.contains(each))));
		hasStateLocals = declaresAnyLocal(enterActions) || declaresAnyLocal(this) || declaresAnyLocal(exitActions);
	}

	private static boolean declaresAnyLocal(final IStatement stmt) {
		if (stmt == null) return false;
		if (stmt instanceof IStatement.Switch sw) {
			final IStatement[] matches = sw.getMatchStatements();
			if (matches != null) {
				for (final IStatement m : matches) {
					if (declaresAnyLocal(m)) return true;
				}
			}
			if (declaresAnyLocal(sw.getDefaultStatement())) return true;
		}
		if (stmt instanceof AbstractStatementSequence seq) {
			for (final IStatement sub : seq.getSubStatements()) {
				if (sub == null) { continue; }
				if (sub.hasFacet(IKeyword.RETURNS)) return true;
				final String kw = sub.getKeyword();
				if (IKeyword.LET.equals(kw) || IKeyword.LOOP.equals(kw) || IKeyword.USER_INPUT.equals(kw)
						|| IKeyword.BENCHMARK.equals(kw) || IKeyword.ARG.equals(kw))
					return true;
				final String cls = sub.getClass().getName();
				if (!cls.startsWith("gama.gaml.") && !cls.startsWith("gama.api.gaml.")) return true;
				if (declaresAnyLocal(sub)) return true;
			}
		}
		return false;
	}

	/**
	 * Begin execution.
	 *
	 * @param scope
	 *            the scope
	 * @return true, if successful
	 * @throws GamaRuntimeException
	 *             the gama runtime exception
	 */
	protected boolean beginExecution(final IScope scope) throws GamaRuntimeException {
		final IAgent agent = scope.getAgent();
		if (scope.interrupted()) return false;
		final FsmArchitecture architecture = architectureOf(agent);
		final boolean enter = architecture == null ? agent.getBool(FsmArchitecture.ENTER_KEY)
				: architecture.getEnter(agent);
		if (hasStateLocals) {
			IMap<String, Object> memory = architecture == null ? agent.getAttribute(FsmArchitecture.STATE_MEMORY_KEY)
					: architecture.getStateMemory(agent);
			if (enter || memory == null) {
				memory = GamaMapFactory.create();
				if (architecture == null) {
					agent.setAttribute(FsmArchitecture.STATE_MEMORY_KEY, memory);
				} else {
					architecture.setStateMemory(agent, memory);
				}
			} else if (!memory.isEmpty()) {
				memory.forEach((k, v) -> scope.addVarWithValue(k, v));
			}
		}
		if (enter) {
			if (enterActions != null) { scope.execute(enterActions); }
			if (agent.dead()) return false;
			if (architecture == null) {
				agent.setBool(FsmArchitecture.ENTER_KEY, false);
			} else {
				architecture.setEnter(agent, false);
			}
		}

		return true;
	}

	private FsmArchitecture architectureOf(final IAgent agent) {
		return agent != null && agent.getSpecies().getArchitecture() instanceof final FsmArchitecture architecture
				? architecture : null;
	}

	/**
	 * Body execution.
	 *
	 * @param scope
	 *            the scope
	 * @return the object
	 * @throws GamaRuntimeException
	 *             the gama runtime exception
	 */
	protected Object bodyExecution(final IScope scope) throws GamaRuntimeException {
		return super.privateExecuteIn(scope);
	}

	/**
	 * Evaluate transitions.
	 *
	 * @param scope
	 *            the scope
	 * @return the string
	 * @throws GamaRuntimeException
	 *             the gama runtime exception
	 */
	protected String evaluateTransitions(final IScope scope) throws GamaRuntimeException {
		final IAgent agent = scope.getAgent();
		final FsmArchitecture architecture = architectureOf(agent);
		for (int i = 0; i < transitionsSize; i++) {
			final FsmTransitionStatement transition = transitions.get(i);

			if (transition.evaluatesTrueOn(scope)) {
				final String futureState = transition.getName();
				haltOn(scope);
				scope.execute(transition);
				scope.setAgentVarValue(agent, STATE, futureState);
				return futureState;
			}
		}
		if (hasStateLocals && agent != null && !agent.dead()) {
			scope.saveAllVarValuesIn(architecture == null ? agent.getAttribute(FsmArchitecture.STATE_MEMORY_KEY)
					: architecture.getStateMemory(agent));
		}
		return name;

	}

	@Override
	public Object privateExecuteIn(final IScope scope) throws GamaRuntimeException {
		if (!beginExecution(scope)) return null;
		bodyExecution(scope);
		return evaluateTransitions(scope);
	}

	/**
	 * Halt on.
	 *
	 * @param scope
	 *            the scope
	 * @throws GamaRuntimeException
	 *             the gama runtime exception
	 */
	public void haltOn(final IScope scope) throws GamaRuntimeException {
		if (exitActions != null) { scope.execute(exitActions); }
	}

	/** Builds a read-only specification of this FSM state for compiled whole-species stepping. */
	public gama.api.kernel.skill.IArchitecture.FsmStateSpec toFsmStateSpec() {
		final IStatement[] transArr = new IStatement[transitionsSize];
		final String[] targets = new String[transitionsSize];
		final IExpression[] whens = new IExpression[transitionsSize];
		for (int i = 0; i < transitionsSize; i++) {
			final FsmTransitionStatement t = transitions.get(i);
			transArr[i] = t;
			targets[i] = t.getName();
			whens[i] = t.getWhenExpression();
		}
		return new gama.api.kernel.skill.IArchitecture.FsmStateSpec(getName(), this, enterActions, exitActions,
				transArr, targets, whens, hasStateLocals);
	}

	/**
	 * Gets the exit statement.
	 *
	 * @return the exit statement
	 */
	public FsmExitStatement getExitStatement() { return exitActions; }

	/**
	 * Checks for exit actions.
	 *
	 * @return true, if successful
	 */
	public boolean hasExitActions() {
		return exitActions != null;
	}

	/**
	 * Checks if is initial.
	 *
	 * @return true, if is initial
	 */
	public boolean isInitial() { return isInitial; }

	/**
	 * Checks if is final.
	 *
	 * @return true, if is final
	 */
	public boolean isFinal() { return isFinal; }

}
