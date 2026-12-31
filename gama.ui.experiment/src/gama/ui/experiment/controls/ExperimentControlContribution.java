/*******************************************************************************************************
 *
 * ExperimentControlContribution.java, in gama.ui.experiment, is part of the source code of the GAMA modeling and
 * simulation platform (v.2025-03).
 *
 * (c) 2007-2026 UMI 209 UMMISCO IRD/SU & Partners (IRIT, MIAT, ESPACE-DEV, CTU)
 *
 * Visit https://github.com/gama-platform/gama for license information and contacts.
 *
 ********************************************************************************************************/
package gama.ui.experiment.controls;

import static gama.ui.shared.resources.GamaColors.get;

import java.util.Locale;

import org.eclipse.jface.layout.GridDataFactory;
import org.eclipse.jface.layout.GridLayoutFactory;
import org.eclipse.swt.SWT;
import org.eclipse.swt.events.MouseAdapter;
import org.eclipse.swt.events.MouseEvent;
import org.eclipse.swt.graphics.Point;
import org.eclipse.swt.layout.GridData;
import org.eclipse.swt.widgets.Composite;
import org.eclipse.swt.widgets.Control;
import org.eclipse.swt.widgets.Shell;
import org.eclipse.swt.widgets.ToolBar;
import org.eclipse.swt.widgets.ToolItem;
import org.eclipse.ui.menus.WorkbenchWindowControlContribution;

import gama.api.GAMA;
import gama.api.kernel.PlatformAgent;
import gama.api.kernel.agent.IPopulation;
import gama.api.kernel.simulation.IClock;
import gama.api.kernel.simulation.IExperimentAgent;
import gama.api.kernel.simulation.ISimulationAgent;
import gama.api.kernel.simulation.ITopLevelAgent;
import gama.api.kernel.species.IExperimentSpecies;
import gama.api.ui.IStatusControl;
import gama.api.ui.IStatusDisplayer;
import gama.api.ui.IStatusMessage;
import gama.ui.shared.controls.FlatButton;
import gama.ui.shared.resources.GamaIcon;
import gama.ui.shared.resources.IGamaColors;
import gama.ui.shared.resources.IGamaIcons;
import gama.ui.shared.utils.WorkbenchHelper;

/**
 * The Class ExperimentControlContribution.
 */
public class ExperimentControlContribution extends WorkbenchWindowControlContribution implements IStatusControl {

	/** The is updating. */
	private volatile boolean isUpdating;

	/** The host toolbar when contributed to a SWT ToolBar. */
	private ToolBar hostToolBar;

	/** The outer composite owned by the ToolItem. */
	private Composite container;

	/** The label. */
	private FlatButton label;

	/** The popup. */
	private SimulationPopupMenu popup;

	/** Horizontal outer margin around the status button inside its toolbar slot. */
	private static final int HORIZONTAL_MARGIN = 6;

	/** Fixed height of the status button. */
	private static final int BUTTON_HEIGHT = 25;

	/** Width of the status button when no experiment is running. */
	private static final int IDLE_WIDTH = 220;

	/** Minimum width of the status button while an experiment is active. */
	private static final int MIN_RUNNING_WIDTH = 340;

	/** Maximum width of the status button while an experiment is active. */
	private static final int MAX_RUNNING_WIDTH = 520;

	/** Width growth quantization step to avoid frequent toolbar relayouts. */
	private static final int WIDTH_STEP = 24;

	/** Extra headroom added when growing the button width. */
	private static final int WIDTH_HEADROOM = 12;

	/** Current width assigned to the status button (excluding outer horizontal margins). */
	private int currentWidth = IDLE_WIDTH;

	/** Last experiment observed, used to reset grow-only width between experiment sessions. */
	private IExperimentSpecies currentExperiment;

	/** The text. */
	private final StringBuilder text = new StringBuilder(2000);

	/**
	 * Instantiates a new status control contribution.
	 */
	public ExperimentControlContribution() {
		WorkbenchHelper.getService(IStatusDisplayer.class).setExperimentTarget(this);
	}

	/**
	 * Instantiates a new status control contribution.
	 *
	 * @param id
	 *            the id
	 */
	public ExperimentControlContribution(final String id) { // NO_UCD (unused
		// code)
		super(id);
		WorkbenchHelper.getService(IStatusDisplayer.class).setExperimentTarget(this);
	}

	@Override
	protected int computeWidth(final Control control) {
		return currentWidth + HORIZONTAL_MARGIN * 2;
	}

	@Override
	protected Control createControl(final Composite parent) {
		hostToolBar = parent instanceof ToolBar tb ? tb : null;
		container = new Composite(parent, SWT.DOUBLE_BUFFERED);
		GridLayoutFactory.fillDefaults().numColumns(1)
				.extendedMargins(HORIZONTAL_MARGIN, HORIZONTAL_MARGIN, 0, 0).spacing(0, 0).applyTo(container);
		label = FlatButton.label(container, IGamaColors.NEUTRAL, "No experiment running", currentWidth)
				.withHeight(BUTTON_HEIGHT).withHorizontalPadding(8)
				.setImage(GamaIcon.named(IGamaIcons.STATUS_CLOCK).image());
		GridDataFactory.fillDefaults().align(SWT.FILL, SWT.CENTER).grab(true, true)
				.hint(currentWidth, BUTTON_HEIGHT).applyTo(label);
		popup = new SimulationPopupMenu(this);
		label.addMouseListener(new MouseAdapter() {

			@Override
			public void mouseDown(final MouseEvent e) {

				if (popup.isVisible()) {
					popup.hide();
				} else if (!popup.wasJustHidden()) {
					final ITopLevelAgent agent = GAMA.getCurrentTopLevelAgent();
					if (agent != null && !agent.dead() && !agent.getScope().isClosed() && agent.getExperiment() != null
							&& !(agent instanceof PlatformAgent)) {
						popup.display();
					}
				}
			}

		});
		return container;
	}

	@Override
	public boolean isDisposed() { return label == null || label.isDisposed(); }

	/**
	 * Sets the selection.
	 *
	 * @author Alexis Drogoul (alexis.drogoul@ird.fr)
	 * @param agent
	 *            the new selection
	 * @date 26 août 2023
	 */

	public void setSelection(final ITopLevelAgent agent) {
		if (agent == null || agent.dead() || agent.getScope().isClosed()) return;
		if (agent instanceof IExperimentAgent exp) {
			GAMA.changeCurrentTopLevelAgent(exp, false);
		} else if (agent instanceof ISimulationAgent sim) { sim.getExperiment().setCurrentSimulation(sim); }
	}

	/**
	 * Returns the primary title line displayed for an agent in {@link SimulationPopupMenu}.
	 *
	 * @param agent
	 *            the experiment or simulation agent
	 * @param includeContext
	 *            whether to prefix the model/experiment context name (shown on experiment rows, omitted on indented
	 *            child simulations to avoid repetition)
	 * @return the formatted title line
	 */
	String popupTitleFor(final ITopLevelAgent agent, final boolean includeContext) {
		if (agent == null) return "";
		text.setLength(0);
		if (includeContext) { appendContextName(agent); }
		agent.getClock().getInfo(text);
		return text.toString();
	}

	/**
	 * Returns the secondary timing metrics line displayed for an agent in {@link SimulationPopupMenu}.
	 */
	String popupMetricsFor(final ITopLevelAgent agent) {
		if (agent == null) return "";
		final IClock clock = agent.getClock();
		text.setLength(0);
		text.append("Cycle: ").append(formatDuration(clock.getDuration())).append("  \u00B7  Avg: ")
				.append(formatDuration((long) clock.getAverageDuration())).append("  \u00B7  Total: ")
				.append(formatDuration(clock.getTotalDuration()));
		return text.toString();
	}

	/**
	 * Formats a duration in milliseconds into a compact human-readable form.
	 */
	private static String formatDuration(final long millis) {
		if (millis < 1_000) return millis + " ms";
		if (millis < 60_000) return String.format(Locale.ROOT, "%.2f s", millis / 1000.0);
		final long totalSeconds = millis / 1_000;
		final long hours = totalSeconds / 3_600;
		final long minutes = (totalSeconds % 3_600) / 60;
		final long seconds = totalSeconds % 60;
		if (hours > 0) return String.format(Locale.ROOT, "%dh %02dm %02ds", hours, minutes, seconds);
		return String.format(Locale.ROOT, "%dm %02ds", minutes, seconds);
	}

	/**
	 * Gets the controlling shell.
	 *
	 * @author Alexis Drogoul (alexis.drogoul@ird.fr)
	 * @return the controlling shell
	 * @date 26 août 2023
	 */
	public Shell getControllingShell() { return label.getShell(); }

	boolean isStatusControl(final Control control) { return label == control; }

	@Override
	public void hidePopup() {
		if (popup != null && popup.isVisible()) { popup.hide(); }
	}

	/**
	 * Gets the absolute origin just below the left edge of the status button.
	 *
	 * @author Alexis Drogoul (alexis.drogoul@ird.fr)
	 * @return the absolute origin
	 * @date 26 août 2023
	 */
	public Point getLocation() {
		return label.toDisplay(0, label.getSize().y + 2);
	}

	/**
	 * Gets the popup minimum width.
	 *
	 * @author Alexis Drogoul (alexis.drogoul@ird.fr)
	 * @return the popup width
	 * @date 26 août 2023
	 */
	public int getWidth() { return Math.max(label.getSize().x, currentWidth); }

	/**
	 * Gets the height.
	 *
	 * @author Alexis Drogoul (alexis.drogoul@ird.fr)
	 * @return the height
	 * @date 26 août 2023
	 */
	public int getHeight() { return label.getSize().y; }

	/**
	 * Method updateWith()
	 *
	 * @see gama.api.interfaces.IStatusControl.swt.controls.ThreadedUpdater.IUpdaterTarget#updateWith(java.lang.Object)
	 */
	@Override
	public void updateWith(final IStatusMessage m) {
		if (isUpdating) return;
		try {
			isUpdating = true;
			if (GAMA.getExperiment() == null) {
				label.removeMenuSign();
				popup.wipe();
				if (popup.isVisible()) { popup.hide(); }
			} else {
				label.addMenuSign();
			}
			ITopLevelAgent agent = GAMA.getCurrentTopLevelAgent();
			final String message = getClockMessage(agent);
			label.setColor(get(agent.getColor()));
			label.setTextWithoutRecomputingSize(message);
			label.setToolTipText(GAMA.getExperiment() == null ? null : message);
			updateButtonWidth();
			if (popup.isVisible()) { popup.refresh(); }
		} catch (Exception e) {
			e.printStackTrace();
		} finally {
			isUpdating = false;
		}
	}

	/**
	 * Adapts the toolbar button width to the current status text using a grow-only policy per experiment session so
	 * adjacent toolbar buttons do not jitter on every cycle.
	 */
	private void updateButtonWidth() {
		if (label == null || label.isDisposed()) return;
		final IExperimentSpecies exp = GAMA.getExperiment();
		if (exp == null) {
			currentExperiment = null;
			applyWidth(IDLE_WIDTH);
			return;
		}
		final boolean newExperiment = exp != currentExperiment;
		currentExperiment = exp;
		final int maxAllowed = computeMaxAllowedWidth();
		final int needed = label.computeNaturalWidth();
		final int target;
		if (newExperiment) {
			target = Math.min(maxAllowed, Math.max(MIN_RUNNING_WIDTH, roundUpToStep(needed + WIDTH_HEADROOM)));
		} else if (needed > currentWidth && currentWidth < maxAllowed) {
			target = Math.min(maxAllowed, Math.max(MIN_RUNNING_WIDTH, roundUpToStep(needed + WIDTH_HEADROOM)));
		} else {
			return;
		}
		if (newExperiment || target > currentWidth) { applyWidth(target); }
	}

	private int computeMaxAllowedWidth() {
		final Shell shell = label.getShell();
		if (shell != null && !shell.isDisposed()) {
			final int shellWidth = shell.getClientArea().width;
			if (shellWidth > 0) {
				return Math.min(MAX_RUNNING_WIDTH, Math.max(MIN_RUNNING_WIDTH, (int) (shellWidth * 0.38)));
			}
		}
		return MAX_RUNNING_WIDTH;
	}

	private static int roundUpToStep(final int px) {
		return ((px + WIDTH_STEP - 1) / WIDTH_STEP) * WIDTH_STEP;
	}

	private ToolItem findToolItem() {
		if (hostToolBar == null || hostToolBar.isDisposed() || container == null || container.isDisposed()) return null;
		for (final ToolItem item : hostToolBar.getItems()) {
			if (item.getControl() == container) return item;
		}
		return null;
	}

	private void applyWidth(final int newWidth) {
		if (newWidth == currentWidth || label == null || label.isDisposed()) return;
		currentWidth = newWidth;
		label.withFixedWidth(newWidth);
		if (label.getLayoutData() instanceof GridData gd) { gd.widthHint = newWidth; }
		final ToolItem item = findToolItem();
		if (item != null && !item.isDisposed()) { item.setWidth(newWidth + HORIZONTAL_MARGIN * 2); }
		if (container != null && !container.isDisposed()) { container.layout(true, true); }
		if (hostToolBar != null && !hostToolBar.isDisposed()) {
			hostToolBar.requestLayout();
			final Composite grandParent = hostToolBar.getParent();
			if (grandParent != null && !grandParent.isDisposed()) { grandParent.requestLayout(); }
		}
		label.redraw();
	}

	/**
	 * Gets the clock message.
	 *
	 * @author Alexis Drogoul (alexis.drogoul@ird.fr)
	 * @param agent
	 *            the agent
	 * @return the clock message
	 * @date 26 août 2023
	 */
	private String getClockMessage(final ITopLevelAgent agent) {
		if (agent == null) return "";
		if (agent instanceof PlatformAgent) return "No experiment running";
		final IExperimentAgent exp = agent.getExperiment();
		if (exp == null) return "";
		text.setLength(0);
		if (exp != GAMA.getExperimentAgent()) { appendContextName(agent); }
		agent.getClock().getInfo(text);
		final IPopulation.Simulation pop = exp.getSimulationPopulation();
		final int nbThreads = pop == null ? 1 : pop.getNumberOfActiveThreads();
		if (agent.getScope().isOnUserHold()) {
			text.append(" (waiting)");
		} else if (nbThreads > 1) { text.append(" (" + nbThreads + " threads)"); }
		final IExperimentSpecies plan = exp.getSpecies();
		if (plan.shouldBeBenchmarked()) { text.append(" [benchmarking]"); }
		return text.toString();
	}

	private void appendContextName(final ITopLevelAgent agent) {
		final IExperimentAgent experiment = agent.getExperiment();
		if (experiment == null) return;
		text.append(experiment.getModel().getName()).append(" / ").append(experiment.getSpecies().getName())
				.append(" [").append(experiment.getIndex()).append("] - ");
	}

}
