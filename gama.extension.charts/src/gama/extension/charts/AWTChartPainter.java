/*******************************************************************************************************
 *
 * AWTChartPainter.java, in gama.extension.charts, is part of the source code of the GAMA modeling and simulation
 * platform (v.2025-03).
 *
 * (c) 2007-2026 UMI 209 UMMISCO IRD/SU & Partners (IRIT, MIAT, ESPACE-DEV, CTU)
 *
 * Visit https://github.com/gama-platform/gama for license information and contacts.
 *
 ********************************************************************************************************/
package gama.extension.charts;

import java.awt.BasicStroke;
import java.awt.Color;
import java.awt.Font;
import java.awt.GradientPaint;
import java.awt.Graphics2D;
import java.awt.Paint;
import java.awt.Shape;
import java.awt.Stroke;
import java.awt.font.FontRenderContext;
import java.awt.font.LineMetrics;
import java.awt.geom.AffineTransform;
import java.awt.geom.Ellipse2D;
import java.awt.geom.Line2D;
import java.awt.geom.Path2D;
import java.awt.geom.Rectangle2D;
import java.awt.geom.RoundRectangle2D;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

import gama.api.ui.displays.IChartPainter;

/**
 * {@link Graphics2D}-backed {@link IChartPainter} enabling GAMA's native vector chart renderers on Java2D displays,
 * legacy OpenGL2 raster layers, headless {@code image} exports, and CPU snapshots with the same visual design as
 * {@code GL4ChartPainter}.
 */
final class AWTChartPainter implements IChartPainter {

	private static final FontRenderContext FALLBACK_FRC = new FontRenderContext(new AffineTransform(), true, true);

	private record FontCacheKey(String family, int awtStyle, int sizeTenths) {}

	private record StrokeCacheKey(int widthHundredths, int lineStyle, boolean roundCaps) {}

	private static final Map<FontCacheKey, Font> FONT_CACHE = new ConcurrentHashMap<>(64);
	private static final Map<StrokeCacheKey, BasicStroke> STROKE_CACHE = new ConcurrentHashMap<>(64);

	private Graphics2D g2;
	private AffineTransform savedTransform;
	private Shape savedClip;
	private Stroke savedStroke;
	private Paint savedPaint;
	private Font savedFont;

	// Reusable per-painter scratch geometry & single-entry color cache to minimize GC pressure on live ticks.
	private final Path2D.Float pathScratch = new Path2D.Float();
	private final Rectangle2D.Float rectScratch = new Rectangle2D.Float();
	private final RoundRectangle2D.Float roundRectScratch = new RoundRectangle2D.Float();
	private final Ellipse2D.Float ellipseScratch = new Ellipse2D.Float();
	private final Line2D.Float lineScratch = new Line2D.Float();
	private int lastRgba = 0;
	private Color lastColor = new Color(0, 0, 0, 0);

	/** Binds the target {@link Graphics2D} for the next {@link #beginChart}/{@link #endChart} pass. */
	AWTChartPainter attach(final Graphics2D graphics) {
		this.g2 = graphics;
		return this;
	}

	@Override
	public void beginChart(final int width, final int height) {
		if (g2 == null) return;
		savedTransform = g2.getTransform();
		savedClip = g2.getClip();
		savedStroke = g2.getStroke();
		savedPaint = g2.getPaint();
		savedFont = g2.getFont();
		g2.clipRect(0, 0, Math.max(1, width), Math.max(1, height));
	}

	@Override
	public void endChart() {
		if (g2 != null) {
			g2.setTransform(savedTransform);
			g2.setClip(savedClip);
			g2.setStroke(savedStroke);
			g2.setPaint(savedPaint);
			g2.setFont(savedFont);
		}
		g2 = null;
		savedTransform = null;
		savedClip = null;
		savedStroke = null;
		savedPaint = null;
		savedFont = null;
	}

	@Override
	public void addTriangle(final float x0, final float y0, final int rgba0, final float x1, final float y1,
			final int rgba1, final float x2, final float y2, final int rgba2, final int zLayer) {
		if (g2 == null) return;
		if (((rgba0 >>> 24) & 0xFF) == 0 && ((rgba1 >>> 24) & 0xFF) == 0 && ((rgba2 >>> 24) & 0xFF) == 0) return;

		pathScratch.reset();
		pathScratch.moveTo(x0, y0);
		pathScratch.lineTo(x1, y1);
		pathScratch.lineTo(x2, y2);
		pathScratch.closePath();

		if (rgba0 == rgba1 && rgba1 == rgba2) {
			g2.setColor(toAwtColor(rgba0));
		} else if (rgba1 == rgba2) {
			g2.setPaint(new GradientPaint(x0, y0, toAwtColor(rgba0), (x1 + x2) * 0.5f, (y1 + y2) * 0.5f,
					toAwtColor(rgba1)));
		} else if (rgba0 == rgba2) {
			g2.setPaint(new GradientPaint(x1, y1, toAwtColor(rgba1), (x0 + x2) * 0.5f, (y0 + y2) * 0.5f,
					toAwtColor(rgba0)));
		} else if (rgba0 == rgba1) {
			g2.setPaint(new GradientPaint(x2, y2, toAwtColor(rgba2), (x0 + x1) * 0.5f, (y0 + y1) * 0.5f,
					toAwtColor(rgba0)));
		} else {
			g2.setPaint(new GradientPaint(x0, y0, toAwtColor(rgba0), x2, y2, toAwtColor(rgba2)));
		}
		g2.fill(pathScratch);
	}

	/**
	 * Overrides the default two-triangle decomposition to fill a single 4-vertex polygon so Java2D anti-aliasing never
	 * shows a faint diagonal seam across quads.
	 */
	@Override
	public void addQuad(final float x0, final float y0, final int rgba0, final float x1, final float y1,
			final int rgba1, final float x2, final float y2, final int rgba2, final float x3, final float y3,
			final int rgba3, final int zLayer) {
		if (g2 == null) return;
		if (((rgba0 >>> 24) & 0xFF) == 0 && ((rgba1 >>> 24) & 0xFF) == 0 && ((rgba2 >>> 24) & 0xFF) == 0
				&& ((rgba3 >>> 24) & 0xFF) == 0) {
			return;
		}

		pathScratch.reset();
		pathScratch.moveTo(x0, y0);
		pathScratch.lineTo(x1, y1);
		pathScratch.lineTo(x2, y2);
		pathScratch.lineTo(x3, y3);
		pathScratch.closePath();

		if (rgba0 == rgba1 && rgba1 == rgba2 && rgba2 == rgba3) {
			g2.setColor(toAwtColor(rgba0));
		} else if (rgba0 == rgba1 && rgba2 == rgba3) {
			g2.setPaint(new GradientPaint((x0 + x1) * 0.5f, (y0 + y1) * 0.5f, toAwtColor(rgba0), (x2 + x3) * 0.5f,
					(y2 + y3) * 0.5f, toAwtColor(rgba2)));
		} else if (rgba0 == rgba3 && rgba1 == rgba2) {
			g2.setPaint(new GradientPaint((x0 + x3) * 0.5f, (y0 + y3) * 0.5f, toAwtColor(rgba0), (x1 + x2) * 0.5f,
					(y1 + y2) * 0.5f, toAwtColor(rgba1)));
		} else {
			g2.setPaint(new GradientPaint(x0, y0, toAwtColor(rgba0), x2, y2, toAwtColor(rgba2)));
		}
		g2.fill(pathScratch);
	}

	@Override
	public void fillRectMesh(final float x, final float y, final float w, final float h, final int topRgba,
			final int bottomRgba, final int zLayer) {
		if (g2 == null || w <= 0f || h <= 0f) return;
		if (((topRgba >>> 24) & 0xFF) == 0 && ((bottomRgba >>> 24) & 0xFF) == 0) return;
		rectScratch.setFrame(x, y, w, h);
		if (topRgba == bottomRgba) {
			g2.setColor(toAwtColor(topRgba));
		} else {
			g2.setPaint(new GradientPaint(x, y, toAwtColor(topRgba), x, y + h, toAwtColor(bottomRgba)));
		}
		g2.fill(rectScratch);
	}

	@Override
	public void drawLine(final float x0, final float y0, final float x1, final float y1, final float widthPx,
			final int rgba, final int lineStyle, final boolean roundCaps) {
		if (g2 == null || widthPx <= 0f || ((rgba >>> 24) & 0xFF) == 0) return;
		if (!Float.isFinite(x0) || !Float.isFinite(y0) || !Float.isFinite(x1) || !Float.isFinite(y1)) return;
		g2.setColor(toAwtColor(rgba));
		g2.setStroke(resolveStroke(widthPx, lineStyle, roundCaps));
		lineScratch.setLine(x0, y0, x1, y1);
		g2.draw(lineScratch);
	}

	@Override
	public void drawPolyline(final float[] xyPairs, final int pointCount, final boolean closed, final float widthPx,
			final int rgba, final int lineStyle, final boolean roundCapsAndJoins) {
		if (g2 == null || xyPairs == null || pointCount < 2 || widthPx <= 0f || ((rgba >>> 24) & 0xFF) == 0) return;

		pathScratch.reset();
		int valid = 0;
		for (int i = 0; i < pointCount; i++) {
			final float x = xyPairs[i * 2];
			final float y = xyPairs[i * 2 + 1];
			if (!Float.isFinite(x) || !Float.isFinite(y)) continue;
			if (valid == 0) pathScratch.moveTo(x, y);
			else pathScratch.lineTo(x, y);
			valid++;
		}
		if (valid < 2) return;
		if (closed && valid >= 3) pathScratch.closePath();

		g2.setColor(toAwtColor(rgba));
		g2.setStroke(resolveStroke(widthPx, lineStyle, roundCapsAndJoins));
		g2.draw(pathScratch);
	}

	@Override
	public void drawRectSdf(final float cx, final float cy, final float halfW, final float halfH,
			final float cornerRadius, final int fillRgba, final float borderWidthPx, final int borderRgba) {
		if (g2 == null || halfW <= 0f || halfH <= 0f) return;
		final int fillA = (fillRgba >>> 24) & 0xFF;
		final int borderA = borderWidthPx > 0f ? ((borderRgba >>> 24) & 0xFF) : 0;
		if (fillA == 0 && borderA == 0) return;

		final float x = cx - halfW;
		final float y = cy - halfH;
		final float w = halfW * 2f;
		final float h = halfH * 2f;
		final float r = Math.min(Math.max(0f, cornerRadius), Math.min(halfW, halfH));
		final Shape shape;
		if (r > 0.05f) {
			roundRectScratch.setRoundRect(x, y, w, h, r * 2f, r * 2f);
			shape = roundRectScratch;
		} else {
			rectScratch.setFrame(x, y, w, h);
			shape = rectScratch;
		}

		if (fillA > 0) {
			g2.setColor(toAwtColor(fillRgba));
			g2.fill(shape);
		}
		if (borderA > 0) {
			g2.setColor(toAwtColor(borderRgba));
			g2.setStroke(resolveStroke(borderWidthPx, LINE_SOLID, true));
			g2.draw(shape);
		}
	}

	@Override
	public void drawEllipseSdf(final float cx, final float cy, final float radiusX, final float radiusY,
			final int fillRgba, final float borderWidthPx, final int borderRgba) {
		if (g2 == null || radiusX <= 0f || radiusY <= 0f) return;
		final int fillA = (fillRgba >>> 24) & 0xFF;
		final int borderA = borderWidthPx > 0f ? ((borderRgba >>> 24) & 0xFF) : 0;
		if (fillA == 0 && borderA == 0) return;

		ellipseScratch.setFrame(cx - radiusX, cy - radiusY, radiusX * 2f, radiusY * 2f);
		if (fillA > 0) {
			g2.setColor(toAwtColor(fillRgba));
			g2.fill(ellipseScratch);
		}
		if (borderA > 0) {
			g2.setColor(toAwtColor(borderRgba));
			g2.setStroke(resolveStroke(borderWidthPx, LINE_SOLID, true));
			g2.draw(ellipseScratch);
		}
	}

	@Override
	public void drawText(final String text, final float x, final float y, final float anchorX, final float anchorY,
			final float angleDeg, final String fontFamily, final int fontStyle, final float fontSizePt,
			final int rgba) {
		if (g2 == null || text == null || text.isEmpty() || ((rgba >>> 24) & 0xFF) == 0) return;

		final Font font = resolveFont(fontFamily, fontStyle, fontSizePt);
		final FontRenderContext frc = g2.getFontRenderContext();
		final Rectangle2D bounds = font.getStringBounds(text, frc);
		final LineMetrics lm = font.getLineMetrics(text, frc);
		final float textW = (float) bounds.getWidth();
		final float ascent = lm.getAscent();
		final float lineH = Math.max(1f, ascent + lm.getDescent());

		final float bx = -anchorX * textW;
		final float by = -(1f - anchorY) * lineH + ascent;

		g2.setFont(font);
		g2.setColor(toAwtColor(rgba));
		if (Math.abs(angleDeg) > 1e-4f) {
			final AffineTransform prev = g2.getTransform();
			g2.translate(x, y);
			// IChartPainter defines +angleDeg as counter-clockwise; Java2D (+Y down) rotates clockwise for +radians.
			g2.rotate(Math.toRadians(-angleDeg));
			g2.drawString(text, bx, by);
			g2.setTransform(prev);
		} else {
			g2.drawString(text, x + bx, y + by);
		}
	}

	@Override
	public float measureTextWidth(final String text, final String fontFamily, final int fontStyle,
			final float fontSizePt) {
		if (text == null || text.isEmpty() || fontSizePt <= 0f) return 0f;
		final Font font = resolveFont(fontFamily, fontStyle, fontSizePt);
		final FontRenderContext frc = g2 != null ? g2.getFontRenderContext() : FALLBACK_FRC;
		return (float) font.getStringBounds(text, frc).getWidth();
	}

	@Override
	public float measureTextHeight(final String fontFamily, final int fontStyle, final float fontSizePt) {
		if (fontSizePt <= 0f) return 0f;
		final Font font = resolveFont(fontFamily, fontStyle, fontSizePt);
		final FontRenderContext frc = g2 != null ? g2.getFontRenderContext() : FALLBACK_FRC;
		final LineMetrics lm = font.getLineMetrics("Ag09", frc);
		return Math.max(fontSizePt, lm.getAscent() + lm.getDescent());
	}

	private Color toAwtColor(final int rgba) {
		if (rgba == lastRgba) return lastColor;
		lastRgba = rgba;
		lastColor = new Color(rgba & 0xFF, (rgba >>> 8) & 0xFF, (rgba >>> 16) & 0xFF, (rgba >>> 24) & 0xFF);
		return lastColor;
	}

	private static Font resolveFont(final String fontFamily, final int fontStyle, final float fontSizePt) {
		final String family = (fontFamily == null || fontFamily.isBlank() || "Default".equalsIgnoreCase(fontFamily))
				? Font.SANS_SERIF : fontFamily.trim();
		final int awtStyle = ((fontStyle & FONT_BOLD) != 0 ? Font.BOLD : 0)
				| ((fontStyle & FONT_ITALIC) != 0 ? Font.ITALIC : 0);
		final float clampedPt = Math.max(1f, fontSizePt);
		final int sizeTenths = Math.round(clampedPt * 10f);
		return FONT_CACHE.computeIfAbsent(new FontCacheKey(family, awtStyle, sizeTenths),
				k -> new Font(k.family(), k.awtStyle(), 1).deriveFont(k.sizeTenths() * 0.1f));
	}

	private static BasicStroke resolveStroke(final float widthPx, final int lineStyle, final boolean roundCaps) {
		final float w = Math.max(0.25f, widthPx);
		final int keyW = Math.round(w * 100f);
		return STROKE_CACHE.computeIfAbsent(new StrokeCacheKey(keyW, lineStyle, roundCaps), k -> {
			final float sw = k.widthHundredths() * 0.01f;
			final int cap = k.roundCaps() ? BasicStroke.CAP_ROUND : BasicStroke.CAP_BUTT;
			final int join = k.roundCaps() ? BasicStroke.JOIN_ROUND : BasicStroke.JOIN_MITER;
			return switch (k.lineStyle()) {
				case LINE_DASHED -> new BasicStroke(sw, cap, join, 10f,
						new float[] { Math.max(4f, sw * 4f), Math.max(3f, sw * 2.5f) }, 0f);
				case LINE_DOTTED -> new BasicStroke(sw, BasicStroke.CAP_ROUND, join, 10f,
						new float[] { Math.max(1f, sw), Math.max(2.5f, sw * 2.2f) }, 0f);
				default -> new BasicStroke(sw, cap, join);
			};
		});
	}
}
