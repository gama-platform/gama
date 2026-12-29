/*******************************************************************************************************
 *
 * GamaFloatList.java, in gama.api, is part of the source code of the GAMA modeling and simulation platform
 * (v.2025-03).
 *
 * (c) 2007-2026 UMI 209 UMMISCO IRD/SU & Partners (IRIT, MIAT, ESPACE-DEV, CTU)
 *
 * Visit https://github.com/gama-platform/gama for license information and contacts.
 *
 ********************************************************************************************************/
package gama.api.types.list;

import java.util.AbstractList;
import java.util.Arrays;
import java.util.BitSet;
import java.util.Collection;
import java.util.Comparator;
import java.util.Objects;
import java.util.RandomAccess;

import gama.api.exceptions.GamaRuntimeException;
import gama.api.gaml.types.Cast;
import gama.api.gaml.types.GamaFloatType;
import gama.api.gaml.types.GamaType;
import gama.api.gaml.types.IContainerType;
import gama.api.gaml.types.IType;
import gama.api.gaml.types.Types;
import gama.api.runtime.scope.IScope;
import gama.api.types.misc.IContainer;
import gama.dev.FLAGS;
import one.util.streamex.StreamEx;

/**
 * Primitive {@code double[]}-backed implementation of {@link IList} for {@code list<float>}.
 *
 * <p>
 * Eliminates per-element {@link Double} heap boxing and cuts memory footprint by ~3.5x compared to
 * {@code ArrayList<Double>}. A lazy {@link BitSet} preserves {@code null} elements and a lazy {@code Object[]} spill
 * preserves exact GAML semantics if raw Java code ever inserts a non-{@link Double} object (e.g., mixed
 * {@code [1, 2.5]} list literals before casting), with zero overhead in the common pure-primitive case.
 * </p>
 */
@SuppressWarnings ({ "unchecked", "rawtypes" })
public final class GamaFloatList extends AbstractList<Object> implements IList<Object>, RandomAccess {

	private static final double[] EMPTY = new double[0];

	private final IContainerType<?> type;
	private double[] data;
	/** Lazily allocated only if raw Java code inserts a non-Double element (e.g. Integer inside mixed literal). */
	private Object[] overflow;
	private int size;
	/** Lazily allocated only if a {@code null} element is ever inserted while in primitive mode. */
	private BitSet nulls;

	GamaFloatList(final int initialCapacity) {
		this(Types.FLOAT.getListType(), initialCapacity);
	}

	GamaFloatList(final IContainerType<?> listType, final int initialCapacity) {
		this.type = listType == null ? Types.FLOAT.getListType() : listType;
		this.data = initialCapacity > 0 ? new double[initialCapacity] : EMPTY;
	}

	private GamaFloatList(final IContainerType<?> listType, final double[] data, final int size, final BitSet nulls) {
		this.type = listType;
		this.data = data;
		this.size = size;
		this.nulls = nulls;
	}

	/** Package-internal zero-copy factory taking ownership of a freshly allocated array. */
	static GamaFloatList wrapOwned(final double[] owned) {
		return new GamaFloatList(Types.FLOAT.getListType(), owned, owned.length, null);
	}

	/** Creates a primitive list populated from a copy of {@code source} with zero boxing. */
	public static GamaFloatList fromArray(final double[] source) {
		if (source == null || source.length == 0) return new GamaFloatList(0);
		return new GamaFloatList(Types.FLOAT.getListType(), Arrays.copyOf(source, source.length), source.length, null);
	}

	/** Creates a primitive list of length {@code count} filled with {@code value} with zero boxing. */
	public static GamaFloatList filled(final int count, final double value) {
		if (count <= 0) return new GamaFloatList(0);
		final double[] arr = new double[count];
		if (Double.doubleToRawLongBits(value) != 0L) { Arrays.fill(arr, value); }
		return new GamaFloatList(Types.FLOAT.getListType(), arr, count, null);
	}

	// -------------------------------------------------------------------------
	// Primitive unboxed API
	// -------------------------------------------------------------------------

	/** Returns {@code true} when backed purely by non-null {@code double[]} storage (fast-path eligible). */
	public boolean isPrimitive() { return overflow == null && (nulls == null || nulls.isEmpty()); }

	/** Returns {@code true} if any element is {@code null} or non-primitive. */
	public boolean hasNulls() { return overflow != null || (nulls != null && !nulls.isEmpty()); }

	/**
	 * Returns the backing primitive array (valid elements occupy {@code [0 .. size() - 1]}) when
	 * {@link #isPrimitive()} is {@code true}. Callers must not mutate the array directly.
	 */
	public double[] rawArray() { return data; }

	/** Returns the unboxed {@code double} at {@code index}. */
	public double getDouble(final int index) {
		Objects.checkIndex(index, size);
		if (overflow != null) {
			final Object v = overflow[index];
			return v instanceof Number n ? n.doubleValue() : 0.0;
		}
		return data[index];
	}

	/** Appends an unboxed {@code double} without boxing. */
	public void addDouble(final double value) {
		if (overflow != null) {
			ensureOverflowCapacity(size + 1);
			overflow[size++] = Double.valueOf(value);
			modCount++;
			return;
		}
		ensureCapacity(size + 1);
		data[size++] = value;
		modCount++;
	}

	/** Inserts an unboxed {@code double} at {@code index} without boxing. */
	public void addDouble(final int index, final double value) {
		if (index < 0 || index > size) throw new IndexOutOfBoundsException("Index: " + index + ", Size: " + size);
		if (overflow != null) {
			ensureOverflowCapacity(size + 1);
			final int moved = size - index;
			if (moved > 0) { System.arraycopy(overflow, index, overflow, index + 1, moved); }
			overflow[index] = Double.valueOf(value);
			size++;
			modCount++;
			return;
		}
		ensureCapacity(size + 1);
		final int moved = size - index;
		if (moved > 0) {
			System.arraycopy(data, index, data, index + 1, moved);
			if (nulls != null) { shiftNullsRight(index, 1); }
		}
		data[index] = value;
		if (nulls != null) { nulls.clear(index); }
		size++;
		modCount++;
	}

	/** Replaces the element at {@code index} with an unboxed {@code double}. */
	public double setDouble(final int index, final double value) {
		Objects.checkIndex(index, size);
		if (overflow != null) {
			final Object prev = overflow[index];
			overflow[index] = Double.valueOf(value);
			return prev instanceof Number n ? n.doubleValue() : 0.0;
		}
		final double old = data[index];
		data[index] = value;
		if (nulls != null) { nulls.clear(index); }
		return old;
	}

	/** Bulk-appends {@code len} primitive doubles from {@code src} starting at {@code offset}. */
	public void addAllDoubles(final double[] src, final int offset, final int len) {
		if (len <= 0) return;
		if (overflow != null) {
			ensureOverflowCapacity(size + len);
			for (int i = 0; i < len; i++) { overflow[size + i] = Double.valueOf(src[offset + i]); }
			size += len;
			modCount++;
			return;
		}
		ensureCapacity(size + len);
		System.arraycopy(src, offset, data, size, len);
		size += len;
		modCount++;
	}

	/** Unboxed sum of all non-null elements. */
	public double sumDouble() {
		double sum = 0.0;
		final double[] arr = data;
		final int n = size;
		if (overflow != null) {
			for (int i = 0; i < n; i++) { if (overflow[i] instanceof Number num) { sum += num.doubleValue(); } }
		} else if (nulls == null) {
			for (int i = 0; i < n; i++) { sum += arr[i]; }
		} else {
			for (int i = 0; i < n; i++) { if (!nulls.get(i)) { sum += arr[i]; } }
		}
		return sum;
	}

	/** Unboxed minimum of all elements (caller verifies {@code isPrimitive() && size > 0}). */
	public double minDouble() {
		final double[] arr = data;
		double m = arr[0];
		for (int i = 1, n = size; i < n; i++) {
			final double v = arr[i];
			if (Double.compare(v, m) < 0) { m = v; }
		}
		return m;
	}

	/** Unboxed maximum of all elements (caller verifies {@code isPrimitive() && size > 0}). */
	public double maxDouble() {
		final double[] arr = data;
		double m = arr[0];
		for (int i = 1, n = size; i < n; i++) {
			final double v = arr[i];
			if (Double.compare(v, m) > 0) { m = v; }
		}
		return m;
	}

	/** Zero-boxing primitive slice matching {@code copy_between(list, begin, end)} clamping semantics. */
	public GamaFloatList copyBetween(final int begin, final int end) {
		final int b = begin < 0 ? 0 : begin;
		final int e = end > size ? size : end;
		final int len = b < e ? e - b : 0;
		final GamaFloatList out = new GamaFloatList(len);
		if (len > 0) { out.addAllDoubles(data, b, len); }
		return out;
	}

	/** Fast primitive equality against another {@link GamaFloatList} matching {@link Double#equals} semantics. */
	public boolean equalsDoubles(final GamaFloatList other) {
		if (this == other) return true;
		if (size != other.size) return false;
		if (overflow != null || other.overflow != null) return GamaListFactory.equals(this, other);
		final boolean n1 = nulls != null && !nulls.isEmpty();
		final boolean n2 = other.nulls != null && !other.nulls.isEmpty();
		if (!n1 && !n2) return Arrays.equals(data, 0, size, other.data, 0, size);
		if (n1 != n2) return false;
		for (int i = 0; i < size; i++) {
			final boolean b1 = nulls.get(i);
			final boolean b2 = other.nulls.get(i);
			if (b1 != b2) return false;
			if (!b1 && Double.doubleToLongBits(data[i]) != Double.doubleToLongBits(other.data[i])) return false;
		}
		return true;
	}

	// -------------------------------------------------------------------------
	// Capacity, spill & null-bitset helpers
	// -------------------------------------------------------------------------

	private void spillToObjects(final int minCapacity) {
		final int cap = Math.max(Math.max(4, minCapacity), size);
		final Object[] arr = new Object[cap];
		for (int i = 0; i < size; i++) {
			arr[i] = nulls != null && nulls.get(i) ? null : Double.valueOf(data[i]);
		}
		overflow = arr;
		data = EMPTY;
		nulls = null;
	}

	private void ensureCapacity(final int minCapacity) {
		if (minCapacity <= data.length) return;
		final int oldCap = data.length;
		int newCap = oldCap == 0 ? Math.max(4, minCapacity) : oldCap + (oldCap >> 1);
		if (newCap < minCapacity) { newCap = minCapacity; }
		data = Arrays.copyOf(data, newCap);
	}

	private void ensureOverflowCapacity(final int minCapacity) {
		if (minCapacity <= overflow.length) return;
		final int oldCap = overflow.length;
		int newCap = oldCap == 0 ? Math.max(4, minCapacity) : oldCap + (oldCap >> 1);
		if (newCap < minCapacity) { newCap = minCapacity; }
		overflow = Arrays.copyOf(overflow, newCap);
	}

	private void markNull(final int index) {
		if (nulls == null) { nulls = new BitSet(); }
		nulls.set(index);
	}

	private void shiftNullsRight(final int index, final int delta) {
		for (int i = size - 1; i >= index; i--) {
			if (nulls.get(i)) {
				nulls.set(i + delta);
			} else {
				nulls.clear(i + delta);
			}
		}
		nulls.clear(index, index + delta);
	}

	private void shiftNullsLeft(final int fromIndex, final int toIndex) {
		final int delta = toIndex - fromIndex;
		for (int i = toIndex; i < size; i++) {
			if (nulls.get(i)) {
				nulls.set(i - delta);
			} else {
				nulls.clear(i - delta);
			}
		}
		nulls.clear(size - delta, size);
	}

	// -------------------------------------------------------------------------
	// List implementation
	// -------------------------------------------------------------------------

	@Override
	public int size() { return size; }

	@Override
	public boolean isEmpty() { return size == 0; }

	@Override
	public Object get(final int index) {
		Objects.checkIndex(index, size);
		if (overflow != null) return overflow[index];
		if (nulls != null && nulls.get(index)) return null;
		return Double.valueOf(data[index]);
	}

	@Override
	public Object set(final int index, final Object element) {
		Objects.checkIndex(index, size);
		if (overflow != null) {
			final Object old = overflow[index];
			overflow[index] = element;
			return old;
		}
		final Object old = nulls != null && nulls.get(index) ? null : Double.valueOf(data[index]);
		if (element instanceof Double dv) {
			data[index] = dv.doubleValue();
			if (nulls != null) { nulls.clear(index); }
		} else if (element == null) {
			data[index] = 0.0;
			markNull(index);
		} else {
			spillToObjects(size);
			overflow[index] = element;
		}
		return old;
	}

	@Override
	public boolean add(final Object element) {
		if (overflow != null) {
			ensureOverflowCapacity(size + 1);
			overflow[size++] = element;
			modCount++;
			return true;
		}
		if (element instanceof Double dv) {
			ensureCapacity(size + 1);
			data[size++] = dv.doubleValue();
			modCount++;
		} else if (element == null) {
			ensureCapacity(size + 1);
			data[size] = 0.0;
			markNull(size);
			size++;
			modCount++;
		} else {
			spillToObjects(size + 1);
			overflow[size++] = element;
			modCount++;
		}
		return true;
	}

	@Override
	public void add(final int index, final Object element) {
		if (index < 0 || index > size) throw new IndexOutOfBoundsException("Index: " + index + ", Size: " + size);
		if (overflow != null) {
			ensureOverflowCapacity(size + 1);
			final int moved = size - index;
			if (moved > 0) { System.arraycopy(overflow, index, overflow, index + 1, moved); }
			overflow[index] = element;
			size++;
			modCount++;
			return;
		}
		if (element instanceof Double dv) {
			addDouble(index, dv.doubleValue());
		} else if (element == null) {
			ensureCapacity(size + 1);
			final int moved = size - index;
			if (moved > 0) {
				System.arraycopy(data, index, data, index + 1, moved);
				if (nulls != null) { shiftNullsRight(index, 1); }
			}
			data[index] = 0.0;
			markNull(index);
			size++;
			modCount++;
		} else {
			spillToObjects(size + 1);
			final int moved = size - index;
			if (moved > 0) { System.arraycopy(overflow, index, overflow, index + 1, moved); }
			overflow[index] = element;
			size++;
			modCount++;
		}
	}

	@Override
	public Object remove(final int index) {
		Objects.checkIndex(index, size);
		if (overflow != null) {
			final Object old = overflow[index];
			final int moved = size - index - 1;
			if (moved > 0) { System.arraycopy(overflow, index + 1, overflow, index, moved); }
			overflow[--size] = null;
			modCount++;
			return old;
		}
		final Object old = nulls != null && nulls.get(index) ? null : Double.valueOf(data[index]);
		final int moved = size - index - 1;
		if (moved > 0) { System.arraycopy(data, index + 1, data, index, moved); }
		if (nulls != null) { shiftNullsLeft(index, index + 1); }
		size--;
		modCount++;
		return old;
	}

	@Override
	protected void removeRange(final int fromIndex, final int toIndex) {
		if (fromIndex == toIndex) return;
		if (overflow != null) {
			final int moved = size - toIndex;
			if (moved > 0) { System.arraycopy(overflow, toIndex, overflow, fromIndex, moved); }
			final int newSize = size - (toIndex - fromIndex);
			Arrays.fill(overflow, newSize, size, null);
			size = newSize;
			modCount++;
			return;
		}
		final int moved = size - toIndex;
		if (moved > 0) { System.arraycopy(data, toIndex, data, fromIndex, moved); }
		if (nulls != null) { shiftNullsLeft(fromIndex, toIndex); }
		size -= toIndex - fromIndex;
		modCount++;
	}

	@Override
	public void clear() {
		if (overflow != null) {
			Arrays.fill(overflow, 0, size, null);
			overflow = null;
		}
		size = 0;
		nulls = null;
		modCount++;
	}

	@Override
	public boolean addAll(final Collection<?> c) {
		if (c == null || c.isEmpty()) return false;
		if (overflow == null && c instanceof GamaFloatList other && other.overflow == null) {
			final int n = other.size;
			ensureCapacity(size + n);
			System.arraycopy(other.data, 0, data, size, n);
			if (other.nulls != null && !other.nulls.isEmpty()) {
				if (nulls == null) { nulls = new BitSet(); }
				for (int i = other.nulls.nextSetBit(0); i >= 0 && i < n; i = other.nulls.nextSetBit(i + 1)) {
					nulls.set(size + i);
				}
			}
			size += n;
			modCount++;
			return true;
		}
		if (overflow == null) { ensureCapacity(size + c.size()); } else { ensureOverflowCapacity(size + c.size()); }
		return super.addAll(c);
	}

	@Override
	public int indexOf(final Object o) {
		if (overflow != null) {
			for (int i = 0; i < size; i++) { if (Objects.equals(overflow[i], o)) return i; }
			return -1;
		}
		if (o == null) {
			if (nulls == null) return -1;
			final int bit = nulls.nextSetBit(0);
			return bit >= 0 && bit < size ? bit : -1;
		}
		if (!(o instanceof Double dv)) return -1;
		final long bits = Double.doubleToLongBits(dv.doubleValue());
		final double[] arr = data;
		final int n = size;
		if (nulls == null) {
			for (int i = 0; i < n; i++) { if (Double.doubleToLongBits(arr[i]) == bits) return i; }
		} else {
			for (int i = 0; i < n; i++) { if (!nulls.get(i) && Double.doubleToLongBits(arr[i]) == bits) return i; }
		}
		return -1;
	}

	@Override
	public int lastIndexOf(final Object o) {
		if (overflow != null) {
			for (int i = size - 1; i >= 0; i--) { if (Objects.equals(overflow[i], o)) return i; }
			return -1;
		}
		if (o == null) {
			if (nulls == null) return -1;
			for (int i = size - 1; i >= 0; i--) { if (nulls.get(i)) return i; }
			return -1;
		}
		if (!(o instanceof Double dv)) return -1;
		final long bits = Double.doubleToLongBits(dv.doubleValue());
		final double[] arr = data;
		if (nulls == null) {
			for (int i = size - 1; i >= 0; i--) { if (Double.doubleToLongBits(arr[i]) == bits) return i; }
		} else {
			for (int i = size - 1; i >= 0; i--) {
				if (!nulls.get(i) && Double.doubleToLongBits(arr[i]) == bits) return i;
			}
		}
		return -1;
	}

	@Override
	public boolean contains(final Object o) { return indexOf(o) >= 0; }

	@Override
	public void sort(final Comparator<? super Object> c) {
		if (c == null && isPrimitive()) {
			Arrays.sort(data, 0, size);
			modCount++;
			return;
		}
		super.sort(c);
	}

	// -------------------------------------------------------------------------
	// IList overrides
	// -------------------------------------------------------------------------

	@Override
	public IContainerType<?> getGamlType() { return type; }

	@Override
	public Object buildValue(final IScope scope, final Object object) {
		if (object instanceof Double dv) return dv;
		if (object instanceof Integer iv) return Double.valueOf(iv.doubleValue());
		if (!FLAGS.CAST_CONTAINER_CONTENTS) return object;
		return GamaFloatType.staticCast(scope, object, null, false);
	}

	@Override
	public StreamEx<Object> stream(final IScope scope) { return StreamEx.of(this); }

	@Override
	public boolean equals(final Object other) {
		if (other == this) return true;
		if (other instanceof GamaFloatList fl) return equalsDoubles(fl);
		if (!(other instanceof IList)) return false;
		return GamaListFactory.equals(this, (IList) other);
	}

	@Override
	public IList<Object> copy(final IScope scope) {
		if (overflow != null) {
			final GamaFloatList c = new GamaFloatList(type, 0);
			c.overflow = Arrays.copyOf(overflow, size);
			c.size = size;
			return c;
		}
		return new GamaFloatList(type, size == 0 ? EMPTY : Arrays.copyOf(data, size), size,
				nulls != null && !nulls.isEmpty() ? (BitSet) nulls.clone() : null);
	}

	@Override
	public IContainer<Integer, Object> reverse(final IScope scope) {
		if (overflow != null) return IList.super.reverse(scope);
		final int n = size;
		if (n == 0) return new GamaFloatList(type, 0);
		final double[] rev = new double[n];
		for (int i = 0; i < n; i++) { rev[i] = data[n - 1 - i]; }
		BitSet revNulls = null;
		if (nulls != null && !nulls.isEmpty()) {
			revNulls = new BitSet();
			for (int i = nulls.nextSetBit(0); i >= 0 && i < n; i = nulls.nextSetBit(i + 1)) {
				revNulls.set(n - 1 - i);
			}
		}
		return new GamaFloatList(type, rev, n, revNulls);
	}

	@Override
	public IList<Object> listValue(final IScope scope, final IType contentsType, final boolean copy) {
		final IType myContentsType = type.getContentType();
		if (contentsType == null || contentsType == Types.NO_TYPE) {
			if (copy) {
				final GamaList res = new GamaList<>(size, Types.NO_TYPE);
				res.addAll(this);
				return res;
			}
			return GamaListFactory.wrap(Types.NO_TYPE, this);
		}
		if (contentsType.id() == IType.FLOAT && overflow == null) return copy ? copy(scope) : this;
		if (contentsType.id() == IType.INT && isPrimitive()) {
			final int[] dst = new int[size];
			for (int i = 0; i < size; i++) { dst[i] = (int) data[i]; }
			return GamaIntList.wrapOwned(dst);
		}
		if (!GamaType.requiresContentTypeCasting(scope, contentsType, myContentsType, this)) {
			if (copy) {
				final IList res = GamaListFactory.create(contentsType, size);
				res.addAll(this);
				return res;
			}
			if (!contentsType.equals(myContentsType)) return GamaListFactory.wrap(contentsType, this);
			return this;
		}
		final IList clone = GamaListFactory.create(contentsType, size);
		for (int i = 0; i < size; i++) { clone.addValue(scope, get(i)); }
		return clone;
	}

	@Override
	public void removeAllOccurrencesOfValue(final IScope scope, final Object value) {
		if (size == 0) return;
		if (overflow != null) {
			int w = 0;
			for (int r = 0; r < size; r++) {
				if (!Objects.equals(overflow[r], value)) { overflow[w++] = overflow[r]; }
			}
			if (w != size) {
				Arrays.fill(overflow, w, size, null);
				size = w;
				modCount++;
			}
			return;
		}
		if (value == null) {
			if (nulls == null || nulls.isEmpty()) return;
			int w = 0;
			for (int r = 0; r < size; r++) {
				if (!nulls.get(r)) { data[w++] = data[r]; }
			}
			size = w;
			nulls = null;
			modCount++;
			return;
		}
		if (!(value instanceof Double dv)) return;
		final long targetBits = Double.doubleToLongBits(dv.doubleValue());
		int w = 0;
		if (nulls == null) {
			for (int r = 0; r < size; r++) {
				if (Double.doubleToLongBits(data[r]) != targetBits) { data[w++] = data[r]; }
			}
		} else {
			final BitSet nextNulls = new BitSet();
			for (int r = 0; r < size; r++) {
				if (nulls.get(r)) {
					data[w] = 0.0;
					nextNulls.set(w++);
				} else if (Double.doubleToLongBits(data[r]) != targetBits) {
					data[w++] = data[r];
				}
			}
			nulls = nextNulls.isEmpty() ? null : nextNulls;
		}
		if (w != size) {
			size = w;
			modCount++;
		}
	}

	@Override
	public IType<?> computeRuntimeType(final IScope scope) {
		if (size > 0 && isPrimitive()) return type;
		return IList.super.computeRuntimeType(scope);
	}

	@Override
	public Object getFromIndicesList(final IScope scope, final IList indices) throws GamaRuntimeException {
		if (indices == null || indices.isEmpty()) return null;
		return get(scope, Cast.asInt(scope, indices.get(0)));
	}

}
