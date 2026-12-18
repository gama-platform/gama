/*******************************************************************************************************
 *
 * TempVariableExpression.java, in gama.core, is part of the source code of the GAMA modeling and simulation
 * platform .
 *
 * (c) 2007-2024 UMI 209 UMMISCO IRD/SU & Partners (IRIT, MIAT, TLU, CTU)
 *
 * Visit https://github.com/gama-platform/gama for license information and contacts.
 *
 ********************************************************************************************************/
package gaml.compiler.expressions;

import gama.api.compilation.descriptions.IDescription;
import gama.api.compilation.documentation.GamlConstantDocumentation;
import gama.api.compilation.documentation.IGamlDocumentation;
import gama.api.exceptions.GamaRuntimeException;
import gama.api.gaml.GAML;
import gama.api.gaml.expressions.IExpression;
import gama.api.gaml.types.IType;
import gama.api.gaml.types.Types;
import gama.api.runtime.scope.IScope;

/**
 * The Class TempVariableExpression.
 */
public class TempVariableExpression extends VariableExpression<Object> {

	/** Cached type id to fast-path exact runtime matches in {@link #setVal}. */
	private final int typeId;

	/**
	 * Instantiates a new temp variable expression.
	 *
	 * @param n
	 *            the n
	 * @param type
	 *            the type
	 * @param definitionDescription
	 *            the definition description
	 */
	public TempVariableExpression(final String n, final IType<?> type, final IDescription definitionDescription) {
		super(n, type, false, definitionDescription);
		this.typeId = type == null ? IType.NONE : type.id();
	}

	@Override
	public Category getCategory() { return Category.TEMP; }

	@Override
	public Object _value(final IScope scope) {
		return scope.getVarValue(name);
	}

	@Override
	public void setVal(final IScope scope, final Object v, final boolean create) throws GamaRuntimeException {
		final Object val;
		if (v != null && (typeId == IType.INT && v instanceof Integer
				|| typeId == IType.FLOAT && v instanceof Double
				|| typeId == IType.STRING && v instanceof String
				|| typeId == IType.BOOL && v instanceof Boolean)) {
			val = v;
		} else {
			val = type == Types.NO_TYPE ? v : type.cast(scope, v, null, false);
		}
		if (create) {
			scope.addVarWithValue(name, val);
		} else {
			scope.setVarValue(name, val);
		}
	}

	@Override
	public String getTitle() { return "temporary variable " + getName() + " of type " + getGamlType().getName(); }

	/**
	 * @see gama.api.gaml.expressions.IExpression#getDocumentation()
	 */
	@Override
	public IGamlDocumentation getDocumentation() {
		final IDescription desc = getDefinitionDescription();
		return new GamlConstantDocumentation("temporary variable " + getName() + " of type " + getGamlType().getName()
				+ (desc == null ? "<br>Built In" : "<br>Defined in " + desc.getTitle()));
	}

	@Override
	public IExpression<?> resolveAgainst(final IScope scope) {
		return GAML.getExpressionFactory().createConst(value(scope), type, name);
	}
}
