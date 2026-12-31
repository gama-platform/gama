/*******************************************************************************************************
 *
 * AbstractTopology.java, in gama.core, is part of the source code of the GAMA modeling and simulation platform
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
import java.util.List;
import java.util.Map;

import org.locationtech.jts.geom.Geometry;
import org.locationtech.jts.geom.Point;
import org.locationtech.jts.geom.prep.PreparedGeometry;
import org.locationtech.jts.geom.prep.PreparedGeometryFactory;
import org.locationtech.jts.geom.util.AffineTransformation;
import org.locationtech.jts.operation.relateng.RelateNG;
import org.locationtech.jts.operation.relateng.RelatePredicate;

import com.google.common.collect.Ordering;

import gama.api.exceptions.GamaRuntimeException;
import gama.api.gaml.types.IType;
import gama.api.gaml.types.Types;
import gama.api.kernel.agent.IAgent;
import gama.api.kernel.agent.IPopulation;
import gama.api.kernel.topology.ISpatialIndex;
import gama.api.runtime.scope.IScope;
import gama.api.types.geometry.GamaPointFactory;
import gama.api.types.geometry.GamaShapeFactory;
import gama.api.types.geometry.IPoint;
import gama.api.types.geometry.IShape;
import gama.api.types.graph.GamaPathFactory;
import gama.api.types.graph.IPath;
import gama.api.types.list.GamaListFactory;
import gama.api.types.list.IList;
import gama.api.types.map.GamaMapFactory;
import gama.api.types.misc.IContainer;
import gama.api.types.topology.ITopology;
import gama.api.utils.collections.Collector;
import gama.api.utils.collections.ICollector;
import gama.api.utils.geometry.GeometryUtils;
import gama.api.utils.geometry.IEnvelope;
import gama.api.utils.interfaces.IAgentFilter;
import gama.core.geometry.GamaCircleShape;
import gama.core.geometry.GamaPointShape;
import gama.core.geometry.GamaRectangleShape;
import gama.core.geometry.GamaShape;
import gama.core.topology.continuous.RootTopology;
import gama.gaml.operators.Maths;
import gama.gaml.operators.spatial.SpatialPunctal;

/**
 * The Class AbstractTopology.
 */
public abstract class AbstractTopology implements ITopology {

	@Override
	public IType<?> getGamlType() { return Types.TOPOLOGY; }

	/** The environment. */
	protected IShape environment;

	/** The root. */
	protected RootTopology root;

	/** The places. */
	protected IContainer<?, IShape> places;

	/** The adjusted XY vector. */
	// VARIABLES USED IN TORUS ENVIRONMENT
	private volatile double[][] adjustedXYVector = null;

	/**
	 * Instantiates a new abstract topology.
	 *
	 * @param scope
	 *            the scope
	 * @param env
	 *            the env
	 * @param root
	 *            the root
	 */
	public AbstractTopology(final IScope scope, final IShape env, final RootTopology root) {
		setRoot(scope, root);
		// speciesInserted = new ArrayList<>();
		environment = env;
	}

	@Override
	public void setRoot(final IScope scope, final ITopology root) {
		if (root instanceof RootTopology rt) {
			this.root = rt;
		} else {
			this.root = (RootTopology) scope.getSimulation().getTopology();
		}
	}

	@Override
	public List<Geometry> listToroidalGeometries(final Geometry geom) {
		final Geometry copy = geom.copy();
		final List<Geometry> geoms = new ArrayList<>();
		final AffineTransformation at = new AffineTransformation();
		final double[][] shifts = getAdjustedXYVector();
		geoms.add(copy);
		for (int cnt = 0; cnt < 8; cnt++) {
			at.setToTranslation(shifts[cnt][0], shifts[cnt][1]);
			geoms.add(at.transform(copy));
		}
		return geoms;
	}

	/**
	 * Return toroidal geom.
	 *
	 * @param loc
	 *            the loc
	 * @return the geometry
	 */
	public Geometry returnToroidalGeom(final IPoint loc) {
		final List<Geometry> geoms = new ArrayList<>();
		final Point pt = GeometryUtils.getGeometryFactory().createPoint(loc.toCoordinate());
		final AffineTransformation at = new AffineTransformation();
		final double[][] shifts = getAdjustedXYVector();
		geoms.add(pt);
		for (int cnt = 0; cnt < 8; cnt++) {
			at.setToTranslation(shifts[cnt][0], shifts[cnt][1]);
			geoms.add(at.transform(pt));
		}
		return GeometryUtils.getGeometryFactory().buildGeometry(geoms);
	}

	/**
	 * Return toroidal geom.
	 *
	 * @param shape
	 *            the shape
	 * @return the geometry
	 */
	public Geometry returnToroidalGeom(final IShape shape) {
		if (shape.isPoint()) return returnToroidalGeom(shape.getLocation());
		return GeometryUtils.getGeometryFactory().buildGeometry(listToroidalGeometries(shape.getInnerGeometry()));
	}

	/**
	 * Toroidal geoms.
	 *
	 * @param scope
	 *            the scope
	 * @param shps
	 *            the shps
	 * @return the map
	 */
	public Map<Geometry, IAgent> toroidalGeoms(final IScope scope, final IContainer<?, ? extends IShape> shps) {
		final Map<Geometry, IAgent> geoms = GamaMapFactory.create();
		for (final IShape ag : shps.iterable(scope)) {
			final IAgent agent = ag.getAgent();
			if (agent != null) {
				geoms.put(GeometryUtils.getGeometryFactory()
						.buildGeometry(listToroidalGeometries(agent.getGeometry().getInnerGeometry())), agent);
			}
		}
		return geoms;
	}

	/**
	 * Creates the virtual environments.
	 */
	protected void createVirtualEnvironments() {
		final double[][] vec = new double[8][2];
		final IEnvelope environmentEnvelope = environment.getEnvelope();

		final double environmentWidth = environmentEnvelope.getWidth();
		final double environmentHeight = environmentEnvelope.getHeight();

		// NORTH virtual environment
		vec[0][0] = 0.0;
		vec[0][1] = environmentHeight;

		// NORTH-WEST virtual environment
		vec[1][0] = environmentWidth;
		vec[1][1] = environmentHeight;

		// WEST virtual environment
		vec[2][0] = environmentWidth;
		vec[2][1] = 0.0;

		// SOUTH-WEST virtual environment
		vec[3][0] = environmentWidth;
		vec[3][1] = -environmentHeight;

		// SOUTH virtual environment
		vec[4][0] = 0.0;
		vec[4][1] = -environmentHeight;

		// SOUTH-EAST virtual environment
		vec[5][0] = -environmentWidth;
		vec[5][1] = -environmentHeight;

		// EAST virtual environment
		vec[6][0] = -environmentWidth;
		vec[6][1] = 0.0;

		// NORTH-EAST virtual environment
		vec[7][0] = -environmentWidth;
		vec[7][1] = environmentHeight;

		// Publish only after all entries are initialized so parallel readers cannot observe zeroes.
		adjustedXYVector = vec;
	}

	/**
	 * Can create agents.
	 *
	 * @return true, if successful
	 */
	protected boolean canCreateAgents() {
		return false;
	}

	@Override
	public void initialize(final IScope scope, final IPopulation<? extends IAgent> pop) throws GamaRuntimeException {
		// Create the population from the places of the topology
		if (!canCreateAgents()) return;
		pop.createAgents(scope, places);

	}

	@Override
	public void removeAgent(final IAgent agent) {
		getSpatialIndex().remove(agent.getEnvelope(), agent);
	}

	@Override
	public IPath pathBetween(final IScope scope, final IShape source, final IShape target) throws GamaRuntimeException {
		return GamaPathFactory.createFrom(scope, this,
				GamaListFactory.create(scope, Types.POINT, source.getLocation(), target.getLocation()), 0.0);
	}

	/**
	 * Path between.
	 *
	 * @param scope
	 *            the scope
	 * @param source
	 *            the source
	 * @param target
	 *            the target
	 * @return the gama spatial path
	 * @throws GamaRuntimeException
	 *             the gama runtime exception
	 */
	@Override
	public IPath pathBetween(final IScope scope, final IPoint source, final IPoint target) throws GamaRuntimeException {
		return GamaPathFactory.createFrom(scope, this, GamaListFactory.wrap(Types.POINT, source, target), 0.0);
	}

	@Override
	public IList<IPath> kPathsBetween(final IScope scope, final IShape source, final IShape target, final int k) {
		final IList<IPath> paths = GamaListFactory.create(Types.PATH);
		paths.add(pathBetween(scope, source, target));
		return paths;
	}

	@Override
	public IList<IPath> kPathsBetween(final IScope scope, final IPoint source, final IPoint target, final int k) {
		final IList<IPath> paths = GamaListFactory.create(Types.PATH);
		paths.add(pathBetween(scope, source, target));
		return paths;
	}

	/**
	 * Update agent.
	 *
	 * @param previous
	 *            the previous
	 * @param agent
	 *            the agent
	 */
	@Override
	public void updateAgent(final IEnvelope previous, final IAgent agent) {
		getSpatialIndex().update(previous, agent);
	}

	@Override
	public IShape getEnvironment() { return environment; }

	@Override
	public IPoint normalizeLocation(final IScope scope, final IPoint point, final boolean nullIfOutside) {
		// Fast path: non-torus topology when out-of-bounds points are kept as-is (default on every agent move).
		if (!isTorus() && !nullIfOutside) return point;

		final IShape envGeom = environment.getGeometry();
		final boolean covers;
		if (envGeom.getInnerGeometry() != null && envGeom.getInnerGeometry().isRectangle()) {
			final IEnvelope env = envGeom.getEnvelope();
			final double x = point.getX(), y = point.getY();
			covers = x >= env.getMinX() && x <= env.getMaxX() && y >= env.getMinY() && y <= env.getMaxY();
		} else {
			covers = envGeom.covers(point);
		}
		if (covers) return point;

		if (!isTorus()) return null;

		// final Point pt = GeometryUtils.GEOMETRY_FACTORY.createPoint(point);
		// final AffineTransformation at = new AffineTransformation();
		IPoint p = GamaPointFactory.create();
		final double[][] shifts = getAdjustedXYVector();
		for (int cnt = 0; cnt < 8; cnt++) {
			// at.setToTranslation(shifts[cnt][0], shifts[cnt][1]);
			// final IPoint newPt = GamaPointFactory.create(at.transform(pt).getCoordinate());
			p.setLocation(point).add(shifts[cnt][0], shifts[cnt][1], 0);
			if (environment.getGeometry().covers(p)) return p;
		}

		// See if rounding errors of double do not interfere with the
		// computation.
		// In which case, the use of Maths.approxEquals(value1, value2,
		// tolerance) could help.

		// if ( envWidth == 0.0 ) {
		// xx = xx != envMinX ? nullIfOutside ? nil : envMinX : xx;
		// } else if ( xx < envMinX /* && xx > hostMinX - precision */) {
		// xx = /* !isTorus ? */nullIfOutside ? nil : envMinX /* : xx % envWidth
		// + envWidth */;
		// } else if ( xx >= envMaxX /*- precision*/) {
		// xx = /* !isTorus ? */nullIfOutside ? nil : envMaxX /* : xx % envWidth
		// */;
		// }
		// if ( xx == nil ) { return null; }
		// if ( envHeight == 0.0 ) {
		// yy = yy != envMinY ? nullIfOutside ? nil : envMinY : yy;
		// } else if ( yy < envMinY/* && yy > hostMinY - precision */) {
		// yy = /* !isTorus ? */nullIfOutside ? nil : envMinY /* : yy %
		// envHeight + envHeight */;
		// } else if ( yy >= envMaxY /*- precision*/) {
		// yy = /* !isTorus ? */nullIfOutside ? nil : envMaxY /* : yy %
		// envHeight */;
		// }
		// if ( yy == nil ) { return null; }
		// point.setLocation(xx, yy, point.getZ());

		return nullIfOutside ? null : point;
	}

	@Override
	public IPoint getDestination(final IScope scope, final IPoint source, final double direction, final double distance,
			final boolean nullIfOutside) {
		final double cos = distance * Maths.cos(direction);
		final double sin = distance * Maths.sin(direction);
		final IPoint result = source.plus(cos, sin, 0);
		return normalizeLocation(scope, result, nullIfOutside);
	}

	@Override
	public IPoint getDestination3D(final IScope scope, final IPoint source, final double heading, final double pitch,
			final double distance, final boolean nullIfOutside) throws GamaRuntimeException {
		final double x = distance * Maths.cos(pitch) * Maths.cos(heading);
		final double y = distance * Maths.cos(pitch) * Maths.sin(heading);
		final double z = distance * Maths.sin(pitch);
		return normalizeLocation3D(scope,
				GamaPointFactory.create(source.getX() + x, source.getY() + y, source.getZ() + z), nullIfOutside);
	}

	/**
	 * Normalize location 3 D.
	 *
	 * @param point
	 *            the point
	 * @param nullIfOutside
	 *            the null if outside
	 * @return the gama point
	 */
	public IPoint normalizeLocation3D(final IScope scope, final IPoint point, final boolean nullIfOutside)
			throws GamaRuntimeException {
		final IPoint p = normalizeLocation(scope, point, nullIfOutside);
		if (p == null) return null;
		final double z = p.getZ();
		if (z < 0) return null;
		if (environment.getGeometry().getDepth() != null) {
			if (z > environment.getGeometry().getDepth()) return null;
			return point;
		}
		throw GamaRuntimeException.error(
				"The environment must be a 3D environment (e.g shape <- cube(100), or shape <- envelope(my_shapefile, 100.0) to give a depth to a georeferenced world).",
				scope);

	}

	@Override
	public ITopology copy(final IScope scope) throws GamaRuntimeException {
		return _copy(scope);
	}

	@Override
	public String serializeToGaml(final boolean includingBuiltIn) {
		return _toGaml(includingBuiltIn);
	}

	/**
	 * @return a gaml description of the construction of this topology.
	 */
	protected abstract String _toGaml(boolean includingBuiltIn);

	/**
	 * @throws GamaRuntimeException
	 * @return a copy of this topology
	 */
	protected abstract ITopology _copy(IScope scope) throws GamaRuntimeException;

	@Override
	public IPoint getRandomLocation(final IScope scope) {
		return SpatialPunctal.any_location_in(scope, environment);
	}

	@Override
	public IContainer<?, IShape> getPlaces() { return places; }

	// protected void insertSpecies(final IScope scope, final ISpecies species) {
	// if (!this.speciesInserted.contains(species)) {
	// this.speciesInserted.add(species);
	// for (final IAgent ag : species.getPopulation(scope)) {
	// getSpatialIndex().insert(ag);
	// }
	// }
	// }
	//
	// protected void insertAgents(final IScope scope, final IAgentFilter filter) {
	// if (GamaPreferences.External.QUADTREE_OPTIMIZATION.getValue()) {
	// if (filter.getSpecies() != null) {
	// insertSpecies(scope, filter.getSpecies());
	// } else {
	// final IPopulation<? extends IAgent> pop = filter.getPopulation(scope);
	// if (pop != null) { insertSpecies(scope, pop.getSpecies()); }
	// }
	// }
	// }

	@Override
	public Collection<IAgent> getAgentClosestTo(final IScope scope, final IShape source, final IAgentFilter filter,
			final int number) {
		// insertAgents(scope, filter);
		if (!isTorus()) {
			ICollector<IAgent> alreadyChosen = Collector.getList();
			return getSpatialIndex().firstAtDistance(scope, source, 0, filter, number, alreadyChosen);
		}
		final Geometry g0 = returnToroidalGeom(source.getGeometry());
		final Map<Geometry, IAgent> agents = getTororoidalAgents(source, scope, filter);
		agents.remove(g0);
		if (agents.size() <= number) return agents.values();
		final List<Geometry> ggs = new ArrayList<>(agents.keySet());
		scope.getRandom().shuffleInPlace(ggs);
		final Ordering<Geometry> ordering = Ordering.natural().onResultOf(input -> g0.distance(input));
		final IList<IAgent> shapes = GamaListFactory.create(Types.AGENT);
		for (final Geometry g : ordering.leastOf(ggs, number)) { shapes.add(agents.get(g)); }
		return shapes;
	}

	@Override
	public IAgent getAgentClosestTo(final IScope scope, final IShape source, final IAgentFilter filter) {
		// insertAgents(scope, filter);
		if (!isTorus()) return getSpatialIndex().firstAtDistance(scope, source, 0, filter);
		IAgent result = null;
		final Geometry g0 = returnToroidalGeom(source.getGeometry());
		final Map<Geometry, IAgent> agents = getTororoidalAgents(source, scope, filter);

		double distMin = Double.MAX_VALUE;
		for (final Geometry g1 : agents.keySet()) {
			final IAgent ag = agents.get(g1);
			if (source.getAgent() != null && ag == source.getAgent()) { continue; }
			final double dist = g0.distance(g1);
			if (dist < distMin) {
				distMin = dist;
				result = ag;
			}
		}
		return result;
	}

	@Override
	public IAgent getAgentFarthestTo(final IScope scope, final IShape source, final IAgentFilter filter) {
		if (!isTorus()) {
			IAgent result = null;
			double distMax = Double.MIN_VALUE;
			final IContainer<?, ? extends IShape> agents = getFilteredAgents(source, scope, filter);
			for (final IShape s : agents.iterable(scope)) {
				if (s instanceof IAgent) {
					final double dist = this.distanceBetween(scope, source, s);
					if (dist > distMax) {
						result = (IAgent) s;
						distMax = dist;
					}
				}
			}
			return result;
		}
		IAgent result = null;
		final Geometry g0 = returnToroidalGeom(source);
		final Map<Geometry, IAgent> agents = getTororoidalAgents(source, scope, filter);
		double distMax = Double.MIN_VALUE;
		for (final Geometry g1 : agents.keySet()) {
			final IAgent ag = agents.get(g1);
			if (source.getAgent() != null && ag == source.getAgent()) { continue; }
			final double dist = g0.distance(g1);
			if (dist > distMax) {
				distMax = dist;
				result = ag;
			}
		}
		return result;
	}

	/**
	 * Gets the tororoidal agents.
	 *
	 * @param source
	 *            the source
	 * @param scope
	 *            the scope
	 * @param filter
	 *            the filter
	 * @return the tororoidal agents
	 */
	public Map<Geometry, IAgent> getTororoidalAgents(final IShape source, final IScope scope,
			final IAgentFilter filter) {
		return toroidalGeoms(scope, getFilteredAgents(source, scope, filter));
	}

	/**
	 * Gets the filtered agents.
	 *
	 * @param source
	 *            the source
	 * @param scope
	 *            the scope
	 * @param filter
	 *            the filter
	 * @return the filtered agents
	 */
	@SuppressWarnings ("unchecked")
	public static IContainer<?, ? extends IShape> getFilteredAgents(final IShape source, final IScope scope,
			final IAgentFilter filter) {
		IContainer<?, ? extends IShape> shps;
		if (filter != null) {
			if (filter.hasAgentList()) {
				shps = filter.getAgents(scope);
			} else {
				shps = scope.getSimulation().getAgents(scope);
				filter.filter(scope, source, (Collection<? extends IShape>) shps);
			}
		} else {
			shps = scope.getSimulation().getAgents(scope);
		}
		return shps;
	}

	@Override
	public Collection<IAgent> getNeighborsOf(final IScope scope, final IShape source, final Double distance,
			final IAgentFilter filter) throws GamaRuntimeException {
		// insertAgents(scope, filter);

		if (!isTorus()) return getSpatialIndex().allAtDistance(scope, source, distance, filter);

		// FOR TORUS ENVIRONMENTS ONLY
		// Query the spatial index at the source and only those wrapped ghost positions whose search box overlaps
		// the canonical environment, avoiding O(N) JTS toroidal geometry construction per call.
		if (source == null || distance == null || !(distance >= 0)) return Collections.emptyList();
		final IEnvelope env = environment.getEnvelope();
		if (env == null || env.isNull()) return Collections.emptyList();
		final double w = env.getWidth();
		final double h = env.getHeight();
		final double d = distance;
		if (!(w > 0 && h > 0)) return getSpatialIndex().allAtDistance(scope, source, d, filter);

		final IEnvelope srcEnv = source.getEnvelope();
		if (srcEnv == null || srcEnv.isNull()) return Collections.emptyList();
		final double sMinX = srcEnv.getMinX(), sMaxX = srcEnv.getMaxX();
		final double sMinY = srcEnv.getMinY(), sMaxY = srcEnv.getMaxY();
		final double envMinX = env.getMinX(), envMaxX = env.getMaxX();
		final double envMinY = env.getMinY(), envMaxY = env.getMaxY();
		final double[][] shifts = getAdjustedXYVector();

		int shiftMask = 0;
		for (int i = 0; i < 8; i++) {
			final double dx = shifts[i][0];
			final double dy = shifts[i][1];
			if (sMaxX + dx + d >= envMinX && sMinX + dx - d <= envMaxX
					&& sMaxY + dy + d >= envMinY && sMinY + dy - d <= envMaxY) {
				shiftMask |= 1 << i;
			}
		}

		if (shiftMask == 0) return getSpatialIndex().allAtDistance(scope, source, d, filter);

		final ISpatialIndex index = getSpatialIndex();
		final ICollector<IAgent> agents = Collector.getOrderedSet();
		agents.addAll(index.allAtDistance(scope, source, d, filter));

		final IAgent sourceAgent = source.getAgent();
		final boolean isPoint = source.isPoint();
		final IPoint srcLoc = isPoint ? source.getLocation() : null;
		final Geometry srcGeom = isPoint ? null : source.getInnerGeometry();

		for (int i = 0; i < 8; i++) {
			if ((shiftMask & (1 << i)) == 0) { continue; }
			final double dx = shifts[i][0];
			final double dy = shifts[i][1];
			final IShape shifted;
			if (isPoint) {
				shifted = GamaPointFactory.create(srcLoc.getX() + dx, srcLoc.getY() + dy, srcLoc.getZ());
			} else {
				if (srcGeom == null) { continue; }
				shifted = GamaShapeFactory
						.createFrom(AffineTransformation.translationInstance(dx, dy).transform(srcGeom));
			}
			agents.addAll(index.allAtDistance(scope, shifted, d, filter));
		}

		// Shifted ghost shapes do not carry sourceAgent, so filters cannot exclude self when d >= w or d >= h.
		if (sourceAgent != null) { agents.remove(sourceAgent); }
		final Collection<IAgent> items = agents.items();
		if (items.size() > 1) {
			final List<IAgent> out = new ArrayList<>(items);
			scope.getRandom().shuffleInPlace(out);
			return out;
		}
		return items;
	}

	@Override
	public double getWidth() { return environment.getEnvelope().getWidth(); }

	@Override
	public double getHeight() { return environment.getEnvelope().getHeight(); }

	@Override
	public void dispose() {
		// host = null;
		// scope = null;
	}

	/** The pg fact. */
	private final PreparedGeometryFactory pgFact = new PreparedGeometryFactory();

	/**
	 * Accept.
	 *
	 * @param pg1
	 *            the pg 1
	 * @param g2
	 *            the g 2
	 * @param rel
	 *            the rel
	 * @return true, if successful
	 */
	public static final boolean accept(final PreparedGeometry pg1, final Geometry g2, final SpatialRelation rel) {
		switch (rel) {
			case OVERLAP:
				return pg1.intersects(g2);
			case INSIDE:
				return pg1.covers(g2);
			case COVER:
				return pg1.coveredBy(g2);
			case CROSS:
				return pg1.crosses(g2);
			case PARTIALLY_OVERLAP:
				return pg1.overlaps(g2);
			case null:
			default:
				break;
		}
		return pg1.touches(g2);
	}

	/**
	 * Evaluates a spatial relation using a per-call prepared JTS 1.21 {@link RelateNG} instance.
	 * Unlike legacy {@link PreparedGeometry}, {@link RelateNG} indexes {@code crosses}, {@code overlaps},
	 * {@code touches}, and {@code coveredBy} across repeated candidates. Keep the {@link RelateNG} local to one
	 * query because its internal edge intersectors initialize lazily without synchronization.
	 */
	public static final boolean accept(final RelateNG rng, final Geometry g2, final SpatialRelation rel) {
		return switch (rel) {
			case OVERLAP -> rng.evaluate(g2, RelatePredicate.intersects());
			case INSIDE -> rng.evaluate(g2, RelatePredicate.covers());
			case COVER -> rng.evaluate(g2, RelatePredicate.coveredBy());
			case CROSS -> rng.evaluate(g2, RelatePredicate.crosses());
			case PARTIALLY_OVERLAP -> rng.evaluate(g2, RelatePredicate.overlaps());
			case null, default -> rng.evaluate(g2, RelatePredicate.touches());
		};
	}

	/**
	 * Returns {@code true} for relations that legacy {@link PreparedGeometry} does not index and that benefit from a
	 * per-query prepared {@link RelateNG}.
	 */
	public static final boolean usesRelateNG(final SpatialRelation rel) {
		return rel != SpatialRelation.OVERLAP && rel != SpatialRelation.INSIDE;
	}

	/**
	 * Returns {@code true} when {@code src} (already unwrapped via {@link IShape#getGeometry()}) can evaluate
	 * {@code rel} directly without materializing a JTS {@link Geometry} or building a {@link PreparedGeometry}.
	 */
	public static final boolean canEvaluateParametrically(final IShape src, final SpatialRelation rel) {
		if (src == null) return false;
		final boolean isPoint = src instanceof IPoint || (src instanceof GamaPointShape ps && ps.isExactPoint());
		if (rel == SpatialRelation.COVER) return isPoint;
		if (rel != SpatialRelation.OVERLAP && rel != SpatialRelation.INSIDE) return false;
		return isPoint || (src instanceof GamaCircleShape cs && cs.isExactCircle())
				|| (src instanceof GamaRectangleShape rs && rs.isExactRectangle());
	}

	/**
	 * Evaluates a parametric spatial relation without materializing {@code src} (or parametric {@code target}).
	 */
	public static final boolean evaluateParametric(final IShape src, final IShape target, final SpatialRelation rel) {
		if (rel == SpatialRelation.OVERLAP) return src.intersects(target);
		if (rel == SpatialRelation.INSIDE) return src.covers(target);
		if (rel == SpatialRelation.COVER) return target.covers(src);
		return false;
	}

	@Override
	public Collection<IAgent> getAgentsIn(final IScope scope, final IShape source, final IAgentFilter f,
			final SpatialRelation relation) {
		if (source == null) return Collections.EMPTY_SET;
		boolean covered = relation == SpatialRelation.INSIDE;
		// insertAgents(scope, f);
		if (!isTorus()) {
			final IEnvelope envelope = source.getEnvelope();
			final Collection<IAgent> shapes = getSpatialIndex().allInEnvelope(scope, source, envelope, f, covered);
			if (shapes.isEmpty()) return shapes;
			final IShape srcGeom = source.getGeometry();
			if (canEvaluateParametrically(srcGeom, relation)) {
				shapes.removeIf(each -> each.dead() || !evaluateParametric(srcGeom, each, relation));
				return shapes;
			}
			if (usesRelateNG(relation) && shapes.size() > 1) {
				final RelateNG rng = RelateNG.prepare(source.getInnerGeometry());
				shapes.removeIf(each -> {
					if (each.dead()) return true;
					final Geometry geom = each.getInnerGeometry();
					return geom == null || !accept(rng, geom, relation);
				});
				return shapes;
			}
			// Reuse the cached PreparedGeometry on GamaShape (matching SpatialQueries.geomsRelated)
			// instead of rebuilding STRtree/MonotoneChain indexes on every query.
			final PreparedGeometry pg = srcGeom instanceof GamaShape gs
					? gs.getPreparedGeometry()
					: pgFact.create(source.getInnerGeometry());
			shapes.removeIf(each -> {
				if (each.dead()) return true;
				final Geometry geom = each.getInnerGeometry();
				return !accept(pg, geom, relation);
			});
			return shapes;
		}
		final ICollector<IAgent> result = Collector.getOrderedSet();

		for (final IShape sourceSub : source.getGeometries()) {
			final Geometry sourceTo = returnToroidalGeom(sourceSub);
			final PreparedGeometry pg = pgFact.create(sourceTo);
			final Map<Geometry, IAgent> agentsMap = getTororoidalAgents(source, scope, f);
			for (final Geometry sh : agentsMap.keySet()) {
				final IAgent ag = agentsMap.get(sh);
				if (ag != null && !ag.dead()) {
					if (source.getAgent() != null && ag == source.getAgent()) { continue; }
					final Geometry geom = ag.getInnerGeometry();

					if (accept(pg, geom, relation)) { result.add(ag); }
				}
			}
		}
		return result.items();
	}

	@Override
	public ISpatialIndex getSpatialIndex() { return root.getSpatialIndex(); }

	@Override
	public boolean isTorus() { return root.isTorus(); }

	/**
	 * Gets the adjusted XY vector.
	 *
	 * @return the adjusted XY vector
	 */
	protected double[][] getAdjustedXYVector() {
		double[][] vec = adjustedXYVector;
		if (vec == null) {
			createVirtualEnvironments();
			vec = adjustedXYVector;
		}
		return vec;
	}

	@Override
	public String stringValue(final IScope scope) throws GamaRuntimeException {

		return null;
	}

}
