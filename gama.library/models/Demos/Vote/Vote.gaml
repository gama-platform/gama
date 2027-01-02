/**
* Name: Vote
* Author: Frederic Amblard, Thomas Louail, Romain Reulier, Paul Salze, Patrick Taillandier, Alexis Drogoul
* Description: Spatial electoral simulation among a population of voter agents in a 2D opinion space. Voters
*   drift toward social neighbors or candidates and cast their ballot for the closest candidate within their
*   attraction range. All parameters, candidate strategies, and relaunch controls live directly on the 3D
*   display so you can test new strategies and launch fresh 72-step elections in place, with live vote-share
*   and entropy inset charts and an on-display winner announcement overlay (no modal dialogs).
* Tags: gui, vote, election, opinion, social_influence, democracy, political_science, 3d, overlay, chart
*/
model vote

global {
	geometry shape <- rectangle({200, 200});

	// --- Election parameters (controlled via on-display HUD) ---
	int nb_electors <- 1500;
	int nb_candidates <- 7;
	int weight_candidates <- 50;
	int threshold_attraction_candidates <- 80;
	int threshold_repulsion_candidates <- 200;
	int threshold_attraction_electors <- 20;
	float distance_traveled <- 7.0;

	string distribution_electors <- "Uniform" among: ["Uniform", "Normal"];
	string distribution_candidates <- "Polygon" among: ["Random", "Polygon", "Line", "Diagonal"];
	string strategy_candidates <- "No strategy" among: ["No strategy", "Search electors", "Distinction", "Group", "Go closer to the best", "Random"];

	// --- Radio bindings for candidate strategies ---
	bool strat_none <- true;
	bool strat_search <- false;
	bool strat_distinction <- false;
	bool strat_group <- false;
	bool strat_best <- false;
	bool strat_random <- false;

	// --- Election lifecycle state (supports in-place relaunch without restarting experiment) ---
	int election_duration const: true <- 72;
	int election_step <- 0;
	int election_round <- 1;
	bool election_finished <- false;
	string winner_name <- "";
	float winner_pct <- 0.0;
	float turnout_pct <- 0.0;
	rgb winner_color <- #gold;

	int cpt_Group_max <- 5;
	int cpt_Group <- cpt_Group_max;
	float entropy <- 0.0;
	float space_coverage <- 0.0;
	list<candidate> active_candidates;

	list<rgb> candidate_palette const: true <- [
		rgb(235, 84, 74),    // Coral Red
		rgb(46, 156, 232),   // Azure Blue
		rgb(52, 198, 134),   // Emerald Green
		rgb(248, 186, 46),   // Amber Gold
		rgb(168, 98, 236),   // Amethyst Violet
		rgb(242, 128, 52),   // Tangerine
		rgb(44, 206, 206),   // Turquoise
		rgb(232, 92, 168),   // Rose Magenta
		rgb(138, 208, 64),   // Lime
		rgb(112, 136, 242),  // Periwinkle
		rgb(246, 214, 98),   // Sun Yellow
		rgb(186, 146, 112)   // Warm Sand
	];

	init {
		do setup_election();
	}

	action setup_election() {
		ask elector { do die(); }
		ask candidate { do die(); }
		ask Group_electors { do die(); }

		election_step <- 0;
		election_finished <- false;
		winner_name <- "";
		winner_pct <- 0.0;
		turnout_pct <- 0.0;
		winner_color <- #gold;
		cpt_Group <- cpt_Group_max;
		entropy <- 0.0;
		space_coverage <- 0.0;

		create elector number: nb_electors;
		do creation_candidates();
		do update_tallies();
	}

	action relaunch_election() {
		election_round <- election_round + 1;
		do setup_election();
	}

	action select_strategy(string strat) {
		strategy_candidates <- strat;
		strat_none <- (strat = "No strategy");
		strat_search <- (strat = "Search electors");
		strat_distinction <- (strat = "Distinction");
		strat_group <- (strat = "Group");
		strat_best <- (strat = "Go closer to the best");
		strat_random <- (strat = "Random");
	}

	action cycle_elector_dist() {
		distribution_electors <- (distribution_electors = "Uniform") ? "Normal" : "Uniform";
		do relaunch_election();
	}

	action cycle_candidate_dist() {
		list<string> dists <- ["Polygon", "Line", "Diagonal", "Random"];
		int idx <- dists index_of distribution_candidates;
		distribution_candidates <- dists[(idx + 1) mod length(dists)];
		do relaunch_election();
	}

	action creation_candidates() {
		switch distribution_candidates {
			match "Polygon" {
				list<point> liste_points <- list(nb_candidates points_at 52.0);
				int cpt <- 0;
				create candidate number: nb_candidates {
					color <- candidate_palette[cpt mod length(candidate_palette)];
					label <- "C" + (cpt + 1);
					location <- liste_points at cpt;
					cpt <- cpt + 1;
				}
			}
			match "Line" {
				int cpt <- 0;
				create candidate number: nb_candidates {
					color <- candidate_palette[cpt mod length(candidate_palette)];
					label <- "C" + (cpt + 1);
					float x_cord <- 20.0 + (160.0 * cpt / max(1, nb_candidates - 1));
					location <- {x_cord, 100.0};
					cpt <- cpt + 1;
				}
			}
			match "Diagonal" {
				int cpt <- 0;
				create candidate number: nb_candidates {
					color <- candidate_palette[cpt mod length(candidate_palette)];
					label <- "C" + (cpt + 1);
					float x_cord <- 20.0 + (160.0 * cpt / max(1, nb_candidates - 1));
					location <- {x_cord, x_cord};
					cpt <- cpt + 1;
				}
			}
			match "Random" {
				int cpt <- 0;
				create candidate number: nb_candidates {
					color <- candidate_palette[cpt mod length(candidate_palette)];
					label <- "C" + (cpt + 1);
					location <- {15.0 + rnd(170.0), 15.0 + rnd(170.0)};
					cpt <- cpt + 1;
				}
			}
		}
		active_candidates <- list(copy(candidate));
	}

	action update_tallies() {
		ask active_candidates {
			my_electors <- list<elector>([]);
		}
		ask elector {
			do definition_candidate();
		}
		int nb_electors_max <- -1;
		candidate candidat_elected <- nil;
		int total_voted <- 0;

		ask active_candidates {
			int nb_el <- length(my_electors);
			total_voted <- total_voted + nb_el;
			percentage_vote <- (nb_electors > 0) ? ((nb_el / nb_electors * 100.0) with_precision 1) : 0.0;
			if (nb_el > nb_electors_max) {
				nb_electors_max <- nb_el;
				candidat_elected <- self;
			}
		}
		ask candidate {
			is_elected <- false;
		}
		if (candidat_elected != nil) {
			ask candidat_elected {
				is_elected <- true;
			}
			winner_name <- candidat_elected.label + " (" + candidat_elected.name + ")";
			winner_pct <- candidat_elected.percentage_vote;
			winner_color <- candidat_elected.color;
		}
		turnout_pct <- (nb_electors > 0) ? ((total_voted / nb_electors * 100.0) with_precision 1) : 0.0;

		// Compute Shannon entropy
		entropy <- 0.0;
		float abst <- (nb_electors > 0) ? ((nb_electors - total_voted) / nb_electors) : 0.0;
		if (abst > 0) {
			entropy <- entropy - (abst * ln(abst));
		}
		ask active_candidates {
			float p <- (nb_electors > 0) ? (length(my_electors) / nb_electors) : 0.0;
			if (p > 0) {
				entropy <- entropy - (p * ln(p));
			}
		}
		entropy <- (entropy / ln(length(active_candidates) + 1)) with_precision 3;

		if (!empty(candidate)) {
			geometry covered <- union(candidate collect (each.shape buffer threshold_attraction_candidates));
			space_coverage <- ((covered inter world.shape).area / 40000.0) with_precision 3;
		}
	}

	reflex dynamique when: !election_finished {
		ask elector {
			do moving();
		}
		ask active_candidates {
			do moving();
		}
		do update_tallies();

		election_step <- election_step + 1;
		if (election_step >= election_duration) {
			election_finished <- true;
		}
	}

	reflex creation_Group when: !election_finished and (strategy_candidates in ["Group", "Random"]) {
		if (cpt_Group = cpt_Group_max) {
			ask Group_electors as list {
				do die();
			}
			list<list<elector>> Groups;
			geometry geoms <- union(elector collect (each.shape + (threshold_attraction_electors, 4, #round)));
			loop geom over: geoms.geometries {
				if (geom != nil and !empty(geom.points)) {
					list<elector> els <- (elector inside geom);
					add els to: Groups;
				}
			}
			loop gp over: Groups {
				create Group_electors {
					effectif <- length(gp);
					electors_dans_Group <- gp;
					location <- mean(electors_dans_Group collect (each.location));
				}
			}
		}
		cpt_Group <- cpt_Group - 1;
		if (cpt_Group = 0) { cpt_Group <- cpt_Group_max; }
	}
}

species Group_electors {
	int effectif <- 0;
	list<elector> electors_dans_Group;

	aspect default {
		draw cylinder(2.2, 1.0) at: {location.x, location.y, 0.2} color: rgb(248, 178, 52, 190);
	}
}

species elector skills: [moving] {
	rgb color <- rgb(105, 118, 138);
	candidate my_candidate;

	init {
		if (distribution_electors = "Normal") {
			float x_cord <- max([4.0, min([196.0, gauss({100, 35})])]);
			float y_cord <- max([4.0, min([196.0, gauss({100, 35})])]);
			location <- {x_cord, y_cord};
		} else {
			location <- {4.0 + rnd(192.0), 4.0 + rnd(192.0)};
		}
	}

	aspect base {
		draw cone3D(1.3, 2.6) at: {location.x, location.y, 0.1} color: color;
	}

	action definition_candidate() {
		if empty(active_candidates) {
			my_candidate <- nil;
			color <- rgb(105, 118, 138);
			return;
		}
		my_candidate <- active_candidates with_min_of (self distance_to each);
		my_candidate <- (self distance_to my_candidate < threshold_attraction_candidates) ? my_candidate : nil;
		if (my_candidate != nil) {
			add self to: my_candidate.my_electors;
			color <- my_candidate.color;
		} else {
			color <- rgb(105, 118, 138);
		}
	}

	action moving() {
		if (rnd(100) > weight_candidates) {
			elector my_elector <- shuffle(elector) first_with ((self distance_to each) < threshold_attraction_electors);
			if (my_elector != nil) {
				do goto(target: my_elector, speed: distance_traveled);
			}
		} else {
			candidate the_candidate <- one_of(candidate);
			if (the_candidate != nil) {
				float dist <- self distance_to the_candidate;
				if dist < threshold_attraction_candidates {
					do goto(target: the_candidate, speed: distance_traveled);
				} else if dist > threshold_repulsion_candidates {
					do goto(target: location + location - the_candidate.location, speed: distance_traveled);
				}
			}
		}
	}
}

species candidate skills: [moving] {
	rgb color <- #deepskyblue;
	string label <- "C";
	bool active <- true;
	float percentage_vote <- 0.0;
	list<elector> my_electors;
	bool is_elected <- false;

	aspect dynamic {
		if (active) {
			float radius <- 3.2 + (percentage_vote / 4.2);
			// Subtle attraction-range halo on the opinion plane
			draw circle(threshold_attraction_candidates) at: {location.x, location.y, 0.05}
				color: (color with_alpha 0.06) border: (color with_alpha 0.35) cast_shadow: false;

			// Candidate glossy sphere
			draw sphere(radius) at: {location.x, location.y, radius + 0.5} color: color;

			// Glowing golden crown beacon above the current leader
			if (is_elected) {
				draw sphere(radius * 0.42) at: {location.x, location.y, radius * 2.0 + 4.5}
					color: #gold glow: 2.6 cast_shadow: false;
			}

			draw (label + " " + string(percentage_vote) + "%")
				at: {location.x, location.y, radius * 2.0 + (is_elected ? 9.5 : 4.0)}
				color: #white font: font("Helvetica", 12, #bold) anchor: #center;
		}
	}

	action moving() {
		switch strategy_candidates {
			match "No strategy" {}
			match "Search electors" { do strategy_1(); }
			match "Distinction" { do strategy_2(); }
			match "Group" { do strategy_3(); }
			match "Go closer to the best" { do strategy_4(); }
			match "Random" {
				switch (rnd(4)) {
					match 0 {}
					match 1 { do strategy_1(); }
					match 2 { do strategy_2(); }
					match 3 { do strategy_3(); }
					match 4 { do strategy_4(); }
				}
			}
		}
	}

	action strategy_1() {
		elector my_elector <- shuffle(elector) first_with ((self distance_to each) < threshold_attraction_electors);
		if (my_elector != nil) {
			do goto(target: my_elector, speed: distance_traveled);
		}
	}

	action strategy_2() {
		list<candidate> cands <- list(copy(candidate));
		remove self from: cands;
		candidate the_candidate <- one_of(cands);
		if (the_candidate != nil) {
			do goto(target: (location + location - the_candidate.location), speed: distance_traveled);
		}
	}

	action strategy_3() {
		Group_electors mon_Group <- (Group_electors where ((self distance_to each) < threshold_attraction_electors)) with_max_of (each.effectif);
		if (mon_Group != nil) {
			do goto(target: mon_Group, speed: distance_traveled);
		}
	}

	action strategy_4() {
		candidate the_candidate <- candidate with_max_of (percentage_vote);
		if (the_candidate != nil) {
			do goto(target: the_candidate, speed: distance_traveled);
		}
	}
}

experiment "Vote" mode: gui autorun: true {
	float minimum_cycle_duration <- 0.06;

	output synchronized: false {
		layout #none parameters: false consoles: false toolbars: false tabs: false tray: false;

		display "Opinion Space" renderer: 3d background: rgb(14, 20, 32) axes: false {
			camera #default location: {100.0, 295.0, 175.0} target: {100.0, 100.0, 4.0} lens: 42.0;

			light #ambient intensity: rgb(92, 112, 148) ground: rgb(32, 38, 54);
			light #default kind: #direction intensity: rgb(255, 248, 236) direction: {0.42, 0.50, -0.88} shadow: true;

			effects dynamic: true shadows: true ao: 0.55 bloom: 0.70 specular: 1.2 tonemap: true vignette: 0.28;

			// Opinion space floor with subtle coordinate grid
			graphics "opinion_floor" refresh: false {
				draw square(200) at: {100, 100, -0.4} color: rgb(24, 32, 48) border: rgb(62, 82, 112);
				loop i from: 1 to: 9 {
					float pos <- i * 20.0;
					draw line([{pos, 0, -0.15}, {pos, 200, -0.15}]) color: rgb(38, 50, 72) lighted: false;
					draw line([{0, pos, -0.15}, {200, pos, -0.15}]) color: rgb(38, 50, 72) lighted: false;
				}
				draw line([{100, 0, -0.05}, {100, 200, -0.05}]) color: rgb(72, 94, 128) lighted: false;
				draw line([{0, 100, -0.05}, {200, 100, -0.05}]) color: rgb(72, 94, 128) lighted: false;
			}

			species elector aspect: base;
			species Group_electors;
			species candidate aspect: dynamic;

			// Left HUD: Strategy selector, parameters, and in-place Relaunch control
			overlay "Election Controls" position: {16, 16} size: {258, 520}
				background: rgb(18, 25, 39, 228) border: rgb(72, 104, 146, 225) rounded: true {
				draw ("Election Round #" + election_round + " — Step " + election_step + "/" + election_duration)
					at: {14, 12} anchor: #top_left font: font("Helvetica", 12, #bold) color: rgb(236, 242, 252);

				draw "Candidate Strategy" at: {14, 34} anchor: #top_left
					font: font("Helvetica", 11, #bold) color: rgb(156, 182, 214);

				ui_radio "No strategy" var: strat_none group: "strategy"
					at: {14, 52} size: {230, 24} background: rgb(30, 42, 64, 210)
					color: rgb(236, 242, 252) accent: #teal font: font("Helvetica", 11) {
					if ui_value { do select_strategy("No strategy"); }
				}
				ui_radio "Search electors" var: strat_search group: "strategy"
					at: {14, 80} size: {230, 24} background: rgb(30, 42, 64, 210)
					color: rgb(236, 242, 252) accent: #teal font: font("Helvetica", 11) {
					if ui_value { do select_strategy("Search electors"); }
				}
				ui_radio "Distinction" var: strat_distinction group: "strategy"
					at: {14, 108} size: {230, 24} background: rgb(30, 42, 64, 210)
					color: rgb(236, 242, 252) accent: #teal font: font("Helvetica", 11) {
					if ui_value { do select_strategy("Distinction"); }
				}
				ui_radio "Group" var: strat_group group: "strategy"
					at: {14, 136} size: {230, 24} background: rgb(30, 42, 64, 210)
					color: rgb(236, 242, 252) accent: #teal font: font("Helvetica", 11) {
					if ui_value { do select_strategy("Group"); }
				}
				ui_radio "Go closer to the best" var: strat_best group: "strategy"
					at: {14, 164} size: {230, 24} background: rgb(30, 42, 64, 210)
					color: rgb(236, 242, 252) accent: #teal font: font("Helvetica", 11) {
					if ui_value { do select_strategy("Go closer to the best"); }
				}
				ui_radio "Random" var: strat_random group: "strategy"
					at: {14, 192} size: {230, 24} background: rgb(30, 42, 64, 210)
					color: rgb(236, 242, 252) accent: #teal font: font("Helvetica", 11) {
					if ui_value { do select_strategy("Random"); }
				}

				ui_slider "Electors" var: nb_electors min: 400 max: 2500 step: 100 continuous: false
					at: {14, 224} size: {230, 38} background: rgb(30, 42, 64, 210)
					color: rgb(236, 242, 252) accent: #deepskyblue font: font("Helvetica", 11);

				ui_slider "Candidates" var: nb_candidates min: 3 max: 12 step: 1 continuous: false
					at: {14, 266} size: {230, 38} background: rgb(30, 42, 64, 210)
					color: rgb(236, 242, 252) accent: #coral font: font("Helvetica", 11);

				ui_slider "Candidate weight" var: weight_candidates min: 0 max: 100 step: 5 continuous: true
					at: {14, 308} size: {230, 38} background: rgb(30, 42, 64, 210)
					color: rgb(236, 242, 252) accent: #goldenrod font: font("Helvetica", 11);

				ui_slider "Attraction range" var: threshold_attraction_candidates min: 25 max: 120 step: 5 continuous: true
					at: {14, 350} size: {230, 38} background: rgb(30, 42, 64, 210)
					color: rgb(236, 242, 252) accent: #mediumseagreen font: font("Helvetica", 11);

				ui_button ("Electors: " + distribution_electors) action: cycle_elector_dist
					at: {14, 396} size: {230, 26} background: rgb(30, 42, 64, 210)
					color: rgb(236, 242, 252) border: rgb(92, 126, 168) accent: #steelblue font: font("Helvetica", 11);

				ui_button ("Layout: " + distribution_candidates) action: cycle_candidate_dist
					at: {14, 428} size: {230, 26} background: rgb(30, 42, 64, 210)
					color: rgb(236, 242, 252) border: rgb(92, 126, 168) accent: #steelblue font: font("Helvetica", 11);

				ui_button "Relaunch Election" action: relaunch_election
					at: {14, 464} size: {230, 34} background: rgb(24, 136, 146, 230)
					color: #white border: #teal accent: #teal font: font("Helvetica", 12, #bold);
			}

			// Top-center Winner Announcement Overlay (replaces blocking modal dialog)
			overlay "Winner Announcement" visible: election_finished
				position: {0.34, 18} size: {360, 148}
				background: rgb(18, 26, 42, 242) border: winner_color rounded: true {
				draw ("Election #" + election_round + " Complete") at: {18, 12} anchor: #top_left
					font: font("Helvetica", 12, #bold) color: rgb(166, 190, 222);

				draw square(22) at: {29, 48} color: winner_color border: #white;
				draw ("Winner: " + winner_name) at: {50, 38} anchor: #top_left
					font: font("Helvetica", 16, #bold) color: #white;

				draw ("Vote share: " + winner_pct + "%   |   Turnout: " + turnout_pct + "%")
					at: {18, 72} anchor: #top_left font: font("Helvetica", 12) color: rgb(216, 228, 244);
				draw ("Strategy: " + strategy_candidates + "   |   Entropy: " + entropy)
					at: {18, 92} anchor: #top_left font: font("Helvetica", 11) color: rgb(156, 180, 210);

				ui_button "Relaunch with Current Strategy" action: relaunch_election
					at: {18, 112} size: {324, 26} background: rgb(24, 136, 146, 235)
					color: #white border: winner_color accent: #teal font: font("Helvetica", 11, #bold);
			}

			// Top-right live Vote Share pie chart
			chart "Vote Share (%)" kind: pie
				position: {-286, 16} size: {270, 236}
				background: rgb(18, 25, 39, 224) color: rgb(236, 242, 252) axes: rgb(156, 180, 210) {
				loop cand over: candidate {
					data cand.label value: cand.percentage_vote color: cand.color;
				}
			}

			// Bottom-right live Shannon Entropy & Opinion Coverage series chart
			chart "Entropy & Coverage" kind: series
				position: {-286, -216} size: {270, 200}
				background: rgb(18, 25, 39, 224) color: rgb(236, 242, 252) axes: rgb(156, 180, 210) x_range: 75 {
				data "Entropy" value: entropy color: #deepskyblue marker: false;
				data "Coverage" value: space_coverage color: #mediumseagreen marker: false;
			}
		}
	}
}
