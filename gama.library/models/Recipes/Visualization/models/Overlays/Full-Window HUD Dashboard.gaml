/**
* Name: Full-Window HUD Dashboard
* Author: Alexis Drogoul
* Description: Shows how to build a clean, full-window, single-display interactive application in GAMA without
*   surrounding IDE panels or toolbars:
*     - `layout #none parameters: false consoles: false toolbars: false tabs: false tray: false;` hides the
*       Parameters view, console stack, display toolbar, view tabs, and status tray so the 3D viewport fills the
*       entire window.
*     - Model parameters, visual theme presets, and simulation actions live directly on screen inside movable and
*       4-corner-resizable `overlay` and `chart` panels.
*     - Right-clicking anywhere on the display provides a unified `Layers` context submenu for the layers under the
*       mouse (plus any `Hidden` layers) to toggle visibility, adjust transparency (`0%..100%`), or lock/reset
*       panel positions at any time.
*   Flocking boids use proper circular heading alignment, cohesion, separation, and smooth arena steering, with
*   3D cones oriented cleanly along their velocity vector.
* Tags: 3d, overlay, chart, hud, dashboard, layout, toolbars, full_window, layers, pip, fixed, resize, boids, ui_slider, ui_radio, ui_switch, ui_button
*/
model FullWindowHUDDashboard

global {
	geometry shape <- square(100);

	// On-display simulation controls (replacing traditional sidebar `parameter` declarations)
	int target_boids <- 80;
	float boid_speed <- 1.4;
	bool night_theme <- false;
	bool day_theme <- true;
	bool show_chart <- true;
	bool lock_hud <- false;

	// Theme-driven display & HUD palette
	rgb bg_col <- rgb(236, 241, 248);
	rgb arena_col <- rgb(220, 227, 236);
	rgb card_bg <- rgb(248, 250, 253, 224);
	rgb card_border <- rgb(176, 190, 210, 235);
	rgb text_col <- rgb(24, 34, 48);
	rgb subtext_col <- rgb(86, 100, 118);
	rgb ctrl_bg <- rgb(230, 237, 246, 195);
	rgb accent_col <- rgb(24, 132, 142);

	boid tracked_boid;

	init {
		create boid number: target_boids {
			location <- {12.0 + rnd(76.0), 12.0 + rnd(76.0), 0.0};
			heading <- rnd(360.0);
		}
		tracked_boid <- first(boid);
	}

	action sync_population() {
		int diff <- target_boids - length(boid);
		if diff > 0 {
			create boid number: diff {
				location <- {12.0 + rnd(76.0), 12.0 + rnd(76.0), 0.0};
				heading <- rnd(360.0);
			}
		} else if diff < 0 {
			ask (-diff) among boid {
				do die();
			}
		}
		if tracked_boid = nil or dead(tracked_boid) {
			tracked_boid <- first(boid);
		}
	}

	action scatter_boids() {
		ask boid {
			location <- {12.0 + rnd(76.0), 12.0 + rnd(76.0), 0.0};
			heading <- rnd(360.0);
		}
	}

	action apply_day_theme() {
		night_theme <- false;
		day_theme <- true;
		bg_col <- rgb(236, 241, 248);
		arena_col <- rgb(220, 227, 236);
		card_bg <- rgb(248, 250, 253, 224);
		card_border <- rgb(176, 190, 210, 235);
		text_col <- rgb(24, 34, 48);
		subtext_col <- rgb(86, 100, 118);
		ctrl_bg <- rgb(230, 237, 246, 195);
		accent_col <- rgb(24, 132, 142);
	}

	action apply_night_theme() {
		night_theme <- true;
		day_theme <- false;
		bg_col <- rgb(14, 20, 32);
		arena_col <- rgb(24, 32, 48);
		card_bg <- rgb(18, 26, 40, 224);
		card_border <- rgb(72, 118, 168, 225);
		text_col <- rgb(236, 242, 250);
		subtext_col <- rgb(152, 172, 198);
		ctrl_bg <- rgb(30, 42, 62, 205);
		accent_col <- rgb(48, 204, 224);
	}

	// Flock polarization order parameter in [0, 100]: 100 = perfectly aligned flock, 0 = isotropic scatter.
	float flock_alignment_pct() {
		if empty(boid) { return 0.0; }
		float sx <- mean(boid collect cos(each.heading));
		float sy <- mean(boid collect sin(each.heading));
		return sqrt(sx * sx + sy * sy) * 100.0;
	}
}

species boid skills: [moving] {
	rgb tint <- one_of([#teal, #steelblue, #coral, #goldenrod, #mediumseagreen]);
	float altitude <- 3.0 + rnd(8.0);

	reflex flock {
		float vx <- cos(heading);
		float vy <- sin(heading);

		list<boid> neighbors <- (boid at_distance 14.0) - self;
		if !empty(neighbors) {
			// Circular alignment: average unit heading vectors (avoids linear degree wrap-around bias toward 180 deg)
			float ax <- mean(neighbors collect cos(each.heading));
			float ay <- mean(neighbors collect sin(each.heading));

			// Cohesion toward local flock centroid
			float cx <- (mean(neighbors collect each.location.x) - location.x) / 14.0;
			float cy <- (mean(neighbors collect each.location.y) - location.y) / 14.0;

			// Separation from very close neighbors
			float sep_x <- 0.0;
			float sep_y <- 0.0;
			list<boid> close_ones <- neighbors where ((each distance_to self) < 4.5);
			loop nb over: close_ones {
				float dx <- location.x - nb.location.x;
				float dy <- location.y - nb.location.y;
				float d <- max(0.2, sqrt(dx * dx + dy * dy));
				sep_x <- sep_x + dx / (d * d);
				sep_y <- sep_y + dy / (d * d);
			}

			vx <- vx + 0.42 * ax + 0.14 * cx + 0.55 * sep_x;
			vy <- vy + 0.42 * ay + 0.14 * cy + 0.55 * sep_y;
		}

		// Smooth inward steering near the arena perimeter (keeps the flock gliding organically inside [8, 92])
		float margin <- 14.0;
		if location.x < margin { vx <- vx + (margin - location.x) * 0.09; }
		if location.x > (100.0 - margin) { vx <- vx - (location.x - (100.0 - margin)) * 0.09; }
		if location.y < margin { vy <- vy + (margin - location.y) * 0.09; }
		if location.y > (100.0 - margin) { vy <- vy - (location.y - (100.0 - margin)) * 0.09; }

		float target_h <- atan2(vy, vx);
		float diff <- ((target_h - heading + 540.0) mod 360.0) - 180.0;
		heading <- (heading + max(-12.0, min(12.0, diff * 0.35)) + rnd(-2.5, 2.5) + 360.0) mod 360.0;

		do move(speed: boid_speed, heading: heading);
		location <- {max(3.0, min(97.0, location.x)), max(3.0, min(97.0, location.y)), 0.0};
	}

	aspect three_d {
		// cone3D points along +Z; pitch +90 deg around Y to align tip with +X, then yaw by heading around Z.
		draw cone3D(1.4, 3.8) at: {location.x, location.y, altitude}
			rotate: rotation_composition(90.0::{0, 1, 0}, heading::{0, 0, 1})
			color: tint glow: (night_theme ? 1.8 : 0.0);
	}
}

experiment "Full-Window HUD Dashboard" mode: gui autorun: true {
	float minimum_cycle_duration <- 0.03;

	output synchronized: true {
		// Hide surrounding views, tabs, and display toolbars for a clean full-window presentation.
		layout #split parameters: false consoles: false toolbars: false tabs: false tray: false;

		display "Dashboard" renderer: 3d background: bg_col axes: false {
			camera "main" location: {50.0, 148.0, 88.0} target: {50.0, 50.0, 5.0};
			camera "flock_pip" dynamic: true
				location: (tracked_boid != nil)
					? {tracked_boid.location.x - 16.0 * cos(tracked_boid.heading),
						tracked_boid.location.y - 16.0 * sin(tracked_boid.heading), tracked_boid.altitude + 6.0}
					: {50.0, 80.0, 14.0}
				target: (tracked_boid != nil)
					? {tracked_boid.location.x, tracked_boid.location.y, tracked_boid.altitude}
					: {50.0, 50.0, 5.0};

			light #ambient intensity: (night_theme ? rgb(56, 76, 118) : rgb(186, 204, 226))
				ground: (night_theme ? rgb(22, 26, 38) : rgb(138, 130, 120)) dynamic: true;
			light #default kind: #direction
				intensity: (night_theme ? rgb(120, 156, 225) : rgb(255, 248, 236))
				direction: {0.4, 0.5, -0.9} shadow: true dynamic: true;
			effects dynamic: true shadows: true ao: 0.55 specular: true
				bloom: (night_theme ? 1.1 : 0.0) tonemap: true;

			graphics "arena" {
				draw square(100) at: {50, 50, 0} color: arena_col border: accent_col;
			}
			species boid aspect: three_d;

			// Top-left movable & corner-resizable Control HUD
			overlay "Control HUD" position: {16, 16} size: {244, 326} fixed: lock_hud
				background: card_bg border: card_border rounded: true {
				draw "Full-Window HUD" at: {0.06, 12} anchor: #top_left
					color: text_col font: font("Helvetica", 13, #bold);

				ui_radio "Day Studio" var: day_theme group: "theme"
					at: {0.06, 36} size: {0.42, 26} background: ctrl_bg
					color: text_col accent: accent_col font: font("Helvetica", 11, #bold) {
					if ui_value { do apply_day_theme(); }
				}
				ui_radio "Neon Night" var: night_theme group: "theme"
					at: {0.52, 36} size: {0.42, 26} background: ctrl_bg
					color: text_col accent: accent_col font: font("Helvetica", 11, #bold) {
					if ui_value { do apply_night_theme(); }
				}

				ui_slider "Agents" var: target_boids min: 10 max: 200 step: 5 continuous: true
					at: {0.06, 70} size: {0.88, 38} background: ctrl_bg
					color: text_col accent: accent_col font: font("Helvetica", 11) {
					do sync_population();
				}

				ui_slider "Speed" var: boid_speed min: 0.2 max: 4.0 step: 0.1 continuous: true
					at: {0.06, 114} size: {0.88, 38} background: ctrl_bg
					color: text_col accent: accent_col font: font("Helvetica", 11);

				ui_button "Scatter Agents" action: scatter_boids
					at: {0.06, 160} size: {0.88, 28} background: ctrl_bg
					color: text_col border: accent_col accent: accent_col font: font("Helvetica", 11, #bold);

				ui_switch "Show Telemetry Chart" var: show_chart
					at: {0.06, 196} size: {0.88, 26} background: ctrl_bg
					color: text_col accent: accent_col font: font("Helvetica", 11);

				ui_switch "Lock All Panels" var: lock_hud
					at: {0.06, 228} size: {0.88, 26} background: ctrl_bg
					color: text_col accent: accent_col font: font("Helvetica", 11);

				draw "Tip: Right-click anywhere -> Layers" at: {0.06, 268} anchor: #top_left
					color: subtext_col font: font("Helvetica", 10, #bold);
				draw "to hide/show or change layer opacity." at: {0.06, 284} anchor: #top_left
					color: subtext_col font: font("Helvetica", 10);
			}

			// Top-right live 3D Picture-in-Picture mini-view
			overlay "Flock Follow Cam" camera: "flock_pip" fixed: lock_hud
				position: {-324, 16} size: {308, 200}
				border: card_border rounded: true {
				draw "Live Follow Cam" at: {12, 12} anchor: #top_left
					color: text_col font: font("Helvetica", 11, #bold);
			}

			// Bottom-left floating telemetry chart
			chart "Flock Polarization" kind: series visible: show_chart fixed: lock_hud
				position: {16, -204} size: {296, 188}
				background: card_bg color: text_col axes: subtext_col x_range: 140 {
				data "Alignment %" value: flock_alignment_pct() color: accent_col marker: false;
				data "Population" value: length(boid) color: #coral marker: false;
			}
		}
	}
}
