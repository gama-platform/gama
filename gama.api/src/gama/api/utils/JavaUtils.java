/*******************************************************************************************************
 *
 * JavaUtils.java, in gama.api, is part of the source code of the GAMA modeling and simulation platform (v.2025-03).
 *
 * (c) 2007-2026 UMI 209 UMMISCO IRD/SU & Partners (IRIT, MIAT, ESPACE-DEV, CTU)
 *
 * Visit https://github.com/gama-platform/gama for license information and contacts.
 *
 ********************************************************************************************************/
package gama.api.utils;

import static com.google.common.collect.Iterables.concat;
import static com.google.common.collect.Iterables.transform;
import static com.google.common.collect.Sets.newHashSet;
import static java.util.Collections.singleton;

import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.PriorityQueue;
import java.util.Set;

import com.google.common.collect.HashMultimap;
import com.google.common.collect.Multimap;

import gama.api.kernel.skill.ISkill;

/**
 * Written by drogoul Modified on 28 d�c. 2010
 *
 * Provides some utilities for dealing with reflection.
 *
 */
@SuppressWarnings ({ "unchecked", "rawtypes" })
public class JavaUtils {

	/** The Constant IMPLEMENTATION_CLASSES. */
	public final static Map<Integer, List<Class>> IMPLEMENTATION_CLASSES = new HashMap();

	/** The interfaces. */
	private static Multimap<Class, Class> INTERFACES = HashMultimap.<Class, Class> create();

	/** The superclasses. */
	private static Multimap<Class, Class> SUPERCLASSES = HashMultimap.<Class, Class> create();

	/**
	 * Key of.
	 *
	 * @param base
	 *            the base
	 * @param others
	 *            the others
	 * @return the int
	 */
	private static int keyOf(final Class base, final Iterable<Class<? extends ISkill>> others) {
		// We use the canonical name to avoid issues with class loaders
		int result = base.getCanonicalName().hashCode();
		for (final Class other : others) { result += other.getCanonicalName().hashCode(); }
		return result;
	}

	/**
	 * All interfaces of.
	 *
	 * @param c
	 *            the c
	 * @param in
	 *            the in
	 * @return the sets the
	 */
	private static final Set<Class> allInterfacesOf(final Class c, final Set<Class> in) {
		if (c == null) return Collections.EMPTY_SET;
		if (!INTERFACES.containsKey(c)) {
			final Class[] interfaces = c.getInterfaces();
			for (final Class c1 : interfaces) {
				if (in.contains(c1)) {
					INTERFACES.put(c, c1);
					INTERFACES.putAll(c, allInterfacesOf(c1, in));
				}
			}
			INTERFACES.putAll(c, allInterfacesOf(c.getSuperclass(), in));
		}
		return (Set<Class>) INTERFACES.get(c);
	}

	/**
	 * All superclasses of.
	 *
	 * @param c
	 *            the c
	 * @param in
	 *            the in
	 * @return the sets the
	 */
	private static final Set<Class> allSuperclassesOf(final Class c, final Set<Class> in) {
		if (c == null) return null;
		if (!SUPERCLASSES.containsKey(c)) {
			Class c2 = c.getSuperclass();
			while (c2 != null) {
				if (in.contains(c2)) { SUPERCLASSES.put(c, c2); }
				c2 = c2.getSuperclass();
			}
		}
		return (Set<Class>) SUPERCLASSES.get(c);
	}

	/**
	 * Collect implementation classes.
	 *
	 * @param baseClass
	 *            the base class
	 * @param skillClasses
	 *            the skill classes
	 * @param in
	 *            the in
	 * @return the list
	 */
	public static List<Class> collectImplementationClasses(final Class baseClass,
			final Iterable<Class<? extends ISkill>> skillClasses, final Set<Class> in) {
		final int key = keyOf(baseClass, skillClasses);
		if (!IMPLEMENTATION_CLASSES.containsKey(key)) {
			final Iterable<Class> basis = concat(singleton(baseClass), skillClasses,
					concat(transform(skillClasses, each -> allInterfacesOf(each, in))), allInterfacesOf(baseClass, in));
			final Iterable<Class> extensions = concat(transform(basis, each -> allSuperclassesOf(each, in)));
			final Set<Class> classes = newHashSet(concat(basis, extensions));
			IMPLEMENTATION_CLASSES.put(key, sortImplementationClasses(classes));
		}
		return IMPLEMENTATION_CLASSES.get(key);

	}

	/**
	 * Sorts implementation classes in a deterministic topological order where every supertype (superclass or
	 * superinterface) precedes all of its subtypes. Because {@code isAssignableFrom} is only a partial order, sorting
	 * directly with a comparator can violate transitivity when unrelated classes intervene, letting a superclass appear
	 * after its subclass depending on {@link Set} iteration order.
	 */
	private static List<Class> sortImplementationClasses(final Set<Class> classes) {
		final List<Class> nodes = new ArrayList<>(classes);
		final int n = nodes.size();
		final int[] inDegree = new int[n];
		final List<List<Integer>> subtypes = new ArrayList<>(n);
		for (int i = 0; i < n; i++) { subtypes.add(new ArrayList<>()); }
		for (int i = 0; i < n; i++) {
			final Class<?> supertype = nodes.get(i);
			for (int j = 0; j < n; j++) {
				if (i != j && supertype.isAssignableFrom(nodes.get(j))) {
					subtypes.get(i).add(j);
					inDegree[j]++;
				}
			}
		}
		final PriorityQueue<Integer> ready = new PriorityQueue<>((i, j) -> {
			final Class<?> a = nodes.get(i);
			final Class<?> b = nodes.get(j);
			if (a.isInterface() != b.isInterface()) return a.isInterface() ? -1 : 1;
			return a.getName().compareTo(b.getName());
		});
		for (int i = 0; i < n; i++) {
			if (inDegree[i] == 0) { ready.add(i); }
		}
		final List<Class> ordered = new ArrayList<>(n);
		while (!ready.isEmpty()) {
			final int u = ready.poll();
			ordered.add(nodes.get(u));
			for (final int v : subtypes.get(u)) {
				if (--inDegree[v] == 0) { ready.add(v); }
			}
		}
		return ordered;
	}

}
