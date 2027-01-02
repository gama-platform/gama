/*******************************************************************************************************
 *
 * LayeredDisplayMultiListener.java, in gama.ui.experiment, is part of the source code of the GAMA modeling and
 * simulation platform (v.2025-03).
 *
 * (c) 2007-2026 UMI 209 UMMISCO IRD/SU & Partners (IRIT, MIAT, ESPACE-DEV, CTU)
 *
 * Visit https://github.com/gama-platform/gama for license information and contacts.
 *
 ********************************************************************************************************/
package gama.ui.experiment.views.displays;

import java.util.HashSet;
import java.util.Set;

import org.eclipse.swt.SWT;
import org.eclipse.swt.graphics.Point;

import gama.api.GAMA;
import gama.api.runtime.SystemInfo;
import gama.api.ui.displays.IDisplaySurface;
import gama.api.ui.layers.KeyCombination;
import gama.dev.DEBUG;
import gama.ui.shared.utils.WorkbenchHelper;
import gama.ui.shared.views.WorkaroundForIssue1353;

/**
 * The listener interface for receiving layeredDisplayMulti events. The class that is interested in processing a
 * layeredDisplayMulti event implements this interface, and the object created with that class is registered with a
 * component using the component's <code>addLayeredDisplayMultiListener<code> method. When the layeredDisplayMulti event
 * occurs, that object's appropriate method is invoked.
 *
 * @see LayeredDisplayMultiEvent
 */
public class LayeredDisplayMultiListener {

	static {
		DEBUG.ON();
	}

	/** The view. */
	private final LayeredDisplayDecorator view;

	/** The surface. */
	private final IDisplaySurface surface;

	/** The mouse is down. */
	volatile boolean mouseIsDown;

	/** The in menu. */
	volatile boolean inMenu;

	/** The last enter time. */
	volatile long lastEnterTime;

	/** The last enter position. */
	volatile Point lastEnterPosition;

	/** The suppress next enter. */
	volatile boolean suppressNextEnter;

	/** The pressed characters. */
	final Set<Character> pressedCharacters = new HashSet<>();

	/** The pressed special characters. */
	final Set<Integer> pressedSpecialCharacters = new HashSet<>();

	/**
	 * Instantiates a new layered display multi listener.
	 *
	 * @param surface
	 *            the surface
	 * @param deco
	 *            the deco
	 */
	public LayeredDisplayMultiListener(final IDisplaySurface surface, final LayeredDisplayDecorator deco) {
		this.view = deco;
		this.surface = surface;

	}

	/**
	 * Key pressed.
	 *
	 * @param e
	 *            the e
	 * @param isCommand
	 */
	public void keyPressed(final char e) {
		DEBUG.OUT("Key pressed: " + e);
		pressedCharacters.add(e);
		for (Character c : pressedCharacters) { surface.dispatchKeyEvent(c); }
		view.requestOverlayUpdate();
	}

	/** Observe one native key press, without replaying held keys or consuming shortcuts. */
	public void userKeyPressed(final String key) {
		surface.dispatchUserKeyEvent(key);
	}

	/** Observe mouse input before the legacy interaction and modifier filters. */
	public void userMouseEvent(final String action, final int x, final int y, final int button) {
		if (!surface.hasUserMouseListeners()) return;
		surface.dispatchUserMouseEvent(action, x, y, button);
	}

	/** Dispatch the native event's modifier snapshot, without tracking sticky modifier state. */
	public void keyCombinationPressed(final String key, final boolean ctrl, final boolean shift,
			final boolean alt, final boolean cmd) {
		final int modifiers = KeyCombination.modifiers(ctrl, shift, alt, cmd);
		if (key != null && modifiers != 0) {
			surface.dispatchKeyCombination(new KeyCombination(key, modifiers));
		}
	}

	/**
	 * Special key pressed.
	 *
	 * @param keyCode
	 *            the key code
	 */
	public void specialKeyPressed(final int keyCode) {
		pressedSpecialCharacters.add(keyCode);
		for (Integer code : pressedSpecialCharacters) { surface.dispatchSpecialKeyEvent(code); }
		view.requestOverlayUpdate();
	}

	/**
	 * Key released.
	 *
	 * @param e
	 *            the e
	 * @param command
	 *            the command
	 */
	public void keyReleased(final char e) {
		DEBUG.OUT("Key released in LayeredDisplayMultiListener: " + e);
		pressedCharacters.remove(e);
	}

	/**
	 * Special key released.
	 *
	 * @param keyCode
	 *            the key code
	 */
	public void specialKeyReleased(final int keyCode) {
		pressedSpecialCharacters.remove(keyCode);
	}

	/**
	 * Mouse enter.
	 *
	 * @param x
	 *            the x
	 * @param y
	 *            the y
	 * @param modifier
	 *            the modifier
	 * @param button
	 *            the button
	 */
	public void mouseEnter(final int x, final int y, final boolean modifier, final int button) {
		if (suppressNextEnter) {
			// DEBUG.LOG("One mouse enter suppressed");
			suppressNextEnter = false;
			return;
		}
		setMousePosition(x, y);
		if (modifier) return;
		if (button > 0) return;
		final long currentTime = System.currentTimeMillis();
		final Point previousEnter = lastEnterPosition;
		if (previousEnter != null && currentTime - lastEnterTime < 100 && previousEnter.x == x && previousEnter.y == y)
			return;
		lastEnterTime = System.currentTimeMillis();
		lastEnterPosition = new Point(x, y);
		// DEBUG.LOG("Mouse entering " + e);
		surface.dispatchMouseEvent(SWT.MouseEnter, x, y);
	}

	/**
	 * Mouse exit.
	 *
	 * @param x
	 *            the x
	 * @param y
	 *            the y
	 * @param modifier
	 *            the modifier
	 * @param button
	 *            the button
	 */
	public void mouseExit(final int x, final int y, final boolean modifier, final int button) {
		final var controls = surface.getControlLayer();
		if (controls != null) controls.cancelControlInteraction();
		// An exit is not a duplicate enter; the next re-entry must also be delivered, even at the same coordinates.
		lastEnterPosition = null;
		setMousePosition(-1, -1);
		if (button > 0) return;
		// DEBUG.LOG("Mouse exiting " + e);

		surface.dispatchMouseEvent(SWT.MouseExit, x, y);
		if (!view.isFullScreen() && WorkaroundForIssue1353.isInstalled()) {
			// suppressNextEnter = true;
			// DEBUG.LOG("Invoking WorkaroundForIssue1353");
			WorkaroundForIssue1353.showShell();
		}

	}

	/**
	 * Mouse hover.
	 *
	 * @param button
	 *            the button
	 */
	public void mouseHover(final int x, final int y, final int button) {
		if (button > 0) return;
		// DEBUG.LOG("Mouse hovering on " + view.getPartName());
		surface.dispatchMouseEvent(SWT.MouseHover, x, y);
	}

	/**
	 * Mouse move.
	 *
	 * @param x
	 *            the x
	 * @param y
	 *            the y
	 * @param modifier
	 *            the modifier
	 */
	public void mouseMove(final int x, final int y, final boolean modifier) {
		view.requestOverlayUpdate();
		final var controls = surface.getControlLayer();
		if (controls != null && controls.controlMouseMove(x, y) || modifier) {
			setMousePosition(x, y);
			return;
		}
		// DEBUG.LOG("Mouse moving on " + view.view.getPartName() + " at (" + x + "," + y + ")");
		if (mouseIsDown) {
			// Depending on the plateform or display, this case is never called,
			// because DragDetect events are emitted instead. But on Windows
			// Java2D displays, it seems that MouseMove events are emitted even
			// when the mouse button is down.

			// Eventually moves the surface view
			surface.draggedTo(x, y);
			// Updates the mouse position. If the surface view is locked, the
			// mouse actually moves in the environment. Is the surface is
			// dragged, the environment follows the mouse so the #user_location
			// technically does not change, but approximations are not likely to
			// break anything.

			setMousePosition(x, y);
			surface.dispatchMouseEvent(SWT.DragDetect, x, y);
		} else {
			setMousePosition(x, y);
			surface.dispatchMouseEvent(SWT.MouseMove, x, y);
		}

	}

	/**
	 * Mouse down event fired
	 *
	 * @param x
	 *            the x coordinate relative to the display (in pixels, not model coordinates)
	 * @param y
	 *            the y coordinate relative to the display (in pixels, not model coordinates)
	 * @param button
	 *            the button clicked (1 for left, 2 for middle, 3 for right)
	 * @param modifier
	 *            whetehr ALT, CTRL, CMD, META or other modifiers are used
	 */
	public void mouseDown(final int x, final int y, final int button, final boolean modifier) {
		// DEBUG.LOG("Mouse down at " + x + ", " + y);
		setMousePosition(x, y);
		final var controls = surface.getControlLayer();
		if (controls != null && controls.controlMouseDown(x, y, button)) return;
		if (inMenu) {
			inMenu = false;
			return;
		}
		if (modifier || SystemInfo.isWindows() && button == 3) // mouseDown(...)
			// event
			// *before* the menuDetected(..) one.
			// No need to patch mouseUp(...) right now
			return;
		mouseIsDown = true;
		surface.dispatchMouseEvent(SWT.MouseDown, x, y);
	}

	/**
	 * Mouse up event fired
	 *
	 * @param x
	 *            the x coordinate relative to the display (in pixels, not model coordinates)
	 * @param y
	 *            the y coordinate relative to the display (in pixels, not model coordinates)
	 * @param button
	 *            the button clicked (1 for left, 2 for middle, 3 for right)
	 * @param modifier
	 *            whetehr ALT, CTRL, CMD, META or other modifiers are used
	 */
	public void mouseUp(final int x, final int y, final int button, final boolean modifier) {
		final var controls = surface.getControlLayer();
		if (controls != null && controls.controlMouseUp(x, y, button)) {
			mouseIsDown = false;
			return;
		}
		// DEBUG.LOG("Mouse up at " + x + ", " + y + " on " + view.getPartName());
		// In case the mouse has moved (for example on a menu)
		if (!mouseIsDown) return;
		setMousePosition(x, y);
		// Always reset mouseIsDown so it cannot get stuck at true when modifier keys are held during mouse release
		mouseIsDown = false;
		if (modifier) return;
		if (!view.isFullScreen() && WorkaroundForIssue1353.isInstalled()) { WorkaroundForIssue1353.showShell(); }
		surface.dispatchMouseEvent(SWT.MouseUp, x, y);
	}

	/**
	 * Menu detected.
	 *
	 * @param x
	 *            the x
	 * @param y
	 *            the y
	 */
	public void menuDetected(final int x, final int y) {
		// Suppress duplicate menu triggers only while the popup menu is actively open; clear inMenu on menuHidden so
		// consecutive right-clicks work without requiring an intermediate left-click or focus cycle.
		if (inMenu && view != null && view.menuManager != null && view.menuManager.isMenuOpen()) return;
		if (view != null && view.menuManager != null) {
			view.menuManager.setOnMenuHidden(this::menuClosed);
		}
		inMenu = surface.canTriggerContextualMenu();
		setMousePosition(x, y);
		surface.dispatchMouseEvent(SWT.MenuDetect, x, y);
		if (inMenu) { surface.selectAgentsAroundMouse(); }
	}

	/** Clears menu-active tracking as soon as the context menu closes. */
	public void menuClosed() {
		inMenu = false;
	}

	/**
	 * Drag detected.
	 */
	public void dragDetected(final int x, final int y) {
		final var controls = surface.getControlLayer();
		if (controls != null && controls.controlMouseMove(x, y)) return;
		// DEBUG.LOG("Mouse drag detected on " + view.view.getPartName() + " at (" + x + "," + y + ")");
		surface.draggedTo(x, y);
		setMousePosition(x, y);
		surface.dispatchMouseEvent(SWT.DragDetect, x, y);
	}

	/**
	 * Focus gained.
	 */
	public void focusGained() {
		// Reset menu state when the display regains focus so that inMenu cannot get stuck at true
		// (e.g. after a context menu was dismissed without clicking on the canvas)
		inMenu = false;
	}

	/**
	 * Focus lost.
	 */
	public void focusLost() {
		final var controls = surface.getControlLayer();
		if (controls != null) controls.cancelControlInteraction();
		pressedCharacters.clear();
		pressedSpecialCharacters.clear();
		// Reset mouseIsDown when focus is lost to prevent it getting stuck if the button is released while canvas lacks focus
		mouseIsDown = false;
	}

	/**
	 * Sets the mouse position.
	 *
	 * @param x
	 *            the x
	 * @param y
	 *            the y
	 */
	private void setMousePosition(final int x, final int y) {
		surface.setMousePosition(x, y);
		GAMA.getGui().setMouseLocationInDisplay(surface.getWindowCoordinates());
		GAMA.getGui().setMouseLocationInModel(surface.getModelCoordinates());
	}

}
