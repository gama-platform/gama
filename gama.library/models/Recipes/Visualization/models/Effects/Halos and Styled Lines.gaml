/**
* Name: Halos and Styled Lines
* Author: Alexis Drogoul
* Description: Demonstrates GPU-accelerated per-shape draw effects on OpenGL displays: outer selection/highlight
*   halos (`draw ... halo: color::width_px;`) on 3D shapes, 2D primitives, and text, alongside anti-aliased wide
*   polylines with customizable `width:`, `line_style:` (`#solid`, `#dashed`, `#dotted`), `line_cap:` (`#round`,
*   `#flat`, `#square`), and `line_join:` (`#round`, `#miter`, `#bevel`).
* Tags: 3d, effects, draw, halo, polyline, line_style, line_cap, line_join, visualization, overlay
*/
model HalosAndStyledLines

global {
	geometry shape <- rectangle(120, 80);

	float stroke_width <- 5.0;
	int active_cap <- #round;
	int active_join <- #round;
	float halo_width <- 6.0;
	bool use_halos <- true;
	string cap_name <- "#round";
	string join_name <- "#round";

	geometry zigzag_solid <- polyline([{15, 16, 0.4}, {38, 28, 0.4}, {62, 14, 0.4}, {88, 26, 0.4}, {108, 16, 0.4}]);
	geometry zigzag_dashed <- polyline([{15, 36, 0.4}, {38, 48, 0.4}, {62, 34, 0.4}, {88, 46, 0.4}, {108, 36, 0.4}]);
	geometry zigzag_dotted <- polyline([{15, 56, 0.4}, {38, 68, 0.4}, {62, 54, 0.4}, {88, 66, 0.4}, {108, 56, 0.4}]);

	action cap_round() { active_cap <- #round; cap_name <- "#round"; }
	action cap_flat() { active_cap <- #flat; cap_name <- "#flat"; }
	action cap_square() { active_cap <- #square; cap_name <- "#square"; }

	action join_round() { active_join <- #round; join_name <- "#round"; }
	action join_miter() { active_join <- #miter; join_name <- "#miter"; }
	action join_bevel() { active_join <- #bevel; join_name <- "#bevel"; }
}

experiment "Halos & Styled Lines" mode: gui autorun: true {
	float minimum_cycle_duration <- 0.04;

	output synchronized: false {
		layout #split parameters: false consoles: false;

		display "GPU Polylines & Halos" renderer: 3d background: rgb(28, 34, 46) axes: false {
			camera #default location: {60.0, 125.0, 88.0} target: {60.0, 42.0, 2.0};
			light #ambient intensity: rgb(165, 180, 205) ground: rgb(80, 85, 98);
			light #default kind: #direction intensity: rgb(245, 242, 232) direction: {0.4, 0.5, -1.0} shadow: true;

			effects shadows: true specular: true;

			graphics "showcase" {
				// Ground slab
				draw rectangle(114, 74) at: {60, 40, 0} color: rgb(42, 50, 66) border: rgb(72, 85, 110);

				// Styled wide anti-aliased polylines (solid, dashed, dotted)
				draw zigzag_solid color: #deepskyblue width: stroke_width
					line_style: #solid line_cap: active_cap line_join: active_join;
				draw zigzag_dashed color: #gold width: stroke_width
					line_style: #dashed line_cap: active_cap line_join: active_join;
				draw zigzag_dotted color: #coral width: stroke_width
					line_style: #dotted line_cap: active_cap line_join: active_join;

				// 3D shapes, 2D primitives, and text with outer halos
				if use_halos {
					draw sphere(5.5) at: {28, 70, 5.5} color: #steelblue halo: (#cyan::halo_width);
					draw cube(9.0) at: {60, 70, 4.5} color: #mediumseagreen halo: (#gold::halo_width);
					draw circle(5.5) at: {92, 70, 0.6} color: #mediumorchid halo: (#orange::halo_width);
					draw "Solid / Dashed / Dotted + Halos" at: {60, 7, 1.0} anchor: #center
						color: #white font: font("Helvetica", 18, #bold) halo: (#deepskyblue::(halo_width * 0.7));
				} else {
					draw sphere(5.5) at: {28, 70, 5.5} color: #steelblue;
					draw cube(9.0) at: {60, 70, 4.5} color: #mediumseagreen;
					draw circle(5.5) at: {92, 70, 0.6} color: #mediumorchid;
					draw "Solid / Dashed / Dotted (Halos Off)" at: {60, 7, 1.0} anchor: #center
						color: #white font: font("Helvetica", 18, #bold);
				}
			}

			overlay position: {16, 16} size: {260, 290}
				background: rgb(22, 28, 42, 222) border: rgb(90, 120, 160, 210) rounded: true {
				draw "Halos & Styled Lines" at: {14, 12} anchor: #top_left
					font: font("Helvetica", 14, #bold) color: #white;

				ui_slider "Line width (px)" var: stroke_width min: 1.0 max: 14.0 step: 0.5 continuous: true
					at: {14, 38} size: {232, 38} color: #white accent: #deepskyblue;

				draw ("line_cap: " + cap_name) at: {14, 82} anchor: #top_left font: font("Helvetica", 11, #bold) color: #lightgray;
				ui_button "Round" at: {14, 100} size: {74, 24} color: #white accent: #teal action: cap_round;
				ui_button "Flat" at: {93, 100} size: {74, 24} color: #white accent: #teal action: cap_flat;
				ui_button "Square" at: {172, 100} size: {74, 24} color: #white accent: #teal action: cap_square;

				draw ("line_join: " + join_name) at: {14, 132} anchor: #top_left font: font("Helvetica", 11, #bold) color: #lightgray;
				ui_button "Round" at: {14, 150} size: {74, 24} color: #white accent: #orange action: join_round;
				ui_button "Miter" at: {93, 150} size: {74, 24} color: #white accent: #orange action: join_miter;
				ui_button "Bevel" at: {172, 150} size: {74, 24} color: #white accent: #orange action: join_bevel;

				ui_switch "Enable Halos" var: use_halos at: {14, 188} size: {232, 26} color: #white accent: #gold;
				ui_slider "Halo width (px)" var: halo_width min: 1.0 max: 18.0 step: 0.5 continuous: true
					active: use_halos at: {14, 218} size: {232, 38} color: #white accent: #gold;
			}
		}
	}
}
