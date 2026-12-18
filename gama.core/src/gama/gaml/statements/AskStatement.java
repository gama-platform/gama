/*******************************************************************************************************
 *
 * AskStatement.java, in gama.core, is part of the source code of the GAMA modeling and simulation platform
 * .
 *
 * (c) 2007-2024 UMI 209 UMMISCO IRD/SU & Partners (IRIT, MIAT, TLU, CTU)
 *
 * Visit https://github.com/gama-platform/gama for license information and contacts.
 *
 ********************************************************************************************************/
package gama.gaml.statements;

import java.util.Arrays;
import java.util.List;
import java.util.RandomAccess;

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
import gama.api.compilation.descriptions.IDescription;
import gama.api.exceptions.GamaRuntimeException;
import gama.api.gaml.expressions.IExpression;
import gama.api.gaml.statements.AbstractStatementSequence;
import gama.api.gaml.statements.IStatement;
import gama.api.gaml.statements.IStatement.Breakable;
import gama.api.gaml.symbols.ISymbol;
import gama.api.gaml.types.Cast;
import gama.api.gaml.types.IType;
import gama.api.gaml.types.Types;
import gama.api.kernel.agent.IAgent;
import gama.api.runtime.GamaExecutorService;
import gama.api.runtime.scope.IScope;
import gama.api.types.misc.IContainer;

// A group of commands that can be executed on remote agents.

/**
 * The Class AskStatement.
 *
 * <p><b>Thread-safety:</b> declared {@code volatile} so that the single write performed by
 * {@link #setChildren(Iterable)} during construction is guaranteed to be visible to all threads
 * that subsequently call {@link #privateExecuteIn(IScope)}, even when those threads belong to
 * different parallel simulations sharing this statement instance.</p>
 */
@symbol (
		name = IKeyword.ASK,
		kind = ISymbolKind.SEQUENCE_STATEMENT,
		with_sequence = true,
		breakable = true,
		continuable = true,
		remote_context = true,
		concept = { IConcept.SPECIES })
@facets (
		value = { @facet (
				name = IKeyword.PARALLEL,
				type = { IType.BOOL, IType.INT },
				optional = true,
				doc = @doc ("(experimental) setting this facet to 'true' allows 'ask' to process targets concurrently, using the global thread-count preference as the splitting threshold; setting it to an integer sets the splitting threshold explicitly, so target collections at or below that size run sequentially. If omitted or set to false, targets are processed sequentially.")),
				@facet (
						name = IKeyword.TARGET,
						type = { IType.CONTAINER, IType.AGENT },
						of = IType.AGENT,
						optional = false,
						doc = @doc ("an expression that evaluates to an agent or a list of agents")),
				@facet (
						name = IKeyword.AS,
						type = { IType.SPECIES },
						optional = true,
						doc = @doc ("an expression that evaluates to a species")) },
		omissible = IKeyword.TARGET)
@inside (
		kinds = { ISymbolKind.BEHAVIOR, ISymbolKind.SEQUENCE_STATEMENT, ISymbolKind.LAYER, ISymbolKind.OUTPUT },
		symbols = IKeyword.CHART)
@doc (
		value = "Allows an agent, the sender agent (that can be the [Sections161#global world agent]), to ask another (or other) agent(s) to perform a set of statements. If the value of the target facet is nil or empty, the statement is ignored.",
		usages = { @usage (
				name = "Ask agents",
				value = "Ask  a set of receiver agents, stored in a container, to perform a block of statements. The block is evaluated in the context of the agents' species",
				examples = { @example (
						value = "ask ${receiver_agents} {",
						isExecutable = false,
						isPattern = true),
						@example (
								value = "     ${cursor}",
								isExecutable = false,
								isPattern = true),
						@example (
								value = "}",
								isExecutable = false,
								isPattern = true) }),
				@usage (
						name = "Ask one agent",
						menu = usage.CUSTOM,
						path = "Special",
						value = "Ask  one agent to perform a block of statements. The block is evaluated in the context of the agent's species",
						examples = { @example (
								value = "ask ${one_agent} {",
								isExecutable = false,
								isPattern = true),
								@example (
										value = "     ${cursor}",
										isExecutable = false,
										isPattern = true),
								@example (
										value = "}",
										isExecutable = false,
										isPattern = true) }),
				@usage (
						name = "Ask agents and force their species",
						value = "If the species of the receiver agent(s) cannot be determined, it is possible to force it using the `as` facet. An error is thrown if an agent is not a direct or undirect instance of this species",
						examples = { @example (
								value = "ask ${receiver_agent(s)} as: ${a_species_expression} {",
								isExecutable = false,
								isPattern = true),
								@example (
										value = "     ${cursor}",
										isExecutable = false,
										isPattern = true),
								@example (
										value = "}",
										isExecutable = false,
										isPattern = true) }),
				@usage (
						name = "Ask one agent casted to a species",
						value = "If the species of the receiver agent cannot be determined, it is possible to force it by casting the agent. Nothing happens if the agent cannot be casted to this species",
						pattern = "ask ${species_name}(${receiver_agent}) {\n\t ${cursor}\n}"),
				@usage (
						name = "Ask agents belonging to a species",
						value = "To ask a set of agents to do something only if they belong to a given species, the `of_species` operator can be used. If none of the agents belong to the species, nothing happens",
						examples = { @example (
								value = "ask ${receiver_agents} of_species ${species_name} {",
								isExecutable = false,
								isPattern = true),
								@example (
										value = "     ${cursor}",
										isExecutable = false,
										isPattern = true),
								@example (
										value = "}",
										isExecutable = false,
										isPattern = true) }),
				@usage (
						value = "Any statement can be declared in the block statements. All the statements will be evaluated in the context of the receiver agent(s), as if they were defined in their species, which means that an expression like `self` will represent the receiver agent and not the sender. If the sender needs to refer to itself, some of its own attributes (or temporary variables) within the block statements, it has to use the keyword `myself`.",
						examples = { @example (
								value = "species animal {",
								isExecutable = false),
								@example (
										value = "    float energy <- rnd (1000) min: 0.0;",
										isExecutable = false),
								@example (
										value = "    reflex when: energy > 500 { // executed when the energy is above the given threshold",
										isExecutable = false),
								@example (
										value = "         list<animal> others <- (animal at_distance 5); // find all the neighboring animals in a radius of 5 meters",
										isExecutable = false),
								@example (
										value = "         float shared_energy  <- (energy - 500) / length (others); // compute the amount of energy to share with each of them",
										isExecutable = false),
								@example (
										value = "         ask others { // no need to cast, since others has already been filtered to only include animals",
										isExecutable = false),
								@example (
										value = "              if (energy < 500) { // refers to the energy of each animal in others",
										isExecutable = false),
								@example (
										value = "                   energy <- energy + myself.shared_energy; // increases the energy of each animal",
										isExecutable = false),
								@example (
										value = "                   myself.energy <- myself.energy - myself.shared_energy; // decreases the energy of the sender",
										isExecutable = false),
								@example (
										value = "              }",
										isExecutable = false),
								@example (
										value = "         }",
										isExecutable = false),
								@example (
										value = "    }",
										isExecutable = false),
								@example (
										value = "}",
										isExecutable = false) }) })

public class AskStatement extends AbstractStatementSequence implements IStatement.Breakable, IStatement.Ask {

	/**
	 * The sequence of statements to execute on each target agent.
	 *
	 * <p><b>Thread-safety:</b> declared {@code volatile} so that the single write performed by
	 * {@link #setChildren(Iterable)} during construction is guaranteed to be visible to all threads
	 * that subsequently call {@link #privateExecuteIn(IScope)}, even when those threads belong to
	 * different parallel simulations sharing this statement instance.</p>
	 */
	private volatile RemoteSequence sequence = null;

	/** The target. */
	private final IExpression<?> target;

	/** The parallel. */
	private final IExpression<?> parallel;

	/**
	 * Instantiates a new ask statement.
	 *
	 * @param desc
	 *            the desc
	 */
	public AskStatement(final IDescription desc) {
		super(desc);
		target = getFacet(IKeyword.TARGET);
		parallel = getFacet("parallel");
		if (target != null) { setName("ask " + target.serializeToGaml(false)); }
		// targetsSimulations = targetsSimulations();
	}

	@Override
	public void setChildren(final Iterable<? extends ISymbol> com) {
		sequence = new RemoteSequence(description);
		sequence.setName("commands of " + getName());
		sequence.setChildren(com);
	}

	@Override
	public IExpression<?> getTarget() { return target; }

	@Override
	public IExpression<?> getParallel() { return parallel; }

	@Override
	public IStatement.Remote getSequence() { return sequence; }

	@Override
	public Iterable<IStatement> getSubStatements() {
		return sequence == null ? java.util.List.of() : sequence.getSubStatements();
	}

	@Override
	public void enterScope(final IScope scope) {
		// AskStatement delegates execution to its RemoteSequence, which manages its own frame.
	}

	@Override
	public void leaveScope(final IScope scope) {
		// Managed by RemoteSequence.
	}

	@SuppressWarnings ({ "rawtypes", "unchecked" })
	@Override
	public Object privateExecuteIn(final IScope scope) {
		final Object t = target.value(scope);
		if (t instanceof gama.api.kernel.agent.IPopulation pop) {
			GamaExecutorService.execute(scope, sequence, pop.toLivingAgentsArray(), parallel);
			return this;
		}
		if (t instanceof gama.api.kernel.species.ISpecies sp) {
			final gama.api.kernel.agent.IPopulation<? extends IAgent> pop = sp.getPopulation(scope);
			if (pop != null) {
				GamaExecutorService.execute(scope, sequence, pop.toLivingAgentsArray(), parallel);
				return this;
			}
		}
		if (t instanceof List<?> list) {
			final int n = list.size();
			if (n == 0) return this;
			final IAgent[] arr = new IAgent[n];
			int count = 0;
			if (list instanceof RandomAccess) {
				for (int i = 0; i < n; i++) {
					final Object o = list.get(i);
					final IAgent a = o instanceof IAgent ag ? ag : Cast.asAgent(scope, o);
					if (a != null) { arr[count++] = a; }
				}
			} else {
				for (final Object o : list) {
					final IAgent a = o instanceof IAgent ag ? ag : Cast.asAgent(scope, o);
					if (a != null) { arr[count++] = a; }
				}
			}
			if (count > 0) {
				GamaExecutorService.execute(scope, sequence, count == n ? arr : Arrays.copyOf(arr, count), parallel);
			}
			return this;
		}
		if (t instanceof IContainer ic) {
			GamaExecutorService.execute(scope, sequence,
					((IContainer<?, IAgent>) ic).listValue(scope, Types.AGENT, false), parallel);
			return this;
		}
		IAgent agent;
		if (t instanceof IAgent) {
			agent = (IAgent) t;
		} else {
			agent = Cast.asAgent(scope, t);
			if (agent == null) throw GamaRuntimeException.error("Can not execute ask on a nil agent", scope);
		}
		return scope.executeValue(sequence, agent, false, null);
	}

	@Override
	public void dispose() {
		sequence.dispose();
		super.dispose();
	}

}