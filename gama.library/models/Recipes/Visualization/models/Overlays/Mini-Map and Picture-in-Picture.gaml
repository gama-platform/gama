/**
* Name: Mini-Map and Picture-in-Picture
* Author: Alexis Drogoul
* Description: Demonstrates the two complementary ways to embed a live mini-view inside a single 3D display:
*     1. Live 3D GPU Picture-in-Picture (`overlay "3D Chase View" camera: "rover_cam"`): renders any named `camera`
*        declared on the display (or a preset such as `"from_above"`) directly on the GPU inside a rounded screen
*        frame on OpenGL4 displays, with overlay text and `ui_button` controls composited cleanly on top.
*     2. 2D Schematic Radar Mini-Map (`overlay "2D Radar" referential: #world`): draws world-coordinate shapes
*        inside a screen-anchored panel, automatically fitting `[0..world.width, 0..world.height]` into the frame.
*   Both mini-views can be freely dragged around the screen, resized from any of their 4 corners, double-clicked
*   to restore their default bounds, or hidden/adjusted via right-click -> `Layers`.
* Tags: 3d, overlay, camera, pip, picture_in_picture, minimap, radar, referential, ui_button, opengl4, visualization
*/
model MiniMapAndPictureInPicture

global {
	geometry shape <- square(120);
	rover active_rover;
	bool swap_main_and_pip <- false;
	bool pip_overhead_mode <- false;

	init {
		// Create colorful 3D landmarks around the arena so the 3D chase camera has rich spatial depth cues.
		list<point> spots <- [{24, 24}, {96, 24}, {96, 96}, {24, 96}, {60, 28}, {92, 60}, {60, 92}, {28, 60}];
		list<rgb> palette <- [#steelblue, #coral, #mediumseagreen, #goldenrod, #mediumpurple, #teal, #tomato, #cornflowerblue];
		loop i from: 0 to: length(spots) - 1 {
			create landmark(location: spots[i], col: palette[i], height: 12.0 + (i mod 3) * 7.0);
		}
		create rover(location: {60, 60}) {
			active_rover <- self;
		}
	}

	action toggle_swap() {
		swap_main_and_pip <- !swap_main_and_pip;
	}

	action toggle_pip_angle() {
		pip_overhead_mode <- !pip_overhead_mode;
	}
}

species landmark {
	rgb col <- #steelblue;
	float height <- 16.0;

	aspect three_d {
		draw box(8, 8, height) at: {location.x, location.y, 0} color: col;
	}
}

species rover skills: [moving] {
	list<point> waypoints <- [{24, 42}, {78, 22}, {102, 74}, {48, 102}];
	int wp_idx <- 0;

	reflex patrol {
		point goal <- waypoints[wp_idx];
		do goto(target: goal, speed: 1.1);
		if location distance_to goal < 2.0 {
			wp_idx <- (wp_idx + 1) mod length(waypoints);
		}
	}

	aspect three_d {
		// Simple glTF vehicle from the shared Visualization includes so the chase camera follows an actual 3D vehicle.
		draw gltf_file("../../includes/cars/suv.glb") size: 7.5 at: location rotate: heading color: #crimson;
	}
}

experiment "Mini-Map & Picture-in-Picture" mode: gui autorun: true {
	float minimum_cycle_duration <- 0.03;

	output synchronized: true {
		layout #split parameters: false consoles: false;

		display "3D Scene + Picture-in-Picture" renderer: 3d background: rgb(232, 238, 246)
			camera: (swap_main_and_pip ? "rover_cam" : "overview") axes: false {

			// Main orbitable camera
			camera "overview" location: {60.0, 178.0, 96.0} target: {60.0, 60.0, 4.0};

			// Dynamic secondary camera tracking behind and slightly above the patrolling rover
			camera "rover_cam" dynamic: true
				location: (active_rover != nil)
					? {active_rover.location.x - 18.0 * cos(active_rover.heading),
						active_rover.location.y - 18.0 * sin(active_rover.heading), 8.5}
					: {60.0, 90.0, 15.0}
				target: (active_rover != nil)
					? {active_rover.location.x + 10.0 * cos(active_rover.heading),
						active_rover.location.y + 10.0 * sin(active_rover.heading), 3.0}
					: {60.0, 60.0, 3.0};

			// Overhead camera option for the 3D PiP inset
			camera "overhead_cam" location: {60.0, 60.1, 165.0} target: {60.0, 60.0, 0.0};

			light #ambient intensity: rgb(188, 206, 228) ground: rgb(138, 130, 118);
			light #default kind: #direction intensity: rgb(255, 248, 235) direction: {0.45, 0.55, -0.9} shadow: true;
			effects shadows: true ao: 0.55 specular: true outlines: rgb(32, 40, 52, 180);

			graphics "ground" refresh: false {
				draw square(120) at: {60, 60, -0.1} color: rgb(216, 222, 228) border: rgb(130, 144, 162);
				// Dashed patrol loop on the ground
				draw polygon([{24, 42}, {78, 22}, {102, 74}, {48, 102}]).contour
					color: rgb(90, 112, 140) width: 2.0 line_style: #dashed;
			}
			species landmark aspect: three_d refresh: false;
			species rover aspect: three_d;

			// 1. Live 3D GPU Picture-in-Picture overlay (`camera:` facet).
			//    Renders the named 3D camera inside this screen rectangle, then composites draw/UI items on top.
			overlay "3D Picture-in-Picture"
				camera: (swap_main_and_pip ? "overview" : (pip_overhead_mode ? "overhead_cam" : "rover_cam"))
				position: {-364, 16} size: {348, 228}
				border: rgb(72, 96, 132, 235) rounded: true {
				draw (swap_main_and_pip ? "Overview Cam" : (pip_overhead_mode ? "3D Overhead Cam" : "3D Rover Chase Cam"))
					at: {12, 12} anchor: #top_left color: rgb(22, 32, 48) font: font("Helvetica", 12, #bold);

				ui_button (pip_overhead_mode ? "Chase" : "Top") action: toggle_pip_angle
					at: {-152, 10} size: {66, 24} background: rgb(248, 250, 253, 225)
					color: rgb(24, 34, 48) border: #teal accent: #teal font: font("Helvetica", 11, #bold);

				ui_button "Swap" action: toggle_swap
					at: {-78, 10} size: {66, 24} background: rgb(248, 250, 253, 225)
					color: rgb(24, 34, 48) border: #steelblue accent: #steelblue font: font("Helvetica", 11, #bold);
			}

			// 2. 2D Schematic Radar Mini-Map (`coordinates: #screen` + `referential: #world`).
			//    Drawings inside use world units (0..120) and fit uniformly into the movable/resizable card!
			overlay "2D Schematic Radar" coordinates: #screen referential: #world
				position: {16, 16} size: {196, 196}
				background: rgb(18, 26, 38, 218) border: rgb(96, 132, 178, 220) rounded: true {
				draw polygon([{24, 42}, {78, 22}, {102, 74}, {48, 102}]).contour
					color: rgb(100, 140, 185) width: 1.5;
				ask landmark {
					draw square(7) at: location color: col;
				}
				if active_rover != nil {
					draw circle(4.5) at: active_rover.location color: #crimson border: #white;
					draw line([active_rover.location,
						{active_rover.location.x + 14.0 * cos(active_rover.heading),
							active_rover.location.y + 14.0 * sin(active_rover.heading)}])
						color: #gold width: 2.5;
				}
			}
		}
	}
}
