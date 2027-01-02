/**
* Name: Terrain Isolines
* Author: Alexis Drogoul
* Description: Demonstrates GPU elevation contour isolines (`mesh ... isolines: ...;`) on a 3D volcanic terrain
*   field in both triangulated and stepped modes, paired with real-time shadows, SSAO, and atmospheric fog.
*   Use the overlay controls to switch between automatic isolines (~10 intervals) and a custom elevation step,
*   toggle triangulated vs. stepped rendering, or adjust terrain exaggeration.
* Tags: 3d, effects, mesh, field, isolines, contour, terrain, dem, shadows, fog, visualization, overlay
*/
model TerrainIsolines

global {
	grid_file volcano_dem <- grid_file("../../includes/vulcano_50.asc");
	field terrain <- field(volcano_dem);
	geometry shape <- envelope(volcano_dem);
	float auto_step <- max(1.0, (max(terrain) - min(terrain)) / 10.0);

	bool use_isolines <- true;
	bool auto_interval <- true;
	float iso_step <- 50.0;
	bool use_triangulation <- true;
	bool use_shadows <- true;
	bool use_fog <- true;
	float fog_density <- 0.45;
	list<rgb> terrain_palette <- palette([#darkgreen, #forestgreen, #yellowgreen, #khaki, #peru, #sienna, #snow]);
}

experiment "Terrain Isolines" mode: gui autorun: true {
	float minimum_cycle_duration <- 0.04;

	output synchronized: false {
		layout #split parameters: false consoles: false;

		display "Volcano Contour Isolines" renderer: 3d background: rgb(224, 234, 244) axes: false {
			camera #default location: #from_up_front;
			light #ambient intensity: rgb(185, 205, 228) ground: rgb(125, 110, 92);
			light #default kind: #direction intensity: rgb(255, 248, 230) direction: {0.6, 0.4, -0.8} shadow: true;

			effects dynamic: true
				shadows: use_shadows
				ao: 0.55
				fog: (rgb(224, 234, 244)::(use_fog ? fog_density : 0.0))
				tonemap: true;

			// Use `isolines: true` for automatic ~10 intervals, or a positive float for a custom elevation step.
			mesh terrain color: terrain_palette triangulation: use_triangulation smooth: true
				isolines: (use_isolines ? (auto_interval ? auto_step : iso_step) : 0.0);

			overlay position: {16, 16} size: {260, 275}
				background: rgb(248, 250, 253, 222) border: rgb(180, 192, 208, 230) rounded: true {
				draw "Terrain Contour Isolines" at: {14, 12} anchor: #top_left
					font: font("Helvetica", 14, #bold) color: rgb(25, 35, 50);
				ui_switch "Show Isolines" var: use_isolines at: {14, 42} size: {232, 24} accent: #teal;
				ui_switch "Automatic (~10 intervals)" var: auto_interval active: use_isolines
					at: {14, 70} size: {232, 24} accent: #teal;
				ui_slider "Custom interval (m)" var: iso_step min: 15.0 max: 150.0 step: 5.0 continuous: true
					active: (use_isolines and !auto_interval) at: {14, 98} size: {232, 38} accent: #teal;
				ui_switch "Triangulated Mesh" var: use_triangulation at: {14, 144} size: {232, 24} accent: #seagreen;
				ui_switch "Shadows" var: use_shadows at: {14, 172} size: {232, 24} accent: #goldenrod;
				ui_switch "Atmospheric Fog" var: use_fog at: {14, 200} size: {232, 24} accent: #steelblue;
				ui_slider "Fog density" var: fog_density min: 0.0 max: 1.5 step: 0.05 continuous: true
					active: use_fog at: {14, 228} size: {232, 38} accent: #steelblue;
			}
		}
	}
}
