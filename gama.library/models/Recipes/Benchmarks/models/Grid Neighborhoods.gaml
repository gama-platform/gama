/**
* Name: Benchmark - Grid Neighborhoods
* Description: Bounded grids: independent cell updates versus four/eight-neighbor reads.
*   Grid creation is automatic and excluded; neighborhoods read immutable inputs.
* Tags: benchmark, performance, grid, environment, neighborhood
*/
model BenchmarkGridNeighborhoods

import "Benchmark Protocol.gaml"

global {
	geometry shape <- square(1000);
	int base_side <- 32;
	int base_operations <- 5;
	string case_id <- "neighbors4" among: ["cell_update", "neighbors4", "neighbors8"];
	// Grid dimensions must be available before init, when GAMA creates the grid population.
	int grid_side <- int(base_side * sqrt(load_axis = "operations" ? 1 : 2 ^ load_level));
	int operations_per_cell;

	init {
		do check_load(size: base_side, operations: base_operations);
		if not finished {
			if float(grid_side) * grid_side > 2147483646.0 {
				finished <- true;
				error "Requested grid area exceeds the integer range.";
			} else {
				operations_per_cell <- base_operations * (load_axis = "size" ? 1 : int(2 ^ load_level));
				do prepare(workload: "grid", selected_case: case_id,
					description: "Sequential cell scheduling and selected update; bounded grid, immutable neighbor inputs.",
					size: grid_side, operations: operations_per_cell, unit: "cell_updates",
					units: float(grid_side) * grid_side * operations_per_cell,
					settings: "side=" + grid_side + ";cells=" + length(cell) + ";boundary=bounded");
			}
		}
	}

	reflex measure when: not finished {
		do sample_boundary(age: cycle);
		if completed_cycles = measured_cycles and not reporting_failed {
			finished <- true;
			checksum <- sum(cell collect each.value);
			do report(phase: "RESULT");
			if pause_at_end { experiment.pause(); }
		}
	}
}

grid cell width: grid_side height: grid_side neighbors: (case_id = "neighbors8" ? 8 : 4) parallel: false {
	float input_value <- (grid_x + grid_y + 1.0) / grid_side;
	float value <- 0.0;
	reflex compute when: not finished {
		loop times: operations_per_cell {
			if case_id = "cell_update" {
				value <- value * 0.99 + input_value;
			} else {
				// Using immutable inputs avoids order-dependent asynchronous diffusion.
				value <- value * 0.99 + sum(neighbors collect each.input_value);
			}
		}
	}
}

experiment Benchmark mode: gui {
	float minimum_cycle_duration <- 0.0;
	parameter "Case" var: case_id;
	parameter "Base grid side (area doubles per level)" var: base_side min: 2 max: 256;
	parameter "Base repetitions per cell" var: base_operations min: 1;
	parameter "Load level" var: load_level min: 0 max: 6;
	parameter "Load axis" var: load_axis;
	parameter "Warm-up cycles" var: warmup_cycles min: 0;
	parameter "Measured cycles" var: measured_cycles min: 1;
	parameter "Cycles per sample" var: sample_cycles min: 1;
	parameter "Random seed" var: benchmark_seed;
	parameter "Source revision (manual)" var: revision_label;
	parameter "Machine/JVM notes (manual)" var: environment_label;
	parameter "CSV directory" var: output_directory;
}

experiment Replications mode: batch repeat: 3 keep_seed: true parallel: false until: finished {
	float minimum_cycle_duration <- 0.0;
	parameter "Level" var: load_level among: [0, 1, 2, 3];
	parameter "Axis" var: load_axis <- "size";
	parameter "Pause" var: pause_at_end <- false explore: false;
	parameter "Mode" var: execution_mode <- "batch";
}

experiment Cases mode: batch parent: Replications repeat: 3 keep_seed: true parallel: false until: finished {
	parameter "Level" var: load_level <- 0;
	parameter "Case" var: case_id among: ["cell_update", "neighbors4", "neighbors8"];
}

experiment Profile mode: gui parent: Benchmark benchmark: true {
	parameter "Profiled" var: profiled <- true;
}
