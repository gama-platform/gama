/*******************************************************************************************************
 *
 * NativeChartRenderer.java, in gama.extension.charts, is part of the source code of the GAMA modeling and simulation
 * platform (v.2025-03).
 *
 * (c) 2007-2026 UMI 209 UMMISCO IRD/SU & Partners (IRIT, MIAT, ESPACE-DEV, CTU)
 *
 * Visit https://github.com/gama-platform/gama for license information and contacts.
 *
 ********************************************************************************************************/
package gama.extension.charts;

import java.awt.Point;

import gama.api.runtime.scope.IScope;
import gama.api.ui.displays.IChartPainter;
import gama.api.ui.displays.IDisplaySurface;

/**
 * Per-chart coordinator dispatching native OpenGL4 vector rendering across GAMA's 8 chart kinds and retaining the
 * latest {@link NativeChartLayout.HoverTarget} for O(1) mouse coordinate inspection.
 */
final class NativeChartRenderer {

	private NativeCartesianRenderer cartesian;
	private NativeCategoryRenderer category;
	private NativePolarMatrixRenderer polarMatrix;
	private Native3DChartRenderer chart3D;
	private volatile NativeChartLayout.HoverTarget lastHover;

	static boolean isEnabled(final int chartKind) {
		return supportsKind(chartKind) && Boolean.TRUE.equals(ChartPreferences.CHART_NATIVE_RENDERER.getValue());
	}

	static boolean isEnabledOn(final IDisplaySurface surface, final int chartKind) {
		return isEnabled(chartKind) && surface != null && surface.getIGraphics() != null
				&& surface.getIGraphics().getChartPainter() != null;
	}

	boolean render(final IScope scope, final IChartPainter painter, final ChartOutput chart, final int width,
			final int height) {
		if (painter == null || chart == null || width <= 0 || height <= 0
				|| !Boolean.TRUE.equals(ChartPreferences.CHART_NATIVE_RENDERER.getValue())) {
			return false;
		}
		final int kind = chart.getChartType();
		if (!supportsKind(kind)) return false;

		painter.beginChart(width, height);
		try {
			if (Native3DChartRenderer.shouldRender3D(painter, chart)) {
				if (chart3D == null) chart3D = new Native3DChartRenderer();
				if (chart3D.render(scope, painter, chart, width, height)) {
					lastHover = null;
					return true;
				}
			}
			lastHover = switch (kind) {
				case ChartOutput.SERIES_CHART, ChartOutput.XY_CHART, ChartOutput.SCATTER_CHART -> {
					if (cartesian == null) cartesian = new NativeCartesianRenderer();
					yield cartesian.render(scope, painter, chart, width, height);
				}
				case ChartOutput.HISTOGRAM_CHART, ChartOutput.BOX_WHISKER_CHART -> {
					if (category == null) category = new NativeCategoryRenderer();
					yield category.render(scope, painter, chart, width, height);
				}
				case ChartOutput.PIE_CHART, ChartOutput.RADAR_CHART, ChartOutput.HEATMAP_CHART -> {
					if (polarMatrix == null) polarMatrix = new NativePolarMatrixRenderer();
					yield polarMatrix.render(scope, painter, chart, width, height);
				}
				default -> null;
			};
			return true;
		} finally {
			painter.endChart();
		}
	}

	boolean formatHover(final int xOnScreen, final int yOnScreen, final Point positionInPixels,
			final StringBuilder sb) {
		final NativeChartLayout.HoverTarget hover = lastHover;
		if (hover == null || positionInPixels == null || sb == null) return false;
		final int before = sb.length();
		hover.formatHover(xOnScreen - positionInPixels.x, yOnScreen - positionInPixels.y, sb);
		return sb.length() > before;
	}

	void clear() {
		lastHover = null;
	}

	static boolean supportsKind(final int kind) {
		return switch (kind) {
			case ChartOutput.SERIES_CHART, ChartOutput.XY_CHART, ChartOutput.SCATTER_CHART,
					ChartOutput.HISTOGRAM_CHART, ChartOutput.BOX_WHISKER_CHART,
					ChartOutput.PIE_CHART, ChartOutput.RADAR_CHART, ChartOutput.HEATMAP_CHART -> true;
			default -> false;
		};
	}
}
