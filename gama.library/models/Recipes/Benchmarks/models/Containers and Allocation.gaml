/**
* Name: Benchmark - Containers and Allocation
* Description: Measures list/map allocation, copying, append/remove, filtering, collecting, sorting and casting.
*   Size levels grow source containers; an independently sized survivor ring bounds retained lists.
*   Operations levels increase churn at fixed retained size. See ../README.txt before high levels.
* Tags: benchmark, performance, containers, list, map, allocation, garbage_collection
*/
model BenchmarkContainersAndAllocation

import "Benchmark Protocol.gaml"

global {
	int base_size <- 1000;
	int base_operations <- 5;
	int base_survivors <- 8;
	string case_id <- "copy" among: ["copy", "filter", "collect", "sort", "map_lookup", "combined"];
	int container_size;
	int operations_per_cycle;
	int survivor_slots;
	int survivor_index <- 0;
	list<int> source;
	list<list<int>> survivors;
	map<int, int> lookup_source;

	init {
		if load_level < 0 or load_level > 10 or not (["size", "operations", "both"] contains load_axis)
			or base_size < 10 or base_operations < 1 or base_survivors < 1 {
			finished <- true;
			error "Invalid load request: level 0..10, axis size/operations/both, size >= 10 and positive operations/slots are required.";
		}
		if warmup_cycles < 0 or measured_cycles < 1 or sample_cycles < 1 {
			finished <- true;
			error "Warm-up must be non-negative; measured and sample cycle counts must be positive.";
		}
		int factor <- int(2 ^ load_level);
		int size_factor <- load_axis = "operations" ? 1 : factor;
		if float(base_size) * size_factor > 2147483647.0
			or float(base_operations) * (load_axis = "size" ? 1 : factor) > 2147483647.0 {
			finished <- true;
			error "Requested container size, retention or operation count exceeds the GAML integer range.";
		}
		container_size <- base_size * size_factor;
		// Retention is independently controlled; growing source size must not square retained capacity.
		survivor_slots <- base_survivors;
		operations_per_cycle <- base_operations * (load_axis = "size" ? 1 : factor);
		do prepare(workload: "containers", selected_case: case_id,
			description: "One selected container operation; combined retains the original allocation pipeline.",
			size: container_size, operations: operations_per_cycle, unit: "source_elements",
			units: float(container_size) * operations_per_cycle, settings: "survivor_slots=" + survivor_slots);
		if not finished {
			source <- reverse(range(0, container_size - 1));
			lookup_source <- source as_map (each::(each + 1));
			loop times: survivor_slots { add [] to: survivors; }
		}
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

	reflex allocate when: not finished {
		loop i from: 0 to: operations_per_cycle - 1 {
			list<int> result <- [];
			switch case_id {
				match "copy" { result <- copy(source); }
				match "filter" { result <- source where (each mod 3 = 0); }
				match "collect" { result <- source collect (each * 2 + 1); }
				match "sort" { result <- source sort_by each; }
				match "map_lookup" {
					loop key over: source { checksum <- checksum + lookup_source[key]; }
				}
				match "combined" {
					list<int> values <- copy(source);
					add cycle to: values;
					remove index: 0 from: values;
					list<int> selected <- values where (each mod 3 = 0);
					result <- (selected collect (each * 2 + 1)) sort_by (-each);
					map<int, int> lookup <- result as_map (each::(each + 1));
					list<float> converted <- list<float>(result);
					checksum <- checksum + sum(converted) + length(lookup) + lookup[result[0]];
				}
			}
			if case_id != "map_lookup" {
				checksum <- checksum + length(result) + first(result);
				survivors[survivor_index] <- result;
				survivor_index <- (survivor_index + 1) mod survivor_slots;
			}
		}
	}
}

experiment Benchmark mode: gui {
	float minimum_cycle_duration <- 0.0;

	parameter "Load level (factor 2^level)" var: load_level min: 0 max: 10;
	parameter "Load axis" var: load_axis among: ["size", "operations", "both"];
	parameter "Base source list size" var: base_size min: 10;
	parameter "Base operations per cycle" var: base_operations min: 1;
	parameter "Base retained list slots" var: base_survivors min: 1;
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
	parameter "Load axis" var: load_axis  <- "operations";
}

experiment Stress mode: batch parent: Replications repeat: 1 keep_seed: true parallel: false until: finished {
	parameter "Load axis" var: load_axis <- "both";
}

experiment Cases mode: batch parent: Replications repeat: 3 keep_seed: true parallel: false until: finished {
	parameter "Load level (factor 2^level)" var: load_level <- 0;
	parameter "Case" var: case_id among: ["copy", "filter", "collect", "sort", "map_lookup", "combined"];
}

experiment Profile mode: gui parent: Benchmark benchmark: true {
	parameter "Profiled" var: profiled <- true;
}
