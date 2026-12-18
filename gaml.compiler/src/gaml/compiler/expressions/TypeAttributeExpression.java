/*******************************************************************************************************
 *
 * TypeAttributeExpression.java, in gama.core, is part of the source code of the GAMA modeling and simulation platform
 * (v.2025-03).
 *
 * (c) 2007-2026 UMI 209 UMMISCO IRD/SU & Partners (IRIT, MIAT, ESPACE-DEV, CTU)
 *
 * Visit https://github.com/gama-platform/gama for license information and contacts.
 *
 ********************************************************************************************************/
package gaml.compiler.expressions;

import gama.api.compilation.descriptions.IDescription;
import gama.api.compilation.descriptions.ITypeDescription;
import gama.api.compilation.descriptions.IVarDescriptionUser;
import gama.api.compilation.descriptions.IVariableDescription;
import gama.api.compilation.documentation.GamlConstantDocumentation;
import gama.api.compilation.documentation.GamlRegularDocumentation;
import gama.api.compilation.documentation.IGamlDocumentation;
import gama.api.exceptions.GamaRuntimeException;
import gama.api.gaml.expressions.IExpression;
import gama.api.gaml.expressions.IVarExpression;
import gama.api.gaml.types.IType;
import gama.api.kernel.object.IObject;
import gama.api.runtime.scope.IScope;
import gama.api.utils.GamlProperties;
import gama.api.utils.collections.ICollector;

/**
 * The Class TypeAttributeExpression.
 */
public class TypeAttributeExpression extends VariableExpression<Object> implements IVarExpression.Agent<Object> {

	/**
	 * Instantiates a new agent variable expression.
	 *
	 * @param n
	 *            the n
	 * @param type
	 *            the type
	 * @param notModifiable
	 *            the not modifiable
	 * @param def
	 *            the def
	 */
	@SuppressWarnings ("rawtypes")
	public TypeAttributeExpression(final String n, final IType type, final boolean notModifiable,
			final IDescription def) {
		super(n, type, notModifiable, def);
	}

	@Override
	public Category getCategory() { return Category.AGENT; }

	@Override
	public IExpression<?> getOwner() {
		return new SelfExpression(this.getDefinitionDescription().getTypeContext().getGamlType());
	}

	/** Thread-safe 1-entry monomorphic inline cache mapping species/class to resolved {@link IVariable}. */
	private record VarCache(gama.api.kernel.object.IClass cls, gama.api.gaml.symbols.IVariable var) {}

	private VarCache varCache;

	@Override
	public Object valueOn(final IScope scope, final IObject target) throws GamaRuntimeException {
		if (target != null && !gama.api.GAMA.isBenchmarking()) {
			final gama.api.kernel.object.IClass cls = target.getSpecies();
			if (cls != null) {
				final VarCache cache = varCache;
				gama.api.gaml.symbols.IVariable v;
				if (cache != null && cache.cls == cls) {
					v = cache.var;
				} else {
					v = cls.getVar(name);
					if (v != null) { varCache = new VarCache(cls, v); }
				}
				if (v != null) {
					final Object direct = v.readDirect(scope, target);
					if (direct != gama.api.gaml.symbols.IVariable.REQUIRES_SCOPE_PUSH) return direct;
				}
			}
		}
		return scope.evaluateValue(this, target);
	}

	@Override
	public Object _value(final IScope scope) throws GamaRuntimeException {
		final gama.api.kernel.object.IObject current = scope.getCurrentObjectOrAgent();
		if (current != null) {
			final gama.api.kernel.object.IClass cls = current.getSpecies();
			final VarCache cache = varCache;
			if (cache != null && cache.cls == cls) return cache.var.value(scope, current);
			final gama.api.gaml.symbols.IVariable v = cls.getVar(name);
			if (v != null) {
				varCache = new VarCache(cls, v);
				return v.value(scope, current);
			}
		}
		return scope.getGlobalVarValue(name);
	}

	@Override
	public void setVal(final IScope scope, final Object v, final boolean create) throws GamaRuntimeException {
		final gama.api.kernel.object.IObject current = scope.getCurrentObjectOrAgent();
		if (current != null) {
			final gama.api.kernel.object.IClass cls = current.getSpecies();
			final VarCache cache = varCache;
			if (cache != null && cache.cls == cls) {
				cache.var.setVal(scope, current, v);
				return;
			}
			final gama.api.gaml.symbols.IVariable var = cls.getVar(name);
			if (var != null) {
				varCache = new VarCache(cls, var);
				var.setVal(scope, current, v);
				return;
			}
		}
		scope.setGlobalVarValue(name, v);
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

	/**
	 * Method collectPlugins()
	 *
	 * @see gama.api.compilation.descriptions.IGamlDescription#collectPlugins(java.util.Set)
	 */
	@Override
	public void collectMetaInformation(final GamlProperties meta) {
		if (getDefinitionDescription().isBuiltIn()) { meta.put(GamlProperties.ATTRIBUTES, getName()); }
	}

	@Override
	public void collectUsedVarsOf(final ITypeDescription species,
			final ICollector<IVarDescriptionUser> alreadyProcessed, final ICollector<IVariableDescription> result) {
		if (alreadyProcessed.contains(this)) return;
		alreadyProcessed.add(this);
		final ITypeDescription sd = this.getDefinitionDescription().getTypeContext();
		if (species.equals(sd) || species.hasParent(sd)) { result.add(sd.getAttribute(getName())); }
	}

	@Override
	public IExpression<?> resolveAgainst(final IScope scope) {
		return this;
	}

}
