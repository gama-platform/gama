/**
* Name: Outlines and Toon Shading
* Author: Alexis Drogoul
* Description: Demonstrates adaptive screen-space architectural outlines (`effects outlines: ...;`) combined with
*   cel/toon shading (`effects toon: ...;`) on the Building Elevation city scene. Outlines adapt automatically
*   to camera distance and object size so large buildings get crisp edges while small moving agents remain
*   readable. Use the overlay controls to switch outline colors, tune toon band count, or rotate the scene.
* Tags: 3d, effects, outlines, toon, cel_shading, architectural, illustration, visualization, overlay
*/
model OutlinesAndToonShading

import "../Elevation/Building Elevation.gaml"

global {
	bool use_outlines <- true;
	rgb outline_color <- rgb(28, 32, 40);
	bool use_toon <- true;
	int toon_bands <- 4;
	bool use_specular <- true;
	bool use_shadows <- true;
	bool auto_rotate <- false;

	action set_ink_charcoal() { outline_color <- rgb(28, 32, 40); }
	action set_ink_navy() { outline_color <- rgb(20, 55, 115); }
	action set_ink_sepia() { outline_color <- rgb(95, 52, 24); }
	action set_ink_white() { outline_color <- #white; }
}

experiment "Outlines & Toon Shading" mode: gui autorun: true {
	float minimum_cycle_duration <- 0.03;

	output synchronized: false {
		layout #split parameters: false consoles: false;

		display "Architectural Illustration" renderer: 3d background: rgb(246, 244, 236) axes: false {
			camera #default location: {1180.0, 60.0, 640.0} target: {430.0, 495.0, 25.0};
			rotation angle: (auto_rotate ? 0.5 : 0.0) axis: {0, 0, 1} dynamic: true;
			light #ambient intensity: rgb(190, 205, 220) ground: rgb(145, 136, 122);
			light #default kind: #direction intensity: rgb(255, 250, 238) direction: {0.5, 0.5, -1.0} shadow: true;

			effects dynamic: true
				outlines: (use_outlines ? outline_color : rgb(0, 0, 0, 0))
				toon: (use_toon ? toon_bands : 0)
				specular: use_specular
				shadows: use_shadows;

			graphics "ground" refresh: false {
				draw world.shape at: {world.shape.width / 2, world.shape.height / 2, -0.5} color: rgb(232, 229, 220);
			}
			species building aspect: base refresh: false;
			species road aspect: base refresh: false;
			species people refresh: true;

			overlay position: {16, 16} size: {260, 295}
				background: rgb(250, 249, 245, 225) border: rgb(180, 175, 165, 230) rounded: true {
				draw "Outlines & Toon Shading" at: {14, 12} anchor: #top_left
					font: font("Helvetica", 14, #bold) color: rgb(25, 35, 50);
				ui_switch "Adaptive Outlines" var: use_outlines at: {14, 42} size: {232, 26} accent: #teal;
				ui_button "Charcoal" at: {14, 74} size: {112, 24} accent: #dimgray action: set_ink_charcoal;
				ui_button "Navy" at: {134, 74} size: {112, 24} accent: #steelblue action: set_ink_navy;
				ui_button "Sepia" at: {14, 102} size: {112, 24} accent: #sienna action: set_ink_sepia;
				ui_button "Chalk White" at: {134, 102} size: {112, 24} accent: #gray action: set_ink_white;

				ui_switch "Toon Shading" var: use_toon at: {14, 136} size: {232, 26} accent: #purple;
				ui_slider "Shading bands" var: toon_bands min: 2 max: 12 step: 1 continuous: true
					active: use_toon at: {14, 166} size: {232, 40} accent: #purple;
				ui_switch "Shadows" var: use_shadows at: {14, 210} size: {232, 24} accent: #teal;
				ui_switch "Specular Step" var: use_specular at: {14, 238} size: {232, 24} accent: #goldenrod;
				ui_switch "Auto-rotate" var: auto_rotate at: {14, 264} size: {232, 24} accent: #seagreen;
			}
		}
	}
}
