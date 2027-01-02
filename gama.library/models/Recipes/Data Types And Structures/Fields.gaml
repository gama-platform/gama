/**
* Name: Fields
* Author: Kevin Chapuis
* Description: Illustrates the declaration and manipulation of 'field' data structures in GAML. A field is a
*   two-dimensional raster data structure — essentially a grid of float values — typically loaded from a GeoTIFF or
*   ASC raster file. Fields can be used to represent continuous spatial data such as elevation, temperature, or
*   density maps. This model shows how to load a field from a file, perform arithmetic operations on fields, and
*   display them in the GAMA interface.
* Tags: field, raster, grid, spatial, elevation, geotiff
*/


model Fields

global  {
	field field_display <-  field(grid_file("includes/Lesponne.tif"));
	field var_field <- copy(field_display) - mean(field_display);
}

species declaring_field {
	
	/*
	 * Declaration of a field
	 */
	field field_from_grid <- field(matrix(cell));
	// Initialize a field from a asc simple raster file
	field field_from_asc <- field(grid_file("includes/grid.asc"));
	// initialize using a tiff raster file
	field field_from_tiff  <-  field(grid_file("includes/Lesponne.tif"));
	
	// Init from a user defined matrix
	field field_from_matrix  <- field(matrix([[1,2,3],[4,5,6],[7,8,9]]));
	//  init an empty field of a given size
	field empty_field_from_size <- field(10,10);
	// init a field for of a given value
	field full_field_from_size<- field(10,10,1.0);  
	// init a field of given size, with a given value and no data
	field full_field_from_size_with_nodata <- field (1,1,1.0,0.0);
	
	init {
		write "";
		write "== DECLARING FIELD ==";
		write "";
		write sample(field_from_grid);
		write sample(field_from_asc);
		write sample(field_from_tiff);
		write sample(field_from_matrix);
		write sample(empty_field_from_size);
		write sample(full_field_from_size);
		write sample(full_field_from_size_with_nodata);
		write "";
		
	}
	
}


species manipulating_field {
	init {
		write "";
		write "== MANIPULATING FIELD ==";
		write "";
		// max-minimum value of the field
		write sample(max(field_display));
		write sample(min(field_display));
		write sample(mean(field_display));
		// accessing bands of the field 
		write sample(field_display.bands[1]);
		write sample(field_display.bands[2]);
		write sample(field_display.bands[3]);
		write "";	
	}
}

//Grid that will be saved in the ASC File
grid cell width: 100 height: 100 {
	float grid_value <- rnd(1.0,self distance_to world.location);
	rgb color <- rgb(255 * (1 - grid_value / 100), 0,0);
}

experiment Fields mode: gui {
	user_command "Declaring field" {create declaring_field;}	
	user_command "Manipulating field" {create manipulating_field;}	
}

experiment Field_view mode:gui{
	output {
		layout #split parameters: false;
		display "field through mesh" renderer:3d {
			mesh field_display grayscale:true scale: 0.05 triangulation: true smooth: true refresh: false;
		}
		display "rgb field through mesh" renderer:3d {
			mesh field_display color:field_display.bands scale: 0.1 triangulation: true smooth: 4 refresh: false;
		}
		display "rnd field with palette mesh"  renderer:3d {
			mesh field_display.bands[2] color:scale([#red::100, #yellow::115, #green::101, #darkgreen::105]) scale:0.2 refresh: false ;
		}
		display "var field" renderer:3d  {
			mesh var_field color:(brewer_colors("RdBu")) scale:0.0;
		}
	}
}