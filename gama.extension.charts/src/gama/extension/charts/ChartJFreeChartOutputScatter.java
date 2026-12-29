/*******************************************************************************************************
 *
 * ChartJFreeChartOutputScatter.java, in gama.extension.charts, is part of the source code of the GAMA modeling and simulation
 * platform.
 *
 * (c) 2007-2026 UMI 209 UMMISCO IRD/SU & Partners (IRIT, MIAT, ESPACE-DEV, CTU)
 *
 * Visit https://github.com/gama-platform/gama for license information and contacts.
 *
 ********************************************************************************************************/
package gama.extension.charts;

import java.awt.BasicStroke;
import java.awt.Color;
import java.awt.Point;
import java.awt.Shape;
import java.awt.geom.AffineTransform;
import java.text.FieldPosition;
import java.text.NumberFormat;
import java.text.ParsePosition;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashMap;
import java.util.List;

import org.apache.commons.lang3.StringUtils;
import org.jfree.chart.ChartFactory;
import org.jfree.chart.JFreeChart;
import org.jfree.chart.LegendItemSource;
import org.jfree.chart.annotations.XYTitleAnnotation;
import org.jfree.chart.axis.LogarithmicAxis;
import org.jfree.chart.axis.NumberAxis;
import org.jfree.chart.axis.NumberTickUnit;
import org.jfree.chart.axis.ValueAxis;
import org.jfree.chart.entity.CategoryItemEntity;
import org.jfree.chart.entity.ChartEntity;
import org.jfree.chart.entity.PieSectionEntity;
import org.jfree.chart.entity.XYItemEntity;
import org.jfree.chart.plot.PlotOrientation;
import org.jfree.chart.plot.XYPlot;
import org.jfree.chart.renderer.AbstractRenderer;
import org.jfree.chart.renderer.xy.AbstractXYItemRenderer;
import org.jfree.chart.renderer.xy.XYAreaRenderer;
import org.jfree.chart.renderer.xy.XYBarRenderer;
import org.jfree.chart.renderer.xy.XYBoxAndWhiskerRenderer;
import org.jfree.chart.renderer.xy.XYErrorRenderer;
import org.jfree.chart.renderer.xy.XYItemRenderer;
import org.jfree.chart.renderer.xy.XYLineAndShapeRenderer;
import org.jfree.chart.renderer.xy.XYShapeRenderer;
import org.jfree.chart.renderer.xy.XYSplineRenderer;
import org.jfree.chart.renderer.xy.XYStepRenderer;
import org.jfree.chart.title.LegendTitle;
import org.jfree.chart.ui.RectangleInsets;
import org.jfree.data.category.CategoryDataset;
import org.jfree.data.general.PieDataset;
import org.jfree.data.statistics.BoxAndWhiskerCategoryDataset;
import org.jfree.data.xy.AbstractIntervalXYDataset;

import gama.annotations.constants.IKeyword;
import gama.api.gaml.expressions.IExpression;
import gama.api.gaml.types.Cast;
import gama.api.runtime.scope.IScope;
import gama.api.types.color.IColor;
import gama.api.ui.displays.IChartDataSource;
import gama.api.ui.displays.IDisplaySurface;

/**
 * JFreeChart output implementation for Scatter, Series, and XY charts.
 */
public class ChartJFreeChartOutputScatter extends ChartJFreeChartOutput {

	/**
	 * Primitive {@code double[]}-backed single-series {@link org.jfree.data.xy.IntervalXYDataset} replacing
	 * {@code XYIntervalSeriesCollection} to eliminate per-point {@code XYIntervalDataItem} / {@code XYInterval} /
	 * {@code Double} allocations (~600 MB/min in JFR) while supporting zero-boxing incremental appends and
	 * {@code Arrays.copyOf} rendering snapshots.
	 */
	private static final class PrimitiveIntervalXYDataset extends AbstractIntervalXYDataset {
		private static final long serialVersionUID = 1L;
		private static final double[] EMPTY = new double[0];

		private Comparable<?> seriesKey;
		private int count;
		private double[] x = EMPTY;
		private double[] y = EMPTY;
		private boolean hasXErr;
		private double[] xMin = EMPTY;
		private double[] xMax = EMPTY;
		private boolean hasYErr;
		private double[] yMin = EMPTY;
		private double[] yMax = EMPTY;

		PrimitiveIntervalXYDataset() {}

		PrimitiveIntervalXYDataset(final Comparable<?> key) {
			this.seriesKey = key;
		}

		private PrimitiveIntervalXYDataset(final Comparable<?> key, final int count, final double[] x, final double[] y,
				final boolean hasXErr, final double[] xMin, final double[] xMax, final boolean hasYErr,
				final double[] yMin, final double[] yMax) {
			this.seriesKey = key;
			this.count = count;
			this.x = x;
			this.y = y;
			this.hasXErr = hasXErr;
			this.xMin = xMin;
			this.xMax = xMax;
			this.hasYErr = hasYErr;
			this.yMin = yMin;
			this.yMax = yMax;
		}

		void setSeriesKey(final Comparable<?> key) { this.seriesKey = key; }

		void clear() {
			count = 0;
			hasXErr = false;
			hasYErr = false;
		}

		void ensureCapacity(final int needed, final boolean useXErr, final boolean useYErr) {
			if (x.length < needed) {
				final int cap = Math.max(needed, Math.max(16, x.length * 2));
				x = Arrays.copyOf(x, cap);
				y = Arrays.copyOf(y, cap);
				if (hasXErr) {
					xMin = Arrays.copyOf(xMin, cap);
					xMax = Arrays.copyOf(xMax, cap);
				}
				if (hasYErr) {
					yMin = Arrays.copyOf(yMin, cap);
					yMax = Arrays.copyOf(yMax, cap);
				}
			}
			if (useXErr && !hasXErr) {
				final int cap = Math.max(needed, x.length);
				xMin = Arrays.copyOf(x, cap);
				xMax = Arrays.copyOf(x, cap);
				hasXErr = true;
			}
			if (useYErr && !hasYErr) {
				final int cap = Math.max(needed, y.length);
				yMin = Arrays.copyOf(y, cap);
				yMax = Arrays.copyOf(y, cap);
				hasYErr = true;
			}
		}

		void append(final double xv, final double yv) {
			ensureCapacity(count + 1, false, false);
			final int idx = count++;
			x[idx] = xv;
			y[idx] = yv;
			if (hasXErr) { xMin[idx] = xv; xMax[idx] = xv; }
			if (hasYErr) { yMin[idx] = yv; yMax[idx] = yv; }
		}

		void append(final double xv, final double xLo, final double xHi, final double yv, final double yLo,
				final double yHi, final boolean useXErr, final boolean useYErr) {
			ensureCapacity(count + 1, useXErr, useYErr);
			final int idx = count++;
			x[idx] = xv;
			y[idx] = yv;
			if (hasXErr) {
				xMin[idx] = useXErr ? xLo : xv;
				xMax[idx] = useXErr ? xHi : xv;
			}
			if (hasYErr) {
				yMin[idx] = useYErr ? yLo : yv;
				yMax[idx] = useYErr ? yHi : yv;
			}
		}

		void notifyChanged() { fireDatasetChanged(); }

		PrimitiveIntervalXYDataset snapshot() {
			if (seriesKey == null || count == 0) return new PrimitiveIntervalXYDataset(seriesKey);
			final double[] sx = Arrays.copyOf(x, count);
			final double[] sy = Arrays.copyOf(y, count);
			final double[] sxMin = hasXErr ? Arrays.copyOf(xMin, count) : EMPTY;
			final double[] sxMax = hasXErr ? Arrays.copyOf(xMax, count) : EMPTY;
			final double[] syMin = hasYErr ? Arrays.copyOf(yMin, count) : EMPTY;
			final double[] syMax = hasYErr ? Arrays.copyOf(yMax, count) : EMPTY;
			return new PrimitiveIntervalXYDataset(seriesKey, count, sx, sy, hasXErr, sxMin, sxMax, hasYErr, syMin,
					syMax);
		}

		@Override
		public int getSeriesCount() { return seriesKey == null ? 0 : 1; }

		@Override
		public Comparable<?> getSeriesKey(final int series) { return seriesKey; }

		@Override
		public int getItemCount(final int series) { return count; }

		@Override
		public double getXValue(final int series, final int item) { return x[item]; }

		@Override
		public double getStartXValue(final int series, final int item) { return hasXErr ? xMin[item] : x[item]; }

		@Override
		public double getEndXValue(final int series, final int item) { return hasXErr ? xMax[item] : x[item]; }

		@Override
		public double getYValue(final int series, final int item) { return y[item]; }

		@Override
		public double getStartYValue(final int series, final int item) { return hasYErr ? yMin[item] : y[item]; }

		@Override
		public double getEndYValue(final int series, final int item) { return hasYErr ? yMax[item] : y[item]; }

		@Override
		public Number getX(final int series, final int item) { return Double.valueOf(getXValue(series, item)); }

		@Override
		public Number getStartX(final int series, final int item) {
			return Double.valueOf(getStartXValue(series, item));
		}

		@Override
		public Number getEndX(final int series, final int item) { return Double.valueOf(getEndXValue(series, item)); }

		@Override
		public Number getY(final int series, final int item) { return Double.valueOf(getYValue(series, item)); }

		@Override
		public Number getStartY(final int series, final int item) {
			return Double.valueOf(getStartYValue(series, item));
		}

		@Override
		public Number getEndY(final int series, final int item) { return Double.valueOf(getEndYValue(series, item)); }
	}

	public class CustomXYErrorRenderer extends XYErrorRenderer {
		private static final long serialVersionUID = 1L;

		ChartJFreeChartOutputScatter myoutput;
		String myid;
		boolean useSize;
		AffineTransform transform = new AffineTransform();
		private DoubleList snapshotScale;

		public boolean isUseSize() { return useSize; }
		public void setUseSize(final IScope scope, final boolean useSize) { this.useSize = useSize; }
		public void setMyid(final String myid) { this.myid = myid; }
		public void setOutput(final ChartJFreeChartOutput output) { myoutput = (ChartJFreeChartOutputScatter) output; }

		@Override
		public Shape getItemShape(final int row, final int col) {
			if (isUseSize() && (myoutput != null || snapshotScale != null)) {
				final double scale = myoutput != null ? myoutput.getScale(myid, col)
						: col >= 0 && col < snapshotScale.size() ? snapshotScale.get(col) : 1;
				transform.setToScale(scale, scale);
				return transform.createTransformedShape(super.getItemShape(row, col));
			}
			return super.getItemShape(row, col);
		}

		@Override
		public Object clone() throws CloneNotSupportedException {
			final CustomXYErrorRenderer copy = (CustomXYErrorRenderer) super.clone();
			copy.transform = new AffineTransform();
			final DoubleList scales = myoutput == null ? snapshotScale : myoutput.markerScale.get(myid);
			copy.snapshotScale = scales == null ? new DoubleList(0) : scales.clone();
			copy.myoutput = null;
			return copy;
		}
	}

	double getScale(final String serie, final int col) {
		DoubleList scales = markerScale.get(serie);
		if (scales == null) return 1;
		if (col < 0 || col >= scales.size()) return 1;
		return scales.get(col);
	}

	HashMap<String, DoubleList> markerScale = new HashMap<>();

	/** Tracks the {@link ChartDataSeries#getClearGeneration()} last synchronized into each JFreeChart series. */
	private final HashMap<String, Long> syncedClearGeneration = new HashMap<>();

	public ChartJFreeChartOutputScatter(final IScope scope, final String name, final IExpression<?> typeexp) {
		super(scope, name, typeexp);
	}

	@Override
	protected boolean supportsRenderingSnapshot() {
		return type == SERIES_CHART || type == XY_CHART || type == SCATTER_CHART;
	}

	@Override
	protected JFreeChart createRenderingSnapshot() {
		try {
			final JFreeChart copy = (JFreeChart) chart.clone();
			final XYPlot plot = copy.getXYPlot();
			final var datasets = new HashMap<>(plot.getDatasets());
			// XYPlot.clone() shares datasets and registers itself as a listener on the live collections.
			for (final var entry : datasets.entrySet()) {
				if (entry.getValue() != null) { plot.setDataset(entry.getKey(), null); }
			}
			for (final var entry : datasets.entrySet()) {
				if (entry.getValue() == null) continue;
				final PrimitiveIntervalXYDataset source = (PrimitiveIntervalXYDataset) entry.getValue();
				plot.setDataset(entry.getKey(), source.snapshot());
			}
			// Legend generators can capture the live output and scope. Resolve their items while holding the lock.
			plot.setFixedLegendItems(chart.getXYPlot().getLegendItems());
			final var subtitles = new ArrayList<>(copy.getSubtitles());
			copy.clearSubtitles();
			for (final var title : subtitles) {
				copy.addSubtitle(title instanceof LegendTitle legend ? snapshotLegend(legend, plot) : title);
			}
			for (final var annotation : new ArrayList<>(plot.getAnnotations())) {
				if (annotation instanceof XYTitleAnnotation title && title.getTitle() instanceof LegendTitle legend) {
					plot.removeAnnotation(annotation);
					final XYTitleAnnotation replacement = new XYTitleAnnotation(title.getX(), title.getY(),
							snapshotLegend(legend, plot), title.getTitleAnchor());
					replacement.setMaxWidth(title.getMaxWidth());
					replacement.setMaxHeight(title.getMaxHeight());
					replacement.setToolTipText(title.getToolTipText());
					replacement.setURL(title.getURL());
					plot.addAnnotation(replacement);
				}
			}
			return copy;
		} catch (final CloneNotSupportedException e) {
			throw new IllegalStateException("Unable to create an independent chart rendering snapshot", e);
		}
	}

	private LegendTitle snapshotLegend(final LegendTitle source, final XYPlot plot) {
		// LegendTitle.clone() shares its mutable layout containers, so construct a fresh title.
		final LegendTitle copy = new LegendTitle(plot);
		copy.setSources(new LegendItemSource[] { plot });
		copy.setVisible(source.isVisible());
		copy.setPosition(source.getPosition());
		copy.setHorizontalAlignment(source.getHorizontalAlignment());
		copy.setVerticalAlignment(source.getVerticalAlignment());
		copy.setMargin(source.getMargin());
		copy.setPadding(source.getPadding());
		copy.setFrame(source.getFrame());
		copy.setBackgroundPaint(source.getBackgroundPaint());
		copy.setItemFont(source.getItemFont());
		copy.setItemPaint(source.getItemPaint());
		copy.setItemLabelPadding(source.getItemLabelPadding());
		copy.setLegendItemGraphicEdge(source.getLegendItemGraphicEdge());
		copy.setLegendItemGraphicAnchor(source.getLegendItemGraphicAnchor());
		copy.setLegendItemGraphicLocation(source.getLegendItemGraphicLocation());
		copy.setLegendItemGraphicPadding(source.getLegendItemGraphicPadding());
		copy.setSortOrder(source.getSortOrder());
		configureLegendOrientation(copy);
		return copy;
	}

	@Override
	public void createChart(final IScope scope) {
		super.createChart(scope);

		jfreedataset.add(0, new PrimitiveIntervalXYDataset());
		PlotOrientation orientation = properties.isReverseAxes() ? PlotOrientation.HORIZONTAL : PlotOrientation.VERTICAL;

		switch (type) {
			case SERIES_CHART, XY_CHART, SCATTER_CHART -> chart = ChartFactory.createXYLineChart(getName(), "", "",
					(PrimitiveIntervalXYDataset) jfreedataset.get(0), orientation, true, false, false);
			case BOX_WHISKER_CHART -> {
				chart = ChartFactory.createBoxAndWhiskerChart(getName(), "Time", "Value",
						(BoxAndWhiskerCategoryDataset) jfreedataset.get(0), true);
				chart.setBackgroundPaint(new Color(249, 231, 236));
			}
			default -> {}
		}
	}

	@Override
	public void setDefaultPropertiesFromType(final IScope scope, final IChartDataSource source, final int type_val) {
		switch (type_val) {
			case IChartDataSource.DATA_TYPE_LIST_DOUBLE_N, IChartDataSource.DATA_TYPE_LIST_LIST_DOUBLE_N, IChartDataSource.DATA_TYPE_LIST_LIST_DOUBLE_12, IChartDataSource.DATA_TYPE_LIST_POINT, IChartDataSource.DATA_TYPE_MATRIX_DOUBLE -> {
				source.setCumulative(scope, false);
				source.setUseSize(scope, false);
			}
			case IChartDataSource.DATA_TYPE_LIST_DOUBLE_3 -> {
				source.setCumulative(scope, true);
				source.setUseSize(scope, true);
			}
			case IChartDataSource.DATA_TYPE_LIST_LIST_DOUBLE_3 -> {
				source.setCumulative(scope, false);
				source.setUseSize(scope, true);
			}
			default -> {
				source.setCumulative(scope, true);
				source.setUseSize(scope, false);
			}
		}
	}

	@Override
	public void initdataset() {
		super.initdataset();
		switch (type) {
			case ChartOutput.SERIES_CHART -> {
				chartdataset.setCommonXSeries(true);
				chartdataset.setByCategory(false);
			}
			case ChartOutput.XY_CHART, ChartOutput.SCATTER_CHART -> {
				chartdataset.setCommonXSeries(false);
				chartdataset.setByCategory(false);
			}
			default -> {}
		}
	}

	@Override
	protected AbstractRenderer createRenderer(final IScope scope, final String serieid) {
		final String theStyle = this.getChartdataset().getDataSeries(scope, serieid).getStyle(scope);
		return switch (theStyle) {
			case IKeyword.SPLINE -> new XYSplineRenderer();
			case IKeyword.STEP -> new XYStepRenderer();
			case IKeyword.DOT -> new XYShapeRenderer();
			case IKeyword.WHISKER -> new XYBoxAndWhiskerRenderer();
			case IKeyword.AREA -> new XYAreaRenderer();
			case IKeyword.BAR -> new XYBarRenderer();
			case IKeyword.THREE_D -> new XYLineAndShapeRenderer();
			default -> {
				CustomXYErrorRenderer errRenderer = new CustomXYErrorRenderer();
				errRenderer.setMyid(serieid);
				errRenderer.setOutput(this);
				yield errRenderer;
			}
		};
	}

	private void configureLegend(final AbstractXYItemRenderer newr, final ChartDataSeries myserie, final IScope scope) {
		final String legStr = myserie.getSerieLegend(scope) == null ? "" : myserie.getSerieLegend(scope).toString();
		if (StringUtils.isBlank(legStr)) {
			newr.setSeriesVisibleInLegend(0, false);
			return;
		}
		newr.setSeriesVisibleInLegend(0, true);
		newr.setLegendItemLabelGenerator((dataset, series) -> {
			String id = (String) dataset.getSeriesKey(series);
			ChartDataSeries ds = getChartdataset().getDataSeries(scope, id);
			return ds != null && ds.getSerieLegend(scope) != null ? ds.getSerieLegend(scope).toString() : id;
		});
	}

	private void configureErrorRenderer(final CustomXYErrorRenderer xy, final ChartDataSeries myserie, final IScope scope) {
		xy.setDrawYError(myserie.isUseYErrValues());
		xy.setDrawXError(myserie.isUseXErrValues());
		if (myserie.getMysource().isUseSize()) { xy.setUseSize(scope, true); }
	}

	protected void resetRenderer(final IScope scope, final String serieid) {
		if (chart == null) return;
		final AbstractXYItemRenderer newr = (AbstractXYItemRenderer) this.getOrCreateRenderer(scope, serieid);
		newr.setDefaultCreateEntities(true);

		final ChartDataSeries myserie = this.getChartdataset().getDataSeries(scope, serieid);
		if (myserie == null) return;

		configureLegend(newr, myserie, scope);

		if (newr instanceof XYLineAndShapeRenderer xy) {
			xy.setSeriesLinesVisible(0, myserie.getMysource().showLine);
			xy.setSeriesShapesFilled(0, myserie.getMysource().fillMarker);
			xy.setSeriesShapesVisible(0, myserie.getMysource().useMarker);
		}

		if (newr instanceof XYShapeRenderer xy && !myserie.getMysource().fillMarker) {
			xy.setUseFillPaint(false);
		}

		if (myserie.getMycolor() != null) { newr.setSeriesPaint(0, IColor.toAWTColor(myserie.getMycolor())); }

		float thickness = Cast.asFloat(scope, myserie.getLineThickness().value(scope)).floatValue();
		newr.setSeriesStroke(0, getStroke(thickness));

		if (newr instanceof CustomXYErrorRenderer xy) {
			configureErrorRenderer(xy, myserie, scope);
		}

		String markerShape = myserie.getMysource().getUniqueMarkerName();
		if (markerShape == null && myserie.getMysource().useMarker) {
			markerShape = "default";
		}
		if (markerShape != null) {
			setSerieMarkerShape(scope, myserie.getName(), markerShape);
		}
	}

	@Override
	protected void clearDataSet(final IScope scope) {
		super.clearDataSet(scope);
		if (chart == null) return;
		final XYPlot plot = (XYPlot) this.chart.getPlot();
		for (int i = plot.getDatasetCount() - 1; i >= 1; i--) {
			plot.setDataset(i, null);
			plot.setRenderer(i, null);
		}
		((PrimitiveIntervalXYDataset) jfreedataset.get(0)).clear();
		jfreedataset.clear();
		jfreedataset.add(0, new PrimitiveIntervalXYDataset());
		plot.setDataset((PrimitiveIntervalXYDataset) jfreedataset.get(0));
		plot.setRenderer(0, null);
		idPosition.clear();
		rendererSet.clear();
		markerScale.clear();
		syncedClearGeneration.clear();
	}

	@Override
	protected void createNewSerie(final IScope scope, final String serieid) {
		if (chart == null) return;
		final XYPlot plot = (XYPlot) this.chart.getPlot();
		final PrimitiveIntervalXYDataset firstdataset = (PrimitiveIntervalXYDataset) plot.getDataset();

		if (!idPosition.containsKey(serieid)) {
			if (firstdataset.getSeriesCount() == 0) {
				firstdataset.setSeriesKey(serieid);
				plot.setDataset(0, firstdataset);
			} else {
				final PrimitiveIntervalXYDataset newdataset = new PrimitiveIntervalXYDataset(serieid);
				jfreedataset.add(newdataset);
				plot.setDataset(jfreedataset.size() - 1, newdataset);
			}
			plot.setRenderer(jfreedataset.size() - 1, (XYItemRenderer) getOrCreateRenderer(scope, serieid));
			idPosition.put(serieid, jfreedataset.size() - 1);
		}
	}

	private void appendIntervalPoint(final PrimitiveIntervalXYDataset serie, final ChartDataSeries dataserie,
			final double xVal, final double yVal, final int i, final boolean useXErr, final boolean useYErr) {
		if (!useXErr && !useYErr) {
			serie.append(xVal, yVal);
		} else {
			final double xLo = useXErr ? dataserie.xerrvaluesmin.get(i) : xVal;
			final double xHi = useXErr ? dataserie.xerrvaluesmax.get(i) : xVal;
			final double yLo = useYErr ? dataserie.yerrvaluesmin.get(i) : yVal;
			final double yHi = useYErr ? dataserie.yerrvaluesmax.get(i) : yVal;
			serie.append(xVal, xLo, xHi, yVal, yLo, yHi, useXErr, useYErr);
		}
	}

	@SuppressWarnings ("unchecked")
	@Override
	protected void resetSerie(final IScope scope, final String serieid) {
		if (chart == null) return;
		final ChartDataSeries dataserie = chartdataset.getDataSeries(scope, serieid);
		if (dataserie == null || !idPosition.containsKey(dataserie.getSerieId(scope))) return;

		final PrimitiveIntervalXYDataset serie =
				(PrimitiveIntervalXYDataset) jfreedataset.get(idPosition.get(dataserie.getSerieId(scope)));
		final DoubleList xValues = dataserie.getXValues(scope);
		final DoubleList yValues = dataserie.getYValues(scope);
		final DoubleList sValues = dataserie.getSValues(scope);
		boolean secondaxis = dataserie.getMysource().getUseSecondYAxis(scope);
		if (secondaxis) { this.setUseSecondYAxis(scope, true); }

		if (xValues.isEmpty()) {
			if (serie.getItemCount(0) > 0) {
				serie.clear();
				serie.notifyChanged();
			}
			syncedClearGeneration.remove(serieid);
		} else {
			final NumberAxis domainAxis = (NumberAxis) ((XYPlot) this.chart.getPlot()).getDomainAxis();
			final NumberAxis rangeAxis = (NumberAxis) ((XYPlot) this.chart.getPlot()).getRangeAxis(0);
			final int ids = idPosition.get(dataserie.getSerieId(scope));
			((XYPlot) this.chart.getPlot()).mapDatasetToRangeAxis(ids, secondaxis ? 1 : 0);
			domainAxis.setAutoRange(false);
			rangeAxis.setAutoRange(false);

			final int total = xValues.size();
			final int stride = total > 3000 ? total / 2000 : 1;
			final int existing = serie.getItemCount(0);
			final long gen = dataserie.getClearGeneration();
			final Long syncedGen = syncedClearGeneration.get(serieid);
			final boolean useXErr = dataserie.isUseXErrValues();
			final boolean useYErr = dataserie.isUseYErrValues();
			final boolean canAppend = stride == 1 && !dataserie.isOngoing_update() && syncedGen != null
					&& syncedGen.longValue() == gen && existing <= total;
			if (canAppend) {
				if (existing < total) {
					serie.ensureCapacity(total, useXErr, useYErr);
					for (int i = existing; i < total; i++) {
						appendIntervalPoint(serie, dataserie, xValues.get(i), yValues.get(i), i, useXErr, useYErr);
					}
					serie.notifyChanged();
				}
			} else {
				serie.clear();
				final int expected = stride == 1 ? total : (total + stride - 1) / stride + 1;
				serie.ensureCapacity(expected, useXErr, useYErr);
				for (int i = 0; i < total; i += stride) {
					appendIntervalPoint(serie, dataserie, xValues.get(i), yValues.get(i), i, useXErr, useYErr);
				}
				if (stride > 1 && (total - 1) % stride != 0) {
					int last = total - 1;
					appendIntervalPoint(serie, dataserie, xValues.get(last), yValues.get(last), last, useXErr, useYErr);
				}
				serie.notifyChanged();
				if (stride == 1 && !dataserie.isOngoing_update()) {
					syncedClearGeneration.put(serieid, gen);
				} else {
					syncedClearGeneration.remove(serieid);
				}
			}
		}
		if (!sValues.isEmpty()) {
			markerScale.remove(serieid);
			markerScale.put(serieid, sValues.clone());
		}
		this.resetRenderer(scope, serieid);
	}

	public NumberAxis formatYAxis(final IScope scope, final NumberAxis axis) {
		return formatYAxis(scope, axis, false);
	}

	public NumberAxis formatYAxis(final IScope scope, final NumberAxis axis, final boolean isSecondAxis) {
		if (axis == null) return axis;
		Color ac = IColor.toAWTColor(properties.getAxesColor());
		axis.setAxisLinePaint(ac);
		axis.setTickLabelFont(properties.getTickFont());
		axis.setLabelFont(properties.getLabelFont());
		if (properties.getTextColor() != null) {
			Color tc = IColor.toAWTColor(properties.getTextColor());
			axis.setLabelPaint(tc);
			axis.setTickLabelPaint(tc);
		}
		boolean visible = isSecondAxis ? this.getY2TickValueVisible(scope) : this.getYTickValueVisible(scope);
		axis.setTickMarksVisible(visible);
		axis.setTickLabelsVisible(visible);
		return axis;
	}

	private void configureXAxis(final IScope scope, final NumberAxis domainAxis, final Color tc) {
		if (!properties.isUseXRangeInterval() && !properties.isUseXRangeMinMax() && !properties.isUseXMin() && !properties.isUseXMax()) {
			domainAxis.setAutoRange(true);
		}
		if (properties.isUseXRangeInterval()) {
			domainAxis.setFixedAutoRange(properties.getXRangeInterval());
			domainAxis.setAutoRangeMinimumSize(properties.getXRangeInterval());
			domainAxis.setAutoRange(true);
		}
		if (properties.isUseXRangeMinMax()) {
			double max = properties.getXRangeMax();
			double min = properties.getXRangeMin();
			if (max - min > 0) { domainAxis.setRange(min, max); } else { domainAxis.setAutoRange(true); }
		}
		if ((properties.isUseXMin() || properties.isUseXMax()) && !properties.isUseXRangeMinMax()) {
			applyXSingleBounds(scope, domainAxis);
		}
		if (properties.isXTickLineVisible()) {
			if (tc != null) ((XYPlot) this.chart.getPlot()).setDomainGridlinePaint(tc);
			if (properties.getXTickUnit() > 0) {
				domainAxis.setTickUnit(new NumberTickUnit(properties.getXTickUnit()));
				((XYPlot) this.chart.getPlot()).setDomainGridlinesVisible(true);
			} else {
				((XYPlot) this.chart.getPlot()).setDomainGridlinesVisible(properties.isGridLinesVisible());
			}
		} else {
			((XYPlot) this.chart.getPlot()).setDomainGridlinesVisible(false);
		}
		if (properties.getXLabel() != null && !properties.getXLabel().isEmpty()) { domainAxis.setLabel(properties.getXLabel()); }
		if (!properties.isXTickValueVisible()) {
			domainAxis.setTickMarksVisible(false);
			domainAxis.setTickLabelsVisible(false);
		}
	}

	private void configureYAxis(final IScope scope, final NumberAxis rangeAxis, final Color tc) {
		if (!properties.isUseYRangeInterval() && !properties.isUseYRangeMinMax() && !properties.isUseYMin() && !properties.isUseYMax()) {
			rangeAxis.setAutoRange(true);
		}
		if (properties.isUseYRangeInterval()) {
			rangeAxis.setFixedAutoRange(properties.getYRangeInterval());
			rangeAxis.setAutoRangeMinimumSize(properties.getYRangeInterval());
			rangeAxis.setAutoRange(true);
		}
		if (properties.isUseYRangeMinMax()) {
			double max = properties.getYRangeMax();
			double min = properties.getYRangeMin();
			if (max - min > 0) { rangeAxis.setRange(min, max); } else { rangeAxis.setAutoRange(true); }
		}
		if ((properties.isUseYMin() || properties.isUseYMax()) && !properties.isUseYRangeMinMax()) {
			applyYSingleBounds(scope, rangeAxis);
		}
		if (properties.isYTickLineVisible()) {
			if (tc != null) ((XYPlot) this.chart.getPlot()).setRangeGridlinePaint(tc);
			if (properties.getYTickUnit() > 0) {
				rangeAxis.setTickUnit(new NumberTickUnit(properties.getYTickUnit()));
				((XYPlot) this.chart.getPlot()).setRangeGridlinesVisible(true);
			} else {
				((XYPlot) this.chart.getPlot()).setRangeGridlinesVisible(properties.isGridLinesVisible());
			}
		} else {
			((XYPlot) this.chart.getPlot()).setRangeGridlinesVisible(false);
		}
		if (properties.getYLabel() != null && !properties.getYLabel().isEmpty()) { rangeAxis.setLabel(properties.getYLabel()); }
	}

	private void configureY2Axis(final IScope scope, final NumberAxis range2Axis, final Color tc) {
		if (!properties.isUseY2RangeInterval() && !properties.isUseY2RangeMinMax()) { range2Axis.setAutoRange(true); }
		if (properties.isUseY2RangeInterval()) {
			range2Axis.setFixedAutoRange(properties.getY2RangeInterval());
			range2Axis.setAutoRangeMinimumSize(properties.getY2RangeInterval());
			range2Axis.setAutoRange(true);
		}
		if (properties.isUseY2RangeMinMax()) {
			double max = properties.getY2RangeMax();
			double min = properties.getY2RangeMin();
			if (max - min > 0) { range2Axis.setRange(min, max); } else { range2Axis.setAutoRange(true); }
		}
		if (properties.isYTickLineVisible()) {
			if (tc != null) ((XYPlot) this.chart.getPlot()).setRangeGridlinePaint(tc);
			if (properties.getY2TickUnit() > 0) {
				range2Axis.setTickUnit(new NumberTickUnit(properties.getY2TickUnit()));
				((XYPlot) this.chart.getPlot()).setRangeGridlinesVisible(true);
			} else {
				((XYPlot) this.chart.getPlot()).setRangeGridlinesVisible(properties.isGridLinesVisible());
			}
		} else {
			((XYPlot) this.chart.getPlot()).setRangeGridlinesVisible(false);
		}
		if (properties.getY2Label() != null && !properties.getY2Label().isEmpty()) {
			range2Axis.setLabel(properties.getY2Label());
		}
	}

	@Override
	public void resetAxes(final IScope scope) {
		if (chart == null) return;
		XYPlot plot = (XYPlot) this.chart.getPlot();
		NumberAxis domainAxis = (NumberAxis) plot.getDomainAxis();
		NumberAxis rangeAxis = (NumberAxis) plot.getRangeAxis();
		NumberAxis range2Axis = rangeAxis;
		boolean secondaxis = properties.isUseSecondYAxis();

		if (secondaxis) {
			range2Axis = (NumberAxis) plot.getRangeAxis(1);
			if (range2Axis == null) {
				range2Axis = new NumberAxis("");
				plot.setRangeAxis(1, range2Axis);
			}
			formatYAxis(scope, range2Axis, true);
		}

		if (properties.isXLogscale()) {
			LogarithmicAxis logAxis = new LogarithmicAxis(domainAxis.getLabel());
			logAxis.setAllowNegativesFlag(true);
			plot.setDomainAxis(logAxis);
			domainAxis = logAxis;
		}
		if (properties.isYLogscale()) {
			LogarithmicAxis logAxis = new LogarithmicAxis(rangeAxis.getLabel());
			logAxis.setAllowNegativesFlag(true);
			formatYAxis(scope, logAxis, false);
			plot.setRangeAxis(logAxis);
			rangeAxis = logAxis;
		} else {
			formatYAxis(scope, rangeAxis, false);
		}
		if (secondaxis && properties.isY2Logscale()) {
			LogarithmicAxis logAxis = new LogarithmicAxis(range2Axis.getLabel());
			logAxis.setAllowNegativesFlag(true);
			formatYAxis(scope, logAxis, true);
			plot.setRangeAxis(1, logAxis);
			range2Axis = logAxis;
		}

		Color tc = properties.getTickColor() != null ? IColor.toAWTColor(properties.getTickColor()) : null;
		configureXAxis(scope, domainAxis, tc);
		configureYAxis(scope, rangeAxis, tc);
		if (secondaxis) { configureY2Axis(scope, range2Axis, tc); }

		if ("none".equals(properties.getSeriesLabelPosition()) && this.chart.getLegend() != null) {
			this.chart.getLegend().setVisible(false);
		}
	}

	@Override
	public void setSerieMarkerShape(final IScope scope, final String serieid, final String markershape) {
		if (markershape == null) return;
		final AbstractXYItemRenderer newr = (AbstractXYItemRenderer) this.getOrCreateRenderer(scope, serieid);
		int seriesIndex = idPosition.getOrDefault(serieid, 0);
		Shape baseShape = ChartDataStatement.MARKER_EMPTY.equals(markershape) ? null : switch (markershape) {
			case ChartDataStatement.MARKER_CIRCLE -> defaultmarkers[1];
			case ChartDataStatement.MARKER_UP_TRIANGLE -> defaultmarkers[2];
			case ChartDataStatement.MARKER_DIAMOND -> defaultmarkers[3];
			case ChartDataStatement.MARKER_HOR_RECTANGLE -> defaultmarkers[4];
			case ChartDataStatement.MARKER_DOWN_TRIANGLE -> defaultmarkers[5];
			case ChartDataStatement.MARKER_HOR_ELLIPSE -> defaultmarkers[6];
			case ChartDataStatement.MARKER_RIGHT_TRIANGLE -> defaultmarkers[7];
			case ChartDataStatement.MARKER_VERT_RECTANGLE -> defaultmarkers[8];
			case ChartDataStatement.MARKER_LEFT_TRIANGLE -> defaultmarkers[9];
			case "default" -> defaultmarkers[seriesIndex % defaultmarkers.length];
			default -> defaultmarkers[0];
		};

		Shape myshape = baseShape;
		if (myshape != null && getChartdataset() != null) {
			ChartDataSeries myserie = getChartdataset().getDataSeries(scope, serieid);
			if (myserie != null && !myserie.getMysource().isUseSize()) {
				float thickness = Cast.asFloat(scope, myserie.getLineThickness().value(scope)).floatValue();
				if (thickness > 1.0f) {
					double scaleFactor = thickness * 1.25;
					AffineTransform at = AffineTransform.getScaleInstance(scaleFactor, scaleFactor);
					myshape = at.createTransformedShape(baseShape);
				}
			}
		}

		if (newr instanceof XYLineAndShapeRenderer serierenderer) {
			if (myshape == null) {
				serierenderer.setSeriesShapesVisible(0, false);
			} else {
				serierenderer.setSeriesShape(0, myshape);
			}
		} else if (newr instanceof XYShapeRenderer serierenderer) {
			if (myshape != null) {
				serierenderer.setSeriesShape(0, myshape);
			}
		}
	}

	@Override
	public void setUseSize(final IScope scope, final String name, final boolean b) {
		final AbstractXYItemRenderer newr = (AbstractXYItemRenderer) this.getOrCreateRenderer(scope, name);
		if (newr instanceof CustomXYErrorRenderer xy) { xy.setUseSize(scope, b); }
	}

	@Override
	protected void initRenderer(final IScope scope) {
		if (chart == null) return;
		final XYPlot plot = (XYPlot) this.chart.getPlot();
		defaultrenderer = new CustomXYErrorRenderer();
		plot.setRenderer((CustomXYErrorRenderer) defaultrenderer);
	}

	@Override
	public void setUseXLabels(final IScope scope, final IExpression<?> expval) {
		if (chart == null) return;
		final XYPlot pp = (XYPlot) chart.getPlot();
		((NumberAxis) pp.getDomainAxis()).setNumberFormatOverride(new CategoryNumberFormat(chartdataset));
	}

	private static class CategoryNumberFormat extends NumberFormat {
		private ChartDataSet source;
		private DoubleList values;
		private List<String> categories;

		CategoryNumberFormat(final ChartDataSet source) { this.source = source; }

		@Override
		public Object clone() {
			final CategoryNumberFormat copy = (CategoryNumberFormat) super.clone();
			copy.values = (source == null ? values : source.XSeriesValues).clone();
			copy.categories = new ArrayList<>(source == null ? categories : source.Xcategories);
			copy.source = null;
			return copy;
		}

		@Override
		public StringBuffer format(final double number, final StringBuffer toAppendTo, final FieldPosition pos) {
			final DoubleList x = source == null ? values : source.XSeriesValues;
			final List<String> labels = source == null ? categories : source.Xcategories;
			final int ind = x.indexOf(number);
			if (ind >= 0 && ind < labels.size()) return new StringBuffer(labels.get(ind));
			return new StringBuffer();
		}

		@Override
		public StringBuffer format(final long number, final StringBuffer toAppendTo, final FieldPosition pos) {
			return new StringBuffer("n" + number);
		}

		@Override
		public Number parse(final String source, final ParsePosition parsePosition) { return null; }
	}

	@Override
	public void initChart(final IScope scope, final String chartname) {
		super.initChart(scope, chartname);
		if (chart == null) return;
		Color ac = IColor.toAWTColor(properties.getAxesColor());
		final XYPlot pp = (XYPlot) chart.getPlot();
		pp.setDomainGridlinePaint(ac);
		pp.setRangeGridlinePaint(ac);
		pp.setDomainCrosshairPaint(ac);
		pp.setRangeCrosshairPaint(ac);
		pp.setAxisOffset(new RectangleInsets(5.0, 5.0, 5.0, 5.0));
		pp.setDomainCrosshairVisible(false);
		pp.setRangeCrosshairVisible(false);

		pp.getDomainAxis().setAxisLinePaint(ac);
		pp.getDomainAxis().setTickLabelFont(properties.getTickFont());
		pp.getDomainAxis().setLabelFont(properties.getLabelFont());
		if (properties.getTextColor() != null) {
			Color tc = IColor.toAWTColor(properties.getTextColor());
			pp.getDomainAxis().setLabelPaint(tc);
			pp.getDomainAxis().setTickLabelPaint(tc);
		}

		NumberAxis axis = (NumberAxis) pp.getRangeAxis();
		axis = formatYAxis(scope, axis);
		pp.setRangeAxis(axis);
		if (properties.getYTickUnit() > 0) {
			((NumberAxis) pp.getRangeAxis()).setTickUnit(new NumberTickUnit(properties.getYTickUnit()));
			pp.setRangeGridlinesVisible(true);
		} else {
			pp.setRangeGridlinesVisible(properties.isGridLinesVisible());
		}

		if (type == ChartOutput.SERIES_CHART && properties.getXLabel() == null) { properties.setXLabel("time"); }
		if (!properties.isXTickValueVisible()) {
			pp.getDomainAxis().setTickMarksVisible(false);
			pp.getDomainAxis().setTickLabelsVisible(false);
		}
	}


}
