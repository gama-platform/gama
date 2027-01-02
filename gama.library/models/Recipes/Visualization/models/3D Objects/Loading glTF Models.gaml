/**
* Name: Loading glTF Models
* Author: Alexis Drogoul
* Description: Minimal, self-contained guide to loading and drawing Khronos glTF 2.0 3D models (`.glb` binary
*   bundles and `.gltf` JSON scenes) with `gltf_file`:
*     - Coordinate convention: `gltf_file(path)` automatically converts glTF's Y-up convention to GAMA's Z-up
*       world, centers X and Y, and rests the asset's base directly on `z = 0` so vehicles and props sit flush on
*       the ground without manual Z offsets (pass `gltf_file(path, true)` if 3D centroid alignment is preferred).
*     - Multi-material rendering: `color:` tints base-color body parts per instance while preserving dark tires,
*       translucent WBOIT cabin glass, and self-illuminated emissive headlights and taillights.
*     - Hardware instancing: preloading a `gltf_file` once lets OpenGL4 draw hundreds of differently colored,
*       scaled, and rotated agents from a single shared GPU mesh upload.
* Tags: 3d, gltf, glb, gltf_file, is_gltf, load_file, color, bloom, oit, rotation, opengl4, visualization
*/
model LoadingGltfModels

global {
	geometry shape <- square(100);

	// Preload the four .glb vehicle assets once and share them across instances.
	list<string> asset_paths const: true <- [
		"../../includes/cars/sedan.glb",
		"../../includes/cars/suv.glb",
		"../../includes/cars/van.glb",
		"../../includes/cars/bus.glb"
	];
	list<gltf_file> assets const: true <- asset_paths collect gltf_file(each);
	list<string> labels const: true <- ["Sedan (4.6 m)", "SUV (4.9 m)", "Delivery Van (5.4 m)", "City Bus (10.9 m)"];
	list<float> base_sizes const: true <- [11.0, 11.8, 13.0, 22.0];
	list<rgb> custom_tints const: true <- [
		rgb(210, 44, 44),   // Crimson
		rgb(38, 102, 198),  // Cobalt
		rgb(232, 168, 32),  // Amber
		rgb(38, 134, 88)    // Emerald
	];

	// Interactive showroom controls
	bool spin_turntables <- true;
	float turntable_angle <- 28.0;
	float model_scale <- 1.0;
	bool apply_paint_tint <- true;
	bool night_showroom <- false;
	int valid_gltf_count <- 0;

	init {
		// `is_gltf(path)` checks whether a file path points to a valid glTF 2.0 (.glb / .gltf) asset.
		valid_gltf_count <- asset_paths count is_gltf(each);
		list<point> podiums <- [{28, 30}, {72, 30}, {28, 72}, {72, 72}];
		loop i from: 0 to: 3 {
			create showcase_item(
				location: podiums[i],
				idx: i,
				item_label: labels[i],
				base_size: base_sizes[i],
				paint: custom_tints[i]
			);
		}
	}

	reflex rotate_showroom when: spin_turntables {
		turntable_angle <- (turntable_angle + 1.2) mod 360.0;
	}
}

species showcase_item {
	int idx <- 0;
	string item_label <- "";
	float base_size <- 12.0;
	rgb paint <- #crimson;

	aspect showroom {
		// Thin circular turntable plinth ending at z = 0.4.
		draw cylinder(13.5, 0.4) at: {location.x, location.y, 0.0}
			color: (night_showroom ? rgb(38, 48, 66) : rgb(224, 230, 238));

		// Because `gltf_file` rests the asset's lowest vertex on z = 0, placing Z at 0.42 sits tires right on top
		// of the 0.4-high plinth. Omitting `color:` (or passing `nil`) keeps the file's authored base colors.
		if apply_paint_tint {
			draw assets[idx]
				size: base_size * model_scale
				at: {location.x, location.y, 0.42}
				rotate: turntable_angle
				color: paint
				animation: false;
		} else {
			draw assets[idx]
				size: base_size * model_scale
				at: {location.x, location.y, 0.42}
				rotate: turntable_angle
				animation: false;
		}

		draw item_label at: {location.x, location.y + 16.5, 0.6} anchor: #center
			color: (night_showroom ? rgb(228, 236, 248) : rgb(32, 44, 60))
			font: font("Helvetica", 12, #bold);
	}
}

experiment "glTF Showroom" mode: gui autorun: true {
	float minimum_cycle_duration <- 0.03;

	output synchronized: true {
		layout #split parameters: false consoles: false;

		display "glTF 2.0 Showroom" renderer: 3d
			background: (night_showroom ? rgb(14, 18, 30) : rgb(238, 242, 248)) axes: false {
			camera #default location: {50.0, 142.0, 74.0} target: {50.0, 52.0, 3.0};
			light #ambient
				intensity: (night_showroom ? rgb(52, 70, 110) : rgb(192, 210, 232))
				ground: (night_showroom ? rgb(20, 24, 36) : rgb(146, 138, 126)) dynamic: true;
			light #default kind: #direction
				intensity: (night_showroom ? rgb(118, 148, 216) : rgb(255, 249, 238))
				direction: {0.45, 0.5, -0.88} shadow: true dynamic: true;

			// WBOIT (`oit: true`) renders translucent cabin glass accurately; HDR `bloom:` makes emissive lights glow.
			effects dynamic: true shadows: true ao: 0.6 oit: true specular: true tonemap: true
				bloom: (night_showroom ? 1.15 : 0.0);

			graphics "floor" {
				draw square(100) at: {50, 50, -0.05}
					color: (night_showroom ? rgb(22, 28, 42) : rgb(246, 248, 252))
					border: (night_showroom ? rgb(68, 92, 130) : rgb(186, 198, 214));
			}
			species showcase_item aspect: showroom;

			overlay "Showroom Controls" position: {16, 16} size: {248, 238}
				background: (night_showroom ? rgb(18, 26, 40, 224) : rgb(248, 250, 253, 226))
				border: (night_showroom ? rgb(74, 114, 164, 225) : rgb(178, 192, 210, 235)) rounded: true {
				rgb txt <- night_showroom ? rgb(236, 242, 250) : rgb(24, 34, 48);
				rgb cbg <- night_showroom ? rgb(30, 42, 62, 205) : rgb(230, 237, 246, 195);
				rgb acc <- night_showroom ? rgb(52, 204, 224) : rgb(24, 128, 138);

				draw ("glTF 2.0 Showroom (" + string(valid_gltf_count) + " .glb)") at: {0.06, 12} anchor: #top_left
					color: txt font: font("Helvetica", 13, #bold);

				ui_switch "Auto-rotate turntables" var: spin_turntables
					at: {0.06, 38} size: {0.88, 26} background: cbg color: txt accent: acc font: font("Helvetica", 11);

				ui_slider "Heading angle" var: turntable_angle min: 0.0 max: 360.0 step: 2.0 continuous: true
					at: {0.06, 70} size: {0.88, 38} background: cbg color: txt accent: acc font: font("Helvetica", 11);

				ui_slider "Scale multiplier" var: model_scale min: 0.6 max: 1.5 step: 0.05 continuous: true
					at: {0.06, 114} size: {0.88, 38} background: cbg color: txt accent: acc font: font("Helvetica", 11);

				ui_switch "Tint body via color:" var: apply_paint_tint
					at: {0.06, 158} size: {0.88, 26} background: cbg color: txt accent: acc font: font("Helvetica", 11);

				ui_switch "Night showroom (emissive bloom)" var: night_showroom
					at: {0.06, 190} size: {0.88, 26} background: cbg color: txt accent: acc font: font("Helvetica", 11);
			}
		}
	}
}
