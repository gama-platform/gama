/**
* Name: Series and XY Charts
* Author: Alexis Drogoul
* Description: Showcases GAMA's native vector Cartesian charts (`kind: series` and `kind: xy`) across four panels:
*   1. Monotone Fritsch-Carlson `spline`, `line`, `step`, and zero-crossing gradient `area` styles.
*   2. Cumulative `style: stack` time-series with a floating translucent `onchart` legend card.
*   3. Dual Y-axes (`use_second_y_axis: true`) paired with a multi-decade logarithmic scale (`y_log_scale: true`)
*      spanning sub-unit to thousand-scale values (`[0.01 .. 1000]`).
*   4. Live `kind: xy` predator-prey / Lissajous phase portrait with explicit axis bounds.
*   Includes a second Java2D display so you can compare OpenGL4 (`GL4ChartPainter`) and Java2D (`AWTChartPainter`)
*   rendering side by side, or toggle `gama.pref_chart_native_renderer` in the Preferences / player toolbar.
* Tags: chart, series, xy, spline, area, stack, step, log_scale, second_y_axis, onchart, opengl4, java2d, visualization
*/
model SeriesAndXYCharts

global {
	float t <- 0.0;
	float prey <- 10.0;
	float predator <- 5.0;
	float damped_wave <- 0.0;
	float log_signal <- 0.05;
	float secondary_temp <- 20.0;
	float lissajous_x <- 0.0;
	float lissajous_y <- 0.0;

	reflex step_signals {
		t <- cycle * 0.12;
		// Smooth predator-prey oscillation (Lotka-Volterra)
		float dt <- 0.04;
		float d_prey <- (0.9 * prey - 0.12 * prey * predator) * dt;
		float d_pred <- (0.075 * prey * predator - 0.6 * predator) * dt;
		prey <- max(0.5, prey + d_prey);
		predator <- max(0.5, predator + d_pred);

		// Zero-crossing damped oscillation for gradient area & spline
		damped_wave <- 45.0 * sin(cycle * 9.0) * exp(-((cycle mod 120) / 70.0));

		// Multi-decade positive signal for y_log_scale (0.01 -> ~1000)
		log_signal <- 0.02 * (10.0 ^ (2.2 + 2.1 * sin(cycle * 3.5)));
		secondary_temp <- 22.0 + 8.0 * cos(cycle * 4.5);

		// Lissajous XY phase curve
		lissajous_x <- 10.0 * sin(cycle * 6.0);
		lissajous_y <- 10.0 * sin(cycle * 9.0 + 45.0);
	}
}

experiment "Series & XY Showcase" mode: gui {
	output {
		layout #split consoles: false parameters: false;
		display "OpenGL4 — Series & XY Dashboard" renderer: 3d {
			chart "Spline, Line, Step & Zero-Crossing Area" kind: series
				position: {0, 0} size: {0.5, 0.5}
				x_label: "Cycle" y_label: "Amplitude" x_range: 120 {
				data "Damped Wave (Area)" value: damped_wave style: area color: #cornflowerblue marker: false;
				data "Prey (Spline)" value: prey * 2.0 style: spline color: #mediumseagreen thickness: 2.4 marker: false;
				data "Predator (Step)" value: predator * 2.5 style: step color: #coral thickness: 1.8 marker: false;
				data "Baseline (Line)" value: 12.0 * cos(cycle * 5.0) style: line color: #mediumpurple marker: true;
			}

			chart "Stacked Series + Floating On-Chart Legend" kind: series style: stack
				position: {0.5, 0} size: {0.5, 0.5}
				x_label: "Cycle" y_label: "Total" x_range: 100
				series_label_position: onchart anchor: #top_right {
				data "Solar" value: max(0.0, 28.0 + 22.0 * sin(cycle * 5.0)) color: #goldenrod;
				data "Wind"  value: 18.0 + 10.0 * cos(cycle * 7.5 + 30.0) color: #steelblue;
				data "Hydro" value: 14.0 + 4.0 * sin(cycle * 2.5) color: #teal;
			}

			chart "Multi-Decade Log Scale + Dual Y-Axis" kind: series
				position: {0, 0.5} size: {0.5, 0.5}
				x_label: "Cycle" y_label: "Log Power (0.01–1000)" y2_label: "Temp (°C)"
				y_log_scale: true y2_range: {10, 35} x_range: 120 {
				data "Signal (Log Y1)" value: log_signal style: spline color: #crimson thickness: 2.2 marker: false;
				data "Temperature (Y2)" value: secondary_temp use_second_y_axis: true style: line
					color: #royalblue thickness: 2.0 marker: false;
			}

			chart "XY Phase Portrait (Lissajous)" kind: xy
				position: {0.5, 0.5} size: {0.5, 0.5}
				x_label: "X(t)" y_label: "Y(t)" x_range: {-12, 12} y_range: {-12, 12} {
				data "Orbit" value: {lissajous_x, lissajous_y} color: #darkorange thickness: 2.2
					marker_shape: marker_circle;
			}
		}

		display "Java2D — AWTChartPainter Comparison" renderer: 2d {
			chart "Spline & Zero-Crossing Area (Java2D)" kind: series
				position: {0, 0} size: {#display_width, 0.5}
				x_label: "Cycle" y_label: "Amplitude" x_range: 120
				series_label_position: onchart anchor: #top_right {
				data "Damped Wave (Area)" value: damped_wave style: area color: #cornflowerblue marker: false;
				data "Prey (Spline)" value: prey * 2.0 style: spline color: #mediumseagreen thickness: 2.4 marker: false;
				data "Predator (Step)" value: predator * 2.5 style: step color: #coral thickness: 1.8 marker: false;
			}

			chart "Multi-Decade Log Scale + Dual Y-Axis (Java2D)" kind: series
				position: {0, 0.5} size: {#display_width, 0.5}
				x_label: "Cycle" y_label: "Log Power" y2_label: "Temp (°C)"
				y_log_scale: true y2_range: {10, 35} x_range: 120 {
				data "Signal (Log Y1)" value: log_signal style: spline color: #crimson thickness: 2.2 marker: false;
				data "Temperature (Y2)" value: secondary_temp use_second_y_axis: true style: line
					color: #royalblue thickness: 2.0 marker: false;
			}
		}
	}
}
