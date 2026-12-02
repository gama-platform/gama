package gama.processor.doc;

import java.net.URI;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Set;

import javax.annotation.processing.AbstractProcessor;
import javax.annotation.processing.RoundEnvironment;
import javax.lang.model.SourceVersion;
import javax.lang.model.element.TypeElement;
import javax.tools.JavaFileObject;
import javax.tools.SimpleJavaFileObject;
import javax.tools.ToolProvider;
import javax.xml.parsers.DocumentBuilderFactory;
import javax.xml.transform.OutputKeys;
import javax.xml.transform.TransformerFactory;
import javax.xml.transform.stream.StreamResult;
import javax.xml.transform.stream.StreamSource;
import javax.xml.xpath.XPathFactory;

import gama.processor.ProcessorContext;

/**
 * JDK-only regression test. Compile the gama.annotations and gama.processor sources together with this file,
 * then run gama.processor.doc.OperatorSignatureTest from the repository root.
 */
public final class OperatorSignatureTest {

	public static void main(final String[] args) throws Exception {
		final Path output = Files.createTempDirectory("operator-signature-test-");
		try {
			final String source = """
					package fixtures;
					import gama.annotations.doc;
					import gama.annotations.operator;
					import gama.annotations.support.ITypeProvider;
					interface IScope {}
					interface IContainer<KeyType,ValueType> {
					    @operator(value="reverse", type=ITypeProvider.TYPE_AT_INDEX+1,
					        content_type=ITypeProvider.CONTENT_TYPE_AT_INDEX+1)
					    @doc("Reverse a container")
					    IContainer<?,?> reverse(IScope scope);
					    interface Addressable<K,V> {
					        @operator(value="receiver", type=ITypeProvider.TYPE_AT_INDEX+1, category="Containers-related operators")
					        @doc("Nested receiver")
					        IContainer<?,?> receiver(IScope scope);
					    }
					}
					interface IMap<K,V> {
					    @operator(value="reverse", type=10,
					        content_type=ITypeProvider.KEY_TYPE_AT_INDEX+1,
					        index_type=ITypeProvider.CONTENT_TYPE_AT_INDEX+1)
					    @doc("Reverse a map")
					    IMap reverse(IScope scope);
					}
					class Containers {
					    @operator(value="raw") @doc("Raw map")
					    static IMap raw(IScope scope, IMap map) { return map; }
					    @operator(value="nested", type=ITypeProvider.TYPE_AT_INDEX+2)
					    @doc("Preserve nested types and skip scope")
					    static Object nested(IScope scope, String label,
					        java.util.List<IMap<String,java.util.List<Integer>>> data) { return data; }
					    @operator(value="number", type=1) @doc("Fixed type")
					    static Object number() { return 1; }
					    @operator(value="typed", type=5, content_type=4) @doc("Fixed content")
					    static java.util.List typed() { return null; }
					    @operator(value="bounded") @doc("Bounded wildcard")
					    static java.util.List<? extends String> bounded(java.util.List<?> data) { return null; }
					    @operator(value="pair", type=ITypeProvider.KEY_AND_CONTENT_TYPE_AT_INDEX+1)
					    @doc("Pair from a map")
					    static Object pair(IMap<String,Integer> map) { return null; }
					    @operator(value="nestedContent", type=5, content_type=5, content_type_content_type=4)
					    @doc("Nested fixed content")
					    static java.util.List nestedContent() { return null; }
					    @operator(value="fallback", type=ITypeProvider.WRAPPED) @doc("Contextual fallback")
					    static String fallback(String data) { return data; }
					    @operator(value="invalid", type=ITypeProvider.TYPE_AT_INDEX+3) @doc("Invalid index")
					    static String invalid(String data) { return data; }
					    @operator(value="generic") @doc("Preserve symbolic type variables")
					    static <T> java.util.List<T> generic(java.util.List<T> data) { return data; }
					}
					""";
			final JavaFileObject unit = new SimpleJavaFileObject(URI.create("string:///fixtures/Containers.java"),
					JavaFileObject.Kind.SOURCE) {
				@Override
				public CharSequence getCharContent(final boolean ignoreEncodingErrors) { return source; }
			};
			final var compiler = ToolProvider.getSystemJavaCompiler();
			try (var files = compiler.getStandardFileManager(null, null, null)) {
				final var task = compiler.getTask(null, files, null,
						List.of("-proc:only", "-Adoc=true", "-d", output.toString()), null, List.of(unit));
				task.setProcessors(List.of(new DocumentationProcessor()));
				check(Boolean.TRUE.equals(task.call()), "Fixture compilation");
			}

			final Path xml = output.resolve("docGAMA.xml");
			final var document = DocumentBuilderFactory.newInstance().newDocumentBuilder().parse(xml.toFile());
			final var xpath = XPathFactory.newInstance().newXPath();
			final String path = "/doc/operators/operator[@name='%s']/combinaisonIO/operands";
			for (final String[] expectation : new String[][] {
					{ "reverse", "container<KeyType,ValueType>", "container<KeyType,ValueType>" },
					{ "reverse", "map<K,V>", "map<V,K>" },
					{ "receiver", "container<K,V>", "container<K,V>" },
					{ "raw", "map<unknown,unknown>", "map<unknown,unknown>" },
					{ "generic", "list<T>", "list<T>" },
					{ "bounded", "list<unknown>", "list<string>" } }) {
				final String selector = path.formatted(expectation[0]) + "[operand[1]/@type='" + expectation[1] + "']";
				final String actual = xpath.evaluate(selector + "/@returnType", document);
				check(expectation[2].equals(actual), expectation[0] + ": expected " + expectation[2] + ", got " + actual);
			}
			for (final String[] expectation : new String[][] {
					{ "nested", "list<map<string,list<int>>>" }, { "number", "int" },
					{ "typed", "list<string>" }, { "pair", "pair<string,int>" },
					{ "nestedContent", "list<list<string>>" }, { "fallback", "string" }, { "invalid", "string" } }) {
				final String actual = xpath.evaluate(path.formatted(expectation[0]) + "/@returnType", document);
				check(expectation[1].equals(actual), expectation[0] + ": expected " + expectation[1] + ", got " + actual);
			}
			check("2".equals(xpath.evaluate("count(" + path.formatted("nested") + "/operand)", document)),
					"IScope is not a GAML operand");

			final var markdown = new java.io.StringWriter();
			final var transformer = TransformerFactory.newInstance().newTransformer(new StreamSource(Path.of(
					"gama.documentation/files/input/xsl/xml2md/docGama-OperatorsNR-xml2md.xsl").toFile()));
			transformer.setOutputProperty(OutputKeys.METHOD, "text");
			transformer.transform(new StreamSource(xml.toFile()), new StreamResult(markdown));
			final String rendered = markdown.toString();
			check(rendered.contains("container<KeyType,ValueType>"), "Container parameters reach Markdown");
			check(rendered.contains("map<V,K>"), "Swapped map parameters reach Markdown");
			System.out.println("Operator documentation: 13 XML signatures and Markdown rendering passed");
		} finally {
			try (var paths = Files.walk(output)) {
				for (final Path path : paths.sorted(java.util.Comparator.reverseOrder()).toList()) Files.delete(path);
			}
		}
	}

	private static void check(final boolean condition, final String message) {
		if (!condition) throw new AssertionError(message);
	}

	private static final class DocumentationProcessor extends AbstractProcessor {
		@Override
		public Set<String> getSupportedAnnotationTypes() { return Set.of("*"); }

		@Override
		public Set<String> getSupportedOptions() { return Set.of("doc"); }

		@Override
		public SourceVersion getSupportedSourceVersion() { return SourceVersion.latestSupported(); }

		@Override
		public boolean process(final Set<? extends TypeElement> annotations, final RoundEnvironment round) {
			if (!round.processingOver()) {
				final var context = new ProcessorContext(processingEnv);
				context.setRoundEnvironment(round);
				new DocProcessor().process(context);
			}
			return false;
		}
	}
}
