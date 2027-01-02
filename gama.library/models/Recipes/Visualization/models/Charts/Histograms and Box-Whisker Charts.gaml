/**
* Name: Histograms and Box-Whisker Charts
* Author: Alexis Drogoul
* Description: Showcases category and statistical charts in GAMA's native vector renderer:
*   1. Micro-rounded `flat: true` grouped histogram with `series_label_position: xaxis`.
*   2. Luminance-gradient `flat: false` histogram with `series_label_position: onchart`.
*   3. Horizontal (`reverse_axes: true`) stacked bar chart (`style: stack`) mixing positive and negative values.
*   4. Live `kind: box_whisker` statistical summary chart showing mean dot, median bar, IQR box, and min/max whiskers.
* Tags: chart, histogram, box_whisker, stack, flat, reverse_axes, statistics, opengl4, visualization
*/
model HistogramsAndBoxWhiskerCharts

global {
	list<string> regions <- ["North", "East", "South", "West"];
	list<float> young <- [45.0, 62.0, 38.0, 54.0];
	list<float> adult <- [82.0, 71.0, 90.0, 68.0];
	list<float> senior <- [31.0, 44.0, 29.0, 49.0];

	list<float> gain <- [18.0, 26.0, 14.0, 22.0];
	list<float> loss <- [-12.0, -8.0, -19.0, -11.0];

	// Box-whisker tuples: [mean, median, q25, q75, min, max]
	list<list<float>> bw_a <- [];
	list<list<float>> bw_b <- [];

	init {
		do recompute();
	}

	reflex evolve {
		do recompute();
	}

	action recompute() {
		young  <- range(0, 3) collect (45.0 + 18.0 * sin(cycle * 5.0 + each * 50.0));
		adult  <- range(0, 3) collect (76.0 + 16.0 * cos(cycle * 4.0 + each * 65.0));
		senior <- range(0, 3) collect (36.0 + 14.0 * sin(cycle * 6.0 + each * 80.0));

		gain <- range(0, 3) collect (15.0 + 12.0 * abs(sin(cycle * 4.5 + each * 40.0)));
		loss <- range(0, 3) collect -(8.0 + 11.0 * abs(cos(cycle * 4.5 + each * 55.0)));

		bw_a <- range(0, 3) collect make_bw(50.0 + 12.0 * sin(cycle * 4.0 + each * 45.0), 14.0 + each * 2.0);
		bw_b <- range(0, 3) collect make_bw(42.0 + 14.0 * cos(cycle * 3.5 + each * 60.0), 11.0 + (3 - each) * 2.5);
	}

	list<float> make_bw(float center, float spread) {
		float med <- center + spread * 0.08 * sin(cycle * 7.0);
		float q25 <- center - spread * 0.45;
		float q75 <- center + spread * 0.48;
		float lo  <- center - spread * 1.15;
		float hi  <- center + spread * 1.20;
		return [center, med, q25, q75, lo, hi];
	}
}

experiment "Histograms & Box-Whisker" mode: gui {
	output {
		layout #split consoles: false parameters: false;
		display "Category & Statistical Charts" renderer: 3d {
			chart "Flat Micro-Rounded Grouped Histogram" kind: histogram flat: true
				position: {0, 0} size: {0.5, 0.5}
				x_label: "Region" y_label: "Population"
				x_serie_labels: regions series_label_position: xaxis {
				data "Young"  value: young  color: #cornflowerblue;
				data "Adult"  value: adult  color: #mediumseagreen;
				data "Senior" value: senior color: #coral;
			}

			chart "Shaded Gradient Histogram (flat: false)" kind: histogram flat: false
				position: {0.5, 0} size: {0.5, 0.5}
				x_label: "Region" y_label: "Population"
				x_serie_labels: regions series_label_position: onchart {
				data "Young"  value: young  color: #steelblue;
				data "Adult"  value: adult  color: #teal;
				data "Senior" value: senior color: #goldenrod;
			}

			chart "Horizontal Stacked Balance (Positive & Negative)" kind: histogram
				style: stack reverse_axes: true
				position: {0, 0.5} size: {0.5, 0.5}
				x_label: "Region" y_label: "Net Flow"
				x_serie_labels: regions {
				data "Inflow"  value: gain color: #mediumseagreen;
				data "Outflow" value: loss color: #crimson;
			}

			chart "Statistical Box & Whisker Distribution" kind: box_whisker
				position: {0.5, 0.5} size: {0.5, 0.5}
				x_label: "Scenario" y_label: "Score"
				x_serie_labels: regions y_range: {10, 95} {
				data "Baseline"  value: bw_a color: #royalblue;
				data "Optimized" value: bw_b color: #darkorange;
			}
		}
	}
}
