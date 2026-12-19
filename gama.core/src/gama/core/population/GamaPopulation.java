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

	/** Fallback identity slot map lazily allocated only for non-MinimalAgent instances; guarded by {@link #agentsContainer}. */
	private Map<Object, Integer> agentSlots;

	/** Number of null tombstone slots currently in {@link #agentsContainer}; guarded by {@link #agentsContainer}. */
	private int tombstoneCount = 0;

	/** True as long as agents were appended with monotonically increasing indices (enables O(log N) getAgent(Integer)). */
	private boolean indicesMonotonic = true;

	/** Reusable scratch array for default population stepping; guarded by {@link #inStep}. */
	private IAgent[] stepBuffer;
	private boolean inStep = false;

	/**
	 * Monotonic version bumped on every structural change of {@link #agentsContainer} (see the mutation methods),
	 * guarded by {@link #agentsContainer}. It keys {@link #livingAgentsSnapshot} so repeated
	 * {@link #toLivingAgentsArray()} calls while the population is unchanged return the same snapshot instead of
	 * re-scanning and re-allocating an array per call. A (size, tombstoneCount) pair is NOT sufficient as the key
	 * (a remove-at-end followed by an add can restore both), hence the dedicated counter.
	 */
	private long livingAgentsVersion = 0;

	/** Living-agents snapshot returned by {@link #toLivingAgentsArray()} while {@link #livingAgentsVersion} is unchanged; guarded by {@link #agentsContainer}. */
	private IAgent[] livingAgentsSnapshot;

	/** {@link #livingAgentsVersion} value at which {@link #livingAgentsSnapshot} was built. */
	private long livingAgentsSnapshotVersion = -1L;

	private void setSlot(final T agent, final int idx) {
		if (agent instanceof gama.core.agent.MinimalAgent ma) {
			ma.setPopulationSlot(idx);
		} else if (agent != null) {
			if (agentSlots == null) { agentSlots = new java.util.IdentityHashMap<>(); }
			agentSlots.put(agent, idx);
		}
	}

	private int getSlot(final Object o) {
		if (o instanceof gama.core.agent.MinimalAgent ma) return ma.getPopulationSlot();
		if (agentSlots == null) return -1;
		final Integer idx = agentSlots.get(o);
		return idx == null ? -1 : idx;
	}

	private int removeSlot(final Object o) {
		if (o instanceof gama.core.agent.MinimalAgent ma) {
			final int idx = ma.getPopulationSlot();
			ma.setPopulationSlot(-1);
			return idx;
		}
		if (agentSlots == null) return -1;
		final Integer idx = agentSlots.remove(o);
		return idx == null ? -1 : idx;
	}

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
					setSlot(a, write);
				}
				write++;
			}
		}
		if (write < n) { agentsContainer.subList(write, n).clear(); }
		tombstoneCount = 0;
	}

	/** Rebuilds slot indices after positional insertions/removals. Caller must hold monitor. */
	private void rebuildAgentSlots() {
		if (agentSlots != null) { agentSlots.clear(); }
		for (int i = 0, n = agentsContainer.size(); i < n; i++) {
			final T a = agentsContainer.get(i);
			if (a != null) { setSlot(a, i); }
		}
	}

	/** The mirror management. */
	private final MirrorPopulationManagement mirrorManagement;

	/**
	 * The Class MirrorPopulationManagement.
	 */
	class MirrorPopulationManagement implements IExecutable {

		/** The list of target agents. */
		final IExpression<?> listOfTargetAgents;

		/**
		 * Instantiates a new mirror population management.
		 *
		 * @param exp
		 *            the exp
		 */
		MirrorPopulationManagement(final IExpression<?> exp) {
			listOfTargetAgents = exp;
		}

		@Override
		public Object executeOn(final IScope scope) throws GamaRuntimeException {
			final IPopulation<T> pop = GamaPopulation.this;
			final Set<IAgent> targets =
					new HashSet<IAgent>(GamaListFactory.castToList(scope, listOfTargetAgents.value(scope)));
			final List<IAgent> toKill = new ArrayList<>();
			for (final IAgent agent : pop) {
				final IAgent target = Cast.asAgent(scope, agent.getAttribute(scope, TARGET));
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
		// When using default scheduling, snapshot living agents into a reusable scratch buffer to avoid
		// allocating a fresh IAgent[N] array on every simulation cycle.
		if (species.getSchedule() != null) return GamaExecutorService.step(scope, this, getSpecies());
		if (inStep) {
			final IAgent[] fresh = toLivingAgentsArray();
			return GamaExecutorService.step(scope, fresh, fresh.length, getSpecies());
		}
		inStep = true;
		int count = 0;
		IAgent[] buf = null;
		try {
			synchronized (agentsContainer) {
				final int n = agentsContainer.size();
				final int approx = Math.max(0, n - tombstoneCount);
				if (approx == 0) return true;
				if (stepBuffer == null || stepBuffer.length < approx) { stepBuffer = new IAgent[approx]; }
				buf = stepBuffer;
				for (int i = 0; i < n; i++) {
					final T a = agentsContainer.get(i);
					if (a != null && !a.dead()) { buf[count++] = a; }
				}
			}
			if (count == 0) return true;
			return GamaExecutorService.step(scope, buf, count, getSpecies());
		} finally {
			// Clear references so dead agents are never pinned in GC between cycles.
			if (buf != null) { java.util.Arrays.fill(buf, 0, count, null); }
			inStep = false;
		}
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
		final IAgentConstructor constr =
				gama.api.compilation.acceleration.ExecutionAcceleration.constructorFor(this, scope);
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
		final IAgentConstructor constr =
				gama.api.compilation.acceleration.ExecutionAcceleration.constructorFor(this, scope);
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
			if (!canSkipDefaultInit) {
				for (final IAgent a : list) {
					// if agent is restored (on the capture or release); then don't
					// need to run the "init" reflex
					a.schedule(scope);
				}
			}
			// AD May 2021: adds the execution of the sequence *before* firing listeners (otherwise, improperly
			// initialized agents were "notified")
			if (sequence != null && !sequence.isEmpty()) {
				for (final IAgent a : list) {
					if (!scope.executePassed(sequence, a, null)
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
				for (final IVariable var : initVars) { var.initializeWith(scope, a, null, false); }
			} else {
				for (final IVariable var : orderedVars) {
					if (allowVarInitToBeOverridenByExternalInit(var)) {
						final Object v = inits.getOrDefault(var.getName(), ABSENT_INIT);
						if (v != ABSENT_INIT) {
							var.initializeWith(scope, a, v, true);
							continue;
						}
					}
					if (var.needsDefaultInitialization()) { var.initializeWith(scope, a, null, false); }
				}
				// Added to fix #3266 -- saves the values of the "extra" attributes found in the files
				for (final Map.Entry<String, Object> entry : inits.entrySet()) {
					final String name = entry.getKey();
					if (!orderedVarNames.contains(name)) { a.setAttribute(scope, name, entry.getValue()); }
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
		final IExpression<?> expr = species.getFacet(IKeyword.TOPOLOGY);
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
			final IExpression<?> spec = species.getFacet(EDGE_SPECIES);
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
	public T get(final int index) {
		synchronized (agentsContainer) {
			if (tombstoneCount > 0) { compactTombstones(); }
			return agentsContainer.get(index);
		}
	}

	@Override
	public T firstValue(final IScope scope) {
		synchronized (agentsContainer) {
			for (int i = 0, n = agentsContainer.size(); i < n; i++) {
				final T a = agentsContainer.get(i);
				if (a != null && !a.dead()) return a;
			}
			return null;
		}
	}

	@Override
	public T lastValue(final IScope scope) {
		synchronized (agentsContainer) {
			for (int i = agentsContainer.size() - 1; i >= 0; i--) {
				final T a = agentsContainer.get(i);
				if (a != null && !a.dead()) return a;
			}
			return null;
		}
	}

	@Override
	public T anyValue(final IScope scope) {
		synchronized (agentsContainer) {
			if (tombstoneCount > 0) { compactTombstones(); }
			final int n = agentsContainer.size();
			if (n == 0) return null;
			final int idx = scope.getRandom().between(0, n - 1);
			final T picked = agentsContainer.get(idx);
			if (picked != null && !picked.dead()) return picked;
			// Rare fallback if an agent is mid-disposal
			for (int i = idx + 1; i < n; i++) {
				final T a = agentsContainer.get(i);
				if (a != null && !a.dead()) return a;
			}
			for (int i = idx - 1; i >= 0; i--) {
				final T a = agentsContainer.get(i);
				if (a != null && !a.dead()) return a;
			}
			return null;
		}
	}

	@Override
	public T getAgent(final Integer index) {
		if (index == null) return null;
		final int target = index;
		synchronized (agentsContainer) {
			if (tombstoneCount > 0) { compactTombstones(); }
			final int n = agentsContainer.size();
			if (n == 0) return null;
			if (indicesMonotonic) {
				int lo = 0, hi = n - 1;
				while (lo <= hi) {
					final int mid = (lo + hi) >>> 1;
					final T a = agentsContainer.get(mid);
					final int midIdx = a.getIndex();
					if (midIdx == target) return a.dead() ? null : a;
					if (midIdx < target) {
						lo = mid + 1;
					} else {
						hi = mid - 1;
					}
				}
				return null;
			}
			for (int i = 0; i < n; i++) {
				final T a = agentsContainer.get(i);
				if (a != null && a.getIndex() == target) return a.dead() ? null : a;
			}
			return null;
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
			// Version-keyed snapshot cache: while the population is structurally unchanged, return the same
			// snapshot instance instead of re-scanning and re-allocating an agent array on every call. All
			// consumers (loop/ask batch execution, container operators) treat the returned array as a read-only
			// snapshot, so sharing one instance across calls is observationally equivalent to fresh copies with
			// identical content. A concurrent agent death is harmless here: consumers skip dead agents anyway,
			// exactly as they do for agents dying mid-iteration of a fresh snapshot.
			if (livingAgentsSnapshot != null && livingAgentsSnapshotVersion == livingAgentsVersion) {
				return livingAgentsSnapshot;
			}
			final int n = agentsContainer.size();
			final int approx = Math.max(0, n - tombstoneCount);
			if (approx == 0) {
				livingAgentsSnapshot = new IAgent[0];
			} else {
				final IAgent[] buf = new IAgent[approx];
				int count = 0;
				for (int i = 0; i < n; i++) {
					final T a = agentsContainer.get(i);
					if (a != null && !a.dead()) { buf[count++] = a; }
				}
				livingAgentsSnapshot = count == buf.length ? buf : java.util.Arrays.copyOf(buf, count);
			}
			livingAgentsSnapshotVersion = livingAgentsVersion;
			return livingAgentsSnapshot;
		}
	}

	@Override
	public boolean contains(final Object o) {
		if (o instanceof gama.core.agent.MinimalAgent ma) {
			if (ma.getPopulation() != this) return false;
			synchronized (agentsContainer) {
				final int idx = ma.getPopulationSlot();
				return idx >= 0 && idx < agentsContainer.size() && agentsContainer.get(idx) == ma;
			}
		}
		synchronized (agentsContainer) {
			return agentSlots != null && agentSlots.containsKey(o);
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
			// When not disposing, dying agents remove themselves synchronously in MinimalAgent.dispose(),
			// so agentsContainer.size() - tombstoneCount is exact in O(1).
			if (!isDisposing) return Math.max(0, agentsContainer.size() - tombstoneCount);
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
			if (!isDisposing) return agentsContainer.size() <= tombstoneCount;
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
			livingAgentsVersion++; // invalidates the living-agents snapshot cache
			final int idx = agentsContainer.size();
			if (indicesMonotonic && idx > 0 && e != null) {
				final T prev = agentsContainer.get(idx - 1);
				if (prev != null && prev.getIndex() >= e.getIndex()) { indicesMonotonic = false; }
			}
			agentsContainer.add(e);
			setSlot(e, idx);
			return true;
		}
	}

	@Override
	public void add(final int index, final T e) {
		synchronized (agentsContainer) {
			livingAgentsVersion++; // invalidates the living-agents snapshot cache
			if (tombstoneCount > 0) { compactTombstones(); }
			indicesMonotonic = false;
			agentsContainer.add(index, e);
			rebuildAgentSlots();
		}
	}

	@Override
	public boolean addAll(final Collection<? extends T> c) {
		synchronized (agentsContainer) {
			livingAgentsVersion++; // invalidates the living-agents snapshot cache
			int idx = agentsContainer.size();
			final boolean changed = agentsContainer.addAll(c);
			if (changed) {
				int prevIndex = idx > 0 && agentsContainer.get(idx - 1) != null
						? agentsContainer.get(idx - 1).getIndex() : Integer.MIN_VALUE;
				for (int i = idx, n = agentsContainer.size(); i < n; i++) {
					final T a = agentsContainer.get(i);
					if (a != null) {
						if (indicesMonotonic && a.getIndex() <= prevIndex) { indicesMonotonic = false; }
						prevIndex = a.getIndex();
						setSlot(a, i);
					}
				}
			}
			return changed;
		}
	}

	@Override
	public boolean addAll(final int index, final Collection<? extends T> c) {
		synchronized (agentsContainer) {
			livingAgentsVersion++; // invalidates the living-agents snapshot cache
			if (tombstoneCount > 0) { compactTombstones(); }
			indicesMonotonic = false;
			final boolean changed = agentsContainer.addAll(index, c);
			if (changed) { rebuildAgentSlots(); }
			return changed;
		}
	}

	@Override
	public boolean remove(final Object o) {
		synchronized (agentsContainer) {
			livingAgentsVersion++; // invalidates the living-agents snapshot cache (unconditional: a failed removal only costs one extra rebuild)
			final int idx = removeSlot(o);
			if (idx >= 0) {
				final int last = agentsContainer.size() - 1;
				if (idx == last && agentsContainer.get(last) == o) {
					agentsContainer.remove(last);
					return true;
				}
				if (idx < last && agentsContainer.get(idx) == o) {
					agentsContainer.set(idx, null);
					tombstoneCount++;
					if (tombstoneCount > 64 && tombstoneCount * 2 >= agentsContainer.size()) { compactTombstones(); }
					return true;
				}
			}
			final boolean removed = agentsContainer.remove(o);
			if (removed) { rebuildAgentSlots(); }
			return removed;
		}
	}

	@Override
	public T remove(final int index) {
		synchronized (agentsContainer) {
			livingAgentsVersion++; // invalidates the living-agents snapshot cache
			if (tombstoneCount > 0) { compactTombstones(); }
			final T removed = agentsContainer.remove(index);
			if (removed instanceof gama.core.agent.MinimalAgent ma) { ma.setPopulationSlot(-1); }
			rebuildAgentSlots();
			return removed;
		}
	}

	@Override
	public boolean removeAll(final Collection<?> c) {
		synchronized (agentsContainer) {
			livingAgentsVersion++; // invalidates the living-agents snapshot cache
			for (final Object o : c) {
				if (o instanceof gama.core.agent.MinimalAgent ma && ma.getPopulation() == this) {
					ma.setPopulationSlot(-1);
				}
			}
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
			livingAgentsVersion++; // invalidates the living-agents snapshot cache
			for (int i = 0, n = agentsContainer.size(); i < n; i++) {
				final T a = agentsContainer.get(i);
				if (a instanceof gama.core.agent.MinimalAgent ma) { ma.setPopulationSlot(-1); }
			}
			final boolean changed = agentsContainer.retainAll(c);
			if (changed) { compactTombstones(); }
			rebuildAgentSlots();
			return changed;
		}
	}

	@Override
	public T set(final int index, final T element) {
		synchronized (agentsContainer) {
			livingAgentsVersion++; // invalidates the living-agents snapshot cache (in-place replacement keeps size/tombstoneCount)
			indicesMonotonic = false;
			final T prev = agentsContainer.set(index, element);
			if (prev instanceof gama.core.agent.MinimalAgent ma) { ma.setPopulationSlot(-1); }
			setSlot(element, index);
			return prev;
		}
	}

	@Override
	public void clear() {
		synchronized (agentsContainer) {
			livingAgentsVersion++; // invalidates the living-agents snapshot cache
			livingAgentsSnapshot = null; // do not pin disposed agents through a stale snapshot
			for (int i = 0, n = agentsContainer.size(); i < n; i++) {
				final T a = agentsContainer.get(i);
				if (a instanceof gama.core.agent.MinimalAgent ma) { ma.setPopulationSlot(-1); }
			}
			agentsContainer.clear();
			if (agentSlots != null) { agentSlots.clear(); }
			tombstoneCount = 0;
			indicesMonotonic = true;
		}
	}

}