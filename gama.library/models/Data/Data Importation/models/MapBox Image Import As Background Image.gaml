/***
* Name: MapBox Image Import As Background Image
* Author: Duc Minh Tran
* Description: Shows how to load a static map image from the Mapbox Static Images API and use it as a
*   background layer in a GAMA display. Mapbox provides high-quality satellite, street, and terrain tile images
*   through a REST API. A valid Mapbox access token is required: the model asks for it when it starts (see 'Esri
*   Image Import As Background Image' for the same example without any key). The model provides a user command to
*   change the map center coordinates and reload the image dynamically. This pattern can be used to provide a realistic
*   geographic context for simulations that cover a specific real-world area.
* Tags: image, background, mapbox, map, web, api, display, load_file
***/
model main

global {
	//Mapbox access token, asked for when the model starts if left empty
	string appkey <- "";
	image_file static_map_request;
	string map_center;
	point map_size;

	action load_map() {
		float s <- world.shape.height / world.shape.width;
		map_size <- {500, 500 * s};
		string request <- "https://api.mapbox.com/styles/v1/mapbox/satellite-v9/static/" + "[" + map_center + "]/" + int(map_size.x) + "x" + int(map_size.y) + "@2x?" + "access_token=" + appkey;
		write "Request : " + replace(request, appkey, "<your token>");
		static_map_request <- image_file(request, "JPEG");
	}

	shape_file buildings_shape_file <- shape_file("../includes/buildings.shp");
	geometry shape <- envelope(buildings_shape_file);

	init {
		geometry loc <- (world.shape CRS_transform ("EPSG:4326"));
		map_center <- "" + loc.points[0].x + "," + loc.points[0].y + "," + loc.points[2].x + "," + loc.points[2].y;
		write loc;
		write map_center;
		
		if (appkey = "") {
			map answers <- user_input_dialog("This model requires a Mapbox access token (see https://account.mapbox.com). Without a token, use the 'Esri Image Import As Background Image' model instead.", [enter("Mapbox access token", "")]);
			appkey <- string(answers["Mapbox access token"]);
		}
		if (appkey = "") {
			error "No Mapbox access token provided: enter one when asked, or set the 'appkey' variable in the model. The 'Esri Image Import As Background Image' model shows the same example without a key.";
		}
		do load_map();
		
		create building from: buildings_shape_file;
	}

}

species building {
}

experiment exp {
	output {
		layout parameters: false;
		display main renderer: 3d {
			picture static_map_request;
			species building;
		}

	}

}