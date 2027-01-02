/**
* Name: Benchmark - Graph Paths
* Description: Separates graph construction from cached/uncached shortest paths on a connected synthetic chain.
*   Not an urban routing benchmark. Uses no external file or optional extension.
* Tags: benchmark, performance, graph, topology, path, cache
*/
model BenchmarkGraphPaths

import "Benchmark Protocol.gaml"

global {
	int base_edges <- 100;
	int base_operations <- 5;
	string case_id <- "uncached" among: ["uncached", "cached", "build"];
	int edge_count;
	int operations_per_cycle;
	list<geometry> segments;
	graph network;

	init {
		do check_load(size: base_edges, operations: base_operations);
		if not finished {
			int factor <- int(2 ^ load_level);
			edge_count <- base_edges * (load_axis = "operations" ? 1 : factor);
			operations_per_cycle <- base_operations * (load_axis = "size" ? 1 : factor);
			do prepare(workload: "graph", selected_case: case_id,
				description: "Graph construction OR repeated endpoint shortest paths; path traversal is not agent movement.",
				size: edge_count, operations: operations_per_cycle, unit: "operations",
				units: float(operations_per_cycle), settings: "topology=chain;algorithm=BidirectionalDijkstra;cache="
					+ (case_id = "cached") + ";endpoints=fixed");
			if not finished {
				segments <- range(0, edge_count - 1) collect line([{float(each), 0.0}, {each + 1.0, 0.0}]);
				network <- as_edge_graph(segments);
				network <- network with_shortest_path_algorithm #BidirectionalDijkstra;
				network <- network use_cache (case_id = "cached");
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
			if case_id = "build" {
				graph rebuilt <- as_edge_graph(segments);
				checksum <- checksum + length(rebuilt.edges);
			} else {
				path route <- path_between(network, {0.0, 0.0}, {float(edge_count), 0.0});
				if route = nil {
					finished <- true;
					error "Connected-chain path not found; no completed benchmark result.";
				} else {
					checksum <- checksum + length(route.edges);
				}
			}
		}
	}
}

experiment Benchmark mode: gui {
	float minimum_cycle_duration <- 0.0;
	parameter "Case" var: case_id;
	parameter "Base edges" var: base_edges min: 1;
	parameter "Base operations per cycle" var: base_operations min: 1;
	parameter "Load level" var: load_level min: 0 max: 10;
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
	parameter "Case" var: case_id among: ["uncached", "cached", "build"];
}

experiment Profile mode: gui parent: Benchmark benchmark: true {
	parameter "Profiled" var: profiled <- true;
}
