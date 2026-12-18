/*******************************************************************************************************
 *
 * BatchAgent.java, in gama.core, is part of the source code of the GAMA modeling and simulation platform (v.2025-03).
 *
 * (c) 2007-2026 UMI 209 UMMISCO IRD/SU & Partners (IRIT, MIAT, ESPACE-DEV, CTU)
 *
 * Visit https://github.com/gama-platform/gama for license information and contacts.
 *
 ********************************************************************************************************/
package gama.extension.batch;

import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.Iterator;
import java.util.List;
import java.util.Map;
import java.util.concurrent.BlockingQueue;
import java.util.concurrent.LinkedBlockingQueue;
import java.util.concurrent.TimeUnit;
import java.util.function.BooleanSupplier;
import java.util.function.Consumer;
import java.util.function.IntSupplier;
import java.util.function.Predicate;
import java.util.function.Supplier;
import java.util.stream.DoubleStream;

import gama.annotations.doc;
import gama.annotations.experiment;
import gama.annotations.constants.IKeyword;
import gama.api.GAMA;
import gama.api.exceptions.GamaRuntimeException;
import gama.api.gaml.expressions.IExpression;
import gama.api.gaml.symbols.IParameter;
import gama.api.gaml.symbols.IVariable;
import gama.api.gaml.types.Cast;
import gama.api.gaml.types.IType;
import gama.api.gaml.types.Types;
import gama.api.kernel.agent.IAgent;
import gama.api.kernel.agent.IPopulation;
import gama.api.kernel.simulation.IExperimentAgent;
import gama.api.kernel.simulation.IExperimentStateListener;
import gama.api.kernel.simulation.IExploration;
import gama.api.kernel.simulation.ISimulationAgent;
import gama.api.kernel.species.IExperimentSpecies;
import gama.api.runtime.GamaExecutorService;
import gama.api.runtime.scope.IExecutionResult;
import gama.api.runtime.scope.IScope;
import gama.api.types.list.GamaListFactory;
import gama.api.types.map.GamaMapFactory;
import gama.api.types.map.IMap;
import gama.api.ui.IStatusMessage;
import gama.core.experiment.ExperimentAgent;
import gama.core.experiment.parameters.ExperimentParameter;
import gama.core.experiment.parameters.ParameterAdapter;
import gama.core.experiment.parameters.ParametersSet;
import gama.core.simulation.SimulationPopulation;
import gama.extension.batch.exploration.AExplorationAlgorithm;
import gama.extension.batch.exploration.Exploration;
import gama.extension.batch.optimization.AOptimizationAlgorithm;

/**
 * Written by drogoul Modified on 28 mai 2011
 *
 * @todo Description
 *
 */
@experiment (IKeyword.BATCH)
@doc ("Experiments supporting the execution of several simulations in order to explore parameters or reach a specific state. They can be used in GUI or headless mode")

@SuppressWarnings ({ "unchecked", "rawtypes" })
public class BatchAgent extends ExperimentAgent implements IExperimentAgent.Batch {

	/**
	 * Name of the different types of batch experiment : exploration, analysis and calibration See wiki
	 * https://gama-platform.org/wiki/ExplorationMethods for more information
	 */
	public final static String BATCH_EXPERIMENT = "Batch experiment";

	/** The Constant EXPLORATION_EXPERIMENT. */
	public final static String EXPLORATION_EXPERIMENT = "Exploration experiment";

	/** The Constant CALIBRATION_EXPERIMENT. */
	public final static String CALIBRATION_EXPERIMENT = "Calibration experiment";

	/** The run number. */
	private int runNumber;

	/** The number of simulations that have finished since the beginning of the batch. */
	private volatile int finishedSimulations;

	/** The current solution. */
	ParametersSet currentSolution;

	/** The last solution. */
	ParametersSet lastSolution;

	/** The last fitness. */
	Double lastFitness;

	/** The seeds. */
	private Double[] seeds;

	/** The fitness values. */
	final List<Double> fitnessValues = new ArrayList<>();

	/** The tracked values. */
	// GENERIC OUTPUTS
	final Map<String, Object> trackedValues = new HashMap<>();

	/** Keep simulations between ''runs'' */
	private boolean simDispose;

	/** Lazily resolved exploration algorithm (defaulting to Exploration when absent). */
	private IExploration explorationAlgorithm;

	/** Grouping strategy, resolved on first use and kept for the batch run. */
	private Boolean groupParameterSets;

	/**
	 * Returns the batch's grouping strategy. It is evaluated once, when evaluation starts.
	 *
	 * @param experiment the active experiment
	 * @return whether the batch groups simulations from different parameter sets
	 */
	public static boolean shouldGroupParameterSets(final IExperimentAgent experiment) {
		if (!(experiment instanceof BatchAgent batch)) return false;
		if (batch.groupParameterSets == null) {
			final IExpression<?> grouping = batch.getSpecies().getFacet(GamaExecutorService.GROUP_PARAMETER_SETS);
			batch.groupParameterSets = grouping == null || Cast.asBool(batch.getScope(), grouping.value(batch.getScope()));
		}
		return batch.groupParameterSets;
	}

	/**
	 * Instantiates a new batch agent.
	 *
	 * @param p
	 *            the p
	 * @param index
	 *            the index
	 * @throws GamaRuntimeException
	 *             the gama runtime exception
	 */
	public BatchAgent(final IPopulation p, final int index) throws GamaRuntimeException {
		super(p, index);
		final IScope scope = getSpecies().getExperimentScope();
		final IExpression<?> expr = getSpecies().getFacet(IKeyword.REPEAT);
		int innerLoopRepeat = 1;
		if (expr != null && expr.isConst()) { innerLoopRepeat = Cast.asInt(scope, expr.value(scope)); }
		setSeeds(new Double[innerLoopRepeat]);
		setKeepSimulations(getSpecies().keepsSimulations());
	}

	@Override
	public IExecutionResult schedule(final IScope scope) {
		
		IExecutionResult res = super.schedule(scope);
		// Necessary to run it here, as if the seed has been fixed in the
		// experiment, it is now defined and initialized
		if (getSpecies().keepsSeed()) {
			for (int i = 0; i < seeds.length; i++) {
				getSeeds()[i] = getScope().getRandom().between(0d, Long.MAX_VALUE);
			}
		}
		return res;

	}

	/**
	 * Inits the.
	 *
	 * @param scope
	 *            the scope
	 * @return the object
	 */
	@Override
	public void _init_(final IScope scope) {
		getExplorationAlgorithm().initializeFor(scope, this);
		// Fix for issue #2088
		// We call super _init_ here, but the result of automaticallyCreateFirstSimulation() will prevent from creating
		// a first simulation (which we dont want as it should be the task of the exploration algorithm)
		super._init_(scope);
	}

	/**
	 * Returns the exploration algorithm configured on the species, or the default exploration when none is defined.
	 */
	private IExploration getExplorationAlgorithm() {
		if (explorationAlgorithm == null) {
			explorationAlgorithm = getSpecies().getExplorationAlgorithm();
			if (explorationAlgorithm == null) { explorationAlgorithm = new Exploration(null); }
		}
		return explorationAlgorithm;
	}

	/**
	 * Automatically create first simulation.
	 *
	 * @return true, if successful
	 */
	@Override
	protected boolean automaticallyCreateFirstSimulation() {
		return false;
	}

	/**
	 * Reset.
	 */
	@SuppressWarnings ("null")
	@Override
	public void reset() {
		// We first save the results of the various simulations
		final SimulationPopulation pop = getSimulationPopulation();
		final boolean hasSimulations = pop != null && !pop.isEmpty();
		try {
			if (hasSimulations) {
				// TODO : verify why the flag simDispose is not used here (instead of a plain true).
				for (final IAgent sim : pop.toArray()) { manageOutputAndCloseSimulation(sim, null, true, true); }
				pop.clear();
			}

		} catch (final GamaRuntimeException e) {
			e.addContext("in saving the results of the batch");
			GAMA.reportError(getScope(), e, true);
		}
		// We save the clock value first (to address Issue #1592)
		final int cycle = ownClock.getCycle();
		final long totalDuration = ownClock.getTotalDuration();
		final long lastDuration = ownClock.getDuration();

		super.reset();
		ownClock.setCycle(cycle);
		ownClock.setTotalDuration(totalDuration);
		ownClock.setLastDuration(lastDuration);
	}

	// -------------------------------------------------------------------- //
	// BATCH OUTPUT MANAGEMENT //
	// -------------------------------------------------------------------- //

	/**
	 * Retrieve output of interest from a batch simulation. Can be the specified fitness or any variables of interest.
	 *
	 * @param sim
	 * @param sol
	 * @param memorize
	 * @return
	 */
	private IMap<String, Object> manageOutputAndCloseSimulation(final IAgent sim, final ParametersSet sol,
			final boolean memorize, final boolean dispose) {
		// One simulation = one thread: the results are collected (and the simulation disposed) in its own thread
		if (sim instanceof ISimulationAgent s)
			return s.computeInOwnThread(() -> doManageOutputAndCloseSimulation(s, sol, memorize, dispose));
		return doManageOutputAndCloseSimulation(sim, sol, memorize, dispose);
	}

	/**
	 * Retrieves the outputs of interest of a simulation (in the current thread) and disposes of it if required.
	 *
	 * @see #manageOutputAndCloseSimulation(IAgent, ParametersSet, boolean, boolean)
	 */
	private IMap<String, Object> doManageOutputAndCloseSimulation(final IAgent sim, final ParametersSet sol,
			final boolean memorize, final boolean dispose) {
		IMap<String, Object> out = GamaMapFactory.create();
		if (getExplorationAlgorithm().isFitnessBased()) {
			final IExpression<?> fitness =
					((AOptimizationAlgorithm) getExplorationAlgorithm()).getFitnessExpression();
			double lastFitnessValue = 0;
			if (fitness != null) {
				lastFitnessValue = Cast.asFloat(sim.getScope(), fitness.value(sim.getScope()));
				if (memorize) { fitnessValues.add(lastFitnessValue); }
			}
			out.put(IKeyword.FITNESS, lastFitnessValue);
			// final FileOutput output = getSpecies().getLog();
			// if (output != null) { getSpecies().getLog().doRefreshWriteAndClose(sol, out); }
		} else {
			AExplorationAlgorithm exp = (AExplorationAlgorithm) getExplorationAlgorithm();
			if (exp.getOutputs() != null) {
				final List<String> outputVals = exp.getLitteralOutputs();
				for (String s : outputVals) {
					final IScope simScope = sim.getScope();
					Object v = sim.hasAttribute(simScope, s) ? sim.getAttribute(simScope, s) : null;
					trackedValues.put(s, v);
					out.put(s, v);
				}
				// final FileOutput output = getSpecies().getLog();
				// if (output != null) {
				// getSpecies().getLog().doRefreshWriteAndClose(sol, out);
				// if (!"".equals(exp.getReport())) { getSpecies().getLog().doWriteReportAndClose(exp.getReport()); }
				// }
			}
		}

		if (dispose) { sim.primDie(sim.getScope()); }
		return out;
	}

	/**
	 *
	 * Method step()
	 *
	 * @see gama.core.agent.GamlAgent#step(gama.api.runtime.scope.IScope) This method, called once by the front
	 *      controller, actually serves as "launching" the batch process (entirely piloted by the exploration algorithm)
	 */
	@Override
	public boolean step(final IScope scope) {
		// We run the exploration algorithm. The future steps will be called by the exploration algorithm through the
		// launchSimulationsWithSolution() method
		getExplorationAlgorithm().run(scope);
		// Once the algorithm has finished exploring the solutions, the agent is
		// killed.
		scope.getGui().getStatus().informStatus(endStatus(), IStatusMessage.SIMULATION_ICON);
		// Issue #2426: the agent is killed too soon
		getScope().setDisposeStatus();
		// dispose();
		GAMA.updateExperimentState(getSpecies(), IExperimentStateListener.State.FINISHED);
		// If we immediately replace the agent, the parameters view disappears
		// GAMA.changeCurrentTopLevelAgent(GAMA.getPlatformAgent(), false);
		return true;
	}

	/**
	 * End status.
	 *
	 * @return the string
	 */
	protected String endStatus() {
		return "Batch over. " + runNumber + " runs, " + seeds.length + " simulations.";
	}

	/**
	 * Gets the run number.
	 *
	 * @return the run number
	 */
	public int getRunNumber() { return this.runNumber; }

	/**
	 * Creates the simulation.
	 *
	 * @param sim
	 *            the sim
	 * @param simToParameter
	 *            the sim to parameter
	 * @return the simulation agent
	 */
	private ISimulationAgent createSimulation(final Map<String, Object> sim,
			final Map<IAgent, ParametersSet> simToParameter) {
		ParametersSet sol = (ParametersSet) sim.get("parameters");
		setSeed((Double) sim.get("seed"));
		final ISimulationAgent s = createSimulation(sol, true);
		simToParameter.put(s, sol);
		return s;
	}

	/**
	 * Run simulations and return results.
	 *
	 * @param sets
	 *            the sets
	 * @return the i map
	 */
	public IMap<ParametersSet, Map<String, List<Object>>>
			runSimulationsAndReturnResults(final List<ParametersSet> sets) {
		IMap<ParametersSet, Map<String, List<Object>>> res;
		if (shouldGroupParameterSets(this)) {
			res = launchSimulationsInParallelWithParametersSets(sets);
		} else {
			res = GamaMapFactory.create();
			for (ParametersSet sol : sets) { res.put(sol, launchSimulationsWithSingleParametersSet(sol)); }
		}
		return res;
	}

	/**
	 * Launch simulations with solution.
	 *
	 * @param sols
	 *            the sols
	 * @return the map
	 * @throws GamaRuntimeException
	 *             the gama runtime exception
	 */
	private IMap<ParametersSet, Map<String, List<Object>>>
			launchSimulationsInParallelWithParametersSets(final List<ParametersSet> sols) throws GamaRuntimeException {
		// We first reset the currentSolution and the fitness values
		final SimulationPopulation pop = getSimulationPopulation();

		/*
		 * Results gives for each "parameter set" (a point in the parameter space) a mapping between the key outputs of
		 * interest (as stated in facet 'outputs' or fitness if calibration process) and any results per repetition
		 */
		IMap<ParametersSet, Map<String, List<Object>>> res = GamaMapFactory.create();
		if (pop == null) return res;

		final List<Map<String, Object>> sims = new ArrayList<>();

		int numberOfCores = pop.getMaxNumberOfConcurrentSimulations();
		if (numberOfCores == 0) { numberOfCores = 1; }

		// The values present in the solution are passed to the parameters of
		// the experiment
		// @Patrick What this set was for ?
		// LinkedHashSet<ParametersSet> sols_u = new LinkedHashSet<>(sols);
		for (ParametersSet sol : sols) {
			for (int i = 0; i < getSeeds().length; i++) {
				Map<String, Object> sim = new HashMap<>();
				sim.put("parameters", sol);
				sim.put("seed", getSeeds()[i]);
				sims.add(sim);
			}
		}

		final Map<IAgent, ParametersSet> simToParameter = GamaMapFactory.create();
		runSimulations(pop, numberOfCores, () -> {
			if (sims.isEmpty()) return null;
			return createSimulation(sims.remove(0), simToParameter);
		}, sims::size, agent -> {
			final ParametersSet ps = simToParameter.get(agent);
			currentSolution = new ParametersSet(ps);
			final IMap<String, Object> localRes = manageOutputAndCloseSimulation(agent, ps, false, simDispose);
			if (!res.containsKey(ps)) { res.put(ps, GamaMapFactory.create()); }
			localRes.forEach((output, obj) -> {
				if (!res.get(ps).containsKey(output)) { res.get(ps).put(output, GamaListFactory.create()); }
				res.get(ps).get(output).add(obj);
			});
		});

		// When the simulations are finished, we give a chance to the outputs of
		// the experiment and the experiment
		// agent itself to "step" once, effectively emulating what the front
		// scheduler should do. The simulations are
		// still "alive" at this stage (even if they are not scheduled anymore),
		// which allows to retrieve information from them
		super.step(getScope());

		// If the agent is dead, we return immediately
		if (dead) return res;
		// We reset the experiment agent to erase traces of the current
		// simulations if any
		this.reset();

		if (getExplorationAlgorithm().isFitnessBased()) {
			// We then return the combination (average, min or max) of the different
			// fitness values computed by the
			// different simulation.
			AOptimizationAlgorithm oAlgo = (AOptimizationAlgorithm) getExplorationAlgorithm();
			final short fitnessCombination = oAlgo.getCombination();

			res.forEach((p, map) -> {
				lastSolution = p;
				try (DoubleStream fit =
						map.get(IKeyword.FITNESS).stream().mapToDouble(o -> Double.parseDouble(o.toString()))) {
					lastFitness = fitnessCombination == AOptimizationAlgorithm.C_MAX ? fit.max().getAsDouble()
							: fitnessCombination == AOptimizationAlgorithm.C_MIN ? fit.min().getAsDouble()
							: fit.average().getAsDouble();
				}
				map.put(IKeyword.FITNESS, Collections.singletonList(lastFitness));
				// we update the best solution found so far
				oAlgo.updateBestFitness(lastSolution, lastFitness);
			});
		}

		// At last, we update the parameters (last fitness and best fitness)
		getScope().getGui().updateParameters(false);
		return res;

	}

	/**
	 * Applies explorable parameters from the given solution set.
	 *
	 * @param sol the parameter set
	 */
	private void applySolutionParameters(final ParametersSet sol) {
		if (sol == null) return;
		for (final Map.Entry<String, Object> entry : sol.entrySet()) {
			final IParameter p = getSpecies().getExplorableParameters().get(entry.getKey());
			if (p != null) { p.setValue(getScope(), entry.getValue()); }
		}
	}

	/**
	 * Process a finished simulation in single parameter set mode.
	 *
	 * @param sim the simulation agent
	 * @param outputs the accumulated outputs map
	 */
	private void processFinishedSimulation(final ISimulationAgent sim, final Map<String, List<Object>> outputs) {
		getSimulationPopulation().unscheduleSimulation(sim);
		Map<String, Object> out = manageOutputAndCloseSimulation(sim, currentSolution, true, simDispose);
		out.forEach((out_vars, obj) -> outputs.computeIfAbsent(out_vars, k -> GamaListFactory.create()).add(obj));
	}

	/**
	 * Evaluates fitness when the exploration algorithm is fitness-based.
	 *
	 * @param outputs the outputs map
	 */
	private void evaluateFitnessIfNecessary(final Map<String, List<Object>> outputs) {
		if (!getExplorationAlgorithm().isFitnessBased()) return;
		AOptimizationAlgorithm oAlgo = (AOptimizationAlgorithm) getExplorationAlgorithm();
		final short fitnessCombination = oAlgo.getCombination();
		lastSolution = currentSolution;
		lastFitness = fitnessCombination == AOptimizationAlgorithm.C_MAX ? Collections.max(fitnessValues)
				: fitnessCombination == AOptimizationAlgorithm.C_MIN ? Collections.min(fitnessValues)
				: fitnessValues.stream().mapToDouble(d -> d).average().orElse(Double.NaN);
		outputs.put(IKeyword.FITNESS, GamaListFactory.createWithoutCasting(Types.FLOAT, lastFitness));
		oAlgo.updateBestFitness(lastSolution, lastFitness);
	}

	/**
	 * Launch simulations with solution.
	 *
	 * @param sol
	 *            the sol
	 * @return the double
	 * @throws GamaRuntimeException
	 *             the gama runtime exception
	 */
	public Map<String, List<Object>> launchSimulationsWithSingleParametersSet(final ParametersSet sol)
			throws GamaRuntimeException {
		final SimulationPopulation pop = getSimulationPopulation();
		Map<String, List<Object>> outputs = GamaMapFactory.create();

		if (pop == null) return outputs;

		currentSolution = new ParametersSet(sol);
		fitnessValues.clear();
		applySolutionParameters(sol);

		getScope().getGui().updateParameters(false);

		int numberOfCores = pop.getMaxNumberOfConcurrentSimulations();
		if (numberOfCores == 0) { numberOfCores = 1; }
		final int[] repeatIndex = { 0 };
		runSimulations(pop, numberOfCores, () -> {
			if (repeatIndex[0] >= getSeeds().length) return null;
			setSeed(getSeeds()[repeatIndex[0]++]);
			return createSimulation(currentSolution, true);
		}, () -> getSeeds().length - repeatIndex[0], sim -> processFinishedSimulation(sim, outputs));

		super.step(getScope());
		if (dead) return outputs;
		this.reset();

		evaluateFitnessIfNecessary(outputs);
		getScope().getGui().updateParameters(false);

		return outputs;
	}

	/**
	 * Runs simulations, at most {@code concurrency} at a time. Each simulation runs on its own thread, without waiting
	 * for the others, until its own stop condition is met; it is then collected and replaced by a new one.
	 *
	 * @param pop
	 *            the simulation population
	 * @param concurrency
	 *            the maximum number of simulations running at the same time
	 * @param factory
	 *            creates (and schedules) the next simulation to run, or returns null when there are none left
	 * @param remaining
	 *            gives the number of simulations that are still to be created
	 * @param collector
	 *            called, from the experiment thread, for each finished simulation
	 */
	private void runSimulations(final SimulationPopulation pop, final int concurrency,
			final Supplier<ISimulationAgent> factory, final IntSupplier remaining,
			final Consumer<ISimulationAgent> collector) {
		final BlockingQueue<ISimulationAgent> finished = new LinkedBlockingQueue<>();
		final Predicate<ISimulationAgent> isOver = sim -> dead || sim.dead()
				|| Cast.asBool(sim.getScope(), sim.getScope().evaluate(stopCondition, sim).getValue());
		final BooleanSupplier isPaused = () -> getSpecies().getController().isPaused();
		int running = 0;
		try {
			while (!dead) {
				ISimulationAgent sim;
				while (running < concurrency && (sim = factory.get()) != null) {
					runNumber++;
					pop.runAutonomously(sim, isOver, isPaused, finished::add);
					running++;
				}
				if (running == 0) { break; }
				informStatus(running, remaining.getAsInt(), concurrency);
				sim = finished.poll(100, TimeUnit.MILLISECONDS);
				if (sim == null) { continue; }
				running--;
				pop.unscheduleSimulation(sim);
				finishedSimulations++;
				collector.accept(sim);
			}
		} catch (final InterruptedException e) {
			Thread.currentThread().interrupt();
		} finally {
			// Whatever the reason we leave (end, death, interruption), no simulation thread should remain
			for (final ISimulationAgent sim : new ArrayList<>(pop.getRunningSimulations())) {
				pop.unscheduleSimulation(sim);
			}
		}
	}

	/**
	 * Inform status.
	 *
	 * @param running
	 *            the number of currently running simulations
	 * @param waiting
	 *            the number of simulations not yet started
	 * @param concurrency
	 *            the maximum number of concurrent simulations
	 */
	private void informStatus(final int running, final int waiting, final int concurrency) {
		getScope().getGui().getStatus()
				.setStatus(finishedSimulations + " simulations finished | " + running + " running | " + waiting
						+ " waiting (using " + concurrency + " threads)", IStatusMessage.SIMULATION_ICON, null);
		getScope().getGui().getStatus().updateExperimentStatus();
	}

	/**
	 * Gets the parameters to explore.
	 *
	 * @return the parameters to explore
	 */
	@Override
	public List<IParameter.Batch> getParametersToExplore() {
		return new ArrayList<>(getSpecies().getExplorableParameters().values());
	}

	/**
	 * Gets the default parameters.
	 *
	 * @return the default parameters
	 */
	@Override
	public Iterable<? extends IParameter.Batch> getDefaultParameters() {
		final List<IParameter.Batch> params = (List<IParameter.Batch>) super.getDefaultParameters();
		for (final IVariable v : getModel().getVars()) {
			if (v.isParameter() && !getSpecies().getExplorableParameters().containsKey(v.getName())) {
				final ExperimentParameter p = new ExperimentParameter(getScope(), v);
				if (p.canBeExplored()) {
					p.setEditable(false);
					p.setCategory(IExperimentSpecies.EXPLORABLE_CATEGORY_NAME);
					params.add(p);
				}
			}
		}

		addSpecificParameters(params);
		return params;
	}

	/**
	 * Adds the specific parameters.
	 *
	 * @param params
	 *            the params
	 */
	public void addSpecificParameters(final List<IParameter.Batch> params) {
		params.add(new ParameterAdapter("Stop condition", BATCH_EXPERIMENT, IType.STRING) {

			@Override
			public Object value() {
				return stopCondition != null ? stopCondition.serializeToGaml(false) : "none";
			}

		});

		getExplorationAlgorithm().addParametersTo(params, this);
	}

	/**
	 * Gets the seeds.
	 *
	 * @return the seeds
	 */
	@Override
	public Double[] getSeeds() { return seeds; }

	/**
	 * Sets the seeds.
	 *
	 * @param seeds
	 *            the new seeds
	 */
	public void setSeeds(final Double[] seeds) { this.seeds = seeds; }

	/**
	 *
	 * Returns the last explored points explored in the parameter set
	 *
	 * @return ParametersSet
	 */
	public ParametersSet getLatestSolution() { return this.lastSolution; }

	/**
	 * Sets the keep simulations.
	 *
	 * @param keepSim
	 *            the new keep simulations
	 */
		/*
		 * Decide or not to keep simulation between Gama Batch runs (a coherent set of parameter set launched as
		 * simulations)
		 */
	public void setKeepSimulations(final boolean keepSim) { this.simDispose = !keepSim; }

	@Override
	public void closeSimulations(final boolean andLeaveExperimentPerspective) {
		// We interrupt the simulation scope directly (as it cannot be
		// interrupted by the global scheduler)
		if (getSimulation() != null) { getSimulation().getScope().setDisposeStatus(); }
		// When reloading, the views (including those of the 'permanent' section) must be closed, otherwise the new
		// experiment opens its own next to the old ones (Issue #199). Not done on a simple reset between runs.
		if (getSpecies().isReloading()) { getScope().getGui().closeSimulationViews(getScope(), false, true); }
	}
	
	@Override
	public boolean isGUI() {
		return false;
	}

}
