/*******************************************************************************************************
 *
 * SimulationPopulation.java, in gama.core, is part of the source code of the GAMA modeling and simulation platform
 * (v.2025-03).
 *
 * (c) 2007-2026 UMI 209 UMMISCO IRD/SU & Partners (IRIT, MIAT, ESPACE-DEV, CTU)
 *
 * Visit https://github.com/gama-platform/gama for license information and contacts.
 *
 ********************************************************************************************************/
package gama.core.simulation;

import java.util.Collections;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.function.BooleanSupplier;
import java.util.function.Consumer;
import java.util.function.Predicate;
import java.util.function.Supplier;

import gama.annotations.constants.IKeyword;
import gama.api.GAMA;
import gama.api.compilation.bytecode.GamlBytecodeCompiler;
import gama.api.exceptions.GamaRuntimeException;
import gama.api.gaml.statements.IStatement;
import gama.api.gaml.symbols.IVariable;
import gama.api.kernel.agent.IAgent;
import gama.api.kernel.agent.IAgentConstructor;
import gama.api.kernel.agent.IPopulation;
import gama.api.kernel.serialization.ISerialisedAgent;
import gama.api.kernel.simulation.ISimulationAgent;
import gama.api.kernel.species.GamlModelSpecies;
import gama.api.kernel.species.IModelSpecies;
import gama.api.kernel.species.ISpecies;
import gama.api.runtime.GamaExecutorService;
import gama.api.runtime.GamaExecutorService.Caller;
import gama.api.runtime.ISimulationRunner;
import gama.api.runtime.SimulationRunner;
import gama.api.runtime.scope.IScope;
import gama.api.types.geometry.IPoint;
import gama.api.types.list.GamaListFactory;
import gama.api.types.list.IList;
import gama.api.types.topology.AmorphousTopology;
import gama.api.ui.IStatusMessage;
import gama.core.experiment.ExperimentAgent;
import gama.core.experiment.ExperimentSpecies;
import gama.core.experiment.parameters.ParametersSet;
import gama.core.population.GamaPopulation;

/**
 * The Class SimulationPopulation.
 */
@SuppressWarnings ({ "rawtypes", "unchecked" })
public class SimulationPopulation extends GamaPopulation<ISimulationAgent> implements IPopulation.Simulation {

	/** The current simulation. */
	private ISimulationAgent currentSimulation;

	@Override
	public void updateVariables(final IScope scope, final IAgent agent) {
		if (agent != null && agent.getClass() == SimulationAgent.class && agent.getScope() == scope
				&& scope.getCurrentObjectOrAgent() == agent && agent.getSpecies() instanceof GamlModelSpecies model
				&& scope.getModel() == model && scope.getSimulation() == agent
				&& !GAMA.isBenchmarking() && !scope.isTracing()) {
			final var program = model.getCompiledWorldStep(updatableVars);
			if (program != null) {
				program.updateGlobals(scope, agent);
				return;
			}
		}
		super.updateVariables(scope, agent);
	}

	/** The runner. */
	private final ISimulationRunner runner;

	/**
	 * Instantiates a new simulation population.
	 *
	 * @param agent
	 *            the agent
	 * @param species
	 *            the species
	 */
	public SimulationPopulation(final ExperimentAgent agent, final ISpecies species) {
		super(agent, species);
		runner = SimulationRunner.of(this);
	}

	/**
	 * Gets the max number of concurrent simulations.
	 *
	 * @return the max number of concurrent simulations
	 */
	public int getMaxNumberOfConcurrentSimulations() {
		return GamaExecutorService.getParallelism(getHost().getScope(), getHost().getSpecies().getConcurrency(),
				Caller.SIMULATION);
	}

	@Override
	public void removeValue(final IScope scope, final Object value) {
		if (value instanceof ISimulationAgent sim) {
			int index = indexOf(sim);
			if (index == -1) return;
			setCurrentSimulation(nextSimulationAfter(index));
			super.removeValue(scope, value);
		}
	}

	/**
	 * Next simulation after.
	 *
	 * @author Alexis Drogoul (alexis.drogoul@ird.fr)
	 * @param index
	 *            the index
	 * @return the simulation agent
	 * @date 26 août 2023
	 */
	private ISimulationAgent nextSimulationAfter(final int index) {
		if (size() <= 1 || index == -1) return null;
		return get((index + 1) % size());
	}

	@SuppressWarnings ("unchecked")
	@Override
	public ISimulationAgent[] toArray() {
		return super.toArray(new ISimulationAgent[0]);
	}

	/**
	 * Method fireAgentRemoved()
	 *
	 */
	@Override
	protected void fireAgentRemoved(final IScope scope, final IAgent old) {
		super.fireAgentRemoved(scope, old);
		runner.remove((ISimulationAgent) old);
	}

	@Override
	public void initializeFor(final IScope scope) {
		super.initializeFor(scope);
		this.currentAgentIndex = 0;
	}

	@Override
	public void dispose() {
		runner.dispose();
		super.dispose();
	}

	@Override
	public Iterable<ISimulationAgent> iterable(final IScope scope) {
		return (Iterable<ISimulationAgent>) getAgents(scope);
	}

	/**
	 * Creates the agents.
	 *
	 * @param scope
	 *            the scope
	 * @param number
	 *            the number
	 * @param initialValues
	 *            the initial values
	 * @param isRestored
	 *            the is restored
	 * @param toBeScheduled
	 *            the to be scheduled
	 * @param sequence
	 *            the sequence
	 * @return the i list
	 * @throws GamaRuntimeException
	 *             the gama runtime exception
	 */
	@Override
	public IList<ISimulationAgent> createAgents(final IScope scope, final int number,
			final List<? extends Map<String, Object>> initialValues, final boolean isRestored,
			final boolean toBeScheduled, final IStatement sequence) throws GamaRuntimeException {

		final IList<ISimulationAgent> result = GamaListFactory.create(ISimulationAgent.class);
		final IAgentConstructor constr = species.getDescription().getConstructor();
		final boolean isBatch = getHost().getSpecies().isBatch();
		final Runnable createLoop = () -> {
			for (int i = 0; i < number; i++) {

				// Model do not only rely on SimulationAgent

				ISimulationAgent sim = (ISimulationAgent) constr.createOneAgent(this, currentAgentIndex++);
				sim.setScheduled(toBeScheduled);
				sim.setName("Simulation " + sim.getIndex());
				add(sim);
				// Batch experiments now dont allow their simulations to have outputs

				if (!isBatch) {
					sim.setOutputs(((ExperimentSpecies) host.getSpecies()).getOriginalSimulationOutputs());
				}
				if (!scope.interrupted()) {
					// Necessary to set it early -- see Issue #3872
					setCurrentSimulation(sim);
					// One simulation = one thread: the thread is created before the initialization, which runs in it
					runner.add(sim, false);
					final int index = i;
					runner.executeInThreadOf(sim,
							() -> initSimulation(scope, sim, initialValues, index, isRestored, toBeScheduled, sequence,
									isBatch));
					if (toBeScheduled) { runner.add(sim, true); }
					result.add(sim);
				}
			}
		};
		if (isBatch || GAMA.isInHeadLessMode()) {
			createLoop.run();
		} else {
			scope.getGui().getStatus().waitStatus("Initializing simulations", IStatusMessage.SIMULATION_ICON,
					createLoop);
		}

		// Linked to Issue #2430. Should not return this, but the newly created simulations
		// return this;
		return result;
	}

	/**
	 * Inits the simulation.
	 *
	 * @param scope
	 *            the scope
	 * @param sim
	 *            the sim
	 * @param initialValues
	 *            the initial values
	 * @param index
	 *            the index
	 * @param isRestored
	 *            the is restored
	 * @param toBeScheduled
	 *            the to be scheduled
	 * @param sequence
	 *            the sequence
	 */
	private void initSimulation(final IScope scope, final ISimulationAgent sim,
			final List<? extends Map<String, Object>> initialValues, final int index, final boolean isRestored,
			final boolean toBeScheduled, final IStatement sequence, final boolean isBatch) {
		final IModelSpecies model = scope.getModel();
		if (model instanceof GamlModelSpecies gaml) {
			gaml.prepareBytecode();
		} else {
			GamlBytecodeCompiler.precompileModel(model);
		}
		final Runnable initBody = () -> {
			final Map<String, Object> firstInitValues =
					initialValues.isEmpty() ? ParametersSet.EMPTY : initialValues.get(index);
			final Object firstValue = !firstInitValues.isEmpty() ? firstInitValues.values().iterator().next() : null;
			if (firstValue instanceof ISerialisedAgent sa) {
				sim.updateWith(scope, sa);
			} else {
				// See issue #130 -- we add the parameters values to make sure they are passed (but not for batch).
				if (!isBatch) { sim.setExternalInits(getHost().getParameterValues()); }
				sim.setExternalInits(firstInitValues);
				createVariablesFor(sim.getScope(), Collections.singletonList(sim),
						Collections.singletonList(sim.getExternalInits()));
			}

			if (toBeScheduled) {
				if (isRestored || firstValue instanceof ISerialisedAgent) {
					sim.initOutputs();
				} else {
					sim.schedule(scope);
					if (sequence != null && !sequence.isEmpty()) { scope.execute(sequence, sim, null); }
				}
			}
		};
		if (isBatch || GAMA.isInHeadLessMode()) {
			initBody.run();
		} else {
			scope.getGui().getStatus().waitStatus("Instantiating agents", IStatusMessage.SIMULATION_ICON, initBody);
		}
	}

	@Override
	protected boolean allowVarInitToBeOverridenByExternalInit(final IVariable theVar) {
		return switch (theVar.getName()) {
			case IKeyword.SEED, IKeyword.RNG -> !theVar.hasFacet(IKeyword.INIT);
			default -> true;
		};
	}

	@Override
	public ExperimentAgent getHost() { return (ExperimentAgent) super.getHost(); }

	@Override
	public ISimulationAgent getAgent(final IScope scope, final IPoint value) {
		return get(null, 0);
	}

	/**
	 * Sets the host.
	 *
	 * @param agent
	 *            the new host
	 */
	public void setHost(final ExperimentAgent agent) { host = agent; }

	@Override
	public void computeTopology(final IScope scope) throws GamaRuntimeException {
		// Temporary topology set before the world gets a shape
		topology = new AmorphousTopology();
	}

	@Override
	protected boolean stepAgents(final IScope scope) {
		runner.step();
		return true;
	}

	/**
	 * This method can be called by the batch experiments to stop stepping (unschedule) a simulation. Its thread remains
	 * alive until it dies, so that the rest of its lifecycle (e.g. the collection of its results) still runs in it.
	 *
	 * @param sim
	 */
	public void unscheduleSimulation(final ISimulationAgent sim) {
		runner.unschedule(sim);
	}

	@Override
	public <T> T runInThreadOf(final ISimulationAgent sim, final Supplier<T> task) {
		return runner.runInThreadOf(sim, task);
	}

	@Override
	public boolean postInThreadOf(final ISimulationAgent sim, final Runnable task) {
		return runner.post(sim, task);
	}

	@Override
	public boolean isInThreadOf(final ISimulationAgent sim) {
		return runner.isInThreadOf(sim);
	}

	/**
	 * Lets a scheduled simulation run on its own thread, not synchronized with the other simulations, until it is
	 * over.
	 *
	 * @param sim
	 *            a scheduled simulation
	 * @param isOver
	 *            tells when the simulation must stop
	 * @param isPaused
	 *            tells if the simulation should wait before its next step
	 * @param onOver
	 *            called (from the simulation's thread) when the simulation is over
	 */
	public void runAutonomously(final ISimulationAgent sim, final Predicate<ISimulationAgent> isOver,
			final BooleanSupplier isPaused, final Consumer<ISimulationAgent> onOver) {
		runner.runAutonomously(sim, isOver, isPaused, onOver);
	}

	/**
	 * Gets the number of active stepables.
	 *
	 * @return the number of active stepables
	 */
	public Set<ISimulationAgent> getRunningSimulations() { return runner.getStepable(); }

	/**
	 * Gets the number of active threads.
	 *
	 * @return the number of active threads
	 */
	@Override
	public int getNumberOfActiveThreads() { return runner.getActiveThreads(); }

	/**
	 * @return
	 */
	public boolean hasScheduledSimulations() {
		return runner.hasSimulations();
	}

	/**
	 * Last simulation created.
	 *
	 * @return the simulation agent
	 */
	public ISimulationAgent getCurrentSimulation() { return currentSimulation; }

	/**
	 * Sets the current simulation.
	 *
	 * @param current
	 *            the new current simulation
	 */
	public void setCurrentSimulation(final ISimulationAgent current) {
		currentSimulation = current;
		GAMA.changeCurrentTopLevelAgent(current == null ? getHost() : current, false);
	}

}