/*******************************************************************************************************
 *
 * GamaPopulation.java, in gama.core, is part of the source code of the GAMA modeling and simulation platform
 * (v.2025-03).
 *
 * (c) 2007-2026 UMI 209 UMMISCO IRD/SU & Partners (IRIT, MIAT, ESPACE-DEV, CTU)
 *
 * Visit https://github.com/gama-platform/gama for license information and contacts.
 *
 ********************************************************************************************************/
package gama.core.population;

import static gama.annotations.constants.IKeyword.EDGE_SPECIES;
import static gama.annotations.constants.IKeyword.LOCATION;
import static gama.annotations.constants.IKeyword.MIRRORS;
import static gama.annotations.constants.IKeyword.SHAPE;
import static gama.annotations.constants.IKeyword.TARGET;
import static java.util.Collections.EMPTY_LIST;
import static java.util.Collections.EMPTY_MAP;

import java.util.ArrayList;
import java.util.Collection;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

import com.google.common.collect.Iterables;
import com.google.common.collect.Lists;

import gama.annotations.constants.IKeyword;
import gama.api.exceptions.GamaRuntimeException;
import gama.api.gaml.expressions.IExpression;
import gama.api.gaml.statements.IStatement;
import gama.api.gaml.symbols.IVariable;
import gama.api.gaml.types.Cast;
import gama.api.gaml.types.IType;
import gama.api.kernel.agent.IAgent;
import gama.api.kernel.agent.IAgentConstructor;
import gama.api.kernel.agent.IMacroAgent;
import gama.api.kernel.agent.IPopulation;
import gama.api.kernel.species.ISpecies;
import gama.api.runtime.GamaExecutorService;
import gama.api.runtime.IExecutable;
import gama.api.runtime.scope.FlowStatus;
import gama.api.runtime.scope.IScope;
import gama.api.types.geometry.GamaPointFactory;
import gama.api.types.geometry.GamaShapeFactory;
import gama.api.types.geometry.IPoint;
import gama.api.types.geometry.IShape;
import gama.api.types.list.GamaListFactory;
import gama.api.types.list.IList;
import gama.api.types.map.GamaMapFactory;
import gama.api.types.misc.IContainer;
import gama.api.types.topology.GamaTopologyFactory;
import gama.api.utils.interfaces.IAgentFilter;
import gama.core.topology.continuous.ContinuousTopology;
import gama.core.topology.filter.In;
import gama.core.topology.graph.GamaSpatialGraph;
import gama.core.topology.graph.GraphTopology;
import gama.core.util.graph.AbstractGraphEdgeAgent;
import gama.core.util.graph.AbstractGraphNodeAgent;
import gama.dev.DEBUG;

/**
 * Written by drogoul Modified on 6 sept. 2010
 *
 * @todo Description
 *
 */
public class GamaPopulation<T extends IAgent> extends AbstractPopulation<T> {

	static {
		DEBUG.OFF();
	}

	/** The agents container. */
	private final IList<T> agentsContainer;

	/** O(1) identity index map from agent to its slot in {@link #agentsContainer}; guarded by {@link #agentsContainer}. */
	private final Map<Object, Integer> agentSlots = new java.util.IdentityHashMap<>();

	/** Number of null tombstone slots currently in {@link #agentsContainer}; guarded by {@link #agentsContainer}. */
	private int tombstoneCount = 0;

	/** Compacts null tombstones out of {@link #agentsContainer} while preserving creation order. Caller must hold monitor. */
	private void compactTombstones() {
		if (tombstoneCount == 0) return;
		int write = 0;
		final int n = agentsContainer.size();
		for (int read = 0; read < n; read++) {
			final T a = agentsContainer.get(read);
			if (a != null) {
				if (write != read) {
					agentsContainer.set(write, a);
					agentSlots.put(a, write);
				}
				write++;
			}
		}
		if (write < n) { agentsContainer.subList(write, n).clear(); }
		tombstoneCount = 0;
	}

	/** Rebuilds {@link #agentSlots} after positional insertions/removals. Caller must hold monitor. */
	private void rebuildAgentSlots() {
		agentSlots.clear();
		for (int i = 0, n = agentsContainer.size(); i < n; i++) {
			final T a = agentsContainer.get(i);
			if (a != null) { agentSlots.put(a, i); }
		}
	}

	/** The mirror management. */
	private final MirrorPopulationManagement mirrorManagement;

	/**
	 * The Class MirrorPopulationManagement.
	 */
	class MirrorPopulationManagement implements IExecutable {

		/** The list of target agents. */
		final IExpression listOfTargetAgents;

		/**
		 * Instantiates a new mirror population management.
		 *
		 * @param exp
		 *            the exp
		 */
		MirrorPopulationManagement(final IExpression exp) {
			listOfTargetAgents = exp;
		}

		@Override
		public Object executeOn(final IScope scope) throws GamaRuntimeException {
			final IPopulation<T> pop = GamaPopulation.this;
			final Set<IAgent> targets =
					new HashSet<IAgent>(GamaListFactory.castToList(scope, listOfTargetAgents.value(scope)));
			final List<IAgent> toKill = new ArrayList<>();
			for (final IAgent agent : pop) {
				final IAgent target = Cast.asAgent(scope, agent.getAttribute(TARGET));
				if (targets.contains(target)) {
					targets.remove(target);
				} else {
					toKill.add(agent);
				}
			}
			for (final IAgent agent : toKill) { agent.dispose(); }
			final List<Map<String, Object>> attributes = new ArrayList<>();
			for (final IAgent target : targets) {
				final Map<String, Object> att = GamaMapFactory.createUnordered();
				att.put(TARGET, target);
				attributes.add(att);
			}
			return pop.createAgents(scope, targets.size(), attributes, false, true, null);
		}

	}

	/**
	 * Instantiates a new gama population.
	 *
	 * @param host
	 *            the agent hosting this population which is considered as the direct macro-agent.
	 * @param species
	 *            the species
	 */
	public GamaPopulation(final IMacroAgent host, final ISpecies species) {
		super(host, species);
		agentsContainer = GamaListFactory.create(type.getContentType(), 10);
		mirrorManagement =
				species.isMirror() && host != null ? new MirrorPopulationManagement(species.getFacet(MIRRORS)) : null;
	}

	@Override
	protected void manageMirror(final IScope scope) {
		if (mirrorManagement != null) { mirrorManagement.executeOn(scope); }
	}

	/**
	 * Step agents.
	 *
	 * @param scope
	 *            the scope
	 * @return true, if successful
	 */
	@Override
	protected boolean stepAgents(final IScope scope) {
		return GamaExecutorService.step(scope, this, getSpecies());
	}

	@SuppressWarnings ("unchecked")
	@Override
	public Iterable<T> iterable(final IScope scope) {
		return (Iterable<T>) getAgents(scope);
	}

	/**
	 * Special case for creating agents directly from geometries
	 *
	 * @param scope
	 * @param number
	 * @param initialValues
	 * @param geometries
	 * @return
	 */
	@SuppressWarnings ("unchecked")
	@Override
	public IList<T> createAgents(final IScope scope, final IContainer<?, ? extends IShape> geometries) {
		final int number = geometries.length(scope);
		if (number == 0) return GamaListFactory.getEmptyList();
		final IList<T> list = GamaListFactory.create(getGamlType().getContentType(), number);
		final IAgentConstructor constr = species.getDescription().getConstructor();
		for (final IShape geom : geometries.iterable(scope)) {
			// WARNING Should be redefined somehow
			final T a = (T) constr.createOneAgent(this, currentAgentIndex++);
			// final int ind = currentAgentIndex++;
			// a.setIndex(ind);
			a.setGeometry(geom);
			list.add(a);
		}
		/* agents. */addAll(list);

		for (final IAgent a : list) {
			a.schedule(scope);
			// a.scheduleAndExecute(null);
		}
		// AD May 2021: adds the execution of the sequence *before* firing listeners (otherwise, improperly initialized
		// agents were "notified"
		createVariablesFor(scope, list, EMPTY_LIST);
		// if (sequence != null && !sequence.isEmpty()) {
		// for (final IAgent a : list) { if (!scope.execute(sequence, a, null).passed()) { break; } }
		// }
		fireAgentsAdded(scope, list);
		return list;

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
	@SuppressWarnings ("unchecked")
	@Override
	public IList<T> createAgents(final IScope scope, final int number,
			final List<? extends Map<String, Object>> initialValues, final boolean isRestored,
			final boolean toBeScheduled, final IStatement sequence) throws GamaRuntimeException {
		if (number == 0) return GamaListFactory.getEmptyList();
		final IList<T> list = GamaListFactory.create(getGamlType().getContentType(), number);
		final IAgentConstructor constr = species.getDescription().getConstructor();
		final boolean hasInitialValues = initialValues != null && !initialValues.isEmpty();
		for (int i = 0; i < number; i++) {
			final T a = (T) constr.createOneAgent(this, currentAgentIndex++);
			// Try to grab the location earlier
			if (hasInitialValues) {
				final Map<String, Object> init = initialValues.get(i);
				if (init != null && !init.isEmpty()) {
					final Object val = init.get(SHAPE);
					final Object loc = init.get(LOCATION);
					if (val != null) {
						if (val instanceof IPoint p) {
							a.setGeometry(GamaShapeFactory.createFrom(p));
						} else {
							a.setGeometry((IShape) val);
						}
						init.remove(SHAPE);
					} else if (loc != null) {
						a.setLocation(scope, (IPoint) loc);
						init.remove(LOCATION);
					}
				}
			}
			list.add(a);
		}

		createVariablesFor(scope, list, initialValues);
		// #3626 ??
		addAll(list);
		if (!isRestored) {
			for (final IAgent a : list) {
				// if agent is restored (on the capture or release); then don't
				// need to run the "init" reflex
				a.schedule(scope);
				// a.scheduleAndExecute(sequence);
			}
			// AD May 2021: adds the execution of the sequence *before* firing listeners (otherwise, improperly
			// initialized
			// agents were "notified"
			if (sequence != null && !sequence.isEmpty()) {
				for (final IAgent a : list) {

					if (!scope.execute(sequence, a, null).passed()
							|| scope.getAndClearBreakStatus() == FlowStatus.BREAK) {
						break;
					}
				}
			}

		}
		fireAgentsAdded(scope, list);
		return list;
	}

	/**
	 * Creates the variables for.
	 *
	 * @param scope
	 *            the scope
	 * @param agents
	 *            the agents
	 * @param initialValues
	 *            the initial values
	 * @throws GamaRuntimeException
	 *             the gama runtime exception
	 */
	private static final Object ABSENT_INIT = new Object();

	@SuppressWarnings ("null")
	public void createVariablesFor(final IScope scope, final List<T> agents,
			final List<? extends Map<String, Object>> initialValues) throws GamaRuntimeException {
		if (agents == null || agents.isEmpty()) return;
		final boolean empty = initialValues == null || initialValues.isEmpty();
		for (int i = 0, n = agents.size(); i < n; i++) {
			final IAgent a = agents.get(i);
			final Map<String, Object> inits = empty ? EMPTY_MAP : initialValues.get(i);
			final boolean agentHasInits = !empty && inits != null && !inits.isEmpty();
			if (!agentHasInits) {
				for (final IVariable var : orderedVars) { var.initializeWith(scope, a, null, false); }
			} else {
				for (final IVariable var : orderedVars) {
					if (allowVarInitToBeOverridenByExternalInit(var)) {
						final Object v = inits.getOrDefault(var.getName(), ABSENT_INIT);
						if (v != ABSENT_INIT) {
							var.initializeWith(scope, a, v, true);
							continue;
						}
					}
					var.initializeWith(scope, a, null, false);
				}
				// Added to fix #3266 -- saves the values of the "extra" attributes found in the files
				for (final Map.Entry<String, Object> entry : inits.entrySet()) {
					final String name = entry.getKey();
					if (!orderedVarNames.contains(name)) { a.setAttribute(name, entry.getValue()); }
				}
			}
		}
	}

	/**
	 * Allow var init to be overriden by external init.
	 *
	 * @param var
	 *            the var
	 * @return true, if successful
	 *
	 */
	protected boolean allowVarInitToBeOverridenByExternalInit(final IVariable var) {
		return true;
	}

	@SuppressWarnings ("unchecked")
	@Override
	public T getAgent(final IScope scope, final IPoint coord) {
		final IAgentFilter filter = In.list(scope, this);
		if (filter == null) return null;
		return topology == null ? null : (T) topology.getAgentClosestTo(scope, coord, filter);
	}

	@Override
	protected void computeTopology(final IScope scope) throws GamaRuntimeException {
		final IExpression expr = species.getFacet(IKeyword.TOPOLOGY);
		final boolean isGraph = species.isGraph();
		if (expr != null) {
			if (!isGraph) {
				topology = GamaTopologyFactory.castToTopology(scope, scope.evaluate(expr, host).getValue(), false);
				return;
			}
			throw GamaRuntimeException.warning(
					"Impossible to assign a topology to " + species.getName() + " as it already defines one.", scope);
		}
		if (isGraph) {
			// Both AbstractGraphNodeAgent and AbstractGraphEdgeAgent implement IGraphAgent,
			// so isGraph() returns true for edge species as well as node species. However,
			// only node species need a NodeRelation-based GamaSpatialGraph topology.
			// Edge species registered as graph listeners would cause a ClassCastException
			// when NodeRelation tries to cast edge agents to AbstractGraphNodeAgent.
			if (AbstractGraphEdgeAgent.class.isAssignableFrom(species.getDescription().getJavaBase())) {
				topology = new ContinuousTopology(scope, this.getHost());
				return;
			}
			final IExpression spec = species.getFacet(EDGE_SPECIES);
			final String edgeName = spec == null ? "base_edge" : spec.literalValue();
			final ISpecies edgeSpecies = scope.getModel().getSpecies(edgeName);
			final IType<?> edgeType = scope.getType(edgeName);
			final IType<?> nodeType = getGamlType().getContentType();
			// TODO Specifier directed quelque part dans l'espece
			final GamaSpatialGraph g = new GamaSpatialGraph(GamaListFactory.EMPTY_LIST, false, false, false,
					new AbstractGraphNodeAgent.NodeRelation(), edgeSpecies, scope, nodeType, edgeType);
			this.addListener(g);
			g.postRefreshManagementAction(scope);
			topology = new GraphTopology(scope, this.getHost(), g);
		} else {
			topology = new ContinuousTopology(scope, this.getHost());
		}

	}

	/**
	 * Returns the agent at a zero-based position, reporting invalid positions as GAML errors.
	 */
	@Override
	public T get(final IScope scope, final Integer index) throws GamaRuntimeException {
		synchronized (agentsContainer) {
			if (tombstoneCount > 0) { compactTombstones(); }
			final int size = agentsContainer.size();
			if (index < 0 || index >= size) {
				throw GamaRuntimeException.error("Index " + index + " out of bounds for population '"
						+ species.getName() + "' (size: " + size + ")", scope);
			}
			return agentsContainer.get(index.intValue());
		}
	}

	@Override
	public T getFromIndicesList(final IScope scope, final IList indices) throws GamaRuntimeException {
		if (indices == null) return null;
		final int size = indices.size();
		return switch (size) {
			case 0 -> null;
			case 1 -> get(scope, Cast.asInt(scope, indices.get(0)));
			case 2 -> this.getAgent(scope,
					GamaPointFactory.create(Cast.asFloat(scope, indices.get(0)), Cast.asFloat(scope, indices.get(1))));
			default -> throw GamaRuntimeException.error("Populations cannot be accessed with 3 or more indexes", scope);
		};

	}

	@Override
	public List<T> internalListOfAgents(final boolean makeCopy, final boolean onlyLiving) {
		if (onlyLiving) {
			synchronized (agentsContainer) {
				final int n = agentsContainer.size();
				final List<T> result = new ArrayList<>(Math.max(0, n - tombstoneCount));
				for (int i = 0; i < n; i++) {
					final T a = agentsContainer.get(i);
					if (a != null && !a.dead()) { result.add(a); }
				}
				return result;
			}
		}
		synchronized (agentsContainer) {
			if (tombstoneCount > 0) { compactTombstones(); }
			if (!makeCopy) return agentsContainer;
			return new ArrayList<>(agentsContainer);
		}
	}

	@Override
	public IAgent[] toLivingAgentsArray() {
		synchronized (agentsContainer) {
			final int n = agentsContainer.size();
			final int approx = Math.max(0, n - tombstoneCount);
			if (approx == 0) return new IAgent[0];
			final IAgent[] buf = new IAgent[approx];
			int count = 0;
			for (int i = 0; i < n; i++) {
				final T a = agentsContainer.get(i);
				if (a != null && !a.dead()) { buf[count++] = a; }
			}
			return count == buf.length ? buf : java.util.Arrays.copyOf(buf, count);
		}
	}

	@Override
	public boolean contains(final Object o) {
		synchronized (agentsContainer) {
			return agentSlots.containsKey(o);
		}
	}

	@Override
	public <A> A[] toArray(final A[] a) {
		synchronized (agentsContainer) {
			if (tombstoneCount > 0) { compactTombstones(); }
			return agentsContainer.toArray(a);
		}
	}

	@Override
	public int size() {
		synchronized (agentsContainer) {
			int count = 0;
			for (int i = 0, n = agentsContainer.size(); i < n; i++) {
				final T agent = agentsContainer.get(i);
				if (agent != null && !agent.dead()) { count++; }
			}
			return count;
		}
	}

	@Override
	public boolean isEmpty() {
		synchronized (agentsContainer) {
			for (int i = 0, n = agentsContainer.size(); i < n; i++) {
				final T agent = agentsContainer.get(i);
				if (agent != null && !agent.dead()) return false;
			}
			return true;
		}
	}

	// -----------------------------------------------------------------------
	// Synchronized mutations – all writes acquire the same monitor as reads
	// so that the display thread never iterates a concurrently modified list.
	// -----------------------------------------------------------------------

	@Override
	public boolean add(final T e) {
		synchronized (agentsContainer) {
			final int idx = agentsContainer.size();
			agentsContainer.add(e);
			if (e != null) { agentSlots.put(e, idx); }
			return true;
		}
	}

	@Override
	public void add(final int index, final T e) {
		synchronized (agentsContainer) {
			if (tombstoneCount > 0) { compactTombstones(); }
			agentsContainer.add(index, e);
			rebuildAgentSlots();
		}
	}

	@Override
	public boolean addAll(final Collection<? extends T> c) {
		synchronized (agentsContainer) {
			int idx = agentsContainer.size();
			final boolean changed = agentsContainer.addAll(c);
			if (changed) {
				for (int i = idx, n = agentsContainer.size(); i < n; i++) {
					final T a = agentsContainer.get(i);
					if (a != null) { agentSlots.put(a, i); }
				}
			}
			return changed;
		}
	}

	@Override
	public boolean addAll(final int index, final Collection<? extends T> c) {
		synchronized (agentsContainer) {
			if (tombstoneCount > 0) { compactTombstones(); }
			final boolean changed = agentsContainer.addAll(index, c);
			if (changed) { rebuildAgentSlots(); }
			return changed;
		}
	}

	@Override
	public boolean remove(final Object o) {
		synchronized (agentsContainer) {
			final Integer slot = agentSlots.remove(o);
			if (slot != null) {
				final int idx = slot;
				final int last = agentsContainer.size() - 1;
				if (idx == last) {
					agentsContainer.remove(last);
				} else if (idx >= 0 && idx < last && agentsContainer.get(idx) == o) {
					agentsContainer.set(idx, null);
					tombstoneCount++;
					if (tombstoneCount > 64 && tombstoneCount * 2 >= agentsContainer.size()) { compactTombstones(); }
				}
				return true;
			}
			final boolean removed = agentsContainer.remove(o);
			if (removed) { rebuildAgentSlots(); }
			return removed;
		}
	}

	@Override
	public T remove(final int index) {
		synchronized (agentsContainer) {
			if (tombstoneCount > 0) { compactTombstones(); }
			final T removed = agentsContainer.get(index);
			if (removed == null) return null;
			agentSlots.remove(removed);
			final int last = agentsContainer.size() - 1;
			if (index == last) {
				agentsContainer.remove(last);
			} else {
				// Tombstones avoid shifting every later agent and rebuilding the identity index.
				agentsContainer.set(index, null);
				tombstoneCount++;
				if (tombstoneCount > 64 && tombstoneCount * 2 >= agentsContainer.size()) { compactTombstones(); }
			}
			return removed;
		}
	}

	@Override
	public boolean removeAll(final Collection<?> c) {
		synchronized (agentsContainer) {
			final boolean changed = agentsContainer.removeAll(c);
			if (changed) {
				compactTombstones();
				rebuildAgentSlots();
			}
			return changed;
		}
	}

	@Override
	public boolean retainAll(final Collection<?> c) {
		synchronized (agentsContainer) {
			final boolean changed = agentsContainer.retainAll(c);
			if (changed) {
				compactTombstones();
				rebuildAgentSlots();
			}
			return changed;
		}
	}

	@Override
	public T set(final int index, final T element) {
		synchronized (agentsContainer) {
			if (tombstoneCount > 0) { compactTombstones(); }
			final T previous = agentsContainer.set(index, element);
			if (previous != element) {
				if (previous != null) { agentSlots.remove(previous); }
				if (element != null) { agentSlots.put(element, index); }
			}
			return previous;
		}
	}

	@Override
	public void clear() {
		synchronized (agentsContainer) {
			agentsContainer.clear();
			agentSlots.clear();
			tombstoneCount = 0;
		}
	}

}