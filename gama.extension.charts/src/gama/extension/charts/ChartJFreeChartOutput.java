/*******************************************************************************************************
 *
 * ChartJFreeChartOutput.java, in gama.extension.charts, is part of the source code of the GAMA modeling and simulation platform.
 *
 * (c) 2007-2026 UMI 209 UMMISCO IRD/SU & Partners (IRIT, MIAT, ESPACE-DEV, CTU)
 *
 * Visit https://github.com/gama-platform/gama for license information and contacts.
 *
 ********************************************************************************************************/
package gama.extension.charts;

import java.awt.AlphaComposite;
import java.awt.Color;
import java.awt.Font;
import java.awt.Graphics2D;
import java.awt.Point;
import java.awt.RenderingHints;
import java.awt.Shape;
import java.awt.geom.Rectangle2D;
import java.awt.image.BufferedImage;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.concurrent.atomic.AtomicLong;

import org.apache.commons.lang3.StringUtils;
import org.jfree.chart.ChartRenderingInfo;
import org.jfree.chart.JFreeChart;
import org.jfree.chart.annotations.XYTitleAnnotation;
import org.jfree.chart.axis.NumberAxis;
import org.jfree.chart.axis.ValueAxis;
import org.jfree.chart.block.BlockBorder;
import org.jfree.chart.entity.CategoryItemEntity;
import org.jfree.chart.entity.ChartEntity;
import org.jfree.chart.entity.PieSectionEntity;
import org.jfree.chart.entity.XYItemEntity;
import org.jfree.chart.event.ChartProgressEvent;
import org.jfree.chart.event.ChartProgressListener;
import org.jfree.chart.plot.Plot;
import org.jfree.chart.plot.XYPlot;
import org.jfree.chart.renderer.AbstractRenderer;
import org.jfree.chart.renderer.xy.XYErrorRenderer;
import org.jfree.chart.title.LegendTitle;
import org.jfree.chart.ui.HorizontalAlignment;
import org.jfree.chart.ui.RectangleAnchor;
import org.jfree.chart.ui.RectangleEdge;
import org.jfree.chart.ui.RectangleInsets;
import org.jfree.chart.ui.VerticalAlignment;
import org.jfree.data.category.CategoryDataset;
import org.jfree.data.general.Dataset;
import org.jfree.data.general.PieDataset;
import org.jfree.data.xy.XYDataset;

import gama.annotations.constants.IKeyword;
import gama.api.GAMA;
import gama.api.gaml.expressions.IExpression;
import gama.api.gaml.types.Cast;
import gama.api.runtime.scope.IScope;
import gama.api.types.color.IColor;
import gama.api.ui.displays.IChartPainter;
import gama.api.ui.displays.IDisplaySurface;
import gama.gaml.operators.Colors;

/**
 * Base JFreeChart implementation of ChartOutput.
 */
public class ChartJFreeChartOutput extends ChartOutput implements ChartProgressListener {

	/** The lock. */
	protected final Object lock = new Object();

	private final Object renderLock = new Object();
	private final AtomicLong chartRevision = new AtomicLong();
	private long renderedRevision = -1;
	private boolean renderedNativeMode;
	private final AWTChartPainter awtPainter = new AWTChartPainter();

	/** The Constant defaultmarkers. */
	public static final Shape[] defaultmarkers =
			org.jfree.chart.plot.DefaultDrawingSupplier.createStandardSeriesShapes();

	/** The old anti alias. */
	protected boolean oldAntiAlias;

	/** The info. */
	public final ChartRenderingInfo info = new ChartRenderingInfo();

	/** The jfreedataset. */
	protected final List<Dataset> jfreedataset = new ArrayList<>();

	/** The chart. */
	protected JFreeChart chart = null;

	/** The area. */
	protected final Rectangle2D area = new Rectangle2D.Double();

	/** The back image. */
	protected BufferedImage frontImage, backImage;

	/** The defaultrenderer. */
	protected AbstractRenderer defaultrenderer;

	/** The id position. */
	protected final HashMap<String, Integer> idPosition = new HashMap<>();

	/** The renderer set. */
	protected final HashMap<String, AbstractRenderer> rendererSet = new HashMap<>();

	/** The nbseries. */
	protected int nbseries = 0;

	/** Re-entrancy guard while lazily materializing {@link #chart} after native GPU deferral. */
	private boolean jfreeMaterializing;

	/** True when {@link #chartdataset} has advanced while JFreeChart dataset synchronization was bypassed. */
	private boolean jfreeDirty;

	/** The Constant STROKE_CACHE. */
	private static final java.util.concurrent.ConcurrentHashMap<Float, java.awt.BasicStroke> STROKE_CACHE =
			new java.util.concurrent.ConcurrentHashMap<>();

	/** Minimum interval between background chart rasterizations (~25 Hz) so fast simulations do not burn GB/s copying unseen frames. */
	private static final long MIN_ASYNC_RASTER_INTERVAL_NANOS = 40_000_000L;

	/** Shared daemon worker offloading live GUI chart rasterization from the simulation thread. */
	private static final java.util.concurrent.ScheduledThreadPoolExecutor CHART_RASTER_EXECUTOR =
			createChartRasterExecutor();

	private static java.util.concurrent.ScheduledThreadPoolExecutor createChartRasterExecutor() {
		final var exec = new java.util.concurrent.ScheduledThreadPoolExecutor(2, r -> {
			final Thread t = new Thread(r, "GAMA-ChartRasterizer");
			t.setDaemon(true);
			return t;
		});
		exec.setKeepAliveTime(30L, java.util.concurrent.TimeUnit.SECONDS);
		exec.allowCoreThreadTimeOut(true);
		exec.setRemoveOnCancelPolicy(true);
		return exec;
	}

	private record CachedPixels(gama.api.ui.displays.PixelDrawing pixels, long revision, int width, int height,
			int rasterWidth, int rasterHeight, boolean antiAlias, boolean nativeMode) {
		boolean matchesGeometry(final int w, final int h, final int rw, final int rh, final boolean aa,
				final boolean nativeRenderer) {
			return width == w && height == h && rasterWidth == rw && rasterHeight == rh && antiAlias == aa
					&& nativeMode == nativeRenderer;
		}
	}

	private volatile CachedPixels cachedPixels;
	private volatile long lastAsyncRasterNanos;
	private final java.util.concurrent.atomic.AtomicBoolean asyncRasterPending =
			new java.util.concurrent.atomic.AtomicBoolean();

	/**
	 * Gets the stroke.
	 *
	 * @param thickness
	 *            the thickness
	 * @return the stroke
	 */
	public static java.awt.BasicStroke getStroke(final float thickness) {
		return STROKE_CACHE.computeIfAbsent(thickness,
				t -> new java.awt.BasicStroke(t, java.awt.BasicStroke.CAP_ROUND, java.awt.BasicStroke.JOIN_ROUND));
	}

	/**
	 * Instantiates a new chart J free chart output.
	 *
	 * @param scope
	 *            the scope
	 * @param name
	 *            the name
	 * @param typeexp
	 *            the typeexp
	 */
	public ChartJFreeChartOutput(final IScope scope, final String name, final IExpression<?> typeexp) {
		super(scope, name, typeexp);
	}

	/**
	 * Factory method to instantiate specific JFreeChart chart output based on type.
	 */
	public static ChartJFreeChartOutput createChartOutput(final IScope scope, final String name,
			final IExpression<?> typeexp) {
		if (typeexp != null) {
			final String t = Cast.asString(scope, typeexp.value(scope));
			return switch (t) {
				case IKeyword.HISTOGRAM -> new ChartJFreeChartOutputHistogram(scope, name, typeexp);
				case IKeyword.PIE -> new ChartJFreeChartOutputPie(scope, name, typeexp);
				case IKeyword.RADAR -> new ChartJFreeChartOutputRadar(scope, name, typeexp);
				case IKeyword.HEATMAP -> new ChartJFreeChartOutputHeatmap(scope, name, typeexp);
				case IKeyword.BOX_WHISKER -> new ChartJFreeChartOutputBoxAndWhiskerCategory(scope, name, typeexp);
				default -> new ChartJFreeChartOutputScatter(scope, name, typeexp);
			};
		}
		return new ChartJFreeChartOutputScatter(scope, name, typeexp);
	}

	@Override
	public Object getNativeChart() {
		synchronized (lock) {
			ensureJFreeChartReady(null);
			return chart;
		}
	}

	/** Returns {@code true} when GAMA's native vector chart renderer is active for this chart kind. */
	protected boolean isNativeRendererEnabled() {
		return NativeChartRenderer.isEnabled(type);
	}

	/**
	 * Returns {@code true} when JFreeChart construction and per-step dataset copying can be skipped because the chart
	 * renders through GAMA's native vector pipeline ({@code GL4ChartPainter} on OpenGL4 or {@code AWTChartPainter} on
	 * Java2D, legacy OpenGL, and headless image exports).
	 */
	protected boolean shouldDeferJFreeChart(final IScope scope) {
		return !jfreeMaterializing && isNativeRendererEnabled();
	}

	private IScope resolveFallbackScope(final IScope candidate) {
		if (candidate != null) return candidate;
		if (hostDisplayOutput != null && hostDisplayOutput.getScope() != null) return hostDisplayOutput.getScope();
		return GAMA.getRuntimeScope();
	}

	/**
	 * Lazily constructs {@link #chart} and synchronizes {@link #jfreedataset} from {@link #chartdataset} if raster
	 * fallback, {@link #getNativeChart()}, or toggling off {@link ChartPreferences#CHART_NATIVE_OPENGL} requests it.
	 * Must be called while holding {@link #lock}.
	 */
	private void ensureJFreeChartReady(final IScope candidateScope) {
		if (chart != null && !jfreeDirty) return;
		final IScope syncScope = resolveFallbackScope(candidateScope);
		final boolean wasMaterializing = jfreeMaterializing;
		jfreeMaterializing = true;
		try {
			if (chart == null) {
				jfreedataset.clear();
				idPosition.clear();
				rendererSet.clear();
				nbseries = 0;
				createChart(syncScope);
				initChart(syncScope, chname);
				if (chartdataset != null && chartdataset.useXLabels) {
					setUseXLabels(syncScope, chartdataset.xlabels);
				}
				if (chartdataset != null && chartdataset.useYLabels) {
					setUseYLabels(syncScope, chartdataset.ylabels);
				}
				initChart_post_data_init(syncScope);
				jfreeDirty = true;
			}
			if (jfreeDirty && chart != null && chartdataset != null) {
				chart.setNotify(false);
				try {
					configureChartBackgrounds();
					chartdataset.doResetAll(syncScope, lastUpdateCycle);
					clearDataSet(syncScope);
					for (final String serieid : chartdataset.getDataSeriesIds(syncScope)) {
						createNewSerie(syncScope, serieid);
					}
					preResetSeries(syncScope);
					for (final String serieid : chartdataset.getDataSeriesIds(syncScope)) {
						resetSerie(syncScope, serieid);
					}
					for (final var entry : chartdataset.getSerieRemovalDate().entrySet()) {
						if (entry.getValue() >= 0) { entry.setValue(-1); }
					}
					for (final var entry : chartdataset.getSerieCreationDate().entrySet()) {
						if (entry.getValue() >= lastUpdateCycle) { entry.setValue(lastUpdateCycle - 1); }
					}
					resetAxes(syncScope);
					updateLegendVisibility(syncScope);
				} finally {
					chart.setNotify(true);
				}
				jfreeDirty = false;
				chartRevision.incrementAndGet();
			}
		} finally {
			jfreeMaterializing = wasMaterializing;
		}
	}

	@Override
	public boolean drawsDirectly() {
		return true;
	}

	@Override
	public gama.api.ui.displays.PixelDrawing getPixelDrawing(final int sizeX, final int sizeY, final int rasterWidth,
			final int rasterHeight, final boolean antiAlias, final boolean allowAsync) {
		final boolean nativeMode = isNativeRendererEnabled();
		final long rev = chartRevision.get();
		final CachedPixels cached = cachedPixels;
		if (cached != null && cached.revision() == rev
				&& cached.matchesGeometry(sizeX, sizeY, rasterWidth, rasterHeight, antiAlias, nativeMode))
			return cached.pixels();
		if (allowAsync && cached != null
				&& cached.matchesGeometry(sizeX, sizeY, rasterWidth, rasterHeight, antiAlias, nativeMode)) {
			scheduleAsyncRaster(sizeX, sizeY, rasterWidth, rasterHeight, antiAlias, nativeMode);
			return cached.pixels();
		}
		return renderPixelsSync(sizeX, sizeY, rasterWidth, rasterHeight, antiAlias);
	}

	private void scheduleAsyncRaster(final int sizeX, final int sizeY, final int rasterWidth, final int rasterHeight,
			final boolean antiAlias, final boolean nativeMode) {
		if (!asyncRasterPending.compareAndSet(false, true)) return;
		final Runnable task = () -> {
			try {
				renderPixelsSync(sizeX, sizeY, rasterWidth, rasterHeight, antiAlias);
			} finally {
				lastAsyncRasterNanos = System.nanoTime();
				asyncRasterPending.set(false);
				// Coalesce trailing updates: if the chart changed while we were rasterizing, schedule one more pass
				// after the throttle window so paused simulations always display the latest revision without spinning.
				final CachedPixels latest = cachedPixels;
				if ((chart != null || isNativeRendererEnabled()) && latest != null
						&& latest.revision() != chartRevision.get()
						&& latest.matchesGeometry(sizeX, sizeY, rasterWidth, rasterHeight, antiAlias, nativeMode)) {
					scheduleAsyncRaster(sizeX, sizeY, rasterWidth, rasterHeight, antiAlias, nativeMode);
				}
			}
		};
		final long remainingNanos = MIN_ASYNC_RASTER_INTERVAL_NANOS - (System.nanoTime() - lastAsyncRasterNanos);
		if (remainingNanos <= 0L) {
			CHART_RASTER_EXECUTOR.execute(task);
		} else {
			CHART_RASTER_EXECUTOR.schedule(task, remainingNanos, java.util.concurrent.TimeUnit.NANOSECONDS);
		}
	}

	private gama.api.ui.displays.PixelDrawing renderPixelsSync(final int sizeX, final int sizeY, final int rasterWidth,
			final int rasterHeight, final boolean antiAlias) {
		synchronized (renderLock) {
			final boolean nativeMode = isNativeRendererEnabled();
			final long beforeRev = chartRevision.get();
			final CachedPixels cached = cachedPixels;
			if (cached != null && cached.revision() == beforeRev
					&& cached.matchesGeometry(sizeX, sizeY, rasterWidth, rasterHeight, antiAlias, nativeMode))
				return cached.pixels();
			final BufferedImage img = getImage(sizeX, sizeY, rasterWidth, rasterHeight, antiAlias);
			if (img == null) return null;
			final gama.api.ui.displays.PixelDrawing pixels = gama.api.ui.displays.PixelDrawing.fromImage(img);
			final long rev = renderedRevision >= 0 ? renderedRevision : beforeRev;
			cachedPixels = new CachedPixels(pixels, rev, sizeX, sizeY, rasterWidth, rasterHeight, antiAlias,
					nativeMode);
			return pixels;
		}
	}

	@Override
	public BufferedImage getImage(final int sizeX, final int sizeY, final boolean antiAlias) {
		return getImage(sizeX, sizeY, sizeX, sizeY, antiAlias);
	}

	@Override
	public BufferedImage getImage(final int sizeX, final int sizeY, final int rasterWidth, final int rasterHeight,
			final boolean antiAlias) {
		synchronized (renderLock) {
			if (isNativeRendererEnabled()) {
				return renderNativeImage(sizeX, sizeY, rasterWidth, rasterHeight, antiAlias);
			}
			final JFreeChart renderingChart;
			final long revision;
			synchronized (lock) {
				ensureJFreeChartReady(null);
				if (chart == null) return null;
				revision = chartRevision.get();
				if (frontImage != null && !renderedNativeMode && renderedRevision == revision
						&& (int) area.getWidth() == sizeX && (int) area.getHeight() == sizeY
						&& frontImage.getWidth() == rasterWidth && frontImage.getHeight() == rasterHeight
						&& oldAntiAlias == antiAlias) return frontImage;
				renderingChart = supportsRenderingSnapshot() ? createRenderingSnapshot() : chart;
				renderedRevision = -1;
				renderedNativeMode = false;
				if (renderingChart == chart) {
					adjustImage(sizeX, sizeY, rasterWidth, rasterHeight, antiAlias, renderingChart);
				}
			}
			if (renderingChart != chart) {
				adjustImage(sizeX, sizeY, rasterWidth, rasterHeight, antiAlias, renderingChart);
			}

			final Graphics2D g2D = backImage.createGraphics();
			try {
				g2D.setComposite(AlphaComposite.Clear);
				g2D.fillRect(0, 0, rasterWidth, rasterHeight);
				g2D.setComposite(AlphaComposite.SrcOver);
				g2D.scale((double) rasterWidth / sizeX, (double) rasterHeight / sizeY);
				if (antiAlias) {
					g2D.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON);
					g2D.setRenderingHint(RenderingHints.KEY_TEXT_ANTIALIASING, RenderingHints.VALUE_TEXT_ANTIALIAS_ON);
					g2D.setRenderingHint(RenderingHints.KEY_RENDERING, RenderingHints.VALUE_RENDER_QUALITY);
					g2D.setRenderingHint(RenderingHints.KEY_STROKE_CONTROL, RenderingHints.VALUE_STROKE_PURE);
					g2D.setRenderingHint(RenderingHints.KEY_FRACTIONALMETRICS, RenderingHints.VALUE_FRACTIONALMETRICS_ON);
				}
				if (renderingChart == chart) {
					synchronized (lock) {
						renderingChart.draw(g2D, area, null);
					}
					renderedRevision = revision;
				} else {
					renderingChart.draw(g2D, area, null);
					final BufferedImage previous = frontImage;
					frontImage = backImage;
					backImage = previous;
					renderedRevision = revision;
				}
			} catch (IndexOutOfBoundsException | IllegalArgumentException | NullPointerException e) {
				if (renderingChart != chart) throw e;
				// Legacy charts can still encounter transient dataset updates during rendering.
			} finally {
				g2D.dispose();
			}
			return frontImage;
		}
	}

	/**
	 * Renders the chart via {@link AWTChartPainter} into {@link #backImage} and swaps to {@link #frontImage} for
	 * legacy OpenGL2, headless {@code image}, and CPU snapshot callers. Must be called under {@link #renderLock}.
	 */
	private BufferedImage renderNativeImage(final int sizeX, final int sizeY, final int rasterWidth,
			final int rasterHeight, final boolean antiAlias) {
		if (sizeX <= 0 || sizeY <= 0 || rasterWidth <= 0 || rasterHeight <= 0) return null;
		final long revision = chartRevision.get();
		if (frontImage != null && renderedNativeMode && renderedRevision == revision
				&& (int) area.getWidth() == sizeX && (int) area.getHeight() == sizeY
				&& frontImage.getWidth() == rasterWidth && frontImage.getHeight() == rasterHeight
				&& oldAntiAlias == antiAlias) {
			return frontImage;
		}
		oldAntiAlias = antiAlias;
		area.setRect(0, 0, sizeX, sizeY);
		if (frontImage == null || frontImage.getWidth() != rasterWidth || frontImage.getHeight() != rasterHeight) {
			frontImage = new BufferedImage(rasterWidth, rasterHeight, BufferedImage.TYPE_INT_ARGB);
			backImage = new BufferedImage(rasterWidth, rasterHeight, BufferedImage.TYPE_INT_ARGB);
		}
		final Graphics2D g2D = backImage.createGraphics();
		try {
			g2D.setComposite(AlphaComposite.Clear);
			g2D.fillRect(0, 0, rasterWidth, rasterHeight);
			g2D.setComposite(AlphaComposite.SrcOver);
			g2D.scale((double) rasterWidth / sizeX, (double) rasterHeight / sizeY);
			applyAwtRenderingHints(g2D, antiAlias);
			synchronized (lock) {
				super.drawNative(resolveFallbackScope(null), awtPainter.attach(g2D), sizeX, sizeY, antiAlias);
			}
			final BufferedImage previous = frontImage;
			frontImage = backImage;
			backImage = previous;
			renderedRevision = revision;
			renderedNativeMode = true;
		} finally {
			g2D.dispose();
		}
		return frontImage;
	}

	private static void applyAwtRenderingHints(final Graphics2D g2D, final boolean antiAlias) {
		if (antiAlias) {
			g2D.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON);
			g2D.setRenderingHint(RenderingHints.KEY_TEXT_ANTIALIASING, RenderingHints.VALUE_TEXT_ANTIALIAS_ON);
			g2D.setRenderingHint(RenderingHints.KEY_RENDERING, RenderingHints.VALUE_RENDER_QUALITY);
			g2D.setRenderingHint(RenderingHints.KEY_STROKE_CONTROL, RenderingHints.VALUE_STROKE_PURE);
			g2D.setRenderingHint(RenderingHints.KEY_FRACTIONALMETRICS, RenderingHints.VALUE_FRACTIONALMETRICS_ON);
		} else {
			g2D.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_OFF);
			g2D.setRenderingHint(RenderingHints.KEY_TEXT_ANTIALIASING, RenderingHints.VALUE_TEXT_ANTIALIAS_OFF);
		}
	}

	@Override
	public void draw(final Graphics2D graphics, final Rectangle2D area, final boolean antiAlias) {
		if (graphics == null || area == null) return;
		synchronized (renderLock) {
			if (isNativeRendererEnabled()) {
				final int w = Math.max(1, (int) Math.round(area.getWidth()));
				final int h = Math.max(1, (int) Math.round(area.getHeight()));
				final Graphics2D g2 = (Graphics2D) graphics.create();
				try {
					g2.translate(area.getX(), area.getY());
					applyAwtRenderingHints(g2, antiAlias);
					synchronized (lock) {
						super.drawNative(resolveFallbackScope(null), awtPainter.attach(g2), w, h, antiAlias);
					}
				} finally {
					g2.dispose();
				}
				return;
			}
			final JFreeChart renderingChart;
			synchronized (lock) {
				ensureJFreeChartReady(null);
				if (chart == null) return;
				renderingChart = supportsRenderingSnapshot() ? createRenderingSnapshot() : chart;
				if (renderingChart == chart) {
					renderingChart.draw(graphics, area, null);
					return;
				}
			}
			renderingChart.draw(graphics, area, null);
		}
	}

	protected boolean supportsRenderingSnapshot() { return false; }

	/**
	 * Called with the live-data lock held. The returned chart must not read mutable live state while drawing.
	 */
	protected JFreeChart createRenderingSnapshot() {
		throw new UnsupportedOperationException("Rendering snapshots are not supported by this chart");
	}

	@Override
	public void chartProgress(final ChartProgressEvent event) {
		if (event.getType() == ChartProgressEvent.DRAWING_FINISHED) {
			synchronized (lock) {
				BufferedImage bi = backImage;
				backImage = frontImage;
				frontImage = bi;
			}
		}
	}

	/**
	 * Adjust image.
	 *
	 * @param sizeX
	 *            the size X
	 * @param sizeY
	 *            the size Y
	 * @param antiAlias
	 *            the anti alias
	 */
	private void adjustImage(final int sizeX, final int sizeY, final int rasterWidth, final int rasterHeight,
			final boolean antiAlias, final JFreeChart renderingChart) {
		if (antiAlias != oldAntiAlias || renderingChart != chart) {
			oldAntiAlias = antiAlias;
			renderingChart.setAntiAlias(antiAlias);
			renderingChart.setTextAntiAlias(antiAlias);
		}
		area.setRect(0, 0, sizeX, sizeY);
		if (frontImage == null || frontImage.getWidth() != rasterWidth || frontImage.getHeight() != rasterHeight) {
			frontImage = new BufferedImage(rasterWidth, rasterHeight, BufferedImage.TYPE_INT_ARGB);
			backImage = new BufferedImage(rasterWidth, rasterHeight, BufferedImage.TYPE_INT_ARGB);
		}
	}

	@Override
	public void setBackgroundColorValue(final IScope scope, final IColor color) {
		super.setBackgroundColorValue(scope, color);
		if (chart != null) { configureChartBackgrounds(); }
	}

	@Override
	public void updateOutput(final IScope scope) {
		if (shouldDeferJFreeChart(scope)) {
			jfreeDirty = true;
			final CachedPixels prevPixels = cachedPixels;
			if (prevPixels != null && !prevPixels.nativeMode()) {
				cachedPixels = null;
			}
			if (chartdataset != null) {
				chartdataset.doResetAll(scope, lastUpdateCycle);
				for (final var entry : chartdataset.getSerieRemovalDate().entrySet()) {
					if (entry.getValue() >= 0) { entry.setValue(-1); }
				}
			}
			if (scope != null && scope.getClock() != null) {
				lastUpdateCycle = scope.getClock().getCycle();
			}
			chartRevision.incrementAndGet();
			return;
		}
		if (chart == null || jfreeDirty) {
			ensureJFreeChartReady(scope);
			if (scope != null && scope.getClock() != null) {
				lastUpdateCycle = scope.getClock().getCycle();
			}
			return;
		}
		chart.setNotify(false);
		configureChartBackgrounds();
		try {
			super.updateOutput(scope);
			updateLegendVisibility(scope);
		} finally {
			if (chart != null) { chart.setNotify(true); }
		}
	}

	@Override
	public void step(final IScope scope) {
		synchronized (lock) {
			super.step(scope);
		}
	}

	@Override
	public void step(final IScope scope, final Runnable declareData) {
		synchronized (lock) {
			super.step(scope, declareData);
		}
	}

	/**
	 * Inits the renderer.
	 *
	 * @param scope
	 *            the scope
	 */
	protected void initRenderer(final IScope scope) {}

	/**
	 * Configure chart title.
	 */
	private void configureChartTitle() {
		chart.setTitle(this.getName());
		if (chart.getTitle() != null) {
			chart.getTitle().setVisible(properties.isTitleVisible());
			chart.getTitle().setFont(properties.getTitleFont());
			chart.getTitle().setMargin(0, 0, 4, 0);
			if (properties.getTextColor() != null) {
				chart.getTitle().setPaint(IColor.toAWTColor(properties.getTextColor()));
			}
		}
	}

	/**
	 * Configure chart backgrounds.
	 */
	private void configureChartBackgrounds() {
		Plot plot = chart.getPlot();
		if (properties.getBackgroundColor() == null) {
			plot.setBackgroundPaint(null);
			chart.setBackgroundPaint(null);
			chart.setBorderPaint(null);
			if (chart.getLegend() != null) { chart.getLegend().setBackgroundPaint(null); }
		} else {
			final Color bg = IColor.toAWTColor(properties.getBackgroundColor());
			chart.setBackgroundPaint(bg);
			plot.setBackgroundPaint(bg);
			chart.setBorderPaint(bg);
			if (chart.getLegend() != null) { chart.getLegend().setBackgroundPaint(bg); }
		}
	}

	/**
	 * Configure chart legend.
	 *
	 * @param scope
	 *            the scope
	 */
	private void configureChartLegend(final IScope scope) {
		if (chart.getLegend() == null) return;
		LegendTitle legend = chart.getLegend();
		legend.setItemFont(properties.getLegendFont());
		legend.setFrame(BlockBorder.NONE);
		legend.setPadding(4, 4, 4, 4);
		legend.setPosition(RectangleEdge.BOTTOM);

		configureLegendPosition(legend, chart.getPlot(), scope);
		configureLegendOrientation(legend);

		if (properties.getTextColor() != null) { legend.setItemPaint(IColor.toAWTColor(properties.getTextColor())); }
	}

	@Override
	public void initChart(final IScope scope, final String chartname) {
		super.initChart(scope, chartname);
		if (chart == null) return;

		initRenderer(scope);
		chart.addProgressListener(this);
		chart.addChangeListener(event -> chartRevision.incrementAndGet());
		chart.setBorderVisible(false);
		chart.setPadding(new RectangleInsets(8, 8, 8, 8));
		chart.getPlot().setOutlineVisible(false);

		configureChartTitle();
		configureChartBackgrounds();
		configureChartLegend(scope);
	}

	/**
	 * Configure legend position.
	 *
	 * @param legend
	 *            the legend
	 * @param plot
	 *            the plot
	 * @param scope
	 *            the scope
	 */
	protected void configureLegendPosition(final LegendTitle legend, final Plot plot, final IScope scope) {
		switch (properties.getSeriesLabelPosition()) {
			case IKeyword.LEFT -> legend.setPosition(RectangleEdge.LEFT);
			case IKeyword.RIGHT -> legend.setPosition(RectangleEdge.RIGHT);
			case IKeyword.TOP -> legend.setPosition(RectangleEdge.TOP);
			case "none" -> legend.setVisible(false);
			case "onchart" -> {
				if (plot instanceof XYPlot p) {
					double x = properties.getSeriesLabelAnchor().getX() / 2 + 0.25;
					double y = properties.getSeriesLabelAnchor().getY() / 2 + 0.25;
					XYTitleAnnotation ta = new XYTitleAnnotation(x, y, legend, RectangleAnchor.CENTER);
					ta.setMaxWidth(0.5);
					ta.setMaxHeight(0.5);
					legend.setHorizontalAlignment(HorizontalAlignment.CENTER);
					legend.setVerticalAlignment(VerticalAlignment.CENTER);
					legend.setBackgroundPaint(
							IColor.toAWTColor(Colors.rgb(scope, properties.getBackgroundColor(), 0.5)));
					p.addAnnotation(ta);
					chart.removeLegend();
				}
			}
			default -> {
			}
		}
	}

	/**
	 * Configure legend orientation.
	 *
	 * @param legend
	 *            the legend
	 */
	protected void configureLegendOrientation(final LegendTitle legend) {
		if (legend == null) return;
		if ("vertical".equalsIgnoreCase(properties.getLegendOrientation())) {
			legend.getItemContainer().setArrangement(new org.jfree.chart.block.ColumnArrangement());
		} else if ("horizontal".equalsIgnoreCase(properties.getLegendOrientation())) {
			legend.getItemContainer().setArrangement(new org.jfree.chart.block.FlowArrangement());
		}
	}

	@Override
	public void setLegendOrientation(final IScope scope, final String orient) {
		super.setLegendOrientation(scope, orient);
		if (chart != null && chart.getLegend() != null) { configureLegendOrientation(chart.getLegend()); }
	}

	/**
	 * Update legend visibility.
	 *
	 * @param scope
	 *            the scope
	 */
	/**
	 * Returns the text to display for a JFreeChart series key: series keys are internal ids, which must be replaced by
	 * the legend of the corresponding series (#785). Keys not corresponding to a series are displayed as is.
	 *
	 * @param scope
	 *            the scope (can be null)
	 * @param serieKey
	 *            the JFreeChart series (row or section) key
	 * @return the label to display
	 */
	protected String getSerieDisplayLabel(final IScope scope, final Comparable<?> serieKey) {
		if (serieKey == null) return "";
		final ChartDataSeries ds = chartdataset == null ? null : chartdataset.getDataSeries(scope, serieKey.toString());
		if (ds == null) return serieKey.toString();
		final Comparable<?> legend = ds.getSerieLegend(scope);
		return legend == null ? "" : legend.toString();
	}

	private void updateLegendVisibility(final IScope scope) {
		if (chart == null || chartdataset == null || chart.getLegend() == null) return;

		final String position = properties.getSeriesLabelPosition();
		if ("none".equals(position) || "xaxis".equals(position) || "yaxis".equals(position)) {
			chart.getLegend().setVisible(false);
			return;
		}

		for (final String serieid : chartdataset.getDataSeriesIds(scope)) {
			final ChartDataSeries serie = chartdataset.getDataSeries(scope, serieid);
			if (serie != null) {
				final Comparable label = serie.getSerieLegend(scope);
				if (label != null && StringUtils.isNotBlank(label.toString())) {
					chart.getLegend().setVisible(true);
					return;
				}
			}
		}
		chart.getLegend().setVisible(false);
	}

	/**
	 * Gets the or create renderer.
	 *
	 * @param scope
	 *            the scope
	 * @param serieid
	 *            the serieid
	 * @return the or create renderer
	 */
	AbstractRenderer getOrCreateRenderer(final IScope scope, final String serieid) {
		if (rendererSet.containsKey(serieid)) return rendererSet.get(serieid);
		final AbstractRenderer newrenderer = createRenderer(scope, serieid);
		rendererSet.put(serieid, newrenderer);
		return newrenderer;
	}

	/**
	 * Creates the renderer.
	 *
	 * @param scope
	 *            the scope
	 * @param serieid
	 *            the serieid
	 * @return the abstract renderer
	 */
	protected AbstractRenderer createRenderer(final IScope scope, final String serieid) {
		return new XYErrorRenderer();
	}

	/**
	 * Gets the label font.
	 *
	 * @return the label font
	 */
	Font getLabelFont() { return properties.getLabelFont(); }

	/**
	 * Gets the tick font.
	 *
	 * @return the tick font
	 */
	Font getTickFont() { return properties.getTickFont(); }

	/**
	 * Gets the legend font.
	 *
	 * @return the legend font
	 */
	Font getLegendFont() { return properties.getLegendFont(); }

	/**
	 * Gets the title font.
	 *
	 * @return the title font
	 */
	Font getTitleFont() { return properties.getTitleFont(); }

	/**
	 * Apply X single bounds.
	 *
	 * @param scope
	 *            the scope
	 * @param axis
	 *            the axis
	 */
	protected void applyXSingleBounds(final IScope scope, final NumberAxis axis) {
		if (axis == null) return;
		axis.setAutoRange(true);
		double autoMin = axis.getRange().getLowerBound();
		double autoMax = axis.getRange().getUpperBound();
		double newMin = properties.isUseXMin() ? properties.getXMinVal() : autoMin;
		double newMax = properties.isUseXMax() ? properties.getXMaxVal() : autoMax;
		if (newMax > newMin) { axis.setRange(newMin, newMax); }
	}

	/**
	 * Apply Y single bounds.
	 *
	 * @param scope
	 *            the scope
	 * @param axis
	 *            the axis
	 */
	protected void applyYSingleBounds(final IScope scope, final NumberAxis axis) {
		if (axis == null) return;
		axis.setAutoRange(true);
		double autoMin = axis.getRange().getLowerBound();
		double autoMax = axis.getRange().getUpperBound();
		double newMin = properties.isUseYMin() ? properties.getYMinVal() : autoMin;
		double newMax = properties.isUseYMax() ? properties.getYMaxVal() : autoMax;
		if (newMax > newMin) { axis.setRange(newMin, newMax); }
	}

	@Override
	public boolean drawNative(final IScope scope, final IChartPainter painter, final int width, final int height,
			final boolean antiAlias) {
		synchronized (lock) {
			return super.drawNative(scope, painter, width, height, antiAlias);
		}
	}

	@Override
	public void getModelCoordinatesInfo(final int xOnScreen, final int yOnScreen, final IDisplaySurface g,
			final Point positionInPixels, final StringBuilder sb) {
		if (isNativeRendererEnabled()) {
			synchronized (lock) {
				super.getModelCoordinatesInfo(xOnScreen, yOnScreen, g, positionInPixels, sb);
			}
			return;
		}
		if (info == null || info.getEntityCollection() == null) return;
		final int x = xOnScreen - positionInPixels.x;
		final int y = yOnScreen - positionInPixels.y;
		final ChartEntity entity = info.getEntityCollection().getEntity(x, y);
		switch (entity) {
			case XYItemEntity xy -> {
				final XYDataset data = xy.getDataset();
				final int index = xy.getItem();
				final int series = xy.getSeriesIndex();
				final double xx = data.getXValue(series, index);
				final double yy = data.getYValue(series, index);
				final XYPlot plot = (XYPlot) chart.getPlot();
				final ValueAxis xAxis = plot.getDomainAxis(series);
				final ValueAxis yAxis = plot.getRangeAxis(series);
				final boolean xInt = xx % 1 == 0;
				final boolean yInt = yy % 1 == 0;
				String xTitle = xAxis != null ? xAxis.getLabel() : "X";
				if (StringUtils.isBlank(xTitle)) { xTitle = "X"; }
				String yTitle = yAxis != null ? yAxis.getLabel() : "Y";
				if (StringUtils.isBlank(yTitle)) { yTitle = "Y"; }
				sb.append(xTitle).append(" ").append(xInt ? (int) xx : String.format("%.2f", xx));
				sb.append(" | ").append(yTitle).append(" ").append(yInt ? (int) yy : String.format("%.2f", yy));
			}
			case PieSectionEntity ps -> {
				final String title = getSerieDisplayLabel(null, ps.getSectionKey());
				final PieDataset<?> data = ps.getDataset();
				final int index = ps.getSectionIndex();
				final double xx = data.getValue(index).doubleValue();
				final boolean xInt = xx % 1 == 0;
				sb.append(title).append(" ").append(xInt ? (int) xx : String.format("%.2f", xx));
			}
			case CategoryItemEntity ci -> {
				final Comparable<?> columnKey = ci.getColumnKey();
				final String title = columnKey.toString();
				final CategoryDataset data = ci.getDataset();
				final Comparable<?> rowKey = ci.getRowKey();
				final double xx = data.getValue(rowKey, columnKey).doubleValue();
				final boolean xInt = xx % 1 == 0;
				sb.append(title).append(" ").append(xInt ? (int) xx : String.format("%.2f", xx));
			}
			case null, default -> {
			}
		}
	}

	@Override
	public void dispose(final IScope scope) {
		synchronized (renderLock) {
			synchronized (lock) {
				if (frontImage != null) { frontImage.flush(); }
				if (backImage != null) { backImage.flush(); }
				backImage = null;
				frontImage = null;
				cachedPixels = null;
				renderedRevision = -1;
				jfreeDirty = false;
				clearDataSet(scope);
				jfreedataset.clear();
				chart = null;
				super.dispose(scope);
			}
		}
	}

}
