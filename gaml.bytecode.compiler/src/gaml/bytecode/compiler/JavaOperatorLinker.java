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
}
