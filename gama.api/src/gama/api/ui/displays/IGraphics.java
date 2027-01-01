/*******************************************************************************************************
 *
 * IGraphics.java, in gama.api, is part of the source code of the GAMA modeling and simulation platform (v.2025-03).
 *
 * (c) 2007-2026 UMI 209 UMMISCO IRD/SU & Partners (IRIT, MIAT, ESPACE-DEV, CTU)
 *
 * Visit https://github.com/gama-platform/gama for license information and contacts.
 *
 ********************************************************************************************************/
package gama.api.ui.displays;

import java.awt.RenderingHints;
import java.awt.geom.Rectangle2D;
import java.awt.image.BufferedImage;

import org.locationtech.jts.geom.Geometry;

import gama.api.types.color.IColor;
import gama.api.gaml.statements.IStatement;
import gama.api.types.geometry.IPoint;
import gama.api.types.geometry.IShape;
import gama.api.types.matrix.IField;
import gama.api.ui.layers.IDrawingAttributes;
import gama.api.ui.layers.ILayer;
import gama.api.ui.layers.LayerCoordinates;
import gama.api.utils.geometry.IEnvelope;
import gama.api.utils.random.IRandom;

/**
 * Written by drogoul Modified on 22 janv. 2011
 *
 * @todo Description
 *
 */
public interface IGraphics {

	/** The coordinate context currently used to evaluate expressions. */
	LayerCoordinates getCoordinateSystem();

	/** Overrides the coordinate context and returns the previous override; null uses the current layer's context. */
	LayerCoordinates setCoordinateSystem(LayerCoordinates coordinates);

	/** The reference width for relative positions inside the current layer. */
	default double getContentWidth() { return getLayerWidth(); }

	/** The reference height for relative positions inside the current layer. */
	default double getContentHeight() { return getLayerHeight(); }

	/**
	 * Gets the random number generator specific to this graphics. See Issue #3250.
	 *
	 * @return the random
	 */
	IRandom getRandom();

	/**
	 * The Interface ThreeD.
	 */
	public interface ThreeD extends IGraphics {

		/**
		 * Checks if is 2d.
		 *
		 * @return true, if is 2d
		 */
		@Override
		default boolean is2D() {
			return false;
		}

		/**
		 * Gets the camera pos.
		 *
		 * @return the camera pos
		 */
		IPoint getCameraPos();

		/**
		 * Gets the camera target.
		 *
		 * @return the camera target
		 */
		IPoint getCameraTarget();

		/**
		 * Gets the camera orientation.
		 *
		 * @return the camera orientation
		 */
		IPoint getCameraOrientation();
		
		/**
		 * Gets the camera up axis.
		 *
		 * @return the camera orientation
		 */
		IPoint getCameraUp();
		
		/**
		 * Gets the camera right axis.
		 *
		 * @return the camera orientation
		 */
		IPoint getCameraRight();
	}

	/** The quality rendering. */
	RenderingHints QUALITY_RENDERING = new RenderingHints(null);

	/** The speed rendering. */
	RenderingHints SPEED_RENDERING = new RenderingHints(null);

	/** The medium rendering. */
	RenderingHints MEDIUM_RENDERING = new RenderingHints(null);

	/**
	 * Sets the display surface.
	 *
	 * @param surface
	 *            the new display surface
	 */
	void setDisplaySurface(final IDisplaySurface surface);

	/**
	 * Gets the display width.
	 *
	 * @return the display width
	 */
	int getDisplayWidth();

	/**
	 * Gets the display height.
	 *
	 * @return the display height
	 */
	int getDisplayHeight();

	/**
	 * Draw file.
	 *
	 * @param file
	 *            the file
	 * @param attributes
	 *            the attributes
	 * @return the rectangle 2 D
	 */
	Rectangle2D drawAsset(IAsset asset, IDrawingAttributes attributes);

	/**
	 * Draw field.
	 *
	 * @param values
	 *            the values
	 * @param attributes
	 *            the attributes
	 * @return the rectangle 2 D
	 */
	Rectangle2D drawField(final IField values, final IDrawingAttributes attributes);

	/**
	 * Draw image.
	 *
	 * @param img
	 *            the img
	 * @param attributes
	 *            the attributes
	 * @return the rectangle 2 D
	 */
	Rectangle2D drawImage(final BufferedImage img, final IDrawingAttributes attributes);

	/**
	 * Draw chart.
	 *
	 * @param chart
	 *            the chart
	 * @return the rectangle 2 D
	 */
	Rectangle2D drawChart(BufferedImage chart);

	/**
	 * Returns the native vector {@link IChartPainter} for this graphics backend, or {@code null} if charts should use
	 * direct {@link java.awt.Graphics2D} drawing or {@link BufferedImage} rasterization.
	 */
	default IChartPainter getChartPainter() { return null; }

	/**
	 * Draw chart content using the display's native rendering target when supported.
	 * Implementations that require a raster retain the requested raster dimensions.
	 */
	default Rectangle2D drawChart(final IChart chart, final int rasterWidth, final int rasterHeight,
			final boolean antiAlias) {
		final int width = Math.max(1, Math.abs(getLayerWidth()));
		final int height = Math.max(1, Math.abs(getLayerHeight()));
		final BufferedImage image = chart.getImage(width, height, rasterWidth, rasterHeight, antiAlias);
		return image == null ? null : drawChart(image);
	}

	/** Physical device pixels per logical display pixel for the current drawing target. */
	default double getDevicePixelRatio() { return 1d; }

	/**
	 * Draw string.
	 *
	 * @param string
	 *            the string
	 * @param attributes
	 *            the attributes
	 * @return the rectangle 2 D
	 */
	Rectangle2D drawString(final String string, final IDrawingAttributes attributes);

	/**
	 * Draw shape.
	 *
	 * @param shape
	 *            the shape
	 * @param attributes
	 *            the attributes
	 * @return the rectangle 2 D
	 */
	Rectangle2D drawShape(final Geometry shape, final IDrawingAttributes attributes);

	/** Opt-in boundary for evaluated commands; implementations perform realization on their drawing thread. */
	default boolean supportsGeometryCommands() { return false; }

	default Rectangle2D drawGeometry(final GeometryDrawing command, final IDrawingAttributes attributes) {
		return drawShape(command.realize(), attributes);
	}

	default Rectangle2D drawPixels(final PixelDrawing command, final IDrawingAttributes attributes) {
		return drawImage(command.getImage(null, true), attributes);
	}

	default DrawingData getDrawingData(final IStatement.Draw statement) { return new DrawingData(statement); }

	default boolean supportsPrimitiveDrawing() { return false; }

	/** Draw an immutable unit primitive scaled and positioned without materializing a model geometry. */
	default Rectangle2D drawPrimitive(final IShape.Type type, final double scale, final IPoint center,
			final IDrawingAttributes attributes) {
		throw new UnsupportedOperationException("Primitive drawing is not supported by this graphics");
	}

	/**
	 * Draw an axis-aligned rectangular primitive ({@code BOX}, {@code SQUARE}, {@code CUBE}, or rectangular
	 * {@code POLYGON}) without materializing a per-shape JTS geometry. Returns {@code null} when not supported by this
	 * graphics implementation, allowing callers to fall back cleanly.
	 */
	default Rectangle2D drawRectanglePrimitive(final double width, final double height, final IPoint center,
			final IDrawingAttributes attributes) {
		return null;
	}

	/**
	 * Draw a 2-point line segment primitive without materializing a JTS {@link org.locationtech.jts.geom.LineString}.
	 * Returns {@code null} when not supported by this graphics implementation.
	 */
	default Rectangle2D drawLinePrimitive(final double x0, final double y0, final double z0, final double x1,
			final double y1, final double z1, final IDrawingAttributes attributes) {
		return null;
	}

	/** Storage owned by the scene being prepared, never by a scene still being rendered. */
	default double[] getFieldBuffer(final Object owner, final int length) { return new double[length]; }

	default PreparationDiagnostics getPreparationDiagnostics() { return null; }

	/**
	 * Sets the alpha.
	 *
	 * @param alpha
	 *            the new alpha
	 */
	void setAlpha(double alpha);

	/**
	 * Fill background.
	 *
	 * @param bgColor
	 *            the bg color
	 */
	void fillBackground(IColor bgColor);

	/**
	 * Begin drawing layers.
	 *
	 * @return true, if successful
	 */
	boolean beginDrawingLayers();

	/**
	 * Begin drawing layer.
	 *
	 * @param layer
	 *            the layer
	 */
	void beginDrawingLayer(ILayer layer);

	/**
	 * Begin overlay.
	 *
	 * @param layer
	 *            the layer
	 */
	void beginOverlay(ILayer layer);

	/**
	 * End overlay.
	 */
	void endOverlay();

	/**
	 * Gets the y ratio between pixels and model units.
	 *
	 * @return the y ratio between pixels and model units
	 */
	double getyRatioBetweenPixelsAndModelUnits();

	/**
	 * Gets the x ratio between pixels and model units.
	 *
	 * @return the x ratio between pixels and model units
	 */
	double getxRatioBetweenPixelsAndModelUnits();

	/**
	 * Gets the absolute ratio between pixels and models units.
	 *
	 * @return the absolute ratio between pixels and models units
	 */
	double getAbsoluteRatioBetweenPixelsAndModelsUnits();

	/**
	 * Gets the visible region.
	 *
	 * @return the visible region
	 */
	/*
	 * Returns the region of the current layer (in model units) that is visible on screen
	 */
	IEnvelope getVisibleRegion();

	/**
	 * End drawing layer.
	 *
	 * @param layer
	 *            the layer
	 */
	void endDrawingLayer(ILayer layer);

	/**
	 * End drawing layers.
	 */
	void endDrawingLayers();

	/**
	 * Begin highlight.
	 */
	void beginHighlight();

	/**
	 * End highlight.
	 */
	void endHighlight();

	/**
	 * Gets the x offset in pixels.
	 *
	 * @return the x offset in pixels
	 */
	double getXOffsetInPixels();

	/**
	 * Gets the y offset in pixels.
	 *
	 * @return the y offset in pixels
	 */
	double getYOffsetInPixels();

	/**
	 * Gets the zoom level.
	 *
	 * @return the zoom level
	 */
	Double getZoomLevel();

	/**
	 * Checks if is 2d.
	 *
	 * @return true, if is 2d
	 */
	default boolean is2D() {
		return true;
	}

	/**
	 * Whether this graphics backend retains previously drawn static layers while they are hidden so re-showing them
	 * does not require re-executing {@code privateDraw}.
	 */
	default boolean retainsHiddenStaticLayers() { return false; }

	/**
	 * Gets the view width.
	 *
	 * @return the view width
	 */
	int getViewWidth();

	/**
	 * Gets the view height.
	 *
	 * @return the view height
	 */
	int getViewHeight();

	/**
	 * Gets the surface.
	 *
	 * @return the surface
	 */
	IDisplaySurface getSurface();

	/**
	 * Gets the max env dim.
	 *
	 * @return the max env dim
	 */
	default double getMaxEnvDim() { return getSurface().getData().getMaxEnvDim(); }

	/**
	 * Gets the env width.
	 *
	 * @return the env width
	 */
	default double getEnvWidth() { return getSurface().getData().getEnvWidth(); }

	/**
	 * Gets the env height.
	 *
	 * @return the env height
	 */
	default double getEnvHeight() { return getSurface().getData().getEnvHeight(); }

	/**
	 * Dispose.
	 */
	void dispose();

	/**
	 * Cannot draw.
	 *
	 * @return true, if successful
	 */
	// boolean cannotDraw();

	/**
	 * Checks if is not ready to update.
	 *
	 * @return true, if is not ready to update
	 */
	boolean isNotReadyToUpdate();

	/**
	 * Ask the IGraphics instance to accumulate temporary envelopes
	 *
	 * @param env
	 */
	default void accumulateTemporaryEnvelope(final Rectangle2D env) {}

	/**
	 * Gets the and wipe temporary envelope.
	 *
	 * @return the and wipe temporary envelope
	 */
	default Rectangle2D getAndWipeTemporaryEnvelope() { return null; }

	/**
	 * @return
	 */
	int getLayerWidth();

	/**
	 * @return
	 */
	int getLayerHeight();

}