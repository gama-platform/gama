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
					import gama.api.types.file.GamaFolderFile;
					import gama.api.types.graph.IGraph;
					interface IScope {}
					interface IShape {}
					interface IPoint {}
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
					    // Issue #255: mirror the return types and type providers in Files and Graphs.
					    @operator(value="directory", type=30, index_type=1, content_type=4)
					    @doc("Existing directory")
					    static GamaFolderFile directory(IScope scope, String path) { return null; }
					    @operator(value="new_folder", type=30, index_type=1, content_type=4)
					    @doc("Create directory")
					    static GamaFolderFile newFolder(IScope scope, String path) { return null; }
					    @operator(value="spatial_graph", index_type=ITypeProvider.CONTENT_TYPE_AT_INDEX+1)
					    @doc("Spatial graph")
					    static IGraph spatialGraph(IScope scope, IContainer vertices) { return null; }
					}
					class SpatialTransformations {
					    @operator(value={"split_geometry","to_rectangles"}, content_type=13, category="Spatial operators")
					    @doc("Shared rectangle dimensions")
					    static java.util.List<IShape> toRectangle(IScope scope, IShape geom, IPoint dimensions) { return null; }
					    @operator(value={"split_geometry","to_squares"}, content_type=13, category="Spatial operators")
					    @doc("Shared square dimensions")
					    static java.util.List<IShape> toSquares(IScope scope, IShape geom, Double dimensions) { return null; }
					    @operator(value={"split_geometry","to_rectangles"}, content_type=13, category="Spatial operators")
					    @doc("Shared rectangle grid")
					    static java.util.List<IShape> to_rectangle(IScope scope, IShape geom, int cols, int rows) { return null; }
					    @operator(value="to_rectangles", content_type=13, category="Spatial operators")
					    @doc("Independent rectangle dimensions")
					    static java.util.List<IShape> to_rectangle(IScope scope, IShape geom, IPoint dimensions, boolean overlaps) { return null; }
					    @operator(value="to_rectangles", content_type=13, category="Spatial operators")
					    @doc("Independent rectangle grid")
					    static java.util.List<IShape> to_rectangle(IScope scope, IShape geom, int cols, int rows, boolean overlaps) { return null; }
					    @operator(value="to_squares", content_type=13, category="Spatial operators")
					    @doc("Independent square dimensions")
					    static java.util.List<IShape> to_squares(IScope scope, IShape geom, Double dimensions, boolean overlaps) { return null; }
					}
					class AliasOperators {
					    @operator(value={"one_of","any","any","selection_subset",""}, type=ITypeProvider.CONTENT_TYPE_AT_INDEX+1,
					        concept="container", category="Containers-related operators")
					    @doc(value="Shared selection documentation", see="raw", examples=@gama.annotations.example("one_of([1,2])"))
					    public static Object selection(IScope scope, java.util.List<Integer> values) { return null; }
					    @operator(value={"one_of","any"}, type=4, category="Containers-related operators")
					    @doc("Shared string selection")
					    public static String selection(String value) { return null; }
					    @operator(value={"hidden_primary","hidden_alias"}, internal=true)
					    public static int hidden(int value) { return value; }
					    @operator(value={"old_primary","old_alias"}) @doc(deprecated="Removed")
					    public static int old(int value) { return value; }
					}
					""";
			final List<JavaFileObject> units = List.of(source("fixtures/Containers.java", source),
					source("gama/api/types/file/GamaFolderFile.java",
							"package gama.api.types.file; public class GamaFolderFile {}"),
					source("gama/api/types/graph/IGraph.java",
							"package gama.api.types.graph; public interface IGraph<V,E> {}"));
			final var compiler = ToolProvider.getSystemJavaCompiler();
			try (var files = compiler.getStandardFileManager(null, null, null)) {
				final var task = compiler.getTask(null, files, null,
						List.of("-proc:only", "-Adoc=true", "-d", output.toString()), null, units);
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
					{ "nestedContent", "list<list<string>>" }, { "fallback", "string" }, { "invalid", "string" },
					{ "directory", "directory" }, { "new_folder", "directory" },
					{ "spatial_graph", "graph<unknown,unknown>" } }) {
				final String actual = xpath.evaluate(path.formatted(expectation[0]) + "/@returnType", document);
				check(expectation[1].equals(actual), expectation[0] + ": expected " + expectation[1] + ", got " + actual);
			}
			check("2".equals(xpath.evaluate("count(" + path.formatted("nested") + "/operand)", document)),
					"IScope is not a GAML operand");
			for (final String[] expectation : new String[][] {
					{ "split_geometry", "3" }, { "to_rectangles", "4" }, { "to_squares", "2" },
					{ "one_of", "2" }, { "any", "2" }, { "selection_subset", "1" } }) {
				check(expectation[1].equals(xpath.evaluate("count(" + path.formatted(expectation[0]) + ")", document)),
						"All and only the declared overloads for " + expectation[0]);
			}
			check("1".equals(xpath.evaluate("count(" + path.formatted("to_rectangles")
					+ "[count(operand)=2 and operand[1]/@type='geometry' and operand[2]/@type='point'])", document)),
					"Issue #129: shared (geometry,point) overload reaches to_rectangles");
			check("0".equals(xpath.evaluate("count(" + path.formatted("to_rectangles")
					+ "[operand[2]/@type='float'])", document)), "Do not copy the square overload to to_rectangles");
			check("0".equals(xpath.evaluate("count(/doc/operators/operator[@name='to_rectangles' or @name='to_squares'"
					+ " or @name='selection_subset']"
					+ "/@alternativeNameOf)", document)), "Partial aliases are not described as fully equivalent");
			check("one_of".equals(xpath.evaluate("/doc/operators/operator[@name='any']/@alternativeNameOf", document)),
					"Keep the link for names sharing every overload");
			final String any = "/doc/operators/operator[@name='any']";
			check(xpath.evaluate(any + "/documentation/result", document).contains("Shared selection documentation"),
					"Alias receives its method documentation");
			check("1".equals(xpath.evaluate("count(" + any + "/documentation//example)", document)),
					"Alias receives examples once despite duplicate names");
			check("1".equals(xpath.evaluate("count(" + any + "/documentation/seeAlso/see[@id='raw'])", document)),
					"Alias receives see-also links");
			check("1".equals(xpath.evaluate("count(" + any
					+ "/operatorCategories/category[@id='Containers-related operators'])", document)), "Alias categories");
			check("1".equals(xpath.evaluate("count(" + any + "/concepts/concept[@id='container'])", document)),
					"Alias concepts");
			check("0".equals(xpath.evaluate("count(/doc/operators/operator[@name='' or starts-with(@name,'hidden_')"
					+ " or starts-with(@name,'old_')])", document)), "Skip empty, internal and deprecated names");

			final var markdown = new java.io.StringWriter();
			final var transformer = TransformerFactory.newInstance().newTransformer(new StreamSource(Path.of(
					"gama.documentation/files/input/xsl/xml2md/docGama-OperatorsSplitted-xml2md.xsl").toFile()));
			transformer.setOutputProperty(OutputKeys.METHOD, "text");
			transformer.transform(new StreamSource(xml.toFile()), new StreamResult(markdown));
			final String rendered = markdown.toString();
			check(rendered.contains("container<KeyType,ValueType>"), "Container parameters reach Markdown");
			check(rendered.contains("map<V,K>"), "Swapped map parameters reach Markdown");
			check(rendered.contains("--->  `directory`"), "Directory return type reaches Markdown");
			check(rendered.contains("--->  `graph<unknown,unknown>`"), "Graph return type reaches Markdown");
			check(!rendered.contains("gama.api.types."), "No qualified Java type names in Markdown");
			final String rectangles = rendered.substring(rendered.indexOf("### `to_rectangles`"),
					rendered.indexOf("### `to_squares`"));
			check(rectangles.contains("**`to_rectangles`** (`geometry` , `point`) --->  `list<geometry>`"),
					"Missing rectangle overload reaches Markdown");
			check(!rectangles.contains("Same signification as"), "No full-equivalence message for partial aliases");
			check(rendered.contains("Same signification as [one_of]"), "Pure alias link reaches Markdown");
			System.out.println("Operator documentation: type signatures, alias overloads, metadata and Markdown rendering passed");
		} finally {
			try (var paths = Files.walk(output)) {
				for (final Path path : paths.sorted(java.util.Comparator.reverseOrder()).toList()) Files.delete(path);
			}
		}
	}

	private static JavaFileObject source(final String path, final String contents) {
		return new SimpleJavaFileObject(URI.create("string:///" + path), JavaFileObject.Kind.SOURCE) {
			@Override
			public CharSequence getCharContent(final boolean ignoreEncodingErrors) { return contents; }
		};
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
