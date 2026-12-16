/*******************************************************************************************************
 *
 * UserControlArchitecture.java, in gama.extension.architectures, is part of the source code of the
 * GAMA modeling and simulation platform .
 *
 * (c) 2007-2024 UMI 209 UMMISCO IRD/SU & Partners (IRIT, MIAT, TLU, CTU)
 *
 * Visit https://github.com/gama-platform/gama for license information and contacts.
 * 
 ********************************************************************************************************/
package gama.extension.architectures.user;

import java.util.ArrayList;

import gama.annotations.attribute_key;
import gama.annotations.doc;
import gama.annotations.getter;
import gama.annotations.setter;
import gama.annotations.variable;
import gama.annotations.vars;
import gama.annotations.constants.IKeyword;
import gama.api.exceptions.GamaRuntimeException;
import gama.api.gaml.types.IType;
import gama.api.kernel.agent.IAgent;
import gama.api.kernel.object.BoolAttributeKey;
import gama.api.kernel.object.AttributeSlot;
import gama.api.kernel.species.ISpecies;
import gama.api.runtime.scope.IScope;
import gama.extension.architectures.fsm.FsmArchitecture;
import gama.extension.architectures.fsm.FsmStateStatement;

/**
 * The Class UserControlArchitecture.
 */
@vars (@variable (
		name = IKeyword.USER_CONTROLLED,
		init = IKeyword.TRUE,
		type = IType.BOOL,
		doc = @doc ("Setting this attribute to false allows to deactivate the user control temporarily")))
public abstract class UserControlArchitecture extends FsmArchitecture {

	/** Typed key of {@code user_controlled}. */
	@attribute_key (IKeyword.USER_CONTROLLED) public static final BoolAttributeKey USER_CONTROLLED_KEY =
			new BoolAttributeKey(IKeyword.USER_CONTROLLED);

	private final AttributeSlot<Boolean> userControlledSlot = attributeSlot(USER_CONTROLLED_KEY);

	/** The init panel. */
	UserInitPanelStatement initPanel;

	@Override
	public void verifyBehaviors(final ISpecies context) {
		super.verifyBehaviors(context);
		if (initialState == null && states.size() == 1) {
			initialState = new ArrayList<FsmStateStatement>(states.values()).get(0);
			context.getVar(IKeyword.STATE).setValue(null, initialState.getName());
		}
		for (final FsmStateStatement s : states.values()) {
			if (s instanceof UserInitPanelStatement) {
				initPanel = (UserInitPanelStatement) s;
			}
		}
	}

	/**
	 * Checks if is user controlled.
	 *
	 * @param agent the agent
	 * @return the boolean
	 */
	@getter (IKeyword.USER_CONTROLLED)
	public Boolean isUserControlled(final IAgent agent) {
		return userControlledSlot.get(agent);
	}

	/**
	 * Sets the user controlled.
	 *
	 * @param agent the agent
	 * @param b the b
	 */
	@setter (IKeyword.USER_CONTROLLED)
	public void setUserControlled(final IAgent agent, final Boolean b) {
		userControlledSlot.set(agent, b);
	}

	@Override
	protected Object executeCurrentState(final IScope scope) throws GamaRuntimeException {
		final IAgent agent = getCurrentAgent(scope);
		if (agent.dead() || !isUserControlled(agent)) { return null; }
		return super.executeCurrentState(scope);
	}

}
