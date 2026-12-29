/*******************************************************************************************************
 *
 * ExecutionAcceleration.java, in gama.api, is part of the source code of the GAMA modeling and simulation platform
 * (v.2025-03).
 *
 * (c) 2007-2026 UMI 209 UMMISCO IRD/SU & Partners (IRIT, MIAT, ESPACE-DEV, CTU)
 *
 * Visit https://github.com/gama-platform/gama for license information and contacts.
 *
 ********************************************************************************************************/
package gama.api.compilation.acceleration;

import gama.api.GAMA;
import gama.api.gaml.expressions.IExpression;
import gama.api.kernel.agent.IAgentConstructor;
import gama.api.kernel.agent.IPopulation;
import gama.api.kernel.object.IClass;
import gama.api.kernel.species.ISpecies;
import gama.api.runtime.scope.IScope;
import gama.dev.DEBUG;

/**
 * Entry point of the runtime to the installed {@link IExecutionAccelerator}. Without the optional accelerator bundle,
 * {@link #get()} returns {@link IExecutionAccelerator#NONE} and GAMA interprets every model.
 */
public final class ExecutionAcceleration {

	private static volatile IExecutionAccelerator accelerator = IExecutionAccelerator.NONE;
	/** Fast primitive cache of whether the installed accelerator is globally enabled (updated on preference change). */
	private static volatile boolean globallyEnabled;

	private ExecutionAcceleration() {}

	/** Returns the installed accelerator, never {@code null}. */
	public static IExecutionAccelerator get() { return accelerator; }

	/** Returns true when an accelerator other than the interpreter-only default is installed. */
	public static boolean isAvailable() { return accelerator != IExecutionAccelerator.NONE; }

	/** Returns true when an accelerator is installed and globally enabled (fast single volatile read). */
	public static boolean isGloballyEnabled() { return globallyEnabled; }

	/** Updates the cached global enabled state (called by the installed accelerator when its preference toggles). */
	public static void setGloballyEnabled(final boolean enabled) {
		globallyEnabled = enabled && accelerator != IExecutionAccelerator.NONE;
	}

	/**
	 * Registers the accelerator of the optional bytecode compiler bundle, from its activator. Only one can be
	 * registered: compiled forms of different accelerators cannot share the caches of runtime elements.
	 */
	public static synchronized void register(final IExecutionAccelerator candidate) {
		if (candidate == null || candidate == accelerator) return;
		if (isAvailable()) {
			DEBUG.ERR("Ignoring execution accelerator " + candidate.getName() + ": " + accelerator.getName()
					+ " is already installed");
			return;
		}
		accelerator = candidate;
		globallyEnabled = candidate.isEnabled(null, null);
	}

	/**
	 * Returns true when compiled code may run in {@code scope} for code owned by {@code owner}: the accelerator is
	 * enabled for them and the scope is neither benchmarking nor tracing statements, which require the interpreter.
	 */
	public static boolean isActive(final IScope scope, final IClass owner) {
		if (!globallyEnabled || GAMA.isBenchmarking() || (scope != null && scope.isTracing())) return false;
		final IClass model = scope == null ? null : scope.getModel();
		return (model == null || !model.isBytecodeCompilationDisabled())
				&& (owner == null || !owner.isBytecodeCompilationDisabled());
	}

	/** Returns the generated agent factory of the population, or the standard constructor of its species. */
	public static IAgentConstructor constructorFor(final IPopulation<?> population, final IScope scope) {
		final IAgentConstructor factory = accelerator.agentFactory(population, scope);
		return factory != null ? factory : population.getSpecies().getDescription().getConstructor();
	}

	/** Evaluates a scheduling facet of {@code species}, compiled when possible, in the current host scope. */
	public static Object evaluateSchedulingFacet(final IScope scope, final ISpecies species, final IExpression<?> facet) {
		final ICompiledExpression code = species == null ? null : accelerator.schedulingFacet(scope, species, facet);
		return code == null ? facet.value(scope) : code.eval(scope, scope.getCurrentObjectOrAgent());
	}
}
