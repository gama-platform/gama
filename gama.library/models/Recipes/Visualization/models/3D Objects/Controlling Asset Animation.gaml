/**
* Name: Controlling Asset Animation
* Author: Alexis Drogoul
* Description: Demonstrates the `animation:` boolean facet on `draw` (default `true`), which uniformly controls
*   animation playback for both 3D animated `gltf_file` (`.glb` / `.gltf`) models and 2D animated `gif_file`
*   (`.gif`) images:
*     - Left lane (`animation: true`, default): `.glb` vehicle wheels spin continuously and the animated `water.gif`
*       pool cycles through its frames.
*     - Center lane (`animation: animate_center`): bound to a live on-display `ui_switch` so you can start and
*       freeze both the 3D wheel animation and the 2D GIF frames at runtime (just like cars stopping at red lights).
*     - Right lane (`animation: false`): freezes the `.glb` asset in its rest pose and caches frame 0 of the `.gif`
*       without per-frame texture uploads.
* Tags: 3d, gltf, glb, gif, gif_file, gltf_file, animation, draw, overlay, ui_switch, opengl4, visualization
*/
model ControllingAssetAnimation

global {
	geometry shape <- rectangle(120, 90);

	gltf_file car_asset const: true <- gltf_file("../../includes/cars/sedan.glb");
	gif_file water_gif const: true <- gif_file("../../images/water.gif");

	bool animate_center <- true;
}

experiment "Asset Animation Control" mode: gui autorun: true {
	float minimum_cycle_duration <- 0.03;

	output synchronized: true {
		layout #split parameters: false consoles: false;

		display "animation: true vs false" renderer: 3d background: rgb(234, 240, 248) axes: false {
			camera #default location: {60.0, 134.0, 56.0} target: {60.0, 46.0, 3.0};
			light #ambient intensity: rgb(192, 210, 232) ground: rgb(142, 134, 122);
			light #default kind: #direction intensity: rgb(255, 249, 238) direction: {0.4, 0.55, -0.88} shadow: true;
			effects shadows: true ao: 0.55 oit: true specular: true;

			graphics "stage" {
				draw rectangle(120, 90) at: {60, 45, -0.1} color: rgb(222, 228, 236) border: rgb(156, 170, 190);

				// --- 1. Left column: Always animated (`animation: true`, the default) ---
				draw box(30, 18, 0.5) at: {22, 34, 0} color: rgb(64, 72, 84);
				draw car_asset size: 17.0 at: {22, 34, 0.52} rotate: 20.0 color: rgb(36, 136, 90) animation: true;
				draw water_gif size: {28, 18} at: {22, 60, 0.2} animation: true;
				draw "animation: true" at: {22, 76, 0.3} anchor: #center
					color: rgb(26, 112, 74) font: font("Monospaced", 12, #bold);

				// --- 2. Center column: Controlled live by a boolean expression (`animation: animate_center`) ---
				draw box(30, 18, 0.5) at: {60, 34, 0} color: rgb(64, 72, 84);
				draw car_asset size: 17.0 at: {60, 34, 0.52} rotate: 20.0 color: rgb(38, 102, 198)
					animation: animate_center;
				draw water_gif size: {28, 18} at: {60, 60, 0.2} animation: animate_center;
				draw ("animation: " + string(animate_center)) at: {60, 76, 0.3} anchor: #center
					color: rgb(30, 84, 172) font: font("Monospaced", 12, #bold);

				// --- 3. Right column: Frozen on initial frame / rest pose (`animation: false`) ---
				draw box(30, 18, 0.5) at: {98, 34, 0} color: rgb(64, 72, 84);
				draw car_asset size: 17.0 at: {98, 34, 0.52} rotate: 20.0 color: rgb(206, 52, 52) animation: false;
				draw water_gif size: {28, 18} at: {98, 60, 0.2} animation: false;
				draw "animation: false" at: {98, 76, 0.3} anchor: #center
					color: rgb(172, 42, 42) font: font("Monospaced", 12, #bold);
			}

			overlay "Animation Toggle" position: {16, 16} size: {276, 98}
				background: rgb(248, 250, 253, 228) border: rgb(178, 192, 210, 235) rounded: true {
				draw "Per-Draw Asset Animation" at: {0.05, 12} anchor: #top_left
					color: rgb(24, 34, 48) font: font("Helvetica", 13, #bold);

				ui_switch "Animate center car & GIF" var: animate_center
					at: {0.05, 40} size: {0.90, 28} background: rgb(230, 237, 246, 195)
					color: rgb(24, 34, 48) accent: rgb(38, 102, 198) font: font("Helvetica", 11, #bold);

				draw "Works identically on gltf_file and gif_file." at: {0.05, 76} anchor: #top_left
					color: rgb(88, 102, 120) font: font("Helvetica", 10);
			}
		}
	}
}
