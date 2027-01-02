/**
* Name: Scatter, Markers and Error Bars
* Author: Alexis Drogoul
* Description: Demonstrates `kind: scatter` and `kind: xy` marker capabilities in GAMA's native chart renderer:
*   1. All built-in GAMA marker shapes (`marker_circle`, `marker_square`, `marker_diamond`, triangles, rectangles,
*      ellipses) in both filled and hollow (`fill: false`) styles.
*   2. Variable-radius bubble scatter (`value: {x, y, size}`).
*   3. Simultaneous X and Y error bars (`x_err_values:` and `y_err_values:`) on an evolving measurement curve.
*   4. Horizontal (`reverse_axes: true`) scatter & bar chart layout.
* Tags: chart, scatter, xy, marker, error_bar, reverse_axes, bubble, opengl4, visualization
*/
model ScatterMarkersAndErrorBars

global {
	list<float> sample_x <- [1.0, 2.0, 3.0, 4.0, 5.0, 6.0, 7.0, 8.0];
	list<float> sample_y <- [2.0, 3.4, 5.1, 6.8, 7.5, 8.1, 8.4, 8.9];
	list<float> err_x <- [0.25, 0.30, 0.22, 0.35, 0.28, 0.32, 0.25, 0.30];
	list<float> err_y <- [0.55, 0.65, 0.80, 0.70, 0.90, 0.60, 0.75, 0.50];

	list<list<float>> bubble_pts <- [];

	init {
		do refresh_data();
	}

	reflex update_data {
		do refresh_data();
	}

	action refresh_data() {
		sample_y <- sample_x collect (1.2 * each + 1.4 * sin(each * 35.0 + cycle * 8.0));
		err_y <- sample_x collect (0.45 + 0.35 * abs(cos(each * 40.0 + cycle * 5.0)));
		bubble_pts <- range(0, 14) collect [
			10.0 + 8.0 * cos(each * 24.0 + cycle * 3.0),
			10.0 + 7.5 * sin(each * 31.0 + cycle * 2.5),
			0.6 + 1.6 * abs(sin(each * 19.0 + cycle * 4.0))
		];
	}
}

experiment "Scatter, Markers & Error Bars" mode: gui {
	output {
		layout #split consoles: false parameters: false;
		display "Markers, Bubbles & Error Bars" renderer: 3d {
			chart "Built-In Marker Shapes (Filled & Hollow)" kind: scatter
				position: {0, 0} size: {0.5, 0.5}
				x_label: "Index" y_label: "Series Row" x_range: {0, 11} y_range: {0, 11} {
				data "Circle"         value: {1, 9.5} line_visible: false marker_shape: marker_circle         color: #royalblue;
				data "Square"         value: {2, 8.5} line_visible: false marker_shape: marker_square         color: #coral;
				data "Diamond"        value: {3, 7.5} line_visible: false marker_shape: marker_diamond        color: #mediumseagreen;
				data "Up Triangle"    value: {4, 6.5} line_visible: false marker_shape: marker_up_triangle    color: #goldenrod;
				data "Down Triangle"  value: {5, 5.5} line_visible: false marker_shape: marker_down_triangle  color: #mediumpurple;
				data "Hor Rect"       value: {6, 4.5} line_visible: false marker_shape: marker_hor_rectangle  color: #teal;
				data "Vert Rect"      value: {7, 3.5} line_visible: false marker_shape: marker_vert_rectangle color: #crimson;
				data "Hor Ellipse"    value: {8, 2.5} line_visible: false marker_shape: marker_hor_ellipse    color: #darkorange;
				data "Hollow Circle"  value: {9, 1.5} line_visible: false marker_shape: marker_circle fill: false color: #steelblue;
				data "Hollow Diamond" value: {10, 0.8} line_visible: false marker_shape: marker_diamond fill: false color: #tomato;
			}

			chart "Variable-Size Bubble Scatter" kind: scatter
				position: {0.5, 0} size: {0.5, 0.5}
				x_label: "X" y_label: "Y" x_range: {0, 20} y_range: {0, 20} {
				data "Bubbles" value: bubble_pts line_visible: false marker_shape: marker_circle
					color: #dodgerblue;
			}

			chart "Experimental Curve with X & Y Error Bars" kind: xy
				position: {0, 0.5} size: {0.5, 0.5}
				x_label: "Dose" y_label: "Response" x_range: {0, 9.5} y_range: {-1, 13} {
				data "Measured ± σ"
					value: range(0, length(sample_x) - 1) collect {sample_x[each], sample_y[each]}
					x_err_values: err_x y_err_values: err_y
					color: #crimson thickness: 2.0 marker_shape: marker_circle;
			}

			chart "Horizontal Scatter (reverse_axes: true)" kind: scatter reverse_axes: true
				position: {0.5, 0.5} size: {0.5, 0.5}
				x_label: "Time" y_label: "Value" x_range: {0, 9} y_range: {-2, 12} {
				data "Trend" value: range(0, length(sample_x) - 1) collect {sample_x[each], sample_y[each]}
					style: spline color: #teal thickness: 2.2 marker_shape: marker_diamond;
			}
		}
	}
}
