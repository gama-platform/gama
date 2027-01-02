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

import java.util.Arrays;
import java.util.List;
import java.util.Map;
import java.util.Map.Entry;
import java.util.Objects;
import java.util.Set;
import java.util.concurrent.atomic.AtomicReference;

import com.google.common.primitives.Ints;

import gama.annotations.action;
import gama.annotations.doc;
import gama.annotations.optional;
import gama.annotations.species;
import gama.annotations.constants.IKeyword;
import gama.api.GAMA;
import gama.api.compilation.descriptions.IModelDescription;
import gama.api.exceptions.GamaRuntimeException;
import gama.api.gaml.symbols.IVariable;
import gama.api.gaml.types.IType;
import gama.api.gaml.types.Types;
import gama.api.kernel.agent.AgentReference;
import gama.api.kernel.agent.IAgent;
import gama.api.kernel.agent.IMacroAgent;
import gama.api.kernel.agent.IPopulation;
import gama.api.kernel.object.AttributeLayout;
import gama.api.kernel.object.AttributeStorageDiagnostics;
import gama.api.kernel.object.IClass;
import gama.api.kernel.object.SlottedAttributesMap;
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
import gama.api.utils.interfaces.IAttributed;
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

	/**
	 * Direct O(1) slot index inside {@link gama.core.population.GamaPopulation} (avoids IdentityHashMap + Integer
	 * boxing).
	 */
	private int populationSlot = -1;

	/** The dead. */
	protected volatile boolean dead = false;

	/** The dying. */
	protected volatile boolean dying = false;

	/** The attributes (volatile + VarHandle eliminates 16B AtomicReference wrapper and pointer chase per agent). */
	protected volatile IMap<String, Object> attributes;

	/**
	 * Slotted attribute storage (see {@link AttributeLayout}). The layout is the one of the species or class at
	 * creation time. Each array holds the values of one slot kind and is {@code null} when the layout has no slot of
	 * that kind, or when a generated subclass stores the slots as Java fields instead. {@code initMask} holds the
	 * initialization bits of the first 64 slots and {@code extraInitMask} those of the following ones.
	 */
	private final AttributeLayout attributeLayout;
	private final int[] intSlots;
	private final double[] doubleSlots;
	private final boolean[] boolSlots;
	private final Object[] objSlots;
	private long initMask;
	private final long[] extraInitMask;

	private static final java.lang.invoke.VarHandle ATTRIBUTES_HANDLE;

	static {
		try {
			ATTRIBUTES_HANDLE =
					java.lang.invoke.MethodHandles.lookup().findVarHandle(MinimalAgent.class, "attributes", IMap.class);
		} catch (final ReflectiveOperationException e) {
			throw new ExceptionInInitializerError(e);
		}
	}

	/** The population that this agent belongs to. */
	protected final IPopulation<? extends IAgent> population;

	/**
	 * The species of {@link #population}, cached at construction. A population's species is immutable (an agent can
	 * never be moved to another species), and {@code getSpecies()} is on hot paths (every move, spatial index
	 * update, type test), so the two dereferences and indirection per call are avoided here.
	 */
	protected final ISpecies species;

	/**
	 * Lazily resolved host and scope, cached because {@code getHost()} ({@code getPopulation().getHost()}) and
	 * {@code getScope()} sit on hot paths (global reads/writes, spatial queries, simulation access). A population's
	 * host is stable for the agents' lifetime, except when the population is re-hosted as a whole (nested experiment
	 * creation, see {@code CreateStatement.createAgents}): {@code AbstractPopulation.setHost} then notifies its
	 * agents through {@link #setHost(IMacroAgent)} so these caches cannot go stale. A host agent's own scope is final,
	 * so caching it together with the host is safe.
	 */
	private transient IMacroAgent cachedHost;
	private transient IScope cachedScope;

	/** The name. */
	protected String name;

	/** The geometry (may be {@code null} on lazy analytical grid agents until materialized via {@link #getGeometry}). */
	protected volatile IShape geometry;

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
	 * Constructor for generated species subclasses that store slotted attributes as inline Java fields instead of
	 * allocating backing slot arrays.
	 */
	protected MinimalAgent(final IPopulation<? extends IAgent> s, final int index, final boolean allocateSlotArrays) {
		this(s, index, Objects.hash(s, index), GamaShapeFactory.create(), allocateSlotArrays);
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
		this(population, index, Objects.hash(population, index), geometry, true);
	}

	/**
	 * Geometry constructor for generated species subclasses that store slotted attributes as inline Java fields.
	 */
	protected MinimalAgent(final IPopulation<? extends IAgent> population, final int index, final IShape geometry,
			final boolean allocateSlotArrays) {
		this(population, index, Objects.hash(population, index), geometry, allocateSlotArrays);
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
			final IShape geometry, final boolean allocateSlotArrays) {
		this.index = index;
		this.population = population;
		this.species = population != null ? population.getSpecies() : null;
		this.hashCode = hashcode;
		this.geometry = geometry;
		final AttributeLayout layout = this.species != null ? this.species.getAttributeLayout() : AttributeLayout.EMPTY;
		this.attributeLayout = layout;
		if (allocateSlotArrays) {
			this.intSlots = layout.intCount() > 0 ? new int[layout.intCount()] : null;
			this.doubleSlots = layout.doubleCount() > 0 ? new double[layout.doubleCount()] : null;
			this.boolSlots = layout.boolCount() > 0 ? new boolean[layout.boolCount()] : null;
			this.objSlots = layout.objCount() > 0 ? new Object[layout.objCount()] : null;
		} else {
			this.intSlots = null;
			this.doubleSlots = null;
			this.boolSlots = null;
			this.objSlots = null;
		}
		this.extraInitMask = layout.totalCount() > 64 ? new long[(layout.totalCount() - 1) >>> 6] : null;
		if (geometry != null) { geometry.setAgent(this); }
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
		if (newGeometry == geometry || newGeometry == null || !newGeometry.hasGeometry() || dead()
				|| this.getSpecies().isGrid() && ((GamlSpecies) this.getSpecies()).belongsToAMicroModel())
			return;

		final ITopology topology = getTopology();
		if (topology == null) return;
		final IPoint newGeomLocation = newGeometry.getLocation().copy(scope);

		// if the old geometry is "shared" with another agent, we create a new
		// one. otherwise, we use it directly (wrapping bare IPoint so agent ownership is preserved).
		final IAgent other = newGeometry.getAgent();
		IShape newLocalGeom;
		if (newGeometry instanceof IPoint pt) {
			newLocalGeom = GamaShapeFactory.buildPoint(pt);
		} else if (other == null) {
			newLocalGeom = newGeometry;
		} else {
			// If the agent is different, we do not copy the attributes present in the shape passed as argument (see
			// Issue #2053).
			newLocalGeom = newGeometry.copy(scope);
			newLocalGeom.copyShapeAttributesFrom(newGeometry);
		}
		// topology.normalizeLocation(newGeomLocation, false);

		if (!newGeomLocation.equals(newLocalGeom.getLocation())) { newLocalGeom.setLocation(newGeomLocation); }

		newLocalGeom.setAgent(this);
		final IShape currentGeom = getGeometry(scope);
		final IEnvelope previous = currentGeom == null || !currentGeom.hasGeometry() ? GamaEnvelopeFactory.EMPTY
				: currentGeom.getEnvelope();
		if (currentGeom != null && currentGeom != newLocalGeom) {
			// Preserve any existing custom attributes carried by the previous shape when replacing this.geometry
			// directly (avoids forcing lazy subclasses through currentGeom.setGeometry(newLocalGeom)).
			final var oldAttrs = currentGeom.getAttributes(false);
			if (oldAttrs != null && !oldAttrs.isEmpty()) {
				final var newAttrs = newLocalGeom.getAttributes(true);
				oldAttrs.forEach((k, v) -> newAttrs.putIfAbsent(k, v));
			}
			currentGeom.setAgent(null);
		}
		this.geometry = newLocalGeom;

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

		if (geometry == null || !geometry.hasGeometry()) {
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
			final IGraph<IShape, Object> graph = (IGraph) getAttribute(scope, "attached_graph");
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
		if (geometry == null || !geometry.hasGeometry()) {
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
	public int getPopulationSlot() {
		return populationSlot;
	}

	/** Updates this agent's slot inside its owning {@code GamaPopulation} (caller holds population monitor). */
	public void setPopulationSlot(final int slot) {
		this.populationSlot = slot;
	}

	@Override
	public boolean hasStandardStep() {
		final Class<?> c = getClass();
		if (c == MinimalAgent.class || c == GamlAgent.class) return true;
		if (c.isHidden()) {
			final Class<?> sup = c.getSuperclass();
			return sup == MinimalAgent.class || sup == GamlAgent.class;
		}
		return false;
	}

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
			this.setAttribute(scope, attr.getKey(), attr.getValue());
		}
	}

	/**
	 * Method get()
	 *
	 * @see gama.core.util.IContainer.Addressable#get(gama.core.runtime.IScope, java.lang.Object)
	 */
	@Override
	public Object get(final IScope scope, final String index) throws GamaRuntimeException {
		// As in GAML, the declared attributes of a dead agent are read as nil
		if (dead() && getPopulation().hasVar(index)) return null;
		return getAttribute(scope, index);
	}

	/**
	 * Method getFromIndicesList()
	 *
	 * @see gama.core.util.IContainer.Addressable#getFromIndicesList(gama.core.runtime.IScope, gama.core.util.IList)
	 */
	@Override
	public Object getFromIndicesList(final IScope scope, final IList<String> indices) throws GamaRuntimeException {
		if (indices == null || indices.isEmpty()) return null;
		final String key = indices.firstValue(scope);
		// GAML agent[key] does not see internal %%name%% state (see IAttributed.isInternalName)
		if (IAttributed.isInternalName(key)) return null;
		return get(scope, key);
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
			name = "debug")
	public final Object primDebug(final IScope scope,
			@doc ("The message to display.") final String message,
			@doc ("The string to place between the message and the sender. By default a new line.") @optional final String separator,
			@doc ("The string to append at the end. By default a new line.") @optional final String end)
			throws GamaRuntimeException {
		// separator and end default to a new line when the optional arguments are omitted
		final String endStr = end == null ? StringUtils.LN : end;
		final String separatorStr = separator == null ? StringUtils.LN : separator;
		scope.getGui().getConsole().debugConsole(scope.getClock().getCycle(),
				message + separatorStr + "sender: " + GamaMapFactory.castToMap(scope, this) + endStr, scope.getRoot());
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
	 * @param msg
	 *            the message to display
	 * @param add_name
	 *            whether the name of the agent that uses the action should be displayed
	 * @return the object
	 * @throws GamaRuntimeException
	 *             the gama runtime exception
	 */
	@action (
			name = "tell")
	public final Object primTell(final IScope scope,
			@doc ("The message to display") final String msg,
			@doc ("Should the name of the agent that uses the action be displayed?") @optional final Boolean add_name)
			throws GamaRuntimeException {
		// add_name defaults to true when the optional argument is omitted
		final boolean addName = add_name == null || add_name;
		final String s = (addName ? getName() + " says : " : "") + msg;
		scope.getGui().getDialogFactory().inform(scope, s);
		return s;
	}

	/**
	 * Prim error.
	 *
	 * @param scope
	 *            the scope
	 * @param message
	 *            the message to display
	 * @return the object
	 * @throws GamaRuntimeException
	 *             the gama runtime exception
	 */
	@action (
			name = IKeyword.ERROR)
	public final Object primError(final IScope scope, @doc ("The message to display") final String message)
			throws GamaRuntimeException {
		scope.getGui().getDialogFactory().error(scope, message);
		return message;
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
		IScope scope = cachedScope;
		if (scope == null) {
			final IMacroAgent a = getHost();
			if (a == null) return null;
			scope = a.getScope();
			cachedScope = scope;
		}
		return scope;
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
	public ISpecies getSpecies() { return species; }

	@Override
	@Deprecated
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
	@Deprecated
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
	public IMacroAgent getHost() {
		IMacroAgent host = cachedHost;
		if (host == null) {
			host = getPopulation().getHost();
			cachedHost = host;
		}
		return host;
	}

	/**
	 * Cache-update channel (previously a no-op with no callers): {@code AbstractPopulation.setHost} notifies its
	 * resident agents when a population is re-hosted (nested experiment creation), so the cached host/scope are
	 * refreshed here instead of going stale.
	 */
	@Override
	public void setHost(final IMacroAgent macroAgent) {
		cachedHost = macroAgent;
		cachedScope = macroAgent != null ? macroAgent.getScope() : null;
	}

	@Override
	public ISimulationAgent getSimulation() {
		// Same resolution as the IAgent default, but through the cached host.
		return getHost().getSimulation();
	}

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

	/** Sets the initialization bit of a slot; used by the slot setters and by generated subclasses. */
	protected void markSlotInitialized(final int bitIndex) {
		if (bitIndex < 64) {
			final long bit = 1L << bitIndex;
			if ((initMask & bit) == 0L) { initMask |= bit; }
		} else {
			final int word = (bitIndex >>> 6) - 1;
			final long bit = 1L << (bitIndex & 63);
			if ((extraInitMask[word] & bit) == 0L) { extraInitMask[word] |= bit; }
		}
	}

	/** Clears the initialization bit of a slot without touching its value. */
	protected void clearSlotBit(final int bitIndex) {
		if (bitIndex < 64) {
			initMask &= ~(1L << bitIndex);
		} else {
			extraInitMask[(bitIndex >>> 6) - 1] &= ~(1L << (bitIndex & 63));
		}
	}

	protected boolean hasAnyInitializedSlot() {
		if (initMask != 0L) return true;
		if (extraInitMask != null) { for (final long w : extraInitMask) { if (w != 0L) return true; } }
		return false;
	}

	@Override
	public AttributeLayout getAttributeLayout() { return attributeLayout; }

	@Override
	public boolean hasSlottedStorage() {
		return !attributeLayout.isEmpty();
	}

	@Override
	public boolean isSlotInitialized(final int bitIndex) {
		if (bitIndex < 64) return (initMask & (1L << bitIndex)) != 0L;
		return extraInitMask != null && (extraInitMask[(bitIndex >>> 6) - 1] & (1L << (bitIndex & 63))) != 0L;
	}

	@Override
	public int getIntSlot(final int idx) {
		return intSlots[idx];
	}

	@Override
	public void setIntSlot(final int idx, final int bitIndex, final int value) {
		intSlots[idx] = value;
		markSlotInitialized(bitIndex);
	}

	@Override
	public double getDoubleSlot(final int idx) {
		return doubleSlots[idx];
	}

	@Override
	public void setDoubleSlot(final int idx, final int bitIndex, final double value) {
		doubleSlots[idx] = value;
		markSlotInitialized(bitIndex);
	}

	@Override
	public boolean getBoolSlot(final int idx) {
		return boolSlots[idx];
	}

	@Override
	public void setBoolSlot(final int idx, final int bitIndex, final boolean value) {
		boolSlots[idx] = value;
		markSlotInitialized(bitIndex);
	}

	@Override
	public Object getObjSlot(final int idx) {
		return objSlots[idx];
	}

	@Override
	public void setObjSlot(final int idx, final int bitIndex, final Object value) {
		objSlots[idx] = value;
		markSlotInitialized(bitIndex);
	}

	@Override
	public void clearSlot(final AttributeLayout.Slot slot) {
		clearSlotBit(slot.bitIndex());
		if (slot.kind() == AttributeLayout.SLOT_OBJECT) { objSlots[slot.typedIndex()] = null; }
	}

	@Override
	public IMap<String, Object> getOverflowAttributes(final boolean createIfNeeded) {
		IMap<String, Object> att = attributes;
		if (createIfNeeded && att == null) {
			att = GamaMapFactory.create(Types.STRING, Types.NO_TYPE);
			if (!ATTRIBUTES_HANDLE.compareAndSet(this, null, att)) { att = attributes; }
		}
		return att;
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
		if (attributeLayout.isEmpty()) return getOverflowAttributes(createIfNeeded);
		if (!createIfNeeded && !hasAnyInitializedSlot() && attributes == null) return null;
		return GamaMapFactory.wrap(Types.STRING, Types.NO_TYPE, new SlottedAttributesMap(this));
	}

	@Override
	@Deprecated
	public Object getAttribute(final String key) {
		if (!attributeLayout.isEmpty()) {
			final AttributeLayout.Slot slot = attributeLayout.get(key);
			if (slot != null && isSlotInitialized(slot.bitIndex())) return getSlotBoxed(slot);
		}
		final IMap<String, Object> att = attributes;
		return att == null ? null : att.get(key);
	}

	@Override
	@Deprecated
	public Object getAttribute(final String key, final Object defaultValue) {
		if (!attributeLayout.isEmpty()) {
			final AttributeLayout.Slot slot = attributeLayout.get(key);
			if (slot != null && isSlotInitialized(slot.bitIndex())) return getSlotBoxed(slot);
		}
		final IMap<String, Object> att = attributes;
		return att == null ? defaultValue : att.getOrDefault(key, defaultValue);
	}

	@Override
	@Deprecated
	public boolean hasAttribute(final String key) {
		if (!attributeLayout.isEmpty()) {
			final AttributeLayout.Slot slot = attributeLayout.get(key);
			if (slot != null && isSlotInitialized(slot.bitIndex())) return true;
		}
		final IMap<String, Object> att = attributes;
		return att != null && att.containsKey(key);
	}

	@Override
	@Deprecated
	public void setAttribute(final String key, final Object value) {
		if ("attached_graph".equals(key)) { hasAttachedGraph = value != null; }
		if (!attributeLayout.isEmpty()) {
			final AttributeLayout.Slot slot = attributeLayout.get(key);
			if (slot != null) {
				switch (slot.kind()) {
					case AttributeLayout.SLOT_INT -> {
						if (value instanceof Integer i) {
							setIntSlot(slot.typedIndex(), slot.bitIndex(), i);
							return;
						}
					}
					case AttributeLayout.SLOT_DOUBLE -> {
						if (value instanceof Double d) {
							setDoubleSlot(slot.typedIndex(), slot.bitIndex(), d);
							return;
						}
					}
					case AttributeLayout.SLOT_BOOL -> {
						if (value instanceof Boolean b) {
							setBoolSlot(slot.typedIndex(), slot.bitIndex(), b);
							return;
						}
					}
					default -> {
						setObjSlot(slot.typedIndex(), slot.bitIndex(), value);
						return;
					}
				}
				// Uncoerced raw value placed before AttributeDeclaration coercion: hold in overflow until coerced.
				clearSlotBit(slot.bitIndex());
				getOverflowAttributes(true).put(key, value);
				return;
			}
		}
		getOverflowAttributes(true).put(key, value);
	}

	@Override
	public void forEachAttribute(final gama.api.utils.interfaces.BiConsumerWithPruning<String, Object> visitor) {
		if (visitor == null) return;
		if (!attributeLayout.isEmpty()) {
			final int total = attributeLayout.totalCount();
			for (int i = 0; i < total; i++) {
				final AttributeLayout.Slot slot = attributeLayout.getByBit(i);
				if (slot != null && isSlotInitialized(i)) {
					if (!visitor.process(slot.name(), getSlotBoxed(slot))) return;
				}
			}
		}
		final IMap<String, Object> att = attributes;
		if (att != null && !att.isEmpty()) {
			for (final Map.Entry<String, Object> entry : att.entrySet()) {
				if (!attributeLayout.isEmpty()) {
					final AttributeLayout.Slot slot = attributeLayout.get(entry.getKey());
					if (slot != null && isSlotInitialized(slot.bitIndex())) { continue; }
				}
				if (!visitor.process(entry.getKey(), entry.getValue())) return;
			}
		}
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
		// Observed before its storage is cleared below; off unless -Dgama.attributes.debug=true.
		if (AttributeStorageDiagnostics.ENABLED) { AttributeStorageDiagnostics.agentDisposed(this); }
		CommandProcessManager.dispose(this);
		final IPopulation<? extends IAgent> p = getPopulation();
		// if (p != null) { p.removeValue(null, this); }
		if (p != null && !p.isDisposing()) { p.removeValue(null, this); }
		final IShape s = this.geometry;
		if (s != null) { s.dispose(); }
		if (objSlots != null) {
			Arrays.fill(objSlots, null);
		} else if (attributeLayout != null && attributeLayout.objCount() > 0) {
			// Generated agent subclasses leave objSlots null and store references in inline _o* fields;
			// clear them via the virtual clearSlot() so retained dead agents do not pin object graphs.
			final int total = attributeLayout.totalCount();
			for (int i = 0; i < total; i++) {
				final AttributeLayout.Slot slot = attributeLayout.getByBit(i);
				if (slot != null && slot.kind() == AttributeLayout.SLOT_OBJECT) { clearSlot(slot); }
			}
		}
		initMask = 0L;
		if (extraInitMask != null) { Arrays.fill(extraInitMask, 0L); }
		@SuppressWarnings ("unchecked") final IMap<String, Object> attrs =
				(IMap<String, Object>) ATTRIBUTES_HANDLE.getAndSet(this, null);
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
