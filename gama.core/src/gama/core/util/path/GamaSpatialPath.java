/*******************************************************************************************************
 *
 * GamaSpatialPath.java, in gama.core, is part of the source code of the GAMA modeling and simulation platform
 * (v.2025-03).
 *
 * (c) 2007-2026 UMI 209 UMMISCO IRD/SU & Partners (IRIT, MIAT, ESPACE-DEV, CTU)
 *
 * Visit https://github.com/gama-platform/gama for license information and contacts.
 *
 ********************************************************************************************************/
package gama.core.util.path;

import static gama.api.utils.geometry.GeometryUtils.getGeometryFactory;
import static gama.api.utils.geometry.GeometryUtils.getLastPointOf;
import static gama.api.utils.geometry.GeometryUtils.getPointsOf;
import static gama.api.utils.geometry.GeometryUtils.split_at;
import static java.lang.Math.min;

import java.util.Arrays;

import org.apache.commons.lang3.ArrayUtils;
import org.jgrapht.Graph;
import org.locationtech.jts.algorithm.Distance;
import org.locationtech.jts.geom.Coordinate;
import org.locationtech.jts.geom.CoordinateSequence;
import org.locationtech.jts.geom.Geometry;
import org.locationtech.jts.geom.LineString;

import gama.api.GAMA;
import gama.api.gaml.types.Cast;
import gama.api.gaml.types.Types;
import gama.api.kernel.agent.IAgent;
import gama.api.runtime.scope.IScope;
import gama.api.types.geometry.GamaPointFactory;
import gama.api.types.geometry.GamaShapeFactory;
import gama.api.types.geometry.IPoint;
import gama.api.types.geometry.IShape;
import gama.api.types.graph.IGraph;
import gama.api.types.list.GamaListFactory;
import gama.api.types.list.IList;
import gama.api.types.map.GamaMapFactory;
import gama.api.types.map.IMap;
import gama.api.types.topology.ITopology;
import gama.api.utils.collections.Collector;
import gama.api.utils.geometry.GamaCoordinateSequenceFactory;
import gama.api.utils.geometry.GeometryUtils;
import gama.api.utils.geometry.ICoordinates;
import gama.core.topology.graph.GamaSpatialGraph;
import gama.gaml.operators.spatial.SpatialCreation;
import gama.gaml.operators.spatial.SpatialPunctal;
import gama.gaml.skills.MovingSkill;

/**
 * The Class GamaSpatialPath.
 */
@SuppressWarnings ({ "rawtypes", "unchecked" })
public class GamaSpatialPath extends GamaPath<IShape, IShape, IGraph<IShape, IShape>> {

	/** The segments. */
	IList<IShape> segments;

	/** The shape. */
	IShape shape = null;

	/** The three D. */
	boolean threeD = false;

	/** Lazily populated map from segment geometry to its originating agent/edge (for non-indexed lookups). */
	IMap<IShape, IShape> realObjects; // key = part of the geometry

	/** Parallel array indexed by {@link #segments} position for O(1) lookups in {@code PathMovementHelper}. */
	private IShape[] realObjectsBySegment;

	public record MovementTarget(int segmentIndex, IPoint point) {}

	private record MovementTargetCache(Geometry geometry, double[] coordinates, double x, double y, double z,
			boolean threeD, MovementTarget target) {}

	private transient volatile MovementTargetCache movementTarget;

	/**
	 * Reuses destination projection while checking coordinates too: path geometries and target locations are mutable.
	 * The returned point must not be modified.
	 */
	public MovementTarget getMovementTarget() {
		final IShape last = segments.get(segments.size() - 1);
		final Geometry geometry = last.getInnerGeometry();
		final IPoint end = target.getLocation();
		final MovementTargetCache cached = movementTarget;
		// Check cached coordinates directly on the LineString's CoordinateSequence before materializing GamaPoint[].
		if (cached != null && cached.geometry() == geometry && cached.threeD() == threeD
				&& cached.x() == end.getX() && cached.y() == end.getY() && cached.z() == end.getZ()) {
			if (geometry instanceof LineString ls) {
				final CoordinateSequence cs = ls.getCoordinateSequence();
				final double[] cachedCoords = cached.coordinates();
				if (cs instanceof gama.api.utils.geometry.GamaCoordinateSequence gcs) {
					final double[] packed = gcs.getPackedOrdinatesOrNull();
					if (packed != null) {
						if (Arrays.equals(cachedCoords, packed)) return cached.target();
					} else if (cachedCoords.length == cs.size() * 3 && coordsMatch(cachedCoords, cs)) {
						return cached.target();
					}
				} else if (cachedCoords.length == cs.size() * 3 && coordsMatch(cachedCoords, cs)) {
					return cached.target();
				}
			} else {
				final IPoint[] pts = getPointsOf(last);
				if (cached.coordinates().length == pts.length * 3 && pointsMatch(cached.coordinates(), pts))
					return cached.target();
			}
		}
		final IPoint[] points = getPointsOf(last);
		IPoint projected = null;
		int segment = threeD ? 1 : 0;
		if (threeD) {
			double best = Double.MAX_VALUE;
			for (int i = 0; i < points.length; i++) {
				final double distance = points[i].euclidianDistanceTo(end);
				if (distance < best) {
					best = distance;
					segment = i;
					projected = GamaPointFactory.create(points[i]);
					if (distance == 0) break;
				}
			}
		} else {
			final int vertex = ArrayUtils.indexOf(points, end);
			if (vertex >= 0) {
				projected = GamaPointFactory.create(end);
				segment = vertex + 1;
			} else {
				projected = SpatialPunctal._closest_point_to(end, last);
				segment = 1;
				if (points.length >= 3) {
					double best = Double.MAX_VALUE;
					for (int i = 0; i < points.length - 1; i++) {
						final double distance = Distance.pointToSegment(projected.toCoordinate(),
								points[i].toCoordinate(), points[i + 1].toCoordinate());
						if (distance < best) {
							best = distance;
							segment = i + 1;
							projected.setZ(points[i].getZ() + (points[i + 1].getZ() - points[i].getZ())
									* projected.distance3D(points[i]) / points[i].distance3D(points[i + 1]));
						}
					}
				} else {
					projected.setZ(points[0].getZ() + (points[1].getZ() - points[0].getZ())
							* projected.distance3D(points[0]) / last.getPerimeter());
				}
			}
		}
		final MovementTarget result = new MovementTarget(segment, projected);
		final double[] coordinates = new double[points.length * 3];
		for (int i = 0; i < points.length; i++) {
			coordinates[3 * i] = points[i].getX();
			coordinates[3 * i + 1] = points[i].getY();
			coordinates[3 * i + 2] = points[i].getZ();
		}
		movementTarget = new MovementTargetCache(geometry, coordinates, end.getX(), end.getY(), end.getZ(), threeD, result);
		return result;
	}

	/**
	 * Instantiates a new gama spatial path.
	 *
	 * @param g
	 *            the g
	 * @param start
	 *            the start
	 * @param target
	 *            the target
	 * @param _edges
	 *            the edges
	 */
	public GamaSpatialPath(final GamaSpatialGraph g, final IShape start, final IShape target,
			final IList<? extends IShape> _edges) {
		super(g, start, target, _edges);
	}

	/**
	 * Instantiates a new gama spatial path.
	 *
	 * @param g
	 *            the g
	 * @param start
	 *            the start
	 * @param target
	 *            the target
	 * @param _edges
	 *            the edges
	 * @param modify_edges
	 *            the modify edges
	 */
	public GamaSpatialPath(final GamaSpatialGraph g, final IShape start, final IShape target,
			final IList<? extends IShape> _edges, final boolean modify_edges) {
		super(g, start, target, _edges, modify_edges);
	}

	/**
	 * Instantiates a new gama spatial path.
	 *
	 * @param start
	 *            the start
	 * @param target
	 *            the target
	 * @param edges
	 *            the edges
	 */
	public GamaSpatialPath(final IShape start, final IShape target, final IList<? extends IShape> edges) {
		super(null, start, target, edges, false);
	}

	/**
	 * Instantiates a new gama spatial path.
	 *
	 * @param start
	 *            the start
	 * @param target
	 *            the target
	 * @param edges
	 *            the edges
	 * @param modify_edges
	 *            the modify edges
	 */
	public GamaSpatialPath(final IShape start, final IShape target, final IList<? extends IShape> edges,
			final boolean modify_edges) {
		super(null, start, target, edges, modify_edges);
	}

	/**
	 * Instantiates a new gama spatial path.
	 *
	 * @param nodes
	 *            the nodes
	 */
	public GamaSpatialPath(final IList<? extends IShape> nodes) {
		super(nodes);
	}

	@Override
	protected IShape createEdge(final IShape v, final IShape v2) {
		return GamaShapeFactory.buildLine(v.getLocation(), v2.getLocation());
	}

	@Override
	public void init(final IGraph<IShape, IShape> g, final IShape start, final IShape target,
			final IList<? extends IShape> _edges, final boolean modify_edges) {
		super.init(g, start, target, _edges, modify_edges);
		movementTarget = null;
		source = start;
		this.target = target;
		this.graph = g;
		this.segments = GamaListFactory.create(Types.GEOMETRY, _edges == null ? 0 : _edges.size());
		realObjects = null;
		realObjectsBySegment = modify_edges && _edges != null && !_edges.isEmpty() ? new IShape[_edges.size()] : null;
		graphVersion = 0;
		final Geometry firstLine = _edges == null || _edges.isEmpty() ? null : _edges.get(0).getInnerGeometry();
		IPoint pt = null, pt0 = null, pt1 = null;
		if (firstLine != null) {
			final IPoint[] firstLinePoints = GeometryUtils.getPointsOf(firstLine);
			pt0 = firstLinePoints[0];
			pt1 = firstLinePoints[firstLinePoints.length - 1];
		}
		if (firstLine != null && _edges != null && pt0 != null && pt1 != null) {
			if (_edges.size() > 1) {
				final double Z = pt0.getZ();
				for (final IShape e : _edges) {
					for (final IPoint p : GeometryUtils.getPointsOf(e)) {
						if (p.getZ() != Z) {
							threeD = true;
							break;
						}
						if (threeD) { break; }
					}
				}
				final IShape secondLine = _edges.get(1).getGeometry();
				if (threeD) {
					pt = _edges.get(1).getPoints().contains(pt0) ? pt1 : pt0;
				} else {
					pt = pt0.euclidianDistanceTo(secondLine) > pt1.euclidianDistanceTo(secondLine) ? pt0 : pt1;
				}
			} else {
				final IShape lineEnd = edges.get(edges.size() - 1);
				final IPoint falseTarget = SpatialPunctal._closest_point_to(getEndVertex().getLocation(), lineEnd);
				pt = start.euclidianDistanceTo(pt0) < falseTarget.euclidianDistanceTo(pt0) ? pt0 : pt1;
			}
			if (graph != null) { graphVersion = graph.getPathComputer().getVersion(); }
			int cpt = 0;
			for (final IShape edge : _edges) {
				if (modify_edges) {
					final IAgent ag = edge instanceof IAgent i2 ? i2 : null;
					final IPoint[] points = getPointsOf(edge);
					final Geometry geom = edge.getInnerGeometry();
					Geometry geom2;
					final IPoint c0 = points[0];
					final IPoint c1 = points[points.length - 1];
					final IPoint[] coords = GamaCoordinateSequenceFactory.pointsOf(geom).toPointsArray().clone();
					if ((g == null || !g.isDirected()) && pt.euclidianDistanceTo(c0) > pt.euclidianDistanceTo(c1)) {
						ArrayUtils.reverse(coords);
						pt = c0;
					} else {
						pt = c1;
					}
					final ICoordinates cc = GamaCoordinateSequenceFactory.create(coords, false);
					geom2 = getGeometryFactory().createLineString(cc);
					// geom2 = geom.reverse();
					IShape edge2 = GamaShapeFactory.createFrom(geom2);
					boolean threeDGeom = false;
					if (threeD) {
						double zz = edge2.getPoints().get(0).getZ();
						for (int i = 1; i < edge2.getPoints().size(); i++) {
							if (edge2.getPoints().get(i).getZ() != zz) {
								threeDGeom = true;
								break;
							}
						}
					}
					if (!threeDGeom) {
						if (cpt == 0 && !source.equals(pt)) {
							IPoint falseSource = source.getLocation();
							if (source.euclidianDistanceTo(edge2) > min(0.01, edge2.getPerimeter() / 1000)) {
								falseSource = SpatialPunctal._closest_point_to(source, edge2);
								falseSource.setZ(zVal(falseSource, edge2));
							}
							edge2 = split_at(edge2.getInnerGeometry(), falseSource).get(1);
						}
						if (cpt == _edges.size() - 1 && !target.equals(getLastPointOf(edge2))) {
							IPoint falseTarget = target.getLocation();
							if (target.euclidianDistanceTo(edge2) > min(0.01, edge2.getPerimeter() / 1000)) {
								falseTarget = SpatialPunctal._closest_point_to(target, edge2);
								falseTarget.setZ(zVal(falseTarget, edge2));
							}
							edge2 = split_at(edge2.getInnerGeometry(), falseTarget).get(0);
						}
					} else {
						if (cpt == 0 && !source.equals(pt)) {
							IList<IShape> pts = GamaListFactory.create(Types.GEOMETRY);
							pts.add(source);
							if (edge2.getPoints().size() == 2) {
								pts.add(edge2.getPoints().get(edge2.getPoints().size() - 1));
							} else {
								int index = 0;
								double distMin = Double.MAX_VALUE;
								for (int i = 0; i < edge2.getPoints().size() - 1; i++) {
									IPoint p1 = edge2.getPoints().get(i);
									double dist = p1.euclidianDistanceTo(source);
									if (dist < distMin) {
										index = i;
										distMin = dist;
									}
								}
								for (int i = index + 1; i < edge2.getPoints().size(); i++) {
									pts.add(edge2.getPoints().get(i));
								}
							}
							edge2 = SpatialCreation.line(GAMA.getRuntimeScope(), pts);
						}
						if (cpt == _edges.size() - 1 && !target.equals(getLastPointOf(edge2))) {
							IList<IShape> pts = GamaListFactory.create(Types.GEOMETRY);
							pts.add(edge2.getPoints().get(0));

							if (edge2.getPoints().size() == 2) {
								pts.add(edge2.getPoints().get(0));
							} else {
								int index = 0;
								double distMin = Double.MAX_VALUE;
								for (int i = 1; i < edge2.getPoints().size(); i++) {
									IPoint p1 = edge2.getPoints().get(i);
									double dist = p1.euclidianDistanceTo(target);
									if (dist < distMin) {
										index = i;
										distMin = dist;
									}
								}
								for (int i = 0; i < index; i++) { pts.add(edge2.getPoints().get(i)); }
							}
							pts.add(target);

							edge2 = SpatialCreation.line(GAMA.getRuntimeScope(), pts);
						}

					}

					final IShape edgeGeom = edge2.getGeometry();
					if (realObjectsBySegment != null && cpt < realObjectsBySegment.length) {
						realObjectsBySegment[cpt] = ag != null ? ag : edge;
					}
					segments.add(edgeGeom);

				} else {
					segments.add(edge.getGeometry());
				}
				cpt++;
				// segmentsInGraph.put(agents, agents);
			}

		}
	}

	/**
	 * Z val.
	 *
	 * @param point
	 *            the point
	 * @param edge
	 *            the edge
	 * @return the double
	 */
	protected double zVal(final IPoint point, final IShape edge) {
		double z = 0.0;
		final var seq = GamaCoordinateSequenceFactory.pointsOf(edge.getInnerGeometry());
		final int nbSp = seq.size();
		if (nbSp < 2) return z;
		final double px = point.getX();
		final double py = point.getY();
		double minDistSq = Double.POSITIVE_INFINITY;
		double x0 = seq.getX(0), y0 = seq.getY(0), z0 = seq.getZ(0);
		for (int i = 1; i < nbSp; i++) {
			final double x1 = seq.getX(i), y1 = seq.getY(i), z1 = seq.getZ(i);
			final double distSq = GeometryUtils.pointToSegmentDistSq(px, py, x0, y0, x1, y1);
			if (distSq < minDistSq) {
				minDistSq = distSq;
				final double segLen = Math.hypot(x1 - x0, y1 - y0);
				final double dist0 = Math.hypot(px - x0, py - y0);
				z = z0 + (z1 - z0) * dist0 / segLen;
			}
			x0 = x1;
			y0 = y1;
			z0 = z1;
		}
		return z;
	}

	/**
	 * Instantiates a new gama spatial path.
	 *
	 * @param g
	 *            the g
	 * @param nodes
	 *            the nodes
	 */
	public GamaSpatialPath(final GamaSpatialGraph g, final IList<? extends IShape> nodes) {
		// FIXME call super super(param...);
		// DEBUG.OUT("GamaSpatialPath nodes: " + nodes);
		if (nodes.isEmpty()) {
			source = GamaPointFactory.create(0, 0);
			target = source;
		} else {
			source = nodes.get(0);
			target = nodes.get(nodes.size() - 1);
		}
		segments = GamaListFactory.<IShape> create(Types.GEOMETRY, Math.max(0, nodes.size() - 1));
		realObjects = null;
		realObjectsBySegment = null;
		graph = g;

		for (int i = 0, n = nodes.size(); i < n - 1; i++) {
			final IShape geom = GamaShapeFactory.buildLine(nodes.get(i).getLocation(), nodes.get(i + 1).getLocation());
			segments.add(geom);

			final IAgent ag = nodes.get(i).getAgent();
			if (ag != null) {
				if (realObjects == null) { realObjects = GamaMapFactory.createUnordered(); }
				realObjects.put(nodes.get(i).getGeometry(), ag);
			}
		}
		final IAgent ag = nodes.isEmpty() ? null : nodes.get(nodes.size() - 1).getAgent();
		if (ag != null) {
			if (realObjects == null) { realObjects = GamaMapFactory.createUnordered(); }
			realObjects.put(nodes.get(nodes.size() - 1).getGeometry(), ag);
		}
	}

	// /////////////////////////////////////////////////
	// Implements methods from IValue

	@Override
	public GamaSpatialPath copy(final IScope scope) {
		return new GamaSpatialPath(getGraph(), source, target, edges);
	}

	@Override
	public GamaSpatialGraph getGraph() { return (GamaSpatialGraph) graph; }

	// /////////////////////////////////////////////////
	// Implements methods from IPath
	//
	// @Override
	// public IList<IShape> getAgentList() {
	// GamaList<IShape> ags = GamaListFactory.create(Types.GEOMETRY);
	// ags.addAll(new HashSet<IShape>(realObjects.values()));
	// return ags;
	// }

	@Override
	public IList getEdgeGeometry() {
		// GamaList<IShape> ags = GamaListFactory.create(Types.GEOMETRY);
		// ags.addAll(new HashSet<IShape>(realObjects.values()));
		// return ags;
		return segments;
	}

	@Override
	public void acceptVisitor(final IAgent agent) {
		if (agent != null) { agent.setAttribute(agent.getScope(), MovingSkill.CURRENT_PATH, this); }
	}

	@Override
	public void forgetVisitor(final IAgent agent) {
		if (agent != null) { agent.setAttribute(agent.getScope(), MovingSkill.CURRENT_PATH, null); }
	}

	@Override
	public int indexOf(final IAgent a) {
		return Cast.asInt(null, a.getAttribute(a.getScope(), MovingSkill.INDEX_ON_PATH)); // ???
	}

	@Override
	public int indexSegmentOf(final IAgent a) {
		return Cast.asInt(null, a.getAttribute(a.getScope(), MovingSkill.INDEX_ON_PATH_SEGMENT)); // ???
	}

	@Override
	public boolean isVisitor(final IAgent a) {
		return a.getAttribute(a.getScope(), MovingSkill.CURRENT_PATH) == this;
	}

	@Override
	public void setIndexOf(final IAgent a, final int index) {
		a.setInt(a.getScope(), MovingSkill.INDEX_ON_PATH, index);
	}

	@Override
	public void setIndexSegementOf(final IAgent a, final int indexSegement) {
		a.setInt(a.getScope(), MovingSkill.INDEX_ON_PATH_SEGMENT, indexSegement);
	}

	@Override
	public double getDistance(final IScope scope) {
		if (segments == null || segments.isEmpty()) return Double.MAX_VALUE;
		final IPoint sourceEdges = GeometryUtils.getFirstPointOf(segments.get(0));
		final IPoint targetEdges = GeometryUtils.getLastPointOf(segments.get(getEdgeList().size() - 1));
		if (sourceEdges == null || targetEdges == null) return Double.MAX_VALUE;
		final boolean keepSource = source.getLocation().equals(sourceEdges);
		final boolean keepTarget = target.getLocation().equals(targetEdges);
		if (keepSource && keepTarget) {
			double d = 0d;
			for (final IShape g : segments) {
				IShape edge = this.getRealObject(g);
				double w = this.getGraph().getEdgeWeight(edge);
				d += edge.getPerimeter() == 0 ? 0.0 : g.getInnerGeometry().getLength() * w / edge.getPerimeter();
			}
			return d;
		}
		return getDistanceComplex(scope, keepSource, keepTarget);
	}

	/**
	 * Gets the distance complex.
	 *
	 * @param scope
	 *            the scope
	 * @param keepSource
	 *            the keep source
	 * @param keepTarget
	 *            the keep target
	 * @return the distance complex
	 */
	private double getDistanceComplex(final IScope scope, final boolean keepSource, final boolean keepTarget) {
		double distance = 0;
		int index = 0;
		int indexSegment = 0;
		final int nb = segments.size();
		IPoint currentLocation = source.getLocation();
		if (!keepSource) {
			double distanceS = Double.MAX_VALUE;
			IShape line = null;
			for (int i = 0; i < nb; i++) {
				line = segments.get(i);
				final double distS = line.euclidianDistanceTo(source);
				if (distS < distanceS) {
					distanceS = distS;
					index = i;
				}
			}
			line = segments.get(index);
			currentLocation = SpatialPunctal._closest_point_to(source, line);
			indexSegment = getIndexSegment(line, currentLocation, indexSegment, distanceS);
		}

		final IShape lineEnd = segments.get(nb - 1);
		int endIndexSegment = lineEnd.getInnerGeometry().getNumPoints();
		IPoint falseTarget = target.getLocation();
		if (!keepTarget) {
			falseTarget = SpatialPunctal._closest_point_to(getEndVertex(), lineEnd);
			endIndexSegment = getIndexSegment(lineEnd, falseTarget, 1, Double.MAX_VALUE);
		}

		for (int i = index; i < nb; i++) {
			final IShape line = segments.get(i);
			final Geometry lineGeom = line.getInnerGeometry();
			final CoordinateSequence seq = lineGeom instanceof LineString ls ? ls.getCoordinateSequence() : null;
			final Coordinate[] coords = seq == null ? lineGeom.getCoordinates() : null;
			final int nPts = seq != null ? seq.size() : coords.length;
			IShape edge = this.getRealObject(line);
			double w = this.getGraph().getEdgeWeight(edge);

			// fixes issue #149 - distance using a graph is x100 / x1000 bigger than distance using continuous space /
			// remove line.getPerimeter() from the coeff computation
			double coeff = w / edge.getPerimeter();

			for (int j = indexSegment; j < nPts; j++) {
				final IPoint pt;
				if (i == nb - 1 && j == endIndexSegment) {
					pt = falseTarget;
				} else if (seq != null) {
					final double z = seq.getZ(j);
					pt = GamaPointFactory.create(seq.getX(j), seq.getY(j), Double.isNaN(z) ? 0.0 : z);
				} else {
					pt = GamaPointFactory.create(coords[j]);
				}
				final double dist = currentLocation.euclidianDistanceTo(pt) * coeff;
				currentLocation = pt;
				distance = distance + dist;
				if (i == nb - 1 && j == endIndexSegment) { break; }
				indexSegment++;
			}
			indexSegment = 1;
			index++;
		}
		return distance;
	}

	/**
	 * Gets the index segment.
	 *
	 * @param line
	 *            the line
	 * @param targetLocation
	 *            the target location
	 * @param defaultIdx
	 *            the default idx
	 * @param initDistance
	 *            the init distance
	 * @return the index segment
	 */
	private int getIndexSegment(final IShape line, final IPoint targetLocation, final int defaultIdx,
			final double initDistance) {
		int index = defaultIdx;
		if (initDistance <= 0.0) return index;
		final Geometry inner = line.getInnerGeometry();
		if (inner.getNumPoints() >= 3) {
			final var seq = GamaCoordinateSequenceFactory.pointsOf(inner);
			final int nbSp = seq.size();
			if (nbSp < 2) return index;
			final double px = targetLocation.getX();
			final double py = targetLocation.getY();
			double minDistSq = initDistance * initDistance;
			double x0 = seq.getX(0), y0 = seq.getY(0);
			for (int i = 1; i < nbSp; i++) {
				final double x1 = seq.getX(i), y1 = seq.getY(i);
				final double distSq = GeometryUtils.pointToSegmentDistSq(px, py, x0, y0, x1, y1);
				if (distSq < minDistSq) {
					minDistSq = distSq;
					index = i;
				}
				x0 = x1;
				y0 = y1;
			}
		}
		return index;
	}

	@Override
	public ITopology getTopology(final IScope scope) {
		if (graph == null) return null;
		return ((GamaSpatialGraph) graph).getTopology(scope);
	}

	private static boolean coordsMatch(final double[] cachedCoords, final CoordinateSequence cs) {
		final int n = cs.size();
		for (int i = 0, k = 0; i < n; i++, k += 3) {
			final double rawZ = cs.getZ(i);
			final double cz = Double.isNaN(rawZ) ? 0d : rawZ;
			if (cachedCoords[k] != cs.getX(i) || cachedCoords[k + 1] != cs.getY(i) || cachedCoords[k + 2] != cz)
				return false;
		}
		return true;
	}

	private static boolean pointsMatch(final double[] cachedCoords, final IPoint[] pts) {
		for (int i = 0, k = 0; i < pts.length; i++, k += 3) {
			final IPoint p = pts[i];
			if (cachedCoords[k] != p.getX() || cachedCoords[k + 1] != p.getY() || cachedCoords[k + 2] != p.getZ())
				return false;
		}
		return true;
	}

	@Override
	public void setRealObjects(final IMap<IShape, IShape> realObjects) {
		this.realObjects = realObjects;
		this.realObjectsBySegment = null;
	}

	/**
	 * Installs segment-aligned real objects directly without allocating a {@code HashMap} or hashing segment
	 * geometries (which would force {@code Envelope} computation on every segment). The map is materialized lazily only
	 * if {@link #getRealObject(Object)} is called.
	 */
	public void setRealObjectsBySegment(final IShape[] bySegment) {
		this.realObjectsBySegment = bySegment;
		this.realObjects = null;
	}

	/**
	 * O(1) segment-indexed lookup avoiding {@code ForwardingMap}/{@code HashMap} hashing on {@code moveAlongPath}'s
	 * hot loop; falls back to {@link #getRealObject(Object)} if the path's real-object map was explicitly replaced.
	 */
	public IShape getRealObjectAt(final int index, final IShape segment) {
		final IShape[] bySeg = this.realObjectsBySegment;
		if (bySeg != null) {
			if (index >= 0 && index < bySeg.length && segments != null && index < segments.size()
					&& segments.get(index) == segment)
				return bySeg[index];
		} else if (realObjects == null) return null;
		return getRealObject(segment);
	}

	@Override
	public IShape getRealObject(final Object obj) {
		if (realObjects == null) {
			final IShape[] bySeg = this.realObjectsBySegment;
			if (bySeg == null) return null;
			final IMap<IShape, IShape> map = GamaMapFactory.createUnordered();
			final int n = segments == null ? 0 : Math.min(segments.size(), bySeg.length);
			for (int i = 0; i < n; i++) {
				final IShape r = bySeg[i];
				if (r != null) { map.put(segments.get(i), r); }
			}
			realObjects = map;
		}
		return realObjects.get(obj);
	}

	@Override
	public IShape getGeometry() {
		if (shape == null && segments.size() > 0) {
			if (segments.size() == 1) {
				shape = GamaShapeFactory.createFrom(segments.get(0));
			} else {
				// Pack consecutive unique (x, y, z) directly from each segment's CoordinateSequence into a single
				// double[], avoiding GamaPoint[] materialization, LinkedHashSet/Entry allocation, and clockwise checks.
				int totalPts = 0;
				final int segCount = segments.size();
				for (int i = 0; i < segCount; i++) {
					final Geometry g = segments.get(i).getInnerGeometry();
					if (g != null && !g.isEmpty()) { totalPts += GamaCoordinateSequenceFactory.pointsOf(g).size(); }
				}
				if (totalPts > 1) {
					final double[] ord = new double[totalPts * 3];
					int out = 0;
					for (int i = 0; i < segCount; i++) {
						final Geometry g = segments.get(i).getInnerGeometry();
						if (g == null || g.isEmpty()) { continue; }
						final CoordinateSequence cs = g instanceof LineString ls ? ls.getCoordinateSequence()
								: GamaCoordinateSequenceFactory.pointsOf(g);
						final int n = cs.size();
						for (int j = 0; j < n; j++) {
							final double x = cs.getX(j);
							final double y = cs.getY(j);
							final double rawZ = cs.getZ(j);
							final double z = Double.isNaN(rawZ) ? 0.0d : rawZ;
							if (out > 0 && x == ord[out - 3] && y == ord[out - 2] && z == ord[out - 1]) { continue; }
							ord[out++] = x;
							ord[out++] = y;
							ord[out++] = z;
						}
					}
					if (out >= 6) {
						final double[] finalOrd = out == ord.length ? ord : Arrays.copyOf(ord, out);
						shape = GamaShapeFactory.createFrom(getGeometryFactory()
								.createLineString(GamaCoordinateSequenceFactory.createPacked(3, finalOrd, false)));
					}
				}
			}
		}
		return shape;
	}

	@Override
	public void setGraph(final IGraph<IShape, IShape> graph) {
		this.graph = graph;
		graphVersion = graph.getPathComputer().getVersion();
		this.realObjectsBySegment = null;
		if (realObjects == null && !edges.isEmpty()) { realObjects = GamaMapFactory.createUnordered(); }
		for (final IShape edge : edges) {
			final IAgent ag = edge.getAgent();
			if (ag != null) {
				realObjects.put(edge.getGeometry(), ag);
			} else {
				realObjects.put(edge.getGeometry(), edge);
			}
		}

	}

	@Override
	public IList<IShape> getEdgeList() {
		if (edges == null) return segments;
		return edges;
	}

	@Override
	public IList<IShape> getVertexList() {
		if (graph == null) {
			final Collector.AsList<IShape> vertices = Collector.getList();
			IShape g = null;
			for (final Object ed : getEdgeList()) {
				g = (IShape) ed;
				vertices.add(GeometryUtils.getFirstPointOf(g));
			}
			if (g != null) { vertices.add(GeometryUtils.getLastPointOf(g)); }
			return vertices.items();
		}
		return getPathVertexList();
	}

	/**
	 * Gets the path vertex list.
	 *
	 * @return the path vertex list
	 */
	public IList<IShape> getPathVertexList() {
		final Graph<IShape, IShape> g = getGraph();
		final Collector.AsList<IShape> list = Collector.getList();
		IShape v = getStartVertex();
		list.add(v);
		IShape vPrev = null;
		for (final IShape e : getEdgeList()) {
			vPrev = v;
			v = getOppositeVertex(g, e, v);
			if (!v.equals(vPrev)) { list.add(v); }
		}
		return list.items();
	}

	/**
	 * Gets the opposite vertex.
	 *
	 * @param g
	 *            the g
	 * @param e
	 *            the e
	 * @param v
	 *            the v
	 * @return the opposite vertex
	 */
	public static IShape getOppositeVertex(final Graph<IShape, IShape> g, final IShape e, final IShape v) {
		final IShape source = g.getEdgeSource(e);
		final IShape target = g.getEdgeTarget(e);
		if (v.equals(source)) return target;
		if (v.equals(target)) return source;
		return v.euclidianDistanceTo(source) > v.euclidianDistanceTo(target) ? target : source;
	}

	/**
	 * Checks if is three D.
	 *
	 * @return true, if is three D
	 */
	public boolean isThreeD() { return threeD; }

}
