/**
* Name: Ambient Occlusion (SSAO)
* Author: Alexis Drogoul
* Description: Demonstrates screen-space ambient occlusion (`effects ao: ...;`) on a dense urban landscape.
*   SSAO darkens narrow alleys, building bases, and concave corners where ambient light is naturally blocked,
*   dramatically improving 3D depth perception even without directional shadows. Adjust the intensity slider or
*   combine SSAO with shadows and hemisphere ambient lighting in real time.
* Tags: 3d, effects, ao, ssao, ambient_occlusion, building, visualization, overlay
*/
model AmbientOcclusionSSAO

import "../Elevation/Building Elevation.gaml"

global {
	bool use_ao <- true;
	float ao_intensity <- 0.75;
	bool use_shadows <- false;
	bool use_hemisphere <- true;
}

experiment "Ambient Occlusion (SSAO)" mode: gui autorun: true {
	float minimum_cycle_duration <- 0.04;

	output synchronized: false {
		layout #split parameters: false consoles: false;

		display "SSAO Urban Canyons" renderer: 3d background: rgb(238, 242, 246) axes: false {
			camera #default location: {1050.0, 120.0, 520.0} target: {430.0, 495.0, 35.0};
			light #ambient intensity: rgb(195, 210, 228) ground: (use_hemisphere ? rgb(145, 132, 118) : nil) dynamic: true;
			light #default kind: #direction intensity: rgb(225, 222, 215) direction: {0.4, 0.6, -1.0} shadow: true;

			effects dynamic: true
				ao: (use_ao ? ao_intensity : 0.0)
				shadows: use_shadows;

			graphics "ground" refresh: false {
				draw world.shape at: {world.shape.width / 2, world.shape.height / 2, -0.5} color: rgb(216, 220, 226);
			}
			species building aspect: base refresh: false;
			species road aspect: base refresh: false;
			species people refresh: true;

			overlay position: {16, 16} size: {260, 220}
				background: rgb(248, 250, 253, 222) border: rgb(180, 192, 208, 230) rounded: true {
				draw "Ambient Occlusion (SSAO)" at: {14, 12} anchor: #top_left
					font: font("Helvetica", 14, #bold) color: rgb(25, 35, 50);
				ui_switch "Enable SSAO" var: use_ao at: {14, 42} size: {232, 26} accent: #teal;
				ui_slider "AO intensity" var: ao_intensity min: 0.0 max: 2.0 step: 0.05 continuous: true
					active: use_ao at: {14, 74} size: {232, 42} accent: #teal;
				ui_switch "Combine with Shadows" var: use_shadows at: {14, 124} size: {232, 26} accent: #steelblue;
				ui_switch "Hemisphere Ambient" var: use_hemisphere at: {14, 156} size: {232, 26} accent: #goldenrod;
				draw "Look at building bases and narrow alleys." at: {14, 190} anchor: #top_left
					font: font("Helvetica", 11) color: rgb(85, 95, 110);
			}
		}
	}
}
