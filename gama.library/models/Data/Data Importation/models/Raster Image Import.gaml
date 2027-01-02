/**
* Name: Raster Image Import
* Author: Maroussia Vavasseur, Benoit Gaudou
* Description: Shows how to import a raster image (e.g., a habitat or land-use map) in GAMA and use it to
*   initialize the color attributes of a grid. Each grid cell is assigned the color of the corresponding pixel
*   in the raster image. A set of animal agents (izards) is then placed on cells that satisfy specific color
*   conditions, simulating habitat preference. The example uses a pyrenean habitat map and demonstrates how
*   raster image data can drive both the visual appearance and the spatial distribution of agents in a simulation.
* Tags: load_file, gis, raster, image, grid, color, habitat, initialization, spatial
*/

model HowToImportRaster

global {	
	// Constants 
	int heightImg const: true <- 492;
	int widthImg const: true <- 526;	 
	  
	// Global variables
	float factorDiscret <- 2.0 ;
	file mntImageRaster <- image_file('../images/mnt/testAG.jpg') ;
	
	int nbIzard <- 250 ; 
	image_file izardShape <- image_file('../images/icons/izard.gif');
			
	// Initialization of grid and creation of the izard agents
	// - we use the as_matrix operator to resize the image file into a matrix of colors with the same size of the grid
	// (Note that as_matrix takes a Point as right operand, this point specifies the number of lines and columns of the matrix)
	// - we then set the color built-in attribute of the cell with the value of the corresponding matrix cell     
	init {		
		matrix mapColor <- mntImageRaster as_matrix {int(widthImg/factorDiscret), int(heightImg/factorDiscret)} ;
		
		ask cell {		
			color <- rgb( mapColor at {grid_x,grid_y}) ;
		}
		create izard number: nbIzard; 
    }
}
 

// We create izard agents and locate them on one 'cell' among the list of cellules in which there is no izard 
// and with a color that is not white 'each.color != #white'
// the shuffle operator is used to randomized the list of cells

species izard {	
	init{
		location <- (shuffle(cell) first_with ((each.color != #white) and (empty(izard inside each)))).location ;
	}		
	aspect default{
		draw square(1) color: #orange;
	}
	aspect image{
		draw izardShape size: 3;
	}
}

// We create a grid with the same dimensions as the matrix in which we want to store the image
// Note that the height (resp. the width) of the grid corresponds to the number of rows (resp. of columns) of the matrix:
// - in the creation of a matrix: ([...] as_matrix {widthImg/factorDiscret,heightImg/factorDiscret} ;)
// - in the creation of the grid: grid cellule width: widthImg/factorDiscret height: heightImg/factorDiscret;

grid cell  width: int(widthImg/factorDiscret) height: int(heightImg/factorDiscret);



experiment main mode: gui {	
	// We can thus compare the original MNT image and the discretized image in the grid.
	// We define 2 displays:
	// 1. with the original MNT image as background + izard agents
	// 2. with the grid + izard agents 
	output {
		layout #split consoles: false parameters: false;
		display Image renderer:2d antialias:false{
	       picture mntImageRaster.path;
	       species izard aspect: image; 
	    }   
		display Grid renderer:2d antialias:false{
	       grid cell;
	       species izard aspect: image; 
	    }   	    
	}	
}
