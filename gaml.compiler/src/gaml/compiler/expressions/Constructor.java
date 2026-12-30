/*******************************************************************************************************
 *
 * ActionCallOperator.java, in gaml.compiler, is part of the source code of the GAMA modeling and simulation platform
 * (v.2025-03).
 *
 * (c) 2007-2026 UMI 209 UMMISCO IRD/SU & Partners (IRIT, MIAT, ESPACE-DEV, CTU)
 *
 * Visit https://github.com/gama-platform/gama for license information and contacts.
 *
 ********************************************************************************************************/
package gaml.compiler.expressions;

import java.util.Collections;
import java.util.HashMap;
import java.util.function.Predicate;

import gama.api.compilation.artefacts.IArtefact;
import gama.api.compilation.descriptions.ITypeDescription;
import gama.api.compilation.descriptions.IVarDescriptionUser;
import gama.api.compilation.descriptions.IVariableDescription;
import gama.api.compilation.documentation.IGamlDocumentation;
import gama.api.exceptions.GamaRuntimeException;
import gama.api.gaml.expressions.IExpression;
import gama.api.gaml.expressions.IOperator;
import gama.api.gaml.symbols.Arguments;
import gama.api.gaml.types.IType;
import gama.api.kernel.object.IClass;
import gama.api.kernel.object.IObject;
import gama.api.runtime.scope.IScope;
import gama.api.utils.StringUtils;
import gama.api.utils.collections.ICollector;

/**
 * ActionCallOperator. An operator that wraps a primitive or an action.
 *
 * @author drogoul 4 sept. 07
 */

public class Constructor implements IOperator<IObject> {

	/** The target. */
	final ITypeDescription target;

	/** The target class. */
	IClass targetClass;

	/** The parameters. */
	final Arguments parameters;

	/** The is class. */
	boolean computed;

	/**
	 * @param species
	 * @param argumentsForConstructor
	 * @param class1
	 */
	public Constructor(final ITypeDescription species, final Arguments parameters) {
		this.target = species;
		this.parameters = parameters;
	}

	@Override
	public String getName() { return target.getName(); }

	@Override
	public IObject value(final IScope scope) throws GamaRuntimeException {
		if (!computed) {
			targetClass =
					target.isClass() ? scope.getModel().getClass(getName()) : scope.getModel().getSpecies(getName());
			computed = true;
		}
		if (targetClass == null) return null;
		return targetClass.createInstance(scope, getRuntimeArgs(scope));
	}

	/**
	 * Gets the runtime args.
	 *
	 * @param scope
	 *            the scope
	 * @return the runtime args
	 */
	public java.util.Map<String, Object> getRuntimeArgs(final IScope scope) {
		if (parameters == null) return Collections.emptyMap();
		java.util.Map<String, Object> args = new HashMap<>();
		parameters.forEachArgument((k, v) -> {
			args.put(k, v.getExpression().value(scope));
			return true;
		});
		return args;
	}

	@Override
	public boolean isConst() { return false; }

	@Override
	public String getTitle() {
		final StringBuilder sb = new StringBuilder(50);
		sb.append("constructor for class ").append(getName());
		return sb.toString();

	}

	@Override
	public IGamlDocumentation getDocumentation() { return target.getDocumentation(); }

	@Override
	public String getDefiningPlugin() { return target.getDefiningPlugin(); }

	@Override
	public String serializeToGaml(final boolean includingBuiltIn) {
		final StringBuilder sb = new StringBuilder(128).append(getName()).append("(");
		argsToGaml(sb, includingBuiltIn);
		sb.append(")");
		return sb.toString();
	}

	/**
	 * Args to gaml.
	 *
	 * @param sb
	 *            the sb
	 * @param includingBuiltIn
	 *            the including built in
	 * @return the string
	 */
	protected String argsToGaml(final StringBuilder sb, final boolean includingBuiltIn) {
		if (parameters == null || parameters.isEmpty()) return "";
		parameters.forEachFacet((name, expr) -> {
			if (StringUtils.isGamaNumber(name)) {
				sb.append(expr.serializeToGaml(false));
			} else {
				sb.append(name).append(":").append(expr.serializeToGaml(includingBuiltIn));
			}
			sb.append(", ");
			return true;
		});
		if (sb.length() > 0) { sb.setLength(sb.length() - 2); }
		return sb.toString();
	}

	/**
	 * Collect used vars of.
	 *
	 * @param species
	 *            the species
	 * @param alreadyProcessed
	 *            the already processed
	 * @param result
	 *            the result
	 */
	@Override
	public void collectUsedVarsOf(final ITypeDescription species,
			final ICollector<IVarDescriptionUser> alreadyProcessed, final ICollector<IVariableDescription> result) {
		if (alreadyProcessed.contains(this)) return;
		alreadyProcessed.add(this);
		IVariableDescription vd = species.getAttribute(getName());
		if (vd != null) { result.add(vd); }
		if (parameters != null) {
			parameters.forEachFacet((name, exp) -> {
				final IExpression<?> expression = exp.getExpression();
				if (expression != null) { expression.collectUsedVarsOf(species, alreadyProcessed, result); }
				return true;
			});
		}
	}

	@Override
	public void setName(final String newName) {}

	@Override
	public IType<?> getGamlType() { return target.getGamlType(); }

	@Override
	public void dispose() {
		if (parameters != null) { parameters.dispose(); }
	}

	@Override
	public String literalValue() {
		return target.getName();
	}

	@Override
	public IExpression<?> resolveAgainst(final IScope scope) {
		return new Constructor(target, parameters == null ? null : parameters.resolveAgainst(scope));
	}

	@Override
	public boolean shouldBeParenthesized() {
		return false;
	}

	@Override
	public boolean findAny(final Predicate<IExpression<?>> predicate) {
		if (predicate.test(this)) return true;
		if (parameters == null) return false;
		// Walk argument expressions so analyses (such as bytecode local-escape and `each` detection)
		// see variables referenced inside constructor arguments.
		return !parameters.forEachFacet((name, exp) -> {
			final IExpression<?> expr = exp == null ? null : exp.getExpression();
			return expr == null || !expr.findAny(predicate);
		});
	}

	@Override
	public void visitSuboperators(final IOperatorVisitor visitor) {
		if (parameters != null) {
			parameters.forEachFacet((name, exp) -> {
				final IExpression<?> expr = exp.getExpression();
				if (expr instanceof IOperator<?> io) { visitor.visit(io); }
				return true;
			});
		}

	}

	// TODO The arguments are not ordered...
	@Override
	public IExpression<?> arg(final int i) {
		if (parameters == null || i < 0 || i >= parameters.size()) return null;
		return parameters.getExpr(i);
	}

	@Override
	public IArtefact getPrototype() { return null; }

}
