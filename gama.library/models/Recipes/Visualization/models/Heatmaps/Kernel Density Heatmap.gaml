/**
* Name: Kernel Density Heatmap
* Author: Alexis Drogoul
* Description: Demonstrates live density accumulation in a `field` rendered with `mesh` as a smooth 2D or 3D
*   heatmap with optional elevation contour `isolines:` and exponential decay. Agents orbit shifting hotspots
*   while interactive overlay controls let you tune smoothing, 3D elevation scale, isolines, and color schemes.
* Tags: 3d, heatmap, field, mesh, smooth, isolines, gradient, palette, visualization, overlay
*/
model KernelDensityHeatmap

global {
	geometry shape <- square(100);
	field density <- field(120, 120);
	list<point> hotspots <- [{30, 30}, {72, 34}, {52, 74}];

	int smooth_passes <- 2;
	float z_scale <- 0.25;
	bool show_isolines <- true;
	bool show_agents <- true;
	float decay <- 0.96;
	int palette_mode <- 0;

	list<rgb> thermal_pal <- palette([rgb(12, 14, 30), #midnightblue, #purple, #crimson, #orange, #gold, #white]);
	list<rgb> viridis_pal <- palette([rgb(20, 14, 48), #darkslateblue, #teal, #mediumseagreen, #yellowgreen, #yellow]);
	list<rgb> ocean_pal <- palette([rgb(10, 18, 32), #navy, #steelblue, #deepskyblue, #aquamarine, #white]);

	init {
		create walker number: 120 {
			home_spot <- one_of(hotspots);
			location <- home_spot + {rnd(-12.0, 12.0), rnd(-12.0, 12.0)};
		}
	}

	reflex update_density {
		density <- density * decay;
		ask walker {
			density[location] <- density[location] + 8.0;
		}
	}

	action pal_thermal() { palette_mode <- 0; }
	action pal_viridis() { palette_mode <- 1; }
	action pal_ocean() { palette_mode <- 2; }
	action clear_field() { density[] <- 0.0; }

	list<rgb> active_palette() {
		if palette_mode = 1 { return viridis_pal; }
		if palette_mode = 2 { return ocean_pal; }
		return thermal_pal;
	}
}

species walker skills: [moving] {
	point home_spot;

	reflex move {
		if flip(0.03) {
			home_spot <- one_of(hotspots);
		}
		float target_heading <- self towards home_spot;
		heading <- target_heading + rnd(-55.0, 55.0);
		do move(speed: 1.6);
	}

	aspect default {
		if show_agents {
			draw sphere(0.75) at: {location.x, location.y, density[location] * z_scale + 1.2}
				color: #white glow: 1.2 cast_shadow: false;
		}
	}
}

experiment "Kernel Density Heatmap" mode: gui autorun: true {
	float minimum_cycle_duration <- 0.03;

	output synchronized: false {
		layout #split parameters: false consoles: false;

		display "Live Density Field" renderer: 3d background: rgb(14, 18, 28) axes: false {
			camera #default location: {50.0, 148.0, 92.0} target: {50.0, 50.0, 4.0};
			light #ambient intensity: rgb(150, 165, 195);
			light #default kind: #direction intensity: rgb(220, 225, 235) direction: {0.4, 0.5, -1.0};

			effects dynamic: true bloom: 0.45 tonemap: true;

			mesh density color: active_palette() scale: z_scale triangulation: true smooth: smooth_passes
				isolines: (show_isolines ? 12.0 : 0.0);
			species walker refresh: true;

			overlay position: {16, 16} size: {256, 285}
				background: rgb(20, 26, 40, 220) border: rgb(90, 115, 155, 210) rounded: true {
				draw "Kernel Density Heatmap" at: {14, 12} anchor: #top_left
					font: font("Helvetica", 13, #bold) color: #white;

				ui_button "Thermal" at: {14, 38} size: {72, 24} color: #white accent: #orange action: pal_thermal;
				ui_button "Viridis" at: {92, 38} size: {72, 24} color: #white accent: #mediumseagreen action: pal_viridis;
				ui_button "Ocean" at: {170, 38} size: {72, 24} color: #white accent: #deepskyblue action: pal_ocean;

				ui_slider "3D elevation scale" var: z_scale min: 0.0 max: 0.6 step: 0.02 continuous: true
					at: {14, 72} size: {228, 38} color: #white accent: #gold;
				ui_slider "Smooth passes" var: smooth_passes min: 0 max: 4 step: 1 continuous: true
					at: {14, 114} size: {228, 38} color: #white accent: #cyan;
				ui_switch "Contour isolines:" var: show_isolines at: {14, 160} size: {228, 24} color: #white accent: #teal;
				ui_switch "Show agents" var: show_agents at: {14, 188} size: {228, 24} color: #white accent: #teal;
				ui_button "Clear Heatmap" at: {14, 224} size: {228, 26} color: #white accent: #crimson action: clear_field;
			}
		}
	}
}
