/*******************************************************************************************************
 *
 * GamaSpatialMatrix.java, in gama.core, is part of the source code of the GAMA modeling and simulation platform
 * (v.2025-03).
 *
 * (c) 2007-2026 UMI 209 UMMISCO IRD/SU & Partners (IRIT, MIAT, ESPACE-DEV, CTU)
 *
 * Visit https://github.com/gama-platform/gama for license information and contacts.
 *
 ********************************************************************************************************/
package gama.core.topology.grid;

import static java.lang.Math.max;
import static java.lang.Math.min;

import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collection;
import java.util.Collections;
import java.util.HashMap;
import java.util.HashSet;
import java.util.Hashtable;
import java.util.Iterator;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.PriorityQueue;
import java.util.Queue;
import java.util.Set;

import org.geotools.api.referencing.ReferenceIdentifier;
import org.locationtech.jts.geom.Coordinate;
import org.locationtech.jts.geom.Geometry;
import org.locationtech.jts.operation.distance.DistanceOp;

import com.google.common.collect.Ordering;

import gama.annotations.constants.IKeyword;
import gama.api.GAMA;
import gama.api.exceptions.GamaRuntimeException;
import gama.api.gaml.expressions.IExpression;
import gama.api.gaml.types.Cast;
import gama.api.gaml.types.IType;
import gama.api.gaml.types.Types;
import gama.api.kernel.agent.IAgent;
import gama.api.kernel.agent.IPopulation;
import gama.api.kernel.species.ISpecies;
import gama.api.kernel.topology.ICoordinateReferenceSystem;
import gama.api.kernel.topology.IGrid;
import gama.api.kernel.topology.IGridColumnStorage;
import gama.api.kernel.topology.INeighborhood;
import gama.api.kernel.topology.IProjection;
import gama.api.runtime.scope.IScope;
import gama.api.types.geometry.GamaPointFactory;
import gama.api.types.geometry.GamaShapeFactory;
import gama.api.types.geometry.IPoint;
import gama.api.types.geometry.IShape;
import gama.api.types.graph.GamaPathFactory;
import gama.api.types.graph.IPath;
import gama.api.types.list.GamaListFactory;
import gama.api.types.list.IList;
import gama.api.types.map.GamaMapFactory;
import gama.api.types.matrix.GamaMatrixFactory;
import gama.api.types.matrix.IMatrix;
import gama.api.types.misc.IContainer;
import gama.api.types.topology.ITopology;
import gama.api.ui.TaskProgress;
import gama.api.utils.collections.Collector;
import gama.api.utils.collections.ICollector;
import gama.api.utils.geometry.GamaEnvelopeFactory;
import gama.api.utils.geometry.GeometryUtils;
import gama.api.utils.geometry.IEnvelope;
import gama.api.utils.interfaces.IAgentFilter;
import gama.api.utils.json.IJson;
import gama.api.utils.json.IJsonValue;
import gama.api.utils.random.IRandom;
import gama.core.geometry.GamaProxyGeometry;
import gama.core.util.file.GamaGridFile;
import gama.core.util.matrix.GamaMatrix;
import gama.gaml.operators.Maths;
import gama.gaml.operators.spatial.SpatialOperators;
import gama.gaml.operators.spatial.SpatialTransformations;
import one.util.streamex.StreamEx;

/**
 * This matrix contains geometries and can serve to organize the agents of a population as a grid in the environment, or
 * as a support for grid topologies
 */
@SuppressWarnings ({ "unchecked", "rawtypes" })
public class GamaSpatialMatrix extends GamaMatrix<IShape> implements IGrid {

	/** Number of cells above which a warning is emitted when a grid is built from a file */
	private static final int LARGE_GRID_WARNING_THRESHOLD = 10_000_000;

	/** Rough lower bound of the memory used by each cell agent with SoA attributes and lazy geometry, in bytes. */
	private static final long BYTES_PER_AGENT = 112;

	/** Rough lower bound of the memory used by the shape of each cell when eagerly materialized, in bytes. */
	private static final long BYTES_PER_INDIVIDUAL_SHAPE = 0, BYTES_PER_PROXY_SHAPE = 0;

	/**
	 * Estimates (as a lower bound) the memory needed to create a grid of agents and fails fast, with an explanatory
	 * message, if it cannot fit in the memory available to GAMA, instead of exhausting it (which leaves the platform
	 * in an unstable state). Emits a warning if it only exceeds the memory currently free.
	 */
	private static void checkMemory(final IScope scope, final String name, final long size, final boolean indiv,
			final int nbBands) {
		final long perCell = BYTES_PER_AGENT + (indiv ? BYTES_PER_INDIVIDUAL_SHAPE : BYTES_PER_PROXY_SHAPE) + 16
				+ 16L * Math.max(1, nbBands) + (nbBands > 1 ? 64L + 24L * nbBands : 0);
		final long needed = size * perCell;
		final Runtime rt = Runtime.getRuntime();
		final long max = rt.maxMemory();
		final long free = max - (rt.totalMemory() - rt.freeMemory());
		if (needed <= free) return;
		final String advice = " Consider using a field instead of a grid if the cells do not need to be agents (e.g. "
				+ "field f <- field(" + name + ");)" + (indiv ? ", setting 'use_individual_shapes: false' on the grid"
						: "")
				+ ", reducing the resolution of the file (e.g. with QGIS or gdalwarp) or increasing the memory "
				+ "allocated to GAMA in the preferences.";
		final String msg = "The grid built from " + name + " contains " + size + " cells, which requires at least "
				+ toGB(needed) + " of memory, while ";
		if (needed > max) throw GamaRuntimeException.error(msg + "GAMA can use at most " + toGB(max) + "." + advice,
				scope);
		GAMA.reportError(scope, GamaRuntimeException.warning(
				msg + "only " + toGB(free) + " are currently free. GAMA may run out of memory." + advice, scope),
				false);
	}

	/**
	 * Formats a number of bytes in GB
	 */
	private static String toGB(final long bytes) {
		return String.format("%.1f GB", bytes / (1024d * 1024 * 1024));
	}

	/** The geometry of host. */

	public final boolean useIndividualShapes;

	/** The environment frame. */
	public final IShape environmentFrame;

	/** The use neighbors cache. */
	public boolean useNeighborsCache = false;

	/** The optimizer. */
	public String optimizer = "A*"; // possible value: ["BF","Dijkstra", "A*"]

	/** The bounds. */
	final IEnvelope bounds;

	/** The precision. */
	final double precision;

	/** The matrix. */
	protected IShape[] matrix;

	/** The cell height. */
	double cellWidth, cellHeight;

	/** The support image pixels. */
	public int[] supportImagePixels;

	/** The grid value. */
	public double[] gridValue;

	/** The nb bands. */
	public int nbBands = 1;

	/** The bands. */
	public List<IList<Double>> bands = null;

	/** The uses VN. */
	protected Boolean usesVN = null;

	/** The is torus. */
	protected Boolean isTorus = null;

	/** The is hexagon. */
	protected Boolean isHexagon = null;

	/** The is horizontal orientation. */
	protected Boolean isHorizontalOrientation = null;

	/** The neighborhood (lazily initialized via {@link #getNeighborhood()}). */
	public volatile INeighborhood neighborhood;

	/** The actual number of cells. */
	int actualNumberOfCells;

	/** The last cell. */
	int firstCell, lastCell;

	/** The cell species. */
	// UnmodifiableIterator<? extends IShape> iterator = null;
	private ISpecies cellSpecies;
	// private IAgentFilter cellFilter;

	/** The hex agent location to loc correspondance */
	Map<IPoint, IPoint> hexAgentToLoc = null;

	/** The reference shape. */
	final IShape referenceShape;

	/**
	 * True when this grid covers a rectangular environment without partial/hex cells, allowing cell shapes to be
	 * computed analytically on {@link SoaGridAgent} and materialized lazily only when explicitly requested.
	 */
	private boolean lazyRectangularCells;

	/** Structure-of-Arrays column store backing cell attributes when populated by {@link GridPopulation}. */
	private volatile IGridColumnStorage columnStorage;

	@Override
	public IGridColumnStorage getColumnStorage() { return columnStorage; }

	@Override
	public void setColumnStorage(final IGridColumnStorage storage) { this.columnStorage = storage; }

	/** Returns {@code true} when rectangular cell shapes are deferred for lazy analytical evaluation. */
	boolean isLazyRectangularCells() { return lazyRectangularCells; }

	@Override
	public void dispose() {
		if (neighborhood != null) { neighborhood.clear(); }
		neighborhood = null;
		gridValue = null;
		if (columnStorage != null) {
			columnStorage.clearAll();
			columnStorage = null;
		}
		_clear();
		matrix = null;
		cellSpecies = null;
	}

	/**
	 * Instantiates a new gama spatial matrix.
	 *
	 * @param scope
	 *            the scope
	 * @param environment
	 *            the environment
	 * @param cols
	 *            the cols
	 * @param rows
	 *            the rows
	 * @param isTorus
	 *            the is torus
	 * @param usesVN
	 *            the uses VN
	 * @param indiv
	 *            the indiv
	 * @param useNeighborsCache
	 *            the use neighbors cache
	 * @param optimizer
	 *            the optimizer
	 * @throws GamaRuntimeException
	 *             the gama runtime exception
	 */
	public GamaSpatialMatrix(final IScope scope, final IShape environment, final Integer cols, final Integer rows,
			final boolean isTorus, final boolean usesVN, final boolean indiv, final boolean useNeighborsCache,
			final String optimizer) throws GamaRuntimeException {
		super(cols, rows, Types.GEOMETRY);
		environmentFrame = environment.getGeometry();
		bounds = environmentFrame.getEnvelope();
		cellWidth = bounds.getWidth() / cols;
		cellHeight = bounds.getHeight() / rows;
		precision = bounds.getWidth() / 1000;
		final int size = numRows * numCols;
		createMatrix(size);
		// image = ImageUtils.createCompatibleImage(cols, rows);
		supportImagePixels = new int[size];
		this.isTorus = isTorus;
		this.usesVN = usesVN;
		actualNumberOfCells = 0;
		referenceShape = GamaShapeFactory.buildRectangle(cellWidth, cellHeight, GamaPointFactory.create(0, 0));
		firstCell = -1;
		lastCell = -1;
		this.isHexagon = false;
		useIndividualShapes = indiv;
		this.useNeighborsCache = useNeighborsCache;
		createCells(scope, false);
		this.optimizer = optimizer;
	}

	/**
	 * Instantiates a new gama spatial matrix.
	 *
	 * @param scope
	 *            the scope
	 * @param gfile
	 *            the gfile
	 * @param isTorus
	 *            the is torus
	 * @param usesVN
	 *            the uses VN
	 * @param indiv
	 *            the indiv
	 * @param useNeighborsCache
	 *            the use neighbors cache
	 * @param optimizer
	 *            the optimizer
	 * @throws GamaRuntimeException
	 *             the gama runtime exception
	 */
	public GamaSpatialMatrix(final IScope scope, final GamaGridFile gfile, final boolean isTorus, final boolean usesVN,
			final boolean indiv, final boolean useNeighborsCache, final String optimizer) throws GamaRuntimeException {
		super(100, 100, Types.GEOMETRY);
		// DEBUG.OUT("GamaSpatialMatrix.GamaSpatialMatrix create
		// new");
		numRows = gfile.getRows(scope);
		numCols = gfile.getCols(scope);

		environmentFrame = scope.getSimulation().getGeometry();
		// environmentFrame = gfile.getGeometry(scope);
		bounds = environmentFrame.getEnvelope();
		cellWidth = bounds.getWidth() / numCols;
		cellHeight = bounds.getHeight() / numRows;
		precision = bounds.getWidth() / 1000;
		final int size = gfile.length(scope);
		if (size > LARGE_GRID_WARNING_THRESHOLD) {
			GAMA.reportError(scope, GamaRuntimeException.warning("The grid built from " + gfile.getName(scope)
					+ " contains " + numCols + "x" + numRows + " cells, each of them being an agent. This requires a "
					+ "large amount of memory. If the cells do not need to be agents, consider using a field instead "
					+ "(e.g. field f <- field(" + gfile.getName(scope) + ");)", scope), false);
		}
		checkMemory(scope, gfile.getName(scope), size, indiv, gfile.getBandsNumber(scope));
		createMatrix(size);
		supportImagePixels = new int[size];
		referenceShape = GamaShapeFactory.buildRectangle(cellWidth, cellHeight, GamaPointFactory.create(0, 0));
		this.isTorus = isTorus;
		this.usesVN = usesVN;
		useIndividualShapes = indiv;
		this.isHexagon = false;
		this.useNeighborsCache = useNeighborsCache;
		this.optimizer = optimizer;
		// getFieldData() already returns a copy of the data of the file
		gridValue = gfile.getFieldData(scope);
		this.nbBands = gfile.getBandsNumber(scope);
		if (nbBands > 1) {
			// Each band is retrieved (and copied) only once
			final double[][] bandValues = new double[nbBands][];
			bandValues[0] = gridValue;
			for (int b = 1; b < nbBands; b++) { bandValues[b] = gfile.getBand(scope, b); }
			bands = new ArrayList<>(size);
			for (int i = 0; i < size; i++) {
				IList<Double> bb = GamaListFactory.create(Types.FLOAT);
				for (int b = 0; b < nbBands; b++) { bb.add(bandValues[b][i]); }
				bands.add(bb);
			}
		}

		actualNumberOfCells = 0;
		firstCell = -1;
		lastCell = -1;
		createCells(scope, false);
	}

	/**
	 * Instantiates a new gama spatial matrix.
	 *
	 * @param scope
	 *            the scope
	 * @param gfiles
	 *            the gfiles
	 * @param isTorus
	 *            the is torus
	 * @param usesVN
	 *            the uses VN
	 * @param indiv
	 *            the indiv
	 * @param useNeighborsCache
	 *            the use neighbors cache
	 * @param optimizer
	 *            the optimizer
	 * @throws GamaRuntimeException
	 *             the gama runtime exception
	 */
	public GamaSpatialMatrix(final IScope scope, final IList<GamaGridFile> gfiles, final boolean isTorus,
			final boolean usesVN, final boolean indiv, final boolean useNeighborsCache, final String optimizer)
			throws GamaRuntimeException {
		this(scope, gfiles.firstValue(scope), isTorus, usesVN, indiv, useNeighborsCache, optimizer);

		this.nbBands = gfiles.size();
		bands = new ArrayList<>();
		List<String> crsF = new ArrayList<>();
		for (int j = 1; j < gfiles.size(); j++) {
			String taCRS = null;
			IProjection proj = gfiles.get(j).getGis(scope);
			ICoordinateReferenceSystem crs = proj.getInitialCRS(scope);
			ReferenceIdentifier[] ids = crs.getCRS().getIdentifiers().toArray(new ReferenceIdentifier[0]);
			if (ids.length > 0) { taCRS = ids[0].toString(); }
			crsF.add(taCRS);
		}

		final IProjection[] projections = new IProjection[gfiles.size() - 1];
		for (int i = 0; i < matrix.length; i++) {
			final IList vals = GamaListFactory.create(Types.FLOAT);
			vals.add(gridValue[i]);
			for (int j = 1; j < gfiles.size(); j++) {
				final GamaGridFile gfile2 = gfiles.get(j);
				String taCRS = crsF.get(j - 1);
				IPoint loc = getCellLocation(i);
				// See #3306 : initCRS was never used to compute the location
				if (taCRS != null) {
					// Resolve each projection at its first use, preserving raster evaluation order.
					if (i == 0) {
						try {
							projections[j - 1] = scope.getSimulation().getProjectionFactory().forSavingWith(scope, taCRS);
						} catch (final Exception e) {
							throw GamaRuntimeException.error(
									"The code " + taCRS + " does not correspond to a known EPSG code", scope);
						}
					}
					final IProjection projection = projections[j - 1];
					loc = projection == null ? loc.copy(scope).getLocation()
							: GamaShapeFactory.createFrom(projection.inverseTransform(loc.getInnerGeometry())).getLocation();
				}
				final Double v = gfile2.valueOf(scope, loc);
				vals.add(v);
			}
			bands.add(vals);
			// WARNING A bit overkill as we only use the GamaGisGeometry for its
			// attribute...
			// matrix[i] = g;
		}
		// The cells have already been created by the call to this(...)
	}

	/**
	 * Instantiates a new gama spatial matrix.
	 *
	 * @param scope
	 *            the scope
	 * @param environment
	 *            the environment
	 * @param cols
	 *            the cols
	 * @param rows
	 *            the rows
	 * @param isTorus
	 *            the is torus
	 * @param usesVN
	 *            the uses VN
	 * @param isHexagon
	 *            the is hexagon
	 * @param horizontalOrientation
	 *            the horizontal orientation
	 * @param indiv
	 *            the indiv
	 * @param useNeighborsCache
	 *            the use neighbors cache
	 * @param optimizer
	 *            the optimizer
	 */
	// constructor used to build hexagonal grid (-> useVN = false)
	public GamaSpatialMatrix(final IScope scope, final IShape environment, final Integer cols, final Integer rows,
			final boolean isTorus, final boolean usesVN, final boolean isHexagon, final boolean horizontalOrientation,
			final boolean indiv, final boolean useNeighborsCache, final String optimizer) {
		super(cols, rows, Types.GEOMETRY);
		// scope.getGui().debug("GamaSpatialMatrix.GamaSpatialMatrix create
		// new");
		isHorizontalOrientation = horizontalOrientation;
		environmentFrame = environment.getGeometry();
		bounds = environmentFrame.getEnvelope();
		cellWidth = bounds.getWidth() / cols;
		cellHeight = bounds.getHeight() / rows;
		// TODO False
		referenceShape = GamaShapeFactory.buildRectangle(cellWidth, cellHeight, GamaPointFactory.create(0, 0));
		precision = bounds.getWidth() / 1000;
		final int size = numRows * numCols;
		createMatrix(size);
		// image = ImageUtils.createCompatibleImage(cols, rows);
		supportImagePixels = new int[size];
		this.isTorus = isTorus;
		this.usesVN = false;
		this.isHexagon = isHexagon;
		actualNumberOfCells = 0;
		firstCell = -1;
		lastCell = -1;
		useIndividualShapes = indiv;

		this.optimizer = optimizer;
		this.useNeighborsCache = useNeighborsCache;
		if (isHorizontalOrientation != null && !isHorizontalOrientation) {
			createHexagonsVertical(scope, false);
		} else {
			createHexagonsHorizontal(scope, false);
		}
	}

	@Override
	public double getCellWidth() { return cellWidth; }

	/**
	 * Gets the cell height.
	 *
	 * @return the cell height
	 */
	@Override
	public double getCellHeight() { return cellHeight; }

	/**
	 * Gets the support image pixels.
	 *
	 * @return the support image pixels
	 */
	@Override
	public int[] supportImagePixels() {
		return supportImagePixels;
	}

	/**
	 * Gets the grid value.
	 *
	 * @param col
	 *            the col
	 * @param row
	 *            the row
	 * @return the grid value
	 */
	public double getGridValue(final int col, final int row) {
		return getValue(getPlaceIndexAt(col, row));
	}

	@Override
	public double getValue(final int index) {
		if (index < 0 || index >= gridValue.length) return 0.0;
		return gridValue[index];
	}

	@Override
	public void setValue(final int index, final double value) {
		if (index < 0 || index >= gridValue.length) return;
		gridValue[index] = value;
	}

	/**
	 * Creates the matrix.
	 *
	 * @param size
	 *            the size
	 */
	private void createMatrix(final int size) {
		matrix = new IShape[size];
		gridValue = new double[size];
	}

	/**
	 * Creates the hexagons horizontal.
	 *
	 * @param scope
	 *            the scope
	 * @param partialCells
	 *            the partial cells
	 */
	private void createHexagonsHorizontal(final IScope scope, final boolean partialCells) {
		final double widthEnv = environmentFrame.getEnvelope().getWidth();
		final double heightEnv = environmentFrame.getEnvelope().getHeight();
		double xmin = environmentFrame.getEnvelope().getMinX();
		double ymin = environmentFrame.getEnvelope().getMinY();
		// final GamaShape gbg = new
		// GamaShape(environmentFrame.getInnerGeometry().buffer(0.1, 2));
		cellWidth = widthEnv / (numCols * 0.75 + 0.25);
		cellHeight = heightEnv / (numRows + 0.5);
		xmin += cellWidth / 2.0;
		ymin += cellHeight / 2.0;
		// numCols = (int) (width / cellWidth);
		hexAgentToLoc = GamaMapFactory.create();
		int i = 0;
		for (int l = 0; l < numRows; l++) {
			for (int c = 0; c < numCols; c = c + 2) {
				i = c + numCols * l;
				final IShape poly = GamaShapeFactory.buildHexagon(cellWidth, cellHeight,
						GamaPointFactory.create(xmin + c * cellWidth * 0.75, ymin + l * cellHeight));
				// if (gbg.covers(poly)) {
				if (firstCell == -1) { firstCell = i; }
				matrix[i] = poly;
				hexAgentToLoc.put(poly.getLocation(), GamaPointFactory.create(c, l));
				actualNumberOfCells++;
				lastCell = Math.max(lastCell, i);
				// }
			}
		}

		for (int l = 0; l < numRows; l++) {
			for (int c = 1; c < numCols; c = c + 2) {
				i = c + numCols * l;

				final IShape poly = GamaShapeFactory.buildHexagon(cellWidth, cellHeight,
						GamaPointFactory.create(xmin + c * cellWidth * 0.75, ymin + (l + 0.5) * cellHeight));

				// if (gbg.covers(poly)) {
				if (firstCell == -1) { firstCell = i; }
				matrix[i] = poly;
				hexAgentToLoc.put(poly.getLocation(), GamaPointFactory.create(c, l));
				actualNumberOfCells++;
				lastCell = Math.max(lastCell, i);
				// }
			}
		}
	}

	/**
	 * Creates the hexagons vertical.
	 *
	 * @param scope
	 *            the scope
	 * @param partialCells
	 *            the partial cells
	 */
	private void createHexagonsVertical(final IScope scope, final boolean partialCells) {
		final double widthEnv = environmentFrame.getEnvelope().getWidth();
		final double heightEnv = environmentFrame.getEnvelope().getHeight();
		double xmin = environmentFrame.getEnvelope().getMinX();
		double ymin = environmentFrame.getEnvelope().getMinY();
		// final GamaShape gbg = new
		// GamaShape(environmentFrame.getInnerGeometry().buffer(0.1, 2));
		cellWidth = widthEnv / (numCols + 0.5);
		cellHeight = heightEnv / (numRows * 0.75 + 0.25);
		xmin += cellWidth / 2.0;
		ymin += cellHeight / 2.0;
		// numCols = (int) (width / cellWidth);
		hexAgentToLoc = GamaMapFactory.create();
		int i = 0;
		for (int l = 0; l < numRows; l = l + 2) {
			for (int c = 0; c < numCols; c++) {
				i = c + numCols * l;
				final IShape poly =
						SpatialTransformations.rotated_by(scope,
								GamaShapeFactory.buildHexagon(cellHeight, cellWidth,
										GamaPointFactory.create(xmin + c * cellWidth, ymin + l * cellHeight * 0.75)),
								90.0);

				// if (gbg.covers(poly)) {
				if (firstCell == -1) { firstCell = i; }
				matrix[i] = poly;
				hexAgentToLoc.put(poly.getLocation(), GamaPointFactory.create(c, l));
				actualNumberOfCells++;
				lastCell = Math.max(lastCell, i);
				// }
			}
		}

		for (int l = 1; l < numRows; l = l + 2) {
			for (int c = 0; c < numCols; c++) {
				i = c + numCols * l;

				final IShape poly =
						SpatialTransformations.rotated_by(scope, GamaShapeFactory.buildHexagon(cellHeight, cellWidth,
								GamaPointFactory.create(xmin * 2 + c * cellWidth, ymin + l * cellHeight * 0.75)), 90.0);

				// if (gbg.covers(poly)) {
				if (firstCell == -1) { firstCell = i; }
				matrix[i] = poly;
				hexAgentToLoc.put(poly.getLocation(), GamaPointFactory.create(c, l));
				actualNumberOfCells++;
				lastCell = Math.max(lastCell, i);
				// }
			}
		}
	}

	/**
	 * Creates the cells.
	 *
	 * @param scope
	 *            the scope
	 * @param partialCells
	 *            the partial cells
	 * @throws GamaRuntimeException
	 *             the gama runtime exception
	 */
	private void createCells(final IScope scope, final boolean partialCells) throws GamaRuntimeException {
		final boolean isRectangle = environmentFrame.getInnerGeometry().isRectangle();
		final int n = numRows * numCols;
		// Rectangular grids covering the whole environment defer shape creation: GridPopulation populates matrix[]
		// with analytical SoaGridAgent cells (0 GamaShape / Polygon / GamaPoint allocations until a cell's shape is
		// explicitly inspected or mutated), and non-agent grids materialize CellProxyGeometry/GamaShape on demand.
		if (isRectangle && !partialCells && !Boolean.TRUE.equals(isHexagon)) {
			lazyRectangularCells = true;
			actualNumberOfCells = n;
			firstCell = n > 0 ? 0 : -1;
			lastCell = n - 1;
			return;
		}
		final IPoint origin = GamaPointFactory.create(environmentFrame.getEnvelope().getMinX(),
				environmentFrame.getEnvelope().getMinY());

		final IShape translatedReferenceFrame = SpatialTransformations.translated_by(scope, environmentFrame, origin);
		// The shared corner points are only needed when cells have individual shapes
		final IPoint[][] xs = useIndividualShapes ? new IPoint[numCols + 1][numRows + 1] : null;
		if (xs != null) {
			for (int i = 0; i < numCols + 1; i++) {
				for (int j = 0; j < numRows + 1; j++) {
					final IPoint p = GamaPointFactory.create(i * cellWidth, j * cellHeight);
					xs[i][j] = p;
				}
			}
		}

		try (TaskProgress progress = TaskProgress.begin(scope, "Building the cells of the grid")) {
			for (int i = 0; i < n; i++) {
				if (i % numCols == 0) { progress.report(i, n); }
				createCell(scope, i, partialCells, isRectangle, translatedReferenceFrame, xs);
			}
		}
	}

	/** Lazily materializes the exact cell shape (individual rectangle or proxy) for index {@code i}. */
	IShape createCellShape(final int i) {
		final int yy = i / numCols;
		final int xx = i - yy * numCols;
		if (useIndividualShapes) {
			final double minX = xx * cellWidth;
			final double maxX = (xx + 1) * cellWidth;
			final double minY = yy * cellHeight;
			final double maxY = (yy + 1) * cellHeight;
			final IPoint p0 = GamaPointFactory.create(minX, minY);
			return GamaShapeFactory.createFrom(GeometryUtils.getGeometryFactory().createRectangle(p0,
					GamaPointFactory.create(maxX, minY), GamaPointFactory.create(maxX, maxY),
					GamaPointFactory.create(minX, maxY), p0));
		}
		return new CellProxyGeometry(GamaPointFactory.create((xx + 0.5) * cellWidth, (yy + 0.5) * cellHeight));
	}

	/** Returns cell {@code i}, materializing its shape on demand for standalone non-agent lazy grids. */
	private IShape ensureCellAt(final int i) {
		final IShape s = matrix[i];
		if (s != null || !lazyRectangularCells) return s;
		final IShape created = createCellShape(i);
		matrix[i] = created;
		return created;
	}

	/** Materializes all entries when a standalone non-agent lazy grid is bulk-iterated without agents. */
	private void ensureAllCellsMaterialized() {
		if (!lazyRectangularCells || matrix == null) return;
		for (int i = 0; i < matrix.length; i++) {
			if (matrix[i] == null) { matrix[i] = createCellShape(i); }
		}
	}

	/** Returns the center location of cell {@code i} without forcing shape materialization. */
	private IPoint getCellLocation(final int i) {
		final IShape s = matrix[i];
		return s != null ? s.getLocation() : SoaGridAgent.analyticalCenter(this, i);
	}

	/**
	 * Creates the cell at the given index, if it is covered by the environment
	 */
	private void createCell(final IScope scope, final int i, final boolean partialCells, final boolean isRectangle,
			final IShape translatedReferenceFrame, final IPoint[][] xs) {
		final int yy = i / numCols;
		final int xx = i - yy * numCols;

		// WARNING HACK
		IShape rect = null;
		if (useIndividualShapes) {
			// Change in the function used in building cells in order to minimize computations and mutualize points.
			// See #2896
			rect = GamaShapeFactory.createFrom(GeometryUtils.getGeometryFactory().createRectangle(xs[xx][yy],
					xs[xx + 1][yy], xs[xx + 1][yy + 1], xs[xx][yy + 1], xs[xx][yy]));
		} else {
			final double cmx = cellWidth / 2;
			final double cmy = cellHeight / 2;
			rect = new CellProxyGeometry(GamaPointFactory.create(xx * cellWidth + cmx, yy * cellHeight + cmy));
		}
		boolean ok = isRectangle || translatedReferenceFrame.covers(rect);
		if (partialCells && !ok && rect.intersects(translatedReferenceFrame)) {
			rect.setGeometry(SpatialOperators.inter(scope, rect, translatedReferenceFrame));
			ok = true;
		}
		if (ok) {
			if (firstCell == -1) { firstCell = i; }
			matrix[i] = rect;
			actualNumberOfCells++;
			lastCell = i;
		}
	}

	@Override
	public INeighborhood getNeighborhood() {
		INeighborhood n = neighborhood;
		if (n == null) {
			synchronized (this) {
				n = neighborhood;
				if (n == null) {
					if (useNeighborsCache) {
						n = isHexagon ? isHorizontalOrientation != null && !isHorizontalOrientation
								? new GridHexagonalNeighborhoodVertical(this)
								: new GridHexagonalNeighborhoodHorizontal(this)
								: usesVN ? new GridVonNeumannNeighborhood(this) : new GridMooreNeighborhood(this);
					} else {
						n = new NoCacheNeighborhood(this);
					}
					neighborhood = n;
				}
			}
		}
		return n;
	}

	@Override
	public int[] getDisplayData() { return supportImagePixels; }

	@Override
	public double[] getGridValue() { return gridValue; }

	@Override
	public double[] getGridValueOf(final IScope scope, final IExpression<?> exp) {
		final double[] result = new double[matrix.length];
		return getGridValueOf(scope, exp, result);
	}

	@Override
	public double[] getGridValueOf(final IScope scope, final IExpression<?> exp, final double[] result) {
		if (result.length != matrix.length) throw new IllegalArgumentException("Incorrect grid elevation buffer length");
		java.util.Arrays.fill(result, 0d);
		for (int i = 0; i < matrix.length; i++) {
			final IShape s = matrix[i];
			if (s != null) {
				final IAgent a = s.getAgent();
				if (a != null) { result[i] = Cast.asFloat(scope, scope.evaluate(exp, a).getValue()); }
			}

		}
		return result;
	}

	// /**
	// * Gets the grid value.
	// *
	// * @param col
	// * the col
	// * @param row
	// * the row
	// * @return the grid value
	// */
	// public double getGridValue(final int col, final int row) {
	// final int index = getPlaceIndexAt(col, row);
	// if (index != -1) return gridValue[index];
	// return 0.0;
	// }

	/**
	 * Gets the place index at.
	 *
	 * @param xx
	 *            the xx
	 * @param yy
	 *            the yy
	 * @return the place index at
	 */
	final int getPlaceIndexAt(final int xx, final int yy) {
		if (isHexagon) return yy * numCols + xx;
		// Use floorMod with numRows for yy and numCols for xx so non-square grids and multi-cell offsets wrap cleanly.
		if (isTorus) return Math.floorMod(yy, numRows) * numCols + Math.floorMod(xx, numCols);
		if (xx < 0 || xx >= numCols || yy < 0 || yy >= numRows) return -1;

		return yy * numCols + xx;
	}

	/**
	 * Gets the place index at.
	 *
	 * @param p
	 *            the p
	 * @return the place index at
	 */
	final int getPlaceIndexAt(final IPoint p) {
		if (isHexagon) {
			int xx = 0;
			int yy = 0;
			if (isHorizontalOrientation) {
				xx = (int) (p.getX() / (cellWidth * 0.75));
				yy = xx % 2 == 0 ? (int) (p.getY() / cellHeight) : (int) ((p.getY() - cellHeight) / cellHeight);
			} else {
				yy = (int) (p.getY() / (cellHeight * 0.75));
				xx = yy % 2 == 0 ? (int) (p.getX() / cellWidth) : (int) ((p.getX() - cellWidth) / cellWidth);

			}
			xx = Math.min(xx, this.numCols - 1);
			yy = Math.min(yy, this.numRows - 1);
			final int i = getPlaceIndexAt(xx, yy);
			if (matrix[i] == null) return -1;
			if (matrix[i].getLocation() == p || matrix[i].intersects(p)) return i;
			final Set<Integer> toObserve =
					((GridHexagonalNeighborhood) getNeighborhood()).getNeighborsAtRadius1(i, numCols, numRows, isTorus);
			toObserve.add(i);
			int x = 0, y = 0;
			final Iterator<Integer> it = toObserve.iterator();
			while (it.hasNext()) {
				final int id = it.next();

				final IShape sh = matrix[id];
				if (sh.intersects(p)) {
					final IPoint pt = hexAgentToLoc.get(sh.getGeometry().getLocation());
					x = (int) pt.getX();
					y = (int) pt.getY();
					return getPlaceIndexAt(x, y);
				}

			}
			return -1;

		}
		final double px = p.getX();
		final double py = p.getY();
		final double xx = px == bounds.getMaxX() ? (px - precision) / cellWidth : px / cellWidth;
		final double yy = py == bounds.getMaxY() ? (py - precision) / cellHeight : py / cellHeight;
		final int x = (int) xx;
		final int y = (int) yy;
		return getPlaceIndexAt(x, y);
	}

	@Override
	public final int getX(final IShape shape) {
		if (isHexagon) {
			final IPoint pt = hexAgentToLoc.get(shape.getLocation());
			return (int) pt.getX();
		}
		// O(1) integer math for rectangular grid cells instead of location lookup + floating-point division.
		if (shape instanceof IAgent a && a.getSpecies() == cellSpecies) return a.getIndex() % numCols;
		return (int) (shape.getLocation().getX() / cellWidth);
	}

	@Override
	public final int getY(final IShape shape) {
		if (isHexagon) {
			final IPoint pt = hexAgentToLoc.get(shape.getLocation());
			return (int) pt.getY();
		}
		if (shape instanceof IAgent a && a.getSpecies() == cellSpecies) return a.getIndex() / numCols;
		return (int) (shape.getLocation().getY() / cellHeight);
	}

	@Override
	public IShape getPlaceAt(final IPoint c) {
		if (c == null) return null;
		final int p = getPlaceIndexAt(c);
		if (p == -1) return null;
		return ensureCellAt(p);
	}

	@Override
	public void shuffleWith(final IRandom randomAgent) {
		// TODO not allowed for the moment (fixed grid)
		//
	}

	@Override
	public IShape get(final IScope scope, final int col, final int row) {
		final int index = getPlaceIndexAt(col, row);
		if (index != -1) return ensureCellAt(index);
		return null;
	}

	@Override
	public void set(final IScope scope, final int col, final int row, final Object obj) throws GamaRuntimeException {
		// TODO not allowed for the moment (fixed grid)
	}

	@Override
	public IShape remove(final IScope scope, final int col, final int row) {
		// TODO not allowed for the moment (fixed grid)
		return null;
	}

	@Override
	public boolean _removeFirst(final IScope scope, final IShape o) throws GamaRuntimeException {
		// TODO not allowed for the moment (fixed grid)
		return false;

	}

	@Override
	public boolean _removeAll(final IScope scope, final IContainer<?, IShape> value) throws GamaRuntimeException {
		// TODO not allowed for the moment (fixed grid)
		return false;
	}

	@Override
	public void _clear() {
		Arrays.fill(matrix, null);
		matrix = null;
	}

	@Override
	protected IList _listValue(final IScope scope, final IType contentType, final boolean cast) {
		if (actualNumberOfCells == 0) return GamaListFactory.getEmptyList();
		if (cellSpecies == null) {
			ensureAllCellsMaterialized();
			return cast ? GamaListFactory.create(scope, contentType, matrix)
					: GamaListFactory.wrap(contentType, matrix);
		}
		final IList result = GamaListFactory.create(contentType, actualNumberOfCells);
		for (final IShape a : matrix) {
			if (a != null) {
				final IAgent ag = a.getAgent();
				final Object toAdd = ag == null ? a : ag;
				result.add(cast ? contentType.cast(scope, toAdd, null, false) : toAdd);
			}
		}
		return result;
	}

	@Override
	public java.lang.Iterable<IShape> iterable(final IScope scope) {
		if (cellSpecies == null) { ensureAllCellsMaterialized(); }
		return Arrays.asList(matrix);
	}

	@Override
	protected IMatrix _matrixValue(final IScope scope, final IPoint preferredSize, final IType type,
			final boolean copy) {
		// WARNING: copy is not taken into account here
		return GamaMatrixFactory.createFromMatrix(scope, this, type, preferredSize, copy);
	}

	@Override
	public Integer _length(final IScope scope) {
		return actualNumberOfCells;
	}

	@Override
	public IShape _first(final IScope scope) {
		if (firstCell == -1) return null;
		return ensureCellAt(firstCell);
	}

	@Override
	public IShape _last(final IScope scope) {
		if (lastCell == -1) return null;
		return ensureCellAt(lastCell);
	}

	@Override
	public IMatrix _reverse(final IScope scope) throws GamaRuntimeException {

		return null;
	}

	@Override
	public IMatrix copy(final IScope scope, final IPoint size, final boolean copy) throws GamaRuntimeException {
		if (size == null && !copy) return this;
		return new GamaSpatialMatrix(scope, environmentFrame, numCols, numRows, isTorus, usesVN, useIndividualShapes,
				useNeighborsCache, optimizer);
	}

	@Override
	public boolean _contains(final IScope scope, final Object o) {
		if (cellSpecies != null) return cellSpecies.contains(scope, o);
		return false;
	}

	@Override
	public void _putAll(final IScope scope, final Object value) throws GamaRuntimeException {
		// TODO Not allowed for the moment

	}

	@Override
	public boolean _isEmpty(final IScope scope) {
		return actualNumberOfCells == 0;
	}

	/**
	 * Method usesIndiviualShapes()
	 *
	 * @see gama.api.kernel.topology.IGrid#usesIndiviualShapes()
	 */
	@Override
	public boolean usesIndiviualShapes() {
		return useIndividualShapes;
	}

	@Override
	public int manhattanDistanceBetween(final IShape g1, final IShape g2) {

		IAgent s1 = g1.getAgent() != null && g1.getAgent().getSpecies() == this.getCellSpecies() ? g1.getAgent() : null;
		IAgent s2 = g2.getAgent() != null && g2.getAgent().getSpecies() == this.getCellSpecies() ? g2.getAgent() : null;

		if (s1 == null || s2 == null) {
			IPoint p1 = g1.isPoint() ? g1.getLocation() : null;
			IPoint p2 = g2.isPoint() ? g2.getLocation() : null;
			if (s1 == null) {
				s1 = (IAgent) this.getPlaceAt(g1.getLocation());
				if (!s1.covers(g1)) { s1 = null; }
			}
			if (s2 == null) {
				s2 = (IAgent) this.getPlaceAt(g2.getLocation());
				if (!s2.covers(g2)) { s2 = null; }
			}
			final Coordinate[] coord = new DistanceOp(g1.getInnerGeometry(), g2.getInnerGeometry()).nearestPoints();
			if (s1 == null) {
				p1 = GamaPointFactory.create(coord[0]);
				s1 = (IAgent) this.getPlaceAt(p1);
			}
			if (s2 == null) {
				p2 = GamaPointFactory.create(coord[1]);
				s2 = (IAgent) this.getPlaceAt(p2);
			}
		}

		int dx = Math.abs(getX(s1) - getX(s2));
		int dy = Math.abs(getY(s1) - getY(s2));
		if (Boolean.TRUE.equals(isTorus)) {
			dx = Math.min(dx, numCols - dx);
			dy = Math.min(dy, numRows - dy);
		}
		if (usesVN) return dx + dy;
		return Math.max(dx, dy);
	}

	/**
	 * Returns the cells making up the neighborhood of a geometrical shape. First, the cells covered by this shape are
	 * computed, then their neighbors are collated (excluding the previous ones). A special case is made for point
	 * geometries and for agents contained in this matrix.
	 *
	 * @param source
	 * @param distance
	 * @return
	 */
	@Override
	public Set<IAgent> getNeighborsOf(final IScope scope, final IShape shape, final Double distance,
			final IAgentFilter filter) {

		// If the shape is a point or if it is a cell of this matrix, we run the
		// method with an IPoint instead
		if (shape.isPoint() || shape.getAgent() != null && shape.getAgent().getSpecies() == cellSpecies)
			return getNeighborsOf(scope, shape.getLocation(), distance, filter);

		// We compute all the cells covered by the shape (we know that it is not
		// a cell of the matrix) -- no filter used
		// here, as we must take all the cells into account
		final Set<IAgent> coveredPlaces = allInEnvelope(scope, shape, shape.getEnvelope(), null, true);
		// final Set<IAgent> placesToRemove = Sets.newHashSet(coveredPlaces);

		// We now compute all the cells that are at "distance" away from these
		// covered cells
		final Set<IAgent> allPlaces = new LinkedHashSet();
		for (final IAgent ag : coveredPlaces) {
			allPlaces.addAll(
					getNeighborhood().getNeighborsIn(scope, getPlaceIndexAt(ag.getLocation()), distance.intValue()));
		}

		// And we filter these cells by removing those that are in the "interior
		// cells" (which are not part of the
		// neighborood) and that are not accepted by the IAgentFilter. A
		// special case is made if the filter is only
		// accepting cells of this matrix : in that case, we simply remove the
		// "interior cells" from the iterator and
		// we return it;

		allPlaces.removeAll(coveredPlaces);
		if (filter != null && filter.getSpecies() != cellSpecies) { filter.filter(scope, shape, allPlaces); }
		return allPlaces;
	}

	/**
	 * Gets the neighbors of.
	 *
	 * @param scope
	 *            the scope
	 * @param shape
	 *            the shape
	 * @param distance
	 *            the distance
	 * @param filter
	 *            the filter
	 * @return the neighbors of
	 */
	protected Set<IAgent> getNeighborsOf(final IScope scope, final IPoint shape, final Double distance,
			final IAgentFilter filter) {
		final Set<IAgent> allPlaces =
				getNeighborhood().getNeighborsIn(scope, getPlaceIndexAt(shape), distance.intValue());
		if (filter != null) {
			if (filter.getSpecies() == cellSpecies) return allPlaces;
			filter.filter(scope, shape, allPlaces);
		}
		return allPlaces;
	}

	/**
	 * Test place.
	 *
	 * @param scope
	 *            the scope
	 * @param source
	 *            the source
	 * @param filter
	 *            the filter
	 * @param toTest
	 *            the to test
	 * @return the i agent
	 */
	static IAgent testPlace(final IScope scope, final IShape source, final IAgentFilter filter, final IShape toTest) {
		if (filter.accept(scope, source, toTest)) return toTest.getAgent();
		ITopology.SpatialRelation rel = filter.getSpecies() != null && toTest.getAgent() != null
				&& filter.getSpecies().equals(toTest.getAgent().getSpecies()) ? ITopology.SpatialRelation.INSIDE
						: ITopology.SpatialRelation.OVERLAP;
		final List<IAgent> agents = new ArrayList<>(scope.getTopology().getAgentsIn(scope, toTest, filter, rel));
		agents.remove(source);
		if (agents.isEmpty()) return null;
		scope.getRandom().shuffleInPlace(agents);
		return agents.get(0);
	}

	/**
	 * Gets the agent closest to.
	 *
	 * @param scope
	 *            the scope
	 * @param source
	 *            the source
	 * @param filter
	 *            the filter
	 * @return the agent closest to
	 * @throws GamaRuntimeException
	 *             the gama runtime exception
	 */
	public IAgent getAgentClosestTo(final IScope scope, final IShape source, final IAgentFilter filter)
			throws GamaRuntimeException {
		final int currentplace = getPlaceIndexAt(source.getLocation());
		final IAgent startAg = matrix[currentplace].getAgent();
		if (filter.accept(scope, source, startAg)) return startAg;
		IAgent agT = testPlace(scope, source, filter, startAg);
		if (agT != null) return agT;
		final Set<Integer> cells = new HashSet<>();
		final Set<Integer> currentCells = new HashSet<>();

		int cpt = 0;
		cells.add(startAg.getIndex());
		// final int max = this.numCols * this.numRows;
		List<IAgent> neighb = getNeighborhoods(scope, startAg, cells, currentCells);
		scope.getRandom().shuffleInPlace(neighb);
		while (cpt < this.numCols * this.numRows) {
			cpt++;
			for (final IAgent ag : neighb) { currentCells.add(ag.getIndex()); }
			ICollector<IAgent> neighb2 = Collector.getOrderedSet();
			for (final IAgent ag : neighb) {
				agT = testPlace(scope, source, filter, ag);
				if (agT != null) return agT;
				cells.add(ag.getIndex());
				neighb2.addAll(getNeighborhoods(scope, ag, cells, currentCells));
			}
			neighb2.shuffleInPlaceWith(scope.getRandom());
			for (final IAgent ag : neighb) { currentCells.remove(ag.getIndex()); }
			neighb = new ArrayList<>(neighb2.items());
		}
		return null;
	}

	/**
	 * Gets the neighborhoods.
	 *
	 * @param scope
	 *            the scope
	 * @param agent
	 *            the agent
	 * @param cells
	 *            the cells
	 * @param currentCells
	 *            the cells in the current ring
	 * @return the neighborhoods
	 * @throws GamaRuntimeException
	 *             the gama runtime exception
	 */
	private List<IAgent> getNeighborhoods(final IScope scope, final IAgent agent, final Set<Integer> cells,
			final Set<Integer> currentCells) throws GamaRuntimeException {
		final Set<IAgent> agents = getNeighborsOf(scope, agent.getLocation(), 1.0, null);
		final List<IAgent> neighs = new ArrayList<>();
		for (final IAgent ag : agents) {
			final int index = ag.getIndex();
			if (!cells.contains(index) && !currentCells.contains(index)) { neighs.add(ag); }
		}
		return neighs;
	}

	/**
	 * Heuristic.
	 *
	 * @param next
	 *            the next
	 * @param goal
	 *            the goal
	 * @return the double
	 */
	double heuristic(final IAgent next, final IAgent goal) {
		return next.getLocation().euclidianDistanceTo(goal.getLocation());
	}

	/**
	 * Compute shortest path between BF.
	 *
	 * @param scope
	 *            the scope
	 * @param source
	 *            the source
	 * @param target
	 *            the target
	 * @param topo
	 *            the topo
	 * @param on
	 *            the on
	 * @return the gama spatial path
	 * @throws GamaRuntimeException
	 *             the gama runtime exception
	 */
	public IPath computeShortestPathBetweenBF(final IScope scope, final IShape source, final IShape target,
			final ITopology topo, final IList<IAgent> on) throws GamaRuntimeException {
		final int currentplace = getPlaceIndexAt(source.getLocation());
		final int targetplace = getPlaceIndexAt(target.getLocation());
		final IAgent startAg = matrix[currentplace].getAgent();
		final IAgent endAg = matrix[targetplace].getAgent();
		if (startAg == endAg) return simplePath(scope, source, target, topo, startAg, endAg);
		final boolean[] open = new boolean[matrix.length];
		initOpen(open, on);

		final Queue<IAgent> frontier = new ArrayDeque<>();
		final int[] cameFrom = new int[matrix.length];
		Arrays.fill(cameFrom, -1);

		frontier.add(startAg);
		while (!frontier.isEmpty()) {
			final IAgent current = frontier.remove();
			final int curIdx = current.getIndex();
			if (current == endAg) return finalPath(scope, source, target, topo, startAg, current, cameFrom);
			final Collection<IAgent> neigh = getNeighborhood().getNeighborsListIn(scope, curIdx, 1);

			for (final IAgent next : neigh) {
				final int nextIdx = next.getIndex();
				if (!open[nextIdx]) { continue; }
				frontier.add(next);
				cameFrom[nextIdx] = curIdx;
				open[nextIdx] = false;
			}
		}
		return null;

	}

	public IPath computeShortestPathBetweenDijkstra(final IScope scope, final IShape source, final IShape target,
			final ITopology topo, final IList<IAgent> on, final Map<IAgent, Object> onWithWeight)
			throws GamaRuntimeException {
		final int currentplace = getPlaceIndexAt(source.getLocation());
		final int targetplace = getPlaceIndexAt(target.getLocation());
		final IAgent startAg = matrix[currentplace].getAgent();
		final IAgent endAg = matrix[targetplace].getAgent();
		if (startAg == endAg) return simplePath(scope, source, target, topo, startAg, endAg);
		final double maxDim = onWithWeight != null ? Math.max(this.cellHeight, this.cellWidth) : 0.0;

		final boolean[] open = new boolean[matrix.length];
		initOpen(open, onWithWeight != null ? onWithWeight.keySet() : on);

		final int[] cameFrom = new int[matrix.length];
		Arrays.fill(cameFrom, -1);

		final PriorityQueue<PathQueueEntry> frontier = newPriorityQueue();

		final double[] costSoFar = new double[matrix.length];
		Arrays.fill(costSoFar, Double.POSITIVE_INFINITY);
		costSoFar[startAg.getIndex()] = 0.0;

		frontier.add(new PathQueueEntry(startAg, 0.0));
		while (!frontier.isEmpty()) {
			final IAgent current = frontier.remove().agent;
			final int curIdx = current.getIndex();
			if (current == endAg) {
				if (onWithWeight != null)
					return finalPath(scope, source, target, topo, startAg, current, cameFrom, onWithWeight);
				return finalPath(scope, source, target, topo, startAg, current, cameFrom);
			}
			final Collection<IAgent> neigh = getNeighborhood().getNeighborsListIn(scope, curIdx, 1);
			final double cost = costSoFar[curIdx];

			for (final IAgent next : neigh) {
				final int nextIdx = next.getIndex();
				if (!open[nextIdx]) { continue; }
				final double dist = current.getLocation().euclidianDistanceTo(next.getLocation());
				final double nextCost = cost + (onWithWeight == null ? dist
						: Cast.asFloat(scope, onWithWeight.get(next)) + (dist > maxDim ? Double.MIN_VALUE : 0.0));

				frontier.add(new PathQueueEntry(next, nextCost));
				open[nextIdx] = false;
				if (nextCost < costSoFar[nextIdx]) {
					costSoFar[nextIdx] = nextCost;
					cameFrom[nextIdx] = curIdx;
				}
			}
		}
		return null;

	}

	@SuppressWarnings ("null")
	public IPath computeShortestPathBetweenAStar(final IScope scope, final IShape source, final IShape target,
			final ITopology topo, final IList<IAgent> on, final Map<IAgent, Object> onWithWeight)
			throws GamaRuntimeException {
		final int currentplace = getPlaceIndexAt(source.getLocation());
		final int targetplace = getPlaceIndexAt(target.getLocation());
		final IAgent startAg = matrix[currentplace].getAgent();
		final IAgent endAg = matrix[targetplace].getAgent();
		final boolean weighted = onWithWeight != null;
		if (startAg == endAg) return simplePath(scope, source, target, topo, startAg, endAg);
		final double maxDim = weighted ? Math.max(this.cellHeight, this.cellWidth) : 0.0;

		final boolean[] open = new boolean[matrix.length];
		initOpen(open, weighted ? onWithWeight.keySet() : on);
		final PriorityQueue<PathQueueEntry> frontier = newPriorityQueue();
		final int[] cameFrom = new int[matrix.length];
		Arrays.fill(cameFrom, -1);
		final double[] costSoFar = new double[matrix.length];
		Arrays.fill(costSoFar, Double.POSITIVE_INFINITY);

		frontier.add(new PathQueueEntry(startAg,
				weighted ? Cast.asFloat(scope, onWithWeight.get(startAg)) : 0.0));
		costSoFar[startAg.getIndex()] = 0.0;
		while (!frontier.isEmpty()) {
			final IAgent current = frontier.remove().agent;
			final int curIdx = current.getIndex();
			if (current == endAg) {
				if (weighted) return finalPath(scope, source, target, topo, startAg, current, cameFrom, onWithWeight);
				return finalPath(scope, source, target, topo, startAg, current, cameFrom);
			}
			final double cost = costSoFar[curIdx];
			final Collection<IAgent> neigh = getNeighborhood().getNeighborsListIn(scope, curIdx, 1);
			for (final IAgent next : neigh) {
				final int nextIdx = next.getIndex();
				if (!open[nextIdx]) { continue; }
				final double dist = current.getLocation().euclidianDistanceTo(next.getLocation());
				final double nextCost = cost + (!weighted ? dist
						: Cast.asFloat(scope, onWithWeight.get(next)) + (dist > maxDim ? Double.MIN_VALUE : 0.0));
				if (nextCost < costSoFar[nextIdx]) {
					costSoFar[nextIdx] = nextCost;
					frontier.add(new PathQueueEntry(next, nextCost + heuristic(next, endAg)));
					cameFrom[nextIdx] = curIdx;

				}
			}
		}
		return null;

	}

	public IPath computeShortestPathBetweenJPS(final IScope scope, final IShape source, final IShape target,
			final ITopology topo, final IList<IAgent> on) throws GamaRuntimeException {

		final int currentplace = getPlaceIndexAt(source.getLocation());
		final int targetplace = getPlaceIndexAt(target.getLocation());
		final IAgent startAg = matrix[currentplace].getAgent();
		final IAgent endAg = matrix[targetplace].getAgent();

		if (startAg == endAg) return simplePath(scope, source, target, topo, startAg, endAg);
		final boolean[] open = new boolean[matrix.length];
		initOpen(open, on);
		final PriorityQueue<PathQueueEntry> frontier = newPriorityQueue();
		final int[] cameFrom = new int[matrix.length];
		Arrays.fill(cameFrom, -1);
		final double[] costSoFar = new double[matrix.length];
		Arrays.fill(costSoFar, Double.POSITIVE_INFINITY);

		frontier.add(new PathQueueEntry(startAg, 0.0));
		costSoFar[startAg.getIndex()] = 0.0;
		while (!frontier.isEmpty()) {
			final IAgent current = frontier.remove().agent;
			final int curIdx = current.getIndex();
			if (current == endAg) return finalPath(scope, source, target, topo, startAg, current, cameFrom);
			final double cost = costSoFar[curIdx];
			final int parentIdx = cameFrom[curIdx];
			final IAgent parent = parentIdx < 0 ? null : matrix[parentIdx].getAgent();
			final Set<IAgent> neigh = getNeighborsPrune(scope, current, parent, open);

			for (final IAgent next : neigh) {
				if (!open[next.getIndex()]) { continue; }
				final IAgent jumpt = jump(scope, next, current, open, endAg);
				final IAgent ne = jumpt == null ? next : jumpt;
				final int neIdx = ne.getIndex();
				final double nextCost = cost + current.getLocation().euclidianDistanceTo(ne.getLocation());
				if (nextCost < costSoFar[neIdx]) {
					costSoFar[neIdx] = nextCost;
					frontier.add(new PathQueueEntry(ne, nextCost + heuristic(ne, endAg)));
					cameFrom[neIdx] = curIdx;
				}
			}
		}
		return null;
	}

	/**
	 * Walkable.
	 *
	 * @param scope
	 *            the scope
	 * @param x
	 *            the x
	 * @param y
	 *            the y
	 * @param open
	 *            the open
	 * @return true, if successful
	 */
	public boolean walkable(final IScope scope, final int x, final int y, final boolean[] open) {
		final IAgent n = (IAgent) this.get(scope, x, y);
		return n != null && open[n.getIndex()];
	}

	/**
	 * Notwalkable.
	 *
	 * @param scope
	 *            the scope
	 * @param x
	 *            the x
	 * @param y
	 *            the y
	 * @param open
	 *            the open
	 * @return true, if successful
	 */
	public boolean notwalkable(final IScope scope, final int x, final int y, final boolean[] open) {
		final IAgent n = (IAgent) this.get(scope, x, y);
		return n == null || !open[n.getIndex()];
	}

	/**
	 * Jump.
	 *
	 * @param scope
	 *            the scope
	 * @param node
	 *            the node
	 * @param parent
	 *            the parent
	 * @param open
	 *            the open
	 * @param endAg
	 *            the end ag
	 * @return the i agent
	 */
	public IAgent jump(final IScope scope, final IAgent node, final IAgent parent, final boolean[] open,
			final IAgent endAg) {
		if (node == null || !open[node.getIndex()]) return null;
		if (node == endAg) return node;
		final int x = getX(node);
		final int y = getY(node);
		open[node.getIndex()] = true;
		int px, py, dx, dy;

		px = getX(parent);
		py = getY(parent);
		dx = (x - px) / Math.max(Math.abs(x - px), 1);
		dy = (y - py) / Math.max(Math.abs(y - py), 1);
		final IAgent next = (IAgent) this.get(scope, x + dx, y + dy);

		if (dx != 0 && dy != 0) {
			if (walkable(scope, x - dx, y + dy, open) && notwalkable(scope, x - dx, y, open)
					|| walkable(scope, x + dx, y - dy, open) && notwalkable(scope, x, y - dy, open))
				return node;
		} else if (dx != 0) {
			if (walkable(scope, x + dx, y + 1, open) && notwalkable(scope, x, y + 1, open)
					|| walkable(scope, x + dx, y - 1, open) && notwalkable(scope, x, y - 1, open))
				return node;
		} else if (walkable(scope, x + 1, y + dy, open) && notwalkable(scope, x + 1, y, open)
				|| walkable(scope, x - 1, y + dy, open) && notwalkable(scope, x - 1, y, open))
			return node;

		if (dx != 0 && dy != 0) {
			final IAgent jx = jump(scope, (IAgent) get(scope, x + dx, y), node, open, endAg);
			final IAgent jy = jump(scope, (IAgent) get(scope, x, y + dy), node, open, endAg);
			if (jx != null || jy != null) return node;
		}
		return jump(scope, next, node, open, endAg);
	}

	/**
	 * Gets the neighbors prune.
	 *
	 * @param scope
	 *            the scope
	 * @param node
	 *            the node
	 * @param parent
	 *            the parent
	 * @param open
	 *            the open
	 * @return the neighbors prune
	 */
	public Set<IAgent> getNeighborsPrune(final IScope scope, final IAgent node, final IAgent parent,
			final boolean[] open) {
		if (parent == null) return getNeighborhood().getNeighborsIn(scope, node.getIndex(), 1);
		Collector.AsOrderedSet<IAgent> neighbors = Collector.getOrderedSet();
		final int x = getX(node);
		final int y = getY(node);

		int px, py, dx, dy;

		px = getX(parent);
		py = getY(parent);

		dx = (x - px) / Math.max(Math.abs(x - px), 1);
		dy = (y - py) / Math.max(Math.abs(y - py), 1);

		if (dx != 0 && dy != 0) {
			final IAgent nei1 = (IAgent) this.get(scope, x, y + dy);
			if (nei1 != null && open[nei1.getIndex()]) { neighbors.add(nei1); }
			final IAgent nei2 = (IAgent) this.get(scope, x + dx, y);
			if (nei2 != null && open[nei2.getIndex()]) { neighbors.add(nei2); }
			final IAgent nei3 = (IAgent) this.get(scope, x + dx, y + dy);
			if (nei3 != null && open[nei3.getIndex()]) { neighbors.add(nei3); }
			final IAgent neidx = (IAgent) this.get(scope, x - dx, y);
			if (neidx != null && !open[neidx.getIndex()]) {
				final IAgent neidiag = (IAgent) this.get(scope, x - dx, y + dy);
				if (neidiag != null && open[neidiag.getIndex()]) { neighbors.add(neidiag); }
			}
			final IAgent neidy = (IAgent) this.get(scope, x, y - dy);
			if (neidy != null && !open[neidy.getIndex()]) {
				final IAgent neidiag = (IAgent) this.get(scope, x + dx, y - dy);
				if (neidiag != null && open[neidiag.getIndex()]) { neighbors.add(neidiag); }
			}

		} else if (dy == 0) {
			final IAgent nei = (IAgent) this.get(scope, x + dx, y);
			if (nei != null && open[nei.getIndex()]) { neighbors.add(nei); }
			final IAgent neiup = (IAgent) this.get(scope, x, y + 1);
			if (neiup != null && !open[neiup.getIndex()]) {
				final IAgent neidiag = (IAgent) this.get(scope, x + dx, y + 1);
				if (neidiag != null && open[neidiag.getIndex()]) { neighbors.add(neidiag); }
			}
			final IAgent neidown = (IAgent) this.get(scope, x, y - 1);
			if (neidown != null && !open[neidown.getIndex()]) {
				final IAgent neidiag = (IAgent) this.get(scope, x + dx, y - 1);
				if (neidiag != null && open[neidiag.getIndex()]) { neighbors.add(neidiag); }
			}
		} else {
			final IAgent nei = (IAgent) this.get(scope, x, y + dy);
			if (nei != null && open[nei.getIndex()]) { neighbors.add(nei); }
			final IAgent neiright = (IAgent) this.get(scope, x + 1, y);
			if (neiright != null && !open[neiright.getIndex()]) {
				final IAgent neidiag = (IAgent) this.get(scope, x + 1, y + dy);
				if (neidiag != null && open[neidiag.getIndex()]) { neighbors.add(neidiag); }
			}
			final IAgent neileft = (IAgent) this.get(scope, x - 1, y);
			if (neileft != null && !open[neileft.getIndex()]) {
				final IAgent neidiag = (IAgent) this.get(scope, x - 1, y + dy);
				if (neidiag != null && open[neidiag.getIndex()]) { neighbors.add(neidiag); }
			}
		}
		return neighbors.items();
	}

	@Override
	public IPath computeShortestPathBetween(final IScope scope, final IShape source, final IShape target,
			final ITopology topo, final IList<IAgent> on) throws GamaRuntimeException {
		if ("Dijkstra".equals(optimizer))
			return computeShortestPathBetweenDijkstra(scope, source, target, topo, on, null);
		// Use getNeighborhood() because neighborhood is lazily initialized on first access.
		if ("JPS".equals(optimizer) && !getNeighborhood().isVN())
			return computeShortestPathBetweenJPS(scope, source, target, topo, on);
		if ("BF".equals(optimizer)) return computeShortestPathBetweenBF(scope, source, target, topo, on);
		return computeShortestPathBetweenAStar(scope, source, target, topo, on, null);
	}

	@Override
	public IPath computeShortestPathBetweenWeighted(final IScope scope, final IShape source, final IShape target,
			final ITopology topo, final Map<IAgent, Object> on) {
		if ("A*".equals(optimizer)) return computeShortestPathBetweenAStar(scope, source, target, topo, null, on);
		return computeShortestPathBetweenDijkstra(scope, source, target, topo, null, on);
	}

	/**
	 * Simple path.
	 *
	 * @param scope
	 *            the scope
	 * @param source
	 *            the source
	 * @param target
	 *            the target
	 * @param topo
	 *            the topo
	 * @param startAg
	 *            the start ag
	 * @param endAg
	 *            the end ag
	 * @return the gama spatial path
	 */
	private IPath simplePath(final IScope scope, final IShape source, final IShape target, final ITopology topo,
			final IAgent startAg, final IAgent endAg) {
		final IList<IShape> nodesPt = GamaListFactory.create(Types.GEOMETRY);
		nodesPt.add(source.getLocation());
		nodesPt.add(target.getLocation());
		return GamaPathFactory.createFrom(scope, topo, nodesPt, 0.0);
	}

	/**
	 * Final path.
	 *
	 * @param scope
	 *            the scope
	 * @param source
	 *            the source
	 * @param target
	 *            the target
	 * @param topo
	 *            the topo
	 * @param startAg
	 *            the start ag
	 * @param agent
	 *            the agent
	 * @param cameFrom
	 *            the came from
	 * @param on
	 *            the on
	 * @return the gama spatial path
	 */
	private IPath finalPath(final IScope scope, final IShape source, final IShape target, final ITopology topo,
			final IAgent startAg, final IAgent agent, final int[] cameFrom, final Map<IAgent, Object> on) {
		IAgent current = agent;
		final IList<IShape> nodesPt = GamaListFactory.create(Types.GEOMETRY);
		double weight = Cast.asFloat(scope, on.get(current));
		nodesPt.add(target.getLocation());
		while (current != startAg) {
			final int prevIdx = cameFrom[current.getIndex()];
			current = matrix[prevIdx].getAgent();
			weight += Cast.asFloat(scope, on.get(current));
			if (current != startAg) { nodesPt.add(current.getLocation()); }
		}
		nodesPt.add(source.getLocation());
		Collections.reverse(nodesPt);
		return GamaPathFactory.createFrom(scope, topo, nodesPt, weight);
	}

	private IPath finalPath(final IScope scope, final IShape source, final IShape target, final ITopology topo,
			final IAgent startAg, final IAgent agent, final int[] cameFrom) {
		IAgent current = agent;
		final IList<IShape> nodesPt = GamaListFactory.create(Types.GEOMETRY);
		double weight = 1;
		nodesPt.add(target.getLocation());
		while (current != startAg) {
			final int prevIdx = cameFrom[current.getIndex()];
			current = matrix[prevIdx].getAgent();
			weight += 1;
			if (current != startAg) { nodesPt.add(current.getLocation()); }
		}
		nodesPt.add(source.getLocation());
		Collections.reverse(nodesPt);
		return GamaPathFactory.createFrom(scope, topo, nodesPt, weight);
	}

	/**
	 * Inits the open.
	 *
	 * @param open
	 *            the open
	 * @param on
	 *            the on
	 */
	private void initOpen(final boolean[] open, final Collection<IAgent> on) {
		if (on == null) {
			Arrays.fill(open, true);
		} else {
			Arrays.fill(open, false);
			for (final IAgent ag : on) { open[ag.getIndex()] = true; }
		}
	}

	/**
	 * New priority queue.
	 *
	 * @return the priority queue
	 */
	private PriorityQueue<PathQueueEntry> newPriorityQueue() {
		return new PriorityQueue<>();
	}

	private static final class PathQueueEntry implements Comparable<PathQueueEntry> {

		private final IAgent agent;
		private final double priority;

		private PathQueueEntry(final IAgent agent, final double priority) {
			this.agent = agent;
			this.priority = priority;
		}

		@Override
		public int compareTo(final PathQueueEntry other) {
			return Double.compare(priority, other.priority);
		}
	}

	@Override
	public final IAgent getAgentAt(final IPoint c) {
		final IShape g = getPlaceAt(c);
		if (g == null) return null;
		return g.getAgent();
	}

	@Override
	public void setCellSpecies(final IPopulation pop) { cellSpecies = pop.getSpecies(); }

	@Override
	public ISpecies getCellSpecies() { return cellSpecies; }

	@Override
	public Boolean isHexagon() { return isHexagon; }

	@Override
	public Boolean isHorizontalOrientation() { return isHorizontalOrientation; }

	@Override
	public IList<IAgent> getAgents() {
		if (matrix == null) return GamaListFactory.getEmptyList();
		// Later, do return Arrays.asList(matrix);
		final IList<IAgent> agents = GamaListFactory.create(Types.AGENT);
		for (final IShape element : matrix) { if (element != null) { agents.add(element.getAgent()); } }
		return agents;
	}

	/**
	 * Gets the matrix.
	 *
	 * @return the matrix
	 */
	public Object[] getMatrix() { return matrix; }

	@Override
	public void insert(final IAgent a) {}

	/**
	 * Removes the.
	 *
	 * @param previous
	 *            the previous
	 * @param a
	 *            the a
	 */
	@Override
	public void remove(final IEnvelope previous, final IAgent a) {}

	//
	@Override
	public Set<IAgent> allAtDistance(final IScope scope, final IShape source, final double dist, final IAgentFilter f) {
		final double exp = dist * Maths.SQRT2;
		final IEnvelope env = GamaEnvelopeFactory.of(source.getEnvelope());
		env.expandBy(exp);
		final Set<IAgent> result = allInEnvelope(scope, source, env, f, false);
		result.removeIf(each -> source.euclidianDistanceTo(each) >= dist);
		return result;
	}

	@Override
	public IAgent firstAtDistance(final IScope scope, final IShape source, final double dist, final IAgentFilter f) {
		final double exp = dist * Maths.SQRT2;
		final IEnvelope env = GamaEnvelopeFactory.of(source.getEnvelope());
		env.expandBy(exp);
		final Ordering<IShape> ordering = Ordering.natural().onResultOf(input -> source.euclidianDistanceTo(input));
		final Set<IAgent> shapes = allInEnvelope(scope, source, env, f, false);
		if (shapes.isEmpty()) return null;
		return ordering.min(shapes);
	}

	@Override
	public Collection<IAgent> firstAtDistance(final IScope scope, final IShape source, final double dist,
			final IAgentFilter f, final int number, final Collection<IAgent> alreadyChosen) {
		final double exp = dist * Maths.SQRT2;
		final IEnvelope env = GamaEnvelopeFactory.of(source.getEnvelope());
		env.expandBy(exp);
		final Set<IAgent> shapes = allInEnvelope(scope, source, env, f, false);
		shapes.removeAll(alreadyChosen);
		if (shapes.size() <= number) return shapes;
		final boolean gridSpe = f.getSpecies() != null && f.getSpecies().isGrid();
		final Ordering<IShape> ordering =
				gridSpe ? Ordering.natural().onResultOf(input -> source.euclidianDistanceTo(input.getLocation()))
						: Ordering.natural().onResultOf(input -> source.euclidianDistanceTo(input));
		return ordering.leastOf(shapes, number);
	}

	/**
	 * In envelope.
	 *
	 * @param env
	 *            the env
	 * @return the sets the
	 */
	private Set<IAgent> inEnvelope(final IEnvelope env) {
		// TODO Is it really efficient?
		final Set<IAgent> shapes = new LinkedHashSet();
		int minX = 0;
		int minY = 0;
		int maxX = numCols - 1;
		int maxY = numRows - 1;
		if (this.isHexagon) {

			if (this.isHorizontalOrientation) {
				minX = max(0, (int) (Math.max(0, env.getMinX() - cellWidth / 2.0) / (cellWidth / 0.75)));
				minY = max(0, (int) (Math.max(0, env.getMinY() - cellHeight / 2.0) / cellHeight));
				maxX = min(numCols - 1, (int) (env.getMaxX() / (cellWidth * 0.75)));
				maxY = min(numRows - 1, (int) (env.getMaxY() / cellHeight));
			} else {
				minX = max(0, (int) (Math.max(0, env.getMinX() - cellWidth / 2.0) / cellWidth));
				minY = max(0, (int) (Math.max(0, env.getMinY() - cellHeight / 2.0) / (cellHeight / 0.75)));
				maxX = min(numCols - 1, (int) (env.getMaxX() / cellWidth));
				maxY = min(numRows - 1, (int) (env.getMaxY() / (cellHeight * 0.75)));
			}
		} else {
			minX = max(0, (int) (env.getMinX() / cellWidth));
			minY = max(0, (int) (env.getMinY() / cellHeight));
			maxX = min(numCols - 1, (int) (env.getMaxX() / cellWidth));
			maxY = min(numRows - 1, (int) (env.getMaxY() / cellHeight));
		}
		for (int i = minX; i <= maxX; i++) {
			for (int j = minY; j <= maxY; j++) {
				final int index = getPlaceIndexAt(i, j);
				// BUGFIX AD 28/01/13 Changed "1" into "-1"
				if (index != -1) {
					final IShape cell = matrix[index];
					final IAgent ag = cell == null ? null : cell.getAgent();
					if (ag != null) { shapes.add(ag); }
				}
			}
		}

		return shapes;

	}

	/**
	 * All in envelope.
	 *
	 * @param scope
	 *            the scope
	 * @param source
	 *            the source
	 * @param env
	 *            the env
	 * @param f
	 *            the f
	 * @param covered
	 *            the covered
	 * @return the sets the
	 */
	@Override
	public Set<IAgent> allInEnvelope(final IScope scope, final IShape source, final IEnvelope env, final IAgentFilter f,
			final boolean covered) {
		// scope.getGui().debug("GamaSpatialMatrix.allInEnvelope");
		// if ( !f.filterSpecies(cellSpecies) ) { return
		// Iterators.emptyIterator(); }
		final Set<IAgent> shapes = inEnvelope(env);
		shapes.remove(source);

		shapes.removeIf(each -> {
			final IEnvelope e = each.getEnvelope();
			return each.getAgent() == null || !(covered ? env.covers(e) : env.intersects(e));
		});

		if (f != null) { f.filter(scope, source, shapes); }
		return shapes;
	}
	//
	// @Override
	// public void drawOn(final Graphics2D g2, final int width, final int
	// height) {}

	/**
	 * Method isTorus()
	 *
	 * @see gama.api.kernel.topology.IGrid#isTorus()
	 */
	@Override
	public boolean isTorus() { return isTorus; }

	/**
	 * Method getEnvironmentFrame()
	 *
	 * @see gama.api.kernel.topology.IGrid#getEnvironmentFrame()
	 */
	@Override
	public IShape getEnvironmentFrame() { return environmentFrame; }

	/**
	 * The Class CellProxyGeometry.
	 */
	private class CellProxyGeometry extends GamaProxyGeometry {

		/**
		 * Instantiates a new cell proxy geometry.
		 *
		 * @param loc
		 *            the loc
		 */
		public CellProxyGeometry(final IPoint loc) {
			super(loc);
		}

		@Override
		public void setGeometricalType(final Type t) {}

		/**
		 * Method getReferenceGeometry(). Directly refers to the reference shape declared by the matrix.
		 *
		 * @see gama.core.geometry.GamaProxyGeometry#getReferenceGeometry()
		 */
		@Override
		protected IShape getReferenceGeometry() { return referenceShape; }

		@Override
		public IAgent getAgent() {
			// Gather the object stored in the matrix at this object location
			final IShape s = getPlaceAt(getLocation());
			// If it is this object, we are dealing with a non-agent grid.
			if (s == this) return null;
			// Otherwise, we return the agent associated to this object.
			return s.getAgent();
		}

		@Override
		public void setDepth(final double depth) {

		}

		/**
		 * Method getGeometries()
		 *
		 * @see gama.api.types.geometry.IShape#getGeometries()
		 */
		@Override
		public IList<? extends IShape> getGeometries() {

			final IList<IShape> result = GamaListFactory.create(Types.GEOMETRY);
			if (isMultiple()) {
				final Geometry g = getInnerGeometry();
				for (int i = 0, n = g.getNumGeometries(); i < n; i++) {
					result.add(GamaShapeFactory.createFrom(g.getGeometryN(i)));
				}
			} else {
				result.add(this);
			}
			return result;

		}

		/**
		 * Method isMultiple()
		 *
		 * @see gama.api.types.geometry.IShape#isMultiple()
		 */
		@Override
		public boolean isMultiple() { return getReferenceGeometry().isMultiple(); }

		@Override
		public IJsonValue serializeToJson(final IJson json) {
			return getReferenceGeometry().serializeToJson(json);
		}

	}

	/**
	 * Method usesNeighborsCache()
	 *
	 * @see gama.api.kernel.topology.IGrid#usesNeighborsCache()
	 */
	@Override
	public boolean usesNeighborsCache() {
		return useNeighborsCache;
	}

	@Override
	public IShape getNthElement(final Integer index) {
		if (index == null || index > lastCell) return null;
		return ensureCellAt(index);
	}

	@Override
	protected void setNthElement(final IScope scope, final int index, final Object value) {}

	@Override
	public StreamEx<IShape> stream(final IScope scope) {
		if (cellSpecies == null) { ensureAllCellsMaterialized(); }
		return StreamEx.of(matrix);
	}

	@Override
	public String optimizer() {
		return optimizer;
	}

	/**
	 * Inherited from IFieldMatrixProvider
	 */

	@Override
	public double[] getBand(final IScope scope, final int index) {
		if (index == 0) return getFieldData(scope);
		double[] result = new double[bands.size()];
		int i = 0;
		for (List<Double> ll : bands) { result[i++] = ll.get(index); }
		return result;
	}

	@Override
	public double[] getFieldData(final IScope scope) {
		return gridValue;
	}

	/**
	 * Inherited from IDiffusionTarget
	 */

	@Override
	public int getNbNeighbours() {
		// AD: And hex ?
		return getNeighborhood().isVN() ? 4 : 8;
	}

	@Override
	public double getValueAtIndex(final IScope scope, final int i, final String varName) {
		if (IKeyword.GRID_VALUE.equals(varName)) return getValue(i);
		if (!isHexagon && IKeyword.COLOR.equals(varName)) return supportImagePixels[i];
		if (IKeyword.GRID_X.equals(varName)) return i % numCols;
		if (IKeyword.GRID_Y.equals(varName)) return i / numCols;
		IAgent a = matrix[i].getAgent();
		return Cast.asFloat(scope, a.getAttribute(scope, varName));
	}

	@Override
	public void setValueAtIndex(final IScope scope, final int i, final String varName, final double valToPut) {
		if (IKeyword.GRID_VALUE.equals(varName)) {
			setValue(i, valToPut);
			return;
		}
		if (!isHexagon && IKeyword.COLOR.equals(varName)) {
			supportImagePixels[i] = (int) valToPut;
			return;
		}
		IAgent a = matrix[i].getAgent();
		a.setAttribute(scope, varName, valToPut);
	}

	@Override
	public void setValuesFrom(final IScope scope, final String varName, final double[] output, final double[] input,
			final int length, final double minValue, final boolean isGradient) {
		if (IKeyword.GRID_VALUE.equals(varName)) {
			final int n = Math.min(length, gridValue.length);
			for (int i = 0; i < n; i++) {
				double val = output[i];
				if (val == -Double.MAX_VALUE) { continue; }
				if (isGradient) {
					if (val <= input[i]) { continue; }
					if (val < minValue) { val = 0; }
				} else if (val < minValue) {
					val = minValue;
				}
				gridValue[i] = val;
			}
			return;
		}
		if (!isHexagon && IKeyword.COLOR.equals(varName)) {
			final int n = Math.min(length, supportImagePixels.length);
			for (int i = 0; i < n; i++) {
				double val = output[i];
				if (val == -Double.MAX_VALUE) { continue; }
				if (isGradient) {
					if (val <= input[i]) { continue; }
					if (val < minValue) { val = 0; }
				} else if (val < minValue) {
					val = minValue;
				}
				supportImagePixels[i] = (int) val;
			}
			return;
		}
		final int n = Math.min(length, matrix.length);
		final gama.api.gaml.symbols.IVariable var = cellSpecies == null ? null : cellSpecies.getVar(varName);
		final IGridColumnStorage soa = columnStorage;
		if (var != null && var.isDirectSlotWritable()) {
			final byte sk = var.getSlotKind();
			final int typedIdx = var.getSlotIndex();
			final int bitIdx = var.getSlotBitIndex();
			if (sk == gama.api.kernel.object.AttributeLayout.SLOT_DOUBLE && typedIdx >= 0 && bitIdx >= 0) {
				if (soa != null && soa.size() >= n && soa.getLayout() == cellSpecies.getAttributeLayout()) {
					final double[] col = soa.doubleCol(typedIdx);
					final boolean colAlreadyInit = soa.isColumnInitialized(bitIdx);
					final long[] m0 = bitIdx < 64 ? soa.initMask0() : null;
					final long bit = bitIdx < 64 ? 1L << bitIdx : 0L;
					for (int i = 0; i < n; i++) {
						double val = output[i];
						if (val == -Double.MAX_VALUE) { continue; }
						if (isGradient) {
							if (val <= input[i]) { continue; }
							if (val < minValue) { val = 0; }
						} else if (val < minValue) {
							val = minValue;
						}
						col[i] = val;
						if (!colAlreadyInit) {
							if (m0 != null) { m0[i] |= bit; } else { soa.markSlotInitialized(i, bitIdx); }
						}
					}
					return;
				}
				for (int i = 0; i < n; i++) {
					double val = output[i];
					if (val == -Double.MAX_VALUE) { continue; }
					if (isGradient) {
						if (val <= input[i]) { continue; }
						if (val < minValue) { val = 0; }
					} else if (val < minValue) {
						val = minValue;
					}
					final IAgent ag = matrix[i].getAgent();
					if (ag.hasSlottedStorage()) {
						ag.setDoubleSlot(typedIdx, bitIdx, val);
					} else {
						ag.setAttribute(scope, varName, val);
					}
				}
				return;
			}
			if (sk == gama.api.kernel.object.AttributeLayout.SLOT_INT && typedIdx >= 0 && bitIdx >= 0) {
				if (soa != null && soa.size() >= n && soa.getLayout() == cellSpecies.getAttributeLayout()) {
					final int[] col = soa.intCol(typedIdx);
					final boolean colAlreadyInit = soa.isColumnInitialized(bitIdx);
					final long[] m0 = bitIdx < 64 ? soa.initMask0() : null;
					final long bit = bitIdx < 64 ? 1L << bitIdx : 0L;
					for (int i = 0; i < n; i++) {
						double val = output[i];
						if (val == -Double.MAX_VALUE) { continue; }
						if (isGradient) {
							if (val <= input[i]) { continue; }
							if (val < minValue) { val = 0; }
						} else if (val < minValue) {
							val = minValue;
						}
						col[i] = (int) val;
						if (!colAlreadyInit) {
							if (m0 != null) { m0[i] |= bit; } else { soa.markSlotInitialized(i, bitIdx); }
						}
					}
					return;
				}
				for (int i = 0; i < n; i++) {
					double val = output[i];
					if (val == -Double.MAX_VALUE) { continue; }
					if (isGradient) {
						if (val <= input[i]) { continue; }
						if (val < minValue) { val = 0; }
					} else if (val < minValue) {
						val = minValue;
					}
					final IAgent ag = matrix[i].getAgent();
					if (ag.hasSlottedStorage()) {
						ag.setIntSlot(typedIdx, bitIdx, (int) val);
					} else {
						ag.setAttribute(scope, varName, val);
					}
				}
				return;
			}
		}
		for (int i = 0; i < n; i++) {
			double val = output[i];
			if (val == -Double.MAX_VALUE) { continue; }
			if (isGradient) {
				if (val <= input[i]) { continue; }
				if (val < minValue) { val = 0; }
			} else if (val < minValue) {
				val = minValue;
			}
			matrix[i].getAgent().setAttribute(scope, varName, val);
		}
	}

	@Override
	public void getValuesInto(final IScope scope, final String varName, final double minValue, final double[] input) {
		// Bound loops to the grid size so callers may pass a larger reusable scratch buffer.
		if (IKeyword.GRID_VALUE.equals(varName)) {
			final int length = Math.min(gridValue.length, input.length);
			for (int i = 0; i < length; i++) {
				final double val = gridValue[i];
				input[i] = val < minValue ? 0 : val;
			}
			return;
		}
		if (!isHexagon && IKeyword.COLOR.equals(varName)) {
			final int length = Math.min(supportImagePixels.length, input.length);
			for (int i = 0; i < length; i++) {
				final double val = supportImagePixels[i];
				input[i] = val < minValue ? 0 : val;
			}
			return;
		}
		final int length = Math.min(matrix.length, input.length);
		if (IKeyword.GRID_X.equals(varName)) {
			for (int i = 0; i < length; i++) {
				final double val = i % numCols;
				input[i] = val < minValue ? 0 : val;
			}
			return;
		}
		if (IKeyword.GRID_Y.equals(varName)) {
			for (int i = 0; i < length; i++) {
				final double val = i / numCols;
				input[i] = val < minValue ? 0 : val;
			}
			return;
		}
		final gama.api.gaml.symbols.IVariable var = cellSpecies == null ? null : cellSpecies.getVar(varName);
		final IGridColumnStorage soa = columnStorage;
		if (var != null) {
			final byte sk = var.getSlotKind();
			final int typedIdx = var.getSlotIndex();
			final int bitIdx = var.getSlotBitIndex();
			if (sk == gama.api.kernel.object.AttributeLayout.SLOT_DOUBLE && typedIdx >= 0 && bitIdx >= 0) {
				if (soa != null && soa.size() >= length && soa.getLayout() == cellSpecies.getAttributeLayout()
						&& soa.isColumnInitialized(bitIdx)) {
					final double[] col = soa.doubleCol(typedIdx);
					for (int i = 0; i < length; i++) {
						final double val = col[i];
						input[i] = val < minValue ? 0 : val;
					}
					return;
				}
				for (int i = 0; i < length; i++) {
					final IAgent ag = matrix[i].getAgent();
					final double val;
					if (ag.isSlotInitialized(bitIdx)) {
						val = ag.getDoubleSlot(typedIdx);
					} else {
						final Object raw = var.value(scope, ag);
						val = raw instanceof Double d ? d : Cast.asFloat(scope, raw);
					}
					input[i] = val < minValue ? 0 : val;
				}
				return;
			}
			if (sk == gama.api.kernel.object.AttributeLayout.SLOT_INT && typedIdx >= 0 && bitIdx >= 0) {
				if (soa != null && soa.size() >= length && soa.getLayout() == cellSpecies.getAttributeLayout()
						&& soa.isColumnInitialized(bitIdx)) {
					final int[] col = soa.intCol(typedIdx);
					for (int i = 0; i < length; i++) {
						final double val = col[i];
						input[i] = val < minValue ? 0 : val;
					}
					return;
				}
				for (int i = 0; i < length; i++) {
					final IAgent ag = matrix[i].getAgent();
					final double val;
					if (ag.isSlotInitialized(bitIdx)) {
						val = ag.getIntSlot(typedIdx);
					} else {
						final Object raw = var.value(scope, ag);
						val = raw instanceof Double d ? d : Cast.asFloat(scope, raw);
					}
					input[i] = val < minValue ? 0 : val;
				}
				return;
			}
			for (int i = 0; i < length; i++) {
				final Object raw = var.value(scope, matrix[i].getAgent());
				final double val = raw instanceof Double d ? d : Cast.asFloat(scope, raw);
				input[i] = val < minValue ? 0 : val;
			}
			return;
		}
		for (int i = 0; i < length; i++) {
			final double val = Cast.asFloat(scope, matrix[i].getAgent().getAttribute(scope, varName));
			input[i] = val < minValue ? 0 : val;
		}
	}

	@Override
	public void getValuesInto(final IScope scope, final String varName, final double[] input) {
		switch (varName) {
			case IKeyword.GRID_VALUE:
				System.arraycopy(gridValue, 0, input, 0, Math.min(gridValue.length, input.length));
				return;
			case IKeyword.COLOR:
				if (!isHexagon) {
					final int length = Math.min(supportImagePixels.length, input.length);
					for (int i = 0; i < length; i++) { input[i] = supportImagePixels[i]; }
					return;
				}
				break;
			case IKeyword.GRID_X: {
				final int length = Math.min(matrix.length, input.length);
				for (int i = 0; i < length; i++) { input[i] = i % numCols; }
				return;
			}
			case IKeyword.GRID_Y: {
				final int length = Math.min(matrix.length, input.length);
				for (int i = 0; i < length; i++) { input[i] = i / numCols; }
				return;
			}
		}
		final int length = Math.min(matrix.length, input.length);
		final gama.api.gaml.symbols.IVariable var = cellSpecies == null ? null : cellSpecies.getVar(varName);
		final IGridColumnStorage soa = columnStorage;
		if (var != null) {
			if (soa != null && soa.size() >= length && soa.getLayout() == cellSpecies.getAttributeLayout()
					&& soa.isColumnInitialized(var.getSlotBitIndex())) {
				final byte sk = var.getSlotKind();
				final int typedIdx = var.getSlotIndex();
				if (sk == gama.api.kernel.object.AttributeLayout.SLOT_DOUBLE && typedIdx >= 0) {
					System.arraycopy(soa.doubleCol(typedIdx), 0, input, 0, length);
					return;
				}
				if (sk == gama.api.kernel.object.AttributeLayout.SLOT_INT && typedIdx >= 0) {
					final int[] col = soa.intCol(typedIdx);
					for (int i = 0; i < length; i++) { input[i] = col[i]; }
					return;
				}
			}
			for (int i = 0; i < length; i++) {
				final Object raw = var.value(scope, matrix[i].getAgent());
				input[i] = raw instanceof Double d ? d : Cast.asFloat(scope, raw);
			}
			return;
		}
		for (int i = 0; i < length; i++) {
			input[i] = Cast.asFloat(scope, matrix[i].getAgent().getAttribute(scope, varName));
		}

	}

	@Override
	public void setGridValues(final double[] gridValues) { this.gridValue = gridValues; }

}
