/*******************************************************************************************************
 *
 * ICompiledWorldStep.java, in gama.api, is part of the source code of the GAMA modeling and simulation platform
 * (v.2025-03).
 *
 * (c) 2007-2026 UMI 209 UMMISCO IRD/SU & Partners (IRIT, MIAT, ESPACE-DEV, CTU)
 *
 * Visit https://github.com/gama-platform/gama for license information and contacts.
 *
 ********************************************************************************************************/
package gama.api.compilation.acceleration;

import gama.api.kernel.agent.IAgent;
import gama.api.kernel.agent.IPopulation;
import gama.api.runtime.IExecutable;
import gama.api.runtime.scope.IScope;

/** Stateless world phases: variable updates in scope.update, reflexes followed by live population scheduling in step. */
public interface ICompiledWorldStep extends IExecutable {

	void updateGlobals(IScope scope, IAgent world);

	boolean stepPopulations(IScope scope, IPopulation<?>[] populations);

}
