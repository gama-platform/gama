/*******************************************************************************************************
 *
 * PersistentLocalVariables.java, in gama.api, is part of the GAMA modeling and simulation platform.
 *
 * (c) 2007-2026 UMI 209 UMMISCO IRD/SU & Partners (IRIT, MIAT, ESPACE-DEV, CTU)
 *
 * Visit https://github.com/gama-platform/gama for license information and contacts.
 *
 ********************************************************************************************************/
package gama.api.runtime.scope;

import java.util.concurrent.ConcurrentHashMap;

import gama.api.compilation.descriptions.IDescription;
import gama.api.exceptions.GamaRuntimeException;

/** Shared lexical storage carried by scope data, independently of transient execution frames and remote targets. */
public final class PersistentLocalVariables {

	private static final String KEY = PersistentLocalVariables.class.getName();

	/** Sentinel encoding stored {@code null} values inside {@link ConcurrentHashMap}. */
	private static final Object NULL_VALUE = new Object();

	private final IDescription owner;
	private final PersistentLocalVariables outer;
	private final ConcurrentHashMap<String, Object> values = new ConcurrentHashMap<>(4);

	private PersistentLocalVariables(final IDescription owner, final PersistentLocalVariables outer) {
		this.owner = owner;
		this.outer = outer;
	}

	public static PersistentLocalVariables current(final IScope scope) {
		if (scope instanceof ExecutionScope es) return es.additionalContext.persistentLocals;
		return scope.getData(KEY) instanceof PersistentLocalVariables variables ? variables : null;
	}

	public static void install(final IScope scope, final PersistentLocalVariables variables) {
		if (scope instanceof ExecutionScope es) {
			es.additionalContext.persistentLocals = variables;
		} else {
			scope.setData(KEY, variables);
		}
	}

	public static void push(final IScope scope, final IDescription owner) {
		install(scope, new PersistentLocalVariables(owner, current(scope)));
	}

	private static PersistentLocalVariables find(final IScope scope, final IDescription owner) {
		for (PersistentLocalVariables variables = current(scope); variables != null; variables = variables.outer) {
			if (variables.owner == owner) return variables;
		}
		throw GamaRuntimeException.error("The local variables of " + owner.getKeyword() + " " + owner.getName()
				+ " are not available in this scope.", scope);
	}

	public static boolean isInitialized(final IScope scope, final IDescription owner, final String name) {
		return find(scope, owner).values.containsKey(name);
	}

	public static Object get(final IScope scope, final IDescription owner, final String name) {
		final Object raw = find(scope, owner).values.get(name);
		if (raw == null)
			throw GamaRuntimeException.error("Output local variable '" + name + "' is not initialized.", scope);
		return raw == NULL_VALUE ? null : raw;
	}

	public static void set(final IScope scope, final IDescription owner, final String name, final Object value,
			final boolean create) {
		final ConcurrentHashMap<String, Object> map = find(scope, owner).values;
		final Object encoded = value == null ? NULL_VALUE : value;
		if (create) {
			map.put(name, encoded);
		} else if (map.replace(name, encoded) == null) {
			throw GamaRuntimeException.error("Output local variable '" + name + "' is not initialized.", scope);
		}
	}
}
