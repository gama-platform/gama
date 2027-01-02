/*******************************************************************************************************
 *
 * NativeCartesianRenderer.java, in gama.extension.charts, is part of the source code of the GAMA modeling and
 * simulation platform (v.2025-03).
 *
 * (c) 2007-2026 UMI 209 UMMISCO IRD/SU & Partners (IRIT, MIAT, ESPACE-DEV, CTU)
 *
 * Visit https://github.com/gama-platform/gama for license information and contacts.
 *
 ********************************************************************************************************/
package gama.extension.charts;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;

import org.apache.commons.lang3.StringUtils;

import gama.annotations.constants.IKeyword;
import gama.api.gaml.types.Cast;
import gama.api.runtime.scope.IScope;
import gama.api.ui.displays.IChartPainter;

/**
 * Native OpenGL4 renderer for {@code series}, {@code xy}, and {@code scatter} charts.
 *
 * <p>
 * Supports {@code line}, {@code step}, Fritsch-Carlson monotone {@code spline}, {@code dot}, gradient {@code area},
 * cumulative {@code stack}, XY {@code bar}, and oblique 2.5D {@code 3d} ribbons, with dual Y-axes, X/Y error bars,
 * all 11 marker shapes, M4 per-pixel-column decimation, analytical plot-area clipping, and O(1) hover readout.
 * </p>
 */
final class NativeCartesianRenderer {

	private final NativeChartLayout.StableExtent leftTickExtent = new NativeChartLayout.StableExtent();
	private final NativeChartLayout.StableExtent rightTickExtent = new NativeChartLayout.StableExtent();

	// Reusable per-chart scratch buffers to keep steady-state frames allocation-free.
	private float[] pathXY = new float[1024];
	private float[] clipRunXY = new float[1024];
	private final float[] segClip4 = new float[4];
	private final float[] polyIn12 = new float[16];
	private final float[] polyTmp24 = new float[32];
	private final float[] polyOut24 = new float[32];
	private final float[] markerScratch8 = new float[8];
	private double[] stackAccum = new double[0];
	private double[] stackPrev = new double[0];

	private record SeriesSpec(ChartDataSeries serie, String style, int rgba, float thickness, boolean secondAxis,
			boolean showLine, boolean showMarker, boolean fillMarker, String markerShape, boolean useSize) {}

	NativeChartLayout.HoverTarget render(final IScope scope, final IChartPainter painter, final ChartOutput chart,
			final int width, final int height) {
		final ChartDataSet dataset = chart.getChartdataset();
		final ChartProperties props = chart.getProperties();
		if (dataset == null || props == null) return null;

		final int chartKind = chart.getChartType();
		final boolean horizontal = props.isReverseAxes();
		final int bgRgba = NativeChartTheme.pack(props.getBackgroundColor());
		final boolean darkBg = NativeChartTheme.isDarkBackground(bgRgba);
		final int textRgba = NativeChartTheme.pack(props.getTextColor(),
				darkBg ? IChartPainter.packRgba(241, 245, 249, 255) : IChartPainter.packRgba(44, 62, 80, 255));

		// 1. Snapshot active series specs
		final List<SeriesSpec> specs = new ArrayList<>();
		boolean anySecondAxis = false;
		boolean anyStack = false;
		boolean anyIncludeZero = false;
		int sIdx = 0;
		for (final String id : dataset.getDataSeriesIds(scope)) {
			final ChartDataSeries s = dataset.getDataSeries(scope, id);
			if (s == null) continue;
			final ChartDataSource src = s.getMysource();
			final String style = normalizeStyle(s.getStyle(scope), chartKind);
			final boolean second = src != null && src.getUseSecondYAxis(scope);
			if (second) anySecondAxis = true;
			if (IKeyword.STACK.equals(style)) {
				anyStack = true;
				anyIncludeZero = true;
			} else if (IKeyword.BAR.equals(style) || IKeyword.AREA.equals(style)) {
				anyIncludeZero = true;
			}
			final int rgba = NativeChartTheme.pack(s.getMycolor(),
					NativeChartTheme.pack(ChartProperties.getDefaultSeriesColor(scope, sIdx)));
			final Double prefThick = ChartPreferences.CHART_LINE_THICKNESS.getValue();
			float thickness = prefThick != null ? prefThick.floatValue() : 2.0f;
			if (s.getLineThickness() != null) {
				try {
					final Object tv = s.getLineThickness().value(scope);
					if (tv != null) {
						thickness = Math.clamp(Cast.asFloat(scope, tv).floatValue(), 0.5f, 12f);
					}
				} catch (final RuntimeException _) {
					// Keep preference default if thickness expression referenced a step-only local variable.
				}
			}
			final boolean showLine = (src == null || src.showLine) && !IKeyword.DOT.equals(style)
					&& !IKeyword.BAR.equals(style);
			final boolean showMarker = IKeyword.DOT.equals(style) || (src != null && src.useMarker);
			final boolean fillMarker = src == null || src.fillMarker;
			final int mIdx = s.getSeriesIndex() >= 0 ? s.getSeriesIndex() : sIdx;
			final String mShape = NativeChartTheme.resolveMarkerShape(src != null ? src.getUniqueMarkerName() : null,
					mIdx);
			final boolean useSize = src != null && src.isUseSize();
			specs.add(new SeriesSpec(s, style, rgba, thickness, second, showLine, showMarker, fillMarker, mShape,
					useSize));
			sIdx++;
		}

		// 2. Outer chrome (background, title, external legend)
		final List<NativeChartLayout.LegendItem> legendItems = NativeChartLayout.collectSeriesLegendItems(scope,
				dataset, anyStack);
		final NativeChartLayout.ChromeBox chrome = NativeChartLayout.layoutAndDrawOuterChrome(painter, width, height,
				chart.getName(), props, legendItems, props.getSeriesLabelPosition());

		// 3. Scan data bounds across X, Y1, and Y2
		double minX = Double.POSITIVE_INFINITY, maxX = Double.NEGATIVE_INFINITY;
		double minY1 = Double.POSITIVE_INFINITY, maxY1 = Double.NEGATIVE_INFINITY;
		double minY2 = Double.POSITIVE_INFINITY, maxY2 = Double.NEGATIVE_INFINITY;
		boolean hasX = false, hasY1 = false, hasY2 = false;

		int maxStackLen = 0;
		if (anyStack) {
			for (final SeriesSpec sp : specs) {
				if (IKeyword.STACK.equals(sp.style) && !sp.secondAxis) {
					maxStackLen = Math.max(maxStackLen, sp.serie.getYValues(scope).size());
				}
			}
			if (stackAccum.length < maxStackLen) stackAccum = new double[maxStackLen];
			Arrays.fill(stackAccum, 0, maxStackLen, 0.0);
		}

		for (final SeriesSpec sp : specs) {
			final DoubleList xv = sp.serie.getXValues(scope);
			final DoubleList yv = sp.serie.getYValues(scope);
			final int n = Math.min(xv.size(), yv.size());
			if (n == 0) continue;
			final double[] xa = xv.rawArray();
			final double[] ya = yv.rawArray();
			final boolean xErr = sp.serie.isUseXErrValues();
			final boolean yErr = sp.serie.isUseYErrValues();
			final DoubleList xLo = sp.serie.xerrvaluesmin, xHi = sp.serie.xerrvaluesmax;
			final DoubleList yLo = sp.serie.yerrvaluesmin, yHi = sp.serie.yerrvaluesmax;
			final boolean stacked = IKeyword.STACK.equals(sp.style) && !sp.secondAxis;

			for (int i = 0; i < n; i++) {
				final double x = xa[i];
				final double y = ya[i];
				if (!Double.isFinite(x) || !Double.isFinite(y)) continue;

				final double x0 = xErr && i < xLo.size() ? Math.min(x, xLo.get(i)) : x;
				final double x1 = xErr && i < xHi.size() ? Math.max(x, xHi.get(i)) : x;
				if (x0 < minX) minX = x0;
				if (x1 > maxX) maxX = x1;
				hasX = true;

				if (stacked) {
					stackAccum[i] += y;
					final double sy = stackAccum[i];
					if (sy < minY1) minY1 = sy;
					if (sy > maxY1) maxY1 = sy;
					if (0.0 < minY1) minY1 = 0.0;
					hasY1 = true;
				} else if (sp.secondAxis) {
					final double y0 = yErr && i < yLo.size() ? Math.min(y, yLo.get(i)) : y;
					final double y1 = yErr && i < yHi.size() ? Math.max(y, yHi.get(i)) : y;
					if (y0 < minY2) minY2 = y0;
					if (y1 > maxY2) maxY2 = y1;
					hasY2 = true;
				} else {
					final double y0 = yErr && i < yLo.size() ? Math.min(y, yLo.get(i)) : y;
					final double y1 = yErr && i < yHi.size() ? Math.max(y, yHi.get(i)) : y;
					if (y0 < minY1) minY1 = y0;
					if (y1 > maxY1) maxY1 = y1;
					hasY1 = true;
				}
			}
		}

		// Resolve bounds & preliminary ticks for exact margin sizing
		final double[] xBounds = NativeChartScale.resolveAxisBounds(minX, maxX, hasX, props.getXRange(),
				props.isXLogscale(), false, chartKind != ChartOutput.SERIES_CHART);
		final double[] y1Bounds = NativeChartScale.resolveAxisBounds(minY1, maxY1, hasY1, props.getYRange(),
				props.isYLogscale(), anyIncludeZero, true);
		final double[] y2Bounds = anySecondAxis ? NativeChartScale.resolveAxisBounds(minY2, maxY2, hasY2,
				props.getY2Range(), props.isY2Logscale(), false, true) : null;

		final DoubleList customXVal = dataset.useXLabels ? dataset.XSeriesValues : null;
		final List<String> customXLab = dataset.useXLabels ? dataset.Xcategories : null;
		final DoubleList customYVal = dataset.useYLabels ? dataset.YSeriesValues : null;
		final List<String> customYLab = dataset.useYLabels ? dataset.Ycategories : null;

		final String xLabel = resolveXLabel(props, chartKind);
		String yLabel = props.getYLabel();
		if (StringUtils.isBlank(yLabel) && "yaxis".equals(props.getSeriesLabelPosition()) && !specs.isEmpty()) {
			final Comparable<?> firstLeg = specs.get(0).serie.getSerieLegend(scope);
			if (firstLeg != null) yLabel = firstLeg.toString();
		}
		final String y2Label = props.getY2Label();

		final float tickH = painter.measureTextHeight(props.getTickFontFace(),
				NativeChartTheme.toPainterFontStyle(props.getTickFontStyle()),
				Math.clamp(props.getTickFontSize(), 6, 24));
		final float lblH = painter.measureTextHeight(props.getLabelFontFace(),
				NativeChartTheme.toPainterFontStyle(props.getLabelFontStyle()),
				Math.clamp(props.getLabelFontSize(), 6, 24));

		final int estXTicks = Math.max(2, (int) ((horizontal ? chrome.contentH() : chrome.contentW()) / 72f));
		final int estYTicks = Math.max(2, (int) ((horizontal ? chrome.contentW() : chrome.contentH()) / 42f));

		final List<NativeChartScale.Tick> xTicks = NativeChartScale.generateTicks(xBounds[0], xBounds[1],
				props.isXLogscale(), props.getXTickUnit(), estXTicks, customXVal, customXLab);
		final List<NativeChartScale.Tick> y1Ticks = NativeChartScale.generateTicks(y1Bounds[0], y1Bounds[1],
				props.isYLogscale(), props.getYTickUnit(), estYTicks, customYVal, customYLab);
		final List<NativeChartScale.Tick> y2Ticks = anySecondAxis && y2Bounds != null
				? NativeChartScale.generateTicks(y2Bounds[0], y2Bounds[1], props.isY2Logscale(), props.getY2TickUnit(),
						estYTicks, null, null)
				: null;

		final float maxLeftTickW = leftTickExtent.update(
				NativeChartLayout.measureMaxTickWidth(painter, horizontal ? xTicks : y1Ticks, props), width, height);
		final float maxRightTickW = rightTickExtent.update((!horizontal && anySecondAxis)
				? NativeChartLayout.measureMaxTickWidth(painter, y2Ticks, props) : 0f, width, height);

		final boolean leftVals = horizontal ? props.isXTickValueVisible() : props.isYTickValueVisible();
		final boolean bottomVals = horizontal ? props.isYTickValueVisible() : props.isXTickValueVisible();
		final String leftTitle = horizontal ? xLabel : yLabel;
		final String bottomTitle = horizontal ? yLabel : xLabel;

		final float leftMargin = (leftVals ? NativeChartLayout.TICK_LEN + NativeChartLayout.TICK_GAP + maxLeftTickW : 4f)
				+ (StringUtils.isNotBlank(leftTitle) ? NativeChartLayout.LABEL_GAP + lblH + 2f : 4f);
		final float rightMargin = (!horizontal && anySecondAxis)
				? (props.isY2TickValueVisible()
						? NativeChartLayout.TICK_LEN + NativeChartLayout.TICK_GAP + maxRightTickW : 4f)
						+ (StringUtils.isNotBlank(y2Label) ? NativeChartLayout.LABEL_GAP + lblH + 2f : 4f)
				: 12f;
		final float bottomMargin = (bottomVals ? NativeChartLayout.TICK_LEN + NativeChartLayout.TICK_GAP + tickH : 4f)
				+ (StringUtils.isNotBlank(bottomTitle) ? NativeChartLayout.LABEL_GAP + lblH + 2f : 4f);
		final float topMargin = 6f;

		final float plotX = chrome.contentX() + leftMargin;
		final float plotY = chrome.contentY() + topMargin;
		final float plotW = Math.max(12f, chrome.contentW() - leftMargin - rightMargin);
		final float plotH = Math.max(12f, chrome.contentH() - topMargin - bottomMargin);
		final float plotRight = plotX + plotW;
		final float plotBottom = plotY + plotH;

		final NativeChartScale.AxisScale xScale = horizontal
				? new NativeChartScale.AxisScale(xBounds[0], xBounds[1], props.isXLogscale(), plotBottom, plotY)
				: new NativeChartScale.AxisScale(xBounds[0], xBounds[1], props.isXLogscale(), plotX, plotRight);
		final NativeChartScale.AxisScale y1Scale = horizontal
				? new NativeChartScale.AxisScale(y1Bounds[0], y1Bounds[1], props.isYLogscale(), plotX, plotRight)
				: new NativeChartScale.AxisScale(y1Bounds[0], y1Bounds[1], props.isYLogscale(), plotBottom, plotY);
		final NativeChartScale.AxisScale y2Scale = (anySecondAxis && y2Bounds != null)
				? (horizontal
						? new NativeChartScale.AxisScale(y2Bounds[0], y2Bounds[1], props.isY2Logscale(), plotX,
								plotRight)
						: new NativeChartScale.AxisScale(y2Bounds[0], y2Bounds[1], props.isY2Logscale(), plotBottom,
								plotY))
				: null;

		final boolean showXGrid = props.isXTickLineVisible() && (props.getXTickUnit() > 0 || props.isGridLinesVisible());
		final boolean showYGrid = props.isYTickLineVisible() && (props.getYTickUnit() > 0 || props.isGridLinesVisible());

		// 4. Draw gridlines, axes, ticks, and titles
		NativeChartLayout.drawCartesianAxesAndGrid(painter, props, plotX, plotY, plotW, plotH, horizontal, xScale,
				xTicks, showXGrid, props.isXTickValueVisible(), xLabel, y1Scale, y1Ticks, showYGrid,
				props.isYTickValueVisible(), yLabel, maxLeftTickW, y2Scale, y2Ticks, props.isY2TickValueVisible(),
				y2Label, maxRightTickW, textRgba, bgRgba);

		// 5. Render series data (clipped strictly to [plotX..plotRight, plotY..plotBottom])
		if (anyStack && maxStackLen > 0) {
			if (stackPrev.length < maxStackLen) stackPrev = new double[maxStackLen];
			Arrays.fill(stackPrev, 0, maxStackLen, 0.0);
			Arrays.fill(stackAccum, 0, maxStackLen, 0.0);
		}

		for (final SeriesSpec sp : specs) {
			final NativeChartScale.AxisScale yScale = (sp.secondAxis && y2Scale != null) ? y2Scale : y1Scale;
			if (IKeyword.STACK.equals(sp.style) && !sp.secondAxis) {
				renderStackedSeries(scope, painter, sp, xScale, yScale, horizontal, plotX, plotY, plotRight, plotBottom);
			} else {
				renderSingleSeries(scope, painter, sp, xScale, yScale, horizontal, plotX, plotY, plotRight, plotBottom,
						bgRgba);
			}
		}

		// 6. Floating onchart legend (drawn on top of data)
		NativeChartLayout.drawOnChartLegendIfPresent(painter, chrome, props, plotX, plotY, plotW, plotH, textRgba,
				bgRgba);

		// 7. Return lightweight O(1) hover closure
		final String hxTitle = StringUtils.isNotBlank(xLabel) ? xLabel : "X";
		final String hyTitle = StringUtils.isNotBlank(yLabel) ? yLabel : "Y";
		final double xStep = xTicks.size() >= 2 ? Math.abs(xTicks.get(1).value() - xTicks.get(0).value()) : 0.01;
		final double yStep = y1Ticks.size() >= 2 ? Math.abs(y1Ticks.get(1).value() - y1Ticks.get(0).value()) : 0.01;
		return (lx, ly, sb) -> {
			if (lx < plotX || lx > plotRight || ly < plotY || ly > plotBottom) return;
			final double xv = xScale.pixelToValue(horizontal ? ly : lx);
			final double yv = y1Scale.pixelToValue(horizontal ? lx : ly);
			sb.append(hxTitle).append(' ').append(NativeChartScale.formatNumber(xv, xStep * 0.1));
			sb.append(" | ").append(hyTitle).append(' ').append(NativeChartScale.formatNumber(yv, yStep * 0.1));
		};
	}

	private void renderStackedSeries(final IScope scope, final IChartPainter painter, final SeriesSpec sp,
			final NativeChartScale.AxisScale xScale, final NativeChartScale.AxisScale yScale, final boolean horizontal,
			final float minX, final float minY, final float maxX, final float maxY) {
		final DoubleList xv = sp.serie.getXValues(scope);
		final DoubleList yv = sp.serie.getYValues(scope);
		final int n = Math.min(xv.size(), yv.size());
		if (n == 0) return;

		final double[] xa = xv.rawArray();
		final double[] ya = yv.rawArray();
		final int topFill = NativeChartTheme.withAlpha(sp.rgba, 175);
		final int botFill = NativeChartTheme.withAlpha(sp.rgba, 125);

		final int stride = n > 2000 ? Math.max(1, n / 1500) : 1;
		ensurePathCapacity(n * 2 + 8);
		int pathPts = 0;

		int prevIdx = -1;
		for (int i = 0; i < n; i++) {
			final double y = Double.isFinite(ya[i]) ? ya[i] : 0.0;
			stackPrev[i] = stackAccum[i];
			stackAccum[i] += y;

			if (i % stride != 0 && i != n - 1) continue;
			final double x = xa[i];
			if (!Double.isFinite(x)) {
				if (pathPts >= 2) drawClippedPolyline(painter, pathXY, pathPts, sp.thickness, sp.rgba, minX, minY, maxX, maxY);
				pathPts = 0;
				prevIdx = -1;
				continue;
			}

			final float pxTop = horizontal ? yScale.valueToPixel(stackAccum[i]) : xScale.valueToPixel(x);
			final float pyTop = horizontal ? xScale.valueToPixel(x) : yScale.valueToPixel(stackAccum[i]);

			if (prevIdx >= 0) {
				final double xp = xa[prevIdx];
				final float d0 = xScale.valueToPixel(xp);
				final float d1 = xScale.valueToPixel(x);
				final float top0 = yScale.valueToPixel(stackAccum[prevIdx]);
				final float top1 = yScale.valueToPixel(stackAccum[i]);
				final float bot0 = yScale.valueToPixel(stackPrev[prevIdx]);
				final float bot1 = yScale.valueToPixel(stackPrev[i]);
				emitRibbonSegment(painter, d0, d1, top0, top1, bot0, bot1, horizontal, topFill, botFill, minX, minY,
						maxX, maxY, NativeChartTheme.Z_FILL_MID);
			}

			pathXY[pathPts * 2] = pxTop;
			pathXY[pathPts * 2 + 1] = pyTop;
			pathPts++;
			prevIdx = i;
		}
		if (pathPts >= 2) {
			drawClippedPolyline(painter, pathXY, pathPts, Math.max(1.2f, sp.thickness), sp.rgba, minX, minY, maxX,
					maxY);
		}
	}

	private void renderSingleSeries(final IScope scope, final IChartPainter painter, final SeriesSpec sp,
			final NativeChartScale.AxisScale xScale, final NativeChartScale.AxisScale yScale, final boolean horizontal,
			final float minX, final float minY, final float maxX, final float maxY, final int bgRgba) {
		final DoubleList xv = sp.serie.getXValues(scope);
		final DoubleList yv = sp.serie.getYValues(scope);
		final DoubleList sv = sp.serie.getSValues(scope);
		final int n = Math.min(xv.size(), yv.size());
		if (n == 0) return;

		final double[] xa = xv.rawArray();
		final double[] ya = yv.rawArray();
		final String style = sp.style;

		// 1. XY Bar style
		if (IKeyword.BAR.equals(style)) {
			final float zeroP = yScale.valueToPixel(yScale.logScale ? Math.max(1e-6, yScale.min) : 0.0);
			final float plotSpan = horizontal ? (maxY - minY) : (maxX - minX);
			final float barHalfW = Math.clamp(plotSpan / Math.max(6f, n * 2.6f), 1.5f, 18f);
			for (int i = 0; i < n; i++) {
				if (!Double.isFinite(xa[i]) || !Double.isFinite(ya[i])) continue;
				final float domP = xScale.valueToPixel(xa[i]);
				final float valP = yScale.valueToPixel(ya[i]);
				float bx0, by0, bx1, by1;
				if (horizontal) {
					bx0 = Math.min(zeroP, valP);
					bx1 = Math.max(zeroP, valP);
					by0 = domP - barHalfW;
					by1 = domP + barHalfW;
				} else {
					bx0 = domP - barHalfW;
					bx1 = domP + barHalfW;
					by0 = Math.min(zeroP, valP);
					by1 = Math.max(zeroP, valP);
				}
				bx0 = Math.max(minX, bx0);
				bx1 = Math.min(maxX, bx1);
				by0 = Math.max(minY, by0);
				by1 = Math.min(maxY, by1);
				if (bx1 > bx0 && by1 > by0) {
					painter.drawRectSdf((bx0 + bx1) * 0.5f, (by0 + by1) * 0.5f, (bx1 - bx0) * 0.5f, (by1 - by0) * 0.5f,
							Math.min(2f, (bx1 - bx0) * 0.25f), sp.rgba, 0f, 0);
				}
			}
			return;
		}

		// 2. Build pixel path (with M4 pixel-column decimation for dense non-spline paths)
		final int pathPts;
		if (IKeyword.SPLINE.equals(style) && n >= 3) {
			pathPts = buildMonotoneSplinePath(xa, ya, n, xScale, yScale, horizontal);
		} else if (IKeyword.STEP.equals(style) && n >= 2) {
			pathPts = buildStepPath(xa, ya, n, xScale, yScale, horizontal);
		} else {
			pathPts = buildDecimatedLinePath(xa, ya, n, xScale, yScale, horizontal,
					(int) Math.max(64f, (horizontal ? (maxY - minY) : (maxX - minX)) * 1.5f));
		}

		// 3. Area under-fill or oblique 3D ribbon
		if (IKeyword.AREA.equals(style) && pathPts >= 2) {
			final float baseP = yScale.valueToPixel(yScale.logScale ? Math.max(1e-6, yScale.min) : Math.clamp(0.0, yScale.min, yScale.max));
			final int topRgba = NativeChartTheme.withAlpha(sp.rgba, 112);
			final int botRgba = NativeChartTheme.withAlpha(sp.rgba, 18);
			for (int i = 0; i < pathPts - 1; i++) {
				final float x0 = pathXY[i * 2], y0 = pathXY[i * 2 + 1];
				final float x1 = pathXY[(i + 1) * 2], y1 = pathXY[(i + 1) * 2 + 1];
				if (!Float.isFinite(x0) || !Float.isFinite(x1)) continue;
				if (horizontal) {
					emitRibbonSegment(painter, y0, y1, x0, x1, baseP, baseP, true, topRgba, botRgba, minX, minY, maxX,
							maxY, NativeChartTheme.Z_FILL_BACK);
				} else {
					emitRibbonSegment(painter, x0, x1, y0, y1, baseP, baseP, false, topRgba, botRgba, minX, minY, maxX,
							maxY, NativeChartTheme.Z_FILL_BACK);
				}
			}
		} else if (IKeyword.THREE_D.equals(style) && pathPts >= 2) {
			final float dx = 7f * NativeChartTheme.OBLIQUE_COS;
			final float dy = -7f * NativeChartTheme.OBLIQUE_SIN;
			final int wallRgba = NativeChartTheme.withAlpha(NativeChartTheme.adjustLightness(sp.rgba, -0.18f), 195);
			for (int i = 0; i < pathPts - 1; i++) {
				final float x0 = pathXY[i * 2], y0 = pathXY[i * 2 + 1];
				final float x1 = pathXY[(i + 1) * 2], y1 = pathXY[(i + 1) * 2 + 1];
				if (!Float.isFinite(x0) || !Float.isFinite(x1)) continue;
				emitClippedQuad(painter, x0, y0, x1, y1, x1 + dx, y1 + dy, x0 + dx, y0 + dy, wallRgba, wallRgba, minX,
						minY, maxX, maxY, NativeChartTheme.Z_FILL_MID);
			}
		}

		// 4. Primary stroke
		if (sp.showLine && pathPts >= 2) {
			drawClippedPolyline(painter, pathXY, pathPts, sp.thickness, sp.rgba, minX, minY, maxX, maxY);
		} else if (sp.showLine && pathPts == 1 && !sp.showMarker) {
			final float px = pathXY[0], py = pathXY[1];
			if (px >= minX && px <= maxX && py >= minY && py <= maxY) {
				painter.drawEllipseSdf(px, py, Math.max(1.5f, sp.thickness), Math.max(1.5f, sp.thickness), sp.rgba, 0f,
						0);
			}
		}

		// 5. X / Y Error bars
		final boolean useXErr = sp.serie.isUseXErrValues();
		final boolean useYErr = sp.serie.isUseYErrValues();
		if (useXErr || useYErr) {
			final int errRgba = NativeChartTheme.multiplyAlpha(sp.rgba, 0.78f);
			final float errStride = n > 1000 ? Math.max(1, n / 500) : 1;
			final float capHalf = 3.0f;
			for (int i = 0; i < n; i += (int) errStride) {
				if (!Double.isFinite(xa[i]) || !Double.isFinite(ya[i])) continue;
				final float px = horizontal ? yScale.valueToPixel(ya[i]) : xScale.valueToPixel(xa[i]);
				final float py = horizontal ? xScale.valueToPixel(xa[i]) : yScale.valueToPixel(ya[i]);
				if (useYErr && i < sp.serie.yerrvaluesmin.size() && i < sp.serie.yerrvaluesmax.size()) {
					final float pLo = yScale.valueToPixel(sp.serie.yerrvaluesmin.get(i));
					final float pHi = yScale.valueToPixel(sp.serie.yerrvaluesmax.get(i));
					if (horizontal) {
						drawClippedSegment(painter, pLo, py, pHi, py, 1.15f, errRgba, minX, minY, maxX, maxY);
						drawClippedSegment(painter, pLo, py - capHalf, pLo, py + capHalf, 1.15f, errRgba, minX, minY,
								maxX, maxY);
						drawClippedSegment(painter, pHi, py - capHalf, pHi, py + capHalf, 1.15f, errRgba, minX, minY,
								maxX, maxY);
					} else {
						drawClippedSegment(painter, px, pLo, px, pHi, 1.15f, errRgba, minX, minY, maxX, maxY);
						drawClippedSegment(painter, px - capHalf, pLo, px + capHalf, pLo, 1.15f, errRgba, minX, minY,
								maxX, maxY);
						drawClippedSegment(painter, px - capHalf, pHi, px + capHalf, pHi, 1.15f, errRgba, minX, minY,
								maxX, maxY);
					}
				}
				if (useXErr && i < sp.serie.xerrvaluesmin.size() && i < sp.serie.xerrvaluesmax.size()) {
					final float pLo = xScale.valueToPixel(sp.serie.xerrvaluesmin.get(i));
					final float pHi = xScale.valueToPixel(sp.serie.xerrvaluesmax.get(i));
					if (horizontal) {
						drawClippedSegment(painter, px, pLo, px, pHi, 1.15f, errRgba, minX, minY, maxX, maxY);
						drawClippedSegment(painter, px - capHalf, pLo, px + capHalf, pLo, 1.15f, errRgba, minX, minY,
								maxX, maxY);
						drawClippedSegment(painter, px - capHalf, pHi, px + capHalf, pHi, 1.15f, errRgba, minX, minY,
								maxX, maxY);
					} else {
						drawClippedSegment(painter, pLo, py, pHi, py, 1.15f, errRgba, minX, minY, maxX, maxY);
						drawClippedSegment(painter, pLo, py - capHalf, pLo, py + capHalf, 1.15f, errRgba, minX, minY,
								maxX, maxY);
						drawClippedSegment(painter, pHi, py - capHalf, pHi, py + capHalf, 1.15f, errRgba, minX, minY,
								maxX, maxY);
					}
				}
			}
		}

		// 6. Data markers (with pixel deduplication on dense fixed-size series)
		if (sp.showMarker) {
			final float baseRadius = Math.clamp(sp.thickness * 1.45f + 1.1f, 2.5f, 7.5f);
			final boolean dedup = !sp.useSize && n > 512;
			int lastPx = Integer.MIN_VALUE, lastPy = Integer.MIN_VALUE;
			for (int i = 0; i < n; i++) {
				if (!Double.isFinite(xa[i]) || !Double.isFinite(ya[i])) continue;
				final float px = horizontal ? yScale.valueToPixel(ya[i]) : xScale.valueToPixel(xa[i]);
				final float py = horizontal ? xScale.valueToPixel(xa[i]) : yScale.valueToPixel(ya[i]);
				if (px < minX || px > maxX || py < minY || py > maxY) continue;

				if (dedup) {
					final int ipx = Math.round(px);
					final int ipy = Math.round(py);
					if (ipx == lastPx && ipy == lastPy) continue;
					lastPx = ipx;
					lastPy = ipy;
				}
				float r = baseRadius;
				if (sp.useSize && i < sv.size()) {
					final double sVal = sv.get(i);
					if (Double.isFinite(sVal)) {
						r = Math.clamp((float) (3.0 * sVal), 1.5f, 42f);
					}
				}
				NativeChartTheme.drawMarker(painter, sp.markerShape, px, py, r, sp.rgba, sp.fillMarker,
						sp.showLine ? bgRgba : 0, markerScratch8);
			}
		}
	}

	/**
	 * Builds a pixel-space path using M4 per-pixel-column {@code [first, min, max, last]} envelope decimation whenever
	 * {@code n > threshold}, preserving exact visual peaks and troughs at minimal GPU segment count.
	 */
	private int buildDecimatedLinePath(final double[] xa, final double[] ya, final int n,
			final NativeChartScale.AxisScale xScale, final NativeChartScale.AxisScale yScale, final boolean horizontal,
			final int threshold) {
		if (n <= threshold) {
			ensurePathCapacity(n * 2);
			int out = 0;
			for (int i = 0; i < n; i++) {
				if (!Double.isFinite(xa[i]) || !Double.isFinite(ya[i])) {
					if (out > 0 && Float.isFinite(pathXY[(out - 1) * 2])) {
						pathXY[out * 2] = Float.NaN;
						pathXY[out * 2 + 1] = Float.NaN;
						out++;
					}
					continue;
				}
				pathXY[out * 2] = horizontal ? yScale.valueToPixel(ya[i]) : xScale.valueToPixel(xa[i]);
				pathXY[out * 2 + 1] = horizontal ? xScale.valueToPixel(xa[i]) : yScale.valueToPixel(ya[i]);
				out++;
			}
			return out;
		}

		// Column-bucket M4 decimation works cleanly for monotonic and piecewise-monotonic series (e.g. series with
		// leading axis-anchor prefixes or daily wrap-arounds), preserving exact reversal vertices without skipping
		// turning points. Only dense oscillating 2D XY loops (>16 x-reversals) fall back to uniform stride decimation.
		int reversals = 0;
		double prevX = Double.NEGATIVE_INFINITY;
		for (int i = 0; i < n; i++) {
			if (!Double.isFinite(xa[i])) continue;
			if (xa[i] < prevX) {
				if (++reversals > 16) break;
			}
			prevX = xa[i];
		}

		if (reversals > 16) {
			final int stride = Math.max(1, n / threshold);
			ensurePathCapacity((n / stride + 16) * 2);
			int out = 0;
			int runStart = -1;
			for (int i = 0; i < n; i++) {
				final boolean finite = Double.isFinite(xa[i]) && Double.isFinite(ya[i]);
				if (!finite) {
					if (runStart >= 0) {
						// Emit the final point of the finite run if stride did not land on it, then break the polyline.
						final int lastIdx = i - 1;
						if (lastIdx > runStart && (lastIdx - runStart) % stride != 0) {
							ensurePathCapacity((out + 3) * 2);
							pathXY[out * 2] = horizontal ? yScale.valueToPixel(ya[lastIdx])
									: xScale.valueToPixel(xa[lastIdx]);
							pathXY[out * 2 + 1] = horizontal ? xScale.valueToPixel(xa[lastIdx])
									: yScale.valueToPixel(ya[lastIdx]);
							out++;
						}
						if (out > 0 && Float.isFinite(pathXY[(out - 1) * 2])) {
							ensurePathCapacity((out + 2) * 2);
							pathXY[out * 2] = Float.NaN;
							pathXY[out * 2 + 1] = Float.NaN;
							out++;
						}
						runStart = -1;
					}
					continue;
				}
				if (runStart < 0) {
					runStart = i;
				}
				if ((i - runStart) % stride == 0 || i == n - 1) {
					ensurePathCapacity((out + 2) * 2);
					pathXY[out * 2] = horizontal ? yScale.valueToPixel(ya[i]) : xScale.valueToPixel(xa[i]);
					pathXY[out * 2 + 1] = horizontal ? xScale.valueToPixel(xa[i]) : yScale.valueToPixel(ya[i]);
					out++;
				}
			}
			return out;
		}

		ensurePathCapacity(Math.min(n, threshold * 5 + 32) * 2);
		int out = 0;
		boolean hasBucket = false;
		int bucketCol = Integer.MIN_VALUE;
		int bCount = 0;
		float bFirstX = 0f, bFirstY = 0f;
		float bMinX = 0f, bMinY = 0f;
		float bMaxX = 0f, bMaxY = 0f;
		float bLastX = 0f, bLastY = 0f;
		int bMinOrd = 0, bMaxOrd = 0;

		for (int i = 0; i < n; i++) {
			if (!Double.isFinite(xa[i]) || !Double.isFinite(ya[i])) {
				if (hasBucket) {
					out = flushM4Bucket(out, horizontal, bCount, bFirstX, bFirstY, bMinX, bMinY, bMaxX, bMaxY, bLastX,
							bLastY, bMinOrd, bMaxOrd);
					hasBucket = false;
				}
				if (out > 0 && Float.isFinite(pathXY[(out - 1) * 2])) {
					ensurePathCapacity((out + 2) * 2);
					pathXY[out * 2] = Float.NaN;
					pathXY[out * 2 + 1] = Float.NaN;
					out++;
				}
				continue;
			}
			final float px = horizontal ? yScale.valueToPixel(ya[i]) : xScale.valueToPixel(xa[i]);
			final float py = horizontal ? xScale.valueToPixel(xa[i]) : yScale.valueToPixel(ya[i]);
			final int col = Math.round(horizontal ? py : px);
			final float sec = horizontal ? px : py;

			if (!hasBucket) {
				hasBucket = true;
				bucketCol = col;
				bCount = 1;
				bFirstX = bMinX = bMaxX = bLastX = px;
				bFirstY = bMinY = bMaxY = bLastY = py;
				bMinOrd = bMaxOrd = 0;
			} else if (col == bucketCol) {
				final float curMin = horizontal ? bMinX : bMinY;
				final float curMax = horizontal ? bMaxX : bMaxY;
				if (sec < curMin) { bMinX = px; bMinY = py; bMinOrd = bCount; }
				if (sec > curMax) { bMaxX = px; bMaxY = py; bMaxOrd = bCount; }
				bLastX = px;
				bLastY = py;
				bCount++;
			} else {
				out = flushM4Bucket(out, horizontal, bCount, bFirstX, bFirstY, bMinX, bMinY, bMaxX, bMaxY, bLastX,
						bLastY, bMinOrd, bMaxOrd);
				bucketCol = col;
				bCount = 1;
				bFirstX = bMinX = bMaxX = bLastX = px;
				bFirstY = bMinY = bMaxY = bLastY = py;
				bMinOrd = bMaxOrd = 0;
			}
		}
		if (hasBucket) {
			out = flushM4Bucket(out, horizontal, bCount, bFirstX, bFirstY, bMinX, bMinY, bMaxX, bMaxY, bLastX, bLastY,
					bMinOrd, bMaxOrd);
		}
		return out;
	}

	private int flushM4Bucket(int out, final boolean horizontal, final int bCount, final float bFirstX,
			final float bFirstY, final float bMinX, final float bMinY, final float bMaxX, final float bMaxY,
			final float bLastX, final float bLastY, final int bMinOrd, final int bMaxOrd) {
		ensurePathCapacity((out + 5) * 2);
		if (bCount == 1 || (horizontal ? Math.abs(bMaxX - bMinX) < 0.25f : Math.abs(bMaxY - bMinY) < 0.25f)) {
			pathXY[out * 2] = bLastX;
			pathXY[out * 2 + 1] = bLastY;
			return out + 1;
		}
		pathXY[out * 2] = bFirstX;
		pathXY[out * 2 + 1] = bFirstY;
		out++;
		if (bMinOrd <= bMaxOrd) {
			pathXY[out * 2] = bMinX;
			pathXY[out * 2 + 1] = bMinY;
			out++;
			pathXY[out * 2] = bMaxX;
			pathXY[out * 2 + 1] = bMaxY;
			out++;
		} else {
			pathXY[out * 2] = bMaxX;
			pathXY[out * 2 + 1] = bMaxY;
			out++;
			pathXY[out * 2] = bMinX;
			pathXY[out * 2 + 1] = bMinY;
			out++;
		}
		pathXY[out * 2] = bLastX;
		pathXY[out * 2 + 1] = bLastY;
		return out + 1;
	}

	private int buildStepPath(final double[] xa, final double[] ya, final int n,
			final NativeChartScale.AxisScale xScale, final NativeChartScale.AxisScale yScale,
			final boolean horizontal) {
		final int stride = n > 2000 ? Math.max(1, n / 1500) : 1;
		ensurePathCapacity((n / stride + 4) * 4);
		int out = 0;
		float prevPx = Float.NaN, prevPy = Float.NaN;
		for (int i = 0; i < n; i += stride) {
			if (!Double.isFinite(xa[i]) || !Double.isFinite(ya[i])) {
				if (out > 0 && Float.isFinite(pathXY[(out - 1) * 2])) {
					ensurePathCapacity((out + 2) * 2);
					pathXY[out * 2] = Float.NaN;
					pathXY[out * 2 + 1] = Float.NaN;
					out++;
				}
				prevPx = Float.NaN;
				continue;
			}
			final float px = horizontal ? yScale.valueToPixel(ya[i]) : xScale.valueToPixel(xa[i]);
			final float py = horizontal ? xScale.valueToPixel(xa[i]) : yScale.valueToPixel(ya[i]);
			ensurePathCapacity((out + 3) * 2);
			if (Float.isFinite(prevPx)) {
				pathXY[out * 2] = horizontal ? prevPx : px;
				pathXY[out * 2 + 1] = horizontal ? py : prevPy;
				out++;
			}
			pathXY[out * 2] = px;
			pathXY[out * 2 + 1] = py;
			out++;
			prevPx = px;
			prevPy = py;
		}
		return out;
	}

	/**
	 * Fritsch-Carlson monotone cubic Hermite spline interpolation in pixel space (falls back to centripetal Catmull-Rom
	 * when domain coordinates are non-monotonic, e.g. general {@code xy} phase portraits).
	 */
	private int buildMonotoneSplinePath(final double[] xa, final double[] ya, final int n,
			final NativeChartScale.AxisScale xScale, final NativeChartScale.AxisScale yScale,
			final boolean horizontal) {
		final int stride = n > 600 ? Math.max(1, n / 400) : 1;
		final float[] kx = new float[n / stride + 2];
		final float[] ky = new float[n / stride + 2];
		int m = 0;
		boolean monoX = true;
		for (int i = 0; i < n; i += stride) {
			if (!Double.isFinite(xa[i]) || !Double.isFinite(ya[i])) continue;
			final float px = horizontal ? yScale.valueToPixel(ya[i]) : xScale.valueToPixel(xa[i]);
			final float py = horizontal ? xScale.valueToPixel(xa[i]) : yScale.valueToPixel(ya[i]);
			if (m > 0) {
				final float dDom = horizontal ? (ky[m - 1] - py) : (px - kx[m - 1]);
				if (Math.abs(dDom) < 0.25f && Math.abs(py - ky[m - 1]) < 0.25f) continue;
				if (dDom <= 0.1f) monoX = false;
			}
			kx[m] = px;
			ky[m] = py;
			m++;
		}
		if (m < 3) {
			ensurePathCapacity(m * 2);
			for (int i = 0; i < m; i++) {
				pathXY[i * 2] = kx[i];
				pathXY[i * 2 + 1] = ky[i];
			}
			return m;
		}

		if (!monoX || horizontal) {
			// Parametric Catmull-Rom for general 2D XY loops or reversed axes
			ensurePathCapacity(m * 8 * 2);
			int out = 0;
			for (int i = 0; i < m - 1; i++) {
				final float p0x = kx[Math.max(0, i - 1)], p0y = ky[Math.max(0, i - 1)];
				final float p1x = kx[i], p1y = ky[i];
				final float p2x = kx[i + 1], p2y = ky[i + 1];
				final float p3x = kx[Math.min(m - 1, i + 2)], p3y = ky[Math.min(m - 1, i + 2)];
				final float dist = (float) Math.hypot(p2x - p1x, p2y - p1y);
				final int steps = Math.clamp((int) (dist / 5f), 2, 10);
				ensurePathCapacity((out + steps + 2) * 2);
				for (int s = 0; s < steps; s++) {
					final float t = (float) s / steps;
					final float t2 = t * t, t3 = t2 * t;
					pathXY[out * 2] = 0.5f * ((2f * p1x) + (-p0x + p2x) * t + (2f * p0x - 5f * p1x + 4f * p2x - p3x) * t2
							+ (-p0x + 3f * p1x - 3f * p2x + p3x) * t3);
					pathXY[out * 2 + 1] = 0.5f * ((2f * p1y) + (-p0y + p2y) * t
							+ (2f * p0y - 5f * p1y + 4f * p2y - p3y) * t2
							+ (-p0y + 3f * p1y - 3f * p2y + p3y) * t3);
					out++;
				}
			}
			pathXY[out * 2] = kx[m - 1];
			pathXY[out * 2 + 1] = ky[m - 1];
			return out + 1;
		}

		// Fritsch-Carlson monotone cubic tangents (zero false overshoot)
		final float[] d = new float[m - 1];
		final float[] tang = new float[m];
		for (int i = 0; i < m - 1; i++) {
			d[i] = (ky[i + 1] - ky[i]) / Math.max(1e-4f, kx[i + 1] - kx[i]);
		}
		tang[0] = d[0];
		tang[m - 1] = d[m - 2];
		for (int i = 1; i < m - 1; i++) {
			tang[i] = (d[i - 1] * d[i] <= 0f) ? 0f : 0.5f * (d[i - 1] + d[i]);
		}
		for (int i = 0; i < m - 1; i++) {
			if (Math.abs(d[i]) < 1e-6f) {
				tang[i] = 0f;
				tang[i + 1] = 0f;
			} else {
				final float a = tang[i] / d[i];
				final float b = tang[i + 1] / d[i];
				final float sq = a * a + b * b;
				if (sq > 9f) {
					final float tau = 3f / (float) Math.sqrt(sq);
					tang[i] = tau * a * d[i];
					tang[i + 1] = tau * b * d[i];
				}
			}
		}

		ensurePathCapacity(m * 8 * 2);
		int out = 0;
		for (int i = 0; i < m - 1; i++) {
			final float h = kx[i + 1] - kx[i];
			final int steps = Math.clamp((int) (Math.hypot(h, ky[i + 1] - ky[i]) / 5f), 2, 10);
			ensurePathCapacity((out + steps + 2) * 2);
			for (int s = 0; s < steps; s++) {
				final float t = (float) s / steps;
				final float t2 = t * t, t3 = t2 * t;
				final float h00 = 2f * t3 - 3f * t2 + 1f;
				final float h10 = t3 - 2f * t2 + t;
				final float h01 = -2f * t3 + 3f * t2;
				final float h11 = t3 - t2;
				pathXY[out * 2] = kx[i] + t * h;
				pathXY[out * 2 + 1] = h00 * ky[i] + h10 * h * tang[i] + h01 * ky[i + 1] + h11 * h * tang[i + 1];
				out++;
			}
		}
		pathXY[out * 2] = kx[m - 1];
		pathXY[out * 2 + 1] = ky[m - 1];
		return out + 1;
	}

	/**
	 * Clips a multi-point polyline (potentially containing {@code NaN} gap sentinels) against {@code plotArea} and emits
	 * contiguous visible sub-runs with smooth round joins.
	 */
	private void drawClippedPolyline(final IChartPainter painter, final float[] xy, final int count,
			final float widthPx, final int rgba, final float minX, final float minY, final float maxX,
			final float maxY) {
		if (count < 2) return;
		if (clipRunXY.length < count * 4 + 8) {
			clipRunXY = new float[count * 4 + 8];
		}
		int runPts = 0;
		for (int i = 0; i < count - 1; i++) {
			final float x0 = xy[i * 2], y0 = xy[i * 2 + 1];
			final float x1 = xy[(i + 1) * 2], y1 = xy[(i + 1) * 2 + 1];
			if (!Float.isFinite(x0) || !Float.isFinite(y0) || !Float.isFinite(x1) || !Float.isFinite(y1)) {
				if (runPts >= 2) {
					painter.drawPolyline(clipRunXY, runPts, false, widthPx, rgba, IChartPainter.LINE_SOLID, true);
				}
				runPts = 0;
				continue;
			}
			if (NativeChartScale.clipSegment(x0, y0, x1, y1, minX, minY, maxX, maxY, segClip4)) {
				final float cx0 = segClip4[0], cy0 = segClip4[1];
				final float cx1 = segClip4[2], cy1 = segClip4[3];
				if (runPts > 0 && (Math.abs(clipRunXY[(runPts - 1) * 2] - cx0) > 1e-3f
						|| Math.abs(clipRunXY[(runPts - 1) * 2 + 1] - cy0) > 1e-3f)) {
					if (runPts >= 2) {
						painter.drawPolyline(clipRunXY, runPts, false, widthPx, rgba, IChartPainter.LINE_SOLID, true);
					}
					runPts = 0;
				}
				if (runPts == 0) {
					clipRunXY[0] = cx0;
					clipRunXY[1] = cy0;
					runPts = 1;
				}
				clipRunXY[runPts * 2] = cx1;
				clipRunXY[runPts * 2 + 1] = cy1;
				runPts++;
			} else if (runPts > 0) {
				if (runPts >= 2) {
					painter.drawPolyline(clipRunXY, runPts, false, widthPx, rgba, IChartPainter.LINE_SOLID, true);
				}
				runPts = 0;
			}
		}
		if (runPts >= 2) {
			painter.drawPolyline(clipRunXY, runPts, false, widthPx, rgba, IChartPainter.LINE_SOLID, true);
		}
	}

	private void drawClippedSegment(final IChartPainter painter, final float x0, final float y0, final float x1,
			final float y1, final float widthPx, final int rgba, final float minX, final float minY, final float maxX,
			final float maxY) {
		if (NativeChartScale.clipSegment(x0, y0, x1, y1, minX, minY, maxX, maxY, segClip4)) {
			painter.drawLine(segClip4[0], segClip4[1], segClip4[2], segClip4[3], widthPx, rgba,
					IChartPainter.LINE_SOLID, true);
		}
	}

	/**
	 * Emits a clipped area/stack ribbon slice between domain positions {@code [d0, d1]} and range edges
	 * {@code (top0->top1)} vs {@code (bot0->bot1)}, splitting at any edge crossing so self-intersecting bowtie quads
	 * never produce fan-triangulation artifacts across the zero baseline.
	 */
	private void emitRibbonSegment(final IChartPainter painter, final float d0, final float d1, final float top0,
			final float top1, final float bot0, final float bot1, final boolean horizontal, final int topRgba,
			final int botRgba, final float minX, final float minY, final float maxX, final float maxY,
			final int zLayer) {
		final float diff0 = top0 - bot0;
		final float diff1 = top1 - bot1;
		if (diff0 * diff1 < -1e-6f) {
			final float denom = (top1 - top0) - (bot1 - bot0);
			if (Math.abs(denom) > 1e-6f) {
				final float t = Math.clamp((bot0 - top0) / denom, 0f, 1f);
				final float dMid = d0 + t * (d1 - d0);
				final float vMid = top0 + t * (top1 - top0);
				if (horizontal) {
					emitClippedTri(painter, top0, d0, vMid, dMid, bot0, d0, topRgba, botRgba, true, minX, minY, maxX,
							maxY, zLayer);
					emitClippedTri(painter, vMid, dMid, top1, d1, bot1, d1, topRgba, botRgba, true, minX, minY, maxX,
							maxY, zLayer);
				} else {
					emitClippedTri(painter, d0, top0, dMid, vMid, d0, bot0, topRgba, botRgba, false, minX, minY, maxX,
							maxY, zLayer);
					emitClippedTri(painter, dMid, vMid, d1, top1, d1, bot1, topRgba, botRgba, false, minX, minY, maxX,
							maxY, zLayer);
				}
				return;
			}
		}
		if (horizontal) {
			emitClippedPolygon4(painter, top0, d0, top1, d1, bot1, d1, bot0, d0, topRgba, botRgba, true, minX, minY,
					maxX, maxY, zLayer);
		} else {
			emitClippedPolygon4(painter, d0, top0, d1, top1, d1, bot1, d0, bot0, topRgba, botRgba, false, minX, minY,
					maxX, maxY, zLayer);
		}
	}

	private void emitClippedTri(final IChartPainter painter, final float x0, final float y0, final float x1,
			final float y1, final float x2, final float y2, final int topRgba, final int botRgba,
			final boolean horizontal, final float minX, final float minY, final float maxX, final float maxY,
			final int zLayer) {
		polyIn12[0] = x0; polyIn12[1] = y0;
		polyIn12[2] = x1; polyIn12[3] = y1;
		polyIn12[4] = x2; polyIn12[5] = y2;
		emitClippedPolyVerts(painter, 3, topRgba, botRgba, horizontal, minX, minY, maxX, maxY, zLayer);
	}

	private void emitClippedQuad(final IChartPainter painter, final float x0, final float y0, final float x1,
			final float y1, final float x2, final float y2, final float x3, final float y3, final int topRgba,
			final int botRgba, final float minX, final float minY, final float maxX, final float maxY,
			final int zLayer) {
		emitClippedPolygon4(painter, x0, y0, x1, y1, x2, y2, x3, y3, topRgba, botRgba, false, minX, minY, maxX, maxY,
				zLayer);
	}

	private void emitClippedPolygon4(final IChartPainter painter, final float x0, final float y0, final float x1,
			final float y1, final float x2, final float y2, final float x3, final float y3, final int topRgba,
			final int botRgba, final boolean horizontal, final float minX, final float minY, final float maxX,
			final float maxY, final int zLayer) {
		polyIn12[0] = x0; polyIn12[1] = y0;
		polyIn12[2] = x1; polyIn12[3] = y1;
		polyIn12[4] = x2; polyIn12[5] = y2;
		polyIn12[6] = x3; polyIn12[7] = y3;
		emitClippedPolyVerts(painter, 4, topRgba, botRgba, horizontal, minX, minY, maxX, maxY, zLayer);
	}

	private void emitClippedPolyVerts(final IChartPainter painter, final int inVerts, final int topRgba,
			final int botRgba, final boolean horizontal, final float minX, final float minY, final float maxX,
			final float maxY, final int zLayer) {
		final int clipped = NativeChartScale.clipPolygonToRect(polyIn12, inVerts, minX, minY, maxX, maxY, polyTmp24,
				polyOut24);
		if (clipped < 3) return;
		final float rSpan = Math.max(1f, horizontal ? (maxX - minX) : (maxY - minY));
		final float fx0 = polyOut24[0], fy0 = polyOut24[1];
		final float t0 = horizontal ? (maxX - fx0) / rSpan : (fy0 - minY) / rSpan;
		final int c0 = topRgba == botRgba ? topRgba : NativeChartTheme.lerpRgba(topRgba, botRgba, t0);
		for (int i = 1; i < clipped - 1; i++) {
			final float fx1 = polyOut24[i * 2], fy1 = polyOut24[i * 2 + 1];
			final float fx2 = polyOut24[(i + 1) * 2], fy2 = polyOut24[(i + 1) * 2 + 1];
			final float t1 = horizontal ? (maxX - fx1) / rSpan : (fy1 - minY) / rSpan;
			final float t2 = horizontal ? (maxX - fx2) / rSpan : (fy2 - minY) / rSpan;
			final int c1 = topRgba == botRgba ? topRgba : NativeChartTheme.lerpRgba(topRgba, botRgba, t1);
			final int c2 = topRgba == botRgba ? topRgba : NativeChartTheme.lerpRgba(topRgba, botRgba, t2);
			painter.addTriangle(fx0, fy0, c0, fx1, fy1, c1, fx2, fy2, c2, zLayer);
		}
	}

	private static String normalizeStyle(final String rawStyle, final int chartKind) {
		if (rawStyle == null || IKeyword.DEFAULT.equals(rawStyle)) {
			return ChartPreferences.CHART_SERIES_STYLE.getValue();
		}
		return rawStyle;
	}

	private static String resolveXLabel(final ChartProperties props, final int chartKind) {
		final String lbl = props.getXLabel();
		if (lbl == null && chartKind == ChartOutput.SERIES_CHART) return "time";
		return lbl;
	}

	private void ensurePathCapacity(final int neededFloats) {
		if (neededFloats <= pathXY.length) return;
		pathXY = Arrays.copyOf(pathXY, Math.max(neededFloats, pathXY.length * 2));
	}
}
