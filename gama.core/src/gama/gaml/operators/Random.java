/*******************************************************************************************************
 *
 * Random.java, in gama.core, is part of the source code of the GAMA modeling and simulation platform (v.2025-03).
 *
 * (c) 2007-2026 UMI 209 UMMISCO IRD/SU & Partners (IRIT, MIAT, ESPACE-DEV, CTU)
 *
 * Visit https://github.com/gama-platform/gama for license information and contacts.
 *
 ********************************************************************************************************/
package gama.gaml.operators;

import gama.annotations.doc;
import gama.annotations.example;
import gama.annotations.no_test;
import gama.annotations.no_fuzz_test;
import gama.annotations.operator;
import gama.annotations.test;
import gama.annotations.tests;
import gama.annotations.usage;
import gama.annotations.constants.IKeyword;
import gama.annotations.support.IConcept;
import gama.annotations.support.IOperatorCategory;
import gama.annotations.support.ITypeProvider;
import gama.api.GAMA;
import gama.api.exceptions.GamaRuntimeException;
import gama.api.gaml.types.Cast;
import gama.api.gaml.types.IType;
import gama.api.gaml.types.Types;
import gama.api.runtime.scope.IScope;
import gama.api.types.geometry.GamaPointFactory;
import gama.api.types.geometry.IPoint;
import gama.api.types.list.GamaListFactory;
import gama.api.types.list.IList;
import gama.api.types.map.GamaMapFactory;
import gama.api.types.map.IMap;
import gama.api.types.matrix.GamaMatrixFactory;
import gama.api.types.matrix.IField;
import gama.api.types.matrix.IMatrix;
import gama.api.types.misc.IContainer;
import gama.api.utils.random.IRandom;
import gama.api.utils.random.RandomUtils;
import one.util.streamex.IntStreamEx;

/**
 * Provides all stochastic and random-number operators for the GAML language. Operators are organized into
 * the following families:
 * <ul>
 *   <li><b>Sampling</b>: {@code rnd} (uniform integer / float / point), {@code rnd_choice} (weighted index
 *       or key sampling), {@code boltzmann_choice} (score-based key sampling), {@code one_of} (uniform draw
 *       from a container), {@code sample} (draw without / with replacement).</li>
 *   <li><b>Boolean</b>: {@code flip} (Bernoulli trial with a given probability).</li>
 *   <li><b>Continuous distributions</b>: {@code gauss} / {@code gauss_rnd} (Normal),
 *       {@code truncated_gauss} / {@code TGauss} (truncated Normal), {@code skew_gauss} (skewed Normal),
 *       {@code weibull_rnd} (Weibull), {@code gamma_rnd} (Gamma), {@code lognormal_rnd} (log-Normal), and
 *       their truncated variants {@code gamma_trunc_rnd}, {@code weibull_trunc_rnd},
 *       {@code lognormal_trunc_rnd}.</li>
 *   <li><b>Discrete distributions</b>: {@code poisson} (Poisson), {@code binomial} (Binomial).</li>
 *   <li><b>Collections</b>: {@code shuffle} (random permutation of a list, matrix, or string).</li>
 *   <li><b>Terrain generation</b>: {@code generate_terrain} (simplex-noise based pseudo-terrain).</li>
 * </ul>
 *
 * <p><b>Determinism and seeds</b>: every operator draws numbers from the simulation's current random
 * stream ({@link gama.api.utils.random.IRandom}). Setting the built-in {@code seed} variable before a
 * simulation run makes all stochastic results fully reproducible:
 * <pre>
 *   seed &lt;- 42.0;
 *   write rnd(100);   // always the same value for seed 42
 * </pre>
 * In headless or batch mode, each simulation replication typically uses a different seed unless one is
 * explicitly fixed, which may lead to different results across runs.</p>
 *
 * @author drogoul (original), GAMA team
 * @see gama.api.utils.random.IRandom
 * @see gama.api.utils.random.RandomUtils
 */
@SuppressWarnings ({ "unchecked", "rawtypes" })
public class Random {

	/**
	 * The Class BitString.
	 */
	private static class BitString {

		/** The Constant WORD_LENGTH. */
		private static final int WORD_LENGTH = 32;

		/** The length. */
		private final int length;

		/**
		 * Store the bits packed in an array of 32-bit ints.
		 */
		private final int[] data;

		/**
		 * Creates a bit string of the specified length with all bits initially set to zero (off).
		 *
		 * @param length
		 *            The number of bits.
		 */
		public BitString(final int length) {
			if (length < 0) throw new IllegalArgumentException("Length must be non-negative.");
			this.length = length;
			this.data = new int[(length + WORD_LENGTH - 1) / WORD_LENGTH];
		}

		/**
		 * Creates a bit string of the specified length with each bit set randomly (the distribution of bits is uniform
		 * so long as the output from the provided RNG is also uniform). Using this constructor is more efficient than
		 * creating a bit string and then randomly setting each bit individually.
		 *
		 * @param length
		 *            The number of bits.
		 * @param rng
		 *            A source of randomness.
		 */
		public BitString(final int length, final java.util.Random rng) {
			this(length);
			for (int i = 0; i < data.length; i++) { data[i] = rng.nextInt(); }
			// If the last word is not fully utilised, zero any out-of-bounds
			// bits.
			// This is necessary because the countSetBits() methods will count
			// out-of-bounds bits.
			final int bitsUsed = length % WORD_LENGTH;
			if (bitsUsed < WORD_LENGTH) {
				final int unusedBits = WORD_LENGTH - bitsUsed;
				final int mask = 0xFFFFFFFF >>> unusedBits;
				data[data.length - 1] &= mask;
			}
		}

		/**
		 * Initialises the bit string from a character string of 1s and 0s in big-endian order.
		 *
		 * @param value
		 *            A character string of ones and zeros.
		 */
		public BitString(final String value) {
			this(value.length());
			for (int i = 0; i < value.length(); i++) {
				if (value.charAt(i) == '1') {
					setBit(value.length() - (i + 1), true);
				} else if (value.charAt(i) != '0')
					throw new IllegalArgumentException("Illegal character at position " + i);
			}
		}

		/**
		 * @return The length of this bit string.
		 */
		public int getLength() { return length; }

		/**
		 * Returns the bit at the specified index.
		 *
		 * @param index
		 *            The index of the bit to look-up (0 is the least-significant bit).
		 * @return A boolean indicating whether the bit is set or not.
		 * @throws IndexOutOfBoundsException
		 *             If the specified index is not a bit position in this bit string.
		 */
		public boolean getBit(final int index) {
			assertValidIndex(index);
			final int word = index / WORD_LENGTH;
			final int offset = index % WORD_LENGTH;
			return (data[word] & 1 << offset) != 0;
		}

		/**
		 * Sets the bit at the specified index.
		 *
		 * @param index
		 *            The index of the bit to set (0 is the least-significant bit).
		 * @param set
		 *            A boolean indicating whether the bit should be set or not.
		 * @throws IndexOutOfBoundsException
		 *             If the specified index is not a bit position in this bit string.
		 */
		public void setBit(final int index, final boolean set) {
			assertValidIndex(index);
			final int word = index / WORD_LENGTH;
			final int offset = index % WORD_LENGTH;
			if (set) {
				data[word] |= 1 << offset;
			} else // Unset the bit.
			{
				data[word] &= ~(1 << offset);
			}
		}

		/**
		 * Helper method to check whether a bit index is valid or not.
		 *
		 * @param index
		 *            The index to check.
		 * @throws IndexOutOfBoundsException
		 *             If the index is not valid.
		 */
		private void assertValidIndex(final int index) {
			if (index >= length || index < 0)
				throw new IndexOutOfBoundsException("Invalid index: " + index + " (length: " + length + ")");
		}

		/**
		 * @return The number of bits that are 1s rather than 0s.
		 */
		public int countSetBits() {
			int count = 0;
			for (int x : data) {
				while (x != 0) {
					x &= x - 1; // Unsets the least significant on bit.
					++count; // Count how many times we have to unset a bit
								// before x equals zero.
				}
			}
			return count;
		}

	}

	/**
	 * Random.
	 *
	 * @param scope
	 *            the scope
	 * @return the random utils
	 */
	public static IRandom RANDOM(final IScope scope) {
		IRandom r = scope.getRandom();
		if (r == null) { r = new RandomUtils(); }
		return r;
	}

	/**
	 * Op T gauss.
	 *
	 * @param scope
	 *            the scope
	 * @param p
	 *            the p
	 * @return the double
	 */
	@operator (
			value = { "truncated_gauss", "TGauss" },
			category = { IOperatorCategory.RANDOM },
			concept = { IConcept.RANDOM })
	@doc (
			value = "A random value from a normally distributed random variable in the interval ]mean - standardDeviation; mean + standardDeviation[.",
			usages = { @usage (
					value = "when the operand is a point, it is read as {mean, standardDeviation}") },
			examples = { @example (
					value = "truncated_gauss ({0, 0.3})",
					equals = "a float between -0.3 and 0.3",
					test = false) },
			see = { "binomial", "gamma_rnd", "gauss_rnd", "lognormal_rnd", "poisson", "rnd", "skew_gauss",
					"weibull_rnd", "gamma_trunc_rnd", "weibull_trunc_rnd", "lognormal_trunc_rnd" })
	@tests ({
			@test ("seed <- 1.0; TGauss({0,0.3}) = 0.10073201959421514"),
			@test ("seed <- 1.0; TGauss({0,0.3}) >= -0.3"),
			@test ("seed <- 1.0; TGauss({0,0.3}) <= 0.3"),
			@test ("float trunc_gauss <- truncated_gauss(5.0, 2.0, 0.0, 10.0); trunc_gauss >= 0.0 and trunc_gauss <= 10.0"),
			@test ("float gaussian <- truncated_gauss(0, 1, 5, -5); gaussian >= -5 and gaussian <= 5")
	})
	public static Double opTGauss(final IScope scope, final IPoint p) {
		if (p == null) throw GamaRuntimeException.error("truncated_gauss: the parameter point must not be nil", scope);
		return opTGauss(scope, GamaListFactory.wrap(Types.FLOAT, p.getX(), p.getY()));
	}

	/**
	 * Op T gauss.
	 *
	 * @param scope
	 *            the scope
	 * @param list
	 *            the list
	 * @return the double
	 */
	@operator (
			value = { "truncated_gauss", "TGauss" },
			category = { IOperatorCategory.RANDOM },
			concept = {})
	@doc (
			usages = { @usage (
					value = "if the operand is a list, only the two first elements are taken into account as [mean, standardDeviation]"),
					@usage (
							value = "when truncated_gauss is called with a list of only one element mean, it will always return 0.0") },
			special_cases = { "If the standard deviation is 0, the operator always returns the mean.",
					"If the list is nil, raises a GAML error.",
					"The result is always within ]mean-stddev, mean+stddev[." },
			examples = { @example (
					value = "truncated_gauss ([0.5, 0.0])",
					equals = "0.5") },
			see = { "binomial", "gamma_rnd", "gauss_rnd", "lognormal_rnd", "poisson", "rnd", "skew_gauss",
					"weibull_rnd", "gamma_trunc_rnd", "weibull_trunc_rnd", "lognormal_trunc_rnd" })
	@tests ({
			@test ("seed <- 1.0; truncated_gauss ([0.5, 0.2]) = 0.5671546797294768"),
			@test ("float tgauss <- truncated_gauss([0.0, 1.0]); tgauss >= -1.0"),
			@test ("float tgauss2 <- truncated_gauss([0.0, 1.0]); tgauss2 <= 1.0")
	})
	public static Double opTGauss(final IScope scope, final IList list) {
		if (list == null) throw GamaRuntimeException.error("truncated_gauss: the parameter list must not be nil", scope);
		if (list.size() < 2) return 0d;
		final double mean = Cast.asFloat(scope, list.get(0));
		final double range = Cast.asFloat(scope, list.get(1));
		if (range <= 0.0) return mean;
		/*
		 * We want to have a real gamma like distribution though it s truncated one to do so we set that 2 stdDevation =
		 * deviation which means we will have 95% of the random generated number within ]mean - deviation; mean +
		 * deviation[ , thus in 5% of the time we will redo regenerate the number
		 */
		// double internalRange = bound / 2;
		double tmpResult = 0;
		// final GaussianGenerator gen = __RANDOM__(scope).createGaussian(mean,
		// range / 2);
		// 'do while' does the truncature

		do {
			// we use bound / 2 as a standard deviation because we want to have
			// stdDeviation = 2 * bound
			tmpResult = RANDOM(scope).createGaussian(mean, range / 2);
		} while (tmpResult > mean + range || tmpResult < mean - range);
		return tmpResult;

	}

	/**
	 * Op gauss.
	 *
	 * @param scope
	 *            the scope
	 * @param point
	 *            the point
	 * @return the double
	 */
	@operator (
			value = { "gauss", "gauss_rnd" },
			category = { IOperatorCategory.RANDOM },
			concept = { IConcept.RANDOM })
	@doc (
			value = "The operator can be used with an operand of type point {meand,standardDeviation}.",
			usages = { @usage (
					value = "when the operand is a point, it is read as {mean, standardDeviation}") },
			special_cases = { "If the standard deviation is 0, always returns the mean.",
					"Returns any real number (unbounded distribution)." },
			examples = { @example (
					value = "gauss({0,0.3})",
					equals = "0.22354",
					test = false) },
			see = { "binomial", "gamma_rnd", "lognormal_rnd", "poisson", "rnd", "skew_gauss", "truncated_gauss",
					"weibull_rnd" })
	@test ("seed <- 1.0; gauss({0.5, 0.2}) = 0.6343093594589535")
	public static Double opGauss(final IScope scope, final IPoint point) {
		if (point == null) throw GamaRuntimeException.error("gauss: the parameter point must not be nil", scope);
		final double mean = point.getX();
		final double sd = point.getY();
		return RANDOM(scope).createGaussian(mean, sd);
	}

	/**
	 * Op gauss.
	 *
	 * @param scope
	 *            the scope
	 * @param mean
	 *            the mean
	 * @param sd
	 *            the sd
	 * @return the double
	 */
	@operator (
			value = { "gauss", "gauss_rnd" },
			category = { IOperatorCategory.RANDOM },
			concept = {})
	@doc (
			value = "A value from a normally distributed random variable with expected value (mean as first operand) and variance (standardDeviation as second operand). The probability density function of such a variable is a Gaussian.",
			usages = { @usage (
					value = "when standardDeviation value is 0.0, it always returns the mean value") },
			special_cases = { "If the standard deviation is 0, always returns the mean.",
					"Returns any real number (unbounded distribution)." },
			examples = { @example (
					value = "gauss(0,0.3)",
					equals = "0.22354",
					test = false) },
			see = { "binomial", "gamma_rnd", "lognormal_rnd", "poisson", "rnd", "skew_gauss", "truncated_gauss",
					"weibull_rnd" })
	@tests ({
			@test ("seed <- 1.0; gauss(0.5, 0.2) = 0.6343093594589535"),
			@test ("float gauss_val <- gauss(0.0, 1.0); is_number(gauss_val)"),
			@test ("float gauss_val2 <- gauss(0.0, 1.0); is_finite(gauss_val2)"),
			// a null standard deviation always yields the mean
			@test ("gauss(5.0, 0.0) = 5.0"),
			@test ("float g2 <- gauss(0.0, 1.0); is_number(g2)"),
			@test ("float g22 <- gauss(0.0, 1.0); is_finite(g22)")
	})
	public static Double opGauss(final IScope scope, final double mean, final double sd) {
		return RANDOM(scope).createGaussian(mean, sd);
	}

	/**
	 * Op gauss.
	 *
	 * @param scope
	 *            the scope
	 * @param min
	 *            the min
	 * @param max
	 *            the max
	 * @param skew
	 *            the skew
	 * @param bias
	 *            the bias
	 * @return the double
	 */
	@operator (
			value = "skew_gauss",
			category = { IOperatorCategory.RANDOM },
			concept = {})
	@doc (
			value = "A value from a skew normally distributed random variable with min value (the minimum skewed value possible), max value (the maximum skewed value possible), skew (the degree to which the values cluster around the mode of the distribution; higher values mean tighter clustering) and bias (the tendency of the mode to approach the min, max or midpoint value; positive values bias toward max, negative values toward min)."
					+ "The algorithm was taken from http://stackoverflow.com/questions/5853187/skewing-java-random-number-generation-toward-a-certain-number",
			examples = { @example (
					value = "skew_gauss(0.0, 1.0, 0.7,0.1)",
					equals = "0.1729218460343077",
					test = false) },
			see = { "binomial", "gamma_rnd", "gauss_rnd", "lognormal_rnd", "poisson", "rnd", "truncated_gauss",
					"weibull_rnd" })
	@test ("seed <- 1.0; skew_gauss(0.0, 1.0, 0.7,0.1) = 0.7425668006838585")
	public static Double opGauss(final IScope scope, final double min, final double max, final double skew,
			final double bias) {
		final double range = max - min;
		final double mid = min + range / 2.0;
		final double unitGaussian = RANDOM(scope).createGaussian(0.0, 1.0);
		final double biasFactor = Math.exp(bias);
		return mid + range * (biasFactor / (biasFactor + Math.exp(-unitGaussian / skew)) - 0.5);
	}

	/**
	 * Op poisson.
	 *
	 * @param scope
	 *            the scope
	 * @param mean
	 *            the mean
	 * @return the integer
	 */
	@no_fuzz_test ("never returns with an infinite mean")
	@operator (
			value = "poisson",
			category = { IOperatorCategory.RANDOM },
			concept = { IConcept.RANDOM })
	@doc (
			value = "A value from a random variable following a Poisson distribution (with the positive expected number of occurence lambda as operand).",
			comment = "The Poisson distribution is a discrete probability distribution that expresses the probability of a given number of events occurring in a fixed interval of time and/or space if these events occur with a known average rate and independently of the time since the last event, cf. Poisson distribution on Wikipedia.",
			special_cases = { "The expected value (lambda) must be positive. If lambda is 0 or negative, behavior is undefined.",
					"Returns a non-negative integer." },
			examples = { @example (
					value = "poisson(3.5)",
					equals = "a random positive integer",
					test = false) },
			see = { "binomial", "gamma_rnd", "gauss_rnd", "lognormal_rnd", "rnd", "skew_gauss", "truncated_gauss",
					"weibull_rnd" })
	@tests ({
			@test ("seed <- 1.0; poisson(3.5) = 6"),
			@test ("seed <- 1.0; poisson(0.0) = 0"),
			// Poisson is always >= 0
			@test ("float poisson_val <- float(poisson(5.0)); poisson_val >= 0")
	})
	public static Integer opPoisson(final IScope scope, final Double mean) {
		if (mean == null || mean <= 0.0) return 0;
		IRandom ru = RANDOM(scope);
		int x = 0;
		double t = 0.0;
		while (true) {
			t -= Math.log(ru.next()) / mean;
			if (t > 1.0) { break; }
			++x;
		}
		return x;
	}

	/**
	 * Op binomial.
	 *
	 * @param scope
	 *            the scope
	 * @param n
	 *            the n
	 * @param p
	 *            the p
	 * @return the integer
	 */
	@operator (
			value = "binomial",
			category = { IOperatorCategory.RANDOM },
			concept = { IConcept.RANDOM })
	@doc (
			value = "A value from a random variable following a binomial distribution. The operands represent the number of experiments n and the success probability p.",
			comment = "The binomial distribution is the discrete probability distribution of the number of successes in a sequence of n independent yes/no experiments, each of which yields success with probability p, cf. Binomial distribution on Wikipedia.",
			special_cases = { "If n is 0, always returns 0.", "p must be in [0,1]." },
			examples = { @example (
					value = "binomial(15,0.6)",
					equals = "a random positive integer",
					test = false) },
			see = { "gamma_rnd", "gauss_rnd", "lognormal_rnd", "poisson", "rnd", "skew_gauss", "truncated_gauss",
					"weibull_rnd" })
	@tests ({
			@test ("seed <- 1.0; binomial(15,0.6) = 9"),
			@test ("binomial(15,0) = 0"),
			@test ("binomial(15,1) = 15"),
			@test ("binomial(0,1) = 0"),
			@test ("binomial(0,0.9) = 0"),
			@test ("seed <- 1.0; binomial(0, 0.5) = 0"),
			@test ("seed <- 1.0; binomial(10, 0.0) = 0"),
			@test ("seed <- 1.0; binomial(10, 1.0) = 10"),
			@test ("int binom_val <- binomial(10, 0.5); binom_val >= 0"),
			@test ("int binom_val2 <- binomial(10, 0.5); binom_val2 <= 10")
	})
	public static Integer opBinomial(final IScope scope, final Integer n, final Double p) {
		double value = p;

		// to avoid infinite loops
		if (value == 1.0) return n;

		if (value < 0.0 || value > 1.0) {
			GAMA.reportAndThrowIfNeeded(scope,
					GamaRuntimeException.error(
							"In the binomial operator, the probability p must be in the range [0,1] but is " + value,
							scope),
					true);
		}
		if (n < 0) {
			GAMA.reportAndThrowIfNeeded(scope,
					GamaRuntimeException.error(
							"In the binomial operator, the number of trials n must be a positive integer but is " + n,
							scope),
					true);
		}

		final StringBuilder bits = new StringBuilder(64);
		double bitValue = 0.5d;
		while (value > 0) {
			if (value >= bitValue) {
				bits.append('1');
				value -= bitValue;
			} else {
				bits.append('0');
			}
			bitValue /= 2;
		}
		final BitString pBits = new BitString(bits.toString());
		IRandom ru = RANDOM(scope);
		int trials = n;
		int totalSuccesses = 0;
		int pIndex = pBits.getLength() - 1;
		while (trials > 0 && pIndex >= 0) {
			final BitString bs = new BitString(trials, ru.getGenerator());
			final int successes = bs.countSetBits();
			trials -= successes;
			if (pBits.getBit(pIndex)) { totalSuccesses += successes; }
			--pIndex;
		}
		return totalSuccesses;
	}

	/**
	 * Op shuffle.
	 *
	 * @param scope
	 *            the scope
	 * @param target
	 *            the target
	 * @return the i list
	 */
	@operator (
			value = "shuffle",
			content_type = ITypeProvider.CONTENT_TYPE_AT_INDEX + 1,
			category = { IOperatorCategory.RANDOM, IOperatorCategory.CONTAINER },
			concept = { IConcept.RANDOM })
	@doc (
			value = "Returns a new list containing the randomly shuffled elements of the container.",
			usages = { @usage (
					value = "if the operand is empty, returns an empty list (or string, matrix)") },
			special_cases = { "If the container is empty, returns an empty list.",
					"If the container has one element, returns a list with that single element." },
			examples = { @example (
					value = "shuffle ([12, 13, 14])",
					equals = "[14,12,13] (for example)",
					test = false) },
			see = { "reverse" })
	@tests ({
			@test ("seed <- 1.0; shuffle ([12, 13, 14]) = [12,13,14]"),
			@test ("shuffle([]) = []"),
			@test ("length(shuffle([1,2,3])) = 3"),
			@test ("list<int> numbers <- [3, 1, 4, 1, 5, 9, 2, 6]; length(shuffle(numbers)) = length(numbers)"),
			@test ("list<int> l1 <- [1, 2, 3, 4, 5]; list<int> shuffled <- shuffle(l1); length(shuffled) = length(l1)"),
			@test ("list<int> l12 <- [1, 2, 3, 4, 5]; list<int> shuffled2 <- shuffle(l12); shuffled2 contains_all l12 = true")
	})
	public static IList opShuffle(final IScope scope, final IContainer target) {
		if (target == null || target.isEmpty(scope))
			return GamaListFactory.create(target == null ? Types.NO_TYPE : target.getGamlType().getContentType());
		final IList list = target.listValue(scope, target.getGamlType().getContentType(), false).copy(scope);
		RANDOM(scope).shuffleInPlace(list);
		return list;
	}

	// @operator(value = "shuffle", content_type =
	// ITypeProvider.CONTENT_TYPE_AT_INDEX + 1)
	// @doc(examples = { "shuffle (bug) --: shuffle the list of all agents of
	// the `bug` species" })
	// public static IList opShuffle(final IScope scope, final ISpecies target)
	// throws GamaRuntimeException {
	// return opShuffle(scope,
	// scope.getAgentScope().getPopulationFor(target).getAgentsList());
	// }

	/**
	 * Op shuffle.
	 *
	 * @param scope
	 *            the scope
	 * @param target
	 *            the target
	 * @return the i matrix
	 * @throws GamaRuntimeException
	 *             the gama runtime exception
	 */
	@operator (
			value = "shuffle",
			content_type = ITypeProvider.CONTENT_TYPE_AT_INDEX + 1,
			category = { IOperatorCategory.RANDOM, IOperatorCategory.MATRIX },
			concept = { IConcept.RANDOM })
	@doc (
			value = "Returns a new matrix of the same size as the operand, with randomly shuffled elements",
			examples = { @example (
					value = "shuffle (matrix([[\"c11\",\"c12\",\"c13\"],[\"c21\",\"c22\",\"c23\"]]))",
					equals = "matrix([[\"c12\",\"c21\",\"c11\"],[\"c13\",\"c22\",\"c23\"]]) (for example)",
					test = false) })
	@test ("seed <- 1.0; shuffle (matrix([[\"c11\",\"c12\",\"c13\"],[\"c21\",\"c22\",\"c23\"]])) = matrix([[\"c13\",\"c21\",\"c22\"],[\"c11\",\"c23\",\"c12\"]])")
	public static IMatrix opShuffle(final IScope scope, final IMatrix target) throws GamaRuntimeException {
		if (target == null) throw GamaRuntimeException.error("shuffle: the matrix must not be nil", scope);
		final IMatrix matrix2 = target.copy(scope);
		matrix2.shuffleWith(RANDOM(scope));
		return matrix2;
	}

	/**
	 * Op shuffle.
	 *
	 * @param scope
	 *            the scope
	 * @param target
	 *            the target
	 * @return the string
	 */
	@operator (
			value = "shuffle",
			content_type = IType.STRING,
			category = { IOperatorCategory.RANDOM, IOperatorCategory.STRING },
			concept = { IConcept.RANDOM })
	@doc (
			value = "Returns a new string with randomly shuffled letters",
			examples = { @example (
					value = "shuffle ('abc')",
					equals = "'bac' (for example)",
					test = false) })
	@no_test
	// @test ("seed <- 1.0; shuffle ('abc') = 'abc'")
	public static String opShuffle(final IScope scope, final String target) {
		return RANDOM(scope).shuffle(target);
	}

	/**
	 * Op rnd.
	 *
	 * @param scope
	 *            the scope
	 * @param max
	 *            the max
	 * @return the integer
	 */
	@operator (
			value = "rnd",
			category = { IOperatorCategory.RANDOM },
			concept = { IConcept.RANDOM })
	@doc (
			value = "returns a random value in a range (the type value depends on the operand type): when called with an integer, it returns a random integer in the interval [0, operand]",
			masterDoc = true,
			comment = "to obtain a probability between 0 and 1, use the expression (rnd n) / n, where n is used to indicate the precision",
			usages = {},
			special_cases = { "If the max is 0, returns 0.", "If max is negative, raises a runtime error." },
			examples = { @example (
					value = "rnd (2)",
					equals = "0, 1 or 2",
					test = false) },
			see = { "binomial", "gamma_rnd", "gauss_rnd", "lognormal_rnd", "poisson", "skew_gauss", "truncated_gauss",
					"weibull_rnd" })
	@tests ({
			@test ("seed <- 1.0; rnd(10) = 8"),
			@test ("seed <- 1.0; rnd(0) = 0"),
			@test ("seed <- 42.0; int r1 <- rnd(100); seed <- 42.0; int r2 <- rnd(100); r1 = r2"),
			// the same seed gives the same sequence of draws
			@test ("seed <- 42.0; int first_rnd <- rnd(100); int second_rnd <- rnd(100); seed <- 42.0; int third_rnd <- rnd(100); int fourth_rnd <- rnd(100); first_rnd = third_rnd and second_rnd = fourth_rnd"),
			@test ("int drawn <- rnd(-5); drawn >= -5 and drawn <= 0"),
			@test ("rnd(0) = 0")
	})
	public static Integer opRnd(final IScope scope, final Integer max) {
		return opRnd(scope, 0, max);
	}

	/**
	 * Draws an integer using either the legacy float-based method or bounded integer sampling.
	 */
	@operator (
			value = "rnd",
			category = { IOperatorCategory.RANDOM },
			concept = { IConcept.RANDOM })
	@doc (
			value = "a random integer in [0, max]. If the boolean operand is true, uses bounded integer sampling; "
					+ "false preserves the legacy rnd(max) sequence",
			comment = "Integer sampling usually consumes one raw RNG draw instead of two. Rejection sampling may "
					+ "consume additional draws. It produces a different seeded sequence from legacy rnd.",
			special_cases = { "With integer sampling enabled, max must be nonnegative." },
			examples = { @example (value = "rnd(10, true)", equals = "an integer between 0 and 10", test = false) },
			see = { "rnd" })
	@test ("seed <- 42.0; int drawn <- rnd(10, false); seed <- 42.0; drawn = rnd(10)")
	public static Integer opRnd(final IScope scope, final Integer max, final Boolean optimized) {
		return opRnd(scope, 0, max, optimized);
	}

	/**
	 * Op rnd.
	 *
	 * @param scope
	 *            the scope
	 * @param min
	 *            the min
	 * @param max
	 *            the max
	 * @return the integer
	 */
	@operator (
			value = "rnd",
			category = { IOperatorCategory.RANDOM },
			concept = { IConcept.RANDOM })
	@doc (
			value = "a random integer in the interval [first operand, second operand]",
			special_cases = { "If min equals max, always returns that value." },
			examples = { @example (
					value = "rnd (2, 4)",
					equals = "2, 3 or 4",
					test = false) },
			see = { "binomial", "gamma_rnd", "gauss_rnd", "lognormal_rnd", "poisson", "skew_gauss", "truncated_gauss",
					"weibull_rnd" })
	@tests ({
			@test ("seed <- 1.0; rnd(1,5) = 4"),
			@test ("int drawn <- rnd(5, 1); drawn >= 1 and drawn <= 5")
	})
	public static Integer opRnd(final IScope scope, final Integer min, final Integer max) {
		final IRandom r = RANDOM(scope);
		return r.between(min, max);
	}

	/**
	 * Draws an integer in an inclusive interval without overflowing at either integer limit.
	 */
	@operator (
			value = "rnd",
			category = { IOperatorCategory.RANDOM },
			concept = { IConcept.RANDOM })
	@doc (
			value = "a random integer in [min, max]. If the boolean operand is true, uses bounded integer sampling; "
					+ "false preserves the legacy rnd(min, max) sequence",
			comment = "Integer sampling usually consumes one raw RNG draw instead of two, but rejection sampling "
					+ "may consume more. Existing rnd calls are unchanged. Both bounds are inclusive, including "
					+ "the minimum and maximum integer values.",
			special_cases = { "With integer sampling enabled, min must not exceed max.",
					"Equal bounds return that value and still consume a draw." },
			examples = { @example (value = "rnd(-5, 5, true)", equals = "an integer between -5 and 5", test = false) },
			see = { "rnd" })
	@tests ({
			@test ("rnd(3, 3, true) = 3"),
			@test ("seed <- 42.0; int drawn <- rnd(1, 10, false); seed <- 42.0; drawn = rnd(1, 10)")
	})
	public static Integer opRnd(final IScope scope, final Integer min, final Integer max, final Boolean optimized) {
		if (!optimized) return opRnd(scope, min, max);
		if (min > max) throw GamaRuntimeException.error("rnd: min must not exceed max for integer sampling", scope);
		final IRandom r = RANDOM(scope);
		if (max < Integer.MAX_VALUE) return r.nextInt(min, max + 1);
		// Shift the interval down when its inclusive upper bound cannot be incremented.
		if (min > Integer.MIN_VALUE) return r.nextInt(min - 1, max) + 1;
		return r.nextInt();
	}

	/**
	 * Op rnd.
	 *
	 * @param scope
	 *            the scope
	 * @param min
	 *            the min
	 * @param max
	 *            the max
	 * @param step
	 *            the step
	 * @return the integer
	 */
	@operator (
			value = "rnd",
			category = { IOperatorCategory.RANDOM },
			concept = { IConcept.RANDOM })
	@doc (
			value = "a random integer in the interval [first operand, second operand], constrained by a step given by the last operand",
			special_cases = { "The step must be nonzero and point toward the second bound: positive for ascending bounds, "
					+ "negative for descending bounds. Zero and direction mismatches raise a GAML error.",
					"Values are first + k * step for nonnegative integers k, without passing the second bound. "
					+ "If both bounds are equal, returns that value for either nonzero step sign." },
			examples = { @example (
					value = "rnd (2, 12, 4)",
					equals = "2, 6 or 10",
					test = false) },
			see = { "binomial", "gamma_rnd", "gauss_rnd", "lognormal_rnd", "poisson", "skew_gauss", "truncated_gauss",
					"weibull_rnd" })
	@tests ({
			@test ("seed <- 1.0; rnd (2, 12, 4) = 10"),
			@test ("rnd(12, 2, -4) in [12, 8, 4]"),
			@test ("rnd(3, 3, -2) = 3")
	})
	public static Integer opRnd(final IScope scope, final Integer min, final Integer max, final Integer step) {
		RandomUtils.validateStep(scope, min, max, step);
		final IRandom r = RANDOM(scope);
		return r.between(min, max, step);
	}

	/**
	 * Op rnd.
	 *
	 * @param scope
	 *            the scope
	 * @param min
	 *            the min
	 * @param max
	 *            the max
	 * @return the double
	 */
	@operator (
			value = "rnd",
			category = { IOperatorCategory.RANDOM },
			concept = { IConcept.RANDOM })
	@doc (
			value = "a random float in the interval [first operand, second operand]",
			special_cases = { "If min equals max, always returns that value." },
			examples = { @example (
					value = "rnd (2.0, 4.0)",
					equals = "a float number between 2.0 and 4.0",
					test = false) },
			see = { "binomial", "gamma_rnd", "gauss_rnd", "lognormal_rnd", "poisson", "skew_gauss", "truncated_gauss",
					"weibull_rnd" })
	@test ("seed <- 1.0; rnd (2.0, 4.0) = 3.548024306042759")
	public static Double opRnd(final IScope scope, final Double min, final Double max) {
		final IRandom r = RANDOM(scope);
		return r.between(min, max);
	}

	/**
	 * Op rnd.
	 *
	 * @param scope
	 *            the scope
	 * @param min
	 *            the min
	 * @param max
	 *            the max
	 * @param step
	 *            the step
	 * @return the double
	 */
	@operator (
			value = "rnd",
			category = { IOperatorCategory.RANDOM },
			concept = { IConcept.RANDOM })
	@doc (
			value = "a random float in the interval [first operand, second operand] constrained by the last operand (step)",
			special_cases = { "The step must be finite, nonzero, and point toward the second bound: positive for ascending "
					+ "bounds, negative for descending bounds. Invalid steps or nonfinite bounds raise a GAML error.",
					"The result is rounded to the nearest step from the first bound, clipped at the second bound. "
					+ "If both bounds are equal, returns that value for either valid step sign." },
			examples = { @example (
					value = "rnd (2.0, 4.0, 0.5)",
					equals = "a float number between 2.0 and 4.0 every 0.5",
					test = false) },
			see = { "binomial", "gamma_rnd", "gauss_rnd", "lognormal_rnd", "poisson", "skew_gauss", "truncated_gauss",
					"weibull_rnd" })
	@tests ({
			@test ("seed <- 1.0; rnd (2.0, 4.0, 0.5) = 3.5"),
			@test ("rnd(4.0, 2.0, -0.5) in [2.0, 2.5, 3.0, 3.5, 4.0]"),
			@test ("rnd(3.123456789, 3.123456789, -0.5) = 3.123456789")
	})
	public static Double opRnd(final IScope scope, final Double min, final Double max, final Double step) {
		RandomUtils.validateStep(scope, min, max, step);
		final IRandom r = RANDOM(scope);
		return r.between(min, max, step);
	}

	/**
	 * Op rnd.
	 *
	 * @param scope
	 *            the scope
	 * @param min
	 *            the min
	 * @param max
	 *            the max
	 * @return the gama point
	 */
	@operator (
			value = "rnd",
			category = { IOperatorCategory.RANDOM },
			concept = { IConcept.RANDOM })
	@doc (
			value = "a random point in the interval [first operand, second operand]",
			special_cases = { "If min equals max, always returns that value." },
			examples = { @example (
					value = "rnd ({2.0, 4.0}, {2.0, 5.0, 10.0})",
					equals = "a point with x = 2.0, y between 2.0 and 4.0 and z between 0.0 and 10.0",
					test = false) },
			see = { "binomial", "gamma_rnd", "gauss_rnd", "lognormal_rnd", "poisson", "skew_gauss", "truncated_gauss",
					"weibull_rnd" })
	@test ("seed <- 1.0; rnd ({2.0, 4.0}, {2.0, 5.0, 10.0}) = {2.0,4.785039740667429,5.087825199078746}")
	public static IPoint opRnd(final IScope scope, final IPoint min, final IPoint max) {
		if (min == null || max == null) throw GamaRuntimeException.error("rnd: point bounds must not be nil", scope);
		return RANDOM(scope).between(min, max);
	}

	/**
	 * Op rnd.
	 *
	 * @param scope
	 *            the scope
	 * @param min
	 *            the min
	 * @param max
	 *            the max
	 * @param step
	 *            the step
	 * @return the gama point
	 */
	@operator (
			value = "rnd",
			category = { IOperatorCategory.RANDOM },
			concept = { IConcept.RANDOM })
	@doc (
			value = "a random point in the interval [first operand, second operand], constrained by the step provided by the last operand",
			special_cases = { "The finite, nonzero scalar step applies independently to each coordinate, using the float "
					+ "rnd rounding rule. It must be positive for every ascending coordinate and negative for every "
					+ "descending coordinate. Equal coordinates accept either sign. Mixed ascending and descending "
					+ "coordinates, zero or nonfinite steps, and nonfinite bounds raise a GAML error.",
					"If both points are equal, returns that point for either valid step sign." },
			examples = { @example (
					value = "rnd ({2.0, 4.0}, {2.0, 5.0, 10.0}, 1)",
					equals = "a point with x = 2.0, y equal to 2.0, 3.0 or 4.0 and z between 0.0 and 10.0 every 1.0",
					test = false) },
			see = { "binomial", "gamma_rnd", "gauss_rnd", "lognormal_rnd", "poisson", "skew_gauss", "truncated_gauss",
					"weibull_rnd" })
	@test ("seed <- 1.0; rnd ({2.0, 4.0}, {2.0, 5.0, 10.0},1) = {2.0,5.0,5.0}")
	public static IPoint opRnd(final IScope scope, final IPoint min, final IPoint max, final Double step) {
		if (min == null || max == null) throw GamaRuntimeException.error("rnd: point bounds must not be nil", scope);
		RandomUtils.validateStep(scope, min.getX(), max.getX(), step);
		RandomUtils.validateStep(scope, min.getY(), max.getY(), step);
		RandomUtils.validateStep(scope, min.getZ(), max.getZ(), step);
		return RANDOM(scope).between(min, max, GamaPointFactory.create(step, step, step));
	}

	/** The null point. */
	static IPoint NULL_POINT = GamaPointFactory.create(0, 0, 0);

	/**
	 * Op rnd.
	 *
	 * @param scope
	 *            the scope
	 * @param max
	 *            the max
	 * @return the gama point
	 */
	@operator (
			value = "rnd",
			category = { IOperatorCategory.RANDOM },
			concept = {})
	@doc (
			usages = { @usage (
					value = "if the operand is a point, returns a point with three random float ordinates, each in the interval [0, ordinate of argument]") },
			examples = { @example (
					value = "rnd ({2.5,3, 0.0})",
					equals = "{x,y} with x in [0.0,2.0], y in [0.0,3.0], z = 0.0",
					test = false) },
			see = { "binomial", "gamma_rnd", "gauss_rnd", "lognormal_rnd", "poisson", "skew_gauss", "truncated_gauss",
					"weibull_rnd" })
	@test ("seed <- 1.0; rnd ({2.5,3, 1.0}) = {1.935030382553449,2.3551192220022856,0.5087825199078746}")
	public static IPoint opRnd(final IScope scope, final IPoint max) {
		return opRnd(scope, NULL_POINT, max);
	}

	/**
	 * Op rnd.
	 *
	 * @param scope
	 *            the scope
	 * @param max
	 *            the max
	 * @return the double
	 */
	@operator (
			value = "rnd",
			category = { IOperatorCategory.RANDOM },
			concept = { IConcept.RANDOM })
	@doc (
			usages = { @usage (
					value = "if the operand is a float, returns an uniformly distributed float random number in [0.0, to]") },
			special_cases = { "If max is 0.0, returns 0.0." },
			examples = { @example (
					value = "rnd(3.4)",
					equals = "a random float between 0.0 and 3.4",
					test = false) },
			see = { "binomial", "gamma_rnd", "gauss_rnd", "lognormal_rnd", "poisson", "skew_gauss", "truncated_gauss",
					"weibull_rnd" })
	@tests ({
			@test ("seed <- 1.0; rnd(100) = 78"),
			@test ("seed <- 1.0; rnd(0.0) = 0.0"),
			@test ("float drawn_float <- rnd(-5.0); drawn_float >= -5.0 and drawn_float <= 0.0")
	})
	public static Double opRnd(final IScope scope, final Double max) {
		return opRnd(scope, 0.0, max);
	}

	/**
	 * Op flip.
	 *
	 * @param scope
	 *            the scope
	 * @param probability
	 *            the probability
	 * @return the boolean
	 */
	@operator (
			value = "flip",
			category = { IOperatorCategory.RANDOM },
			concept = { IConcept.RANDOM })
	@doc (
			value = "true or false given the probability represented by the operand",
			usages = { @usage (
					value = "flip 0 always returns false, flip 1 true") },
			special_cases = { "flip(0.0) always returns false.", "flip(1.0) always returns true." },
			examples = { @example (
					value = "flip (0.66666)",
					equals = "2/3 chances to return true.",
					test = false) },
			see = { "rnd" })
	@tests ({
			@test ("flip(0) = false and flip(1) = true"),
			@test ("!flip(0.0)"),
			@test ("flip(1.0)"),
			// flip(1.0) is always true, flip(0.0) is always false
			@test ("flip(1.0) = true"),
			@test ("flip(0.0) = false")
	})
	public static Boolean opFlip(final IScope scope, final Double probability) {
		return probability > RANDOM(scope).between(0., 1.);
	}

	/**
	 * Op rnd choice.
	 *
	 * @param scope
	 *            the scope
	 * @param distribution
	 *            the distribution
	 * @return the integer
	 */
	@operator (
			value = "rnd_choice",
			concept = { IConcept.RANDOM })
	@doc (
			value = "returns an index of the given list with a probability following the (normalized) distribution described in the list (a form of lottery)",
			special_cases = { "The list of weights must not be empty.",
					"All weights are assumed to be non-negative; negative weights lead to undefined behavior.",
					"The weight list is normalized automatically." },
			examples = { @example (
					value = "rnd_choice([0.2,0.5,0.3])",
					equals = "2/10 chances to return 0, 5/10 chances to return 1, 3/10 chances to return 2",
					test = false) },
			see = { "rnd" })
	@test ("seed <- 1.0; rnd_choice([0.2,0.5,0.3]) = 2")
	public static Integer opRndChoice(final IScope scope, final IList distribution) {
		if (distribution != null) {
			for (Object weight : distribution) {
				if (!(weight instanceof Number))
					throw GamaRuntimeException.error("rnd_choice: weights must be numbers, not nil", scope);
			}
		}
		return RANDOM(scope).choiceIn(distribution);
	}

	/**
	 * Op rnd coice.
	 *
	 * @param <T>
	 *            the generic type
	 * @param scope
	 *            the scope
	 * @param distribution
	 *            the distribution
	 * @return the t
	 */
	@operator (
			value = "rnd_choice",
			concept = { IConcept.RANDOM },
			type = ITypeProvider.KEY_TYPE_AT_INDEX + 1)
	@doc (
			value = "returns a key from the map with a probability following the (normalized) distribution described in map values (a form of lottery)",
			examples = { @example (
					value = "rnd_choice([\"toto\"::0.2,\"tata\"::0.5,\"tonton\"::0.3])",
					equals = "2/10 chances to return \"toto\", 5/10 chances to return \"tata\", 3/10 chances to return \"tonton\"",
					test = false) },
			see = { "rnd" })
	@tests ({
			@test ("seed <- 1.0; rnd_choice([\"toto\"::0.2,\"tata\"::0.5,\"tonton\"::0.3]) = \"tonton\""),
			@test ("map<string, float> choices <- [\"A\"::0.8, \"B\"::0.2]; string result <- rnd_choice(choices); (result = \"A\" or result = \"B\")")
	})
	public static <T> T opRndCoice(final IScope scope, final IMap<T, ? extends Number> distribution) {
		return RANDOM(scope).choiceIn(distribution);
	}

	@operator (
			value = "boltzmann_distribution",
			category = { IOperatorCategory.RANDOM },
			concept = { IConcept.RANDOM },
			type = IType.MAP,
			index_type = ITypeProvider.KEY_TYPE_AT_INDEX + 1,
			content_type = IType.FLOAT)
	@doc (
			value = "Returns a map with the same keys and their Boltzmann probabilities at temperature 1.0.",
			examples = { @example (
					value = "boltzmann_distribution([\"a\"::2, \"b\"::2])",
					equals = "[\"a\"::0.5, \"b\"::0.5]",
					returnType = "map<string,float>") },
			see = { "boltzmann_choice", "rnd_choice" })
	@tests ({
			@test ("boltzmann_distribution([\"a\"::2, \"b\"::2]) = [\"a\"::0.5, \"b\"::0.5]"),
			@test ("boltzmann_distribution([1::0, 2::-2]) = boltzmann_distribution([1::0, 2::-2], 1.0)")
	})
	public static <T> IMap<T, Double> opBoltzmannDistribution(final IScope scope, final IMap<T, ? extends Number> scores) {
		return opBoltzmannDistribution(scope, scores, 1.0);
	}

	@operator (
			value = "boltzmann_distribution",
			category = { IOperatorCategory.RANDOM },
			concept = { IConcept.RANDOM },
			type = IType.MAP,
			index_type = ITypeProvider.KEY_TYPE_AT_INDEX + 1,
			content_type = IType.FLOAT)
	@doc (
			value = "Returns a map with the same keys and probabilities proportional to exp(score / temperature). A lower temperature favors higher scores more strongly.",
			special_cases = { "Scores must be finite numbers. Negative scores are allowed.",
					"The temperature must be finite and strictly positive.",
					"An empty map returns an empty map, and nil returns nil." },
			examples = { @example (
					value = "round(boltzmann_distribution([\"a\"::2, \"b\"::0], 2.0)[\"a\"] * 1000) / 1000.0",
					equals = "0.731",
					returnType = "float") },
			see = { "boltzmann_choice", "rnd_choice" })
	@tests ({
			@test ("""
					map<string, float> probabilities <- boltzmann_distribution(["a"::2, "b"::0], 2.0);
					round(probabilities["a"] * 1000) = 731 and round(probabilities["b"] * 1000) = 269"""),
			@test ("""
					string problem <- nil;
					try { map<string, float> probabilities <- boltzmann_distribution(["a"::2], 0.0); }
					catch { problem <- #current_error; }
					assert problem != nil;""")
	})
	public static <T> IMap<T, Double> opBoltzmannDistribution(final IScope scope, final IMap<T, ? extends Number> scores,
			final double temperature) {
		if (!Double.isFinite(temperature) || temperature <= 0) {
			throw GamaRuntimeException.error("The Boltzmann temperature must be finite and strictly positive", scope);
		}
		if (scores == null) return null;
		final IMap<T, Double> probabilities = GamaMapFactory.create(scores.getGamlType().getKeyType(), Types.FLOAT,
				scores.size());
		double max = Double.NEGATIVE_INFINITY;
		for (final var entry : scores.entrySet()) {
			final Object value = entry.getValue();
			if (!(value instanceof Number score) || !Double.isFinite(score.doubleValue())) {
				throw GamaRuntimeException.error("Boltzmann scores must be finite numbers", scope);
			}
			final double numericScore = score.doubleValue();
			max = Math.max(max, numericScore);
			probabilities.put(entry.getKey(), numericScore);
		}
		double total = 0;
		for (final var entry : probabilities.entrySet()) {
			final double score = entry.getValue();
			// Shift by the maximum before exponentiation. Scale first if subtracting extreme scores overflows.
			final double difference = score - max;
			final double exponent = Double.isFinite(difference) ? difference / temperature
					: score / temperature - max / temperature;
			final double weight = Math.exp(exponent);
			entry.setValue(weight);
			total += weight;
		}
		for (final var entry : probabilities.entrySet()) {
			entry.setValue(entry.getValue() / total);
		}
		return probabilities;
	}

	@operator (
			value = "boltzmann_choice",
			category = { IOperatorCategory.RANDOM },
			concept = { IConcept.RANDOM },
			type = ITypeProvider.KEY_TYPE_AT_INDEX + 1)
	@doc (
			value = "Draws a key from a map of scores using their Boltzmann probabilities at temperature 1.0.",
			examples = { @example (
					value = "boltzmann_choice([\"a\"::2])",
					equals = "\"a\"",
					returnType = "string") },
			see = { "boltzmann_distribution", "rnd_choice" })
	@test ("boltzmann_choice([\"a\"::2]) = \"a\"")
	public static <T> T opBoltzmannChoice(final IScope scope, final IMap<T, ? extends Number> scores) {
		return opBoltzmannChoice(scope, scores, 1.0);
	}

	@operator (
			value = "boltzmann_choice",
			category = { IOperatorCategory.RANDOM },
			concept = { IConcept.RANDOM },
			type = ITypeProvider.KEY_TYPE_AT_INDEX + 1)
	@doc (
			value = "Draws a key from a map of scores with probabilities given by boltzmann_distribution at the specified temperature. The draw uses the simulation's random seed.",
			special_cases = { "Scores must be finite numbers. Negative scores are allowed.",
					"The temperature must be finite and strictly positive.",
					"An empty map or nil returns nil." },
			examples = { @example (
					value = "boltzmann_choice([\"a\"::2, \"b\"::0], 0.001)",
					equals = "\"a\"",
					returnType = "string") },
			see = { "boltzmann_distribution", "rnd_choice" })
	@tests ({
			@test ("boltzmann_choice([\"a\"::2, \"b\"::0], 0.001) = \"a\""),
			@test ("""
					string previous_rng <- rng;
					float previous_seed <- seed;
					rng <- "java";
					seed <- 11.0;
					string default_choice <- boltzmann_choice(["a"::2, "b"::0]);
					seed <- 11.0;
					string warmer_choice <- boltzmann_choice(["a"::2, "b"::0], 2.0);
					rng <- previous_rng;
					seed <- previous_seed;
					default_choice = "a" and warmer_choice = "b"
					""")
	})
	public static <T> T opBoltzmannChoice(final IScope scope, final IMap<T, ? extends Number> scores,
			final double temperature) {
		return opRndCoice(scope, opBoltzmannDistribution(scope, scores, temperature));
	}

	/**
	 * Op sample.
	 *
	 * @param scope
	 *            the scope
	 * @param x
	 *            the x
	 * @param nb
	 *            the nb
	 * @param replacement
	 *            the replacement
	 * @return the i list
	 */
	@no_fuzz_test ("never returns or exhausts the memory with extreme values (found by fuzzing)")
	@operator (
			value = "sample",
			type = ITypeProvider.TYPE_AT_INDEX + 1,
			content_type = ITypeProvider.CONTENT_TYPE_AT_INDEX + 1,
			category = { IOperatorCategory.RANDOM },
			concept = { IConcept.RANDOM })
	@doc (
			value = "takes a sample of the specified size from the elements of x using either with or without replacement",
			examples = { @example (
					value = "sample([2,10,1],2,false)",
					equals = "[10,1]",
					test = false) })
	@test ("""
			seed <- 1.0; \
			list l1 <- sample([2,10,1],2,false);\r
					list l2 <-  [1,10];\
			l1 = l2""")
	public static IList opSample(final IScope scope, final IList x, final int nb, final boolean replacement) {
		if (nb < 0.0) throw GamaRuntimeException
				.create(new RuntimeException("The number of elements of the sample should be positive."), scope);
		final int n = x.size();
		if (nb == 0 || n == 0) return GamaListFactory.create(x.getGamlType().getContentType(), 0);
		final int count = replacement ? nb : Math.min(nb, n);
		final IList result = GamaListFactory.create(x.getGamlType().getContentType(), count);
		final IRandom rand = RANDOM(scope);
		if (replacement) {
			for (int k = 0; k < count; k++) { result.add(x.get(rand.between(0, n - 1))); }
			return result;
		}
		if (n <= 32) {
			final IList source = x.copy(scope);
			while (result.size() < count && !source.isEmpty()) {
				result.add(source.remove(rand.between(0, source.size() - 1)));
			}
			return result;
		}
		// O(N + count log N) Fenwick tree preserving exact index-order semantics of ArrayList.remove(i)
		final int[] bit = new int[n + 1];
		for (int i = 1; i <= n; i++) {
			bit[i]++;
			final int p = i + (i & -i);
			if (p <= n) { bit[p] += bit[i]; }
		}
		final int highestBit = Integer.highestOneBit(n);
		for (int drawn = 0; drawn < count; drawn++) {
			int target = rand.between(0, n - drawn - 1) + 1;
			int idx = 0;
			for (int step = highestBit; step > 0; step >>= 1) {
				final int next = idx + step;
				if (next <= n && bit[next] < target) {
					idx = next;
					target -= bit[next];
				}
			}
			final int chosen = idx + 1;
			result.add(x.get(chosen - 1));
			for (int i = chosen; i <= n; i += i & -i) { bit[i]--; }
		}
		return result;
	}

	/**
	 * Op sample.
	 *
	 * @param scope
	 *            the scope
	 * @param x
	 *            the x
	 * @param nb
	 *            the nb
	 * @param replacement
	 *            the replacement
	 * @param weights
	 *            the weights
	 * @return the i list
	 */
	@no_fuzz_test ("never returns or exhausts the memory with extreme values (found by fuzzing)")
	@operator (
			value = "sample",
			type = ITypeProvider.TYPE_AT_INDEX + 1,
			content_type = ITypeProvider.CONTENT_TYPE_AT_INDEX + 1,
			category = { IOperatorCategory.RANDOM },
			concept = {})
	@doc (
			value = "takes a sample of the specified size from the elements of x using either with or without replacement with given weights",
			examples = { @example (
					value = "sample([2,10,1],2,false,[0.1,0.7,0.2])",
					equals = "[10,2]",
					test = false) })
	@test ("""
			seed <- 1.0;\r
					list l1 <- sample([2,10,1],2,false,[0.1,0.7,0.2]);\r
					list l2 <-  [10,1];\r
					l1 = l2\s""")
	public static IList opSample(final IScope scope, final IList x, final int nb, final boolean replacement,
			final IList weights) {
		if (weights == null) return opSample(scope, x, nb, replacement);
		if (nb < 0.0) throw GamaRuntimeException
				.create(new RuntimeException("The number of elements of the sample should be positive."), scope);
		final int n = x.size();
		if (weights.size() != n) throw GamaRuntimeException.create(
				new RuntimeException("The number of weights should be equal to the number of elements of the source."),
				scope);
		if (nb == 0 || n == 0) return GamaListFactory.create(x.getGamlType().getContentType(), 0);
		final int count = replacement ? nb : Math.min(nb, n);
		final IList result = GamaListFactory.create(x.getGamlType().getContentType(), count);
		if (n <= 16 || replacement) {
			final IList source = replacement ? x : x.copy(scope);
			final IList weights_s = replacement ? weights : weights.copy(scope);
			while (result.size() < count && !source.isEmpty()) {
				final int i = opRndChoice(scope, weights_s);
				if (replacement) {
					result.add(source.get(i));
				} else {
					result.add(source.remove(i));
					weights_s.remove(i);
				}
			}
			return result;
		}
		// O(N + count log N) weighted Fenwick tree without replacement
		final double[] w = new double[n];
		final double[] bit = new double[n + 1];
		double totalWeight = 0.0;
		for (int i = 0; i < n; i++) {
			final double wi = Cast.asFloat(scope, weights.get(i));
			if (wi < 0.0) throw GamaRuntimeException.error("Weights in sample must be non-negative", scope);
			w[i] = wi;
			totalWeight += wi;
			final int bi = i + 1;
			bit[bi] += wi;
			final int p = bi + (bi & -bi);
			if (p <= n) { bit[p] += bit[bi]; }
		}
		final IRandom rand = RANDOM(scope);
		final int highestBit = Integer.highestOneBit(n);
		for (int drawn = 0; drawn < count; drawn++) {
			if (totalWeight <= 0.0) {
				// Fallback if remaining weights are all zero: pick first remaining element
				for (int j = 0; j < n; j++) {
					if (w[j] >= 0.0) {
						result.add(x.get(j));
						w[j] = -1.0;
						break;
					}
				}
				continue;
			}
			double target = rand.next() * totalWeight;
			int idx = 0;
			for (int step = highestBit; step > 0; step >>= 1) {
				final int next = idx + step;
				if (next <= n && bit[next] <= target) {
					idx = next;
					target -= bit[next];
				}
			}
			int chosen = Math.min(idx, n - 1);
			while (chosen < n && w[chosen] <= 0.0) { chosen++; }
			if (chosen >= n) {
				chosen = idx;
				while (chosen >= 0 && w[chosen] <= 0.0) { chosen--; }
			}
			result.add(x.get(chosen));
			final double wi = w[chosen];
			w[chosen] = -1.0;
			totalWeight -= wi;
			for (int i = chosen + 1; i <= n; i += i & -i) { bit[i] -= wi; }
		}
		return result;
	}

	/** The supply. */
	// this contains all the numbers between 0 and 255, these are put in a random order depending upon the seed
	private final static short SUPPLY[] = IntStreamEx.rangeClosed(0, 255).toShortArray();

	/** The gradient. */
	private final static int GRADIENT[] =
			{ 1, 1, -1, 1, 1, -1, -1, -1, 1, 0, -1, 0, 1, 0, -1, 0, 0, 1, 0, -1, 0, 1, 0, -1 };

	/** The Constant F2. */
	// Skewing and unskewing factors for 2, 3, and 4 dimensions
	private static final double F2 = 0.5 * (Math.sqrt(3.0) - 1.0);

	/** The Constant G2. */
	private static final double G2 = (3.0 - Math.sqrt(3.0)) / 6.0;

	/**
	 * Generate terrain.
	 *
	 * @param scope
	 *            the scope
	 * @param seed
	 *            the seed
	 * @param width
	 *            the width
	 * @param height
	 *            the height
	 * @param details
	 *            the details
	 * @param smoothness
	 *            the smoothness
	 * @param scattering
	 *            the scattering
	 * @return the i field
	 */
	@operator (
			value = "generate_terrain")
	@doc ("""
			This operator allows to generate a pseudo-terrain using a simplex noise generator. Its usage is kept simple: it takes first a seed (random or not), then the dimensions \
			(width and height) of the field to generate, then a level (between 0 and 1) of details (which actually determines the number of passes to make)\
			, then the value (between 0 and 1) of smoothess, with 0 being completely rought and 1 super smooth, and finally the value (between 0 and 1) of \
			scattering, with 0 building maps in 'one piece' and 1 completely scattered ones.""")
	@no_test
	public static IField generateTerrain(final IScope scope, final int seed, final int width, final int height,
			final double details, final double smoothness, final double scattering) {

		IRandom rand = new RandomUtils((double) seed, IKeyword.MERSENNE);
		final short p[] = SUPPLY.clone();
		rand.shuffleInPlace(p);

		// Permutations
		final short perm[] = new short[512];
		final short permMod12[] = new short[512];

		for (int i = 0; i < 512; i++) {
			short s = p[i & 255];
			perm[i] = s;
			permMod12[i] = (short) (s % 12);
		}
		// smoothness between 0 (very rough) to 1 (very smooth)
		double roughness = smoothness <= 0 ? 1 : smoothness >= 1 ? 0 : 1 - smoothness;
		// scattering between 0 (in one piece) to 1 (completely scattered)
		double scale = scattering <= 0 ? 0.0001 : scattering >= 1 ? 0.01 : scattering / 100d;
		// details between 0 (1 octave) and 1 (10 octaves)
		int octaves = details < 0.1 ? 1 : details >= 1 ? 10 : (int) (details * 10);
		IField result = GamaMatrixFactory.createFieldWithSize(scope, width, height);
		double[] totalNoise = result.getMatrix();
		double layerWeight = 1d;
		double weightSum = 0d;
		double n0, n1, n2; // Noise contributions from the three corners
		int i1, j1; // Offsets for second (middle) corner of simplex in (i,j) coords
		for (int octave = 0; octave < octaves; octave++) {
			// Calculate single layer/octave of simplex noise, then add it to total noise
			for (int x = 0; x < width; x++) {
				for (int y = 0; y < height; y++) {
					double xin = x * scale, yin = y * scale;
					// Skew the input space to determine which simplex cell we're in
					double s = (xin + yin) * F2; // Hairy factor for 2D
					int i = Maths.floor(xin + s), j = Maths.floor(yin + s);
					double t = (i + j) * G2, X0 = i - t, Y0 = j - t, x0 = xin - X0, y0 = yin - Y0;
					// For the 2D case, the simplex shape is an equilateral triangle.
					// Determine which simplex we are in.
					if (x0 > y0) {
						i1 = 1;
						j1 = 0;
					} // lower triangle, XY order: (0,0)->(1,0)->(1,1)
					else {
						i1 = 0;
						j1 = 1;
					} // upper triangle, YX order: (0,0)->(0,1)->(1,1)
					double x1 = x0 - i1 + G2, y1 = y0 - j1 + G2, x2 = x0 - 1.0 + 2.0 * G2, y2 = y0 - 1.0 + 2.0 * G2;
					// Work out the hashed gradient indices of the three simplex corners
					int ii = i & 255, jj = j & 255, gi0 = permMod12[ii + perm[jj]],
							gi1 = permMod12[ii + i1 + perm[jj + j1]], gi2 = permMod12[ii + 1 + perm[jj + 1]];
					// Calculate the contribution from the three corners
					double t0 = 0.5 - x0 * x0 - y0 * y0;
					if (t0 < 0) {
						n0 = 0.0;
					} else {
						t0 *= t0;
						n0 = t0 * t0 * (GRADIENT[gi0] * x0 + GRADIENT[gi0 + 1] * y0);
					}
					double t1 = 0.5 - x1 * x1 - y1 * y1;
					if (t1 < 0) {
						n1 = 0.0;
					} else {
						t1 *= t1;
						n1 = t1 * t1 * (GRADIENT[gi1] * x1 + GRADIENT[gi1 + 1] * y1);
					}
					double t2 = 0.5 - x2 * x2 - y2 * y2;
					if (t2 < 0) {
						n2 = 0.0;
					} else {
						t2 *= t2;
						n2 = t2 * t2 * (GRADIENT[gi2] * x2 + GRADIENT[gi2 + 1] * y2);
					}
					// Add contributions from each corner to get the final noise value.
					// The result is scaled to return values in the interval [-1,1].
					totalNoise[y * width + x] += 70.0 * (n0 + n1 + n2) * layerWeight;
				}
			}
			// Increase variables with each incrementing octave
			scale *= 2;
			weightSum += layerWeight;
			layerWeight *= roughness;
		}
		for (int x = 0; x < totalNoise.length; x++) { totalNoise[x] /= weightSum; }
		return result;
	}

}
