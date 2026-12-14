/*******************************************************************************************************
 *
 * ServerPreferences.java, in gama.server, is part of the source code of the GAMA modeling and simulation platform.
 *
 * (c) 2007-2026 UMI 209 UMMISCO IRD/SU & Partners (IRIT, MIAT, ESPACE-DEV, CTU)
 *
 * Visit https://github.com/gama-platform/gama for license information and contacts.
 *
 ********************************************************************************************************/
package gama.server;

import static gama.api.utils.prefs.GamaPreferences.create;

import gama.api.gaml.types.IType;
import gama.api.kernel.simulation.AbstractExperimentController;
import gama.api.utils.prefs.GamaPreferences.Network;
import gama.api.utils.prefs.Pref;

/** Preferences registered by the standard GUI and headless applications during startup. */
public final class ServerPreferences {

	private static final String GROUP = "Server mode";

	public static final Pref<Boolean> SERVER_MODE =
			create("pref_enable_server", "Enable GAMA server mode", false, IType.BOOL, true)
					.in(Network.NAME, GROUP).activates("pref_server_port", "pref_server_ping",
							"pref_server_console", "pref_server_log", "pref_server_log_directory");

	public static final Pref<Integer> SERVER_PORT =
			create("pref_server_port", "Port to which GAMA server is listening", 1000, IType.INT, true)
					.in(Network.NAME, GROUP).between(1, 65535);

	public static final Pref<Integer> SERVER_PING =
			create("pref_server_ping", "Interval between two pings (-1 to disable)", 10000, IType.INT, true)
					.in(Network.NAME, GROUP);

	public static final Pref<Boolean> SERVER_NO_DELAY =
			create("pref_server_no_delay", "Sets the TCP_NODELAY option to true for GAMA server", false, IType.BOOL, true)
					.in(Network.NAME, GROUP);

	public static final Pref<Boolean> SERVER_CONSOLE =
			create("pref_server_console", "Send console outputs to clients", true, IType.BOOL, true)
					.in(Network.NAME, GROUP);

	public static final Pref<Boolean> SERVER_LOG =
			create("pref_server_log", "Log all GAMA server exchanges", false, IType.BOOL, true)
					.in(Network.NAME, GROUP);

	public static final Pref<String> SERVER_LOG_DIRECTORY =
			create("pref_server_log_directory", "Server exchange log directory (restart required)",
					System.getProperty("user.home") + "/.gama/server-logs", IType.STRING, true).in(Network.NAME, GROUP);

	public static final Pref<Integer> SERVER_COMMAND_QUEUE_SIZE = create("pref_server_command_queue_size",
			"Maximum number of simultaneous commands an experiment can accept through GAMA server.",
			AbstractExperimentController.DEFAULT_COMMAND_QUEUE_CAPACITY, IType.INT, true).in(Network.NAME, GROUP);

	private ServerPreferences() {}

	/** Registers the preferences before GAML exposes them and connects the experiment queue capacity setting. */
	public static void initialize() {
		AbstractExperimentController.setCommandQueueCapacitySupplier(SERVER_COMMAND_QUEUE_SIZE::getValue);
	}

}
