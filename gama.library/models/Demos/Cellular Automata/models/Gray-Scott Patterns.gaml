/**
* Name: GrayScott
*
* This model simulates patterns emergence with Gray-Scott model. 
*
* Author: Tri Nguyen-Huu
* Tags: 
*/

model GrayScott

global torus: false {
	float ru <- 0.5;
	float rv <- 0.25;
	float f <- 0.04;
	float k <- 0.06;
	string color_palette_name <- "RdBu";

	int env_size <- 50;
	int grid_size;
	int nb_seeds;

	list<string>  palettes_list <- brewer_palettes(2);
	list<rgb> palette1 <- brewer_colors(color_palette_name);
	int nb_colors <- length(palette1);
	geometry shape <- square(env_size);

	init {
		ask nb_seeds among env {
			self.v <- 1.0;

			ask self.neighbors {
				self.v <- 1.0;
			}
		}
	}
	
	rgb pal(float x) {
		return palette1[max(0, min(nb_colors - 1, int(floor(x * nb_colors))))];
	}

	reflex update {
		ask env {
			old_u <- u;
			old_v <- v;
			color <-myself.pal(u);
		}
	}
}

grid env width: grid_size height: grid_size use_individual_shapes: false use_neighbors_cache: false use_regular_agents: false neighbors: 8 parallel: true {
	float u <- 1.0;
	float v <- 0.0;
	rgb color <- world.pal(u);
	float old_u;
	float old_v;
	float laplacian_u;
	float laplacian_v;
	list<env> nn <- neighbors;
	int nb_neighbors <- length(nn) - 1;
	list<float> evens2 <- nn collect (even(each.grid_x - self.grid_x + each.grid_y - self.grid_y) ? 0.05 : 0.2);

	reflex update {
		laplacian_u <- 0.0;
		laplacian_v <- 0.0;

		loop i from: 0 to: nb_neighbors {
			laplacian_u <- laplacian_u + (evens2[i] * (nn[i].old_u - old_u));
			laplacian_v <- laplacian_v + (evens2[i] * (nn[i].old_v - old_v));
		}

		u <- old_u + (ru * laplacian_u - old_u * old_v ^ 2 + f * (1 - old_u));
		v <- old_v + (rv * laplacian_v + old_u * old_v ^ 2 - (k + f) * old_v);
	}


}

experiment Gray_Scott mode: gui autorun: true {
	text "Change here the reaction and diffusion parameters. u should diffuse faster than v." category: "Reaction-Diffusion";
	parameter 'Diffusion u' var: ru min: 0.01 max: 1.0 step: 0.01 category: "Reaction-Diffusion";
	parameter 'Diffusion v' var: rv min: 0.01 max: 1.0 step: 0.01 category: "Reaction-Diffusion";
	parameter 'Feed rate' var: f min: 0.0001 max: 0.1 step: 0.0001 category: "Reaction-Diffusion";
	parameter 'Kill rate' var: k min: 0.01 max: 0.08 step: 0.0001 category: "Reaction-Diffusion";
	parameter 'Grid size' var: grid_size <- 300 min: 10 max: 1000 category: "Initialization";
	parameter 'Seeds number' var: nb_seeds <- 30 min: 1 max: 50 category: "Initialization";
	parameter 'Color palette' var: color_palette_name among: brewer_palettes(2) category: "Color" on_change: {
		palette1 <- brewer_colors(color_palette_name);
		nb_colors <- length(palette1);
	};

	output {
		layout consoles: false;
		display Patterns renderer: opengl4 axes: false background: #black toolbar: false fullscreen: false refresh: every(2) {
			grid env;
		}
	}
}
