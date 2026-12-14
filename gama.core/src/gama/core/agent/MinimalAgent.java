/*******************************************************************************************************
 *
 * MinimalAgent.java, in gama.core, is part of the source code of the GAMA modeling and simulation platform (v.2025-03).
 *
 * (c) 2007-2026 UMI 209 UMMISCO IRD/SU & Partners (IRIT, MIAT, ESPACE-DEV, CTU)
 *
 * Visit https://github.com/gama-platform/gama for license information and contacts.
 *
 ********************************************************************************************************/
package gama.core.agent;

import java.util.List;
import java.util.Map;
import java.util.Map.Entry;
import java.util.Objects;
import java.util.Set;
import java.util.concurrent.atomic.AtomicReference;

import com.google.common.primitives.Ints;

import gama.annotations.action;
import gama.annotations.arg;
import gama.annotations.doc;
import gama.annotations.species;
import gama.annotations.constants.IKeyword;
import gama.api.GAMA;
import gama.api.compilation.descriptions.IModelDescription;
import gama.api.exceptions.GamaRuntimeException;
import gama.api.gaml.symbols.IVariable;
import gama.api.gaml.types.Cast;
import gama.api.gaml.types.IType;
import gama.api.gaml.types.Types;
import gama.api.kernel.agent.AgentReference;
import gama.api.kernel.agent.IAgent;
import gama.api.kernel.agent.IMacroAgent;
import gama.api.kernel.agent.IPopulation;
import gama.api.kernel.object.IClass;
import gama.api.kernel.serialization.ISerialisedAgent;
import gama.api.kernel.serialization.SerialisedAgent;
import gama.api.kernel.simulation.IExperimentAgent;
import gama.api.kernel.simulation.ISimulationAgent;
import gama.api.kernel.species.GamlSpecies;
import gama.api.kernel.species.IModelSpecies;
import gama.api.kernel.species.ISpecies;
import gama.api.runtime.scope.IExecutionResult;
import gama.api.runtime.scope.IScope;
import gama.api.types.geometry.GamaShapeFactory;
import gama.api.types.geometry.IPoint;
import gama.api.types.geometry.IShape;
import gama.api.types.graph.IGraph;
import gama.api.types.list.GamaListFactory;
import gama.api.types.list.IList;
import gama.api.types.map.GamaMapFactory;
import gama.api.types.map.IMap;
import gama.api.types.topology.ITopology;
import gama.api.utils.StringUtils;
import gama.api.utils.files.BufferingUtils;
import gama.api.utils.geometry.GamaEnvelopeFactory;
import gama.api.utils.geometry.IEnvelope;
import gama.api.utils.json.IJson;
import gama.api.utils.json.IJsonValue;
import gama.core.util.CommandProcessManager;

/**
 * The Class MinimalAgent.
 */
@species (
		name = IKeyword.AGENT,
		doc = @doc ("The species parent of all agent species"))
/**
 * A concrete implementation of AbstractAgent that declares its own population, geometry and name. Base of most of the
 * concrete subclasses of GAMA agents
 *
 * @author drogoul
 *
 */
public class MinimalAgent implements IAgent, Comparable<IAgent> {

	/** The index. */
	private final int index;

	/** Flag avoiding an {@code "attached_graph"} attribute-map lookup on every agent move when unset. */
	private boolean hasAttachedGraph;

	/** Direct O(1) slot index inside {@link gama.core.population.GamaPopulation} (avoids IdentityHashMap + Integer boxing). */
	private int populationSlot = -1;

	/** The dead. */
	protected volatile boolean dead = false;

	/** The dying. */
	protected volatile boolean dying = false;

	/** The attributes (volatile + VarHandle eliminates 16B AtomicReference wrapper and pointer chase per agent). */
	protected volatile IMap<String, Object> attributes;

	private static final java.lang.invoke.VarHandle ATTRIBUTES_HANDLE;

	static {
		try {
			ATTRIBUTES_HANDLE = java.lang.invoke.MethodHandles.lookup().findVarHandle(MinimalAgent.class, "attributes",
					IMap.class);
		} catch (final ReflectiveOperationException e) {
			throw new ExceptionInInitializerError(e);
		}
	}

	/** The population that this agent belongs to. */
	protected final IPopulation<? extends IAgent> population;

	/** The name. */
	protected String name;

	/** The geometry. */
	protected final IShape geometry;

	/** The hash code. */
	public final int hashCode;

	/**
	 * @param s
	 *            the population used to prototype the agent.
	 */
	public MinimalAgent(final IPopulation<? extends IAgent> s, final int index) {
		this(s, index, GamaShapeFactory.create());
	}

	/**
	 * Instantiates a new minimal agent.
	 *
	 * @param population
	 *            the population that this agent belongs to.
	 * @param index
	 *            the index
	 * @param geometry
	 *            the geometry
	 */
	public MinimalAgent(final IPopulation<? extends IAgent> population, final int index, final IShape geometry) {
		this(population, index, Objects.hash(population, index), geometry);
	}

	/**
	 * Instantiates a new minimal agent with a given hashcode.
	 *
	 * @param population
	 *            the population that this agent belongs to.
	 * @param index
	 *            the index
	 * @param hashcode
	 *            the hashcode
	 * @param geometry
	 *            the geometry
	 */
	private MinimalAgent(final IPopulation<? extends IAgent> population, final int index, final int hashcode,
			final IShape geometry) {
		this.index = index;
		this.population = population;
		this.hashCode = hashcode;
		this.geometry = geometry;
		geometry.setAgent(this);
	}

	@Override
	public IPopulation<? extends IAgent> getPopulation() { return population; }

	@Override
	public IShape getGeometry(final IScope scope) {
		return geometry;
	}

	@Override
	public void setGeometry(final IScope scope, final IShape newGeometry) {
		// Addition to address Issue 817: if the new geometry is exactly the one
		// possessed by the agent, no need to change anything.
		if (newGeometry == geometry || newGeometry == null || newGeometry.getInnerGeometry() == null || dead()
				|| this.getSpecies().isGrid() && ((GamlSpecies) this.getSpecies()).belongsToAMicroModel())
			return;

		final ITopology topology = getTopology();
		if (topology == null) return;
		final IPoint newGeomLocation = newGeometry.getLocation().copy(scope);

		// if the old geometry is "shared" with another agent, we create a new
		// one. otherwise, we copy it directly.
		final IAgent other = newGeometry.getAgent();
		IShape newLocalGeom;
		if (other == null) {
			newLocalGeom = newGeometry;
		} else {
			// If the agent is different, we do not copy the attributes present in the shape passed as argument (see
			// Issue #2053).
			newLocalGeom = GamaShapeFactory.createFrom(newGeometry.getInnerGeometry().copy());
			newLocalGeom.copyShapeAttributesFrom(newGeometry);
		}
		// topology.normalizeLocation(newGeomLocation, false);

		if (!newGeomLocation.equals(newLocalGeom.getLocation())) { newLocalGeom.setLocation(newGeomLocation); }

		newLocalGeom.setAgent(this);
		final IEnvelope previous = GamaEnvelopeFactory.of(geometry);
		geometry.setGeometry(newLocalGeom);

		topology.updateAgent(previous, this);

		// update micro-agents' locations accordingly

		// TODO DOES NOT WORK FOR THE MOMENT
		// for ( final IPopulation pop : getMicroPopulations() ) {
		// pop.hostChangesShape();
		// }

		notifyVarValueChange(IKeyword.SHAPE, newLocalGeom);
	}

	@Override
	public String getName() {
		if (name == null) { name = getSpeciesName() + getIndex(); }
		if (dead()) return name + " (dead)";
		return name;
	}

	@Override
	public void setName(final String name) {
		this.name = name;
		notifyVarValueChange(IKeyword.NAME, name);
	}

	@SuppressWarnings ({ "rawtypes", "unchecked" })
	@Override
	public IPoint setLocation(final IScope scope, final IPoint point) {
		if (point == null || dead() || this.getSpecies().isGrid()) return getLocation();
		if (!Double.isFinite(point.getX() + point.getY() + (Double.isNaN(point.getZ()) ? 0 : point.getZ())))
			throw GamaRuntimeException.error("Invalid location " + point + " for " + getName()
					+ ": coordinates must be finite numbers (not #nan or infinite)", scope);
		IPoint newLocation = point.copy(scope);
		final ITopology topology = getTopology();
		if (topology == null) return getLocation();
		newLocation = topology.normalizeLocation(scope, newLocation, false);

		if (geometry == null || geometry.getInnerGeometry() == null) {
			setGeometry(GamaShapeFactory.buildPoint(newLocation));
		} else {
			final IPoint previousPoint = geometry.getLocation();
			if (newLocation.equals(previousPoint)) return newLocation;
			final IEnvelope previous = geometry.getEnvelope();
			geometry.setLocation(newLocation);
			topology.updateAgent(previous, this);

			// update micro-agents' locations accordingly
			// for ( final IPopulation pop : getMicroPopulations() ) {
			// // FIXME DOES NOT WORK FOR THE MOMENT
			// pop.hostChangesShape();
			// }
		}
		if (hasAttachedGraph) {
			final IGraph<IShape, Object> graph = (IGraph) getAttribute("attached_graph");
			if (graph != null) {
				final Set<Object> edgesToModify = graph.edgesOf(this);
				for (final Object obj : edgesToModify) {
					if (obj instanceof IAgent) {
						final IShape ext1 = graph.getEdgeSource(obj);
						final IShape ext2 = graph.getEdgeTarget(obj);
						((IAgent) obj).setGeometry(GamaShapeFactory.buildLine(ext1.getLocation(), ext2.getLocation()));
					}
				}
			}
		}
		if (!(population instanceof gama.core.population.AbstractPopulation<?> ap) || ap.hasLocationListener()) {
			notifyVarValueChange(scope, IKeyword.LOCATION, newLocation);
		}
		return newLocation;

	}

	@Override
	public IPoint getLocation(final IScope scope) {
		if (geometry == null || geometry.getInnerGeometry() == null) {
			final ITopology t = getTopology();
			final IPoint randomLocation = t == null ? null : t.getRandomLocation(scope);
			if (randomLocation == null) return null;
			setGeometry(GamaShapeFactory.buildPoint(randomLocation));
			return randomLocation;
		}
		return geometry.getLocation();
	}

	/**
	 * Checks if is instance of.
	 *
	 * @param <T>
	 *            the generic type
	 * @param s
	 *            the s
	 * @param direct
	 *            the direct
	 * @return true, if is instance of
	 */
	@Override
	public <T extends IClass> boolean isInstanceOf(final T s, final boolean direct) {
		// TODO and direct ?
		if (IKeyword.AGENT.equals(s.getName())) return true;
		final ISpecies species = getSpecies();
		if (species == s) return true;
		if (!direct) return species.extendsClassOrSpecies(s);
		return false;
	}

	/**
	 * During the call to init, the agent will search for the action named _init_ and execute it. Its default
	 * implementation is provided in this class as well (equivalent to a super.init())
	 *
	 * @see GamlAgent#_init_()
	 * @see gama.api.runtime.IStepable#step(gama.api.runtime.scope.IScope)
	 * @warning This method should NOT be overriden (except for some rare occasions like in SimulationAgent). Always
	 *          override _init_(IScope) instead.
	 */
	@Override
	public boolean init(final IScope scope) {
		if (!getPopulation().isInitOverriden()) {
			_init_(scope);
		} else {
			scope.execute(getSpecies().getAction(ISpecies.initActionName), this, null);
		}
		return !scope.interrupted();
	}

	/**
	 * During the call to doStep(), the agent will search for the action named _step_ and execute it. Its default
	 * implementation is provided in this class as well (equivalent to a super.doStep());
	 *
	 * @see GamlAgent#_step_()
	 * @see gama.api.runtime.IStepable#step(gama.api.runtime.scope.IScope)
	 * @warning This method should NOT be overridden (except for some rare occasions like in SimulationAgent). Always
	 *          override _step_(IScope) instead.
	 */
	/** Returns this agent's current slot inside its owning {@code GamaPopulation}, or {@code -1} if unindexed. */
	public int getPopulationSlot() { return populationSlot; }

	/** Updates this agent's slot inside its owning {@code GamaPopulation} (caller holds population monitor). */
	public void setPopulationSlot(final int slot) { this.populationSlot = slot; }

	public boolean doStep(final IScope scope) {
		if (!getPopulation().isStepOverriden()) {
			_step_(scope);
			return !scope.interrupted();
		}
		return scope.executePassed(getSpecies().getAction(ISpecies.stepActionName), this, null);
	}

	/**
	 * The default init of agents consists in calling the super implementation of init() in order to realize the default
	 * init sequence
	 *
	 * @param scope
	 * @return
	 */
	@action (
			name = ISpecies.initActionName)
	public void _init_(final IScope scope) {
		if (getSpecies().getArchitecture().init(scope)) { initSubPopulations(scope); }
	}

	/**
	 * The default step of agents consists in calling the super implementation of step() in order to realize the default
	 * step sequence
	 *
	 * TODO verify this sequence as _step_() is NEVER called (only from GAML if done explicitly)
	 *
	 * @param scope
	 * @return
	 */
	@action (
			name = ISpecies.stepActionName)
	public Object _step_(final IScope scope) {
		return scope.executePassed(getSpecies().getArchitecture(), this, null) && stepSubPopulations(scope);
	}

	@Override
	public final int hashCode() {
		return hashCode;
	}

	@Override
	public void updateWith(final IScope scope, final ISerialisedAgent sa) {
		// Update attributes
		final Map<String, Object> mapAttr = sa.attributes();
		for (final Entry<String, Object> attr : mapAttr.entrySet()) {
			this.setDirectVarValue(scope, attr.getKey(), attr.getValue());
		}
	}

	/**
	 * Method get()
	 *
	 * @see gama.core.util.IContainer.Addressable#get(gama.core.runtime.IScope, java.lang.Object)
	 */
	@Override
	public Object get(final IScope scope, final String index) throws GamaRuntimeException {
		if (getPopulation().hasVar(index)) return scope.getAgentVarValue(this, index);
		return getAttribute(index);
	}

	/**
	 * Method getFromIndicesList()
	 *
	 * @see gama.core.util.IContainer.Addressable#getFromIndicesList(gama.core.runtime.IScope, gama.core.util.IList)
	 */
	@Override
	public Object getFromIndicesList(final IScope scope, final IList<String> indices) throws GamaRuntimeException {
		if (indices == null || indices.isEmpty()) return null;
		return get(scope, indices.firstValue(scope));
	}

	/**
	 * Gets the gaml type.
	 *
	 * @author Alexis Drogoul (alexis.drogoul@ird.fr)
	 * @return the gaml type
	 * @date 17 sept. 2023
	 */
	@Override
	public IType<?> getGamlType() { return getScope().getType(getSpeciesName()); }

	/**
	 * Gets the geometrical type.
	 *
	 * @author Alexis Drogoul (alexis.drogoul@ird.fr)
	 * @return the geometrical type
	 * @date 17 sept. 2023
	 */
	@Override
	public Type getGeometricalType() { return getGeometry().getGeometricalType(); }

	/**
	 * GAML actions
	 */

	@action (
			name = "debug",
			args = { @arg (
					name = "message",
					type = IType.STRING,
					doc = @doc ("The message to display.")),
					@arg (
							name = "separator",
							type = IType.STRING,
							optional = true,
							doc = @doc ("The string to place between the message and the sender. By default a new line.")),
					@arg (
							name = "end",
							type = IType.STRING,
							optional = true,
							doc = @doc ("The string to append at the end. By default a new line.")),

			})
	public final Object primDebug(final IScope scope) throws GamaRuntimeException {
		final String message = (String) scope.getArg("message", IType.STRING);
		final String end = scope.getTypedArgIfExists("end", IType.STRING, StringUtils.LN);
		final String separator = scope.getTypedArgIfExists("separator", IType.STRING, StringUtils.LN);
		scope.getGui().getConsole().debugConsole(scope.getClock().getCycle(),
				message + separator + "sender: " + GamaMapFactory.castToMap(scope, this) + end, scope.getRoot());
		return message;
	}

	@Override
	@action (
			name = "die",
			doc = @doc ("Kills the agent and disposes of it. Once dead, the agent cannot behave anymore"))

	public Object primDie(final IScope scope) throws GamaRuntimeException {
		if (!dying) {
			dying = true;
			getSpecies().getArchitecture().abort(scope);
			scope.setDeathStatus();
			dispose();
		}
		return null;
	}

	/**
	 * Prim tell.
	 *
	 * @param scope
	 *            the scope
	 * @return the object
	 * @throws GamaRuntimeException
	 *             the gama runtime exception
	 */
	@action (
			name = "tell",
			args = { @arg (
					name = "msg",
					type = IType.STRING,
					doc = @doc ("The message to display")),
					@arg (
							name = "add_name",
							optional = true,
							type = IType.BOOL,
							doc = @doc ("Should the name of the agent that uses the action be displayed?")) })
	public final Object primTell(final IScope scope) throws GamaRuntimeException {
		boolean addName = !scope.hasArg("add_name") || Cast.asBool(scope, scope.getArg("add_name", IType.BOOL));
		final String s = (addName ? getName() + " says : " : "") + scope.getArg("msg", IType.STRING);
		scope.getGui().getDialogFactory().inform(scope, s);
		return s;
	}

	/**
	 * Prim error.
	 *
	 * @param scope
	 *            the scope
	 * @return the object
	 * @throws GamaRuntimeException
	 *             the gama runtime exception
	 */
	@action (
			name = IKeyword.ERROR,
			args = { @arg (
					name = "message",
					type = IType.STRING,
					doc = @doc ("The message to display")) })
	public final Object primError(final IScope scope) throws GamaRuntimeException {
		final String error = (String) scope.getArg("message", IType.STRING);
		scope.getGui().getDialogFactory().error(scope, error);
		return error;
	}

	/**
	 * Gets the scope.
	 *
	 * @author Alexis Drogoul (alexis.drogoul@ird.fr)
	 * @return the scope
	 * @date 17 sept. 2023
	 */
	@Override
	public IScope getScope() {
		final IMacroAgent a = getHost();
		if (a == null) return null;
		return a.getScope();
	}

	@Override
	public boolean isInstanceOf(final String skill, final boolean direct) {
		return getSpecies().implementsSkill(skill);
	}

	/**
	 * Method getPopulationFor()
	 *
	 * @see gama.core.metamodel.agent.IAgent#getPopulationFor(gama.gaml.species.ISpecies)
	 */
	@Override
	public IPopulation<? extends IAgent> getPopulationFor(final ISpecies microSpecies) {
		IPopulation<? extends IAgent> pop = getPopulationFor(microSpecies.getName());
		if (pop == null) {
			final IModelDescription micro = microSpecies.getDescription().getModelDescription();
			final IModelDescription main = this.getModel().getDescription();
			if (main.getMicroModel(micro.getMicroAlias()) != null && getHost() != null) {
				pop = getHost().getExternMicroPopulationFor(micro.getMicroAlias() + "." + microSpecies.getName());
				if (pop == null) { pop = macroModelToMicroSpecies(microSpecies, micro); }
			}
		}

		return pop;
	}

	/**
	 * @param microSpecies
	 * @param micro
	 * @return
	 */
	private IPopulation<? extends IAgent> macroModelToMicroSpecies(final ISpecies microSpecies,
			final IModelDescription micro) {
		for (String expName : micro.getExperimentNames()) {
			var microExperimentPop = getHost().getMicroPopulation(micro.getMicroAlias() + "." + expName);
			if (microExperimentPop != null) {
				IScope scope = getScope();
				IPopulation.Experiment microExpPopulation =
						(IPopulation.Experiment) microExperimentPop.getPopulation(scope);
				IExperimentAgent microExperimentAgent0 = microExpPopulation.firstValue(scope);
				IPopulation.Simulation microSimulationPopulation0 = microExperimentAgent0.getSimulationPopulation();
				ISimulationAgent microSimulationAgent0 = microSimulationPopulation0.firstValue(scope);
				IPopulation<? extends IAgent> microPop = microSimulationAgent0.getMicroPopulation(microSpecies);
				return microPop;
			}
		}
		return null;
	}

	/**
	 * Method getPopulationFor()
	 *
	 * @see gama.core.metamodel.agent.IAgent#getPopulationFor(java.lang.String)
	 */
	@Override
	public IPopulation<? extends IAgent> getPopulationFor(final String speciesName) {
		final IMacroAgent a = getHost();
		if (a == null) return null;
		return a.getPopulationFor(speciesName);
	}

	@Override
	public ISpecies getSpecies() { return getPopulation().getSpecies(); }

	@Override
	public Object getDirectVarValue(final IScope scope, final String n) throws GamaRuntimeException {
		final IVariable var = getPopulation().getVar(n);
		if (var != null) return var.value(scope, this);
		final IMacroAgent host = this.getHost();
		if (host != null) {
			final IVariable varOfHost = host.getPopulation().getVar(n);
			if (varOfHost != null) return varOfHost.value(scope, host);
		}
		return null;
	}

	@Override
	public void setDirectVarValue(final IScope scope, final String s, final Object v) throws GamaRuntimeException {
		final IVariable var = getPopulation().getVar(s);
		if (var != null) {
			var.setVal(scope, this, v);
		} else {
			final IAgent host = this.getHost();
			if (host != null) {
				final IVariable varOfHost = host.getPopulation().getVar(s);
				if (varOfHost != null) { varOfHost.setVal(scope, host, v); }
			}
		}
	}

	/**
	 * Gets the macro agents.
	 *
	 * @return the macro agents
	 */
	public List<IAgent> getMacroAgents() {
		final List<IAgent> retVal = GamaListFactory.create(Types.AGENT);
		IAgent currentMacro = this.getHost();
		while (currentMacro != null) {
			retVal.add(currentMacro);
			currentMacro = currentMacro.getHost();
		}
		return retVal;
	}

	@Override
	public IModelSpecies getModel() {
		final IMacroAgent a = getHost();
		if (a == null) return GAMA.getModel();
		return a.getModel();
	}

	@Override
	public boolean dead() {
		return dead;
	}

	@Override
	public IMacroAgent getHost() { return getPopulation().getHost(); }

	@Override
	public void setHost(final IMacroAgent macroAgent) {}

	@Override
	public IExecutionResult schedule(final IScope scope) {
		if (!dead()) return scope.init(this);
		return IExecutionResult.PASSED;
	}

	@Override
	public final int getIndex() { return index; }

	/**
	 * Step sub populations.
	 *
	 * @param scope
	 *            the scope
	 * @return true, if successful
	 */
	protected boolean stepSubPopulations(final IScope scope) {
		return true;
	}

	/**
	 * This method contains everything to do *after* the actual step of the agent has been done. Only called if the
	 * doStep() method has been successful.
	 *
	 * @param scope
	 */
	protected void postStep(final IScope scope) {}

	@Override
	public ITopology getTopology() { return getPopulation().getTopology(); }

	@SuppressWarnings ("unchecked")
	@Override
	public IList<IAgent> getPeers() throws GamaRuntimeException {
		if (getHost() == null) return GamaListFactory.getEmptyList();
		final IPopulation<? extends IAgent> pop = getHost().getPopulationFor(this.getSpecies());
		if (pop != null) {
			final IScope scope = getScope();
			final IList<IAgent> retVal =
					GamaListFactory.<IAgent> createWithoutCasting(scope.getType(getSpeciesName()), (List<IAgent>) pop);
			retVal.remove(this);
			return retVal;
		}
		return GamaListFactory.getEmptyList();
	}

	/**
	 * Method called repetitively by the simulation engine. Should not be redefined except in rare cases (like special
	 * forms of experiments, which need to define their own sequence)
	 */
	@Override
	public boolean step(final IScope scope) throws GamaRuntimeException {
		boolean result = false;
		try {
			result = preStep(scope) && doStep(scope);
			return result;
		} finally {
			if (result) { postStep(scope); }
		}
	}

	/**
	 * This method contains everything to do *before* the actual step is done (runs of reflexes, etc.). The basis
	 * consists in updating the variables.
	 *
	 * @param scope
	 *            the scope in which the agent is asked to do the preStep()
	 * @return r
	 */
	protected boolean preStep(final IScope scope) {
		if (!getPopulation().hasUpdatableVariables()) return true;
		return scope.update(this).passed();
	}

	/**
	 * Inits the sub populations.
	 *
	 * @param scope
	 *            the scope
	 * @return true, if successful
	 */
	protected boolean initSubPopulations(final IScope scope) {
		return true;
	}

	@Override
	public String toString() {
		return getName();
	}

	/**
	 * Gets the attributes of the agents. Avoids possible double initialisation
	 *
	 * @author Alexis Drogoul (alexis.drogoul@ird.fr)
	 * @return the attributes
	 * @date 17 sept. 2023
	 */
	@Override
	public IMap<String, Object> getAttributes(final boolean createIfNeeded) {
		IMap<String, Object> att = attributes;
		if (createIfNeeded && att == null) {
			att = GamaMapFactory.create(Types.STRING, Types.NO_TYPE);
			if (!ATTRIBUTES_HANDLE.compareAndSet(this, null, att)) { att = attributes; }
		}
		return att;
	}

	@Override
	public Object getAttribute(final String key, final Object defaultValue) {
		if (getClass() != MinimalAgent.class && getClass() != GamlAgent.class)
			return IAgent.super.getAttribute(key, defaultValue);
		final IMap<String, Object> att = getAttributes(false);
		return att == null ? defaultValue : att.getOrDefault(key, defaultValue);
	}

	@Override
	public void setAttribute(final String key, final Object value) {
		if ("attached_graph".equals(key)) { hasAttachedGraph = value != null; }
		IAgent.super.setAttribute(key, value);
	}

	/**
	 * Compare to.
	 *
	 * @author Alexis Drogoul (alexis.drogoul@ird.fr)
	 * @param o
	 *            the o
	 * @return the int
	 * @date 17 sept. 2023
	 */
	@Override
	public int compareTo(final IAgent o) {
		return Ints.compare(getIndex(), o.getIndex());
	}

	/**
	 * String value.
	 *
	 * @author Alexis Drogoul (alexis.drogoul@ird.fr)
	 * @param scope
	 *            the scope
	 * @return the string
	 * @throws GamaRuntimeException
	 *             the gama runtime exception
	 * @date 17 sept. 2023
	 */
	@Override
	public String stringValue(final IScope scope) throws GamaRuntimeException {
		return serializeToGaml(true);
	}

	/**
	 * Copy. Agents cannot be copied; calling copy on an agent returns the agent itself. To duplicate an agent, use the
	 * {@code create} statement instead (e.g. {@code create species_of(agent) from: agent;}).
	 *
	 * @author Alexis Drogoul (alexis.drogoul@ird.fr)
	 * @param scope
	 *            the scope
	 * @return the i shape
	 * @throws GamaRuntimeException
	 *             the gama runtime exception
	 * @date 17 sept. 2023
	 */
	@Override
	public IShape copy(final IScope scope) throws GamaRuntimeException {
		return this;
	}

	/**
	 * Serialize.
	 *
	 * @author Alexis Drogoul (alexis.drogoul@ird.fr)
	 * @param includingBuiltIn
	 *            the including built in
	 * @return the string
	 * @date 17 sept. 2023
	 */
	@Override
	public String serializeToGaml(final boolean includingBuiltIn) {
		final StringBuilder sb = new StringBuilder(30);
		// AD. See issue #3053
		sb.append(getSpeciesName()).append('(').append(getIndex()).append(')');
		if (dead()) { sb.append(" /* dead */"); }
		return sb.toString();
	}

	/**
	 * Gets the agent.
	 *
	 * @author Alexis Drogoul (alexis.drogoul@ird.fr)
	 * @return the agent
	 * @date 17 sept. 2023
	 */
	@Override
	public IAgent getAgent() { return this; }

	/**
	 * Sets the agent.
	 *
	 * @author Alexis Drogoul (alexis.drogoul@ird.fr)
	 * @param agent
	 *            the new agent
	 * @date 17 sept. 2023
	 */
	@Override
	public void setAgent(final IAgent agent) {}

	/**
	 * Dispose.
	 *
	 * @author Alexis Drogoul (alexis.drogoul@ird.fr)
	 * @date 17 sept. 2023
	 */
	@Override
	public void dispose() {
		if (dead) return;
		dead = true;
		CommandProcessManager.dispose(this);
		final IPopulation<? extends IAgent> p = getPopulation();
		// if (p != null) { p.removeValue(null, this); }
		if (p != null && !p.isDisposing()) { p.removeValue(null, this); }
		final IShape s = getGeometry();
		if (s != null) { s.dispose(); }
		@SuppressWarnings ("unchecked")
		final IMap<String, Object> attrs = (IMap<String, Object>) ATTRIBUTES_HANDLE.getAndSet(this, null);
		if (attrs != null) { attrs.clear(); }
		BufferingUtils.getInstance().flushSaveFilesOfAgent(this);
		BufferingUtils.getInstance().flushWriteOfAgent(this);
	}

	@Override
	public IShape translatedTo(final IScope scope, final IPoint absoluteLocation) {
		this.setLocation(absoluteLocation);
		return this;
	}

	@Override
	public IType<?> computeRuntimeType(final IScope scope) {
		return scope.getType(getSpeciesName());
	}

	@Override
	public IJsonValue serializeToJson(final IJson json) {
		AgentReference ar = AgentReference.of(this);
		json.addRef(ar.toString(), () -> SerialisedAgent.of(this, false));
		return json.valueOf(ar);
	}
}
