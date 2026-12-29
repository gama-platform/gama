/*******************************************************************************************************
 *
 * IPopulation.java, in gama.api, is part of the source code of the GAMA modeling and simulation platform (v.2025-03).
 *
 * (c) 2007-2026 UMI 209 UMMISCO IRD/SU & Partners (IRIT, MIAT, ESPACE-DEV, CTU)
 *
 * Visit https://github.com/gama-platform/gama for license information and contacts.
 *
 ********************************************************************************************************/
package gama.api.kernel.agent;

import java.util.Collection;
import java.util.Collections;
import java.util.List;
import java.util.Map;

import gama.api.exceptions.GamaRuntimeException;
import gama.api.gaml.statements.IStatement;
import gama.api.gaml.symbols.IVariable;
import gama.api.kernel.simulation.IExperimentAgent;
import gama.api.kernel.simulation.ISimulationAgent;
import gama.api.kernel.species.ISpecies;
import gama.api.kernel.topology.IGrid;
import gama.api.runtime.IExecutable;
import gama.api.runtime.IStepable;
import gama.api.runtime.scope.IScope;
import gama.api.types.geometry.IPoint;
import gama.api.types.geometry.IShape;
import gama.api.types.list.IList;
import gama.api.types.misc.IContainer;
import gama.api.types.topology.ITopology;
import gama.api.utils.interfaces.IDisposable;
import gama.api.utils.json.IJson;
import gama.api.utils.json.IJsonObject;

/**
 * The Interface IPopulation.
 *
 * <p>
 * A population is a managed collection of agents belonging to the same species in GAMA. It acts as both a container for
 * agents and a manager for their lifecycle (creation, initialization, scheduling, disposal).
 * </p>
 *
 * <h3>Core Responsibilities</h3>
 * <ul>
 * <li><b>Agent Management:</b> Create, initialize, update, and dispose of agents</li>
 * <li><b>Collection Interface:</b> Provides list-like access to agents with indexing</li>
 * <li><b>Scheduling:</b> Manages agent stepping and update cycles</li>
 * <li><b>Topology:</b> Maintains spatial organization of agents</li>
 * <li><b>Variable Management:</b> Handles species variables and attributes</li>
 * </ul>
 *
 * <h3>Population Types</h3>
 * <p>
 * IPopulation has specialized sub-interfaces for different contexts:
 * </p>
 * <ul>
 * <li><b>Simulation:</b> Population of simulation agents</li>
 * <li><b>Grid:</b> Population of grid cell agents with grid-specific operations</li>
 * <li><b>Experiment:</b> Population of experiment agents</li>
 * </ul>
 *
 * <h3>Usage in GAML</h3>
 *
 * <h4>1. Creating Agents in Population</h4>
 *
 * <pre>
 * <code>
 * species person {
 *     int age;
 *     string name;
 * }
 *
 * global {
 *     init {
 *         // Creates 100 persons in the person population
 *         create person number: 100 {
 *             age <- rnd(80);
 *             name <- "Person" + string(int(self));
 *         }
 *     }
 * }
 * </code>
 * </pre>
 *
 * <h4>2. Accessing Population</h4>
 *
 * <pre>
 * <code>
 * species person {
 *     int age;
 * }
 *
 * global {
 *     reflex analyze {
 *         // Access the entire population
 *         list&lt;person&gt; all_people <- list(person);
 *
 *         // Population size
 *         int population_size <- length(person);
 *
 *         // Query population
 *         list&lt;person&gt; adults <- person where (each.age >= 18);
 *         float avg_age <- mean(person collect each.age);
 *     }
 * }
 * </code>
 * </pre>
 *
 * <h4>3. Population with Topology</h4>
 *
 * <pre>
 * <code>
 * species animal skills: [moving] {
 *     reflex move {
 *         do wander();
 *     }
 * }
 *
 * global {
 *     geometry shape <- square(100);
 *
 *     init {
 *         create animal number: 50 {
 *             location <- any_location_in(world.shape);
 *         }
 *     }
 * }
 * </code>
 * </pre>
 *
 * <h4>4. Grid Population</h4>
 *
 * <pre>
 * <code>
 * grid cell width: 50 height: 50 {
 *     rgb color <- #white;
 *
 *     reflex update {
 *         color <- flip(0.5) ? #black : #white;
 *     }
 * }
 *
 * global {
 *     reflex analyze {
 *         // Access grid population
 *         int black_cells <- cell count (each.color = #black);
 *     }
 * }
 * </code>
 * </pre>
 *
 * <h4>5. Population Events</h4>
 *
 * <pre>
 * <code>
 * species person {
 *     int age;
 *
 *     reflex birthday when: every(365 #cycle) {
 *         age <- age + 1;
 *     }
 *
 *     reflex die when: age > 100 {
 *         do die();  // Removed from population
 *     }
 * }
 * </code>
 * </pre>
 *
 * <h3>Java Usage</h3>
 *
 * <pre>
 * <code>
 * // Get population from species
 * IPopulation&lt;IAgent&gt; population = species.getPopulation(scope);
 *
 * // Create agents programmatically
 * List&lt;Map&lt;String, Object&gt;&gt; initialValues = new ArrayList&lt;&gt;();
 * Map&lt;String, Object&gt; agentVars = new HashMap&lt;&gt;();
 * agentVars.put("age", 25);
 * initialValues.add(agentVars);
 *
 * IList&lt;IAgent&gt; newAgents = population.createAgents(scope, 10, initialValues, false, true);
 *
 * // Iterate over population
 * for (IAgent agent : population) {
 *     agent.setFloat(scope, "energy", 100.0);
 * }
 *
 * // Get agent by index
 * IAgent firstAgent = population.get(scope, 0);
 * </code>
 * </pre>
 *
 * <h3>Lifecycle Management</h3>
 * <p>
 * Populations manage the complete lifecycle of their agents:
 * </p>
 * <ol>
 * <li><b>Creation:</b> Agents are created via createAgents() methods</li>
 * <li><b>Initialization:</b> Variables are created and init actions executed</li>
 * <li><b>Scheduling:</b> Agents are added to the simulation scheduler</li>
 * <li><b>Updates:</b> Variables with 'update' facets are evaluated each step</li>
 * <li><b>Disposal:</b> Agents are properly cleaned up when killed or simulation ends</li>
 * </ol>
 *
 * @param <T>
 *            the type of agents in this population
 * @see IAgent
 * @see ISpecies
 * @see IMacroAgent
 * @see ITopology
 * @author drogoul
 * @since GAMA 1.0
 */
public interface IPopulation<T extends IAgent>
		extends Comparable<IPopulation<T>>, IList<T>, IStepable, IDisposable, IPopulationSet<T> {

	/**
	 * The Interface Simulation.
	 */
	public interface Simulation extends IPopulation<ISimulationAgent> {

		/**
		 * @return
		 */
		int getNumberOfActiveThreads();

		/**
		 * Runs a task in the dedicated thread of one of the simulations of this population and waits for its result.
		 * By default, runs it in the current thread.
		 *
		 * @param <T>
		 *            the type of the result
		 * @param sim
		 *            the simulation
		 * @param task
		 *            the task
		 * @return the result of the task
		 */
		default <T> T runInThreadOf(final ISimulationAgent sim, final java.util.function.Supplier<T> task) {
			return task.get();
		}

		/**
		 * Posts a task to the dedicated thread of one of the simulations of this population, without waiting for it.
		 * By default, does nothing and returns false.
		 *
		 * @param sim
		 *            the simulation
		 * @param task
		 *            the task
		 * @return true if the task has been (or will be) run by the thread of the simulation, false otherwise (in which
		 *         case it is not run)
		 */
		default boolean postInThreadOf(final ISimulationAgent sim, final Runnable task) {
			return false;
		}

		/**
		 * Whether the current thread is the dedicated thread of one of the simulations of this population. By default,
		 * returns false.
		 *
		 * @param sim
		 *            the simulation
		 * @return true if the current thread is the thread of the simulation
		 */
		default boolean isInThreadOf(final ISimulationAgent sim) {
			return false;
		}

	}

	/**
	 * The Interface Grid.
	 */
	public interface Grid extends IPopulation<IAgent> {

		/**
		 * @param matrix
		 */
		void setGrid(IGrid matrix);

		/**
		 * Checks if is grid.
		 *
		 * @return true, if is grid
		 */
		@Override
		default boolean isGrid() { return true; }

		/**
		 * Gets the grid.
		 *
		 * @return the grid
		 */
		IGrid getGrid();

		/**
		 * Returns the Structure-of-Arrays column storage for this grid population, or {@code null} if not active.
		 */
		default gama.api.kernel.topology.IGridColumnStorage getColumnStorage() {
			final IGrid g = getGrid();
			return g == null ? null : g.getColumnStorage();
		}

	}

	/**
	 * The Interface Experiment.
	 */
	public interface Experiment extends IPopulation<IExperimentAgent> {

	}

	/**
	 * The Interface Listener.
	 */
	public interface Listener {

		/**
		 * Notify agent removed.
		 *
		 * @param scope
		 *            the scope
		 * @param pop
		 *            the pop
		 * @param agent
		 *            the agent
		 */
		void notifyAgentRemoved(IScope scope, IPopulation<? extends IAgent> pop, IAgent agent);

		/**
		 * Notify agent added.
		 *
		 * @param scope
		 *            the scope
		 * @param pop
		 *            the pop
		 * @param agent
		 *            the agent
		 */
		void notifyAgentAdded(IScope scope, IPopulation<? extends IAgent> pop, IAgent agent);

		/**
		 * Notify agents added.
		 *
		 * @param scope
		 *            the scope
		 * @param pop
		 *            the pop
		 * @param agents
		 *            the agents
		 */
		void notifyAgentsAdded(IScope scope, IPopulation<? extends IAgent> pop, Collection<? extends IAgent> agents);

		/**
		 * Notify agents removed.
		 *
		 * @param scope
		 *            the scope
		 * @param pop
		 *            the pop
		 * @param agents
		 *            the agents
		 */
		void notifyAgentsRemoved(IScope scope, IPopulation<? extends IAgent> pop, Collection<? extends IAgent> agents);

		/**
		 * Notify population cleared.
		 *
		 * @param scope
		 *            the scope
		 * @param pop
		 *            the pop
		 */
		void notifyPopulationCleared(IScope scope, IPopulation<? extends IAgent> pop);

	}

	/**
	 * Creates the variables for.
	 *
	 * @param scope
	 *            the scope
	 * @param agent
	 *            the agent
	 * @throws GamaRuntimeException
	 *             the gama runtime exception
	 */
	void createVariablesFor(IScope scope, T agent) throws GamaRuntimeException;

	/**
	 * Checks for var.
	 *
	 * @param n
	 *            the n
	 * @return true, if successful
	 */
	boolean hasVar(final String n);

	/**
	 * Creates the one agent.
	 *
	 * @param scope
	 *            the scope
	 * @param initialValues
	 *            the initial values
	 * @return the t
	 * @throws GamaRuntimeException
	 *             the gama runtime exception
	 */
	default T createOneAgent(final IScope scope, final Map<String, Object> initialValues) throws GamaRuntimeException {
		return createAgentAtIndex(scope, size(), initialValues, false, true);
	}

	/**
	 * Gets the population.
	 *
	 * @param scope
	 *            the scope
	 * @return the population
	 */
	@Override
	default IPopulation<? extends IAgent> getPopulation(final IScope scope) {
		return this;
	}

	/**
	 * Create agents as members of this population.
	 *
	 * @param scope
	 * @param number
	 *            The number of agent to create.
	 * @param initialValues
	 *            The initial values of agents' variables.
	 * @param isRestored
	 *            Indicates that the agents are newly created or they are restored (on a capture or release). If agents
	 *            are restored on a capture or release then don't run their "init" reflex again
	 * @param toBeScheduled
	 *            Whether the agent should be immediately scheduled or not
	 * @param sequence
	 *            an optional sequence of code to be run after the agent has been scheduled (and then inited). Can be
	 *            null.
	 *
	 * @return
	 * @throws GamaRuntimeException
	 */
	IList<T> createAgents(IScope scope, int number, List<? extends Map<String, Object>> initialValues,
			boolean isRestored, boolean toBeScheduled, IStatement sequence) throws GamaRuntimeException;

	/**
	 * Creates the agents.
	 *
	 * @param scope
	 *            the scope
	 * @param geometries
	 *            the geometries
	 * @return the i list
	 * @throws GamaRuntimeException
	 *             the gama runtime exception
	 */
	IList<T> createAgents(final IScope scope, final IContainer<?, ? extends IShape> geometries)
			throws GamaRuntimeException;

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
	 * @return the i list
	 * @throws GamaRuntimeException
	 *             the gama runtime exception
	 */
	default IList<T> createAgents(final IScope scope, final int number,
			final List<? extends Map<String, Object>> initialValues, final boolean isRestored,
			final boolean toBeScheduled) throws GamaRuntimeException {
		return this.createAgents(scope, number, initialValues, isRestored, toBeScheduled, null);
	}

	/**
	 * Creates the agent at.
	 *
	 * @param s
	 *            the s
	 * @param index
	 *            the index
	 * @param initialValues
	 *            the initial values
	 * @param isRestored
	 *            the is restored
	 * @param toBeScheduled
	 *            the to be scheduled
	 * @return the t
	 * @throws GamaRuntimeException
	 *             the gama runtime exception
	 */
	T createAgentAtIndex(final IScope s, int index, Map<String, Object> initialValues, boolean isRestored,
			boolean toBeScheduled) throws GamaRuntimeException;

	/**
	 * Gets the name.
	 *
	 * @return the name
	 */
	String getName();

	/**
	 * Checks if is grid.
	 *
	 * @return true, if is grid
	 */
	default boolean isGrid() { return false; }

	/**
	 * Checks for aspect.
	 *
	 * @param default1
	 *            the default 1
	 * @return true, if successful
	 */
	boolean hasAspect(String default1);

	/**
	 * Gets the aspect.
	 *
	 * @param default1
	 *            the default 1
	 * @return the aspect
	 */
	IExecutable getAspect(String default1);

	/**
	 * Gets the aspect names.
	 *
	 * @return the aspect names
	 */
	Collection<String> getAspectNames();

	/**
	 * Gets the species.
	 *
	 * @return the species
	 */
	@Override
	ISpecies getSpecies();

	/**
	 * Gets the var.
	 *
	 * @param s
	 *            the s
	 * @return the var
	 */
	IVariable getVar(final String s);

	/**
	 * Checks for updatable variables.
	 *
	 * @return true, if successful
	 */
	boolean hasUpdatableVariables();

	/**
	 * Whether this population needs its automatic step. Explicit agent steps and actions remain independent.
	 */
	default boolean needsAutomaticStep() { return true; }

	/**
	 * Returns the topology associated to this population.
	 *
	 * @return
	 */
	ITopology getTopology();

	/**
	 * Initialize for.
	 *
	 * @param scope
	 *            the scope
	 * @throws GamaRuntimeException
	 *             the gama runtime exception
	 */
	void initializeFor(IScope scope) throws GamaRuntimeException;

	/**
	 * Returns the macro-agent hosting this population.
	 *
	 * @return
	 */
	IMacroAgent getHost();

	/**
	 * Set the macro-agent hosting this population.
	 *
	 * @return
	 */
	void setHost(IMacroAgent agt);

	/**
	 * @throws GamaRuntimeException
	 *             When the "shape" of host changes, this method is invoked to update the topology.
	 */
	// public abstract void hostChangesShape();

	/**
	 * Kills all the agents managed by this population.
	 *
	 * @throws GamaRuntimeException
	 */
	void killMembers() throws GamaRuntimeException;

	/**
	 * @param obj
	 * @return
	 */
	T getAgent(Integer obj);

	/**
	 * Adds the listener.
	 *
	 * @param listener
	 *            the listener
	 */
	void addListener(IPopulation.Listener listener);

	/**
	 * Removes the listener.
	 *
	 * @param listener
	 *            the listener
	 */
	void removeListener(IPopulation.Listener listener);

	/**
	 * Update variables.
	 *
	 * @param scope
	 *            the scope
	 * @param a
	 *            the a
	 */
	void updateVariables(IScope scope, IAgent a);

	/**
	 * @param scope
	 * @param coord
	 * @return
	 */
	T getAgent(IScope scope, IPoint coord);

	/**
	 * To array.
	 *
	 * @return the t[]
	 */
	@Override
	T[] toArray();

	/**
	 * Checks if is inits the overriden.
	 *
	 * @return true, if is inits the overriden
	 */
	boolean isInitOverriden();

	/**
	 * Checks if is step overriden.
	 *
	 * @return true, if is step overriden
	 */
	boolean isStepOverriden();

	/** Returns the dependency-ordered updatable variables for this population, or {@code null} if unavailable. */
	default IVariable[] getUpdatableVars() { return null; }

	/**
	 * Gets the or create agent. If the agent cannot be found at this index, creates a "blank" agent (no initialisation
	 * of any kind except the index). Used for serialisation
	 *
	 * @author Alexis Drogoul (alexis.drogoul@ird.fr)
	 * @param scope
	 *            the scope
	 * @param index
	 *            the index
	 * @return the or create agent
	 * @date 6 août 2023
	 */
	default T getOrCreateAgent(final IScope scope, final Integer index) {
		return getOrCreateAgent(scope, index, Collections.emptyMap());
	}

	/**
	 * Gets the or create agent.
	 *
	 * @param scope
	 *            the scope
	 * @param index
	 *            the index
	 * @param attributes
	 *            the attributes
	 * @return the or create agent
	 */
	T getOrCreateAgent(final IScope scope, final Integer index, Map<String, Object> attributes);

	/**
	 * Serialize to json.
	 *
	 * @author Alexis Drogoul (alexis.drogoul@ird.fr)
	 * @param json
	 *            the json
	 * @return the json value
	 * @date 31 oct. 2023
	 */
	@Override
	default IJsonObject serializeToJson(final IJson json) {
		return json.object("population", getSpecies().getName(), "agents", this.subList(0, size()));
	}

	/**
	 * Fire agents added.
	 *
	 * @param <T>
	 *            the generic type
	 * @param scope
	 *            the scope
	 * @param agents
	 *            the agents
	 */
	<T extends IAgent> void fireAgentsAdded(final IScope scope, final IList<T> agents);

	/**
	 * @return
	 */
	boolean isDisposing();

	/**
	 * Returns an array of all currently living agents for iteration/execution (avoiding copies where backed by a
	 * fixed array such as {@code GridPopulation}).
	 *
	 * <p>
	 * The returned array is a read-only snapshot: callers must iterate it without modification. Implementations may
	 * cache it and return the same instance across calls while the underlying population is unchanged.
	 *
	 * @return an array of living agents (as {@link IShape}[] so grid matrices can be returned without copying)
	 */
	default IShape[] toLivingAgentsArray() {
		return toArray();
	}

}