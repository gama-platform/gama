/**
* Name: Esri Map Styles Import
* Author: Alexis Drogoul
* Description: Demonstrates how to load a static map image from Esri's public ArcGIS Online map services and use it
*   as a background in a GAMA display. No API key is required (see 'MapQuest Image Import' for a similar example
*   using MapQuest, which requires a key). The model builds the request from a geographic center point, a zoom
*   level and an image size, and lets the user choose between satellite, street, topographic and hybrid (satellite
*   with labels) maps. The image is refreshed when the user modifies the zoom or the style, illustrating the
*   'on_change' reactive pattern for dynamic map backgrounds. Map data is credited to Esri and its data providers.
* Tags: data_loading, image, background, esri, map, web, api, display, on_change
*/
model EsriMapStylesImport


global {
	string map_center <- "48.8566140,2.3522219";
	int map_zoom <- 13 max: 19 min: 1;
	point map_size <- {600, 600};
	string map_style <- "Hybrid" among: ["Satellite", "Streets", "Topographic", "Hybrid"];

	string esri_services <- "https://server.arcgisonline.com/ArcGIS/rest/services/";
	map<string, string> style_services <- ["Satellite"::"World_Imagery", "Streets"::"World_Street_Map",
		"Topographic"::"World_Topo_Map", "Hybrid"::"World_Imagery"];
	string labels_service <- "Reference/World_Boundaries_and_Places";

	image_file static_map_request;
	image_file labels_request;
	// size of the image in the (square) world, preserving its aspect ratio
	point draw_size <- {100.0, 100.0};

	string esri_url(string service, string bbox) {
		return esri_services + service + "/MapServer/export?bbox=" + bbox + "&bboxSR=3857&imageSR=3857&size="
			+ int(map_size.x) + "," + int(map_size.y) + "&format=png32&transparent=true&f=image";
	}

	action load_map() {
		list<string> lat_lon <- map_center split_with ",";
		if (length(lat_lon) != 2) {
			error "'" + map_center + "' is not a valid 'latitude,longitude' pair.";
		}
		float latitude <- float(lat_lon[0]);
		float longitude <- float(lat_lon[1]);
		if (latitude < -85.0 or latitude > 85.0 or longitude < -180.0 or longitude > 180.0) {
			error "Latitude must be between -85 and 85 and longitude between -180 and 180.";
		}
		map_size <- {max(16, min(4096, int(map_size.x))), max(16, min(4096, int(map_size.y)))};

		// Center of the map and size of a pixel (in meters) in Web Mercator (EPSG:3857) at the selected zoom
		float earth_radius <- 6378137.0;
		float center_x <- earth_radius * longitude * #pi / 180;
		float center_y <- earth_radius * ln(tan(45 + latitude / 2));
		float resolution <- 2 * #pi * earth_radius / (256 * 2 ^ map_zoom);
		float half_width <- map_size.x * resolution / 2;
		float half_height <- map_size.y * resolution / 2;
		string bbox <- string(center_x - half_width) + "," + (center_y - half_height) + ","
			+ (center_x + half_width) + "," + (center_y + half_height);

		string request <- esri_url(style_services[map_style], bbox);
		write "Request : " + request;
		static_map_request <- image_file(request, "png");
		labels_request <- map_style = "Hybrid" ? image_file(esri_url(labels_service, bbox), "png") : nil;

		float ratio <- map_size.y / map_size.x;
		draw_size <- ratio <= 1 ? {world.shape.width, world.shape.height * ratio} : {world.shape.width / ratio, world.shape.height};
	}

	init
	{
		map<string, string> answers <- user_input_dialog("Center of the map must be a pair lat,lon (e.g; '48.8566140,2.3522219')", [enter("Center",map_center),enter("Zoom x",map_zoom),enter("Size", map_size)]);
	    map_center <- answers["Center"];
		map_zoom <- max(1, min(19, int(answers["Zoom x"])));
		map_size <- point(answers["Size"]);

		do load_map();
	}

}

experiment Display
{
	parameter "Zoom" var: map_zoom  {
		ask world {do load_map();}
		experiment.update_outputs(true);
	}

	parameter "Style" var: map_style  {
		ask world {do load_map();}
		experiment.update_outputs(true);
	}

	output
	{

		display "Esri map services (Esri and its data providers)" renderer: 2d axes:false
		{
			graphics map {
				if (static_map_request != nil) {
					draw static_map_request size: draw_size;
				}
				if (labels_request != nil) {
					draw labels_request size: draw_size;
				}
			}
		}

	}

}
