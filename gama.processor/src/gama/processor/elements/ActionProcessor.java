/*******************************************************************************************************
 *
 * ActionProcessor.java, in gama.processor, is part of the source code of the GAMA modeling and simulation platform .
 *
 * (c) 2007-2024 UMI 209 UMMISCO IRD/SU & Partners (IRIT, MIAT, TLU, CTU)
 *
 * Visit https://github.com/gama-platform/gama for license information and contacts.
 *
 ********************************************************************************************************/
package gama.processor.elements;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

import javax.lang.model.element.Element;
import javax.lang.model.element.ExecutableElement;
import javax.lang.model.element.TypeElement;
import javax.lang.model.element.VariableElement;
import javax.lang.model.type.TypeKind;
import javax.lang.model.type.TypeMirror;

import gama.annotations.action;
import gama.annotations.arg;
import gama.annotations.constants.IKeyword;
import gama.annotations.optional;
import gama.processor.ProcessorContext;

/**
 *
 * <p>
 * This processor generates runtime helper code that enables GAMA to register and invoke actions defined in Java
 * classes. Actions in GAMA are methods that can be called from within simulation models, typically from species or
 * skills.
 *
 * <p>
 * The processor validates action declarations, processes their arguments, and generates the necessary runtime
 * registration code. It handles:
 * <ul>
 * <li>Action name resolution (using annotation name or method name as fallback)</li>
 * <li>Argument validation and processing</li>
 * <li>Return type processing</li>
 * <li>Generation of helper code for runtime action invocation</li>
 * <li>Validation of reserved facet names to prevent conflicts</li>
 * </ul>
 *
 * <h3>Example usage:</h3>
 *
 * <pre>
 * {@code
 * &#64;action (
 * 		name = "move",
 * 		args = { &#64;arg (
 * 				name = "speed",
 * 				type = IType.FLOAT),
 * 				@arg (
 * 						name = "heading",
 * 						type = IType.INT,
 * 						optional = true) })
 * public void moveAction(IScope scope) {
 * 	// Action implementation
 * }
 * }
 * </pre>
 *
 * @author GAMA Development Team
 * @since 1.0
 * @see action
 * @see ElementProcessor
 */
public class ActionProcessor extends ElementProcessor<action> {

	/**
	 * Set of reserved facet names that cannot be used as action argument names.
	 *
	 * <p>
	 * These names are reserved by GAMA's action system and using them as argument names will prevent the action from
	 * being called using the faceted syntax. The reserved names are:
	 * <ul>
	 * <li>{@code name} - used to specify the action name</li>
	 * <li>{@code keyword} - used for action keywords</li>
	 * <li>{@code returns} - used to specify return value handling</li>
	 * </ul>
	 */
	private static final Set<String> RESERVED_FACETS = Set.of(IKeyword.NAME, "keyword", IKeyword.RETURNS);

	/**
	 * Creates the element code for an action annotation.
	 *
	 * <p>
	 * This method generates the runtime registration code for a GAMA action. It processes the action annotation and the
	 * annotated method to produce code that will register the action with the GAMA runtime system.
	 *
	 * <p>
	 * The generated code includes:
	 * <ul>
	 * <li>Action name and class binding</li>
	 * <li>Method invocation helper with proper type handling</li>
	 * <li>Return type processing (handles void and non-void methods)</li>
	 * <li>Argument definitions and validation</li>
	 * <li>Virtual action flag processing</li>
	 * </ul>
	 *
	 * @param sb
	 *            the StringBuilder to append the generated code to
	 * @param e
	 *            the method element annotated with @action
	 * @param action
	 *            the action annotation containing metadata
	 *
	 * @throws IllegalArgumentException
	 *             if the method signature is invalid for an action
	 * @throws RuntimeException
	 *             if code generation fails due to type processing errors
	 */
	@Override
	public void createElement(final StringBuilder sb, final Element e, final action action) {
		final ExecutableElement ex = (ExecutableElement) e;
		// New style: no explicit @arg, arguments are deduced from the Java method signature (see #1102).
		if (isSignatureDeduced(ex, action)) {
			createElementDeducing(sb, e, ex, action);
			return;
		}
		final String method = e.getSimpleName().toString();
		final String clazz = rawNameOf(e.getEnclosingElement().asType());
		final String ret = checkPrim(getReturnType((ExecutableElement) e));
		final String actionName = actionNameOf(ex, action);
		final String clazzObject = toClassObject(clazz);
		final String retObject = toClassObject(ret);
		final boolean isVoid = "void".equals(ret);
		final boolean isVirtual = action.virtual();

		sb.append(in).append("_action(");
		sb.append("new " + rawNameOf("gama.api.additions.GamaHelper") + "(").append(toJavaString(actionName))
				.append(',').append(clazzObject).append(',').append("(s,a,t,v)->").append(isVoid ? "{" : "")
				.append("((").append(clazz).append(") t).").append(method).append("(s)")
				.append(isVoid ? ";return null;})," : "),");
		sb.append("desc(PRIM,");
		buildArgs(e, action.args(), sb);
		sb.append(",NAME,").append(toJavaString(actionName));
		sb.append(",TYPE,Ti(").append(retObject).append(")");
		if (isVirtual) { sb.append(",VIRTUAL,TRUE"); }
		if (isVoid) { sb.append(",VOID,TRUE"); }
		sb.append(')').append(',').append(clazzObject).append(".getMethod(").append(toJavaString(method)).append(',')
				.append(toClassObject(ISCOPE)).append("));");
	}

	/**
	 * Returns the annotation class that this processor handles.
	 *
	 * @return the {@link action} annotation class
	 */
	@Override
	protected Class<action> getAnnotationClass() { return action.class; }

	/**
	 * Runs a pre-pass over the annotated methods before code generation to detect overload collisions.
	 *
	 * <p>
	 * When action arguments are deduced from the Java method signature, two methods of the same class could otherwise
	 * end up registering the same GAML action name with the same arity, which is ambiguous at call time. This pre-pass
	 * reports a clear compilation error in that case. Only collisions involving at least one signature-deduced action
	 * are reported, so existing {@code @arg}-based actions are never affected.
	 *
	 * @param context
	 *            the current processor context
	 */
	@Override
	public void process(final ProcessorContext context) {
		final Class<action> a = getAnnotationClass();
		for (final List<Element> elements : context.groupElements(a).values()) {
			detectOverloadCollisions(elements, context);
		}
		super.process(context);
	}

	/**
	 * Returns the GAML name of an action: the explicit {@code @action.name} when present, otherwise the Java method
	 * name verbatim (no camelCase conversion), matching how operators fall back to their method name.
	 *
	 * @param ex
	 *            the annotated method
	 * @param action
	 *            the action annotation
	 * @return the GAML action name
	 */
	private String actionNameOf(final ExecutableElement ex, final action action) {
		return action.name().isEmpty() ? ex.getSimpleName().toString() : action.name();
	}

	/**
	 * Detects overload collisions within a single class: two {@code @action} methods that would register the same
	 * action name with the same number of GAML arguments.
	 *
	 * @param elements
	 *            the {@code @action}-annotated methods declared in one class
	 * @param context
	 *            the current processor context
	 */
	private void detectOverloadCollisions(final List<Element> elements, final ProcessorContext context) {
		final Map<String, List<ExecutableElement>> byNameAndArity = new HashMap<>();
		for (final Element e : elements) {
			final action action = e.getAnnotation(action.class);
			if (action == null || !(e instanceof ExecutableElement ex)) continue;
			final String key = actionNameOf(ex, action) + "/" + countGamlArgs(ex.getParameters());
			byNameAndArity.computeIfAbsent(key, k -> new ArrayList<>()).add(ex);
		}
		for (final List<ExecutableElement> methods : byNameAndArity.values()) {
			if (methods.size() < 2) continue;
			// Only report when at least one colliding method deduces its arguments from its signature, so that legacy
			// @arg-based actions are never affected by this check.
			final boolean involvesDeduced = methods.stream()
					.anyMatch(m -> isSignatureDeduced(m, m.getAnnotation(action.class)));
			if (!involvesDeduced) continue;
			final ExecutableElement first = methods.get(0);
			final String actionName = actionNameOf(first, first.getAnnotation(action.class));
			context.emitError("Two @action methods of this class map to the same action '" + actionName
					+ "' with the same number of arguments; rename one of them or change its signature",
					methods.get(1));
		}
	}

	/**
	 * Builds the argument definitions for an action.
	 *
	 * <p>
	 * This method processes the arguments defined in an action annotation and generates the appropriate code for
	 * argument validation and handling at runtime. It performs several validations:
	 * <ul>
	 * <li>Checks for reserved facet names that could conflict with GAMA's built-in facets</li>
	 * <li>Ensures argument names are unique within the action</li>
	 * <li>Validates argument documentation</li>
	 * <li>Generates type-safe argument processing code</li>
	 * </ul>
	 *
	 * <p>
	 * Reserved facets that cannot be used as argument names include: "name", "keyword", and "returns". Using these
	 * names will generate a warning as it prevents the action from being called using the faceted syntax (e.g.,
	 * {@code do action arg1: val1 arg2: val2;}).
	 *
	 * @param e
	 *            the method element being processed (for error reporting)
	 * @param args
	 *            the array of argument annotations from the action
	 * @param sb
	 *            the StringBuilder to append the generated argument code to
	 * @return the same StringBuilder for method chaining
	 *
	 * @throws ProcessingException
	 *             if duplicate argument names are found
	 */
	private final StringBuilder buildArgs(final Element e, final arg[] args, final StringBuilder sb) {
		sb.append("new Children(");

		if (args.length == 0) {
			sb.append(")");
			return sb;
		}

		// Use local set for temp to improve memory usage
		final Set<String> temp = new HashSet<>(args.length);

		for (int i = 0; i < args.length; i++) {
			final arg arg = args[i];
			if (i > 0) { sb.append(','); }
			final String argName = arg.name();

			if (RESERVED_FACETS.contains(argName)) {
				context.emitWarning("Argument '" + argName
						+ "' prevents this action to be called using facets (e.g. 'do action arg1: val1 arg2: val2;'). Consider renaming it to a non-reserved facet keyword",
						e);
			}
			if (!temp.add(argName)) { context.emitError("Argument '" + argName + "' is declared twice", e); }

			verifyDoc(e, "argument " + argName, arg);
			sb.append("_arg(").append(toJavaString(argName)).append(',').append(arg.type()).append(',')
					.append(toBoolean(arg.optional())).append(',').append(arg.of()).append(',').append(arg.index())
					.append(')');
		}
		sb.append(")");

		return sb;
	}

	// ------------------------------------------------------------------
	// Signature deduction (issue #1102): when an @action declares no @arg and the method has parameters
	// beyond the leading IScope, the GAML arguments are deduced from the Java signature instead.
	// ------------------------------------------------------------------

	/**
	 * Tells whether the arguments of this action are deduced from the Java method signature: the action declares no
	 * explicit {@code @arg} and the method has at least one parameter other than the leading {@code IScope}.
	 *
	 * @param ex
	 *            the annotated method
	 * @param action
	 *            the action annotation
	 * @return true if the arguments must be deduced from the signature
	 */
	private boolean isSignatureDeduced(final ExecutableElement ex, final action action) {
		return action.args().length == 0 && countGamlArgs(ex.getParameters()) > 0;
	}

	/**
	 * Counts the GAML arguments of a method, i.e. the parameters that are not the {@code IScope}.
	 *
	 * @param params
	 *            the method parameters
	 * @return the number of GAML arguments
	 */
	private int countGamlArgs(final List<? extends VariableElement> params) {
		int count = 0;
		for (final VariableElement p : params) {
			if (!isScopeParam(p)) count++;
		}
		return count;
	}

	/**
	 * Tells whether a parameter is the {@code IScope} (the execution scope, not a GAML argument).
	 *
	 * @param p
	 *            the parameter
	 * @return true if the parameter is an IScope
	 */
	private boolean isScopeParam(final VariableElement p) {
		return p.asType().toString().endsWith(ISCOPE);
	}

	/**
	 * Collects the GAML arguments of a method (the parameters that are not the {@code IScope}), in declaration order.
	 *
	 * @param params
	 *            the method parameters
	 * @return the GAML argument parameters
	 */
	private List<VariableElement> collectGamlArgs(final List<? extends VariableElement> params) {
		final List<VariableElement> gamlArgs = new ArrayList<>();
		for (final VariableElement p : params) {
			if (!isScopeParam(p)) gamlArgs.add(p);
		}
		return gamlArgs;
	}

	/**
	 * Generates the registration code for a signature-deduced action. The generated helper reads the evaluated argument
	 * values (passed positionally, in formal-argument order) and coerces them to the Java parameter types, mirroring
	 * the coercion rules already used for operators.
	 *
	 * @param sb
	 *            the StringBuilder to append the generated code to
	 * @param e
	 *            the method element annotated with @action
	 * @param ex
	 *            the method element as an executable element
	 * @param action
	 *            the action annotation containing metadata
	 */
	private void createElementDeducing(final StringBuilder sb, final Element e, final ExecutableElement ex,
			final action action) {
		final String method = ex.getSimpleName().toString();
		final String clazz = rawNameOf(e.getEnclosingElement().asType());
		final String ret = checkPrim(getReturnType(ex));
		final String actionName = actionNameOf(ex, action);
		final String clazzObject = toClassObject(clazz);
		final String retObject = toClassObject(ret);
		final boolean isVoid = "void".equals(ret);
		final boolean isVirtual = action.virtual();
		final List<? extends VariableElement> params = ex.getParameters();
		final List<VariableElement> gamlArgs = collectGamlArgs(params);

		sb.append(in).append("_action(");
		sb.append("new " + rawNameOf("gama.api.additions.GamaHelper") + "(").append(toJavaString(actionName))
				.append(',').append(clazzObject).append(',').append("(s,a,t,v)->").append(isVoid ? "{" : "");
		sb.append("((").append(clazz).append(") t).").append(method).append('(');
		boolean firstArg = true;
		int gamlIndex = 0;
		for (final VariableElement p : params) {
			if (!firstArg) { sb.append(','); }
			firstArg = false;
			if (isScopeParam(p)) {
				sb.append('s');
			} else {
				appendCoercion(sb, p, "((Object[]) v)[" + gamlIndex + "]", p.getAnnotation(optional.class) != null);
				gamlIndex++;
			}
		}
		sb.append(')');
		sb.append(isVoid ? ";return null;})," : "),");
		sb.append("desc(PRIM,");
		buildDeducedArgs(e, gamlArgs, sb);
		sb.append(",NAME,").append(toJavaString(actionName));
		sb.append(",TYPE,Ti(").append(retObject).append(")");
		if (isVirtual) { sb.append(",VIRTUAL,TRUE"); }
		if (isVoid) { sb.append(",VOID,TRUE"); }
		sb.append(')').append(',').append(clazzObject).append(".getMethod(").append(toJavaString(method));
		for (final VariableElement p : params) {
			sb.append(',').append(toClassObject(rawNameOf(p.asType())));
		}
		sb.append("));");
	}

	/**
	 * Builds the {@code _arg(...)} children for a signature-deduced action, one per GAML argument. Names come from the
	 * parameter simple names and optionality from {@code @optional}; the arguments are emitted <em>untyped</em>
	 * (type id {@code 0}), because their GAML types are resolved at runtime from the Java method signature via a
	 * {@link gama.api.gaml.types.Signature} built by {@code PrimitiveDescription} (issue #1102), exactly as operators
	 * resolve their parameter types. This keeps the processor free of any Java-to-IType mapping table.
	 *
	 * @param e
	 *            the method element being processed (for error reporting)
	 * @param gamlArgs
	 *            the GAML argument parameters, in declaration order
	 * @param sb
	 *            the StringBuilder to append the generated argument code to
	 */
	private void buildDeducedArgs(final Element e, final List<VariableElement> gamlArgs, final StringBuilder sb) {
		sb.append("new Children(");
		if (gamlArgs.isEmpty()) {
			sb.append(")");
			return;
		}
		final Set<String> temp = new HashSet<>(gamlArgs.size());
		for (int i = 0; i < gamlArgs.size(); i++) {
			final VariableElement p = gamlArgs.get(i);
			if (i > 0) { sb.append(','); }
			final String argName = p.getSimpleName().toString();
			if (RESERVED_FACETS.contains(argName)) {
				context.emitWarning("Argument '" + argName
						+ "' prevents this action to be called using facets (e.g. 'do action arg1: val1 arg2: val2;'). Consider renaming it to a non-reserved facet keyword",
						e);
			}
			if (!temp.add(argName)) { context.emitError("Argument '" + argName + "' is declared twice", e); }
			sb.append("_arg(").append(toJavaString(argName)).append(",0,")
					.append(toBoolean(p.getAnnotation(optional.class) != null)).append(",0,0)");
		}
		sb.append(")");
	}

	/**
	 * Appends the expression coercing an evaluated argument value to the Java parameter type, following the same rules
	 * as the operators' {@code param} helper. Optional parameters additionally guard against {@code null} (an omitted
	 * argument), which the primitive coercions would otherwise turn into {@code 0}/{@code false}.
	 *
	 * @param sb
	 *            the StringBuilder to append the coercion to
	 * @param p
	 *            the parameter
	 * @param valueExpr
	 *            the expression yielding the raw evaluated value
	 * @param optional
	 *            whether the parameter is optional
	 */
	private void appendCoercion(final StringBuilder sb, final VariableElement p, final String valueExpr,
			final boolean optional) {
		final String jc = checkPrim(rawNameOf(p.asType()));
		final String base = switch (jc) {
			case INTEGER -> "asInt(s," + valueExpr + ")";
			case DOUBLE -> "asFloat(s," + valueExpr + ")";
			case BOOLEAN -> "asBool(s," + valueExpr + ")";
			case "String" -> "asString(s," + valueExpr + ")";
			case OBJECT -> valueExpr;
			default -> "((" + jc + ")" + valueExpr + ")";
		};
		if (optional) {
			sb.append(valueExpr).append(" == null ? null : ").append(base);
		} else {
			sb.append(base);
		}
	}

	/**
	 * Gets the return type.
	 *
	 * @param context
	 *            the context
	 * @param ex
	 *            the ex
	 * @return the return type
	 */
	private String getReturnType(final ExecutableElement ex) {
		final TypeMirror tm = ex.getReturnType();
		if (TypeKind.VOID.equals(tm.getKind())) return "void";
		return rawNameOf(tm);
	}

	@Override
	public String getExceptions() { return "throws SecurityException, NoSuchMethodException"; }

	/**
	 * By construction, action can only annotate methods so no need to verify this
	 */
	@Override
	protected boolean validateElement(final Element e) {
		final ExecutableElement ex = (ExecutableElement) e;
		final action action = e.getAnnotation(action.class);
		// An action must declare exactly one IScope parameter; additional parameters are allowed when the
		// arguments are deduced from the method signature (issue #1102).
		int scopeCount = 0;
		for (final VariableElement v : ex.getParameters()) {
			if (isScopeParam(v)) scopeCount++;
		}
		boolean result = true;
		if (scopeCount == 0) {
			context.emitError("IScope must be passed as a parameter to this method", e);
			result = false;
		} else if (scopeCount > 1) {
			context.emitError("An action method must declare exactly one IScope parameter", e);
			result = false;
		}
		result &= assertClassIsAgentOrSkill(true, (TypeElement) e.getEnclosingElement());
		if (result && action != null && isSignatureDeduced(ex, action)) {
			result &= validateOptionalUsage(e, ex.getParameters());
		}
		return result;
	}

	/**
	 * Validates the use of {@code @optional} on deduced action parameters: optional parameters must use wrapper or
	 * reference types so that an omitted argument maps to {@code null} (primitive types cannot be null).
	 *
	 * @param e
	 *            the method element being processed
	 * @param params
	 *            the method parameters
	 * @return true if the usage is valid
	 */
	private boolean validateOptionalUsage(final Element e, final List<? extends VariableElement> params) {
		boolean valid = true;
		for (final VariableElement p : params) {
			if (isScopeParam(p)) continue;
			if (p.getAnnotation(optional.class) != null && p.asType().getKind().isPrimitive()) {
				context.emitError("Parameter '" + p.getSimpleName()
						+ "' is a primitive type; @optional requires a wrapper or reference type so that an omitted argument maps to null",
						e);
				valid = false;
			}
		}
		return valid;
	}

}
