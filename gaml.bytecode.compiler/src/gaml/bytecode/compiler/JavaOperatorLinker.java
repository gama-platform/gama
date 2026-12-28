/*******************************************************************************************************
 *
 * JavaOperatorLinker.java, in gaml.bytecode.compiler, is part of the source code of the GAMA modeling and simulation platform
 * (v.2025-03).
 *
 * (c) 2007-2026 UMI 209 UMMISCO IRD/SU & Partners (IRIT, MIAT, ESPACE-DEV, CTU)
 *
 * Visit https://github.com/gama-platform/gama for license information and contacts.
 *
 ********************************************************************************************************/
package gaml.bytecode.compiler;

import static java.lang.invoke.MethodType.methodType;

import java.lang.invoke.MethodHandle;
import java.lang.invoke.MethodHandles;
import java.lang.invoke.MethodType;
import java.lang.reflect.Method;
import java.lang.reflect.Modifier;

import gama.api.gaml.expressions.IExpression;
import gama.api.gaml.types.Cast;
import gama.api.runtime.scope.IScope;

/** Links only processor-certified forwarding helpers, never operators selected by name or GAML type. */
final class JavaOperatorLinker {

	private JavaOperatorLinker() {}

	static MethodHandle link(final Method method, final String name, final Class<?>[] inputs) {
		final int arity = inputs.length;
		if (!Modifier.isPublic(method.getModifiers()) || !Modifier.isStatic(method.getModifiers())
				|| method.getReturnType() == void.class || method.isVarArgs() || method.isBridge()
				|| arity < 1 || arity > 4) return null;
		try {
			final MethodHandles.Lookup lookup = MethodHandles.publicLookup();
			MethodHandle target = lookup.unreflect(method);
			final Class<?>[] params = method.getParameterTypes();
			final int offset = params.length > 0 && params[0] == IScope.class ? 1 : 0;
			if (params.length != arity + offset) return null;

			// Nest the filters in reverse so casts/coercions run left to right, AFTER all children evaluate.
			final int[] reorder = new int[offset + arity * 2];
			for (int i = arity - 1; i >= 0; i--) {
				final Class<?> param = params[offset + i], input = inputs[i];
				final MethodHandle filter;
				if (param == input) {
					// Exact physical match (e.g. an int JVM local feeding an int parameter): pass the value
					// through unboxed, without any coercion.
					filter = MethodHandles.dropArguments(MethodHandles.identity(param).asType(methodType(param, input)),
							0, IScope.class);
				} else if (param == int.class || param == double.class || param == boolean.class
						|| param == long.class) {
					// Primitive Java parameter fed with an object that may be nil: use the same null-tolerant
					// Cast coercion the annotation processor emits in the interpreted helper (int/long ->
					// asInt, double -> asFloat, boolean -> asBool), then unbox its never-null result. An
					// input whose physical kind differs from the parameter (e.g. an int local feeding a
					// double parameter) is adapted by asType; any adaptation no asType can express throws
					// here, which the catch below turns into a declined link.
					final String cast;
					final Class<?> boxed;
					if (param == double.class) {
						cast = "asFloat";
						boxed = Double.class;
					} else if (param == boolean.class) {
						cast = "asBool";
						boxed = Boolean.class;
					} else {
						// int and long: the processor maps both to an Integer coercion, long then widens.
						cast = "asInt";
						boxed = Integer.class;
					}
					filter = lookup.findStatic(Cast.class, cast, methodType(boxed, IScope.class, Object.class))
							.asType(methodType(param, IScope.class, input));
				} else if (param.isPrimitive() || IExpression.class.isAssignableFrom(param)) {
					// short/float parameters stay declined: their interpreted helpers coerce to
					// Integer/Double without a narrowing cast, which no asType adaptation can reproduce.
					return null;
				} else {
					final String cast = param == Integer.class ? "asInt" : param == Double.class ? "asFloat"
							: param == Boolean.class ? "asBool" : null;
					if (cast == null || input.isPrimitive() && methodType(input).wrap().returnType() == param) {
						filter = MethodHandles.dropArguments(
								MethodHandles.identity(param).asType(methodType(param, input)), 0, IScope.class);
					} else {
						filter = lookup.findStatic(Cast.class, cast, methodType(param, IScope.class, Object.class))
								.asType(methodType(param, IScope.class, input));
					}
				}
				target = MethodHandles.collectArguments(target, offset + i, filter);
				reorder[offset + 2 * i + 1] = i + 1;
			}

			// Plugin types stay inside the handle; the hidden class links only API/JDK descriptors.
			final Class<?> result = method.getReturnType();
			final Class<?> exposed = result == int.class || result == double.class || result == boolean.class
					? result : Object.class;
			final MethodType type = methodType(exposed, inputs).insertParameterTypes(0, IScope.class);
			target = MethodHandles.permuteArguments(target, type.changeReturnType(result), reorder).asType(type);
			MethodHandle fail = MethodHandles.lookup().findStatic(BytecodeRuntime.class, "throwOperatorFailure",
					methodType(Object.class, String.class, Throwable.class, IScope.class, Object[].class));
			fail = MethodHandles.insertArguments(fail, 0, name).asCollector(Object[].class, arity)
					.asType(type.insertParameterTypes(0, Throwable.class));
			return MethodHandles.catchException(target, Throwable.class, fail);
		} catch (final ReflectiveOperationException | RuntimeException | LinkageError unavailable) {
			// An inaccessible plugin or unsupported adaptation must leave the registered helper in charge.
			return null;
		}
	}

	/**
	 * Links an instance-method operator directly to its Java method, bypassing the registered GamaHelper lambda.
	 * The GAML signature counts the receiver first ({@code inputs[0]}), then the declared operands; the method's
	 * own Java parameters are only the optional leading {@link IScope} plus the operands. Semantics reproduced:
	 * a nil receiver raises the same {@code Cannot apply <name> to nil} error as the lambda, operand arguments go
	 * through the identity-checkcast adaptation the compiled {@code ((P) arg)} casts perform, and any failure is
	 * wrapped by {@link BytecodeRuntime#throwOperatorFailure} exactly as {@code callUnary..callQuaternary} wrap
	 * the helper invocation. Anything not provably equivalent declines (returns null), keeping the lambda.
	 *
	 * @param method
	 *            the certified non-static operator method
	 * @param name
	 *            the operator name used for error reporting
	 * @param inputs
	 *            the physical JVM slot kinds of every GAML argument, receiver first
	 * @return the linked handle of type {@code (IScope, in0..inN-1) exposedResult}, or null when declined
	 */
	static MethodHandle linkInstance(final Method method, final String name, final Class<?>[] inputs) {
		final int arity = inputs.length; // includes the receiver at index 0
		if (arity < 1 || arity > 4) return null;
		if (!Modifier.isPublic(method.getModifiers()) || Modifier.isStatic(method.getModifiers())
				|| method.getReturnType() == void.class || method.isVarArgs() || method.isBridge()) return null;
		try {
			final MethodHandles.Lookup lookup = MethodHandles.publicLookup();
			final Class<?>[] params = method.getParameterTypes();
			final int offset = params.length > 0 && params[0] == IScope.class ? 1 : 0;
			if (params.length != arity - 1 + offset) return null; // the receiver is not a Java parameter
			for (int j = 0; j < arity - 1; j++) {
				// The compiled call site emits a plain cast for DECLARED operand parameters, so an identity
				// adaptation reproduces it; short/float and IExpression parameters would need a coercion no
				// asType adaptation can express, and the registered helper stays in charge instead. int/long/
				// double/boolean parameters get the same null-tolerant Cast coercion the static link() applies.
				final Class<?> param = params[offset + j];
				if (IExpression.class.isAssignableFrom(param)
						|| (param.isPrimitive() && param != int.class && param != long.class
								&& param != double.class && param != boolean.class))
					return null;
			}
			final Class<?> result = method.getReturnType();
			final Class<?> exposed = result == int.class || result == double.class || result == boolean.class
					? result : Object.class;
			final MethodType type = methodType(exposed, inputs).insertParameterTypes(0, IScope.class);
			// Unreflect yields (receiver, IScope?, operands..) result; asType checkcasts the Object receiver
			// to the declaring class, so a wrong receiver fails exactly like the lambda's cast would.
			MethodHandle target = lookup.unreflect(method).asType(methodType(result, Object.class, params));
			// Collect the operand parameters in reverse so casts run left to right, after all children
			// evaluate, then replace the receiver parameter with the nil-receiver guard.
			final int[] reorder = new int[offset + 2 * arity];
			reorder[0] = 1; // the receiver feeds new parameter 1; every IScope slot defaults to 0 (the scope)
			for (int j = arity - 2; j >= 0; j--) {
				final Class<?> param = params[offset + j], input = inputs[j + 1];
				final MethodHandle filter;
				if (param == input) {
					// Exact physical match (e.g. a proven non-null int feeding an int parameter): pass unboxed
					// without running Cast.asInt/asFloat/asBool.
					filter = MethodHandles.dropArguments(MethodHandles.identity(param).asType(methodType(param, input)),
							0, IScope.class);
				} else if (param.isPrimitive()) {
					// Primitive Java parameter fed with an object that may be nil: same null-tolerant Cast
					// coercion the static link() applies (int/long -> asInt, double -> asFloat, boolean ->
					// asBool); asType unboxes the never-null result and adapts a differing physical input kind.
					final String cast;
					final Class<?> boxed;
					if (param == double.class) {
						cast = "asFloat";
						boxed = Double.class;
					} else if (param == boolean.class) {
						cast = "asBool";
						boxed = Boolean.class;
					} else {
						// int and long: the processor maps both to an Integer coercion, long then widens.
						cast = "asInt";
						boxed = Integer.class;
					}
					filter = lookup.findStatic(Cast.class, cast, methodType(boxed, IScope.class, Object.class))
							.asType(methodType(param, IScope.class, input));
				} else {
					filter = MethodHandles.dropArguments(
							MethodHandles.identity(param).asType(methodType(param, input)), 0, IScope.class);
				}
				target = MethodHandles.collectArguments(target, 1 + offset + j, filter);
				reorder[3 + offset + 2 * j] = 2 + j;
			}
			MethodHandle guard = lookup.findStatic(BytecodeRuntime.class, "nilReceiver",
					methodType(Object.class, String.class, Object.class, IScope.class));
			// The interpreted lambda reports the Java method name here, not the (possibly aliased) operator name.
			guard = MethodHandles.insertArguments(guard, 0, method.getName());
			target = MethodHandles.collectArguments(target, 0, guard);
			target = MethodHandles.permuteArguments(target, type.changeReturnType(result), reorder).asType(type);
			MethodHandle fail = MethodHandles.lookup().findStatic(BytecodeRuntime.class, "throwOperatorFailure",
					methodType(Object.class, String.class, Throwable.class, IScope.class, Object[].class));
			fail = MethodHandles.insertArguments(fail, 0, name).asCollector(Object[].class, arity)
					.asType(type.insertParameterTypes(0, Throwable.class));
			return MethodHandles.catchException(target, Throwable.class, fail);
		} catch (final ReflectiveOperationException | RuntimeException | LinkageError unavailable) {
			// An inaccessible plugin or unsupported adaptation must leave the registered helper in charge.
			return null;
		}
	}
}
