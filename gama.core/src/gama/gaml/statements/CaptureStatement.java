/*******************************************************************************************************
 *
 * CaptureStatement.java, in gama.api, is part of the source code of the GAMA modeling and simulation platform
 * (v.2025-03).
 *
 * (c) 2007-2026 UMI 209 UMMISCO IRD/SU & Partners (IRIT, MIAT, ESPACE-DEV, CTU)
 *
 * Visit https://github.com/gama-platform/gama for license information and contacts.
 *
 ********************************************************************************************************/
package gama.gaml.statements;

import java.util.ArrayList;
import java.util.List;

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
import gama.api.annotations.validator;
import gama.api.compilation.descriptions.IDescription;
import gama.api.compilation.descriptions.IDescriptionValidator;
import gama.api.compilation.descriptions.ISpeciesDescription;
import gama.api.compilation.descriptions.IStatementDescription;
import gama.api.compilation.descriptions.ITypeDescription;
import gama.api.constants.IGamlIssue;
import gama.api.exceptions.GamaRuntimeException;
import gama.api.gaml.expressions.IExpression;
import gama.api.gaml.expressions.IVarExpression;
import gama.api.gaml.statements.AbstractStatementSequence;
import gama.api.gaml.statements.IStatement;
import gama.api.gaml.symbols.ISymbol;
import gama.api.gaml.types.IType;
import gama.api.gaml.types.Types;
import gama.api.kernel.agent.IAgent;
import gama.api.kernel.agent.IMacroAgent;
import gama.api.kernel.agent.IPopulation;
import gama.api.kernel.species.ISpecies;
import gama.api.runtime.scope.FlowStatus;
import gama.api.runtime.scope.IScope;
import gama.api.types.list.GamaListFactory;
import gama.api.types.list.IList;
import gama.api.types.misc.IContainer;
import gama.gaml.statements.CaptureStatement.CaptureValidator;

/**
 * The Class CaptureStatement.
 *
 * <p><b>Thread-safety:</b> the fields {@link #target}, {@link #microSpeciesName} and {@link #sequence}
 * are all written during construction (constructor or {@link #setChildren(Iterable)}) and then read
 * during execution by potentially many threads in parallel simulations. They are declared
 * {@code volatile} so that every thread always observes the most-recently written value, including
 * the {@code null} written by {@link #dispose()}.</p>
 */
@symbol (
		name = IKeyword.CAPTURE,
		kind = ISymbolKind.SEQUENCE_STATEMENT,
		with_sequence = true,
		breakable = true,
		continuable = true,
		concept = { IConcept.MULTI_LEVEL },
		remote_context = true)
@inside (
		kinds = { ISymbolKind.BEHAVIOR, ISymbolKind.SEQUENCE_STATEMENT })
@facets (
		value = { @facet (
				doc = @doc ("an expression that is evaluated as an agent or a list of the agent to be captured"),
				name = IKeyword.TARGET,
				type = { IType.AGENT, IType.CONTAINER },
				of = IType.AGENT,
				optional = false),
				@facet (
						name = IKeyword.AS,
						type = IType.SPECIES,
						optional = true,
						doc = @doc ("the species that the captured agent(s) will become, this is a micro-species of the calling agent's species")),
				@facet (
						name = IKeyword.RETURNS,
						declares_new_temp = true,
						type = IType.LIST,
						of = ITypeProvider.STATEMENT_TYPE,
						optional = true,
						doc = @doc ("an existing compatible variable or a new temporary variable receiving the list of newly captured agent(s)")) },
		omissible = IKeyword.TARGET)
@doc (
		value = "Allows an agent to capture other agent(s) as its micro-agent(s).",
		usages = {

				@usage (
						value = "The preliminary for an agent A to capture an agent B as its micro-agent is that the A's species must defined a micro-species which is a sub-species of B's species (cf. [Species161#Nesting_species Nesting species]).",
						examples = { @example (
								value = "species A {",
								isExecutable = false),
								@example (
										value = "...",
										isExecutable = false),
								@example (
										value = "}",
										isExecutable = false),
								@example (
										value = "species B {",
										isExecutable = false),
								@example (
										value = "...",
										isExecutable = false),
								@example (
										value = "   species C parent: A {",
										isExecutable = false),
								@example (
										value = "   ...",
										isExecutable = false),
								@example (
										value = "   }",
										isExecutable = false),
								@example (
										value = "...",
										isExecutable = false),
								@example (
										value = "}",
										isExecutable = false) }),
				@usage (
						value = "To capture all \"A\" agents as \"C\" agents, we can ask an \"B\" agent to execute the following statement:",
						examples = { @example (
								value = "capture list(B) as: C;",
								isExecutable = false) }),
				@usage (
						value = "Deprecated writing:",
						examples = { @example (
								value = "capture target: list (B) as: C;",
								isExecutable = false) }) },
		see = { "release" })
@validator (CaptureValidator.class)
public class CaptureStatement extends AbstractStatementSequence {

	/**
	 * The Class CaptureValidator.
	 */
	public static class CaptureValidator implements IDescriptionValidator<IStatementDescription> {

		/**
		 * Method validate()
		 *
		 * @see gama.api.compilation.descriptions.IDescriptionValidator#validate(gama.api.compilation.descriptions.IDescription)
		 */
		@Override
		public void validate(final IStatementDescription cd) {
			final String microSpeciesName = cd.getLitteral(AS);
			if (microSpeciesName != null) {
				final ITypeDescription macroSpecies = cd.getTypeContext();
				if (!macroSpecies.isSpecies()) {
					cd.error("A capture statement can only be defined in a species", IGamlIssue.WRONG_CONTEXT);
					return;
				}
				final ITypeDescription microSpecies =
						((ISpeciesDescription) macroSpecies).getMicroSpecies(microSpeciesName);
				if (microSpecies == null) {
					cd.error(macroSpecies.getName() + " species doesn't contain " + microSpeciesName
							+ " as micro-species", IGamlIssue.UNKNOWN_SPECIES, AS, microSpeciesName);
				}
			}

		}
	}

	/**
	 * The target expression. {@code volatile} for safe publication across threads sharing this instance.
	 */
	private volatile IExpression<?> target;

	/** The returns. */
	private final IVarExpression<?> returns;

	/**
	 * The micro-species name from the {@code as} facet. {@code volatile} for safe publication and
	 * safe read of the {@code null} written by {@link #dispose()}.
	 */
	private volatile String microSpeciesName = null;

	/**
	 * The sequence of statements to execute on each captured agent. {@code volatile} so that the
	 * single write from {@link #setChildren(Iterable)} is visible to all executing threads.
	 */
	private volatile RemoteSequence sequence = null;

	/**
	 * Instantiates a new capture statement.
	 *
	 * @param desc
	 *            the desc
	 */
	public CaptureStatement(final IDescription desc) {
		super(desc);
		target = getFacet(IKeyword.TARGET);
		microSpeciesName = getLiteral(IKeyword.AS);
		returns = (IVarExpression<?>) getFacet(IKeyword.RETURNS);
		if (hasFacet(IKeyword.TARGET)) {
			setName(IKeyword.CAPTURE + " " + getFacet(IKeyword.TARGET).serializeToGaml(false));
		}
	}

	@Override
	public void enterScope(final IScope stack) {
		if (returns != null && !(returns instanceof IVarExpression.Agent<?>)
				&& !(returns instanceof IVarExpression.Persistent<?>) && stack.getExecutionContext() != null
				&& !stack.getExecutionContext().hasTempVar(returns.getName())) {
			stack.addVarWithValue(returns.getName(), null);
		}
		super.enterScope(stack);
	}

	@Override
	public void setChildren(final Iterable<? extends ISymbol> com) {
		sequence = new RemoteSequence(description);
		sequence.setName("commands of " + getName());
		sequence.setChildren(com);
	}

	@Override
	public Iterable<IStatement> getSubStatements() {
		return sequence == null ? java.util.List.of() : sequence.getSubStatements();
	}

	@Override
	public Object privateExecuteIn(final IScope scope) throws GamaRuntimeException {
		final IList<IAgent> microAgents = GamaListFactory.create(Types.AGENT);
		final IMacroAgent macroAgent = (IMacroAgent) scope.getAgent();
		final ISpecies macroSpecies = macroAgent.getSpecies();

		final Object t = target.value(scope);

		if (t == null) return null;

		if (t instanceof IContainer) {
			for (final Object o : ((IContainer<?, ?>) t).iterable(scope)) {
				if (o instanceof IAgent) { microAgents.add((IAgent) o); }
			}
		} else if (t instanceof IAgent) { microAgents.add((IAgent) t); }

		final List<IAgent> removedComponents = GamaListFactory.create(Types.AGENT);
		List<IAgent> capturedAgents = GamaListFactory.create();

		if (!microAgents.isEmpty()) {
			if (microSpeciesName != null) { // micro-species name is specified
											// in the "as" facet.
				final ISpecies microSpecies = macroSpecies.getMicroSpecies(microSpeciesName);

				if (microSpecies == null) throw GamaRuntimeException.error(this.name
						+ " can't capture other agents as members of " + microSpeciesName + " population because the "
						+ microSpeciesName + " population is not visible or doesn't exist.", scope);

				final IPopulation<? extends IAgent> microPopulation = macroAgent.getPopulationFor(microSpecies);
				if (microPopulation == null) throw GamaRuntimeException.error(this.name
						+ " can't capture other agents as members of " + microSpeciesName + " population because the "
						+ microSpeciesName + " population is not visible or doesn't exist.", scope);

				for (final IAgent c : microAgents) {
					if (!macroAgent.canCapture(c, microSpecies)) { removedComponents.add(c); }
				}

				if (!removedComponents.isEmpty()) { microAgents.removeAll(removedComponents); }

				if (!microAgents.isEmpty()) {
					capturedAgents = macroAgent.captureMicroAgents(scope, microSpecies, microAgents);
					microAgents.clear();

					// scope.addVarWithValue(IKeyword.MYSELF, macroAgent);
					if (!capturedAgents.isEmpty() && sequence != null && !sequence.isEmpty()) {
						for (final IAgent capturedA : capturedAgents) {
							if (!scope.execute(sequence, capturedA, null).passed()) { break; }
						}
					}
				}
			} else { // micro-species name is not specified in the "as" facet.
				ISpecies microSpecies;
				IAgent capturedAgent;
				// scope.addVarWithValue(IKeyword.MYSELF, macroAgent);
				for (final IAgent c : microAgents) {
					microSpecies = macroSpecies.getMicroSpecies(c.getSpeciesName());

					if (microSpecies != null) {
						capturedAgent = macroAgent.captureMicroAgent(scope, microSpecies, c);

						if (sequence != null && !sequence.isEmpty()) {
							scope.execute(sequence, capturedAgent, null);
							if (scope.interrupted() || scope.getAndClearBreakStatus() == FlowStatus.BREAK) { break; }
						}

						capturedAgents.add(capturedAgent);
					} else {
						removedComponents.add(c);
					}
				}
			}
		}

		if (returns != null) { returns.setVal(scope, capturedAgents, false); }

		// throw GamaRuntimeException if necessary
		if (!removedComponents.isEmpty()) {
			final List<String> raStr = new ArrayList<>();
			for (final IAgent ra : removedComponents) {
				raStr.add(ra.getName());
				raStr.add(", ");
			}
			raStr.remove(raStr.size() - 1);

			// final StringBuilder raB = new StringBuilder();
			// for (final String s : raStr) { raB.append(s); }

			if (microSpeciesName != null) throw GamaRuntimeException.error(
					macroAgent.getName() + " can't capture " + raStr.toString() + " as " + microSpeciesName + " agent",
					scope);
			throw GamaRuntimeException.error(macroAgent.getName() + " can't capture " + raStr.toString()
					+ " as micro-agents because no appropriate micro-population is found to welcome these agents.",
					scope);
		}

		return capturedAgents;
	}

	@Override
	public void dispose() {
		target = null;
		microSpeciesName = null;
		super.dispose();
	}
}