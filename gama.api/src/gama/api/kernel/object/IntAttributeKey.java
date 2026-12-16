/*******************************************************************************************************
 *
 * IntAttributeKey.java, in gama.api, is part of the source code of the GAMA modeling and simulation platform
 * (v.2025-03).
 *
 * (c) 2007-2026 UMI 209 UMMISCO IRD/SU & Partners (IRIT, MIAT, ESPACE-DEV, CTU)
 *
 * Visit https://github.com/gama-platform/gama for license information and contacts.
 *
 ********************************************************************************************************/
package gama.api.kernel.object;

/**
 * An {@link AttributeKey} for a GAML {@code int} attribute, stored as a primitive {@code int} slot. Read and
 * write it with {@link IObject#getInt(IntAttributeKey)} and {@link IObject#setInt(IntAttributeKey, int)}.
 */
public final class IntAttributeKey extends AttributeKey<Integer> {

	/**
	 * Creates a visible key.
	 *
	 * @param name
	 *            the name of the GAML attribute it stores
	 */
	public IntAttributeKey(final String name) {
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
	public IntAttributeKey(final String name, final boolean hidden) {
		super(name, hidden);
	}

	@Override
	public byte getSlotKind() { return AttributeLayout.SLOT_INT; }
}
