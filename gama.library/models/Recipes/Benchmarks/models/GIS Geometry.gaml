/**
* Name: Benchmark - GIS Geometry
* Description: Uses the library's existing building shapefile for attribute-free geometry workloads.
*   Loading, projection and feature creation are setup, not timed disk I/O. See ../README.txt.
* Tags: benchmark, performance, gis, shapefile, geometry, intersection, buffer
*/
model BenchmarkGISGeometry

import "Benchmark Protocol.gaml"

global {

	string dataset_path <- "../../../Data/Data Importation/includes/buildings_simple.shp";
	file dataset <- file(dataset_path);
	// Establish the GIS projection/world envelope before init and feature creation.
	geometry shape <- envelope(dataset);
	int base_operations <- 5;
	string case_id <- "area" among: ["area", "buffer", "intersection"];
	float buffer_distance <- 1.0;
	list<geometry> footprints;
	geometry clip_region;
	int operations_per_cycle;

	init {
		do check_load(size: 1, operations: base_operations);
		if not finished {
			if not file_exists(dataset_path) {
				finished <- true;
				error "GIS dataset not found (path relative to this model): " + dataset_path;
			} else if buffer_distance <= 0.0 {
				finished <- true;
				error "GIS buffer distance must be positive; received " + buffer_distance;
			} else if load_axis != "operations" {
				finished <- true;
				error "GIS supports only the operations axis; received " + load_axis;
			} else {
				operations_per_cycle <- base_operations * int(2 ^ load_level);
				// Declarative envelope loading precedes START; READY follows feature creation.
				do prepare(workload: "gis", selected_case: case_id,
					description: "Scan loaded building geometries; excludes shapefile parsing, CRS conversion and disk access.",
					size: 1, operations: operations_per_cycle, unit: "features",
					units: 0.0, settings: "dataset=" + dataset_path + ";buffer_distance=" + buffer_distance
						+ ";features=pending");
				if not finished {
					create building from: dataset;
					footprints <- building collect each.shape;
					if empty(footprints) {
						finished <- true;
						error "GIS dataset is empty; no completed benchmark result.";
					} else {
						workload_size <- length(footprints);
						work_per_cycle <- float(workload_size) * operations_per_cycle;
						clip_region <- square(shape.width / 2.0) at_location shape.location;
						configuration <- "dataset=" + dataset_path + ";buffer_distance=" + buffer_distance
							+ ";features=" + workload_size + ";coordinates=GAMA_projected";
						do report(phase: "READY");
					}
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

	reflex compute when: not finished {
		loop times: operations_per_cycle {
			loop footprint over: footprints {
				switch case_id {
					match "area" { checksum <- checksum + footprint.area; }
					match "buffer" {
						geometry expanded <- footprint + buffer_distance;
						checksum <- checksum + expanded.area;
					}
					match "intersection" {
						geometry clipped <- footprint intersection clip_region;
						if clipped != nil { checksum <- checksum + clipped.area; }
					}
				}
			}
		}
	}
}

species building parallel: false {}

experiment Benchmark mode: gui {
	float minimum_cycle_duration <- 0.0;
	parameter "Case" var: case_id;
	parameter "GIS axis (fixed dataset)" var: load_axis <- "operations" among: ["operations"];
	parameter "Base full-dataset passes per cycle" var: base_operations min: 1;
	parameter "Load level" var: load_level min: 0 max: 10;
	parameter "Buffer distance (projected world units)" var: buffer_distance min: 0.01;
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
	parameter "Axis" var: load_axis <- "operations" among: ["operations"];
	parameter "Pause" var: pause_at_end <- false explore: false;
	parameter "Mode" var: execution_mode <- "batch";
}

experiment Cases mode: batch parent: Replications repeat: 3 keep_seed: true parallel: false until: finished {
	parameter "Level" var: load_level <- 0;
	parameter "Case" var: case_id among: ["area", "buffer", "intersection"];
}

experiment Profile mode: gui parent: Benchmark benchmark: true {
	parameter "Profiled" var: profiled <- true;
}
