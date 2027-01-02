/***
* Name: Influence of the Integration Step (Lotka-Volterra)
* Author: Tri Nguyen-Huu, Huynh Quang Nghi, Benoit Gaudou
* Description: Shows how the ODE integration step size (h) affects solution accuracy on a Lotka-Volterra
*   model. Lotka-Volterra solutions are periodic; with a large step (h=1) periodicity is lost and the
*   numerical solution diverges from the true trajectory. Smaller steps give more accurate but slower
*   results. Helps users choose an appropriate step size for their ODE models.
* Tags: equation, math, ODE, lotka_volterra, integration_step, numerical_accuracy, step_size
***/

model LVInfluenceoftheIntegrationstep

global {
	init {
		create userLV(h:0.01,x:2.0,y:2.0);	
		create userLV(h:1.0,x:2.0,y:2.0);									
	}
}

species userLV {
	float t;
	float x ; 
	float y ; 
	float h;
	float alpha <- 0.8 ;
	float beta  <- 0.3 ;
	float gamma <- 0.2 ;
	float delta <- 0.85;
	
	equation eqLV { 
		diff(x,t) =   x * (alpha - beta * y);
		diff(y,t) = - y * (delta - gamma * x);
    }		
    
	reflex solving {
		solve eqLV method: #rk4 step_size: h;
	}
}

experiment examples mode: gui {
	float minimum_cycle_duration <- 0.05#s;
	output {	
		layout horizontal([vertical([0::100,1::100])::100,2::100]) tabs: true consoles: false parameters: false;	
		display "h=0.01"  toolbar: false  renderer: 2d {
			chart 'Lotka-Voltera dynamics (time series)' kind: series 
				background: rgb(47,47,47) color: #white
				y_label: "pop" x_tick_line_visible: false{
				data "x (h=0.01)" value: first(userLV).x[] color: rgb(52,152,219) marker: false thickness: 2;
				data "y (h=0.01)" value: first(userLV).y[] color: rgb(41,128,185) marker: false thickness: 2;
//				data "x (h=1)" value: last(userLV).x color: rgb(243,156,18) marker: false thickness: 2;
//				data "y (h=1)" value: last(userLV).y color: rgb(230,126,34) marker: false thickness: 2;				
			}			
		}
		display "h=1"   toolbar: false  renderer: 2d {
			chart 'Lotka-Voltera dynamics (time series)' kind: series 
			background: rgb(47,47,47) color: #white
			y_label: "pop" x_tick_line_visible: false{
//				data "x (h=0.01)" value: first(userLV).x color: rgb(52,152,219) marker: false thickness: 2;
//				data "y (h=0.01)" value: first(userLV).y color: rgb(41,128,185) marker: false thickness: 2;
				data "x (h=1)" value: last(userLV).x[] color: rgb(243,156,18) marker: false thickness: 2;
				data "y (h=1)" value: last(userLV).y[] color: rgb(230,126,34) marker: false thickness: 2;				
			}			
		}		
		display "Phase Portrait"  toolbar: false  renderer: 2d  {
		chart 'Lotka-Voltera dynamics (phase portrait)' kind: xy 
			background: rgb(47,47,47) color: #white y_label: "y" x_label: "x"
			x_range: {0,8} y_range: {0,5.3}{
				data "h=0.01" value: [first(userLV).x,first(userLV).y] color: rgb(52,152,219) marker: false;			
				data "h=1" value: [last(userLV).x,last(userLV).y] color: rgb(243,156,18) marker: false;			
			}		
		}						
	}
}