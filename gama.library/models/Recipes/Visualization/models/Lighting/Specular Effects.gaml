/**
* Name: Specular Effects
* Author: Julien Mazars, Alexis Drogoul
* Description: Demonstrates Blinn-Phong specular highlights on 3D surfaces under a movable studio point light.
*   Use the on-display HUD to toggle the lamp on or off, adjust specular reflection intensity in real time
*   (`effects specular: 0.0..4.0`), control lamp brightness, or orbit the lamp smoothly around the wooden board
*   to watch specular highlights glide across spheres, cubes, and cones.
* Tags: 3d, light, specular, effects, reflection, visualization, display, overlay, ui_switch, ui_slider
*/
model specular_light

global {
	bool lamp_on <- true;
	bool use_specular <- true;
	float specular_intensity <- 1.8;
	float lamp_brightness <- 1.0;
	bool orbit_lamp <- true;
	float lamp_angle <- 225.0;

	init {
		create sphere_species {
			location <- {50, 50, 15};
			color <- rgb(142, 152, 166);
			size <- 11.0;
		}
		create cube_species {
			location <- {72, 24, 7};
			color <- rgb(232, 132, 42);
			size <- 14.0;
		}
		create sphere_species {
			location <- {28, 56, 12};
			color <- rgb(212, 54, 54);
			size <- 9.0;
		}
		create sphere_species {
			location <- {54, 74, 9};
			color <- rgb(46, 124, 212);
			size <- 8.0;
		}
		create cylinder_species {
			location <- {78, 66, 8};
			color <- rgb(64, 152, 92);
			size <- 8.0;
		}
		create board {
			location <- myself.location;
		}
	}

	reflex move_lamp when: orbit_lamp {
		lamp_angle <- (lamp_angle + 1.2) mod 360.0;
	}

	point current_lamp_pos() {
		return {50.0 + 42.0 * cos(lamp_angle), 50.0 + 42.0 * sin(lamp_angle), 48.0};
	}

	rgb current_lamp_color() {
		int v <- int(round(255.0 * max(0.0, min(1.0, lamp_brightness))));
		return rgb(v, int(v * 0.97), int(v * 0.92));
	}
}

species sphere_species {
	rgb color;
	float size;

	aspect base {
		draw sphere(size) color: color;
	}
}

species cube_species {
	rgb color;
	float size;

	aspect base {
		draw cube(size) color: color;
	}
}

species cylinder_species {
	rgb color;
	float size;

	aspect base {
		draw cone3D(size, size * 2) rotated_by (90, {1, 0, 0}) color: color;
	}
}

species board {
	aspect base {
		draw rectangle(100, 100) texture: "../../includes/wood.jpg";
		draw rectangle(100, 10) at: {50, 5} depth: 10 texture: "../../includes/wood.jpg";
		draw rectangle(100, 10) at: {50, 95} depth: 10 texture: "../../includes/wood.jpg";
		draw rectangle(10, 100) at: {5, 50} depth: 10 texture: "../../includes/wood.jpg";
		draw rectangle(10, 100) at: {95, 50} depth: 10 texture: "../../includes/wood.jpg";
	}
}

experiment "Specular Effects" mode: gui autorun: true {
	float minimum_cycle_duration <- 0.03;

	output synchronized: false {
		layout #none parameters: false consoles: false toolbars: false tabs: false tray: false;

		display "Specular Studio" renderer: 3d background: rgb(14, 18, 26) axes: false {
			camera #default location: {-42.0, 114.0, 72.0} target: {54.0, 48.0, 8.0} lens: 42.0;

			light #ambient intensity: rgb(42, 48, 60) ground: rgb(26, 22, 18);
			light #default active: lamp_on kind: #point location: current_lamp_pos()
				intensity: current_lamp_color() shadow: true show: true dynamic: true;

			effects dynamic: true
				shadows: true
				ao: 0.55
				specular: (use_specular ? specular_intensity : 0.0)
				tonemap: true
				vignette: 0.30;

			species board aspect: base refresh: false;
			species sphere_species aspect: base refresh: false;
			species cube_species aspect: base refresh: false;
			species cylinder_species aspect: base refresh: false;

			overlay "Specular Controls" position: {16, 16} size: {264, 248}
				background: rgb(20, 26, 38, 226) border: rgb(88, 108, 138, 225) rounded: true {
				draw "Specular Lighting Studio" at: {14, 12} anchor: #top_left
					font: font("Helvetica", 13, #bold) color: rgb(236, 242, 250);

				ui_switch "Point Lamp On" var: lamp_on at: {14, 38} size: {236, 26}
					background: rgb(32, 42, 60, 210) color: rgb(236, 242, 250) accent: #goldenrod;

				ui_switch "Specular Highlights" var: use_specular at: {14, 70} size: {236, 26}
					background: rgb(32, 42, 60, 210) color: rgb(236, 242, 250) accent: #teal;

				ui_slider "Specular intensity" var: specular_intensity min: 0.0 max: 4.0 step: 0.1 continuous: true
					active: use_specular at: {14, 102} size: {236, 40}
					background: rgb(32, 42, 60, 210) color: rgb(236, 242, 250) accent: #teal;

				ui_slider "Lamp brightness" var: lamp_brightness min: 0.1 max: 1.0 step: 0.05 continuous: true
					active: lamp_on at: {14, 148} size: {236, 40}
					background: rgb(32, 42, 60, 210) color: rgb(236, 242, 250) accent: #goldenrod;

				ui_switch "Orbit Lamp" var: orbit_lamp at: {14, 196} size: {236, 26}
					background: rgb(32, 42, 60, 210) color: rgb(236, 242, 250) accent: #steelblue;
			}
		}
	}
}
