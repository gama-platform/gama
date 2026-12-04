/*******************************************************************************************************
 *
 * IServerConfiguration.java, in gama.api, is part of the source code of the GAMA modeling and simulation platform
 * (v.2025-03).
 *
 * (c) 2007-2026 UMI 209 UMMISCO IRD/SU & Partners (IRIT, MIAT, ESPACE-DEV, CTU)
 *
 * Visit https://github.com/gama-platform/gama for license information and contacts.
 *
 ********************************************************************************************************/
package gama.api.utils.server;

import java.util.Collection;
import java.util.List;

import org.java_websocket.WebSocket;

/**
 *
 */
public interface IServerConfiguration {

	/** The null. */
	IServerConfiguration NULL = new IServerConfiguration() {};

	/**
	 * @return
	 */
	default WebSocket socket() {
		return null;
	}

	/**
	 * @return
	 */
	default String expId() {
		return "";
	}

	/**
	 * @return
	 */
	default boolean hasConsole() {
		return false;
	}

	/**
	 * @return
	 */
	default boolean hasDialog() {
		return false;
	}

	/**
	 * @return
	 */
	default boolean hasRuntime() {
		return false;
	}

	/**
	 * Whether status-bar messages ({@code SimulationStatusInform}, {@code SimulationStatusError},
	 * {@code SimulationStatusNeutral}) are forwarded to the owning connection. Set by the {@code platform_status}
	 * option of {@code load}.
	 */
	default boolean hasPlatformStatus() {
		return false;
	}

	/**
	 * Whether experiment lifecycle notifications ({@code SimulationStatus}) are sent to the owning connection. Set by
	 * the {@code status} option of {@code load}.
	 */
	default boolean hasSimulationStatus() {
		return false;
	}

	/**
	 * The open connections that must receive experiment lifecycle notifications ({@code SimulationStatus}): the owner
	 * if it is subscribed, and any other subscribed connection.
	 */
	default Collection<WebSocket> simulationStatusRecipients() {
		final WebSocket socket = socket();
		return hasSimulationStatus() && socket != null && socket.isOpen() ? List.of(socket) : List.of();
	}

	/**
	 * @param experimentID
	 * @return
	 */
	default IServerConfiguration withExpId(final String experimentID) {
		return this;
	}

	/**
	 * @param socket
	 * @return
	 */
	default IServerConfiguration withSocket(final WebSocket socket) {
		return this;
	}

}