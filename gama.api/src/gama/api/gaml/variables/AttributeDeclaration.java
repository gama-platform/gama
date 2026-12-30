/*******************************************************************************************************
 *
 * AttributeDeclaration.java, in gama.api, is part of the source code of the GAMA modeling and simulation platform
 * (v.2025-03).
 *
 * (c) 2007-2026 UMI 209 UMMISCO IRD/SU & Partners (IRIT, MIAT, ESPACE-DEV, CTU)
 *
 * Visit https://github.com/gama-platform/gama for license information and contacts.
 *
 ********************************************************************************************************/
package gama.api.gaml.variables;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

import com.google.common.base.Objects;
import com.google.common.collect.Iterables;

import gama.annotations.doc;
import gama.annotations.facet;
import gama.annotations.facets;
import gama.annotations.inside;
import gama.annotations.symbol;
import gama.annotations.constants.IKeyword;
import gama.annotations.support.IConcept;
import gama.annotations.support.ISymbolKind;
import gama.api.GAMA;
import gama.api.additions.IGamaHelper;
import gama.api.annotations.validator;
import gama.api.compilation.IVarAndActionSupport;
import gama.api.compilation.acceleration.CompiledDelegate;
import gama.api.compilation.acceleration.ICompiledExpression;
import gama.api.compilation.acceleration.IExecutionAccelerator;
import gama.api.kernel.object.IClass;
import gama.api.compilation.descriptions.IDescription;
import gama.api.compilation.descriptions.IDescriptionValidator;
import gama.api.compilation.descriptions.IExperimentDescription;
import gama.api.compilation.descriptions.ISpeciesDescription;
import gama.api.compilation.descriptions.ITypeDescription;
import gama.api.compilation.descriptions.IVariableDescription;
import gama.api.compilation.validation.Assert;
import gama.api.constants.IGamlIssue;
import gama.api.exceptions.GamaRuntimeException;
import gama.api.gaml.GAML;
import gama.api.gaml.expressions.IExpression;
import gama.api.gaml.expressions.IExpressionDescription;
import gama.api.gaml.symbols.ISymbol;
import gama.api.gaml.symbols.IVariable;
import gama.api.gaml.symbols.Symbol;
import gama.api.gaml.types.Cast;
import gama.api.gaml.types.IType;
import gama.api.gaml.types.Types;
import gama.api.kernel.agent.IAgent;
import gama.api.kernel.object.IObject;
import gama.api.kernel.skill.ISkill;
import gama.api.kernel.species.ISpecies;
import gama.api.runtime.IExecutable;
import gama.api.runtime.scope.IScope;
import gama.api.types.color.IColor;
import gama.api.types.list.GamaListFactory;
import gama.api.utils.JavaUtils;
import gama.api.utils.StringUtils;
import gama.api.utils.benchmark.StopWatch;
import gama.dev.DEBUG;

/**
 * Represents a variable (attribute) declaration within a GAMA species or experiment.
 *
 * <p>
 * Variables are the fundamental way to define attributes in GAMA agents. They can have initial values, be updated each
 * cycle, computed on-demand as functions, or remain constant. Variables support type constraints, value constraints
 * (among), and change notifications.
 * </p>
 *
 * <h2>AttributeDeclaration Types</h2>
 * <ul>
 * <li><b>Regular variables</b> - Standard attributes with optional init and update facets</li>
 * <li><b>Constants</b> - Immutable attributes defined with const: true</li>
 * <li><b>Functions</b> - Computed attributes evaluated on each access via function: facet</li>
 * <li><b>Parameters</b> - Experiment variables exposed to the UI for user input</li>
 * </ul>
 *
 * <h2>Lifecycle</h2>
 * <ol>
 * <li><b>Initialization</b> - Value set from init: facet or default type value</li>
 * <li><b>Update</b> - Optional automatic update each cycle via update: facet</li>
 * <li><b>Access</b> - Value retrieved via getter or direct attribute access</li>
 * <li><b>Modification</b> - Value changed via setter (unless const)</li>
 * <li><b>Notification</b> - Change listeners triggered via on_change: facet</li>
 * </ol>
 *
 * <h2>Usage Examples</h2>
 *
 * <h3>Basic AttributeDeclaration</h3>
 *
 * <pre>{@code
 * species MySpecies {
 *     int age <- 0;
 *     string name <- "agent";
 * }
 * }</pre>
 *
 * <h3>AttributeDeclaration with Update</h3>
 *
 * <pre>{@code
 * species MySpecies {
 *     int energy <- 100 update: energy - 1;
 * }
 * }</pre>
 *
 * <h3>Constant AttributeDeclaration</h3>
 *
 * <pre>{@code
 * species MySpecies {
 *     const int max_speed <- 10;
 * }
 * }</pre>
 *
 * <h3>Function AttributeDeclaration</h3>
 *
 * <pre>{@code
 * species MySpecies {
 *     point location;
 *     float distance_to_center function: self distance_to {0,0};
 * }
 * }</pre>
 *
 * <h3>AttributeDeclaration with Change Notification</h3>
 *
 * <pre>{@code
 * species MySpecies {
 *     int health <- 100 on_change: {
 *         if (health <= 0) { do die(); }
 *     };
 * }
 * }</pre>
 *
 * <h3>AttributeDeclaration with Constraints</h3>
 *
 * <pre>{@code
 * species MySpecies {
 *     string color among: ["red", "green", "blue"] <- "red";
 * }
 * }</pre>
 *
 * @see ContainerVariable for container-specific variables
 * @see OrdinalAttributeDeclaration for numeric variables with min/max/step constraints
 * @see IVariable for the variable interface
 *
 * @author Alexis Drogoul
 * @since GAMA 1.0
 */
@facets (
		value = { @facet (
				name = IKeyword.NAME,
				type = IType.NEW_VAR_ID,
				optional = false,
				doc = @doc ("The name of the attribute")),
				@facet (
						name = IKeyword.TYPE,
						type = IType.TYPE_ID,
						optional = true,
						doc = { @doc ("The type of this attribute. Can be combined with facets 'of' and 'index' to describe container types") }),
				@facet (
						name = IKeyword.INIT,
						// AD 02/16 TODO Allow to declare ITypeProvider.OWNER_TYPE here
						type = IType.NONE,
						optional = true,
						doc = @doc ("The initial value of the attribute. Same as <- ")),
				@facet (
						name = "<-",
						internal = true,
						// AD 02/16 TODO Allow to declare ITypeProvider.OWNER_TYPE here
						type = IType.NONE,
						optional = true,
						doc = @doc ("The initial value of the attribute. Same as init:")),
				@facet (
						name = IKeyword.OF,
						type = IType.TYPE_ID,
						optional = true,
						doc = { @doc ("The type of the elements contained in the type of this attribute if it is a container type") }),
				@facet (
						name = IKeyword.INDEX,
						type = IType.TYPE_ID,
						optional = true,
						doc = { @doc ("The type of the index used to retrieve elements if the type of the attribute is a container type") }),

				@facet (
						name = IKeyword.UPDATE,
						// AD 02/16 TODO Allow to declare ITypeProvider.OWNER_TYPE here
						type = IType.NONE,
						optional = true,
						doc = @doc ("An expression that will be evaluated each cycle to compute a new value for the attribute")),
				@facet (
						name = IKeyword.ON_CHANGE,
						type = IType.NONE,
						optional = true,
						doc = @doc (
								value = "Provides a block of statements that will be executed whenever the value of the attribute changes")),

				@facet (
						name = IKeyword.FUNCTION,
						excludes = { IKeyword.INIT, IKeyword.UPDATE, IKeyword.ON_CHANGE },
						// AD 02/16 TODO Allow to declare ITypeProvider.OWNER_TYPE here
						type = IType.NONE,
						optional = true,
						doc = @doc ("Used to specify an expression that will be evaluated each time the attribute is accessed. This facet is incompatible with both 'init:', 'update:' and 'on_change:' (or the equivalent final block)")),
				@facet (
						name = "->",
						internal = true,
						type = IType.NONE,
						optional = true,
						doc = @doc ("Used to specify an expression that will be evaluated each time the attribute is accessed. Equivalent to 'function:'. This facet is incompatible with both 'init:' and 'update:' and 'on_change:' (or the equivalent final block)")),

				@facet (
						name = IKeyword.CONST,
						type = IType.BOOL,
						optional = true,
						doc = @doc ("Indicates whether this attribute can be subsequently modified or not")),
				@facet (
						name = IKeyword.READ_ONLY,
						type = IType.BOOL,
						optional = true,
						internal = true,
						doc = @doc ("Set by the Java declaration of a built-in attribute (@variable(read_only = true)): models can read it but not assign it, while the Java code of its skill keeps updating it")),
				@facet (
						name = IKeyword.AMONG,
						type = IType.LIST,
						optional = true,
						doc = @doc ("A list of constant values among which the attribute can take its value")) },
		omissible = IKeyword.NAME)
@symbol (
		kind = ISymbolKind.REGULAR,
		with_sequence = false,
		concept = { IConcept.ATTRIBUTE })
@inside (
		kinds = { ISymbolKind.SPECIES, ISymbolKind.EXPERIMENT, ISymbolKind.MODEL, ISymbolKind.CLASS })
@doc ("Declaration of an attribute of a species or an experiment")
@validator (gama.api.gaml.variables.AttributeDeclaration.VarValidator.class)
@SuppressWarnings ({ "rawtypes" })
public class AttributeDeclaration extends Symbol implements IVariable {

	private static final Object ABSENT_ATTRIBUTE = new Object();

	static {
		DEBUG.OFF();
	}

	/**
	 * Validator for variable descriptions that enforces GAMA's variable declaration rules.
	 *
	 * <p>
	 * This validator ensures that:
	 * <ul>
	 * <li>AttributeDeclaration names are valid and not reserved keywords or type names</li>
	 * <li>Facets are used correctly (e.g., function cannot have init/update)</li>
	 * <li>Constants don't have update or function facets</li>
	 * <li>Parameters have required initial/min values</li>
	 * <li>Types are compatible for assignments</li>
	 * <li>Among values are valid</li>
	 * </ul>
	 *
	 * @see IDescriptionValidator
	 */
	public static class VarValidator implements IDescriptionValidator {

		/**
		 * List of facets that assign values to variables. Used for type checking during validation.
		 */
		public static final List<String> assignmentFacets = Arrays.asList(VALUE, INIT, FUNCTION, UPDATE, MIN, MAX);

		/**
		 * Method validate()
		 *
		 * @see gama.api.compilation.descriptions.IDescriptionValidator#validate(gama.api.compilation.descriptions.IDescription)
		 */
		@Override
		public void validate(final IDescription vd) {
			final IVariableDescription cd = (IVariableDescription) vd;
			final boolean isParameter = cd.isExperimentParameter();
			final String name = cd.getName();
			// Verifying that the name is not null
			if (name == null) {
				cd.error("The attribute name is missing", IGamlIssue.MISSING_NAME);
				return;
			}

			if (!isParameter) {
				// Verifying that the name is not a type
				final IType t = cd.getEnclosingDescription().getTypeNamed(name);
				if (t != Types.NO_TYPE && !t.isAgentType()) {
					cd.error(name + " is a type name. It cannot be used as an attribute name", IGamlIssue.IS_A_TYPE,
							NAME, name);
					return;
				}
				// Verifying that the name is not reserved
				if (Assert.RESERVED.contains(name)) {
					cd.error(name + " is a reserved keyword. It cannot be used as an attribute name",
							IGamlIssue.IS_RESERVED, NAME, name);
					return;
				}
				// if the step is defined with simply an init, we copy the init
				// expression to the update facet as well, so that it is
				// recomputed every time it changes (necessary for
				// time-dependent units. Should be done, actually, for any
				// variable that manipulates time-dependent units
				// May 2019: a warning is emitted instead (see why in #2574)
				if (STEP.equals(name) && cd.hasFacet(INIT) && !cd.hasFacet(UPDATE)) {
					final IExpression<?> expr = cd.getFacetExpr(INIT);
					if (expr.isTimeDependent()) {
						cd.warning(
								"""
										Time dependent constants used to define the step at initialization are computed once based on the current_date. \
										The resulting durations may be irrelevant after a few cycles. \
										An 'update:' facet should be defined with the same expression to recompute the step every cycle""",
								IGamlIssue.CONFLICTING_FACETS, INIT);
					}
				}
			}
			// Verifying that a constant has not 'update' or 'function' facet
			// and is not a parameter
			if (TRUE.equals(cd.getLitteral(CONST))) {
				if (cd.hasFacet(UPDATE)) {
					cd.warning("A constant attribute cannot have an update value (use init or <- instead)",
							IGamlIssue.REMOVE_CONST, UPDATE);
				} else if (cd.hasFacet(FUNCTION)) {
					cd.error("A function cannot be constant (use init or <- instead)", IGamlIssue.REMOVE_CONST,
							FUNCTION);
					return;
				} else if (cd.isParameter()) {
					cd.error("Parameter '" + cd.getParameterName() + "'  cannot be declared as constant ",
							IGamlIssue.REMOVE_CONST);
					return;
				} else if (cd.hasFacet(ON_CHANGE)) {
					cd.warning("A constant attribute cannot declare an 'on_change' facet", IGamlIssue.REMOVE_CONST,
							ON_CHANGE);
				}
			}
			if (cd.isParameter()) {
				assertCanBeParameter(cd);
			} else {
				assertValueFacetsTypes(cd, cd.getGamlType());
			}
			assertAssignmentFacetsTypes(cd);
			assertAmongValues(cd);
		}

		/**
		 * Assert among values.
		 *
		 * @param vd
		 *            the vd
		 */
		public void assertAmongValues(final IVariableDescription vd) {
			// if (vd.isParameter() && vd.getSpeciesContext().isExperiment()
			// && ((ExperimentDescription) vd.getSpeciesContext()).isBatch())
			// return;
			final IExpression<?> amongExpression = vd.getFacetExpr(AMONG);
			final IExpression<?> initExpression = vd.getFacetExpr(INIT);
			if (initExpression == null || !initExpression.isConst()) return;
			if (amongExpression instanceof IExpression.List list) {
				final Object init = initExpression.getConstValue();
				if (!list.containsConstValue(init)) {
					if (list.getElements().length == 0) {
						vd.error("No value of " + vd.getName() + " can be chosen.", IGamlIssue.NOT_AMONG, AMONG);
					} else {
						vd.warning(
								"The initial value of " + vd.getName()
										+ " does not belong to the list of possible values. It will be initialized to "
										+ list.getElements()[0].serializeToGaml(true) + " instead.",
								IGamlIssue.WRONG_VALUE, INIT, String.valueOf(list.getElements()[0].getConstValue()));
					}
				}
			}

		}

		/**
		 * Assert assignment facets types.
		 *
		 * @param vd
		 *            the vd
		 */
		public void assertAssignmentFacetsTypes(final IVariableDescription vd) {
			for (final String s : assignmentFacets) {
				Assert.typesAreCompatibleForAssignment(s, vd, vd.getName(), vd.getGamlType(), /* vd.getContentType(), */
						vd.getFacet(s));
			}
		}

		/**
		 * Assert value facets types.
		 *
		 * @param vd
		 *            the vd
		 * @param vType
		 *            the v type
		 */
		public void assertValueFacetsTypes(final IVariableDescription vd, final IType<?> vType) {

			// final IType type = null;
			// final String firstValueFacet = null;
			final IExpression<?> amongExpression = vd.getFacetExpr(AMONG);
			if (amongExpression != null && !vType.isAssignableFrom(amongExpression.getGamlType().getContentType())) {
				vd.error("AttributeDeclaration " + vd.getName() + " of type " + vType + " cannot be chosen among "
						+ amongExpression.serializeToGaml(false), IGamlIssue.NOT_AMONG, AMONG);
			}
			// AD 6/2/22 Restriction removed:
			// if (!amongExpression.isContextIndependant()) {
			// vd.warning(
			// "Facet 'among:' should only be provided with a literal constant list for its definition. Proceed at your
			// own risk with this variable",
			// IGamlIssue.NOT_CONST, AMONG);
			// }
		}

		/**
		 * Assert can be parameter.
		 *
		 * @param cd
		 *            the cd
		 */
		public void assertCanBeParameter(final IVariableDescription cd) {
			IVariableDescription targetedVar = null;
			if (PARAMETER.equals(cd.getKeyword()) /* facets.equals(KEYWORD, PARAMETER) */) {
				final String varName = cd.getLitteral(VAR);
				final IExperimentDescription ed = (IExperimentDescription) cd.getEnclosingDescription();
				final boolean experiment = IExperimentDescription.isExperimentContext(cd);
				targetedVar = ed.getParameterTarget(varName, experiment);
				if (targetedVar == null) {
					final String migration = !experiment && ed.getAttribute(varName) != null
							? ". Use of: experiment to target the experiment attribute" : "";
					cd.error("No " + (experiment ? "experiment" : "simulation") + " attribute named " + varName
							+ migration, IGamlIssue.UNKNOWN_VAR, IKeyword.VAR);
					return;
				}
				if (cd.getGamlType().equals(Types.NO_TYPE)) {
					cd.error("Impossible to determine the type of the parameter " + varName, IGamlIssue.UNMATCHED_TYPES,
							IKeyword.TYPE);
					return;
				}
				if (cd.getGamlType().id() != targetedVar.getGamlType().id()) {
					final String p = "Parameter '" + cd.getParameterName() + "' ";
					cd.error(p + "type must be the same as that of " + varName, IGamlIssue.UNMATCHED_TYPES,
							IKeyword.TYPE);
					return;
				}
				assertValueFacetsTypes(cd, targetedVar.getGamlType());
				if (cd.isUnmodifiable() || targetedVar.isUnmodifiable()) {
					final String p = "Parameter '" + cd.getParameterName() + "' ";
					cd.info(p + "Since the variable is declared as const or read-only, this parameter will be read-only.",
							IGamlIssue.REMOVE_CONST);
				}
			}

			/**
			 * Assert value facets types.
			 */
			assertValueFacetsTypes(cd, cd.getGamlType());
			// AD 6/2/22 Restriction removed: min and max facets are not supposed to be constants anymore in parameters.
			// Their value can only be updated through the 'updates' facet of another parameter, though
			// final IExpression min = cd.getFacetExpr(MIN);
			// if (min != null && !min.isConst()) {
			// final String p = "Parameter '" + cd.getParameterName() + "' ";
			// cd.error(p + " min value must be constant", IGamlIssue.NOT_CONST, MIN);
			// return;
			// }
			// final IExpression max = cd.getFacetExpr(MAX);
			// if (max != null && !max.isConst()) {
			// final String p = "Parameter '" + cd.getParameterName() + "' ";
			// cd.error(p + " max value must be constant", IGamlIssue.NOT_CONST, MAX);
			// return;
			// }

			// Cf. #3574
			IExpression<?> foundInit;

			if (cd.getFacetExpr(INIT) != null) {
				foundInit = cd.getFacetExpr(INIT);
			} else {
				// Check if steps increment or not and init with corresponding limit range

				IExpression<?> step = cd.getFacetExpr(STEP);
				if (step != null && step.isContextIndependant()) {
					Double stepValue = Cast.asFloat(null, step.getConstValue());
					if (stepValue < 0) {
						foundInit = cd.getFacetExpr(MAX);
					} else {
						foundInit = cd.getFacetExpr(MIN);
					}
				} else {
					foundInit = cd.getFacetExpr(MIN); // By default, we assume step is positive
				}

			}
			if (foundInit == null && targetedVar != null) { foundInit = targetedVar.getFacetExpr(INIT); }

			final IExpression<?> init = foundInit;

			if (init == null) {
				final String p = "Parameter '" + cd.getParameterName() + "' ";
				cd.error(p + " must have an initial or minimal value.", IGamlIssue.NO_INIT, cd.getUnderlyingElement(),
						StringUtils.toGaml(cd.getGamlType().getDefault(), false));
				return;
			}
			// Cf. #3493 && #3622
			for (String f : IVariableDescription.INIT_DEPENDENCIES_FACETS) {
				IExpression<?> initExpr = INIT.equals(f) ? init : cd.getFacetExpr(f);
				if (initExpr != null && !initExpr.isAllowedInParameters()) {
					final String restrictionReason = getParameterRestrictionReason(initExpr);
					final String message = restrictionReason == null ? initExpr.serializeToGaml(true)
							+ " cannot be used in the context of experiments. Please use a constant expression or redeclare this parameter in the experiments"
							: initExpr.serializeToGaml(true) + ": " + restrictionReason;
					cd.error(message, IGamlIssue.WRONG_CONTEXT, f);
				}
			}

			if (cd.hasFacet(UPDATE) || cd.isFunction()) {
				final String p = "Parameter '" + cd.getParameterName() + "' ";
				cd.error(p + "cannot have an 'update' or 'function' facet", IGamlIssue.REMOVE_VALUE);
			}

		}

		/**
		 * Gets the parameter restriction reason.
		 *
		 * @param expression
		 *            the expression
		 * @return the parameter restriction reason
		 */
		private String getParameterRestrictionReason(final IExpression<?> expression) {
			final String[] reason = new String[1];
			expression.findAny(e -> {
				reason[0] = e.getParameterRestrictionReason();
				return reason[0] != null;
			});
			return reason[0];
		}

	}

	/** The init expression. */
	protected IExpression<?> initExpression;

	/** The on change expression. */
	protected final IExpression<?> updateExpression, amongExpression, functionExpression, onChangeExpression;

	/** The type. */
	protected IType type;

	/** Whether models cannot assign the attribute: constant, function or read-only (see isNotModifiable()). */
	protected final boolean isNotModifiable;

	/**
	 * Whether no write is accepted after initialization (constant or function). A read-only attribute
	 * ({@code @variable(read_only = true)}) is not constant: models cannot assign it, but the Java code of its skill
	 * writes it through the scoped attribute methods, which store the value normally.
	 */
	protected final boolean isConstant;

	/** The setter. */
	public IGamaHelper getter, initer, setter;

	/** The listeners. */
	public Map<IGamaHelper, IVarAndActionSupport> listeners;

	/** The s skill. */
	protected ISkill gSkill, sSkill;

	/** The on changer. */
	private IExecutable on_changer;

	/** The category. */
	protected String parameter, category;

	/** The must notify of changes. */
	protected boolean mustNotifyOfChanges;
	// private Object speciesWideValue;

	/**
	 * Constructs a new AttributeDeclaration from its description.
	 *
	 * <p>
	 * This constructor extracts and stores all relevant facets from the description:
	 * <ul>
	 * <li>AttributeDeclaration name and type</li>
	 * <li>Parameter metadata (if this is a parameter)</li>
	 * <li>Initialization, update, and function expressions</li>
	 * <li>Among constraint and on_change handler</li>
	 * <li>Modifiability status (const flag)</li>
	 * </ul>
	 *
	 * @param sd
	 *            the variable description containing facets and metadata
	 *
	 * @see IVariableDescription
	 */
	/** Cached type id and lazy-init check to avoid description lookups and unnecessary casts on every read/write. */
	private final int typeId;
	private final boolean checkLazyInit;

	/** Built-in IAgent getter fast-path tag for scope-push-free dot reads (set in {@link #buildHelpers}). */
	public static final byte DIRECT_NONE = 0;
	public static final byte DIRECT_LOCATION = 1;
	public static final byte DIRECT_SHAPE = 2;
	public static final byte DIRECT_INDEX = 3;
	public static final byte DIRECT_NAME = 4;
	public static final byte DIRECT_HOST = 5;
	private byte directBuiltinKind;

	/** Compiled forms of {@link #initExpression}, {@link #updateExpression} and {@link #functionExpression}. */
	private final CompiledDelegate<ICompiledExpression> compiledInit = new CompiledDelegate<>();
	private final CompiledDelegate<ICompiledExpression> compiledUpdate = new CompiledDelegate<>();
	private final CompiledDelegate<ICompiledExpression> compiledFunction = new CompiledDelegate<>();

	/** Typed slot coordinates assigned by {@link gama.api.kernel.object.AttributeLayout}. */
	private byte slotKind = gama.api.kernel.object.AttributeLayout.SLOT_NONE;
	private int slotIndex = -1;
	private int slotBitIndex = -1;
	private boolean directSlotWritable;

	public AttributeDeclaration(final IDescription sd) {
		super(sd);
		final IVariableDescription desc = (IVariableDescription) sd;
		setName(sd.getName());
		parameter = desc.getParameterName();
		category = getLiteral(IKeyword.CATEGORY, null);
		updateExpression = getFacet(IKeyword.UPDATE);
		functionExpression = getFacet(IKeyword.FUNCTION);
		initExpression = getFacet(IKeyword.INIT);
		amongExpression = getFacet(IKeyword.AMONG);
		onChangeExpression = getFacet(IKeyword.ON_CHANGE);
		isNotModifiable = desc.isUnmodifiable();
		isConstant = isNotModifiable && !desc.isReadOnly();
		type = desc.getGamlType();
		typeId = type == null ? IType.NONE : type.id();
		checkLazyInit = (isConstant || initExpression != null) && !sd.isBuiltIn();
	}

	/**
	 * Builds the helpers.
	 *
	 * @param species
	 *            the species
	 */
	private void buildHelpers(final ISpecies species) {
		getter = getDescription().getGetter();
		if (getter != null) { gSkill = species.getSkillInstanceFor(getter.getSkillClass()); }
		initer = getDescription().getIniter();
		setter = getDescription().getSetter();
		if (setter != null) { sSkill = species.getSkillInstanceFor(setter.getSkillClass()); }
		addListeners(species);
		mustNotifyOfChanges =
				listeners != null && listeners.size() > 0 || onChangeExpression != null || on_changer != null;
		if (gSkill == null && getter != null && functionExpression == null && getDescription() != null
				&& getDescription().isBuiltIn()) {
			directBuiltinKind = switch (name) {
				case IKeyword.LOCATION -> DIRECT_LOCATION;
				case IKeyword.SHAPE -> DIRECT_SHAPE;
				case IKeyword.INDEX -> DIRECT_INDEX;
				case IKeyword.NAME -> DIRECT_NAME;
				case IKeyword.HOST -> DIRECT_HOST;
				default -> DIRECT_NONE;
			};
		} else {
			directBuiltinKind = DIRECT_NONE;
		}
	}

	/**
	 * // AD 2021: addition of the listeners
	 */
	private void addListeners(final ISpecies species) {
		ISpeciesDescription sp = species.getDescription();
		Class base = sp.getJavaBase();
		if (base == null) return;
		List<IGamaHelper> helpers = new ArrayList<>();
		Iterable<Class<? extends ISkill>> skillClasses = Iterables.transform(sp.getSkills(), ITypeDescription.TO_CLASS);
		if (LISTENERS_BY_NAME.containsKey(getName())) {
			DEBUG.OUT("Listeners found for " + getName());
			List<Class> classes =
					JavaUtils.collectImplementationClasses(base, skillClasses, IVariable.getListenersByName(getName()));
			if (!classes.isEmpty()) {
				for (Class c : classes) {
					Set<IGamaHelper> set = IVariable.getListenersByClass(c);
					for (IGamaHelper h : set) {
						if (h.getName().equals(getName())) {
							DEBUG.OUT("--> Adding listener found in " + c.getSimpleName());
							helpers.add(h);
						}
					}
				}
			}

		}

		if (!helpers.isEmpty()) {
			listeners = new HashMap<>();
			for (IGamaHelper helper : helpers) {
				listeners.put(helper, species.getSkillInstanceFor(helper.getSkillClass()));
			}

		}

	}

	/**
	 * Coerces (casts) a value to the type of this variable.
	 *
	 * <p>
	 * This method converts the provided value to match the variable's declared type. Type conversion follows GAMA's
	 * type system rules and may fail if the conversion is not supported.
	 * </p>
	 *
	 * @param agent
	 *            the agent owning this variable
	 * @param scope
	 *            the current execution scope
	 * @param v
	 *            the value to coerce
	 * @return the coerced value, compatible with this variable's type
	 * @throws GamaRuntimeException
	 *             if the value cannot be converted to the variable's type
	 *
	 * @see IType#cast(IScope, Object, Object, boolean)
	 */
	protected Object coerce(final IObject agent, final IScope scope, final Object v) throws GamaRuntimeException {
		// Fast path when runtime value already matches the declared primitive/value type.
		if (v != null) {
			switch (typeId) {
				case IType.FLOAT -> { if (v instanceof Double) return v; }
				case IType.INT -> { if (v instanceof Integer) return v; }
				case IType.BOOL -> { if (v instanceof Boolean) return v; }
				case IType.STRING -> { if (v instanceof String) return v; }
				case IType.COLOR -> { if (v instanceof gama.api.types.color.IColor) return v; }
				case IType.POINT -> { if (v instanceof gama.api.types.geometry.IPoint) return v; }
				default -> {}
			}
		}
		return type.cast(scope, v, null, false);
	}

	@Override
	public String toString() {
		StringBuilder result = new StringBuilder().append(isNotModifiable() ? IKeyword.CONST : IKeyword.VAR);
		result.append(" ").append(type).append("[").append(getName()).append("]");
		return result.toString();
	}

	@Override
	public void setValue(final IScope scope, final Object initial) {
		final IExpressionDescription desc = GAML.getExpressionDescriptionFactory().createConstant(initial);
		initExpression = desc.getExpression();
		setFacet(IKeyword.INIT, desc);
		// computeSpeciesConst();
	}

	/**
	 * Returns true if this attribute has backing storage that deserves a typed slot: every declared attribute without
	 * {@code function:} that is either plain storage (no Java accessor) or writable through a Java setter provided by a
	 * skill or architecture (e.g. {@code speed}, {@code heading}). Getter-only attributes are computed and get no slot.
	 * Accessors implemented by the agent class itself (location, shape, name, host...) keep their values in Java fields
	 * and get no slot either: should they ever store their value by name, it goes to the overflow map.
	 */
	public boolean isSlottable() {
		if (functionExpression != null) return false;
		if (getter == null && setter == null) return true;
		return setter != null && (sSkill != null || gSkill != null);
	}

	/** Whether this attribute is read or written through a Java accessor whose storage is reached by name. */
	private boolean hasStoringAccessor() {
		return (getter != null || setter != null) && directBuiltinKind == DIRECT_NONE;
	}

	/** Subclasses with min/max clamping override this to report active range constraints. */
	protected boolean hasRangeConstraints() { return false; }

	/** Assigns typed slot coordinates computed by {@link gama.api.kernel.object.AttributeLayout}. */
	public void assignSlot(final byte kind, final int typedIndex, final int bitIndex) {
		this.slotKind = kind;
		this.slotIndex = typedIndex;
		this.slotBitIndex = bitIndex;
		this.directSlotWritable = kind != gama.api.kernel.object.AttributeLayout.SLOT_NONE && getter == null
				&& setter == null && !isConstant && !mustNotifyOfChanges && amongExpression == null && !hasRangeConstraints();
	}

	/**
	 * Returns the kind of the slot that can be read directly in place of this attribute's value. The slot of an
	 * attribute with a Java getter is its backing storage, reserved to its accessors: it is not reported here, so
	 * that compiled code and other fast paths keep calling the getter.
	 */
	@Override
	public byte getSlotKind() { return getter == null ? slotKind : gama.api.kernel.object.AttributeLayout.SLOT_NONE; }

	@Override
	public int getSlotIndex() { return getter == null ? slotIndex : -1; }

	@Override
	public int getSlotBitIndex() { return getter == null ? slotBitIndex : -1; }

	/** Returns the kind of the backing storage slot, including the one of an accessor-backed attribute. */
	public byte getStorageSlotKind() { return slotKind; }

	/** Returns the bit index of the backing storage slot, including the one of an accessor-backed attribute. */
	public int getStorageSlotBitIndex() { return slotBitIndex; }

	@Override
	public boolean isDirectSlotWritable() { return directSlotWritable; }

	/** True when this attribute has a setter (e.g. GridSkill.setColor) with no listeners, among:, or range constraints. */
	public boolean isSimpleSetterWritable() {
		return setter != null && !isConstant && !mustNotifyOfChanges && amongExpression == null
				&& !hasRangeConstraints() && !isFunction();
	}

	@Override
	public boolean hasLazyInitCheck() { return checkLazyInit; }

	@Override
	public byte getDirectBuiltinKind() { return directBuiltinKind; }

	@Override
	public IExpression<?> getUpdateExpression() { return updateExpression; }

	@Override
	public void dispose() {
		super.dispose();
		initer = null;
		getter = null;
		setter = null;
		sSkill = null;
		gSkill = null;
		slotKind = gama.api.kernel.object.AttributeLayout.SLOT_NONE;
		slotIndex = -1;
		slotBitIndex = -1;
		directSlotWritable = false;
		compiledInit.clear();
		compiledUpdate.clear();
		compiledFunction.clear();
	}

	/** Compiles the {@code init:}, {@code update:} and {@code function:} expressions ahead of their first use. */
	public void precompileExpressions(final gama.api.kernel.object.IClass owner,
			final gama.api.kernel.object.IClass model) {
		compiledInit.getForOwner(owner, model, initExpression, IExecutionAccelerator::compileExpression);
		compiledUpdate.getForOwner(owner, model, updateExpression, IExecutionAccelerator::compileExpression);
		compiledFunction.getForOwner(owner, model, functionExpression, IExecutionAccelerator::compileExpression);
	}

	@Override
	public boolean isParameter() { return getDescription().isParameter(); }

	@Override
	public IVariableDescription getDescription() { return (IVariableDescription) description; }

	@Override
	public boolean isUpdatable() { return updateExpression != null && !isNotModifiable; }

	@Override
	public boolean isFunction() { return functionExpression != null; }

	/** Returns the {@code function:} ({@code ->}) expression of this attribute, or {@code null} if not a function. */
	public IExpression<?> getFunctionExpression() { return functionExpression; }

	@Override
	public IType getType() { return type; }

	/**
	 * Initializes this variable for the specified agent with the given value.
	 *
	 * <p>
	 * The initialization process follows this priority:
	 * <ol>
	 * <li>Use the provided value v if not null</li>
	 * <li>Evaluate the init expression if defined</li>
	 * <li>Call the initer helper if defined</li>
	 * <li>Use the type's default value</li>
	 * </ol>
	 *
	 * <p>
	 * The value is coerced to the variable's type and checked against any among constraints before being set.
	 * </p>
	 *
	 * @param scope
	 *            the current execution scope
	 * @param a
	 *            the agent for which to initialize this variable
	 * @param v
	 *            the initial value, or null to use init expression/default
	 * @throws GamaRuntimeException
	 *             if initialization fails (e.g., type mismatch, invalid among value)
	 *
	 * @see #coerce(IAgent, IScope, Object)
	 * @see #checkAmong(IAgent, IScope, Object)
	 */
	@Override
	public void initializeWith(final IScope scope, final IObject gamaObject, final Object v)
			throws GamaRuntimeException {
		initializeWith(scope, gamaObject, v, v != null);
	}

	@Override
	public boolean hasChangeListeners() {
		return listeners != null && !listeners.isEmpty() || onChangeExpression != null || on_changer != null;
	}

	@Override
	public boolean needsDefaultInitialization() {
		// User-declared init facets and variables with change listeners must always run initialization.
		if (initExpression != null || hasChangeListeners()) return true;
		if ((getter != null || functionExpression != null) && setter == null && initer == null) {
			// Computed getter-only variables hold no value: every read runs the Java getter or the '->' function
			// expression (function facet), so default-initializing them only stored a dead entry in the agent
			// overflow map (one per instance per computed var). User '->' declarations carry only the function
			// expression (no Java getter), which is why both must be tested here, as in isSlottable. Getters paired
			// with a setter or an initer keep their current behaviour, since the write path or the initer may have
			// creation side effects. Reads, is_present? and externally provided inits are unaffected: they never
			// relied on this dead entry.
			return false;
		}
		if (getDescription() != null && getDescription().isBuiltIn() && getter != null) {
			// Getter-only built-ins (index, grid_x, grid_y, neighbors, host, members...) have no setter; calling
			// initializeWith would only force MinimalAgent.attributes allocation to store a dead entry.
			if (setter == null && initer == null) return false;
			// Built-ins with no-op setters or lazy getters that do not need eager default allocation.
			if (initer == null) {
				final String n = getName();
				if (IKeyword.PEERS.equals(n) || IKeyword.AGENTS.equals(n) || IKeyword.NAME.equals(n)
						|| IKeyword.NEIGHBORS.equals(n) || "bands".equals(n) || "grid_value".equals(n)
						|| "grid_x".equals(n) || "grid_y".equals(n) || IKeyword.INDEX.equals(n))
					return false;
			}
		}
		return true;
	}

	@Override
	public void initializeWith(final IScope scope, final IObject gamaObject, final Object v, final boolean provided)
			throws GamaRuntimeException {
		final StopWatch w = GAMA.isBenchmarking() ? GAMA.benchmark(scope, this) : null;
		try {
			scope.setCurrentSymbol(this);
			if (v != null || provided && (type.id() == IType.LIST || type.id() == IType.MAP)) {
				_setVal(gamaObject, scope, v);
			} else if (initExpression != null) {
				final Object initVal;
				final ICompiledExpression ci = gamaObject == null ? null
						: compiledInit.get(scope, gamaObject.getSpecies(), initExpression,
								IExecutionAccelerator::compileExpression);
				if (ci == null) {
					initVal = scope.evaluateValue(initExpression, gamaObject);
				} else if (gamaObject == scope.getCurrentObjectOrAgent()) {
					initVal = ci.eval(scope, gamaObject);
				} else if (gamaObject instanceof IAgent ag && ag.dead()) {
					initVal = null;
				} else {
					final boolean pushed = scope.push(gamaObject);
					try {
						initVal = ci.eval(scope, gamaObject);
					} finally {
						if (pushed) { scope.pop(gamaObject); }
					}
				}
				_setVal(gamaObject, scope, initVal);
			} else if (initer != null) {
				final Object val = initer.run(scope, gamaObject instanceof IAgent agent ? agent : scope.getAgent(),
						gSkill == null ? gamaObject : gSkill);
				_setVal(gamaObject, scope, val);
			} else if (setter != null || hasChangeListeners() || (getter == null && functionExpression == null)) {
				// A bare variable (no accessor, no setter, no init, no listener) is only default-initialized to
				// pre-allocate its storage. If its storage already holds a value, another variable's initialization
				// stored it first through a side effect (e.g. an internal lazily-created object such as the physics
				// body, created by an earlier accessor-driven init): keep it instead of wiping it with the type
				// default, which would orphan the stored object and silently lose its state.
				if (getter == null && setter == null && !hasChangeListeners() && hasStorage(gamaObject)) {
					return;
				}
				_setVal(gamaObject, scope, getType().createDefaultValue(scope));
			}
			// Otherwise: computed variable with no Java setter, no init, no initer and no listener (a Java getter
			// or a '->' function expression provides the value on every read — note user '->' declarations carry
			// only the function expression, no getter, so both must be tested). Storing the type default here would
			// only write a dead entry into the object's overflow map. This is the path IObject.initializeAttributes
			// takes for every variable on every create, so guarding it here covers all creation paths; variables
			// with listeners keep their creation-time default so on_change still fires.
		} catch (final GamaRuntimeException e) {
			e.addContext("in initializing attribute " + getName());
			throw e;
		} finally {
			if (w != null) { w.close(); }
			scope.setCurrentSymbol(null);
		}
	}

	@Override
	public String getTitle() { return parameter; }

	@Override
	public String getCategory() {
		if (category == null) { category = IVariable.super.getCategory(); }
		return category;
	}

	// @Override
	// public Integer getDefinitionOrder() {
	// return definitionOrder;
	// }

	@Override
	public void setChildren(final Iterable<? extends ISymbol> commands) {
		// Not yet ready to behave like parameter (with 'on_change' moved at the end of the statement) because of the
		// possible usages of the block for other tasks (like fuction:)
		// final List<IStatement> statements = new ArrayList<>();
		// for (final ISymbol c : commands) {
		// if (c instanceof IStatement) { statements.add((IStatement) c); }
		// }
		// if (!statements.isEmpty()) {
		// final IDescription d =
		// DescriptionFactory.create(IKeyword.ACTION, getDescription(), IKeyword.NAME, "inline");
		// ActionStatement action = new ActionStatement(d);
		// action.setChildren(statements);
		// on_changer = action;
		// }
	}

	@Override
	public String getName() { return name; }

	@Override
	public void setName(final String name) { this.name = name; }

	/**
	 * Sets the value of this variable for the specified agent.
	 *
	 * <p>
	 * This method is the main entry point for changing a variable's value. It:
	 * <ul>
	 * <li>Prevents modification if the variable is constant</li>
	 * <li>Captures the old value if change notifications are needed</li>
	 * <li>Coerces the new value to the variable's type</li>
	 * <li>Validates the value against among constraints</li>
	 * <li>Triggers change listeners and on_change handlers if the value changed</li>
	 * </ul>
	 *
	 * @param scope
	 *            the current execution scope
	 * @param agent
	 *            the agent whose variable should be modified
	 * @param v
	 *            the new value to set
	 * @throws GamaRuntimeException
	 *             if the value is invalid or cannot be coerced
	 *
	 * @see #_setVal(IAgent, IScope, Object)
	 * @see #notifyOfValueChange(IScope, IAgent, Object, Object)
	 */
	@Override
	public final void setVal(final IScope scope, final IObject agent, final Object v) throws GamaRuntimeException {
		// Read-only attributes are written here by the Java code of their skill: GAML assignments are rejected by the
		// compiler, and inspectors, parameters and 'create with:' cannot target them
		if (isConstant) return;
		if (hasStoringAccessor() && isInOwnAccessor(agent)) {
			// Re-entrant write from this attribute's own accessor: store the coerced value, without calling the setter
			// again nor notifying (the outer access does it).
			writeStorage(agent, coerce(agent, scope, v));
			return;
		}
		final Object oldValue = !mustNotifyOfChanges ? null : value(scope, agent);
		_setVal(agent, scope, v);
		if (mustNotifyOfChanges && !Objects.equal(oldValue, v)) {
			internalNotifyOfValueChange(scope, agent, oldValue, v);
		}
	}

	/**
	 * Internal notify of value change.
	 *
	 * @param scope
	 *            the scope
	 * @param object
	 *            the agent
	 * @param oldValue
	 *            the old value
	 * @param newValue
	 *            the new value
	 */
	private void internalNotifyOfValueChange(final IScope scope, final IObject object, final Object oldValue,
			final Object newValue) {
		if (onChangeExpression != null) {
			if (on_changer == null) {
				on_changer = object.getSpecies().getAction(Cast.asString(scope, onChangeExpression.value(scope)));
			}
			scope.execute(on_changer, object, null);
		}

		if (listeners != null) {
			listeners.forEach(
					(listener, skill) -> { listener.run(scope, object instanceof IAgent agent ? agent : scope.getAgent(),
							skill == null ? object : skill, newValue); });
		}
	}

	/**
	 * Public method supposed to be only called from outside (e.g. in setLocation() for 'location') to trigger
	 * listeners. Notifies listeners declared in GAML (facet 'on_change:') and in Java (annotation 'listener'). Change
	 * the value of 'mustNotifyOfChanges' to false in order to avoid double notifications
	 *
	 * @param scope
	 * @param agent
	 * @param oldValue
	 * @param newValue
	 */
	@Override
	public final void notifyOfValueChange(final IScope scope, final IObject agent, final Object oldValue,
			final Object newValue) {
		// Read before writing to avoid dirtying this shared AttributeDeclaration cache line on every parallel agent move.
		if (mustNotifyOfChanges) { mustNotifyOfChanges = false; }
		if (hasChangeListeners()) { internalNotifyOfValueChange(scope, agent, oldValue, newValue); }
	}

	/**
	 * Sets the val.
	 *
	 * @param object
	 *            the agent
	 * @param scope
	 *            the scope
	 * @param v
	 *            the v
	 * @throws GamaRuntimeException
	 *             the gama runtime exception
	 */
	protected void _setVal(final IObject object, final IScope scope, final Object v) throws GamaRuntimeException {
		Object val = coerce(object, scope, v);
		val = checkAmong(object, scope, val);
		if (setter != null) {
			if (!hasStoringAccessor()) {
				runSetter(scope, object, val);
				return;
			}
			final AccessorFrame frame = ACCESSOR.get();
			final IObject previousOwner = frame.owner;
			final String previousName = frame.name;
			frame.owner = object;
			frame.name = name;
			try {
				runSetter(scope, object, val);
			} finally {
				frame.owner = previousOwner;
				frame.name = previousName;
			}
		} else if (slotKind != gama.api.kernel.object.AttributeLayout.SLOT_NONE && object.hasSlottedStorage()
				&& object.getAttributeLayout().matches(slotBitIndex, slotKind)) {
			switch (slotKind) {
				case gama.api.kernel.object.AttributeLayout.SLOT_INT -> {
					if (val instanceof Integer i) {
						object.setIntSlot(slotIndex, slotBitIndex, i);
						return;
					}
				}
				case gama.api.kernel.object.AttributeLayout.SLOT_DOUBLE -> {
					if (val instanceof Double d) {
						object.setDoubleSlot(slotIndex, slotBitIndex, d);
						return;
					}
				}
				case gama.api.kernel.object.AttributeLayout.SLOT_BOOL -> {
					if (val instanceof Boolean b) {
						object.setBoolSlot(slotIndex, slotBitIndex, b);
						return;
					}
				}
				default -> {
					object.setObjSlot(slotIndex, slotBitIndex, val);
					return;
				}
			}
			writeOverflow(object, val);
		} else {
			writeOverflow(object, val);
		}
		// if (isSpeciesConst) {
		// speciesWideValue = val;
		// }
	}

	// -------------------------------------------------------------------------------------------------------------
	// Accessor frames and backing storage. Java code reads and writes attributes only through the scoped API of
	// IAttributed (getAttribute(scope, name)...), which has the semantics of GAML. To let the Java getter and setter
	// of an attribute reach the value they manage, a scoped access to an attribute made while one of its own accessors
	// is running for the same object (on the same thread) reads or writes its backing storage instead: its slot when
	// it has one, its entry in the overflow map otherwise.
	// -------------------------------------------------------------------------------------------------------------

	/** The attribute whose accessor is running on the current thread, and its owner. */
	private static final class AccessorFrame {
		IObject owner;
		String name;
	}

	/** One mutable frame per thread, saved and restored around each accessor call. */
	private static final ThreadLocal<AccessorFrame> ACCESSOR = ThreadLocal.withInitial(AccessorFrame::new);

	private Object runGetter(final IScope scope, final IObject object) {
		return getter.run(scope, object instanceof IAgent agent ? agent : scope.getAgent(),
				gSkill == null ? object : gSkill);
	}

	private void runSetter(final IScope scope, final IObject object, final Object val) {
		setter.run(scope, object instanceof IAgent agent ? agent : scope.getAgent(), sSkill == null ? object : sSkill,
				val);
	}

	/** Whether one of the Java accessors of this attribute is running for {@code object} on this thread. */
	private boolean isInOwnAccessor(final IObject object) {
		final AccessorFrame frame = ACCESSOR.get();
		return frame.owner == object && name.equals(frame.name);
	}

	/** Whether the storage slot of this attribute belongs to the layout of {@code object}. */
	private boolean ownsStorageSlot(final IObject object) {
		return slotKind != gama.api.kernel.object.AttributeLayout.SLOT_NONE && object.hasSlottedStorage()
				&& object.getAttributeLayout().matches(slotBitIndex, slotKind);
	}

	/** Reads the backing storage: the slot when initialized, the overflow map otherwise. */
	private Object readStorage(final IObject object) {
		if (ownsStorageSlot(object) && object.isSlotInitialized(slotBitIndex)) return object.getSlotBoxed(slotKind,
				slotIndex);
		return readOverflow(object, null);
	}

	/** Whether the backing storage holds a value. */
	private boolean hasStorage(final IObject object) {
		if (ownsStorageSlot(object) && object.isSlotInitialized(slotBitIndex)) return true;
		final Map<String, Object> overflow = object.getOverflowAttributes(false);
		return overflow != null && overflow.containsKey(name);
	}

	/** Writes the backing storage: the slot when the value fits its kind, the overflow map otherwise. */
	private void writeStorage(final IObject object, final Object val) {
		if (ownsStorageSlot(object)) {
			switch (slotKind) {
				case gama.api.kernel.object.AttributeLayout.SLOT_INT -> {
					if (val instanceof Integer i) {
						object.setIntSlot(slotIndex, slotBitIndex, i);
						return;
					}
				}
				case gama.api.kernel.object.AttributeLayout.SLOT_DOUBLE -> {
					if (val instanceof Double d) {
						object.setDoubleSlot(slotIndex, slotBitIndex, d);
						return;
					}
				}
				case gama.api.kernel.object.AttributeLayout.SLOT_BOOL -> {
					if (val instanceof Boolean b) {
						object.setBoolSlot(slotIndex, slotBitIndex, b);
						return;
					}
				}
				default -> {
					object.setObjSlot(slotIndex, slotBitIndex, val);
					return;
				}
			}
		}
		writeOverflow(object, val);
	}

	/**
	 * Reads the value stored by name, i.e. outside of the slot of this attribute. Goes through the storage-level
	 * accessor of the object, which also covers a slot of another layout.
	 */
	@SuppressWarnings ("deprecation")
	private Object readOverflow(final IObject object, final Object absent) {
		return object.getAttribute(name, absent);
	}

	/** Writes the value by name at the storage level, which keeps the bookkeeping of the object (e.g. graphs). */
	@SuppressWarnings ("deprecation")
	private void writeOverflow(final IObject object, final Object val) {
		object.setAttribute(name, val);
	}

	@Override
	public boolean isPresentIn(final IScope scope, final IObject object) {
		return !hasStoringAccessor() || !isInOwnAccessor(object) || hasStorage(object);
	}

	@Override
	public double floatValue(final IScope scope, final IObject object) {
		if (slotKind == gama.api.kernel.object.AttributeLayout.SLOT_DOUBLE && ownsStorageSlot(object)
				&& object.isSlotInitialized(slotBitIndex)
				&& (getter == null || directBuiltinKind == DIRECT_NONE && isInOwnAccessor(object)))
			return object.getDoubleSlot(slotIndex);
		return IVariable.super.floatValue(scope, object);
	}

	@Override
	public int intValue(final IScope scope, final IObject object) {
		if (slotKind == gama.api.kernel.object.AttributeLayout.SLOT_INT && ownsStorageSlot(object)
				&& object.isSlotInitialized(slotBitIndex)
				&& (getter == null || directBuiltinKind == DIRECT_NONE && isInOwnAccessor(object)))
			return object.getIntSlot(slotIndex);
		return IVariable.super.intValue(scope, object);
	}

	@Override
	public boolean boolValue(final IScope scope, final IObject object) {
		if (slotKind == gama.api.kernel.object.AttributeLayout.SLOT_BOOL && ownsStorageSlot(object)
				&& object.isSlotInitialized(slotBitIndex)
				&& (getter == null || directBuiltinKind == DIRECT_NONE && isInOwnAccessor(object)))
			return object.getBoolSlot(slotIndex);
		return IVariable.super.boolValue(scope, object);
	}

	/** Whether a typed write can go straight to the slot: plain storage, or a re-entrant write from an accessor. */
	private boolean canWriteSlotDirectly(final byte kind, final IObject object) {
		if (slotKind != kind || !ownsStorageSlot(object)) return false;
		if (directSlotWritable) return true;
		return !isConstant && hasStoringAccessor() && isInOwnAccessor(object);
	}

	@Override
	public void setFloatVal(final IScope scope, final IObject object, final double value) {
		if (canWriteSlotDirectly(gama.api.kernel.object.AttributeLayout.SLOT_DOUBLE, object)) {
			object.setDoubleSlot(slotIndex, slotBitIndex, value);
		} else {
			setVal(scope, object, value);
		}
	}

	@Override
	public void setIntVal(final IScope scope, final IObject object, final int value) {
		if (canWriteSlotDirectly(gama.api.kernel.object.AttributeLayout.SLOT_INT, object)) {
			object.setIntSlot(slotIndex, slotBitIndex, value);
		} else {
			setVal(scope, object, value);
		}
	}

	@Override
	public void setBoolVal(final IScope scope, final IObject object, final boolean value) {
		if (canWriteSlotDirectly(gama.api.kernel.object.AttributeLayout.SLOT_BOOL, object)) {
			object.setBoolSlot(slotIndex, slotBitIndex, value);
		} else {
			setVal(scope, object, value);
		}
	}

	/**
	 * Check among.
	 *
	 * @param agent
	 *            the agent
	 * @param scope
	 *            the scope
	 * @param val
	 *            the val
	 * @return the object
	 * @throws GamaRuntimeException
	 *             the gama runtime exception
	 */
	protected Object checkAmong(final IObject agent, final IScope scope, final Object val) throws GamaRuntimeException {
		if (amongExpression == null) return val;
		final List among = GamaListFactory.castToList(scope, scope.evaluate(amongExpression, agent).getValue());
		if (among == null || among.contains(val)) return val;
		if (among.isEmpty()) return null;
		throw GamaRuntimeException.error(
				"Value " + val + " is not included in the possible values [" + among + "] of variable " + name, scope);
	}

	@Override
	public Object value(final IScope scope) throws GamaRuntimeException {
		return value(scope, scope.getCurrentObjectOrAgent());
	}

	/**
	 * Retrieves the current value of this variable for the specified agent.
	 *
	 * <p>
	 * The value retrieval process follows this priority:
	 * <ol>
	 * <li>Use the getter helper if defined (for skill-based variables)</li>
	 * <li>Evaluate the function expression if this is a function variable</li>
	 * <li>Get the initial value if the attribute hasn't been initialized yet</li>
	 * <li>Retrieve the stored attribute value from the agent</li>
	 * </ol>
	 *
	 * @param scope
	 *            the current execution scope
	 * @param object
	 *            the agent whose variable value should be retrieved
	 * @return the current value of this variable for the specified agent
	 * @throws GamaRuntimeException
	 *             if value retrieval fails
	 *
	 * @see #getInitialValue(IScope)
	 */
	@Override
	public Object readDirect(final IScope scope, final IObject object) {
		if (directBuiltinKind != DIRECT_NONE && object instanceof IAgent a) {
			return switch (directBuiltinKind) {
				case DIRECT_LOCATION -> a.getLocation(scope);
				case DIRECT_SHAPE -> a.getGeometry(scope);
				case DIRECT_INDEX -> a.getIndex();
				case DIRECT_NAME -> a.getName();
				case DIRECT_HOST -> a.getHost();
				default -> REQUIRES_SCOPE_PUSH;
			};
		}
		if (getter != null || functionExpression != null) return REQUIRES_SCOPE_PUSH;
		if (slotKind != gama.api.kernel.object.AttributeLayout.SLOT_NONE && object.hasSlottedStorage()
				&& object.getAttributeLayout().matches(slotBitIndex, slotKind)) {
			if (object.isSlotInitialized(slotBitIndex)) {
				return switch (slotKind) {
					case gama.api.kernel.object.AttributeLayout.SLOT_INT -> object.getIntSlot(slotIndex);
					case gama.api.kernel.object.AttributeLayout.SLOT_DOUBLE -> object.getDoubleSlot(slotIndex);
					case gama.api.kernel.object.AttributeLayout.SLOT_BOOL -> object.getBoolSlot(slotIndex);
					default -> object.getObjSlot(slotIndex);
				};
			}
		}
		if (checkLazyInit) {
			final Object stored = readOverflow(object, ABSENT_ATTRIBUTE);
			return stored == ABSENT_ATTRIBUTE ? REQUIRES_SCOPE_PUSH : stored;
		}
		return readOverflow(object, null);
	}

	@Override
	public Object value(final IScope scope, final IObject object) throws GamaRuntimeException {
		// if (isSpeciesConst) { return speciesWideValue; }
		if (getter != null) {
			if (directBuiltinKind != DIRECT_NONE) return runGetter(scope, object);
			final AccessorFrame frame = ACCESSOR.get();
			if (frame.owner == object && name.equals(frame.name)) {
				// A re-entrant read from inside the Java getter of this attribute reaches its backing storage.
				// Getter-only variables with no init, initer, setter or listener hold no storage at creation
				// (needsDefaultInitialization skips them to avoid dead overflow entries). Materialize the
				// declared type default on demand, as the creation-time initialization used to store it, so
				// getters that lazily fill their own backing collection (read the initially-empty list, fill
				// it, return it) still see and mutate persistent storage instead of getting null.
				if (!hasStorage(object)) {
					final Object defaultValue = getType().createDefaultValue(scope);
					if (defaultValue == null) return null;
					writeStorage(object, defaultValue);
					return defaultValue;
				}
				return readStorage(object);
			}
			final IObject previousOwner = frame.owner;
			final String previousName = frame.name;
			frame.owner = object;
			frame.name = name;
			try {
				return runGetter(scope, object);
			} finally {
				frame.owner = previousOwner;
				frame.name = previousName;
			}
		}
		if (functionExpression != null) {
			final ICompiledExpression cf = resolveCompiledFunction(scope, object,
					object == null ? null : object.getSpecies());
			if (cf != null) {
				if (!cf.needsScopePush()) {
					if (object instanceof IAgent a && a.dead()) return null;
					return cf.eval(scope, object);
				}
				if (object == scope.getCurrentObjectOrAgent()) return cf.eval(scope, object);
				if (object instanceof IAgent a && a.dead()) return null;
				final boolean pushed = scope.push(object);
				try {
					return cf.eval(scope, object);
				} finally {
					if (pushed) { scope.pop(object); }
				}
			}
			return scope.evaluateValue(functionExpression, object);
		}
		if (slotKind != gama.api.kernel.object.AttributeLayout.SLOT_NONE && object.hasSlottedStorage()
				&& object.getAttributeLayout().matches(slotBitIndex, slotKind)) {
			if (object.isSlotInitialized(slotBitIndex)) {
				return switch (slotKind) {
					case gama.api.kernel.object.AttributeLayout.SLOT_INT -> object.getIntSlot(slotIndex);
					case gama.api.kernel.object.AttributeLayout.SLOT_DOUBLE -> object.getDoubleSlot(slotIndex);
					case gama.api.kernel.object.AttributeLayout.SLOT_BOOL -> object.getBoolSlot(slotIndex);
					default -> object.getObjSlot(slotIndex);
				};
			}
		}
		// Var not yet initialized. May happen when asking for its value while initializing an editor
		// See Issue #2781 + Issue #3920
		if (checkLazyInit) {
			final Object stored = readOverflow(object, ABSENT_ATTRIBUTE);
			return stored == ABSENT_ATTRIBUTE ? getInitialValue(scope) : stored;
		}
		return readOverflow(object, null);
	}

	private ICompiledExpression resolveCompiledFunction(final IScope scope, final IObject object,
			final gama.api.kernel.object.IClass species) {
		if (object == null) return null;
		// Fast path: once precompiled, skip per-call ExecutionAcceleration.isActive() / species checks while still
		// honoring benchmarking and dynamic global compilation toggles.
		if (!GAMA.isBenchmarking() && gama.api.compilation.acceleration.ExecutionAcceleration.isGloballyEnabled()) {
			final ICompiledExpression cached = compiledFunction.compiled();
			if (cached != null) return cached;
		}
		return compiledFunction.get(scope, species, functionExpression, IExecutionAccelerator::compileExpression);
	}

	/**
	 * Fast read entry point for compiled bytecode that has already verified {@code object.getSpecies() == species}
	 * and {@code !object.dead()}.
	 */
	public Object valueForKnownSpecies(final IScope scope, final IObject object,
			final gama.api.kernel.object.IClass species) throws GamaRuntimeException {
		if (getter == null && functionExpression != null) {
			final ICompiledExpression cf = resolveCompiledFunction(scope, object, species);
			if (cf != null) {
				if (!cf.needsScopePush() || object == scope.getCurrentObjectOrAgent()) return cf.eval(scope, object);
				final boolean pushed = scope.push(object);
				try {
					return cf.eval(scope, object);
				} finally {
					if (pushed) { scope.pop(object); }
				}
			}
			return scope.evaluateValue(functionExpression, object);
		}
		return value(scope, object);
	}

	/** Unboxed {@code double} read for compiled {@code function:} attributes on a verified living agent/object. */
	public double doubleValueForKnownSpecies(final IScope scope, final IObject object,
			final gama.api.kernel.object.IClass species) throws GamaRuntimeException {
		if (getter == null && functionExpression != null) {
			final ICompiledExpression cf = resolveCompiledFunction(scope, object, species);
			if (cf != null) {
				if (!cf.needsScopePush() || object == scope.getCurrentObjectOrAgent())
					return cf.evalDouble(scope, object);
				final boolean pushed = scope.push(object);
				try {
					return cf.evalDouble(scope, object);
				} finally {
					if (pushed) { scope.pop(object); }
				}
			}
			final Object v = scope.evaluateValue(functionExpression, object);
			return v instanceof Number n ? n.doubleValue() : Cast.asFloat(scope, v);
		}
		final Object v = value(scope, object);
		return v instanceof Number n ? n.doubleValue() : Cast.asFloat(scope, v);
	}

	/** Unboxed {@code int} read for compiled {@code function:} attributes on a verified living agent/object. */
	public int intValueForKnownSpecies(final IScope scope, final IObject object,
			final gama.api.kernel.object.IClass species) throws GamaRuntimeException {
		if (getter == null && functionExpression != null) {
			final ICompiledExpression cf = resolveCompiledFunction(scope, object, species);
			if (cf != null) {
				if (!cf.needsScopePush() || object == scope.getCurrentObjectOrAgent())
					return cf.evalInt(scope, object);
				final boolean pushed = scope.push(object);
				try {
					return cf.evalInt(scope, object);
				} finally {
					if (pushed) { scope.pop(object); }
				}
			}
			final Object v = scope.evaluateValue(functionExpression, object);
			return v instanceof Number n ? n.intValue() : Cast.asInt(scope, v);
		}
		final Object v = value(scope, object);
		return v instanceof Number n ? n.intValue() : Cast.asInt(scope, v);
	}

	/** Unboxed {@code boolean} read for compiled {@code function:} attributes on a verified living agent/object. */
	public boolean boolValueForKnownSpecies(final IScope scope, final IObject object,
			final gama.api.kernel.object.IClass species) throws GamaRuntimeException {
		if (getter == null && functionExpression != null) {
			final ICompiledExpression cf = resolveCompiledFunction(scope, object, species);
			if (cf != null) {
				if (!cf.needsScopePush() || object == scope.getCurrentObjectOrAgent())
					return cf.evalBool(scope, object);
				final boolean pushed = scope.push(object);
				try {
					return cf.evalBool(scope, object);
				} finally {
					if (pushed) { scope.pop(object); }
				}
			}
			final Object v = scope.evaluateValue(functionExpression, object);
			return v instanceof Boolean b ? b : Cast.asBool(scope, v);
		}
		final Object v = value(scope, object);
		return v instanceof Boolean b ? b : Cast.asBool(scope, v);
	}

	@Override
	public Object getUpdatedValue(final IScope scope) {
		final IObject self = scope.getCurrentObjectOrAgent();
		// Fast path: once the compiled update form is cached, skip the per-evaluation acceleration checks
		// (benchmarking, tracing, accelerator and per-species compilation suppression). They are still applied
		// when the form is first resolved and after compiledUpdate.clear(); the benchmarking guard keeps the
		// interpreter-based tracing/benchmarking flow intact, mirroring CompiledBodyExpression.value.
		if (!GAMA.isBenchmarking()) {
			final ICompiledExpression cached = compiledUpdate.compiled();
			if (cached != null) return cached.eval(scope, self);
		}
		final ICompiledExpression ce = compiledUpdate.get(scope, self == null ? null : self.getSpecies(),
				updateExpression, IExecutionAccelerator::compileExpression);
		return ce == null ? updateExpression.value(scope) : ce.eval(scope, self);
	}

	@Override
	public Comparable getMinValue(final IScope scope) {
		return null;
	}

	@Override
	public Comparable getMaxValue(final IScope scope) {
		return null;
	}

	@Override
	public Comparable getStepValue(final IScope scope) {
		return null;
	}

	@Override
	public List getAmongValue(final IScope scope) {
		if (amongExpression == null) return null;
		try {
			return GamaListFactory.castToList(scope, amongExpression.value(scope), getType(), false);
		} catch (final GamaRuntimeException e) {
			return null;
		}
	}

	@Override
	public Object getInitialValue(final IScope scope) {
		if (initExpression != null) {
			try {
				return initExpression.value(scope);
			} catch (final GamaRuntimeException e) {
				return null;
			}
		}
		return value(scope);
	}

	@Override
	public String getUnitLabel(final IScope scope) {
		return null;
	}

	@Override
	public void setUnitLabel(final String label) {}

	@Override
	public boolean isEditable() { return !isNotModifiable; }

	/**
	 * Method isDefined()
	 *
	 * @see gama.api.gaml.symbols.IParameter#isDefined()
	 */
	@Override
	public boolean isDefined() { return true; }

	/**
	 * Method setDefined()
	 *
	 * @see gama.api.gaml.symbols.IParameter#setDefined(boolean)
	 */
	@Override
	public void setDefined(final boolean b) {}

	@Override
	public boolean acceptsSlider(final IScope scope) {
		// No facets are available to describe whether or not a slider should be
		// defined. AD change: if we are int or float and max, min and step are defined, we accept it for number
		// variables;
		return false;
	}

	@Override
	public void setEnclosing(final ISymbol enclosing) {
		if (enclosing instanceof ISpecies spec) {
			buildHelpers(spec);
		} else if (enclosing instanceof IClass clazz) {
			getter = getDescription().getGetter();
			initer = getDescription().getIniter();
			setter = getDescription().getSetter();
			final Class<?> base = clazz.getDescription().getJavaBase();
			for (final Class<?> implementation : JavaUtils.collectImplementationClasses(base, List.of(),
					IVariable.getListenersByName(getName()))) {
				for (final IGamaHelper helper : IVariable.getListenersByClass(implementation)) {
					if (getName().equals(helper.getName())) {
						if (listeners == null) { listeners = new HashMap<>(); }
						listeners.put(helper, null);
					}
				}
			}
			mustNotifyOfChanges = listeners != null || onChangeExpression != null || on_changer != null;
		}
	}

	@Override
	public boolean isMicroPopulation() {
		final IVariableDescription desc = getDescription();
		if (desc == null) return false;
		return desc.isSynthetic();
	}

	@Override
	public List<IColor> getColors(final IScope scope) {
		// No facet available to describe a potential color
		return null;
	}

	@Override
	public IColor getColor(final IScope scope) {
		return null;
	}

	@Override
	public boolean isNotModifiable() { return isNotModifiable; }

	@Override
	public boolean isDefinedInExperiment() { return getDescription().isDefinedInExperiment(); }

	@Override
	public void setValueNoCheckNoNotification(final Object value) {
		// Do nothing for the moment ? Vars are not supposed to be changed that way
	}

}
