/**
* Name: Dark Theme and Multi-Backend Charts
* Author: Alexis Drogoul
* Description: Showcases GAMA's native vector charts in a dark-theme dashboard combining 2D and interactive 3D
*   charts alongside a live 3D simulation scene, plus a Java2D mirror display:
*   - Automatic dark-mode contrast harmonization (hairline grids, translucent floating `onchart` cards, light text).
*   - Mixed 3D simulation + 2D vector chart + interactive 3D surface in a single OpenGL4 display.
*   - Toggle `gama.pref_chart_native_renderer` live in the player toolbar to compare native vector vs. JFreeChart.
* Tags: chart, dark_theme, dashboard, 3d, 2d, opengl4, java2d, onchart, heatmap, series, visualization
*/
model DarkThemeAndMultiBackendCharts

global {
	geometry shape <- square(100);
	int grid_dim <- 24;
	matrix<float> field_mat <- matrix_with({grid_dim, grid_dim}, 0.0);
	float mean_speed <- 1.0;
	float max_energy <- 10.0;

	init {
		create walker number: 40 {
			location <- {rnd(100.0), rnd(100.0)};
			col <- one_of([#deepskyblue, #mediumseagreen, #coral, #gold]);
		}
		do update_field();
	}

	reflex step_metrics {
		mean_speed <- mean(walker collect each.speed_val);
		max_energy <- max(walker collect each.energy);
		do update_field();
	}

	action update_field() {
		float cell <- 100.0 / grid_dim;
		loop i from: 0 to: grid_dim - 1 {
			loop j from: 0 to: grid_dim - 1 {
				field_mat[i, j] <- field_mat[i, j] * 0.90;
			}
		}
		ask walker {
			int gx <- min(grid_dim - 1, max(0, int(location.x / cell)));
			int gy <- min(grid_dim - 1, max(0, int(location.y / cell)));
			field_mat[gx, gy] <- field_mat[gx, gy] + energy * 0.25;
		}
	}
}

species walker {
	float heading_deg <- rnd(360.0);
	float speed_val <- rnd(0.8, 2.2);
	float energy <- rnd(4.0, 12.0);
	rgb col <- #deepskyblue;

	reflex wander {
		heading_deg <- heading_deg + rnd(-22.0, 22.0);
		location <- {
			(location.x + cos(heading_deg) * speed_val + 100.0) mod 100.0,
			(location.y + sin(heading_deg) * speed_val + 100.0) mod 100.0
		};
		energy <- max(1.0, min(15.0, energy + rnd(-0.4, 0.45)));
	}

	aspect three_d {
		draw cylinder(1.6, energy * 0.8) color: col;
	}
}

experiment "Dark Dashboard & Multi-Backend" mode: gui {
	output {
		layout #split consoles: false parameters: false;
		display "Dark OpenGL4 Dashboard" renderer: 3d background: rgb(15, 23, 42) axes: false {
			species walker aspect: three_d position: {0, 0} size: {0.5, 0.5};

			chart "Live Walker Telemetry" kind: series
				position: {0.5, 0} size: {0.5, 0.5}
				background: rgb(22, 32, 52) color: rgb(226, 232, 240)
				axes: rgb(100, 116, 139) tick_line_color: rgb(71, 85, 105)
				x_label: "Cycle" y_label: "Value" x_range: 100
				series_label_position: onchart anchor: #top_right {
				data "Max Energy"   value: max_energy        style: area   color: #coral marker: false;
				data "Mean Speed×5" value: mean_speed * 5.0  style: spline color: #deepskyblue thickness: 2.3 marker: false;
			}

			chart "3D Activity Surface (Drag to Orbit)" kind: heatmap style: 3d
				position: {0, 0.5} size: {0.6, 0.5}
				background: rgb(22, 32, 52) color: rgb(226, 232, 240)
				axes: rgb(100, 116, 139)
				x_label: "X" y_label: "Y" {
				data "Density" value: field_mat color: brewer_colors("YlOrRd", 9);
			}

			chart "Energy Distribution" kind: histogram flat: true
				position: {0.6, 0.5} size: {0.4, 0.5}
				background: rgb(22, 32, 52) color: rgb(226, 232, 240)
				axes: rgb(100, 116, 139) tick_line_color: rgb(71, 85, 105)
				x_label: "Band" y_label: "Agents"
				series_label_position: xaxis {
				data "Low"  value: walker count (each.energy < 5.0)  color: #deepskyblue;
				data "Mid"  value: walker count (each.energy >= 5.0 and each.energy < 10.0) color: #mediumseagreen;
				data "High" value: walker count (each.energy >= 10.0) color: #coral;
			}
		}

		display "Dark Java2D Mirror (AWTChartPainter)" renderer: 2d background: rgb(15, 23, 42) {
			chart "Live Walker Telemetry (Java2D)" kind: series
				position: {0, 0} size: {#display_width, 0.5}
				background: rgb(22, 32, 52) color: rgb(226, 232, 240)
				axes: rgb(100, 116, 139) tick_line_color: rgb(71, 85, 105)
				x_label: "Cycle" y_label: "Value" x_range: 100
				series_label_position: onchart anchor: #top_right {
				data "Max Energy"   value: max_energy        style: area   color: #coral marker: false;
				data "Mean Speed×5" value: mean_speed * 5.0  style: spline color: #deepskyblue thickness: 2.3 marker: false;
			}

			chart "Activity Heatmap (Java2D)" kind: heatmap
				position: {0, 0.5} size: {#display_width, 0.5}
				background: rgb(22, 32, 52) color: rgb(226, 232, 240)
				axes: rgb(100, 116, 139)
				x_label: "X" y_label: "Y" {
				data "Density" value: field_mat color: brewer_colors("YlOrRd", 9);
			}
		}
	}
}
