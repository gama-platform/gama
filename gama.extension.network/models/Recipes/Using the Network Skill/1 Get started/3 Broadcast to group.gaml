/**
* Name: Broadcast to a Group of Agents (MQTT)
* Author: Nicolas Marilleau
* Description: Demonstrates selective group broadcast via MQTT using topic-based filtering. A teacher agent
*   (Victoria) publishes a message to a specific group topic; only student agents subscribed to that topic
*   receive it. Other agents on different topics are unaffected. Shows how MQTT topic hierarchies can
*   implement group communication patterns in GAMA multi-agent simulations.
* Tags: network, MQTT, broadcast, group, topic, publish_subscribe, messaging, communication
*/

/**
 * Demo connection based on a default free remote server (broker.mqtt.cool, with port 1883). 
 * Using the default MQQT server requires an available internet connection. Depending on your web access, it could be slow down the simulation. 
 * It is a free and unsecure server.
 * Using YOUR server is thus adviced. You can download free solution such as ActiveMQ (http://activemq.apache.org) 
 */
model broadcast_to_a_group_of_agents

global {
	int nb_student <- 10;

	init {
		write "The default connect accesses a default free remote server (broker.mqtt.cool, with port 1883). An internet connection is thus required." color: #red;
		write "The default broket is for test only, limit the number of connections otherwise connection will be refused." color: #red;
		write "To connect to your local/remote server, change the parameters of the connect statement" color: #blue;		
		
		create Teacher(name: "Victoria") {
			do connect(with_name: name);
			//default ActiveMQ MQTT login is "admin", the password is "admin" and the port is 1883
			//do connect to:"localhost" with_name:name login:"admin" password:"admin" port: 1883;
		}

		create Student number: nb_student {
		// The name attribute of each agent being unique, we use it as an id in the connection to the server	
			do connect(with_name: name);

			// Define here the groups of agents. An agent could join or leave several group.
			do join_group(with_name: "students");
			//default ActiveMQ MQTT login is "admin", the password is "admin" and the port is 1883
			//do connect to:"localhost" with_name:name login:"admin" password:"admin" port: 1883;
		}

	}

}

species Student skills: [network] {

	reflex fetch when: has_more_message() {
		loop while: has_more_message() {
		//read a message
			message mess <- fetch_message();
			//display the message 
			write name + " fecth this lesson: " + mess.contents;
		}
	}
	
}

species Teacher skills: [network] {

	reflex send {
	//send a message
		do send(to: "students", contents: "chapter " + cycle);
	}

}

experiment start mode: gui {
	float minimum_cycle_duration <- 1 #s;
	
	output {
		layout parameters: false;
	}
}