/**
* Name: Benchmark - Loops and Arithmetic
* Description: Compares equivalent reductions and a separate transcendental-math workload.
*   No agents, display or per-iteration I/O. See ../README.txt.
* Tags: benchmark, performance, loop, arithmetic, computation
*/
model BenchmarkLoopsAndArithmetic

import "Benchmark Protocol.gaml"

global {
	int base_size <- 1000;
	int base_operations <- 10;
	string case_id <- "indexed" among: ["indexed", "over", "while", "aggregate", "transcendentals"];
	list<float> values;
	int item_count;
	int operations_per_cycle;

	init {
		do check_load(size: base_size, operations: base_operations);
		if not finished {
			int factor <- int(2 ^ load_level);
			item_count <- base_size * (load_axis = "operations" ? 1 : factor);
			operations_per_cycle <- base_operations * (load_axis = "size" ? 1 : factor);
			do prepare(workload: "loops", selected_case: case_id,
				description: "Sum a fixed float list using selected loop syntax; transcendental case does different work.",
				size: item_count, operations: operations_per_cycle, unit: "elements",
				units: float(item_count) * operations_per_cycle, settings: "input=i/size;accumulator=float");
			if not finished { values <- range(0, item_count - 1) collect (float(each) / item_count); }
		}
	}

	reflex measure when: not finished {
		do sample_boundary(age: cycle);
		if completed_cycles = measured_cycles and not reporting_failed {
			finished <- true;
			do report(phase: "RESULT");
			if pause_at_end { experiment.pause(); }
		}
	}

	reflex compute when: not finished {
		loop times: operations_per_cycle {
			float total <- 0.0;
			switch case_id {
				match "indexed" {
					loop i from: 0 to: item_count - 1 { total <- total + values[i]; }
				}
				match "over" {
					loop value over: values { total <- total + value; }
				}
				match "while" {
					int i <- 0;
					loop while: i < item_count {
						total <- total + values[i];
						i <- i + 1;
					}
				}
				match "aggregate" { total <- sum(values); }
				match "transcendentals" {
					// GAML trigonometric arguments are degrees.
					loop value over: values { total <- total + sin(value * 360.0) + sqrt(value + 1.0); }
				}
			}
			checksum <- checksum + total;
		}
	}
}

experiment Benchmark mode: gui {
	float minimum_cycle_duration <- 0.0;
	parameter "Case" var: case_id;
	parameter "Base list length" var: base_size min: 1;
	parameter "Base repetitions per cycle" var: base_operations min: 1;
	parameter "Load level (factor 2^level)" var: load_level min: 0 max: 10;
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
	parameter "Case" var: case_id among: ["indexed", "over", "while", "aggregate", "transcendentals"];
}

experiment Profile mode: gui parent: Benchmark benchmark: true {
	parameter "Profiled" var: profiled <- true;
}
