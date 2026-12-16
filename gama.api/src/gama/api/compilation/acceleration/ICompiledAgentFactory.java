/*******************************************************************************************************
 *
 * ICompiledAgentFactory.java, in gama.api, is part of the source code of the GAMA modeling and simulation platform
 * (v.2025-03).
 *
 * (c) 2007-2026 UMI 209 UMMISCO IRD/SU & Partners (IRIT, MIAT, ESPACE-DEV, CTU)
 *
 * Visit https://github.com/gama-platform/gama for license information and contacts.
 *
 ********************************************************************************************************/
package gama.api.compilation.acceleration;

import gama.api.exceptions.GamaRuntimeException;
import gama.api.kernel.agent.IAgent;
import gama.api.kernel.agent.IAgentConstructor;
import gama.api.kernel.agent.IPopulation;
import gama.api.types.geometry.IShape;

/**
 * Creates agents of a generated species class. Grid populations use the geometry variant to give each cell its
 * pre-built shape.
 */
public interface ICompiledAgentFactory extends IAgentConstructor {

	/** Creates an agent at {@code index} whose shape is {@code geometry}. */
	IAgent createOneAgent(IPopulation<?> population, int index, IShape geometry) throws GamaRuntimeException;
}
