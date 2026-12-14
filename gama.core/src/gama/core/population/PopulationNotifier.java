/*******************************************************************************************************
 *
 * PopulationNotifier.java, in gama.core, is part of the source code of the GAMA modeling and simulation platform
 * .
 *
 * (c) 2007-2024 UMI 209 UMMISCO IRD/SU & Partners (IRIT, MIAT, TLU, CTU)
 *
 * Visit https://github.com/gama-platform/gama for license information and contacts.
 *
 ********************************************************************************************************/
package gama.core.population;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collection;

import gama.api.kernel.agent.IAgent;
import gama.api.kernel.agent.IPopulation;
import gama.api.runtime.scope.IScope;

/**
 * The Class PopulationNotifier.
 *
 * @author Alexis Drogoul (alexis.drogoul@ird.fr)
 * @date 24 sept. 2023
 */
public class PopulationNotifier implements IPopulation.Listener {

	private static final IPopulation.Listener[] EMPTY = new IPopulation.Listener[0];

	/** Copy-on-write listener array: zero iterator allocation on hot notifications and CME-safe. */
	private volatile IPopulation.Listener[] listeners = EMPTY;

	/**
	 * Adds the listener.
	 */
	public synchronized void addListener(final IPopulation.Listener listener) {
		if (listener == null) return;
		final IPopulation.Listener[] current = listeners;
		for (final IPopulation.Listener l : current) { if (l.equals(listener)) return; }
		final IPopulation.Listener[] next = Arrays.copyOf(current, current.length + 1);
		next[current.length] = listener;
		listeners = next;
	}

	/**
	 * Removes the listener.
	 */
	public synchronized void removeListener(final IPopulation.Listener listener) {
		final IPopulation.Listener[] current = listeners;
		final int n = current.length;
		for (int i = 0; i < n; i++) {
			if (current[i].equals(listener)) {
				if (n == 1) {
					listeners = EMPTY;
				} else {
					final IPopulation.Listener[] next = new IPopulation.Listener[n - 1];
					System.arraycopy(current, 0, next, 0, i);
					System.arraycopy(current, i + 1, next, i, n - i - 1);
					listeners = next;
				}
				return;
			}
		}
	}

	@Override
	public void notifyAgentRemoved(final IScope scope, final IPopulation<? extends IAgent> pop, final IAgent agent) {
		final IPopulation.Listener[] current = listeners;
		if (current.length == 0) return;
		try {
			for (final IPopulation.Listener l : current) { l.notifyAgentRemoved(scope, pop, agent); }
		} catch (final RuntimeException e) {
			e.printStackTrace();
		}
	}

	@Override
	public void notifyAgentAdded(final IScope scope, final IPopulation<? extends IAgent> pop, final IAgent agent) {
		final IPopulation.Listener[] current = listeners;
		if (current.length == 0) return;
		try {
			for (final IPopulation.Listener l : current) { l.notifyAgentAdded(scope, pop, agent); }
		} catch (final RuntimeException e) {
			e.printStackTrace();
		}
	}

	@Override
	public void notifyAgentsAdded(final IScope scope, final IPopulation<? extends IAgent> pop,
			final Collection<? extends IAgent> container) {
		final IPopulation.Listener[] current = listeners;
		if (current.length == 0) return;
		// create intermediary list so as to avoid side effects
		final Collection<? extends IAgent> agents = new ArrayList<>(container);
		try {
			for (final IPopulation.Listener l : current) { l.notifyAgentsAdded(scope, pop, agents); }
		} catch (final RuntimeException e) {
			e.printStackTrace();
		}
	}

	@Override
	public void notifyAgentsRemoved(final IScope scope, final IPopulation<? extends IAgent> pop,
			final Collection<? extends IAgent> agents) {
		final IPopulation.Listener[] current = listeners;
		if (current.length == 0) return;
		try {
			for (final IPopulation.Listener l : current) { l.notifyAgentsRemoved(scope, pop, agents); }
		} catch (final RuntimeException e) {
			e.printStackTrace();
		}
	}

	@Override
	public void notifyPopulationCleared(final IScope scope, final IPopulation<? extends IAgent> pop) {
		final IPopulation.Listener[] current = listeners;
		if (current.length == 0) return;
		try {
			for (final IPopulation.Listener l : current) { l.notifyPopulationCleared(scope, pop); }
		} catch (final RuntimeException e) {
			e.printStackTrace();
		}
	}

	/**
	 * Clear.
	 *
	 * @author Alexis Drogoul (alexis.drogoul@ird.fr)
	 * @date 24 sept. 2023
	 */
	public void clear() {
		listeners = null;
	}

}
