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

import gama.api.GAMA;
import gama.api.compilation.bytecode.BytecodeRuntime;
import gama.api.compilation.bytecode.CompiledStatement;
import gama.api.compilation.bytecode.GamlBytecodeCompiler;
import gama.api.compilation.bytecode.GamlBytecodeCompiler.CompiledSequenceResult;
import gama.api.compilation.descriptions.IDescription;
import gama.api.exceptions.GamaRuntimeException;
import gama.api.gaml.symbols.ISymbol;
import gama.api.kernel.object.IClass;
import gama.api.kernel.object.IObject;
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

	/** Sentinel marking a sequence for which bytecode compilation was attempted and declined. */
	private static final CompiledStatement NO_COMPILED = (s, o) -> null;

	/** Lazily compiled bytecode delegate for this sequence (or {@link #NO_COMPILED} if declined). */
	private volatile CompiledStatement compiled;

	/** Whether {@link #compiled} still requires an {@link gama.api.runtime.scope.ExecutionContext} frame. */
	private volatile boolean compiledNeedsFrame = true;

	/** Whether {@link #compiled} references {@code myself} (used to skip per-agent resetLoopContext in ask loops). */
	private volatile boolean compiledUsesMyself = true;

	// A shared/inherited statement must not retain a generated class (or another model's factory).
	private volatile boolean hasSpeciesBody;

	/** Opt-in for species members whose ordinary execution reaches this sequence's child-body dispatch. */
	public boolean isSpeciesBodyCandidate() { return false; }

	public final void markSpeciesBody() { hasSpeciesBody = true; }

	protected final CompiledSequenceResult speciesBody(final IScope scope) {
		if (!hasSpeciesBody) return null;
		final IObject self = scope.getCurrentObjectOrAgent();
		final IClass owner = self == null ? null : self.getSpecies();
		final IClass model = scope.getModel();
		return owner != null && BytecodeRuntime.isEnabled(owner, model)
				&& owner.getGeneratedFactory() instanceof CompiledStatement.Provider p ? p.bodyFor(this, self, model)
						: null;
	}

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

	/**
	 * Returns true when local variables declared inside this sequence cannot be observed outside its execution,
	 * allowing the bytecode compiler to allocate them in JVM local slots rather than {@code ExecutionContext}.
	 * Extension sequences (such as FSM {@code state}/{@code enter}/{@code exit}, which share locals across blocks or
	 * persist them into {@code state_memory}) return {@code false} so their locals stay in {@code ExecutionContext}.
	 */
	public boolean allowsJvmLocalVariables() {
		final String cls = getClass().getName();
		if (cls.equals("gama.api.gaml.statements.AbstractStatementSequence")
				|| cls.equals("gama.api.gaml.statements.ActionStatement")
				|| cls.equals("gama.api.gaml.statements.AbstractStatementSequenceWithArgs")
				|| cls.equals("gama.gaml.architecture.reflex.ReflexStatement"))
			return true;
		return cls.startsWith("gama.gaml.statements.") && cls.indexOf('.', "gama.gaml.statements.".length()) < 0;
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
	public synchronized void setChildren(final Iterable<? extends ISymbol> commands) {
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
		compiledNeedsFrame = true;
		compiledUsesMyself = true;
		compiled = null;
		hasSpeciesBody = false;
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
	/**
	 * Returns true for statement sequences whose {@link #executeOn(IScope)} simply runs {@link #commands} without
	 * subclass-specific preamble logic (e.g. plain sequences and reflexes). Subclasses like {@code IfStatement},
	 * {@code LoopStatement}, or {@code ActionStatement} return {@code false} so their own {@code privateExecuteIn}
	 * logic is never bypassed.
	 */
	protected boolean supportsCompiledExecuteOn() {
		return getClass() == AbstractStatementSequence.class;
	}

	/** Returns true if the compiled bytecode still requires an ExecutionContext frame. */
	public final boolean isCompiledNeedsFrame() { return compiledNeedsFrame; }

	/** Returns true if the compiled bytecode references {@code myself}. */
	protected final boolean isCompiledUsesMyself() { return compiledUsesMyself; }

	/**
	 * Lazily compiles this sequence to JVM bytecode on first execution when enabled. Thread-safe across parallel
	 * simulations sharing the same compiled model AST.
	 */
	protected final CompiledStatement getOrCompile(final IScope scope) {
		final IObject self = scope.getCurrentObjectOrAgent();
		return getOrCompileForOwner(self == null ? null : self.getSpecies(), scope.getModel());
	}

	/**
	 * Lazily compiles this sequence against an explicit {@code owner} species/class and {@code model}, allowing batch
	 * executors (such as {@code RemoteSequence.executeBatch}) and whole-species step compilers to hoist compilation
	 * outside per-agent loops.
	 */
	public final CompiledStatement getOrCompileForOwner(final IClass owner, final IClass model) {
		if (!BytecodeRuntime.isEnabled(owner, model)) return null;
		CompiledStatement cs = compiled;
		if (cs != null) return cs == NO_COMPILED ? null : cs;
		synchronized (this) {
			cs = compiled;
			if (cs != null) return cs == NO_COMPILED ? null : cs;
			final GamlBytecodeCompiler.CompiledSequenceResult res =
					GamlBytecodeCompiler.compileSequence(this, owner, model);
			if (res == null) {
				compiled = NO_COMPILED;
				return null;
			}
			compiledNeedsFrame = res.needsLocalFrame();
			compiledUsesMyself = res.usesMyself();
			compiled = res.code();
			return res.code();
		}
	}

	@Override
	public Object executeOn(final IScope scope) throws GamaRuntimeException {
		if (supportsCompiledExecuteOn() && !GAMA.isBenchmarking() && !scope.isTracing()) {
			final CompiledSequenceResult body = speciesBody(scope);
			final CompiledStatement cs = body == null ? getOrCompile(scope) : body.code();
			if (cs != null) {
				final boolean pushFrame = needsLocalScope && (body == null ? compiledNeedsFrame : body.needsLocalFrame());
				if (pushFrame) { scope.push(this); }
				try {
					scope.setCurrentSymbol(this);
					return cs.execute(scope, scope.getCurrentObjectOrAgent());
				} catch (final GamaRuntimeException e) {
					e.addContext(this);
					GAMA.reportAndThrowIfNeeded(scope, e, true);
					return null;
				} finally {
					scope.setCurrentSymbol(null);
					if (isTopLevel) { scope.getAndClearReturnStatus(); }
					if (pushFrame) { scope.pop(this); }
				}
			}
		}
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
		if (!GAMA.isBenchmarking() && !scope.isTracing()) {
			final CompiledSequenceResult body = speciesBody(scope);
			final CompiledStatement cs = body == null ? getOrCompile(scope) : body.code();
			if (cs != null) return cs.execute(scope, scope.getCurrentObjectOrAgent());
		}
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
		hasSpeciesBody = false;
		compiled = null;
		if (commands != null) {
			for (IStatement statement : commands) { statement.dispose(); }
			commands = null;
		}
		super.dispose();
	}

}
