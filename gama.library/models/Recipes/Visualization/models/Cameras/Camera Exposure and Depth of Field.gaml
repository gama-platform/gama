/**
* Name: Camera Exposure and Depth of Field
* Author: Alexis Drogoul
* Description: Demonstrates the camera optics facets `exposure:` and `dof:` (tilt-shift / depth-of-field blur
*   focused on the camera's `target:` distance) on OpenGL displays. Adjust exposure, depth-of-field strength, and
*   ACES tone mapping in real time without locking interactive mouse navigation, or jump between curated camera
*   viewpoints.
* Tags: 3d, camera, exposure, dof, depth_of_field, tilt_shift, tonemap, building, visualization, overlay
*/
model CameraExposureAndDepthOfField

import "../Elevation/Building Elevation.gaml"

global {
	float cam_exposure <- 1.05;
	bool use_dof <- true;
	float dof_strength <- 1.0;
	bool use_tonemap <- true;
	string active_cam <- "diorama";

	action view_diorama() { active_cam <- "diorama"; }
	action view_street() { active_cam <- "street"; }
	action view_skyline() { active_cam <- "skyline"; }
}

experiment "Camera Exposure & Depth of Field" mode: gui autorun: true {
	float minimum_cycle_duration <- 0.04;

	output synchronized: false {
		layout #split parameters: false consoles: false;

		display "Camera Optics" renderer: opengl4 background: rgb(228, 236, 245) camera: active_cam axes: false {
			camera "diorama" location: {1150.0, 40.0, 560.0} target: {430.0, 495.0, 30.0} lens: 42.0
				exposure: cam_exposure dof: (use_dof ? dof_strength : 0.0);
			camera "street" location: {220.0, 260.0, 145.0} target: {490.0, 540.0, 35.0} lens: 50.0
				exposure: cam_exposure dof: (use_dof ? dof_strength : 0.0);
			camera "skyline" location: {-180.0, 520.0, 210.0} target: {460.0, 500.0, 45.0} lens: 35.0
				exposure: cam_exposure dof: (use_dof ? dof_strength : 0.0);

			light #ambient intensity: rgb(185, 205, 230) ground: rgb(135, 120, 102);
			light #default kind: #direction intensity: rgb(255, 248, 232) direction: {0.5, 0.4, -0.9} shadow: true;

			effects dynamic: true shadows: true ao: 0.6 specular: true tonemap: use_tonemap vignette: 0.3;

			graphics "ground" refresh: false {
				draw world.shape at: {world.shape.width / 2, world.shape.height / 2, -0.5} color: rgb(206, 212, 218);
			}
			species building aspect: base refresh: false;
			species road aspect: base refresh: false;
			species people refresh: true;

			overlay position: {16, 16} size: {260, 260}
				background: rgb(248, 250, 253, 222) border: rgb(180, 192, 208, 230) rounded: true {
				draw "Camera Exposure & DoF" at: {14, 12} anchor: #top_left
					font: font("Helvetica", 14, #bold) color: rgb(25, 35, 50);

				ui_button "Diorama" at: {14, 40} size: {74, 24} accent: #teal action: view_diorama;
				ui_button "Street" at: {93, 40} size: {74, 24} accent: #steelblue action: view_street;
				ui_button "Skyline" at: {172, 40} size: {74, 24} accent: #orange action: view_skyline;

				ui_slider "Camera exposure:" var: cam_exposure min: 0.2 max: 4.0 step: 0.05 continuous: true
					at: {14, 74} size: {232, 40} accent: #goldenrod;
				ui_switch "ACES Tone Mapping" var: use_tonemap at: {14, 120} size: {232, 24} accent: #steelblue;

				ui_switch "Depth of Field (dof:)" var: use_dof at: {14, 150} size: {232, 24} accent: #teal;
				ui_slider "DoF blur strength" var: dof_strength min: 0.0 max: 4.0 step: 0.05 continuous: true
					active: use_dof at: {14, 178} size: {232, 40} accent: #teal;

				draw "Focus tracks the camera target automatically." at: {14, 226}
					anchor: #top_left font: font("Helvetica", 11) color: rgb(80, 92, 108);
			}
		}
	}
}
