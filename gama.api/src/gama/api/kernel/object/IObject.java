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

	// -------------------------------------------------------------------------
	// Typed attribute keys (see AttributeKey). Each access is an array lookup in the layout; when the layout has no
	// slot for the key, or the slot holds no value, it behaves exactly like the access by name.
	// -------------------------------------------------------------------------

	/**
	 * Returns whether the attribute stored by {@code key} has a value, like {@link #hasAttribute(String)}.
	 *
	 * @param key
	 *            the key
	 * @return true if it has a value
	 */
	default boolean hasAttribute(final AttributeKey<?> key) {
		final AttributeLayout.Slot s = getAttributeLayout().slotFor(key);
		if (s != null && isSlotInitialized(s.bitIndex())) return true;
		return hasAttribute(key.getName());
	}

	/**
	 * Returns the value stored by {@code key}, like {@link #getAttribute(String)}: null when it has none. Primitive
	 * values are boxed; prefer the typed getters on hot paths.
	 *
	 * @param <T>
	 *            the type of the values
	 * @param key
	 *            the key
	 * @return the value or null
	 */
	@SuppressWarnings ("unchecked")
	default <T> T getAttribute(final AttributeKey<T> key) {
		final AttributeLayout.Slot s = getAttributeLayout().slotFor(key);
		if (s != null && isSlotInitialized(s.bitIndex())) return (T) getSlotBoxed(s);
		return (T) getAttribute(key.getName());
	}

	/**
	 * Stores {@code value} for {@code key}, like {@link #setAttribute(String, Object)}: a value of the slot's exact type
	 * is written to the slot, anything else (including null for a primitive key) takes the name path.
	 *
	 * @param <T>
	 *            the type of the values
	 * @param key
	 *            the key
	 * @param value
	 *            the value
	 */
	default <T> void setAttribute(final AttributeKey<T> key, final T value) {
		final AttributeLayout.Slot s = getAttributeLayout().slotFor(key);
		if (s != null) {
			switch (s.kind()) {
				case AttributeLayout.SLOT_DOUBLE -> {
					if (value instanceof Double d) {
						setDoubleSlot(s.typedIndex(), s.bitIndex(), d);
						return;
					}
				}
				case AttributeLayout.SLOT_INT -> {
					if (value instanceof Integer i) {
						setIntSlot(s.typedIndex(), s.bitIndex(), i);
						return;
					}
				}
				case AttributeLayout.SLOT_BOOL -> {
					if (value instanceof Boolean b) {
						setBoolSlot(s.typedIndex(), s.bitIndex(), b);
						return;
					}
				}
				default -> {
					setObjSlot(s.typedIndex(), s.bitIndex(), value);
					return;
				}
			}
		}
		setAttribute(key.getName(), value);
	}

	/**
	 * Returns the {@code float} stored by {@code key}, or 0.0 when it has no numeric value.
	 *
	 * @param key
	 *            the key
	 * @return the value
	 */
	default double getFloat(final FloatAttributeKey key) {
		final AttributeLayout.Slot s = getAttributeLayout().slotFor(key);
		if (s != null && isSlotInitialized(s.bitIndex())) return getDoubleSlot(s.typedIndex());
		return getAttribute(key.getName()) instanceof Number n ? n.doubleValue() : 0d;
	}

	/**
	 * Stores a {@code float} for {@code key}, without boxing when the layout has a slot for it.
	 *
	 * @param key
	 *            the key
	 * @param value
	 *            the value
	 */
	default void setFloat(final FloatAttributeKey key, final double value) {
		final AttributeLayout.Slot s = getAttributeLayout().slotFor(key);
		if (s != null) {
			setDoubleSlot(s.typedIndex(), s.bitIndex(), value);
		} else {
			setAttribute(key.getName(), value);
		}
	}

	/**
	 * Returns the {@code int} stored by {@code key}, or 0 when it has no numeric value.
	 *
	 * @param key
	 *            the key
	 * @return the value
	 */
	default int getInt(final IntAttributeKey key) {
		final AttributeLayout.Slot s = getAttributeLayout().slotFor(key);
		if (s != null && isSlotInitialized(s.bitIndex())) return getIntSlot(s.typedIndex());
		return getAttribute(key.getName()) instanceof Number n ? n.intValue() : 0;
	}

	/**
	 * Stores an {@code int} for {@code key}, without boxing when the layout has a slot for it.
	 *
	 * @param key
	 *            the key
	 * @param value
	 *            the value
	 */
	default void setInt(final IntAttributeKey key, final int value) {
		final AttributeLayout.Slot s = getAttributeLayout().slotFor(key);
		if (s != null) {
			setIntSlot(s.typedIndex(), s.bitIndex(), value);
		} else {
			setAttribute(key.getName(), value);
		}
	}

	/**
	 * Returns the {@code bool} stored by {@code key}, or false when it has no boolean value.
	 *
	 * @param key
	 *            the key
	 * @return the value
	 */
	default boolean getBool(final BoolAttributeKey key) {
		final AttributeLayout.Slot s = getAttributeLayout().slotFor(key);
		if (s != null && isSlotInitialized(s.bitIndex())) return getBoolSlot(s.typedIndex());
		return Boolean.TRUE.equals(getAttribute(key.getName()));
	}

	/**
	 * Stores a {@code bool} for {@code key}, without boxing when the layout has a slot for it.
	 *
	 * @param key
	 *            the key
	 * @param value
	 *            the value
	 */
	default void setBool(final BoolAttributeKey key, final boolean value) {
		final AttributeLayout.Slot s = getAttributeLayout().slotFor(key);
		if (s != null) {
			setBoolSlot(s.typedIndex(), s.bitIndex(), value);
		} else {
			setAttribute(key.getName(), value);
		}
	}

	/** Returns the overflow attribute map backing undeclared/dynamic attributes on slotted objects. */
	default IMap<String, Object> getOverflowAttributes(final boolean createIfNeeded) {
		return getAttributes(createIfNeeded);
	}
}