/*******************************************************************************************************
 *
 * Strings.java, in gama.core, is part of the source code of the GAMA modeling and simulation platform (v.2025-03).
 *
 * (c) 2007-2026 UMI 209 UMMISCO IRD/SU & Partners (IRIT, MIAT, ESPACE-DEV, CTU)
 *
 * Visit https://github.com/gama-platform/gama for license information and contacts.
 *
 ********************************************************************************************************/
package gama.gaml.operators;

import java.nio.charset.StandardCharsets;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.StringJoiner;
import java.util.StringTokenizer;
import java.util.regex.MatchResult;
import java.util.regex.Pattern;
import java.util.regex.PatternSyntaxException;

import gama.annotations.doc;
import gama.annotations.example;
import gama.annotations.no_fuzz_test;
import gama.annotations.no_test;
import gama.annotations.operator;
import gama.annotations.test;
import gama.annotations.tests;
import gama.annotations.usage;
import gama.annotations.constants.IKeyword;
import gama.annotations.support.IConcept;
import gama.annotations.support.IOperatorCategory;
import gama.api.GAMA;
import gama.api.exceptions.GamaRuntimeException;
import gama.api.gaml.types.Cast;
import gama.api.gaml.types.IType;
import gama.api.gaml.types.Types;
import gama.api.runtime.scope.IScope;
import gama.api.types.list.GamaListFactory;
import gama.api.types.list.IList;
import gama.api.utils.StringUtils;
import gama.api.utils.files.CompressionUtils;

/**
 * {@code Strings} provides GAML language operators for string manipulation, organized into the following operator
 * families:
 *
 * <ul>
 * <li><b>Concatenation:</b> {@code +} (binary), {@code concatenate} (list &rarr; string, with optional separator)</li>
 * <li><b>Substring / access:</b> {@code copy_between}, {@code at} ({@code @}), {@code reverse}, {@code first},
 * {@code last}</li>
 * <li><b>Search:</b> {@code in}, {@code contains}, {@code contains_any}, {@code contains_all}, {@code index_of},
 * {@code last_index_of}, {@code starts_with}, {@code ends_with}</li>
 * <li><b>Case conversion:</b> {@code upper_case}, {@code lower_case}, {@code capitalize}</li>
 * <li><b>Splitting:</b> {@code split_with} / {@code tokenize}, {@code tokenize_regex}</li>
 * <li><b>Replacement:</b> {@code replace}, {@code replace_regex}</li>
 * <li><b>Information:</b> {@code length}, {@code empty}, {@code is_number}, {@code char}, {@code trim}</li>
 * <li><b>Compression:</b> {@code compress} / {@code zip}, {@code uncompress} / {@code unzip}</li>
 * </ul>
 *
 * <h3>Index convention</h3>
 * <p>
 * All character and substring indices are <b>0-based</b>, consistent with Java's {@link String} API. For example,
 * {@code 'abc' at 0} returns {@code 'a'}.
 * </p>
 *
 * <h3>Unicode awareness</h3>
 * <p>
 * All string comparisons and substring operations delegate to Java's {@link String} internals and are therefore
 * Unicode-aware (UTF-16 code units).
 * </p>
 *
 * <h3>Empty string</h3>
 * <p>
 * The empty string {@code ''} is a valid operand in all operators unless otherwise stated in the individual operator
 * documentation. Operations requiring a string reject nil with a GAML error.
 * </p>
 *
 * @author Alexis Drogoul (original), GAMA development team
 * @see gama.api.utils.StringUtils
 * @see gama.gaml.operators.Cast
 */

/**
 * The Class Strings.
 */
@SuppressWarnings ({ "rawtypes" })
public class Strings {

	private static String requireString(final String value, final String operator) {
		if (value == null)
			throw GamaRuntimeException.error(operator + ": the string operand must not be nil", GAMA.getRuntimeScope());
		return value;
	}

	/** Precompiled line-start pattern for {@link #indent(String, int)}. */
	private static final Pattern LINE_START_PATTERN = Pattern.compile("(?m)^");

	/** Upper bound for cached compiled regex patterns used by string operators. */
	private static final int REGEX_CACHE_SIZE = 256;

	/** Small LRU cache to avoid recompiling frequently reused regex patterns. */
	private static final Map<String, Pattern> REGEX_CACHE =
			Collections.synchronizedMap(new LinkedHashMap<>(REGEX_CACHE_SIZE, 0.75f, true) {

				@Override
				protected boolean removeEldestEntry(final Map.Entry<String, Pattern> eldest) {
					return size() > REGEX_CACHE_SIZE;
				}
			});

	/**
	 * Returns a compiled regex pattern from cache or compiles and stores it if missing.
	 *
	 * @param pattern
	 *            the regex source
	 * @return the compiled {@link Pattern}
	 * @throws PatternSyntaxException
	 *             if the regex is invalid
	 */
	private static Pattern getCachedPattern(final String pattern) {
		synchronized (REGEX_CACHE) {
			final Pattern cached = REGEX_CACHE.get(pattern);
			if (cached != null) return cached;
			final Pattern compiled = Pattern.compile(pattern);
			REGEX_CACHE.put(pattern, compiled);
			return compiled;
		}
	}

	/**
	 * Op plus.
	 *
	 * @param a
	 *            the a
	 * @param b
	 *            the b
	 * @return the string
	 */

	/**
	 * Op plus.
	 *
	 * @param a
	 *            the a
	 * @param b
	 *            the b
	 * @return the string
	 */
	@operator (
			value = IKeyword.PLUS,
			can_be_const = true,
			category = { IOperatorCategory.STRING },
			concept = { IConcept.STRING },
			doc = @doc ("Concatenates the two string operands"))
	@doc (
			usages = @usage (
					value = "if the left-hand and right-hand operand are a string, returns the concatenation of the two operands",
					examples = @example (
							value = "\"hello \" + \"World\"",
							equals = "\"hello World\"")))

	@tests ({ @test ("'a'+'b'='ab'"), @test ("''+'' = ''"), @test ("string a <- 'a'; a + '' = a"),
			@test ("'hello' + '' = 'hello'"), @test ("'' + 'world' = 'world'"),
			@test ("char(49) + \"_annees\" != \"10_annees\""), @test ("char(49) + \"_annees\" = \"1_annees\""),
			@test ("\"a\" + \"b\" = \"ab\"") })
	public static String opPlus(final String a, final String b) {
		return a + b;
	}

	/**
	 * Op plus.
	 *
	 * @param scope
	 *            the scope
	 * @param a
	 *            the a
	 * @param b
	 *            the b
	 * @return the string
	 * @throws GamaRuntimeException
	 *             the gama runtime exception
	 */

	/**
	 * Op plus.
	 *
	 * @param scope
	 *            the scope
	 * @param a
	 *            the a
	 * @param b
	 *            the b
	 * @return the string
	 * @throws GamaRuntimeException
	 *             the gama runtime exception
	 */
	@operator (
			value = IKeyword.PLUS,
			can_be_const = true,
			category = { IOperatorCategory.STRING },
			concept = { IConcept.STRING })
	@doc (
			value = "Concatenates the string with the string representation of any GAML object",
			returns = "a {@code string} concatenation",
			special_cases = { "If the right operand is nil, it is converted to the string 'nil'." },
			usages = @usage (
					value = "if the left-hand operand is a string, returns the concatenation of the two operands (the left-hand one beind casted into a string)",
					examples = @example (
							value = "\"hello \" + 12",
							equals = "\"hello 12\"")))
	@tests ({ @test ("'a' + 1 = 'a1'"), @test ("'a' + 1.5 = 'a1.5'"), @test ("'a' + true = 'atrue'"),
			@test ("(\"Result: \" + true) = \"Result: true\""), @test ("\"list \" + [1, 2] = \"list [1,2]\"") })
	public static String opPlus(final IScope scope, final String a, final Object b) throws GamaRuntimeException {
		return a + Cast.asString(scope, b);
	}

	/**
	 * Op concatenate.
	 *
	 * @param scope
	 *            the scope
	 * @param strings
	 *            the strings
	 * @return the string
	 * @throws GamaRuntimeException
	 *             the gama runtime exception
	 */

	/**
	 * Op concatenate.
	 *
	 * @param scope
	 *            the scope
	 * @param strings
	 *            the strings
	 * @return the string
	 * @throws GamaRuntimeException
	 *             the gama runtime exception
	 */
	@operator (
			value = { "concatenate", "join" },
			can_be_const = true,
			category = { IOperatorCategory.STRING },
			concept = { IConcept.STRING })
	@doc (
			masterDoc = true,
			returns = "a {@code string} that is the concatenation of all elements in order.",
			special_cases = { "If the list is empty, returns the empty string ''.",
					"If the list is nil, raises a GAML error.",
					"nil elements are converted to 'nil'." },
			usages = @usage (
					value = "concatenates a list of string into a string. More efficient than looping over the list and adding the strings individually",
					examples = @example (
							value = "concatenate(['a','bc'])",
							equals = "'abc'")))
	@tests ({ @test ("concatenate([]) = ''"), @test ("concatenate(['a']) = 'a'"),
			@test ("concatenate(['a','b','c']) = 'abc'"), @test ("concatenate([\"a\", \"b\", \"c\"]) = \"abc\"") })
	public static String opConcatenate(final IScope scope, final IList<String> strings) throws GamaRuntimeException {
		if (strings == null) throw GamaRuntimeException.error("concatenate: the list must not be nil", scope);
		StringBuilder sb = new StringBuilder();
		for (String s : strings) { sb.append(s); }
		return sb.toString();
	}

	/**
	 * Op concatenate sep.
	 *
	 * @param scope
	 *            the scope
	 * @param strings
	 *            the strings
	 * @param separator
	 *            the separator
	 * @return the string
	 * @throws GamaRuntimeException
	 *             the gama runtime exception
	 */

	/**
	 * Op concatenate sep.
	 *
	 * @param scope
	 *            the scope
	 * @param strings
	 *            the strings
	 * @param separator
	 *            the separator
	 * @return the string
	 * @throws GamaRuntimeException
	 *             the gama runtime exception
	 */
	@operator (
			value = { "concatenate", "join" },
			can_be_const = true,
			category = { IOperatorCategory.STRING },
			concept = { IConcept.STRING })
	@doc (
			returns = "a {@code string} with all elements joined by the separator.",
			special_cases = { "If the list is empty, returns the empty string ''.",
					"If the list or separator is nil, raises a GAML error.",
					"If the separator is empty, equivalent to concatenate/1." },
			usages = @usage (
					value = "concatenates a list of string into a string, inserting the separator between each. More efficient than looping over the list and adding the strings individually",
					examples = @example (
							value = "concatenate(['a','bc', 'cd'], '--')",
							equals = "'a--bc--cd'")))
	@test ("concatenate([], '--') = ''")
	@test ("concatenate(['a'], '--') = 'a'")
	@test ("concatenate(['a','b'], '') = 'ab'")
	public static String opConcatenateSep(final IScope scope, final IList<String> strings, final String separator)
			throws GamaRuntimeException {
		if (strings == null) throw GamaRuntimeException.error("concatenate: the list must not be nil", scope);
		if (separator == null) throw GamaRuntimeException.error("concatenate: the separator must not be nil", scope);
		StringJoiner sj = new StringJoiner(separator);
		for (String s : strings) { sj.add(s); }
		return sj.toString();
	}

	/**
	 * Op in.
	 *
	 * @param pattern
	 *            the pattern
	 * @param target
	 *            the target
	 * @return the boolean
	 */

	/**
	 * Op in.
	 *
	 * @param pattern
	 *            the pattern
	 * @param target
	 *            the target
	 * @return the boolean
	 */
	@operator (
			value = "in",
			can_be_const = true,
			category = { IOperatorCategory.STRING },
			concept = { IConcept.STRING })
	@doc (
			value = "Returns true if the left-hand string is contained in the right-hand string.",
			returns = "a {@code bool}.",
			special_cases = {
					"If the left operand is the empty string, returns true (the empty string is contained in any string).",
					"The test is case-sensitive." },
			usages =

			@usage (
					value = "if both operands are strings, returns true if the left-hand operand patterns is included in to the right-hand string;"),
			examples = @example (
					value = " 'bc' in 'abcded'",
					equals = "true"))
	@tests ({ @test ("'bc' in 'abcd'"), @test ("'' in 'abc'"), @test ("'abc' in 'abc'"), @test ("!('BC' in 'abcd')"),
			@test ("!('xyz' in 'abcd')"), @test ("\"ce\" in \"abcede\" = true"),
			@test ("\"ac\" in \"abcede\" = false") })
	public static Boolean opIn(final String pattern, final String target) {
		if (target == null) return false;
		requireString(pattern, "in");
		return target.contains(pattern);
	}

	/**
	 * Op contains.
	 *
	 * @param target
	 *            the target
	 * @param pattern
	 *            the pattern
	 * @return the boolean
	 */

	/**
	 * Op contains.
	 *
	 * @param target
	 *            the target
	 * @param pattern
	 *            the pattern
	 * @return the boolean
	 */
	@operator (
			value = "contains",
			can_be_const = true,
			category = { IOperatorCategory.STRING },
			concept = { IConcept.STRING })
	@doc (
			value = "Returns true if the left-hand string contains the right-hand string.",
			returns = "a {@code bool}.",
			special_cases = { "If the right operand is the empty string, returns true." },
			usages = @usage (
					value = "if both operands are strings, returns true if the right-hand operand contains the right-hand pattern;"),
			examples = @example (
					value = "'abcded' contains 'bc'",
					equals = "true"))
	@tests ({ @test ("'abcd' contains 'bc'"), @test ("'abcd' contains ''"), @test ("!('abcd' contains 'xyz')"),
			@test ("'abcded' contains 'bd' = false"), @test ("'abcded' contains 'cd' = true"),
			@test ("map<string, int> m1 <- [\"a\"::1, \"b\"::2]; map<string, int> m2 <- [\"c\"::3, \"d\"::4]; map<string, int> m3 <- m1 + m2; map<string, int> m4 <- m3 - [\"c\"::3]; m4.keys contains \"c\" = false"),
			@test ("\"hello\" contains \"ell\""), @test ("not (\"hello\" contains \"xyz\")"),
			@test ("\"\u65E5\u672C\u8A9E\" contains \"\u672C\"") })
	public static Boolean opContains(final String target, final String pattern) {
		return opIn(pattern, target);
	}

	/**
	 * Op contains any.
	 *
	 * @param target
	 *            the target
	 * @param l
	 *            the l
	 * @return the boolean
	 */

	/**
	 * Op contains any.
	 *
	 * @param target
	 *            the target
	 * @param l
	 *            the l
	 * @return the boolean
	 */
	@operator (
			value = "contains_any",
			can_be_const = true,
			expected_content_type = { IType.STRING },
			concept = { IConcept.STRING })
	@doc (
			value = "Returns true if the string contains at least one element of the list.",
			returns = "a {@code bool}.",
			special_cases = { "If the list is empty, returns false.", "Non-string elements in the list are ignored." },
			examples = @example (
					value = "\"abcabcabc\" contains_any [\"ca\",\"xy\"]",
					equals = "true"))
	@tests ({ @test ("'abc' contains_any ['a', 'z']"), @test ("!('abc' contains_any ['x','y','z'])"),
			@test ("!('abc' contains_any [])"), @test ("'abcabcabc' contains_any ['ca', \"gh\"] = true"),
			// GAMA doesn't have a direct string regex match operator that returns boolean easily without replacing,
			// but one can use `contains_any` or `replace_regex` to verify patterns.
			@test ("string s2 <- \"A1B2C3\"; s2 contains_any [\"1\", \"2\"] = true"),
			@test ("\"hello\" contains_any [\"xx\", \"lo\"]"),
			@test ("not (\"hello\" contains_any [\"xx\", \"yy\"])") })
	public static Boolean opContainsAny(final String target, final IList l) {
		for (final Object o : l) { if (o instanceof String && opContains(target, (String) o)) return true; }
		return false;
	}

	/**
	 * Op contains all.
	 *
	 * @param target
	 *            the target
	 * @param l
	 *            the l
	 * @return the boolean
	 */

	/**
	 * Op contains all.
	 *
	 * @param target
	 *            the target
	 * @param l
	 *            the l
	 * @return the boolean
	 */
	@operator (
			value = "contains_all",
			can_be_const = true,
			expected_content_type = { IType.STRING },
			concept = { IConcept.STRING })
	@doc (
			value = "Returns true if the string contains all the elements of the list.",
			returns = "a {@code bool}.",
			special_cases = { "If the list is empty, returns true (vacuously true).",
					"Non-string elements in the list cause the method to return false." },
			usages = @usage (
					value = "if the left-operand is a string, test whether the string contains all the element of the list;",
					examples = @example (
							value = "\"abcabcabc\" contains_all [\"ca\",\"xy\"]",
							equals = "false")))
	@tests ({ @test ("'abcabcabc' contains_all ['ab', 'bc']"), @test ("!('abc' contains_all ['ab','xyz'])"),
			@test ("'abc' contains_all []"), @test ("\"abcabcabc\" contains_all [\"ca\", \"xy\"] = false"),
			@test ("\"abcabcabc\" contains_all [\"ca\", \"ab\"] = true"),
			@test ("\"hello\" contains_all [\"he\", \"lo\"]"),
			@test ("not (\"hello\" contains_all [\"he\", \"xx\"])") })
	public static Boolean opContainsAll(final String target, final IList l) {
		for (final Object o : l) { if (!(o instanceof String) || !opContains(target, (String) o)) return false; }
		return true;
	}

	/**
	 * Starts with.
	 *
	 * @param target
	 *            the target
	 * @param pattern
	 *            the pattern
	 * @return the boolean
	 */
	@operator (
			value = "starts_with",
			can_be_const = true,
			category = { IOperatorCategory.STRING },
			concept = { IConcept.STRING })
	@doc (
			value = "Returns true if the left-hand string starts with the right-hand string, false otherwise.",
			usages = @usage (
					value = "if both operands are strings, returns true if the left-hand string starts with the right-hand string",
					examples = @example (
							value = "\"abcabcabc\" starts_with \"ab\"",
							equals = "true")))
	@tests ({ @test ("'abcabcabc' starts_with 'ab' = true"), @test ("'abcabcabc' starts_with 'bc' = false"),
			@test ("\"hello world\" starts_with \"hello\""), @test ("not (\"hello world\" starts_with \"world\")"),
			@test ("\"hello\" starts_with \"\""), @test ("\"hello\" starts_with \"hello\"") })
	public static Boolean startsWith(final String target, final String pattern) {
		if (target == null || pattern == null) return false;
		return target.startsWith(pattern);
	}

	/**
	 * Ends with.
	 *
	 * @param target
	 *            the target
	 * @param pattern
	 *            the pattern
	 * @return the boolean
	 */
	@operator (
			value = "ends_with",
			can_be_const = true,
			category = { IOperatorCategory.STRING },
			concept = { IConcept.STRING })
	@doc (
			value = "Returns true if the left-hand string ends with the right-hand string, false otherwise.",
			usages = @usage (
					value = "if both operands are strings, returns true if the left-hand string ends with the right-hand string",
					examples = @example (
							value = "\"abcabcabc\" ends_with \"bc\"",
							equals = "true")))
	@tests ({ @test ("'abcabcabc' ends_with 'bc' = true"), @test ("'abcabcabc' ends_with 'ab' = false"),
			@test ("\"hello world\" ends_with \"world\""), @test ("not (\"hello world\" ends_with \"hello\")") })
	public static Boolean endsWith(final String target, final String pattern) {
		if (target == null || pattern == null) return false;
		return target.endsWith(pattern);
	}

	/**
	 * Op index of.
	 *
	 * @param target
	 *            the target
	 * @param pattern
	 *            the pattern
	 * @return the integer
	 */

	/**
	 * Op index of.
	 *
	 * @param target
	 *            the target
	 * @param pattern
	 *            the pattern
	 * @return the integer
	 */
	@operator (
			value = "index_of",
			can_be_const = true,
			category = { IOperatorCategory.STRING },
			concept = { IConcept.STRING })
	@doc (
			value = "Returns the index of the first occurrence of the right-hand string in the left-hand string. The index is 0-based and counts Unicode code points.",
			returns = "an {@code int} &ge; 0 if found, or -1 if not found.",
			special_cases = { "If the pattern is not found, returns -1.",
					"If the pattern is the empty string, returns 0." },
			usages = @usage (
					value = "if both operands are strings, returns the index within the left-hand string of the first occurrence of the given right-hand string",
					examples = @example (
							value = "\"abcabcabc\" index_of \"ca\"",
							equals = "2")))
	@tests ({ @test ("'abcabcabc' index_of 'ca' = 2"), @test ("'abcabcabc' index_of 'x' = -1"),
			@test ("'abcabcabc' index_of '' = 0"), @test ("\"abcgrbd\" index_of \"bd\" = 5"),
			@test ("\"abcgr\" index_of \"g\" = 3"), @test ("(\"abgrbdcghbd\" index_of \"bd\") = 4"),
			@test ("(\"abcgrbc\" index_of \"bc\") = 1"), @test ("\"hello\" index_of \"l\" = 2"),
			@test ("\"hello\" index_of \"z\" = -1") })
	public static Integer opIndexOf(final String target, final String pattern) {
		requireString(target, "index_of");
		requireString(pattern, "index_of");
		final int index = target.indexOf(pattern);
		return index < 0 ? -1 : target.codePointCount(0, index);
	}

	/**
	 * Op last index of.
	 *
	 * @param target
	 *            the target
	 * @param pattern
	 *            the pattern
	 * @return the integer
	 */

	/**
	 * Op last index of.
	 *
	 * @param target
	 *            the target
	 * @param pattern
	 *            the pattern
	 * @return the integer
	 */
	@operator (
			value = "last_index_of",
			can_be_const = true,
			category = { IOperatorCategory.STRING },
			concept = { IConcept.STRING })
	@doc (
			value = "Returns the 0-based Unicode code-point index of the last occurrence, or -1 if not found.",
			usages = @usage (
					value = "if both operands are strings, returns the index within the left-hand string of the rightmost occurrence of the given right-hand string",
					examples = @example (
							value = "\"abcabcabc\" last_index_of \"ca\"",
							equals = "5")))
	@tests ({ @test ("'abcabcabc' last_index_of 'x' = -1"), @test ("'abcabcabc' last_index_of 'ca' = 5"),
			@test ("\"abcgrbd\" last_index_of \"bd\" = 5"), @test ("(\"abgrbdcghbd\" last_index_of \"bd\") = 9"),
			@test ("(\"abcgrbc\" last_index_of \"bc\") = 5"), @test ("\"hello\" last_index_of \"l\" = 3"),
			@test ("\"hello\" last_index_of \"z\" = -1") })
	public static Integer opLastIndexOf(final String target, final String pattern) {
		requireString(target, "last_index_of");
		requireString(pattern, "last_index_of");
		final int index = target.lastIndexOf(pattern);
		return index < 0 ? -1 : target.codePointCount(0, index);
	}

	/**
	 * Op copy.
	 *
	 * @param target
	 *            the target
	 * @param beginIndex
	 *            the begin index
	 * @param endIndex
	 *            the end index
	 * @return the string
	 */

	/**
	 * Op copy.
	 *
	 * @param target
	 *            the target
	 * @param beginIndex
	 *            the begin index
	 * @param endIndex
	 *            the end index
	 * @return the string
	 */
	@operator (
			value = { "copy_between" /* , "copy" */ },
			can_be_const = true,
			category = { IOperatorCategory.STRING },
			concept = { IConcept.STRING })
	@doc (
			value = "Copies the string between Unicode code-point indices, including the begin index and excluding the end index.",
			examples = @example (
					value = "copy_between(\"abcabcabc\", 2,6)",
					equals = "\"cabc\""))
	@tests ({ @test ("copy_between(\"abcabcabc\", 2, 6) != \"cabca\""),
			@test ("copy_between(\"abcabcabc\", 2, 6) = \"cabc\""),
			// the end index is excluded
			@test ("copy_between(\"hello world\", 2, 5) = \"llo\""),
			@test ("copy_between(\"hello world\", 0, 5) = \"hello\""), @test ("copy_between(\"hello\", 3, 1) = \"\""),
			@test ("copy_between(\"hello\", -5, 50) = \"hello\""), @test ("\"\" copy_between(0, 3) = \"\"") })
	public static String opCopy(final String target, final Integer beginIndex, final Integer endIndex) {
		final int bIndex = beginIndex < 0 ? 0 : beginIndex;
		final int eIndex = Math.min(endIndex, length(target));
		if (bIndex >= eIndex) return "";
		return target.substring(target.offsetByCodePoints(0, bIndex), target.offsetByCodePoints(0, eIndex));
	}

	/**
	 * Op tokenize.
	 *
	 * @param scope
	 *            the scope
	 * @param target
	 *            the target
	 * @param pattern
	 *            the pattern
	 * @return the i list
	 */

	/**
	 * Op tokenize.
	 *
	 * @param scope
	 *            the scope
	 * @param target
	 *            the target
	 * @param pattern
	 *            the pattern
	 * @return the i list
	 */
	@operator (
			value = { "split_with", "tokenize", "split" },
			content_type = IType.STRING,
			can_be_const = true,
			category = { IOperatorCategory.STRING },
			concept = { IConcept.STRING })
	@doc (
			value = "Returns a list containing the sub-strings (tokens) of the left-hand operand delimited by each of the characters of the right-hand operand.",
			masterDoc = true,
			comment = "Delimiters themselves are excluded from the resulting list.",
			examples = @example (
					value = "'to be or not to be,that is the question' split_with ' ,'",
					equals = "['to','be','or','not','to','be','that','is','the','question']"))
	@tests ({ @test ("split_with('a,b,c', ',') = ['a','b','c']"), @test ("split_with('', ',') = []"),
			@test ("string s1 <- \"apple,banana,orange\"; list<string> fruits <- s1 split_with \",\"; length(fruits) = 3"),
			@test ("string s12 <- \"apple,banana,orange\"; list<string> fruits2 <- s12 split_with \",\"; fruits2[1] = \"banana\""),
			@test ("string s2 <- \"apple  banana \\t orange\"; list<string> parts <- s2 split_with \" \\t\"; parts = [\"apple\", \"banana\", \"orange\"]"),
			@test ("list<string> parts2 <- \"a-b-c\" split_with \"-\"; parts2 = [\"a\", \"b\", \"c\"]"),
			@test ("\"one two  three\" tokenize \" \" = [\"one\", \"two\", \"three\"]"),
			@test ("\"hello world\" split_with \" \" = [\"hello\", \"world\"]"),
			// no delimiter, no split
			@test ("\"hello\" split_with \",\" = [\"hello\"]"), @test ("\"\" split_with \",\" = []"),
			@test ("\"hello\" split_with \"\" = [\"hello\"]"),
			@test ("\"\uD83D\uDE00\uD83D\uDE00\" split_with \"\uD83D\uDE00\" = []"),
			@test ("\"a\uD83D\uDE00b\uD83D\uDE00c\" split_with \"\uD83D\uDE00\" = [\"a\", \"b\", \"c\"]") })
	public static IList opTokenize(final IScope scope, final String target, final String pattern) {
		return opTokenize(scope, target, pattern, false);
	}

	/**
	 * Op tokenize.
	 *
	 * @param scope
	 *            the scope
	 * @param target
	 *            the target
	 * @param pattern
	 *            the pattern
	 * @param completeSep
	 *            the complete sep
	 * @return the i list
	 */

	/**
	 * Op tokenize.
	 *
	 * @param scope
	 *            the scope
	 * @param target
	 *            the target
	 * @param pattern
	 *            the pattern
	 * @param completeSep
	 *            the complete sep
	 * @return the i list
	 */
	@operator (
			value = { "split_with", "tokenize", "split" },
			content_type = IType.STRING,
			can_be_const = true,
			category = { IOperatorCategory.STRING },
			concept = { IConcept.STRING })
	@doc (
			value = "Returns a list containing the sub-strings (tokens) of the left-hand operand delimited either by each of the characters of the right-hand operand (false) or by the whole right-hand operand (true).",
			usages = @usage (
					value = "when used  with an  additional boolean operand, it returns a list containing the sub-strings (tokens) of the left-hand operand delimited either by each of the characters of the right-hand operand (false) or by the whole right-hand operand (true)."),
			examples = { @example (
					value = "'aa::bb:cc' split_with ('::', true)",
					equals = "['aa','bb:cc']"),
					@example (
							value = "'aa::bb:cc' split_with ('::', false)",
							equals = "['aa','bb','cc']") })
	public static IList opTokenize(final IScope scope, final String target, final String pattern,
			final Boolean completeSep) {
		if (target == null || pattern == null)
			throw GamaRuntimeException.error("split_with: the string and separator must not be nil", scope);
		if (completeSep) return GamaListFactory.create(scope, Types.STRING, getCachedPattern(pattern).split(target));
		final StringTokenizer st = new StringTokenizer(target, pattern);
		return GamaListFactory.create(scope, Types.STRING, st);
	}

	/**
	 * Op tokenize regex.
	 *
	 * @param scope
	 *            the scope
	 * @param target
	 *            the target
	 * @param pattern
	 *            the pattern
	 * @return the i list
	 */
	@operator (
			value = { "tokenize_regex" },
			content_type = IType.STRING,
			can_be_const = true,
			category = { IOperatorCategory.STRING },
			concept = { IConcept.STRING })
	@doc (
			value = "Returns a list containing the sub-strings (tokens) of the left-hand operand computed by splitting it around matches of the given regular expression",
			usages = @usage (
					value = "if the left-hand operand is a string, returns a list of string splitted by the regular expression",
					examples = @example (
							value = "\"to be,or not to be,that is the question\" tokenize_regex \",| \"",
							equals = "['to','be','or','not','to','be','that','is','the','question']")))
	@tests ({ @test ("'a,b,c' tokenize_regex ',' = ['a','b','c']"), @test ("'' tokenize_regex ',' = ['']"),
			// with a regular expression
			@test ("\"a1b22c333\" tokenize_regex \"[0-9]+\" = [\"a\", \"b\", \"c\"]") })
	public static IList opTokenizeRegex(final IScope scope, final String target, final String pattern) {
		if (target == null) return GamaListFactory.create();
		if (pattern == null || pattern.isEmpty()) return GamaListFactory.create(scope, Types.STRING, target);
		return GamaListFactory.create(scope, Types.STRING, getCachedPattern(pattern).split(target));
	}

	/**
	 * Op replace.
	 *
	 * @param target
	 *            the target
	 * @param pattern
	 *            the pattern
	 * @param replacement
	 *            the replacement
	 * @return the string
	 */

	/**
	 * Op replace.
	 *
	 * @param target
	 *            the target
	 * @param pattern
	 *            the pattern
	 * @param replacement
	 *            the replacement
	 * @return the string
	 */
	@operator (
			value = { "replace" },
			can_be_const = true,
			category = { IOperatorCategory.STRING },
			concept = { IConcept.STRING })
	@doc (
			value = "Returns the string obtained by replacing by the third operand, in the first operand, all the sub-strings equal to the second operand",
			examples = @example (
					value = "replace('to be or not to be,that is the question','to', 'do')",
					equals = "'do be or not do be,that is the question'"),
			see = { "replace_regex" })
	@tests ({ @test ("replace('hello world', 'world', 'GAMA') = 'hello GAMA'"), @test ("replace('', 'x', 'y') = ''"),
			@test ("string original <- \"hello world\"; string mod <- original replace(\"world\", \"GAMA\"); mod = \"hello GAMA\""),
			@test ("string original2 <- \"hello world\"; string no_l <- original2 replace(\"l\", \"\"); no_l = \"heo word\""),
			@test ("\"hello world hello\" replace (\"hello\", \"bye\") = \"bye world bye\""),
			@test ("\"hello\" replace (\"z\", \"y\") = \"hello\""), @test ("\"hello\" replace (\"l\", \"\") = \"heo\""),
			@test ("\"a\uD83D\uDE00b\" replace (\"\uD83D\uDE00\", \"-\") = \"a-b\"") })
	public static String opReplace(final String target, final String pattern, final String replacement) {
		requireString(target, "replace");
		requireString(pattern, "replace");
		requireString(replacement, "replace");
		return target.replace(pattern, replacement);
	}

	/**
	 * Op replace regex.
	 *
	 * @param target
	 *            the target
	 * @param pattern
	 *            the pattern
	 * @param replacement
	 *            the replacement
	 * @return the string
	 */

	/**
	 * Op replace regex.
	 *
	 * @param target
	 *            the target
	 * @param pattern
	 *            the pattern
	 * @param replacement
	 *            the replacement
	 * @return the string
	 */
	@operator (
			value = { "replace_regex" },
			can_be_const = true,
			category = { IOperatorCategory.STRING },
			concept = { IConcept.STRING })
	@doc (
			value = "Returns the string obtained by replacing by the third operand, in the first operand, all the sub-strings that match the regular expression of the second operand. An invalid regular expression raises a GAML error.",
			examples = @example (
					value = "replace_regex(\"colour, color\", \"colou?r\", \"col\")",
					equals = "'col, col'"),
			see = { "replace" })
	@tests ({
			@test ("string original <- \"hello world\"; string regex_mod <- original replace_regex(\"o.*d\", \"O\"); regex_mod = \"hellO\""),
			@test ("\"\u00E9t\u00E9\" replace_regex (\"\u00E9\", \"e\") = \"ete\""),
			// groups can be used in the replacement
			@test ("\"hello world\" replace_regex (\"(\\\\w+) (\\\\w+)\", \"$2 $1\") = \"world hello\""),
			@test ("\"a1b22c333\" replace_regex (\"[0-9]+\", \"#\") = \"a#b#c#\""),
			@test ("\"a\uD83D\uDE00b\" replace_regex (\"\uD83D\uDE00\", \"-\") = \"a-b\"") })
	public static String opReplaceRegex(final String target, final String pattern, final String replacement) {
		requireString(target, "replace_regex");
		requireString(pattern, "replace_regex");
		requireString(replacement, "replace_regex");
		try {
			return getCachedPattern(pattern).matcher(target).replaceAll(replacement);
		} catch (final PatternSyntaxException e) {
			final var error = GamaRuntimeException.error("Invalid regular expression '" + pattern + "': "
					+ e.getDescription() + " at index " + e.getIndex(), GAMA.getRuntimeScope());
			error.initCause(e);
			throw error;
		}
	}

	/**
	 * Op regex matches.
	 *
	 * @param target
	 *            the target
	 * @param pattern
	 *            the pattern
	 * @return the i list
	 */

	/**
	 * Op regex matches.
	 *
	 * @param target
	 *            the target
	 * @param pattern
	 *            the pattern
	 * @return the i list
	 */
	@operator (
			value = { "regex_matches" },
			can_be_const = true,
			content_type = IType.STRING,
			category = { IOperatorCategory.STRING },
			concept = { IConcept.STRING })
	@doc (
			value = "Returns the list of sub-strings of the first operand that match the regular expression provided in the second operand",
			examples = @example (
					value = "regex_matches(\"colour, color\", \"colou?r\")",
					equals = "['colour','color']"),
			see = { "replace_regex" })
	@tests ({
			// 'regex_matches' returns every match of the pattern
			@test ("\"hello\" regex_matches \"h.*o\" = [\"hello\"]"),
			@test ("\"hello\" regex_matches \"h.l\" = [\"hel\"]"),
			@test ("\"a1b22c333\" regex_matches \"[0-9]+\" = [\"1\", \"22\", \"333\"]"),
			@test ("empty(\"Hello\" regex_matches \"hello\")") })
	public static IList<String> opRegexMatches(final String target, final String pattern) {
		if (pattern == null || pattern.isEmpty()) return GamaListFactory.create();
		requireString(target, "regex_matches");
		Pattern p;
		try {
			p = getCachedPattern(pattern);
		} catch (PatternSyntaxException e) {
			return target.contains(pattern) ? GamaListFactory.createWithoutCasting(Types.STRING, pattern)
					: GamaListFactory.create();
		}
		return GamaListFactory.wrap(Types.STRING, p.matcher(target).results().map(MatchResult::group).toList());
	}

	/**
	 * Checks if is gama number.
	 *
	 * @param s
	 *            the s
	 * @return the boolean
	 */

	/**
	 * Checks if is gama number.
	 *
	 * @param s
	 *            the s
	 * @return the boolean
	 */
	@operator (
			value = "is_number",
			can_be_const = true,
			category = { IOperatorCategory.STRING },
			concept = { IConcept.STRING })
	@doc (
			value = "tests whether the operand represents a numerical value",
			comment = "Note that the symbol . should be used for a float value (a string with , will not be considered as a numeric value). "
					+ "Symbols e and E are also accepted. A hexadecimal value should begin with #.",
			examples = { @example (
					value = "is_number(\"test\")",
					equals = "false"),
					@example (
							value = "is_number(\"123.56\")",
							equals = "true"),
					@example (
							value = "is_number(\"-1.2e5\")",
							equals = "true"),
					@example (
							value = "is_number(\"1,2\")",
							equals = "false"),
					@example (
							value = "is_number(\"#12FA\")",
							equals = "true") })
	@tests ({ @test ("is_number('42')"), @test ("is_number('3.14')"), @test ("!is_number('abc')"),
			@test ("!is_number('')"), @test ("is_number(\"123.56\") = true"), @test ("is_number(\"test\") = false"),
			@test ("is_number(\"123,56\") = false"), @test ("is_number(\"-123.56\") = true"),
			@test ("not is_number(\"NaN\")"), @test ("is_number(\"123.45\") = true"),
			@test ("is_number(\"12A\") = false"), @test ("is_number(\"12 apples\") = false") })
	public static Boolean isGamaNumber(final String s) {
		return StringUtils.isGamaNumber(s);
	}

	/**
	 * Reverse.
	 *
	 * @param s
	 *            the s
	 * @return the string
	 */

	/**
	 * Reverse.
	 *
	 * @param s
	 *            the s
	 * @return the string
	 */
	@operator (
			value = "reverse",
			can_be_const = true,
			category = { IOperatorCategory.STRING },
			concept = { IConcept.STRING })
	@doc (
			usages = @usage (
					value = "if it is a string, reverse returns a new string with characters in the reversed order",
					examples = @example (
							value = "reverse ('abcd')",
							equals = "'dcba'")))
	@tests ({ @test ("reverse('') = ''"), @test ("reverse('abc') = 'cba'"), @test ("reverse('a') = 'a'"),
			@test ("reverse(\"hello\") = \"olleh\""), @test ("reverse(\"\") = \"\"") })
	static public String reverse(final String s) {
		requireString(s, "reverse");
		final StringBuilder buf = new StringBuilder(s);
		buf.reverse();
		return buf.toString();
	}

	/**
	 * Checks if is empty.
	 *
	 * @param s
	 *            the s
	 * @return the boolean
	 */

	/**
	 * Checks if is empty.
	 *
	 * @param s
	 *            the s
	 * @return the boolean
	 */
	@operator (
			value = "empty",
			can_be_const = true,
			category = { IOperatorCategory.STRING },
			concept = { IConcept.STRING })
	@doc (
			usages = @usage (
					value = "if it is a string, empty returns true if the string does not contain any character, and false otherwise",
					examples = @example (
							value = "empty ('abced')",
							equals = "false")))
	@tests ({ @test ("empty('abced') = false"), @test ("empty(\"\") = true"), @test ("empty(\"\")"),
			@test ("not empty(\" \")") })
	static public Boolean isEmpty(final String s) {
		return s != null && s.isEmpty();
	}

	/**
	 * First.
	 *
	 * @param s
	 *            the s
	 * @return the string
	 */

	/**
	 * First.
	 *
	 * @param s
	 *            the s
	 * @return the string
	 */
	@operator (
			value = "first",
			can_be_const = true,
			category = { IOperatorCategory.STRING },
			concept = { IConcept.STRING })
	@doc (
			usages = @usage (
					value = "if it is a string, first returns a string composed of its first Unicode code point",
					examples = @example (
							value = "first ('abce')",
							equals = "'a'")))
	@tests ({ @test ("first(\"ghaj\") = \"g\""), @test ("first(\"hello\") = \"h\""), @test ("first(\"\") = \"\"") })
	static public String first(final String s) {
		if (s == null || s.isEmpty()) return "";
		return s.substring(0, s.offsetByCodePoints(0, 1));
	}

	/**
	 * Last.
	 *
	 * @param s
	 *            the s
	 * @return the string
	 */

	/**
	 * Last.
	 *
	 * @param s
	 *            the s
	 * @return the string
	 */
	@operator (
			value = "last",
			can_be_const = true,
			category = { IOperatorCategory.STRING },
			concept = { IConcept.STRING })
	@doc (
			usages = @usage (
					value = "if it is a string, last returns a string composed of its last Unicode code point, or an empty string if the operand is empty",
					examples = @example (
							value = "last ('abce')",
							equals = "'e'")))
	@tests ({ @test ("last(\"ghaj\") = \"j\""), @test ("last(\"hello\") = \"o\""), @test ("last(\"\") = \"\"") })
	static public String last(final String s) {
		if (s == null || s.isEmpty()) return "";
		return s.substring(s.offsetByCodePoints(s.length(), -1));
	}

	/**
	 * Length.
	 *
	 * @param s
	 *            the s
	 * @return the integer
	 */

	/**
	 * Length.
	 *
	 * @param s
	 *            the s
	 * @return the integer
	 */
	@operator (
			value = "length",
			can_be_const = true,
			category = { IOperatorCategory.STRING },
			concept = { IConcept.STRING })
	@doc (
			usages = @usage (
					value = "if it is a string, length returns the number of Unicode code points, not UTF-16 code units or visual grapheme clusters",
					examples = @example (
							value = "length (\"I am an agent\")",
							equals = "13")))
	@tests ({ @test ("length('') = 0"), @test ("length('abc') = 3"), @test ("length(\"to be or not to be\") = 18"),
			@test ("length(\"hello\") = 5"), @test ("length(\"\") = 0") })
	static public Integer length(final String s) {
		if (s == null) return 0;
		return s.codePointCount(0, s.length());
	}

	/**
	 * Gets the.
	 *
	 * @param lv
	 *            the lv
	 * @param rv
	 *            the rv
	 * @return the string
	 */

	/**
	 * Gets the.
	 *
	 * @param lv
	 *            the lv
	 * @param rv
	 *            the rv
	 * @return the string
	 */
	@operator (
			value = { IKeyword.AT, "@" },
			can_be_const = true,
			category = { IOperatorCategory.STRING },
			concept = { IConcept.STRING })
	@doc (
			value = "Returns the Unicode code point at the given 0-based index as a string, or an empty string if the index is out of bounds.",
			examples = @example (
					value = "'abcdef' at 0",
					equals = "'a'"))
	@tests ({ @test ("\"hello\" at 0 = \"h\""), @test ("\"hello\" at 1 = \"e\""), @test ("\"hello\" at 10 = \"\""),
			@test ("\"hello\" at -1 = \"\"") })
	public static String get(final String lv, final int rv) {
		requireString(lv, "at");
		if (rv >= lv.codePointCount(0, lv.length()) || rv < 0) return "";
		final int index = lv.offsetByCodePoints(0, rv);
		return lv.substring(index, lv.offsetByCodePoints(index, 1));
	}

	/**
	 * As char.
	 *
	 * @param s
	 *            the s
	 * @return the string
	 */

	/**
	 * As char.
	 *
	 * @param s
	 *            the s
	 * @return the string
	 */
	@operator (
			value = "char",
			can_be_const = true,
			category = { IOperatorCategory.STRING },
			concept = { IConcept.STRING })
	@doc (
			usages = @usage (
					value = "converts ACSII integer value to character",
					examples = @example (
							value = "char (34)",
							equals = "'\"'")))
	@tests ({ @test ("char(65) = \"A\"") })
	static public String asChar(final Integer s) {
		if (s == null) return "";
		return Character.toString((char) s.byteValue());
	}

	/**
	 * Indent.
	 *
	 * @param s
	 *            the s
	 * @param nb
	 *            the nb
	 * @return the string
	 */

	/**
	 * Indent.
	 *
	 * @param s
	 *            the s
	 * @param nb
	 *            the nb
	 * @return the string
	 */
	@no_fuzz_test ("never returns or exhausts the memory with extreme values (found by fuzzing)")
	@operator (
			value = "indented_by",
			can_be_const = true,
			category = { IOperatorCategory.STRING },
			concept = { IConcept.STRING })
	@doc (
			value = "Converts a (possibly multiline) string by indenting it by a number -- specified by the second operand -- of tabulations to the right",
			examples = @example (
					value = "\"my\" + indented_by(\"text\", 1)",
					equals = "\"my	text\""))
	@tests ({
			// every line is shifted by the given number of tabulations
			@test ("\"hello\" indented_by 0 = \"hello\""), @test ("\"hello\" indented_by 2 = \"\\t\\thello\""),
			@test ("\"a\\nb\" indented_by 1 = \"\\ta\\n\\tb\"") })
	static public String indent(final String s, final int nb) {
		if (nb <= 0) return s;
		final StringBuilder sb = new StringBuilder(nb);
		for (int i = 0; i < nb; i++) { sb.append(StringUtils.TAB); }
		final String t = sb.toString();
		return LINE_START_PATTERN.matcher(s).replaceAll(t);
	}

	/**
	 * Trim.
	 *
	 * @param target
	 *            the target
	 * @return the string
	 */
	@operator (
			value = "trim",
			can_be_const = true,
			category = { IOperatorCategory.STRING },
			concept = { IConcept.STRING })
	@doc (
			value = "Returns a copy of the string, with leading and trailing whitespace omitted.",
			usages = @usage (
					value = "if the operand is a string, returns the string without leading and trailing whitespace",
					examples = @example (
							value = "trim(\"  abc  \")",
							equals = "\"abc\"")))
	@tests ({ @test ("trim('  abc  ') = 'abc'"), @test ("trim('abc') = 'abc'"),
			@test ("trim(\"  hello  \") = \"hello\""), @test ("trim(\" \\t hello world \\n\") = \"hello world\""),
			@test ("trim(\"   \") = \"\"") })
	public static String trim(final String target) {
		if (target == null) return null;
		return target.trim();
	}

	/**
	 * To lower case.
	 *
	 * @param s
	 *            the s
	 * @return the string
	 */

	/**
	 * To lower case.
	 *
	 * @param s
	 *            the s
	 * @return the string
	 */
	@operator (
			value = "lower_case",
			can_be_const = true,
			category = { IOperatorCategory.STRING },
			concept = { IConcept.STRING })
	@doc (
			value = "Converts all of the characters in the string operand to lower case",
			examples = @example (
					value = "lower_case(\"Abc\")",
					equals = "'abc'"),
			see = { "upper_case" })
	@tests ({ @test ("lower_case('') = ''"), @test ("lower_case('HELLO') = 'hello'"),
			@test ("lower_case(\"HjkLM\") = \"hjklm\""), @test ("lower_case(\"AbC\") = \"abc\""),
			@test ("lower_case(\"ABC\") = \"abc\""), @test ("lower_case(\"\u00C9\u03A9\") = \"\u00E9\u03C9\"") })
	static public String toLowerCase(final String s) {
		if (s == null) return s;
		return s.toLowerCase();
	}

	/**
	 * To upper case.
	 *
	 * @param s
	 *            the s
	 * @return the string
	 */

	/**
	 * To upper case.
	 *
	 * @param s
	 *            the s
	 * @return the string
	 */
	@operator (
			value = "upper_case",
			can_be_const = true,
			category = { IOperatorCategory.STRING },
			concept = { IConcept.STRING })
	@doc (
			value = "Converts all of the characters in the string operand to upper case",
			examples = @example (
					value = "upper_case(\"Abc\")",
					equals = "'ABC'"),
			see = { "lower_case" })
	@tests ({ @test ("upper_case('') = ''"), @test ("upper_case('hello') = 'HELLO'"),
			@test ("upper_case(\"GaMa\") = \"GAMA\""), @test ("upper_case(\"Abc\") = \"ABC\""),
			@test ("upper_case(\"stra\u00DFe\") = \"STRASSE\""),
			@test ("upper_case(\"\u00E9\u03C9\") = \"\u00C9\u03A9\"") })
	static public String toUpperCase(final String s) {
		if (s == null) return s;
		return s.toUpperCase();
	}

	/**
	 * Capitalize.
	 *
	 * @param str
	 *            the str
	 * @return the string
	 */

	/**
	 * Capitalize.
	 *
	 * @param scope
	 *            the scope
	 * @param str
	 *            the str
	 * @return the string
	 */
	@operator (
			value = "capitalize",
			can_be_const = true,
			category = { IOperatorCategory.STRING },
			concept = { IConcept.STRING })
	@doc (
			value = "Returns a string where the first letter is capitalized",
			examples = @example (
					value = "capitalize(\"abc\")",
					equals = "'Abc'"),
			see = { "lower_case", "upper_case" })
	@tests ({
			// only the first letter is capitalized
			@test ("capitalize(\"hello world\") = \"Hello world\""), @test ("capitalize(\"Hello\") = \"Hello\""),
			@test ("capitalize(\"\") = \"\"") })
	public static String capitalize(final IScope scope, final String str) {
		if (str == null) throw GamaRuntimeException.error("String cannot be null", scope);
		if (str.isEmpty()) return str;
		final int end = str.offsetByCodePoints(0, 1);
		return str.substring(0, end).toUpperCase().concat(str.substring(end));
	}

	/**
	 * Whitespace check.
	 */
	@operator (
			value = { "whitespace", "is_whitespace" },
			can_be_const = true,
			category = { IOperatorCategory.STRING },
			concept = { IConcept.STRING })
	@doc (
			value = "Returns true if the string is composed of whitespaces only",
			examples = @example (
					value = "whitespace(\"   \")",
					equals = "true"))
	@tests ({ @test ("whitespace('   ') = true"), @test ("whitespace('a') = false"), @test ("is_whitespace(\"  \\t\")"),
			@test ("not is_whitespace(\" a \")") })
	public static Boolean isWhitespace(final String target) {
		if (target == null) return false;
		return target.trim().isEmpty() && !target.isEmpty();
	}

	/**
	 * Format.
	 */
	@operator (
			value = "format",
			can_be_const = true,
			category = { IOperatorCategory.STRING },
			concept = { IConcept.STRING })
	@doc (
			value = "Formats the given string by inserting values from the list into it",
			examples = @example (
					value = "format(\"Hello %s\", [\"world\"])",
					equals = "\"Hello world\""))
	@test ("format('Hello %s', ['world']) = 'Hello world'")
	public static String format(final String target, final IList<?> values) {
		if (target == null) return null;
		if (values == null || values.isEmpty()) return target;
		return String.format(target, values.toArray());
	}

	/**
	 * Replace first.
	 */
	@operator (
			value = "replace_first",
			can_be_const = true,
			category = { IOperatorCategory.STRING },
			concept = { IConcept.STRING })
	@doc (
			value = "Returns a string where the first occurrence of the right-hand string is replaced by the third one",
			examples = @example (
					value = "replace_first(\"abcabc\", \"a\", \"d\")",
					equals = "\"dbcabc\""))
	@tests ({ @test ("replace_first('abcabc', 'a', 'd') = 'dbcabc'"),
			@test ("\"hello world hello\" replace_first (\"hello\", \"bye\") = \"bye world hello\"") })
	public static String replaceFirst(final String target, final String pattern, final String replacement) {
		if (target == null) return null;
		if (pattern == null || pattern.isEmpty()) return target;
		requireString(replacement, "replace_first");
		final int idx = target.indexOf(pattern);
		if (idx < 0) return target;
		return new StringBuilder(target.length() - pattern.length() + replacement.length())
				.append(target, 0, idx).append(replacement).append(target, idx + pattern.length(), target.length())
				.toString();
	}

	/**
	 * Count.
	 */
	@operator (
			value = "count",
			can_be_const = true,
			category = { IOperatorCategory.STRING },
			concept = { IConcept.STRING })
	@doc (
			value = "Counts the number of time a specific string appears in another one",
			examples = @example (
					value = "count(\"abcabc\", \"a\")",
					equals = "2"))
	@tests ({ @test ("count('abcabc', 'a') = 2"),
			@test ("list<int> numbers <- [3, 1, 4, 1, 5, 9, 2, 6]; numbers count (each = 1) = 2"),
			@test ("list<int> numbers2 <- [1, 2, 3, 4, 5]; int count_even <- numbers2 count (each mod 2 = 0); count_even = 2"),
			@test ("map<string, int> m1 <- [\"a\"::1, \"b\"::2, \"c\"::3, \"d\"::4]; int c1 <- m1 count (each > 2); c1 = 2") })
	public static Integer count(final String target, final String pattern) {
		if (target == null || pattern == null || pattern.isEmpty()) return 0;
		int c = 0;
		int index = 0;
		while ((index = target.indexOf(pattern, index)) != -1) {
			c++;
			index += pattern.length();
		}
		return c;
	}

	/**
	 * Is alphanum.
	 */
	@operator (
			value = "is_alphanum",
			can_be_const = true,
			category = { IOperatorCategory.STRING },
			concept = { IConcept.STRING })
	@doc (
			value = "Returns true if the string is alphanumerical",
			examples = @example (
					value = "is_alphanum(\"a1\")",
					equals = "true"))
	@tests ({ @test ("is_alphanum('a1') = true"), @test ("is_alphanum('a 1') = false"), @test ("is_alphanum(\"abc1\")"),
			@test ("not is_alphanum(\"abc-1\")") })
	public static Boolean isAlphanum(final String target) {
		if (target == null || target.isEmpty()) return false;
		for (int i = 0, len = target.length(); i < len; i++) {
			final char c = target.charAt(i);
			if (!((c >= 'a' && c <= 'z') || (c >= 'A' && c <= 'Z') || (c >= '0' && c <= '9'))) return false;
		}
		return true;
	}

	/**
	 * Is alpha.
	 */
	@operator (
			value = "is_alpha",
			can_be_const = true,
			category = { IOperatorCategory.STRING },
			concept = { IConcept.STRING })
	@doc (
			value = "Returns true if the string is alphabetical",
			examples = @example (
					value = "is_alpha(\"ab\")",
					equals = "true"))
	@tests ({ @test ("is_alpha('ab') = true"), @test ("is_alpha('a1') = false"), @test ("is_alpha(\"abc\")"),
			@test ("not is_alpha(\"abc1\")"), @test ("not is_alpha(\"a b\")"), @test ("not is_alpha(\"\")") })
	public static Boolean isAlpha(final String target) {
		if (target == null || target.isEmpty()) return false;
		for (int i = 0, len = target.length(); i < len; i++) {
			final char c = target.charAt(i);
			if (!((c >= 'a' && c <= 'z') || (c >= 'A' && c <= 'Z'))) return false;
		}
		return true;
	}

	/**
	 * Is ascii.
	 */
	@operator (
			value = "is_ascii",
			can_be_const = true,
			category = { IOperatorCategory.STRING },
			concept = { IConcept.STRING })
	@doc (
			value = "Returns true if the string contains only ASCII characters",
			examples = @example (
					value = "is_ascii(\"ab\")",
					equals = "true"))
	@tests ({ @test ("is_ascii('ab') = true"), @test ("is_ascii(\"abc\")"), @test ("not is_ascii(\"\u00E9\")") })
	public static Boolean isAscii(final String target) {
		if (target == null) return false;
		for (int i = 0, len = target.length(); i < len; i++) {
			if (target.charAt(i) > 0x7F) return false;
		}
		return true;
	}

	/**
	 * Is decimal.
	 */
	@operator (
			value = "is_decimal",
			can_be_const = true,
			category = { IOperatorCategory.STRING },
			concept = { IConcept.STRING })
	@doc (
			value = "Returns true if the string contains only decimal characters",
			examples = @example (
					value = "is_decimal(\"12\")",
					equals = "true"))
	@test ("is_decimal('12') = true")
	@test ("is_decimal('1.2') = false")
	public static Boolean isDecimal(final String target) {
		if (target == null || target.isEmpty()) return false;
		for (int i = 0, len = target.length(); i < len; i++) {
			final char c = target.charAt(i);
			if (c < '0' || c > '9') return false;
		}
		return true;
	}

	/**
	 * Is digit.
	 */
	@operator (
			value = "is_digit",
			can_be_const = true,
			category = { IOperatorCategory.STRING },
			concept = { IConcept.STRING })
	@doc (
			value = "Returns true if the string contains only digit characters",
			examples = @example (
					value = "is_digit(\"12\")",
					equals = "true"))
	@tests ({ @test ("is_digit('12') = true"), @test ("is_digit('a1') = false"), @test ("is_digit(\"123\")"),
			@test ("not is_digit(\"12.3\")"), @test ("not is_digit(\"12a\")") })
	public static Boolean isDigit(final String target) {
		if (target == null || target.isEmpty()) return false;
		for (int i = 0; i < target.length(); i++) { if (!Character.isDigit(target.charAt(i))) return false; }
		return true;
	}

	/**
	 * Is upper.
	 */
	@operator (
			value = "is_upper",
			can_be_const = true,
			category = { IOperatorCategory.STRING },
			concept = { IConcept.STRING })
	@doc (
			value = "Returns true if the string is in all uppercase",
			examples = @example (
					value = "is_upper(\"AB\")",
					equals = "true"))
	@tests ({ @test ("is_upper('AB') = true"), @test ("is_upper('Ab') = false"), @test ("is_upper(\"ABC\")"),
			@test ("not is_upper(\"ABc\")"), @test ("is_upper(upper_case(\"mixed Case\"))") })
	public static Boolean isUpper(final String target) {
		if (target == null || target.isEmpty()) return false;
		return target.equals(target.toUpperCase());
	}

	/**
	 * Is lower.
	 */
	@operator (
			value = "is_lower",
			can_be_const = true,
			category = { IOperatorCategory.STRING },
			concept = { IConcept.STRING })
	@doc (
			value = "Returns true if the string is in all lowercase",
			examples = @example (
					value = "is_lower(\"ab\")",
					equals = "true"))
	@tests ({ @test ("is_lower('ab') = true"), @test ("is_lower('Ab') = false"), @test ("is_lower(\"abc\")"),
			@test ("not is_lower(\"aBc\")"), @test ("is_lower(lower_case(\"MIXEDcase\"))") })
	public static Boolean isLower(final String target) {
		if (target == null || target.isEmpty()) return false;
		return target.equals(target.toLowerCase());
	}

	/**
	 * String with.
	 */
	@no_fuzz_test ("never returns or exhausts the memory with extreme values (found by fuzzing)")
	@operator (
			value = "string_with",
			can_be_const = true,
			category = { IOperatorCategory.STRING },
			concept = { IConcept.STRING })
	@doc (
			value = "Creates a string by repeating a string a given number of times",
			examples = @example (
					value = "string_with(3, \"a\")",
					equals = "\"aaa\""))
	@test ("string_with(3, 'a') = 'aaa'")
	public static String stringWith(final Integer count, final String pattern) {
		if (count == null || count <= 0 || pattern == null) return "";
		StringBuilder sb = new StringBuilder(count * pattern.length());
		for (int i = 0; i < count; i++) { sb.append(pattern); }
		return sb.toString();
	}

	/**
	 * Zip.
	 *
	 * @author Alexis Drogoul (alexis.drogoul@ird.fr)
	 * @param str
	 *            the str
	 * @return the string
	 * @date 28 oct. 2023
	 */

	/**
	 * Zip.
	 *
	 * @param scope
	 *            the scope
	 * @param str
	 *            the str
	 * @return the string
	 */
	@no_fuzz_test ("acts on the outside world (files, network, clipboard, user interface, shell...)")
	@operator (
			value = { "compress", "zip" },
			can_be_const = true,
			category = { IOperatorCategory.STRING },
			concept = { IConcept.STRING })
	@doc (
			value = "Returns a string that represents the compressed form (using gzip) of the argument",
			see = { "uncompress" })
	@no_test
	@tests ({
			@test ("string original <- \"hello hello hello hello hello hello hello hello\"; string compressed <- compress(original); compressed != original") })
	public static String zip(final IScope scope, final String str) {
		if (str == null) throw GamaRuntimeException.error("String cannot be null", scope);
		if (str.isEmpty()) return str;
		// the text is encoded in UTF-8, and decoded the same way by 'uncompress'
		return new String(CompressionUtils.zip(str.getBytes(StandardCharsets.UTF_8)), StandardCharsets.ISO_8859_1);
	}

	/**
	 * Unzip.
	 *
	 * @author Alexis Drogoul (alexis.drogoul@ird.fr)
	 * @param scope
	 *            the scope
	 * @param str
	 *            the str
	 * @return the string
	 * @date 28 oct. 2023
	 */

	/**
	 * Unzip.
	 *
	 * @param scope
	 *            the scope
	 * @param str
	 *            the str
	 * @return the string
	 */
	@no_fuzz_test ("acts on the outside world (files, network, clipboard, user interface, shell...)")
	@operator (
			value = { "uncompress", "decompress", "unzip" },
			can_be_const = true,
			category = { IOperatorCategory.STRING },
			concept = { IConcept.STRING })
	@doc (
			value = "Returns a string that represents the uncompressed form (using gzip) of the argument",
			see = { "compress" })
	@no_test
	@tests ({
			@test ("string original <- \"hello hello hello hello hello hello hello hello\"; string compressed <- compress(original); decompress(compressed) = original"),
			@test ("string original2 <- \"hello hello hello hello hello hello hello hello\"; string compressed2 <- compress(original2); uncompress(compressed2) = original2"),
			@test ("decompress(compress(\"\")) = \"\""), @test ("decompress(compress(\"\u00E9\")) = \"\u00E9\""),
			@test ("decompress(compress(\"\uD83D\uDE00\uD83D\uDE00\uD83D\uDE00\")) = \"\uD83D\uDE00\uD83D\uDE00\uD83D\uDE00\"") })
	public static String unzip(final IScope scope, final String str) {
		if (str == null) throw GamaRuntimeException.error("String cannot be null", scope);
		if (str.isEmpty()) return str;
		return new String(CompressionUtils.unzip(str.getBytes(StandardCharsets.ISO_8859_1)), StandardCharsets.UTF_8);
	}

}
