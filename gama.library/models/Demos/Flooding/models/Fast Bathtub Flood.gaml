/**
* Name: Fast Bathtub Flood
* Author: Thành Đô Nguyễn
* Description: A river flood driven by a discharge hydrograph, with dyke breaches, computed by the 'flooding' skill.
*   The world is the flood engine: it holds the Red River at a stage computed from the 1926 discharge record through
*   a power-law rating curve, and wets every cell that is hydraulically connected to the river at that level and that
*   the flood front (advancing at front_celerity) has reached. Dykes are hard barriers until they break on the dates
*   given in the shapefile (BREAK/DATE attributes): a corridor is then cut through the embankment and the water floods
*   the protected plain. When the river falls, the disconnected basins keep their water. Buildings read the flood
*   depth at their location from the 'flood_depth' field of the skill. The discharge series is schematic (a ramp up
*   to the 30 Jul 1926 peak and back) and the stage anchors are set for this DEM.
* Tags: hydrology, flood, dyke, breach, dem, field, skill, gis, river
*/
model FastBathtubFlood

global skills: [flooding] {

	// ------------------------------------------------------------------ inputs
	file dem_file <- grid_file("../includes/mnt50.asc");
	file river_file <- shape_file("../includes/RedRiver.shp");
	file dykes_file <- shape_file("../includes/Dykes.shp");
	file buildings_file <- shape_file("../includes/Building.shp");
	file discharge_file <- csv_file("../includes/WaterDischarge1926.csv", ",", true);
	field terrain <- field(dem_file);
	geometry shape <- envelope(dem_file);

	// ------------------------------------------------------------------ time: one cycle = one hour
	date starting_date <- date("1926-07-20 00:00:00");
	date end_date <- date("1926-08-08 00:00:00");
	float step <- 1 #h;

	// ------------------------------------------------------------------ parameters of the flooding skill
	// discharge -> stage: the lowest recorded discharge gives base_stage, the highest one peak_stage
	float base_stage <- 1.0;
	float peak_stage <- 6.0;
	float datum_offset <- 0.0;
	float front_celerity <- 0.02;     // m/s
	bool front_limit <- true;
	float flood_threshold <- 0.05;    // m

	// ------------------------------------------------------------------ breaches
	int breach_hour <- 6;             // hour of the day at which a dyke breaks on its DATE
	float breach_halfwidth <- 60.0;   // m, half-width of the corridor cut through the embankment

	init {
		create building from: buildings_file;
		create dyke (will_break:string(read("BREAK")) = "YES", date_s:string(read("DATE"))) from: dykes_file ;
		ask dyke where each.will_break {
			breach_date <- date([1926, int(copy_between(date_s, 3, 5)), int(copy_between(date_s, 0, 2)), breach_hour, 0, 0]);
		}

		// discharge record, dates as M/D/YYYY H:MM
		list<date> q_dates;
		list<float> q_values;
		loop r over: rows_list(matrix(discharge_file)) {
			list<string> mdy <- first(string(r[0]) split_with " ") split_with "/";
			q_dates <+ date([int(mdy[2]), int(mdy[0]), int(mdy[1]), 0, 0, 0]);
			q_values <+ float(r[1]);
		}
		do set_hydrograph (dates: q_dates, discharges: q_values);
		do initialize_flooding (dem: terrain, rivers: river_file, dykes: dyke);
		write "Flood engine ready: " + floodable_cells + " cells reachable from the river before any breach";
	}

	reflex flood {
		loop d over: dyke where (each.will_break and !each.opened and current_date >= each.breach_date) {
			int cut <- open_breach(dyke: d.shape, cut_halfwidth: breach_halfwidth);
			d.opened <- true;
			write "" + current_date + ": breach opened (" + cut + " cells cut)";
		}
		do flooding_step();
		ask building {
			depth <- flood_depth[location];
		}
	}

	reflex end when: current_date >= end_date {
		write "End of the event. Peak flooded area: " + ((peak_flooded_area / 1e6) with_precision 2) + " km2, "
			+ (building count (each.depth > 1.0)) + " buildings under more than 1 m of water";
		experiment.pause();
	}
}

species dyke {
	bool will_break;
	string date_s;
	date breach_date;
	bool opened <- false;

	aspect default {
		draw shape + 15 color: opened ? #red : (will_break ? #orange : #saddlebrown);
	}
}

species building {
	float depth;

	aspect default {
		draw shape color: depth > 1.0 ? #red : (depth > 0.1 ? #orange : #lightgray) border: #dimgray;
	}
}

experiment "Fast bathtub" mode: gui {
	parameter "Stage at the lowest discharge (m)" var: base_stage category: "River";
	parameter "Stage at the highest discharge (m)" var: peak_stage category: "River";
	parameter "Gauge datum offset (m)" var: datum_offset min: -5.0 max: 5.0 category: "River";
	parameter "Limit the spreading by the flood front" var: front_limit category: "Flood front";
	parameter "Front celerity (m/s)" var: front_celerity min: 0.005 max: 1.0 category: "Flood front";
	parameter "Breach half-width (m)" var: breach_halfwidth min: 10.0 max: 200.0 category: "Breaches";

	output {
		layout #split;
		display "Flood" renderer: 3d axes: false background: #black {
			mesh terrain scale: 0 color: palette([#darkolivegreen, #khaki, #burlywood, #saddlebrown]) refresh: false;
			mesh water_depth scale: 0 color: palette(reverse(brewer_colors("Blues"))) no_data: 0.0 transparency: 0.2;
			species dyke;
			species building;
		}
		display "Arrival time" renderer: 3d axes: false background: #black {
			mesh terrain scale: 0 grayscale: true refresh: false;
			mesh arrival_time scale: 0 color: palette([#red, #yellow, #cyan]) no_data: -1.0;
		}
		display "Time series" renderer: 2d {
			chart "1926 flood" kind: series x_label: "hours since 20 Jul 00:00" {
				data "River stage (m)" value: river_stage color: #blue marker: false;
				data "Discharge (1000 m3/s)" value: discharge / 1000 color: #darkblue marker: false;
				data "Flooded area (km2)" value: flooded_area / 1e6 color: #red marker: false;
				data "Flood volume (10^6 m3)" value: flood_volume / 1e6 color: #darkorange marker: false;
			}
		}
		monitor "Date" value: current_date;
		monitor "Discharge (m3/s)" value: discharge with_precision 0;
		monitor "River stage (m)" value: river_stage with_precision 2;
		monitor "Breaches open" value: breaches_open;
		monitor "Reachable cells" value: floodable_cells;
		monitor "Flooded area (km2)" value: (flooded_area / 1e6) with_precision 2;
		monitor "Flood volume (10^6 m3)" value: (flood_volume / 1e6) with_precision 2;
		monitor "Buildings flooded > 1 m" value: building count (each.depth > 1.0);
	}
}
