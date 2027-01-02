/**
* Name: Geometry Discretization
* Author: Patrick Taillandier
* Description: A visual reference for geometry discretization and conversion operators in GAMA. A circle
*   geometry is transformed using: 'to_squares' (packs the geometry with squares), 'to_rectangles' (packs
*   with rectangles of given dimensions), 'points_on' (samples points along the boundary), 'triangulate'
*   (Delaunay triangulation), and 'voronoi' (Voronoi diagram from boundary points). Each operator produces
*   a set of smaller geometries covering or approximating the original, useful for spatial discretization,
*   mesh generation, and density estimation.
* Tags: topology, spatial_computation, spatial_transformation, discretization, voronoi, triangulation, square
*/

model discretization

global 
{
	//Geometry that will be used for each display : a circle
	geometry init_geom <- circle (35);
	geometry init_line <- line([{10,50}, {50, 20}, {70, 80}]);
}

experiment to_squares mode: gui {
	output {
		layout consoles: false parameters: false;
		//Display that will show a circle converted in squares
		display decretization_squares renderer: 2d{
			graphics "init_geom" {draw init_geom color: #black;}
			graphics "geoms" transparency: 0.5{
				//Convert the initial circle into squares of 5.0 
				loop g over: to_squares(init_geom, 5.0) {
					draw g color: rnd_color(255);
				} 
			} 
		}
		//Display that will show a circle converted in squares overlapping the shape
		display squares_overlapping renderer: 2d{
			graphics "init_geom" {draw init_geom color: #black;}
			graphics "squares" transparency: 0.5{
				//Convert the initial circle into rectangles of 5.0 and keep the squares going out of the borders of the circle but still overlapping it
				loop g over: to_squares(init_geom,5.0, true) {
					draw g color: rnd_color(255);
				} 
			} 
		}
		//Display that will show a circle converted in squares inside the shape
		display squares_inside renderer: 2d{
			graphics "init_geom" {draw init_geom color: #black;}
			graphics "squares" transparency: 0.5{
				//Convert the initial circle into squares of 5.0 and remove the squares going out of the borders of the circle
				loop g over: to_squares(init_geom, 5.0, false) {
					draw g color: rnd_color(255);
				} 
			} 
		}		
	}
}
	
experiment to_rectangles mode: gui {
	output {
		layout consoles: false parameters: false;
		//Display that will show a circle converted in rectangles with a size of 10.0 and 5.0
		display decretization_rectangles renderer: 2d{
			graphics "init_geom" {draw init_geom color: #black;}
			graphics "geoms" transparency: 0.5{
				loop g over: to_rectangles(init_geom, {10.0,5.0}) {
					draw g color: rnd_color(255);
				} 
			} 
		}
		//Display that will show a circle converted in rectangles forming a grid of 15 cols and 20 rows
		display decretization_rectangles_grid renderer: 2d{
			graphics "init_geom" {draw init_geom color: #black;}
			graphics "geoms" transparency: 0.5{
				loop g over: to_rectangles(init_geom, 15,20) {
					draw g color: rnd_color(255);
				} 
			} 
		}
		//Display that will show a circle converted in rectangles overlapping the shape
		display rectangles_overlapping renderer: 2d{
			graphics "init_geom" {draw init_geom color: #black;}
			graphics "rectangles" transparency: 0.5{
				//Convert the initial circle into rectangles of 5.0 and keep the rectangles going out of the borders of the circle but still overlapping it
				loop g over:  to_rectangles(init_geom, {10.0,5.0}, true){
					draw g color: rnd_color(255);
				} 
			} 
		}
		//Display that will show a circle converted in rectangles inside the shape
		display rectangles_inside renderer: 2d{
			graphics "init_geom" {draw init_geom color: #black;}
			graphics "rectangles" transparency: 0.5{
				//Convert the initial circle into rectangles of 5.0 and remove the rectanges going out of the borders of the circle
				loop g over: to_rectangles(init_geom, {10.0,5.0}, false) {
					draw g color: rnd_color(255);
				} 
			} 
		}
	}
}


experiment point_on_contours mode: gui {
	output{
		layout consoles: false parameters: false;
		//Display that will show a circle with points on its perimeter every 10.0
		display points_on_contours renderer: 2d{
			graphics "init_geom" {draw init_geom color: #black;}
			graphics "geoms" transparency: 0.5{
				loop g over: points_on(init_geom,10.0) {
					draw circle(2) at: g color: #red;
				} 
			} 
		}
	}	
}
experiment triangles_voronoi mode: gui {
	output{
		layout consoles: false parameters: false;
		//Display that will show a circle triangulated
		display triangles renderer: 2d{
			graphics "init_geom" {draw init_geom color: #black;}
			graphics "triangles" transparency: 0.5{
				loop g over: triangulate(init_geom, 0.01) {
					draw g color: rnd_color(255);
				}
			} 
		}
		
		display voronoi renderer: 2d{
			//Creates a voronoi diagram from the points given and display them
			graphics "geoms" transparency: 0.5{
				loop g over: voronoi([{10,10},{10,10},{80,80},{80,10},{10,80}, {40,40}]) {
					draw g color: #red border: #black;
				}
			}
			graphics "points" {
				loop pt over: [{10,10},{10,10},{80,80},{80,10},{10,80}, {40,40}] {
					draw circle(2) at: pt color: #black;
				}
			} 
		}
		
		
	}	
}	
experiment to_sub_geometries mode: gui {
	output{
		layout consoles: false parameters: false;
		display to_sub_geometries_polygon renderer: 3d map_order: true{
			graphics "init_geom" {draw init_geom color: #black;}
			graphics "geoms" transparency: 0.5{
				//Convert the initial circle into 3 sub-geometries representing respectively 30%, 50% and 20% of the init geom using square of 0.5meters size
				loop g over: to_sub_geometries(init_geom,[0.3, 0.5, 0.2], 0.5) {
					draw g color: rnd_color(255) border:#black;
				} 
			} 
		}
		display to_sub_geometries_lines renderer: 3d map_order: true{
			graphics "geoms" transparency: 0.5{
				//Convert the initial line into 3 sub-geometries representing respectively 30%, 50% and 20% of the line
				loop g over: to_sub_geometries(init_line,[0.3, 0.5, 0.2]) {
					draw g + 0.5 color: rnd_color(255) border: #black;
				} 
			} 
			graphics "init_line" {draw init_line color: #black;}
			
		}
	}
}
