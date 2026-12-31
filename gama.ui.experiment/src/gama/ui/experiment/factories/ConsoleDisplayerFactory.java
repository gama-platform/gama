/*******************************************************************************************************
 *
 * ConsoleDisplayerFactory.java, in gama.ui.experiment, is part of the source code of the GAMA modeling and simulation
 * platform (v.2025-03).
 *
 * (c) 2007-2026 UMI 209 UMMISCO IRD/SU & Partners (IRIT, MIAT, ESPACE-DEV, CTU)
 *
 * Visit https://github.com/gama-platform/gama for license information and contacts.
 *
 ********************************************************************************************************/
package gama.ui.experiment.factories;

import static gama.ui.shared.utils.ViewsHelper.hideView;

import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Deque;
import java.util.List;

import org.eclipse.swt.widgets.Control;
import org.eclipse.swt.widgets.Display;
import org.eclipse.ui.IWorkbenchPage;
import org.eclipse.ui.services.AbstractServiceFactory;
import org.eclipse.ui.services.IServiceLocator;

import gama.api.GAMA;
import gama.api.kernel.simulation.ITopLevelAgent;
import gama.api.types.color.GamaColorFactory;
import gama.api.types.color.IColor;
import gama.api.ui.ConsoleEvent;
import gama.api.ui.IConsoleListener;
import gama.api.ui.IGamaView;
import gama.api.ui.IGui;
import gama.api.ui.IGamaView.Console;
import gama.api.ui.IStatusMessage;
import gama.api.utils.prefs.GamaPreferences;
import gama.ui.application.workbench.PerspectiveHelper;
import gama.ui.experiment.views.console.ConsoleView;
import gama.ui.shared.utils.ViewsHelper;
import gama.ui.shared.utils.WorkbenchHelper;

/**
 * A factory for creating ConsoleDisplayer objects.
 */
public class ConsoleDisplayerFactory extends AbstractServiceFactory {

	/** The displayer. */
	IConsoleListener displayer = new ConsoleDisplayer();

	/**
	 * The Class ConsoleDisplayer.
	 */
	static class ConsoleDisplayer implements IConsoleListener {

		private static final String TRUNCATION_MARKER = "(...)\n";
		/** Coalescing window (ms) between consecutive UI console flushes during rapid simulation output. */
		private static final int DRAIN_COOLDOWN_MS = 40;
		private final Object bufferLock = new Object();
		private final Deque<BufferedConsoleMessage> pendingMessages = new ArrayDeque<>();
		private int pendingCharacters;
		private String pendingTruncationMarker = "";
		private boolean pendingClear;
		private String pendingStatusMsg;
		private boolean drainScheduled;
		private boolean cooldownActive;
		private final Deque<BufferedConsoleMessage> consoleBuffer = new ArrayDeque<>();
		private int bufferedCharacters;
		private String bufferTruncationMarker = "";
		private boolean replayingBuffer;
		private boolean openRequested;
		private long lastFailedOpenAttempt;
		private static final long OPEN_RETRY_DELAY = 1000L;
		/** UI-thread cached reference to avoid repeated E4 model traversals via {@code ViewsHelper.findView}. */
		private volatile IGamaView.Console cachedConsole;

		private record BufferedConsoleMessage(ConsoleEvent event, String text) {}

		@Override
		public void informConsole(final String msg, final ITopLevelAgent root, final IColor color) {
			accept(ConsoleEvent.info(msg, root, color));
		}

		@Override
		public void informConsole(final String msg, final ITopLevelAgent root, final IColor color,
				final boolean clear) {
			deliver(ConsoleEvent.info(msg, root, color), clear);
		}

		@Override
		public void debugConsole(final int cycle, final String msg, final ITopLevelAgent root, final IColor color) {
			accept(ConsoleEvent.debug(cycle, msg, root, color));
		}

		@Override
		public void accept(final ConsoleEvent event) {
			deliver(event, false);
		}

		private void deliver(final ConsoleEvent event, final boolean clear) {
			final String msg = displayMessage(event);
			if ((msg == null || msg.isEmpty()) && !clear) return;
			final boolean shouldDispatch;
			synchronized (bufferLock) {
				if (clear) {
					pendingMessages.clear();
					pendingCharacters = 0;
					pendingTruncationMarker = "";
					pendingClear = true;
					pendingStatusMsg = null;
				}
				if (msg != null && !msg.isEmpty()) {
					enqueueBounded(pendingMessages, event, msg, true);
					pendingStatusMsg = msg;
				}
				// Coalesce bursty writes: only wake the SWT UI thread when no drain or cooldown timer is active.
				if (!drainScheduled && !cooldownActive) {
					drainScheduled = true;
					shouldDispatch = true;
				} else {
					shouldDispatch = false;
				}
			}
			if (shouldDispatch) { WorkbenchHelper.asyncRun(this::drainPendingMessages); }
		}

		private void drainPendingMessages() {
			final List<BufferedConsoleMessage> batch;
			final String truncMarker;
			final boolean clear;
			final String statusMsg;
			synchronized (bufferLock) {
				drainScheduled = false;
				clear = pendingClear;
				pendingClear = false;
				truncMarker = pendingTruncationMarker;
				pendingTruncationMarker = "";
				statusMsg = pendingStatusMsg;
				pendingStatusMsg = null;
				if (pendingMessages.isEmpty()) {
					batch = null;
				} else {
					batch = new ArrayList<>(pendingMessages);
					pendingMessages.clear();
					pendingCharacters = 0;
				}
			}
			if (statusMsg != null) {
				final String firstLine = firstNonBlankLine(statusMsg);
				if (firstLine != null) {
					final var status = GAMA.getGui().getStatus();
					if (status != null) { status.informStatus(firstLine, IStatusMessage.SIMULATION_ICON); }
				}
			}
			if (clear || batch != null) { displayConsoleBatch(batch, truncMarker, clear); }
			// Start a short UI-side cooldown timer so rapid consecutive writes batch without waking SWT per line.
			final Display display = WorkbenchHelper.getDisplay();
			if (display != null && !display.isDisposed()) {
				final boolean scheduleTimer;
				synchronized (bufferLock) {
					if (!cooldownActive) {
						cooldownActive = true;
						scheduleTimer = true;
					} else {
						scheduleTimer = false;
					}
				}
				if (scheduleTimer) { display.timerExec(DRAIN_COOLDOWN_MS, this::onCooldownElapsed); }
			}
		}

		private void onCooldownElapsed() {
			final boolean hasMore;
			synchronized (bufferLock) {
				cooldownActive = false;
				hasMore = pendingClear || !pendingMessages.isEmpty();
				if (hasMore && !drainScheduled) { drainScheduled = true; }
			}
			if (hasMore) { drainPendingMessages(); }
		}

		private IGamaView.Console resolveConsole() {
			final IGamaView.Console c = cachedConsole;
			if (c != null) {
				if (c instanceof ConsoleView cv) {
					final Control ctrl = cv.getSizableFontControl();
					if (ctrl != null && !ctrl.isDisposed()) return c;
					cachedConsole = null;
				} else {
					return c;
				}
			}
			final IGamaView.Console found = (Console) ViewsHelper.findView(IGui.CONSOLE_VIEW_ID, null, false);
			cachedConsole = found;
			return found;
		}

		private void displayConsoleBatch(final List<BufferedConsoleMessage> batch, final String pendingTruncMarker,
				final boolean clear) {
			final IGamaView.Console console = resolveConsole();
			final boolean doReset;
			boolean doDirectAppend = false;
			boolean doReplay = false;
			synchronized (bufferLock) {
				if (clear) {
					consoleBuffer.clear();
					bufferedCharacters = 0;
					bufferTruncationMarker = "";
					doReset = console != null;
				} else {
					doReset = false;
				}
				if (batch != null && !batch.isEmpty()) {
					if (console != null && !replayingBuffer && consoleBuffer.isEmpty()) {
						// Claim replayingBuffer before releasing bufferLock so producers never block on IOConsole
						// writes, while preserving strict FIFO ordering if a nested UI event re-enters.
						replayingBuffer = true;
						doDirectAppend = true;
					} else {
						if (!pendingTruncMarker.isEmpty() && bufferTruncationMarker.isEmpty()) {
							bufferTruncationMarker = pendingTruncMarker;
						}
						for (final BufferedConsoleMessage m : batch) {
							enqueueBounded(consoleBuffer,
									m.event().withColor(colorFor(m.event().agent(), m.event().color())), m.text(),
									false);
						}
						if (!replayingBuffer) {
							if (console == null) {
								if (!openRequested
										&& System.currentTimeMillis() - lastFailedOpenAttempt >= OPEN_RETRY_DELAY) {
									openRequested = true;
									WorkbenchHelper.asyncRun(this::openConsoleAndReplay);
								}
							} else {
								replayingBuffer = true;
								doReplay = true;
							}
						}
					}
				}
			}
			if (doReset) { ((IGamaView) console).reset(); }
			if (doDirectAppend) {
				try {
					appendBatchToConsole(console, pendingTruncMarker, batch);
				} finally {
					replayBufferedMessages(console);
				}
			} else if (doReplay) {
				replayBufferedMessages(console);
			}
		}

		private static void appendBatchToConsole(final IGamaView.Console console, final String truncationMarker,
				final List<BufferedConsoleMessage> batch) {
			if (console instanceof ConsoleView cv) {
				if (!truncationMarker.isEmpty()) {
					cv.appendDeferred(truncationMarker, null, GamaColorFactory.get(0));
				}
				for (final BufferedConsoleMessage message : batch) {
					cv.appendDeferred(message.text(), message.event().agent(), message.event().color());
				}
				cv.flushWriters();
			} else {
				if (!truncationMarker.isEmpty()) {
					console.append(truncationMarker, null, GamaColorFactory.get(0));
				}
				for (final BufferedConsoleMessage message : batch) {
					console.append(message.text(), message.event().agent(), message.event().color());
				}
			}
		}

		private static String firstNonBlankLine(final String msg) {
			final int len = msg.length();
			int start = 0;
			while (start < len) {
				int end = start;
				boolean hasNonWs = false;
				while (end < len) {
					final char c = msg.charAt(end);
					if (c == '\n' || c == '\r') { break; }
					if (!Character.isWhitespace(c)) { hasNonWs = true; }
					end++;
				}
				if (hasNonWs) return start == 0 && end == len ? msg : msg.substring(start, end);
				start = end + 1;
				if (end < len && msg.charAt(end) == '\r' && start < len && msg.charAt(start) == '\n') { start++; }
			}
			return null;
		}

		private void openConsoleAndReplay() {
			IGamaView.Console console = null;
			try {
				console = resolveConsole();
				if (console == null && PerspectiveHelper.showConsoles()) {
					console = (Console) GAMA.getGui().showView(null, IGui.CONSOLE_VIEW_ID, null,
							IWorkbenchPage.VIEW_ACTIVATE);
					cachedConsole = console;
				}
			} finally {
				synchronized (bufferLock) {
					openRequested = false;
					lastFailedOpenAttempt = console == null ? System.currentTimeMillis() : 0L;
					if (console == null || replayingBuffer) return;
					replayingBuffer = true;
				}
			}
			replayBufferedMessages(console);
		}

		private static String displayMessage(final ConsoleEvent event) {
			return event.level() == ConsoleEvent.Level.DEBUG && event.cycle() != null
					? "(cycle: " + event.cycle() + ") " + event.message() : event.message();
		}

		private static IColor colorFor(final ITopLevelAgent root, final IColor color) {
			return color == null ? root == null ? GamaColorFactory.get(0) : root.getColor() : color;
		}

		private void enqueueBounded(final Deque<BufferedConsoleMessage> queue, final ConsoleEvent event,
				final String text, final boolean isPending) {
			final int limit = getBufferLimit();
			if (limit == 0) return;
			queue.addLast(new BufferedConsoleMessage(event, text));
			int chars = (isPending ? pendingCharacters : bufferedCharacters) + text.length();
			String marker = isPending ? pendingTruncationMarker : bufferTruncationMarker;
			if (limit >= 0 && (!marker.isEmpty() || chars > limit)) {
				if (marker.isEmpty()) { marker = truncationMarker(limit); }
				final int retainedLimit = Math.max(0, limit - marker.length());
				while (chars > retainedLimit && !queue.isEmpty()) {
					final BufferedConsoleMessage first = queue.removeFirst();
					final int excess = chars - retainedLimit;
					if (first.text().length() > excess) {
						queue.addFirst(new BufferedConsoleMessage(first.event(), first.text().substring(excess)));
						chars -= excess;
					} else {
						chars -= first.text().length();
					}
				}
			}
			if (isPending) {
				pendingCharacters = chars;
				pendingTruncationMarker = marker;
			} else {
				bufferedCharacters = chars;
				bufferTruncationMarker = marker;
			}
		}

		private static int getBufferLimit() {
			int limit = GamaPreferences.Interface.CORE_CONSOLE_BUFFER.getValue();
			final int displayLimit = GamaPreferences.Interface.CORE_CONSOLE_SIZE.getValue();
			if (displayLimit > -1) { limit = limit == -1 ? displayLimit : Math.min(limit, displayLimit); }
			return limit;
		}

		private static String truncationMarker(final int limit) {
			return limit < TRUNCATION_MARKER.length() ? TRUNCATION_MARKER.substring(0, limit)
					: TRUNCATION_MARKER;
		}

		private void replayBufferedMessages(final IGamaView.Console console) {
			while (true) {
				final List<BufferedConsoleMessage> batch;
				final String truncationMarker;
				synchronized (bufferLock) {
					if (consoleBuffer.isEmpty()) {
						replayingBuffer = false;
						return;
					}
					batch = new ArrayList<>(consoleBuffer);
					consoleBuffer.clear();
					bufferedCharacters = 0;
					truncationMarker = bufferTruncationMarker;
					bufferTruncationMarker = "";
				}
				appendBatchToConsole(console, truncationMarker, batch);
			}
		}

		@Override
		public void eraseConsole(final boolean setToNull) {
			synchronized (bufferLock) {
				pendingMessages.clear();
				pendingCharacters = 0;
				pendingTruncationMarker = "";
				pendingClear = false;
				pendingStatusMsg = null;
				consoleBuffer.clear();
				bufferedCharacters = 0;
				bufferTruncationMarker = "";
			}
			WorkbenchHelper.run(() -> {
				final IGamaView console = (IGamaView) resolveConsole();
				if (console != null) { console.reset(); }
				if (setToNull) { cachedConsole = null; }
			});
		}

		/**
		 * Toogle console views.
		 *
		 * @param agent
		 *            the agent
		 */
		@Override
		public void toggleConsoleViews(final ITopLevelAgent agent, final boolean show) {
			if (!show) {
				cachedConsole = null;
				hideView(IGui.CONSOLE_VIEW_ID);
				hideView(IGui.INTERACTIVE_CONSOLE_VIEW_ID);
				hideView(IGui.SERVER_CONSOLE_VIEW_ID);
			} else {
				synchronized (bufferLock) { replayingBuffer = true; }
				// Use VIEW_VISIBLE (not VIEW_ACTIVATE) for both console views so they are shown without being
				// activated. VIEW_ACTIVATE causes an immediate render + focus switch that produces a visible
				// flash before the display views have been placed by ArrangeDisplayViews.
				GAMA.getGui().showView(null, IGui.INTERACTIVE_CONSOLE_VIEW_ID, null, IWorkbenchPage.VIEW_VISIBLE);
				final IGamaView.Console console = (Console) GAMA.getGui().showView(null, IGui.CONSOLE_VIEW_ID, null,
						IWorkbenchPage.VIEW_VISIBLE);
				cachedConsole = console;
				if (console == null) {
					synchronized (bufferLock) { replayingBuffer = false; }
				} else {
					replayBufferedMessages(console);
				}
			}
		}

	}

	@SuppressWarnings ("rawtypes")
	@Override
	public Object create(final Class serviceInterface, final IServiceLocator parentLocator,
			final IServiceLocator locator) {
		return displayer;
	}

}
