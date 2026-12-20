/*******************************************************************************************************
 *
 * AbstractPopulation.java, in gama.core, is part of the source code of the GAMA modeling and simulation platform
 * (v.2025-03).
 *
 * (c) 2007-2025 UMI 209 UMMISCO IRD/SU & Partners (IRIT, MIAT, ESPACE-DEV, CTU)
 *
 * Visit https://github.com/gama-platform/gama for license information and contacts.
 *
 ********************************************************************************************************/
package gama.core.population;

import static com.google.common.collect.Iterators.transform;

import java.util.ArrayList;
import java.util.Collection;
import java.util.Collections;
import java.util.Iterator;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.ListIterator;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.stream.Stream;

import org.jgrapht.graph.DirectedAcyclicGraph;

import com.google.common.base.Predicate;
import com.google.common.collect.Iterables;
import com.google.common.collect.Iterators;

import gama.annotations.constants.IKeyword;
import gama.api.GAMA;
import gama.api.compilation.acceleration.ExecutionAcceleration;
import gama.api.compilation.descriptions.IActionDescription;
import gama.api.compilation.descriptions.ITypeDescription;
import gama.api.compilation.descriptions.IVariableDescription;
import gama.api.exceptions.GamaRuntimeException;
import gama.api.gaml.expressions.IExpression;
import gama.api.gaml.statements.IStatement;
import gama.api.gaml.symbols.IVariable;
import gama.api.gaml.types.Cast;
import gama.api.gaml.types.IContainerType;
import gama.api.gaml.types.Types;
import gama.api.kernel.agent.IAgent;
import gama.api.kernel.agent.IMacroAgent;
import gama.api.kernel.agent.IPopulation;
import gama.api.kernel.species.ISpecies;
import gama.api.runtime.IExecutable;
import gama.api.runtime.scope.IScope;
import gama.api.types.geometry.IShape;
import gama.api.types.list.GamaListFactory;
import gama.api.types.list.IList;
import gama.api.types.misc.IContainer;
import gama.api.types.topology.ITopology;
import gama.api.utils.benchmark.StopWatch;
import gama.core.agent.GamlAgent;
import gama.core.agent.MinimalAgent;
import gama.core.topology.grid.GridPopulation;
import one.util.streamex.StreamEx;

/**
 * AbstractPopulation is the base class for all population types in GAMA.
 *
 * Interface hierarchy (direct + up to 2 levels up):
 *
 * <pre>
 * AbstractPopulation
 *  |-- IPopulation<T>
 *        |-- Comparable<IPopulation<T>>
 *        |-- IList<T>
 *        |     |-- List<T>
 *        |           |-- Collection<T>
 *        |                 |-- Iterable<T>
 *        |     |-- IModifiableContainer
 *        |     |-- IAddressableContainer
 *        |-- IStepable (init, step)
 *        |-- IDisposable (dispose)
 *        |-- IPopulationSet<T>
 *              |-- IContainer<Integer,T>
 *                    |-- IValue
 *              |-- IAgentFilter (accept, filter)
 * </pre>
 *
 * Method groups below follow this hierarchy: 1. IPopulation (direct population-specific API) 2. IStepable 3.
 * IDisposable 4. IPopulationSet ( + IAgentFilter ) 5. IList / List / Collection / Iterable 6. Comparable 7. Object
 * overrides 8. Internal & protected helpers
 */
public abstract class AbstractPopulation<T extends IAgent> implements IPopulation<T> {

	/** The host. */
	protected IMacroAgent host;

	/** The species. */
	protected final ISpecies species;

	/** The topology. */
	protected ITopology topology;

	/** The type. */
	protected final IContainerType<?> type;

	/** The updatable vars. */
	protected final IVariable[] orderedVars, updatableVars;

	/** The ordered var names. */
	protected final LinkedHashSet<String> orderedVarNames = new LinkedHashSet<>();

	/** The current agent index. */
	protected int currentAgentIndex;

	/** The hash code. */
	protected final int hashCode;

	/** The is step overriden. */
	protected final boolean isInitOverriden, isStepOverriden;

	private final boolean passiveCandidate;

	/** Subset of {@link #orderedVars} that actually requires default initialization (skips read-only/dead built-ins). */
	protected final IVariable[] initVars;

	/** Cached listener flags for built-in variables notified during movement/geometry changes. */
	protected final boolean hasLocationListener;

	/** Cached automatic-step check (-1 = uninitialized, 0 = false, 1 = true). */
	private byte needsAutoStepCache = -1;

	/** Whether standard agent default init (schedule/init reflex) can be skipped when creating agents. */
	protected final boolean canSkipDefaultInit;

	/** The is disposing. */
	protected boolean isDisposing = false;
	/** The notifier. */
	protected final PopulationNotifier notifier = new PopulationNotifier();

	/**
	 * Instantiates a new abstract population.
	 *
	 * @param host
	 *            the host
	 * @param species
	 *            the species
	 */
	protected AbstractPopulation(final IMacroAgent host, final ISpecies species) {
		this.host = host;
		this.species = species;
		final ITypeDescription ecd = species.getDescription();
		this.type = Types.LIST.of(ecd.getModelDescription().getTypeNamed(species.getName()));
		orderedVars = orderAttributes(ecd, v -> true, IVariableDescription.INIT_DEPENDENCIES_FACETS);
		final List<IVariable> toInit = new ArrayList<>(orderedVars.length);
		for (final IVariable v : orderedVars) {
			orderedVarNames.add(v.getName());
			if (v.needsDefaultInitialization()) { toInit.add(v); }
		}
		initVars = toInit.toArray(new IVariable[0]);
		final IVariable locVar = species.getVar(IKeyword.LOCATION);
		hasLocationListener = locVar != null && locVar.hasChangeListeners();
		updatableVars = orderAttributes(ecd, IVariableDescription::isUpdatable,
				IVariableDescription.UPDATE_DEPENDENCIES_FACETS);
		hashCode = Objects.hash(getSpecies(), getHost());
		final boolean[] result = { false, false };
		species.getDescription().visitChildren(d -> {
			if (d instanceof IActionDescription && !d.isBuiltIn()) {
				final String name = d.getName();
				if (ISpecies.initActionName.equals(name)) {
					result[0] = true;
				} else if (ISpecies.stepActionName.equals(name)) { result[1] = true; }
			}
			return true;
		});
		isInitOverriden = result[0];
		isStepOverriden = result[1];
		final Class<? extends IAgent> agentClass = species.getDescription().getJavaBase();
		final boolean standardAgent = agentClass == MinimalAgent.class || agentClass == GamlAgent.class;
		final var stepAction = species.getAction(ISpecies.stepActionName);
		passiveCandidate = (getClass() == GamaPopulation.class || getClass() == GridPopulation.class) && standardAgent
				&& !isStepOverriden && stepAction != null && stepAction.getDescription().isBuiltIn();
		final var arch = species.getArchitecture();
		canSkipDefaultInit = standardAgent && !isInitOverriden && !species.hasMicroSpecies()
				&& arch != null && arch.getClass() == gama.gaml.architecture.reflex.ReflexArchitecture.class
				&& !((gama.gaml.architecture.reflex.ReflexArchitecture) arch).hasInits();
	}

	// ----------------------------------------------------------------------------------
	// 1. IPopulation (direct API)
	// ----------------------------------------------------------------------------------

	@Override
	public ISpecies getSpecies() { return species; }

	@Override
	public IMacroAgent getHost() { return host; }

	@Override
	public void setHost(final IMacroAgent agt) {
		host = agt;
		// Keep resident agents' cached host/scope references in sync: a population is only re-hosted after it
		// already contains agents (nested experiment creation, see CreateStatement.createAgents), and agents may
		// have cached the previous host during their initialization. Agent-side setHost is otherwise a no-op.
		for (final IAgent a : this) {
			a.setHost(agt);
		}
	}

	@Override
	public ITopology getTopology() { return topology; }

	@Override
	public String getName() { return species.getName(); }

	@Override
	public boolean hasVar(final String n) {
		return species.getVar(n) != null;
	}

	@Override
	public boolean hasAspect(final String aspect) {
		return species.hasAspect(aspect);
	}

	@Override
	public IExecutable getAspect(final String aspect) {
		return species.getAspect(aspect);
	}

	@Override
	public Collection<String> getAspectNames() { return species.getAspectNames(); }

	@Override
	public IVariable getVar(final String s) {
		return species.getVar(s);
	}

	@Override
	public boolean hasUpdatableVariables() {
		return updatableVars.length > 0;
	}

	@Override
	public boolean needsAutomaticStep() {
		byte cached = needsAutoStepCache;
		if (cached >= 0) return cached == 1;
		// Frequency and parallelism alone do not make an otherwise passive population active.
		final boolean needs = !passiveCandidate || hasUpdatableVariables() || species.hasMicroSpecies()
				|| species.isMirror() || species.getSchedule() != null
				|| species.getArchitecture().hasAutomaticBehaviors();
		needsAutoStepCache = needs ? (byte) 1 : (byte) 0;
		return needs;
	}

	@Override
	public boolean isInitOverriden() { return isInitOverriden; }

	@Override
	public boolean isStepOverriden() { return isStepOverriden; }

	@Override
	public IVariable[] getUpdatableVars() { return updatableVars; }

	@Override
	public boolean isDisposing() { return isDisposing; }

	/** Returns true if the species declares any change listener on {@code location}. */
	public boolean hasLocationListener() { return hasLocationListener; }

	@Override
	public void createVariablesFor(final IScope scope, final T agent) throws GamaRuntimeException {
		for (final IVariable var : initVars) { var.initializeWith(scope, agent, null); }
	}

	@Override
	public void updateVariables(final IScope scope, final IAgent a) {
		final boolean fastDirect = a.hasStandardStep() && a == scope.getCurrentObjectOrAgent();
		final boolean benchmarking = GAMA.isBenchmarking();
		for (final IVariable v : updatableVars) {
			final StopWatch w = benchmarking ? GAMA.benchmark(scope, v) : null;
			try {
				scope.setCurrentSymbol(v);
				final Object value = v.getUpdatedValue(scope);
				if (fastDirect) {
					v.setVal(scope, a, value);
				} else {
					// `a` must be the current agent while its variable is set (setters, on_change). Liveness and
					// interruption are checked by the caller (IScope.update) and after each variable below
					final boolean pushed = scope.push(a);
					try {
						v.setVal(scope, a, value);
					} finally {
						if (pushed) { scope.pop(a); }
					}
				}
			} finally {
				if (w != null) { w.close(); }
			}
			if (a.dead() || scope.interrupted()) { break; }
		}
		scope.setCurrentSymbol(null);
	}

	@Override
	public void initializeFor(final IScope scope) throws GamaRuntimeException {
		computeTopology(scope);
		if (topology != null) { topology.initialize(scope, this); }
	}

	@Override
	public void killMembers() throws GamaRuntimeException {
		final T[] ag = toArray();
		for (final IAgent a : ag)
			if (a != null) { a.dispose(); }
	}

	@Override
	public T getAgent(final Integer index) {
		return Iterables.find(this, each -> each.getIndex() == index, null);
	}

	@Override
	public IContainer<?, ? extends IAgent> getAgents(final IScope scope) {
		return GamaListFactory.wrap(getGamlType().getContentType(), internalListOfAgents(false, true));
	}

	@Override
	public void addListener(final Listener listener) {
		notifier.addListener(listener);
	}

	@Override
	public void removeListener(final Listener listener) {
		notifier.removeListener(listener);
	}

	@Override
	public void removeValue(final IScope scope, final Object value) {
		if (value instanceof IAgent && remove(value) && topology != null) {
			topology.removeAgent((IAgent) value);
			fireAgentRemoved(scope, (IAgent) value);
		}
	}

	@Override
	public void removeValues(final IScope scope, final IContainer values) {
		for (final Object o : values.iterable(scope)) { removeValue(scope, o); }
	}

	@Override
	public void removeAllOccurrencesOfValue(final IScope scope, final Object value) {
		removeValue(scope, value);
	}

	@Override
	public void addValue(final IScope scope, final T value) {
		fireAgentAdded(scope, value);
		add(value);
	}

	@Override
	public void addValueAtIndex(final IScope scope, final Object index, final T value) {
		fireAgentAdded(scope, value);
		add(value);
	}

	@Override
	public void addValues(final IScope scope, final IContainer values) {
		for (final T o : (java.lang.Iterable<T>) values.iterable(scope)) { addValue(scope, o); }
	}

	@Override
	public boolean contains(final IScope scope, final Object o) {
		return o instanceof IAgent ia && ia.getPopulation() == this;
	}

	@Override
	public String serializeToGaml(final boolean includingBuiltIn) {
		return getName();
	}

	@Override
	public IContainerType<?> getGamlType() { return type; }

	@Override
	@SuppressWarnings ("unchecked")
	public T getOrCreateAgent(final IScope scope, final Integer index, final Map<String, Object> attributes) {
		T agent = getAgent(index);
		return agent == null ? (T) createAgentAtIndex(scope, index, attributes, false, true) : agent;
	}

	@Override
	public <X extends IAgent> void fireAgentsAdded(final IScope scope, final IList<X> agents) {
		notifier.notifyAgentsAdded(scope, this, agents);
	}

	@Override
	public Collection<? extends IPopulation<? extends IAgent>> getPopulations(final IScope scope) {
		return Collections.singleton(this);
	}

	@Override
	public boolean hasAgentList() {
		return true;
	}

	@Override
	public T createAgentAtIndex(final IScope scope, final int index, final Map<String, Object> initialValues,
			final boolean isRestored, final boolean toBeScheduled) throws GamaRuntimeException {
		final List<Map<String, Object>> mapInitialValues = new ArrayList<>();
		mapInitialValues.add(initialValues);
		final int tempIndexAgt = currentAgentIndex;
		currentAgentIndex = index;
		final IList<T> listAgt = createAgents(scope, 1, mapInitialValues, isRestored, toBeScheduled, null);
		currentAgentIndex = tempIndexAgt;
		return listAgt.firstValue(scope);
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
	public abstract IList<T> createAgents(IScope scope, int number, List<? extends Map<String, Object>> initialValues,
			boolean isRestored, boolean toBeScheduled, IStatement sequence) throws GamaRuntimeException;

	@Override
	public abstract IList<T> createAgents(final IScope scope, final IContainer<?, ? extends IShape> geometries)
			throws GamaRuntimeException;

	@Override
	public void filter(final IScope scope, final IShape source, final Collection<? extends IShape> results) {
		final IAgent sourceAgent = source == null ? null : source.getAgent();
		final boolean directOwnership = getClass() == GamaPopulation.class || getClass() == GridPopulation.class;
		final var myContentType = this.getGamlType().getContentType();
		results.removeIf(each -> {
			final IAgent a = each == null ? null : each.getAgent();
			if (a == null || a == sourceAgent || a.dead()) return true;
			if (a.getPopulation() == this) return false;
			// Standard GamaPopulation/GridPopulation agents belong to exactly one population, so a.getPopulation() != this
			// already implies !this.contains(a) without acquiring a population lock per element.
			if (directOwnership) return true;
			return a.getPopulation().getGamlType().getContentType() != myContentType || !this.contains(a);
		});
	}

	@Override
	public boolean accept(final IScope scope, final IShape source, final IShape a) {
		final IAgent agent = a.getAgent();
		if (agent == null || agent.getPopulation() != this || agent.dead()) return false;
		final IAgent as = source.getAgent();
		return agent != as;
	}

	// ----------------------------------------------------------------------------------
	// 2. IStepable
	// ----------------------------------------------------------------------------------
	@Override
	public boolean init(final IScope scope) throws GamaRuntimeException {
		manageMirror(scope);
		return true;
	}

	@Override
	public boolean step(final IScope scope) throws GamaRuntimeException {
		if (!needsAutomaticStep()) return true;
		final IExpression<?> frequencyExp = species.getFrequency();
		if (frequencyExp != null) {
			final int frequency = Cast.asInt(scope, ExecutionAcceleration.evaluateSchedulingFacet(scope, species, frequencyExp));
			final int step = scope.getClock().getCycle();
			if (frequency == 0 || step % frequency != 0) return true;
		}
		manageMirror(scope);
		getSpecies().getArchitecture().preStep(scope, this);
		return stepAgents(scope);
	}

	// ----------------------------------------------------------------------------------
	// 3. IDisposable
	// ----------------------------------------------------------------------------------
	@Override
	public void dispose() {
		isDisposing = true;
		killMembers();
		final IScope scope = getHost() == null ? GAMA.getRuntimeScope() : getHost().getScope();
		firePopulationCleared(scope);
		if (topology != null) {
			topology.dispose();
			topology = null;
		}
		clear();
	}

	// ----------------------------------------------------------------------------------
	// 4. IPopulationSet + IAgentFilter additions already integrated above
	// (getPopulations, accept, filter, stream(IScope) below)
	// ----------------------------------------------------------------------------------
	@Override
	@SuppressWarnings ("unchecked")
	public StreamEx<T> stream(final IScope scope) {
		return (StreamEx<T>) stream();
	}

	// ----------------------------------------------------------------------------------
	// 5. IList / List / Collection / Iterable
	// ----------------------------------------------------------------------------------
	@Override
	public int size() {
		return Iterables.size(internalListOfAgents(false, true));
	}

	@Override
	public boolean isEmpty() { return size() == 0; }

	@Override
	public boolean contains(final Object o) {
		return internalListOfAgents(false, false).contains(o);
	}

	@Override
	public Iterator<T> iterator() {
		return internalListOfAgents(false, true).iterator();
	}

	@Override
	public <A> A[] toArray(final A[] a) {
		return internalListOfAgents(false, false).toArray(a);
	}

	@Override
	public T[] toArray() {
		return (T[]) toArray(new IAgent[0]);
	}

	@Override
	public boolean add(final T e) {
		return internalListOfAgents(false, false).add(e);
	}

	@Override
	public boolean remove(final Object o) {
		return internalListOfAgents(false, false).remove(o);
	}

	@Override
	public boolean containsAll(final Collection<?> c) {
		for (Object o : c)
			if (!contains(o)) return false;
		return true;
	}

	@Override
	public boolean addAll(final Collection<? extends T> c) {
		boolean changed = false;
		for (T e : c) { changed |= add(e); }
		return changed;
	}

	@Override
	public boolean addAll(final int index, final Collection<? extends T> c) {
		return addAll(c);
	}

	@Override
	public boolean removeAll(final Collection<?> c) {
		boolean changed = false;
		for (Object o : c) { changed |= remove(o); }
		return changed;
	}

	@Override
	public boolean retainAll(final Collection<?> c) {
		return internalListOfAgents(false, false).retainAll(c);
	}

	@Override
	public void clear() { /* populations are cleared through killMembers/dispose */ }

	@Override
	public T get(final int index) {
		return internalListOfAgents(false, true).get(index);
	}

	@Override
	public T set(final int index, final T element) {
		return internalListOfAgents(false, false).set(index, element);
	}

	@Override
	public void add(final int index, final T element) {
		internalListOfAgents(false, false).add(index, element);
	}

	@Override
	public T remove(final int index) {
		return internalListOfAgents(false, false).remove(index);
	}

	@Override
	public int indexOf(final Object o) {
		return internalListOfAgents(false, false).indexOf(o);
	}

	@Override
	public int lastIndexOf(final Object o) {
		return indexOf(o);
	}

	@Override
	public ListIterator<T> listIterator() {
		return internalListOfAgents(false, true).listIterator();
	}

	@Override
	public ListIterator<T> listIterator(final int index) {
		return internalListOfAgents(false, true).listIterator(index);
	}

	@Override
	public List<T> subList(final int fromIndex, final int toIndex) {
		return internalListOfAgents(false, true).subList(fromIndex, toIndex);
	}

	// ----------------------------------------------------------------------------------
	// 6. Comparable
	// ----------------------------------------------------------------------------------
	@Override
	public int compareTo(final IPopulation<T> o) {
		return getName().compareTo(o.getName());
	}

	// ----------------------------------------------------------------------------------
	// 7. Object overrides
	// ----------------------------------------------------------------------------------
	@Override
	public final int hashCode() {
		return hashCode;
	}

	@Override
	public final boolean equals(final Object o) {
		return o == this;
	}

	@Override
	public String toString() {
		return "Population of " + species.getName();
	}

	// ----------------------------------------------------------------------------------
	// 8. Internal & protected helpers (cleaned)
	// ----------------------------------------------------------------------------------
	/**
	 * Internal list of agents.
	 *
	 * @param makeCopy
	 *            the make copy
	 * @param onlyLiving
	 *            the only living
	 * @return the list
	 */

	public abstract List<T> internalListOfAgents(boolean makeCopy, boolean onlyLiving);

	/**
	 * Manage mirror.
	 *
	 * @param scope
	 *            the scope
	 */
	protected void manageMirror(final IScope scope) { /* optional override */ }

	/**
	 * Step agents.
	 *
	 * @param scope
	 *            the scope
	 * @return true, if successful
	 */
	protected boolean stepAgents(final IScope scope) {
		return false;
	}

	/**
	 * Compute topology.
	 *
	 * @param scope
	 *            the scope
	 */
	protected abstract void computeTopology(IScope scope);

	/**
	 * Fire agent added.
	 *
	 * @param scope
	 *            the scope
	 * @param agent
	 *            the agent
	 */
	protected void fireAgentAdded(final IScope scope, final IAgent agent) {
		notifier.notifyAgentAdded(scope, this, agent);
	}

	/**
	 * Fire agent removed.
	 *
	 * @param scope
	 *            the scope
	 * @param agent
	 *            the agent
	 */
	protected void fireAgentRemoved(final IScope scope, final IAgent agent) {
		notifier.notifyAgentRemoved(scope, this, agent);
	}

	/**
	 * Fire population cleared.
	 *
	 * @param scope
	 *            the scope
	 */
	protected void firePopulationCleared(final IScope scope) {
		notifier.notifyPopulationCleared(scope, this);
	}

	@SuppressWarnings ("unchecked")
	@Override
	public Stream<T> stream() {
		return StreamEx.of(internalListOfAgents(false, true));
	}

	/**
	 * Order attributes.
	 *
	 * @param ecd
	 *            the ecd
	 * @param keep
	 *            the keep
	 * @param facetsToConsider
	 *            the facets to consider
	 * @return the i variable[]
	 */
	// Attribute ordering utility
	public IVariable[] orderAttributes(final ITypeDescription ecd, final Predicate<IVariableDescription> keep,
			final Set<String> facetsToConsider) {
		final DirectedAcyclicGraph<String, Object> graph = new VariableOrderingGraph();
		ecd.visitAllAttributes(d -> {
			IVariableDescription var = (IVariableDescription) d;
			if (keep.apply(var)) {
				String name = var.getName();
				graph.addVertex(name);
				for (final IVariableDescription dep : var.getDependencies(facetsToConsider, false, true)) {
					if (keep.apply(dep)) { tryAdd(graph, dep.getName(), name); }
				}
				if (var.isSynthetic()) { tryAdd(graph, IKeyword.SHAPE, name); }
			}
			return true;
		});
		final List<IVariableDescription> subs = new ArrayList<>();
		ecd.visitAllAttributes(d -> {
			IVariableDescription var = (IVariableDescription) d;
			if (var.isSynthetic()) { subs.add(var); }
			return true;
		});
		for (int i = 0; i < subs.size() - 1; i++) {
			IVariableDescription vs = subs.get(i);
			if (keep.apply(vs)) {
				IVariableDescription vt = subs.get(i + 1);
				if (keep.apply(vt)) {
					String source = vs.getName();
					String target = vt.getName();
					if (!graph.containsEdge(target, source)) { tryAdd(graph, source, target); }
				}
			}
		}
		return Iterators.toArray(transform(graph.iterator(), AbstractPopulation.this::getVar), IVariable.class);
	}

	/**
	 * Try add.
	 *
	 * @param graph
	 *            the graph
	 * @param v
	 *            the v
	 * @param existing
	 *            the existing
	 */
	private static void tryAdd(final DirectedAcyclicGraph<String, Object> graph, final String v,
			final String existing) {
		graph.addVertex(v);
		try {
			graph.addEdge(v, existing);
		} catch (IllegalArgumentException e) { /* ignore cycles */ }
	}
}