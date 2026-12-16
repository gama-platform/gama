/*******************************************************************************************************
 *
 * AttributeStorageDiagnostics.java, in gama.api, is part of the source code of the GAMA modeling and simulation platform
 * (v.2025-03).
 *
 * (c) 2007-2026 UMI 209 UMMISCO IRD/SU & Partners (IRIT, MIAT, ESPACE-DEV, CTU)
 *
 * Visit https://github.com/gama-platform/gama for license information and contacts.
 *
 ********************************************************************************************************/
package gama.api.kernel.object;

import java.lang.ref.ReferenceQueue;
import java.lang.ref.WeakReference;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashSet;
import java.util.IdentityHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicLongArray;
import java.util.concurrent.atomic.LongAccumulator;
import java.util.concurrent.atomic.LongAdder;

import gama.api.compilation.descriptions.IDescription;
import gama.api.gaml.symbols.IVariable;
import gama.api.gaml.variables.AttributeDeclaration;
import gama.api.kernel.agent.IAgent;
import gama.api.kernel.skill.ISkill;
import gama.api.kernel.simulation.IExperimentAgent;
import gama.api.types.map.IMap;

/**
 * Opt-in diagnostics of the slotted attribute storage ({@link AttributeLayout}), enabled with
 * {@code -Dgama.attributes.debug=true}. It reports, per species or class, how each declared attribute is stored, and
 * how often instances hold entries in their overflow map, so that one can judge whether recurring dynamic keys would
 * justify more slots.
 *
 * <p>
 * It never changes how attributes are stored and keeps neither instances nor attribute values: only names and
 * counters. Agents are observed once, when they are disposed (death, migration or teardown), which is the state they
 * end with; classes' objects have no disposal, so they are tracked through weak references and observed in a snapshot
 * when the report is printed. The report is printed, then reset, when an experiment agent is disposed, and at JVM exit
 * if data remains.
 * </p>
 */
public final class AttributeStorageDiagnostics {

	/** Whether the diagnostics are enabled ({@code -Dgama.attributes.debug=true}). Off by default. */
	public static final boolean ENABLED = Boolean.getBoolean("gama.attributes.debug");

	/** Distinct overflow keys tracked per species or class; the other keys are only counted. */
	private static final int MAX_TRACKED_KEYS = 64;

	/** Overflow keys printed per species or class, by decreasing presence. */
	private static final int MAX_PRINTED_KEYS = 25;

	private static final Map<IClass, ClassStats> STATS = Collections.synchronizedMap(new IdentityHashMap<>());

	/** Per-species status of owned skill instances that have been resolved so far. */
	private static final Map<IClass, Map<String, String>> SKILL_BINDINGS =
			Collections.synchronizedMap(new IdentityHashMap<>());

	private static final Set<WeakReference<IObject>> OBJECTS = ConcurrentHashMap.newKeySet();

	private static final ReferenceQueue<IObject> COLLECTED = new ReferenceQueue<>();

	static {
		if (ENABLED) {
			Runtime.getRuntime().addShutdownHook(new Thread(() -> report("the JVM exited"),
					"GAMA attribute storage diagnostics"));
		}
	}

	private AttributeStorageDiagnostics() {}

	/**
	 * Observes an agent that is being disposed, before its storage is cleared; prints the report when the agent is an
	 * experiment, i.e. after its simulations have been disposed. Callers check {@link #ENABLED} first.
	 */
	public static void agentDisposed(final IAgent agent) {
		final IClass species = agent.getSpecies();
		if (species != null) {
			try {
				statsFor(species, true).observe(agent);
			} catch (final RuntimeException e) {
				// Diagnostics must never break disposal; the instance is simply not counted.
			}
		}
		if (agent instanceof IExperimentAgent) {
			try {
				report("experiment '" + agent.getName() + "' was closed");
			} catch (final RuntimeException e) {
				// A failed report must not break the experiment's disposal.
			}
		}
	}

	/** Registers a newly created class object for the snapshot taken at report time. Callers check {@link #ENABLED}. */
	public static void objectCreated(final IObject object) {
		try {
			final IClass cls = object.getSpecies();
			if (cls == null) return;
			statsFor(cls, false).created.increment();
			for (Object ref; (ref = COLLECTED.poll()) != null;) { OBJECTS.remove(ref); }
			OBJECTS.add(new WeakReference<>(object, COLLECTED));
		} catch (final RuntimeException e) {
			// Diagnostics must never break object creation; the object is simply not counted.
		}
	}

	private static ClassStats statsFor(final IClass cls, final boolean agents) {
		return STATS.computeIfAbsent(cls, c -> new ClassStats(c, agents));
	}

	/** Records whether an owned skill instance has been bound to its species layout. */
	public static void skillLayoutBound(final IClass species, final ISkill skill, final AttributeLayout layout) {
		if (!ENABLED || species == null || skill == null) return;
		try {
			final String name = skill.getName() + " (" + skill.getClass().getSimpleName() + ')';
			final String status = skill.isAttributeLayoutBoundTo(layout) ? "bound" : "not bound";
			synchronized (SKILL_BINDINGS) {
				SKILL_BINDINGS.computeIfAbsent(species, c -> new TreeMap<>()).put(name, status);
			}
		} catch (final RuntimeException e) {
			// Diagnostics must never prevent species layout construction.
		}
	}

	/** Records the release of a skill's layout handle during species disposal. */
	public static void skillLayoutUnbound(final IClass species, final ISkill skill, final boolean wasBound,
			final boolean unbound) {
		if (!ENABLED || species == null || skill == null) return;
		try {
			final String name = skill.getName() + " (" + skill.getClass().getSimpleName() + ')';
			final String status = !wasBound ? "not bound at species disposal"
					: unbound ? "unbound on species disposal" : "could not unbind on species disposal";
			synchronized (SKILL_BINDINGS) {
				SKILL_BINDINGS.computeIfAbsent(species, c -> new TreeMap<>()).put(name, status);
			}
		} catch (final RuntimeException e) {
			// Diagnostics must never interfere with species disposal.
		}
	}

	private static synchronized void report(final String trigger) {
		for (final WeakReference<IObject> ref : OBJECTS) {
			final IObject o = ref.get();
			if (o == null) { continue; }
			final ClassStats stats = STATS.get(o.getSpecies());
			if (stats == null) { continue; }
			try {
				stats.observe(o);
			} catch (final RuntimeException e) {
				stats.unreadable.increment();
			}
		}
		OBJECTS.clear();
		final Map<IClass, ClassStats> all;
		synchronized (STATS) {
			all = new IdentityHashMap<>(STATS);
			STATS.clear();
		}
		final Map<IClass, Map<String, String>> bindings;
		synchronized (SKILL_BINDINGS) {
			bindings = new IdentityHashMap<>(SKILL_BINDINGS);
			SKILL_BINDINGS.clear();
		}
		if (all.isEmpty() && bindings.isEmpty()) return;
		final StringBuilder sb = new StringBuilder(4096);
		sb.append("\n=== GAMA attribute storage diagnostics (-Dgama.attributes.debug=true) ===\n");
		sb.append("Printed because ").append(trigger).append(".\n");
		sb.append("Agents are observed once, when disposed (death, migration or teardown), in their final state.\n");
		sb.append("Objects of classes are a snapshot of those still in memory now.\n");
		sb.append("Overflow presence counts instances holding the key, not reads or writes.\n");
		all.forEach((cls, stats) -> stats.print(sb, bindings.remove(cls)));
		bindings.forEach((cls, skills) -> {
			sb.append("\nSpecies '").append(cls.getName()).append("' - no agents observed\n");
			printSkillBindings(sb, skills);
		});
		sb.append("=== End of attribute storage diagnostics ===\n");
		System.out.print(sb);
		System.out.flush();
	}

	private static String kindName(final byte kind) {
		return switch (kind) {
			case AttributeLayout.SLOT_INT -> "int";
			case AttributeLayout.SLOT_DOUBLE -> "float";
			case AttributeLayout.SLOT_BOOL -> "bool";
			default -> "object";
		};
	}

	private static String percent(final long n, final long total) {
		return total == 0 ? "-" : String.format("%.1f%%", 100.0 * n / total);
	}

	private static void printSkillBindings(final StringBuilder sb, final Map<String, String> bindings) {
		if (bindings == null || bindings.isEmpty()) return;
		sb.append("  Owned skill instances resolved so far (uncreated skills are not listed):\n");
		bindings.forEach((name, status) -> sb.append("    ").append(name).append(": ").append(status).append('\n'));
	}

	/** Aggregated counters of one species or class; holds the class only until the next report. */
	private static final class ClassStats {

		final String label;
		final boolean agents;
		final AttributeLayout layout;
		final String layoutReport;
		final Set<String> declared = new HashSet<>();
		final LongAdder created = new LongAdder(), observed = new LongAdder(), withOverflow = new LongAdder(),
				overflowEntries = new LongAdder(), withUntrackedKey = new LongAdder(), otherLayout = new LongAdder(),
				unreadable = new LongAdder();
		final LongAccumulator maxOverflow = new LongAccumulator(Math::max, 0);
		final AtomicLongArray slotInitialized;
		final Map<String, LongAdder> keys = new ConcurrentHashMap<>();

		ClassStats(final IClass cls, final boolean agents) {
			this.agents = agents;
			this.label = (agents ? "Agents of species '" : "Objects of class '") + cls.getName() + "'";
			this.layout = cls.getAttributeLayout();
			this.slotInitialized = new AtomicLongArray(layout.totalCount());
			this.layoutReport = describeLayout(cls);
		}

		private String describeLayout(final IClass cls) {
			final StringBuilder sb = new StringBuilder();
			int count = 0;
			for (final IVariable v : cls.getVars()) {
				count++;
				declared.add(v.getName());
				sb.append(String.format("    %-24s %-12s %s%n", v.getName(), typeOf(v), storageOf(cls, v)));
			}
			int keySlots = 0;
			for (int i = 0, n = layout.totalCount(); i < n; i++) {
				final AttributeKey<?> key = layout.keyAt(i);
				if (key == null) { continue; }
				keySlots++;
				if (declared.contains(key.getName())) { continue; }
				final AttributeLayout.Slot slot = layout.getByBit(i);
				sb.append(String.format("    %-24s %-12s %s%n", key.getName(), "-",
						(key.isHidden() ? "hidden key" : "key without declaration") + ", slot " + kindName(slot.kind())
								+ '[' + slot.typedIndex() + "] bit " + slot.bitIndex()));
			}
			return String.format("  Layout: %d declared attributes; slots: %d int, %d float, %d bool, %d object"
					+ " (%d reserved by keys)%n", count, layout.intCount(), layout.doubleCount(), layout.boolCount(),
					layout.objCount(), keySlots) + sb;
		}

		private static String typeOf(final IVariable v) {
			return v instanceof AttributeDeclaration ad && ad.getType() != null ? ad.getType().getName() : "?";
		}

		private String storageOf(final IClass cls, final IVariable v) {
			if (!(v instanceof AttributeDeclaration ad)) return "other (" + v.getClass().getSimpleName() + ")";
			final StringBuilder sb = new StringBuilder();
			final AttributeLayout.Slot slot = layout.get(ad.getName());
			final AttributeKey<?> key = slot == null ? null : layout.keyAt(slot.bitIndex());
			if (key != null && (ad.getter != null || ad.setter != null)) {
				sb.append("Java ").append(ad.getter == null ? "setter" : ad.setter == null ? "getter" : "accessors");
				final Class<?> skill = ad.getter != null ? ad.getter.getSkillClass() : ad.setter.getSkillClass();
				if (skill != null) { sb.append(" of ").append(skill.getSimpleName()); }
				sb.append(", value in key slot ").append(kindName(slot.kind())).append('[').append(slot.typedIndex())
						.append("] bit ").append(slot.bitIndex());
			} else if (slot != null) {
				sb.append("slot ").append(kindName(slot.kind())).append('[').append(slot.typedIndex())
						.append("] bit ").append(slot.bitIndex());
			} else if (ad.isFunction()) {
				sb.append("function (computed on read, not stored)");
			} else if (ad.getter != null || ad.setter != null) {
				sb.append("Java ").append(ad.getter == null ? "setter" : ad.setter == null ? "getter" : "accessors");
				final Class<?> skill = ad.getter != null ? ad.getter.getSkillClass() : ad.setter.getSkillClass();
				if (skill != null) { sb.append(" of ").append(skill.getSimpleName()); }
				sb.append(" (values the Java code keeps outside GAML storage are not visible here)");
			} else {
				sb.append("overflow map (not in the layout)");
			}
			final IDescription d = ad.getDescription();
			final IDescription owner = d == null ? null : d.getEnclosingDescription();
			if (owner != null && !cls.getName().equals(owner.getName())) {
				sb.append(", declared in '").append(owner.getName()).append('\'');
			}
			if (d != null && d.isBuiltIn()) { sb.append(", built-in"); }
			return sb.toString();
		}

		void observe(final IObject o) {
			observed.increment();
			final AttributeLayout own = o.getAttributeLayout();
			if (own == layout) {
				for (int i = 0, n = layout.totalCount(); i < n; i++) {
					if (o.isSlotInitialized(i)) { slotInitialized.incrementAndGet(i); }
				}
			} else {
				otherLayout.increment();
			}
			final IMap<String, Object> overflow = o.getOverflowAttributes(false);
			if (overflow == null || overflow.isEmpty()) return;
			withOverflow.increment();
			overflowEntries.add(overflow.size());
			maxOverflow.accumulate(overflow.size());
			boolean untracked = false;
			for (final String key : overflow.keySet()) {
				LongAdder presence = keys.get(key);
				if (presence == null) {
					if (keys.size() < MAX_TRACKED_KEYS) {
						presence = keys.computeIfAbsent(key, k -> new LongAdder());
					} else {
						untracked = true;
						continue;
					}
				}
				presence.increment();
			}
			if (untracked) { withUntrackedKey.increment(); }
		}

		private String categoryOf(final String key) {
			final AttributeLayout.Slot slot = layout.get(key);
			if (slot != null) return layout.keyAt(slot.bitIndex()) != null ? "key slot, value held in overflow"
					: "declared slot, value held in overflow";
			if (declared.contains(key)) return "declared, not slotted";
			return "undeclared (dynamic)";
		}

		void print(final StringBuilder sb, final Map<String, String> bindings) {
			final long n = observed.sum();
			sb.append('\n').append(label).append(" - ");
			if (agents) {
				sb.append(n).append(" instances observed at disposal\n");
			} else {
				sb.append(created.sum()).append(" created, ").append(n)
						.append(" still in memory and observed (others were already garbage-collected)\n");
			}
			sb.append(layoutReport);
			printSkillBindings(sb, bindings);
			if (n == 0) return;
			for (int i = 0, t = layout.totalCount(); i < t; i++) {
				final AttributeLayout.Slot slot = layout.getByBit(i);
				final long init = slotInitialized.get(i);
				if (slot != null && init < n - otherLayout.sum()) {
					sb.append(String.format("    slot '%s' initialized in %d/%d instances%n", slot.name(), init,
							n - otherLayout.sum()));
				}
			}
			if (otherLayout.sum() > 0) {
				sb.append("    ").append(otherLayout.sum())
						.append(" instances used an older layout (species reassembled); slot counts exclude them\n");
			}
			if (unreadable.sum() > 0) {
				sb.append("    ").append(unreadable.sum()).append(" objects could not be read and are not counted\n");
			}
			final long w = withOverflow.sum();
			sb.append(String.format("  Overflow map: %d/%d instances (%s) had entries; %.2f entries per instance, max %d%n",
					w, n, percent(w, n), (double) overflowEntries.sum() / n, maxOverflow.get()));
			if (w == 0) return;
			final List<Map.Entry<String, LongAdder>> sorted = new ArrayList<>(keys.entrySet());
			sorted.sort((a, b) -> Long.compare(b.getValue().sum(), a.getValue().sum()));
			sb.append(String.format("    %-24s %-40s %s%n", "key", "category", "instances holding it"));
			for (int i = 0; i < Math.min(MAX_PRINTED_KEYS, sorted.size()); i++) {
				final Map.Entry<String, LongAdder> e = sorted.get(i);
				final long p = e.getValue().sum();
				sb.append(String.format("    %-24s %-40s %d/%d (%s)%n", e.getKey(), categoryOf(e.getKey()), p, n,
						percent(p, n)));
			}
			if (sorted.size() > MAX_PRINTED_KEYS) {
				sb.append("    ... ").append(sorted.size() - MAX_PRINTED_KEYS).append(" other tracked keys\n");
			}
			if (withUntrackedKey.sum() > 0) {
				sb.append("    ").append(withUntrackedKey.sum()).append(" instances also held keys beyond the first ")
						.append(MAX_TRACKED_KEYS).append(" distinct keys, which were not tracked\n");
			}
		}
	}
}
