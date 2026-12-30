
/*******************************************************************************************************
 *
 * CompoundSpatialIndex.java, in gama.core, is part of the source code of the GAMA modeling and simulation platform
 * (v.2025-03).
 *
 * (c) 2007-2026 UMI 209 UMMISCO IRD/SU & Partners (IRIT, MIAT, ESPACE-DEV, CTU)
 *
 * Visit https://github.com/gama-platform/gama for license information and contacts.
 *
 ********************************************************************************************************/
package gama.core.topology;

import java.util.ArrayList;
import java.util.Collection;
import java.util.Collections;
import java.util.Iterator;
import java.util.List;
import java.util.WeakHashMap;

import com.google.common.collect.Lists;
import com.google.common.collect.Ordering;

import gama.annotations.constants.IKeyword;
import gama.api.kernel.agent.IAgent;
import gama.api.kernel.agent.IPopulation;
import gama.api.kernel.agent.IPopulationSet;
import gama.api.kernel.species.ISpecies;
import gama.api.kernel.topology.ISpatialIndex;
import gama.api.runtime.scope.IScope;
import gama.api.types.geometry.IShape;
import gama.api.utils.collections.Collector;
import gama.api.utils.collections.ICollector;
import gama.api.utils.geometry.IEnvelope;
import gama.api.utils.interfaces.IAgentFilter;
import gama.api.utils.prefs.GamaPreferences;
import gama.core.topology.grid.GridPopulation;
/**
 * The simulation's population indices. Use {@link #create(IEnvelope, boolean)} to synchronize complete operations,
 * including lazy population registration and species caches, when the simulation can execute concurrently.
 */
public class CompoundSpatialIndex implements ISpatialIndex.Compound {

	private static final Object MERGE_LOCK = new Object();

	/** The disposed. */
	boolean disposed = false;

	/** The spatial indexes. */

	private final WeakHashMap<ISpecies, ISpatialIndex> spatialIndexes = new WeakHashMap<>();

	/** The bounds. */
	private IEnvelope bounds;

	/** The parallel. */
	private boolean parallel;

	/** The steps. */
	final protected double[] steps;

	/**
	 * The cached species indices. Keeps a correspondance between species and the spatial indices to use to look for
	 * agents. Used when passing a list of agents with a common species (and not a population)
	 */
	private final WeakHashMap<ISpecies, Iterable<ISpatialIndex>> cachedSpeciesIndices = new WeakHashMap<>();

	/**
	 * Instantiates a new compound spatial index.
	 *
	 * @param bounds
	 *            the bounds
	 * @param parallel
	 *            the parallel
	 */
	private CompoundSpatialIndex(final IEnvelope bounds, final boolean parallel) {
		this.bounds = bounds;
		this.parallel = parallel;
		final double biggest = Math.max(bounds.getWidth(), bounds.getHeight());
		steps = new double[] { biggest / 100, biggest / 50, biggest / 20, biggest / 10, biggest / 2, biggest,
				biggest * Math.sqrt(2) };
	}

	public static CompoundSpatialIndex create(final IEnvelope bounds, final boolean parallel) {
		return parallel ? new SynchronizedCompoundSpatialIndex(bounds) : new CompoundSpatialIndex(bounds, false);
	}

	private static final class SynchronizedCompoundSpatialIndex extends CompoundSpatialIndex {

		private SynchronizedCompoundSpatialIndex(final IEnvelope bounds) {
			super(bounds, true);
		}

		@Override
		public synchronized void insert(final IAgent agent) {
			super.insert(agent);
		}

		@Override
		public synchronized void remove(final IEnvelope previous, final IAgent agent) {
			super.remove(previous, agent);
		}

		@Override
		public synchronized void update(final IEnvelope previous, final IAgent agent) {
			super.update(previous, agent);
		}

		@Override
		public synchronized IAgent firstAtDistance(final IScope scope, final IShape source, final double dist,
				final IAgentFilter filter) {
			return super.firstAtDistance(scope, source, dist, filter);
		}

		@Override
		public synchronized IAgent firstAtDistance(final IScope scope, final IShape source, final double[] distances,
				final IAgentFilter filter) {
			return super.firstAtDistance(scope, source, distances, filter);
		}

		@Override
		public synchronized Collection<IAgent> firstAtDistance(final IScope scope, final IShape source,
				final double dist, final IAgentFilter filter, final int number,
				final Collection<IAgent> alreadyChosen) {
			return super.firstAtDistance(scope, source, dist, filter, number, alreadyChosen);
		}

		@Override
		public synchronized Collection<IAgent> allInEnvelope(final IScope scope, final IShape source,
				final IEnvelope envelope, final IAgentFilter filter, final boolean contained) {
			return super.allInEnvelope(scope, source, envelope, filter, contained);
		}

		@Override
		public synchronized Collection<IAgent> allInEnvelope(final IScope scope, final IShape source,
				final IEnvelope envelope, final IAgentFilter filter, final boolean contained, final boolean shuffle) {
			return super.allInEnvelope(scope, source, envelope, filter, contained, shuffle);
		}

		@Override
		public synchronized Collection<IAgent> allAtDistance(final IScope scope, final IShape source,
				final double dist, final IAgentFilter filter) {
			return super.allAtDistance(scope, source, dist, filter);
		}

		@Override
		public synchronized void remove(final ISpecies species) {
			super.remove(species);
		}

		@Override
		public synchronized void update(final IScope scope, final IEnvelope envelope, final boolean parallel) {
			super.update(scope, envelope, true);
		}

		@Override
		public synchronized void dispose() {
			super.dispose();
		}
	}

	@Override
	public void insert(final IAgent agent) {
		if (disposed || agent == null) return;
		IPopulation<? extends IAgent> pop = agent.getPopulation();
		ISpatialIndex index = spatialIndexes.getOrDefault(pop.getSpecies(), null);
		if (index == null && !GamaPreferences.Experimental.QUADTREE_OPTIMIZATION.getValue()) {
			index = add(pop, false);
		}
		if (index != null) { index.insert(agent); }
	}

	@Override
	public void remove(final IEnvelope previous, final IAgent agent) {
		if (disposed || agent == null) return;
		ISpatialIndex index = spatialIndexes.getOrDefault(agent.getSpecies(), null);
		if (index != null) { index.remove(previous, agent); }
	}

	@Override
	public void update(final IEnvelope previous, final IAgent agent) {
		if (disposed || agent == null) return;
		final ISpatialIndex index = spatialIndexes.get(agent.getSpecies());
		if (index == null) {
			insert(agent);
		} else {
			index.update(previous, agent);
		}
	}

	@Override
	public IAgent firstAtDistance(final IScope scope, final IShape source, final double dist, final IAgentFilter f) {
		if (disposed) return null;
		Iterable<ISpatialIndex> indices = add(scope, f);
		final Collector.AsList<IAgent> shapes = Collector.getList();
		for (final ISpatialIndex si : indices) {
			if (si == null) { continue; }
			final IAgent first = si.firstAtDistance(scope, source, steps, f);
			if (first != null) { shapes.add(first); }
		}
		int size = shapes.items().size();
		if (size == 0) return null;
		if (size == 1) return shapes.items().get(0);
		// Adresses Issue 722 by shuffling the returned list using GAMA random
		// procedure
		shapes.shuffleInPlaceWith(scope.getRandom());
		double min_dist = Double.MAX_VALUE;
		IAgent min_agent = null;
		for (final IAgent s : shapes) {
			final double dd = source.euclidianDistanceTo(s);
			if (dd < min_dist) {
				min_dist = dd;
				min_agent = s;
			}
		}
		return min_agent;
	}

	/**
	 * N first at distance in all spatial indexes.
	 *
	 * @param scope
	 *            the scope
	 * @param source
	 *            the source
	 * @param filter
	 *            the filter
	 * @param number
	 *            the number
	 * @param alreadyChosen
	 *            the already chosen
	 * @return the collection
	 */
	private Collection<IAgent> nFirstAtDistanceInSpatialIndexes(final IScope scope, final IShape source,
			final IAgentFilter filter, final int number, final Collection<IAgent> alreadyChosen,
			final Iterable<ISpatialIndex> indices) {
		if (disposed) return null;
		final List<IAgent> shapes = new ArrayList<>(alreadyChosen);
		for (final double step : steps) {
			for (final ISpatialIndex si : indices) {
				final Collection<IAgent> firsts = si.firstAtDistance(scope, source, step, filter, number, shapes);
				shapes.addAll(firsts);
			}
			if (shapes.size() >= number) { break; }
		}

		if (shapes.size() <= number) return shapes;
		scope.getRandom().shuffleInPlace(shapes);
		final Ordering<IShape> ordering = Ordering.natural().onResultOf(input -> source.euclidianDistanceTo(input));
		return ordering.leastOf(shapes, number);
	}

	@Override
	public Collection<IAgent> firstAtDistance(final IScope scope, final IShape source, final double dist,
			final IAgentFilter f, final int number, final Collection<IAgent> alreadyChosen) {
		if (disposed) return null;
		Iterable<ISpatialIndex> indices = add(scope, f);
		// if (index != null) return nFirstAtDistanceInSpatialIndex(scope, source, f, number, alreadyChosen, index);
		return nFirstAtDistanceInSpatialIndexes(scope, source, f, number, alreadyChosen, indices);
	}

	/**
	 * All in envelope.
	 *
	 * @param scope
	 *            the scope
	 * @param source
	 *            the source
	 * @param envelope
	 *            the envelope
	 * @param f
	 *            the f
	 * @param contained
	 *            the contained
	 * @return the collection
	 */
	@Override
	public Collection<IAgent> allInEnvelope(final IScope scope, final IShape source, final IEnvelope envelope,
			final IAgentFilter f, final boolean contained) {
		return allInEnvelope(scope, source, envelope, f, contained, true);
	}

	@Override
	public Collection<IAgent> allInEnvelope(final IScope scope, final IShape source, final IEnvelope envelope,
			final IAgentFilter f, final boolean contained, final boolean shuffle) {
		if (disposed) return Collections.EMPTY_LIST;
		final Iterable<ISpatialIndex> indices = add(scope, f);
		// Fast path for single-index queries (the common single-species case): delegate directly to avoid copying
		// into an OrderedSet and re-shuffling an already deduplicated/shuffled result.
		final Iterator<ISpatialIndex> it = indices.iterator();
		ISpatialIndex first = null;
		while (it.hasNext()) {
			first = it.next();
			if (first != null) { break; }
		}
		if (first == null) return Collections.EMPTY_LIST;
		ISpatialIndex second = null;
		while (it.hasNext()) {
			second = it.next();
			if (second != null) { break; }
		}
		if (second == null) return first.allInEnvelope(scope, source, envelope, f, contained, shuffle);
		final ICollector<IAgent> agents = Collector.getOrderedSet();
		agents.addAll(first.allInEnvelope(scope, source, envelope, f, contained, false));
		agents.addAll(second.allInEnvelope(scope, source, envelope, f, contained, false));
		while (it.hasNext()) {
			final ISpatialIndex si = it.next();
			if (si != null) { agents.addAll(si.allInEnvelope(scope, source, envelope, f, contained, false)); }
		}
		if (!shuffle || agents.size() < 2) return agents.items();
		final List<IAgent> out = new ArrayList<>(agents.items());
		scope.getRandom().shuffleInPlace(out);
		return out;
	}

	@Override
	public Collection<IAgent> allAtDistance(final IScope scope, final IShape source, final double dist,
			final IAgentFilter f) {
		if (disposed) return Collections.EMPTY_LIST;
		final Iterable<ISpatialIndex> indices = add(scope, f);
		final Iterator<ISpatialIndex> it = indices.iterator();
		ISpatialIndex first = null;
		while (it.hasNext()) {
			first = it.next();
			if (first != null) { break; }
		}
		if (first == null) return Collections.EMPTY_LIST;
		ISpatialIndex second = null;
		while (it.hasNext()) {
			second = it.next();
			if (second != null) { break; }
		}
		// Single-index fast path: the child index already deduplicates and shuffles, so avoid copying into a
		// LinkedHashSet and running a redundant second shuffle (which allocated 3+ GB of LinkedHashMap$Entry).
		if (second == null) return first.allAtDistance(scope, source, dist, f);
		final ICollector<IAgent> agents = Collector.getOrderedSet();
		agents.addAll(first.allAtDistance(scope, source, dist, f));
		agents.addAll(second.allAtDistance(scope, source, dist, f));
		while (it.hasNext()) {
			final ISpatialIndex si = it.next();
			if (si != null) { agents.addAll(si.allAtDistance(scope, source, dist, f)); }
		}
		if (agents.size() < 2) return agents.items();
		final List<IAgent> out = new ArrayList<>(agents.items());
		scope.getRandom().shuffleInPlace(out);
		return out;
	}

	@Override
	public void dispose() {
		if (disposed) return;
		disposed = true;
		spatialIndexes.clear();
		cachedSpeciesIndices.clear();
	}

	/**
	 * Adds the.
	 *
	 * @param species
	 *            the pop
	 * @param insertAgents
	 *            the insert agents
	 * @return the i spatial index
	 */
	private ISpatialIndex add(final IScope scope, final ISpecies species, final boolean insertAgents) {
		if (disposed || species == null) return null;
		return add(species.getPopulation(scope), insertAgents);
	}

	/**
	 * Adds the.
	 *
	 * @param pop
	 *            the pop
	 * @param insertAgents
	 *            the insert agents
	 * @return the i spatial index
	 */
	/**
	 * Creates the appropriate spatial index for the current world bounds.
	 *
	 * <p>
	 * When the world bounds have a non-zero depth ({@link IEnvelope#is3D()} returns {@code true}) a
	 * {@link GamaOctTree} is chosen, which partitions all three spatial dimensions. For flat/2D worlds a
	 * {@link GamaQuadTree} is used instead, which is faster and uses less memory for the common case where all agents
	 * live at the same Z level.
	 * </p>
	 *
	 * @param envelope
	 *            the 3D bounding envelope of the simulation world
	 * @param parallel
	 *            {@code true} to create a thread-safe index
	 * @return a new {@link ISpatialIndex} appropriate for the dimensionality of the world
	 */
	private ISpatialIndex createIndex(final IEnvelope envelope, final boolean parallel) {
		return envelope.is3D() ? GamaOctTree.create(envelope, parallel) : GamaQuadTree.create(envelope, parallel);
	}

	private ISpatialIndex add(final IPopulation<? extends IAgent> pop, final boolean insertAgents) {
		if (disposed || pop == null) return null;
		ISpecies spec = pop.getSpecies();
		ISpatialIndex index = spatialIndexes.getOrDefault(spec, null);
		if (index == null) {
			if (pop.isGrid()) {
				index = ((GridPopulation) pop).getTopology().getPlaces();
			} else {
				index = createIndex(bounds, parallel);
			}
			spatialIndexes.put(spec, index);
			if (insertAgents) { for (final IAgent ag : pop) { index.insert(ag); } }
		}
		return index;
	}

	/**
	 * Verifies that all the populations covered by the filter have been added to the index and returns the list of
	 * corresponding i
	 *
	 * @param scope
	 *            the scope
	 * @param filter
	 *            the filter
	 * @return the iterable
	 */
	private Iterable<ISpatialIndex> add(final IScope scope, final IAgentFilter filter) {
		if (filter instanceof IPopulationSet) return com.google.common.collect.Iterables.transform(
				(Collection<IPopulation<? extends IAgent>>) ((IPopulationSet) filter).getPopulations(scope),
				each -> add(each, true));
		ISpecies species = filter.getSpecies();
		if (species == null || IKeyword.AGENT.equals(species.getName())) return spatialIndexes.values();
		if (!cachedSpeciesIndices.containsKey(species)) {
			cachedSpeciesIndices.put(species,
					Lists.newArrayList(com.google.common.collect.Iterables.transform(com.google.common.collect.Iterables
							.concat(java.util.Collections.singleton(species), species.getSubSpecies(scope)),
							s -> add(scope, s, true))));
		}
		return cachedSpeciesIndices.get(species);
	}

	/**
	 * Removes the.
	 *
	 * @param species
	 *            the species
	 */
	@Override
	public void remove(final ISpecies species) {
		spatialIndexes.remove(species);
		cachedSpeciesIndices.clear();
	}

	/**
	 * Update.
	 *
	 * @param scope
	 *            the scope
	 * @param envelope
	 *            the envelope
	 * @param parallel
	 *            the parallel
	 */
	@Override
	public void update(final IScope scope, final IEnvelope envelope, final boolean parallel) {
		this.bounds = envelope;
		this.parallel = parallel;
		final WeakHashMap<ISpecies, ISpatialIndex> spatialIndexesTmp = new WeakHashMap<>();
		spatialIndexesTmp.putAll(spatialIndexes);
		for (ISpecies species : spatialIndexesTmp.keySet()) {
			remove(species);
			add(scope, species, true);
		}
	}

	@Override
	public void mergeWith(final Compound spatialIndex) {
		final CompoundSpatialIndex other = (CompoundSpatialIndex) spatialIndex;
		if (other == null || other == this) return;
		// Serialize merges before taking both monitors, so opposite-direction merges cannot deadlock.
		synchronized (MERGE_LOCK) {
			synchronized (this) {
				synchronized (other) {
					spatialIndexes.putAll(other.spatialIndexes);
					cachedSpeciesIndices.clear();
					other.dispose();
				}
			}
		}
	}

}