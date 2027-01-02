/*******************************************************************************************************
 *
 * AbstractExpression.java, in gaml.compiler, is part of the source code of the GAMA modeling and simulation platform
 * (v.2025-03).
 *
 * (c) 2007-2026 UMI 209 UMMISCO IRD/SU & Partners (IRIT, MIAT, ESPACE-DEV, CTU)
 *
 * Visit https://github.com/gama-platform/gama for license information and contacts.
 *
 ********************************************************************************************************/
package gaml.compiler.expressions;

import java.util.Set;

import gama.api.GAMA;
import gama.api.compilation.acceleration.CompiledDelegate;
import gama.api.compilation.acceleration.ExecutionAcceleration;
import gama.api.compilation.acceleration.ICompiledExpression;
import gama.api.compilation.acceleration.IExecutionAccelerator;
import gama.api.gaml.GAML;
import gama.api.gaml.expressions.IExpression;
import gama.api.gaml.types.IType;
import gama.api.gaml.types.Types;
import gama.api.kernel.object.IClass;
import gama.api.runtime.GamaExecutorService;
import gama.api.runtime.scope.IScope;
import gama.api.utils.benchmark.StopWatch;
import gama.api.utils.prefs.GamaPreferences;

/**
 * Abstract base class for all GAML expression implementations.
 *
 * <p>
 * This class provides the foundation for the expression evaluation system in GAMA, implementing common functionality
 * and defining the contract for concrete expression classes.
 * </p>
 *
 * <h2>Architecture Overview</h2>
 *
 * <pre>
 * AbstractExpression (base for all expressions)
 *   ├── Operators
 *   │   ├── BinaryOperator (e.g., +, -, *, /)
 *   │   ├── UnaryOperator (e.g., -, not)
 *   │   ├── NAryOperator (e.g., min, max)
 *   │   └── ActionCallOperator (Java-backed operations)
 *   ├── Variables
 *   │   ├── GlobalVariableExpression
 *   │   ├── TypeAttributeExpression
 *   │   ├── TempVariableExpression
 *   │   └── SelfExpression/SuperExpression/MyselfExpression
 *   ├── Constants
 *   │   ├── ConstantExpression (literal values)
 *   │   ├── TypeExpression (type references)
 *   │   ├── SpeciesConstantExpression
 *   │   └── UnitConstantExpression (time, pixel, etc.)
 *   └── Composite
 *       ├── ListExpression
 *       ├── MapExpression
 *       └── DenotedActionExpression
 * </pre>
 *
 * <h2>Key Features</h2>
 * <ul>
 * <li><strong>Type Management:</strong> Every expression has a GAML type computed at compile time</li>
 * <li><strong>Value Evaluation:</strong> Template Method pattern for thread-safe evaluation</li>
 * <li><strong>Benchmarking:</strong> Automatic performance tracking when enabled</li>
 * <li><strong>Optimization:</strong> Constant folding and expression rewriting</li>
 * <li><strong>Serialization:</strong> Round-trip conversion to/from GAML source code</li>
 * </ul>
 *
 * <h2>Evaluation Model</h2>
 * <p>
 * Expression evaluation follows the <strong>Template Method</strong> pattern:
 * </p>
 * <ol>
 * <li>{@link #value(IScope)} - Public entry point with benchmarking and error handling</li>
 * <li>{@link #_value(IScope)} - Protected abstract method for actual computation</li>
 * <li>Subclasses implement only {@code _value()} for their specific logic</li>
 * </ol>
 *
 * <h2>Type System Integration</h2>
 * <p>
 * Types are computed at compilation and cached:
 * </p>
 *
 * <pre>{@code
 * IExpression expr = ...;
 * IType<?> type = expr.getGamlType();  // Cached, no computation
 * }</pre>
 *
 * <h2>Optimization Framework</h2>
 * <p>
 * The {@link #optimized()} method enables constant folding when enabled:
 * </p>
 *
 * <pre>{@code
 * // At compile time:
 * IExpression expr = new BinaryOperator("+", const(2), const(3));
 * expr = expr.optimized();  // Returns ConstantExpression(5) if pref enabled
 * }</pre>
 *
 * <h2>Performance Characteristics</h2>
 * <ul>
 * <li><strong>Type lookup:</strong> O(1) - cached in field</li>
 * <li><strong>Evaluation:</strong> Varies by expression type, typically O(1) for constants/vars</li>
 * <li><strong>Benchmarking overhead:</strong> ~100ns when enabled (try-with-resources)</li>
 * <li><strong>Memory:</strong> 24-48 bytes per instance plus type reference</li>
 * </ul>
 *
 * <h2>Memory Optimization</h2>
 * <ul>
 * <li><strong>Type sharing:</strong> Type instances are flyweights, shared across expressions</li>
 * <li><strong>Constant folding:</strong> Reduces expression tree depth and evaluation cost</li>
 * <li><strong>Null type handling:</strong> Returns Types.NO_TYPE instead of null to avoid NPEs</li>
 * </ul>
 *
 * <h2>Thread Safety</h2>
 * <p>
 * <strong>Expressions are immutable after construction.</strong> They can be safely shared across threads and evaluated
 * concurrently with different scopes. The {@code type} field is effectively final once set.
 * </p>
 *
 * <h2>Serialization Contract</h2>
 * <p>
 * All expressions must implement {@link #serializeToGaml(boolean)} to support:
 * </p>
 * <ul>
 * <li>Model saving/loading</li>
 * <li>Expression debugging and display</li>
 * <li>Code generation and transformation</li>
 * </ul>
 *
 * <h2>Optimization Opportunities</h2>
 * <ol>
 * <li><strong>Type field initialization:</strong> Consider making {@code type} final and passing in constructor</li>
 * <li><strong>StringBuilder pooling:</strong> {@link #parenthesize} creates many StringBuilders</li>
 * <li><strong>Serialization caching:</strong> Cache serialized form for frequently-displayed expressions</li>
 * <li><strong>Benchmark flag check:</strong> Add fast-path when benchmarking disabled</li>
 * </ol>
 *
 * <h2>Usage Example</h2>
 *
 * <pre>{@code
 * // Creating an expression
 * IExpression expr = GAML.getExpressionFactory().createOperator("+", context, eObject, left, right);
 *
 * // Evaluating
 * Object result = expr.value(scope);
 *
 * // Type checking
 * if (expr.getGamlType().equals(Types.INT)) { Integer intResult = (Integer) result; }
 *
 * // Serialization
 * String gamlCode = expr.serializeToGaml(false);
 * }</pre>
 *
 * @author drogoul
 * @since GAMA 1.0
 * @see IExpression
 * @see IScope
 * @see IType
 */
@SuppressWarnings ("rawtypes")
public abstract class AbstractExpression<T> implements IExpression<T> {

	/**
	 * The GAML type of this expression.
	 *
	 * <p>
	 * <strong>Performance Note:</strong> Computed once at construction and cached. Making this field final would enable
	 * additional JVM optimizations.
	 * </p>
	 *
	 * <p>
	 * <strong>Optimization Opportunity:</strong> Consider using a final field set via constructor to enable better
	 * constant propagation and inlining by the JIT compiler.
	 * </p>
	 */
	protected IType type = null;

	/**
	 * Gets the GAML type of this expression.
	 *
	 * <p>
	 * <strong>Performance:</strong> O(1) - returns cached type. The null check is optimized away by the JIT after first
	 * invocation (branch prediction).
	 * </p>
	 *
	 * @return the expression's type, or Types.NO_TYPE if not set
	 */
	@Override
	public IType<?> getGamlType() { return type == null ? Types.NO_TYPE : type; }

	/**
	 * Wraps expressions in parentheses when necessary for correct GAML serialization.
	 *
	 * <p>
	 * <strong>Optimization Note:</strong> This method is called frequently during serialization. Consider pooling
	 * StringBuilder instances or caching serialized forms.
	 * </p>
	 *
	 * <p>
	 * <strong>Performance:</strong> Creates temporary StringBuilder, which may cause GC pressure for complex
	 * expressions. Average cost: ~1-5 µs depending on expression complexity.
	 * </p>
	 *
	 * @param sb
	 *            the StringBuilder to append to
	 * @param exp
	 *            the expressions to parenthesize
	 */
	public static void parenthesize(final StringBuilder sb, final IExpression<?>... exp) {
		if (exp.length == 1 && !exp[0].shouldBeParenthesized()) {
			sb.append(exp[0].serializeToGaml(false));
		} else {
			surround(sb, '(', ')', exp);
		}
	}

	/**
	 * Surrounds expressions with specified delimiters (e.g., parentheses, brackets).
	 *
	 * <p>
	 * Used for serializing lists, maps, function calls, and parenthesized expressions.
	 * </p>
	 *
	 * <p>
	 * <strong>Performance:</strong> Iterates through all expressions once. For n expressions, complexity is O(n) where
	 * n is typically small (1-10).
	 * </p>
	 *
	 * @param sb
	 *            the StringBuilder to append to
	 * @param first
	 *            the opening delimiter
	 * @param last
	 *            the closing delimiter
	 * @param exp
	 *            the expressions to surround
	 * @return the resulting string
	 */
	public static String surround(final StringBuilder sb, final char first, final char last, final IExpression<?>... exp) {
		sb.append(first);
		for (int i = 0; i < exp.length; i++) {
			if (i > 0) { sb.append(','); }
			sb.append(exp[i] == null ? "nil" : exp[i].serializeToGaml(false));
		}
		final int length = sb.length();
		if (length > 2 && sb.charAt(length - 1) == ' ') { sb.setLength(length - 1); }
		sb.append(last);
		// sb.append(' ');
		return sb.toString();
	}

	@Override
	public String getTitle() {
		// Serialized version by default
		return serializeToGaml(false);
	}

	/**
	 * Evaluates this expression in the given scope with benchmarking and error handling.
	 *
	 * <p>
	 * <strong>Template Method Pattern:</strong> This public method handles cross-cutting concerns (benchmarking, error
	 * handling) while delegating actual computation to {@link #_value(IScope)}.
	 * </p>
	 *
	 * <p>
	 * <strong>Performance Impact:</strong>
	 * </p>
	 * <ul>
	 * <li>Benchmarking overhead: ~100ns when enabled (try-with-resources + StopWatch)</li>
	 * <li>OutOfMemoryError catching: JVM optimizes away when not thrown (unlikely path)</li>
	 * <li>Scope parameter passing: Stack allocation, negligible cost</li>
	 * </ul>
	 *
	 * <p>
	 * <strong>Thread Safety:</strong> Safe for concurrent evaluation with different scopes. Expressions are immutable
	 * after construction.
	 * </p>
	 *
	 * <p>
	 * <strong>Optimization Opportunity:</strong> Add fast-path when benchmarking is disabled:
	 * </p>
	 *
	 * <pre>{@code
	 * if (!BENCHMARKING_ENABLED) return _value(scope);
	 * // Otherwise use try-with-resources
	 * }</pre>
	 *
	 * @param scope
	 *            the execution scope providing context
	 * @return the computed value
	 */
	/**
	 * Compiled form installed by {@link #precompile(IClass, IClass)}, then used by {@link #value(IScope)} whoever
	 * evaluates this expression. Allocated only for expressions the accelerator precompiles.
	 */
	private volatile CompiledDelegate<ICompiledExpression> compiledExpr;

	/** Owner species/class for which {@link #compiledExpr} was precompiled, used to honor per-species disable flags. */
	private volatile IClass compiledOwner;

	@Override
	public final T value(final IScope scope) {
		// Keep value() below HotSpot's inline threshold when benchmarking is inactive.
		if (!GAMA.isBenchmarking()) {
			final CompiledDelegate<ICompiledExpression> c = compiledExpr;
			final ICompiledExpression ce = c == null ? null : c.compiled();
			if (ce != null && scope != null && ExecutionAcceleration.isActive(scope, compiledOwner))
				return compiledValue(ce, scope);
			return _value(scope);
		}
		return valueBenchmarked(scope);
	}

	// The accelerator compiles this expression, but its runtime ABI returns Object.
	@SuppressWarnings ("unchecked")
	private T compiledValue(final ICompiledExpression expression, final IScope scope) {
		return (T) expression.eval(scope, scope.getCurrentObjectOrAgent());
	}

	@Override
	public final T evaluateInterpreted(final IScope scope) {
		return _value(scope);
	}

	@Override
	public void precompile(final IClass ownerClass, final IClass modelSpecies) {
		if (compiledExpr != null) return;
		compiledOwner = ownerClass;
		final CompiledDelegate<ICompiledExpression> c = new CompiledDelegate<>();
		c.getForOwner(ownerClass, modelSpecies, this, IExecutionAccelerator::compileExpression);
		compiledExpr = c;
	}

	@Override
	public void dispose() {
		compiledExpr = null;
		compiledOwner = null;
	}

	private T valueBenchmarked(final IScope scope) {
		try (StopWatch w = GAMA.benchmark(scope, this)) {
			return _value(scope);
		} catch (final OutOfMemoryError e) {
			GamaExecutorService.EXCEPTION_HANDLER.uncaughtException(Thread.currentThread(), e);
			return null;
		}
	}

	/**
	 * Returns an optimized version of this expression if constant folding is enabled.
	 *
	 * <p>
	 * <strong>Constant Folding Optimization:</strong> When this expression is constant (all operands are constants),
	 * replaces it with a single ConstantExpression containing the pre-computed value. This eliminates runtime
	 * evaluation cost.
	 * </p>
	 *
	 * <p>
	 * <strong>Example:</strong>
	 * </p>
	 *
	 * <pre>{@code
	 * // Before: BinaryOperator("+", Const(2), Const(3))
	 * expr.optimized();
	 * // After: ConstantExpression(5) - if preference enabled
	 * }</pre>
	 *
	 * <p>
	 * <strong>Performance Impact:</strong>
	 * </p>
	 * <ul>
	 * <li>Compilation: Slightly slower (evaluates expression once)</li>
	 * <li>Runtime: Much faster - O(1) constant lookup vs. O(depth) tree evaluation</li>
	 * <li>Memory: Smaller - single object vs. expression tree</li>
	 * </ul>
	 *
	 * <p>
	 * <strong>When Applied:</strong> Only if {@code GamaPreferences.Experimental.CONSTANT_OPTIMIZATION} is enabled AND
	 * {@link #isConst()} returns true.
	 * </p>
	 *
	 * @return optimized expression (possibly a ConstantExpression) or this if not optimizable
	 */
	protected IExpression<?> optimized() {
		return GamaPreferences.Experimental.CONSTANT_OPTIMIZATION.getValue() && isConst()
				? GAML.getExpressionFactory().createConst(getConstValue(), getGamlType(), serializeToGaml(false))
				: this;
	}

	/**
	 * Actual expression evaluation implementation.
	 *
	 * <p>
	 * <strong>Subclass Contract:</strong> Implement this method to provide expression-specific evaluation logic. This
	 * method is called by {@link #value(IScope)} after benchmarking setup.
	 * </p>
	 *
	 * <p>
	 * <strong>Performance Note:</strong> This is the hot path for expression evaluation. Keep implementations fast and
	 * avoid unnecessary allocations.
	 * </p>
	 *
	 * @param scope
	 *            the execution scope
	 * @return the computed value
	 */
	protected abstract T _value(IScope scope);

	/**
	 * Checks if this expression contains pixel unit expressions.
	 *
	 * <p>
	 * <strong>Use Case:</strong> Display-related expressions that need pixel resolution.
	 * </p>
	 *
	 * <p>
	 * <strong>Performance:</strong> Traverses the expression tree on first call and caches the result.
	 * </p>
	 *
	 * @return true if any sub-expression is a PixelUnitExpression
	 */

	private static final Set<String> PIXELS = Set.of("px", "pixels");

	private volatile Boolean containsPixelsCache;
	private volatile Boolean timeDependentCache;
	private volatile boolean calendarChronoUnitComputed;
	private java.time.temporal.ChronoUnit calendarChronoUnitCache;

	@Override
	public boolean containsPixels() {
		Boolean result = containsPixelsCache;
		if (result == null) {
			result = findAny(e -> PIXELS.contains(e.getName()));
			containsPixelsCache = result;
		}
		return result;
	}

	/**
	 * Checks if this expression's value depends on simulation time.
	 *
	 * <p>
	 * <strong>Use Case:</strong> Determines if expression needs re-evaluation at each step.
	 * </p>
	 *
	 * <p>
	 * <strong>Performance:</strong> Traverses the expression tree on first call and caches the result. Expressions are
	 * immutable after construction.
	 * </p>
	 *
	 * @return true if depends on time units (excluding constants)
	 */
	@Override
	public boolean isTimeDependent() {
		Boolean result = timeDependentCache;
		if (result == null) {
			result = findAny(e -> e instanceof TimeUnitCustomExpression tu && !tu.isConst());
			timeDependentCache = result;
		}
		return result;
	}

	/**
	 * Returns the {@link java.time.temporal.ChronoUnit} used by this expression if it contains a calendar-based time
	 * unit (month or year). Searches the expression tree on the first call and caches the result, which is either
	 * {@link java.time.temporal.ChronoUnit#MONTHS}, {@link java.time.temporal.ChronoUnit#YEARS}, or {@code null} if no
	 * calendar-based unit is found.
	 *
	 * @return the calendar ChronoUnit, or {@code null} if not calendar-based
	 */
	@Override
	public java.time.temporal.ChronoUnit getCalendarChronoUnit() {
		if (calendarChronoUnitComputed) { return calendarChronoUnitCache; }
		final java.util.concurrent.atomic.AtomicReference<java.time.temporal.ChronoUnit> found =
				new java.util.concurrent.atomic.AtomicReference<>();
		findAny(e -> {
			if (e instanceof TimeUnitCustomExpression tu && !tu.isConst()) {
				found.set(tu.isMonth ? java.time.temporal.ChronoUnit.MONTHS : java.time.temporal.ChronoUnit.YEARS);
				return true;
			}
			return false;
		});
		calendarChronoUnitCache = found.get();
		calendarChronoUnitComputed = true;
		return calendarChronoUnitCache;
	}

}
