/*******************************************************************************************************
 *
 * StatusDisplayer.java, in gama.ui.shared, is part of the source code of the GAMA modeling and simulation platform
 * (v.2025-03).
 *
 * (c) 2007-2025 UMI 209 UMMISCO IRD/SU & Partners (IRIT, MIAT, ESPACE-DEV, CTU)
 *
 * Visit https://github.com/gama-platform/gama for license information and contacts.
 *
 ********************************************************************************************************/
package gama.ui.shared.factories;

import java.util.ArrayDeque;
import java.util.Deque;

import org.eclipse.core.runtime.IProgressMonitor;
import org.eclipse.core.runtime.IStatus;
import org.eclipse.core.runtime.Status;
import org.eclipse.ui.progress.UIJob;

import gama.api.GAMA;
import gama.api.exceptions.GamaRuntimeException;
import gama.api.kernel.simulation.IExperimentStateListener;
import gama.api.kernel.simulation.ITopLevelAgent;
import gama.api.kernel.species.IExperimentSpecies;
import gama.api.types.color.IColor;
import gama.api.ui.IStatusControl;
import gama.api.ui.IStatusDisplayer;
import gama.api.ui.IStatusMessage;
import gama.api.ui.IStatusMessage.StatusType;
import gama.server.GamaServerStatusDisplayer;
import gama.ui.shared.utils.WorkbenchHelper;
import gama.workspace.status.StatusMessageFactory;

/**
 * The Class StatusDisplayer.
 */
public class StatusDisplayer implements IStatusDisplayer, IExperimentStateListener {

	private final GamaServerStatusDisplayer serverStatus = new GamaServerStatusDisplayer();

	/** The experimentControl. */
	private IStatusControl experimentControl = new IStatusControl() {};

	/** The statusRefresher control. */
	private IStatusControl statusControl = new IStatusControl() {};

	/** The statusRefresher. */
	private final StatusRefresher statusRefresher = new StatusRefresher("Status refresh");

	/** The statusRefresher. */
	private final ExperimentRefresher experimentRefresher = new ExperimentRefresher("Experiment refresh");

	/**
	 * The Class StatusRefresher.
	 */
	private class ExperimentRefresher extends UIJob {

		/**
		 * Instantiates a new experiment refresher.
		 *
		 * @param name
		 *            the name
		 */
		public ExperimentRefresher(final String name) {
			super(WorkbenchHelper.getDisplay(), name);
			setProperty(IStatusMessage.JOB_KEY, IStatusMessage.INTERNAL_STATUS_REFRESH_JOB);
			setPriority(INTERACTIVE);
			setSystem(true);
		}

		/** Coalesces rapid per-cycle status refresh requests so Eclipse's JobManager lock is not hammered. */
		private final java.util.concurrent.atomic.AtomicBoolean refreshPending =
				new java.util.concurrent.atomic.AtomicBoolean(false);

		void scheduleCoalesced() {
			if (refreshPending.compareAndSet(false, true)) { schedule(); }
		}

		@Override
		public IStatus runInUIThread(final IProgressMonitor monitor) {
			refreshPending.set(false);
			if (experimentControl.isDisposed()) return Status.CANCEL_STATUS;
			experimentControl.updateWith(StatusMessageFactory.EXPERIMENT());
			return Status.OK_STATUS;
		}

	}

	/**
	 * The Class StatusRefresher.
	 */
	private class StatusRefresher extends UIJob {

		/** Pending messages, including errors followed by launch/cleanup notifications. */
		private final Deque<IStatusMessage> messages = new ArrayDeque<>();

		/**
		 * Instantiates a new threaded updater.
		 *
		 * @param name
		 *            the name
		 */
		public StatusRefresher(final String name) {
			super(WorkbenchHelper.getDisplay(), name);
			setProperty(IStatusMessage.JOB_KEY, IStatusMessage.INTERNAL_STATUS_REFRESH_JOB);
			setPriority(DECORATE);
			setSystem(true);
		}

		/**
		 * Update with.
		 *
		 * @param m
		 *            the m
		 */
		public void updateWith(final IStatusMessage m) {
			if (m != null) {
				synchronized (messages) {
					// Superseded progress/display updates need not be painted, but retain errors and resets in order.
					if (m.type() == StatusType.REGULAR && !messages.isEmpty()
							&& messages.peekLast().type() == StatusType.REGULAR) {
						messages.removeLast();
					}
					messages.addLast(m);
				}
				schedule();
			}
		}

		@Override
		public IStatus runInUIThread(final IProgressMonitor monitor) {
			if (statusControl.isDisposed()) return Status.CANCEL_STATUS;
			for (int i = 0; i < 32; i++) {
				final IStatusMessage message;
				synchronized (messages) {
					message = messages.pollFirst();
				}
				if (message == null) return Status.OK_STATUS;
				statusControl.updateWith(message.type() == StatusType.NONE ? null : message);
			}
			synchronized (messages) {
				if (!messages.isEmpty()) schedule(16);
			}
			return Status.OK_STATUS;
		}

	}

	/**
	 * Instantiates a new statusRefresher displayer.
	 */
	StatusDisplayer() {
		GAMA.registerTopLevelAgentChangeListener(this);
		GAMA.addExperimentStateListener(this);
	}

	/**
	 * Sets the listening agent.
	 *
	 * @author Alexis Drogoul (alexis.drogoul@ird.fr)
	 * @param agent
	 *            the new listening agent
	 * @date 14 août 2023
	 */
	@Override
	public void topLevelAgentChanged(final ITopLevelAgent agent) {
		updateExperimentStatus();
	}

	/**
	 * Update state to.
	 *
	 * @param experiment
	 *            the experiment
	 * @param state
	 *            the state
	 */
	@Override
	public void updateStateTo(final IExperimentSpecies experiment, final State state) {
		updateExperimentStatus();
	}

	/**
	 * Inform statusRefresher.
	 *
	 * @author Alexis Drogoul (alexis.drogoul@ird.fr)
	 * @param string
	 *            the string
	 * @date 14 août 2023
	 */
	@Override
	public void informStatus(final String string, final String icon) {
		setStatus(string, StatusType.REGULAR, icon);
	}

	/**
	 * Error statusRefresher.
	 *
	 * @author Alexis Drogoul (alexis.drogoul@ird.fr)
	 * @param error
	 *            the error
	 * @date 14 août 2023
	 */
	@Override
	public void errorStatus(final GamaRuntimeException error) {
		serverStatus.errorStatus(error);
		statusRefresher.updateWith(StatusMessageFactory.ERROR(error));
	}

	@Override
	public void resetStatus() {
		statusRefresher.updateWith(StatusMessageFactory.CUSTOM(null, StatusType.NONE, null, null));
	}

	/**
	 * Sets the statusRefresher.
	 *
	 * @param msg
	 *            the msg
	 * @param code
	 *            the code
	 * @param icon
	 *            the icon
	 */
	private void setStatus(final String msg, final StatusType code, final String icon) {
		serverStatus.informStatus(msg, icon);
		statusRefresher.updateWith(StatusMessageFactory.CUSTOM(msg, code, icon, null));
	}

	/**
	 * Sets the sub statusRefresher completion.
	 *
	 * @author Alexis Drogoul (alexis.drogoul@ird.fr)
	 * @param s
	 *            the new sub statusRefresher completion
	 * @date 14 août 2023
	 */
	@Override
	public void setTaskCompletion(final String name, final Double s) {
		serverStatus.setTaskCompletion(name, s);
		statusRefresher.updateWith(StatusMessageFactory.COMPLETION(name, s));
	}

	/**
	 * Inform statusRefresher.
	 *
	 * @author Alexis Drogoul (alexis.drogoul@ird.fr)
	 * @param string
	 *            the string
	 * @param icon
	 *            the icon
	 * @date 14 août 2023
	 */
	@Override
	public void updateExperimentStatus() {
		experimentRefresher.scheduleCoalesced();
	}

	/**
	 * Begin sub statusRefresher.
	 *
	 * @author Alexis Drogoul (alexis.drogoul@ird.fr)
	 * @param name
	 *            the name
	 * @date 14 août 2023
	 */
	@Override
	public void beginTask(final String name, final String icon) {
		setStatus(name, StatusType.REGULAR, icon);
	}

	/**
	 * End sub statusRefresher.
	 *
	 * @author Alexis Drogoul (alexis.drogoul@ird.fr)
	 * @param name
	 *            the name
	 * @date 14 août 2023
	 */
	@Override
	public void endTask(final String name, final String icon) {
		setStatus(name, StatusType.REGULAR, icon);
	}

	/**
	 * Sets the statusRefresher.
	 *
	 * @author Alexis Drogoul (alexis.drogoul@ird.fr)
	 * @param message
	 *            the message
	 * @param color
	 *            the color
	 * @date 14 août 2023
	 */
	@Override
	public void setStatus(final String message, final String icon, final IColor color) {
		serverStatus.setStatus(message, icon, color);
		if (message == null) {
			// resetStatus();
		} else {
			statusRefresher.updateWith(StatusMessageFactory.CUSTOM(message, StatusType.REGULAR, icon, color));
		}

	}

	/**
	 * Sets the target.
	 *
	 * @param l
	 *            the l
	 * @param s
	 *            the s
	 */
	@Override
	public void setExperimentTarget(final IStatusControl l) { experimentControl = l; }

	@Override
	public void hideStatusPopups() {
		final IStatusControl experiment = experimentControl;
		final IStatusControl status = statusControl;
		final Runnable hide = () -> {
			if (experiment != null) { experiment.hidePopup(); }
			if (status != null) { status.hidePopup(); }
		};
		if (WorkbenchHelper.isDisplayThread()) {
			hide.run();
		} else {
			WorkbenchHelper.asyncRun(hide);
		}
	}

	/**
	 * Returns the current status control target.
	 *
	 * @return the status control currently receiving status messages
	 */
	@Override
	public IStatusControl getStatusTarget() { return statusControl; }

	/**
	 * Sets the statusRefresher target.
	 *
	 * @param l
	 *            the new statusRefresher target
	 */
	@Override
	public void setStatusTarget(final IStatusControl l) { statusControl = l; }

}