/*******************************************************************************************************
 *
 * FloatAttributeKey.java, in gama.api, is part of the source code of the GAMA modeling and simulation platform
 * (v.2025-03).
 *
 * (c) 2007-2026 UMI 209 UMMISCO IRD/SU & Partners (IRIT, MIAT, ESPACE-DEV, CTU)
 *
 * Visit https://github.com/gama-platform/gama for license information and contacts.
 *
 ********************************************************************************************************/
package gama.api.kernel.object;

/**
 * An {@link AttributeKey} for a GAML {@code float} attribute, stored as a primitive {@code double} slot. Read and
 * write it with {@link IObject#getFloat(FloatAttributeKey)} and {@link IObject#setFloat(FloatAttributeKey, double)}.
 */
public final class FloatAttributeKey extends AttributeKey<Double> {

	/**
	 * Creates a visible key.
	 *
	 * @param name
	 *            the name of the GAML attribute it stores
	 */
	public FloatAttributeKey(final String name) {
		super(name, false);
	}

	/**
	 * Creates a key.
	 *
	 * @param name
	 *            the name of the attribute it stores
	 * @param hidden
	 *            whether it is internal storage, not declared in GAML
	 */
	public FloatAttributeKey(final String name, final boolean hidden) {
		super(name, hidden);
	}

	@Override
	public byte getSlotKind() { return AttributeLayout.SLOT_DOUBLE; }
}
