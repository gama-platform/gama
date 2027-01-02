/**
* Name: 3D Bar Grid and 3D Pie
* Author: Alexis Drogoul
* Description: Demonstrates interactive 3D category and polar charts (`style: 3d`) side by side:
*   1. **3D Bar Grid** (`kind: histogram style: 3d`): lit 3D rectangular prisms across 4 regions × 4 sectors,
*      with one-click Orthographic projection (`Ortho`) in the hover toolbar for accurate height comparison.
*   2. **Rotatable 3D Pie** (`kind: pie style: 3d`): smoothly shaded extruded 3D cylinder slices that tilt and
*      spin directly under left-drag, with per-slice hover percentage readouts.
* Tags: chart, 3d, histogram, bar, pie, interactive, orbit, ortho, opengl4, visualization
*/
model BarGridAndPie3D

global {
	list<string> quarters <- ["Q1", "Q2", "Q3", "Q4"];
	list<float> s_energy    <- [62.0, 74.0, 81.0, 69.0];
	list<float> s_transport <- [48.0, 55.0, 61.0, 58.0];
	list<float> s_industry  <- [71.0, 66.0, 59.0, 75.0];
	list<float> s_housing   <- [39.0, 44.0, 49.0, 52.0];

	reflex update_values {
		s_energy    <- range(0, 3) collect (66.0 + 18.0 * sin(cycle * 4.0 + each * 40.0));
		s_transport <- range(0, 3) collect (54.0 + 14.0 * cos(cycle * 5.0 + each * 55.0));
		s_industry  <- range(0, 3) collect (68.0 + 16.0 * sin(cycle * 3.5 + each * 70.0));
		s_housing   <- range(0, 3) collect (44.0 + 12.0 * cos(cycle * 4.5 + each * 85.0));
	}
}

experiment "Interactive 3D Bar Grid & 3D Pie" mode: gui {
	output {
		layout #split consoles: false parameters: false;
		display "3D Bars & 3D Pie (Drag Each Panel)" renderer: 3d {
			chart "Quarterly Sector Output — 3D Bar Grid" kind: histogram style: 3d
				position: {0, 0} size: {0.55, #display_height}
				x_label: "Quarter" y_label: "Output"
				x_serie_labels: quarters {
				data "Energy"    value: s_energy    color: #goldenrod;
				data "Transport" value: s_transport color: #cornflowerblue;
				data "Industry"  value: s_industry  color: #coral;
				data "Housing"   value: s_housing   color: #mediumseagreen;
			}

			chart "Total Sector Share — Rotatable 3D Pie" kind: pie style: 3d
				position: {0.55, 0} size: {0.45, #display_height} {
				data "Energy"    value: sum(s_energy)    color: #goldenrod;
				data "Transport" value: sum(s_transport) color: #cornflowerblue;
				data "Industry"  value: sum(s_industry)  color: #coral;
				data "Housing"   value: sum(s_housing)   color: #mediumseagreen;
			}
		}
	}
}
