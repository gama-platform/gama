/**
* Name: Hemisphere Ambient Lighting
* Author: Alexis Drogoul
* Description: Demonstrates sky/ground hemisphere ambient lighting using `light #ambient intensity: <sky> ground: <ground>;`
*   on OpenGL displays. Upward-facing roofs receive the sky tint (`intensity:`), downward surfaces receive warm
*   earth bounce (`ground:`), and vertical walls blend smoothly between the two. Switch between Day, Golden Hour,
*   Overcast, Night, and Uniform Ambient presets in real time to see how hemisphere bounce enriches 3D volume.
* Tags: 3d, light, ambient, hemisphere, ground, sky, lighting, building, visualization, overlay
*/
model HemisphereAmbientLighting

import "../Elevation/Building Elevation.gaml"

global {
	bool use_hemisphere <- true;
	rgb sky_color <- rgb(185, 210, 240);
	rgb ground_color <- rgb(135, 114, 92);
	rgb sun_color <- rgb(255, 248, 232);
	rgb bg_color <- rgb(225, 236, 248);
	float sun_azimuth <- 45.0;
	float sun_elevation <- 48.0;
	string mood_name <- "Clear Day";

	point sun_dir() {
		float el <- max(8.0, sun_elevation);
		return {cos(sun_azimuth) * cos(el), sin(sun_azimuth) * cos(el), -sin(el)};
	}

	action preset_day() {
		mood_name <- "Clear Day";
		use_hemisphere <- true;
		bg_color <- rgb(225, 236, 248);
		sky_color <- rgb(185, 210, 240);
		ground_color <- rgb(135, 114, 92);
		sun_color <- rgb(255, 248, 232);
		sun_azimuth <- 45.0; sun_elevation <- 48.0;
	}

	action preset_sunset() {
		mood_name <- "Golden Hour";
		use_hemisphere <- true;
		bg_color <- rgb(242, 205, 175);
		sky_color <- rgb(155, 145, 195);
		ground_color <- rgb(170, 108, 72);
		sun_color <- rgb(255, 170, 95);
		sun_azimuth <- 215.0; sun_elevation <- 16.0;
	}

	action preset_overcast() {
		mood_name <- "Cool Overcast";
		use_hemisphere <- true;
		bg_color <- rgb(212, 218, 224);
		sky_color <- rgb(195, 205, 215);
		ground_color <- rgb(115, 118, 122);
		sun_color <- rgb(150, 155, 160);
		sun_azimuth <- 70.0; sun_elevation <- 65.0;
	}

	action preset_night() {
		mood_name <- "Moonlit Night";
		use_hemisphere <- true;
		bg_color <- rgb(18, 24, 42);
		sky_color <- rgb(60, 82, 130);
		ground_color <- rgb(22, 24, 34);
		sun_color <- rgb(125, 155, 225);
		sun_azimuth <- 135.0; sun_elevation <- 34.0;
	}
}

experiment "Hemisphere Ambient Lighting" mode: gui autorun: true {
	float minimum_cycle_duration <- 0.04;

	output synchronized: false {
		layout #split parameters: false consoles: false;

		display "Sky & Ground Ambient" renderer: 3d background: bg_color axes: false {
			camera #default location: {1180.0, 50.0, 640.0} target: {430.0, 495.0, 25.0};
			light #ambient intensity: sky_color ground: (use_hemisphere ? ground_color : nil) dynamic: true;
			light #default kind: #direction intensity: sun_color direction: sun_dir() shadow: true dynamic: true;

			effects shadows: true ao: 0.55 specular: true tonemap: true;

			graphics "ground" refresh: false {
				draw world.shape at: {world.shape.width / 2, world.shape.height / 2, -0.5} color: rgb(206, 210, 216);
			}
			species building aspect: base refresh: false;
			species road aspect: base refresh: false;
			species people refresh: true;

			overlay position: {16, 16} size: {260, 275}
				background: rgb(248, 250, 253, 222) border: rgb(180, 192, 208, 230) rounded: true {
				draw ("Hemisphere — " + mood_name) at: {14, 12} anchor: #top_left
					font: font("Helvetica", 13, #bold) color: rgb(25, 35, 50);

				ui_switch "Hemisphere ground: bounce" var: use_hemisphere at: {14, 40} size: {232, 26} accent: #teal;

				ui_button "Clear Day" at: {14, 74} size: {112, 24} accent: #steelblue action: preset_day;
				ui_button "Sunset" at: {134, 74} size: {112, 24} accent: #orange action: preset_sunset;
				ui_button "Overcast" at: {14, 102} size: {112, 24} accent: #gray action: preset_overcast;
				ui_button "Night" at: {134, 102} size: {112, 24} accent: #navy action: preset_night;

				ui_slider "Sun azimuth" var: sun_azimuth min: 0.0 max: 360.0 step: 5.0 continuous: true
					at: {14, 136} size: {232, 40} accent: #goldenrod;
				ui_slider "Sun elevation" var: sun_elevation min: 10.0 max: 85.0 step: 2.0 continuous: true
					at: {14, 180} size: {232, 40} accent: #goldenrod;

				draw "Toggle Hemisphere off to compare with\nflat uniform ambient light." at: {14, 228}
					anchor: #top_left font: font("Helvetica", 11) color: rgb(80, 92, 108);
			}
		}
	}
}
