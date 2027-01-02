/**
* Name: 3D Scatter and Trajectories
* Author: Alexis Drogoul
* Description: Demonstrates interactive 3D Cartesian charts (`style: 3d`) with independent per-chart manipulation:
*   1. **3D Lorenz Attractor** (`kind: xy style: 3d`): live 3-component `{x, y, z}` chaotic trajectory.
*   2. **3D Agent State Cloud** (`kind: scatter style: 3d`): lit 3D spheres with vertical drop-lines to the XY floor.
*   3. **3D Parallel Time-Series Ribbons** (`kind: series style: 3d`): shaded 3D ribbons arranged along depth.
*   Drag inside any panel to orbit that chart independently at 60+ FPS, scroll to zoom, or hover for presets.
* Tags: chart, 3d, scatter, xy, series, trajectory, lorenz, interactive, orbit, opengl4, visualization
*/
model ScatterAndTrajectories3D

global {
	// Lorenz attractor state
	float lx <- 1.0;
	float ly <- 1.0;
	float lz <- 1.0;
	float sigma <- 10.0;
	float rho <- 28.0;
	float beta <- 8.0 / 3.0;

	list<point> cloud_a <- [];
	list<point> cloud_b <- [];

	init {
		do update_clouds();
	}

	reflex step_dynamics {
		// Advance Lorenz trajectory (2 substeps per cycle for smooth curves)
		float dt <- 0.012;
		loop times: 2 {
			float dx <- sigma * (ly - lx);
			float dy <- lx * (rho - lz) - ly;
			float dz <- lx * ly - beta * lz;
			lx <- lx + dx * dt;
			ly <- ly + dy * dt;
			lz <- lz + dz * dt;
		}
		do update_clouds();
	}

	action update_clouds() {
		cloud_a <- range(0, 29) collect {
			4.0 + 3.2 * cos(each * 37.0 + cycle * 2.5),
			4.0 + 3.0 * sin(each * 53.0 + cycle * 2.0),
			6.0 + 2.8 * sin(each * 29.0 + cycle * 3.0)
		};
		cloud_b <- range(0, 29) collect {
			-3.5 + 3.0 * sin(each * 41.0 + cycle * 2.0),
			-3.5 + 3.4 * cos(each * 23.0 + cycle * 2.8),
			2.5 + 2.5 * cos(each * 47.0 + cycle * 2.2)
		};
	}
}

experiment "Interactive 3D Scatter & Trajectories" mode: gui {
	output {
		layout #split consoles: false parameters: false;
		display "3D Phase Space & Clouds (Drag Each Panel)" renderer: 3d {
			chart "Lorenz Attractor — 3D Trajectory" kind: xy style: 3d
				position: {0, 0} size: {0.5, 0.55}
				x_label: "X" y_label: "Y" {
				data "Lorenz" value: {lx, ly, lz} color: #dodgerblue marker: false;
			}

			chart "Clustered 3D Scatter Cloud (Drop-Lines)" kind: scatter style: 3d
				position: {0.5, 0} size: {0.5, 0.55}
				x_label: "Energy" y_label: "Age" {
				data "Cluster A" value: cloud_a line_visible: false color: #coral;
				data "Cluster B" value: cloud_b line_visible: false color: #mediumseagreen;
			}

			chart "3D Parallel Time-Series Ribbons" kind: series style: 3d
				position: {0, 0.55} size: {#display_width, 0.45}
				x_label: "Cycle" y_label: "Amplitude" x_range: 100 {
				data "Alpha" value: 30.0 + 18.0 * sin(cycle * 6.0) color: #royalblue;
				data "Beta"  value: 24.0 + 15.0 * cos(cycle * 5.0 + 30.0) color: #mediumseagreen;
				data "Gamma" value: 18.0 + 12.0 * sin(cycle * 8.0 + 60.0) color: #goldenrod;
				data "Delta" value: 14.0 + 10.0 * cos(cycle * 4.0) color: #crimson;
			}
		}
	}
}
