/**
* Name: Procedural City
* Author: Arnaud Grignard, Alexis Drogoul
* Description: Generates a procedural 3D city skyline on an urban street-block grid with downtown skyscraper
*   clustering, textured building facades, rooftop textures, parks, and avenues. Use the on-display HUD to
*   regenerate the skyline, change building density, toggle between textured facades and an architectural
*   white-maquette mode, switch lighting atmospheres (Daylight, Golden Dusk, Night Skyline), or auto-orbit
*   around the city.
* Tags: 3d, texture, light, procedural, city, generation, visualization, building, display, overlay, effects
*/
model procedural_city

global {
	int number_of_building min: 40 max: 500 <- 260;
	int width_and_height_of_environment min: 100 <- 500;

	geometry shape <- square(width_and_height_of_environment);

	file roof_texture <- file('../../images/building_texture/roof_top.jpg');
	list<image_file> textures <- [
		file('../../images/building_texture/texture1.jpg'),
		file('../../images/building_texture/texture2.jpg'),
		file('../../images/building_texture/texture3.jpg'),
		file('../../images/building_texture/texture4.jpg'),
		file('../../images/building_texture/texture5.jpg'),
		file('../../images/building_texture/texture6.jpg'),
		file('../../images/building_texture/texture7.jpg'),
		file('../../images/building_texture/texture8.jpg'),
		file('../../images/building_texture/texture9.jpg'),
		file('../../images/building_texture/texture10.jpg')
	];

	list<rgb> facade_tints const: true <- [
		rgb(235, 232, 226),
		rgb(214, 224, 236),
		rgb(228, 218, 204),
		rgb(198, 208, 220),
		rgb(240, 238, 234),
		rgb(206, 214, 224)
	];

	// --- On-display visual & generation controls ---
	bool use_textures <- true;
	bool auto_rotate <- true;
	string atmosphere <- "Daylight";

	rgb bg_col <- rgb(222, 234, 246);
	rgb ground_col <- rgb(186, 192, 198);
	rgb avenue_col <- rgb(82, 88, 98);
	rgb park_col <- rgb(138, 174, 132);
	rgb sky_amb <- rgb(185, 208, 234);
	rgb ground_amb <- rgb(132, 122, 108);
	rgb sun_col <- rgb(255, 248, 232);
	point sun_dir <- {0.48, 0.52, -0.82};
	float fog_density <- 0.35;
	rgb fog_col <- rgb(222, 234, 246);
	float bloom_strength <- 0.0;
	float cam_exposure <- 1.05;

	// HUD card palette
	rgb hud_bg <- rgb(248, 250, 253, 224);
	rgb hud_border <- rgb(176, 190, 208, 235);
	rgb hud_text <- rgb(24, 34, 48);
	rgb hud_subtext <- rgb(86, 100, 118);
	rgb hud_ctrl <- rgb(230, 237, 246, 200);
	rgb hud_accent <- rgb(24, 132, 142);

	init {
		do generate_city();
	}

	action generate_city() {
		ask Building { do die(); }
		float half_env <- width_and_height_of_environment / 2.0;
		float block_step <- 32.0;

		create Building number: number_of_building {
			// Place buildings on a clean urban block grid with avenues kept clear around the central axes
			float gx <- 26.0 + rnd(int((width_and_height_of_environment - 52.0) / block_step)) * block_step + rnd(-6.0, 6.0);
			float gy <- 26.0 + rnd(int((width_and_height_of_environment - 52.0) / block_step)) * block_step + rnd(-6.0, 6.0);
			if abs(gx - half_env) < 16.0 { gx <- gx + (gx < half_env ? -20.0 : 20.0); }
			if abs(gy - half_env) < 16.0 { gy <- gy + (gy < half_env ? -20.0 : 20.0); }
			location <- {max(18.0, min(width_and_height_of_environment - 18.0, gx)),
				max(18.0, min(width_and_height_of_environment - 18.0, gy)), 0.0};

			// Downtown skyline clustering: taller towers near the center, lower blocks toward the outskirts
			float dist_norm <- min(1.0, (location distance_to {half_env, half_env, 0.0}) / (half_env * 0.95));
			float core_factor <- max(0.18, 1.0 - dist_norm * dist_norm);
			width <- 12.0 + rnd(14.0);
			float length_y <- 12.0 + rnd(14.0);
			depth <- 12.0 + (core_factor * core_factor) * (35.0 + rnd(115.0)) + rnd(18.0);
			angle <- one_of([0, 90]);
			shape <- box(width, length_y, depth) rotated_by angle;
			texture <- textures[rnd(length(textures) - 1)];
			tint <- one_of(facade_tints);
			is_tower <- depth > 75.0;
		}
	}

	action set_daylight() {
		atmosphere <- "Daylight";
		bg_col <- rgb(222, 234, 246);
		ground_col <- rgb(186, 192, 198);
		avenue_col <- rgb(82, 88, 98);
		park_col <- rgb(138, 174, 132);
		sky_amb <- rgb(185, 208, 234);
		ground_amb <- rgb(132, 122, 108);
		sun_col <- rgb(255, 248, 232);
		sun_dir <- {0.48, 0.52, -0.82};
		fog_density <- 0.35;
		fog_col <- bg_col;
		bloom_strength <- 0.0;
		cam_exposure <- 1.05;
		hud_bg <- rgb(248, 250, 253, 224);
		hud_border <- rgb(176, 190, 208, 235);
		hud_text <- rgb(24, 34, 48);
		hud_subtext <- rgb(86, 100, 118);
		hud_ctrl <- rgb(230, 237, 246, 200);
		hud_accent <- rgb(24, 132, 142);
	}

	action set_golden_dusk() {
		atmosphere <- "Golden Dusk";
		bg_col <- rgb(232, 168, 122);
		ground_col <- rgb(146, 132, 124);
		avenue_col <- rgb(64, 62, 72);
		park_col <- rgb(104, 128, 96);
		sky_amb <- rgb(168, 142, 164);
		ground_amb <- rgb(92, 68, 56);
		sun_col <- rgb(255, 186, 112);
		sun_dir <- {0.82, 0.42, -0.38};
		fog_density <- 0.55;
		fog_col <- rgb(218, 166, 132);
		bloom_strength <- 0.45;
		cam_exposure <- 1.10;
		hud_bg <- rgb(28, 24, 34, 222);
		hud_border <- rgb(198, 142, 96, 220);
		hud_text <- rgb(248, 240, 232);
		hud_subtext <- rgb(196, 176, 162);
		hud_ctrl <- rgb(46, 38, 54, 205);
		hud_accent <- rgb(238, 152, 64);
	}

	action set_night_skyline() {
		atmosphere <- "Night Skyline";
		bg_col <- rgb(12, 18, 32);
		ground_col <- rgb(24, 30, 44);
		avenue_col <- rgb(16, 20, 30);
		park_col <- rgb(24, 52, 46);
		sky_amb <- rgb(46, 68, 114);
		ground_amb <- rgb(18, 22, 34);
		sun_col <- rgb(118, 154, 224);
		sun_dir <- {-0.45, 0.55, -0.70};
		fog_density <- 0.65;
		fog_col <- rgb(16, 24, 44);
		bloom_strength <- 1.25;
		cam_exposure <- 1.12;
		hud_bg <- rgb(18, 24, 40, 228);
		hud_border <- rgb(76, 128, 184, 220);
		hud_text <- rgb(236, 242, 252);
		hud_subtext <- rgb(156, 178, 208);
		hud_ctrl <- rgb(30, 42, 68, 205);
		hud_accent <- rgb(48, 204, 236);
	}
}

species Building {
	float width;
	float height;
	float depth;
	int angle;
	file texture;
	rgb tint <- #white;
	bool is_tower <- false;

	aspect base {
		draw shape color: tint;
	}

	aspect textured {
		if use_textures {
			draw shape texture: [roof_texture.path, texture.path] color: tint;
		} else {
			draw shape color: tint border: rgb(140, 148, 160);
		}
		if is_tower and atmosphere = "Night Skyline" {
			draw sphere(2.4) at: {location.x, location.y, depth + 2.5} color: #coral glow: 2.8 cast_shadow: false;
		}
	}
}

experiment "Procedural City" mode: gui autorun: true {
	float minimum_cycle_duration <- 0.03;

	output synchronized: false {
		layout #split parameters: false consoles: false toolbars: false tabs: false tray: false;

		display "City Skyline" renderer: 3d background: bg_col axes: false {
			camera #default location: {250.0, 760.0, 310.0} target: {250.0, 250.0, 35.0} lens: 42.0;
			rotation angle: (auto_rotate ? 0.35 : 0.0) axis: {0, 0, 1} dynamic: true;

			light #ambient intensity: sky_amb ground: ground_amb dynamic: true;
			light #default kind: #direction intensity: sun_col direction: sun_dir shadow: true dynamic: true;

			effects dynamic: true
				shadows: true
				ao: 0.65
				specular: 1.0
				bloom: bloom_strength
				outlines: (use_textures ? rgb(0, 0, 0, 0) : rgb(30, 36, 46, 200))
				fog: (fog_col::fog_density)
				tonemap: true
				vignette: 0.25;

			graphics "urban_ground" {
				draw square(width_and_height_of_environment) at: {250, 250, -0.5} color: ground_col;
				// Grand cross-city avenues and central plaza park
				draw rectangle(width_and_height_of_environment, 24) at: {250, 250, -0.2} color: avenue_col;
				draw rectangle(24, width_and_height_of_environment) at: {250, 250, -0.2} color: avenue_col;
				draw circle(22) at: {250, 250, 0.0} color: park_col border: avenue_col;
			}
			species Building aspect: textured;

			overlay "City Controls" position: {16, 16} size: {260, 286}
				background: hud_bg border: hud_border rounded: true {
				draw ("Procedural City — " + atmosphere) at: {14, 12} anchor: #top_left
					font: font("Helvetica", 13, #bold) color: hud_text;

				ui_button "Day" action: set_daylight
					at: {14, 38} size: {74, 24} background: hud_ctrl color: hud_text
					border: hud_accent accent: #teal font: font("Helvetica", 11, #bold);
				ui_button "Dusk" action: set_golden_dusk
					at: {93, 38} size: {74, 24} background: hud_ctrl color: hud_text
					border: hud_accent accent: #orange font: font("Helvetica", 11, #bold);
				ui_button "Night" action: set_night_skyline
					at: {172, 38} size: {74, 24} background: hud_ctrl color: hud_text
					border: hud_accent accent: #deepskyblue font: font("Helvetica", 11, #bold);

				ui_slider "Buildings" var: number_of_building min: 60 max: 450 step: 10 continuous: false
					at: {14, 72} size: {232, 40} background: hud_ctrl color: hud_text accent: hud_accent {
					do generate_city();
				}

				ui_button "Regenerate Skyline" action: generate_city
					at: {14, 120} size: {232, 28} background: hud_ctrl color: hud_text
					border: hud_accent accent: hud_accent font: font("Helvetica", 11, #bold);

				ui_switch "Textured Facades" var: use_textures
					at: {14, 158} size: {232, 26} background: hud_ctrl color: hud_text accent: hud_accent;

				ui_switch "Auto-orbit Skyline" var: auto_rotate
					at: {14, 190} size: {232, 26} background: hud_ctrl color: hud_text accent: hud_accent;

				draw "Drag to orbit/pan freely; scroll to zoom.\nSwitch textures off for maquette outlines."
					at: {14, 228} anchor: #top_left font: font("Helvetica", 10) color: hud_subtext;
			}
		}
	}
}
