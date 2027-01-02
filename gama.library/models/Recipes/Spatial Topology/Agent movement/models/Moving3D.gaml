/**
* Name: Movement in 3D
* Author: Arnaud Grignard, Tri Nguyen-Huu
* Description: Demonstrates all four movement actions provided by the 'moving3D' skill: 'move' (free random
*   3D movement), 'wander' (random heading change in 3D), 'goto' (3D shortest-path navigation toward a
*   target), and 'follow' (3D path following). Each action is shown in a separate experiment. This model is
*   the primary reference for 3D agent navigation in GAMA, covering both unguided and graph-constrained
*   movement in three-dimensional space.
* Tags: 3d, agent_movement, graph, skill, moving3D, wander, goto, follow
*/



model Moving3DModel   

global {
	int number_of_agents min: 1 <- 250 step:10; 
	int envSize max:100 <-100;
	int mazeSize <-10;
	int radius min: 1 <- 1 ;
	int directionSize min: 1 <- 10 ;
	string movingType <-"move";
	graph mazeGraph;
	geometry shape <- cube(envSize);
	bool trace <-false;
	string agentAspect <- "direction" among:["circle", "sphere","direction"];

	init { 
		
		if(movingType = "move" or movingType = "complete"){
		  create movingAgent number: number_of_agents{
	  		location <- {rnd(envSize), rnd(envSize), rnd(envSize)};
		    color<-#red;	
		  }	
		}
		  
		if(movingType = "wander" or movingType = "complete"){
			create wanderAgent number: number_of_agents{
			  location <- {rnd(envSize), rnd(envSize), rnd(envSize)};
			  color<-#green;	
			}
		}
		
		if(movingType = "goto" or movingType = "complete"){
			create gotoAgent number: number_of_agents{
			  location <- {rnd(envSize), rnd(envSize), rnd(envSize)};
			  myTarget <-{rnd(envSize),rnd(envSize),rnd(envSize)};
			  color<-#yellow;
			}
		}
		
		if(movingType = "gotoOnNetwork" or movingType = "complete"){
			
			loop i from:0 to:mazeSize{
		      loop j from:0 to: mazeSize{
			    loop k from:0 to:mazeSize{
			      create cell{
				    location <-{(i)*envSize/mazeSize,(j)*envSize/mazeSize, (k)*envSize/mazeSize};
			      }	
			    }	
	          }
		    }
		    create gotoAgentOnNetwork number: number_of_agents{
			  location <- {floor(rnd(envSize)/mazeSize)*10, floor(rnd(envSize)/mazeSize)*10, floor(rnd(envSize)/mazeSize)*10};
			  myTarget <-{0,0,0};
			  speed <-0.1;
			  color<-#orange;		
			}
		    mazeGraph <- as_distance_graph(cell, 10.0,edge_agent);
	
		}
	 }
}

species abstractAgent skills: [moving3D]{
	rgb color;
	aspect default {
		if(agentAspect = "sphere"){
			draw sphere(radius) color:color at:{location.x,location.y,location.z-radius/2};
		}
		if(agentAspect = "circle"){
			draw circle(radius) color:color;
		}
		if(agentAspect = "direction"){
		  draw sphere(radius) color:color at:{location.x,location.y,location.z-radius/2};
          draw line([{location.x,location.y,location.z},{location.x+directionSize*cos(pitch)*cos(heading),location.y+directionSize*cos(pitch)*sin(heading),location.z+directionSize*sin(pitch)}]) end_arrow:1.0 color:color;	
		}  	 	
    }
} 

species movingAgent  parent:abstractAgent{ 
	reflex move{
	  do move();
	}		
}

species wanderAgent parent:abstractAgent{ 
	reflex wander{
	  do wander(amplitude:90.0);
	}
}

species gotoAgent parent:abstractAgent{ 
	point myTarget;
	string gotoType;
	reflex goto{
		myTarget<-{rnd(envSize),rnd(envSize),rnd(envSize)};
		do goto(target:myTarget);	  
	}
}

species gotoAgentOnNetwork parent:abstractAgent{ 
	point myTarget;
	string gotoType;
	reflex goto{
	  	do goto(target:myTarget, on: mazeGraph);
	}		
}
    
species cell schedules:[]{
	aspect myPoint{
		draw sphere(0.01 * envSize/mazeSize) color:rgb(255,255,255,0.5) at:location ;
	}
}

species edge_agent schedules:[]{
	aspect base {
		draw shape color: rgb(255,255,255);
	}
}
	
	
experiment base virtual:true{
	parameter 'Number of Agents' var:number_of_agents category: 'Initialization'; 
	parameter var:envSize; 
	parameter var:mazeSize;
	parameter 'Radius' var:radius;
	parameter 'direction size'var:directionSize;
	parameter "Trace" var:trace <- false;	
	float minimum_cycle_duration <- 0.05#s;
}

experiment Moving  mode: gui parent:base{
	parameter "Movement" var:movingType <- "move";
	output {
		layout consoles: false;	
		display MovingAgent renderer:3d  background:rgb(10,40,55) {
			camera 'default' location: {55.5312,184.9648,188.2995} target: {55.5312,18.3657,0.0};
			species movingAgent trace:trace;
		}
	}
}

experiment Wandering  mode: gui parent:base{
	parameter "Movement" var:movingType <- "wander";
	output {
		layout consoles: false;	
		display WanderingAgent renderer:3d  background:rgb(10,40,55) {
			camera 'default' location: {55.5312,184.9648,188.2995} target: {55.5312,18.3657,0.0};
			species wanderAgent trace:trace;
		}
	}
}

experiment Goto  mode: gui parent:base{
	parameter "Movement" var:movingType <- "goto";
	output {
		layout consoles: false;	
		display GotoAgent renderer:3d  background:rgb(10,40,55) {
			camera 'default' location: {55.5312,184.9648,188.2995} target: {55.5312,18.3657,0.0};
			species gotoAgent trace:trace;
		}
	}
}

experiment GotoOnNetwork  mode: gui parent:base{
	parameter "Movement" var:movingType <- "gotoOnNetwork";
	output {
		layout consoles: false;
			
		display GotoOnNetworkAgent renderer:3d background:rgb(10,40,55) {
			camera 'default' location: {-149.2264,96.1645,136.3544} target: {115.5586,27.6864,0.0};
			species gotoAgentOnNetwork trace:trace;
			species cell aspect:myPoint;
			species edge_agent aspect: base ;
		}
	}
}

experiment Complete  mode: gui parent:base{
	parameter "Movement" var:movingType <- "complete";
	output {
		layout consoles: false;
			
		display GotoOnNetworkAgent renderer:3d background:rgb(10,40,55) {
			camera 'default' location: {-51.3023,242.3741,147.6937} target: {153.2868,19.1041,0.0};
			species movingAgent coordinates: #world position:{0,0,0} trace:trace;
			species wanderAgent coordinates: #world position:{envSize,0,0} trace:trace;
			species gotoAgent coordinates: #world position:{envSize*2,0,0} trace:trace;
			species gotoAgentOnNetwork coordinates: #world position:{envSize*3,0,0} trace:trace;
			species cell coordinates: #world aspect:myPoint position:{envSize*3,0,0};
			species edge_agent coordinates: #world aspect: base position:{envSize*3,0,0};
		}
	}
}







