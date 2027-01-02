/**
* Name: Fog, Rim and Vignette
* Author: Alexis Drogoul
* Description: Demonstrates atmospheric depth fog (`effects fog: ...;`), Fresnel rim edge highlighting
*   (`effects rim: ...;`), and viewport vignette (`effects vignette: ...;`) on the Building Elevation city scene.
*   Switch between clear morning mist, golden haze, and deep dusk atmosphere while adjusting density and rim
*   strength in real time.
* Tags: 3d, effects, fog, rim, vignette, atmosphere, visualization, overlay
*/
model FogRimAndVignette

import "../Elevation/Building Elevation.gaml"

global {
	bool use_fog <- true;
	float fog_density <- 0.65;
	rgb fog_color <- rgb(216, 228, 240);
	rgb bg_color <- rgb(216, 228, 240);
	bool use_rim <- true;
	float rim_intensity <- 0.55;
	rgb rim_color <- rgb(255, 244, 220);
	bool use_vignette <- true;
	float vignette_strength <- 0.35;

	action mood_morning() {
		bg_color <- rgb(216, 228, 240);
		fog_color <- bg_color;
		fog_density <- 0.55;
		rim_color <- #white;
		rim_intensity <- 0.45;
	}

	action mood_golden() {
		bg_color <- rgb(242, 212, 176);
		fog_color <- bg_color;
		fog_density <- 0.70;
		rim_color <- rgb(255, 215, 130);
		rim_intensity <- 0.75;
	}

	action mood_dusk() {
		bg_color <- rgb(34, 46, 72);
		fog_color <- bg_color;
		fog_density <- 0.80;
		rim_color <- rgb(120, 200, 255);
		rim_intensity <- 0.85;
	}
}

experiment "Fog, Rim & Vignette" mode: gui autorun: true {
	float minimum_cycle_duration <- 0.03;

	output synchronized: false {
		layout #split parameters: false consoles: false;

		display "Atmospheric Depth & Rim" renderer:3d background: bg_color axes: false {
			camera #default location: {1240.0, 20.0, 420.0} target: {430.0, 495.0, 35.0};
			light #ambient intensity: rgb(160, 178, 205) ground: rgb(110, 96, 86);
			light #default kind: #direction intensity: rgb(255, 244, 225) direction: {0.6, 0.3, -0.8} shadow: true;

			effects dynamic: true
				fog: (fog_color::(use_fog ? fog_density : 0.0))
				rim: (rim_color::(use_rim ? rim_intensity : 0.0))
				vignette: (use_vignette ? vignette_strength : 0.0)
				shadows: true
				ao: 0.55
				tonemap: true;

			graphics "ground" refresh: false {
				draw world.shape at: {world.shape.width / 2, world.shape.height / 2, -0.5} color: rgb(198, 204, 212);
			}
			species building aspect: base refresh: false;
			species road aspect: base refresh: false;
			species people refresh: true;

			overlay position: {16, 16} size: {260, 305}
				background: rgb(248, 250, 253, 220) border: rgb(180, 192, 208, 230) rounded: true {
				draw "Fog, Rim & Vignette" at: {14, 12} anchor: #top_left
					font: font("Helvetica", 14, #bold) color: rgb(25, 35, 50);
				ui_button "Mist" at: {14, 38} size: {74, 24} accent: #steelblue action: mood_morning;
				ui_button "Golden" at: {93, 38} size: {74, 24} accent: #orange action: mood_golden;
				ui_button "Dusk" at: {172, 38} size: {74, 24} accent: #navy action: mood_dusk;

				ui_switch "Atmospheric Fog" var: use_fog at: {14, 72} size: {232, 24} accent: #steelblue;
				ui_slider "Fog density" var: fog_density min: 0.0 max: 4.0 step: 0.05 continuous: true
					active: use_fog at: {14, 100} size: {232, 38} accent: #steelblue;

				ui_switch "Fresnel Rim Highlight" var: use_rim at: {14, 146} size: {232, 24} accent: #goldenrod;
				ui_slider "Rim intensity" var: rim_intensity min: 0.0 max: 4.0 step: 0.05 continuous: true
					active: use_rim at: {14, 174} size: {232, 38} accent: #goldenrod;

				ui_switch "Viewport Vignette" var: use_vignette at: {14, 220} size: {232, 24} accent: #dimgray;
				ui_slider "Vignette strength" var: vignette_strength min: 0.0 max: 2.0 step: 0.05 continuous: true
					active: use_vignette at: {14, 248} size: {232, 38} accent: #dimgray;
			}
		}
	}
}
