/*******************************************************************************************************
 *
 * AttributeSlot.java, in gama.api, is part of the source code of the GAMA modeling and simulation platform.
 *
 * (c) 2007-2026 UMI 209 UMMISCO IRD/SU & Partners (IRIT, MIAT, ESPACE-DEV, CTU)
 *
 * Visit https://github.com/gama-platform/gama for license information and contacts.
 *
 ********************************************************************************************************/
package gama.api.kernel.object;

/**
 * A per-skill handle to a typed attribute slot in one species layout.
 *
 * <p>
 * Resolve a handle when a skill instance is bound to its species. Accesses use the cached slot coordinates only
 * when the object's layout is the same instance; otherwise they fall back to the stable {@link AttributeKey}. This
 * keeps inherited and shared skills correct when called with agents from another species.
 * </p>
 *
 * @param <T>
 *            the attribute value type
 */
public final class AttributeSlot<T> {

	private final AttributeKey<T> key;
	private volatile Binding binding;

	private record Binding(AttributeLayout layout, AttributeLayout.Slot slot) {}

	private AttributeSlot(final AttributeLayout layout, final AttributeKey<T> key) {
		this.key = key;
		rebind(layout);
	}

	/**
	 * Resolves a per-instance handle for {@code key} in {@code layout}.
	 *
	 * @param layout
	 *            the owning species layout
	 * @param key
	 *            the stable key
	 * @param <T>
	 *            the attribute value type
	 * @return the handle, which falls back to the key if the layout has no compatible slot
	 */
	public static <T> AttributeSlot<T> bind(final AttributeLayout layout, final AttributeKey<T> key) {
		return new AttributeSlot<>(layout, key);
	}

	/** Resolves the slot in {@code layout}, or resets this owned handle to key-only access when null. */
	public void rebind(final AttributeLayout layout) {
		final AttributeLayout.Slot slot = layout == null ? null : layout.slotFor(key);
		binding = slot == null ? null : new Binding(layout, slot);
	}

	/** Returns whether the key has a value on {@code object}. */
	public boolean has(final IObject object) {
		final AttributeLayout.Slot slot = slotFor(object);
		if (slot != null && object.isSlotInitialized(slot.bitIndex())) return true;
		return object.hasAttribute(key);
	}

	/** Gets the key's value, falling back to the ordinary key path when necessary. */
	@SuppressWarnings ("unchecked")
	public T get(final IObject object) {
		final AttributeLayout.Slot slot = slotFor(object);
		if (slot != null && object.isSlotInitialized(slot.bitIndex())) return (T) object.getSlotBoxed(slot);
		return object.getAttribute(key);
	}

	/** Sets the key's value, falling back when this object's layout differs or the value kind does not match. */
	public void set(final IObject object, final T value) {
		final AttributeLayout.Slot slot = slotFor(object);
		if (slot != null) {
			switch (slot.kind()) {
				case AttributeLayout.SLOT_DOUBLE -> {
					if (value instanceof Double d) {
						object.setDoubleSlot(slot.typedIndex(), slot.bitIndex(), d);
						return;
					}
				}
				case AttributeLayout.SLOT_INT -> {
					if (value instanceof Integer i) {
						object.setIntSlot(slot.typedIndex(), slot.bitIndex(), i);
						return;
					}
				}
				case AttributeLayout.SLOT_BOOL -> {
					if (value instanceof Boolean b) {
						object.setBoolSlot(slot.typedIndex(), slot.bitIndex(), b);
						return;
					}
				}
				default -> {
					object.setObjSlot(slot.typedIndex(), slot.bitIndex(), value);
					return;
				}
			}
		}
		object.setAttribute(key, value);
	}

	/** Gets a float key without boxing, or uses the regular typed-key fallback. */
	public double getFloat(final IObject object) {
		final FloatAttributeKey floatKey = (FloatAttributeKey) key;
		final AttributeLayout.Slot slot = slotFor(object);
		if (slot != null && object.isSlotInitialized(slot.bitIndex())) {
			return object.getDoubleSlot(slot.typedIndex());
		}
		return object.getFloat(floatKey);
	}

	/** Sets a float key without boxing, or uses the regular typed-key fallback. */
	public void setFloat(final IObject object, final double value) {
		final FloatAttributeKey floatKey = (FloatAttributeKey) key;
		final AttributeLayout.Slot slot = slotFor(object);
		if (slot != null) {
			object.setDoubleSlot(slot.typedIndex(), slot.bitIndex(), value);
		} else {
			object.setFloat(floatKey, value);
		}
	}

	/** Gets an int key without boxing, or uses the regular typed-key fallback. */
	public int getInt(final IObject object) {
		final IntAttributeKey intKey = (IntAttributeKey) key;
		final AttributeLayout.Slot slot = slotFor(object);
		if (slot != null && object.isSlotInitialized(slot.bitIndex())) return object.getIntSlot(slot.typedIndex());
		return object.getInt(intKey);
	}

	/** Sets an int key without boxing, or uses the regular typed-key fallback. */
	public void setInt(final IObject object, final int value) {
		final IntAttributeKey intKey = (IntAttributeKey) key;
		final AttributeLayout.Slot slot = slotFor(object);
		if (slot != null) {
			object.setIntSlot(slot.typedIndex(), slot.bitIndex(), value);
		} else {
			object.setInt(intKey, value);
		}
	}

	/** Gets a bool key without boxing, or uses the regular typed-key fallback. */
	public boolean getBool(final IObject object) {
		final BoolAttributeKey boolKey = (BoolAttributeKey) key;
		final AttributeLayout.Slot slot = slotFor(object);
		if (slot != null && object.isSlotInitialized(slot.bitIndex())) return object.getBoolSlot(slot.typedIndex());
		return object.getBool(boolKey);
	}

	/** Sets a bool key without boxing, or uses the regular typed-key fallback. */
	public void setBool(final IObject object, final boolean value) {
		final BoolAttributeKey boolKey = (BoolAttributeKey) key;
		final AttributeLayout.Slot slot = slotFor(object);
		if (slot != null) {
			object.setBoolSlot(slot.typedIndex(), slot.bitIndex(), value);
		} else {
			object.setBool(boolKey, value);
		}
	}

	private AttributeLayout.Slot slotFor(final IObject object) {
		final Binding current = binding;
		return current != null && object.getAttributeLayout() == current.layout() ? current.slot() : null;
	}
}
