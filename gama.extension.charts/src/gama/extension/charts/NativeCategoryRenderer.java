/*******************************************************************************************************
 *
 * NativeCategoryRenderer.java, in gama.extension.charts, is part of the source code of the GAMA modeling and
 * simulation platform (v.2025-03).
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
import gama.api.ui.displays.IChartPainter;

/**
 * Native OpenGL4 renderer for category-based {@code histogram} and {@code box_whisker} charts.
 *
 * <p>
 * Preserves GAMA's dynamic category/sub-category label semantics ({@code xaxis}, {@code legend}, {@code onchart},
 * sparse {@code datalist} labels, {@code legend_orientation: vertical}), while rendering micro-rounded {@code flat}
 * SDF bars, modernized luminance-gradient bars ({@code flat: false}), oblique 2.5D {@code style: 3d} bars, stacked
 * bars/areas, horizontal {@code reverse_axes} layouts, and statistical IQR box-and-whisker plots.
 * </p>
 */
final class NativeCategoryRenderer {

	private final NativeChartLayout.StableExtent yTickExtent = new NativeChartLayout.StableExtent();

	private final float[] markerScratch8 = new float[8];
	private float[] lineScratchXY = new float[128];

	private record CatSeries(ChartDataSeries serie, String legend, String style, int rgba) {}

	private record HoverBar(float x0, float y0, float x1, float y1, String text) {}

	NativeChartLayout.HoverTarget render(final IScope scope, final IChartPainter painter, final ChartOutput chart,
			final int width, final int height) {
		final ChartDataSet dataset = chart.getChartdataset();
		final ChartProperties props = chart.getProperties();
		if (dataset == null || props == null) return null;

		final boolean boxWhisker = chart.getChartType() == ChartOutput.BOX_WHISKER_CHART;
		final boolean horizontal = props.isReverseAxes();
		final int bgRgba = NativeChartTheme.pack(props.getBackgroundColor());
		final boolean darkBg = NativeChartTheme.isDarkBackground(bgRgba);
		final int textRgba = NativeChartTheme.pack(props.getTextColor(),
				darkBg ? IChartPainter.packRgba(241, 245, 249, 255) : IChartPainter.packRgba(44, 62, 80, 255));

		// 1. Collect active series & category count
		final List<CatSeries> seriesList = new ArrayList<>();
		int maxCategories = 0;
		boolean anyStacked = IKeyword.STACK.equals(props.getStyle());
		boolean any3D = IKeyword.THREE_D.equals(props.getStyle());
		int idx = 0;
		for (final String id : dataset.getDataSeriesIds(scope)) {
			final ChartDataSeries s = dataset.getDataSeries(scope, id);
			if (s == null) continue;
			final Comparable<?> rawLeg = s.getSerieLegend(scope);
			final String leg = rawLeg == null ? "" : rawLeg.toString();
			String st = s.getStyle(scope);
			if (st == null || IKeyword.DEFAULT.equals(st)) st = IKeyword.BAR;
			if (!boxWhisker && IKeyword.STACK.equals(props.getStyle())) st = IKeyword.STACK;
			if (!boxWhisker && IKeyword.THREE_D.equals(props.getStyle())) st = IKeyword.THREE_D;
			if (IKeyword.STACK.equals(st)) anyStacked = true;
			if (IKeyword.THREE_D.equals(st)) any3D = true;

			final int rgba = NativeChartTheme.pack(s.getMycolor(),
					NativeChartTheme.pack(ChartProperties.getDefaultSeriesColor(scope, idx)));
			final int cCount = Math.min(s.getCValues(scope).size(), s.getYValues(scope).size());
			if (cCount > maxCategories) maxCategories = cCount;
			seriesList.add(new CatSeries(s, leg, st, rgba));
			idx++;
		}

		// 2. Resolve GAMA histogram/box_whisker series_label_position rules without mutating ChartProperties
		final LabelMode labelMode = resolveLabelMode(dataset, props, anyStacked, maxCategories);

		// 3. Outer chrome (background, title, optional external legend)
		final List<NativeChartLayout.LegendItem> legendItems = "legend".equals(labelMode.effectivePos)
				|| IKeyword.LEFT.equals(labelMode.effectivePos) || IKeyword.RIGHT.equals(labelMode.effectivePos)
				|| IKeyword.TOP.equals(labelMode.effectivePos) || "bottom".equals(labelMode.effectivePos)
				|| ("onchart".equals(labelMode.effectivePos) && boxWhisker)
						? NativeChartLayout.collectSeriesLegendItems(scope, dataset, true)
						: List.of();
		final NativeChartLayout.ChromeBox chrome = NativeChartLayout.layoutAndDrawOuterChrome(painter, width, height,
				chart.getName(), props, legendItems, labelMode.effectivePos);

		// 4. Compute range (Y) data bounds
		double minVal = Double.POSITIVE_INFINITY;
		double maxVal = Double.NEGATIVE_INFINITY;
		boolean hasVal = false;

		if (boxWhisker) {
			for (final CatSeries cs : seriesList) {
				final ChartDataSeries s = cs.serie;
				final DoubleList yv = s.getYValues(scope);
				final DoubleList sv = s.getSValues(scope);
				final int n = Math.min(s.getCValues(scope).size(), yv.size());
				for (int i = 0; i < n; i++) {
					final double mean = yv.get(i);
					final double med = i < sv.size() ? sv.get(i) : mean;
					final double q25 = i < s.xerrvaluesmin.size() ? s.xerrvaluesmin.get(i) : mean;
					final double q75 = i < s.xerrvaluesmax.size() ? s.xerrvaluesmax.get(i) : mean;
					final double lo = i < s.yerrvaluesmin.size() ? s.yerrvaluesmin.get(i) : q25;
					final double hi = i < s.yerrvaluesmax.size() ? s.yerrvaluesmax.get(i) : q75;
					for (final double v : new double[] { mean, med, q25, q75, lo, hi }) {
						if (Double.isFinite(v)) {
							if (v < minVal) minVal = v;
							if (v > maxVal) maxVal = v;
							hasVal = true;
						}
					}
				}
			}
		} else if (anyStacked && maxCategories > 0) {
			for (int c = 0; c < maxCategories; c++) {
				double posSum = 0.0, negSum = 0.0;
				for (final CatSeries cs : seriesList) {
					final DoubleList yv = cs.serie.getYValues(scope);
					if (c < yv.size() && Double.isFinite(yv.get(c))) {
						final double v = yv.get(c);
						if (v >= 0.0) posSum += v;
						else negSum += v;
						hasVal = true;
					}
				}
				if (negSum < minVal) minVal = negSum;
				if (posSum > maxVal) maxVal = posSum;
			}
		} else {
			for (final CatSeries cs : seriesList) {
				final DoubleList yv = cs.serie.getYValues(scope);
				final int n = Math.min(cs.serie.getCValues(scope).size(), yv.size());
				final double[] ya = yv.rawArray();
				for (int i = 0; i < n; i++) {
					if (Double.isFinite(ya[i])) {
						if (ya[i] < minVal) minVal = ya[i];
						if (ya[i] > maxVal) maxVal = ya[i];
						hasVal = true;
					}
				}
			}
		}

		final double[] yBounds = NativeChartScale.resolveAxisBounds(minVal, maxVal, hasVal, props.getYRange(),
				props.isYLogscale(), !boxWhisker, true);

		// 5. Gather category & sub-category display labels and measure margins
		final List<String> mainCatLabels = new ArrayList<>(Math.max(1, maxCategories));
		if (maxCategories > 0 && !seriesList.isEmpty()) {
			List<String> longest = seriesList.get(0).serie.getCValues(scope);
			for (final CatSeries cs : seriesList) {
				final List<String> cv = cs.serie.getCValues(scope);
				if (cv.size() > longest.size()) longest = cv;
			}
			for (int c = 0; c < maxCategories; c++) {
				mainCatLabels.add(c < longest.size() && longest.get(c) != null ? longest.get(c) : ("c" + c));
			}
		}

		final String tickFace = props.getTickFontFace();
		final int tickStyle = NativeChartTheme.toPainterFontStyle(props.getTickFontStyle());
		final float tickSize = Math.clamp(props.getTickFontSize(), 6, 24);
		final float tickH = painter.measureTextHeight(tickFace, tickStyle, tickSize);

		final String lblFace = props.getLabelFontFace();
		final int lblStyle = NativeChartTheme.toPainterFontStyle(props.getLabelFontStyle());
		final float lblSize = Math.clamp(props.getLabelFontSize(), 6, 24);
		final float lblH = painter.measureTextHeight(lblFace, lblStyle, lblSize);

		final int estYTicks = Math.max(2, (int) ((horizontal ? chrome.contentW() : chrome.contentH()) / 42f));
		final List<NativeChartScale.Tick> yTicks = NativeChartScale.generateTicks(yBounds[0], yBounds[1],
				props.isYLogscale(), props.getYTickUnit(), estYTicks, null, null);
		final float maxYTickW = yTickExtent.update(NativeChartLayout.measureMaxTickWidth(painter, yTicks, props),
				width, height);

		float maxDomLabelW = 0f;
		if (props.isXTickValueVisible()) {
			if (labelMode.useSubAxis) {
				for (final CatSeries cs : seriesList) {
					if (StringUtils.isNotBlank(cs.legend)) {
						maxDomLabelW = Math.max(maxDomLabelW,
								painter.measureTextWidth(cs.legend, tickFace, tickStyle, tickSize));
					}
				}
			}
			if (labelMode.showMainCatLabels) {
				for (final String cl : mainCatLabels) {
					if (StringUtils.isNotBlank(cl)) {
						maxDomLabelW = Math.max(maxDomLabelW,
								painter.measureTextWidth(cl, tickFace, tickStyle, tickSize));
					}
				}
			}
		}

		final int visibleDomCount = countVisibleDomainLabels(seriesList, mainCatLabels, labelMode);
		final float estSlotPx = visibleDomCount > 0
				? (horizontal ? chrome.contentH() : chrome.contentW()) / visibleDomCount : 999f;
		final boolean tiltDomLabels = !horizontal && props.isXTickValueVisible() && visibleDomCount > 1
				&& maxDomLabelW > estSlotPx * 0.92f;
		final float domBandExtent = !props.isXTickValueVisible() || maxDomLabelW <= 0f ? 0f
				: (horizontal ? Math.min(chrome.contentW() * 0.32f, maxDomLabelW)
						: (tiltDomLabels
								? Math.min(chrome.contentH() * 0.30f, maxDomLabelW * 0.58f + tickH * 0.8f)
								: tickH + (labelMode.useSubAxis && labelMode.showMainCatLabels ? tickH + 2f : 0f)));

		final String xLabel = props.getXLabel();
		final String yLabel = props.getYLabel();
		final float obliquePad = any3D ? 12f : 0f;
		final float onChartTopPad = (!boxWhisker && "onchart".equals(labelMode.effectivePos)) ? tickH + 4f : 0f;

		final float leftMargin = horizontal
				? (domBandExtent > 0f ? NativeChartLayout.TICK_LEN + NativeChartLayout.TICK_GAP + domBandExtent : 4f)
						+ (StringUtils.isNotBlank(xLabel) ? NativeChartLayout.LABEL_GAP + lblH + 2f : 4f)
				: (props.isYTickValueVisible()
						? NativeChartLayout.TICK_LEN + NativeChartLayout.TICK_GAP + maxYTickW : 4f)
						+ (StringUtils.isNotBlank(yLabel) ? NativeChartLayout.LABEL_GAP + lblH + 2f : 4f);
		final float bottomMargin = horizontal
				? (props.isYTickValueVisible() ? NativeChartLayout.TICK_LEN + NativeChartLayout.TICK_GAP + tickH : 4f)
						+ (StringUtils.isNotBlank(yLabel) ? NativeChartLayout.LABEL_GAP + lblH + 2f : 4f)
				: (domBandExtent > 0f ? NativeChartLayout.TICK_LEN + NativeChartLayout.TICK_GAP + domBandExtent : 4f)
						+ (StringUtils.isNotBlank(xLabel) ? NativeChartLayout.LABEL_GAP + lblH + 2f : 4f);
		final float rightMargin = 12f + obliquePad + (horizontal ? onChartTopPad * 1.5f : 0f);
		final float topMargin = 6f + obliquePad + (!horizontal ? onChartTopPad : 0f);

		final float plotX = chrome.contentX() + leftMargin;
		final float plotY = chrome.contentY() + topMargin;
		final float plotW = Math.max(12f, chrome.contentW() - leftMargin - rightMargin);
		final float plotH = Math.max(12f, chrome.contentH() - topMargin - bottomMargin);
		final float plotRight = plotX + plotW;
		final float plotBottom = plotY + plotH;

		final NativeChartScale.AxisScale yScale = horizontal
				? new NativeChartScale.AxisScale(yBounds[0], yBounds[1], props.isYLogscale(), plotX, plotRight)
				: new NativeChartScale.AxisScale(yBounds[0], yBounds[1], props.isYLogscale(), plotBottom, plotY);

		// 6. Draw range gridlines & axes
		final boolean showRangeGrid = props.isYTickLineVisible() && props.isGridLinesVisible();
		NativeChartLayout.drawCartesianAxesAndGrid(painter, props, plotX, plotY, plotW, plotH, horizontal, null, null,
				false, false, xLabel, yScale, yTicks, showRangeGrid, props.isYTickValueVisible(), yLabel, maxYTickW,
				null, null, false, null, 0f, textRgba, bgRgba);

		if (maxCategories == 0 || seriesList.isEmpty()) {
			return null;
		}

		// 7. Compute category geometry along domain span
		final int sCount = seriesList.size();
		final float domStart = horizontal ? plotY : plotX;
		final float domSpan = horizontal ? plotH : plotW;
		final float gapFrac = props.getGap() >= 0.0 ? (float) Math.clamp(props.getGap(), 0.0, 0.85) : 0.18f;
		final float outerPadFrac = Math.min(0.06f, gapFrac * 0.35f);
		final float usableSpan = domSpan * (1f - 2f * outerPadFrac);
		final float catPitch = usableSpan / maxCategories;
		final float catInnerW = maxCategories == 1 ? usableSpan * Math.max(0.25f, 1f - gapFrac * 0.5f)
				: catPitch * (1f - gapFrac);

		final int axisRgba = NativeChartTheme.resolveAxisLineColor(props.getAxesColor(), bgRgba);
		final int gridRgba = NativeChartTheme.resolveGridColor(props.getTickColor(), bgRgba);
		final boolean showDomGrid = props.isXTickLineVisible() && props.isGridLinesVisible() && maxCategories > 1;

		// Draw optional category separator gridlines and main category labels
		float lastDomLabelEnd = Float.NEGATIVE_INFINITY;
		for (int c = 0; c < maxCategories; c++) {
			final float catCenter = domStart + domSpan * outerPadFrac + (c + 0.5f) * catPitch;
			if (showDomGrid && c > 0) {
				final float sep = catCenter - 0.5f * catPitch;
				if (horizontal) painter.drawLine(plotX, sep, plotRight, sep, 1f, gridRgba, IChartPainter.LINE_SOLID, false);
				else painter.drawLine(sep, plotY, sep, plotBottom, 1f, gridRgba, IChartPainter.LINE_SOLID, false);
			}
			if (props.isXTickValueVisible() && labelMode.showMainCatLabels) {
				final String cl = mainCatLabels.get(c);
				if (StringUtils.isNotBlank(cl)) {
					final float subOffset = labelMode.useSubAxis ? (tickH + 2f) : 0f;
					lastDomLabelEnd = drawDomainTickAndLabel(painter, cl, catCenter, subOffset, horizontal,
							tiltDomLabels, plotX, plotBottom, tickFace, tickStyle, tickSize, axisRgba, textRgba,
							lastDomLabelEnd, !labelMode.useSubAxis);
				}
			}
		}

		// 8. Draw bars, lines/areas, or box-and-whiskers & collect hover targets
		final List<HoverBar> hoverBars = new ArrayList<>(Math.min(2048, maxCategories * sCount));
		final float zeroPx = yScale.valueToPixel(
				yScale.logScale ? Math.max(1e-6, yScale.min) : Math.clamp(0.0, yScale.min, yScale.max));

		if (boxWhisker) {
			renderBoxWhiskers(scope, painter, seriesList, mainCatLabels, maxCategories, yScale, horizontal, domStart,
					domSpan, outerPadFrac, catPitch, catInnerW, plotX, plotY, plotRight, plotBottom, bgRgba, hoverBars);
		} else if (anyStacked) {
			renderStackedHistogram(scope, painter, props, seriesList, mainCatLabels, maxCategories, yScale, zeroPx,
					horizontal, domStart, domSpan, outerPadFrac, catPitch, catInnerW, plotX, plotY, plotRight,
					plotBottom, hoverBars);
		} else {
			renderGroupedHistogram(scope, painter, props, seriesList, mainCatLabels, maxCategories, labelMode, yScale,
					zeroPx, horizontal, tiltDomLabels, domStart, domSpan, outerPadFrac, catPitch, catInnerW, plotX,
					plotY, plotRight, plotBottom, tickFace, tickStyle, tickSize, axisRgba, textRgba, bgRgba, hoverBars);
		}

		if (boxWhisker) {
			NativeChartLayout.drawOnChartLegendIfPresent(painter, chrome, props, plotX, plotY, plotW, plotH, textRgba,
					bgRgba);
		}

		return (lx, ly, sb) -> {
			for (int i = hoverBars.size() - 1; i >= 0; i--) {
				final HoverBar hb = hoverBars.get(i);
				if (lx >= hb.x0 && lx <= hb.x1 && ly >= hb.y0 && ly <= hb.y1) {
					sb.append(hb.text);
					return;
				}
			}
		};
	}

	private void renderGroupedHistogram(final IScope scope, final IChartPainter painter, final ChartProperties props,
			final List<CatSeries> seriesList, final List<String> mainCatLabels, final int maxCategories,
			final LabelMode labelMode, final NativeChartScale.AxisScale yScale, final float zeroPx,
			final boolean horizontal, final boolean tiltDomLabels, final float domStart, final float domSpan,
			final float outerPadFrac, final float catPitch, final float catInnerW, final float minX, final float minY,
			final float maxX, final float maxY, final String tickFace, final int tickStyle, final float tickSize,
			final int axisRgba, final int textRgba, final int bgRgba, final List<HoverBar> hoverBars) {

		final int sCount = seriesList.size();
		final float rawSlotW = catInnerW / Math.max(1, sCount);
		final float innerGap = (sCount > 1 && rawSlotW >= 6f && props.getGap() < 0) ? Math.min(2f, rawSlotW * 0.10f)
				: (props.getGap() > 0 && sCount > 1 ? Math.min(rawSlotW * 0.25f, rawSlotW * (float) props.getGap() * 0.35f) : 0f);
		final float barW = Math.max(0.75f, rawSlotW - innerGap);
		final boolean flat = props.isFlatLook();
		final boolean onChartLabels = "onchart".equals(labelMode.effectivePos);

		// Sub-category xaxis labels emitted monotonically across all categories so multi-category plots label every group.
		if (props.isXTickValueVisible() && labelMode.useSubAxis) {
			float lastSubLabelEnd = Float.NEGATIVE_INFINITY;
			for (int c = 0; c < maxCategories; c++) {
				final float catLeft = domStart + domSpan * outerPadFrac + (c + 0.5f) * catPitch - catInnerW * 0.5f;
				for (int sIdx = 0; sIdx < sCount; sIdx++) {
					final CatSeries cs = seriesList.get(sIdx);
					if (StringUtils.isNotBlank(cs.legend)) {
						final float barCenter = catLeft + (sIdx + 0.5f) * rawSlotW;
						lastSubLabelEnd = drawDomainTickAndLabel(painter, cs.legend, barCenter, 0f, horizontal,
								tiltDomLabels, minX, maxY, tickFace, tickStyle, tickSize, axisRgba, textRgba,
								lastSubLabelEnd, true);
					}
				}
			}
		}

		boolean anyBar3D = false;
		for (int sIdx = 0; sIdx < sCount; sIdx++) {
			if (IKeyword.THREE_D.equals(seriesList.get(sIdx).style)) {
				anyBar3D = true;
				break;
			}
		}
		// In horizontal 3D oblique projection (extruding up-right, dy < 0), upper bars (smaller Y_down) sit closer to
		// the viewer than lower bars' receding top walls, so draw bottom-to-top when horizontal && anyBar3D.
		final boolean reverse3DOrder = horizontal && anyBar3D;

		for (int sStep = 0; sStep < sCount; sStep++) {
			final int sIdx = reverse3DOrder ? (sCount - 1 - sStep) : sStep;
			final CatSeries cs = seriesList.get(sIdx);
			final DoubleList yv = cs.serie.getYValues(scope);
			final int n = Math.min(cs.serie.getCValues(scope).size(), yv.size());
			final String st = cs.style;

			// Non-bar category styles (line, dot, step, area) connect across categories
			if (IKeyword.LINE.equals(st) || IKeyword.DOT.equals(st) || IKeyword.STEP.equals(st)
					|| IKeyword.AREA.equals(st)) {
				renderCategoryCurve(painter, cs, yv, n, maxCategories, yScale, zeroPx, horizontal, domStart, domSpan,
						outerPadFrac, catPitch, minX, minY, maxX, maxY, bgRgba);
				continue;
			}

			for (int cStep = 0; cStep < maxCategories; cStep++) {
				final int c = reverse3DOrder ? (maxCategories - 1 - cStep) : cStep;
				final float catLeft = domStart + domSpan * outerPadFrac + (c + 0.5f) * catPitch - catInnerW * 0.5f;
				final float barCenter = catLeft + (sIdx + 0.5f) * rawSlotW;

				if (c >= n) continue;
				final double val = yv.get(c);
				if (!Double.isFinite(val)) continue;
				final float valPx = yScale.valueToPixel(val);

				float bx0, by0, bx1, by1;
				if (horizontal) {
					bx0 = Math.max(minX, Math.min(zeroPx, valPx));
					bx1 = Math.min(maxX, Math.max(zeroPx, valPx));
					by0 = Math.max(minY, barCenter - barW * 0.5f);
					by1 = Math.min(maxY, barCenter + barW * 0.5f);
				} else {
					bx0 = Math.max(minX, barCenter - barW * 0.5f);
					bx1 = Math.min(maxX, barCenter + barW * 0.5f);
					by0 = Math.max(minY, Math.min(zeroPx, valPx));
					by1 = Math.min(maxY, Math.max(zeroPx, valPx));
				}

				// Keep zero-height bars perceptible as a 1.5px baseline tick
				if (horizontal && bx1 - bx0 < 1.2f) {
					bx1 = Math.min(maxX, bx0 + 1.2f);
				} else if (!horizontal && by1 - by0 < 1.2f) {
					by0 = Math.max(minY, by1 - 1.2f);
				}

				if (bx1 > bx0 && by1 > by0) {
					drawStyledBar(painter, bx0, by0, bx1 - bx0, by1 - by0, cs.rgba, flat, IKeyword.THREE_D.equals(st),
							horizontal);

					if (onChartLabels && StringUtils.isNotBlank(cs.legend)) {
						if (horizontal) {
							painter.drawText(cs.legend, Math.min(maxX + 2f, bx1 + 4f), (by0 + by1) * 0.5f, 0f, 0.5f, 0f,
									tickFace, tickStyle, tickSize, textRgba);
						} else {
							painter.drawText(cs.legend, (bx0 + bx1) * 0.5f, by0 - 3f, 0.5f, 0f, 0f, tickFace, tickStyle,
									tickSize, textRgba);
						}
					}

					if (hoverBars.size() < 2048) {
						final String name = StringUtils.isNotBlank(cs.legend) ? cs.legend
								: (c < mainCatLabels.size() ? mainCatLabels.get(c) : "");
						hoverBars.add(new HoverBar(bx0, by0, bx1, by1,
								(name.isEmpty() ? "" : name + " ") + NativeChartScale.formatNumber(val, 0.01)));
					}
				}
			}
		}
	}

	private void renderStackedHistogram(final IScope scope, final IChartPainter painter, final ChartProperties props,
			final List<CatSeries> seriesList, final List<String> mainCatLabels, final int maxCategories,
			final NativeChartScale.AxisScale yScale, final float zeroPx, final boolean horizontal, final float domStart,
			final float domSpan, final float outerPadFrac, final float catPitch, final float catInnerW,
			final float minX, final float minY, final float maxX, final float maxY, final List<HoverBar> hoverBars) {

		final boolean flat = props.isFlatLook();
		final float barW = Math.max(1f, catInnerW);

		for (int c = 0; c < maxCategories; c++) {
			final float catCenter = domStart + domSpan * outerPadFrac + (c + 0.5f) * catPitch;
			double posAcc = 0.0;
			double negAcc = 0.0;

			for (final CatSeries cs : seriesList) {
				final DoubleList yv = cs.serie.getYValues(scope);
				if (c >= yv.size()) continue;
				final double val = yv.get(c);
				if (!Double.isFinite(val) || Math.abs(val) < 1e-12) continue;

				final double v0;
				final double v1;
				if (val >= 0.0) {
					v0 = posAcc;
					posAcc += val;
					v1 = posAcc;
				} else {
					v0 = negAcc;
					negAcc += val;
					v1 = negAcc;
				}

				final float p0 = yScale.valueToPixel(v0);
				final float p1 = yScale.valueToPixel(v1);
				final float bx0 = horizontal ? Math.max(minX, Math.min(p0, p1)) : Math.max(minX, catCenter - barW * 0.5f);
				final float bx1 = horizontal ? Math.min(maxX, Math.max(p0, p1)) : Math.min(maxX, catCenter + barW * 0.5f);
				final float by0 = horizontal ? Math.max(minY, catCenter - barW * 0.5f) : Math.max(minY, Math.min(p0, p1));
				final float by1 = horizontal ? Math.min(maxY, catCenter + barW * 0.5f) : Math.min(maxY, Math.max(p0, p1));

				if (bx1 > bx0 && by1 > by0) {
					drawStyledBar(painter, bx0, by0, bx1 - bx0, by1 - by0, cs.rgba, flat, false, horizontal);
					if (hoverBars.size() < 2048) {
						final String catName = c < mainCatLabels.size() ? mainCatLabels.get(c) : "";
						final String label = StringUtils.isNotBlank(cs.legend)
								? (maxCategories > 1 && !catName.isEmpty() ? catName + " (" + cs.legend + ")" : cs.legend)
								: catName;
						hoverBars.add(new HoverBar(bx0, by0, bx1, by1,
								(label.isEmpty() ? "" : label + " ") + NativeChartScale.formatNumber(val, 0.01)));
					}
				}
			}
		}
	}

	private void renderCategoryCurve(final IChartPainter painter, final CatSeries cs, final DoubleList yv, final int n,
			final int maxCategories, final NativeChartScale.AxisScale yScale, final float zeroPx,
			final boolean horizontal, final float domStart, final float domSpan, final float outerPadFrac,
			final float catPitch, final float minX, final float minY, final float maxX, final float maxY,
			final int bgRgba) {
		final int count = Math.min(n, maxCategories);
		if (count <= 0) return;
		if (lineScratchXY.length < count * 4 + 8) lineScratchXY = new float[count * 4 + 8];
		int pts = 0;

		for (int c = 0; c < count; c++) {
			final double val = yv.get(c);
			if (!Double.isFinite(val)) continue;
			final float domP = domStart + domSpan * outerPadFrac + (c + 0.5f) * catPitch;
			final float valP = yScale.valueToPixel(val);
			final float px = Math.clamp(horizontal ? valP : domP, minX, maxX);
			final float py = Math.clamp(horizontal ? domP : valP, minY, maxY);

			if (IKeyword.STEP.equals(cs.style)) {
				final float halfSpan = catPitch * 0.38f;
				if (horizontal) {
					painter.drawLine(px, Math.max(minY, py - halfSpan), px, Math.min(maxY, py + halfSpan), 2.2f,
							cs.rgba, IChartPainter.LINE_SOLID, true);
				} else {
					painter.drawLine(Math.max(minX, px - halfSpan), py, Math.min(maxX, px + halfSpan), py, 2.2f,
							cs.rgba, IChartPainter.LINE_SOLID, true);
				}
			} else {
				lineScratchXY[pts * 2] = px;
				lineScratchXY[pts * 2 + 1] = py;
				pts++;
			}
		}

		if (IKeyword.AREA.equals(cs.style) && pts >= 2) {
			final int topFill = NativeChartTheme.withAlpha(cs.rgba, 115);
			final int botFill = NativeChartTheme.withAlpha(cs.rgba, 24);
			final float base = horizontal ? Math.clamp(zeroPx, minX, maxX) : Math.clamp(zeroPx, minY, maxY);
			for (int i = 0; i < pts - 1; i++) {
				final float x0 = lineScratchXY[i * 2], y0 = lineScratchXY[i * 2 + 1];
				final float x1 = lineScratchXY[(i + 1) * 2], y1 = lineScratchXY[(i + 1) * 2 + 1];
				if (horizontal) {
					final float d0 = x0 - base, d1 = x1 - base;
					if (d0 * d1 < -1e-6f && Math.abs(x1 - x0) > 1e-6f) {
						final float t = Math.clamp((base - x0) / (x1 - x0), 0f, 1f);
						final float yMid = y0 + t * (y1 - y0);
						painter.addTriangle(x0, y0, topFill, base, yMid, botFill, base, y0, botFill,
								NativeChartTheme.Z_FILL_BACK);
						painter.addTriangle(base, yMid, botFill, x1, y1, topFill, base, y1, botFill,
								NativeChartTheme.Z_FILL_BACK);
					} else {
						painter.addQuad(x0, y0, topFill, x1, y1, topFill, base, y1, botFill, base, y0, botFill,
								NativeChartTheme.Z_FILL_BACK);
					}
				} else {
					final float d0 = y0 - base, d1 = y1 - base;
					if (d0 * d1 < -1e-6f && Math.abs(y1 - y0) > 1e-6f) {
						final float t = Math.clamp((base - y0) / (y1 - y0), 0f, 1f);
						final float xMid = x0 + t * (x1 - x0);
						painter.addTriangle(x0, y0, topFill, xMid, base, botFill, x0, base, botFill,
								NativeChartTheme.Z_FILL_BACK);
						painter.addTriangle(xMid, base, botFill, x1, y1, topFill, x1, base, botFill,
								NativeChartTheme.Z_FILL_BACK);
					} else {
						painter.addQuad(x0, y0, topFill, x1, y1, topFill, x1, base, botFill, x0, base, botFill,
								NativeChartTheme.Z_FILL_BACK);
					}
				}
			}
		}
		if ((IKeyword.LINE.equals(cs.style) || IKeyword.AREA.equals(cs.style)) && pts >= 2) {
			painter.drawPolyline(lineScratchXY, pts, false, 2.0f, cs.rgba, IChartPainter.LINE_SOLID, true);
		}
		if (!IKeyword.STEP.equals(cs.style)) {
			for (int i = 0; i < pts; i++) {
				NativeChartTheme.drawMarker(painter, ChartDataStatement.MARKER_CIRCLE, lineScratchXY[i * 2],
						lineScratchXY[i * 2 + 1], 3.4f, cs.rgba, true, bgRgba, markerScratch8);
			}
		}
	}

	private void renderBoxWhiskers(final IScope scope, final IChartPainter painter, final List<CatSeries> seriesList,
			final List<String> mainCatLabels, final int maxCategories, final NativeChartScale.AxisScale yScale,
			final boolean horizontal, final float domStart, final float domSpan, final float outerPadFrac,
			final float catPitch, final float catInnerW, final float minX, final float minY, final float maxX,
			final float maxY, final int bgRgba, final List<HoverBar> hoverBars) {

		final int sCount = seriesList.size();
		final float slotW = catInnerW / Math.max(1, sCount);
		final float boxW = Math.clamp(slotW * 0.72f, 2f, 44f);
		final float capHalf = Math.min(boxW * 0.34f, 8f);

		for (int sIdx = 0; sIdx < sCount; sIdx++) {
			final CatSeries cs = seriesList.get(sIdx);
			final ChartDataSeries s = cs.serie;
			final DoubleList yv = s.getYValues(scope);
			final DoubleList sv = s.getSValues(scope);
			final int n = Math.min(s.getCValues(scope).size(), yv.size());
			final int fillRgba = NativeChartTheme.withAlpha(cs.rgba, 96);

			for (int c = 0; c < Math.min(n, maxCategories); c++) {
				final double mean = yv.get(c);
				if (!Double.isFinite(mean)) continue;
				final double med = c < sv.size() && Double.isFinite(sv.get(c)) ? sv.get(c) : mean;
				final double rawQ25 = c < s.xerrvaluesmin.size() && Double.isFinite(s.xerrvaluesmin.get(c))
						? s.xerrvaluesmin.get(c) : mean;
				final double rawQ75 = c < s.xerrvaluesmax.size() && Double.isFinite(s.xerrvaluesmax.get(c))
						? s.xerrvaluesmax.get(c) : mean;
				final double q25 = Math.min(rawQ25, rawQ75);
				final double q75 = Math.max(rawQ25, rawQ75);
				final double lo = c < s.yerrvaluesmin.size() && Double.isFinite(s.yerrvaluesmin.get(c))
						? Math.min(q25, s.yerrvaluesmin.get(c)) : q25;
				final double hi = c < s.yerrvaluesmax.size() && Double.isFinite(s.yerrvaluesmax.get(c))
						? Math.max(q75, s.yerrvaluesmax.get(c)) : q75;

				final float catLeft = domStart + domSpan * outerPadFrac + (c + 0.5f) * catPitch - catInnerW * 0.5f;
				final float center = catLeft + (sIdx + 0.5f) * slotW;

				final float pLo = Math.clamp(yScale.valueToPixel(lo), horizontal ? minX : minY, horizontal ? maxX : maxY);
				final float pQ25 = Math.clamp(yScale.valueToPixel(q25), horizontal ? minX : minY, horizontal ? maxX : maxY);
				final float pMed = Math.clamp(yScale.valueToPixel(med), horizontal ? minX : minY, horizontal ? maxX : maxY);
				final float pQ75 = Math.clamp(yScale.valueToPixel(q75), horizontal ? minX : minY, horizontal ? maxX : maxY);
				final float pHi = Math.clamp(yScale.valueToPixel(hi), horizontal ? minX : minY, horizontal ? maxX : maxY);
				final float pMean = Math.clamp(yScale.valueToPixel(mean), horizontal ? minX : minY, horizontal ? maxX : maxY);

				if (horizontal) {
					// Whiskers & T-caps
					painter.drawLine(pLo, center, pQ25, center, 1.35f, cs.rgba, IChartPainter.LINE_SOLID, false);
					painter.drawLine(pQ75, center, pHi, center, 1.35f, cs.rgba, IChartPainter.LINE_SOLID, false);
					painter.drawLine(pLo, center - capHalf, pLo, center + capHalf, 1.35f, cs.rgba, IChartPainter.LINE_SOLID, false);
					painter.drawLine(pHi, center - capHalf, pHi, center + capHalf, 1.35f, cs.rgba, IChartPainter.LINE_SOLID, false);

					// IQR box + median bar + mean dot
					final float bx0 = Math.min(pQ25, pQ75), bx1 = Math.max(pQ25, pQ75);
					final float halfBx = Math.max(1f, (bx1 - bx0) * 0.5f);
					painter.drawRectSdf((bx0 + bx1) * 0.5f, center, halfBx, boxW * 0.5f, 2f, fillRgba, 1.4f, cs.rgba);
					painter.drawRectSdf(pMed, center, 1.15f, boxW * 0.5f, 0.5f, cs.rgba, 0f, 0);
					NativeChartTheme.drawMarker(painter, ChartDataStatement.MARKER_CIRCLE, pMean, center,
							Math.min(3.4f, boxW * 0.28f), cs.rgba, true, bgRgba, markerScratch8);
				} else {
					painter.drawLine(center, pQ75, center, pHi, 1.35f, cs.rgba, IChartPainter.LINE_SOLID, false);
					painter.drawLine(center, pQ25, center, pLo, 1.35f, cs.rgba, IChartPainter.LINE_SOLID, false);
					painter.drawLine(center - capHalf, pLo, center + capHalf, pLo, 1.35f, cs.rgba, IChartPainter.LINE_SOLID, false);
					painter.drawLine(center - capHalf, pHi, center + capHalf, pHi, 1.35f, cs.rgba, IChartPainter.LINE_SOLID, false);

					final float by0 = Math.min(pQ25, pQ75), by1 = Math.max(pQ25, pQ75);
					final float halfBy = Math.max(1f, (by1 - by0) * 0.5f);
					painter.drawRectSdf(center, (by0 + by1) * 0.5f, boxW * 0.5f, halfBy, 2f, fillRgba, 1.4f, cs.rgba);
					painter.drawRectSdf(center, pMed, boxW * 0.5f, 1.15f, 0.5f, cs.rgba, 0f, 0);
					NativeChartTheme.drawMarker(painter, ChartDataStatement.MARKER_CIRCLE, center, pMean,
							Math.min(3.4f, boxW * 0.28f), cs.rgba, true, bgRgba, markerScratch8);
				}

				if (hoverBars.size() < 2048) {
					final String label = StringUtils.isNotBlank(cs.legend) ? cs.legend
							: (c < mainCatLabels.size() ? mainCatLabels.get(c) : "");
					final float hx0 = horizontal ? Math.min(pLo, pHi) : center - boxW * 0.5f;
					final float hx1 = horizontal ? Math.max(pLo, pHi) : center + boxW * 0.5f;
					final float hy0 = horizontal ? center - boxW * 0.5f : Math.min(pLo, pHi);
					final float hy1 = horizontal ? center + boxW * 0.5f : Math.max(pLo, pHi);
					hoverBars.add(new HoverBar(hx0, hy0, hx1, hy1,
							(label.isEmpty() ? "" : label + " ") + "med " + NativeChartScale.formatNumber(med, 0.01)
									+ " [" + NativeChartScale.formatNumber(q25, 0.01) + ".."
									+ NativeChartScale.formatNumber(q75, 0.01) + "]"));
				}
			}
		}
	}

	private static void drawStyledBar(final IChartPainter painter, final float x, final float y, final float w,
			final float h, final int rgba, final boolean flat, final boolean threeD, final boolean horizontal) {
		if (threeD) {
			final float depth = Math.clamp(Math.min(w, h) * 0.36f, 4f, 12f);
			NativeChartTheme.emitObliqueBar(painter, x, y, w, h, depth, rgba);
			return;
		}
		if (flat) {
			final float r = Math.min(2.2f, Math.min(w, h) * 0.22f);
			painter.drawRectSdf(x + w * 0.5f, y + h * 0.5f, w * 0.5f, h * 0.5f, r >= 0.8f ? r : 0f, rgba, 0f, 0);
			return;
		}
		// Modern soft luminance sheen when flat: false
		final int hi = NativeChartTheme.adjustLightness(rgba, 0.13f);
		final int lo = NativeChartTheme.adjustLightness(rgba, -0.07f);
		if (horizontal) {
			painter.addQuad(x, y, hi, x + w, y, hi, x + w, y + h, lo, x, y + h, lo, NativeChartTheme.Z_FILL_FRONT);
		} else {
			painter.fillRectMesh(x, y, w, h, hi, lo, NativeChartTheme.Z_FILL_FRONT);
		}
	}

	private static float drawDomainTickAndLabel(final IChartPainter painter, final String text, final float domPos,
			final float extraOffset, final boolean horizontal, final boolean tilted, final float plotLeft,
			final float plotBottom, final String fontFace, final int fontStyle, final float fontSize,
			final int axisRgba, final int textRgba, final float lastEnd, final boolean drawTick) {
		if (horizontal) {
			final float minGap = painter.measureTextHeight(fontFace, fontStyle, fontSize) * 0.85f;
			if (domPos - lastEnd < minGap) return lastEnd;
			if (drawTick) {
				painter.drawLine(plotLeft - NativeChartLayout.TICK_LEN, domPos, plotLeft, domPos, 1f, axisRgba,
						IChartPainter.LINE_SOLID, false);
			}
			painter.drawText(text, plotLeft - NativeChartLayout.TICK_LEN - NativeChartLayout.TICK_GAP - extraOffset,
					domPos, 1.0f, 0.5f, 0f, fontFace, fontStyle, fontSize, textRgba);
			return domPos;
		}

		final float tw = painter.measureTextWidth(text, fontFace, fontStyle, fontSize);
		if (tilted) {
			final float minPitch = painter.measureTextHeight(fontFace, fontStyle, fontSize) * 1.05f;
			if (domPos - lastEnd < minPitch) return lastEnd;
			if (drawTick) {
				painter.drawLine(domPos, plotBottom, domPos, plotBottom + NativeChartLayout.TICK_LEN, 1f, axisRgba,
						IChartPainter.LINE_SOLID, false);
			}
			painter.drawText(text, domPos, plotBottom + NativeChartLayout.TICK_LEN + NativeChartLayout.TICK_GAP + extraOffset,
					1.0f, 0.7f, 35f, fontFace, fontStyle, fontSize, textRgba);
			return domPos;
		}

		if (domPos - tw * 0.5f < lastEnd + 4f) return lastEnd;
		if (drawTick) {
			painter.drawLine(domPos, plotBottom, domPos, plotBottom + NativeChartLayout.TICK_LEN, 1f, axisRgba,
					IChartPainter.LINE_SOLID, false);
		}
		painter.drawText(text, domPos,
				plotBottom + NativeChartLayout.TICK_LEN + NativeChartLayout.TICK_GAP + extraOffset, 0.5f, 1.0f, 0f,
				fontFace, fontStyle, fontSize, textRgba);
		return domPos + tw * 0.5f;
	}

	private record LabelMode(String effectivePos, boolean useSubAxis, boolean showMainCatLabels) {}

	private static LabelMode resolveLabelMode(final ChartDataSet dataset, final ChartProperties props,
			final boolean stacked, final int maxCategories) {
		String pos = props.getSeriesLabelPosition();
		if (pos == null) pos = IKeyword.DEFAULT;
		boolean showMain = true;

		if (stacked) {
			if ("xaxis".equals(pos) || IKeyword.DEFAULT.equals(pos)) {
				pos = "legend";
			}
		} else if (IKeyword.DEFAULT.equals(pos)) {
			if (!"default".equals(props.getLegendOrientation())) {
				pos = "legend";
				if (maxCategories <= 1 && !dataset.useXLabels) showMain = false;
			} else if (!dataset.getSources().isEmpty() && !dataset.getSources().get(0).isCumulative()) {
				pos = "xaxis";
				if (maxCategories <= 1 && !dataset.useXLabels) showMain = false;
			} else {
				pos = "legend";
			}
		} else if ("xaxis".equals(pos) && maxCategories <= 1 && !dataset.useXLabels) {
			showMain = false;
		}
		return new LabelMode(pos, "xaxis".equals(pos), showMain);
	}

	private static int countVisibleDomainLabels(final List<CatSeries> seriesList, final List<String> mainCatLabels,
			final LabelMode mode) {
		int count = 0;
		if (mode.useSubAxis) {
			for (final CatSeries cs : seriesList) {
				if (StringUtils.isNotBlank(cs.legend)) count++;
			}
		} else if (mode.showMainCatLabels) {
			for (final String cl : mainCatLabels) {
				if (StringUtils.isNotBlank(cl)) count++;
			}
		}
		return count;
	}
}
