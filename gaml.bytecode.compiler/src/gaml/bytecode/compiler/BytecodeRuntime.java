/*******************************************************************************************************
 *
 * BytecodeRuntime.java, in gaml.bytecode.compiler, is part of the source code of the GAMA modeling and simulation platform
 * (v.2025-03).
 *
 * (c) 2007-2026 UMI 209 UMMISCO IRD/SU & Partners (IRIT, MIAT, ESPACE-DEV, CTU)
 *
 * Visit https://github.com/gama-platform/gama for license information and contacts.
 *
 ********************************************************************************************************/
package gaml.bytecode.compiler;

import java.lang.classfile.ClassFile;
import java.lang.classfile.ClassHierarchyResolver;
import java.lang.constant.ClassDesc;
import java.lang.invoke.MethodHandles;
import java.util.Arrays;
import java.util.List;
import java.util.Map;
import java.util.RandomAccess;
import java.util.concurrent.atomic.AtomicReference;

import gama.annotations.constants.IKeyword;
import gama.api.GAMA;
import gama.api.additions.IGamaGetter;
import gama.api.additions.IGamaHelper;
import gama.api.compilation.IVarAndActionSupport;
import gama.api.compilation.acceleration.ExecutionAcceleration;
import gama.api.compilation.acceleration.ICompiledExpression;
import gama.api.compilation.acceleration.ICompiledStatement;
import gama.api.compilation.descriptions.ISpeciesDescription;
import gama.api.exceptions.GamaRuntimeException;
import gama.api.gaml.expressions.IExpression;
import gama.api.gaml.expressions.IVarExpression;
import gama.api.gaml.statements.IStatement;
import gama.api.gaml.statements.PrimitiveStatement;
import gama.api.gaml.symbols.Arguments;
import gama.api.gaml.symbols.ISymbol;
import gama.api.gaml.symbols.IVariable;
import gama.api.gaml.types.Cast;
import gama.api.gaml.types.IContainerType;
import gama.api.gaml.types.IType;
import gama.api.gaml.types.Types;
import gama.api.kernel.agent.IAgent;
import gama.api.kernel.agent.IMacroAgent;
import gama.api.kernel.agent.IPopulation;
import gama.api.kernel.object.AttributeLayout;
import gama.api.kernel.object.IClass;
import gama.api.kernel.object.IObject;
import gama.api.kernel.simulation.IExperimentAgent;
import gama.api.kernel.simulation.ISimulationAgent;
import gama.api.kernel.skill.ISkill;
import gama.api.kernel.species.ISpecies;
import gama.api.kernel.topology.IGrid;
import gama.api.kernel.topology.IGridColumnStorage;
import gama.api.runtime.GamaExecutorService;
import gama.api.runtime.scope.Invocation;
import gama.api.runtime.scope.IScope;
import gama.api.types.color.GamaColorFactory;
import gama.api.types.color.IColor;
import gama.api.types.geometry.GamaPointFactory;
import gama.api.types.geometry.IPoint;
import gama.api.types.geometry.IShape;
import gama.core.topology.grid.GridVectorKernel;
import gama.api.types.list.GamaListFactory;
import gama.api.types.list.IList;
import gama.api.types.map.GamaMapFactory;
import gama.api.types.map.IMap;
import gama.api.types.matrix.IMatrix;
import gama.api.types.misc.IContainer;
import gama.api.utils.MathUtils;
import gama.api.utils.StringUtils;
import gama.api.utils.benchmark.StopWatch;

/**
 * Small, HotSpot-inlineable static runtime helpers invoked by bytecode emitted by {@link GamlBytecodeCompiler}.
 *
 * <p>
 * Keeps emitted bytecode compact while preserving exact GAML semantics (epsilon-tolerant float equality, degree-based
 * trigonometry, divide-by-zero checks, polymorphic attribute fallback, and runtime error context wrapping).
 * </p>
 */
@SuppressWarnings ({ "rawtypes", "unchecked" })
public final class BytecodeRuntime {

	/** Degrees-to-radians conversion factor matching {@code Maths.toRad}. */
	public static final double TO_RAD = Math.PI / 180.0;

	/** Radians-to-degrees conversion factor matching {@code Maths.toDeg}. */
	public static final double TO_DEG = 180.0 / Math.PI;

	private static final Boolean SYS_PROP_OVERRIDE = parseSysPropOverride();
	private static final boolean VERIFY_BYTECODE = Boolean.getBoolean("gama.bytecode.verify");

	/**
	 * Cached value of {@link BytecodeAccelerator#COMPILATION}: emitted code checks it at every execution boundary, so
	 * reading the preference each time was a measurable cost. Kept consistent with live preference changes by a
	 * change listener registered when the cache is first filled, so runtime toggling still takes effect.
	 */
	/** 0 = uninitialized, 1 = enabled, -1 = disabled (primitive avoids Boolean unboxing on every check). */
	private static volatile int cachedCompilationState;

	private BytecodeRuntime() {}

	/**
	 * Returns true when {@code -Dgama.bytecode} is set to a value other than {@code true}: the activator then does not
	 * register the accelerator, matching {@link #isEnabled()}.
	 */
	static boolean isDisabledByProperty() { return Boolean.FALSE.equals(SYS_PROP_OVERRIDE); }

	private static Boolean parseSysPropOverride() {
		final String prop = System.getProperty("gama.bytecode");
		return prop == null ? null : Boolean.parseBoolean(prop);
	}

	/**
	 * Returns true when on-demand GAML bytecode compilation is active. A {@code -Dgama.bytecode=true|false} JVM system
	 * property overrides the preference value for deterministic testing and benchmarking.
	 */
	public static boolean isEnabled() {
		if (SYS_PROP_OVERRIDE != null) return SYS_PROP_OVERRIDE.booleanValue();
		int state = cachedCompilationState;
		if (state == 0) {
			synchronized (BytecodeRuntime.class) {
				state = cachedCompilationState;
				if (state == 0) {
					final boolean on = Boolean.TRUE.equals(BytecodeAccelerator.COMPILATION.getValue());
					state = on ? 1 : -1;
					cachedCompilationState = state;
					gama.api.compilation.acceleration.ExecutionAcceleration.setGloballyEnabled(on);
					// Registered after the initial read so a change committed during initialization
					// still updates the cache rather than being overwritten by the stale initial value.
					BytecodeAccelerator.COMPILATION.onChange(v -> {
						final boolean next = Boolean.TRUE.equals(v);
						cachedCompilationState = next ? 1 : -1;
						gama.api.compilation.acceleration.ExecutionAcceleration.setGloballyEnabled(next);
					});
				}
			}
		}
		return state > 0;
	}

	/**
	 * Returns true when bytecode compilation is globally enabled and not suppressed by {@code @no_compilation} on the
	 * given species, class, or model.
	 */
	public static boolean isEnabled(final IClass ownerOrModel) {
		return isEnabled() && (ownerOrModel == null || !ownerOrModel.isBytecodeCompilationDisabled());
	}

	/**
	 * Returns true when bytecode compilation is globally enabled and not suppressed by {@code @no_compilation} on either
	 * the owning species/class or the model.
	 */
	public static boolean isEnabled(final IClass owner, final IClass model) {
		return isEnabled() && (model == null || !model.isBytecodeCompilationDisabled())
				&& (owner == null || !owner.isBytecodeCompilationDisabled());
	}

	/** Returns true when {@code -Dgama.bytecode.verify=true} requests {@code ClassFile.verify} on every class. */
	public static boolean isVerifyEnabled() { return VERIFY_BYTECODE; }

	/**
	 * Configures generation and verification for a not-yet-defined hidden class. Its defining lookup's loader
	 * resolves the remaining hierarchy, including imported OSGi bundles; the system loader cannot do so reliably.
	 * Unknown types stay unresolved and JVM linkage still checks accessibility.
	 */
	public static ClassFile classFileFor(final MethodHandles.Lookup lookup, final ClassDesc generatedClass,
			final ClassDesc superClass) {
		final ClassLoader loader = lookup.lookupClass().getClassLoader();
		final ClassHierarchyResolver visibleClasses = loader == null ? ClassHierarchyResolver.ofClassLoading(lookup)
				: ClassHierarchyResolver.ofClassLoading(loader);
		final ClassHierarchyResolver resolver =
				ClassHierarchyResolver.of(List.of(), Map.of(generatedClass, superClass)).orElse(visibleClasses);
		return ClassFile.of(ClassFile.ClassHierarchyResolverOption.of(resolver));
	}

	// -------------------------------------------------------------------------
	// Arithmetic, math, and comparison helpers matching Maths / Comparison
	// -------------------------------------------------------------------------

	public static double divDouble(final IScope scope, final double a, final double b) throws GamaRuntimeException {
		if (b == 0.0) throw GamaRuntimeException.error("Division by zero", scope);
		return a / b;
	}

	public static int divInt(final IScope scope, final int a, final int b) throws GamaRuntimeException {
		if (b == 0) throw GamaRuntimeException.error("Division by zero", scope);
		return a / b;
	}

	public static int modInt(final IScope scope, final int a, final int b) throws GamaRuntimeException {
		if (b == 0) throw GamaRuntimeException.error("Division by zero", scope);
		return a % b;
	}

	public static double sqrt(final IScope scope, final double v) throws GamaRuntimeException {
		if (v < 0.0) {
			GAMA.reportAndThrowIfNeeded(scope,
					GamaRuntimeException.error("The sqrt operator cannot accept negative inputs", scope), true);
		}
		return Math.sqrt(v);
	}

	public static double ln(final IScope scope, final double x) throws GamaRuntimeException {
		if (x <= 0.0) {
			GAMA.reportAndThrowIfNeeded(scope,
					GamaRuntimeException.warning("The ln operator cannot accept negative or null inputs", scope),
					false);
		}
		return Math.log(x);
	}

	public static double log10(final IScope scope, final double x) throws GamaRuntimeException {
		if (x <= 0.0) {
			GAMA.reportAndThrowIfNeeded(scope,
					GamaRuntimeException.warning("The log operator cannot accept negative or null inputs", scope),
					false);
		}
		return Math.log10(x);
	}

	public static double sinDeg(final double x) { return Math.sin(x * TO_RAD); }

	public static double cosDeg(final double x) { return Math.cos(x * TO_RAD); }

	public static double tanDeg(final double x) { return Math.tan(x * TO_RAD); }

	public static double asinDeg(final double x) { return Math.asin(x) * TO_DEG; }

	public static double acosDeg(final double x) { return Math.acos(x) * TO_DEG; }

	public static double atanDeg(final double x) { return Math.atan(x) * TO_DEG; }

	public static int absInt(final int a) { return (a ^ (a >> 31)) - (a >> 31); }

	public static double absDouble(final double rv) {
		return Double.isInfinite(rv) ? Double.POSITIVE_INFINITY : Math.abs(rv);
	}

	public static int roundDouble(final double v) {
		return v >= 0.0 ? (int) (v + 0.5) : (int) (v - 0.5);
	}

	public static int floorDouble(final double d) { return (int) Math.floor(d); }

	public static int ceilDouble(final double d) { return (int) Math.ceil(d); }

	/** Epsilon-tolerant float equality matching {@code Comparison.equal(Double, Double)}. */
	public static boolean eqDouble(final double a, final double b) {
		if (a == b) return true;
		if (Double.isNaN(a) && Double.isNaN(b)) return true;
		return MathUtils.isZeroWidth(a, b);
	}

	// -------------------------------------------------------------------------
	// Fast unboxing & casts
	// -------------------------------------------------------------------------

	public static int toInt(final IScope scope, final Object v) {
		return v instanceof Integer i ? i : Cast.asInt(scope, v);
	}

	public static double toDouble(final IScope scope, final Object v) {
		// nil maps to 0.0 in GAML; handle it here so the cast does not allocate a boxed Double (measured hotspot)
		if (v == null) return 0d;
		if (v instanceof Double d) return d;
		if (v instanceof Integer i) return i.doubleValue();
		return Cast.asFloat(scope, v);
	}

	public static boolean toBool(final IScope scope, final Object v) {
		return v instanceof Boolean b ? b : Cast.asBool(scope, v);
	}

	public static String toStringVal(final IScope scope, final Object v) {
		return v instanceof String s ? s : Cast.asString(scope, v);
	}

	/** Null-preserving coercions matching {@code ActionProcessor.appendCoercion} for {@code @optional} parameters. */
	public static Integer optAsInt(final IScope scope, final Object v) {
		return v == null ? null : Cast.asInt(scope, v);
	}

	public static Double optAsFloat(final IScope scope, final Object v) {
		return v == null ? null : Cast.asFloat(scope, v);
	}

	public static Boolean optAsBool(final IScope scope, final Object v) {
		return v == null ? null : Cast.asBool(scope, v);
	}

	public static String optAsString(final IScope scope, final Object v) {
		return v == null ? null : Cast.asString(scope, v);
	}

	/** Coerces a value to a local variable's declared GAML type when it is a reference type. */
	public static Object castLocal(final IScope scope, final IType<?> type, final Object v) {
		if (type == null || type.id() == IType.NONE) return v;
		if (v != null) {
			final int id = type.id();
			if (id == IType.STRING && v instanceof String) return v;
			if (id == IType.POINT && v instanceof IPoint) return v;
			if (v instanceof IAgent a && type.isAgentType()) {
				final int m = matchAgentType(a, type);
				if (m > 0) return v;
				if (m < 0) return null;
			}
		}
		return type.cast(scope, v, null, false);
	}

	/**
	 * Three-way identity walk over {@link ISpeciesDescription} parents: returns {@code 1} on match, {@code -1} on a
	 * definite same-model mismatch (avoiding {@code scope.getModel().getSpecies(name)}), or {@code 0} to fall back.
	 */
	private static int matchAgentType(final IAgent agent, final IType<?> type) {
		if (type.id() == IType.AGENT) return 1;
		if (!(type.getSpecies() instanceof ISpeciesDescription targetDesc)) return 0;
		final ISpecies sp = agent.getSpecies();
		if (sp == null) return 0;
		final ISpeciesDescription spDesc = sp.getDescription();
		for (ISpeciesDescription d = spDesc; d != null; d = d.getParent()) {
			if (d == targetDesc) return 1;
		}
		return spDesc != null && spDesc.getModelDescription() == targetDesc.getModelDescription() ? -1 : 0;
	}

	// -------------------------------------------------------------------------
	// Slotted agent/object attribute readers & writers (polymorphic-safe)
	// -------------------------------------------------------------------------

	/** Cold fallback for uninitialized slots: ensures {@code self} is current on {@code scope} if push-free. */
	private static Object evalFallbackOnSelf(final IScope scope, final IObject self, final IExpression<?> fallback) {
		if (self == null || self == scope.getCurrentObjectOrAgent()) return fallback.evaluateInterpreted(scope);
		final boolean pushed = scope.push(self);
		try {
			return fallback.evaluateInterpreted(scope);
		} finally {
			if (pushed) { scope.pop(self); }
		}
	}

	public static int readIntSlot(final IScope scope, final IObject self, final IClass expectedSpecies,
			final int typedIndex, final int bitIndex, final IExpression<?> fallback) {
		if (self != null) {
			final IClass cls = self.getSpecies();
			if (cls == expectedSpecies) {
				if (self.isSlotInitialized(bitIndex)) return self.getIntSlot(typedIndex);
			} else if (cls != null && fallback instanceof IVarExpression.Agent<?> av) {
				final IVariable sv = av.resolveVar(cls);
				if (sv != null && sv.getSlotKind() == AttributeLayout.SLOT_INT
						&& self.isSlotInitialized(sv.getSlotBitIndex()))
					return self.getIntSlot(sv.getSlotIndex());
			}
		}
		return toInt(scope, evalFallbackOnSelf(scope, self, fallback));
	}

	public static double readDoubleSlot(final IScope scope, final IObject self, final IClass expectedSpecies,
			final int typedIndex, final int bitIndex, final IExpression<?> fallback) {
		if (self != null) {
			final IClass cls = self.getSpecies();
			if (cls == expectedSpecies) {
				if (self.isSlotInitialized(bitIndex)) return self.getDoubleSlot(typedIndex);
			} else if (cls != null && fallback instanceof IVarExpression.Agent<?> av) {
				final IVariable sv = av.resolveVar(cls);
				if (sv != null && sv.getSlotKind() == AttributeLayout.SLOT_DOUBLE
						&& self.isSlotInitialized(sv.getSlotBitIndex()))
					return self.getDoubleSlot(sv.getSlotIndex());
			}
		}
		return toDouble(scope, evalFallbackOnSelf(scope, self, fallback));
	}

	public static boolean readBoolSlot(final IScope scope, final IObject self, final IClass expectedSpecies,
			final int typedIndex, final int bitIndex, final IExpression<?> fallback) {
		if (self != null) {
			final IClass cls = self.getSpecies();
			if (cls == expectedSpecies) {
				if (self.isSlotInitialized(bitIndex)) return self.getBoolSlot(typedIndex);
			} else if (cls != null && fallback instanceof IVarExpression.Agent<?> av) {
				final IVariable sv = av.resolveVar(cls);
				if (sv != null && sv.getSlotKind() == AttributeLayout.SLOT_BOOL
						&& self.isSlotInitialized(sv.getSlotBitIndex()))
					return self.getBoolSlot(sv.getSlotIndex());
			}
		}
		return toBool(scope, evalFallbackOnSelf(scope, self, fallback));
	}

	public static Object readObjSlot(final IScope scope, final IObject self, final IClass expectedSpecies,
			final int typedIndex, final int bitIndex, final IExpression<?> fallback) {
		if (self != null) {
			final IClass cls = self.getSpecies();
			if (cls == expectedSpecies) {
				if (self.isSlotInitialized(bitIndex)) return self.getObjSlot(typedIndex);
			} else if (cls != null && fallback instanceof IVarExpression.Agent<?> av) {
				final IVariable sv = av.resolveVar(cls);
				if (sv != null && sv.getSlotKind() == AttributeLayout.SLOT_OBJECT
						&& self.isSlotInitialized(sv.getSlotBitIndex()))
					return self.getObjSlot(sv.getSlotIndex());
			}
		}
		return evalFallbackOnSelf(scope, self, fallback);
	}

	public static void writeIntSlot(final IScope scope, final IObject self, final IClass expectedSpecies,
			final int typedIndex, final int bitIndex, final int value, final IVarExpression<?> fallback) {
		if (self != null && self.hasSlottedStorage()) {
			final IClass cls = self.getSpecies();
			if (cls == expectedSpecies) {
				self.setIntSlot(typedIndex, bitIndex, value);
				return;
			}
			if (cls != null && fallback instanceof IVarExpression.Agent<?> av) {
				final IVariable sv = av.resolveVar(cls);
				if (sv != null && sv.isDirectSlotWritable() && sv.getSlotKind() == AttributeLayout.SLOT_INT) {
					self.setIntSlot(sv.getSlotIndex(), sv.getSlotBitIndex(), value);
					return;
				}
			}
		}
		fallback.setVal(scope, value, false);
	}

	public static void writeDoubleSlot(final IScope scope, final IObject self, final IClass expectedSpecies,
			final int typedIndex, final int bitIndex, final double value, final IVarExpression<?> fallback) {
		if (self != null && self.hasSlottedStorage()) {
			final IClass cls = self.getSpecies();
			if (cls == expectedSpecies) {
				self.setDoubleSlot(typedIndex, bitIndex, value);
				return;
			}
			if (cls != null && fallback instanceof IVarExpression.Agent<?> av) {
				final IVariable sv = av.resolveVar(cls);
				if (sv != null && sv.isDirectSlotWritable() && sv.getSlotKind() == AttributeLayout.SLOT_DOUBLE) {
					self.setDoubleSlot(sv.getSlotIndex(), sv.getSlotBitIndex(), value);
					return;
				}
			}
		}
		fallback.setVal(scope, value, false);
	}

	public static void writeBoolSlot(final IScope scope, final IObject self, final IClass expectedSpecies,
			final int typedIndex, final int bitIndex, final boolean value, final IVarExpression<?> fallback) {
		if (self != null && self.hasSlottedStorage()) {
			final IClass cls = self.getSpecies();
			if (cls == expectedSpecies) {
				self.setBoolSlot(typedIndex, bitIndex, value);
				return;
			}
			if (cls != null && fallback instanceof IVarExpression.Agent<?> av) {
				final IVariable sv = av.resolveVar(cls);
				if (sv != null && sv.isDirectSlotWritable() && sv.getSlotKind() == AttributeLayout.SLOT_BOOL) {
					self.setBoolSlot(sv.getSlotIndex(), sv.getSlotBitIndex(), value);
					return;
				}
			}
		}
		fallback.setVal(scope, value, false);
	}

	public static void writeObjSlot(final IScope scope, final IObject self, final IClass expectedSpecies,
			final int typedIndex, final int bitIndex, final Object value, final IType<?> type,
			final IVarExpression<?> fallback) {
		if (self != null && self.hasSlottedStorage()) {
			final IClass cls = self.getSpecies();
			if (cls == expectedSpecies) {
				self.setObjSlot(typedIndex, bitIndex, castLocal(scope, type, value));
				return;
			}
			if (cls != null && fallback instanceof IVarExpression.Agent<?> av) {
				final IVariable sv = av.resolveVar(cls);
				if (sv != null && sv.isDirectSlotWritable() && sv.getSlotKind() == AttributeLayout.SLOT_OBJECT) {
					self.setObjSlot(sv.getSlotIndex(), sv.getSlotBitIndex(), castLocal(scope, sv.getType(), value));
					return;
				}
			}
		}
		fallback.setVal(scope, value, false);
	}

	// -------------------------------------------------------------------------
	// Slotted global variable readers & writers
	// -------------------------------------------------------------------------

	public static int readGlobalInt(final IScope scope, final IClass modelSpecies, final int typedIndex,
			final int bitIndex, final IExpression<?> fallback) {
		final ISimulationAgent sim = scope.getSimulation();
		if (sim != null && sim.getSpecies() == modelSpecies && sim.isSlotInitialized(bitIndex))
			return sim.getIntSlot(typedIndex);
		return toInt(scope, fallback.evaluateInterpreted(scope));
	}

	public static double readGlobalDouble(final IScope scope, final IClass modelSpecies, final int typedIndex,
			final int bitIndex, final IExpression<?> fallback) {
		final ISimulationAgent sim = scope.getSimulation();
		if (sim != null && sim.getSpecies() == modelSpecies && sim.isSlotInitialized(bitIndex))
			return sim.getDoubleSlot(typedIndex);
		return toDouble(scope, fallback.evaluateInterpreted(scope));
	}

	public static boolean readGlobalBool(final IScope scope, final IClass modelSpecies, final int typedIndex,
			final int bitIndex, final IExpression<?> fallback) {
		final ISimulationAgent sim = scope.getSimulation();
		if (sim != null && sim.getSpecies() == modelSpecies && sim.isSlotInitialized(bitIndex))
			return sim.getBoolSlot(typedIndex);
		return toBool(scope, fallback.evaluateInterpreted(scope));
	}

	public static Object readGlobalObj(final IScope scope, final IClass modelSpecies, final int typedIndex,
			final int bitIndex, final IExpression<?> fallback) {
		final ISimulationAgent sim = scope.getSimulation();
		if (sim != null && sim.getSpecies() == modelSpecies && sim.isSlotInitialized(bitIndex))
			return sim.getObjSlot(typedIndex);
		return fallback.evaluateInterpreted(scope);
	}

	/** Hoisted-simulation global readers: skip per-iteration {@link IScope#getSimulation()} inside compiled loops. */
	public static int readSimInt(final IScope scope, final ISimulationAgent sim, final IClass modelSpecies,
			final int typedIndex, final int bitIndex, final IExpression<?> fallback) {
		if (sim != null && sim.getSpecies() == modelSpecies && sim.isSlotInitialized(bitIndex))
			return sim.getIntSlot(typedIndex);
		return readGlobalInt(scope, modelSpecies, typedIndex, bitIndex, fallback);
	}

	public static double readSimDouble(final IScope scope, final ISimulationAgent sim, final IClass modelSpecies,
			final int typedIndex, final int bitIndex, final IExpression<?> fallback) {
		if (sim != null && sim.getSpecies() == modelSpecies && sim.isSlotInitialized(bitIndex))
			return sim.getDoubleSlot(typedIndex);
		return readGlobalDouble(scope, modelSpecies, typedIndex, bitIndex, fallback);
	}

	public static boolean readSimBool(final IScope scope, final ISimulationAgent sim, final IClass modelSpecies,
			final int typedIndex, final int bitIndex, final IExpression<?> fallback) {
		if (sim != null && sim.getSpecies() == modelSpecies && sim.isSlotInitialized(bitIndex))
			return sim.getBoolSlot(typedIndex);
		return readGlobalBool(scope, modelSpecies, typedIndex, bitIndex, fallback);
	}

	public static Object readSimObj(final IScope scope, final ISimulationAgent sim, final IClass modelSpecies,
			final int typedIndex, final int bitIndex, final IExpression<?> fallback) {
		if (sim != null && sim.getSpecies() == modelSpecies && sim.isSlotInitialized(bitIndex))
			return sim.getObjSlot(typedIndex);
		return readGlobalObj(scope, modelSpecies, typedIndex, bitIndex, fallback);
	}

	/** Direct simulation geometry/location readers skipping {@code GlobalVariableExpression -> GamaHelper}. */
	public static Object readSimShape(final IScope scope, final ISimulationAgent sim, final IClass modelSpecies,
			final IExpression<?> fallback) {
		final ISimulationAgent s = sim != null ? sim : scope.getSimulation();
		if (s != null && s.getSpecies() == modelSpecies) return s.getGeometry();
		return fallback.evaluateInterpreted(scope);
	}

	public static Object readSimLocation(final IScope scope, final ISimulationAgent sim, final IClass modelSpecies,
			final IExpression<?> fallback) {
		final ISimulationAgent s = sim != null ? sim : scope.getSimulation();
		if (s != null && s.getSpecies() == modelSpecies) return s.getLocation();
		return fallback.evaluateInterpreted(scope);
	}

	/**
	 * Reads a non-slotted global variable (e.g. synthetic micro-species population or built-in {@code @getter} global)
	 * directly via the hoisted {@link ISimulationAgent} and compiled {@link IVariable}, bypassing
	 * {@code GlobalVariableExpression._value} and {@code GamlSpecies.getVar(name)}.
	 */
	public static Object readGlobalVar(final IScope scope, final ISimulationAgent sim, final IClass modelSpecies,
			final IVariable var, final IExpression<?> fallback) {
		final ISimulationAgent s = sim != null ? sim : scope.getSimulation();
		if (s != null && s.getSpecies() == modelSpecies) return var.value(scope, s);
		return fallback.evaluateInterpreted(scope);
	}

	/** Returns a read-only location point for an agent or shape without cloning a defensive {@code GamaPoint}. */
	private static IPoint locationReadOnly(final IScope scope, final Object obj) {
		if (obj instanceof IPoint p) return p;
		if (obj instanceof IAgent a && !a.dead()) {
			final IShape geom = a.getGeometry();
			if (geom != null && geom.hasGeometry()) return geom.getLocationReadOnly();
			return a.getLocation(scope);
		}
		if (obj instanceof IShape s) return s.getLocationReadOnly();
		return null;
	}

	/** Zero-copy {@code a.location distance_to b.location} preserving exact topology semantics. */
	public static double distanceBetweenLocations(final IScope scope, final Object o1, final Object o2) {
		final IPoint p1 = locationReadOnly(scope, o1);
		final IPoint p2 = locationReadOnly(scope, o2);
		if (p1 == null || p2 == null)
			throw GamaRuntimeException.error("Cannot compute distance_to: the source and target must not be nil", scope);
		if (p1 == p2) return 0.0;
		final var topo = scope.getTopology();
		if (topo != null && !topo.isTorus() && topo.isContinuous()) return p1.euclidianDistanceTo(p2);
		final Double d = topo != null ? topo.distanceBetween(scope, p1, p2) : p1.euclidianDistanceTo(p2);
		return d == null ? 0.0 : d.doubleValue();
	}

	/** Zero-copy read of {@code target.location.x / .y / .z} (axis: 0=x, 1=y, 2=z). */
	public static double readLocationCoord(final IScope scope, final Object target, final int axis) {
		final IPoint p = locationReadOnly(scope, target);
		if (p == null) return 0.0;
		return switch (axis) {
			case 0 -> p.getX();
			case 1 -> p.getY();
			default -> p.getZ();
		};
	}

	/** Unboxed {@code shape.width} / {@code shape.height} skipping {@code MethodHandle}, {@code GamaEnvelope}, and boxing. */
	public static double shapeWidth(final IScope scope, final Object obj) {
		if (obj instanceof IShape s) return s.getWidthDouble();
		if (obj == null) return 0.0;
		final IShape g = Types.GEOMETRY.cast(scope, obj, null, false);
		return g == null ? 0.0 : g.getWidthDouble();
	}

	public static double shapeHeight(final IScope scope, final Object obj) {
		if (obj instanceof IShape s) return s.getHeightDouble();
		if (obj == null) return 0.0;
		final IShape g = Types.GEOMETRY.cast(scope, obj, null, false);
		return g == null ? 0.0 : g.getHeightDouble();
	}

	/**
	 * Direct grid-cell {@code color <- c} fast path for non-SoA grid contexts (such as parallel {@code ask cell}),
	 * matching {@code GridSkill.setColor} without {@code TypeAttributeExpression -> AttributeDeclaration -> GamaHelper}.
	 */
	public static void writeGridColor(final IScope scope, final IObject self, final Object val,
			final IVarExpression<?> fallback) {
		if (self instanceof IAgent a && val instanceof gama.api.types.color.IColor c) {
			final var pop = a.getPopulation();
			if (pop != null && pop.getTopology().getPlaces() instanceof gama.api.kernel.topology.IGrid grid
					&& !grid.isHexagon()) {
				grid.supportImagePixels()[a.getIndex()] = c.getRGB();
				return;
			}
		}
		fallback.setVal(scope, val, false);
	}

	/** Direct simulation clock readers skipping {@code GlobalVariableExpression -> AttributeDeclaration -> GamaHelper}. */
	public static Object readSimCurrentDate(final IScope scope, final ISimulationAgent sim, final IClass modelSpecies,
			final IExpression<?> fallback) {
		final ISimulationAgent s = sim != null ? sim : scope.getSimulation();
		if (s != null && s.getSpecies() == modelSpecies) return s.getCurrentDate();
		return fallback.evaluateInterpreted(scope);
	}

	public static int readSimCycle(final IScope scope, final ISimulationAgent sim, final IClass modelSpecies,
			final IExpression<?> fallback) {
		final ISimulationAgent s = sim != null ? sim : scope.getSimulation();
		if (s != null && s.getSpecies() == modelSpecies) {
			final var clock = s.getClock();
			return clock != null ? clock.getCycle() : 0;
		}
		return toInt(scope, fallback.evaluateInterpreted(scope));
	}

	public static double readSimStep(final IScope scope, final ISimulationAgent sim, final IClass modelSpecies,
			final IExpression<?> fallback) {
		final ISimulationAgent s = sim != null ? sim : scope.getSimulation();
		if (s != null && s.getSpecies() == modelSpecies) {
			final var clock = s.getClock();
			return clock != null ? clock.getStepInSeconds() : 1.0d;
		}
		return toDouble(scope, fallback.evaluateInterpreted(scope));
	}

	public static double readSimTime(final IScope scope, final ISimulationAgent sim, final IClass modelSpecies,
			final IExpression<?> fallback) {
		final ISimulationAgent s = sim != null ? sim : scope.getSimulation();
		if (s != null && s.getSpecies() == modelSpecies) {
			final var clock = s.getClock();
			return clock != null ? clock.getTimeElapsedInSeconds() : 0.0d;
		}
		return toDouble(scope, fallback.evaluateInterpreted(scope));
	}

	/** Unboxed global {@code function:} ({@code ->}) readers skipping {@code GlobalVariableExpression} &amp; boxing. */
	public static double readSimDoubleVar(final IScope scope, final ISimulationAgent sim, final IClass modelSpecies,
			final gama.api.gaml.variables.AttributeDeclaration ad, final IExpression<?> fallback) {
		final ISimulationAgent s = sim != null ? sim : scope.getSimulation();
		if (s != null && s.getSpecies() == modelSpecies && !s.dead())
			return ad.doubleValueForKnownSpecies(scope, s, modelSpecies);
		return toDouble(scope, fallback.evaluateInterpreted(scope));
	}

	public static int readSimIntVar(final IScope scope, final ISimulationAgent sim, final IClass modelSpecies,
			final gama.api.gaml.variables.AttributeDeclaration ad, final IExpression<?> fallback) {
		final ISimulationAgent s = sim != null ? sim : scope.getSimulation();
		if (s != null && s.getSpecies() == modelSpecies && !s.dead())
			return ad.intValueForKnownSpecies(scope, s, modelSpecies);
		return toInt(scope, fallback.evaluateInterpreted(scope));
	}

	public static boolean readSimBoolVar(final IScope scope, final ISimulationAgent sim, final IClass modelSpecies,
			final gama.api.gaml.variables.AttributeDeclaration ad, final IExpression<?> fallback) {
		final ISimulationAgent s = sim != null ? sim : scope.getSimulation();
		if (s != null && s.getSpecies() == modelSpecies && !s.dead())
			return ad.boolValueForKnownSpecies(scope, s, modelSpecies);
		return toBool(scope, fallback.evaluateInterpreted(scope));
	}

	public static Object readSimVar(final IScope scope, final ISimulationAgent sim, final IClass modelSpecies,
			final gama.api.gaml.variables.AttributeDeclaration ad, final IExpression<?> fallback) {
		final ISimulationAgent s = sim != null ? sim : scope.getSimulation();
		if (s != null && s.getSpecies() == modelSpecies && !s.dead())
			return ad.valueForKnownSpecies(scope, s, modelSpecies);
		return fallback.evaluateInterpreted(scope);
	}

	public static void writeGlobalInt(final IScope scope, final IClass modelSpecies, final int typedIndex,
			final int bitIndex, final int value, final IVarExpression<?> fallback) {
		final ISimulationAgent sim = scope.getSimulation();
		if (sim != null && sim.getSpecies() == modelSpecies && sim.hasSlottedStorage()) {
			sim.setIntSlot(typedIndex, bitIndex, value);
			return;
		}
		fallback.setVal(scope, value, false);
	}

	public static void writeGlobalDouble(final IScope scope, final IClass modelSpecies, final int typedIndex,
			final int bitIndex, final double value, final IVarExpression<?> fallback) {
		final ISimulationAgent sim = scope.getSimulation();
		if (sim != null && sim.getSpecies() == modelSpecies && sim.hasSlottedStorage()) {
			sim.setDoubleSlot(typedIndex, bitIndex, value);
			return;
		}
		fallback.setVal(scope, value, false);
	}

	public static void writeGlobalBool(final IScope scope, final IClass modelSpecies, final int typedIndex,
			final int bitIndex, final boolean value, final IVarExpression<?> fallback) {
		final ISimulationAgent sim = scope.getSimulation();
		if (sim != null && sim.getSpecies() == modelSpecies && sim.hasSlottedStorage()) {
			sim.setBoolSlot(typedIndex, bitIndex, value);
			return;
		}
		fallback.setVal(scope, value, false);
	}

	// -------------------------------------------------------------------------
	// Built-in direct agent attribute readers
	// -------------------------------------------------------------------------

	public static Object readLocation(final IScope scope, final IObject self, final IExpression<?> fallback) {
		return self instanceof IAgent a ? a.getLocation(scope) : evalFallbackOnSelf(scope, self, fallback);
	}

	public static Object readShape(final IScope scope, final IObject self, final IExpression<?> fallback) {
		return self instanceof IAgent a ? a.getGeometry(scope) : evalFallbackOnSelf(scope, self, fallback);
	}

	public static int readIndex(final IScope scope, final IObject self, final IExpression<?> fallback) {
		return self instanceof IAgent a ? a.getIndex() : toInt(scope, evalFallbackOnSelf(scope, self, fallback));
	}

	public static Object readName(final IScope scope, final IObject self, final IExpression<?> fallback) {
		return self instanceof IAgent a ? a.getName() : evalFallbackOnSelf(scope, self, fallback);
	}

	public static Object readHost(final IScope scope, final IObject self, final IExpression<?> fallback) {
		return self instanceof IAgent a ? a.getHost() : evalFallbackOnSelf(scope, self, fallback);
	}

	// -------------------------------------------------------------------------
	// Operator fallback invokers (exact error-context wrapping)
	// -------------------------------------------------------------------------

	/**
	 * Guard collected in front of a linked instance-method operator: raises the same error the registered
	 * helper lambda raises for a nil receiver, before the method's own code runs.
	 */
	public static Object nilReceiver(final String opName, final Object receiver, final IScope scope) {
		if (receiver == null) throw GamaRuntimeException.error("Cannot apply " + opName + " to nil", scope);
		return receiver;
	}

	/** Cold path shared by linked Java targets and the registered helper fallback. */
	static Object throwOperatorFailure(final String opName, final Throwable ex, final IScope scope,
			final Object... operands) {
		if (ex instanceof GamaRuntimeException ge) throw ge;
		final GamaRuntimeException error = GamaRuntimeException.create(ex, scope);
		final String suffix = switch (operands.length) {
			case 1 -> " on " + StringUtils.toGaml(operands[0], false);
			case 2 -> " on " + StringUtils.toGaml(operands[0], false) + " and " + StringUtils.toGaml(operands[1], false);
			default -> "";
		};
		error.addContext("when applying the " + opName + " operator" + suffix);
		throw error;
	}

	public static Object callUnary(final IScope scope, final IGamaGetter helper, final String opName, final Object a) {
		try {
			return helper.getUnary(scope, a);
		} catch (final Throwable ex) {
			return throwOperatorFailure(opName, ex, scope, a);
		}
	}

	public static Object callBinary(final IScope scope, final IGamaGetter helper, final String opName, final Object a,
			final Object b) {
		try {
			return helper.getBinary(scope, a, b);
		} catch (final Throwable ex) {
			return throwOperatorFailure(opName, ex, scope, a, b);
		}
	}

	public static Object callTernary(final IScope scope, final IGamaGetter helper, final String opName, final Object a,
			final Object b, final Object c) {
		try {
			return helper.getTernary(scope, a, b, c);
		} catch (final Throwable ex) {
			return throwOperatorFailure(opName, ex, scope, a, b, c);
		}
	}

	public static Object callQuaternary(final IScope scope, final IGamaGetter helper, final String opName,
			final Object a, final Object b, final Object c, final Object d) {
		try {
			return helper.getQuaternary(scope, a, b, c, d);
		} catch (final Throwable ex) {
			return throwOperatorFailure(opName, ex, scope, a, b, c, d);
		}
	}

	// -------------------------------------------------------------------------
	// Loop 'over:' container helpers
	// -------------------------------------------------------------------------

	/**
	 * Extracts a living agents array when {@code obj} is an {@link IPopulation} or {@link ISpecies}, returning
	 * {@code null} for all other containers.
	 */
	public static IShape[] extractOverArray(final IScope scope, final Object obj) {
		if (obj instanceof IPopulation<?> pop) return pop.toLivingAgentsArray();
		if (obj instanceof ISpecies sp) {
			final IPopulation<?> pop = sp.getPopulation(scope);
			if (pop != null) return pop.toLivingAgentsArray();
		}
		return null;
	}

	/** Returns the backing {@code int[]} when {@code obj} is a pure primitive {@link GamaIntList}, else {@code null}. */
	public static int[] extractPrimitiveIntArray(final Object obj) {
		return obj instanceof gama.api.types.list.GamaIntList il && il.isPrimitive() ? il.rawArray() : null;
	}

	/** Returns the backing {@code double[]} when {@code obj} is a pure primitive {@link GamaFloatList}, else {@code null}. */
	public static double[] extractPrimitiveDoubleArray(final Object obj) {
		return obj instanceof gama.api.types.list.GamaFloatList fl && fl.isPrimitive() ? fl.rawArray() : null;
	}

	/** Appends an unboxed {@code int} to a list without boxing when backed by {@link GamaIntList}. */
	@SuppressWarnings ({ "unchecked", "rawtypes" })
	public static void listAddInt(final IList list, final int value) {
		if (list instanceof gama.api.types.list.GamaIntList il) {
			il.addInt(value);
		} else {
			list.add(Integer.valueOf(value));
		}
	}

	/** Appends an unboxed {@code double} to a list without boxing when backed by {@link GamaFloatList}. */
	@SuppressWarnings ({ "unchecked", "rawtypes" })
	public static void listAddDouble(final IList list, final double value) {
		if (list instanceof gama.api.types.list.GamaFloatList fl) {
			fl.addDouble(value);
		} else {
			list.add(Double.valueOf(value));
		}
	}

	/** Returns {@code obj} as a {@link List} when it supports {@link java.util.RandomAccess}, else {@code null}. */
	public static List<?> extractRandomAccessList(final Object obj) {
		// Concrete GamaList fast path avoids secondary-super-cache interface checks (List + RandomAccess) on hot loops.
		if (obj instanceof gama.api.types.list.GamaList<?> gl) return gl;
		return obj instanceof List<?> list && list instanceof java.util.RandomAccess ? list : null;
	}

	/** Converts any non-array/non-RandomAccess {@code over:} value into an {@link Iterable}. */
	public static Iterable<?> toIterable(final IScope scope, final Object obj) {
		return obj instanceof IContainer c ? c.iterable(scope) : GamaListFactory.castToList(scope, obj);
	}

	// -------------------------------------------------------------------------
	// Fallback statement execution & flow helpers
	// -------------------------------------------------------------------------

	public static boolean isExecutionFailed(final Object result) {
		return result == IScope.EXECUTION_FAILED;
	}

	public static Object execFallback(final IScope scope, final IStatement statement) {
		return scope.executeInCurrentContext(statement);
	}

	/**
	 * Executes a bare {@code create} statement from compiled bytecode (static form only: the compiler declines
	 * source-driven and non-agent-species creates to the interpreted fallback). All creation semantics stay inside
	 * {@link IStatement#executeOn}, which reaches {@code CreateStatement.privateExecuteIn}: species resolution,
	 * population validity, {@code number <= 0}, the {@code with:} init delegates, scheduling, the {@code returns:}
	 * assignment and the per-agent block. The compiled path therefore only skips the generic interpreted dispatch
	 * of {@code IScope.executeInCurrentContext}, whose caller-side bookkeeping for a create statement is mirrored
	 * below (benchmark stopwatch, current invocation, target/death precondition, failure reporting), so behaviour
	 * is identical to the interpreted path by construction.
	 */
	public static Object execCompiledCreate(final IScope scope, final IStatement statement) {
		// Mirror of ExecutionScope.canContinue: the interpreted dispatch never runs a statement on an absent
		// or dead target, nor on an interrupted scope.
		final IObject target = scope.getCurrentObjectOrAgent();
		if (target == null || (target instanceof IAgent agent && agent.dead()) || scope.interrupted()) {
			return IScope.EXECUTION_FAILED;
		}
		// Mirror of the WithArgs invocation bookkeeping in executeInCurrentContext (create is WithArgs, not
		// Remote, so `myself` is the current target agent). No consumer reads a create invocation today, but
		// keeping it identical avoids observable differences in diagnostics or future consumers.
		final Invocation previous = scope.setInvocation(new Invocation(statement, null, null,
				target instanceof IAgent a ? a : scope.getAgent()));
		final StopWatch w = GAMA.isBenchmarking() ? GAMA.benchmark(scope, statement) : null;
		try {
			return statement.executeOn(scope);
		} catch (final Exception e) {
			GAMA.reportAndThrowIfNeeded(scope,
					e instanceof GamaRuntimeException gre ? gre : GamaRuntimeException.create(e, scope), true);
			return IScope.EXECUTION_FAILED;
		} finally {
			if (w != null) { w.close(); }
			scope.setInvocation(previous);
		}
	}

	/**
	 * Native lowering for {@code create species [number: N] [returns: r] [{ init }]} with no {@code from:} and no
	 * {@code with:} arguments. Bypasses {@code CreateStatement.executeOn}, {@code Cast.asSpecies}, {@code Cast.asInt},
	 * delegate scanning, and per-call {@code Invocation} allocation while keeping identical population and error
	 * semantics.
	 */
	@SuppressWarnings ("unchecked")
	public static Object execCreateBare(final IScope scope, final String speciesName, final int count,
			final IStatement.Remote sequence, final IVarExpression<?> returnsVar, final IStatement createStmt) {
		if (GAMA.isBenchmarking() || scope.isTracing()) return execCompiledCreate(scope, createStmt);
		final IObject target = scope.getCurrentObjectOrAgent();
		if (target == null || (target instanceof IAgent agent && agent.dead()) || scope.interrupted())
			return IScope.EXECUTION_FAILED;
		try {
			if (count <= 0) {
				final IList<? extends IAgent> empty = GamaListFactory.getEmptyList();
				assignCreateReturns(scope, returnsVar, empty);
				return empty;
			}
			final IAgent executor = target instanceof IAgent a ? a : scope.getAgent();
			if (executor == null) return execCompiledCreate(scope, createStmt);
			final IPopulation<? extends IAgent> pop = executor.getPopulationFor(speciesName);
			if (pop == null || pop instanceof IPopulation.Simulation || pop instanceof IPopulation.Experiment)
				return execCompiledCreate(scope, createStmt);
			final boolean shouldBeScheduled = pop.getHost() instanceof IExperimentAgent exp && exp.isScheduled();
			final IList<? extends IAgent> agents =
					pop.createAgents(scope, count, java.util.Collections.emptyList(), false, shouldBeScheduled, sequence);
			assignCreateReturns(scope, returnsVar, agents);
			return agents;
		} catch (final Exception e) {
			GAMA.reportAndThrowIfNeeded(scope,
					e instanceof GamaRuntimeException gre ? gre : GamaRuntimeException.create(e, scope), true);
			return IScope.EXECUTION_FAILED;
		}
	}

	/**
	 * Native lowering for {@code create species [number: N] with: (a: e1, ...) [returns: r] [{ init }]} (no
	 * {@code from:}). Evaluates pre-compiled {@code with:} expressions directly into lean per-agent maps, skipping
	 * {@code CreateStatement.executeOn} and {@code GamaAdditionRegistry} create-delegate scanning.
	 */
	@SuppressWarnings ("unchecked")
	public static Object execCreateWithInit(final IScope scope, final String speciesName, final int count,
			final String[] initNames, final IExpression<?>[] initExprs, final IStatement.Remote sequence,
			final IVarExpression<?> returnsVar, final IStatement createStmt) {
		if (GAMA.isBenchmarking() || scope.isTracing()) return execCompiledCreate(scope, createStmt);
		final IObject target = scope.getCurrentObjectOrAgent();
		if (target == null || (target instanceof IAgent agent && agent.dead()) || scope.interrupted())
			return IScope.EXECUTION_FAILED;
		try {
			if (count <= 0) {
				final IList<? extends IAgent> empty = GamaListFactory.getEmptyList();
				assignCreateReturns(scope, returnsVar, empty);
				return empty;
			}
			final IAgent executor = target instanceof IAgent a ? a : scope.getAgent();
			if (executor == null) return execCompiledCreate(scope, createStmt);
			final IPopulation<? extends IAgent> pop = executor.getPopulationFor(speciesName);
			if (pop == null || pop instanceof IPopulation.Simulation || pop instanceof IPopulation.Experiment)
				return execCompiledCreate(scope, createStmt);
			final int k = initNames.length;
			final List<Map<String, Object>> inits = new java.util.ArrayList<>(count);
			for (int i = 0; i < count; i++) {
				final Map<String, Object> m = java.util.HashMap.newHashMap(k);
				for (int j = 0; j < k; j++) { m.put(initNames[j], initExprs[j].value(scope)); }
				inits.add(m);
			}
			final boolean shouldBeScheduled = pop.getHost() instanceof IExperimentAgent exp && exp.isScheduled();
			final IList<? extends IAgent> agents =
					pop.createAgents(scope, count, inits, false, shouldBeScheduled, sequence);
			assignCreateReturns(scope, returnsVar, agents);
			return agents;
		} catch (final Exception e) {
			GAMA.reportAndThrowIfNeeded(scope,
					e instanceof GamaRuntimeException gre ? gre : GamaRuntimeException.create(e, scope), true);
			return IScope.EXECUTION_FAILED;
		}
	}

	private static void assignCreateReturns(final IScope scope, final IVarExpression<?> returnsVar,
			final IList<? extends IAgent> agents) {
		if (returnsVar == null) return;
		if (!(returnsVar instanceof IVarExpression.Agent<?>) && !(returnsVar instanceof IVarExpression.Persistent<?>)
				&& scope.getExecutionContext() != null && !scope.getExecutionContext().hasTempVar(returnsVar.getName())) {
			scope.addVarWithValue(returnsVar.getName(), agents);
		} else {
			returnsVar.setVal(scope, agents, false);
		}
	}

	/** Reports an exception caught inside a compiled block with the owning statement context. */
	public static void handleException(final IScope scope, final ISymbol owner, final Throwable t) {
		final GamaRuntimeException e = t instanceof GamaRuntimeException gre ? gre : GamaRuntimeException.create(t, scope);
		if (owner != null) { e.addContext(owner); }
		GAMA.reportAndThrowIfNeeded(scope, e, true);
	}

	// -------------------------------------------------------------------------
	// Stage 3: Direct GAML action calls & compiled homogeneous ask loops
	// -------------------------------------------------------------------------

	/**
	 * Returns true when {@code self} can safely invoke a direct-compiled action pinned to {@code expectedSpecies} on
	 * the current executing agent/object without pushing a new target scope.
	 */
	public static boolean canDirectSelfCall(final IObject self, final IClass expectedSpecies) {
		return self != null && self.getSpecies() == expectedSpecies && !(self instanceof IAgent a && a.dead());
	}

	/**
	 * Hoisted once at entry of a compiled sequence or direct action: returns {@code (MinimalAgent) self} when
	 * {@code self} is a {@link gama.core.agent.MinimalAgent} of exact species {@code expectedSpecies}, or {@code null}
	 * otherwise. Avoids repeating {@code getSpecies()} across every self slot read/write and self-action call.
	 */
	public static gama.core.agent.MinimalAgent matchMinimalAgent(final IObject self, final IClass expectedSpecies) {
		return self instanceof gama.core.agent.MinimalAgent ma && ma.getSpecies() == expectedSpecies ? ma : null;
	}

	/**
	 * Fast self-call liveness guard when {@code ma} was already verified by {@link #matchMinimalAgent} at sequence
	 * entry: skips {@code getSpecies()} and {@code instanceof} on the hot path.
	 */
	public static boolean canDirectSelfCallFast(final gama.core.agent.MinimalAgent ma, final IObject self,
			final IClass expectedSpecies) {
		if (ma != null) return !ma.dead();
		return canDirectSelfCall(self, expectedSpecies);
	}

	/**
	 * Returns true when {@code targetObj} can safely invoke a direct-compiled action pinned to {@code expectedSpecies}
	 * via a fast {@code scope.push(target)} without switching simulation scopes.
	 */
	public static boolean canDirectRemoteCall(final IScope scope, final Object targetObj,
			final IClass expectedSpecies) {
		if (!(targetObj instanceof IObject obj) || obj.getSpecies() != expectedSpecies) return false;
		if (obj instanceof IAgent a && a.dead()) return false;
		// Check ISimulationAgent first so ordinary remote agent targets skip scope.getRoot().
		return !(obj instanceof ISimulationAgent && scope.getRoot() instanceof IExperimentAgent);
	}

	/**
	 * Polymorphic / nil / dead / cross-scope fallback for a Stage 3 direct action call using the already-evaluated
	 * arguments (so neither target nor arguments are ever evaluated twice, and caller locals need not escape).
	 * Dispatches directly to the concrete subspecies' {@link CompiledAction} (or deduced-signature
	 * {@link PrimitiveStatement}) to avoid {@code Arguments}/{@code Invocation}/{@code ExecutionScope.executeValue}
	 * overhead on polymorphic hierarchies.
	 */
	public static Object invokeActionFallback(final IScope scope, final Object targetObj, final String actionName,
			final String[] argNames, final Object[] argValues) {
		if (targetObj == null) throw GamaRuntimeException.error("Agent or object is nil.", scope);
		if (!(targetObj instanceof IObject object))
			throw GamaRuntimeException.error("Agent or object is invalid.", scope);
		final IClass context = object.getSpecies();
		if (context == null)
			throw GamaRuntimeException.error("No species/class available to execute " + actionName, scope);
		final IStatement.WithArgs executer = context.getAction(actionName);
		if (executer == null)
			throw GamaRuntimeException.error("Action '" + actionName + "' is not available in the context of "
					+ scope.getAgent() + ". Check that it is defined for this agent; actions defined in 'global' must"
					+ " be called on the simulation (e.g. ask simulation { do " + actionName + "(); }).", scope);
		final boolean useTargetScope = object instanceof ISimulationAgent && scope.getRoot() instanceof IExperimentAgent;
		if (!useTargetScope && !(object instanceof IAgent a && a.dead()) && !scope.interrupted()
				&& !GAMA.isBenchmarking() && !scope.isTracing()) {
			if (executer instanceof gama.api.gaml.statements.ActionStatement action
					&& ExecutionAcceleration.isActive(scope, context)) {
				final CompiledAction ca = GamlBytecodeCompiler.getOrCompileDirectAction(action, context,
						scope.getModel());
				if (ca != null) {
					final Object res = ca.invokePolymorphic(scope, object, argNames, argValues);
					if (res != CompiledAction.NOT_HANDLED) return res;
				}
			} else if (executer instanceof PrimitiveStatement prim) {
				final IGamaHelper helper = prim.getHelper();
				final int n = argNames == null ? 0 : argNames.length;
				if (helper != null && (prim.hasDeducedSignature() || (n == 0 && prim.hasNoFormalArgs()))) {
					final ISkill skill = prim.getSkill();
					final IVarAndActionSupport receiver = skill == null ? object : skill;
					final boolean pushed = object != scope.getCurrentObjectOrAgent() && scope.push(object);
					try {
						scope.setCurrentSymbol(prim);
						try {
							return n == 0 && prim.hasNoFormalArgs()
									? helper.run(scope, scope.getAgent(), receiver)
									: helper.run(scope, scope.getAgent(), receiver,
											prim.valuesInFormalOrder(argNames, argValues));
						} finally {
							scope.setCurrentSymbol(null);
						}
					} finally {
						if (pushed) { scope.pop(object); }
					}
				}
			}
		}
		final Arguments args = argNames != null && argNames.length > 0
				? Arguments.ofEvaluated(argNames, argValues, argNames.length, scope.getCurrentObjectOrAgent()) : null;
		return scope.executeValue(executer, object, useTargetScope, args);
	}

	/**
	 * Direct non-parallel {@code ask} execution invoked from Stage 3 compiled bytecode, bypassing
	 * {@code AskStatement.executeOn} and {@code GamaExecutorService.execute} dispatch overhead.
	 */
	@SuppressWarnings ("unchecked")
	public static Object execCompiledAsk(final IScope scope, final Object target, final IStatement.Remote sequence,
			final IStatement askStmt) {
		if (target instanceof IPopulation<?> pop) {
			if (sequence instanceof gama.gaml.statements.RemoteSequence rs && rs.tryExecuteCompiledList(scope, pop))
				return askStmt;
			sequence.executeBatch(scope, pop.toLivingAgentsArray());
			return askStmt;
		}
		if (target instanceof ISpecies sp) {
			final IPopulation<? extends IAgent> pop = sp.getPopulation(scope);
			if (pop != null) {
				if (sequence instanceof gama.gaml.statements.RemoteSequence rs && rs.tryExecuteCompiledList(scope, pop))
					return askStmt;
				sequence.executeBatch(scope, pop.toLivingAgentsArray());
				return askStmt;
			}
		}
		if (target instanceof List<?> list) {
			final int n = list.size();
			if (n == 0) return askStmt;
			if (sequence instanceof gama.gaml.statements.RemoteSequence rs && rs.tryExecuteCompiledList(scope, list))
				return askStmt;
			final IAgent[] arr = new IAgent[n];
			int count = 0;
			if (list instanceof RandomAccess) {
				for (int i = 0; i < n; i++) {
					final Object o = list.get(i);
					final IAgent a = o instanceof IAgent ag ? ag : Cast.asAgent(scope, o);
					if (a != null) { arr[count++] = a; }
				}
			} else {
				for (final Object o : list) {
					final IAgent a = o instanceof IAgent ag ? ag : Cast.asAgent(scope, o);
					if (a != null) { arr[count++] = a; }
				}
			}
			if (count > 0) {
				sequence.executeBatch(scope, count == n ? arr : Arrays.copyOf(arr, count));
			}
			return askStmt;
		}
		if (target instanceof IContainer ic) {
			final List<? extends IAgent> list = ((IContainer<?, IAgent>) ic).listValue(scope, Types.AGENT, false);
			if (list != null && !list.isEmpty()) {
				sequence.executeBatch(scope, list.toArray(new IAgent[0]));
			}
			return askStmt;
		}
		final IAgent agent = target instanceof IAgent a ? a : Cast.asAgent(scope, target);
		if (agent == null) throw GamaRuntimeException.error("Can not execute ask on a nil agent", scope);
		if (sequence instanceof gama.gaml.statements.RemoteSequence rs) {
			final Object res = rs.tryExecuteCompiledSingle(scope, agent);
			if (res != gama.gaml.statements.RemoteSequence.NOT_COMPILED_SINGLE) return res;
		}
		return scope.executeValue(sequence, agent, false, null);
	}

	/**
	 * Direct {@code ask ... parallel: expr} execution invoked from compiled bytecode: routes {@code parallel: false}
	 * straight to {@link #execCompiledAsk}, and otherwise dispatches through {@link GamaExecutorService#execute}
	 * without {@code AskStatement.executeOn} wrapper overhead.
	 */
	@SuppressWarnings ({ "unchecked", "rawtypes" })
	public static Object execCompiledAskParallel(final IScope scope, final Object target, final Object parallelVal,
			final IExpression<?> parallelExpr, final IStatement.Remote sequence, final IStatement askStmt) {
		if (parallelVal == null || Boolean.FALSE.equals(parallelVal))
			return execCompiledAsk(scope, target, sequence, askStmt);
		if (target instanceof IPopulation<?> pop) {
			gama.api.runtime.GamaExecutorService.execute(scope, sequence, pop.toLivingAgentsArray(), parallelExpr);
			return askStmt;
		}
		if (target instanceof ISpecies sp) {
			final IPopulation<? extends IAgent> pop = sp.getPopulation(scope);
			if (pop != null) {
				gama.api.runtime.GamaExecutorService.execute(scope, sequence, pop.toLivingAgentsArray(), parallelExpr);
				return askStmt;
			}
		}
		if (target instanceof List<?> list) {
			final int n = list.size();
			if (n == 0) return askStmt;
			final IAgent[] arr = new IAgent[n];
			int count = 0;
			if (list instanceof RandomAccess) {
				for (int i = 0; i < n; i++) {
					final Object o = list.get(i);
					final IAgent a = o instanceof IAgent ag ? ag : Cast.asAgent(scope, o);
					if (a != null) { arr[count++] = a; }
				}
			} else {
				for (final Object o : list) {
					final IAgent a = o instanceof IAgent ag ? ag : Cast.asAgent(scope, o);
					if (a != null) { arr[count++] = a; }
				}
			}
			if (count > 0) {
				gama.api.runtime.GamaExecutorService.execute(scope, sequence,
						count == n ? arr : Arrays.copyOf(arr, count), parallelExpr);
			}
			return askStmt;
		}
		if (target instanceof IContainer ic) {
			gama.api.runtime.GamaExecutorService.execute(scope, sequence,
					((IContainer<?, IAgent>) ic).listValue(scope, Types.AGENT, false), parallelExpr);
			return askStmt;
		}
		return execCompiledAsk(scope, target, sequence, askStmt);
	}

	// -------------------------------------------------------------------------
	// Stage 4A: Direct dot-attribute readers/writers & compiled iterator helpers
	// -------------------------------------------------------------------------

	/**
	 * Fallback for {@code targetObj.attr} matching {@code System.opGetValue} semantics (nil/dead agent warnings and
	 * polymorphic or getter-backed attributes) without re-evaluating the owner expression.
	 */
	public static Object readDotFallback(final IScope scope, final Object targetObj, final IExpression<?> attrExpr) {
		if (targetObj == null) {
			if (!scope.interrupted()) throw GamaRuntimeException
					.warning("Cannot evaluate " + attrExpr.serializeToGaml(false) + " as the target agent is nil",
							scope);
			return null;
		}
		if (targetObj instanceof IAgent a && a.dead()) {
			if (!scope.interrupted()) throw GamaRuntimeException
					.warning("Cannot evaluate " + attrExpr.serializeToGaml(false) + " as the target agent is dead",
							scope);
			return null;
		}
		if (!(targetObj instanceof IObject obj))
			throw GamaRuntimeException.error("Invalid object : " + targetObj, scope);
		if (attrExpr instanceof IVarExpression.Agent<?> attr) return attr.valueOn(scope, obj);
		return scope.evaluateValue(attrExpr, obj);
	}

	public static int readDotIntSlot(final IScope scope, final Object targetObj, final IClass expectedSpecies,
			final int typedIndex, final int bitIndex, final IExpression<?> attrExpr) {
		if (targetObj instanceof gama.core.agent.MinimalAgent ma) {
			if (!ma.dead()) {
				final IClass cls = ma.getSpecies();
				if (cls == expectedSpecies) {
					if (ma.isSlotInitialized(bitIndex)) return ma.getIntSlot(typedIndex);
				} else if (cls != null && attrExpr instanceof IVarExpression.Agent<?> av) {
					final IVariable sv = av.resolveVar(cls);
					if (sv != null && sv.getSlotKind() == AttributeLayout.SLOT_INT
							&& ma.isSlotInitialized(sv.getSlotBitIndex()))
						return ma.getIntSlot(sv.getSlotIndex());
				}
			}
		} else if (targetObj instanceof IObject o && !(o instanceof IAgent a && a.dead())) {
			final IClass cls = o.getSpecies();
			if (cls == expectedSpecies) {
				if (o.isSlotInitialized(bitIndex)) return o.getIntSlot(typedIndex);
			} else if (cls != null && attrExpr instanceof IVarExpression.Agent<?> av) {
				final IVariable sv = av.resolveVar(cls);
				if (sv != null && sv.getSlotKind() == AttributeLayout.SLOT_INT
						&& o.isSlotInitialized(sv.getSlotBitIndex()))
					return o.getIntSlot(sv.getSlotIndex());
			}
		}
		return toInt(scope, readDotFallback(scope, targetObj, attrExpr));
	}

	public static double readDotDoubleSlot(final IScope scope, final Object targetObj, final IClass expectedSpecies,
			final int typedIndex, final int bitIndex, final IExpression<?> attrExpr) {
		if (targetObj instanceof gama.core.agent.MinimalAgent ma) {
			if (!ma.dead()) {
				final IClass cls = ma.getSpecies();
				if (cls == expectedSpecies) {
					if (ma.isSlotInitialized(bitIndex)) return ma.getDoubleSlot(typedIndex);
				} else if (cls != null && attrExpr instanceof IVarExpression.Agent<?> av) {
					final IVariable sv = av.resolveVar(cls);
					if (sv != null && sv.getSlotKind() == AttributeLayout.SLOT_DOUBLE
							&& ma.isSlotInitialized(sv.getSlotBitIndex()))
						return ma.getDoubleSlot(sv.getSlotIndex());
				}
			}
		} else if (targetObj instanceof IObject o && !(o instanceof IAgent a && a.dead())) {
			final IClass cls = o.getSpecies();
			if (cls == expectedSpecies) {
				if (o.isSlotInitialized(bitIndex)) return o.getDoubleSlot(typedIndex);
			} else if (cls != null && attrExpr instanceof IVarExpression.Agent<?> av) {
				final IVariable sv = av.resolveVar(cls);
				if (sv != null && sv.getSlotKind() == AttributeLayout.SLOT_DOUBLE
						&& o.isSlotInitialized(sv.getSlotBitIndex()))
					return o.getDoubleSlot(sv.getSlotIndex());
			}
		}
		return toDouble(scope, readDotFallback(scope, targetObj, attrExpr));
	}

	public static boolean readDotBoolSlot(final IScope scope, final Object targetObj, final IClass expectedSpecies,
			final int typedIndex, final int bitIndex, final IExpression<?> attrExpr) {
		if (targetObj instanceof gama.core.agent.MinimalAgent ma) {
			if (!ma.dead()) {
				final IClass cls = ma.getSpecies();
				if (cls == expectedSpecies) {
					if (ma.isSlotInitialized(bitIndex)) return ma.getBoolSlot(typedIndex);
				} else if (cls != null && attrExpr instanceof IVarExpression.Agent<?> av) {
					final IVariable sv = av.resolveVar(cls);
					if (sv != null && sv.getSlotKind() == AttributeLayout.SLOT_BOOL
							&& ma.isSlotInitialized(sv.getSlotBitIndex()))
						return ma.getBoolSlot(sv.getSlotIndex());
				}
			}
		} else if (targetObj instanceof IObject o && !(o instanceof IAgent a && a.dead())) {
			final IClass cls = o.getSpecies();
			if (cls == expectedSpecies) {
				if (o.isSlotInitialized(bitIndex)) return o.getBoolSlot(typedIndex);
			} else if (cls != null && attrExpr instanceof IVarExpression.Agent<?> av) {
				final IVariable sv = av.resolveVar(cls);
				if (sv != null && sv.getSlotKind() == AttributeLayout.SLOT_BOOL
						&& o.isSlotInitialized(sv.getSlotBitIndex()))
					return o.getBoolSlot(sv.getSlotIndex());
			}
		}
		return toBool(scope, readDotFallback(scope, targetObj, attrExpr));
	}

	public static Object readDotObjSlot(final IScope scope, final Object targetObj, final IClass expectedSpecies,
			final int typedIndex, final int bitIndex, final IExpression<?> attrExpr) {
		if (targetObj instanceof gama.core.agent.MinimalAgent ma) {
			if (!ma.dead()) {
				final IClass cls = ma.getSpecies();
				if (cls == expectedSpecies) {
					if (ma.isSlotInitialized(bitIndex)) return ma.getObjSlot(typedIndex);
				} else if (cls != null && attrExpr instanceof IVarExpression.Agent<?> av) {
					final IVariable sv = av.resolveVar(cls);
					if (sv != null && sv.getSlotKind() == AttributeLayout.SLOT_OBJECT
							&& ma.isSlotInitialized(sv.getSlotBitIndex()))
						return ma.getObjSlot(sv.getSlotIndex());
				}
			}
		} else if (targetObj instanceof IObject o && !(o instanceof IAgent a && a.dead())) {
			final IClass cls = o.getSpecies();
			if (cls == expectedSpecies) {
				if (o.isSlotInitialized(bitIndex)) return o.getObjSlot(typedIndex);
			} else if (cls != null && attrExpr instanceof IVarExpression.Agent<?> av) {
				final IVariable sv = av.resolveVar(cls);
				if (sv != null && sv.getSlotKind() == AttributeLayout.SLOT_OBJECT
						&& o.isSlotInitialized(sv.getSlotBitIndex()))
					return o.getObjSlot(sv.getSlotIndex());
			}
		}
		return readDotFallback(scope, targetObj, attrExpr);
	}

	public static Object readDotLocation(final IScope scope, final Object targetObj, final IExpression<?> attrExpr) {
		if (targetObj instanceof IAgent a && !a.dead()) return a.getLocation(scope);
		return readDotFallback(scope, targetObj, attrExpr);
	}

	public static Object readDotShape(final IScope scope, final Object targetObj, final IExpression<?> attrExpr) {
		if (targetObj instanceof IAgent a && !a.dead()) return a.getGeometry(scope);
		return readDotFallback(scope, targetObj, attrExpr);
	}

	public static int readDotIndex(final IScope scope, final Object targetObj, final IExpression<?> attrExpr) {
		if (targetObj instanceof IAgent a && !a.dead()) return a.getIndex();
		return toInt(scope, readDotFallback(scope, targetObj, attrExpr));
	}

	public static Object readDotName(final IScope scope, final Object targetObj, final IExpression<?> attrExpr) {
		if (targetObj instanceof IAgent a && !a.dead()) return a.getName();
		return readDotFallback(scope, targetObj, attrExpr);
	}

	public static Object readDotHost(final IScope scope, final Object targetObj, final IExpression<?> attrExpr) {
		if (targetObj instanceof IAgent a && !a.dead()) return a.getHost();
		return readDotFallback(scope, targetObj, attrExpr);
	}

	public static void writeDotFallback(final IScope scope, final Object targetObj, final String attrName,
			final Object value) {
		if (!(targetObj instanceof IObject oo))
			throw GamaRuntimeException.error("Invalid object : " + targetObj, scope);
		setAttributeAsCurrent(scope, oo, attrName, value);
	}

	/**
	 * Sets a named attribute through the scoped API with the GAML semantics of {@code target.attribute <- value}:
	 * no-op on a dead agent or an interrupted scope, and the target is the current agent while the attribute is set
	 * (setters, on_change).
	 */
	private static void setAttributeAsCurrent(final IScope scope, final IObject oo, final String attrName,
			final Object value) {
		if (oo instanceof IAgent a && a.dead() || scope.interrupted()) return;
		final boolean pushed = scope.push(oo);
		try {
			oo.setAttribute(scope, attrName, value);
		} finally {
			if (pushed) { scope.pop(oo); }
		}
	}

	public static void writeDotIntSlot(final IScope scope, final Object targetObj, final IClass expectedSpecies,
			final int typedIndex, final int bitIndex, final int value, final String attrName) {
		if (targetObj instanceof IObject o && !(o instanceof IAgent a && a.dead()) && o.hasSlottedStorage()) {
			final IClass cls = o.getSpecies();
			if (cls == expectedSpecies) {
				o.setIntSlot(typedIndex, bitIndex, value);
				return;
			}
			if (cls != null) {
				final IVariable sv = cls.getVar(attrName);
				if (sv != null && sv.isDirectSlotWritable() && sv.getSlotKind() == AttributeLayout.SLOT_INT) {
					o.setIntSlot(sv.getSlotIndex(), sv.getSlotBitIndex(), value);
					return;
				}
			}
		}
		writeDotFallback(scope, targetObj, attrName, value);
	}

	public static void writeDotDoubleSlot(final IScope scope, final Object targetObj, final IClass expectedSpecies,
			final int typedIndex, final int bitIndex, final double value, final String attrName) {
		if (targetObj instanceof IObject o && !(o instanceof IAgent a && a.dead()) && o.hasSlottedStorage()) {
			final IClass cls = o.getSpecies();
			if (cls == expectedSpecies) {
				o.setDoubleSlot(typedIndex, bitIndex, value);
				return;
			}
			if (cls != null) {
				final IVariable sv = cls.getVar(attrName);
				if (sv != null && sv.isDirectSlotWritable() && sv.getSlotKind() == AttributeLayout.SLOT_DOUBLE) {
					o.setDoubleSlot(sv.getSlotIndex(), sv.getSlotBitIndex(), value);
					return;
				}
			}
		}
		writeDotFallback(scope, targetObj, attrName, value);
	}

	public static void writeDotBoolSlot(final IScope scope, final Object targetObj, final IClass expectedSpecies,
			final int typedIndex, final int bitIndex, final boolean value, final String attrName) {
		if (targetObj instanceof IObject o && !(o instanceof IAgent a && a.dead()) && o.hasSlottedStorage()) {
			final IClass cls = o.getSpecies();
			if (cls == expectedSpecies) {
				o.setBoolSlot(typedIndex, bitIndex, value);
				return;
			}
			if (cls != null) {
				final IVariable sv = cls.getVar(attrName);
				if (sv != null && sv.isDirectSlotWritable() && sv.getSlotKind() == AttributeLayout.SLOT_BOOL) {
					o.setBoolSlot(sv.getSlotIndex(), sv.getSlotBitIndex(), value);
					return;
				}
			}
		}
		writeDotFallback(scope, targetObj, attrName, value);
	}

	public static void writeDotObjSlot(final IScope scope, final Object targetObj, final IClass expectedSpecies,
			final int typedIndex, final int bitIndex, final Object value, final IType<?> type,
			final String attrName) {
		if (targetObj instanceof IObject o && !(o instanceof IAgent a && a.dead()) && o.hasSlottedStorage()) {
			final IClass cls = o.getSpecies();
			if (cls == expectedSpecies) {
				o.setObjSlot(typedIndex, bitIndex, castLocal(scope, type, value));
				return;
			}
			if (cls != null) {
				final IVariable sv = cls.getVar(attrName);
				if (sv != null && sv.isDirectSlotWritable() && sv.getSlotKind() == AttributeLayout.SLOT_OBJECT) {
					o.setObjSlot(sv.getSlotIndex(), sv.getSlotBitIndex(), castLocal(scope, sv.getType(), value));
					return;
				}
			}
		}
		writeDotFallback(scope, targetObj, attrName, value);
	}

	public static Object readDotVar(final IScope scope, final Object targetObj, final IClass expectedSpecies,
			final IVariable expectedVar, final IExpression<?> attrExpr) {
		if (targetObj instanceof gama.core.agent.MinimalAgent ma) {
			if (ma.getSpecies() == expectedSpecies && !ma.dead()) {
				return expectedVar instanceof gama.api.gaml.variables.AttributeDeclaration ad
						? ad.valueForKnownSpecies(scope, ma, expectedSpecies) : expectedVar.value(scope, ma);
			}
		} else if (targetObj instanceof IObject o && o.getSpecies() == expectedSpecies
				&& !(o instanceof IAgent a && a.dead())) {
			return expectedVar instanceof gama.api.gaml.variables.AttributeDeclaration ad
					? ad.valueForKnownSpecies(scope, o, expectedSpecies) : expectedVar.value(scope, o);
		}
		return readDotFallback(scope, targetObj, attrExpr);
	}

	/** Unboxed {@code double} dot read for {@code function:} attributes, skipping {@link Double} boxing &amp; push. */
	public static double readDotDoubleVar(final IScope scope, final Object targetObj, final IClass expectedSpecies,
			final gama.api.gaml.variables.AttributeDeclaration expectedVar, final IExpression<?> attrExpr) {
		if (targetObj instanceof gama.core.agent.MinimalAgent ma) {
			if (ma.getSpecies() == expectedSpecies && !ma.dead())
				return expectedVar.doubleValueForKnownSpecies(scope, ma, expectedSpecies);
		} else if (targetObj instanceof IObject o && o.getSpecies() == expectedSpecies
				&& !(o instanceof IAgent a && a.dead()))
			return expectedVar.doubleValueForKnownSpecies(scope, o, expectedSpecies);
		return toDouble(scope, readDotFallback(scope, targetObj, attrExpr));
	}

	/** Unboxed {@code int} dot read for {@code function:} attributes, skipping {@link Integer} boxing &amp; push. */
	public static int readDotIntVar(final IScope scope, final Object targetObj, final IClass expectedSpecies,
			final gama.api.gaml.variables.AttributeDeclaration expectedVar, final IExpression<?> attrExpr) {
		if (targetObj instanceof gama.core.agent.MinimalAgent ma) {
			if (ma.getSpecies() == expectedSpecies && !ma.dead())
				return expectedVar.intValueForKnownSpecies(scope, ma, expectedSpecies);
		} else if (targetObj instanceof IObject o && o.getSpecies() == expectedSpecies
				&& !(o instanceof IAgent a && a.dead()))
			return expectedVar.intValueForKnownSpecies(scope, o, expectedSpecies);
		return toInt(scope, readDotFallback(scope, targetObj, attrExpr));
	}

	/** Unboxed {@code boolean} dot read for {@code function:} attributes, skipping {@link Boolean} boxing &amp; push. */
	public static boolean readDotBoolVar(final IScope scope, final Object targetObj, final IClass expectedSpecies,
			final gama.api.gaml.variables.AttributeDeclaration expectedVar, final IExpression<?> attrExpr) {
		if (targetObj instanceof gama.core.agent.MinimalAgent ma) {
			if (ma.getSpecies() == expectedSpecies && !ma.dead())
				return expectedVar.boolValueForKnownSpecies(scope, ma, expectedSpecies);
		} else if (targetObj instanceof IObject o && o.getSpecies() == expectedSpecies
				&& !(o instanceof IAgent a && a.dead()))
			return expectedVar.boolValueForKnownSpecies(scope, o, expectedSpecies);
		return toBool(scope, readDotFallback(scope, targetObj, attrExpr));
	}

	/** Unboxed integer sum over a numeric container (skips Containers.sumOf dispatch and return boxing). */
	public static int sumInt(final IScope scope, final Object obj) {
		if (obj == null) throw GamaRuntimeException.error("Error: nil value detected", scope);
		if (obj instanceof gama.api.types.list.GamaIntList il && il.isPrimitive()) return il.sumInt();
		int acc = 0;
		if (obj instanceof List<?> list && list instanceof RandomAccess) {
			for (int i = 0, n = list.size(); i < n; i++) {
				final Object v = list.get(i);
				acc += v instanceof Integer iv ? iv : toInt(scope, v);
			}
			return acc;
		}
		if (obj instanceof gama.api.types.map.GamaMap<?, ?> gm) return gm.sumInt(scope);
		if (obj instanceof Map<?, ?> map) {
			if (map.isEmpty()) return 0;
			for (final Object v : map.values()) { acc += v instanceof Integer iv ? iv : toInt(scope, v); }
			return acc;
		}
		for (final Object v : toIterable(scope, obj)) { acc += v instanceof Integer iv ? iv : toInt(scope, v); }
		return acc;
	}

	/** Unboxed double sum over a numeric container (skips Containers.sumOf dispatch and return boxing). */
	public static double sumDouble(final IScope scope, final Object obj) {
		if (obj == null) throw GamaRuntimeException.error("Error: nil value detected", scope);
		if (obj instanceof gama.api.types.list.GamaFloatList fl && fl.isPrimitive()) return fl.sumDouble();
		if (obj instanceof gama.api.types.list.GamaIntList il && il.isPrimitive()) {
			final int[] arr = il.rawArray();
			double acc = 0.0;
			for (int i = 0, n = il.size(); i < n; i++) { acc += arr[i]; }
			return acc;
		}
		double acc = 0.0;
		if (obj instanceof List<?> list && list instanceof RandomAccess) {
			for (int i = 0, n = list.size(); i < n; i++) {
				final Object v = list.get(i);
				acc += v instanceof Double d ? d : v instanceof Integer iv ? iv : toDouble(scope, v);
			}
			return acc;
		}
		if (obj instanceof gama.api.types.map.GamaMap<?, ?> gm) return gm.sumDouble(scope);
		if (obj instanceof Map<?, ?> map) {
			if (map.isEmpty()) return 0.0;
			for (final Object v : map.values()) {
				acc += v instanceof Double d ? d : v instanceof Integer iv ? iv : toDouble(scope, v);
			}
			return acc;
		}
		for (final Object v : toIterable(scope, obj)) {
			acc += v instanceof Double d ? d : v instanceof Integer iv ? iv : toDouble(scope, v);
		}
		return acc;
	}

	/** Unboxed double mean over a numeric container (returns 0.0 for empty containers, matching Containers.opMean). */
	public static double meanDouble(final IScope scope, final Object obj) {
		if (obj == null) throw GamaRuntimeException.error("Error: nil value detected", scope);
		if (obj instanceof gama.api.types.list.GamaFloatList fl && fl.isPrimitive()) {
			final int n = fl.size();
			return n == 0 ? 0.0 : fl.sumDouble() / n;
		}
		if (obj instanceof gama.api.types.list.GamaIntList il && il.isPrimitive()) {
			final int n = il.size();
			if (n == 0) return 0.0;
			final int[] arr = il.rawArray();
			double acc = 0.0;
			for (int i = 0; i < n; i++) { acc += arr[i]; }
			return acc / n;
		}
		double acc = 0.0;
		int count = 0;
		if (obj instanceof List<?> list && list instanceof RandomAccess) {
			final int n = list.size();
			if (n == 0) return 0.0;
			for (int i = 0; i < n; i++) {
				final Object v = list.get(i);
				acc += v instanceof Double d ? d : v instanceof Integer iv ? iv : toDouble(scope, v);
			}
			return acc / n;
		}
		if (obj instanceof gama.api.types.map.GamaMap<?, ?> gm) {
			final int n = gm.size();
			return n == 0 ? 0.0 : gm.sumDouble(scope) / n;
		}
		if (obj instanceof Map<?, ?> map) {
			final int n = map.size();
			if (n == 0) return 0.0;
			for (final Object v : map.values()) {
				acc += v instanceof Double d ? d : v instanceof Integer iv ? iv : toDouble(scope, v);
			}
			return acc / n;
		}
		for (final Object v : toIterable(scope, obj)) {
			acc += v instanceof Double d ? d : v instanceof Integer iv ? iv : toDouble(scope, v);
			count++;
		}
		return count == 0 ? 0.0 : acc / count;
	}

	/** Null check matching {@code Containers.notNull}. */
	public static Object requireContainer(final IScope scope, final Object obj) {
		if (obj == null) throw GamaRuntimeException.error("Error: nil value detected", scope);
		return obj;
	}

	/** Creates the output list for compiled {@code where}/{@code select} with the source's runtime content type. */
	public static IList createWhereList(final Object src, final int hintCap) {
		final IType<?> ct = src instanceof IContainer<?, ?> c && c.getGamlType() != null
				? c.getGamlType().getContentType() : Types.NO_TYPE;
		return GamaListFactory.create(ct == null ? Types.NO_TYPE : ct, Math.min(Math.max(hintCap, 0), 64));
	}

	/**
	 * Returns a live {@code keySet()} view of a map for read-only {@code m.keys} iteration without copying keys into a
	 * temporary {@code GamaList}. Returns {@code null} when {@code mapObj == null} so callers preserve nil semantics.
	 */
	public static Object mapKeysIterable(final IScope scope, final Object mapObj) {
		if (mapObj == null) return null;
		if (mapObj instanceof Map<?, ?> m) return m.keySet();
		if (mapObj instanceof IMap<?, ?> m) return m.getKeys();
		return toIterable(scope, mapObj);
	}

	/** O(1) {@code key in m.keys} / {@code m.keys contains key} check avoiding {@code GamaMap.getKeys()} allocation. */
	public static boolean mapContainsKey(final IScope scope, final Object mapObj, final Object key) {
		if (mapObj instanceof Map<?, ?> m) return m.containsKey(key);
		if (mapObj instanceof IMap<?, ?> m) return m.containsKey(key);
		return false;
	}

	/**
	 * Single-owner pinned frame cache for outlined huge-method classes. Once pinned to the first thread that releases a
	 * frame (typically the simulation thread), subsequent borrow/release calls execute with a plain field access and
	 * zero atomic writes while remaining reentrancy- and thread-safe (recursive or cross-thread calls allocate fresh).
	 */
	public static final class FrameCache {
		private final AtomicReference<Thread> owner = new AtomicReference<>();
		private Object cached;

		public Object borrow() {
			if (owner.get() == Thread.currentThread()) {
				final Object f = cached;
				if (f != null) {
					cached = null;
					return f;
				}
			}
			return null;
		}

		public void release(final Object f) {
			final Thread cur = Thread.currentThread();
			final Thread o = owner.get();
			if (o == cur || o == null && owner.compareAndSet(null, cur)) { cached = f; }
		}
	}

	private static IType<?> containerContentType(final Object src, final IType<?> fallback) {
		if (src instanceof IContainer<?, ?> c && c.getGamlType() != null) {
			final IType<?> ct = c.getGamlType().getContentType();
			if (ct != null) return ct;
		}
		return fallback != null ? fallback : Types.NO_TYPE;
	}

	private static final FrameCache INT_SORT_CACHE = new FrameCache();
	private static final FrameCache DBL_SORT_CACHE = new FrameCache();
	private static final FrameCache OBJ_SORT_CACHE = new FrameCache();

	public static IntSortBuffer borrowIntSortBuffer(final int initialCap) {
		final Object cached = INT_SORT_CACHE.borrow();
		if (cached instanceof IntSortBuffer buf) return buf;
		return new IntSortBuffer(initialCap);
	}

	public static DoubleSortBuffer borrowDoubleSortBuffer(final int initialCap) {
		final Object cached = DBL_SORT_CACHE.borrow();
		if (cached instanceof DoubleSortBuffer buf) return buf;
		return new DoubleSortBuffer(initialCap);
	}

	public static ObjSortBuffer borrowObjSortBuffer(final int initialCap) {
		final Object cached = OBJ_SORT_CACHE.borrow();
		if (cached instanceof ObjSortBuffer buf) return buf;
		return new ObjSortBuffer(initialCap);
	}

	/** Unboxed int-keyed buffer for compiled {@code sort_by}, preserving TimSort stability. */
	public static final class IntSortBuffer {
		private Object[] vals;
		private int[] keys;
		private int size;

		public IntSortBuffer(final int initialCap) {
			final int cap = Math.max(4, Math.min(initialCap, 64));
			this.vals = new Object[cap];
			this.keys = new int[cap];
		}

		public void add(final Object elem, final int key) {
			final int n = size;
			if (n == vals.length) {
				final int next = n + (n >> 1) + 4;
				vals = Arrays.copyOf(vals, next);
				keys = Arrays.copyOf(keys, next);
			}
			vals[n] = elem;
			keys[n] = key;
			size = n + 1;
		}

		public IList finish(final Object src, final IType<?> fallbackCt) {
			final int n = size;
			final IType<?> ct = containerContentType(src, fallbackCt);
			final IList result = GamaListFactory.create(ct, n);
			try {
				if (n == 0) return result;
				if (n == 1) {
					result.add(vals[0]);
					return result;
				}
				if (n <= 32) {
					for (int i = 1; i < n; i++) {
						final int k = keys[i];
						final Object v = vals[i];
						int j = i - 1;
						while (j >= 0 && keys[j] > k) {
							keys[j + 1] = keys[j];
							vals[j + 1] = vals[j];
							j--;
						}
						keys[j + 1] = k;
						vals[j + 1] = v;
					}
					for (int i = 0; i < n; i++) { result.add(vals[i]); }
					return result;
				}
				final Integer[] order = new Integer[n];
				for (int i = 0; i < n; i++) { order[i] = i; }
				final int[] k = keys;
				Arrays.sort(order, (a, b) -> Integer.compare(k[a], k[b]));
				for (int i = 0; i < n; i++) { result.add(vals[order[i]]); }
				return result;
			} finally {
				Arrays.fill(vals, 0, n, null);
				size = 0;
				if (vals.length <= 2048) { INT_SORT_CACHE.release(this); }
			}
		}
	}

	/** Unboxed double-keyed buffer for compiled {@code sort_by}, preserving TimSort stability and {@code Double.compare}. */
	public static final class DoubleSortBuffer {
		private Object[] vals;
		private double[] keys;
		private int size;

		public DoubleSortBuffer(final int initialCap) {
			final int cap = Math.max(4, Math.min(initialCap, 64));
			this.vals = new Object[cap];
			this.keys = new double[cap];
		}

		public void add(final Object elem, final double key) {
			final int n = size;
			if (n == vals.length) {
				final int next = n + (n >> 1) + 4;
				vals = Arrays.copyOf(vals, next);
				keys = Arrays.copyOf(keys, next);
			}
			vals[n] = elem;
			keys[n] = key;
			size = n + 1;
		}

		public IList finish(final Object src, final IType<?> fallbackCt) {
			final int n = size;
			final IType<?> ct = containerContentType(src, fallbackCt);
			final IList result = GamaListFactory.create(ct, n);
			try {
				if (n == 0) return result;
				if (n == 1) {
					result.add(vals[0]);
					return result;
				}
				if (n <= 32) {
					for (int i = 1; i < n; i++) {
						final double k = keys[i];
						final Object v = vals[i];
						int j = i - 1;
						while (j >= 0 && Double.compare(keys[j], k) > 0) {
							keys[j + 1] = keys[j];
							vals[j + 1] = vals[j];
							j--;
						}
						keys[j + 1] = k;
						vals[j + 1] = v;
					}
					for (int i = 0; i < n; i++) { result.add(vals[i]); }
					return result;
				}
				final Integer[] order = new Integer[n];
				for (int i = 0; i < n; i++) { order[i] = i; }
				final double[] k = keys;
				Arrays.sort(order, (a, b) -> Double.compare(k[a], k[b]));
				for (int i = 0; i < n; i++) { result.add(vals[order[i]]); }
				return result;
			} finally {
				Arrays.fill(vals, 0, n, null);
				size = 0;
				if (vals.length <= 2048) { DBL_SORT_CACHE.release(this); }
			}
		}
	}

	/** General {@link Comparable}-keyed buffer for compiled {@code sort_by}, preserving TimSort stability. */
	public static final class ObjSortBuffer {
		private Object[] vals;
		private Object[] keys;
		private int size;

		public ObjSortBuffer(final int initialCap) {
			final int cap = Math.max(4, Math.min(initialCap, 64));
			this.vals = new Object[cap];
			this.keys = new Object[cap];
		}

		public void add(final Object elem, final Object key) {
			final int n = size;
			if (n == vals.length) {
				final int next = n + (n >> 1) + 4;
				vals = Arrays.copyOf(vals, next);
				keys = Arrays.copyOf(keys, next);
			}
			vals[n] = elem;
			keys[n] = key;
			size = n + 1;
		}

		public IList finish(final Object src, final IType<?> fallbackCt) {
			final int n = size;
			final IType<?> ct = containerContentType(src, fallbackCt);
			final IList result = GamaListFactory.create(ct, n);
			try {
				if (n == 0) return result;
				if (n == 1) {
					result.add(vals[0]);
					return result;
				}
				if (n <= 32) {
					for (int i = 1; i < n; i++) {
						final Object k = keys[i];
						final Object v = vals[i];
						int j = i - 1;
						while (j >= 0 && ((Comparable) keys[j]).compareTo(k) > 0) {
							keys[j + 1] = keys[j];
							vals[j + 1] = vals[j];
							j--;
						}
						keys[j + 1] = k;
						vals[j + 1] = v;
					}
					for (int i = 0; i < n; i++) { result.add(vals[i]); }
					return result;
				}
				final Integer[] order = new Integer[n];
				for (int i = 0; i < n; i++) { order[i] = i; }
				final Object[] k = keys;
				Arrays.sort(order, (a, b) -> ((Comparable) k[a]).compareTo(k[b]));
				for (int i = 0; i < n; i++) { result.add(vals[order[i]]); }
				return result;
			} finally {
				Arrays.fill(vals, 0, n, null);
				Arrays.fill(keys, 0, n, null);
				size = 0;
				if (vals.length <= 2048) { OBJ_SORT_CACHE.release(this); }
			}
		}
	}

	/** Creates a pre-sized output list for compiled {@code collect}. */
	public static IList createTypedList(final IType<?> contentType, final int initialCap) {
		return GamaListFactory.create(contentType, Math.max(initialCap, 0));
	}

	/** Creates a list matching {@code ListExpression._value}. */
	public static IList createListWithType(final IType<?> listType, final int initialCap) {
		return GamaListFactory.createWithType(listType, initialCap);
	}

	/** Creates a map matching {@code MapExpression._value}. */
	public static IMap createMapWithType(final IType<?> mapType, final int initialCap) {
		return GamaMapFactory.createWithType((IContainerType) mapType, initialCap);
	}

	/**
	 * Coerces an iterator element to the declared {@code EachExpression} type (Issue #2521) with fast paths for exact
	 * runtime matches.
	 */
	public static Object coerceEach(final IScope scope, final Object val, final IType<?> type) {
		if (type == null || type == Types.NO_TYPE) return val;
		if (val == null) return type.cast(scope, null, null, false);
		final int typeId = type.id();
		if (typeId == IType.INT && val instanceof Integer || typeId == IType.FLOAT && val instanceof Double
				|| typeId == IType.STRING && val instanceof String || typeId == IType.BOOL && val instanceof Boolean
				|| typeId == IType.POINT && val instanceof IPoint || typeId == IType.AGENT && val instanceof IAgent)
			return val;
		if (val instanceof IAgent a && type.isAgentType()) {
			final int m = matchAgentType(a, type);
			if (m > 0) return val;
			if (m < 0) return null;
		}
		return type.cast(scope, val, null, false);
	}

	/**
	 * Computes {@code length(target.agents)} without materializing a {@code GamaList} of every micro-agent. Matches
	 * {@code GamlAgent.getAgents(IScope)}: skips dead macro-agents and sums population sizes in O(1) when a population's
	 * species has no micro-species.
	 */
	public static int agentsLength(final IScope scope, final Object target) {
		if (target instanceof IMacroAgent ma) return countMacroAgents(ma);
		if (target instanceof IObject o) return containerLength(scope, o.getAttribute(scope, IKeyword.AGENTS));
		return 0;
	}

	private static int countMacroAgents(final IMacroAgent ma) {
		if (ma.dead()) return 0;
		final IPopulation<? extends IAgent>[] pops = ma.getMicroPopulations();
		if (pops == null || pops.length == 0) return 0;
		int total = 0;
		for (final IPopulation<? extends IAgent> pop : pops) {
			final int sz = pop.size();
			if (sz == 0) { continue; }
			total += sz;
			final ISpecies sp = pop.getSpecies();
			if (sp == null || sp.hasMicroSpecies()) {
				for (final IAgent m : pop) {
					if (m instanceof IMacroAgent sub) { total += countMacroAgents(sub); }
				}
			}
		}
		return total;
	}

	// -------------------------------------------------------------------------
	// Stage 4B: Fused species step (clamping, direct var updates, reflex dispatch)
	// -------------------------------------------------------------------------

	public static boolean canDirectStep(final IAgent agent, final ISpecies expectedSpecies) {
		return agent.getSpecies() == expectedSpecies && agent.hasStandardStep();
	}

	public static boolean stepFallbackAgent(final IScope scope, final IAgent agent) {
		return scope.step(agent).passed();
	}

	/** World updates retain named setter dispatch, including plugin hooks and the scope's interruption check. */
	public static void updateGlobal(final IScope scope, final IAgent world, final IVariable variable) {
		scope.setCurrentSymbol(variable);
		try {
			final Object value = variable.getUpdatedValue(scope);
			setAttributeAsCurrent(scope, world, variable.getName(), value);
		} finally {
			scope.setCurrentSymbol(null);
		}
	}

	/** Direct slotted world update for {@code isDirectSlotWritable()} globals, skipping named setter dispatch. */
	public static void updateGlobalSlot(final IScope scope, final IAgent world, final IClass modelSpecies,
			final IVariable variable, final int typedIndex, final int bitIndex, final int slotKind) {
		scope.setCurrentSymbol(variable);
		try {
			final Object value = variable.getUpdatedValue(scope);
			if (world instanceof ISimulationAgent sim && sim.getSpecies() == modelSpecies
					&& sim.hasSlottedStorage()) {
				switch (slotKind) {
					case AttributeLayout.SLOT_INT -> sim.setIntSlot(typedIndex, bitIndex, toInt(scope, value));
					case AttributeLayout.SLOT_DOUBLE -> sim.setDoubleSlot(typedIndex, bitIndex, toDouble(scope, value));
					case AttributeLayout.SLOT_BOOL -> sim.setBoolSlot(typedIndex, bitIndex, toBool(scope, value));
					case AttributeLayout.SLOT_OBJECT -> sim.setObjSlot(typedIndex, bitIndex, value);
					default -> setAttributeAsCurrent(scope, world, variable.getName(), value);
				}
			} else {
				setAttributeAsCurrent(scope, world, variable.getName(), value);
			}
		} finally {
			scope.setCurrentSymbol(null);
		}
	}

	public static boolean handleStepException(final IScope scope, final Throwable ex) {
		if (ex instanceof OutOfMemoryError) {
			GamaExecutorService.EXCEPTION_HANDLER.uncaughtException(Thread.currentThread(), ex);
			return false;
		}
		final GamaRuntimeException g =
				ex instanceof GamaRuntimeException gre ? gre : GamaRuntimeException.create(ex, scope);
		GAMA.reportAndThrowIfNeeded(scope, g, true);
		return false;
	}

	public static int clampInt(final int v, final int min, final int max) {
		if (v < min) return min;
		if (v > max) return max;
		return v;
	}

	public static int clampIntMin(final int v, final int min) { return v < min ? min : v; }

	public static int clampIntMax(final int v, final int max) { return v > max ? max : v; }

	public static double clampDouble(final double v, final double min, final double max) {
		if (Double.isNaN(v) || v < min) return min;
		if (v > max) return max;
		return v;
	}

	public static double clampDoubleMin(final double v, final double min) {
		return Double.isNaN(v) || v < min ? min : v;
	}

	public static double clampDoubleMax(final double v, final double max) {
		return Double.isNaN(v) || v > max ? max : v;
	}

	public static void writeVarIntSlot(final IScope scope, final IObject self, final int idx, final int bit,
			final int value, final IVariable fallback) {
		if (self.hasSlottedStorage()) {
			self.setIntSlot(idx, bit, value);
			return;
		}
		fallback.setVal(scope, self, value);
	}

	public static void writeVarDoubleSlot(final IScope scope, final IObject self, final int idx, final int bit,
			final double value, final IVariable fallback) {
		if (self.hasSlottedStorage()) {
			self.setDoubleSlot(idx, bit, value);
			return;
		}
		fallback.setVal(scope, self, value);
	}

	public static void writeVarBoolSlot(final IScope scope, final IObject self, final int idx, final int bit,
			final boolean value, final IVariable fallback) {
		if (self.hasSlottedStorage()) {
			self.setBoolSlot(idx, bit, value);
			return;
		}
		fallback.setVal(scope, self, value);
	}

	public static void writeVarObjSlot(final IScope scope, final IObject self, final int idx, final int bit,
			final Object value, final IType<?> type, final IVariable fallback) {
		if (self.hasSlottedStorage()) {
			self.setObjSlot(idx, bit, castLocal(scope, type, value));
			return;
		}
		fallback.setVal(scope, self, value);
	}

	public static void writeVarFallback(final IScope scope, final IObject self, final Object value,
			final IVariable var) {
		scope.setCurrentSymbol(var);
		try {
			var.setVal(scope, self, value);
		} finally {
			scope.setCurrentSymbol(null);
		}
	}

	public static void execReflexCompiled(final IScope scope, final IObject self, final ICompiledStatement cs,
			final IStatement reflex) {
		scope.setCurrentSymbol(reflex);
		try {
			cs.execute(scope, self);
		} catch (final GamaRuntimeException e) {
			e.addContext(reflex);
			GAMA.reportAndThrowIfNeeded(scope, e, true);
		} finally {
			scope.setCurrentSymbol(null);
			scope.getAndClearReturnStatus();
		}
	}

	/** Executes a compiled statement sequence inside its own {@code ExecutionContext} frame. */
	public static void execFramedCompiled(final IScope scope, final IObject self, final ICompiledStatement cs,
			final IStatement stmt) {
		scope.push(stmt);
		try {
			cs.execute(scope, self);
		} catch (final GamaRuntimeException e) {
			e.addContext(stmt);
			GAMA.reportAndThrowIfNeeded(scope, e, true);
		} finally {
			scope.getAndClearReturnStatus();
			scope.pop(stmt);
		}
	}

	/** Returns true when {@code GamlWorld.executeOn} may dispatch compiled world reflexes directly. */
	public static boolean canExecWorldCompiled(final IScope scope, final IObject self) {
		return self != null && !(self instanceof IAgent a && a.dead()) && !scope.interrupted()
				&& !GAMA.isBenchmarking() && !scope.isTracing();
	}

	/**
	 * Direct compiled dispatch for a {@code world} reflex inside {@code GamlWorld.executeOn}, bypassing
	 * {@code execFallback}, {@code ExecutionScope.executeInCurrentContext}, and {@code ReflexStatement.executeOn}
	 * for both frameless and framed world reflexes.
	 */
	public static Object execWorldReflexCompiled(final IScope scope, final IObject self,
			final ICompiledExpression compiledWhen, final IExpression<?> whenExpr, final ICompiledStatement cs,
			final IStatement reflex, final boolean needsFrame) {
		if (self == null || (self instanceof IAgent a && a.dead()) || scope.interrupted())
			return IScope.EXECUTION_FAILED;
		if (whenExpr != null) {
			scope.setCurrentSymbol(reflex);
			try {
				final boolean active = compiledWhen != null ? compiledWhen.evalBool(scope, self)
						: toBool(scope, whenExpr.value(scope));
				if (!active) return null;
			} catch (final GamaRuntimeException e) {
				e.addContext(reflex);
				GAMA.reportAndThrowIfNeeded(scope, e, true);
				return IScope.EXECUTION_FAILED;
			} finally {
				scope.setCurrentSymbol(null);
			}
		}
		if (needsFrame) {
			scope.push(reflex);
			try {
				return cs.execute(scope, self);
			} catch (final GamaRuntimeException e) {
				e.addContext(reflex);
				GAMA.reportAndThrowIfNeeded(scope, e, true);
				return IScope.EXECUTION_FAILED;
			} finally {
				scope.getAndClearReturnStatus();
				scope.pop(reflex);
			}
		}
		scope.setCurrentSymbol(reflex);
		try {
			return cs.execute(scope, self);
		} catch (final GamaRuntimeException e) {
			e.addContext(reflex);
			GAMA.reportAndThrowIfNeeded(scope, e, true);
			return IScope.EXECUTION_FAILED;
		} finally {
			scope.setCurrentSymbol(null);
			scope.getAndClearReturnStatus();
		}
	}

	// -------------------------------------------------------------------------
	// Stage 6B: Fused whole-species FSM stepping helpers
	// -------------------------------------------------------------------------

	public static String fsmGetCurrentState(final IScope scope, final IAgent agent) {
		final Object s = agent.getAttribute(scope, IKeyword.CURRENT_STATE);
		return s instanceof String str ? str : null;
	}

	public static boolean fsmIsEnter(final IScope scope, final IAgent agent) {
		return agent.getBool(scope, IKeyword.STATE_ENTERED);
	}

	public static void fsmClearEnter(final IScope scope, final IAgent agent) {
		agent.setBool(scope, IKeyword.STATE_ENTERED, false);
	}

	public static void fsmSetNextState(final IScope scope, final IAgent agent, final String nextState,
			final boolean notifyListeners) {
		if (agent == null || agent.dead() || nextState == null) return;
		if (notifyListeners) {
			setAttributeAsCurrent(scope, agent, IKeyword.STATE, nextState);
			return;
		}
		final Object cur = agent.getAttribute(scope, IKeyword.CURRENT_STATE);
		if (nextState.equals(cur)) return;
		agent.setBool(scope, IKeyword.STATE_ENTERED, true);
		agent.setAttribute(scope, IKeyword.CURRENT_STATE, nextState);
	}

	// -------------------------------------------------------------------------
	// Stage 4C: Compiled try/catch & switch/match helpers
	// -------------------------------------------------------------------------

	public static void enterCatch(final IScope scope, final Throwable ex) {
		scope.setCurrentError(GamaRuntimeException.create(ex, scope));
		scope.disableTryMode();
	}

	/** Matches {@code MatchStatement.SimpleMatch.matches}. */
	public static boolean matchEquals(final Object matchVal, final Object switchVal) {
		return matchVal == null ? switchVal == null : matchVal.equals(switchVal);
	}

	// -------------------------------------------------------------------------
	// Stage 5A: Zero-allocation container indexing & length/empty fast paths
	// -------------------------------------------------------------------------

	/** Direct {@code list[idx]} avoiding temporary {@code [idx]} list allocation and Integer boxing. */
	@SuppressWarnings ({ "unchecked", "rawtypes" })
	public static Object listAtInt(final IScope scope, final Object obj, final int idx) {
		// Concrete GamaList fast path first: avoids secondary-supertype IList interface check and megamorphic
		// dispatch inside tight SoA grid stepBatch loops; compareUnsigned folds with ArrayList.get's checkIndex.
		if (obj instanceof gama.api.types.list.GamaList<?> gl) {
			if (Integer.compareUnsigned(idx, gl.size()) < 0) return gl.get(idx);
			return gl.get(scope, idx);
		}
		if (obj instanceof IList<?> list) {
			if (Integer.compareUnsigned(idx, list.size()) < 0) return list.get(idx);
			return list.get(scope, idx);
		}
		if (obj instanceof IContainer.ToGet tg)
			return tg.getFromIndicesList(scope, GamaListFactory.wrap(Types.INT, idx));
		throw GamaRuntimeException.error("" + obj + " cannot be accessed using [" + idx + "]", scope);
	}

	/** Unboxed {@code list<int>[idx]} fast path reading directly from {@link GamaIntList#getInt(int)}. */
	public static int listAtIntPrimitive(final IScope scope, final Object obj, final int idx) {
		if (obj instanceof gama.api.types.list.GamaIntList il && il.isPrimitive() && idx >= 0 && idx < il.size())
			return il.getInt(idx);
		return toInt(scope, listAtInt(scope, obj, idx));
	}

	/** Unboxed {@code list<float>[idx]} fast path reading directly from {@link GamaFloatList#getDouble(int)}. */
	public static double listAtDoublePrimitive(final IScope scope, final Object obj, final int idx) {
		if (obj instanceof gama.api.types.list.GamaFloatList fl && fl.isPrimitive() && idx >= 0 && idx < fl.size())
			return fl.getDouble(idx);
		if (obj instanceof gama.api.types.list.GamaIntList il && il.isPrimitive() && idx >= 0 && idx < il.size())
			return il.getInt(idx);
		return toDouble(scope, listAtInt(scope, obj, idx));
	}

	/** Unboxed {@code first(list<float>)} / {@code last(list<float>)} / {@code min} / {@code max} / {@code copy_between}. */
	public static double listFirstDouble(final IScope scope, final Object obj) {
		if (obj instanceof gama.api.types.list.GamaFloatList fl && fl.isPrimitive())
			return fl.isEmpty() ? 0.0 : fl.getDouble(0);
		if (obj instanceof gama.api.types.list.GamaIntList il && il.isPrimitive())
			return il.isEmpty() ? 0.0 : il.getInt(0);
		if (obj instanceof IContainer<?, ?> c) return toDouble(scope, c.firstValue(scope));
		throw GamaRuntimeException.error("first cannot be applied to " + obj, scope);
	}

	public static double listLastDouble(final IScope scope, final Object obj) {
		if (obj instanceof gama.api.types.list.GamaFloatList fl && fl.isPrimitive())
			return fl.isEmpty() ? 0.0 : fl.getDouble(fl.size() - 1);
		if (obj instanceof gama.api.types.list.GamaIntList il && il.isPrimitive())
			return il.isEmpty() ? 0.0 : il.getInt(il.size() - 1);
		if (obj instanceof IContainer<?, ?> c) return toDouble(scope, c.lastValue(scope));
		throw GamaRuntimeException.error("last cannot be applied to " + obj, scope);
	}

	public static int listFirstInt(final IScope scope, final Object obj) {
		if (obj instanceof gama.api.types.list.GamaIntList il && il.isPrimitive())
			return il.isEmpty() ? 0 : il.getInt(0);
		if (obj instanceof IContainer<?, ?> c) return toInt(scope, c.firstValue(scope));
		throw GamaRuntimeException.error("first cannot be applied to " + obj, scope);
	}

	public static int listLastInt(final IScope scope, final Object obj) {
		if (obj instanceof gama.api.types.list.GamaIntList il && il.isPrimitive())
			return il.isEmpty() ? 0 : il.getInt(il.size() - 1);
		if (obj instanceof IContainer<?, ?> c) return toInt(scope, c.lastValue(scope));
		throw GamaRuntimeException.error("last cannot be applied to " + obj, scope);
	}

	public static double listMinDouble(final IScope scope, final Object obj) {
		if (obj == null) throw GamaRuntimeException.error("Error: nil value detected", scope);
		if (obj instanceof gama.api.types.list.GamaFloatList fl && fl.isPrimitive())
			return fl.isEmpty() ? 0.0 : fl.minDouble();
		if (obj instanceof gama.api.types.list.GamaIntList il && il.isPrimitive())
			return il.isEmpty() ? 0.0 : il.minInt();
		double m = Double.POSITIVE_INFINITY;
		boolean any = false;
		if (obj instanceof List<?> list && list instanceof RandomAccess) {
			for (int i = 0, n = list.size(); i < n; i++) {
				final Object v = list.get(i);
				if (v == null) { continue; }
				final double d = v instanceof Number num ? num.doubleValue() : toDouble(scope, v);
				if (!any || Double.compare(d, m) < 0) { m = d; any = true; }
			}
		} else {
			for (final Object v : toIterable(scope, obj)) {
				if (v == null) { continue; }
				final double d = v instanceof Number num ? num.doubleValue() : toDouble(scope, v);
				if (!any || Double.compare(d, m) < 0) { m = d; any = true; }
			}
		}
		return any ? m : 0.0;
	}

	public static double listMaxDouble(final IScope scope, final Object obj) {
		if (obj == null) throw GamaRuntimeException.error("Error: nil value detected", scope);
		if (obj instanceof gama.api.types.list.GamaFloatList fl && fl.isPrimitive())
			return fl.isEmpty() ? 0.0 : fl.maxDouble();
		if (obj instanceof gama.api.types.list.GamaIntList il && il.isPrimitive())
			return il.isEmpty() ? 0.0 : il.maxInt();
		double m = Double.NEGATIVE_INFINITY;
		boolean any = false;
		if (obj instanceof List<?> list && list instanceof RandomAccess) {
			for (int i = 0, n = list.size(); i < n; i++) {
				final Object v = list.get(i);
				if (v == null) { continue; }
				final double d = v instanceof Number num ? num.doubleValue() : toDouble(scope, v);
				if (!any || Double.compare(d, m) > 0) { m = d; any = true; }
			}
		} else {
			for (final Object v : toIterable(scope, obj)) {
				if (v == null) { continue; }
				final double d = v instanceof Number num ? num.doubleValue() : toDouble(scope, v);
				if (!any || Double.compare(d, m) > 0) { m = d; any = true; }
			}
		}
		return any ? m : 0.0;
	}

	public static int listMinInt(final IScope scope, final Object obj) {
		if (obj == null) throw GamaRuntimeException.error("Error: nil value detected", scope);
		if (obj instanceof gama.api.types.list.GamaIntList il && il.isPrimitive())
			return il.isEmpty() ? 0 : il.minInt();
		int m = Integer.MAX_VALUE;
		boolean any = false;
		if (obj instanceof List<?> list && list instanceof RandomAccess) {
			for (int i = 0, n = list.size(); i < n; i++) {
				final Object v = list.get(i);
				if (v == null) { continue; }
				final int d = v instanceof Number num ? num.intValue() : toInt(scope, v);
				if (!any || d < m) { m = d; any = true; }
			}
		} else {
			for (final Object v : toIterable(scope, obj)) {
				if (v == null) { continue; }
				final int d = v instanceof Number num ? num.intValue() : toInt(scope, v);
				if (!any || d < m) { m = d; any = true; }
			}
		}
		return any ? m : 0;
	}

	public static int listMaxInt(final IScope scope, final Object obj) {
		if (obj == null) throw GamaRuntimeException.error("Error: nil value detected", scope);
		if (obj instanceof gama.api.types.list.GamaIntList il && il.isPrimitive())
			return il.isEmpty() ? 0 : il.maxInt();
		int m = Integer.MIN_VALUE;
		boolean any = false;
		if (obj instanceof List<?> list && list instanceof RandomAccess) {
			for (int i = 0, n = list.size(); i < n; i++) {
				final Object v = list.get(i);
				if (v == null) { continue; }
				final int d = v instanceof Number num ? num.intValue() : toInt(scope, v);
				if (!any || d > m) { m = d; any = true; }
			}
		} else {
			for (final Object v : toIterable(scope, obj)) {
				if (v == null) { continue; }
				final int d = v instanceof Number num ? num.intValue() : toInt(scope, v);
				if (!any || d > m) { m = d; any = true; }
			}
		}
		return any ? m : 0;
	}

	@SuppressWarnings ({ "rawtypes", "unchecked" })
	public static IList listCopyBetween(final IScope scope, final Object obj, final int begin, final int end) {
		if (obj == null) throw GamaRuntimeException.error("Error: nil value detected", scope);
		if (obj instanceof gama.api.types.list.GamaFloatList fl && fl.isPrimitive()) return fl.copyBetween(begin, end);
		if (obj instanceof gama.api.types.list.GamaIntList il && il.isPrimitive()) return il.copyBetween(begin, end);
		final IList l = obj instanceof IList list ? list : GamaListFactory.castToList(scope, obj);
		final int b = begin < 0 ? 0 : begin;
		final int sz = l.size();
		final int e = end > sz ? sz : end;
		final IList res = GamaListFactory.create(l.getGamlType().getContentType(), b < e ? e - b : 0);
		if (b < e) { res.addAll(l.subList(b, e)); }
		return res;
	}

	/** Unboxed {@code list<float> << val} avoiding {@link Double} boxing when target is a primitive {@link GamaFloatList}. */
	public static Object listAppendDouble(final IScope scope, final Object cont, final double val,
			final gama.api.gaml.statements.AbstractContainerStatement acs) {
		if (cont instanceof gama.api.types.list.GamaFloatList fl && fl.isPrimitive()) {
			fl.addDouble(val);
			return fl;
		}
		return acs.applyEvaluated(scope, cont, null, Double.valueOf(val));
	}

	/** Unboxed {@code list<int> << val} avoiding {@link Integer} boxing when target is a primitive {@link GamaIntList}. */
	public static Object listAppendInt(final IScope scope, final Object cont, final int val,
			final gama.api.gaml.statements.AbstractContainerStatement acs) {
		if (cont instanceof gama.api.types.list.GamaIntList il && il.isPrimitive()) {
			il.addInt(val);
			return il;
		}
		return acs.applyEvaluated(scope, cont, null, Integer.valueOf(val));
	}

	/** Unboxed {@code list<float>[idx] <- val} avoiding index &amp; value boxing on in-bounds primitive {@link GamaFloatList}. */
	public static Object listPutDouble(final IScope scope, final Object cont, final int idx, final double val,
			final gama.api.gaml.statements.AbstractContainerStatement acs) {
		if (cont instanceof gama.api.types.list.GamaFloatList fl && fl.isPrimitive() && idx >= 0 && idx < fl.size()) {
			fl.setDouble(idx, val);
			return fl;
		}
		return acs.applyEvaluated(scope, cont, Integer.valueOf(idx), Double.valueOf(val));
	}

	/** Unboxed {@code list<int>[idx] <- val} avoiding index &amp; value boxing on in-bounds primitive {@link GamaIntList}. */
	public static Object listPutInt(final IScope scope, final Object cont, final int idx, final int val,
			final gama.api.gaml.statements.AbstractContainerStatement acs) {
		if (cont instanceof gama.api.types.list.GamaIntList il && il.isPrimitive() && idx >= 0 && idx < il.size()) {
			il.setInt(idx, val);
			return il;
		}
		return acs.applyEvaluated(scope, cont, Integer.valueOf(idx), Integer.valueOf(val));
	}

	/** Throws the exact GAML error for 3-arg {@code reduce} on an empty container. */
	public static GamaRuntimeException reduceEmptyError(final IScope scope) {
		return GamaRuntimeException.error("reduce cannot reduce an empty container without an initial value", scope);
	}

	/** Direct {@code map[key]} avoiding temporary {@code [key]} list allocation and empty-map hashing. */
	@SuppressWarnings ({ "unchecked", "rawtypes" })
	public static Object mapAt(final IScope scope, final Object obj, final Object key) {
		if (obj instanceof gama.api.types.map.GamaMap gm) return gm.isEmpty() ? null : gm.get(key);
		if (obj instanceof IMap map) return map.isEmpty() ? null : map.get(scope, key);
		if (obj instanceof IContainer.ToGet tg)
			return tg.getFromIndicesList(scope, GamaListFactory.wrap(Types.NO_TYPE, key));
		throw GamaRuntimeException.error("" + obj + " cannot be accessed using [" + key + "]", scope);
	}

	/** Unboxed {@code map<K, float>[key]} fast path for numeric expressions (missing/nil key yields 0.0). */
	@SuppressWarnings ({ "unchecked", "rawtypes" })
	public static double mapAtDouble(final IScope scope, final Object obj, final Object key) {
		if (obj instanceof gama.api.types.map.GamaMap gm)
			return gm.getDouble(scope, key, key == null ? 0 : key.hashCode());
		return mapAtDoubleFallback(scope, obj, key);
	}

	/**
	 * Unboxed {@code map<K, float>[key]} fast path taking a precomputed (compile-time constant or loop-hoisted) key
	 * hash code so hot loops skip repeated {@code Object.hashCode()} and miss-path key dereferences.
	 */
	@SuppressWarnings ({ "unchecked", "rawtypes" })
	public static double mapAtDoubleHash(final IScope scope, final Object obj, final Object key, final int keyHash) {
		if (obj instanceof gama.api.types.map.GamaMap gm) return gm.getDouble(scope, key, keyHash);
		return mapAtDoubleFallback(scope, obj, key);
	}

	@SuppressWarnings ({ "unchecked", "rawtypes" })
	private static double mapAtDoubleFallback(final IScope scope, final Object obj, final Object key) {
		final Object v;
		if (obj instanceof IMap map) {
			if (map.isEmpty()) return 0.0;
			v = map.get(scope, key);
		} else {
			v = mapAt(scope, obj, key);
		}
		if (v == null) return 0.0;
		return v instanceof Double d ? d : v instanceof Integer i ? i : toDouble(scope, v);
	}

	/** Unboxed {@code map<K, int>[key]} fast path for numeric expressions (missing/nil key yields 0). */
	@SuppressWarnings ({ "unchecked", "rawtypes" })
	public static int mapAtInt(final IScope scope, final Object obj, final Object key) {
		if (obj instanceof gama.api.types.map.GamaMap gm)
			return gm.getInt(scope, key, key == null ? 0 : key.hashCode());
		return mapAtIntFallback(scope, obj, key);
	}

	/** Unboxed {@code map<K, int>[key]} fast path taking a precomputed (constant or loop-hoisted) key hash code. */
	@SuppressWarnings ({ "unchecked", "rawtypes" })
	public static int mapAtIntHash(final IScope scope, final Object obj, final Object key, final int keyHash) {
		if (obj instanceof gama.api.types.map.GamaMap gm) return gm.getInt(scope, key, keyHash);
		return mapAtIntFallback(scope, obj, key);
	}

	@SuppressWarnings ({ "unchecked", "rawtypes" })
	private static int mapAtIntFallback(final IScope scope, final Object obj, final Object key) {
		final Object v;
		if (obj instanceof IMap map) {
			if (map.isEmpty()) return 0;
			v = map.get(scope, key);
		} else {
			v = mapAt(scope, obj, key);
		}
		if (v == null) return 0;
		return v instanceof Integer i ? i : toInt(scope, v);
	}

	/** Direct {@code matrix[col, row]} avoiding temporary {@code [col, row]} list and point allocations. */
	@SuppressWarnings ({ "unchecked", "rawtypes" })
	public static Object matrixAtInt(final IScope scope, final Object obj, final int col, final int row) {
		if (obj instanceof IMatrix mat) {
			if (col >= 0 && col < mat.getCols(scope) && row >= 0 && row < mat.getRows(scope))
				return mat.get(scope, col, row);
			return mat.getFromIndicesList(scope, GamaListFactory.wrap(Types.INT, col, row));
		}
		if (obj instanceof IContainer.ToGet tg)
			return tg.getFromIndicesList(scope, GamaListFactory.wrap(Types.INT, col, row));
		throw GamaRuntimeException.error("" + obj + " cannot be accessed using [" + col + ", " + row + "]", scope);
	}

	public static int containerLength(final IScope scope, final Object obj) {
		if (obj == null) return 0;
		if (obj instanceof IList<?> l) return l.size();
		if (obj instanceof IMap<?, ?> m) return m.size();
		if (obj instanceof IContainer<?, ?> c) return c.length(scope);
		return 0;
	}

	public static boolean containerEmpty(final IScope scope, final Object obj) {
		if (obj == null) return true;
		if (obj instanceof IList<?> l) return l.isEmpty();
		if (obj instanceof IMap<?, ?> m) return m.isEmpty();
		if (obj instanceof IContainer<?, ?> c) return c.isEmpty(scope);
		return true;
	}

	public static int stringLength(final Object obj) {
		if (!(obj instanceof String s)) return 0;
		return s.codePointCount(0, s.length());
	}

	public static boolean stringEmpty(final Object obj) {
		return obj instanceof String s && s.isEmpty();
	}

	// -------------------------------------------------------------------------
	// Stage 5D: Direct primitive/skill Java action invocation (zero Arguments/Invocation)
	// -------------------------------------------------------------------------

	/**
	 * Directly invokes a monomorphic self primitive/skill Java action (e.g. {@code do wander}, {@code do goto},
	 * {@code do move}, {@code do die}) with already-evaluated arguments, skipping {@code DoStatement},
	 * {@code ActionCallOperator}, {@code Arguments}, and {@code Invocation} allocations while keeping caller locals in
	 * JVM registers.
	 */
	public static Object invokePrimitiveSelf(final IScope scope, final IObject self, final IClass expectedSpecies,
			final PrimitiveStatement prim, final String actionName, final String[] argNames, final Object[] argValues) {
		if (!canDirectSelfCall(self, expectedSpecies))
			return invokeActionFallback(scope, self, actionName, argNames, argValues);
		final IGamaHelper helper = prim.getHelper();
		if (helper == null) return invokeActionFallback(scope, self, actionName, argNames, argValues);
		final ISkill skill = prim.getSkill();
		final IVarAndActionSupport receiver = skill == null ? self : skill;
		final int n = argNames == null ? 0 : argNames.length;
		if (n == 0 && prim.hasNoFormalArgs()) {
			scope.setCurrentSymbol(prim);
			try {
				return helper.run(scope, scope.getAgent(), receiver);
			} finally {
				scope.setCurrentSymbol(null);
			}
		}
		if (prim.hasDeducedSignature()) {
			scope.setCurrentSymbol(prim);
			try {
				return helper.run(scope, scope.getAgent(), receiver, prim.valuesInFormalOrder(argNames, argValues));
			} finally {
				scope.setCurrentSymbol(null);
			}
		}
		scope.push(prim);
		try {
			for (int i = 0; i < n; i++) { scope.addVarWithValue(argNames[i], argValues[i]); }
			// Hand the evaluated values to the helper in formal-argument order (call-site order may differ for
			// named or omitted optional arguments); old-style helpers ignore them.
			return helper.run(scope, scope.getAgent(), receiver, prim.valuesInFormalOrder(argNames, argValues));
		} finally {
			scope.pop(prim);
		}
	}

	/**
	 * Zero-frame fast path for signature-deduced self primitives: {@code formalValues} is already allocated in
	 * declaration order by compiled bytecode, so no {@code scope.push(prim)}, no {@code addVarWithValue}, and no
	 * {@code valuesInFormalOrder} reordering occurs on the monomorphic path.
	 */
	public static Object invokeTypedPrimitiveSelf(final IScope scope, final IObject self, final IClass expectedSpecies,
			final PrimitiveStatement prim, final String actionName, final String[] argNames,
			final int[] formalIndexMap, final Object[] formalValues) {
		if (!canDirectSelfCall(self, expectedSpecies))
			return invokeActionFallback(scope, self, actionName, argNames,
					reorderToCallSite(formalIndexMap, formalValues));
		final IGamaHelper helper = prim.getHelper();
		if (helper == null)
			return invokeActionFallback(scope, self, actionName, argNames,
					reorderToCallSite(formalIndexMap, formalValues));
		final ISkill skill = prim.getSkill();
		final IVarAndActionSupport receiver = skill == null ? self : skill;
		scope.setCurrentSymbol(prim);
		try {
			return helper.run(scope, scope.getAgent(), receiver,
					formalValues == null ? IGamaHelper.EMPTY_VALUES : formalValues);
		} finally {
			scope.setCurrentSymbol(null);
		}
	}

	/**
	 * Directly invokes a monomorphic remote primitive/skill Java action with already-evaluated arguments.
	 */
	public static Object invokePrimitiveRemote(final IScope scope, final Object targetObj, final IClass expectedSpecies,
			final PrimitiveStatement prim, final String actionName, final String[] argNames, final Object[] argValues) {
		if (!canDirectRemoteCall(scope, targetObj, expectedSpecies))
			return invokeActionFallback(scope, targetObj, actionName, argNames, argValues);
		final IGamaHelper helper = prim.getHelper();
		if (helper == null) return invokeActionFallback(scope, targetObj, actionName, argNames, argValues);
		final IObject target = (IObject) targetObj;
		final ISkill skill = prim.getSkill();
		final IVarAndActionSupport receiver = skill == null ? target : skill;
		final int n = argNames == null ? 0 : argNames.length;
		final boolean pushedTarget = scope.push(target);
		try {
			if (n == 0 && prim.hasNoFormalArgs()) {
				scope.setCurrentSymbol(prim);
				try {
					return helper.run(scope, scope.getAgent(), receiver);
				} finally {
					scope.setCurrentSymbol(null);
				}
			}
			if (prim.hasDeducedSignature()) {
				scope.setCurrentSymbol(prim);
				try {
					return helper.run(scope, scope.getAgent(), receiver, prim.valuesInFormalOrder(argNames, argValues));
				} finally {
					scope.setCurrentSymbol(null);
				}
			}
			scope.push(prim);
			try {
				for (int i = 0; i < n; i++) { scope.addVarWithValue(argNames[i], argValues[i]); }
				// Hand the evaluated values to the helper in formal-argument order (call-site order may differ for
				// named or omitted optional arguments); old-style helpers ignore them.
				return helper.run(scope, scope.getAgent(), receiver, prim.valuesInFormalOrder(argNames, argValues));
			} finally {
				scope.pop(prim);
			}
		} finally {
			if (pushedTarget) { scope.pop(target); }
		}
	}

	/** Zero-frame fast path for signature-deduced remote primitives (args already in formal declaration order). */
	public static Object invokeTypedPrimitiveRemote(final IScope scope, final Object targetObj,
			final IClass expectedSpecies, final PrimitiveStatement prim, final String actionName,
			final String[] argNames, final int[] formalIndexMap, final Object[] formalValues) {
		if (!canDirectRemoteCall(scope, targetObj, expectedSpecies))
			return invokeActionFallback(scope, targetObj, actionName, argNames,
					reorderToCallSite(formalIndexMap, formalValues));
		final IGamaHelper helper = prim.getHelper();
		if (helper == null)
			return invokeActionFallback(scope, targetObj, actionName, argNames,
					reorderToCallSite(formalIndexMap, formalValues));
		final IObject target = (IObject) targetObj;
		final ISkill skill = prim.getSkill();
		final IVarAndActionSupport receiver = skill == null ? target : skill;
		final boolean pushedTarget = scope.push(target);
		try {
			scope.setCurrentSymbol(prim);
			try {
				return helper.run(scope, scope.getAgent(), receiver,
						formalValues == null ? IGamaHelper.EMPTY_VALUES : formalValues);
			} finally {
				scope.setCurrentSymbol(null);
			}
		} finally {
			if (pushedTarget) { scope.pop(target); }
		}
	}

	/** Cold-path inverse scatter from formal-parameter order back to call-site order for polymorphic fallbacks. */
	private static Object[] reorderToCallSite(final int[] formalIndexMap, final Object[] formalValues) {
		if (formalIndexMap == null || formalIndexMap.length == 0 || formalValues == null) return null;
		final Object[] callOrder = new Object[formalIndexMap.length];
		for (int i = 0; i < formalIndexMap.length; i++) {
			callOrder[i] = formalValues[formalIndexMap[i]];
		}
		return callOrder;
	}

	// -------------------------------------------------------------------------
	// Roadmap #11: SoA Grid stepping & SIMD vector kernel runtime helpers
	// -------------------------------------------------------------------------

	/**
	 * Validates that {@code agents[0..count-1]} is the dense living array of a grid population backed by a compatible
	 * {@link IGridColumnStorage} (or empty-layout non-hex grid) with no dead cells. Returns the owning {@link IGrid} on
	 * match, or {@code null} to delegate cleanly to the standard per-agent compiled step.
	 */
	public static IGrid resolveSoaGrid(final IScope scope, final ISpecies species, final IShape[] agents,
			final int count, final boolean requireNonHex) {
		if (scope == null || species == null || agents == null || count <= 0) return null;
		final IPopulation<? extends IAgent> pop = species.getPopulation(scope);
		if (!(pop instanceof IPopulation.Grid gp)) return null;
		if (agents != gp.toLivingAgentsArray() || count != agents.length) return null;
		final IGrid grid = gp.getGrid();
		if (grid == null || grid.length(scope) != count) return null;
		if (requireNonHex && grid.isHexagon()) return null;
		final AttributeLayout layout = species.getAttributeLayout();
		final IGridColumnStorage soa = grid.getColumnStorage();
		if (layout != null && !layout.isEmpty()) {
			if (soa == null || soa.size() != count || soa.getLayout() != layout || soa.hasDeadCells()) return null;
		} else if (soa != null && soa.hasDeadCells()) {
			return null;
		}
		return grid;
	}

	/** Creates a 2D point directly from unboxed doubles without boxing or {@code IExpression.value} dispatch. */
	public static IPoint createPoint2(final double x, final double y) {
		return GamaPointFactory.create(x, y);
	}

	/** Creates a 3D point directly from unboxed doubles without boxing or {@code IExpression.value} dispatch. */
	public static IPoint createPoint3(final double x, final double y, final double z) {
		return GamaPointFactory.create(x, y, z);
	}

	/** Adds two points directly without {@code guardWithCatch} / {@code MethodHandle} dispatch. */
	public static IPoint pointPlus(final IScope scope, final Object a, final Object b) {
		if (a instanceof IPoint p1 && b instanceof IPoint p2)
			return GamaPointFactory.create(p1.getX() + p2.getX(), p1.getY() + p2.getY(), p1.getZ() + p2.getZ());
		final IPoint p1 = GamaPointFactory.castToPoint(scope, a);
		final IPoint p2 = GamaPointFactory.castToPoint(scope, b);
		if (p1 == null || p2 == null) throw GamaRuntimeException.error("nil value detected", scope);
		return GamaPointFactory.create(p1.getX() + p2.getX(), p1.getY() + p2.getY(), p1.getZ() + p2.getZ());
	}

	/** Subtracts two points directly without {@code guardWithCatch} / {@code MethodHandle} dispatch. */
	public static IPoint pointMinus(final IScope scope, final Object a, final Object b) {
		if (a instanceof IPoint p1 && b instanceof IPoint p2)
			return GamaPointFactory.create(p1.getX() - p2.getX(), p1.getY() - p2.getY(), p1.getZ() - p2.getZ());
		final IPoint p1 = GamaPointFactory.castToPoint(scope, a);
		final IPoint p2 = GamaPointFactory.castToPoint(scope, b);
		if (p1 == null || p2 == null) throw GamaRuntimeException.error("nil value detected", scope);
		return GamaPointFactory.create(p1.getX() - p2.getX(), p1.getY() - p2.getY(), p1.getZ() - p2.getZ());
	}

	/** Adds an inline {@code {dx, dy, dz}} offset to a point without allocating the intermediate offset point. */
	public static IPoint pointPlus3(final IScope scope, final Object a, final double dx, final double dy,
			final double dz) {
		if (a instanceof IPoint p1) return GamaPointFactory.create(p1.getX() + dx, p1.getY() + dy, p1.getZ() + dz);
		final IPoint p1 = GamaPointFactory.castToPoint(scope, a);
		if (p1 == null) throw GamaRuntimeException.error("nil value detected", scope);
		return GamaPointFactory.create(p1.getX() + dx, p1.getY() + dy, p1.getZ() + dz);
	}

	/** Subtracts an inline {@code {dx, dy, dz}} offset from a point without allocating the intermediate offset point. */
	public static IPoint pointMinus3(final IScope scope, final Object a, final double dx, final double dy,
			final double dz) {
		if (a instanceof IPoint p1) return GamaPointFactory.create(p1.getX() - dx, p1.getY() - dy, p1.getZ() - dz);
		final IPoint p1 = GamaPointFactory.castToPoint(scope, a);
		if (p1 == null) throw GamaRuntimeException.error("nil value detected", scope);
		return GamaPointFactory.create(p1.getX() - dx, p1.getY() - dy, p1.getZ() - dz);
	}

	/**
	 * Resolves the SoA {@link IGrid} for a contiguous slice {@code [begin, end)} of the full living-agents array so
	 * parallel grid stepping can execute zero-push SoA scalar loops on disjoint index ranges.
	 */
	public static IGrid resolveSoaGridRange(final IScope scope, final ISpecies species, final IShape[] agents,
			final int begin, final int end, final boolean requireNonHex) {
		if (agents == null || begin < 0 || end <= begin || end > agents.length) return null;
		return resolveSoaGrid(scope, species, agents, agents.length, requireNonHex);
	}

	/** Executes a SIMD {@link GridVectorKernel} over {@code grid}/{@code soa}; returns false to fall back to scalar. */
	public static boolean execVectorKernel(final GridVectorKernel kernel, final IScope scope, final IGrid grid,
			final IGridColumnStorage soa, final int count) {
		return kernel != null && kernel.execute(scope, grid, soa, count);
	}

	/** Converts a GAML color expression result to its packed ARGB {@code int} for direct grid pixel writes. */
	public static int colorToRgb(final IScope scope, final Object val) {
		if (val instanceof IColor c) return c.getRGB();
		final IColor c = GamaColorFactory.castToColor(scope, val);
		return c == null ? 0 : c.getRGB();
	}

	/** Converts a packed ARGB grid pixel {@code int} back to a cached {@link IColor}. */
	public static IColor rgbToColor(final int argb) {
		return GamaColorFactory.get(argb);
	}

	/** Cold fallback for reading an uninitialized SoA slot on cell {@code agents[index]} (handles push/pop safely). */
	public static Object readSoaFallback(final IScope scope, final IShape[] agents, final int index,
			final IExpression<?> fallback) {
		final IAgent ag = (IAgent) agents[index];
		final boolean pushed = scope.push(ag);
		try {
			return fallback.evaluateInterpreted(scope);
		} finally {
			if (pushed) { scope.pop(ag); }
		}
	}

	// -------------------------------------------------------------------------
	// Chained string concatenation helpers
	// -------------------------------------------------------------------------

	/**
	 * Creates a pre-sized {@link StringBuilder} seeded with the left-most operand of a flattened GAML {@code +}
	 * string concatenation chain, preserving exact {@link gama.gaml.operators.Strings#opPlus} semantics (including
	 * {@code null} becoming {@code "null"}).
	 */
	public static StringBuilder newStringBuilder(final IScope scope, final Object first, final int extraHint) {
		final String s = first instanceof String str ? str : Cast.asString(scope, first);
		final int baseLen = s == null ? 4 : s.length();
		final StringBuilder sb = new StringBuilder(baseLen + extraHint);
		sb.append(s);
		return sb;
	}

	/**
	 * Appends a GAML value to a {@link StringBuilder} using exact {@link gama.gaml.operators.Strings#opPlus}
	 * conversion semantics.
	 */
	public static StringBuilder appendGamlString(final StringBuilder sb, final IScope scope, final Object val) {
		if (val instanceof String s) return sb.append(s);
		return sb.append(Cast.asString(scope, val));
	}

	// -------------------------------------------------------------------------
	// Stage 6A: Compiled lazy iterator body proxy
	// -------------------------------------------------------------------------

	/**
	 * Lightweight {@link IExpression} proxy delegating metadata/type to an original iterator body expression while
	 * executing its {@link ICompiledExpression} bytecode directly on every {@link #value(IScope)} call. Allows ALL
	 * GAML and plugin iterator operators (e.g. {@code sort_by}, {@code group_by}, {@code index_by}, {@code as_map},
	 * {@code accumulate}) to evaluate their per-element closure in compiled bytecode automatically.
	 */
	public static final class CompiledBodyExpression implements IExpression<Object> {
		private final IExpression<?> delegate;
		private final ICompiledExpression compiled;

		public CompiledBodyExpression(final IExpression<?> delegate, final ICompiledExpression compiled) {
			this.delegate = delegate;
			this.compiled = compiled;
		}

		@Override
		public Object value(final IScope scope) throws GamaRuntimeException {
			if (scope != null && !GAMA.isBenchmarking()) return compiled.eval(scope, scope.getCurrentObjectOrAgent());
			return delegate.evaluateInterpreted(scope);
		}

		@Override
		public Object evaluateInterpreted(final IScope scope) {
			return delegate.evaluateInterpreted(scope);
		}

		@Override
		public boolean isConst() { return delegate.isConst(); }

		@Override
		public Object getConstValue() { return delegate.getConstValue(); }

		@Override
		public String literalValue() { return delegate.literalValue(); }

		@Override
		public String getName() { return delegate.getName(); }

		@Override
		public IType<?> getGamlType() { return delegate.getGamlType(); }

		@Override
		public IType<?> getDenotedType() { return delegate.getDenotedType(); }

		@Override
		public String serializeToGaml(final boolean includingBuiltIn) {
			return delegate.serializeToGaml(includingBuiltIn);
		}

		@Override
		public boolean findAny(final java.util.function.Predicate<IExpression<?>> predicate) {
			return delegate.findAny(predicate);
		}
	}
}
