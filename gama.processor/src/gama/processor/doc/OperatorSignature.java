package gama.processor.doc;

import java.util.ArrayList;
import java.util.List;
import java.util.stream.Collectors;

import javax.lang.model.element.ExecutableElement;
import javax.lang.model.element.Modifier;
import javax.lang.model.element.TypeElement;
import javax.lang.model.type.DeclaredType;
import javax.lang.model.type.TypeMirror;
import javax.lang.model.type.WildcardType;

import gama.annotations.operator;
import gama.annotations.support.ITypeProvider;

/**
 * Documentation types for an operator. Java type variables are kept as symbolic parameters, while raw containers
 * and wildcards use {@code unknown}. Resolve the fixed and operand-based annotation providers so erased Java
 * return types do not hide relationships such as {@code map<K,V> -> map<V,K>}.
 * Providers requiring actual GAML expressions retain the Java type as a fallback.
 */
final class OperatorSignature {

	private final TypeConverter converter;

	private final List<DocType> operands = new ArrayList<>();

	private final DocType result;

	OperatorSignature(final ExecutableElement method, final TypeConverter converter) {
		this.converter = converter;
		if (!method.getModifiers().contains(Modifier.STATIC)) {
			operands.add(fromJava(method.getEnclosingElement().asType()));
		}
		final var parameters = method.getParameters();
		final int first = !parameters.isEmpty() && parameters.get(0).asType().toString().contains("IScope") ? 1 : 0;
		for (int i = first; i < parameters.size(); i++) { operands.add(fromJava(parameters.get(i).asType())); }

		final operator annotation = method.getAnnotation(operator.class);
		final DocType type = resolve(annotation.type(), fromJava(method.getReturnType()));
		DocType content = resolve(annotation.content_type(), type.content());
		if (content.arity() > 0) {
			content = content.withParameters(content.key(),
					resolve(annotation.content_type_content_type(), content.content()));
		}
		result = type.withParameters(resolve(annotation.index_type(), type.key()), content);
	}

	String operandType(final int index) { return operands.get(index).toString(); }

	String returnType() { return result.toString(); }

	private DocType fromJava(final TypeMirror mirror) {
		return switch (mirror.getKind()) {
			case TYPEVAR -> new DocType(mirror.toString(), List.of());
			case WILDCARD -> {
				final TypeMirror bound = ((WildcardType) mirror).getExtendsBound();
				yield bound == null ? DocType.UNKNOWN : fromJava(bound);
			}
			case DECLARED -> {
				final DeclaredType declared = (DeclaredType) mirror;
				final String name = ((TypeElement) declared.asElement()).getQualifiedName().toString();
				final DocType base = parse(converter.getProperType(name));
				final List<DocType> arguments = declared.getTypeArguments().stream().map(this::fromJava).toList();
				yield arguments.isEmpty() ? base : new DocType(base.name(), arguments);
			}
			default -> parse(converter.getProperType(mirror.toString()));
		};
	}

	private DocType resolve(final int provider, final DocType fallback) {
		if (provider >= 0) {
			if (provider == 0) return DocType.UNKNOWN;
			final String name = TypeConverter.typeStringFromIType.get(provider);
			return name == null ? fallback : parse(name);
		}
		// These ranges and one-based operand indices mirror the compiler's indexed type providers.
		final int[] bases = { ITypeProvider.TYPE_AT_INDEX, ITypeProvider.CONTENT_TYPE_AT_INDEX,
				ITypeProvider.DENOTED_TYPE_AT_INDEX, ITypeProvider.KEY_TYPE_AT_INDEX,
				ITypeProvider.KEY_AND_CONTENT_TYPE_AT_INDEX };
		int upper = ITypeProvider.INDEXED_TYPES;
		for (final int base : bases) {
			if (provider > base && provider < upper) {
				final int index = provider - base - 1;
				if (index < 0 || index >= operands.size()) return fallback;
				final DocType operand = operands.get(index);
				if (base == ITypeProvider.TYPE_AT_INDEX) return operand;
				if (base == ITypeProvider.CONTENT_TYPE_AT_INDEX) return operand.content();
				if (base == ITypeProvider.KEY_TYPE_AT_INDEX) return operand.key();
				if (base == ITypeProvider.KEY_AND_CONTENT_TYPE_AT_INDEX)
					return new DocType("pair", List.of(operand.key(), operand.content()));
				// A Java signature alone does not tell us which type an expression denotes.
				return fallback;
			}
			upper = base;
		}
		return fallback;
	}

	/** Parse canonical names supplied by TypeConverter, including specialized classes such as matrix<int>. */
	private static DocType parse(final String text) {
		final int bracket = text.indexOf('<');
		if (bracket < 0) return new DocType(text, List.of());
		final List<DocType> arguments = new ArrayList<>();
		int start = bracket + 1;
		int depth = 0;
		for (int i = start; i < text.length() - 1; i++) {
			final char c = text.charAt(i);
			if (c == '<') depth++;
			if (c == '>') depth--;
			if (c == ',' && depth == 0) {
				arguments.add(parse(text.substring(start, i).trim()));
				start = i + 1;
			}
		}
		arguments.add(parse(text.substring(start, text.length() - 1).trim()));
		return new DocType(text.substring(0, bracket), arguments);
	}

	private record DocType(String name, List<DocType> arguments) {

		private static final DocType UNKNOWN = new DocType("unknown", List.of());

		int arity() {
			return switch (name) {
				case "list", "matrix" -> 1;
				case "container", "map", "pair", "graph" -> 2;
				default -> 0;
			};
		}

		DocType key() {
			if (arity() == 1) return new DocType(name.equals("matrix") ? "point" : "int", List.of());
			return arity() == 2 && !arguments.isEmpty() ? arguments.get(0) : UNKNOWN;
		}

		DocType content() {
			final int index = arity() - 1;
			return index >= 0 && index < arguments.size() ? arguments.get(index) : UNKNOWN;
		}

		DocType withParameters(final DocType key, final DocType content) {
			return switch (arity()) {
				case 1 -> new DocType(name, List.of(content));
				case 2 -> new DocType(name, List.of(key, content));
				default -> this;
			};
		}

		@Override
		public String toString() {
			if (arguments.isEmpty() && arity() > 0) return withParameters(UNKNOWN, UNKNOWN).toString();
			return name + (arguments.isEmpty() ? "" : arguments.stream().map(DocType::toString)
					.collect(Collectors.joining(",", "<", ">")));
		}
	}
}
