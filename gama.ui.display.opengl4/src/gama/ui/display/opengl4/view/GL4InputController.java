/*******************************************************************************************************
 *
 * GL4InputController.java, in gama.ui.display.opengl4, is part of the source code of the GAMA modeling and
 * simulation platform (v.2025-03).
 *
 * (c) 2007-2026 UMI 209 UMMISCO IRD/SU & Partners (IRIT, MIAT, ESPACE-DEV, CTU)
 *
 * Visit https://github.com/gama-platform/gama for license information and contacts.
 *
 ********************************************************************************************************/
package gama.ui.display.opengl4.view;

import java.util.function.BooleanSupplier;

import com.jogamp.newt.Window;
import com.jogamp.newt.event.KeyEvent;
import com.jogamp.newt.event.KeyListener;
import com.jogamp.newt.event.MouseEvent;
import com.jogamp.newt.event.MouseListener;
import com.jogamp.newt.event.WindowEvent;
import com.jogamp.newt.event.WindowListener;
import com.jogamp.newt.event.WindowUpdateEvent;

import gama.api.additions.delegates.IEventLayerDelegate;
import gama.api.runtime.SystemInfo;
import gama.api.ui.IStatusDisplayer;
import gama.api.ui.displays.IDisplaySurface;
import gama.api.ui.layers.IEventLayerListener;
import gama.api.ui.layers.KeyCombination;
import gama.api.ui.layers.UserInputEvent;
import gama.api.utils.interfaces.IDisposable;
import gama.ui.experiment.views.displays.LayeredDisplayDecorator;
import gama.ui.experiment.views.displays.LayeredDisplayMultiListener;
import gama.ui.shared.utils.WorkbenchHelper;

/**
 * Standalone NEWT input adapter forwarding mouse, keyboard, and window focus events to
 * {@link LayeredDisplayMultiListener} using logical window coordinates.
 */
public final class GL4InputController implements MouseListener, KeyListener, WindowListener, IDisposable {

	private final LayeredDisplayMultiListener delegate;
	private final LayeredDisplayDecorator decorator;
	private final Window control;
	private final BooleanSupplier ok;
	private final Runnable onFocusLost;

	/**
	 * Creates and attaches a standalone NEWT input controller to {@code window}.
	 */
	public GL4InputController(final LayeredDisplayDecorator decorator, final IDisplaySurface surface,
			final Window window) {
		this(decorator, surface, window, null);
	}

	/**
	 * Creates and attaches a standalone NEWT input controller to {@code window} with an optional focus-loss hook.
	 */
	public GL4InputController(final LayeredDisplayDecorator decorator, final IDisplaySurface surface,
			final Window window, final Runnable onFocusLost) {
		this.decorator = decorator;
		this.delegate = new LayeredDisplayMultiListener(surface, decorator);
		this.control = window;
		this.onFocusLost = onFocusLost;
		this.ok = () -> decorator != null && decorator.view != null && !decorator.view.disposed && control != null
				&& surface != null && !surface.isDisposed();

		control.addKeyListener(this);
		control.addMouseListener(this);
		control.addWindowListener(this);
	}

	@Override
	public void dispose() {
		if (control != null) {
			control.removeKeyListener(this);
			control.removeMouseListener(this);
			control.removeWindowListener(this);
		}
	}

	/** Converts a NEWT key event into GAMA's normalized key name. */
	public static String keyName(final KeyEvent e) {
		final int code = e.getKeyCode();
		if (code >= KeyEvent.VK_F1 && code <= KeyEvent.VK_F24) return "f" + (code - KeyEvent.VK_F1 + 1);
		final String named = switch (code) {
			case KeyEvent.VK_UP -> "arrow_up";
			case KeyEvent.VK_DOWN -> "arrow_down";
			case KeyEvent.VK_LEFT -> "arrow_left";
			case KeyEvent.VK_RIGHT -> "arrow_right";
			case KeyEvent.VK_PAGE_UP -> "page_up";
			case KeyEvent.VK_PAGE_DOWN -> "page_down";
			case KeyEvent.VK_ESCAPE -> "escape";
			case KeyEvent.VK_TAB -> "tab";
			case KeyEvent.VK_ENTER -> "enter";
			case KeyEvent.VK_SHIFT -> "shift";
			case KeyEvent.VK_CONTROL -> "ctrl";
			case KeyEvent.VK_ALT, KeyEvent.VK_ALT_GRAPH -> "alt";
			case KeyEvent.VK_META, KeyEvent.VK_WINDOWS -> "cmd";
			case KeyEvent.VK_BACK_SPACE -> "backspace";
			case KeyEvent.VK_DELETE -> "delete";
			case KeyEvent.VK_INSERT -> "insert";
			case KeyEvent.VK_HOME -> "home";
			case KeyEvent.VK_END -> "end";
			case KeyEvent.VK_CAPS_LOCK -> "caps_lock";
			case KeyEvent.VK_NUM_LOCK -> "num_lock";
			case KeyEvent.VK_SCROLL_LOCK -> "scroll_lock";
			case KeyEvent.VK_PAUSE -> "pause";
			case KeyEvent.VK_PRINTSCREEN -> "print_screen";
			case KeyEvent.VK_CONTEXT_MENU -> "menu";
			default -> null;
		};
		if (named != null) return named;
		final int symbol = code >= KeyEvent.VK_NUMPAD0 && code <= KeyEvent.VK_NUMPAD9
				? '0' + code - KeyEvent.VK_NUMPAD0 : switch (code) {
					case KeyEvent.VK_MULTIPLY -> '*';
					case KeyEvent.VK_ADD -> '+';
					case KeyEvent.VK_SUBTRACT -> '-';
					case KeyEvent.VK_DECIMAL -> '.';
					case KeyEvent.VK_DIVIDE -> '/';
					default -> e.getKeySymbol();
				};
		return UserInputEvent.keyName(e.getKeyChar(), symbol, code);
	}

	/** Extracts the active mouse button from a NEWT mouse event, falling back to {@code getButtonsDown()}. */
	public static int button(final MouseEvent e) {
		if (e.getButton() > 0) return e.getButton();
		final short[] buttons = e.getButtonsDown();
		return buttons.length == 0 ? 0 : buttons[0];
	}

	private static int specialKeyCode(final int code) {
		return switch (code) {
			case KeyEvent.VK_UP -> IEventLayerListener.ARROW_UP;
			case KeyEvent.VK_DOWN -> IEventLayerListener.ARROW_DOWN;
			case KeyEvent.VK_LEFT -> IEventLayerListener.ARROW_LEFT;
			case KeyEvent.VK_RIGHT -> IEventLayerListener.ARROW_RIGHT;
			case KeyEvent.VK_PAGE_UP -> IEventLayerListener.KEY_PAGE_UP;
			case KeyEvent.VK_PAGE_DOWN -> IEventLayerListener.KEY_PAGE_DOWN;
			case KeyEvent.VK_ESCAPE -> IEventLayerListener.KEY_ESC;
			case KeyEvent.VK_ENTER -> IEventLayerListener.KEY_RETURN;
			case KeyEvent.VK_TAB -> IEventLayerListener.KEY_TAB;
			case KeyEvent.VK_SHIFT -> IEventLayerListener.KEY_SHIFT;
			case KeyEvent.VK_ALT -> IEventLayerListener.KEY_ALT;
			case KeyEvent.VK_CONTROL -> IEventLayerListener.KEY_CTRL;
			case KeyEvent.VK_META -> IEventLayerListener.KEY_CMD;
			default -> 0;
		};
	}

	private static String combinationKey(final KeyEvent e) {
		final String special = KeyCombination.specialKey(specialKeyCode(e.getKeyCode()));
		if (special != null) return special;
		if (!KeyEvent.isPrintableKey(e.getKeySymbol(), true)) return null;
		return String.valueOf(Character.isLetterOrDigit((char) e.getKeySymbol()) || Character.isISOControl(e.getKeyChar())
				? (char) e.getKeySymbol() : e.getKeyChar());
	}

	private void handleCommandShortcut(final KeyEvent e) {
		final int symbol = e.getKeySymbol();
		final char ch = e.getKeyChar();
		if (SystemInfo.isWindows() || SystemInfo.isLinux()) {
			switch (symbol) {
				case 'o', 'O' -> decorator.toggleOverlay();
				case 't', 'T' -> decorator.toggleToolbar();
				default -> {}
			}
		} else {
			switch (ch) {
				case 'o', 'O' -> decorator.toggleOverlay();
				case 't', 'T' -> decorator.toggleToolbar();
				default -> {}
			}
		}
	}

	private boolean hasModifiers(final MouseEvent e) {
		return e.isAltDown() || e.isAltGraphDown() || e.isControlDown() || e.isMetaDown() || e.isShiftDown();
	}

	private int[] windowCoordinates(final MouseEvent e) {
		// NEWT delivers mouse positions in physical pixels; LayeredDisplayMultiListener operates in logical units.
		if (control == null || !control.isNativeValid()) return new int[] { e.getX(), e.getY() };
		return control.convertToWindowUnits(new int[] { e.getX(), e.getY() });
	}

	@Override
	public void keyPressed(final KeyEvent e) {
		if (!ok.getAsBoolean()) return;
		delegate.userKeyPressed(keyName(e));
		delegate.keyCombinationPressed(combinationKey(e), e.isControlDown(), e.isShiftDown(), e.isAltDown(),
				e.isMetaDown());
		final boolean isPrintable = SystemInfo.isWindows() || SystemInfo.isLinux()
				? KeyEvent.isPrintableKey(e.getKeySymbol(), true) : e.isPrintableKey();
		final boolean isCommand = SystemInfo.isMac() ? e.isMetaDown() : e.isControlDown();
		if (isPrintable) {
			if (isCommand) {
				handleCommandShortcut(e);
			} else {
				delegate.keyPressed(e.getKeyChar());
			}
		} else if (e.getModifiers() == 0
				|| e.isAutoRepeat() && !e.isAltDown() && !e.isControlDown() && !e.isShiftDown() && !e.isMetaDown()) {
			delegate.specialKeyPressed(specialKeyCode(e.getKeyCode()));
		}
	}

	@Override
	public void keyReleased(final KeyEvent e) {
		if (e.isAutoRepeat() || !ok.getAsBoolean()) return;
		final boolean isPrintable = SystemInfo.isWindows() || SystemInfo.isLinux()
				? KeyEvent.isPrintableKey(e.getKeySymbol(), true) : e.isPrintableKey();
		final boolean isCommand = SystemInfo.isMac() ? e.isMetaDown() : e.isControlDown();
		if (isPrintable && !isCommand) {
			delegate.keyReleased(e.getKeyChar());
		} else if (e.getModifiers() == 0) {
			delegate.specialKeyReleased(specialKeyCode(e.getKeyCode()));
		}
	}

	@Override
	public void mouseEntered(final MouseEvent e) {
		if (!ok.getAsBoolean()) return;
		final int[] p = windowCoordinates(e);
		delegate.userMouseEvent(IEventLayerDelegate.MOUSE_ENTERED, p[0], p[1], button(e));
		delegate.mouseEnter(p[0], p[1], hasModifiers(e), e.getButton());
	}

	@Override
	public void mouseExited(final MouseEvent e) {
		if (!ok.getAsBoolean()) return;
		final int[] p = windowCoordinates(e);
		delegate.userMouseEvent(IEventLayerDelegate.MOUSE_EXITED, p[0], p[1], button(e));
		delegate.mouseExit(p[0], p[1], hasModifiers(e), e.getButton());
	}

	@Override
	public void mouseMoved(final MouseEvent e) {
		if (!ok.getAsBoolean()) return;
		final int btn = button(e);
		final int[] p = windowCoordinates(e);
		delegate.userMouseEvent(btn == 0 ? IEventLayerDelegate.MOUSE_MOVED : IEventLayerDelegate.MOUSE_DRAGGED, p[0],
				p[1], btn);
		delegate.mouseMove(p[0], p[1], hasModifiers(e));
	}

	@Override
	public void mousePressed(final MouseEvent e) {
		if (!ok.getAsBoolean()) return;
		final IStatusDisplayer status = WorkbenchHelper.getService(IStatusDisplayer.class);
		if (status != null) {
			status.hideStatusPopups();
		}
		final int[] p = windowCoordinates(e);
		delegate.userMouseEvent(IEventLayerDelegate.MOUSE_DOWN, p[0], p[1], e.getButton());
		// Only macOS uses Ctrl+LeftClick for context menus; Windows/Linux reserve Ctrl+LeftClick for 3D orbit.
		if (e.getButton() == 3 || (SystemInfo.isMac() && e.isControlDown())) {
			delegate.userMouseEvent(IEventLayerDelegate.MOUSE_MENU, p[0], p[1], e.getButton());
			delegate.menuDetected(p[0], p[1]);
		} else {
			delegate.mouseDown(p[0], p[1], e.getButton(), hasModifiers(e));
		}
	}

	@Override
	public void mouseReleased(final MouseEvent e) {
		if (!ok.getAsBoolean()) return;
		final int[] p = windowCoordinates(e);
		delegate.userMouseEvent(IEventLayerDelegate.MOUSE_UP, p[0], p[1], e.getButton());
		delegate.mouseUp(p[0], p[1], e.getButton(), hasModifiers(e));
	}

	@Override
	public void mouseDragged(final MouseEvent e) {
		if (!ok.getAsBoolean()) return;
		final int[] p = windowCoordinates(e);
		delegate.userMouseEvent(IEventLayerDelegate.MOUSE_DRAGGED, p[0], p[1], button(e));
		delegate.dragDetected(p[0], p[1]);
	}

	@Override
	public void mouseClicked(final MouseEvent e) {
		if (!ok.getAsBoolean()) return;
		final int[] p = windowCoordinates(e);
		delegate.userMouseEvent(IEventLayerDelegate.MOUSE_CLICKED, p[0], p[1], e.getButton());
		delegate.mouseUp(p[0], p[1], e.getButton(), hasModifiers(e));
	}

	@Override
	public void mouseWheelMoved(final MouseEvent e) {
		if (!ok.getAsBoolean()) return;
		final int[] p = windowCoordinates(e);
		delegate.mouseMove(p[0], p[1], hasModifiers(e));
	}

	@Override
	public void windowResized(final WindowEvent e) {}

	@Override
	public void windowMoved(final WindowEvent e) {}

	@Override
	public void windowDestroyNotify(final WindowEvent e) {}

	@Override
	public void windowDestroyed(final WindowEvent e) {}

	@Override
	public void windowGainedFocus(final WindowEvent e) {
		if (!ok.getAsBoolean()) return;
		delegate.focusGained();
	}

	@Override
	public void windowLostFocus(final WindowEvent e) {
		if (!ok.getAsBoolean()) return;
		if (onFocusLost != null) {
			onFocusLost.run();
		}
		delegate.focusLost();
	}

	@Override
	public void windowRepaint(final WindowUpdateEvent e) {}
}
