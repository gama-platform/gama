/**
* Name: Stochastic Differential Equation
* Author: Jean-Claude Régnault
* Description: A stochastic differential equation (SDE) simulation using the Euler-Maruyama method for
*   geometric Brownian motion (GBM). GBM underlies the Black-Scholes financial model and is the simplest
*   SDE with multiplicative noise. The model simulates the evolution of several cryptocurrency prices
*   over time, with drift (trend) and volatility (noise) parameters. Demonstrates how to add a Wiener
*   process (Gaussian noise term) to a standard ODE solver step.
* Tags: equation, math, ODE, SDE, stochastic, brownian_motion, euler_maruyama, finance, cryptocurrency
*/
 
model stochastic_differential_equations

global {	
	string view <- "Month" among: ["Day","Week","Month","3 Months","Year","Lifetime"];
	int time_window_size <- 1;
	int elapsed_steps <- 1;
	float step <- 1.2;
	// step for integration	
	float dt <- 0.01;
	int nb_steps <- int(floor(1/dt));
	
	//parameters of the geometric brownian motion
  	float mu <- 0.03;
   	float sigma <- 0.25; 
   	
   	//initial condition
   	float X0 <- 1.0;
   	  	
	init {
		create SDE_agent number: 4{
			X <- X0;
		}
	}
	
	
	reflex update_time_window{
		switch view{
			match "Day"{
				time_window_size <-1;
			}
			match "Week"{
				time_window_size <-30;
			}
			match "Month"{
				time_window_size <-30;
			}
			match "3 Months"{
				time_window_size <-90;
			}
			match "Year"{
				time_window_size <-365;
			}
			match "Lifetime"{
				time_window_size <-length(first(SDE_agent).t[]);
			}
		}
	}
}

//Species which represents the SDE System 
species SDE_agent {
	//Variable to represent the discrete time for integration
	float t;
 	//Main variable 
   	float X; 	

	equation SDE simultaneously: [SDE_agent]{
		diff(X,t) = mu * X + sigma * X * sqrt(dt) * gauss(0,1)/dt;
	}
	
	reflex solving when: int(self)=0{
		solve SDE method: "Euler" step_size: dt;
		elapsed_steps <- length(t[]);
	}
}


experiment mysimulation mode: gui {
	float minimum_cycle_duration <- 0.2#s;
	//parameter "Window" var: time_window_size category: 'Choix';
	parameter "Window" var: view category: 'Choix';
	output {
		layout 	#split tabs: true consoles: false;
		display display_charts  renderer: 2d  {
			chart 'BTC price' kind: series  
				x_range: min(elapsed_steps,time_window_size*nb_steps) background: #white 
				x_tick_line_visible: false{
				data "BTC" value: first(SDE_agent).X[] color: rgb(239,142,25) marker: false;
			}
		}
		display display_charts2  renderer: 2d  {
			chart 'SOL price' kind: series 
				x_range: min(elapsed_steps,time_window_size*nb_steps)  background: #white 
				x_tick_line_visible: false{
				data "SOL" value: SDE_agent[1].X[] color: rgb(0,0,0) marker: false;
			}
		}
		display display_charts3  renderer: 2d  {
			chart 'ETH price' kind: series 
				x_range: min(elapsed_steps,time_window_size*nb_steps) background: #white 
				x_tick_line_visible: false{
				data "ETH" value: SDE_agent[2].X[] color: rgb(33, 92,175) marker: false;
			}
		}
		display display_charts4  renderer: 2d {
			chart 'XRP price' kind: series 
				x_range: min(elapsed_steps,time_window_size*nb_steps) background: #white 
				x_tick_line_visible: false{
				data "XRP" value: SDE_agent[3].X[] color: rgb(31,135,178) marker: false;
			}
		}
	}
}


