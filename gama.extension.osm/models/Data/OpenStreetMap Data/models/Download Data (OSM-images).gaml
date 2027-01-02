/**
* Name: Download Spatial Data (OSM and Images)
* Author: Patrick Taillandier
* Description: Demonstrates how to automatically download and prepare a complete geographic environment from online
*   sources. Starting from a shapefile defining the study area, the model downloads: (1) OpenStreetMap vector data
*   (roads, buildings, points of interest, land use, etc.) from the Geofabrik Guernsey and Jersey extract; and
*   (2) building outlines and points of interest vectorized from Google Map tiles. It also downloads an Esri World
*   Imagery satellite image of the area (no API key needed), displays it as a background layer, and saves a georeferenced
*   PNG with world and projection files. The other downloaded data is saved locally and used to populate the simulation
*   environment. If a local OSM file is present at osm_file_path, the model uses it instead of downloading the extract.
* Tags: data_loading, OSM, openstreetmap, google_map, esri, satellite, shapefile, download, web, import, spatial
*/
model download_spatial_data

global {

/* ------------------------------------------------------------------ 
	 * 
	 *             MANDATORY PARAMETERS
	 * 
	 * ------------------------------------------------------------------
	 */

	//define the bounds of the studied area
	file data_file <-shape_file("../includes/boundary.shp");
	
	//path where to export the created shapefiles
	string exporting_path <- "results/";
	
	//if true, GAMA is going to use OSM data to create the building file
	bool use_OSM_data <- true;
	
	//if true, GAMA is going to use google map image to create the building file
	bool use_google_map_data <- true;
	
	//if true, GAMA is going to download an Esri World Imagery satellite image of the area and display it as background
	bool use_esri_imagery <- true;

	
	/* ------------------------------------------------------------------ 
	 * 
	 *             OPTIONAL PARAMETERS
	 * 
	 * ------------------------------------------------------------------
	 */
	// --------------- OSM data parameters ------------------------------
	//path to a local OSM file; when absent, the Geofabrik extract below is downloaded
	string osm_file_path <- "../includes/map.osm";

	//Free, regional OSM PBF extract for Jersey and Guernsey
	string osm_geofabrik_url <- "https://download.geofabrik.de/europe/guernsey-jersey/guernsey-jersey-latest.osm.pbf";
	
	//type of feature considered
	map<string, list> osm_data_to_generate <- ["building"::[], "shop"::[], "historic"::[], "amenity"::[], "sport"::[], "military"::[], "leisure"::[], "office"::[],  "highway"::[], "water"::[], "natural"::[], "landuse"::[]];
	
	// Threshold for filtering OSM attributes: keep only attributes present in at least ratio_attribute of entities
	float ratio_attribute <- 0.01;
	
	// --------------- Esri imagery parameters ------------------------------
	//width (in pixels) of the downloaded satellite image (height follows the area aspect ratio; max 4096)
	int esri_image_width <- 1024 min: 256 max: 4096;

	// --------------- google image parameters ------------------------------
	//path to an existing google map image - if not speciefied, GAMA can try to download the correct image - WARNING: can be blocked by google
	string googlemap_path <-  "../includes/googlemap.png";
	
	//possibles colors for buildings
	list<rgb> color_bds <- [rgb(241,243,244), rgb(255,250,241)];
	
	//type of markers considered with their associated color
	map<string,list<rgb>> google_map_type <- ["restaurant"::[rgb(255,159,104)], "shop"::[rgb(73,149,244),rgb(238,103,92)], "culture"::[rgb(18,181,203)], "nature"::[rgb(52,168,83)]];
	
	//number of pixels per tile
	int TILE_SIZE <- 256;
	
	//when downloading google images, the level of zoom
	int zoom <- 18 min: 17 max: 20;

	//min area to consider a building (in m^2)
	float min_area_buildings <- 20.0 min: 0.0;
		
	//simplification distance for building (using Douglas Peucker algorithm)
	float simplication_dist <- 1.0 min: 0.0;
	
	//tolerance (distance in meters) for the union of "building" pixels 
	float tolerance_dist <- 0.2 min: 0.0;
	
	//tolerance for the color of building (for a pixel to be considered as a building pixel)
	int tolerance_color_bd <- 1 min: 0 max: 10;
	
	//tolerance for the color of markers (for a pixel to be considered as a marker pixel)
	int tolerance_color_type <- 7 min: 0 max: 20;
	
	//coefficient (area of the building/area of the convex hull of the building) to keep the convex hull of the building rather than its shape (if convex_hull_coeff = 0.0, the convex hull is never used)
	float convex_hull_coeff <- 0.05 min: 0.0 max: 1.0;
	
	//coeffient used to apply a buffer to the building (distance = buffer_coeff * width of a pixel).
	float buffer_coeff <- 0.5 min: 0.0;
	
	//parallel computation
	bool parallel <- true;
	
	/* ------------------------------------------------------------------ 
	 * 
	 *              DYNAMIC VARIABLES
	 * 
	 * ------------------------------------------------------------------
	 */

	//geometry of the bounds
	geometry bounds_tile;
	
	//index used to read google map tiles
	int ind <- 0;
	
	//list of google map tile with their associated metadata
	map<string, map<string,int>> data_google; 
	
	//
	list<geometry> building_google; 

	//satellite image of the area downloaded from Esri World Imagery
	image_file esri_image;
	
	//when using a google map image, the nomber of pixel of this image
	int nb_pixels_x <- (use_google_map_data and file_exists(googlemap_path)) ? matrix(image_file(googlemap_path)).columns :1;
	int nb_pixels_y <- (use_google_map_data and file_exists(googlemap_path)) ? matrix(image_file(googlemap_path)).rows :1;
	
	//geometry of the world
	geometry shape <- envelope(data_file);
	
	
	init {
		write "Start the pre-processing process";
		create Boundary from: data_file;
		
		if use_esri_imagery {
			do download_esri_image();
		}

		if use_OSM_data {
			osm_file osmfile;
			if (file_exists(osm_file_path)) {
				osmfile  <- osm_file(osm_file_path, osm_data_to_generate);
			} else {
				write "Downloading the Geofabrik Guernsey and Jersey OSM extract: " + osm_geofabrik_url;
				try {
					osmfile <- osm_file<geometry> (osm_geofabrik_url, osm_data_to_generate);
				} catch {
					osmfile <- nil;
					warn "Geofabrik OSM download failed; continuing without OSM layers. Esri imagery is independent of the OSM download. "
						+ "Check your network, provide a local file at '" + osm_file_path
						+ "', or set use_OSM_data to false. Details: " + #current_error;
				}
			}

			if (osmfile != nil) {
				write "OSM data retrieved";
				//keep only the features entirely contained in the bounding box of the area (which is also the extent of the Esri image)
				geometry area_bounds <- shape;
				create OSM_agent from: osmfile where (each != nil and area_bounds covers each);
				write "" + length(OSM_agent) + " OSM features kept inside the area bounding box";
				loop type over: osm_data_to_generate.keys {
					rgb col <- rnd_color(255);
					list<OSM_agent> ags <- OSM_agent where (each.shape.attributes[type] != nil);
					ask ags {color <- col;}
					list<OSM_agent> pts <- ags where (each.shape.perimeter = 0);
					do save_data(pts,type,"point");

					list<OSM_agent> lines <- ags where ((each.shape.perimeter > 0) and (each.shape.area = 0));
					do save_data(lines,type,"line");

					list<OSM_agent> polys <- ags where (each.shape.area > 0);
					do save_data(polys,type,"polygon");
				}
			}
		}	 	
	 	
	 	//load google map image (if necessary)
	 	if (use_google_map_data) {
	 		//if the image already exists, just load this image and vectorize it
			if (file_exists(googlemap_path)) {
				do load_google_image();
			} else {
				//otherwise propose to download the image from google (WARNING: direct access to google map image without using the google api (and key) is recommended).
				map input_values <- user_input_dialog("Do you want to download google maps to fill in the data? (warning: risk of being blocked by google!)",[enter("Download data",false), enter("Delay (in s) between two requests",5.0)]);
				experiment.minimum_cycle_duration <- max(0.5, float(input_values["Delay (in s) between two requests"]));
	
				//if the user choose to download the data anyway, build and store the url to the needed tiles.
				if bool(input_values["Download data"]) {
					point bottom_right <- CRS_transform({shape.width, shape.height}, "EPSG:4326").location;
					point top_left <- bottom_right - (bottom_right - CRS_transform(location, "EPSG:4326").location) * 2;
					list<int> indtl <- index_tile(top_left);
					list<int> indbr <- index_tile(bottom_right);
					
					int resolution_x <- abs(indbr[2] - indtl[2])  ;
					int resolution_y <- abs(indbr[3] - indtl[3]);	
					int id_x <- 0;
					int id_y <- 0;
					int offset_x <- min(indbr[0],indtl[0]);
					int offset_y <- min(indbr[1],indtl[1]);
					loop ind_tile_x from: 0 to: abs(indbr[0] - indtl[0])  {
						loop ind_tile_y from: 0 to:abs(indtl[1] - indbr[1]) {
							string img <- "http://mt2.google.com/vt/lyrs=m&x=" +(ind_tile_x + offset_x)+"&y="+ (ind_tile_y  + offset_y)+"&z="+zoom;
							data_google[img] <- ["ind_tile_x":: (ind_tile_x + offset_x) ,  "ind_tile_y"::(ind_tile_y + offset_y)];
						}
					}
				}
			}
		}
	}
	
	
	
	bool acceptable_color(rgb current_col, rgb ref_col) {
		return ((abs(current_col.red - ref_col.red)+abs(current_col.green - ref_col.green) + abs(current_col.blue - ref_col.blue)) < tolerance_color_bd);
	}
	
	list<geometry> keep_cell(list<geometry> rectangles, list<rgb> colors, list<rgb> color_ref) {
		list<geometry> cells_to_keep;
		loop i from: 0 to: length(rectangles) - 1 {
			geometry r <- rectangles[i];
			rgb col_r <- colors[i];
			loop col over: color_ref {
				if acceptable_color(col_r,col) { 
					cells_to_keep << r;
					break;
				}
			}
		}
		return cells_to_keep;
	}
	
	list<geometry> generate_geoms(list<geometry> cells) {
		//if this list is not empty, recompute the geometry of each element
		geometry geom <- union(cells collect (each + tolerance_dist));
			
		list<geometry> output_el <- geom.geometries collect clean(each);
			
		//keep only elements inside the boundary
		output_el <- output_el where (not empty(Boundary overlapping each));
						
		//apply a buffer to the element to take into account the imperfection of the vectorization
		if (buffer_coeff > 0) {
			float buffer_dist <- first(cells).width * buffer_coeff;
			output_el <- output_el collect (each + buffer_dist);
		}
		return output_el;
	}
	
	list<geometry> define_building_from_image(list<geometry> rectangles, list<rgb> colors) {
		list<geometry> building ;
		
		//select the building pixel
		list<geometry> cells_building <- keep_cell(rectangles, colors, color_bds);
		
		if (not empty(cells_building)) {
			
			building <- generate_geoms(cells_building);
			
			//simplify the geometry of the building to remove some vectorization acrtifact
			if simplication_dist > 0 {
				building <- building collect (each simplification simplication_dist);
			}
			
			//use the convex hull for building that are nearly convex
			if (convex_hull_coeff > 0.0) {
				list<geometry> gs2;
				loop g over: building {
					geometry ch <- convex_hull(g);
					if (g.area/ch.area > (1 - convex_hull_coeff)) {
						gs2 << ch;
					} else {
						gs2 << g;
					}
				}
				building <- gs2;
			}
			//remove building that are too small
			building <- building where (each.area >= min_area_buildings);
		}		
		
		
		//for each type of marker, create the marker agents from the google image and use to it to give a type to the closest building (of the bottom of the marker)
		loop type over: google_map_type.keys {
			list<rgb> col <- google_map_type[type];
			
			//select the pixel of the given color 
			list<geometry> cells_type <- keep_cell(rectangles, colors, col);
			
							
			if not empty(cells_type) {
				//and build geometries from them
				list<geometry> geom_markers <- generate_geoms(cells_type);
							
				//create the marker agents
				create marker(type:type) from: geom_markers ;
				float min_area <- marker mean_of each.shape.area;
								
				ask marker {	
					//keep only the marker that are not too small (to take into account only "complete" markers)
					if (shape.area < (min_area * 0.5)) {do die();}
					else {
						color <- (type in google_map_type.keys) ? first(google_map_type[type]) : rnd_color(255);
					}
				}
			}
		}
		return building;
	}
	

	
	//reflex used to download a google map tile and to vectorize it
	reflex vectorization {
		if (ind < length(data_google)) {
			bool continue <- true;
			//continue until downloading an image located in the boundary
			loop while: continue and (ind < length(data_google)) { 
				//verify that the tile is really inside the boundary
				list<rgb> colors;
				map<string, int> infos <- data_google[data_google.keys[ind]];
				int tx <- infos["ind_tile_x"];
				int ty <- infos["ind_tile_y"];
				point sw <- toMeter(tx*TILE_SIZE, ty*TILE_SIZE);
				point ne <- toMeter((tx+1)*TILE_SIZE, (ty+1)*TILE_SIZE);
				sw <- to_GAMA_CRS(sw, "EPSG:3857").location;
				ne <- to_GAMA_CRS(ne, "EPSG:3857").location;
				
				//build the bounds of the tile
				bounds_tile <- polygon({sw.x,sw.y}, {sw.x,ne.y}, {ne.x,ne.y}, {ne.x,sw.y});
				
				//if the tile really overlaps the boundary
				if not empty(Boundary overlapping bounds_tile) {
					continue <- false;
					// download the google map tile
					string path_ <-  data_google.keys[ind];
					image_file img<- image_file(path_,"png");
					//transform each pixel into a rectangle geometry
					list<geometry> rectangles <- bounds_tile to_rectangles(TILE_SIZE,TILE_SIZE);
					loop i from: 0 to: length(rectangles) - 1 {
						colors << rgb(img.contents at {int(i/TILE_SIZE),i mod TILE_SIZE});
					}
					building_google <- building_google + define_building_from_image(rectangles, colors);
				}
				ind <- ind + 1; 
			}
		} else {
			//at the end, save the building
			if (not empty(building_google)) {
				save building_google crs:"EPSG:3857" format: "shp" to:exporting_path +"google_map_building.shp";
			}
			if (not empty(marker)) {
				save marker format: "shp"   crs:"EPSG:3857" to: exporting_path + "google_map_markers.shp" attributes:["type"];
			}
			experiment.pause();
		}
		
		 
	}
	
	//a function used to compute the coordinate when retrieving google map images
	point toMeter(int px, int py) {
		float res <- (2 * #pi * 6378137 / TILE_SIZE) / (2^zoom);
		float originShift <- 2 * #pi * 6378137 / 2.0;
		return { px * res - originShift,  - py * res + originShift};
	} 
	
	//a function to compute the google map tile from coordinate
	list<int> index_tile(point coord) {
		point worldCoordinate <- project_to_wp({coord.x,coord.y});
		float scale <- 2^zoom;
		
		int pix <- int(worldCoordinate.x * scale);
		int piy <- int(worldCoordinate.y * scale);
		int ind_x <- int(worldCoordinate.x * scale / TILE_SIZE);
		int ind_y <- int(worldCoordinate.y * scale / TILE_SIZE);
		return [ind_x,ind_y,pix,piy];
	}
	
	
	//a function to compute the google map coordinate from WGS84 coordinate
	point project_to_wp(point latLng) {
		float siny <- sin_rad(latLng.y * #pi / 180);
		siny <- min(max(siny, -0.9999), 0.9999);
        return {TILE_SIZE * (0.5 + latLng.x / 360),TILE_SIZE * (0.5 - ln((1 + siny) / (1 - siny)) / (4 * #pi))};
    }
	
	
	list<string> attribute_filtering(list<OSM_agent> ags) {
		list<string> to_keep;
	 	list<string> atts <-  remove_duplicates(ags accumulate each.shape.attributes.keys);
	 	loop a over: atts {
	 		float stat <- (ags count (each.shape.attributes[a] != nil)) / length(ags) ;
	 		if(stat > ratio_attribute){
	 			to_keep << a;
	 		} 
	 	}
	 	return to_keep;
	}
	action save_data(list<OSM_agent> ags, string type, string geom_type) {
		if (not empty(ags)) {
	 		save (ags collect each.shape) format: "shp" to: exporting_path + type + "_" + geom_type+".shp" attributes: attribute_filtering(ags);
	 	}
	}
	

	//action for downloading a satellite image covering the world envelope from Esri World Imagery (no API key needed).
	//The world uses EPSG:3857 (see the experiment), so the image is requested directly in this CRS to match the envelope.
	action download_esri_image() {
		float image_scale <- min(1.0, 4096.0 / max(esri_image_width, esri_image_width * shape.height / shape.width));
		int width <- max(1, int(esri_image_width * image_scale));
		int height <- max(1, int(width * shape.height / shape.width));
		point projected_top_left <- CRS_transform({0, 0}, "EPSG:3857").location;
		point projected_bottom_right <- CRS_transform({shape.width, shape.height}, "EPSG:3857").location;
		float min_x <- projected_top_left.x;
		float max_y <- projected_top_left.y;
		float max_x <- projected_bottom_right.x;
		float min_y <- projected_bottom_right.y;
		string adress <- "https://server.arcgisonline.com/ArcGIS/rest/services/World_Imagery/MapServer/export?bbox="
			+ min_x + "," + min_y + "," + max_x + "," + max_y
			+ "&bboxSR=3857&imageSR=3857&size=" + width + "," + height + "&format=png&f=image";
		write "Esri imagery: " + adress;
		try {
			esri_image <- image_file(adress, "png");
			file image_folder <- new_folder(exporting_path);
			if not folder_exists(image_folder.path) {
				error "Could not create the output folder '" + exporting_path + "'.";
			}
			string image_path <- exporting_path + "esri_imagery.png";
			if not copy_file(esri_image.path, image_path, true) {
				error "Could not save the Esri image to '" + image_path + "'.";
			}
			float pixel_width <- (max_x - min_x) / width;
			float pixel_height <- (max_y - min_y) / height;
			string world_file <- string(pixel_width) + "\n0.0\n0.0\n-" + pixel_height + "\n"
				+ (min_x + pixel_width / 2) + "\n" + (max_y - pixel_height / 2);
			save world_file to: exporting_path + "esri_imagery.pgw" format: "text";
			string projection_file <- "PROJCS[\"WGS_1984_Web_Mercator_Auxiliary_Sphere\",GEOGCS[\"GCS_WGS_1984\",DATUM[\"D_WGS_1984\",SPHEROID[\"WGS_1984\",6378137.0,298.257223563]],PRIMEM[\"Greenwich\",0.0],UNIT[\"Degree\",0.0174532925199433]],PROJECTION[\"Mercator_Auxiliary_Sphere\"],PARAMETER[\"False_Easting\",0.0],PARAMETER[\"False_Northing\",0.0],PARAMETER[\"Central_Meridian\",0.0],PARAMETER[\"Standard_Parallel_1\",0.0],PARAMETER[\"Auxiliary_Sphere_Type\",0.0],UNIT[\"Meter\",1.0]]";
			save projection_file to: exporting_path + "esri_imagery.prj" format: "text";
			write "Esri satellite image retrieved (Esri, Maxar, Earthstar Geographics)";
		} catch {
			write "Esri satellite image not available: " + #current_error;
			esri_image <- nil;
		}
	}

   //action for vectorizing an existing google image
	action load_google_image() {
		image_file im <- image_file(googlemap_path);
		ask cell_google {		
			color <-rgb( (im) at {grid_x ,grid_y }) ;
		}
			
		building_google <- building_google + define_building_from_image(list(cell_google) collect each.shape, list(cell_google) collect each.color);
					
		if (not empty(building_google)) {
			save building_google crs:"EPSG:3857" format: "shp" to:exporting_path +"google_map_building.shp";
		}
		if (not empty(marker)) {
			save marker format: "shp"   crs:"EPSG:3857" to: exporting_path + "google_map_markers.shp" attributes:["type"];
		}
			
		write "google image vectorized";
	}
		
}


species marker {
	string type;
	point loc_define;
	aspect default{
		draw shape color: google_map_type[type] depth: 1.0;
	}
}

grid cell_google width: nb_pixels_x height: nb_pixels_y use_individual_shapes: false use_regular_agents: false neighbors:8;

species OSM_agent {
	rgb color;
	aspect default {
		if (shape.area > 0) {
			draw shape color: color border: #black depth: 1.0;
		} else if shape.perimeter > 0 {
			draw shape color: color depth: 1.0;
		} else {
			draw circle(5) color: color depth: 1.0;
		}
		
	}	
}

species Boundary {
	aspect default {
		draw shape color: #gray border: #black;
	}
}

experiment downloadGISdata mode: gui autorun: true{
	action _init_ (){
		bool pref_gis <- gama.pref_gis_auto_crs ;
		int crs <- gama.pref_gis_default_crs;
	
		gama.pref_gis_auto_crs <- false;
		gama.pref_gis_default_crs <- 3857;
		create simulation;
		gama.pref_gis_auto_crs <- pref_gis;
		gama.pref_gis_default_crs <- crs;
	}
	output {
		layout parameters: false;
		display map renderer: 3d axes: false{
			graphics "Esri imagery (Esri, Maxar, Earthstar Geographics)" {
				if (esri_image != nil) {
					draw esri_image size: {world.shape.width, world.shape.height} ;
				}
			}
			species OSM_agent transparency: 50%;
			graphics "google map building" {
				loop bd over: building_google {
					draw bd color: #gray border: #black ;
				}
			}
			species marker;
		}
	}
}
