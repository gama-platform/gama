/*******************************************************************************************************
 *
 * RemoteSequence.java, in gama.core, is part of the source code of the GAMA modeling and simulation platform
 * (v.2025-03).
 *
 * (c) 2007-2026 UMI 209 UMMISCO IRD/SU & Partners (IRIT, MIAT, ESPACE-DEV, CTU)
 *
 * Visit https://github.com/gama-platform/gama for license information and contacts.
 *
 ********************************************************************************************************/
package gama.gaml.statements;

import gama.annotations.constants.IKeyword;
import gama.api.compilation.descriptions.IDescription;
import gama.api.exceptions.GamaRuntimeException;
import gama.api.gaml.statements.AbstractStatementSequence;
import gama.api.gaml.statements.IStatement;
import gama.api.kernel.agent.IAgent;
import gama.api.kernel.object.IObject;
import gama.api.runtime.scope.FlowStatus;
import gama.api.runtime.scope.IScope;
import gama.api.runtime.scope.Invocation;
import gama.api.types.geometry.IShape;

/**
 * The Class RemoteSequence.
 */
public class RemoteSequence extends AbstractStatementSequence implements IStatement.Remote {

	/** Cached flag avoiding {@code "create".equals(getDescription().getKeyword())} on every execution. */
	private final boolean isCreate;

	/**
	 * Instantiates a new remote sequence.
	 *
	 * @param desc
	 *            the desc
	 */
	public RemoteSequence(final IDescription desc) {
		super(desc);
		this.isCreate = desc != null && IKeyword.CREATE.equals(desc.getKeyword());
	}

	@Override
	protected boolean alwaysNeedsLocalScope() { return true; }

	@Override
	public boolean isCreate() { return isCreate; }

	@Override
	public void executeBatch(final IScope scope, final IShape[] agents) throws GamaRuntimeException {
		if (agents == null || agents.length == 0) return;
		executeBatch(scope, agents, 0, agents.length);
	}

	@Override
	public void executeBatch(final IScope scope, final IShape[] agents, final int begin, final int end)
			throws GamaRuntimeException {
		if (agents == null || begin >= end || commands == null || commands.length == 0 || scope.interrupted()) return;
		final int limit = Math.min(end, agents.length);
		// Hoist compilation and benchmarking/tracing checks outside the per-agent loop.
		gama.api.compilation.acceleration.ICompiledStatement cs = null;
		if (!gama.api.GAMA.isBenchmarking() && !scope.isTracing()) {
			IAgent firstLiving = null;
			for (int i = begin; i < limit; i++) {
				if (agents[i] instanceof IAgent a && !a.dead()) {
					firstLiving = a;
					break;
				}
			}
			if (firstLiving == null) return;
			cs = getOrCompileForOwner(firstLiving.getSpecies(), scope.getModel());
		}

		// Fast path: compiled sequence needs neither an ExecutionContext frame nor 'myself', so skip
		// scope.push(this), per-agent resetLoopContext, and per-agent setCurrentSymbol churn entirely.
		if (cs != null && !isCompiledNeedsFrame() && !isCompiledUsesMyself() && !isCreate) {
			scope.setCurrentSymbol(this);
			try {
				for (int i = begin; i < limit; i++) {
					if (scope.interrupted()) { break; }
					final IShape shape = agents[i];
					if (!(shape instanceof IAgent target) || target.dead()) { continue; }
					final boolean pushed = scope.push(target);
					try {
						cs.execute(scope, target);
					} catch (final Exception g) {
						gama.api.GAMA.reportAndThrowIfNeeded(scope,
								g instanceof GamaRuntimeException e ? e : GamaRuntimeException.create(g, scope), true);
					} finally {
						if (pushed) { scope.pop(target); }
					}
					if (scope.interrupted()) {
						if (scope.getAndClearBreakStatus() == FlowStatus.BREAK) { break; }
						scope.getAndClearContinueStatus();
					}
				}
			} finally {
				scope.setCurrentSymbol(null);
			}
			return;
		}

		final IObject caller = scope.getCurrentObjectOrAgent();
		final IAgent callerAgent = scope.getAgent();
		// Push a single ExecutionContext frame for the whole batch and reset it in place per agent,
		// eliminating per-agent Invocation + ExecutionContext allocations and scope.push/pop(this) overhead.
		scope.push(this);
		try {
			if (cs != null) {
				scope.setCurrentSymbol(this);
				try {
					for (int i = begin; i < limit; i++) {
						if (scope.interrupted()) { break; }
						final IShape shape = agents[i];
						if (!(shape instanceof IAgent target) || target.dead()) { continue; }
						if (isCreate && target.equals(caller)) {
							scope.executePassed(this, target, null);
						} else {
							scope.resetLoopContext(this, IKeyword.MYSELF, callerAgent);
							final boolean pushed = scope.push(target);
							try {
								cs.execute(scope, target);
							} catch (final Exception g) {
								gama.api.GAMA.reportAndThrowIfNeeded(scope,
										g instanceof GamaRuntimeException e ? e : GamaRuntimeException.create(g, scope),
										true);
							} finally {
								if (pushed) { scope.pop(target); }
							}
						}
						if (scope.interrupted()) {
							if (scope.getAndClearBreakStatus() == FlowStatus.BREAK) { break; }
							scope.getAndClearContinueStatus();
						}
					}
				} finally {
					scope.setCurrentSymbol(null);
				}
			} else {
				for (int i = begin; i < limit; i++) {
					if (scope.interrupted()) { break; }
					final IShape shape = agents[i];
					if (!(shape instanceof IAgent target) || target.dead()) { continue; }
					if (isCreate && target.equals(caller)) {
						// #3407 edge case: delegate to standard executePassed so outer-agent myself resolution runs.
						scope.executePassed(this, target, null);
					} else {
						scope.resetLoopContext(this, IKeyword.MYSELF, callerAgent);
						final boolean pushed = scope.push(target);
						try {
							for (final IStatement command : commands) {
								final Object result = scope.executeInCurrentContext(command);
								if (result == IScope.EXECUTION_FAILED) { break; }
								final FlowStatus fs = scope.getAndClearContinueStatus();
								if (fs == FlowStatus.CONTINUE) { continue; }
								if (fs != FlowStatus.NORMAL || scope.interrupted()) { break; }
							}
						} finally {
							if (pushed) { scope.pop(target); }
						}
					}
					if (scope.getAndClearBreakStatus() == FlowStatus.BREAK) { break; }
				}
			}
		} finally {
			scope.pop(this);
		}
	}

	/**
	 * Executes a compiled {@code ask} directly over a {@link java.util.List} without copying into a temporary
	 * {@code IAgent[]} array. Handles both frameless/non-{@code myself} bodies (zero frame push) and
	 * framed/{@code myself} bodies (single outer frame reset per agent). Returns {@code false} when the caller must
	 * fall back to array/interpreted execution.
	 */
	public boolean tryExecuteCompiledList(final IScope scope, final java.util.List<?> targets)
			throws GamaRuntimeException {
		final int len = targets == null ? 0 : targets.size();
		if (len == 0 || commands == null || commands.length == 0 || scope.interrupted()) return true;
		if (gama.api.GAMA.isBenchmarking() || scope.isTracing() || isCreate) return false;
		IAgent firstLiving = null;
		final boolean randomAccess = targets instanceof java.util.RandomAccess;
		if (randomAccess) {
			for (int i = 0; i < len; i++) {
				if (targets.get(i) instanceof IAgent a && !a.dead()) {
					firstLiving = a;
					break;
				}
			}
		} else {
			for (final Object o : targets) {
				if (o instanceof IAgent a && !a.dead()) {
					firstLiving = a;
					break;
				}
			}
		}
		if (firstLiving == null) return true;
		final gama.api.compilation.acceleration.ICompiledStatement cs =
				getOrCompileForOwner(firstLiving.getSpecies(), scope.getModel());
		if (cs == null) return false;
		final boolean needsFrame = isCompiledNeedsFrame();
		final boolean usesMyself = isCompiledUsesMyself();
		if (!needsFrame && !usesMyself) {
			scope.setCurrentSymbol(this);
			try {
				if (randomAccess) {
					for (int i = 0; i < len; i++) {
						final Object o = targets.get(i);
						final IAgent target = o instanceof IAgent a ? a : gama.api.gaml.types.Cast.asAgent(scope, o);
						if (target == null || target.dead()) { continue; }
						final boolean pushed = scope.push(target);
						try {
							cs.execute(scope, target);
						} catch (final Exception g) {
							gama.api.GAMA.reportAndThrowIfNeeded(scope,
									g instanceof GamaRuntimeException e ? e : GamaRuntimeException.create(g, scope),
									true);
						} finally {
							if (pushed) { scope.pop(target); }
						}
						if (scope.interrupted()) {
							if (scope.getAndClearBreakStatus() == FlowStatus.BREAK) { break; }
							scope.getAndClearContinueStatus();
							if (scope.interrupted()) { break; }
						}
					}
				} else {
					for (final Object o : targets) {
						final IAgent target = o instanceof IAgent a ? a : gama.api.gaml.types.Cast.asAgent(scope, o);
						if (target == null || target.dead()) { continue; }
						final boolean pushed = scope.push(target);
						try {
							cs.execute(scope, target);
						} catch (final Exception g) {
							gama.api.GAMA.reportAndThrowIfNeeded(scope,
									g instanceof GamaRuntimeException e ? e : GamaRuntimeException.create(g, scope),
									true);
						} finally {
							if (pushed) { scope.pop(target); }
						}
						if (scope.interrupted()) {
							if (scope.getAndClearBreakStatus() == FlowStatus.BREAK) { break; }
							scope.getAndClearContinueStatus();
							if (scope.interrupted()) { break; }
						}
					}
				}
			} finally {
				scope.setCurrentSymbol(null);
			}
			return true;
		}
		final IAgent callerAgent = scope.getAgent();
		scope.push(this);
		try {
			scope.setCurrentSymbol(this);
			// When the body uses 'myself' without declaring escaped frame locals, bind 'myself' once outside the loop.
			if (!needsFrame) { scope.resetLoopContext(this, IKeyword.MYSELF, callerAgent); }
			try {
				if (randomAccess) {
					for (int i = 0; i < len; i++) {
						final Object o = targets.get(i);
						final IAgent target = o instanceof IAgent a ? a : gama.api.gaml.types.Cast.asAgent(scope, o);
						if (target == null || target.dead()) { continue; }
						if (needsFrame) { scope.resetLoopContext(this, IKeyword.MYSELF, callerAgent); }
						final boolean pushed = scope.push(target);
						try {
							cs.execute(scope, target);
						} catch (final Exception g) {
							gama.api.GAMA.reportAndThrowIfNeeded(scope,
									g instanceof GamaRuntimeException e ? e : GamaRuntimeException.create(g, scope),
									true);
						} finally {
							if (pushed) { scope.pop(target); }
						}
						if (scope.interrupted()) {
							if (scope.getAndClearBreakStatus() == FlowStatus.BREAK) { break; }
							scope.getAndClearContinueStatus();
							if (scope.interrupted()) { break; }
						}
					}
				} else {
					for (final Object o : targets) {
						final IAgent target = o instanceof IAgent a ? a : gama.api.gaml.types.Cast.asAgent(scope, o);
						if (target == null || target.dead()) { continue; }
						if (needsFrame) { scope.resetLoopContext(this, IKeyword.MYSELF, callerAgent); }
						final boolean pushed = scope.push(target);
						try {
							cs.execute(scope, target);
						} catch (final Exception g) {
							gama.api.GAMA.reportAndThrowIfNeeded(scope,
									g instanceof GamaRuntimeException e ? e : GamaRuntimeException.create(g, scope),
									true);
						} finally {
							if (pushed) { scope.pop(target); }
						}
						if (scope.interrupted()) {
							if (scope.getAndClearBreakStatus() == FlowStatus.BREAK) { break; }
							scope.getAndClearContinueStatus();
							if (scope.interrupted()) { break; }
						}
					}
				}
			} finally {
				scope.setCurrentSymbol(null);
			}
		} finally {
			scope.pop(this);
		}
		return true;
	}

	/** Sentinel returned by {@link #tryExecuteCompiledSingle} when caller must fall back to interpreted execution. */
	public static final Object NOT_COMPILED_SINGLE = new Object();

	/**
	 * Executes a compiled single-agent {@code ask} directly without {@code scope.executeValue} /
	 * {@code RemoteSequence.executeOn} wrapper overhead. Returns {@link #NOT_COMPILED_SINGLE} only when falling back
	 * to {@code scope.executeValue} is required; otherwise returns the sequence result (which may be {@code null}).
	 */
	public Object tryExecuteCompiledSingle(final IScope scope, final IAgent target)
			throws GamaRuntimeException {
		if (target == null || target.dead() || commands == null || commands.length == 0 || scope.interrupted())
			return null;
		if (gama.api.GAMA.isBenchmarking() || scope.isTracing() || isCreate) return NOT_COMPILED_SINGLE;
		final gama.api.compilation.acceleration.ICompiledStatement cs =
				getOrCompileForOwner(target.getSpecies(), scope.getModel());
		if (cs == null) return NOT_COMPILED_SINGLE;
		if (!isCompiledNeedsFrame() && !isCompiledUsesMyself()) {
			scope.setCurrentSymbol(this);
			final boolean pushed = scope.push(target);
			try {
				return cs.execute(scope, target);
			} catch (final Exception g) {
				gama.api.GAMA.reportAndThrowIfNeeded(scope,
						g instanceof GamaRuntimeException e ? e : GamaRuntimeException.create(g, scope), true);
				return null;
			} finally {
				if (pushed) { scope.pop(target); }
				scope.setCurrentSymbol(null);
				if (scope.interrupted()) {
					scope.getAndClearBreakStatus();
					scope.getAndClearContinueStatus();
				}
			}
		}
		final IAgent callerAgent = scope.getAgent();
		scope.push(this);
		try {
			scope.setCurrentSymbol(this);
			scope.resetLoopContext(this, IKeyword.MYSELF, callerAgent);
			final boolean pushed = scope.push(target);
			try {
				return cs.execute(scope, target);
			} catch (final Exception g) {
				gama.api.GAMA.reportAndThrowIfNeeded(scope,
						g instanceof GamaRuntimeException e ? e : GamaRuntimeException.create(g, scope), true);
				return null;
			} finally {
				if (pushed) { scope.pop(target); }
				scope.setCurrentSymbol(null);
				if (scope.interrupted()) {
					scope.getAndClearBreakStatus();
					scope.getAndClearContinueStatus();
				}
			}
		} finally {
			scope.pop(this);
		}
	}

	@Override
	public Object privateExecuteIn(final IScope scope) throws GamaRuntimeException {
		// The calling agent is handed by the scope, as this sequence is shared by all the simulations and threads
		final Invocation invocation = scope.takeInvocation(this);
		scope.addVarWithValue(IKeyword.MYSELF, invocation == null ? null : invocation.myself());
		if (!gama.api.GAMA.isBenchmarking() && !scope.isTracing()) {
			final gama.api.compilation.acceleration.ICompiledStatement cs = getOrCompile(scope);
			if (cs != null) {
				final Object res = cs.execute(scope, scope.getCurrentObjectOrAgent());
				scope.getAndClearContinueStatus();
				return res;
			}
		}
		Object lastResult = null;
		for (final IStatement command : commands) {
			// Avoid IExecutionResult wrapper allocation on every statement inside remote blocks (e.g. ask/create).
			final Object result = scope.executeInCurrentContext(command);
			if (result == IScope.EXECUTION_FAILED) return lastResult;
			final FlowStatus fs = scope.getAndClearContinueStatus();
			if (fs == FlowStatus.CONTINUE) { continue; }
			if (fs != FlowStatus.NORMAL || scope.interrupted()) return lastResult;
			lastResult = result;
		}
		return lastResult;
	}
}