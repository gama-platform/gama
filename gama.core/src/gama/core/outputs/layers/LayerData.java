/*******************************************************************************************************
 *
 * LayerData.java, in gama.core, is part of the source code of the GAMA modeling and simulation platform (v.2025-03).
 *
 * (c) 2007-2026 UMI 209 UMMISCO IRD/SU & Partners (IRIT, MIAT, ESPACE-DEV, CTU)
 *
 * Visit https://github.com/gama-platform/gama for license information and contacts.
 *
 ********************************************************************************************************/
package gama.core.outputs.layers;

import static gama.annotations.constants.IKeyword.FADING;
import static gama.annotations.constants.IKeyword.POSITION;
import static gama.annotations.constants.IKeyword.REFRESH;
import static gama.annotations.constants.IKeyword.ROTATE;
import static gama.annotations.constants.IKeyword.SELECTABLE;
import static gama.annotations.constants.IKeyword.SIZE;
import static gama.annotations.constants.IKeyword.TRACE;
import static gama.annotations.constants.IKeyword.TRANSPARENCY;
import static gama.annotations.constants.IKeyword.VISIBLE;
import static gama.api.gaml.types.Types.BOOL;
import static gama.api.gaml.types.Types.FLOAT;
import static gama.api.gaml.types.Types.INT;
import static gama.api.gaml.types.Types.POINT;

import java.awt.Point;
import java.util.concurrent.atomic.AtomicBoolean;

import gama.api.exceptions.GamaRuntimeException;
import gama.api.gaml.expressions.IExpression;
import gama.api.gaml.types.Cast;
import gama.api.runtime.scope.IScope;
import gama.api.types.geometry.GamaPointFactory;
import gama.api.types.geometry.IPoint;
import gama.api.ui.displays.IGraphics;
import gama.api.ui.layers.ILayerData;
import gama.api.ui.layers.ILayerStatement;
import gama.api.ui.layers.LayerCoordinates;
import gama.api.utils.AttributeHolder;
import gama.api.utils.geometry.IEnvelope;

/**
 * Written by drogoul Modified on 16 nov. 2010
 *
 * @todo Description
 *
 */
public class LayerData extends AttributeHolder implements ILayerData {

	public static final String COORDINATES = "coordinates";
	public static final String REFERENTIAL = "referential";
	public static final String FIXED = "fixed";
	public static final int MIN_USER_SCREEN_WIDTH = 80;
	public static final int MIN_USER_SCREEN_HEIGHT = 56;
	public static final String COORDINATES_DOC = "XY placement convention: #world uses model units without a threshold at 1; #screen uses fractions for magnitudes below 1 and logical pixels from 1, independently per component. Overlays and charts default to #screen; other layers default to #world. Negative screen positions are measured from the opposite edge. World Z rules are unchanged; screen frames have no world-depth placement. An omitted size fills the reference extent.";
	public static final String REFERENTIAL_DOC = "The coordinate system of draw contents, independently of layer placement. In #screen, at: and rectangular size: use the layer's dimensions as their reference, fractions below 1 and logical pixels from 1; geometric lengths are pixels and #px is 1. In #world, contents use model units. A screen overlay fits world contents uniformly into its frame from the upper-left corner; screen graphics scale them independently along X and Y. Neither clips overflowing drawings. Font sizes keep their nominal typographic meaning in both modes. Graphics and overlays inherit coordinates, including its default; screen contents require screen placement.";
	public static final String POSITION_DOC = "Position of the upper-left corner of the layer. In #world, XY values are model units, including values below 1 and negative positions. In #screen, magnitudes strictly below 1 are viewport fractions and values from 1 are logical pixels; negative values count from the opposite edge. Overlays and charts default to #screen; other layers default to #world. World-layer Z behavior is unchanged; screen frames have no world-depth placement.";
	public static final String SIZE_DOC = "Extent of the layer from its origin. In #world, XY values are model units. In #screen, magnitudes strictly below 1 are viewport fractions and values from 1 are logical pixels: {1,1} is one pixel by one pixel. Omitting size fills the reference extent. Overlays and charts default to #screen; other layers default to #world. The Z component retains the existing scaling convention.";
	public static final String REFRESH_DOC = "In OpenGL displays, refresh: false retains the layer's drawings instead of rebuilding them each step. The drawings are built when the layer first becomes visible and rebuilt once each time it is shown after being hidden. Explicit display redraws can also rebuild them. Java2D continues to redraw layers.";
	public static final String FIXED_DOC = "In #screen coordinates, when true, locks the frame in place and prevents interactive mouse moving and corner resizing of this bounded overlay, mini-map, or chart (false by default).";

	private final LayerCoordinates coordinates;
	private final LayerCoordinates contentCoordinates;
	private boolean defaultSize;

	private static LayerCoordinates readCoordinates(final ILayerStatement def, final String facet,
			final LayerCoordinates fallback) {
		final IExpression<?> expression = def.getFacet(facet);
		if (expression == null) return fallback;
		if (!expression.isConst()) throw GamaRuntimeException.error(facet + " must be a constant #screen or #world", null);
		return switch (String.valueOf(expression.getConstValue())) {
			case "screen" -> LayerCoordinates.SCREEN;
			case "world" -> LayerCoordinates.WORLD;
			default -> throw GamaRuntimeException.error(facet + " must be #screen or #world", null);
		};
	}

	@Override
	public LayerCoordinates getCoordinates() { return coordinates; }

	@Override
	public LayerCoordinates getContentCoordinates() { return contentCoordinates; }

	static {
		// DEBUG.OFF();
	}

	/** The position in pixels. */
	protected final Point positionInPixels = new Point();

	/** The size in pixels. */
	protected final Point sizeInPixels = new Point();

	/** The visible region. */
	IEnvelope visibleRegion;

	/** The rotation. */
	final Attribute<Double> rotation;

	/** The size. */
	Attribute<IPoint> size;

	/** The position. */
	Attribute<IPoint> position;

	/** The refresh. */
	final Attribute<Boolean> refresh;

	/** The fading. */
	final Attribute<Boolean> fading;

	/** The trace. */
	final Attribute<Integer> trace;

	/** The selectable. */
	Attribute<Boolean> selectable;

	/** The transparency. */
	Attribute<Double> transparency;

	/** The visible. */
	Attribute<Boolean> visible;

	/**
	 * Optional interactive menu override for layer visibility; clears automatically when a dynamic GAML {@code visible:}
	 * expression subsequently changes value.
	 */
	private volatile Boolean userVisibleOverride;
	private volatile Boolean gamlVisibleAtOverride;

	/** Whether interactive screen-space mouse move/resize is disabled on this layer. */
	Attribute<Boolean> fixed;

	private final AtomicBoolean hiddenSinceLastVisibleUpdate = new AtomicBoolean();

	/** The structural change by user. */
	volatile boolean structuralChangeByUser;

	/** Last logical viewport dimensions observed in {@link #computePixelsDimensions(IGraphics)}. */
	private volatile int lastViewWidth;
	private volatile int lastViewHeight;

	/** Interactive mouse-drag override in GAMA {@code #screen} integer pixel coordinates. */
	private volatile boolean hasUserScreenPosition;
	private volatile double userScreenCoordX;
	private volatile double userScreenCoordY;

	/** Interactive mouse-corner-resize override in logical pixels. */
	private volatile boolean hasUserScreenSize;
	private volatile int userScreenWidth;
	private volatile int userScreenHeight;

	/**
	 * Instantiates a new layer data.
	 *
	 * @param def
	 *            the def
	 * @throws GamaRuntimeException
	 *             the gama runtime exception
	 */
	public LayerData(final ILayerStatement def) throws GamaRuntimeException {
		super(def);
		coordinates = readCoordinates(def, COORDINATES, LayerCoordinates.defaultFor(def.getKeyword()));
		final boolean graphic = def instanceof GraphicLayerStatement;
		contentCoordinates = readCoordinates(def, REFERENTIAL,
				graphic ? coordinates : LayerCoordinates.WORLD);
		if (contentCoordinates == LayerCoordinates.SCREEN && coordinates == LayerCoordinates.WORLD) {
			throw GamaRuntimeException.error("Screen contents require coordinates: #screen", null);
		}
		final IExpression<?> sizeExp = def.getFacet(SIZE);
		defaultSize = sizeExp == null || def instanceof MeshLayerStatement && sizeExp.getGamlType().isNumber();
		size = create(SIZE, sizeExp, POINT, GamaPointFactory.create(1, 1, 1));
		final IExpression<?> posExp = def.getFacet(POSITION);
		position = create(POSITION, posExp, POINT, GamaPointFactory.create());
		refresh = create(REFRESH, def.getRefreshFacet(), BOOL, true);
		fading = create(FADING, BOOL, false);
		visible = create(VISIBLE, BOOL, true);
		fixed = create(FIXED, BOOL, false);
		trace = create(TRACE, (scope, exp) -> exp.getGamlType() == BOOL && Cast.asBool(scope, exp.value(scope))
				? Integer.MAX_VALUE : Cast.asInt(scope, exp.value(scope)), INT, 0);
		selectable = create(SELECTABLE, BOOL, true);
		transparency = create(TRANSPARENCY,
				(scope, exp) -> Math.min(Math.max(Cast.asFloat(scope, exp.value(scope)), 0d), 1d), FLOAT, 0d);
		rotation = create(ROTATE, FLOAT, 0d);

	}

	@Override
	public boolean compute(final IScope scope, final IGraphics g) throws GamaRuntimeException {
		final LayerCoordinates previous = g.setCoordinateSystem(coordinates);
		try {
			this.refresh(scope);
			if (userVisibleOverride != null) {
				final Boolean currentGaml = visible.get();
				if (visible.changed() && !java.util.Objects.equals(currentGaml, gamlVisibleAtOverride)) {
					userVisibleOverride = null;
					gamlVisibleAtOverride = null;
				}
			}
			if (coordinates == LayerCoordinates.SCREEN && getRotation() != 0d) {
				throw GamaRuntimeException.error("Rotating screen layers is not supported; rotate individual drawings instead", scope);
			}
			computePixelsDimensions(g);
		} finally {
			g.setCoordinateSystem(previous);
		}
		if (!Boolean.TRUE.equals(isVisible())) {
			hiddenSinceLastVisibleUpdate.set(true);
			return false;
		}
		return hiddenSinceLastVisibleUpdate.getAndSet(false);
	}

	@Override
	public void setTransparency(final double f) {
		transparency = create(TRANSPARENCY, Math.min(Math.max(f, 0d), 1d));
		structuralChangeByUser = true;
	}

	@Override
	public void setSize(final IPoint p) {
		setSize(p.getX(), p.getY(), p.getZ());
	}

	@Override
	public void setSize(final double width, final double height, final double depth) {
		defaultSize = false;
		hasUserScreenSize = false;
		size = create(SIZE, GamaPointFactory.create(width, height, depth));
	}

	@Override
	public void setPosition(final IPoint p) {
		setPosition(p.getX(), p.getY(), p.getZ());
	}

	@Override
	public void setPosition(final double x, final double y, final double z) {
		hasUserScreenPosition = false;
		position = create(POSITION, GamaPointFactory.create(x, y, z));
	}

	@Override
	public final Double getTransparency(final IScope scope) {
		return transparency.get();
	}

	@Override
	public IPoint getPosition() {
		// DEBUG.OUT("Position.z = " + position.get().z);
		return position.get();
	}

	@Override
	public IPoint getSize() { return size.get(); }

	/** Returns whether the layer uses the default full-world/full-viewport extent rather than an explicit {@code size:} facet. */
	public boolean isDefaultSize() { return defaultSize; }

	@Override
	public Boolean getRefresh() { return refresh.get(); }

	@Override
	public void setSelectable(final Boolean b) { selectable = create(SELECTABLE, b); }

	/**
	 * Method getTrace()
	 *
	 * @see gama.api.ui.layers.ILayerData#getTrace()
	 */
	@Override
	public Integer getTrace() { return trace.get(); }

	@Override
	public Double getRotation() { return rotation.get(); }

	/**
	 * Method getFading()
	 *
	 * @see gama.api.ui.layers.ILayerData#getFading()
	 */
	@Override
	public Boolean getFading() { return fading.get(); }

	@Override
	public Boolean isSelectable() { return selectable.get(); }

	@Override
	public Point getSizeInPixels() { return sizeInPixels; }

	@Override
	public Point getPositionInPixels() { return positionInPixels; }

	/** Resolves the rectangle once per layer update for all renderers. */
	@Override
	public void computePixelsDimensions(final IGraphics g) {
		final IPoint p = getPosition();
		final IPoint s = getSize();
		double x, y, w, h;
		if (coordinates == LayerCoordinates.SCREEN) {
			final double width = g.getViewWidth();
			final double height = g.getViewHeight();
			lastViewWidth = (int) Math.round(width);
			lastViewHeight = (int) Math.round(height);
			if (hasUserScreenSize) {
				w = width > 0d ? Math.min(userScreenWidth, width) : userScreenWidth;
				h = height > 0d ? Math.min(userScreenHeight, height) : userScreenHeight;
			} else {
				w = defaultSize ? width : LayerCoordinates.screenLength(s.getX(), width);
				h = defaultSize ? height : LayerCoordinates.screenLength(s.getY(), height);
			}
			if (hasUserScreenPosition) {
				x = LayerCoordinates.screenPosition(userScreenCoordX, width);
				y = LayerCoordinates.screenPosition(userScreenCoordY, height);
				if (width > 0d) { x = Math.clamp(x, 0d, Math.max(0d, width - w)); }
				if (height > 0d) { y = Math.clamp(y, 0d, Math.max(0d, height - h)); }
			} else {
				x = LayerCoordinates.screenPosition(p.getX(), width);
				y = LayerCoordinates.screenPosition(p.getY(), height);
			}
		} else {
			final double width = g.getDisplayWidth();
			final double height = g.getDisplayHeight();
			final double xr = width / g.getEnvWidth();
			final double yr = height / g.getEnvHeight();
			x = p.getX() * xr;
			y = p.getY() * yr;
			w = defaultSize ? width : s.getX() * xr;
			h = defaultSize ? height : s.getY() * yr;
		}
		if (!Double.isFinite(x) || !Double.isFinite(y) || !Double.isFinite(w) || !Double.isFinite(h)
				|| w < 0 || h < 0) {
			throw GamaRuntimeException.error("Layer position and size must be finite, and size must be non-negative", null);
		}
		getPositionInPixels().setLocation(x, y);
		getSizeInPixels().setLocation(w, h);
	}

	/**
	 * Applies an interactive screen-space pixel position from mouse dragging, clamping within the viewport and
	 * anchoring to the nearer viewport edges so corner panels stay docked across window resizes.
	 *
	 * @return {@code true} if the pixel location changed
	 */
	public boolean setUserScreenPositionInPixels(final int pxX, final int pxY) {
		final int vw = lastViewWidth;
		final int vh = lastViewHeight;
		final int fw = Math.max(1, sizeInPixels.x);
		final int fh = Math.max(1, sizeInPixels.y);
		final int clampedX = vw > 0 ? Math.clamp(pxX, 0, Math.max(0, vw - fw)) : Math.max(0, pxX);
		final int clampedY = vh > 0 ? Math.clamp(pxY, 0, Math.max(0, vh - fh)) : Math.max(0, pxY);
		final int prevX = positionInPixels.x;
		final int prevY = positionInPixels.y;
		this.userScreenCoordX = (vw > fw && clampedX > (vw - fw) / 2) ? (clampedX - vw) : clampedX;
		this.userScreenCoordY = (vh > fh && clampedY > (vh - fh) / 2) ? (clampedY - vh) : clampedY;
		this.hasUserScreenPosition = true;
		getPositionInPixels().setLocation(clampedX, clampedY);
		return clampedX != prevX || clampedY != prevY;
	}

	/**
	 * Applies an interactive screen-space pixel rectangle from live corner resizing, clamping width and height to
	 * minimum/viewport bounds and updating edge-anchored screen coordinates.
	 *
	 * @return {@code true} if either the pixel size or pixel position changed
	 */
	public boolean setUserScreenBoundsInPixels(final int pxX, final int pxY, final int pxW, final int pxH) {
		final int vw = lastViewWidth;
		final int vh = lastViewHeight;
		final int minW = getMinUserScreenWidth();
		final int minH = getMinUserScreenHeight();
		final int clampedW = vw > 0 ? Math.clamp(pxW, minW, vw) : Math.max(minW, pxW);
		final int clampedH = vh > 0 ? Math.clamp(pxH, minH, vh) : Math.max(minH, pxH);
		final int prevW = sizeInPixels.x;
		final int prevH = sizeInPixels.y;
		this.userScreenWidth = clampedW;
		this.userScreenHeight = clampedH;
		this.hasUserScreenSize = true;
		getSizeInPixels().setLocation(clampedW, clampedH);
		final boolean posChanged = setUserScreenPositionInPixels(pxX, pxY);
		return posChanged || clampedW != prevW || clampedH != prevH;
	}

	/** Restores the GAML-authored {@code position:} expression on the next layout computation. */
	public void resetUserScreenPosition() {
		this.hasUserScreenPosition = false;
	}

	/** Restores both the GAML-authored {@code position:} and {@code size:} expressions on the next layout computation. */
	public void resetUserScreenBounds() {
		this.hasUserScreenPosition = false;
		this.hasUserScreenSize = false;
	}

	/** Returns {@code true} if the user has interactively dragged this screen layer away from its initial position. */
	public boolean hasUserScreenPosition() {
		return hasUserScreenPosition;
	}

	/** Returns {@code true} if the user has interactively resized this screen layer away from its initial size. */
	public boolean hasUserScreenSize() {
		return hasUserScreenSize;
	}

	/** Returns {@code true} if the user has interactively moved or resized this screen layer. */
	public boolean hasUserScreenBounds() {
		return hasUserScreenPosition || hasUserScreenSize;
	}

	public int getLastViewWidth() { return lastViewWidth; }

	public int getLastViewHeight() { return lastViewHeight; }

	public int getMinUserScreenWidth() {
		final int vw = lastViewWidth;
		return vw > 0 ? Math.min(MIN_USER_SCREEN_WIDTH, Math.max(24, vw)) : MIN_USER_SCREEN_WIDTH;
	}

	public int getMinUserScreenHeight() {
		final int vh = lastViewHeight;
		return vh > 0 ? Math.min(MIN_USER_SCREEN_HEIGHT, Math.max(24, vh)) : MIN_USER_SCREEN_HEIGHT;
	}

	/** Returns {@code true} when {@code fixed: true} locks this screen layer against mouse moving and resizing. */
	public Boolean isFixed() { return fixed.get(); }

	/** Programmatically sets whether this screen layer is locked against interactive mouse moving and resizing. */
	public void setFixed(final Boolean b) {
		fixed = create(FIXED, Boolean.valueOf(b != null && b));
	}

	/**
	 * Returns {@code true} when this layer is a visible, non-fixed, bounded screen-space frame smaller than the full
	 * viewport (and therefore eligible for interactive mouse repositioning and corner resizing without blocking
	 * background camera/scene interaction).
	 */
	public boolean isDraggableScreenFrame() {
		if (coordinates != LayerCoordinates.SCREEN || !Boolean.TRUE.equals(isVisible())
				|| Boolean.TRUE.equals(isFixed()) || defaultSize)
			return false;
		final int fw = sizeInPixels.x;
		final int fh = sizeInPixels.y;
		if (fw <= 0 || fh <= 0) return false;
		if (hasUserScreenPosition || hasUserScreenSize) return true;
		final int vw = lastViewWidth;
		final int vh = lastViewHeight;
		return vw <= 0 || vh <= 0 || fw < vw - 4 || fh < vh - 4;
	}

	/** Returns {@code true} if logical viewport pixel {@code (x, y)} lies inside this draggable screen frame. */
	public boolean containsScreenPoint(final int x, final int y) {
		if (!isDraggableScreenFrame()) return false;
		final int px = positionInPixels.x;
		final int py = positionInPixels.y;
		return x >= px && x < px + sizeInPixels.x && y >= py && y < py + sizeInPixels.y;
	}

	@Override
	public void setVisibleRegion(final IEnvelope e) { visibleRegion = e; }

	@Override
	public IEnvelope getVisibleRegion() { return visibleRegion; }

	/**
	 * Checks if is visible.
	 *
	 * @return
	 */
	@Override
	public Boolean isVisible() {
		final Boolean override = userVisibleOverride;
		return override != null ? override : visible.get();
	}

	/**
	 * Sets the visible.
	 *
	 * @param b
	 *            the new visible
	 */
	@Override
	public void setVisible(final Boolean b) {
		final boolean next = Boolean.TRUE.equals(b);
		final boolean current = Boolean.TRUE.equals(isVisible());
		// Store an explicit override rather than re-reading the GAML visible: facet, so menu Hide/Show works on both
		// constant and dynamic visible: layers while clearing if GAML later flips its own visible: expression.
		userVisibleOverride = next;
		gamlVisibleAtOverride = visible.get();
		if (current != next) {
			if (!next) { hiddenSinceLastVisibleUpdate.set(true); }
			structuralChangeByUser = true;
		}
	}

	/**
	 * Checks for structurally changed.
	 *
	 * @return true, if successful
	 */
	@Override
	public boolean hasStructurallyChanged() {
		boolean result = transparency.changed() || trace.changed() || refresh.changed()
				|| structuralChangeByUser;
		structuralChangeByUser = false;
		return result;
	}

}
