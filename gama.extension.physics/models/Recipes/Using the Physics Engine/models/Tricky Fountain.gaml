/**
* Name: Tricky Fountain
* Author: Arnaud Grignard, Alexis Drogoul
* Description: A physics demonstration with a whimsical twist: water balls fall into a tank bounded by a
*   floor and four walls, using the Bullet physics engine. The camera viewpoint is manipulated via
*   'camera_location' and 'camera_target' to give the illusion of a fake gravity direction — the world
*   appears rotated even though physics simulates standard downward gravity. Illustrates camera control
*   tricks and demonstrates that physics and display perspective can be decoupled.
* Tags: physics_engine, skill, 3d, camera, gravity, water, tank, visualization, physical_world
*/
model Tank

/**
 * The model is inheriting from 'physical_world' a special model species that provides access to the physics engine -- and the possibility
 * to manage physical agents. In this model, the world itself is not a physical agent
 */
global parent: physical_world {
	bool use_native_library <- false;
	//Dimensions of the environment
	int dim <- 100;
	//Step (in #sec) passed to the physics engine. The same step is used for the simulation and the physics engine. The accuracy and synchronization
	//between the two can be controlled by max_substeps 
	float step <- 0.1; 
	//When this variable is true (the default), all the agents that inherit from dynamic_body or static_body are automatically registered as
	//physical agents of this world. Otherwise, they have to be registered manually (using the 'register' action)
	bool automated_registration <- true;
	//The shape of the environment. Since it is not part of the physical world, could be anything
	geometry shape <- rectangle(dim, dim);
	
	

	init { 
		//The floor is a large flat box in the middle of the world.
		create pillarAndFloor {
			shape <- box({dim * 2, dim * 2, 1}) at_location {dim / 2, dim / 2, -5};
		}
		//On which we create the bottom of the fountain 
		create wall {
			shape <- box({dim, dim, 10}) at_location {dim / 2, dim / 2, -5};
		}
		float depth <- dim/6;
		//We then create the walls of the fountain itself as four vertical flat boxes
		create wall from: [
			box({dim, 2, depth}) at_location {dim / 2, dim, 0}, 
			box({dim, 2, depth}) at_location {dim / 2, 0, 0}, 
			box({2, dim, depth}) at_location {0, dim / 2, 0}, 
			box({2, dim, depth}) at_location {dim, dim / 2, 0}];
		//And finally, the pillar, a vertical cylinder
		create pillarAndFloor {
			shape <- cylinder(4, dim - 10) at_location {dim / 2, dim / 2, 0};
		}

	}

	//Every 5 steps the world creates 5 water agents at the same place. No need to provide them with a velocity or
	//an impulse: the immediate resolution of the physical forces make them spring 
	reflex flow when: every(5 #cycle) {
		create water number: 5 {
				location <- {dim/2, dim/2, dim};
		}
	}
	
	
	//Here comes the trick of the model. Whenever the user rotates, tilts, or flips the view upside down,
	//gravity is aligned with the screen's downward direction (-#camera_up) so water drops always fall towards
	//the bottom of the display.
	reflex compute_gravity {
		point up <- #camera_up;
		if (up != nil and norm(up) > 0) {
			gravity <- (-up / norm(up)) * 9.81;
		}
	}
}


/**
 * Species that represent the walls of the tank. They are static physical objects with no behavior
 */

species wall skills: [static_body];

species pillarAndFloor skills: [static_body];


/**
 * Species that represents the balls falling from the fountain, using the skill dynamic_body
 */
species water skills: [dynamic_body] {
	//The shape of water drops is a sphere between 1 and 2 of radius
	geometry shape <- sphere(rnd(2.0) + 1.0);
	//They are provided with a mass (otherwise they would 'float')
	float mass <- 3.0;
	rgb color <- one_of(brewer_colors("Blues")); 
	//This provides some 'bounciness' when they hit other agents
	float restitution <- 0.5;
	//This provides some stability
	float angular_damping <- 0.9;
	float contact_damping <- 0.9;
	
	//When water drops fall out of the fountain area in any direction, they are eliminated (from the simulation and the physical world)
	reflex when: location.z < -20 or (location distance_to {dim / 2, dim / 2, dim / 2}) > dim * 3 {
		do die();
	}
}  

experiment "3D View" mode: gui {
	output { 
		//The initial orientation of the display makes water drops 'fall' slightly towards the user... calling (hopefully) from immediate action!
		display Flow renderer: 3d background: #black axes: false  {
			camera #default location: {50,300,150} target: {dim/2,dim/2,10};
			light #ambient intensity: rgb(110, 130, 160) ground: rgb(48, 52, 62);
			light #default kind: #direction intensity: rgb(245, 248, 255) direction: {0.4, 0.45, -1.0} shadow: true;
			effects shadows: true ao: 0.6 specular: true rim: (#lightcyan::0.45) tonemap: true vignette: 0.35;
			species water {draw shape color: color;}
			species wall refresh: false {draw shape texture: image_file("../images/marble2.jpg");}
			species pillarAndFloor refresh: false {draw shape texture: image_file("../images/marble.jpg");}
		}

	}

}

