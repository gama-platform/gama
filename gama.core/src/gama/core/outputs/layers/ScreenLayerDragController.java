/*******************************************************************************************************
 *
 * ScreenLayerDragController.java, in gama.core, is part of the source code of the GAMA modeling and simulation platform
 * (v.2025-03).
 *
 * (c) 2007-2026 UMI 209 UMMISCO IRD/SU & Partners (IRIT, MIAT, ESPACE-DEV, CTU)
 *
 * Visit https://github.com/gama-platform/gama for license information and contacts.
 *
 ********************************************************************************************************/
package gama.core.outputs.layers;

import java.awt.Point;

import gama.api.ui.displays.IDisplaySurface;

/**
 * Reusable pointer-drag and 4-corner-resize controller enabling bounded, non-fixed screen-space layers (such as
 * {@link OverlayLayer} and {@code ChartLayer}) to be repositioned and live-resized interactively with the mouse across
 * Java2D, OpenGL, and OpenGL4 displays.
 *
 * <p>
 * Hovering a movable/resizable screen frame reveals 4-corner L-bracket anchors and highlights the active corner when
 * hovered or dragged, while still returning {@code false} on idle {@code mouseMove} so model {@code event #mouse_move}
 * handlers remain unobstructed. Dragging any corner resizes the frame live while keeping the opposite corner anchored;
 * dragging the interior repositions the frame; double-clicking an empty region resets both user position and size back
 * to GAML-authored {@code position:} and {@code size:}. Setting {@code fixed: true} disables moving, resizing, and
 * corner anchors.
 * </p>
 */
public final class ScreenLayerDragController {

	public static final int CORNER_NONE = -1;
	public static final int CORNER_TOP_LEFT = 0;
	public static final int CORNER_TOP_RIGHT = 1;
	public static final int CORNER_BOTTOM_RIGHT = 2;
	public static final int CORNER_BOTTOM_LEFT = 3;

	/** Default corner grab square size in logical pixels. */
	public static final int CORNER_HIT_PX = 14;

	/** Outer corner tip size that takes resize precedence even when an inset UI control sits near the corner. */
	public static final int CORNER_OUTER_TIP_PX = 10;

	private static final int MODE_MOVE = -2;
	private static final int DRAG_THRESHOLD_PX = 3;
	private static final long DOUBLE_CLICK_MS = 350L;
	private static final int DOUBLE_CLICK_RADIUS_PX = 5;

	private record GestureState(int mode, int startMouseX, int startMouseY, int startX, int startY, int startW,
			int startH, boolean moved) {}

	private final AbstractLayer layer;
	private volatile IDisplaySurface surface;
	private volatile GestureState gesture;
	private volatile boolean panelHovered;
	private volatile int hoveredCorner = CORNER_NONE;
	private volatile long lastClickTimeMs;
	private volatile int lastClickX;
	private volatile int lastClickY;

	public ScreenLayerDragController(final AbstractLayer layer) {
		this.layer = layer;
	}

	public void attachSurface(final IDisplaySurface displaySurface) {
		this.surface = displaySurface;
	}

	public IDisplaySurface getSurface() { return surface; }

	public boolean isDragging() { return gesture != null; }

	public boolean containsDraggableFrame(final int x, final int y) {
		return layer.getData() instanceof LayerData ld && ld.containsScreenPoint(x, y);
	}

	/**
	 * Returns {@code true} when the 4-corner resize anchors should be rendered on this layer (hovered or actively
	 * moving/resizing, and not {@code fixed: true}).
	 */
	public boolean isAnchorsVisible() {
		return layer.getData() instanceof LayerData ld && ld.isDraggableScreenFrame()
				&& (panelHovered || gesture != null);
	}

	/**
	 * Returns the highlighted corner index ({@code 0..3}) when hovering a corner grab zone or actively resizing that
	 * corner, or {@link #CORNER_NONE} ({@code -1}) otherwise.
	 */
	public int getHighlightedCorner() {
		if (!(layer.getData() instanceof LayerData ld) || !ld.isDraggableScreenFrame()) return CORNER_NONE;
		final GestureState current = gesture;
		if (current != null) return current.mode() >= 0 ? current.mode() : CORNER_NONE;
		return panelHovered ? hoveredCorner : CORNER_NONE;
	}

	/** Returns the corner index ({@code 0..3}) hit by logical pixel {@code (x, y)}, or {@link #CORNER_NONE}. */
	public int hitCorner(final int x, final int y) {
		return hitCorner(x, y, CORNER_HIT_PX);
	}

	/**
	 * Returns the corner index ({@code 0..3}) hit by logical pixel {@code (x, y)} within a corner square capped at
	 * {@code maxGripPx} (and at one third of the smaller panel dimension so small panels retain an interior move zone).
	 */
	public int hitCorner(final int x, final int y, final int maxGripPx) {
		if (!(layer.getData() instanceof LayerData ld) || !ld.containsScreenPoint(x, y)) return CORNER_NONE;
		final Point pos = ld.getPositionInPixels();
		final Point size = ld.getSizeInPixels();
		final int fw = size.x;
		final int fh = size.y;
		final int grip = Math.min(maxGripPx, Math.max(6, Math.min(fw, fh) / 3));
		final boolean left = x < pos.x + grip;
		final boolean right = x >= pos.x + fw - grip;
		final boolean top = y < pos.y + grip;
		final boolean bottom = y >= pos.y + fh - grip;
		if (top && left) return CORNER_TOP_LEFT;
		if (top && right) return CORNER_TOP_RIGHT;
		if (bottom && right) return CORNER_BOTTOM_RIGHT;
		if (bottom && left) return CORNER_BOTTOM_LEFT;
		return CORNER_NONE;
	}

	/**
	 * Updates idle hover state for 4-corner anchor visibility and corner highlighting, triggering a lightweight display
	 * refresh only when hover membership or highlighted corner actually changes.
	 */
	public void updateHover(final int x, final int y, final boolean cornerBlockedByControl) {
		if (gesture != null) return;
		final boolean inside = x != Integer.MIN_VALUE && y != Integer.MIN_VALUE && containsDraggableFrame(x, y);
		final int corner = (inside && !cornerBlockedByControl) ? hitCorner(x, y) : CORNER_NONE;
		if (inside != panelHovered || corner != hoveredCorner) {
			panelHovered = inside;
			hoveredCorner = corner;
			requestRedraw(false);
		}
	}

	public boolean mouseDown(final int x, final int y, final int button) {
		if (button != 1 || !(layer.getData() instanceof LayerData ld) || !ld.containsScreenPoint(x, y)) return false;
		final int corner = hitCorner(x, y);
		final Point pos = ld.getPositionInPixels();
		final Point size = ld.getSizeInPixels();
		final boolean prevHovered = panelHovered;
		final int prevCorner = hoveredCorner;
		panelHovered = true;
		hoveredCorner = corner;
		gesture = new GestureState(corner != CORNER_NONE ? corner : MODE_MOVE, x, y, pos.x, pos.y, size.x, size.y,
				false);
		if (!prevHovered || prevCorner != corner) {
			requestRedraw(false);
		}
		return true;
	}

	public boolean mouseMove(final int x, final int y) {
		final GestureState current = gesture;
		if (current == null) {
			updateHover(x, y, false);
			return false;
		}
		if (x == Integer.MIN_VALUE && y == Integer.MIN_VALUE) return false;
		if (!(layer.getData() instanceof LayerData ld) || !ld.isDraggableScreenFrame()) {
			gesture = null;
			panelHovered = false;
			hoveredCorner = CORNER_NONE;
			return false;
		}
		final int dx = x - current.startMouseX();
		final int dy = y - current.startMouseY();
		final int threshold = current.mode() >= 0 ? 1 : DRAG_THRESHOLD_PX;
		if (!current.moved() && Math.abs(dx) < threshold && Math.abs(dy) < threshold) return true;
		gesture = new GestureState(current.mode(), current.startMouseX(), current.startMouseY(), current.startX(),
				current.startY(), current.startW(), current.startH(), true);
		if (current.mode() == MODE_MOVE) {
			if (ld.setUserScreenPositionInPixels(current.startX() + dx, current.startY() + dy)) {
				requestRedraw(true);
			}
		} else {
			final int corner = current.mode();
			final int minW = ld.getMinUserScreenWidth();
			final int minH = ld.getMinUserScreenHeight();
			final int vw = ld.getLastViewWidth();
			final int vh = ld.getLastViewHeight();
			final int anchorRight = current.startX() + current.startW();
			final int anchorBottom = current.startY() + current.startH();
			final int newX, newW, newY, newH;
			if (corner == CORNER_TOP_LEFT || corner == CORNER_BOTTOM_LEFT) {
				newX = Math.clamp(current.startX() + dx, 0, Math.max(0, anchorRight - minW));
				newW = Math.max(minW, anchorRight - newX);
			} else {
				newX = current.startX();
				final int maxW = vw > 0 ? Math.max(minW, vw - newX) : Integer.MAX_VALUE;
				newW = Math.clamp(current.startW() + dx, minW, maxW);
			}
			if (corner == CORNER_TOP_LEFT || corner == CORNER_TOP_RIGHT) {
				newY = Math.clamp(current.startY() + dy, 0, Math.max(0, anchorBottom - minH));
				newH = Math.max(minH, anchorBottom - newY);
			} else {
				newY = current.startY();
				final int maxH = vh > 0 ? Math.max(minH, vh - newY) : Integer.MAX_VALUE;
				newH = Math.clamp(current.startH() + dy, minH, maxH);
			}
			if (ld.setUserScreenBoundsInPixels(newX, newY, newW, newH)) {
				requestRedraw(true);
			}
		}
		return true;
	}

	public boolean mouseUp(final int x, final int y, final int button) {
		final GestureState current = gesture;
		if (current == null || button != 1) return false;
		mouseMove(x, y);
		final GestureState finished = gesture;
		gesture = null;
		final boolean insideAfter = x != Integer.MIN_VALUE && y != Integer.MIN_VALUE && containsDraggableFrame(x, y);
		panelHovered = insideAfter;
		hoveredCorner = insideAfter ? hitCorner(x, y) : CORNER_NONE;
		if (finished != null && !finished.moved() && layer.getData() instanceof LayerData ld) {
			final long now = System.currentTimeMillis();
			if (ld.hasUserScreenBounds() && now - lastClickTimeMs <= DOUBLE_CLICK_MS
					&& Math.abs(x - lastClickX) <= DOUBLE_CLICK_RADIUS_PX
					&& Math.abs(y - lastClickY) <= DOUBLE_CLICK_RADIUS_PX) {
				ld.resetUserScreenBounds();
				lastClickTimeMs = 0L;
				requestRedraw(true);
				return true;
			}
			lastClickTimeMs = now;
			lastClickX = x;
			lastClickY = y;
		}
		requestRedraw(false);
		return true;
	}

	public void cancel() {
		final boolean wasVisible = gesture != null || panelHovered || hoveredCorner != CORNER_NONE;
		gesture = null;
		panelHovered = false;
		hoveredCorner = CORNER_NONE;
		if (wasVisible) {
			requestRedraw(false);
		}
	}

	public void dispose() {
		gesture = null;
		panelHovered = false;
		hoveredCorner = CORNER_NONE;
		surface = null;
		lastClickTimeMs = 0L;
	}

	private void requestRedraw(final boolean forceLayerRebuild) {
		if (forceLayerRebuild) {
			layer.forceRedrawingOnce();
		}
		final IDisplaySurface s = surface;
		if (s != null && !s.isDisposed()) {
			s.updateDisplay(forceLayerRebuild);
		}
	}
}
