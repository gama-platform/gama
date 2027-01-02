/**
* Name: Simple Ping-Pong (MQTT)
* Author: Nicolas Marilleau, Arnaud Grignard
* Description: The simplest network model in GAMA: two agents exchange 'ping' and 'pong' messages via
*   MQTT. One agent sends 'ping'; the other receives it and replies 'pong'; the first receives 'pong' and
*   sends 'ping' again. Uses a public free MQTT broker (broker.mqtt.cool:1883) — requires internet access.
*   This is the entry point for all MQTT-based network communication in GAMA.
* Tags: network, MQTT, messaging, ping_pong, protocol, communication
*/

/**
 * Demo connection based on a default free remote server (broker.mqtt.cool, with port 1883). 
 * Using the default MQQT server requires an available internet connection. Depending on your web access, it could be slow down the simulation. 
 * It is a free and unsecure server.
 * Using YOUR server is thus adviced. You can download free solution such as ActiveMQ (http://activemq.apache.org) 
 */
model PING_PONG_model

global {
	list<string> clients <- ["ping", "pong"];

	init {
		write "The default connect accesses a default free remote server (broker.mqtt.cool, with port 1883). An internet connection is thus required." color: #red;
		write "The default broket is for test only, limit the number of connections otherwise connection will be refused." color: #red;
		write "To connect to your local/remote server, change the parameters of the connect statement" color: #blue;
		//create Ping agent
		create PING_PONG(name: "ping", dest:"pong") {
			do connect(with_name: name);
		}
		//create Pong agent
		create PING_PONG(name: "pong", dest:"ping") {
			do connect(with_name: name);
			do send(to: dest, contents: "This message is sent by " + name + " to " + dest);
		}
		//default ActiveMQ MQTT login is "admin", the password is "admin" and the port is 1883
		//do connect to:"localhost" with_name:name login:"admin" password:"admin" port: 1883;
	}

}

species PING_PONG skills: [network] {
	string dest;

	reflex fetch when: has_more_message() {
		loop while: has_more_message() {
		//read a message
			message mess <- fetch_message();
			//display the message 
			write name + " fecth this message: " + mess.contents;
			//send a message
			do send(to: dest, contents: "This message is sent by " + name + " to " + dest);
		}
	}

}

experiment start mode: gui {
	float minimum_cycle_duration <- 0.5 #s;
	
	output {
		layout parameters: false;
	}
}