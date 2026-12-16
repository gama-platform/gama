/*******************************************************************************************************
 *
 * SpeciesClassGenerator.java, in gama.core, is part of the source code of the GAMA modeling and simulation platform
 * (v.2025-03).
 *
 * (c) 2007-2026 UMI 209 UMMISCO IRD/SU & Partners (IRIT, MIAT, ESPACE-DEV, CTU)
 *
 * Visit https://github.com/gama-platform/gama for license information and contacts.
 *
 ********************************************************************************************************/
package gama.core.agent;

import static java.lang.constant.ConstantDescs.CD_Object;
import static java.lang.constant.ConstantDescs.CD_boolean;
import static java.lang.constant.ConstantDescs.CD_byte;
import static java.lang.constant.ConstantDescs.CD_double;
import static java.lang.constant.ConstantDescs.CD_int;
import static java.lang.constant.ConstantDescs.CD_void;
import static java.lang.constant.ConstantDescs.INIT_NAME;

import java.lang.classfile.ClassFile;
import java.lang.classfile.CodeBuilder;
import java.lang.classfile.Label;
import java.lang.classfile.instruction.SwitchCase;
import java.lang.constant.ClassDesc;
import java.lang.constant.MethodTypeDesc;
import java.lang.invoke.MethodHandle;
import java.lang.invoke.MethodHandles;
import java.lang.invoke.MethodType;
import java.util.ArrayList;
import java.util.IdentityHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.atomic.AtomicLong;

import gama.annotations.constants.IKeyword;
import gama.api.compilation.bytecode.BytecodeRuntime;
import gama.api.compilation.bytecode.CompiledSpeciesStep;
import gama.api.compilation.bytecode.CompiledStatement;
import gama.api.compilation.bytecode.GamlBytecodeCompiler;
import gama.api.compilation.bytecode.GamlBytecodeCompiler.CompiledSequenceResult;
import gama.api.compilation.bytecode.GamlBytecodeCompiler.InlineSequence;
import gama.api.exceptions.GamaRuntimeException;
import gama.api.gaml.statements.AbstractStatementSequence;
import gama.api.gaml.statements.IStatement;
import gama.api.gaml.symbols.IVariable;
import gama.api.kernel.agent.IAgent;
import gama.api.kernel.agent.IAgentConstructor;
import gama.api.kernel.agent.IPopulation;
import gama.api.kernel.object.AttributeLayout;
import gama.api.kernel.object.IClass;
import gama.api.kernel.object.IObject;
import gama.api.kernel.skill.IArchitecture;
import gama.api.kernel.species.ISpecies;
import gama.api.runtime.scope.IScope;
import gama.api.types.geometry.IShape;
import gama.core.agent.SpeciesMemberBodies.BoundBody;
import gama.dev.DEBUG;

/**
 * Stage 3 hidden-class generator for user-defined GAML species whose Java base is {@link MinimalAgent} or
 * {@link GamlAgent}.
 *
 * <p>
 * Generates one final hidden subclass per compiled species with real inline primitive/reference Java fields
 * ({@code _i0.._iN}, {@code _d0.._dN}, {@code _b0.._bN}, {@code _o0.._oN}), eliminating per-agent backing slot array
 * allocations ({@code int[]}, {@code double[]}, {@code boolean[]}, {@code Object[]}) and keeping every declared
 * attribute inline in the agent object itself. Because the generated class is a hidden class referenced only from its
 * owning {@link ISpecies}, it is automatically garbage-collected when the model is disposed. Eligible reflex and FSM
 * species also get a batch method on the same class; other behaviors use the existing stepping pipeline.
 * </p>
 */
public final class SpeciesClassGenerator {

	static {
		DEBUG.OFF();
	}

	/** Maximum total slotted attributes supported for inline field generation (larger species use array slots). */
	private static final int MAX_INLINE_SLOTS = 256;

	private static final MethodHandles.Lookup LOOKUP = MethodHandles.lookup();
	private static final AtomicLong CLASS_COUNTER = new AtomicLong();
	private static final String PKG_INTERNAL = "gama/core/agent/";

	private static final ClassDesc CD_MINIMAL_AGENT = ClassDesc.of(MinimalAgent.class.getName());
	private static final ClassDesc CD_GAML_AGENT = ClassDesc.of(GamlAgent.class.getName());
	private static final ClassDesc CD_IPOP = ClassDesc.of(IPopulation.class.getName());
	private static final ClassDesc CD_ISHAPE = ClassDesc.of(IShape.class.getName());
	private static final ClassDesc CD_SLOT = ClassDesc.of(AttributeLayout.Slot.class.getName());
	private static final ClassDesc CD_AIOOBE = ClassDesc.of(ArrayIndexOutOfBoundsException.class.getName());

	private static final MethodTypeDesc MTD_CTOR2 = MethodTypeDesc.of(CD_void, CD_IPOP, CD_int);
	private static final MethodTypeDesc MTD_SUPER_CTOR2 = MethodTypeDesc.of(CD_void, CD_IPOP, CD_int, CD_boolean);
	private static final MethodTypeDesc MTD_CTOR3 = MethodTypeDesc.of(CD_void, CD_IPOP, CD_int, CD_ISHAPE);
	private static final MethodTypeDesc MTD_SUPER_CTOR3 =
			MethodTypeDesc.of(CD_void, CD_IPOP, CD_int, CD_ISHAPE, CD_boolean);

	private static final MethodTypeDesc MTD_GET_INT = MethodTypeDesc.of(CD_int, CD_int);
	private static final MethodTypeDesc MTD_SET_INT = MethodTypeDesc.of(CD_void, CD_int, CD_int, CD_int);
	private static final MethodTypeDesc MTD_GET_DOUBLE = MethodTypeDesc.of(CD_double, CD_int);
	private static final MethodTypeDesc MTD_SET_DOUBLE = MethodTypeDesc.of(CD_void, CD_int, CD_int, CD_double);
	private static final MethodTypeDesc MTD_GET_BOOL = MethodTypeDesc.of(CD_boolean, CD_int);
	private static final MethodTypeDesc MTD_SET_BOOL = MethodTypeDesc.of(CD_void, CD_int, CD_int, CD_boolean);
	private static final MethodTypeDesc MTD_GET_OBJ = MethodTypeDesc.of(CD_Object, CD_int);
	private static final MethodTypeDesc MTD_SET_OBJ = MethodTypeDesc.of(CD_void, CD_int, CD_int, CD_Object);
	private static final MethodTypeDesc MTD_CLEAR_SLOT = MethodTypeDesc.of(CD_void, CD_SLOT);
	private static final MethodTypeDesc MTD_MARK_OR_CLEAR = MethodTypeDesc.of(CD_void, CD_int);
	private static final MethodTypeDesc MTD_SLOT_INT = MethodTypeDesc.of(CD_int);
	private static final MethodTypeDesc MTD_SLOT_BYTE = MethodTypeDesc.of(CD_byte);
	private static final MethodTypeDesc MTD_AIOOBE_INIT = MethodTypeDesc.of(CD_void, CD_int);
	private static final MethodType MT_STEP =
			MethodType.methodType(boolean.class, IScope.class, IShape[].class, int.class);

	private static final Object NO_FACTORY = new Object();

	private SpeciesClassGenerator() {}

	private record InlineStep(ISpecies species, IClass model, IVariable[] updates, IStatement[] reflexes,
			IArchitecture.FsmSpec fsm) {}

	/**
	 * Instantiation factory backed by the generated hidden subclass's constructors.
	 */
	public static final class Factory implements IAgentConstructor, CompiledSpeciesStep.Provider, CompiledStatement.Provider {

		private final Class<? extends MinimalAgent> generatedClass;
		private final MethodHandle ctor2;
		private final MethodHandle ctor3;
		private final InlineStep inlineStep;
		private final CompiledSpeciesStep compiledStep;
		private final IClass bodyModel;
		private final Map<AbstractStatementSequence, BoundBody> bodies;

		Factory(final Class<? extends MinimalAgent> generatedClass, final MethodHandle ctor2,
				final MethodHandle ctor3, final InlineStep inlineStep, final MethodHandle step, final IClass bodyModel,
				final Map<AbstractStatementSequence, BoundBody> bodies) {
			this.generatedClass = generatedClass;
			this.ctor2 = ctor2;
			this.ctor3 = ctor3;
			this.inlineStep = inlineStep;
			this.bodyModel = bodyModel;
			this.bodies = bodies;
			this.compiledStep = step == null ? null : (scope, agents, count) -> {
				try {
					return (boolean) step.invokeExact(scope, agents, count);
				} catch (final RuntimeException | Error e) {
					throw e;
				} catch (final Throwable t) {
					throw GamaRuntimeException.create(t, scope);
				}
			};
		}

		@Override
		public CompiledSequenceResult bodyFor(final AbstractStatementSequence sequence, final IObject self,
				final IClass model) {
			if (model != bodyModel || !generatedClass.isInstance(self)) return null;
			final BoundBody body = bodies.get(sequence);
			return body != null && body.commands() == sequence.getCommands() ? body.result() : null;
		}

		@Override
		public CompiledSpeciesStep getCompiledStep(final IScope scope, final IClass model) {
			if (inlineStep == null || scope == null || inlineStep.model() != model) return null;
			final IPopulation<?> population = inlineStep.species().getPopulation(scope);
			if (population == null || population.isStepOverriden()) return null;
			final IVariable[] actual = population.getUpdatableVars();
			final IVariable[] expected = inlineStep.updates();
			if (actual == null || actual.length != expected.length) return null;
			for (int i = 0; i < actual.length; i++) {
				if (actual[i] != expected[i]) return null;
			}
			return compiledStep;
		}

		/** Returns the generated hidden agent subclass. */
		public Class<? extends MinimalAgent> getGeneratedClass() { return generatedClass; }

		@SuppressWarnings ("rawtypes")
		@Override
		public IAgent createOneAgent(final IPopulation manager, final int index) throws GamaRuntimeException {
			try {
				return (IAgent) ctor2.invokeExact(manager, index);
			} catch (final RuntimeException | Error e) {
				throw e;
			} catch (final Throwable t) {
				throw GamaRuntimeException.create(t, manager == null ? null : manager.getHost().getScope());
			}
		}

		/** Creates a grid cell agent directly with its pre-built cell geometry. */
		public IAgent createOneAgent(final IPopulation<?> manager, final int index, final IShape geometry)
				throws GamaRuntimeException {
			try {
				return (IAgent) ctor3.invokeExact(manager, index, geometry);
			} catch (final RuntimeException | Error e) {
				throw e;
			} catch (final Throwable t) {
				throw GamaRuntimeException.create(t, manager == null ? null : manager.getHost().getScope());
			}
		}
	}

	/**
	 * Returns the {@link IAgentConstructor} to use for {@code species}, preferring a generated inline-field subclass
	 * when enabled and eligible, and falling back to the species description's standard constructor otherwise.
	 */
	public static IAgentConstructor getConstructor(final ISpecies species) {
		final Factory factory = getFactory(species);
		return factory != null ? factory : species.getDescription().getConstructor();
	}

	public static IAgentConstructor getConstructor(final IPopulation<?> population, final IScope scope) {
		final ISpecies species = population.getSpecies();
		final Factory factory = getFactory(population, scope);
		return factory != null ? factory : species.getDescription().getConstructor();
	}

	/**
	 * Returns the lazily generated {@link Factory} for {@code species}, or {@code null} when bytecode compilation is
	 * disabled, the species has no slotted attributes, or its Java base is a custom subclass.
	 */
	public static Factory getFactory(final ISpecies species) {
		return getFactory(species, null, null);
	}

	public static Factory getFactory(final IPopulation<?> population, final IScope scope) {
		return getFactory(population.getSpecies(), population, scope == null ? null : scope.getModel());
	}

	private static Factory getFactory(final ISpecies species, final IPopulation<?> population, final IClass model) {
		if (species == null || !BytecodeRuntime.isEnabled(species)) return null;
		final Object cached = species.getGeneratedFactory();
		if (cached != null) return cached == NO_FACTORY ? null : (Factory) cached;
		synchronized (species) {
			final Object again = species.getGeneratedFactory();
			if (again != null) return again == NO_FACTORY ? null : (Factory) again;
			final Factory built = tryGenerate(species, population, model);
			species.setGeneratedFactory(built == null ? NO_FACTORY : built);
			return built;
		}
	}

	/**
	 * Generates an inline-field subclass directly for a given base class and layout (also used by standalone tests).
	 */
	public static Factory generateForLayout(final Class<?> javaBase, final AttributeLayout layout) {
		return generateForLayout(javaBase, layout, null, null);
	}

	@SuppressWarnings ("unchecked")
	private static Factory generateForLayout(final Class<?> javaBase, final AttributeLayout layout,
			final InlineStep inlineStep, final SpeciesMemberBodies members) {
		if (layout == null || layout.isEmpty() || layout.totalCount() > MAX_INLINE_SLOTS) return null;
		final ClassDesc superDesc;
		if (javaBase == MinimalAgent.class) {
			superDesc = CD_MINIMAL_AGENT;
		} else if (javaBase == GamlAgent.class) {
			superDesc = CD_GAML_AGENT;
		} else {
			return null;
		}
		try {
			final String internalName = PKG_INTERNAL + "GenAgent$" + CLASS_COUNTER.incrementAndGet();
			final ClassDesc thisDesc = ClassDesc.ofInternalName(internalName);
			final ClassFile classFile = BytecodeRuntime.classFileFor(LOOKUP, thisDesc, superDesc);
			final int intCount = layout.intCount();
			final int doubleCount = layout.doubleCount();
			final int boolCount = layout.boolCount();
			final int objCount = layout.objCount();

			final List<Object> classData = new ArrayList<>();
			final Map<AbstractStatementSequence, InlineSequence> emitted = new IdentityHashMap<>();
			final byte[] bytes = classFile.build(thisDesc, clb -> {
				clb.withVersion(ClassFile.JAVA_21_VERSION, 0);
				clb.withFlags(ClassFile.ACC_PUBLIC | ClassFile.ACC_FINAL);
				clb.withSuperclass(superDesc);

				for (int i = 0; i < intCount; i++) { clb.withField("_i" + i, CD_int, ClassFile.ACC_PUBLIC); }
				for (int i = 0; i < doubleCount; i++) { clb.withField("_d" + i, CD_double, ClassFile.ACC_PUBLIC); }
				for (int i = 0; i < boolCount; i++) { clb.withField("_b" + i, CD_boolean, ClassFile.ACC_PUBLIC); }
				for (int i = 0; i < objCount; i++) { clb.withField("_o" + i, CD_Object, ClassFile.ACC_PUBLIC); }

				// Constructor (IPopulation, int) -> super(pop, index, false)
				clb.withMethodBody(INIT_NAME, MTD_CTOR2, ClassFile.ACC_PUBLIC, cb -> {
					cb.aload(0);
					cb.aload(1);
					cb.iload(2);
					cb.iconst_0();
					cb.invokespecial(superDesc, INIT_NAME, MTD_SUPER_CTOR2);
					cb.return_();
				});

				// Constructor (IPopulation, int, IShape) -> super(pop, index, geom, false)
				clb.withMethodBody(INIT_NAME, MTD_CTOR3, ClassFile.ACC_PUBLIC, cb -> {
					cb.aload(0);
					cb.aload(1);
					cb.iload(2);
					cb.aload(3);
					cb.iconst_0();
					cb.invokespecial(superDesc, INIT_NAME, MTD_SUPER_CTOR3);
					cb.return_();
				});

				if (intCount > 0) {
					clb.withMethodBody("getIntSlot", MTD_GET_INT, ClassFile.ACC_PUBLIC | ClassFile.ACC_FINAL,
							cb -> emitGetterSwitch(cb, thisDesc, "_i", CD_int, intCount));
					clb.withMethodBody("setIntSlot", MTD_SET_INT, ClassFile.ACC_PUBLIC | ClassFile.ACC_FINAL,
							cb -> emitSetterSwitch(cb, thisDesc, superDesc, "_i", CD_int, intCount));
				}
				if (doubleCount > 0) {
					clb.withMethodBody("getDoubleSlot", MTD_GET_DOUBLE, ClassFile.ACC_PUBLIC | ClassFile.ACC_FINAL,
							cb -> emitGetterSwitch(cb, thisDesc, "_d", CD_double, doubleCount));
					clb.withMethodBody("setDoubleSlot", MTD_SET_DOUBLE, ClassFile.ACC_PUBLIC | ClassFile.ACC_FINAL,
							cb -> emitSetterSwitch(cb, thisDesc, superDesc, "_d", CD_double, doubleCount));
				}
				if (boolCount > 0) {
					clb.withMethodBody("getBoolSlot", MTD_GET_BOOL, ClassFile.ACC_PUBLIC | ClassFile.ACC_FINAL,
							cb -> emitGetterSwitch(cb, thisDesc, "_b", CD_boolean, boolCount));
					clb.withMethodBody("setBoolSlot", MTD_SET_BOOL, ClassFile.ACC_PUBLIC | ClassFile.ACC_FINAL,
							cb -> emitSetterSwitch(cb, thisDesc, superDesc, "_b", CD_boolean, boolCount));
				}
				if (objCount > 0) {
					clb.withMethodBody("getObjSlot", MTD_GET_OBJ, ClassFile.ACC_PUBLIC | ClassFile.ACC_FINAL,
							cb -> emitGetterSwitch(cb, thisDesc, "_o", CD_Object, objCount));
					clb.withMethodBody("setObjSlot", MTD_SET_OBJ, ClassFile.ACC_PUBLIC | ClassFile.ACC_FINAL,
							cb -> emitSetterSwitch(cb, thisDesc, superDesc, "_o", CD_Object, objCount));
				}

				clb.withMethodBody("clearSlot", MTD_CLEAR_SLOT, ClassFile.ACC_PUBLIC | ClassFile.ACC_FINAL,
						cb -> emitClearSlot(cb, thisDesc, superDesc, objCount));
				if (inlineStep != null) {
					// The batch emitter numbers its constants starting at zero; all member bodies append after it.
					classData.addAll(GamlBytecodeCompiler.emitInlineSpeciesStep(clb, thisDesc, superDesc,
							inlineStep.species(), inlineStep.model(), inlineStep.updates(), inlineStep.reflexes(),
							inlineStep.fsm()));
				}
				if (members != null) { members.emit(clb, classData, emitted); }
			});

			if (BytecodeRuntime.isVerifyEnabled()) {
				final List<VerifyError> errors = classFile.verify(bytes);
				if (!errors.isEmpty()) {
					DEBUG.ERR("SpeciesClassGenerator verification failed: " + errors.get(0));
					return null;
				}
			}

			final MethodHandles.Lookup hidden = classData.isEmpty() ? LOOKUP.defineHiddenClass(bytes, true)
					: LOOKUP.defineHiddenClassWithClassData(bytes, List.copyOf(classData), true);
			final Class<? extends MinimalAgent> cls = (Class<? extends MinimalAgent>) hidden.lookupClass();
			final MethodHandle ctor2 = hidden
					.findConstructor(cls, MethodType.methodType(void.class, IPopulation.class, int.class))
					.asType(MethodType.methodType(IAgent.class, IPopulation.class, int.class));
			final MethodHandle ctor3 = hidden
					.findConstructor(cls, MethodType.methodType(void.class, IPopulation.class, int.class, IShape.class))
					.asType(MethodType.methodType(IAgent.class, IPopulation.class, int.class, IShape.class));
			final MethodHandle step = inlineStep == null ? null : hidden.findStatic(cls, "stepBatch", MT_STEP);
			return new Factory(cls, ctor2, ctor3, inlineStep, step, members == null ? null : members.model(),
					SpeciesMemberBodies.link(hidden, emitted));
		} catch (final Throwable t) {
			DEBUG.ERR("SpeciesClassGenerator skipped: " + t.getMessage());
			return null;
		}
	}

	private static Factory tryGenerate(final ISpecies species, final IPopulation<?> population, final IClass model) {
		if (species.getDescription() == null) return null;
		final Class<?> javaBase = species.getDescription().getJavaBase();
		if (javaBase != MinimalAgent.class && javaBase != GamlAgent.class) return null;
		final AttributeLayout layout = species.getAttributeLayout();
		if (layout == null || layout.isEmpty() || layout.totalCount() > MAX_INLINE_SLOTS) return null;
		final InlineStep inlineStep = inlineStepFor(species, population, model);
		final SpeciesMemberBodies members = SpeciesMemberBodies.collect(species, model);
		if (members != null) {
			final Factory factory = generateForLayout(javaBase, layout, inlineStep, members);
			if (factory != null) return factory;
		}
		if (inlineStep != null) {
			final Factory factory = generateForLayout(javaBase, layout, inlineStep, null);
			if (factory != null) return factory;
			if (members != null) {
				final Factory bodiesOnly = generateForLayout(javaBase, layout, null, members);
				if (bodiesOnly != null) return bodiesOnly;
			}
		}
		return generateForLayout(javaBase, layout);
	}

	private static InlineStep inlineStepFor(final ISpecies species, final IPopulation<?> population,
			final IClass model) {
		// A custom schedule may supply agents from a different population with its own step contract.
		if (population == null || model == null || !BytecodeRuntime.isEnabled(species, model)
				|| species.hasMicroSpecies() || species.getSchedule() != null || population.isStepOverriden()) return null;
		final IStatement.WithArgs step = species.getAction(ISpecies.stepActionName);
		if (step == null || step.getDescription() == null || !step.getDescription().isBuiltIn()) return null;
		final IArchitecture architecture = species.getArchitecture();
		if (architecture == null) return null;
		final IStatement[] plain = architecture.getPlainReflexes();
		final IArchitecture.FsmSpec fsm = plain == null ? architecture.getFsmSpec() : null;
		if (fsm != null && (fsm.states() == null || fsm.states().length == 0)) return null;
		final IStatement[] reflexes = fsm == null ? plain : fsm.reflexes();
		final IVariable[] updates = population.getUpdatableVars();
		if (reflexes == null || updates == null || fsm == null && updates.length == 0 && reflexes.length == 0)
			return null;
		for (final IStatement reflex : reflexes) {
			if (!(reflex instanceof AbstractStatementSequence)
					|| !IKeyword.REFLEX.equals(reflex.getKeyword())) return null;
		}
		return new InlineStep(species, model, updates.clone(), reflexes.clone(), fsm);
	}

	static void emitGetterSwitch(final CodeBuilder cb, final ClassDesc thisDesc, final String prefix,
			final ClassDesc fieldDesc, final int count) {
		final Label def = cb.newLabel();
		final List<SwitchCase> cases = new ArrayList<>(count);
		final Label[] targets = new Label[count];
		for (int i = 0; i < count; i++) {
			targets[i] = cb.newLabel();
			cases.add(SwitchCase.of(i, targets[i]));
		}
		cb.iload(1);
		cb.tableswitch(0, count - 1, def, cases);
		for (int i = 0; i < count; i++) {
			cb.labelBinding(targets[i]);
			cb.aload(0);
			cb.getfield(thisDesc, prefix + i, fieldDesc);
			if (fieldDesc.equals(CD_double)) {
				cb.dreturn();
			} else if (fieldDesc.equals(CD_Object)) {
				cb.areturn();
			} else {
				cb.ireturn();
			}
		}
		cb.labelBinding(def);
		cb.new_(CD_AIOOBE);
		cb.dup();
		cb.iload(1);
		cb.invokespecial(CD_AIOOBE, INIT_NAME, MTD_AIOOBE_INIT);
		cb.athrow();
	}

	static void emitSetterSwitch(final CodeBuilder cb, final ClassDesc thisDesc, final ClassDesc superDesc,
			final String prefix, final ClassDesc fieldDesc, final int count) {
		final Label def = cb.newLabel();
		final Label done = cb.newLabel();
		final List<SwitchCase> cases = new ArrayList<>(count);
		final Label[] targets = new Label[count];
		for (int i = 0; i < count; i++) {
			targets[i] = cb.newLabel();
			cases.add(SwitchCase.of(i, targets[i]));
		}
		cb.iload(1);
		cb.tableswitch(0, count - 1, def, cases);
		for (int i = 0; i < count; i++) {
			cb.labelBinding(targets[i]);
			cb.aload(0);
			if (fieldDesc.equals(CD_double)) {
				cb.dload(3);
			} else if (fieldDesc.equals(CD_Object)) {
				cb.aload(3);
			} else {
				cb.iload(3);
			}
			cb.putfield(thisDesc, prefix + i, fieldDesc);
			cb.goto_(done);
		}
		cb.labelBinding(def);
		cb.new_(CD_AIOOBE);
		cb.dup();
		cb.iload(1);
		cb.invokespecial(CD_AIOOBE, INIT_NAME, MTD_AIOOBE_INIT);
		cb.athrow();

		cb.labelBinding(done);
		cb.aload(0);
		cb.iload(2);
		cb.invokevirtual(superDesc, "markSlotInitialized", MTD_MARK_OR_CLEAR);
		cb.return_();
	}

	static void emitClearSlot(final CodeBuilder cb, final ClassDesc thisDesc, final ClassDesc superDesc,
			final int objCount) {
		cb.aload(0);
		cb.aload(1);
		cb.invokevirtual(CD_SLOT, "bitIndex", MTD_SLOT_INT);
		cb.invokevirtual(superDesc, "clearSlotBit", MTD_MARK_OR_CLEAR);
		if (objCount > 0) {
			final Label done = cb.newLabel();
			cb.aload(1);
			cb.invokevirtual(CD_SLOT, "kind", MTD_SLOT_BYTE);
			cb.loadConstant(AttributeLayout.SLOT_OBJECT);
			cb.if_icmpne(done);

			final List<SwitchCase> cases = new ArrayList<>(objCount);
			final Label[] targets = new Label[objCount];
			for (int i = 0; i < objCount; i++) {
				targets[i] = cb.newLabel();
				cases.add(SwitchCase.of(i, targets[i]));
			}
			cb.aload(1);
			cb.invokevirtual(CD_SLOT, "typedIndex", MTD_SLOT_INT);
			cb.tableswitch(0, objCount - 1, done, cases);
			for (int i = 0; i < objCount; i++) {
				cb.labelBinding(targets[i]);
				cb.aload(0);
				cb.aconst_null();
				cb.putfield(thisDesc, "_o" + i, CD_Object);
				cb.goto_(done);
			}
			cb.labelBinding(done);
		}
		cb.return_();
	}
}
