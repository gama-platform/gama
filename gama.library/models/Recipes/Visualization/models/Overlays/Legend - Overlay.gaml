/**
* Name: Legend and Overlay
* Author: Alexis Drogoul, Patrick Taillandier
* Description: Introduces screen-space `overlay` panels for drawing legends and headers on top of a 2D or 3D display.
*   Screen overlays stay pinned to the viewport while orbiting, panning, or zooming the scene, and bounded panels
*   can be interactively repositioned and resized with the mouse:
*     1. Hover the top-left Legend panel to reveal its 4-corner L-bracket resize anchors.
*     2. Drag its interior to move it anywhere on screen, drag any corner to resize it live, or double-click an
*        empty spot inside the panel to reset its original `position:` and `size:`.
*     3. Compare it with the top-right Title Banner declared with `fixed: true`, which locks its frame in place.
*     4. Right-click anywhere on the display and open the `Layers` submenu to hide/show layers under the cursor,
*        adjust their transparency, or lock/unlock bounded screen panels.
* Tags: overlay, display, legend, HUD, fixed, resize, screen_coordinates, visualization, graphic, color
*/
model Overlay

global {
	// Color palette for each land-use category on the grid.
	map<string, rgb> color_per_type <- [
		"Water"::rgb(46, 126, 214),
		"Vegetation"::rgb(58, 168, 96),
		"Urban"::rgb(228, 124, 96)
	];
}

// Simple 12x12 grid where each cell picks a random land-use category.
grid cell width: 12 height: 12 {
	string kind <- one_of(color_per_type.keys);
	rgb color <- color_per_type[kind];
}

experiment "Overlay" mode: gui {
	output {
		layout consoles: false parameters: false;
		display "Land-Use Map" renderer: 3d background: rgb(236, 240, 246) axes: false {
			grid cell border: rgb(30, 38, 50);

			// 1. Movable & 4-corner resizable Legend (`fixed: false` by default).
			//    Inside a `#screen` overlay, X/Y values strictly below 1.0 are fractions of the panel's current
			//    size, while values >= 1.0 are logical pixels (and negative offsets measure from the right/bottom).
			overlay "Land-Use Legend" coordinates: #screen position: {16, 16} size: {220, 148}
				background: rgb(20, 28, 42, 215) border: rgb(110, 138, 180, 220) rounded: true {
				draw "Land-Use Legend" at: {14, 12} anchor: #top_left
					color: #white font: font("Helvetica", 13, #bold);

				float y <- 46.0;
				loop kind over: color_per_type.keys {
					draw square(14) at: {22, y} color: color_per_type[kind] border: #white;
					draw kind at: {38, y} anchor: #left_center
						color: #white font: font("Helvetica", 12, #bold);
					// Negative X (-14) stays right-aligned even when the user widens the panel by dragging a corner!
					int nb <- cell count (each.kind = kind);
					draw string(nb) at: {-14, y} anchor: #right_center
						color: rgb(195, 210, 232) font: font("Monospaced", 12);
					y <- y + 28.0;
				}

				draw "Drag to move • Drag corners to resize" at: {14, -10} anchor: #bottom_left
					color: rgb(170, 186, 210) font: font("Helvetica", 10);
			}

			// 2. Locked header banner (`fixed: true`): disables mouse moving, corner resizing, and hover anchors.
			//    Negative X (`-284`) anchors the 268-px banner 16 px from the right edge of the viewport.
			overlay "Pinned Banner" coordinates: #screen position: {-284, 16} size: {268, 56} fixed: true
				background: rgb(248, 250, 253, 228) border: rgb(176, 190, 210, 235) rounded: true {
				draw "Fixed Header (fixed: true)" at: {14, 11} anchor: #top_left
					color: rgb(26, 36, 52) font: font("Helvetica", 12, #bold);
				draw "Right-click anywhere -> Layers for opacity/hide" at: {14, 33} anchor: #top_left
					color: rgb(88, 102, 122) font: font("Helvetica", 10);
			}
		}
	}
}
