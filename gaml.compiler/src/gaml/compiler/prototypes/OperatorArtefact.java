/*******************************************************************************************************
 *
 * OperatorArtefact.java, in gaml.compiler, is part of the source code of the GAMA modeling and simulation platform
 * (v.2025-03).
 *
 * (c) 2007-2026 UMI 209 UMMISCO IRD/SU & Partners (IRIT, MIAT, ESPACE-DEV, CTU)
 *
 * Visit https://github.com/gama-platform/gama for license information and contacts.
 *
 ********************************************************************************************************/
package gaml.compiler.prototypes;

import java.lang.reflect.AnnotatedElement;
import java.lang.reflect.InvocationTargetException;
import java.lang.reflect.Method;
import java.lang.reflect.Modifier;
import java.lang.reflect.Parameter;
import java.util.Arrays;
import java.util.Map;
import java.util.Set;
import java.util.StringJoiner;
import java.util.concurrent.ConcurrentHashMap;

import gama.annotations.doc;
import gama.annotations.operator;
import gama.annotations.variable;
import gama.annotations.vars;
import gama.annotations.constants.IKeyword;
import gama.annotations.support.ISymbolKind;
import gama.annotations.support.ITypeProvider;
import gama.api.additions.GamaBundleLoader;
import gama.api.additions.IGamaGetter;
import gama.api.additions.registries.ArtefactRegistry;
import gama.api.annotations.depends_on;
import gama.api.annotations.validator;
import gama.api.compilation.artefacts.IArtefact;
import gama.api.compilation.descriptions.IDescription;
import gama.api.compilation.descriptions.ITypeDescription;
import gama.api.compilation.descriptions.IVarDescriptionUser;
import gama.api.compilation.descriptions.IVariableDescription;
import gama.api.compilation.documentation.GamlConstantDocumentation;
import gama.api.compilation.documentation.IGamlDocumentation;
import gama.api.compilation.validation.IValidator;
import gama.api.constants.IGamlIssue;
import gama.api.gaml.expressions.IExpression;
import gama.api.gaml.types.GamaType;
import gama.api.gaml.types.IType;
import gama.api.gaml.types.Signature;
import gama.api.gaml.types.Types;
import gama.api.runtime.scope.IScope;
import gama.api.utils.GamlProperties;
import gama.api.utils.collections.ICollector;
import gama.dev.DEBUG;

/**
 * Class OperatorArtefact.
 *
 *
 *
 * @author Alexis Drogoul (alexis.drogoul@ird.fr)
 * @date 9 déc. 2023
 */
@SuppressWarnings ({ "rawtypes" })
public class OperatorArtefact extends AbstractArtefact implements IArtefact.Operator {

	/**
	 * Thread-safe map of all registered iterator names and corresponding signatures in GAML.
	 *
	 * <p>
	 * Iterators are special operators that loop over collections (e.g., "collect", "where", "count") or over indices
	 * (e.g. "100 list_with expr").
	 * </p>
	 */
	private static final Map<String, Set<Signature>> ITERATORS = new ConcurrentHashMap<>();

	/**
	 * Registers one or more iterator operator names in the {@code ITERATORS} set.
	 *
	 * <p>
	 * Iterators are special operators that iterate over collections (e.g., {@code collect}, {@code where},
	 * {@code count}). Registering a name here allows the compiler and validator to treat it accordingly.
	 * </p>
	 *
	 * @param iterators
	 *            the iterator names to register; duplicates are silently ignored
	 */
	public static void addIterators(final Signature signature, final String... iterators) {
		final Signature simplified = signature.simplified();
		for (String iterator : iterators) {
			ITERATORS.computeIfAbsent(iterator, key -> ConcurrentHashMap.newKeySet()).add(simplified);
		}
	}

	/**
	 * Returns {@code true} if any registered GAML iterator has the given operator {@code name}.
	 */
	public static boolean isIterator(final String name) {
		if (name == null) return false;
		final Set<Signature> signatures = ITERATORS.get(name);
		return signatures != null && !signatures.isEmpty();
	}

	/**
	 * Returns {@code true} if the given name is a registered GAML iterator.
	 *
	 * @param name
	 *            the operator name to check
	 * @return {@code true} if {@code name} is an iterator, {@code false} otherwise
	 */
	public static boolean isIterator(final String name, final Signature signature) {
		if (name == null || signature == null) return false;
		final Set<Signature> signatures = ITERATORS.get(name);
		if (signatures == null || signatures.isEmpty()) return false;
		final Signature simplified = signature.simplified();
		for (final Signature iteratorSignature : signatures) {
			if (simplified.matchesDesiredSignature(iteratorSignature)) return true;
		}
		return false;
	}

	/** The Constant EMPTY_DEPS. */
	public static final String[] EMPTY_DEPS = {};

	/** The as. */
	public static OperatorArtefact AS;

	/** The isIterator. */
	public final boolean isVarOrField, canBeConst, isIterator;

	/** The semantic validator. */
	private IValidator semanticValidator;

	/** The return type. */
	public final IType returnType;

	/** The helper. */
	private final IGamaGetter helper;
	private Method directJavaTarget;

	/** The signature. */
	public final Signature signature;

	/** The lazy. */
	public volatile boolean[] lazy;

	/** The key type provider. */
	public final int typeProvider, contentTypeProvider, keyTypeProvider, contentTypeContentTypeProvider;

	/** The expected content type. */
	public final int[] expectedContentType;

	/** The depends on. */
	private String[] depends_on;

	/**
	 * Instantiates a new operator artefact.
	 *
	 * @param name
	 *            the name
	 * @param method
	 *            the method
	 * @param helper
	 *            the helper
	 * @param canBeConst
	 *            the can be const
	 * @param isVarOrField
	 *            the is var or field
	 * @param returnType
	 *            the return type
	 * @param signature
	 *            the signature
	 * @param typeProvider
	 *            the type provider
	 * @param contentTypeProvider
	 *            the content type provider
	 * @param keyTypeProvider
	 *            the key type provider
	 * @param contentTypeContentTypeProvider
	 *            the content type content type provider
	 * @param expectedContentType
	 *            the expected content type
	 * @param plugin
	 *            the plugin
	 */
	public OperatorArtefact(final String name, final AnnotatedElement method, final String constantDoc,
			final IGamaGetter helper, final boolean canBeConst, final boolean isIterator, final boolean isVarOrField,
			final IType returnType, final Signature signature, final int typeProvider, final int contentTypeProvider,
			final int keyTypeProvider, final int contentTypeContentTypeProvider, final int[] expectedContentType,
			final String plugin) {
		super(name, method, plugin);
		if (constantDoc != null) { documentation = new GamlConstantDocumentation(constantDoc); }
		if (IKeyword.AS.equals(name)) { AS = this; }
		this.isIterator = isIterator;
		if (isIterator) { addIterators(signature, name); }
		this.returnType = returnType;
		this.canBeConst = canBeConst;
		this.isVarOrField = isVarOrField;
		this.helper = helper;
		this.signature = signature;
		this.typeProvider = typeProvider;
		this.contentTypeProvider = contentTypeProvider;
		this.keyTypeProvider = keyTypeProvider;
		this.expectedContentType = expectedContentType;
		this.contentTypeContentTypeProvider = contentTypeContentTypeProvider;
	}

	/**
	 * Instantiates a new operator artefact.
	 *
	 * @param name
	 *            the name
	 * @param method
	 *            the method
	 * @param helper
	 *            the helper
	 * @param canBeConst
	 *            the can be const
	 * @param isVarOrField
	 *            the is var or field
	 * @param returnType
	 *            the return type
	 * @param signature
	 *            the signature
	 * @param typeProvider
	 *            the type provider
	 * @param contentTypeProvider
	 *            the content type provider
	 * @param keyTypeProvider
	 *            the key type provider
	 * @param expectedContentType
	 *            the expected content type
	 */
	public OperatorArtefact(final String name, final AnnotatedElement method, final IGamaGetter helper,
			final boolean canBeConst, final boolean isIterator, final boolean isVarOrField, final int returnType,
			final Class signature, final int typeProvider, final int contentTypeProvider, final int keyTypeProvider,
			final int[] expectedContentType) {
		this(name, method == null ? signature : method, null, helper, canBeConst, isIterator, isVarOrField,
				Types.get(returnType), new Signature(signature), typeProvider, contentTypeProvider, keyTypeProvider,
				ITypeProvider.NONE, expectedContentType, GamaBundleLoader.CURRENT_PLUGIN_NAME);
	}

	/**
	 * Compute lazyness.
	 *
	 * @param method
	 *            the method
	 * @return the boolean[]
	 */
	@Override
	public boolean[] getLazyness() {
		boolean[] result = lazy;
		if (result == null) {
			result = new boolean[signature.size()];
			if (result.length > 0 && support instanceof Method m) {
				final Class[] classes = m.getParameterTypes();
				if (classes.length > 0) {
					final int begin = classes[0] == IScope.class ? 1 : 0;
					for (int i = begin; i < classes.length; i++) {
						if (IExpression.class.isAssignableFrom(classes[i])) { result[i - begin] = true; }
					}
				}
			}
			lazy = result;
		}

		return result;
	}

	/**
	 * Instantiates a new operator artefact.
	 *
	 * @param op
	 *            the op
	 * @param gamaType
	 *            the gama type
	 */
	private OperatorArtefact(final OperatorArtefact op, final IType gamaType) {
		this(op.name, op.support, null, op.getHelper(), op.canBeConst, op.isIterator, op.isVarOrField, op.returnType,
				new Signature(gamaType), op.typeProvider, op.contentTypeProvider, op.keyTypeProvider,
				op.contentTypeContentTypeProvider, op.expectedContentType, op.plugin);
		directJavaTarget = op.getJavaTarget(helper);
	}

	@Override
	public String getTitle() {
		if (isVarOrField) return "field " + getName() + " of type " + returnType + ", for values of type "
				+ signature.asPattern(false);
		return "operator " + getName() + "(" + documentSignature() + "), returns " + documentReturnType();
	}

	/**
	 * Documents the operator signature for hover information.
	 *
	 * <p>
	 * When the underlying support is a reflected Java method compiled with parameter metadata, this method includes
	 * parameter names in the inline signature. Otherwise, it gracefully falls back to the plain type-only signature.
	 * </p>
	 *
	 * @return the signature string displayed in hover documentation
	 */
	@Override
	public String documentSignature() {
		return documentSignature((IExpression<?>[]) null);
	}

	@Override
	public String documentSignature(final IExpression<?>... operands) {
		if (isAccumulator()) {
			return "container values, " + (signature.size() == 4 ? "unknown initial_value, " : "") + "expression body";
		}
		final Signature documentedSignature =
				operands != null && operands.length == signature.size() ? new Signature(operands) : signature;
		final String typeOnlySignature = (isIterator
				? new Signature(Arrays.copyOfRange(documentedSignature.list(), 1, documentedSignature.size()))
				: documentedSignature).asPattern(false);
		if (!(support instanceof final Method method)) return typeOnlySignature;
		final StringBuilder builder = new StringBuilder();
		int signatureIndex = 0;
		if (!Modifier.isStatic(method.getModifiers()) && signatureIndex < signature.size()) {
			appendDocumentedOperand(builder, null, documentedSignature.get(signatureIndex++));
		}
		for (final Parameter parameter : method.getParameters()) {
			if (parameter.getType() == IScope.class) { continue; }
			if (signatureIndex >= signature.size()) return typeOnlySignature;
			if (isIterator && signatureIndex == 0) {
				signatureIndex++;
				continue;
			}
			appendDocumentedOperand(builder, parameter.isNamePresent() ? parameter.getName() : null,
					documentedSignature.get(signatureIndex++));
		}
		return signatureIndex == signature.size() ? builder.toString() : typeOnlySignature;
	}

	/**
	 * Appends one operand description to the documented signature.
	 *
	 * @param builder
	 *            the target string builder receiving the operand description
	 * @param parameterName
	 *            the Java parameter name, or {@code null} when no stable name is available
	 * @param parameterType
	 *            the GAML type to display for this operand
	 */
	private void appendDocumentedOperand(final StringBuilder builder, final String parameterName,
			final IType<?> parameterType) {
		if (builder.length() > 0) { builder.append(", "); }
		String tt = parameterType.serializeToGaml(true);
		builder.append(tt).append(" ");
		if (parameterName != null && !parameterName.isBlank()) {
			builder.append(parameterName);
		} else {
			builder.append(tt.substring(0, 1));
		}

	}

	/**
	 * Document return type.
	 *
	 * @return the string
	 */
	public String documentReturnType() {
		IType result = returnType;
		if (!result.isContainer()) return result.toString();
		IType keyType = keyTypeProvider > 0 ? Types.get(keyTypeProvider) : Types.NO_TYPE;
		IType contentType = contentTypeProvider > 0 ? Types.get(contentTypeProvider) : Types.NO_TYPE;
		return GamaType.from(result, keyType, contentType).toString();
	}

	@Override
	public IGamlDocumentation getDocumentation() {
		if (!isVarOrField) return super.getDocumentation();
		final variable field = getVariableAnnotation();
		if (field == null || field.doc().length == 0) return new GamlConstantDocumentation(getTitle());
		final doc documentation = field.doc()[0];
		final StringBuilder contents = new StringBuilder(documentation.value());
		if (!documentation.deprecated().isEmpty()) {
			contents.append("<br/><b>Deprecated</b>: ").append(documentation.deprecated());
		}
		return new GamlConstantDocumentation(contents.toString());
	}

	@Override
	public String getDeprecated() {
		if (isVarOrField) {
			final variable field = getVariableAnnotation();
			if (field != null && field.doc().length > 0) {
				final String message = field.doc()[0].deprecated();
				if (!message.isEmpty()) return message;
			}
		}
		return super.getDeprecated();
	}

	private variable getVariableAnnotation() {
		final vars annot = getJavaBase().getAnnotation(vars.class);
		if (annot != null) {
			for (final variable field : annot.value()) {
				if (field.name().equals(getName())) return field;
			}
		}
		return null;
	}

	/**
	 * Verify expected types.
	 *
	 * @param context
	 *            the context
	 * @param actualType
	 *            the container element type for unary operators, or the right operand type for iterators
	 */
	@Override
	public void verifyExpectedTypes(final IDescription context, final IType<?> actualType) {
		if (expectedContentType == null || expectedContentType.length == 0 || context == null) return;
		if (expectedContentType.length == 1 && isIterator) {
			final IType<?> expected = Types.get(expectedContentType[0]);
			if (!actualType.isTranslatableInto(expected)) {
				context.warning("Operator " + getName() + " expects an argument of type " + expected,
						IGamlIssue.SHOULD_CAST);
			}
		} else if (signature.isUnary()) {
			for (final int element : expectedContentType) {
				if (actualType.isTranslatableInto(Types.get(element))) return;
			}
			final StringJoiner expected = new StringJoiner(" or ");
			for (final int element : expectedContentType) { expected.add(Types.get(element).toString()); }
			context.error("Operator " + getName() + " expects container elements of type " + expected
					+ ", but found " + actualType, IGamlIssue.WRONG_TYPE);
		}
	}

	@Override
	public String serializeToGaml(final boolean includingBuiltIn) {
		return getName() + "(" + getUserSignature().toString() + ")";
	}

	/**
	 * Gets the category.
	 *
	 * @return the category
	 */
	@Override
	public String getCategory() {
		if (support == null) return "Other";
		final operator op = support.getAnnotation(operator.class);
		if (op == null) return "Other";
		final String[] strings = op.category();
		if (strings.length > 0) return op.category()[0];
		return "Other";
	}

	/**
	 * Method getKind()
	 *
	 * @see gaml.compiler.prototypes.AbstractArtefact#getKind()
	 */
	@Override
	public ISymbolKind getKind() { return ISymbolKind.OPERATOR; }

	/**
	 * @return
	 */
	@Override
	public String getPattern(final boolean withVariables) {
		final Signature signature = getUserSignature();
		final int size = signature.size();
		final String aName = getName();
		if (isAccumulator()) {
			final String container = withVariables ? signature.get(0).asPattern() : "container";
			final String initial = withVariables ? "${initial_value}" : "initial_value";
			return container + " " + aName + " (" + (size == 3 ? initial + ", " : "") + "@ + each)";
		}
		if (size == 1 || size > 2) {
			if (ArtefactRegistry.ARTEFACTS_WITHOUT_PARENTHESES.contains(aName))
				return aName + signature.asPattern(withVariables);
			return aName + "(" + signature.asPattern(withVariables) + ")";
		}
		if (ArtefactRegistry.BINARY_ARTEFACTS_NAMES.contains(aName))
			return signature.get(0).asPattern() + " " + aName + " " + signature.get(1).asPattern();
		return aName + "(" + signature.asPattern(withVariables) + ")";
	}

	@Override
	public void collectMetaInformation(final GamlProperties meta) {
		super.collectMetaInformation(meta);
		meta.put(GamlProperties.OPERATORS, name);
	}

	/**
	 * Copy with signature.
	 *
	 * @param gamaType
	 *            the gama type
	 * @return the operator artefact
	 */
	@Override
	public OperatorArtefact copyWithSignature(final IType gamaType) {
		return new OperatorArtefact(this, gamaType);
	}

	@Override
	public void collectUsedVarsOf(final ITypeDescription species,
			final ICollector<IVarDescriptionUser> alreadyProcessed, final ICollector<IVariableDescription> result) {
		if (alreadyProcessed.contains(this)) return;
		alreadyProcessed.add(this);
		String[] deps = getDependencies();
		if (deps != null) {
			for (final String s : deps) { if (species.hasAttribute(s)) { result.add(species.getAttribute(s)); } }
		}
	}

	@Override
	public doc getDocAnnotation() {
		doc d = super.getDocAnnotation();
		if (d != null) return d;
		if (support != null && support.isAnnotationPresent(operator.class)) {
			final operator op = support.getAnnotation(operator.class);
			final doc[] docs = op.doc();
			if (docs != null && docs.length > 0) { d = docs[0]; }
		}
		return d;
	}

	/**
	 * Gets the helper.
	 *
	 * @return the helper
	 */
	@Override
	public IGamaGetter getHelper() { return helper; }

	@Override
	public void confirmJavaTarget(final Method method, final IGamaGetter<?> original) {
		if (support == method && helper == original) { directJavaTarget = method; }
	}

	@Override
	public void confirmFieldJavaTarget(final Method method, final IGamaGetter<?> original) {
		// Field prototypes carry no support Method (their support is the declaring Class), so the identity
		// check of confirmJavaTarget cannot apply; the processor opt-in registration in AbstractGamlAdditions
		// already verified declaring class and parameter types, and the linker re-verifies at link time.
		if (isVarOrField && method != null && helper == original) { directJavaTarget = method; }
	}

	@Override
	public Method getJavaTarget(final IGamaGetter<?> selected) {
		return helper == selected ? directJavaTarget : null;
	}

	/**
	 * Gets the validator.
	 *
	 * @return the validator
	 */
	public IValidator getValidator() {
		if (semanticValidator == null) {
			if (support != null) {
				final validator val = support.getAnnotation(validator.class);
				try {
					semanticValidator = val == null ? IValidator.NULL : val.value().getConstructor().newInstance();
				} catch (InstantiationException | IllegalAccessException | IllegalArgumentException
						| InvocationTargetException | NoSuchMethodException | SecurityException e) {
					DEBUG.ERR("Error in creating the validator for operator " + name + " on method " + support);
				}
			} else {
				semanticValidator = IValidator.NULL;
			}
		}
		return semanticValidator;
	}

	/**
	 * Gets the dependencies.
	 *
	 * @return the dependencies
	 */
	public String[] getDependencies() {
		if (depends_on == null) {
			if (support != null) {
				final depends_on d = support.getAnnotation(depends_on.class);
				depends_on = d == null ? EMPTY_DEPS : d.value();
			} else {
				depends_on = EMPTY_DEPS;
			}
		}
		return depends_on;
	}

	/**
	 * Gets the signature.
	 *
	 * @return the signature
	 */
	@Override
	public Signature getSignature() { return signature; }

	/**
	 * Gets the return type.
	 *
	 * @return the return type
	 */
	@Override
	public IType<?> getReturnType() { return returnType; }

	/**
	 * @return
	 */
	public boolean isVarOrField() { return isVarOrField; }

	@Override
	public boolean canBeConst() {
		return canBeConst;
	}

	@Override
	public boolean isIterator() { return isIterator; }

	@Override
	public int getTypeProvider() { return typeProvider; }

	@Override
	public int getContentTypeContentTypeProvider() { return contentTypeContentTypeProvider; }

	@Override
	public int getContentTypeProvider() { return contentTypeProvider; }

	@Override
	public int getKeyTypeProvider() { return keyTypeProvider; }
}
