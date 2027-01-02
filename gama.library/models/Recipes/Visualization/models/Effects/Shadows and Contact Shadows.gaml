/**
* Name: Shadows and Contact Shadows
* Author: Alexis Drogoul
* Description: Demonstrates real-time shadow mapping (`effects shadows: true;`) together with per-light shadow
*   casting (`light ... shadow: true shadow_bias: ...;`), per-geometry `cast_shadow:`, and automatic screen-space
*   contact shadows that ground small agents onto roads and rooftops. Use the overlay controls to rotate the sun,
*   toggle a second shadow-casting spotlight, adjust shadow bias, or animate a sun sweep across the city.
* Tags: 3d, effects, shadows, light, shadow_bias, cast_shadow, building, visualization, overlay
*/
model ShadowsAndContactShadows

import "../Elevation/Building Elevation.gaml"

global {
	bool use_shadows <- true;
	bool animate_sun <- true;
	float sun_azimuth <- 40.0;
	float sun_elevation <- 42.0;
	float shadow_bias_val <- 0.001;
	bool spot_light_on <- false;
	bool people_cast_shadow <- true;

	init {
		loop i from: 0 to: 4 {
			create floating_marker (location: {220.0 + i * 110.0, 480.0 + (i mod 2) * 90.0, 120.0});
		}
	}

	reflex move_sun when: animate_sun {
		sun_azimuth <- (sun_azimuth + 0.8) mod 360.0;
	}

	point current_sun_dir() {
		float el <- max(10.0, sun_elevation);
		return {cos(sun_azimuth) * cos(el), sin(sun_azimuth) * cos(el), -sin(el)};
	}
}

species floating_marker {
	aspect default {
		// Floating golden spheres demonstrate cast_shadow: toggling on and off.
		draw sphere(12) color: #gold cast_shadow: people_cast_shadow;
	}
}

experiment "Shadows & Contact Shadows" mode: gui autorun: true {
	float minimum_cycle_duration <- 0.03;

	output synchronized: false {
		layout #split parameters: false consoles: false;

		display "Real-Time Shadows" renderer: 3d background: rgb(232, 238, 245) axes: false {
			camera #default location: {1220.0, 50.0, 680.0} target: {430.0, 495.0, 20.0};
			light #ambient intensity: rgb(165, 185, 210) ground: rgb(125, 110, 95);
			light #default kind: #direction intensity: rgb(255, 248, 232) direction: current_sun_dir()
				shadow: true shadow_bias: shadow_bias_val dynamic: true;
			light "city_spot" kind: #spot active: spot_light_on
				location: {430.0 + 340.0 * cos(sun_azimuth + 120.0), 495.0 + 340.0 * sin(sun_azimuth + 120.0), 280.0}
				direction: {-cos(sun_azimuth + 120.0), -sin(sun_azimuth + 120.0), -0.85}
				angle: 48.0 intensity: rgb(255, 200, 130) shadow: true shadow_bias: shadow_bias_val show: spot_light_on dynamic: true;

			effects dynamic: true shadows: use_shadows specular: true tonemap: true;

			graphics "ground" refresh: false {
				draw world.shape at: {world.shape.width / 2, world.shape.height / 2, -0.5} color: rgb(212, 216, 220);
			}
			species building aspect: base refresh: false;
			species road aspect: base refresh: false;
			species people refresh: true;
			species floating_marker refresh: true;

			overlay position: {16, 16} size: {260, 315}
				background: rgb(248, 250, 253, 220) border: rgb(180, 192, 208, 230) rounded: true {
				draw "Shadows & Contact Shadows" at: {14, 12} anchor: #top_left
					font: font("Helvetica", 14, #bold) color: rgb(25, 35, 50);
				ui_switch "Enable Shadows" var: use_shadows at: {14, 42} size: {232, 26} accent: #teal;
				ui_switch "Animate Sun Sweep" var: animate_sun at: {14, 74} size: {232, 26} accent: #goldenrod;
				ui_slider "Sun azimuth" var: sun_azimuth min: 0.0 max: 360.0 step: 5.0 continuous: true
					at: {14, 106} size: {232, 40} accent: #goldenrod;
				ui_slider "Sun elevation" var: sun_elevation min: 10.0 max: 85.0 step: 2.0 continuous: true
					at: {14, 150} size: {232, 40} accent: #goldenrod;
				ui_slider "Shadow bias" var: shadow_bias_val min: 0.0 max: 0.01 step: 0.0005 continuous: true
					at: {14, 194} size: {232, 40} accent: #steelblue;
				ui_switch "Second Shadow Spotlight" var: spot_light_on at: {14, 240} size: {232, 26} accent: #orange;
				ui_switch "Markers cast_shadow:" var: people_cast_shadow at: {14, 272} size: {232, 26} accent: #purple;
			}
		}
	}
}
