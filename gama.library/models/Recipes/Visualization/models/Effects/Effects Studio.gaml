/**
* Name: Effects Studio
* Author: Alexis Drogoul
* Description: Interactive all-in-one playground for OpenGL visual effects, camera optics, lighting, and scene
*   rotation built on top of the Building Elevation urban scene. Use the left overlay panel to apply curated
*   visual presets or toggle and tune every `effects` facet in real time (`shadows`, `ao`, `bloom`, `oit`,
*   `specular`, `outlines`, `fog`, `tonemap`, `toon`, `rim`, `vignette`). Use the right overlay panel to control
*   `light` (hemisphere sky/ground ambient, sun azimuth/elevation, roving spotlight), `camera` (`exposure`, `dof`),
*   and continuous world `rotation`. You can also orbit and zoom freely with the mouse at any time.
* Tags: 3d, effects, shadows, ao, bloom, oit, specular, outlines, fog, tonemap, toon, rim, vignette, dof, exposure, hemisphere, light, camera, rotation, overlay, ui_slider, ui_switch, ui_button
*/
model EffectsStudio

import "../Elevation/Building Elevation.gaml"

global {
	// --- Curated visual effects state ---
	bool use_shadows <- true;
	bool use_ao <- true;
	float ao_strength <- 0.65;
	bool use_bloom <- true;
	float bloom_strength <- 0.55;
	bool use_oit <- true;
	bool use_specular <- true;
	bool use_outlines <- false;
	rgb outline_col <- rgb(30, 30, 30);
	bool use_fog <- false;
	float fog_density <- 0.55;
	rgb fog_col <- rgb(228, 236, 245);
	bool use_tonemap <- true;
	bool use_toon <- false;
	int toon_bands <- 4;
	bool use_rim <- false;
	float rim_strength <- 0.45;
	rgb rim_col <- rgb(255, 240, 210);
	bool use_vignette <- false;
	float vignette_strength <- 0.35;

	// --- Camera optics ---
	float cam_exposure <- 1.05;
	bool use_dof <- false;
	float dof_strength <- 1.4;

	// --- Lighting & atmosphere ---
	rgb bg_color <- rgb(232, 238, 245);
	bool use_hemisphere <- true;
	rgb sky_ambient <- rgb(185, 205, 230);
	rgb ground_ambient <- rgb(135, 118, 98);
	float sun_azimuth <- 45.0;
	float sun_elevation <- 52.0;
	rgb sun_color <- rgb(255, 248, 232);
	bool use_spot <- false;

	// --- Scene rotation & motion ---
	bool auto_rotate <- false;
	float rot_speed <- 0.6;
	string active_preset <- "Architectural";

	init {
		// Add glowing rooftop beacons and translucent glass domes so bloom and OIT are immediately visible.
		loop b over: 12 among building {
			create rooftop_beacon (location:(b.location + {0, 0, b.height + 4}),
				color:one_of([#gold, #cyan, #coral, #deepskyblue]));
		}
		loop b over: 6 among industrial_buildings {
			create glass_dome (location:(b.location + {0, 0, b.height * 0.5}),
				radius:(22.0 + rnd(18.0)),
				color:one_of([rgb(60, 180, 255, 105), rgb(255, 130, 70, 105), rgb(110, 235, 175, 105)]));
		}
	}

	point sun_direction() {
		float az <- sun_azimuth;
		float el <- max(8.0, sun_elevation);
		return {cos(az) * cos(el), sin(az) * cos(el), -sin(el)};
	}

	action preset_architectural() {
		active_preset <- "Architectural";
		bg_color <- rgb(235, 240, 246);
		use_shadows <- true;
		use_ao <- true; ao_strength <- 0.65;
		use_bloom <- false; bloom_strength <- 0.4;
		use_oit <- true;
		use_specular <- true;
		use_outlines <- true; outline_col <- rgb(30, 35, 42);
		use_fog <- true; fog_density <- 0.35; fog_col <- bg_color;
		use_tonemap <- true;
		use_toon <- false; toon_bands <- 4;
		use_rim <- false; rim_strength <- 0.35;
		use_vignette <- false; vignette_strength <- 0.25;
		cam_exposure <- 1.05;
		use_dof <- false; dof_strength <- 0.5;
		use_hemisphere <- true;
		sky_ambient <- rgb(190, 210, 235);
		ground_ambient <- rgb(140, 125, 108);
		sun_azimuth <- 45.0; sun_elevation <- 52.0; sun_color <- rgb(255, 248, 235);
		use_spot <- false;
	}

	action preset_cinematic_dusk() {
		active_preset <- "Cinematic Dusk";
		bg_color <- rgb(42, 52, 74);
		use_shadows <- true;
		use_ao <- true; ao_strength <- 0.75;
		use_bloom <- true; bloom_strength <- 0.85;
		use_oit <- true;
		use_specular <- true;
		use_outlines <- false;
		use_fog <- true; fog_density <- 0.75; fog_col <- rgb(64, 72, 98);
		use_tonemap <- true;
		use_toon <- false;
		use_rim <- true; rim_strength <- 0.55; rim_col <- rgb(255, 195, 130);
		use_vignette <- true; vignette_strength <- 0.45;
		cam_exposure <- 1.15;
		use_dof <- true; dof_strength <- 0.55;
		use_hemisphere <- true;
		sky_ambient <- rgb(110, 130, 175);
		ground_ambient <- rgb(65, 48, 42);
		sun_azimuth <- 215.0; sun_elevation <- 18.0; sun_color <- rgb(255, 170, 95);
		use_spot <- true;
	}

	action preset_toon_blueprint() {
		active_preset <- "Toon Illustration";
		bg_color <- rgb(246, 244, 236);
		use_shadows <- true;
		use_ao <- false;
		use_bloom <- false;
		use_oit <- true;
		use_specular <- true;
		use_outlines <- true; outline_col <- rgb(24, 30, 40);
		use_fog <- false;
		use_tonemap <- false;
		use_toon <- true; toon_bands <- 3;
		use_rim <- true; rim_strength <- 0.35; rim_col <- #white;
		use_vignette <- false;
		cam_exposure <- 1.0;
		use_dof <- false;
		use_hemisphere <- true;
		sky_ambient <- rgb(195, 210, 225);
		ground_ambient <- rgb(150, 140, 125);
		sun_azimuth <- 55.0; sun_elevation <- 48.0; sun_color <- rgb(255, 250, 240);
		use_spot <- false;
	}

	action preset_neon_night() {
		active_preset <- "Neon Night";
		bg_color <- rgb(12, 16, 28);
		use_shadows <- true;
		use_ao <- true; ao_strength <- 0.7;
		use_bloom <- true; bloom_strength <- 1.35;
		use_oit <- true;
		use_specular <- true;
		use_outlines <- false;
		use_fog <- true; fog_density <- 0.65; fog_col <- rgb(16, 22, 40);
		use_tonemap <- true;
		use_toon <- false;
		use_rim <- true; rim_strength <- 0.65; rim_col <- rgb(90, 210, 255);
		use_vignette <- true; vignette_strength <- 0.55;
		cam_exposure <- 1.1;
		use_dof <- false;
		use_hemisphere <- true;
		sky_ambient <- rgb(45, 65, 110);
		ground_ambient <- rgb(20, 20, 32);
		sun_azimuth <- 120.0; sun_elevation <- 35.0; sun_color <- rgb(110, 145, 220);
		use_spot <- true;
	}

	action preset_tilt_shift() {
		active_preset <- "Tilt-Shift Diorama";
		bg_color <- rgb(224, 236, 246);
		use_shadows <- true;
		use_ao <- true; ao_strength <- 0.75;
		use_bloom <- true; bloom_strength <- 0.3;
		use_oit <- true;
		use_specular <- true;
		use_outlines <- false;
		use_fog <- true; fog_density <- 0.3; fog_col <- bg_color;
		use_tonemap <- true;
		use_toon <- false;
		use_rim <- false;
		use_vignette <- true; vignette_strength <- 0.35;
		cam_exposure <- 1.1;
		use_dof <- true; dof_strength <- 1.6;
		use_hemisphere <- true;
		sky_ambient <- rgb(195, 215, 238);
		ground_ambient <- rgb(145, 128, 105);
		sun_azimuth <- 35.0; sun_elevation <- 58.0; sun_color <- rgb(255, 248, 228);
		use_spot <- false;
	}

	action reset_all() {
		active_preset <- "Default Clean";
		bg_color <- rgb(235, 240, 246);
		use_shadows <- false;
		use_ao <- false; ao_strength <- 0.65;
		use_bloom <- false; bloom_strength <- 0.5;
		use_oit <- false;
		use_specular <- false;
		use_outlines <- false; outline_col <- rgb(30, 30, 30);
		use_fog <- false; fog_density <- 0.5; fog_col <- bg_color;
		use_tonemap <- false;
		use_toon <- false; toon_bands <- 4;
		use_rim <- false; rim_strength <- 0.45; rim_col <- #white;
		use_vignette <- false; vignette_strength <- 0.35;
		cam_exposure <- 1.0;
		use_dof <- false; dof_strength <- 0.5;
		use_hemisphere <- false;
		sky_ambient <- rgb(180, 180, 180);
		ground_ambient <- rgb(135, 118, 98);
		sun_azimuth <- 45.0; sun_elevation <- 52.0; sun_color <- rgb(200, 200, 200);
		use_spot <- false;
		auto_rotate <- false;
	}
}

species rooftop_beacon {
	rgb color <- #gold;

	aspect default {
		draw sphere(5.0) color: color glow: (use_bloom ? 2.8 : 0.0) cast_shadow: false;
	}
}

species glass_dome {
	float radius <- 26.0;
	rgb color <- rgb(60, 180, 255, 105);

	aspect default {
		draw sphere(radius) color: color cast_shadow: false;
	}
}

experiment "Effects Studio" mode: gui autorun: true {
	float minimum_cycle_duration <- 0.03;

	output synchronized: false {
		layout #split parameters: false consoles: false;

		display "Effects Studio" renderer: 3d background: bg_color axes: false {
			camera #default location: {1220.0, 40.0, 680.0} target: {430.0, 495.0, 25.0}
				exposure: cam_exposure dof: (use_dof ? dof_strength : 0.0);
			rotation angle: (auto_rotate ? rot_speed : 0.0) axis: {0, 0, 1} dynamic: true;

			light #ambient intensity: sky_ambient ground: (use_hemisphere ? ground_ambient : nil) dynamic: true;
			light #default kind: #direction intensity: sun_color direction: sun_direction() shadow: true dynamic: true;
			light "roving_spot" kind: #spot active: use_spot
				location: {430.0 + 360.0 * cos(cycle * 2.0), 495.0 + 360.0 * sin(cycle * 2.0), 260.0}
				direction: {-cos(cycle * 2.0), -sin(cycle * 2.0), -0.9}
				angle: 42.0 intensity: rgb(255, 220, 140) shadow: true show: use_spot dynamic: true;

			effects dynamic: true
				shadows: use_shadows
				ao: (use_ao ? ao_strength : 0.0)
				bloom: (use_bloom ? bloom_strength : 0.0)
				oit: use_oit
				specular: use_specular
				outlines: (use_outlines ? outline_col : rgb(0, 0, 0, 0))
				fog: (fog_col::(use_fog ? fog_density : 0.0))
				tonemap: use_tonemap
				toon: (use_toon ? toon_bands : 0)
				rim: (rim_col::(use_rim ? rim_strength : 0.0))
				vignette: (use_vignette ? vignette_strength : 0.0);

			graphics "ground" refresh: false {
				draw world.shape at: {world.shape.width / 2, world.shape.height / 2, -0.5} color: rgb(206, 212, 218);
			}
			species building aspect: base refresh: false;
			species road aspect: base refresh: false;
			species people refresh: true;
			species rooftop_beacon refresh: true;
			species glass_dome refresh: true;

			// Left overlay: Presets & Effects toggles / sliders
			overlay position: {14, 14} size: {262, 650}
				background: rgb(248, 250, 253, 218) border: rgb(180, 192, 208, 230) rounded: true {
				draw ("Effects Studio — " + active_preset) at: {12, 12} anchor: #top_left
					font: font("Helvetica", 13, #bold) color: rgb(25, 35, 50);

				// Curated preset buttons (2 columns x 3 rows)
				ui_button "Arch." at: {12, 34} size: {116, 24} accent: #teal action: preset_architectural;
				ui_button "Dusk" at: {134, 34} size: {116, 24} accent: #orange action: preset_cinematic_dusk;
				ui_button "Toon" at: {12, 62} size: {116, 24} accent: #steelblue action: preset_toon_blueprint;
				ui_button "Neon" at: {134, 62} size: {116, 24} accent: #purple action: preset_neon_night;
				ui_button "Tilt-Shift" at: {12, 90} size: {116, 24} accent: #seagreen action: preset_tilt_shift;
				ui_button "Reset" at: {134, 90} size: {116, 24} accent: #gray action: reset_all;

				ui_switch "Shadows + Contact" var: use_shadows at: {12, 124} size: {238, 24} accent: #teal;
				ui_switch "Specular Highlights" var: use_specular at: {12, 152} size: {238, 24} accent: #teal;
				ui_switch "Order-Indep. Transp. (OIT)" var: use_oit at: {12, 180} size: {238, 24} accent: #teal;
				ui_switch "HDR Tone Mapping (ACES)" var: use_tonemap at: {12, 208} size: {238, 24} accent: #teal;
				ui_switch "Adaptive Outlines" var: use_outlines at: {12, 236} size: {238, 24} accent: #teal;

				ui_switch "Ambient Occlusion (SSAO)" var: use_ao at: {12, 266} size: {238, 24} accent: #teal;
				ui_slider "AO intensity" var: ao_strength min: 0.0 max: 2.0 step: 0.05 continuous: true
					active: use_ao at: {12, 292} size: {238, 36} accent: #teal;

				ui_switch "Bloom / Glow" var: use_bloom at: {12, 332} size: {238, 24} accent: #orange;
				ui_slider "Bloom intensity" var: bloom_strength min: 0.0 max: 4.0 step: 0.05 continuous: true
					active: use_bloom at: {12, 358} size: {238, 36} accent: #orange;

				ui_switch "Atmospheric Fog" var: use_fog at: {12, 398} size: {238, 24} accent: #steelblue;
				ui_slider "Fog density" var: fog_density min: 0.0 max: 4.0 step: 0.05 continuous: true
					active: use_fog at: {12, 424} size: {238, 36} accent: #steelblue;

				ui_switch "Toon Shading" var: use_toon at: {12, 464} size: {238, 24} accent: #purple;
				ui_slider "Toon bands" var: toon_bands min: 2 max: 12 step: 1 continuous: true
					active: use_toon at: {12, 490} size: {238, 36} accent: #purple;

				ui_switch "Rim Highlight" var: use_rim at: {12, 530} size: {238, 24} accent: #goldenrod;
				ui_slider "Rim intensity" var: rim_strength min: 0.0 max: 4.0 step: 0.05 continuous: true
					active: use_rim at: {12, 556} size: {238, 36} accent: #goldenrod;

				ui_switch "Vignette" var: use_vignette at: {12, 596} size: {238, 24} accent: #dimgray;
				ui_slider "Vignette" var: vignette_strength min: 0.0 max: 2.0 step: 0.05 continuous: true
					active: use_vignette at: {12, 620} size: {238, 24} accent: #dimgray;
			}

			// Right overlay: Light, Camera Optics, and Rotation controls
			overlay position: {-260, 14} size: {246, 370}
				background: rgb(248, 250, 253, 218) border: rgb(180, 192, 208, 230) rounded: true {
				draw "Light, Camera & Rotation" at: {12, 12} anchor: #top_left
					font: font("Helvetica", 13, #bold) color: rgb(25, 35, 50);

				ui_switch "Hemisphere Ambient" var: use_hemisphere at: {12, 36} size: {222, 24} accent: #steelblue;
				ui_switch "Roving Spotlight" var: use_spot at: {12, 64} size: {222, 24} accent: #orange;
				ui_slider "Sun azimuth" var: sun_azimuth min: 0.0 max: 360.0 step: 5.0 continuous: true
					at: {12, 92} size: {222, 38} accent: #goldenrod;
				ui_slider "Sun elevation" var: sun_elevation min: 10.0 max: 85.0 step: 2.0 continuous: true
					at: {12, 134} size: {222, 38} accent: #goldenrod;

				ui_slider "Camera exposure" var: cam_exposure min: 0.2 max: 4.0 step: 0.05 continuous: true
					at: {12, 180} size: {222, 38} accent: #teal;
				ui_switch "Depth of Field (Camera)" var: use_dof at: {12, 224} size: {222, 24} accent: #teal;
				ui_slider "DoF strength" var: dof_strength min: 0.0 max: 4.0 step: 0.05 continuous: true
					active: use_dof at: {12, 250} size: {222, 38} accent: #teal;

				ui_switch "Auto-rotate scene" var: auto_rotate at: {12, 296} size: {222, 24} accent: #seagreen;
				ui_slider "Rotation speed" var: rot_speed min: 0.1 max: 3.0 step: 0.1 continuous: true
					active: auto_rotate at: {12, 322} size: {222, 38} accent: #seagreen;
			}
		}
	}
}
