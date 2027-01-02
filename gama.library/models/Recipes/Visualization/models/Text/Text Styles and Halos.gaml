/**
* Name: Text Styles and Halos
* Author: Alexis Drogoul
* Description: Demonstrates readable typography on 3D OpenGL displays: font families and styles (`#plain`,
*   `#bold`, `#italic`), alignment anchors (`#left`, `#center`, `#right`), billboard (`perspective: false`) vs.
*   world-space (`perspective: true`) text, and crisp outer text halos (`halo: color::width_px`) that keep labels
*   legible over colorful or textured backgrounds.
* Tags: 3d, text, font, anchor, perspective, halo, label, visualization, overlay
*/
model TextStylesAndHalos

global {
	geometry shape <- rectangle(120, 80);
	bool use_halo <- true;
	float halo_px <- 4.5;
	bool use_perspective <- true;
	float font_sz <- 18.0;
}

experiment "Text Styles & Halos" mode: gui autorun: true {
	float minimum_cycle_duration <- 0.04;

	output synchronized: false {
		layout #split parameters: false consoles: false;

		display "Typography & Readability" renderer: 3d background: rgb(32, 40, 54) axes: false {
			camera #default location: {60.0, 128.0, 84.0} target: {60.0, 42.0, 2.0};
			light #ambient intensity: rgb(180, 195, 215);
			light #default kind: #direction intensity: rgb(235, 235, 230) direction: {0.3, 0.5, -1.0};

			graphics "backdrop_and_labels" {
				// Busy striped background to highlight why text halos matter
				loop i from: 0 to: 11 {
					draw rectangle(10, 72) at: {5 + i * 10, 40, 0}
						color: (i mod 2 = 0) ? rgb(56, 72, 98) : rgb(82, 108, 138);
				}

				// Left / Center / Right anchor markers and aligned labels
				draw circle(1.2) at: {25, 20, 0.5} color: #gold;
				draw circle(1.2) at: {60, 20, 0.5} color: #gold;
				draw circle(1.2) at: {95, 20, 0.5} color: #gold;

				if use_halo {
					draw "Anchor #left" at: {25, 20, 1.0} anchor: #left_center perspective: use_perspective
						color: #white font: font("Helvetica", font_sz, #bold) halo: (#black::halo_px);
					draw "Anchor #center" at: {60, 20, 1.0} anchor: #center perspective: use_perspective
						color: #gold font: font("Helvetica", font_sz, #bold) halo: (#navy::halo_px);
					draw "Anchor #right" at: {95, 20, 1.0} anchor: #right_center perspective: use_perspective
						color: #white font: font("Helvetica", font_sz, #bold) halo: (#black::halo_px);

					draw "Serif Italic — Styled Label" at: {60, 42, 1.0} anchor: #center perspective: use_perspective
						color: #aquamarine font: font("Serif", font_sz + 2, #italic) halo: (#darkslategray::halo_px);
					draw "Monospaced Bold — Telemetry 42.0" at: {60, 56, 1.0} anchor: #center perspective: use_perspective
						color: #white font: font("Monospaced", font_sz - 1, #bold) halo: (#crimson::halo_px);
					draw "Elevated 3D Label (z = 12)" at: {60, 70, 12.0} anchor: #center perspective: use_perspective
						color: #yellow font: font("SansSerif", font_sz, #bold) halo: (#black::halo_px);
				} else {
					draw "Anchor #left" at: {25, 20, 1.0} anchor: #left_center perspective: use_perspective
						color: #white font: font("Helvetica", font_sz, #bold);
					draw "Anchor #center" at: {60, 20, 1.0} anchor: #center perspective: use_perspective
						color: #gold font: font("Helvetica", font_sz, #bold);
					draw "Anchor #right" at: {95, 20, 1.0} anchor: #right_center perspective: use_perspective
						color: #white font: font("Helvetica", font_sz, #bold);

					draw "Serif Italic — Styled Label" at: {60, 42, 1.0} anchor: #center perspective: use_perspective
						color: #aquamarine font: font("Serif", font_sz + 2, #italic);
					draw "Monospaced Bold — Telemetry 42.0" at: {60, 56, 1.0} anchor: #center perspective: use_perspective
						color: #white font: font("Monospaced", font_sz - 1, #bold);
					draw "Elevated 3D Label (z = 12)" at: {60, 70, 12.0} anchor: #center perspective: use_perspective
						color: #yellow font: font("SansSerif", font_sz, #bold);
				}
			}

			overlay position: {16, 16} size: {250, 205}
				background: rgb(20, 26, 38, 220) border: rgb(90, 120, 160, 210) rounded: true {
				draw "Text Styles & Halos" at: {14, 12} anchor: #top_left
					font: font("Helvetica", 13, #bold) color: #white;
				ui_switch "Enable Text Halos" var: use_halo at: {14, 40} size: {222, 24} color: #white accent: #gold;
				ui_slider "Halo width (px)" var: halo_px min: 1.0 max: 12.0 step: 0.5 continuous: true
					active: use_halo at: {14, 68} size: {222, 38} color: #white accent: #gold;
				ui_switch "perspective: true" var: use_perspective at: {14, 112} size: {222, 24} color: #white accent: #cyan;
				ui_slider "Font size" var: font_sz min: 12.0 max: 30.0 step: 1.0 continuous: true
					at: {14, 140} size: {222, 38} color: #white accent: #teal;
			}
		}
	}
}
