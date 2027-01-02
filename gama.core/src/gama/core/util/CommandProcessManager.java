package gama.core.util;

import java.util.HashSet;
import java.util.IdentityHashMap;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.atomic.AtomicInteger;

import gama.api.kernel.agent.IAgent;

public final class CommandProcessManager {

	private static final Map<IAgent, Set<Process>> PROCESSES = new IdentityHashMap<>();

	/** Fast-path counter so {@link #dispose(IAgent)} skips global synchronization when no subprocesses exist. */
	private static final AtomicInteger ACTIVE_COUNT = new AtomicInteger(0);

	private CommandProcessManager() {}

	public static void register(final IAgent agent, final Process process) {
		if (agent == null) return;
		final boolean disposed;
		// Increment before reading agent.dead() so a concurrent dispose() cannot take the zero-count fast path
		// after setting dead = true while register() still observes dead == false.
		ACTIVE_COUNT.incrementAndGet();
		boolean added = false;
		synchronized (PROCESSES) {
			disposed = agent.dead();
			if (!disposed) { added = PROCESSES.computeIfAbsent(agent, ignored -> new HashSet<>()).add(process); }
		}
		if (!added) { ACTIVE_COUNT.decrementAndGet(); }
		if (disposed) {
			terminate(process);
			return;
		}
		process.onExit().thenRun(() -> unregister(agent, process));
	}

	public static void dispose(final IAgent agent) {
		if (ACTIVE_COUNT.get() == 0) return;
		final Set<Process> processes;
		synchronized (PROCESSES) {
			processes = PROCESSES.remove(agent);
			if (processes != null) { ACTIVE_COUNT.addAndGet(-processes.size()); }
		}
		if (processes != null) { processes.forEach(CommandProcessManager::terminate); }
	}

	private static void unregister(final IAgent agent, final Process process) {
		synchronized (PROCESSES) {
			final Set<Process> processes = PROCESSES.get(agent);
			if (processes != null && processes.remove(process)) {
				ACTIVE_COUNT.decrementAndGet();
				if (processes.isEmpty()) { PROCESSES.remove(agent); }
			}
		}
	}

	private static void terminate(final Process process) {
		final ProcessHandle handle = process.toHandle();
		handle.descendants().forEach(ProcessHandle::destroyForcibly);
		handle.destroyForcibly();
	}
}
