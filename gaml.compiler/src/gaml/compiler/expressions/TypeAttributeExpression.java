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

	// Lock-free 4-entry polymorphic inline cache for (IClass -> IVariable) lookup, with ConcurrentHashMap overflow
	// when an expression observes >4 concrete subspecies. Slots are write-once with varN published before volatile clsN.
	private volatile gama.api.kernel.object.IClass cls0, cls1, cls2, cls3;
	private gama.api.gaml.symbols.IVariable var0, var1, var2, var3;
	private volatile java.util.concurrent.ConcurrentHashMap<gama.api.kernel.object.IClass, gama.api.gaml.symbols.IVariable> polyCache;

	private synchronized void cacheVar(final gama.api.kernel.object.IClass cls,
			final gama.api.gaml.symbols.IVariable v) {
		if (cls0 == cls || cls1 == cls || cls2 == cls || cls3 == cls) return;
		if (cls0 == null) {
			var0 = v;
			cls0 = cls;
		} else if (cls1 == null) {
			var1 = v;
			cls1 = cls;
		} else if (cls2 == null) {
			var2 = v;
			cls2 = cls;
		} else if (cls3 == null) {
			var3 = v;
			cls3 = cls;
		} else {
			var map = polyCache;
			if (map == null) {
				map = new java.util.concurrent.ConcurrentHashMap<>(8);
				polyCache = map;
			}
			map.put(cls, v);
		}
	}

	@Override
	public gama.api.gaml.symbols.IVariable resolveVar(final gama.api.kernel.object.IClass cls) {
		if (cls == null) return null;
		if (cls0 == cls) return var0;
		if (cls1 == cls) return var1;
		if (cls2 == cls) return var2;
		if (cls3 == cls) return var3;
		final var map = polyCache;
		if (map != null) {
			final var cached = map.get(cls);
			if (cached != null) return cached;
		}
		final var v = cls.getVar(name);
		if (v != null) { cacheVar(cls, v); }
		return v;
	}

	@Override
	public Object valueOn(final IScope scope, final IObject target) throws GamaRuntimeException {
		if (target != null && !gama.api.GAMA.isBenchmarking()) {
			final gama.api.gaml.symbols.IVariable v = resolveVar(target.getSpecies());
			if (v != null) {
				final Object direct = v.readDirect(scope, target);
				if (direct != gama.api.gaml.symbols.IVariable.REQUIRES_SCOPE_PUSH) return direct;
			}
		}
		return scope.evaluateValue(this, target);
	}

	@Override
	public Object _value(final IScope scope) throws GamaRuntimeException {
		final gama.api.kernel.object.IObject current = scope.getCurrentObjectOrAgent();
		if (current != null) {
			final gama.api.gaml.symbols.IVariable v = resolveVar(current.getSpecies());
			if (v != null) return v.value(scope, current);
		}
		return scope.getGlobalVarValue(name);
	}

	@Override
	public void setVal(final IScope scope, final Object v, final boolean create) throws GamaRuntimeException {
		final gama.api.kernel.object.IObject current = scope.getCurrentObjectOrAgent();
		if (current != null) {
			final gama.api.gaml.symbols.IVariable var = resolveVar(current.getSpecies());
			if (var != null) {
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
