/*******************************************************************************************************
 *
 * SWTOpenGLDisplaySurface.java, in gama.ui.display.opengl, is part of the source code of the GAMA modeling and
 * simulation platform (v.2025-03).
 *
 * (c) 2007-2026 UMI 209 UMMISCO IRD/SU & Partners (IRIT, MIAT, ESPACE-DEV, CTU)
 *
 * Visit https://github.com/gama-platform/gama for license information and contacts.
 *
 ********************************************************************************************************/
package gama.ui.display.opengl.view;

import java.awt.Point;
import java.awt.Rectangle;
import java.awt.image.DataBufferInt;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.nio.IntBuffer;
import java.util.Collection;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.CopyOnWriteArraySet;
import java.util.concurrent.atomic.AtomicBoolean;

import org.eclipse.swt.SWT;
import org.eclipse.swt.events.MenuEvent;
import org.eclipse.swt.events.MenuListener;
import org.eclipse.swt.graphics.Image;
import org.eclipse.swt.widgets.Composite;
import org.eclipse.swt.widgets.Menu;

import com.jogamp.common.nio.Buffers;
import com.jogamp.opengl.GL;
import com.jogamp.opengl.GL2GL3;
import com.jogamp.opengl.GLAnimatorControl;
import com.jogamp.opengl.GLAutoDrawable;
import com.jogamp.opengl.GLContext;

import gama.annotations.display;
import gama.annotations.doc;
import gama.api.GAMA;
import gama.api.kernel.agent.IAgent;
import gama.api.runtime.GeneralSynchronizer;
import gama.api.runtime.SystemInfo;
import gama.api.types.geometry.GamaPointFactory;
import gama.api.types.geometry.IPoint;
import gama.api.types.geometry.IShape;
import gama.api.ui.IOutput;
import gama.api.ui.displays.IDisplayData;
import gama.api.ui.displays.IDisplayData.Changes;
import gama.api.ui.displays.IDisplaySurface;
import gama.api.ui.displays.IGraphics;
import gama.api.ui.displays.IGraphicsScope;
import gama.api.ui.layers.IDrawingAttributes;
import gama.api.ui.layers.IEventLayerListener;
import gama.api.ui.layers.KeyCombination;
import gama.api.ui.layers.UserInputEvent;
import gama.api.ui.layers.ILayer;
import gama.api.ui.layers.ILayerManager;
import gama.api.utils.geometry.GamaEnvelopeFactory;
import gama.api.utils.geometry.IEnvelope;
import gama.api.utils.prefs.GamaPreferences;
import gama.core.outputs.display.LayerManager;
import gama.core.outputs.layers.OverlayLayer;
import gama.core.topology.filter.Different;
import gama.dev.DEBUG;
import gama.extension.image.GamaImage;
import gama.extension.image.ImageHelper;
import gama.ui.display.opengl.renderer.JOGLRenderer;
import gama.ui.experiment.menus.AgentsMenu;
import gama.ui.experiment.views.displays.DisplaySurfaceMenu;
import gama.ui.shared.resources.GamaIcon;
import gama.ui.shared.resources.IGamaIcons;
import gama.ui.shared.utils.LaunchingOverlay;
import gama.ui.shared.utils.DPIHelper;
import gama.ui.shared.utils.WorkbenchHelper;

/**
 * Class OpenGLSWTDisplaySurface.
 *
 * @author drogoul
 * @since 25 mars 2015
 *
 */
@display (
		value = { "opengl_legacy", "opengl2" },
		viewId = "gama.ui.application.view.OpenGLDisplayView",
		is3D = true)
@doc ("Legacy OpenGL display surface (deprecated in favor of the default OpenGL 4 core-profile renderer)")
public class SWTOpenGLDisplaySurface implements IDisplaySurface.OpenGL {

	static {
		DEBUG.OFF();

	}

	/** The animator. */
	GLAnimatorControl animator;

	/** The renderer. */
	JOGLRenderer renderer;

	/** The zoom fit. */
	protected boolean zoomFit = true;

	private boolean scaleLocked;
	private int scaleLockReferenceDimension;

	/** The listeners. */
	Set<IEventLayerListener> listeners = new CopyOnWriteArraySet<>();

	/** The output. */
	final IOutput.Display output;

	/** The layer manager. */
	final LayerManager layerManager;

	/** The menu manager. */
	protected DisplaySurfaceMenu menuManager;
	//
	// /** The temp focus. */
	// protected IExpression temp_focus;

	/** The scope. */
	IGraphicsScope scope;

	/** The parent. */
	final Composite parent;

	/** The disposed. */
	volatile boolean disposed;

	/** The already updating. */
	private final AtomicBoolean alreadyUpdating = new AtomicBoolean();

	/** The current mouse location converted to a world position */
	private IPoint world_position;

	private volatile IPoint window_position = GamaPointFactory.create();

	/**
	 * Instantiates a new SWT open GL display surface.
	 *
	 * @param objects
	 *            the objects
	 */
	public SWTOpenGLDisplaySurface(final IOutput.Display output, final Object parent) {
		gama.ui.display.opengl.OpenGLActivator.initializeCapabilities();
		this.output = output;
		this.parent = (Composite) parent;
		this.output.getData().addListener(this);
		this.output.setSurface(this);
		setDisplayScope(this.output.getScope().copyForGraphics("in opengl display"));
		layerManager = new LayerManager(this, output);
		// Displays containing only non-proportional layers (e.g. charts) hide the axes; empty displays keep them (#809)
		if (!layerManager.getItems().isEmpty() && !layerManager.stayProportional()) {
			output.getData().setDrawEnv(false);
		}
		renderer = createRenderer();
		final GamaGLCanvas canvas =
				new GamaGLCanvas(this.parent, renderer, getOutput().getTitle(), !LaunchingOverlay.isLaunchOverlayVisible());
		animator = canvas.getAnimator();
		canvas.startAnimator();
	}

	/**
	 * Creates the native OpenGL canvas on demand and returns it.
	 *
	 * @return the lazily created canvas
	 */
	public GamaGLCanvas ensureCanvas() {
		GamaGLCanvas canvas = renderer.getCanvas();
		if (canvas != null) return canvas;
		canvas = new GamaGLCanvas(parent, renderer, getOutput().getTitle(), !LaunchingOverlay.isLaunchOverlayVisible());
		animator = canvas.getAnimator();
		return canvas;
	}

	/**
	 * Returns the native OpenGL canvas if it has already been created.
	 *
	 * @return the canvas, or {@code null} if it has not yet been created
	 */
	public GamaGLCanvas getCanvas() { return renderer.getCanvas(); }

	/**
	 * Creates the renderer.
	 *
	 * @return the i open GL renderer
	 */
	protected JOGLRenderer createRenderer() {
		return new JOGLRenderer(this);
	}

	@Override
	public void setMenuManager(final Object menuManager) { this.menuManager = (DisplaySurfaceMenu) menuManager; }

	/**
	 * Method getImage()
	 *
	 * @see gama.api.ui.displays.IDisplaySurface#getImage()
	 */
	@Override
	public GamaImage getImage(final int desiredWidth, final int desiredHeight) {
		if (desiredWidth == 0 || desiredHeight == 0 || !renderer.hasDrawnOnce()) return null;
		final GLAutoDrawable glad = renderer.getCanvas();
		if (glad == null) return null;
		GL gl = glad.getGL();
		if (gl == null) return null;
		GLContext context = gl.getContext();
		if (context == null) return null;
		final boolean current = context.isCurrent();
		if (!current && context.makeCurrent() == GLContext.CONTEXT_NOT_CURRENT) return null;
		final GamaImage[] image = new GamaImage[1];
		try {
			glad.invoke(true, drawable -> {
				// Read native framebuffer pixels, whose dimensions can differ from SWT's scaled bounds.
				final int w = drawable.getSurfaceWidth();
				final int h = drawable.getSurfaceHeight();
				if (w <= 0 || h <= 0) return true;
				final ByteBuffer buffer = getBuffer(w, h);
				final GL2GL3 drawableGL = drawable.getGL().getGL2GL3();
				drawableGL.glReadBuffer(GL.GL_BACK);
				drawableGL.glReadPixels(0, 0, w, h, GL.GL_RGBA, GL.GL_UNSIGNED_BYTE, buffer);
				buffer.rewind();
				final GamaImage frame = GamaImage.ofDimensions(w, h, true);
				final int[] pixels = ((DataBufferInt) frame.getRaster().getDataBuffer()).getData();
				final IntBuffer rgba = buffer.duplicate().order(ByteOrder.BIG_ENDIAN).asIntBuffer();
				if (desiredWidth == w && desiredHeight == h) {
					for (int y = h - 1; y >= 0; y--) { rgba.get(pixels, y * w, w); }
				} else {
					// Scaling must precede the vertical flip to preserve translucent-pixel interpolation.
					rgba.get(pixels);
				}
				image[0] = frame;
				return true;
			});
		} finally {
			if (!current) { context.release(); }
		}
		final GamaImage frame = image[0];
		if (frame == null) return null;
		final int[] pixels = ((DataBufferInt) frame.getRaster().getDataBuffer()).getData();
		for (int i = 0; i < pixels.length; i++) {
			final int rgba = pixels[i];
			pixels[i] = rgba >>> 8 | rgba << 24;
		}
		if (desiredWidth == frame.getWidth() && desiredHeight == frame.getHeight()) return frame;
		final GamaImage scaled = ImageHelper.scaleImage(frame, desiredWidth, desiredHeight);
		ImageHelper.flipImageVertically(scaled);
		return scaled;
	}

	/** The buffer. */
	ByteBuffer buffer;

	/**
	 * Gets the buffer.
	 *
	 * @param w
	 *            the w
	 * @param h
	 *            the h
	 * @return the buffer
	 */
	protected ByteBuffer getBuffer(final int w, final int h) {
		final int size = Math.multiplyExact(Math.multiplyExact(w, h), 4);
		if (buffer == null || buffer.capacity() != size) { buffer = Buffers.newDirectByteBuffer(size); }
		buffer.rewind();
		return buffer;
	}

	/**
	 * Method updateDisplay()
	 *
	 * @see gama.api.ui.displays.IDisplaySurface#updateDisplay(boolean)
	 */
	@Override
	public void updateDisplay(final boolean force, final GeneralSynchronizer synchronizer) {
		if (!alreadyUpdating.compareAndSet(false, true)) {
			renderer.getSceneHelper().requestUpdate(synchronizer);
			return;
		}
		try {
			renderer.setSynchronizer(synchronizer);
			layerManager.drawLayersOn(renderer);
		} finally {
			renderer.releaseUnclaimedSynchronizer(synchronizer);
			alreadyUpdating.set(false);
		}
	}

	@Override
	public double getDisplayWidth() { return renderer.getWidth(); }

	@Override
	public double getDisplayHeight() { return renderer.getHeight(); }

	/**
	 * Method zoomIn()
	 *
	 * @see gama.api.ui.displays.IDisplaySurface#zoomIn()
	 */
	@Override
	public void zoomIn() {
		if (renderer.getData().isCameraLocked()) return;
		renderer.getCameraHelper().zoom(true);
	}

	/**
	 * Method zoomOut()
	 *
	 * @see gama.api.ui.displays.IDisplaySurface#zoomOut()
	 */
	@Override
	public void zoomOut() {
		if (renderer.getData().isCameraLocked()) return;
		renderer.getCameraHelper().zoom(false);
	}

	/**
	 * Method zoomFit()
	 *
	 * @see gama.api.ui.displays.IDisplaySurface#zoomFit()
	 */
	@Override
	public void zoomFit() {
		renderer.getCameraHelper().initialize();
		output.getData().resetRotation();
		output.getData().setZoomLevel(renderer.getCameraHelper().zoomLevel(), true);
		zoomFit = true;
	}

	@Override
	public void toggleLock() {
		renderer.getCameraHelper().toggleCameraLock();
	}

	public synchronized boolean isScaleLocked() { return scaleLocked; }

	public synchronized void toggleScaleLock() {
		scaleLocked = !scaleLocked;
		scaleLockReferenceDimension =
				scaleLocked ? Math.min(renderer.getViewWidth(), renderer.getViewHeight()) : 0;
	}

	public synchronized double getResizeScaleFactor(final int width, final int height) {
		if (!scaleLocked) return 1d;
		int referenceDimension = scaleLockReferenceDimension;
		if (referenceDimension <= 0) {
			referenceDimension = Math.min(width, height);
			if (referenceDimension <= 0) return 1d;
			scaleLockReferenceDimension = referenceDimension;
		}
		return (double) Math.min(width, height) / referenceDimension;
	}

	/**
	 * Method getManager()
	 *
	 * @see gama.api.ui.displays.IDisplaySurface#getManager()
	 */
	@Override
	public ILayerManager getManager() { return layerManager; }

	/**
	 * Method focusOn()
	 *
	 * @see gama.api.ui.displays.IDisplaySurface#focusOn(gama.api.types.geometry.IShape)
	 */
	@Override
	public void focusOn(final IShape geometry) {
		// FIXME: Need to compute the depth of the shape to adjust ZPos value.
		// FIXME: Problem when the geometry is a point how to determine the
		// maxExtent of the shape?
		// FIXME: Problem when an agent is placed on a layer with a z_value how
		// to get this z_layer value to offset it?
		renderer.getCameraHelper().zoomFocus(geometry.getEnvelope().yNegated());
	}

	/**
	 * Method waitForUpdateAndRun()
	 *
	 * @see gama.api.ui.displays.IDisplaySurface#waitForUpdateAndRun(java.lang.Runnable)
	 */
	@Override
	public void runAndUpdate(final Runnable r) {
		r.run();
		if (getScope().isPaused()) { updateDisplay(true); }
		if (animator != null && animator.isPaused()) {
			animator.resume();
			animator.pause();
		}
	}

	/**
	 * Method getWidth()
	 *
	 * @see gama.api.ui.displays.IDisplaySurface#getWidth()
	 */
	@Override
	public int getWidth() {
		return renderer.getViewWidth();
	}

	/**
	 * Method getHeight()
	 *
	 * @see gama.api.ui.displays.IDisplaySurface#getHeight()
	 */
	@Override
	public int getHeight() {
		return renderer.getViewHeight();
	}

	/**
	 * Method outputReloaded()
	 *
	 * @see gama.api.ui.displays.IDisplaySurface#outputReloaded()
	 */
	@Override
	public void outputReloaded() {
		setDisplayScope(output.getScope().copyForGraphics("in opengl display"));
		if (!GamaPreferences.Runtime.ERRORS_IN_DISPLAYS.getValue()) { getScope().disableErrorReporting(); }
		renderer.initScene();
		layerManager.outputChanged();
		if (zoomFit) { zoomFit(); }
	}

	/**
	 * Method addMouseListener()
	 *
	 * @see gama.api.ui.displays.IDisplaySurface#addMouseListener(java.awt.event.MouseListener)
	 */
	@Override
	public void addListener(final IEventLayerListener listener) {
		listeners.add(listener);
	}

	/**
	 * Method removeMouseListener()
	 *
	 * @see gama.api.ui.displays.IDisplaySurface#removeMouseListener(java.awt.event.MouseListener)
	 */
	@Override
	public void removeListener(final IEventLayerListener listener) {
		listeners.remove(listener);

	}

	@Override
	public Collection<IEventLayerListener> getLayerListeners() { return listeners; }

	/**
	 * Method getEnvWidth()
	 *
	 * @see gama.api.ui.displays.IDisplaySurface#getEnvWidth()
	 */
	@Override
	public double getEnvWidth() { return output.getData().getEnvWidth(); }

	/**
	 * Method getEnvHeight()
	 *
	 * @see gama.api.ui.displays.IDisplaySurface#getEnvHeight()
	 */
	@Override
	public double getEnvHeight() { return output.getData().getEnvHeight(); }

	/**
	 * Method getModelCoordinates()
	 *
	 * @see gama.api.ui.displays.IDisplaySurface#getModelCoordinates()
	 */
	@Override
	public IPoint getModelCoordinates() { return world_position; }

	@Override
	public IPoint getWindowCoordinates() { return window_position; }

	@Override
	public void getModelCoordinatesInfo(final StringBuilder sb) {
		boolean canObtainInfo = getManager().isProvidingCoordinates();
		if (!canObtainInfo) {
			sb.append("No world coordinates");
			return;
		}
		canObtainInfo = getManager().isProvidingWorldCoordinates();
		if (!canObtainInfo) {
			sb.append("No world coordinates");
			return;
		}
		// By default, returns the coordinates in the world.
		final IPoint point = getModelCoordinates();
		final String x = point == null ? "N/A" : String.format("%5.2f", point.getX());
		final String y = point == null ? "N/A" : String.format("%5.2f", point.getY());
		sb.append(String.format("X%8s | Y%8s", x, y));
	}

	@Override
	public IEnvelope getVisibleRegionForLayer(final ILayer currentLayer) {
		if (currentLayer instanceof OverlayLayer) return getScope().getSimulation().getEnvelope();
		IEnvelope e = currentLayer.getData().getVisibleRegion();
		if (e == null) {
			final GamaGLCanvas canvas = renderer.getCanvas();
			if (canvas == null) return getScope().getSimulation().getEnvelope();
			e = GamaEnvelopeFactory.create();
			final Point origin = new Point(0, 0);
			int xc = -origin.x;
			int yc = -origin.y;
			e.expandToInclude(currentLayer.getModelCoordinatesFrom(xc, yc, this));
			xc = xc + getWidth();
			yc = yc + getHeight();
			e.expandToInclude(currentLayer.getModelCoordinatesFrom(xc, yc, this));
			currentLayer.getData().setVisibleRegion(e);
		}
		return e;
	}

	/**
	 * Method getModelCoordinatesFrom()
	 *
	 * @see gama.api.ui.displays.IDisplaySurface#getModelCoordinatesFrom(int, int, java.awt.Point, java.awt.Point)
	 */
	@Override
	public IPoint getModelCoordinatesFrom(final int xOnScreen, final int yOnScreen, final Point sizeInPixels,
			final Point positionInPixels) {
		final int[] pixels = renderer.getCanvas().getNativeSurface()
				.convertToPixelUnits(new int[] { xOnScreen, yOnScreen });
		final IPoint mp = GamaPointFactory.create(pixels[0], pixels[1]);
		final IPoint p = renderer.getRealWorldPointFromWindowPoint(mp);
		return p.yNegated();
	}

	/**
	 * Method selectAgent()
	 *
	 * @see gama.api.ui.displays.IDisplaySurface#selectAgent(int, int)
	 */
	@Override
	public Collection<IAgent> selectAgent(final int x, final int y) {
		final IPoint pp = getModelCoordinatesFrom(x, y, null, null);
		return scope.getRoot().getTopology().getNeighborsOf(scope, GamaPointFactory.create(pp.getX(), pp.getY()),
				renderer.getMaxEnvDim() / 100, Different.with());
	}

	/**
	 * Method getZoomLevel()
	 *
	 * @see gama.api.ui.displays.IDisplaySurface#getZoomLevel()
	 */
	@Override
	public double getZoomLevel() {
		if (output.getData().getZoomLevel() == null) { output.getData().setZoomLevel(computeInitialZoomLevel(), true); }
		return output.getData().getZoomLevel();
	}

	/**
	 * Compute initial zoom level.
	 *
	 * @return the double
	 */
	protected Double computeInitialZoomLevel() {
		return renderer.getCameraHelper().zoomLevel();
	}

	/**
	 * Method getDisplayScope()
	 *
	 * @see gama.api.ui.displays.IDisplaySurface#getDisplayScope()
	 */
	@Override
	public IGraphicsScope getScope() { return scope; }

	/**
	 * Method getOutput()
	 *
	 * @see gama.api.ui.displays.IDisplaySurface#getOutput()
	 */
	@Override
	public IOutput.Display getOutput() { return output; }

	/**
	 * Method setPaused()
	 *
	 * @see gama.api.ui.displays.IDisplaySurface.OpenGL#setPaused(boolean)
	 */
	@Override
	public void setPaused(final boolean paused) {
		if (animator == null) return;
		if (paused) {
			animator.pause();
		} else {
			animator.resume();
		}
	}

	/**
	 * Method selectAgents()
	 *
	 * @see gama.api.ui.displays.IDisplaySurface.OpenGL#selectAgents(gama.api.kernel.agent.IAgent)
	 */
	@Override
	public void selectAgent(final IDrawingAttributes attributes) {
		IAgent ag = null;
		boolean withHighlight = true;
		if (attributes != null) {
			if (attributes.getSpeciesName() != null) {
				// The picked image is a grid or an image of a grid
				withHighlight = false;
				final IPoint pickedPoint = renderer
						.getRealWorldPointFromWindowPoint(renderer.getCameraHelper().getLastMousePressedPosition());
				ag = scope.getRoot().getPopulationFor(attributes.getSpeciesName()).getAgent(scope,
						GamaPointFactory.create(pickedPoint.getX(), -pickedPoint.getY()));
			} else {
				ag = attributes.getAgentIdentifier();
			}
		}
		/** The cleanup. */
		Runnable cleanup = ag != null ? () -> {
			// DEBUG.OUT("Cleaning the menu by stopping picking");
			renderer.getPickingHelper().setPicking(false);
		} : () -> {
			// DEBUG.OUT("Cleaning the menu by stopping picking, redrawing the layers and updating the display");
			renderer.getPickingHelper().setPicking(false);
			// Necessary to avoid situations like issue #3232. The result is however a bit of flickering
			renderer.getSceneHelper().forceRedrawingLayers();
			updateDisplay(true);
		};
		// DEBUG.OUT("Building and displaying the menu");
		IPoint location = getWindowCoordinates();
		if (withHighlight) {
			menuManager.buildMenu((int) location.getX(), (int) location.getY(), ag, cleanup,
					AgentsMenu.getHighlightActionFor(ag));
		} else {
			menuManager.buildMenu((int) location.getX(), (int) location.getY(), ag, cleanup);
		}
	}

	/**
	 * Method selectSeveralAgents()
	 *
	 * @see gama.api.ui.displays.IDisplaySurface.OpenGL#selectSeveralAgents(java.util.Collection, int)
	 */
	@Override
	public void selectionIn(final IEnvelope env) {
		final IEnvelope region = GamaEnvelopeFactory.of(env);
		final IEnvelope envInWorld = GamaEnvelopeFactory.withYNegated(region);
		final IPoint location = getWindowCoordinates();
		final int x = (int) location.getX();
		final int y = (int) location.getY();
		WorkbenchHelper.asyncRun(() -> {
			if (disposed || renderer == null || menuManager == null) return;
			final Collection<IAgent> agents = scope.getTopology().getSpatialIndex().allInEnvelope(scope,
					envInWorld.center(), envInWorld, new Different(), false);
			final Map<String, Runnable> actions = new LinkedHashMap<>();
			final Map<String, Image> images = new HashMap<>();
			images.put(renderer.getCameraHelper().isStickyROI() ? "Hide region" : "Keep region visible",
					GamaIcon.named(IGamaIcons.MENU_INSPECT).image());
			images.put("Focus on region", GamaIcon.named(IGamaIcons.DISPLAY_TOOLBAR_ZOOMFIT).image());
			actions.put(renderer.getCameraHelper().isStickyROI() ? "Hide region" : "Keep region visible",
					() -> renderer.getCameraHelper().toogleROI());
			actions.put("Focus on region", () -> renderer.getCameraHelper().zoomFocus(region));
			final Menu menu = menuManager.buildROIMenu(x, y, agents, actions, images);
			menu.addMenuListener(new MenuListener() {

				@Override
				public void menuHidden(final MenuEvent e) {
					if (animator != null) { animator.resume(); }
					// Will be run after the selection
					WorkbenchHelper.asyncRun(() -> renderer.getCameraHelper().cancelROI());

				}

				@Override
				public void menuShown(final MenuEvent e) {
					if (animator != null) { animator.pause(); }
				}
			});

			menu.setVisible(true);
		});

	}

	/**
	 * Sets the display scope.
	 *
	 * @param scope
	 *            the new display scope
	 */
	protected void setDisplayScope(final IGraphicsScope scope) {
		if (this.scope != null) { GAMA.releaseScope(this.scope); }
		this.scope = scope;
	}

	@Override
	public void dispose() {
		if (disposed) return;
		disposed = true;
		final JOGLRenderer currentRenderer = renderer;
		final GamaGLCanvas currentCanvas = currentRenderer == null ? null : currentRenderer.getCanvas();
		if (layerManager != null) { layerManager.dispose(); }
		if (animator != null && animator.isStarted()) { animator.stop(); }
		if (currentCanvas != null) { currentCanvas.disposeNativePeer(); }
		this.menuManager = null;
		this.listeners.clear();
		this.renderer = null;
		GAMA.releaseScope(getScope());
		setDisplayScope(null);
		// if (getOutput() != null) { getOutput().setRendered(true); }
	}

	@Override
	public IDisplayData getData() { return output.getData(); }

	/**
	 * Method changed()
	 *
	 * @see gama.core.outputs.LayeredDisplayData.DisplayDataListener#changed(int, boolean)
	 */
	@Override
	public void changed(final Changes property, final Object value) {
		if (renderer == null) return;
		switch (property) {
			case ZOOM:
				renderer.getCameraHelper().zoom((Double) value);
				break;
			default:
				break;

		}

	}

	/**
	 * Method setSize()
	 *
	 * @see gama.api.ui.displays.IDisplaySurface#setSize(int, int)
	 */
	@Override
	public void setSize(final int x, final int y) {}

	@Override
	public void layersChanged() {
		renderer.getSceneHelper().layersChanged();
	}

	/**
	 * Invalidate visible regions.
	 */
	public void invalidateVisibleRegions() {
		for (final ILayer layer : layerManager.getItems()) { layer.getData().setVisibleRegion(null); }
	}

	/**
	 * Method getFPS()
	 *
	 * @see gama.api.ui.displays.IDisplaySurface#getFPS()
	 */
	@Override
	public int getFPS() {
		final GamaGLCanvas canvas = renderer.getCanvas();
		return canvas == null ? 0 : Math.round(canvas.getLastFPS());
	}


	@Override
	public boolean isDisposed() { return disposed; }

	@Override
	public IEnvelope getROIDimensions() { return renderer.getCameraHelper().getROIEnvelope(); }

	@Override
	public void dispatchKeyEvent(final char e) {
		for (final IEventLayerListener gl : listeners) { gl.keyPressed(String.valueOf(e)); }
	}

	@Override
	public void dispatchKeyCombination(final KeyCombination combination) {
		for (final IEventLayerListener listener : listeners) { listener.keyCombinationPressed(combination); }
	}

	@Override
	public void dispatchUserKeyEvent(final String key) {
		for (final IEventLayerListener listener : listeners) { listener.userKeyPressed(key); }
	}

	@Override
	public boolean hasUserMouseListeners() {
		for (final IEventLayerListener listener : listeners) {
			if (listener.listensToUserMouseEvents()) return true;
		}
		return false;
	}

	@Override
	public void dispatchUserMouseEvent(final String action, final int x, final int y, final int button) {
		if (!hasUserMouseListeners()) return;
		final UserInputEvent event =
				UserInputEvent.mouse(action, button, getModelCoordinatesFrom(x, y, null, null), x, y);
		for (final IEventLayerListener listener : listeners) { listener.userMouseEvent(event, x, y); }
	}

	@Override
	public void dispatchSpecialKeyEvent(final int e) {
		// DEBUG.OUT("Special key received by the surface " + e);
		for (final IEventLayerListener gl : listeners) { gl.specialKeyPressed(e); }
	}

	@Override
	public void dispatchMouseEvent(final int swtMouseEvent, final int x, final int y) {
		for (final IEventLayerListener gl : listeners) {
			switch (swtMouseEvent) {
				case SWT.MouseDown:
					gl.mouseDown(x, y, 1);
					break;
				case SWT.MouseUp:
					gl.mouseUp(x, y, 1);
					break;
				case SWT.MouseMove:
					gl.mouseMove(x, y);
					break;
				case SWT.DragDetect:
					gl.mouseDrag(x, y, 1);
					break;
				case SWT.MouseEnter:
					gl.mouseEnter(x, y);
					break;
				case SWT.MouseExit:
					gl.mouseExit(x, y);
					break;
				case SWT.MenuDetect:
					gl.mouseMenu(x, y);
					break;
			}
		}
	}

	@Override
	public void setMousePosition(final int x, final int y) {
		// Callable from non OpenGL context
		window_position = GamaPointFactory.create(x, y);
		world_position = getModelCoordinatesFrom(x, y, null, null);
	}

	@Override
	public void selectAgentsAroundMouse() {
		// Nothing to do (taken in charge by the camera)
	}

	@Override
	public void draggedTo(final int x, final int y) {
		// Nothing to do (taken in charge by the camera

	}

	@Override
	public boolean isVisible() {
		if (renderer == null) return false;
		final GamaGLCanvas canvas = renderer.getCanvas();
		return canvas != null && canvas.getVisibleStatus();
	}

	@Override
	public IGraphics getIGraphics() { return renderer; }

	@Override
	public Rectangle getBoundsForRobotSnapshot() {
		final GamaGLCanvas canvas = renderer.getCanvas();
		if (canvas == null) return new Rectangle(0, 0, 0, 0);
		var rect = WorkbenchHelper.displaySizeOf(canvas);
		// For some reason, macOS requires the native dimension for the robot to snapshot correctly
		if (SystemInfo.isMac()) { rect = DPIHelper.autoScaleUp(canvas.getMonitor(), rect); }
		return new Rectangle(rect.x, rect.y, rect.width, rect.height);
	}

	/**
	 * Gets the bounds for regular snapshot.
	 *
	 * @author Alexis Drogoul (alexis.drogoul@ird.fr)
	 * @return the bounds for regular snapshot
	 * @date 17 sept. 2023
	 */
	public Rectangle getBoundsForRegularSnapshot() {
		final GamaGLCanvas canvas = renderer.getCanvas();
		if (canvas == null) return new Rectangle(0, 0, 0, 0);
		var rect = WorkbenchHelper.displaySizeOf(canvas);
		// For some reason, macOS and Windows require the native dimension for the internal process to snapshot
		// correctly
		if (SystemInfo.isMac() || SystemInfo.isWindows()) {
			rect = DPIHelper.autoScaleUp(canvas.getMonitor(), rect);
		}
		return new Rectangle(rect.x, rect.y, rect.width, rect.height);
	}

}
