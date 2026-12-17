/*******************************************************************************************************
 *
 * IAttributed.java, in gama.api, is part of the source code of the GAMA modeling and simulation platform (v.2025-03).
 *
 * (c) 2007-2026 UMI 209 UMMISCO IRD/SU & Partners (IRIT, MIAT, ESPACE-DEV, CTU)
 *
 * Visit https://github.com/gama-platform/gama for license information and contacts.
 *
 ********************************************************************************************************/
package gama.api.utils.interfaces;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;

import gama.api.gaml.types.Cast;
import gama.api.runtime.scope.IScope;
import gama.api.types.map.IMap;

/**
 * Represents objects that are provided with attributes (collection of string-value pairs).
 *
 * <h2>Accessing attributes from Java</h2>
 * <p>
 * There is one way of reading and writing an attribute, whatever the receiver (agent, object, geometry, file...):
 * the scoped methods {@link #getAttribute(IScope, String)}, {@link #setAttribute(IScope, String, Object)},
 * {@link #hasAttribute(IScope, String)} and their typed variants ({@link #getFloat(IScope, String)},
 * {@link #setInt(IScope, String, int)}...). For plain attributed values such as geometries, they access the
 * attribute map, and the scope may be unused. For agents and objects ({@code IObject}), they mean exactly what
 * {@code obj.name} means in GAML: see {@code IObject}.
 * </p>
 * <p>
 * The bulk operations ({@link #getAttributes(boolean)}, {@link #forEachAttribute}, {@link #copyAttributesOf} and
 * {@link #setAttributes}) work on the stored values as a whole, without accessors. They are meant for
 * serialization, migration, copies and inspectors, not for reading or writing individual attributes.
 * </p>
 * <h2>Internal attributes</h2>
 * <p>
 * Per-instance state used only by Java code (FSM current state, mailbox, path indices...) uses names reserved by
 * {@link #isInternalName(String)}: {@code %%name%%}. They are not GAML identifiers, so models can neither declare
 * nor reference them, and they are excluded from inspectors, attribute-name lists, exports and the attribute map
 * seen from GAML ({@code agent as map}, {@code agent[key]}: see {@code IObject.getPublicAttributes()}). They stay accessible
 * through the scoped methods, are slotted like other declared variables, and are kept in the agent snapshots used to
 * rebuild agents (save/restore, capture/release, recorder), so that a restored agent resumes in the same state.
 * </p>
 *
 * @author drogoul
 *
 */
public interface IAttributed {

	/** Prefix and suffix of the reserved names of internal attributes. */
	String INTERNAL_NAME_MARKER = "%%";

	/**
	 * Whether {@code name} is a reserved internal attribute name ({@code %%name%%}): not usable from GAML and hidden
	 * from inspectors, attribute-name lists and exports.
	 *
	 * @param name
	 *            the name of an attribute
	 * @return true if it is an internal name
	 */
	static boolean isInternalName(final String name) {
		return name != null && name.length() > 4 && name.startsWith(INTERNAL_NAME_MARKER)
				&& name.endsWith(INTERNAL_NAME_MARKER);
	}

	/**
	 * Returns a new list with the names of {@code names} that are not internal ({@link #isInternalName(String)}), in
	 * the same order: the attribute names shown to users (inspectors, exports, GAML attribute lists).
	 *
	 * @param names
	 *            attribute names
	 * @return a new, mutable list of the public names
	 */
	static List<String> withoutInternalNames(final Iterable<String> names) {
		final List<String> result = new ArrayList<>();
		for (final String name : names) { if (!isInternalName(name)) { result.add(name); } }
		return result;
	}

	/**
	 * Bulk operation: returns the stored attributes as a map, without accessors (for serialization, migration, copies
	 * and inspectors). To read or write an individual attribute, use the scoped methods instead.
	 *
	 * @author Alexis Drogoul (alexis.drogoul@ird.fr)
	 * @param createIfNeeded
	 *            whether or not to create the attributes map if it is does not exist. If true, the map should be
	 *            created if it is null.
	 * @return a map containing the attributes, an empty map if no attributes are defined or null if no attributes can
	 *         be defined
	 * @date 17 sept. 2023
	 */
	IMap<String, Object> getAttributes(boolean createIfNeeded);

	/**
	 * Returns the value of the attribute {@code name}, or null if it has none. For agents and objects, it is the value
	 * of {@code obj.name} in GAML (Java getter, computed value...).
	 *
	 * @param scope
	 *            the current scope (may be unused by plain attributed values)
	 * @param name
	 *            the name of the attribute
	 * @return the value or null
	 */
	default Object getAttribute(final IScope scope, final String name) {
		return getAttribute(name);
	}

	/**
	 * Sets the value of the attribute {@code name}. For agents and objects, it is the assignment
	 * {@code obj.name <- value} of GAML (type conversion, Java setter, {@code min:}/{@code max:}, {@code on_change:}).
	 *
	 * @param scope
	 *            the current scope (may be unused by plain attributed values)
	 * @param name
	 *            the name of the attribute
	 * @param value
	 *            the value
	 */
	default void setAttribute(final IScope scope, final String name, final Object value) {
		setAttribute(name, value);
	}

	/**
	 * Returns whether the attribute {@code name} exists. For agents and objects, a declared attribute always exists.
	 *
	 * @param scope
	 *            the current scope (may be unused by plain attributed values)
	 * @param name
	 *            the name of the attribute
	 * @return true if it exists
	 */
	default boolean hasAttribute(final IScope scope, final String name) {
		return hasAttribute(name);
	}

	/** Returns the attribute as a {@code float}, 0.0 when it is null. See {@link #getAttribute(IScope, String)}. */
	default double getFloat(final IScope scope, final String name) {
		final Object v = getAttribute(scope, name);
		return v instanceof Number n ? n.doubleValue() : v == null ? 0d : Cast.asFloat(scope, v);
	}

	/** Returns the attribute as an {@code int}, 0 when it is null. See {@link #getAttribute(IScope, String)}. */
	default int getInt(final IScope scope, final String name) {
		final Object v = getAttribute(scope, name);
		return v instanceof Number n ? n.intValue() : v == null ? 0 : Cast.asInt(scope, v);
	}

	/** Returns the attribute as a {@code bool}, false when it is null. See {@link #getAttribute(IScope, String)}. */
	default boolean getBool(final IScope scope, final String name) {
		final Object v = getAttribute(scope, name);
		return v instanceof Boolean b ? b : v != null && Cast.asBool(scope, v);
	}

	/** Sets a {@code float} attribute. See {@link #setAttribute(IScope, String, Object)}. */
	default void setFloat(final IScope scope, final String name, final double value) {
		setAttribute(scope, name, value);
	}

	/** Sets an {@code int} attribute. See {@link #setAttribute(IScope, String, Object)}. */
	default void setInt(final IScope scope, final String name, final int value) {
		setAttribute(scope, name, value);
	}

	/** Sets a {@code bool} attribute. See {@link #setAttribute(IScope, String, Object)}. */
	default void setBool(final IScope scope, final String name, final boolean value) {
		setAttribute(scope, name, value);
	}

	/**
	 * Returns the value stored at key "key", or null.
	 *
	 * @deprecated use {@link #getAttribute(IScope, String)}. On agents and objects, this method reads the stored value
	 *             only, without Java getter nor computation.
	 */
	@Deprecated
	default Object getAttribute(final String key) {
		Map<String, Object> attributes = getAttributes(false);
		return attributes == null ? null : attributes.get(key);
	}

	/**
	 * Returns the attribute, including an explicitly stored null, or the default only when it is absent.
	 * The default implementation preserves custom presence and access methods.
	 *
	 * @deprecated use {@link #hasAttribute(IScope, String)} and {@link #getAttribute(IScope, String)}. On agents and
	 *             objects, this method reads the stored value only.
	 */
	@Deprecated
	default Object getAttribute(final String key, final Object defaultValue) {
		return hasAttribute(key) ? getAttribute(key) : defaultValue;
	}

	/**
	 * Allows to set the value stored at key "key". A new entry is created when "key" is not already present, otherwise
	 * the previous occurrence is replaced.
	 *
	 * @deprecated use {@link #setAttribute(IScope, String, Object)}. On agents and objects, this method writes the
	 *             stored value only, without type conversion, Java setter, constraints nor change notification.
	 */
	@Deprecated
	default void setAttribute(final String key, final Object value) {
		Map<String, Object> attributes = getAttributes(true);
		if (attributes == null) return;
		attributes.put(key, value);
	}

	/**
	 * Answers whether or not this object has any value set at key "key".
	 *
	 * @return true if the object has such an attribute, false otherwise
	 * @deprecated use {@link #hasAttribute(IScope, String)}. On agents and objects, this method only tells whether a
	 *             value is stored.
	 */
	@Deprecated
	default boolean hasAttribute(final String key) {
		Map<String, Object> attributes = getAttributes(false);
		if (attributes == null) return false;
		return attributes.containsKey(key);
	}

	/**
	 * Bulk operation: visits the stored attributes like a map, without accessors. Stops when the visitor returns false.
	 */

	default void forEachAttribute(final BiConsumerWithPruning<String, Object> visitor) {
		if (visitor == null) return;
		Map<String, Object> attributes = getAttributes(false);
		if (attributes == null) return;
		for (Map.Entry<String, Object> entry : attributes.entrySet()) {
			if (!visitor.process(entry.getKey(), entry.getValue())) return;
		}
	}

	/**
	 * Bulk operation: copies the stored attributes of the other instance of IAttributed, without accessors. Internal
	 * {@code %%name%%} attributes ({@link #isInternalName(String)}) are not copied: they are the private state of the
	 * source (e.g. of an agent whose attributes are copied to geometries by spatial operators).
	 */

	default void copyAttributesOf(final IAttributed source) {
		if (source == null) return;
		final Map<String, Object> attributes = source.getAttributes(false);
		if (attributes == null) return;
		final Map<String, Object> copied = new java.util.LinkedHashMap<>();
		attributes.forEach((key, value) -> { if (!isInternalName(key)) { copied.put(key, value); } });
		setAttributes(copied);
	}

	/**
	 * Bulk operation: stores all the given attributes, without accessors (used by copies, migration and
	 * deserialization).
	 *
	 * @author Alexis Drogoul (alexis.drogoul@ird.fr)
	 * @param attr
	 *            the attr
	 * @date 21 sept. 2023
	 */
	default void setAttributes(final Map<String, Object> attr) {
		if (attr == null) return;
		Map<String, Object> thisAttributes = getAttributes(true);
		if (thisAttributes == null) return;
		thisAttributes.putAll(attr);
	}

}
