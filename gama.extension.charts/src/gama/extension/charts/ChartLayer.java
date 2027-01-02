/*******************************************************************************************************
 *
 * ChartLayer.java, in gama.extension.charts, is part of the source code of the GAMA modeling and simulation platform (v.2025-03).
 *
 * (c) 2007-2026 UMI 209 UMMISCO IRD/SU & Partners (IRIT, MIAT, ESPACE-DEV, CTU)
 *
 * Visit https://github.com/gama-platform/gama for license information and contacts.
 *
 ********************************************************************************************************/
package gama.extension.charts;

import java.awt.geom.Rectangle2D;

import gama.api.types.geometry.IShape;
import gama.api.ui.displays.IChart;
import gama.api.ui.displays.IDisplaySurface;
import gama.api.ui.displays.IGraphics;
import gama.api.ui.displays.IGraphicsScope;
import gama.api.ui.layers.IDisplayControlLayer;
import gama.api.ui.layers.ILayer;
import gama.api.ui.layers.ILayerStatement;
import gama.core.outputs.layers.AbstractLayer;
import gama.core.outputs.layers.ScreenLayerDragController;

/**
 * Written by drogoul Modified on 1 avr. 2010
 *
 * @todo Description
 *
 */
public class ChartLayer extends AbstractLayer implements ILayer.Chart, IDisplayControlLayer {

	private static final int MAX_RASTER_DIMENSION = 4096;
	private static final int MAX_RASTER_PIXELS = 8 * 1024 * 1024;

	private final ScreenLayerDragController panelDrag = new ScreenLayerDragController(this);

	/**
	 * Instantiates a new chart layer.
	 *
	 * @param model
	 *            the model
	 */
	public ChartLayer(final ILayerStatement model) {
		super(model);
	}

	@Override
	public Rectangle2D focusOn(final IShape geometry, final IDisplaySurface s) {
		return null;
	}

	/**
	 * Gets the chart.
	 *
	 * @return the chart
	 */
	@Override
	public IChart getChart() { return ((ChartLayerStatement) definition).getOutput(); }

	@Override
	public String getType() { return "Chart layer"; }

	@Override
	public void privateDraw(final IGraphicsScope scope, final IGraphics dg) {
		panelDrag.attachSurface(dg.getSurface());
		IChart chart = getChart();
		final int x = (int) Math.abs((double) dg.getLayerWidth());
		final int y = (int) Math.abs((double) dg.getLayerHeight());
		if (x == 0 || y == 0) return;
		double scale = dg.getDevicePixelRatio() * ((ChartLayerStatement) definition).getQuality();
		// Bound both raster size and the memory used by the two buffers without changing layout.
		scale = Math.min(scale, (double) MAX_RASTER_DIMENSION / Math.max(x, y));
		scale = Math.min(scale, Math.sqrt(MAX_RASTER_PIXELS / ((double) x * y)));
		final int rasterWidth = Math.max(1, (int) Math.floor(x * scale));
		final int rasterHeight = Math.max(1, (int) Math.floor(y * scale));
		dg.drawChart(chart, rasterWidth, rasterHeight, dg.getSurface().getData().isAntialias());
	}

	@Override
	public boolean stayProportional() {
		return false;
	}

	@Override
	public boolean isProvidingWorldCoordinates() { return false; }

	@Override
	public void getModelCoordinatesInfo(final int xOnScreen, final int yOnScreen, final IDisplaySurface g,
			final StringBuilder sb) {
		getChart().getModelCoordinatesInfo(xOnScreen, yOnScreen, g, getData().getPositionInPixels(), sb);
	}

	@Override
	public boolean shouldDrawCornerAnchors() {
		return panelDrag.isAnchorsVisible();
	}

	@Override
	public int getHighlightedCorner() {
		return panelDrag.getHighlightedCorner();
	}

	@Override
	public boolean containsControl(final int x, final int y) {
		return panelDrag.containsDraggableFrame(x, y);
	}

	@Override
	public boolean isControlCaptured() {
		return panelDrag.isDragging();
	}

	@Override
	public boolean controlMouseDown(final int x, final int y, final int button) {
		return panelDrag.mouseDown(x, y, button);
	}

	@Override
	public boolean controlMouseMove(final int x, final int y) {
		return panelDrag.mouseMove(x, y);
	}

	@Override
	public boolean controlMouseUp(final int x, final int y, final int button) {
		return panelDrag.mouseUp(x, y, button);
	}

	@Override
	public void cancelControlInteraction() {
		panelDrag.cancel();
	}

	@Override
	public void disableOn(final IDisplaySurface surface) {
		panelDrag.dispose();
		super.disableOn(surface);
	}

	@Override
	public void dispose() {
		panelDrag.dispose();
		super.dispose();
	}

}
