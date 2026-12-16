/*******************************************************************************************************
 *
 * AttributeKey.java, in gama.api, is part of the source code of the GAMA modeling and simulation platform (v.2025-03).
 *
 * (c) 2007-2026 UMI 209 UMMISCO IRD/SU & Partners (IRIT, MIAT, ESPACE-DEV, CTU)
 *
 * Visit https://github.com/gama-platform/gama for license information and contacts.
 *
 ********************************************************************************************************/
package gama.api.kernel.object;

import java.lang.reflect.Field;
import java.lang.reflect.Modifier;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.atomic.AtomicInteger;

import gama.annotations.attribute_key;
import gama.dev.DEBUG;

/**
 * A typed key giving skills and architectures direct access to an attribute stored in the slotted storage of the
 * agents that use them (see {@link AttributeLayout}).
 *
 * <p>
 * A key is declared once, as a {@code public static final} field annotated with {@link attribute_key}, by the skill
 * or architecture class that owns the attribute. Each key receives a global id when it is created. When a species
 * builds its layout, it reserves a slot for every key declared by its skills and its control architecture (including
 * those inherited from parent species), and records the slot in a plain array indexed by key id. Reading or writing
 * through a key ({@link IObject#getFloat(FloatAttributeKey)}, {@link IObject#getAttribute(AttributeKey)}...) is then
 * an array access, without hashing nor, for primitive kinds, boxing.
 * </p>
 *
 * <p>
 * The slot keeps the key's name: accesses by name (the attribute map, {@code getAttribute(String)}, serialization,
 * migration, inspectors) see the same value. When the layout of an instance has no slot for a key (its species does
 * not use the skill, or a declared attribute of the same name already occupies the name with another kind), every
 * key access falls back to the access by name, so unmigrated code and other species keep working unchanged.
 * </p>
 *
 * <p>
 * Keys come in four kinds: {@link FloatAttributeKey}, {@link IntAttributeKey}, {@link BoolAttributeKey}, and this
 * class for any other value. A {@linkplain #isHidden() hidden} key is internal storage of its owner (for instance the
 * current state of an FSM agent): it needs no GAML declaration, but, like any undeclared attribute so far, it is still
 * visible by name in the attribute map.
 * </p>
 *
 * @param <T>
 *            the type of the values
 */
public class AttributeKey<T> {

	/** The next global id. Ids are dense, so that layouts can index their key tables by id. */
	private static final AtomicInteger NEXT_ID = new AtomicInteger();

	/** The keys declared as public static fields by each class, including its superclasses. */
	private static final ClassValue<List<AttributeKey<?>>> DECLARED = new ClassValue<>() {
		@Override
		protected List<AttributeKey<?>> computeValue(final Class<?> type) {
			return collectDeclaredKeys(type);
		}
	};

	/** The global id. */
	private final int id;

	/** The name, shared with the attribute it stores. */
	private final String name;

	/** Whether it is internal storage, not declared in GAML. */
	private final boolean hidden;

	/**
	 * Creates a visible object key.
	 *
	 * @param name
	 *            the name of the GAML attribute it stores
	 */
	public AttributeKey(final String name) {
		this(name, false);
	}

	/**
	 * Creates an object key.
	 *
	 * @param name
	 *            the name of the attribute it stores
	 * @param hidden
	 *            whether it is internal storage, not declared in GAML
	 */
	public AttributeKey(final String name, final boolean hidden) {
		if (name == null || name.isEmpty()) throw new IllegalArgumentException("An attribute key needs a name");
		this.name = name;
		this.hidden = hidden;
		this.id = NEXT_ID.getAndIncrement();
	}

	/**
	 * Returns the global id of this key.
	 *
	 * @return the id
	 */
	public final int getId() { return id; }

	/**
	 * Returns the name of the attribute stored by this key.
	 *
	 * @return the name
	 */
	public final String getName() { return name; }

	/**
	 * Returns whether this key is internal storage, not declared in GAML.
	 *
	 * @return true if hidden
	 */
	public final boolean isHidden() { return hidden; }

	/**
	 * Returns the slot kind reserved for this key: one of the {@code SLOT_*} constants of {@link AttributeLayout}.
	 *
	 * @return the slot kind
	 */
	public byte getSlotKind() { return AttributeLayout.SLOT_OBJECT; }

	/**
	 * Returns the keys declared as {@code public static final} fields by {@code type} and its superclasses, in
	 * declaration order. Reading them initializes the class. The result is computed once per class.
	 *
	 * @param type
	 *            a skill or architecture class
	 * @return the keys, never null
	 */
	public static List<AttributeKey<?>> declaredBy(final Class<?> type) {
		return type == null ? List.of() : DECLARED.get(type);
	}

	/**
	 * Collects the declared keys. A field whose {@link attribute_key} annotation is missing or does not repeat the
	 * key's name and hidden flag is reported, but the key is still used: the key, not the annotation, defines the
	 * storage.
	 */
	private static List<AttributeKey<?>> collectDeclaredKeys(final Class<?> type) {
		final List<AttributeKey<?>> result = new ArrayList<>();
		for (final Field f : type.getFields()) {
			final int m = f.getModifiers();
			if (!Modifier.isStatic(m) || !Modifier.isFinal(m) || !AttributeKey.class.isAssignableFrom(f.getType())) {
				continue;
			}
			try {
				if (!(f.get(null) instanceof AttributeKey<?> key) || result.contains(key)) { continue; }
				final attribute_key a = f.getAnnotation(attribute_key.class);
				if (a == null || !a.value().equals(key.name) || a.hidden() != key.hidden) {
					DEBUG.ERR("Attribute key " + f.getDeclaringClass().getSimpleName() + "." + f.getName()
							+ " should be annotated with @attribute_key(value = \"" + key.name + "\", hidden = "
							+ key.hidden + ")");
				}
				result.add(key);
			} catch (final IllegalAccessException | RuntimeException | LinkageError e) {
				DEBUG.ERR("Attribute key " + type.getSimpleName() + "." + f.getName() + " cannot be read", e);
			}
		}
		return List.copyOf(result);
	}

	@Override
	public String toString() {
		return getClass().getSimpleName() + "(" + name + (hidden ? ", hidden" : "") + ")";
	}
}
