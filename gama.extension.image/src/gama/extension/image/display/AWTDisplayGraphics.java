/*******************************************************************************************************
 *
 * AWTDisplayGraphics.java, in gama.core, is part of the source code of the GAMA modeling and simulation platform
 * (v.2025-03).
 *
 * (c) 2007-2026 UMI 209 UMMISCO IRD/SU & Partners (IRIT, MIAT, ESPACE-DEV, CTU)
 *
 * Visit https://github.com/gama-platform/gama for license information and contacts.
 *
 ********************************************************************************************************/

package gama.extension.image.display;

import static java.awt.RenderingHints.KEY_ALPHA_INTERPOLATION;
import static java.awt.RenderingHints.KEY_ANTIALIASING;
import static java.awt.RenderingHints.KEY_COLOR_RENDERING;
import static java.awt.RenderingHints.KEY_FRACTIONALMETRICS;
import static java.awt.RenderingHints.KEY_INTERPOLATION;
import static java.awt.RenderingHints.KEY_RENDERING;
import static java.awt.RenderingHints.KEY_STROKE_CONTROL;
import static java.awt.RenderingHints.VALUE_ALPHA_INTERPOLATION_QUALITY;
import static java.awt.RenderingHints.VALUE_ALPHA_INTERPOLATION_SPEED;
import static java.awt.RenderingHints.VALUE_ANTIALIAS_OFF;
import static java.awt.RenderingHints.VALUE_ANTIALIAS_ON;
import static java.awt.RenderingHints.VALUE_COLOR_RENDER_QUALITY;
import static java.awt.RenderingHints.VALUE_COLOR_RENDER_SPEED;
import static java.awt.RenderingHints.VALUE_FRACTIONALMETRICS_ON;
import static java.awt.RenderingHints.VALUE_INTERPOLATION_BICUBIC;
import static java.awt.RenderingHints.VALUE_INTERPOLATION_BILINEAR;
import static java.awt.RenderingHints.VALUE_INTERPOLATION_NEAREST_NEIGHBOR;
import static java.awt.RenderingHints.VALUE_RENDER_QUALITY;
import static java.awt.RenderingHints.VALUE_RENDER_SPEED;
import static java.awt.RenderingHints.VALUE_STROKE_PURE;
import static java.awt.RenderingHints.VALUE_TEXT_ANTIALIAS_OFF;
import static java.awt.RenderingHints.VALUE_TEXT_ANTIALIAS_ON;

import java.awt.AlphaComposite;
import java.awt.BasicStroke;
import java.awt.Color;
import java.awt.Font;
import java.awt.Graphics2D;
import java.awt.Image;
import java.awt.Shape;
import java.awt.Stroke;
import java.awt.TexturePaint;
import java.awt.font.TextLayout;
import java.awt.geom.AffineTransform;
import java.awt.geom.Line2D;
import java.awt.geom.Point2D;
import java.awt.geom.Rectangle2D;
import java.awt.geom.RoundRectangle2D;
import java.awt.image.BufferedImage;
import java.awt.image.ImageObserver;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

import org.locationtech.jts.awt.PointTransformation;
import org.locationtech.jts.awt.ShapeWriter;
import org.locationtech.jts.geom.Coordinate;
import org.locationtech.jts.geom.Geometry;
import org.locationtech.jts.geom.GeometryCollection;
import org.locationtech.jts.geom.Lineal;
import org.locationtech.jts.geom.Puntal;

import gama.api.gaml.types.Types;
import gama.api.runtime.scope.IScope;
import gama.api.types.color.AdaptiveColor;
import gama.api.types.color.GamaColorFactory;
import gama.api.types.color.IColor;
import gama.api.types.geometry.GamaShapeFactory;
import gama.api.types.geometry.IShape;
import gama.api.types.matrix.IField;
import gama.api.ui.displays.GeometryDrawing;
import gama.api.ui.displays.IAsset;
import gama.api.ui.displays.IChart;
import gama.api.ui.layers.IDrawingAttributes;
import gama.api.ui.layers.ILayer;
import gama.api.ui.layers.LayerCoordinates;
import gama.api.utils.geometry.AxisAngle;
import gama.api.utils.geometry.GeometryUtils;
import gama.api.utils.geometry.GamaCoordinateSequenceFactory;
import gama.api.utils.geometry.Rotation3D;
import gama.api.types.geometry.GamaPointFactory;
import gama.api.types.geometry.IPoint;
import gama.api.utils.interfaces.IImageProvider;
import gama.core.outputs.display.AbstractDisplayGraphics;
import gama.core.outputs.layers.FramedLayerData;
import gama.core.outputs.layers.OverlayLayer;
import gama.core.outputs.layers.OverlayStatement;
import gama.core.util.file.GamaGeometryFile;
import gama.gaml.operators.Maths;
import gama.gaml.statements.draw.MeshDrawingAttributes;
import gama.gaml.statements.draw.ShapeDrawingAttributes;
import gama.gaml.statements.draw.TextDrawingAttributes;

/**
 *
 * Simplifies the drawing of circles, rectangles, and so forth. Rectangles are generally faster to draw than circles.
 * The Displays should take care of layouts while objects that wish to be drawn as a shape need only call the
 * appropriate method.
 * <p>
 *
 * 29/04/2013: Deep revision to simplify the interface due to the changes in draw/aspects
 *
 * @author Nick Collier, Alexis Drogoul, Patrick Taillandier
 * @version $Revision: 1.13 $ $Date: 2010-03-19 07:12:24 $
 */

public class AWTDisplayGraphics extends AbstractDisplayGraphics implements ImageObserver {

	/** The normal renderer. */
	private Graphics2D currentRenderer, overlayRenderer, normalRenderer;

	private BufferedImage frameBuffer, sceneBeforeOverlay;
	private boolean adaptiveOverlay;
	private AdaptiveColor.Background adaptiveOverlayBackground;
	private Boolean adaptiveDraws;
	private boolean observedAdaptiveDraw;
	private boolean adaptiveRetryRequested;
	private final Map<Float, BasicStroke> strokeCache = new HashMap<>();

	public void setFrameBuffer(final BufferedImage image) { frameBuffer = image; }

	public boolean consumeAdaptiveRetryRequested() {
		final boolean requested = adaptiveRetryRequested;
		adaptiveRetryRequested = false;
		return requested;
	}

	private BasicStroke getStroke(final float width) {
		BasicStroke cached = strokeCache.get(width);
		if (cached == null) {
			cached = new BasicStroke(width);
			if (strokeCache.size() < 256) { strokeCache.put(width, cached); }
		}
		return cached;
	}

	public boolean needsAdaptiveText() {
		if (observedAdaptiveDraw) return true;
		if (adaptiveDraws == null) {
			final boolean[] found = { false };
			getSurface().getScope().getModel().getDescription().visitOwnChildrenRecursively(child -> {
				if (!"draw".equals(child.getKeyword())) return true;
				final var item = child.getFacetExpr("geometry");
				if (item == null || !item.getGamlType().isAssignableFrom(Types.STRING)) return true;
				final var color = child.getFacetExpr("color");
				found[0] |= color != null && color.isConst() && color.getConstValue() == AdaptiveColor.INSTANCE;
				return !found[0];
			});
			adaptiveDraws = found[0];
		}
		if (adaptiveDraws) return true;
		for (final ILayer layer : getSurface().getManager().getItems()) {
			if (layer.getDefinition() instanceof OverlayStatement overlay && overlay.mayUseAdaptiveText()) return true;
		}
		return false;
	}

	/** The temporary envelope. */
	private Rectangle2D temporaryEnvelope = null;

	/** The Constant defaultFont. */
	private static final Font defaultFont = new Font("Helvetica", Font.BOLD, 12);

	/**
	 * The Class Java2DPointTransformation.
	 */
	private class Java2DPointTransformation implements PointTransformation {

		/** The y ratio. */
		double xOffset, yOffset, xRatio, yRatio;

		@Override
		public void transform(final Coordinate src, final Point2D dest) {
			dest.setLocation(xOffset + xRatio * src.x, yOffset + yRatio * src.y);

		}

		/**
		 * Adapt.
		 */
		public void adapt() {
			xOffset = getXOffsetInPixels();
			yOffset = getYOffsetInPixels();
			xRatio = getxRatioBetweenPixelsAndModelUnits();
			yRatio = getyRatioBetweenPixelsAndModelUnits();
		}

	}

	/** The pf. */
	private final Java2DPointTransformation pf = new Java2DPointTransformation();

	/** The sw. */
	private final ShapeWriter sw = new ShapeWriter(pf);

	static {

		QUALITY_RENDERING.put(KEY_RENDERING, VALUE_RENDER_QUALITY);
		QUALITY_RENDERING.put(KEY_COLOR_RENDERING, VALUE_COLOR_RENDER_QUALITY);
		QUALITY_RENDERING.put(KEY_ALPHA_INTERPOLATION, VALUE_ALPHA_INTERPOLATION_QUALITY);
		QUALITY_RENDERING.put(KEY_INTERPOLATION, VALUE_INTERPOLATION_BICUBIC);
		QUALITY_RENDERING.put(KEY_ANTIALIASING, VALUE_ANTIALIAS_ON);

		MEDIUM_RENDERING.put(KEY_RENDERING, VALUE_RENDER_QUALITY);
		MEDIUM_RENDERING.put(KEY_COLOR_RENDERING, VALUE_COLOR_RENDER_SPEED);
		MEDIUM_RENDERING.put(KEY_ALPHA_INTERPOLATION, VALUE_ALPHA_INTERPOLATION_QUALITY);
		MEDIUM_RENDERING.put(KEY_INTERPOLATION, VALUE_INTERPOLATION_BILINEAR);
		MEDIUM_RENDERING.put(KEY_ANTIALIASING, VALUE_ANTIALIAS_ON);

		SPEED_RENDERING.put(KEY_RENDERING, VALUE_RENDER_SPEED);
		SPEED_RENDERING.put(KEY_COLOR_RENDERING, VALUE_COLOR_RENDER_SPEED);
		SPEED_RENDERING.put(KEY_ALPHA_INTERPOLATION, VALUE_ALPHA_INTERPOLATION_SPEED);
		SPEED_RENDERING.put(KEY_INTERPOLATION, VALUE_INTERPOLATION_NEAREST_NEIGHBOR);
		SPEED_RENDERING.put(KEY_ANTIALIASING, VALUE_ANTIALIAS_ON);

	}

	/**
	 * Instantiates a new AWT display graphics.
	 *
	 * @param g2
	 *            the g 2
	 */
	public AWTDisplayGraphics(final Graphics2D g2) {
		setGraphics2D(g2);
		sw.setRemoveDuplicatePoints(true);
	}

	@Override
	public void dispose() {
		super.dispose();
		if (currentRenderer != null) { currentRenderer.dispose(); }
		if (normalRenderer != null) { normalRenderer.dispose(); }
		if (overlayRenderer != null) { overlayRenderer.dispose(); }
		if (sceneBeforeOverlay != null) { sceneBeforeOverlay.flush(); }
		frameBuffer = sceneBeforeOverlay = null;
	}

	@Override
	public boolean beginDrawingLayers() {
		final var hints = data.isAntialias() ? QUALITY_RENDERING : SPEED_RENDERING;
		normalRenderer.setRenderingHints(hints);
		if (overlayRenderer != null) { overlayRenderer.setRenderingHints(hints); }
		return true;
	}

	@Override
	public void beginDrawingLayer(final ILayer layer) {
		super.beginDrawingLayer(layer);
		if (layer.getData().getCoordinates() == LayerCoordinates.SCREEN) {
			currentRenderer = overlayRenderer;
			currentRenderer.setComposite(AlphaComposite.getInstance(AlphaComposite.SRC_OVER, (float) currentLayerAlpha));
		}
		pf.adapt();
		if (!(layer instanceof OverlayLayer overlay && overlay.isOverlay())
				&& layer.getData() instanceof FramedLayerData frame) {
			final int x = (int) getXOffsetInPixels();
			final int y = (int) getYOffsetInPixels();
			final int w = getLayerWidth();
			final int h = getLayerHeight();
			final IColor background = frame.getBackgroundColor(getSurface().getScope());
			if (background != null) {
				final var composite = currentRenderer.getComposite();
				try {
					currentRenderer.setComposite(AlphaComposite.SrcOver);
					currentRenderer.setColor(IColor.toAWTColor(background));
					currentRenderer.fillRect(x, y, w, h);
				} finally {
					currentRenderer.setComposite(composite);
				}
			}
			if (frame.getBorderColor() != null) {
				currentRenderer.setColor(IColor.toAWTColor(frame.getBorderColor()));
				currentRenderer.drawRect(x, y, w, h);
			}
		}
	}

	@Override
	public void endDrawingLayer(final ILayer layer) {
		super.endDrawingLayer(layer);
		currentRenderer = normalRenderer;
	}

	@Override
	public void setAlpha(final double alpha) {
		super.setAlpha(alpha);
		currentRenderer.setComposite(AlphaComposite.getInstance(AlphaComposite.SRC_OVER, (float) alpha));
	}

	/**
	 * Draw field.
	 *
	 * @param fieldValues
	 *            the field values
	 * @param attributes
	 *            the attributes
	 * @return the rectangle 2 D
	 */
	@Override
	public Rectangle2D drawField(final IField fieldValues, final IDrawingAttributes attributes) {
		final List<?> textures = attributes.getTextures();
		// if (textures == null) return null;
		if (textures != null) {
			final Object image = textures.get(0);
			if (image instanceof IImageProvider im) return drawAsset(im, attributes);
			if (image instanceof BufferedImage bi) return drawImage(bi, attributes);
		}
		if (!(fieldValues instanceof IField gf)) return null;
		IField flatten = gf.flatten(surface.getScope(), attributes.getColorProvider());
		// AD Attempt to provide smoothing but it doesnt work as expected
		// double[] data = attributes.getSmoothProvider().smooth(flatten.numCols, flatten.numRows, flatten.getMatrix(),
		// flatten.getNoData(null), attributes.getSmooth());
		// System.arraycopy(data, 0, flatten.getMatrix(), 0, data.length);
		attributes.setSize(null);
		return drawImage(flatten.getImage(surface.getScope()), attributes);

	}

	/**
	 * Draw asset.
	 *
	 * @param file
	 *            the file
	 * @param attributes
	 *            the attributes
	 * @return the rectangle 2 D
	 */
	@Override
	public Rectangle2D drawAsset(final IAsset file, final IDrawingAttributes attributes) {
		final IScope scope = surface.getScope();
		if (file instanceof IImageProvider im) return drawImage(im.getImage(scope, attributes.useCache()), attributes);
		if (!(file instanceof GamaGeometryFile)) return null;
		IShape shape = GamaShapeFactory.castToShape(scope, file, false);
		if (shape == null) return null;
		final AxisAngle rotation = attributes.getRotation();
		shape = GamaShapeFactory.createFrom(shape).withRotation(rotation).withLocation(attributes.getLocation())
				.withScaling(attributes.getSize(), true);
		final IColor c = attributes.getColor();
		return drawShape(shape.getInnerGeometry(),
				new ShapeDrawingAttributes(shape.getLocation(), c, c, (IShape.Type) null));
	}

	/** The image transform. */
	AffineTransform imageTransform = new AffineTransform();

	/**
	 * Draw image.
	 *
	 * @param img
	 *            the img
	 * @param attributes
	 *            the attributes
	 * @return the rectangle 2 D
	 */
	@Override
	public Rectangle2D drawImage(final BufferedImage img, final IDrawingAttributes attributes) {
		// final AffineTransform saved = currentRenderer.getTransform();
		imageTransform.setToIdentity();
		double curX, curY;
		if (attributes.getLocation() == null) {
			curX = getXOffsetInPixels();
			curY = getYOffsetInPixels();
		} else {
			curX = xFromModelUnitsToPixels(attributes.getLocation().getX());
			curY = yFromModelUnitsToPixels(attributes.getLocation().getY());
		}
		imageTransform.translate(curX, curY);
		double curWidth, curHeight;
		if (attributes.getSize() == null) {
			curWidth = getLayerWidth();
			curHeight = getLayerHeight();
		} else {
			curWidth = wFromModelUnitsToPixels(attributes.getSize().getX());
			curHeight = hFromModelUnitsToPixels(attributes.getSize().getY());
		}
		if (attributes.getAngle() != null) {
			imageTransform.rotate(Maths.toRad * attributes.getAngle(), curWidth / 2d, curHeight / 2d);
		}
		if (curWidth != img.getWidth() || curHeight != img.getHeight()) {
			imageTransform.scale(curWidth / img.getWidth(), curHeight / img.getHeight());
		}
		final Object interpolation = currentRenderer.getRenderingHint(KEY_INTERPOLATION);
		if (attributes instanceof MeshDrawingAttributes
				&& (interpolation == null || VALUE_INTERPOLATION_NEAREST_NEIGHBOR.equals(interpolation))) {
			// Accelerated nearest-neighbor drawImage can round clipped source pixels and stretch zoomed cells.
			final Graphics2D renderer = (Graphics2D) currentRenderer.create();
			try {
				renderer.transform(imageTransform);
				final Rectangle2D bounds = new Rectangle2D.Double(0, 0, img.getWidth(), img.getHeight());
				renderer.setPaint(new TexturePaint(img, bounds));
				renderer.fill(bounds);
			} finally {
				renderer.dispose();
			}
		} else {
			currentRenderer.drawImage(img, imageTransform, null);
		}
		if (attributes.getBorder() != null) { drawGridLine(img, attributes.getBorder()); }
		rect.setRect(curX, curY, curWidth, curHeight);
		if (highlight) { highlightRectangleInPixels(rect); }
		return rect.getBounds2D();
	}

	/**
	 * Resize.
	 *
	 * @param img
	 *            the img
	 * @param newW
	 *            the new W
	 * @param newH
	 *            the new H
	 * @return the buffered image
	 */
	public static BufferedImage resize(final BufferedImage img, final int newW, final int newH) {
		Image tmp = img.getScaledInstance(newW, newH, Image.SCALE_SMOOTH);
		BufferedImage dimg = new BufferedImage(newW, newH, BufferedImage.TYPE_INT_ARGB);
		Graphics2D g2d = dimg.createGraphics();
		g2d.drawImage(tmp, 0, 0, null);
		g2d.dispose();

		return dimg;
	}

	/**
	 * Method drawString.
	 *
	 * @param string
	 *            String
	 * @param stringColor
	 *            Color
	 * @param angle
	 *            Integer
	 * @param z
	 *            float (has no effect in 2D)
	 */

	@Override
	public Rectangle2D drawString(final String string, final IDrawingAttributes attributes) {
		if (attributes instanceof TextDrawingAttributes text && text.getAdaptiveTextBounds() != null) {
			if (!adaptiveOverlay) {
				throw new IllegalStateException("Adaptive text requires a pre-overlay scene capture");
			}
			text.resolveAdaptiveText(sceneBeforeOverlay, new Rectangle2D.Double(
					-getXOffsetInPixels(), -getYOffsetInPixels(), getViewWidth(), getViewHeight()),
					adaptiveOverlayBackground, currentLayerAlpha);
		}
		setFont(attributes.getFont().getAwtFont());
		final String[] lines = string.split("\\r?\\n", -1);
		final double lineHeight = currentRenderer.getFont().getLineMetrics("Ag",
				currentRenderer.getFontRenderContext()).getHeight();
		if (attributes instanceof TextDrawingAttributes text && text.isAdaptiveDraw()) {
			if (frameBuffer == null) {
				observedAdaptiveDraw = true;
				adaptiveRetryRequested = true;
				return null;
			}
			Rectangle2D textBounds = null;
			final var location = attributes.getLocation();
			final double atX = location == null ? getXOffsetInPixels() : xFromModelUnitsToPixels(location.getX());
			final double atY = location == null ? getYOffsetInPixels() : yFromModelUnitsToPixels(location.getY());
			for (int i = 0; i < lines.length; i++) {
				if (lines[i].isEmpty()) continue;
				final Rectangle2D bounds = new TextLayout(lines[i], currentRenderer.getFont(),
						currentRenderer.getFontRenderContext()).getBounds();
				final double x = atX - bounds.getWidth() * attributes.getAnchor().getX();
				final double y = atY + lineHeight * i - bounds.getHeight() * (1 - attributes.getAnchor().getY());
				bounds.setRect(x, y, bounds.getWidth(), bounds.getHeight());
				if (attributes.getAngle() != null && attributes.getAngle() != 0d) {
					final var rotation = AffineTransform.getRotateInstance(Maths.toRad * attributes.getAngle(),
							atX, atY + lineHeight * i);
					final var rotated = rotation.createTransformedShape(bounds).getBounds2D();
					bounds.setRect(rotated);
				}
				final Rectangle2D pixels = currentRenderer.getTransform().createTransformedShape(bounds).getBounds2D();
				if (textBounds == null) textBounds = pixels; else textBounds.add(pixels);
			}
			text.resolveAdaptiveDraw(frameBuffer, new Rectangle2D.Double(
					0, 0, frameBuffer.getWidth(), frameBuffer.getHeight()),
					textBounds == null ? new Rectangle2D.Double() : textBounds);
		}
		Rectangle2D result = null;
		for (int i = 0; i < lines.length; i++) {
			final Rectangle2D r = drawTextLine(lines[i], attributes, lineHeight * i);
			if (result == null) {
				result = r;
			} else {
				result.add(r);
			}
		}
		return result;
	}

	private Rectangle2D drawTextLine(final String string, final IDrawingAttributes attributes, final double yOffset) {
		currentRenderer.setColor(IColor.toAWTColor(highlight ? data.getHighlightColor() : attributes.getColor()));
		double curX, curY;
		// final double curZ;
		if (attributes.getLocation() == null) {
			curX = getXOffsetInPixels();
			curY = getYOffsetInPixels();
			// curZ = 0;
		} else {
			curX = xFromModelUnitsToPixels(attributes.getLocation().getX());
			curY = yFromModelUnitsToPixels(attributes.getLocation().getY());
		}
		curY += yOffset;
		if (string.isEmpty()) return new Rectangle2D.Double(curX, curY, 0, 0);
		final double atX = curX;
		final double atY = curY;
		final TextLayout layout =
				new TextLayout(string, currentRenderer.getFont(), currentRenderer.getFontRenderContext());
		final Rectangle2D bounds = layout.getBounds();
		curX -= bounds.getX() + bounds.getWidth() * attributes.getAnchor().getX();
		curY -= bounds.getMaxY() - bounds.getHeight() * attributes.getAnchor().getY();
		final boolean rotated = attributes.getAngle() != null && attributes.getAngle() != 0d;
		final AffineTransform saved = rotated ? currentRenderer.getTransform() : null;
		final Stroke stroke = currentRenderer.getStroke();
		final AffineTransform transform = rotated
				? AffineTransform.getRotateInstance(Maths.toRad * attributes.getAngle(), atX, atY) : null;
		try {
			if (rotated) { currentRenderer.transform(transform); }
			if (!attributes.isEmpty()) { layout.draw(currentRenderer, (float) curX, (float) curY); }
			if (attributes.isEmpty() || attributes.getBorder() != null) {
				if (!highlight && attributes.getBorder() != null) {
					currentRenderer.setColor(IColor.toAWTColor(attributes.getBorder()));
				}
				currentRenderer.setStroke(new BasicStroke(attributes.getLineWidth().floatValue()));
				currentRenderer.draw(layout.getOutline(AffineTransform.getTranslateInstance(curX, curY)));
			}
		} finally {
			if (rotated) { currentRenderer.setTransform(saved); }
			currentRenderer.setStroke(stroke);
		}
		bounds.setRect(curX + bounds.getX(), curY + bounds.getY(), bounds.getWidth(), bounds.getHeight());
		return rotated ? transform.createTransformedShape(bounds).getBounds2D() : bounds;
	}

	/**
	 * Sets the font.
	 *
	 * @param f
	 *            the new font
	 */
	private void setFont(final Font f) {
		final Font font = surface == null ? f : surface.computeFont(f);
		currentRenderer.setFont(font);
	}

	/**
	 * Draw shape.
	 *
	 * @param gg
	 *            the gg
	 * @param attributes
	 *            the attributes
	 * @return the rectangle 2 D
	 */
	@Override
	public Rectangle2D drawShape(final Geometry gg, final IDrawingAttributes attributes) {
		return drawShape(gg, attributes, sw);
	}

	@Override
	public boolean supportsGeometryCommands() { return true; }

	@Override
	public Rectangle2D drawGeometry(final GeometryDrawing command, final IDrawingAttributes attributes) {
		Geometry source = command.normalizedSource();
		final var size = attributes.getSize();
		final AxisAngle angle = attributes.getRotation();
		final IPoint location = attributes.getLocation();
		if (size == null && angle == null && location == null && !command.hasArrows())
			return drawShape(source, attributes, sw);
		double scale = 1;
		boolean scaled = false;
		if (size != null && source.getNumPoints() != 1) {
			final var envelope = source.getEnvelopeInternal();
			final double factor = Math.min(envelope.getWidth() == 0 ? Double.POSITIVE_INFINITY
					: size.getX() / envelope.getWidth(), envelope.getHeight() == 0 ? Double.POSITIVE_INFINITY
							: size.getY() / envelope.getHeight());
			if (Double.isFinite(factor)) { scale = factor; scaled = true; }
		}
		if (!scaled && angle == null && location == null && !command.hasArrows())
			return drawShape(source, attributes, sw);
		final IPoint center = GamaCoordinateSequenceFactory.pointsOf(source).getCenter();
		final double factor = scale;
		final Rotation3D rotation = angle == null ? null
				: new Rotation3D.CenteredOn(new AxisAngle(angle.getAxis(), -angle.getAngle()), center);
		if (!scaled && (angle != null || location != null)
				&& source instanceof org.locationtech.jts.geom.Polygonal && !source.isValid()) {
			source = source.buffer(0);
		}
		final IPoint working = GamaPointFactory.create();
		final org.locationtech.jts.geom.CoordinateFilter transform = coordinate -> {
			working.setLocation(center.getX() + factor * (coordinate.x - center.getX()),
					center.getY() + factor * (coordinate.y - center.getY()), coordinate.getZ());
			if (rotation != null) { rotation.filter(working.toCoordinate()); }
			if (location != null) { working.add(location).subtract(center); }
			coordinate.setCoordinate(working.toCoordinate());
		};
		// Arrowheads and artificial line depth are defined after Java2D object transforms.
		if (command.hasArrows() || source instanceof Lineal && attributes.getDepth() != null) {
			final Geometry transformed = source.copy();
			transformed.apply(transform);
			transformed.geometryChanged();
			return drawShape(command.addArrows(transformed), attributes);
		}
		final ShapeWriter writer = new ShapeWriter((coordinate, destination) -> {
			working.setLocation(coordinate.x, coordinate.y, coordinate.getZ());
			transform.filter(working.toCoordinate());
			destination.setLocation(xFromModelUnitsToPixels(working.getX()), yFromModelUnitsToPixels(working.getY()));
		});
		return drawShape(source, attributes, writer);
	}

	private Rectangle2D drawShape(final Geometry gg, final IDrawingAttributes attributes, final ShapeWriter writer) {
		if (gg == null) return null;
		Geometry geometry = gg;
		if (geometry instanceof GeometryCollection) {
			final Rectangle2D result = new Rectangle2D.Double();
			GeometryUtils.applyToInnerGeometries(geometry, g -> result.add(drawShape(g, attributes, writer)));
			return result;
		}
		boolean isLine = geometry instanceof Lineal || geometry instanceof Puntal;

		if (isLine && attributes.getDepth() != null) {
			// Special case for line with a depth (see #3899)
			geometry = GeometryUtils.getGeometryFactory().createFatLine(geometry, attributes.getDepth());
			isLine = false;
			attributes.setFill(attributes.getBorder());
		}
		IColor border = isLine ? attributes.getColor() : attributes.getBorder();
		if (border == null && attributes.isEmpty()) { border = attributes.getColor(); }
		if (highlight) {
			attributes.setFill(GamaColorFactory.get(data.getHighlightColor().getRGB()));
			if (border != null) { border = attributes.getColor(); }
		}
		final Shape s = writer.toShape(geometry);
		final Stroke stroke = currentRenderer.getStroke();
		try {
			currentRenderer.setColor(IColor.toAWTColor(attributes.getColor()));
			if (!isLine && !attributes.isEmpty()) {
				BufferedImage texture = null;
				List obj = attributes.getTextures();
				if (obj != null && obj.size() > 0) {
					if (obj.get(obj.size() - 1) instanceof IImageProvider im) {
						texture = im.getImage(getSurface().getScope(), attributes.useCache());
					} else if (obj.get(obj.size() - 1) instanceof BufferedImage im) { texture = im; }
				} else if (obj instanceof BufferedImage im) { texture = im; }
				if (texture != null) {
					// getBounds2D() only needed as the anchor rectangle for TexturePaint
					TexturePaint tp = new TexturePaint(texture, s.getBounds2D());
					currentRenderer.setPaint(tp);
				}
				currentRenderer.fill(s);
			}
			if (isLine || border != null || attributes.isEmpty()) {
				if (border != null) { currentRenderer.setColor(IColor.toAWTColor(border)); }
				currentRenderer.setStroke(getStroke(attributes.getLineWidth().floatValue()));
				currentRenderer.draw(s);
			}
			return s.getBounds2D();
		} catch (final Exception e) {
			e.printStackTrace();
			return null;
		} finally {
			currentRenderer.setStroke(stroke);
		}
	}

	@Override
	public void fillBackground(final IColor bgColor) {
		setAlpha(1);
		currentRenderer.setColor(IColor.toAWTColor(bgColor));
		currentRenderer.fillRect(0, 0, (int) surface.getDisplayWidth(), (int) surface.getDisplayHeight());
	}

	/**
	 * Draw grid line.
	 *
	 * @param image
	 *            the image
	 * @param lineColor
	 *            the line color
	 */
	public void drawGridLine(final BufferedImage image, final IColor lineColor) {

		// The image contains the dimensions of the grid.
		final double stepx = (double) getLayerWidth() / (double) image.getWidth();
		final double stepy = (double) getLayerHeight() / (double) image.getHeight();
		if (stepx < 2 || stepy < 2) return;
		final Line2D line = new Line2D.Double();
		currentRenderer.setColor(IColor.toAWTColor(lineColor));
		for (double step = 0.0, end = getLayerWidth(); step < end + 1; step += stepx) {
			line.setLine(getXOffsetInPixels() + step, getYOffsetInPixels(), getXOffsetInPixels() + step,
					getYOffsetInPixels() + getLayerHeight());
			currentRenderer.draw(line);
		}
		line.setLine(getXOffsetInPixels() + getLayerWidth() - 1, getYOffsetInPixels(),
				getXOffsetInPixels() + getLayerWidth() - 1, getYOffsetInPixels() + getLayerHeight() - 1);
		currentRenderer.draw(line);

		for (double step = 0.0, end = getLayerHeight(); step < end + 1; step += stepy) {
			line.setLine(getXOffsetInPixels(), getYOffsetInPixels() + step, getXOffsetInPixels() + getLayerWidth(),
					getYOffsetInPixels() + step);
			currentRenderer.draw(line);
		}
		line.setLine(getXOffsetInPixels(), getYOffsetInPixels() + getLayerHeight() - 1,
				getXOffsetInPixels() + getLayerWidth() - 1, getYOffsetInPixels() + getLayerHeight() - 1);
		currentRenderer.draw(line);

	}

	/**
	 * Highlight rectangle in pixels.
	 *
	 * @param r
	 *            the r
	 */
	private void highlightRectangleInPixels(final Rectangle2D r) {
		if (r == null) return;
		final Stroke oldStroke = currentRenderer.getStroke();
		currentRenderer.setStroke(new BasicStroke(5));
		final Color old = currentRenderer.getColor();
		currentRenderer.setColor(IColor.toAWTColor(data.getHighlightColor()));
		currentRenderer.draw(r);
		currentRenderer.setStroke(oldStroke);
		currentRenderer.setColor(old);
	}

	/**
	 * Method is2D()
	 *
	 * @see gama.api.ui.displays.IGraphics#is2D()
	 */
	@Override
	public boolean is2D() {
		return true;
	}

	@Override
	public void beginOverlay(final ILayer layer) {
		if (layer instanceof OverlayLayer overlay) {
			adaptiveOverlay = overlay.getDefinition() instanceof OverlayStatement statement && statement.mayUseAdaptiveText();
			if (adaptiveOverlay) {
				if (frameBuffer == null) {
					throw new IllegalStateException("Adaptive text requires an image-backed Java2D renderer");
				}
				if (sceneBeforeOverlay == null || sceneBeforeOverlay.getWidth() != frameBuffer.getWidth()
						|| sceneBeforeOverlay.getHeight() != frameBuffer.getHeight()) {
					if (sceneBeforeOverlay != null) { sceneBeforeOverlay.flush(); }
					sceneBeforeOverlay = new BufferedImage(frameBuffer.getWidth(), frameBuffer.getHeight(),
							BufferedImage.TYPE_INT_RGB);
				}
				final Graphics2D capture = sceneBeforeOverlay.createGraphics();
				try {
					capture.setComposite(AlphaComposite.Src);
					capture.drawImage(frameBuffer, 0, 0, null);
				} finally {
					capture.dispose();
				}
			}
			currentRenderer = overlayRenderer;
			final int x = (int) getXOffsetInPixels();
			final int y = (int) getYOffsetInPixels();
			final int w = getLayerWidth();
			final int h = getLayerHeight();
			final IColor background = overlay.getData().getBackgroundColor(getSurface().getScope());
			final double arc = overlay.getData().isRounded() ? 10 : 0;
			adaptiveOverlayBackground = adaptiveOverlay && background != null
					? new AdaptiveColor.Background(new RoundRectangle2D.Double(0, 0, w, h, arc, arc), background, 1)
					: null;
			if (background != null) {
				final var composite = currentRenderer.getComposite();
				try {
					currentRenderer.setComposite(AlphaComposite.SrcOver);
					currentRenderer.setColor(IColor.toAWTColor(background));
					if (overlay.getData().isRounded()) {
						currentRenderer.fillRoundRect(x, y, w, h, 10, 10);
					} else {
						currentRenderer.fillRect(x, y, w, h);
					}
				} finally {
					currentRenderer.setComposite(composite);
				}
			}
			if (overlay.getData().getBorderColor() != null) {
				currentRenderer.setColor(IColor.toAWTColor(overlay.getData().getBorderColor()));
				if (overlay.getData().isRounded()) {
					currentRenderer.drawRoundRect(x, y, w, h, 10, 10);
				} else {
					currentRenderer.drawRect(x, y, w, h);
				}
			}
		}
	}

	@Override
	public void endOverlay() {
		adaptiveOverlay = false;
		adaptiveOverlayBackground = null;
		currentRenderer = normalRenderer;
	}

	/**
	 * Sets the graphics 2 D.
	 *
	 * @param g
	 *            the new graphics 2 D
	 */
	public void setGraphics2D(final Graphics2D g) {
		normalRenderer = g;
		currentRenderer = g;
		if (g != null) { setFont(defaultFont); }
	}

	/**
	 * Sets the untranslated graphics 2 D.
	 *
	 * @param g
	 *            the new untranslated graphics 2 D
	 */
	public void setUntranslatedGraphics2D(final Graphics2D g) { overlayRenderer = g; }

	// @Override
	// public boolean cannotDraw() {
	// return false;
	// }

	@Override
	public void accumulateTemporaryEnvelope(final Rectangle2D env) {
		if (temporaryEnvelope == null) {
			temporaryEnvelope = env;
		} else {
			temporaryEnvelope.add(env);
		}
	}

	@Override
	public Rectangle2D getAndWipeTemporaryEnvelope() {
		final Rectangle2D result = temporaryEnvelope;
		temporaryEnvelope = null;
		return result;
	}

	/** The chart rect. */
	final Rectangle2D chartRect = new Rectangle2D.Double();

	/** The draw chart. */
	boolean drawChart = true;

	@Override
	public double getDevicePixelRatio() {
		final AffineTransform transform = currentRenderer.getTransform();
		return Math.max(Math.hypot(transform.getScaleX(), transform.getShearY()),
				Math.hypot(transform.getScaleY(), transform.getShearX()));
	}

	@Override
	public Rectangle2D drawChart(final BufferedImage chart) {
		if (!drawChart) return chartRect;
		final int x = (int) getXOffsetInPixels(), y = (int) getYOffsetInPixels();
		final int width = getLayerWidth(), height = getLayerHeight();
		final Graphics2D renderer = (Graphics2D) currentRenderer.create();
		try {
			renderer.setRenderingHint(KEY_INTERPOLATION, VALUE_INTERPOLATION_BICUBIC);
			drawChart = renderer.drawImage(chart, x, y, width, height, this);
		} finally {
			renderer.dispose();
		}
		chartRect.setRect(x, y, width, height);
		return chartRect;
	}

	@Override
	public Rectangle2D drawChart(final IChart chart, final int rasterWidth, final int rasterHeight,
			final boolean antiAlias) {
		if (!chart.drawsDirectly()) {
			final int width = Math.max(1, Math.abs(getLayerWidth()));
			final int height = Math.max(1, Math.abs(getLayerHeight()));
			final BufferedImage image = chart.getImage(width, height, rasterWidth, rasterHeight, antiAlias);
			return image == null ? null : drawChart(image);
		}
		final int x = (int) getXOffsetInPixels(), y = (int) getYOffsetInPixels();
		final int width = getLayerWidth(), height = getLayerHeight();
		final Graphics2D renderer = (Graphics2D) currentRenderer.create();
		try {
			if (antiAlias) {
				renderer.setRenderingHint(KEY_ANTIALIASING, VALUE_ANTIALIAS_ON);
				renderer.setRenderingHint(java.awt.RenderingHints.KEY_TEXT_ANTIALIASING, VALUE_TEXT_ANTIALIAS_ON);
				renderer.setRenderingHint(KEY_RENDERING, VALUE_RENDER_QUALITY);
				renderer.setRenderingHint(KEY_STROKE_CONTROL, VALUE_STROKE_PURE);
				renderer.setRenderingHint(KEY_FRACTIONALMETRICS, VALUE_FRACTIONALMETRICS_ON);
			} else {
				renderer.setRenderingHint(KEY_ANTIALIASING, VALUE_ANTIALIAS_OFF);
				renderer.setRenderingHint(java.awt.RenderingHints.KEY_TEXT_ANTIALIASING, VALUE_TEXT_ANTIALIAS_OFF);
			}
			chart.draw(renderer, new Rectangle2D.Double(x, y, width, height), antiAlias);
		} finally {
			renderer.dispose();
		}
		chartRect.setRect(x, y, width, height);
		return chartRect;
	}

	@Override
	public boolean imageUpdate(final Image img, final int flags, final int x, final int y, final int width,
			final int height) {
		if ((flags & (ALLBITS | ABORT | ERROR)) != 0) {
			drawChart = true;
			return false;
		}
		drawChart = false;
		return true;
	}
}
