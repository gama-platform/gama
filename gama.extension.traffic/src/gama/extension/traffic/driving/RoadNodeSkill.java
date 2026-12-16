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

import java.util.List;
import java.util.Map;

import gama.annotations.attribute_key;
import gama.annotations.doc;
import gama.annotations.getter;
import gama.annotations.setter;
import gama.annotations.skill;
import gama.annotations.variable;
import gama.annotations.vars;
import gama.annotations.support.IConcept;
import gama.api.gaml.types.IType;
import gama.api.kernel.agent.IAgent;
import gama.api.kernel.object.AttributeKey;
import gama.api.kernel.object.AttributeSlot;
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
@SuppressWarnings ({ "rawtypes", "unchecked" })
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

	/** Typed key of {@code roads_in}. */
	@attribute_key (ROADS_IN) public static final AttributeKey<List> ROADS_IN_KEY = new AttributeKey<>(ROADS_IN);

	/** Typed key of {@code priority_roads}. */
	@attribute_key (PRIORITY_ROADS) public static final AttributeKey<List> PRIORITY_ROADS_KEY =
			new AttributeKey<>(PRIORITY_ROADS);

	/** Typed key of {@code roads_out}. */
	@attribute_key (ROADS_OUT) public static final AttributeKey<List> ROADS_OUT_KEY = new AttributeKey<>(ROADS_OUT);

	/** Typed key of {@code stop}. */
	@attribute_key (STOP) public static final AttributeKey<List> STOP_KEY = new AttributeKey<>(STOP);

	/** Typed key of {@code block}. */
	@attribute_key (BLOCK) public static final AttributeKey<Map> BLOCK_KEY = new AttributeKey<>(BLOCK);

	private final AttributeSlot<List> roadsInSlot = attributeSlot(ROADS_IN_KEY);
	private final AttributeSlot<List> priorityRoadsSlot = attributeSlot(PRIORITY_ROADS_KEY);
	private final AttributeSlot<List> roadsOutSlot = attributeSlot(ROADS_OUT_KEY);
	private final AttributeSlot<List> stopSlot = attributeSlot(STOP_KEY);
	private final AttributeSlot<Map> blockSlot = attributeSlot(BLOCK_KEY);

	/**
	 * Gets the roads in.
	 *
	 * @param agent
	 *            the agent
	 * @return the roads in
	 */
	public static List<IAgent> getRoadsIn(final IAgent agent) {
		return (List<IAgent>) agent.getAttribute(ROADS_IN_KEY);
	}

	/** Uses the slot bound to this species. */
	@getter (ROADS_IN)
	public List<IAgent> getRoadsInForSpecies(final IAgent agent) {
		return (List<IAgent>) roadsInSlot.get(agent);
	}

	/**
	 * Gets the roads out.
	 *
	 * @param agent
	 *            the agent
	 * @return the roads out
	 */
	public static List<IAgent> getRoadsOut(final IAgent agent) {
		return (List<IAgent>) agent.getAttribute(ROADS_OUT_KEY);
	}

	/** Uses the slot bound to this species. */
	@getter (ROADS_OUT)
	public List<IAgent> getRoadsOutForSpecies(final IAgent agent) {
		return (List<IAgent>) roadsOutSlot.get(agent);
	}

	/**
	 * Sets the roads in.
	 *
	 * @param agent
	 *            the agent
	 * @param rds
	 *            the rds
	 */
	public static void setRoadsIn(final IAgent agent, final List<IAgent> rds) {
		agent.setAttribute(ROADS_IN_KEY, rds);
	}

	/** Uses the slot bound to this species. */
	@setter (ROADS_IN)
	public void setRoadsInForSpecies(final IAgent agent, final List<IAgent> rds) {
		roadsInSlot.set(agent, rds);
	}

	/**
	 * Sets the roads out.
	 *
	 * @param agent
	 *            the agent
	 * @param rds
	 *            the rds
	 */
	public static void setRoadsOut(final IAgent agent, final List<IAgent> rds) {
		agent.setAttribute(ROADS_OUT_KEY, rds);
	}

	/** Uses the slot bound to this species. */
	@setter (ROADS_OUT)
	public void setRoadsOutForSpecies(final IAgent agent, final List<IAgent> rds) {
		roadsOutSlot.set(agent, rds);
	}

	/**
	 * Gets the stop.
	 *
	 * @param agent
	 *            the agent
	 * @return the stop
	 */
	public static List<List> getStop(final IAgent agent) {
		return (List<List>) agent.getAttribute(STOP_KEY);
	}

	/** Uses the slot bound to this species. */
	@getter (STOP)
	public List<List> getStopForSpecies(final IAgent agent) {
		return (List<List>) stopSlot.get(agent);
	}

	/**
	 * Sets the stop.
	 *
	 * @param agent
	 *            the agent
	 * @param stop
	 *            the stop
	 */
	public static void setStop(final IAgent agent, final List<List> stop) {
		agent.setAttribute(STOP_KEY, stop);
	}

	/** Uses the slot bound to this species. */
	@setter (STOP)
	public void setStopForSpecies(final IAgent agent, final List<List> stop) {
		stopSlot.set(agent, stop);
	}

	/**
	 * Gets the block.
	 *
	 * @param agent
	 *            the agent
	 * @return the block
	 */
	public static Map<IAgent, List> getBlock(final IAgent agent) {
		return (Map<IAgent, List>) agent.getAttribute(BLOCK_KEY);
	}

	/** Uses the slot bound to this species. */
	@getter (BLOCK)
	public Map<IAgent, List> getBlockForSpecies(final IAgent agent) {
		return (Map<IAgent, List>) blockSlot.get(agent);
	}

	/**
	 * Sets the block.
	 *
	 * @param agent
	 *            the agent
	 * @param block
	 *            the block
	 */
	public static void setBlock(final IAgent agent, final Map<IAgent, List> block) {
		agent.setAttribute(BLOCK_KEY, block);
	}

	/** Uses the slot bound to this species. */
	@setter (BLOCK)
	public void setBlockForSpecies(final IAgent agent, final Map<IAgent, List> block) {
		blockSlot.set(agent, block);
	}

	/**
	 * Gets the priority roads.
	 *
	 * @param agent
	 *            the agent
	 * @return the priority roads
	 */
	public static List getPriorityRoads(final IAgent agent) {
		return agent.getAttribute(PRIORITY_ROADS_KEY);
	}

	/** Uses the slot bound to this species. */
	@getter (PRIORITY_ROADS)
	public List getPriorityRoadsForSpecies(final IAgent agent) {
		return priorityRoadsSlot.get(agent);
	}

	/**
	 * Sets the priority roads.
	 *
	 * @param agent
	 *            the agent
	 * @param rds
	 *            the rds
	 */
	public static void setPriorityRoads(final IAgent agent, final List rds) {
		agent.setAttribute(PRIORITY_ROADS_KEY, rds);
	}

	/** Uses the slot bound to this species. */
	@setter (PRIORITY_ROADS)
	public void setPriorityRoadsForSpecies(final IAgent agent, final List rds) {
		priorityRoadsSlot.set(agent, rds);
	}
}
