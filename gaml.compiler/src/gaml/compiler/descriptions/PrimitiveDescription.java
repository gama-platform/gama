/*******************************************************************************************************
 *
 * PrimitiveDescription.java, in gaml.compiler, is part of the source code of the GAMA modeling and simulation platform
 * (v.2025-03).
 *
 * (c) 2007-2026 UMI 209 UMMISCO IRD/SU & Partners (IRIT, MIAT, ESPACE-DEV, CTU)
 *
 * Visit https://github.com/gama-platform/gama for license information and contacts.
 *
 ********************************************************************************************************/
package gaml.compiler.descriptions;

import static gama.annotations.constants.IKeyword.DEFAULT;

import java.lang.reflect.AccessibleObject;
import java.lang.reflect.Method;
import java.lang.reflect.Parameter;
import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import org.eclipse.emf.ecore.EObject;

import gama.annotations.action;
import gama.annotations.arg;
import gama.annotations.doc;
import gama.annotations.constants.IKeyword;
import gama.api.additions.IGamaHelper;
import gama.api.compilation.descriptions.IDescription;
import gama.api.compilation.documentation.GamlConstantDocumentation;
import gama.api.compilation.documentation.GamlRegularDocumentation;
import gama.api.compilation.documentation.IGamlDocumentation;
import gama.api.gaml.symbols.Facets;
import gama.api.gaml.types.IType;
import gama.api.gaml.types.Signature;
import gama.api.gaml.types.Types;
import gama.api.runtime.scope.IScope;
import gama.api.utils.StringUtils;
import gama.dev.DEBUG;

/**
 * The Class PrimitiveDescription. Singleton throughout the simulation
 */

/**
 * The Class PrimitiveDescription.
 */
@SuppressWarnings ({ "rawtypes" })
public class PrimitiveDescription extends ActionDescription {

	static {
		DEBUG.OFF();
	}

	/** The helper. */
	private IGamaHelper helper;

	/** The method. */
	private AccessibleObject method;

	/**
	 * The GAML signature deduced from the Java method signature, for actions whose arguments are deduced from the
	 * signature (issue #1102). Built lazily by {@link #getDeducedSignature()}; {@code null} for legacy {@code @arg}-based
	 * actions (whose method takes only the {@code IScope}).
	 */
	private Signature deducedSignature;

	/** The plugin. */
	private String plugin;

	/** The documentation. */
	private GamlRegularDocumentation documentation;

	/**
	 * Instantiates a new primitive description.
	 *
	 * @param superDesc
	 *            the super desc
	 * @param source
	 *            the source
	 * @param children
	 *            the children
	 * @param facets
	 *            the facets
	 * @param plugin
	 *            the plugin
	 */
	public PrimitiveDescription(final IDescription superDesc, final EObject source,
			final Iterable<IDescription> children, final Facets facets, final String plugin) {
		super(IKeyword.PRIMITIVE, superDesc, children, source, facets);
		this.plugin = plugin;
	}

	@Override
	public boolean visitOwnChildrenRecursively(final DescriptionVisitor visitor) {
		return true;
	}

	@Override
	public boolean visitChildren(final DescriptionVisitor visitor) {
		return true;
	}

	@Override
	public boolean visitOwnChildren(final DescriptionVisitor visitor) {
		return true;
	}

	@Override
	public String getDefiningPlugin() { return plugin; }

	@Override
	public boolean validateChildren() {
		return true;
	}

	@Override
	public IGamlDocumentation getDocumentation() {
		if (documentation != null) return documentation;
		String s = getBuiltInDoc();
		// Only arguments
		documentation = new GamlRegularDocumentation(s);
		if (getArgNames().size() > 0) {
			Map<String, arg> argAnnotations = getArgs();
			// For actions whose arguments are deduced from the Java signature (#1102), the parameter @doc annotations
			// are the documentation source. They are matched positionally with the formal arguments, because reflection
			// cannot see parameter names without the -parameters compiler flag.
			final List<Parameter> gamlParams = getDeducedSignature() != null ? gamlParameters()
					: Collections.emptyList();
			final List<IDescription> formals = new ArrayList<>();
			getFormalArgs().forEach(formals::add);
			for (int i = 0; i < formals.size(); i++) {
				final IDescription arg = formals.get(i);
				final StringBuilder sb1 = new StringBuilder(100);
				String name = arg.getName();
				sb1.append(getFormalArgType(arg));
				if (arg.hasFacet(DEFAULT) && arg.getFacetExpr(DEFAULT) != null) {
					sb1.append(" <i>(default: ").append(arg.getFacetExpr(DEFAULT).serializeToGaml(false))
							.append(")</i>");
				}
				arg a = argAnnotations.get(name);
				if (a != null && a.doc().length > 0) {
					sb1.append("; ").append(a.doc()[0].value());
				} else if (i < gamlParams.size()) {
					final doc pd = gamlParams.get(i).getAnnotation(doc.class);
					if (pd != null && !pd.value().isEmpty()) { sb1.append("; ").append(pd.value()); }
				}
				documentation.set("Arguments accepted: ", name, new GamlConstantDocumentation(sb1.toString()));
			}
		}
		return documentation;
	}

	/**
	 * Returns the GAML parameters of the Java method (those that are not the leading {@code IScope}), in declaration
	 * order. Used to match the {@code @doc} annotations of the parameters of actions whose arguments are deduced from
	 * the signature (#1102).
	 *
	 * @return the GAML parameters of the method, or an empty list when the method is not available
	 */
	private List<Parameter> gamlParameters() {
		final List<Parameter> result = new ArrayList<>();
		if (method instanceof Method m) {
			for (final Parameter p : m.getParameters()) {
				if (!IScope.class.isAssignableFrom(p.getType())) result.add(p);
			}
		}
		return result;
	}

	/**
	 * Gets the deprecated.
	 *
	 * @return the deprecated
	 */
	public String getDeprecated() {
		final doc d = getDocAnnotation();
		if (d == null) return null;
		String deprecated = d.deprecated();
		if (deprecated.isEmpty()) return null;
		return deprecated;
	}

	@Override
	public String getBuiltInDoc() {
		final doc d = getDocAnnotation();
		String s;
		if (d == null) {
			s = "";
		} else if (d.deprecated().isEmpty()) {
			s = d.value() + StringUtils.LN;
		} else {
			s = d.value() + StringUtils.LN + StringUtils.LN + d.deprecated() + StringUtils.LN;
		}
		return s;
	}

	/**
	 * Gets the doc annotation.
	 *
	 * @return the doc annotation
	 */
	public doc getDocAnnotation() {
		doc d = null;
		if (method != null && method.isAnnotationPresent(doc.class)) {
			d = method.getAnnotation(doc.class);
		} else if (method != null && method.isAnnotationPresent(action.class)) {
			final doc[] docs = method.getAnnotation(action.class).doc();
			if (docs.length > 0) { d = docs[0]; }
		}
		return d;
	}

	/**
	 * Gets the explicit {@code @arg} declarations of this action (the legacy path).
	 *
	 * <p>
	 * Returns an empty map for actions whose arguments are deduced from the Java method signature (#1102): those
	 * actions carry no {@code @arg} annotations, and their argument documentation is rendered by
	 * {@link #getDocumentation()} from the generated argument descriptions and the {@code @doc} annotations of the
	 * parameters.
	 * </p>
	 *
	 * @return the args
	 */
	public Map<String, arg> getArgs() {
		if (method == null || !method.isAnnotationPresent(action.class)) return Collections.EMPTY_MAP;
		action annot = method.getAnnotation(action.class);
		arg[] list = annot.args();
		if (list.length == 0) return Collections.EMPTY_MAP;
		Map<String, arg> result = new LinkedHashMap<>();
		for (arg a : list) { result.put(a.name(), a); }
		return result;
	}

	/**
	 * Returns the GAML signature deduced from the Java method signature, or {@code null} when this action does not
	 * deduce its arguments from the signature.
	 *
	 * <p>
	 * An action deduces its arguments from the signature (issue #1102) when its Java method declares parameters beyond
	 * the leading {@code IScope} &mdash; the legacy {@code @arg}-based actions declare only {@code (IScope)} and are
	 * therefore unaffected. The signature holds the non-{@code IScope} parameter types, in declaration order, mapped to
	 * their GAML types via {@link Types#get(Class)} (the same mapping operators use). Unlike operators, the declaring
	 * class is <em>not</em> prepended: an action is invoked on a target supplied by the helper, not as a GAML argument.
	 * </p>
	 *
	 * @return the deduced signature, or {@code null} for legacy {@code @arg}-based actions
	 */
	public Signature getDeducedSignature() {
		if (deducedSignature == null && method instanceof Method m) {
			final Class<?>[] params = m.getParameterTypes();
			final List<Class<?>> gamlParams = new ArrayList<>();
			for (final Class<?> p : params) {
				if (!IScope.class.isAssignableFrom(p)) gamlParams.add(p);
			}
			if (!gamlParams.isEmpty()) {
				deducedSignature = new Signature(gamlParams.toArray(new Class<?>[0]));
			}
		}
		return deducedSignature;
	}

	@Override
	public boolean hasDeducedSignature() {
		return getDeducedSignature() != null;
	}

	@Override
	public Method getJavaMethod() {
		return method instanceof Method m ? m : null;
	}

	/**
	 * Resolves the GAML type of a formal argument from the deduced signature when this action deduces its arguments
	 * from the Java method signature (issue #1102); otherwise falls back to the type declared on the argument
	 * description. The argument descriptions of a deduced action carry no type (they are generated untyped), so the
	 * signature &mdash; positional, in the same order as the formal arguments &mdash; is the authoritative source.
	 */
	@Override
	protected IType<?> getFormalArgType(final IDescription formalArg) {
		final Signature sig = getDeducedSignature();
		if (sig == null) return formalArg.getGamlType();
		final int index = getArgNames().indexOf(formalArg.getName());
		if (index < 0 || index >= sig.size()) return formalArg.getGamlType();
		return sig.get(index);
	}

	/**
	 * Gets the helper.
	 *
	 * @return the helper
	 */
	@Override
	public IGamaHelper getHelper() { return helper; }

	@Override
	public PrimitiveDescription validate() {
		return this;
	}

	/**
	 * Sets the helper.
	 *
	 * @param helper
	 *            the helper
	 * @param method
	 *            the method
	 */
	@Override
	public void setHelper(final IGamaHelper helper, final AccessibleObject method) {
		this.helper = helper;
		this.method = method;
	}

	@Override
	public IType<?> computeType() {
		if ("goto".equals(name)) {

			DEBUG.OUT("");
		}

		Integer t = Integer.valueOf(getLitteral(IKeyword.TYPE));
		return Types.get(t);
	}

	@Override
	public PrimitiveDescription copy(final IDescription into) {
		// DEBUG.OUT("Primitive " + name + " copied");
		return this;
	}

	/**
	 * @param plugin
	 *            name
	 */
	@Override
	public void setDefiningPlugin(final String plugin) { this.plugin = plugin; }

	@Override
	public void dispose() {}

	@Override
	public void setEnclosingDescription(final IDescription desc) {}
}
