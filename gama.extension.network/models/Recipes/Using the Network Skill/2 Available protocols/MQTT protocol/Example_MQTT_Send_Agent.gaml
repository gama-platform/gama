/**
* Name: MQTT Send Agent Example
* Author: Nicolas Marilleau, Arnaud Grignard
* Description: Like 'MQTT Send Example' but the 'network' skill is applied to the global species itself
*   (rather than a dedicated agent), showing how to embed MQTT communication directly at model level.
*   Demonstrates the 'global skills:[network]' pattern for simpler models that don't need separate
*   communicator agents.
* Tags: network, MQTT, send, skill, global, messaging, protocol, communication
*/

model MQTT_SendAgent

global skills:[network]{	
	init
	{   
		write "A MQTT server should run." color: #red;
		write "Another instance of GAMA should run the model Example_MQTT_Receive_Agent.gaml, to show how agents receive messages.";
		/**
		 * Demo connection based on a default free remote server (broker.mqtt.cool, with port 1883). 
		 * Using the default MQTT server requires an available internet connection. Depending on your web access, it could be slow down the simulation. 
		 * It is a free and unsecure server.
		 * Using YOUR server is thus adviced. You can download free solution such as ActiveMQ (http://activemq.apache.org) 
		 */
		do connect(with_name:"sender");
		
		// default ActiveMQ MQTT login is "admin", the password is "admin" and the port is 1883
		// do connect(to:"localhost", with_name:"sender" ,login:"admin", password:"admin", port: 1883);
		// do connect(to:"localhost", with_name:"sender" ,port: 1883);
		
		create NetworkingAgent number:10{	
			color <- rnd_color(255);	
			shape <-sphere(5);	
		}
	}
	reflex sendAgent{
		write "send agent on the network";
		do send(to:"receiver",contents:(9 among NetworkingAgent));	
	}
}

species NetworkingAgent skills:[moving]{
   rgb color;
   reflex update{
     do wander();
   }	
   aspect base{
   	draw shape color:color;
   }
}

experiment Network_sender mode: gui {
	output {
		layout parameters: false;
		display view renderer:3d{
			species NetworkingAgent aspect:base;
		}
	}
}
