/*******************************************************************************************************
 *
 * RestoreStatement.java, in gama.serialize, is part of the source code of the GAMA modeling and simulation
 * platform .
 *
 * (c) 2007-2024 UMI 209 UMMISCO IRD/SU & Partners (IRIT, MIAT, TLU, CTU)
 *
 * Visit https://github.com/gama-platform/gama for license information and contacts.
 *
 ********************************************************************************************************/
package gama.extension.serialize.gaml;

import static gama.annotations.constants.IKeyword.FROM;
import static gama.annotations.constants.IKeyword.RESTORE;
import static gama.annotations.constants.IKeyword.TARGET;
import static gama.annotations.support.ISymbolKind.SEQUENCE_STATEMENT;

import gama.annotations.doc;
import gama.annotations.facet;
import gama.annotations.facets;
import gama.annotations.inside;
import gama.annotations.symbol;
import gama.annotations.constants.IKeyword;
import gama.annotations.support.IConcept;
import gama.annotations.support.ISymbolKind;
import gama.api.compilation.descriptions.IDescription;
import gama.api.exceptions.GamaRuntimeException;
import gama.api.gaml.expressions.IExpression;
import gama.api.gaml.statements.AbstractStatement;
import gama.api.gaml.types.Cast;
import gama.api.gaml.types.IType;
import gama.api.kernel.agent.IAgent;
import gama.api.kernel.serialization.BinarySerialisation;
import gama.api.runtime.scope.IScope;
import gama.api.types.file.IGamaFile;

/**
 * This command is used to restore agents from a file or a string in which they have been saved/serialized
 */

/**
 * The Class CreateStatement.
 *
 * @author Alexis Drogoul (alexis.drogoul@ird.fr)
 * @date 8 août 2023
 */
@symbol (
		name = IKeyword.RESTORE,
		kind = ISymbolKind.SINGLE_STATEMENT,
		with_sequence = false,
		with_args = false,
		breakable = false,
		concept = { IConcept.SPECIES, IConcept.SERIALIZE },
		remote_context = false)
@inside (
		kinds = { ISymbolKind.BEHAVIOR, SEQUENCE_STATEMENT })
@facets (
		value = { @facet (
				name = TARGET,
				type = { IType.AGENT },
				optional = false,
				doc = @doc ("The agent to restore. Its attributes will be replaced by the ones stored in the file or string. No verification is done regarding the compatibility ")),
				@facet (
						name = FROM,
						type = { IType.STRING, IType.FILE },
						optional = false,
						doc = @doc ("The file or the string from which to restore the agent")) },
		omissible = IKeyword.TARGET)
@doc ("Allows to restore any agent that has been previously serialised or saved to a file, e.g. `string s <- serialize(a);` ...  `restore a from: s;`"
	+ " or `save simulation to: 'sim.gsim' format: 'binary';` ... `restore simulation from: file('sim.gsim');`")
public class RestoreStatement extends AbstractStatement {

	/** The header. */
	private final IExpression<?> from, target;

	/**
	 * Instantiates a new statement.
	 *
	 * @param desc
	 *            the desc
	 */
	public RestoreStatement(final IDescription desc) {
		super(desc);
		from = getFacet(FROM);
		target = getFacet(TARGET);
		setName(RESTORE);
	}

	/**
	 * Private execute in.
	 *
	 * @param scope
	 *            the scope
	 * @return the i list<? extends I agent>
	 * @throws GamaRuntimeException
	 *             the gama runtime exception
	 */
	@Override
	public IAgent privateExecuteIn(final IScope scope) throws GamaRuntimeException {
		IAgent agent = Cast.asAgent(scope, target.value(scope));
		if (agent == null) return null;
		if (from == null) return agent;
		Object source = from.value(scope);
		if (source instanceof String string) {
			BinarySerialisation.restoreFromString(agent, string);
		} else if (source instanceof IGamaFile file) {
			BinarySerialisation.restoreFromFile(agent, file.getPath(scope));
		}
		return agent;
	}

}