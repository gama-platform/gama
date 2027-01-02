/**
* Name: Benchmark - Agent Execution
* Description: Compares sequential/parallel scheduling, attribute access, reflexes, action calls and arithmetic.
*   Replications doubles population at each level; Operations doubles calls; Stress doubles both.
*   Select inline, sequential action calls or parallel action calls. See ../README.txt before high levels.
* Tags: benchmark, performance, agents, scheduling, arithmetic
*/
model BenchmarkAgentExecution

import "Benchmark Protocol.gaml"

global {
	int base_population <- 1000;
	int base_operations <- 10;
	string case_id <- "action_calls" among: ["action_calls", "inline", "parallel_actions"];
	int population_size;
	int operations_per_agent;

	init {
		if load_level < 0 or load_level > 10 or not (["size", "operations", "both"] contains load_axis)
			or base_population < 1 or base_operations < 1 {
			finished <- true;
			error "Invalid load request: level 0..10, axis size/operations/both and positive bases are required.";
		}
		if warmup_cycles < 0 or measured_cycles < 1 or sample_cycles < 1 {
			finished <- true;
			error "Warm-up must be non-negative; measured and sample cycle counts must be positive.";
		}
		int factor <- int(2 ^ load_level);
		if float(base_population) * (load_axis = "operations" ? 1 : factor) > 2147483647.0
			or float(base_operations) * (load_axis = "size" ? 1 : factor) > 2147483647.0 {
			finished <- true;
			error "Requested population or operation count exceeds the GAML integer range.";
		}
		population_size <- base_population * (load_axis = "operations" ? 1 : factor);
		operations_per_agent <- base_operations * (load_axis = "size" ? 1 : factor);
		do prepare(workload: "agents", selected_case: case_id,
			description: "Population scheduling and repeated attribute arithmetic; action dispatch versus inline.",
			size: population_size, operations: operations_per_agent, unit: "updates",
			units: float(population_size) * operations_per_agent,
			settings: "parallel=" + (case_id = "parallel_actions"));
		if not finished { create worker number: population_size; }
	}

	// Boundaries precede population stepping: the interval includes complete scheduled cycles.
	reflex measure when: not finished {
		do sample_boundary(age: cycle);
		if completed_cycles = measured_cycles and not reporting_failed {
			finished <- true;
			checksum <- sum(worker collect each.value);
			do report(phase: "RESULT");
			if pause_at_end {
				experiment.pause();
			}
		}
	}

}

species worker parallel: case_id = "parallel_actions" {
	float value <- rnd(1.0);
	float bias <- rnd(1.0);

	reflex compute when: not finished {
		loop times: operations_per_agent {
			if case_id = "inline" {
				value <- value * 0.999 + bias;
			} else {
				do integrate_value();
			}
		}
	}

	action integrate_value() {
		value <- value * 0.999 + bias;
	}
}

experiment Benchmark mode: gui {
	float minimum_cycle_duration <- 0.0;

	parameter "Load level (factor 2^level)" var: load_level min: 0 max: 10;
	parameter "Load axis" var: load_axis among: ["size", "operations", "both"];
	parameter "Base population" var: base_population min: 1;
	parameter "Base calls per agent" var: base_operations min: 1;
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
	parameter "Case" var: case_id among: ["action_calls", "inline", "parallel_actions"];
}

experiment Profile mode: gui parent: Benchmark benchmark: true {
	parameter "Profiled" var: profiled <- true;
}
