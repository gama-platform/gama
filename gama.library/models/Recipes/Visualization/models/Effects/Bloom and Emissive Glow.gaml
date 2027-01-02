/**
* Name: Bloom and Emissive Glow
* Author: Alexis Drogoul
* Description: Demonstrates HDR emissive geometry (`draw ... glow: ...;`) combined with Dual-Kawase bloom
*   (`effects bloom: ...;`), ACES filmic tone mapping (`effects tonemap: true;`), and `camera exposure:`.
*   Streetlights and moving night commuters emit light that blooms softly across the dark city skyline without
*   harsh color clipping when tone mapping is active.
* Tags: 3d, effects, bloom, glow, tonemap, exposure, hdr, night, visualization, overlay
*/
model BloomAndEmissiveGlow

import "../Elevation/Building Elevation.gaml"

global {
	bool use_bloom <- true;
	float bloom_intensity <- 1.1;
	float glow_power <- 3.2;
	bool use_tonemap <- true;
	float cam_exposure <- 1.15;
	bool use_fog <- true;

	init {
		ask building {
			color <- (type = "Industrial") ? rgb(40, 58, 92) : rgb(52, 58, 72);
		}
		ask road {
			color <- rgb(30, 38, 54);
		}
		loop b over: 24 among building {
			create neon_beacon (
				location::(b.location + {0, 0, b.height + 5}),
				color::one_of([#gold, #cyan, #deeppink, #springgreen, #orange]))
			;
		}
	}
}

species neon_beacon {
	rgb color <- #cyan;

	aspect default {
		draw sphere(4.5) color: color glow: glow_power cast_shadow: false;
	}
}

experiment "Bloom & Emissive Glow" mode: gui autorun: true {
	float minimum_cycle_duration <- 0.03;

	output synchronized: false {
		layout #split parameters: false consoles: false;

		display "Night Bloom City" renderer: opengl4 background: rgb(10, 14, 24) axes: false {
			camera #default location: {1220.0, 50.0, 620.0} target: {430.0, 495.0, 30.0} exposure: cam_exposure;
			light #ambient intensity: rgb(42, 56, 92) ground: rgb(18, 18, 28);
			light #default kind: #direction intensity: rgb(95, 120, 185) direction: {0.5, 0.4, -1.0} shadow: true;

			effects dynamic: true
				bloom: (use_bloom ? bloom_intensity : 0.0)
				tonemap: use_tonemap
				fog: (rgb(12, 18, 32)::(use_fog ? 0.55 : 0.0))
				shadows: true
				specular: true
				vignette: 0.4;

			graphics "ground" refresh: false {
				draw world.shape at: {world.shape.width / 2, world.shape.height / 2, -0.5} color: rgb(22, 26, 38);
			}
			species building aspect: base refresh: false;
			species road aspect: base refresh: false;
			species people refresh: true {
				draw sphere(3.2) color: color glow: (glow_power * 0.65);
			}
			species neon_beacon refresh: true;

			overlay position: {16, 16} size: {260, 290}
				background: rgb(22, 28, 44, 215) border: rgb(90, 130, 190, 200) rounded: true {
				draw "Bloom, Glow & HDR Tonemap" at: {14, 12} anchor: #top_left
					font: font("Helvetica", 13, #bold) color: #white;
				ui_switch "Enable Bloom" var: use_bloom at: {14, 42} size: {232, 26}
					color: #white accent: #orange;
				ui_slider "Bloom intensity" var: bloom_intensity min: 0.0 max: 4.0 step: 0.05 continuous: true
					active: use_bloom at: {14, 72} size: {232, 40} color: #white accent: #orange;
				ui_slider "Emissive glow:" var: glow_power min: 0.0 max: 8.0 step: 0.2 continuous: true
					at: {14, 118} size: {232, 40} color: #white accent: #gold;
				ui_switch "ACES Tone Mapping" var: use_tonemap at: {14, 164} size: {232, 26}
					color: #white accent: #cyan;
				ui_slider "Camera exposure" var: cam_exposure min: 0.2 max: 4.0 step: 0.05 continuous: true
					at: {14, 194} size: {232, 40} color: #white accent: #cyan;
				ui_switch "Night Atmospheric Fog" var: use_fog at: {14, 242} size: {232, 26}
					color: #white accent: #steelblue;
			}
		}
	}
}
