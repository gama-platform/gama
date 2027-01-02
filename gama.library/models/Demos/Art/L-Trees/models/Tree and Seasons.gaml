/**
* Name: Tree and Seasons
* Author: Tri Nguyen-Huu
* Description: An art model generating growing trees using L-systems (Lindenmayer systems). L-systems are a
*   formal grammar originally developed to model plant growth, using rewriting rules to iteratively expand a
*   string that is then interpreted as drawing instructions. This model simulates the growth of a tree from a
*   trunk to a full canopy, with branching controlled by configurable angles and energy parameters. The
*   appearance of the tree changes with seasons, altering leaf color and density to represent spring, summer,
*   autumn, and winter states.
* Tags: art, L-system, tree, plant, growth, procedural, visualization, seasons
*/
model tree

global {
	float rigidity;
	int max_level <- 8;
	float min_energy <- 300.0;
	float main_split_angle_alpha <- 30.0;
	float secondary_split_angle_alpha <- 90.0;
	float main_split_angle_beta <- 20.0;
	float secondary_split_angle_beta <- 90.0;
	float length_max <- 100.0;
	float width_ini <- 1.0;
	float level_step <- 0.8;
	seasons season;
	float width <- shape.width;
	float height <- shape.height;
	float env_size <- 0.5 * length_max / (1 - level_step);
	point seed_pos <- {width / 2, height / 2};

	init {
		create plant_seed {
			location <- seed_pos;
			write location;
		}

		create seasons number: 1 {
			season <- self;
		}
	}
}

species seasons {
	int season_duration <- 600;
	int shift_cycle <- season_duration * 4 update: season_duration * 4 + int(cycle - floor(season_duration / 2));
	list<string> season_list <- ["winter", "spring", "summer", "autumn"];
	string current_season <- "winter" update: season_list[(cycle div season_duration) mod 4];
	int current_day <- 0 update:  cycle mod season_duration;
	int shift_current_day <- 0 update: shift_cycle mod season_duration;
	float energy <- 0.0 update: energy_map[current_season];
	int se <- 0 update: (shift_cycle div season_duration) mod 4;
	int next_se <- 1 update: (se + 1) mod 4;
	int ns_se <- 0 update: (cycle div season_duration) mod 4;
	int ns_next_se <- 1 update: (ns_se + 1) mod 4;
	list<rgb> sky_color_list <- [rgb(238, 238, 238), rgb(129, 207, 224), rgb(25, 181, 254), rgb(254, 224, 144)];
	list<rgb> leaf_color_list <- [rgb(150, 40, 27), rgb(134, 174, 83), rgb(30, 130, 76), rgb(192, 57, 43)];
	list<rgb> ground_color_list <- [rgb(236, 240, 241), rgb(46, 204, 113), rgb(38, 166, 91), rgb(95, 104, 40)];
	list<rgb> mound_color_list <- [rgb(212, 218, 224), rgb(135, 121, 78), rgb(126, 110, 68), rgb(118, 94, 58)];
	//		list<rgb> branch_color_list <- [rgb(97,73,52),rgb(90,139,140),rgb(90,139,140),rgb(90,139,140)];
	list<rgb> branch_color_list <- [rgb(77, 67, 62), rgb(60, 45, 32), rgb(115, 77, 64), rgb(90, 68, 48)];
	list<rgb> fruit_color_list <- [rgb(102, 62, 81), rgb(200, 247, 197), rgb(135, 211, 124), rgb(211, 84, 0)];
	list<rgb> ambient_sky_list <- [rgb(155, 168, 185), rgb(135, 168, 192), rgb(125, 165, 210), rgb(168, 148, 118)];
	list<rgb> ambient_ground_list <- [rgb(188, 196, 208), rgb(92, 130, 82), rgb(78, 118, 68), rgb(122, 92, 56)];
	list<rgb> sun_color_list <- [rgb(215, 224, 240), rgb(255, 246, 224), rgb(255, 250, 232), rgb(255, 196, 128)];
	list<point> sun_dir_list <- [{0.72, 0.45, -0.52}, {0.58, 0.38, -0.72}, {0.38, 0.25, -0.89}, {0.76, 0.34, -0.55}];
	list<rgb> rim_color_list <- [rgb(220, 235, 255), rgb(255, 250, 225), rgb(225, 255, 195), rgb(255, 205, 120)];
	list<float> fog_density_list <- [0.36, 0.16, 0.08, 0.26];
	list<float> rim_intensity_list <- [0.28, 0.26, 0.30, 0.42];
	list<float> bloom_list <- [0.12, 0.20, 0.16, 0.22];
	rgb sky_color <- sky_color_list[0];
	rgb leaf_color <- leaf_color_list[0];
	rgb ground_color <- ground_color_list[0];
	rgb mound_color <- mound_color_list[0];
	rgb branch_color <- branch_color_list[0];
	rgb fruit_color <- fruit_color_list[0];
	rgb ambient_sky <- ambient_sky_list[0];
	rgb ambient_ground <- ambient_ground_list[0];
	rgb sun_color <- sun_color_list[0];
	point sun_dir <- sun_dir_list[0];
	rgb rim_color <- rim_color_list[0];
	float fog_density <- fog_density_list[0];
	float rim_intensity <- rim_intensity_list[0];
	float bloom_strength <- bloom_list[0];
	map<string, float> energy_map <- ["winter"::0.0, "spring"::0.3, "summer"::0.08, "autumn"::0];

	init {
		do change_color();
	}

	action change_color() {
		float t <- shift_current_day / season_duration;
		leaf_color <- blend(leaf_color_list[se], leaf_color_list[next_se], 1 - t);
		sky_color <- blend(sky_color_list[se], sky_color_list[next_se], 1 - t);
		ground_color <- blend(ground_color_list[se], ground_color_list[next_se], 1 - t);
		mound_color <- blend(mound_color_list[se], mound_color_list[next_se], 1 - t);
		ambient_sky <- blend(ambient_sky_list[se], ambient_sky_list[next_se], 1 - t);
		ambient_ground <- blend(ambient_ground_list[se], ambient_ground_list[next_se], 1 - t);
		sun_color <- blend(sun_color_list[se], sun_color_list[next_se], 1 - t);
		sun_dir <- sun_dir_list[se] * (1.0 - t) + sun_dir_list[next_se] * t;
		rim_color <- blend(rim_color_list[se], rim_color_list[next_se], 1 - t);
		fog_density <- fog_density_list[se] * (1.0 - t) + fog_density_list[next_se] * t;
		rim_intensity <- rim_intensity_list[se] * (1.0 - t) + rim_intensity_list[next_se] * t;
		bloom_strength <- bloom_list[se] * (1.0 - t) + bloom_list[next_se] * t;
		branch_color <- blend(branch_color_list[ns_se], branch_color_list[ns_next_se], 1 - current_day / season_duration);
		float scale <- 500.0;
		fruit_color <- blend(fruit_color_list[ns_se], fruit_color_list[ns_next_se], exp(-current_day / scale));
	}

	reflex update {
		do change_color();
	}

}

species tree_part parallel: true {
	tree_part parent <- nil;
	point vector <- {0, 0, 0};
	point base <- {0, 0, 0};
	point end <- {0, 0, 0};
	float alpha <- 0.0;
	float beta <- 0.0;
	float level <- 1.0;
	list children <- [];
	float energy <- 0.0;
}

species plant_seed parent: tree_part parallel: true{
	bool has_tree <- false;
	point end -> self.location;
	point vector <- {0, 0, 1};

	reflex create_tree when: (!has_tree and season.current_season = "spring") {
		create trunk {
			base <- myself.location;
			self.end <- self.base;
			alpha <- rnd(100) * 360 / 100;
			beta <- 90.0;
			level <- 1.0;
			parent <- myself;
		}

		has_tree <- true;
	}

	aspect default {
		rgb mound_shaded <- blend(season.mound_color, #black, 0.88);
		draw
		polygon([location + {env_size / 2, 0, -1}, location + {0.5 * env_size / 2, 0.86 * env_size / 2, -1}, location + {-0.5 * env_size / 2, 0.86 * env_size / 2, -1}, location + {-env_size / 2, 0, -1}, location + {-0.5 * env_size / 2, -0.86 * env_size / 2, -1}, location + {0.5 * env_size / 2, -0.86 * env_size / 2, -1}])
		color: season.ground_color border: season.ground_color;
		draw cone3D(6, 6) at: location color: rgb(108, 122, 137);
		draw polygon([location + {0, 0, 3}, location + {env_size / 6, 0, 0}, location + {0.5 * env_size / 6, 0.86 * env_size / 6, 0}]) color: season.mound_color border:
		season.mound_color;
		draw polygon([location + {0, 0, 3}, location + {0.5 * env_size / 6, 0.86 * env_size / 6, 0}, location + {-0.5 * env_size / 6, 0.86 * env_size / 6, 0}]) color: mound_shaded
		border: mound_shaded;
		draw polygon([location + {0, 0, 3}, location + {-0.5 * env_size / 6, 0.86 * env_size / 6, 0}, location + {-env_size / 6, 0, 0}]) color: mound_shaded border:
		mound_shaded;
		draw polygon([location + {0, 0, 3}, location + {-env_size / 6, 0, 0}, location + {-0.5 * env_size / 6, -0.86 * env_size / 6, 0}]) color: season.mound_color border:
		season.mound_color;
		draw polygon([location + {0, 0, 3}, location + {-0.5 * env_size / 6, -0.86 * env_size / 6, 0}, location + {0.5 * env_size / 6, -0.86 * env_size / 6, 0}]) color:
		season.mound_color border: season.mound_color;
		draw polygon([location + {0, 0, 3}, location + {0.5 * env_size / 6, -0.86 * env_size / 6, 0}, location + {env_size / 6, 0, 0}]) color: season.mound_color border:
		season.mound_color;
	}

}

species burgeon parent: tree_part parallel: true{

	reflex growth {
		energy <- energy + first(season).energy;
	}

	reflex bloom when: flip(energy / 1) {
		branch tmp <- nil;
		create branch number: 1 {
			tmp <- self;
			self.level <- myself.level;
			self.base <- myself.base;
			self.end <- self.base;
			self.alpha <- myself.alpha;
			self.beta <- myself.beta;
			self.parent <- myself.parent;
			if myself.parent != nil {
				myself.parent.children <- myself.parent.children + tmp;
			}

		}

		create leaf {
			self.level <- myself.level;
			self.parent <- tmp;
			self.alpha <- myself.alpha;
			self.beta <- myself.beta;
			self.base <- tmp.end;
			self.end <- self.base + {5 * cos(beta) * cos(alpha), 5 * cos(beta) * sin(alpha), 5 * sin(beta)};
			tmp.children <- tmp.children + self;
			self.creation_cycle <- cycle;
		}

		do die();
	}

}

species trunk parent: tree_part parallel: true{
	float length <- 0.0;
	float width <- 0.0;
	bool can_split <- true;

	aspect default {
		draw line([base, end], width) color: season.branch_color; // border: #red;
	}

	reflex growth {
		base <- parent.end;
		energy <- energy + first(season).energy;
		float level_correction <- 1.8 * 0.3 ^ level;
		length <- level_correction * (length_max * (1 - min([1, exp(-energy / 1000)])));
		width <- length / level_correction / 13.0;
		end <- base + {length * cos(beta) * cos(alpha), length * cos(beta) * sin(alpha), length * sin(beta)};
	}

	reflex split when: can_split and (level < max_level) and (min_energy < energy) {
		float branch1_alpha <- rnd(100) / 100 * 360;
		float branch1_beta <- 30 + rnd(100) / 100 * 40;
		float branch2_alpha <- rnd(100) / 100 * 360;
		float branch2_beta <- 30 + rnd(100) / 100 * 40;
		can_split <- false;
		create burgeon number: 1 {
			self.level <- myself.level + 1.9;
			self.base <- myself.end;
			self.end <- self.base;
			self.alpha <- branch1_alpha;
			self.beta <- branch1_beta;
			self.parent <- myself;
		}

		if flip(0.7) {
			create burgeon number: 1 {
				self.level <- myself.level + 2.1;
				self.base <- myself.end;
				self.end <- self.base;
				self.alpha <- branch2_alpha;
				self.beta <- branch2_beta;
				self.parent <- myself;
			}

		}

		create trunk number: 1 {
			self.level <- myself.level + 0.3;
			self.base <- myself.end;
			self.end <- self.end;
			self.alpha <- myself.alpha - 10 + rnd(200) / 10;
			self.beta <- myself.beta - 10 + rnd(200) / 10;
			self.parent <- myself;
		}

	}

}

species branch parent: tree_part parallel: true{
	float length <- 0.0;
	float width <- 0.0;
	bool can_split <- true;

	reflex growth {
		base <- parent.end;
		energy <- energy + first(season).energy;
		length <- level_step ^ level * (length_max * (1 - min([1, exp(-energy / 1000)])));
		width <- length / 10 * (4 + max_level - level) / (4 + max_level);
		end <- base + {length * cos(beta) * cos(alpha), length * cos(beta) * sin(alpha), length * sin(beta)};
	}

	aspect default {
		draw line([base, end], width) color: season.branch_color; // border: #green;
		if (season.current_season = "winter") and (abs(beta) < 50) {
			draw line([base + {0, 0, 1.2 * width}, end + {0, 0, 1.2 * width}], width * sin(180 * season.current_day / season.season_duration)) color: #white;
		}

	}

}

species leaf parallel: true{
	int creation_cycle <- -1;
	float level <- 1.0;
	branch parent;
	point base;
	point end;
	float alpha <- 0.0;
	float beta <- 0.0;
	float fall <- 0.0;
	int fall_shift <- int(rnd(season.season_duration / 2.5));
	float size <- 3.0;
	rgb shade_target <- flip(0.5) ? #white : #black;
	float shade_ratio <- rnd(0.78, 1.0);
	pair<float, point> rota <- rotation_composition(float(rnd(180))::{1, 0, 0}, float(rnd(180))::{0, 1, 0}, float(rnd(180))::{0, 0, 1}); //////////////////////////
	aspect default {
		rgb my_color <- blend(season.leaf_color, shade_target, shade_ratio);
		draw line([base, end], min([parent.width, 1])) color: my_color;
		//			draw circle(size) at: (end - {0,0,fall*end.z}) color: season.leaf_color border: season.leaf_color;
		draw circle(size) rotate: rota at: (end - {0, 0, fall * end.z}) color: my_color; // border: #black; //season.leaf_color;
	}

	reflex update {
		base <- parent.end;
		end <- base + {5 * cos(beta) * cos(alpha), 5 * cos(beta) * sin(alpha), 5 * sin(beta)};
		if (season.current_season = "autumn") {
			fall <- 1 - exp(-max([0, 5 * (season.current_day - fall_shift) / season.season_duration * 3]));
		} else if (season.current_season = "winter") {
			size <- 3 * (season.season_duration - season.current_day) / season.season_duration;
		} else if (season.current_season = "spring") {
			fall <- 0.0;
			size <- 3 * season.current_day / season.season_duration;
		}

	}

	reflex split when: (level < max_level) and flip(1 - exp(level * (min_energy - parent.energy) / 50)) {
		int side1 <- -1 + 2 * rnd(1);
		int side2 <- -1 + 2 * rnd(1);
		int side3 <- -1 + 2 * rnd(1);
		int side4 <- -1 + 2 * rnd(1);
		float factor <- secondary_split_angle_alpha / 100;
		float branch1_alpha <- parent.alpha + side1 * rnd(100) / 100 * main_split_angle_alpha;
		float branch2_alpha <- parent.alpha - side1 * rnd(100) * factor;
		float branch3_alpha <- parent.alpha + side3 * rnd(100) * factor;
		float branch4_alpha <- parent.alpha - side3 * rnd(100) * factor;
		int sideb <- -1 + 2 * rnd(1);
		 factor <- secondary_split_angle_beta / 100;
		float branch1_beta <- parent.beta + sideb * rnd(100) / 100 * main_split_angle_beta;
		float branch2_beta <- -20 + rnd(100) * factor;
		float branch3_beta <- -20 + rnd(100) * factor;
		float branch4_beta <- -20 + rnd(100) * factor;
		create burgeon number: 1 {
			self.level <- myself.parent.level + 1;
			self.base <- myself.base;
			self.end <- self.base;
			self.alpha <- branch1_alpha;
			self.beta <- branch1_beta;
			self.parent <- myself.parent;
		}

		create burgeon number: 1 {
			self.level <- myself.parent.level + 1.2;
			self.base <- myself.base;
			self.end <- self.base;
			self.alpha <- branch2_alpha;
			self.beta <- branch2_beta;
			self.parent <- myself.parent;
		}

		if flip(0.6) {
			create burgeon number: 1 {
				self.level <- myself.parent.level + 1.7;
				self.base <- myself.base;
				self.end <- self.base;
				self.alpha <- branch3_alpha;
				self.beta <- branch3_beta;
				self.parent <- myself.parent;
			}

		}

		if flip(0.3) {
			create burgeon number: 1 {
				self.level <- myself.parent.level + 2;
				self.base <- myself.base;
				self.end <- self.base;
				self.alpha <- branch4_alpha;
				self.beta <- branch4_beta;
				self.parent <- myself.parent;
			}

		}

		if flip(0.8) {
			create burgeon number: 1 {
				self.level <- myself.parent.level + 3.5;
				self.base <- myself.base;
				self.end <- self.base;
				self.alpha <- branch4_alpha;
				self.beta <- branch4_beta;
				self.parent <- myself.parent;
			}

		}

		if flip(0.9) {
			create fruit number: (1 + rnd(2)) {
				self.base <- myself.base;
				self.end <- myself.base + {3 * cos(beta) * cos(alpha), 3 * cos(beta) * sin(alpha), 3 * sin(beta)};
				self.parent <- myself.parent;
				self.alpha <- myself.alpha + (-1 + 2 * rnd(1)) * 30;
				self.beta <- -40.0 + rnd(80);
			}

		}

		self.parent.children <- self.parent.children - self;
		do die();
	}

}

species fruit parallel: true{
	branch parent;
	point base;
	point end;
	float alpha;
	float beta;
	float fall <- 0.0;
	int fall_shift <- int(rnd(season.season_duration / 2.5)); //unused
	aspect default {
		if (season.current_season = "spring") {
			draw line([base, end], 0.1) color: season.leaf_color;
			draw circle(1 * sin(180 * season.current_day / season.season_duration)) at: end color: #pink border: #pink;
		} else if (season.current_season = "summer") {
			draw line([base, end], 0.1) color: season.leaf_color;
			draw sphere(1 * sin(90 * season.current_day / season.season_duration)) at: end color: season.fruit_color border: season.fruit_color;
		}

	}

	reflex update {
		base <- parent.end;
		if (season.current_season = "spring") {
			end <- base + {3 * cos(beta) * cos(alpha), 3 * cos(beta) * sin(alpha), 3 * sin(beta)};
		} else if (season.current_season = "summer") {
			float beta2 <- -90 + (beta + 90) * exp(-season.current_day / 100);
			end <- base + {3 * cos(beta2) * cos(alpha), 3 * cos(beta2) * sin(alpha), 3 * sin(beta2)};
		}

	}

}

experiment "Random" mode: gui autorun: true {
	output {
		layout parameters: false;
		display 'Tree' renderer: 3d background: season.sky_color axes: false toolbar: false fullscreen: true {
			light #ambient intensity: season.ambient_sky ground: season.ambient_ground dynamic: true;
			light #default kind: #direction intensity: season.sun_color direction: season.sun_dir shadow: true dynamic: true;
			effects dynamic: true shadows: true ao: 0.45 specular: true tonemap: true bloom: season.bloom_strength
				fog: (season.sky_color::season.fog_density) rim: (season.rim_color::season.rim_intensity) vignette: 0.22;
			rotation angle: cycle/1000000 dynamic: true;
			camera #default location: {50.0,450,250} target: {50.0,50.0,40+80*(1-exp(-cycle/50000))} exposure: 1.05 dynamic: true;
			species branch aspect: default;
			species leaf aspect: default;
			species trunk aspect: default;
			species plant_seed aspect: default;
			species fruit aspect: default;
		}

	}

}

experiment "4 simulations" mode: gui autorun: true {

	init {
		create simulation(seed: rnd(1000)) number: 3;
	}

	output {
		display 'Tree' renderer: 3d background: season.sky_color axes: false toolbar: false {
			light #ambient intensity: season.ambient_sky ground: season.ambient_ground dynamic: true;
			light #default kind: #direction intensity: season.sun_color direction: season.sun_dir shadow: true dynamic: true;
			effects dynamic: true shadows: true ao: 0.40 specular: true tonemap: true bloom: season.bloom_strength
				fog: (season.sky_color::season.fog_density) rim: (season.rim_color::season.rim_intensity) vignette: 0.18;
			rotation angle: cycle/1000000 dynamic: true;
			camera #default location: {50.0,450,250} target: {50.0,50.0,40+80*(1-exp(-cycle/50000))} exposure: 1.05 dynamic: true;
			species branch aspect: default;
			species leaf aspect: default;
			species trunk aspect: default;
			species plant_seed aspect: default;
			species fruit aspect: default;
		}

		layout #split toolbars: false tabs: false parameters: false consoles: false navigator: false controls: false;
	}

}

experiment L_Tri mode: gui autorun: true {
	float minimum_cycle_duration <- 0.0009;
	float seed <- 0.05387546426306633;
	output {
		layout parameters: false;
		display 'Tree' renderer: 3d background: season.sky_color axes: false toolbar: false {
			light #ambient intensity: season.ambient_sky ground: season.ambient_ground dynamic: true;
			light #default kind: #direction intensity: season.sun_color direction: season.sun_dir shadow: true dynamic: true;
			effects dynamic: true shadows: true ao: 0.45 specular: true tonemap: true bloom: season.bloom_strength
				fog: (season.sky_color::season.fog_density) rim: (season.rim_color::season.rim_intensity) vignette: 0.22;
			rotation angle: cycle/1000000 dynamic: true;
			camera #default location: {50.0,450,250} target: {50.0,50.0,40+80*(1-exp(-cycle/50000))} exposure: 1.05 dynamic: true;
			species branch aspect: default;
			species leaf aspect: default;
			species trunk aspect: default;
			species plant_seed aspect: default;
			species fruit aspect: default;
		}

	}

}