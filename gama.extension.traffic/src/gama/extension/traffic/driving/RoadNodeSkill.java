/*******************************************************************************************************
 *
 * RoadNodeSkill.java, in gaml.extensions.traffic, is part of the source code of the GAMA modeling and
 * simulation platform .
 *
 * (c) 2007-2024 UMI 209 UMMISCO IRD/SU & Partners (IRIT, MIAT, TLU, CTU)
 *
 * Visit https://github.com/gama-platform/gama for license information and contacts.
 *
 ********************************************************************************************************/
package gama.extension.traffic.driving;

import gama.annotations.doc;
import gama.annotations.skill;
import gama.annotations.variable;
import gama.annotations.vars;
import gama.annotations.support.IConcept;
import gama.api.gaml.types.IType;
import gama.api.kernel.skill.Skill;

/**
 * The Class RoadNodeSkill.
 */

/**
 * The Class RoadNodeSkill.
 */
@vars ({ @variable (
		name = RoadNodeSkill.ROADS_IN,
		type = IType.LIST,
		of = IType.AGENT,
		doc = @doc ("the list of input roads")),
		@variable (
				name = RoadNodeSkill.PRIORITY_ROADS,
				type = IType.LIST,
				of = IType.AGENT,
				doc = @doc ("the list of priority roads")),
		@variable (
				name = RoadNodeSkill.ROADS_OUT,
				type = IType.LIST,
				of = IType.AGENT,
				doc = @doc ("the list of output roads")),
		@variable (
				name = RoadNodeSkill.STOP,
				type = IType.LIST,
				of = IType.LIST,
				doc = @doc ("define for each type of stop, the list of concerned roads")),
		@variable (
				name = RoadNodeSkill.BLOCK,
				type = IType.MAP,
				doc = @doc ("define the list of agents blocking the node, and for each agent, the list of concerned roads")) })

@skill (
		name = "intersection_skill",
		concept = { IConcept.TRANSPORT, IConcept.SKILL },
		doc = @doc ("A skill for agents representing intersections on roads"))
public class RoadNodeSkill extends Skill {


	/** The Constant ROADS_IN. */
	public static final String ROADS_IN = "roads_in";

	/** The Constant PRIORITY_ROADS. */
	public static final String PRIORITY_ROADS = "priority_roads";

	/** The Constant ROADS_OUT. */
	public static final String ROADS_OUT = "roads_out";

	/** The Constant STOP. */
	public static final String STOP = "stop";

	/** The Constant BLOCK. */
	public static final String BLOCK = "block";

}
