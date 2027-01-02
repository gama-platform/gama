/**
* Name: Benchmark - Spatial Queries
* Description: Separates static radius/nearest queries, moving-index queries and a combined stress case.
*   Size levels increase population at fixed world area and radius, so neighborhoods become denser.
*   Operations levels increase query count. See ../README.txt before running high levels.
* Tags: benchmark, performance, spatial, geometry, topology
*/
model BenchmarkSpatialQueries

import "Benchmark Protocol.gaml"

global {
	geometry shape <- square(1000);
	int base_population <- 2000;
	int base_queries <- 20;
	string case_id <- "radius" among: ["radius", "nearest", "moving_radius", "combined"];
	int population_size;
	int queries_per_cycle;
	float query_radius <- 20.0;

	init {
		if load_level < 0 or load_level > 10 or not (["size", "operations", "both"] contains load_axis)
			or base_population < 1 or base_queries < 1 or query_radius <= 0.0 {
			finished <- true;
			error "Invalid load request: level 0..10, axis size/operations/both and positive bases/radius are required.";
		}
		if warmup_cycles < 0 or measured_cycles < 1 or sample_cycles < 1 {
			finished <- true;
			error "Warm-up must be non-negative; measured and sample cycle counts must be positive.";
		}
		int factor <- int(2 ^ load_level);
		if float(base_population) * (load_axis = "operations" ? 1 : factor) > 2147483647.0
			or float(base_queries) * (load_axis = "size" ? 1 : factor) > 2147483647.0 {
			finished <- true;
			error "Requested population or query count exceeds the GAML integer range.";
		}
		population_size <- base_population * (load_axis = "operations" ? 1 : factor);
		queries_per_cycle <- base_queries * (load_axis = "size" ? 1 : factor);
		do prepare(workload: "spatial", selected_case: case_id,
			description: "Spatial queries in a fixed-area world; movement only in moving_radius and combined.",
			size: population_size, operations: queries_per_cycle, unit: "queries",
			units: float(queries_per_cycle), settings: "world_side=1000;radius=" + query_radius);
		if not finished { create site number: population_size; }
	}

	reflex measure when: not finished {
		do sample_boundary(age: cycle);
		if completed_cycles = measured_cycles and not reporting_failed {
			finished <- true;
			do report(phase: "RESULT");
			if pause_at_end {
				experiment.pause();
			}
		}
	}

	reflex query when: not finished {
		loop times: queries_per_cycle {
			point target <- {rnd(1000.0), rnd(1000.0)};
			if case_id = "nearest" or case_id = "combined" {
				site nearest <- site closest_to target;
				checksum <- checksum + (nearest distance_to target);
			}
			if case_id != "nearest" {
				list<site> nearby <- (target neighbors_at query_radius) of_species site;
				checksum <- checksum + length(nearby);
			}
			if case_id = "combined" {
				geometry clipped <- (circle(query_radius) at_location target) intersection shape;
				checksum <- checksum + clipped.area;
			}
		}
	}
}

species site parallel: false {
	init {
		location <- {rnd(1000.0), rnd(1000.0)};
	}

	reflex move when: not finished and (case_id = "moving_radius" or case_id = "combined") {
		point next_location <- location + {0.75, 0.5};
		location <- {next_location.x >= 1000.0 ? next_location.x - 1000.0 : next_location.x,
			next_location.y >= 1000.0 ? next_location.y - 1000.0 : next_location.y};
	}
}

experiment Benchmark mode: gui {
	float minimum_cycle_duration <- 0.0;

	parameter "Load level (factor 2^level)" var: load_level min: 0 max: 10;
	parameter "Load axis" var: load_axis among: ["size", "operations", "both"];
	parameter "Base population" var: base_population min: 1;
	parameter "Base queries per cycle" var: base_queries min: 1;
	parameter "Query radius" var: query_radius min: 1.0 max: 500.0;
	parameter "Warm-up cycles" var: warmup_cycles min: 0;
	parameter "Measured cycles" var: measured_cycles min: 1;
	parameter "Cycles per sample" var: sample_cycles min: 1;
	parameter "Case" var: case_id;
	parameter "CSV directory" var: output_directory;
	parameter "Source revision (manual)" var: revision_label;
	parameter "Machine/JVM notes (manual)" var: environment_label;
	parameter "Random seed" var: benchmark_seed;
}

experiment Replications mode: batch repeat: 3 keep_seed: true parallel: false
	until: finished {
	float minimum_cycle_duration <- 0.0;

	parameter "Load level (factor 2^level)" var: load_level among: [0, 1, 2, 3, 4, 5];
	parameter "Load axis" var: load_axis <- "size";
	parameter "Pause at completion" var: pause_at_end <- false explore: false;
	parameter "Execution mode" var: execution_mode <- "batch";
}

experiment Operations mode: batch parent: Replications repeat: 3 keep_seed: true parallel: false until: finished {
	parameter "Load axis" var: load_axis <- "operations";
}

experiment Stress mode: batch parent: Replications repeat: 1 keep_seed: true parallel: false until: finished {
	parameter "Load axis" var: load_axis <- "both";
}

experiment Cases mode: batch parent: Replications repeat: 3 keep_seed: true parallel: false until: finished {
	parameter "Load level (factor 2^level)" var: load_level <- 0;
	parameter "Case" var: case_id among: ["radius", "nearest", "moving_radius", "combined"];
}

experiment Profile mode: gui parent: Benchmark benchmark: true {
	parameter "Profiled" var: profiled <- true;
}
