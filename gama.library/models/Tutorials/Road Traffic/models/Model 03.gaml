/**
* Name: Road Traffic Tutorial - Step 03 - Movement of People
* Author: Gama Development Team
* Description: Third step of the Road Traffic tutorial. People agents now move between their home and work
*   buildings using the road network as a graph. The 'goto' action with the road graph topology makes agents
*   follow the shortest path along roads. People switch between 'go_to_work' and 'go_home' behaviors based
*   on the current simulation time, demonstrating time-driven behavior changes and graph-based navigation.
* Tags: tutorial, agent_movement, graph, road_network, goto, transport, commuting
*/

model tutorial_gis_city_traffic

global {
	file shape_file_buildings <- file("../includes/building.shp");
	file shape_file_roads <- file("../includes/road.shp");
	file shape_file_bounds <- file("../includes/bounds.shp");
	geometry shape <- envelope(shape_file_bounds);
	float step <- 10 #mn;
	date starting_date <- date("2019-09-01-00-00-00");
	int nb_people <- 100;
	int min_work_start <- 6;
	int max_work_start <- 8;
	int min_work_end <- 16; 
	int max_work_end <- 20; 
	float min_speed <- 1.0 #km / #h;
	float max_speed <- 5.0 #km / #h; 
	graph the_graph;
	
	init {
		create building(type:string(read ("NATURE"))) from: shape_file_buildings  {
			if type="Industrial" {
				color <- #blue ;
			}
		}
		create road from: shape_file_roads ;
		the_graph <- as_edge_graph(road);
		
		list<building> residential_buildings <- building where (each.type="Residential");
		list<building> industrial_buildings <- building  where (each.type="Industrial") ;
		create people number: nb_people {
			speed <- rnd(min_speed, max_speed);
			start_work <- rnd (min_work_start, max_work_start);
			end_work <- rnd(min_work_end, max_work_end);
			living_place <- one_of(residential_buildings);
			working_place <- one_of(industrial_buildings);
			objective <- "resting";
			location <- any_location_in (living_place); 
		}
	}
}


species building {
	string type; 
	rgb color <- #gray  ;
	
	aspect base {
		draw shape color: color ;
	}
}

species road  {
	rgb color <- #black ;
	aspect base {
		draw shape color: color ;
	}
}

species people skills:[moving] {
	rgb color <- #yellow ;
	building living_place <- nil ;
	building working_place <- nil ;
	int start_work ;
	int end_work  ;
	string objective ; 
	point the_target <- nil ;
		
	reflex time_to_work when: current_date.hour = start_work and objective = "resting"{
		objective <- "working" ;
		the_target <- any_location_in (working_place);
	}
		
	reflex time_to_go_home when: current_date.hour = end_work and objective = "working"{
		objective <- "resting" ;
		the_target <- any_location_in (living_place); 
	} 
	 
	reflex move when: the_target != nil {
		do goto(target: the_target, on: the_graph) ; 
		if the_target = location {
			the_target <- nil ;
		}
	}
	
	aspect base {
		draw circle(10) color: color border: #black;
	}
}


experiment road_traffic mode: gui {
	parameter "Shapefile for the buildings:" var: shape_file_buildings category: "GIS" ;
	parameter "Shapefile for the roads:" var: shape_file_roads category: "GIS" ;
	parameter "Shapefile for the bounds:" var: shape_file_bounds category: "GIS" ;	
	parameter "Number of people agents" var: nb_people category: "People" ;
	parameter "Earliest hour to start work" var: min_work_start category: "People" min: 2 max: 8 unit: "h";
	parameter "Latest hour to start work" var: max_work_start category: "People" min: 8 max: 12 unit: "h";
	parameter "Earliest hour to end work" var: min_work_end category: "People" min: 12 max: 16 unit: "h";
	parameter "Latest hour to end work" var: max_work_end category: "People" min: 16 max: 23 unit: "h";
	parameter "minimal speed" var: min_speed category: "People" min: 0.1 #km/#h max: 3.0 #km/#h step: 0.1 #km/#h unit: #km/#h;
	parameter "maximal speed" var: max_speed category: "People" min: 3.0 #km/#h max: 10.0 #km/#h step: 0.1 #km/#h unit: #km/#h;

	
	output {
		layout consoles: false;
		display city_display renderer: 3d map_order: true {
			species building aspect: base ;
			species road aspect: base ;
			species people aspect: base ;
		}
	}
}
