/**
* Name: 3D Surface Chart (Heatmap 3D)
* Author: Alexis Drogoul
* Description: Demonstrates GAMA's interactive Jzy3d-style 3D surface charts (`kind: heatmap style: 3d`) on OpenGL4:
*   - Plain left-drag directly orbits the 3D surface with smooth release inertia (no Ctrl key needed).
*   - Mouse wheel zooms smoothly; right-drag or Shift+left-drag pans; double-click resets to isometric view.
*   - Hovering reveals the floating micro-toolbar (`Iso`, `Top`, `Front`, `Side`, `Ortho`, `Wire`, `Reset`),
*     shows a live bottom-left XYZ orientation triad, and displays `(x, y) = z` readouts in the status bar.
*   - A second Java2D display shows automatic 2.5D cabinet-oblique rendering via `AWTChartPainter`.
* Tags: chart, 3d, surface, heatmap, interactive, orbit, wireframe, colorbar, opengl4, java2d, visualization
*/
model SurfaceChart3D

global {
	int n <- 32;
	matrix<float> wave_surface <- matrix_with({n, n}, 0.0);
	matrix<float> peaks_surface <- matrix_with({n, n}, 0.0);

	init {
		do compute_surfaces();
	}

	reflex animate_surfaces {
		do compute_surfaces();
	}

	action compute_surfaces() {
		float phase <- cycle * 8.0;
		float half <- (n - 1) / 2.0;
		loop i from: 0 to: n - 1 {
			float x <- (i - half) / half * 3.0;
			loop j from: 0 to: n - 1 {
				float y <- (j - half) / half * 3.0;
				float r <- sqrt(x * x + y * y);
				// Radial damped ripple surface (sinc-like interference)
				wave_surface[i, j] <- 10.0 * cos(r * 130.0 - phase) * exp(-r * 0.45);

				// Classic multi-peak landscape with drifting ridge
				float sx <- 0.6 * cos(cycle * 3.0);
				float sy <- 0.6 * sin(cycle * 3.0);
				float p1 <- 8.0 * exp(-((x - 1.1 - sx) ^ 2 + (y - 0.8 - sy) ^ 2) / 1.1);
				float p2 <- 6.5 * exp(-((x + 1.2) ^ 2 + (y + 1.0) ^ 2) / 1.4);
				float p3 <- -4.5 * exp(-((x + 0.3) ^ 2 + (y - 1.2) ^ 2) / 1.0);
				peaks_surface[i, j] <- p1 + p2 + p3;
			}
		}
	}
}

experiment "Interactive 3D Surfaces" mode: gui {
	output {
		layout #split consoles: false parameters: false;
		display "OpenGL4 — Interactive 3D Surfaces (Drag to Orbit)" renderer: 3d {
			chart "Radial Wave Interference — 3D Surface" kind: heatmap style: 3d
				position: {0, 0} size: {0.5, #display_height}
				x_label: "X" y_label: "Y" {
				data "Wave Z" value: wave_surface color: brewer_colors("Spectral", 11);
			}

			chart "Multi-Peak Potential Landscape — 3D Surface" kind: heatmap style: 3d
				position: {0.5, 0} size: {0.5, #display_height}
				x_label: "Longitude" y_label: "Latitude" {
				data "Elevation" value: peaks_surface color: brewer_colors("RdYlBu", 11);
			}
		}

		display "Java2D — 2.5D Oblique Fallback" renderer: 2d {
			chart "Radial Wave Interference (Java2D Oblique)" kind: heatmap style: 3d
				x_label: "X" y_label: "Y" {
				data "Wave Z" value: wave_surface color: brewer_colors("Spectral", 11);
			}
		}
	}
}
