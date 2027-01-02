/**
* Name: Pong Teleportation via MQTT (Send Agent)
* Author: Nicolas Marilleau
* Description: Advanced MQTT model demonstrating agent teleportation across 3 parallel simulation instances.
*   The simulation space is partitioned; each instance manages its own region. When an agent crosses a
*   boundary, it is serialized to a map, transmitted via MQTT, and recreated in the receiving simulation.
*   Demonstrates how to send complex structured data (agent state as map/list) over MQTT and reconstruct
*   agents from received messages.
* Tags: network, MQTT, multi_simulation, teleportation, distributed, agent, serialization, protocol
*/

/**
 * Demo connection based on a default free remote server (broker.mqtt.cool, with port 1883). 
 * Using the default MQQT server requires an available internet connection. Depending on your web access, it could be slow down the simulation. 
 * It is a free and unsecure server.
 * Using YOUR server is thus adviced. You can download free solution such as ActiveMQ (http://activemq.apache.org) 
 */


model PongTeleportation

global {
	int numberOfSimulation <- 3;
	int simulation_id <- 0;
	string prefixName <- "SIMULATION_";
	geometry shape <- rectangle(200,100);
	
	init
	{
		name <- prefixName+simulation_id;
		create Pong number:10{
			myColor <- rnd_color(255);		
		}
		create Buffer(zone:0);
		create Buffer(zone:1);
	}
}


species Buffer skills:[network]
{
	int zone;
	string next_agent;
	init{
		name <- "buffer_"+world.name+string(zone);
		next_agent <- "buffer_"+(world.prefixName+((1+simulation_id) mod numberOfSimulation)) +string((zone+1)mod 2);
		shape <- rectangle(10,100);
		if(zone = 0){
			location <- point(5,50);
		} else {
			location <- point(195,50);
		}
		do connect (with_name:name);
		do join_group (with_name:"buffer");
		write "my name "+ name +" " + next_agent;
	}
	
	reflex teleport{
		list<Pong> to_move <- Pong where(each.last_zone = -1 and each overlaps shape);
		loop ping over:to_move
		{
			write "send agent";
			map<string,unknown> msg <- map(["name"::ping.name,"mcolor"::ping.myColor, "location"::(ping.location - {self.location.x,0})]);
			string smsg <- serialize(msg);
			do send (to:next_agent,contents:msg);
			ask ping { do die();}
		}
	}
	reflex enable_teleport{
		list<Pong> internal <- Pong where(each.last_zone = self.zone and !( self.shape overlaps each.location));
			
		ask internal {
			last_zone <- -1;
		}
	}
	
	reflex retrieve_agent when: has_more_message() {
		loop while:has_more_message()
		{
			message msg <- fetch_message();
			map<string, unknown> details <- map(msg.contents);
			create Pong(name:details["name"],myColor:details["mcolor"],location:details["location"])
			{
				location <- {myself.location.x,location.y};
				last_zone <- myself.zone;
			}
		}
	}
	
	aspect default{
		draw shape color:#pink;
	}
}

species Pong 
{
	rgb myColor;
	int last_zone <- -1;
	
	reflex pongMove
	{
		location <- location + {1,0};
	}
	
	aspect default
	{
		draw circle(2) color:myColor;
	}
}


experiment start
{
	//definition of a minimal duration for each cycle. As the model is very simple, it can run too fast to observe the results, so we slow it down.
	float minimum_cycle_duration <- 0.1;
	
	// number of simulations running in parallel.
	int nb_simul <- 3;
	
	init {	
		simulation.simulation_id <- 0;
		simulation.seed <- 1.0;
		loop i from:1 to: nb_simul -1
		{
			create simulation(simulation_id:i, seed:1+i, numberOfSimulation:nb_simul);
						
		}
	}
	output{
		layout horizontal([0::5000, 1::5000, 2::5000]) tabs: true editors: false parameters: false;
		
		display map{
			species Pong;
			species Buffer transparency:0.5;
		}
	}
}