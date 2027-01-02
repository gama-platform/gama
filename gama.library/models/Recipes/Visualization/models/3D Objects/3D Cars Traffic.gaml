/**
* Name: 3D Cars Traffic
* Author: Alexis Drogoul
* Description: Demonstrates loading and rendering multiple animated glTF 2.0 (.glb) 3D vehicle models
*   (sedan, SUV, delivery van, and city bus) moving along a GIS road network between 3D extruded buildings.
*   Each .glb vehicle is automatically converted from glTF Y-up space to GAMA Z-up space with its tires
*   resting directly on z = 0 (no manual vertical offset needed). A shared neutral-white body material in
*   each .glb allows every vehicle instance to be tinted individually via 'color:' while keeping tires dark,
*   cabin windows translucent (WBOIT), and headlights/taillights self-illuminated. Each .glb also embeds a
*   360-degree wheel-rotation animation controlled per agent via the 'animation:' facet of 'draw', so wheels
*   spin while driving and freeze automatically whenever a vehicle stops at an intersection.
*   On-display overlay UI controls let you switch live between four visual styles:
*     - Architect: white-card & timber urban maquette with adaptive ink outlines and SSAO
*     - Toon: 3-band cel-shaded comic illustration with bold ink outlines and white Fresnel rim
*     - Tilt-Shift: golden-hour miniature diorama with macro Depth of Field and low sun shadows
*     - Neon Night: nocturnal streets showcasing HDR bloom on vehicle headlights/taillights and cyan rim light
* Tags: 3d, gltf, glb, traffic, car, vehicle, animation, effects, toon, outlines, bloom, dof, overlay, ui_radio, ui_switch, ui_button, opengl4
*/
model Cars3DTraffic

global {
	shape_file buildings_shp <- shape_file("../../includes/building.shp", 0);
	shape_file roads_shp <- shape_file("../../includes/road.shp", 0);
	shape_file bounds_shp <- shape_file("../../includes/bounds.shp", 0);

	geometry shape <- envelope(bounds_shp);

	// Preload the 4 animated .glb vehicle archetypes once; OpenGL4 hardware-instances all vehicles sharing each file.
	list<gltf_file> vehicle_meshes const: true <- [
		gltf_file("../../includes/cars/sedan.glb"),
		gltf_file("../../includes/cars/suv.glb"),
		gltf_file("../../includes/cars/van.glb"),
		gltf_file("../../includes/cars/bus.glb")
	];
	list<string> vehicle_types const: true <- ["Sedan", "SUV", "Van", "Bus"];
	list<float> vehicle_lengths const: true <- [4.6, 4.9, 5.4, 10.9];
	list<float> vehicle_base_speeds const: true <- [3.4, 3.2, 2.8, 2.3];

	list<rgb> car_paints const: true <- [
		rgb(210, 42, 42),   // Crimson red
		rgb(38, 98, 196),   // Cobalt blue
		rgb(240, 242, 245), // Pearl white
		rgb(52, 58, 66),    // Graphite gray
		rgb(36, 128, 82),   // Racing green
		rgb(228, 164, 28),  // Amber gold
		rgb(198, 204, 212), // Silver metallic
		rgb(122, 52, 148)   // Plum
	];

	int nb_vehicles <- 90;
	bool animate_wheels <- true;
	float vehicle_scale <- 1.4;

	// --- On-display Visual Style radio bindings ---
	string active_style <- "Architect";
	string style_caption <- "Ink outlines + SSAO urban maquette";
	float style_intensity <- 1.0;
	bool style_architect <- true;
	bool style_toon <- false;
	bool style_tilt_shift <- false;
	bool style_neon_night <- false;

	// --- Dynamic scene palette (updated per style) ---
	rgb bg_color <- rgb(236, 240, 246);
	rgb ground_color <- rgb(228, 225, 218);
	rgb building_residential_color <- rgb(244, 242, 238);
	rgb building_industrial_color <- rgb(218, 206, 188);
	rgb building_border_color <- rgb(156, 154, 148);
	rgb road_asphalt_color <- rgb(158, 164, 172);
	rgb road_marking_color <- rgb(248, 248, 248);
	float road_marking_glow <- 0.0;

	// --- Dynamic lighting & camera optics ---
	bool use_hemisphere <- true;
	rgb sky_ambient <- rgb(192, 210, 232);
	rgb ground_ambient <- rgb(148, 138, 124);
	point sun_dir <- {0.45, 0.55, -0.85};
	rgb sun_color <- rgb(255, 249, 238);
	float cam_exposure <- 1.04;
	bool use_dof <- false;
	float dof_strength <- 0.80;

	// --- Dynamic OpenGL4 post-processing effects ---
	bool use_shadows <- true;
	bool use_ao <- true;
	float ao_strength <- 0.65;
	bool use_bloom <- false;
	float bloom_strength <- 0.45;
	bool use_oit <- true;
	bool use_specular <- true;
	bool use_outlines <- true;
	rgb outline_col <- rgb(32, 38, 48, 210);
	bool use_fog <- true;
	float fog_density <- 0.35;
	rgb fog_col <- rgb(236, 240, 246);
	bool use_tonemap <- true;
	bool use_toon <- false;
	int toon_bands <- 4;
	bool use_rim <- false;
	float rim_strength <- 0.45;
	rgb rim_col <- #white;
	bool use_vignette <- true;
	float vignette_strength <- 0.25;

	// --- Dynamic overlay HUD card styling ---
	rgb panel_bg <- rgb(248, 250, 253, 224);
	rgb panel_border <- rgb(182, 192, 206, 235);
	rgb panel_text <- rgb(24, 34, 48);
	rgb panel_subtext <- rgb(86, 98, 114);
	rgb control_bg <- rgb(232, 238, 246, 190);
	rgb style_accent <- rgb(24, 128, 138);

	graph road_network;
	list<point> destination_nodes;
	vehicle tracked_vehicle;
	int tracked_index <- 0;

	init {
		do apply_style_architect();
		create building(kind: string(read("NATURE")), height: 12.0 + rnd(26.0)) from: buildings_shp;
		create road from: roads_shp;
		road_network <- as_edge_graph(road);
		destination_nodes <- list<point>(road_network.vertices);

		create vehicle number: nb_vehicles;
		tracked_vehicle <- first(vehicle);
	}

	reflex keep_tracked_valid when: (tracked_vehicle = nil or dead(tracked_vehicle)) and !empty(vehicle) {
		tracked_index <- 0;
		tracked_vehicle <- first(vehicle);
	}

	action track_next_vehicle() {
		if (!empty(vehicle)) {
			tracked_index <- (tracked_index + 1) mod length(vehicle);
			tracked_vehicle <- vehicle[tracked_index];
		}
	}

	action set_light_overlay(rgb accent) {
		panel_bg <- rgb(248, 250, 253, 224);
		panel_border <- rgb(182, 192, 206, 235);
		panel_text <- rgb(24, 34, 48);
		panel_subtext <- rgb(86, 98, 114);
		control_bg <- rgb(232, 238, 246, 190);
		style_accent <- accent;
	}

	// Style 1: Architectural white-card & basswood urban scale maquette with technical ink outlines & SSAO
	action apply_style_architect() {
		active_style <- "Architect";
		style_caption <- "Ink outlines + SSAO urban maquette";
		style_architect <- true; style_toon <- false; style_tilt_shift <- false; style_neon_night <- false;

		bg_color <- rgb(236, 240, 246);
		ground_color <- rgb(228, 225, 218);
		building_residential_color <- rgb(244, 242, 238);
		building_industrial_color <- rgb(218, 206, 188);
		building_border_color <- rgb(156, 154, 148);
		road_asphalt_color <- rgb(158, 164, 172);
		road_marking_color <- rgb(248, 248, 248);
		road_marking_glow <- 0.0;

		use_hemisphere <- true;
		sky_ambient <- rgb(192, 210, 232);
		ground_ambient <- rgb(148, 138, 124);
		sun_dir <- {0.45, 0.55, -0.85};
		sun_color <- rgb(255, 249, 238);
		cam_exposure <- 1.04;
		use_dof <- false; dof_strength <- 0.80;

		use_shadows <- true;
		use_ao <- true; ao_strength <- 0.65;
		use_bloom <- false; bloom_strength <- 0.45;
		use_oit <- true;
		use_specular <- true;
		use_outlines <- true; outline_col <- rgb(32, 38, 48, 210);
		use_fog <- true; fog_density <- 0.35; fog_col <- bg_color;
		use_tonemap <- true;
		use_toon <- false; toon_bands <- 4;
		use_rim <- false; rim_strength <- 0.45; rim_col <- #white;
		use_vignette <- true; vignette_strength <- 0.22;

		do set_light_overlay(rgb(24, 128, 138));
	}

	// Style 2: 3-band cel-shaded comic / ligne-claire illustration
	action apply_style_toon() {
		active_style <- "Toon";
		style_caption <- "3-band cel shading + comic ink";
		style_architect <- false; style_toon <- true; style_tilt_shift <- false; style_neon_night <- false;

		bg_color <- rgb(248, 243, 228);
		ground_color <- rgb(214, 226, 198);
		building_residential_color <- rgb(244, 212, 176);
		building_industrial_color <- rgb(164, 198, 232);
		building_border_color <- rgb(42, 46, 56);
		road_asphalt_color <- rgb(68, 76, 94);
		road_marking_color <- rgb(255, 222, 68);
		road_marking_glow <- 0.0;

		use_hemisphere <- true;
		sky_ambient <- rgb(196, 208, 224);
		ground_ambient <- rgb(156, 146, 130);
		sun_dir <- {0.52, 0.48, -0.78};
		sun_color <- rgb(255, 252, 242);
		cam_exposure <- 1.0;
		use_dof <- false; dof_strength <- 0.80;

		use_shadows <- true;
		use_ao <- false; ao_strength <- 0.65;
		use_bloom <- false; bloom_strength <- 0.45;
		use_oit <- true;
		use_specular <- true;
		use_outlines <- true; outline_col <- rgb(20, 24, 34, 235);
		use_fog <- false; fog_density <- 0.35; fog_col <- bg_color;
		use_tonemap <- false;
		use_toon <- true; toon_bands <- 4;
		use_rim <- true; rim_strength <- 0.50; rim_col <- #white;
		use_vignette <- false; vignette_strength <- 0.25;

		do set_light_overlay(rgb(142, 68, 173));
	}

	// Style 3: Golden-hour miniature diorama with macro Tilt-Shift Depth of Field
	action apply_style_tilt_shift() {
		active_style <- "Tilt-Shift";
		style_caption <- "Macro DoF + golden-hour diorama";
		style_architect <- false; style_toon <- false; style_tilt_shift <- true; style_neon_night <- false;

		bg_color <- rgb(214, 226, 242);
		ground_color <- rgb(216, 214, 198);
		building_residential_color <- rgb(224, 208, 188);
		building_industrial_color <- rgb(162, 176, 192);
		building_border_color <- rgb(118, 114, 108);
		road_asphalt_color <- rgb(48, 52, 58);
		road_marking_color <- rgb(242, 224, 150);
		road_marking_glow <- 0.0;

		use_hemisphere <- true;
		sky_ambient <- rgb(176, 196, 226);
		ground_ambient <- rgb(136, 112, 88);
		sun_dir <- {0.72, 0.48, -0.50};
		sun_color <- rgb(255, 216, 162);
		cam_exposure <- 1.08;
		use_dof <- true; dof_strength <- 0.80;

		use_shadows <- true;
		use_ao <- true; ao_strength <- 0.65;
		use_bloom <- true; bloom_strength <- 0.45;
		use_oit <- true;
		use_specular <- true;
		use_outlines <- false; outline_col <- rgb(30, 34, 42, 210);
		use_fog <- true; fog_density <- 0.35; fog_col <- rgb(228, 214, 196);
		use_tonemap <- true;
		use_toon <- false; toon_bands <- 4;
		use_rim <- true; rim_strength <- 0.40; rim_col <- rgb(255, 214, 156);
		use_vignette <- true; vignette_strength <- 0.35;

		do set_light_overlay(rgb(214, 126, 24));
	}

	// Style 4: Nocturnal traffic highlighting glowing .glb headlights/taillights with HDR Bloom & cyan Fresnel rim
	action apply_style_neon_night() {
		active_style <- "Neon Night";
		style_caption <- "Headlight bloom + cyan night rim";
		style_architect <- false; style_toon <- false; style_tilt_shift <- false; style_neon_night <- true;

		bg_color <- rgb(12, 16, 30);
		ground_color <- rgb(22, 26, 38);
		building_residential_color <- rgb(38, 46, 66);
		building_industrial_color <- rgb(28, 36, 52);
		building_border_color <- rgb(56, 74, 104);
		road_asphalt_color <- rgb(20, 24, 34);
		road_marking_color <- rgb(118, 214, 255);
		road_marking_glow <- 1.1;

		use_hemisphere <- true;
		sky_ambient <- rgb(46, 64, 108);
		ground_ambient <- rgb(18, 20, 34);
		sun_dir <- {-0.45, 0.55, -0.70};
		sun_color <- rgb(118, 152, 224);
		cam_exposure <- 1.12;
		use_dof <- false; dof_strength <- 0.80;

		use_shadows <- true;
		use_ao <- true; ao_strength <- 0.65;
		use_bloom <- true; bloom_strength <- 1.35;
		use_oit <- true;
		use_specular <- true;
		use_outlines <- false; outline_col <- rgb(30, 34, 42, 210);
		use_fog <- true; fog_density <- 0.65; fog_col <- rgb(16, 22, 42);
		use_tonemap <- true;
		use_toon <- false; toon_bands <- 4;
		use_rim <- true; rim_strength <- 0.75; rim_col <- rgb(88, 206, 255);
		use_vignette <- true; vignette_strength <- 0.50;

		panel_bg <- rgb(18, 24, 42, 226);
		panel_border <- rgb(72, 136, 196, 210);
		panel_text <- rgb(232, 240, 255);
		panel_subtext <- rgb(156, 184, 218);
		control_bg <- rgb(32, 44, 72, 204);
		style_accent <- rgb(0, 206, 242);
	}
}

species building {
	string kind;
	float height;

	aspect three_d {
		draw shape depth: height
			color: ((kind = "Industrial") ? building_industrial_color : building_residential_color)
			border: building_border_color;
	}
}

species road {
	aspect three_d {
		// Asphalt carriageway + dashed center lane marking
		draw (shape + 3.6) depth: 0.22 color: road_asphalt_color;
		draw shape at: location + {0, 0, 0.25} color: road_marking_color
			width: 1.4 line_style: #dashed lighted: false glow: road_marking_glow;
	}
}

species vehicle skills: [moving] {
	// Weighted mix: ~45% sedans, ~30% SUVs, ~15% vans, ~10% city buses
	int kind <- rnd_choice([0.45, 0.30, 0.15, 0.10]);
	float body_length <- vehicle_lengths[kind];
	float cruise_speed <- vehicle_base_speeds[kind] * (0.85 + rnd(0.30));
	rgb paint_color <- (kind = 3)
		? one_of([rgb(232, 162, 24), rgb(36, 116, 188), rgb(44, 146, 98)])
		: one_of(car_paints);

	point location <- one_of(destination_nodes);
	point target <- one_of(destination_nodes);
	int stop_ticks <- 0;
	bool is_moving <- true;

	reflex drive {
		if (stop_ticks > 0) {
			stop_ticks <- stop_ticks - 1;
			is_moving <- false;
		} else {
			point prev_loc <- location;
			do goto(target: target, on: road_network, speed: cruise_speed);
			is_moving <- (prev_loc distance_to location) > 0.05;
			if (location = target or !is_moving) {
				target <- one_of(destination_nodes);
				// Brief stop at intersections so wheel animation freezing is clearly observable
				stop_ticks <- rnd(18, 45);
				is_moving <- false;
			}
		}
	}

	aspect three_d {
		// Tires rest natively on z = 0 in gltf_file, so placing Z at 0.23 sits cleanly atop the 0.22m asphalt road.
		// 'animation:' spins the 4 (or 6) wheels while moving and freezes them when stopped or toggled off.
		draw vehicle_meshes[kind]
			size: body_length * vehicle_scale
			at: {location.x, location.y, 0.23}
			rotate: heading
			color: paint_color
			animation: animate_wheels and is_moving;
	}
}

experiment "3D Traffic" mode: gui {
	parameter "Number of vehicles" var: nb_vehicles category: "Traffic" min: 10 max: 350 {
		int cur <- length(vehicle);
		if (nb_vehicles > cur) {
			create vehicle number: nb_vehicles - cur;
		} else if (nb_vehicles < cur) {
			ask (cur - nb_vehicles) among vehicle {
				do die();
			}
		}
	}
	parameter "Vehicle scale" var: vehicle_scale category: "Visualization" min: 1.0 max: 3.0;

	output synchronized: false {
		layout #split parameters: true consoles: false;

		display "City Traffic Overview" renderer: 3d background: bg_color axes: false {
			camera #default location: {445.0, 745.0, 145.0} target: {430.0, 560.0, 0.0}
				exposure: cam_exposure dof: (use_dof ? dof_strength * style_intensity : 0.0);
			light #ambient intensity: sky_ambient ground: (use_hemisphere ? ground_ambient : nil) dynamic: true;
			light #default kind: #direction intensity: sun_color direction: sun_dir shadow: true dynamic: true;
			effects dynamic: true
				shadows: use_shadows
				ao: (use_ao ? ao_strength * style_intensity : 0.0)
				bloom: (use_bloom ? bloom_strength * style_intensity : 0.0)
				oit: use_oit
				specular: use_specular
				outlines: (use_outlines ? (outline_col with_alpha min(1.0, (outline_col.alpha / 255.0) * style_intensity)) : rgb(0, 0, 0, 0))
				fog: (fog_col::(use_fog ? fog_density * style_intensity : 0.0))
				tonemap: use_tonemap
				toon: (use_toon ? toon_bands : 0)
				rim: (rim_col::(use_rim ? rim_strength * style_intensity : 0.0))
				vignette: (use_vignette ? vignette_strength * style_intensity : 0.0);

			graphics "ground" {
				draw world.shape at: {world.shape.width / 2, world.shape.height / 2, -0.3} color: ground_color;
			}
			species building aspect: three_d;
			species road aspect: three_d;
			species vehicle aspect: three_d;

			overlay position: {14, 14} size: {232, 268}
				background: panel_bg border: panel_border rounded: true {
				draw ("Style: " + active_style) at: {12, 11} anchor: #top_left
					font: font("Helvetica", 13, #bold) color: panel_text;

				ui_radio "Architect" var: style_architect group: "style"
					at: {12, 34} size: {208, 26} background: control_bg
					color: panel_text accent: style_accent font: font("Helvetica", 12, #bold) {
					if ui_value { do apply_style_architect(); }
				}
				ui_radio "Toon" var: style_toon group: "style"
					at: {12, 64} size: {208, 26} background: control_bg
					color: panel_text accent: style_accent font: font("Helvetica", 12, #bold) {
					if ui_value { do apply_style_toon(); }
				}
				ui_radio "Tilt-Shift" var: style_tilt_shift group: "style"
					at: {12, 94} size: {208, 26} background: control_bg
					color: panel_text accent: style_accent font: font("Helvetica", 12, #bold) {
					if ui_value { do apply_style_tilt_shift(); }
				}
				ui_radio "Neon Night" var: style_neon_night group: "style"
					at: {12, 124} size: {208, 26} background: control_bg
					color: panel_text accent: style_accent font: font("Helvetica", 12, #bold) {
					if ui_value { do apply_style_neon_night(); }
				}

				ui_slider "Effect intensity" var: style_intensity min: 0.0 max: 3.0 step: 0.05 continuous: true
					at: {12, 156} size: {208, 40} background: control_bg
					color: panel_text accent: style_accent font: font("Helvetica", 11);

				ui_switch "Wheel animation" var: animate_wheels
					at: {12, 202} size: {208, 26} background: control_bg
					color: panel_text accent: style_accent font: font("Helvetica", 12);

				draw style_caption at: {12, 240} anchor: #top_left
					font: font("Helvetica", 10) color: panel_subtext;
			}
		}

		display "Follow Vehicle (Wheel Animation)" renderer: 3d background: bg_color axes: false {
			camera #default dynamic: true
				location: (tracked_vehicle != nil)
					? ({tracked_vehicle.location.x - 16.0 * cos(tracked_vehicle.heading),
						tracked_vehicle.location.y - 16.0 * sin(tracked_vehicle.heading), 7.5})
					: {445.0, 600.0, 25.0}
				target: (tracked_vehicle != nil)
					? ({tracked_vehicle.location.x, tracked_vehicle.location.y, 1.5})
					: {430.0, 560.0, 1.5}
				exposure: cam_exposure
				dof: (use_dof ? dof_strength * style_intensity : 0.0);
			light #ambient intensity: sky_ambient ground: (use_hemisphere ? ground_ambient : nil) dynamic: true;
			light #default kind: #direction intensity: sun_color direction: sun_dir shadow: true dynamic: true;
			effects dynamic: true
				shadows: use_shadows
				ao: (use_ao ? ao_strength * style_intensity : 0.0)
				bloom: (use_bloom ? bloom_strength * style_intensity : 0.0)
				oit: use_oit
				specular: use_specular
				outlines: (use_outlines ? (outline_col with_alpha min(1.0, (outline_col.alpha / 255.0) * style_intensity)) : rgb(0, 0, 0, 0))
				fog: (fog_col::(use_fog ? fog_density * style_intensity : 0.0))
				tonemap: use_tonemap
				toon: (use_toon ? toon_bands : 0)
				rim: (rim_col::(use_rim ? rim_strength * style_intensity : 0.0))
				vignette: (use_vignette ? vignette_strength * style_intensity : 0.0);

			graphics "ground" {
				draw world.shape at: {world.shape.width / 2, world.shape.height / 2, -0.3} color: ground_color;
			}
			species building aspect: three_d;
			species road aspect: three_d;
			species vehicle aspect: three_d;

			overlay position: {14, 14} size: {232, 268}
				background: panel_bg border: panel_border rounded: true {
				draw ("Chase Cam — " + ((tracked_vehicle != nil) ? vehicle_types[tracked_vehicle.kind] : "Vehicle"))
					at: {12, 11} anchor: #top_left font: font("Helvetica", 13, #bold) color: panel_text;

				ui_radio "Architect" var: style_architect group: "style"
					at: {12, 34} size: {208, 26} background: control_bg
					color: panel_text accent: style_accent font: font("Helvetica", 12, #bold) {
					if ui_value { do apply_style_architect(); }
				}
				ui_radio "Toon" var: style_toon group: "style"
					at: {12, 64} size: {208, 26} background: control_bg
					color: panel_text accent: style_accent font: font("Helvetica", 12, #bold) {
					if ui_value { do apply_style_toon(); }
				}
				ui_radio "Tilt-Shift" var: style_tilt_shift group: "style"
					at: {12, 94} size: {208, 26} background: control_bg
					color: panel_text accent: style_accent font: font("Helvetica", 12, #bold) {
					if ui_value { do apply_style_tilt_shift(); }
				}
				ui_radio "Neon Night" var: style_neon_night group: "style"
					at: {12, 124} size: {208, 26} background: control_bg
					color: panel_text accent: style_accent font: font("Helvetica", 12, #bold) {
					if ui_value { do apply_style_neon_night(); }
				}

				ui_slider "Effect intensity" var: style_intensity min: 0.0 max: 3.0 step: 0.05 continuous: true
					at: {12, 156} size: {208, 40} background: control_bg
					color: panel_text accent: style_accent font: font("Helvetica", 11);

				ui_button "Track Next Vehicle" action: track_next_vehicle
					at: {12, 202} size: {208, 26} background: control_bg
					color: panel_text border: style_accent accent: style_accent
					font: font("Helvetica", 12, #bold);

				draw style_caption at: {12, 240} anchor: #top_left
					font: font("Helvetica", 10) color: panel_subtext;
			}
		}
	}
}
