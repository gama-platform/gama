/*******************************************************************************************************
 *
 * NativePolarMatrixRenderer.java, in gama.extension.charts, is part of the source code of the GAMA modeling and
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
import java.util.Locale;

import org.apache.commons.lang3.StringUtils;

import gama.annotations.constants.IKeyword;
import gama.api.runtime.scope.IScope;
import gama.api.types.color.GamaColorFactory;
import gama.api.types.color.IColor;
import gama.api.types.list.IList;
import gama.api.ui.displays.IChartPainter;

/**
 * Native OpenGL4 renderer for polar/radial charts ({@code pie} and {@code radar}) and 2D matrix {@code heatmap} charts.
 */
final class NativePolarMatrixRenderer {

	private final NativeChartLayout.StableExtent heatLeftTickExtent = new NativeChartLayout.StableExtent();
	private final NativeChartLayout.StableExtent heatZTickExtent = new NativeChartLayout.StableExtent();

	private static final float TWO_PI = (float) (Math.PI * 2.0);
	private static final float HALF_PI = (float) (Math.PI * 0.5);

	private final float[] markerScratch8 = new float[8];
	private float[] ringScratchXY = new float[256];

	NativeChartLayout.HoverTarget render(final IScope scope, final IChartPainter painter, final ChartOutput chart,
			final int width, final int height) {
		return switch (chart.getChartType()) {
			case ChartOutput.PIE_CHART -> renderPie(scope, painter, chart, width, height);
			case ChartOutput.RADAR_CHART -> renderRadar(scope, painter, chart, width, height);
			case ChartOutput.HEATMAP_CHART -> renderHeatmap(scope, painter, chart, width, height);
			default -> null;
		};
	}

	// =========================================================================
	// 1. PIE CHART (default, ring, exploded, oblique 3d + collision-free callouts)
	// =========================================================================

	private record PieSlice(String label, double value, float startRad, float sweepRad, int rgba, boolean exploded) {}

	private static final class Callout {
		final String text;
		final float anchorX, anchorY;
		final float elbowX;
		float labelY;
		final boolean rightSide;

		Callout(final String text, final float anchorX, final float anchorY, final float elbowX, final float elbowY,
				final boolean rightSide) {
			this.text = text;
			this.anchorX = anchorX;
			this.anchorY = anchorY;
			this.elbowX = elbowX;
			this.labelY = elbowY;
			this.rightSide = rightSide;
		}
	}

	private NativeChartLayout.HoverTarget renderPie(final IScope scope, final IChartPainter painter,
			final ChartOutput chart, final int width, final int height) {
		final ChartDataSet dataset = chart.getChartdataset();
		final ChartProperties props = chart.getProperties();
		if (dataset == null || props == null) return null;

		final int bgRgba = NativeChartTheme.pack(props.getBackgroundColor());
		final boolean darkBg = NativeChartTheme.isDarkBackground(bgRgba);
		final int textRgba = NativeChartTheme.pack(props.getTextColor(),
				darkBg ? IChartPainter.packRgba(241, 245, 249, 255) : IChartPainter.packRgba(44, 62, 80, 255));

		final String pos = props.getSeriesLabelPosition() == null ? IKeyword.DEFAULT : props.getSeriesLabelPosition();
		final boolean externalLegend = "legend".equals(pos) || "bottom".equals(pos)
				|| IKeyword.TOP.equals(pos) || IKeyword.LEFT.equals(pos) || IKeyword.RIGHT.equals(pos);
		final boolean showCallouts = !externalLegend && !"none".equals(pos);

		final List<NativeChartLayout.LegendItem> legendItems = externalLegend
				? NativeChartLayout.collectSeriesLegendItems(scope, dataset, true) : List.of();
		final NativeChartLayout.ChromeBox chrome = NativeChartLayout.layoutAndDrawOuterChrome(painter, width, height,
				chart.getName(), props, legendItems, externalLegend ? pos : "none");

		final String style = props.getStyle() == null ? IKeyword.DEFAULT : props.getStyle();
		final boolean isRing = IKeyword.RING.equals(style);
		final boolean isExploded = IKeyword.EXPLODED.equals(style);
		final boolean is3D = IKeyword.THREE_D.equals(style);

		// Collect non-negative slice values
		final List<String> names = new ArrayList<>();
		final List<Double> vals = new ArrayList<>();
		final List<Integer> cols = new ArrayList<>();
		final List<Boolean> expl = new ArrayList<>();
		double sum = 0.0;
		int idx = 0;
		for (final String id : dataset.getDataSeriesIds(scope)) {
			final ChartDataSeries s = dataset.getDataSeries(scope, id);
			if (s == null) continue;
			final DoubleList yv = s.getYValues(scope);
			final double v = yv.isEmpty() ? 0.0 : yv.get(yv.size() - 1);
			if (Double.isFinite(v) && v > 0.0) {
				final Comparable<?> leg = s.getSerieLegend(scope);
				names.add(leg == null ? "" : leg.toString());
				vals.add(v);
				cols.add(NativeChartTheme.pack(s.getMycolor(),
						NativeChartTheme.pack(ChartProperties.getDefaultSeriesColor(scope, idx))));
				expl.add(isExploded || IKeyword.EXPLODED.equals(s.getStyle(scope)));
				sum += v;
			}
			idx++;
		}

		final String tickFace = props.getTickFontFace();
		final int tickStyle = NativeChartTheme.toPainterFontStyle(props.getTickFontStyle());
		final float tickSize = Math.clamp(props.getTickFontSize(), 6, 20);
		float maxCalloutW = 0f;
		if (showCallouts && sum > 0.0) {
			for (int i = 0; i < vals.size(); i++) {
				if (StringUtils.isBlank(names.get(i)) || vals.get(i) / sum * TWO_PI < 0.03) continue;
				final String sample = names.get(i) + " = " + NativeChartScale.formatNumber(vals.get(i), 0.01) + " ("
						+ String.format(Locale.ROOT, "%.0f%%", vals.get(i) / sum * 100.0) + ")";
				maxCalloutW = Math.max(maxCalloutW, painter.measureTextWidth(sample, tickFace, tickStyle, tickSize));
			}
		}

		final float cx = chrome.contentX() + chrome.contentW() * 0.5f;
		final float cy = chrome.contentY() + chrome.contentH() * (is3D ? 0.47f : 0.5f);
		// The callout reserve depends only on the nominal font size and the content box, never on the label texts:
		// otherwise the pie radius pulses whenever values (and thus label widths) change between steps. Labels that
		// do not fit are shrunk (then elided) instead.
		final float calloutMarginX = showCallouts
				? Math.clamp(tickSize * 11f + 18f, 36f, Math.max(36f, chrome.contentW() * 0.32f)) : 14f;
		final float calloutMarginY = showCallouts ? 22f : 10f;
		final float maxRx = Math.max(12f, (chrome.contentW() * 0.5f - calloutMarginX) / (isExploded ? 1.16f : 1f));
		final float maxRy = Math.max(12f, (chrome.contentH() * 0.5f - calloutMarginY) / (isExploded ? 1.16f : 1f));
		final float aspectY = is3D ? 0.68f : 1.0f;
		final float rx = Math.min(maxRx, maxRy / aspectY);
		final float ry = rx * aspectY;
		final float innerRatio = isRing ? 0.54f : 0f;
		final float depth3D = is3D ? Math.clamp(rx * 0.16f, 6f, 20f) : 0f;

		if (sum <= 0.0 || vals.isEmpty()) {
			final int muted = NativeChartTheme.resolveGridColor(props.getAxesColor(), bgRgba);
			painter.drawEllipseSdf(cx, cy, rx * 0.85f, ry * 0.85f, 0, 2f, muted);
			return null;
		}

		final List<PieSlice> slices = new ArrayList<>(vals.size());
		float curAngle = -HALF_PI; // Start at 12 o'clock, sweep clockwise in top-down screen space
		for (int i = 0; i < vals.size(); i++) {
			final float sweep = (float) (vals.get(i) / sum * TWO_PI);
			slices.add(new PieSlice(names.get(i), vals.get(i), curAngle, sweep, cols.get(i), expl.get(i)));
			curAngle += sweep;
		}

		// Pass 1 (style: 3d): Extruded cylinder rim walls before top disc
		if (is3D) {
			for (final PieSlice sl : slices) {
				final float mid = sl.startRad + sl.sweepRad * 0.5f;
				final float ox = sl.exploded ? (float) Math.cos(mid) * rx * 0.14f : 0f;
				final float oy = sl.exploded ? (float) Math.sin(mid) * ry * 0.14f : 0f;
				final int wallRgba = NativeChartTheme.adjustLightness(sl.rgba, -0.22f);
				final int steps = Math.max(4, (int) Math.ceil(sl.sweepRad / (Math.PI / 24.0)));
				final float dTheta = sl.sweepRad / steps;
				for (int k = 0; k < steps; k++) {
					final float a0 = sl.startRad + k * dTheta;
					final float a1 = a0 + dTheta;
					// Outer rim is front-facing wherever sin(a) >= -0.05 in top-down coordinates (+Y is down).
					if (Math.sin((a0 + a1) * 0.5f) >= -0.05) {
						final float x0 = cx + ox + (float) Math.cos(a0) * rx;
						final float y0 = cy + oy + (float) Math.sin(a0) * ry;
						final float x1 = cx + ox + (float) Math.cos(a1) * rx;
						final float y1 = cy + oy + (float) Math.sin(a1) * ry;
						painter.addQuad(x0, y0, wallRgba, x1, y1, wallRgba, x1, y1 + depth3D, wallRgba, x0,
								y0 + depth3D, wallRgba, NativeChartTheme.Z_FILL_BACK);
					}
				}
			}
		}

		// Pass 2: Top sector fills & crisp slice separator lines
		final int sepRgba = NativeChartTheme.alpha(bgRgba) > 32 ? NativeChartTheme.withAlpha(bgRgba, 235)
				: NativeChartTheme.WHITE;
		final boolean drawSep = slices.size() > 1;

		for (final PieSlice sl : slices) {
			final float mid = sl.startRad + sl.sweepRad * 0.5f;
			final float ox = sl.exploded ? (float) Math.cos(mid) * rx * 0.14f : 0f;
			final float oy = sl.exploded ? (float) Math.sin(mid) * ry * 0.14f : 0f;
			final float scx = cx + ox;
			final float scy = cy + oy;

			final int centerCol = NativeChartTheme.adjustLightness(sl.rgba, 0.08f);
			final int rimCol = sl.rgba;
			final int steps = Math.max(2, (int) Math.ceil(sl.sweepRad / (Math.PI / 28.0)));
			final float dTheta = sl.sweepRad / steps;

			for (int k = 0; k < steps; k++) {
				final float a0 = sl.startRad + k * dTheta;
				final float a1 = a0 + dTheta;
				final float c0 = (float) Math.cos(a0), s0 = (float) Math.sin(a0);
				final float c1 = (float) Math.cos(a1), s1 = (float) Math.sin(a1);
				final float ox0 = scx + c0 * rx, oy0 = scy + s0 * ry;
				final float ox1 = scx + c1 * rx, oy1 = scy + s1 * ry;

				if (isRing) {
					final float ix0 = scx + c0 * rx * innerRatio, iy0 = scy + s0 * ry * innerRatio;
					final float ix1 = scx + c1 * rx * innerRatio, iy1 = scy + s1 * ry * innerRatio;
					painter.addQuad(ix0, iy0, centerCol, ox0, oy0, rimCol, ox1, oy1, rimCol, ix1, iy1, centerCol,
							NativeChartTheme.Z_FILL_FRONT);
				} else {
					painter.addTriangle(scx, scy, centerCol, ox0, oy0, rimCol, ox1, oy1, rimCol,
							NativeChartTheme.Z_FILL_FRONT);
				}
			}

			if (drawSep) {
				final float c0 = (float) Math.cos(sl.startRad), s0 = (float) Math.sin(sl.startRad);
				painter.drawLine(scx + c0 * rx * innerRatio, scy + s0 * ry * innerRatio, scx + c0 * rx, scy + s0 * ry,
						1.3f, sepRgba, IChartPainter.LINE_SOLID, false);
			}
		}

		// Pass 3: External callout labels with vertical anti-overlap relaxation & horizontal bounds elision
		if (showCallouts) {
			final float shelfReach = rx * (isExploded ? 1.24f : 1.12f) + 4f;
			final float labelAvailW = chrome.contentW() * 0.5f - shelfReach - 2f;
			final float labelSize = fitFontSize(tickSize, maxCalloutW, labelAvailW);
			final float lineH = painter.measureTextHeight(tickFace, tickStyle, labelSize) + 4f;
			final int linkRgba = NativeChartTheme.resolveAxisLineColor(props.getAxesColor(), bgRgba);
			final int lblTextRgba = NativeChartTheme.pack(props.getLabelTextColor(), textRgba);
			final int lblBgRgba = NativeChartTheme.pack(props.getLabelBackgroundColor());

			final List<Callout> leftCallouts = new ArrayList<>();
			final List<Callout> rightCallouts = new ArrayList<>();

			for (final PieSlice sl : slices) {
				if (StringUtils.isBlank(sl.label) || sl.sweepRad < 0.03f) continue;
				final float mid = sl.startRad + sl.sweepRad * 0.5f;
				final float cosM = (float) Math.cos(mid);
				final float sinM = (float) Math.sin(mid);
				final float baseR = sl.exploded ? 1.14f : 1.0f;
				final float ax = cx + cosM * rx * (baseR * 0.94f);
				final float ay = cy + sinM * ry * (baseR * 0.94f);
				final float ex = cx + cosM * rx * (baseR + 0.12f);
				final float ey = cy + sinM * ry * (baseR + 0.12f);
				final boolean right = cosM >= 0f;
				final double pct = sl.value / sum * 100.0;
				final String text = sl.label + " = " + NativeChartScale.formatNumber(sl.value, 0.01) + " ("
						+ String.format(Locale.ROOT, "%.0f%%", pct) + ")";
				final Callout co = new Callout(text, ax, ay, ex, ey, right);
				if (right) rightCallouts.add(co);
				else leftCallouts.add(co);
			}

			final float minY = chrome.contentY() + lineH * 0.5f;
			final float maxY = chrome.contentY() + chrome.contentH() - lineH * 0.5f - depth3D;
			relaxCallouts(rightCallouts, lineH, minY, maxY);
			relaxCallouts(leftCallouts, lineH, minY, maxY);

			final float tickShelfXRight = cx + rx * (isExploded ? 1.24f : 1.12f);
			final float tickShelfXLeft = cx - rx * (isExploded ? 1.24f : 1.12f);

			for (final List<Callout> group : List.of(rightCallouts, leftCallouts)) {
				for (final Callout co : group) {
					final float shelfX = co.rightSide ? Math.max(co.elbowX, tickShelfXRight)
							: Math.min(co.elbowX, tickShelfXLeft);
					painter.drawLine(co.anchorX, co.anchorY, co.elbowX, co.labelY, 1.0f, linkRgba,
							IChartPainter.LINE_SOLID, true);
					painter.drawLine(co.elbowX, co.labelY, shelfX, co.labelY, 1.0f, linkRgba, IChartPainter.LINE_SOLID,
							true);

					final float tx = co.rightSide ? shelfX + 4f : shelfX - 4f;
					final float maxAvailW = co.rightSide
							? (chrome.contentX() + chrome.contentW() - 2f - tx)
							: (tx - chrome.contentX() - 2f);
					final String drawStr = elideCalloutText(painter, co.text, maxAvailW, tickFace, tickStyle, labelSize);
					if (drawStr.isEmpty()) continue;
					final float tw = painter.measureTextWidth(drawStr, tickFace, tickStyle, labelSize);
					if (NativeChartTheme.alpha(lblBgRgba) > 0) {
						final float pillCx = co.rightSide ? tx + tw * 0.5f : tx - tw * 0.5f;
						painter.drawRectSdf(pillCx, co.labelY, tw * 0.5f + 4f, lineH * 0.46f, 4f, lblBgRgba, 0f, 0);
					}
					painter.drawText(drawStr, tx, co.labelY, co.rightSide ? 0f : 1f, 0.5f, 0f, tickFace, tickStyle,
							labelSize, lblTextRgba);
				}
			}
		}

		final double totalSum = sum;
		return (lx, ly, sb) -> {
			final float dx = (lx - cx) / Math.max(1f, rx);
			final float dy = (ly - cy) / Math.max(1f, ry);
			final float dist = (float) Math.hypot(dx, dy);
			if (dist < innerRatio || dist > 1.18f) return;
			float ang = (float) Math.atan2(dy, dx);
			if (ang < -HALF_PI) ang += TWO_PI;
			for (final PieSlice sl : slices) {
				if (ang >= sl.startRad && ang <= sl.startRad + sl.sweepRad) {
					final String prefix = StringUtils.isNotBlank(sl.label) ? sl.label + " " : "";
					sb.append(prefix).append(NativeChartScale.formatNumber(sl.value, 0.01)).append(" (")
							.append(String.format(Locale.ROOT, "%.1f%%", sl.value / totalSum * 100.0)).append(')');
					return;
				}
			}
		};
	}

	/** Smallest font size used when shrinking labels to fit; below it, labels are elided instead. */
	private static final float MIN_FITTED_FONT_SIZE = 6f;

	/**
	 * Returns the font size at which text measuring {@code widestAtNominal} pixels (at {@code nominal} size) fits in
	 * {@code availW} pixels, never larger than {@code nominal}. Quantized to half points so labels do not shimmer on
	 * tiny value changes.
	 */
	static float fitFontSize(final float nominal, final float widestAtNominal, final float availW) {
		if (widestAtNominal <= 0f || widestAtNominal <= availW) return nominal;
		if (availW <= 0f) return Math.min(nominal, MIN_FITTED_FONT_SIZE);
		final float fitted = (float) Math.floor(nominal * availW / widestAtNominal * 2f) / 2f;
		return Math.clamp(fitted, Math.min(nominal, MIN_FITTED_FONT_SIZE), nominal);
	}

	private static void relaxCallouts(final List<Callout> list, final float minGap, final float minY,
			final float maxY) {
		if (list.size() <= 1) return;
		list.sort((a, b) -> Float.compare(a.labelY, b.labelY));
		for (int i = 1; i < list.size(); i++) {
			if (list.get(i).labelY < list.get(i - 1).labelY + minGap) {
				list.get(i).labelY = list.get(i - 1).labelY + minGap;
			}
		}
		final int last = list.size() - 1;
		if (list.get(last).labelY > maxY) {
			list.get(last).labelY = maxY;
			for (int i = last - 1; i >= 0; i--) {
				if (list.get(i).labelY > list.get(i + 1).labelY - minGap) {
					list.get(i).labelY = Math.max(minY, list.get(i + 1).labelY - minGap);
				}
			}
		}
	}

	// =========================================================================
	// 2. RADAR / SPIDER-WEB CHART
	// =========================================================================

	private record RadarSeries(ChartDataSeries serie, String legend, int rgba, int startOffset, int count) {}

	private NativeChartLayout.HoverTarget renderRadar(final IScope scope, final IChartPainter painter,
			final ChartOutput chart, final int width, final int height) {
		final ChartDataSet dataset = chart.getChartdataset();
		final ChartProperties props = chart.getProperties();
		if (dataset == null || props == null) return null;

		final int bgRgba = NativeChartTheme.pack(props.getBackgroundColor());
		final boolean darkBg = NativeChartTheme.isDarkBackground(bgRgba);
		final int textRgba = NativeChartTheme.pack(props.getTextColor(),
				darkBg ? IChartPainter.packRgba(241, 245, 249, 255) : IChartPainter.packRgba(44, 62, 80, 255));

		final List<NativeChartLayout.LegendItem> legendItems = NativeChartLayout.collectSeriesLegendItems(scope,
				dataset, false);
		final NativeChartLayout.ChromeBox chrome = NativeChartLayout.layoutAndDrawOuterChrome(painter, width, height,
				chart.getName(), props, legendItems, props.getSeriesLabelPosition());

		// Gather active series & sliding x_range window (matching ChartJFreeChartOutputRadar)
		final List<RadarSeries> rSeries = new ArrayList<>();
		int maxAxes = 0;
		List<String> bestLabels = List.of();
		int bestDeb = 0;
		double maxDataVal = 0.0;

		int idx = 0;
		for (final String id : dataset.getDataSeriesIds(scope)) {
			final ChartDataSeries s = dataset.getDataSeries(scope, id);
			if (s == null) continue;
			final List<String> cv = s.getCValues(scope);
			final DoubleList yv = s.getYValues(scope);
			final int total = Math.min(cv.size(), yv.size());
			int deb = 0;
			if (props.isUseXRangeInterval() && props.getXRangeInterval() > 0 && total > props.getXRangeInterval()) {
				deb = total - (int) props.getXRangeInterval();
			}
			final int cnt = Math.max(0, total - deb);
			if (cnt > maxAxes) {
				maxAxes = cnt;
				bestLabels = cv;
				bestDeb = deb;
			}
			for (int i = deb; i < total; i++) {
				final double v = yv.get(i);
				if (Double.isFinite(v) && v > maxDataVal) maxDataVal = v;
			}
			final int rgba = NativeChartTheme.pack(s.getMycolor(),
					NativeChartTheme.pack(ChartProperties.getDefaultSeriesColor(scope, idx)));
			final Comparable<?> leg = s.getSerieLegend(scope);
			rSeries.add(new RadarSeries(s, leg == null ? "" : leg.toString(), rgba, deb, cnt));
			idx++;
		}

		double maxVal = maxDataVal > 0.0 ? NativeChartScale.niceStep(maxDataVal / 4.0) * 4.0 : 1.0;
		if (maxVal < maxDataVal) maxVal = maxDataVal;
		if (props.isUseYRangeInterval() && props.getYRangeInterval() > 0) maxVal = props.getYRangeInterval();
		else if (props.isUseYRangeMinMax() && props.getYRangeMax() > 0) maxVal = props.getYRangeMax();

		final String lblFace = props.getLabelFontFace();
		final int lblStyle = NativeChartTheme.toPainterFontStyle(props.getLabelFontStyle());
		final float lblSize = Math.clamp(props.getLabelFontSize(), 6, 20);
		final float lblH = painter.measureTextHeight(lblFace, lblStyle, lblSize);

		final float cx = chrome.contentX() + chrome.contentW() * 0.5f;
		final float cy = chrome.contentY() + chrome.contentH() * 0.5f;
		final int axesCount = Math.max(3, maxAxes);
		final int labelStride = axesCount > 16 ? Math.max(1, (int) Math.ceil(axesCount / 16.0)) : 1;
		float maxSideSpokeW = 0f;
		if (maxAxes > 0 && props.isXTickValueVisible()) {
			for (int a = 0; a < maxAxes; a += labelStride) {
				final float cosA = (float) Math.cos(-HALF_PI + TWO_PI * a / axesCount);
				if (Math.abs(cosA) >= 0.18f) {
					final int srcIdx = bestDeb + a;
					final String catLabel = srcIdx < bestLabels.size() ? bestLabels.get(srcIdx) : Integer.toString(a);
					if (StringUtils.isNotBlank(catLabel)) {
						maxSideSpokeW = Math.max(maxSideSpokeW,
								painter.measureTextWidth(catLabel, lblFace, lblStyle, lblSize));
					}
				}
			}
		}
		// Reserve label room from the nominal font size only (see renderPie): side labels shrink to fit instead of
		// resizing the web whenever category names change.
		final float padX = Math.clamp(Math.max(lblH + 18f, lblSize * 8f + 14f), 20f,
				Math.max(20f, chrome.contentW() * 0.36f));
		final float padY = lblH + 18f;
		final float radius = Math.max(12f,
				Math.min(chrome.contentW() * 0.5f - padX, chrome.contentH() * 0.5f - padY));
		final float spokeLblSize = fitFontSize(lblSize, maxSideSpokeW, chrome.contentW() * 0.5f - radius - 9f);

		final int gridRgba = NativeChartTheme.resolveGridColor(props.getAxesColor(), bgRgba);
		final int spokeRgba = NativeChartTheme.resolveAxisLineColor(props.getAxesColor(), bgRgba);

		final int webSides = Math.min(axesCount, 64);
		ensureRingCapacity(Math.max(webSides, axesCount) * 2 + 8);

		// Concentric web rings (4 levels)
		final int rings = 4;
		for (int r = 1; r <= rings; r++) {
			final float rr = radius * r / rings;
			for (int a = 0; a < webSides; a++) {
				final float ang = -HALF_PI + TWO_PI * a / webSides;
				ringScratchXY[a * 2] = cx + (float) Math.cos(ang) * rr;
				ringScratchXY[a * 2 + 1] = cy + (float) Math.sin(ang) * rr;
			}
			painter.drawPolyline(ringScratchXY, webSides, true, r == rings ? 1.15f : 1.0f,
					r == rings ? spokeRgba : gridRgba, IChartPainter.LINE_SOLID, true);
		}

		// Radial spokes & decimated perimeter labels (prevents overlap when accumulate_values grows axesCount)
		final int spokeStride = axesCount > 48 ? Math.max(1, axesCount / 24) : 1;
		for (int a = 0; a < axesCount; a++) {
			final float ang = -HALF_PI + TWO_PI * a / axesCount;
			final float cosA = (float) Math.cos(ang);
			final float sinA = (float) Math.sin(ang);
			if (a % spokeStride == 0) {
				painter.drawLine(cx, cy, cx + cosA * radius, cy + sinA * radius, 1f, gridRgba,
						IChartPainter.LINE_SOLID, false);
			}
			if (maxAxes > 0 && a < maxAxes && a % labelStride == 0 && props.isXTickValueVisible()) {
				final int srcIdx = bestDeb + a;
				final String catLabel = srcIdx < bestLabels.size() ? bestLabels.get(srcIdx) : Integer.toString(a);
				if (StringUtils.isNotBlank(catLabel)) {
					final float lx = cx + cosA * (radius + 7f);
					final float ly = cy + sinA * (radius + 7f);
					final float ax = Math.abs(cosA) < 0.18f ? 0.5f : (cosA > 0f ? 0f : 1f);
					final float ay = Math.abs(sinA) < 0.18f ? 0.5f : (sinA > 0f ? 1f : 0f);
					final float maxSpokeAvail = ax == 0f ? (chrome.contentX() + chrome.contentW() - 2f - lx)
							: ax == 1f ? (lx - chrome.contentX() - 2f)
									: Math.min(lx - chrome.contentX(), chrome.contentX() + chrome.contentW() - lx) * 2f - 4f;
					final String drawSpoke = elideTextToWidth(painter, catLabel, maxSpokeAvail, lblFace, lblStyle,
							spokeLblSize);
					if (!drawSpoke.isEmpty()) {
						painter.drawText(drawSpoke, lx, ly, ax, ay, 0f, lblFace, lblStyle, spokeLblSize, textRgba);
					}
				}
			}
		}

		// Series radar polygons
		if (maxAxes > 0) {
			final int drawStride = axesCount > 360 ? Math.max(1, axesCount / 240) : 1;
			for (final RadarSeries rs : rSeries) {
				if (rs.count <= 0) continue;
				final DoubleList yv = rs.serie.getYValues(scope);
				final int fillRgba = NativeChartTheme.withAlpha(rs.rgba, 64);

				int pts = 0;
				for (int a = 0; a < rs.count; a += drawStride) {
					final double rawV = yv.get(rs.startOffset + a);
					final float norm = Double.isFinite(rawV) ? (float) Math.clamp(rawV / maxVal, 0.0, 1.0) : 0f;
					final float ang = -HALF_PI + TWO_PI * a / axesCount;
					ringScratchXY[pts * 2] = cx + (float) Math.cos(ang) * radius * norm;
					ringScratchXY[pts * 2 + 1] = cy + (float) Math.sin(ang) * radius * norm;
					pts++;
				}

				if (pts >= 3) {
					for (int i = 0; i < pts; i++) {
						final int j = (i + 1) % pts;
						painter.addTriangle(cx, cy, fillRgba, ringScratchXY[i * 2], ringScratchXY[i * 2 + 1], fillRgba,
								ringScratchXY[j * 2], ringScratchXY[j * 2 + 1], fillRgba, NativeChartTheme.Z_FILL_MID);
					}
					painter.drawPolyline(ringScratchXY, pts, true, 2.0f, rs.rgba, IChartPainter.LINE_SOLID, true);
				} else if (pts == 2) {
					painter.drawLine(ringScratchXY[0], ringScratchXY[1], ringScratchXY[2], ringScratchXY[3], 2.2f,
							rs.rgba, IChartPainter.LINE_SOLID, true);
				}

				if (pts <= 36) {
					for (int i = 0; i < pts; i++) {
						NativeChartTheme.drawMarker(painter, ChartDataStatement.MARKER_CIRCLE, ringScratchXY[i * 2],
								ringScratchXY[i * 2 + 1], 3.1f, rs.rgba, true, bgRgba, markerScratch8);
					}
				}
			}
		}

		NativeChartLayout.drawOnChartLegendIfPresent(painter, chrome, props, chrome.contentX(), chrome.contentY(),
				chrome.contentW(), chrome.contentH(), textRgba, bgRgba);

		final double finalMaxVal = maxVal;
		return (lx, ly, sb) -> {
			final float dist = (float) Math.hypot(lx - cx, ly - cy);
			if (dist > radius * 1.05f) return;
			final double v = (dist / Math.max(1f, radius)) * finalMaxVal;
			sb.append("R ").append(NativeChartScale.formatNumber(v, finalMaxVal * 0.01));
		};
	}

	// =========================================================================
	// 3. 2D HEATMAP CHART (multi-stop LUT + gradient Colorbar + oblique 3d option)
	// =========================================================================

	private NativeChartLayout.HoverTarget renderHeatmap(final IScope scope, final IChartPainter painter,
			final ChartOutput chart, final int width, final int height) {
		final ChartDataSet dataset = chart.getChartdataset();
		final ChartProperties props = chart.getProperties();
		if (dataset == null || props == null) return null;

		final boolean horizontal = props.isReverseAxes();
		final int bgRgba = NativeChartTheme.pack(props.getBackgroundColor());
		final boolean darkBg = NativeChartTheme.isDarkBackground(bgRgba);
		final int textRgba = NativeChartTheme.pack(props.getTextColor(),
				darkBg ? IChartPainter.packRgba(241, 245, 249, 255) : IChartPainter.packRgba(44, 62, 80, 255));

		// Heatmaps replace standard series legend with the right-hand continuous Colorbar scale
		final NativeChartLayout.ChromeBox chrome = NativeChartLayout.layoutAndDrawOuterChrome(painter, width, height,
				chart.getName(), props, List.of(), "none");

		// Find active heatmap series (primary last/merged series)
		ChartDataSeries activeSerie = null;
		double minX = Double.POSITIVE_INFINITY, maxX = Double.NEGATIVE_INFINITY;
		double minY = Double.POSITIVE_INFINITY, maxY = Double.NEGATIVE_INFINITY;
		double minZ = Double.POSITIVE_INFINITY, maxZ = Double.NEGATIVE_INFINITY;
		boolean hasData = false;

		for (final String id : dataset.getDataSeriesIds(scope)) {
			final ChartDataSeries s = dataset.getDataSeries(scope, id);
			if (s == null || s.getXValues(scope).isEmpty()) continue;
			activeSerie = s;
			final DoubleList xv = s.getXValues(scope);
			final DoubleList yv = s.getYValues(scope);
			final DoubleList sv = s.getSValues(scope);
			final int n = Math.min(xv.size(), Math.min(yv.size(), sv.size()));
			final double[] xa = xv.rawArray(), ya = yv.rawArray(), sa = sv.rawArray();
			for (int i = 0; i < n; i++) {
				if (!Double.isFinite(xa[i]) || !Double.isFinite(ya[i]) || !Double.isFinite(sa[i])) continue;
				if (xa[i] < minX) minX = xa[i];
				if (xa[i] > maxX) maxX = xa[i];
				if (ya[i] < minY) minY = ya[i];
				if (ya[i] > maxY) maxY = ya[i];
				if (sa[i] < minZ) minZ = sa[i];
				if (sa[i] > maxZ) maxZ = sa[i];
				hasData = true;
			}
		}

		final double rawXLo = hasData ? minX - 0.5 : -0.5;
		final double rawXHi = hasData ? maxX + 0.5 : 0.5;
		final double rawYLo = hasData ? minY - 0.5 : -0.5;
		final double rawYHi = hasData ? maxY + 0.5 : 0.5;

		final double[] xBounds = NativeChartScale.resolveAxisBounds(rawXLo, rawXHi, true, props.getXRange(),
				props.isXLogscale(), false, false);
		final double[] yBounds = NativeChartScale.resolveAxisBounds(rawYLo, rawYHi, true, props.getYRange(),
				props.isYLogscale(), false, false);
		final double zLo = hasData ? minZ : 0.0;
		final double zHi = hasData && maxZ > minZ ? maxZ : zLo + 1.0;

		final int[] lutStops = resolveHeatmapPaletteStops(scope, activeSerie, bgRgba);
		final boolean showColorbar = !"none".equals(props.getSeriesLabelPosition()) && activeSerie != null && hasData;

		// Measure ticks & colorbar reservation
		final DoubleList customXVal = dataset.useXLabels ? dataset.XSeriesValues : null;
		final List<String> customXLab = dataset.useXLabels ? dataset.Xcategories : null;
		final DoubleList customYVal = dataset.useYLabels ? dataset.YSeriesValues : null;
		final List<String> customYLab = dataset.useYLabels ? dataset.Ycategories : null;

		final String tickFace = props.getTickFontFace();
		final int tickStyle = NativeChartTheme.toPainterFontStyle(props.getTickFontStyle());
		final float tickSize = Math.clamp(props.getTickFontSize(), 6, 22);
		final float tickH = painter.measureTextHeight(tickFace, tickStyle, tickSize);

		final String lblFace = props.getLabelFontFace();
		final int lblStyle = NativeChartTheme.toPainterFontStyle(props.getLabelFontStyle());
		final float lblSize = Math.clamp(props.getLabelFontSize(), 6, 22);
		final float lblH = painter.measureTextHeight(lblFace, lblStyle, lblSize);

		final int estXTicks = Math.max(2, (int) (chrome.contentW() / 68f));
		final int estYTicks = Math.max(2, (int) (chrome.contentH() / 40f));
		final List<NativeChartScale.Tick> xTicks = NativeChartScale.generateTicks(xBounds[0], xBounds[1],
				props.isXLogscale(), customXVal != null ? 1.0 : props.getXTickUnit(), estXTicks, customXVal,
				customXLab);
		final List<NativeChartScale.Tick> yTicks = NativeChartScale.generateTicks(yBounds[0], yBounds[1],
				props.isYLogscale(), customYVal != null ? 1.0 : props.getYTickUnit(), estYTicks, customYVal,
				customYLab);
		final List<NativeChartScale.Tick> zTicks = showColorbar
				? NativeChartScale.generateTicks(zLo, zHi, false, -1, Math.max(2, (int) (chrome.contentH() / 46f)),
						null, null)
				: List.of();

		final float maxLeftTickW = heatLeftTickExtent.update(
				NativeChartLayout.measureMaxTickWidth(painter, horizontal ? xTicks : yTicks, props), width, height);
		final float maxZTickW = heatZTickExtent.update(NativeChartLayout.measureMaxTickWidth(painter, zTicks, props),
				width, height);
		final String serieTitle = activeSerie != null && activeSerie.getSerieLegend(scope) != null
				? activeSerie.getSerieLegend(scope).toString() : "";

		final float colorbarBlockW = showColorbar
				? 14f + 14f + (props.isXTickValueVisible() ? NativeChartLayout.TICK_LEN + NativeChartLayout.TICK_GAP + maxZTickW : 0f)
						+ (StringUtils.isNotBlank(serieTitle) ? NativeChartLayout.LABEL_GAP + lblH : 0f)
				: 0f;

		final String xLabel = props.getXLabel();
		final String yLabel = props.getYLabel();
		final boolean leftVals = horizontal ? props.isXTickValueVisible() : props.isYTickValueVisible();
		final boolean bottomVals = horizontal ? props.isYTickValueVisible() : props.isXTickValueVisible();
		final String leftTitle = horizontal ? xLabel : yLabel;
		final String bottomTitle = horizontal ? yLabel : xLabel;

		final float leftMargin = (leftVals ? NativeChartLayout.TICK_LEN + NativeChartLayout.TICK_GAP + maxLeftTickW : 4f)
				+ (StringUtils.isNotBlank(leftTitle) ? NativeChartLayout.LABEL_GAP + lblH + 2f : 4f);
		final float bottomMargin = (bottomVals ? NativeChartLayout.TICK_LEN + NativeChartLayout.TICK_GAP + tickH : 4f)
				+ (StringUtils.isNotBlank(bottomTitle) ? NativeChartLayout.LABEL_GAP + lblH + 2f : 4f);
		final float rightMargin = 10f + colorbarBlockW;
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
		final NativeChartScale.AxisScale yScale = horizontal
				? new NativeChartScale.AxisScale(yBounds[0], yBounds[1], props.isYLogscale(), plotX, plotRight)
				: new NativeChartScale.AxisScale(yBounds[0], yBounds[1], props.isYLogscale(), plotBottom, plotY);

		// Render heatmap cells (stage 1 meshes, drawn beneath stage 2 axis frame & gridlines)
		final boolean oblique3D = IKeyword.THREE_D.equals(props.getStyle());
		final double invZSpan = maxZ > minZ ? 1.0 / (maxZ - minZ) : 0.0;

		for (final String id : dataset.getDataSeriesIds(scope)) {
			final ChartDataSeries s = dataset.getDataSeries(scope, id);
			if (s == null) continue;
			final int[] stops = s == activeSerie ? lutStops : resolveHeatmapPaletteStops(scope, s, bgRgba);
			final DoubleList xv = s.getXValues(scope);
			final DoubleList yv = s.getYValues(scope);
			final DoubleList sv = s.getSValues(scope);
			final int n = Math.min(xv.size(), Math.min(yv.size(), sv.size()));
			final double[] xa = xv.rawArray(), ya = yv.rawArray(), sa = sv.rawArray();

			for (int i = 0; i < n; i++) {
				final double cxVal = xa[i];
				final double cyVal = ya[i];
				final double czVal = sa[i];
				if (!Double.isFinite(cxVal) || !Double.isFinite(cyVal) || !Double.isFinite(czVal)) continue;

				final float px0 = horizontal ? yScale.valueToPixel(cyVal - 0.5) : xScale.valueToPixel(cxVal - 0.5);
				final float px1 = horizontal ? yScale.valueToPixel(cyVal + 0.5) : xScale.valueToPixel(cxVal + 0.5);
				final float py0 = horizontal ? xScale.valueToPixel(cxVal - 0.5) : yScale.valueToPixel(cyVal + 0.5);
				final float py1 = horizontal ? xScale.valueToPixel(cxVal + 0.5) : yScale.valueToPixel(cyVal - 0.5);

				final float bx0 = Math.max(plotX, Math.min(px0, px1));
				final float bx1 = Math.min(plotRight, Math.max(px0, px1));
				final float by0 = Math.max(plotY, Math.min(py0, py1));
				final float by1 = Math.min(plotBottom, Math.max(py0, py1));
				if (bx1 <= bx0 || by1 <= by0) continue;

				final float t = maxZ > minZ ? (float) Math.clamp((czVal - minZ) * invZSpan, 0.0, 1.0) : 0.5f;
				final int cellRgba = sampleMultiStopLut(stops, t);
				if (NativeChartTheme.alpha(cellRgba) == 0) continue;

				if (oblique3D && t > 0.02f) {
					NativeChartTheme.emitObliqueBar(painter, bx0, by0, bx1 - bx0, by1 - by0, 1.5f + t * 9f, cellRgba);
				} else {
					painter.fillRectMesh(bx0, by0, bx1 - bx0, by1 - by0, cellRgba, cellRgba,
							NativeChartTheme.Z_FILL_MID);
				}
			}
		}

		// Axes, optional gridlines, and labels
		NativeChartLayout.drawCartesianAxesAndGrid(painter, props, plotX, plotY, plotW, plotH, horizontal, xScale,
				xTicks, props.isXTickLineVisible() && props.isGridLinesVisible(), props.isXTickValueVisible(), xLabel,
				yScale, yTicks, props.isYTickLineVisible() && props.isGridLinesVisible(), props.isYTickValueVisible(),
				yLabel, maxLeftTickW, null, null, false, null, 0f, textRgba, bgRgba);

		// Continuous gradient Colorbar on the right
		if (showColorbar) {
			final float barX = plotRight + 14f;
			final float barW = 12f;
			final int bands = 32;
			final float bandH = plotH / bands;
			for (int b = 0; b < bands; b++) {
				final float tTop = 1f - (float) b / bands;
				final float tBot = 1f - (float) (b + 1) / bands;
				final int cTop = sampleMultiStopLut(lutStops, tTop);
				final int cBot = sampleMultiStopLut(lutStops, tBot);
				painter.fillRectMesh(barX, plotY + b * bandH, barW, bandH + 0.35f, cTop, cBot,
						NativeChartTheme.Z_FILL_FRONT);
			}
			final int axisRgba = NativeChartTheme.resolveAxisLineColor(props.getAxesColor(), bgRgba);
			painter.drawRectSdf(barX + barW * 0.5f, plotY + plotH * 0.5f, barW * 0.5f, plotH * 0.5f, 1.5f, 0, 1f,
					axisRgba);

			if (props.isXTickValueVisible()) {
				final NativeChartScale.AxisScale zScale = new NativeChartScale.AxisScale(zLo, zHi, false, plotBottom,
						plotY);
				for (final NativeChartScale.Tick zt : zTicks) {
					final float zy = zScale.valueToPixel(zt.value());
					if (zy < plotY - 0.5f || zy > plotBottom + 0.5f) continue;
					painter.drawLine(barX + barW, zy, barX + barW + NativeChartLayout.TICK_LEN, zy, 1f, axisRgba,
							IChartPainter.LINE_SOLID, false);
					if (!zt.label().isEmpty()) {
						painter.drawText(zt.label(),
								barX + barW + NativeChartLayout.TICK_LEN + NativeChartLayout.TICK_GAP, zy, 0f, 0.5f, 0f,
								tickFace, tickStyle, tickSize, textRgba);
					}
				}
			}
			if (StringUtils.isNotBlank(serieTitle)) {
				final float titleX = barX + barW
						+ (props.isXTickValueVisible()
								? NativeChartLayout.TICK_LEN + NativeChartLayout.TICK_GAP + maxZTickW + NativeChartLayout.LABEL_GAP
								: NativeChartLayout.LABEL_GAP)
						+ lblH * 0.5f;
				painter.drawText(serieTitle, titleX, plotY + plotH * 0.5f, 0.5f, 0.5f, -90f, lblFace, lblStyle,
						lblSize, textRgba);
			}
		}

		final ChartDataSeries hoverSerie = activeSerie;
		return (lx, ly, sb) -> {
			if (lx < plotX || lx > plotRight || ly < plotY || ly > plotBottom) return;
			final int col = (int) Math.round(xScale.pixelToValue(horizontal ? ly : lx));
			final int row = (int) Math.round(yScale.pixelToValue(horizontal ? lx : ly));
			sb.append('(').append(col).append(", ").append(row).append(')');
			if (hoverSerie != null) {
				final DoubleList xv = hoverSerie.getXValues(null);
				final DoubleList yv = hoverSerie.getYValues(null);
				final DoubleList sv = hoverSerie.getSValues(null);
				final double[] xa = xv.rawArray();
				final double[] ya = yv.rawArray();
				final double[] sa = sv.rawArray();
				final int n = Math.min(Math.min(xv.size(), xa.length),
						Math.min(Math.min(yv.size(), ya.length), Math.min(sv.size(), sa.length)));
				// Scan backing arrays directly so concurrent step clearValues() cannot trigger IndexOutOfBoundsException.
				for (int i = n - 1; i >= 0; i--) {
					if ((int) Math.round(xa[i]) == col && (int) Math.round(ya[i]) == row) {
						sb.append(" = ").append(NativeChartScale.formatNumber(sa[i], 0.01));
						break;
					}
				}
			}
		};
	}

	/**
	 * Resolves the full color ramp for a heatmap series: if {@code color:} was given as a multi-color list (such as
	 * {@code brewer_colors("Spectral", 11)}), preserves all palette stops; otherwise builds a 2-stop or 3-stop ramp from
	 * {@code [myMincolor, myMedcolor, mycolor]}.
	 */
	private static int[] resolveHeatmapPaletteStops(final IScope scope, final ChartDataSeries serie, final int bgRgba) {
		if (serie != null && serie.getMysource() != null && serie.getMysource().getColorexp() != null && scope != null) {
			try {
				final Object raw = serie.getMysource().getColorexp().value(scope);
				if (raw instanceof IList<?> list && list.size() >= 3) {
					final int[] stops = new int[list.size()];
					for (int i = 0; i < list.size(); i++) {
						final Object elem = list.get(i);
						final IColor c = elem instanceof IColor ic ? ic : GamaColorFactory.castToColor(scope, elem);
						stops[i] = NativeChartTheme.pack(c, NativeChartTheme.WHITE);
					}
					return stops;
				}
			} catch (final RuntimeException _) {
				// Expression may reference a chart-body local unavailable on graphicsScope; use captured series colors.
			}
		}
		final int minCol = serie != null && serie.getMyMincolor() != null
				? NativeChartTheme.pack(serie.getMyMincolor())
				: NativeChartTheme.withAlpha(bgRgba, 0);
		final int maxCol = serie != null && serie.getMycolor() != null
				? NativeChartTheme.pack(serie.getMycolor())
				: IChartPainter.packRgba(230, 230, 230, 255);
		if (serie != null && serie.getMyMedcolor() != null) {
			return new int[] { minCol, NativeChartTheme.pack(serie.getMyMedcolor()), maxCol };
		}
		return new int[] { minCol, maxCol };
	}

	private static int sampleMultiStopLut(final int[] stops, final float t) {
		if (stops == null || stops.length == 0) return NativeChartTheme.WHITE;
		if (stops.length == 1) return stops[0];
		final float scaled = Math.clamp(t, 0f, 1f) * (stops.length - 1);
		final int i0 = Math.min(stops.length - 2, (int) Math.floor(scaled));
		return NativeChartTheme.lerpRgba(stops[i0], stops[i0 + 1], scaled - i0);
	}

	private static String elideCalloutText(final IChartPainter painter, final String text, final float maxWidthPx,
			final String fontFace, final int fontStyle, final float fontSize) {
		if (maxWidthPx <= 8f || text == null || text.isEmpty()) return "";
		if (painter.measureTextWidth(text, fontFace, fontStyle, fontSize) <= maxWidthPx) return text;
		final int eqIdx = text.indexOf(" = ");
		if (eqIdx > 1) {
			final String name = text.substring(0, eqIdx);
			final String suffix = text.substring(eqIdx);
			final float suffixW = painter.measureTextWidth(suffix, fontFace, fontStyle, fontSize);
			if (suffixW + 10f < maxWidthPx) {
				final String shortName = elideTextToWidth(painter, name, maxWidthPx - suffixW, fontFace, fontStyle,
						fontSize);
				if (!shortName.isEmpty()) return shortName + suffix;
			}
		}
		return elideTextToWidth(painter, text, maxWidthPx, fontFace, fontStyle, fontSize);
	}

	private static String elideTextToWidth(final IChartPainter painter, final String text, final float maxWidthPx,
			final String fontFace, final int fontStyle, final float fontSize) {
		if (maxWidthPx <= 6f || text == null || text.isEmpty()) return "";
		if (painter.measureTextWidth(text, fontFace, fontStyle, fontSize) <= maxWidthPx) return text;
		final float ellW = painter.measureTextWidth("…", fontFace, fontStyle, fontSize);
		if (ellW > maxWidthPx) return "";
		int lo = 0;
		int hi = text.length();
		while (lo < hi) {
			final int mid = (lo + hi + 1) >>> 1;
			final float w = painter.measureTextWidth(text.substring(0, mid), fontFace, fontStyle, fontSize) + ellW;
			if (w <= maxWidthPx) lo = mid;
			else hi = mid - 1;
		}
		return lo > 0 ? text.substring(0, lo) + "…" : "…";
	}

	private void ensureRingCapacity(final int neededFloats) {
		if (neededFloats <= ringScratchXY.length) return;
		ringScratchXY = new float[Math.max(neededFloats, ringScratchXY.length * 2)];
	}
}
