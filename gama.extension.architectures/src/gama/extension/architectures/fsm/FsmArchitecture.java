/*******************************************************************************************************
 *
 * FsmArchitecture.java, in gama.extension.architectures, is part of the source code of the GAMA modeling and simulation platform
 * .
 *
 * (c) 2007-2024 UMI 209 UMMISCO IRD/SU & Partners (IRIT, MIAT, TLU, CTU)
 *
 * Visit https://github.com/gama-platform/gama for license information and contacts.
 *
 ********************************************************************************************************/
package gama.extension.architectures.fsm;

import java.util.Map;

import gama.annotations.attribute_key;
import gama.annotations.doc;
import gama.annotations.getter;
import gama.annotations.setter;
import gama.annotations.skill;
import gama.annotations.variable;
import gama.annotations.vars;
import gama.annotations.constants.IKeyword;
import gama.annotations.support.IConcept;
import gama.api.exceptions.GamaRuntimeException;
import gama.api.gaml.statements.IStatement;
import gama.api.gaml.types.IType;
import gama.api.gaml.types.Types;
import gama.api.kernel.agent.IAgent;
import gama.api.kernel.object.AttributeKey;
import gama.api.kernel.object.AttributeSlot;
import gama.api.kernel.object.BoolAttributeKey;
import gama.api.kernel.species.ISpecies;
import gama.api.runtime.scope.IScope;
import gama.api.types.list.GamaListFactory;
import gama.api.types.list.IList;
import gama.api.types.map.GamaMapFactory;
import gama.api.types.map.IMap;
import gama.gaml.architecture.reflex.ReflexArchitecture;

/**
 * Written by drogoul Modified on 12 sept. 2010
 *
 * @todo Description
 *
 */
@vars ({ @variable (
		name = IKeyword.STATE,
		type = IType.STRING,
		doc = @doc ("Returns the name of the current state of the agent")),
		@variable (
				name = IKeyword.STATES,
				type = IType.LIST,
				constant = true,
				doc = @doc ("Returns the list of all the states defined in the species")) })
@skill (
		name = IKeyword.FSM,
		concept = { IConcept.BEHAVIOR, IConcept.ARCHITECTURE },
		doc = @doc ("The Finite State Machine architecture allows to program agents using a finite set of states and conditional transitions between them"))
public class FsmArchitecture extends ReflexArchitecture {

	/** Hidden key of the name of the current state, exposed to GAML through the {@code state} accessors. */
	@attribute_key (
			value = IKeyword.CURRENT_STATE,
			hidden = true) public static final AttributeKey<String> CURRENT_STATE_KEY =
					new AttributeKey<>(IKeyword.CURRENT_STATE, true);

	/** Hidden key telling that the current state has just been entered, so that its enter block runs. */
	@attribute_key (
			value = IKeyword.ENTER,
			hidden = true) public static final BoolAttributeKey ENTER_KEY = new BoolAttributeKey(IKeyword.ENTER, true);

	/** Hidden key of the locals of the current state, kept across cycles while the agent stays in it. */
	@attribute_key (
			value = FsmStateStatement.STATE_MEMORY,
			hidden = true) public static final AttributeKey<IMap<String, Object>> STATE_MEMORY_KEY =
					new AttributeKey<>(FsmStateStatement.STATE_MEMORY, true);

	private final AttributeSlot<String> currentStateSlot = attributeSlot(CURRENT_STATE_KEY);
	private final AttributeSlot<Boolean> enterSlot = attributeSlot(ENTER_KEY);
	private final AttributeSlot<IMap<String, Object>> stateMemorySlot = attributeSlot(STATE_MEMORY_KEY);

	/** The states. */
	protected final Map<String, FsmStateStatement> states = GamaMapFactory.createUnordered();

	/** The initial state. */
	protected FsmStateStatement initialState;

	@Override
	protected void clearBehaviors() {
		super.clearBehaviors();
		states.clear();
	}

	@Override
	public void verifyBehaviors(final ISpecies context) {
		super.verifyBehaviors(context);
		for (final FsmStateStatement s : states.values()) { if (s.isInitial()) { initialState = s; } }
		if (initialState != null) { context.getVar(IKeyword.STATE).setValue(null, initialState.getName()); }
	}

	/**
	 * Gets the state names.
	 *
	 * @param agent
	 *            the agent
	 * @return the state names
	 */
	@getter (
			value = IKeyword.STATES,
			initializer = true)
	public IList<String> getStateNames(final IAgent agent) {
		return GamaListFactory.wrap(Types.STRING, states.keySet());
	}

	/**
	 * Sets the state names.
	 *
	 * @param agent
	 *            the agent
	 * @param list
	 *            the list
	 */
	@setter (IKeyword.STATES)
	public void setStateNames(final IAgent agent, final IList<String> list) {}

	/**
	 * Gets the state name.
	 *
	 * @param agent
	 *            the agent
	 * @return the state name
	 */
	@getter (IKeyword.STATE)
	public String getStateName(final IAgent agent) {
		return currentStateSlot.get(agent);
	}

	boolean getEnter(final IAgent agent) { return enterSlot.getBool(agent); }

	void setEnter(final IAgent agent, final boolean value) { enterSlot.setBool(agent, value); }

	IMap<String, Object> getStateMemory(final IAgent agent) { return stateMemorySlot.get(agent); }

	void setStateMemory(final IAgent agent, final IMap<String, Object> value) { stateMemorySlot.set(agent, value); }

	/**
	 * Gets the state.
	 *
	 * @param stateName
	 *            the state name
	 * @return the state
	 */
	public FsmStateStatement getState(final String stateName) {
		return states.get(stateName);
	}

	/**
	 * Sets the state name.
	 *
	 * @param agent
	 *            the agent
	 * @param stateName
	 *            the state name
	 */
	@setter (IKeyword.STATE)
	public void setStateName(final IAgent agent, final String stateName) {
		if (stateName != null && states.containsKey(stateName)) { setCurrentState(agent, states.get(stateName)); }
	}

	@Override
	public FsmSpec getFsmSpec() {
		if (getClass() != FsmArchitecture.class || states.isEmpty()) return null;
		final FsmStateSpec[] specs = new FsmStateSpec[states.size()];
		int idx = 0;
		for (final FsmStateStatement s : states.values()) {
			// A user panel is also legal in a plain FSM. Its UI/hold protocol is not part of FsmStateSpec.
			if (s.getClass() != FsmStateStatement.class) return null;
			specs[idx++] = s.toFsmStateSpec();
		}
		return new FsmSpec(getReflexesArray(), specs);
	}

	@Override
	public void addBehavior(final IStatement c) {
		if (c instanceof final FsmStateStatement state) {
			states.put(state.getName(), state);
		} else {
			super.addBehavior(c);
		}
	}

	@Override
	public Object executeOn(final IScope scope) throws GamaRuntimeException {
		super.executeOn(scope);
		return executeCurrentState(scope);
	}

	/**
	 * Execute current state.
	 *
	 * @param scope
	 *            the scope
	 * @return the object
	 * @throws GamaRuntimeException
	 *             the gama runtime exception
	 */
	protected Object executeCurrentState(final IScope scope) throws GamaRuntimeException {
		final IAgent agent = getCurrentAgent(scope);
		if (scope.interrupted()) return null;
		final FsmStateStatement currentState = getState(currentStateSlot.get(agent));
		if (currentState == null) return null;
		return scope.execute(currentState).getValue();
	}

	/**
	 * Sets the current state.
	 *
	 * @param agent
	 *            the agent
	 * @param state
	 *            the state
	 */
	public void setCurrentState(final IAgent agent, final FsmStateStatement state) {
		final FsmStateStatement currentState = getState(currentStateSlot.get(agent));
		if (currentState == state) return;
		// if ( currentState != null && currentState.hasExitActions() ) {
		// agent.setAttribute(IKeyword.STATE_TO_EXIT, currentState);
		// }
		enterSlot.setBool(agent, true);
		currentStateSlot.set(agent, state.getName());
	}

	/***
	 * What happens when the agent dies: calls the exit statement of the current state if it exists (see Issue #2865)
	 */
	@Override
	public boolean abort(final IScope scope) throws GamaRuntimeException {
		final IAgent agent = getCurrentAgent(scope);
		if (scope.interrupted() || agent == null) return true;
		final FsmStateStatement currentState = getState(currentStateSlot.get(agent));
		if (currentState == null) return true;
		currentState.haltOn(scope);
		// and we return the regular abort behavior
		return super.abort(scope);
	}
}
