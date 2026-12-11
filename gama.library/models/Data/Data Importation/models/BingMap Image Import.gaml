/**
* Name: Bing Map Image Import
* Author: Alexis Drogoul
* Description: Demonstrates how to load a static map image from the Bing Maps REST API and use it as a background
*   layer in a GAMA display. The Bing Maps Static Map API (https://docs.microsoft.com/en-us/bingmaps/rest-services/imagery/get-a-static-map)
*   returns satellite or road-map images for a specified geographic area. This model also shows how to dynamically
*   reload the image when the user changes the destination, illustrating the 'on_change' pattern for reactive
*   parameter updates. A valid Bing Maps API key is required: the model asks for it when it starts. Note that
*   Microsoft is retiring Bing Maps for Enterprise in favor of Azure Maps and no longer issues free keys; see 'Azure
*   Map Image Import' for the same example using Azure Maps, or 'Esri Image Import' for one that needs no key.
* Tags: data_loading, image, background, bing, map, web, api, on_change, display
*/
@no_warning
model BingMapImageImport



global
{

	user_command "Change destination" action: load_map;

	image_file static_map_request;
	geometry shape<-square(500);


	string zoom_title <- "Zoom (between 1 and 20)";
	string lat_lon_title <- "Latitude and longitude";

	//Bing Maps key, asked for when the model starts if left empty
	string appkey <- "";

	int current_zoom <- 15;
	string current_lat_lon <- "48.8566140,2.3522219";

	action ask_key()
	{
		if (appkey = "") {
			map answers <- user_input_dialog("This model requires a Bing Maps key (see https://www.bingmapsportal.com). Without a key, use the 'Esri Image Import' model instead.", [enter("Bing Maps key", "")]);
			appkey <- string(answers["Bing Maps key"]);
		}
		if (appkey = "") {
			error "No Bing Maps key provided: enter one when asked, or set the 'appkey' variable in the model. The 'Esri Image Import' model shows a similar map without a key.";
		}
	}

	action load_map()
	{ 
		do ask_key();
		map	answers <- user_input_dialog("Address can be a pair lat,lon (e.g; '48.8566140,2.3522219')", [enter(lat_lon_title,current_lat_lon),enter(zoom_title,current_zoom)]);
		current_zoom <- max(min(20,int(answers[zoom_title])),1);
		current_lat_lon <- answers[lat_lon_title]; 
		string rest_link<- "https://dev.virtualearth.net/REST/v1/Imagery/Map/AerialWithLabels/"+current_lat_lon+"/"+current_zoom+"?mapSize="+int(world.shape.width)+","+int(world.shape.height)+"&key=";
		write rest_link + "<your key>";
		rest_link <- rest_link + appkey;
		static_map_request <- image_file(rest_link);
		ask experiment {do update_outputs(true);}
	}
 
	init
	{
		do load_map();
	}

}

experiment Display
{
	user_command "Change destination" category: "Bing service" {do load_map();}

	 
	output
	{
		display "Bing Map" renderer: 3d axes:false
		{
			picture static_map_request refresh:true;
		}

	}

}

