/*******************************************************************************************************
 *
 * ActionStatement.java, in gama.api, is part of the source code of the GAMA modeling and simulation platform
 * (v.2025-03).
 *
 * (c) 2007-2026 UMI 209 UMMISCO IRD/SU & Partners (IRIT, MIAT, ESPACE-DEV, CTU)
 *
 * Visit https://github.com/gama-platform/gama for license information and contacts.
 *
 ********************************************************************************************************/
package gama.api.gaml.statements;

import java.util.Map;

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
import gama.api.annotations.serializer;
import gama.api.annotations.validator;
import gama.api.compilation.descriptions.IDescription;
import gama.api.compilation.descriptions.IExperimentDescription;
import gama.api.compilation.serialization.StatementSerializer;
import gama.api.compilation.bytecode.CompiledAction;
import gama.api.compilation.validation.ActionValidator;
import gama.api.exceptions.GamaRuntimeException;
import gama.api.gaml.expressions.IExpression;
import gama.api.gaml.expressions.IExpressionDescription;
import gama.api.gaml.statements.ActionStatement.ActionSerializer;
import gama.api.gaml.symbols.Arguments;
import gama.api.gaml.symbols.ISymbol;
import gama.api.gaml.types.IType;
import gama.api.kernel.object.IObject;
import gama.api.kernel.simulation.IExperimentAgent;
import gama.api.kernel.simulation.ISimulationAgent;
import gama.api.runtime.scope.IScope;
import gama.api.runtime.scope.Invocation;

/**
 * Implementation of GAML action statements.
 *
 * <p>
 * Actions are reusable, parameterized procedures that can be defined in species, models, or experiments. They function
 * similarly to methods in object-oriented programming, accepting parameters and optionally returning values.
 * </p>
 *
 * <h2>Features</h2>
 * <ul>
 * <li><b>Parameters:</b> Actions can accept typed parameters with optional default values</li>
 * <li><b>Return Values:</b> Actions can return values of any type</li>
 * <li><b>Invocation:</b> Actions are called using the 'do' statement</li>
 * <li><b>Inheritance:</b> Actions can be overridden in child species</li>
 * <li><b>Virtual Actions:</b> Abstract actions that must be implemented by child species</li>
 * </ul>
 *
 * <h2>Declaration Syntax</h2>
 *
 * <pre>
 * {@code
 * // Simple action with no parameters or return value
 * action simple_action() {
 *     write "Executing simple action";
 * }
 *
 * // Action with parameters
 * action move_to(point target, float speed) {
 *     location <- location + (target - location) * speed;
 * }
 *
 * // Action with return value
 * float distance_to(agent other) {
 *     return self distance_to other;
 * }
 *
 * // Virtual action (must be implemented by subclasses)
 * int calculate_fitness() virtual: true;
 * }
 * </pre>
 *
 * <h2>Invocation</h2>
 *
 * <pre>
 * {@code
 * // Call without parameters
 * do simple_action();
 *
 * // Call with parameters
 * do move_to(target: my_target, speed: 0.5);
 *
 * // Call with return value
 * float dist <- distance_to(other_agent);
 * }
 * </pre>
 *
 * <h2>Argument Handling</h2>
 * <p>
 * The action maintains two sets of arguments:
 * </p>
 * <ul>
 * <li><b>Formal arguments:</b> Parameter declarations with types and defaults</li>
 * <li><b>Runtime arguments:</b> Actual values provided during invocation</li>
 * </ul>
 * <p>
 * Runtime arguments are complemented with formal arguments to fill in any missing values from defaults.
 * </p>
 *
 * @author Alexis Drogoul (alexis.drogoul@ird.fr)
 * @since GAMA 1.0
 * @see AbstractStatementSequenceWithArgs
 * @see IStatement.Action
 * @see Arguments
 */
@symbol (
		name = IKeyword.ACTION,
		kind = ISymbolKind.ACTION,
		with_sequence = true,
		with_args = true,
		unique_name = true,
		concept = { IConcept.SPECIES, IConcept.ACTION })
@inside (
		kinds = { ISymbolKind.SPECIES, ISymbolKind.EXPERIMENT, ISymbolKind.MODEL, ISymbolKind.CLASS },
		symbols = { "ui_button", "ui_switch", "ui_slider", "ui_radio" })
@facets (
		value = { @facet (
				name = IKeyword.NAME,
				type = IType.ID,
				optional = false,
				doc = @doc ("identifier of the action")),
				@facet (
						name = IKeyword.TYPE,
						type = IType.TYPE_ID,
						optional = true,
						doc = @doc ("the action returned type"),
						internal = true),
				@facet (
						name = IKeyword.OF,
						type = IType.TYPE_ID,
						optional = true,
						doc = @doc ("if the action returns a container, the type of its elements"),
						internal = true),
				@facet (
						name = IKeyword.INDEX,
						type = IType.TYPE_ID,
						optional = true,
						doc = @doc ("if the action returns a map, the type of its keys"),
						internal = true),
				@facet (
						name = IKeyword.VIRTUAL,
						type = IType.BOOL,
						optional = true,
						doc = @doc ("true if the action is virtual (defined without a set of instructions) (false by default)")),
				@facet (
						name = IKeyword.VOID,
						type = IType.BOOL,
						optional = true,
						internal = true,
						doc = @doc ("true if the action is void (does not return a value) (false by default)")), },
		omissible = IKeyword.NAME)
@doc (
		value = "Allows to define in a species, model or experiment a new action that can be called elsewhere.",
		usages = { @usage (
				value = "The simplest syntax to define an action that does not take any parameter and does not return anything is:",
				examples = { @example (
						value = "action simple_action() {",
						isExecutable = false),
						@example (
								value = "   // [set of statements]",
								isExecutable = false),
						@example (
								value = "}",
								isExecutable = false) }),
				@usage (
						value = "If the action needs some parameters, they can be specified betwee, braquets after the identifier of the action:",
						examples = { @example (
								value = "action action_parameters(int i, string s){",
								isExecutable = false),
								@example (
										value = "   // [set of statements using i and s]",
										isExecutable = false),
								@example (
										value = "}",
										isExecutable = false) }),
				@usage (
						value = "If the action returns any value, the returned type should be used instead of the \"action\" keyword. A return statement inside the body of the action statement is mandatory.",
						examples = { @example (
								value = "int action_return_val(int i, string s){",
								isExecutable = false),
								@example (
										value = "   // [set of statements using i and s]",
										isExecutable = false),
								@example (
										value = "   return i + i;",
										isExecutable = false),
								@example (
										value = "}",
										isExecutable = false) }),
				@usage (
						value = "If virtual: is true, then the action is abstract, which means that the action is defined without body. A species containing at least one abstract action is abstract. Agents of this species cannot be created. The common use of an abstract action is to define an action that can be used by all its sub-species, which should redefine all abstract actions and implements its body.",
						examples = { @example (
								value = "species parent_species {",
								isExecutable = false),
								@example (
										value = "   int virtual_action(int i, string s) virtual: true;",
										isExecutable = false),
								@example (
										value = "}",
										isExecutable = false),
								@example (
										value = "",
										isExecutable = false),
								@example (
										value = "species children parent: parent_species {",
										isExecutable = false),
								@example (
										value = "   int virtual_action(int i, string s) {",
										isExecutable = false),
								@example (
										value = "      return i + i;",
										isExecutable = false),
								@example (
										value = "   }",
										isExecutable = false),
								@example (
										value = "}",
										isExecutable = false) }) },
		see = { "do" })
@validator (ActionValidator.class)
@serializer (ActionSerializer.class)
@SuppressWarnings ({ "rawtypes" })
public class ActionStatement extends AbstractStatementSequenceWithArgs implements IStatement.Action {

	/**
	 * Custom serializer for action statements.
	 *
	 * <p>
	 * This serializer generates proper GAML syntax for actions, including the return type as the keyword (instead of
	 * 'action') when a return type is specified.
	 * </p>
	 */
	public static class ActionSerializer extends StatementSerializer {

		@Override
		public String serializeFacetValue(final IDescription s, final String key, final boolean includingBuiltIn) {
			if (TYPE.equals(key)) return null;
			return super.serializeFacetValue(s, key, includingBuiltIn);
		}

		@Override
		protected void serializeArg(final IDescription desc, final IDescription arg, final StringBuilder sb,
				final boolean includingBuiltIn) {
			final String name = arg.getLitteral(NAME);
			final IExpressionDescription type = arg.getFacet(TYPE);
			final IExpressionDescription def = arg.getFacet(DEFAULT);

			sb.append(type == null ? "unknown" : type.serializeToGaml(includingBuiltIn)).append(" ").append(name);
			if (def != null) { sb.append(" <- ").append(def.serializeToGaml(includingBuiltIn)); }
		}

		@Override
		public void serializeKeyword(final IDescription desc, final StringBuilder sb, final boolean includingBuiltIn) {
			String type = desc.getGamlType().serializeToGaml(includingBuiltIn);
			if (UNKNOWN.equals(type)) { type = ACTION; }
			sb.append(type).append(" ");
		}

	}

	/** The formal parameter declarations for this action. */
	Arguments formalArgs = new Arguments();

	/** Pre-extracted formal parameter names, types, and default expressions to avoid per-call Map/iterator traversal. */
	private String[] formalNames;
	private IType<?>[] formalTypes;
	private IExpression[] formalDefaultExprs;

	/** Sentinel marking an action for which Stage 3 direct-action compilation was declined. */
	private static final Object NO_COMPILED_ACTION = new Object();

	/** Lazily compiled Stage 3 direct-call action descriptor (keyed to the owning species/class). */
	private volatile Object compiledDirectAction;

	/** Precompiled callers may still hold the old handle after the action is reassembled. */
	public boolean isCurrentDirectAction(final CompiledAction binding) { return binding == compiledDirectAction; }

	@Override
	public boolean isSpeciesBodyCandidate() { return getClass() == ActionStatement.class && !simulationContext; }

	@Override
	public synchronized void setChildren(final Iterable<? extends ISymbol> children) {
		super.setChildren(children);
		compiledDirectAction = null;
	}

	/** The simulation context. */
	private final boolean simulationContext;

	/**
	 * Constructs a new action statement.
	 *
	 * <p>
	 * Initializes the action with its description and extracts the action name from the NAME facet.
	 * </p>
	 *
	 * @param desc
	 *            the action description
	 */
	public ActionStatement(final IDescription desc) {
		super(desc);
		if (hasFacet(IKeyword.NAME)) { name = getLiteral(IKeyword.NAME); }
		simulationContext = IExperimentDescription.actionsUseSimulation(desc);

	}

	@Override
	public Object privateExecuteIn(final IScope scope) throws GamaRuntimeException {
		if (!simulationContext || scope.getAgent() instanceof ISimulationAgent) return super.privateExecuteIn(scope);
		if (!(scope.getAgent() instanceof IExperimentAgent experiment))
			throw GamaRuntimeException.error("Action " + getName() + " requires its experiment as receiver.", scope);
		final ISimulationAgent simulation = experiment.getSimulation();
		if (simulation == null || simulation.dead())
			throw GamaRuntimeException.error("No current simulation is available for action " + getName(), scope);
		final Invocation invocation = scope.takeInvocation(this);
		Arguments forwarded = invocation == null ? null : invocation.args();
		if (forwarded != null) {
			final var caller = invocation.caller();
			final boolean pushed = caller != null && scope.push(caller);
			try {
				forwarded = forwarded.evaluateAgainst(scope);
			} finally {
				if (pushed) { scope.pop(caller); }
			}
		}
		final var result = scope.execute(this, simulation, true, forwarded);
		if (!result.passed())
			throw GamaRuntimeException.error("Could not execute action " + getName() + " in its simulation.", scope);
		return result.getValue();
	}

	/**
	 * Exits the action's scope and clears the return status.
	 *
	 * <p>
	 * Actions always clear the action-halted status to ensure return statements don't affect outer scopes.
	 * </p>
	 *
	 * @param scope
	 *            the execution scope
	 */
	@Override
	public void leaveScope(final IScope scope) {
		// Clears any _action_halted status present
		scope.getAndClearReturnStatus();
		super.leaveScope(scope);
	}

	/**
	 * Complements the arguments passed by the caller with the formal arguments (including their default values). The
	 * arguments passed are copied, as they may be shared.
	 *
	 * @param args
	 *            the arguments passed by the caller (may be null)
	 * @return the complemented arguments
	 */
	@Override
	protected void stackCallArguments(final IScope scope, final Arguments callerArgs, final IObject caller) {
		// Push caller-supplied arguments directly to avoid allocating a merged Arguments copy on every action call.
		if (callerArgs != null) { scope.stackArguments(callerArgs, caller); }
		final String[] names = formalNames;
		if (names == null || names.length == 0) return;
		if (callerArgs != null && callerArgs.size() >= names.length) {
			boolean allProvided = true;
			for (int i = 0; i < names.length; i++) {
				if (!callerArgs.hasArg(names[i])) {
					allProvided = false;
					break;
				}
			}
			if (allProvided) return;
		}
		// Evaluate only missing formal defaults, preserving the caller's agent context when a caller was provided.
		boolean callerPushed = false;
		if (caller != null) { callerPushed = scope.push(caller); }
		try {
			final IExpression[] defaults = formalDefaultExprs;
			for (int i = 0; i < names.length; i++) {
				final String formalName = names[i];
				if (callerArgs == null || !callerArgs.hasArg(formalName)) {
					final IExpression expr = defaults[i];
					if (expr != null) { scope.addVarWithValue(formalName, expr.value(scope)); }
				}
			}
		} finally {
			if (callerPushed) { scope.pop(caller); }
		}
	}

	@Override
	protected Arguments actualArgs(final Arguments args) {
		if (formalArgs.isEmpty()) return args;
		final Arguments result = new Arguments(args);
		result.complementWith(formalArgs);
		return result;
	}

	/**
	 * Sets the formal parameter declarations for this action.
	 *
	 * <p>
	 * Formal arguments define the parameters this action accepts, including their names, types, and default values.
	 * </p>
	 *
	 * @param args
	 *            the formal argument declarations
	 */
	/** Returns true when this action must redirect from experiment to simulation scope. */
	public boolean isSimulationContext() { return simulationContext; }

	/** Returns the ordered formal parameter names, or {@code null} if this action takes no parameters. */
	public String[] getFormalNames() { return formalNames; }

	/** Returns the ordered formal parameter GAML types matching {@link #getFormalNames()}, or {@code null}. */
	public IType<?>[] getFormalTypes() { return formalTypes; }

	/** Returns the ordered formal parameter default expressions matching {@link #getFormalNames()}, or {@code null}. */
	public IExpression[] getFormalDefaultExprs() { return formalDefaultExprs; }

	/**
	 * Lazily compiles this action into a Stage 3 {@link gama.api.compilation.bytecode.CompiledAction} bound to
	 * {@code ownerClass}, or returns {@code null} when direct compilation is disabled or unsupported.
	 */
	public gama.api.compilation.bytecode.CompiledAction getOrCompileDirectAction(
			final gama.api.kernel.object.IClass ownerClass, final gama.api.kernel.object.IClass modelSpecies) {
		if (!gama.api.compilation.bytecode.BytecodeRuntime.isEnabled(ownerClass, modelSpecies) || simulationContext)
			return null;
		final Object cached = compiledDirectAction;
		if (cached != null) {
			if (cached == NO_COMPILED_ACTION) return null;
			final gama.api.compilation.bytecode.CompiledAction ca =
					(gama.api.compilation.bytecode.CompiledAction) cached;
			return ca.ownerClass() == ownerClass ? ca : null;
		}
		synchronized (this) {
			final Object again = compiledDirectAction;
			if (again != null) {
				if (again == NO_COMPILED_ACTION) return null;
				final gama.api.compilation.bytecode.CompiledAction ca =
						(gama.api.compilation.bytecode.CompiledAction) again;
				return ca.ownerClass() == ownerClass ? ca : null;
			}
			final gama.api.compilation.bytecode.CompiledAction built =
					gama.api.compilation.bytecode.GamlBytecodeCompiler.compileDirectAction(this, ownerClass,
							modelSpecies);
			if (built == null) {
				// Do not cache NO_COMPILED_ACTION if skipped only due to an active recursive compilation cycle.
				if (!gama.api.compilation.bytecode.GamlBytecodeCompiler.isCompilingAction(this)) {
					compiledDirectAction = NO_COMPILED_ACTION;
				}
				return null;
			}
			compiledDirectAction = built;
			return built;
		}
	}

	@Override
	public synchronized void setFormalArgs(final Arguments args) {
		compiledDirectAction = null;
		formalArgs.putAll(args);
		if (formalArgs.isEmpty()) {
			formalNames = null;
			formalTypes = null;
			formalDefaultExprs = null;
		} else {
			final int n = formalArgs.size();
			final String[] names = new String[n];
			final IType<?>[] types = new IType<?>[n];
			final IExpression[] exprs = new IExpression[n];
			final java.util.Map<String, IType<?>> descTypes = new java.util.HashMap<>(n * 2);
			if (description instanceof gama.api.compilation.descriptions.IStatementDescription sd) {
				for (final IDescription argDesc : sd.getFormalArgs()) {
					if (argDesc != null && argDesc.getName() != null) {
						descTypes.put(argDesc.getName(), argDesc.getGamlType());
					}
				}
			}
			int i = 0;
			for (final Map.Entry<String, IExpressionDescription> entry : formalArgs.entrySet()) {
				final String argName = entry.getKey();
				names[i] = argName;
				final IExpressionDescription desc = entry.getValue();
				final IExpression expr = desc == null ? null : desc.getExpression();
				exprs[i] = expr;
				IType<?> t = descTypes.get(argName);
				if (t == null && expr != null) { t = expr.getGamlType(); }
				types[i] = t;
				i++;
			}
			formalNames = names;
			formalTypes = types;
			formalDefaultExprs = exprs;
		}
	}

	@Override
	public void dispose() {
		compiledDirectAction = null;
		formalArgs.dispose();
		super.dispose();
	}
}
