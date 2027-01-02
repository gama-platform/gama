/**
* Name: Benchmark - File Output
* Description: Compares direct and per-cycle buffered writes using complete-cycle timing.
*   Includes the end-of-cycle flush, not durable-storage synchronization. See ../README.txt.
* Tags: benchmark, performance, file, buffering, output
*/
model BenchmarkFileOutput

import "Benchmark Protocol.gaml"

global {
	int base_operations <- 100;
	string case_id <- "buffered" among: ["buffered", "direct"];
	string payload_file;
	string strategy;
	int writes_per_cycle;

	init {
		do check_load(size: 1, operations: base_operations);
		if not finished {
			if load_axis != "operations" {
				finished <- true;
				error "File output uses the operations axis; payload size is fixed.";
			} else {
				writes_per_cycle <- base_operations * int(2 ^ load_level);
				strategy <- case_id = "buffered" ? "per_cycle" : "no_buffering";
				do prepare(workload: "file_output", selected_case: case_id,
					description: "Append fixed text records including end-of-cycle flush; OS cache, no fsync guarantee.",
					size: 1, operations: writes_per_cycle, unit: "records", units: float(writes_per_cycle),
					settings: "buffering=" + strategy + ";payload=benchmark_record_newline");
				payload_file <- output_directory + "/payload_" + run_id + ".txt";
				if not finished and file_exists(payload_file) {
					finished <- true;
					error "Payload file already exists; choose another output directory: " + payload_file;
				}
			}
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

	reflex append_records when: not finished {
		try {
			loop times: writes_per_cycle {
				save "benchmark record\n" to: payload_file format: "text" rewrite: false buffering: strategy;
			}
			checksum <- checksum + writes_per_cycle;
		} catch {
			finished <- true;
			write "FAILED: payload writing failed: " + #current_error buffering: "no_buffering";
			error "File-output benchmark failed; no completed result.";
		}
	}
}

experiment Benchmark mode: gui {
	float minimum_cycle_duration <- 0.0;
	parameter "Case" var: case_id;
	parameter "Axis (fixed record size)" var: load_axis <- "operations";
	parameter "Base writes per cycle" var: base_operations min: 1;
	parameter "Load level" var: load_level min: 0 max: 10;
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
	parameter "Axis" var: load_axis <- "operations";
	parameter "Pause" var: pause_at_end <- false explore: false;
	parameter "Mode" var: execution_mode <- "batch";
}

experiment Cases mode: batch parent: Replications repeat: 3 keep_seed: true parallel: false until: finished {
	parameter "Level" var: load_level <- 0;
	parameter "Case" var: case_id among: ["buffered", "direct"];
}

experiment Profile mode: gui parent: Benchmark benchmark: true {
	parameter "Profiled" var: profiled <- true;
}
