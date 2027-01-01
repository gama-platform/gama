/**
* Name: Dynamic HUD Overlay
* Author: Alexis Drogoul
* Description: Demonstrates multi-panel screen-anchored heads-up display (HUD) overlays on a live 3D simulation.
*   Three rounded translucent panels are anchored to different corners using positive and negative pixel offsets
*   (`position: {16, 16}`, `{-236, 16}`, `{16, -96}`), showing live agent counts, proportional bar gauges, and a
*   compact status ribbon that stays pinned while orbiting or zooming the 3D scene.
* Tags: 3d, overlay, hud, legend, dashboard, screen_coordinates, visualization
*/
model DynamicHUDOverlay

global {
	geometry shape <- square(100);
	int nb_susceptible -> length(agent_dot where (each.state = "S"));
	int nb_infected -> length(agent_dot where (each.state = "I"));
	int nb_recovered -> length(agent_dot where (each.state = "R"));

	init {
		create agent_dot number: 120;
		ask 6 among agent_dot {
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
		layout #none parameters: false consoles: false;

		display "SIR Simulation + Multi-Panel HUD" renderer: 3d background: rgb(22, 28, 40) axes: false {
			camera #default location: {50.0, 145.0, 95.0} target: {50.0, 50.0, 0.0};
			light #ambient intensity: rgb(175, 190, 215) ground: rgb(65, 70, 82);
			light #default kind: #direction intensity: rgb(245, 242, 232) direction: {0.4, 0.5, -1.0} shadow: true;
			effects shadows: true specular: true;

			graphics "arena" {
				draw square(100) at: {50, 50, 0} color: rgb(36, 44, 60) border: rgb(80, 98, 128);
			}
			species agent_dot;

			// Top-left HUD: live proportional bar gauges
			overlay coordinates: #screen position: {16, 16} size: {230, 134}
				background: rgb(18, 24, 36, 210) border: rgb(90, 120, 165, 200) rounded: true {
				draw ("Live SIR — Cycle " + string(cycle)) at: {14, 12} anchor: #top_left
					font: font("Helvetica", 13, #bold) color: #white;

				float total <- float(max(1, nb_susceptible + nb_infected + nb_recovered));
				float w_s <- 130.0 * (nb_susceptible / total);
				float w_i <- 130.0 * (nb_infected / total);
				float w_r <- 130.0 * (nb_recovered / total);

				draw "S" at: {14, 42} anchor: #left_center color: #deepskyblue font: font("Helvetica", 12, #bold);
				draw rectangle(max(2.0, w_s), 12) at: {34 + max(2.0, w_s) / 2, 42} color: #deepskyblue;
				draw string(nb_susceptible) at: {214, 42} anchor: #right_center color: #white font: font("Monospaced", 12);

				draw "I" at: {14, 72} anchor: #left_center color: #coral font: font("Helvetica", 12, #bold);
				draw rectangle(max(2.0, w_i), 12) at: {34 + max(2.0, w_i) / 2, 72} color: #coral;
				draw string(nb_infected) at: {214, 72} anchor: #right_center color: #white font: font("Monospaced", 12);

				draw "R" at: {14, 102} anchor: #left_center color: #mediumseagreen font: font("Helvetica", 12, #bold);
				draw rectangle(max(2.0, w_r), 12) at: {34 + max(2.0, w_r) / 2, 102} color: #mediumseagreen;
				draw string(nb_recovered) at: {214, 102} anchor: #right_center color: #white font: font("Monospaced", 12);
			}

			// Top-right HUD: pinned legend using negative X screen offset
			overlay coordinates: #screen position: {-186, 16} size: {170, 96}
				background: rgb(18, 24, 36, 210) border: rgb(90, 120, 165, 200) rounded: true {
				draw circle(5) at: {20, 22} color: #deepskyblue;
				draw "Susceptible" at: {34, 22} anchor: #left_center color: #white font: font("Helvetica", 12);
				draw circle(5) at: {20, 48} color: #coral;
				draw "Infected" at: {34, 48} anchor: #left_center color: #white font: font("Helvetica", 12);
				draw circle(5) at: {20, 74} color: #mediumseagreen;
				draw "Recovered" at: {34, 74} anchor: #left_center color: #white font: font("Helvetica", 12);
			}

			// Bottom-left status ribbon using negative Y screen offset
			overlay coordinates: #screen position: {16, -54} size: {330, 38}
				background: rgb(18, 24, 36, 195) border: rgb(90, 120, 165, 180) rounded: true {
				draw "Orbit or zoom the 3D scene — overlays stay anchored." at: {14, 19} anchor: #left_center
					color: #lightgray font: font("Helvetica", 11);
			}
		}
	}
}
