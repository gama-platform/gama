/*******************************************************************************************************
 *
 * AbstractDefinition.java, in gama.core, is part of the source code of the GAMA modeling and simulation platform
 * .
 *
 * (c) 2007-2024 UMI 209 UMMISCO IRD/SU & Partners (IRIT, MIAT, TLU, CTU)
 *
 * Visit https://github.com/gama-platform/gama for license information and contacts.
 *
 ********************************************************************************************************/
package gama.core.outputs.layers.properties;

import gama.annotations.constants.IKeyword;
import gama.api.gaml.symbols.ISymbol;
import gama.api.gaml.types.Types;
import gama.api.runtime.scope.IScope;
import gama.api.utils.AttributeHolder;

/**
 * The Class AbstractDefinition.
 */
public abstract class AbstractDefinition extends AttributeHolder {

	/** The dynamic. */
	Attribute<Boolean> dynamic;

	/** The initialized. */
	boolean initialized;

	/**
	 * Instantiates a new abstract definition.
	 *
	 * @param symbol
	 *            the symbol
	 */
	public AbstractDefinition(final ISymbol symbol) {
		super(symbol);
		dynamic = create(IKeyword.DYNAMIC, Types.BOOL, getDefaultDynamicValue());
	}

	/**
	 * Gets the default dynamic value.
	 *
	 * @return the default dynamic value
	 */
	protected abstract boolean getDefaultDynamicValue();

	/**
	 * Checks if is dynamic.
	 *
	 * @return the boolean
	 */
	public Boolean isDynamic() { return dynamic.get(); }

	/**
	 * Inits the.
	 *
	 * @param scope
	 *            the scope
	 */
	public final void init(final IScope scope) {
		super.refresh(scope);
	}

	@Override
	public final void refresh(final IScope scope) {
		dynamic.refresh(IKeyword.DYNAMIC, scope);
		if (shouldRefresh()) {
			super.refresh(scope);
			this.update(scope);
			initialized = true;
		} else {
			refreshAlways(scope);
		}
	}

	/**
	 * Hook invoked on refresh even when the definition is not dynamic (e.g. optical camera facets like exposure or
	 * depth of field that should react to sliders without locking interactive mouse navigation).
	 */
	protected void refreshAlways(final IScope scope) {}

	/**
	 * Update.
	 *
	 * @param scope
	 *            the scope
	 */
	protected abstract void update(IScope scope);

	/**
	 * Should refresh.
	 *
	 * @return true, if successful
	 */
	protected boolean shouldRefresh() {
		return isDynamic() || !initialized;
	}

	/** Returns the raw GAML facet expression on the backing statement, or {@code null} if unavailable. */
	public gama.api.gaml.expressions.IExpression<?> getFacetExpr(final String key) {
		return symbol != null ? symbol.getFacet(key) : null;
	}

	/**
	 * Reset.
	 */
	protected abstract void reset();

}
