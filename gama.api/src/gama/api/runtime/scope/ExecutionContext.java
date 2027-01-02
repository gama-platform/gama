/*******************************************************************************************************
 *
 * ExecutionContext.java, in gama.core, is part of the source code of the GAMA modeling and simulation platform
 * .
 *
 * (c) 2007-2024 UMI 209 UMMISCO IRD/SU & Partners (IRIT, MIAT, TLU, CTU)
 *
 * Visit https://github.com/gama-platform/gama for license information and contacts.
 *
 ********************************************************************************************************/
package gama.api.runtime.scope;

import java.util.Collections;
import java.util.HashMap;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

import gama.annotations.constants.IKeyword;
import gama.api.gaml.symbols.ISymbol;

/**
 * Implementation of {@link IExecutionContext} for hierarchical variable management during GAML execution.
 * 
 * <p>
 * ExecutionContext manages local and temporary variables within a specific execution context, typically corresponding
 * to a GAML statement, action, or block. Contexts are organized hierarchically, allowing inner contexts to access
 * variables from outer contexts while maintaining their own local scope.
 * </p>
 * 
 * <h2>Context Hierarchy</h2>
 * 
 * <p>
 * ExecutionContext instances form a chain from the root scope to the current execution point:
 * </p>
 * 
 * <pre>
 * Experiment Context (depth 0, outer = null)
 *   └─> Simulation Context (depth 1)
 *       └─> Agent Action Context (depth 2)
 *           └─> Loop Statement Context (depth 3)
 *               └─> Inner Statement Context (depth 4)
 * </pre>
 * 
 * <h2>Variable Types</h2>
 * 
 * <h3>Local Variables</h3>
 * <p>
 * Local variables are defined only in the current context and are not accessible from child contexts. Examples include:
 * </p>
 * <ul>
 * <li>Action parameters</li>
 * <li>Loop iteration variables (loop counter, each value)</li>
 * <li>Temporary computation results</li>
 * </ul>
 * 
 * <h3>Temporary Variables</h3>
 * <p>
 * Temporary variables can be accessed recursively through the context chain. When setting or getting a temporary
 * variable, the context first checks if it exists locally. If not, it delegates to the outer context. This allows:
 * </p>
 * <ul>
 * <li>Inner contexts to read variables from outer contexts</li>
 * <li>Inner contexts to modify variables in outer contexts</li>
 * <li>Sharing state across nested execution levels</li>
 * </ul>
 * 
 * <h2>Usage Examples</h2>
 * 
 * <h3>Creating Contexts</h3>
 * <pre>{@code
 * // Create root context
 * ExecutionContext rootContext = ExecutionContext.create(scope, null);
 * 
 * // Create child context for a statement
 * ISymbol statement = ...;
 * ExecutionContext childContext = ExecutionContext.create(rootContext, statement);
 * 
 * // Or create from existing context
 * ExecutionContext anotherChild = rootContext.createChildContext(statement);
 * }</pre>
 * 
 * <h3>Managing Local Variables</h3>
 * <pre>{@code
 * ExecutionContext context = ExecutionContext.create(scope, statement);
 * 
 * // Set local variables (only in this context)
 * context.putLocalVar("i", 0);
 * context.putLocalVar("temp", "value");
 * 
 * // Check if variable exists locally
 * if (context.hasLocalVar("i")) {
 *     Object value = context.getLocalVar("i");
 * }
 * 
 * // Remove local variable
 * context.removeLocalVar("temp");
 * 
 * // Get all local variables
 * Map<String, Object> locals = context.getLocalVars();
 * 
 * // Clear all local variables
 * context.clearLocalVars();
 * }</pre>
 * 
 * <h3>Managing Temporary Variables</h3>
 * <pre>{@code
 * // Outer context
 * ExecutionContext outerContext = ExecutionContext.create(scope, null);
 * outerContext.putLocalVar("shared", "value");
 * 
 * // Inner context
 * ExecutionContext innerContext = outerContext.createChildContext(statement);
 * 
 * // Set temp variable - if "shared" exists locally, updates it
 * // Otherwise, propagates to outer context
 * innerContext.setTempVar("shared", "new value");
 * 
 * // Get temp variable - searches current context, then outer contexts
 * Object value = innerContext.getTempVar("shared");
 * // Returns "new value" from outer context
 * }</pre>
 * 
 * <h3>Creating Copies</h3>
 * <pre>{@code
 * ExecutionContext original = ExecutionContext.create(scope, statement);
 * original.putLocalVar("x", 10);
 * original.putLocalVar("y", 20);
 * 
 * // Create a copy with same local variables
 * ExecutionContext copy = original.createCopy(newStatement);
 * 
 * // Copy has same variables but is independent
 * assert copy.getLocalVar("x").equals(10);
 * copy.putLocalVar("x", 15); // Doesn't affect original
 * assert original.getLocalVar("x").equals(10);
 * }</pre>
 * 
 * <h3>Integration with Scope</h3>
 * <pre>{@code
 * // In ExecutionScope
 * public void push(ISymbol statement) {
 *     setCurrentSymbol(statement);
 *     if (executionContext != null) {
 *         // Create child context
 *         setExecutionContext(executionContext.createChildContext(statement));
 *     } else {
 *         // Create root context
 *         setExecutionContext(ExecutionContext.create(this, statement));
 *     }
 * }
 * 
 * public void pop(ISymbol statement) {
 *     if (executionContext != null) {
 *         IExecutionContext previous = executionContext;
 *         setExecutionContext(executionContext.getOuterContext());
 *         previous.dispose(); // Clean up
 *     }
 * }
 * }</pre>
 * 
 * <h3>Typical Usage Pattern in Statements</h3>
 * <pre>{@code
 * public class LoopStatement implements IStatement {
 *     
 *     @Override
 *     public Object privateExecuteIn(IScope scope) {
 *         // Push this statement onto execution context stack
 *         scope.push(this);
 *         try {
 *             IExecutionContext context = scope.getExecutionContext();
 *             
 *             // Set loop variable as local (not accessible to outer contexts)
 *             for (int i = 0; i < 10; i++) {
 *                 context.putLocalVar("i", i);
 *                 
 *                 // Execute loop body
 *                 scope.execute(bodyStatement);
 *             }
 *         } finally {
 *             // Pop this statement from context stack
 *             scope.pop(this);
 *         }
 *         return null;
 *     }
 * }
 * }</pre>
 * 
 * <h2>Context Depth</h2>
 * 
 * <p>
 * The depth of a context indicates how many levels deep it is in the hierarchy:
 * </p>
 * <pre>{@code
 * ExecutionContext root = ExecutionContext.create(scope, null);
 * ExecutionContext level1 = root.createChildContext(stmt1);
 * ExecutionContext level2 = level1.createChildContext(stmt2);
 * 
 * assert root.depth() == 0;
 * assert level1.depth() == 1;
 * assert level2.depth() == 2;
 * }</pre>
 * 
 * <h2>Memory Management</h2>
 * 
 * <p>
 * Always call {@link #dispose()} when done with a context to release resources:
 * </p>
 * <pre>{@code
 * ExecutionContext context = ExecutionContext.create(scope, statement);
 * try {
 *     // Use the context
 * } finally {
 *     context.dispose();
 * }
 * }</pre>
 * 
 * @see IExecutionContext
 * @see ExecutionScope
 * @see IScope#getExecutionContext()
 */
public class ExecutionContext implements IExecutionContext {

	/**
	 * Creates the.
	 *
	 * @param outer
	 *            the outer
	 * @return the execution context
	 */
	public static ExecutionContext create(final IExecutionContext outer, final ISymbol command) {
		return create(outer.getScope(), outer, command);
	}

	/**
	 * Creates the.
	 *
	 * @param scope
	 *            the scope
	 * @return the execution context
	 */
	public static ExecutionContext create(final IScope scope, final ISymbol command) {
		return create(scope, null, command);
	}

	/** Sentinel distinguishing an absent map entry from a stored {@code null} value. */
	private static final Object ABSENT = new Object();

	/** Sentinel encoding a stored {@code null} value in {@link #local} and {@link #concurrentLocal}. */
	private static final Object NULL_VALUE = new Object();

	/** Maximum number of local variables stored in flat parallel arrays before spilling to a {@link HashMap}. */
	private static final int SMALL_CAPACITY = 8;

	private static Object encode(final Object v) {
		return v == null ? NULL_VALUE : v;
	}

	private static Object decode(final Object v) {
		return v == NULL_VALUE ? null : v;
	}

	private static boolean isMyselfKey(final String name) {
		return name == IKeyword.MYSELF || (name != null && name.length() == 6 && IKeyword.MYSELF.equals(name));
	}

	/**
	 * Creates a new execution context frame without volatile thread-ownership writes (thread ownership is tracked on
	 * {@link ExecutionScope}).
	 */
	public static ExecutionContext create(final IScope scope, final IExecutionContext outer, final ISymbol command) {
		final ExecutionContext result = new ExecutionContext(command);
		result.scope = scope;
		result.outer = outer;
		return result;
	}

	/** Dedicated slot for {@code myself} so remote blocks with local variables do not spill out of inline storage. */
	Object myself;

	/** Whether {@link #myself} is bound in this frame. */
	boolean hasMyself;

	/** Single-entry inline local variable slot to avoid allocating arrays or maps for 1-local frames. */
	String singleKey;

	/** Value paired with {@link #singleKey}. */
	Object singleVal;

	/** Flat parallel arrays for frames with 2..{@value #SMALL_CAPACITY} locals (zero HashMap.Node churn in loops). */
	String[] smallKeys;
	Object[] smallVals;
	int smallSize;

	/** Overflow map when a frame holds more than {@value #SMALL_CAPACITY} locals. Values are encoded via {@link #NULL_VALUE}. */
	Map<String, Object> local;

	/**
	 * Lock-free concurrent storage populated on {@link #retain()} when this frame is shared across worker threads.
	 * Empty retained frames keep this {@code null} so parallel workers skip them with zero locking.
	 */
	private volatile ConcurrentHashMap<String, Object> concurrentLocal;

	/** The outer. */
	IExecutionContext outer;

	/** The scope. */
	IScope scope;

	/** The command. */
	ISymbol command;

	/**
	 * Whether this context is visible from copies or forks of its scope. Set by {@link #retain()} before the scopes
	 * are handed to other threads.
	 */
	private volatile boolean shared;

	/** The number of live copies or forks that retain this context. Guarded by this. */
	private int retainers;

	/**
	 * Retains this context and its enclosing frames until {@link #release()} is called by the copy or fork that
	 * shares them. Promotes non-empty frames to {@link ConcurrentHashMap} once so parallel reads/writes are lock-free.
	 */
	void retain() {
		IExecutionContext c = this;
		while (c instanceof ExecutionContext ec) {
			synchronized (ec) {
				if (ec.retainers++ == 0) {
					ec.promoteToConcurrentIfNonEmpty();
					ec.shared = true;
				}
			}
			c = ec.outer;
		}
	}

	/** Must be called while synchronized on {@code this}. */
	private void promoteToConcurrentIfNonEmpty() {
		if (concurrentLocal != null) return;
		final int count = (hasMyself ? 1 : 0) + (singleKey != null ? 1 : 0) + smallSize
				+ (local != null ? local.size() : 0);
		if (count == 0) return;
		final ConcurrentHashMap<String, Object> cm = new ConcurrentHashMap<>(Math.max(4, count * 2));
		if (hasMyself) {
			cm.put(IKeyword.MYSELF, encode(myself));
			hasMyself = false;
			myself = null;
		}
		if (singleKey != null) {
			cm.put(singleKey, encode(singleVal));
			singleKey = null;
			singleVal = null;
		}
		if (smallKeys != null) {
			for (int i = 0; i < smallSize; i++) {
				cm.put(smallKeys[i], encode(smallVals[i]));
				smallKeys[i] = null;
				smallVals[i] = null;
			}
			smallKeys = null;
			smallVals = null;
			smallSize = 0;
		}
		if (local != null) {
			cm.putAll(local);
			local = null;
		}
		concurrentLocal = cm;
	}

	private ConcurrentHashMap<String, Object> ensureConcurrentLocal() {
		ConcurrentHashMap<String, Object> cm = concurrentLocal;
		if (cm != null) return cm;
		synchronized (this) {
			cm = concurrentLocal;
			if (cm == null) {
				promoteToConcurrentIfNonEmpty();
				cm = concurrentLocal;
				if (cm == null) {
					cm = new ConcurrentHashMap<>(4);
					concurrentLocal = cm;
				}
			}
			return cm;
		}
	}

	/** Releases the frames retained by {@link #retain()}. */
	void release() {
		IExecutionContext c = this;
		while (c instanceof ExecutionContext ec) {
			final IExecutionContext next;
			synchronized (ec) {
				next = ec.outer;
				if (ec.retainers > 0) { ec.retainers--; }
				ec.shared = ec.retainers != 0;
			}
			c = next;
		}
	}

	/** Returns whether this context is currently shared with a retained copy or fork. */
	boolean isShared() { return shared; }

	/**
	 * Resets this unshared frame for a new loop iteration, reusing any existing backing storage with zero allocations.
	 */
	void resetForLoop(final String varName, final Object value) {
		final ConcurrentHashMap<String, Object> cm = concurrentLocal;
		if (cm != null) {
			hasMyself = false;
			myself = null;
			cm.clear();
			if (varName != null) { cm.put(varName, encode(value)); }
			return;
		}
		// Route IKeyword.MYSELF into its dedicated slot so tryGetLocal/hasLocal find it (used by RemoteSequence.executeBatch).
		if (varName != null && isMyselfKey(varName)) {
			hasMyself = true;
			myself = value;
			if (local != null) { local.clear(); }
			if (smallKeys != null) {
				for (int i = 0; i < smallSize; i++) {
					smallKeys[i] = null;
					smallVals[i] = null;
				}
				smallSize = 0;
			}
			singleKey = null;
			singleVal = null;
			return;
		}
		hasMyself = false;
		myself = null;
		if (local != null) {
			local.clear();
			if (varName != null) { local.put(varName, encode(value)); }
			return;
		}
		if (smallKeys != null) {
			if (varName != null) {
				smallKeys[0] = varName;
				smallVals[0] = value;
				for (int i = 1; i < smallSize; i++) {
					smallKeys[i] = null;
					smallVals[i] = null;
				}
				smallSize = 1;
			} else {
				for (int i = 0; i < smallSize; i++) {
					smallKeys[i] = null;
					smallVals[i] = null;
				}
				smallSize = 0;
			}
			return;
		}
		singleKey = varName;
		singleVal = value;
	}

	private void clearAllFields() {
		hasMyself = false;
		myself = null;
		singleKey = null;
		singleVal = null;
		smallKeys = null;
		smallVals = null;
		smallSize = 0;
		local = null;
		concurrentLocal = null;
		outer = null;
	}

	/**
	 * Clears all references in a never-shared frame before returning it to {@link ExecutionScope}'s symbol-frame pool,
	 * retaining already-allocated {@code smallKeys}/{@code smallVals} arrays (with entries nulled) so subsequent
	 * pushes with 2..{@value #SMALL_CAPACITY} locals avoid reallocating both arrays on every call.
	 */
	void resetForPool() {
		hasMyself = false;
		myself = null;
		singleKey = null;
		singleVal = null;
		if (smallKeys != null) {
			for (int i = 0; i < smallSize; i++) {
				smallKeys[i] = null;
				smallVals[i] = null;
			}
			smallSize = 0;
		}
		local = null;
		concurrentLocal = null;
		outer = null;
		scope = null;
		command = null;
	}

	@Override
	public void dispose() {
		if (shared) {
			synchronized (this) {
				// Still visible from copies or forks: they keep reading its variables and its enclosing frames
				if (retainers == 0) { clearAllFields(); }
			}
		} else {
			clearAllFields();
		}
		scope = null;
	}

	/**
	 * Rebinds a disposed (cleared) frame for a new push. The caller guarantees the frame was disposed and never
	 * shared, so it is unreachable from any live context chain and reusing it is equivalent to a fresh allocation.
	 */
	void rebind(final IScope scope, final IExecutionContext outer, final ISymbol command) {
		this.scope = scope;
		this.outer = outer;
		this.command = command;
	}

	@Override
	public IScope getScope() { return scope; }

	/**
	 * Instantiates a new execution context.
	 */
	ExecutionContext(final ISymbol command) {
		this.command = command;
	}

	@Override
	public final IExecutionContext getOuterContext() { return outer; }

	private boolean trySetLocal(final String name, final Object value) {
		final ConcurrentHashMap<String, Object> cm = concurrentLocal;
		if (cm != null) return cm.replace(name, encode(value)) != null;
		if (isMyselfKey(name)) {
			if (!hasMyself) return false;
			myself = value;
			return true;
		}
		if (local != null) return local.replace(name, encode(value)) != null;
		if (smallKeys != null) {
			for (int i = 0; i < smallSize; i++) {
				final String k = smallKeys[i];
				if (k == name || k.equals(name)) {
					smallVals[i] = value;
					return true;
				}
			}
			return false;
		}
		if (singleKey != null && (singleKey == name || singleKey.equals(name))) {
			singleVal = value;
			return true;
		}
		return false;
	}

	private Object tryGetLocal(final String name) {
		final ConcurrentHashMap<String, Object> cm = concurrentLocal;
		if (cm != null) {
			final Object raw = cm.get(name);
			return raw == null ? ABSENT : decode(raw);
		}
		if (isMyselfKey(name)) return hasMyself ? myself : ABSENT;
		if (local != null) {
			final Object raw = local.get(name);
			return raw == null ? ABSENT : decode(raw);
		}
		if (smallKeys != null) {
			for (int i = 0; i < smallSize; i++) {
				final String k = smallKeys[i];
				if (k == name || k.equals(name)) return smallVals[i];
			}
			return ABSENT;
		}
		if (singleKey != null && (singleKey == name || singleKey.equals(name))) return singleVal;
		return ABSENT;
	}

	private boolean hasLocal(final String name) {
		final ConcurrentHashMap<String, Object> cm = concurrentLocal;
		if (cm != null) return cm.containsKey(name);
		if (isMyselfKey(name)) return hasMyself;
		if (local != null) return local.containsKey(name);
		if (smallKeys != null) {
			for (int i = 0; i < smallSize; i++) {
				final String k = smallKeys[i];
				if (k == name || k.equals(name)) return true;
			}
			return false;
		}
		return singleKey != null && (singleKey == name || singleKey.equals(name));
	}

	@Override
	public void setTempVar(final String name, final Object value) {
		IExecutionContext cur = this;
		while (cur instanceof ExecutionContext ec) {
			final IExecutionContext next = ec.outer;
			if (ec.shared) {
				final ConcurrentHashMap<String, Object> cm = ec.concurrentLocal;
				if (cm != null && cm.replace(name, encode(value)) != null) return;
			} else if (ec.trySetLocal(name, value)) return;
			cur = next;
		}
		if (cur != null) { cur.setTempVar(name, value); }
	}

	@Override
	public Object getTempVar(final String name) {
		IExecutionContext cur = this;
		while (cur instanceof ExecutionContext ec) {
			final IExecutionContext next = ec.outer;
			final Object v;
			if (ec.shared) {
				final ConcurrentHashMap<String, Object> cm = ec.concurrentLocal;
				if (cm == null) {
					cur = next;
					continue;
				}
				final Object raw = cm.get(name);
				if (raw != null) return decode(raw);
				cur = next;
				continue;
			}
			v = ec.tryGetLocal(name);
			if (v != ABSENT) return v;
			cur = next;
		}
		return cur == null ? null : cur.getTempVar(name);
	}

	@Override
	public boolean hasTempVar(final String name) {
		IExecutionContext cur = this;
		while (cur instanceof ExecutionContext ec) {
			final IExecutionContext next = ec.outer;
			if (ec.shared) {
				final ConcurrentHashMap<String, Object> cm = ec.concurrentLocal;
				if (cm != null && cm.containsKey(name)) return true;
			} else if (ec.hasLocal(name)) return true;
			cur = next;
		}
		return cur != null && cur.hasTempVar(name);
	}

	/**
	 * Creates the copy.
	 */
	@Override
	public ExecutionContext createCopy(final ISymbol command) {
		return createCopy(scope, command);
	}

	@Override
	public ExecutionContext createCopy(final IScope newScope, final ISymbol command) {
		final ExecutionContext r = create(newScope, outer, command);
		final ConcurrentHashMap<String, Object> cm = concurrentLocal;
		if (cm != null) {
			if (!cm.isEmpty()) {
				final HashMap<String, Object> copy = new HashMap<>(cm);
				// Retained frames store myself inside concurrentLocal, whereas unshared contexts read it from
				// hasMyself/myself before consulting local.
				if (copy.containsKey(IKeyword.MYSELF)) {
					r.hasMyself = true;
					r.myself = decode(copy.remove(IKeyword.MYSELF));
				}
				if (!copy.isEmpty()) { r.local = copy; }
			}
			return r;
		}
		if (hasMyself) {
			r.hasMyself = true;
			r.myself = myself;
		}
		if (local != null) {
			r.local = new HashMap<>(local);
		} else if (smallKeys != null && smallSize > 0) {
			r.smallKeys = smallKeys.clone();
			r.smallVals = smallVals.clone();
			r.smallSize = smallSize;
		} else if (singleKey != null) {
			r.singleKey = singleKey;
			r.singleVal = singleVal;
		}
		return r;
	}

	@Override
	public ExecutionContext createChildContext(final ISymbol command) {
		return create(this, command);
	}

	@SuppressWarnings ("unchecked")
	@Override
	public Map<? extends String, ? extends Object> getLocalVars() {
		final ConcurrentHashMap<String, Object> cm = concurrentLocal;
		if (cm != null) {
			if (cm.isEmpty()) return Collections.EMPTY_MAP;
			final Map<String, Object> copy = new HashMap<>(cm.size() * 2);
			cm.forEach((k, v) -> copy.put(k, decode(v)));
			return copy;
		}
		if (local != null) {
			final Map<String, Object> copy = new HashMap<>(local.size() * 2 + (hasMyself ? 2 : 0));
			if (hasMyself) { copy.put(IKeyword.MYSELF, myself); }
			local.forEach((k, v) -> copy.put(k, decode(v)));
			return copy;
		}
		if (smallKeys != null && smallSize > 0) {
			final Map<String, Object> copy = new HashMap<>((smallSize + (hasMyself ? 1 : 0)) * 2);
			if (hasMyself) { copy.put(IKeyword.MYSELF, myself); }
			for (int i = 0; i < smallSize; i++) { copy.put(smallKeys[i], smallVals[i]); }
			return copy;
		}
		if (hasMyself && singleKey != null) {
			final Map<String, Object> copy = new HashMap<>(4);
			copy.put(IKeyword.MYSELF, myself);
			copy.put(singleKey, singleVal);
			return copy;
		}
		if (hasMyself) return Collections.singletonMap(IKeyword.MYSELF, myself);
		return singleKey == null ? Collections.EMPTY_MAP : Collections.singletonMap(singleKey, singleVal);
	}

	@Override
	public void clearLocalVars() {
		final ConcurrentHashMap<String, Object> cm = concurrentLocal;
		if (cm != null) {
			cm.clear();
			return;
		}
		hasMyself = false;
		myself = null;
		singleKey = null;
		singleVal = null;
		if (smallKeys != null) {
			for (int i = 0; i < smallSize; i++) {
				smallKeys[i] = null;
				smallVals[i] = null;
			}
			smallSize = 0;
		}
		local = null;
	}

	private void putLocalUnlocked(final String varName, final Object val) {
		final ConcurrentHashMap<String, Object> cm = concurrentLocal;
		if (cm != null) {
			cm.put(varName, encode(val));
			return;
		}
		if (isMyselfKey(varName)) {
			hasMyself = true;
			myself = val;
			return;
		}
		if (local != null) {
			local.put(varName, encode(val));
			return;
		}
		if (smallKeys != null) {
			for (int i = 0; i < smallSize; i++) {
				final String k = smallKeys[i];
				if (k == varName || k.equals(varName)) {
					smallVals[i] = val;
					return;
				}
			}
			if (smallSize < SMALL_CAPACITY) {
				smallKeys[smallSize] = varName;
				smallVals[smallSize] = val;
				smallSize++;
				return;
			}
			// Spill to HashMap when exceeding SMALL_CAPACITY
			final Map<String, Object> m = new HashMap<>(SMALL_CAPACITY * 2);
			for (int i = 0; i < smallSize; i++) {
				m.put(smallKeys[i], encode(smallVals[i]));
				smallKeys[i] = null;
				smallVals[i] = null;
			}
			smallKeys = null;
			smallVals = null;
			smallSize = 0;
			m.put(varName, encode(val));
			local = m;
			return;
		}
		if (singleKey == null || singleKey == varName || singleKey.equals(varName)) {
			singleKey = varName;
			singleVal = val;
			return;
		}
		smallKeys = new String[SMALL_CAPACITY];
		smallVals = new Object[SMALL_CAPACITY];
		smallKeys[0] = singleKey;
		smallVals[0] = singleVal;
		smallKeys[1] = varName;
		smallVals[1] = val;
		smallSize = 2;
		singleKey = null;
		singleVal = null;
	}

	@Override
	public void putLocalVar(final String varName, final Object val) {
		if (shared) {
			ensureConcurrentLocal().put(varName, encode(val));
		} else {
			putLocalUnlocked(varName, val);
		}
	}

	@Override
	public Object getLocalVar(final String string) {
		if (shared) {
			final ConcurrentHashMap<String, Object> cm = concurrentLocal;
			if (cm == null) return null;
			final Object raw = cm.get(string);
			return raw == null ? null : decode(raw);
		}
		final Object v = tryGetLocal(string);
		return v == ABSENT ? null : v;
	}

	@Override
	public boolean hasLocalVar(final String name) {
		if (shared) {
			final ConcurrentHashMap<String, Object> cm = concurrentLocal;
			return cm != null && cm.containsKey(name);
		}
		return hasLocal(name);
	}

	@Override
	public void removeLocalVar(final String name) {
		if (shared) {
			final ConcurrentHashMap<String, Object> cm = concurrentLocal;
			if (cm != null) { cm.remove(name); }
			return;
		}
		final ConcurrentHashMap<String, Object> cm = concurrentLocal;
		if (cm != null) {
			cm.remove(name);
			return;
		}
		if (isMyselfKey(name)) {
			hasMyself = false;
			myself = null;
			return;
		}
		if (local != null) {
			local.remove(name);
		} else if (smallKeys != null) {
			for (int i = 0; i < smallSize; i++) {
				final String k = smallKeys[i];
				if (k == name || k.equals(name)) {
					final int last = --smallSize;
					smallKeys[i] = smallKeys[last];
					smallVals[i] = smallVals[last];
					smallKeys[last] = null;
					smallVals[last] = null;
					return;
				}
			}
		} else if (singleKey != null && (singleKey == name || singleKey.equals(name))) {
			singleKey = null;
			singleVal = null;
		}
	}

	@Override
	public String toString() {
		return "execution context " + getLocalVars();
	}

	@Override
	public ISymbol getCurrentSymbol() { return command; }

	@Override
	public void setCurrentSymbol(final ISymbol statement) { command = statement; }

}