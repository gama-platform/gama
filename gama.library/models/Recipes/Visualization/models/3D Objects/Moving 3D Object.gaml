/**
* Name: Moving 3D Object
* Author: Patrick Taillandier, Tri Nguyen-Huu, Arnaud Grignard
* Description: Shows how to load and animate a 3D OBJ model with dynamic rotation. An agent moves along a
*   path using the 'goto' action and the OBJ file is drawn at the agent's location. The 'rotate' facet of
*   the draw statement applies a 3D rotation expressed as an axis-angle pair, allowing the model to yaw,
*   pitch, and roll the object realistically as it moves. Useful as a reference for animating vehicles,
*   aircraft, or any 3D object that needs orientation-aware rendering.
* Tags: load_file, 3d, obj, moving, goto, rotation, animation, visualization, display
*/

model Moving3Dobject

global {
	
	init { 
		create boat;
	}  
} 

species boat skills: [moving]{
	point target <- any_location_in(world);
	reflex move {
		do goto(target: target, speed:0.5);
		if (target = location) {
			target <- any_location_in(world);
		}	
	}
	aspect obj {
		//we draw an obj file in the aspect apply an initial rotation r0 to give the boat the right orientation and apply a composition of rotation (pitch,roll,yaw) and 
		//the location of a obj file is centroid of the bounding box, so we add with the "at" facet a translated along the z axis to place the boat on the water and not inside
		//the size represents here the max size of the bounding box
		//at last, we dynamically apply a rotation to the boat to make it head in direction of the heading of the agents. 
		pair<float,point> r0 <-  -90::{1,0,0};	
		pair<float,point> pitch <-  5 * cos(cycle*10) ::{1,0,0};
		pair<float,point> roll <- 20*sin(cycle*3)::{0,1,0};
		pair<float,point> yaw <- 1*sin(cycle*7)::{0,0,1};
		draw obj_file("../../includes/boat/fishing-boat.obj", rotation_composition(r0,pitch,roll,yaw)) at: location + {0,0,9} size: 5 rotate: heading + 90;
	}	
}	


experiment Display  mode: gui {
	output synchronized: true {
		layout #split consoles: false parameters: false;
		display ComplexObject renderer: 3d background: rgb(184, 198, 210) axes: false {
			camera 'default' location: {-34.826, 115.0892, 54.4789} target: {50.0, 50.0, 0.0};
			light #ambient intensity: rgb(175, 192, 208) ground: rgb(62, 84, 102);
			light #default kind: #direction intensity: rgb(255, 244, 224) direction: {0.45, -0.55, -0.75} shadow: true;
			effects shadows: true ao: 0.45 specular: true rim: (rgb(225, 238, 250)::0.45) vignette: 0.30; //ao: 0.45 specular: true fog: (rgb(184, 198, 210)::0.60) rim: (rgb(225, 238, 250)::0.45) tonemap: true vignette: 0.30;
			graphics seabed refresh: false {
				draw world color: rgb(26, 48, 66);
			}
			species boat aspect: obj;
			graphics world transparency: 0.4 {
				draw world depth: 5 texture: ("../../images/water.gif");
			}
		}
	}
}

