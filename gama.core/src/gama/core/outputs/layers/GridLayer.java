/*******************************************************************************************************
 *
 * GridLayer.java, in gama.core, is part of the source code of the GAMA modeling and simulation platform (v.2025-03).
 *
 * (c) 2007-2026 UMI 209 UMMISCO IRD/SU & Partners (IRIT, MIAT, ESPACE-DEV, CTU)
 *
 * Visit https://github.com/gama-platform/gama for license information and contacts.
 *
 ********************************************************************************************************/
package gama.core.outputs.layers;

import java.awt.geom.Rectangle2D;
import java.awt.image.BufferedImage;
import java.util.Arrays;
import java.util.Collections;
import java.util.Set;

import gama.api.kernel.agent.IAgent;
import gama.api.runtime.scope.IScope;
import gama.api.types.color.IColor;
import gama.api.types.geometry.IShape;
import gama.api.types.list.IList;
import gama.api.types.matrix.GamaMatrixFactory;
import gama.api.types.matrix.IField;
import gama.api.ui.displays.IDisplaySurface;
import gama.api.ui.displays.IGraphics;
import gama.api.ui.displays.IGraphicsScope;
import gama.api.ui.displays.PixelDrawing;
import gama.api.ui.layers.ILayerStatement;
import gama.api.utils.collections.Collector;
import gama.api.utils.interfaces.IImageProvider;
import gama.dev.DEBUG;
import gama.gaml.statements.draw.MeshDrawingAttributes;

/**
 * The Class GridLayer.
 */
public class GridLayer extends AbstractLayer {

	static {
		DEBUG.OFF();
	}

	/** Last immutable OpenGL pixel snapshot, reused across frames when the grid's ARGB pixels did not change. */
	private PixelDrawing lastPixels;

	/**
	 * Instantiates a new grid layer.
	 *
	 * @param layer
	 *            the layer
	 */
	public GridLayer(final ILayerStatement layer) {
		super(layer);
	}

	@Override
	public GridLayerData createData() {
		return new GridLayerData(definition);
	}

	@Override
	public GridLayerData getData() { return (GridLayerData) super.getData(); }

	@Override
	public Rectangle2D focusOn(final IShape geometry, final IDisplaySurface s) {
		final IAgent a = geometry.getAgent();
		if (a == null || a.getSpecies() != getData().getGrid().getCellSpecies()) return null;
		return super.focusOn(a, s);
	}

	@Override
	public void reloadOn(final IDisplaySurface surface) {
		super.reloadOn(surface);
		lastPixels = null;
		getData().reset();
	}

	@Override
	public void dispose() {
		lastPixels = null;
		super.dispose();
	}

	@Override
	public void privateDraw(final IGraphicsScope scope, final IGraphics dg) {
		IColor lineColor = null;
		final GridLayerData data = getData();
		if (data.drawLines()) { lineColor = data.getLineColor(); }
		final double[] gridValueMatrix = data.getElevationMatrix(scope);
		final IImageProvider textureFile = data.textureFile();
		final MeshDrawingAttributes attributes = new MeshDrawingAttributes(getName(), gridValueMatrix == null);
		attributes.setGrayscaled(data.isGrayScaled());
		attributes.setEmpty(data.isWireframe());
		final boolean drawGridImage = data.shouldComputeImage() && (gridValueMatrix == null || textureFile == null);
		if (dg.is2D()) {
			// Synchronous Java2D path: copy grid pixels straight into the layer's reusable BufferedImage,
			// avoiding per-frame PixelDrawing snapshot arrays and secondary BufferedImage allocations.
			final BufferedImage image = drawGridImage ? data.updateImageFromGridDisplayData() : null;
			if (textureFile != null) {
				attributes.setTextures(Collections.singletonList(textureFile));
			} else if (image != null) {
				attributes.setTextures(Collections.singletonList(image));
			}
			attributes.setTriangulated(data.isTriangulated());
			attributes.setWithText(data.isShowText());
			attributes.setBorder(lineColor);
			attributes.setXYDimension(data.getDimensions());
			attributes.setSmooth(data.isSmooth() ? 1 : 0);

			if (gridValueMatrix == null) {
				if (image != null) { dg.drawImage(image, attributes); }
			} else {
				dg.drawField(GamaMatrixFactory.createField(scope, (int) data.getDimensions().getX(),
						(int) data.getDimensions().getY(), gridValueMatrix, IField.NO_NO_DATA), attributes);
			}
			return;
		}
		PixelDrawing pixels = null;
		if (drawGridImage) {
			final int w = (int) data.getDimensions().getX();
			final int h = (int) data.getDimensions().getY();
			final int[] displayData = data.getGrid().getDisplayData();
			final PixelDrawing prev = lastPixels;
			if (prev != null && prev.getCols(null) == w && prev.getRows(null) == h
					&& Arrays.equals(prev.getPixels(), displayData)) {
				pixels = prev;
			} else {
				pixels = new PixelDrawing(w, h, displayData);
				lastPixels = pixels;
			}
		}
		if (textureFile != null) {
			attributes.setTextures(Collections.singletonList(textureFile));
		} else if (pixels != null) {
			attributes.setTextures(Collections.singletonList(pixels));
		}
		attributes.setTriangulated(data.isTriangulated());
		attributes.setWithText(data.isShowText());
		attributes.setBorder(lineColor);
		attributes.setXYDimension(data.getDimensions());
		attributes.setSmooth(data.isSmooth() ? 1 : 0);

		if (gridValueMatrix == null) {
			if (pixels != null) { dg.drawPixels(pixels, attributes); }
		} else {
			dg.drawField(GamaMatrixFactory.createField(scope, (int) data.getDimensions().getX(),
					(int) data.getDimensions().getY(), gridValueMatrix, IField.NO_NO_DATA), attributes);
		}
	}

	@Override
	public Set<IAgent> collectAgentsAt(final int x, final int y, final IDisplaySurface g) {
		Collector.AsOrderedSet<IAgent> result = Collector.getOrderedSet();
		result.add(getData().getGrid().getAgentAt(getModelCoordinatesFrom(x, y, g)));
		return result.items();
	}

	@Override
	public String getType() { return "Grid layer"; }

	@Override
	public IList<IAgent> getAgentsForMenu(final IScope scope) {
		return getData().getGrid().getAgents();
	}

}
