/*******************************************************************************************************
 *
 * GamaMap.java, in gama.core, is part of the source code of the GAMA modeling and simulation platform (v.2025-03).
 *
 * (c) 2007-2026 UMI 209 UMMISCO IRD/SU & Partners (IRIT, MIAT, ESPACE-DEV, CTU)
 *
 * Visit https://github.com/gama-platform/gama for license information and contacts.
 *
 ********************************************************************************************************/
package gama.api.types.map;

import static gama.api.types.map.GamaMapFactory.createWithoutCasting;

import java.util.Collection;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Map.Entry;
import java.util.Set;
import java.util.function.BiConsumer;
import java.util.function.BiFunction;
import java.util.function.Function;

import com.google.common.base.Objects;
import com.google.common.collect.Iterables;
import com.google.common.collect.Iterators;

import gama.api.exceptions.GamaRuntimeException;
import gama.api.gaml.types.Cast;
import gama.api.gaml.types.GamaType;
import gama.api.gaml.types.IContainerType;
import gama.api.gaml.types.IType;
import gama.api.gaml.types.Types;
import gama.api.runtime.scope.IScope;
import gama.api.types.geometry.IPoint;
import gama.api.types.list.GamaListFactory;
import gama.api.types.list.GamaPairList;
import gama.api.types.list.IList;
import gama.api.types.matrix.GamaMatrixFactory;
import gama.api.types.matrix.IMatrix;
import gama.api.types.misc.IContainer;
import gama.api.types.pair.GamaPairFactory;
import gama.api.types.pair.IPair;
import gama.api.utils.interfaces.BiConsumerWithPruning;
import gama.api.utils.interfaces.ConsumerWithPruning;
import gama.api.utils.json.IJson;
import gama.api.utils.json.IJsonObject;
import gama.api.utils.json.IJsonValue;
import gama.dev.FLAGS;

/**
 * The primary concrete implementation of {@link IMap} for the GAMA platform.
 *
 * <p>
 * {@code GamaMap} extends {@link LinkedHashMap} to provide a type-safe, ordered, GAML-integrated map implementation. It
 * tracks both key and value types through an {@link IContainerType} and ensures proper type handling for all
 * operations.
 * </p>
 *
 * <h2>Key Features</h2>
 * <ul>
 * <li><b>LinkedHashMap-based</b>: Preserves insertion order for keys, values, and pairs</li>
 * <li><b>Dual Type Tracking</b>: Maintains both key type and value type via {@link IContainerType}</li>
 * <li><b>Ordered Iteration</b>: {@link #isOrdered()} returns {@code true} - consistent iteration order</li>
 * <li><b>GAML Integration</b>: Full support for GAML operators and pseudo-variables</li>
 * <li><b>Custom Equality</b>: Uses {@link GamaMapFactory#equals} for GAMA-aware equality checks</li>
 * </ul>
 *
 * <h2>Usage</h2>
 * <p>
 * <b>Do not instantiate directly</b>. Use {@link GamaMapFactory} instead:
 * </p>
 *
 * <pre>
 * // Create an empty map
 * IMap&lt;String, Integer&gt; scores = GamaMapFactory.create(Types.STRING, Types.INT);
 *
 * // Create from key-value pairs
 * IMap&lt;String, Double&gt; prices =
 * 		GamaMapFactory.create(scope, Types.STRING, Types.FLOAT, "apple", 1.5, "banana", 0.8, "orange", 2.0);
 *
 * // Create with initial capacity
 * IMap&lt;Integer, String&gt; lookup = GamaMapFactory.create(Types.INT, Types.STRING, 1000);
 * </pre>
 *
 * <h2>Ordered Behavior</h2>
 * <p>
 * Inherits insertion-order preservation from {@link LinkedHashMap}:
 * </p>
 *
 * <pre>
 * IMap&lt;String, Integer&gt; map = GamaMapFactory.create(Types.STRING, Types.INT);
 * map.put("first", 1);
 * map.put("second", 2);
 * map.put("third", 3);
 *
 * // Iteration order matches insertion order
 * IList&lt;String&gt; keys = map.getKeys();
 * // keys = ["first", "second", "third"]
 *
 * IList&lt;Integer&gt; values = map.getValues();
 * // values = [1, 2, 3]
 * </pre>
 *
 * <h2>Type Handling</h2>
 * <p>
 * The map maintains an {@link IContainerType} with both key and value types. Type conversions use
 * {@link #buildIndex(IScope, Object)} for keys and {@link #buildValue(IScope, Object)} for values:
 * </p>
 *
 * <pre>
 * IMap&lt;Integer, String&gt; map = GamaMapFactory.create(Types.INT, Types.STRING);
 *
 * // Automatic type casting (when FLAGS.CAST_CONTAINER_CONTENTS is enabled)
 * map.setValueAtIndex(scope, "42", 100); // "42" casted to Integer, 100 to String
 * // Result: map contains {42 -&gt; "100"}
 * </pre>
 *
 * <h2>GAML Pseudo-Variables</h2>
 * <p>
 * Supports the standard map pseudo-variables:
 * </p>
 * <ul>
 * <li><b>keys</b>: {@link #getKeys()} - Returns {@link IList} of keys in insertion order</li>
 * <li><b>values</b>: {@link #getValues()} - Returns {@link IList} of values in insertion order</li>
 * <li><b>pairs</b>: {@link #getPairs()} - Returns {@link IPairList} of Map.Entry objects</li>
 * </ul>
 *
 * <h2>Performance Characteristics</h2>
 * <p>
 * Inherits performance from {@link LinkedHashMap}:
 * </p>
 * <ul>
 * <li><b>get/put/remove</b>: O(1) average case</li>
 * <li><b>Iteration</b>: O(n) - faster than HashMap due to maintained order</li>
 * <li><b>containsKey/containsValue</b>: O(1) for keys, O(n) for values</li>
 * <li><b>Memory overhead</b>: Slightly higher than HashMap (maintains doubly-linked list)</li>
 * </ul>
 *
 * <h2>Specialized Iteration</h2>
 * <p>
 * Provides pruning-capable iteration methods for efficiency:
 * </p>
 *
 * <pre>
 * // Iterate over pairs with early termination
 * map.forEachPair((key, value) -&gt; {
 * 	if (someCondition(key, value)) return false; // Stop iteration
 * 	process(key, value);
 * 	return true; // Continue iteration
 * });
 *
 * // Iterate over values only
 * map.forEachValue(value -&gt; {
 * 	processValue(value);
 * 	return true; // Continue
 * });
 * </pre>
 *
 * <h2>Equality and Hashing</h2>
 * <p>
 * Overrides {@link #equals(Object)} to use {@link GamaMapFactory#equals}, which compares:
 * </p>
 * <ul>
 * <li>Map sizes</li>
 * <li>All key-value pairs (must match exactly)</li>
 * <li>Does NOT compare key/value types</li>
 * <li>Does NOT require same iteration order (just same mappings)</li>
 * </ul>
 *
 * <h2>Null Handling</h2>
 * <p>
 * Following {@link LinkedHashMap} behavior:
 * </p>
 * <ul>
 * <li><b>Null keys</b>: Not supported (will throw NullPointerException)</li>
 * <li><b>Null values</b>: Supported</li>
 * </ul>
 *
 * <h2>Thread Safety</h2>
 * <p>
 * Like LinkedHashMap, {@code GamaMap} is <b>not thread-safe</b>. For concurrent access:
 * </p>
 * <ul>
 * <li>Use {@link GamaMapFactory#synchronizedMap(IMap)} for synchronized wrapper</li>
 * <li>Use {@link GamaMapFactory#concurrentMap()} for concurrent map</li>
 * <li>Provide external synchronization</li>
 * </ul>
 *
 * <h2>JSON Serialization</h2>
 * <p>
 * Implements {@link #serializeToJson(IJson)} for JSON export:
 * </p>
 *
 * <pre>
 * IMap&lt;String, Integer&gt; map = ...;
 * IJsonValue json = map.serializeToJson(jsonContext);
 * // Results in: {"key1": value1, "key2": value2, ...}
 * </pre>
 *
 * <h2>Implementation Notes</h2>
 * <ul>
 * <li>Protected constructor ensures creation only through {@link GamaMapFactory}</li>
 * <li>Mutable type field allows efficient type changes in some scenarios</li>
 * <li>Constants KEYS, VALUES, PAIRS match pseudo-variable names</li>
 * <li>Implements {@link #buildIndexes} for bulk key conversion</li>
 * </ul>
 *
 * @param <K>
 *            the key type
 * @param <V>
 *            the value type
 *
 * @see GamaMapFactory for creation methods
 * @see IMap for the interface contract
 * @see LinkedHashMap for underlying implementation details
 *
 * @author drogoul
 */
@SuppressWarnings ({ "unchecked", "rawtypes" })
public class GamaMap<K, V> extends LinkedHashMap<K, V> implements IMap<K, V> {

	/** The Constant KEYS. */
	public static final String KEYS = "keys";

	/** The Constant VALUES. */
	public static final String VALUES = "values";

	/** The Constant PAIRS. */
	public static final String PAIRS = "pairs";

	/** The type. */
	IContainerType type;

	/** Lazily cached {@code map<string, unknown>} type (used by every agent attribute map). */
	private static volatile IContainerType stringNoTypeMapType;

	/**
	 * Lazily cached wrapper for {@link #values()} (the GAML {@code values} keyword). The wrapper is a stateless
	 * live view over this map and the content type never changes after construction, so reusing one instance
	 * is equivalent to allocating one per access; {@code sum(someMap values)} in agent loops made that allocation
	 * a hot path. Transient because {@link IList} wrappers are not part of the serialized state.
	 */
	private transient IList<V> cachedValues;

	/**
	 * Inline 8-slot shadow cache for small maps ({@code size <= 8}, such as per-agent breakdown maps). Stores cached
	 * key hash codes ({@code h0..h7}) to reject misses without dereferencing key objects or {@code String.value}
	 * arrays, and unboxed {@code double} values ({@code d0..d7}, flagged by {@link #doubleMask}) to avoid boxed
	 * {@link Double} pointer chasing in {@link #getDouble} and {@link #sumDouble}. Unused slots always keep
	 * {@code d_i = 0.0} so {@code sumDouble} can sum branchlessly. Set {@link #smallSize} to {@code -1} when
	 * {@code size > 8} or {@link #entrySet()} is exposed for potential {@code Entry.setValue} mutation; always
	 * cross-checked against {@code super.size()} on reads.
	 */
	private static final int SMALL_CACHE_LIMIT = 8;
	private transient Object k0, v0, k1, v1, k2, v2, k3, v3, k4, v4, k5, v5, k6, v6, k7, v7;
	private transient int h0, h1, h2, h3, h4, h5, h6, h7;
	private transient double d0, d1, d2, d3, d4, d5, d6, d7;
	private transient int doubleMask;
	private transient byte smallSize;
	/** Monotonic counter incremented on every map mutation (used by graph weight-profile caching). */
	private transient int mutationVersion;

	/** Returns a monotonic version counter incremented whenever this map's contents are mutated. */
	public int getMutationVersion() { return mutationVersion; }

	private static int keyHash(final Object k) {
		return k == null ? 0 : k.hashCode();
	}

	private void setSmallSlot(final int idx, final Object key, final Object value) {
		final int kh = keyHash(key);
		final double dv;
		final boolean isNum;
		if (value instanceof Double d) {
			dv = d;
			isNum = true;
		} else if (value instanceof Integer i) {
			dv = i;
			isNum = true;
		} else if (value == null) {
			dv = 0.0;
			isNum = true;
		} else {
			dv = 0.0;
			isNum = false;
		}
		switch (idx) {
			case 0 -> { k0 = key; v0 = value; h0 = kh; d0 = dv; }
			case 1 -> { k1 = key; v1 = value; h1 = kh; d1 = dv; }
			case 2 -> { k2 = key; v2 = value; h2 = kh; d2 = dv; }
			case 3 -> { k3 = key; v3 = value; h3 = kh; d3 = dv; }
			case 4 -> { k4 = key; v4 = value; h4 = kh; d4 = dv; }
			case 5 -> { k5 = key; v5 = value; h5 = kh; d5 = dv; }
			case 6 -> { k6 = key; v6 = value; h6 = kh; d6 = dv; }
			case 7 -> { k7 = key; v7 = value; h7 = kh; d7 = dv; }
			default -> {}
		}
		final int bit = 1 << idx;
		doubleMask = isNum ? (doubleMask | bit) : (doubleMask & ~bit);
	}

	private void setSmallValue(final int idx, final Object value) {
		final double dv;
		final boolean isNum;
		if (value instanceof Double d) {
			dv = d;
			isNum = true;
		} else if (value instanceof Integer i) {
			dv = i;
			isNum = true;
		} else if (value == null) {
			dv = 0.0;
			isNum = true;
		} else {
			dv = 0.0;
			isNum = false;
		}
		switch (idx) {
			case 0 -> { v0 = value; d0 = dv; }
			case 1 -> { v1 = value; d1 = dv; }
			case 2 -> { v2 = value; d2 = dv; }
			case 3 -> { v3 = value; d3 = dv; }
			case 4 -> { v4 = value; d4 = dv; }
			case 5 -> { v5 = value; d5 = dv; }
			case 6 -> { v6 = value; d6 = dv; }
			case 7 -> { v7 = value; d7 = dv; }
			default -> {}
		}
		final int bit = 1 << idx;
		doubleMask = isNum ? (doubleMask | bit) : (doubleMask & ~bit);
	}

	private void invalidateSmallCache() {
		smallSize = -1;
		doubleMask = 0;
		k0 = v0 = k1 = v1 = k2 = v2 = k3 = v3 = k4 = v4 = k5 = v5 = k6 = v6 = k7 = v7 = null;
		h0 = h1 = h2 = h3 = h4 = h5 = h6 = h7 = 0;
		d0 = d1 = d2 = d3 = d4 = d5 = d6 = d7 = 0.0;
	}

	private void clearSmallCache() {
		smallSize = 0;
		doubleMask = 0;
		k0 = v0 = k1 = v1 = k2 = v2 = k3 = v3 = k4 = v4 = k5 = v5 = k6 = v6 = k7 = v7 = null;
		h0 = h1 = h2 = h3 = h4 = h5 = h6 = h7 = 0;
		d0 = d1 = d2 = d3 = d4 = d5 = d6 = d7 = 0.0;
	}

	private void syncSmallCacheFromSuper() {
		final int sz = super.size();
		if (sz == 0) {
			clearSmallCache();
			return;
		}
		if (sz > SMALL_CACHE_LIMIT) {
			invalidateSmallCache();
			return;
		}
		clearSmallCache();
		int i = 0;
		for (final Map.Entry<K, V> e : super.entrySet()) { setSmallSlot(i++, e.getKey(), e.getValue()); }
		smallSize = (byte) sz;
	}

	private static boolean keyEq(final Object a, final Object b) {
		return a == b || (a != null && a.equals(b));
	}

	@Override
	public V get(final Object key) {
		final int n = smallSize;
		if (n >= 0 && n == super.size()) {
			if (n == 0) return null;
			final int kh = keyHash(key);
			if (h0 == kh && keyEq(k0, key)) return (V) v0;
			if (n == 1) return null;
			if (h1 == kh && keyEq(k1, key)) return (V) v1;
			if (n == 2) return null;
			if (h2 == kh && keyEq(k2, key)) return (V) v2;
			if (n == 3) return null;
			if (h3 == kh && keyEq(k3, key)) return (V) v3;
			if (n == 4) return null;
			if (h4 == kh && keyEq(k4, key)) return (V) v4;
			if (n == 5) return null;
			if (h5 == kh && keyEq(k5, key)) return (V) v5;
			if (n == 6) return null;
			if (h6 == kh && keyEq(k6, key)) return (V) v6;
			if (n == 7) return null;
			if (h7 == kh && keyEq(k7, key)) return (V) v7;
			return null;
		}
		return getSlow(key);
	}

	private V getSlow(final Object key) {
		return super.get(key);
	}

	/**
	 * Unboxed {@code double} lookup for {@code map<K, float>[key]} (missing or {@code nil} entry yields {@code 0.0}),
	 * accepting a caller-provided (optionally loop-hoisted) {@code keyHash == (key == null ? 0 : key.hashCode())}.
	 */
	public double getDouble(final IScope scope, final Object key, final int keyHash) {
		final int n = smallSize;
		if (n >= 0 && n == super.size()) {
			if (n == 0) return 0.0;
			if (h0 == keyHash && keyEq(k0, key)) return (doubleMask & 1) != 0 ? d0 : valToDouble(scope, v0);
			if (n == 1) return 0.0;
			if (h1 == keyHash && keyEq(k1, key)) return (doubleMask & 2) != 0 ? d1 : valToDouble(scope, v1);
			if (n == 2) return 0.0;
			if (h2 == keyHash && keyEq(k2, key)) return (doubleMask & 4) != 0 ? d2 : valToDouble(scope, v2);
			if (n == 3) return 0.0;
			if (h3 == keyHash && keyEq(k3, key)) return (doubleMask & 8) != 0 ? d3 : valToDouble(scope, v3);
			if (n == 4) return 0.0;
			if (h4 == keyHash && keyEq(k4, key)) return (doubleMask & 16) != 0 ? d4 : valToDouble(scope, v4);
			if (n == 5) return 0.0;
			if (h5 == keyHash && keyEq(k5, key)) return (doubleMask & 32) != 0 ? d5 : valToDouble(scope, v5);
			if (n == 6) return 0.0;
			if (h6 == keyHash && keyEq(k6, key)) return (doubleMask & 64) != 0 ? d6 : valToDouble(scope, v6);
			if (n == 7) return 0.0;
			if (h7 == keyHash && keyEq(k7, key)) return (doubleMask & 128) != 0 ? d7 : valToDouble(scope, v7);
			return 0.0;
		}
		return getDoubleSlow(scope, key);
	}

	private double getDoubleSlow(final IScope scope, final Object key) {
		if (super.isEmpty()) return 0.0;
		return valToDouble(scope, super.get(key));
	}

	/**
	 * Unboxed {@code int} lookup for {@code map<K, int>[key]} (missing or {@code nil} entry yields {@code 0}),
	 * accepting a caller-provided (optionally loop-hoisted) {@code keyHash}.
	 */
	public int getInt(final IScope scope, final Object key, final int keyHash) {
		final int n = smallSize;
		if (n >= 0 && n == super.size()) {
			if (n == 0) return 0;
			if (h0 == keyHash && keyEq(k0, key)) return valToInt(scope, v0);
			if (n == 1) return 0;
			if (h1 == keyHash && keyEq(k1, key)) return valToInt(scope, v1);
			if (n == 2) return 0;
			if (h2 == keyHash && keyEq(k2, key)) return valToInt(scope, v2);
			if (n == 3) return 0;
			if (h3 == keyHash && keyEq(k3, key)) return valToInt(scope, v3);
			if (n == 4) return 0;
			if (h4 == keyHash && keyEq(k4, key)) return valToInt(scope, v4);
			if (n == 5) return 0;
			if (h5 == keyHash && keyEq(k5, key)) return valToInt(scope, v5);
			if (n == 6) return 0;
			if (h6 == keyHash && keyEq(k6, key)) return valToInt(scope, v6);
			if (n == 7) return 0;
			if (h7 == keyHash && keyEq(k7, key)) return valToInt(scope, v7);
			return 0;
		}
		return getIntSlow(scope, key);
	}

	private int getIntSlow(final IScope scope, final Object key) {
		if (super.isEmpty()) return 0;
		return valToInt(scope, super.get(key));
	}

	@Override
	public boolean containsKey(final Object key) {
		final int n = smallSize;
		if (n >= 0 && n == super.size()) {
			if (n == 0) return false;
			final int kh = keyHash(key);
			if (h0 == kh && keyEq(k0, key)) return true;
			if (n == 1) return false;
			if (h1 == kh && keyEq(k1, key)) return true;
			if (n == 2) return false;
			if (h2 == kh && keyEq(k2, key)) return true;
			if (n == 3) return false;
			if (h3 == kh && keyEq(k3, key)) return true;
			if (n == 4) return false;
			if (h4 == kh && keyEq(k4, key)) return true;
			if (n == 5) return false;
			if (h5 == kh && keyEq(k5, key)) return true;
			if (n == 6) return false;
			if (h6 == kh && keyEq(k6, key)) return true;
			if (n == 7) return false;
			return h7 == kh && keyEq(k7, key);
		}
		return containsKeySlow(key);
	}

	private boolean containsKeySlow(final Object key) {
		return super.containsKey(key);
	}

	/** Unboxed sum of all numeric values without allocating or traversing {@code sequencedValues()}. */
	public double sumDouble(final IScope scope) {
		final int n = smallSize;
		if (n >= 0 && n == super.size()) {
			if (n == 0) return 0.0;
			final int fullMask = (1 << n) - 1;
			if ((doubleMask & fullMask) == fullMask) return (d0 + d1) + (d2 + d3) + (d4 + d5) + (d6 + d7);
			double acc = valToDouble(scope, v0);
			if (n > 1) { acc += valToDouble(scope, v1); }
			if (n > 2) { acc += valToDouble(scope, v2); }
			if (n > 3) { acc += valToDouble(scope, v3); }
			if (n > 4) { acc += valToDouble(scope, v4); }
			if (n > 5) { acc += valToDouble(scope, v5); }
			if (n > 6) { acc += valToDouble(scope, v6); }
			if (n > 7) { acc += valToDouble(scope, v7); }
			return acc;
		}
		return sumDoubleSlow(scope);
	}

	private double sumDoubleSlow(final IScope scope) {
		if (super.isEmpty()) return 0.0;
		double acc = 0.0;
		for (final Object v : super.values()) { acc += valToDouble(scope, v); }
		return acc;
	}

	/** Unboxed integer sum of all numeric values without allocating or traversing {@code sequencedValues()}. */
	public int sumInt(final IScope scope) {
		final int n = smallSize;
		if (n >= 0 && n == super.size()) {
			if (n == 0) return 0;
			int acc = valToInt(scope, v0);
			if (n > 1) { acc += valToInt(scope, v1); }
			if (n > 2) { acc += valToInt(scope, v2); }
			if (n > 3) { acc += valToInt(scope, v3); }
			if (n > 4) { acc += valToInt(scope, v4); }
			if (n > 5) { acc += valToInt(scope, v5); }
			if (n > 6) { acc += valToInt(scope, v6); }
			if (n > 7) { acc += valToInt(scope, v7); }
			return acc;
		}
		return sumIntSlow(scope);
	}

	private int sumIntSlow(final IScope scope) {
		if (super.isEmpty()) return 0;
		int acc = 0;
		for (final Object v : super.values()) { acc += valToInt(scope, v); }
		return acc;
	}

	private static double valToDouble(final IScope scope, final Object v) {
		if (v instanceof Double d) return d;
		if (v instanceof Integer i) return i;
		if (v == null) return 0.0;
		return Cast.asFloat(scope, v);
	}

	private static int valToInt(final IScope scope, final Object v) {
		if (v instanceof Integer i) return i;
		if (v == null) return 0;
		return Cast.asInt(scope, v);
	}

	@Override
	public V put(final K key, final V value) {
		mutationVersion++;
		final V prev = super.put(key, value);
		final int n = smallSize;
		if (n >= 0) {
			final int kh = keyHash(key);
			if (n > 0 && h0 == kh && keyEq(k0, key)) { setSmallValue(0, value); return prev; }
			if (n > 1 && h1 == kh && keyEq(k1, key)) { setSmallValue(1, value); return prev; }
			if (n > 2 && h2 == kh && keyEq(k2, key)) { setSmallValue(2, value); return prev; }
			if (n > 3 && h3 == kh && keyEq(k3, key)) { setSmallValue(3, value); return prev; }
			if (n > 4 && h4 == kh && keyEq(k4, key)) { setSmallValue(4, value); return prev; }
			if (n > 5 && h5 == kh && keyEq(k5, key)) { setSmallValue(5, value); return prev; }
			if (n > 6 && h6 == kh && keyEq(k6, key)) { setSmallValue(6, value); return prev; }
			if (n > 7 && h7 == kh && keyEq(k7, key)) { setSmallValue(7, value); return prev; }
			if (super.size() == n + 1 && n < SMALL_CACHE_LIMIT) {
				setSmallSlot(n, key, value);
				smallSize = (byte) (n + 1);
			} else if (super.size() <= SMALL_CACHE_LIMIT) {
				syncSmallCacheFromSuper();
			} else {
				invalidateSmallCache();
			}
		}
		return prev;
	}

	@Override
	public void putAll(final Map<? extends K, ? extends V> m) {
		mutationVersion++;
		// Copy from another GamaMap via forEach so we don't trigger m.entrySet() and drop m's small-map shadow cache.
		if (m instanceof GamaMap<? extends K, ? extends V> gm) {
			gm.forEach((k, v) -> super.put(k, v));
		} else {
			super.putAll(m);
		}
		syncSmallCacheFromSuper();
	}

	@Override
	public V putIfAbsent(final K key, final V value) {
		mutationVersion++;
		final V prev = super.putIfAbsent(key, value);
		syncSmallCacheFromSuper();
		return prev;
	}

	@Override
	public V putFirst(final K k, final V v) {
		mutationVersion++;
		final V prev = super.putFirst(k, v);
		syncSmallCacheFromSuper();
		return prev;
	}

	@Override
	public V putLast(final K k, final V v) {
		mutationVersion++;
		final V prev = super.putLast(k, v);
		syncSmallCacheFromSuper();
		return prev;
	}

	@Override
	public V remove(final Object key) {
		mutationVersion++;
		final V prev = super.remove(key);
		if (smallSize >= 0 || super.size() <= SMALL_CACHE_LIMIT) { syncSmallCacheFromSuper(); }
		return prev;
	}

	@Override
	public boolean remove(final Object key, final Object value) {
		mutationVersion++;
		final boolean removed = super.remove(key, value);
		if (removed && (smallSize >= 0 || super.size() <= SMALL_CACHE_LIMIT)) { syncSmallCacheFromSuper(); }
		return removed;
	}

	@Override
	public void clear() {
		mutationVersion++;
		super.clear();
		clearSmallCache();
	}

	@Override
	public V replace(final K key, final V value) {
		mutationVersion++;
		final V prev = super.replace(key, value);
		if (smallSize > 0) { syncSmallCacheFromSuper(); }
		return prev;
	}

	@Override
	public boolean replace(final K key, final V oldValue, final V newValue) {
		mutationVersion++;
		final boolean replaced = super.replace(key, oldValue, newValue);
		if (replaced && smallSize > 0) { syncSmallCacheFromSuper(); }
		return replaced;
	}

	@Override
	public void replaceAll(final BiFunction<? super K, ? super V, ? extends V> function) {
		mutationVersion++;
		super.replaceAll(function);
		if (smallSize > 0) { syncSmallCacheFromSuper(); }
	}

	@Override
	public V computeIfAbsent(final K key, final Function<? super K, ? extends V> mappingFunction) {
		mutationVersion++;
		final V res = super.computeIfAbsent(key, mappingFunction);
		syncSmallCacheFromSuper();
		return res;
	}

	@Override
	public V computeIfPresent(final K key, final BiFunction<? super K, ? super V, ? extends V> remappingFunction) {
		mutationVersion++;
		final V res = super.computeIfPresent(key, remappingFunction);
		syncSmallCacheFromSuper();
		return res;
	}

	@Override
	public V compute(final K key, final BiFunction<? super K, ? super V, ? extends V> remappingFunction) {
		mutationVersion++;
		final V res = super.compute(key, remappingFunction);
		syncSmallCacheFromSuper();
		return res;
	}

	@Override
	public V merge(final K key, final V value, final BiFunction<? super V, ? super V, ? extends V> remappingFunction) {
		mutationVersion++;
		final V res = super.merge(key, value, remappingFunction);
		syncSmallCacheFromSuper();
		return res;
	}

	@Override
	public Entry<K, V> pollFirstEntry() {
		mutationVersion++;
		final Entry<K, V> e = super.pollFirstEntry();
		if (e != null && (smallSize >= 0 || super.size() <= SMALL_CACHE_LIMIT)) { syncSmallCacheFromSuper(); }
		return e;
	}

	@Override
	public Entry<K, V> pollLastEntry() {
		mutationVersion++;
		final Entry<K, V> e = super.pollLastEntry();
		if (e != null && (smallSize >= 0 || super.size() <= SMALL_CACHE_LIMIT)) { syncSmallCacheFromSuper(); }
		return e;
	}

	@Override
	public Set<Entry<K, V>> entrySet() {
		// Direct entrySet() callers may mutate values via Entry.setValue(); drop the small-map shadow cache.
		if (smallSize > 0) { invalidateSmallCache(); }
		return super.entrySet();
	}

	@Override
	public void forEach(final BiConsumer<? super K, ? super V> action) {
		final int n = smallSize;
		if (n >= 0 && n == super.size()) {
			if (n > 0) { action.accept((K) k0, (V) v0); }
			if (n > 1) { action.accept((K) k1, (V) v1); }
			if (n > 2) { action.accept((K) k2, (V) v2); }
			if (n > 3) { action.accept((K) k3, (V) v3); }
			if (n > 4) { action.accept((K) k4, (V) v4); }
			if (n > 5) { action.accept((K) k5, (V) v5); }
			if (n > 6) { action.accept((K) k6, (V) v6); }
			if (n > 7) { action.accept((K) k7, (V) v7); }
			return;
		}
		super.forEach(action);
	}

	/** Resolves common map parametric types without hitting {@link Types#MAP}'s lookup table. */
	static IContainerType resolveMapType(final IType key, final IType content) {
		if (key == Types.STRING && content == Types.NO_TYPE) {
			IContainerType cached = stringNoTypeMapType;
			if (cached == null) {
				cached = Types.MAP.of(Types.STRING, Types.NO_TYPE);
				stringNoTypeMapType = cached;
			}
			return cached;
		}
		if (key == Types.NO_TYPE && content == Types.NO_TYPE) return Types.MAP;
		return Types.MAP.of(key, content);
	}

	/**
	 * Instantiates a new gama map.
	 *
	 * @param capacity
	 *            the capacity
	 * @param key
	 *            the key
	 * @param content
	 *            the content
	 */
	protected GamaMap(final int capacity, final IType key, final IType content) {
		super(capacity);
		type = resolveMapType(key, content);
	}

	/**
	 * Instantiates a new gama map using a pre-resolved {@link IContainerType}.
	 */
	protected GamaMap(final IContainerType mapType, final int capacity) {
		super(capacity);
		this.type = mapType;
	}

	@Override
	public IContainerType getGamlType() { return type; }

	@Override
	public boolean equals(final Object o) {
		if (o == this) return true;
		if (!(o instanceof IMap)) return false;
		return GamaMapFactory.equals(this, (IMap) o);
	}

	/**
	 * Builds the indexes.
	 *
	 * @param scope
	 *            the scope
	 * @param value
	 *            the value
	 * @return the i container
	 */
	protected IContainer<?, K> buildIndexes(final IScope scope, final IContainer value) {
		final IList<K> result = GamaListFactory.create(getGamlType().getContentType());
		for (final Object o : value.iterable(scope)) { result.add(buildIndex(scope, o)); }
		return result;
	}

	@Override
	public boolean isOrdered() { return true; }

	/**
	 * String value.
	 *
	 * @param scope
	 *            the scope
	 * @return the string
	 */
	@Override
	public String stringValue(final IScope scope) {
		return serializeToGaml(false);
	}

	/**
	 * Method add()
	 *
	 * @see gama.api.types.misc.IContainer#add(gama.api.runtime.scope.IScope, java.lang.Object)
	 */
	@Override
	public void addValue(final IScope scope, final V v) {
		if (v instanceof IPair) {
			setValueAtIndex(scope, (K) ((IPair) v).key(), (V) ((IPair) v).value());
		} else {
			setValueAtIndex(scope, v, v);
		}
	}

	/**
	 * Method add()
	 *
	 * @see gama.api.types.misc.IContainer#add(gama.api.runtime.scope.IScope, java.lang.Object, java.lang.Object)
	 */
	@Override
	public void addValueAtIndex(final IScope scope, final Object index, final V value) {
		// Cf. discussion on mailing-list about making "add" a synonym of "put"
		// for maps
		// if ( !containsKey(index) ) {
		setValueAtIndex(scope, index, value);
		// }
	}

	/**
	 * Method addAll()
	 *
	 * @see gama.api.types.misc.IContainer#addAll(gama.api.runtime.scope.IScope, gama.api.types.misc.IContainer)
	 */
	// AD July 2020: Addition of the index (see #2985)
	@Override
	public void addValues(final IScope scope, final Object index, final IContainer/* <?, IPair<K, V>> */ values) {
		// If an index is specified, we add only the last object
		if (index != null) {
			final Iterable list = values.iterable(scope);
			setValueAtIndex(scope, index, (V) Iterables.getLast(list));
		} else {
			for (final Object o : values.iterable(scope)) { addValue(scope, (V) o); }
		}
	}

	/**
	 * Method removeAt()
	 *
	 * @see gama.api.types.misc.IContainer#removeAt(gama.api.runtime.scope.IScope, java.lang.Object)
	 */
	@Override
	public void removeIndex(final IScope scope, final Object index) {
		remove(index);
	}

	/**
	 * Contains key.
	 *
	 * @param scope
	 *            the scope
	 * @param o
	 *            the o
	 * @return true, if successful
	 * @throws GamaRuntimeException
	 *             the gama runtime exception
	 */
	@Override
	public boolean containsKey(final IScope scope, final Object o) throws GamaRuntimeException {
		return containsKey(o);
	}

	/**
	 * Length.
	 *
	 * @param scope
	 *            the scope
	 * @return the int
	 */
	@Override
	public int length(final IScope scope) {
		return size();
	}

	/**
	 * Checks if is empty.
	 *
	 * @param scope
	 *            the scope
	 * @return true, if is empty
	 */
	@Override
	public boolean isEmpty(final IScope scope) {
		return length(scope) == 0;
	}

	/**
	 * Any value.
	 *
	 * @param scope
	 *            the scope
	 * @return the v
	 */
	@Override
	public V anyValue(final IScope scope) {
		final int size = length(scope);
		if (size == 0) return null;
		final K key = scope.getRandom().oneOf(keySet());
		return get(key);
	}

	/**
	 * First value.
	 *
	 * @param scope
	 *            the scope
	 * @return the v
	 * @throws GamaRuntimeException
	 *             the gama runtime exception
	 */
	@Override
	public V firstValue(final IScope scope) throws GamaRuntimeException {
		if (length(scope) == 0) return null;
		return Iterators.get(values().iterator(), 0);
	}

	/**
	 * Last value.
	 *
	 * @param scope
	 *            the scope
	 * @return the v
	 * @throws GamaRuntimeException
	 *             the gama runtime exception
	 */
	@Override
	public V lastValue(final IScope scope) throws GamaRuntimeException {
		if (isEmpty()) return null;
		return sequencedValues().getLast();
	}

	/**
	 * Value at.
	 *
	 * @param index
	 *            the index
	 * @return the v
	 */
	@Override
	public V valueAt(final int index) {
		if (size() == 0) return null;
		return Iterators.get(values().iterator(), index);
	}

	/**
	 * Method removeAll()
	 *
	 * @see gama.api.types.misc.IContainer#removeAll(gama.api.runtime.scope.IScope, gama.api.types.misc.IContainer)
	 */
	@Override
	public void removeValues(final IScope scope, final IContainer<?, ?> values) {
		// we suppose we have pairs
		for (final Object o : values.iterable(scope)) { removeValue(scope, o); }
	}

	/**
	 * Method checkBounds()
	 *
	 * @see gama.core.util.IContainer#checkBounds(java.lang.Object, boolean)
	 */
	// @Override
	// default boolean checkBounds(final IScope scope, final Object index, final boolean forAdding) {
	// return true;
	// }

	/**
	 * Method removeIndexes()
	 *
	 * @see gama.api.types.misc.IContainer.ToSet#removeIndexes(gama.api.runtime.scope.IScope,
	 *      gama.api.types.misc.IContainer)
	 */
	@Override
	public void removeIndexes(final IScope scope, final IContainer<?, ?> index) {
		for (final Object key : index.iterable(scope)) { remove(key); }
	}

	/**
	 * Method buildValue()
	 *
	 * @see gama.api.types.misc.IContainer.ToSet#buildValue(gama.api.runtime.scope.IScope, java.lang.Object,
	 *      gama.gaml.types.IContainerType)
	 */
	@Override
	public V buildValue(final IScope scope, final Object object) {
		// If we pass a pair to this method, but the content type is not a pair,
		// then it is is interpreted as a key + a value by addValue()
		if (!FLAGS.CAST_CONTAINER_CONTENTS
				|| object instanceof IPair && !getGamlType().getContentType().isTranslatableInto(Types.PAIR))
			return (V) object;
		return (V) getGamlType().getContentType().cast(scope, object, null, false);
	}

	/**
	 * Method buildIndex()
	 *
	 * @see gama.api.types.misc.IContainer.ToSet#buildIndex(gama.api.runtime.scope.IScope, java.lang.Object,
	 *      gama.gaml.types.IContainerType)
	 */
	@Override
	public K buildIndex(final IScope scope, final Object object) {
		return FLAGS.CAST_CONTAINER_CONTENTS ? (K) getGamlType().getKeyType().cast(scope, object, null, false)
				: (K) object;
	}

	/**
	 * Iterable.
	 *
	 * @param scope
	 *            the scope
	 * @return the java.lang. iterable
	 */
	@Override
	public java.lang.Iterable<V> iterable(final IScope scope) {
		return values();
	}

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
	public V getFromIndicesList(final IScope scope, final IList<K> indices) throws GamaRuntimeException {
		if (indices == null || indices.isEmpty()) return null;
		return get(scope, indices.get(0));
		// We do not consider the case where multiple indices are used. Maybe
		// could be used in the
		// future to return a list of values ?
	}

	/**
	 * Contains.
	 *
	 * @param scope
	 *            the scope
	 * @param o
	 *            the o
	 * @return true, if successful
	 */
	@Override
	public boolean contains(final IScope scope, final Object o) {
		// AD: see Issue 918 and #2772
		return /* containsKey(o) || */containsValue(o);
	}

	/**
	 * Returns the list of values by default (NOT the list of pairs) Method listValue()
	 *
	 * @see gama.api.types.misc.IContainer#listValue(gama.api.runtime.scope.IScope)
	 */
	@Override
	public IList<V> listValue(final IScope scope, final IType contentsType, final boolean copy) {
		IType myContentsType = getGamlType().getContentType();
		if (GamaType.requiresContentTypeCasting(scope, contentsType, myContentsType, values()))
			return GamaListFactory.create(scope, contentsType, values());
		if (!copy) return GamaListFactory.wrap(contentsType, values());
		return GamaListFactory.createWithoutCasting(contentsType, values());
	}

	/**
	 * Matrix value.
	 *
	 * @param scope
	 *            the scope
	 * @param contentsType
	 *            the contents type
	 * @param copy
	 *            the copy
	 * @return the i matrix
	 * @throws GamaRuntimeException
	 *             the gama runtime exception
	 */
	@Override
	public IMatrix<?> matrixValue(final IScope scope, final IType<?> contentsType, final boolean copy)
			throws GamaRuntimeException {
		// No attempt to coerce the contentsType, as both keys and values should
		// be in the same matrix
		final IMatrix<?> matrix = GamaMatrixFactory.create(2, size(), contentsType);
		int i = 0;
		for (final Map.Entry entry : entrySet()) {
			matrix.set(scope, 0, i, GamaType.toType(scope, entry.getKey(), contentsType, false));
			matrix.set(scope, 1, i, GamaType.toType(scope, entry.getValue(), contentsType, false));
			i++;
		}
		return matrix;
	}

	/**
	 * Matrix value.
	 *
	 * @param scope
	 *            the scope
	 * @param contentsType
	 *            the contents type
	 * @param preferredSize
	 *            the preferred size
	 * @param copy
	 *            the copy
	 * @return the i matrix
	 * @throws GamaRuntimeException
	 *             the gama runtime exception
	 */
	@Override
	public IMatrix matrixValue(final IScope scope, final IType contentsType, final IPoint preferredSize,
			final boolean copy) throws GamaRuntimeException {
		return matrixValue(scope, contentsType, copy);
	}

	/**
	 * Serialize.
	 *
	 * @param includingBuiltIn
	 *            the including built in
	 * @return the string
	 */
	@Override
	public String serializeToGaml(final boolean includingBuiltIn) {
		return "map(" + getPairs().serializeToGaml(includingBuiltIn) + ")";
	}

	/**
	 * Map value.
	 *
	 * @param scope
	 *            the scope
	 * @param keyType
	 *            the key type
	 * @param contentsType
	 *            the contents type
	 * @param copy
	 *            the copy
	 * @return the i map
	 */
	@Override
	public IMap mapValue(final IScope scope, final IType keyType, final IType contentsType, final boolean copy) {
		final IType myKeyType = getGamlType().getKeyType();
		final IType myContentsType = getGamlType().getContentType();
		final boolean sameKey = keyType == myKeyType || (keyType != null && keyType.equals(myKeyType));
		final boolean sameVal =
				contentsType == myContentsType || (contentsType != null && contentsType.equals(myContentsType));
		// Fast path: non-container matching types (e.g. map<string, float> writeback coercion) never need
		// keySet()/values() view allocation or element scanning.
		if (!copy && sameKey && sameVal && (keyType == null || !keyType.isContainer())
				&& (contentsType == null || !contentsType.isContainer()))
			return this;
		final boolean empty = super.isEmpty();
		if (copy && empty) return GamaMapFactory.create(keyType, contentsType, 0, isOrdered());
		final boolean coerceKey = GamaType.requiresCasting(keyType, myKeyType)
				|| (keyType != null && keyType.isContainer()
						&& (!sameKey || (!empty && GamaType.requiresContentTypeCasting(scope, keyType, myKeyType,
								keySet()))));
		final boolean coerceValue = GamaType.requiresCasting(contentsType, myContentsType)
				|| (contentsType != null && contentsType.isContainer()
						&& (!sameVal || (!empty && GamaType.requiresContentTypeCasting(scope, contentsType,
								myContentsType, values()))));
		if (coerceKey || coerceValue) {
			final IMap result = GamaMapFactory.create(keyType, contentsType, size(), isOrdered());
			if (!empty) {
				// Use super.entrySet() so read-only coercion does not drop this map's small-map shadow cache.
				for (final Map.Entry<K, V> entry : super.entrySet()) {
					result.put(coerceKey ? result.buildIndex(scope, entry.getKey()) : entry.getKey(),
							coerceValue ? result.buildValue(scope, entry.getValue()) : entry.getValue());
				}
			}
			return result;
		}
		if (copy) return GamaMapFactory.createWithoutCasting(keyType, contentsType, this, isOrdered());
		if (!sameKey || !sameVal) return GamaMapFactory.wrap(keyType, contentsType, this);
		return this;

	}

	/**
	 * Copy.
	 *
	 * @param scope
	 *            the scope
	 * @return the i map
	 */
	@Override
	public IMap<K, V> copy(final IScope scope) {
		return createWithoutCasting((IType<K>) getGamlType().getKeyType(), (IType<V>) getGamlType().getContentType(),
				this, isOrdered());
	}

	/**
	 * Method put()
	 *
	 * @see gama.api.types.misc.IContainer#put(gama.api.runtime.scope.IScope, java.lang.Object, java.lang.Object)
	 */
	@Override
	public void setValueAtIndex(final IScope scope, final Object index, final V value) {
		final K key = buildIndex(scope, index);
		final V val = buildValue(scope, value);
		put(key, val);
	}

	/**
	 * Reverse.
	 *
	 * @param scope
	 *            the scope
	 * @return the i map
	 */

	@Override
	public GamaMap reverse(final IScope scope) {
		final GamaMap map = new GamaMap(size(), getGamlType().getContentType(), getGamlType().getKeyType());
		forEach((k, v) -> map.put(v, k));
		return map;
	}

	/**
	 * Method removeAll()
	 *
	 * @see gama.api.types.misc.IContainer#removeAll(gama.api.runtime.scope.IScope, java.lang.Object)
	 */
	@Override
	public void removeAllOccurrencesOfValue(final IScope scope, final Object value) {
		mutationVersion++;
		values().removeIf(v -> Objects.equal(value, v));
		syncSmallCacheFromSuper();
	}

	/**
	 * Method remove()
	 *
	 * @see gama.api.types.misc.IContainer#remove(gama.api.runtime.scope.IScope, java.lang.Object)
	 */
	@Override
	public void removeValue(final IScope scope, final Object value) {
		final java.util.Iterator<V> it = values().iterator();
		while (it.hasNext()) {
			if (Objects.equal(it.next(), value)) {
				mutationVersion++;
				it.remove();
				syncSmallCacheFromSuper();
				return;
			}
		}
	}

	/**
	 * Gets the keys.
	 *
	 * @return the keys
	 */
	@Override
	public IList<K> getKeys() {
		// See issue #2792. key can be used to modify the map...
		return GamaListFactory.<K> createWithoutCasting(getGamlType().getKeyType(), keySet());
	}

	/**
	 * Gets the values.
	 *
	 * @return the values
	 */
	@Override
	public IList<V> getValues() {
		IList<V> result = cachedValues;
		if (result == null) {
			result = GamaListFactory.<V> wrap((IType<V>) getGamlType().getContentType(), values());
			cachedValues = result;
		}
		return result;
	}

	/**
	 * Gets the.
	 *
	 * @param scope
	 *            the scope
	 * @param index
	 *            the index
	 * @return the v
	 * @throws GamaRuntimeException
	 *             the gama runtime exception
	 */
	@Override
	public V get(final IScope scope, final K index) throws GamaRuntimeException {
		return get(index);
	}

	/**
	 * Method setAll()
	 *
	 * @see gama.api.types.misc.IContainer#setAll(gama.api.runtime.scope.IScope, java.lang.Object)
	 */
	@Override
	public void setAllValues(final IScope scope, final V value) {
		replaceAll((k, v) -> value);
	}

	/**
	 * Gets the pairs.
	 *
	 * @return the pairs
	 */
	@Override
	public IPairList getPairs() {
		// FIXME: in the future, this method will be directly operating upon the
		// entry set (so as to avoir duplications). See IPair
		final GamaPairList pairs = new GamaPairList(this);
		forEach((key, value) -> pairs.add(
				GamaPairFactory.createWith(key, value, getGamlType().getKeyType(), getGamlType().getContentType())));
		return pairs;
	}

	/**
	 * For each pair.
	 *
	 * @param visitor
	 *            the visitor
	 * @return true, if successful
	 */
	@Override
	public boolean forEachPair(final BiConsumerWithPruning<K, V> visitor) {
		final int n = smallSize;
		if (n >= 0 && n == super.size()) {
			if (n > 0 && !visitor.process((K) k0, (V) v0)) return false;
			if (n > 1 && !visitor.process((K) k1, (V) v1)) return false;
			if (n > 2 && !visitor.process((K) k2, (V) v2)) return false;
			if (n > 3 && !visitor.process((K) k3, (V) v3)) return false;
			if (n > 4 && !visitor.process((K) k4, (V) v4)) return false;
			if (n > 5 && !visitor.process((K) k5, (V) v5)) return false;
			if (n > 6 && !visitor.process((K) k6, (V) v6)) return false;
			if (n > 7 && !visitor.process((K) k7, (V) v7)) return false;
			return true;
		}
		for (Entry<K, V> entry : super.entrySet()) {
			if (!visitor.process(entry.getKey(), entry.getValue())) return false;
		}
		return true;
	}

	/**
	 * For each value.
	 *
	 * @param visitor
	 *            the visitor
	 * @return true, if successful
	 */
	@Override
	public boolean forEachValue(final ConsumerWithPruning<? super V> visitor) {
		final int n = smallSize;
		if (n >= 0 && n == super.size()) {
			if (n > 0 && !visitor.process((V) v0)) return false;
			if (n > 1 && !visitor.process((V) v1)) return false;
			if (n > 2 && !visitor.process((V) v2)) return false;
			if (n > 3 && !visitor.process((V) v3)) return false;
			if (n > 4 && !visitor.process((V) v4)) return false;
			if (n > 5 && !visitor.process((V) v5)) return false;
			if (n > 6 && !visitor.process((V) v6)) return false;
			if (n > 7 && !visitor.process((V) v7)) return false;
			return true;
		}
		for (Entry<K, V> entry : super.entrySet()) { if (!visitor.process(entry.getValue())) return false; }
		return true;
	}

	/**
	 * For each key.
	 *
	 * @param visitor
	 *            the visitor
	 * @return true, if successful
	 */
	@Override
	public boolean forEachKey(final ConsumerWithPruning<K> visitor) {
		final int n = smallSize;
		if (n >= 0 && n == super.size()) {
			if (n > 0 && !visitor.process((K) k0)) return false;
			if (n > 1 && !visitor.process((K) k1)) return false;
			if (n > 2 && !visitor.process((K) k2)) return false;
			if (n > 3 && !visitor.process((K) k3)) return false;
			if (n > 4 && !visitor.process((K) k4)) return false;
			if (n > 5 && !visitor.process((K) k5)) return false;
			if (n > 6 && !visitor.process((K) k6)) return false;
			if (n > 7 && !visitor.process((K) k7)) return false;
			return true;
		}
		for (Entry<K, V> entry : super.entrySet()) { if (!visitor.process(entry.getKey())) return false; }
		return true;
	}

	/**
	 * To json.
	 *
	 * @author Alexis Drogoul (alexis.drogoul@ird.fr)
	 * @return the string
	 * @date 28 oct. 2023
	 */
	@Override
	public IJsonValue serializeToJson(final IJson json) {
		IJsonObject result = json.object();
		for (java.util.Map.Entry<K, V> entry : this.entrySet()) {
			result.add(entry.getKey().toString(), json.valueOf(entry.getValue()));
		}
		return result;
	}

	/**
	 * Compute runtime type.
	 *
	 * @param scope
	 *            the scope
	 * @return the i type
	 */
	@Override
	public IType<?> computeRuntimeType(final IScope scope) {
		return Types.MAP.of(getKeys().computeRuntimeType(scope).getContentType(),
				getValues().computeRuntimeType(scope).getContentType());
	}

}
