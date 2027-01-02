/*******************************************************************************************************
 *
 * AbstractLayer.java, in gama.core, is part of the source code of the GAMA modeling and simulation platform
 * (v.2025-03).
 *
 * (c) 2007-2026 UMI 209 UMMISCO IRD/SU & Partners (IRIT, MIAT, ESPACE-DEV, CTU)
 *
 * Visit https://github.com/gama-platform/gama for license information and contacts.
 *
 ********************************************************************************************************/
package gama.core.outputs.layers;

import gama.api.exceptions.GamaRuntimeException;
import gama.api.kernel.agent.IAgent;
import gama.api.runtime.scope.IScope;
import gama.api.types.list.GamaListFactory;
import gama.api.types.list.IList;
import gama.api.ui.displays.IGraphics;
import gama.api.ui.displays.IGraphicsScope;
import gama.api.ui.displays.PreparationDiagnostics;
import gama.api.ui.layers.ILayer;
import gama.api.ui.layers.ILayerData;
import gama.api.ui.layers.ILayerStatement;
import gama.api.ui.layers.LayerCoordinates;
import gama.dev.DEBUG;

/**
 * Written by drogoul Modified on 9 nov. 2009
 *
 * @todo Description
 *
 */
public abstract class AbstractLayer implements ILayer {

	static {
		DEBUG.OFF();
	}

	/** The definition. */
	protected ILayerStatement definition;

	/** The name. */
	private String name;

	/** The has been drawn once. */
	volatile boolean hasBeenDrawnOnce;

	/** The counter. */
	volatile int counter;

	/** The data. */
	private final ILayerData data;

	/**
	 * Instantiates a new abstract layer.
	 *
	 * @param layer
	 *            the layer
	 */
	public AbstractLayer(final ILayerStatement layer) {
		definition = layer;
		if (definition != null) { setName(definition.getName()); }
		data = createData();
	}

	@Override
	public ILayerStatement getDefinition() { return definition; }

	@Override
	public ILayerData getData() { return data; }

	@Override
	public boolean isProvidingWorldCoordinates() {
		return data.getContentCoordinates() != LayerCoordinates.SCREEN;
	}

	/**
	 * Creates the data.
	 *
	 * @return the i layer data
	 */
	protected ILayerData createData() {
		return new LayerData(definition);
	}

	@Override
	public void forceRedrawingOnce() {
		hasBeenDrawnOnce = false;
	}

	/**
	 * Sets the has been drawn once.
	 */
	public void setHasBeenDrawnOnce() {
		hasBeenDrawnOnce = true;
	}

	/**
	 * Draw.
	 *
	 * @param scope
	 *            the scope
	 * @param g
	 *            the g
	 * @throws GamaRuntimeException
	 *             the gama runtime exception
	 */
	@Override
	public void draw(final IGraphicsScope scope, final IGraphics g) throws GamaRuntimeException {

		// if (g.isNotReadyToUpdate()) {
		// DEBUG.OUT("Does not draw" + this.getName() + " because the renderer is not ready to update");
		// return;
		// }
		final PreparationDiagnostics diagnostics = g.getPreparationDiagnostics();
		final long dataStart = diagnostics == null ? 0 : diagnostics.startTimer();
		// Backends that retain GPU buffers for hidden static layers skip rebuilding an already-drawn static layer on
		// re-show, unless its layer data structurally changed or it has never been drawn once.
		if (data.compute(scope, g) && (!g.retainsHiddenStaticLayers() || !hasBeenDrawnOnce || data.hasStructurallyChanged())) {
			forceRedrawingOnce();
		}
		if (diagnostics != null) { diagnostics.layerDataFinished(dataStart); }
		if (!data.isVisible() || !g.is2D() && !data.isDynamic() && hasBeenDrawnOnce) // DEBUG.OUT("Does not draw" +
																						// this.getName() + "
			// because it is static and it has been drawn already "
			// + counter + " times : " + hasBeenDrawnOnce);
			return;
		g.setAlpha(1 - data.getTransparency(scope));
		g.beginDrawingLayer(this);
		final long layerStart = diagnostics == null ? 0 : diagnostics.startTimer();
		try {
			privateDraw(scope, g);
		} finally {
			g.endDrawingLayer(this);
			if (diagnostics != null) { diagnostics.layerFinished(getName(), layerStart); }
		}
		// Necessary to handle Issue #3392
		if (!hasBeenDrawnOnce) {
			hasBeenDrawnOnce = true;
			// counter++;
			// hasBeenDrawnOnce = scope.getExperiment().getSpecies().isAutorun() ? counter > 10 : counter == 1;
		}
	}

	/**
	 * A layer should not be drawn if it has been drawn once and either (1) it is considered as static (and we are in
	 * OpenGL), or (2) the graphics environment is not ready to update (we skip one frame)
	 *
	 * @param g
	 *            the IGraphics instance on which we draw
	 * @return false if ok to draw, true otherwise
	 */
	protected boolean shouldDraw(final IGraphics g) {
		if (!getData().isVisible() || g.isNotReadyToUpdate()) return false;
		if (getData().isDynamic() || hasBeenDrawnOnce) return true;
		return false;
	}

	/**
	 * Private draw.
	 *
	 * @param scope
	 *            the scope
	 * @param g
	 *            the g
	 * @throws GamaRuntimeException
	 *             the gama runtime exception
	 */
	protected abstract void privateDraw(IGraphicsScope scope, final IGraphics g) throws GamaRuntimeException;

	@Override
	public final String getName() { return name; }

	@Override
	public final void setName(final String name) { this.name = name; }

	@Override
	public IList<? extends IAgent> getAgentsForMenu(final IScope scope) {
		return GamaListFactory.getEmptyList(); // by default
	}

	/**
	 * Returns {@code true} when interactive 4-corner resize anchors should be rendered on this screen layer (hovered or
	 * actively dragged/resized, and not {@code fixed: true}).
	 */
	public boolean shouldDrawCornerAnchors() {
		return false;
	}

	/**
	 * Returns the highlighted corner index ({@code 0}=TL, {@code 1}=TR, {@code 2}=BR, {@code 3}=BL) when hovering or
	 * actively resizing a corner, or {@code -1} otherwise.
	 */
	public int getHighlightedCorner() {
		return ScreenLayerDragController.CORNER_NONE;
	}

}
