/*******************************************************************************************************
 *
 * BlockAnalyzer.java, in gaml.bytecode.compiler, is part of the source code of the GAMA modeling and simulation platform
 * (v.2025-03).
 *
 * (c) 2007-2026 UMI 209 UMMISCO IRD/SU & Partners (IRIT, MIAT, ESPACE-DEV, CTU)
 *
 * Visit https://github.com/gama-platform/gama for license information and contacts.
 *
 ********************************************************************************************************/
package gaml.bytecode.compiler;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

import gama.annotations.constants.IKeyword;
import gama.api.compilation.IInternalFacets;
import gama.api.compilation.artefacts.IArtefact;
import gama.api.compilation.descriptions.IDescription;
import gama.api.compilation.descriptions.IStatementDescription;
import gama.api.gaml.expressions.IExpression;
import gama.api.gaml.expressions.IOperator;
import gama.api.gaml.expressions.IVarExpression;
import gama.api.gaml.statements.AbstractContainerStatement;
import gama.api.gaml.statements.AbstractStatementSequence;
import gama.api.gaml.statements.ArgStatement;
import gama.api.gaml.statements.IStatement;
import gama.api.gaml.symbols.Arguments;
import gama.api.gaml.types.IType;
import gama.api.kernel.object.IClass;

/**
 * Static pre-analysis pass over an {@link AbstractStatementSequence} prior to JVM bytecode emission.
 *
 * <p>
 * Determines:
 * </p>
 * <ul>
 * <li>Which local variables are declared inside the block ({@code let}, {@code loop}) and their JVM primitive/reference
 * kind.</li>
 * <li>Which local variables <em>escape</em> into fallback statements or expressions (e.g. {@code ask}, {@code create},
 * {@code try}, iterator closures using {@code each}, or extension statements) and therefore must live in
 * {@link gama.api.runtime.scope.ExecutionContext} rather than raw JVM local variable slots.</li>
 * <li>Whether the block needs a scope frame pushed/popped around it ({@code needsLocalFrame}).</li>
 * </ul>
 */
final class BlockAnalyzer {

	/** JVM storage kind for a local variable or expression result. */
	enum JvmKind {
		INT, DOUBLE, BOOL, REF;

		static JvmKind ofType(final IType<?> type) {
			if (type == null) return REF;
			return switch (type.id()) {
				case IType.INT -> INT;
				case IType.FLOAT -> DOUBLE;
				case IType.BOOL -> BOOL;
				default -> REF;
			};
		}

		int slotWidth() { return this == DOUBLE ? 2 : 1; }
	}

	/** Analysis outcome for a statement sequence. */
	record Analysis(Map<String, JvmKind> localKinds, Set<String> escapedLocals, Set<String> isolatedLocals,
			boolean needsLocalFrame, boolean hasFallbackStatement, boolean hasCompilableWork, boolean usesMyself,
			Map<IStatement, Set<String>> dispatchLocalReads) {

		boolean isJvmLocal(final String name) {
			return localKinds.containsKey(name) && !escapedLocals.contains(name);
		}
	}

	private final IClass ownerClass;
	private final IClass modelSpecies;
	private final Map<String, JvmKind> declaredLocals = new HashMap<>();
	private final Set<String> escapedLocals = new HashSet<>();
	/**
	 * Subset of {@link #escapedLocals} whose escape is caused by a name collision (an inner binding shadowing an
	 * outer one, or a pre-declaration reference to the same temp name). Such names MUST NOT be rebound inline by
	 * a compiled branch: the interpreted IfStatement/TryStatement isolates the inner binding in its own
	 * ExecutionContext frame, while an inline emission would leave the inner value visible after the branch and
	 * corrupt the outer binding. Escapes caused purely by fallback-statement reads are NOT isolated: those lets
	 * are already scope-bound by the compiled emission and readable from any fallback statement in the branch.
	 */
	private final Set<String> isolatedLocals = new HashSet<>();
	private final Set<String> activeLexicalScope = new HashSet<>();
	private final Set<String> outerReferencedTemps = new HashSet<>();
	/**
	 * JVM-local temps read by dispatch-only statements (draw, write), per statement. The compiler materializes their
	 * current values into the dispatch's ExecutionContext frame instead of the temps escaping to the enclosing block,
	 * which is what keeps an enclosing loop compilable when its loop var is only read by a draw/write.
	 */
	private final Map<IStatement, Set<String>> dispatchLocalReads = new java.util.IdentityHashMap<>();
	/** Non-null while walking a dispatch-only statement: collect JVM-local reads instead of escaping them. */
	private Set<String> dispatchCollectTarget;
	private final List<IStatement> ifStatements = new ArrayList<>();
	private final List<IStatement> loopStatements = new ArrayList<>();
	private final List<IStatement> tryStatements = new ArrayList<>();
	private final List<IStatement> switchStatements = new ArrayList<>();
	private boolean hasFallbackStatement;
	private boolean hasCompilableWork;
	private boolean usesMyself;

	private BlockAnalyzer(final IClass ownerClass, final IClass modelSpecies) {
		this.ownerClass = ownerClass;
		this.modelSpecies = modelSpecies;
	}

	static Analysis analyze(final AbstractStatementSequence sequence) {
		return analyze(sequence, null, null, null);
	}

	static Analysis analyze(final AbstractStatementSequence sequence, final Map<String, JvmKind> formalParams,
			final IClass ownerClass, final IClass modelSpecies) {
		final BlockAnalyzer analyzer = new BlockAnalyzer(ownerClass, modelSpecies);
		if (formalParams != null) {
			for (final Map.Entry<String, JvmKind> e : formalParams.entrySet()) {
				analyzer.declareLocal(e.getKey(), e.getValue());
			}
		}
		final IStatement[] cmds = sequence.getCommands();
		if (cmds != null) { analyzer.visitStatements(cmds); }
		// Any local that also appeared as an outer temp before declaration (shadowing) must escape.
		for (final String name : analyzer.outerReferencedTemps) {
			if (analyzer.declaredLocals.containsKey(name)) {
				analyzer.escapedLocals.add(name);
				analyzer.isolatedLocals.add(name);
			}
		}
		// Sequences whose locals can be observed externally (e.g. FSM state/enter/exit saving into state_memory)
		// must keep every declared local in ExecutionContext.
		if (!LoweringRules.allowsJvmLocalVariables(sequence)) {
			analyzer.escapedLocals.addAll(analyzer.declaredLocals.keySet());
		}
		// Fixed-point propagation: whenever an if/loop statement will fall back to interpreted execution in
		// GamlBytecodeCompiler, every temp variable referenced anywhere in its facets or subtree must escape into
		// ExecutionContext (which in turn may cause an enclosing loop/if to fall back as well).
		boolean changed = true;
		while (changed) {
			final int before = analyzer.escapedLocals.size();
			for (final IStatement loopStmt : analyzer.loopStatements) {
				if (analyzer.loopWillFallBack(loopStmt)) {
					analyzer.hasFallbackStatement = true;
					final String loopVar = extractLoopVarName(loopStmt);
					if (loopVar != null) { analyzer.escapedLocals.add(loopVar); }
					analyzer.escapeAllTempsInStatement(loopStmt);
				}
			}
			for (final IStatement ifStmt : analyzer.ifStatements) {
				if (analyzer.ifWillFallBack(ifStmt)) {
					analyzer.hasFallbackStatement = true;
					analyzer.escapeAllTempsInStatement(ifStmt);
				}
			}
			for (final IStatement tryStmt : analyzer.tryStatements) {
				if (analyzer.tryWillFallBack(tryStmt)) {
					analyzer.hasFallbackStatement = true;
					analyzer.escapeAllTempsInStatement(tryStmt);
				}
			}
			for (final IStatement swStmt : analyzer.switchStatements) {
				if (analyzer.switchWillFallBack(swStmt)) {
					analyzer.hasFallbackStatement = true;
					analyzer.escapeAllTempsInStatement(swStmt);
				}
			}
			changed = analyzer.escapedLocals.size() > before;
		}
		// Only push a local ExecutionContext frame when this block has a fallback statement or at least one of its
		// own declared locals/parameters escaped (outer temps or iterator `each` variables live in their own frames).
		boolean hasEscapedDeclaredLocal = false;
		for (final String name : analyzer.escapedLocals) {
			if (analyzer.declaredLocals.containsKey(name)) {
				hasEscapedDeclaredLocal = true;
				break;
			}
		}
		final boolean needsFrame = analyzer.hasFallbackStatement || hasEscapedDeclaredLocal;
		return new Analysis(analyzer.declaredLocals, analyzer.escapedLocals, analyzer.isolatedLocals,
				needsFrame, analyzer.hasFallbackStatement, analyzer.hasCompilableWork, analyzer.usesMyself,
				analyzer.dispatchLocalReads);
	}

	private boolean isJvmLocal(final String name) {
		return declaredLocals.containsKey(name) && !escapedLocals.contains(name);
	}

	private boolean ifWillFallBack(final IStatement stmt) {
		if (!(stmt instanceof AbstractStatementSequence ifSeq)) return true;
		if (containsMalformedLetDecl(ifSeq.getCommands())) return true;
		final IStatement alt = findElseBranch(ifSeq);
		if (alt instanceof AbstractStatementSequence altSeq) {
			if (containsMalformedLetDecl(altSeq.getCommands())) return true;
		} else if (alt != null) {
			return true;
		}
		return false;
	}

	/**
	 * True only when {@code commands} directly declares a malformed {@code let} target (valid {@code isolatedLocals}
	 * in an {@code if}/{@code else} branch now compile natively by pushing/popping a branch frame around that branch).
	 */
	private boolean containsMalformedLetDecl(final IStatement[] commands) {
		if (commands == null) return false;
		for (final IStatement s : commands) {
			if (s == null) { continue; }
			if (IKeyword.LET.equals(s.getKeyword())) {
				final IExpression<?> n = s.getFacet(IKeyword.NAME);
				if (!(n instanceof IVarExpression<?> ve) || ve.getCategory() != IVarExpression.Category.TEMP)
					return true;
			}
		}
		return false;
	}

	private boolean tryWillFallBack(final IStatement stmt) {
		if (!(stmt instanceof AbstractStatementSequence trySeq)) return true;
		if (containsEscapedLet(trySeq.getCommands())
				|| containsDirectControlTransfer(trySeq.getCommands(), ownerClass, modelSpecies))
			return true;
		final IStatement catchStmt = findCatchBranch(trySeq);
		if (catchStmt instanceof AbstractStatementSequence catchSeq) {
			if (containsEscapedLet(catchSeq.getCommands())) return true;
		} else if (catchStmt != null) {
			return true;
		}
		return false;
	}

	private boolean switchWillFallBack(final IStatement stmt) {
		if (!(stmt instanceof IStatement.Switch sw) || sw.getSwitchValue() == null) return true;
		final IStatement[] matches = sw.getMatchStatements();
		if (matches != null) {
			for (final IStatement m : matches) {
				if (!(m instanceof AbstractStatementSequence mSeq) || !(m instanceof IStatement.Match)) return true;
				if (containsEscapedOrFallback(mSeq.getCommands())) return true;
			}
		}
		final IStatement def = sw.getDefaultStatement();
		if (def instanceof AbstractStatementSequence defSeq) {
			if (containsEscapedOrFallback(defSeq.getCommands())) return true;
		} else if (def != null) {
			return true;
		}
		return false;
	}

	/**
	 * Returns true if {@code commands} can exit early via {@code return}/{@code break}/{@code continue} or a fallback
	 * statement (which may trigger return/break/continue), so {@code try} delegates to {@code TryStatement} to keep
	 * {@code disableTryMode()} exact on every exit path.
	 */
	static boolean containsDirectControlTransfer(final IStatement[] commands, final IClass ownerClass,
			final IClass modelSpecies) {
		if (commands == null) return false;
		for (final IStatement s : commands) {
			if (s == null || s.getClass() == ArgStatement.class) { continue; }
			final String kw = s.getKeyword();
			if (kw == null) return true;
			switch (kw) {
				case IKeyword.LET, IKeyword.SET -> {}
				case IKeyword.ADD, IKeyword.PUT, IKeyword.REMOVE -> {
					if (!(s instanceof AbstractContainerStatement acs) || !LoweringRules.isCompilableContainer(acs)) return true;
				}
				case IKeyword.DO, IKeyword.RETURN, IKeyword.BREAK, IKeyword.CONTINUE -> {
					return true;
				}
				case IKeyword.IF -> {
					if (s instanceof AbstractStatementSequence seq) {
						if (containsDirectControlTransfer(seq.getCommands(), ownerClass, modelSpecies)) return true;
						final IStatement alt = findElseBranch(seq);
						if (alt instanceof AbstractStatementSequence altSeq
								&& containsDirectControlTransfer(altSeq.getCommands(), ownerClass, modelSpecies))
							return true;
					} else {
						return true;
					}
				}
				case IKeyword.LOOP -> {
					if (s instanceof AbstractStatementSequence seq
							&& containsDirectControlTransfer(seq.getCommands(), ownerClass, modelSpecies))
						return true;
				}
				case IKeyword.TRY -> {
					if (s instanceof AbstractStatementSequence seq) {
						if (containsDirectControlTransfer(seq.getCommands(), ownerClass, modelSpecies)) return true;
						final IStatement c = findCatchBranch(seq);
						if (c instanceof AbstractStatementSequence cSeq
								&& containsDirectControlTransfer(cSeq.getCommands(), ownerClass, modelSpecies))
							return true;
					} else {
						return true;
					}
				}
				default -> {
					return true;
				}
			}
		}
		return false;
	}

	private boolean containsEscapedLet(final IStatement[] commands) {
		if (commands == null) return false;
		for (final IStatement s : commands) {
			if (s == null) { continue; }
			if (IKeyword.LET.equals(s.getKeyword())) {
				final IExpression<?> n = s.getFacet(IKeyword.NAME);
				if (!(n instanceof IVarExpression<?> ve) || !isJvmLocal(ve.getName())) return true;
			}
		}
		return false;
	}

	private boolean loopWillFallBack(final IStatement stmt) {
		if (!(stmt instanceof AbstractStatementSequence loopSeq)) return true;
		final String varName = extractLoopVarName(stmt);
		// Only a shadowing/isolated loop variable forces interpreted LoopStatement; a plain escaped loop variable
		// (e.g. referenced inside an `ask` body) is bound via scope.addVarWithValue per iteration in compiled bytecode.
		if (varName != null && isolatedLocals.contains(varName)) return true;
		final boolean supportedShape = stmt.getFacet(IKeyword.TIMES) != null || stmt.getFacet(IKeyword.WHILE) != null
				|| stmt.getFacet(IKeyword.OVER) != null
				|| (stmt.getFacet(IKeyword.FROM) != null && stmt.getFacet(IKeyword.TO) != null);
		if (!supportedShape) return true;
		return containsEscapedOrFallback(loopSeq.getCommands());
	}

	private boolean containsEscapedOrFallback(final IStatement[] commands) {
		return containsEscapedOrFallback(commands, false);
	}

	private boolean containsEscapedOrFallback(final IStatement[] commands, final boolean inIsolatedBranch) {
		if (commands == null) return false;
		for (final IStatement s : commands) {
			if (s == null || s.getClass() == ArgStatement.class) { continue; }
			final String kw = s.getKeyword();
			if (kw == null) return true;
			switch (kw) {
				case IKeyword.LET -> {
					final IExpression<?> n = s.getFacet(IKeyword.NAME);
					if (!(n instanceof IVarExpression<?> ve)) return true;
					// Inside an if/else branch, emitIf pushes a dedicated branch frame when isolated locals are
					// declared, so shadowing lets stay isolated without forcing an enclosing loop/switch to fall back.
					// Directly inside a loop/switch/try body (inIsolatedBranch == false), an isolated let would
					// corrupt an outer binding and must still fall back.
					if (!inIsolatedBranch && !isJvmLocal(ve.getName()) && isolatedLocals.contains(ve.getName()))
						return true;
				}
				case IKeyword.SET, IKeyword.BREAK, IKeyword.CONTINUE, IKeyword.RETURN -> {}
				// A draw compiles as a native executeDraw dispatch: it cannot transfer control out of the
				// block, and visitStatement already escaped every temp its facets reference.
				case IKeyword.DRAW -> {}
				// A write compiles as a dispatch-only statement (emitWrite): same reasoning as draw.
				case IKeyword.WRITE -> {}
				// Both serial and parallel ask compile as dispatch-only statements (emitAsk / execCompiledAsk*):
				// break/continue/die inside the batch stay batch-local, and visitStatement already escaped every
				// temp the body references.
				case IKeyword.ASK -> {
					if (!(s instanceof IStatement.Ask ask) || ask.getTarget() == null || ask.getSequence() == null)
						return true;
				}
				// A create compiles as a dispatch-only statement (emitCreate / execCompiledCreate): same
				// reasoning as ask; visitStatement already escaped every temp its facets and init block reference.
				case IKeyword.CREATE -> {
					if (!(s instanceof IStatement.Create)) return true;
				}
				case IKeyword.ADD, IKeyword.PUT, IKeyword.REMOVE -> {
					// Binding-aware: a dotted target owned by a still-compiled local is declined (its writeback
					// re-resolves the owner through the scope), which must propagate the enclosing-block fallback.
					if (!(s instanceof AbstractContainerStatement acs)
							|| LoweringRules.containerDeclineReason(acs, this::isJvmLocal) != null) return true;
				}
				case IKeyword.DO -> {
					final IExpression<?> fn = s.getFacet(IInternalFacets.INTERNAL_FUNCTION);
					if (!(fn instanceof IExpression.ActionCall ac)
							|| (GamlBytecodeCompiler.resolveDirectActionCall(ac, ownerClass, modelSpecies) == null
									&& GamlBytecodeCompiler.resolvePrimitiveActionCall(ac, ownerClass,
											modelSpecies) == null))
						return true;
				}
				case "die" -> {
					// A compilable bare `die` is emitted natively with an early-exit tail; a non-compilable
					// one stays a fallback statement and may transfer control out of the block.
					if (!GamlBytecodeCompiler.isNativeDieCompilable(ownerClass)) return true;
				}
				case IKeyword.IF -> {
					if (s instanceof AbstractStatementSequence seq) {
						if (containsMalformedLetDecl(seq.getCommands())
								|| containsEscapedOrFallback(seq.getCommands(), true))
							return true;
						final IStatement alt = findElseBranch(seq);
						if (alt instanceof AbstractStatementSequence altSeq) {
							if (containsMalformedLetDecl(altSeq.getCommands())
									|| containsEscapedOrFallback(altSeq.getCommands(), true))
								return true;
						} else if (alt != null) {
							return true;
						}
					} else {
						return true;
					}
				}
				case IKeyword.LOOP -> {
					if (s instanceof AbstractStatementSequence seq) {
						final String innerVar = extractLoopVarName(s);
						if (innerVar != null && isolatedLocals.contains(innerVar)) return true;
						if (containsEscapedOrFallback(seq.getCommands(), false)) return true;
					} else {
						return true;
					}
				}
				case IKeyword.TRY -> {
					if (tryWillFallBack(s)) return true;
					final AbstractStatementSequence seq = (AbstractStatementSequence) s;
					if (containsEscapedOrFallback(seq.getCommands(), false)) return true;
					final IStatement c = findCatchBranch(seq);
					if (c instanceof AbstractStatementSequence cSeq
							&& containsEscapedOrFallback(cSeq.getCommands(), false))
						return true;
				}
				case IKeyword.SWITCH -> {
					if (switchWillFallBack(s)) return true;
				}
				default -> {
					return true;
				}
			}
		}
		return false;
	}

	private void visitStatements(final IStatement[] commands) {
		if (commands == null) return;
		for (final IStatement stmt : commands) {
			if (stmt != null) { visitStatement(stmt); }
		}
	}

	private void visitStatement(final IStatement stmt) {
		// ArgStatement is compile-time parameter metadata only (privateExecuteIn returns null); never treat it
		// as a fallback statement or escape formal parameter names into ExecutionContext (matches emitStatement).
		// Tested by exact class so UserInputStatement (a non-no-op subclass) stays a fallback statement.
		if (stmt.getClass() == ArgStatement.class) return;
		final String kw = stmt.getKeyword();
		if (kw == null) {
			markFallbackStatement(stmt);
			return;
		}
		switch (kw) {
			case IKeyword.LET -> {
				hasCompilableWork = true;
				final IExpression<?> nameExpr = stmt.getFacet(IKeyword.NAME);
				final IExpression<?> valExpr = stmt.getFacet(IKeyword.VALUE);
				if (valExpr != null) { visitExpression(valExpr, false); }
				if (nameExpr instanceof IVarExpression<?> ve && ve.getCategory() == IVarExpression.Category.TEMP) {
					declareLocal(ve.getName(), JvmKind.ofType(ve.getGamlType()));
				} else if (nameExpr != null) {
					visitExpression(nameExpr, true);
				}
			}
			case IKeyword.SET -> {
				hasCompilableWork = true;
				final IExpression<?> nameExpr = stmt.getFacet(IKeyword.NAME);
				final IExpression<?> valExpr = stmt.getFacet(IKeyword.VALUE);
				if (valExpr != null) { visitExpression(valExpr, false); }
				if (nameExpr instanceof IVarExpression<?> ve) {
					if (GamlBytecodeCompiler.isDotVarAccess(ve)) {
						// Compiled dot-attribute write: owner expression is evaluated in bytecode.
						visitExpression(ve.getOwner(), false);
					} else if (ve.getCategory() != IVarExpression.Category.TEMP
							&& ve.getCategory() != IVarExpression.Category.AGENT
							&& ve.getCategory() != IVarExpression.Category.GLOBAL) {
						visitExpression(nameExpr, true);
					}
				} else if (nameExpr != null) {
					visitExpression(nameExpr, true);
				}
			}
			case IKeyword.IF -> {
				hasCompilableWork = true;
				ifStatements.add(stmt);
				final IExpression<?> cond = stmt.getFacet(IKeyword.CONDITION);
				if (cond != null) { visitExpression(cond, false); }
				if (stmt instanceof AbstractStatementSequence seq) {
					final Set<String> beforeThen = new HashSet<>(activeLexicalScope);
					visitStatements(seq.getCommands());
					activeLexicalScope.retainAll(beforeThen);
					final IStatement alt = findElseBranch(seq);
					if (alt instanceof AbstractStatementSequence altSeq) {
						final Set<String> beforeElse = new HashSet<>(activeLexicalScope);
						visitStatements(altSeq.getCommands());
						activeLexicalScope.retainAll(beforeElse);
					} else if (alt != null) {
						markFallbackStatement(alt);
					}
				}
			}
			case IKeyword.LOOP -> {
				hasCompilableWork = true;
				loopStatements.add(stmt);
				final IExpression<?> times = stmt.getFacet(IKeyword.TIMES);
				final IExpression<?> cond = stmt.getFacet(IKeyword.WHILE);
				final IExpression<?> over = stmt.getFacet(IKeyword.OVER);
				final IExpression<?> from = stmt.getFacet(IKeyword.FROM);
				final IExpression<?> to = stmt.getFacet(IKeyword.TO);
				final IExpression<?> step = stmt.getFacet(IKeyword.STEP);
				if (times != null) { visitExpression(times, false); }
				if (cond != null) { visitExpression(cond, false); }
				if (over != null) { visitExpression(over, false); }
				if (from != null) { visitExpression(from, false); }
				if (to != null) { visitExpression(to, false); }
				if (step != null) { visitExpression(step, false); }

				final Set<String> beforeLoop = new HashSet<>(activeLexicalScope);
				final String loopVar = extractLoopVarName(stmt);
				if (loopVar != null) {
					final JvmKind kind;
					if (from != null && to != null) {
						final boolean isInt = from.getGamlType().id() == IType.INT
								&& to.getGamlType().id() == IType.INT
								&& (step == null || step.getGamlType().id() == IType.INT);
						kind = isInt ? JvmKind.INT : JvmKind.DOUBLE;
					} else if (over != null) {
						kind = JvmKind.ofType(over.getGamlType().getContentType());
					} else {
						kind = JvmKind.REF;
					}
					declareLocal(loopVar, kind);
				}
				if (stmt instanceof AbstractStatementSequence seq) { visitStatements(seq.getCommands()); }
				activeLexicalScope.retainAll(beforeLoop);
			}
			case IKeyword.BREAK, IKeyword.CONTINUE -> hasCompilableWork = true;
			case IKeyword.RETURN -> {
				hasCompilableWork = true;
				final IExpression<?> val = stmt.getFacet(IKeyword.VALUE);
				if (val != null) { visitExpression(val, false); }
			}
			case IKeyword.DO -> {
				final IExpression<?> fn = stmt.getFacet(IInternalFacets.INTERNAL_FUNCTION);
				if (fn instanceof IExpression.ActionCall ac
						&& (GamlBytecodeCompiler.resolveDirectActionCall(ac, ownerClass, modelSpecies) != null
								|| GamlBytecodeCompiler.resolvePrimitiveActionCall(ac, ownerClass,
										modelSpecies) != null)) {
					hasCompilableWork = true;
					visitDirectActionCall(ac);
				} else {
					markFallbackStatement(stmt);
				}
			}
				case IKeyword.ASK -> {
					if (stmt instanceof IStatement.Ask ask && ask.getTarget() != null && ask.getSequence() != null) {
						hasCompilableWork = true;
						visitExpression(ask.getTarget(), false);
						if (ask.getParallel() != null) { visitExpression(ask.getParallel(), false); }
						// Caller locals referenced inside the ask body must live in ExecutionContext.
						escapeAllTempsInStatement(ask.getSequence());
					} else {
						markFallbackStatement(stmt);
					}
				}
				case IKeyword.CREATE -> {
					// Dispatch-only like ask (GamlBytecodeCompiler.emitCreate / BytecodeRuntime.execCompiledCreate):
					// creation and the per-agent init block still run interpreted through the statement itself, but
					// the statement cannot transfer control out of the enclosing block (an init-block die/return
					// only affects the created agents and the compiled dispatch stops on interruption), so a create
					// no longer forces its enclosing loop/if to fall back. Temps read by the facets or the init
					// block escape to ExecutionContext like an ask body's.
					if (stmt instanceof IStatement.Create) {
						hasCompilableWork = true;
						escapeAllTempsInStatement(stmt);
					} else {
						markFallbackStatement(stmt);
					}
				}
				case IKeyword.ADD, IKeyword.PUT, IKeyword.REMOVE -> {
					if (stmt instanceof AbstractContainerStatement acs) {
						final String decline = LoweringRules.containerDeclineReason(acs, this::isJvmLocal);
						if (decline == null) {
							hasCompilableWork = true;
							visitExpression(acs.getContainerExpr(), false);
							if (acs.getIndexExpr() != null) { visitExpression(acs.getIndexExpr(), false); }
							if (acs.getItemExpr() != null) { visitExpression(acs.getItemExpr(), false); }
						} else {
							markFallbackStatement(stmt);
							// The interpreted fallback (and the Issue #1048 writeback it performs) re-resolves a
							// dotted target's owner chain through the scope, so JVM local bindings read there
							// must escape into ExecutionContext; otherwise setVal would read null ("Invalid
							// object : null" startup error). Only the compile-bound owner case needs this;
							// other declines are unrelated to local visibility.
							if ("dot-owner-not-scope-visible".equals(decline)) {
								escapeAllTempsInExpression(acs.getContainerExpr());
							}
						}
					} else {
						markFallbackStatement(stmt);
					}
				}
				case IKeyword.TRY -> {
					if (stmt instanceof AbstractStatementSequence trySeq) {
						hasCompilableWork = true;
						tryStatements.add(stmt);
						final Set<String> beforeTry = new HashSet<>(activeLexicalScope);
						visitStatements(trySeq.getCommands());
						activeLexicalScope.retainAll(beforeTry);
						final IStatement catchStmt = findCatchBranch(trySeq);
						if (catchStmt instanceof AbstractStatementSequence catchSeq) {
							final Set<String> beforeCatch = new HashSet<>(activeLexicalScope);
							visitStatements(catchSeq.getCommands());
							activeLexicalScope.retainAll(beforeCatch);
						} else if (catchStmt != null) {
							markFallbackStatement(catchStmt);
						}
					} else {
						markFallbackStatement(stmt);
					}
				}
				case IKeyword.SWITCH -> {
					if (stmt instanceof IStatement.Switch sw && sw.getSwitchValue() != null) {
						hasCompilableWork = true;
						switchStatements.add(stmt);
						visitExpression(sw.getSwitchValue(), false);
						final IStatement[] matches = sw.getMatchStatements();
						if (matches != null) {
							for (final IStatement m : matches) {
								if (m instanceof AbstractStatementSequence mSeq && m instanceof IStatement.Match) {
									final IExpression<?> mv = m.getFacet(IKeyword.VALUE);
									if (mv != null) {
										if (IKeyword.MATCH.equals(m.getKeyword())) {
											visitExpression(mv, false);
										} else {
											escapeAllTempsInExpression(mv);
										}
									}
									final Set<String> beforeCase = new HashSet<>(activeLexicalScope);
									visitStatements(mSeq.getCommands());
									activeLexicalScope.retainAll(beforeCase);
								} else if (m != null) {
									markFallbackStatement(m);
								}
							}
						}
						final IStatement def = sw.getDefaultStatement();
						if (def instanceof AbstractStatementSequence defSeq) {
							final Set<String> beforeDef = new HashSet<>(activeLexicalScope);
							visitStatements(defSeq.getCommands());
							activeLexicalScope.retainAll(beforeDef);
						} else if (def != null) {
							markFallbackStatement(def);
						}
					} else {
						markFallbackStatement(stmt);
					}
				}
				case "die" -> {
					// Keep the analysis aligned with GamlBytecodeCompiler.emitStatement: a bare `die`
					// is native only when the species' `die` is the built-in PrimitiveStatement.
					if (GamlBytecodeCompiler.isNativeDieCompilable(ownerClass)) {
						hasCompilableWork = true;
					} else {
						markFallbackStatement(stmt);
					}
				}
				case IKeyword.DRAW -> {
					// Dispatch-only compilation: the statement itself still runs interpreted through
					// IScope.executeDraw, whose facet expressions evaluate at runtime against the scope.
					// JVM-local temps it reads no longer escape: the compiler materializes their current
					// values into the dispatch's ExecutionContext frame (see dispatchLocalReads), while
					// scope-resolved names evaluate as before. The draw therefore no longer forces its
					// enclosing construct to fall back — not even when it reads the enclosing loop's var.
					hasCompilableWork = true;
					collectDispatchLocalReads(stmt);
				}
				case IKeyword.WRITE -> {
					// Dispatch-only compilation like draw (GamlBytecodeCompiler.emitWrite): the write still
					// runs interpreted, with its JVM-local reads materialized into the dispatch frame, but
					// it no longer forces its enclosing switch or loop to fall back — a `write` in a switch
					// default branch used to fall the whole switch and, through escape propagation, every
					// loop enclosing it.
					hasCompilableWork = true;
					collectDispatchLocalReads(stmt);
				}
				default -> markFallbackStatement(stmt);
		}
	}

	private void visitDirectActionCall(final IExpression.ActionCall ac) {
		if (!ac.isTargetCurrent() && ac.getTarget() != null) {
			visitExpression(ac.getTarget(), false);
		}
		final IExpression<?>[] argExprs = ac.getArgExprs();
		if (argExprs != null) {
			for (final IExpression<?> e : argExprs) {
				if (e != null) { visitExpression(e, false); }
			}
		}
	}

	/**
	 * Walks a dispatch-only statement (draw, write) with the escape walk, but records the JVM-local temps it reads
	 * instead of escaping them (see dispatchLocalReads). Re-runs on each fixed-point pass replace the entry, so a
	 * temp that stops being a JVM local (escaped elsewhere) drops out.
	 */
	private void collectDispatchLocalReads(final IStatement stmt) {
		final Set<String> reads = new HashSet<>();
		final Set<String> previous = dispatchCollectTarget;
		dispatchCollectTarget = reads;
		try {
			escapeAllTempsInStatement(stmt);
		} finally {
			dispatchCollectTarget = previous;
		}
		if (reads.isEmpty()) {
			dispatchLocalReads.remove(stmt);
		} else {
			dispatchLocalReads.put(stmt, reads);
		}
	}

	private void markFallbackStatement(final IStatement stmt) {
		hasFallbackStatement = true;
		// Any local variable referenced inside a fallback statement (like ask, create, do, write, add, draw, try,
		// switch, extension statements) must be visible in ExecutionContext, so escape every temp in its subtree.
		escapeAllTempsInStatement(stmt);
	}

	private void escapeAllTempsInStatement(final IStatement stmt) {
		if (stmt == null) return;
		escapeAllTempsInDescription(stmt.getDescription());
		// Also walk runtime facets and sub-statements directly (covers synthetic/mock statements without descriptions
		// as well as AskStatement/CreateStatement/TryStatement/IfStatement branches).
		final IExpression<?> nameFacet = stmt.getFacet(IKeyword.NAME);
		final IExpression<?> valFacet = stmt.getFacet(IKeyword.VALUE);
		final IExpression<?> condFacet = stmt.getFacet(IKeyword.CONDITION);
		final IExpression<?> fromFacet = stmt.getFacet(IKeyword.FROM);
		final IExpression<?> toFacet = stmt.getFacet(IKeyword.TO);
		final IExpression<?> stepFacet = stmt.getFacet(IKeyword.STEP);
		final IExpression<?> timesFacet = stmt.getFacet(IKeyword.TIMES);
		final IExpression<?> whileFacet = stmt.getFacet(IKeyword.WHILE);
		final IExpression<?> overFacet = stmt.getFacet(IKeyword.OVER);
		if (nameFacet != null) { escapeAllTempsInExpression(nameFacet); }
		if (valFacet != null) { escapeAllTempsInExpression(valFacet); }
		if (condFacet != null) { escapeAllTempsInExpression(condFacet); }
		if (fromFacet != null) { escapeAllTempsInExpression(fromFacet); }
		if (toFacet != null) { escapeAllTempsInExpression(toFacet); }
		if (stepFacet != null) { escapeAllTempsInExpression(stepFacet); }
		if (timesFacet != null) { escapeAllTempsInExpression(timesFacet); }
		if (whileFacet != null) { escapeAllTempsInExpression(whileFacet); }
		if (overFacet != null) { escapeAllTempsInExpression(overFacet); }
		if (stmt instanceof IStatement.Switch sw) {
			if (sw.getSwitchValue() != null) { escapeAllTempsInExpression(sw.getSwitchValue()); }
			final IStatement[] ms = sw.getMatchStatements();
			if (ms != null) { for (final IStatement m : ms) { escapeAllTempsInStatement(m); } }
			if (sw.getDefaultStatement() != null) { escapeAllTempsInStatement(sw.getDefaultStatement()); }
		}
		if (stmt instanceof AbstractStatementSequence seq) {
			for (final IStatement sub : seq.getSubStatements()) { escapeAllTempsInStatement(sub); }
		}
	}

	private void escapeAllTempsInDescription(final IDescription desc) {
		if (desc == null) return;
		desc.visitFacets((name, expDesc) -> {
			if (expDesc != null && expDesc.getExpression() != null) {
				escapeAllTempsInExpression(expDesc.getExpression());
			}
			return true;
		});
		if (desc instanceof IStatementDescription sd) {
			final Arguments passed = sd.getPassedArgs();
			if (passed != null) {
				passed.forEachFacet((k, expDesc) -> {
					if (expDesc != null && expDesc.getExpression() != null) {
						escapeAllTempsInExpression(expDesc.getExpression());
					}
					return true;
				});
			}
		}
		desc.visitChildren(child -> {
			escapeAllTempsInDescription(child);
			return true;
		});
	}

	private void escapeAllTempsInExpression(final IExpression<?> expr) {
		if (expr == null) return;
		// Walk via findAny first so ActionCallOperator (which also implements IOperator with a non-Operator
		// prototype), BinaryVarOperator, AbstractNAryOperator, UnaryOperator, ListExpression, and MapExpression all
		// expose every nested temp variable uniformly.
		expr.findAny(e -> {
			if (e instanceof IVarExpression<?> ve) {
				if (ve.isEach()) return false;
				final IVarExpression.Category cat = ve.getCategory();
				if (cat == IVarExpression.Category.TEMP) {
					if (dispatchCollectTarget != null) {
						// Walking a dispatch-only statement (draw/write): JVM-local temps are materialized into
						// the dispatch frame by the compiler, so they need not escape; scope-resolved names are
						// looked up at runtime exactly like any other interpreted statement.
						if (isJvmLocal(ve.getName())) { dispatchCollectTarget.add(ve.getName()); }
					} else {
						escapedLocals.add(ve.getName());
					}
				} else if (cat == IVarExpression.Category.MYSELF) {
					usesMyself = true;
				}
			}
			return false;
		});
		if (expr instanceof IOperator<?> op && op.getPrototype() instanceof IArtefact.Operator opProto
				&& opProto.getSignature() != null) {
			final int arity = opProto.getSignature().size();
			for (int i = 0; i < arity; i++) {
				try {
					final IExpression<?> child = op.arg(i);
					if (child != null && child != expr) { escapeAllTempsInExpression(child); }
				} catch (final IndexOutOfBoundsException ignored) {
					break;
				}
			}
		} else if (expr instanceof IExpression.List listExpr) {
			for (final IExpression<?> e : listExpr.getElements()) { escapeAllTempsInExpression(e); }
		} else if (expr instanceof IExpression.Map mapExpr) {
			for (final Map.Entry<IExpression<?>, IExpression<?>> e : mapExpr.getElements().entrySet()) {
				escapeAllTempsInExpression(e.getKey());
				escapeAllTempsInExpression(e.getValue());
			}
		}
	}

	private void visitExpression(final IExpression<?> expr, final boolean forceEscape) {
		if (expr == null) return;
		if (forceEscape) {
			escapeAllTempsInExpression(expr);
			return;
		}
		if (GamlBytecodeCompiler.isSafeCompileTimeConst(expr)) return;
		if (expr instanceof IVarExpression<?> ve) {
			if (ve.isEach()) return;
			if (GamlBytecodeCompiler.isDotVarAccess(ve)) {
				// Dot-attribute read (obj.attr) is compiled directly in bytecode; only owner is evaluated.
				visitExpression(ve.getOwner(), false);
				return;
			}
			final IVarExpression.Category cat = ve.getCategory();
			if (cat == IVarExpression.Category.TEMP) {
				if (!activeLexicalScope.contains(ve.getName())) { outerReferencedTemps.add(ve.getName()); }
				return;
			}
			if (cat == IVarExpression.Category.AGENT || cat == IVarExpression.Category.GLOBAL
					|| cat == IVarExpression.Category.SELF || cat == IVarExpression.Category.SUPER)
				return;
			if (cat == IVarExpression.Category.MYSELF) {
				usesMyself = true;
				return;
			}
			escapeAllTempsInExpression(expr);
			return;
		}
		if (expr instanceof IExpression.ActionCall ac
				&& (GamlBytecodeCompiler.resolveDirectActionCall(ac, ownerClass, modelSpecies) != null
						|| GamlBytecodeCompiler.resolvePrimitiveActionCall(ac, ownerClass, modelSpecies) != null)) {
			visitDirectActionCall(ac);
			return;
		}
		if (expr instanceof IExpression.List listExpr) {
			final IExpression<?>[] elems = listExpr.getElements();
			if (elems != null && elems.length <= GamlBytecodeCompiler.MAX_INLINED_LITERAL_ENTRIES) {
				for (final IExpression<?> e : elems) {
					if (e != null) { visitExpression(e, false); }
				}
				return;
			}
			escapeAllTempsInExpression(expr);
			return;
		}
		if (expr instanceof IExpression.Map mapExpr) {
			final IExpression<?>[] keys = mapExpr.getKeys();
			final IExpression<?>[] vals = mapExpr.getValues();
			if (keys != null && vals != null && keys.length == vals.length
					&& keys.length <= GamlBytecodeCompiler.MAX_INLINED_LITERAL_ENTRIES) {
				for (int i = 0; i < keys.length; i++) {
					if (keys[i] != null) { visitExpression(keys[i], false); }
					if (vals[i] != null) { visitExpression(vals[i], false); }
				}
				return;
			}
			escapeAllTempsInExpression(expr);
			return;
		}
		if (expr instanceof IOperator<?> op && op.getPrototype() instanceof IArtefact.Operator proto) {
			final int arity = proto.getSignature() == null ? 0 : proto.getSignature().size();
			final String opName = op.getName();
			// Short-circuit ternary and boolean operators compiled directly in bytecode:
			if ("?".equals(opName) && arity == 2 && op.arg(1) instanceof IOperator<?> colonOp
					&& ":".equals(colonOp.getName())) {
				visitExpression(op.arg(0), false);
				visitExpression(colonOp.arg(0), false);
				visitExpression(colonOp.arg(1), false);
				return;
			}
			if (("and".equals(opName) || "or".equals(opName)) && arity == 2
					&& op.getGamlType().id() == IType.BOOL) {
				visitExpression(op.arg(0), false);
				visitExpression(op.arg(1), false);
				return;
			}
			// Stage 4A/5 compiled iterator operators: container and body are both compiled in bytecode.
			if (GamlBytecodeCompiler.resolveIteratorKind(op, proto) != null) {
				visitExpression(op.arg(1), false);
				visitExpression(op.arg(2), false);
				return;
			}
			// Stage 2 completeness: native compiled 3-arg and 4-arg fold operators (`reduce` and `scan`):
			// container, optional initial value, and body all execute in caller bytecode without escaping temps.
			if (GamlBytecodeCompiler.isCompilableFoldOperator(op, proto)) {
				visitExpression(op.arg(1), false);
				if (arity == 4) { visitExpression(op.arg(2), false); }
				visitExpression(op.arg(arity - 1), false);
				return;
			}
			// Stage 6A + Stage 2 completeness: generic 3-arg and 4-arg iterator operators: eager args are evaluated in
			// caller bytecode while lazy args are compiled into standalone expressions (so outer temps they read escape).
			if (proto.isIterator() && (arity == 3 || arity == 4) && proto.getHelper() != null
					&& GamlBytecodeCompiler.extractIteratorEachName(op) != null) {
				final boolean[] lazy = proto.getLazyness();
				final boolean arg0Lazy = lazy != null && lazy.length > 0 && lazy[0];
				boolean allPresent = !arg0Lazy;
				for (int i = 1; i < arity && allPresent; i++) {
					if (op.arg(i) == null) { allPresent = false; }
				}
				if (allPresent) {
					for (int i = 1; i < arity; i++) {
						final boolean childLazy = lazy != null ? (i < lazy.length && lazy[i]) : (i == arity - 1);
						visitExpression(op.arg(i), childLazy);
					}
					return;
				}
			}
			// Other iterator operators, operators without a helper, or arity > 4 fall back to
			// IExpression.value(scope), so all temp variables inside them must escape to ExecutionContext.
			if (proto.isIterator() || arity < 1 || arity > 4 || proto.getHelper() == null) {
				escapeAllTempsInExpression(expr);
				return;
			}
			final boolean[] lazy = proto.getLazyness();
			for (int i = 0; i < arity; i++) {
				final IExpression<?> child = op.arg(i);
				final boolean childLazy = lazy != null && i < lazy.length && lazy[i];
				visitExpression(child, childLazy);
			}
			return;
		}
		// Any other expression is evaluated via IExpression.value(scope), so any temp variable inside it must live in
		// ExecutionContext.
		escapeAllTempsInExpression(expr);
	}

	private void declareLocal(final String name, final JvmKind kind) {
		if (!activeLexicalScope.add(name)) {
			// Inner block shadows an already-active local variable of the same name: escape to ExecutionContext
			// and isolate it, so an enclosing if/try branch cannot rebind it inline (see isolatedLocals).
			escapedLocals.add(name);
			isolatedLocals.add(name);
		}
		final JvmKind existing = declaredLocals.get(name);
		if (existing == null) {
			declaredLocals.put(name, kind);
		} else if (existing != kind) {
			// Same local name redeclared with a different type in a sibling block: keep it in ExecutionContext.
			escapedLocals.add(name);
		}
	}

	/** Extracts the else branch of an {@code if} statement without depending on {@code gama.core}. */
	static IStatement findElseBranch(final AbstractStatementSequence ifSeq) {
		final IStatement[] cmds = ifSeq.getCommands();
		final int cmdCount = cmds == null ? 0 : cmds.length;
		int idx = 0;
		for (final IStatement sub : ifSeq.getSubStatements()) {
			if (idx >= cmdCount && IKeyword.ELSE.equals(sub.getKeyword())) return sub;
			idx++;
		}
		return null;
	}

	/** Extracts the catch branch of a {@code try} statement without depending on {@code gama.core}. */
	static IStatement findCatchBranch(final AbstractStatementSequence trySeq) {
		final IStatement[] cmds = trySeq.getCommands();
		final int cmdCount = cmds == null ? 0 : cmds.length;
		int idx = 0;
		for (final IStatement sub : trySeq.getSubStatements()) {
			if (idx >= cmdCount && IKeyword.CATCH.equals(sub.getKeyword())) return sub;
			idx++;
		}
		return null;
	}

	/** Extracts the loop variable name matching {@code LoopStatement}'s convention. */
	static String extractLoopVarName(final IStatement loopStmt) {
		final IDescription desc = loopStmt.getDescription();
		if (desc == null) return null;
		final String name = desc.getName();
		if (name == null) return null;
		if ((desc.hasFacet(IKeyword.TIMES) || desc.hasFacet(IKeyword.WHILE))
				&& name.startsWith(IInternalFacets.INTERNAL))
			return null;
		return name;
	}
}
