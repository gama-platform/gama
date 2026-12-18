
/*******************************************************************************************************
 *
 * GamlExpressionFactory.java, in gaml.compiler, is part of the source code of the GAMA modeling and simulation platform
 * (v.2025-03).
 *
 * (c) 2007-2026 UMI 209 UMMISCO IRD/SU & Partners (IRIT, MIAT, ESPACE-DEV, CTU)
 *
 * Visit https://github.com/gama-platform/gama for license information and contacts.
 *
 ********************************************************************************************************/
package gaml.compiler.expressions;

import static com.google.common.collect.Iterables.any;

import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.List;
import java.util.Map;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicReference;

import org.eclipse.emf.ecore.EObject;

import com.google.common.cache.Cache;
import com.google.common.cache.CacheBuilder;
import com.google.common.cache.CacheStats;

import gama.annotations.constants.IKeyword;
import gama.api.GAMA;
import gama.api.compilation.artefacts.IArtefact;
import gama.api.compilation.descriptions.IActionDescription;
import gama.api.compilation.descriptions.IDescription;
import gama.api.compilation.descriptions.IModelDescription;
import gama.api.compilation.descriptions.ISpeciesDescription;
import gama.api.compilation.descriptions.ITypeDescription;
import gama.api.compilation.descriptions.IVarDescriptionProvider;
import gama.api.compilation.factories.IExpressionFactory;
import gama.api.compilation.validation.Assert;
import gama.api.constants.IGamlIssue;
import gama.api.exceptions.GamaRuntimeException;
import gama.api.gaml.GAML;
import gama.api.gaml.expressions.IExpression;
import gama.api.gaml.expressions.IExpressionDescription;
import gama.api.gaml.expressions.IVarExpression;
import gama.api.gaml.statements.IStatement;
import gama.api.gaml.symbols.Arguments;
import gama.api.gaml.types.IType;
import gama.api.gaml.types.Signature;
import gama.api.gaml.types.Types;
import gama.api.kernel.agent.IAgent;
import gama.api.kernel.species.ISpecies;
import gama.api.runtime.scope.IExecutionContext;
import gama.api.runtime.scope.IScope;
import gama.api.runtime.scope.InScope;
import gama.api.types.date.GamaDateFactory;
import gama.api.types.geometry.GamaPointFactory;
import gama.api.ui.IGamaView;
import gama.api.ui.IOutput;
import gama.api.ui.displays.IDisplaySurface;
import gama.api.ui.displays.IGraphics;
import gama.api.ui.layers.LayerCoordinates;
import gama.api.ui.layers.UserInputEvent;
import gama.dev.DEBUG;
import gaml.compiler.descriptions.ConstantExpressionDescription;
import gaml.compiler.factories.ExpressionDescriptionFactory;
import gaml.compiler.prototypes.OperatorArtefact;
import gaml.compiler.resource.GamlSyntheticResourcesServices;

/**
 * A factory for creating GamlExpression objects with optimized performance, memory management, and comprehensive
 * documentation.
 *
 * <h2>Overview</h2> This factory is the central point for creating all types of GAML expressions including operators,
 * constants, variables, lists, maps, and type expressions. It implements thread-safe singleton pattern and provides
 * extensive caching for improved performance.
 *
 * <h2>Key Features</h2>
 * <ul>
 * <li><b>Performance Optimization:</b> Three-level Guava Cache system for operator signature matching</li>
 * <li><b>Memory Management:</b> Automatic cache eviction with configurable TTL</li>
 * <li><b>Thread Safety:</b> AtomicReference-based singleton with thread-local parser instances</li>
 * <li><b>Type Coercion:</b> Automatic type conversion (int ↔ float) with warnings</li>
 * <li><b>Signature Matching:</b> Sophisticated algorithm with distance calculation and varArg support</li>
 * <li><b>Monitoring:</b> Built-in cache statistics and performance metrics</li>
 * </ul>
 *
 * <h2>Cache Configuration</h2>
 * <table border="1">
 * <tr>
 * <th>Cache</th>
 * <th>Max Size</th>
 * <th>Expiration</th>
 * <th>Purpose</th>
 * </tr>
 * <tr>
 * <td>Operator Cache</td>
 * <td>1000</td>
 * <td>30 min</td>
 * <td>Operator signature mappings</td>
 * </tr>
 * <tr>
 * <td>Exact Operator Cache</td>
 * <td>10000</td>
 * <td>1 hour</td>
 * <td>Exact signature match results</td>
 * </tr>
 * <tr>
 * <td>Signature Match Cache</td>
 * <td>10000</td>
 * <td>1 hour</td>
 * <td>Signature compatibility results</td>
 * </tr>
 * </table>
 *
 * <h2>Usage Example</h2>
 *
 * <pre>
 * GamlExpressionFactory factory = GamlExpressionFactory.getInstance();
 * IExpression expr = factory.createOperator("+", context, eObject, left, right);
 * </pre>
 *
 * <h2>Performance Considerations</h2>
 * <ul>
 * <li>Cache hit rates typically exceed 90% in production workloads</li>
 * <li>StringBuilder pre-sizing reduces memory allocations</li>
 * <li>Early validation prevents unnecessary computation</li>
 * <li>Final variables enable JVM optimizations</li>
 * </ul>
 *
 * @author drogoul
 * @author Alexis Drogoul (alexis.drogoul@ird.fr)
 * @date 28 déc. 2023
 * @version 3.0 - Enhanced with Guava Cache, optimized signature matching, and comprehensive documentation
 * @since GAMA 1.0
 */
@SuppressWarnings ({ "unchecked", "rawtypes" })
public class GamlExpressionFactory implements IExpressionFactory {

	/**
	 * Helper class for generating optimized cache keys. Uses StringBuilder for efficient string concatenation and
	 * provides consistent key format across all cache operations.
	 */
	private static final class CacheKeyBuilder {

		/** The Constant SEPARATOR. */
		private static final String SEPARATOR = "#";

		/** The Constant NULL_TYPE. */
		private static final String NULL_TYPE = "null";

		/**
		 * Creates a cache key for exact operator matching.
		 *
		 * @param op
		 *            the operator name
		 * @param arg
		 *            the argument expression
		 * @return optimized cache key string
		 */
		static String forExactOperator(final String op, final IExpression<?> arg) {
			// Pre-allocate StringBuilder with estimated size for performance
			final StringBuilder key = new StringBuilder(op.length() + 20);
			key.append(op).append(SEPARATOR);
			// Include argument type in key to distinguish between overloaded operators
			final IType<?> type = arg.getGamlType();
			key.append(type != null ? type.toString() : NULL_TYPE);
			return key.toString();
		}

		/**
		 * Creates a cache key for signature matching.
		 *
		 * @param op
		 *            the operator name
		 * @param sig
		 *            the signature to match
		 * @return optimized cache key string
		 */
		static String forSignature(final String op, final Signature sig) {
			// Pre-allocate StringBuilder with estimated size for performance
			final StringBuilder key = new StringBuilder(op.length() + 30);
			// Combine operator name and signature for unique key
			key.append(op).append(SEPARATOR).append(sig.toString());
			return key.toString();
		}
	}

	/** The singleton instance. */
	private static final AtomicReference<GamlExpressionFactory> INSTANCE_REF = new AtomicReference<>();

	/**
	 * Cache for operator signature matching to improve performance. Stores nested cache: operator name -> (signature ->
	 * operator artefact). Config: max 1000 entries, expires after 30 minutes of no access, tracks statistics.
	 */
	private static final Cache<String, Cache<Signature, IArtefact.Operator>> operatorCache =
			CacheBuilder.newBuilder().maximumSize(1000).expireAfterAccess(30, TimeUnit.MINUTES).recordStats().build();

	/**
	 * Cache for exact operator matching results (operator name + exact type -> boolean). Stores whether an exact
	 * operator match exists for a given operator and argument type. Config: max 10,000 entries, expires after 1 hour of
	 * no access, tracks statistics.
	 */
	private static final Cache<String, Boolean> exactOperatorCache =
			CacheBuilder.newBuilder().maximumSize(10000).expireAfterAccess(1, TimeUnit.HOURS).recordStats().build();

	/**
	 * Cache for signature matching results (operator name + signature -> boolean). Stores whether an operator can
	 * handle a particular signature (with conversions). Config: max 10,000 entries, expires after 1 hour of no access,
	 * tracks statistics.
	 */
	private static final Cache<String, Boolean> signatureMatchCache =
			CacheBuilder.newBuilder().maximumSize(10000).expireAfterAccess(1, TimeUnit.HOURS).recordStats().build();

	/**
	 * Gets the single instance of GamlExpressionFactory using double-checked locking for thread-safe lazy
	 * initialization.
	 *
	 * @return single instance of GamlExpressionFactory, never null
	 */
	public static GamlExpressionFactory getInstance() {
		// First check without synchronization for performance
		GamlExpressionFactory instance = INSTANCE_REF.get();
		if (instance == null) {
			// Create new instance if none exists
			instance = new GamlExpressionFactory();
			// Atomically set if still null (handles race conditions)
			if (!INSTANCE_REF.compareAndSet(null, instance)) {
				// Another thread won the race, use their instance
				instance = INSTANCE_REF.get();
			}
		}
		return instance;
	}

	/**
	 * Instantiates a new GamlExpressionFactory with proper initialization.
	 */
	private GamlExpressionFactory() {}

	/**
	 * Clears all internal caches to free memory. This should be called when the factory is no longer needed or during
	 * system cleanup.
	 */
	public void clearCaches() {
		operatorCache.invalidateAll();
		exactOperatorCache.invalidateAll();
		signatureMatchCache.invalidateAll();
	}

	/**
	 * Returns a simplified view of cache performance metrics for quick monitoring.
	 *
	 * @return formatted string containing cache hit rates and sizes
	 */
	@Override
	public void writeStats() {
		CacheStats operatorStats = operatorCache.stats();
		CacheStats exactOperatorStats = exactOperatorCache.stats();
		CacheStats signatureMatchStats = signatureMatchCache.stats();

		DEBUG.LOG(String.format("""
				Cache Performance Summary:
				- Operator Cache: %d entries, %.2f%% hit rate
				- Exact Operator Cache: %d entries, %.2f%% hit rate
				- Signature Match Cache: %d entries, %.2f%% hit rate""", operatorCache.size(),
				operatorStats.hitRate() * 100, exactOperatorCache.size(), exactOperatorStats.hitRate() * 100,
				signatureMatchCache.size(), signatureMatchStats.hitRate() * 100));
	}

	static {
		DEBUG.OFF();
	}

	/**
	 * Cleans up all resources associated with this factory, including parser resources and caches. Should be called
	 * during application shutdown to prevent memory leaks.
	 */
	public void cleanup() {
		clearCaches();
	}

	/**
	 * Creates a unit constant expression with the specified parameters. Unit expressions represent measurement units in
	 * GAML (e.g., meters, seconds).
	 *
	 * @param value
	 *            the numeric value of the unit
	 * @param t
	 *            the type of the unit expression
	 * @param name
	 *            the name identifier for the unit
	 * @param doc
	 *            documentation string for the unit
	 * @param deprecated
	 *            deprecation message if the unit is deprecated
	 * @param isTime
	 *            true if this unit represents a time measurement
	 * @param names
	 *            alternative names for the unit
	 * @return a new UnitConstantExpression, never null
	 *
	 * @see gama.api.compilation.factories.IExpressionFactory#createUnit(java.lang.Object, gama.api.gaml.types.IType,
	 *      java.lang.String)
	 */
	@Override
	public UnitConstantExpression<?> createUnit(final Object value, final IType t, final String name, final String doc,
			final String deprecated, final boolean isTime, final String[] names) {
		final UnitConstantExpression<?> exp = createSpecialConstant(value, t, name, doc, isTime, names);
		if (deprecated != null && !deprecated.isEmpty()) { exp.setDeprecated(deprecated); }
		return exp;

	}

	/**
	 * Creates the.
	 *
	 * @param val
	 *            the val
	 * @param t
	 *            the t
	 * @param unit
	 *            the unit
	 * @param doc
	 *            the doc
	 * @param isTime
	 *            the is time
	 * @param names
	 *            the names
	 * @return the unit constant expression
	 */
	// Already cached in IExpressionFactory.UNIT_EXPRS
	public static UnitConstantExpression<?> createSpecialConstant(final Object val, final IType<?> t, final String unit,
			final String doc, final boolean isTime, final String[] names) {

		// Handle display and rendering-related special constants
		switch (unit) {
			case "zoom":
				// Current zoom level of the display
				return new CustomExpression<>(unit, Types.FLOAT, 1d, doc,
						sc -> (sc.getGraphics() == null ? 1d : sc.getGraphics().getZoomLevel()));
			case "fullscreen":
				// Whether the display is in fullscreen mode
				return new CustomExpression<>(unit, Types.BOOL, false, doc, sc -> {
					final IGraphics g = sc.getGraphics();
					if (g == null) return false;
					IDisplaySurface surface = g.getSurface();
					if (surface == null) return false;
					IOutput.Display output = surface.getOutput();
					if (output == null) return false;
					IGamaView.Display view = output.getView();
					if (view == null) return false;
					return view.isFullScreen();
				});
			case "hidpi":
				// Whether HiDPI/Retina display is active
				return new CustomExpression<>(unit, Types.BOOL, false, doc, sc -> {
					final IGraphics g = sc.getGraphics();
					if (g == null) return false;
					IDisplaySurface surface = g.getSurface();
					if (surface == null) return false;
					IOutput.Display output = surface.getOutput();
					if (output == null) return false;
					IGamaView.Display view = output.getView();
					if (view == null) return false;
					return view.isHiDPI();
				});
			case "pixels":
			case "px":
				// Pixel unit for display coordinates
				return new CustomExpression<>(unit, Types.FLOAT, 1d, doc, sc -> {
					final IGraphics g = sc.getGraphics();
					return g == null || g.getCoordinateSystem() == LayerCoordinates.SCREEN ? 1d
							: 1d / g.getAbsoluteRatioBetweenPixelsAndModelsUnits();
				});
			case "display_width":
				// Width of the current display
				return new CustomExpression<>(unit, Types.FLOAT, 0d, doc, sc -> {
					if (sc == null || !sc.isGraphics()) {
						IDisplaySurface surface = GAMA.getGui().getFrontmostDisplaySurface();
						if (surface != null) return (double) surface.getWidth();
						return 0d;
					}
					final IGraphics g = sc.getGraphics();
					return g == null ? 0d : (double) g.getViewWidth();
				});
			case "display_height":
				// Height of the current display
				return new CustomExpression<>(unit, Types.FLOAT, 0d, doc, sc -> {
					if (sc == null || !sc.isGraphics()) {
						IDisplaySurface surface = GAMA.getGui().getFrontmostDisplaySurface();
						if (surface != null) return (double) surface.getHeight();
						return 0d;
					}
					final IGraphics g = sc.getGraphics();
					return g == null ? 0d : (double) g.getViewHeight();
				});
			case "now":
				// Current simulation time
				return new CustomExpression<>(unit, Types.DATE, null, doc,
						sc -> GamaDateFactory.createFromTemporal(LocalDateTime.now()));
			case "camera_location":
				// 3D camera position in world coordinates
				return new CustomExpression<>(unit, Types.POINT, GamaPointFactory.create(), doc, sc -> {
					if (sc == null || !sc.isGraphics()) {
						IDisplaySurface surface = GAMA.getGui().getFrontmostDisplaySurface();
						if (surface != null) return surface.getData().getCameraPos().yNegated();
						return null;
					}
					final IGraphics g = sc.getGraphics();
					if (g == null || g.is2D()) return null;
					return ((IGraphics.ThreeD) g).getCameraPos().yNegated();
				});
			case "camera_target":
				// 3D camera target point
				return new CustomExpression<>(unit, Types.POINT, GamaPointFactory.create(), doc, sc -> {
					if (sc == null || !sc.isGraphics()) {
						IDisplaySurface surface = GAMA.getGui().getFrontmostDisplaySurface();
						if (surface != null) return surface.getData().getCameraTarget().yNegated();
						return null;
					}
					final IGraphics g = sc.getGraphics();
					if (g == null || g.is2D()) return null;
					return ((IGraphics.ThreeD) g).getCameraTarget().yNegated();
				});
			case "camera_orientation":
				// 3D camera orientation angles
				return new CustomExpression<>(unit, Types.POINT, GamaPointFactory.create(), doc, sc -> {
					IScope scope = sc;
					if (scope == null || !scope.isGraphics()) {
						IDisplaySurface surface = GAMA.getGui().getFrontmostDisplaySurface();
						if (surface == null) return null;
						scope = surface.getScope();
					}
					final IGraphics g = scope.getGraphics();
					if (g == null || g.is2D()) return null;
					return ((IGraphics.ThreeD) g).getCameraOrientation().yNegated();
				});
			case "camera_up":
				// 3D camera up axis
				return new CustomExpression<>(unit, Types.POINT, GamaPointFactory.create(), doc, sc -> {
					IScope scope = sc;
					if (scope == null || !scope.isGraphics()) {
						IDisplaySurface surface = GAMA.getGui().getFrontmostDisplaySurface();
						if (surface == null) return null;
						scope = surface.getScope();
					}
					final IGraphics g = scope.getGraphics();
					if (g == null || g.is2D()) return null;
					return ((IGraphics.ThreeD) g).getCameraUp().yNegated();
				});
			case "camera_right":
				// 3D camera right axis
				return new CustomExpression<>(unit, Types.POINT, GamaPointFactory.create(), doc, sc -> {
					IScope scope = sc;
					if (scope == null || !scope.isGraphics()) {
						IDisplaySurface surface = GAMA.getGui().getFrontmostDisplaySurface();
						if (surface == null) return null;
						scope = surface.getScope();
					}
					final IGraphics g = scope.getGraphics();
					if (g == null || g.is2D()) return null;
					return ((IGraphics.ThreeD) g).getCameraRight().yNegated();
				});
			case "key_pressed":
				return new CustomExpression<>(unit, Types.STRING, "", doc, UserInputEvent::keyPressed);
			case "mouse_action":
				return new CustomExpression<>(unit, Types.STRING, "", doc, UserInputEvent::mouseAction);
			case "mouse_button":
				return new CustomExpression<>(unit, Types.STRING, "", doc, UserInputEvent::mouseButton);
			case "user_location":
			case "user_location_in_world":
			case "mouse_location_in_world":
			case "mouse_world_location":
				// Mouse cursor location in world coordinates
				return new CustomExpression<>(unit, Types.POINT, GamaPointFactory.create(), doc, sc -> {
					if (sc == null) return GamaPointFactory.create();
					final UserInputEvent event = UserInputEvent.current(sc);
					if (event != null && event.modelLocation() != null) return event.modelLocation().copy(sc);
					final IGraphics graphics = sc.getGraphics();
					return graphics != null && graphics.getSurface() != null
							? graphics.getSurface().getModelCoordinates() : sc.getGui().getMouseLocationInModel();
				});
			case "user_location_in_display":
			case "mouse_location_in_display":
			case "mouse_screen_location":
				// Mouse cursor location in display coordinates
				return new CustomExpression<>(unit, Types.POINT, GamaPointFactory.create(), doc, sc -> {
					if (sc == null) return GamaPointFactory.create();
					final UserInputEvent event = UserInputEvent.current(sc);
					if (event != null && event.displayLocation() != null) return event.displayLocation().copy(sc);
					final IGraphics graphics = sc.getGraphics();
					return graphics != null && graphics.getSurface() != null
							? graphics.getSurface().getWindowCoordinates() : sc.getGui().getMouseLocationInDisplay();
				});
			case "current_error":
				// Current error message if any
				return new CustomExpression<>(unit, Types.STRING, "", doc,
						sc -> (sc == null || sc.getCurrentError() == null ? "nil" : sc.getCurrentError().getMessage()));

		}
		// Handle time units (ms, s, h, etc.)
		if (isTime) return new TimeUnitCustomExpression(val, t, unit, doc, names);
		// Default unit constant
		return new UnitConstantExpression<>(val, t, unit, doc, names);
	}

	/**
	 * Creates a constant expression with the specified value and type. This is a convenience method that calls
	 * createConst(val, type, null).
	 *
	 * @param val
	 *            the constant value, may be null
	 * @param type
	 *            the type of the constant, must not be null
	 * @return a new constant expression, never null
	 */
	@Override
	public IExpression<?> createConst(final Object val, final IType type) {
		return createConst(val, type, null);
	}

	/**
	 * Creates a species constant expression for the given type. Species constants represent references to agent species
	 * in GAML.
	 *
	 * @param type
	 *            the species type, must have SPECIES as its GAML type
	 * @return a new SpeciesConstantExpression or null if type is invalid
	 */
	@Override
	public SpeciesConstantExpression createSpeciesConstant(final IType type) {
		if (type.getGamlType() != Types.SPECIES) return null;
		final ITypeDescription sd = type.getContentType().getSpecies();
		if (sd == null) return null;
		return new SpeciesConstantExpression(sd.getName(), type, sd);
	}

	/**
	 * Creates a new GamlExpression object.
	 *
	 * @param name
	 *            the name
	 * @return the i expression
	 */
	@Override
	public SkillConstantExpression createSkillConstant(final String name) {
		return new SkillConstantExpression(name, Types.SKILL);
	}

	/**
	 * Creates a constant expression with the specified value, type, and optional name. This method handles special
	 * cases for different types and optimizes for common values.
	 *
	 * @param val
	 *            the constant value, may be null
	 * @param type
	 *            the type of the constant, must not be null
	 * @param name
	 *            optional name for the constant, may be null
	 * @return a new constant expression, never null
	 */
	@Override
	public IExpression<?> createConst(final Object val, final IType type, final String name) {
		// Handle species types specially - need species description
		if (type.getGamlType() == Types.SPECIES) return createSpeciesConstant(type);
		// Skills are identified by string names
		if (type == Types.SKILL) return new SkillConstantExpression((String) val, type);
		// Null values always return the shared nil expression
		if (val == null) return getNil();
		// Reuse shared boolean constant expressions for efficiency
		if (val instanceof Boolean) return (Boolean) val ? getTrue() : getFalse();
		// Default constant expression for all other types
		return new ConstantExpression<>(val, type, name);
	}

	/**
	 * Creates an expression from an expression description within a given context. This method delegates to the parser
	 * to compile the expression description into an executable expression object.
	 *
	 * @param ied
	 *            the expression description to compile, must not be null
	 * @param context
	 *            the compilation context providing variable scope and type information
	 * @return the compiled expression, or null if compilation fails
	 */
	@Override
	public IExpression<?> createExpr(final IExpressionDescription ied, final IDescription context) {
		return GamlExpressionCompiler.getInstance().compile(ied, context);
	}

	/**
	 * Creates an expression from a string representation within a given context. The string is first wrapped in a
	 * StringBasedExpressionDescription before compilation.
	 *
	 * @param s
	 *            the string representation of the expression, may be null or empty
	 * @param context
	 *            the compilation context providing variable scope and type information
	 * @return the compiled expression, or null if the string is null/empty or compilation fails
	 */
	@Override
	public IExpression<?> createExpr(final String s, final IDescription context) {
		if (s == null || s.isEmpty()) return null;
		return GamlExpressionCompiler.getInstance().compile(GAML.getExpressionDescriptionFactory().createStringBased(s),
				context);
	}

	/**
	 * Creates an expression from a string with additional execution context. This overload allows providing runtime
	 * context information that may be needed during expression compilation for context-sensitive expressions.
	 *
	 * @param s
	 *            the string representation of the expression, may be null or empty
	 * @param context
	 *            the compilation context providing variable scope and type information
	 * @param additionalContext
	 *            additional execution context for runtime information
	 * @return the compiled expression, or null if the string is null/empty or compilation fails
	 */
	@Override
	public IExpression<?> createExpr(final String s, final IDescription context,
			final IExecutionContext additionalContext) {
		if (s == null || s.isEmpty()) return null;
		return GamlExpressionCompiler.getInstance().compile(s, context, additionalContext);
	}

	/**
	 * Creates an argument map for action calls by parsing expression descriptions. This method processes the expression
	 * description containing action parameters and returns a structured Arguments object suitable for action execution.
	 *
	 * @param action
	 *            the action description that defines expected parameters
	 * @param args
	 *            the expression description containing the argument values
	 * @param context
	 *            the compilation context for resolving references
	 * @return a new Arguments object containing parsed parameters, or null if args is null
	 */
	// @Override
	// public Arguments createArgumentMap(final IActionDescription action, final IExpressionDescription args,
	// final IDescription context) {
	// if (args == null) return null;
	// return GamlExpressionCompiler.getInstance().compileArguments(action, args.getTarget(), context, false);
	// }

	/**
	 * Creates a variable expression with the specified parameters. This method creates different types of variable
	 * expressions based on the scope: - GLOBAL: Variables accessible throughout the model - AGENT: Variables specific
	 * to individual agents - TEMP: Temporary variables with limited lifetime - EACH: Variables used in iterations -
	 * SELF: Reference to the current agent - SUPER: Reference to the parent species - MYSELF: Reference to the agent
	 * calling this action
	 *
	 * @param name
	 *            the name of the variable, must not be null or empty
	 * @param type
	 *            the type of the variable, must not be null
	 * @param isConst
	 *            true if the variable is constant (immutable)
	 * @param scope
	 *            the scope level of the variable (see IVarExpression constants)
	 * @param definitionDescription
	 *            the description context where the variable is defined
	 * @return a new variable expression appropriate for the specified scope, or null for unknown scope
	 */
	@Override
	public IExpression<?> createVar(final String name, final IType type, final boolean isConst,
			final IVarExpression.Category scope, final IDescription definitionDescription) {
		// Create appropriate variable expression type based on scope level
		return switch (scope) {
			// Global variables are model-wide and shared across all agents
			case GLOBAL -> GlobalVariableExpression.create(name, type, isConst,
					definitionDescription.getModelDescription());
			// Agent variables are instance variables specific to each agent
			case AGENT -> new TypeAttributeExpression(name, type, isConst, definitionDescription);
			// Temporary variables exist only during the current execution block
			case TEMP -> new TempVariableExpression(name, type, definitionDescription);
			// 'each' is the iteration variable in loops
			case EACH -> new EachExpression(name, type);
			// 'self' refers to the current agent executing the code
			case SELF -> new SelfExpression(type);
			// 'super' refers to the parent species of the current agent
			case SUPER -> new SuperExpression(type);
			// 'myself' refers to the agent that called this action
			case MYSELF -> new MyselfExpression(type, definitionDescription);
			// Unknown scope - should not happen in well-formed code
			default -> null;
		};
	}

	/**
	 * Creates a list expression from an iterable collection of expressions. The resulting expression will evaluate to a
	 * GAML list containing the values of all provided expressions when executed.
	 *
	 * @param elements
	 *            the collection of expressions to include in the list, may be null or empty
	 * @return a new ListExpression containing all provided expressions
	 */
	@Override
	public IExpression.List createList(final Iterable<? extends IExpression<?>> elements) {
		return ListExpression.create(elements);
	}

	/**
	 * Creates a list expression from an array of expressions. This is a convenience method for creating lists from
	 * expression arrays. The resulting expression will evaluate to a GAML list containing the values of all provided
	 * expressions when executed.
	 *
	 * @param elements
	 *            the array of expressions to include in the list, may be null or empty
	 * @return a new ListExpression containing all provided expressions
	 */
	public IExpression.List createList(final IExpression<?>[] elements) {
		return ListExpression.create(elements);
	}

	/**
	 * Creates a map expression from an iterable collection of expressions. The elements should contain key-value pairs
	 * that will be used to construct a GAML map when the expression is evaluated.
	 *
	 * @param elements
	 *            the collection of expressions representing key-value pairs, may be null or empty
	 * @return a new MapExpression that will evaluate to a GAML map
	 */
	@Override
	public IExpression.Map createMap(final Iterable<? extends IExpression<?>> elements) {
		return MapExpression.create(elements);
	}

	/**
	 * Checks if an exact operator exists for the given operator name and argument expression. Uses caching to improve
	 * performance of repeated lookups.
	 *
	 * @param op
	 *            the operator name to look up, must not be null or empty
	 * @param arg
	 *            the argument expression whose type will be matched, must not be null
	 * @return true if an exact operator match exists, false otherwise
	 */
	@Override
	public boolean hasExactOperator(final String op, final IExpression<?> arg) {
		// If arguments are invalid, we have no match
		if (arg == null || op == null || op.isEmpty()) return false;

		// Create optimized cache key
		final String cacheKey = CacheKeyBuilder.forExactOperator(op, arg);

		// Check cache first for improved performance
		final Boolean cachedResult = exactOperatorCache.getIfPresent(cacheKey);
		if (cachedResult != null) return cachedResult;

		// If the operator is not known, we have no match
		final Map<Signature, IArtefact.Operator> variants = GAML.getOperatorsNamed(op);
		if (variants == null) {
			exactOperatorCache.put(cacheKey, Boolean.FALSE);
			return false;
		}

		// Check if exact signature exists
		final boolean result = variants.containsKey(new Signature(arg).simplified());

		// Cache the result (Guava Cache handles size limits automatically)
		exactOperatorCache.put(cacheKey, result);

		return result;
	}

	/**
	 * Checks for operator with the given signature, using caching for performance.
	 *
	 * @param op
	 *            the operator name
	 * @param s
	 *            the signature to match
	 * @return true if an operator exists that can handle the signature, false otherwise
	 */
	/**
	 * Checks for operator with the given signature, using caching for performance.
	 *
	 * @param op
	 *            the operator name
	 * @param s
	 *            the signature to match
	 * @return true if an operator exists that can handle the signature, false otherwise
	 */
	@Override
	public boolean hasOperator(final String op, final Signature s) {
		// Early validation - check for invalid parameters
		if (s == null || s.size() == 0 || op == null || op.isEmpty() || !GAML.containsOperatorNamed(op)) return false;

		// Create cache key for this operation (operator + signature)
		final String cacheKey = CacheKeyBuilder.forSignature(op, s.simplified());

		// Check cache first to avoid expensive signature matching
		final Boolean cachedResult = signatureMatchCache.getIfPresent(cacheKey);
		if (cachedResult != null) return cachedResult; // Cache hit - return cached result

		// Cache miss - need to compute the result
		final Map<Signature, IArtefact.Operator> ops = GAML.getOperatorsNamed(op);
		final Signature sig = s.simplified();

		// Does any known operator signature match with the signature of the expressions?
		// This checks if the signature can be handled (possibly with type conversions)
		boolean matches = any(ops.keySet(), si -> sig.matchesDesiredSignature(si));
		if (!matches) {
			// Check if a varArg is not a possibility (wrap args as single list)
			matches = any(ops.keySet(), si -> Signature.varArgFrom(sig).matchesDesiredSignature(si));
		}

		// Cache the result for future lookups (Guava handles eviction automatically)
		signatureMatchCache.put(cacheKey, matches);

		return matches;
	}

	/**
	 * Creates an operator expression with automatic type coercion and signature matching. This is the main method for
	 * creating operator expressions in GAML. It performs: - Signature matching against available operators - Automatic
	 * type coercion when needed (e.g., int to float) - VarArg handling for operators that accept variable arguments -
	 * Deprecation warnings for deprecated operators
	 *
	 * The method uses a sophisticated matching algorithm that finds the best matching operator signature by calculating
	 * type distance and performing necessary conversions.
	 *
	 * @param op
	 *            the operator name (e.g., "+", "-", "and", "or")
	 * @param context
	 *            the compilation context for error reporting and type resolution
	 * @param eObject
	 *            the source EObject for error location reporting
	 * @param args
	 *            the array of argument expressions, must not be null or contain null elements
	 * @return a new operator expression, or null if no suitable operator found or error occurred
	 */
	@Override
	public IExpression<?> createOperator(final String op, final IDescription context, final EObject eObject,
			final IExpression<?>... args) {
		// Early validation - check for null or empty arguments
		if (args == null || args.length == 0 || !GAML.containsOperatorNamed(op))
			return emitError(op, context, eObject, args == null ? new IExpression<?>[0] : args);

		// Validate all arguments are non-null
		for (final IExpression<?> exp : args) { if (exp == null) return emitError(op, context, eObject, args); }

		// Get the possible sets of types registered in OPERATORS
		final Map<Signature, IArtefact.Operator> ops = GAML.getOperatorsNamed(op);

		// Create the signature corresponding to the arguments (only simplified signature is used)
		Signature userSignature = Signature.createSimplified(args);

		// If the signature is not present in the registry, find the best match
		if (!ops.containsKey(userSignature)) {
			final Signature originalUserSignature = userSignature;
			int bestDistance = Integer.MAX_VALUE; // Track smallest type conversion distance

			// Candidates may share the same bestDistance but only the first one will actually be retained.
			// We gather the others to report the ambiguity
			List<Signature> equallyDistantCandidates = null;

			// Browse all the entries of the operators with this name to find best match
			// The algorithm finds the signature requiring minimal type conversions
			for (final Map.Entry<Signature, IArtefact.Operator> entry : ops.entrySet()) {
				final Signature formalParametersSignature = entry.getKey();

				// Check if this operator signature can accept the provided arguments
				if (originalUserSignature.matchesDesiredSignature(formalParametersSignature)) {
					// Calculate "distance" - measure of how many type conversions are needed
					final int dist = Signature.distanceBetween(formalParametersSignature, originalUserSignature);
					if (dist == 0) {
						// Perfect match found - use it immediately (no conversions needed)
						userSignature = formalParametersSignature;
						bestDistance = 0;
						equallyDistantCandidates = null;
						break;
					}
					if (dist < bestDistance) {
						// Found a better match (fewer conversions) - remember it
						bestDistance = dist;
						userSignature = formalParametersSignature;
						equallyDistantCandidates = new ArrayList<>();
						equallyDistantCandidates.add(formalParametersSignature);
					} else if (dist == bestDistance && equallyDistantCandidates != null) {
						// As good as the one retained: which of the two wins depends on the iteration
						// order of the registry, so the modeller should be told
						equallyDistantCandidates.add(formalParametersSignature);
					}
				}
			}

			warnIfAmbiguous(op, context, eObject, args, originalUserSignature, userSignature, bestDistance,
					equallyDistantCandidates);

			if (bestDistance == Integer.MAX_VALUE) {
				// No matching signature found - try varArg as last resort
				// VarArg allows operators to accept variable number of arguments as a single list
				final Signature varArg = Signature.varArgFrom(originalUserSignature);
				for (final Map.Entry<Signature, IArtefact.Operator> entry : ops.entrySet()) {
					final Signature s = entry.getKey();
					// If varArg signature matches, wrap all args in a list and retry
					if (varArg.matchesDesiredSignature(s)) {
						context.info("Arguments to '" + op + "' will be automatically wrapped in a list",
								IGamlIssue.VARARG_RULE, eObject);
						return createOperator(op, context, eObject, createList(args));
					}
				}
				// No match found even with varArg - emit error
				return emitError(op, context, eObject, args);
			}

			// Coerce the types if necessary, by wrapping the original expressions in a casting expression
			// This performs automatic type conversion (e.g., int to float) when needed
			for (int i = 0; i < args.length; i++) {
				final IType<?> originalType = originalUserSignature.get(i);
				final IType<?> newType = userSignature.get(i);
				// Determine if type coercion is needed and what type to coerce to
				final IType<?> coercingType = findCoercingType(context, eObject, originalType, newType, args[i]);
				if (coercingType != null) { args[i] = createAs(context, args[i], createTypeExpression(coercingType)); }
			}
		}

		final IArtefact proto = ops.get(userSignature);
		// Finally make an instance of the operator and init it with the arguments
		final IExpression<?> operator = createOperator(proto, context, eObject, args);
		if (operator != null) {
			// Verify that it is not deprecated and issue warning if needed
			final String deprecationMessage = proto.getDeprecated();
			if (deprecationMessage != null) {
				context.warning(proto.getName() + " is deprecated: " + deprecationMessage, IGamlIssue.DEPRECATED,
						eObject);
			}
		}
		return operator;
	}

	/**
	 * Warns when an operator has been chosen arbitrarily among several equally plausible definitions.
	 *
	 * <p>
	 * Several definitions of the same operator can end up at the same distance from the call. The resolution
	 * arbitrarily keeps the first of them, and since the registry is a hash map, that first one depends on an order
	 * nobody controls but that is fixed per build. This makes the resulting failure puzzling: at runtime and
	 * systematically, cast exceptions with unrelated types may appear inside of operators that otherwise are completely
	 * accepted by the compiler.
	 * </p>
	 *
	 * <p>
	 * The warning is broad and triggers as soon as two operators are tied for valid signature.
	 * </p>
	 *
	 * @param op
	 *            the name of the operator
	 * @param context
	 *            the compilation context the warning is attached to
	 * @param eObject
	 *            the source object, used to locate the warning in the editor
	 * @param args
	 *            the argument expressions
	 * @param userSignature
	 *            the signature built from the arguments
	 * @param chosen
	 *            the definition that was retained
	 * @param bestDistance
	 *            the distance of the retained definition
	 * @param candidates
	 *            the definitions sharing that distance, or null when there was no competition
	 */
	private void warnIfAmbiguous(final String op, final IDescription context, final EObject eObject,
			final IExpression<?>[] args, final Signature userSignature, final Signature chosen, final int bestDistance,
			final List<Signature> candidates) {
		if (context == null || candidates == null || candidates.size() < 2 || bestDistance <= 0) return;
		// // Uncomment to only warn if there's an untyped operand
		// boolean untypedOperand = false;
		// for (int i = 0; i < args.length; i++) {
		// if (userSignature.get(i) == Types.NO_TYPE) {
		// untypedOperand = true;
		// break;
		// }
		// }
		// if (!untypedOperand) return;
		final StringBuilder others = new StringBuilder();
		for (final Signature candidate : candidates) {
			if (candidate.equals(chosen)) { continue; }
			if (others.length() > 0) { others.append(", "); }
			others.append(candidate.toString().replaceFirst("types? ", ""));
		}
		context.info(
				"The operand " + userSignature + " match several definitions of '" + op + "' equally well. The one for "
						+ chosen.toString().replaceFirst("types? ", "") + " has been chosen over " + others
						+ ". Cast the untyped operands to the intended types to make the choice explicit.",
				IGamlIssue.SHOULD_CAST, eObject);
	}

	/**
	 * Determines the appropriate coercing type for automatic type conversion between original and target types. This
	 * method handles common type conversions like int to float and float to int (with truncation warning).
	 *
	 * @param context
	 *            the compilation context for issuing warnings
	 * @param eObject
	 *            the source EObject for warning location reporting
	 * @param originalType
	 *            the original type of the argument expression
	 * @param newType
	 *            the required type according to the operator signature
	 * @param argument
	 *            the argument expression being converted
	 * @return the coercing type to use, or null if no coercion is needed/possible
	 *
	 * @author Alexis Drogoul (alexis.drogoul@ird.fr)
	 * @date 9 janv. 2024
	 */
	private IType findCoercingType(final IDescription context, final EObject eObject, final IType originalType,
			final IType newType, final IExpression<?> argument) {
		// Allow implicit widening conversion: int -> float (no precision loss)
		if (originalType == Types.INT && newType == Types.FLOAT) return Types.FLOAT;

		// Allow narrowing conversion: float -> int (with truncation warning)
		if (originalType == Types.FLOAT && newType == Types.INT) {
			// Emits an info when a float is truncated. See Issue 735.
			context.info("'" + argument.serializeToGaml(false) + "' will be  truncated to int.",
					IGamlIssue.UNMATCHED_OPERANDS, eObject);
			return Types.INT;
		}
		// No automatic conversion available for these types
		return null;
	}

	/**
	 * Emits a compilation error when no suitable operator can be found for the given operator name and argument
	 * signature. The error message includes the operator name, the signature that was attempted, and lists available
	 * operator signatures if any exist.
	 *
	 * @param op
	 *            the operator name that couldn't be matched
	 * @param context
	 *            the compilation context for error reporting
	 * @param eObject
	 *            the source EObject for error location reporting
	 * @param args
	 *            the argument expressions that couldn't be matched
	 * @return always returns null to indicate compilation failure
	 *
	 * @author Alexis Drogoul (alexis.drogoul@ird.fr)
	 * @date 14 nov. 2023
	 */
	private IExpression<?> emitError(final String op, final IDescription context, final EObject eObject,
			final IExpression<?>... args) {
		final Map<Signature, IArtefact.Operator> ops = GAML.getOperatorsNamed(op);
		final Signature userSignature = new Signature(args).simplified();
		final StringBuilder msg = new StringBuilder(128).append("No operator found for applying '").append(op)
				.append("' to ").append(userSignature);
		if (ops != null) {
			msg.append(" (operators available for ").append(Arrays.toString(ops.keySet().toArray())).append(")");
		}
		context.error(msg.toString(), IGamlIssue.UNMATCHED_OPERANDS, eObject);
		return null;
	}

	/**
	 * Creates a type casting expression that converts the first expression to the type specified by the second
	 * expression. This is equivalent to the "as" operator in GAML.
	 *
	 * @param context
	 *            the compilation context for type resolution and error reporting
	 * @param toCast
	 *            the expression whose value will be cast to the target type
	 * @param type
	 *            the expression that evaluates to the target type for casting
	 * @return a new casting expression, or null if the casting operation cannot be created
	 */
	@Override
	public IExpression<?> createAs(final IDescription context, final IExpression<?> toCast, final IExpression<?> type) {
		return createOperator(OperatorArtefact.AS, context, null, toCast, type);
	}

	/**
	 * Creates an operator expression from a prototype and expressions. This method handles the actual instantiation of
	 * different operator types: - Unary operators (1 argument): TypeFieldExpression or UnaryOperator - Binary operators
	 * (2 arguments): BinaryVarOperator or BinaryOperator - N-ary operators (3+ arguments): NAryOperator
	 *
	 * Special handling is provided for variable/field operators and type casting scenarios.
	 *
	 * @param artefact
	 *            the operator prototype containing signature and implementation details
	 * @param context
	 *            the compilation context for type resolution and validation
	 * @param currentEObject
	 *            the source EObject for error location reporting
	 * @param exprs
	 *            the argument expressions for the operator
	 * @return a new operator expression of the appropriate type, or null if validation fails
	 */
	@Override
	public IExpression<?> createOperator(final IArtefact artefact, final IDescription context,
			final EObject currentEObject, final IExpression<?>... exprs) {
		// Validate that artefact is an operator and passes validation rules
		if (artefact instanceof OperatorArtefact proto
				&& proto.getValidator().validate(context, currentEObject, exprs)) {
			final Signature signature = proto.getSignature();
			for (int i = 0; i < exprs.length && i < signature.size(); i++) {
				final IType<?> parameter = signature.get(i);
				if ((parameter.isContainer() && parameter.id() != IType.SPECIES)
						|| (i == 0 && proto.isVarOrField() && parameter.id() == IType.SPECIES
								&& ISpecies.POPULATION.equals(proto.getName()))) {
					Assert.populationIsAccessible(context, exprs[i], currentEObject);
				}
			}
			if (proto.isVarOrField() && context != null) {
				final String deprecationMessage = proto.getDeprecated();
				if (deprecationMessage != null) {
					context.warning(proto.getName() + " is deprecated: " + deprecationMessage, IGamlIssue.DEPRECATED,
							currentEObject);
				}
			}
			// Choose operator implementation based on number of arguments
			switch (proto.getSignature().size()) {
				case 1:
					// Unary operators (e.g., not, -, abs)
					if (proto.isVarOrField()) return new TypeFieldExpression(proto, context, exprs[0]);
					return UnaryOperator.create(proto, context, exprs[0]);
				case 2:
					// Binary operators (e.g., +, -, *, /, and, or)
					if (proto.isVarOrField()) {
						// Special handling for field/attribute access operators
						if (exprs[1] instanceof BinaryOperator bo && IKeyword.AS.equals(bo.getName())) {
							// Case of experiment.simulation and experiment.simulations (see #3621)
							// Handle type casting on variable access: (expr.var) as Type
							TypeExpression typeExpr = (TypeExpression) bo.arg(1);
							IVarExpression<?> var = (IVarExpression<?>) bo.arg(0);
							return BinaryOperator.create(OperatorArtefact.AS, context,
									new BinaryOperator.BinaryVarOperator(proto, context, exprs[0], var), typeExpr);

						}
						// Regular variable/field access (e.g., agent.attribute)
						return new BinaryOperator.BinaryVarOperator(proto, context, exprs[0],
								(IVarExpression<?>) exprs[1]);
					}
					// Regular binary operator
					return BinaryOperator.create(proto, context, exprs);
				default:
					// N-ary operators with 3 or more arguments (e.g., between, rnd)
					return NAryOperator.create(proto, context, exprs);
			}
		}
		// Validation failed or artefact is not an operator
		return null;
	}

	/**
	 * Creates an action expression that represents a call to a GAML action. The action can be called on agents and will
	 * execute with the provided arguments. Argument verification is performed before creating the expression.
	 *
	 * @param op
	 *            the operator name (typically the action name)
	 * @param callerContext
	 *            the context from which the action is being called
	 * @param action
	 *            the action description containing signature and implementation details
	 * @param call
	 *            the expression representing the target object (agent) on which to call the action
	 * @param arguments
	 *            the arguments to pass to the action
	 * @return a new ActionCallOperator expression for the action call, or null if argument verification fails
	 */
	@Override
	public IExpression.ActionCall createAction(final String op, final IDescription callerContext, final IActionDescription action,
			final IExpression<?> call, final Arguments arguments) {
		final ITypeDescription receiver = call == null ? callerContext.getTypeContext()
				: call.getGamlType().getDenotedSpecies();
		if (action.getTypeContext() instanceof IModelDescription && receiver != null
				&& !receiver.hasAction(op, call instanceof SuperExpression)) {
			callerContext.error("Action '" + op + "' is defined in global and is not available on "
					+ receiver.getName() + ". Call it on the simulation (e.g. ask simulation { do "
					+ op + "(); }).", IGamlIssue.WRONG_CONTEXT, callerContext.getUnderlyingElement());
			return null;
		}
		// Verify that the provided arguments match the action's expected parameters
		if (action.verifyArgs(callerContext, arguments))
			// Create primitive operator for the action call
			// Special flag for super calls to maintain proper inheritance behavior
			return new ActionCallOperator(action, call, arguments, call instanceof SuperExpression);
		// Argument verification failed - return null to signal error
		return null;
	}

	/**
	 * Creates a type expression that represents a GAML type as an expression. Type expressions are used in casting
	 * operations and type checking contexts. This method implements caching to reuse existing type expressions.
	 *
	 * @param type
	 *            the GAML type to create an expression for
	 * @return a TypeExpression representing the given type, never null
	 *
	 * @see gama.api.compilation.factories.IExpressionFactory#createCastingExpression(gama.api.gaml.types.IType)
	 */
	@Override
	public IExpression<IType<?>> createTypeExpression(final IType<?> type) {
		// Try to reuse existing type expression if available (caching at type level)
		IExpression<IType<?>> exp = type.getExpression();
		if (exp == null) {
			// No existing expression - create new one
			exp = new TypeExpression(type);
		}
		// Store expression back in type for future reuse
		type.setExpression(exp);
		return exp;
	}

	/**
	 * Creates a temporary action expression for dynamic action execution on an agent. This method compiles action code
	 * at runtime and creates a temporary action that can be executed immediately. The action is added to the agent's
	 * species temporarily.
	 *
	 * @param agent
	 *            the target agent on which the action will be available
	 * @param action
	 *            the string containing the action code to compile
	 * @param tempContext
	 *            the execution context for compilation and variable resolution
	 * @return an expression that calls the compiled temporary action, or null if compilation fails
	 */
	@Override
	public IExpression<?> createTemporaryActionForAgent(final IAgent agent, final String action,
			final IExecutionContext tempContext) {
		// Get the species description that defines the agent's type
		final ISpeciesDescription context = agent.getSpecies().getDescription();

		// Create a new action description with a temporary name
		final IActionDescription desc = (IActionDescription) GAML.getDescriptionFactory().create(IKeyword.ACTION,
				context, Collections.EMPTY_LIST, IKeyword.TYPE, IKeyword.UNKNOWN, IKeyword.NAME, TEMPORARY_ACTION_NAME);
		if (tempContext instanceof IVarDescriptionProvider vp) { desc.attachAlternateVarDescriptionProvider(vp); }

		// Parse the action code into statements and add them as children
		final List<IDescription> children = GamlSyntheticResourcesServices.compileBlock(action, desc, tempContext);
		for (final IDescription child : children) { desc.addChild(child); }

		// Validate and compile the action
		desc.validate();
		context.addChild(desc);
		final IStatement.Action a = (IStatement.Action) desc.compile();

		// Register the temporary action with the species so it can be called
		agent.getSpecies().addTemporaryAction(a);

		// Return an expression that calls this temporary action
		return GamlExpressionCompiler.getInstance().compile(TEMPORARY_ACTION_NAME + "()", context, tempContext);
	}

	/**
	 * Creates an expression from a functional interface that executes within a scope. This method allows creating
	 * expressions from lambda expressions or method references that implement the InScope interface for direct
	 * scope-based execution.
	 *
	 * @param <T>
	 *            the return type of the expression
	 * @param exp
	 *            the functional interface that defines the expression logic
	 * @param type
	 *            the GAML type that this expression will return
	 * @return a new anonymous expression that executes the provided function
	 */
	@Override
	public <T> IExpression<T> createExpr(final InScope<T> exp, final IType type) {
		// Create an anonymous expression that wraps the functional interface
		// This allows lambda expressions to be used as GAML expressions
		return new IExpression<>() {

			@Override
			public IType<?> getGamlType() { return type; }

			@Override
			public T value(final IScope scope) throws GamaRuntimeException {
				// Delegate to the provided functional interface
				return exp.run(scope);
			}

		};
	}

	/**
	 * Returns the shared constant expression for the boolean value 'true'. This method provides access to a singleton
	 * expression to avoid creating multiple instances for the same constant.
	 *
	 * @return the constant expression representing 'true', never null
	 */
	@Override
	public ConstantExpressionDescription<Boolean> getTrue() {
		return ExpressionDescriptionFactory.getInstance().getTrue();
	}

	/**
	 * Returns the shared constant expression for the boolean value 'false'. This method provides access to a singleton
	 * expression to avoid creating multiple instances for the same constant.
	 *
	 * @return the constant expression representing 'false', never null
	 */
	@Override
	public ConstantExpressionDescription<Boolean> getFalse() {
		return ExpressionDescriptionFactory.getInstance().getFalse();
	}

	/**
	 * Returns the shared constant expression for the null/nil value. This method provides access to a singleton
	 * expression to avoid creating multiple instances for the same constant.
	 *
	 * @return the constant expression representing null/nil, never null
	 */
	@Override
	public ConstantExpressionDescription<Void> getNil() {
		return ExpressionDescriptionFactory.getInstance().getNull();
	}

	/**
	 * Creates an expression that denotes (refers to) a description object. This is typically used for creating
	 * references to actions, variables, or other named elements within the GAML model structure.
	 *
	 * @param desc
	 *            the description object to create an expression for
	 * @return a new DenotedActionExpression that references the given description
	 */
	@Override
	public IExpression<IDescription> getExpressionDenoting(final IDescription desc) {
		return new DenotedActionExpression(desc);
	}

	/**
	 * Creates a constant expression from a value with automatic type inference. This is a convenience method that
	 * creates a ConstantExpression without explicitly specifying the type - the type will be inferred from the value.
	 *
	 * @param val
	 *            the constant value to wrap in an expression
	 * @return a new ConstantExpression containing the given value
	 */
	@Override
	public <T> IExpression<T> createConst(final T val) {
		return new ConstantExpression<>(val);
	}

}