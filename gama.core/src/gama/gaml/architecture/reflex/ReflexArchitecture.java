/*******************************************************************************************************
 *
 * ReflexArchitecture.java, in gama.core, is part of the source code of the GAMA modeling and simulation platform
 * (v.2025-03).
 *
 * (c) 2007-2026 UMI 209 UMMISCO IRD/SU & Partners (IRIT, MIAT, ESPACE-DEV, CTU)
 *
 * Visit https://github.com/gama-platform/gama for license information and contacts.
 *
 ********************************************************************************************************/
package gama.gaml.architecture.reflex;

import java.util.ArrayList;
import java.util.List;

import org.eclipse.emf.common.util.URI;

import gama.annotations.doc;
import gama.annotations.skill;
import gama.annotations.constants.IKeyword;
import gama.annotations.support.IConcept;
import gama.api.GAMA;
import gama.api.compilation.bytecode.BytecodeRuntime;
import gama.api.compilation.bytecode.GamlBytecodeCompiler;
import gama.api.exceptions.GamaRuntimeException;
import gama.api.gaml.statements.IStatement;
import gama.api.gaml.symbols.ISymbol;
import gama.api.kernel.agent.IAgent;
import gama.api.kernel.agent.IPopulation;
import gama.api.kernel.skill.AbstractArchitecture;
import gama.api.runtime.IExecutable;
import gama.api.runtime.scope.IExecutionResult;
import gama.api.runtime.scope.IScope;

/**
 * Written by drogoul Modified on 12 sept. 2010
 *
 * @todo Description
 *
 */
@skill (
		name = IKeyword.REFLEX,
		concept = { IConcept.BEHAVIOR, IConcept.ARCHITECTURE })
@doc ("Represents the default behavioral architecture attached to species of agents if none is specified")
public class ReflexArchitecture extends AbstractArchitecture {

	private static final IStatement[] NO_REFLEXES = new IStatement[0];

	/** The inits. */
	protected List<IStatement> _inits;

	/** The reflexes. */
	protected List<IStatement> _reflexes;

	/** The aborts. */
	protected List<IStatement> _aborts;

	/** Array caches built once from the behavior lists to avoid Iterator allocation on every agent step. */
	private IStatement[] initsArray;
	private IStatement[] reflexesArray;
	private record Dispatch(IStatement[] order, IExecutable code) {}
	private volatile Dispatch dispatch;
	private IStatement[] abortsArray;

	/**
	 * Instantiates a new reflex architecture.
	 */
	public ReflexArchitecture() {}

	/** Returns true if this architecture declares any {@code init} block. */
	public boolean hasInits() { return initsArray != null && initsArray.length > 0; }

	/** Returns the cached array of reflex statements for subclass architectures (e.g. FSM). */
	protected IStatement[] getReflexesArray() { return reflexesArray == null ? NO_REFLEXES : reflexesArray; }

	@Override
	public IStatement[] getPlainReflexes() {
		if (getClass() != ReflexArchitecture.class) return null;
		return getReflexesArray();
	}

	@Override
	public boolean hasAutomaticBehaviors() {
		return getClass() != ReflexArchitecture.class || reflexesArray != null && reflexesArray.length > 0;
	}

	@Override
	public void setChildren(final Iterable<? extends ISymbol> children) {
		clearBehaviors();
		for (final ISymbol c : children) { addBehavior((IStatement) c); }
	}

	/**
	 * Clear behaviors.
	 */
	protected void clearBehaviors() {
		if (_inits != null) { _inits.clear(); }
		_inits = null;
		initsArray = null;
		if (_aborts != null) { _aborts.clear(); }
		_aborts = null;
		abortsArray = null;
		if (_reflexes != null) { _reflexes.clear(); }
		_reflexes = null;
		reflexesArray = null;
		dispatch = null;
	}

	/**
	 * Adds the behavior.
	 *
	 * @param c
	 *            the c
	 */
	public void addBehavior(final IStatement c) {
		switch (c.getKeyword()) {
			case IKeyword.INIT:
				if (_inits == null) { _inits = new ArrayList<>(); }
				_inits.add(0, c);
				initsArray = _inits.toArray(new IStatement[0]);
				return;

			case IKeyword.ABORT:
				if (_aborts == null) { _aborts = new ArrayList<>(); }
				_aborts.add(0, c);
				abortsArray = _aborts.toArray(new IStatement[0]);
				return;
			case IKeyword.REFLEX:
			case IKeyword.TEST:
				if (_reflexes == null) { _reflexes = new ArrayList<>(); }
				_reflexes.add(c);
				reflexesArray = _reflexes.toArray(new IStatement[0]);
				break;
			default:
				;
		}

	}

	@Override
	public Object executeOn(final IScope scope) throws GamaRuntimeException {
		return executeReflexes(scope);
	}

	/**
	 * Execute reflexes.
	 *
	 * @param scope
	 *            the scope
	 * @return the object
	 * @throws GamaRuntimeException
	 *             the gama runtime exception
	 */
	protected final Object executeReflexes(final IScope scope) throws GamaRuntimeException {
		final IStatement[] reflexes = reflexesArray;
		if (reflexes == null) return null;
		// Subclasses call this phase before or after their own policy. Never replace executeOn itself.
		if (reflexes.length > 1 && !GAMA.isBenchmarking() && !scope.isTracing() && scope.getAgent() != null
				&& BytecodeRuntime.isEnabled(scope.getAgent().getSpecies(), scope.getModel())) {
			Dispatch current = dispatch;
			if (current == null || current.order() != reflexes) {
				synchronized (this) {
					current = dispatch;
					if (current == null || current.order() != reflexes) {
						dispatch = current = new Dispatch(reflexes, GamlBytecodeCompiler.compileReflexDispatch(reflexes));
					}
				}
			}
			if (current.code() != null) return current.code().executeOn(scope);
		}
		Object result = null;
		for (int i = 0, n = reflexes.length; i < n; i++) {
			final Object r = scope.executeInCurrentContext(reflexes[i]);
			if (r == IScope.EXECUTION_FAILED) return result;
			result = r;
		}
		return result;
	}

	@Override
	public boolean init(final IScope scope) throws GamaRuntimeException {
		final IStatement[] inits = initsArray;
		if (inits == null) return true;
		for (int i = 0, n = inits.length; i < n; i++) {
			if (scope.executeInCurrentContext(inits[i]) == IScope.EXECUTION_FAILED) return false;
		}
		return true;
	}

	@Override
	public boolean abort(final IScope scope) throws GamaRuntimeException {
		final IStatement[] aborts = abortsArray;
		if (aborts == null) return true;
		for (int i = 0, n = aborts.length; i < n; i++) {
			if (scope.executeInCurrentContext(aborts[i]) == IScope.EXECUTION_FAILED) return false;
		}
		return true;
	}

	@Override
	public void setEnclosing(final ISymbol enclosing) {
		// Nothing to do by default
	}

	@Override
	public void preStep(final IScope scope, final IPopulation<? extends IAgent> gamaPopulation) {}

	@Override
	public void setOrder(final int o) {}

	@Override
	public URI getURI() { return null; }

}
