/*******************************************************************************************************
 *
 * CompiledDelegate.java, in gama.api, is part of the source code of the GAMA modeling and simulation platform
 * (v.2025-03).
 *
 * (c) 2007-2026 UMI 209 UMMISCO IRD/SU & Partners (IRIT, MIAT, ESPACE-DEV, CTU)
 *
 * Visit https://github.com/gama-platform/gama for license information and contacts.
 *
 ********************************************************************************************************/
package gama.api.compilation.acceleration;

import gama.api.kernel.object.IClass;
import gama.api.runtime.scope.IScope;

/**
 * Field-based holder for the compiled form of one runtime element (expression, sequence, action, species, model...).
 * <p>
 * A runtime class keeps one instance per compilable element and asks it for the compiled form on its hot path. The
 * holder caches successful compilations and declined attempts (so the accelerator is not asked again), and the
 * runtime class {@linkplain #clear() clears} it whenever the element is rebuilt or disposed. Without an installed
 * accelerator, every query returns {@code null} after one interface call and the caller runs its interpreted path.
 * </p>
 * <p>
 * Accelerators may also use the holder as an opaque, element-owned slot ({@link #load()}/{@link #store(Object)}) for
 * state they must validate themselves, such as programs keyed by a schedule order. Such state must never be shared
 * across models, since it may reference resolved statements, operators and generated classes.
 * </p>
 *
 * @param <T>
 *            the compiled form
 */
public final class CompiledDelegate<T> {

	/** Compiles {@code source} for {@code owner} in {@code model}; {@code null} declines compilation. */
	@FunctionalInterface
	public interface Compiler<S, T> {
		T compile(IExecutionAccelerator accelerator, S source, IClass owner, IClass model);
	}

	private static final Object DECLINED = new Object();

	private volatile Object value;

	/**
	 * Returns the compiled form when acceleration applies to {@code scope} (not benchmarking or tracing) and to
	 * {@code owner}, compiling it on first use. Returns {@code null} when the interpreter must run.
	 */
	@SuppressWarnings ("unchecked")
	public <S> T get(final IScope scope, final IClass owner, final S source,
			final Compiler<? super S, ? extends T> compiler) {
		if (source == null || !ExecutionAcceleration.isActive(scope, owner)) return null;
		final Object v = value;
		if (v != null) return v == DECLINED ? null : (T) v;
		return getOrCompile(ExecutionAcceleration.get(), owner, scope == null ? null : scope.getModel(), source,
				compiler);
	}

	/**
	 * Returns the compiled form for an explicit owner and model when acceleration is enabled for them, compiling it on
	 * first use. Benchmarking and tracing checks are the caller's responsibility.
	 */
	@SuppressWarnings ("unchecked")
	public <S> T getForOwner(final IClass owner, final IClass model, final S source,
			final Compiler<? super S, ? extends T> compiler) {
		if (source == null || !ExecutionAcceleration.isGloballyEnabled()
				|| (model != null && model.isBytecodeCompilationDisabled())
				|| (owner != null && owner.isBytecodeCompilationDisabled()))
			return null;
		final Object v = value;
		if (v != null) return v == DECLINED ? null : (T) v;
		return getOrCompile(ExecutionAcceleration.get(), owner, model, source, compiler);
	}

	@SuppressWarnings ("unchecked")
	private <S> T getOrCompile(final IExecutionAccelerator accelerator, final IClass owner, final IClass model,
			final S source, final Compiler<? super S, ? extends T> compiler) {
		Object v = value;
		if (v == null) {
			synchronized (this) {
				v = value;
				if (v == null) {
					final T built = compiler.compile(accelerator, source, owner, model);
					if (built == null && accelerator.isCompiling(source)) return null;
					v = built == null ? DECLINED : built;
					value = v;
				}
			}
		}
		return v == DECLINED ? null : (T) v;
	}

	/** Returns the cached compiled form, or {@code null} if none was compiled or compilation was declined. */
	@SuppressWarnings ("unchecked")
	public T compiled() {
		final Object v = value;
		return v == null || v == DECLINED ? null : (T) v;
	}

	/** Returns true when {@code candidate} is the currently cached compiled form. */
	public boolean holds(final Object candidate) {
		return candidate != null && value == candidate;
	}

	/** Returns the raw accelerator-owned state, or {@code null}. */
	public Object load() {
		final Object v = value;
		return v == DECLINED ? null : v;
	}

	/** Replaces the raw accelerator-owned state. */
	public void store(final Object state) { value = state; }

	/** Forgets any compiled form or state; the next query compiles again. */
	public void clear() { value = null; }
}
