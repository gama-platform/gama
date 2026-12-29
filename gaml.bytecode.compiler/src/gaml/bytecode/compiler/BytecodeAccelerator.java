/*******************************************************************************************************
 *
 * BytecodeAccelerator.java, in gaml.bytecode.compiler, is part of the source code of the GAMA modeling and simulation platform
 * (v.2025-03).
 *
 * (c) 2007-2026 UMI 209 UMMISCO IRD/SU & Partners (IRIT, MIAT, ESPACE-DEV, CTU)
 *
 * Visit https://github.com/gama-platform/gama for license information and contacts.
 *
 ********************************************************************************************************/
package gaml.bytecode.compiler;

import java.util.Map;

import gama.api.compilation.acceleration.ICompiledAgentFactory;
import gama.api.compilation.acceleration.CompiledDelegate;
import gama.api.compilation.acceleration.ICompiledExpression;
import gama.api.compilation.acceleration.CompiledSequence;
import gama.api.compilation.acceleration.ICompiledSpeciesStep;
import gama.api.compilation.acceleration.ICompiledStatement;
import gama.api.compilation.acceleration.ICompiledWorldStep;
import gama.api.compilation.acceleration.IExecutionAccelerator;
import gama.api.gaml.expressions.IExpression;
import gama.api.gaml.statements.AbstractStatementSequence;
import gama.api.gaml.statements.ActionStatement;
import gama.api.gaml.statements.IStatement;
import gama.api.gaml.symbols.IVariable;
import gama.api.gaml.types.IType;
import gama.api.kernel.agent.IAgent;
import gama.api.kernel.agent.IPopulation;
import gama.api.kernel.object.IClass;
import gama.api.kernel.object.IObject;
import gama.api.kernel.skill.IArchitecture;
import gama.api.kernel.species.IExperimentSpecies;
import gama.api.kernel.species.IModelSpecies;
import gama.api.kernel.species.ISpecies;
import gama.api.runtime.IExecutable;
import gama.api.runtime.scope.IScope;
import gama.api.utils.prefs.GamaPreferences;
import gama.api.utils.prefs.Pref;

/**
 * The GAML bytecode compiler, registered with the runtime by {@link BytecodeCompilerActivator}.
 *
 * <p>
 * This class holds every compilation policy: when compilation is enabled, which runtime constructs are lowered, and
 * how compiled artefacts are cached and invalidated. The runtime only calls this interface through its uniform
 * hooks and always keeps its interpreted path as the fallback whenever a method returns {@code null}.
 * </p>
 *
 * <h2>Enablement</h2>
 * <ul>
 * <li>{@code -Dgama.bytecode=true|false} overrides the {@link #COMPILATION preference} (default true);</li>
 * <li>{@code @no_compilation} on a model (or a species or class of it) disables compilation for it;</li>
 * <li>benchmarking and statement tracing always run interpreted (checked by the runtime).</li>
 * </ul>
 */
public final class BytecodeAccelerator implements IExecutionAccelerator {

	/** Preference enabling bytecode compilation. Declared here so it exists only when this bundle is installed. */
	public static final Pref<Boolean> COMPILATION = GamaPreferences
			.create("pref_optimize_bytecode_compilation",
					"Compile hot GAML behaviors and expressions to JVM bytecode (experimental)", true, IType.BOOL, true)
			.in(GamaPreferences.Experimental.NAME, GamaPreferences.Experimental.UNSAFE).inPlayer(false);

	/** Compiled scheduling facets of a micro-species, bound to the host and model they were compiled for. */
	record SchedulingProgram(IClass host, IClass model, IExpression<?> parallelFacet, ICompiledExpression schedule,
			ICompiledExpression frequency, ICompiledExpression parallel) {}

	/** Compiled world step, bound to the exact architecture, reflex order and updatable globals. */
	record WorldProgram(IArchitecture architecture, IStatement[] reflexes, IVariable[] updates,
			ICompiledWorldStep step) {
		boolean matches(final IArchitecture arch, final IStatement[] ordered, final IVariable[] vars) {
			if (arch != architecture || ordered != reflexes || vars.length != updates.length) return false;
			for (int i = 0; i < vars.length; i++) { if (vars[i] != updates[i]) return false; }
			return true;
		}
	}

	/** Compiled reflex dispatch, bound to the identity of the reflex array it was built from. */
	private record Dispatch(IStatement[] order, IExecutable code) {}

	/** Creates the accelerator; called once by {@link BytecodeCompilerActivator}. */
	BytecodeAccelerator() {}

	@Override
	public String getName() { return "GAML bytecode compiler"; }

	@Override
	public boolean isEnabled(final IClass owner, final IClass model) {
		return BytecodeRuntime.isEnabled(owner, model);
	}

	@Override
	public boolean isCompiling(final Object source) {
		return source instanceof ActionStatement action && GamlBytecodeCompiler.isCompilingAction(action);
	}

	@Override
	public ICompiledExpression compileExpression(final IExpression<?> expression, final IClass owner,
			final IClass model) {
		return GamlBytecodeCompiler.compileExpression(expression, owner, model);
	}

	@Override
	public CompiledSequence compileSequence(final AbstractStatementSequence sequence, final IClass owner,
			final IClass model) {
		return GamlBytecodeCompiler.compileSequence(sequence, owner, model);
	}

	@Override
	public CompiledSequence speciesBody(final AbstractStatementSequence sequence, final IObject self,
			final IClass model) {
		final IClass owner = self == null ? null : self.getSpecies();
		final AcceleratorState state = AcceleratorState.peek(owner);
		return state != null && isEnabled(owner, model) && state.factory instanceof ICompiledStatement.Provider p
				? p.bodyFor(sequence, self, model) : null;
	}

	@Override
	public IExecutable reflexDispatch(final IScope scope, final IStatement[] reflexes,
			final CompiledDelegate<Object> cache) {
		// A single reflex gains nothing from a dispatch class.
		if (reflexes == null || reflexes.length <= 1 || cache == null) return null;
		Object current = cache.load();
		if (!(current instanceof Dispatch d) || d.order() != reflexes) {
			synchronized (cache) {
				current = cache.load();
				if (!(current instanceof Dispatch d2) || d2.order() != reflexes) {
					// The architecture replaces its array whenever behaviors change: never reuse a previous order.
					current = new Dispatch(reflexes, GamlBytecodeCompiler.compileReflexDispatch(reflexes));
					cache.store(current);
				}
			}
		}
		return ((Dispatch) current).code();
	}

	@Override
	public ICompiledSpeciesStep speciesStep(final IScope scope, final ISpecies species) {
		final IClass model = scope == null ? null : scope.getModel();
		if (species == null || !isEnabled(species, model)) return null;
		final AcceleratorState state = AcceleratorState.of(species);
		if (state == null) return null;
		if (state.factory instanceof ICompiledSpeciesStep.Provider provider) {
			final ICompiledSpeciesStep step = provider.getCompiledStep(scope, model);
			if (step != null) return step;
		}
		Object cs = state.step;
		if (cs != null) return cs == AcceleratorState.DECLINED ? null : (ICompiledSpeciesStep) cs;
		if (species instanceof IModelSpecies || species instanceof IExperimentSpecies || species.hasMicroSpecies()) {
			state.step = AcceleratorState.DECLINED;
			return null;
		}
		final IPopulation<? extends IAgent> pop = species.getPopulation(scope);
		if (pop == null) return null;
		synchronized (state) {
			cs = state.step;
			if (cs != null) return cs == AcceleratorState.DECLINED ? null : (ICompiledSpeciesStep) cs;
			final ICompiledSpeciesStep built = buildSpeciesStep(species, model, pop);
			state.step = built == null ? AcceleratorState.DECLINED : built;
			return built;
		}
	}

	private static ICompiledSpeciesStep buildSpeciesStep(final ISpecies species, final IClass model,
			final IPopulation<? extends IAgent> pop) {
		if (pop.isStepOverriden()) return null;
		final IStatement.WithArgs stepAction = species.getAction(ISpecies.stepActionName);
		if (stepAction == null || stepAction.getDescription() == null || !stepAction.getDescription().isBuiltIn())
			return null;
		final IArchitecture control = species.getArchitecture();
		if (control == null) return null;
		final IStatement[] reflexes = control.getPlainReflexes();
		if (reflexes != null) {
			if (species.isGrid() && pop instanceof IPopulation.Grid) {
				final ICompiledSpeciesStep soaStep =
						GamlBytecodeCompiler.compileSoaGridStep(species, model, pop.getUpdatableVars(), reflexes);
				if (soaStep != null) return soaStep;
			}
			return GamlBytecodeCompiler.compileSpeciesStep(species, model, pop.getUpdatableVars(), reflexes);
		}
		final IArchitecture.FsmSpec fsmSpec = control.getFsmSpec();
		return fsmSpec == null ? null
				: GamlBytecodeCompiler.compileFsmSpeciesStep(species, model, pop.getUpdatableVars(), fsmSpec);
	}

	@Override
	public ICompiledExpression schedulingFacet(final IScope scope, final ISpecies species, final IExpression<?> facet) {
		if (facet == null || facet.isConst() || scope == null) return null;
		final IClass host = species.getMacroSpecies();
		final IClass model = scope.getModel();
		if (host == null || model == null || !isEnabled(species, model) || host.isBytecodeCompilationDisabled()
				|| scope.isTracing() || scope.getSimulation() == null || scope.getSimulation().getSpecies() != model)
			return null;
		final IObject self = scope.getCurrentObjectOrAgent();
		if (self == null || self.getSpecies() != host) return null;
		final AcceleratorState state = AcceleratorState.of(species);
		if (state == null) return null;
		final IExpression<?> schedule = species.getSchedule();
		final IExpression<?> frequency = species.getFrequency();
		final IExpression<?> parallel = species.getConcurrency();
		SchedulingProgram program = state.scheduling;
		if (program == null || program.host() != host || program.model() != model
				|| program.parallelFacet() != parallel) {
			// Publish only complete, immutable bindings. Concurrent first evaluations can compile independently.
			program = new SchedulingProgram(host, model, parallel,
					GamlBytecodeCompiler.compileExpression(schedule, host, model),
					GamlBytecodeCompiler.compileExpression(frequency, host, model),
					GamlBytecodeCompiler.compileExpression(parallel, host, model));
			state.scheduling = program;
		}
		return facet == schedule ? program.schedule() : facet == frequency ? program.frequency()
				: facet == program.parallelFacet() ? program.parallel() : null;
	}

	/**
	 * Hidden class data references the resolved statements and operators of this exact model, including imports.
	 * Reuse them across simulations, never across recompilations, bundle reloads or JVMs. The bytecode switch is a
	 * runtime gate; disabling it must not cache a skipped preparation as a successful one.
	 */
	@Override
	public void prepareModel(final IModelSpecies model) {
		if (model == null || !BytecodeRuntime.isEnabled(model)) return;
		final AcceleratorState state = AcceleratorState.of(model);
		if (state == null || state.precompiled) return;
		synchronized (state) {
			if (state.precompiled || !BytecodeRuntime.isEnabled(model)) return;
			GamlBytecodeCompiler.precompileModel(model);
			state.precompiled = BytecodeRuntime.isEnabled(model);
		}
	}

	@Override
	public ICompiledWorldStep worldStep(final IModelSpecies model, final IVariable[] updates) {
		final IArchitecture architecture = model == null ? null : model.getArchitecture();
		if (architecture == null || updates == null || !BytecodeRuntime.isEnabled(model)) return null;
		final IStatement[] reflexes = architecture.getPlainReflexes();
		if (reflexes == null) return null;
		final AcceleratorState state = AcceleratorState.of(model);
		if (state == null) return null;
		WorldProgram cached = state.world;
		if (cached != null && cached.matches(architecture, reflexes, updates)) return cached.step();
		synchronized (state) {
			cached = state.world;
			if (cached == null || !cached.matches(architecture, reflexes, updates)) {
				final IVariable[] ordered = updates.clone();
				state.world = cached = new WorldProgram(architecture, reflexes, ordered,
						GamlBytecodeCompiler.compileWorldStep(model, reflexes, ordered));
			}
			return cached.step();
		}
	}

	@Override
	public ICompiledAgentFactory agentFactory(final IPopulation<?> population, final IScope scope) {
		return population == null ? null : SpeciesClassGenerator.getFactory(population, scope);
	}

	@Override
	public IObject createObject(final IScope scope, final IClass cls, final Map<String, Object> values) {
		final ObjectClassGenerator.Factory factory = ObjectClassGenerator.getFactory(cls);
		return factory == null ? null : factory.create(scope, cls, values);
	}
}
