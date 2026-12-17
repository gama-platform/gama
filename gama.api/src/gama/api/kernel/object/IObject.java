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
import gama.api.gaml.symbols.IVariable;
import gama.api.gaml.types.IType;
import gama.api.kernel.simulation.ISimulationAgent;
import gama.api.runtime.scope.IScope;
import gama.api.types.list.IList;
import gama.api.types.map.IMap;
import gama.api.types.misc.IContainer;
import gama.api.types.misc.IValue;
import gama.api.utils.interfaces.IAttributed;

/**
 * An instance of a GAML species or class: an agent or an object.
 *
 * <h2>Accessing attributes from Java</h2>
 * <p>
 * The scoped methods of {@link IAttributed} ({@link #getAttribute(IScope, String)},
 * {@link #setAttribute(IScope, String, Object)}, {@link #hasAttribute(IScope, String)} and the typed
 * {@code getFloat}/{@code setFloat}, {@code getInt}/{@code setInt}, {@code getBool}/{@code setBool}) mean exactly what
 * {@code obj.name} means in GAML. For a declared attribute, reading calls its Java getter or computes its
 * {@code function:}; writing converts the value to the declared type and goes through its Java setter,
 * {@code min:}/{@code max:}/{@code among:} constraints, {@code on_change:} and Java listeners. A constant attribute
 * cannot be written. An undeclared attribute is read and written in the attribute map. There is no fallback to the
 * host of the object.
 * </p>
 * <p>
 * <b>Accessors.</b> The Java getter or setter of an attribute uses the same methods to reach the value it manages:
 * while one of the accessors of attribute {@code x} runs for an object (on the current thread), a scoped access to
 * {@code x} on that same object reads or writes its backing storage directly, instead of calling the accessor again.
 * A setter can thus read the old value and store the new one with {@code getAttribute(scope, "x")} and
 * {@code setAttribute(scope, "x", v)}, and a getter can initialize a value lazily. Within its own accessor,
 * {@code hasAttribute(scope, "x")} tells whether a value is stored. Accesses to other attributes keep their GAML
 * semantics.
 * </p>
 * <p>
 * <b>Storage.</b> Each species or class resolves a name to its declared variable once, so a Java access by name costs
 * one hash lookup. Plain stored attributes live in typed slots (see {@link AttributeLayout}); writable attributes
 * with a setter provided by a skill or an architecture also get a slot as backing storage, and internal state of
 * skills is declared as variables with reserved {@code %%name%%} names and {@code internal = true}
 * (see {@link gama.api.utils.interfaces.IAttributed}). Typed accessors avoid boxing on primitive slots.
 * Compiled GAML keeps the resolved variable. The slot accessors of this interface are internal to the platform and
 * the bytecode compiler.
 * </p>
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

	/** Returns the declared variable of this object called {@code name}, or null. */
	private IVariable declaredVariable(final String name) {
		final IClass species = getSpecies();
		return species == null ? null : species.getVar(name);
	}

	@Override
	@SuppressWarnings ("deprecation")
	default Object getAttribute(final IScope scope, final String name) {
		final IVariable var = declaredVariable(name);
		return var != null ? var.value(scope, this) : getAttribute(name);
	}

	@Override
	@SuppressWarnings ("deprecation")
	default void setAttribute(final IScope scope, final String name, final Object value) {
		final IVariable var = declaredVariable(name);
		if (var != null) {
			var.setVal(scope, this, value);
		} else {
			setAttribute(name, value);
		}
	}

	@Override
	@SuppressWarnings ("deprecation")
	default boolean hasAttribute(final IScope scope, final String name) {
		final IVariable var = declaredVariable(name);
		return var != null ? var.isPresentIn(scope, this) : hasAttribute(name);
	}

	@Override
	default double getFloat(final IScope scope, final String name) {
		final IVariable var = declaredVariable(name);
		return var != null ? var.floatValue(scope, this) : IAttributed.super.getFloat(scope, name);
	}

	@Override
	default int getInt(final IScope scope, final String name) {
		final IVariable var = declaredVariable(name);
		return var != null ? var.intValue(scope, this) : IAttributed.super.getInt(scope, name);
	}

	@Override
	default boolean getBool(final IScope scope, final String name) {
		final IVariable var = declaredVariable(name);
		return var != null ? var.boolValue(scope, this) : IAttributed.super.getBool(scope, name);
	}

	@Override
	default void setFloat(final IScope scope, final String name, final double value) {
		final IVariable var = declaredVariable(name);
		if (var != null) {
			var.setFloatVal(scope, this, value);
		} else {
			setAttribute(scope, name, value);
		}
	}

	@Override
	default void setInt(final IScope scope, final String name, final int value) {
		final IVariable var = declaredVariable(name);
		if (var != null) {
			var.setIntVal(scope, this, value);
		} else {
			setAttribute(scope, name, value);
		}
	}

	@Override
	default void setBool(final IScope scope, final String name, final boolean value) {
		final IVariable var = declaredVariable(name);
		if (var != null) {
			var.setBoolVal(scope, this, value);
		} else {
			setAttribute(scope, name, value);
		}
	}

	/**
	 * Gets the direct var value.
	 *
	 * @deprecated use {@link #getAttribute(IScope, String)}, which has the semantics of GAML. Unlike it, the
	 *             implementation of agents falls back to the host when the name is not declared.
	 * @param scope
	 *            the scope
	 * @param s
	 *            the s
	 * @return the direct var value
	 * @throws GamaRuntimeException
	 *             the gama runtime exception
	 */
	@Deprecated
	Object getDirectVarValue(IScope scope, String s) throws GamaRuntimeException;

	/**
	 * Sets the direct var value.
	 *
	 * @deprecated use {@link #setAttribute(IScope, String, Object)}, which has the semantics of GAML. Unlike it, the
	 *             implementation of agents falls back to the host when the name is not declared.
	 * @param scope
	 *            the scope
	 * @param s
	 *            the s
	 * @param v
	 *            the v
	 * @throws GamaRuntimeException
	 *             the gama runtime exception
	 */
	@Deprecated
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
		// GAML obj[key] does not see internal %%name%% state (see IAttributed.isInternalName)
		if (IAttributed.isInternalName(key)) return null;
		return get(scope, key);
	}

	/**
	 * The attribute map as seen from GAML ({@code obj as map}, {@code put/add/remove ... in: obj}): a live view of
	 * {@link #getAttributes(boolean)} without the internal {@code %%name%%} entries, which cannot be written through it
	 * (see {@link PublicAttributesMap}). Java code uses the scoped attribute methods or the bulk operations instead.
	 *
	 * @return the live public view, created if needed
	 */
	default IMap<String, Object> getPublicAttributes() {
		final IMap<String, Object> raw = getAttributes(true);
		return raw == null ? null
				: gama.api.types.map.GamaMapFactory.wrap(gama.api.gaml.types.Types.STRING,
						gama.api.gaml.types.Types.NO_TYPE, new PublicAttributesMap(raw));
	}

	// -------------------------------------------------------------------------
	// Slotted storage. Internal to the platform (attribute declarations, layouts, the attribute map view) and to the
	// bytecode compiler: other code uses the scoped attribute methods.
	// -------------------------------------------------------------------------

	/**
	 * Internal. Returns the slotted storage layout of this object, or {@link AttributeLayout#EMPTY} when all its
	 * attributes are kept in its attribute map. The slot accessors below are only valid for slots of this layout, with
	 * their own kind. See {@link AttributeLayout} for the storage model.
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
		return getSlotBoxed(slot.kind(), slot.typedIndex());
	}

	/** Reads the slot of kind {@code kind} at {@code typedIndex}, boxed as {@link Object}. */
	default Object getSlotBoxed(final byte kind, final int typedIndex) {
		return switch (kind) {
			case AttributeLayout.SLOT_INT -> getIntSlot(typedIndex);
			case AttributeLayout.SLOT_DOUBLE -> getDoubleSlot(typedIndex);
			case AttributeLayout.SLOT_BOOL -> getBoolSlot(typedIndex);
			default -> getObjSlot(typedIndex);
		};
	}

	/** Clears an initialized slot (used by map view removals/clear). */
	default void clearSlot(final AttributeLayout.Slot slot) { throw new UnsupportedOperationException(); }

	/** Internal. Returns the overflow attribute map backing undeclared/dynamic attributes on slotted objects. */
	default IMap<String, Object> getOverflowAttributes(final boolean createIfNeeded) {
		return getAttributes(createIfNeeded);
	}
}