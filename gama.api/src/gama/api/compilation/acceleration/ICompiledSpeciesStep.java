/*******************************************************************************************************
 *
 * ICompiledSpeciesStep.java, in gama.api, is part of the source code of the GAMA modeling and simulation platform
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
import gama.api.types.geometry.IShape;

/**
 * Functional interface implemented by accelerator-generated classes that fuse a species's {@code update:} variable
 * recomputation (with inline min/max clamping and direct slot writes) and {@code ReflexArchitecture} reflex dispatch
 * across a batch of agents.
 */
@FunctionalInterface
public interface ICompiledSpeciesStep {

	/** Optional executable entry point supplied by the generated agent factory. */
	interface Provider {
		ICompiledSpeciesStep getCompiledStep(IScope scope, IClass model);
	}

	/**
	 * Steps the first {@code count} living agents in {@code agents}, returning {@code false} if execution failed or was
	 * interrupted.
	 */
	boolean stepBatch(IScope scope, IShape[] agents, int count);

	/**
	 * Steps the living agents in the half-open slice {@code agents[begin..end)}, returning {@code false} if execution
	 * failed or was interrupted. Parallel stepping uses this entry point so each worker partition executes the compiled
	 * batch loop directly without copying its slice.
	 */
	default boolean stepBatch(final IScope scope, final IShape[] agents, final int begin, final int end) {
		if (begin == 0) return stepBatch(scope, agents, end);
		final int len = end - begin;
		if (len <= 0) return true;
		return stepBatch(scope, java.util.Arrays.copyOfRange(agents, begin, end), len);
	}
}
