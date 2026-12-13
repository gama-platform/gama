/*******************************************************************************************************
 *
 * Java2DDisplaySurface.java, in gama.ui.display.java2d, is part of the source code of the GAMA modeling and simulation
 * platform (v.2025-03).
 *
 * (c) 2007-2026 UMI 209 UMMISCO IRD/SU & Partners (IRIT, MIAT, ESPACE-DEV, CTU)
 *
 * Visit https://github.com/gama-platform/gama for license information and contacts.
 *
 ********************************************************************************************************/
package gama.ui.display.java2d;

import java.awt.BorderLayout;
import java.awt.Color;
import java.awt.Dimension;
import java.awt.EventQueue;
import java.awt.Font;
import java.awt.Graphics;
import java.awt.Graphics2D;
import java.awt.Point;
import java.awt.Rectangle;
import java.awt.event.ComponentAdapter;
import java.awt.event.ComponentEvent;
import java.awt.geom.Rectangle2D;
import java.awt.image.BufferedImage;
import java.lang.reflect.InvocationTargetException;
import java.util.ArrayList;
import java.util.Collection;
import java.util.List;
import java.util.Set;
import java.util.concurrent.CopyOnWriteArraySet;

import javax.swing.JPanel;

import org.eclipse.swt.SWT;
import org.eclipse.swt.widgets.Monitor;

import gama.annotations.display;
import gama.annotations.doc;
import gama.annotations.constants.IKeyword;
import gama.api.GAMA;
import gama.api.exceptions.GamaRuntimeException;
import gama.api.kernel.agent.IAgent;
import gama.api.runtime.GeneralSynchronizer;
import gama.api.runtime.SystemInfo;
import gama.api.types.color.GamaColorFactory;
import gama.api.types.color.IColor;
import gama.api.types.geometry.GamaPointFactory;
import gama.api.types.geometry.IPoint;
import gama.api.types.geometry.IShape;
import gama.api.ui.IOutput;
import gama.api.ui.displays.IDisplayData;
import gama.api.ui.displays.IDisplayData.Changes;
import gama.api.ui.displays.IDisplaySurface;
import gama.api.ui.displays.IGraphics;
import gama.api.ui.displays.IGraphicsScope;
import gama.api.ui.layers.IEventLayerListener;
import gama.api.ui.layers.KeyCombination;
import gama.api.ui.layers.UserInputEvent;
import gama.api.ui.layers.ILayer;
import gama.api.ui.layers.ILayerManager;
import gama.api.ui.layers.LayerCoordinates;
import gama.api.utils.geometry.GamaEnvelopeFactory;
import gama.api.utils.geometry.IEnvelope;
import gama.api.utils.prefs.GamaPreferences;
import gama.core.outputs.display.LayerManager;
import gama.core.outputs.layers.OverlayLayer;
import gama.dev.DEBUG;
import gama.extension.image.GamaImage;
import gama.extension.image.ImageHelper;
import gama.extension.image.display.AWTDisplayGraphics;
import gama.ui.experiment.views.displays.DisplaySurfaceMenu;
import gama.ui.shared.utils.DPIHelper;

/**
 * The Class Java2DDisplaySurface.
 */

/**
 * The Class Java2DDisplaySurface.
 */
@display (
		value = { IKeyword.JAVA2D, IKeyword._2D })
@doc ("Display that uses the Java2D technology to draw the layers in a SWT view")
public class Java2DDisplaySurface extends JPanel implements IDisplaySurface {

	private BufferedImage adaptiveFrame;

	/** The Constant serialVersionUID. */
	private static final long serialVersionUID = 1L;

	static {
		DEBUG.ON();
		GamaPreferences.Displays.DISPLAY_NO_ACCELERATION.onChange(newValue -> {
			System.setProperty("sun.java2d.noddraw", newValue ? "true" : "false");
			System.setProperty("sun.awt.noerasebackground", "true");
			System.setProperty("sun.java2d.d3d", newValue ? "false" : "true");
			System.setProperty("sun.java2d.opengl", newValue ? "false" : "true");
			System.setProperty("sun.java2d.pmoffscreen", newValue ? "false" : "true");
		});
		// Forces the listener to run at least once
		GamaPreferences.Displays.DISPLAY_NO_ACCELERATION
				.set(GamaPreferences.Displays.DISPLAY_NO_ACCELERATION.getValue());
	}

	/** The output. */
	final IOutput.Display output;

	/** The view port. */
	protected final Rectangle viewPort = new Rectangle();

	/** The layer manager. */
	// protected final AffineTransform translation = new AffineTransform();
	protected final ILayerManager layerManager;

	/** The i graphics. */
	protected volatile IGraphics iGraphics;

	/** The menu manager. */
	protected DisplaySurfaceMenu menuManager;

	/** The previous panel size. */
	protected Dimension previousPanelSize;

	/** The zoom increment. */
	protected double zoomIncrement = 0.1;

	/** The zoom fit. */
	protected boolean zoomFit = true;

	private boolean scaleLocked;

	/** The disposed. */
	protected volatile boolean disposed;

	/** The scope. */
	private IGraphicsScope scope;

	/** The frames. */
	int frames;

	/** The rendered. */
	private volatile boolean rendered = false;

	private final Object renderLock = new Object();
	private boolean renderFailed; // Guarded by renderLock.
	private boolean painting; // Accessed only on the AWT event dispatch thread.

	private final SwingRenderQueue renderQueue = new SwingRenderQueue(this::renderDisplay);

	/** The listeners. */
	Set<IEventLayerListener> listeners = new CopyOnWriteArraySet<>();

	/** The mouse position. */
	Point mousePosition;

	/** The is locked. */
	private boolean isLocked = false;

	/**
	 * Instantiates a new java 2 D display surface.
	 *
	 * @param args
	 *            the args
	 */
	public Java2DDisplaySurface(final IOutput.Display output, final Object uiComponent) {
		// DEBUG.OUT("[Java2DDisplaySurface] Constructor START for display: " + (output != null ? output.getName() :
		// "null") + " on thread: " + Thread.currentThread().getName());
		this.output = output;
		output.setSurface(this);
		setDisplayScope(output.getScope().copyForGraphics("in java2D display"));
		output.getData().addListener(this);
		setDoubleBuffered(true);
		setIgnoreRepaint(true);
		setLayout(new BorderLayout());
		setBackground(IColor.toAWTColor(output.getData().getBackgroundColor()));
		isLocked = output.getData().isCameraLocked();
		setName(output.getName());
		layerManager = new LayerManager(this, output);

		addComponentListener(new ComponentAdapter() {

			@Override
			public void componentResized(final ComponentEvent e) {
				// DEBUG.OUT("[componentResized] " + output.getName() + " → new size=" + getWidth() + "x" + getHeight()
				// + " iGraphics=" + (iGraphics != null ? "non-null" : "null")
				// + " thread=" + Thread.currentThread().getName());
				if (zoomFit && !scaleLocked) {
					zoomFit();
				} else {
					if (isFullImageInPanel()) {
						centerImage();
					} else if (isImageEdgeInPanel()) { scaleOrigin(); }
					updateDisplay(true);
				}
				if (!scaleLocked) {
					final double newZoom =
							Math.min(getWidth() / getDisplayWidth(), getHeight() / getDisplayHeight());
					newZoomLevel(1 / newZoom);
				}
				previousPanelSize = getSize();
			}
		});
		// DEBUG.OUT("[Java2DDisplaySurface] Constructor END for display: " + (output != null ? output.getName() :
		// "null") + " on thread: " + Thread.currentThread().getName());

	}

	@Override
	public void setMenuManager(final Object menuManager) { this.menuManager = (DisplaySurfaceMenu) menuManager; }

	@Override
	public int getFPS() {
		final int result = frames;
		frames = 0;
		return result;
	}

	@Override
	public void dispatchKeyEvent(final char e) {
		// DEBUG.OUT("Key received by the surface " + e);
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
		final UserInputEvent event = UserInputEvent.mouse(action, button, getModelCoordinatesAt(x, y), x, y);
		for (final IEventLayerListener listener : listeners) { listener.userMouseEvent(event, x, y); }
	}

	/**
	 * Dispatch key event.
	 *
	 * @param e
	 *            the e
	 */
	@Override
	public void dispatchSpecialKeyEvent(final int e) {
		// DEBUG.OUT("Special key received by the surface " + e);
		for (final IEventLayerListener gl : listeners) { gl.specialKeyPressed(e); }
	}

	@Override
	public void setMousePosition(final int xm, final int ym) {
		final int x = xm;
		final int y = ym;
		if (mousePosition == null) {
			mousePosition = new Point(x, y);
		} else {
			mousePosition.setLocation(x, y);
		}
	}

	@Override
	public void draggedTo(final int x, final int y) {
		if (!isLocked) {
			final Point origin = getOrigin();
			setOrigin(origin.x + x - getMousePosition().x, origin.y + y - getMousePosition().y);
			updateDisplay(true);
		}
		setMousePosition(x, y);
	}

	@Override
	public Point getMousePosition() { return mousePosition; }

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
	public void outputReloaded() {
		final long t0 = System.currentTimeMillis();
		// DEBUG.OUT("[outputReloaded] START for " + output.getName() + " on thread " +
		// Thread.currentThread().getName());
		// Ignore paints until the graphics context has been recreated for the new output.
		iGraphics = null;
		// We first copy the scope
		setDisplayScope(output.getScope().copyForGraphics("in java2D display "));
		// We disable error reporting
		if (!GamaPreferences.Runtime.ERRORS_IN_DISPLAYS.getValue()) { getScope().disableErrorReporting(); }
		layerManager.outputChanged();
		// DEBUG.OUT("[outputReloaded] after outputChanged in " + (System.currentTimeMillis() - t0) + "ms");
		resizeImage(getWidth(), getHeight(), true);
		// DEBUG.OUT("[outputReloaded] after resizeImage in " + (System.currentTimeMillis() - t0) + "ms");
		if (zoomFit) { zoomFit(); }
		// DEBUG.OUT("[outputReloaded] after zoomFit in " + (System.currentTimeMillis() - t0) + "ms");
		// Re-null iGraphics in case resizeImage/zoomFit recreated it. Any AWT repaint
		// requests queued above will be no-ops. iGraphics will be properly recreated by
		// the componentResized → zoomFit() → resizeImage() chain once the new layout is
		// applied and the surface receives its correct bounds.
		iGraphics = null;
		updateDisplay(true);
		// DEBUG.OUT(
		// "[outputReloaded] END for " + output.getName() + " total=" + (System.currentTimeMillis() - t0) + "ms");
	}

	@Override
	public IGraphicsScope getScope() { return scope; }

	@Override
	public ILayerManager getManager() { return layerManager; }

	/**
	 * Gets the origin.
	 *
	 * @return the origin
	 */
	Point getOrigin() { return viewPort.getLocation(); }

	@Override
	public void setFont(final Font f) {}

	@Override
	public GamaImage getImage(final int w, final int h) {
		if (!awaitRendering()) return null;
		final int previousWidth = getWidth();
		final int previousHeight = getHeight();
		final int width = w == -1 ? previousWidth : w;
		final int height = h == -1 ? previousHeight : h;
		if (width <= 0 || height <= 0) return null;
		final boolean sameSize = width == previousWidth && height == previousHeight;
		final GamaImage newImage = ImageHelper.createCompatibleImage(width, height, false);
		final boolean[] captured = { false };
		final Runnable capture = () -> {
			if (disposed || iGraphics == null) return;
			final Graphics g = newImage.getGraphics();
			final Rectangle old = new Rectangle(viewPort);
			try {
				if (!sameSize) {
					viewPort.x = viewPort.y = 0;
					final int[] point = computeBoundsFrom(width, height);
					viewPort.width = point[0];
					viewPort.height = point[1];
				}
				// Use printComponent() instead of print() as it prevents from changing the clip (see #3570).
				printComponent(g);
				captured[0] = true;
			} finally {
				if (!sameSize) { viewPort.setBounds(old); }
				g.dispose();
			}
		};
		try {
			if (EventQueue.isDispatchThread()) {
				capture.run();
			} else {
				EventQueue.invokeAndWait(capture);
			}
			return captured[0] ? newImage : null;
		} catch (final InterruptedException e) {
			Thread.currentThread().interrupt();
			return null;
		} catch (final InvocationTargetException e) {
			throw GamaRuntimeException.create(e.getCause(), getScope());
		}
	}

	private boolean awaitRendering() {
		if (EventQueue.isDispatchThread()) return rendered && !disposed && !painting;
		synchronized (renderLock) {
			while (!rendered && !disposed && !renderFailed) {
				try {
					renderLock.wait();
				} catch (final InterruptedException e) {
					Thread.currentThread().interrupt();
					return false;
				}
			}
			return rendered && !disposed;
		}
	}

	/**
	 * Scale origin.
	 */
	protected void scaleOrigin() {
		final Point origin = getOrigin();
		setOrigin((int) Math.round((double) origin.x * getWidth() / previousPanelSize.width),
				(int) Math.round((double) origin.y * getHeight() / previousPanelSize.height));
		updateDisplay(true);
	}

	/**
	 * Center image.
	 */
	protected void centerImage() {
		setOrigin((int) Math.round((getWidth() - getDisplayWidth()) / 2d),
				(int) Math.round((getHeight() - getDisplayHeight()) / 2d));
	}

	/**
	 * Gets the origin X.
	 *
	 * @return the origin X
	 */
	protected int getOriginX() { return getOrigin().x; }

	/**
	 * Gets the origin Y.
	 *
	 * @return the origin Y
	 */
	protected int getOriginY() { return getOrigin().y; }

	/**
	 * Sets the origin.
	 *
	 * @param x
	 *            the x
	 * @param y
	 *            the y
	 */
	void setOrigin(final int x, final int y) {
		// DEBUG.OUT("Move view port to (" + x + "," + y + ")");
		// Temporarily reverts the changes introduced for #2367
		final int inset = 0;
		viewPort.setLocation(x - inset, y - inset);
	}

	@Override
	public void updateDisplay(final boolean force, final GeneralSynchronizer synchronizer) {
		renderQueue.request(synchronizer);
	}

	private void renderDisplay() {
		// Hidden or uninitialized displays cannot paint, but must still acknowledge updates.
		if (disposed || iGraphics == null || !isVisible() || !isShowing() || getWidth() <= 0 || getHeight() <= 0)
			return;
		synchronized (renderLock) {
			rendered = false;
			renderFailed = false;
		}
		// Paint within this EDT task instead of leaving another deferred repaint behind mouse events.
		try {
			paintImmediately(0, 0, getWidth(), getHeight());
		} finally {
			synchronized (renderLock) {
				if (!rendered) {
					renderFailed = true;
					renderLock.notifyAll();
				}
			}
		}
	}

	@Override
	public void focusOn(final IShape geometry) {
		final Rectangle2D r = this.getManager().focusOn(geometry, this);
		if (r == null) return;
		final double xScale = getWidth() / r.getWidth();
		final double yScale = getHeight() / r.getHeight();
		double zoomFactor = Math.min(xScale, yScale);
		final Point center = new Point((int) Math.round(r.getCenterX()), (int) Math.round(r.getCenterY()));

		zoomFactor = applyZoom(zoomFactor);
		center.setLocation(center.x * zoomFactor, center.y * zoomFactor);
		centerOnDisplayCoordinates(center);

		updateDisplay(true);
	}

	/**
	 * Zoom.
	 *
	 * @param in
	 *            whether it is a Zoom in (true) or a Zoom out (false)
	 */
	private void zoom(final boolean in) {
		final Point origin = getOrigin();
		final Point p = getMousePosition();
		int x = p.x;
		int y = p.y;
		if (x == -1 && y == -1) {
			x = getWidth() / 2;
			y = getHeight() / 2;
		}
		final double zoomFactor = applyZoom(1.0 + (in ? 1 : -1) * zoomIncrement);
		final long newx = Math.round(zoomFactor * (x - origin.x) - x + getWidth() / 2d);
		final long newy = Math.round(zoomFactor * (y - origin.y) - y + getHeight() / 2d);
		centerOnDisplayCoordinates(new Point((int) newx, (int) newy));
		// DEBUG.OUT("Zoom " + (in ? "in" : "out") + " Origin of image: " +
		// oldOrig + " / Mouse position: " + p
		// + " / Zoom factor: " + zoomFactor + " / New Origin " + origin);
		updateDisplay(true);
	}

	@Override
	public void zoomIn() {
		if (!isLocked) { zoom(true); }
	}

	@Override
	public void zoomOut() {
		if (!isLocked) { zoom(false); }
	}

	@Override
	public void toggleLock() {
		isLocked = !isLocked;
	}

	public boolean isScaleLocked() { return scaleLocked; }

	public void toggleScaleLock() {
		scaleLocked = !scaleLocked;
		if (scaleLocked) {
			zoomFit = false;
		} else {
			zoomFit = true;
			zoomFit();
		}
	}

	/**
	 * Checks if is locked.
	 *
	 * @return true, if is locked
	 */
	public boolean isCameraLocked() { return isLocked; }

	/**
	 * Checks if is camera dynamic.
	 *
	 * @return true, if is camera dynamic
	 */
	public boolean isCameraDynamic() { return false; }

	/**
	 * Checks if is image edge in panel.
	 *
	 * @return true, if is image edge in panel
	 */
	// Used when the image is resized.
	public boolean isImageEdgeInPanel() {
		if (previousPanelSize == null) return false;
		final Point origin = getOrigin();
		return origin.x > 0 && origin.x < previousPanelSize.width
				|| origin.y > 0 && origin.y < previousPanelSize.height;
	}

	/**
	 * Checks if is full image in panel.
	 *
	 * @return true, if is full image in panel
	 */
	// Tests whether the image is displayed in its entirety in the panel.
	public boolean isFullImageInPanel() {
		final Point origin = getOrigin();
		return origin.x >= 0 && origin.x + getDisplayWidth() < getWidth() && origin.y >= 0
				&& origin.y + getDisplayHeight() < getHeight();
	}

	/**
	 * Resize image.
	 *
	 * @param x
	 *            the x
	 * @param y
	 *            the y
	 * @param force
	 *            the force
	 * @return true, if successful
	 */
	public boolean resizeImage(final int x, final int y, final boolean force) {
		// DEBUG.OUT("Try to resize image to " + x + " " + y + "(current size
		// is: " + getDisplayWidth() + " "
		// + getDisplayHeight());
		if (!force && x == getDisplayWidth() && y == getDisplayHeight()) return true;
		if (x < 10 || y < 10 || getWidth() <= 0 && getHeight() <= 0) return false;

		final int[] point = computeBoundsFrom(x, y);
		final int imageWidth = Math.max(1, point[0]);
		final int imageHeight = Math.max(1, point[1]);
		setDisplayHeight(imageHeight);
		setDisplayWidth(imageWidth);
		// DEBUG.OUT("Resize Image suceeded : " + imageWidth + " " +
		// imageHeight);
		iGraphics = new AWTDisplayGraphics((Graphics2D) this.getGraphics());
		iGraphics.setDisplaySurface(this);
		return true;

	}

	@Override
	public void paintComponent(final Graphics g) {
		final AWTDisplayGraphics gg = getIGraphics();
		if (gg == null) // DEBUG.OUT("[paintComponent] SKIPPED (iGraphics=null) for " + output.getName() + " thread="
			// + Thread.currentThread().getName());
			return;
		// final long t0 = System.currentTimeMillis();
		// DEBUG.OUT("[paintComponent] START for " + output.getName() + " thread=" + Thread.currentThread().getName());
		// DEBUG.OUT("-- Surface effectively painting on Java2D context");
		final boolean wasPainting = painting;
		painting = true;
		boolean painted = false;
		final Graphics2D target = (Graphics2D) g;
		Graphics2D drawing = target;
		try {
			for (int pass = 0; pass < 2; pass++) {
				if (drawing != target) {
					drawing.dispose();
					drawing = target;
				}
				if (gg.needsAdaptiveText()) {
					final double scaleX = Math.hypot(target.getTransform().getScaleX(), target.getTransform().getShearY());
					final double scaleY = Math.hypot(target.getTransform().getScaleY(), target.getTransform().getShearX());
					final int width = Math.max(1, (int) Math.ceil(getWidth() * scaleX));
					final int height = Math.max(1, (int) Math.ceil(getHeight() * scaleY));
					if (adaptiveFrame == null || adaptiveFrame.getWidth() != width || adaptiveFrame.getHeight() != height) {
						if (adaptiveFrame != null) { adaptiveFrame.flush(); }
						adaptiveFrame = new BufferedImage(width, height, BufferedImage.TYPE_INT_RGB);
					}
					drawing = adaptiveFrame.createGraphics();
					drawing.scale(scaleX, scaleY);
					drawing.setRenderingHints(target.getRenderingHints());
					gg.setFrameBuffer(adaptiveFrame);
				} else {
					gg.setFrameBuffer(null);
				}
				super.paintComponent(drawing);
				final Graphics2D g2d = (Graphics2D) drawing.create(getOrigin().x, getOrigin().y,
						(int) Math.round(getDisplayWidth()), (int) Math.round(getDisplayHeight()));
				try {
					gg.setGraphics2D(g2d);
					gg.setUntranslatedGraphics2D(drawing);
					layerManager.drawLayersOn(gg);
				} finally {
					g2d.dispose();
				}
				if (!gg.consumeAdaptiveRetryRequested() || drawing != target) { break; }
			}
			if (drawing != target) { target.drawImage(adaptiveFrame, 0, 0, getWidth(), getHeight(), null); }
			frames++;
			painted = true;
		} finally {
			if (drawing != target) { drawing.dispose(); }
			gg.setFrameBuffer(null);
			painting = wasPainting;
			synchronized (renderLock) {
				rendered = painted;
				renderFailed = !painted;
				renderLock.notifyAll();
			}
		}
		// DEBUG.OUT("[paintComponent] END for " + output.getName() + " took " + (System.currentTimeMillis() - t0) +
		// "ms");
		// getOutput().setRendered(true);
	}

	/**
	 * Gets the i graphics.
	 *
	 * @return the i graphics
	 */
	@Override
	public AWTDisplayGraphics getIGraphics() { return (AWTDisplayGraphics) iGraphics; }

	@Override
	public IPoint getModelCoordinates() {
		final Point mouse = getMousePosition();
		return mouse == null ? null : getModelCoordinatesAt(mouse.x, mouse.y);
	}

	private IPoint getModelCoordinatesAt(final int x, final int y) {
		final List<ILayer> layers = getLayersIntersectingAt(x, y);
		for (final ILayer layer : layers) {
			if (layer.isProvidingWorldCoordinates()) {
				final Point coordinates = getLayerCoordinates(layer, x, y);
				return layer.getModelCoordinatesFrom(coordinates.x, coordinates.y, this);
			}
		}
		// See Issue #2783: we dont return null but 0,0.
		// return null;
		return GamaPointFactory.create();
	}

	private List<ILayer> getLayersIntersectingAt(final int x, final int y) {
		final Point origin = getOrigin();
		final List<ILayer> layers = new ArrayList<>();
		for (final ILayer layer : layerManager.getItems()) {
			final int xc = layer.getData().getCoordinates() == LayerCoordinates.SCREEN ? x : x - origin.x;
			final int yc = layer.getData().getCoordinates() == LayerCoordinates.SCREEN ? y : y - origin.y;
			if (layer.containsScreenPoint(xc, yc)) { layers.add(layer); }
		}
		return layers;
	}

	private Point getLayerCoordinates(final ILayer layer, final int x, final int y) {
		if (layer.getData().getCoordinates() == LayerCoordinates.SCREEN) return new Point(x, y);
		final Point origin = getOrigin();
		return new Point(x - origin.x, y - origin.y);
	}

	@Override
	public IPoint getWindowCoordinates() {
		final Point mouse = getMousePosition();
		return GamaPointFactory.create(mouse.x, mouse.y);
	}

	@Override
	public void getModelCoordinatesInfo(final StringBuilder sb) {
		final Point mouse = getMousePosition();
		if (mouse == null) return;
		final List<ILayer> layers = getLayersIntersectingAt(mouse.x, mouse.y);
		for (final ILayer layer : layers) {
			if (layer.isProvidingCoordinates()) {
				final Point coordinates = getLayerCoordinates(layer, mouse.x, mouse.y);
				layer.getModelCoordinatesInfo(coordinates.x, coordinates.y, this, sb);
				return;
			}
		}
		sb.append("No world coordinates");
	}

	@Override
	public double getEnvWidth() { return output.getData().getEnvWidth(); }

	@Override
	public double getEnvHeight() { return output.getData().getEnvHeight(); }

	@Override
	public double getDisplayWidth() { return viewPort.width; }

	/**
	 * Sets the display width.
	 *
	 * @param displayWidth
	 *            the new display width
	 */
	protected void setDisplayWidth(final int displayWidth) { viewPort.width = displayWidth /*- 2*/; }

	@Override
	public IDisplayData getData() { return output.getData(); }

	@Override
	public double getDisplayHeight() { return viewPort.height; }

	/**
	 * Sets the display height.
	 *
	 * @param displayHeight
	 *            the new display height
	 */
	protected void setDisplayHeight(final int displayHeight) { viewPort.height = displayHeight /*- 2*/; }

	@Override
	public IOutput.Display getOutput() { return output; }

	/**
	 * New zoom level.
	 *
	 * @param newZoomLevel
	 *            the new zoom level
	 */
	public void newZoomLevel(final double newZoomLevel) {
		getData().setZoomLevel(newZoomLevel, true);
	}

	@Override
	public double getZoomLevel() {
		if (getData().getZoomLevel() == null) { getData().setZoomLevel(1.0, true); }
		return getData().getZoomLevel();
	}

	@Override
	public void zoomFit() {
		final int w = getWidth() - 2;
		final int h = getHeight() - 2;
		// - 2 to accomodate for #2367
		setMousePosition((int) Math.round((double) w / 2), (int) Math.round((double) h / 2));
		if (resizeImage(w, h, false)) {
			newZoomLevel(1d);
			zoomFit = true;
			centerImage();
			updateDisplay(true);
		}
	}

	/**
	 * Compute bounds from.
	 *
	 * @param vwidth
	 *            the vwidth
	 * @param vheight
	 *            the vheight
	 * @return the int[]
	 */
	private int[] computeBoundsFrom(final int vwidth, final int vheight) {
		if (!layerManager.stayProportional()) return new int[] { vwidth, vheight };
		final int[] dim = new int[2];
		final double widthHeightConstraint = getEnvHeight() / getEnvWidth();
		if (widthHeightConstraint < 1) {
			dim[1] = Math.min(vheight, (int) Math.round(vwidth * widthHeightConstraint));
			dim[0] = Math.min(vwidth, (int) Math.round(dim[1] / widthHeightConstraint));
		} else {
			dim[0] = Math.min(vwidth, (int) Math.round(vheight / widthHeightConstraint));
			dim[1] = Math.min(vheight, (int) Math.round(dim[0] * widthHeightConstraint));
		}
		return dim;
	}

	@Override
	public IPoint getModelCoordinatesFrom(final int xOnScreen, final int yOnScreen, final Point sizeInPixels,
			final Point positionInPixels) {
		final double xScale = sizeInPixels.x / getEnvWidth();
		final double yScale = sizeInPixels.y / getEnvHeight();
		final int xInDisplay = xOnScreen - positionInPixels.x;
		final int yInDisplay = yOnScreen - positionInPixels.y;
		final double xInModel = xInDisplay / xScale;
		final double yInModel = yInDisplay / yScale;
		return GamaPointFactory.create(xInModel, yInModel);
	}

	@Override
	public IEnvelope getVisibleRegionForLayer(final ILayer currentLayer) {
		if (currentLayer instanceof OverlayLayer) return getScope().getSimulation().getEnvelope();
		final IEnvelope e = GamaEnvelopeFactory.create();
		final Point origin = getOrigin();
		int xc = -origin.x;
		int yc = -origin.y;
		e.expandToInclude(currentLayer.getModelCoordinatesFrom(xc, yc, this));
		xc = xc + getIGraphics().getViewWidth();
		yc = yc + getIGraphics().getViewHeight();
		e.expandToInclude(currentLayer.getModelCoordinatesFrom(xc, yc, this));
		return e;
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
	public void runAndUpdate(final Runnable r) {
		new Thread(() -> {
			r.run();
			if (output.isPaused() || getScope().isPaused()) { updateDisplay(true); }
		}).start();
	}

	@Override
	public void dispose() {
		synchronized (renderLock) {
			if (disposed) return;
			disposed = true;
			renderLock.notifyAll();
		}
		renderQueue.close();
		if (adaptiveFrame != null) { adaptiveFrame.flush(); }
		adaptiveFrame = null;
		getData().removeListener(this);
		if (layerManager != null) { layerManager.dispose(); }
		GAMA.releaseScope(getScope());
		setDisplayScope(null);
	}

	@Override
	public void addListener(final IEventLayerListener ell) {
		listeners.add(ell);
	}

	@Override
	public void removeListener(final IEventLayerListener ell) {
		listeners.remove(ell);
	}

	@Override
	public Collection<IEventLayerListener> getLayerListeners() { return listeners; }

	@Override
	public void setBounds(final int x, final int y, final int width, final int height) {
		// DEBUG.OUT("-- Java2D surface set bounds to " + x + " " + y + " | " + width + " " + height);
		if (width == 0 && height == 0 || width == this.getWidth() && height == this.getHeight()) return;
		super.setBounds(x, y, width, height);
	}

	/**
	 * Apply zoom.
	 *
	 * @param factor
	 *            the factor
	 * @return the double
	 */
	double applyZoom(final double factor) {
		double real_factor =
				Math.max(MIN_ZOOM_FACTOR, Math.min(MAX_ZOOM_FACTOR, Math.min(factor, 10 / getZoomLevel())));
		final boolean success = resizeImage(Math.max(10, (int) Math.round(getDisplayWidth() * real_factor)),
				Math.max(10, (int) Math.round(getDisplayHeight() * real_factor)), false);

		if (success) {
			zoomFit = false;
			final double widthHeightConstraint = getEnvHeight() / getEnvWidth();

			if (widthHeightConstraint < 1) {
				newZoomLevel(getDisplayWidth() / getWidth());
			} else {
				newZoomLevel(getDisplayHeight() / getHeight());
			}
		}
		return real_factor;
	}

	/**
	 * Center on view coordinates.
	 *
	 * @param p
	 *            the p
	 */
	private void centerOnViewCoordinates(final Point p) {
		final Point origin = getOrigin();
		final int translationX = p.x - Math.round(getWidth() / (float) 2);
		final int translationY = p.y - Math.round(getHeight() / (float) 2);
		setOrigin(origin.x - translationX, origin.y - translationY);

	}

	/**
	 * Center on display coordinates.
	 *
	 * @param p
	 *            the p
	 */
	void centerOnDisplayCoordinates(final Point p) {
		final Point origin = getOrigin();
		centerOnViewCoordinates(new Point(p.x + origin.x, p.y + origin.y));
	}

	@Override
	public void selectAgentsAroundMouse() {
		final int mousex = getMousePosition().x;
		final int mousey = getMousePosition().y;
		final Point origin = getOrigin();
		final List<ILayer> layers = getLayersIntersectingAt(mousex, mousey);
		if (layers.isEmpty()) return;
		// Modified for Issue #3404 -- now calls the menu asynchronously
		EventQueue.invokeLater(() -> menuManager.buildMenu(mousex, mousey, mousex, mousey, mousex - origin.x,
				mousey - origin.y, layers));

	}

	@Override
	public Collection<IAgent> selectAgent(final int x, final int y) {
		final List<IAgent> result = new ArrayList<>();
		final List<ILayer> layers = getLayersIntersectingAt(x, y);
		for (final ILayer layer : layers) {
			final Point coordinates = getLayerCoordinates(layer, x, y);
			final Set<IAgent> agents = layer.collectAgentsAt(coordinates.x, coordinates.y, this);
			if (!agents.isEmpty()) { result.addAll(agents); }
		}
		return result;
	}

	@Override
	public void layersChanged() {}

	/**
	 * Method changed()
	 *
	 * @see gama.core.outputs.LayeredDisplayData.DisplayDataListener#changed(int, boolean)
	 */
	@Override
	public void changed(final Changes property, final Object value) {

		switch (property) {
			case BACKGROUND -> {
				Color cc = IColor.toAWTColor(GamaColorFactory.castToColor(getScope(), value));
				setBackground(cc);
			}
			default -> {
			}
		}

	}

	@Override
	public boolean isDisposed() { return disposed; }

	@Override
	public Font computeFont(final Font f) {
		if (f == null) return null;
		if (monitor != null && SystemInfo.isWindows() && DPIHelper.isHiDPI(monitor))
			return f.deriveFont(DPIHelper.autoScaleUp(monitor, f.getSize()));
		return f;

	}

	/** The visibility block. */
	java.util.function.Supplier<Boolean> visibilityBlock;

	/** The monitor. */
	private Monitor monitor;

	/**
	 * Sets the visibility.
	 *
	 * @param visibilityBlock
	 *            the new visibility
	 */
	public void setVisibility(final java.util.function.Supplier<Boolean> visibilityBlock) {
		this.visibilityBlock = visibilityBlock;
	}

	@Override
	public boolean isVisible() {
		boolean v = super.isVisible();
		if (!v) return false;
		if (visibilityBlock == null) return v;
		return visibilityBlock.get();
	}

	/**
	 * Sets the monitor.
	 *
	 * @param monitor
	 *            the new monitor
	 */
	public void setMonitor(final Monitor monitor) {
		this.monitor = monitor;

	}

	@Override
	public Rectangle getBoundsForRobotSnapshot() {
		Rectangle result = new Rectangle(getBounds());
		result.setLocation(getLocationOnScreen());
		return result;
	}

}
