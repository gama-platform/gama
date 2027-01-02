/**
* Name: Multigraph
* Author: Patrick Taillandier
* Description: Shows how to manage two overlapping graphs simultaneously in GAMA: a spatial road network
*   (loaded from a GIS shapefile) and a social friendship graph (generated dynamically between people agents).
*   People move along the road network using the spatial graph, while the friendship graph represents social
*   relationships independently. Agents with social bonds try to move closer to their friends spatially,
*   creating an interplay between the two graph structures.
* Tags: graph, load_file, skill, multigraph, road_network, social_network, spatial, friendship
*/

model multigraph

global {
	file shape_file_in <- file('../includes/road.shp') ;
	file shape_file_bounds <- file('../includes/bounds.shp') ;
	geometry shape <- envelope(shape_file_bounds);
	
	//spatial graph representing the road network
	graph road_graph; 
	
	//social graph (not spatial) representing the friendship links between people
	graph friendship_graph <- graph([]);
	
	init {
		create road from: shape_file_in;
		
		//creation of th road graph from the road agents
		road_graph <- as_edge_graph(road);
		
		//creation of 50 people agent, and add each people agent as a node in the friendship graph
		create people number: 50 {
			add node(self) to: friendship_graph;
		}
		
		//creation of 50 friendship link between people agents
		loop times: 50 {
			people p1 <- one_of(people);
			people p2 <- one_of(list(people) - p1);
			create friendship_link  {
				add edge (p1, p2, self) to: friendship_graph;
				shape <- link(p1,p2);
			}
		}
	}
}

species people skills: [moving]{
	float size <- 3.0;
	people target_people;
	point target;
	
	init {
		location <- any_location_in(one_of(road));
		target_people <- one_of(people - self);
		target <- target_people.location;
	
	}
	
	//action that make recompute the size of the agents as the distance between it and its target people in the friendship graph (the farthest, the biggest)
	action updateSize() {
		path friendship_path <- path_between(friendship_graph,self,target_people);
		if (friendship_path != nil) {
			size <-max([2,length( friendship_path.edges)]) as float;
		}
	}
	
	//the agent moves toward its target, when reaching it, it chooses another target as the location of one of the people agent
	reflex movement {
		if (location distance_to target < 5.0) {
			target_people <- one_of(people - self);
			target <- target_people.location;
			do updateSize();
		}
		do goto(on:road_graph, target:target, speed:1 + rnd(2.0));
	}
	aspect default {
		draw circle(size) color: #blue;
	}	
}
	
species friendship_link {
	
	aspect default {
		draw shape color: #blue;
	}
}
	
species road  {
	aspect default {
		draw shape color:#black ;
	}
} 


experiment multigraph mode: gui {
	float minimum_cycle_duration <- 0.05;
	output {
		layout consoles: false parameters: false;
		display friendship renderer: 3d map_order: true{
			species road ;
			species friendship_link ;
			species people;
		}
	}
}
