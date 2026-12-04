/*******************************************************************************************************
 *
 * CommandExecutor.java, in gama.core, is part of the source code of the GAMA modeling and simulation platform
 * (v.2025-03).
 *
 * (c) 2007-2026 UMI 209 UMMISCO IRD/SU & Partners (IRIT, MIAT, ESPACE-DEV, CTU)
 *
 * Visit https://github.com/gama-platform/gama for license information and contacts.
 *
 ********************************************************************************************************/
package gama.api.utils.server;

import static gama.api.utils.server.ISocketCommand.ASK;
import static gama.api.utils.server.ISocketCommand.BACK;
import static gama.api.utils.server.ISocketCommand.DESCRIBE;
import static gama.api.utils.server.ISocketCommand.DOWNLOAD;
import static gama.api.utils.server.ISocketCommand.EVALUATE;
import static gama.api.utils.server.ISocketCommand.EXIT;
import static gama.api.utils.server.ISocketCommand.EXPRESSION;
import static gama.api.utils.server.ISocketCommand.LOAD;
import static gama.api.utils.server.ISocketCommand.PAUSE;
import static gama.api.utils.server.ISocketCommand.PLAY;
import static gama.api.utils.server.ISocketCommand.RELOAD;
import static gama.api.utils.server.ISocketCommand.STEP;
import static gama.api.utils.server.ISocketCommand.STEPBACK;
import static gama.api.utils.server.ISocketCommand.STOP;
import static gama.api.utils.server.ISocketCommand.UPLOAD;
import static gama.api.utils.server.ISocketCommand.VALIDATE;
import static java.util.Map.entry;

import java.util.AbstractMap;
import java.util.HashMap;
import java.util.Map;
import java.util.Map.Entry;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.LinkedBlockingQueue;
import java.util.concurrent.locks.ReentrantLock;

import org.java_websocket.WebSocket;
import org.java_websocket.enums.ReadyState;

import gama.annotations.constants.IKeyword;
import gama.api.GAMA;
import gama.api.kernel.simulation.IExperimentAgent;
import gama.api.types.list.IList;
import gama.dev.DEBUG;

/**
 * The Class CommandExecutor.
 *
 * @author Alexis Drogoul (alexis.drogoul@ird.fr)
 * @date 15 oct. 2023
 */
public class CommandExecutor implements ICommandExecuter {

	/** The Constant DEFAULT_COMMANDS. Eagerly initialized to avoid the need for synchronization. */
	private static final Map<String, ISocketCommand> DEFAULT_COMMANDS = Map.ofEntries(
			entry(LOAD, DefaultServerCommands::LOAD), entry(PLAY, DefaultServerCommands::PLAY),
			entry(PAUSE, DefaultServerCommands::PAUSE), entry(STEP, DefaultServerCommands::STEP),
			entry(BACK, DefaultServerCommands::BACK), entry(STEPBACK, DefaultServerCommands::BACK),
			entry(STOP, DefaultServerCommands::STOP), entry(RELOAD, DefaultServerCommands::RELOAD),
			entry(EXPRESSION, DefaultServerCommands::EVAL), entry(EVALUATE, DefaultServerCommands::EVAL),
			entry(EXIT, DefaultServerCommands::EXIT), entry(DOWNLOAD, DefaultServerCommands::DOWNLOAD),
			entry(UPLOAD, DefaultServerCommands::UPLOAD), entry(ASK, DefaultServerCommands::ASK),
			entry(VALIDATE, DefaultServerCommands::VALIDATE), entry(DESCRIBE, DefaultServerCommands::DESCRIBE),
			entry(ISocketCommand.SIMULATION_STATUS_SUBSCRIBE, DefaultServerCommands::SIMULATION_STATUS_SUBSCRIBE),
			entry(ISocketCommand.SIMULATION_STATUS_UNSUBSCRIBE, DefaultServerCommands::SIMULATION_STATUS_UNSUBSCRIBE),
			entry(ISocketCommand.SIMULATION_STATUS_REQUEST, DefaultServerCommands::SIMULATION_STATUS_REQUEST),
			entry(ISocketCommand.PLATFORM_STATUS_SUBSCRIBE, DefaultServerCommands::PLATFORM_STATUS_SUBSCRIBE),
			entry(ISocketCommand.PLATFORM_STATUS_UNSUBSCRIBE, DefaultServerCommands::PLATFORM_STATUS_UNSUBSCRIBE),
			entry(ISocketCommand.GET_PREFERENCES, PreferenceCommands::get),
			entry(ISocketCommand.SET_PREFERENCE, PreferenceCommands::set),
			entry(ISocketCommand.SERVER_LOG, DefaultServerCommands::SERVER_LOG));

	/**
	 * Commands contributed by plug-ins through the {@code gama.server_command} extension point. Populated by
	 * {@code GamaBundleLoader} at startup and merged into every {@link CommandExecutor} instance, so that contributed
	 * commands are available to both the GUI and the headless servers.
	 */
	private static final Map<String, ISocketCommand> CONTRIBUTED_COMMANDS = new ConcurrentHashMap<>();

	/**
	 * Registers a command contributed by a plug-in. Called by {@code GamaBundleLoader} when reading the
	 * {@code gama.server_command} extension point.
	 *
	 * @param type
	 *            the command keyword (the JSON 'type' field sent by clients)
	 * @param command
	 *            the command implementation
	 */
	public static void registerContributedCommand(final String type, final ISocketCommand command) {
		if (type != null && command != null) { CONTRIBUTED_COMMANDS.put(type, command); }
	}

	/** The commands. */
	protected final Map<String, ISocketCommand> commands;

	/** The command queue. */
	protected volatile LinkedBlockingQueue<Entry<WebSocket, Map<String, Object>>> commandQueue;

	/** Per-agent locks for serializing commands when experiment is paused. */
	private final ConcurrentHashMap<IExperimentAgent, ReentrantLock> pausedCommandLocks =
			new ConcurrentHashMap<>();

	/** The json encoder. */
	// protected static final IJson jsonEncoder = Json.getNew();

	/**
	 * Instantiates a new command executor.
	 *
	 * @author Alexis Drogoul (alexis.drogoul@ird.fr)
	 * @date 15 oct. 2023
	 */

	public CommandExecutor() {
		// Copy into a mutable map (some IGui implementations return an immutable/shared map) and merge the commands
		// contributed by plug-ins through the 'gama.server_command' extension point.
		commands = new HashMap<>(GAMA.getGui().getServerCommands());
		commands.put(ISocketCommand.SERVER_LOG, DefaultServerCommands::SERVER_LOG);
		commands.putAll(CONTRIBUTED_COMMANDS);
		commandQueue = new LinkedBlockingQueue<>();
	}

	/**
	 * Push command.
	 *
	 * @author Alexis Drogoul (alexis.drogoul@ird.fr)
	 * @param socket
	 *            the socket
	 * @param map
	 *            the map
	 * @date 15 oct. 2023
	 */
	@Override
	public void pushCommand(final WebSocket socket, final Map<String, Object> map) {
		commandQueue.offer(new AbstractMap.SimpleEntry<>(socket, map));
	}

	/**
	 * Processes a command on the calling thread. In particular, commands posted as one-shot experiment actions must
	 * finish before the experiment starts its next cycle.
	 *
	 * @author Alexis Drogoul (alexis.drogoul@ird.fr)
	 * @param socket
	 *            the socket
	 * @param map
	 *            the map
	 * @date 15 oct. 2023
	 */
	protected void process(final IGamaServer server, final WebSocket socket, final ReceivedMessage map) {
		final String cmd_type = String.valueOf(map.get(IKeyword.TYPE));
		final GamaWebSocketServer webSocketServer =
				server instanceof GamaWebSocketServer ws && LOAD.equals(cmd_type) ? ws : null;
		if (webSocketServer != null) { webSocketServer.beginLoadStateDeferral(socket); }
		try {
			GamaServerMessage res;
			try {
				final ISocketCommand command = commands.get(cmd_type);
				if (command == null) throw new IllegalArgumentException("Invalid command type: " + cmd_type);
				res = command.execute(server, socket, map);
			} catch (Throwable t) {
				// We ensure that every request gets an answer, even in case of complete crash
				if (server instanceof GamaWebSocketServer ws) {
					ws.getServerConsole().error("Error executing command '" + cmd_type + "'", t);
				}
				DEBUG.ERR("Error while executing the command '" + cmd_type + "'", t);
				res = new CommandResponse(MessageType.GamaServerError, t, map, false);
			}
			try {
				if (res != null && ReadyState.OPEN.equals(socket.getReadyState())) {
					if (server instanceof GamaWebSocketServer ws
							&& (res.type == MessageType.MalformedRequest || res.type == MessageType.UnableToExecuteRequest
									|| res.type == MessageType.RuntimeError)) {
						ws.getServerConsole().message(gama.api.ui.ConsoleEvent.Level.WARNING,
								GamaWebSocketServer.getSocketId(socket), "Command '" + cmd_type + "': " + res.content);
					}
					socket.send(GAMA.getJsonEncoder().valueOf(res).toString());
				}
			} catch (final RuntimeException e) {
				if (server instanceof GamaWebSocketServer ws) {
					ws.getServerConsole().error("Error sending response to command '" + cmd_type + "'", e);
				}
				DEBUG.ERR("Error while sending the response to command '" + cmd_type + "'", e);
			}
		} finally {
			if (webSocketServer != null) { webSocketServer.finishLoadStateDeferral(socket); }
		}
	}

	/**
	 * Processes a command off the WebSocket thread so long commands do not prevent keepalive handling.
	 */
	protected void processAsync(final IGamaServer server, final WebSocket socket, final ReceivedMessage map) {
		Thread.ofVirtual().start(() -> process(server, socket, map));
	}

	/**
	 * Processes a model command off the WebSocket thread and excludes concurrent experiment steps.
	 */
	protected void processAsync(final IGamaServer server, final WebSocket socket, final ReceivedMessage map,
			final IExperimentAgent agent) {
		final var lock = pausedCommandLocks.computeIfAbsent(agent, a -> new ReentrantLock());
		Thread.ofVirtual().start(() -> {
			lock.lock();
			try {
				agent.executeAction(scope -> {
					process(server, socket, map);
					return null;
				});
			} finally {
				lock.unlock();
			}
		});
	}

	/**
	 * Checks that the parameters follow the proper format asked.
	 *
	 * @param parameters
	 * @param commandMap
	 * @return If the parameters are properly formatted or null, returns null. Else returns a CommandResponse with a
	 *         more precise error message.
	 */
	public static CommandResponse checkLoadParameters(final IList parameters, final Map<String, Object> commandMap) {
		if (parameters != null) {
			int i = 1;
			for (var param : parameters) {
				if (!(param instanceof Map<?, ?> m))
					return new CommandResponse(MessageType.MalformedRequest,
							"Parameter number " + i + " must be an object with `name` and `value` fields",
							commandMap, false);
				// field IKeyword.TYPE is optional, IKeyword.NAME and "value" are mandatory
				var name = m.get(IKeyword.NAME);
				var value = m.get("value");
				if (name == null) return new CommandResponse(MessageType.MalformedRequest, "Parameter number " + i
						+ " is missing its `name` field. Parameter received: " + GAMA.getJsonEncoder().valueOf(m),
						commandMap, false);
				if (value == null) return new CommandResponse(MessageType.MalformedRequest, "Parameter number " + i
						+ " is missing its `value` field. Parameter received: " + GAMA.getJsonEncoder().valueOf(m),
						commandMap, false);
				i++;
			}
		}
		return null;
	}

	/**
	 * Gets the default commands.
	 *
	 * @author Alexis Drogoul (alexis.drogoul@ird.fr)
	 * @return the default commands
	 * @date 15 oct. 2023
	 */
	public static Map<String, ISocketCommand> getDefaultCommands() {
		return DEFAULT_COMMANDS;
	}

}