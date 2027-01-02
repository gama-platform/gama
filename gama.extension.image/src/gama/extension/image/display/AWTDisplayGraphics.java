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
import java.awt.GraphicsConfiguration;
import java.awt.Image;
import java.awt.Shape;
import java.awt.Stroke;
import java.awt.TexturePaint;
import java.awt.font.TextLayout;
import java.awt.geom.AffineTransform;
import java.awt.geom.Ellipse2D;
import java.awt.geom.Line2D;
import java.awt.geom.Path2D;
import java.awt.geom.Point2D;
import java.awt.geom.Rectangle2D;
import java.awt.geom.RoundRectangle2D;
import java.awt.image.BufferedImage;
import java.awt.image.ImageObserver;
import java.awt.image.VolatileImage;
import java.util.List;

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

	private BufferedImage frameBuffer, sceneBeforeOverlay, pixelImageBuffer;
	private VolatileImage meshBuffer;
	private boolean adaptiveOverlay;
	private AdaptiveColor.Background adaptiveOverlayBackground;
	private Boolean adaptiveDraws;

	public void setFrameBuffer(final BufferedImage image) { frameBuffer = image; }

	public boolean needsAdaptiveText() {
		if (adaptiveDraws == null) {
			final boolean[] found = { false };
			getSurface().getScope().getModel().getDescription().visitOwnChildrenRecursively(child -> {
				if (!"draw".equals(child.getKeyword())) return true;
				final var item = child.getFacetExpr("geometry");
				if (item == null || !item.getGamlType().isAssignableFrom(Types.STRING)) return true;
				final var color = child.getFacetExpr("color");
				found[0] |= color != null && (!color.isConst() || color.getConstValue() == AdaptiveColor.INSTANCE);
				return true;
			});
			adaptiveDraws = found[0];
		}
		if (adaptiveDraws) return true;
		return getSurface().getManager().getItems().stream()
				.anyMatch(layer -> layer.getDefinition() instanceof OverlayStatement overlay && overlay.mayUseAdaptiveText());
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
		if (pixelImageBuffer != null) { pixelImageBuffer.flush(); }
		if (meshBuffer != null) { meshBuffer.flush(); }
		frameBuffer = sceneBeforeOverlay = pixelImageBuffer = null;
		meshBuffer = null;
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

	private static final Color CORNER_ANCHOR_HALO = new Color(16, 24, 38, 178);
	private static final Color CORNER_ANCHOR_IDLE = new Color(244, 249, 255, 238);
	private static final Color CORNER_ANCHOR_ACTIVE = new Color(32, 206, 232, 255);
	private final Path2D.Float cornerAnchorPath = new Path2D.Float();

	private void drawScreenCornerAnchors(final int x, final int y, final int w, final int h, final int activeCorner) {
		if (w <= 0 || h <= 0 || currentRenderer == null) return;
		final var prevComposite = currentRenderer.getComposite();
		final Stroke prevStroke = currentRenderer.getStroke();
		final Color prevColor = currentRenderer.getColor();
		final Object prevAA = currentRenderer.getRenderingHint(KEY_ANTIALIASING);
		try {
			currentRenderer.setRenderingHint(KEY_ANTIALIASING, VALUE_ANTIALIAS_ON);
			currentRenderer.setComposite(AlphaComposite.getInstance(AlphaComposite.SRC_OVER, (float) currentLayerAlpha));
			final float inset = 3.2f;
			final float baseArm = Math.min(12f, Math.max(6f, Math.min(w, h) * 0.2f));
			for (int c = 0; c < 4; c++) {
				final boolean active = c == activeCorner;
				final float arm = baseArm + (active ? 2f : 0f);
				final float thick = active ? 3.2f : 2.4f;
				final boolean left = c == 0 || c == 3;
				final boolean top = c == 0 || c == 1;
				final float cx = left ? (x + inset) : (x + w - inset);
				final float cy = top ? (y + inset) : (y + h - inset);
				final float hx = left ? (cx + arm) : (cx - arm);
				final float vy = top ? (cy + arm) : (cy - arm);
				cornerAnchorPath.reset();
				cornerAnchorPath.moveTo(hx, cy);
				cornerAnchorPath.lineTo(cx, cy);
				cornerAnchorPath.lineTo(cx, vy);
				currentRenderer.setStroke(new BasicStroke(thick + 2f, BasicStroke.CAP_ROUND, BasicStroke.JOIN_ROUND));
				currentRenderer.setColor(CORNER_ANCHOR_HALO);
				currentRenderer.draw(cornerAnchorPath);
				currentRenderer.setStroke(new BasicStroke(thick, BasicStroke.CAP_ROUND, BasicStroke.JOIN_ROUND));
				currentRenderer.setColor(active ? CORNER_ANCHOR_ACTIVE : CORNER_ANCHOR_IDLE);
				currentRenderer.draw(cornerAnchorPath);
			}
		} finally {
			if (prevAA != null) { currentRenderer.setRenderingHint(KEY_ANTIALIASING, prevAA); }
			currentRenderer.setStroke(prevStroke);
			currentRenderer.setColor(prevColor);
			currentRenderer.setComposite(prevComposite);
		}
	}

	@Override
	public void endDrawingLayer(final ILayer layer) {
		if (layer != null && layer.getData().getCoordinates() == LayerCoordinates.SCREEN
				&& layer instanceof gama.core.outputs.layers.AbstractLayer al && al.shouldDrawCornerAnchors()) {
			drawScreenCornerAnchors((int) getXOffsetInPixels(), (int) getYOffsetInPixels(), getLayerWidth(),
					getLayerHeight(), al.getHighlightedCorner());
		}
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
	private BufferedImage ensurePixelImageBuffer(final int w, final int h) {
		if (pixelImageBuffer == null || pixelImageBuffer.getWidth() != w || pixelImageBuffer.getHeight() != h) {
			if (pixelImageBuffer != null) { pixelImageBuffer.flush(); }
			pixelImageBuffer = new BufferedImage(w, h, BufferedImage.TYPE_INT_ARGB);
		}
		return pixelImageBuffer;
	}

	@Override
	public Rectangle2D drawPixels(final gama.api.ui.displays.PixelDrawing command,
			final IDrawingAttributes attributes) {
		if (command == null) return null;
		final int w = command.getCols(null);
		final int h = command.getRows(null);
		if (w <= 0 || h <= 0) return null;
		final BufferedImage buf = ensurePixelImageBuffer(w, h);
		final int[] dst = ((java.awt.image.DataBufferInt) buf.getRaster().getDataBuffer()).getData();
		final int[] raw = command.getPixels();
		if (raw != null) {
			System.arraycopy(raw, 0, dst, 0, Math.min(raw.length, dst.length));
		} else {
			final double[] numeric = command.getNumericPixels();
			final int n = Math.min(numeric.length, dst.length);
			for (int i = 0; i < n; i++) { dst[i] = (int) numeric[i]; }
		}
		return drawImage(buf, attributes);
	}

	@Override
	public Rectangle2D drawField(final IField fieldValues, final IDrawingAttributes attributes) {
		final List<?> textures = attributes.getTextures();
		// if (textures == null) return null;
		if (textures != null) {
			final Object image = textures.get(0);
			if (image instanceof gama.api.ui.displays.PixelDrawing pd) return drawPixels(pd, attributes);
			if (image instanceof IImageProvider im) return drawAsset(im, attributes);
			if (image instanceof BufferedImage bi) return drawImage(bi, attributes);
		}
		if (!(fieldValues instanceof IField gf)) return null;
		final IScope scope = surface.getScope();
		IField flatten = gf.flatten(scope, attributes.getColorProvider());
		attributes.setSize(null);
		final int w = flatten.getCols(scope);
		final int h = flatten.getRows(scope);
		final double[] mat = flatten.getMatrix();
		if (w > 0 && h > 0 && mat != null) {
			// Write flattened ARGB values straight into the reusable scratch BufferedImage (zero per-frame image alloc).
			final BufferedImage buf = ensurePixelImageBuffer(w, h);
			final int[] dst = ((java.awt.image.DataBufferInt) buf.getRaster().getDataBuffer()).getData();
			final int n = Math.min(mat.length, dst.length);
			for (int i = 0; i < n; i++) { dst[i] = (int) mat[i]; }
			return drawImage(buf, attributes);
		}
		return drawImage(flatten.getImage(scope), attributes);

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
		if (file instanceof IImageProvider im)
			return drawImage(im.getImage(scope, attributes.useCache(), attributes.isAnimationEnabled()), attributes);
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
		if (attributes instanceof MeshDrawingAttributes) {
			if (interpolation == null || VALUE_INTERPOLATION_NEAREST_NEIGHBOR.equals(interpolation)) {
				if ((attributes.getAngle() == null || attributes.getAngle() == 0d) && curWidth > 0 && curHeight > 0) {
					drawNearestMeshImage(img, curX, curY, curWidth, curHeight);
				} else {
					currentRenderer.drawImage(img, imageTransform, null);
				}
			} else {
				drawSmoothMeshImage(img);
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
	 * Draws a smoothed grid/mesh image using GPU-accelerated bilinear scaling when available.
	 * On pipelines like macOS Metal, BICUBIC and direct BILINEAR from a freshly modified BufferedImage fall back to
	 * CPU resampling; uploading 1:1 to a cached VolatileImage lets the GPU perform the bilinear scale.
	 */
	private void drawSmoothMeshImage(final BufferedImage img) {
		final int w = img.getWidth();
		final int h = img.getHeight();
		if (w <= 0 || h <= 0) return;

		final Object prevInterpolation = currentRenderer.getRenderingHint(KEY_INTERPOLATION);
		try {
			currentRenderer.setRenderingHint(KEY_INTERPOLATION, VALUE_INTERPOLATION_BILINEAR);
			final GraphicsConfiguration gc = currentRenderer.getDeviceConfiguration();
			if (gc == null) {
				currentRenderer.drawImage(img, imageTransform, null);
				return;
			}
			final int transparency = img.getColorModel().getTransparency();
			if (meshBuffer == null || meshBuffer.getWidth() != w || meshBuffer.getHeight() != h
					|| meshBuffer.getTransparency() != transparency) {
				if (meshBuffer != null) { meshBuffer.flush(); }
				meshBuffer = gc.createCompatibleVolatileImage(w, h, transparency);
			}
			if (meshBuffer.validate(gc) == VolatileImage.IMAGE_INCOMPATIBLE) {
				meshBuffer.flush();
				meshBuffer = gc.createCompatibleVolatileImage(w, h, transparency);
				meshBuffer.validate(gc);
			}
			if (!meshBuffer.getCapabilities().isAccelerated()) {
				currentRenderer.drawImage(img, imageTransform, null);
				return;
			}
			final Graphics2D upload = meshBuffer.createGraphics();
			try {
				upload.setComposite(AlphaComposite.Src);
				upload.setRenderingHint(KEY_INTERPOLATION, VALUE_INTERPOLATION_NEAREST_NEIGHBOR);
				upload.drawImage(img, 0, 0, null);
			} finally {
				upload.dispose();
			}
			currentRenderer.drawImage(meshBuffer, imageTransform, null);
		} finally {
			if (prevInterpolation != null) { currentRenderer.setRenderingHint(KEY_INTERPOLATION, prevInterpolation); }
		}
	}

	/**
	 * Draws a nearest-neighbor grid/mesh image without triggering Java2D's accelerated clipped-source rounding (#927)
	 * or falling back to slow software TexturePaint rasterization on GPU pipelines (e.g. macOS Metal).
	 */
	private void drawNearestMeshImage(final BufferedImage img, final double curX, final double curY,
			final double curWidth, final double curHeight) {
		final int imgW = img.getWidth();
		final int imgH = img.getHeight();
		if (imgW <= 0 || imgH <= 0) return;

		final Shape clipShape = currentRenderer.getClip();
		final Rectangle2D clip = clipShape == null ? null : clipShape.getBounds2D();
		if (clip == null || curX >= clip.getMinX() && curY >= clip.getMinY() && curX + curWidth <= clip.getMaxX()
				&& curY + curHeight <= clip.getMaxY()) {
			currentRenderer.drawImage(img, imageTransform, null);
			return;
		}

		final double clipX1 = clip.getMinX(), clipY1 = clip.getMinY();
		final double clipX2 = clip.getMaxX(), clipY2 = clip.getMaxY();
		if (curX + curWidth <= clipX1 || curX >= clipX2 || curY + curHeight <= clipY1 || curY >= clipY2) return;

		final double cellW = curWidth / imgW;
		final double cellH = curHeight / imgH;
		final int sx1 = Math.max(0, (int) Math.floor((clipX1 - curX) / cellW));
		final int sy1 = Math.max(0, (int) Math.floor((clipY1 - curY) / cellH));
		final int sx2 = Math.min(imgW, (int) Math.ceil((clipX2 - curX) / cellW));
		final int sy2 = Math.min(imgH, (int) Math.ceil((clipY2 - curY) / cellH));
		if (sx1 >= sx2 || sy1 >= sy2) return;

		// Split into at most 3x3 axis-aligned segments (partially clipped outer cells + fully visible interior)
		// so every drawImage call stays strictly inside the clip and avoids accelerated source-rect rounding.
		final int ix1 = curX + sx1 * cellW < clipX1 ? sx1 + 1 : sx1;
		final int ix2 = curX + sx2 * cellW > clipX2 ? sx2 - 1 : sx2;
		final int iy1 = curY + sy1 * cellH < clipY1 ? sy1 + 1 : sy1;
		final int iy2 = curY + sy2 * cellH > clipY2 ? sy2 - 1 : sy2;

		final int[] xs1 = new int[3], xs2 = new int[3];
		final double[] dx1 = new double[3], dx2 = new double[3];
		final int nx = buildClippedGridSegments(sx1, sx2, ix1, ix2, curX, cellW, clipX1, clipX2, xs1, xs2, dx1, dx2);

		final int[] ys1 = new int[3], ys2 = new int[3];
		final double[] dy1 = new double[3], dy2 = new double[3];
		final int ny = buildClippedGridSegments(sy1, sy2, iy1, iy2, curY, cellH, clipY1, clipY2, ys1, ys2, dy1, dy2);

		for (int yi = 0; yi < ny; yi++) {
			final int sh = ys2[yi] - ys1[yi];
			final double dh = dy2[yi] - dy1[yi];
			if (sh <= 0 || dh <= 0) { continue; }
			for (int xi = 0; xi < nx; xi++) {
				final int sw = xs2[xi] - xs1[xi];
				final double dw = dx2[xi] - dx1[xi];
				if (sw <= 0 || dw <= 0) { continue; }
				final BufferedImage sub = xs1[xi] == 0 && ys1[yi] == 0 && sw == imgW && sh == imgH ? img
						: img.getSubimage(xs1[xi], ys1[yi], sw, sh);
				imageTransform.setToTranslation(dx1[xi], dy1[yi]);
				imageTransform.scale(dw / sw, dh / sh);
				currentRenderer.drawImage(sub, imageTransform, null);
			}
		}
	}

	private static int buildClippedGridSegments(final int s1, final int s2, final int i1, final int i2,
			final double origin, final double cell, final double clip1, final double clip2, final int[] outS1,
			final int[] outS2, final double[] outD1, final double[] outD2) {
		if (s2 - s1 == 1) {
			outS1[0] = s1;
			outS2[0] = s2;
			outD1[0] = Math.max(clip1, origin + s1 * cell);
			outD2[0] = Math.min(clip2, origin + s2 * cell);
			return 1;
		}
		int n = 0;
		if (s1 < i1) {
			outS1[n] = s1;
			outS2[n] = i1;
			outD1[n] = Math.max(clip1, origin + s1 * cell);
			outD2[n] = origin + i1 * cell;
			n++;
		}
		if (i1 < i2) {
			outS1[n] = i1;
			outS2[n] = i2;
			outD1[n] = origin + i1 * cell;
			outD2[n] = origin + i2 * cell;
			n++;
		}
		if (i2 < s2) {
			outS1[n] = i2;
			outS2[n] = s2;
			outD1[n] = origin + i2 * cell;
			outD2[n] = Math.min(clip2, origin + s2 * cell);
			n++;
		}
		return n;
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
				throw new IllegalStateException("Adaptive text requires an image-backed Java2D renderer");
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
	public boolean supportsPrimitiveDrawing() { return true; }

	@Override
	public Rectangle2D drawPrimitive(final gama.api.types.geometry.IShape.Type type, final double scale,
			final IPoint center, final IDrawingAttributes attributes) {
		if (type == gama.api.types.geometry.IShape.Type.SQUARE
				|| type == gama.api.types.geometry.IShape.Type.CUBE)
			return drawRectanglePrimitive(scale, scale, center, attributes);
		if (type == gama.api.types.geometry.IShape.Type.CIRCLE
				|| type == gama.api.types.geometry.IShape.Type.SPHERE) {
			final AxisAngle angle = attributes.getRotation();
			if (angle != null && (angle.getAxis().getX() != 0.0 || angle.getAxis().getY() != 0.0)) {
				final Geometry gg = gama.api.types.geometry.GamaShapeFactory.buildCircle(scale, center)
						.getInnerGeometry();
				return drawGeometry(new GeometryDrawing(gg, 0, 0, !attributes.isEmpty()), attributes);
			}
			double radius = scale;
			final var size = attributes.getSize();
			if (size != null && scale > 0.0) {
				final double factor = Math.min(size.getX() / (2.0 * scale), size.getY() / (2.0 * scale));
				if (Double.isFinite(factor)) { radius = scale * factor; }
			}
			final IPoint loc = attributes.getLocation() != null ? attributes.getLocation() : center;
			final double px0 = xFromModelUnitsToPixels(loc.getX() - radius);
			final double py0 = yFromModelUnitsToPixels(loc.getY() - radius);
			final double px1 = xFromModelUnitsToPixels(loc.getX() + radius);
			final double py1 = yFromModelUnitsToPixels(loc.getY() + radius);
			return drawAWTShape(new Ellipse2D.Double(Math.min(px0, px1), Math.min(py0, py1), Math.abs(px1 - px0),
					Math.abs(py1 - py0)), false, attributes);
		}
		return null;
	}

	@Override
	public Rectangle2D drawRectanglePrimitive(final double width, final double height, final IPoint center,
			final IDrawingAttributes attributes) {
		double factor = 1.0;
		final var size = attributes.getSize();
		if (size != null) {
			final double f = Math.min(width == 0.0 ? Double.POSITIVE_INFINITY : size.getX() / width,
					height == 0.0 ? Double.POSITIVE_INFINITY : size.getY() / height);
			if (Double.isFinite(f)) { factor = f; }
		}
		final double hw = 0.5 * width * factor;
		final double hh = 0.5 * height * factor;
		final IPoint loc = attributes.getLocation() != null ? attributes.getLocation() : center;
		final AxisAngle angle = attributes.getRotation();
		if (angle == null) {
			final double px0 = xFromModelUnitsToPixels(loc.getX() - hw);
			final double py0 = yFromModelUnitsToPixels(loc.getY() - hh);
			final double px1 = xFromModelUnitsToPixels(loc.getX() + hw);
			final double py1 = yFromModelUnitsToPixels(loc.getY() + hh);
			return drawAWTShape(new Rectangle2D.Double(Math.min(px0, px1), Math.min(py0, py1), Math.abs(px1 - px0),
					Math.abs(py1 - py0)), false, attributes);
		}
		final double cx = center.getX(), cy = center.getY(), cz = center.getZ();
		final double dx = loc.getX() - cx, dy = loc.getY() - cy;
		final Rotation3D rotation = new Rotation3D.CenteredOn(new AxisAngle(angle.getAxis(), -angle.getAngle()),
				center);
		final IPoint pt = GamaPointFactory.create();
		final Path2D.Double path = new Path2D.Double(Path2D.WIND_EVEN_ODD, 5);
		final double[] sx = { -hw, hw, hw, -hw };
		final double[] sy = { -hh, -hh, hh, hh };
		for (int i = 0; i < 4; i++) {
			pt.setLocation(cx + sx[i], cy + sy[i], cz);
			rotation.filter(pt.toCoordinate());
			final double px = xFromModelUnitsToPixels(pt.getX() + dx);
			final double py = yFromModelUnitsToPixels(pt.getY() + dy);
			if (i == 0) {
				path.moveTo(px, py);
			} else {
				path.lineTo(px, py);
			}
		}
		path.closePath();
		return drawAWTShape(path, false, attributes);
	}

	@Override
	public Rectangle2D drawLinePrimitive(final double x0, final double y0, final double z0, final double x1,
			final double y1, final double z1, final IDrawingAttributes attributes) {
		if (attributes.getDepth() != null) return null;
		final double cx = 0.5 * (x0 + x1), cy = 0.5 * (y0 + y1), cz = 0.5 * (z0 + z1);
		double factor = 1.0;
		final var size = attributes.getSize();
		if (size != null) {
			final double w = Math.abs(x1 - x0), h = Math.abs(y1 - y0);
			final double f = Math.min(w == 0.0 ? Double.POSITIVE_INFINITY : size.getX() / w,
					h == 0.0 ? Double.POSITIVE_INFINITY : size.getY() / h);
			if (Double.isFinite(f)) { factor = f; }
		}
		double ax = cx + factor * (x0 - cx), ay = cy + factor * (y0 - cy), az = z0;
		double bx = cx + factor * (x1 - cx), by = cy + factor * (y1 - cy), bz = z1;
		final AxisAngle angle = attributes.getRotation();
		if (angle != null) {
			final IPoint mid = GamaPointFactory.create(cx, cy, cz);
			final Rotation3D rotation = new Rotation3D.CenteredOn(new AxisAngle(angle.getAxis(), -angle.getAngle()),
					mid);
			final IPoint pt = GamaPointFactory.create(ax, ay, az);
			rotation.filter(pt.toCoordinate());
			ax = pt.getX();
			ay = pt.getY();
			pt.setLocation(bx, by, bz);
			rotation.filter(pt.toCoordinate());
			bx = pt.getX();
			by = pt.getY();
		}
		final IPoint loc = attributes.getLocation();
		if (loc != null) {
			final double dx = loc.getX() - cx, dy = loc.getY() - cy;
			ax += dx;
			ay += dy;
			bx += dx;
			by += dy;
		}
		return drawAWTShape(new Line2D.Double(xFromModelUnitsToPixels(ax), yFromModelUnitsToPixels(ay),
				xFromModelUnitsToPixels(bx), yFromModelUnitsToPixels(by)), true, attributes);
	}

	@Override
	public Rectangle2D drawGeometry(final GeometryDrawing command, final IDrawingAttributes attributes) {
		Geometry source = command.normalizedSource();
		final IPoint center = GamaCoordinateSequenceFactory.pointsOf(source).getCenter();
		final var size = attributes.getSize();
		double scale = 1;
		boolean scaled = false;
		if (size != null && source.getNumPoints() != 1) {
			final var envelope = source.getEnvelopeInternal();
			final double factor = Math.min(envelope.getWidth() == 0 ? Double.POSITIVE_INFINITY
					: size.getX() / envelope.getWidth(), envelope.getHeight() == 0 ? Double.POSITIVE_INFINITY
							: size.getY() / envelope.getHeight());
			if (Double.isFinite(factor)) { scale = factor; scaled = true; }
		}
		final double factor = scale;
		final AxisAngle angle = attributes.getRotation();
		final Rotation3D rotation = angle == null ? null
				: new Rotation3D.CenteredOn(new AxisAngle(angle.getAxis(), -angle.getAngle()), center);
		final IPoint location = attributes.getLocation();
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
			gama.api.utils.geometry.GeometryUtils.applyCoordinateFilter(transformed, transform);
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
		return drawAWTShape(writer.toShape(geometry), isLine, attributes);
	}

	private Rectangle2D drawAWTShape(final Shape s, final boolean isLine, final IDrawingAttributes attributes) {
		IColor border = isLine ? attributes.getColor() : attributes.getBorder();
		if (border == null && attributes.isEmpty()) { border = attributes.getColor(); }
		if (highlight) {
			attributes.setFill(GamaColorFactory.get(data.getHighlightColor().getRGB()));
			if (border != null) { border = attributes.getColor(); }
		}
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
				currentRenderer.setStroke(new BasicStroke(attributes.getLineWidth().floatValue()));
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
