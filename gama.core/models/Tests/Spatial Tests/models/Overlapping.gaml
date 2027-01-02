/**
* Name: overlapping
* Author: Truong Chi Quang
* Description: This wizard creates a new test experiment
* Tags: geometry, spatial, test
*/
model TestOverlapping
global {
	geometry shape <- envelope(square(100));
	init {
		create polygon_square(location:location)  ;	
		list<cell> ovelapped_cell <-cell overlapping (first(polygon_square)) ;
	}
	
	
	
	
	/** Insert the global definitions, variables and actions here */
	
	test "Overlapping Test" {
		list<cell> ovelapped_cell;
		using topology(self) {
			ovelapped_cell <-cell overlapping (first(polygon_square)) ;
		}
		assert length(ovelapped_cell)=9;
	}
	
}

grid cell width: 5 height: 5{
	float grid_value <-1.0;
	rgb color<- #green;
	rgb border<- #black;  
}

species polygon_square {
	geometry shape<- square(50) ;
	
	aspect default {
		draw shape color: #red border: #black ;
	} 	
}

experiment "Overlapping" mode: test;

experiment "With Visualization" mode: gui {
	output {
		layout consoles: false parameters: false;
		display map {
			
			grid cell border: #black;
			species polygon_square;
		}	
	}	
}
