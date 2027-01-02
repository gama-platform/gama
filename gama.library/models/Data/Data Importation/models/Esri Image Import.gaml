/**
* Name: Esri Image Import
* Author: Alexis Drogoul
* Description: Demonstrates how to load a static map image from Esri's public ArcGIS Online map services and use it
*   as a background layer in a GAMA display. No API key is required (see 'BingMap Image Import' for a similar
*   example using Bing Maps, which requires a key). Enter a latitude,longitude pair and a zoom level to load the
*   satellite image. World Imagery is credited to Esri, Maxar, Earthstar Geographics.
* Tags: data_loading, image, background, esri, map, web, api, display
*/
@no_warning
model EsriMapImageImport

global
{
	user_command "Change destination" action: load_map;

	image_file static_map_request;
	geometry shape <- square(500);

	string zoom_title <- "Zoom (between 1 and 19)";
	string lat_lon_title <- "Latitude and longitude";

	int current_zoom <- 15;
	string current_lat_lon <- "48.8566140,2.3522219";

	action load_map()
	{
		map answers <- user_input_dialog("Address must be a pair lat,lon (e.g. '48.8566140,2.3522219')",
			[enter(lat_lon_title, current_lat_lon), enter(zoom_title, current_zoom)]);
		current_zoom <- max(min(19, int(answers[zoom_title])), 1);
		current_lat_lon <- string(answers[lat_lon_title]);
		list<string> lat_lon <- current_lat_lon split_with ",";
		if (length(lat_lon) != 2) {
			error "'" + current_lat_lon + "' is not a valid 'latitude,longitude' pair.";
		}

		float latitude <- float(lat_lon[0]);
		float longitude <- float(lat_lon[1]);
		if (latitude < -85.0 or latitude > 85.0 or longitude < -180.0 or longitude > 180.0) {
			error "Latitude must be between -85 and 85 and longitude between -180 and 180.";
		}

		// Approximate the viewport size in degrees at the selected Web Mercator zoom.
		float zoom_scale <- 2 ^ current_zoom;
		float longitude_span <- 360.0 * int(world.shape.width) / (256 * zoom_scale);
		float latitude_span <- longitude_span * cos(latitude);
		string bbox <- string(longitude - longitude_span / 2) + "," + (latitude - latitude_span / 2) + ","
			+ (longitude + longitude_span / 2) + "," + (latitude + latitude_span / 2);
		string rest_link <- "https://server.arcgisonline.com/ArcGIS/rest/services/World_Imagery"
			+ "/MapServer/export?bbox=" + bbox + "&bboxSR=4326&imageSR=3857&size="
			+ int(world.shape.width) + "," + int(world.shape.height) + "&format=png&f=image";
		static_map_request <- image_file(rest_link, "png");
		ask experiment {do update_outputs(true);}
	}

	init
	{
		do load_map;
	}
}

experiment Display
{
	user_command "Change destination" category: "Esri" {do load_map;}

	output
	{
		layout consoles: false;
		display "Esri World Imagery (Esri, Maxar, Earthstar Geographics)" renderer: 2d axes: false
		{
			picture static_map_request refresh: true;
		}
	}
}
