/*******************************************************************************************************
 *
 * EachExpression.java, in gama.core, is part of the source code of the GAMA modeling and simulation platform
 * (v.2025-03).
 *
 * (c) 2007-2025 UMI 209 UMMISCO IRD/SU & Partners (IRIT, MIAT, ESPACE-DEV, CTU)
 *
 * Visit https://github.com/gama-platform/gama for license information and contacts.
 *
 ********************************************************************************************************/
package gaml.compiler.expressions;

import gama.api.compilation.documentation.GamlConstantDocumentation;
import gama.api.compilation.documentation.IGamlDocumentation;
import gama.api.gaml.expressions.IExpression;
import gama.api.gaml.types.IType;
import gama.api.gaml.types.Types;
import gama.api.kernel.agent.IAgent;
import gama.api.runtime.scope.IScope;
import gama.api.types.geometry.IPoint;

/**
 * The Class EachExpression.
 */
public class EachExpression extends VariableExpression<Object> {

	/** Cached type id and species name to avoid repeated virtual dispatch in tight container iterations. */
	private final int typeId;
	private final String speciesName;

	/**
	 * Instantiates a new each expression.
	 *
	 * @param argName
	 *            the arg name
	 * @param type
	 *            the type
	 */
	public EachExpression(final String argName, final IType<?> type) {
		super(argName, type, true, null);
		this.typeId = type == null ? IType.NONE : type.id();
		this.speciesName = type == null ? null : type.getSpeciesName();
	}

	@Override
	public Category getCategory() { return Category.EACH; }

	@Override
	public Object _value(final IScope scope) {
		// see Issue #return scope.getVarValue(getName());
		// Issue #2521. Extra step to coerce the type of 'each' to what's expected by the expression (problem with ints
		// and floats)
		final Object val = scope.getEach(name);
		if (val == null || type == Types.NO_TYPE) return type.cast(scope, val, null, false);
		// Fast path for exact runtime matches; mismatched types (e.g. int/float) still fall through to type.cast() for #2521.
		if (typeId == IType.INT && val instanceof Integer || typeId == IType.FLOAT && val instanceof Double
				|| typeId == IType.STRING && val instanceof String || typeId == IType.BOOL && val instanceof Boolean
				|| typeId == IType.POINT && val instanceof IPoint || typeId == IType.AGENT && val instanceof IAgent)
			return val;
		if (speciesName != null && val instanceof IAgent a && speciesName.equals(a.getSpeciesName())) return val;
		return type.cast(scope, val, null, false);
	}

	@Override
	public String getTitle() { return "pseudo-variable " + getName() + " of type " + getGamlType().getName(); }

	/**
	 * @see gama.api.gaml.expressions.IExpression#getDocumentation()
	 */
	@Override
	public IGamlDocumentation getDocumentation() {
		if ("@".equals(getName())) {
			return new GamlConstantDocumentation(
					"Represents the accumulated value, of type " + type.getTitle() + ", in the enclosing reduce or scan body");
		}
		return new GamlConstantDocumentation("Represents the current object, of type " + type.getTitle() + ", in the iteration");
	}

	@Override
	public void setVal(final IScope scope, final Object v, final boolean create) {}

	@Override
	public boolean isConst() { return false; }

	@Override
	public boolean isEach() { return true; }

	@Override
	public IExpression<?> resolveAgainst(final IScope scope) {
		return this;
	}

}
