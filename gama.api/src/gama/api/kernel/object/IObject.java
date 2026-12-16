/*******************************************************************************************************
 *
 * IObject.java, in gama.api, is part of the source code of the GAMA modeling and simulation platform (v.2025-03).
 *
 * (c) 2007-2026 UMI 209 UMMISCO IRD/SU & Partners (IRIT, MIAT, ESPACE-DEV, CTU)
 *
 * Visit https://github.com/gama-platform/gama for license information and contacts.
 *
 ********************************************************************************************************/
package gama.api.kernel.object;

import java.util.Map;
import gama.api.compilation.IVarAndActionSupport;
import gama.api.exceptions.GamaRuntimeException;
import gama.api.gaml.types.IType;
import gama.api.kernel.simulation.ISimulationAgent;
import gama.api.runtime.scope.IScope;
import gama.api.types.list.IList;
import gama.api.types.map.IMap;
import gama.api.types.misc.IContainer;
import gama.api.types.misc.IValue;
import gama.api.utils.interfaces.IAttributed;

/**
 *
 */
public interface IObject extends IAttributed, IContainer.ToGet<String, Object>, IVarAndActionSupport, IValue {

	/**
	 * Initializes GAML attributes after the Java constructor and field initializers have completed.
	 */
	default void initializeAttributes(final IScope scope, final Map<String, Object> values) {
		if (values != null && !values.isEmpty()) { getAttributes(true).putAll(values); }
		for (final var variable : getSpecies().getVars()) {
			variable.initializeWith(scope, this, values == null ? null : values.get(variable.getName()),
					values != null && values.containsKey(variable.getName()));
		}
	}

	/** Binds the model owner before initializing even custom Java-backed objects. */
	default void initializeAttributesWithOwner(final IScope scope, final Map<String, Object> values) {
		ObjectModelOwners.bind(this, scope);
		initializeAttributes(scope, values);
	}

	/**
	 * Gets the species.
	 *
	 * @return the species
	 */
	IClass getSpecies();

	/** The simulation in which this object was created, if any. */
	default ISimulationAgent getModelOwner() { return ObjectModelOwners.get(this); }

	/**
	 * Gets the species name.
	 *
	 * @return the species name
	 */
	default String getSpeciesName() { return getSpecies().getName(); }

	/**
	 * Gets the gaml type. This is the type supported by the species/class of this object. Not the type of the
	 * species/class used as a variable (i.e. typically a list<type supported>)
	 *
	 * @return the gaml type
	 */
	@Override
	default IType<?> getGamlType() { return getSpecies().getDescription().getGamlType(); }

	/**
	 * Gets the direct var value.
	 *
	 * @param scope
	 *            the scope
	 * @param s
	 *            the s
	 * @return the direct var value
	 * @throws GamaRuntimeException
	 *             the gama runtime exception
	 */
	Object getDirectVarValue(IScope scope, String s) throws GamaRuntimeException;

	/**
	 * Sets the direct var value.
	 *
	 * @param scope
	 *            the scope
	 * @param s
	 *            the s
	 * @param v
	 *            the v
	 * @throws GamaRuntimeException
	 *             the gama runtime exception
	 */
	void setDirectVarValue(IScope scope, String s, Object v) throws GamaRuntimeException;

	/**
	 * Checks if is instance of.
	 *
	 * @param s
	 *            the s
	 * @param direct
	 *            the direct
	 * @return true, if is instance of
	 */
	<T extends IClass> boolean isInstanceOf(final T s, boolean direct);

	/**
	 * Gets the from indices list.
	 *
	 * @param scope
	 *            the scope
	 * @param indices
	 *            the indices
	 * @return the from indices list
	 * @throws GamaRuntimeException
	 *             the gama runtime exception
	 */
	@Override
	default Object getFromIndicesList(final IScope scope, final IList<String> indices) throws GamaRuntimeException {
		if (indices == null || indices.isEmpty()) return null;
		String key = indices.getFirst();
		return get(scope, key);
	}

	/**
	 * Returns the slotted storage layout of this object, or {@link AttributeLayout#EMPTY} when all its attributes
	 * are kept in its attribute map. The slot accessors below are only valid for slots of this layout, with their
	 * own kind; generic code should use {@link #getAttribute(String)} and the attribute map, which merge slots and
	 * overflow transparently. See {@link AttributeLayout} for the storage model.
	 */
	default AttributeLayout getAttributeLayout() { return AttributeLayout.EMPTY; }

	/** Returns true when this object stores declared attributes in typed slot arrays. */
	default boolean hasSlottedStorage() { return false; }

	/** Returns true when the slot identified by {@code bitIndex} holds an initialized value. */
	default boolean isSlotInitialized(final int bitIndex) { return false; }

	/** Reads a primitive {@code int} attribute slot by typed index. */
	default int getIntSlot(final int index) { throw new UnsupportedOperationException(); }

	/** Writes a primitive {@code int} attribute slot and marks {@code bitIndex} initialized. */
	default void setIntSlot(final int index, final int bitIndex, final int value) {
		throw new UnsupportedOperationException();
	}

	/** Reads a primitive {@code double} attribute slot by typed index. */
	default double getDoubleSlot(final int index) { throw new UnsupportedOperationException(); }

	/** Writes a primitive {@code double} attribute slot and marks {@code bitIndex} initialized. */
	default void setDoubleSlot(final int index, final int bitIndex, final double value) {
		throw new UnsupportedOperationException();
	}

	/** Reads a primitive {@code boolean} attribute slot by typed index. */
	default boolean getBoolSlot(final int index) { throw new UnsupportedOperationException(); }

	/** Writes a primitive {@code boolean} attribute slot and marks {@code bitIndex} initialized. */
	default void setBoolSlot(final int index, final int bitIndex, final boolean value) {
		throw new UnsupportedOperationException();
	}

	/** Reads an object attribute slot by typed index. */
	default Object getObjSlot(final int index) { throw new UnsupportedOperationException(); }

	/** Writes an object attribute slot and marks {@code bitIndex} initialized. */
	default void setObjSlot(final int index, final int bitIndex, final Object value) {
		throw new UnsupportedOperationException();
	}

	/** Reads a slotted attribute boxed as {@link Object}. */
	default Object getSlotBoxed(final AttributeLayout.Slot slot) {
		return switch (slot.kind()) {
			case AttributeLayout.SLOT_INT -> getIntSlot(slot.typedIndex());
			case AttributeLayout.SLOT_DOUBLE -> getDoubleSlot(slot.typedIndex());
			case AttributeLayout.SLOT_BOOL -> getBoolSlot(slot.typedIndex());
			default -> getObjSlot(slot.typedIndex());
		};
	}

	/** Clears an initialized slot (used by map view removals/clear). */
	default void clearSlot(final AttributeLayout.Slot slot) { throw new UnsupportedOperationException(); }

	/** Returns the overflow attribute map backing undeclared/dynamic attributes on slotted objects. */
	default IMap<String, Object> getOverflowAttributes(final boolean createIfNeeded) {
		return getAttributes(createIfNeeded);
	}
}