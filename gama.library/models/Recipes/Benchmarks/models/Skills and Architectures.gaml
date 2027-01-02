/**
* Name: Benchmark - Skills and Architectures
* Description: Separates reflex/FSM scheduling from moving-skill workloads.
*   Each run creates only the selected population, with no display. See ../README.txt.
* Tags: benchmark, performance, skill, moving, architecture, fsm, reflex
*/
model BenchmarkSkillsAndArchitectures

import "Benchmark Protocol.gaml"

global {
	int base_population <- 1000;
	int base_operations <- 5;
	string case_id <- "reflex" among: ["reflex", "fsm", "wander", "goto", "goto3d"];
	geometry shape <- case_id = "goto3d" ? cube(1000) : square(1000);
	int population_size;
	int operations_per_agent;

	init {
		do check_load(size: base_population, operations: base_operations);
		if not finished {
			int factor <- int(2 ^ load_level);
			population_size <- base_population * (load_axis = "operations" ? 1 : factor);
			operations_per_agent <- base_operations * (load_axis = "size" ? 1 : factor);
			do prepare(workload: "skills_architectures", selected_case: case_id,
				description: "Selected architecture updates or moving-skill calls, including population scheduling.",
				size: population_size, operations: operations_per_agent, unit: "agent_operations",
				units: float(population_size) * operations_per_agent,
				settings: "parallel=false;world_side=1000;goto=continuous_uncached");
			if not finished {
				switch case_id {
					match "reflex" { create reflex_worker number: population_size; }
					match "fsm" { create fsm_worker number: population_size; }
					match "wander" { create mover number: population_size; }
					match "goto" { create mover number: population_size; }
					match "goto3d" { create flyer number: population_size; }
				}
			}
		}
	}

	reflex measure when: not finished {
		do sample_boundary(age: cycle);
		if completed_cycles = measured_cycles and not reporting_failed {
			finished <- true;
			checksum <- sum(reflex_worker collect each.value) + sum(fsm_worker collect each.value)
				+ sum(mover collect (each.location.x + each.location.y))
				+ sum(flyer collect (each.location.x + each.location.y + each.location.z));
			do report(phase: "RESULT");
			if pause_at_end { experiment.pause(); }
		}
	}
}

species reflex_worker parallel: false {
	float value <- 1.0;
	reflex compute when: not finished {
		loop times: operations_per_agent { value <- value * 0.999 + 0.5; }
	}
}

species fsm_worker control: fsm parallel: false {
	float value <- 1.0;
	// Alternating states add a real transition; both perform the same arithmetic as the reflex.
	state even initial: true {
		if not finished {
			loop times: operations_per_agent { value <- value * 0.999 + 0.5; }
		}
		transition to: odd when: not finished;
	}
	state odd {
		if not finished {
			loop times: operations_per_agent { value <- value * 0.999 + 0.5; }
		}
		transition to: even when: not finished;
	}
}

species mover skills: [moving] parallel: false {
	init { location <- {500.0, 500.0}; }
	reflex move when: not finished {
		loop times: operations_per_agent {
			if case_id = "wander" {
				do wander(speed: 1.0, amplitude: 30.0);
			} else {
				point destination <- {rnd(1000.0), rnd(1000.0)};
				do goto(target: destination, speed: 1.0, recompute_path: true);
			}
		}
	}
}

species flyer skills: [moving3D] parallel: false {
	init { location <- {500.0, 500.0, 50.0}; }
	reflex move when: not finished {
		loop times: operations_per_agent {
			point dd <- {rnd(1000.0), rnd(1000.0), rnd(100.0)};
			do goto(target: dd, speed: 1.0, recompute_path: true);
		}
	}
}

experiment Benchmark mode: gui {
	float minimum_cycle_duration <- 0.0;
	parameter "Case" var: case_id;
	parameter "Base population" var: base_population min: 1;
	parameter "Base operations per agent" var: base_operations min: 1;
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
	parameter "Case" var: case_id among: ["reflex", "fsm", "wander", "goto", "goto3d"];
}

experiment Profile mode: gui parent: Benchmark benchmark: true {
	parameter "Profiled" var: profiled <- true;
}
