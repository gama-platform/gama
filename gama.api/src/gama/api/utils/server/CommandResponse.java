/*******************************************************************************************************
 *
 * CommandResponse.java, in gama.api, is part of the source code of the GAMA modeling and simulation platform
 * (v.2025-03).
 *
 * (c) 2007-2026 UMI 209 UMMISCO IRD/SU & Partners (IRIT, MIAT, ESPACE-DEV, CTU)
 *
 * Visit https://github.com/gama-platform/gama for license information and contacts.
 *
 ********************************************************************************************************/
package gama.api.utils.server;

import java.util.HashMap;
import java.util.Map;

import gama.annotations.constants.IKeyword;
import gama.api.utils.json.IJson;
import gama.api.utils.json.IJsonValue;

/**
 * The Class CommandResponse.
 *
 * @author Alexis Drogoul (alexis.drogoul@ird.fr)
 * @date 15 oct. 2023
 */
public class CommandResponse extends GamaServerMessage {

	/** The command parameters. */
	private final Map<String, Object> commandParameters;

	/** The is json. */
	private final boolean isJson;

	/**
	 * Instantiates a new command response.
	 *
	 * @author Alexis Drogoul (alexis.drogoul@ird.fr)
	 * @param t
	 *            the t
	 * @param content
	 *            the content
	 * @param parameters
	 *            the parameters
	 * @param isJSON
	 *            the is JSON
	 * @date 15 oct. 2023
	 */
	public CommandResponse(final MessageType t, final Object content, final Map<String, Object> parameters,
			final boolean isJSON) {
		this(t, content, parameters, isJSON, null);
	}

	/**
	 * Instantiates a new command response linked to an experiment.
	 *
	 * @param t
	 *            the type of the response
	 * @param content
	 *            the content
	 * @param parameters
	 *            the parameters of the command, echoed in the response
	 * @param isJSON
	 *            whether the content is a JSON string
	 * @param expId
	 *            the experiment identifier added to the response, or null
	 */
	public CommandResponse(final MessageType t, final Object content, final Map<String, Object> parameters,
			final boolean isJSON, final String expId) {
		super(t, content, expId);
		this.commandParameters = parameters;
		this.isJson = isJSON;
	}

	@Override
	public IJsonValue serializeToJson(final IJson json) {
		var params = new HashMap<>(commandParameters);
		params.remove("server");
		final var o = json.object(IKeyword.TYPE, type, "content", isJson ? json.parse((String) content) : content,
				"command", params);
		if (exp_id != null) { o.add(ISocketCommand.EXP_ID, exp_id); }
		return o;
	}

}
