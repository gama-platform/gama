/***
* Name: Esri Image Import As Background Image
* Author: Duc Minh Tran
* Description: Shows how to load a static satellite image covering the extent of a shapefile and use it as a
*   background layer in a GAMA display. The image comes from Esri's public World Imagery map service: no API key is
*   needed (see 'MapBox Image Import As Background Image' for the same example using Mapbox, which requires an
*   access token). The request is built from the bounding box of the buildings, expressed in Web Mercator
*   (EPSG:3857), so that the image is aligned with the vector data. This pattern can be used to provide a realistic
*   geographic context for simulations that cover a specific real-world area. World Imagery is credited to Esri,
*   Maxar, Earthstar Geographics.
* Tags: image, background, esri, map, web, api, display, load_file
***/
model EsriImageImportAsBackgroundImage

global {
	//width (in pixels) of the requested image; its height follows the aspect ratio of the area (max 4096)
	int image_width <- 1024 min: 256 max: 4096;
	image_file static_map_request;

	action load_map() {
		// Bounding box of the world in Web Mercator, the projection used by the image service
		geometry bounds <- world.shape CRS_transform ("EPSG:3857");
		list<float> xs <- bounds.points collect each.x;
		list<float> ys <- bounds.points collect each.y;
		float min_x <- min(xs);
		float max_x <- max(xs);
		float min_y <- min(ys);
		float max_y <- max(ys);
		int width <- image_width;
		int height <- int(width * (max_y - min_y) / (max_x - min_x));
		if (height > 4096) {
			width <- int(width * 4096 / height);
			height <- 4096;
		}
		string request <- "https://server.arcgisonline.com/ArcGIS/rest/services/World_Imagery/MapServer/export?bbox="
			+ min_x + "," + min_y + "," + max_x + "," + max_y + "&bboxSR=3857&imageSR=3857&size=" + width + ","
			+ height + "&format=png&f=image";
		write "Request : " + request;
		static_map_request <- image_file(request, "png");
	}

	shape_file buildings_shape_file <- shape_file("../includes/buildings.shp");
	geometry shape <- envelope(buildings_shape_file);

	init {
		do load_map();
		create building from: buildings_shape_file;
	}

}

species building {
	aspect default {
		draw shape color: #lightgray border: #black depth: 1.0;
	}
}

experiment exp {
	output {
		layout parameters: false;
		display "Esri World Imagery (Esri, Maxar, Earthstar Geographics)" renderer: 3d {
			picture static_map_request;
			species building;
		}

	}

}
