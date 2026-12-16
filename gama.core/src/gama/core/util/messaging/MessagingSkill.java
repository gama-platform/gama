/*******************************************************************************************************
 *
 * MessagingSkill.java, in gama.core, is part of the source code of the GAMA modeling and simulation platform .
 *
 * (c) 2007-2024 UMI 209 UMMISCO IRD/SU & Partners (IRIT, MIAT, TLU, CTU)
 *
 * Visit https://github.com/gama-platform/gama for license information and contacts.
 *
 ********************************************************************************************************/
package gama.core.util.messaging;

import gama.annotations.action;
import gama.annotations.arg;
import gama.annotations.attribute_key;
import gama.annotations.doc;
import gama.annotations.example;
import gama.annotations.getter;
import gama.annotations.setter;
import gama.annotations.skill;
import gama.annotations.variable;
import gama.annotations.vars;
import gama.annotations.constants.IKeyword;
import gama.annotations.support.IConcept;
import gama.api.exceptions.GamaRuntimeException;
import gama.api.gaml.types.IType;
import gama.api.kernel.agent.IAgent;
import gama.api.kernel.object.AttributeKey;
import gama.api.kernel.object.AttributeSlot;
import gama.api.kernel.skill.Skill;
import gama.api.runtime.scope.IScope;
import gama.api.types.list.IList;
import gama.api.types.message.GamaMessageFactory;
import gama.api.types.message.IMessage;

/**
 * The Class MessagingSkill.
 */
@skill (
		name = MessagingSkill.SKILL_NAME,

		concept = { IConcept.COMMUNICATION, IConcept.SKILL })
@doc ("A simple skill that provides agents with a mailbox than can be filled with messages")
@vars ({ @variable (
		name = "mailbox",
		type = IType.LIST,
		of = IType.MESSAGE,
		doc = @doc ("The list of messages that can be consulted by the agent")) })
public class MessagingSkill extends Skill {

	/** The Constant SKILL_NAME. */
	public static final String SKILL_NAME = "messaging";

	/** The Constant MAILBOX. */
	public static final String MAILBOX = "mailbox";

	/** The Constant MAILBOX_ATTRIBUTE. */
	public static final String MAILBOX_ATTRIBUTE = "messaging_skill_mailbox";

	/** Hidden key of the internal attribute {@code messaging_skill_mailbox}. */
	@attribute_key (
			value = MAILBOX_ATTRIBUTE,
			hidden = true) public static final AttributeKey<GamaMailbox> MAILBOX_ATTRIBUTE_KEY =
					new AttributeKey<>(MAILBOX_ATTRIBUTE, true);

	protected final AttributeSlot<GamaMailbox> mailboxSlot = attributeSlot(MAILBOX_ATTRIBUTE_KEY);

	/**
	 * Gets the mailbox.
	 *
	 * @param scope
	 *            the scope
	 * @param agent
	 *            the agent
	 * @return the mailbox
	 */
	@getter (
			value = MAILBOX,
			initializer = true)
	public GamaMailbox getMailbox(final IScope scope, final IAgent agent) {
		GamaMailbox mailbox = mailboxSlot.get(agent);
		if (mailbox == null) {
			mailbox = createNewMailbox();
			mailboxSlot.set(agent, mailbox);
		}
		return mailbox;
	}

	/**
	 * Sets the mailbox.
	 *
	 * @param agent
	 *            the agent
	 * @param mailbox
	 *            the mailbox
	 */
	@setter (MAILBOX)
	public void setMailbox(final IAgent agent, final GamaMailbox mailbox) {
		// not allowed
	}

	/**
	 * Prim send message.
	 *
	 * @param scope
	 *            the scope
	 * @return the gama message
	 * @throws GamaRuntimeException
	 *             the gama runtime exception
	 */
	@action (
			name = "send",
			args = { @arg (
					name = IKeyword.TO,
					type = IType.NONE,
					optional = true,
					doc = @doc ("The agent, or server, to which this message will be sent to")),
					@arg (
							name = GamaMessage.CONTENTS,
							type = IType.NONE,
							optional = false,
							doc = @doc ("The contents of the message, an arbitrary object")) },
			doc = @doc (
					value = "Action used to send a message (that can be of any kind of object) to an agent or a server.",
					examples = {
							@example ("do send(to: dest, contents: \"This message is sent by \" + name + \" to \" + dest);") }))
	public IMessage primSendMessage(final IScope scope) throws GamaRuntimeException {
		final IAgent sender = scope.getAgent();
		Object receiver = scope.getArg("to", IType.NONE);
		if (receiver == null) { receiver = sender; }
		final Object contents = effectiveContents(scope, scope.getArg(IMessage.CONTENTS, IType.NONE));
		if (contents == null) return null;
		final IMessage message = GamaMessageFactory.create(scope, sender, receiver, contents);
		effectiveSend(scope, message, receiver);
		return message;
	}

	/**
	 * Effective contents.
	 *
	 * @param scope
	 *            the scope
	 * @param contents
	 *            the contents
	 * @return the object
	 */
	protected Object effectiveContents(final IScope scope, final Object contents) {
		return contents;
	}

	/**
	 * Creates the new mailbox.
	 *
	 * @return the gama mailbox
	 */
	protected GamaMailbox createNewMailbox() {
		return new GamaMailbox();
	}

	/**
	 * Effective send.
	 *
	 * @param scope
	 *            the scope
	 * @param message
	 *            the message
	 * @param receiver
	 *            the receiver
	 */
	@SuppressWarnings ({ "rawtypes", "unchecked" })
	protected void effectiveSend(final IScope scope, final IMessage message, final Object receiver) {
		if (receiver instanceof IAgent agent) {
			if (agent.isInstanceOf(SKILL_NAME, false)) {
				final GamaMailbox<IMessage> mailbox = (GamaMailbox<IMessage>) mailboxSlot.get(agent);
				mailbox.addMessage(scope, message);
			}
		} else if (receiver instanceof IList) {
			for (final Object o : ((IList) receiver).iterable(scope)) { effectiveSend(scope, message.copy(scope), o); }
		}
	}
}
