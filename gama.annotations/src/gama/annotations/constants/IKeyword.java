/*******************************************************************************************************
 *
 * IKeyword.java, in gama.api, is part of the source code of the GAMA modeling and simulation platform (v.2025-03).
 *
 * (c) 2007-2026 UMI 209 UMMISCO IRD/SU & Partners (IRIT, MIAT, ESPACE-DEV, CTU)
 *
 * Visit https://github.com/gama-platform/gama for license information and contacts.
 *
 ********************************************************************************************************/
package gama.annotations.constants;

import java.util.Set;

/**
 * Interface defining all keywords and constants used in the GAML language.
 * <p>
 * This interface serves as a central repository for all GAML language keywords, including:
 * </p>
 * <ul>
 * <li>Statement keywords (e.g., "if", "loop", "create")</li>
 * <li>Facet names (e.g., "name", "type", "value")</li>
 * <li>Built-in constants (e.g., "true", "false", "nil")</li>
 * <li>Display and visualization keywords</li>
 * <li>File format identifiers</li>
 * <li>Optimization method names</li>
 * <li>And many other language-level constants</li>
 * </ul>
 * <p>
 * These constants are used throughout the GAMA platform for parsing, compiling, and executing GAML models, ensuring
 * consistency in keyword recognition and usage.
 * </p>
 *
 * @author drogoul
 * @since 13 dec. 2011
 */
public interface IKeyword {

	/** The Constant JAVA2D. */
	String _2D = "2d";

	/** The Constant OPENGL. */
	String _3D = "3d";

	/** The dot. */
	String _DOT = ".";

	/** The abort. */
	String ABORT = "abort";

	/** The action. */
	String ACTION = "action";

	/** The add. */
	String ADD = "add";

	/** The agent. */
	String AGENT = "agent";

	/** The agents. */
	String AGENTS = "agents";

	/** The aggregation. */
	String AGGREGATION = "aggregation";

	/** The all. */
	String ALL = "all";

	/** The alpha. */
	String ALPHA = "alpha";

	/** The among. */
	String AMONG = "among";

	/** The anchor. */
	String ANCHOR = "anchor";

	/** The angle. */
	String ANGLE = "angle";

	/** Ambient occlusion display facet (OpenGL4). */
	String AO = "ao";

	/** The append horizontally. */
	String APPEND_HORIZONTALLY = "append_horizontally";

	/** The append vertically. */
	String APPEND_VERTICALLY = "append_vertically";

	/** The area. */
	String AREA = "area";

	/** The arg. */
	String ARG = "arg";

	/** The as. */
	String AS = "as";

	/** The ask. */
	String ASK = "ask";

	/** The aspect. */
	String ASPECT = "aspect";

	/** The at. */
	String AT = "at";

	/** The attributes. */
	String ATTRIBUTES = "attributes";

	/** The author. */
	String AUTHOR = "author";

	/** The autorun. */
	String AUTORUN = "autorun";

	/** The autosave. */
	String AUTOSAVE = "autosave";

	/** The axes. */
	String AXES = "axes";

	/** The background. */
	String BACKGROUND = "background";

	/** The bands. */
	String BANDS = "bands";

	/** The bar. */
	String BAR = "bar";

	/** The batch. */
	String BATCH = "batch";

	/** The batch outputs */
	String BATCH_RAW_RESULTS = "results";

	/** The batch outputs */
	String BATCH_REPORT = "report";

	/** The batch outputs */
	String BATCH_VAR_OUTPUTS = "outputs";

	/** The benchmark. */
	String BENCHMARK = "benchmark";

	/** Bloom post-processing display facet (OpenGL4). */
	String BLOOM = "bloom";

	/** The bool. */
	String BOOL = "bool";

	/** The border. */
	String BORDER = "border";

	/** The bounds. */
	String BOUNDS = "bounds";

	/** The box whisker. */
	String BOX_WHISKER = "box_whisker";

	/** The break. */
	String BREAK = "break";

	/** The brighter. */
	String BRIGHTER = "brighter";

	/** The browse. */
	String BROWSE = "browse";

	/** The buffering. */
	String BUFFERING = "buffering";

	/** The camera. */
	String CAMERA = "camera";

	/** The capture. */
	String CAPTURE = "capture";

	/** Whether a drawn object casts shadows (OpenGL4). */
	String CAST_SHADOW = "cast_shadow";

	/** The catch. */
	String CATCH = "catch";

	/** The category. */
	String CATEGORY = "category";

	/** The cell height. */
	String CELL_HEIGHT = "cell_height";

	/** The cell width. */
	String CELL_WIDTH = "cell_width";

	/** The center. */
	String CENTER = "center";

	/** The chart. */
	String CHART = "chart";

	/** The choose. */
	String CHOOSE = "choose";

	/** The color. */
	String COLOR = "color";

	/** The color blue. */
	String COLOR_BLUE = "blue";

	/** The color green. */
	String COLOR_GREEN = "green";

	/** The color red. */
	String COLOR_RED = "red";

	/** The condition. */
	String CONDITION = "condition";

	/** The const. */
	String CONST = "const";

	/** The facet of built-in variables that models can read but not assign (see variable.read_only). */
	String READ_ONLY = "read_only";

	/** The container. */
	String CONTAINER = "container";

	/** The contents. */
	String CONTENTS = "contents";

	/** The continue. */
	String CONTINUE = "continue";

	/** The control. */
	String CONTROL = "control";

	/** The create. */
	String CREATE = "create";

	/** The csv. */
	String CSV = "csv";

	/** Internal FSM attribute: name of the current state (reserved %%name%%, hidden from GAML). */
	String CURRENT_STATE = "%%currentState%%";

	/** Internal FSM attribute: whether the current state has just been entered (reserved %%name%%). */
	String STATE_ENTERED = "%%enter%%";

	/** Internal FSM attribute: the locals of the current state kept across cycles (reserved %%name%%). */
	String STATE_MEMORY = "%%state_memory%%";

	/** The Constant CYCLE. */
	String CYCLE = "cycle";

	/** The darker. */
	String DARKER = "darker";

	/** The data. */
	String DATA = "data";

	/** The default. */
	String DEFAULT = "default";

	/** The depth. */
	String DEPTH = "depth";

	/** The description. */
	String DESCRIPTION = "description";

	/** The destination. */
	String DESTINATION = "destination";

	String DEVICE = "device";

	/** The dif2. */
	String DIF2 = "diff2";

	/** The diff. */
	String DIFF = "diff";

	/** The diffuse. */
	String DIFFUSE = "diffuse";

	/** The direction. */
	String DIRECTION = "direction";

	/** The directory. */
	String DIRECTORY = "directory";

	/** The disables. */
	String DISABLES = "disables";

	/** The display. */
	String DISPLAY = "display";

	/** The divide. */
	String DIVIDE = "/";

	/** The do. */
	String DO = "do";

	/** The dof. */
	String DOF = "dof";

	/** The dot. */
	String DOT = "dot";

	/** The draw. */
	String DRAW = "draw";

	/** The dynamic. */
	String DYNAMIC = "dynamic";

	/** The each. */
	String EACH = "each";

	/** The edge. */
	String EDGE = "edge";

	/** The edge species. */
	String EDGE_SPECIES = "edge_species";

	/** Display-wide OpenGL visual and shading effects statement ({@code effects}) inside {@code display}. */
	String EFFECTS = "effects";

	/** The elevation. */
	String ELEVATION = "elevation";

	/** The else. */
	String ELSE = "else";

	/** The enables. */
	String ENABLES = "enables";

	/** The end. */
	String END = "end";

	/** The enter. */
	String ENTER = "enter";

	/** The entities. */
	String ENTITIES = "entities";

	/** The environment. */
	String ENVIRONMENT = "environment";

	/** The equation. */
	String EQUATION = "equation";

	/** The equation left. */
	String EQUATION_LEFT = "left";

	/** The equation op. */
	/*
	 * Equations
	 */
	String EQUALS = "=";

	/** The equation right. */
	String EQUATION_RIGHT = "right";

	/** The error. */
	String ERROR = "error";

	/** The event. */
	String EVENT = "event";

	/** The exposure. */
	String EXPOSURE = "exposure";

	/** The exists. */
	String EXISTS = "exists";

	/** The experiment. */
	String EXPERIMENT = "experiment";

	/** The exploded. */
	String EXPLODED = "exploded";

	/** The extension. */
	String EXTENSION = "extension";

	/** The extensions. */
	String EXTENSIONS = "extensions";

	/** Factorial SAMPLING */
	String FACTORIAL = "factorial";

	/** The fading. */
	String FADING = "fading";

	/** The false. */
	String FALSE = "false";

	/** The field. */
	String FIELD = "field";

	/** The file. */
	String FILE = "file";

	/** The files. */
	String FILES = "files";

	/** The fill with. */
	String FILL_WITH = "fill_with";

	/** The fitness. */
	String FITNESS = "fitness";

	/** The float. */
	String FLOAT = "float";

	/** The focus on. */
	String FOCUS_ON = "focus_on";

	/** The folder. */
	String FOLDER = "folder";

	/** The fog. */
	String FOG = "fog";

	/** The font. */
	String FONT = "font";

	/** The footer. */
	String FOOTER = "footer";

	/** The format. */
	String FORMAT = "format";

	/** The frequency. */
	String FREQUENCY = "frequency";

	/** The from. */
	String FROM = "from";

	/** The fsm. */
	String FSM = "fsm";

	/** The fullscreen. */
	String FULLSCREEN = "fullscreen";

	/** The function. */
	String FUNCTION = "function";

	/** The gama. */
	String GAMA = "gama";

	/** The gap. */
	String GAP = "gap";

	/** The geometry. */
	String GEOMETRY = "geometry";

	/** The gis. */
	String GIS = "gis";

	/** The global. */
	String GLOBAL = "global";

	/** Emissive glow intensity facet for draw statements (OpenGL4). */
	String GLOW = "glow";

	/** The graph. */
	String GRAPH = "graph";

	/** The graphics. */
	String GRAPHICS = "graphics";

	/** The grayscale. */
	String GRAYSCALE = "grayscale";

	/** The grid. */
	String GRID = "grid";

	/** The ground. */
	String GROUND = "ground";

	/** The grid population. */
	String GRID_LAYER = "display_grid";

	/** The grid value. */
	String GRID_VALUE = "grid_value";

	/** The grid x. */
	String GRID_X = "grid_x";

	/** The grid y. */
	String GRID_Y = "grid_y";

	/** The gui. */
	String GUI_ = "gui";

	/** Outer halo facet for draw statements (OpenGL4). */
	String HALO = "halo";

	/** The header. */
	String HEADER = "header";

	/** The heading. */
	String HEADING = "heading";

	/** The heatmap. */
	String HEATMAP = "heatmap";

	/** The height. */
	String HEIGHT = "height";

	/** The highlight. */
	String HIGHLIGHT = "highlight";

	/** The histogram. */
	String HISTOGRAM = "histogram";

	/** The host. */
	String HOST = "host";

	/** The id. */
	String ID = "id";

	/** The if. */
	String IF = "if";

	/** The ignore. */
	String IGNORE = "ignore";

	/** The image. */
	String IMAGE = "image";

	/** The display image. */
	String IMAGE_LAYER = "picture";

	/** The in. */
	String IN = "in";

	/** The index. */
	String INDEX = "index";

	/** The init. */
	String INIT = "init";

	/** The inspect. */
	String INSPECT = "inspect";

	/** The int. */
	String INT = "int";

	/** The intensity. */
	String INTENSITY = "intensity";

	/** The invoke. */
	String INVOKE = "invoke";

	/** The is. */
	String IS = "is";

	/** The is light on. */
	String IS_LIGHT_ON = "light";

	/** The is skill. */
	String IS_SKILL = "is_skill";

	/** Contour isoline spacing facet for field layers (OpenGL4). */
	String ISOLINES = "isolines";

	/** The isfolder. */
	String ISFOLDER = "is_folder";

	/** The item. */
	String ITEM = "item";

	/** The java. */
	String JAVA = "java";

	/** The Constant JAVA2D. */
	String JAVA2D = "java2D";

	/** The keep seed. */
	String KEEP_SEED = "keep_seed";

	/** The keep simulations. */
	String KEEP_SIMULATIONS = "keep_simulations";

	/** The key. */
	String KEY = "key";

	/** The keystone. */
	String KEYSTONE = "keystone";

	/** The kind. */
	String KIND = "kind";

	/** The layout. */
	String LAYOUT = "layout";

	/** The left. */
	String LEFT = "left";

	/** The legend. */
	String LEGEND = "legend";

	/** The let. */
	String LET = "let";

	/** Latin Hypercube Sampling */
	String LHS = "latinhypercube";

	/** The Constant LHS_INNER. */
	String LHS_INNER = "inner_iter";

	/** The Constant LHS_OUTER. */
	String LHS_OUTER = "outer_iter";

	/** The lighted. */
	String LIGHTED = "lighted";

	/** The line. */
	String LINE = "line";

	/** Line end cap style facet for draw statements (OpenGL4). */
	String LINE_CAP = "line_cap";

	/** Line corner join style facet for draw statements (OpenGL4). */
	String LINE_JOIN = "line_join";

	/** Line dash/dot style facet for draw statements (OpenGL4). */
	String LINE_STYLE = "line_style";

	/** The linear attenuation. */
	String LINEAR_ATTENUATION = "linear_attenuation";

	/** The constant attenuation. */
	String CONSTANT_ATTENUATION = "constant_attenuation";

	/** The lines. */
	String LINES = "lines";

	/**
	 * TYPES
	 */
	String LIST = "list";

	/** The location. */
	String LOCATION = "location";

	/** The loop. */
	String LOOP = "loop";

	/** The map. */
	String MAP = "map";

	/** The match. */
	String MATCH = "match";

	/** The match between. */
	String MATCH_BETWEEN = "match_between";

	/** The match one. */
	String MATCH_ONE = "match_one";

	/** The match regex. */
	String MATCH_REGEX = "match_regex";

	/** The matrix. */
	String MATRIX = "matrix";

	/** The max. */
	String MAX = "max";

	/** The maximize. */
	String MAXIMIZE = "maximize";

	/** The members. */
	String MEMBERS = "members";

	/** The mersenne. */
	String MERSENNE = "mersenne";

	/** The mesh. */
	String MESH = "mesh";

	/** The message. */
	String MESSAGE = "message";

	/** The method. */
	String METHOD = "method";

	/** The migrate. */
	String MIGRATE = "migrate";

	/** The min. */
	String MIN = "min";

	/** The minimize. */
	String MINIMIZE = "minimize";

	/** The minus. */
	String MINUS = "-";

	/** The mirrors. */
	String MIRRORS = "mirrors";

	/** The mode. */
	String MODE = "mode";

	/** The model. */
	String MODEL = "model";

	/** The monitor. */
	String MONITOR = "monitor";

	/** The mouse clicked. */
	String MOUSE_CLICK = "mouse_click";

	/** The mouse down. */
	String MOUSE_DOWN = "mouse_down";

	/** The mouse dragged. */
	String MOUSE_DRAG = "mouse_drag";

	/** The mouse entered. */
	String MOUSE_ENTER = "mouse_enter";

	/** The mouse exited. */
	String MOUSE_EXIT = "mouse_exit";

	/** The mouse menu. */
	String MOUSE_MENU = "mouse_menu";

	/** The mouse moved. */
	String MOUSE_MOVE = "mouse_move";

	/** The mouse up. */
	String MOUSE_UP = "mouse_up";

	/** The moving 3d skill. */
	String MOVING_3D_SKILL = "moving3D";

	/** The moving skill. */
	String MOVING_SKILL = "moving";

	/** The multiply. */
	String MULTIPLY = "*";

	/** The mygraph. */
	String MYGRAPH = "my_graph";

	/** The myself. */
	String MYSELF = "myself";

	/** The name. */
	String NAME = "name";

	/** The neighbors. */
	String NEIGHBORS = "neighbors";

	/** The no data. */
	String NO_DATA = "no_data";

	/** The node. */
	String NODE = "node";

	/** The null. */
	String NULL = "nil";

	/** The number. */
	String NUMBER = "number";

	/** The object. */
	String OBJECT = "object";

	/** The class. */
	String CLASS = "class";

	/** The instantiate. */
	String INSTANTIATE = "instantiate";

	/** The of. */
	String OF = "of";

	/** Order-independent transparency display facet (OpenGL4). */
	String OIT = "oit";

	/** The on. */
	String ON = "on";

	/** The on change. */
	String ON_CHANGE = "on_change";

	/** The Constant OPENGL. */
	String OPENGL = "opengl";

	/** The optional. */
	String OPTIONAL = "optional";

	/** Screen-space architectural outlines facet on {@code render}. */
	String OUTLINES = "outlines";

	/** The orthogonal SAMPLING */
	String ORTHOGONAL = "orthogonal";

	/** The orthographic projection. */
	String ORTHOGRAPHIC_PROJECTION = "orthographic_projection";

	/** The output. */
	String OUTPUT = "output";

	/** The over. */
	String OVER = "over";

	/** The overlay. */
	String OVERLAY = "overlay";
	/** The overwrite. */
	String OVERWRITE = "overwrite";

	/** The pair. */
	String PAIR = "pair";

	/** The parallel. */
	// "
	String PARALLEL = "parallel";

	/** The parameter. */
	String PARAMETER = "parameter";

	/** The parameters. */
	String PARAMETERS = "parameters";

	/** The params. */
	String PARAMS = "params";

	/** The parent. */
	String PARENT = "parent";

	/** The path. */
	String PATH = "path";

	/** The pause sound. */
	String PAUSE_SOUND = "pause_sound";

	/** The peers. */
	String PEERS = "peers";

	/** The permanent. */
	String PERMANENT = "permanent";

	/** The perspective. */
	String PERSPECTIVE = "perspective";

	/** The pie. */
	String PIE = "pie";

	/** The pitch. */
	String PITCH = "pitch";

	/** The places. */
	String PLACES = "places";

	/** The platform. */
	String PLATFORM = "platform";

	/** The plus. */
	String PLUS = "+";

	/** The point. */
	String POINT = "point";

	/** The position. */
	String POSITION = "position";

	/** The pragma. */
	String PRAGMA = "pragma";

	/** The no compilation. */
	String PRAGMA_NO_COMPILATION = "no_compilation";

	/** The no experiment. */
	String PRAGMA_NO_EXPERIMENT = "no_experiment";

	/** The no info. */
	String PRAGMA_NO_INFO = "no_info";

	/** The no warning. */
	String PRAGMA_NO_WARNING = "no_warning";

	/** The pragma requires. */
	String PRAGMA_REQUIRES = "requires";

	/** The primitive. */
	String PRIMITIVE = "primitive";

	/** The put. */
	String PUT = "put";

	/** The quadratic attenuation. */
	String QUADRATIC_ATTENUATION = "quadratic_attenuation";

	/** The quadtree. */
	String QUADTREE = "quadtree";

	/** The radar. */
	String RADAR = "radar";

	/** The range. */
	String RANGE = "range";

	/** The readable. */
	String READABLE = "readable";

	/** The real speed. */
	String REAL_SPEED = "real_speed";

	/** The record. */
	String RECORD = "record";

	/** The reflex. */
	String REFLEX = "reflex";

	/** The refresh. */
	String REFRESH = "refresh";

	/** The register. */
	String REGISTER = "register";

	/** The release. */
	String RELEASE = "release";

	/** The remove. */
	String REMOVE = "remove";

	/** The rim. */
	String RIM = "rim";

	String RENDERER = "renderer";

	/** The repeat. */
	String REPEAT = "repeat";

	/** The restore. */
	String RESTORE = "restore";

	/** The resume sound. */
	String RESUME_SOUND = "resume_sound";

	/** The return. */
	String RETURN = "return";

	/** The returns. */
	String RETURNS = "returns";

	/** The reverse axis. */
	String REVERSE_AXIS = "reverse_axes";

	/** The rewrite. */
	String REWRITE = "rewrite";

	/** The rgb. */
	String RGB = "rgb";

	/** The right. */
	String RIGHT = "right";

	/** The ring. */
	String RING = "ring";

	/** The rng. */
	String RNG = "rng";

	/** The roll. */
	String ROLL = "roll";

	/** The rotate. */
	String ROTATE = "rotate";

	/** The rotation. */
	String ROTATION = "rotation";

	/** The rounded. */
	String ROUNDED = "rounded";

	/** Saltelli */
	String SALTELLI = "saltelli";

	/** The save. */
	String SAVE = "save";

	/** The scale. */
	String SCALE = "scale";

	/** The scatter. */
	String SCATTER = "scatter";

	/** The schedules. */
	String SCHEDULES = "schedules";

	/** The seed. */
	String SEED = "seed";

	/** The segments. */
	String SEGMENTS = "segments";

	/** The selectable. */
	String SELECTABLE = "selectable";

	/** The self. */
	String SELF = "self";

	/** The series. */
	String SERIES = "series";

	/** The set. */
	String SET = "set";

	/** Shadow-casting facet for lights (OpenGL4). */
	String SHADOW = "shadow";

	/** Shadow depth bias facet for lights (OpenGL4). */
	String SHADOW_BIAS = "shadow_bias";

	/** Shadow mapping display facet (OpenGL4). */
	String SHADOWS = "shadows";

	/** The shape. */
	String SHAPE = "shape";

	/** The simulation. */
	String SIMULATION = "simulation";

	/** The simulations. */
	String SIMULATIONS = "simulations";

	/** The simultaneously. */
	String SIMULTANEOUSLY = "simultaneously";

	/** The size. */
	String SIZE = "size";

	/** The skill. */
	String SKILL = "skill";

	/** The skills. */
	String SKILLS = "skills";

	/** The smooth. */
	String SMOOTH = "smooth";

	/** The solve. */
	String SOLVE = "solve";

	/** The source. */
	String SOURCE = "source";

	/** The species. */
	String SPECIES = "species";

	/** The population. */
	String SPECIES_LAYER = "species_layer";

	/** Specular highlights facet on {@code render}. */
	String SPECULAR = "specular";

	/** The speed. */
	String SPEED = "speed";

	/** The spline. */
	String SPLINE = "spline";

	/** The stack. */
	String STACK = "stack";

	/** The start sound. */
	String START_SOUND = "start_sound";

	/** The state. */
	String STATE = "state";

	/** The states. */
	String STATES = "states";

	/** The status. */
	String STATUS = "status";

	/** The step. */
	String STEP = "step";

	/** The stop sound. */
	String STOP_SOUND = "stop_sound";

	/** The string. */
	String STRING = "string";

	/** The style. */
	String STYLE = "style";

	/** The super. */
	String SUPER = "super";

	/** The switch. */
	String SWITCH = "switch";

	/** The table. */
	String TABLE = "table";

	/** The target. */
	String TARGET = "target";

	/** The test. */
	String TEST = "test";

	/** The text. */
	String TEXT = "text";

	/** The texture. */
	String TEXTURE = "texture";

	/** The thrad skill. */
	String THREAD_SKILL = "thread";

	/** The three d. */
	String THREE_D = "3d";

	/** The time final. */
	String TIME_FINAL = "tf";

	/** The time initial. */
	String TIME_INITIAL = "t0";

	/** The times. */
	String TIMES = "times";

	/** The title. */
	String TITLE = "title";

	/** The tonemap. */
	String TONEMAP = "tonemap";

	/** The toon. */
	String TOON = "toon";

	/** The to. */
	String TO = "to";

	/** The toolbar. */
	String TOOLBAR = "toolbar";

	/** The topology. */
	String TOPOLOGY = "topology";

	/** The torus. */
	String TORUS = "torus";

	/** The trace. */
	String TRACE = "trace";

	/** The transparency. */
	String TRANSPARENCY = "transparency";

	/** The triangulation. */
	String TRIANGULATION = "triangulation";

	/** The true. */
	String TRUE = "true";

	/** The try. */
	String TRY = "try";

	/** The type. */
	String TYPE = "type";

	/** Uniform SAMPLING */
	String UNIFORM = "uniform";

	/** The unit. */
	String UNIT = "unit";

	/** The unknown. */
	String UNKNOWN = "unknown";

	/** The until. */
	String UNTIL = "until";

	/** The update. */
	String UPDATE = "update";

	/** The updates. */
	String UPDATES = "updates";

	/** The user command. */
	String USER_COMMAND = "user_command";

	/** The user confirm. */
	String USER_CONFIRM = "user_confirm";

	/** The user controlled. */
	String USER_CONTROLLED = "user_controlled";

	/** The user first. */
	String USER_FIRST = "user_first";

	/** The user init. */
	String USER_INIT = "user_init";

	/** The user input. */
	String USER_INPUT = "user_input";

	/** The user input dialog. */
	String USER_INPUT_DIALOG = "user_input_dialog";

	/** The user last. */
	String USER_LAST = "user_last";

	/** The user only. */
	String USER_ONLY = "user_only";

	/** The user panel. */
	String USER_PANEL = "user_panel";

	/** The using. */
	String USING = "using";

	/** The value. */
	String VALUE = "value";

	/** The vignette. */
	String VIGNETTE = "vignette";

	/** The values. */
	String VALUES = "values";

	/** The var. */
	String VAR = "var";

	/** The vars. */
	String VARS = "vars";

	/** The version. */
	String VERSION = "version";

	/** The vertex. */
	String VERTEX = "vertex";

	/** The virtual. */
	String VIRTUAL = "virtual";

	/** The visible. */
	String VISIBLE = "visible";

	/** The void. */
	String VOID = "void";

	/** The warning. */
	String WARN = "warn";

	/** The warning test. */
	String WARNING = "warning";

	/** The weight. */
	String WEIGHT = "weight";

	/** The when. */
	String WHEN = "when";

	/** The while. */
	String WHILE = "while";

	/** The whisker. */
	String WHISKER = "whisker";

	/** The width. */
	String WIDTH = "width";

	/** The wireframe. */
	String WIREFRAME = "wireframe";

	/** The with. */
	String WITH = "with";

	/** The wizard. */
	String WIZARD = "wizard";

	/** The wizard page. */
	String WIZARD_PAGE = "wizard_page";

	/** The world agent name. */
	String WORLD_AGENT_NAME = "world";

	/** The writable. */
	String WRITABLE = "writable";

	/** The write. */
	String WRITE = "write";

	/** The x. */
	String X = "x";

	/** The x labels. */
	String X_LABELS = "x_serie_labels";

	/** The x serie. */
	String X_SERIE = "x_serie";

	/** The xml. */
	String XML = "xml";

	/** The xy. */
	String XY = "xy";

	/** The y. */
	String Y = "y";

	/** The y labels. */
	String Y_LABELS = "y_serie_labels";

	/** The z. */
	String Z = "z";

	/** The zero. */
	String ZERO = "internal_zero_order_equation";

	/** The bottom. */
	String BOTTOM = "bottom";

	/** The top. */
	String TOP = "top";

	/** The assignments. */
	Set<String> ASSIGNMENTS = Set.of("<-", "<<", "<+", "+<-", ">>", ">-", "=", "<<+", ">>-");

}
