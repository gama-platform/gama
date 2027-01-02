/**
* Name: Dynamic HUD Overlay
* Author: Alexis Drogoul
* Description: Demonstrates multi-panel screen-anchored heads-up display (HUD) overlays combined with a floating
*   screen-space `chart` layer on a live 3D epidemic simulation:
*     - Top-left HUD (`position: {16, 16}`): live proportional S/I/R bar gauges whose widths use fractional panel
*       coordinates (`0.54`), so resizing the panel via its 4 corner anchors stretches the gauges smoothly, plus
*       embedded `ui_button` and `ui_switch` controls (`fixed: lock_panels` locks or unlocks all panels at once).
*     - Top-right Legend (`position: {-186, 16}`): pinned to the right edge using a negative X pixel offset.
*     - Bottom-left Floating Chart (`chart ... position: {16, -210} size: {310, 194}`): shares the exact same
*       mouse drag-to-move, 4-corner live resize, double-click reset, `fixed:`, and right-click `Layers` controls.
* Tags: 3d, overlay, chart, hud, legend, dashboard, fixed, resize, ui_switch, ui_button, screen_coordinates, visualization
*/
model DynamicHUDOverlay

global {
	geometry shape <- square(100);
	bool lock_panels <- false;

	int nb_susceptible -> agent_dot count (each.state = "S");
	int nb_infected -> agent_dot count (each.state = "I");
	int nb_recovered -> agent_dot count (each.state = "R");

	init {
		create agent_dot number: 120;
		do reseed_infection();
	}

	action reseed_infection() {
		ask agent_dot {
			state <- "S";
			infected_time <- 0;
		}
		ask 8 among agent_dot {
			state <- "I";
		}
	}
}

species agent_dot skills: [moving] {
	string state <- "S";
	int infected_time <- 0;

	reflex move {
		do wander(speed: 1.4, amplitude: 60.0);
	}

	reflex spread when: state = "I" {
		infected_time <- infected_time + 1;
		ask agent_dot at_distance 4.5 where (each.state = "S") {
			if flip(0.18) {
				state <- "I";
			}
		}
		if infected_time > 90 {
			state <- "R";
		}
	}

	rgb state_color() {
		if state = "I" { return #coral; }
		if state = "R" { return #mediumseagreen; }
		return #deepskyblue;
	}

	aspect default {
		draw sphere(1.4) at: {location.x, location.y, 1.4} color: state_color();
	}
}

experiment "Dynamic HUD Overlay" mode: gui autorun: true {
	float minimum_cycle_duration <- 0.04;

	output synchronized: false {
		layout #split parameters: false consoles: false;

		display "SIR Simulation + Multi-Panel HUD" renderer: 3d background: rgb(22, 28, 40) axes: false {
			camera #default location: {50.0, 145.0, 95.0} target: {50.0, 50.0, 0.0};
			light #ambient intensity: rgb(175, 190, 215) ground: rgb(65, 70, 82);
			light #default kind: #direction intensity: rgb(245, 242, 232) direction: {0.4, 0.5, -1.0} shadow: true;
			effects shadows: true specular: true;

			graphics "arena" refresh: false {
				draw square(100) at: {50, 50, 0} color: rgb(36, 44, 60) border: rgb(80, 98, 128);
			}
			species agent_dot;

			// 1. Top-left HUD: live responsive bar gauges + embedded UI controls.
			//    Binding `fixed: lock_panels` lets the switch below lock/unlock every HUD & chart frame live.
			overlay "SIR Gauges" coordinates: #screen position: {16, 16} size: {252, 206} fixed: lock_panels
				background: rgb(18, 24, 36, 215) border: rgb(90, 120, 165, 205) rounded: true {
				draw ("Live SIR — Cycle " + string(cycle)) at: {14, 12} anchor: #top_left
					font: font("Helvetica", 13, #bold) color: #white;

				float total <- float(max(1, nb_susceptible + nb_infected + nb_recovered));
				// Fractional bar widths (0.01 .. 0.56 of panel width) scale automatically when corner-resizing!
				float f_s <- max(0.01, 0.56 * (nb_susceptible / total));
				float f_i <- max(0.01, 0.56 * (nb_infected / total));
				float f_r <- max(0.01, 0.56 * (nb_recovered / total));

				draw "S" at: {14, 44} anchor: #left_center color: #deepskyblue font: font("Helvetica", 12, #bold);
				draw square(1) size: {f_s, 12} at: {0.15 + f_s / 2.0, 44} color: #deepskyblue;
				draw string(nb_susceptible) at: {-14, 44} anchor: #right_center color: #white font: font("Monospaced", 12);

				draw "I" at: {14, 72} anchor: #left_center color: #coral font: font("Helvetica", 12, #bold);
				draw square(1) size: {f_i, 12} at: {0.15 + f_i / 2.0, 72} color: #coral;
				draw string(nb_infected) at: {-14, 72} anchor: #right_center color: #white font: font("Monospaced", 12);

				draw "R" at: {14, 100} anchor: #left_center color: #mediumseagreen font: font("Helvetica", 12, #bold);
				draw square(1) size: {f_r, 12} at: {0.15 + f_r / 2.0, 100} color: #mediumseagreen;
				draw string(nb_recovered) at: {-14, 100} anchor: #right_center color: #white font: font("Monospaced", 12);

				ui_button "Re-seed Infection" action: reseed_infection
					at: {0.06, 124} size: {0.88, 28} background: rgb(36, 48, 68, 220)
					color: #white border: #coral accent: #coral font: font("Helvetica", 11, #bold);

				ui_switch "Lock HUD & Chart" var: lock_panels
					at: {0.06, 160} size: {0.88, 28} background: rgb(36, 48, 68, 200)
					color: #white accent: #deepskyblue font: font("Helvetica", 11);
			}

			// 2. Top-right Legend anchored 16 px from the right viewport edge via negative X (`-186`).
			overlay "Legend" coordinates: #screen position: {-186, 16} size: {170, 96} fixed: lock_panels
				background: rgb(18, 24, 36, 215) border: rgb(90, 120, 165, 205) rounded: true {
				draw circle(5) at: {20, 22} color: #deepskyblue;
				draw "Susceptible" at: {34, 22} anchor: #left_center color: #white font: font("Helvetica", 12);
				draw circle(5) at: {20, 48} color: #coral;
				draw "Infected" at: {34, 48} anchor: #left_center color: #white font: font("Helvetica", 12);
				draw circle(5) at: {20, 74} color: #mediumseagreen;
				draw "Recovered" at: {34, 74} anchor: #left_center color: #white font: font("Helvetica", 12);
			}

			// 3. Bottom-left floating screen-space Chart: draggable and 4-corner resizable just like an overlay!
			chart "Epidemic Curve" kind: series fixed: lock_panels
				position: {16, -210} size: {310, 194}
				background: rgb(18, 24, 36, 220) color: #white axes: rgb(150, 168, 196) x_range: 160 {
				data "Susceptible" value: nb_susceptible color: #deepskyblue marker: false;
				data "Infected" value: nb_infected color: #coral marker: false;
				data "Recovered" value: nb_recovered color: #mediumseagreen marker: false;
			}
		}
	}
}
