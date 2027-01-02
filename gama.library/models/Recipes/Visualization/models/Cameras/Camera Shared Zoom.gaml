/**
* Name: Camera Shared Zoom
* Author: Alexis Drogoul
* Description: Four synchronized 3D displays share a continuous zoom slider, initially 1.0 and ranging from 0.2
*   to 2.5. Dragging the slider in the first display updates all four cameras immediately, keeping each camera
*   at `500 / factor` world units from its target along a distinct elevated perspective angle. Right-click any
*   point in a display and choose World > Apply Focus here to refocus only that display without changing the
*   shared zoom. The shared control HUD appears once in the first display rather than repeating across all four.
* Tags: 3d, zoom, camera, display, synchronization, multi_view, visualization, ui_slider, user_command, overlay
*/
model Camera_Shared_Zoom

import "../Elevation/Building Elevation.gaml"

global {
	map<int, point> focus_targets <- [];
	int focus_display <- 0;
	point focus_location <- nil;

	user_command "Focus here" when: focus_location != nil {
		focus_targets[focus_display] <- focus_location;
	}

	action reset_focus() {
		focus_targets <- [];
	}

	point target_for(int idx, int default_building_idx) {
		if (focus_targets[idx] != nil) {
			return focus_targets[idx];
		}
		building b <- building at default_building_idx;
		return b != nil ? {b.location.x, b.location.y, 20.0} : {450.0, 500.0, 20.0};
	}
}

experiment "Shared Zoom Example" mode: gui autorun: true {
	float minimum_cycle_duration <- 0.04;
	float factor <- 1.0;
	int target1 <- 50;
	int target2 <- 20;
	int target3 <- 5;
	int target4 <- 75;
	float distance -> 500.0 / factor;

	output synchronized: false {
		display base renderer: 3d background: rgb(228, 236, 245) axes: false virtual: true toolbar: false {
			light #ambient intensity: rgb(185, 205, 230) ground: rgb(135, 120, 102);
			light #default kind: #direction intensity: rgb(255, 248, 232) direction: {0.5, 0.4, -0.9} shadow: true;
			effects shadows: true ao: 0.6 specular: true tonemap: true vignette: 0.25;

			graphics "ground" refresh: false {
				draw world.shape at: {world.shape.width / 2, world.shape.height / 2, -0.5} color: rgb(206, 212, 218);
			}
			species building aspect: base refresh: false;
			species road aspect: base refresh: false;
			species people refresh: true;
		}

		layout #split parameters: false consoles: false;

		display "View 1 (South-West)" parent: base {
			camera #default
				location: target_for(1, experiment.target1) + {-0.65, 0.65, 0.58}
				target: target_for(1, experiment.target1)
				distance: experiment.distance lens: 42.0 dynamic: true locked: true;
			event #mouse_listener {
				if #mouse_action = #mouse_menu {
					focus_display <- 1;
					focus_location <- #user_location;
				}
			}
			// Single shared HUD overlay (placed in View 1 only instead of duplicating across all 4 displays)
			overlay "Shared Zoom Controls" position: {14, 14} size: {276, 134}
				background: rgb(248, 250, 253, 224) border: rgb(180, 192, 208, 235) rounded: true {
				draw "Shared Camera Zoom" at: {14, 10} anchor: #top_left
					font: font("Helvetica", 13, #bold) color: rgb(25, 35, 50);
				ui_slider "Scale factor" var: experiment.factor min: 0.2 max: 2.5 step: 0.05 continuous: true
					at: {14, 34} size: {248, 38} accent: #teal;
				ui_button "Reset Focus" action: reset_focus
					at: {14, 78} size: {104, 24} accent: #steelblue font: font("Helvetica", 11, #bold);
				draw ("Dist: " + int(experiment.distance) + " m") at: {128, 84} anchor: #top_left
					font: font("Helvetica", 11, #bold) color: rgb(42, 68, 92);
				draw "Right-click any view -> World > Focus here." at: {14, 110} anchor: #top_left
					font: font("Helvetica", 10) color: rgb(80, 92, 108);
			}
		}

		display "View 2 (South-East)" parent: base {
			camera #default
				location: target_for(2, experiment.target2) + {0.65, 0.65, 0.58}
				target: target_for(2, experiment.target2)
				distance: experiment.distance lens: 42.0 dynamic: true locked: true;
			event #mouse_listener {
				if #mouse_action = #mouse_menu {
					focus_display <- 2;
					focus_location <- #user_location;
				}
			}
		}

		display "View 3 (North-West)" parent: base {
			camera #default
				location: target_for(3, experiment.target3) + {-0.65, -0.65, 0.58}
				target: target_for(3, experiment.target3)
				distance: experiment.distance lens: 42.0 dynamic: true locked: true;
			event #mouse_listener {
				if #mouse_action = #mouse_menu {
					focus_display <- 3;
					focus_location <- #user_location;
				}
			}
		}

		display "View 4 (North-East)" parent: base {
			camera #default
				location: target_for(4, experiment.target4) + {0.65, -0.65, 0.58}
				target: target_for(4, experiment.target4)
				distance: experiment.distance lens: 42.0 dynamic: true locked: true;
			event #mouse_listener {
				if #mouse_action = #mouse_menu {
					focus_display <- 4;
					focus_location <- #user_location;
				}
			}
		}
	}
}
