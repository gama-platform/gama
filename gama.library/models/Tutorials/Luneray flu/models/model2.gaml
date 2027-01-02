/**
* Name: Luneray's Flu - Step 2
* Author: Patrick Taillandier
* Description: Second step of the Luneray's Flu tutorial. Adds monitoring and visualization to the epidemic
*   model: a time-series chart tracks the infected population over time, a monitor displays the current
*   infected count, and a stopping condition (pause_when) halts the simulation when no more infected agents
*   remain. This step introduces the core analysis and output tools available in GAMA experiments.
* Tags: chart, monitor, pause, tutorial, epidemic, flu, output
*/

model model2

global {
	int nb_people <- 2147;
	int nb_infected_init <- 5;
	float step <- 5 #mn;
	geometry shape<-square(1500 #m);
	
	int nb_people_infected <- nb_infected_init update: people count (each.is_infected);
	int nb_people_not_infected <- nb_people - nb_infected_init update: nb_people - nb_people_infected;
	float infected_rate update: nb_people_infected/nb_people;
	
	init{
		create people number:nb_people;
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
	
	reflex move{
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

experiment main mode: gui {
	parameter "Nb people infected at init" var: nb_infected_init min: 1 max: 2147;

	output {
		layout consoles: false;
		monitor "Infected people rate" value: infected_rate;
		
		display map {
			species people aspect:circle;	
		}
		
		display chart_display refresh: every(10 #cycles)  renderer: 3d {
			chart "Disease spreading" kind: series {
				data "susceptible" value: nb_people_not_infected color: #green;
				data "infected" value: nb_people_infected color: #red;
			}
		}
	}
}