/*******************************************************************************************************
 *
 * NativeChartLayout.java, in gama.extension.charts, is part of the source code of the GAMA modeling and simulation
 * platform (v.2025-03).
 *
 * (c) 2007-2026 UMI 209 UMMISCO IRD/SU & Partners (IRIT, MIAT, ESPACE-DEV, CTU)
 *
 * Visit https://github.com/gama-platform/gama for license information and contacts.
 *
 ********************************************************************************************************/
package gama.extension.charts;

import java.util.ArrayList;
import java.util.List;

import org.apache.commons.lang3.StringUtils;

import gama.annotations.constants.IKeyword;
import gama.api.runtime.scope.IScope;
import gama.api.types.geometry.IPoint;
import gama.api.ui.displays.IChartPainter;

/**
 * Shared 2D layout engine computing outer chart margins, title placement, wrapped horizontal/vertical/floating
 * {@code onchart} legends, Cartesian axis chrome, and immutable hover-coordinate snapshots.
 */
final class NativeChartLayout {

	static final float OUTER_PAD = 10f;
	static final float TICK_LEN = 4.5f;
	static final float TICK_GAP = 4f;
	static final float LABEL_GAP = 6f;

	private NativeChartLayout() {}

	/** Immutable O(1) hover readout responder cached after each rendered chart revision. */
	@FunctionalInterface
	interface HoverTarget {
		void formatHover(int localX, int localY, StringBuilder sb);
	}

	/** Single legend entry extracted from active {@link ChartDataSeries}. */
	record LegendItem(String label, int colorRgba, boolean showLine, boolean showMarker, boolean fillMarker,
			String markerShape, boolean boxSwatch) {}

	/** Computed outer frame & inner plot rectangle after title and external legend reservation. */
	record ChromeBox(float contentX, float contentY, float contentW, float contentH, LegendBlock legend,
			String legendPos) {}

	/** Pre-measured legend arrangement ready to draw either outside {@code contentBox} or floating {@code onchart}. */
	static final class LegendBlock {
		final List<LegendItem> items;
		final float[] itemX;
		final float[] itemY;
		final float width;
		final float height;
		final float fontSize;
		final String fontFace;
		final int fontStyle;

		LegendBlock(final List<LegendItem> items, final float[] itemX, final float[] itemY, final float width,
				final float height, final String fontFace, final int fontStyle, final float fontSize) {
			this.items = items;
			this.itemX = itemX;
			this.itemY = itemY;
			this.width = width;
			this.height = height;
			this.fontFace = fontFace;
			this.fontStyle = fontStyle;
			this.fontSize = fontSize;
		}
	}

	/**
	 * Collects visible legend entries from {@code dataset}, honoring blank/nil suppression and series styles.
	 */
	static List<LegendItem> collectSeriesLegendItems(final IScope scope, final ChartDataSet dataset,
			final boolean defaultBoxSwatch) {
		final List<LegendItem> out = new ArrayList<>();
		if (dataset == null) return out;
		int idx = 0;
		for (final String id : dataset.getDataSeriesIds(scope)) {
			final ChartDataSeries serie = dataset.getDataSeries(scope, id);
			if (serie == null) continue;
			final Comparable<?> raw = serie.getSerieLegend(scope);
			final String label = raw == null ? "" : raw.toString();
			if (StringUtils.isNotBlank(label)) {
				final int rgba = NativeChartTheme.pack(serie.getMycolor(),
						NativeChartTheme.pack(ChartProperties.getDefaultSeriesColor(scope, idx)));
				final ChartDataSource src = serie.getMysource();
				final String style = serie.getStyle(scope);
				final boolean isBox = defaultBoxSwatch || IKeyword.BAR.equals(style) || IKeyword.AREA.equals(style)
						|| IKeyword.STACK.equals(style) || IKeyword.THREE_D.equals(style);
				final boolean showLine = !isBox && (src == null || src.showLine) && !IKeyword.DOT.equals(style);
				final boolean showMarker = !isBox && (IKeyword.DOT.equals(style) || (src != null && src.useMarker));
				final boolean fillMarker = src == null || src.fillMarker;
				final String mShape = NativeChartTheme.resolveMarkerShape(
						src != null ? src.getUniqueMarkerName() : null, serie.getSeriesIndex() >= 0 ? serie.getSeriesIndex() : idx);
				out.add(new LegendItem(label, rgba, showLine, showMarker, fillMarker, mShape, isBox));
			}
			idx++;
		}
		return out;
	}

	/**
	 * Draws the chart background card and optional title, measures any visible legend, reserves external legend space,
	 * and returns the remaining {@link ChromeBox} available for axes and plot data.
	 */
	static ChromeBox layoutAndDrawOuterChrome(final IChartPainter painter, final int width, final int height,
			final String title, final ChartProperties props, final List<LegendItem> legendItems,
			final String effectiveLegendPosition) {
		final int bgRgba = NativeChartTheme.pack(props.getBackgroundColor());
		if (NativeChartTheme.alpha(bgRgba) > 0) {
			painter.fillRectMesh(0f, 0f, width, height, bgRgba, bgRgba, NativeChartTheme.Z_BACKGROUND);
		}

		final boolean darkBg = NativeChartTheme.isDarkBackground(bgRgba);
		final int defaultText = darkBg ? IChartPainter.packRgba(241, 245, 249, 255)
				: IChartPainter.packRgba(44, 62, 80, 255);
		final int textRgba = NativeChartTheme.pack(props.getTextColor(), defaultText);

		float cx = OUTER_PAD;
		float cy = OUTER_PAD;
		float cw = Math.max(16f, width - 2f * OUTER_PAD);
		float ch = Math.max(16f, height - 2f * OUTER_PAD);

		if (props.isTitleVisible() && StringUtils.isNotBlank(title) && ch > 48f) {
			final String tFace = props.getTitleFontFace();
			final int tStyle = NativeChartTheme.toPainterFontStyle(props.getTitleFontStyle());
			final float tSize = Math.clamp(props.getTitleFontSize(), 8, 36);
			final float tHeight = painter.measureTextHeight(tFace, tStyle, tSize);
			painter.drawText(title, width * 0.5f, cy, 0.5f, 1.0f, 0f, tFace, tStyle, tSize, textRgba);
			final float consumed = tHeight + 6f;
			cy += consumed;
			ch = Math.max(16f, ch - consumed);
		}

		final String pos = effectiveLegendPosition == null ? IKeyword.DEFAULT : effectiveLegendPosition;
		final boolean hideLegend = legendItems == null || legendItems.isEmpty() || "none".equals(pos)
				|| "xaxis".equals(pos) || "yaxis".equals(pos);
		if (hideLegend) {
			return new ChromeBox(cx, cy, cw, ch, null, "none");
		}

		final boolean forceVertical = "vertical".equalsIgnoreCase(props.getLegendOrientation())
				|| IKeyword.LEFT.equals(pos) || IKeyword.RIGHT.equals(pos);
		final boolean onChart = "onchart".equals(pos);
		final float maxLegendW = onChart ? cw * 0.52f
				: (IKeyword.LEFT.equals(pos) || IKeyword.RIGHT.equals(pos) ? Math.min(cw * 0.34f, 200f) : cw);

		final LegendBlock block = measureLegend(painter, props, legendItems, !forceVertical, maxLegendW);
		if (block == null) {
			return new ChromeBox(cx, cy, cw, ch, null, "none");
		}

		if (!onChart) {
			switch (pos) {
				case IKeyword.TOP -> {
					if (block.height + 6f < ch * 0.45f) {
						drawLegendBlock(painter, block, cx + (cw - block.width) * 0.5f, cy, textRgba, bgRgba, false);
						cy += block.height + 6f;
						ch -= block.height + 6f;
					}
				}
				case IKeyword.LEFT -> {
					if (block.width + 8f < cw * 0.45f) {
						drawLegendBlock(painter, block, cx, cy + (ch - block.height) * 0.5f, textRgba, bgRgba, false);
						cx += block.width + 8f;
						cw -= block.width + 8f;
					}
				}
				case IKeyword.RIGHT -> {
					if (block.width + 8f < cw * 0.45f) {
						drawLegendBlock(painter, block, cx + cw - block.width, cy + (ch - block.height) * 0.5f,
								textRgba, bgRgba, false);
						cw -= block.width + 8f;
					}
				}
				default -> {
					// Default / bottom / legend
					if (block.height + 6f < ch * 0.45f) {
						drawLegendBlock(painter, block, cx + (cw - block.width) * 0.5f, cy + ch - block.height,
								textRgba, bgRgba, false);
						ch -= block.height + 6f;
					}
				}
			}
		}

		return new ChromeBox(cx, cy, Math.max(12f, cw), Math.max(12f, ch), onChart ? block : null, pos);
	}

	/**
	 * Draws a floating translucent {@code series_label_position: onchart} legend card anchored inside {@code plotArea}
	 * according to {@code props.getSeriesLabelAnchor()} ({@code {0,0} = bottom-left}, {@code {1,1} = top-right}).
	 */
	static void drawOnChartLegendIfPresent(final IChartPainter painter, final ChromeBox chrome,
			final ChartProperties props, final float plotX, final float plotY, final float plotW, final float plotH,
			final int textRgba, final int bgRgba) {
		if (chrome == null || chrome.legend() == null || !"onchart".equals(chrome.legendPos())) return;
		final LegendBlock block = chrome.legend();
		if (block.width > plotW * 0.92f || block.height > plotH * 0.92f) return;

		final IPoint anchor = props.getSeriesLabelAnchor();
		final float ax = anchor != null ? (float) Math.clamp(anchor.getX(), 0.0, 1.0) : 1f;
		final float ay = anchor != null ? (float) Math.clamp(anchor.getY(), 0.0, 1.0) : 1f;

		// Match JFreeChart XYTitleAnnotation convention while keeping the card strictly inside plotArea margins.
		final float pad = 8f;
		final float cardW = block.width + 12f;
		final float cardH = block.height + 8f;
		final float availW = Math.max(0f, plotW - cardW - 2f * pad);
		final float availH = Math.max(0f, plotH - cardH - 2f * pad);
		final float cardX = plotX + pad + ax * availW;
		final float cardY = plotY + pad + (1f - ay) * availH;

		drawLegendBlock(painter, block, cardX + 6f, cardY + 4f, textRgba, bgRgba, true);
	}

	private static LegendBlock measureLegend(final IChartPainter painter, final ChartProperties props,
			final List<LegendItem> items, final boolean horizontalFlow, final float maxW) {
		if (items.isEmpty()) return null;
		final String face = props.getLegendFontFace();
		final int style = NativeChartTheme.toPainterFontStyle(props.getLegendFontStyle());
		final float size = Math.clamp(props.getLegendFontSize(), 6, 24);
		final float rowH = Math.max(14f, painter.measureTextHeight(face, style, size) + 2f);
		final float swatchW = 16f;
		final float swatchGap = 5f;
		final float itemGapX = 14f;
		final float rowGapY = 3f;

		final int n = items.size();
		final float[] ix = new float[n];
		final float[] iy = new float[n];

		if (!horizontalFlow) {
			float maxRowW = 0f;
			for (int i = 0; i < n; i++) {
				final float tw = painter.measureTextWidth(items.get(i).label(), face, style, size);
				final float w = swatchW + swatchGap + tw;
				if (w > maxRowW) maxRowW = w;
				ix[i] = 0f;
				iy[i] = i * (rowH + rowGapY);
			}
			final float totalH = n * rowH + Math.max(0, n - 1) * rowGapY;
			return new LegendBlock(items, ix, iy, Math.min(maxW, maxRowW), totalH, face, style, size);
		}

		// Horizontal flow layout with multi-row centering when items exceed maxW.
		float curX = 0f;
		float curY = 0f;
		float usedMaxW = 0f;
		int rowStart = 0;
		for (int i = 0; i < n; i++) {
			final float tw = painter.measureTextWidth(items.get(i).label(), face, style, size);
			final float itemW = swatchW + swatchGap + tw;
			if (i > rowStart && curX + itemW > maxW) {
				final float rowW = curX - itemGapX;
				if (rowW > usedMaxW) usedMaxW = rowW;
				curX = 0f;
				curY += rowH + rowGapY;
				rowStart = i;
			}
			ix[i] = curX;
			iy[i] = curY;
			curX += itemW + itemGapX;
		}
		final float lastRowW = Math.max(0f, curX - itemGapX);
		if (lastRowW > usedMaxW) usedMaxW = lastRowW;

		// Center each wrapped row within usedMaxW for balanced modern alignment.
		int rStart = 0;
		while (rStart < n) {
			int rEnd = rStart + 1;
			while (rEnd < n && iy[rEnd] == iy[rStart]) rEnd++;
			final int last = rEnd - 1;
			final float lastTw = painter.measureTextWidth(items.get(last).label(), face, style, size);
			final float rW = ix[last] + swatchW + swatchGap + lastTw;
			final float shift = Math.max(0f, (usedMaxW - rW) * 0.5f);
			if (shift > 0.5f) {
				for (int k = rStart; k < rEnd; k++) ix[k] += shift;
			}
			rStart = rEnd;
		}

		return new LegendBlock(items, ix, iy, usedMaxW, curY + rowH, face, style, size);
	}

	private static void drawLegendBlock(final IChartPainter painter, final LegendBlock block, final float originX,
			final float originY, final int textRgba, final int bgRgba, final boolean drawCard) {
		final float rowH = Math.max(14f, painter.measureTextHeight(block.fontFace, block.fontStyle, block.fontSize) + 2f);
		if (drawCard) {
			final float cardW = block.width + 12f;
			final float cardH = block.height + 8f;
			painter.drawRectSdf(originX - 6f + cardW * 0.5f, originY - 4f + cardH * 0.5f, cardW * 0.5f, cardH * 0.5f,
					6f, NativeChartTheme.resolveCardBackground(bgRgba), 1f, NativeChartTheme.resolveCardBorder(bgRgba));
		}

		final float[] polyScratch = new float[8];
		final float swatchW = 16f;
		final float swatchGap = 5f;

		for (int i = 0; i < block.items.size(); i++) {
			final LegendItem item = block.items.get(i);
			final float x = originX + block.itemX[i];
			final float cy = originY + block.itemY[i] + rowH * 0.5f;

			if (item.boxSwatch()) {
				painter.drawRectSdf(x + swatchW * 0.5f, cy, 5.5f, 4.5f, 2f, item.colorRgba(), 0f, 0);
			} else {
				if (item.showLine()) {
					painter.drawRectSdf(x + swatchW * 0.5f, cy, swatchW * 0.5f, 1.25f, 1.25f, item.colorRgba(), 0f, 0);
				}
				if (item.showMarker()) {
					NativeChartTheme.drawMarker(painter, item.markerShape(), x + swatchW * 0.5f, cy, 3.4f,
							item.colorRgba(), item.fillMarker(), bgRgba, polyScratch);
				} else if (!item.showLine()) {
					painter.drawEllipseSdf(x + swatchW * 0.5f, cy, 4f, 4f, item.colorRgba(), 0f, 0);
				}
			}

			painter.drawText(item.label(), x + swatchW + swatchGap, cy, 0f, 0.5f, 0f, block.fontFace, block.fontStyle,
					block.fontSize, textRgba);
		}
	}

	/**
	 * Draws subtle Cartesian plot-area backdrop/gridlines, axis baselines, ticks, tick values, and axis titles.
	 */
	static void drawCartesianAxesAndGrid(final IChartPainter painter, final ChartProperties props, final float plotX,
			final float plotY, final float plotW, final float plotH, final boolean horizontal,
			final NativeChartScale.AxisScale domainScale, final List<NativeChartScale.Tick> domainTicks,
			final boolean showDomainGrid, final boolean showDomainValues, final String domainLabel,
			final NativeChartScale.AxisScale rangeScale, final List<NativeChartScale.Tick> rangeTicks,
			final boolean showRangeGrid, final boolean showRangeValues, final String rangeLabel,
			final float maxRangeTickW, final NativeChartScale.AxisScale range2Scale,
			final List<NativeChartScale.Tick> range2Ticks, final boolean showRange2Values, final String range2Label,
			final float maxRange2TickW, final int textRgba, final int bgRgba) {

		final int gridRgba = NativeChartTheme.resolveGridColor(props.getTickColor(), bgRgba);
		final int axisRgba = NativeChartTheme.resolveAxisLineColor(props.getAxesColor(), bgRgba);

		final String tickFace = props.getTickFontFace();
		final int tickStyle = NativeChartTheme.toPainterFontStyle(props.getTickFontStyle());
		final float tickSize = Math.clamp(props.getTickFontSize(), 6, 24);
		final float tickTextH = painter.measureTextHeight(tickFace, tickStyle, tickSize);

		final String lblFace = props.getLabelFontFace();
		final int lblStyle = NativeChartTheme.toPainterFontStyle(props.getLabelFontStyle());
		final float lblSize = Math.clamp(props.getLabelFontSize(), 6, 24);
		final float lblTextH = painter.measureTextHeight(lblFace, lblStyle, lblSize);

		final float plotRight = plotX + plotW;
		final float plotBottom = plotY + plotH;

		// Bottom axis ticks & vertical gridlines (domain when vertical, primary range when horizontal)
		final NativeChartScale.AxisScale bottomScale = horizontal ? rangeScale : domainScale;
		final List<NativeChartScale.Tick> bottomTicks = horizontal ? rangeTicks : domainTicks;
		final boolean bottomGrid = horizontal ? showRangeGrid : showDomainGrid;
		final boolean bottomVals = horizontal ? showRangeValues : showDomainValues;
		final String bottomLabel = horizontal ? rangeLabel : domainLabel;

		if (bottomScale != null && bottomTicks != null) {
			float lastLabelRight = Float.NEGATIVE_INFINITY;
			for (final NativeChartScale.Tick t : bottomTicks) {
				final float px = bottomScale.valueToPixel(t.value());
				if (px < plotX - 0.5f || px > plotRight + 0.5f) continue;
				if (bottomGrid && px > plotX + 1f && px < plotRight - 1f) {
					painter.drawLine(px, plotY, px, plotBottom, 1f, gridRgba, IChartPainter.LINE_SOLID, false);
				}
				if (bottomVals) {
					painter.drawLine(px, plotBottom, px, plotBottom + TICK_LEN, 1f, axisRgba, IChartPainter.LINE_SOLID,
							false);
					if (!t.label().isEmpty()) {
						final float lw = painter.measureTextWidth(t.label(), tickFace, tickStyle, tickSize);
						if (px - lw * 0.5f >= lastLabelRight + 4f) {
							painter.drawText(t.label(), px, plotBottom + TICK_LEN + TICK_GAP, 0.5f, 1.0f, 0f, tickFace,
									tickStyle, tickSize, textRgba);
							lastLabelRight = px + lw * 0.5f;
						}
					}
				}
			}
		}

		// Left axis ticks & horizontal gridlines (primary range when vertical, domain when horizontal)
		final NativeChartScale.AxisScale leftScale = horizontal ? domainScale : rangeScale;
		final List<NativeChartScale.Tick> leftTicks = horizontal ? domainTicks : rangeTicks;
		final boolean leftGrid = horizontal ? showDomainGrid : showRangeGrid;
		final boolean leftVals = horizontal ? showDomainValues : showRangeValues;
		final String leftLabel = horizontal ? domainLabel : rangeLabel;

		if (leftScale != null && leftTicks != null) {
			float lastLabelTop = Float.POSITIVE_INFINITY;
			for (final NativeChartScale.Tick t : leftTicks) {
				final float py = leftScale.valueToPixel(t.value());
				if (py < plotY - 0.5f || py > plotBottom + 0.5f) continue;
				if (leftGrid && py > plotY + 1f && py < plotBottom - 1f) {
					painter.drawLine(plotX, py, plotRight, py, 1f, gridRgba, IChartPainter.LINE_SOLID, false);
				}
				if (leftVals) {
					painter.drawLine(plotX - TICK_LEN, py, plotX, py, 1f, axisRgba, IChartPainter.LINE_SOLID, false);
					if (!t.label().isEmpty() && Math.abs(py - lastLabelTop) >= tickTextH * 0.85f) {
						painter.drawText(t.label(), plotX - TICK_LEN - TICK_GAP, py, 1.0f, 0.5f, 0f, tickFace,
								tickStyle, tickSize, textRgba);
						lastLabelTop = py;
					}
				}
			}
		}

		// Secondary Y2 axis (right side when vertical, top side when horizontal)
		if (range2Scale != null && range2Ticks != null) {
			if (!horizontal) {
				painter.drawLine(plotRight, plotY, plotRight, plotBottom, 1.15f, axisRgba, IChartPainter.LINE_SOLID,
						false);
				if (showRange2Values) {
					for (final NativeChartScale.Tick t : range2Ticks) {
						final float py = range2Scale.valueToPixel(t.value());
						if (py < plotY - 0.5f || py > plotBottom + 0.5f) continue;
						painter.drawLine(plotRight, py, plotRight + TICK_LEN, py, 1f, axisRgba,
								IChartPainter.LINE_SOLID, false);
						if (!t.label().isEmpty()) {
							painter.drawText(t.label(), plotRight + TICK_LEN + TICK_GAP, py, 0f, 0.5f, 0f, tickFace,
									tickStyle, tickSize, textRgba);
						}
					}
				}
			}
		}

		// Primary L-frame baselines (or subtle closed box top/right border)
		final int subtleBorder = NativeChartTheme.multiplyAlpha(gridRgba, 0.85f);
		painter.drawLine(plotX, plotY, plotRight, plotY, 1f, subtleBorder, IChartPainter.LINE_SOLID, false);
		if (range2Scale == null || horizontal) {
			painter.drawLine(plotRight, plotY, plotRight, plotBottom, 1f, subtleBorder, IChartPainter.LINE_SOLID,
					false);
		}
		painter.drawLine(plotX, plotY, plotX, plotBottom, 1.15f, axisRgba, IChartPainter.LINE_SOLID, false);
		painter.drawLine(plotX, plotBottom, plotRight, plotBottom, 1.15f, axisRgba, IChartPainter.LINE_SOLID, false);

		// Zero reference line inside plot when range straddles negative and positive values
		if (rangeScale != null && !rangeScale.logScale && rangeScale.min < 0.0 && rangeScale.max > 0.0) {
			final float pZero = rangeScale.valueToPixel(0.0);
			final int zeroRgba = NativeChartTheme.multiplyAlpha(axisRgba, 0.55f);
			if (horizontal) {
				painter.drawLine(pZero, plotY, pZero, plotBottom, 1f, zeroRgba, IChartPainter.LINE_DASHED, false);
			} else {
				painter.drawLine(plotX, pZero, plotRight, pZero, 1f, zeroRgba, IChartPainter.LINE_DASHED, false);
			}
		}

		// Axis titles
		if (StringUtils.isNotBlank(bottomLabel)) {
			final float yTitle = plotBottom + (bottomVals ? TICK_LEN + TICK_GAP + tickTextH + LABEL_GAP : LABEL_GAP);
			painter.drawText(bottomLabel, plotX + plotW * 0.5f, yTitle, 0.5f, 1.0f, 0f, lblFace, lblStyle, lblSize,
					textRgba);
		}
		if (StringUtils.isNotBlank(leftLabel)) {
			final float xTitle = plotX
					- (leftVals ? TICK_LEN + TICK_GAP + maxRangeTickW + LABEL_GAP : LABEL_GAP)
					- lblTextH * 0.5f;
			painter.drawText(leftLabel, Math.max(lblTextH * 0.5f + 2f, xTitle), plotY + plotH * 0.5f, 0.5f, 0.5f, 90f,
					lblFace, lblStyle, lblSize, textRgba);
		}
		if (!horizontal && range2Scale != null && StringUtils.isNotBlank(range2Label)) {
			final float xTitle = plotRight
					+ (showRange2Values ? TICK_LEN + TICK_GAP + maxRange2TickW + LABEL_GAP : LABEL_GAP)
					+ lblTextH * 0.5f;
			painter.drawText(range2Label, xTitle, plotY + plotH * 0.5f, 0.5f, 0.5f, -90f, lblFace, lblStyle, lblSize,
					textRgba);
		}
	}

	/**
	 * Per-chart extent that never shrinks while the chart keeps the same pixel size. Tick-label widths change as data
	 * evolves (e.g. "90" -> "100" -> "95"); feeding them directly into plot margins makes the plot area jump back and
	 * forth every step. Growing only (and resetting on resize) keeps the plot stable.
	 */
	static final class StableExtent {

		private float value;
		private int width = -1, height = -1;

		float update(final float measured, final int chartW, final int chartH) {
			if (chartW != width || chartH != height) {
				width = chartW;
				height = chartH;
				value = measured;
			} else if (measured > value) {
				value = measured;
			}
			return value;
		}
	}

	static float measureMaxTickWidth(final IChartPainter painter, final List<NativeChartScale.Tick> ticks,
			final ChartProperties props) {
		if (ticks == null || ticks.isEmpty()) return 0f;
		final String face = props.getTickFontFace();
		final int style = NativeChartTheme.toPainterFontStyle(props.getTickFontStyle());
		final float size = Math.clamp(props.getTickFontSize(), 6, 24);
		float maxW = 0f;
		for (final NativeChartScale.Tick t : ticks) {
			if (t.label() != null && !t.label().isEmpty()) {
				final float w = painter.measureTextWidth(t.label(), face, style, size);
				if (w > maxW) maxW = w;
			}
		}
		return maxW;
	}
}
