/**
* Name: Camera Shared Zoom - Quad HUD
* Author: Alexis Drogoul
* Description: Single-display companion to `Camera Shared Zoom` demonstrating how to build a 2x2 multi-camera
*   control wall inside a single full-window 3D display using four fixed Picture-in-Picture HUD overlays
*   (`overlay ... camera: "..." fixed: true`) paired with one freely movable floating scale-control overlay
*   (`fixed: false`). Drag the floating control card anywhere over the four camera quadrants and slide the
*   shared scale factor to zoom all four viewpoints in lockstep.
* Tags: 3d, zoom, camera, overlay, pip, fixed, hud, multi_view, synchronization, ui_slider, visualization
*/
model Camera_Shared_Zoom_Quad_HUD

import "../Elevation/Building Elevation.gaml"

global {
	float zoom_factor <- 1.0;
	int target_sw <- 50;
	int target_se <- 20;
	int target_nw <- 5;
	int target_ne <- 75;

	action reset_zoom() {
		zoom_factor <- 1.0;
	}

	point building_target(int idx) {
		building b <- building at idx;
		return b != nil ? {b.location.x, b.location.y, 20.0} : {450.0, 500.0, 20.0};
	}
}

experiment "Quad HUD Shared Zoom" mode: gui autorun: true {
	float minimum_cycle_duration <- 0.04;
	float cam_distance -> 500.0 / simulation.zoom_factor;
 
	output synchronized: false {
		layout #split parameters: false consoles: false toolbars: false tabs: false;

		display "Quad Camera Wall" renderer: 3d background: rgb(22, 28, 38) axes: false {
			// Primary background camera (quiet backdrop behind the 4 fixed camera quadrants)
			camera #default location: {450.0, 1280.0, 740.0} target: {450.0, 500.0, 0.0} locked: true;

			// Four named dynamic cameras sharing the same zoom distance from distinct elevated angles
			camera "cam_sw"
				location: building_target(target_sw) + {-0.65, 0.65, 0.58}
				target: building_target(target_sw)
				distance: experiment.cam_distance lens: 42.0 dynamic: true locked: true;
			camera "cam_se"
				location: building_target(target_se) + {0.65, 0.65, 0.58}
				target: building_target(target_se)
				distance: experiment.cam_distance lens: 42.0 dynamic: true locked: true;
			camera "cam_nw"
				location: building_target(target_nw) + {-0.65, -0.65, 0.58}
				target: building_target(target_nw)
				distance: experiment.cam_distance lens: 42.0 dynamic: true locked: true;
			camera "cam_ne"
				location: building_target(target_ne) + {0.65, -0.65, 0.58}
				target: building_target(target_ne)
				distance: experiment.cam_distance lens: 42.0 dynamic: true locked: true;

			light #ambient intensity: rgb(185, 205, 230) ground: rgb(135, 120, 102);
			light #default kind: #direction intensity: rgb(255, 248, 232) direction: {0.5, 0.4, -0.9} shadow: true;
			effects shadows: true ao: 0.6 specular: true tonemap: true vignette: 0.22;

			graphics "ground" refresh: false {
				draw world.shape at: {world.shape.width / 2, world.shape.height / 2, -0.5} color: rgb(206, 212, 218);
			}
			species building aspect: base refresh: false;
			species road aspect: base refresh: false;
			species people refresh: true;

			// Four fixed HUD overlays rendering the 4 cameras in a clean 2x2 quad layout
			overlay "South-West Cam" camera: "cam_sw" fixed: true
				position: {0.01, 0.01} size: {0.485, 0.485}
				border: rgb(180, 196, 216, 210) rounded: true {
				draw "Cam 1 — South-West" at: {12, 10} anchor: #top_left
					font: font("Helvetica", 12, #bold) color: rgb(24, 34, 48);
			}

			overlay "South-East Cam" camera: "cam_se" fixed: true
				position: {0.505, 0.01} size: {0.485, 0.485}
				border: rgb(180, 196, 216, 210) rounded: true {
				draw "Cam 2 — South-East" at: {12, 10} anchor: #top_left
					font: font("Helvetica", 12, #bold) color: rgb(24, 34, 48);
			}

			overlay "North-West Cam" camera: "cam_nw" fixed: true
				position: {0.01, 0.505} size: {0.485, 0.485}
				border: rgb(180, 196, 216, 210) rounded: true {
				draw "Cam 3 — North-West" at: {12, 10} anchor: #top_left
					font: font("Helvetica", 12, #bold) color: rgb(24, 34, 48);
			}

			overlay "North-East Cam" camera: "cam_ne" fixed: true
				position: {0.505, 0.505} size: {0.485, 0.485}
				border: rgb(180, 196, 216, 210) rounded: true {
				draw "Cam 4 — North-East" at: {12, 10} anchor: #top_left
					font: font("Helvetica", 12, #bold) color: rgb(24, 34, 48);
			}

			// One movable floating control HUD (drag anywhere over the quad grid; double-click frame to recenter)
			overlay "Shared Scale Control" fixed: false
				position: {0.38, 0.42} size: {264, 126}
				background: rgb(248, 250, 253, 232) border: rgb(156, 174, 198, 240) rounded: true {
				draw "Shared Scale Control" at: {14, 10} anchor: #top_left
					font: font("Helvetica", 13, #bold) color: rgb(25, 35, 50);
				ui_slider "Scale" var: zoom_factor min: 0.2 max: 2.5 step: 0.05 continuous: true
					at: {14, 34} size: {236, 38} accent: #teal;
				ui_button "Reset (1.0x)" action: reset_zoom
					at: {14, 78} size: {104, 24} accent: #steelblue font: font("Helvetica", 11, #bold);
				draw ("Dist: " + int(experiment.cam_distance) + " m") at: {128, 84} anchor: #top_left
					font: font("Helvetica", 11, #bold) color: rgb(42, 68, 92);
				draw "Drag this card; the 4 camera views are fixed." at: {14, 108} anchor: #top_left
					font: font("Helvetica", 10) color: rgb(80, 92, 108);
			}
		}
	}
}
