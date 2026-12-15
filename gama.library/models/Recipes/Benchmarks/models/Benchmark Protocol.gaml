/**
* Name: Benchmark Protocol
* Description: Shared reporting and complete-cycle clock for the benchmark entry models.
*   Import this file; run an entry model instead. See ../README.txt for protocol 3.
* Tags: benchmark, performance, csv
*/
model BenchmarkProtocol

global {
	int load_level <- 0;
	string load_axis <- "size" among: ["size", "operations", "both"];
	int warmup_cycles <- 50;
	int measured_cycles <- 200;
	int sample_cycles <- 50;
	float benchmark_seed <- 42.0;
	string output_directory <- "../results";
	string revision_label <- "unspecified";
	string environment_label <- "unspecified";
	string execution_mode <- "gui";
	bool profiled <- false;
	string run_id;
	string output_file;
	string workload_id;
	string workload_case;
	string measurement;
	string configuration;
	string work_unit;
	int workload_size;
	int repetitions;
	float work_per_cycle;
	float last_boundary_at;
	float elapsed_ms <- 0.0;
	float window_ms <- 0.0;
	float max_cycle_ms <- 0.0;
	float peak_used_mb <- 0.0;
	int completed_cycles <- 0;
	int window_count <- 0;
	float checksum <- 0.0;
	bool finished <- false;
	bool reporting_failed <- false;
	bool pause_at_end <- true;
	bool report_opened <- false;

	action check_load(int size, int operations) {
		if size < 1 or operations < 1 or load_level < 0 or load_level > 10
			or not (["size", "operations", "both"] contains load_axis) {
			finished <- true;
			write "FAILED: invalid load; no completed result." buffering: "no_buffering";
			error "Use positive base size/operations and load level 0..10 with size/operations/both.";
		} else {
			float factor <- 2.0 ^ load_level;
			if float(size) * (load_axis = "operations" ? 1.0 : factor) > 2147483646.0
				or float(operations) * (load_axis = "size" ? 1.0 : factor) > 2147483646.0 {
				finished <- true;
				error "Requested size or operation count exceeds the supported integer range.";
			}
		}
	}

	action prepare(string workload, string selected_case, string description, int size, int operations,
		string unit, float units, string settings) {
		if warmup_cycles < 0 or measured_cycles < 1 or sample_cycles < 1
			or float(warmup_cycles) + measured_cycles > 2147483646.0
			or load_level < 0 or load_level > 10
			or not (["size", "operations", "both"] contains load_axis)
			or size < 1 or operations < 1 {
			finished <- true;
			write "FAILED: invalid benchmark configuration; no completed result." buffering: "no_buffering";
			error "Use level 0..10, size/operations/both, nonnegative warm-up and positive bounded counts.";
		} else {
			workload_id <- workload;
			workload_case <- selected_case;
			measurement <- description;
			workload_size <- size;
			repetitions <- operations;
			work_unit <- unit;
			work_per_cycle <- units;
			configuration <- settings;
			rng <- "mersenne";
			seed <- benchmark_seed;
			run_id <- name + "_" + string(gama.machine_time);
			// A new file per simulation prevents schema mixing and concurrent append/header races.
			output_file <- output_directory + "/" + workload_id + "_" + run_id + ".csv";
			if file_exists(output_file) {
				finished <- true;
				error "Result file already exists; choose another output directory: " + output_file;
			} else {
				do report(phase: "START");
			}
		}
	}

	// Called before the workload/population steps, never from a later species.
	action sample_boundary(int age) {
		if cycle = 0 { seed <- benchmark_seed; }
		if age = warmup_cycles { last_boundary_at <- gama.machine_time; }
		if age > warmup_cycles {
			float dd <- gama.machine_time - last_boundary_at;
			if dd < 0.0 {
				finished <- true;
				write "FAILED: wall clock moved backwards; no completed timing." buffering: "no_buffering";
				error "Benchmark clock moved backwards; rerun with a stable system clock.";
			} else {
				elapsed_ms <- elapsed_ms + dd;
				window_ms <- window_ms + dd;
				max_cycle_ms <- max(max_cycle_ms, dd);
				completed_cycles <- completed_cycles + 1;
				window_count <- window_count + 1;
				if completed_cycles mod sample_cycles = 0 or completed_cycles = measured_cycles {
					do report(phase: "WINDOW");
					window_ms <- 0.0;
					window_count <- 0;
				}
				// Reporting, including disk writes, is outside the following interval.
				last_boundary_at <- gama.machine_time;
			}
		}
	}

	action report(string phase) {
		float used_mb <- (gama.max_memory - gama.free_memory) / 1000000.0;
		peak_used_mb <- max(peak_used_mb, used_mb);
		float average_ms <- completed_cycles = 0 ? 0.0 : elapsed_ms / completed_cycles;
		float window_mean <- window_count = 0 ? 0.0 : window_ms / window_count;
		float throughput <- elapsed_ms <= 0.0 ? 0.0 : work_per_cycle * completed_cycles * 1000.0 / elapsed_ms;
		string status <- phase = "START" ? "started" : (phase = "RESULT" ? "complete" : "running");
		if (phase = "WINDOW" or phase = "RESULT") and elapsed_ms <= 0.0 { status <- "timer_resolution"; }
		try {
			if not report_opened {
				do write_csv(cells: ["schema_version", "phase", "status", "run_id", "workload_id", "case_id", "gama_version",
					"revision_label", "environment_label", "execution_mode", "profiled", "rng", "seed",
					"axis", "level", "size", "repetitions", "configuration", "work_unit", "units_per_cycle",
					"warmup_cycles", "requested_cycles", "completed_cycles", "elapsed_ms", "mean_ms_per_cycle",
					"window_cycles", "window_elapsed_ms", "window_mean_ms_per_cycle", "max_cycle_ms",
					"units_per_second", "sampled_heap_MB", "sampled_peak_heap_MB", "checksum", "measurement"]);
				report_opened <- true;
			}
			do write_csv(cells: [3, phase, status, run_id, workload_id, workload_case, gama.version, revision_label,
				environment_label, execution_mode, profiled, rng, benchmark_seed, load_axis, load_level,
				workload_size, repetitions, configuration, work_unit, work_per_cycle, warmup_cycles,
				measured_cycles, completed_cycles, elapsed_ms, average_ms, window_count, window_ms,
				window_mean, max_cycle_ms, throughput, used_mb, peak_used_mb, checksum, measurement]);
		} catch {
			reporting_failed <- true;
			finished <- true;
			write "FAILED: cannot persist benchmark results to " + output_file + ": " + #current_error
				buffering: "no_buffering";
			error "Benchmark reporting failed; do not treat this run as complete.";
		}
		if not reporting_failed {
			write phase + " | " + workload_id + " / " + workload_case + " | " + measurement
				+ "\n  Size: " + workload_size + "; repetitions: " + repetitions + "; " + configuration
				+ "\n  Warm-up: " + warmup_cycles + " cycles; measured: " + completed_cycles + "/" + measured_cycles
				+ "; average: " + average_ms + " ms/cycle (lower is better); latest window: " + window_mean
				+ " ms/cycle; maximum cycle: " + max_cycle_ms + " ms."
				+ "\n  Combined workload rate: " + throughput + " " + work_unit + "/s (higher is better)."
				+ " Status: " + status + ". CSV: " + output_file buffering: "no_buffering";
		}
	}

	action write_csv(list cells) {
		// The generic CSV saver does not quote separators in string cells; retain metadata verbatim.
		list<string> quoted <- cells collect ("\"" + replace(string(each), "\"", "\"\"") + "\"");
		save (quoted join ",") + "\n" to: output_file format: "text" rewrite: false buffering: "no_buffering";
	}
}
