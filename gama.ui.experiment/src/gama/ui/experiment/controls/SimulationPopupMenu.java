/*******************************************************************************************************
 *
 * SimulationPopupMenu.java, in gama.ui.experiment, is part of the source code of the GAMA modeling and simulation
 * platform (v.2025-03).
 *
 * (c) 2007-2026 UMI 209 UMMISCO IRD/SU & Partners (IRIT, MIAT, ESPACE-DEV, CTU)
 *
 * Visit https://github.com/gama-platform/gama for license information and contacts.
 *
 ********************************************************************************************************/
package gama.ui.experiment.controls;

import java.util.ArrayList;
import java.util.Collections;
import java.util.IdentityHashMap;
import java.util.List;
import java.util.Set;
import java.util.concurrent.CopyOnWriteArrayList;

import org.eclipse.jface.dialogs.PopupDialog;
import org.eclipse.jface.layout.GridDataFactory;
import org.eclipse.jface.layout.GridLayoutFactory;
import org.eclipse.swt.SWT;
import org.eclipse.swt.events.MouseAdapter;
import org.eclipse.swt.events.MouseEvent;
import org.eclipse.swt.events.MouseTrackAdapter;
import org.eclipse.swt.events.PaintEvent;
import org.eclipse.swt.graphics.Color;
import org.eclipse.swt.graphics.Cursor;
import org.eclipse.swt.graphics.Font;
import org.eclipse.swt.graphics.Point;
import org.eclipse.swt.graphics.RGB;
import org.eclipse.swt.graphics.Rectangle;
import org.eclipse.swt.layout.GridData;
import org.eclipse.swt.widgets.Composite;
import org.eclipse.swt.widgets.Control;
import org.eclipse.swt.widgets.Display;
import org.eclipse.swt.widgets.Label;
import org.eclipse.swt.widgets.Listener;
import org.eclipse.swt.widgets.Shell;
import org.eclipse.swt.widgets.ToolBar;
import org.eclipse.swt.widgets.ToolItem;

import gama.api.GAMA;
import gama.api.kernel.agent.IAgent;
import gama.api.kernel.simulation.IExperimentAgent;
import gama.api.kernel.simulation.ISimulationAgent;
import gama.api.kernel.simulation.ITopLevelAgent;
import gama.api.kernel.species.IExperimentSpecies;
import gama.api.types.color.IColor;
import gama.dev.DEBUG;
import gama.ui.experiment.menus.SimulationsMenu;
import gama.ui.shared.resources.GamaColors;
import gama.ui.shared.resources.GamaFonts;
import gama.ui.shared.resources.GamaIcon;
import gama.ui.shared.utils.WorkbenchHelper;

/**
 * The Class CustomMenu. An alternative to Popup & Regular menus
 *
 * @author Alexis Drogoul (alexis.drogoul@ird.fr)
 * @date 22 août 2023
 */
public class SimulationPopupMenu extends PopupDialog {

	static {
		DEBUG.OFF();
	}

	/** The contents. */
	Composite parent, contents, toolbarComposite;

	/** The separator below the action toolbar. */
	Label toolbarSeparator;

	/** The toolbar. */
	ToolBar toolbar;

	/** The rows representing experiments and simulations. */
	List<RowWidgets> rows = new CopyOnWriteArrayList<>();

	/** The row currently hovered by the mouse pointer, if any. */
	private RowWidgets hoveredRow;

	/** Cached theme fonts derived from {@link #contents}'s default font (managed by {@link GamaFonts}). */
	private Font baseFont, boldFont, metricsFont;

	/** The save. */
	ToolItem add, kill, loadNew, loadAndReplace, duplicate, save, saveHistory;

	/** The provider. */
	private final ExperimentControlContribution status;

	/** The hide. */
	final Listener hide = event -> hide();

	/** Hides the popup when a click occurs outside it. */
	private final Listener dismissOnOutsideClick;

	/** Reapplies theme-derived row colors after Eclipse CSS skins {@link #contents}. */
	private final Listener skinListener;

	/** Whether {@link #contents} has already been skinned with the active theme's colors. */
	private boolean contentsSkinned;

	private Shell observedPopupShell;

	/** Delay (in ms) during which a dismissed popup cannot be reopened by the same click. */
	private static final long REOPEN_DELAY = 300;

	/** The last time the popup was hidden. */
	private volatile long lastHideTime;

	/** Whether rows were added or removed, or a text no longer fits, since the last sizing. */
	private boolean needsResize;

	private static final int SIMULATION_INDENT = 24;

	private static final String ACTIVE_MARK = "\u2713";

	private record ContextEntry(ITopLevelAgent agent, int depth, int parentIndex) {}

	private static final class RowWidgets {
		final Composite row;
		final Label colorDot;
		final Composite textBox;
		final Label titleLabel;
		final Label metricsLabel;
		final Label activeMarker;

		RowWidgets(final Composite row, final Label colorDot, final Composite textBox, final Label titleLabel,
				final Label metricsLabel, final Label activeMarker) {
			this.row = row;
			this.colorDot = colorDot;
			this.textBox = textBox;
			this.titleLabel = titleLabel;
			this.metricsLabel = metricsLabel;
			this.activeMarker = activeMarker;
		}

		boolean isDisposed() { return row == null || row.isDisposed(); }

		Control[] allControls() {
			return new Control[] { row, colorDot, textBox, titleLabel, metricsLabel, activeMarker };
		}
	}

	/**
	 * Sets the text of a label and records whether the popup needs to be enlarged to show it.
	 */
	private void setText(final Label label, final String text) {
		if (text.equals(label.getText())) return;
		label.setText(text);
		if (!needsResize && label.computeSize(SWT.DEFAULT, SWT.DEFAULT, true).x > label.getSize().x) {
			needsResize = true;
		}
	}

	/**
	 * Instantiates a new popup 2.
	 *
	 * @param status
	 *            the provider
	 * @param controls
	 *            the controls
	 */
	/*
	 *
	 */
	public SimulationPopupMenu(final ExperimentControlContribution status) {
		super(WorkbenchHelper.getShell(), SWT.NO_TRIM | SWT.NO_FOCUS, false, false, false, false, false, null, null);
		this.status = status;
		dismissOnOutsideClick = event -> {
			if (!(event.widget instanceof Control control)) return;
			final Shell popupShell = getShell();
			if (popupShell != null && !popupShell.isDisposed() && control.getShell() != popupShell
					&& !this.status.isStatusControl(control)) { hide(); }
		};
		skinListener = event -> {
			if (event.widget == contents && contents != null && !contents.isDisposed()) {
				contentsSkinned = true;
				reapplyRowColors();
			}
		};
		final Shell shell = status.getControllingShell();
		shell.addListener(SWT.Move, hide);
		shell.addListener(SWT.Resize, hide);
		shell.addListener(SWT.Close, hide);
		shell.addListener(SWT.Hide, hide);
		final Display display = shell.getDisplay();
		display.addFilter(SWT.Deactivate, hide);
		display.addFilter(SWT.MouseDown, dismissOnOutsideClick);
		display.addListener(SWT.Skin, skinListener);
		shell.addListener(SWT.Dispose, event -> {
			display.removeFilter(SWT.Deactivate, hide);
			display.removeFilter(SWT.MouseDown, dismissOnOutsideClick);
			display.removeListener(SWT.Skin, skinListener);
			close();
		});
	}

	/**
	 * Gets the agents to display.
	 *
	 * @author Alexis Drogoul (alexis.drogoul@ird.fr)
	 * @return the agents to display
	 * @date 25 août 2023
	 */
	private List<ContextEntry> getAgentsToDisplay() {
		IExperimentSpecies plan = GAMA.getExperiment();
		if (plan == null) return List.of();
		List<ContextEntry> agents = new ArrayList<>();
		addExperiment(plan.getAgent(), 0, -1, agents, Collections.newSetFromMap(new IdentityHashMap<>()));
		return agents;
	}

	private void addExperiment(final IExperimentAgent experiment, final int depth, final int parentIndex,
			final List<ContextEntry> agents, final Set<IExperimentAgent> visited) {
		if (experiment == null || experiment.dead() || experiment.getScope().isClosed() || !visited.add(experiment))
			return;
		final int experimentIndex = agents.size();
		agents.add(new ContextEntry(experiment, depth, parentIndex));
		final var simulations = experiment.getSimulationPopulation();
		if (simulations != null) {
			for (final ISimulationAgent simulation : simulations.toArray(new ISimulationAgent[0])) {
				if (!simulation.dead() && !simulation.getScope().isClosed()) {
					agents.add(new ContextEntry(simulation, depth + 1, experimentIndex));
				}
			}
		}
		for (final var population : experiment.getExternMicroPopulations()) {
			for (final IAgent agent : population.toArray(new IAgent[0])) {
				if (agent instanceof IExperimentAgent controlled) {
					addExperiment(controlled, depth + 1, experimentIndex, agents, visited);
				}
			}
		}
	}

	@Override
	protected Control createContents(final Composite p) {
		if (parent != p || parent.isDisposed()) {
			this.parent = p;
			GridLayoutFactory.swtDefaults().numColumns(1).margins(0, 0).spacing(0, 0).applyTo(parent);
		}
		createToolbar();
		if (contents == null || contents.isDisposed()) {
			contentsSkinned = false;
			this.contents = (Composite) super.createDialogArea(parent);
			GridDataFactory.fillDefaults().grab(true, true).applyTo(contents);
			GridLayoutFactory.swtDefaults().numColumns(1).margins(8, 8).spacing(0, 4).applyTo(contents);
			baseFont = contents.getFont();
			boldFont = GamaFonts.inBold(baseFont);
			metricsFont = GamaFonts.withMagnification(baseFont, -1);
			contents.addPaintListener(this::paintHierarchy);
		}
		fillLabels(getAgentsToDisplay());
		return contents;
	}

	private void paintHierarchy(final PaintEvent event) {
		if (rows.size() < 2) return;
		event.gc.setAntialias(SWT.ON);
		event.gc.setForeground(mutedForeground());
		for (int i = 1; i < rows.size(); i++) {
			final RowWidgets child = rows.get(i);
			if (child.isDisposed() || !(child.row.getData() instanceof ContextEntry entry) || entry.parentIndex() < 0)
				continue;
			final RowWidgets parentWidgets = rows.get(entry.parentIndex());
			if (parentWidgets.isDisposed()) continue;
			final Rectangle parentBounds = parentWidgets.row.getBounds();
			final Rectangle parentIconBounds = parentWidgets.colorDot.getBounds();
			final int x = parentBounds.x + parentIconBounds.x + parentIconBounds.width / 2;
			final Rectangle bounds = child.row.getBounds();
			final Rectangle childIconBounds = child.colorDot.getBounds();
			final int y = bounds.y + childIconBounds.y + childIconBounds.height / 2;
			event.gc.drawLine(x, parentBounds.y + parentBounds.height, x, y);
			event.gc.drawLine(x, y, bounds.x - 2, y);
		}
	}

	/**
	 * Fill labels.
	 *
	 * @author Alexis Drogoul (alexis.drogoul@ird.fr)
	 * @param agents
	 *            the agents
	 * @date 26 août 2023
	 */
	private void fillLabels(final List<ContextEntry> agents) {
		final ITopLevelAgent activeAgent = GAMA.getCurrentTopLevelAgent();
		final int size = agents.size();
		for (int i = 0; i < size; i++) {
			try {
				final ContextEntry entry = agents.get(i);
				final ITopLevelAgent agent = entry.agent();
				final RowWidgets widgets = getOrCreateRow(i);
				final boolean active = agent == activeAgent;
				final boolean includeContext = entry.parentIndex() < 0 || agent instanceof IExperimentAgent;
				widgets.colorDot.setImage(GamaIcon.ofColor(agent.getColor()).image());
				widgets.row.setData(entry);
				final var layout = (GridData) widgets.row.getLayoutData();
				final int indent = entry.depth() * SIMULATION_INDENT;
				if (layout.horizontalIndent != indent) {
					layout.horizontalIndent = indent;
					needsResize = true;
				}
				final Font expectedFont = active ? boldFont : baseFont;
				if (widgets.titleLabel.getFont() != expectedFont) {
					widgets.titleLabel.setFont(expectedFont);
					needsResize = true;
				}
				setText(widgets.titleLabel, status.popupTitleFor(agent, includeContext));
				setText(widgets.metricsLabel, status.popupMetricsFor(agent));
				final String mark = active ? ACTIVE_MARK : "";
				if (!mark.equals(widgets.activeMarker.getText())) { widgets.activeMarker.setText(mark); }
				applyRowColors(widgets, widgets == hoveredRow);
			} catch (Exception e) {
				e.printStackTrace();
			}
		}
		if (size < rows.size()) {
			needsResize = true;
			while (rows.size() > size) {
				final RowWidgets removed = rows.remove(rows.size() - 1);
				if (removed == hoveredRow) { hoveredRow = null; }
				if (!removed.isDisposed()) { removed.row.dispose(); }
			}
		}
		contents.redraw();
	}

	/**
	 * Gets or creates the row at index {@code i}.
	 */
	private RowWidgets getOrCreateRow(final int i) {
		if (i > rows.size() - 1) { rows.add(createRow()); }
		RowWidgets r = rows.get(i);
		if (r == null || r.isDisposed()) {
			rows.remove(i);
			r = createRow();
			rows.add(i, r);
		}
		return r;
	}

	/**
	 * Creates a clickable, two-line row with color indicator, primary title, muted metrics, and active checkmark.
	 */
	private RowWidgets createRow() {
		try {
			final Composite row = new Composite(contents, SWT.NONE);
			GridLayoutFactory.fillDefaults().numColumns(3).margins(6, 5).spacing(8, 0).applyTo(row);
			GridDataFactory.fillDefaults().align(SWT.FILL, SWT.CENTER).grab(true, false).applyTo(row);

			final Label colorDot = new Label(row, SWT.NONE);
			GridDataFactory.fillDefaults().align(SWT.CENTER, SWT.CENTER).grab(false, false).applyTo(colorDot);

			final Composite textBox = new Composite(row, SWT.NONE);
			GridLayoutFactory.fillDefaults().numColumns(1).margins(0, 0).spacing(0, 2).applyTo(textBox);
			GridDataFactory.fillDefaults().align(SWT.FILL, SWT.CENTER).grab(true, false).applyTo(textBox);

			final Label titleLabel = new Label(textBox, SWT.NONE);
			GridDataFactory.fillDefaults().align(SWT.FILL, SWT.CENTER).grab(true, false).applyTo(titleLabel);

			final Label metricsLabel = new Label(textBox, SWT.NONE);
			metricsLabel.setFont(metricsFont);
			GridDataFactory.fillDefaults().align(SWT.FILL, SWT.CENTER).grab(true, false).applyTo(metricsLabel);

			final Label activeMarker = new Label(row, SWT.RIGHT);
			activeMarker.setFont(boldFont);
			GridDataFactory.fillDefaults().align(SWT.END, SWT.CENTER).hint(16, SWT.DEFAULT).grab(false, false)
					.applyTo(activeMarker);

			final RowWidgets widgets = new RowWidgets(row, colorDot, textBox, titleLabel, metricsLabel, activeMarker);
			final Cursor hand = row.getDisplay().getSystemCursor(SWT.CURSOR_HAND);

			final MouseTrackAdapter hoverTracker = new MouseTrackAdapter() {

				@Override
				public void mouseEnter(final MouseEvent e) {
					if (hoveredRow != widgets) {
						final RowWidgets previous = hoveredRow;
						hoveredRow = widgets;
						if (previous != null && !previous.isDisposed()) { applyRowColors(previous, false); }
						applyRowColors(widgets, true);
					}
				}

				@Override
				public void mouseExit(final MouseEvent e) {
					if (widgets.isDisposed()) return;
					// Ignore internal child-to-child transitions inside the same row to prevent hover flicker.
					final Point cursor = contents.toControl(row.getDisplay().getCursorLocation());
					if (!row.getBounds().contains(cursor)) {
						if (hoveredRow == widgets) { hoveredRow = null; }
						applyRowColors(widgets, false);
					}
				}
			};

			final MouseAdapter clickSelector = new MouseAdapter() {

				@Override
				public void mouseDown(final MouseEvent e) {
					if (e.button != 1) return;
					if (row.getData() instanceof ContextEntry entry) {
						hide();
						status.setSelection(entry.agent());
					}
				}
			};

			for (final Control control : widgets.allControls()) {
				control.setCursor(hand);
				control.addMouseTrackListener(hoverTracker);
				control.addMouseListener(clickSelector);
			}

			needsResize = true;
			return widgets;
		} catch (Exception e) {
			e.printStackTrace();
		}
		return null;
	}

	private void applyRowColors(final RowWidgets widgets, final boolean hovered) {
		// Wait until Eclipse CSS has skinned contents; otherwise inline styles would pin pre-theme light colors.
		if (!contentsSkinned || widgets == null || widgets.isDisposed() || contents == null || contents.isDisposed())
			return;
		final ContextEntry entry = widgets.row.getData() instanceof ContextEntry ce ? ce : null;
		final boolean active = entry != null && entry.agent() == GAMA.getCurrentTopLevelAgent();
		if (hovered && entry != null) {
			final IColor c = entry.agent().getColor();
			final Color bg = GamaColors.toSwtColor(c);
			final Color fg = GamaColors.getTextColorForBackground(bg).color();
			GamaColors.setBackground(bg, widgets.row, widgets.colorDot, widgets.textBox);
			GamaColors.setBackAndForeground(bg, fg, widgets.titleLabel, widgets.metricsLabel, widgets.activeMarker);
		} else {
			final Color bg = active ? activeRowBackground() : contents.getBackground();
			GamaColors.setBackground(bg, widgets.row, widgets.colorDot, widgets.textBox);
			GamaColors.setBackAndForeground(bg, contents.getForeground(), widgets.titleLabel, widgets.activeMarker);
			GamaColors.setBackAndForeground(bg, mutedForeground(), widgets.metricsLabel);
		}
	}

	private void reapplyRowColors() {
		for (final RowWidgets widgets : rows) { applyRowColors(widgets, widgets == hoveredRow); }
	}

	private Color mutedForeground() {
		return blend(contents.getForeground(), contents.getBackground(), 0.65f);
	}

	private Color activeRowBackground() {
		return blend(contents.getBackground(), contents.getForeground(), 0.92f);
	}

	private static Color blend(final Color first, final Color second, final float firstWeight) {
		final RGB a = first.getRGB();
		final RGB b = second.getRGB();
		final float secondWeight = 1f - firstWeight;
		final int r = Math.round(a.red * firstWeight + b.red * secondWeight);
		final int g = Math.round(a.green * firstWeight + b.green * secondWeight);
		final int bl = Math.round(a.blue * firstWeight + b.blue * secondWeight);
		return GamaColors.get(r, g, bl).color();
	}

	/**
	 * Creates the toolbar.
	 *
	 * @author Alexis Drogoul (alexis.drogoul@ird.fr)
	 * @date 25 août 2023
	 */
	@SuppressWarnings ("unused")
	private void createToolbar() {
		if (toolbarComposite == null || toolbarComposite.isDisposed()) {
			try {
				toolbarComposite = new Composite(parent, SWT.NONE);
				GridLayoutFactory.fillDefaults().margins(8, 6).spacing(0, 0).applyTo(toolbarComposite);
				GridDataFactory.fillDefaults().grab(true, false).applyTo(toolbarComposite);
				toolbar = new ToolBar(toolbarComposite, SWT.FLAT | SWT.HORIZONTAL);
				GridDataFactory.fillDefaults().align(SWT.BEGINNING, SWT.CENTER).grab(true, false).applyTo(toolbar);
				add = SimulationsMenu.addNewSimulation.toItem(toolbar);
				kill = SimulationsMenu.killCurrentSimulation.toItem(toolbar);
				duplicate = SimulationsMenu.duplicateCurrentSimulation.toItem(toolbar);
				new ToolItem(toolbar, SWT.SEPARATOR);
				save = SimulationsMenu.saveCurrentSimulation.toItem(toolbar);
				saveHistory = SimulationsMenu.saveCurrentSimulationAndHistory.toItem(toolbar);
				loadAndReplace = SimulationsMenu.replaceCurrentSimulation.toItem(toolbar);
				loadNew = SimulationsMenu.loadNewSimulation.toItem(toolbar);

				toolbarSeparator = new Label(parent, SWT.SEPARATOR | SWT.HORIZONTAL);
				GridDataFactory.fillDefaults().grab(true, false).applyTo(toolbarSeparator);
			} catch (Exception e) {
				toolbarComposite = null;
				toolbar = null;
				toolbarSeparator = null;
				return; // will be initialised next time
			}
		}
		final ITopLevelAgent selected = GAMA.getCurrentTopLevelAgent();
		boolean isExperiment = selected instanceof IExperimentAgent;
		boolean isSimulation = selected instanceof ISimulationAgent;
		boolean isBackward = isSimulation && selected.getExperiment().getSpecies().isMemorize();
		add.setEnabled(isExperiment || isSimulation);
		kill.setEnabled(isSimulation);
		duplicate.setEnabled(isSimulation);
		save.setEnabled(isSimulation);
		saveHistory.setEnabled(isBackward);
		loadAndReplace.setEnabled(isSimulation);
		loadNew.setEnabled(isExperiment || isSimulation);
	}

	@Override
	protected boolean hasTitleArea() {
		return false;
	}

	@Override
	protected boolean hasInfoArea() {
		return false;
	}

	@Override
	protected void showDialogMenu() {}

	@Override
	protected void setInfoText(final String text) {}

	@Override
	protected void setTitleText(final String text) {}

	@Override
	protected void saveDialogBounds(final Shell shell) {}

	/**
	 * Gets the default location.
	 *
	 * @author Alexis Drogoul (alexis.drogoul@ird.fr)
	 * @return the default location
	 * @date 26 août 2023
	 */
	@Override
	protected Point getDefaultLocation(final Point initialSize) {
		final Point location = status.getLocation();
		final Shell shell = getShell();
		final Point size = initialSize == null && shell != null && !shell.isDisposed() ? shell.getSize() : initialSize;
		final Rectangle area = status.getControllingShell().getMonitor().getClientArea();
		if (size != null) {
			location.x = Math.max(area.x, Math.min(location.x, area.x + area.width - size.x));
			location.y = Math.max(area.y, Math.min(location.y, area.y + area.height - size.y));
		}
		return location;
	}

	@Override
	protected Point getDefaultSize() {
		final Point size = getShell().computeSize(SWT.DEFAULT, SWT.DEFAULT, true);
		final Rectangle area = status.getControllingShell().getMonitor().getClientArea();
		size.x = Math.min(Math.max(size.x, status.getWidth()), Math.max(status.getWidth(), area.width - 16));
		size.y = Math.min(size.y, Math.max(100, area.height - 16));
		return size;
	}

	/**
	 * Checks if is visible.
	 *
	 * @return true, if is visible
	 */
	public boolean isVisible() { return getShell() != null && getShell().isVisible(); }

	/**
	 * Display.
	 */
	public void display() {
		final Shell shell = getShell();
		if (shell != null && !shell.isDisposed()) {
			createContents(parent);
			observePopupShell(shell);
			needsResize = false;
			final Point size = getDefaultSize();
			shell.setSize(size);
			shell.layout(true, true);
			shell.setLocation(getDefaultLocation(size));
			shell.setVisible(true);
		} else {
			open();
			observePopupShell(getShell());
		}
	}

	private void observePopupShell(final Shell shell) {
		if (shell == null || shell.isDisposed() || shell == observedPopupShell) return;
		observedPopupShell = shell;
		shell.addListener(SWT.Deactivate, hide);
		shell.addListener(SWT.Dispose, event -> observedPopupShell = null);
	}

	/**
	 * Updates the contents without changing the popup's visibility.
	 */
	public void refresh() {
		final Shell shell = getShell();
		if (shell == null || shell.isDisposed() || !shell.isVisible()) return;
		createContents(parent);
		if (!needsResize) return;
		needsResize = false;
		final Point size = getDefaultSize();
		// Grows only: shorter texts do not shrink the popup while it is visible
		size.x = Math.max(size.x, shell.getSize().x);
		if (!size.equals(shell.getSize())) {
			shell.setSize(size);
		}
		shell.layout(true, true);
		final Point location = getDefaultLocation(size);
		if (!location.equals(shell.getLocation())) { shell.setLocation(location); }
	}

	/**
	 * Hide.
	 */
	public void hide() {
		if (hoveredRow != null && !hoveredRow.isDisposed()) {
			final RowWidgets previous = hoveredRow;
			hoveredRow = null;
			applyRowColors(previous, false);
		} else {
			hoveredRow = null;
		}
		final Shell shell = getShell();
		if (shell != null && !shell.isDisposed() && shell.isVisible()) {
			shell.setVisible(false);
			lastHideTime = System.currentTimeMillis();
		}
	}

	/**
	 * Whether the popup has been hidden within the last few milliseconds. Used to prevent a click on the status control
	 * from reopening the popup it has just dismissed (through a deactivation event delivered before the click).
	 */
	public boolean wasJustHidden() {
		return System.currentTimeMillis() - lastHideTime < REOPEN_DELAY;
	}

	/**
	 * Wipe.
	 *
	 * @author Alexis Drogoul (alexis.drogoul@ird.fr)
	 * @date 31 août 2023
	 */
	public void wipe() {
		hoveredRow = null;
		for (final RowWidgets r : rows) { if (!r.isDisposed()) { r.row.setData(null); } }
	}
}
