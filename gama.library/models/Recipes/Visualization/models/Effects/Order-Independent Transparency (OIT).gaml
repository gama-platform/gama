/**
* Name: Order-Independent Transparency (OIT)
* Author: Alexis Drogoul
* Description: Demonstrates Weighted Blended Order-Independent Transparency (`effects oit: true;`) on a dense
*   multi-layered 3D glass sculpture where 4 to 8 colored translucent surfaces overlap along every sightline.
*   Toggle WBOIT off while the scene rotates to see classic alpha-sorting popping and wrong-order occlusion;
*   turn WBOIT back on for smooth, artifact-free blending from every angle. Switch between Intersecting Glass
*   panels and Nested Shells, and tune opacity in real time from the on-display HUD.
* Tags: 3d, effects, oit, wboit, transparency, alpha, glass, visualization, overlay, ui_switch, ui_slider, ui_button
*/
model OrderIndependentTransparency

global {
	geometry shape <- square(120);

	bool use_oit <- true;
	float glass_alpha <- 0.42;
	bool auto_rotate <- true;
	string scene_mode <- "Intersecting Glass";

	list<rgb> glass_palette const: true <- [
		rgb(24, 168, 232),   // Cyan glass
		rgb(238, 88, 68),    // Coral red glass
		rgb(48, 198, 134),   // Emerald glass
		rgb(246, 184, 42),   // Amber glass
		rgb(168, 92, 236)    // Amethyst glass
	];

	init {
		do build_intersecting_scene();
	}

	action clear_glass() {
		ask glass_panel { do die(); }
		ask glass_orb { do die(); }
	}

	action build_intersecting_scene() {
		do clear_glass();
		scene_mode <- "Intersecting Glass";

		// 10 radial vertical glass fins intersecting at the center around an opaque sculptural core
		loop i from: 0 to: 9 {
			float ang <- i * 36.0;
			create glass_panel (
				location: {60.0 + 18.0 * cos(ang), 60.0 + 18.0 * sin(ang), 26.0},
				panel_w: 38.0,
				panel_h: 36.0,
				panel_thick: 1.2,
				yaw: ang + 18.0,
				base_color: glass_palette[i mod length(glass_palette)]
			);
		}

		// 18 clustered translucent orbs weaving through and between the glass fins
		loop i from: 0 to: 17 {
			float ang <- i * 20.0;
			float r <- (i mod 2 = 0) ? 16.0 : 30.0;
			float z <- 12.0 + (i mod 4) * 9.5;
			create glass_orb (
				location: {60.0 + r * cos(ang), 60.0 + r * sin(ang), z},
				radius: (i mod 3 = 0) ? 11.5 : 8.5,
				base_color: glass_palette[(i + 2) mod length(glass_palette)]
			);
		}
	}

	action build_nested_shells() {
		do clear_glass();
		scene_mode <- "Nested Shells";

		// 5 concentric nested translucent glass spheres (worst case for traditional draw-order blending)
		loop i from: 0 to: 4 {
			create glass_orb (
				location: {60.0, 60.0, 30.0},
				radius: 11.0 + i * 7.2,
				base_color: glass_palette[i mod length(glass_palette)]
			);
		}

		// 6 orbiting outer orbs crossing in front of and behind the nested shells
		loop i from: 0 to: 5 {
			float ang <- i * 60.0;
			create glass_orb (
				location: {60.0 + 36.0 * cos(ang), 60.0 + 36.0 * sin(ang), 22.0 + (i mod 3) * 8.0},
				radius: 9.0,
				base_color: glass_palette[(i + 1) mod length(glass_palette)]
			);
		}
	}
}

species glass_panel {
	float panel_w <- 36.0;
	float panel_h <- 34.0;
	float panel_thick <- 1.2;
	float yaw <- 0.0;
	rgb base_color <- #deepskyblue;

	aspect default {
		draw box(panel_w, panel_thick, panel_h)
			at: location
			rotate: yaw::{0, 0, 1}
			color: (base_color with_alpha glass_alpha)
			cast_shadow: false;
	}
}

species glass_orb {
	float radius <- 10.0;
	rgb base_color <- #coral;

	aspect default {
		draw sphere(radius)
			at: location
			color: (base_color with_alpha glass_alpha)
			cast_shadow: false;
	}
}

experiment "Order-Independent Transparency" mode: gui autorun: true {
	float minimum_cycle_duration <- 0.03;

	output synchronized: false {
		layout #split parameters: false consoles: false toolbars: false tabs: false tray: false;

		display "WBOIT Glass Showcase" renderer: 3d background: rgb(22, 28, 40) axes: false {
			camera #default location: {60.0, 172.0, 76.0} target: {60.0, 60.0, 26.0} lens: 42.0;
			rotation angle: (auto_rotate ? 0.65 : 0.0) axis: {0, 0, 1} dynamic: true;

			light #ambient intensity: rgb(155, 175, 205) ground: rgb(65, 72, 88);
			light #default kind: #direction intensity: rgb(255, 248, 236) direction: {0.45, 0.55, -0.85} shadow: true;

			effects dynamic: true oit: use_oit shadows: true ao: 0.55 specular: true tonemap: true vignette: 0.28;

			// Studio pedestal + opaque sculptural core (anchored firmly inside the translucent layers)
			graphics "studio_core" refresh: false {
				draw circle(54.0) at: {60.0, 60.0, 0.0} depth: 2.0 color: rgb(42, 48, 62) border: rgb(72, 84, 106);
				draw cylinder(4.5, 42.0) at: {60.0, 60.0, 2.0} color: rgb(232, 226, 212);
				draw sphere(7.5) at: {60.0, 60.0, 30.0} color: rgb(245, 204, 92);
				draw box(24.0, 3.0, 3.0) at: {60.0, 60.0, 30.0} rotate: 45::{0, 0, 1} color: rgb(215, 222, 234);
			}

			species glass_panel refresh: true;
			species glass_orb refresh: true;

			overlay "WBOIT Controls" position: {16, 16} size: {274, 244}
				background: rgb(20, 26, 38, 226) border: rgb(82, 114, 152, 220) rounded: true {
				draw ("OIT — " + scene_mode) at: {14, 12} anchor: #top_left
					font: font("Helvetica", 13, #bold) color: rgb(236, 242, 250);

				ui_switch "Enable WBOIT (oit:)" var: use_oit at: {14, 38} size: {246, 26}
					background: rgb(32, 42, 60, 210) color: rgb(236, 242, 250) accent: #teal;

				ui_slider "Glass opacity" var: glass_alpha min: 0.15 max: 0.75 step: 0.03 continuous: true
					at: {14, 70} size: {246, 40}
					background: rgb(32, 42, 60, 210) color: rgb(236, 242, 250) accent: #deepskyblue;

				ui_button "Intersecting" action: build_intersecting_scene
					at: {14, 118} size: {119, 26} background: rgb(32, 42, 60, 210)
					color: rgb(236, 242, 250) border: #teal accent: #teal font: font("Helvetica", 11, #bold);
				ui_button "Nested Shells" action: build_nested_shells
					at: {141, 118} size: {119, 26} background: rgb(32, 42, 60, 210)
					color: rgb(236, 242, 250) border: #coral accent: #coral font: font("Helvetica", 11, #bold);

				ui_switch "Auto-rotate camera" var: auto_rotate at: {14, 152} size: {246, 26}
					background: rgb(32, 42, 60, 210) color: rgb(236, 242, 250) accent: #mediumseagreen;

				draw "Toggle WBOIT off while rotating to observe\norder-dependent popping & color flips."
					at: {14, 188} anchor: #top_left font: font("Helvetica", 11) color: rgb(162, 180, 206);
			}
		}
	}
}
