/*******************************************************************************************************
 *
 * GlobalVariableExpression.java, in gama.core, is part of the source code of the GAMA modeling and simulation platform
 * (v.2025-03).
 *
 * (c) 2007-2026 UMI 209 UMMISCO IRD/SU & Partners (IRIT, MIAT, ESPACE-DEV, CTU)
 *
 * Visit https://github.com/gama-platform/gama for license information and contacts.
 *
 ********************************************************************************************************/
package gaml.compiler.expressions;

import gama.annotations.constants.IKeyword;
import gama.api.compilation.descriptions.IDescription;
import gama.api.compilation.descriptions.ISpeciesDescription;
import gama.api.compilation.descriptions.ITypeDescription;
import gama.api.compilation.descriptions.IVarDescriptionUser;
import gama.api.compilation.descriptions.IVariableDescription;
import gama.api.compilation.documentation.GamlConstantDocumentation;
import gama.api.compilation.documentation.GamlRegularDocumentation;
import gama.api.compilation.documentation.IGamlDocumentation;
import gama.api.exceptions.GamaRuntimeException;
import gama.api.gaml.GAML;
import gama.api.gaml.expressions.IExpression;
import gama.api.gaml.expressions.IVarExpression;
import gama.api.gaml.types.IType;
import gama.api.runtime.scope.IScope;
import gama.api.utils.collections.ICollector;
import gama.api.utils.prefs.GamaPreferences;

/**
 * The Class GlobalVariableExpression.
 */
public class GlobalVariableExpression extends VariableExpression<Object> implements IVarExpression.Agent<Object> {

	/**
	 * Creates the.
	 *
	 * @param n
	 *            the n
	 * @param type
	 *            the type
	 * @param notModifiable
	 *            the not modifiable
	 * @param world
	 *            the world
	 * @return the i expression
	 */
	public static IExpression<?> create(final String n, final IType<?> type, final boolean notModifiable,
			final IDescription world) {
		final IVariableDescription v = ((ISpeciesDescription) world).getAttribute(n);
		final IExpression<?> exp = v.getFacetExpr(IKeyword.INIT);
		if (exp != null && notModifiable && !v.isFunction()) {
			// AD Addition of a test on whether the variable is a function or not
			if (GamaPreferences.Experimental.CONSTANT_OPTIMIZATION.getValue() && exp.isConst())
				return GAML.getExpressionFactory().createConst(exp.getConstValue(), type, n);
		}
		return new GlobalVariableExpression(n, type, notModifiable, world);
	}

	/**
	 * Instantiates a new global variable expression.
	 *
	 * @param n
	 *            the n
	 * @param type
	 *            the type
	 * @param notModifiable
	 *            the not modifiable
	 * @param world
	 *            the world
	 */
	protected GlobalVariableExpression(final String n, final IType<?> type, final boolean notModifiable,
			final IDescription world) {
		super(n, type, notModifiable, world);
	}

	@Override
	public Category getCategory() { return Category.GLOBAL; }

	@Override
	public boolean isConst() {
		// Allow global variables to report that they are constant if they are noted so (except if they are containers).
		if (type.isContainer()) return false;
		IVariableDescription vd = getDefinitionDescription().getTypeContext().getAttribute(name);
		if (vd == null || vd.isFunction()) return false;
		return isNotModifiable;
	}

	@Override
	public IExpression<?> getOwner() {
		return this.getDefinitionDescription().getModelDescription().getVarExpr(IKeyword.WORLD_AGENT_NAME, false);
	}

	/**
	 * Thread-safe 1-entry inline cache resolving a global variable directly from either the top-level agent or a
	 * micro-agent whose direct host is the top-level agent (eliminating the guaranteed miss on the micro-species map).
	 */
	private record GlobalCache(gama.api.kernel.object.IClass callerCls, gama.api.kernel.object.IClass ownerCls,
			gama.api.gaml.symbols.IVariable var) {}

	private GlobalCache globalCache;

	@Override
	public Object _value(final IScope scope) throws GamaRuntimeException {
		// Parameter configuration has globals but deliberately exposes no self for the simulation fast path.
		if (scope.getSimulation() == null) return scope.getGlobalVarValue(name);
		final gama.api.kernel.object.IObject current = scope.getCurrentObjectOrAgent();
		if (current != null) {
			final gama.api.kernel.object.IClass currentCls = current.getSpecies();
			final GlobalCache cache = globalCache;
			if (cache != null && cache.callerCls == currentCls) {
				if (cache.ownerCls == currentCls) return cache.var.value(scope, current);
				if (current instanceof gama.api.kernel.agent.IAgent agent
						&& agent.getHost() instanceof gama.api.kernel.simulation.ITopLevelAgent top
						&& top.getSpecies() == cache.ownerCls)
					return cache.var.value(scope, top);
			}
			final gama.api.gaml.symbols.IVariable direct = currentCls.getVar(name);
			if (direct != null) {
				globalCache = new GlobalCache(currentCls, currentCls, direct);
				return direct.value(scope, current);
			}
			if (current instanceof gama.api.kernel.agent.IAgent agent
					&& agent.getHost() instanceof gama.api.kernel.simulation.ITopLevelAgent top) {
				final gama.api.kernel.object.IClass ownerCls = top.getSpecies();
				final gama.api.gaml.symbols.IVariable ownerVar = ownerCls.getVar(name);
				if (ownerVar != null) {
					globalCache = new GlobalCache(currentCls, ownerCls, ownerVar);
					return ownerVar.value(scope, top);
				}
			}
		}
		return scope.getGlobalVarValue(name);
	}

	@Override
	public void setVal(final IScope scope, final Object v, final boolean create) throws GamaRuntimeException {
		if (isNotModifiable) return;
		if (scope.getSimulation() == null) {
			scope.setGlobalVarValue(name, v);
			return;
		}
		final gama.api.kernel.object.IObject current = scope.getCurrentObjectOrAgent();
		if (current != null) {
			final gama.api.kernel.object.IClass currentCls = current.getSpecies();
			final GlobalCache cache = globalCache;
			if (cache != null && cache.callerCls == currentCls) {
				if (cache.ownerCls == currentCls) {
					cache.var.setVal(scope, current, v);
					return;
				}
				if (current instanceof gama.api.kernel.agent.IAgent agent
						&& agent.getHost() instanceof gama.api.kernel.simulation.ITopLevelAgent top
						&& top.getSpecies() == cache.ownerCls) {
					cache.var.setVal(scope, top, v);
					return;
				}
			}
		}
		scope.setGlobalVarValue(name, v);
	}

	@Override
	public String getTitle() {
		final IDescription desc = getDefinitionDescription();
		boolean isParameter;
		if (desc != null) {
			IVariableDescription vd = desc.getTypeContext().getAttribute(getName());
			isParameter = vd != null && vd.isParameter();
		} else {
			isParameter = false;
		}
		return "global " + (isParameter ? "parameter" : isNotModifiable ? "constant" : "attribute") + " " + getName()
				+ " of type " + getGamlType().getName();
	}

	@Override
	public IGamlDocumentation getDocumentation() {
		final IDescription desc = getDefinitionDescription();
		if (desc == null) return new GamlConstantDocumentation("Type " + type.getTitle());
		IGamlDocumentation doc = new GamlRegularDocumentation(new StringBuilder());
		final IVariableDescription var = desc.getTypeContext().getAttribute(name);
		doc.append("Type ").append(type.getTitle()).append("<br/>");
		String builtInDoc = null;
		if (var != null) { builtInDoc = var.getBuiltInDoc(); }
		if (builtInDoc != null) { doc.append(builtInDoc).append("<br/>"); }
		doc.append(desc.isBuiltIn() ? "Built in " : builtInDoc == null ? "Defined in " : "Redefined in ")
				.append(desc.getTitle());
		return doc;
	}

	@Override
	public void collectUsedVarsOf(final ITypeDescription species,
			final ICollector<IVarDescriptionUser> alreadyProcessed, final ICollector<IVariableDescription> result) {
		if (alreadyProcessed.contains(this)) return;
		alreadyProcessed.add(this);
		final ITypeDescription sd = this.getDefinitionDescription().getTypeContext();
		if (species.equals(sd)) { result.add(sd.getAttribute(getName())); }
	}

	@Override
	public IExpression<?> resolveAgainst(final IScope scope) {
		return this;
	}

}
