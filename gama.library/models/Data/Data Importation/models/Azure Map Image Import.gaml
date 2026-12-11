/**
* Name: Azure Map Image Import
* Author: Alexis Drogoul
* Description: Demonstrates how to load a static map image from the Azure Maps Render API (the successor of the
*   Bing Maps REST services, see https://learn.microsoft.com/en-us/rest/api/maps/render/get-map-static-image) and
*   use it as a background layer in a GAMA display. Azure Maps returns satellite or road-map images centered on a
*   given location. This model also shows how to dynamically reload the image when the user changes the destination
*   or the map style. An Azure Maps subscription key is required: the model asks for it when it starts. Keys are
*   created in an Azure Maps account (https://portal.azure.com), which requires an Azure subscription; a limited
*   monthly free quota is included. See 'Esri Image Import' for a similar example that does not need any key.
* Tags: data_loading, image, background, azure, microsoft, map, web, api, on_change, display
*/
@no_warning
model AzureMapImageImport

global
{
	user_command "Change destination" action: load_map;

	//Azure Maps subscription key, asked for when the model starts if left empty
	string appkey <- "";

	image_file static_map_request;
	//the size of the world is the size (in pixels) of the requested image (between 80 and 1500)
	geometry shape <- square(500);

	string zoom_title <- "Zoom (between 1 and 20)";
	string lat_lon_title <- "Latitude and longitude";

	int current_zoom <- 15;
	string current_lat_lon <- "48.8566140,2.3522219";
	string map_style <- "Satellite" among: ["Satellite", "Road", "Dark grey"];
	map<string, string> tilesets <- ["Satellite"::"microsoft.imagery", "Road"::"microsoft.base.road",
		"Dark grey"::"microsoft.base.darkgrey"];

	action ask_key()
	{
		if (appkey = "") {
			map answers <- user_input_dialog("This model requires an Azure Maps subscription key (see https://portal.azure.com). Without a key, use the 'Esri Image Import' model instead.", [enter("Azure Maps key", "")]);
			appkey <- string(answers["Azure Maps key"]);
		}
		if (appkey = "") {
			error "No Azure Maps key provided: enter one when asked, or set the 'appkey' variable in the model. The 'Esri Image Import' model shows a similar map without a key.";
		}
	}

	action ask_destination()
	{
		map answers <- user_input_dialog("Address must be a pair lat,lon (e.g. '48.8566140,2.3522219')",
			[enter(lat_lon_title, current_lat_lon), enter(zoom_title, current_zoom)]);
		current_zoom <- max(min(20, int(answers[zoom_title])), 1);
		current_lat_lon <- string(answers[lat_lon_title]);
	}

	action load_image()
	{
		list<string> lat_lon <- current_lat_lon split_with ",";
		if (length(lat_lon) != 2) {
			error "'" + current_lat_lon + "' is not a valid 'latitude,longitude' pair.";
		}
		float latitude <- float(lat_lon[0]);
		float longitude <- float(lat_lon[1]);
		if (latitude < -85.0 or latitude > 85.0 or longitude < -180.0 or longitude > 180.0) {
			error "Latitude must be between -85 and 85 and longitude between -180 and 180.";
		}
		// Azure Maps expects the center as 'longitude,latitude'
		string rest_link <- "https://atlas.microsoft.com/map/static?api-version=2024-04-01&tilesetId=" + tilesets[map_style]
			+ "&zoom=" + current_zoom + "&center=" + longitude + "," + latitude + "&width=" + int(world.shape.width)
			+ "&height=" + int(world.shape.height) + "&subscription-key=";
		write rest_link + "<your key>";
		static_map_request <- image_file(rest_link + appkey, "png");
		ask experiment {do update_outputs(true);}
	}

	action load_map()
	{
		do ask_key();
		do ask_destination();
		do load_image();
	}

	init
	{
		do load_map();
	}
}

experiment Display
{
	user_command "Change destination" category: "Azure Maps" {ask world {do load_map();}}

	parameter "Style" var: map_style {
		ask world {do load_image();}
	}

	output
	{
		display "Azure Maps (Microsoft and its data providers)" renderer: 2d axes: false
		{
			picture static_map_request refresh: true;
		}
	}
}
