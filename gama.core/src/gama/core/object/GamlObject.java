/*******************************************************************************************************
 *
 * GamlObject.java, in gama.core, is part of the source code of the GAMA modeling and simulation platform (v.2025-03).
 *
 * (c) 2007-2025 UMI 209 UMMISCO IRD/SU & Partners (IRIT, MIAT, ESPACE-DEV, CTU)
 *
 * Visit https://github.com/gama-platform/gama for license information and contacts.
 *
 ********************************************************************************************************/
package gama.core.object;

import java.util.Map;
import java.util.Objects;

import gama.annotations.constants.IKeyword;
import gama.api.exceptions.GamaRuntimeException;
import gama.api.gaml.symbols.IVariable;
import gama.api.gaml.types.Types;
import gama.api.kernel.object.AttributeLayout;
import gama.api.kernel.object.AttributeStorageDiagnostics;
import gama.api.kernel.object.IClass;
import gama.api.kernel.object.IObject;
import gama.api.kernel.object.SlottedAttributesMap;
import gama.api.runtime.scope.IScope;
import gama.api.types.list.IList;
import gama.api.types.map.GamaMapFactory;
import gama.api.types.map.IMap;
import gama.api.utils.json.IJson;
import gama.api.utils.json.IJsonObject;
import gama.api.utils.json.IJsonValue;
import gama.core.util.json.JsonGamlObject;

/**
 *
 */
public class GamlObject implements IObject {

	/** Overflow map for undeclared/dynamic attributes (allocated lazily). */
	private IMap<String, Object> attributes;

	/**
	 * Slotted attribute storage (see {@link AttributeLayout}). The layout is the one of the species or class at
	 * creation time. Each array holds the values of one slot kind and is {@code null} when the layout has no slot of
	 * that kind, or when a generated subclass stores the slots as Java fields instead. {@code initMask} holds the
	 * initialization bits of the first 64 slots and {@code extraInitMask} those of the following ones.
	 */
	private final AttributeLayout attributeLayout;
	private final int[] intSlots;
	private final double[] doubleSlots;
	private final boolean[] boolSlots;
	private final Object[] objSlots;
	private long initMask;
	private final long[] extraInitMask;

	/** The species. */
	final IClass species;

	/** The hash code. */
	public final int hashCode;

	/** The index. */
	protected final int index;

	/**
	 * Instantiates a new gaml object.
	 *
	 * @param species
	 *            the species.
	 */
	public GamlObject(final IScope scope, final IClass species, final Map<String, Object> attributes) {
		this(species);
		initializeAttributesWithOwner(scope, attributes);
	}

	/**
	 * Allocates an object without initializing its GAML attributes. Used by Java-backed class constructors.
	 */
	protected GamlObject(final IClass species) {
		this(species, true);
	}

	/**
	 * Constructor for generated class subclasses storing slotted attributes as inline Java fields instead of backing
	 * slot arrays.
	 */
	protected GamlObject(final IClass species, final boolean allocateSlotArrays) {
		this.index = System.identityHashCode(this);
		this.hashCode = Objects.hash(species, index);
		this.species = species;
		final AttributeLayout layout = species != null ? species.getAttributeLayout() : AttributeLayout.EMPTY;
		this.attributeLayout = layout;
		if (allocateSlotArrays) {
			this.intSlots = layout.intCount() > 0 ? new int[layout.intCount()] : null;
			this.doubleSlots = layout.doubleCount() > 0 ? new double[layout.doubleCount()] : null;
			this.boolSlots = layout.boolCount() > 0 ? new boolean[layout.boolCount()] : null;
			this.objSlots = layout.objCount() > 0 ? new Object[layout.objCount()] : null;
		} else {
			this.intSlots = null;
			this.doubleSlots = null;
			this.boolSlots = null;
			this.objSlots = null;
		}
		this.extraInitMask = layout.totalCount() > 64 ? new long[(layout.totalCount() - 1) >>> 6] : null;
		if (AttributeStorageDiagnostics.ENABLED) { AttributeStorageDiagnostics.objectCreated(this); }
	}

	/**
	 * Copy.
	 *
	 * @param scope
	 *            the scope
	 * @return the gaml object
	 * @throws GamaRuntimeException
	 *             the gama runtime exception
	 */
	@Override
	public GamlObject copy(final IScope scope) throws GamaRuntimeException {
		final IMap<String, Object> values = GamaMapFactory.create();
		final IMap<String, Object> existing = getAttributes(false);
		if (existing != null) { values.putAll(existing); }
		for (final var variable : species.getVars()) { values.put(variable.getName(), variable.value(scope, this)); }
		final IObject copy = species.createInstance(scope, values);
		if (copy instanceof GamlObject object) return object;
		throw GamaRuntimeException.error("Cannot copy " + getSpeciesName() + " as a GamlObject", scope);
	}

	/**
	 * Serialize to gaml.
	 *
	 * @param includingBuiltIn
	 *            the including built in
	 * @return the string
	 */
	@Override
	public String serializeToGaml(final boolean includingBuiltIn) {
		final StringBuilder sb = new StringBuilder(30);
		sb.append(getSpeciesName()).append('(').append(index).append(')');
		return sb.toString();
	}

	@Override
	public String toString() {
		return serializeToGaml(true);
	}

	/**
	 * String value.
	 *
	 * @param scope
	 *            the scope
	 * @return the string
	 * @throws GamaRuntimeException
	 *             the gama runtime exception
	 */
	@Override
	public String stringValue(final IScope scope) throws GamaRuntimeException {
		return serializeToGaml(true);
	}

	/** Sets the initialization bit of a slot; used by the slot setters and by generated subclasses. */
	protected final void markSlotInitialized(final int bitIndex) {
		if (bitIndex < 64) {
			final long bit = 1L << bitIndex;
			if ((initMask & bit) == 0L) { initMask |= bit; }
		} else {
			final int word = (bitIndex >>> 6) - 1;
			final long bit = 1L << (bitIndex & 63);
			if ((extraInitMask[word] & bit) == 0L) { extraInitMask[word] |= bit; }
		}
	}

	/** Clears the initialization bit of a slot without touching its value. */
	protected final void clearSlotBit(final int bitIndex) {
		if (bitIndex < 64) {
			initMask &= ~(1L << bitIndex);
		} else {
			extraInitMask[(bitIndex >>> 6) - 1] &= ~(1L << (bitIndex & 63));
		}
	}

	private boolean hasAnyInitializedSlot() {
		if (initMask != 0L) return true;
		if (extraInitMask != null) {
			for (final long w : extraInitMask) { if (w != 0L) return true; }
		}
		return false;
	}

	@Override
	public AttributeLayout getAttributeLayout() { return attributeLayout; }

	@Override
	public boolean hasSlottedStorage() { return !attributeLayout.isEmpty(); }

	@Override
	public boolean isSlotInitialized(final int bitIndex) {
		if (bitIndex < 64) return (initMask & (1L << bitIndex)) != 0L;
		return extraInitMask != null && (extraInitMask[(bitIndex >>> 6) - 1] & (1L << (bitIndex & 63))) != 0L;
	}

	@Override
	public int getIntSlot(final int idx) { return intSlots[idx]; }

	@Override
	public void setIntSlot(final int idx, final int bitIndex, final int value) {
		intSlots[idx] = value;
		markSlotInitialized(bitIndex);
	}

	@Override
	public double getDoubleSlot(final int idx) { return doubleSlots[idx]; }

	@Override
	public void setDoubleSlot(final int idx, final int bitIndex, final double value) {
		doubleSlots[idx] = value;
		markSlotInitialized(bitIndex);
	}

	@Override
	public boolean getBoolSlot(final int idx) { return boolSlots[idx]; }

	@Override
	public void setBoolSlot(final int idx, final int bitIndex, final boolean value) {
		boolSlots[idx] = value;
		markSlotInitialized(bitIndex);
	}

	@Override
	public Object getObjSlot(final int idx) { return objSlots[idx]; }

	@Override
	public void setObjSlot(final int idx, final int bitIndex, final Object value) {
		objSlots[idx] = value;
		markSlotInitialized(bitIndex);
	}

	@Override
	public void clearSlot(final AttributeLayout.Slot slot) {
		clearSlotBit(slot.bitIndex());
		if (slot.kind() == AttributeLayout.SLOT_OBJECT) { objSlots[slot.typedIndex()] = null; }
	}

	@Override
	public IMap<String, Object> getOverflowAttributes(final boolean createIfNeeded) {
		if (attributes == null && createIfNeeded) { attributes = GamaMapFactory.create(Types.STRING, Types.NO_TYPE); }
		return attributes;
	}

	@Override
	public IMap<String, Object> getAttributes(final boolean createIfNeeded) {
		if (attributeLayout.isEmpty()) return getOverflowAttributes(createIfNeeded);
		if (!createIfNeeded && !hasAnyInitializedSlot() && attributes == null) return null;
		return GamaMapFactory.wrap(Types.STRING, Types.NO_TYPE, new SlottedAttributesMap(this));
	}

	@Override
	@Deprecated
	public Object getAttribute(final String key) {
		if (!attributeLayout.isEmpty()) {
			final AttributeLayout.Slot slot = attributeLayout.get(key);
			if (slot != null && isSlotInitialized(slot.bitIndex())) return getSlotBoxed(slot);
		}
		return attributes == null ? null : attributes.get(key);
	}

	@Override
	@Deprecated
	public Object getAttribute(final String key, final Object defaultValue) {
		if (!attributeLayout.isEmpty()) {
			final AttributeLayout.Slot slot = attributeLayout.get(key);
			if (slot != null && isSlotInitialized(slot.bitIndex())) return getSlotBoxed(slot);
		}
		return attributes == null ? defaultValue : attributes.getOrDefault(key, defaultValue);
	}

	@Override
	@Deprecated
	public boolean hasAttribute(final String key) {
		if (!attributeLayout.isEmpty()) {
			final AttributeLayout.Slot slot = attributeLayout.get(key);
			if (slot != null && isSlotInitialized(slot.bitIndex())) return true;
		}
		return attributes != null && attributes.containsKey(key);
	}

	@Override
	@Deprecated
	public void setAttribute(final String key, final Object value) {
		if (!attributeLayout.isEmpty()) {
			final AttributeLayout.Slot slot = attributeLayout.get(key);
			if (slot != null) {
				switch (slot.kind()) {
					case AttributeLayout.SLOT_INT -> {
						if (value instanceof Integer i) {
							setIntSlot(slot.typedIndex(), slot.bitIndex(), i);
							return;
						}
					}
					case AttributeLayout.SLOT_DOUBLE -> {
						if (value instanceof Double d) {
							setDoubleSlot(slot.typedIndex(), slot.bitIndex(), d);
							return;
						}
					}
					case AttributeLayout.SLOT_BOOL -> {
						if (value instanceof Boolean b) {
							setBoolSlot(slot.typedIndex(), slot.bitIndex(), b);
							return;
						}
					}
					default -> {
						setObjSlot(slot.typedIndex(), slot.bitIndex(), value);
						return;
					}
				}
				clearSlotBit(slot.bitIndex());
				getOverflowAttributes(true).put(key, value);
				return;
			}
		}
		getOverflowAttributes(true).put(key, value);
	}

	@Override
	public void forEachAttribute(final gama.api.utils.interfaces.BiConsumerWithPruning<String, Object> visitor) {
		if (visitor == null) return;
		if (!attributeLayout.isEmpty()) {
			final int total = attributeLayout.totalCount();
			for (int i = 0; i < total; i++) {
				final AttributeLayout.Slot slot = attributeLayout.getByBit(i);
				if (slot != null && isSlotInitialized(i)) {
					if (!visitor.process(slot.name(), getSlotBoxed(slot))) return;
				}
			}
		}
		final IMap<String, Object> att = attributes;
		if (att != null && !att.isEmpty()) {
			for (final Map.Entry<String, Object> entry : att.entrySet()) {
				if (!attributeLayout.isEmpty()) {
					final AttributeLayout.Slot slot = attributeLayout.get(entry.getKey());
					if (slot != null && isSlotInitialized(slot.bitIndex())) { continue; }
				}
				if (!visitor.process(entry.getKey(), entry.getValue())) return;
			}
		}
	}

	@Override
	public Object get(final IScope scope, final String index) throws GamaRuntimeException {
		return getAttribute(scope, index);
	}

	@Override
	public Object getFromIndicesList(final IScope scope, final IList<String> indices) throws GamaRuntimeException {
		return IObject.super.getFromIndicesList(scope, indices);
	}

	@Override
	public IClass getSpecies() { return species; }

	@Override
	@Deprecated
	public Object getDirectVarValue(final IScope scope, final String s) throws GamaRuntimeException {
		final IVariable var = getSpecies().getVar(s);
		return var == null ? null : var.value(scope, this);
	}

	@Override
	@Deprecated
	public void setDirectVarValue(final IScope scope, final String s, final Object v) throws GamaRuntimeException {
		final IVariable var = getSpecies().getVar(s);
		if (var != null) { var.setVal(scope, this, v); }
	}

	@Override
	public boolean isInstanceOf(final IClass s, final boolean direct) {
		if (IKeyword.OBJECT.equals(s.getName())) return true;
		final IClass species = getSpecies();
		if (species == s) return true;
		if (!direct) return species.extendsClassOrSpecies(s);
		return false;
	}

	/**
	 * Serialize to json.
	 *
	 * @param json
	 *            the json
	 * @return the json value
	 */
	@Override
	public IJsonValue serializeToJson(final IJson json) {
		JsonGamlObject obj = new JsonGamlObject(species.getName(), json);
		IJsonObject atts = json.object();
		obj.add("attributes", atts);
		forEachAttribute((key, val) -> {
			atts.add(key, json.valueOf(val));
			return true;
		});
		obj.add("attributes", atts);
		return obj;
	}

}