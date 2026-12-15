/*******************************************************************************************************
 *
 * AttributeLayout.java, in gama.api, is part of the source code of the GAMA modeling and simulation platform
 * (v.2025-03).
 *
 * (c) 2007-2026 UMI 209 UMMISCO IRD/SU & Partners (IRIT, MIAT, ESPACE-DEV, CTU)
 *
 * Visit https://github.com/gama-platform/gama for license information and contacts.
 *
 ********************************************************************************************************/
package gama.api.kernel.object;

import java.util.Arrays;
import java.util.Collection;
import java.util.Collections;
import java.util.HashMap;
import java.util.Map;

import gama.api.gaml.symbols.IVariable;
import gama.api.gaml.types.IType;
import gama.api.gaml.variables.AttributeDeclaration;

/**
 * Immutable compile-time slot layout for declared attributes of a GAML species or class.
 *
 * <p>
 * Plain stored attributes (without custom Java getters/setters or {@code function:} facets) are assigned fixed indices
 * in type-segregated arrays ({@code int[]}, {@code double[]}, {@code boolean[]}, {@code Object[]}) on
 * {@code MinimalAgent} and {@code GamlObject}. Layouts are prefix-preserving across species/class inheritance so that
 * any slot index valid on a parent type remains valid on every subtype that keeps the attribute with the same kind.
 * </p>
 */
public final class AttributeLayout {

	/** Sentinel indicating an attribute is not stored in a typed slot. */
	public static final byte SLOT_NONE = -1;

	/** Typed slot storing primitive {@code int} values. */
	public static final byte SLOT_INT = 0;

	/** Typed slot storing primitive {@code double} values. */
	public static final byte SLOT_DOUBLE = 1;

	/** Typed slot storing primitive {@code boolean} values. */
	public static final byte SLOT_BOOL = 2;

	/** Typed slot storing reference {@code Object} values. */
	public static final byte SLOT_OBJECT = 3;

	/** Descriptor for a single slotted attribute. */
	public record Slot(String name, byte kind, int typedIndex, int bitIndex) {}

	/** Shared empty layout for species/classes without slotted attributes. */
	public static final AttributeLayout EMPTY = new AttributeLayout(0, 0, 0, 0, 0, new Slot[0], Collections.emptyMap());

	private final int intCount;
	private final int doubleCount;
	private final int boolCount;
	private final int objCount;
	private final int totalCount;
	private final Slot[] slotsByBit;
	private final Map<String, Slot> byName;

	private AttributeLayout(final int intCount, final int doubleCount, final int boolCount, final int objCount,
			final int totalCount, final Slot[] slotsByBit, final Map<String, Slot> byName) {
		this.intCount = intCount;
		this.doubleCount = doubleCount;
		this.boolCount = boolCount;
		this.objCount = objCount;
		this.totalCount = totalCount;
		this.slotsByBit = slotsByBit;
		this.byName = byName;
	}

	/**
	 * Builds a layout for {@code vars}, preserving slot indices from {@code parentLayout} wherever inherited attributes
	 * remain slottable with the same storage kind. Also binds slot coordinates onto each slotted
	 * {@link AttributeDeclaration}.
	 */
	public static AttributeLayout build(final AttributeLayout parentLayout, final Collection<IVariable> vars) {
		if (vars == null || vars.isEmpty()) return parentLayout == null ? EMPTY : parentLayout;

		int intCount = parentLayout != null ? parentLayout.intCount : 0;
		int doubleCount = parentLayout != null ? parentLayout.doubleCount : 0;
		int boolCount = parentLayout != null ? parentLayout.boolCount : 0;
		int objCount = parentLayout != null ? parentLayout.objCount : 0;
		int totalCount = parentLayout != null ? parentLayout.totalCount : 0;

		final Map<String, AttributeDeclaration> slottable = new HashMap<>(vars.size() * 2);
		for (final IVariable v : vars) {
			if (v instanceof AttributeDeclaration ad && ad.isSlottable()) { slottable.put(ad.getName(), ad); }
		}
		if (slottable.isEmpty()) return EMPTY;

		final Map<String, Slot> byName = new HashMap<>(slottable.size() * 2);
		Slot[] slotsByBit = new Slot[totalCount + slottable.size()];

		// Preserve parent slot coordinates so polymorphic access on parent species stays valid on sub-species.
		if (parentLayout != null && parentLayout.totalCount > 0) {
			for (int i = 0; i < parentLayout.totalCount; i++) {
				final Slot ps = parentLayout.slotsByBit[i];
				if (ps == null) { continue; }
				final AttributeDeclaration childVar = slottable.get(ps.name);
				if (childVar != null && slotKindFor(childVar) == ps.kind) {
					childVar.assignSlot(ps.kind, ps.typedIndex, ps.bitIndex);
					byName.put(ps.name, ps);
					slotsByBit[ps.bitIndex] = ps;
				}
			}
		}

		// Assign fresh slots to newly declared attributes (or redefined attributes whose storage kind changed).
		for (final IVariable v : vars) {
			if (!(v instanceof AttributeDeclaration ad) || !ad.isSlottable()) { continue; }
			final String name = ad.getName();
			if (byName.containsKey(name)) { continue; }
			final byte kind = slotKindFor(ad);
			final int typedIndex = switch (kind) {
				case SLOT_INT -> intCount++;
				case SLOT_DOUBLE -> doubleCount++;
				case SLOT_BOOL -> boolCount++;
				default -> objCount++;
			};
			final int bitIndex = totalCount++;
			if (bitIndex >= slotsByBit.length) { slotsByBit = Arrays.copyOf(slotsByBit, bitIndex + 8); }
			final Slot slot = new Slot(name, kind, typedIndex, bitIndex);
			ad.assignSlot(kind, typedIndex, bitIndex);
			byName.put(name, slot);
			slotsByBit[bitIndex] = slot;
		}

		if (byName.isEmpty()) return EMPTY;
		return new AttributeLayout(intCount, doubleCount, boolCount, objCount, totalCount,
				Arrays.copyOf(slotsByBit, totalCount), byName);
	}

	private static byte slotKindFor(final AttributeDeclaration ad) {
		final IType<?> t = ad.getType();
		if (t == null) return SLOT_OBJECT;
		return switch (t.id()) {
			case IType.INT -> SLOT_INT;
			case IType.FLOAT -> SLOT_DOUBLE;
			case IType.BOOL -> SLOT_BOOL;
			default -> SLOT_OBJECT;
		};
	}

	public int intCount() { return intCount; }

	public int doubleCount() { return doubleCount; }

	public int boolCount() { return boolCount; }

	public int objCount() { return objCount; }

	public int totalCount() { return totalCount; }

	public boolean isEmpty() { return byName.isEmpty(); }

	public Slot get(final String name) { return byName.get(name); }

	public Slot getByBit(final int bitIndex) {
		return bitIndex >= 0 && bitIndex < totalCount ? slotsByBit[bitIndex] : null;
	}

	/** Returns true when {@code bitIndex} exists in this layout with the expected storage {@code kind}. */
	public boolean matches(final int bitIndex, final byte kind) {
		if (bitIndex < 0 || bitIndex >= totalCount) return false;
		final Slot s = slotsByBit[bitIndex];
		return s != null && s.kind == kind;
	}
}
