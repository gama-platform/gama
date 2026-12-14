/**
* Name: MapQuest Image Import
* Author: Alexis Drogoul
* Description: Demonstrates how to load a static map image from the MapQuest Static Map API and use it as a
*   background in a GAMA display. MapQuest (https://developer.mapquest.com/documentation/samples/static-map/v5/map/)
*   provides configurable map tiles via a REST endpoint. A valid MapQuest API key is required: the model asks for
*   it when it starts (see 'Esri Map Styles Import' for a similar example without any key). The model shows how
*   to construct the API URL from a geographic center point and a zoom level, fetch the image, and refresh it when
*   the user modifies parameters — illustrating the 'on_change' reactive pattern for dynamic map backgrounds.
* Tags: data_loading, image, background, mapquest, map, web, api, display, on_change
*/
model MapQuestImageImport

 
global {
	// MapQuest key, asked for when the model starts if left empty. Keys can be obtained from the official MapQuest
	// website: https://developer.mapquest.com/documentation/
	string appkey <- "";
	image_file static_map_request;
	string map_center <- "48.8566140,2.3522219"; 
	int map_zoom <- 8 max: 20 min: 0;
	point map_size <-{600,600};

	action load_map() { 
		string zoom_request <- "zoom=" + map_zoom;
		string center_request <- "locations=" + map_center;
		string size_request <- "size=" + int(map_size.x) + "," + int(map_size.y) + "@2x";
		string request <- "https://www.mapquestapi.com/staticmap/v5/map?key="+appkey+"&"+size_request+"&imagetype=jpg&"+zoom_request+"&"+center_request+"&type=hyb";
		write "Request : " + replace(request, appkey, "<your key>");
		static_map_request <- image_file(request);
	}
 
	init
	{
		if (appkey = "") {
			map answers <- user_input_dialog("This model requires a MapQuest key (see https://developer.mapquest.com). Without a key, use the 'Esri Map Styles Import' model instead.", [enter("MapQuest key", "")]);
			appkey <- string(answers["MapQuest key"]);
		}
		if (appkey = "") {
			error "No MapQuest key provided: enter one when asked, or set the 'appkey' variable in the model. The 'Esri Map Styles Import' model shows a similar map without a key.";
		} else {
			map<string, string> answers <- user_input_dialog("Center of the map can be a pair lat,lon (e.g; '48.8566140,2.3522219')", [enter("Center",map_center),enter("Zoom x",map_zoom),enter("Size", map_size)]);
		    map_center <- answers["Center"]; 
			map_zoom <- int(answers["Zoom x"]);
			map_size <- point(answers["Size"]);
			
			do load_map();			
		}
	}

}

experiment Display
{
	parameter "Zoom" var: map_zoom  {
		do load_map();
		experiment.update_outputs(true);
	}

	output
	{
		
		display "MapQuest" renderer: 3d axes:false
		{
			graphics toto {
				draw static_map_request;
			}
		}

	}

}

