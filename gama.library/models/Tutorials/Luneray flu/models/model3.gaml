/**
* Name: Luneray's Flu - Step 3
* Author: Patrick Taillandier
* Description: Third step of the Luneray's Flu tutorial. Imports real GIS data (buildings, roads, and bounds
*   shapefiles) for the town of Luneray. Buildings and roads are loaded from shapefiles and displayed as
*   agents with appropriate colors and shapes. The model environment is now georeferenced, giving the
*   epidemic simulation a realistic geographic context. Agents still move randomly but are now aware of the
*   spatial layout.
* Tags: gis, tutorial, shapefile, building, road, load_file, epidemic, flu
*/

model model3

global {
	int nb_people <- 2147;
	int nb_infected_init <- 5;
	float step <- 5 #mn;
	file roads_shapefile <- file("../includes/roads.shp");
	file buildings_shapefile <- file("../includes/buildings.shp");
	geometry shape <- envelope(roads_shapefile);	
	
	int nb_people_infected <- nb_infected_init update: people count (each.is_infected);
	int nb_people_not_infected <- nb_people - nb_infected_init update: nb_people - nb_people_infected;
	float infected_rate update: nb_people_infected/nb_people;
	
	init{
		create road from: roads_shapefile;
		create building from: buildings_shapefile;
		create people number: nb_people {
			location <- any_location_in(one_of(building));				
		}
		ask nb_infected_init among people {
			is_infected <- true;
		}
	}

    reflex end_simulation when: infected_rate = 1.0 {
		experiment.pause();
    }	
}

species people skills:[moving]{		
	float speed <- (2 + rnd(3)) #km/#h;
	bool is_infected <- false;

	reflex move {
		do wander();
	}

	reflex infect when: is_infected{
		ask people at_distance 10 #m {
			if flip(0.05) {
				is_infected <- true;
			}
		}
	}
	
	aspect circle {
		draw circle(10) color:is_infected ? #red : #green;
	}
}

species road {
	aspect geom {
		draw shape color: #black;
	}
}

species building {
	aspect geom {
		draw shape color: #gray;
	}
}

experiment main mode: gui {
	parameter "Nb people infected at init" var: nb_infected_init min: 1 max: 2147;

	output {
		layout consoles: false;
		monitor "Infected people rate" value: infected_rate;
		
		display map map_order: true {
			species road aspect: geom;
			species building aspect: geom;
			species people aspect: circle;			
		}
		
		display chart_display refresh: every(10 #cycles)  renderer: 3d {
			chart "Disease spreading" kind: series {
				data "susceptible" value: nb_people_not_infected color: #green;
				data "infected" value: nb_people_infected color: #red;
			}
		}
	}
}
