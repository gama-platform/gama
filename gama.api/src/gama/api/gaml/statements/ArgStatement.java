/*******************************************************************************************************
 *
 * ArgStatement.java, in gama.core, is part of the source code of the GAMA modeling and simulation platform (v.2025-03).
 *
 * (c) 2007-2026 UMI 209 UMMISCO IRD/SU & Partners (IRIT, MIAT, ESPACE-DEV, CTU)
 *
 * Visit https://github.com/gama-platform/gama for license information and contacts.
 *
 ********************************************************************************************************/
package gama.api.gaml.statements;

import gama.annotations.doc;
import gama.annotations.example;
import gama.annotations.facet;
import gama.annotations.facets;
import gama.annotations.inside;
import gama.annotations.symbol;
import gama.annotations.usage;
import gama.annotations.constants.IKeyword;
import gama.annotations.support.IConcept;
import gama.annotations.support.ISymbolKind;
import gama.annotations.support.ITypeProvider;
import gama.api.annotations.validator;
import gama.api.compilation.descriptions.IDescription;
import gama.api.compilation.validation.ValidNameValidator;
import gama.api.gaml.types.IType;

/**
 * Internal placeholder representing a formal action argument in GAMA descriptions.
 *
 * <p>The parser converts arguments declared in an action signature into descriptions with this keyword so the
 * compiler can track their names, types, and default values. This placeholder has no runtime behavior and is not a
 * standalone GAML statement.</p>
 *
 * <pre>{@code
 * action move_to(point target, float speed <- 1.0) { ... }
 * do move_to(target: destination);
 * }</pre>
 *
 * @see ActionStatement
 */
@facets (
		value = { @facet (
				name = IKeyword.NAME,
				declares_new_temp = true,
				type = ITypeProvider.INFERRED_TYPE,
				optional = false,
				doc = @doc ("the name of the action argument ")),
				@facet (
						name = IKeyword.TYPE,
						type = IType.TYPE_ID,
						optional = true,
						doc = @doc ("the argument type stored on this internal description")),
				@facet (
						name = IKeyword.OF,
						type = IType.TYPE_ID,
						optional = true,
						doc = @doc ("the content type of a container argument when stored separately in action metadata")),
				@facet (
						name = IKeyword.INDEX,
						type = IType.TYPE_ID,
						optional = true,
						doc = @doc ("the key type of a map argument when stored separately in action metadata")),
				@facet (
						name = IKeyword.OPTIONAL,
						type = IType.BOOL,
						optional = true,
						doc = @doc ("whether action metadata marks the argument as optional")),
				@facet (
						name = IKeyword.VALUE,
						type = IType.NONE,
						optional = true,
						doc = @doc ("the value supplied by a legacy arg sub-statement")),
				@facet (
						name = IKeyword.ID,
						type = IType.BOOL,
						internal = true,
						optional = true,
						doc = @doc ("internal flag for an identifier-style action argument")),
				@facet (
						name = IKeyword.DEFAULT,
						type = { IType.NONE },
						optional = true,
						doc = @doc ("the argument's default value from its signature or action metadata")) },
		omissible = IKeyword.NAME)
@symbol (
		name = IKeyword.ARG,
		kind = ISymbolKind.SINGLE_STATEMENT,
		with_sequence = false,
		unique_name = true,
		internal = true,
		concept = { IConcept.ACTION })
@inside (
		symbols = { IKeyword.ACTION, IKeyword.DO, IKeyword.INVOKE, IKeyword._DOT })
@validator (ValidNameValidator.class)
@doc (
		value = "Internal representation of a formal action argument. Arguments are declared in action signatures; this placeholder carries their metadata and is not a standalone GAML statement.",
		usages = { @usage (
				value = "Declare formal arguments in the action signature. The compiler represents each argument internally:",
				examples = { @example (
						value = "action move_to(point target, float speed <- 1.0) { ... }",
						isExecutable = false),
						@example (
								value = "do move_to(target: destination);",
								isExecutable = false) }) },
		see = { "action", "do" })
public class ArgStatement extends AbstractPlaceHolderStatement {

	/**
	 * Constructs an internal argument description.
	 *
	 * <p>
	 * This placeholder provides argument metadata but executes no runtime code.
	 * </p>
	 *
	 * @param desc
	 *            the argument description containing type and default value information
	 */
	public ArgStatement(final IDescription desc) {
		super(desc);
	}

}
