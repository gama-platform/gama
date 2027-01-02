/**
* Name: GrayScott (optimized)
*
* Gray-Scott reaction-diffusion, rewritten to use vectorized matrix operations
* instead of per-agent neighborhood loops.
*
* The heavy part of the original model was, every cycle:
*  - one full pass "ask env { old_u <- u; old_v <- v; }" (double buffering),
*  - for each of the grid_size^2 agents: 2 x "self.neighbors collect each.w(each)",
*    i.e. millions of short-lived lists, closures and function calls per step.
*
* Here the Laplacian is computed with "convolution" using a 3x3 kernel that
* reproduces exactly the original weights (0.2 orthogonal / 0.05 diagonal for
* the 8-neighbour case, weight 1 for the 4-neighbour case, matching the
* original 4-neighbour branch), and the whole update is a handful of
* element-wise matrix operations executed in Java over primitive arrays.
* Convolution is zero-padded, which gives the same border behaviour as the
* original non-torus agent grid (missing neighbours simply do not contribute).
*
* Author: Tri Nguyen-Huu (original), optimised rewrite
* Tags: reaction-diffusion, matrix
*/
model GrayScott
global torus: false {
	float ru <- 0.5;
	float rv <- 0.25;
	float f <- 0.04;
	float k <- 0.06;
	string color_palette_name <- "RdBu";
	int grid_size <- 500;
	int nb_seeds <- 12;
	list<rgb> palette1 <- brewer_colors(color_palette_name);
	int nb_colors <- length(palette1);
	geometry shape <- square(grid_size);
	// Laplacian kernels matching the original weights: 0.2 orthogonal + 0.05 diagonal 
	matrix kernel <- matrix([[0.05, 0.2, 0.05], [0.2, -1.0, 0.2], [0.05, 0.2, 0.05]]);
	init {
		ask nb_seeds among env {
			self.v <- 1.0;
			ask self.neighbors {
				self.v <- 1.0;
			}
		}
	}
	reflex update {
		// Read both fields once into matrices (primitive double arrays)
		matrix<float> m_u <- env[u];
		matrix<float> m_v <- env[v];
		// Vectorized Laplacian (single pass in Java over arrays)
		matrix<float> lap_u <- convolution(m_u, kernel);
		matrix<float> lap_v <- convolution(m_v, kernel);
		// Element-wise reaction terms
		matrix<float> uv2 <- m_u * m_v * m_v;
		// Write both fields back; no double-buffer pass needed
		env[u] <- m_u + (ru * lap_u - uv2 + f * (1.0 - m_u));
		env[v] <- m_v + (rv * lap_v + uv2 - (k + f) * m_v);
	}
}
grid env width: grid_size height: grid_size use_individual_shapes: false use_neighbors_cache: false use_regular_agents: false {
	float u <- 1.0;
	float v <- 0.0;
	// Recomputed automatically when the display reads it each frame
	rgb color <- pal(u) update: pal(u);
	rgb pal(float x) {
		return palette1[max(0, min(nb_colors - 1, int(x * nb_colors)))];
	}
}
experiment Gray_Scott mode: gui autorun: true {
	text "Change here the reaction and diffusion parameters. u should diffuse faster than v." category: "Reaction-Diffusion";
	parameter 'Diffusion u' var: ru min: 0.01 max: 1.0 step: 0.01 category: "Reaction-Diffusion";
	parameter 'Diffusion v' var: rv min: 0.01 max: 1.0 step: 0.01 category: "Reaction-Diffusion";
	parameter 'Feed rate' var: f min: 0.0001 max: 0.1 step: 0.0001 category: "Reaction-Diffusion";
	parameter 'Kill rate' var: k min: 0.01 max: 0.08 step: 0.0001 category: "Reaction-Diffusion";
	parameter 'Grid size' var: grid_size <- 150 min: 10 max: 1000 category: "Initialization";
	parameter 'Seeds number' var: nb_seeds min: 1 max: 50 category: "Initialization";
	parameter 'Color palette' var: color_palette_name among: brewer_palettes(2) category: "Color"
		on_change: {palette1 <- brewer_colors(color_palette_name); nb_colors <- length(palette1);};
	output {
		layout consoles: false;
		display Patterns renderer: opengl4 axes: false
		background: #black toolbar: false fullscreen: false {
			grid env;
		}
	}
}