/*******************************************************************************************************
 *
 * DisplaySurfaceMenu.java, in gama.ui.experiment, is part of the source code of the GAMA modeling and simulation
 * platform (v.2025-03).
 *
 * (c) 2007-2026 UMI 209 UMMISCO IRD/SU & Partners (IRIT, MIAT, ESPACE-DEV, CTU)
 *
 * Visit https://github.com/gama-platform/gama for license information and contacts.
 *
 ********************************************************************************************************/
package gama.ui.experiment.views.displays;

import java.awt.Point;
import java.util.ArrayList;
import java.util.Collection;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.function.Function;

import org.eclipse.swt.SWT;
import org.eclipse.swt.events.MenuAdapter;
import org.eclipse.swt.events.MenuEvent;
import org.eclipse.swt.events.SelectionAdapter;
import org.eclipse.swt.events.SelectionEvent;
import org.eclipse.swt.events.SelectionListener;
import org.eclipse.swt.graphics.Image;
import org.eclipse.swt.widgets.Control;
import org.eclipse.swt.widgets.Menu;
import org.eclipse.swt.widgets.MenuItem;
import org.eclipse.swt.widgets.Shell;
import org.eclipse.swt.widgets.ToolItem;

import com.google.common.collect.Iterables;

import gama.api.GAMA;
import gama.api.gaml.types.Types;
import gama.api.kernel.agent.IAgent;
import gama.api.runtime.SystemInfo;
import gama.api.types.geometry.GamaPointFactory;
import gama.api.types.geometry.IPoint;
import gama.api.types.list.IList;
import gama.api.ui.displays.IDisplaySurface;
import gama.api.ui.layers.ILayer;
import gama.api.ui.layers.ILayerData;
import gama.api.ui.layers.LayerCoordinates;
import gama.api.ui.layers.ILayerStatement;
import gama.core.outputs.layers.AgentLayer;
import gama.core.outputs.layers.EventLayer;
import gama.core.outputs.layers.GraphicLayer;
import gama.core.outputs.layers.GridLayer;
import gama.core.outputs.layers.GridLayerStatement;
import gama.core.outputs.layers.HexagonalGridLayer;
import gama.core.outputs.layers.ImageLayer;
import gama.core.outputs.layers.LayerData;
import gama.core.outputs.layers.MeshLayer;
import gama.core.outputs.layers.OverlayLayer;
import gama.core.outputs.layers.SpeciesLayer;
import gama.core.outputs.layers.SpeciesLayerStatement;
import gama.dev.DEBUG;
import gama.ui.experiment.menus.AgentsMenu;
import gama.ui.shared.menus.GamaMenu;
import gama.ui.shared.menus.MenuAction;
import gama.ui.shared.resources.GamaIcon;
import gama.ui.shared.resources.IGamaIcons;
import gama.ui.shared.utils.WorkbenchHelper;

/**
 * The Class DisplaySurfaceMenu.
 */
public class DisplaySurfaceMenu {

	static {
		DEBUG.ON();
	}

	/** The layer images. */
	public static final Map<Class<? extends ILayer>, Image> layer_images = new LinkedHashMap<>();

	private static void putLayerIcon(final Class<? extends ILayer> cls, final String iconName) {
		final GamaIcon icon = GamaIcon.named(iconName);
		if (icon != null) { layer_images.put(cls, icon.image()); }
	}

	private static void ensureLayerImages() {
		if (!layer_images.isEmpty()) return;
		putLayerIcon(GridLayer.class, IGamaIcons.LAYER_GRID);
		putLayerIcon(HexagonalGridLayer.class, IGamaIcons.LAYER_GRID);
		putLayerIcon(MeshLayer.class, IGamaIcons.LAYER_GRID);
		putLayerIcon(AgentLayer.class, IGamaIcons.LAYER_AGENTS);
		putLayerIcon(ImageLayer.class, IGamaIcons.LAYER_IMAGE);
		putLayerIcon(OverlayLayer.class, IGamaIcons.LAYER_IMAGE);
		putLayerIcon(SpeciesLayer.class, IGamaIcons.LAYER_SPECIES);
		putLayerIcon(ILayer.Chart.class, IGamaIcons.LAYER_CHART);
		putLayerIcon(GraphicLayer.class, IGamaIcons.LAYER_GRAPHICS);
		putLayerIcon(EventLayer.class, IGamaIcons.LAYER_EVENT);
	}

	private static Image imageForLayer(final ILayer layer) {
		ensureLayerImages();
		Image img = layer_images.get(layer.getClass());
		if (img == null && layer instanceof ILayer.Chart) { img = layer_images.get(ILayer.Chart.class); }
		return img;
	}

	/**
	 * Controllable layers resolved for a right-click display menu: visible layers directly under the cursor (ordered
	 * topmost-first, i.e. reverse draw order) plus any hidden controllable layers so they can always be re-shown even
	 * when display toolbars are hidden.
	 */
	public record LayersAtCursor(List<ILayer> underCursor, List<ILayer> hiddenLayers) {

		public boolean isEmpty() {
			return underCursor.isEmpty() && hiddenLayers.isEmpty();
		}
	}

	/**
	 * Resolves the controllable layers intersecting the mouse position {@code (screenX, screenY)} in logical viewport
	 * pixels and {@code worldPos} in model coordinates, plus any currently hidden controllable layers.
	 */
	public static LayersAtCursor resolveLayersAt(final List<ILayer> allLayers, final int screenX, final int screenY,
			final IPoint worldPos, final ILayer pickedLayer, final double envWidth, final double envHeight) {
		if (allLayers == null || allLayers.isEmpty()) return new LayersAtCursor(List.of(), List.of());
		final List<ILayer> under = new ArrayList<>();
		final List<ILayer> hidden = new ArrayList<>();
		// Traverse in reverse draw order so the topmost visual layer under the mouse appears first.
		for (int i = allLayers.size() - 1; i >= 0; i--) {
			final ILayer layer = allLayers.get(i);
			if (layer == null || !Boolean.TRUE.equals(layer.isControllable())) { continue; }
			final ILayerData data = layer.getData();
			if (data == null) { continue; }
			if (!Boolean.TRUE.equals(data.isVisible())) {
				hidden.add(layer);
			} else if (isLayerUnderCursor(layer, data, screenX, screenY, worldPos, pickedLayer, envWidth, envHeight)) {
				under.add(layer);
			}
		}
		return new LayersAtCursor(List.copyOf(under), List.copyOf(hidden));
	}

	private static boolean isLayerUnderCursor(final ILayer layer, final ILayerData data, final int screenX,
			final int screenY, final IPoint worldPos, final ILayer pickedLayer, final double envWidth,
			final double envHeight) {
		if (layer == pickedLayer) return true;
		if (data.getCoordinates() == LayerCoordinates.SCREEN) {
			final Point p = data.getPositionInPixels();
			final Point s = data.getSizeInPixels();
			if (p == null || s == null) return false;
			final boolean defaultSize = data instanceof LayerData ld && ld.isDefaultSize();
			// Default-size screen layers and zero-size borderless overlays span the viewport unclipped.
			if (defaultSize || layer instanceof OverlayLayer && s.x == 0 && s.y == 0) {
				return screenX >= 0 && screenY >= 0;
			}
			return s.x > 0 && s.y > 0 && screenX >= p.x && screenX <= p.x + s.x && screenY >= p.y
					&& screenY <= p.y + s.y;
		}
		if (worldPos == null || !Double.isFinite(worldPos.getX()) || !Double.isFinite(worldPos.getY())) return false;
		final IPoint pos = data.getPosition();
		final double minX = pos != null ? pos.getX() : 0d;
		final double minY = pos != null ? pos.getY() : 0d;
		final boolean defaultSize = !(data instanceof LayerData ld) || ld.isDefaultSize();
		final IPoint sz = data.getSize();
		final double w = defaultSize ? envWidth : sz != null ? sz.getX() : envWidth;
		final double h = defaultSize ? envHeight : sz != null ? sz.getY() : envHeight;
		return w >= 0d && h >= 0d && worldPos.getX() >= minX && worldPos.getX() <= minX + w && worldPos.getY() >= minY
				&& worldPos.getY() <= minY + h;
	}

	/** The menu. */
	Menu menu;

	/** Optional callback invoked when the popup menu closes so listeners can clear menu-open state. */
	private volatile Runnable onMenuHidden;

	/** The surface. */
	private final IDisplaySurface surface;

	/** The swt control. */
	private final Control swtControl;

	/** The presentation menu. */
	private final Function<Menu, Menu> presentationMenu;

	/**
	 * The Class FocusOnSelection.
	 */
	private static class FocusOnSelection extends SelectionAdapter {

		/** The surface. */
		IDisplaySurface surface;

		/**
		 * Instantiates a new focus on selection.
		 *
		 * @param surface
		 *            the surface
		 */
		FocusOnSelection(final IDisplaySurface surface) {
			this.surface = surface;
		}

		@Override
		public void widgetSelected(final SelectionEvent e) {
			final MenuItem mi = (MenuItem) e.widget;
			final IAgent a = (IAgent) mi.getData("agent");
			if (a != null && !a.dead()) { surface.runAndUpdate(() -> { if (!a.dead()) { surface.focusOn(a); } }); }
		}
	}

	/**
	 * Instantiates a new display surface menu.
	 *
	 * @param s
	 *            the s
	 * @param c
	 *            the c
	 * @param viewMenu
	 *            the view menu
	 */
	public DisplaySurfaceMenu(final IDisplaySurface s, final Control c, final Function<Menu, Menu> viewMenu) {
		surface = s;
		swtControl = c;
		if (s != null) { s.setMenuManager(this); }
		this.presentationMenu = viewMenu;
	}

	/**
	 * Prepare new menu.
	 *
	 * @param c
	 *            the c
	 * @param x
	 *            the x
	 * @param y
	 *            the y
	 * @param withPresentation
	 *            the with presentation
	 */
	public void prepareNewMenu(final Control c, final int x, final int y, final boolean withPresentation) {
		// DEBUG.OUT("Disposing the old menu");
		disposeMenu();
		menu = new Menu(c);
		if (withPresentation) {
			presentationMenu.apply(menu);
			GamaMenu.separate(menu);
		}
	}

	/**
	 * Builds the menu.
	 *
	 * @param mousex
	 *            the mousex
	 * @param mousey
	 *            the mousey
	 * @param x
	 *            the x
	 * @param y
	 *            the y
	 * @param displays
	 *            the displays
	 */
	public void buildMenu(final int mousex, final int mousey, final int x, final int y, final List<ILayer> displays) {
		buildMenu(mousex, mousey, x, y, x, y, displays);
	}

	public void buildMenu(final int mousex, final int mousey, final int screenX, final int screenY, final int worldX,
			final int worldY, final List<ILayer> displays) {
		final Set<IAgent> all = new LinkedHashSet<>();
		if (displays != null) {
			for (final ILayer display : displays) {
				if (display.getData().isSelectable()) {
					final boolean screenLayer = display.getData().getCoordinates() == LayerCoordinates.SCREEN;
					final Set<IAgent> agents = display.collectAgentsAt(screenLayer ? screenX : worldX,
							screenLayer ? screenY : worldY, surface);
					if (!agents.isEmpty()) { all.addAll(agents); }
				}
			}
		}
		IPoint worldPos = null;
		if (surface != null) {
			final double dw = surface.getDisplayWidth();
			final double dh = surface.getDisplayHeight();
			worldPos = dw > 0d && dh > 0d
					? GamaPointFactory.create(worldX * surface.getEnvWidth() / dw,
							worldY * surface.getEnvHeight() / dh)
					: surface.getModelCoordinates();
		}
		buildContextMenu(mousex, mousey, screenX, screenY, worldPos, null, all, null);
	}

	/** Registers a listener invoked whenever the context menu is dismissed. */
	public void setOnMenuHidden(final Runnable callback) {
		this.onMenuHidden = callback;
	}

	/** Returns {@code true} while the popup menu exists and is currently visible on screen. */
	public boolean isMenuOpen() {
		return menu != null && !menu.isDisposed() && menu.isVisible();
	}

	/**
	 * Builds the toolbar menu.
	 *
	 * @param trigger
	 *            the trigger
	 * @param t
	 *            the t
	 */
	public void buildToolbarMenu(final SelectionEvent trigger, final ToolItem t) {
		prepareNewMenu(t.getParent(), t.getBounds().x + t.getBounds().width, t.getBounds().y + t.getBounds().height,
				false);
		fill(menu, -1, false, true, null);
		menu.setVisible(true);
	}

	/**
	 * Builds the menu.
	 *
	 * @param mousex
	 *            the mousex
	 * @param mousey
	 *            the mousey
	 * @param agent
	 *            the agent
	 * @param cleanup
	 *            the cleanup
	 * @param actions
	 *            the actions
	 */
	public void buildMenu(final int mousex, final int mousey, final IAgent agent, final Runnable cleanup,
			final MenuAction... actions) {
		buildMenu(mousex, mousey, surface != null ? surface.getModelCoordinates() : null, null, agent, cleanup,
				actions);
	}

	/**
	 * Builds the display context menu with explicit model coordinates and an optional GPU/CPU-picked layer so the
	 * unified {@code Layers} submenu lists all controllable layers under the mouse cursor.
	 */
	public void buildMenu(final int mousex, final int mousey, final IPoint worldPos, final ILayer pickedLayer,
			final IAgent agent, final Runnable cleanup, final MenuAction... actions) {
		buildContextMenu(mousex, mousey, mousex, mousey, worldPos, pickedLayer,
				agent == null ? Collections.emptyList() : Collections.singleton(agent), cleanup, actions);
	}

	private void buildContextMenu(final int mousex, final int mousey, final int screenX, final int screenY,
			final IPoint worldPos, final ILayer pickedLayer, final Collection<IAgent> agents, final Runnable cleanup,
			final MenuAction... actions) {
		final Runnable notifyClose = () -> {
			final Runnable hiddenHook = onMenuHidden;
			if (hiddenHook != null) { hiddenHook.run(); }
			if (cleanup != null) { cleanup.run(); }
		};
		WorkbenchHelper.asyncRun(() -> {
			prepareNewMenu(swtControl, mousex, mousey, true);
			menu.addMenuListener(new MenuAdapter() {

				@Override
				public void menuHidden(final MenuEvent e) {
					if (!menu.isDisposed()) { menu.removeMenuListener(this); }
					notifyClose.run();
				}
			});
			fillContextMenu(menu, screenX, screenY, worldPos, pickedLayer, agents, actions);
			menu.setVisible(true);
			fixForLinux(menu, 10, notifyClose);
		});
		fixForWindows(notifyClose);
	}

	/**
	 * Fix for Windows menu disappearing with Radeon graphic cards. AD 06/0/25. See Issue #10
	 * (https://github.com/gama-platform/gama/issues/10). If the menu is not visible after some time, we cleanup the
	 * selection. May result in some flickering or missed clicks, but better than an invisible menu !
	 *
	 * @param cleanup
	 *            the actions to do after a "normal" selection
	 */
	private void fixForWindows(final Runnable cleanup) {
		if (!SystemInfo.isWindows()) return;
		WorkbenchHelper.runInUI("Testing if the menu is visible", 500, e -> {
			// DEBUG.OUT("Testing if the menu is visible");
			if (!menu.isVisible()) {
				// DEBUG.OUT("Cleaning up because the menu is not visible");
				cleanup.run();
			}
		});
	}

	/**
	 * Fix for Linux menu not appearing. AD 3/10/13: Fix for Issue #669 in Linux GTK. See:
	 * http://www.eclipse.org/forums/index.php/t/208284/. If the menu shell is not visible, we force the creation of an
	 * empty shell, close it, and try to reactivate the opening of the menu repeatedly (10 times seems sufficient)
	 *
	 * @param menu
	 *            the menu
	 * @param retriesRemaining
	 *            the retries remaining
	 * @param cleanup
	 *            the actions to do if the menu remains invisible
	 */
	private void fixForLinux(final Menu menu, final int retriesRemaining, final Runnable cleanup) {
		if (!SystemInfo.isLinux()) return;
		WorkbenchHelper.asyncRun(() -> {
			if (!menu.isVisible() && retriesRemaining > 0) {
				menu.setVisible(false);
				final Shell shell = new Shell(WorkbenchHelper.getDisplay(), SWT.APPLICATION_MODAL | SWT.DIALOG_TRIM);
				shell.setSize(10, 10); // big enough to avoid errors from the gtk layer
				shell.setLocation(menu.getShell().getLocation());
				shell.setText("Not visible");
				shell.setVisible(false);
				shell.open();
				shell.dispose();
				menu.getShell().forceActive();
				menu.setVisible(true);
				fixForLinux(menu, retriesRemaining - 1, cleanup);
			} else if (!menu.isVisible() && cleanup != null) {
				cleanup.run();
			}
		});
	}

	private void fillContextMenu(final Menu menu, final int screenX, final int screenY, final IPoint worldPos,
			final ILayer pickedLayer, final Collection<IAgent> filteredList, final MenuAction... actions) {
		if (surface != null && surface.getScope() != null && surface.getScope().getSimulation() != null) {
			AgentsMenu.cascadingAgentMenuItem(menu, surface.getScope().getSimulation(), "World", actions);
		}
		if (surface != null && surface.getManager() != null) {
			final LayersAtCursor resolved = resolveLayersAt(surface.getManager().getItems(), screenX, screenY, worldPos,
					pickedLayer, surface.getEnvWidth(), surface.getEnvHeight());
			if (!resolved.isEmpty()) {
				final Menu layersMenu = GamaMenu.sub(menu, "Layers", "", IGamaIcons.LAYERS_MENU);
				for (final ILayer layer : resolved.underCursor()) {
					populateLayerSubmenu(layersMenu, layer, null);
				}
				if (!resolved.hiddenLayers().isEmpty()) {
					GamaMenu.separate(layersMenu, "Hidden");
					for (final ILayer hidden : resolved.hiddenLayers()) {
						populateLayerSubmenu(layersMenu, hidden, null);
					}
				}
			}
		}
		if (filteredList == null || filteredList.isEmpty() || surface != null && surface.getScope() != null
				&& filteredList.size() == 1 && filteredList.contains(surface.getScope().getSimulation()))
			return;
		GamaMenu.separate(menu);
		fillAgentsSection(menu, filteredList, actions);
	}

	private void fillAgentsSection(final Menu menu, final Collection<IAgent> filteredList,
			final MenuAction... actions) {
		final FocusOnSelection adapter = new FocusOnSelection(surface);
		final GamaIcon focusIcon = GamaIcon.named(IGamaIcons.MENU_FOCUS);
		final MenuAction focus =
				new MenuAction(adapter, focusIcon != null ? focusIcon.image() : null, "Focus on this display");
		final MenuAction[] actions2 = new MenuAction[actions.length + 1];
		for (int i = 0; i < actions.length; i++) { actions2[i + 1] = actions[i]; }
		actions2[0] = focus;
		AgentsMenu.fillPopulationSubMenu(menu, filteredList, actions2);
	}

	private void populateLayerSubmenu(final Menu parentMenu, final ILayer layer,
			final Collection<IAgent> filteredList) {
		if (layer == null || !Boolean.TRUE.equals(layer.isControllable())) return;
		final ILayerData data = layer.getData();
		final boolean select = Boolean.TRUE.equals(data.isSelectable());
		final boolean visible = Boolean.TRUE.equals(data.isVisible());
		final ILayerStatement definition = layer.getDefinition();

		IList<? extends IAgent> pop = layer.getAgentsForMenu(surface.getScope());
		pop = pop.listValue(null, Types.AGENT, false);
		if (filteredList != null) { pop.retainAll(filteredList); }

		final MenuItem layerMenu = new MenuItem(parentMenu, SWT.CASCADE);
		layerMenu.setText(layer.getType() + ": " + layer.getName());
		layerMenu.setImage(imageForLayer(layer));
		final Menu submenu = new Menu(layerMenu);
		layerMenu.setMenu(submenu);
		GamaMenu.separate(submenu, "Actions");
		GamaMenu.action(submenu, visible ? "Hide" : "Show", t -> {
			data.setVisible(!visible);
			surface.layersChanged();
			surface.updateDisplay(true);
		}, IGamaIcons.MENU_INSPECT);
		if (!pop.isEmpty()) {
			GamaMenu.action(submenu, select ? "Forbid selection" : "Allow selection", t -> {
				data.setSelectable(!select);
				surface.layersChanged();
				surface.updateDisplay(true);
			}, IGamaIcons.LAYER_SELECTION);
		}
		final Menu transparency = GamaMenu.sub(submenu, "Transparency", "", IGamaIcons.LAYER_TRANSPARENCY);
		final Double td = data.getTransparency(surface.getScope() != null ? surface.getScope() : GAMA.getRuntimeScope());
		final int ti = (int) (td == null ? 0 : Math.round(td * 10) * 10);
		for (int i = 0; i <= 100; i += 10) {
			final double value = i;
			GamaMenu.check(transparency, " " + i + "%", ti == i, t -> {
				data.setTransparency(value / 100d);
				layer.forceRedrawingOnce();
				surface.layersChanged();
				surface.updateDisplay(true);
			}, null);
		}
		if (data instanceof LayerData ld && ld.getCoordinates() == LayerCoordinates.SCREEN && !ld.isDefaultSize()
				&& (ld.getSizeInPixels().x > 0 || ld.getSizeInPixels().y > 0)) {
			final boolean locked = Boolean.TRUE.equals(ld.isFixed());
			GamaMenu.check(submenu, "Lock position and size", locked, t -> {
				ld.setFixed(!locked);
				surface.updateDisplay(false);
			}, null);
			if (ld.hasUserScreenBounds()) {
				GamaMenu.action(submenu, "Reset position and size", t -> {
					ld.resetUserScreenBounds();
					layer.forceRedrawingOnce();
					surface.layersChanged();
					surface.updateDisplay(true);
				}, null);
			}
		}
		if (definition instanceof SpeciesLayerStatement spec) {
			final Menu aspectMenu = GamaMenu.sub(submenu, "Aspect", "", IGamaIcons.MENU_AGENT);
			final String current = spec.getAspectName();
			for (final String aspect : spec.getAspects()) {
				GamaMenu.check(aspectMenu, aspect, aspect.equals(current), t -> {
					spec.setAspect(aspect);
					layer.forceRedrawingOnce();
					surface.layersChanged();
					surface.updateDisplay(true);
				}, null);
			}
		} else if (definition instanceof ILayerStatement.Chart chart) {
			if (chart.keepsHistory()) {
				GamaMenu.action(submenu, "Save history...", t -> chart.saveHistory(), IGamaIcons.MENU_BROWSE);
			}
		} else if (definition instanceof GridLayerStatement) {
			final boolean lines = data.drawLines();
			GamaMenu.action(submenu, lines ? "Hide lines" : "Draw lines", t -> {
				data.setDrawLines(!lines);
				layer.forceRedrawingOnce();
				surface.layersChanged();
				surface.updateDisplay(true);
			}, IGamaIcons.MENU_BROWSE);
		}
		if (select && !pop.isEmpty()) {
			final FocusOnSelection adapter = new FocusOnSelection(surface);
			final GamaIcon focusIcon = GamaIcon.named(IGamaIcons.MENU_FOCUS);
			final MenuAction focus =
					new MenuAction(adapter, focusIcon != null ? focusIcon.image() : null, "Focus on this display");
			final MenuAction[] actions2 = { focus };
			final Menu agentsMenu = GamaMenu.sub(submenu, "Agents", "", IGamaIcons.MENU_POPULATION);
			AgentsMenu.fillPopulationSubMenu(agentsMenu, pop, actions2);
		}
	}

	/**
	 * Fill.
	 *
	 * @param menu
	 *            the menu
	 * @param index
	 *            the index
	 * @param withWorld
	 *            the with world
	 * @param byLayer
	 *            the by layer
	 * @param filteredList
	 *            the filtered list
	 * @param actions
	 *            the actions
	 */
	private void fill(final Menu menu, final int index, final boolean withWorld, final boolean byLayer,
			final Collection<IAgent> filteredList, final MenuAction... actions) {
		if (withWorld) {
			AgentsMenu.cascadingAgentMenuItem(menu, surface.getScope().getSimulation(), "World", actions);
			if (filteredList == null || filteredList.isEmpty()) return;
			GamaMenu.separate(menu);
			if (byLayer) { GamaMenu.separate(menu, "Layers"); }
		}
		if (!byLayer) {
			if (filteredList == null || filteredList.isEmpty()
					|| filteredList.size() == 1 && filteredList.contains(surface.getScope().getSimulation()))
				return;
			fillAgentsSection(menu, filteredList, actions);
		} else {
			for (final ILayer layer : surface.getManager().getItems()) {
				populateLayerSubmenu(menu, layer, filteredList);
			}
			final Iterable<EventLayer> eventLayers = Iterables.filter(surface.getManager().getItems(), EventLayer.class);
			if (Iterables.size(eventLayers) > 0) {
				final Menu mm = GamaMenu.sub(menu, "Event Layers", "", IGamaIcons.LAYER_EVENT);
				for (final ILayer layer : eventLayers) {
					final MenuItem layerMenu = new MenuItem(mm, SWT.CASCADE);
					layerMenu.setText(layer.getType() + ": " + layer.getName());
				}
			}
		}
	}

	/**
	 * Builds the ROI menu.
	 *
	 * @param x
	 *            the x
	 * @param y
	 *            the y
	 * @param agents
	 *            the agents
	 * @param actions
	 *            the actions
	 * @param images
	 *            the images
	 * @return the menu
	 */
	@SuppressWarnings ("unused")
	public Menu buildROIMenu(final int x, final int y, final Collection<IAgent> agents,
			final Map<String, Runnable> actions, final Map<String, Image> images) {

		prepareNewMenu(swtControl, x, y, true);
		fill(menu, -1, false, true, agents);
		int i = 0;
		for (final String s : actions.keySet()) {
			final MenuItem mu = new MenuItem(menu, SWT.PUSH, i++);
			mu.setText(s);
			mu.setImage(images.get(s));
			mu.addSelectionListener(new SelectionListener() {

				@Override
				public void widgetSelected(final SelectionEvent e) {
					actions.get(s).run();
				}

				@Override
				public void widgetDefaultSelected(final SelectionEvent e) {
					widgetSelected(e);
				}
			});
		}

		new MenuItem(menu, SWT.SEPARATOR, i);
		return menu;
	}

	/**
	 * Dispose menu.
	 */
	public void disposeMenu() {
		if (menu != null && !menu.isDisposed()) { menu.dispose(); }
		menu = null;
	}

}
