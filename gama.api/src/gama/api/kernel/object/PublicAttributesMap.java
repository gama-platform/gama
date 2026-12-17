/*******************************************************************************************************
 *
 * PublicAttributesMap.java, in gama.api, is part of the source code of the GAMA modeling and simulation platform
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
import java.util.Iterator;
import java.util.Map;
import java.util.NoSuchElementException;
import java.util.Set;

import gama.api.utils.interfaces.IAttributed;

/**
 * Live {@link Map} view of the attribute map of an {@link IObject} as seen from GAML ({@code agent as map},
 * {@code agent[key]}, {@code put/add/remove ... in: agent}): the same entries, minus the internal ones
 * ({@link IAttributed#isInternalName(String)}). Reads and writes of public entries go through to the backing map, so
 * the view keeps the live semantics of the former raw map.
 *
 * <p>
 * Internal entries are invisible: {@code get} answers null, {@code containsKey} false, iteration and {@code size}
 * skip them, and {@code clear} keeps them. Writing or removing one is rejected, because these names are reserved
 * for the platform and only reachable from Java through the scoped attribute methods.
 * </p>
 */
public final class PublicAttributesMap extends AbstractMap<String, Object> {

	/** The backing (raw) attribute map. */
	private final Map<String, Object> backing;

	/**
	 * Instantiates a new view.
	 *
	 * @param backing
	 *            the raw attribute map of an object
	 */
	public PublicAttributesMap(final Map<String, Object> backing) {
		this.backing = backing;
	}

	/**
	 * Rejects a write to an internal name.
	 *
	 * @param key
	 *            the key
	 */
	private static void checkWritable(final Object key) {
		if (key instanceof String s && IAttributed.isInternalName(s))
			throw new IllegalArgumentException("'" + s + "' is a reserved internal attribute name");
	}

	/**
	 * Whether a key is hidden by this view.
	 *
	 * @param key
	 *            the key
	 * @return true if internal
	 */
	private static boolean hidden(final Object key) {
		return key instanceof String s && IAttributed.isInternalName(s);
	}

	@Override
	public Object get(final Object key) {
		return hidden(key) ? null : backing.get(key);
	}

	@Override
	public boolean containsKey(final Object key) {
		return !hidden(key) && backing.containsKey(key);
	}

	@Override
	public Object put(final String key, final Object value) {
		checkWritable(key);
		return backing.put(key, value);
	}

	@Override
	public Object remove(final Object key) {
		checkWritable(key);
		return backing.remove(key);
	}

	@Override
	public void clear() {
		// Only the public entries are removed: internal state belongs to the platform
		backing.keySet().removeIf(k -> !hidden(k));
	}

	@Override
	public int size() {
		int size = 0;
		for (final String key : backing.keySet()) { if (!hidden(key)) { size++; } }
		return size;
	}

	@Override
	public boolean isEmpty() { return size() == 0; }

	@Override
	public Set<Entry<String, Object>> entrySet() {
		return new AbstractSet<>() {

			@Override
			public Iterator<Entry<String, Object>> iterator() {
				final Iterator<Entry<String, Object>> it = backing.entrySet().iterator();
				return new Iterator<>() {
					Entry<String, Object> next = advance();

					private Entry<String, Object> advance() {
						while (it.hasNext()) {
							final Entry<String, Object> e = it.next();
							if (!hidden(e.getKey())) return e;
						}
						return null;
					}

					@Override
					public boolean hasNext() { return next != null; }

					@Override
					public Entry<String, Object> next() {
						if (next == null) throw new NoSuchElementException();
						final Entry<String, Object> result = next;
						next = advance();
						return result;
					}
				};
			}

			@Override
			public int size() { return PublicAttributesMap.this.size(); }
		};
	}

}
