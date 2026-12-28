/*******************************************************************************************************
 *
 * JavaActionLinker.java, in gaml.bytecode.compiler, is part of the source code of the GAMA modeling and simulation platform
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

import gama.api.gaml.types.Cast;
import gama.api.runtime.scope.IScope;

/**
 * Links signature-deduced primitive {@code @action} methods directly via {@link MethodHandle} (mirroring
 * {@link JavaOperatorLinker}) so compiled calls eliminate {@code Object[]} allocation and primitive boxing while
 * reproducing {@code ActionProcessor.appendCoercion} semantics exactly.
 */
final class JavaActionLinker {

	private JavaActionLinker() {}

	/**
	 * Links a signature-deduced instance action method to a handle of type
	 * {@code (IScope, Object receiver, inputs[0..n-1]) -> exposedResult}.
	 *
	 * <p>
	 * {@code inputs} has one entry per GAML formal parameter in declaration order ({@code int.class},
	 * {@code double.class}, {@code boolean.class}, or {@code Object.class}). Returns {@code null} when the method
	 * cannot be linked safely (e.g. non-public, static, varargs, {@code short}/{@code float}/{@code long} parameter,
	 * or inaccessible declaring class), leaving {@code BytecodeRuntime.invokeTypedPrimitive*} in charge.
	 * </p>
	 */
	static MethodHandle link(final Method method, final Class<?>[] inputs, final boolean[] optional) {
		if (method == null || inputs == null) return null;
		final int arity = inputs.length;
		if (!Modifier.isPublic(method.getModifiers()) || Modifier.isStatic(method.getModifiers())
				|| method.isVarArgs() || method.isBridge() || arity < 1)
			return null;
		try {
			final Class<?>[] params = method.getParameterTypes();
			int scopeIdx = -1;
			for (int i = 0; i < params.length; i++) {
				if (params[i] == IScope.class) {
					if (scopeIdx >= 0) return null;
					scopeIdx = i;
				}
			}
			if (scopeIdx < 0 || params.length != arity + 1) return null;

			final MethodHandles.Lookup lookup = MethodHandles.publicLookup();
			final Class<?> result = method.getReturnType();
			final boolean isVoid = result == void.class;
			final Class<?> exposed = result == int.class || result == double.class || result == boolean.class
					? result : Object.class;

			// Unreflect yields (DeclaringClass, params...) -> result. Checkcast receiver to declaring class.
			MethodHandle target = lookup.unreflect(method).asType(methodType(result, Object.class, params));

			// Build argument filters in reverse parameter order so coercions execute left-to-right at runtime.
			// First record the mapping from non-scope Java parameter position -> GAML formal index.
			final int[] paramToGaml = new int[params.length];
			int g = 0;
			for (int p = 0; p < params.length; p++) {
				paramToGaml[p] = p == scopeIdx ? -1 : g++;
			}

			// Exposed signature: (IScope [0], Object receiver [1], inputs[0] [2], ..., inputs[arity-1] [arity+1])
			final int[] reorder = new int[1 + 1 + 2 * arity];
			// Slot 0 of target after all collectArguments is receiver -> exposed slot 1.
			int rIdx = 0;
			reorder[rIdx++] = 1;
			for (int p = 0; p < params.length; p++) {
				if (p == scopeIdx) {
					reorder[rIdx++] = 0;
				} else {
					final int gi = paramToGaml[p];
					reorder[rIdx++] = 0; // filter's IScope argument
					reorder[rIdx++] = 2 + gi; // filter's input argument
				}
			}

			for (int p = params.length - 1; p >= 0; p--) {
				if (p == scopeIdx) { continue; }
				final int gi = paramToGaml[p];
				final Class<?> param = params[p];
				final Class<?> input = inputs[gi];
				final boolean isOpt = optional != null && gi < optional.length && optional[gi];
				final MethodHandle filter = buildFilter(lookup, param, input, isOpt);
				if (filter == null) return null;
				target = MethodHandles.collectArguments(target, 1 + p, filter);
			}

			final MethodType exposedType = methodType(exposed, inputs).insertParameterTypes(0, IScope.class,
					Object.class);
			target = MethodHandles.permuteArguments(target, exposedType.changeReturnType(result), reorder);
			if (isVoid) {
				target = MethodHandles.filterReturnValue(target,
						MethodHandles.constant(Object.class, null));
			} else {
				target = target.asType(exposedType);
			}
			return target;
		} catch (final ReflectiveOperationException | RuntimeException | LinkageError unavailable) {
			return null;
		}
	}

	private static MethodHandle buildFilter(final MethodHandles.Lookup lookup, final Class<?> param,
			final Class<?> input, final boolean isOptional) throws ReflectiveOperationException {
		if (param == input) {
			return MethodHandles.dropArguments(MethodHandles.identity(param), 0, IScope.class);
		}
		if (param == int.class || param == double.class || param == boolean.class) {
			// Primitive parameter: match ActionProcessor.appendCoercion (null -> 0 / 0.0 / false via Cast.as*).
			final String cast = param == double.class ? "asFloat" : param == boolean.class ? "asBool" : "asInt";
			final Class<?> boxed = param == double.class ? Double.class : param == boolean.class ? Boolean.class
					: Integer.class;
			return lookup.findStatic(Cast.class, cast, methodType(boxed, IScope.class, Object.class))
					.asType(methodType(param, IScope.class, input));
		}
		if (param.isPrimitive()) {
			// short / float / long / byte / char stay on invokeTypedPrimitive*.
			return null;
		}
		if (param == Integer.class || param == Double.class || param == Boolean.class || param == String.class) {
			if (input.isPrimitive() && methodType(input).wrap().returnType() == param) {
				return MethodHandles.dropArguments(MethodHandles.identity(param).asType(methodType(param, input)), 0,
						IScope.class);
			}
			if (isOptional) {
				final String helper = param == Integer.class ? "optAsInt"
						: param == Double.class ? "optAsFloat"
						: param == Boolean.class ? "optAsBool" : "optAsString";
				return MethodHandles.lookup()
						.findStatic(BytecodeRuntime.class, helper, methodType(param, IScope.class, Object.class))
						.asType(methodType(param, IScope.class, input));
			}
			final String cast = param == Integer.class ? "asInt"
					: param == Double.class ? "asFloat"
					: param == Boolean.class ? "asBool" : "asString";
			return lookup.findStatic(Cast.class, cast, methodType(param, IScope.class, Object.class))
					.asType(methodType(param, IScope.class, input));
		}
		// General reference parameter: plain cast matching ((TargetType) v) emitted by ActionProcessor.
		return MethodHandles.dropArguments(MethodHandles.identity(param).asType(methodType(param, input)), 0,
				IScope.class);
	}
}
