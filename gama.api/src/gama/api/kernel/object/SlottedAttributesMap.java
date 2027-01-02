/*******************************************************************************************************
 *
 * SlottedAttributesMap.java, in gama.api, is part of the source code of the GAMA modeling and simulation platform
 * (v.2025-03).
 *
 * (c) 2007-2026 UMI 209 UMMISCO IRD/SU & Partners (IRIT, MIAT, ESPACE-DEV, CTU)
 *
 * Visit https://github.com/gama-platform/gama for license information and contacts.
 *
 ********************************************************************************************************/
package gama.api.kernel.object;

import java.util.AbstractMap;
import java.util.AbstractSet;
import java.util.ArrayList;
import java.util.Iterator;
import java.util.List;
import java.util.Map;
import java.util.NoSuchElementException;
import java.util.Objects;
import java.util.Set;

import gama.api.types.map.IMap;

/**
 * Live {@link Map} view over an {@link IObject}'s typed attribute slots combined with its overflow map. See
 * {@link AttributeLayout} for the storage model.
 *
 * <p>
 * Wrapped via {@link gama.api.types.map.GamaMapFactory#wrap} whenever callers request {@code getAttributes(...)},
 * keeping UI inspectors, serialization, JSON export, migration and direct map mutations consistent with typed slot
 * storage without eagerly allocating a backing hash map for ordinary agents. An initialized slot hides an overflow
 * entry with the same name; {@code put} writes the slot (or the overflow map when the value does not fit the slot
 * kind) and {@code remove} clears the slot's initialization bit.
 * </p>
 */
public final class SlottedAttributesMap extends AbstractMap<String, Object> {

	private final IObject owner;

	public SlottedAttributesMap(final IObject owner) {
		this.owner = owner;
	}

	@Override
	public int size() {
		int count = 0;
		final AttributeLayout layout = owner.getAttributeLayout();
		final int total = layout.totalCount();
		for (int i = 0; i < total; i++) {
			final AttributeLayout.Slot slot = layout.getByBit(i);
			if (slot != null && owner.isSlotInitialized(i)) { count++; }
		}
		final IMap<String, Object> overflow = owner.getOverflowAttributes(false);
		if (overflow != null && !overflow.isEmpty()) {
			for (final String k : overflow.keySet()) {
				final AttributeLayout.Slot slot = layout.get(k);
				if (slot == null || !owner.isSlotInitialized(slot.bitIndex())) { count++; }
			}
		}
		return count;
	}

	@Override
	public boolean isEmpty() {
		final AttributeLayout layout = owner.getAttributeLayout();
		final int total = layout.totalCount();
		for (int i = 0; i < total; i++) {
			if (layout.getByBit(i) != null && owner.isSlotInitialized(i)) return false;
		}
		final IMap<String, Object> overflow = owner.getOverflowAttributes(false);
		return overflow == null || overflow.isEmpty();
	}

	@Override
	public boolean containsKey(final Object key) {
		if (!(key instanceof String s)) return false;
		return owner.hasAttribute(s);
	}

	@Override
	public Object get(final Object key) {
		if (!(key instanceof String s)) return null;
		return owner.getAttribute(s);
	}

	@Override
	public Object put(final String key, final Object value) {
		final Object previous = owner.getAttribute(key);
		owner.setAttribute(key, value);
		return previous;
	}

	@Override
	public Object remove(final Object key) {
		if (!(key instanceof String s)) return null;
		final AttributeLayout.Slot slot = owner.getAttributeLayout().get(s);
		Object previous = null;
		if (slot != null && owner.isSlotInitialized(slot.bitIndex())) {
			previous = owner.getSlotBoxed(slot);
			owner.clearSlot(slot);
		}
		final IMap<String, Object> overflow = owner.getOverflowAttributes(false);
		if (overflow != null) {
			final Object removed = overflow.remove(s);
			if (previous == null) { previous = removed; }
		}
		return previous;
	}

	@Override
	public void clear() {
		final AttributeLayout layout = owner.getAttributeLayout();
		final int total = layout.totalCount();
		for (int i = 0; i < total; i++) {
			final AttributeLayout.Slot slot = layout.getByBit(i);
			if (slot != null && owner.isSlotInitialized(i)) { owner.clearSlot(slot); }
		}
		final IMap<String, Object> overflow = owner.getOverflowAttributes(false);
		if (overflow != null) { overflow.clear(); }
	}

	@Override
	public Set<Entry<String, Object>> entrySet() {
		return new AbstractSet<>() {

			@Override
			public Iterator<Entry<String, Object>> iterator() {
				final List<Entry<String, Object>> entries = new ArrayList<>();
				final AttributeLayout layout = owner.getAttributeLayout();
				final int total = layout.totalCount();
				for (int i = 0; i < total; i++) {
					final AttributeLayout.Slot slot = layout.getByBit(i);
					if (slot != null && owner.isSlotInitialized(i)) {
						entries.add(new SlotEntry(slot));
					}
				}
				final IMap<String, Object> overflow = owner.getOverflowAttributes(false);
				if (overflow != null && !overflow.isEmpty()) {
					for (final Entry<String, Object> e : overflow.entrySet()) {
						final AttributeLayout.Slot slot = layout.get(e.getKey());
						if (slot == null || !owner.isSlotInitialized(slot.bitIndex())) {
							entries.add(e);
						}
					}
				}
				final Iterator<Entry<String, Object>> it = entries.iterator();
				return new Iterator<>() {
					Entry<String, Object> last;

					@Override
					public boolean hasNext() { return it.hasNext(); }

					@Override
					public Entry<String, Object> next() {
						if (!it.hasNext()) throw new NoSuchElementException();
						last = it.next();
						return last;
					}

					@Override
					public void remove() {
						if (last == null) throw new IllegalStateException();
						SlottedAttributesMap.this.remove(last.getKey());
						last = null;
					}
				};
			}

			@Override
			public int size() { return SlottedAttributesMap.this.size(); }
		};
	}

	private final class SlotEntry implements Entry<String, Object> {
		private final AttributeLayout.Slot slot;

		SlotEntry(final AttributeLayout.Slot slot) {
			this.slot = slot;
		}

		@Override
		public String getKey() { return slot.name(); }

		@Override
		public Object getValue() {
			// Read through getAttribute so a retained entry sees overflow values after a primitive slot is cleared.
			return owner.getAttribute(slot.name());
		}

		@Override
		public Object setValue(final Object value) {
			final Object old = owner.getAttribute(slot.name());
			owner.setAttribute(slot.name(), value);
			return old;
		}

		@Override
		public boolean equals(final Object o) {
			if (!(o instanceof Entry<?, ?> other)) return false;
			return Objects.equals(getKey(), other.getKey()) && Objects.equals(getValue(), other.getValue());
		}

		@Override
		public int hashCode() {
			return Objects.hashCode(getKey()) ^ Objects.hashCode(getValue());
		}
	}
}
