/**
* Name: Benchmark - Matrix Computation
* Description: Measures dense float-matrix arithmetic, transposition, reduction and indexed updates.
*   Size levels double matrix area; Operations doubles iterations; Stress increases both.
*   Dense temporaries deliberately put pressure on the heap. See ../README.txt before high levels.
* Tags: benchmark, performance, matrix, arithmetic, numerical
*/
model BenchmarkMatrixComputation

import "Benchmark Protocol.gaml"

global {
	int base_side <- 64;
	int base_operations <- 5;
	string case_id <- "arithmetic" among: ["arithmetic", "transpose", "reduction", "combined"];
	int matrix_size;
	int operations_per_cycle;
	matrix<float> values;
	matrix<float> forcing;

	init {
		if load_level < 0 or load_level > 10 or not (["size", "operations", "both"] contains load_axis)
			or base_side < 2 or base_operations < 1 {
			finished <- true;
			error "Invalid load request: level 0..10, axis size/operations/both, side >= 2 and positive operations are required.";
		}
		if warmup_cycles < 0 or measured_cycles < 1 or sample_cycles < 1 {
			finished <- true;
			error "Warm-up must be non-negative; measured and sample cycle counts must be positive.";
		}
		int factor <- int(2 ^ load_level);
		if float(base_side) * base_side * (load_axis = "operations" ? 1 : factor) > 2147483647.0
			or float(base_operations) * (load_axis = "size" ? 1 : factor) > 2147483647.0 {
			finished <- true;
			error "Requested matrix area or operation count exceeds the GAML integer range.";
		}
		matrix_size <- int(base_side * sqrt(load_axis = "operations" ? 1 : factor));
		operations_per_cycle <- base_operations * (load_axis = "size" ? 1 : factor);
		do prepare(workload: "matrices", selected_case: case_id,
			description: "Dense matrix operation including temporaries, not matrix multiplication or FLOPs.",
			size: matrix_size, operations: operations_per_cycle, unit: "cells",
			units: float(matrix_size) * matrix_size * operations_per_cycle,
			settings: "side=" + matrix_size + ";persistent_matrices=2");
		if not finished {
			values <- {matrix_size, matrix_size} matrix_with 0.0;
			forcing <- {matrix_size, matrix_size} matrix_with 0.0;
			loop x from: 0 to: matrix_size - 1 {
				loop y from: 0 to: matrix_size - 1 {
					values[{x, y}] <- rnd(1.0);
					forcing[{x, y}] <- (x + y + 1.0) / matrix_size;
				}
			}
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

	reflex compute when: not finished {
		loop times: operations_per_cycle {
			switch case_id {
				match "arithmetic" { values <- (values * 0.99 + forcing) / 1.01; }
				match "transpose" { values <- transpose(values); }
				match "reduction" { checksum <- checksum + sum(values); }
				match "combined" {
					values <- (transpose(values) * 0.99 + forcing) / 1.01;
					int diagonal <- cycle mod matrix_size;
					values[{diagonal, diagonal}] <- values[{diagonal, diagonal}] + 0.001;
					checksum <- checksum + sum(values);
				}
			}
			checksum <- checksum + values[{0, 0}];
		}
	}
}

experiment Benchmark mode: gui {
	float minimum_cycle_duration <- 0.0;

	parameter "Load level (factor 2^level)" var: load_level min: 0 max: 10;
	parameter "Load axis" var: load_axis among: ["size", "operations", "both"];
	parameter "Base matrix side" var: base_side min: 2;
	parameter "Base operations per cycle" var: base_operations min: 1;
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
	parameter "Case" var: case_id among: ["arithmetic", "transpose", "reduction", "combined"];
}

experiment Profile mode: gui parent: Benchmark benchmark: true {
	parameter "Profiled" var: profiled <- true;
}
