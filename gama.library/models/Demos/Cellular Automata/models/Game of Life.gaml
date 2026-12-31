/**
* Name: Life
* Author: Gama Development Team
* Description: A GAMA implementation of Conway's Game of Life showcasing emergent phenomena across eight
*   curated experiments: Methuselahs (R-pentomino, Acorn, Diehard), Gosper Glider Gun with an Eater,
*   a four-gun Colliding Glider Guns reactor, a torus of Spaceships & Oscillators, twin Infinite Growth
*   switch engines, a HighLife (B36/S23) self-replicator, Self-Organized Criticality (Bak-Chen-Creutz
*   avalanche dynamics), and a tuned Random Soup.
*   At every step, each cell's next state follows configurable survival and birth neighbor rules (Conway's
*   default B3/S23: a live cell with 2 or 3 live neighbors survives; a dead cell with 3 live neighbors is born).
*   Uses bounded integer sampling for random soup initialization; seeded patterns differ from legacy rnd.
* Tags: grid, cellular_automaton, life, game_of_life, emergence, Conway, complexity, glider, highlife
*/
model life

// Declare the world as a torus or bounded environment
global torus: torus_environment {
	// Declare as torus or bounded grid (declared first so it initializes before shape/topology)
	bool torus_environment <- true;
	// Size of the environment (overridden per experiment)
	int environment_width <- 300 min: 10 max: 1000;
	int environment_height <- 300 min: 10 max: 1000;
	bool parallel <- true;
	// Initial live-cell density (%) used by Random Soup and Self-Organized Criticality
	int density <- 35 min: 1 max: 99;
	// Cycles between perturbations in Self-Organized Criticality (0 = trigger only on period-1/2 quiescence)
	int perturbation_interval <- 100 min: 0 max: 1000;
	int last_perturbation <- 0;
	// Seed choice for the Methuselahs experiment
	string methuselah_seed <- "R-pentomino" among: ["R-pentomino", "Acorn", "Diehard"];
	// Active scenario name (set by each experiment)
	string scenario <- "Random Soup";
	// Conditions to stay alive (S) and to be born (B)
	list<int> living_conditions <- [2, 3];
	list<int> birth_conditions <- [3];
	// 4-color state palette highlighting survival, births, and deaths
	rgb livingcolor <- #white;
	rgb dyingcolor <- #red;
	rgb emergingcolor <- #orange;
	rgb deadcolor <- #black;
	// Reference torus_environment here so attribute ordering initializes it before setTopology evaluates global's torus: facet
	geometry shape <- torus_environment ? rectangle(environment_width, environment_height) : rectangle(environment_width, environment_height);

	// ── Classic pattern templates ('O' = alive, '.' = dead) ──────────────────

	list<string> r_pentomino <- [
		".OO",
		"OO.",
		".O."
	];

	list<string> acorn <- [
		".O.....",
		"...O...",
		"OO..OOO"
	];

	list<string> diehard <- [
		"......O.",
		"OO......",
		".O...OOO"
	];

	// Period-30 glider gun firing southeast
	list<string> gosper_gun <- [
		"........................O...........",
		"......................O.O...........",
		"............OO......OO............OO",
		"...........O...O....OO............OO",
		"OO........O.....O...OO..............",
		"OO........O...O.OO....O.O...........",
		"..........O.....O.......O...........",
		"...........O...O....................",
		"............OO......................"
	];

	// Fishhook still life that cleanly absorbs southeast-bound gliders and recovers
	list<string> eater1 <- [
		"OO..",
		"O.O.",
		"..O.",
		"..OO"
	];

	// Lightweight, middleweight, and heavyweight spaceships (moving east)
	list<string> lwss <- [
		"O..O.",
		"....O",
		"O...O",
		".OOOO"
	];

	list<string> mwss <- [
		"..O...",
		"O...O.",
		".....O",
		"O....O",
		".OOOOO"
	];

	list<string> hwss <- [
		"..OO...",
		"O....O.",
		"......O",
		"O.....O",
		".OOOOOO"
	];

	// Classic oscillators: periods 3, 15, 8, and 8
	list<string> pulsar <- [
		"..OOO...OOO..",
		".............",
		"O....O.O....O",
		"O....O.O....O",
		"O....O.O....O",
		"..OOO...OOO..",
		".............",
		"..OOO...OOO..",
		"O....O.O....O",
		"O....O.O....O",
		"O....O.O....O",
		".............",
		"..OOO...OOO.."
	];

	list<string> pentadecathlon <- [
		"..O....O..",
		"OO.OOOO.OO",
		"..O....O.."
	];

	list<string> koks_galaxy <- [
		"OOOOOO.OO",
		"OOOOOO.OO",
		".......OO",
		"OO.....OO",
		"OO.....OO",
		"OO.....OO",
		"OO.......",
		"OO.OOOOOO",
		"OO.OOOOOO"
	];

	list<string> figure_eight <- [
		"OOO...",
		"OOO...",
		"OOO...",
		"...OOO",
		"...OOO",
		"...OOO"
	];

	// 13-cell block-laying switch engine (crawls northwest, leaving a permanent trail)
	list<string> block_switch_engine <- [
		"OOO.O",
		"O....",
		"...OO",
		".OO.O",
		"O.O.O"
	];

	// 12-cell self-replicator under HighLife (B36/S23)
	list<string> highlife_replicator <- [
		"..OOO",
		".O..O",
		"O...O",
		"O..O.",
		"OOO.."
	];

	// ── Pattern stamping and scenario loaders ────────────────────────────────

	// Stamp an ASCII pattern onto the grid; wraps on torus and safely clips on bounded boards
	action stamp(list<string> pattern, int origin_x, int origin_y, bool flip_x <- false, bool flip_y <- false) {
		int ph <- length(pattern);
		int pw <- 0;
		loop r over: pattern {
			if (length(r) > pw) {
				pw <- length(r);
			}
		}
		loop dy from: 0 to: ph - 1 {
			string row <- pattern[dy];
			loop dx from: 0 to: length(row) - 1 {
				if ((row at dx) = "O") {
					int rx <- flip_x ? (pw - 1 - dx) : dx;
					int ry <- flip_y ? (ph - 1 - dy) : dy;
					int cx <- origin_x + rx;
					int cy <- origin_y + ry;
					if (torus_environment) {
						// Double modulo ensures negative coordinates wrap cleanly into [0, size - 1]
						cx <- ((cx mod environment_width) + environment_width) mod environment_width;
						cy <- ((cy mod environment_height) + environment_height) mod environment_height;
						life_cell c <- life_cell[cx, cy];
						c.alive <- true;
						c.color <- livingcolor;
					} else if (cx >= 0 and cx < environment_width and cy >= 0 and cy < environment_height) {
						life_cell c <- life_cell[cx, cy];
						c.alive <- true;
						c.color <- livingcolor;
					}
				}
			}
		}
	}

	action load_scenario(string n) {
		scenario <- n;
		last_perturbation <- 0;
		switch n {
			match "Methuselahs" { do init_methuselahs(); }
			match "Gosper Glider Gun" { do init_gosper_gun(); }
			match "Colliding Glider Guns" { do init_colliding_guns(); }
			match "Spaceships & Oscillators" { do init_spaceships_and_oscillators(); }
			match "Infinite Growth" { do init_infinite_growth(); }
			match "HighLife Replicator" { do init_highlife_replicator(); }
			match "Self-Organized Criticality" { do init_random_soup(); }
			default { do init_random_soup(); }
		}
		do describe_scenario();
	}

	action init_methuselahs() {
		int cx <- environment_width div 2;
		int cy <- environment_height div 2;
		switch methuselah_seed {
			match "Acorn" { do stamp(acorn, cx, cy); }
			match "Diehard" { do stamp(diehard, cx, cy); }
			default { do stamp(r_pentomino, cx, cy); }
		}
	}

	action init_gosper_gun() {
		do stamp(gosper_gun, 10, 10);
		// Gliders travel along (x + k, y + k) in the same phase every 4 steps; align Eater 1 on that diagonal
		int k <- max(0, min(environment_width - 60, environment_height - 45));
		do stamp(eater1, 45 + k, 31 + k);
	}

	action init_colliding_guns() {
		// Exact 231-cell horizontal separation synchronizes opposing period-30 streams into period-60 mid-air reactors
		int lx <- max(5, (environment_width - 267) div 2);
		int rx <- lx + 231;
		int ty <- 15;
		int by <- max(ty + 200, environment_height - 24);
		do stamp(gosper_gun, lx, ty);
		do stamp(gosper_gun, rx, ty, true, false);
		do stamp(gosper_gun, lx, by, false, true);
		do stamp(gosper_gun, rx, by, true, true);
	}

	action init_spaceships_and_oscillators() {
		// Upper half: alternating eastbound and westbound spaceship fleets in collision-free horizontal lanes
		loop x over: [20, 95, 170, 245] {
			do stamp(lwss, x, 14);
			do stamp(mwss, x + 15, 34, true, false);
			do stamp(hwss, x + 30, 56);
			do stamp(lwss, x + 45, 78, true, false);
			do stamp(mwss, x + 10, 98);
			do stamp(hwss, x + 25, 120, true, false);
		}
		// Lower half: gallery of classic oscillators (periods 3, 15, 8, and 8)
		loop ox over: [30, 100, 170, 240] {
			do stamp(pulsar, ox, 165);
			do stamp(pentadecathlon, ox + 2, 205);
			do stamp(koks_galaxy, ox + 2, 232);
			do stamp(figure_eight, ox + 4, 266);
		}
	}

	action init_infinite_growth() {
		int cx <- environment_width div 2;
		int cy <- environment_height div 2;
		// Two 13-cell block-laying switch engines placed back-to-back crawl diagonally outward forever
		do stamp(block_switch_engine, cx - 12, cy - 12);
		do stamp(block_switch_engine, cx + 12, cy + 12, true, true);
	}

	action init_highlife_replicator() {
		do stamp(highlife_replicator, (environment_width div 2) - 2, (environment_height div 2) - 2);
	}

	action init_random_soup() {
		ask life_cell parallel: parallel {
			alive <- rnd(100, true) < density;
			color <- alive ? livingcolor : deadcolor;
		}
	}

	action describe_scenario() {
		write "=== Conway's Game of Life: " + scenario + " (" + environment_width + "x" + environment_height
			+ ", B" + birth_conditions + "/S" + living_conditions + ") ===";
		switch scenario {
			match "Methuselahs" {
				write "Seed: " + methuselah_seed + ". Tiny 5-7 cell seeds that trigger prolonged chaotic cascades: "
					+ "R-pentomino (1,103 gens), Acorn (5,206 gens), or Diehard (vanishes at gen 130).";
			}
			match "Gosper Glider Gun" {
				write "A finite period-30 oscillator continuously emits gliders along a diagonal stream into a fishhook Eater "
					+ "that absorbs every glider and recovers intact.";
			}
			match "Colliding Glider Guns" {
				write "Four symmetric Gosper Glider Guns fire opposing period-30 glider streams that synthesize and annihilate "
					+ "structures mid-air, creating emergent period-60 reactors.";
			}
			match "Spaceships & Oscillators" {
				write "Top: eastbound and westbound LWSS, MWSS, and HWSS fleets cruising across the torus. "
					+ "Bottom: Pulsar (p3), Pentadecathlon (p15), Kok's Galaxy (p8), and Figure-Eight (p8) oscillators.";
			}
			match "Infinite Growth" {
				write "Two 13-cell block-laying switch engines crawl diagonally in opposite directions, proving unbounded "
					+ "population growth from a tiny finite seed.";
			}
			match "HighLife Replicator" {
				write "Adding a single birth rule (B36/S23) turns this 12-cell seed into a self-replicator that doubles in "
					+ "Pascal's triangle mod 2 (2, 4, 8, 16, 32 copies) before wrapping into fractal waves.";
			}
			match "Self-Organized Criticality" {
				write "Bak-Chen-Creutz driven Game of Life: tiny 5-cell perturbations drop into the ash field whenever the "
					+ "board reaches period-1/2 quiescence (or every " + perturbation_interval + " steps), driving avalanches of all sizes.";
			}
			default {
				write "Random soup at " + density + "% density: watch spontaneous gliders, oscillators, and competing domains emerge.";
			}
		}
	}

	// Runs before generation so stamped perturbations are read on the current tick rather than overwritten by update: new_state
	reflex soc_perturbation when: scenario = "Self-Organized Criticality" and cycle > 2 {
		bool quiescent <- (life_cell first_with each.active) = nil;
		bool periodic <- (perturbation_interval > 0) and ((cycle - last_perturbation) >= perturbation_interval);
		if (quiescent or periodic) {
			int px <- rnd(environment_width - 1);
			int py <- rnd(environment_height - 1);
			do stamp(r_pentomino, px, py, flip(0.5), flip(0.5));
			last_perturbation <- cycle;
		}
	}

	// Ask every life_cell to compute its next state synchronously
	reflex generation {
		ask life_cell parallel: parallel {
			do evolve();
		}
	}
}

// Grid species representing the cellular automaton
grid life_cell width: environment_width height: environment_height neighbors: 8 use_individual_shapes: false use_regular_agents: false use_neighbors_cache: false parallel: parallel {
	bool prev_alive <- false;
	bool active <- true;
	bool new_state;
	list<life_cell> neighbours <- self neighbors_at 1;
	bool alive <- false update: new_state;
	rgb color <- deadcolor;

	// Compute the next state from current living neighbours without mutating alive until the grid update phase
	action evolve() {
		int living <- neighbours count each.alive;
		if alive {
			new_state <- living in living_conditions;
			color <- new_state ? livingcolor : dyingcolor;
		} else {
			new_state <- living in birth_conditions;
			color <- new_state ? emergingcolor : deadcolor;
		}
		// Comparing s(t+1) with s(t-1) treats both static still lifes and period-2 blinkers as quiescent
		active <- (new_state != prev_alive);
		prev_alive <- alive;
	}
}

// ── Shared base experiment and curated emergence presets ─────────────────────

experiment Base mode: gui autorun: true virtual: true {
	category "About" expanded: true;
	category "Board" expanded: true;
	category "Cells" expanded: true;
	category "Colors" expanded: false;

	parameter "Run in parallel:" var: parallel category: "Board";
	parameter "Width:" var: environment_width category: "Board";
	parameter "Height:" var: environment_height category: "Board";
	parameter "Torus?:" var: torus_environment category: "Board";
	parameter "Numbers of live neighbours required to stay alive:" var: living_conditions category: "Cells";
	parameter "Numbers of live neighbours required to become alive:" var: birth_conditions category: "Cells";
	parameter "Color of live cells:" var: livingcolor category: "Colors";
	parameter "Color of dying cells:" var: dyingcolor category: "Colors";
	parameter "Color of emerging cells:" var: emergingcolor category: "Colors";
	parameter "Color of dead cells:" var: deadcolor category: "Colors";

	output {
		display Life renderer: opengl4 axes: false antialias: false background: #black {
			grid life_cell;
		}
	}
}

experiment "Methuselahs" mode: gui parent: Base autorun: true {
	text "A 5-7 cell seed erupts into thousands of generations of chaos, escaping gliders, and reigniting cascades on a torus." category: "About";
	parameter "Width:" var: environment_width <- 400 category: "Board";
	parameter "Height:" var: environment_height <- 400 category: "Board";
	parameter "Torus?:" var: torus_environment <- true category: "Board";
	parameter "Methuselah seed:" var: methuselah_seed <- "R-pentomino" category: "Cells";

	init {
		ask simulation { do load_scenario("Methuselahs"); }
	}
}

experiment "Gosper Glider Gun" mode: gui parent: Base autorun: true {
	text "A finite period-30 oscillator emits a continuous diagonal river of gliders into a fishhook Eater that absorbs each one cleanly." category: "About";
	parameter "Width:" var: environment_width <- 260 category: "Board";
	parameter "Height:" var: environment_height <- 200 category: "Board";
	parameter "Torus?:" var: torus_environment <- false category: "Board";

	init {
		ask simulation { do load_scenario("Gosper Glider Gun"); }
	}
}

experiment "Colliding Glider Guns" mode: gui parent: Base autorun: true {
	text "Four symmetric Gosper Glider Guns fire opposing period-30 streams that collide mid-air into twin period-60 synthesis/annihilation reactors." category: "About";
	parameter "Width:" var: environment_width <- 300 category: "Board";
	parameter "Height:" var: environment_height <- 280 category: "Board";
	parameter "Torus?:" var: torus_environment <- false category: "Board";

	init {
		ask simulation { do load_scenario("Colliding Glider Guns"); }
	}
}

experiment "Spaceships & Oscillators" mode: gui parent: Base autorun: true {
	text "Fleets of LWSS, MWSS, and HWSS cruise endlessly in opposing lanes above a gallery of Pulsar, Pentadecathlon, Kok's Galaxy, and Figure-Eight oscillators." category: "About";
	parameter "Width:" var: environment_width <- 300 category: "Board";
	parameter "Height:" var: environment_height <- 300 category: "Board";
	parameter "Torus?:" var: torus_environment <- true category: "Board";

	init {
		ask simulation { do load_scenario("Spaceships & Oscillators"); }
	}
}

experiment "Infinite Growth" mode: gui parent: Base autorun: true {
	text "Two 13-cell block-laying switch engines crawl diagonally away from the center, leaving permanent trails and proving unbounded growth." category: "About";
	parameter "Width:" var: environment_width <- 500 category: "Board";
	parameter "Height:" var: environment_height <- 500 category: "Board";
	parameter "Torus?:" var: torus_environment <- false category: "Board";

	init {
		ask simulation { do load_scenario("Infinite Growth"); }
	}
}

experiment "HighLife Replicator" mode: gui parent: Base autorun: true {
	text "Changing one birth rule (B36/S23) turns a 12-cell seed into a self-replicator that clones itself across the torus in a Sierpinski pattern." category: "About";
	parameter "Width:" var: environment_width <- 300 category: "Board";
	parameter "Height:" var: environment_height <- 300 category: "Board";
	parameter "Torus?:" var: torus_environment <- true category: "Board";
	parameter "Numbers of live neighbours required to become alive:" var: birth_conditions <- [3, 6] category: "Cells";

	init {
		ask simulation { do load_scenario("HighLife Replicator"); }
	}
}

experiment "Self-Organized Criticality" mode: gui parent: Base autorun: true {
	text "Inspired by Bak, Chen & Creutz (1989): tiny 5-cell perturbations drop into the ash field whenever activity settles (or every N steps), driving avalanches of all sizes." category: "About";
	parameter "Width:" var: environment_width <- 400 category: "Board";
	parameter "Height:" var: environment_height <- 400 category: "Board";
	parameter "Torus?:" var: torus_environment <- true category: "Board";
	parameter "Initial density of live cells:" var: density <- 25 category: "Cells" unit: "%";
	parameter "Perturbation interval (0 = quiescence only):" var: perturbation_interval <- 100 category: "Cells";

	init {
		ask simulation { do load_scenario("Self-Organized Criticality"); }
	}
}

experiment "Random Soup" mode: gui parent: Base autorun: true {
	text "Classic random soup at 35% initial density on a 500x500 torus, large and dense enough to sustain spontaneous gliders and competing domains." category: "About";
	parameter "Width:" var: environment_width <- 500 category: "Board";
	parameter "Height:" var: environment_height <- 500 category: "Board";
	parameter "Torus?:" var: torus_environment <- true category: "Board";
	parameter "Initial density of live cells:" var: density <- 35 category: "Cells" unit: "%";

	init {
		ask simulation { do load_scenario("Random Soup"); }
	}
}
