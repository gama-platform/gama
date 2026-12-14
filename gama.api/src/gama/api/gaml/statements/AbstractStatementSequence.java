/*******************************************************************************************************
 *
 * AbstractStatementSequence.java, in gama.api, is part of the source code of the GAMA modeling and simulation platform
 * (v.2025-03).
 *
 * (c) 2007-2026 UMI 209 UMMISCO IRD/SU & Partners (IRIT, MIAT, ESPACE-DEV, CTU)
 *
 * Visit https://github.com/gama-platform/gama for license information and contacts.
 *
 ********************************************************************************************************/
package gama.api.gaml.statements;

import java.util.Arrays;
import java.util.List;

import com.google.common.collect.FluentIterable;

import gama.api.compilation.descriptions.IDescription;
import gama.api.exceptions.GamaRuntimeException;
import gama.api.gaml.symbols.ISymbol;
import gama.api.runtime.scope.IScope;

/**
 * Abstract base class for statements that execute a sequence of child statements.
 * 
 * <p>
 * A statement sequence represents a block of code containing multiple statements that are executed in order. This
 * class manages the execution flow through child statements and provides scope management for entering and leaving
 * code blocks.
 * </p>
 * 
 * <h2>Execution Model</h2>
 * <p>
 * The sequence executes as follows:
 * </p>
 * <ol>
 * <li>Enter a new scope (push onto scope stack)</li>
 * <li>Execute each child statement in order</li>
 * <li>Stop early if any statement requests a break (return, die, etc.)</li>
 * <li>Leave the scope (pop from scope stack)</li>
 * <li>Clear any action-halted status if this is a top-level behavior</li>
 * </ol>
 * 
 * <h2>Top-Level Behaviors</h2>
 * <p>
 * Some sequences are "top-level" behaviors (reflexes, init, state content, etc.). These sequences clear the return
 * status when exiting to prevent return statements from affecting outer scopes.
 * </p>
 * 
 * <h2>Example Usage</h2>
 * <p>
 * In GAML, sequences appear wherever curly braces are used:
 * </p>
 * <pre>
 * {@code
 * reflex move {
 *     // This entire block is an AbstractStatementSequence
 *     point target <- any_location_in(world);
 *     do goto(target: target);
 *     write "Moving to " + target;
 * }
 * }
 * </pre>
 * 
 * @author Alexis Drogoul (alexis.drogoul@ird.fr)
 * @since GAMA 1.0
 * @see AbstractStatement
 * @see IStatement
 */
public class AbstractStatementSequence extends AbstractStatement {

	/** Array of child statements to execute in sequence. */
	protected IStatement[] commands;

	/** Indicates if this sequence is a top-level behavior (reflex, init, etc.). */
	final boolean isTopLevel;

	/**
	 * Whether entering this sequence must push an {@link gama.api.runtime.scope.ExecutionContext} frame.
	 * Computed once in {@link #setChildren(Iterable)}; blocks declaring no local variables skip frame allocation.
	 */
	protected boolean needsLocalScope = true;

	/**
	 * Constructs a new statement sequence.
	 *
	 * @param desc
	 *            the statement description
	 */
	public AbstractStatementSequence(final IDescription desc) {
		super(desc);
		isTopLevel = desc != null && desc.getArtefact().isTopLevel();
	}

	/**
	 * Sets the child statements to execute in this sequence.
	 * 
	 * <p>
	 * Only actual {@link IStatement} children are retained; other symbols are filtered out.
	 * </p>
	 *
	 * @param commands
	 *            the symbols to filter and use as children
	 */
	/**
	 * Subclasses that bind arguments, {@code myself}, or custom locals in their own frame override this to return
	 * {@code true}. Extension and non-core statement sequences default to {@code true} so third-party statements
	 * calling {@code scope.addVarWithValue(...)} keep their own frame.
	 */
	protected boolean alwaysNeedsLocalScope() {
		final String cls = getClass().getName();
		if (cls.equals("gama.api.gaml.statements.AbstractStatementSequence")
				|| cls.equals("gama.gaml.architecture.reflex.ReflexStatement"))
			return false;
		if (cls.startsWith("gama.gaml.statements.") && cls.indexOf('.', "gama.gaml.statements.".length()) < 0)
			return false;
		return true;
	}

	private static boolean mayDeclareEnclosingLocal(final IStatement c) {
		if (c == null) return false;
		if (c.hasFacet(gama.annotations.constants.IKeyword.RETURNS)) return true;
		final String kw = c.getKeyword();
		if (gama.annotations.constants.IKeyword.LET.equals(kw)
				|| gama.annotations.constants.IKeyword.USER_INPUT.equals(kw)
				|| gama.annotations.constants.IKeyword.BENCHMARK.equals(kw)
				|| gama.annotations.constants.IKeyword.ARG.equals(kw))
			return true;
		// Be conservative for third-party/extension statements outside core GAML statement packages.
		final String cls = c.getClass().getName();
		return !cls.startsWith("gama.gaml.") && !cls.startsWith("gama.api.gaml.");
	}

	@Override
	public void setChildren(final Iterable<? extends ISymbol> commands) {
		this.commands = FluentIterable.from(commands).filter(IStatement.class).toArray(IStatement.class);
		if (alwaysNeedsLocalScope()) {
			needsLocalScope = true;
		} else {
			boolean needs = false;
			for (final IStatement c : this.commands) {
				if (mayDeclareEnclosingLocal(c)) {
					needs = true;
					break;
				}
			}
			needsLocalScope = needs;
		}
	}

	/**
	 * Checks if this sequence contains no executable statements.
	 *
	 * @return true if there are no child statements, false otherwise
	 */
	@Override
	public boolean isEmpty() { return commands.length == 0; }

	/**
	 * Executes this sequence with scope management.
	 * 
	 * <p>
	 * This override ensures the scope stack is properly managed even if exceptions occur during execution.
	 * </p>
	 *
	 * @param scope
	 *            the execution scope
	 * @return the result of the last executed statement
	 * @throws GamaRuntimeException
	 *             if execution fails
	 */
	@Override
	public Object executeOn(final IScope scope) throws GamaRuntimeException {
		enterScope(scope);
		try {
			return super.executeOn(scope);
		} finally {
			leaveScope(scope);
		}
	}

	/**
	 * Executes all child statements in sequence.
	 * 
	 * <p>
	 * Statements are executed one by one until either all are complete or one requests early termination (via return,
	 * die, break, etc.). The return value is the result of the last successfully executed statement.
	 * </p>
	 *
	 * @param scope
	 *            the execution scope
	 * @return the result of the last executed statement, or null
	 * @throws GamaRuntimeException
	 *             if any statement fails
	 */
	@Override
	public Object privateExecuteIn(final IScope scope) throws GamaRuntimeException {
		Object lastResult = null;
		for (final IStatement command : commands) {
			// Avoid IExecutionResult wrapper allocation and redundant agent push/pop on every statement in a sequence.
			final Object result = scope.executeInCurrentContext(command);
			if (result == IScope.EXECUTION_FAILED) return lastResult;
			lastResult = result;
		}
		return lastResult;
	}

	/**
	 * Exits this sequence's scope after execution.
	 * 
	 * <p>
	 * For top-level behaviors (reflexes, init, etc.), this method also clears any action-halted status to prevent
	 * return statements from affecting the outer scope.
	 * </p>
	 *
	 * @param scope
	 *            the execution scope
	 */
	public void leaveScope(final IScope scope) {
		// Clears any action_halted status in case we are a top-level behavior
		// (reflex, init, state, etc.)
		if (isTopLevel) { scope.getAndClearReturnStatus(); }
		if (needsLocalScope) { scope.pop(this); }
	}

	/**
	 * Enters this sequence's scope before execution.
	 */
	public void enterScope(final IScope scope) {
		if (needsLocalScope) { scope.push(this); }
	}

	/**
	 * Gets the array of child statements in this sequence.
	 *
	 * @return the child statements
	 */
	public IStatement[] getCommands() { return commands; }

	/**
	 * Returns all child statements for inspection, including non-sequential branches in subclasses.
	 */
	public Iterable<IStatement> getSubStatements() {
		return commands == null ? List.of() : Arrays.asList(commands);
	}

	@Override
	public void dispose() {
		if (commands != null) {
			for (IStatement statement : commands) { statement.dispose(); }
			commands = null;
		}
		super.dispose();
	}

}
