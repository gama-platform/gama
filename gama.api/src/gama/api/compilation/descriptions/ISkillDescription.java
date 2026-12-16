/*******************************************************************************************************
 *
 * ISkillDescription.java, in gama.api, is part of the source code of the GAMA modeling and simulation platform
 * (v.2025-03).
 *
 * (c) 2007-2026 UMI 209 UMMISCO IRD/SU & Partners (IRIT, MIAT, ESPACE-DEV, CTU)
 *
 * Visit https://github.com/gama-platform/gama for license information and contacts.
 *
 ********************************************************************************************************/
package gama.api.compilation.descriptions;

import gama.api.kernel.skill.IArchitecture;
import gama.api.kernel.skill.ISkill;
import gama.api.types.map.IMap;

/**
 *
 */
public interface ISkillDescription extends ITypeDescription {

	/**
	 * @return
	 */
	String getDeprecated();

	/**
	 * Returns the platform-wide instance of this skill, used where no species is involved (skill constants, casts
	 * and name-based registry lookups). Species use their own instances: see {@link #createInstance()}.
	 *
	 * @return the shared instance, or null if the skill cannot be instantiated
	 */
	ISkill getInstance();

	/**
	 * Creates a new instance of this skill, bound to this description. Species call it once per skill they own.
	 *
	 * @return the new instance, or null if the skill cannot be instantiated
	 */
	ISkill createInstance();

	/**
	 * @return
	 */
	boolean isControl();

	/**
	 * Gets the own attributes.
	 *
	 * @return the own attributes
	 */
	@Override
	IMap<String, IVariableDescription> getOwnAttributes();

	/**
	 * Gets the own actions.
	 *
	 * @return the own actions
	 */
	@Override
	IMap<String, IActionDescription> getOwnActions();

	/**
	 * @return
	 */
	IArchitecture createArchitectureInstance();

}
