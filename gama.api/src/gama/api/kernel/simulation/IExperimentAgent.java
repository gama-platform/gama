/*******************************************************************************************************
 *
 * IExperimentAgent.java, in gama.api, is part of the source code of the GAMA modeling and simulation platform
 * (v.2025-03).
 *
 * (c) 2007-2026 UMI 209 UMMISCO IRD/SU & Partners (IRIT, MIAT, ESPACE-DEV, CTU)
 *
 * Visit https://github.com/gama-platform/gama for license information and contacts.
 *
 ********************************************************************************************************/
package gama.api.kernel.simulation;

import java.util.Collection;
import java.util.List;
import java.util.Map;

import gama.annotations.doc;
import gama.annotations.example;
import gama.annotations.getter;
import gama.annotations.setter;
import gama.annotations.variable;
import gama.annotations.vars;
import gama.annotations.constants.IKeyword;
import gama.annotations.support.ITypeProvider;
import gama.api.GAMA;
import gama.api.gaml.expressions.IExpression;
import gama.api.gaml.symbols.IParameter;
import gama.api.gaml.types.IType;
import gama.api.kernel.agent.IAgent;
import gama.api.kernel.agent.IPopulation;
import gama.api.kernel.agent.IPopulationFactory;
import gama.api.kernel.species.IExperimentSpecies;
import gama.api.runtime.scope.IScope;
import gama.api.types.list.IList;
import gama.api.types.map.IMap;
import gama.api.ui.IExperimentDisplayable;
import gama.api.ui.IOutputManager;
import gama.api.utils.random.IRandom;
import gama.api.utils.tests.TestExperimentSummary;
import gama.api.utils.tests.WithTestSummary;

/**
 * The Interface IExperimentAgent.
 */
@vars ({ @variable (
		name = IKeyword.SIMULATIONS,
		type = IType.LIST,
		of = ITypeProvider.MODEL_TYPE,
		doc = @doc (
				value = "Contains the list of currently running simulations")),
		@variable (
				name = IKeyword.SIMULATION,
				type = ITypeProvider.MODEL_TYPE,
				doc = @doc (
						value = "Contains a reference to the current simulation being run by this experiment",
						comment = "will be nil if no simulation have been created. In case several simulations are launched, contains a reference to the latest one")),
		@variable (
				name = IExperimentAgent.MODEL_PATH,
				type = IType.STRING,
				constant = true,
				doc = @doc (
						value = "Contains the absolute path to the folder in which the current model is located",
						comment = "Always terminated with a trailing separator")),
		@variable (
				name = IKeyword.SEED,
				type = IType.FLOAT,
				doc = @doc (
						value = "The seed of the random number generator. Each time it is set, the random number generator is reinitialized. WARNING: Setting it to zero actually means that you let GAMA choose a random seed")),
		@variable (
				name = IKeyword.RNG,
				type = IType.STRING,
				doc = @doc (IRandom.DOC)),
		@variable (
				name = IKeyword.CYCLE,
				type = IType.INT,
				doc = @doc ("Returns the current cycle of the simulation")),
		@variable (
				name = ISimulationAgent.USAGE,
				type = IType.INT,
				doc = @doc ("Returns the number of times the random number generator of the experiment has been drawn")),
		@variable (
				name = IExperimentAgent.MAXIMUM_CYCLE_DURATION,
				type = IType.FLOAT,
				doc = @doc (
						value = "The maximum duration (in seconds) a simulation cycle should last. Default is 1. Units can be used to pass values greater than a second (for instance '10 #sec')",
						comment = "Useful to set the range, from 0 to this value, in which the user can choose a value for the delay")),
		@variable (
				name = IExperimentAgent.MINIMUM_CYCLE_DURATION,
				type = IType.FLOAT,
				doc = @doc (
						value = "The minimum duration (in seconds) a simulation cycle should last. Default is 0. Units can be used to pass values smaller than a second (for instance '10 #msec')",
						comment = "Useful to introduce slow_downs to fast simulations or to synchronize the simulation on some other process")),
		@variable (
				name = IKeyword.PARAMETERS,
				type = IType.MAP,
				doc = @doc ("A parameters set of this experiment agent")),
		@variable (
				name = IExperimentAgent.IS_GUI,
				type = IType.BOOL,
				doc = @doc ("Get whether the experiment is a gui experiment or not")),
		@variable (
				name = "status",
				type = IType.STRING,
				constant = true,
				doc = @doc (
						value = "Read-only execution status of this experiment: 'RUNNING', 'PAUSED' or 'NONE'. Uses the same query as the server simulation_status_request command.",
						comment = "PAUSED is a scheduler state: a cycle already in progress may still finish. NONE means that no controller is available or it is disposing. NOTREADY is a transient notification, not a value returned by this query. A simulation's user hold does not change this status.",
						examples = @example (
								value = "write experiment.status;",
								isExecutable = false),
						see = { "is_paused", "pause", "play", "is_on_user_hold" })),
		@variable (
				name = "is_paused",
				type = IType.BOOL,
				constant = true,
				doc = @doc (
						value = "Read-only experiment scheduler pause state, equivalent to status = 'PAUSED'. Change it with pause or play, not assignment.",
						comment = "Does not include a simulation's user hold. A cycle already executing may still finish. Returns false when no active controller exists (status = 'NONE').",
						examples = @example (
								value = "if experiment.is_paused { ask experiment { do play(); } }",
								isExecutable = false),
						see = { "status", "pause", "play", "is_on_user_hold" })),
		@variable (
				name = "is_synchronized",
				type = IType.BOOL,
				constant = true,
				doc = @doc (
						value = "Whether simulation execution waits for display rendering. Changed with synchronize and desynchronize.",
						comment = "This is the platform-wide synchronization flag, shared by all experiments, not a per-experiment setting. It does not synchronize agents, simulations or remote clients.",
						examples = @example (
								value = "write experiment.is_synchronized;",
								isExecutable = false),
						see = { "synchronize", "desynchronize" })),
		@variable (
				name = IExperimentAgent.PROJECT_PATH,
				type = IType.STRING,
				constant = true,
				doc = @doc (
						value = "Contains the absolute path to the project in which the current model is located",
						comment = "Always terminated with a trailing separator")) })
public interface IExperimentAgent extends ITopLevelAgent {

	/** The Constant MODEL_PATH. */
	String MODEL_PATH = "model_path";

	/** The Constant PROJECT_PATH. */
	String PROJECT_PATH = "project_path";

	/** The Constant MINIMUM_CYCLE_DURATION. */
	String MINIMUM_CYCLE_DURATION = "minimum_cycle_duration";

	/** The Constant MAXIMUM_CYCLE_DURATION. */
	String MAXIMUM_CYCLE_DURATION = "maximum_cycle_duration";

	/** The Constant IS_GUI. */
	String IS_GUI = "is_gui";

	@getter ("status")
	default String getStatus() { return GAMA.getExperimentState(getSpecies()).name(); }

	@getter ("is_paused")
	default Boolean getPaused() {
		return GAMA.getExperimentState(getSpecies()) == IExperimentStateListener.State.PAUSED;
	}

	@getter ("is_synchronized")
	default Boolean getSynchronized() { return GAMA.isSynchronized(); }

	/** Requests a pause of this experiment's controller. */
	Object pause(IScope scope);

	/** Requests continuous execution of this experiment's controller. */
	Object play(IScope scope);

	/**
	 * The Interface Batch.
	 */

	interface Batch extends IExperimentAgent {

		/**
		 * @return
		 */
		List<IParameter.Batch> getParametersToExplore();

		/**
		 * @return
		 */
		Double[] getSeeds();

	}

	/**
	 * The Interface Test.
	 */
	interface Test extends IExperimentAgent, WithTestSummary<TestExperimentSummary> {

		/**
		 *
		 */
		void displayTestResults();

	}

	/**
	 * Gets the species.
	 *
	 * @return the species
	 */
	@Override
	IExperimentSpecies getSpecies();

	/**
	 * Gets the working path.
	 *
	 * @return the working path
	 */
	@getter (
			value = MODEL_PATH,
			initializer = true)
	String getWorkingPath();

	/**
	 * Sets the working path.
	 *
	 * @param p
	 *            the new working path
	 */
	@setter (MODEL_PATH)
	void setWorkingPath(final String p);

	/**
	 * Gets the working paths.
	 *
	 * @return the working paths
	 */
	List<String> getWorkingPaths();

	/**
	 * Returns the per-experiment cache that memoizes absolute file-path resolutions which do not depend on the file
	 * actually existing (see {@link gama.api.utils.files.FileUtils#constructAbsoluteFilePath}). The working paths of an
	 * experiment do not change during its life, so such resolutions are stable and can be shared by all the simulations
	 * it runs. The returned map is thread-safe and never null.
	 *
	 * @return the cache mapping a requested path to its resolved absolute path
	 */
	Map<String, String> getResolvedFilePathCache();

	/**
	 * Gets the parameters.
	 *
	 * @param scope
	 *            the scope
	 * @return the parameters
	 */
	@getter (IKeyword.PARAMETERS)
	@doc ("returns the map of parameters defined in this experiment")
	IMap<String, Object> getParameters(final IScope scope);

	/**
	 * Gets the minimum duration.
	 *
	 * @return the minimum duration
	 */
	@getter (
			value = MINIMUM_CYCLE_DURATION,
			initializer = true)
	Double getMinimumDuration();

	/** Returns the minimum cycle duration in milliseconds as an unboxed primitive double. */
	default double getMinimumDurationInMillis() {
		final Double d = getMinimumDuration();
		return d == null ? 0d : d * 1000d;
	}

	/**
	 * Sets the minimum duration.
	 *
	 * @param d
	 *            the new minimum duration
	 */
	@setter (MINIMUM_CYCLE_DURATION)
	void setMinimumDuration(Double d);

	/**
	 * Close simulations.
	 */
	void closeSimulations(boolean andLeaveExperimentPerspective);

	/**
	 * Close simulation.
	 *
	 * @param simulationAgent
	 *            the simulation agent
	 */
	void closeSimulation(ISimulationAgent simulationAgent);

	/**
	 * Gets the simulation population.
	 *
	 * @return the simulation population
	 */
	IPopulation.Simulation getSimulationPopulation();

	/**
	 * Returns whether cancellation has been requested for this experiment.
	 */
	default boolean isCancellationRequested() { return false; }

	/**
	 * Requests cooperative cancellation of this experiment.
	 */
	default void requestCancellation() {}

	/**
	 * Can step back.
	 *
	 * @return true, if successful
	 */
	boolean canStepBack();

	/**
	 * Checks if is headless.
	 *
	 * @return true, if is headless
	 */
	boolean isHeadless();

	/**
	 * Checks if is gui.
	 *
	 * @return true, if is gui
	 */
	@getter (
			value = IS_GUI)
	boolean isGUI();

	/**
	 * Returns the population factory of this type of experiment -- default is a DefaultPopulationFactory
	 *
	 * @return the population factory
	 */
	IPopulationFactory getPopulationFactory();

	/**
	 * Sets the maximum duration.
	 *
	 * @param d
	 *            the new maximum duration
	 */
	@setter (MAXIMUM_CYCLE_DURATION)
	void setMaximumDuration(Double d);

	/**
	 * Gets the maximum duration.
	 *
	 * @return the maximum duration
	 */
	@getter (
			value = MAXIMUM_CYCLE_DURATION,
			initializer = true)
	Double getMaximumDuration();

	/**
	 * Checks if is record.
	 *
	 * @author Alexis Drogoul (alexis.drogoul@ird.fr)
	 * @return true, if is record
	 * @date 9 août 2023
	 */
	default boolean isRecord() { return getSpecies().isMemorize(); }

	/**
	 * Sets the current simulation.
	 *
	 * @author Alexis Drogoul (alexis.drogoul@ird.fr)
	 * @param simulationAgent
	 *            the new current simulation
	 * @date 11 août 2023
	 */
	void setCurrentSimulation(final ISimulationAgent simulationAgent);

	/**
	 * Checks for parameters or user commands.
	 *
	 * @author Alexis Drogoul (alexis.drogoul@ird.fr)
	 * @return true, if successful
	 * @date 14 août 2023
	 */
	default boolean hasParametersOrUserCommands() {
		return getSpecies().hasParametersOrUserCommands();
	}

	/**
	 * Gets the displayables.
	 *
	 * @author Alexis Drogoul (alexis.drogoul@ird.fr)
	 * @return the displayables
	 * @date 14 août 2023
	 */
	default List<IExperimentDisplayable> getDisplayables() { return getSpecies().getDisplayables(); }

	/**
	 * Gets the user commands.
	 *
	 * @return the user commands
	 */
	default Collection<? extends IExperimentDisplayable> getUserCommands() { return getSpecies().getUserCommands(); }

	/**
	 * Gets the stop condition.
	 *
	 * @author Alexis Drogoul (alexis.drogoul@ird.fr)
	 * @return the stop condition
	 * @date 15 oct. 2023
	 */
	IExpression getStopCondition();

	/**
	 * @param scope
	 */
	boolean backward(IScope scope);

	/**
	 * @param parametersSet
	 * @param b
	 * @return
	 */
	ISimulationAgent createSimulation(IMap<String, Object> parametersSet, boolean b);

	/**
	 * @return
	 */
	@getter (PROJECT_PATH)
	String getProjectPath();

	/**
	 * Gets the cycle.
	 *
	 * @param scope
	 *            the scope
	 * @return the cycle
	 */
	@getter (IKeyword.CYCLE)
	Integer getCycle(final IScope scope);

	/**
	 * Gets the seed.
	 *
	 * @return the seed
	 */
	@getter (
			value = IKeyword.SEED,
			initializer = true)
	Double getSeed();

	/**
	 * Sets the seed.
	 *
	 * @param s
	 *            the new seed
	 */
	@setter (IKeyword.SEED)
	void setSeed(final Double s);

	/**
	 * @param d
	 */
	void setMinimumDurationExternal(Double d);

	/**
	 * Gets the usage.
	 *
	 * @return the usage
	 */
	@getter (
			value = ISimulationAgent.USAGE,
			initializer = false)
	Integer getUsage();

	/**
	 * Sets the usage.
	 *
	 * @param s
	 *            the new usage
	 */
	@setter (ISimulationAgent.USAGE)
	void setUsage(final Integer s);

	/**
	 * Gets the rng.
	 *
	 * @return the rng
	 */
	@getter (
			value = IKeyword.RNG,
			initializer = true)
	String getRng();

	/**
	 * Sets the rng.
	 *
	 * @param newRng
	 *            the new rng
	 */
	@setter (IKeyword.RNG)
	void setRng(final String newRng);

	/**
	 * Gets the simulations.
	 *
	 * @return the simulations
	 */
	@getter (IKeyword.SIMULATIONS)
	IList<? extends IAgent> getSimulations();

	/**
	 * Sets the simulations.
	 *
	 * @param simulations
	 *            the new simulations
	 */
	@setter (IKeyword.SIMULATIONS)
	default void setSimulations(final IList<IAgent> simulations) {
		// Forbidden
	}

	/**
	 * Gets the simulation.
	 *
	 * @return the simulation
	 */
	@Override
	@getter (IKeyword.SIMULATION)
	ISimulationAgent getSimulation();

	/**
	 * Sets the simulation.
	 *
	 * @param sim
	 *            the new simulation
	 */
	@setter (IKeyword.SIMULATION)
	void setSimulation(final ISimulationAgent sim);

	/**
	 * Update displays.
	 *
	 * @param scope
	 *            the scope
	 * @return the object
	 */
	Object updateDisplays(final IScope scope);

	/**
	 * Update parameters.
	 *
	 * @param scope
	 *            the scope
	 * @return the object
	 */
	Object updateParameters(final IScope scope);

	/**
	 * Compact memory.
	 *
	 * @param scope
	 *            the scope
	 * @return the object
	 */

	Object compactMemory(final IScope scope);

	/**
	 * @return
	 */
	IMap<String, Object> getParameterValues();

	/**
	 * @return
	 */
	Iterable<? extends IParameter.Batch> getDefaultParameters();

	/**
	 * @return
	 */
	Iterable<IOutputManager> getAllSimulationOutputs();

	/**
	 * @return
	 */
	boolean isScheduled();

	/**
	 * @param scope
	 */
	default void _init_(final IScope scope) {}

}
