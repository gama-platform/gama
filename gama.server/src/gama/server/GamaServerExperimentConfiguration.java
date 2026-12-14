/*******************************************************************************************************
 *
 * GamaServerExperimentConfiguration.java, in gama.core, is part of the source code of the GAMA modeling and simulation
 * platform (v.2025-03).
 *
 * (c) 2007-2026 UMI 209 UMMISCO IRD/SU & Partners (IRIT, MIAT, ESPACE-DEV, CTU)
 *
 * Visit https://github.com/gama-platform/gama for license information and contacts.
 *
 ********************************************************************************************************/
package gama.server;

import java.util.ArrayList;
import java.util.Collection;
import java.util.List;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;

import org.java_websocket.WebSocket;

import gama.api.utils.server.IServerConfiguration;

/**
 * The GamaServerExperimentConfiguration. Holds the forwarding options of an experiment loaded through gama-server and
 * the set of other connections subscribed to its lifecycle notifications ({@code SimulationStatus}).
 *
 * @author Alexis Drogoul (alexis.drogoul@ird.fr)
 * @date 3 nov. 2023
 */
public final class GamaServerExperimentConfiguration implements IServerConfiguration {

	private final WebSocket socket;
	private final String expId;
	private final boolean hasConsole;
	private volatile boolean hasSimulationStatus;
	private volatile boolean hasPlatformStatus;
	private final boolean hasDialog;
	private final boolean hasRuntime;
	/** Connections other than the owner that subscribed to the lifecycle notifications. */
	private final Set<WebSocket> simulationStatusSubscribers;

	/**
	 * Instantiates a new configuration.
	 *
	 * @param socket
	 *            the owning connection
	 * @param expId
	 *            the experiment id
	 * @param hasConsole
	 *            forward console messages
	 * @param hasSimulationStatus
	 *            send lifecycle {@code SimulationStatus} notifications to the owner
	 * @param hasPlatformStatus
	 *            forward status-bar messages
	 * @param hasDialog
	 *            forward dialog messages
	 * @param hasRuntime
	 *            forward runtime errors
	 */
	public GamaServerExperimentConfiguration(final WebSocket socket, final String expId, final boolean hasConsole,
			final boolean hasSimulationStatus, final boolean hasPlatformStatus, final boolean hasDialog,
			final boolean hasRuntime) {
		this(socket, expId, hasConsole, hasSimulationStatus, hasPlatformStatus, hasDialog, hasRuntime,
				ConcurrentHashMap.newKeySet());
	}

	private GamaServerExperimentConfiguration(final WebSocket socket, final String expId, final boolean hasConsole,
			final boolean hasSimulationStatus, final boolean hasPlatformStatus, final boolean hasDialog,
			final boolean hasRuntime, final Set<WebSocket> subscribers) {
		this.socket = socket;
		this.expId = expId;
		this.hasConsole = hasConsole;
		this.hasSimulationStatus = hasSimulationStatus;
		this.hasPlatformStatus = hasPlatformStatus;
		this.hasDialog = hasDialog;
		this.hasRuntime = hasRuntime;
		this.simulationStatusSubscribers = subscribers;
	}

	@Override
	public WebSocket socket() { return socket; }

	@Override
	public String expId() { return expId; }

	@Override
	public boolean hasConsole() { return hasConsole; }

	@Override
	public boolean hasSimulationStatus() { return hasSimulationStatus; }

	@Override
	public boolean hasPlatformStatus() { return hasPlatformStatus; }

	/**
	 * Enables or disables the forwarding of status-bar messages to the owning connection.
	 */
	public void setPlatformStatusEnabled(final boolean enabled) { hasPlatformStatus = enabled; }

	/**
	 * Subscribes or unsubscribes a connection to the lifecycle notifications. For the owning connection, this changes
	 * the value initially set by the {@code status} option of {@code load}; other connections are added to or removed
	 * from the subscribers.
	 *
	 * @param connection
	 *            the requesting connection
	 * @param enabled
	 *            whether it should receive the notifications
	 */
	public void setSimulationStatusSubscription(final WebSocket connection, final boolean enabled) {
		if (connection == socket) {
			hasSimulationStatus = enabled;
		} else if (connection != null) {
			if (enabled) {
				simulationStatusSubscribers.add(connection);
			} else {
				simulationStatusSubscribers.remove(connection);
			}
		}
	}

	@Override
	public Collection<WebSocket> simulationStatusRecipients() {
		simulationStatusSubscribers.removeIf(s -> s.isClosed() || s.isClosing());
		if (simulationStatusSubscribers.isEmpty()) return IServerConfiguration.super.simulationStatusRecipients();
		final List<WebSocket> result = new ArrayList<>(simulationStatusSubscribers.size() + 1);
		if (hasSimulationStatus && socket != null && socket.isOpen()) { result.add(socket); }
		for (final WebSocket s : simulationStatusSubscribers) { if (s != socket && s.isOpen()) { result.add(s); } }
		return result;
	}

	@Override
	public boolean hasDialog() { return hasDialog; }

	@Override
	public boolean hasRuntime() { return hasRuntime; }

	/**
	 * Clones the current config with an exp id. The clone describes the same experiment and shares its subscribers.
	 *
	 * @author Alexis Drogoul (alexis.drogoul@ird.fr)
	 * @param experimentID
	 *            the experiment ID
	 * @return the gama server experiment configuration
	 * @date 3 nov. 2023
	 */
	@Override
	public GamaServerExperimentConfiguration withExpId(final String experimentID) {
		return new GamaServerExperimentConfiguration(socket, experimentID, hasConsole, hasSimulationStatus,
				hasPlatformStatus, hasDialog, hasRuntime, simulationStatusSubscribers);
	}

	/**
	 * Clones the current config with a websocket. The clone has a new owner, and therefore no other subscriber.
	 *
	 * @author Alexis Drogoul (alexis.drogoul@ird.fr)
	 * @param s
	 *            the new owning connection
	 * @return the gama server experiment configuration
	 * @date 3 nov. 2023
	 */
	@Override
	public GamaServerExperimentConfiguration withSocket(final WebSocket s) {
		return new GamaServerExperimentConfiguration(s, expId, hasConsole, hasSimulationStatus, hasPlatformStatus,
				hasDialog, hasRuntime);
	}
}
