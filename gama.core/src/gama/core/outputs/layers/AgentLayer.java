/*******************************************************************************************************
 *
 * AgentLayer.java, in gama.core, is part of the source code of the GAMA modeling and simulation platform (v.2025-03).
 *
 * (c) 2007-2026 UMI 209 UMMISCO IRD/SU & Partners (IRIT, MIAT, ESPACE-DEV, CTU)
 *
 * Visit https://github.com/gama-platform/gama for license information and contacts.
 *
 ********************************************************************************************************/
package gama.core.outputs.layers;

import java.awt.geom.Rectangle2D;
import java.util.HashMap;
import java.util.Map;
import java.util.Set;

import gama.annotations.constants.IKeyword;
import gama.api.exceptions.GamaRuntimeException;
import gama.api.gaml.types.Types;
import gama.api.kernel.agent.IAgent;
import gama.api.kernel.species.ISpecies;
import gama.api.runtime.IExecutable;
import gama.api.runtime.scope.IExecutionResult;
import gama.api.runtime.scope.IScope;
import gama.api.types.color.GamaColorFactory;
import gama.api.types.color.IColor;
import gama.api.types.geometry.GamaShapeFactory;
import gama.api.types.geometry.IPoint;
import gama.api.types.geometry.IShape;
import gama.api.types.list.GamaListFactory;
import gama.api.types.list.IList;
import gama.api.types.map.GamaMapFactory;
import gama.api.types.map.IMap;
import gama.api.types.misc.IContainer;
import gama.api.ui.displays.IDisplaySurface;
import gama.api.ui.displays.IGraphics;
import gama.api.ui.displays.IGraphicsScope;
import gama.api.ui.displays.PreparationDiagnostics;
import gama.api.ui.layers.IDrawingAttributes;
import gama.api.ui.layers.ILayerStatement;
import gama.api.utils.collections.Collector;
import gama.api.utils.prefs.GamaPreferences;
import gama.gaml.statements.draw.ShapeDrawingAttributes;
import one.util.streamex.StreamEx;

/**
 * Written by drogoul Modified on 23 août 2008
 *
 * @todo Description
 *
 */
public class AgentLayer extends AbstractLayer {

	/** The Constant SHAPES. */
	static final Map<String, Integer> SHAPES = new HashMap<>() {

		{
			put("circle", 1);
			put("square", 2);
			put("triangle", 3);
			put("sphere", 4);
			put("cube", 5);
			put("point", 6);
		}
	};

	/** The border color. */
	public static final IColor borderColor = GamaColorFactory.BLACK;

	/** The default aspect. */
	public static final IExecutable DEFAULT_ASPECT = sc -> {
		if (!sc.isGraphics()) return null;
		IGraphicsScope scope = (IGraphicsScope) sc;
		final IAgent agent = scope.getAgent();
		if (agent != null && !agent.dead()) {
			final IGraphics g = scope.getGraphics();
			if (g == null) return null;
			try {
				if (agent == scope.getGui().getHighlightedAgent()) { g.beginHighlight(); }
				final boolean hasColor = agent.getSpecies().hasVar(IKeyword.COLOR);
				IColor color;
				if (hasColor) {
					final Object value = agent.getDirectVarValue(scope, IKeyword.COLOR);
					color = GamaColorFactory.castToColor(scope, value);
				} else {
					color = GamaColorFactory.get(GamaPreferences.Displays.CORE_COLOR.getValue().getRGB());
				}
				final String defaultShape = GamaPreferences.Displays.CORE_SHAPE.getValue();
				final Integer index = SHAPES.get(defaultShape);
				if (index != null && g.supportsPrimitiveDrawing()) {
					final IShape.Type type = switch (index) {
						case 1 -> IShape.Type.CIRCLE;
						case 2 -> IShape.Type.SQUARE;
						case 4 -> IShape.Type.SPHERE;
						case 5 -> IShape.Type.CUBE;
						default -> null;
					};
					final double size = GamaPreferences.Displays.CORE_SIZE.getValue();
					if (type != null && Double.isFinite(size) && size > 0) {
						final Double depth = type == IShape.Type.SPHERE || type == IShape.Type.CUBE ? size : null;
						final IDrawingAttributes attributes = new ShapeDrawingAttributes(null, depth, null, null,
								color == null, color, borderColor, null, agent, type, null, null);
						return g.drawPrimitive(type, size, agent.getLocation(), attributes);
					}
				}
				final IShape ag;

				if (index != null) {
					final double defaultSize = GamaPreferences.Displays.CORE_SIZE.getValue();
					final IPoint point = agent.getLocation();

					ag = switch (index) {
						case 1 -> GamaShapeFactory.buildCircle(defaultSize, point);
						case 2 -> GamaShapeFactory.buildSquare(defaultSize, point);
						case 3 -> GamaShapeFactory.buildTriangle(defaultSize, point);
						case 4 -> GamaShapeFactory.buildSphere(defaultSize, point);
						case 5 -> GamaShapeFactory.buildCube(defaultSize, point);
						case 6 -> GamaShapeFactory.buildPoint(point);
						default -> agent.getGeometry();
					};
				} else {
					ag = agent.getGeometry();
				}

				final IShape ag2 = index != null || g.is2D() ? ag : ag.copy(scope);
				final IDrawingAttributes attributes = new ShapeDrawingAttributes(ag2, agent, color, borderColor);
				return g.drawShape(ag2.getInnerGeometry(), attributes);
			} catch (final GamaRuntimeException e) {
				// cf. Issue 1052: exceptions are not thrown, just displayed
				e.printStackTrace();
			} finally {
				g.endHighlight();
			}
		}
		return null;
	};

	/**
	 * Instantiates a new agent layer.
	 *
	 * @param layer
	 *            the layer
	 */
	public AgentLayer(final ILayerStatement layer) {
		super(layer);
	}

	/** The shapes. */
	protected final IMap<IAgent, Rectangle2D> shapes = GamaMapFactory.createUnordered();

	/** The Constant DUMMY_RECT. */
	protected static final Rectangle2D DUMMY_RECT = new Rectangle2D.Double();

	@Override
	public void privateDraw(final IGraphicsScope scope, final IGraphics g) throws GamaRuntimeException {
		if (scope == null || scope.interrupted()) return;
		final boolean trackShapes = g.is2D();
		if (trackShapes) { shapes.clear(); }
		final AgentLayerStatement def = (AgentLayerStatement) definition;
		final Object o = def.getAgentsExpr().value(scope);
		final IContainer<?, ? extends IAgent> agents =
				o instanceof ISpecies is ? is : o instanceof IList il ? il : null;
		if (agents == null) return;
		final String aspectName = def.getAspectName();
		final IExecutable defAspect = def.getAspect();
		final IAgent highlighted = scope.getGui().getHighlightedAgent();
		final PreparationDiagnostics diagnostics = g.getPreparationDiagnostics();
		for (final IAgent a : agents.iterable(scope)) {
			if (a == null) { continue; }
			IExecutable aspect;
			if (a == highlighted) {
				aspect = a.getSpecies().getAspect("highlighted");
			} else {
				aspect = defAspect;
				if (aspect == null) { aspect = a.getSpecies().getAspect(aspectName); }
			}
			if (aspect == null) { aspect = DEFAULT_ASPECT; }
			final long start = diagnostics == null ? 0 : diagnostics.startTimer();
			final IExecutionResult result = scope.execute(aspect, a, null);
			if (diagnostics != null) { diagnostics.aspectFinished(start); }
			if (trackShapes && result.getValue() instanceof Rectangle2D r2d) { shapes.put(a, r2d); }
		}
	}

	@Override
	public IList<? extends IAgent> getAgentsForMenu(final IScope scope) {
		if (!shapes.isEmpty()) return GamaListFactory.wrap(Types.AGENT, shapes.keySet());
		final AgentLayerStatement def = (AgentLayerStatement) definition;
		final Object o = def.getAgentsExpr().value(scope);
		if (o instanceof IContainer<?, ?> c) return (IList<? extends IAgent>) c.listValue(scope, Types.AGENT, false);
		return GamaListFactory.create(Types.AGENT);
	}

	// public Collection<IAgent> getAgentsToDisplay() {
	// return ((AgentLayerStatement) definition).getAgentsToDisplay();
	// }

	@Override
	public Set<IAgent> collectAgentsAt(final int x, final int y, final IDisplaySurface g) {
		try (final Collector.AsOrderedSet<IAgent> selectedAgents = Collector.getOrderedSet()) {
			final Rectangle2D selection = new Rectangle2D.Double();
			selection.setFrameFromCenter(x, y, x + IDisplaySurface.SELECTION_SIZE / 2,
					y + IDisplaySurface.SELECTION_SIZE / 2);
			shapes.forEachPair((a, b) -> {
				if (b.intersects(selection)) { selectedAgents.add(a); }
				return true;
			});

			return selectedAgents.items();
		}
	}

	@Override
	public Rectangle2D focusOn(final IShape geometry, final IDisplaySurface s) {
		if (geometry instanceof IAgent) {
			final Rectangle2D r = shapes.get(geometry);
			if (r != null) return r;
		}
		return super.focusOn(geometry, s);
	}

	@Override
	public String getType() { return "Agents layer"; }

}
