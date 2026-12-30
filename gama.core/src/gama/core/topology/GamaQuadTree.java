/*******************************************************************************************************
 *
 * GamaQuadTree.java, in gama.core, is part of the source code of the GAMA modeling and simulation platform (v.2025-03).
 *
 * (c) 2007-2026 UMI 209 UMMISCO IRD/SU & Partners (IRIT, MIAT, ESPACE-DEV, CTU)
 *
 * Visit https://github.com/gama-platform/gama for license information and contacts.
 *
 ********************************************************************************************************/

package gama.core.topology;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collection;
import java.util.Collections;
import java.util.IdentityHashMap;
import java.util.List;
import java.util.Map;
import java.util.PriorityQueue;
import java.util.Set;
import java.util.concurrent.locks.Lock;
import java.util.concurrent.locks.ReentrantReadWriteLock;

import com.google.common.collect.Ordering;

import gama.api.kernel.agent.IAgent;
import gama.api.kernel.topology.ISpatialIndex;
import gama.api.runtime.scope.IScope;
import gama.api.types.geometry.IPoint;
import gama.api.types.geometry.IShape;
import gama.api.types.list.GamaListFactory;
import gama.api.types.map.GamaMapFactory;
import gama.api.utils.collections.Collector;
import gama.api.utils.collections.ICollector;
import gama.api.utils.geometry.GamaEnvelopeFactory;
import gama.api.utils.geometry.IEnvelope;
import gama.api.utils.geometry.IIntersectable;
import gama.api.utils.interfaces.IAgentFilter;
import gama.dev.DEBUG;

/**
 * A QuadTree allows to quickly find an object on a two-dimensional space.
 *
 * <p>
 * QuadTree recursively subdivides a space into four rectangles. Each node of a QuadTree subdivides the space covered by
 * the rectangle of its parent node into four smaller rectangles covering the upper left, upper right, lower left and
 * lower right quadrant of the parent rectangle.
 * </p>
 *
 * <p>
 * Since this implementation is only ever used for <em>flat (2D worlds</em> (3D worlds use {@link GamaOctTree}
 * instead), several 2D-specific optimisations are applied:
 * </p>
 * <ul>
 *   <li>All intersection tests inside {@link QuadNode} use {@link IIntersectable#intersects2D} / the JTS
 *       {@code Envelope.intersects(Envelope)} overload rather than the 3D-aware {@code GamaEnvelope.intersects}
 *       variant, saving the Z-range check on every node visit and every stored-object test.</li>
 *   <li>The four child references ({@code nw/ne/sw/se}) are replaced by a single
 *       {@code volatile QuadNode[] children} array indexed by the 2-bit quadrant code
 *       {@code (py >= halfy ? 2 : 0) | (px >= halfx ? 1 : 0)}.  This cuts the per-node memory footprint
 *       (four separate reference fields → one reference field + one array) and keeps the four pointers
 *       contiguous in the heap, improving spatial locality for the CPU cache.</li>
 *   <li>Nearest-neighbour searches visit the closest partitions first and prune partitions that cannot contain
 *       a closer result. Exact shape distances, including point Z coordinates, are preserved.</li>
 * </ul>
 *
 * @author Werner Randelshofer, adapted by Alexis Drogoul for GAMA
 */
@SuppressWarnings ({ "unchecked", "rawtypes" })
public class GamaQuadTree implements ISpatialIndex {

	static {
		DEBUG.OFF();
	}

	// Child-array indices: NW=0, NE=1, SW=2, SE=3
	// quadrant code = (py >= halfy ? 2 : 0) | (px >= halfx ? 1 : 0)
	private static final int NW = 0, NE = 1, SW = 2, SE = 3;

	/** The root. */
	volatile QuadNode root;

	/** Exact sum of entries stored across all leaves of {@link #root}; 0 means the quadtree is completely empty. */
	int quadTreeLeafEntries;

	/**
	 * Flat uniform spatial hash grid storing in-bounds point agents in dense primitive SoA arrays
	 * ({@code xs[]/ys[]/zs[]}) for O(1) updates and cache-friendly spatial queries. Non-point agents and
	 * out-of-bounds agents fall back to {@link #root}. May be {@code null} for degenerate initial bounds.
	 */
	final FlatPointGrid pointGrid;

	/** The Constant maxCapacity. */
	final static int maxCapacity = 100;

	/** The min size. */
	double minSize = 10;

	/** The parallel. */
	final boolean parallel;

	/**
	 * Creates the spatial index. Concurrent simulations receive a synchronized quadtree.
	 *
	 * @param envelope
	 *            the envelope
	 * @param parallel
	 *            whether the simulation can access the index concurrently
	 * @return the gama quad tree
	 */
	public static ISpatialIndex create(final IEnvelope envelope, final boolean parallel) {
		ISpatialIndex qt = new GamaQuadTree(envelope, parallel);
		if (parallel) return new QuadTreeSynchronizer(qt);
		return qt;
	}

	private record DistanceCandidate(IAgent agent, double distance) {}

	private record NodeCandidate(QuadNode node, double distance) implements Comparable<NodeCandidate> {
		@Override
		public int compareTo(final NodeCandidate other) {
			return Double.compare(distance, other.distance);
		}
	}

	// -------------------------------------------------------------------------
	// QuadTreeSynchronizer
	// -------------------------------------------------------------------------

	/**
	 * The Class QuadTreeSynchronizer.
	 */
	static class QuadTreeSynchronizer implements ISpatialIndex {

		/** The quadtree. */
		private final ISpatialIndex quadtree;

		/**
		 * Shared-read / exclusive-write lock so concurrent parallel spatial queries do not serialize on a single
		 * monitor while structural mutations remain strictly exclusive.
		 */
		private final ReentrantReadWriteLock rwLock = new ReentrantReadWriteLock();
		private final Lock readLock = rwLock.readLock();
		private final Lock writeLock = rwLock.writeLock();

		/**
		 * Instantiates a new quad tree synchronizer.
		 *
		 * @param qt
		 *            the qt
		 */
		public QuadTreeSynchronizer(final ISpatialIndex qt) {
			quadtree = qt;
		}

		@Override
		public void insert(final IAgent agent) {
			writeLock.lock();
			try {
				quadtree.insert(agent);
			} finally {
				writeLock.unlock();
			}
		}

		@Override
		public void remove(final IEnvelope previous, final IAgent agent) {
			writeLock.lock();
			try {
				quadtree.remove(previous, agent);
			} finally {
				writeLock.unlock();
			}
		}

		@Override
		public void update(final IEnvelope previous, final IAgent agent) {
			writeLock.lock();
			try {
				quadtree.update(previous, agent);
			} finally {
				writeLock.unlock();
			}
		}

		@Override
		public IAgent firstAtDistance(final IScope scope, final IShape source, final double dist,
				final IAgentFilter f) {
			readLock.lock();
			try {
				return quadtree.firstAtDistance(scope, source, dist, f);
			} finally {
				readLock.unlock();
			}
		}

		@Override
		public IAgent firstAtDistance(final IScope scope, final IShape source, final double[] distances,
				final IAgentFilter f) {
			readLock.lock();
			try {
				return quadtree.firstAtDistance(scope, source, distances, f);
			} finally {
				readLock.unlock();
			}
		}

		@Override
		public Collection<IAgent> firstAtDistance(final IScope scope, final IShape source,
				final double dist, final IAgentFilter f, final int number, final Collection<IAgent> alreadyChosen) {
			readLock.lock();
			try {
				return quadtree.firstAtDistance(scope, source, dist, f, number, alreadyChosen);
			} finally {
				readLock.unlock();
			}
		}

		@Override
		public Collection<IAgent> allInEnvelope(final IScope scope, final IShape source,
				final IEnvelope envelope, final IAgentFilter f, final boolean contained) {
			readLock.lock();
			try {
				return quadtree.allInEnvelope(scope, source, envelope, f, contained);
			} finally {
				readLock.unlock();
			}
		}

		@Override
		public Collection<IAgent> allInEnvelope(final IScope scope, final IShape source,
				final IEnvelope envelope, final IAgentFilter f, final boolean contained, final boolean shuffle) {
			readLock.lock();
			try {
				return quadtree.allInEnvelope(scope, source, envelope, f, contained, shuffle);
			} finally {
				readLock.unlock();
			}
		}

		@Override
		public Collection<IAgent> allAtDistance(final IScope scope, final IShape source, final double dist,
				final IAgentFilter f) {
			readLock.lock();
			try {
				return quadtree.allAtDistance(scope, source, dist, f);
			} finally {
				readLock.unlock();
			}
		}

		@Override
		public void dispose() {
			writeLock.lock();
			try {
				quadtree.dispose();
			} finally {
				writeLock.unlock();
			}
		}

	}

	// -------------------------------------------------------------------------
	// Constructor
	// -------------------------------------------------------------------------

	/**
	 * Instantiates a new gama quad tree.
	 *
	 * @param bounds
	 *            the bounds
	 * @param sync
	 *            the sync
	 */
	private GamaQuadTree(final IEnvelope bounds, final boolean sync) {
		// AD To address Issue 804, explicitly converts the bounds to an
		// Envelope 2D, so that all computations are made in 2D in the QuadTree
		this.parallel = sync;
		final IEnvelope env = GamaEnvelopeFactory.of(bounds);
		root = new QuadNode(env);
		minSize = bounds.getWidth() / 100d;
		pointGrid = FlatPointGrid.createOrNull(env);
	}

	// -------------------------------------------------------------------------
	// ISpatialIndex — top-level operations
	// -------------------------------------------------------------------------

	@Override
	public void dispose() {
		root.dispose();
		quadTreeLeafEntries = 0;
		if (pointGrid != null) { pointGrid.dispose(); }
	}

	private boolean isCovered(final IEnvelope env) {
		if (env == null) return true;
		if (env.isNull()) return true;
		return covers2D(root.bounds, env);
	}

	// The quadtree is 2D only: the z extent must not be taken into account (see Issue 1248)
	private static boolean covers2D(final IEnvelope b, final IEnvelope env) {
		return env.getMinX() >= b.getMinX() && env.getMaxX() <= b.getMaxX() && env.getMinY() >= b.getMinY()
				&& env.getMaxY() <= b.getMaxY();
	}

	private synchronized void ensureBoundsCover(final IEnvelope env) {
		if (isCovered(env)) return;
		if (!Double.isFinite(env.getMinX() + env.getMaxX() + env.getMinY() + env.getMaxY())) return;
		while (!covers2D(root.bounds, env)) {
			if (!expandRootStep(env)) break;
		}
	}

	private boolean expandRootStep(final IEnvelope env) {
		final IEnvelope b = root.bounds;
		final double w = b.getWidth();
		final double h = b.getHeight();

		if (w <= 0) {
			recreateDegenerateRoot(env, b);
			return false;
		}
		if (h <= 0) {
			recreateDegenerateRoot(env, b);
			return false;
		}

		expandRootBounds(env, b, w, h);
		return true;
	}

	private void recreateDegenerateRoot(final IEnvelope env, final IEnvelope b) {
		final QuadNode oldRoot = root;
		final double minX = Math.min(b.getMinX(), env.getMinX());
		final double maxX = Math.max(b.getMaxX(), env.getMaxX());
		final double minY = Math.min(b.getMinY(), env.getMinY());
		final double maxY = Math.max(b.getMaxY(), env.getMaxY());
		final QuadNode newRoot = new QuadNode(GamaEnvelopeFactory.of(minX, maxX, minY, maxY));

		quadTreeLeafEntries = 0;
		migrateSubtree(oldRoot, newRoot);
		root = newRoot;
	}

	private void migrateSubtree(final QuadNode node, final QuadNode target) {
		if (node == null) return;
		node.objects.forEach((a, e) -> {
			if (a != null && !a.dead() && e != null) {
				if (e instanceof IPoint) {
					target.add((IPoint) e, a);
				} else {
					target.add((IEnvelope) e, a);
				}
			}
		});
		final QuadNode[] ch = node.children;
		if (ch != null) {
			for (final QuadNode child : ch) {
				migrateSubtree(child, target);
			}
		}
	}

	private void expandRootBounds(final IEnvelope env, final IEnvelope b, final double w, final double h) {
		final IEnvelope newEnv = computeExpandedEnvelope2D(env, b, w, h);
		final int oldQuadrant = computeOldQuadrant(env, b);
		final QuadNode newRoot = new QuadNode(newEnv);

		newRoot.children = createExpandedChildren(newRoot, oldQuadrant);
		root = newRoot;
	}

	private IEnvelope computeExpandedEnvelope2D(final IEnvelope env, final IEnvelope b, final double w, final double h) {
		double minX = b.getMinX();
		double maxX = b.getMaxX();
		double minY = b.getMinY();
		double maxY = b.getMaxY();

		if (env.getMinX() < b.getMinX()) minX -= w; else maxX += w;
		if (env.getMinY() < b.getMinY()) minY -= h; else maxY += h;

		return GamaEnvelopeFactory.of(minX, maxX, minY, maxY);
	}

	private int computeOldQuadrant(final IEnvelope env, final IEnvelope b) {
		int quad = 0;
		if (env.getMinY() < b.getMinY()) quad |= 2;
		if (env.getMinX() < b.getMinX()) quad |= 1;
		return quad;
	}

	private QuadNode[] createExpandedChildren(final QuadNode newRoot, final int oldQuadrant) {
		final IEnvelope env = newRoot.bounds;
		final double minX = env.getMinX();
		final double maxX = env.getMaxX();
		final double minY = env.getMinY();
		final double maxY = env.getMaxY();
		final double hx = newRoot.halfx;
		final double hy = newRoot.halfy;

		final QuadNode[] ch = new QuadNode[4];
		ch[oldQuadrant] = root;

		if (oldQuadrant != 0) ch[0] = new QuadNode(GamaEnvelopeFactory.of(minX, hx, minY, hy));
		if (oldQuadrant != 1) ch[1] = new QuadNode(GamaEnvelopeFactory.of(hx, maxX, minY, hy));
		if (oldQuadrant != 2) ch[2] = new QuadNode(GamaEnvelopeFactory.of(minX, hx, hy, maxY));
		if (oldQuadrant != 3) ch[3] = new QuadNode(GamaEnvelopeFactory.of(hx, maxX, hy, maxY));

		return ch;
	}

	@Override
	public void insert(final IAgent agent) {
		if (agent == null) return;
		if (agent.isPoint()) {
			final IPoint loc = agent.getLocation();
			if (loc != null && pointGrid != null && pointGrid.contains(loc.getX(), loc.getY())) {
				pointGrid.insert(agent, loc.getX(), loc.getY(), loc.getZ());
				return;
			}
			final IEnvelope env = agent.getEnvelope();
			if (!isCovered(env)) { ensureBoundsCover(env); }
			root.add(loc, agent);
			return;
		}
		final IEnvelope env = agent.getEnvelope();
		if (!isCovered(env)) { ensureBoundsCover(env); }
		root.add(env, agent);
	}

	@Override
	public void update(final IEnvelope previous, final IAgent agent) {
		if (agent == null) return;
		if (pointGrid != null) {
			final int slot = pointGrid.slotOf(agent);
			if (slot >= 0) {
				if (agent.isPoint()) {
					final IPoint loc = agent.getLocation();
					if (loc != null && pointGrid.contains(loc.getX(), loc.getY())) {
						pointGrid.updateSlot(slot, loc.getX(), loc.getY(), loc.getZ());
						return;
					}
				}
				// Agent either moved outside the flat grid or changed from point to non-point geometry
				pointGrid.removeSlot(slot);
				insert(agent);
				return;
			}
			if (agent.isPoint()) {
				final IPoint loc = agent.getLocation();
				if (loc != null && pointGrid.contains(loc.getX(), loc.getY())) {
					if (previous != null && !previous.isNull()) { removeFromRoot(previous, agent); }
					pointGrid.insert(agent, loc.getX(), loc.getY(), loc.getZ());
					return;
				}
			}
		}
		if (previous != null && !previous.isNull() && previous.getWidth() == 0 && previous.getHeight() == 0
				&& agent.isPoint() && root.updatePoint(previous, agent.getLocation(), agent)) return;
		ISpatialIndex.super.update(previous, agent);
	}

	@Override
	public void remove(final IEnvelope previous, final IAgent agent) {
		if (agent == null) return;
		if (pointGrid != null && pointGrid.remove(agent)) return;
		removeFromRoot(previous, agent);
	}

	private void removeFromRoot(final IEnvelope previous, final IAgent agent) {
		if (quadTreeLeafEntries == 0) return;
		final IEnvelope current = previous == null ? agent.getEnvelope() : previous;
		if (current == null) return;
		if (current.getArea() == 0.0) {
			root.remove(current.center(), agent);
			return;
		}
		root.remove(current, agent);
	}

	// -------------------------------------------------------------------------
	// findIntersects
	// -------------------------------------------------------------------------

	/**
	 * Finds all agents whose stored spatial key (point or envelope) intersects the 2D search region {@code r},
	 * applies the given filter, and shuffles the results for fairness.
	 *
	 * <p>All intersection tests are 2D-only — see class Javadoc for rationale.</p>
	 *
	 * @param scope  the current execution scope
	 * @param source the source shape (passed to the filter)
	 * @param r      the 2D search envelope
	 * @param filter the agent filter
	 * @return the filtered, shuffled collection of intersecting agents
	 */
	protected Collection<IAgent> findIntersects(final IScope scope, final IShape source, final IEnvelope r,
			final IAgentFilter filter) {
		return findIntersects(scope, source, r, filter, true);
	}

	private Collection<IAgent> findIntersects(final IScope scope, final IShape source, final IEnvelope r,
			final IAgentFilter filter, final boolean shuffle) {
		// Fast path: when all indexed agents live in the flat point grid, each agent appears in at most
		// one cell, so no OrderedSet deduplication is required.
		if (quadTreeLeafEntries == 0) {
			if (pointGrid == null || pointGrid.size() == 0) return GamaListFactory.create();
			final List<IAgent> list = new ArrayList<>();
			pointGrid.findIntersects(r, list);
			if (list.isEmpty()) return GamaListFactory.create();
			if (filter != null) { filter.filter(scope, source, list); }
			if (list.isEmpty()) return GamaListFactory.create();
			if (shuffle) { scope.getRandom().shuffleInPlace(list); }
			return list;
		}
		// Addresses Issue 722: explicit shuffle + duplicate removal via ordered-set collector
		final ICollector<IAgent> list = Collector.getOrderedSet();
		if (pointGrid != null && pointGrid.size() > 0) { pointGrid.findIntersects(r, list); }
		root.findIntersects(r, list);
		if (list.isEmpty()) return GamaListFactory.create();
		if (filter != null) { filter.filter(scope, source, list); }
		if (list.isEmpty()) return GamaListFactory.create();
		if (shuffle && list.size() > 1) {
			final List<IAgent> out = new ArrayList<>(list.items());
			scope.getRandom().shuffleInPlace(out);
			return out;
		}
		return list.items();
	}

	// -------------------------------------------------------------------------
	// Distance queries
	// -------------------------------------------------------------------------

	/**
	 * Builds a 2D search envelope centred on {@code source} and expanded by {@code dist}, using
	 * a direct 4-arg factory call when the source is a point to avoid a pool round-trip and a Z copy.
	 */
	private IEnvelope buildSearchEnvelope(final IShape source, final double dist) {
		if (source.isPoint()) {
			final IPoint loc = source.getLocation();
			final double x = loc.getX(), y = loc.getY();
			return GamaEnvelopeFactory.of(Math.nextDown(x - dist), Math.nextUp(x + dist),
					Math.nextDown(y - dist), Math.nextUp(y + dist));
		}
		final IEnvelope env = source.getEnvelope();
		env.init(Math.nextDown(env.getMinX() - dist), Math.nextUp(env.getMaxX() + dist),
				Math.nextDown(env.getMinY() - dist), Math.nextUp(env.getMaxY() + dist));
		return env;
	}

	@Override
	public Collection<IAgent> allAtDistance(final IScope scope, final IShape source, final double dist,
			final IAgentFilter f) {
		if (!(dist >= 0)) return GamaListFactory.create();
		if (pointGrid != null && source.isPoint()) {
			if (quadTreeLeafEntries == 0) {
				if (pointGrid.size() == 0) return GamaListFactory.create();
				final List<IAgent> result = pointGrid.findWithinDistance(source, dist);
				if (result.isEmpty()) return GamaListFactory.create();
				if (f != null) { f.filter(scope, source, result); }
				if (result.isEmpty()) return GamaListFactory.create();
				scope.getRandom().shuffleInPlace(result);
				return result;
			}
			final ICollector<IAgent> list = Collector.getOrderedSet();
			if (pointGrid.size() > 0) { pointGrid.findWithinDistance(source, dist, list); }
			final IEnvelope env = buildSearchEnvelope(source, dist);
			final ICollector<IAgent> quadMatches = Collector.getOrderedSet();
			root.findIntersects(env, quadMatches);
			if (!quadMatches.isEmpty()) {
				quadMatches.items().removeIf(each -> source.euclidianDistanceTo(each) > dist);
				list.addAll(quadMatches.items());
			}
			if (list.isEmpty()) return GamaListFactory.create();
			if (f != null) { f.filter(scope, source, list); }
			if (list.isEmpty()) return GamaListFactory.create();
			if (list.size() > 1) {
				final List<IAgent> out = new ArrayList<>(list.items());
				scope.getRandom().shuffleInPlace(out);
				return out;
			}
			return list.items();
		}
		final IEnvelope env = buildSearchEnvelope(source, dist);
		final Collection<IAgent> candidates = findIntersects(scope, source, env, f, false);
		if (candidates.isEmpty()) return GamaListFactory.create();
		final List<IAgent> result = new ArrayList<>(candidates.size());
		for (final IAgent each : candidates) {
			if (source.euclidianDistanceTo(each) <= dist) { result.add(each); }
		}
		if (result.size() > 1) { scope.getRandom().shuffleInPlace(result); }
		return result;
	}

	@Override
	public Collection<IAgent> firstAtDistance(final IScope scope, final IShape source, final double dist,
			final IAgentFilter f, final int number, final Collection<IAgent> alreadyChosen) {
		final IEnvelope env = buildSearchEnvelope(source, dist);
		final Collection<IAgent> in_square = findIntersects(scope, source, env, f);
		in_square.removeAll(alreadyChosen);
		if (in_square.isEmpty()) return GamaListFactory.create();
		if (in_square.size() <= number) return in_square;
		final Ordering<IShape> ordering =
				Ordering.natural().onResultOf(input -> source.euclidianDistanceTo(input));
		if (number <= 0) return ordering.leastOf(in_square, number);
		final List<DistanceCandidate> candidates = new ArrayList<>(in_square.size());
		for (final IAgent agent : in_square) {
			candidates.add(new DistanceCandidate(agent, source.euclidianDistanceTo(agent)));
		}
		final List<DistanceCandidate> nearest = Ordering.<Double>natural()
				.onResultOf(DistanceCandidate::distance).leastOf(candidates, number);
		final List<IAgent> result = new ArrayList<>(nearest.size());
		for (final DistanceCandidate candidate : nearest) { result.add(candidate.agent()); }
		return result;
	}

	@Override
	public IAgent firstAtDistance(final IScope scope, final IShape source, final double dist, final IAgentFilter f) {
		if (!(dist > 0)) return null;
		final List<IAgent> nearest = new ArrayList<>();
		double best = dist;
		if (pointGrid != null && pointGrid.size() > 0) {
			best = pointGrid.searchNearest(scope, source, dist, f, best, nearest);
		}
		if (quadTreeLeafEntries > 0) {
			final IEnvelope env = source.getEnvelope();
			final PriorityQueue<NodeCandidate> pending = new PriorityQueue<>();
			final Set<IAgent> visited = Collections.newSetFromMap(new IdentityHashMap<>());
			final List<IAgent> candidates = new ArrayList<>();
			final QuadNode start = root;
			final double startDist = distanceToBounds(env, start.bounds);
			if (startDist <= best) { pending.add(new NodeCandidate(start, startDist)); }
			while (!pending.isEmpty()) {
				final NodeCandidate next = pending.poll();
				if (next.distance() > best) break;
				final QuadNode[] children = next.node().children;
				if (children != null) {
					for (final QuadNode child : children) {
						final double distance = distanceToBounds(env, child.bounds);
						if (distance <= best) { pending.add(new NodeCandidate(child, distance)); }
					}
					continue;
				}
				candidates.clear();
				next.node().objects.forEach((agent, key) -> {
					if (key != null && visited.add(agent)) { candidates.add(agent); }
				});
				if (f != null) { f.filter(scope, source, candidates); }
				for (final IAgent agent : candidates) {
					final double distance = agent.euclidianDistanceTo(source);
					if (distance < best) {
						best = distance;
						nearest.clear();
					}
					if (distance == best && distance < dist) { nearest.add(agent); }
				}
			}
		}
		if (nearest.isEmpty()) return null;
		return nearest.get(nearest.size() == 1 ? 0 : scope.getRandom().between(0, nearest.size() - 1));
	}

	@Override
	public IAgent firstAtDistance(final IScope scope, final IShape source, final double[] distances,
			final IAgentFilter f) {
		return distances.length == 0 ? null : firstAtDistance(scope, source, distances[distances.length - 1], f);
	}

	private static double distanceToBounds(final IEnvelope source, final IEnvelope bounds) {
		final double dx = Math.max(0,
				Math.max(bounds.getMinX() - source.getMaxX(), source.getMinX() - bounds.getMaxX()));
		final double dy = Math.max(0,
				Math.max(bounds.getMinY() - source.getMaxY(), source.getMinY() - bounds.getMaxY()));
		final double d2 = dx * dx + dy * dy;
		return Math.nextDown(Double.isFinite(d2) ? Math.sqrt(d2) : Math.hypot(dx, dy));
	}

	@Override
	public Collection<IAgent> allInEnvelope(final IScope scope, final IShape source, final IEnvelope envelope,
			final IAgentFilter f, final boolean contained) {
		return findIntersects(scope, source, envelope, f);
	}

	@Override
	public Collection<IAgent> allInEnvelope(final IScope scope, final IShape source, final IEnvelope envelope,
			final IAgentFilter f, final boolean contained, final boolean shuffle) {
		return findIntersects(scope, source, envelope, f, shuffle);
	}

	// =========================================================================
	// QuadNode inner class
	// =========================================================================

	/**
	 * An internal node of the {@link GamaQuadTree}.
	 *
	 * <h3>2D-specific optimisations applied here</h3>
	 * <ol>
	 *   <li><b>Single {@code children} array:</b> the four child references that were previously four separate
	 *       {@code volatile QuadNode} fields ({@code nw, ne, sw, se}) are now stored in a single
	 *       {@code volatile QuadNode[] children} array of length 4.  A node is a leaf when
	 *       {@code children == null}.  This reduces the per-node memory footprint and keeps the four pointers
	 *       contiguous in the heap, which is better for CPU-cache prefetch when all four children are
	 *       visited during {@link #findIntersects}.</li>
	 *   <li><b>{@code intersects2D} everywhere:</b> every intersection test — both for node-bounds pruning
	 *       and for the per-object test in leaf nodes — calls {@link IIntersectable#intersects2D} instead
	 *       of the full 3D {@code intersects}, saving the two Z-range comparisons on every call.</li>
	 *   <li><b>Quadrant index arithmetic:</b> {@link #quadrant(IPoint)} computes the child index as
	 *       {@code (py >= halfy ? 2 : 0) | (px >= halfx ? 1 : 0)}, which is two comparisons + one OR
	 *       rather than the previous four comparisons + two boolean temporaries + a ternary chain.</li>
	 * </ol>
	 */
	private class QuadNode {

		/** The 2D bounding box of this node (always flat — Z = [0, 0]). */
		final IEnvelope bounds;

		/** The mid-point in the X direction. */
		protected final double halfx;
		/** The mid-point in the Y direction. */
		protected final double halfy;

		/**
		 * Child nodes: [NW=0, NE=1, SW=2, SE=3].
		 * {@code null} while this node is a leaf; a non-null 4-element array after the first split.
		 * Declared {@code volatile} so that a reader thread that sees a non-null array also sees all
		 * writes to the individual elements performed by the splitting thread (safe publication).
		 */
		protected volatile QuadNode[] children;

		/**
		 * Agents stored in this leaf node, mapped to their 2D spatial key
		 * ({@link IPoint} for point agents, {@link IEnvelope} for non-point agents).
		 * Insertion order is preserved (addresses Issue 722).
		 */
		protected final Map<IAgent, IIntersectable> objects =
				parallel ? GamaMapFactory.synchronizedOrderedMap() : GamaMapFactory.create();

		/** Whether this node is allowed to split further. */
		protected final boolean canSplit;

		/**
		 * Instantiates a new quad node.
		 *
		 * @param bounds the 2D bounding box of this node
		 */
		public QuadNode(final IEnvelope bounds) {
			this.bounds = bounds;
			final double hw = bounds.getWidth();
			final double hh = bounds.getHeight();
			halfx = bounds.getMinX() + hw / 2;
			halfy = bounds.getMinY() + hh / 2;
			canSplit = hw > minSize && hh > minSize;
		}

		// ------------------------------------------------------------------
		// Lifecycle
		// ------------------------------------------------------------------

		/**
		 * Recursively clears this node and its children.
		 */
		public void dispose() {
			objects.clear();
			final QuadNode[] ch = children;
			if (ch != null) {
				for (QuadNode c : ch) { if (c != null) { c.dispose(); } }
				children = null;
			}
		}

		// ------------------------------------------------------------------
		// Navigation
		// ------------------------------------------------------------------

		/**
		 * Returns the child index (0–3) for a 2D point using direct arithmetic.
		 *
		 * <p>Index layout: NW=0, NE=1, SW=2, SE=3, i.e.
		 * {@code (py >= halfy ? 2 : 0) | (px >= halfx ? 1 : 0)}.</p>
		 *
		 * @param p the point to locate
		 * @return the child-array index (0, 1, 2, or 3)
		 */
		private int quadrant(final IPoint p) {
			return (p.getY() >= halfy ? 2 : 0) | (p.getX() >= halfx ? 1 : 0);
		}

		// ------------------------------------------------------------------
		// Insertion
		// ------------------------------------------------------------------

		private void add(final IPoint p, final IAgent a) {
			trySplit();
			final QuadNode[] ch = children;
			if (ch == null) {
				if (objects.put(a, p) == null) { quadTreeLeafEntries++; }
			} else {
				ch[quadrant(p)].add(p, a);
			}
		}

		private void add(final IEnvelope e, final IAgent a) {
			trySplit();
			final QuadNode[] ch = children;
			if (ch == null) {
				if (objects.put(a, e) == null) { quadTreeLeafEntries++; }
			} else {
				// 2D intersection: env agents may span multiple quadrants
				if (ch[NW].bounds.intersects2D(e)) { ch[NW].add(e, a); }
				if (ch[NE].bounds.intersects2D(e)) { ch[NE].add(e, a); }
				if (ch[SW].bounds.intersects2D(e)) { ch[SW].add(e, a); }
				if (ch[SE].bounds.intersects2D(e)) { ch[SE].add(e, a); }
			}
		}

		private void trySplit() {
			if (children == null && canSplit && objects.size() >= maxCapacity) { split(); }
		}

		// ------------------------------------------------------------------
		// Removal
		// ------------------------------------------------------------------

		private void remove(final IPoint p, final IShape a) {
			final QuadNode[] ch = children;
			if (ch == null) {
				if (objects.remove(a) != null) { quadTreeLeafEntries--; }
			} else {
				ch[quadrant(p)].remove(p, a);
			}
		}

		private boolean updatePoint(final IEnvelope previous, final IPoint point, final IAgent agent) {
			final QuadNode[] ch = children;
			if (ch != null) {
				final int oldQuadrant = (previous.getMinY() >= halfy ? 2 : 0)
						| (previous.getMinX() >= halfx ? 1 : 0);
				return oldQuadrant == quadrant(point) && ch[oldQuadrant].updatePoint(previous, point, agent);
			}
			if (!point.intersects2D(bounds)) return false;
			final IIntersectable old = objects.get(agent);
			if (!(old instanceof IPoint)) return false;
			objects.put(agent, point);
			return true;
		}

		private void remove(final IEnvelope e, final IShape a) {
			final QuadNode[] ch = children;
			if (ch == null) {
				if (objects.remove(a) != null) { quadTreeLeafEntries--; }
			} else {
				if (ch[NW].bounds.intersects2D(e)) { ch[NW].remove(e, a); }
				if (ch[NE].bounds.intersects2D(e)) { ch[NE].remove(e, a); }
				if (ch[SW].bounds.intersects2D(e)) { ch[SW].remove(e, a); }
				if (ch[SE].bounds.intersects2D(e)) { ch[SE].remove(e, a); }
			}
		}

		// ------------------------------------------------------------------
		// Split
		// ------------------------------------------------------------------

		private void split() {
			try {
				final double maxx = bounds.getMaxX();
				final double minx = bounds.getMinX();
				final double miny = bounds.getMinY();
				final double maxy = bounds.getMaxY();
				final QuadNode[] ch = new QuadNode[4];
				ch[NW] = new QuadNode(GamaEnvelopeFactory.of(minx, halfx, miny, halfy));
				ch[NE] = new QuadNode(GamaEnvelopeFactory.of(halfx, maxx, miny, halfy));
				ch[SW] = new QuadNode(GamaEnvelopeFactory.of(minx, halfx, halfy, maxy));
				ch[SE] = new QuadNode(GamaEnvelopeFactory.of(halfx, maxx, halfy, maxy));
				// Redistribute existing agents directly into the child nodes.
				// MUST NOT call this.add() here: children is still null at this point,
				// so this.add() → this.trySplit() → this.split() again → StackOverflowError.
				// Calling ch[i].add() directly bypasses trySplit() on this node entirely.
				objects.forEach((a, e) -> {
					if (a != null && !a.dead()) {
						if (e instanceof IPoint p) {
							ch[quadrant(p)].add(p, a);
						} else if (e instanceof IEnvelope ge) {
							if (ch[NW].bounds.intersects2D(ge)) { ch[NW].add(ge, a); }
							if (ch[NE].bounds.intersects2D(ge)) { ch[NE].add(ge, a); }
							if (ch[SW].bounds.intersects2D(ge)) { ch[SW].add(ge, a); }
							if (ch[SE].bounds.intersects2D(ge)) { ch[SE].add(ge, a); }
						}
					}
				});
				// Publish the new children array. Volatile write: any thread that
				// reads a non-null children also sees all writes made above.
				children = ch;
			} finally {
				quadTreeLeafEntries -= objects.size();
				objects.clear();
			}
		}

		// ------------------------------------------------------------------
		// Query
		// ------------------------------------------------------------------

		/**
		 * Recursively collects all agents whose 2D spatial key intersects the search envelope {@code r}.
		 *
		 * <p>
		 * Both the node-bounds pruning check and the per-object leaf check use
		 * {@link IIntersectable#intersects2D} / the JTS XY-only {@code Envelope.intersects} overload.
		 * Since the quadtree is always 2D, this avoids the Z-range comparisons in
		 * {@link gama.api.utils.geometry.GamaEnvelope#intersects(org.locationtech.jts.geom.Envelope)}.
		 * </p>
		 *
		 * @param r      the 2D search envelope
		 * @param result the collector to which matching agents are added
		 */
		public void findIntersects(final IEnvelope r, final Collection<IAgent> result) {
			// 2D-only node bounds check: skips Z comparison in GamaEnvelope.intersects
			if (!bounds.intersects2D(r)) return;
			final QuadNode[] ch = children;
			if (ch == null) {
				objects.forEach((a, e) -> {
					// 2D-only per-object intersection: point keys use super.intersects(Envelope)
					// (XY only), envelope keys use GamaEnvelope.intersects2D (XY only)
					if (e != null && e.intersects2D(r)) { result.add(a); }
				});
			} else {
				ch[NW].findIntersects(r, result);
				ch[NE].findIntersects(r, result);
				ch[SW].findIntersects(r, result);
				ch[SE].findIntersects(r, result);
			}
		}

	}

	// =========================================================================
	// FlatPointGrid — cache-friendly uniform spatial hash for point agents
	// =========================================================================

	/**
	 * Flat uniform 2D grid with densely packed Structure-of-Arrays coordinates ({@code xs[]/ys[]/zs[]}) and
	 * primitive intrusive doubly-linked cell chains ({@code cellHead[]}, {@code next[]}, {@code prev[]}).
	 *
	 * <p>
	 * Avoids per-node {@code LinkedHashMap} churn on mobile point updates (same-cell updates perform two/three
	 * array writes with zero allocations), skips {@code Math.sqrt} during {@code at_distance} filtering, and
	 * replaces {@code PriorityQueue} nearest-neighbour searches with concentric cell-ring expansion.
	 * </p>
	 */
	private static final class FlatPointGrid {

		private static final int TARGET_CELLS = 4096;
		private static final int MIN_DIM = 8;
		private static final int MAX_DIM = 256;
		private static final int MAX_CELLS = MAX_DIM * MAX_DIM;
		private static final int LINEAR_SCAN_THRESHOLD = 128;

		private final double minX, maxX, minY, maxY;
		private final double width, height;

		private int cols, rows;
		private double cellW, cellH;
		private double invCellW, invCellH;
		private int[] cellHead;

		// Densely packed active point entries in [0 .. count - 1]
		private int count;
		private IAgent[] agents;
		private double[] xs;
		private double[] ys;
		private double[] zs;
		private int[] next;
		private int[] prev;
		private int[] cellOf;
		private boolean hasNonZeroZ;

		private final IdentityToIntMap slotMap;

		static FlatPointGrid createOrNull(final IEnvelope bounds) {
			if (bounds == null || bounds.isNull()) return null;
			final double w = bounds.getWidth();
			final double h = bounds.getHeight();
			if (!(w > 0 && h > 0 && Double.isFinite(w + h + bounds.getMinX() + bounds.getMinY()))) return null;
			return new FlatPointGrid(bounds.getMinX(), bounds.getMaxX(), bounds.getMinY(), bounds.getMaxY(), w, h);
		}

		private FlatPointGrid(final double minX, final double maxX, final double minY, final double maxY,
				final double width, final double height) {
			this.minX = minX;
			this.maxX = maxX;
			this.minY = minY;
			this.maxY = maxY;
			this.width = width;
			this.height = height;

			final double aspect = width / height;
			this.cols = Math.clamp((int) Math.round(Math.sqrt(TARGET_CELLS * aspect)), MIN_DIM, MAX_DIM);
			this.rows = Math.clamp((int) Math.round(Math.sqrt(TARGET_CELLS / aspect)), MIN_DIM, MAX_DIM);
			initGridGeometry();

			final int cap = 64;
			this.agents = new IAgent[cap];
			this.xs = new double[cap];
			this.ys = new double[cap];
			this.zs = new double[cap];
			this.next = new int[cap];
			this.prev = new int[cap];
			this.cellOf = new int[cap];
			this.slotMap = new IdentityToIntMap(cap);
		}

		private void initGridGeometry() {
			this.cellW = width / cols;
			this.cellH = height / rows;
			this.invCellW = cols / width;
			this.invCellH = rows / height;
			this.cellHead = new int[cols * rows];
			Arrays.fill(this.cellHead, -1);
		}

		int size() { return count; }

		boolean contains(final double x, final double y) {
			return x >= minX && x <= maxX && y >= minY && y <= maxY;
		}

		int slotOf(final IAgent agent) { return slotMap.get(agent); }

		private int clampCol(final double x) {
			final int c = (int) Math.floor((x - minX) * invCellW);
			return c < 0 ? 0 : c >= cols ? cols - 1 : c;
		}

		private int clampRow(final double y) {
			final int r = (int) Math.floor((y - minY) * invCellH);
			return r < 0 ? 0 : r >= rows ? rows - 1 : r;
		}

		private int cellIndex(final double x, final double y) {
			int c = (int) ((x - minX) * invCellW);
			if (c < 0) { c = 0; } else if (c >= cols) { c = cols - 1; }
			int r = (int) ((y - minY) * invCellH);
			if (r < 0) { r = 0; } else if (r >= rows) { r = rows - 1; }
			return r * cols + c;
		}

		void insert(final IAgent agent, final double x, final double y, final double rawZ) {
			final int existing = slotMap.get(agent);
			if (existing >= 0) {
				updateSlot(existing, x, y, rawZ);
				return;
			}
			if (count == agents.length) { growStorage(); }
			final int slot = count++;
			final double z = Double.isNaN(rawZ) ? 0.0 : rawZ;
			if (z != 0.0) { hasNonZeroZ = true; }
			final int cell = cellIndex(x, y);
			agents[slot] = agent;
			xs[slot] = x;
			ys[slot] = y;
			zs[slot] = z;
			cellOf[slot] = cell;
			linkIntoCell(slot, cell);
			slotMap.put(agent, slot);
			if (count > cellHead.length * 8 && cellHead.length < MAX_CELLS) { refineGrid(); }
		}

		void updateSlot(final int slot, final double x, final double y, final double rawZ) {
			final double z = Double.isNaN(rawZ) ? 0.0 : rawZ;
			if (z != 0.0) { hasNonZeroZ = true; }
			xs[slot] = x;
			ys[slot] = y;
			zs[slot] = z;
			final int newCell = cellIndex(x, y);
			final int oldCell = cellOf[slot];
			if (newCell != oldCell) {
				unlinkFromCell(slot, oldCell);
				cellOf[slot] = newCell;
				linkIntoCell(slot, newCell);
			}
		}

		boolean remove(final IAgent agent) {
			final int slot = slotMap.remove(agent);
			if (slot < 0) return false;
			removeSlotAfterMapRemoval(slot);
			return true;
		}

		void removeSlot(final int slot) {
			slotMap.remove(agents[slot]);
			removeSlotAfterMapRemoval(slot);
		}

		private void removeSlotAfterMapRemoval(final int slot) {
			unlinkFromCell(slot, cellOf[slot]);
			final int last = --count;
			if (slot != last) {
				final IAgent moved = agents[last];
				final int movedCell = cellOf[last];
				final int movedPrev = prev[last];
				final int movedNext = next[last];
				agents[slot] = moved;
				xs[slot] = xs[last];
				ys[slot] = ys[last];
				zs[slot] = zs[last];
				cellOf[slot] = movedCell;
				prev[slot] = movedPrev;
				next[slot] = movedNext;
				if (movedPrev == -1) {
					cellHead[movedCell] = slot;
				} else {
					next[movedPrev] = slot;
				}
				if (movedNext != -1) { prev[movedNext] = slot; }
				slotMap.put(moved, slot);
			}
			agents[last] = null;
		}

		private void linkIntoCell(final int slot, final int cell) {
			final int head = cellHead[cell];
			prev[slot] = -1;
			next[slot] = head;
			if (head != -1) { prev[head] = slot; }
			cellHead[cell] = slot;
		}

		private void unlinkFromCell(final int slot, final int cell) {
			final int p = prev[slot];
			final int n = next[slot];
			if (p == -1) {
				cellHead[cell] = n;
			} else {
				next[p] = n;
			}
			if (n != -1) { prev[n] = p; }
		}

		private void growStorage() {
			final int newCap = agents.length << 1;
			agents = Arrays.copyOf(agents, newCap);
			xs = Arrays.copyOf(xs, newCap);
			ys = Arrays.copyOf(ys, newCap);
			zs = Arrays.copyOf(zs, newCap);
			next = Arrays.copyOf(next, newCap);
			prev = Arrays.copyOf(prev, newCap);
			cellOf = Arrays.copyOf(cellOf, newCap);
		}

		private void refineGrid() {
			final int newCols = Math.min(MAX_DIM, cols << 1);
			final int newRows = Math.min(MAX_DIM, rows << 1);
			if (newCols == cols && newRows == rows) return;
			cols = newCols;
			rows = newRows;
			initGridGeometry();
			for (int s = 0; s < count; s++) {
				final int cell = cellIndex(xs[s], ys[s]);
				cellOf[s] = cell;
				linkIntoCell(s, cell);
			}
		}

		void dispose() {
			Arrays.fill(agents, 0, count, null);
			Arrays.fill(cellHead, -1);
			slotMap.clear();
			count = 0;
			hasNonZeroZ = false;
		}

		// ------------------------------------------------------------------
		// Envelope & range queries
		// ------------------------------------------------------------------

		void findIntersects(final IEnvelope r, final Collection<IAgent> out) {
			if (count == 0 || r == null || r.isNull()) return;
			final double qMinX = r.getMinX(), qMaxX = r.getMaxX();
			final double qMinY = r.getMinY(), qMaxY = r.getMaxY();
			if (qMaxX < minX || qMinX > maxX || qMaxY < minY || qMinY > maxY) return;

			final int c0 = clampCol(qMinX);
			final int c1 = clampCol(qMaxX);
			final int r0 = clampRow(qMinY);
			final int r1 = clampRow(qMaxY);
			final long queryCells = (long) (c1 - c0 + 1) * (r1 - r0 + 1);

			if (count <= LINEAR_SCAN_THRESHOLD || queryCells > count) {
				for (int s = 0; s < count; s++) {
					final double x = xs[s];
					final double y = ys[s];
					if (x >= qMinX && x <= qMaxX && y >= qMinY && y <= qMaxY) { out.add(agents[s]); }
				}
				return;
			}

			for (int row = r0; row <= r1; row++) {
				final int rowOff = row * cols;
				for (int col = c0; col <= c1; col++) {
					for (int s = cellHead[rowOff + col]; s != -1; s = next[s]) {
						final double x = xs[s];
						final double y = ys[s];
						if (x >= qMinX && x <= qMaxX && y >= qMinY && y <= qMaxY) { out.add(agents[s]); }
					}
				}
			}
		}

		List<IAgent> findWithinDistance(final IShape source, final double dist) {
			final List<IAgent> result = new ArrayList<>();
			findWithinDistance(source, dist, result);
			return result;
		}

		void findWithinDistance(final IShape source, final double dist, final Collection<IAgent> out) {
			if (count == 0) return;
			final IPoint loc = source.getLocation();
			final double sx = loc.getX();
			final double sy = loc.getY();
			final double rawSz = loc.getZ();
			final double sz = Double.isNaN(rawSz) ? 0.0 : rawSz;
			final double qMinX = Math.nextDown(sx - dist);
			final double qMaxX = Math.nextUp(sx + dist);
			final double qMinY = Math.nextDown(sy - dist);
			final double qMaxY = Math.nextUp(sy + dist);
			if (qMaxX < minX || qMinX > maxX || qMaxY < minY || qMinY > maxY) return;

			final boolean useZ = hasNonZeroZ || sz != 0.0;
			final double distSq = dist * dist;
			final boolean finiteSq = Double.isFinite(distSq);
			final double distSqHi = finiteSq ? Math.nextUp(distSq) : Double.POSITIVE_INFINITY;
			final double distSqLo = finiteSq ? Math.nextDown(distSq) : Double.NEGATIVE_INFINITY;

			final int c0 = clampCol(qMinX);
			final int c1 = clampCol(qMaxX);
			final int r0 = clampRow(qMinY);
			final int r1 = clampRow(qMaxY);
			final long queryCells = (long) (c1 - c0 + 1) * (r1 - r0 + 1);

			if (count <= LINEAR_SCAN_THRESHOLD || queryCells > count) {
				if (!useZ) {
					for (int s = 0; s < count; s++) {
						final double dx = xs[s] - sx;
						final double dy = ys[s] - sy;
						final double d2 = dx * dx + dy * dy;
						if (d2 <= distSqLo || (d2 <= distSqHi && Math.sqrt(d2) <= dist)) { out.add(agents[s]); }
					}
				} else {
					for (int s = 0; s < count; s++) {
						final double dx = xs[s] - sx;
						final double dy = ys[s] - sy;
						final double dz = zs[s] - sz;
						final double d2 = dx * dx + dy * dy + dz * dz;
						if (d2 <= distSqLo || (d2 <= distSqHi && Math.sqrt(d2) <= dist)) { out.add(agents[s]); }
					}
				}
				return;
			}

			if (!useZ) {
				for (int row = r0; row <= r1; row++) {
					final int rowOff = row * cols;
					for (int col = c0; col <= c1; col++) {
						for (int s = cellHead[rowOff + col]; s != -1; s = next[s]) {
							final double dx = xs[s] - sx;
							final double dy = ys[s] - sy;
							final double d2 = dx * dx + dy * dy;
							if (d2 <= distSqLo || (d2 <= distSqHi && Math.sqrt(d2) <= dist)) { out.add(agents[s]); }
						}
					}
				}
			} else {
				for (int row = r0; row <= r1; row++) {
					final int rowOff = row * cols;
					for (int col = c0; col <= c1; col++) {
						for (int s = cellHead[rowOff + col]; s != -1; s = next[s]) {
							final double dx = xs[s] - sx;
							final double dy = ys[s] - sy;
							final double dz = zs[s] - sz;
							final double d2 = dx * dx + dy * dy + dz * dz;
							if (d2 <= distSqLo || (d2 <= distSqHi && Math.sqrt(d2) <= dist)) { out.add(agents[s]); }
						}
					}
				}
			}
		}

		// ------------------------------------------------------------------
		// Nearest-neighbour query (concentric cell-ring expansion)
		// ------------------------------------------------------------------

		private static double sqUpperBound(final double d) {
			final double sq = d * d;
			return Double.isInfinite(sq) ? Double.POSITIVE_INFINITY : Math.nextUp(sq);
		}

		double searchNearest(final IScope scope, final IShape source, final double maxDist, final IAgentFilter f,
				final double best, final List<IAgent> nearest) {
			if (source.isPoint()) return searchNearestFromPoint(scope, source, maxDist, f, best, nearest);
			return searchNearestFromShape(scope, source, maxDist, f, best, nearest);
		}

		private double searchNearestFromPoint(final IScope scope, final IShape source, final double maxDist,
				final IAgentFilter f, double best, final List<IAgent> nearest) {
			final IPoint loc = source.getLocation();
			final double sx = loc.getX();
			final double sy = loc.getY();
			final double rawSz = loc.getZ();
			final double sz = Double.isNaN(rawSz) ? 0.0 : rawSz;
			final boolean useZ = hasNonZeroZ || sz != 0.0;
			final List<IAgent> candidates = new ArrayList<>(16);
			double bestSqLimit = sqUpperBound(best);

			if (count <= LINEAR_SCAN_THRESHOLD) {
				for (int s = 0; s < count; s++) {
					final double dx = xs[s] - sx;
					final double dy = ys[s] - sy;
					double d2 = dx * dx + dy * dy;
					if (useZ) {
						final double dz = zs[s] - sz;
						d2 += dz * dz;
					}
					if (d2 <= bestSqLimit) { candidates.add(agents[s]); }
				}
				return evaluatePointCandidates(scope, source, sx, sy, sz, useZ, maxDist, f, candidates, best, nearest);
			}

			final int sc = clampCol(sx);
			final int sr = clampRow(sy);

			collectCellWithinSq(sr * cols + sc, sx, sy, sz, useZ, bestSqLimit, candidates);
			if (!candidates.isEmpty()) {
				best = evaluatePointCandidates(scope, source, sx, sy, sz, useZ, maxDist, f, candidates, best, nearest);
				bestSqLimit = sqUpperBound(best);
			}

			final int maxRing = Math.max(Math.max(sc, cols - 1 - sc), Math.max(sr, rows - 1 - sr));
			for (int ring = 1; ring <= maxRing; ring++) {
				final double dxRight = sc + ring < cols
						? Math.max(0.0, Math.nextDown(minX + (sc + ring) * cellW) - sx) : Double.POSITIVE_INFINITY;
				final double dxLeft = sc - ring >= 0
						? Math.max(0.0, sx - Math.nextUp(minX + (sc - ring + 1) * cellW)) : Double.POSITIVE_INFINITY;
				final double dyTop = sr + ring < rows
						? Math.max(0.0, Math.nextDown(minY + (sr + ring) * cellH) - sy) : Double.POSITIVE_INFINITY;
				final double dyBot = sr - ring >= 0
						? Math.max(0.0, sy - Math.nextUp(minY + (sr - ring + 1) * cellH)) : Double.POSITIVE_INFINITY;
				final double ringMinDist = Math.min(Math.min(dxRight, dxLeft), Math.min(dyTop, dyBot));
				if (ringMinDist > best || (best == maxDist && ringMinDist >= maxDist)) break;

				candidates.clear();
				final int cMin = Math.max(0, sc - ring);
				final int cMax = Math.min(cols - 1, sc + ring);
				if (sr + ring < rows) {
					final int rowOff = (sr + ring) * cols;
					for (int c = cMin; c <= cMax; c++) {
						collectCellWithinSq(rowOff + c, sx, sy, sz, useZ, bestSqLimit, candidates);
					}
				}
				if (sr - ring >= 0) {
					final int rowOff = (sr - ring) * cols;
					for (int c = cMin; c <= cMax; c++) {
						collectCellWithinSq(rowOff + c, sx, sy, sz, useZ, bestSqLimit, candidates);
					}
				}
				final int rInnerMin = Math.max(0, sr - ring + 1);
				final int rInnerMax = Math.min(rows - 1, sr + ring - 1);
				if (sc - ring >= 0) {
					final int c = sc - ring;
					for (int r = rInnerMin; r <= rInnerMax; r++) {
						collectCellWithinSq(r * cols + c, sx, sy, sz, useZ, bestSqLimit, candidates);
					}
				}
				if (sc + ring < cols) {
					final int c = sc + ring;
					for (int r = rInnerMin; r <= rInnerMax; r++) {
						collectCellWithinSq(r * cols + c, sx, sy, sz, useZ, bestSqLimit, candidates);
					}
				}

				if (!candidates.isEmpty()) {
					best = evaluatePointCandidates(scope, source, sx, sy, sz, useZ, maxDist, f, candidates, best,
							nearest);
					bestSqLimit = sqUpperBound(best);
				}
			}
			return best;
		}

		private void collectCellWithinSq(final int cellIdx, final double sx, final double sy, final double sz,
				final boolean useZ, final double bestSqLimit, final List<IAgent> candidates) {
			int s = cellHead[cellIdx];
			if (s == -1) return;
			if (!useZ) {
				for (; s != -1; s = next[s]) {
					final double dx = xs[s] - sx;
					final double dy = ys[s] - sy;
					if (dx * dx + dy * dy <= bestSqLimit) { candidates.add(agents[s]); }
				}
			} else {
				for (; s != -1; s = next[s]) {
					final double dx = xs[s] - sx;
					final double dy = ys[s] - sy;
					final double dz = zs[s] - sz;
					if (dx * dx + dy * dy + dz * dz <= bestSqLimit) { candidates.add(agents[s]); }
				}
			}
		}

		private double evaluatePointCandidates(final IScope scope, final IShape source, final double sx,
				final double sy, final double sz, final boolean useZ, final double maxDist, final IAgentFilter f,
				final List<IAgent> candidates, double best, final List<IAgent> nearest) {
			if (candidates.isEmpty()) return best;
			if (f != null) { f.filter(scope, source, candidates); }
			for (int i = 0, n = candidates.size(); i < n; i++) {
				final IAgent agent = candidates.get(i);
				final int slot = slotMap.get(agent);
				final double distance;
				if (slot >= 0) {
					final double dx = xs[slot] - sx;
					final double dy = ys[slot] - sy;
					final double dz = useZ ? zs[slot] - sz : 0.0;
					distance = Math.sqrt(dx * dx + dy * dy + dz * dz);
				} else {
					distance = agent.euclidianDistanceTo(source);
				}
				if (distance < best) {
					best = distance;
					nearest.clear();
				}
				if (distance == best && distance < maxDist) { nearest.add(agent); }
			}
			return best;
		}

		private double searchNearestFromShape(final IScope scope, final IShape source, final double maxDist,
				final IAgentFilter f, double best, final List<IAgent> nearest) {
			final IEnvelope env = source.getEnvelope();
			final double eMinX = env.getMinX(), eMaxX = env.getMaxX();
			final double eMinY = env.getMinY(), eMaxY = env.getMaxY();
			final List<IAgent> candidates = new ArrayList<>(16);
			double bestSqLimit = sqUpperBound(best);

			final int c0 = clampCol(eMinX);
			final int c1 = clampCol(eMaxX);
			final int r0 = clampRow(eMinY);
			final int r1 = clampRow(eMaxY);
			final long seedCells = (long) (c1 - c0 + 1) * (r1 - r0 + 1);

			if (count <= LINEAR_SCAN_THRESHOLD || seedCells >= count) {
				for (int s = 0; s < count; s++) {
					final double dx = Math.max(0.0, Math.max(eMinX - xs[s], xs[s] - eMaxX));
					final double dy = Math.max(0.0, Math.max(eMinY - ys[s], ys[s] - eMaxY));
					if (dx * dx + dy * dy <= bestSqLimit) { candidates.add(agents[s]); }
				}
				return evaluateShapeCandidates(scope, source, maxDist, f, candidates, best, nearest);
			}

			// Ring 0: all cells overlapping the source envelope
			for (int r = r0; r <= r1; r++) {
				final int rowOff = r * cols;
				for (int c = c0; c <= c1; c++) {
					collectCellWithinEnvSq(rowOff + c, eMinX, eMaxX, eMinY, eMaxY, bestSqLimit, candidates);
				}
			}
			if (!candidates.isEmpty()) {
				best = evaluateShapeCandidates(scope, source, maxDist, f, candidates, best, nearest);
				bestSqLimit = sqUpperBound(best);
			}

			final int maxRing = Math.max(Math.max(c0, cols - 1 - c1), Math.max(r0, rows - 1 - r1));
			for (int ring = 1; ring <= maxRing; ring++) {
				final double dxRight = c1 + ring < cols
						? Math.max(0.0, Math.nextDown(minX + (c1 + ring) * cellW) - eMaxX) : Double.POSITIVE_INFINITY;
				final double dxLeft = c0 - ring >= 0
						? Math.max(0.0, eMinX - Math.nextUp(minX + (c0 - ring + 1) * cellW)) : Double.POSITIVE_INFINITY;
				final double dyTop = r1 + ring < rows
						? Math.max(0.0, Math.nextDown(minY + (r1 + ring) * cellH) - eMaxY) : Double.POSITIVE_INFINITY;
				final double dyBot = r0 - ring >= 0
						? Math.max(0.0, eMinY - Math.nextUp(minY + (r0 - ring + 1) * cellH)) : Double.POSITIVE_INFINITY;
				final double ringMinDist = Math.min(Math.min(dxRight, dxLeft), Math.min(dyTop, dyBot));
				if (ringMinDist > best || (best == maxDist && ringMinDist >= maxDist)) break;

				candidates.clear();
				final int cMin = Math.max(0, c0 - ring);
				final int cMax = Math.min(cols - 1, c1 + ring);
				if (r1 + ring < rows) {
					final int rowOff = (r1 + ring) * cols;
					for (int c = cMin; c <= cMax; c++) {
						collectCellWithinEnvSq(rowOff + c, eMinX, eMaxX, eMinY, eMaxY, bestSqLimit, candidates);
					}
				}
				if (r0 - ring >= 0) {
					final int rowOff = (r0 - ring) * cols;
					for (int c = cMin; c <= cMax; c++) {
						collectCellWithinEnvSq(rowOff + c, eMinX, eMaxX, eMinY, eMaxY, bestSqLimit, candidates);
					}
				}
				final int rInnerMin = Math.max(0, r0 - ring + 1);
				final int rInnerMax = Math.min(rows - 1, r1 + ring - 1);
				if (c0 - ring >= 0) {
					final int c = c0 - ring;
					for (int r = rInnerMin; r <= rInnerMax; r++) {
						collectCellWithinEnvSq(r * cols + c, eMinX, eMaxX, eMinY, eMaxY, bestSqLimit, candidates);
					}
				}
				if (c1 + ring < cols) {
					final int c = c1 + ring;
					for (int r = rInnerMin; r <= rInnerMax; r++) {
						collectCellWithinEnvSq(r * cols + c, eMinX, eMaxX, eMinY, eMaxY, bestSqLimit, candidates);
					}
				}

				if (!candidates.isEmpty()) {
					best = evaluateShapeCandidates(scope, source, maxDist, f, candidates, best, nearest);
					bestSqLimit = sqUpperBound(best);
				}
			}
			return best;
		}

		private void collectCellWithinEnvSq(final int cellIdx, final double eMinX, final double eMaxX,
				final double eMinY, final double eMaxY, final double bestSqLimit, final List<IAgent> candidates) {
			for (int s = cellHead[cellIdx]; s != -1; s = next[s]) {
				final double dx = Math.max(0.0, Math.max(eMinX - xs[s], xs[s] - eMaxX));
				final double dy = Math.max(0.0, Math.max(eMinY - ys[s], ys[s] - eMaxY));
				if (dx * dx + dy * dy <= bestSqLimit) { candidates.add(agents[s]); }
			}
		}

		private double evaluateShapeCandidates(final IScope scope, final IShape source, final double maxDist,
				final IAgentFilter f, final List<IAgent> candidates, double best, final List<IAgent> nearest) {
			if (candidates.isEmpty()) return best;
			if (f != null) { f.filter(scope, source, candidates); }
			for (int i = 0, n = candidates.size(); i < n; i++) {
				final IAgent agent = candidates.get(i);
				final double distance = agent.euclidianDistanceTo(source);
				if (distance < best) {
					best = distance;
					nearest.clear();
				}
				if (distance == best && distance < maxDist) { nearest.add(agent); }
			}
			return best;
		}

	}

	/**
	 * Lightweight open-addressed identity hash map from {@link IAgent} to primitive {@code int} slot index
	 * (zero boxing, tombstone-free backward-shift deletion).
	 */
	private static final class IdentityToIntMap {

		private IAgent[] keys;
		private int[] vals;
		private int mask;
		private int size;
		private int threshold;

		IdentityToIntMap(final int initialCapacity) {
			int cap = 16;
			while (cap < initialCapacity * 2) { cap <<= 1; }
			keys = new IAgent[cap];
			vals = new int[cap];
			mask = cap - 1;
			threshold = cap >>> 1;
		}

		private static int mix(final Object key) {
			final int h = System.identityHashCode(key);
			return h ^ (h >>> 16);
		}

		int get(final IAgent key) {
			int idx = mix(key) & mask;
			while (true) {
				final IAgent k = keys[idx];
				if (k == key) return vals[idx];
				if (k == null) return -1;
				idx = (idx + 1) & mask;
			}
		}

		int put(final IAgent key, final int val) {
			if (size >= threshold) { rehash(); }
			int idx = mix(key) & mask;
			while (true) {
				final IAgent k = keys[idx];
				if (k == null) {
					keys[idx] = key;
					vals[idx] = val;
					size++;
					return -1;
				}
				if (k == key) {
					final int old = vals[idx];
					vals[idx] = val;
					return old;
				}
				idx = (idx + 1) & mask;
			}
		}

		int remove(final IAgent key) {
			int idx = mix(key) & mask;
			while (true) {
				final IAgent k = keys[idx];
				if (k == null) return -1;
				if (k == key) {
					final int old = vals[idx];
					size--;
					int hole = idx;
					int cur = (hole + 1) & mask;
					while (true) {
						final IAgent ck = keys[cur];
						if (ck == null) {
							keys[hole] = null;
							return old;
						}
						final int ideal = mix(ck) & mask;
						if (((hole - ideal) & mask) < ((cur - ideal) & mask)) {
							keys[hole] = ck;
							vals[hole] = vals[cur];
							hole = cur;
						}
						cur = (cur + 1) & mask;
					}
				}
				idx = (idx + 1) & mask;
			}
		}

		void clear() {
			Arrays.fill(keys, null);
			size = 0;
		}

		private void rehash() {
			final IAgent[] oldKeys = keys;
			final int[] oldVals = vals;
			final int newCap = oldKeys.length << 1;
			keys = new IAgent[newCap];
			vals = new int[newCap];
			mask = newCap - 1;
			threshold = newCap >>> 1;
			for (int i = 0; i < oldKeys.length; i++) {
				final IAgent k = oldKeys[i];
				if (k != null) {
					int idx = mix(k) & mask;
					while (keys[idx] != null) { idx = (idx + 1) & mask; }
					keys[idx] = k;
					vals[idx] = oldVals[i];
				}
			}
		}

	}

}
