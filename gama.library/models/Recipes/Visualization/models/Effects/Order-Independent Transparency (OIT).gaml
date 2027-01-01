/**
* Name: Order-Independent Transparency (OIT)
* Author: Alexis Drogoul
* Description: Demonstrates Weighted Blended Order-Independent Transparency (`effects oit: true;`) on overlapping
*   translucent 3D volumes (glass shells and colored plumes rising over the city). Toggle OIT on and off while
*   orbiting the camera to see how WBOIT eliminates view-angle alpha-sorting artifacts when many translucent layers
*   overlap.
* Tags: 3d, effects, oit, wboit, transparency, alpha, visualization, overlay
*/
model OrderIndependentTransparency

import "../Elevation/Building Elevation.gaml"

global {
	bool use_oit <- true;
	float shell_alpha <- 0.35;
	bool auto_rotate <- true;

	init {
		// Create clustered overlapping translucent spheres and glass towers across the city.
		list<rgb> palette_cols <- [#deepskyblue, #coral, #mediumseagreen, #gold, #mediumorchid];
		loop b over: 28 among building {
			create translucent_zone (
				location: (b.location + {0, 0, b.height * 0.55}),
				radius: (28.0 + rnd(34.0)),
				base_color: one_of(palette_cols)
			);
		}
	}
}

species translucent_zone {
	float radius <- 35.0;
	rgb base_color <- #deepskyblue;

	aspect default {
		draw sphere(radius) color: (base_color with_alpha shell_alpha) cast_shadow: false;
	}
}

experiment "Order-Independent Transparency" mode: gui autorun: true {
	float minimum_cycle_duration <- 0.03;

	output synchronized: false {
		layout #none parameters: false consoles: false;

		display "WBOIT Translucent Volumes" renderer: 3d background: rgb(236, 241, 248) axes: false {
			camera #default location: {1200.0, 60.0, 640.0} target: {430.0, 495.0, 40.0};
			rotation angle: (auto_rotate ? 0.5 : 0.0) axis: {0, 0, 1} dynamic: true;
			light #ambient intensity: rgb(185, 200, 220) ground: rgb(135, 125, 110);
			light #default kind: #direction intensity: rgb(245, 242, 232) direction: {0.5, 0.5, -1.0} shadow: true;

			effects dynamic: true oit: use_oit shadows: true ao: 0.5 specular: true;

			species building aspect: base refresh: false;
			species road aspect: base refresh: false;
			species translucent_zone refresh: true;

			overlay position: {16, 16} size: {270, 215}
				background: rgb(248, 250, 253, 222) border: rgb(180, 192, 208, 230) rounded: true {
				draw "Order-Indep. Transparency" at: {14, 12} anchor: #top_left
					font: font("Helvetica", 14, #bold) color: rgb(25, 35, 50);
				ui_switch "Enable WBOIT (oit:)" var: use_oit at: {14, 42} size: {242, 26} accent: #teal;
				ui_slider "Volume opacity" var: shell_alpha min: 0.1 max: 0.75 step: 0.05 continuous: true
					at: {14, 74} size: {242, 42} accent: #steelblue;
				ui_switch "Auto-rotate camera" var: auto_rotate at: {14, 124} size: {242, 26} accent: #seagreen;
				draw "Toggle WBOIT off while orbiting to compare\noverlapping translucent spheres."
					at: {14, 160} anchor: #top_left font: font("Helvetica", 11) color: rgb(80, 90, 105);
			}
		}
	}
}
