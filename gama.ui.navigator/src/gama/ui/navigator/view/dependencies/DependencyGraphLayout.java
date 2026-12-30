package gama.ui.navigator.view.dependencies;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.Comparator;
import java.util.ConcurrentModificationException;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;
import java.util.function.Consumer;

import org.eclipse.core.runtime.IProgressMonitor;
import org.eclipse.core.runtime.OperationCanceledException;
import org.eclipse.emf.common.util.URI;
import org.jgrapht.graph.DirectedPseudograph;
import org.jungrapht.visualization.layout.algorithms.FRLayoutAlgorithm;
import org.jungrapht.visualization.layout.algorithms.SugiyamaLayoutAlgorithm;
import org.jungrapht.visualization.layout.model.LayoutModel;
import org.jungrapht.visualization.layout.model.Rectangle;

import gama.ui.navigator.view.dependencies.ModelDependencyGraph.Edge;
import gama.ui.navigator.view.dependencies.ModelDependencyGraph.Resource;

/** The only adapter to Jungrapht; published geometry contains no library or SWT objects. */
public final class DependencyGraphLayout {

	public enum Algorithm {
		LAYERED, FORCE
	}

	public enum Orientation {
		HORIZONTAL, VERTICAL
	}

	public record Size(double width, double height) {}

	public record Measurements(Map<URI, Size> models, Map<Resource, Size> resources) {
		public Measurements {
			models = Map.copyOf(models);
			resources = Map.copyOf(resources);
		}
	}

	private record Group(Size size, Map<Resource, Bounds> resources) {}

	private record Column(double left, double right) {}

	private record Row(double top, double bottom) {}

	public record Point(double x, double y) {}

	public record Bounds(double x, double y, double width, double height) {
		public Point center() { return new Point(x + width / 2, y + height / 2); }
		public boolean contains(final double px, final double py) {
			return px >= x && px <= x + width && py >= y && py <= y + height;
		}
	}

	public record Geometry(ModelDependencyGraph graph, Map<URI, Bounds> cards, Map<Edge, List<Point>> routes,
			Map<Resource, Bounds> resourceCards, Map<Resource, List<Point>> resourceRoutes, double width, double height) {
		public Geometry {
			cards = Collections.unmodifiableMap(new LinkedHashMap<>(cards));
			final var copied = new LinkedHashMap<Edge, List<Point>>();
			routes.forEach((edge, points) -> copied.put(edge, List.copyOf(points)));
			routes = Collections.unmodifiableMap(copied);
			resourceCards = Collections.unmodifiableMap(new LinkedHashMap<>(resourceCards));
			final var copiedResources = new LinkedHashMap<Resource, List<Point>>();
			resourceRoutes.forEach((resource, points) -> copiedResources.put(resource, List.copyOf(points)));
			resourceRoutes = Collections.unmodifiableMap(copiedResources);
		}
	}

	private static final int LARGE_GRAPH_VERTICES = 50;
	private static final int LARGE_GRAPH_EDGES = 150;
	private static final int MAX_SINGLE_COLUMN_ROWS = 12;
	private static final int MAX_SINGLE_ROW_COLS = 6;
	private static final double CARD_ROW_GAP = 24;
	private static final double CARD_COL_GAP = 24;
	private static final double SUB_COLUMN_GAP = 24;
	private static final double LAYER_GAP = 72;

	private DependencyGraphLayout() {}

	public static Geometry compute(final ModelDependencyGraph snapshot, final Map<URI, Size> sizes,
			final IProgressMonitor monitor) {
		return compute(snapshot, new Measurements(sizes, Map.of()), Algorithm.LAYERED, Orientation.HORIZONTAL, monitor,
				null);
	}

	public static Geometry compute(final ModelDependencyGraph snapshot, final Measurements measurements,
			final IProgressMonitor monitor) {
		return compute(snapshot, measurements, Algorithm.LAYERED, Orientation.HORIZONTAL, monitor, null);
	}

	public static Geometry compute(final ModelDependencyGraph snapshot, final Measurements measurements,
			final IProgressMonitor monitor, final Consumer<Runnable> cancelHook) {
		return compute(snapshot, measurements, Algorithm.LAYERED, Orientation.HORIZONTAL, monitor, cancelHook);
	}

	public static Geometry compute(final ModelDependencyGraph snapshot, final Measurements measurements,
			final Algorithm algorithm, final IProgressMonitor monitor, final Consumer<Runnable> cancelHook) {
		return compute(snapshot, measurements, algorithm, Orientation.HORIZONTAL, monitor, cancelHook);
	}

	public static Geometry compute(final ModelDependencyGraph snapshot, final Measurements measurements,
			final Algorithm algorithm, final Orientation orientation, final IProgressMonitor monitor,
			final Consumer<Runnable> cancelHook) {
		final var groups = new LinkedHashMap<URI, Group>();
		final var sizes = new LinkedHashMap<URI, Size>();
		final var resourcesByOwner = new LinkedHashMap<URI, List<Resource>>();
		for (final var resource : snapshot.resources()) {
			resourcesByOwner.computeIfAbsent(resource.owner(), key -> new ArrayList<>()).add(resource);
		}
		for (final URI uri : snapshot.nodes().keySet()) {
			checkCanceled(monitor);
			final var group = group(measurements.models().get(uri), resourcesByOwner.getOrDefault(uri, List.of()),
					measurements.resources());
			groups.put(uri, group);
			sizes.put(uri, group.size());
		}
		final var graph = new DirectedPseudograph<URI, Edge>(null, null, false);
		snapshot.nodes().keySet().stream().sorted(Comparator.comparing(URI::toString)).forEach(graph::addVertex);
		snapshot.edges().forEach(edge -> graph.addEdge(edge.source(), edge.target(), edge));
		// Self-imports stay visible but must not enter the layout algorithms.
		final var loops = new ArrayList<Edge>();
		for (final var edge : snapshot.edges()) {
			if (edge.source().equals(edge.target())) {
				loops.add(edge);
				graph.removeEdge(edge);
			}
		}
		checkCanceled(monitor);
		if (algorithm == Algorithm.FORCE) {
			return computeForce(snapshot, measurements, groups, sizes, graph, loops, orientation, monitor);
		}
		return computeLayered(snapshot, measurements, groups, sizes, graph, loops, orientation, monitor, cancelHook);
	}

	private static Geometry computeLayered(final ModelDependencyGraph snapshot, final Measurements measurements,
			final Map<URI, Group> groups, final Map<URI, Size> sizes, final DirectedPseudograph<URI, Edge> graph,
			final List<Edge> loops, final Orientation orientation, final IProgressMonitor monitor,
			final Consumer<Runnable> cancelHook) {
		final boolean vertical = orientation == Orientation.VERTICAL;
		// Transpose sweeps every adjacent pair per layer; on dense graphs with many long-edge
		// synthetic vertices (e.g. hundreds of models and thousands of imports), disabling it
		// and capping crossing sweeps avoids multi-second stalls while preserving layer order.
		final boolean largeGraph =
				graph.vertexSet().size() > LARGE_GRAPH_VERTICES || graph.edgeSet().size() > LARGE_GRAPH_EDGES;
		final var model = LayoutModel.<URI>builder().graph(graph).size(1000, 1000).build();
		final var algorithm = SugiyamaLayoutAlgorithm.<URI, Edge>edgeAwareBuilder()
				.threaded(false).separateComponents(false).expandLayout(false)
				.maxLevelCross(largeGraph ? 4 : 8)
				.transpose(!largeGraph)
				.postStraighten(false)
				.vertexBoundsFunction(uri -> {
					checkCanceled(monitor);
					// Jungrapht represents routing-only synthetic vertices with a null model vertex.
					if (uri == null) return Rectangle.IDENTITY;
					final var size = sizes.get(uri);
					if (vertical) {
						return Rectangle.of(-(size.width() + 28) / 2, -(size.height() + 40) / 2,
								size.width() + 28, size.height() + 40);
					}
					// Layout is top-down; swap dimensions before rotating its geometry to left-to-right.
					return Rectangle.of(-(size.height() + 28) / 2, -(size.width() + 40) / 2,
							size.height() + 28, size.width() + 40);
				})
				.edgeComparator((a, b) -> {
					checkCanceled(monitor);
					final int source = a.source().toString().compareTo(b.source().toString());
					return source == 0 ? a.target().toString().compareTo(b.target().toString()) : source;
				}).build();
		if (cancelHook != null) {
			cancelHook.accept(() -> {
				try {
					algorithm.cancel();
				} catch (final ConcurrentModificationException ignored) {
					// Jungrapht stores runnables in a plain HashSet; retry once if cancel raced with visit startup.
				}
			});
		}
		try {
			checkCanceled(monitor);
			if (graph.vertexSet().size() == 1) {
				model.set(graph.vertexSet().iterator().next(), 0, 0);
			} else {
				algorithm.visit(model);
			}
		} finally {
			if (cancelHook != null) cancelHook.accept(null);
		}
		checkCanceled(monitor);
		final var layoutRoutes = new LinkedHashMap<Edge, List<Point>>();
		final var layerSpans = new TreeMap<Double, Double>();
		final var layerCards = new TreeMap<Double, List<URI>>();
		for (final URI uri : graph.vertexSet()) {
			final var position = model.get(uri);
			final double span = vertical ? sizes.get(uri).height() : sizes.get(uri).width();
			layerSpans.merge(position.y, span, Math::max);
			layerCards.computeIfAbsent(position.y, key -> new ArrayList<>()).add(uri);
		}
		for (final var vertices : layerCards.values()) {
			vertices.sort(Comparator.comparingDouble(uri -> model.get(uri).x));
		}
		if (vertical) {
			final int maxCols = Math.max(MAX_SINGLE_ROW_COLS, (int) Math.ceil(Math.sqrt(graph.vertexSet().size() * 0.25)));
			final double maxRowWidth = maxCols * 244.0;
			for (final var vertices : layerCards.values()) {
				if (vertices.size() > maxCols || rowWidth(vertices, sizes) > maxRowWidth) {
					return layoutWrappedLayersVertical(snapshot, measurements, groups, sizes, layerCards, loops,
							maxCols, maxRowWidth, monitor);
				}
			}
			return layoutSingleRowLayersVertical(snapshot, measurements, groups, sizes, graph, loops, model, algorithm,
					layerSpans, layerCards, monitor);
		}
		final int maxRows = Math.max(MAX_SINGLE_COLUMN_ROWS, (int) Math.ceil(Math.sqrt(graph.vertexSet().size() * 1.1)));
		final double maxColumnHeight = maxRows * 80.0;
		for (final var vertices : layerCards.values()) {
			if (vertices.size() > maxRows || columnHeight(vertices, sizes) > maxColumnHeight) {
				return layoutWrappedLayersHorizontal(snapshot, measurements, groups, sizes, layerCards, loops,
						maxRows, maxColumnHeight, monitor);
			}
		}
		for (final var edge : graph.edgeSet()) {
			final var points = algorithm.getEdgeArticulationFunction().apply(edge).stream()
					.map(p -> new Point(p.y, p.x)).toList();
			layoutRoutes.put(edge, points);
			for (final var point : points) layerSpans.putIfAbsent(point.x(), 0.0);
		}
		// Jungrapht stretches coordinates into a square independently of card dimensions.
		// Repack its layers and compress their cross-axis spacing, preserving its ordering and routes.
		final var layerPositions = new LinkedHashMap<Double, Double>();
		double nextX = 0;
		for (final var layer : layerSpans.entrySet()) {
			final double width = Math.max(12, layer.getValue());
			layerPositions.put(layer.getKey(), nextX + width / 2);
			nextX += width + 56;
		}
		double verticalScale = 0;
		for (final var vertices : layerCards.values()) {
			for (int i = 1; i < vertices.size(); i++) {
				final URI before = vertices.get(i - 1), after = vertices.get(i);
				final double distance = model.get(after).x - model.get(before).x;
				if (distance > 0) verticalScale = Math.max(verticalScale,
						(sizes.get(before).height() / 2 + sizes.get(after).height() / 2 + 24) / distance);
			}
		}
		// Long and backward imports have routing-only vertices that also need to clear resource clusters.
		if (!snapshot.resources().isEmpty()) {
			for (final var points : layoutRoutes.values()) {
				for (final var point : points) {
					for (final URI uri : layerCards.getOrDefault(point.x(), List.of())) {
						final double distance = Math.abs(point.y() - model.get(uri).x);
						if (distance > 1e-8) verticalScale = Math.max(verticalScale,
								(sizes.get(uri).height() / 2 + 12) / distance);
					}
				}
			}
		}
		final double crossScale = verticalScale == 0 ? 0.25 : verticalScale;
		final var cards = new LinkedHashMap<URI, Bounds>();
		final var resourceCards = new LinkedHashMap<Resource, Bounds>();
		final var columns = new LinkedHashMap<Double, Column>();
		double minX = Double.POSITIVE_INFINITY, minY = Double.POSITIVE_INFINITY;
		double cardsMinY = Double.POSITIVE_INFINITY, cardsMaxY = Double.NEGATIVE_INFINITY;
		for (final URI uri : graph.vertexSet()) {
			final var point = model.get(uri);
			final var size = sizes.get(uri);
			final var cluster = new Bounds(layerPositions.get(point.y) - size.width() / 2,
					point.x * crossScale - size.height() / 2,
					size.width(), size.height());
			final var modelSize = measurements.models().get(uri);
			final var card = new Bounds(cluster.center().x() - modelSize.width() / 2, cluster.y(),
					modelSize.width(), modelSize.height());
			cards.put(uri, card);
			groups.get(uri).resources().forEach((resource, b) -> resourceCards.put(resource,
					new Bounds(cluster.x() + b.x(), cluster.y() + b.y(), b.width(), b.height())));
			columns.merge(cluster.center().x(), new Column(cluster.x(), cluster.x() + cluster.width()),
					(a, b) -> new Column(Math.min(a.left(), b.left()), Math.max(a.right(), b.right())));
			minX = Math.min(minX, cluster.x());
			minY = Math.min(minY, cluster.y());
			cardsMinY = Math.min(cardsMinY, cluster.y());
			cardsMaxY = Math.max(cardsMaxY, cluster.y() + cluster.height());
		}
		// Dense graphs with many long-edge synthetic vertices can extend routing coordinates far beyond
		// real cards after cross-axis scaling; clamp intermediate bends near the cards' vertical span.
		final double routeMinY = cardsMinY - 40;
		final double routeMaxY = cardsMaxY + 40;
		final var routes = new LinkedHashMap<Edge, List<Point>>();
		for (final var edge : snapshot.edges()) {
			checkCanceled(monitor);
			final var source = cards.get(edge.source());
			final var target = cards.get(edge.target());
			final var points = new ArrayList<Point>();
			if (loops.contains(edge)) {
				points.addAll(selfLoopRoute(source, snapshot.resources().isEmpty()));
			} else {
				final var raw = layoutRoutes.get(edge);
				for (int i = 0; i < raw.size(); i++) {
					final var p = raw.get(i);
					double y = p.y() * crossScale;
					if (i > 0 && i < raw.size() - 1) y = Math.max(routeMinY, Math.min(routeMaxY, y));
					points.add(new Point(layerPositions.get(p.x()), y));
				}
				if (points.size() < 2) {
					points.clear();
					points.add(source.center());
					points.add(target.center());
				}
				if (distance(points.getFirst(), source.center()) > distance(points.getLast(), source.center())) {
					Collections.reverse(points);
				}
				points.set(0, source.center());
				points.set(points.size() - 1, target.center());
				final var routed = routeThroughColumns(points, source, target, columns);
				points.clear();
				points.addAll(routed);
			}
			for (final var p : points) {
				minX = Math.min(minX, p.x());
				minY = Math.min(minY, p.y());
			}
			routes.put(edge, points);
		}
		return finalizeGeometry(snapshot, cards, resourceCards, routes, minX, minY, monitor);
	}

	/**
	 * Packs tall hierarchical layers into balanced multi-column blocks while keeping Sugiyama's layer assignment
	 * and within-layer ordering, avoiding unreadable single-column vertical strips on large models.
	 */
	private static Geometry layoutWrappedLayersHorizontal(final ModelDependencyGraph snapshot,
			final Measurements measurements, final Map<URI, Group> groups, final Map<URI, Size> sizes,
			final TreeMap<Double, List<URI>> layerCards, final List<Edge> loops, final int maxRows,
			final double maxColumnHeight, final IProgressMonitor monitor) {
		final var cards = new LinkedHashMap<URI, Bounds>();
		final var resourceCards = new LinkedHashMap<Resource, Bounds>();
		double minX = Double.POSITIVE_INFINITY, minY = Double.POSITIVE_INFINITY;
		double cursorX = 0;
		for (final var vertices : layerCards.values()) {
			checkCanceled(monitor);
			final double totalHeight = columnHeight(vertices, sizes);
			final int colsByCount = (vertices.size() + maxRows - 1) / maxRows;
			final int colsByHeight = Math.max(1, (int) Math.ceil(totalHeight / maxColumnHeight));
			final int cols = Math.min(vertices.size(), Math.max(colsByCount, colsByHeight));
			final int rows = (vertices.size() + cols - 1) / cols;
			for (int c = 0; c < cols; c++) {
				final int start = c * rows;
				if (start >= vertices.size()) break;
				final int end = Math.min(vertices.size(), start + rows);
				double subWidth = 0;
				double subHeight = 0;
				for (int i = start; i < end; i++) {
					final var size = sizes.get(vertices.get(i));
					subWidth = Math.max(subWidth, size.width());
					subHeight += size.height() + (i > start ? CARD_ROW_GAP : 0);
				}
				double y = -subHeight / 2;
				for (int i = start; i < end; i++) {
					final URI uri = vertices.get(i);
					final var size = sizes.get(uri);
					final var cluster = new Bounds(cursorX + (subWidth - size.width()) / 2, y,
							size.width(), size.height());
					final var modelSize = measurements.models().get(uri);
					final var card = new Bounds(cluster.center().x() - modelSize.width() / 2, cluster.y(),
							modelSize.width(), modelSize.height());
					cards.put(uri, card);
					groups.get(uri).resources().forEach((resource, b) -> resourceCards.put(resource,
							new Bounds(cluster.x() + b.x(), cluster.y() + b.y(), b.width(), b.height())));
					minX = Math.min(minX, cluster.x());
					minY = Math.min(minY, cluster.y());
					y += size.height() + CARD_ROW_GAP;
				}
				cursorX += subWidth + (c < cols - 1 ? SUB_COLUMN_GAP : 0);
			}
			cursorX += LAYER_GAP;
		}
		final var routes = new LinkedHashMap<Edge, List<Point>>();
		for (final var edge : snapshot.edges()) {
			checkCanceled(monitor);
			final var source = cards.get(edge.source());
			final var target = cards.get(edge.target());
			final List<Point> points = loops.contains(edge) ? selfLoopRoute(source, snapshot.resources().isEmpty())
					: List.of(clipToBorder(source, target.center()), clipToBorder(target, source.center()));
			for (final var p : points) {
				minX = Math.min(minX, p.x());
				minY = Math.min(minY, p.y());
			}
			routes.put(edge, points);
		}
		return finalizeGeometry(snapshot, cards, resourceCards, routes, minX, minY, monitor);
	}

	private static Geometry layoutSingleRowLayersVertical(final ModelDependencyGraph snapshot,
			final Measurements measurements, final Map<URI, Group> groups, final Map<URI, Size> sizes,
			final DirectedPseudograph<URI, Edge> graph, final List<Edge> loops, final LayoutModel<URI> model,
			final SugiyamaLayoutAlgorithm<URI, Edge> algorithm, final TreeMap<Double, Double> layerHeights,
			final TreeMap<Double, List<URI>> layerCards, final IProgressMonitor monitor) {
		final var layoutRoutes = new LinkedHashMap<Edge, List<Point>>();
		for (final var edge : graph.edgeSet()) {
			final var points = algorithm.getEdgeArticulationFunction().apply(edge).stream()
					.map(p -> new Point(p.x, p.y)).toList();
			layoutRoutes.put(edge, points);
			for (final var point : points) layerHeights.putIfAbsent(point.y(), 0.0);
		}
		final var layerPositions = new LinkedHashMap<Double, Double>();
		double nextY = 0;
		for (final var layer : layerHeights.entrySet()) {
			final double height = Math.max(12, layer.getValue());
			layerPositions.put(layer.getKey(), nextY + height / 2);
			nextY += height + 56;
		}
		double horizontalScale = 0;
		for (final var vertices : layerCards.values()) {
			for (int i = 1; i < vertices.size(); i++) {
				final URI before = vertices.get(i - 1), after = vertices.get(i);
				final double distance = model.get(after).x - model.get(before).x;
				if (distance > 0) horizontalScale = Math.max(horizontalScale,
						(sizes.get(before).width() / 2 + sizes.get(after).width() / 2 + 24) / distance);
			}
		}
		if (!snapshot.resources().isEmpty()) {
			for (final var points : layoutRoutes.values()) {
				for (final var point : points) {
					for (final URI uri : layerCards.getOrDefault(point.y(), List.of())) {
						final double distance = Math.abs(point.x() - model.get(uri).x);
						if (distance > 1e-8) horizontalScale = Math.max(horizontalScale,
								(sizes.get(uri).width() / 2 + 12) / distance);
					}
				}
			}
		}
		final double crossScale = horizontalScale == 0 ? 0.5 : horizontalScale;
		final var cards = new LinkedHashMap<URI, Bounds>();
		final var resourceCards = new LinkedHashMap<Resource, Bounds>();
		final var rows = new LinkedHashMap<Double, Row>();
		double minX = Double.POSITIVE_INFINITY, minY = Double.POSITIVE_INFINITY;
		double cardsMinX = Double.POSITIVE_INFINITY, cardsMaxX = Double.NEGATIVE_INFINITY;
		for (final URI uri : graph.vertexSet()) {
			final var point = model.get(uri);
			final var size = sizes.get(uri);
			final var cluster = new Bounds(point.x * crossScale - size.width() / 2,
					layerPositions.get(point.y) - size.height() / 2,
					size.width(), size.height());
			final var modelSize = measurements.models().get(uri);
			final var card = new Bounds(cluster.center().x() - modelSize.width() / 2, cluster.y(),
					modelSize.width(), modelSize.height());
			cards.put(uri, card);
			groups.get(uri).resources().forEach((resource, b) -> resourceCards.put(resource,
					new Bounds(cluster.x() + b.x(), cluster.y() + b.y(), b.width(), b.height())));
			rows.merge(cluster.center().y(), new Row(cluster.y(), cluster.y() + cluster.height()),
					(a, b) -> new Row(Math.min(a.top(), b.top()), Math.max(a.bottom(), b.bottom())));
			minX = Math.min(minX, cluster.x());
			minY = Math.min(minY, cluster.y());
			cardsMinX = Math.min(cardsMinX, cluster.x());
			cardsMaxX = Math.max(cardsMaxX, cluster.x() + cluster.width());
		}
		final double routeMinX = cardsMinX - 40;
		final double routeMaxX = cardsMaxX + 40;
		final var routes = new LinkedHashMap<Edge, List<Point>>();
		for (final var edge : snapshot.edges()) {
			checkCanceled(monitor);
			final var source = cards.get(edge.source());
			final var target = cards.get(edge.target());
			final var points = new ArrayList<Point>();
			if (loops.contains(edge)) {
				points.addAll(selfLoopRoute(source, snapshot.resources().isEmpty()));
			} else {
				final var raw = layoutRoutes.get(edge);
				for (int i = 0; i < raw.size(); i++) {
					final var p = raw.get(i);
					double x = p.x() * crossScale;
					if (i > 0 && i < raw.size() - 1) x = Math.max(routeMinX, Math.min(routeMaxX, x));
					points.add(new Point(x, layerPositions.get(p.y())));
				}
				if (points.size() < 2) {
					points.clear();
					points.add(source.center());
					points.add(target.center());
				}
				if (distance(points.getFirst(), source.center()) > distance(points.getLast(), source.center())) {
					Collections.reverse(points);
				}
				points.set(0, source.center());
				points.set(points.size() - 1, target.center());
				final var routed = routeThroughRows(points, source, target, rows);
				points.clear();
				points.addAll(routed);
			}
			for (final var p : points) {
				minX = Math.min(minX, p.x());
				minY = Math.min(minY, p.y());
			}
			routes.put(edge, points);
		}
		return finalizeGeometry(snapshot, cards, resourceCards, routes, minX, minY, monitor);
	}

	/**
	 * Packs wide hierarchical layers into balanced multi-row blocks flowing top-to-bottom.
	 */
	private static Geometry layoutWrappedLayersVertical(final ModelDependencyGraph snapshot,
			final Measurements measurements, final Map<URI, Group> groups, final Map<URI, Size> sizes,
			final TreeMap<Double, List<URI>> layerCards, final List<Edge> loops, final int maxCols,
			final double maxRowWidth, final IProgressMonitor monitor) {
		final var cards = new LinkedHashMap<URI, Bounds>();
		final var resourceCards = new LinkedHashMap<Resource, Bounds>();
		double minX = Double.POSITIVE_INFINITY, minY = Double.POSITIVE_INFINITY;
		double cursorY = 0;
		for (final var vertices : layerCards.values()) {
			checkCanceled(monitor);
			final double totalWidth = rowWidth(vertices, sizes);
			final int rowsByCount = (vertices.size() + maxCols - 1) / maxCols;
			final int rowsByWidth = Math.max(1, (int) Math.ceil(totalWidth / maxRowWidth));
			final int rows = Math.min(vertices.size(), Math.max(rowsByCount, rowsByWidth));
			final int cols = (vertices.size() + rows - 1) / rows;
			for (int r = 0; r < rows; r++) {
				final int start = r * cols;
				if (start >= vertices.size()) break;
				final int end = Math.min(vertices.size(), start + cols);
				double subWidth = 0;
				double subHeight = 0;
				for (int i = start; i < end; i++) {
					final var size = sizes.get(vertices.get(i));
					subWidth += size.width() + (i > start ? CARD_COL_GAP : 0);
					subHeight = Math.max(subHeight, size.height());
				}
				double x = -subWidth / 2;
				for (int i = start; i < end; i++) {
					final URI uri = vertices.get(i);
					final var size = sizes.get(uri);
					final var cluster = new Bounds(x, cursorY, size.width(), size.height());
					final var modelSize = measurements.models().get(uri);
					final var card = new Bounds(cluster.center().x() - modelSize.width() / 2, cluster.y(),
							modelSize.width(), modelSize.height());
					cards.put(uri, card);
					groups.get(uri).resources().forEach((resource, b) -> resourceCards.put(resource,
							new Bounds(cluster.x() + b.x(), cluster.y() + b.y(), b.width(), b.height())));
					minX = Math.min(minX, cluster.x());
					minY = Math.min(minY, cluster.y());
					x += size.width() + CARD_COL_GAP;
				}
				cursorY += subHeight + (r < rows - 1 ? CARD_ROW_GAP : 0);
			}
			cursorY += LAYER_GAP;
		}
		final var routes = new LinkedHashMap<Edge, List<Point>>();
		for (final var edge : snapshot.edges()) {
			checkCanceled(monitor);
			final var source = cards.get(edge.source());
			final var target = cards.get(edge.target());
			final List<Point> points = loops.contains(edge) ? selfLoopRoute(source, snapshot.resources().isEmpty())
					: List.of(clipToBorder(source, target.center()), clipToBorder(target, source.center()));
			for (final var p : points) {
				minX = Math.min(minX, p.x());
				minY = Math.min(minY, p.y());
			}
			routes.put(edge, points);
		}
		return finalizeGeometry(snapshot, cards, resourceCards, routes, minX, minY, monitor);
	}

	private static double columnHeight(final List<URI> vertices, final Map<URI, Size> sizes) {
		double height = 0;
		for (int i = 0; i < vertices.size(); i++) {
			height += sizes.get(vertices.get(i)).height() + (i > 0 ? CARD_ROW_GAP : 0);
		}
		return height;
	}

	private static double rowWidth(final List<URI> vertices, final Map<URI, Size> sizes) {
		double width = 0;
		for (int i = 0; i < vertices.size(); i++) {
			width += sizes.get(vertices.get(i)).width() + (i > 0 ? CARD_COL_GAP : 0);
		}
		return width;
	}

	private static Geometry computeForce(final ModelDependencyGraph snapshot, final Measurements measurements,
			final Map<URI, Group> groups, final Map<URI, Size> sizes, final DirectedPseudograph<URI, Edge> graph,
			final List<Edge> loops, final Orientation orientation, final IProgressMonitor monitor) {
		final var vertices = new ArrayList<>(graph.vertexSet());
		final int n = vertices.size();
		final double[] cx = new double[n];
		final double[] cy = new double[n];
		final double[] w = new double[n];
		final double[] h = new double[n];
		for (int i = 0; i < n; i++) {
			final var size = sizes.get(vertices.get(i));
			w[i] = size.width();
			h[i] = size.height();
		}
		if (n > 1) {
			double totalArea = 0;
			for (int i = 0; i < n; i++) totalArea += (w[i] + 24) * (h[i] + 24);
			final double width;
			final double height;
			if (orientation == Orientation.VERTICAL) {
				width = Math.max(800, Math.sqrt(totalArea) * 1.15);
				height = width * 1.8;
			} else {
				height = Math.max(600, Math.sqrt(totalArea / 1.5) * 1.15);
				width = height * 1.5;
			}
			final var model = LayoutModel.<URI>builder().graph(graph)
					.size((int) Math.ceil(width), (int) Math.ceil(height)).build();
			final var fr = FRLayoutAlgorithm.<URI>builder().maxIterations(300).randomSeed(42L).build();
			fr.visit(model);
			while (!fr.done()) {
				checkCanceled(monitor);
				fr.step();
			}
			for (int i = 0; i < n; i++) {
				final var p = model.get(vertices.get(i));
				cx[i] = p.x;
				cy[i] = p.y;
			}
			separateOverlaps(cx, cy, w, h, 22, orientation == Orientation.VERTICAL, monitor);
		}
		final var cards = new LinkedHashMap<URI, Bounds>();
		final var resourceCards = new LinkedHashMap<Resource, Bounds>();
		double minX = Double.POSITIVE_INFINITY, minY = Double.POSITIVE_INFINITY;
		for (int i = 0; i < n; i++) {
			final URI uri = vertices.get(i);
			final var cluster = new Bounds(cx[i] - w[i] / 2, cy[i] - h[i] / 2, w[i], h[i]);
			final var modelSize = measurements.models().get(uri);
			final var card = new Bounds(cluster.center().x() - modelSize.width() / 2, cluster.y(),
					modelSize.width(), modelSize.height());
			cards.put(uri, card);
			groups.get(uri).resources().forEach((resource, b) -> resourceCards.put(resource,
					new Bounds(cluster.x() + b.x(), cluster.y() + b.y(), b.width(), b.height())));
			minX = Math.min(minX, cluster.x());
			minY = Math.min(minY, cluster.y());
		}
		final var routes = new LinkedHashMap<Edge, List<Point>>();
		for (final var edge : snapshot.edges()) {
			checkCanceled(monitor);
			final var source = cards.get(edge.source());
			final var target = cards.get(edge.target());
			final List<Point> points = loops.contains(edge) ? selfLoopRoute(source, snapshot.resources().isEmpty())
					: List.of(clipToBorder(source, target.center()), clipToBorder(target, source.center()));
			for (final var p : points) {
				minX = Math.min(minX, p.x());
				minY = Math.min(minY, p.y());
			}
			routes.put(edge, points);
		}
		return finalizeGeometry(snapshot, cards, resourceCards, routes, minX, minY, monitor);
	}

	private static void separateOverlaps(final double[] cx, final double[] cy, final double[] w, final double[] h,
			final double padding, final boolean vertical, final IProgressMonitor monitor) {
		final int n = cx.length;
		final int maxIter = vertical ? 150 : 400;
		for (int iter = 0; iter < maxIter; iter++) {
			checkCanceled(monitor);
			boolean moved = false;
			for (int i = 0; i < n; i++) {
				for (int j = i + 1; j < n; j++) {
					final double minDx = (w[i] + w[j]) / 2 + padding;
					final double minDy = (h[i] + h[j]) / 2 + padding;
					final double dx = cx[j] - cx[i];
					final double dy = cy[j] - cy[i];
					final double ox = minDx - Math.abs(dx);
					final double oy = minDy - Math.abs(dy);
					if (ox > 0.1 && oy > 0.1) {
						moved = true;
						final boolean pushHorizontal = vertical ? ox / minDx < (oy / minDy) * 0.7 : ox / minDx < oy / minDy;
						if (pushHorizontal) {
							final double sign = Math.abs(dx) < 1e-6 ? ((i + j) % 2 == 0 ? 1 : -1) : Math.signum(dx);
							final double push = sign * ox * 0.51;
							cx[i] -= push;
							cx[j] += push;
						} else {
							final double sign = Math.abs(dy) < 1e-6 ? ((i + j) % 2 == 0 ? 1 : -1) : Math.signum(dy);
							final double push = sign * oy * 0.51;
							cy[i] -= push;
							cy[j] += push;
						}
					}
				}
			}
			if (!moved) return;
		}
		// Guaranteed fallback: place each card below any already-placed overlapping card in top-to-bottom order.
		final Integer[] order = new Integer[n];
		for (int i = 0; i < n; i++) order[i] = i;
		Arrays.sort(order, Comparator.comparingDouble(i -> cy[i]));
		for (int b = 1; b < n; b++) {
			checkCanceled(monitor);
			final int j = order[b];
			boolean shifted;
			do {
				shifted = false;
				for (int a = 0; a < b; a++) {
					final int i = order[a];
					final double minDx = (w[i] + w[j]) / 2 + padding;
					final double minDy = (h[i] + h[j]) / 2 + padding;
					if (Math.abs(cx[j] - cx[i]) < minDx && Math.abs(cy[j] - cy[i]) < minDy - 1e-4) {
						cy[j] = cy[i] + minDy;
						shifted = true;
					}
				}
			} while (shifted);
		}
	}

	private static Point clipToBorder(final Bounds card, final Point towards) {
		final var center = card.center();
		final double dx = towards.x() - center.x();
		final double dy = towards.y() - center.y();
		if (Math.abs(dx) < 1e-6 && Math.abs(dy) < 1e-6) return center;
		final double tx = Math.abs(dx) < 1e-6 ? Double.POSITIVE_INFINITY : (card.width() / 2) / Math.abs(dx);
		final double ty = Math.abs(dy) < 1e-6 ? Double.POSITIVE_INFINITY : (card.height() / 2) / Math.abs(dy);
		final double t = Math.min(tx, ty);
		return new Point(center.x() + dx * t, center.y() + dy * t);
	}

	private static List<Point> selfLoopRoute(final Bounds source, final boolean noResources) {
		final double top = source.y() - (noResources ? 25 : 12);
		return List.of(new Point(source.x() + source.width(), source.y() + source.height() / 2),
				new Point(source.x() + source.width() + 35, source.y() + source.height() / 2),
				new Point(source.x() + source.width() + 35, top),
				new Point(source.x() + source.width() / 2, top),
				new Point(source.x() + source.width() / 2, source.y()));
	}

	private static Geometry finalizeGeometry(final ModelDependencyGraph snapshot, final Map<URI, Bounds> cards,
			final Map<Resource, Bounds> resourceCards, final Map<Edge, List<Point>> routes, final double minX,
			final double minY, final IProgressMonitor monitor) {
		final double dx = 36 - minX, dy = 36 - minY;
		cards.replaceAll((uri, b) -> new Bounds(b.x() + dx, b.y() + dy, b.width(), b.height()));
		resourceCards.replaceAll((resource, b) -> new Bounds(b.x() + dx, b.y() + dy, b.width(), b.height()));
		routes.replaceAll((edge, points) -> points.stream().map(p -> new Point(p.x() + dx, p.y() + dy)).toList());
		final var resourceRoutes = new LinkedHashMap<Resource, List<Point>>();
		for (final var entry : resourceCards.entrySet()) {
			checkCanceled(monitor);
			final var owner = cards.get(entry.getKey().owner());
			final var target = entry.getValue();
			final double busY = owner.y() + owner.height() + 8;
			resourceRoutes.put(entry.getKey(), List.of(new Point(owner.center().x(), owner.y() + owner.height()),
					new Point(owner.center().x(), busY), new Point(target.x() - 8, busY),
					new Point(target.x() - 8, target.center().y()), new Point(target.x(), target.center().y())));
		}
		double width = 0, height = 0;
		for (final var card : cards.values()) {
			width = Math.max(width, card.x() + card.width());
			height = Math.max(height, card.y() + card.height());
		}
		for (final var card : resourceCards.values()) {
			width = Math.max(width, card.x() + card.width());
			height = Math.max(height, card.y() + card.height());
		}
		for (final var points : routes.values()) {
			for (final var p : points) {
				if (!Double.isFinite(p.x()) || !Double.isFinite(p.y())) throw new IllegalStateException("Invalid edge layout");
				width = Math.max(width, p.x());
				height = Math.max(height, p.y());
			}
		}
		for (final var card : cards.values()) {
			if (!Double.isFinite(card.x()) || !Double.isFinite(card.y())) throw new IllegalStateException("Invalid node layout");
		}
		return new Geometry(snapshot, cards, routes, resourceCards, resourceRoutes, width + 36, height + 36);
	}

	private static Group group(final Size model, final List<Resource> resources, final Map<Resource, Size> sizes) {
		if (resources.isEmpty()) return new Group(model, Map.of());
		final int columns = resources.size() > 4 ? 2 : 1;
		final double[] widths = new double[columns];
		double rowHeight = 0;
		for (int i = 0; i < resources.size(); i++) {
			final var size = sizes.get(resources.get(i));
			widths[i % columns] = Math.max(widths[i % columns], size.width());
			rowHeight = Math.max(rowHeight, size.height());
		}
		final double width = Math.max(model.width(), 24 + widths[0] + (columns == 2 ? widths[1] + 20 : 0));
		final var cards = new LinkedHashMap<Resource, Bounds>();
		for (int i = 0; i < resources.size(); i++) {
			final var resource = resources.get(i);
			final var size = sizes.get(resource);
			cards.put(resource, new Bounds(24 + (i % columns == 0 ? 0 : widths[0] + 20),
					model.height() + 20 + i / columns * (rowHeight + 8), size.width(), rowHeight));
		}
		final int rows = (resources.size() + columns - 1) / columns;
		return new Group(new Size(width, model.height() + 20 + rows * (rowHeight + 8) - 8), cards);
	}

	private static void checkCanceled(final IProgressMonitor monitor) {
		if (monitor.isCanceled()) throw new OperationCanceledException();
	}

	private static double distance(final Point a, final Point b) {
		return Math.hypot(a.x() - b.x(), a.y() - b.y());
	}

	private static List<Point> routeThroughColumns(final List<Point> articulations, final Bounds source,
			final Bounds target, final Map<Double, Column> columns) {
		final var result = new ArrayList<Point>();
		for (int i = 1; i < articulations.size(); i++) {
			final var from = articulations.get(i - 1);
			final var to = articulations.get(i);
			final boolean sameColumn = from.x() == to.x();
			final boolean forward = from.x() <= to.x();
			final var fromColumn = columns.getOrDefault(from.x(), new Column(from.x(), from.x()));
			final var toColumn = columns.getOrDefault(to.x(), new Column(to.x(), to.x()));
			final double channel = sameColumn ? fromColumn.right() + 35
					: forward ? (fromColumn.right() + toColumn.left()) / 2
					: (fromColumn.left() + toColumn.right()) / 2;
			final var start = i == 1 ? new Point(forward ? source.x() + source.width() : source.x(), from.y()) : from;
			final var end = i == articulations.size() - 1
					? new Point(sameColumn || !forward ? target.x() + target.width() : target.x(), to.y()) : to;
			addPoint(result, start);
			addPoint(result, new Point(channel, from.y()));
			addPoint(result, new Point(channel, to.y()));
			addPoint(result, end);
		}
		return result;
	}

	private static List<Point> routeThroughRows(final List<Point> articulations, final Bounds source,
			final Bounds target, final Map<Double, Row> rows) {
		final var result = new ArrayList<Point>();
		for (int i = 1; i < articulations.size(); i++) {
			final var from = articulations.get(i - 1);
			final var to = articulations.get(i);
			final boolean sameRow = from.y() == to.y();
			final boolean forward = from.y() <= to.y();
			final var fromRow = rows.getOrDefault(from.y(), new Row(from.y(), from.y()));
			final var toRow = rows.getOrDefault(to.y(), new Row(to.y(), to.y()));
			final double channel = sameRow ? fromRow.bottom() + 28
					: forward ? (fromRow.bottom() + toRow.top()) / 2
					: (fromRow.top() + toRow.bottom()) / 2;
			final var start = i == 1 ? new Point(from.x(), forward ? source.y() + source.height() : source.y()) : from;
			final var end = i == articulations.size() - 1
					? new Point(to.x(), sameRow || !forward ? target.y() + target.height() : target.y()) : to;
			addPoint(result, start);
			addPoint(result, new Point(from.x(), channel));
			addPoint(result, new Point(to.x(), channel));
			addPoint(result, end);
		}
		return result;
	}

	private static void addPoint(final List<Point> points, final Point point) {
		if (points.isEmpty() || !points.getLast().equals(point)) points.add(point);
	}
}
