/*******************************************************************************************************
 *
 * GraphTopology.java, in gama.core, is part of the source code of the GAMA modeling and simulation platform
 * (v.2025-03).
 *
 * (c) 2007-2026 UMI 209 UMMISCO IRD/SU & Partners (IRIT, MIAT, ESPACE-DEV, CTU)
 *
 * Visit https://github.com/gama-platform/gama for license information and contacts.
 *
 ********************************************************************************************************/
package gama.core.topology.graph;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collection;
import java.util.Collections;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;

import org.locationtech.jts.geom.CoordinateSequence;
import org.locationtech.jts.geom.Geometry;
import org.locationtech.jts.geom.LineString;

import com.google.common.collect.Ordering;

import gama.api.exceptions.GamaRuntimeException;
import gama.api.gaml.types.Types;
import gama.api.kernel.agent.IAgent;
import gama.api.kernel.topology.ISpatialIndex;
import gama.api.runtime.scope.IScope;
import gama.api.types.geometry.GamaPointFactory;
import gama.api.types.geometry.IPoint;
import gama.api.types.geometry.IShape;
import gama.api.types.graph.GamaPathFactory;
import gama.api.types.graph.IPath;
import gama.api.types.graph.ISpatialGraph;
import gama.api.types.list.GamaListFactory;
import gama.api.types.list.IList;
import gama.api.types.misc.IContainer;
import gama.api.types.topology.ITopology;
import gama.api.utils.collections.Collector;
import gama.api.utils.collections.ICollector;
import gama.api.utils.geometry.GamaEnvelopeFactory;
import gama.api.utils.geometry.GeometryUtils;
import gama.api.utils.geometry.IEnvelope;
import gama.api.utils.interfaces.IAgentFilter;
import gama.core.topology.AbstractTopology;
import gama.core.topology.filter.In;
import gama.gaml.skills.MovingSkill;

/**
 * The class GraphTopology.
 *
 * @author drogoul
 * @since 27 nov. 2011
 *
 */
@SuppressWarnings ({ "unchecked", "rawtypes" })
public class GraphTopology extends AbstractTopology {

	/**
	 * @param scope
	 * @param env
	 * @param torus
	 */
	public GraphTopology(final IScope scope, final IShape env, final ISpatialGraph graph) {
		super(scope, env, null);
		places = graph;
	}

	/**
	 * Instantiates a new graph topology.
	 *
	 * @param scope
	 *            the scope
	 * @param graph
	 *            the graph
	 */
	// The default topologies for graphs.
	public GraphTopology(final IScope scope, final GamaSpatialGraph graph) {
		this(scope, scope.getSimulation().getGeometry(), graph);
	}

	@Override
	protected boolean canCreateAgents() {
		return true;
	}

	@Override
	public boolean isContinuous() { return false; }

	/**
	 * Closest path edges.
	 *
	 * @param scope
	 *            the scope
	 * @param endpoint
	 *            the endpoint
	 * @param optimized
	 *            the optimized
	 * @return the list
	 */
	private List<IShape> closestPathEdges(final IScope scope, final IShape endpoint) {
		// Geometry-typed graphs can mix agents with geometries that are absent from the simulation index.
		if (!getPlaces().getGamlType().getContentType().isAgentType() || !((GamaSpatialGraph) getPlaces()).isAgentEdge()
				|| getPlaces().edgeSet().isEmpty())
			return closestPathEdges(endpoint, getPlaces().edgeSet());

		final ISpatialIndex index = scope.getSimulation().getTopology().getSpatialIndex();
		final IAgentFilter filter = In.edgesOf(getPlaces());
		final IEnvelope bounds = GamaEnvelopeFactory.of(endpoint);
		final IEnvelope world = scope.getSimulation().getEnvelope();
		final double maxRadius = Math.max(
				Math.max(Math.abs(world.getMaxX() - bounds.getMinX()),
						Math.abs(world.getMinX() - bounds.getMaxX())),
				Math.max(Math.abs(world.getMaxY() - bounds.getMinY()),
						Math.abs(world.getMinY() - bounds.getMaxY())));
		if (Double.isFinite(maxRadius) && !bounds.isNull()) {
			double radius = 0;
			while (true) {
				final Collection<IAgent> candidates =
						pathEdgesInEnvelope(scope, endpoint, index, filter, bounds, radius);
				if (!candidates.isEmpty()) {
					final List<IShape> nearest = closestPathEdges(endpoint, candidates);
					if (nearest.isEmpty()) { break; }
					final double distance = endpoint.euclidianDistanceTo(nearest.getFirst());
					// A nonempty square need not contain the nearest edge: complete the search to this upper bound.
					if (distance <= radius) return nearest;
					if (!Double.isFinite(distance)) { break; }
					return closestPathEdges(endpoint,
							pathEdgesInEnvelope(scope, endpoint, index, filter, bounds, distance));
				}
				if (radius >= maxRadius) { break; }
				radius = radius == 0 ? maxRadius / 1024 : Math.min(maxRadius, radius * 2);
				if (radius == 0) { break; }
			}
		}
		// Graphs whose edges are not available in the simulation index still use exhaustive attachment lookup.
		return closestPathEdges(endpoint, getPlaces().edgeSet());
	}

	/**
	 * Path edges in envelope.
	 *
	 * @param scope
	 *            the scope
	 * @param endpoint
	 *            the endpoint
	 * @param index
	 *            the index
	 * @param filter
	 *            the filter
	 * @param bounds
	 *            the bounds
	 * @param radius
	 *            the radius
	 * @return the collection
	 */
	private Collection<IAgent> pathEdgesInEnvelope(final IScope scope, final IShape endpoint, final ISpatialIndex index,
			final IAgentFilter filter, final IEnvelope bounds, final double radius) {
		// Routing geometry distances are 2D, including when the simulation uses an octree.
		final IEnvelope search = GamaEnvelopeFactory.of(Math.nextDown(bounds.getMinX() - radius),
				Math.nextUp(bounds.getMaxX() + radius), Math.nextDown(bounds.getMinY() - radius),
				Math.nextUp(bounds.getMaxY() + radius), -Double.MAX_VALUE, Double.MAX_VALUE);
		return index.allInEnvelope(scope, endpoint, search, filter, false, false);
	}

	/**
	 * Closest path edges.
	 *
	 * @param endpoint
	 *            the endpoint
	 * @param candidates
	 *            the candidates
	 * @param optimized
	 *            the optimized
	 * @return the list
	 */
	private List<IShape> closestPathEdges(final IShape endpoint, final Collection<? extends IShape> candidates) {
		final List<IShape> result = new ArrayList<>();
		double distMin = Double.MAX_VALUE;
		for (final IShape edge : candidates) {
			final double dist = endpoint.euclidianDistanceTo(edge);
			if (dist < distMin) {
				distMin = dist;
				result.clear();
			}
			if (dist == distMin) { result.add(edge); }
		}
		return result;
	}

	/**
	 * Current path edges.
	 *
	 * @param source
	 *            the source
	 * @param currentEdge
	 *            the current edge
	 * @return the list
	 */
	private List<IShape> currentPathEdges(final IShape source, final IShape currentEdge) {
		final List<IShape> result = new ArrayList<>();
		result.add(currentEdge);
		if (getPlaces().isDirected()) {
			final double distance = source.euclidianDistanceTo(currentEdge);
			for (final IShape reverse : getPlaces().getAllEdges(getPlaces().getEdgeTarget(currentEdge),
					getPlaces().getEdgeSource(currentEdge))) {
				if (reverse != currentEdge && source.euclidianDistanceTo(reverse) <= distance) { result.add(reverse); }
			}
		}
		return result;
	}

	/**
	 * Finds a spatial path using equally nearest endpoint edges, retaining a moving agent's source attachment.
	 */
	@Override
	public IPath pathBetween(final IScope scope, final IShape source, final IShape target) {
		// final IPoint source = sourceShape.getLocation();
		final GamaSpatialGraph graph = (GamaSpatialGraph) getPlaces();
		IShape sourceN = source;
		IShape targetN = target;
		final var vertexMap = graph.getVertexMap();
		final var srcVertex = vertexMap.get(source);
		final var tgtVertex = vertexMap.get(target);
		boolean sourceNode = srcVertex != null;
		boolean targetNode = tgtVertex != null;
		if (sourceNode && srcVertex.getKey() instanceof IShape canonical) { sourceN = canonical; }
		if (targetNode && tgtVertex.getKey() instanceof IShape canonical) { targetN = canonical; }
		final boolean isAgentVertex =
				!vertexMap.isEmpty() && vertexMap.keySet().iterator().next() instanceof IAgent;
		final boolean targetNSame = isAgentVertex == target instanceof IAgent;
		final boolean sourceNSame = isAgentVertex == source instanceof IAgent;

		if (!sourceNSame && !sourceNode) {
			final IShape found = graph.findVertexAtLocation(source.getLocation());
			if (found != null) {
				sourceN = found;
				sourceNode = true;
			}
		}
		if (!targetNSame && !targetNode) {
			final IShape found = graph.findVertexAtLocation(target.getLocation());
			if (found != null) {
				targetN = found;
				targetNode = true;
			}
		}
		if (sourceNode && targetNode)
			return graph.getPathComputer().computeShortestPathBetween(scope, sourceN, targetN);

		final List<IShape> startingEdges;
		if (sourceNode) {
			startingEdges = Collections.singletonList(null);
		} else {
			final IShape currentEdge = getPathEdge(scope, source);
			startingEdges =
					currentEdge == null ? closestPathEdges(scope, source) : currentPathEdges(source, currentEdge);
		}
		if (startingEdges.isEmpty()) return null;
		final List<IShape> targetEdges = targetNode ? Collections.singletonList(null) : closestPathEdges(scope, target);
		if (targetEdges.isEmpty()) return null;
		return pathBetweenCandidates(scope, startingEdges, targetEdges, sourceN, targetN, sourceNode, targetNode,
				graph.isDirected());
	}

	/**
	 * Gets the path edge.
	 *
	 * @param scope
	 *            the scope
	 * @param ref
	 *            the ref
	 * @return the path edge
	 */
	public IShape getPathEdge(final IScope scope, final IShape ref) {
		if (ref.getAgent() != null) {
			final IShape edge = (IShape) ref.getAgent().getAttribute(scope, MovingSkill.CURRENT_EDGE);
			if (edge != null && this.getPlaces().containsEdge(edge)
					&& ref.getLocation().euclidianDistanceTo(edge) < 0.1)
				return edge;
			final IPath path = (IPath) ref.getAgent().getAttribute(scope, MovingSkill.CURRENT_PATH);
			if (path != null && path.getTopology(scope) != null && this.equals(path.getTopology(scope))
					&& ((IShape) path.getStartVertex()).getLocation().equals(ref.getLocation())) {
				final int index = path.indexOf(ref.getAgent());
				if (index >= path.getEdgeList().size())
					return (IShape) path.getEdgeList().get(path.getEdgeList().size() - 1);
				return (IShape) path.getEdgeList().get(index);
			}
		}
		return null;
	}

	/**
	 * Path between common.
	 *
	 * @param scope
	 *            the scope
	 * @param graph
	 *            the graph
	 * @param edgeS
	 *            the edge S
	 * @param edgeT
	 *            the edge T
	 * @param source
	 *            the source
	 * @param target
	 *            the target
	 * @param sourceNode
	 *            the source node
	 * @param targetNode
	 *            the target node
	 * @return the gama spatial path
	 */
	public IPath pathBetweenCommon(final IScope scope, final GamaSpatialGraph graph, final IShape edgeS,
			final IShape edgeT, final IShape source, final IShape target, final boolean sourceNode,
			final boolean targetNode) {
		final IList<IShape> edges =
				routeBetweenCommon(scope, graph, edgeS, edgeT, source, target, sourceNode, targetNode);
		return edges == null ? null : GamaPathFactory.createFrom(scope, this, source, target, edges);
	}

	/**
	 * Route between common.
	 *
	 * @param scope
	 *            the scope
	 * @param graph
	 *            the graph
	 * @param edgeS
	 *            the edge S
	 * @param edgeT
	 *            the edge T
	 * @param source
	 *            the source
	 * @param target
	 *            the target
	 * @param sourceNode
	 *            the source node
	 * @param targetNode
	 *            the target node
	 * @return the i list
	 */
	private IList<IShape> routeBetweenCommon(final IScope scope, final GamaSpatialGraph graph, final IShape edgeS,
			final IShape edgeT, final IShape source, final IShape target, final boolean sourceNode,
			final boolean targetNode) {
		IList<IShape> edges = GamaListFactory.create(Types.GEOMETRY);
		if (sourceNode && !targetNode) {
			final IShape nodeT1 = (IShape) graph.getEdgeSource(edgeT);
			final IShape nodeT2 = (IShape) graph.getEdgeTarget(edgeT);
			double l1 = 0;
			boolean computeOther = true;
			if (nodeT1 == source) {
				l1 = lengthEdge(edgeT, target, nodeT2, nodeT1);
			} else {
				edges = getPlaces().getPathComputer().computeBestRouteBetween(scope, source, nodeT1);
				final boolean isEmpty = edges.isEmpty();
				l1 = isEmpty ? Double.MAX_VALUE : pathlengthEdges(edges) + lengthEdge(edgeT, target, nodeT2, nodeT1);
				if (!isEmpty) {
					final IShape el = edges.get(edges.size() - 1);
					if (graph.getEdgeSource(el) == nodeT2 || graph.getEdgeTarget(el) == nodeT2) {
						// edges.remove(edges.size()-1);
						computeOther = false;
					}
				}
			}
			if (computeOther) {
				double l2 = 0;
				IList<IShape> edges2 = GamaListFactory.create(Types.GEOMETRY);
				if (nodeT2 == source) {
					l2 = lengthEdge(edgeT, target, nodeT1, nodeT2);
				} else {
					edges2 = getPlaces().getPathComputer().computeBestRouteBetween(scope, source, nodeT2);
					l2 = edges2.isEmpty() ? Double.MAX_VALUE
							: pathlengthEdges(edges2) + lengthEdge(edgeT, target, nodeT1, nodeT2);
				}
				if (l2 < l1) {
					edges = edges2;
					l1 = l2;
				}
			}
			if (l1 == Double.MAX_VALUE) return null;
			if (edges.isEmpty() || edges.get(edges.size() - 1) != edgeT) { edges.add(edgeT); }
		} else if (!sourceNode && targetNode) {
			final IShape nodeS1 = (IShape) graph.getEdgeSource(edgeS);
			final IShape nodeS2 = (IShape) graph.getEdgeTarget(edgeS);
			double l1 = 0;
			boolean computeOther = true;
			if (nodeS1 == target) {
				l1 = lengthEdge(edgeS, source, nodeS2, nodeS1);
			} else {
				edges = getPlaces().getPathComputer().computeBestRouteBetween(scope, nodeS1, target);
				final boolean isEmpty = edges.isEmpty();
				l1 = isEmpty ? Double.MAX_VALUE : pathlengthEdges(edges) + lengthEdge(edgeS, source, nodeS2, nodeS1);
				if (!isEmpty) {
					final IShape e0 = edges.get(0);
					if (graph.getEdgeSource(e0) == nodeS2 || graph.getEdgeTarget(e0) == nodeS2) {
						// edges.remove(0);
						computeOther = false;
					}
				}
			}
			if (computeOther) {
				double l2 = 0;
				IList<IShape> edges2 = GamaListFactory.create(Types.GEOMETRY);
				if (nodeS2 == target) {
					l2 = lengthEdge(edgeS, source, nodeS1, nodeS2);
				} else {
					edges2 = getPlaces().getPathComputer().computeBestRouteBetween(scope, nodeS2, target);
					l2 = edges2.isEmpty() ? Double.MAX_VALUE
							: pathlengthEdges(edges2) + lengthEdge(edgeS, source, nodeS1, nodeS2);
				}
				if (l2 < l1) {
					edges = edges2;
					l1 = l2;
				}
			}
			if (l1 == Double.MAX_VALUE) return null;
			if (edges.isEmpty() || edges.get(0) != edgeS) { edges.add(0, edgeS); }
		} else {
			final IShape nodeS1 = (IShape) graph.getEdgeSource(edgeS);
			final IShape nodeS2 = (IShape) graph.getEdgeTarget(edgeS);
			final IShape nodeT1 = (IShape) graph.getEdgeSource(edgeT);
			final IShape nodeT2 = (IShape) graph.getEdgeTarget(edgeT);

			double lmin = Double.MAX_VALUE;

			boolean computeS1T2 = true;
			boolean computeS2T1 = true;
			boolean computeS2T2 = true;
			if (nodeS1 == nodeT1) {
				lmin = lengthEdge(edgeS, source, nodeS2, nodeS1) + lengthEdge(edgeT, target, nodeT2, nodeT1);
			} else {
				edges = getPlaces().getPathComputer().computeBestRouteBetween(scope, nodeS1, nodeT1);
				final boolean isEmpty = edges.isEmpty();

				final double els = lengthEdge(edgeS, source, nodeS2, nodeS1);
				final double elt = lengthEdge(edgeT, target, nodeT2, nodeT1);
				lmin = isEmpty ? Double.MAX_VALUE : pathlengthEdges(edges) + els + elt;

				if (!isEmpty) {
					final IShape e0 = edges.get(0);
					final IShape el = edges.get(edges.size() - 1);
					if (e0 != el) {
						final boolean ts1 = graph.getEdgeSource(e0) == nodeS2 || graph.getEdgeTarget(e0) == nodeS2;
						final boolean ts2 = graph.getEdgeSource(el) == nodeT2 || graph.getEdgeTarget(el) == nodeT2;
						double valmin = lmin;
						if (ts1) {
							computeS2T1 = false;
							final double val = lmin - els - getPlaces().getEdgeWeight(e0)
									+ lengthEdge(edgeS, source, nodeS1, nodeS2);
							if (valmin > val) { valmin = val; }
						}
						if (ts2) {
							computeS1T2 = false;
							final double val = lmin - elt - getPlaces().getEdgeWeight(el)
									+ lengthEdge(edgeT, target, nodeT1, nodeT2);
							if (valmin > val) { valmin = val; }
						}
						if (ts1 && ts2) {
							computeS2T2 = false;
							final double val = lmin - els - getPlaces().getEdgeWeight(e0) - elt
									- getPlaces().getEdgeWeight(el) + lengthEdge(edgeS, source, nodeS1, nodeS2)
									+ lengthEdge(edgeT, target, nodeT1, nodeT2);
							if (valmin > val) { valmin = val; }
						}
						lmin = valmin;
					}
				}
			}
			if (computeS2T1) {
				double l2 = 0;
				IList<IShape> edges2 = GamaListFactory.create(Types.GEOMETRY);
				if (nodeS2 == nodeT1) {
					l2 = lengthEdge(edgeS, source, nodeS1, nodeS2) + lengthEdge(edgeT, target, nodeT2, nodeT1);
				} else {
					edges2 = getPlaces().getPathComputer().computeBestRouteBetween(scope, nodeS2, nodeT1);
					final boolean isEmpty = edges2.isEmpty();
					final double els = lengthEdge(edgeS, source, nodeS1, nodeS2);
					final double elt = lengthEdge(edgeT, target, nodeT2, nodeT1);

					l2 = isEmpty ? Double.MAX_VALUE : pathlengthEdges(edges2) + els + elt;
					if (!isEmpty) {
						final IShape e0 = edges2.get(0);
						final IShape el = edges2.get(edges2.size() - 1);
						if (e0 != el) {
							final boolean ts1 = graph.getEdgeSource(e0) == nodeS1 || graph.getEdgeTarget(e0) == nodeS1;

							final boolean ts2 = graph.getEdgeSource(el) == nodeT2 || graph.getEdgeTarget(el) == nodeT2;
							double valmin = l2;
							if (ts2) {
								computeS2T2 = false;
								final double val = l2 - elt - getPlaces().getEdgeWeight(el)
										+ lengthEdge(edgeT, target, nodeT1, nodeT2);
								if (valmin > val) { valmin = val; }
							}
							if (ts1 && ts2) {
								computeS1T2 = false;
								final double val = l2 - els - getPlaces().getEdgeWeight(e0) - elt
										- getPlaces().getEdgeWeight(el) + lengthEdge(edgeS, source, nodeS2, nodeS1)
										+ lengthEdge(edgeT, target, nodeT1, nodeT2);
								if (valmin > val) { valmin = val; }
							}
							l2 = valmin;
						}

					}
				}
				if (l2 < lmin) {
					edges = edges2;
					lmin = l2;
				}
			}
			if (computeS1T2) {

				double l2 = 0;
				IList<IShape> edges2 = GamaListFactory.create(Types.GEOMETRY);
				if (nodeS1 == nodeT2) {
					l2 = lengthEdge(edgeS, source, nodeS2, nodeS1) + lengthEdge(edgeT, target, nodeT1, nodeT2);
				} else {
					edges2 = getPlaces().getPathComputer().computeBestRouteBetween(scope, nodeS1, nodeT2);
					final boolean isEmpty = edges2.isEmpty();
					final double els = lengthEdge(edgeS, source, nodeS2, nodeS1);
					final double elt = lengthEdge(edgeT, target, nodeT1, nodeT2);
					l2 = isEmpty ? Double.MAX_VALUE : pathlengthEdges(edges2) + els + elt;
					if (!isEmpty) {
						final IShape e0 = edges2.get(0);
						final boolean ts1 = graph.getEdgeSource(e0) == nodeS2 || graph.getEdgeTarget(e0) == nodeS2;
						if (ts1) {
							computeS2T2 = false;
							final double val = l2 - els - getPlaces().getEdgeWeight(e0)
									+ lengthEdge(edgeS, source, nodeS1, nodeS2);
							if (l2 > val) { l2 = val; }
						}

					}
				}
				if (l2 < lmin) {
					edges = edges2;
					lmin = l2;
				}
			}
			if (computeS2T2) {
				double l2 = 0;
				IList<IShape> edges2 = GamaListFactory.create(Types.GEOMETRY);
				if (nodeS2 == nodeT2) {
					l2 = lengthEdge(edgeS, source, nodeS1, nodeS2) + lengthEdge(edgeT, target, nodeT1, nodeT2);
				} else {
					edges2 = getPlaces().getPathComputer().computeBestRouteBetween(scope, nodeS2, nodeT2);
					l2 = edges2.isEmpty() ? Double.MAX_VALUE : pathlengthEdges(edges2)
							+ lengthEdge(edgeS, source, nodeS1, nodeS2) + lengthEdge(edgeT, target, nodeT1, nodeT2);
				}

				if (l2 < lmin) {
					edges = edges2;
					lmin = l2;
				}
			}
			if (lmin == Double.MAX_VALUE) return null;
			if (edges.isEmpty() || edges.get(0) != edgeS) { edges.add(0, edgeS); }

			if (edges.get(edges.size() - 1) != edgeT) { edges.add(edgeT); }

		}
		return edges;
	}

	/**
	 * Path from edges undirected.
	 *
	 * @param scope
	 *            the scope
	 * @param listOfEdges
	 *            the list of edges
	 * @param edgeS
	 *            the edge S
	 * @param edgeT
	 *            the edge T
	 * @param source
	 *            the source
	 * @param target
	 *            the target
	 * @param sourceNode
	 *            the source node
	 * @param targetNode
	 *            the target node
	 * @param nodeS
	 *            the node S
	 * @param nodeSbis
	 *            the node sbis
	 * @param nodeT
	 *            the node T
	 * @param computeOther
	 *            the compute other
	 * @return the gama spatial path
	 */
	/**
	 * Checks whether two edges share the exact same set of vertices (forward or reversed) without calling
	 * {@link Geometry#getCoordinates()} on packed {@link LineString} sequences.
	 */
	private static boolean sameEdgeVertices(final IShape a, final IShape b) {
		if (a == b) return true;
		if (a == null || b == null) return false;
		final Geometry ga = a.getInnerGeometry();
		final Geometry gb = b.getInnerGeometry();
		if (ga instanceof LineString la && gb instanceof LineString lb) {
			final CoordinateSequence sa = la.getCoordinateSequence();
			final CoordinateSequence sb = lb.getCoordinateSequence();
			final int na = sa.size();
			final int nb = sb.size();
			if (na == nb) {
				boolean forward = true;
				for (int i = 0; i < na; i++) {
					if (sa.getX(i) != sb.getX(i) || sa.getY(i) != sb.getY(i)) {
						forward = false;
						break;
					}
				}
				if (forward) return true;
				boolean reverse = true;
				for (int i = 0; i < na; i++) {
					final int j = na - 1 - i;
					if (sa.getX(i) != sb.getX(j) || sa.getY(i) != sb.getY(j)) {
						reverse = false;
						break;
					}
				}
				if (reverse) return true;
			}
			// Fallback when vertex multiplicity or ordering differs: compare 2D/3D point sets without getCoordinates().
			final Set<IPoint> setA = new LinkedHashSet<>(na);
			for (int i = 0; i < na; i++) {
				final double z = sa.getZ(i);
				setA.add(GamaPointFactory.create(sa.getX(i), sa.getY(i), Double.isNaN(z) ? 0.0 : z));
			}
			final Set<IPoint> setB = new LinkedHashSet<>(nb);
			for (int i = 0; i < nb; i++) {
				final double z = sb.getZ(i);
				setB.add(GamaPointFactory.create(sb.getX(i), sb.getY(i), Double.isNaN(z) ? 0.0 : z));
			}
			return setA.equals(setB);
		}
		return new LinkedHashSet<>(Arrays.asList(ga.getCoordinates()))
				.equals(new LinkedHashSet<>(Arrays.asList(gb.getCoordinates())));
	}

	IPath pathFromEdgesUndirected(final IScope scope, final IList<IShape> listOfEdges, final IShape edgeS,
			final IShape edgeT, final IShape source, final IShape target, final boolean sourceNode,
			final boolean targetNode, final IShape nodeS, final IShape nodeSbis, final IShape nodeT,
			final boolean computeOther) {
		IList<IShape> edges = listOfEdges;
		if (edges.isEmpty() || edges.get(0) == null) return null;
		if (!sourceNode) {
			if (!sameEdgeVertices(edgeS, edges.get(0))) {
				double l1 = 0;
				double l2 = 1;
				IList<IShape> edgesbis = null;
				if (computeOther) {
					l1 = pathlengthEdges(edges) + lengthEdge(edgeS, source, nodeSbis, nodeS);
					edgesbis = getPlaces().getPathComputer().computeBestRouteBetween(scope, nodeSbis, nodeT);
					l2 = pathlengthEdges(edgesbis) + lengthEdge(edgeS, source, nodeS, nodeSbis);
				}
				if (l1 < l2 || edgesbis == null || edgesbis.isEmpty() || edgesbis.get(0) == null) {
					edges.add(0, edgeS);
				} else {
					edges = edgesbis;
					if (!sameEdgeVertices(edgeS, edges.get(0))) { edges.add(0, edgeS); }
				}

			}
		}
		if (!targetNode) {
			if (!sameEdgeVertices(edgeT, edges.get(edges.size() - 1))) { edges.add(edgeT); }
		}

		// return new GamaPath(this, source, target, edges);
		return GamaPathFactory.createFrom(scope, this, source, target, edges);
	}

	/**
	 * Pathlength edges.
	 *
	 * @param edges
	 *            the edges
	 * @return the double
	 */
	public double pathlengthEdges(final IList<IShape> edges) {
		double length = 0;
		for (final IShape sp : edges) { length += getPlaces().getWeightOf(sp); }
		return length;
	}

	/**
	 * Length edge.
	 *
	 * @param edge
	 *            the edge
	 * @param location
	 *            the location
	 * @param source
	 *            the source
	 * @param target
	 *            the target
	 * @return the double
	 */
	public double lengthEdge(final IShape edge, final IShape location, final IShape source, final IShape target) {
		final double dist = source.getLocation().euclidianDistanceTo(target.getLocation());
		return dist == 0 ? 0
				: getPlaces().getWeightOf(edge) * location.euclidianDistanceTo(target.getLocation()) / dist;
	}

	/**
	 * Path between common directed.
	 *
	 * @param scope
	 *            the scope
	 * @param edgeS
	 *            the edge S
	 * @param edgeT
	 *            the edge T
	 * @param source
	 *            the source
	 * @param target
	 *            the target
	 * @param sourceNode
	 *            the source node
	 * @param targetNode
	 *            the target node
	 * @return the gama spatial path
	 */
	public IPath pathBetweenCommonDirected(final IScope scope, final List<IShape> edgeS, final List<IShape> edgeT,
			final IShape source, final IShape target, final boolean sourceNode, final boolean targetNode) {
		return pathBetweenCandidates(scope, edgeS, edgeT, source, target, sourceNode, targetNode, true);
	}

	/**
	 * Path between candidates.
	 *
	 * @param scope
	 *            the scope
	 * @param edgeS
	 *            the edge S
	 * @param edgeT
	 *            the edge T
	 * @param source
	 *            the source
	 * @param target
	 *            the target
	 * @param sourceNode
	 *            the source node
	 * @param targetNode
	 *            the target node
	 * @param directed
	 *            the directed
	 * @return the i path
	 */
	private IPath pathBetweenCandidates(final IScope scope, final List<IShape> edgeS, final List<IShape> edgeT,
			final IShape source, final IShape target, final boolean sourceNode, final boolean targetNode,
			final boolean directed) {
		if (edgeS.size() == 1 && edgeT.size() == 1) return directed
				? pathBetweenCommonDirected(scope, edgeS.get(0), edgeT.get(0), source, target, sourceNode, targetNode)
				: pathBetweenCommon(scope, (GamaSpatialGraph) getPlaces(), edgeS.get(0), edgeT.get(0), source, target,
						sourceNode, targetNode);
		double wMin = Double.MAX_VALUE;
		IList<IShape> shortestRoute = null;
		final GamaSpatialGraph graph = (GamaSpatialGraph) getPlaces();
		for (final IShape eS : edgeS) {
			for (final IShape eT : edgeT) {
				final IList<IShape> route =
						directed ? routeBetweenCommonDirected(scope, eS, eT, source, target, sourceNode, targetNode)
								: routeBetweenCommon(scope, graph, eS, eT, source, target, sourceNode, targetNode);
				if (route == null) { continue; }
				// The spatial path factory removes null entries; score the same edge sequence.
				route.removeIf(edge -> edge == null);
				double weight = 0;
				for (final IShape edge : route) { weight += graph.getEdgeWeight(edge); }
				if (weight < wMin) {
					wMin = weight;
					shortestRoute = route;
				}
			}
		}
		return shortestRoute == null ? null : GamaPathFactory.createFrom(scope, this, source, target, shortestRoute);

	}

	/**
	 * Path between common directed.
	 *
	 * @param scope
	 *            the scope
	 * @param edgeS
	 *            the edge S
	 * @param edgeT
	 *            the edge T
	 * @param source
	 *            the source
	 * @param target
	 *            the target
	 * @param sourceNode
	 *            the source node
	 * @param targetNode
	 *            the target node
	 * @return the gama spatial path
	 */
	public IPath pathBetweenCommonDirected(final IScope scope, final IShape edgeS, final IShape edgeT,
			final IShape source, final IShape target, final boolean sourceNode, final boolean targetNode) {
		final IList<IShape> edges =
				routeBetweenCommonDirected(scope, edgeS, edgeT, source, target, sourceNode, targetNode);
		return edges == null ? null : GamaPathFactory.createFrom(scope, this, source, target, edges);
	}

	/**
	 * Route between common directed.
	 *
	 * @param scope
	 *            the scope
	 * @param edgeS
	 *            the edge S
	 * @param edgeT
	 *            the edge T
	 * @param source
	 *            the source
	 * @param target
	 *            the target
	 * @param sourceNode
	 *            the source node
	 * @param targetNode
	 *            the target node
	 * @return the i list
	 */
	private IList<IShape> routeBetweenCommonDirected(final IScope scope, final IShape edgeS, final IShape edgeT,
			final IShape source, final IShape target, final boolean sourceNode, final boolean targetNode) {
		IList<IShape> edges;

		if (!sourceNode && !targetNode && edgeS.equals(edgeT)) {
			final IPoint ptS = GeometryUtils.getFirstPointOf(edgeS);
			if (source.euclidianDistanceTo(ptS) < target.euclidianDistanceTo(ptS)) {
				edges = GamaListFactory.create(Types.GEOMETRY);
				edges.add(edgeS);
				return edges;
			}
		}
		final IShape nodeS = sourceNode ? source : getPlaces().getEdgeTarget(edgeS);
		final IShape nodeT = targetNode ? target : getPlaces().getEdgeSource(edgeT);

		if (nodeS.equals(nodeT)) {
			edges = GamaListFactory.create(Types.GEOMETRY);
			if (edgeS != null) { edges.add(edgeS); }
			if (edgeT != null) { edges.add(edgeT); }
			return edges;
		}
		edges = getPlaces().getPathComputer().computeBestRouteBetween(scope, nodeS, nodeT);
		if (edges.isEmpty() || edges.get(0) == null) return null;

		if (!sourceNode) { edges.add(0, edgeS); }
		if (!targetNode) { edges.add(edges.size(), edgeT); }

		return edges;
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
	 * @param existingEdge
	 *            the existing edge
	 * @return the gama spatial path
	 */
	public IPath pathBetween(final IScope scope, final IShape source, final IShape target, final IShape existingEdge) {
		IList<IShape> edges;
		if (source.equals(target)) {
			edges = GamaListFactory.create(Types.GEOMETRY);
			if (existingEdge != null) { edges.add(existingEdge); }
			return GamaPathFactory.createFrom(scope, this, source, target, edges);
		}
		edges = getPlaces().getPathComputer().computeBestRouteBetween(scope, source, target);
		if (existingEdge != null) {
			edges = edges.listValue(scope, Types.NO_TYPE, true);
			edges.addValueAtIndex(scope, 0, existingEdge);
		}
		if (edges.isEmpty() || edges.get(0) == null) return null;

		return GamaPathFactory.createFrom(scope, this, source, target, edges);
	}

	@Override
	public IPath pathBetween(final IScope scope, final IPoint source, final IPoint target) {
		return pathBetween(scope, (IShape) source, (IShape) target);
	}

	/**
	 * @see gama.api.types.misc.interfaces.IValue#stringValue()
	 */
	@Override
	public String stringValue(final IScope scope) throws GamaRuntimeException {
		return "GraphTopology";
	}

	/**
	 * @see gama.environment.AbstractTopology#_toGaml()
	 */
	@Override
	protected String _toGaml(final boolean includingBuiltIn) {
		return "GraphTopology";
	}

	/**
	 * @see gama.environment.AbstractTopology#_copy()
	 */
	@Override
	protected ITopology _copy(final IScope scope) {
		return new GraphTopology(scope, environment, (GamaSpatialGraph) places);
	}

	/**
	 * @see gama.environment.AbstractTopology#getRandomPlace()
	 */

	@Override
	public ISpatialGraph getPlaces() { return (GamaSpatialGraph) super.getPlaces(); }

	@Override
	public boolean isValidLocation(final IScope scope, final IPoint p) {
		return isValidGeometry(scope, p.getGeometry());
	}

	@Override
	public boolean isValidGeometry(final IScope scope, final IShape g) {
		// Geometry g2 = g.getInnerGeometry();
		for (final IShape g1 : places.iterable(scope)) { if (g1.intersects(g)) return true; }
		return false;
	}

	@Override
	public Double distanceBetween(final IScope scope, final IShape source, final IShape target) {
		final IPath path = this.pathBetween(scope, source, target);
		if (path == null) return Double.MAX_VALUE;
		if (path.getEdgeList().isEmpty()) return 0.0;

		// Patrick: no idea of the goal of the following code (in commentary)
		/*
		 * final Coordinate[] coordsSource = path.getEdgeList().get(0).getInnerGeometry().getCoordinates(); final
		 * Coordinate[] coordsTarget = path.getEdgeList().get(path.getEdgeList().size() -
		 * 1).getInnerGeometry().getCoordinates(); if (coordsSource.length == 0 || coordsTarget.length == 0) { return
		 * Double.MAX_VALUE; } final IPoint sourceEdges = GamaPointFactory.create(coordsSource[0]); final IPoint
		 * targetEdges = GamaPointFactory.create(coordsTarget[coordsTarget.length - 1]); path.setSource(sourceEdges);
		 * path.setTarget(targetEdges);
		 */
		return path.getDistance(scope);
	}

	@Override
	public Double distanceBetween(final IScope scope, final IPoint source, final IPoint target) {
		final IPath path = this.pathBetween(scope, source, target);
		if (path == null) return Double.MAX_VALUE;
		if (path.getEdgeList().isEmpty()) return 0.0;
		// Patrick: no idea of the goal of the following code (in commentary)
		/*
		 * final Coordinate[] coordsSource = path.getEdgeList().get(0).getInnerGeometry().getCoordinates(); final
		 * Coordinate[] coordsTarget = path.getEdgeList().get(path.getEdgeList().size() -
		 * 1).getInnerGeometry().getCoordinates(); if (coordsSource.length == 0 || coordsTarget.length == 0) { return
		 * Double.MAX_VALUE; } final IPoint sourceEdges = GamaPointFactory.create(coordsSource[0]); final IPoint
		 * targetEdges = GamaPointFactory.create(coordsTarget[coordsTarget.length - 1]); path.setSource(sourceEdges);
		 * path.setTarget(targetEdges);
		 */
		return path.getDistance(scope);
	}

	@Override
	public Double directionInDegreesTo(final IScope scope, final IShape source, final IShape target) {
		// WARNING As it is computed every time the location of an agent is set,
		// and as the source and target in that
		// case do not correspond to existing nodes, it may be safer (and
		// faster) to call the root topology
		return root.directionInDegreesTo(scope, source, target);
		// final GamaSpatialPath path = this.pathBetween(scope, source, target);
		// if ( path == null ) { return null; }
		// // LineString ls = (LineString)
		// path.getEdgeList().first().getInnerGeometry();
		// // TODO Check this
		// final double dx = target.getLocation().getX() -
		// source.getLocation().getX();
		// final double dy = target.getLocation().getY() -
		// source.getLocation().getY();
		// final double result = Maths.atan2Opt(dy, dx);
		// return Maths.checkHeading((int) result);
	}

	@Override
	public Collection<IAgent> getAgentsIn(final IScope scope, final IShape source, final IAgentFilter f,
			final SpatialRelation relation) {
		final Collection<IAgent> result = super.getAgentsIn(scope, source, f, relation);
		result.removeIf(each -> each.dead() || !isValidGeometry(scope, each));
		return result;
	}

	@Override
	public boolean isTorus() {
		// TODO Why is it the case ?
		return false;
	}

	@Override
	public IList kPathsBetween(final IScope scope, final IShape source, final IShape target, final int k) {
		final ISpatialGraph graph = getPlaces();
		if (source == target) return GamaListFactory.create();
		final boolean sourceNode = graph.containsVertex(source);
		final boolean targetNode = graph.containsVertex(target);

		if (sourceNode && targetNode)
			return graph.getPathComputer().computeKShortestPathsBetween(scope, source, target, k);

		IShape edgeS = null, edgeT = null;

		final IAgentFilter filter = In.edgesOf(getPlaces());

		if (!sourceNode) {
			if (getPlaces().getEdgeSpecies() != null) {
				edgeS = getAgentClosestTo(scope, source, filter);
			} else {
				edgeS = shapeClosest(this.getPlaces().getEdges(), source);
			}

			// We avoid computing the target if we cannot find any source.
			if (edgeS == null) return null;
		}
		if (!targetNode) {
			if (getPlaces().getEdgeSpecies() != null) {
				edgeT = getAgentClosestTo(scope, target, filter);
			} else {
				edgeT = shapeClosest(this.getPlaces().getEdges(), target);
			}
			if (edgeT == null) return null;
		}

		if (getPlaces().isDirected())
			return KpathsBetweenCommonDirected(scope, edgeS, edgeT, source, target, sourceNode, targetNode, k);

		return KpathsBetweenCommon(scope, edgeS, edgeT, source, target, sourceNode, targetNode, k);
	}

	/**
	 * Shape closest.
	 *
	 * @param shapes
	 *            the shapes
	 * @param geom
	 *            the geom
	 * @return the i shape
	 */
	public IShape shapeClosest(final List<IShape> shapes, final IShape geom) {
		IShape cp = null;
		double distMin = Double.MAX_VALUE;
		for (final IShape shp : shapes) {
			final double dist = shp.euclidianDistanceTo(geom);
			if (dist < distMin) {
				distMin = dist;
				cp = shp;
			}
		}
		return cp;
	}

	@Override
	public IList<IPath> kPathsBetween(final IScope scope, final IPoint source, final IPoint target, final int k) {
		return kPathsBetween(scope, source.getGeometry(), target.getGeometry(), k);
	}

	/**
	 * Kpaths between common.
	 *
	 * @param scope
	 *            the scope
	 * @param edgeS
	 *            the edge S
	 * @param edgeT
	 *            the edge T
	 * @param source
	 *            the source
	 * @param target
	 *            the target
	 * @param sourceNode
	 *            the source node
	 * @param targetNode
	 *            the target node
	 * @param k
	 *            the k
	 * @return the i list
	 */
	public IList KpathsBetweenCommon(final IScope scope, final IShape edgeS, final IShape edgeT, final IShape source,
			final IShape target, final boolean sourceNode, final boolean targetNode, final int k) {
		IShape nodeS = source;
		IShape nodeSbis = source;
		IShape nodeT = target;

		if (!targetNode) {
			IShape t1 = null;
			t1 = getPlaces().getEdgeSource(edgeT);
			IShape t2 = getPlaces().getEdgeTarget(edgeT);
			if (t1 == null || t2 == null) return null;
			nodeT = t1;
			if (t1.getLocation().euclidianDistanceTo(target.getLocation()) > t2.getLocation()
					.euclidianDistanceTo(target.getLocation())) {
				nodeT = t2;
			}
		}
		if (!sourceNode) {
			IShape s1 = null;
			s1 = getPlaces().getEdgeSource(edgeS);
			IShape s2 = getPlaces().getEdgeTarget(edgeS);
			if (s1 == null || s2 == null) return null;
			nodeS = s1;
			nodeSbis = s2;
			if (s1.equals(nodeT) || !s2.equals(nodeT) && s1.getLocation().euclidianDistanceTo(source.getLocation()) > s2
					.getLocation().euclidianDistanceTo(source.getLocation())) {
				nodeS = s2;
				nodeSbis = s1;
			}
		}
		final List<IList<IShape>> edgesList =
				getPlaces().getPathComputer().computeKBestRoutesBetween(scope, nodeS, nodeT, k);
		final IList results = GamaListFactory.create(Types.PATH);
		for (final IList<IShape> edges : edgesList) {
			final IPath pp = pathFromEdgesUndirected(scope, edges, edgeS, edgeT, source, target, sourceNode, targetNode,
					nodeS, nodeSbis, nodeT, false);
			if (pp != null) { results.add(pp); }

		}
		Collections.sort(results);
		return results;
	}

	/**
	 * Kpaths between common directed.
	 *
	 * @param scope
	 *            the scope
	 * @param edgeS
	 *            the edge S
	 * @param edgeT
	 *            the edge T
	 * @param source
	 *            the source
	 * @param target
	 *            the target
	 * @param sourceNode
	 *            the source node
	 * @param targetNode
	 *            the target node
	 * @param k
	 *            the k
	 * @return the i list
	 */
	public IList KpathsBetweenCommonDirected(final IScope scope, final IShape edgeS, final IShape edgeT,
			final IShape source, final IShape target, final boolean sourceNode, final boolean targetNode, final int k) {
		final IList results = GamaListFactory.create(Types.PATH);
		if (edgeS.equals(edgeT)) {
			final IPoint ptS = GeometryUtils.getFirstPointOf(edgeS);
			if (source.euclidianDistanceTo(ptS) < target.euclidianDistanceTo(ptS)) {
				final IList<IShape> edges = GamaListFactory.create(Types.GEOMETRY);
				edges.add(edgeS);
				results.add(GamaPathFactory.createFrom(scope, this, source, target, edges));
				return results;
			}
		}
		final IShape nodeS = sourceNode ? source : getPlaces().getEdgeTarget(edgeS);
		final IShape nodeT = targetNode ? target : getPlaces().getEdgeSource(edgeT);

		if (nodeS.equals(nodeT)) {
			final IList<IShape> edges = GamaListFactory.create(Types.GEOMETRY);
			edges.add(edgeS);
			edges.add(edgeT);
			results.add(GamaPathFactory.createFrom(scope, this, source, target, edges));
			return results;
		}
		final List<IList<IShape>> edgesList =
				getPlaces().getPathComputer().computeKBestRoutesBetween(scope, nodeS, nodeT, k);
		for (final IList<IShape> edges : edgesList) {
			if (edges == null || edges.isEmpty() || edges.get(0) == null) { continue; }

			if (!sourceNode) { edges.add(0, edgeS); }
			if (!targetNode) { edges.add(edges.size(), edgeT); }

			// return new GamaPath(this, source, target, edges);
			final IPath pp = GamaPathFactory.createFrom(scope, this, source, target, edges);
			results.add(pp);
		}
		Collections.sort(results);
		return results;

	}

	@Override
	public Collection<IAgent> getNeighborsOf(final IScope scope, final IShape source, final Double distance,
			final IAgentFilter filter) throws GamaRuntimeException {
		final ISpatialGraph graph = this.getPlaces();
		boolean searchEdges = false;
		boolean searchVertices = false;
		ICollector<IAgent> agents = Collector.getOrderedSet();
		IShape realS = null;
		IShape tcr = null;
		if (graph.containsEdge(source)) {
			realS = source;
		} else if (graph.containsVertex(source)) {
			// Adjacency shortcut: incident edges are at distance 0 from the vertex, so the nearest-edge scan below
			// always resolves realS to this same vertex; use the O(1) vertex lookup instead of the O(E) scan.
			// Only exactly-coincident vertex geometry could make the scan resolve to a different vertex.
			realS = source;
		} else {
			double minDist = Double.POSITIVE_INFINITY;
			for (final IShape e : graph.getEdges()) {
				final double d = e.euclidianDistanceTo(source);
				if (d < minDist) {
					minDist = d;
					tcr = e;
				}
			}
			if (source.euclidianDistanceTo(graph.getEdgeSource(tcr)) < source
					.euclidianDistanceTo(graph.getEdgeTarget(tcr))) {
				realS = graph.getEdgeSource(tcr);
			} else {
				realS = graph.getEdgeTarget(tcr);
			}
		}
		if (filter.getSpecies() != null) {
			searchEdges = filter.getSpecies() == graph.getEdgeSpecies();
			searchVertices = filter.getSpecies() == graph.getVertexSpecies();
		}
		if (searchEdges) {
			final Set<IShape> edgs = getNeighborsOfRec(scope, realS, true, distance, graph, new LinkedHashSet<>());
			for (final IShape ed : edgs) { agents.add(ed.getAgent()); }
			return agents.items();
		}
		if (searchVertices) {
			final Set<IShape> nds = getNeighborsOfRec(scope, realS, false, distance, graph, new LinkedHashSet<>());
			for (final IShape nd : nds) { agents.add(nd.getAgent()); }
			return agents.items();
		}
		IContainer agentsTotest = null;
		if (filter.getSpecies() != null) {
			agentsTotest = filter.getSpecies().getAgents(scope);
		} else {
			agentsTotest = scope.getSimulation().getAgents(scope);
		}
		final Set<IShape> edges = getNeighborsOfRec(scope, realS, true, distance, graph, new LinkedHashSet<>());
		for (final Object ob : agentsTotest.iterable(scope)) {
			final IShape ag = (IShape) ob;
			if (filter.accept(scope, source, ag)) {
				IShape rd = null;
				if (graph.containsEdge(ag)) {
					rd = ag;
				} else if (graph.containsVertex(ag)) {
					// Adjacency shortcut: incident edges are at distance 0 from the vertex, so the global
					// nearest edge is always incident to it. Restricting the argmin to the incident set
					// turns this O(E) per-candidate scan into an O(deg) lookup. Deviations are limited to
					// exactly-coincident vertex geometry, or ties among several distance-0 incident edges
					// split by the BFS frontier, where the previous selection was iteration-order dependent.
					double minDist = Double.POSITIVE_INFINITY;
					for (final IShape e : graph.edgesOf(ag)) {
						final double d = e.euclidianDistanceTo(ag);
						if (d < minDist) {
							minDist = d;
							rd = e;
						}
					}
				} else {
					double minDist = Double.POSITIVE_INFINITY;
					for (final IShape e : graph.getEdges()) {
						final double d = e.euclidianDistanceTo(ag);
						if (d < minDist) {
							minDist = d;
							rd = e;
						}
					}
				}

				if (edges.contains(rd) && this.distanceBetween(scope, source, ag) <= distance) {
					agents.add(ag.getAgent());
				}

			}
		}

		return agents.items();

	}

	/**
	 * Gets the neighbors of rec.
	 *
	 * @param scope
	 *            the scope
	 * @param currentSource
	 *            the current source
	 * @param edge
	 *            the edge
	 * @param currentDist
	 *            the current dist
	 * @param graph
	 *            the graph
	 * @param alr
	 *            the alr
	 * @return the neighbors of rec
	 * @throws GamaRuntimeException
	 *             the gama runtime exception
	 */
	public Set<IShape> getNeighborsOfRec(final IScope scope, final IShape currentSource, final boolean edge,
			final double currentDist, final ISpatialGraph graph, final Set<IShape> alr) throws GamaRuntimeException {
		Collector.AsOrderedSet<IShape> edges = Collector.getOrderedSet();
		final Set<IShape> eds =
				graph.isDirected() ? graph.outgoingEdgesOf(currentSource) : graph.edgesOf(currentSource);
		if (!edge) { edges.add(currentSource.getAgent()); }
		for (final IShape ed : eds) {
			if (alr.contains(ed)) { continue; }
			alr.add(ed);
			final double dist = getPlaces().getEdgeWeight(ed);
			if (edge) { edges.add(ed); }
			if (currentDist - dist > 0) {
				IShape nextNode = null;
				if (graph.isDirected()) {
					nextNode = graph.getEdgeTarget(ed);
				} else {
					nextNode = currentSource == graph.getEdgeTarget(ed) ? graph.getEdgeSource(ed)
							: graph.getEdgeTarget(ed);
				}
				edges.addAll(getNeighborsOfRec(scope, nextNode, edge, currentDist - dist, graph, alr));
			}
		}
		return edges.items();
	}

	@Override
	public IAgent getAgentClosestTo(final IScope scope, final IShape source, final IAgentFilter filter) {
		// A better solution is required !!! this solution is just here to
		// ensure the consistency of the closest operator on graph !
		final List<IAgent> listAgents = new ArrayList();
		listAgents.addAll(filter.getAgents(scope).listValue(scope, Types.AGENT, false));
		listAgents.remove(source);
		IAgent closest = null;
		double minDist = Double.POSITIVE_INFINITY;
		for (final IAgent ag : listAgents) {
			final Double dist = this.distanceBetween(scope, source, ag);
			if (dist < minDist) {
				closest = ag;
				minDist = dist;
				if (dist == 0) { break; }
			}

		}
		return closest;
	}

	@Override
	public Collection<IAgent> getAgentClosestTo(final IScope scope, final IShape source, final IAgentFilter filter,
			final int number) {
		// A better solution is required !!! this solution is just here to
		// ensure the consistency of the closest operator on graph !

		final List<IAgent> listAgents = new ArrayList<>();
		listAgents.addAll(filter.getAgents(scope).listValue(scope, Types.AGENT, false));
		listAgents.remove(source);
		scope.getRandom().shuffleInPlace(listAgents);
		final List<java.util.Map.Entry<IAgent, Double>> scored = new ArrayList<>(listAgents.size());
		for (final IAgent ag : listAgents) {
			final Double d = distanceBetween(scope, source, ag);
			scored.add(java.util.Map.entry(ag, d == null ? Double.POSITIVE_INFINITY : d));
		}
		scored.sort(java.util.Comparator.comparingDouble(java.util.Map.Entry::getValue));
		final int limit = Math.min(number, scored.size());
		final List<IAgent> result = new ArrayList<>(limit);
		for (int i = 0; i < limit; i++) { result.add(scored.get(i).getKey()); }
		return GamaListFactory.wrap(Types.AGENT, result);

	}
}
