/*******************************************************************************************************
 *
 * IExecutionAccelerator.java, in gama.api, is part of the source code of the GAMA modeling and simulation platform
 * (v.2025-03).
 *
 * (c) 2007-2026 UMI 209 UMMISCO IRD/SU & Partners (IRIT, MIAT, ESPACE-DEV, CTU)
 *
 * Visit https://github.com/gama-platform/gama for license information and contacts.
 *
 ********************************************************************************************************/
package gama.api.compilation.acceleration;

import java.util.Map;

import gama.api.gaml.expressions.IExpression;
import gama.api.gaml.statements.AbstractStatementSequence;
import gama.api.gaml.statements.IStatement;
import gama.api.gaml.symbols.IVariable;
import gama.api.kernel.agent.IPopulation;
import gama.api.kernel.object.IClass;
import gama.api.kernel.object.IObject;
import gama.api.kernel.species.IModelSpecies;
import gama.api.kernel.species.ISpecies;
import gama.api.runtime.IExecutable;
import gama.api.runtime.scope.IScope;

/**
 * Optional service that replaces parts of GAML interpretation with compiled code.
 * <p>
 * GAMA always runs models by interpretation. The optional {@code gaml.bytecode.compiler} bundle, started by
 * {@code GamaBundleLoader} when present, may register an accelerator ({@link ExecutionAcceleration#register}) that
 * supplies compiled forms for some runtime elements. Every method may decline by returning
 * {@code null}; the runtime then runs its interpreted path. A compiled form must preserve the interpreted semantics,
 * including scopes, errors, interruptions and listeners, or decline.
 * </p>
 * <p>
 * Runtime classes do not decide eligibility: they hold {@link CompiledDelegate} caches and call this service. The
 * accelerator owns the enablement policy ({@link #isEnabled(IClass, IClass)}), eligibility rules and the content of
 * those caches. Benchmarking and statement tracing always use the interpreter
 * ({@link ExecutionAcceleration#isActive(IScope, IClass)}).
 * </p>
 */
public interface IExecutionAccelerator {

	/** The interpreter-only default, used when no accelerator is registered. */
	IExecutionAccelerator NONE = new IExecutionAccelerator() {};

	/** Returns a short name for logs and documentation. */
	default String getName() { return "interpreter"; }

	/**
	 * Returns true when this accelerator may compile code owned by {@code owner} in {@code model}. Either may be
	 * {@code null} when unknown. Implementations combine user preferences, system properties and model pragmas.
	 */
	default boolean isEnabled(final IClass owner, final IClass model) {
		return false;
	}

	/**
	 * Returns true when a {@code null} compilation of {@code source} is only temporary (for example during a recursive
	 * compilation) and must not be cached as declined.
	 */
	default boolean isCompiling(final Object source) {
		return false;
	}

	/** Compiles a stand-alone expression, or returns {@code null}. */
	default ICompiledExpression compileExpression(final IExpression<?> expression, final IClass owner,
			final IClass model) {
		return null;
	}

	/** Compiles the children of a statement sequence, or returns {@code null}. */
	default CompiledSequence compileSequence(final AbstractStatementSequence sequence, final IClass owner,
			final IClass model) {
		return null;
	}

	/**
	 * Returns the body generated for {@code sequence} in the class of {@code self}, or {@code null}. Only called for
	 * sequences previously marked with {@link AbstractStatementSequence#markSpeciesBody()}.
	 */
	default CompiledSequence speciesBody(final AbstractStatementSequence sequence, final IObject self,
			final IClass model) {
		return null;
	}

	/**
	 * Returns a compiled dispatch of the ordered {@code reflexes} of the current agent, or {@code null}. The cache
	 * belongs to the calling architecture; the order may change when its behaviors are rebuilt.
	 */
	default IExecutable reflexDispatch(final IScope scope, final IStatement[] reflexes,
			final CompiledDelegate<Object> cache) {
		return null;
	}

	/**
	 * Returns a compiled step for a batch of agents of {@code species} scheduled sequentially, or {@code null}. The
	 * accelerator must verify that the species keeps the built-in step.
	 */
	default ICompiledSpeciesStep speciesStep(final IScope scope, final ISpecies species) {
		return null;
	}

	/**
	 * Returns a compiled scheduling facet ({@code schedules:}, {@code frequency:} or {@code parallel:}) of
	 * {@code species}, evaluated in the scope of its host, or {@code null}.
	 */
	default ICompiledExpression schedulingFacet(final IScope scope, final ISpecies species, final IExpression<?> facet) {
		return null;
	}

	/** Prepares a resolved model before its first simulation, for example by compiling it eagerly. */
	default void prepareModel(final IModelSpecies model) {}

	/**
	 * Returns the compiled default step of the world of {@code model} for the given ordered updatable globals, or
	 * {@code null}. The caller keeps any user-defined step and runtime phases.
	 */
	default ICompiledWorldStep worldStep(final IModelSpecies model, final IVariable[] updates) {
		return null;
	}

	/** Returns a factory for agents of generated classes for this population, or {@code null}. */
	default ICompiledAgentFactory agentFactory(final IPopulation<?> population, final IScope scope) {
		return null;
	}

	/** Creates and initializes an instance of a generated class for {@code cls}, or returns {@code null}. */
	default IObject createObject(final IScope scope, final IClass cls, final Map<String, Object> values) {
		return null;
	}
}
