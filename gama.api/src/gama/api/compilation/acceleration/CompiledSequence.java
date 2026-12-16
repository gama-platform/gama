/*******************************************************************************************************
 *
 * CompiledSequence.java, in gama.api, is part of the source code of the GAMA modeling and simulation platform
 * (v.2025-03).
 *
 * (c) 2007-2026 UMI 209 UMMISCO IRD/SU & Partners (IRIT, MIAT, ESPACE-DEV, CTU)
 *
 * Visit https://github.com/gama-platform/gama for license information and contacts.
 *
 ********************************************************************************************************/
package gama.api.compilation.acceleration;

/**
 * A compiled statement sequence together with the two facts its runtime caller needs to execute it correctly.
 *
 * @param code
 *            the executable body
 * @param needsLocalFrame
 *            whether the body still reads or writes locals through an {@code ExecutionContext} frame, which the caller
 *            must then push
 * @param usesMyself
 *            whether the body reads {@code myself}, so batch callers must keep resetting it for every target
 */
public record CompiledSequence(ICompiledStatement code, boolean needsLocalFrame, boolean usesMyself) {}
