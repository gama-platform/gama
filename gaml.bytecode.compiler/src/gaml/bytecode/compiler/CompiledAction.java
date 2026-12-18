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

import gama.api.gaml.expressions.IExpression;
import gama.api.gaml.statements.ActionStatement;
import gama.api.gaml.types.IType;
import gama.api.kernel.object.IClass;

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
}
