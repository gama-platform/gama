/*******************************************************************************************************
 *
 * ServerLoadRequest.java, in gama.server, is part of the source code of the GAMA modeling and simulation platform
 * (v.2025-03).
 *
 * (c) 2007-2026 UMI 209 UMMISCO IRD/SU & Partners (IRIT, MIAT, ESPACE-DEV, CTU)
 *
 * Visit https://github.com/gama-platform/gama for license information and contacts.
 *
 ********************************************************************************************************/
package gama.server;

import java.io.File;
import java.util.Map;

import org.java_websocket.WebSocket;

import gama.annotations.constants.IKeyword;
import gama.api.compilation.descriptions.IModelDescription;
import gama.api.constants.GamlFileExtension;
import gama.api.exceptions.CommandException;
import gama.api.gaml.types.Types;
import gama.api.types.list.GamaListFactory;
import gama.api.types.list.IList;
import gama.api.types.map.GamaMapFactory;
import gama.api.utils.server.CommandResponse;
import gama.api.utils.server.ISocketCommand;
import gama.api.utils.server.MessageType;

/** Options shared by the GUI and headless implementations of the WebSocket {@code load} command. */
public record ServerLoadRequest(File model, String experiment, IList<?> parameters, Double seed, String until,
		GamaServerExperimentConfiguration configuration) {

	public static ServerLoadRequest parse(final WebSocket socket, final Map<String, Object> command) {
		if (command.get("model") == null || command.get("experiment") == null)
			throw invalid(MessageType.MalformedRequest,
					"For 'load', mandatory parameters are: 'model' and 'experiment'", command);
		final File model = new File(command.get("model").toString().trim()).getAbsoluteFile();
		if (!model.exists())
			throw invalid(MessageType.UnableToExecuteRequest, "'" + model + "' does not exist", command);
		if (!GamlFileExtension.isGaml(model.toString()))
			throw invalid(MessageType.UnableToExecuteRequest, "'" + model + "' is not a gaml file", command);
		final IList<?> params = parseParameters(command.get(ISocketCommand.PARAMETERS), command);
		final String experiment = command.get("experiment").toString();
		final String until = command.get(ISocketCommand.UNTIL) == null ? ""
				: command.get(ISocketCommand.UNTIL).toString();
		final String simulationStatusFlag = command.get("simulation_status") == null ? "status" : "simulation_status";
		return new ServerLoadRequest(model, experiment, params, parseSeed(command), until,
				new GamaServerExperimentConfiguration(socket, experiment, flag(command, "console", true),
						flag(command, simulationStatusFlag, true), flag(command, "platform_status", false),
						flag(command, "dialog", false), flag(command, "runtime", true)));
	}

	/**
	 * Experiments of a model imported with an alias belong to an independent micro-model and cannot be run from the
	 * importing model. This method redirects a request for such an experiment, designated either as
	 * {@code alias.experiment} or, when it is unambiguous, as {@code experiment}, to the imported file.
	 *
	 * @param importer
	 *            the description of the compiled model designated by this request
	 * @return a request for the imported file, or null if the experiment is not declared in an aliased import
	 */
	public ServerLoadRequest inAliasedImport(final IModelDescription importer) {
		if (importer == null || importer.hasExperiment(experiment)) return null;
		final int dot = experiment.indexOf('.');
		if (dot > 0) {
			final IModelDescription micro = importer.getMicroModel(experiment.substring(0, dot));
			final String name = experiment.substring(dot + 1);
			if (micro != null && micro.hasExperiment(name)) return redirectedTo(micro, name);
		}
		final IModelDescription[] found = new IModelDescription[1];
		final boolean unique = importer.visitOwnChildren(child -> {
			if (!(child instanceof IModelDescription micro) || !micro.isMicroModel()
					|| !micro.hasExperiment(experiment))
				return true;
			if (found[0] != null) return false;
			found[0] = micro;
			return true;
		});
		return !unique || found[0] == null ? null : redirectedTo(found[0], experiment);
	}

	private ServerLoadRequest redirectedTo(final IModelDescription micro, final String name) {
		final String path = micro.getMicroModelFilePath();
		if (path == null || path.isBlank()) return null;
		return new ServerLoadRequest(new File(path).getAbsoluteFile(), name, parameters, seed, until,
				configuration.withExpId(name));
	}

	/** An omitted seed uses GAML's zero seed to request a new draw from the engine. */
	static double parseSeed(final Map<String, Object> command) {
		final Object value = command.get(IKeyword.SEED);
		if (value != null) {
			try {
				final double seed = Double.parseDouble(value.toString());
				if (Double.isFinite(seed)) return seed;
			} catch (NumberFormatException ignored) {
				// Report malformed values through the same protocol as other request fields.
			}
			throw invalid(MessageType.MalformedRequest, "'seed' must be a finite number", command);
		}
		return 0d;
	}

	/** Accepts the legacy array representation and the compact name-to-value object representation. */
	public static IList<?> parseParameters(final Object parameters, final Map<String, Object> command) {
		if (parameters == null) return null;
		final IList<?> params;
		if (parameters instanceof IList<?> list) {
			params = list;
		} else if (parameters instanceof Map<?, ?> values) {
			final IList<Object> normalized = GamaListFactory.create(Types.MAP);
			for (final var entry : values.entrySet()) {
				if (!(entry.getKey() instanceof String name) || entry.getValue() == null)
					throw invalid(MessageType.MalformedRequest,
							"'parameters' must map parameter names to non-null values", command);
				normalized.add(GamaMapFactory.wrap(Map.of("name", name, "value", entry.getValue())));
			}
			params = normalized;
		} else {
			throw invalid(MessageType.MalformedRequest,
					"'parameters' must be an array of parameter objects or an object mapping parameter names to values",
					command);
		}
		final CommandResponse error = CommandExecutor.checkLoadParameters(params, command);
		if (error != null) throw new CommandException(error);
		return params;
	}

	private static boolean flag(final Map<String, Object> command, final String name, final boolean defaultValue) {
		final Object value = command.get(name);
		return value == null ? defaultValue : Boolean.parseBoolean(value.toString());
	}

	private static CommandException invalid(final MessageType type, final String message,
			final Map<String, Object> command) {
		return new CommandException(new CommandResponse(type, message, command, false));
	}
}
