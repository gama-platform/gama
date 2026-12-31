/*******************************************************************************************************
 *
 * BinaryOperator.java, in gama.api, is part of the source code of the GAMA modeling and simulation platform
 * (v.2025-03).
 *
 * (c) 2007-2026 UMI 209 UMMISCO IRD/SU & Partners (IRIT, MIAT, ESPACE-DEV, CTU)
 *
 * Visit https://github.com/gama-platform/gama for license information and contacts.
 *
 ********************************************************************************************************/
package gaml.compiler.expressions;

import java.util.Arrays;
import java.util.Optional;

import gama.annotations.doc;
import gama.annotations.usage;
import gama.annotations.constants.IKeyword;
import gama.api.additions.registries.ArtefactRegistry;
import gama.api.compilation.artefacts.IArtefact;
import gama.api.compilation.descriptions.IDescription;
import gama.api.compilation.documentation.GamlRegularDocumentation;
import gama.api.compilation.documentation.IGamlDocumentation;
import gama.api.exceptions.GamaRuntimeException;
import gama.api.gaml.expressions.IExpression;
import gama.api.gaml.expressions.IVarExpression;
import gama.api.gaml.types.IType;
import gama.api.kernel.agent.IAgent;
import gama.api.kernel.object.IObject;
import gama.api.runtime.scope.IScope;
import gama.api.utils.StringUtils;

/**
 * The Class BinaryOperator.
 */
public class BinaryOperator extends AbstractNAryOperator {

	/**
	 * Creates the.
	 *
	 * @param artefact
	 *            the artefact
	 * @param context
	 *            the context
	 * @param child
	 *            the child
	 * @return the i expression
	 */
	public static IExpression<?> create(final IArtefact.Operator proto, final IDescription context,
			final IExpression<?>... child) {
		return new BinaryOperator(proto, context, child).optimized();
	}

	@Override
	public IGamlDocumentation getDocumentation() {
		if (IKeyword.AS.equals(this.getName()) && exprs[1] instanceof TypeExpression) {
			IType t = exprs[1].getDenotedType();
			IGamlDocumentation doc = findDocOnType(t);
			if (doc == null) { doc = findDocOnType(t.getGamlType()); }
			if (doc != null) return doc;
		}
		return super.getDocumentation();
	}

	/**
	 * Per-type-class cache of the {@link doc} annotation on {@code cast(...)} to avoid repeated reflective lookups and
	 * {@link NoSuchMethodException} throws during documentation building.
	 */
	private static final ClassValue<Optional<doc>> CAST_DOC_CACHE = new ClassValue<>() {
		@Override
		protected Optional<doc> computeValue(final Class<?> clazz) {
			doc found = null;
			try {
				final java.lang.reflect.Method m =
						clazz.getDeclaredMethod("cast", IScope.class, Object.class, Object.class, boolean.class);
				found = m.getAnnotation(doc.class);
			} catch (NoSuchMethodException | SecurityException e) {}
			if (found == null) {
				try {
					final java.lang.reflect.Method m = clazz.getDeclaredMethod("cast", IScope.class, Object.class,
							Object.class, IType.class, IType.class, boolean.class);
					found = m.getAnnotation(doc.class);
				} catch (NoSuchMethodException | SecurityException e) {}
			}
			return Optional.ofNullable(found);
		}
	};

	/**
	 * Find doc on type.
	 *
	 * @param type
	 *            the type
	 * @return the doc
	 */
	private IGamlDocumentation findDocOnType(final IType type) {
		final doc doc = CAST_DOC_CACHE.get(type.getClass()).orElse(null);
		if (doc != null) {
			IGamlDocumentation documentation = new GamlRegularDocumentation(new StringBuilder(200));
			String s = doc.value();
			if (s != null && !s.isEmpty()) { documentation.append(s).append("<br/>"); }
			usage[] usages = doc.usages();
			for (usage u : usages) { documentation.append(u.value()).append("<br/>"); }
			s = doc.deprecated();
			if (s != null && !s.isEmpty()) {
				documentation.append("<b>Deprecated</b>: ").append("<i>").append(s).append("</i><br/>");
			}
			return documentation;
		}
		return null;
	}

	/**
	 * Instantiates a new binary operator.
	 *
	 * @param artefact
	 *            the artefact
	 * @param context
	 *            the context
	 * @param args
	 *            the args
	 */
	/** Cached laziness flags for both operands. */
	private final boolean lazy0;
	private final boolean lazy1;

	public BinaryOperator(final IArtefact.Operator proto, final IDescription context, final IExpression<?>... args) {
		super(proto, args);
		this.lazy0 = lazy != null && lazy.length > 0 && lazy[0];
		this.lazy1 = lazy != null && lazy.length > 1 && lazy[1];
		if (context != null) { prototype.verifyExpectedTypes(context, exprs[1].getGamlType()); }
	}

	@Override
	public String serializeToGaml(final boolean includingBuiltIn) {
		final StringBuilder sb = new StringBuilder();
		final String name = getName();
		if ("internal_at".equals(name)) {
			// '[' and ']' included
			sb.append(exprs[0].serializeToGaml(includingBuiltIn));
			if (exprs[0].getGamlType().id() == IType.SPECIES && exprs[1] instanceof IExpression.List indices
					&& indices.getElements().length == 1 && indices.getElements()[0] instanceof IVarExpression<?>) {
				sb.append("[(").append(indices.getElements()[0].serializeToGaml(includingBuiltIn)).append(")]");
			} else {
				sb.append(exprs[1].serializeToGaml(includingBuiltIn));
			}
		} else if (ArtefactRegistry.BINARY_ARTEFACTS_NAMES.contains(name)) {
			parenthesize(sb, exprs[0]);
			sb.append(' ').append(name).append(' ');
			parenthesize(sb, exprs[1]);
		} else if (IKeyword.AS.equals(name)) {
			// Special case for the "as" operator
			sb.append(exprs[1].serializeToGaml(false)).append("(").append(exprs[0].serializeToGaml(includingBuiltIn))
					.append(")");
		} else {
			sb.append(name);
			parenthesize(sb, exprs[0], exprs[1]);
		}
		return sb.toString();
	}

	@Override
	public boolean shouldBeParenthesized() {
		final String s = getName();
		if (".".equals(s) || ":".equals(s)) return false;
		return ArtefactRegistry.BINARY_ARTEFACTS_NAMES.contains(getName());
	}

	@Override
	public Object _value(final IScope scope) throws GamaRuntimeException {
		Object leftVal = null, rightVal = null;
		try {
			leftVal = lazy0 ? exprs[0] : exprs[0].value(scope);
			rightVal = lazy1 ? exprs[1] : exprs[1].value(scope);
			return helper.getBinary(scope, leftVal, rightVal);
		} catch (final GamaRuntimeException ge) {
			throw ge;
		} catch (final Throwable ex) {
			final GamaRuntimeException e1 = GamaRuntimeException.create(ex, scope);
			e1.addContext("when applying the " + literalValue() + " operator on " + StringUtils.toGaml(leftVal, false)
					+ " and " + StringUtils.toGaml(rightVal, false));
			throw e1;
		}
	}

	@Override
	public BinaryOperator copy() {
		if (exprs == null) return new BinaryOperator(prototype, null);
		return new BinaryOperator(prototype, null, Arrays.copyOf(exprs, exprs.length));
	}

	/**
	 * The Class BinaryVarOperator.
	 */
	public static class BinaryVarOperator extends BinaryOperator implements IVarExpression.Agent<Object> {

		/** The definition description. */
		IDescription definitionDescription;

		/**
		 * Instantiates a new binary var operator.
		 *
		 * @param artefact
		 *            the artefact
		 * @param context
		 *            the context
		 * @param target
		 *            the target
		 * @param var
		 *            the var
		 */
		public BinaryVarOperator(final IArtefact.Operator proto, final IDescription context, final IExpression<?> target,
				final IVarExpression<?> var) {
			super(proto, context, target, var);
			definitionDescription = context;
		}

		@Override
		public void setVal(final IScope scope, final Object v, final boolean create) throws GamaRuntimeException {
			Object object = exprs[0].value(scope);
			if (!(object instanceof IObject oo)) {
				throw GamaRuntimeException.error("Invalid object : " + object, scope);
			}
			// GAML semantics of `target.attribute <- v`: no-op on a dead agent or an interrupted scope, and the target
			// is the current agent while the attribute is set (setters, on_change)
			if (oo instanceof IAgent a && a.dead() || scope.interrupted()) return;
			final boolean pushed = scope.push(oo);
			try {
				oo.setAttribute(scope, exprs[1].literalValue(), v);
			} finally {
				if (pushed) { scope.pop(oo); }
			}
		}

		@Override
		public IExpression<?> getOwner() { return exprs[0]; }

		@Override
		public IExpression<?> getVar() { return exprs[1]; }

		@Override
		public IDescription getDefinitionDescription() { return definitionDescription; }

		@Override
		public boolean isNotModifiable() { return ((IVarExpression<?>) exprs[1]).isNotModifiable(); }

		@Override
		public String serializeToGaml(final boolean includingBuiltIn) {
			final StringBuilder sb = new StringBuilder();
			parenthesize(sb, exprs[0]);
			sb.append('.');
			sb.append(exprs[1].serializeToGaml(includingBuiltIn));
			return sb.toString();
		}

		@Override
		public boolean isContextIndependant() { return false; }

		@Override
		public boolean isAllowedInParameters() { return true; }

		@Override
		public BinaryVarOperator copy() {
			return new BinaryVarOperator(prototype, null, exprs[0], (IVarExpression<?>) exprs[1]);
		}
	}

}
