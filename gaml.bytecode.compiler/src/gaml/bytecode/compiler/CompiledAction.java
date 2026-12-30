/*******************************************************************************************************
 *
 * CompiledAction.java, in gaml.bytecode.compiler, is part of the source code of the GAMA modeling and simulation platform
 * (v.2025-03).
 *
 * (c) 2007-2026 UMI 209 UMMISCO IRD/SU & Partners (IRIT, MIAT, ESPACE-DEV, CTU)
 *
 * Visit https://github.com/gama-platform/gama for license information and contacts.
 *
 ********************************************************************************************************/
package gaml.bytecode.compiler;

import java.lang.invoke.MethodHandle;
import java.lang.invoke.MethodType;
import java.util.Arrays;

import gama.api.exceptions.GamaRuntimeException;
import gama.api.gaml.expressions.IExpression;
import gama.api.gaml.statements.ActionStatement;
import gama.api.gaml.types.IType;
import gama.api.kernel.object.IClass;
import gama.api.kernel.object.IObject;
import gama.api.runtime.scope.IScope;

/**
 * Compiled direct-call descriptor for a user-defined GAML {@link ActionStatement}.
 *
 * <p>
 * Holds a hidden-class static/virtual {@link MethodHandle} with exact unboxed JVM parameter and return types
 * ({@code (IScope, IObject, P0, P1, ...) -> R}), enabling GAML-to-GAML action calls to invoke the callee directly via
 * constant-folded {@code MethodHandle.invokeExact} without allocating {@code Arguments}, {@code Invocation}, or
 * {@code ExecutionContext} frames when the callee's parameters do not escape.
 * </p>
 */
public final class CompiledAction {

	/** Sentinel returned by {@link #invokePolymorphic} when the call must fall back to the interpreter. */
	static final Object NOT_HANDLED = new Object();

	private final ActionStatement action;
	private final IClass ownerClass;
	private final MethodHandle handle;
	private final String[] formalNames;
	private final IType<?>[] formalTypes;
	private final BlockAnalyzer.JvmKind[] formalKinds;
	private final IExpression<?>[] formalDefaults;
	private final BlockAnalyzer.JvmKind returnKind;
	private final IType<?> returnType;
	private final boolean needsLocalFrame;
	/** Lazily adapted boxed/spreader handle for zero-Arguments polymorphic subspecies dispatch. */
	private volatile MethodHandle polyHandle;

	CompiledAction(final ActionStatement action, final IClass ownerClass, final MethodHandle handle,
			final String[] formalNames, final IType<?>[] formalTypes, final BlockAnalyzer.JvmKind[] formalKinds,
			final IExpression<?>[] formalDefaults, final BlockAnalyzer.JvmKind returnKind, final IType<?> returnType,
			final boolean needsLocalFrame) {
		this.action = action;
		this.ownerClass = ownerClass;
		this.handle = handle;
		this.formalNames = formalNames;
		this.formalTypes = formalTypes;
		this.formalKinds = formalKinds;
		this.formalDefaults = formalDefaults;
		this.returnKind = returnKind;
		this.returnType = returnType;
		this.needsLocalFrame = needsLocalFrame;
	}

	public ActionStatement action() { return action; }

	public boolean isCurrent() { return action.getDirectCallCache().holds(this); }

	public IClass ownerClass() { return ownerClass; }

	public MethodHandle handle() { return handle; }

	public String[] formalNames() { return formalNames; }

	public IType<?>[] formalTypes() { return formalTypes; }

	BlockAnalyzer.JvmKind[] formalKinds() { return formalKinds; }

	public IExpression<?>[] formalDefaults() { return formalDefaults; }

	BlockAnalyzer.JvmKind returnKind() { return returnKind; }

	public IType<?> returnType() { return returnType; }

	public boolean needsLocalFrame() { return needsLocalFrame; }

	/** Finds the formal parameter index matching {@code argName}, or {@code -1} if absent. */
	public int indexOfFormal(final String argName) {
		if (formalNames == null || argName == null) return -1;
		for (int i = 0; i < formalNames.length; i++) {
			if (argName.equals(formalNames[i])) return i;
		}
		return -1;
	}

	private MethodHandle getPolyHandle() {
		MethodHandle mh = polyHandle;
		if (mh != null) return mh;
		final int k = formalNames == null ? 0 : formalNames.length;
		if (k == 0) {
			mh = handle.asType(MethodType.methodType(Object.class, IScope.class, IObject.class));
		} else if (k == 1) {
			mh = handle.asType(MethodType.methodType(Object.class, IScope.class, IObject.class, Object.class));
		} else if (k == 2) {
			mh = handle.asType(
					MethodType.methodType(Object.class, IScope.class, IObject.class, Object.class, Object.class));
		} else {
			final Class<?>[] pTypes = new Class<?>[k + 2];
			pTypes[0] = IScope.class;
			pTypes[1] = IObject.class;
			Arrays.fill(pTypes, 2, k + 2, Object.class);
			mh = handle.asType(MethodType.methodType(Object.class, pTypes)).asSpreader(Object[].class, k);
		}
		polyHandle = mh;
		return mh;
	}

	private static Object coerceArg(final IScope scope, final Object val, final BlockAnalyzer.JvmKind kind,
			final IType<?> type) {
		return switch (kind) {
			case INT -> Integer.valueOf(BytecodeRuntime.toInt(scope, val));
			case DOUBLE -> Double.valueOf(BytecodeRuntime.toDouble(scope, val));
			case BOOL -> Boolean.valueOf(BytecodeRuntime.toBool(scope, val));
			case REF -> type != null && type.id() != IType.NONE ? BytecodeRuntime.castLocal(scope, type, val) : val;
		};
	}

	private Object defaultArg(final IScope scope, final int index) {
		final IExpression<?> def = formalDefaults == null ? null : formalDefaults[index];
		final BlockAnalyzer.JvmKind kind = formalKinds[index];
		final IType<?> type = formalTypes == null ? null : formalTypes[index];
		if (def != null) return coerceArg(scope, def.value(scope), kind, type);
		return switch (kind) {
			case INT -> Integer.valueOf(0);
			case DOUBLE -> Double.valueOf(0.0d);
			case BOOL -> Boolean.FALSE;
			case REF -> type != null ? type.createDefaultValue(scope) : null;
		};
	}

	/**
	 * Directly invokes this compiled action on a polymorphic target using already-evaluated caller arguments, skipping
	 * {@code Arguments}, {@code Invocation}, and {@code ExecutionScope.executeValue}. Returns {@link #NOT_HANDLED}
	 * only if an unknown argument name was supplied.
	 */
	Object invokePolymorphic(final IScope scope, final IObject target, final String[] argNames,
			final Object[] argValues) {
		final int k = formalNames == null ? 0 : formalNames.length;
		final int n = argNames == null ? 0 : argNames.length;
		if (k > 31) return NOT_HANDLED;

		// Validate and coerce caller-supplied arguments in the caller's scope before pushing the target.
		Object a0 = null;
		Object a1 = null;
		boolean has0 = false;
		boolean has1 = false;
		Object[] formalVals = null;
		int matchedMask = 0;

		if (k == 0) {
			if (n != 0) return NOT_HANDLED;
		} else if (k == 1) {
			if (n > 1) return NOT_HANDLED;
			if (n == 1) {
				if (!formalNames[0].equals(argNames[0])) return NOT_HANDLED;
				a0 = coerceArg(scope, argValues[0], formalKinds[0], formalTypes[0]);
				has0 = true;
			}
		} else if (k == 2) {
			if (n > 2) return NOT_HANDLED;
			for (int i = 0; i < n; i++) {
				final String name = argNames[i];
				if (formalNames[0].equals(name)) {
					a0 = coerceArg(scope, argValues[i], formalKinds[0], formalTypes[0]);
					has0 = true;
				} else if (formalNames[1].equals(name)) {
					a1 = coerceArg(scope, argValues[i], formalKinds[1], formalTypes[1]);
					has1 = true;
				} else {
					return NOT_HANDLED;
				}
			}
		} else {
			formalVals = new Object[k];
			for (int i = 0; i < n; i++) {
				final int idx = indexOfFormal(argNames[i]);
				if (idx < 0) return NOT_HANDLED;
				formalVals[idx] = coerceArg(scope, argValues[i], formalKinds[idx], formalTypes[idx]);
				matchedMask |= 1 << idx;
			}
		}

		final boolean pushed = target != scope.getCurrentObjectOrAgent() && scope.push(target);
		try {
			final MethodHandle mh = getPolyHandle();
			if (k == 0) return mh.invokeExact(scope, target);
			if (k == 1) {
				if (!has0) { a0 = defaultArg(scope, 0); }
				return mh.invokeExact(scope, target, a0);
			}
			if (k == 2) {
				if (!has0) { a0 = defaultArg(scope, 0); }
				if (!has1) { a1 = defaultArg(scope, 1); }
				return mh.invokeExact(scope, target, a0, a1);
			}
			final int allMask = (1 << k) - 1;
			if (matchedMask != allMask) {
				for (int j = 0; j < k; j++) {
					if ((matchedMask & (1 << j)) == 0) { formalVals[j] = defaultArg(scope, j); }
				}
			}
			return mh.invokeExact(scope, target, formalVals);
		} catch (final GamaRuntimeException e) {
			throw e;
		} catch (final Error e) {
			throw e;
		} catch (final Throwable t) {
			throw GamaRuntimeException.create(t, scope);
		} finally {
			if (pushed) { scope.pop(target); }
		}
	}
}
