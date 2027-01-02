/*******************************************************************************************************
 *
 * ChartPreferences.java, in gama.extension.charts, is part of the source code of the GAMA modeling and simulation
 * platform (v.2025-03).
 *
 * (c) 2007-2026 UMI 209 UMMISCO IRD/SU & Partners (IRIT, MIAT, ESPACE-DEV, CTU)
 *
 * Visit https://github.com/gama-platform/gama for license information and contacts.
 *
 ********************************************************************************************************/
package gama.extension.charts;

import static gama.api.utils.prefs.GamaPreferences.CREAM_PAPER;
import static gama.api.utils.prefs.GamaPreferences.MINERAL;
import static gama.api.utils.prefs.GamaPreferences.SWISS;
import static gama.api.utils.prefs.GamaPreferences.WARM_AMBER;
import static gama.api.utils.prefs.GamaPreferences.create;

import java.awt.Font;

import gama.api.GAMA;
import gama.api.gaml.types.IType;
import gama.api.types.color.GamaColorFactory;
import gama.api.types.color.IColor;
import gama.api.utils.prefs.GamaPreferences;
import gama.api.utils.prefs.Pref;

/**
 * The "Default Chart Properties" preferences, shown in the "Displays" tab of the GAMA preferences. They are registered
 * when the chart bundle is activated (see {@link ChartsActivator}); their keys are those used before the charts moved
 * out of {@code gama.core}, so stored values and the corresponding {@code gama.pref_*} GAML variables are preserved.
 */
public final class ChartPreferences {

	/** The display name of the tab in which chart preferences are shown. */
	public static final String NAME = GamaPreferences.Displays.NAME;

	/** Group name for chart preferences. */
	public static final String CHARTS_GROUP = "Default Chart Properties";

	/**
	 * Whether chart data points should be kept in memory (enabling CSV export) rather than discarded to reduce
	 * memory usage.
	 */
	public static final Pref<Boolean> CHART_MEMORIZE = create("pref_display_memorize_charts",
			"Keep chart values in memory (to save them as CSV) or not (to lower memory usage)", true, IType.BOOL,
			true).in(NAME, CHARTS_GROUP).inPlayer(false);

	/**
	 * Whether charts render through GAMA's native vector chart pipeline (GPU primitives on OpenGL4, {@code Graphics2D}
	 * vector drawing on Java2D, legacy OpenGL, and headless image exports) instead of JFreeChart.
	 */
	public static final Pref<Boolean> CHART_NATIVE_RENDERER = create("pref_chart_native_renderer",
			"Use native vector chart renderer (instead of JFreeChart)", true, IType.BOOL, true).in(NAME, CHARTS_GROUP)
					.inPlayer(true).onChange(_ -> {
						if (GAMA.getExperiment() != null) { GAMA.getExperiment().refreshAllOutputs(); }
					});

	/**
	 * Raster scale relative to native device resolution: {@code 1.0} is native resolution, values above it
	 * supersample, and values below it trade quality for speed. Java2D charts draw directly at target resolution.
	 */
	public static final Pref<Double> CHART_QUALITY = create("pref_chart_quality",
			"Chart raster scale (1 = native resolution, 2 = supersampling; higher uses more resources)", 1.5,
			IType.FLOAT, true).in(NAME, CHARTS_GROUP).inPlayer(true).between(0.1, 2.0);

	/** Chart default title font face. */
	public static final Pref<String> CHART_TITLE_FONT =
			create("pref_chart_title_font", "Default chart title font face", Font.SANS_SERIF, IType.STRING, true)
					.in(NAME, CHARTS_GROUP);

	/** Chart default title font size. */
	public static final Pref<Integer> CHART_TITLE_FONT_SIZE =
			create("pref_chart_title_font_size", "Default chart title font size", 14, IType.INT, true)
					.in(NAME, CHARTS_GROUP).between(8, 36);

	/** Chart default label font face. */
	public static final Pref<String> CHART_LABEL_FONT =
			create("pref_chart_label_font", "Default chart label font face", Font.SANS_SERIF, IType.STRING, true)
					.in(NAME, CHARTS_GROUP);

	/** Chart default label font size. */
	public static final Pref<Integer> CHART_LABEL_FONT_SIZE =
			create("pref_chart_label_font_size", "Default chart label font size", 11, IType.INT, true)
					.in(NAME, CHARTS_GROUP).between(6, 24);

	/** Whether chart background color follows default display background color. */
	public static final Pref<Boolean> CHART_MATCH_DISPLAY_BACKGROUND =
			create("pref_chart_match_display_bg", "Chart background follows default display background", true,
					IType.BOOL, true).in(NAME, CHARTS_GROUP).deactivates("pref_chart_background_color");

	/** Custom default background color for charts (when not matching display background). */
	public static final Pref<IColor> CHART_BACKGROUND_COLOR = create("pref_chart_background_color",
			"Custom default chart background color", CREAM_PAPER, IType.COLOR, true).in(NAME, CHARTS_GROUP);

	/** Chart default text color. */
	public static final Pref<IColor> CHART_TEXT_COLOR = create("pref_chart_text_color", "Default chart text color",
			() -> GamaColorFactory.get(44, 62, 80), IType.COLOR, true).in(NAME, CHARTS_GROUP);

	/** Chart default axes & grid line color. */
	public static final Pref<IColor> CHART_GRID_COLOR =
			create("pref_chart_grid_color", "Default chart axes and gridlines color",
					() -> GamaColorFactory.get(210, 215, 220), IType.COLOR, true).in(NAME, CHARTS_GROUP);

	/** Whether chart grid lines are visible by default. */
	public static final Pref<Boolean> CHART_GRID_LINES =
			create("pref_chart_show_gridlines", "Display grid lines on charts", true, IType.BOOL, true).in(NAME,
					CHARTS_GROUP);

	/** Default thickness of series lines on charts. */
	public static final Pref<Double> CHART_LINE_THICKNESS =
			create("pref_chart_line_thickness", "Default thickness of series lines", 2.0, IType.FLOAT, true)
					.in(NAME, CHARTS_GROUP).between(0.5, 10.0);

	/** The Constant CHART_PALETTE_VIVID. */
	public static final String CHART_PALETTE_VIVID = "Vivid (12 distinct colors)";

	/** The Constant CHART_PALETTE_TABLEAU. */
	public static final String CHART_PALETTE_TABLEAU = "Tableau 10 (10 distinct colors)";

	/** The Constant CHART_PALETTE_NEON. */
	public static final String CHART_PALETTE_NEON = "Neon (8 vibrant colors)";

	/** The Constant CHART_PALETTE_PASTEL. */
	public static final String CHART_PALETTE_PASTEL = "Pastel (10 soft colors)";

	/** The Constant CHART_PALETTE_QUALITATIVE. */
	public static final String CHART_PALETTE_QUALITATIVE = "Qualitative (9 colors - ColorBrewer)";

	/** The Constant CHART_PALETTE_DIVERGING. */
	public static final String CHART_PALETTE_DIVERGING = "Diverging (11 colors - ColorBrewer)";

	/** The Constant CHART_PALETTE_BASIC. */
	public static final String CHART_PALETTE_BASIC = "Basic (5 colors)";

	/** The Constant CHART_PALETTE_PIVOT. */
	public static final String CHART_PALETTE_PIVOT = "Based on pivot color (9 colors)";

	/** The Constant CHART_PALETTE_RANDOM. */
	public static final String CHART_PALETTE_RANDOM = "Random";

	/** Default color palette scheme for chart series. */
	public static final Pref<String> CHART_COLOR_PALETTE =
			create("pref_chart_color_palette", "Default color palette for chart series", SWISS, IType.STRING, true)
					.in(NAME, CHARTS_GROUP).among(SWISS, WARM_AMBER, MINERAL, CHART_PALETTE_VIVID,
							CHART_PALETTE_TABLEAU, CHART_PALETTE_NEON, CHART_PALETTE_PASTEL,
							CHART_PALETTE_QUALITATIVE, CHART_PALETTE_DIVERGING, CHART_PALETTE_BASIC,
							CHART_PALETTE_PIVOT, CHART_PALETTE_RANDOM);

	/** Pivot color used when the chart color scheme is 'Based on pivot color'. */
	public static final Pref<IColor> CHART_PIVOT_COLOR =
			create("pref_chart_pivot_color", "Pivot color when using 'Based on pivot color' scheme",
					() -> GamaColorFactory.get(31, 120, 180), IType.COLOR, true).in(NAME, CHARTS_GROUP);

	/** Whether data markers are displayed on chart series by default. */
	public static final Pref<Boolean> CHART_SHOW_MARKERS =
			create("pref_chart_show_markers", "Display markers on chart series", true, IType.BOOL, true).in(NAME,
					CHARTS_GROUP);

	/** Default line/series style for chart series. */
	public static final Pref<String> CHART_SERIES_STYLE =
			create("pref_chart_series_style", "Default style for chart series", "line", IType.STRING, true)
					.in(NAME, CHARTS_GROUP).among("line", "spline", "step", "dot", "area", "bar");

	/**
	 * Forces the registration of the chart preferences.
	 */
	static void initialize() {}

	private ChartPreferences() {}

}
