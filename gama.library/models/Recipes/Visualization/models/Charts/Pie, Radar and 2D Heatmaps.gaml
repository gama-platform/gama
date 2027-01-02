/**
* Name: Pie, Radar and 2D Heatmaps
* Author: Alexis Drogoul
* Description: Showcases GAMA's polar and matrix charts in the native vector renderer:
*   1. `kind: pie` in `ring` (donut) and `exploded` styles with collision-relaxed and auto-elided external callouts.
*   2. `kind: radar` (spider-web) multi-series chart with translucent fills and floating `onchart` legend.
*   3. 2D `kind: heatmap` with full 11-stop `brewer_colors("Spectral", 11)` LUT interpolation, continuous gradient
*      colorbar, and live mouse hover `(col, row) = value` readout.
* Tags: chart, pie, ring, exploded, radar, heatmap, colorbar, brewer_colors, opengl4, visualization
*/
model PieRadarAndHeatmaps

global {
	float v_forest <- 38.0;
	float v_agri   <- 27.0;
	float v_urban  <- 19.0;
	float v_water  <- 11.0;
	float v_other  <- 5.0;

	list<string> metrics <- ["Speed", "Accuracy", "Stability", "Memory", "Energy", "Coverage"];
	list<float> model_a <- [78.0, 86.0, 72.0, 64.0, 80.0, 74.0];
	list<float> model_b <- [64.0, 74.0, 89.0, 85.0, 68.0, 88.0];

	int grid_n <- 20;
	matrix<float> heat_mat <- matrix_with({grid_n, grid_n}, 0.0);

	init {
		do update_heatmap();
	}

	reflex step_all {
		v_forest <- 34.0 + 10.0 * sin(cycle * 4.0);
		v_agri   <- 26.0 + 8.0 * cos(cycle * 5.0);
		v_urban  <- 20.0 + 6.0 * sin(cycle * 6.5 + 40.0);
		v_water  <- 12.0 + 4.0 * cos(cycle * 3.5);
		v_other  <- 6.0  + 2.5 * sin(cycle * 7.0);

		model_a <- range(0, 5) collect (72.0 + 18.0 * sin(cycle * 4.0 + each * 55.0));
		model_b <- range(0, 5) collect (74.0 + 16.0 * cos(cycle * 3.5 + each * 70.0));
		do update_heatmap();
	}

	action update_heatmap() {
		float cx1 <- grid_n * (0.35 + 0.18 * cos(cycle * 4.0));
		float cy1 <- grid_n * (0.38 + 0.18 * sin(cycle * 4.0));
		float cx2 <- grid_n * (0.68 + 0.16 * sin(cycle * 3.0));
		float cy2 <- grid_n * (0.64 + 0.16 * cos(cycle * 3.0));
		loop i from: 0 to: grid_n - 1 {
			loop j from: 0 to: grid_n - 1 {
				float d1 <- ((i - cx1) ^ 2 + (j - cy1) ^ 2) / 22.0;
				float d2 <- ((i - cx2) ^ 2 + (j - cy2) ^ 2) / 26.0;
				heat_mat[i, j] <- 10.0 * exp(-d1) + 7.5 * exp(-d2);
			}
		}
	}
}

experiment "Pie, Radar & 2D Heatmap" mode: gui {
	output {
		layout #split consoles: false parameters: false;
		display "Polar & Matrix Charts" renderer: 3d {
			chart "Land Use — Ring (Donut) Pie" kind: pie style: ring
				position: {0, 0} size: {0.5, 0.5}
				label_background_color: rgb(255, 255, 255, 220) {
				data "Forest"      value: v_forest color: #mediumseagreen;
				data "Agriculture" value: v_agri   color: #goldenrod;
				data "Urban"       value: v_urban  color: #coral;
				data "Water"       value: v_water  color: #cornflowerblue;
				data "Other"       value: v_other  color: #mediumpurple;
			}

			chart "Land Use — Exploded Pie" kind: pie style: exploded
				position: {0.5, 0} size: {0.5, 0.5} {
				data "Forest"      value: v_forest color: #forestgreen;
				data "Agriculture" value: v_agri   color: #darkorange;
				data "Urban"       value: v_urban  color: #slategray;
				data "Water"       value: v_water  color: #dodgerblue;
				data "Other"       value: v_other  color: #orchid;
			}

			chart "Multi-Criteria Radar (On-Chart Legend)" kind: radar
				position: {0, 0.5} size: {0.5, 0.5}
				x_serie_labels: metrics y_range: {0, 100}
				series_label_position: onchart anchor: #top_right {
				data "Model A" value: model_a color: #royalblue;
				data "Model B" value: model_b color: #crimson;
			}

			chart "11-Stop Spectral 2D Heatmap" kind: heatmap
				position: {0.5, 0.5} size: {0.5, 0.5}
				x_label: "Column" y_label: "Row" {
				data "Intensity" value: heat_mat color: brewer_colors("Spectral", 11);
			}
		}
	}
}
