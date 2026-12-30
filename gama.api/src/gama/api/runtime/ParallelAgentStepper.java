/*******************************************************************************************************
 *
 * ParallelAgentStepper.java, in gama.core, is part of the source code of the
 * GAMA modeling and simulation platform .
 *
 * (c) 2007-2024 UMI 209 UMMISCO IRD/SU & Partners (IRIT, MIAT, TLU, CTU)
 *
 * Visit https://github.com/gama-platform/gama for license information and contacts.
 * 
 ********************************************************************************************************/
package gama.api.runtime;

import java.util.Spliterator;

import gama.api.compilation.acceleration.ICompiledSpeciesStep;
import gama.api.exceptions.GamaRuntimeException;
import gama.api.kernel.agent.IAgent;
import gama.api.runtime.scope.IScope;
import gama.api.types.geometry.IShape;

/**
 * Parallel executor for stepping a collection of agents through one simulation cycle.
 * 
 * <p>
 * ParallelAgentStepper extends {@link ParallelAgentRunner} to execute the {@link IStepable#step(IScope)} method on
 * multiple agents concurrently. It's used by {@link GamaExecutorService} when parallel execution is enabled for
 * species or grid populations.
 * </p>
 * 
 * <p>
 * The stepping process:
 * </p>
 * <ol>
 * <li>Each agent in the collection has its step() method called</li>
 * <li>Agents execute their reflexes and scheduled behaviors</li>
 * <li>Stepping continues until all agents complete or one fails</li>
 * <li>Returns true if all agents stepped successfully, false if any failed</li>
 * <li>Each partition is consumed sequentially on one thread; no shared state is needed</li>
 * </ol>
 * 
 * <p>
 * <b>Important:</b> Parallel stepping can improve performance for large populations but may affect reproducibility of
 * simulations due to non-deterministic execution order. Users should be aware that enabling parallel species/grid
 * execution trades reproducibility for speed.
 * </p>
 * 
 * <p>
 * Usage example (typically internal):
 * </p>
 * 
 * <pre>
 * Spliterator&lt;IAgent&gt; agents = AgentSpliterator.of(population, threshold);
 * ParallelAgentStepper stepper = new ParallelAgentStepper(scope, agents);
 * Boolean success = GamaExecutorService.AGENT_PARALLEL_EXECUTOR.invoke(stepper);
 * </pre>
 * 
 * @see ParallelAgentRunner
 * @see IStepable
 * @see GamaExecutorService
 */
public class ParallelAgentStepper extends ParallelAgentRunner<Boolean> {

	/** Optional compiled batch stepper resolved once before fork-join fan-out. */
	final ICompiledSpeciesStep compiledStep;

	/**
	 * Constructs a new ParallelAgentStepper to step agents through a simulation cycle.
	 * 
	 * @param scope
	 *            the execution scope providing simulation context
	 * @param agents
	 *            the spliterator managing the agents to step
	 */
	public ParallelAgentStepper(final IScope scope, final Spliterator<IAgent> agents) {
		this(scope, agents, null);
	}

	/**
	 * Constructs a new ParallelAgentStepper with an optional compiled species batch stepper so each parallel leaf
	 * partition runs compiled bytecode directly instead of falling back to per-agent {@code scope.step(agent)}.
	 */
	public ParallelAgentStepper(final IScope scope, final Spliterator<IAgent> agents,
			final ICompiledSpeciesStep compiledStep) {
		super(scope, agents);
		this.compiledStep = compiledStep;
	}

	/**
	 * Steps all agents in this partition through one simulation cycle.
	 * 
	 * <p>
	 * Iterates through the agents and calls {@link IScope#step(IAgent)} on each one, which executes the agent's
	 * reflexes and other scheduled behaviors. Stops early on the first failure. This partition is consumed by a single
	 * thread, so a plain {@code boolean} is used instead of an {@link java.util.concurrent.atomic.AtomicBoolean}.
	 * </p>
	 * 
	 * @param scope
	 *            the execution scope to use for stepping
	 * @return true if all agents stepped successfully, false if any agent's step failed
	 * @throws GamaRuntimeException
	 *             if an error occurs during agent stepping
	 */
	/**
	 * Steps a contiguous slice of agents sequentially without spliterator or lambda overhead.
	 * Skips null and already-dead agents (matching sequential {@link GamaExecutorService} semantics).
	 */
	static boolean stepSequential(final IScope scope, final IShape[] array, final int begin, final int end)
			throws GamaRuntimeException {
		return stepSequential(scope, array, begin, end, null);
	}

	/**
	 * Steps a contiguous slice of agents sequentially, using the compiled species batch stepper when available.
	 */
	static boolean stepSequential(final IScope scope, final IShape[] array, final int begin, final int end,
			final ICompiledSpeciesStep compiledStep) throws GamaRuntimeException {
		if (compiledStep != null) return compiledStep.stepBatch(scope, array, begin, end);
		for (int i = begin; i < end; i++) {
			final IAgent agent = (IAgent) array[i];
			if (agent == null || agent.dead()) { continue; }
			if (!scope.step(agent).passed()) return false;
		}
		return true;
	}

	@Override
	public Boolean executeOn(final IScope scope) throws GamaRuntimeException {
		if (agents instanceof AgentSpliterator as) {
			final int start = as.begin;
			as.begin = as.end;
			return stepSequential(scope, as.agents, start, as.end, compiledStep);
		}
		final boolean[] ok = { true };
		agents.forEachRemaining(agent -> {
			if (!ok[0] || agent == null || agent.dead()) return;
			ok[0] = scope.step(agent).passed();
		});
		return ok[0];
	}

	/**
	 * Merges the Boolean results of two parallel partitions by performing a logical AND.
	 * 
	 * <p>
	 * Both halves must have succeeded for the overall step to be considered successful.
	 * </p>
	 * 
	 * @param leftResult
	 *            result from the forked left sub-task
	 * @param rightResult
	 *            result from the current thread's computation
	 * @return {@code true} only if both halves returned {@code true}
	 */
	@Override
	protected Boolean mergeResults(final Boolean leftResult, final Boolean rightResult) {
		return leftResult && rightResult;
	}

	/**
	 * Creates a sub-task for stepping a subset of agents.
	 * 
	 * @param sub
	 *            the spliterator for the agent subset
	 * @return a new ParallelAgentStepper for the subset
	 */
	@Override
	ParallelAgentRunner<Boolean> subTask(final Spliterator<IAgent> sub) {
		return new ParallelAgentStepper(originalScope, sub, compiledStep);
	}

}