/*******************************************************************************************************
 *
 * Native3DChartRenderer.java, in gama.extension.charts, is part of the source code of the GAMA modeling and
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
import java.util.Locale;

import org.apache.commons.lang3.StringUtils;

import gama.annotations.constants.IKeyword;
import gama.api.runtime.scope.IScope;
import gama.api.types.color.GamaColorFactory;
import gama.api.types.color.IColor;
import gama.api.types.list.IList;
import gama.api.ui.displays.IChartPainter;

/**
 * Interactive OpenGL 4.1 3D chart renderer (Jzy3d-style) for {@code style: 3d} charts.
 *
 * <p>
 * Renders 2D HUD chrome (background, title, legend, colorbar) via {@link IChartPainter} and emits normalized
 * {@code [-0.5..+0.5]^3} lit 3D geometry, dynamic {@code AxeBox} tick metadata, and 3D hover picking targets via
 * {@link IChartPainter.ThreeD}. Supports 3D surfaces ({@code heatmap style: 3d}), 3D bar grids
 * ({@code histogram style: 3d}), 3D scatter clouds / trajectories / parallel series ribbons
 * ({@code scatter}/{@code xy}/{@code series style: 3d}), and rotatable 3D pies ({@code pie style: 3d}).
 * </p>
 */
final class Native3DChartRenderer {

	private static final float TWO_PI = (float) (Math.PI * 2.0);
	private static final float HALF_PI = (float) (Math.PI * 0.5);

	static boolean shouldRender3D(final IChartPainter painter, final ChartOutput chart) {
		if (painter == null || painter.as3D() == null || chart == null || chart.getProperties() == null) return false;
		if (!IKeyword.THREE_D.equals(chart.getProperties().getStyle())) return false;
		return switch (chart.getChartType()) {
			case ChartOutput.HEATMAP_CHART, ChartOutput.HISTOGRAM_CHART, ChartOutput.PIE_CHART,
					ChartOutput.SERIES_CHART, ChartOutput.XY_CHART, ChartOutput.SCATTER_CHART -> true;
			default -> false;
		};
	}

	boolean render(final IScope scope, final IChartPainter painter, final ChartOutput chart, final int width,
			final int height) {
		final IChartPainter.ThreeD p3d = painter.as3D();
		if (p3d == null) return false;
		return switch (chart.getChartType()) {
			case ChartOutput.HEATMAP_CHART -> { renderSurface3D(scope, painter, p3d, chart, width, height); yield true; }
			case ChartOutput.HISTOGRAM_CHART -> { renderBars3D(scope, painter, p3d, chart, width, height); yield true; }
			case ChartOutput.PIE_CHART -> { renderPie3D(scope, painter, p3d, chart, width, height); yield true; }
			case ChartOutput.SERIES_CHART, ChartOutput.XY_CHART, ChartOutput.SCATTER_CHART -> {
				renderCartesian3D(scope, painter, p3d, chart, width, height);
				yield true;
			}
			default -> false;
		};
	}

	// =========================================================================
	// 1. 3D SURFACE (kind: heatmap style: 3d)
	// =========================================================================

	private void renderSurface3D(final IScope scope, final IChartPainter painter, final IChartPainter.ThreeD p3d,
			final ChartOutput chart, final int width, final int height) {
		final ChartDataSet dataset = chart.getChartdataset();
		final ChartProperties props = chart.getProperties();
		if (dataset == null || props == null) return;

		final int bgRgba = NativeChartTheme.pack(props.getBackgroundColor());
		final boolean darkBg = NativeChartTheme.isDarkBackground(bgRgba);
		final int textRgba = NativeChartTheme.pack(props.getTextColor(),
				darkBg ? IChartPainter.packRgba(241, 245, 249, 255) : IChartPainter.packRgba(44, 62, 80, 255));
		final int axisRgba = NativeChartTheme.resolveAxisLineColor(props.getAxesColor(), bgRgba);
		final int gridRgba = NativeChartTheme.resolveGridColor(props.getAxesColor(), bgRgba);

		final NativeChartLayout.ChromeBox chrome = NativeChartLayout.layoutAndDrawOuterChrome(painter, width, height,
				chart.getName(), props, List.of(), "none");

		// Find active heatmap series & scan bounds
		ChartDataSeries activeSerie = null;
		double minX = Double.POSITIVE_INFINITY, maxX = Double.NEGATIVE_INFINITY;
		double minY = Double.POSITIVE_INFINITY, maxY = Double.NEGATIVE_INFINITY;
		double minZ = Double.POSITIVE_INFINITY, maxZ = Double.NEGATIVE_INFINITY;
		for (final String id : dataset.getDataSeriesIds(scope)) {
			final ChartDataSeries s = dataset.getDataSeries(scope, id);
			if (s == null) continue;
			activeSerie = s;
			final DoubleList xv = s.getXValues(scope), yv = s.getYValues(scope), sv = s.getSValues(scope);
			final int n = Math.min(xv.size(), Math.min(yv.size(), sv.size()));
			final double[] xa = xv.rawArray(), ya = yv.rawArray(), sa = sv.rawArray();
			for (int i = 0; i < n; i++) {
				if (Double.isFinite(xa[i])) { if (xa[i] < minX) minX = xa[i]; if (xa[i] > maxX) maxX = xa[i]; }
				if (Double.isFinite(ya[i])) { if (ya[i] < minY) minY = ya[i]; if (ya[i] > maxY) maxY = ya[i]; }
				if (Double.isFinite(sa[i])) { if (sa[i] < minZ) minZ = sa[i]; if (sa[i] > maxZ) maxZ = sa[i]; }
			}
		}

		final boolean hasData = Double.isFinite(minX) && Double.isFinite(minY) && Double.isFinite(minZ);
		if (!hasData) { minX = 0; maxX = 1; minY = 0; maxY = 1; minZ = 0; maxZ = 1; }
		if (maxX <= minX) maxX = minX + 1.0;
		if (maxY <= minY) maxY = minY + 1.0;
		if (maxZ <= minZ) maxZ = minZ + 1.0;

		final int[] lutStops = resolvePaletteStops(scope, activeSerie, bgRgba);
		final boolean showColorbar = !"none".equals(props.getSeriesLabelPosition()) && hasData;
		final float colorbarReserve = showColorbar ? 66f : 8f;

		final float plotX = chrome.contentX();
		final float plotY = chrome.contentY();
		final float plotW = Math.max(24f, chrome.contentW() - colorbarReserve);
		final float plotH = Math.max(24f, chrome.contentH());

		// Draw flat 2D gradient colorbar on the right
		if (showColorbar) {
			draw2DColorbar(painter, props, lutStops, minZ, maxZ,
					activeSerie != null && activeSerie.getSerieLegend(scope) != null
							? activeSerie.getSerieLegend(scope).toString() : "",
					plotX + plotW + 10f, plotY + 14f, Math.max(30f, plotH - 28f), textRgba, axisRgba);
		}

		p3d.begin3DPlot(plotX, plotY, plotW, plotH, bgRgba, axisRgba, gridRgba, textRgba, true,
				props.isGridLinesVisible(), false);

		final List<NativeChartScale.Tick> xTicks = NativeChartScale.generateTicks(minX, maxX, false,
				props.getXTickUnit(), 5, dataset.useXLabels ? dataset.XSeriesValues : null,
				dataset.useXLabels ? dataset.Xcategories : null);
		final List<NativeChartScale.Tick> yTicks = NativeChartScale.generateTicks(minY, maxY, false,
				props.getYTickUnit(), 5, dataset.useYLabels ? dataset.YSeriesValues : null,
				dataset.useYLabels ? dataset.Ycategories : null);
		final List<NativeChartScale.Tick> zTicks = NativeChartScale.generateTicks(minZ, maxZ, false, -1, 5, null, null);
		final String zTitle = activeSerie != null && activeSerie.getSerieLegend(scope) != null
				? activeSerie.getSerieLegend(scope).toString() : "Z";
		p3d.set3DAxes(props.getXLabel() != null ? props.getXLabel() : "X", normalizeTicks(xTicks, minX, maxX),
				extractLabels(xTicks), props.getYLabel() != null ? props.getYLabel() : "Y",
				normalizeTicks(yTicks, minY, maxY), extractLabels(yTicks), zTitle, normalizeTicks(zTicks, minZ, maxZ),
				extractLabels(zTicks));

		if (hasData && activeSerie != null) {
			final int rawCols = Math.max(2, (int) Math.round(maxX - minX) + 1);
			final int rawRows = Math.max(2, (int) Math.round(maxY - minY) + 1);
			final int cols = Math.min(rawCols, 96);
			final int rows = Math.min(rawRows, 96);

			final float[] zGrid = new float[rows * cols];
			final boolean[] filled = new boolean[rows * cols];
			Arrays.fill(zGrid, Float.NaN);

			final DoubleList xv = activeSerie.getXValues(scope), yv = activeSerie.getYValues(scope),
					sv = activeSerie.getSValues(scope);
			final int n = Math.min(xv.size(), Math.min(yv.size(), sv.size()));
			final double[] xa = xv.rawArray(), ya = yv.rawArray(), sa = sv.rawArray();
			final double invX = 1.0 / (maxX - minX);
			final double invY = 1.0 / (maxY - minY);
			final double invZ = 1.0 / (maxZ - minZ);

			for (int i = 0; i < n; i++) {
				if (!Double.isFinite(xa[i]) || !Double.isFinite(ya[i]) || !Double.isFinite(sa[i])) continue;
				final int c = Math.clamp((int) Math.round((xa[i] - minX) * invX * (cols - 1)), 0, cols - 1);
				final int r = Math.clamp((int) Math.round((ya[i] - minY) * invY * (rows - 1)), 0, rows - 1);
				zGrid[r * cols + c] = (float) Math.clamp((sa[i] - minZ) * invZ, 0.0, 1.0);
				filled[r * cols + c] = true;
			}

			// Compute smooth vertex normals via central differences
			final float[] nx = new float[rows * cols];
			final float[] ny = new float[rows * cols];
			final float[] nz = new float[rows * cols];
			final float dx = 1f / Math.max(1, cols - 1);
			final float dy = 1f / Math.max(1, rows - 1);
			for (int r = 0; r < rows; r++) {
				for (int c = 0; c < cols; c++) {
					final int idx = r * cols + c;
					if (!filled[idx]) { nz[idx] = 1f; continue; }
					final float zL = c > 0 && filled[idx - 1] ? zGrid[idx - 1] : zGrid[idx];
					final float zR = c + 1 < cols && filled[idx + 1] ? zGrid[idx + 1] : zGrid[idx];
					final float zD = r > 0 && filled[idx - cols] ? zGrid[idx - cols] : zGrid[idx];
					final float zU = r + 1 < rows && filled[idx + cols] ? zGrid[idx + cols] : zGrid[idx];
					final float gx = (zR - zL) / (c > 0 && c + 1 < cols ? 2f * dx : dx);
					final float gy = (zU - zD) / (r > 0 && r + 1 < rows ? 2f * dy : dy);
					final float len = (float) Math.sqrt(gx * gx + gy * gy + 1f);
					nx[idx] = -gx / len;
					ny[idx] = -gy / len;
					nz[idx] = 1f / len;
				}
			}

			// Emit surface quads
			final int pickStride = Math.max(1, Math.max(cols, rows) / 24);
			for (int r = 0; r < rows - 1; r++) {
				final float y0 = (float) r / (rows - 1) - 0.5f;
				final float y1 = (float) (r + 1) / (rows - 1) - 0.5f;
				for (int c = 0; c < cols - 1; c++) {
					final int i00 = r * cols + c;
					final int i10 = i00 + 1;
					final int i11 = i00 + cols + 1;
					final int i01 = i00 + cols;
					if (!filled[i00] || !filled[i10] || !filled[i11] || !filled[i01]) continue;

					final float x0 = (float) c / (cols - 1) - 0.5f;
					final float x1 = (float) (c + 1) / (cols - 1) - 0.5f;
					final float z00 = zGrid[i00] - 0.5f, z10 = zGrid[i10] - 0.5f;
					final float z11 = zGrid[i11] - 0.5f, z01 = zGrid[i01] - 0.5f;

					final int c00 = sampleMultiStopLut(lutStops, zGrid[i00]);
					final int c10 = sampleMultiStopLut(lutStops, zGrid[i10]);
					final int c11 = sampleMultiStopLut(lutStops, zGrid[i11]);
					final int c01 = sampleMultiStopLut(lutStops, zGrid[i01]);

					p3d.addQuad3D(x0, y0, z00, nx[i00], ny[i00], nz[i00], c00,
							x1, y0, z10, nx[i10], ny[i10], nz[i10], c10,
							x1, y1, z11, nx[i11], ny[i11], nz[i11], c11,
							x0, y1, z01, nx[i01], ny[i01], nz[i01], c01);

					if (r % pickStride == 0 && c % pickStride == 0) {
						final double rxVal = minX + (double) c / (cols - 1) * (maxX - minX);
						final double ryVal = minY + (double) r / (rows - 1) * (maxY - minY);
						final double rzVal = minZ + zGrid[i00] * (maxZ - minZ);
						p3d.addPickTarget3D(x0, y0, z00, 14f,
								"(" + NativeChartScale.formatNumber(rxVal, 0.1) + ", "
										+ NativeChartScale.formatNumber(ryVal, 0.1) + ") = "
										+ NativeChartScale.formatNumber(rzVal, 0.01));
					}
				}
			}
		}
		p3d.end3DPlot();
	}

	// =========================================================================
	// 2. 3D BAR GRID (kind: histogram style: 3d)
	// =========================================================================

	private void renderBars3D(final IScope scope, final IChartPainter painter, final IChartPainter.ThreeD p3d,
			final ChartOutput chart, final int width, final int height) {
		final ChartDataSet dataset = chart.getChartdataset();
		final ChartProperties props = chart.getProperties();
		if (dataset == null || props == null) return;

		final int bgRgba = NativeChartTheme.pack(props.getBackgroundColor());
		final boolean darkBg = NativeChartTheme.isDarkBackground(bgRgba);
		final int textRgba = NativeChartTheme.pack(props.getTextColor(),
				darkBg ? IChartPainter.packRgba(241, 245, 249, 255) : IChartPainter.packRgba(44, 62, 80, 255));
		final int axisRgba = NativeChartTheme.resolveAxisLineColor(props.getAxesColor(), bgRgba);
		final int gridRgba = NativeChartTheme.resolveGridColor(props.getAxesColor(), bgRgba);

		final List<NativeChartLayout.LegendItem> legendItems = NativeChartLayout.collectSeriesLegendItems(scope,
				dataset, true);
		final NativeChartLayout.ChromeBox chrome = NativeChartLayout.layoutAndDrawOuterChrome(painter, width, height,
				chart.getName(), props, legendItems, props.getSeriesLabelPosition());

		final List<ChartDataSeries> seriesList = new ArrayList<>();
		final List<String> seriesLabels = new ArrayList<>();
		final List<Integer> seriesColors = new ArrayList<>();
		int maxCats = 0;
		double minVal = 0.0, maxVal = Double.NEGATIVE_INFINITY;
		boolean hasVal = false;
		List<String> catLabels = List.of();

		int sIdx = 0;
		for (final String id : dataset.getDataSeriesIds(scope)) {
			final ChartDataSeries s = dataset.getDataSeries(scope, id);
			if (s == null) continue;
			final List<String> cv = s.getCValues(scope);
			final DoubleList yv = s.getYValues(scope);
			final int n = Math.min(cv.size(), yv.size());
			if (n > maxCats) { maxCats = n; catLabels = cv; }
			for (int i = 0; i < n; i++) {
				final double v = yv.get(i);
				if (Double.isFinite(v)) {
					if (v < minVal) minVal = v;
					if (v > maxVal) maxVal = v;
					hasVal = true;
				}
			}
			final Comparable<?> leg = s.getSerieLegend(scope);
			seriesList.add(s);
			seriesLabels.add(leg == null ? "" : leg.toString());
			seriesColors.add(NativeChartTheme.pack(s.getMycolor(),
					NativeChartTheme.pack(ChartProperties.getDefaultSeriesColor(scope, sIdx))));
			sIdx++;
		}

		final double[] zBounds = NativeChartScale.resolveAxisBounds(minVal, hasVal ? maxVal : 1.0, hasVal,
				props.getYRange(), props.isYLogscale(), true, true);
		final double zMin = zBounds[0], zMax = zBounds[1];
		final double invZ = zMax > zMin ? 1.0 / (zMax - zMin) : 1.0;

		p3d.begin3DPlot(chrome.contentX(), chrome.contentY(), chrome.contentW(), chrome.contentH(), bgRgba, axisRgba,
				gridRgba, textRgba, true, props.isGridLinesVisible(), false);

		final int cols = Math.max(1, maxCats);
		final int rows = Math.max(1, seriesList.size());
		final float[] xPos = new float[cols];
		final String[] xLab = new String[cols];
		for (int c = 0; c < cols; c++) {
			xPos[c] = (c + 0.5f) / cols;
			xLab[c] = c < catLabels.size() ? catLabels.get(c) : Integer.toString(c);
		}
		final float[] yPos = new float[rows];
		final String[] yLab = new String[rows];
		for (int r = 0; r < rows; r++) {
			yPos[r] = (r + 0.5f) / rows;
			yLab[r] = r < seriesLabels.size() ? seriesLabels.get(r) : "";
		}
		final List<NativeChartScale.Tick> zTicks = NativeChartScale.generateTicks(zMin, zMax, props.isYLogscale(),
				props.getYTickUnit(), 5, null, null);
		p3d.set3DAxes(props.getXLabel() != null ? props.getXLabel() : "", xPos, xLab, "", yPos, yLab,
				props.getYLabel() != null ? props.getYLabel() : "", normalizeTicks(zTicks, zMin, zMax),
				extractLabels(zTicks));

		final float cellW = 1f / cols;
		final float cellD = 1f / rows;
		final float gapFrac = props.getGap() >= 0.0 ? (float) Math.clamp(props.getGap(), 0.05, 0.7) : 0.24f;
		final float halfW = cellW * (1f - gapFrac) * 0.46f;
		final float halfD = cellD * (1f - Math.min(0.45f, gapFrac)) * 0.44f;
		final float zZero = (float) Math.clamp((0.0 - zMin) * invZ, 0.0, 1.0) - 0.5f;

		for (int r = 0; r < seriesList.size(); r++) {
			final DoubleList yv = seriesList.get(r).getYValues(scope);
			final int rgba = seriesColors.get(r);
			final float cy = (r + 0.5f) / rows - 0.5f;
			for (int c = 0; c < Math.min(maxCats, yv.size()); c++) {
				final double val = yv.get(c);
				if (!Double.isFinite(val)) continue;
				final float cx = (c + 0.5f) / cols - 0.5f;
				final float zVal = (float) Math.clamp((val - zMin) * invZ, 0.0, 1.0) - 0.5f;
				final float z0 = Math.min(zZero, zVal);
				final float z1 = Math.max(zZero, zVal);
				final float topZ = Math.max(z0 + 0.008f, z1);
				p3d.addBox3D(cx - halfW, cy - halfD, z0, cx + halfW, cy + halfD, topZ, rgba);
				final String name = !seriesLabels.get(r).isEmpty() ? seriesLabels.get(r)
						: (c < catLabels.size() ? catLabels.get(c) : "");
				p3d.addPickTarget3D(cx, cy, topZ, 18f,
						(name.isEmpty() ? "" : name + " ") + NativeChartScale.formatNumber(val, 0.01));
			}
		}
		p3d.end3DPlot();
	}

	// =========================================================================
	// 3. 3D SCATTER / 3D TRAJECTORY / 3D PARALLEL SERIES RIBBONS
	// =========================================================================

	private void renderCartesian3D(final IScope scope, final IChartPainter painter, final IChartPainter.ThreeD p3d,
			final ChartOutput chart, final int width, final int height) {
		final ChartDataSet dataset = chart.getChartdataset();
		final ChartProperties props = chart.getProperties();
		if (dataset == null || props == null) return;

		final int bgRgba = NativeChartTheme.pack(props.getBackgroundColor());
		final boolean darkBg = NativeChartTheme.isDarkBackground(bgRgba);
		final int textRgba = NativeChartTheme.pack(props.getTextColor(),
				darkBg ? IChartPainter.packRgba(241, 245, 249, 255) : IChartPainter.packRgba(44, 62, 80, 255));
		final int axisRgba = NativeChartTheme.resolveAxisLineColor(props.getAxesColor(), bgRgba);
		final int gridRgba = NativeChartTheme.resolveGridColor(props.getAxesColor(), bgRgba);

		final List<NativeChartLayout.LegendItem> legendItems = NativeChartLayout.collectSeriesLegendItems(scope,
				dataset, false);
		final NativeChartLayout.ChromeBox chrome = NativeChartLayout.layoutAndDrawOuterChrome(painter, width, height,
				chart.getName(), props, legendItems, props.getSeriesLabelPosition());

		final List<ChartDataSeries> seriesList = new ArrayList<>();
		final List<Integer> seriesColors = new ArrayList<>();
		boolean hasExplicitZ = false;

		int sIdx = 0;
		for (final String id : dataset.getDataSeriesIds(scope)) {
			final ChartDataSeries s = dataset.getDataSeries(scope, id);
			if (s == null) continue;
			if (!s.getSValues(scope).isEmpty()) hasExplicitZ = true;
			seriesList.add(s);
			seriesColors.add(NativeChartTheme.pack(s.getMycolor(),
					NativeChartTheme.pack(ChartProperties.getDefaultSeriesColor(scope, sIdx))));
			sIdx++;
		}

		p3d.begin3DPlot(chrome.contentX(), chrome.contentY(), chrome.contentW(), chrome.contentH(), bgRgba, axisRgba,
				gridRgba, textRgba, true, props.isGridLinesVisible(), false);

		if (hasExplicitZ) {
			render3DPointCloudOrTrajectory(scope, p3d, props, seriesList, seriesColors);
		} else {
			render3DParallelSeriesRibbons(scope, p3d, props, chart.getChartType(), seriesList, seriesColors);
		}
		p3d.end3DPlot();
	}

	private void render3DPointCloudOrTrajectory(final IScope scope, final IChartPainter.ThreeD p3d,
			final ChartProperties props, final List<ChartDataSeries> seriesList, final List<Integer> seriesColors) {
		double minX = Double.POSITIVE_INFINITY, maxX = Double.NEGATIVE_INFINITY;
		double minY = Double.POSITIVE_INFINITY, maxY = Double.NEGATIVE_INFINITY;
		double minZ = Double.POSITIVE_INFINITY, maxZ = Double.NEGATIVE_INFINITY;
		boolean hasData = false;

		for (final ChartDataSeries s : seriesList) {
			final DoubleList xv = s.getXValues(scope), yv = s.getYValues(scope), zv = s.getSValues(scope);
			final int n = Math.min(xv.size(), Math.min(yv.size(), zv.size()));
			final double[] xa = xv.rawArray(), ya = yv.rawArray(), za = zv.rawArray();
			for (int i = 0; i < n; i++) {
				if (!Double.isFinite(xa[i]) || !Double.isFinite(ya[i]) || !Double.isFinite(za[i])) continue;
				if (xa[i] < minX) minX = xa[i]; if (xa[i] > maxX) maxX = xa[i];
				if (ya[i] < minY) minY = ya[i]; if (ya[i] > maxY) maxY = ya[i];
				if (za[i] < minZ) minZ = za[i]; if (za[i] > maxZ) maxZ = za[i];
				hasData = true;
			}
		}

		final double[] xB = NativeChartScale.resolveAxisBounds(minX, maxX, hasData, props.getXRange(),
				props.isXLogscale(), false, true);
		final double[] yB = NativeChartScale.resolveAxisBounds(minY, maxY, hasData, props.getYRange(),
				props.isYLogscale(), false, true);
		final double[] zB = NativeChartScale.resolveAxisBounds(minZ, maxZ, hasData, null, false, false, true);

		final List<NativeChartScale.Tick> xTicks = NativeChartScale.generateTicks(xB[0], xB[1], props.isXLogscale(),
				props.getXTickUnit(), 5, null, null);
		final List<NativeChartScale.Tick> yTicks = NativeChartScale.generateTicks(yB[0], yB[1], props.isYLogscale(),
				props.getYTickUnit(), 5, null, null);
		final List<NativeChartScale.Tick> zTicks = NativeChartScale.generateTicks(zB[0], zB[1], false, -1, 5, null, null);
		p3d.set3DAxes(props.getXLabel() != null ? props.getXLabel() : "X", normalizeTicks(xTicks, xB[0], xB[1]),
				extractLabels(xTicks), props.getYLabel() != null ? props.getYLabel() : "Y",
				normalizeTicks(yTicks, yB[0], yB[1]), extractLabels(yTicks), "Z",
				normalizeTicks(zTicks, zB[0], zB[1]), extractLabels(zTicks));

		final double invX = xB[1] > xB[0] ? 1.0 / (xB[1] - xB[0]) : 1.0;
		final double invY = yB[1] > yB[0] ? 1.0 / (yB[1] - yB[0]) : 1.0;
		final double invZ = zB[1] > zB[0] ? 1.0 / (zB[1] - zB[0]) : 1.0;

		for (int sIdx = 0; sIdx < seriesList.size(); sIdx++) {
			final ChartDataSeries s = seriesList.get(sIdx);
			final ChartDataSource src = s.getMysource();
			final int rgba = seriesColors.get(sIdx);
			final boolean showLine = src == null || src.showLine;
			final boolean showMarker = src == null || src.useMarker;

			final DoubleList xv = s.getXValues(scope), yv = s.getYValues(scope), zv = s.getSValues(scope);
			final int n = Math.min(xv.size(), Math.min(yv.size(), zv.size()));
			final double[] xa = xv.rawArray(), ya = yv.rawArray(), za = zv.rawArray();
			final int markerStride = n > 600 ? Math.max(1, n / 400) : 1;
			final boolean drawDrops = !showLine && n <= 200;
			final int dropRgba = NativeChartTheme.withAlpha(rgba, 75);

			float prevX = Float.NaN, prevY = Float.NaN, prevZ = Float.NaN;
			for (int i = 0; i < n; i++) {
				if (!Double.isFinite(xa[i]) || !Double.isFinite(ya[i]) || !Double.isFinite(za[i])) {
					prevX = Float.NaN;
					continue;
				}
				final float px = (float) Math.clamp((xa[i] - xB[0]) * invX, 0.0, 1.0) - 0.5f;
				final float py = (float) Math.clamp((ya[i] - yB[0]) * invY, 0.0, 1.0) - 0.5f;
				final float pz = (float) Math.clamp((za[i] - zB[0]) * invZ, 0.0, 1.0) - 0.5f;

				if (showLine && Float.isFinite(prevX)) {
					p3d.drawLine3D(prevX, prevY, prevZ, px, py, pz, rgba);
				}
				if (showMarker && (i % markerStride == 0 || i == n - 1)) {
					p3d.addSphere3D(px, py, pz, n > 200 ? 0.012f : 0.018f, rgba);
					if (drawDrops) {
						p3d.drawLine3D(px, py, pz, px, py, -0.5f, dropRgba);
					}
					p3d.addPickTarget3D(px, py, pz, 14f,
							"(" + NativeChartScale.formatNumber(xa[i], 0.01) + ", "
									+ NativeChartScale.formatNumber(ya[i], 0.01) + ", "
									+ NativeChartScale.formatNumber(za[i], 0.01) + ")");
				}
				prevX = px; prevY = py; prevZ = pz;
			}
		}
	}

	private void render3DParallelSeriesRibbons(final IScope scope, final IChartPainter.ThreeD p3d,
			final ChartProperties props, final int chartKind, final List<ChartDataSeries> seriesList,
			final List<Integer> seriesColors) {
		double minX = Double.POSITIVE_INFINITY, maxX = Double.NEGATIVE_INFINITY;
		double minZ = Double.POSITIVE_INFINITY, maxZ = Double.NEGATIVE_INFINITY;
		boolean hasData = false;

		for (final ChartDataSeries s : seriesList) {
			final DoubleList xv = s.getXValues(scope), yv = s.getYValues(scope);
			final int n = Math.min(xv.size(), yv.size());
			final double[] xa = xv.rawArray(), ya = yv.rawArray();
			for (int i = 0; i < n; i++) {
				if (!Double.isFinite(xa[i]) || !Double.isFinite(ya[i])) continue;
				if (xa[i] < minX) minX = xa[i]; if (xa[i] > maxX) maxX = xa[i];
				if (ya[i] < minZ) minZ = ya[i]; if (ya[i] > maxZ) maxZ = ya[i];
				hasData = true;
			}
		}

		final double[] xB = NativeChartScale.resolveAxisBounds(minX, maxX, hasData, props.getXRange(),
				props.isXLogscale(), false, chartKind != ChartOutput.SERIES_CHART);
		final double[] zB = NativeChartScale.resolveAxisBounds(minZ, maxZ, hasData, props.getYRange(),
				props.isYLogscale(), true, true);

		final int sCount = Math.max(1, seriesList.size());
		final float[] yPos = new float[sCount];
		final String[] yLab = new String[sCount];
		for (int i = 0; i < seriesList.size(); i++) {
			yPos[i] = (i + 0.5f) / sCount;
			final Comparable<?> leg = seriesList.get(i).getSerieLegend(scope);
			yLab[i] = leg == null ? "" : leg.toString();
		}

		final List<NativeChartScale.Tick> xTicks = NativeChartScale.generateTicks(xB[0], xB[1], props.isXLogscale(),
				props.getXTickUnit(), 5, null, null);
		final List<NativeChartScale.Tick> zTicks = NativeChartScale.generateTicks(zB[0], zB[1], props.isYLogscale(),
				props.getYTickUnit(), 5, null, null);
		final String xTitle = props.getXLabel() != null ? props.getXLabel()
				: (chartKind == ChartOutput.SERIES_CHART ? "time" : "X");
		p3d.set3DAxes(xTitle, normalizeTicks(xTicks, xB[0], xB[1]), extractLabels(xTicks), "", yPos, yLab,
				props.getYLabel() != null ? props.getYLabel() : "", normalizeTicks(zTicks, zB[0], zB[1]),
				extractLabels(zTicks));

		final double invX = xB[1] > xB[0] ? 1.0 / (xB[1] - xB[0]) : 1.0;
		final double invZ = zB[1] > zB[0] ? 1.0 / (zB[1] - zB[0]) : 1.0;
		final float halfThick = Math.min(0.05f, 0.30f / sCount);
		final float zFloor = (float) Math.clamp((0.0 - zB[0]) * invZ, 0.0, 1.0) - 0.5f;

		for (int sIdx = 0; sIdx < seriesList.size(); sIdx++) {
			final ChartDataSeries s = seriesList.get(sIdx);
			final int rgba = seriesColors.get(sIdx);
			final int sideRgba = NativeChartTheme.adjustLightness(rgba, -0.06f);
			final float cy = (sIdx + 0.5f) / sCount - 0.5f;
			final float y0 = cy - halfThick, y1 = cy + halfThick;

			final DoubleList xv = s.getXValues(scope), yv = s.getYValues(scope);
			final int n = Math.min(xv.size(), yv.size());
			final double[] xa = xv.rawArray(), ya = yv.rawArray();
			final int stride = n > 400 ? Math.max(1, n / 300) : 1;

			float prevX = Float.NaN, prevZ = Float.NaN;
			for (int i = 0; i < n; i += stride) {
				final int idx = (i + stride >= n) ? n - 1 : i;
				if (!Double.isFinite(xa[idx]) || !Double.isFinite(ya[idx])) { prevX = Float.NaN; continue; }
				final float px = (float) Math.clamp((xa[idx] - xB[0]) * invX, 0.0, 1.0) - 0.5f;
				final float pz = (float) Math.clamp((ya[idx] - zB[0]) * invZ, 0.0, 1.0) - 0.5f;
				if (Float.isFinite(prevX)) {
					// Top ribbon strip
					p3d.addQuad3D(prevX, y0, prevZ, 0, 0, 1, rgba, px, y0, pz, 0, 0, 1, rgba,
							px, y1, pz, 0, 0, 1, rgba, prevX, y1, prevZ, 0, 0, 1, rgba);
					// Front & back vertical walls down to zFloor
					p3d.addQuad3D(prevX, y0, zFloor, 0, -1, 0, sideRgba, px, y0, zFloor, 0, -1, 0, sideRgba,
							px, y0, pz, 0, -1, 0, rgba, prevX, y0, prevZ, 0, -1, 0, rgba);
					p3d.addQuad3D(px, y1, zFloor, 0, 1, 0, sideRgba, prevX, y1, zFloor, 0, 1, 0, sideRgba,
							prevX, y1, prevZ, 0, 1, 0, rgba, px, y1, pz, 0, 1, 0, rgba);
				}
				if (idx == n - 1 || i % (stride * 12) == 0) {
					p3d.addPickTarget3D(px, cy, pz, 14f,
							(yLab[sIdx].isEmpty() ? "" : yLab[sIdx] + ": ")
									+ NativeChartScale.formatNumber(ya[idx], 0.01));
				}
				prevX = px; prevZ = pz;
				if (idx == n - 1) break;
			}
		}
	}

	// =========================================================================
	// 4. TRUE ROTATABLE 3D PIE (kind: pie style: 3d)
	// =========================================================================

	private void renderPie3D(final IScope scope, final IChartPainter painter, final IChartPainter.ThreeD p3d,
			final ChartOutput chart, final int width, final int height) {
		final ChartDataSet dataset = chart.getChartdataset();
		final ChartProperties props = chart.getProperties();
		if (dataset == null || props == null) return;

		final int bgRgba = NativeChartTheme.pack(props.getBackgroundColor());
		final boolean darkBg = NativeChartTheme.isDarkBackground(bgRgba);
		final int textRgba = NativeChartTheme.pack(props.getTextColor(),
				darkBg ? IChartPainter.packRgba(241, 245, 249, 255) : IChartPainter.packRgba(44, 62, 80, 255));
		final int axisRgba = NativeChartTheme.resolveAxisLineColor(props.getAxesColor(), bgRgba);
		final int gridRgba = NativeChartTheme.resolveGridColor(props.getAxesColor(), bgRgba);

		final List<NativeChartLayout.LegendItem> legendItems = NativeChartLayout.collectSeriesLegendItems(scope,
				dataset, true);
		final String legPos = "none".equals(props.getSeriesLabelPosition()) ? "none"
				: (IKeyword.DEFAULT.equals(props.getSeriesLabelPosition()) ? "bottom"
						: props.getSeriesLabelPosition());
		final NativeChartLayout.ChromeBox chrome = NativeChartLayout.layoutAndDrawOuterChrome(painter, width, height,
				chart.getName(), props, legendItems, legPos);

		final List<String> names = new ArrayList<>();
		final List<Double> vals = new ArrayList<>();
		final List<Integer> cols = new ArrayList<>();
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
				sum += v;
			}
			idx++;
		}

		p3d.begin3DPlot(chrome.contentX(), chrome.contentY(), chrome.contentW(), chrome.contentH(), bgRgba, axisRgba,
				gridRgba, textRgba, false, false, true);

		if (sum > 0.0 && !vals.isEmpty()) {
			final float radius = 0.44f;
			final float halfH = 0.085f;
			float angle = HALF_PI;
			for (int i = 0; i < vals.size(); i++) {
				final float sweep = (float) (vals.get(i) / sum * TWO_PI);
				final int rgba = cols.get(i);
				final int steps = Math.max(4, (int) Math.ceil(sweep / (Math.PI / 24.0)));
				final float dTheta = sweep / steps;

				for (int k = 0; k < steps; k++) {
					final float a0 = angle - k * dTheta;
					final float a1 = a0 - dTheta;
					final float c0 = (float) Math.cos(a0), s0 = (float) Math.sin(a0);
					final float c1 = (float) Math.cos(a1), s1 = (float) Math.sin(a1);
					final float x0 = c0 * radius, y0 = s0 * radius;
					final float x1 = c1 * radius, y1 = s1 * radius;

					// Top cap (+Z)
					p3d.addTriangle3D(0f, 0f, halfH, 0, 0, 1, rgba, x1, y1, halfH, 0, 0, 1, rgba, x0, y0, halfH, 0, 0,
							1, rgba);
					// Bottom cap (-Z)
					p3d.addTriangle3D(0f, 0f, -halfH, 0, 0, -1, rgba, x0, y0, -halfH, 0, 0, -1, rgba, x1, y1, -halfH,
							0, 0, -1, rgba);
					// Curved cylindrical outer wall with smooth radial normals
					p3d.addQuad3D(x0, y0, -halfH, c0, s0, 0, rgba, x0, y0, halfH, c0, s0, 0, rgba,
							x1, y1, halfH, c1, s1, 0, rgba, x1, y1, -halfH, c1, s1, 0, rgba);
				}

				// Slice pick target at mid-radius on top face
				final float mid = angle - sweep * 0.5f;
				final double pct = vals.get(i) / sum * 100.0;
				final String label = (StringUtils.isNotBlank(names.get(i)) ? names.get(i) + " = " : "")
						+ NativeChartScale.formatNumber(vals.get(i), 0.01) + " ("
						+ String.format(Locale.ROOT, "%.1f%%", pct) + ")";
				p3d.addPickTarget3D((float) Math.cos(mid) * radius * 0.62f, (float) Math.sin(mid) * radius * 0.62f,
						halfH, 28f, label);
				angle -= sweep;
			}
		}
		p3d.end3DPlot();
	}

	// =========================================================================
	// Helpers
	// =========================================================================

	private static void draw2DColorbar(final IChartPainter painter, final ChartProperties props, final int[] stops,
			final double minZ, final double maxZ, final String title, final float barX, final float barY,
			final float barH, final int textRgba, final int axisRgba) {
		final float barW = 12f;
		final int bands = 32;
		final float bandH = barH / bands;
		for (int b = 0; b < bands; b++) {
			final float tTop = 1f - (float) b / bands;
			final float tBot = 1f - (float) (b + 1) / bands;
			painter.fillRectMesh(barX, barY + b * bandH, barW, bandH + 0.5f, sampleMultiStopLut(stops, tTop),
					sampleMultiStopLut(stops, tBot), NativeChartTheme.Z_FILL_FRONT);
		}
		painter.drawRectSdf(barX + barW * 0.5f, barY + barH * 0.5f, barW * 0.5f, barH * 0.5f, 1.5f, 0, 1f, axisRgba);

		final String tickFace = props.getTickFontFace();
		final int tickStyle = NativeChartTheme.toPainterFontStyle(props.getTickFontStyle());
		final float tickSize = Math.clamp(props.getTickFontSize(), 7, 16);
		final List<NativeChartScale.Tick> ticks = NativeChartScale.generateTicks(minZ, maxZ, false, -1, 5, null, null);
		final double invZ = maxZ > minZ ? 1.0 / (maxZ - minZ) : 1.0;
		for (final NativeChartScale.Tick tk : ticks) {
			final float py = barY + barH * (1f - (float) Math.clamp((tk.value() - minZ) * invZ, 0.0, 1.0));
			painter.drawLine(barX + barW, py, barX + barW + 3f, py, 1f, axisRgba, IChartPainter.LINE_SOLID, false);
			painter.drawText(tk.label(), barX + barW + 5f, py, 0f, 0.5f, 0f, tickFace, tickStyle, tickSize, textRgba);
		}
		if (StringUtils.isNotBlank(title)) {
			painter.drawText(title, barX + barW * 0.5f, barY - 4f, 0.5f, 0f, 0f, tickFace, tickStyle, tickSize,
					textRgba);
		}
	}

	private static float[] normalizeTicks(final List<NativeChartScale.Tick> ticks, final double min, final double max) {
		final float[] out = new float[ticks.size()];
		final double inv = max > min ? 1.0 / (max - min) : 1.0;
		for (int i = 0; i < ticks.size(); i++) {
			out[i] = (float) Math.clamp((ticks.get(i).value() - min) * inv, 0.0, 1.0);
		}
		return out;
	}

	private static String[] extractLabels(final List<NativeChartScale.Tick> ticks) {
		final String[] out = new String[ticks.size()];
		for (int i = 0; i < ticks.size(); i++) {
			out[i] = ticks.get(i).label();
		}
		return out;
	}

	private static int[] resolvePaletteStops(final IScope scope, final ChartDataSeries serie, final int bgRgba) {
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
			} catch (final RuntimeException _) {}
		}
		final int minCol = serie != null && serie.getMyMincolor() != null
				? NativeChartTheme.pack(serie.getMyMincolor()) : IChartPainter.packRgba(37, 99, 235, 255);
		final int maxCol = serie != null && serie.getMycolor() != null
				? NativeChartTheme.pack(serie.getMycolor()) : IChartPainter.packRgba(239, 68, 68, 255);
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
}
