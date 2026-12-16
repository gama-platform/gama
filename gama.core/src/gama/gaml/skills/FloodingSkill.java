/*******************************************************************************************************
 *
 * FloodingSkill.java, in gama.core, is part of the source code of the GAMA modeling and simulation platform
 * (v.2025-03).
 *
 * (c) 2007-2026 UMI 209 UMMISCO IRD/SU & Partners (IRIT, MIAT, ESPACE-DEV, CTU)
 *
 * Visit https://github.com/gama-platform/gama for license information and contacts.
 *
 ********************************************************************************************************/
package gama.gaml.skills;

import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;

import org.locationtech.jts.geom.Envelope;
import org.locationtech.jts.geom.Geometry;

import gama.annotations.action;
import gama.annotations.arg;
import gama.annotations.attribute_key;
import gama.annotations.doc;
import gama.annotations.example;
import gama.annotations.getter;
import gama.annotations.skill;
import gama.annotations.variable;
import gama.annotations.vars;
import gama.annotations.support.IConcept;
import gama.api.exceptions.GamaRuntimeException;
import gama.api.gaml.types.Cast;
import gama.api.gaml.types.IType;
import gama.api.kernel.agent.IAgent;
import gama.api.kernel.object.AttributeKey;
import gama.api.kernel.object.AttributeSlot;
import gama.api.kernel.object.BoolAttributeKey;
import gama.api.kernel.object.FloatAttributeKey;
import gama.api.kernel.skill.Skill;
import gama.api.runtime.scope.IScope;
import gama.api.types.date.IDate;
import gama.api.types.geometry.IShape;
import gama.api.types.list.IList;
import gama.api.types.matrix.GamaMatrixFactory;
import gama.api.types.matrix.IField;
import gama.api.types.misc.IContainer;

/**
 * The flooding skill: a "fast bathtub" river flood engine (see {@link FloodingEngine}). The river stage is either set
 * by the model or derived from a discharge hydrograph through a power-law (Manning) rating curve. Water spreads from
 * the river bank and from the breaches opened in dykes, limited by hydraulic connectivity and by a flood front
 * travelling at a finite celerity.
 *
 * @author Thành Đô Nguyễn
 */
@doc ("""
		The flooding skill turns an agent (typically the world) into a fast river flood engine working on a DEM field. \
		The flood is a spread-limited, connectivity-constrained, hysteretic level-pool: the water level L = river_stage + \
		datum_offset wets every cell that is hydraulically connected to the river at L and that the flood front (travelling \
		at front_celerity) has reached; cells that get disconnected when the level falls keep their water. Dykes are hard \
		barriers that only let water through the breaches opened with open_breach; buildings are hard barriers that \
		no breach can cut. The stage can be set directly or \
		computed from a discharge hydrograph (set_hydrograph) through a power-law rating curve.""")
@vars ({ @variable (
		name = FloodingSkill.RIVER_STAGE,
		type = IType.FLOAT,
		init = "0.0",
		doc = @doc ("The river stage (m, gauge datum). Computed at each flooding_step from the hydrograph when one is set, otherwise set by the model")),
		@variable (
				name = FloodingSkill.DISCHARGE,
				type = IType.FLOAT,
				init = "0.0",
				doc = @doc ("The current river discharge (m3/s) interpolated from the hydrograph (0 when no hydrograph is set)")),
		@variable (
				name = FloodingSkill.DATUM_OFFSET,
				type = IType.FLOAT,
				init = "0.0",
				doc = @doc ("Gauge zero minus DEM zero (m): the water level used by the engine is river_stage + datum_offset")),
		@variable (
				name = FloodingSkill.RIVER_BASEFLOW,
				type = IType.FLOAT,
				init = "0.0",
				doc = @doc ("Minimum water depth (m) kept in the river cells, so that a sloping channel stays filled")),
		@variable (
				name = FloodingSkill.FRONT_LIMIT,
				type = IType.BOOL,
				init = "true",
				doc = @doc ("Whether the spreading is limited by the flood front. If false, the engine is a pure connected level-pool")),
		@variable (
				name = FloodingSkill.FRONT_CELERITY,
				type = IType.FLOAT,
				init = "0.05",
				doc = @doc ("Speed (m/s) at which the flood front advances from the river bank and from the breaches")),
		@variable (
				name = FloodingSkill.FLOOD_THRESHOLD,
				type = IType.FLOAT,
				init = "0.05",
				doc = @doc ("Depth (m) above the initial water depth from which a cell is counted as flooded")),
		@variable (
				name = FloodingSkill.RATING_EXPONENT,
				type = IType.FLOAT,
				init = "0.6",
				doc = @doc ("Exponent of the rating curve: stage grows like discharge^exponent (0.6 for Manning)")),
		@variable (
				name = FloodingSkill.BASE_STAGE,
				type = IType.FLOAT,
				init = "0.0",
				doc = @doc ("Stage (m) at the lowest discharge of the hydrograph")),
		@variable (
				name = FloodingSkill.PEAK_STAGE,
				type = IType.FLOAT,
				init = "1.0",
				doc = @doc ("Stage (m) at the highest discharge of the hydrograph")),
		@variable (
				name = FloodingSkill.CLAMP_RATING,
				type = IType.BOOL,
				init = "true",
				doc = @doc ("Whether the rating curve is clamped between base_stage and peak_stage. If false, a discharge above the recorded maximum raises the stage above peak_stage (up to stage_cap)")),
		@variable (
				name = FloodingSkill.STAGE_CAP,
				type = IType.FLOAT,
				init = "#infinity",
				doc = @doc ("Hard ceiling (m) on the stage computed from the hydrograph")),
		@variable (
				name = FloodingSkill.WATER_LEVEL,
				type = IType.FLOAT,
				doc = @doc ("Read-only. The water level L = river_stage + datum_offset used at the last step")),
		@variable (
				name = FloodingSkill.FLOODED_AREA,
				type = IType.FLOAT,
				doc = @doc ("Read-only. Area (m2) of the cells flooded above flood_threshold at the last step")),
		@variable (
				name = FloodingSkill.PEAK_FLOODED_AREA,
				type = IType.FLOAT,
				doc = @doc ("Read-only. Largest flooded_area (m2) since the initialization")),
		@variable (
				name = FloodingSkill.FLOOD_VOLUME,
				type = IType.FLOAT,
				doc = @doc ("Read-only. Volume (m3) of water above the initial depth in the flooded cells")),
		@variable (
				name = FloodingSkill.MAX_WATER_DEPTH,
				type = IType.FLOAT,
				doc = @doc ("Read-only. Largest water depth (m) among the cells flooded at the last step (river excluded)")),
		@variable (
				name = FloodingSkill.FLOODABLE_CELLS,
				type = IType.INT,
				doc = @doc ("Read-only. Number of cells the water can reach at some level (through the river bank or an open breach)")),
		@variable (
				name = FloodingSkill.BREACHES_OPEN,
				type = IType.INT,
				doc = @doc ("Read-only. Number of breaches opened so far")),
		@variable (
				name = FloodingSkill.FRONT_REACH,
				type = IType.FLOAT,
				doc = @doc ("Read-only. Distance (m) travelled by the flood front since the initialization (-1 when front_limit is false)")),
		@variable (
				name = FloodingSkill.WATER_DEPTH,
				type = IType.FIELD,
				doc = @doc ("Read-only. Water depth (m) of every cell, river channel included")),
		@variable (
				name = FloodingSkill.FLOOD_DEPTH,
				type = IType.FIELD,
				doc = @doc ("Read-only. Water depth (m) above the initial depth of every cell")),
		@variable (
				name = FloodingSkill.PEAK_DEPTH,
				type = IType.FIELD,
				doc = @doc ("Read-only. Largest water depth (m) reached by every flooded cell")),
		@variable (
				name = FloodingSkill.ARRIVAL_TIME,
				type = IType.FIELD,
				doc = @doc ("Read-only. Hours since the initialization at which every cell was first flooded (-1 if never)")),
		@variable (
				name = FloodingSkill.SPILL_LEVEL,
				type = IType.FIELD,
				doc = @doc ("Read-only. Lowest water level (m) at which every cell connects to the river (no data when unreachable)")),
		@variable (
				name = FloodingSkill.FRONT_ARRIVAL,
				type = IType.FIELD,
				doc = @doc ("Read-only. Seconds since the initialization at which the flood front reaches every cell (no data when unreachable)")),
		@variable (
				name = FloodingSkill.DEPTH_RASTER,
				type = IType.FIELD,
				doc = @doc ("Read-only. Raster ready to be saved as a GeoTIFF: channel depth on river cells, water depth on flooded cells, 0 on dry cells and -9999 on no-data cells")) })
@skill (
		name = FloodingSkill.SKILL_NAME,
		concept = { IConcept.SKILL, IConcept.HYDROLOGY, IConcept.DEM, IConcept.RASTER })
public class FloodingSkill extends Skill {

	/** The skill name. */
	public static final String SKILL_NAME = "flooding";

	/** The parameters. */
	public static final String RIVER_STAGE = "river_stage";
	public static final String DISCHARGE = "discharge";
	public static final String DATUM_OFFSET = "datum_offset";
	public static final String RIVER_BASEFLOW = "river_baseflow";
	public static final String FRONT_LIMIT = "front_limit";
	public static final String FRONT_CELERITY = "front_celerity";
	public static final String FLOOD_THRESHOLD = "flood_threshold";
	public static final String RATING_EXPONENT = "rating_exponent";
	public static final String BASE_STAGE = "base_stage";
	public static final String PEAK_STAGE = "peak_stage";
	public static final String CLAMP_RATING = "clamp_rating";
	public static final String STAGE_CAP = "stage_cap";

	/** The read-only indicators. */
	public static final String WATER_LEVEL = "water_level";
	public static final String FLOODED_AREA = "flooded_area";
	public static final String PEAK_FLOODED_AREA = "peak_flooded_area";
	public static final String FLOOD_VOLUME = "flood_volume";
	public static final String MAX_WATER_DEPTH = "max_water_depth";
	public static final String FLOODABLE_CELLS = "floodable_cells";
	public static final String BREACHES_OPEN = "breaches_open";
	public static final String FRONT_REACH = "front_reach";

	/** The read-only fields. */
	public static final String WATER_DEPTH = "water_depth";
	public static final String FLOOD_DEPTH = "flood_depth";
	public static final String PEAK_DEPTH = "peak_depth";
	public static final String ARRIVAL_TIME = "arrival_time";
	public static final String SPILL_LEVEL = "spill_level";
	public static final String FRONT_ARRIVAL = "front_arrival";
	public static final String DEPTH_RASTER = "depth_raster";

	/** The hidden attributes holding the engine and the hydrograph of each agent. */
	private static final String STATE = "%%flooding_state%%";
	private static final String HYDROGRAPH = "%%flooding_hydrograph%%";

	/** Typed key of {@code river_stage}. */
	@attribute_key (RIVER_STAGE) public static final FloatAttributeKey RIVER_STAGE_KEY =
			new FloatAttributeKey(RIVER_STAGE);

	/** Typed key of {@code discharge}. */
	@attribute_key (DISCHARGE) public static final FloatAttributeKey DISCHARGE_KEY = new FloatAttributeKey(DISCHARGE);

	/** Typed key of {@code datum_offset}. */
	@attribute_key (DATUM_OFFSET) public static final FloatAttributeKey DATUM_OFFSET_KEY =
			new FloatAttributeKey(DATUM_OFFSET);

	/** Typed key of {@code river_baseflow}. */
	@attribute_key (RIVER_BASEFLOW) public static final FloatAttributeKey RIVER_BASEFLOW_KEY =
			new FloatAttributeKey(RIVER_BASEFLOW);

	/** Typed key of {@code front_celerity}. */
	@attribute_key (FRONT_CELERITY) public static final FloatAttributeKey FRONT_CELERITY_KEY =
			new FloatAttributeKey(FRONT_CELERITY);

	/** Typed key of {@code flood_threshold}. */
	@attribute_key (FLOOD_THRESHOLD) public static final FloatAttributeKey FLOOD_THRESHOLD_KEY =
			new FloatAttributeKey(FLOOD_THRESHOLD);

	/** Typed key of {@code rating_exponent}. */
	@attribute_key (RATING_EXPONENT) public static final FloatAttributeKey RATING_EXPONENT_KEY =
			new FloatAttributeKey(RATING_EXPONENT);

	/** Typed key of {@code base_stage}. */
	@attribute_key (BASE_STAGE) public static final FloatAttributeKey BASE_STAGE_KEY =
			new FloatAttributeKey(BASE_STAGE);

	/** Typed key of {@code peak_stage}. */
	@attribute_key (PEAK_STAGE) public static final FloatAttributeKey PEAK_STAGE_KEY =
			new FloatAttributeKey(PEAK_STAGE);

	/** Typed key of {@code stage_cap}. */
	@attribute_key (STAGE_CAP) public static final FloatAttributeKey STAGE_CAP_KEY = new FloatAttributeKey(STAGE_CAP);

	/** Typed key of {@code front_limit}. */
	@attribute_key (FRONT_LIMIT) public static final BoolAttributeKey FRONT_LIMIT_KEY =
			new BoolAttributeKey(FRONT_LIMIT);

	/** Typed key of {@code clamp_rating}. */
	@attribute_key (CLAMP_RATING) public static final BoolAttributeKey CLAMP_RATING_KEY =
			new BoolAttributeKey(CLAMP_RATING);

	/** Hidden key of the internal attribute {@code %%flooding_state%%}. */
	@attribute_key (
			value = STATE,
			hidden = true) public static final AttributeKey<State> STATE_KEY = new AttributeKey<>(STATE, true);

	/** Hidden key of the internal attribute {@code %%flooding_hydrograph%%}. */
	@attribute_key (
			value = HYDROGRAPH,
			hidden = true) public static final AttributeKey<Hydrograph> HYDROGRAPH_KEY =
					new AttributeKey<>(HYDROGRAPH, true);

	private final AttributeSlot<Double> riverStageSlot = attributeSlot(RIVER_STAGE_KEY);
	private final AttributeSlot<Double> dischargeSlot = attributeSlot(DISCHARGE_KEY);
	private final AttributeSlot<Double> datumOffsetSlot = attributeSlot(DATUM_OFFSET_KEY);
	private final AttributeSlot<Double> riverBaseflowSlot = attributeSlot(RIVER_BASEFLOW_KEY);
	private final AttributeSlot<Double> frontCeleritySlot = attributeSlot(FRONT_CELERITY_KEY);
	private final AttributeSlot<Double> floodThresholdSlot = attributeSlot(FLOOD_THRESHOLD_KEY);
	private final AttributeSlot<Double> ratingExponentSlot = attributeSlot(RATING_EXPONENT_KEY);
	private final AttributeSlot<Double> baseStageSlot = attributeSlot(BASE_STAGE_KEY);
	private final AttributeSlot<Double> peakStageSlot = attributeSlot(PEAK_STAGE_KEY);
	private final AttributeSlot<Double> stageCapSlot = attributeSlot(STAGE_CAP_KEY);
	private final AttributeSlot<Boolean> frontLimitSlot = attributeSlot(FRONT_LIMIT_KEY);
	private final AttributeSlot<Boolean> clampRatingSlot = attributeSlot(CLAMP_RATING_KEY);
	private final AttributeSlot<State> stateSlot = attributeSlot(STATE_KEY);
	private final AttributeSlot<Hydrograph> hydrographSlot = attributeSlot(HYDROGRAPH_KEY);

	/**
	 * The engine of an agent and the fields wrapping its arrays (no copy: they always show the current values).
	 */
	static final class State {

		/** The engine. */
		final FloodingEngine engine;

		/** The simulation time (s) at which the engine was initialized. */
		final double startTime;

		/** The fields. */
		final IField waterDepth, floodDepth, peakDepth, arrivalTime, spillLevel, frontArrival, depthRaster;

		/**
		 * Instantiates a new state.
		 */
		State(final IScope scope, final FloodingEngine e, final double startTime) {
			this.engine = e;
			this.startTime = startTime;
			waterDepth = wrap(scope, e, e.h, IField.NO_NO_DATA);
			floodDepth = wrap(scope, e, e.floodDepth, IField.NO_NO_DATA);
			peakDepth = wrap(scope, e, e.peakDepth, IField.NO_NO_DATA);
			arrivalTime = wrap(scope, e, e.arrivalHours, IField.NO_NO_DATA);
			spillLevel = wrap(scope, e, e.spill, FloodingEngine.UNREACHABLE);
			frontArrival = wrap(scope, e, e.frontArrival, FloodingEngine.UNREACHABLE);
			depthRaster = wrap(scope, e, e.depthRaster, FloodingEngine.RASTER_NO_DATA);
		}

		/**
		 * Wraps an array of the engine in a field.
		 */
		private static IField wrap(final IScope scope, final FloodingEngine e, final double[] data,
				final double noData) {
			return GamaMatrixFactory.createField(scope, e.cols, e.rows, data, noData);
		}
	}

	/**
	 * A discharge time series, with times in seconds since the starting date of the simulation.
	 */
	static final class Hydrograph {

		/** The times and discharges, sorted by time. */
		final double[] times, values;

		/** The extreme discharges. */
		final double min, max;

		/**
		 * Instantiates a new hydrograph.
		 */
		Hydrograph(final double[] times, final double[] values) {
			this.times = times;
			this.values = values;
			min = Arrays.stream(values).min().orElse(0);
			max = Arrays.stream(values).max().orElse(0);
		}

		/**
		 * Linear interpolation of the discharge, held constant outside of the series.
		 */
		double at(final double t) {
			final int last = times.length - 1;
			if (t <= times[0]) return values[0];
			if (t >= times[last]) return values[last];
			for (int i = 1; i <= last; i++) {
				if (t <= times[i]) {
					final double f = (t - times[i - 1]) / Math.max(1, times[i] - times[i - 1]);
					return values[i - 1] + f * (values[i] - values[i - 1]);
				}
			}
			return values[last];
		}
	}

	// ============================================================== actions

	/**
	 * Builds the flood engine.
	 *
	 * @param scope
	 *            the scope
	 * @return true
	 */
	@action (
			name = "initialize_flooding",
			args = { @arg (
					name = "dem",
					type = IType.FIELD,
					optional = false,
					doc = @doc ("The digital elevation model (m), covering the whole world (use 'geometry shape <- envelope(dem_file)')")),
					@arg (
							name = "rivers",
							type = IType.NONE,
							optional = false,
							doc = @doc ("The river: a geometry, an agent, or a container of geometries or agents (e.g. a shape file or a species). Its cells are held at the water level")),
					@arg (
							name = "dykes",
							type = IType.NONE,
							optional = true,
							doc = @doc ("The dykes, given like the rivers. Their cells are hard barriers until a breach is opened")),
					@arg (
							name = "buildings",
							type = IType.NONE,
							optional = true,
							doc = @doc ("The buildings, given like the rivers. Their cells are hard barriers that no breach can cut (river cells excepted)")),
					@arg (
							name = "lakes",
							type = IType.NONE,
							optional = true,
							doc = @doc ("The lakes or ponds, given like the rivers. Their cells start with lake_depth of standing water")),
					@arg (
							name = "lake_depth",
							type = IType.FLOAT,
							optional = true,
							doc = @doc ("Initial depth (m) of the lakes (default: 0.5)")) },
			doc = @doc (
					value = "Builds the flood engine on the DEM: fills single-cell pits, rasterizes the river, the dykes, the buildings and the lakes, and computes the connectivity and flood-front fields. Must be called before flooding_step.",
					returns = "true",
					examples = { @example (
							value = "do initialize_flooding dem: field(dem_file) rivers: river_file dykes: dyke buildings: building;",
							isExecutable = false) }))
	public Boolean initializeFlooding(final IScope scope) throws GamaRuntimeException {
		final IAgent agent = getCurrentAgent(scope);
		final IField dem = (IField) scope.getArg("dem", IType.FIELD);
		if (dem == null) throw GamaRuntimeException.error("initialize_flooding: the DEM is nil", scope);
		final int cols = dem.getCols(scope);
		final int rows = dem.getRows(scope);
		final Envelope world = scope.getSimulation().getGeometry().getInnerGeometry().getEnvelopeInternal();
		final FloodingEngine engine = new FloodingEngine(cols, rows, dem.getMatrix(), dem.getNoData(scope),
				world.getMinX(), world.getMinY(), world.getWidth() / cols, world.getHeight() / rows);
		for (final Geometry g : geometries(scope, scope.getArg("dykes", IType.NONE))) { engine.addDyke(g); }
		for (final Geometry g : geometries(scope, scope.getArg("rivers", IType.NONE))) { engine.addRiver(g); }
		for (final Geometry g : geometries(scope, scope.getArg("buildings", IType.NONE))) { engine.addBuilding(g); }
		final double lakeDepth = scope.hasArg("lake_depth") ? scope.getFloatArg("lake_depth") : 0.5;
		for (final Geometry g : geometries(scope, scope.getArg("lakes", IType.NONE))) { engine.addLake(g, lakeDepth); }
		engine.finishSetup();
		engine.computeFields(frontCeleritySlot.getFloat(agent));
		final State state = new State(scope, engine, scope.getClock().getTimeElapsedInSeconds());
		stateSlot.set(agent, state);
		engine.applyRiverLevel(updateStage(scope, agent) + datumOffsetSlot.getFloat(agent),
				riverBaseflowSlot.getFloat(agent));
		return true;
	}

	/**
	 * Sets the hydrograph.
	 *
	 * @param scope
	 *            the scope
	 * @return true
	 */
	@action (
			name = "set_hydrograph",
			args = { @arg (
					name = "dates",
					type = IType.LIST,
					optional = false,
					doc = @doc ("The dates of the discharge records")),
					@arg (
							name = "discharges",
							type = IType.LIST,
							optional = false,
							doc = @doc ("The discharges (m3/s), one per date")) },
			doc = @doc (
					value = "Sets the discharge time series that drives the river stage: from now on, at each flooding_step, the discharge is interpolated in time and turned into a stage by the rating curve (anchored on base_stage at the lowest discharge and peak_stage at the highest one). Empty lists remove the hydrograph, the stage is then set by the model.",
					returns = "true",
					examples = { @example (
							value = "do set_hydrograph dates: q_dates discharges: q_values;",
							isExecutable = false) }))
	public Boolean setHydrograph(final IScope scope) throws GamaRuntimeException {
		final IAgent agent = getCurrentAgent(scope);
		final IList<Object> dates = scope.getListArg("dates");
		final IList<Object> discharges = scope.getListArg("discharges");
		final int size = dates == null ? 0 : dates.size();
		if (size != (discharges == null ? 0 : discharges.size())) throw GamaRuntimeException
				.error("set_hydrograph: 'dates' and 'discharges' must have the same length", scope);
		if (size == 0) {
			hydrographSlot.set(agent, null);
			dischargeSlot.setFloat(agent, 0d);
			return true;
		}
		final IDate start = scope.getClock().getStartingDate();
		final double[][] records = new double[size][];
		for (int i = 0; i < size; i++) {
			if (!(dates.get(i) instanceof IDate d)) throw GamaRuntimeException
					.error("set_hydrograph: 'dates' must only contain dates, found " + dates.get(i), scope);
			records[i] =
					new double[] { start.until(d, ChronoUnit.MILLIS) / 1000d, Cast.asFloat(scope, discharges.get(i)) };
		}
		Arrays.sort(records, (a, b) -> Double.compare(a[0], b[0]));
		final double[] times = new double[size], values = new double[size];
		for (int i = 0; i < size; i++) {
			times[i] = records[i][0];
			values[i] = records[i][1];
		}
		hydrographSlot.set(agent, new Hydrograph(times, values));
		final double stage = updateStage(scope, agent);
		final State state = stateSlot.get(agent);
		if (state != null) {
			state.engine.applyRiverLevel(stage + datumOffsetSlot.getFloat(agent), riverBaseflowSlot.getFloat(agent));
		}
		return true;
	}

	/**
	 * Opens a breach.
	 *
	 * @param scope
	 *            the scope
	 * @return the number of cells cut
	 */
	@action (
			name = "open_breach",
			args = { @arg (
					name = "dyke",
					type = IType.GEOMETRY,
					optional = false,
					doc = @doc ("The dyke (or the part of a dyke) that breaks")),
					@arg (
							name = "search_radius",
							type = IType.FLOAT,
							optional = true,
							doc = @doc ("Radius (m) around the dyke in which the lowest protected-side ground is searched (default: 300)")),
					@arg (
							name = "freeboard",
							type = IType.FLOAT,
							optional = true,
							doc = @doc ("Height (m) of the breach invert above that ground (default: 0.2)")),
					@arg (
							name = "floor_min",
							type = IType.FLOAT,
							optional = true,
							doc = @doc ("The invert is never lower than this level (m) (default: 2.0)")),
					@arg (
							name = "cut_halfwidth",
							type = IType.FLOAT,
							optional = true,
							doc = @doc ("Half-width (m) of the corridor cut through the embankment around the dyke (default: 60)")) },
			doc = @doc (
					value = "Opens a breach: a corridor is cut through the dyke down to an invert just above the lowest ground around it. The buildings in the corridor stay intact. Water can cross the corridor from now on; the fields are recomputed at the next flooding_step.",
					returns = "the number of cells cut",
					examples = { @example (
							value = "int cut <- open_breach(dyke: shape, cut_halfwidth: 60.0);",
							isExecutable = false) }))
	public Integer openBreach(final IScope scope) throws GamaRuntimeException {
		final State state = state(scope);
		final IShape dyke = (IShape) scope.getArg("dyke", IType.GEOMETRY);
		if (dyke == null) return 0;
		return state.engine.openBreach(dyke.getInnerGeometry(), floatArg(scope, "search_radius", 300),
				floatArg(scope, "freeboard", 0.2), floatArg(scope, "floor_min", 2.0),
				floatArg(scope, "cut_halfwidth", 60), elapsed(scope, state));
	}

	/**
	 * Executes one step of the flood.
	 *
	 * @param scope
	 *            the scope
	 * @return true
	 */
	@action (
			name = "flooding_step",
			doc = @doc (
					value = "Executes one step of the flood: updates the stage from the hydrograph (if any), recomputes the fields if a breach opened or front_celerity changed, holds the river at the water level, wets the connected cells reached by the front and updates the indicators.",
					returns = "true",
					examples = { @example (
							value = "reflex flood { do flooding_step; }",
							isExecutable = false) }))
	public Boolean floodingStep(final IScope scope) throws GamaRuntimeException {
		final IAgent agent = getCurrentAgent(scope);
		final State state = state(scope);
		final double stage = updateStage(scope, agent);
		state.engine.step(stage + datumOffsetSlot.getFloat(agent), elapsed(scope, state),
				frontLimitSlot.getBool(agent), frontCeleritySlot.getFloat(agent), riverBaseflowSlot.getFloat(agent),
				floodThresholdSlot.getFloat(agent));
		return true;
	}

	// ============================================================== getters

	/** Gets the water level. */
	@getter (WATER_LEVEL)
	public Double getWaterLevel(final IAgent agent) {
		final State s = state(agent);
		return s == null ? 0d : s.engine.waterLevel;
	}

	/** Gets the flooded area. */
	@getter (FLOODED_AREA)
	public Double getFloodedArea(final IAgent agent) {
		final State s = state(agent);
		return s == null ? 0d : s.engine.floodedArea;
	}

	/** Gets the peak flooded area. */
	@getter (PEAK_FLOODED_AREA)
	public Double getPeakFloodedArea(final IAgent agent) {
		final State s = state(agent);
		return s == null ? 0d : s.engine.peakFloodedArea;
	}

	/** Gets the flood volume. */
	@getter (FLOOD_VOLUME)
	public Double getFloodVolume(final IAgent agent) {
		final State s = state(agent);
		return s == null ? 0d : s.engine.floodVolume;
	}

	/** Gets the largest water depth of the flooded cells. */
	@getter (MAX_WATER_DEPTH)
	public Double getMaxWaterDepth(final IAgent agent) {
		final State s = state(agent);
		return s == null ? 0d : s.engine.maxDepth;
	}

	/** Gets the number of floodable cells. */
	@getter (FLOODABLE_CELLS)
	public Integer getFloodableCells(final IAgent agent) {
		final State s = state(agent);
		return s == null ? 0 : s.engine.floodable.length;
	}

	/** Gets the number of breaches open. */
	@getter (BREACHES_OPEN)
	public Integer getBreachesOpen(final IAgent agent) {
		final State s = state(agent);
		return s == null ? 0 : s.engine.breachesOpen;
	}

	/** Gets the front reach. */
	@getter (FRONT_REACH)
	public Double getFrontReach(final IAgent agent) {
		final State s = state(agent);
		return s == null ? -1d : s.engine.frontReach;
	}

	/** Gets the water depth. */
	@getter (WATER_DEPTH)
	public IField getWaterDepth(final IAgent agent) {
		final State s = state(agent);
		return s == null ? null : s.waterDepth;
	}

	/** Gets the flood depth. */
	@getter (FLOOD_DEPTH)
	public IField getFloodDepth(final IAgent agent) {
		final State s = state(agent);
		if (s == null) return null;
		s.engine.floodDepth();
		return s.floodDepth;
	}

	/** Gets the peak depth. */
	@getter (PEAK_DEPTH)
	public IField getPeakDepth(final IAgent agent) {
		final State s = state(agent);
		return s == null ? null : s.peakDepth;
	}

	/** Gets the arrival time. */
	@getter (ARRIVAL_TIME)
	public IField getArrivalTime(final IAgent agent) {
		final State s = state(agent);
		return s == null ? null : s.arrivalTime;
	}

	/** Gets the spill level. */
	@getter (SPILL_LEVEL)
	public IField getSpillLevel(final IAgent agent) {
		final State s = state(agent);
		return s == null ? null : s.spillLevel;
	}

	/** Gets the front arrival. */
	@getter (FRONT_ARRIVAL)
	public IField getFrontArrival(final IAgent agent) {
		final State s = state(agent);
		return s == null ? null : s.frontArrival;
	}

	/** Gets the depth raster. */
	@getter (DEPTH_RASTER)
	public IField getDepthRaster(final IAgent agent) {
		final State s = state(agent);
		if (s == null) return null;
		s.engine.depthRaster();
		return s.depthRaster;
	}

	// ============================================================== helpers

	/**
	 * Returns the state of the agent, or null if the engine has not been initialized.
	 */
	private State state(final IAgent agent) {
		return agent == null ? null : stateSlot.get(agent);
	}

	/**
	 * Returns the state of the current agent, failing if the engine has not been initialized.
	 */
	private State state(final IScope scope) {
		final State s = state(getCurrentAgent(scope));
		if (s == null) throw GamaRuntimeException
				.error("The flooding engine is not initialized: call initialize_flooding first", scope);
		return s;
	}

	/**
	 * Seconds elapsed since the initialization of the engine.
	 */
	private static double elapsed(final IScope scope, final State state) {
		return scope.getClock().getTimeElapsedInSeconds() - state.startTime;
	}

	/**
	 * Updates the discharge and the stage from the hydrograph, if any, and returns the stage.
	 */
	private double updateStage(final IScope scope, final IAgent agent) {
		final Hydrograph hydrograph = hydrographSlot.get(agent);
		if (hydrograph == null) return riverStageSlot.getFloat(agent);
		final double q = hydrograph.at(scope.getClock().getTimeElapsedInSeconds());
		final double e = ratingExponentSlot.getFloat(agent);
		final double qMin = Math.pow(hydrograph.min, e);
		double f = (Math.pow(q, e) - qMin) / Math.max(1e-6, Math.pow(hydrograph.max, e) - qMin);
		f = Math.max(0, f);
		if (clampRatingSlot.getBool(agent)) { f = Math.min(1, f); }
		final double base = baseStageSlot.getFloat(agent);
		final double stage =
				Math.min(stageCapSlot.getFloat(agent), base + (peakStageSlot.getFloat(agent) - base) * f);
		dischargeSlot.setFloat(agent, q);
		riverStageSlot.setFloat(agent, stage);
		return stage;
	}

	/**
	 * Reads an optional float argument.
	 */
	private static double floatArg(final IScope scope, final String name, final double defaultValue) {
		return scope.hasArg(name) ? scope.getFloatArg(name) : defaultValue;
	}

	/**
	 * Collects the JTS geometries of a geometry, an agent or a container of them.
	 */
	private static List<Geometry> geometries(final IScope scope, final Object value) {
		final List<Geometry> result = new ArrayList<>();
		if (value instanceof IShape shape) {
			if (shape.getInnerGeometry() != null) { result.add(shape.getInnerGeometry()); }
		} else if (value instanceof IContainer<?, ?> container) {
			for (final Object o : container.iterable(scope)) { result.addAll(geometries(scope, o)); }
		}
		return result;
	}
}
