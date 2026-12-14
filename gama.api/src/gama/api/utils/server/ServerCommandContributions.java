/*******************************************************************************************************
 *
 * ServerCommandContributions.java, in gama.api, is part of the source code of the GAMA modeling and simulation
 * platform.
 *
 * (c) 2007-2026 UMI 209 UMMISCO IRD/SU & Partners (IRIT, MIAT, ESPACE-DEV, CTU)
 *
 * Visit https://github.com/gama-platform/gama for license information and contacts.
 *
 ********************************************************************************************************/
package gama.api.utils.server;

import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

/**
 * Stores server commands contributed through the {@code gama.server_command} extension point.
 */
public final class ServerCommandContributions {

	private static final Map<String, ISocketCommand> COMMANDS = new ConcurrentHashMap<>();

	public static void register(final String type, final ISocketCommand command) {
		if (type != null && command != null) { COMMANDS.put(type, command); }
	}

	public static Map<String, ISocketCommand> getCommands() {
		return Map.copyOf(COMMANDS);
	}

	private ServerCommandContributions() {}

}
