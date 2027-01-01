/*******************************************************************************************************
 *
 * GL4ChartPainter.java, in gama.ui.display.opengl4, is part of the source code of the GAMA modeling and simulation
 * platform (v.2025-03).
 *
 * (c) 2007-2026 UMI 209 UMMISCO IRD/SU & Partners (IRIT, MIAT, ESPACE-DEV, CTU)
 *
 * Visit https://github.com/gama-platform/gama for license information and contacts.
 *
 ********************************************************************************************************/
package gama.ui.display.opengl4.producer;

import java.awt.Font;
import java.awt.font.FontRenderContext;
import java.awt.font.GlyphVector;
import java.awt.font.LineMetrics;
import java.awt.geom.AffineTransform;
import java.awt.geom.Rectangle2D;
import java.io.InputStream;
import java.util.Locale;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

import gama.api.ui.displays.IChartPainter;
import gama.api.ui.layers.ILayer;
import gama.api.ui.layers.LayerCoordinates;
import gama.ui.display.opengl4.gpu.VertexLayouts;
import gama.ui.display.opengl4.protocol.LayerPacket;
import gama.ui.display.opengl4.renderer.passes.TextPass;

/**
 * Zero-allocation OpenGL 4.1 {@link IChartPainter} encoding 2D vector chart primitives directly into the active
 * {@link LayerBuilder}.
 *
 * <p>
 * Supports both {@code coordinates: #screen} chart layers (1:1 logical pixels rendered post-composite by
 * {@code OverlayPass}) and {@code coordinates: #world} chart layers (scaled onto {@code [0..envW] x [0..-envH]} with
 * progressive sub-layer depth bias and perspective SDF text so charts embed cleanly inside 3D scenes).
 * </p>
 */
public final class GL4ChartPainter implements IChartPainter {

	private static final float RASTER_PX = 48f;
	private static final float INV_RASTER_PX = 1f / RASTER_PX;
	private static final FontRenderContext METRICS_FRC = new FontRenderContext(new AffineTransform(), true, true);
	private static final double DUP_EPS_SQ = 1e-8;

	private static final long OPAQUE_CHART_MESH_KEY = LayerBuilder.meshBucketKey(0, false, false, false, false, false);
	private static final long TRANS_CHART_MESH_KEY = LayerBuilder.meshBucketKey(0, true, false, false, false, false);

	// Shared thread-safe font & glyph-advance caches matching TextPass's bundled Poppins / JetBrainsMonoNL resolution.
	private static final Font[] POPPINS_FONTS = new Font[4];
	private static final Font[] JETBRAINS_FONTS = new Font[4];
	private static final boolean[] POPPINS_LOADED = new boolean[4];
	private static final boolean[] JETBRAINS_LOADED = new boolean[4];
	private static final Map<String, Font> SYSTEM_FONT_CACHE = new ConcurrentHashMap<>(32);
	private static final Map<GlyphMetricKey, Float> GLYPH_ADVANCE_CACHE = new ConcurrentHashMap<>(512);
	private static final Map<FontMetricKey, Float> LINE_HEIGHT_CACHE = new ConcurrentHashMap<>(64);

	private record GlyphMetricKey(String familyKey, int styleFlags, int codePoint) {}

	private record FontMetricKey(String familyKey, int styleFlags) {}

	private final GL4Graphics graphics;

	private LayerBuilder builder;
	private boolean screenLayer = true;
	private float scaleX = 1f;
	private float scaleY = 1f;
	private float minScale = 1f;
	private float worldTextPpmu = 1f;
	private float worldMaxDim = 1f;
	private int worldPrimSeq = 0;

	// Scratch buffer for deduplicating consecutive polyline points without per-series allocations.
	private float[] dedupX = new float[256];
	private float[] dedupY = new float[256];

	public GL4ChartPainter(final GL4Graphics graphics) {
		this.graphics = graphics;
	}

	@Override
	public void beginChart(final int width, final int height) {
		builder = graphics.getCurrentBuilder();
		final ILayer layer = graphics.getCurrentLayer();
		screenLayer = layer == null || layer.getData().getCoordinates() == LayerCoordinates.SCREEN;
		final int safeW = Math.max(1, width);
		final int safeH = Math.max(1, height);
		worldPrimSeq = 0;
		if (screenLayer) {
			scaleX = 1f;
			scaleY = 1f;
			minScale = 1f;
			worldTextPpmu = 1f;
			worldMaxDim = 1f;
		} else {
			final float envW = (float) graphics.getEnvWidth();
			final float envH = (float) graphics.getEnvHeight();
			scaleX = envW > 0f ? envW / safeW : 1f;
			scaleY = envH > 0f ? envH / safeH : 1f;
			minScale = Math.min(scaleX, scaleY);
			final int viewW = graphics.getViewWidth();
			final int viewH = graphics.getViewHeight();
			worldTextPpmu = (envW > 0f && envH > 0f && viewW > 0 && viewH > 0)
					? Math.min(viewW / envW, viewH / envH) : 1f;
			worldMaxDim = (float) Math.max(1.0, graphics.getMaxEnvDim());
		}
	}

	/**
	 * Monotonically increasing bounded world-space Z bias ({@code [0, 0.025 * maxDim)}) preserving painter's-algorithm
	 * draw order across opaque and translucent primitives (e.g. translucent {@code onchart} legend cards or IQR boxes
	 * beneath their own opaque swatches/medians) with steps exceeding 24-bit depth-buffer quantization.
	 */
	private float nextWorldZ() {
		if (screenLayer) return 0f;
		final int seq = ++worldPrimSeq;
		return worldMaxDim * 0.025f * (seq / (seq + 350f));
	}

	@Override
	public void endChart() {
		builder = null;
	}

	@Override
	public void addTriangle(final float x0, final float y0, final int rgba0, final float x1, final float y1,
			final int rgba1, final float x2, final float y2, final int rgba2, final int zLayer) {
		final LayerBuilder b = builder;
		if (b == null) return;
		final int a0 = (rgba0 >>> 24) & 0xFF;
		final int a1 = (rgba1 >>> 24) & 0xFF;
		final int a2 = (rgba2 >>> 24) & 0xFF;
		if (a0 == 0 && a1 == 0 && a2 == 0) return;

		final boolean transparent = a0 < 255 || a1 < 255 || a2 < 255;
		final long key = transparent ? TRANS_CHART_MESH_KEY : OPAQUE_CHART_MESH_KEY;

		final float gx0 = x0 * scaleX;
		final float gy0 = -y0 * scaleY;
		final float gx1 = x1 * scaleX;
		final float gy1 = -y1 * scaleY;
		final float gx2 = x2 * scaleX;
		final float gy2 = -y2 * scaleY;
		final float gz = nextWorldZ();

		final float cross = (gx1 - gx0) * (gy2 - gy0) - (gy1 - gy0) * (gx2 - gx0);
		if (Math.abs(cross) <= 1e-10f) return;

		final int i0 = b.addMeshVertex(key, gx0, gy0, gz, 0f, 0f, 1f, rgba0, 0f, 0f, 0);
		final int i1 = b.addMeshVertex(key, gx1, gy1, gz, 0f, 0f, 1f, rgba1, 0f, 0f, 0);
		final int i2 = b.addMeshVertex(key, gx2, gy2, gz, 0f, 0f, 1f, rgba2, 0f, 0f, 0);
		// Enforce CCW winding in OpenGL (X, -Y) coordinates so world-space back-face culling never drops chart fills.
		if (cross > 0f) {
			b.addMeshTriangle(key, i0, i1, i2);
		} else {
			b.addMeshTriangle(key, i0, i2, i1);
		}
	}

	@Override
	public void drawLine(final float x0, final float y0, final float x1, final float y1, final float widthPx,
			final int rgba, final int lineStyle, final boolean roundCaps) {
		final LayerBuilder b = builder;
		if (b == null || widthPx <= 0f || ((rgba >>> 24) & 0xFF) == 0) return;

		final float ax = x0 * scaleX;
		final float ay = -y0 * scaleY;
		final float bx = x1 * scaleX;
		final float by = -y1 * scaleY;
		final float dx = bx - ax;
		final float dy = by - ay;
		if (dx * dx + dy * dy <= DUP_EPS_SQ && !roundCaps) return;

		final float gz = nextWorldZ();
		final boolean transparent = ((rgba >>> 24) & 0xFF) < 255;
		final int cap = roundCaps ? VertexLayouts.POLYLINE_CAP_ROUND : VertexLayouts.POLYLINE_CAP_FLAT;
		final int style = mapLineStyle(lineStyle);
		b.addPolylineSegment(transparent, false, ax, ay, gz, ax, ay, gz, bx, by, gz, bx, by, gz, rgba, widthPx, 0f, cap,
				VertexLayouts.POLYLINE_JOIN_MITER, style, false, false, 0);
	}

	@Override
	public void drawPolyline(final float[] xyPairs, final int pointCount, final boolean closed, final float widthPx,
			final int rgba, final int lineStyle, final boolean roundCapsAndJoins) {
		final LayerBuilder b = builder;
		if (b == null || xyPairs == null || pointCount < 2 || widthPx <= 0f || ((rgba >>> 24) & 0xFF) == 0) return;

		ensureDedupCapacity(pointCount + 1);
		int n = 0;
		for (int i = 0; i < pointCount; i++) {
			final float gx = xyPairs[i * 2] * scaleX;
			final float gy = -xyPairs[i * 2 + 1] * scaleY;
			if (!Float.isFinite(gx) || !Float.isFinite(gy)) continue;
			if (n > 0) {
				final float dx = gx - dedupX[n - 1];
				final float dy = gy - dedupY[n - 1];
				if (dx * dx + dy * dy <= DUP_EPS_SQ) continue;
			}
			dedupX[n] = gx;
			dedupY[n] = gy;
			n++;
		}
		if (closed && n >= 3) {
			final float dx = dedupX[0] - dedupX[n - 1];
			final float dy = dedupY[0] - dedupY[n - 1];
			if (dx * dx + dy * dy <= DUP_EPS_SQ) {
				n--;
			}
		}
		if (n < 2) {
			if (n == 1 && roundCapsAndJoins) {
				final float x = dedupX[0];
				final float y = dedupY[0];
				final float gz = nextWorldZ();
				b.addPolylineSegment(((rgba >>> 24) & 0xFF) < 255, false, x, y, gz, x, y, gz, x, y, gz, x, y, gz, rgba,
						widthPx, 0f, VertexLayouts.POLYLINE_CAP_ROUND, VertexLayouts.POLYLINE_JOIN_ROUND,
						mapLineStyle(lineStyle), false, false, 0);
			}
			return;
		}

		final boolean isClosed = closed && n >= 3;
		final int segCount = isClosed ? n : n - 1;
		final boolean transparent = ((rgba >>> 24) & 0xFF) < 255;
		final int cap = roundCapsAndJoins ? VertexLayouts.POLYLINE_CAP_ROUND : VertexLayouts.POLYLINE_CAP_FLAT;
		final int join = roundCapsAndJoins ? VertexLayouts.POLYLINE_JOIN_ROUND : VertexLayouts.POLYLINE_JOIN_MITER;
		final int style = mapLineStyle(lineStyle);
		final float gz = nextWorldZ();

		float dist = 0f;
		for (int i = 0; i < segCount; i++) {
			final int idxA = i;
			final int idxB = (i + 1) % n;
			final float ax = dedupX[idxA];
			final float ay = dedupY[idxA];
			final float bx = dedupX[idxB];
			final float by = dedupY[idxB];

			final boolean hasPrev = isClosed || i > 0;
			final boolean hasNext = isClosed || (i + 1 < segCount);
			final int idxPrev = isClosed ? (i - 1 + n) % n : Math.max(0, i - 1);
			final int idxNext = isClosed ? (i + 2) % n : Math.min(n - 1, i + 2);

			final float px = hasPrev ? dedupX[idxPrev] : ax;
			final float py = hasPrev ? dedupY[idxPrev] : ay;
			final float nx = hasNext ? dedupX[idxNext] : bx;
			final float ny = hasNext ? dedupY[idxNext] : by;

			b.addPolylineSegment(transparent, false, px, py, gz, ax, ay, gz, bx, by, gz, nx, ny, gz, rgba, widthPx,
					dist, cap, join, style, hasPrev, hasNext, 0);

			final float dx = bx - ax;
			final float dy = by - ay;
			dist += (float) Math.sqrt(dx * dx + dy * dy);
		}
	}

	@Override
	public void drawRectSdf(final float cx, final float cy, final float halfW, final float halfH,
			final float cornerRadius, final int fillRgba, final float borderWidthPx, final int borderRgba) {
		emitSdf(false, cx, cy, halfW, halfH, Math.max(0f, cornerRadius), fillRgba, borderWidthPx, borderRgba);
	}

	@Override
	public void drawEllipseSdf(final float cx, final float cy, final float radiusX, final float radiusY,
			final int fillRgba, final float borderWidthPx, final int borderRgba) {
		emitSdf(true, cx, cy, radiusX, radiusY, 0f, fillRgba, borderWidthPx, borderRgba);
	}

	private void emitSdf(final boolean ellipse, final float cx, final float cy, final float halfW, final float halfH,
			final float cornerRadius, final int fillRgba, final float borderWidthPx, final int borderRgba) {
		final LayerBuilder b = builder;
		if (b == null || halfW <= 0f || halfH <= 0f) return;

		final int fillA = (fillRgba >>> 24) & 0xFF;
		final int borderA = borderWidthPx > 0f ? ((borderRgba >>> 24) & 0xFF) : 0;
		final boolean hasFill = fillA > 0;
		final boolean hasBorder = borderA > 0;
		if (!hasFill && !hasBorder) return;

		int flags = 0;
		if (ellipse) flags |= VertexLayouts.SDF_FLAG_CIRCLE;
		if (hasFill) flags |= VertexLayouts.SDF_FLAG_FILLED;
		if (hasBorder) flags |= VertexLayouts.SDF_FLAG_BORDER;

		final boolean transparent = (hasFill && fillA < 255) || (hasBorder && borderA < 255);
		final float gz = nextWorldZ();
		b.addSdf2D(transparent, cx * scaleX, -cy * scaleY, gz, halfW * scaleX, halfH * scaleY,
				cornerRadius * minScale, hasBorder ? borderWidthPx : 0f, 0f, hasFill ? fillRgba : 0,
				hasBorder ? borderRgba : 0, 0, flags, 0);
	}

	@Override
	public void drawText(final String text, final float x, final float y, final float anchorX, final float anchorY,
			final float angleDeg, final String fontFamily, final int fontStyle, final float fontSizePt,
			final int rgba) {
		final LayerBuilder b = builder;
		if (b == null || text == null || text.isEmpty() || ((rgba >>> 24) & 0xFF) == 0) return;

		final String resolvedFamily = resolvePreferredChartFamily(fontFamily);
		final int styleFlags = ((fontStyle & FONT_BOLD) != 0 ? LayerPacket.FontSpec.STYLE_BOLD : 0)
				| ((fontStyle & FONT_ITALIC) != 0 ? LayerPacket.FontSpec.STYLE_ITALIC : 0);

		if (screenLayer) {
			final LayerPacket.FontSpec spec = new LayerPacket.FontSpec(resolvedFamily, styleFlags,
					Math.max(1f, fontSizePt));
			// TextPass.renderScreenTexts rotates in top-down (+Y-down) coordinates; negate angleDeg for CCW semantics.
			b.addText(new LayerPacket.TextCommand(text, x, y, 0f, anchorX, anchorY, -angleDeg, 0f, 0f, 1f, spec, rgba,
					0, 0f, 0f, false, false, false, 0, 0));
		} else {
			final float effectivePt = Math.max(1f, fontSizePt * scaleY * worldTextPpmu);
			final LayerPacket.FontSpec spec = new LayerPacket.FontSpec(resolvedFamily, styleFlags, effectivePt);
			final float gz = nextWorldZ();
			b.addText(new LayerPacket.TextCommand(text, x * scaleX, -y * scaleY, gz, anchorX, anchorY, angleDeg, 0f, 0f,
					1f, spec, rgba, 0, 0f, 0f, true, false, false, 0, 0));
		}
	}

	@Override
	public float measureTextWidth(final String text, final String fontFamily, final int fontStyle,
			final float fontSizePt) {
		if (text == null || text.isEmpty() || fontSizePt <= 0f) return 0f;
		final String resolvedFamily = resolvePreferredChartFamily(fontFamily);
		final int styleFlags = ((fontStyle & FONT_BOLD) != 0 ? LayerPacket.FontSpec.STYLE_BOLD : 0)
				| ((fontStyle & FONT_ITALIC) != 0 ? LayerPacket.FontSpec.STYLE_ITALIC : 0);
		final String familyKey = normalizeFamilyKey(resolvedFamily);

		float totalEm = 0f;
		for (int i = 0; i < text.length();) {
			final int cp = text.codePointAt(i);
			i += Character.charCount(cp);
			final GlyphMetricKey key = new GlyphMetricKey(familyKey, styleFlags, cp);
			Float adv = GLYPH_ADVANCE_CACHE.get(key);
			if (adv == null) {
				final Font font = resolveGlyphFont(resolvedFamily, familyKey, styleFlags, cp);
				final GlyphVector gv = font.createGlyphVector(METRICS_FRC, Character.toChars(cp));
				final float advanceX = gv.getGlyphMetrics(0).getAdvanceX() * INV_RASTER_PX;
				final Rectangle2D vb = gv.getVisualBounds();
				final float rightInk = vb.getWidth() > 0.0 ? (float) ((vb.getX() + vb.getWidth()) * INV_RASTER_PX) : 0f;
				adv = Math.max(advanceX, rightInk * 0.98f);
				if (GLYPH_ADVANCE_CACHE.size() < 8192) {
					GLYPH_ADVANCE_CACHE.put(key, adv);
				}
			}
			totalEm += adv;
		}
		return totalEm * fontSizePt;
	}

	@Override
	public float measureTextHeight(final String fontFamily, final int fontStyle, final float fontSizePt) {
		if (fontSizePt <= 0f) return 0f;
		final String resolvedFamily = resolvePreferredChartFamily(fontFamily);
		final int styleFlags = ((fontStyle & FONT_BOLD) != 0 ? LayerPacket.FontSpec.STYLE_BOLD : 0)
				| ((fontStyle & FONT_ITALIC) != 0 ? LayerPacket.FontSpec.STYLE_ITALIC : 0);
		final String familyKey = normalizeFamilyKey(resolvedFamily);
		final FontMetricKey key = new FontMetricKey(familyKey, styleFlags);
		Float lineEm = LINE_HEIGHT_CACHE.get(key);
		if (lineEm == null) {
			final Font font = resolveBaseFont(resolvedFamily, familyKey, styleFlags).deriveFont(RASTER_PX);
			final LineMetrics lm = font.getLineMetrics("Ag09", METRICS_FRC);
			lineEm = Math.max(1.05f, (lm.getAscent() + lm.getDescent()) * INV_RASTER_PX);
			LINE_HEIGHT_CACHE.put(key, lineEm);
		}
		return lineEm * fontSizePt;
	}

	/**
	 * Maps generic Java logical sans-serif names ({@code "SansSerif"}, {@code "Default"}) to the bundled
	 * {@code Poppins} family so charts render with modern proportional typography while preserving explicit user fonts
	 * (such as {@code "Helvetica"}, {@code "Menlo"}, or {@code "JetBrainsMonoNL"}).
	 */
	private static String resolvePreferredChartFamily(final String rawFamily) {
		if (rawFamily == null) return "Poppins";
		final String trimmed = rawFamily.trim();
		if (trimmed.isEmpty() || "Default".equalsIgnoreCase(trimmed) || Font.SANS_SERIF.equalsIgnoreCase(trimmed)
				|| "Dialog".equalsIgnoreCase(trimmed)) {
			return "Poppins";
		}
		return trimmed;
	}

	private static String normalizeFamilyKey(final String resolvedFamily) {
		final String lower = resolvedFamily.trim().toLowerCase(Locale.ROOT);
		if (lower.startsWith("poppins")) return "poppins";
		if (lower.startsWith("jetbrainsmononl")) return "jetbrainsmononl";
		return lower;
	}

	private static Font resolveGlyphFont(final String rawFamily, final String familyKey, final int styleFlags,
			final int codePoint) {
		final Font primary = resolveBaseFont(rawFamily, familyKey, styleFlags).deriveFont(RASTER_PX);
		if (primary.canDisplay(codePoint)) return primary;
		final Font bundled = loadBundledFont(false, styleFlags).deriveFont(RASTER_PX);
		if (bundled.canDisplay(codePoint)) return bundled;
		final int awtStyle = ((styleFlags & LayerPacket.FontSpec.STYLE_BOLD) != 0 ? Font.BOLD : 0)
				| ((styleFlags & LayerPacket.FontSpec.STYLE_ITALIC) != 0 ? Font.ITALIC : 0);
		return new Font(Font.SANS_SERIF, awtStyle, (int) RASTER_PX);
	}

	private static Font resolveBaseFont(final String rawFamily, final String familyKey, final int styleFlags) {
		if ("poppins".equals(familyKey)) return loadBundledFont(false, styleFlags);
		if ("jetbrainsmononl".equals(familyKey)) return loadBundledFont(true, styleFlags);
		final String cacheKey = familyKey + "#" + styleFlags;
		final Font cached = SYSTEM_FONT_CACHE.get(cacheKey);
		if (cached != null) return cached;

		final int awtStyle = ((styleFlags & LayerPacket.FontSpec.STYLE_BOLD) != 0 ? Font.BOLD : 0)
				| ((styleFlags & LayerPacket.FontSpec.STYLE_ITALIC) != 0 ? Font.ITALIC : 0);
		Font candidate = new Font(rawFamily, awtStyle, 1);
		if ("Dialog".equalsIgnoreCase(candidate.getFamily()) && !"dialog".equals(familyKey)) {
			final boolean wantsMono = familyKey.contains("mono") || familyKey.contains("courier")
					|| familyKey.contains("consolas") || familyKey.contains("code");
			candidate = loadBundledFont(wantsMono, styleFlags);
		}
		SYSTEM_FONT_CACHE.put(cacheKey, candidate);
		return candidate;
	}

	private static synchronized Font loadBundledFont(final boolean monospace, final int styleFlags) {
		final int idx = styleFlags & 3;
		final Font[] slots = monospace ? JETBRAINS_FONTS : POPPINS_FONTS;
		final boolean[] tried = monospace ? JETBRAINS_LOADED : POPPINS_LOADED;
		if (tried[idx] && slots[idx] != null) return slots[idx];
		tried[idx] = true;

		final boolean bold = (styleFlags & LayerPacket.FontSpec.STYLE_BOLD) != 0;
		final boolean italic = (styleFlags & LayerPacket.FontSpec.STYLE_ITALIC) != 0;
		final String base = monospace ? "JetBrainsMonoNL" : "Poppins";
		final String variant = bold && italic ? "BoldItalic" : bold ? "Bold" : italic ? "Italic" : "Regular";
		final String resourcePath = "/fonts/" + base + "-" + variant + ".ttf";
		try (InputStream is = TextPass.class.getResourceAsStream(resourcePath)) {
			if (is != null) {
				final Font loaded = Font.createFont(Font.TRUETYPE_FONT, is);
				slots[idx] = loaded;
				return loaded;
			}
		} catch (final Exception _) {
			// Fall back to standard logical font.
		}
		final int awtStyle = (bold ? Font.BOLD : 0) | (italic ? Font.ITALIC : 0);
		final Font fallback = new Font(monospace ? Font.MONOSPACED : Font.SANS_SERIF, awtStyle, 1);
		slots[idx] = fallback;
		return fallback;
	}

	private static int mapLineStyle(final int lineStyle) {
		return switch (lineStyle) {
			case LINE_DASHED -> VertexLayouts.POLYLINE_STYLE_DASHED;
			case LINE_DOTTED -> VertexLayouts.POLYLINE_STYLE_DOTTED;
			default -> VertexLayouts.POLYLINE_STYLE_SOLID;
		};
	}

	private void ensureDedupCapacity(final int needed) {
		if (needed <= dedupX.length) return;
		final int cap = Math.max(needed, dedupX.length * 2);
		dedupX = new float[cap];
		dedupY = new float[cap];
	}
}
