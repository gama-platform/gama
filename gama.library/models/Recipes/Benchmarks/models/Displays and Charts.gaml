/**
* Name: Benchmark - Displays and Charts
* Description: Separates synchronized 2D, OpenGL, chart and combined output from simulation-only cycles.
*   Use the GUI, keep selected displays visible, and do not interact during a run.
*   Defaults to one level; increasing last_level enables a history-retaining stress ramp.
*   Operations levels instead repeat geometry drawing; chart history is retained across plateaus.
*   See ../README.txt for display-size controls, timing boundaries and comparison constraints.
* Tags: benchmark, performance, display, 2d, 3d, opengl, chart
*/
model BenchmarkDisplaysAndCharts

import "Benchmark Protocol.gaml"

global {
	geometry shape <- square(1000);
	int base_population <- 500;
	int base_series <- 4;
	int base_draw_copies <- 1;
	int first_level <- 0;
	int last_level <- 0;
	string case_id <- "2d";
	int population_size;
	int series_count;
	int draw_copies;
	int stage_started_cycle <- 0;
	list<string> series_names;
	list<float> series_values;

	init {
		if not (["size", "operations", "both"] contains load_axis)
			or base_population < 1 or base_series < 1 or base_draw_copies < 1 {
			finished <- true;
			error "Invalid load request: axis size/operations/both and positive bases are required.";
		}
		if warmup_cycles < 0 or measured_cycles < 1 or sample_cycles < 1 {
			finished <- true;
			error "Warm-up must be non-negative; measured and sample cycle counts must be positive.";
		}
		if first_level < 0 or last_level > 10 or last_level < first_level {
			finished <- true;
			error "Load levels must satisfy 0 <= first <= last <= 10.";
		}
		load_level <- first_level;
		do configure_load();
	}

	reflex measure when: not finished {
		int stage_age <- cycle - stage_started_cycle;
		do sample_boundary(age: stage_age);
		if completed_cycles = measured_cycles and not reporting_failed {
			checksum <- sum(particle collect (each.location.x + each.location.y + each.height));
			do report(phase: "RESULT");
			if load_level = last_level {
				finished <- true;
				experiment.pause();
			} else {
				load_level <- load_level + 1;
				stage_started_cycle <- cycle;
				completed_cycles <- 0;
				elapsed_ms <- 0.0;
				max_cycle_ms <- 0.0;
				peak_used_mb <- 0.0;
				checksum <- 0.0;
				do configure_load();
				// With no warm-up, the next plateau starts in this same cycle.
				if warmup_cycles = 0 {
					last_boundary_at <- gama.machine_time;
				}
			}
		}
	}

	action configure_load() {
		int factor <- int(2 ^ load_level);
		int size_factor <- load_axis = "operations" ? 1 : factor;
		if float(base_population) * size_factor > 2147483647.0 or float(base_series) * size_factor > 2147483647.0
			or float(base_draw_copies) * (load_axis = "size" ? 1 : factor) > 2147483647.0 {
			finished <- true;
			error "Requested population, series or draw count exceeds the GAML integer range.";
		}
		population_size <- base_population * size_factor;
		series_count <- base_series * size_factor;
		draw_copies <- base_draw_copies * (load_axis = "size" ? 1 : factor);
		if not report_opened {
			do prepare(workload: "displays", selected_case: case_id,
				description: "Complete synchronized cycles including simulation and selected output; not GPU-only time or FPS.",
				size: population_size, operations: draw_copies, unit: "particle_steps",
				units: float(population_size),
				settings: "series=" + series_count + ";draw_copies=" + draw_copies
					+ ";first_level=" + first_level + ";last_level=" + last_level);
		} else {
			workload_size <- population_size;
			repetitions <- draw_copies;
			work_per_cycle <- float(population_size);
			configuration <- "series=" + series_count + ";draw_copies=" + draw_copies
				+ ";first_level=" + first_level + ";last_level=" + last_level;
			do report(phase: "START");
		}
		if not finished {
			series_names <- range(0, series_count - 1) collect ("series_" + each);
			series_values <- range(0, series_count - 1) collect 0.0;
			create particle number: population_size - length(particle);
		}
	}

	reflex update_series when: not finished and (case_id = "charts" or case_id = "combined") {
		series_values <- range(0, series_count - 1) collect sin(cycle * 2.0 + each * 15.0);
	}
}

species particle parallel: false {
	float height <- rnd(2.0, 20.0);
	rgb color <- rgb(rnd(255), rnd(255), rnd(255));

	init {
		location <- {rnd(1000.0), rnd(1000.0)};
		shape <- square(6);
	}

	reflex move when: not finished {
		point next_location <- location + {1.0, 0.5};
		location <- {next_location.x >= 1000.0 ? next_location.x - 1000.0 : next_location.x,
			next_location.y >= 1000.0 ? next_location.y - 1000.0 : next_location.y};
		height <- 10.0 + 8.0 * sin(cycle + index);
	}

	aspect flat {
		loop i from: 0 to: draw_copies - 1 {
			draw shape at: location + {i mod 8, i div 8} color: color;
		}
	}

	aspect solid {
		loop i from: 0 to: draw_copies - 1 {
			draw shape at: location + {i mod 8, i div 8} color: color depth: height;
		}
	}
}

// Display virtuality is a literal inheritance flag, not a runtime visibility condition.
experiment Settings mode: gui virtual: true {
	float minimum_cycle_duration <- 0.0;

	parameter "First load level" var: first_level min: 0 max: 10;
	parameter "Last load level" var: last_level min: 0 max: 10;
	parameter "Load axis" var: load_axis among: ["size", "operations", "both"];
	parameter "Base particles" var: base_population min: 1;
	parameter "Base chart series" var: base_series min: 1;
	parameter "Base draws per particle and view" var: base_draw_copies min: 1;
	parameter "Warm-up cycles" var: warmup_cycles min: 0;
	parameter "Measured cycles" var: measured_cycles min: 1;
	parameter "Cycles per sample" var: sample_cycles min: 1;
	parameter "CSV directory" var: output_directory;
	parameter "Source revision (manual)" var: revision_label;
	parameter "Machine/JVM notes (manual)" var: environment_label;
	parameter "Random seed" var: benchmark_seed;

}

experiment Benchmark mode: gui parent: Settings {
	parameter "Case" var: case_id <- "2d" among: ["2d"];
	output synchronized: true {
		layout #split;
		display "2D" renderer: 2d {
			species particle aspect: flat;
		}
	}
}

experiment SimulationOnly mode: gui parent: Settings {
	parameter "Case" var: case_id <- "simulation_only" among: ["simulation_only"];
}

experiment OpenGL mode: gui parent: Settings {
	parameter "Case" var: case_id <- "opengl" among: ["opengl"];
	output synchronized: true {
		display "3D" renderer: opengl {
			species particle aspect: solid;
		}
	}
}

experiment Charts mode: gui parent: Settings {
	parameter "Case" var: case_id <- "charts" among: ["charts"];
	output synchronized: true {
		display "Charts" renderer: 3d {
			chart "Time series" kind: series {
				datalist legend: series_names value: series_values;
			}
		}
	}
}

experiment Combined mode: gui parent: Settings {
	parameter "Case" var: case_id <- "combined" among: ["combined"];
	output synchronized: true {
		layout #split;
		display "2D" renderer: 2d { species particle aspect: flat; }
		display "3D" renderer: opengl { species particle aspect: solid; }
		display "Charts" renderer: 3d {
			chart "Time series" kind: series {
				datalist legend: series_names value: series_values;
			}
		}
	}
}

experiment Profile mode: gui parent: Benchmark benchmark: true {
	parameter "Profiled" var: profiled <- true;
}
