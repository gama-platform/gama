/*******************************************************************************************************
 *
 * Arguments.java, in gama.api, is part of the source code of the GAMA modeling and simulation platform (v.2025-03).
 *
 * (c) 2007-2026 UMI 209 UMMISCO IRD/SU & Partners (IRIT, MIAT, ESPACE-DEV, CTU)
 *
 * Visit https://github.com/gama-platform/gama for license information and contacts.
 *
 ********************************************************************************************************/
package gama.api.gaml.symbols;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collection;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.function.BiConsumer;

import gama.api.gaml.GAML;
import gama.api.gaml.expressions.IExpression;
import gama.api.gaml.expressions.IExpressionDescription;
import gama.api.kernel.agent.IAgent;
import gama.api.kernel.object.IObject;
import gama.api.runtime.scope.IScope;
import gama.api.utils.interfaces.BiConsumerWithPruning;

/**
 * Argument list for GAML statements and expressions, extending Facets with caller context and ordering. Maintains
 * insertion order of arguments via a key list and associates them with a caller agent for evaluation.
 *
 * @author drogoul
 */
public class Arguments extends Facets {

	/** A shared null instance representing no arguments. */
	public static final Arguments NULL = new Arguments();

	/** Preserves insertion order of argument keys (used by getExpr(int index)). */
	private List<String> keys;

	/** Fast flat arrays populated by {@link #evaluateAgainst(IScope)} to avoid HashMap and constant-wrapper churn. */
	private String[] evaluatedKeys;
	private Object[] evaluatedValues;
	private int evaluatedCount;

	/**
	 * The default caller, i.e. the agent in the context of which the arguments need to be evaluated when they are not
	 * passed through {@link IScope#execute(gama.api.runtime.IExecutable, IObject, boolean, Arguments)} (which uses the
	 * current agent of the calling scope instead, without modifying this field).
	 */
	private volatile IObject caller;

	/**
	 * Instantiates a new arguments map from another arguments object. Copies all argument mappings and the caller
	 * context.
	 *
	 * @param args
	 *            the source arguments (may be null)
	 */
	public Arguments(final Arguments args) {
		if (args != null) {
			if (args.evaluatedKeys != null) {
				// Copy flat evaluated entries directly so we do not materialize/mutate a potentially shared source.
				for (int i = 0; i < args.evaluatedCount; i++) {
					put(args.evaluatedKeys[i],
							GAML.getExpressionDescriptionFactory().createConstantNoCache(args.evaluatedValues[i]));
				}
			} else {
				putAll(args);
			}
			setCaller(args.getCaller());
		}
	}

	/**
	 * Instantiates a new arguments map from a key-value map. Values are automatically wrapped in constant expression
	 * descriptions.
	 *
	 * @param myArgs
	 *            the source map
	 */
	public Arguments(final Map<String, Object> myArgs) {
		this();
		if (myArgs != null) {
			myArgs.forEach((k, v) -> put(k, GAML.getExpressionDescriptionFactory().createConstantNoCache(v)));
		}
	}

	/**
	 * Instantiates a new arguments map with a caller context. Values from the map are automatically wrapped in constant
	 * expression descriptions.
	 *
	 * @param caller
	 *            the agent context for evaluation
	 * @param args
	 *            the source map
	 */
	public Arguments(final IAgent caller, final Map<String, Object> args) {
		this(args);
		setCaller(caller);
	}

	/**
	 * Instantiates an empty arguments map.
	 */
	public Arguments() {}

	/**
	 * Internal fast-path constructor for already-evaluated arguments (skips HashMap table allocation).
	 */
	private Arguments(final String[] evalKeys, final Object[] evalValues, final int evalCount, final IObject caller) {
		super(0);
		this.evaluatedKeys = evalKeys;
		this.evaluatedValues = evalValues;
		this.evaluatedCount = evalCount;
		this.caller = caller;
	}

	/**
	 * Materializes flat evaluated storage into the backing {@link HashMap} before mutations or map-view accesses so
	 * callers relying on the {@link Map}/{@link Facets} contract never observe an empty or out-of-sync map.
	 */
	private void materializeIfEvaluated() {
		if (evaluatedKeys == null) return;
		final String[] k = evaluatedKeys;
		final Object[] v = evaluatedValues;
		final int n = evaluatedCount;
		evaluatedKeys = null;
		evaluatedValues = null;
		evaluatedCount = 0;
		for (int i = 0; i < n; i++) {
			put(k[i], GAML.getExpressionDescriptionFactory().createConstantNoCache(v[i]));
		}
	}

	/** Returns true when this instance holds pre-evaluated flat arrays from {@link #evaluateAgainst(IScope)}. */
	public boolean hasEvaluatedValues() { return evaluatedKeys != null; }

	/** Returns the evaluated argument names (only valid when {@link #hasEvaluatedValues()} is true). */
	public String[] getEvaluatedKeys() { return evaluatedKeys; }

	/** Returns the evaluated argument values (only valid when {@link #hasEvaluatedValues()} is true). */
	public Object[] getEvaluatedValues() { return evaluatedValues; }

	/** Returns the number of evaluated arguments. */
	public int getEvaluatedCount() { return evaluatedCount; }

	/**
	 * Checks whether an argument with the given name is present in either evaluated or map storage.
	 */
	public boolean hasArg(final String name) {
		if (evaluatedKeys != null) {
			for (int i = 0; i < evaluatedCount; i++) { if (evaluatedKeys[i].equals(name)) return true; }
			return false;
		}
		return containsKey(name);
	}

	@Override
	public int size() {
		return evaluatedKeys != null ? evaluatedCount : super.size();
	}

	@Override
	public boolean isEmpty() {
		return evaluatedKeys != null ? evaluatedCount == 0 : super.isEmpty();
	}

	@Override
	public boolean containsKey(final Object key) {
		if (evaluatedKeys != null) {
			if (!(key instanceof String s)) return false;
			for (int i = 0; i < evaluatedCount; i++) { if (evaluatedKeys[i].equals(s)) return true; }
			return false;
		}
		return super.containsKey(key);
	}

	@Override
	public IExpressionDescription get(final Object key) {
		if (evaluatedKeys != null) {
			if (key instanceof String s) {
				for (int i = 0; i < evaluatedCount; i++) {
					if (evaluatedKeys[i].equals(s))
						return GAML.getExpressionDescriptionFactory().createConstantNoCache(evaluatedValues[i]);
				}
			}
			return null;
		}
		return super.get(key);
	}

	@Override
	public void putAll(final Map<? extends String, ? extends IExpressionDescription> m) {
		materializeIfEvaluated();
		super.putAll(m);
	}

	@Override
	public IExpressionDescription remove(final Object key) {
		materializeIfEvaluated();
		if (keys != null) { keys.remove(key); }
		return super.remove(key);
	}

	@Override
	public void clear() {
		evaluatedKeys = null;
		evaluatedValues = null;
		evaluatedCount = 0;
		if (keys != null) { keys.clear(); }
		super.clear();
	}

	@Override
	public Set<Map.Entry<String, IExpressionDescription>> entrySet() {
		materializeIfEvaluated();
		return super.entrySet();
	}

	@Override
	public Set<String> keySet() {
		materializeIfEvaluated();
		return super.keySet();
	}

	@Override
	public Collection<IExpressionDescription> values() {
		materializeIfEvaluated();
		return super.values();
	}

	@Override
	public void forEach(final BiConsumer<? super String, ? super IExpressionDescription> action) {
		if (evaluatedKeys != null) {
			for (int i = 0; i < evaluatedCount; i++) {
				action.accept(evaluatedKeys[i],
						GAML.getExpressionDescriptionFactory().createConstantNoCache(evaluatedValues[i]));
			}
			return;
		}
		super.forEach(action);
	}

	/**
	 * Creates a deep copy of this arguments map including the caller context.
	 *
	 * @return a new arguments map with copied entries and caller reference
	 */
	@Override
	public Arguments cleanCopy() {
		if (evaluatedKeys != null) {
			return new Arguments(Arrays.copyOf(evaluatedKeys, evaluatedCount),
					Arrays.copyOf(evaluatedValues, evaluatedCount), evaluatedCount, caller);
		}
		final Arguments result = new Arguments();
		result.setCaller(caller);
		forEach((s, e) -> result.put(s, e.cleanCopy()));
		return result;
	}

	/**
	 * Resolves all argument expressions against a given scope.
	 *
	 * @param scope
	 *            the evaluation scope
	 * @return a new arguments map with resolved expressions
	 */
	public Arguments resolveAgainst(final IScope scope) {
		if (evaluatedKeys != null) return cleanCopy();
		final Arguments result = new Arguments();
		result.setCaller(caller);
		forEach((s, e) -> {
			final IExpression<?> exp = getExpr(s);
			if (exp != null) { result.putExpression(s, exp.resolveAgainst(scope)); }
		});
		return result;
	}

	/**
	 * Evaluates all argument expressions in the given scope and returns them as uncached constant expressions.
	 * Runtime values retain their identity and are not hashed or compared by the compiler's constant cache.
	 *
	 * @param scope
	 *            the scope in which the argument expressions should be evaluated
	 * @return a new argument list containing the evaluated values
	 */
	/**
	 * Creates an evaluated {@link Arguments} instance backed directly by pre-compiled key names and freshly evaluated
	 * values, avoiding per-call {@code entrySet()} iteration and {@code String[]} allocation.
	 */
	public static Arguments ofEvaluated(final String[] keys, final Object[] values, final int count,
			final IObject caller) {
		return new Arguments(keys, values, count, caller);
	}

	public Arguments evaluateAgainst(final IScope scope) {
		if (evaluatedKeys != null) return this;
		// Store evaluated key/value pairs in flat arrays to avoid per-call HashMap and constant-wrapper allocations.
		final int n = super.size();
		if (n == 0) return new Arguments(new String[0], new Object[0], 0, caller);
		final String[] evalKeys = new String[n];
		final Object[] evalValues = new Object[n];
		int count = 0;
		for (final Map.Entry<String, IExpressionDescription> entry : super.entrySet()) {
			final IExpressionDescription desc = entry.getValue();
			final IExpression<?> exp = desc == null ? null : desc.getExpression();
			if (exp != null) {
				evalKeys[count] = entry.getKey();
				evalValues[count] = exp.value(scope);
				count++;
			}
		}
		return new Arguments(evalKeys, evalValues, count, caller);
	}

	/**
	 * Puts an argument and maintains key insertion order.
	 *
	 * @param s
	 *            the argument name
	 * @param e
	 *            the expression description
	 * @return the previous expression, or null if none
	 */
	@Override
	public IExpressionDescription put(final String s, final IExpressionDescription e) {
		materializeIfEvaluated();
		if (keys == null) { keys = new ArrayList<>(); }
		if (!keys.contains(s)) { keys.add(s); }
		return super.put(s, e);
	}

	/**
	 * Removes an argument and its key from the ordering list.
	 *
	 * @param s
	 *            the argument name
	 * @return the removed expression description
	 */
	@Override
	public IExpressionDescription remove(final String s) {
		materializeIfEvaluated();
		if (keys != null) { keys.remove(s); }
		return super.remove(s);
	}

	/**
	 * Sets the caller agent context for argument evaluation.
	 *
	 * @param caller
	 *            the agent context
	 */
	public void setCaller(final IObject caller) {
		this.caller = caller;
	}

	/**
	 * Gets the caller agent context.
	 *
	 * @return the caller, or null if not set
	 */
	public IObject getCaller() { return caller; }

	/**
	 * Clears all arguments and resets the caller context.
	 */
	@Override
	public void dispose() {
		super.dispose();
		evaluatedKeys = null;
		evaluatedValues = null;
		evaluatedCount = 0;
		caller = null;
	}

	/**
	 * Gets the expression for an argument by positional index.
	 *
	 * @param index
	 *            the position (0-based)
	 * @return the expression at that position, or null if out of bounds or key undefined
	 */
	public IExpression<?> getExpr(final int index) {
		if (evaluatedKeys != null) {
			if (index < 0 || index >= evaluatedCount) return null;
			return GAML.getExpressionDescriptionFactory().createConstantNoCache(evaluatedValues[index])
					.getExpression();
		}
		if (index < 0 || index >= size() || keys == null || index >= keys.size()) return null;
		final String key = keys.get(index);
		final IExpressionDescription desc = get(key);
		return desc == null ? null : desc.getExpression();
	}

	@Override
	public boolean forEachFacet(final BiConsumerWithPruning<String, IExpressionDescription> visitor) {
		if (evaluatedKeys != null) {
			if (visitor == null) return true;
			for (int i = 0; i < evaluatedCount; i++) {
				if (!visitor.process(evaluatedKeys[i],
						GAML.getExpressionDescriptionFactory().createConstantNoCache(evaluatedValues[i])))
					return false;
			}
			return true;
		}
		return super.forEachFacet(visitor);
	}

	/**
	 * Iterates over all arguments with a visitor callback.
	 *
	 * @param visitor
	 *            the visitor callback
	 * @return true if all arguments were processed, false if visitor returned false
	 */
	public boolean forEachArgument(final BiConsumerWithPruning<String, IExpressionDescription> visitor) {
		return forEachFacet(visitor);
	}

	/**
	 * Adds arguments from another Arguments map without replacing existing keys.
	 *
	 * @param newFacets
	 *            the arguments to merge
	 */
	public void complementWith(final Arguments newFacets) {
		if (newFacets != null) {
			newFacets.forEachArgument((s, v) -> {
				if (!containsKey(s)) { put(s, v); }
				return true;
			});
		}
	}

}
