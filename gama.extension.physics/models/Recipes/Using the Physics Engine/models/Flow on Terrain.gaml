/**
* Name: Flow on Terrain
* Author: Alexis Drogoul
* Description: Simulates water-like particles flowing over an uneven terrain loaded from a DEM (Digital
*   Elevation Model). The terrain is a static physics body; small ball agents are created continuously at
*   the top and flow downhill under gravity, bouncing off slopes and accumulating in low-lying areas.
*   Demonstrates how to use a real-world DEM as a physics surface and how to simulate granular or fluid
*   flow using the physics engine.
* Tags: physics_engine, 3d, terrain, DEM, flow, gravity, fluid, elevation, physical_world
*/


model Terrain

global parent: physical_world {
	bool use_native <- true;
	// We scale the DEM up a little
	float z_scale <- 0.5;
	float step <-  1.0/30;	
	bool flowing <- true;
	point gravity <- {-z_scale/4, z_scale, -9.81};
	int number_of_water_units <- 1 min: 0 max: 10;
	list<point> origins_of_flow <- [{17,4}, {55,4}];
	field terrain <- field(grid_file("../images/DEM/RedRiver.asc"));

	geometry shape <- box({terrain.columns, terrain.rows, max(terrain)*z_scale});
	float friction <- 0.0;
	float restitution <- 0.5;


	init {
		accurate_collision_detection <- true;
		max_substeps <- 100;
		do register([self]);
	}

	reflex flow {
			loop origin_of_flow over: origins_of_flow {
				int x <- int(min(terrain.columns - 1, max(0, origin_of_flow.x + 10)));
				int y <- int(min(terrain.rows - 1, max(0, origin_of_flow.y + 10)));
				point p <- origin_of_flow + {rnd(10) - 5, rnd(10 - 5), terrain[x, y] + 20};
				create water(location:p) number: number_of_water_units;
			}
	}
}

species water skills: [dynamic_body] {
	geometry shape <- sphere(1.0);
	float friction <- 0.0;
	float damping <- 0.0;
	float mass <- 0.5;
	rgb color <- one_of(brewer_colors("Blues"));
	

	aspect default {
		if (location.y > 10){
		draw shape color: color;}
	}
	
		
	reflex manage_location when: location.z < -20 {
		do die();
	}

} 

experiment "Four different scales" mode: gui {
	
	string camera_loc <- #from_up_front;
	int distance <- 200;
	
	action _init_() {
		create simulation(z_scale:0.3);
		create simulation(z_scale:1.0);
		create simulation(z_scale:2.0);
		create simulation(z_scale:3.0);
	} 
	parameter "Location of the camera" of: experiment var: camera_loc among: [#from_up_front, #from_above, #from_up_left, #from_up_right];
	parameter "Distance of the camera" of: experiment var: distance min: 1 max: 1000 slider: true;
 	parameter "Number of water agents per cycle" var: number_of_water_units;
	
	output {
		layout #split consoles: false;
		display "Flow" renderer: 3d background: #white antialias: true {
			camera #default location: experiment.camera_loc distance: experiment.distance dynamic: true;
			light #ambient intensity: rgb(185, 205, 228) ground: rgb(135, 128, 118);
			light #default kind: #direction intensity: rgb(250, 248, 240) direction: {0.5, 0.45, -1.0} shadow: true;
			effects shadows: true ao: 0.55 specular: true;
			graphics world {
				draw "Scale: " + z_scale color: #cadetblue font: font("Helvetica", 18, #bold) at: {world.location.x, -10, 25} anchor: #center depth: 2 rotate: -90::{1,0,0};
				draw aabb wireframe: true color: #lightblue;
			}
			mesh terrain grayscale: true triangulation: true refresh: false scale: z_scale smooth: 2 isolines: true;
			species water;
			event #mouse_down {
				point p <- #user_location;
				origins_of_flow << {p.x, p.y};
			}
		}

	}
	
	
	
	}
	
experiment "Largest scale" mode: gui {
	
	string camera_loc <- #from_up_front;
	int distance <- 200;
	
	action _init_() {
		create simulation(z_scale:3.0);
	} 
	
	output {
		layout #split consoles: false parameters: false;
		display "Flow" renderer: 3d background: #white antialias: true camera: #from_up_front{
			light #ambient intensity: rgb(185, 205, 228) ground: rgb(135, 128, 118);
			light #default kind: #direction intensity: rgb(250, 248, 240) direction: {0.5, 0.45, -1.0} shadow: true;
			effects shadows: true ao: 0.55 specular: true;
			mesh terrain grayscale: true triangulation: true refresh: false scale: z_scale isolines: true;
			species water;
		}

	}}
	