/*******************************************************************************************************
 *
 * SimulationAgent.java, in gama.core, is part of the source code of the GAMA modeling and simulation platform
 * (v.2025-03).
 *
 * (c) 2007-2026 UMI 209 UMMISCO IRD/SU & Partners (IRIT, MIAT, ESPACE-DEV, CTU)
 *
 * Visit https://github.com/gama-platform/gama for license information and contacts.
 *
 ********************************************************************************************************/
package gama.core.simulation;

import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.IdentityHashMap;
import java.util.List;
import java.util.Map;
import java.util.Map.Entry;
import java.util.Set;

import org.locationtech.jts.geom.Geometry;

import gama.annotations.action;
import gama.annotations.doc;
import gama.annotations.getter;
import gama.annotations.optional;
import gama.annotations.setter;
import gama.annotations.species;
import gama.annotations.variable;
import gama.annotations.vars;
import gama.annotations.constants.IKeyword;
import gama.annotations.support.ITypeProvider;
import gama.api.GAMA;
import gama.api.compilation.acceleration.ICompiledWorldStep;
import gama.api.compilation.acceleration.ExecutionAcceleration;
import gama.api.compilation.descriptions.IDescription;
import gama.api.compilation.descriptions.IExperimentDescription;
import gama.api.compilation.descriptions.ISpeciesDescription;
import gama.api.exceptions.GamaRuntimeException;
import gama.api.gaml.expressions.IExpression;
import gama.api.gaml.symbols.ISymbol;
import gama.api.gaml.types.Cast;
import gama.api.gaml.types.IType;
import gama.api.kernel.agent.IAgent;
import gama.api.kernel.agent.IMacroAgent;
import gama.api.kernel.agent.IPopulation;
import gama.api.kernel.serialization.ISerialisedAgent;
import gama.api.kernel.serialization.ISerialisedPopulation;
import gama.api.kernel.simulation.IClock;
import gama.api.kernel.simulation.IExperimentAgent;
import gama.api.kernel.simulation.ISimulationAgent;
import gama.api.kernel.species.IModelSpecies;
import gama.api.kernel.species.ISpecies;
import gama.api.kernel.topology.IProjectionFactory;
import gama.api.runtime.GamaExecutorService;
import gama.api.runtime.GamaExecutorService.Caller;
import gama.api.runtime.IExecutable;
import gama.api.runtime.scope.ExecutionScope;
import gama.api.runtime.scope.IExecutionResult;
import gama.api.runtime.scope.IScope;
import gama.api.types.color.IColor;
import gama.api.types.date.IDate;
import gama.api.types.geometry.GamaPointFactory;
import gama.api.types.geometry.GamaShapeFactory;
import gama.api.types.geometry.IPoint;
import gama.api.types.geometry.IShape;
import gama.api.types.map.GamaMapFactory;
import gama.api.types.topology.ITopology;
import gama.api.ui.IOutput;
import gama.api.ui.IOutputManager;
import gama.api.ui.IStatusMessage;
import gama.api.utils.SimulationLocal;
import gama.api.utils.files.BufferingUtils;
import gama.api.utils.geometry.IEnvelope;
import gama.api.utils.interfaces.IReference;
import gama.api.utils.prefs.GamaPreferences;
import gama.api.utils.random.IRandom;
import gama.api.utils.random.RandomUtils;
import gama.core.agent.GamlAgent;
import gama.core.experiment.tools.ActionExecuter;
import gama.core.outputs.SimulationOutputManager;
import gama.core.topology.continuous.RootTopology;
import gama.core.topology.gis.ProjectionFactory;
import gama.core.topology.gis.WorldProjection;
import gama.gaml.operators.spatial.SpatialTransformations;

/**
 * Defines an instance of a model (a simulation). Serves as the support for model species (whose metaclass is
 * GamlModelSpecies) Written by drogoul Modified on 1 d�c. 2010, May 2013
 *
 * @todo Description
 *
 */

/**
 * The Class SimulationAgent.
 */
@species (
		name = IKeyword.MODEL,
		internal = true)
@vars ({ @variable (
		name = IKeyword.COLOR,
		type = IType.COLOR,
		doc = @doc (
				value = "The color used to identify this simulation in the UI",
				comment = "Can be set freely by the modeler")),
		@variable (
				name = IKeyword.SEED,
				type = IType.FLOAT,
				doc = @doc (
						value = "The seed of the random number generator. Each time it is set, the random number generator is reinitialized. WARNING: Setting it to zero actually means that you let GAMA choose a random seed.")),
		@variable (
				name = IKeyword.RNG,
				type = IType.STRING,
				doc = @doc (RandomUtils.DOC)),
		@variable (
				name = IKeyword.EXPERIMENT,
				type = ITypeProvider.EXPERIMENT_TYPE,
				doc = { @doc ("Returns the current experiment agent") }),
		@variable (
				name = IKeyword.WORLD_AGENT_NAME,
				type = ITypeProvider.MODEL_TYPE,
				doc = @doc ("Represents the 'world' of the agents, i.e. the instance of the model in which they are instantiated. Equivalent to 'simulation' in experiments")),
		@variable (
				name = IKeyword.STEP,
				type = IType.FLOAT,
				doc = @doc (
						value = "Represents the value of the interval, in model time, between two simulation cycles",
						comment = "If not set, its value is equal to 1.0 and, since the default time unit is the second, to 1 second")),
		@variable (
				name = ISimulationAgent.TIME,
				type = IType.FLOAT,
				doc = @doc (
						value = "Represents the total time passed, in model time, since the beginning of the simulation",
						comment = "Equal to cycle * step if the user does not arbitrarily initialize it.")),
		@variable (
				name = IKeyword.CYCLE,
				type = IType.INT,
				doc = @doc ("Returns the current cycle of the simulation")),
		@variable (
				name = ISimulationAgent.USAGE,
				type = IType.INT,
				doc = @doc ("""
						Counts raw draws from the simulation RNG, not operator calls. Float draws usually consume \
						two raw draws, bounded integer draws usually one (more if rejection sampling is needed). \
						Assigning a value reinitializes the RNG with its current seed and advances it to that usage; \
						negative values reset it to zero. Cached Gaussian values are not restored. \
						The threaded RNG always reports zero and cannot be restored.""")),
		@variable (
				name = ISimulationAgent.PAUSED,
				type = IType.BOOL,
				constant = true,
				doc = @doc (
						value = "Read-only compatibility query combining the owning experiment controller's pause state and this simulation's user hold.",
						deprecated = "Use experiment.is_paused for scheduler pause and is_on_user_hold for this simulation's user hold. Assigning paused is no longer allowed; its former setter had no effect.",
						comment = "With an active experiment controller, equivalent to experiment.is_paused or is_on_user_hold. Without a controller, reports only the user hold. A true result does not mean that a currently executing cycle has already finished.",
						see = { "is_paused", "is_on_user_hold" })),
		@variable (
				name = "is_on_user_hold",
				type = IType.BOOL,
				constant = true,
				doc = @doc (
						value = "Read-only flag indicating that this simulation is held for user interaction, for example by a user panel. Does not include the owning experiment controller's pause state.",
						comment = "Initially false. User-interaction controls manage this flag while waiting for input and clear it when released. Reports this simulation's hold, not another simulation's or the experiment agent's hold. A user panel may wait within a cycle while experiment.status remains RUNNING; play does not dismiss that panel. This is not an independent simulation scheduler switch; use experiment pause/play for execution control.",
						see = { "is_paused", "pause", "play" })),
		@variable (
				name = ISimulationAgent.DURATION,
				type = IType.STRING,
				doc = @doc ("Returns a string containing the duration, in milliseconds, of the previous simulation cycle")),
		@variable (
				name = ISimulationAgent.TOTAL_DURATION,
				type = IType.STRING,
				doc = @doc ("Returns a string containing the total duration, in milliseconds, of the simulation since it has been launched ")),
		@variable (
				name = ISimulationAgent.AVERAGE_DURATION,
				type = IType.STRING,
				doc = @doc ("Returns a string containing the average duration, in milliseconds, of a simulation cycle.")),
		@variable (
				name = ISimulationAgent.CURRENT_DATE,
				depends_on = ISimulationAgent.STARTING_DATE,
				type = IType.DATE,
				read_only = true,
				doc = @doc (
						value = "Returns the current date in the simulation",
						comment = "The return value is a date; the starting_date has to be initialized to use this attribute, which otherwise indicates a pseudo-date")),
		@variable (
				name = ISimulationAgent.STARTING_DATE,
				type = IType.DATE,
				doc = @doc (
						value = "Represents the starting date of the simulation",
						comment = "If no starting_date is provided in the model, GAMA initializes it with a zero date: 1st of January, 1970 at 00:00:00")), })
public class SimulationAgent extends GamlAgent implements ISimulationAgent {

	static {
		// DEBUG.OFF();
	}

	/** The own clock. */
	final IClock ownClock;

	/** The color. */
	IColor color;

	/** The own scope. */
	final IScope ownScope = new ExecutionScope(this);

	/** The outputs. */
	private SimulationOutputManager outputs;

	/** The projection factory. */
	final IProjectionFactory projectionFactory;

	/** The scheduled. */
	private Boolean scheduled = false;

	/** The is on user hold. */
	private volatile boolean isOnUserHold;

	/** The random. */
	private IRandom random;

	/** The executer. */
	private final ActionExecuter executer;

	/** The topology. */
	private RootTopology topology;

	/** The Simulation local map. */
	private Map<SimulationLocal<?>, Object> simulationLocalMap;

	/**
	 * The external inits and parameters. Holds a memory of the values provided from outside, initially and during
	 * simulation
	 */
	private Map<String, Object> externalInitsAndParameters;

	/**
	 * Instantiates a new simulation agent.
	 *
	 * @param pop
	 *            the pop
	 * @param index
	 *            the index
	 */
	public SimulationAgent(final IPopulation<? extends IAgent> pop, final int index) {
		this((SimulationPopulation) pop, index);
	}

	/**
	 * Sets the external inits.
	 *
	 * @author Alexis Drogoul (alexis.drogoul@ird.fr)
	 * @param inits
	 *            the inits
	 * @date 13 août 2023
	 */
	@Override
	public void setExternalInits(final Map<String, Object> inits) {
		if (externalInitsAndParameters == null) {
			if (inits == null) {
				externalInitsAndParameters = new HashMap<>();
			} else {
				externalInitsAndParameters = new HashMap<>(inits);
			}
		} else if (inits != null) { externalInitsAndParameters.putAll(inits); }
	}

	/**
	 * Gets the external inits.
	 *
	 * @author Alexis Drogoul (alexis.drogoul@ird.fr)
	 * @return the external inits
	 * @date 13 août 2023
	 */
	@Override
	public Map<String, Object> getExternalInits() {
		if (externalInitsAndParameters == null) return Collections.EMPTY_MAP;
		return externalInitsAndParameters;
	}

	/**
	 * Instantiates a new simulation agent.
	 *
	 * @param pop
	 *            the pop
	 * @param index
	 *            the index
	 * @throws GamaRuntimeException
	 *             the gama runtime exception
	 */
	public SimulationAgent(final SimulationPopulation pop, final int index) throws GamaRuntimeException {
		super(pop, index);
		ownClock = new SimulationClock(getScope());
		executer = new ActionExecuter(getScope());
		projectionFactory = new ProjectionFactory();
		// Random explicitely created with the seed of the experiment
		generateRandomGenerator(pop.getHost().getSeed(), pop.getHost().getRng());
	}

	/**
	 * Gets the scheduled.
	 *
	 * @return the scheduled
	 */
	@Override
	public boolean getScheduled() { return scheduled; }

	@Override
	@getter (IKeyword.EXPERIMENT)
	public IExperimentAgent getExperiment() {
		final IMacroAgent agent = getHost();
		if (agent instanceof IExperimentAgent) return (IExperimentAgent) agent;
		return null;
	}

	@Override
	@getter (IKeyword.WORLD_AGENT_NAME)
	public ISimulationAgent getSimulation() { return this; }

	/**
	 * Sets the topology.
	 *
	 * @param topology2
	 *            the new topology
	 */
	public void setTopology(final ITopology topology2) {
		if (topology2 instanceof RootTopology rt) {
			if (topology != null) { topology.dispose(); }
			topology = rt;
		}

	}

	/**
	 * Sets the topology.
	 *
	 * @param scope
	 *            the scope
	 * @param shape
	 *            the shape
	 */
	public void setTopology(final IScope scope, final IShape shape) {
		// A topology has already been computed. We update it and updates all
		// the agents present in the spatial index
		final IExperimentAgent experiment = getExperiment();
		final Set<IDescription> visited = Collections.newSetFromMap(new IdentityHashMap<>());
		final boolean parallel = experiment != null && !experiment.isHeadless()
				|| requiresSpatialIndexSynchronization(scope, getSpecies().getDescription(), visited)
				|| experiment != null && requiresSpatialIndexSynchronization(scope,
						experiment.getSpecies().getDescription(), visited);

		if (topology != null) {
			topology.updateEnvironment(scope, shape, parallel);
		} else {
			final IExpression<?> expr = getSpecies().getFacet(IKeyword.TORUS);
			final boolean torus = expr != null && Cast.asBool(scope, expr.value(scope));
			setTopology(new RootTopology(scope, shape, torus, parallel));
		}
	}

	/**
	 * Detects potential concurrency before agents are indexed, including inherited behaviors and nested species.
	 * Dynamic parallel facets are treated conservatively: their initial value does not predict later execution.
	 * Displays and their event layers can execute model expressions on other threads, including in headless
	 * experiments. Parallel experiments alone do not require locking, since each simulation owns its spatial index.
	 */
	private boolean requiresSpatialIndexSynchronization(final IScope scope, final IDescription description,
			final Set<IDescription> visited) {
		if (!visited.add(description) || description instanceof IExperimentDescription
				&& (getExperiment() == null || description != getExperiment().getSpecies().getDescription()))
			return false;
		if (IKeyword.DISPLAY.equals(description.getKeyword()) || IKeyword.EVENT.equals(description.getKeyword()))
			return true;
		Caller caller = Caller.NONE;
		if (description instanceof ISpeciesDescription species) {
			for (final String skill : species.getSkillsNames()) {
				if (IKeyword.THREAD_SKILL.equals(skill)) return true;
			}
			if (!(description instanceof IExperimentDescription)) {
				caller = species.isGrid() ? Caller.GRID : Caller.SPECIES;
			}
		}
		if (caller != Caller.NONE || IKeyword.ASK.equals(description.getKeyword())) {
			final IExpression<?> parallel = description.getFacetExpr(IKeyword.PARALLEL);
			if (parallel != null && !parallel.isConst()
					|| GamaExecutorService.getParallelism(scope, parallel, caller) > 0)
				return true;
		}
		return !description.visitChildren(child -> !requiresSpatialIndexSynchronization(scope, child, visited));
	}

	@Override
	public void setName(final String name) {
		super.setName(name);
		final SimulationOutputManager m = getOutputManager();
		if (m != null) { m.updateDisplayOutputsName(this); }
	}

	/**
	 * Sets the scheduled.
	 *
	 * @param scheduled
	 *            the new scheduled
	 */
	@Override
	public void setScheduled(final boolean scheduled) { this.scheduled = scheduled; }

	@Override
	@getter (
			value = IKeyword.COLOR,
			initializer = true)
	public IColor getColor() {
		if (color == null) { color = GamaPreferences.Interface.getColorForSimulation(getIndex()); }
		return color;
	}

	@Override
	public RootTopology getTopology() { return topology; }

	/**
	 * Sets the color.
	 *
	 * @param color
	 *            the new color
	 */
	@setter (IKeyword.COLOR)
	public void setColor(final IColor color) { this.color = color; }

	@Override
	public IExecutionResult schedule(final IScope scope) {
		return super.schedule(this.getScope());
	}

	@Override
	protected boolean preStep(final IScope scope) {
		ownClock.beginCycle();
		return super.preStep(scope);
	}

	@Override
	public Object _step_(final IScope scope) {
		if (getClass() != SimulationAgent.class || scope != ownScope || !(getSpecies() instanceof IModelSpecies model)
				|| scope.getModel() != model || scope.getSimulation() != this
				|| !ExecutionAcceleration.isActive(scope, model))
			return super._step_(scope);
		final ICompiledWorldStep program =
				ExecutionAcceleration.get().worldStep(model, getPopulation().getUpdatableVars());
		if (program == null) return super._step_(scope);
		// doStep still selects any user override. Only the built-in step (including an explicit super call)
		// uses this program. Fetch populations after global behaviors, never before them.
		return scope.executePassed(program, this, null) && program.stepPopulations(scope, getMicroPopulations());
	}

	@Override
	protected void postStep(final IScope scope) {
		super.postStep(scope);
		executer.executeEndActions();
		executer.executeOneShotActions();
		if (outputs != null) { outputs.step(this.getScope()); }
		ownClock.step();
		BufferingUtils.getInstance().flushSaveFilesInCycle(this);
		BufferingUtils.getInstance().flushWriteInCycle(this);
	}

	@Override
	public void _init_(final IScope scope) {
		super._init_(this.getScope());
		initOutputs();
	}

	/**
	 * SimulationScope related utilities
	 *
	 */

	@Override
	public IScope getScope() { return ownScope; }

	/**
	 * Gets the projection factory.
	 *
	 * @return the projection factory
	 */
	@Override
	public IProjectionFactory getProjectionFactory() { return projectionFactory; }

	@Override
	public IClock getClock() { return ownClock; }

	@Override
	public void dispose() {
		if (dead) return;
		final IExperimentAgent exp = getExperiment();
		if (!GAMA.isInHeadLessMode() && (exp == null || !exp.getSpecies().isBatch())) {
			getScope().getGui().getStatus().beginTask("Disposing " + this, IStatusMessage.SIMULATION_ICON);
		}
		// The dispose actions belong to the lifecycle of the simulation: they are run by its thread (after its current
		// step if it is stepping)
		runInOwnThread(() -> {
			try {
				executer.executeDisposeActions();
			} finally {
				executer.dispose();
			}
		});
		// hqnghi if simulation comes from an external population, dispose this population first
		// and then its outputs

		if (externMicroPopulations != null) { externMicroPopulations.clear(); }
		if (outputs != null) {
			outputs.dispose();
			outputs = null;
		}
		if (topology != null) {
			if (!isMicroSimulation()) {
				topology.dispose();
				topology = null;
			} else {
				for (final IPopulation<? extends IAgent> pop : getMicroPopulations()) { topology.remove(pop); }
			}
		}
		if (externalInitsAndParameters != null) { externalInitsAndParameters.clear(); }

		// we make sure that all pending write operations are flushed
		BufferingUtils.getInstance().flushSaveFilesOfAgent(this);
		BufferingUtils.getInstance().flushWriteOfAgent(this);
		GAMA.releaseScope(getScope());
		// scope = null;
		super.dispose();

	}

	/**
	 * Checks if is micro simulation.
	 *
	 * @return true, if is micro simulation
	 */
	@Override
	public boolean isMicroSimulation() { return getSpecies().getDescription().belongsToAMicroModel(); }

	@Override
	public IPoint setLocation(final IScope scope, final IPoint p) {
		return p;
	}

	@Override
	public IPoint getLocation(final IScope scope) {
		if (geometry == null || !geometry.hasGeometry()) return GamaPointFactory.create(0, 0);
		return super.getLocation(scope);
	}

	@Override
	public void setGeometry(final IScope scope, final IShape g) {
		// FIXME : AD 5/15 Revert the commit by PT:
		// getProjectionFactory().setWorldProjectionEnv(geom.getEnvelope());
		// We systematically translate the geometry to {0,0}
		IShape geom = g;
		if (geom == null) {
			geom = GamaShapeFactory.buildSquare(100, GamaPointFactory.create(50, 50));
			// geom = GamaShapeFactory.buildBox(100, 100, 100, GamaPointFactory.create(50, 50, 50));
		} else {
			// See Issue #2787, #2795: world shape is always the bounding envelope, preserving depth & type.
			final Double savedDepth = geom.getDepth();
			final IShape.Type savedType = geom.getGeometricalType();
			geom = GamaShapeFactory.createFrom(geom.getEnvelope()).withAttributesOf(geom);
			if (savedDepth != null) { geom.setDepth(savedDepth); }
			if (savedType != null && savedType != IShape.Type.NULL) { geom.setGeometricalType(savedType); }
		}

		final IEnvelope env = geom.getEnvelope();
		if (projectionFactory.getWorld() == null) { projectionFactory.setWorldProjectionEnv(scope, env); }

		((WorldProjection) projectionFactory.getWorld()).updateTranslations(env);
		((WorldProjection) projectionFactory.getWorld()).updateUnit(projectionFactory.getUnitConverter());
		final IPoint p = GamaPointFactory.create(-env.getMinX(), -env.getMinY(), -env.getMinZ());
		final IShape translated = SpatialTransformations.translated_by(scope, geom, p);
		translated.setAgent(this);
		this.geometry = translated;
		if (projectionFactory.getUnitConverter() != null) {
			((WorldProjection) projectionFactory.getWorld()).convertUnit(geometry.getInnerGeometry());
		}
		setTopology(scope, geometry);

	}

	@Override
	public SimulationPopulation getPopulation() { return (SimulationPopulation) population; }

	@Override
	public IPopulation<? extends IAgent> getPopulationFor(final ISpecies species) {
		final var micro = species.getDescription().getModelDescription();
		if (getModel().getDescription().getMicroModel(micro.getMicroAlias()) == null)
			return getPopulationFor(species.getName());
		return super.getPopulationFor(species);
	}

	@Override
	public IPopulation<? extends IAgent> getPopulationFor(final String speciesName) throws GamaRuntimeException {
		IPopulation<? extends IAgent> pop = super.getPopulationFor(speciesName);
		if (pop != null) return pop;
		final ISpecies microSpec = getSpecies().getMicroSpecies(speciesName);
		if (microSpec == null) return null;
		IScope scope = getScope();
		pop = scope.getPopulationFactory().createPopulation(scope, this, microSpec);
		// Raw storage on purpose: it backs the synthetic micro-species getters (see GamlAgent)
		setRawMicroPopulation(speciesName, pop);
		pop.initializeFor(scope);
		return pop;
	}

	/**
	 * Gets the cycle.
	 *
	 * @param scope
	 *            the scope
	 * @return the cycle
	 */
	@Override
	@getter (IKeyword.CYCLE)
	public Integer getCycle(final IScope scope) {
		final IClock clock = getClock();
		if (clock != null) return clock.getCycle();
		return 0;
	}

	/**
	 * Checks if is paused.
	 *
	 * @param scope
	 *            the scope
	 * @return true, if is paused
	 */
	@getter (PAUSED)
	@Deprecated
	public boolean isPaused(final IScope scope) {
		return getScope().isPaused();
	}

	@Override
	@getter ("is_on_user_hold")
	public boolean isOnUserHold() { return isOnUserHold; }

	@Override
	public void setOnUserHold(final boolean state) { isOnUserHold = state; }

	/**
	 * Gets the time step.
	 *
	 * @param scope
	 *            the scope
	 * @return the time step
	 */
	@Override
	@getter (
			value = IKeyword.STEP,
			initializer = true)
	public double getTimeStep(final IScope scope) {
		final IClock clock = getClock();
		if (clock != null) return clock.getStepInSeconds();
		return 1d;
	}

	/**
	 * Sets the time step.
	 *
	 * @param scope
	 *            the scope
	 * @param t
	 *            the t
	 * @throws GamaRuntimeException
	 *             the gama runtime exception
	 */
	@setter (IKeyword.STEP)
	public void setTimeStep(final IScope scope, final double t) throws GamaRuntimeException {
		final IClock clock = getClock();
		if (clock != null) {
			clock.setStep(t);

		}
	}

	/**
	 * Gets the time.
	 *
	 * @param scope
	 *            the scope
	 * @return the time
	 */
	@getter (TIME)
	public double getTime(final IScope scope) {
		final IClock clock = getClock();
		if (clock != null) return clock.getTimeElapsedInSeconds();
		return 0d;
	}

	/**
	 * Gets the duration.
	 *
	 * @return the duration
	 */
	@getter (DURATION)
	public String getDuration() { return Long.toString(getClock().getDuration()); }

	/**
	 * Gets the total duration.
	 *
	 * @return the total duration
	 */
	@getter (TOTAL_DURATION)
	public String getTotalDuration() { return Long.toString(getClock().getTotalDuration()); }

	/**
	 * Gets the average duration.
	 *
	 * @return the average duration
	 */
	@getter (AVERAGE_DURATION)
	public String getAverageDuration() { return Double.toString(getClock().getAverageDuration()); }

	/**
	 * Gets the current date.
	 *
	 * @return the current date
	 */
	@Override
	@getter (CURRENT_DATE)
	public IDate getCurrentDate() { return ownClock.getCurrentDate(); }

	/**
	 * Sets the starting date.
	 *
	 * @param d
	 *            the new starting date
	 * @throws GamaRuntimeException
	 *             the gama runtime exception
	 */
	@setter (STARTING_DATE)
	public void setStartingDate(final IDate d) throws GamaRuntimeException {
		ownClock.setStartingDate(d);
	}

	/**
	 * Gets the starting date.
	 *
	 * @return the starting date
	 */
	@Override
	@getter (
			value = STARTING_DATE,
			initializer = true)
	public IDate getStartingDate() { return ownClock.getStartingDate(); }

	/**
	 * Pause.
	 *
	 * @param scope
	 *            the scope
	 * @return the object
	 */
	@Override
	@Deprecated
	@action (
			name = "pause",
			doc = @doc (
					value = "Compatibility alias that delegates to the owning experiment's pause action. Pauses all simulations scheduled by that experiment, not only this simulation. A cycle already running may finish.",
					deprecated = "Use experiment.pause(); instead. Execution control belongs to the experiment.",
					returns = "nil",
					see = { "pause", "play" }))

	public Object pause(final IScope scope) {
		getExperiment().pause(scope);
		return null;
	}

	/**
	 * Prim sleep.
	 *
	 * @param scope
	 *            the scope
	 * @return the object
	 * @throws GamaRuntimeException
	 *             the gama runtime exception
	 */
	@action (
			name = "sleep",
			doc = @doc (
					value = "Waits for the specified duration by blocking the current execution thread. Ex: ask simulation {do sleep (duration: 1#s);}"))
	public final Object primSleep(final IScope scope,
			@doc ("Duration to wait in machine time. The default unit is seconds; explicit units such as `10#ms` are supported.") @optional final Double duration)
			throws GamaRuntimeException {
		// duration is optional (GAML may omit it); a missing/nil duration means no wait, as before
		final double delay = duration == null ? 0d : duration;
		if (!Double.isFinite(delay) || delay < 0 || delay > Long.MAX_VALUE / 1000d) throw GamaRuntimeException
				.error("The sleep duration must be a finite, non-negative value within range", scope);
		try {
			Thread.sleep(Math.round(delay * 1000));
		} catch (final InterruptedException e) {
			Thread.currentThread().interrupt();
			throw GamaRuntimeException.error("The sleep action was interrupted", scope);
		}
		return null;
	}

	/**
	 * Resume.
	 *
	 * @param scope
	 *            the scope
	 * @return the object
	 */
	@Override
	@Deprecated
	@action (
			name = "resume",
			doc = @doc (
					value = "Compatibility alias that delegates to the owning experiment's resume action. Resumes all simulations scheduled by that experiment, not only this simulation.",
					deprecated = "Use  experiment.resume(); instead. Execution control belongs to the experiment.",
					returns = "nil",
					see = { "play", "pause" }))

	public Object resume(final IScope scope) {
		getExperiment().play(scope);
		return null;
	}

	/**
	 * Gets the short user friendly name.
	 *
	 * @return the short user friendly name
	 */
	public String getShortUserFriendlyName() {

		return getName();

	}

	/**
	 * Builds the postfix.
	 *
	 * @return the string
	 */
	public String buildPostfix() {
		final boolean noName = !GamaPreferences.Interface.CORE_SIMULATION_NAME.getValue();
		if (!noName) return " (" + getName() + ")";
		if (getPopulation().size() > 1) return " (S" + getIndex() + ")";
		return "";

	}

	/**
	 * Sets the outputs.
	 *
	 * @param iOutputManager
	 *            the new outputs
	 */
	@Override
	@SuppressWarnings ("unchecked")
	public void setOutputs(final IOutputManager iOutputManager) {
		if (iOutputManager == null) return;
		// AD : condition removed for Issue #3748
		// hqnghi push outputManager down to Simulation level
		// create a copy of outputs from description
		// if ( /* !scheduled && */ !getExperiment().getSpecies().isBatch()) {
		final IDescription des = ((ISymbol) iOutputManager).getDescription();
		if (des == null) return;
		outputs = (SimulationOutputManager) des.compile();
		final Map<String, IOutput> mm = GamaMapFactory.create();
		outputs.forEach((oName, output) -> {
			String keyName, newOutputName;
			if (!scheduled) {
				keyName = output.getTitle() + "#"
						+ this.getSpecies().getDescription().getModelDescription().getMicroAlias() + "#"
						+ this.getExperiment().getSpecies().getName() + "#" + this.getExperiment().getIndex();
				newOutputName = keyName;
			} else {
				final String postfix = buildPostfix();
				keyName = oName + postfix;
				newOutputName = output.getTitle() + postfix;
			}
			mm.put(keyName, output);
			output.setTitle(newOutputName);
		});
		outputs.clear();
		outputs.putAll(mm);

		// AD : reverted for Issue #3748
		// } else {
		// outputs = (SimulationOutputManager) iOutputManager;
		// }
		// end-hqnghi
	}

	@Override
	public SimulationOutputManager getOutputManager() { return outputs; }

	/**
	 * @param inspectDisplayOutput
	 */
	@Override
	public void addOutput(final IOutput output) {
		outputs.add(output);
	}

	/**
	 * Gets the usage.
	 *
	 * @return the usage
	 */
	@Override
	@getter (
			value = ISimulationAgent.USAGE,
			initializer = false)
	public Integer getUsage() {
		final Integer usage = random.getUsage();
		return usage == null ? 0 : usage;
	}

	/**
	 * Sets the usage.
	 *
	 * @param s
	 *            the new usage
	 */
	@Override
	@setter (ISimulationAgent.USAGE)
	public void setUsage(final Integer s) {
		Integer usage = s;
		if (s == null) { usage = 0; }
		getRandomGenerator().setUsage(usage);
	}

	/**
	 * Gets the seed.
	 *
	 * @return the seed
	 */
	@Override
	@getter (
			value = IKeyword.SEED,
			initializer = true)
	public Double getSeed() {
		final Double seed = random.getSeed();
		// DEBUG.LOG("simulation agent get seed: " + seed);
		return seed == null ? 0d : seed;
	}

	/**
	 * Sets the seed.
	 *
	 * @param s
	 *            the new seed
	 */
	@Override
	@setter (IKeyword.SEED)
	public void setSeed(final Double s) {
		// DEBUG.LOG("simulation agent set seed: " + s);
		Double seed;
		if (s == null || s.doubleValue() == 0d) {
			seed = null;
		} else {
			seed = s;
		}
		getRandomGenerator().setSeed(seed, true);
	}

	/**
	 * Gets the rng.
	 *
	 * @return the rng
	 */
	@Override
	@getter (
			value = IKeyword.RNG,
			initializer = true)
	public String getRng() { return getRandomGenerator().getRngName(); }

	/**
	 * Sets the rng.
	 *
	 * @param newRng
	 *            the new rng
	 */
	@setter (IKeyword.RNG)
	public void setRng(final String newRng) {

		// rng = newRng;
		// scope.getGui().debug("ExperimentAgent.setRng" + newRng);
		getRandomGenerator().setGenerator(newRng, true);
	}

	// @Override
	@Override
	public IRandom getRandomGenerator() { return random; }

	/**
	 * Sets the random generator.
	 *
	 * @param rng
	 *            the new random generator
	 */
	@Override
	public void setRandomGenerator(final IRandom rng) { random = rng; }

	/**
	 * Generate random generator.
	 *
	 * @param seed
	 *            the seed
	 * @param rng
	 *            the rng
	 */
	@Override
	public IRandom generateRandomGenerator(final Double seed, final String rng) {
		setRandomGenerator(new RandomUtils(seed, rng));
		return random;
	}

	/**
	 * Prepare gui for simulation.
	 *
	 * @param s
	 *            the s
	 */
	// public void prepareGuiForSimulation(final IScope s) {
	// s.getGui().clearErrors(s);
	// }

	/**
	 * Inits the outputs.
	 */
	@Override
	public void initOutputs() {
		if (outputs != null) { outputs.init(this.getScope()); }
	}

	@Override
	public void postEndAction(final IExecutable executable) {
		executer.insertEndAction(executable);

	}

	@Override
	public void postDisposeAction(final IExecutable executable) {
		executer.insertDisposeAction(executable);

	}

	@Override
	public void postOneShotAction(final IExecutable executable) {
		executer.insertOneShotAction(executable);

	}

	/**
	 * Executes the action as soon as possible in the thread of the simulation: immediately if called from it, otherwise
	 * as soon as the simulation is not stepping (immediately if it is paused, after its current step otherwise). The
	 * method does not wait for the action to be executed. Errors are reported to the user.
	 */
	@Override
	public void executeAction(final IExecutable executable) {
		if (isInOwnThread()) {
			executer.executeNow(executable);
			return;
		}
		final Runnable task = () -> {
			try {
				executer.executeNow(executable);
			} catch (final RuntimeException e) {
				GAMA.reportError(getScope(), GamaRuntimeException.create(e, getScope()), false);
			}
		};
		// If the simulation has no dedicated thread, fall back to the previous behaviour
		if (!postInOwnThread(task)) { executer.executeOneAction(executable); }
	}

	@SuppressWarnings ("unchecked")
	@Override
	public void updateWith(final IScope scope, final ISerialisedAgent sa) {

		Double seedValue = null;
		String rngValue = null;
		Integer usageValue = null;

		// This list is updated during all the updateWith of the simulation.
		// When all the agents will be created (end of this updateWith),
		// all the references will be replaced by the corresponding agent.
		final List<IReference> list_ref = new ArrayList<>();

		// Update Attribute
		final Map<String, Object> attr = sa.attributes();
		for (final Entry<String, Object> attrEntry : attr.entrySet()) {
			final String varName = attrEntry.getKey();
			final Object attrValue = attrEntry.getValue();

			final boolean isReference = IReference.isReference(attrValue);
			final boolean isPopulation = attrValue instanceof ISerialisedPopulation;
			if (isPopulation) { continue; }

			// if( attrValue instanceof ReferenceAgent) {
			if (isReference) {
				((IReference) attrValue).setAgentAndAttrName(this, varName);
				if (!list_ref.contains(attrValue)) { list_ref.add((IReference) attrValue); }
			}

			// If attributes are related to the RNG, we keep them to initialise the RNG later, in the proper order.
			switch (varName) {
				case IKeyword.SEED -> seedValue = (Double) attrValue;
				case IKeyword.RNG -> rngValue = (String) attrValue;
				case ISimulationAgent.USAGE -> usageValue = (Integer) attrValue;
				default -> this.setAttribute(scope, varName, attrValue);
			}

		}

		// Update RNG
		generateRandomGenerator(seedValue, rngValue);
		setUsage(usageValue);

		// Update Clock
		final Object cycle = sa.getAttributeValue(IKeyword.CYCLE);
		ownClock.setCycleNoCheck((Integer) cycle);

		final Map<String, ISerialisedPopulation> savedAgentInnerPop = sa.innerPopulations();

		if (savedAgentInnerPop != null) {
			for (final String savedAgentMicroPopName : savedAgentInnerPop.keySet()) {
				final IPopulation<? extends IAgent> simuMicroPop = getPopulationFor(savedAgentMicroPopName);

				if (simuMicroPop != null) {
					// Build a map name::innerPopAgentSavedAgt :
					// For each agent from the simulation innerPop, it will be
					// updated from the corresponding agent
					final Map<String, ISerialisedAgent> mapSavedAgtName = GamaMapFactory.createUnordered();
					for (final ISerialisedAgent localSA : savedAgentInnerPop.get(savedAgentMicroPopName).agents()) {
						mapSavedAgtName.put((String) localSA.getAttributeValue(IKeyword.NAME), localSA);
					}

					final Map<String, IAgent> mapSimuAgtName = GamaMapFactory.createUnordered();

					for (final IAgent agt : simuMicroPop.toArray()) { mapSimuAgtName.put(agt.getName(), agt); }

					for (final Entry<String, ISerialisedAgent> e : mapSavedAgtName.entrySet()) {
						final IAgent agt = mapSimuAgtName.get(e.getKey());
						if (agt != null) { // the savedAgent is in the
											// simulation, update it, and remove
											// it from the map mapSimuAgtName
							// TODO : implement it for GamlAgent...
							agt.updateWith(scope, e.getValue());
							mapSimuAgtName.remove(e.getKey());
						} else { // the SavedAgent is not in the Simulation,
									// then create it

							simuMicroPop.createAgentAtIndex(scope, e.getValue().getIndex(), e.getValue().attributes(),
									true, true);
						}

						// Find the agt and all the references
						final IAgent currentAgent = agt == null ? simuMicroPop.getAgent(e.getValue().getIndex()) : agt;

						for (final Entry<String, Object> nameEntry : e.getValue().attributes().entrySet()) {
							final String name = nameEntry.getKey();
							final Object attrValue = nameEntry.getValue();
							final boolean isReference2 = IReference.isReference(attrValue);

							if (isReference2) {
								// if( attrValue instanceof ReferenceAgent) {
								((IReference) attrValue).setAgentAndAttrName(currentAgent, name);
								if (!list_ref.contains(attrValue)) { list_ref.add((IReference) attrValue); }
							}
						}
					}

					// For all remaining agents in the mapSimuAgtName, kill them
					for (final IAgent remainingAgent : mapSimuAgtName.values()) {
						// Kill them all
						remainingAgent.dispose();
					}
				}
			}
		}

		// Update all the references !
		updateReferences(scope, list_ref);
	}

	/**
	 * Update references.
	 *
	 * @param scope
	 *            the scope
	 * @param list_ref
	 *            the list ref
	 * @param sim
	 *            the sim
	 */
	private void updateReferences(final IScope scope, final List<IReference> list_ref) {
		for (final IReference ref : list_ref) { ref.resolveReferences(scope, this); }
	}

	/**
	 * Adopt topology of.
	 *
	 * @param iSimulationAgent
	 *            the root
	 */
	@Override
	public void adoptTopologyOf(final ISimulationAgent iSimulationAgent) {
		final ITopology topo = iSimulationAgent.getTopology();
		topo.mergeWith(topology);
		setTopology(topo);
		for (final IPopulation<?> p : getMicroPopulations()) {
			p.getTopology().setRoot(iSimulationAgent.getScope(), topo);
		}
	}

	/**
	 * Gets the Simulation local map.
	 *
	 * @return the Simulation local map
	 */
	@Override
	@SuppressWarnings ("unchecked")
	public <T> Map<SimulationLocal<T>, T> getSimulationLocalMap() {
		return (Map<SimulationLocal<T>, T>) (Map<?, ?>) simulationLocalMap;
	}

	/**
	 * Sets the Simulation local map.
	 *
	 * @param map
	 *            the new Simulation local map
	 */
	@Override
	@SuppressWarnings ("unchecked")
	public <T> void setSimulationLocalMap(final Map<SimulationLocal<T>, T> map) {
		simulationLocalMap = (Map<SimulationLocal<?>, Object>) (Map<?, ?>) map;
	}

	@Override
	public String getFamilyName() { return IKeyword.SIMULATION; }

	@Override
	public boolean isSimulation() { return true; }

}
