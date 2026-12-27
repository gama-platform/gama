/*******************************************************************************************************
 *
 * FIPASkill.java, in gama.extension.fipa, is part of the source code of the GAMA modeling and simulation platform .
 *
 * (c) 2007-2024 UMI 209 UMMISCO IRD/SU & Partners (IRIT, MIAT, TLU, CTU)
 *
 * Visit https://github.com/gama-platform/gama for license information and contacts.
 *
 ********************************************************************************************************/
package gama.extension.fipa;

import static gama.extension.fipa.Performative.accept_proposal;
import static gama.extension.fipa.Performative.agree;
import static gama.extension.fipa.Performative.cancel;
import static gama.extension.fipa.Performative.cfp;
import static gama.extension.fipa.Performative.failure;
import static gama.extension.fipa.Performative.inform;
import static gama.extension.fipa.Performative.propose;
import static gama.extension.fipa.Performative.query;
import static gama.extension.fipa.Performative.refuse;
import static gama.extension.fipa.Performative.reject_proposal;
import static gama.extension.fipa.Performative.request;
import static gama.extension.fipa.Performative.request_when;
import static gama.extension.fipa.Performative.subscribe;

import java.util.Iterator;
import java.util.List;

import gama.annotations.action;
import gama.annotations.doc;
import gama.annotations.getter;
import gama.annotations.optional;
import gama.annotations.skill;
import gama.annotations.variable;
import gama.annotations.vars;
import gama.annotations.support.IConcept;
import gama.api.exceptions.GamaRuntimeException;
import gama.api.gaml.types.GamaMessageType;
import gama.api.gaml.types.IType;
import gama.api.gaml.types.Types;
import gama.api.kernel.agent.IAgent;
import gama.api.runtime.scope.IScope;
import gama.api.types.list.GamaListFactory;
import gama.api.types.list.IList;
import gama.api.types.message.IMessage;
import gama.core.util.messaging.GamaMailbox;
import gama.core.util.messaging.MessagingSkill;

/**
 * Agents capable of communication are equipped with this skill. The FIPA skill supplies agents with primitives to
 * manipulate the Conversation and Message objects.
 */
@doc (
		value = "The fipa skill offers some primitives and built-in variables which enable agent to communicate with each other using the FIPA interaction protocol. ")
@skill (
		name = "fipa",
		concept = { IConcept.FIPA, IConcept.SKILL, IConcept.COMMUNICATION })
@vars ({ @variable (
		name = "conversations",
		type = IType.LIST,
		of = ConversationType.CONV_ID,
		init = "[]",
		doc = @doc ("A list containing the current conversations of agent. Ended conversations are automatically removed from this list.")),
		@variable (
				name = "accept_proposals",
				type = IType.LIST,
				of = IType.MESSAGE,
				doc = @doc ("A list of 'accept_proposal' performative messages in the agent's mailbox")),
		@variable (
				name = "agrees",
				type = IType.LIST,
				of = IType.MESSAGE,
				doc = @doc ("A list of 'agree' performative messages.")),
		@variable (
				name = "cancels",
				type = IType.LIST,
				of = IType.MESSAGE,
				doc = @doc ("A list of 'cancel' performative messages.")),
		@variable (
				name = "cfps",
				type = IType.LIST,
				of = IType.MESSAGE,
				doc = @doc ("A list of 'cfp' (call for proposal) performative messages.")),
		@variable (
				name = "failures",
				type = IType.LIST,
				of = IType.MESSAGE,
				doc = @doc ("A list of 'failure' performative messages.")),
		@variable (
				name = "informs",
				type = IType.LIST,
				of = IType.MESSAGE,
				doc = @doc ("A list of 'inform' performative messages.")),
		@variable (
				name = "proposes",
				type = IType.LIST,
				of = IType.MESSAGE,
				doc = @doc ("A list of 'propose' performative messages .")),
		@variable (
				name = "queries",
				type = IType.LIST,
				of = IType.MESSAGE,
				doc = @doc ("A list of 'query' performative messages.")),
		@variable (
				name = "refuses",
				type = IType.LIST,
				of = IType.MESSAGE,
				doc = @doc ("A list of 'propose' performative messages.")),
		@variable (
				name = "reject_proposals",
				type = IType.LIST,
				of = IType.MESSAGE,
				doc = @doc ("A list of 'reject_proposal' performative messages.")),
		@variable (
				name = "requests",
				type = IType.LIST,
				of = IType.MESSAGE,
				doc = @doc ("A list of 'request' performative messages.")),
		@variable (
				name = "requestWhens",
				type = IType.LIST,
				of = IType.MESSAGE,
				doc = @doc ("A list of 'request-when' performative messages.")),
		@variable (
				name = "subscribes",
				type = IType.LIST,
				of = IType.MESSAGE,
				doc = @doc ("A list of 'subscribe' performative messages.")), })
@SuppressWarnings ({ "unchecked", "rawtypes" })
public class FIPASkill extends MessagingSkill {

	/**
	 * @throws GamaRuntimeException
	 *             Primitive sendMessage. Reads the input arguments, creates an instance of Message then sends it.
	 *
	 * @param args
	 *            contains the properties of the message.
	 *
	 * @return the Action.CommandStatus indicating the success or failure in executing the primitive.
	 *
	 * @throws GamlException
	 *             the gaml exception
	 */
	@action (
			name = "start_conversation",
			doc = @doc (
					value = "Starts a conversation/interaction protocol."))
	public FIPAMessage primStartConversation(final IScope scope,
			@doc ("A list of receiver agents") final Object to,
			@doc ("The content of the message. A list of any GAML type") final Object contents,
			@doc ("A string, representing the message performative") @optional final String performative,
			@doc ("A string representing the name of interaction protocol") @optional final String protocol)
			throws GamaRuntimeException {

		final FIPAMessage message = new FIPAMessage(scope);

		// the parameters shadow the GAML argument names: 'to'/'contents' are untyped here because
		// primSendMessage overrides send with Object arguments and delegates to this method
		final IList receivers = GamaListFactory.castToList(scope, to);
		if (receivers == null || receivers.isEmpty() || receivers.contains(null))
			throw GamaRuntimeException.error("receivers can not be empty or null", scope);
		message.setReceivers(receivers);

		message.setSender(getCurrentAgent(scope));

		if (contents != null) { message.setContents(GamaListFactory.castToList(scope, contents)); }

		if (performative == null) throw GamaRuntimeException.error("performative can not be null", scope);
		message.setPerformative(Performative.valueOf(performative));

		if (message.getPerformative() == null)
			throw GamaRuntimeException.error(performative + " performative is unknown", scope);

		final String protocolName = protocol == null ? FIPAProtocol.Names.no_protocol.name() : protocol;

		MessageBroker.getInstance(scope).scheduleForDelivery(scope, message, protocolName);

		return message;
	}

	@Override
	public FIPAMessage primSendMessage(final IScope scope, final Object to, final Object contents)
			throws GamaRuntimeException {
		return primStartConversation(scope, to, contents, null, null);
	}

	/**
	 * @throws GamaRuntimeException
	 *             Primitive reply. Replies a message. Retrieves the conversation specified by the conversationID input
	 *             argument, the have this conversation handle the replying process.
	 *
	 * @param args
	 *            contains the conversationID, performative and the content of the replied message.
	 *
	 * @return the Action.CommandStatus indicating the success or failure of the primitive.
	 *
	 * @throws GamlException
	 *             the gaml exception
	 */
	@action (
			name = "reply",
			doc = @doc (
					value = "Replies a message. This action should be only used to reply a message in a 'no-protocol' conversation and with a 'user defined performative'. For performatives supported by GAMA (i.e., standard FIPA performatives), please use the 'action' with the same name of 'performative'. For example, to reply a message with a 'request' performative message, the modeller should use the 'request' action."))
	public Object primReplyToMessage(final IScope scope,
			@doc ("The message to be replied") final IMessage message,
			@doc ("The performative of the replying message") final String performative,
			@doc ("The content of the replying message") @optional final IList<Object> contents)
			throws GamaRuntimeException {
		final IList originals = GamaListFactory.castToList(scope, message);
		if (originals == null || originals.size() == 0) throw GamaRuntimeException.error("No message to reply", scope);

		if (performative == null) throw GamaRuntimeException.error("'performative' argument is mandatory", scope);

		return replyMessage(scope, originals, Performative.valueOf(performative), contents);
	}

	/**
	 * @throws GamaRuntimeException
	 *             Retrieves a list of currently active conversations.
	 *
	 * @return a list of currently active conversations.
	 */
	@getter ("conversations")
	public List<Conversation> getConversations(final IAgent agent) throws GamaRuntimeException {
		// #2568 Make sure that all messages are retrieved before the conversations are read
		this.getMessages(agent.getScope(), agent);
		return MessageBroker.getInstance(agent.getScope()).getConversationsFor(agent);
	}

	/**
	 * @throws GamaRuntimeException
	 * @throws GamaRuntimeException
	 *             Reply message.
	 *
	 * @param originals
	 *            the originals
	 * @param performative
	 *            the performative
	 * @param content
	 *            the content
	 *
	 * @throws GamlException
	 *             the gaml exception
	 */
	private Object replyMessage(final IScope scope, final IList<FIPAMessage> originals, final Performative performative,
			final IList content) throws GamaRuntimeException {
		for (final FIPAMessage original : originals) {
			original.setUnread(false);
			final IAgent receiver = original.getSender();
			final IList<IAgent> receivers = GamaListFactory.create(Types.AGENT);
			receivers.add(receiver);
			final Conversation conv = original.getConversation();
			FIPAMessage message = new FIPAMessage(getCurrentAgent(scope), receivers, content, performative, conv);
			MessageBroker.getInstance(scope).scheduleForDelivery(scope, message);

		}
		return originals;
	}

	/**
	 * Prim accept proposal.
	 *
	 * @param args
	 *            the args
	 *
	 * @return the command status
	 *
	 * @throws GamlException
	 *             the gaml exception
	 */
	@action (
			name = "accept_proposal",
			doc = @doc ("Replies a message with an 'accept_proposal' performative message."))
	public Object primAcceptProposal(final IScope scope,
			@doc ("The message to be replied") final IMessage message,
			@doc ("The content of the replying message") final IList<Object> contents)
			throws GamaRuntimeException {
		final IList originals = GamaListFactory.castToList(scope, message);
		if (originals == null || originals.size() == 0) throw GamaRuntimeException.error("No message to reply", scope);

		return replyMessage(scope, originals, accept_proposal, contents);
	}

	/**
	 * Prim agree.
	 *
	 * @param args
	 *            the args
	 *
	 * @return the command status
	 *
	 * @throws GamlException
	 *             the gaml exception
	 */
	@action (
			name = "agree",
			doc = @doc ("Replies a message with an 'agree' performative message. Protocol validity is checked before sending, including earlier replies still queued for delivery; a reply after refusal or completion is rejected immediately."))
	public Object primAgree(final IScope scope,
			@doc ("The message to be replied") final IMessage message,
			@doc ("The content of the replying message") final IList<Object> contents)
			throws GamaRuntimeException {
		final IList originals = GamaListFactory.castToList(scope, message);
		if (originals == null || originals.size() == 0) return null;

		return replyMessage(scope, originals, agree, contents);
	}

	/**
	 * Prim cancel.
	 *
	 * @param args
	 *            the args
	 *
	 * @return the command status
	 *
	 * @throws GamlException
	 *             the gaml exception
	 */
	@action (
			name = "cancel",
			doc = @doc ("Replies a message with a 'cancel' peformative message."))
	public Object primCancel(final IScope scope,
			@doc ("The message to be replied") final IMessage message,
			@doc ("The content of the replying message") final IList<Object> contents)
			throws GamaRuntimeException {
		final IList originals = GamaListFactory.castToList(scope, message);
		if (originals == null || originals.size() == 0) throw GamaRuntimeException.error("No message to reply", scope);

		return replyMessage(scope, originals, cancel, contents);
	}

	/**
	 * Prim cfp.
	 *
	 * @param args
	 *            the args
	 *
	 * @return the command status
	 *
	 * @throws GamlException
	 *             the gaml exception
	 */
	@action (
			name = "cfp",
			doc = @doc ("Replies a message with a 'cfp' performative message."))
	public Object primCfp(final IScope scope,
			@doc ("The message to be replied") final IMessage message,
			@doc ("The content of the replying message") final IList<Object> contents)
			throws GamaRuntimeException {
		final IList originals = GamaListFactory.castToList(scope, message);
		if (originals == null || originals.size() == 0) throw GamaRuntimeException.error("No message to reply", scope);

		return replyMessage(scope, originals, cfp, contents);
	}

	/**
	 * Prim end.
	 *
	 * @param args
	 *            the args
	 *
	 * @return the command status
	 *
	 * @throws GamlException
	 *             the gaml exception
	 */
	@action (
			name = "end_conversation",
			doc = @doc ("""
					Reply a message with an 'end_conversation' peprformative message. This message marks the end of a conversation. \
					In a 'no-protocol' conversation, it is the responsible of the modeler to explicitly send this message to mark the end of a conversation/interaction protocol. \
					Please note that if the contents of the messages of the conversation are not read, then this command has no effect (i.e. it  must be read by at least one of the agents in the conversation)"""))
	public Object primEndConversation(final IScope scope,
			@doc ("The message to be replied") final IMessage message,
			@doc ("The content of the replying message") final IList<Object> contents)
			throws GamaRuntimeException {
		final IList originals = GamaListFactory.castToList(scope, message);
		if (originals == null || originals.size() == 0) throw GamaRuntimeException.error("No message to reply", scope);

		return replyMessage(scope, originals, Performative.end_conversation, contents);
	}

	/**
	 * Prim failure.
	 *
	 * @param args
	 *            the args
	 *
	 * @return the command status
	 *
	 * @throws GamlException
	 *             the gaml exception
	 */
	@action (
			name = "failure",
			doc = @doc ("Replies a message with a 'failure' performative message."))
	public Object primFailure(final IScope scope,
			@doc ("The message to be replied") final IMessage message,
			@doc ("The content of the replying message") final IList<Object> contents)
			throws GamaRuntimeException {
		final IList originals = GamaListFactory.castToList(scope, message);
		if (originals == null || originals.size() == 0) throw GamaRuntimeException.error("No message to reply", scope);

		return replyMessage(scope, originals, failure, contents);
	}

	/**
	 * Prim inform.
	 *
	 * @param args
	 *            the args
	 *
	 * @return the command status
	 *
	 * @throws GamlException
	 *             the gaml exception
	 */
	@action (
			name = "inform",
			doc = @doc ("Replies a message with an 'inform' performative message."))
	public Object primInform(final IScope scope,
			@doc ("The message to be replied") final IMessage message,
			@doc ("The content of the replying message") final IList<Object> contents)
			throws GamaRuntimeException {
		final IList originals = GamaListFactory.castToList(scope, message);
		if (originals == null || originals.size() == 0) throw GamaRuntimeException.error("No message to reply", scope);

		return replyMessage(scope, originals, inform, contents);
	}

	/**
	 * Prim propose.
	 *
	 * @param args
	 *            the args
	 *
	 * @return the command status
	 *
	 * @throws GamlException
	 *             the gaml exception
	 */
	@action (
			name = "propose",
			doc = @doc ("Replies a message with a 'propose' performative message."))
	public Object primPropose(final IScope scope,
			@doc ("The message to be replied") final IMessage message,
			@doc ("The content of the replying message") final IList<Object> contents)
			throws GamaRuntimeException {
		final IList originals = GamaListFactory.castToList(scope, message);
		if (originals == null || originals.size() == 0) throw GamaRuntimeException.error("No message to reply", scope);

		return replyMessage(scope, originals, propose, contents);
	}

	/**
	 * Prim query.
	 *
	 * @param args
	 *            the args
	 *
	 * @return the command status
	 *
	 * @throws GamlException
	 *             the gaml exception
	 */
	@action (
			name = "query",
			doc = @doc ("Replies a message with a 'query' performative message."))
	public Object primQuery(final IScope scope,
			@doc ("The message to be replied") final IMessage message,
			@doc ("The content of the replying message") final IList<Object> contents)
			throws GamaRuntimeException {
		final IList originals = GamaListFactory.castToList(scope, message);
		if (originals == null || originals.size() == 0) throw GamaRuntimeException.error("No message to reply", scope);

		return replyMessage(scope, originals, query, contents);
	}

	/**
	 * Prim refuse.
	 *
	 * @param args
	 *            the args
	 *
	 * @return the command status
	 *
	 * @throws GamlException
	 *             the gaml exception
	 */
	@action (
			name = "refuse",
			doc = @doc ("Replies a message with a 'refuse' performative message."))
	public Object primRefuse(final IScope scope,
			@doc ("The message to be replied") final IMessage message,
			@doc ("The contents of the replying message") final IList<Object> contents)
			throws GamaRuntimeException {
		final IList originals = GamaListFactory.castToList(scope, message);
		if (originals == null || originals.size() == 0) throw GamaRuntimeException.error("No message to reply", scope);

		return replyMessage(scope, originals, refuse, contents);
	}

	/**
	 * Prim reject proposal.
	 *
	 * @param args
	 *            the args
	 *
	 * @return the command status
	 *
	 * @throws GamlException
	 *             the gaml exception
	 */
	@action (
			name = "reject_proposal",
			doc = @doc ("Replies a message with a 'reject_proposal' performative message."))
	public Object primRejectProposal(final IScope scope,
			@doc ("The message to be replied") final IMessage message,
			@doc ("The content of the replying message") final IList<Object> contents)
			throws GamaRuntimeException {
		final IList originals = GamaListFactory.castToList(scope, message);
		if (originals == null || originals.size() == 0) throw GamaRuntimeException.error("No message to reply", scope);

		return replyMessage(scope, originals, reject_proposal, contents);
	}

	/**
	 * Prim request.
	 *
	 * @param args
	 *            the args
	 *
	 * @return the command status
	 *
	 * @throws GamlException
	 *             the gaml exception
	 */
	@action (
			name = "request",
			doc = @doc ("Replies a message with a 'request' performative message."))
	public Object primRequest(final IScope scope,
			@doc ("The message to be replied") final IMessage message,
			@doc ("The content of the replying message") final IList<Object> contents)
			throws GamaRuntimeException {
		final IList originals = GamaListFactory.castToList(scope, message);
		if (originals == null || originals.size() == 0) throw GamaRuntimeException.error("No message to reply", scope);

		return replyMessage(scope, originals, request, contents);
	}

	/**
	 * Prim subscribe.
	 *
	 * @param args
	 *            the args
	 *
	 * @return the command status
	 *
	 * @throws GamlException
	 *             the gaml exception
	 */
	@action (
			name = "subscribe",
			doc = @doc ("Replies a message with a 'subscribe' performative message."))
	public Object primSubscribe(final IScope scope,
			@doc ("The message to be replied") final IMessage message,
			@doc ("The content of the replying message") final IList<Object> contents)
			throws GamaRuntimeException {
		final IList originals = GamaListFactory.castToList(scope, message);
		if (originals == null || originals.size() == 0) throw GamaRuntimeException.error("No message to reply", scope);

		return replyMessage(scope, originals, subscribe, contents);

	}

	/**
	 * Gets the messages.
	 *
	 * @return the messages
	 */
	// @getter ("messages")
	private IList<FIPAMessage> getMessages(final IScope scope, final IAgent agent) {
		final IList<FIPAMessage> result = MessageBroker.getInstance(scope).getMessagesFor(agent);
		final List<FIPAMessage> received = MessageBroker.getInstance(scope).deliverMessagesFor(scope, agent);
		result.addAll(received);
		for (final Iterator<FIPAMessage> it = result.iterator(); it.hasNext();) {
			final FIPAMessage m = it.next();
			if (!m.isUnread()) { it.remove(); }
		}

		return result;
	}

	@Override
	@getter (
			value = MAILBOX,
			initializer = true)
	public GamaMailbox<FIPAMessage> getMailbox(final IScope scope, final IAgent agent) {
		final GamaMailbox<FIPAMessage> mailbox = super.getMailbox(scope, agent);
		mailbox.clear();
		mailbox.addAll(getMessages(scope, agent));
		return mailbox;
	}

	/**
	 * Gets the accept proposal msgs.
	 *
	 * @return the accept proposal msgs
	 */
	@getter ("accept_proposals")
	public IList<FIPAMessage> getAcceptProposalMsgs(final IScope scope, final IAgent agent) {
		return filter(scope, agent, accept_proposal);
	}

	/**
	 * Gets the agree msgs.
	 *
	 * @return the agree msgs
	 */
	@getter ("agrees")
	public IList<FIPAMessage> getAgreeMsgs(final IScope scope, final IAgent agent) {
		return filter(scope, agent, agree);
	}

	/**
	 * Gets the cancel msgs.
	 *
	 * @return the cancel msgs
	 */
	@getter ("cancels")
	public IList<FIPAMessage> getCancelMsgs(final IScope scope, final IAgent agent) {
		return filter(scope, agent, cancel);
	}

	/**
	 * Gets the cfp msgs.
	 *
	 * @return the cfp msgs
	 */
	@getter ("cfps")
	public IList<FIPAMessage> getCfpMsgs(final IScope scope, final IAgent agent) {
		return filter(scope, agent, cfp);
	}

	/**
	 * Gets the failure msgs.
	 *
	 * @return the failure msgs
	 */
	@getter ("failures")
	public IList<FIPAMessage> getFailureMsgs(final IScope scope, final IAgent agent) {
		return filter(scope, agent, failure);
	}

	/**
	 * Gets the inform msgs.
	 *
	 * @return the inform msgs
	 */
	@getter ("informs")
	public IList<FIPAMessage> getInformMsgs(final IScope scope, final IAgent agent) {
		return filter(scope, agent, inform);
	}

	/**
	 * Gets the propose msgs.
	 *
	 * @return the propose msgs
	 */
	@getter ("proposes")
	public IList<FIPAMessage> getProposeMsgs(final IScope scope, final IAgent agent) {
		return filter(scope, agent, propose);
	}

	/**
	 * Gets the query msgs.
	 *
	 * @return the query msgs
	 */
	@getter ("queries")
	public IList<FIPAMessage> getQueryMsgs(final IScope scope, final IAgent agent) {
		return filter(scope, agent, query);
	}

	/**
	 * Gets the refuses msgs.
	 *
	 * @return the refuses msgs
	 */
	@getter ("refuses")
	public IList<FIPAMessage> getRefusesMsgs(final IScope scope, final IAgent agent) {
		return filter(scope, agent, refuse);
	}

	/**
	 * Gets the reject proposal msgs.
	 *
	 * @return the reject proposal msgs
	 */
	@getter ("reject_proposals")
	public IList<FIPAMessage> getRejectProposalMsgs(final IScope scope, final IAgent agent) {
		return filter(scope, agent, reject_proposal);
	}

	/**
	 * Gets the request msgs.
	 *
	 * @return the request msgs
	 */
	@getter ("requests")
	public IList<FIPAMessage> getRequestMsgs(final IScope scope, final IAgent agent) {
		return filter(scope, agent, request);
	}

	/**
	 * Gets the request when msgs.
	 *
	 * @return the request when msgs
	 */
	@getter ("requestWhens")
	public IList<FIPAMessage> getRequestWhenMsgs(final IScope scope, final IAgent agent) {
		return filter(scope, agent, request_when);
	}

	/**
	 * Gets the subscribe msgs.
	 *
	 * @return the subscribe msgs
	 */
	@getter ("subscribes")
	public IList<FIPAMessage> getSubscribeMsgs(final IScope scope, final IAgent agent) {
		return filter(scope, agent, subscribe);
	}

	/**
	 * Filter.
	 *
	 * @param performative
	 *            the performative
	 *
	 * @return the gama list< i message>
	 */
	private IList<FIPAMessage> filter(final IScope scope, final IAgent agent, final Performative performative) {
		final IList<FIPAMessage> inBox = getMessages(scope, agent);
		if (inBox.isEmpty()) return GamaListFactory.getEmptyList();
		final IList<FIPAMessage> result = GamaListFactory.create(scope.getType(GamaMessageType.MESSAGE_STR));
		for (final FIPAMessage m : inBox) {
			final boolean unread = m.isUnread();
			final Performative mperf = m.getPerformative();
			if (unread && mperf == performative) { result.add(m); }
		}
		return result;
	}

}
