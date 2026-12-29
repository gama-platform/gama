/*******************************************************************************************************
 *
 * Containers.java, in gama.core, is part of the source code of the GAMA modeling and simulation platform (v.2025-03).
 *
 * (c) 2007-2026 UMI 209 UMMISCO IRD/SU & Partners (IRIT, MIAT, ESPACE-DEV, CTU)
 *
 * Visit https://github.com/gama-platform/gama for license information and contacts.
 *
 ********************************************************************************************************/
package gama.gaml.operators;

import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.Iterator;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Queue;
import java.util.RandomAccess;
import java.util.Set;
import java.util.function.Function;
import java.util.function.Supplier;
import java.util.stream.Collector;
import java.util.stream.Collectors;
import org.eclipse.emf.ecore.EObject;

import com.google.common.base.Predicate;
import com.google.common.collect.AbstractIterator;
import com.google.common.collect.Iterables;
import com.google.common.collect.Iterators;
import com.google.common.collect.Lists;
import com.google.common.collect.Sets;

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
import gama.annotations.support.ITypeProvider;
import gama.api.GAMA;
import gama.api.annotations.validator;
import gama.api.compilation.descriptions.IDescription;
import gama.api.compilation.validation.IOperatorValidator;
import gama.api.constants.IGamlIssue;
import gama.api.exceptions.GamaRuntimeException;
import gama.api.gaml.expressions.IExpression;
import gama.api.gaml.expressions.IOperator;
import gama.api.gaml.expressions.IVarExpression;
import gama.api.gaml.types.Cast;
import gama.api.gaml.types.GamaType;
import gama.api.gaml.types.IType;
import gama.api.gaml.types.Types;
import gama.api.kernel.agent.IAgent;
import gama.api.kernel.agent.IPopulation;
import gama.api.kernel.agent.IPopulationSet;
import gama.api.kernel.species.ISpecies;
import gama.api.kernel.species.SpeciesAttributeValues;
import gama.api.kernel.topology.IGrid;
import gama.api.runtime.scope.IScope;
import gama.api.types.color.GamaColorFactory;
import gama.api.types.color.IColor;
import gama.api.types.geometry.GamaPointFactory;
import gama.api.types.geometry.IPoint;
import gama.api.types.geometry.IShape;
import gama.api.types.graph.IGraph;
import gama.api.types.list.GamaListFactory;
import gama.api.types.list.IList;
import gama.api.types.map.GamaMapFactory;
import gama.api.types.map.GamaMapSupplier;
import gama.api.types.map.IMap;
import gama.api.types.matrix.GamaMatrixFactory;
import gama.api.types.matrix.IField;
import gama.api.types.matrix.IMatrix;
import gama.api.types.misc.IContainer;
import gama.api.types.pair.GamaPairFactory;
import gama.api.types.pair.IPair;
import gama.api.types.topology.ITopology;
import gama.core.population.MetaPopulation;
import one.util.streamex.IntStreamEx;
import one.util.streamex.StreamEx;

/**
 * Written by drogoul Modified on 31 juil. 2010
 *
 * <p>
 * Provides GAML operators for all container types: {@code list}, {@code map}, {@code matrix}, {@code graph}, species
 * populations, and any other {@link IContainer} implementors.
 * </p>
 *
 * <h3>Operator Families</h3>
 * <ul>
 * <li><b>Access:</b> {@code at} ({@code []}), {@code first}, {@code last}, {@code copy_between}, {@code slice},
 * {@code sublist}</li>
 * <li><b>Arithmetic:</b> {@code +} (union/append), {@code -} (remove element), {@code inter} (intersection),
 * {@code union}</li>
 * <li><b>Predicates:</b> {@code contains}, {@code contains_any}, {@code contains_all}, {@code in}, {@code one_matches},
 * {@code all_match}, {@code none_matches}</li>
 * <li><b>Functional:</b> {@code collect}, {@code where}/{@code select}, {@code accumulate}, {@code first_with},
 * {@code last_with}, {@code count}, {@code sort_by}, {@code group_by}, {@code index_by}</li>
 * <li><b>Transformation:</b> {@code reverse}, {@code shuffle}, {@code distinct}/ {@code remove_duplicates},
 * {@code interleave}</li>
 * <li><b>Reduction:</b> {@code sum}, {@code mean}, {@code reduce}, {@code scan}</li>
 * <li><b>Construction:</b> {@code range}, {@code create_map}, {@code as_map}</li>
 * <li><b>Graph:</b> {@code as_graph}, {@code as_spatial_graph}</li>
 * </ul>
 *
 * <h3>Indexing Convention</h3>
 * <p>
 * All container operators use <b>0-based indexing</b>. The first element of a list is at index {@code 0}, the last at
 * index {@code length - 1}.
 * </p>
 *
 * <h3>Nil and Empty Container Behavior</h3>
 * <ul>
 * <li>Passing a {@code nil} container to most operators raises a {@link gama.api.exceptions.GamaRuntimeException} at
 * runtime.</li>
 * <li>Empty containers return neutral values where applicable: an empty list ({@code []}), {@code 0} for numeric
 * reductions, {@code false} for predicates.</li>
 * <li>Operators such as {@code contains} and {@code at} accept {@code nil} as a valid element value when the container
 * type permits it.</li>
 * </ul>
 *
 * @author drogoul
 * @see IContainer
 * @see IList
 * @see IMap
 * @see IMatrix
 */
@SuppressWarnings ({ "unchecked", "rawtypes" })
public class Containers {

	private record SortValue(Object value, Object key) {}

	// Source - https://stackoverflow.com/a/32648397 - Posted by Emmanuel Touzery

	/**
	 * To map.
	 *
	 * @param <T>
	 *            the generic type
	 * @param <K>
	 *            the key type
	 * @param <U>
	 *            the generic type
	 * @param keyMapper
	 *            the key mapper
	 * @param valueMapper
	 *            the value mapper
	 * @return the collector
	 */
	public static <T, K, U> Collector<T, ?, IMap<K, U>> toIMap(final Function<? super T, ? extends K> keyMapper,
			final Function<? super T, ? extends U> valueMapper, final IType keyType, final IType valueType) {
		return Collector.of(() -> GamaMapFactory.create(keyType, valueType),
				(result, item) -> result.put(keyMapper.apply(item), valueMapper.apply(item)), (left, right) -> {
					left.putAll(right);
					return left;
				});

	}

	/**
	 * Not null.
	 *
	 * @param <T>
	 *            the generic type
	 * @param scope
	 *            the scope
	 * @param object
	 *            the object
	 * @param error
	 *            the error
	 * @return the t
	 */
	public static <T> T notNull(final IScope scope, final T object) {
		if (object == null) throw GamaRuntimeException.error("Error: nil value detected", scope);
		return object;
	}

	/**
	 * The Class InterleavingIterator.
	 */
	private static class InterleavingIterator extends AbstractIterator {

		/** The queue. */
		private final Queue<Iterator> queue = new ArrayDeque<>();

		/**
		 * Instantiates a new interleaving iterator.
		 *
		 * @param scope
		 *            the scope
		 * @param objects
		 *            the objects
		 */
		public InterleavingIterator(final IScope scope, final Object... objects) {
			for (final Object object : objects) {
				if (object instanceof IContainer) {
					queue.add(((IContainer) object).iterable(scope).iterator());
				} else if (object instanceof Iterator) {
					queue.add((Iterator) object);
				} else if (object instanceof Iterable) {
					queue.add(((Iterable) object).iterator());
				} else {
					queue.add(Iterators.singletonIterator(object));
				}
			}
		}

		@Override
		protected Object computeNext() {
			while (!queue.isEmpty()) {
				final Iterator topIter = queue.poll();
				if (topIter.hasNext()) {
					final Object result = topIter.next();
					queue.offer(topIter);
					return result;
				}
			}
			return endOfData();
		}
	}

	/**
	 * Evaluates a supplier with a temporary iterator value, then restores the previous one.
	 *
	 * @param <T>
	 *            the result type
	 * @param scope
	 *            the execution scope
	 * @param eachName
	 *            the iterator variable name
	 * @param eachValue
	 *            the temporary iterator value
	 * @param supplier
	 *            the computation to evaluate
	 * @return the result of the computation
	 */
	private static <T> T withEach(final IScope scope, final String eachName, final Object eachValue,
			final Supplier<T> supplier) {
		final Object previousEach = scope.getEach(eachName);
		scope.setEach(eachName, eachValue);
		try {
			return supplier.get();
		} finally {
			scope.setEach(eachName, previousEach);
		}
	}

	private static <T> T withEach(final IScope scope, final String eachName, final Supplier<T> supplier) {
		final Object previousEach = scope.getEach(eachName);
		try {
			return supplier.get();
		} finally {
			scope.setEach(eachName, previousEach);
		}
	}

	private static Object evaluateEach(final IScope scope, final String eachName, final Object eachValue,
			final IExpression<?> expression) {
		scope.setEach(eachName, eachValue);
		return expression.value(scope);
	}

	/** Evaluates a boolean predicate expression, fast-pathing direct {@link Boolean} results before {@link Cast#asBool}. */
	private static boolean evalBool(final IScope scope, final IExpression<?> expression) {
		final Object val = expression.value(scope);
		return val instanceof Boolean b ? b : Cast.asBool(scope, val);
	}

	/**
	 * Returns a direct living-agents array snapshot when {@code c} is an {@link IPopulation} or {@link ISpecies},
	 * bypassing {@code GamaListWrapper} and {@code Iterator} allocations on hot container operators.
	 */
	private static IShape[] livingAgentsIfPopulation(final IScope scope, final IContainer c) {
		if (c instanceof IPopulation<?> pop) return pop.toLivingAgentsArray();
		if (c instanceof ISpecies sp) {
			final IPopulation<?> pop = sp.getPopulation(scope);
			return pop == null ? new IShape[0] : pop.toLivingAgentsArray();
		}
		return null;
	}

	private static Function<Object, Object> buildFunctionWithinEachScope(final IScope scope, final String eachName,
			final IExpression<?> expression) {
		return each -> evaluateEach(scope, eachName, each, expression);
	}

	private static <T> Predicate<T> buildPredicateWithinEachScope(final IScope scope, final String eachName,
			final IExpression<?> expression) {
		return each -> Cast.asBool(scope, evaluateEach(scope, eachName, each, expression));
	}

	/**
	 * With.
	 *
	 * @param <T>
	 *            the generic type
	 * @param scope
	 *            the scope
	 * @param filter
	 *            the filter
	 * @return the function
	 */
	public static Function<Object, Object> buildFunctionWithEach(final IScope scope, final String eachName,
			final IExpression<?> filter) {
		return t -> withEach(scope, eachName, t, () -> filter.value(scope));
	}

	/**
	 * By.
	 *
	 * @param <T>
	 *            the generic type
	 * @param scope
	 *            the scope
	 * @param filter
	 *            the filter
	 * @return the predicate
	 */
	public static <T> Predicate<T> buildPredicateWithEach(final IScope scope, final String eachName,
			final IExpression<?> filter) {
		return (final T t) -> withEach(scope, eachName, t, () -> Cast.asBool(scope, filter.value(scope)));
	}

	/**
	 * In container.
	 *
	 * @param <T>
	 *            the generic type
	 * @param scope
	 *            the scope
	 * @param l
	 *            the l
	 * @return the predicate
	 */
	public static <T> Predicate<T> inContainer(final IScope scope, final IContainer l) {
		final IContainer c = notNull(scope, l);
		return t -> c.contains(scope, t);
	}

	/** The to lists. */
	private static Function<Object, IList<?>> toLists =
			a -> a instanceof IList ? (IList) a : GamaListFactory.wrap(Types.NO_TYPE, a);

	/**
	 * Stream.
	 *
	 * @param scope
	 *            the scope
	 * @param c
	 *            the c
	 * @return the stream ex
	 */
	public static StreamEx stream(final IScope scope, final IContainer c) {
		return notNull(scope, c).stream(scope);
	}

	/**
	 * List of.
	 *
	 * @param t
	 *            the t
	 * @return the gama list supplier
	 */
	public static Supplier<IList> listOf(final IType t) {
		return GamaListFactory.getSupplier(t);
	}

	/**
	 * List like.
	 *
	 * @param c
	 *            the c
	 * @return the supplier
	 */
	public static Supplier<IList> listLike(final IContainer c) {
		return GamaListFactory.getSupplier(c == null ? Types.NO_TYPE : c.getGamlType().getContentType());
	}

	/**
	 * List like.
	 *
	 * @param c
	 *            the c
	 * @param c1
	 *            the c 1
	 * @return the supplier
	 */
	public static Supplier<IList> listLike(final IContainer c, final IContainer c1) {
		return listOf(c.getGamlType().getContentType().findCommonSupertypeWith(c1.getGamlType().getContentType()));
	}

	/**
	 * As map of.
	 *
	 * @param k
	 *            the k
	 * @param v
	 *            the v
	 * @return the gama map supplier
	 */
	public static GamaMapSupplier asMapOf(final IType k, final IType v) {
		return new GamaMapSupplier(k, v);
	}

	/**
	 * The Class Range.
	 */
	public static abstract class Range {

		/**
		 * Range.
		 *
		 * @param scope
		 *            the scope
		 * @param end
		 *            the end
		 * @return the i list
		 */
		@no_fuzz_test ("exhausts the memory with the bounds of int, e.g. range(#max_int)")
		@operator (
				value = IKeyword.RANGE,
				content_type = IType.INT,
				category = { IOperatorCategory.CONTAINER },
				can_be_const = true)
		@doc (
				value = "builds a list of int representing all contiguous values from zero to the argument included. The range can be increasing or decreasing.",
				masterDoc = true,
				special_cases = "Passing 0 will return a singleton list with 0.",
				examples = { @example (
						value = "range(2)",
						equals = "[0,1,2]"),
						@example (
								value = "range(-2)",
								equals = "[0,-1,-2]"),
						@example (
								value = "range(1) collect(i: range(1) collect(j: i + j))",
								equals = "[[0,1],[1,2]]") })
		@tests ({ @test ("range(2) = [0,1,2]"), @test ("range(-2) = [0,-1,-2]"),
				@test ("range(1) collect(i: range(1) collect(j: i + j)) = [[0,1],[1,2]]"),
				// both bounds are included
				@test ("range(5) = [0, 1, 2, 3, 4, 5]") })
		public static IList range(final IScope scope, final Integer end) {
			if (end == 0) return GamaListFactory.wrap(Types.INT, 0);
			return range(scope, 0, end);
		}

		/**
		 * Range.
		 *
		 * @param scope
		 *            the scope
		 * @param start
		 *            the start
		 * @param end
		 *            the end
		 * @return the i list
		 */
		@no_fuzz_test ("never returns or exhausts the memory with the bounds of int, e.g. to(2, #max_int)")
		@operator (
				value = { IKeyword.RANGE, "to" },
				content_type = IType.INT,
				category = { IOperatorCategory.CONTAINER },
				can_be_const = true)
		@doc (
				value = "the list of int representing all contiguous values from the first to the second argument included.",
				usages = { @usage (
						value = "When passing the same value for both arguments the operator will return a list containing only this value",
						examples = { @example (
								value = "range(0,2)",
								equals = "[0,1,2]"),
								@example (
										value = "range(2,0)",
										equals = "[2,1,0]"),
								@example (
										value = "range(0,0)",
										equals = "[0]") }) })
		@tests ({ @test ("range(0,2) = [0,1,2]"), @test ("range(2,0) = [2,1,0]"), @test ("range(0,0) = [0]"),
				@test ("range(2, 5) = [2, 3, 4, 5]"), @test ("range(5, 0) = [5, 4, 3, 2, 1, 0]") })
		public static IList range(final IScope scope, final Integer start, final Integer end) {
			final Integer step = start > end ? -1 : 1;
			return range(scope, start, end, step);
		}

		/**
		 * Range.
		 *
		 * @param scope
		 *            the scope
		 * @param start
		 *            the start
		 * @param end
		 *            the end
		 * @param step
		 *            the step
		 * @return the i list
		 */
		@no_fuzz_test ("exhausts the memory with the bounds of int, e.g. range(#max_int)")
		@operator (
				value = IKeyword.RANGE,
				content_type = IType.INT,
				category = { IOperatorCategory.CONTAINER },
				can_be_const = true)
		@doc (
				value = "a list of int representing all contiguous values from the first to the second argument, using the step represented by the third argument.",
				usages = { @usage (
						value = "When used with 3 operands, it returns a list of int representing all contiguous values from the first to the second argument, using the step represented by the third argument. The range can be increasing or decreasing. Passing the same value for both will return a singleton list with this value. Passing a step of 0 will result in an exception. Attempting to build infinite ranges (e.g. end > start with a negative step) will similarly not be accepted and yield an exception",
						examples = { @example (
								value = "range(0,6,2)",
								equals = "[0,2,4,6]") }) })
		@tests ({ @test ("range(0, 10, 5) = [0, 5, 10]") })
		public static IList range(final IScope scope, final Integer start, final Integer end, final Integer step) {
			if (step == 0) throw GamaRuntimeException.error("The step of a range should not be equal to 0", scope);
			if (start.equals(end)) return GamaListFactory.wrap(Types.INT, start);
			if (end > start) {
				if (step < 0)
					throw GamaRuntimeException.error("Negative step would result in an infinite range", scope);
			} else if (step > 0)
				throw GamaRuntimeException.error("Positive step would result in an infinite range", scope);
			return IntStreamEx.rangeClosed(start, end, step).boxed().toCollection(listOf(Types.INT));

		}

		/**
		 * Every.
		 *
		 * @param scope
		 *            the scope
		 * @param source
		 *            the source
		 * @param step
		 *            the step
		 * @return the i list
		 */
		@operator (
				value = "every",
				content_type = ITypeProvider.CONTENT_TYPE_AT_INDEX + 1,
				category = { IOperatorCategory.CONTAINER },
				can_be_const = true)
		@doc (
				value = "Retrieves elements from the first argument every `step` (second argument) elements. Raises an error if the step is negative or equal to zero")
		@test ("[1,2,3,4,5] every 2 = [1,3,5]")
		public static IList every(final IScope scope, final IList source, final Integer step) {
			if (step <= 0)
				throw GamaRuntimeException.error("The step value in `every` should be strictly positive", scope);
			final IList s = notNull(scope, source);
			final int n = s.size();
			final int outSize = n == 0 ? 0 : (n - 1) / step + 1;
			final IList result = GamaListFactory.create(s.getGamlType().getContentType(), outSize);
			for (int i = 0; i < n; i += step) { result.add(s.get(i)); }
			return result;
		}

		/**
		 * Copy between.
		 *
		 * @param scope
		 *            the scope
		 * @param l1
		 *            the l 1
		 * @param begin
		 *            the begin
		 * @param end
		 *            the end
		 * @return the i list
		 */
		@operator (
				value = { "copy_between", "between" },
				can_be_const = true,
				content_type = ITypeProvider.CONTENT_TYPE_AT_INDEX + 1,
				category = { IOperatorCategory.LIST },
				concept = { IConcept.CONTAINER, IConcept.LIST })
		@doc (
				value = "Returns a copy of the first operand between the indices determined by the second (inclusive) and third operands (exclusive)",
				examples = { @example (
						value = " copy_between ([4, 1, 6, 9 ,7], 1, 3)",
						equals = "[1, 6]") },
				usages = { @usage ("If the first operand is empty, returns an empty object of the same type"),
						@usage ("If the second operand is greater than or equal to the third operand, returns an empty object of the same type"),
						@usage ("If the first operand is nil, raises an error") },
				see = { "slice", "submatrix", "sublist" })
		@tests ({ @test ("copy_between ([4, 1, 6, 9 ,7], 1, 3) = [1,6]"),
				// the end index is excluded
				@test ("list<int> numbers <- [3, 1, 4, 1, 5, 9, 2, 6]; numbers copy_between (1, 3) = [1, 4]"),
				@test ("[] copy_between(0, 3) = []") })
		public static IList copy_between(final IScope scope, final IList l1, final Integer begin, final Integer end) {
			notNull(scope, l1);
			if (l1 instanceof gama.api.types.list.GamaFloatList fl && fl.isPrimitive())
				return fl.copyBetween(begin, end);
			if (l1 instanceof gama.api.types.list.GamaIntList il && il.isPrimitive())
				return il.copyBetween(begin, end);
			final int beginIndex = begin < 0 ? 0 : begin;
			final int size = l1.size();
			final int endIndex = end > size ? size : end;
			final IList result = listLike(l1).get();
			if (beginIndex < endIndex) { result.addAll(l1.subList(beginIndex, endIndex)); }
			return result;
		}

		/**
		 * Makes sure a given index is valid for a list of given size. Converts a possibly negative index into a
		 * positive one (-1 = size-1, -2 = size - 2 etc.). Checks for out of bound values and clamp if needed.
		 *
		 * @param idx
		 *            the idx
		 * @param size
		 *            the size
		 * @return the int
		 */
		protected static int convertToListIndex(final int idx, final int size) {
			int i = idx;
			if (idx < 0) { i = size + idx; }
			return Math.max(Math.min(i, size - 1), 0);
		}

		/**
		 * Sublist.
		 *
		 * @param scope
		 *            the scope
		 * @param l1
		 *            the l 1
		 * @param indices
		 *            the indices
		 * @return the i list
		 */
		@operator (
				value = { "sublist" },
				can_be_const = true,
				content_type = ITypeProvider.CONTENT_TYPE_AT_INDEX + 1,
				category = { IOperatorCategory.LIST },
				concept = { IConcept.CONTAINER, IConcept.LIST })
		@doc (
				value = "Returns a copy of the first operand composed by the elements at the indices given in the second operand",
				examples = { @example (
						value = "sublist ([4, 1, 6, 9 ,7], [2, 2, 4])",
						equals = "[6, 6, 7]") },
				usages = { @usage ("If the first operand is empty, returns an empty object of the same type"),
						@usage ("If the first operand is nil, raises an error"),
						@usage ("Indices in the second operand can be negative, in which case they are counted from the end of the list (-1 being the last element, -2 the one before last, etc.)"),
						@usage ("If an index in the second operand is out of bounds (either > size of the first operand or < of - size) it will be clamped to 0 or size-1.") },
				see = { "copy_between", "between", "submatrix", "slice" })
		@test ("sublist ([4, 1, 6, 9 ,7], [2, 2, 4]) = [6, 6, 7]")
		public static IList sublist(final IScope scope, final IList l1, final IList<Integer> indices) {
			notNull(scope, l1);
			notNull(scope, indices);
			final IList result = listLike(l1).get();

			if (l1.size() == 0) return result;

			for (Integer i : indices) { result.add(l1.get(convertToListIndex(notNull(scope, i), l1.size()))); }
			return result;
		}

		/**
		 * Slice.
		 *
		 * @param scope
		 *            the scope
		 * @param l1
		 *            the l 1
		 * @param begin
		 *            the begin
		 * @param end
		 *            the end
		 * @param step
		 *            the step
		 * @return the i list
		 */
		@operator (
				value = { "slice" },
				can_be_const = true,
				content_type = ITypeProvider.CONTENT_TYPE_AT_INDEX + 1,
				category = { IOperatorCategory.LIST },
				concept = { IConcept.CONTAINER, IConcept.LIST })
		@doc (
				value = "Returns a copy of the first operand between the indices determined by the second (inclusive) and third operands (inclusive) using the increment given by the fourth operand",
				examples = { @example (
						value = " slice ([4, 1, 6, 9 ,7], 1, 5, 2)",
						equals = "[1, 9]") },
				usages = { @usage ("If the first operand is empty, returns an empty object of the same type"),
						@usage ("If the second or third operand is less than 0 it is considered as counting from the end of the list, -1 representing the last element, -2 the one before last, etc."),
						@usage ("If the first operand is nil, raises an error") },
				see = { "copy_between", "between", "sublist", "submatrix" })
		@test ("slice ([4, 1, 6, 9 ,7], 1, 5, 2) = [1,9]")
		public static IList slice(final IScope scope, final IList l1, final Integer begin, final Integer end,
				final Integer step) {
			// TODO: could generate the list of indices then call sublist but would do one more round of
			// convertToListIndex and create a potentially big intermediate list
			final int size = notNull(scope, l1).size();
			final IList result = listLike(l1).get();
			final boolean positiveStep = step > 0;

			if (size == 0 || step == 0) return result;

			int beginIdx = convertToListIndex(begin, size);
			int endIdx = convertToListIndex(end, size);

			for (long i = beginIdx; positiveStep ? i <= endIdx : i >= endIdx; i += step) { result.add(l1.get((int) i)); }
			return result;
		}

		/**
		 * Slice.
		 *
		 * @param scope
		 *            the scope
		 * @param l1
		 *            the l 1
		 * @param begin
		 *            the begin
		 * @param end
		 *            the end
		 * @return the i list
		 */
		@operator (
				value = { "slice" },
				can_be_const = true,
				content_type = ITypeProvider.CONTENT_TYPE_AT_INDEX + 1,
				category = { IOperatorCategory.LIST },
				concept = { IConcept.CONTAINER, IConcept.LIST })
		@doc (
				value = "Returns a copy of the first operand from the index determined by the second (inclusive) to the one determined by the third operand (inclusive).",
				examples = { @example (
						value = " slice ([4, 1, 6, 9 ,7], 1, 5)",
						equals = "[1, 6, 9, 7]"),
						@example (
								value = " slice ([4, 1, 6, 9 ,7], 5, 1)",
								equals = "[7, 9, 6, 1]") },
				usages = { @usage ("If the second index is less than the first, the list is built in reverse order"),
						@usage ("If the first operand is empty, returns an empty object of the same type"),
						@usage ("If the second or third operand is less than 0 it is considered as counting from the end of the list, -1 representing the last element, -2 the one before last, etc."),
						@usage ("If the first operand is nil, raises an error") },
				see = { "copy_between", "between", "sublist", "submatrix" })
		@test ("slice ([4, 1, 6, 9 ,7], 1, 5) = [1, 6, 9, 7]")
		@test ("slice ([4, 1, 6, 9 ,7], 5, 1) = [7, 9, 6, 1]")
		public static IList slice(final IScope scope, final IList l1, final Integer begin, final Integer end) {
			final int size = notNull(scope, l1).size();
			int beginIdx = convertToListIndex(begin, size);
			int endIdx = convertToListIndex(end, size);
			return slice(scope, l1, beginIdx, endIdx, endIdx == beginIdx ? 1 : (int) Math.signum(endIdx - beginIdx));
		}

		/**
		 * Submatrix.
		 *
		 * @param scope
		 *            the scope
		 * @param m1
		 *            the m 1
		 * @param columns
		 *            the columns
		 * @param rows
		 *            the rows
		 * @return the i matrix
		 */
		@operator (
				value = { "slice", "submatrix" },
				can_be_const = true,
				content_type = ITypeProvider.CONTENT_TYPE_AT_INDEX + 1,
				category = { IOperatorCategory.MATRIX },
				concept = { IConcept.CONTAINER, IConcept.MATRIX })
		@doc (
				value = "Returns a submatrix of the matrix or field given as first operand for columns and rows with the indices given by the second and third operands, following their order in the lists",
				examples = { @example (
						value = " slice (matrix([[1, 4, 7], [2, 5, 8], [3, 6, 9], [1, 1, 1]]), [2, 1, 3], [0, 1])",
						equals = "matrix([[3, 6], [2, 5], [1, 1]])") },
				usages = { @usage ("If the first operand is empty, returns an empty object of the same type"),
						@usage ("If the second operand is greater than or equal to the third operand, returns an empty object of the same type"),
						@usage ("If the first operand is nil, raises an error") },
				see = { "copy_between", "between", "slice" })
		@test ("submatrix (matrix([[1, 4, 7], [2, 5, 8], [3, 6, 9 ], [1, 1, 1]]), [2, 1, 3], [0, 1]) = matrix([[3, 6], [2, 5], [1, 1]])")
		public static IMatrix submatrix(final IScope scope, final IMatrix m1, final IList<Integer> columns,
				final IList<Integer> rows) {
			notNull(scope, m1);
			final int nCols = notNull(scope, columns).size();
			final int nRows = notNull(scope, rows).size();
			final int[] colIdxArr = new int[nCols];
			for (int i = 0; i < nCols; i++) { colIdxArr[i] = notNull(scope, columns.get(i)); }
			final int[] rowIdxArr = new int[nRows];
			for (int i = 0; i < nRows; i++) { rowIdxArr[i] = notNull(scope, rows.get(i)); }
			final IPoint aimedDimensions = GamaPointFactory.create(nCols, nRows);
			final IMatrix result = GamaMatrixFactory.createMatrixLike(scope, m1, aimedDimensions);
			if (m1 instanceof gama.core.util.matrix.GamaFloatMatrix src
					&& result instanceof gama.core.util.matrix.GamaFloatMatrix dst) {
				final double[] s = src.getMatrix(), d = dst.getMatrix();
				final int srcCols = src.numCols, srcRows = src.numRows;
				for (int r = 0; r < nRows; r++) {
					final int sr = rowIdxArr[r];
					final int dRow = r * nCols;
					if (sr < 0 || sr >= srcRows) { continue; }
					final int sRow = sr * srcCols;
					for (int c = 0; c < nCols; c++) {
						final int sc = colIdxArr[c];
						if (sc >= 0 && sc < srcCols) { d[dRow + c] = s[sRow + sc]; }
					}
				}
				return result;
			}
			if (m1 instanceof gama.core.util.matrix.GamaIntMatrix src
					&& result instanceof gama.core.util.matrix.GamaIntMatrix dst) {
				final int[] s = src.getMatrix(), d = dst.getMatrix();
				final int srcCols = src.numCols, srcRows = src.numRows;
				for (int r = 0; r < nRows; r++) {
					final int sr = rowIdxArr[r];
					final int dRow = r * nCols;
					if (sr < 0 || sr >= srcRows) { continue; }
					final int sRow = sr * srcCols;
					for (int c = 0; c < nCols; c++) {
						final int sc = colIdxArr[c];
						if (sc >= 0 && sc < srcCols) { d[dRow + c] = s[sRow + sc]; }
					}
				}
				return result;
			}
			if (m1 instanceof gama.core.util.matrix.GamaObjectMatrix src
					&& result instanceof gama.core.util.matrix.GamaObjectMatrix dst) {
				final Object[] s = src.getMatrix(), d = dst.getMatrix();
				final int srcCols = src.numCols, srcRows = src.numRows;
				for (int r = 0; r < nRows; r++) {
					final int sr = rowIdxArr[r];
					final int dRow = r * nCols;
					if (sr < 0 || sr >= srcRows) { continue; }
					final int sRow = sr * srcCols;
					for (int c = 0; c < nCols; c++) {
						final int sc = colIdxArr[c];
						if (sc >= 0 && sc < srcCols) { d[dRow + c] = s[sRow + sc]; }
					}
				}
				return result;
			}
			for (int rowIdx = 0; rowIdx < nRows; rowIdx++) {
				final int sr = rowIdxArr[rowIdx];
				for (int colIdx = 0; colIdx < nCols; colIdx++) {
					result.set(scope, colIdx, rowIdx, m1.get(scope, colIdxArr[colIdx], sr));
				}
			}
			return result;
		}

		/**
		 * Submatrix.
		 *
		 * @param scope
		 *            the scope
		 * @param f
		 *            the f
		 * @param columns
		 *            the columns
		 * @param rows
		 *            the rows
		 * @return the gama field
		 */
		@operator (
				value = { "slice", "submatrix" },
				can_be_const = true,
				content_type = ITypeProvider.CONTENT_TYPE_AT_INDEX + 1,
				category = { IOperatorCategory.MATRIX },
				concept = { IConcept.CONTAINER, IConcept.MATRIX })
		@doc (
				value = "Returns a subfield of the field given as first operand for columns and rows with the indices given by the second and third operands, following their order in the lists",
				examples = { @example (
						value = " slice (field([[1, 4, 7], [2, 5, 8], [3, 6, 9], [1, 1, 1]]), [2, 1, 3], [0, 1])",
						equals = "field([[3, 6], [2, 5], [1, 1]])") },
				usages = { @usage ("If the first operand is empty, returns an empty object of the same type"),
						@usage ("If the second operand is greater than or equal to the third operand, returns an empty object of the same type"),
						@usage ("If the first operand is nil, raises an error") },
				see = { "copy_between", "between", "slice" })
		@test ("submatrix (field([[1, 4, 7], [2, 5, 8], [3, 6, 9 ], [1, 1, 1]]), [2, 1, 3], [0, 1]) = field([[3, 6], [2, 5], [1, 1]])")
		public static IField submatrix(final IScope scope, final IField f, final IList<Integer> columns,
				final IList<Integer> rows) {
			return (IField) submatrix(scope, (IMatrix) f, columns, rows);
		}

		/**
		 * Submatrix.
		 *
		 * @param scope
		 *            the scope
		 * @param m1
		 *            the m 1
		 * @param columns
		 *            the columns
		 * @param rows
		 *            the rows
		 * @param steps
		 *            the steps
		 * @return the i matrix
		 */
		@operator (
				value = { "slice", "submatrix" },
				can_be_const = true,
				content_type = ITypeProvider.CONTENT_TYPE_AT_INDEX + 1,
				category = { IOperatorCategory.MATRIX },
				concept = { IConcept.CONTAINER, IConcept.MATRIX })
		@doc (
				value = "Returns a submatrix of the matrix or field given as first operand for columns between the indices determined by the second and rows between those determined by the third operands using the increment given by the fourth operand",
				examples = { @example (
						value = " slice (matrix([[1, 4, 7], [2, 5, 8], [3, 6, 9], [1, 1, 1]]), 1::3, 0::1, 2::1)",
						equals = "matrix([[2, 5], [1, 1]])") },
				usages = { @usage ("If the first operand is empty, returns an empty object of the same type"),
						@usage ("If the second operand is greater than or equal to the third operand, returns an empty object of the same type"),
						@usage ("If the first operand is nil, raises an error") },
				see = { "copy_between", "between", "slice" })
		@test ("slice (matrix([[1, 4, 7], [2, 5, 8], [3, 6, 9 ], [1, 1, 1]]), 1::3, 0::1, 2::1) = matrix([[2, 5], [1, 1]])")
		public static IMatrix submatrix(final IScope scope, final IMatrix m1, final IPair<Integer, Integer> columns,
				final IPair<Integer, Integer> rows, final IPair<Integer, Integer> steps) {
			requireIndexPair(scope, columns);
			requireIndexPair(scope, rows);
			requireIndexPair(scope, steps);
			// TODO: this definition relies on the submatrix that uses lists of indices, could be optimized to avoid
			// creating the intermediate lists
			final IPoint initialDimensions = notNull(scope, m1).getDimensions();
			final int startCol = convertToListIndex(columns.key(), (int) initialDimensions.getX());
			final int endCol = convertToListIndex(columns.value(), (int) initialDimensions.getX());
			final int startRow = convertToListIndex(rows.key(), (int) initialDimensions.getY());
			final int endRow = convertToListIndex(rows.value(), (int) initialDimensions.getY());

			final boolean positiveColStep = steps.key() > 0;
			final boolean positiveRowStep = steps.value() > 0;
			// Eliminating nonsensical cases
			if (steps.key() == 0 || steps.value() == 0 || (positiveColStep ? startCol > endCol : startCol < endCol)
					|| (positiveRowStep ? startRow > endRow : startRow < endRow))
				return GamaMatrixFactory.createMatrixLike(scope, m1, GamaPointFactory.create(0, 0));

			IList<Integer> cols = GamaListFactory.create(Types.INT);
			IList<Integer> rowsList = GamaListFactory.create(Types.INT);
			for (long col = startCol; positiveColStep ? col <= endCol : col >= endCol; col += steps.key()) {
				cols.add((int) col);
			}
			for (long row = startRow; positiveRowStep ? row <= endRow : row >= endRow; row += steps.value()) {
				rowsList.add((int) row);
			}

			return submatrix(scope, m1, cols, rowsList);
		}

		/**
		 * Submatrix.
		 *
		 * @param scope
		 *            the scope
		 * @param f
		 *            the f
		 * @param columns
		 *            the columns
		 * @param rows
		 *            the rows
		 * @param steps
		 *            the steps
		 * @return the gama field
		 */
		@operator (
				value = { "slice", "submatrix" },
				can_be_const = true,
				content_type = ITypeProvider.CONTENT_TYPE_AT_INDEX + 1,
				category = { IOperatorCategory.MATRIX },
				concept = { IConcept.CONTAINER, IConcept.MATRIX })
		@doc (
				value = "Returns a subfield of the field given as first operand for columns between the indices determined by the second and rows between those determined by the third operands using the increment given by the fourth operand",
				examples = { @example (
						value = " slice (field([[1, 4, 7], [2, 5, 8], [3, 6, 9], [1, 1, 1]]), 1::3, 0::1, 2::1)",
						equals = "field([[2, 5], [1, 1]])") },
				usages = { @usage ("If the first operand is empty, returns an empty object of the same type"),
						@usage ("If the second operand is greater than or equal to the third operand, returns an empty object of the same type"),
						@usage ("If the first operand is nil, raises an error") },
				see = { "copy_between", "between", "slice" })
		@test ("slice (field([[1, 4, 7], [2, 5, 8], [3, 6, 9 ], [1, 1, 1]]), 1::3, 0::1, 2::1) = field([[2, 5], [1, 1]])")
		public static IField submatrix(final IScope scope, final IField f, final IPair<Integer, Integer> columns,
				final IPair<Integer, Integer> rows, final IPair<Integer, Integer> steps) {
			return (IField) submatrix(scope, (IMatrix) f, columns, rows, steps);
		}

		/**
		 * Submatrix.
		 *
		 * @param scope
		 *            the scope
		 * @param m1
		 *            the m 1
		 * @param columns
		 *            the columns
		 * @param rows
		 *            the rows
		 * @return the i matrix
		 */
		@operator (
				value = { "slice", "submatrix" },
				can_be_const = true,
				content_type = ITypeProvider.CONTENT_TYPE_AT_INDEX + 1,
				category = { IOperatorCategory.MATRIX },
				concept = { IConcept.CONTAINER, IConcept.MATRIX })
		@doc (
				value = "Returns a submatrix of the matrix or field given as first operand for columns between the indices determined by the second and rows between those determined by the third operands.",
				examples = { @example (
						value = " slice (matrix([[1, 4, 7], [2, 5, 8], [3, 6, 9 ], [1, 1, 1]]), 1::3, 0::1)",
						equals = "matrix([2, 5], [3, 6], [1, 1]])") },
				usages = { @usage ("If the first operand is empty, returns an empty object of the same type"),
						@usage ("If the second operand is greater than or equal to the third operand, returns an empty object of the same type"),
						@usage ("If the first operand is nil, raises an error") },
				see = { "copy_between", "between", "slice" })
		@test ("slice (matrix([[1, 4, 7], [2, 5, 8], [3, 6, 9 ], [1, 1, 1]]), 1::3, 0::1) = matrix([[2, 5], [3, 6], [1, 1]])")
		public static IMatrix submatrix(final IScope scope, final IMatrix m1, final IPair<Integer, Integer> columns,
				final IPair<Integer, Integer> rows) {
			notNull(scope, m1);
			requireIndexPair(scope, columns);
			requireIndexPair(scope, rows);
			final int firstCol = convertToListIndex(columns.key(), (int) m1.getDimensions().getX());
			final int lastCol = convertToListIndex(columns.value(), (int) m1.getDimensions().getX());
			final int firstRow = convertToListIndex(rows.key(), (int) m1.getDimensions().getY());
			final int lastRow = convertToListIndex(rows.value(), (int) m1.getDimensions().getY());
			IPair<Integer, Integer> steps =
					GamaPairFactory.createWith(lastCol == firstCol ? 1 : (int) Math.signum(lastCol - firstCol),
							lastRow == firstRow ? 1 : (int) Math.signum(lastRow - firstRow), Types.INT, Types.INT);
			return submatrix(scope, m1, columns, rows, steps);
		}

		private static void requireIndexPair(final IScope scope, final IPair<Integer, Integer> pair) {
			if (pair == null || pair.key() == null || pair.value() == null)
				throw GamaRuntimeException.error("submatrix: index and step pairs must not be nil or contain nil", scope);
		}

		/**
		 * Submatrix.
		 *
		 * @param scope
		 *            the scope
		 * @param f
		 *            the f
		 * @param columns
		 *            the columns
		 * @param rows
		 *            the rows
		 * @return the gama field
		 */
		@operator (
				value = { "slice", "submatrix" },
				can_be_const = true,
				content_type = ITypeProvider.CONTENT_TYPE_AT_INDEX + 1,
				category = { IOperatorCategory.MATRIX },
				concept = { IConcept.CONTAINER, IConcept.MATRIX })
		@doc (
				value = "Returns a subfield of the field given as first operand for columns between the indices determined by the second and rows between those determined by the third operands.",
				examples = { @example (
						value = " slice (field([[1, 4, 7], [2, 5, 8], [3, 6, 9 ], [1, 1, 1]]), 1::3, 0::1)",
						equals = "field([2, 5], [3, 6], [1, 1]])") },
				usages = { @usage ("If the first operand is empty, returns an empty object of the same type"),
						@usage ("If the second operand is greater than or equal to the third operand, returns an empty object of the same type"),
						@usage ("If the first operand is nil, raises an error") },
				see = { "copy_between", "between", "slice" })
		@test ("slice (field([[1, 4, 7], [2, 5, 8], [3, 6, 9 ], [1, 1, 1]]), 1::3, 0::1) = field([[2, 5], [3, 6], [1, 1]])")
		public static IField submatrix(final IScope scope, final IField f, final IPair<Integer, Integer> columns,
				final IPair<Integer, Integer> rows) {
			return (IField) submatrix(scope, (IMatrix) f, columns, rows);
		}

		/**
		 * Returns a copy of the matrix in which the row at the given index has been replaced by the values of the list.
		 *
		 * @param scope
		 *            the scope
		 * @param m
		 *            the matrix
		 * @param index
		 *            the index of the row
		 * @param values
		 *            the new values of the row (one per column)
		 * @return a copy of the matrix with the row replaced
		 */
		@operator (
				value = "replace_row",
				can_be_const = true,
				type = ITypeProvider.TYPE_AT_INDEX + 1,
				content_type = ITypeProvider.CONTENT_TYPE_AT_INDEX + 1,
				category = { IOperatorCategory.MATRIX },
				concept = { IConcept.CONTAINER, IConcept.MATRIX })
		@doc (
				value = "Returns a copy of the matrix given as first operand in which the row at the index given as second operand is replaced by the elements of the list given as third operand. The original matrix is left unchanged. Values are converted to the type of the elements of the matrix.",
				examples = { @example (
						value = "replace_row(matrix([[1, 2, 3], [4, 5, 6]]), 1, [10, 20])",
						equals = "matrix([[1, 10, 3], [4, 20, 6]])") },
				usages = { @usage ("If the index is out of bounds or the length of the list is not equal to the number of columns of the matrix, raises an error") },
				see = { "row_at", "replace_column", "rows_list" })
		@tests ({ @test ("replace_row(matrix([[1, 2, 3], [4, 5, 6]]), 1, [10, 20]) = matrix([[1, 10, 3], [4, 20, 6]])"),
				@test ("matrix<int> m <- matrix([[1, 2, 3], [4, 5, 6]]); matrix<int> m2 <- replace_row(m, 0, [7, 8]); m row_at 0 = [1, 4]") })
		public static IMatrix replaceRow(final IScope scope, final IMatrix m, final Integer index, final IList values) {
			notNull(scope, m);
			notNull(scope, index);
			notNull(scope, values);
			final int cols = m.getCols(scope);
			final int rows = m.getRows(scope);
			if (index < 0 || index >= rows) throw GamaRuntimeException
					.error("replace_row: row index " + index + " is out of bounds [0, " + (rows - 1) + "]", scope);
			if (values.size() != cols) throw GamaRuntimeException.error("replace_row: the list of values has "
					+ values.size() + " elements but the matrix has " + cols + " columns", scope);
			final IMatrix result = m.copy(scope);
			for (int col = 0; col < cols; col++) { result.set(scope, col, index, values.get(col)); }
			return result;
		}

		/**
		 * Returns a copy of the matrix in which the column at the given index has been replaced by the values of the
		 * list.
		 *
		 * @param scope
		 *            the scope
		 * @param m
		 *            the matrix
		 * @param index
		 *            the index of the column
		 * @param values
		 *            the new values of the column (one per row)
		 * @return a copy of the matrix with the column replaced
		 */
		@operator (
				value = "replace_column",
				can_be_const = true,
				type = ITypeProvider.TYPE_AT_INDEX + 1,
				content_type = ITypeProvider.CONTENT_TYPE_AT_INDEX + 1,
				category = { IOperatorCategory.MATRIX },
				concept = { IConcept.CONTAINER, IConcept.MATRIX })
		@doc (
				value = "Returns a copy of the matrix given as first operand in which the column at the index given as second operand is replaced by the elements of the list given as third operand. The original matrix is left unchanged. Values are converted to the type of the elements of the matrix.",
				examples = { @example (
						value = "replace_column(matrix([[1, 2, 3], [4, 5, 6]]), 0, [7, 8, 9])",
						equals = "matrix([[7, 8, 9], [4, 5, 6]])") },
				usages = { @usage ("If the index is out of bounds or the length of the list is not equal to the number of rows of the matrix, raises an error") },
				see = { "column_at", "replace_row", "columns_list" })
		@tests ({ @test ("replace_column(matrix([[1, 2, 3], [4, 5, 6]]), 0, [7, 8, 9]) = matrix([[7, 8, 9], [4, 5, 6]])"),
				@test ("matrix<int> m <- matrix([[1, 2, 3], [4, 5, 6]]); matrix<int> m2 <- replace_column(m, 1, [0, 0, 0]); m column_at 1 = [4, 5, 6]"),
				@test ("matrix<int> m <- matrix([[1, 2, 3], [4, 5, 6]]); matrix<int> m2 <- replace_column(m, 0, [7, 8, 9]); m2 column_at 0 = [7, 8, 9]") })
		public static IMatrix replaceColumn(final IScope scope, final IMatrix m, final Integer index,
				final IList values) {
			notNull(scope, m);
			notNull(scope, index);
			notNull(scope, values);
			final int cols = m.getCols(scope);
			final int rows = m.getRows(scope);
			if (index < 0 || index >= cols) throw GamaRuntimeException
					.error("replace_column: column index " + index + " is out of bounds [0, " + (cols - 1) + "]", scope);
			if (values.size() != rows) throw GamaRuntimeException.error("replace_column: the list of values has "
					+ values.size() + " elements but the matrix has " + rows + " rows", scope);
			final IMatrix result = m.copy(scope);
			for (int row = 0; row < rows; row++) { result.set(scope, index, row, values.get(row)); }
			return result;
		}

		/**
		 * Copy between.
		 *
		 * @param scope
		 *            the scope
		 * @param l1
		 *            the l 1
		 * @param p
		 *            the p
		 * @return the i list
		 */
		@operator (
				internal = true,
				value = { "internal_between" },
				can_be_const = true,
				content_type = ITypeProvider.CONTENT_TYPE_AT_INDEX + 1,
				category = { IOperatorCategory.LIST },
				concept = { IConcept.CONTAINER, IConcept.LIST })
		@doc (
				value = "For internal use only. Corresponds to the implementation, for containers, of the access with [begin::end]",
				masterDoc = true)
		public static IList copy_between(final IScope scope, final IList l1, final IPair p) {
			return copy_between(scope, l1, Cast.asInt(scope, p.key()), Cast.asInt(scope, p.value()));
		}

	}

	/**
	 * Internal list.
	 *
	 * @param scope
	 *            the scope
	 * @param i
	 *            the i
	 * @param j
	 *            the j
	 * @return the i list
	 */
	@operator (
			internal = true,
			value = { "internal_list" },
			content_type = IType.INT,
			category = { IOperatorCategory.CONTAINER },
			concept = { IConcept.CONTAINER, IConcept.MATRIX })
	@doc (
			value = "For internal use only.Corresponds to the 2 elements list created when accessed matrices with int cols and rows",
			masterDoc = true)
	@no_test
	public static IList internal_list(final IScope scope, final Integer i, final Integer j) {
		return GamaListFactory.create(scope, Types.INT, i, j);
	}

	/**
	 * Internal at.
	 *
	 * @param scope
	 *            the scope
	 * @param shape
	 *            the shape
	 * @param indices
	 *            the indices
	 * @return the object
	 * @throws GamaRuntimeException
	 *             the gama runtime exception
	 */
	@operator (
			internal = true,
			value = { "internal_at" },
			content_type = IType.NONE,
			category = { IOperatorCategory.CONTAINER },
			concept = { IConcept.CONTAINER, IConcept.GEOMETRY })
	@doc (
			value = "For internal use only. Corresponds to the implementation, for geometries, of the access to containers with [index]",
			masterDoc = true)
	@no_test
	public static Object internal_at(final IScope scope, final IShape shape, final IList indices)
			throws GamaRuntimeException {
		// TODO How to test if the index is correct ?
		if (shape == null) return null;
		final String key = Cast.asString(scope, indices.get(0));
		return shape.getAttribute(scope, key);
		// final IMap map = (IMap) shape.getAttributes();
		// if (map == null) { return null; }
		// return map.getFromIndicesList(scope, indices);
	}

	/**
	 * Internal at.
	 *
	 * @param scope
	 *            the scope
	 * @param agent
	 *            the agent
	 * @param indices
	 *            the indices
	 * @return the object
	 * @throws GamaRuntimeException
	 *             the gama runtime exception
	 */
	@operator (
			internal = true,
			value = { "internal_at" },
			content_type = IType.NONE,
			category = { IOperatorCategory.CONTAINER },
			concept = { IConcept.SPECIES })
	@doc ("For internal use only. Corresponds to the implementation of the access to agents with [index]")
	@no_test
	public static Object internal_at(final IScope scope, final IAgent agent, final IList indices)
			throws GamaRuntimeException {
		if (agent == null) return null;
		return agent.getFromIndicesList(scope, indices);
	}

	/**
	 * Internal at.
	 *
	 * @param scope
	 *            the scope
	 * @param container
	 *            the container
	 * @param indices
	 *            the indices
	 * @return the object
	 * @throws GamaRuntimeException
	 *             the gama runtime exception
	 */
	@operator (
			internal = true,
			value = { "internal_at" },
			type = ITypeProvider.CONTENT_TYPE_AT_INDEX + 1,
			category = { IOperatorCategory.CONTAINER },
			concept = { IConcept.CONTAINER })
	@doc (
			value = "For internal use only. Corresponds to the implementation of the access to containers with [index]",
			see = { IKeyword.AT })
	@no_test
	@validator (InternalAtValidator.class)
	public static Object internal_at(final IScope scope, final IContainer container, final IList indices)
			throws GamaRuntimeException {
		if (container instanceof IContainer.ToGet)
			return ((IContainer.ToGet) container).getFromIndicesList(scope, indices);
		throw GamaRuntimeException.error("" + container + " cannot be accessed using " + indices, scope);
	}

	/**
	 * At.
	 *
	 * @param scope
	 *            the scope
	 * @param container
	 *            the container
	 * @param key
	 *            the key
	 * @return the object
	 */
	@no_fuzz_test ("the type of the index is checked at compile time: calls with arbitrary indexes are not valid GAML")
	@operator (
			value = { IKeyword.AT, "@" },
			can_be_const = true,
			type = ITypeProvider.CONTENT_TYPE_AT_INDEX + 1,
			category = { IOperatorCategory.CONTAINER },
			concept = { IConcept.CONTAINER })
	@doc (
			value = "the element at the right operand index of the container",
			masterDoc = true,
			comment = """
					The first element of the container is located at the index 0. \
					Accessing a list with a negative index or an index greater than or equal to its length raises a GAML error.\
					The at operator behavior depends on the nature of the operand""",
			special_cases = { "If the index is out of bounds (negative or >= length), raises a runtime error.",
					"If the container is nil, raises a runtime error.",
					"For an empty container, any index raises a runtime error." },
			usages = { @usage (
					value = "if it is a list or a matrix, at returns the element at the index specified by the right operand",
					examples = { @example (
							value = "[1, 2, 3] at 2",
							returnType = IKeyword.INT,
							equals = "3"),
							@example (
									value = "[{1,2}, {3,4}, {5,6}] at 0",
									returnType = IKeyword.POINT,
									equals = "{1.0,2.0}") }),
					@usage ("if it is a file, at returns the element of the file content at the index specified by the right operand"),
					@usage ("if it is a population, at returns the agent at the index specified by the right operand"),
					@usage ("if it is a graph and if the right operand is a node, at returns the in and out edges corresponding to that node"),
					@usage ("if it is a graph and if the right operand is an edge, at returns the pair node_out::node_in of the edge"),
					@usage ("if it is a graph and if the right operand is a pair node1::node2, at returns the edge from node1 to node2 in the graph") },
			see = { "contains_all", "contains_any" })
	@validator (AtValidator.class)
	@test ("list<int> l <- [10,20,30]; l at 0 = 10")
	@test ("list<int> l2 <- [10,20,30]; l2 at 2 = 30")
	public static Object at(final IScope scope, final IContainer container, final Object key) {
		if (container instanceof IContainer.ToGet) return ((IContainer.ToGet) container).get(scope, key);
		throw GamaRuntimeException.error("" + container + " cannot be accessed using " + key, scope);
	}

	/**
	 * The Class AtValidator.
	 */
	public static class AtValidator implements IOperatorValidator {

		@Override
		public boolean validate(final IDescription context, final EObject emfContext, final IExpression<?>... arguments) {
			IType type = arguments[0].getGamlType();
			final IType indexType = arguments[1].getGamlType();
			if (Types.FILE.isAssignableFrom(type)) { type = type.getWrappedType(); }
			final IType keyType = type.getKeyType();
			final boolean wrongKey = keyType != Types.NO_TYPE && !indexType.isTranslatableInto(keyType);
			if (wrongKey) {
				context.error("The contents of this " + type.getGamlType().getName() + " can only be accessed with "
						+ type.getKeyType() + " keys", IGamlIssue.WRONG_TYPE, emfContext);
				return false;
			}
			return true;
		}

	}

	/**
	 * The Class InternalAtValidator.
	 */
	public static class InternalAtValidator implements IOperatorValidator {

		@Override
		public boolean validate(final IDescription context, final EObject emfContext, final IExpression<?>... arguments) {
			// Used in remove, for instance
			if (arguments[1].isEmpty()) return true;
			IType type = arguments[0].getGamlType();
			// It is normally a list with 1 or 2 indices
			final IType indexType = arguments[1].getGamlType().getContentType();
			if (Types.FILE.isAssignableFrom(type)) { type = type.getWrappedType(); }
			final IType keyType = type.getKeyType();
			final boolean wrongKey = keyType != Types.NO_TYPE && !indexType.isTranslatableInto(keyType)
					&& (!Types.MATRIX.isAssignableFrom(type) || indexType != Types.INT);
			if (wrongKey) {
				context.error("The contents of this " + type.getGamlType().getName() + " can only be accessed with "
						+ type.getKeyType() + " keys", IGamlIssue.WRONG_TYPE, emfContext);
				return false;
			}
			return true;
		}

	}

	/**
	 * At.
	 *
	 * @param scope
	 *            the scope
	 * @param container
	 *            the container
	 * @param key
	 *            the key
	 * @return the object
	 */
	@operator (
			value = { IKeyword.AT, "@" },
			can_be_const = true,
			type = ITypeProvider.CONTENT_TYPE_AT_INDEX + 1,
			category = { IOperatorCategory.CONTAINER },
			concept = { IConcept.CONTAINER })
	@doc ("the element at the right operand index of the container")
	@no_test
	public static Object at(final IScope scope, final IList container, final Integer key) {
		return container.get(scope, key);
	}

	/**
	 * At.
	 *
	 * @param scope
	 *            the scope
	 * @param container
	 *            the container
	 * @param key
	 *            the key
	 * @return the object
	 */
	@operator (
			value = { IKeyword.AT, "@" },
			can_be_const = true,
			type = ITypeProvider.CONTENT_TYPE_AT_INDEX + 1,
			category = { IOperatorCategory.CONTAINER },
			concept = { IConcept.CONTAINER })
	@doc ("the element at the right (point) operand index of the matrix")
	@no_test
	@tests ({ @test ("matrix<int> m <- matrix([[1, 2, 3], [4, 5, 6]]); m at {1, 0} = 4") })
	public static Object at(final IScope scope, final IMatrix container, final IPoint key) {
		return container.get(scope, key);
	}

	/**
	 * At.
	 *
	 * @param scope
	 *            the scope
	 * @param species
	 *            the species
	 * @param key
	 *            the key
	 * @return the i agent
	 */
	@operator (
			value = { IKeyword.AT, "@" },
			can_be_const = true,
			type = ITypeProvider.CONTENT_TYPE_AT_INDEX + 1,
			category = { IOperatorCategory.CONTAINER },
			concept = { IConcept.CONTAINER })
	@doc ("the agent at the right operand index of the given species")
	@no_test
	public static IAgent at(final IScope scope, final ISpecies species, final Integer key) {
		return species.get(scope, key);
	}

	/**
	 * Grid at.
	 *
	 * @param scope
	 *            the scope
	 * @param s
	 *            the s
	 * @param val
	 *            the val
	 * @return the i agent
	 * @throws GamaRuntimeException
	 *             the gama runtime exception
	 */
	@operator (
			value = { "grid_at" },
			type = ITypeProvider.CONTENT_TYPE_AT_INDEX + 1,
			category = { IOperatorCategory.POINT, IOperatorCategory.GRID },
			concept = { IConcept.GRID, IConcept.POINT })
	@doc (
			value = "returns the cell of the grid (right-hand operand) at the position given by the right-hand operand",
			comment = "If the left-hand operand is a point of floats, it is used as a point of ints.",
			usages = { @usage ("if the left-hand operand is not a grid cell species, returns nil") },
			examples = { @example (
					value = "grid_cell grid_at {1,2}",
					equals = "the agent grid_cell with grid_x=1 and grid_y = 2",
					isExecutable = false) })
	@no_test
	public static IAgent grid_at(final IScope scope, final ISpecies s, final IPoint val) throws GamaRuntimeException {
		final ITopology t = scope.getAgent().getPopulationFor(s).getTopology();
		final IContainer<?, IShape> m = t.getPlaces();
		if (m instanceof IGrid) {
			final IShape shp = ((IGrid) m).get(scope, val);
			if (shp != null) return shp.getAgent();
		}
		return null;
	}

	/**
	 * Removes the duplicates.
	 *
	 * @param scope
	 *            the scope
	 * @param c
	 *            the c
	 * @return the i list
	 */
	@operator (
			value = { "remove_duplicates", "distinct" },
			can_be_const = true,
			content_type = ITypeProvider.CONTENT_TYPE_AT_INDEX + 1,
			index_type = ITypeProvider.KEY_TYPE_AT_INDEX + 1,
			category = { IOperatorCategory.CONTAINER },
			concept = { IConcept.CONTAINER })
	@doc (
			value = "produces a set from the elements of the operand (i.e. a list without duplicated elements)",
			special_cases = { "If the container has no duplicates, returns an equivalent copy.",
					"If the container is empty, returns an empty list.", "Order of first occurrences is preserved." },
			usages = { @usage (
					value = "if the operand is empty, remove_duplicates returns an empty list",
					examples = { @example (
							value = "remove_duplicates([])",
							equals = "[]") }),
					@usage (
							value = "if the operand is a graph, remove_duplicates returns the set of nodes"),
					@usage (
							value = "if the operand is a map, remove_duplicates returns the set of values without duplicate",
							examples = { @example (
									value = "remove_duplicates([1::3,2::4,3::3,5::7])",
									equals = "[3,4,7]") }),
					@usage (
							value = "if the operand is a matrix, remove_duplicates returns a list containing all the elments with duplicated.",
							examples = { @example (
									value = "remove_duplicates([[\"c11\",\"c12\",\"c13\",\"c13\"],[\"c21\",\"c22\",\"c23\",\"c23\"]])",
									equals = "[[\"c11\",\"c12\",\"c13\",\"c21\",\"c22\",\"c23\"]]",
									test = false) }) },
			examples = { @example (
					value = "remove_duplicates([3,2,5,1,2,3,5,5,5])",
					equals = "[3,2,5,1]") })
	@tests ({ @test ("remove_duplicates([3,2,5,1,2,3,5,5,5]) = [3,2,5,1]"), @test ("distinct([1,2,1,3]) = [1,2,3]"),
			@test ("distinct([]) = []"),
			@test ("list<int> numbers <- [3, 1, 4, 1, 5, 9, 2, 6]; distinct(numbers) = [3, 1, 4, 5, 9, 2, 6]"),
			@test ("list<int> numbers2 <- [3, 1, 4, 1, 5, 9, 2, 6]; remove_duplicates(numbers2) = distinct(numbers2)"),
			@test ("remove_duplicates([nil, nil, 1]) = [nil, 1]") })
	public static IList remove_duplicates(final IScope scope, final IContainer c) {
		return (IList) stream(scope, c).distinct().toCollection(listLike(c));
	}

	/**
	 * Contains all.
	 *
	 * @param scope
	 *            the scope
	 * @param c
	 *            the c
	 * @param c2
	 *            the c 2
	 * @return the boolean
	 */
	@operator (
			value = "contains_all",
			can_be_const = true,
			category = { IOperatorCategory.CONTAINER },
			concept = { IConcept.CONTAINER })
	@doc (
			value = "true if the left operand contains all the elements of the right operand, false otherwise",
			comment = "the definition of contains depends on the container",
			usages = { @usage ("if the right operand is nil or empty, contains_all returns true") },
			examples = { @example (
					value = "[1,2,3,4,5,6] contains_all [2,4]",
					equals = "true "),
					@example (
							value = "[1,2,3,4,5,6] contains_all [2,8]",
							equals = "false"),
					@example (
							value = "[1::2, 3::4, 5::6] contains_all [1,3]",
							equals = "false "),
					@example (
							value = "[1::2, 3::4, 5::6] contains_all [2,4]",
							equals = "true") },
			see = { "contains", "contains_any" })
	@tests ({ @test ("[1,2,3,4,5,6] contains_all [2,8] = false"),
			@test ("[1::2, 3::4, 5::6] contains_all [1,3] = false"),
			@test ("[1::2, 3::4, 5::6] contains_all [2,4] = true"),
			@test ("list<int> numbers <- [3, 1, 4, 1, 5, 9, 2, 6]; numbers contains_all [9, 2]"),
			@test ("list<int> numbers2 <- [3, 1, 4, 1, 5, 9, 2, 6]; not (numbers2 contains_all [9, 7])"),
			@test ("list<int> numbers3 <- [3, 1, 4, 1, 5, 9, 2, 6]; list<int> picked <- 3 among numbers3; numbers3 contains_all picked") })
	public static Boolean contains_all(final IScope scope, final IContainer c, final IContainer c2) {
		if (c == null || c2 == null) return false;
		if ((c instanceof IList || c instanceof IMap || c instanceof IMatrix) && c.length(scope) > 8
				&& c2.length(scope) > 8) {
			final Set<Object> set = new HashSet<>(c.length(scope));
			for (final Object o : c.iterable(scope)) { set.add(o); }
			for (final Object o : c2.iterable(scope)) { if (!set.contains(o)) return false; }
			return true;
		}
		for (final Object o : c2.iterable(scope)) { if (!c.contains(scope, o)) return false; }
		return true;
	}

	/**
	 * Contains any.
	 *
	 * @param scope
	 *            the scope
	 * @param c
	 *            the c
	 * @param c1
	 *            the c 1
	 * @return the boolean
	 */
	@operator (
			value = "contains_any",
			can_be_const = true,
			category = { IOperatorCategory.CONTAINER },
			concept = { IConcept.CONTAINER })
	@doc (
			value = "true if the left operand contains one of the elements of the right operand, false otherwise",
			comment = "the definition of contains depends on the container",
			special_cases = { "if the right operand is nil or empty, contains_any returns false" },
			examples = { @example (
					value = "[1,2,3,4,5,6] contains_any [2,4]",
					equals = "true "),
					@example (
							value = "[1,2,3,4,5,6] contains_any [2,8]",
							equals = "true"),
					@example (
							value = "[1::2, 3::4, 5::6] contains_any [1,3]",
							equals = "false"),
					@example (
							value = "[1::2, 3::4, 5::6] contains_any [2,4]",
							equals = "true") },
			see = { "contains", "contains_all" })
	@tests ({ @test ("[1,2,3,4,5,6] contains_any [2,4] = true"), @test ("[1,2,3,4,5,6] contains_any [2,8] = true"),
			@test ("[1::2, 3::4, 5::6] contains_any [2,4] = true"),
			@test ("list<int> numbers <- [3, 1, 4, 1, 5, 9, 2, 6]; numbers contains_any [100, 2]"),
			@test ("list<int> numbers2 <- [3, 1, 4, 1, 5, 9, 2, 6]; not (numbers2 contains_any [100, 200])") })
	public static Boolean contains_any(final IScope scope, final IContainer c, final IContainer c1) {
		if (c == null || c1 == null) return false;
		if ((c instanceof IList || c instanceof IMap || c instanceof IMatrix) && c.length(scope) > 8
				&& c1.length(scope) > 8) {
			final int lenC = c.length(scope);
			final int lenC1 = c1.length(scope);
			if (lenC <= lenC1) {
				final Set<Object> set = new HashSet<>(lenC);
				for (final Object o : c.iterable(scope)) { set.add(o); }
				for (final Object o : c1.iterable(scope)) { if (set.contains(o)) return true; }
			} else {
				final Set<Object> set = new HashSet<>(lenC1);
				for (final Object o : c1.iterable(scope)) { set.add(o); }
				for (final Object o : c.iterable(scope)) { if (set.contains(o)) return true; }
			}
			return false;
		}
		for (final Object o : c1.iterable(scope)) { if (c.contains(scope, o)) return true; }
		return false;
	}

	/**
	 * First.
	 *
	 * @param scope
	 *            the scope
	 * @param number
	 *            the number
	 * @param c
	 *            the c
	 * @return the i list
	 */
	@operator (
			value = { "first", "first_of" },
			can_be_const = true,
			content_type = ITypeProvider.CONTENT_TYPE_AT_INDEX + 2,
			category = { IOperatorCategory.CONTAINER },
			concept = { IConcept.CONTAINER })
	@doc (
			value = "Returns the nth first elements of the container. If n is greater than the list size, a translation of the container to a list is returned. If it is equal or less than zero, returns an empty list",
			special_cases = { "If the container is empty, returns an empty list.",
					"If the container is nil, raises a runtime error.",
					"If n is greater than the container size, returns all elements as a list." })
	@tests ({ @test ("first(3, [1,2,3,4,5,6]) = [1,2,3]"), @test ("first(0,[1,2,3,4,5,6]) = []"),
			@test ("first_of(3, [1,2,3,4,5,6]) = [1,2,3]"), @test ("first_of(0,[1,2,3,4,5,6]) = []"),
			@test ("first([1,2,3]) = 1"), @test ("first([]) = nil"),
			@test ("list<int> numbers <- [3, 1, 4, 1, 5, 9, 2, 6]; first(3, numbers) = [3, 1, 4]") })
	public static IList first(final IScope scope, final Integer number, final IContainer c) {
		return (IList) stream(scope, c).limit(number < 0 ? 0 : number).toCollection(listLike(c));
	}

	/**
	 * Last.
	 *
	 * @param scope
	 *            the scope
	 * @param number
	 *            the number
	 * @param c
	 *            the c
	 * @return the i list
	 */
	@operator (
			value = { "last", "last_of" },
			can_be_const = true,
			content_type = ITypeProvider.CONTENT_TYPE_AT_INDEX + 2,
			category = { IOperatorCategory.CONTAINER },
			concept = { IConcept.CONTAINER })
	@doc (
			value = "Returns the nth last elements of the container. If n is greater than the list size,  returns the container cast as a list. If it is equal or less than zero, returns an empty list",
			special_cases = { "If the container is empty, returns an empty list.",
					"If the container is nil, raises a runtime error.",
					"If n is greater than the container size, returns all elements as a list." })
	@tests ({ @test ("last(3, [1,2,3,4,5,6]) = [4,5,6]"), @test ("last(0,[1,2,3,4,5,6]) = []"),
			@test ("last(10,[1::2, 3::4]) is list"), @test ("last([1,2,3]) = 3"), @test ("last([]) = nil"),
			@test ("list<int> numbers <- [3, 1, 4, 1, 5, 9, 2, 6]; last(3, numbers) = [9, 2, 6]") })
	public static IList last(final IScope scope, final Integer number, final IContainer c) {
		final int n = number < 0 ? 0 : number;
		notNull(scope, c);
		if (n == 0) return GamaListFactory.create(c.getGamlType().getContentType(), 0);
		if (c instanceof IList<?> list) {
			final int size = list.size();
			final int start = Math.max(0, size - n);
			final IList result = GamaListFactory.create(c.getGamlType().getContentType(), size - start);
			for (int i = start; i < size; i++) { result.add(list.get(i)); }
			return result;
		}
		return (IList) stream(scope, c).skip(Math.max(0, c.length(scope) - n)).toCollection(listLike(c));
	}

	/**
	 * In.
	 *
	 * @param scope
	 *            the scope
	 * @param o
	 *            the o
	 * @param c
	 *            the c
	 * @return the boolean
	 * @throws GamaRuntimeException
	 *             the gama runtime exception
	 */
	@operator (
			value = "in",
			can_be_const = true,
			category = { IOperatorCategory.CONTAINER })
	@doc (
			value = "true if the right operand contains the left operand, false otherwise",
			comment = "the definition of in depends on the container",
			usages = { @usage ("if the right operand is nil or empty, in returns false") },
			examples = { @example (
					value = "2 in [1,2,3,4,5,6]",
					equals = "true"),
					@example (
							value = "7 in [1,2,3,4,5,6]",
							equals = "false"),
					@example (
							value = "3 in [1::2, 3::4, 5::6]",
							equals = "false"),
					@example (
							value = "6 in [1::2, 3::4, 5::6]",
							equals = "true") },
			see = { "contains" })
	@tests ({ @test ("2 in [1,2,3,4,5,6] = true"), @test ("3 in [1::2, 3::4, 5::6] = false"),
			@test ("\"abc\" in [\"abc\", \"d\"]") })

	public static Boolean in(final IScope scope, final Object o, final IContainer c) throws GamaRuntimeException {
		return notNull(scope, c).contains(scope, o);
	}

	/**
	 * Index of.
	 *
	 * @param scope
	 *            the scope
	 * @param s
	 *            the s
	 * @param o
	 *            the o
	 * @return the integer
	 */
	@operator (
			value = "index_of",
			can_be_const = true,
			category = { IOperatorCategory.SPECIES },
			concept = { IConcept.CONTAINER, IConcept.SPECIES })
	@doc (
			usages = @usage ("if the left operator is a species, returns the index of an agent in a species. "
					+ "If the argument is not an agent of this species, returns -1. Use int(agent) instead"),
			masterDoc = true)
	@no_test
	public static Integer index_of(final IScope scope, final ISpecies s, final Object o) {
		if (!(o instanceof IAgent) || !((IAgent) o).isInstanceOf(notNull(scope, s), true)) return -1;
		return ((IAgent) o).getIndex();
	}

	/**
	 * Index of.
	 *
	 * @param scope
	 *            the scope
	 * @param c
	 *            the c
	 * @param o
	 *            the o
	 * @return the integer
	 */
	@operator (
			value = "index_of",
			can_be_const = true,
			category = { IOperatorCategory.LIST },
			concept = { IConcept.LIST })
	@doc (
			value = "the index of the first occurence of the right operand in the left operand container, or -1 if this list does not contain the element",
			masterDoc = true,
			comment = "The definition of index_of and the type of the index depend on the container. Searching for nil matches nil values.",
			usages = @usage (
					value = "if the left operand is a list, index_of returns the index as an integer",
					examples = { @example (
							value = "[1,2,3,4,5,6] index_of 4",
							equals = "3"),
							@example (
									value = "[4,2,3,4,5,4] index_of 4",
									equals = "0") }),
			see = { "at", "last_index_of" })
	@tests ({ @test ("[1,2,3,1,2,1,4,5] index_of 4 = 6"),
			@test ("list<string> words <- [\"apple\", \"banana\", \"cherry\"]; int idx_banana <- words index_of \"banana\"; idx_banana = 1"),
			@test ("list<int> duplicates <- [10, 20, 10, 30]; (duplicates index_of 10) = 0") })
	public static Integer index_of(final IScope scope, final IList c, final Object o) {
		return notNull(scope, c).indexOf(o);
	}

	/**
	 * Index of.
	 *
	 * @param scope
	 *            the scope
	 * @param c
	 *            the c
	 * @param o
	 *            the o
	 * @return the object
	 */
	@operator (
			value = "index_of",
			can_be_const = true,
			category = { IOperatorCategory.MAP },
			concept = { IConcept.MAP })
	@doc (
			usages = @usage ("if the left operand is a map, index_of returns the index of a value or nil if the value is not mapped"),
			examples = { @example (
					value = "[1::2, 3::4, 5::6] index_of 4",
					equals = "3") })
	@tests ({ @test ("[1::2, 3::4, 5::6] index_of 4 = 3"),
			// on a map, 'index_of' gives the key of a value
			@test ("map<string, int> scores <- [\"a\"::1, \"b\"::2]; scores index_of 2 = \"b\"") })
	public static Object index_of(final IScope scope, final IMap<?, ?> c, final Object o) {
		for (final Map.Entry<?, ?> k : notNull(scope, c).entrySet()) { if (Objects.equals(k.getValue(), o)) return k.getKey(); }
		return null;
	}

	/**
	 * Index of.
	 *
	 * @param scope
	 *            the scope
	 * @param c
	 *            the c
	 * @param o
	 *            the o
	 * @return the gama point
	 */
	@operator (
			value = "index_of",
			can_be_const = true,
			category = { IOperatorCategory.MATRIX },
			concept = { IConcept.CONTAINER, IConcept.MATRIX })
	@doc (
			usages = @usage (
					value = "if the left operand is a matrix, index_of returns the index as a point",
					examples = { @example (
							value = "matrix([[1,2,3],[4,5,6]]) index_of 4",
							equals = "{1.0,0.0}") }))
	@tests ({ @test ("matrix([[1,2,3],[4,5,6]]) index_of 4 = {1.0,0.0}"),
			@test ("matrix<int> m <- matrix([[1, 2, 3], [4, 5, 6]]); m index_of 5 = {1, 1}") })
	public static IPoint index_of(final IScope scope, final IMatrix c, final Object o) {
		for (int i = 0; i < notNull(scope, c).getCols(scope); i++) {
			for (int j = 0; j < c.getRows(scope); j++) {
				if (Objects.equals(c.get(scope, i, j), o)) return GamaPointFactory.create(i, j);
			}
		}
		return null;
	}

	/**
	 * All indexes of 2.
	 *
	 * @param scope
	 *            the scope
	 * @param c
	 *            the c
	 * @param o
	 *            the o
	 * @return the i list
	 */
	@operator (
			value = "all_indexes_of",
			can_be_const = true,
			content_type = ITypeProvider.KEY_TYPE_AT_INDEX + 1,
			category = { IOperatorCategory.LIST },
			concept = { IConcept.LIST })
	@doc (
			value = "all the index of all the occurences of the right operand in the left operand container",
			masterDoc = true,
			comment = "The definition of all_indexes_of and the type of the index depend on the container. Searching for nil matches nil values.",
			usages = @usage (
					value = "if the left operand is a list, all_indexes_of returns a list of all the indexes as integers",
					examples = { @example (
							value = "[1,2,3,1,2,3] all_indexes_of 1",
							equals = "[0,3]"),
							@example (
									value = "[1,2,3,1,2,3] all_indexes_of 4",
									equals = "[]") }),
			see = { "index_of", "last_index_of" })
	@tests ({ @test ("list<int> numbers <- [3, 1, 4, 1, 5, 9, 2, 6]; numbers all_indexes_of 1 = [1, 3]"),
			@test ("list<int> numbers2 <- [3, 1, 4, 1, 5, 9, 2, 6]; empty(numbers2 all_indexes_of 7)") })
	public static IList all_indexes_of2(final IScope scope, final IList c, final Object o) {
		final IList results = GamaListFactory.create(Types.INT);
		for (int i = 0; i < notNull(scope, c).size(); i++) { if (Objects.equals(o, c.get(scope, i))) { results.add(i); } }
		return results;

		// Note: I also tested the following version with streams, but it was around 2 times slower...
		// return (IList) IntStream.range(0, notNull(scope,c).size()).filter(i -> c.get(scope,i) ==
		// o).boxed().toList();
	}

	/**
	 * Last index of.
	 *
	 * @param scope
	 *            the scope
	 * @param c
	 *            the c
	 * @param o
	 *            the o
	 * @return the integer
	 */
	@operator (
			value = "last_index_of",
			can_be_const = true,
			category = { IOperatorCategory.SPECIES },
			concept = { IConcept.CONTAINER, IConcept.SPECIES })
	@doc (
			value = "the index of the last occurence of the right operand in the left operand container",
			usages = @usage ("if the left operand is a species, the last index of an agent is the same as its index"),
			see = { "at", "index_of" })
	@test ("last_index_of([1,2,2,2,5], 2) = 3")
	public static Integer last_index_of(final IScope scope, final ISpecies c, final Object o) {
		return index_of(scope, notNull(scope, c), o);
	}

	/**
	 * Last index of.
	 *
	 * @param scope
	 *            the scope
	 * @param c
	 *            the c
	 * @param o
	 *            the o
	 * @return the integer
	 */
	@operator (
			value = "last_index_of",
			can_be_const = true,
			category = { IOperatorCategory.LIST },
			concept = { IConcept.LIST })
	@doc (
			value = "the index of the last occurence of the right operand in the left operand container",
			masterDoc = true,
			comment = "The definition of last_index_of and the type of the index depend on the container. Searching for nil matches nil values.",
			usages = { @usage (
					value = "if the left operand is a list, last_index_of returns the index as an integer",
					examples = { @example (
							value = "[1,2,3,4,5,6] last_index_of 4",
							equals = "3"),
							@example (
									value = "[4,2,3,4,5,4] last_index_of 4",
									equals = "5") }) },
			see = { "at", "last_index_of" })
	@tests ({ @test ("[4,2,3,4,5,4] last_index_of 4 = 5"),
			@test ("list<int> duplicates <- [10, 20, 10, 30]; (duplicates last_index_of 10) = 2") })
	public static Integer last_index_of(final IScope scope, final IList c, final Object o) {
		return notNull(scope, c).lastIndexOf(o);
	}

	/**
	 * Last index of.
	 *
	 * @param scope
	 *            the scope
	 * @param c
	 *            the c
	 * @param o
	 *            the o
	 * @return the gama point
	 */
	@operator (
			value = "last_index_of",
			can_be_const = true,
			category = { IOperatorCategory.MATRIX },
			concept = { IConcept.CONTAINER, IConcept.MATRIX })
	@doc (
			value = "the index of the last occurence of the right operand in the left operand container",
			usages = @usage (
					value = "if the left operand is a matrix, last_index_of returns the index as a point",
					examples = { @example (
							value = "matrix([[1,2,3],[4,5,4]]) last_index_of 4",
							equals = "{1.0,2.0}") }))
	@test ("matrix([[1,2,3],[4,5,4]]) last_index_of 4 = {1.0,2.0}")
	public static IPoint last_index_of(final IScope scope, final IMatrix c, final Object o) {
		for (int i = notNull(scope, c).getCols(scope) - 1; i > -1; i--) {
			for (int j = c.getRows(scope) - 1; j > -1; j--) {
				if (Objects.equals(c.get(scope, i, j), o)) return GamaPointFactory.create(i, j);
			}
		}
		return null;
	}

	/**
	 * Last index of.
	 *
	 * @param scope
	 *            the scope
	 * @param c
	 *            the c
	 * @param o
	 *            the o
	 * @return the object
	 */
	@operator (
			value = "last_index_of",
			can_be_const = true,
			type = ITypeProvider.KEY_TYPE_AT_INDEX + 1,
			category = { IOperatorCategory.MAP },
			concept = { IConcept.MAP })
	@doc (
			value = "the index of the last occurence of the right operand in the left operand container",
			usages = @usage (
					value = "if the left operand is a map, last_index_of returns the index as an int (the key of the pair)",
					examples = { @example (
							value = "[1::2, 3::4, 5::4] last_index_of 4",
							equals = "5") }))
	@test ("[1::2, 3::4, 5::4] last_index_of 4 = 5")
	public static Object last_index_of(final IScope scope, final IMap<?, ?> c, final Object o) {
		for (final Map.Entry<?, ?> k : Lists.reverse(new ArrayList<>(notNull(scope, c).entrySet()))) {
			if (Objects.equals(k.getValue(), o)) return k.getKey();
		}
		return null;
	}

	/**
	 * Inter.
	 *
	 * @param scope
	 *            the scope
	 * @param c
	 *            the c
	 * @param c1
	 *            the c 1
	 * @return the i list
	 */
	@operator (
			value = "inter",
			can_be_const = true,
			content_type = ITypeProvider.CONTENT_TYPE_AT_INDEX + 1,
			category = IOperatorCategory.CONTAINER,
			concept = { IConcept.CONTAINER })
	@doc (
			value = "the intersection of the two operands",
			comment = "both containers are transformed into sets (so without duplicated element, cf. remove_deplicates operator) before the set intersection is computed.",
			usages = { @usage (
					value = "if an operand is a graph, it will be transformed into the set of its nodes"),
					@usage (
							value = "if an operand is a map, it will be transformed into the set of its values",
							examples = { @example (
									value = "[1::2, 3::4, 5::6] inter [2,4]",
									equals = "[2,4]"),
									@example (
											value = "[1::2, 3::4, 5::6] inter [1,3]",
											equals = "[]") }),
					@usage (
							value = "if an operand is a matrix, it will be transformed into the set of the lines",
							examples = @example (
									value = "matrix([[3,2,1],[4,5,4]]) inter [3,4]",
									equals = "[3,4]")) },
			examples = { @example (
					value = "[1,2,3,4,5,6] inter [2,4]",
					equals = "[2,4]"),
					@example (
							value = "[1,2,3,4,5,6] inter [0,8]",
							equals = "[]") },
			see = { "remove_duplicates" })
	@tests ({ @test ("[1,2,3,4,5,6] inter [0,8] = []"), @test ("[1, 2, 3] inter [2, 3, 4] = [2, 3]"),
			@test ("empty([1, 2] inter [3, 4])"), @test ("nil inter square(10) = nil"),
			@test ("geometry(nil) inter  {10,10} = nil"), @test ("{10,10} inter {20,10} = nil"),
			@test ("{10,10} inter {10,10} = {10,10}"), @test ("line([{10,10},{20,20}]) inter {10,10} = {10,10}"),
			@test ("line([{10,10},{20,20}]) inter {20,10} = nil"),
			@test ("line([{10,10},{20,20}]) inter line([{5,5},{15,15}]) = line([{10,10},{15,15}])"),
			@test ("line([{10,5},{10,20}]) inter line([{5,15},{30,15}]) distance_to {10,15} < 0.1") })
	public static IList inter(final IScope scope, final IContainer c, final IContainer c1) {
		final IContainer left = notNull(scope, c);
		final IContainer right = notNull(scope, c1);
		final Set<Object> rightValues = right instanceof IList ? new HashSet<>() : null;
		if (rightValues != null) {
			for (final Object value : right.iterable(scope)) { rightValues.add(value); }
		}
		final IList result = listLike(left, right).get();
		final Set<Object> added = new LinkedHashSet<>();
		for (final Object value : left.iterable(scope)) {
			final boolean contained = rightValues == null ? right.contains(scope, value) : rightValues.contains(value);
			if (contained && added.add(value)) { result.add(value); }
		}
		return result;
	}

	/**
	 * Minus.
	 *
	 * @param scope
	 *            the scope
	 * @param source
	 *            the source
	 * @param l
	 *            the l
	 * @return the i list
	 */
	@operator (
			value = IKeyword.MINUS,
			can_be_const = true,
			content_type = ITypeProvider.CONTENT_TYPE_AT_INDEX + 1,
			category = IOperatorCategory.CONTAINER,
			concept = { IConcept.CONTAINER })
	@doc (
			value = "returns a new list in which all the elements of the right operand have been removed from the left one",
			comment = "The behavior of the operator depends on the type of the operands.",
			usages = { @usage (
					value = "if both operands are containers and the right operand is empty, " + IKeyword.MINUS
							+ " returns the left operand"),
					@usage (
							value = "if both operands are containers, returns a new list in which all the elements of the right operand have been removed from the left one",
							examples = { @example (
									value = "[1,2,3,4,5,6] - [2,4,9]",
									returnType = "list<int>",
									equals = "[1,3,5,6]"),
									@example (
											value = "[1,2,3,4,5,6] - [0,8]",
											returnType = "list<int>",
											equals = "[1,2,3,4,5,6]") }) },
			see = { "" + IKeyword.PLUS })
	@tests ({ @test ("[1,2,3,4,5,6] - [0,8] = [1,2,3,4,5,6]"),
			// removing a list removes every occurrence of its elements
			@test ("list<int> numbers <- [3, 1, 4, 1, 5, 9, 2, 6]; numbers - [1, 5] = [3, 4, 9, 2, 6]") })
	public static IList minus(final IScope scope, final IContainer source, final IContainer l) {
		final IList sourceList = notNull(scope, source).listValue(scope, source.getGamlType().getContentType(), false);
		final IList removeList = notNull(scope, l).listValue(scope, Types.NO_TYPE, false);
		if (removeList.isEmpty()) return sourceList.copy(scope);
		if (sourceList.size() > 8 && removeList.size() > 8) {
			final Set<Object> toRemove = new HashSet<>(removeList);
			final IList result =
					GamaListFactory.create(source.getGamlType().getContentType(), sourceList.size());
			for (final Object o : sourceList) { if (!toRemove.contains(o)) { result.add(o); } }
			return result;
		}
		final IList result = sourceList.copy(scope);
		result.removeAll(removeList);
		return result;
	}

	/**
	 * Minus.
	 *
	 * @param scope
	 *            the scope
	 * @param l1
	 *            the l 1
	 * @param object
	 *            the object
	 * @return the i list
	 */
	@operator (
			value = IKeyword.MINUS,
			can_be_const = true,
			content_type = ITypeProvider.CONTENT_TYPE_AT_INDEX + 1,
			category = IOperatorCategory.CONTAINER,
			concept = { IConcept.CONTAINER })
	@doc (
			usages = { @usage (
					value = "if the left operand is a list and the right operand is an object of any type (except list), "
							+ IKeyword.MINUS
							+ " returns a list containing the elements of the left operand minus the first occurence of this object",
					examples = { @example (
							value = "[1,2,3,4,5,6,2] - 2",
							returnType = "list<int>",
							equals = "[1,3,4,5,6,2]"),
							@example (
									value = "[1,2,3,4,5,6] - 0",
									returnType = "list<int>",
									equals = "[1,2,3,4,5,6]") }) },
			special_cases = { "If the element is not in the list, returns the list unchanged.",
					"If the list is empty, returns an empty list." })
	@test ("[1,2,3,4,5,6] - 0 = [1,2,3,4,5,6]")
	@test ("[1,2,3] - 2 = [1,3]")
	@test ("[1,2,3] - 4 = [1,2,3]")
	public static IList minus(final IScope scope, final IList l1, final Object object) {
		final IList result = notNull(scope, l1).copy(scope);
		result.remove(object);
		return result;
	}

	/**
	 * Minus.
	 *
	 * @param scope
	 *            the scope
	 * @param l1
	 *            the l 1
	 * @param object
	 *            the object
	 * @return the i list
	 */
	@operator (
			value = IKeyword.MINUS,
			can_be_const = true,
			content_type = ITypeProvider.CONTENT_TYPE_AT_INDEX + 1,
			category = IOperatorCategory.CONTAINER,
			concept = {})
	@doc (
			usages = { @usage (
					value = "if the left operand is a species and the right operand is an agent of the species, "
							+ IKeyword.MINUS
							+ " returns a list containing all the agents of the species minus this agent") })
	@test ("([1,2,2,3,5] - 3) = [1,2,2,5] ")
	public static IList minus(final IScope scope, final ISpecies l1, final IAgent object) {
		return minus(scope, l1.listValue(scope, scope.getType(l1.getName()), false), object);
	}

	/**
	 * Of generic species.
	 *
	 * @param scope
	 *            the scope
	 * @param agents
	 *            the agents
	 * @param s
	 *            the s
	 * @return the i list
	 */
	@operator (
			value = "of_generic_species",
			content_type = ITypeProvider.CONTENT_TYPE_AT_INDEX + 2,
			category = IOperatorCategory.SPECIES,
			concept = { IConcept.SPECIES })
	@doc (
			value = "a list, containing the agents of the left-hand operand whose species is that denoted by the right-hand operand "
					+ "and whose species extends the right-hand operand species ",
			examples = { @example (
					value = "// species speciesA {}"),
					@example (
							value = "// species sub_speciesA parent: speciesA {}"),
					@example (
							value = "[sub_speciesA(0),sub_speciesA(1),speciesA(2),speciesA(3)] of_generic_species speciesA",
							equals = "[sub_speciesA0,sub_speciesA1,speciesA0,speciesA1]",
							isExecutable = false),
					@example (
							value = "[sub_speciesA(0),sub_speciesA(1),speciesA(2),speciesA(3)] of_generic_species sous_test",
							equals = "[sub_speciesA0,sub_speciesA1]",
							isExecutable = false),
					@example (
							value = "[sub_speciesA(0),sub_speciesA(1),speciesA(2),speciesA(3)] of_species speciesA",
							equals = "[speciesA0,speciesA1]",
							isExecutable = false),
					@example (
							value = "[sub_speciesA(0),sub_speciesA(1),speciesA(2),speciesA(3)] of_species sous_test",
							equals = "[sub_speciesA0,sub_speciesA1]",
							isExecutable = false) },
			see = { "of_species" })
	public static IList of_generic_species(final IScope scope, final IContainer agents, final ISpecies s) {
		return of_species(scope, notNull(scope, agents), notNull(scope, s), true);
	}

	/**
	 * Of species.
	 *
	 * @param scope
	 *            the scope
	 * @param agents
	 *            the agents
	 * @param s
	 *            the s
	 * @return the i list
	 */
	@operator (
			value = "of_species",
			content_type = ITypeProvider.CONTENT_TYPE_AT_INDEX + 2,
			category = IOperatorCategory.SPECIES,
			concept = { IConcept.SPECIES })
	@doc (
			value = """
					a list, containing the agents of the left-hand operand whose species is the one denoted by the right-hand operand.\
					The expression agents of_species (species self) is equivalent to agents where (species each = species self); \
					however, the advantage of using the first syntax is that the resulting list is correctly typed with the right species, \
					whereas, in the second syntax, the parser cannot determine the species of the agents within the list \
					(resulting in the need to cast it explicitly if it is to be used in an ask statement, for instance).""",
			usages = @usage ("if the right operand is nil, of_species returns the right operand"),
			examples = { @example (
					value = "(self neighbors_at 10) of_species (species (self))",
					equals = "all the neighboring agents of the same species.",
					isExecutable = false),
					@example (
							value = "[test(0),test(1),node(1),node(2)] of_species test",
							equals = "[test0,test1]",
							isExecutable = false) },
			see = { "of_generic_species" })
	@no_test
	public static IList of_species(final IScope scope, final IContainer agents, final ISpecies s) {
		return of_species(scope, notNull(scope, agents), notNull(scope, s), false);
	}

	/**
	 * Of species.
	 *
	 * @param scope
	 *            the scope
	 * @param agents
	 *            the agents
	 * @param s
	 *            the s
	 * @param generic
	 *            the generic
	 * @return the i list
	 */
	private static IList of_species(final IScope scope, final IContainer agents, final ISpecies s,
			final boolean generic) {
		return (IList) agents.stream(scope).filter(each -> each instanceof IAgent a && a.isInstanceOf(s, !generic))
				.toCollection(listOf(scope.getType(s.getName())));
	}

	/**
	 * Pair.
	 *
	 * @param scope
	 *            the scope
	 * @param a
	 *            the a
	 * @param b
	 *            the b
	 * @return the gama pair
	 */
	@operator (
			value = { "::", "pair" },
			can_be_const = true,
			type = IType.PAIR,
			index_type = ITypeProvider.TYPE_AT_INDEX + 1,
			content_type = ITypeProvider.TYPE_AT_INDEX + 2,
			concept = { IConcept.CONTAINER })
	@doc (
			value = "produces a new pair combining the left and the right operands",
			special_cases = "nil is not acceptable as a key (although it is as a value). If such a case happens, :: will throw an appropriate error")
	@test ("string(1::2) = '1::2'")
	public static IPair pair(final IScope scope, final IExpression<?> a, final IExpression<?> b) {
		final Object v1 = a.value(scope);
		final Object v2 = b.value(scope);
		return GamaPairFactory.createWith(notNull(scope, v1), v2, a.getGamlType(), b.getGamlType());
	}

	/**
	 * Plus.
	 *
	 * @param scope
	 *            the scope
	 * @param c1
	 *            the c 1
	 * @param c2
	 *            the c 2
	 * @return the i container
	 */
	@operator (
			value = IKeyword.PLUS,
			can_be_const = true,
			type = ITypeProvider.BOTH,
			content_type = ITypeProvider.BOTH,
			category = IOperatorCategory.CONTAINER,
			concept = { IConcept.CONTAINER })
	@doc (
			value = "returns a new list containing all the elements of both operands",
			special_cases = {
					"Adding an empty container to another returns a list containing all elements of the non-empty operand.",
					"If one of the operands is nil, " + IKeyword.PLUS + " throws an error." },
			usages = { @usage (
					value = "if one of the operands is nil, " + IKeyword.PLUS + " throws an error"),
					@usage (
							value = "if both operands are species, returns a special type of list called meta-population"),
					@usage (
							value = "if both operands are list, " + IKeyword.PLUS
									+ "returns the concatenation of both lists.",
							examples = { @example (
									value = "[1,2,3,4,5,6] + [2,4,9]",
									returnType = "list<int>",
									equals = "[1,2,3,4,5,6,2,4,9]"),
									@example (
											value = "[1,2,3,4,5,6] + [0,8]",
											returnType = "list<int>",
											equals = "[1,2,3,4,5,6,0,8]") }) },
			see = { "" + IKeyword.MINUS })
	@tests ({ @test ("[1,2,3,4,5,6] + [2,4,9] = [1,2,3,4,5,6,2,4,9]"), @test ("[1,2] + [3,4] = [1,2,3,4]"),
			@test ("[1,2] + [] = [1,2]"), @test ("[] + [1,2] = [1,2]"),
			@test ("list<int> numbers <- [3, 1, 4, 1, 5, 9, 2, 6]; numbers + [7, 8] = [3, 1, 4, 1, 5, 9, 2, 6, 7, 8]") })
	public static IContainer plus(final IScope scope, final IContainer c1, final IContainer c2) {
		// special case for the addition of two populations or meta-populations
		if (c1 instanceof IPopulationSet && c2 instanceof IPopulationSet) {
			final MetaPopulation mp = new MetaPopulation();
			mp.addPopulationSet((IPopulationSet) c1);
			mp.addPopulationSet((IPopulationSet) c2);
			return mp;
		}
		return (IContainer) stream(scope, c1).append(stream(scope, c2)).toCollection(listLike(c1, c2));
	}

	/**
	 * Plus.
	 *
	 * @param scope
	 *            the scope
	 * @param l1
	 *            the l 1
	 * @param l
	 *            the l
	 * @return the i list
	 */
	@operator (
			value = IKeyword.PLUS,
			can_be_const = true,
			content_type = ITypeProvider.CONTENT_TYPE_AT_INDEX + 1,
			category = IOperatorCategory.CONTAINER,
			concept = {})
	@validator (PlusListValidator.class)
	@doc (
			usages = @usage (
					value = "if the right operand is an object of any type (except a container), " + IKeyword.PLUS
							+ " returns a list of the elements of the left operand, to which this object has been added",
					examples = { @example (
							value = "[1,2,3,4,5,6] + 2",
							returnType = "list<int>",
							equals = "[1,2,3,4,5,6,2]"),
							@example (
									value = "[1,2,3,4,5,6] + 0",
									returnType = "list<int>",
									equals = "[1,2,3,4,5,6,0]") }))
	@tests ({ @test ("[1,2,3,4,5,6] + 2 = [1,2,3,4,5,6,2]"), @test ("#white + #white = #white") })
	public static IList plus(final IScope scope, final IContainer l1, final Object l) {
		final IList result = notNull(scope, l1).listValue(scope, Types.NO_TYPE, false).copy(scope);
		result.addValue(scope, l);
		return result;
	}

	/**
	 * The Class PlusListValidator.
	 */
	public static class PlusListValidator implements IOperatorValidator {

		@Override
		public boolean validate(final IDescription context, final EObject emfContext, final IExpression<?>... arguments) {
			IExpression<?> item = arguments[1];
			IExpression<?> list = arguments[0];
			IType valueType = arguments[1].getGamlType();
			IType contentType = arguments[0].getGamlType().getContentType();
			if (contentType != Types.NO_TYPE && !valueType.isTranslatableInto(contentType)
					&& !Types.isEmptyContainerCase(contentType, item)) {
				StringBuilder message = new StringBuilder("The contents type of ").append(list.serializeToGaml(false))
						.append(" (").append(contentType).append(") does not match with the type of the argument");
				message.append(" (").append(valueType).append("), which will be casted to ").append(contentType)
						.append(". ");
				context.warning(message.toString(), IGamlIssue.WRONG_TYPE, emfContext);
			}
			return true;
		}

	}

	/**
	 * Union.
	 *
	 * @param scope
	 *            the scope
	 * @param c
	 *            the c
	 * @param c1
	 *            the c 1
	 * @return the i list
	 */
	@operator (
			value = "union",
			can_be_const = true,
			content_type = ITypeProvider.BOTH,
			category = IOperatorCategory.CONTAINER,
			concept = { IConcept.CONTAINER })
	@doc (
			value = "returns a new list containing all the elements of both containers without duplicated elements.",
			comment = "",
			usages = { @usage ("if the left or right operand is nil, union throws an error") },
			examples = { @example (
					value = "[1,2,3,4,5,6] union [2,4,9]",
					equals = "[1,2,3,4,5,6,9]"),
					@example (
							value = "[1,2,3,4,5,6] union [0,8]",
							equals = "[1,2,3,4,5,6,0,8]"),
					@example (
							value = "[1,3,2,4,5,6,8,5,6] union [0,8]",
							equals = "[1,3,2,4,5,6,8,0]") },
			see = { "inter", IKeyword.PLUS })
	@tests ({ @test ("[1,2,3,4,5,6] union [2,4,9] = [1,2,3,4,5,6,9]"), @test ("[1, 2] union [2, 3] = [1, 2, 3]"),
			@test ("geometry(nil) union {10,10} = {10,10}") })
	public static IList union(final IScope scope, final IContainer c, final IContainer c1) {
		return (IList) stream(scope, c).append(stream(scope, c1)).distinct().toCollection(listLike(c, c1));
	}

	// ITERATORS

	/**
	 * Group by.
	 *
	 * @param scope
	 *            the scope
	 * @param c
	 *            the c
	 * @param e
	 *            the e
	 * @return the i map
	 */
	@operator (
			value = { "group_by" },
			iterator = true,
			index_type = ITypeProvider.TYPE_AT_INDEX + 3,
			content_type = IType.LIST,
			content_type_content_type = ITypeProvider.CONTENT_TYPE_AT_INDEX + 2,
			concept = { IConcept.CONTAINER, IConcept.MAP })
	@doc (
			value = "Returns a map, where the keys take the possible values of the right-hand operand and the map values are the list of elements "
					+ "of the left-hand operand associated to the key value",
			masterDoc = true,
			comment = "in the right-hand operand, the keyword each can be used to represent, in turn, each of the right-hand operand elements. ",
			usages = { @usage ("if the left-hand operand is nil, group_by throws an error") },
			examples = { @example (
					value = "[1,2,3,4,5,6,7,8] group_by (each > 3)",
					equals = "[false::[1, 2, 3], true::[4, 5, 6, 7, 8]]"),
					@example (
							value = "g2 group_by (length(g2 out_edges_of each) )",
							equals = "[ 0::[node9, node7, node10, node8, node11], 1::[node6], 2::[node5], 3::[node4]]",
							isExecutable = false),
					@example (
							value = "(list(node) group_by (round(node(each).location.x))",
							equals = "[32::[node5], 21::[node1], 4::[node0], 66::[node2], 96::[node3]]",
							isExecutable = false),
					@example (
							value = "[1::2, 3::4, 5::6] group_by (each > 4)",
							equals = "[false::[2, 4], true::[6]]",
							returnType = "map<bool,list>") },
			see = { "first_with", "last_with", "where" })
	@tests ({ @test ("[1,2,3,4,5,6,7,8] group_by (each > 3) = [false::[1, 2, 3], true::[4, 5, 6, 7, 8]]"),
			@test ("[1::2, 3::4, 5::6] group_by (each > 4) = [false::[2, 4], true::[6]]"),
			@test ("list<int> numbers <- [3, 1, 4, 1, 5, 9, 2, 6]; map<bool, list<int>> by_parity <- numbers group_by even(each); by_parity[true] = [4, 2, 6]"),
			@test ("list<int> numbers2 <- [3, 1, 4, 1, 5, 9, 2, 6]; map<bool, list<int>> by_parity2 <- numbers2 group_by even(each); by_parity2[false] = [3, 1, 1, 5, 9]") })
	public static IMap group_by(final IScope scope, final String eachName, final IContainer c, final IExpression<?> e) {
		final IContainer src = notNull(scope, c);
		final IType ct = src.getGamlType().getContentType();
		final IMap result = GamaMapFactory.create(e.getGamlType(), ct.getListType());
		final Object previous = scope.getEach(eachName);
		try {
			final IShape[] agents = livingAgentsIfPopulation(scope, src);
			if (agents != null) {
				for (final IShape elem : agents) {
					scope.setEach(eachName, elem);
					final Object key = e.value(scope);
					IList bucket = (IList) result.get(key);
					if (bucket == null) {
						bucket = GamaListFactory.create(ct);
						result.put(key, bucket);
					}
					bucket.add(elem);
				}
			} else if (src instanceof List<?> list && list instanceof RandomAccess) {
				for (int i = 0, n = list.size(); i < n; i++) {
					final Object elem = list.get(i);
					scope.setEach(eachName, elem);
					final Object key = e.value(scope);
					IList bucket = (IList) result.get(key);
					if (bucket == null) {
						bucket = GamaListFactory.create(ct);
						result.put(key, bucket);
					}
					bucket.add(elem);
				}
			} else {
				for (final Object elem : src.iterable(scope)) {
					scope.setEach(eachName, elem);
					final Object key = e.value(scope);
					IList bucket = (IList) result.get(key);
					if (bucket == null) {
						bucket = GamaListFactory.create(ct);
						result.put(key, bucket);
					}
					bucket.add(elem);
				}
			}
		} finally {
			scope.setEach(eachName, previous);
		}
		return result;
	}

	/**
	 * Last with.
	 *
	 * @param scope
	 *            the scope
	 * @param c
	 *            the c
	 * @param filter
	 *            the filter
	 * @return the object
	 */
	@operator (
			value = { "last_with" },
			type = ITypeProvider.CONTENT_TYPE_AT_INDEX + 2,
			iterator = true,
			expected_content_type = IType.BOOL,
			category = IOperatorCategory.CONTAINER,
			concept = { IConcept.CONTAINER, IConcept.FILTER })
	@doc (
			value = "the last element of the left-hand operand that makes the right-hand operand evaluate to true.",
			comment = "in the right-hand operand, the keyword each can be used to represent, in turn, each of the right-hand operand elements. ",
			usages = { @usage ("if the left-hand operand is nil, last_with throws an error."),
					@usage ("If there is no element that satisfies the condition, it returns nil"), @usage (
							value = "if the left-operand is a map, the keyword each will contain each value",
							examples = { @example (
									value = "[1::2, 3::4, 5::6] last_with (each >= 4)",
									equals = "6"),
									@example (
											value = "[1::2, 3::4, 5::6].pairs last_with (each.value >= 4)",
											equals = "(5::6)") }) },
			examples = { @example (
					value = "[1,2,3,4,5,6,7,8] last_with (each > 3)",
					equals = "8",
					returnType = IKeyword.INT),
					@example (
							value = "graph g2 <- graph([]);",
							isTestOnly = true),
					@example (
							value = "g2 last_with (length(g2 out_edges_of each) = 0 )",
							equals = "a node",
							isExecutable = false),
					@example (
							value = "(list(node) last_with (round(node(each).location.x) > 32)",
							equals = "node3",
							isExecutable = false) },
			see = { "group_by", "first_with", "where" })
	@tests ({ @test ("[1,2,3,4,5,6,7,8] last_with (each > 3) = 8"),
			@test ("list<int> numbers <- [3, 1, 4, 1, 5, 9, 2, 6]; numbers last_with (each > 3) = 6") })
	public static Object last_with(final IScope scope, final String eachName, final IContainer c,
			final IExpression<?> filter) {
		final IContainer src = notNull(scope, c);
		final Object previous = scope.getEach(eachName);
		try {
			final IShape[] agents = livingAgentsIfPopulation(scope, src);
			if (agents != null) {
				for (int i = agents.length - 1; i >= 0; i--) {
					final IShape elem = agents[i];
					scope.setEach(eachName, elem);
					if (evalBool(scope, filter)) return elem;
				}
				return null;
			}
			if (src instanceof List<?> list && list instanceof RandomAccess) {
				for (int i = list.size() - 1; i >= 0; i--) {
					final Object elem = list.get(i);
					scope.setEach(eachName, elem);
					if (evalBool(scope, filter)) return elem;
				}
				return null;
			}
			Object lastMatch = null;
			for (final Object elem : src.iterable(scope)) {
				scope.setEach(eachName, elem);
				if (evalBool(scope, filter)) { lastMatch = elem; }
			}
			return lastMatch;
		} finally {
			scope.setEach(eachName, previous);
		}
	}

	/**
	 * First with.
	 *
	 * @param scope
	 *            the scope
	 * @param c
	 *            the c
	 * @param filter
	 *            the filter
	 * @return the object
	 */
	@operator (
			value = { "first_with" },
			type = ITypeProvider.CONTENT_TYPE_AT_INDEX + 2,
			iterator = true,
			expected_content_type = IType.BOOL,
			category = IOperatorCategory.CONTAINER,
			concept = { IConcept.CONTAINER, IConcept.FILTER })
	@doc (
			value = "the first element of the left-hand operand that makes the right-hand operand evaluate to true.",
			comment = "in the right-hand operand, the keyword each can be used to represent, in turn, each of the right-hand operand elements. ",
			usages = {
					@usage ("if the left-hand operand is nil, first_with throws an error. If there is no element that satisfies the condition, it returns nil"),
					@usage (
							value = "if the left-operand is a map, the keyword each will contain each value",
							examples = { @example (
									value = "[1::2, 3::4, 5::6] first_with (each >= 4)",
									equals = "4",
									returnType = IKeyword.INT),
									@example (
											value = "[1::2, 3::4, 5::6].pairs first_with (each.value >= 4)",
											equals = "(3::4)",
											returnType = IKeyword.PAIR) }) },
			examples = { @example (
					value = "[1,2,3,4,5,6,7,8] first_with (each > 3)",
					equals = "4"),
					@example (
							value = "graph g2 <- graph([]);",
							isTestOnly = true),
					@example (
							value = "g2 first_with (length(g2 out_edges_of each) = 0)",
							equals = "node9",
							test = false),
					@example (
							value = "(list(node) first_with (round(node(each).location.x) > 32)",
							equals = "node2",
							isExecutable = false) },
			see = { "group_by", "last_with", "where" })
	@tests ({ @test ("[1,2,3,4,5,6,7,8] first_with (each > 3) = 4"),
			@test ("list<int> numbers <- [3, 1, 4, 1, 5, 9, 2, 6]; numbers first_with (each > 3) = 4"),
			@test ("list<int> numbers2 <- [3, 1, 4, 1, 5, 9, 2, 6]; numbers2 first_with (each > 100) = nil") })
	public static Object first_with(final IScope scope, final String eachName, final IContainer c,
			final IExpression<?> filter) {
		final IContainer src = notNull(scope, c);
		final Object previous = scope.getEach(eachName);
		try {
			final IShape[] agents = livingAgentsIfPopulation(scope, src);
			if (agents != null) {
				for (final IShape value : agents) {
					scope.setEach(eachName, value);
					if (evalBool(scope, filter)) return value;
				}
				return null;
			}
			if (src instanceof List<?> list && list instanceof RandomAccess) {
				for (int i = 0, n = list.size(); i < n; i++) {
					final Object value = list.get(i);
					scope.setEach(eachName, value);
					if (evalBool(scope, filter)) return value;
				}
				return null;
			}
			for (final Object value : src.iterable(scope)) {
				scope.setEach(eachName, value);
				if (evalBool(scope, filter)) return value;
			}
			return null;
		} finally {
			scope.setEach(eachName, previous);
		}
	}

	/**
	 * Sum.
	 *
	 * @param scope
	 *            the scope
	 * @param l
	 *            the l
	 * @return the object
	 */
	@operator (
			value = "sum",
			can_be_const = true,
			type = ITypeProvider.CONTENT_TYPE_AT_INDEX + 1,
			expected_content_type = { IType.INT, IType.FLOAT, IType.POINT, IType.COLOR, IType.STRING },
			category = { IOperatorCategory.STATISTICAL, IOperatorCategory.CONTAINER, IOperatorCategory.COLOR },
			concept = { IConcept.STATISTIC, IConcept.COLOR })
	@doc (
			value = "the sum of all the elements of the operand",
			masterDoc = true,
			comment = "the behavior depends on the nature of the operand",
			special_cases = {
					"For a typed empty list (e.g. list<int>), returns the identity value: 0 for int/float, an empty string for string, or {0,0} for point.",
					"For an untyped empty list [], may raise a runtime error because the element type cannot be determined.",
					"Nil elements in the list may raise a runtime error." },
			usages = { @usage (
					value = "if it is a list of int or float: sum returns the sum of all the elements",
					examples = { @example (
							value = "sum ([12,10,3])",
							returnType = IKeyword.INT,
							equals = "25") }),
					@usage (
							value = "if it is a list of points: sum returns the sum of all points as a point (each coordinate is the sum of the corresponding coordinate of each element)",
							examples = { @example (
									value = "sum([{1.0,3.0},{3.0,5.0},{9.0,1.0},{7.0,8.0}])",
									equals = "{20.0,17.0}") }),
					@usage (
							value = "if it is a population or a list of other types: sum transforms all elements into float and sums them"),
					@usage (
							value = "if it is a map, sum returns the sum of the value of all elements"),
					@usage (
							value = "if it is a file, sum returns the sum of the content of the file (that is also a container)"),
					@usage (
							value = "if it is a graph, sum returns the total weight of the graph"),
					@usage (
							value = "if it is a matrix of int, float or object, sum returns the sum of all the numerical elements (i.e. all elements for integer and float matrices)"),
					@usage (
							value = "if it is a matrix of other types: sum transforms all elements into float and sums them"),
					@usage (
							value = "if it is a list of colors: sum will sum them and return the blended resulting color") },
			see = { "mul" })
	@tests ({ @test ("sum([{1.0,3.0},{3.0,5.0},{9.0,1.0},{7.0,8.0}]) = {20.0,17.0}"), @test ("sum ([12,10,3]) = 25"),
			@test ("sum([1,2,3]) = 6"), @test ("list<int> numbers <- [3, 1, 4, 1, 5, 9, 2, 6]; sum(numbers) = 31"),
			@test ("list<int> data <- [1, 2, 3, 4, 5]; sum(data) = 15") })
	public static Object sum(final IScope scope, final IContainer l) {
		return sum_of(scope, IKeyword.EACH, l, null);
	}

	/**
	 * Sum.
	 *
	 * @param scope
	 *            the scope
	 * @param g
	 *            the g
	 * @return the double
	 */
	@operator (
			value = "sum",
			can_be_const = true,
			doc = @doc ("Returns the sum of the weights of the graph nodes"),
			category = { IOperatorCategory.GRAPH },
			concept = { IConcept.GRAPH })
	@test ("sum(as_edge_graph(line([{10,10},{30,10}]))) = 20.0")
	public static double sum(final IScope scope, final IGraph g) {
		if (g == null) return 0.0;
		return g.computeTotalWeight();
	}

	/**
	 * Cart prod.
	 *
	 * @param scope
	 *            the scope
	 * @param list
	 *            the list
	 * @return the object
	 */
	@operator (
			value = "cartesian_product",
			// can_be_const = true,
			doc = @doc ("Returns the cartesian product of elements in all given sub-lists"),
			expected_content_type = { IType.LIST },
			category = { IOperatorCategory.CONTAINER },
			concept = { IConcept.CONTAINER })
	@tests ({ @test ("cartesian_product([['A','B'],['C','D']]) = [['A','C'],['A','D'],['B','C'],['B','D']]"),
			@test ("cartesian_product([[1, 2], [\"a\", \"b\"]]) = [[1, \"a\"], [1, \"b\"], [2, \"a\"], [2, \"b\"]]") })
	public static Object cart_prod(final IScope scope, final IList list) {
		IType ct = list.getGamlType().getContentType();
		if (!ct.isContainer()) throw GamaRuntimeException.error("Must be a list of list", scope);

		final IList<IList> l = notNull(scope, list).listValue(scope, list.getGamlType().getContentType(), false);
		List<Set<Object>> setOfSet =
				l.stream(scope).map(e -> (Set<Object>) new LinkedHashSet<Object>(e)).toList();

		IList<IList> res = GamaListFactory.create(ct);
		Set<List<Object>> cp = Sets.cartesianProduct(setOfSet);
		for (List cartList : cp) { res.add(GamaListFactory.create(scope, ct.getContentType(), cartList)); }

		return res;
	}

	/**
	 * Sum of.
	 *
	 * @param scope
	 *            the scope
	 * @param container
	 *            the container
	 * @param filter
	 *            the filter
	 * @return the object
	 */
	@operator (
			value = { "sum_of" },
			type = ITypeProvider.TYPE_AT_INDEX + 3,
			expected_content_type = { IType.FLOAT, IType.POINT, IType.COLOR, IType.INT, IType.STRING },
			iterator = true,
			category = IOperatorCategory.CONTAINER,
			concept = { IConcept.CONTAINER, IConcept.FILTER })
	@doc (
			value = "the sum of the right-hand expression evaluated on each of the elements of the left-hand operand",
			comment = "in the right-hand operand, the keyword each can be used to represent, in turn, each of the right-hand operand elements. ",
			usages = { @usage (
					value = "if the left-operand is a map, the keyword each will contain each value",
					examples = { @example (
							value = "[1::2, 3::4, 5::6] sum_of (each + 3)",
							equals = "21") }) },
			examples = { @example (
					value = "[1,2] sum_of (each * 100 )",
					equals = "300") },
			see = { "min_of", "max_of", "product_of", "mean_of" })
	@tests ({ @test ("[1,2] sum_of (each * 100 ) = 300"),
			@test ("list<int> numbers <- [3, 1, 4, 1, 5, 9, 2, 6]; numbers sum_of (each * 2) = 62"),
			@test ("matrix<int> m1 <- matrix([[1, 2], [3, 4]]); int sum_elements <- m1 sum_of each; sum_elements = 10") })
	public static Object sum_of(final IScope scope, final String eachName, final IContainer container,
			final IExpression<?> filter) {
		final IContainer source = notNull(scope, container);
		final IType type = filter == null ? source.getGamlType().getContentType() : filter.getGamlType();
		if (filter == null) return sumOf(scope, source, type, eachName, null);
		final Object previous = scope.getEach(eachName);
		try {
			return sumOf(scope, source, type, eachName, filter);
		} finally {
			scope.setEach(eachName, previous);
		}
	}

	private static Object sumOf(final IScope scope, final IContainer container, final IType type,
			final String eachName, final IExpression<?> filter) {
		final int typeId = type.id();
		// Hoist type switch outside the loop and fast-path exact boxed numeric types before type.cast().
		return switch (typeId) {
			case IType.INT -> {
				if (filter == null && container instanceof gama.api.types.list.GamaIntList il && il.isPrimitive())
					yield il.sumInt();
				int intSum = 0;
				final IShape[] agents = livingAgentsIfPopulation(scope, container);
				if (agents != null) {
					for (final IShape each : agents) {
						final Object raw = filter == null ? each : evaluateEach(scope, eachName, each, filter);
						intSum += raw instanceof Integer i ? i : (Integer) type.cast(scope, raw, null, false);
					}
				} else if (container instanceof List<?> list && list instanceof RandomAccess) {
					for (int idx = 0, n = list.size(); idx < n; idx++) {
						final Object each = list.get(idx);
						final Object raw = filter == null ? each : evaluateEach(scope, eachName, each, filter);
						intSum += raw instanceof Integer i ? i : (Integer) type.cast(scope, raw, null, false);
					}
				} else {
					for (final Object each : container.iterable(scope)) {
						final Object raw = filter == null ? each : evaluateEach(scope, eachName, each, filter);
						intSum += raw instanceof Integer i ? i : (Integer) type.cast(scope, raw, null, false);
					}
				}
				yield intSum;
			}
			case IType.FLOAT -> {
				if (filter == null && container instanceof gama.api.types.list.GamaFloatList fl && fl.isPrimitive())
					yield fl.sumDouble();
				double floatSum = 0d;
				final IShape[] agents = livingAgentsIfPopulation(scope, container);
				if (agents != null) {
					for (final IShape each : agents) {
						final Object raw = filter == null ? each : evaluateEach(scope, eachName, each, filter);
						floatSum += raw instanceof Double d ? d : (Double) type.cast(scope, raw, null, false);
					}
				} else if (container instanceof List<?> list && list instanceof RandomAccess) {
					for (int idx = 0, n = list.size(); idx < n; idx++) {
						final Object each = list.get(idx);
						final Object raw = filter == null ? each : evaluateEach(scope, eachName, each, filter);
						floatSum += raw instanceof Double d ? d : (Double) type.cast(scope, raw, null, false);
					}
				} else {
					for (final Object each : container.iterable(scope)) {
						final Object raw = filter == null ? each : evaluateEach(scope, eachName, each, filter);
						floatSum += raw instanceof Double d ? d : (Double) type.cast(scope, raw, null, false);
					}
				}
				yield floatSum;
			}
			case IType.POINT -> {
				IPoint pointSum = GamaPointFactory.create();
				for (final Object each : container.iterable(scope)) {
					final Object raw = filter == null ? each : evaluateEach(scope, eachName, each, filter);
					pointSum = pointSum.plus(raw instanceof IPoint p ? p : (IPoint) type.cast(scope, raw, null, false));
				}
				yield pointSum;
			}
			case IType.COLOR -> {
				IColor colorSum = GamaColorFactory.createWithRGBA(0, 0, 0, 0);
				for (final Object each : container.iterable(scope)) {
					final Object raw = filter == null ? each : evaluateEach(scope, eachName, each, filter);
					colorSum = GamaColorFactory.createByMerging(colorSum,
							raw instanceof IColor col ? col : (IColor) type.cast(scope, raw, null, false));
				}
				yield colorSum;
			}
			case IType.STRING -> {
				final StringBuilder stringSum = new StringBuilder();
				for (final Object each : container.iterable(scope)) {
					final Object raw = filter == null ? each : evaluateEach(scope, eachName, each, filter);
					final String s = raw instanceof String str ? str : (String) type.cast(scope, raw, null, false);
					stringSum.append(Objects.requireNonNull(s));
				}
				yield stringSum.toString();
			}
			default -> throw GamaRuntimeException.error("No sum can be computed for " + container.serializeToGaml(true),
					scope);
		};
	}

	/**
	 * Among.
	 *
	 * @param scope
	 *            the scope
	 * @param number
	 *            the number
	 * @param c
	 *            the c
	 * @return the i list
	 * @throws GamaRuntimeException
	 *             the gama runtime exception
	 */
	@operator (
			value = "among",
			content_type = ITypeProvider.CONTENT_TYPE_AT_INDEX + 2,
			category = IOperatorCategory.CONTAINER,
			concept = { IConcept.CONTAINER, IConcept.FILTER })
	@doc (
			value = "Returns a list of length the value of the left-hand operand, containing random elements from the right-hand operand. As of GAMA 1.6, the order in which the elements are returned can be different than the order in which they appear in the right-hand container",
			special_cases = {
					"if the right-hand operand is empty, among returns a new empty list. If it is nil, it throws an error.",
					"if the left-hand operand is greater than the length of the right-hand operand, among returns the right-hand operand (converted as a list). If it is smaller or equal to zero, it returns an empty list" },
			examples = { @example (
					value = "3 among [1,2,4,3,5,7,6,8]",
					returnType = "list<int>",
					equals = "[1,2,8] (for example)",
					test = false),
					@example (
							value = "3 among g2",
							equals = "[node6,node11,node7]",
							isExecutable = false),
					@example (
							value = "3 among list(node)",
							equals = "[node1,node11,node4]",
							isExecutable = false),
					@example (
							value = "1 among [1::2,3::4]",
							returnType = "list<int>",
							equals = "2 or 4",
							test = false) })
	@no_test
	public static IList among(final IScope scope, final Integer number, final IContainer c)
			throws GamaRuntimeException {
		if (number <= 0) {
			if (number < 0) {
				GAMA.reportAndThrowIfNeeded(scope,
						GamaRuntimeException.warning("'among' expects a positive number (not " + number + ")", scope),
						false);
			}
			return listLike(c).get();
		}
		final IList l = notNull(scope, c).listValue(scope, c.getGamlType().getContentType(), false);
		final int size = l.size();
		if (number >= size) return l;
		final int[] indexes = new int[size];
		for (int i = 0; i < indexes.length; i++) { indexes[i] = i; }
		scope.getRandom().shuffleInPlace(indexes);
		final IList result = listLike(c).get();
		for (int i = 0; i < number; i++) { result.add(l.get(indexes[i])); }
		return result;
	}

	/**
	 * The Class ComparableValidator.
	 */
	public static class ComparableValidator implements IOperatorValidator {

		@Override
		public boolean validate(final IDescription context, final EObject emfContext, final IExpression<?>... arguments) {
			final IExpression<?> filter = arguments[2];
			if (!filter.getGamlType().isComparable()) {
				context.error(
						"Comparisons should operate on values that are comparable with each other (e.g. int, float, string, point, color, etc.)",
						IGamlIssue.UNMATCHED_TYPES, emfContext);
				return false;
			}
			return true;
		}

	}

	/**
	 * Sort.
	 *
	 * @param scope
	 *            the scope
	 * @param c
	 *            the c
	 * @param filter
	 *            the filter
	 * @return the i list
	 */
	@operator (
			value = { "sort_by", "sort" },
			content_type = ITypeProvider.CONTENT_TYPE_AT_INDEX + 2,
			iterator = true,
			category = IOperatorCategory.CONTAINER,
			concept = { IConcept.CONTAINER })
	@doc (
			value = "Returns a list, containing the elements of the left-hand operand sorted in ascending order by the value of the right-hand operand when it is evaluated on them. ",
			comment = "the left-hand operand is casted to a list before applying the operator. In the right-hand operand, the keyword each can be used to represent, in turn, each of the elements.",
			special_cases = {
					"if the left-hand operand is nil, sort_by throws an error. If the sorting function returns values that cannot be compared, an error will be thrown as well" },
			examples = { @example (
					value = "[1,2,4,3,5,7,6,8] sort_by (each)",
					equals = "[1,2,3,4,5,6,7,8]"),
					@example (
							value = "graph g2 <- graph([]);",
							isTestOnly = true),
					@example (
							value = "g2 sort_by (length(g2 out_edges_of each) )",
							equals = "[node9, node7, node10, node8, node11, node6, node5, node4]",
							test = false),
					@example (
							value = "(list(node) sort_by (round(node(each).location.x))",
							equals = "[node5, node1, node0, node2, node3]",
							isExecutable = false),
					@example (
							value = "[1::2, 5::6, 3::4] sort_by (each)",
							equals = "[2, 4, 6]") },
			see = { "group_by" })
	@tests ({ @test ("[1,2,4,3,5,7,6,8] sort_by (each) = [1,2,3,4,5,6,7,8]"),
			@test ("list<int> numbers <- [3, 1, 4, 1, 5, 9, 2, 6]; (numbers sort_by each) = [1, 1, 2, 3, 4, 5, 6, 9]"),
			@test ("list<int> numbers2 <- [3, 1, 4, 1, 5, 9, 2, 6]; (numbers2 sort_by (-each)) = [9, 6, 5, 4, 3, 2, 1, 1]"),
			@test ("matrix<int> m1 <- matrix([[1, 2], [3, 4]]); list<int> l1 <- list<int>(m1 collect (each * 10)); (l1 sort_by each) = [10, 20, 30, 40]"),
			@test ("([\"pear\", \"apple\", \"fig\"] sort_by each) = [\"apple\", \"fig\", \"pear\"]") })
	@validator (ComparableValidator.class)
	public static IList sort(final IScope scope, final String eachName, final IContainer c, final IExpression<?> filter) {
		try {
			final IContainer src = notNull(scope, c);
			final IType ct = src.getGamlType().getContentType();
			final ArrayList<SortValue> keyedValues;
			final Object previous = scope.getEach(eachName);
			try {
				final IShape[] agents = livingAgentsIfPopulation(scope, src);
				if (agents != null) {
					keyedValues = new ArrayList<>(agents.length);
					for (final IShape value : agents) {
						scope.setEach(eachName, value);
						keyedValues.add(new SortValue(value, filter.value(scope)));
					}
				} else if (src instanceof List<?> list && list instanceof RandomAccess) {
					final int n = list.size();
					keyedValues = new ArrayList<>(n);
					for (int i = 0; i < n; i++) {
						final Object value = list.get(i);
						scope.setEach(eachName, value);
						keyedValues.add(new SortValue(value, filter.value(scope)));
					}
				} else {
					keyedValues = new ArrayList<>(Math.max(10, src.length(scope)));
					for (final Object value : src.iterable(scope)) {
						scope.setEach(eachName, value);
						keyedValues.add(new SortValue(value, filter.value(scope)));
					}
				}
			} finally {
				scope.setEach(eachName, previous);
			}
			keyedValues.sort((left, right) -> ((Comparable) left.key()).compareTo(right.key()));
			final int n = keyedValues.size();
			final IList result = GamaListFactory.create(ct, n);
			for (int i = 0; i < n; i++) { result.add(keyedValues.get(i).value()); }
			return result;
		} catch (IllegalArgumentException e) {
			// AD added here to avoid reporting concurrent modifications to the container while sorting it (can happen
			// when relaunching simulations, see #693, with this exception in java.util.TimSort). Instead we return the
			// sort on a copy of the container
			return sort(scope, eachName, c.listValue(scope, c.getGamlType().getContentType(), true), filter);
		}
	}

	/**
	 * Where.
	 *
	 * @param scope
	 *            the scope
	 * @param c
	 *            the c
	 * @param filter
	 *            the filter
	 * @return the i list
	 */
	@operator (
			value = { "where", "select" },
			content_type = ITypeProvider.CONTENT_TYPE_AT_INDEX + 2,
			iterator = true,
			expected_content_type = IType.BOOL,
			category = IOperatorCategory.CONTAINER,
			concept = { IConcept.CONTAINER, IConcept.FILTER })
	@doc (
			masterDoc = true,
			value = "a list containing all the elements of the left-hand operand that make the right-hand operand evaluate to true. ",
			comment = "in the right-hand operand, the keyword each can be used to represent, in turn, each of the right-hand operand elements. ",
			usages = { @usage (
					value = "if the left-hand operand is nil, where throws an error"),
					@usage (
							value = "if the left-operand is a map, the keyword each will contain each value",
							examples = { @example (
									value = "[1::2, 3::4, 5::6] where (each >= 4)",
									equals = "[4, 6]") }),
					@usage (
							value = "if the left-operand is a matrix, the elements will be traversed and filtered row by row.",
							examples = { @example (
									value = "matrix([1, 2, 3], [4, 5, 6]) where (each > 2)",
									equals = "[4, 5, 3, 6]") }) },
			examples = { @example (
					value = "[1,2,3,4,5,6,7,8] where (each > 3)",
					equals = "[4, 5, 6, 7, 8] "),
					@example (
							value = "graph g2 <- graph([]);",
							isTestOnly = true),
					@example (
							value = "g2 where (length(g2 out_edges_of each) = 0 )",
							equals = "[node9, node7, node10, node8, node11]",
							test = false),
					@example (
							value = "(list(node) where (round(node(each).location.x) > 32)",
							equals = "[node2, node3]",
							isExecutable = false) },
			see = { "first_with", "last_with" })
	@tests ({ @test ("[1,2,3,4,5,6,7,8] where (each > 3) = [4, 5, 6, 7, 8] "),
			@test ("matrix([1, 2, 3], [4, 5, 6]) where (each > 2) = [4, 5, 3, 6] "),
			@test ("map<string, int> m1 <- [\"a\"::1, \"b\"::2, \"c\"::3, \"d\"::4]; list<int> l2 <- m1 where (each > 2); l2 = [3, 4]") })
	public static IList where(final IScope scope, final String eachName, final IContainer c, final IExpression<?> filter) {
		final IContainer src = notNull(scope, c);
		final IType contentType = src.getGamlType().getContentType();
		final IShape[] agents = livingAgentsIfPopulation(scope, src);
		if (agents != null) return whereArray(scope, agents, contentType, eachName, filter);
		if (src instanceof List<?> list && list instanceof RandomAccess)
			return whereRandomAccess(scope, list, contentType, eachName, filter);
		return where(scope, src.iterable(scope), contentType, eachName, filter);
	}

	/**
	 * Where. Optimization for a very common case (IList)
	 *
	 * @param scope
	 *            the scope
	 * @param c
	 *            the c
	 * @param filter
	 *            the filter
	 * @return the i list
	 */
	@operator (
			value = { "where", "select" },
			content_type = ITypeProvider.CONTENT_TYPE_AT_INDEX + 2,
			iterator = true,
			expected_content_type = IType.BOOL,
			category = IOperatorCategory.CONTAINER,
			concept = { IConcept.CONTAINER, IConcept.FILTER })
	@doc (
			value = "Returns a list contaning only the elements that make the predicate return true")
	@test ("[1,2,3,4,5,6,7,8] where (each != 2) = [1, 3, 4, 5, 6, 7, 8] ")
	public static IList where(final IScope scope, final String eachName, final IList c, final IExpression<?> filter) {
		final IList src = notNull(scope, c);
		final IType contentType = src.getGamlType().getContentType();
		if (src instanceof IPopulation<?> pop)
			return whereArray(scope, pop.toLivingAgentsArray(), contentType, eachName, filter);
		if (src instanceof RandomAccess) return whereRandomAccess(scope, src, contentType, eachName, filter);
		return where(scope, src.iterable(scope), contentType, eachName, filter);
	}

	private static IList whereArray(final IScope scope, final IShape[] agents, final IType contentType,
			final String eachName, final IExpression<?> filter) {
		final int n = agents.length;
		final IList result = GamaListFactory.create(contentType, Math.min(n, 16));
		if (n == 0) return result;
		final Object previousEach = scope.getEach(eachName);
		try {
			for (final IShape o : agents) {
				scope.setEach(eachName, o);
				if (evalBool(scope, filter)) { result.add(o); }
			}
		} finally {
			scope.setEach(eachName, previousEach);
		}
		return result;
	}

	private static IList whereRandomAccess(final IScope scope, final List<?> list, final IType contentType,
			final String eachName, final IExpression<?> filter) {
		final int n = list.size();
		final IList result = GamaListFactory.create(contentType, Math.min(n, 16));
		if (n == 0) return result;
		final Object previousEach = scope.getEach(eachName);
		try {
			for (int i = 0; i < n; i++) {
				final Object o = list.get(i);
				scope.setEach(eachName, o);
				if (evalBool(scope, filter)) { result.add(o); }
			}
		} finally {
			scope.setEach(eachName, previousEach);
		}
		return result;
	}

	/**
	 * Where.
	 *
	 * @param scope
	 *            the scope
	 * @param c
	 *            the c
	 * @param contentType
	 *            the content type
	 * @param filter
	 *            the filter
	 * @return the i list
	 */
	private static IList where(final IScope scope, final Iterable c, final IType contentType, final String eachName,
			final IExpression<?> filter) {
		final IList result = GamaListFactory.create(contentType);
		final Object previousEach = scope.getEach(eachName);
		try {
			for (final Object o : c) {
				scope.setEach(eachName, o);
				if (evalBool(scope, filter)) { result.add(o); }
			}
		} finally {
			scope.setEach(eachName, previousEach);
		}
		return result;
	}

	/**
	 * Where.Optimization for a very common case (ISpecies)
	 *
	 *
	 * @param scope
	 *            the scope
	 * @param c
	 *            the c
	 * @param filter
	 *            the filter
	 * @return the i list
	 */
	@operator (
			value = { "where", "select" },
			content_type = ITypeProvider.CONTENT_TYPE_AT_INDEX + 2,
			iterator = true,
			expected_content_type = IType.BOOL,
			category = IOperatorCategory.CONTAINER,
			concept = { IConcept.CONTAINER, IConcept.FILTER })
	@doc (
			value = "Returns a list containing only the agents of this species that make the predicate return true")
	@no_test
	public static IList where(final IScope scope, final String eachName, final ISpecies c, final IExpression<?> filter) {
		final ISpecies sp = notNull(scope, c);
		final IPopulation<?> pop = sp.getPopulation(scope);
		final IType contentType = sp.getGamlType().getContentType();
		if (pop == null) return GamaListFactory.create(contentType, 0);
		return whereArray(scope, pop.toLivingAgentsArray(), contentType, eachName, filter);
	}

	/**
	 * With max of.
	 *
	 * @param scope
	 *            the scope
	 * @param c
	 *            the c
	 * @param filter
	 *            the filter
	 * @return the object
	 */
	@operator (
			value = { "with_max_of" },
			type = ITypeProvider.CONTENT_TYPE_AT_INDEX + 2,
			iterator = true,
			category = IOperatorCategory.CONTAINER,
			concept = { IConcept.CONTAINER, IConcept.FILTER })
	@doc (
			value = "one of elements of the left-hand operand that maximizes the value of the right-hand operand",
			comment = "in the right-hand operand, the keyword each can be used to represent, in turn, each of the right-hand operand elements. ",
			usages = { @usage (
					value = "if the left-hand operand is nil, with_max_of returns the default value of the right-hand operand") },
			examples = { @example (
					value = "[1,2,3,4,5,6,7,8] with_max_of (each )",
					equals = "8"),
					@example (
							value = "graph g2 <- graph([]);",
							isTestOnly = true),
					@example (
							value = "g2 with_max_of (length(g2 out_edges_of each)  ) ",
							equals = "node4",
							test = false),
					@example (
							value = "(list(node) with_max_of (round(node(each).location.x))",
							equals = "node3",
							isExecutable = false),
					@example (
							value = "[1::2, 3::4, 5::6] with_max_of (each)",
							equals = "6") },
			see = { "where", "with_min_of" })
	@tests ({ @test ("[1,2,3,4,5,6,7,8] with_max_of (each ) = 8"),
			@test ("list<int> numbers <- [3, 1, 4, 1, 5, 9, 2, 6]; numbers with_max_of (each mod 5) = 4") })
	@validator (ComparableValidator.class)
	public static Object with_max_of(final IScope scope, final String eachName, final IContainer c,
			final IExpression<?> filter) {
		return withEach(scope, eachName, () -> extremum(scope, eachName, notNull(scope, c), filter, true));
	}

	/**
	 * With min of.
	 *
	 * @param scope
	 *            the scope
	 * @param c
	 *            the c
	 * @param filter
	 *            the filter
	 * @return the object
	 */
	@operator (
			value = { "with_min_of" },
			type = ITypeProvider.CONTENT_TYPE_AT_INDEX + 2,
			iterator = true,
			category = IOperatorCategory.CONTAINER,
			concept = { IConcept.CONTAINER, IConcept.FILTER })
	@doc (
			value = "one of elements of the left-hand operand that minimizes the value of the right-hand operand",
			comment = "in the right-hand operand, the keyword each can be used to represent, in turn, each of the right-hand operand elements. ",
			usages = { @usage (
					value = "if the left-hand operand is nil, with_max_of returns the default value of the right-hand operand") },
			examples = { @example (
					value = "[1,2,3,4,5,6,7,8] with_min_of (each )",
					equals = "1"),
					@example (
							value = "graph g2 <- graph([]);",
							isTestOnly = true),
					@example (
							value = "g2 with_min_of (length(g2 out_edges_of each)  )",
							equals = "node11",
							test = false),
					@example (
							value = "(list(node) with_min_of (round(node(each).location.x))",
							equals = "node0",
							isExecutable = false),
					@example (
							value = "[1::2, 3::4, 5::6] with_min_of (each)",
							equals = "2") },
			see = { "where", "with_max_of" })
	@tests ({ @test ("[1,2,3,4,5,6,7,8] with_min_of (each )  = 1"),
			@test ("list<int> numbers <- [3, 1, 4, 1, 5, 9, 2, 6]; numbers with_min_of (each mod 5) = 5") })
	@validator (ComparableValidator.class)
	public static Object with_min_of(final IScope scope, final String eachName, final IContainer c,
			final IExpression<?> filter) {
		return withEach(scope, eachName, () -> extremum(scope, eachName, notNull(scope, c), filter, false));
	}

	private static Object extremum(final IScope scope, final String eachName, final IContainer container,
			final IExpression<?> filter, final boolean maximum) {
		final Iterator<?> iterator = container.iterable(scope).iterator();
		if (!iterator.hasNext()) return null;
		Object best = iterator.next();
		Object bestKey = evaluateEach(scope, eachName, best, filter);
		while (iterator.hasNext()) {
			final Object candidate = iterator.next();
			final Object candidateKey = evaluateEach(scope, eachName, candidate, filter);
			final int comparison = ((Comparable) bestKey).compareTo(candidateKey);
			if (maximum ? comparison < 0 : comparison > 0) {
				best = candidate;
				bestKey = candidateKey;
			}
		}
		return best;
	}

	@operator (
			value = "reduce",
			type = ITypeProvider.CONTENT_TYPE_AT_INDEX + 2,
			iterator = true,
			category = IOperatorCategory.CONTAINER,
			concept = IConcept.CONTAINER)
	@doc (
			value = "Reduces a container sequentially in iteration order. In the body, @ is the accumulated value and each is the current element.",
			comment = "Without an initial value, the first element initializes @ and the body is evaluated from the second element. "
					+ "The result has the element type. Maps iterate over values. Nested reductions bind @ and each to the innermost reduction. "
					+ "Unlike accumulate, reduce returns a single accumulated result rather than a flat list.",
			special_cases = { "An empty container without an initial value raises an error.",
					"A singleton without an initial value returns its element without evaluating the body." },
			examples = { @example (value = "[1,2,3,4] reduce (@ + each)", equals = "10"),
					@example (value = "[10,3,2] reduce (@ - each)", equals = "5") },
			see = { "scan", "accumulate", "collect", "sum_of" })
	@tests ({ @test ("[1,2,3,4] reduce (@ + each) = 10"),
			@test ("[1,2,3,4] reduce (@ * each) = 24"),
			@test ("[10,3,2] reduce (@ - each) = 5"),
			@test ("[7] reduce (@ + each) = 7"),
			@test ("['a','b','c'] reduce (@ + ',' + each) = 'a,b,c'"),
			@test ("['a'::1,'b'::2,'c'::3] reduce (@ + each) = 6") })
	public static Object reduce(final IScope scope, final String eachName, final IContainer<?, ?> c,
			final IExpression<?> body) {
		final Iterator<?> iterator = notNull(scope, c).iterable(scope).iterator();
		if (!iterator.hasNext()) {
			throw GamaRuntimeException.error("reduce cannot reduce an empty container without an initial value", scope);
		}
		final Object initial = c.getGamlType().getContentType().cast(scope, iterator.next(), null, false);
		return fold(scope, eachName, iterator, initial, body, null);
	}

	@operator (
			value = "reduce",
			type = ITypeProvider.TYPE_AT_INDEX + 3,
			iterator = true,
			category = IOperatorCategory.CONTAINER,
			concept = IConcept.CONTAINER)
	@doc (
			value = "Reduces a container using an initial value, written container reduce (initial_value, body).",
			comment = "The initial value is evaluated once, outside the body's @ and each bindings. The body is then evaluated for every element, "
					+ "with @ as the accumulated value and each as the current element. The result has the initial value's type, "
					+ "which may differ from the element type. The body must return a compatible value. Evaluation is sequential in container iteration order.",
			special_cases = "An empty container returns the initial value unchanged, without evaluating the body.",
			examples = { @example (value = "[1,2,3] reduce (10, @ + each)", equals = "16"),
					@example (value = "[] reduce (0, @ + each)", equals = "0") },
			see = { "scan", "accumulate", "collect", "sum_of" })
	@tests ({ @test ("[1,2,3] reduce (10, @ + each) = 16"),
			@test ("[] reduce (0, @ + each) = 0"),
			@test ("[10,3,2] reduce (0, @ - each) = -15"),
			@test ("['a','bb','ccc'] reduce (0, @ + length(each)) = 6"),
			@test ("reduce([1,2,3], 10, @ + each) = 16"),
			@test ("[[1,2],[3,4]] reduce (0, @ + (each reduce (@ + each))) = 10") })
	public static Object reduce(final IScope scope, final String eachName, final IContainer<?, ?> c,
			final Object initial, final IExpression<?> body) {
		return fold(scope, eachName, notNull(scope, c).iterable(scope).iterator(), initial, body, null);
	}

	@operator (
			value = "scan",
			content_type = ITypeProvider.CONTENT_TYPE_AT_INDEX + 2,
			iterator = true,
			category = IOperatorCategory.CONTAINER,
			concept = IConcept.CONTAINER)
	@doc (
			value = "Returns a list of the successive accumulated values, evaluated sequentially in container iteration order. "
					+ "In the body, @ is the accumulated value and each is the current element.",
			comment = "Without an initial value, the first element initializes @ and is the first result. "
					+ "The body is evaluated from the second element. The result is a list of the element type. "
					+ "Maps iterate over values. Nested scans and reductions use the innermost @ and each bindings. "
					+ "Results retain accumulated values without deep copying them.",
			special_cases = { "An empty container returns an empty list.",
					"A singleton returns a one-element list without evaluating the body." },
			examples = { @example (value = "[1,2,3,4] scan (@ + each)", equals = "[1,3,6,10]"),
					@example (value = "[10,3,2] scan (@ - each)", equals = "[10,7,5]") },
			see = { "reduce", "accumulate", "collect" })
	@tests ({ @test ("[1,2,3,4] scan (@ + each) = [1,3,6,10]"),
			@test ("[1,2,3,4] scan (@ * each) = [1,2,6,24]"),
			@test ("[10,3,2] scan (@ - each) = [10,7,5]"),
			@test ("[7] scan (@ + each) = [7]"),
			@test ("['a','b','c'] scan (@ + each) = ['a','ab','abc']") })
	public static IList<Object> scan(final IScope scope, final String eachName, final IContainer<?, ?> c,
			final IExpression<?> body) {
		final Iterator<?> iterator = notNull(scope, c).iterable(scope).iterator();
		final IType<?> type = c.getGamlType().getContentType();
		final IList<Object> results = GamaListFactory.create(type);
		if (iterator.hasNext()) {
			final Object initial = type.cast(scope, iterator.next(), null, false);
			results.add(initial);
			fold(scope, eachName, iterator, initial, body, results);
		}
		return results;
	}

	@operator (
			value = "scan",
			content_type = ITypeProvider.TYPE_AT_INDEX + 3,
			iterator = true,
			category = IOperatorCategory.CONTAINER,
			concept = IConcept.CONTAINER)
	@doc (
			value = "Returns a list containing the initial value followed by every successive accumulated value, "
					+ "written container scan (initial_value, body).",
			comment = "The initial value is evaluated once, outside the body's @ and each bindings. "
					+ "The body is then evaluated for every element, with @ as the accumulated value and each as the current element. "
					+ "The result is a list of the initial value's type, which may differ from the element type. "
					+ "The body must return a compatible value. Evaluation is sequential in container iteration order. "
					+ "An input of length n produces n + 1 results. Results retain accumulated values without deep copying them.",
			special_cases = "An empty container returns a one-element list containing the initial value, without evaluating the body.",
			examples = { @example (value = "[1,2,3,4] scan (0, @ + each)", equals = "[0,1,3,6,10]"),
					@example (value = "[] scan (0, @ + each)", equals = "[0]"),
					@example (value = "['a','bb','ccc'] scan (0, @ + length(each))", equals = "[0,1,3,6]") },
			see = { "reduce", "accumulate", "collect" })
	@tests ({ @test ("[1,2,3,4] scan (0, @ + each) = [0,1,3,6,10]"),
			@test ("[] scan (0, @ + each) = [0]"),
			@test ("['a','bb','ccc'] scan (0, @ + length(each)) = [0,1,3,6]"),
			@test ("scan([1,2,3], 10, @ + each) = [10,11,13,16]") })
	public static IList<Object> scan(final IScope scope, final String eachName, final IContainer<?, ?> c,
			final IExpression<?> initial, final IExpression<?> body) {
		final Object seed = initial.value(scope);
		final Iterator<?> iterator = notNull(scope, c).iterable(scope).iterator();
		final IList<Object> results = GamaListFactory.create(initial.getGamlType());
		results.add(seed);
		fold(scope, eachName, iterator, seed, body, results);
		return results;
	}

	private static Object fold(final IScope scope, final String eachName, final Iterator<?> iterator,
			final Object initial, final IExpression<?> body, final IList<Object> results) {
		final Object previousEach = scope.getEach(eachName);
		final Object previousAccumulator = scope.getEach("@");
		Object accumulator = initial;
		try {
			while (iterator.hasNext()) {
				scope.setEach(eachName, iterator.next());
				scope.setEach("@", accumulator);
				accumulator = body.value(scope);
				if (results != null) { results.add(accumulator); }
			}
			return accumulator;
		} finally {
			scope.setEach("@", previousAccumulator);
			scope.setEach(eachName, previousEach);
		}
	}

	/**
	 * Accumulate.
	 *
	 * @param scope
	 *            the scope
	 * @param c
	 *            the c
	 * @param filter
	 *            the filter
	 * @return the i list
	 */
	@operator (
			value = { "accumulate" },
			content_type = ITypeProvider.THIRD_CONTENT_TYPE_OR_TYPE,
			iterator = true,
			category = IOperatorCategory.CONTAINER,
			concept = { IConcept.CONTAINER })
	@doc (
			value = "returns a new flat list, in which each element is the evaluation of the right-hand operand. If this evaluation returns a list, the elements of this result are added directly to the list returned",
			comment = "accumulate is dedicated to the application of a same computation on each element of a container (and returns a list). "
					+ "In the right-hand operand, the keyword each can be used to represent, in turn, each of the left-hand operand elements. ",
			examples = { @example (
					value = "[a1,a2,a3] accumulate (each neighbors_at 10)",
					equals = "a flat list of all the neighbors of these three agents",
					isExecutable = false),
					@example (
							value = "[1,2,4] accumulate ([2,4])",
							returnType = "list<int>",
							equals = "[2,4,2,4,2,4]"),
					@example (
							value = "[1,2,4] accumulate (each * 2)",
							returnType = "list<int>",
							equals = "[2,4,8]") },
			see = { "collect" })
	@tests ({ @test ("[1,2,4] accumulate ([2,4]) = [2,4,2,4,2,4]"),
			@test ("list<int> l1 <- [1, 2, 3]; list<int> accumulated <- l1 accumulate ([each, each * 2]); accumulated = [1, 2, 2, 4, 3, 6]") })
	public static IList accumulate(final IScope scope, final String eachName, final IContainer c,
			final IExpression<?> filter) {
		final IContainer src = notNull(scope, c);
		final IType type = filter.getGamlType();
		final IType resultingContentsType = type.isContainer() ? type.getContentType() : type;
		final Object previous = scope.getEach(eachName);
		try {
			final IShape[] agents = livingAgentsIfPopulation(scope, src);
			if (agents != null) {
				final IList result = GamaListFactory.create(resultingContentsType, agents.length);
				for (final IShape elem : agents) {
					scope.setEach(eachName, elem);
					final Object val = filter.value(scope);
					if (val instanceof IList<?> sub) {
						result.addAll(sub);
					} else {
						result.add(val);
					}
				}
				return result;
			}
			if (src instanceof List<?> list && list instanceof RandomAccess) {
				final int n = list.size();
				final IList result = GamaListFactory.create(resultingContentsType, n);
				for (int i = 0; i < n; i++) {
					scope.setEach(eachName, list.get(i));
					final Object val = filter.value(scope);
					if (val instanceof IList<?> sub) {
						result.addAll(sub);
					} else {
						result.add(val);
					}
				}
				return result;
			}
			final IList result = GamaListFactory.create(resultingContentsType);
			for (final Object elem : src.iterable(scope)) {
				scope.setEach(eachName, elem);
				final Object val = filter.value(scope);
				if (val instanceof IList<?> sub) {
					result.addAll(sub);
				} else {
					result.add(val);
				}
			}
			return result;
		} finally {
			scope.setEach(eachName, previous);
		}
	}

	/**
	 * Collect.
	 *
	 * @param scope
	 *            the scope
	 * @param eachName
	 *            the each name
	 * @param f
	 *            the f
	 * @param filter
	 *            the filter
	 * @return the gama field
	 */
	@operator (
			value = { "collect" },
			content_type = ITypeProvider.TYPE_AT_INDEX + 3,
			iterator = true,
			category = IOperatorCategory.CONTAINER,
			concept = { IConcept.MATRIX })
	@doc (
			value = "When applied to a field, collect returns a field of the same size if the right expression returns float values, in which each element is the evaluation of the right-hand operand on the corresponding element in the left-hand operand")
	@tests ({ @test ("field([1,2,4],[1,3,4]) collect (x: x *2) = field([2,4,8],[2,6,8])"),
			@test ("matrix<rgb> img_matrix <- matrix<rgb>([ [#red, #blue], [#green, #yellow] ]); list<rgb> as_list <- list<rgb>(img_matrix collect (each.darker)); as_list[0] != #red"),
			@test ("map<string, int> m1 <- [\"a\"::1, \"b\"::2, \"c\"::3, \"d\"::4]; list<int> l1 <- m1 collect (each * 10); l1 = [10, 20, 30, 40]") })
	public static IMatrix collect(final IScope scope, final String eachName, final IField f, final IExpression<?> filter) {
		return collect(scope, eachName, (IMatrix) f, filter);
	}

	/**
	 * Collect.
	 *
	 * @param scope
	 *            the scope
	 * @param c
	 *            the c
	 * @param filter
	 *            the filter
	 * @return the i list
	 */
	@operator (
			value = { "collect" },
			content_type = ITypeProvider.TYPE_AT_INDEX + 3,
			iterator = true,
			category = IOperatorCategory.CONTAINER,
			concept = { IConcept.MATRIX })
	@doc (
			value = "When applied to a matrix, collect returns a matrix of the same size, in which each element is the evaluation of the right-hand operand on the corresponding element in the left-hand operand")
	@test ("matrix([1,2,4],[1,3,4]) collect (x: x *2) = matrix([2,4,8],[2,6,8])")
	public static IMatrix collect(final IScope scope, final String eachName, final IMatrix c,
			final IExpression<?> filter) {
		int cols = c.getCols(scope);
		int rows = c.getRows(scope);
		int type = filter.getGamlType().id();
		IMatrix result = switch (type) {
			case IType.FLOAT -> c.getGamlType() == Types.FIELD
					? GamaMatrixFactory.createFieldWithSize(scope, cols, rows)
					: GamaMatrixFactory.createFloatMatrix(cols, rows);
			case IType.INT -> GamaMatrixFactory.createIntMatrix(cols, rows);
			default -> GamaMatrixFactory.create(cols, rows, filter.getGamlType());
		};

		final Object previousEach = scope.getEach(eachName);
		try {
			for (int x = 0; x < cols; x++) {
				for (int y = 0; y < rows; y++) {
					scope.setEach(eachName, c.get(scope, x, y));
					result.set(scope, x, y, filter.value(scope));
				}
			}
		} finally {
			scope.setEach(eachName, previousEach);
		}
		return result;
	}

	/**
	 * Collect.
	 *
	 * @param scope
	 *            the scope
	 * @param eachName
	 *            the each name
	 * @param source
	 *            the container expression
	 * @param filter
	 *            the filter
	 * @return the i list
	 */
	@operator (
			value = { "collect" },
			type = ITypeProvider.SPECIES_COLLECT_TYPE,
			content_type = ITypeProvider.TYPE_AT_INDEX + 3,
			iterator = true,
			category = IOperatorCategory.CONTAINER,
			concept = { IConcept.CONTAINER })
	@doc (
			value = "Evaluates the right-hand expression for each element. Returns a list for ordinary containers and species, "
					+ "and a spatial matrix for a statically known grid species.",
			comment = "collect is similar to accumulate except that accumulate always produces flat lists if the right-hand operand returns a list."
					+ " The result content type is inferred from the expression, including container-valued expressions. "
					+ "For a statically known ordinary species, species[attribute] is shorthand for species collect each.attribute, "
					+ "and species[attribute] <- values; assigns a compatible list with one element per current agent in population order. "
					+ "For a grid species, each is a cell agent, and result[col, row] corresponds to cell coordinates grid_x and grid_y. "
					+ "Evaluation follows row-major order. Missing cells retain the content type's default value. "
					+ "Direct accesses such as cell collect each.road use optimized attribute extraction. "
					+ "Float attribute snapshots are internally fields: field(cell[road]) reuses the snapshot without copying. "
					+ "The equivalent cell[road] syntax also supports writes: cell[road] <- values; attribute names and matrix content types are checked at compile time. "
					+ "Other expressions are evaluated once per existing cell. The result is a snapshot, not a live view. "
					+ "Use list(cell) collect each.road for a flat list, or list(cell collect each.road) to flatten the matrix. "
					+ "Lists of cells, filtered grids and species without a statically known grid type still produce lists.",
			usages = { @usage ("if the left-hand operand is nil, collect throws an error") },
			examples = { @example (
					value = "[1,2,4] collect (each *2)",
					equals = "[2,4,8]"),
					@example (
							value = "[1,2,4] collect ([2,4])",
							equals = "[[2,4],[2,4],[2,4]]"),
					@example (
							value = "[1::2, 3::4, 5::6] collect (each + 2)",
							equals = "[4,6,8]"),
					@example (
							value = "(list(node) collect (node(each).location.x * 2)",
							equals = "the list of nodes with their x multiplied by 2",
							isExecutable = false) },
			see = { "accumulate" })
	@test ("[1,2,4] collect (each *2) = [2,4,8]")
	@test ("[1,2,4] collect ([2,4]) = [[2,4],[2,4],[2,4]]")
	@test ("[1,2,3] collect (i: i+1) = [2,3,4]")
	@test ("[1,2] collect (i: ([1,2,3] collect (j: i+j))) = [[2,3,4],[3,4,5]]")
	@validator (CollectValidator.class)
	public static Object collectExpression(final IScope scope, final String eachName, final IExpression<?> source,
			final IExpression<?> filter) {
		final Object container = source.value(scope);
		if (container == null) throw GamaRuntimeException.error("collect cannot collect a nil container", scope);
		if (source.getGamlType().isGridSpecies()) {
			if (!(container instanceof ISpecies species) || !(species.getPopulation(scope) instanceof IPopulation.Grid grid))
				throw GamaRuntimeException.error("collect expects an initialized grid population", scope);
			return collectGrid(scope, eachName, grid, filter);
		}
		if (!(container instanceof IContainer c))
			throw GamaRuntimeException.error("collect expects a container", scope);
		return collect(scope, eachName, c, filter);
	}

	public static class CollectValidator implements IOperatorValidator {
		@Override
		public boolean validate(final IDescription context, final EObject source, final IExpression<?>... arguments) {
			if (arguments[1].getGamlType().isContainer()) return true;
			context.error("collect expects a container", IGamlIssue.WRONG_TYPE, source);
			return false;
		}
	}

	private static IMatrix collectGrid(final IScope scope, final String eachName, final IPopulation.Grid population,
			final IExpression<?> expression) {
		final IGrid grid = population.getGrid();
		final int cols = grid.getCols(scope);
		final int rows = grid.getRows(scope);
		final IVarExpression<?> attribute = expression instanceof IVarExpression.Agent<?> var
				&& var.getOwner() instanceof IVarExpression<?> owner
				&& owner.isEach() && eachName.equals(owner.getName()) ? var : null;
		if (attribute != null)
			return SpeciesAttributeValues.read(scope, population, attribute.getVar().literalValue(), expression.getGamlType());
		final IMatrix result = GamaMatrixFactory.create(cols, rows, expression.getGamlType());
		final Object previousEach = scope.getEach(eachName);
		try {
			for (int row = 0; row < rows; row++) {
				for (int col = 0; col < cols; col++) {
					final IShape shape = grid.get(scope, col, row);
					final IAgent cell = shape == null ? null : shape.getAgent();
					if (cell == null) {
						result.set(scope, col, row, expression.getGamlType().createDefaultValue(scope));
						continue;
					}
					scope.setEach(eachName, cell);
					result.set(scope, col, row, expression.value(scope));
				}
			}
		} finally {
			scope.setEach(eachName, previousEach);
		}
		return result;
	}

	public static IList collect(final IScope scope, final String eachName, final IContainer c,
			final IExpression<?> filter) {
		final IContainer src = notNull(scope, c);
		final IType outType = filter.getGamlType();
		final Object previous = scope.getEach(eachName);
		try {
			final IShape[] agents = livingAgentsIfPopulation(scope, src);
			if (agents != null) {
				final IList result = GamaListFactory.create(outType, agents.length);
				for (final IShape value : agents) {
					scope.setEach(eachName, value);
					result.add(filter.value(scope));
				}
				return result;
			}
			if (src instanceof List<?> list && list instanceof RandomAccess) {
				final int n = list.size();
				final IList result = GamaListFactory.create(outType, n);
				for (int i = 0; i < n; i++) {
					scope.setEach(eachName, list.get(i));
					result.add(filter.value(scope));
				}
				return result;
			}
			final Iterable<?> it = src.iterable(scope);
			final int size = it instanceof java.util.Collection<?> col ? col.size() : src.length(scope);
			final IList result = GamaListFactory.create(outType, size);
			for (final Object value : it) {
				scope.setEach(eachName, value);
				result.add(filter.value(scope));
			}
			return result;
		} finally {
			scope.setEach(eachName, previous);
		}
	}

	/**
	 * Interleave.
	 *
	 * @param scope
	 *            the scope
	 * @param cc
	 *            the cc
	 * @return the i list
	 */
	@operator (
			value = { "interleave" },
			content_type = ITypeProvider.FIRST_ELEMENT_CONTENT_TYPE,
			category = IOperatorCategory.CONTAINER,
			concept = { IConcept.CONTAINER })
	@doc (
			value = "Returns a new list containing the interleaved elements of the containers contained in the operand",
			comment = "the operand should be a list of lists of elements. The result is a list of elements. ",
			examples = { @example (
					value = "interleave([1,2,4,3,5,7,6,8])",
					equals = "[1,2,4,3,5,7,6,8]"),
					@example (
							value = "interleave([['e11','e12','e13'],['e21','e22','e23'],['e31','e32','e33']])",
							equals = "['e11','e21','e31','e12','e22','e32','e13','e23','e33']") })
	@tests ({ @test ("interleave([[1, 2], [10, 20]]) = [1, 10, 2, 20]"),
			@test ("list<int> l1 <- [1, 2, 3]; list<int> l2 <- [4, 5, 6]; list<int> interleaved <- interleave([l1, l2]); interleaved = [1, 4, 2, 5, 3, 6]") })
	public static IList interleave(final IScope scope, final IContainer cc) {
		final Iterable iterable = notNull(scope, cc).iterable(scope);
		IType type = cc.getGamlType().getContentType();
		if (type.isContainer()) { type = type.getContentType(); }
		final Iterator it = new InterleavingIterator(scope, Iterables.toArray(iterable, Object.class));
		return GamaListFactory.create(scope, type, it);
	}

	/**
	 * Enumerate.
	 *
	 * @param <T>
	 *            the generic type
	 * @param scope
	 *            the scope
	 * @param cont
	 *            the cont
	 * @return the i list
	 */
	@operator (
			value = "enumerate",
			content_type = IType.PAIR)
	@doc (
			value = "Returns a list of pairs in which the keys are indices the original container and the value is the object found at the index in the original container.",
			examples = { @example (
					value = "enumerate(['a','b','c'])",
					equals = "list(0::'a', 1::'b', 2::'c')") })
	@tests ({ @test ("list<pair<int, string>> numbered <- enumerate([\"a\", \"b\"]); numbered[0] = (0::\"a\")"),
			@test ("list<pair<int, string>> numbered2 <- enumerate([\"a\", \"b\"]); numbered2[1] = (1::\"b\")") })
	public static <T> IList<IPair<Integer, T>> enumerate(final IScope scope, final IContainer<?, T> cont) {
		IList<IPair<Integer, T>> ret = GamaListFactory.create(Types.PAIR);
		int i = 0;
		if (cont == null) return ret;
		for (T obj : cont.iterable(scope)) {
			ret.add(GamaPairFactory.createWith(i, obj));
			i++;
		}
		return ret;
	}

	/**
	 * Count.
	 *
	 * @param scope
	 *            the scope
	 * @param original
	 *            the original
	 * @param filter
	 *            the filter
	 * @return the integer
	 */
	@operator (
			value = { "count" },
			iterator = true,
			expected_content_type = IType.BOOL,
			category = IOperatorCategory.CONTAINER,
			concept = { IConcept.CONTAINER })
	@doc (
			value = "returns an int, equal to the number of elements of the left-hand operand that make the right-hand operand evaluate to true.",
			comment = "in the right-hand operand, the keyword each can be used to represent, in turn, each of the elements.",
			usages = { @usage ("if the left-hand operand is nil, count throws an error") },
			examples = { @example (
					value = "[1,2,3,4,5,6,7,8] count (each > 3)",
					equals = "5"),
					@example (
							value = "// Number of nodes of graph g2 without any out edge"),
					@example (
							value = "graph g2 <- graph([]);"),
					@example (
							value = "g2 count (length(g2 out_edges_of each) = 0  ) ",
							equals = "the total number of out edges",
							test = false),
					@example (
							value = "// Number of agents node with x > 32"),
					@example (
							value = "int n <- (list(node) count (round(node(each).location.x) > 32);",
							isExecutable = false),
					@example (
							value = "[1::2, 3::4, 5::6] count (each > 4)",
							equals = "1") },
			see = { "group_by" })
	public static Integer count(final IScope scope, final String eachName, final IContainer original,
			final IExpression<?> filter) {
		final IContainer src = notNull(scope, original);
		final Object previous = scope.getEach(eachName);
		try {
			int result = 0;
			final IShape[] agents = livingAgentsIfPopulation(scope, src);
			if (agents != null) {
				for (final IShape value : agents) {
					scope.setEach(eachName, value);
					if (evalBool(scope, filter)) { result++; }
				}
			} else if (src instanceof List<?> list && list instanceof RandomAccess) {
				for (int i = 0, n = list.size(); i < n; i++) {
					scope.setEach(eachName, list.get(i));
					if (evalBool(scope, filter)) { result++; }
				}
			} else {
				for (final Object value : src.iterable(scope)) {
					scope.setEach(eachName, value);
					if (evalBool(scope, filter)) { result++; }
				}
			}
			return result;
		} finally {
			scope.setEach(eachName, previous);
		}
	}

	/**
	 * One matches.
	 *
	 * @param scope
	 *            the scope
	 * @param original
	 *            the original
	 * @param filter
	 *            the filter
	 * @return the boolean
	 */
	@operator (
			value = { "one_matches", "one_verifies" },
			iterator = true,
			expected_content_type = IType.BOOL,
			category = IOperatorCategory.CONTAINER,
			concept = { IConcept.CONTAINER })
	@doc (
			value = "Returns true if at least one of the elements of the left-hand operand make the right-hand operand evaluate to true.  Returns false if the left-hand operand is empty. 'c one_matches each.property' is strictly equivalent to '(c count each.property) > 0' but faster in most cases (as it is a shortcircuited operator) ",
			comment = "in the right-hand operand, the keyword each can be used to represent, in turn, each of the elements.",
			usages = { @usage ("if the left-hand operand is nil, one_matches throws an error") },
			examples = { @example (
					value = "[1,2,3,4,5,6,7,8] one_matches (each > 3)",
					equals = "true"),
					@example (
							value = "[1::2, 3::4, 5::6] one_matches (each > 4)",
							equals = "true") },
			see = { "none_matches", "all_match", "count" })
	@tests ({ @test ("list<int> numbers <- [3, 1, 4, 1, 5, 9, 2, 6]; numbers one_matches (each = 9)"),
			@test ("list<int> numbers2 <- [3, 1, 4, 1, 5, 9, 2, 6]; not (numbers2 one_matches (each = 7))"),
			@test ("list<int> numbers3 <- [3, 1, 4, 1, 5, 9, 2, 6]; numbers3 one_verifies (each = 9)"),
			@test ("list<int> nothing <- []; not (nothing one_matches (each > 0))") })
	public static Boolean one_matches(final IScope scope, final String eachName, final IContainer original,
			final IExpression<?> filter) {
		final IContainer src = notNull(scope, original);
		final Object previous = scope.getEach(eachName);
		try {
			final IShape[] agents = livingAgentsIfPopulation(scope, src);
			if (agents != null) {
				for (final IShape value : agents) {
					scope.setEach(eachName, value);
					if (evalBool(scope, filter)) return Boolean.TRUE;
				}
				return Boolean.FALSE;
			}
			if (src instanceof List<?> list && list instanceof RandomAccess) {
				for (int i = 0, n = list.size(); i < n; i++) {
					scope.setEach(eachName, list.get(i));
					if (evalBool(scope, filter)) return Boolean.TRUE;
				}
				return Boolean.FALSE;
			}
			for (final Object value : src.iterable(scope)) {
				scope.setEach(eachName, value);
				if (evalBool(scope, filter)) return Boolean.TRUE;
			}
			return Boolean.FALSE;
		} finally {
			scope.setEach(eachName, previous);
		}
	}

	/**
	 * None matches.
	 *
	 * @param scope
	 *            the scope
	 * @param original
	 *            the original
	 * @param filter
	 *            the filter
	 * @return the boolean
	 */
	@operator (
			value = { "none_matches", "none_verifies" },
			iterator = true,
			expected_content_type = IType.BOOL,
			category = IOperatorCategory.CONTAINER,
			concept = { IConcept.CONTAINER })
	@doc (
			value = "Returns true if none of the elements of the left-hand operand make the right-hand operand evaluate to true. 'c none_matches each.property' is strictly equivalent to '(c count each.property) = 0'",
			comment = "In the right-hand operand, the keyword each can be used to represent, in turn, each of the elements.",
			usages = { @usage ("If the left-hand operand is nil, none_matches throws an error."),
					@usage ("If the left-hand operand is empty, none_matches returns true.") },
			examples = { @example (
					value = "[1,2,3,4,5,6,7,8] none_matches (each > 3)",
					equals = "false"),
					@example (
							value = "[1::2, 3::4, 5::6] none_matches (each > 4)",
							equals = "false") },
			see = { "one_matches", "all_match", "count" })
	@tests ({ @test ("list<int> numbers <- [3, 1, 4, 1, 5, 9, 2, 6]; numbers none_matches (each > 10)"),
			@test ("list<int> numbers2 <- [3, 1, 4, 1, 5, 9, 2, 6]; not (numbers2 none_matches (each > 8))"),
			@test ("list<int> numbers3 <- [3, 1, 4, 1, 5, 9, 2, 6]; numbers3 none_verifies (each > 10)"),
			@test ("list<int> nothing <- []; nothing none_matches (each > 0)"),
			@test ("list<int> numbers4 <- [1, 2, 3, 4, 5]; bool none_neg <- numbers4 none_matches (each < 0); none_neg = true") })
	public static Boolean none_matches(final IScope scope, final String eachName, final IContainer original,
			final IExpression<?> filter) {
		final IContainer src = notNull(scope, original);
		final Object previous = scope.getEach(eachName);
		try {
			final IShape[] agents = livingAgentsIfPopulation(scope, src);
			if (agents != null) {
				for (final IShape value : agents) {
					scope.setEach(eachName, value);
					if (evalBool(scope, filter)) return Boolean.FALSE;
				}
				return Boolean.TRUE;
			}
			if (src instanceof List<?> list && list instanceof RandomAccess) {
				for (int i = 0, n = list.size(); i < n; i++) {
					scope.setEach(eachName, list.get(i));
					if (evalBool(scope, filter)) return Boolean.FALSE;
				}
				return Boolean.TRUE;
			}
			for (final Object value : src.iterable(scope)) {
				scope.setEach(eachName, value);
				if (evalBool(scope, filter)) return Boolean.FALSE;
			}
			return Boolean.TRUE;
		} finally {
			scope.setEach(eachName, previous);
		}
	}

	/**
	 * All match.
	 *
	 * @param scope
	 *            the scope
	 * @param original
	 *            the original
	 * @param filter
	 *            the filter
	 * @return the boolean
	 */
	@operator (
			value = { "all_match", "all_verify" },
			iterator = true,
			expected_content_type = IType.BOOL,
			category = IOperatorCategory.CONTAINER,
			concept = { IConcept.CONTAINER })
	@doc (
			value = "Returns true if all the elements of the left-hand operand make the right-hand operand evaluate to true. Returns true if the left-hand operand is empty. 'c all_match each.property' is strictly equivalent to '(c count each.property)  = length(c)' but faster in most cases (as it is a shortcircuited operator)",
			comment = "in the right-hand operand, the keyword each can be used to represent, in turn, each of the elements.",
			usages = { @usage ("if the left-hand operand is nil, all_match throws an error"),
					@usage ("if the left-hand operand is empty, all_match returns true") },
			examples = { @example (
					value = "[1,2,3,4,5,6,7,8] all_match (each > 3)",
					equals = "false"),
					@example (
							value = "[1::2, 3::4, 5::6] all_match (each > 4)",
							equals = "false") },
			see = { "none_matches", "one_matches", "count" })
	@tests ({ @test ("list<int> numbers <- [3, 1, 4, 1, 5, 9, 2, 6]; numbers all_match (each > 0)"),
			@test ("list<int> numbers2 <- [3, 1, 4, 1, 5, 9, 2, 6]; not (numbers2 all_match (each > 1))"),
			// the '_verify' family are synonyms
			@test ("list<int> numbers3 <- [3, 1, 4, 1, 5, 9, 2, 6]; numbers3 all_verify (each > 0)"),
			@test ("list<int> nothing <- []; nothing all_match (each > 0)"),
			@test ("list<int> numbers4 <- [1, 2, 3, 4, 5]; bool all_pos <- numbers4 all_match (each > 0); all_pos = true"),
			@test ("list<int> numbers5 <- [1, 2, 3, 4, 5]; bool all_large <- numbers5 all_match (each > 3); all_large = false") })
	public static Boolean all_match(final IScope scope, final String eachName, final IContainer original,
			final IExpression<?> filter) {
		final IContainer src = notNull(scope, original);
		final Object previous = scope.getEach(eachName);
		try {
			final IShape[] agents = livingAgentsIfPopulation(scope, src);
			if (agents != null) {
				for (final IShape value : agents) {
					scope.setEach(eachName, value);
					if (!evalBool(scope, filter)) return Boolean.FALSE;
				}
				return Boolean.TRUE;
			}
			if (src instanceof List<?> list && list instanceof RandomAccess) {
				for (int i = 0, n = list.size(); i < n; i++) {
					scope.setEach(eachName, list.get(i));
					if (!evalBool(scope, filter)) return Boolean.FALSE;
				}
				return Boolean.TRUE;
			}
			for (final Object value : src.iterable(scope)) {
				scope.setEach(eachName, value);
				if (!evalBool(scope, filter)) return Boolean.FALSE;
			}
			return Boolean.TRUE;
		} finally {
			scope.setEach(eachName, previous);
		}
	}

	/**
	 * Index by.
	 *
	 * @param scope
	 *            the scope
	 * @param original
	 *            the original
	 * @param keyProvider
	 *            the key provider
	 * @return the i map
	 */
	@operator (
			value = { "index_by" },
			iterator = true,
			content_type = ITypeProvider.CONTENT_TYPE_AT_INDEX + 2,
			index_type = ITypeProvider.TYPE_AT_INDEX + 3,
			category = IOperatorCategory.CONTAINER,
			concept = { IConcept.CONTAINER })
	@doc (
			value = "produces a new map from the evaluation of the right-hand operand for each element of the left-hand operand",
			usages = {
					@usage ("if the left-hand operand is nil, index_by throws an error. If the operation results in duplicate keys, only the first value corresponding to the key is kept") },
			examples = { @example (
					value = "[1,2,3,4,5,6,7,8] index_by (each - 1)",
					equals = "[0::1, 1::2, 2::3, 3::4, 4::5, 5::6, 6::7, 7::8]") },
			see = {})
	@tests ({
			@test ("list<int> numbers <- [3, 1, 4, 1, 5, 9, 2, 6]; map<int, int> by_double <- numbers index_by (each * 2); by_double[18] = 9"),
			@test ("list<int> numbers2 <- [3, 1, 4, 1, 5, 9, 2, 6]; map<int, int> by_double2 <- numbers2 index_by (each * 2); by_double2[2] = 1"),
			@test ("list<int> numbers3 <- [3, 1, 4, 1, 5, 9, 2, 6]; map<int, int> by_double3 <- numbers3 index_by (each * 2); length(by_double3) = 7") })
	public static IMap index_by(final IScope scope, final String eachName, final IContainer original,
			final IExpression<?> keyProvider) {
		final IContainer src = notNull(scope, original);
		final IType keyType = keyProvider.getGamlType();
		final IType contentsType = src.getGamlType().getContentType();
		final Object previous = scope.getEach(eachName);
		try {
			final IShape[] agents = livingAgentsIfPopulation(scope, src);
			if (agents != null) {
				final IMap result = GamaMapFactory.create(keyType, contentsType, agents.length);
				for (final IShape each : agents) {
					scope.setEach(eachName, each);
					result.put(keyProvider.value(scope), each);
				}
				return result;
			}
			if (src instanceof List<?> list && list instanceof RandomAccess) {
				final int n = list.size();
				final IMap result = GamaMapFactory.create(keyType, contentsType, n);
				for (int i = 0; i < n; i++) {
					final Object each = list.get(i);
					scope.setEach(eachName, each);
					result.put(keyProvider.value(scope), each);
				}
				return result;
			}
			final IMap result = GamaMapFactory.create(keyType, contentsType, Math.max(10, src.length(scope)));
			for (final Object each : src.iterable(scope)) {
				scope.setEach(eachName, each);
				result.put(keyProvider.value(scope), each);
			}
			return result;
		} finally {
			scope.setEach(eachName, previous);
		}
	}

	/**
	 * As map.
	 *
	 * @param scope
	 *            the scope
	 * @param original
	 *            the original
	 * @param filter
	 *            the filter
	 * @return the i map
	 */
	@operator (
			value = { "as_map" },
			iterator = true,
			content_type = ITypeProvider.CONTENT_TYPE_AT_INDEX + 3,
			index_type = ITypeProvider.KEY_TYPE_AT_INDEX + 3,
			expected_content_type = IType.PAIR,
			category = IOperatorCategory.MAP,
			concept = { IConcept.CONTAINER, IConcept.MAP })
	@doc (
			value = "produces a new map from the evaluation of the right-hand operand for each element of the left-hand operand",
			comment = "the right-hand operand should be a pair",
			usages = { @usage ("if the left-hand operand is nil, as_map throws an error.") },
			examples = { @example (
					value = "[1,2,3,4,5,6,7,8] as_map (each::(each * 2))",
					returnType = "map<int,int>",
					equals = "[1::2, 2::4, 3::6, 4::8, 5::10, 6::12, 7::14, 8::16]"),
					@example (
							value = "[1::2,3::4,5::6] as_map (each::(each * 2))",
							returnType = "map<int,int>",
							equals = "[2::4, 4::8, 6::12] ") },
			see = {})
	@tests ({
			@test ("list<int> numbers <- [3, 1, 4, 1, 5, 9, 2, 6]; map<int, int> doubles <- numbers as_map (each::each * 2); doubles[9] = 18"),
			@test ("list<int> numbers2 <- [3, 1, 4, 1, 5, 9, 2, 6]; map<int, int> doubles2 <- numbers2 as_map (each::each * 2); doubles2[3] = 6") })
	public static IMap as_map(final IScope scope, final String eachName, final IContainer original,
			final IExpression<?> filter) {
		if (!(filter instanceof IOperator<?> pair) || !"::".equals(pair.getName()))
			throw GamaRuntimeException.error("'as_map' expects a pair as second argument", scope);
		final IContainer src = notNull(scope, original);
		final IExpression<?> key = pair.arg(0);
		final IExpression<?> value = pair.arg(1);
		final IType keyType = key.getGamlType();
		final IType valType = value.getGamlType();
		final Object previous = scope.getEach(eachName);
		try {
			final IShape[] agents = livingAgentsIfPopulation(scope, src);
			if (agents != null) {
				final IMap result = GamaMapFactory.create(keyType, valType, agents.length);
				for (final IShape each : agents) {
					scope.setEach(eachName, each);
					result.put(key.value(scope), value.value(scope));
				}
				return result;
			}
			if (src instanceof List<?> list && list instanceof RandomAccess) {
				final int n = list.size();
				final IMap result = GamaMapFactory.create(keyType, valType, n);
				for (int i = 0; i < n; i++) {
					scope.setEach(eachName, list.get(i));
					result.put(key.value(scope), value.value(scope));
				}
				return result;
			}
			final IMap result = GamaMapFactory.create(keyType, valType, Math.max(10, src.length(scope)));
			for (final Object each : src.iterable(scope)) {
				scope.setEach(eachName, each);
				result.put(key.value(scope), value.value(scope));
			}
			return result;
		} finally {
			scope.setEach(eachName, previous);
		}
	}

	/**
	 * Creates the map.
	 *
	 * @param scope
	 *            the scope
	 * @param keys
	 *            the keys
	 * @param values
	 *            the values
	 * @return the i map
	 */
	@operator (
			value = { "create_map" },
			content_type = ITypeProvider.CONTENT_TYPE_AT_INDEX + 2,
			index_type = ITypeProvider.CONTENT_TYPE_AT_INDEX + 1,
			category = IOperatorCategory.MAP,
			expected_content_type = ITypeProvider.BOTH,
			concept = { IConcept.CONTAINER, IConcept.MAP })
	@doc (
			value = "returns a new map using the left operand as keys for the right operand",
			usages = { @usage ("if the left operand contains duplicates, create_map throws an error."),
					@usage ("if both operands have different lengths, choose the minimum length between the two operands"
							+ "for the size of the map") },
			examples = { @example (
					value = "create_map([0,1,2],['a','b','c'])",
					returnType = "map<int,string>",
					equals = "[0::'a',1::'b',2::'c']"),
					@example (
							value = "create_map([0,1],[0.1,0.2,0.3])",
							returnType = "map<int,float>",
							equals = "[0::0.1,1::0.2]"),
					@example (
							value = "create_map(['a','b','c','d'],[1.0,2.0,3.0])",
							returnType = "map<string,float>",
							equals = "['a'::1.0,'b'::2.0,'c'::3.0]") },
			see = {})
	@tests ({ @test ("create_map([\"a\", \"b\"], [1, 2]) = [\"a\"::1, \"b\"::2]") })
	public static IMap create_map(final IScope scope, final IList keys, final IList values) {
		if (keys.length(scope) != values.length(scope)) {
			GAMA.reportAndThrowIfNeeded(scope,
					GamaRuntimeException.warning("'create_map' expects two lists of the same length", scope), false);
		}
		// final HashSet newSet = new HashSet(keys);
		// if (newSet.size() < keys.length(scope))
		// throw GamaRuntimeException.error("'create_map' expects unique values in the keys list", scope);
		return GamaMapFactory.create(scope, keys.getGamlType(), values.getGamlType(), keys, values);
	}

	/**
	 * Plus.
	 *
	 * @param scope
	 *            the scope
	 * @param m1
	 *            the m 1
	 * @param m2
	 *            the m 2
	 * @return the i map
	 */
	@operator (
			value = IKeyword.PLUS,
			can_be_const = true,
			type = ITypeProvider.BOTH,
			content_type = ITypeProvider.BOTH,
			category = IOperatorCategory.CONTAINER,
			concept = { IConcept.CONTAINER })
	@doc (
			value = "returns a new map containing all the elements of both operands",
			examples = { @example (
					value = "['a'::1,'b'::2] + ['c'::3]",
					equals = "['a'::1,'b'::2,'c'::3]"),
					@example (
							value = "['a'::1,'b'::2] + [5::3.0]",
							equals = "['a'::1,'b'::2,5::3.0]") },
			see = { "" + IKeyword.MINUS })
	@tests ({
			@test ("map<string, int> m1 <- [\"a\"::1, \"b\"::2]; map<string, int> m2 <- [\"c\"::3, \"d\"::4]; map<string, int> m3 <- m1 + m2; m3[\"a\"] = 1"),
			@test ("map<string, int> m12 <- [\"a\"::1, \"b\"::2]; map<string, int> m22 <- [\"c\"::3, \"d\"::4]; map<string, int> m32 <- m12 + m22; m32[\"c\"] = 3") })
	public static IMap plus(final IScope scope, final IMap m1, final IMap m2) {
		final IType type = GamaType.findCommonType(notNull(scope, m1).getGamlType(), notNull(scope, m2).getGamlType());
		final IMap res = GamaMapFactory.createWithoutCasting(type.getKeyType(), type.getContentType(), m1);
		res.putAll(m2);
		return res;
	}

	/**
	 * Plus.
	 *
	 * @param scope
	 *            the scope
	 * @param m1
	 *            the m 1
	 * @param m2
	 *            the m 2
	 * @return the i map
	 */
	@operator (
			value = IKeyword.PLUS,
			can_be_const = true,
			type = ITypeProvider.TYPE_AT_INDEX + 1,
			content_type = ITypeProvider.BOTH,
			category = IOperatorCategory.CONTAINER,
			concept = { IConcept.CONTAINER })
	@doc (
			value = "returns a new map containing all the elements of both operands",
			examples = { @example (
					value = "['a'::1,'b'::2] + ('c'::3)",
					equals = "['a'::1,'b'::2,'c'::3]"),
					@example (
							value = "['a'::1,'b'::2] + ('c'::3)",
							equals = "['a'::1,'b'::2,'c'::3]") },
			see = { "" + IKeyword.MINUS })
	public static IMap plus(final IScope scope, final IMap m1, final IPair m2) {
		final IType type = GamaType.findCommonType(notNull(scope, m1).getGamlType(), notNull(scope, m2).getGamlType());
		final IMap res = GamaMapFactory.createWithoutCasting(type.getKeyType(), type.getContentType(), m1);
		res.put(m2.key(), m2.value());
		return res;
	}

	/**
	 * Minus.
	 *
	 * @param scope
	 *            the scope
	 * @param m1
	 *            the m 1
	 * @param m2
	 *            the m 2
	 * @return the i map
	 */
	@operator (
			value = IKeyword.MINUS,
			can_be_const = true,
			type = ITypeProvider.BOTH,
			content_type = ITypeProvider.BOTH,
			category = IOperatorCategory.CONTAINER,
			concept = {})
	@doc (
			value = "returns a new map containing all the elements of the first operand not present in the second operand",
			examples = { @example (
					value = "['a'::1,'b'::2] - ['b'::2]",
					equals = "['a'::1]"),
					@example (
							value = "['a'::1,'b'::2] - ['b'::2,'c'::3]",
							equals = "['a'::1]") },
			see = { "" + IKeyword.MINUS })
	public static IMap minus(final IScope scope, final IMap m1, final IMap m2) {
		final IMap res = notNull(scope, m1).copy(scope);
		res.removeValues(scope, m2);
		return res;
	}

	/**
	 * Minus.
	 *
	 * @param scope
	 *            the scope
	 * @param m1
	 *            the m 1
	 * @param m2
	 *            the m 2
	 * @return the i map
	 */
	@operator (
			value = IKeyword.MINUS,
			can_be_const = true,
			type = ITypeProvider.TYPE_AT_INDEX + 1,
			content_type = ITypeProvider.BOTH,
			category = IOperatorCategory.CONTAINER,
			concept = {})
	@doc (
			value = "returns a new map containing all the elements of the first operand without the one of the second operand",
			examples = { @example (
					value = "['a'::1,'b'::2] - ('b'::2)",
					equals = "['a'::1]"),
					@example (
							value = "['a'::1,'b'::2] - ('c'::3)",
							equals = "['a'::1,'b'::2]") },
			see = { "" + IKeyword.MINUS })
	public static IMap minus(final IScope scope, final IMap m1, final IPair m2) {
		final IMap res = notNull(scope, m1).copy(scope);
		res.remove(m2.key());
		return res;
	}

	/**
	 * Mean.
	 *
	 * @param scope
	 *            the scope
	 * @param l
	 *            the l
	 * @return the object
	 * @throws GamaRuntimeException
	 *             the gama runtime exception
	 */
	@operator (
			value = "mean",
			can_be_const = true,
			type = ITypeProvider.CONTENT_TYPE_AT_INDEX + 1 + ITypeProvider.FLOAT_IN_CASE_OF_INT,
			expected_content_type = { IType.INT, IType.FLOAT, IType.POINT, IType.COLOR },
			category = { IOperatorCategory.STATISTICAL, IOperatorCategory.CONTAINER, IOperatorCategory.COLOR },
			concept = { IConcept.STATISTIC, IConcept.COLOR })
	@doc (
			value = "the mean of all the elements of the operand",
			comment = "the elements of the operand are summed (see sum for more details about the sum of container elements ) and then the sum value is divided by the number of elements.",
			special_cases = {
					"If the container contains points, the result will be a point. If the container contains rgb values, the result will be a rgb color",
					"If the container is empty, the behavior depends on the element type: the sum step may raise a runtime error for untyped empty containers.",
					"For numeric elements (int or float), the result is always a float." },
			examples = { @example (
					value = "mean ([4.5, 3.5, 5.5, 7.0])",
					equals = "5.125 ") },
			see = { "sum" })
	@tests ({ @test ("mean ([4.5, 3.5, 5.5, 7.0]) with_precision 3 = 5.125"), @test ("mean([1,2,3]) = 2.0"),
			@test ("not is_number(mean([1.0, #nan, 3.0]))"),
			@test ("list<int> numbers <- [3, 1, 4, 1, 5, 9, 2, 6]; mean(numbers) = 3.875"),
			@test ("list<int> data <- [1, 2, 3, 4, 5]; mean(data) = 3.0") })
	public static Object opMean(final IScope scope, final IContainer l) throws GamaRuntimeException {

		final Object s = sum(scope, l);
		int size = l.length(scope);
		if (size == 0) { size = 1; }
		return switch (s) {
			case Number n -> n.doubleValue() / size;
			case IPoint ip -> ip.dividedBy(size);
			case IColor ic -> Colors.divide(ic, size);
			case null, default -> Cast.asFloat(scope, s) / size;
		};
	}

}
