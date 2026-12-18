/*******************************************************************************************************
 *
 * ExperimentParameter.java, in gama.core, is part of the source code of the GAMA modeling and simulation platform
 * (v.2025-03).
 *
 * (c) 2007-2026 UMI 209 UMMISCO IRD/SU & Partners (IRIT, MIAT, ESPACE-DEV, CTU)
 *
 * Visit https://github.com/gama-platform/gama for license information and contacts.
 *
 ********************************************************************************************************/
package gama.core.experiment.parameters;

import java.time.Duration;
import java.time.LocalDateTime;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;

import org.eclipse.emf.ecore.EObject;
import org.locationtech.jts.util.NumberUtil;

import gama.annotations.doc;
import gama.annotations.example;
import gama.annotations.facet;
import gama.annotations.facets;
import gama.annotations.inside;
import gama.annotations.symbol;
import gama.annotations.usage;
import gama.annotations.constants.IKeyword;
import gama.annotations.support.IConcept;
import gama.annotations.support.ISymbolKind;
import gama.api.GAMA;
import gama.api.annotations.validator;
import gama.api.compilation.descriptions.IDescription;
import gama.api.compilation.descriptions.IExperimentDescription;
import gama.api.compilation.descriptions.IVariableDescription;
import gama.api.constants.IGamlIssue;
import gama.api.exceptions.GamaRuntimeException;
import gama.api.gaml.GAML;
import gama.api.gaml.expressions.IExpression;
import gama.api.gaml.expressions.IExpressionDescription;
import gama.api.gaml.statements.ActionStatement;
import gama.api.gaml.statements.IStatement;
import gama.api.gaml.symbols.IParameter;
import gama.api.gaml.symbols.ISymbol;
import gama.api.gaml.symbols.IVariable;
import gama.api.gaml.symbols.Symbol;
import gama.api.gaml.types.Cast;
import gama.api.gaml.types.GamaDateType;
import gama.api.gaml.types.IType;
import gama.api.gaml.types.Types;
import gama.api.gaml.variables.AttributeDeclaration;
import gama.api.kernel.simulation.ISimulationAgent;
import gama.api.kernel.simulation.ITopLevelAgent;
import gama.api.kernel.species.IExperimentSpecies;
import gama.api.runtime.IExecutable;
import gama.api.runtime.scope.IScope;
import gama.api.types.color.IColor;
import gama.api.types.date.GamaDateFactory;
import gama.api.types.date.GamaDateInterval;
import gama.api.types.date.IDate;
import gama.api.types.geometry.GamaPointFactory;
import gama.api.types.geometry.IPoint;
import gama.api.types.list.GamaListFactory;
import gama.core.experiment.ParameterScope;
import gama.core.experiment.parameters.ExperimentParameter.ExperimentParameterValidator;

/**
 * Parameter expressions follow the targeted variable's model or experiment context. Simulation parameter initialization
 * uses an isolated configuration context; dynamic facets use a live simulation only when its scope is supplied explicitly.
 */
@facets (
		value = { @facet (
				name = IKeyword.NAME,
				type = IType.LABEL,
				optional = true,
				doc = @doc ("The message displayed in the interface")),
				@facet (
						name = IKeyword.TYPE,
						type = IType.TYPE_ID,
						optional = true,
						doc = @doc ("the variable type")),
				@facet (
						name = IKeyword.INIT,
						type = IType.NONE,
						optional = true,
						doc = @doc ("the init value")),
				@facet (
						name = IKeyword.MIN,
						type = IType.NONE,
						optional = true,
						doc = @doc ("the minimum value")),
				@facet (
						name = IKeyword.MAX,
						type = IType.NONE,
						optional = true,
						doc = @doc ("the maximum value")),
				@facet (
						name = IKeyword.CATEGORY,
						type = { IType.STRING },
						optional = true,
						doc = @doc ("a category label, used to group parameters in the interface")),
				@facet (
						name = IKeyword.OF,
						type = IType.LABEL,
						values = { IKeyword.EXPERIMENT, IKeyword.SIMULATION },
						optional = true,
						doc = @doc ("The owner of the target variable and parameter expressions: simulation (default) or experiment. There is no implicit fallback between owners.")),
				@facet (
						name = IKeyword.VAR,
						type = IType.ID,
						optional = false,
						doc = @doc ("The target variable, looked up only in the owner selected by of: (simulation by default).")),
				@facet (
						name = IKeyword.UNIT,
						type = { IType.STRING, IType.FLOAT, IType.INT },
						optional = true,
						doc = @doc ("""
								The unit used to display the value of the parameter (display only: stored values, min, max and step \
								are never modified). Either a constant numeric expression, like #h, #km/#h or #percent, which converts \
								float values before displaying them (e.g. 0.25 with unit: #percent is shown as 25 %); or a string. \
								A string that can be interpreted as such an expression (e.g. "#km/#h") converts float values in the same way; \
								any other string (e.g. "items", "m/min" or "%") is only displayed as a label after the value. \
								Sliders display the converted value followed by the unit; text editors keep the original value editable \
								and display the converted value, or only the label, beside it. Int parameters only accept string labels. \
								Calendar-dependent units (#month, #year) and non-positive factors are not supported.""")),
				@facet (
						name = IKeyword.ON_CHANGE,
						type = IType.NONE,
						optional = true,
						doc = @doc (
								// AD deprecation temporarily removed as this facet is used internally now
								// deprecated = "Move the block of statements at the end of the parameter declaration
								// instead",
								value = "An action or block executed on the owning experiment for experiment parameters, or on the explicitly selected simulation for simulation parameters. Simulation callbacks are not executed when changing configuration without a simulation context.")),
				@facet (
						name = IKeyword.ENABLES,
						type = IType.LIST,
						optional = true,
						doc = @doc ("a list of global variables whose parameter editors will be enabled when this parameter value is set to true or to a value that casts to true (they are otherwise disabled)")),
				@facet (
						name = IKeyword.DISABLES,
						type = IType.LIST,
						optional = true,
						doc = @doc ("a list of global variables whose parameter editors will be disabled when this parameter value is set to true or to a value that casts to true (they are otherwise enabled)")),
				@facet (
						name = IKeyword.UPDATES,
						type = IType.LIST,
						optional = true,
						doc = @doc ("""
								a list of global variables whose parameter editors will be updated when this parameter value is changed \
								(their min, max, step and among values will be updated accordingly if they depend on this parameter. \
								Note that it might lead to some inconsistencies, for instance a parameter value which becomes out of range, \
								or which does not belong anymore to a list of possible values. In these cases, the value of the affected parameter will not change)""")),
				@facet (
						name = "in_workspace",
						type = IType.BOOL,
						optional = true,
						doc = @doc ("Makes only sense for file parameters. Whether the file selector will be restricted to the workspace or not")),
				@facet (
						name = "extensions",
						type = IType.LIST,
						of = IType.STRING,
						optional = true,
						doc = @doc ("Makes only sense for file parameters. A list of file extensions (like 'gaml', 'shp', etc.) that restricts the choice offered to the users to certain file types (folders not concerned). Default is empty, effectively accepting all files")),
				@facet (
						name = "slider",
						type = IType.BOOL,
						optional = true,
						doc = @doc ("Whether or not to display a slider for entering an int or float value. Default is true when max and min values are defined, false otherwise. "
								+ "If no max or min value is defined, setting this facet to true will have no effect")),
				@facet (
						name = "colors",
						type = IType.LIST,
						of = IType.COLOR,
						optional = true,
						doc = @doc ("""
								The colors of the control in the UI. An empty list has no effects. Only used for sliders and switches so far. For sliders, \
								3 colors will allow to specify the color of the left section, the thumb and the right section (in this order); 2 colors will \
								define the left and right sections only (thumb will be dark green); 1 color will define the left section and the thumb. \
								For switches, 2 colors will define the background for respectively the left 'true' and right 'false' sections. 1 color will define both backgrounds""")),
				@facet (
						name = "labels",
						type = IType.LIST,
						of = IType.STRING,
						optional = true,
						doc = @doc ("The labels that will be displayed for switches (instead of True/False)")),
				@facet (
						name = IKeyword.STEP,
						type = IType.FLOAT,
						optional = true,
						doc = @doc ("the increment step (mainly used in batch mode to express the variation step between simulation)")),

				@facet (
						name = "read_only",
						type = IType.BOOL,
						optional = true,
						doc = @doc ("Whether this parameter is read-only or editable")),
				@facet (
						name = IKeyword.AMONG,
						type = IType.LIST,
						optional = true,
						doc = @doc ("the list of possible values that this parameter can take")),
				@facet (
						name = "explore",
						type = IType.BOOL,
						optional = true,
						doc = @doc ("Whether this parameter is included in batch exploration. By default, the current inference is preserved: booleans and parameters with among:, or both min: and max:, are explored.")) },
		omissible = IKeyword.NAME)
@symbol (
		name = { IKeyword.PARAMETER },
		kind = ISymbolKind.PARAMETER,
		with_sequence = true,

		concept = { IConcept.EXPERIMENT, IConcept.PARAMETER })
@inside (
		kinds = { ISymbolKind.EXPERIMENT })
@validator (ExperimentParameterValidator.class)
@doc (
		value = """
				The parameter statement specifies which global or experiment attributes can change between batch simulations \
				or through the GUI. In batch experiments, explore: true or explore: false explicitly includes or excludes \
				a parameter from automatic exploration; without it, the existing behavior is preserved. explore: true requires \
				a value domain (among:, or both min: and max:) except for booleans. A fixed parameter can set a global \
				variable's initial value with init:. This facet does not restrict values supplied by explicit with: or from: \
				exploration plans. For example: `parameter "Initial value" var: count init: 10 explore: false;`. \
				of: simulation (the default) selects the model context; of: experiment selects the \
				experiment context, including for names shared by both owners such as seed. Before a simulation is selected, expressions use configured parameter \
				values and the initial values of other globals, never values borrowed from a running simulation; self and world \
				are unavailable in that configuration context. Dynamic bounds and display facets use the selected simulation \
				when explicitly evaluated in its scope. Experiment-owned parameters retain their experiment context.""",
		usages = { @usage (
				value = "In gui experiment, the general syntax is the following:",
				examples = { @example (
						value = "experiment MyExperiment mode: gui category: cat { parameter title var: global_var; }",
						isExecutable = false) }),
				@usage (
						value = "In batch experiment, the two following syntaxes can be used to describe the possible values of a parameter:",
						examples = { @example (
								value = "parameter 'Value of toto:' var: toto among: [1, 3, 7, 15, 100]; ",
								isExecutable = false),
								@example (
										value = "parameter 'Value of titi:' var: titi min: 1 max: 100 step: 2; ",
										isExecutable = false),
								@example (
										value = "parameter 'Initial value' var: flag init: true explore: false;",
										isExecutable = false) }),
				@usage (
						value = "The unit: facet changes how a value is displayed, never the value itself. A numeric unit converts float values (stored in GAMA's base units) before display, while a string that is not a numeric expression is a simple label:",
						examples = { @example (
								value = "parameter 'Duration' var: duration min: 1#h max: 10#h step: 15#mn unit: #h; // a duration of 9000.0 (s) is displayed as 2.5 h",
								isExecutable = false),
								@example (
										value = "parameter 'Speed' var: speed min: 0.0 max: 50#km/#h unit: #km/#h; // 10.0 (m/s) is displayed as 36 km/h",
										isExecutable = false),
								@example (
										value = "parameter 'Density' var: density min: 0.0 max: 1.0 step: 0.05 unit: #percent; // 0.7 is displayed as 70 %",
										isExecutable = false),
								@example (
										value = "parameter 'Flood speed' var: flood_speed unit: \"m/min\"; // label only: 5.0 is displayed as 5.0 with m/min beside it",
										isExecutable = false),
								@example (
										value = "parameter 'Opening hour' var: opening_hour min: 6 max: 12 unit: \"h\"; // int parameters only accept labels",
										isExecutable = false) }), })
@SuppressWarnings ({ "rawtypes" })
public class ExperimentParameter extends Symbol implements IParameter.Batch {

	private static final String EXPLORE = "explore";

	/**
	 * The Class ExperimentParameterValidator.
	 */
	public static class ExperimentParameterValidator extends AttributeDeclaration.VarValidator {
		@Override
		public void validate(final IDescription vd) {
			super.validate(vd);
			final IExpression<?> unit = vd.getFacetExpr(IKeyword.UNIT);
			if (unit != null && unit.getGamlType().id() != IType.STRING) {
				if (!unit.isConst()
						|| !(unit.value(null) instanceof Number factor) || !Double.isFinite(factor.doubleValue())
						|| factor.doubleValue() <= 0) {
					vd.error("unit: expects a constant numeric expression with a positive finite factor (e.g. #km/#h), "
							+ "or a string label.", IGamlIssue.WRONG_TYPE, IKeyword.UNIT);
				} else if (vd.getGamlType().id() != IType.FLOAT) {
					vd.error("Unit conversion is only supported for float parameters. Use a string for a label without conversion.",
							IGamlIssue.WRONG_TYPE, IKeyword.UNIT);
				}
			}
			String varName = vd.getLitteral(IKeyword.VAR);
			final IVariableDescription targetedGlobalVar = findTargetedVar(vd, varName);
			final IExperimentDescription ed = (IExperimentDescription) vd.getEnclosingDescription();
			if (targetedGlobalVar != null && targetedGlobalVar.isDefinedInExperiment() && ed.isBatch()) {
				vd.info("This parameter will not be explored as " + varName
						+ " is an attribute of the experiment. Only attributes of the model/simulation, defined in 'global', can be explored by batch experiments.",
						IGamlIssue.WRONG_CONTEXT);
			}
			final IExpression<?> explore = vd.getFacetExpr(EXPLORE);
			if (explore != null) {
				if (!ed.isBatch()) {
					vd.warning("The explore: facet only applies to batch experiments.", IGamlIssue.WRONG_CONTEXT,
							EXPLORE);
				}
				if (!explore.isConst()) {
					vd.error("The explore: facet must be a constant boolean.", IGamlIssue.WRONG_TYPE, EXPLORE);
				} else if (ed.isBatch() && Cast.asBool(null, explore.value(null))) {
					if (targetedGlobalVar != null && targetedGlobalVar.isDefinedInExperiment()) {
						vd.error("Batch exploration can only vary model/global attributes, not experiment attributes.",
								IGamlIssue.WRONG_CONTEXT, EXPLORE);
					} else if (targetedGlobalVar != null && targetedGlobalVar.getGamlType().id() != IType.BOOL
							&& !vd.hasFacet(IKeyword.AMONG)
							&& !(vd.hasFacet(IKeyword.MIN) && vd.hasFacet(IKeyword.MAX))) {
						vd.error("explore: true requires among:, or both min: and max:, to define the parameter values.",
								IGamlIssue.MISSING_FACET, EXPLORE);
					}
				}
			}
		}
	}

	/** The undefined. */
	static final Object UNDEFINED = new Object();

	/** The value. */
	private Object value = UNDEFINED;

	/** The enables. */
	final private String[] disables, enables, extensions, updates, labels;

	/** The unit label. */
	String varName, title, category, unitLabel;

	private IExpression<?> unitExpression;

	private String unitExpressionLabel;

	private String parsedUnitLabel;

	private DisplayUnit parsedUnit;

	private DisplayUnit displayUnit;

	/** The type. */
	IType type = Types.NO_TYPE;

	/** The is editable. */
	boolean isEditable;

	/** The can be null. */
	boolean canBeNull;

	/** The is defined. */
	boolean isDefined = true;

	/** The is experiment. */
	// if true, means the target of the parameter is a variable defined in experiment
	boolean isExperiment = false;

	/** The on change. */
	final IExpression<?> init, among, min, max, step, slider, onChange, inWorkspace, readOnly;

	/** The listeners. */
	final List<ParameterChangeListener> listeners = new ArrayList<>();

	/** The action. */
	ActionStatement action;

	/**
	 * Instantiates a new experiment parameter.
	 *
	 * @param sd
	 *            the sd
	 * @throws GamaRuntimeException
	 *             the gama runtime exception
	 */
	public ExperimentParameter(final IDescription sd) throws GamaRuntimeException {
		super(sd);
		final IVariableDescription desc = (IVariableDescription) sd;
		setName(desc.getLitteral(IKeyword.VAR));
		type = desc.getGamlType();
		title = sd.getName();
		unitExpression = getFacet(IKeyword.UNIT);
		final IExpressionDescription unitDescription = sd.getFacet(IKeyword.UNIT);
		if (unitDescription != null) {
			unitExpressionLabel = unitLabelOf(sourceOf(sd, unitDescription));
		}
		min = getFacet(IKeyword.MIN);
		final IScope runtimeScope = GAMA.getRuntimeScope();
		if (min != null && min.isConst()) { getMinValue(runtimeScope); }
		max = getFacet(IKeyword.MAX);
		if (max != null && max.isConst()) { getMaxValue(runtimeScope); }
		step = getFacet(IKeyword.STEP);
		if (step != null && step.isConst()) { getStepValue(runtimeScope); }
		among = getFacet(IKeyword.AMONG);
		// if (among != null && among.isConst()) { getAmongValue(runtimeScope); }
		onChange = getFacet(IKeyword.ON_CHANGE);
		if (onChange != null) {
			listeners.add((scope, v) -> {
				final ITopLevelAgent target = callbackTarget(scope);
				if (target == null) return;
				final String name = Cast.asString(scope, evaluate(scope, onChange, false));
				final IExecutable callback = target.getSpecies().getAction(name);
				if (callback == null)
					throw GamaRuntimeException.error("Unknown parameter callback " + name, scope);
				target.executeAction(callback);
			});

		}
		inWorkspace = getFacet("in_workspace");
		readOnly = getFacet("read_only");

		slider = getFacet("slider");
		final IExpressionDescription d = getDescription().getFacet(IKeyword.DISABLES);
		final IExpressionDescription e = getDescription().getFacet(IKeyword.ENABLES);
		final IExpressionDescription f = getDescription().getFacet(IKeyword.EXTENSIONS);
		final IExpressionDescription g = getDescription().getFacet(IKeyword.UPDATES);
		final IExpressionDescription h = getDescription().getFacet("labels");

		disables = d != null ? d.getStrings(getDescription(), false).toArray(new String[0]) : EMPTY_STRINGS;
		enables = e != null ? e.getStrings(getDescription(), false).toArray(new String[0]) : EMPTY_STRINGS;
		extensions = f != null ? f.getStrings(getDescription(), false).toArray(new String[0]) : EMPTY_STRINGS;
		updates = g != null ? g.getStrings(getDescription(), false).toArray(new String[0]) : EMPTY_STRINGS;
		String[] tab = h != null ? h.getStrings(getDescription(), false).toArray(new String[0]) : SWITCH_STRINGS;
		labels = tab.length != 2 ? SWITCH_STRINGS : tab;
		final IVariableDescription targetedGlobalVar = findTargetedVar(sd, varName);
		init = hasFacet(IKeyword.INIT) ? getFacet(IKeyword.INIT) : targetedGlobalVar.getFacetExpr(IKeyword.INIT);
		isEditable = !targetedGlobalVar.isUnmodifiable();
		if (isEditable && readOnly != null && readOnly.isConst()) {
			isEditable = !Cast.asBool(runtimeScope, readOnly.value(runtimeScope));
		}
		isExperiment = targetedGlobalVar.isDefinedInExperiment();

		setCategory(desc.getLitteral(IKeyword.CATEGORY));
	}

	/**
	 * Find targeted var.
	 *
	 * @param parameterDescription
	 *            the parameter description
	 * @return the variable description
	 */
	public static IVariableDescription findTargetedVar(final IDescription parameterDescription, final String varName) {
		return ((IExperimentDescription) parameterDescription.getEnclosingDescription()).getParameterTarget(varName,
				IExperimentDescription.isExperimentContext(parameterDescription));
	}

	private Object evaluate(final IScope scope, final IExpression<?> expression, final boolean configuration) {
		if (expression.isConst()) return expression.value(scope);
		if (scope == null) throw GamaRuntimeException.error("Parameter evaluation requires a context.", null);
		if (isExperiment) {
			final var experiment = scope.getExperiment();
			if (experiment == null)
				throw GamaRuntimeException.error("This parameter requires an experiment instance.", scope);
			try (IScope evaluation = experiment.getScope().detachedCopy("in experiment parameter")) {
				evaluation.push(this);
				return expression.value(evaluation);
			}
		}
		if (scope instanceof ParameterScope) return expression.value(scope);
		if (!configuration && scope.getRoot() instanceof ISimulationAgent) return expression.value(scope);
		try (IScope evaluation = new ParameterScope(configurationOwner(scope), scope.getExperiment())) {
			evaluation.push(this);
			return expression.value(evaluation);
		}
	}

	private IExperimentSpecies configurationOwner(final IScope scope) {
		if (scope.getExperiment() != null) {
			return scope.getExperiment().getSpecies();
		} else if (getDescription() != null && scope.getModel() != null) {
			final var owner = scope.getModel().getExperiment(getDescription().getEnclosingDescription().getName());
			if (owner != null) return owner;
		}
		throw GamaRuntimeException.error("No experiment configuration is available for parameter " + getName(), scope);
	}

	private ITopLevelAgent callbackTarget(final IScope scope) {
		// Configuration changes have no running simulation on which to execute GAML callbacks.
		if (scope instanceof ParameterScope) return null;
		if (isExperiment) return scope.getExperiment();
		return scope.getRoot() instanceof ISimulationAgent simulation ? simulation : null;
	}

	/**
	 * Instantiates a new experiment parameter.
	 *
	 * @param scope
	 *            the scope
	 * @param p
	 *            the p
	 */
	public ExperimentParameter(final IScope scope, final IParameter p) {
		this(scope, p, p.getTitle(), p.getCategory(), p.getAmongValue(scope), false);
	}

	/**
	 * Instantiates a new experiment parameter.
	 *
	 * @param scope
	 *            the scope
	 * @param p
	 *            the p
	 * @param title
	 *            the title
	 * @param category
	 *            the category
	 * @param among
	 *            the among
	 * @param canBeNull
	 *            the can be null
	 */
	public ExperimentParameter(final IScope scope, final IParameter p, final String title, final String category,
			final List among, final boolean canBeNull) {
		this(scope, p, title, category, null, among, canBeNull);
	}

	/**
	 * Instantiates a new experiment parameter.
	 *
	 * @param scope
	 *            the scope
	 * @param p
	 *            the p
	 * @param title
	 *            the title
	 * @param category
	 *            the category
	 * @param unit
	 *            the unit
	 * @param among
	 *            the among
	 * @param canBeNull
	 *            the can be null
	 */
	public ExperimentParameter(final IScope scope, final IParameter p, final String title, final String category,
			final String unit, final List among, final boolean canBeNull) {
		super(null);
		displayUnit = unit == null ? p.getDisplayUnit(scope) : new DisplayUnit(unit, 1d);
		this.slider = null;
		this.title = title;
		disables = EMPTY_STRINGS;
		enables = EMPTY_STRINGS;
		labels = EMPTY_STRINGS;
		this.canBeNull = canBeNull;
		// this.order = p.getDefinitionOrder();
		// this.amongValue = among;
		if (among != null) {
			this.among = GAML.getExpressionFactory().createConst(among);
		} else {
			this.among = null;
		}
		Object minValue = p.getMinValue(scope);
		if (minValue != null) {
			this.min = GAML.getExpressionFactory().createConst(minValue);
		} else {
			min = null;
		}
		Object maxValue = p.getMaxValue(scope);
		if (maxValue != null) {
			this.max = GAML.getExpressionFactory().createConst(maxValue);
		} else {
			max = null;
		}
		Object stepValue = p.getStepValue(scope);
		if (stepValue != null) {
			this.step = GAML.getExpressionFactory().createConst(stepValue);
		} else {
			step = null;
		}
		onChange = null;
		setName(p.getName());
		setCategory(category);
		setType(p.getType());
		if (p instanceof IVariable && getType().getGamlType().id() == IType.FILE) {
			init = ((IVariable) p).getFacet(IKeyword.INIT);
		} else {
			init = null;
			setValue(scope, p.getInitialValue(scope));
		}
		setEditable(p.isEditable(scope));
		this.isExperiment = p.isDefinedInExperiment();
		inWorkspace = null;
		readOnly = null;
		extensions = EMPTY_STRINGS;
		updates = EMPTY_STRINGS;
	}

	@Override
	public void setName(final String name2) {
		varName = name2;
		if (title == null) { title = name2; }
	}

	@Override
	public List<IColor> getColors(final IScope scope) {
		try {
			if (scope != null) { scope.push(this); }
			final IExpression<?> exp = getFacet("colors");
			return exp == null ? null
					: (List<IColor>) Types.LIST.cast(scope, evaluate(scope, exp, false), null, Types.INT, Types.COLOR, false);
		} finally {
			if (scope != null) { scope.pop(this); }
		}
	}

	@Override
	public IColor getColor(final IScope scope) {
		try {
			if (scope != null) { scope.push(this); }
			List<IColor> colors = getColors(scope);
			if (colors == null || colors.isEmpty()) return null;
			return colors.get(0);
		} finally {
			if (scope != null) { scope.pop(this); }
		}
	}

	@Override
	public void dispose() {
		super.dispose();
		listeners.clear();
	}

	/**
	 * Sets the type.
	 *
	 * @param iType
	 *            the new type
	 */
	private void setType(final IType iType) { type = iType; }

	@Override
	public boolean isEditable() {
		if (readOnly != null && !readOnly.isConst())
			throw GamaRuntimeException.error("Dynamic parameter editability requires an explicit evaluation scope.", null);
		return isEditable;
	}

	@Override
	public boolean isEditable(final IScope scope) {
		return isEditable && (readOnly == null || readOnly.isConst()
				|| !Cast.asBool(scope, evaluate(scope, readOnly, false)));
	}

	@Override
	public boolean isDefined() { return isDefined; }

	@Override
	public void setDefined(final boolean defined) { isDefined = defined; }

	@Override
	public void setEditable(final boolean editable) { isEditable = editable; }

	@Override
	public void addChangedListener(final ParameterChangeListener listener) {
		if (!listeners.contains(listener)) { listeners.add(listener); }
	}

	/**
	 * Verify min.
	 *
	 * @param newValue
	 *            the new value
	 * @return the object
	 */
	@SuppressWarnings ("unchecked")
	private Object verifyMin(final IScope scope, final Object newValue) {
		try {
			if (scope != null) { scope.push(this); }
			if (!(newValue instanceof Comparable nc)) return newValue;
			Comparable mc = getMinValue(scope);
			if (mc != null && mc.compareTo(nc) > 0) return mc;
			return newValue;
		} finally {
			if (scope != null) { scope.pop(this); }
		}
	}

	/**
	 * Verify max.
	 *
	 * @param newValue
	 *            the new value
	 * @return the object
	 */
	@SuppressWarnings ("unchecked")
	private Object verifyMax(final IScope scope, final Object newValue) {
		try {
			if (scope != null) { scope.push(this); }
			if (!(newValue instanceof Comparable nc)) return newValue;
			Comparable mc = getMaxValue(scope);
			if (mc != null && mc.compareTo(nc) < 0) return mc;
			return newValue;
		} finally {
			if (scope != null) { scope.pop(this); }
		}
	}

	/**
	 * Sets the and verify value.
	 *
	 * @param scope
	 *            the scope
	 * @param val
	 *            the val
	 */
	public void setAndVerifyValue(final IScope scope, final Object val) {
		try {
			if (scope != null) { scope.push(this); }
			final Object newValue = verifiedValue(scope, val);
			if (value != UNDEFINED) {
				for (final ParameterChangeListener listener : listeners) { listener.changed(scope, newValue); }
			}
			value = newValue;
		} finally {
			if (scope != null) { scope.pop(this); }
		}
	}

	private Object verifiedValue(final IScope scope, final Object val) {
		return filterWithAmong(scope, verifyMin(scope, verifyMax(scope, type.cast(scope, val, null, false))));
	}

	/** Applies a Parameters view edit to its live target and retains it for reload and new simulations. */
	public void setAgentValue(final IScope scope, final Object val) {
		final ITopLevelAgent target = isExperiment ? scope.getExperiment()
				: scope.getRoot() instanceof ISimulationAgent simulation ? simulation : null;
		if (target == null)
			throw GamaRuntimeException.error("No explicit parameter target is available for " + getName(), scope);
		try {
			scope.push(this);
			final Object newValue = verifiedValue(scope, val);
			// The target must be the current agent while its attribute is set (setters, on_change); as before, a
			// dead target or an interrupted scope leaves it untouched
			if (!target.dead() && !scope.interrupted()) {
				final boolean pushed = scope.push(target);
				try {
					target.setAttribute(scope, getName(), newValue);
				} finally {
					if (pushed) { scope.pop(target); }
				}
			}
			value = newValue;
			for (final ParameterChangeListener listener : listeners) { listener.changed(scope, newValue); }
		} finally {
			scope.pop(this);
		}
	}

	@Override
	public void setValueNoCheckNoNotification(final Object value) { this.value = value; }

	/**
	 * Filter with among.
	 *
	 * @param scope
	 *            the scope
	 * @param newValue
	 *            the new value
	 * @return the object
	 */
	private Object filterWithAmong(final IScope scope, final Object newValue) {
		try {
			if (scope != null) { scope.push(this); }
			List amongValue = getAmongValue(scope);
			if (amongValue == null || amongValue.isEmpty()) return newValue;
			if (Types.FLOAT.equals(this.getType())) {
				final double newDouble = Cast.asFloat(scope, newValue);
				for (final Object o : amongValue) {
					final Double d = Cast.asFloat(scope, o);
					final Double tolerance = 0.0000001d;
					if (NumberUtil.equalsWithTolerance(d, newDouble, tolerance)) return d;
				}

			} else if (amongValue.contains(newValue)) return newValue;
			return amongValue.get(0);
		} finally {
			if (scope != null) { scope.pop(this); }
		}
	}

	@Override
	public void setValue(final IScope scope, final Object val) {
		try {
			if (scope != null) { scope.push(this); }
			if (val == UNDEFINED) {
				List amongValue = getAmongValue(scope);
				if (amongValue != null) {
					value = amongValue.get(GAMA.getRandom(scope).between(0, amongValue.size() - 1));
				} else if (type.id() == IType.INT || type.id() == IType.FLOAT || type.id() == IType.POINT
						|| type.id() == IType.DATE) {
					value = drawRandomValue(scope);
				} else if (type.id() == IType.BOOL) {
					value = GAMA.getRandom(scope).between(1, 100) > 50;
				} else {
					value = null;
				}
				return;
			}
			setAndVerifyValue(scope, val);
		} finally {
			if (scope != null) { scope.pop(this); }
		}
	}

	@Override
	public void reinitRandomly(final IScope scope) {
		try {
			if (scope != null) { scope.push(this); }
			setValue(scope, UNDEFINED);
		} finally {
			if (scope != null) { scope.pop(this); }
		}
	}

	/**
	 * Draw random value.
	 *
	 * @param scope
	 *            the scope
	 * @return the comparable
	 */
	private Object drawRandomValue(final IScope scope) {
		try {
			if (scope != null) { scope.push(this); }
			Object minValue = getMinValue(scope);
			Object maxValue = getMaxValue(scope);
			Object stepValue = getStepValue(scope);
			return switch (type.id()) {
				case IType.INT -> {
					final int iMin = minValue == null ? Integer.MIN_VALUE : Cast.asInt(scope, minValue);
					final int iMax = maxValue == null ? Integer.MAX_VALUE : Cast.asInt(scope, maxValue);
					final int iStep = stepValue == null ? 1 : Cast.asInt(scope, stepValue);
					yield GAMA.getRandom(scope).between(iMin, iMax, iStep);
				}
				case IType.POINT -> {
					final IPoint pStep = stepValue == null ? GamaPointFactory.create(1, 1, 1)
							: GamaPointFactory.castToPoint(scope, stepValue);
					final IPoint pMin = minValue == null
							? GamaPointFactory.create(Double.MIN_VALUE, Double.MIN_VALUE, Double.MIN_VALUE)
							: GamaPointFactory.castToPoint(scope, minValue);
					final IPoint pMax = maxValue == null
							? GamaPointFactory.create(Double.MAX_VALUE, Double.MAX_VALUE, Double.MAX_VALUE)
							: GamaPointFactory.castToPoint(scope, maxValue);
					yield GAMA.getRandom(scope).between(pMin, pMax, pStep);
				}
				case IType.DATE -> {
					final double dStep = stepValue == null ? GamaDateType.DATES_TIME_STEP.getValue()
							: Cast.asFloat(scope, stepValue);
					final IDate dMin = minValue == null ? GamaDateFactory.createFromTemporal(LocalDateTime.now())
							.minus(Integer.MAX_VALUE, ChronoUnit.SECONDS) : GamaDateFactory.castToDate(scope, minValue);
					final IDate dMax = maxValue == null ? GamaDateFactory.createFromTemporal(LocalDateTime.now())
							.plus(Integer.MAX_VALUE, ChronoUnit.SECONDS) : GamaDateFactory.castToDate(scope, maxValue);
					yield new GamaDateInterval(dMin, dMax, Duration.of((long) dStep, ChronoUnit.SECONDS))
							.anyValue(scope);
				}
				default -> {
					final double fStep = stepValue == null ? 1.0 : Cast.asFloat(scope, stepValue);
					final double fMin = minValue == null ? Double.MIN_VALUE : Cast.asFloat(scope, minValue);
					final double fMax = maxValue == null ? Double.MAX_VALUE : Cast.asFloat(scope, maxValue);
					yield GAMA.getRandom(scope).between(fMin, fMax, fStep);
				}
			};
		} finally {
			if (scope != null) { scope.pop(this); }

		}
	}

	@Override
	// AD TODO Will not work with points and dates for the moment

	public Set<Object> neighborValues(final IScope scope) throws GamaRuntimeException {
		Set<Object> neighborValues = new LinkedHashSet<>();
		try {
			if (scope != null) { scope.push(this); }
			if (getAmongValue(scope) != null && !getAmongValue(scope).isEmpty()) {
				final int index = getAmongValue(scope).indexOf(this.value(scope));
				if (index > 0) { neighborValues.add(getAmongValue(scope).get(index - 1)); }
				if (index < getAmongValue(scope).size() - 1) {
					neighborValues.add(getAmongValue(scope).get(index + 1));
				}
				return neighborValues;
			}
			Object minValue = getMinValue(scope);
			Object maxValue = getMaxValue(scope);
			Object stepValue = getStepValue(scope);
			switch (type.id()) {
				case IType.INT:
					final int iMin = minValue == null ? Integer.MIN_VALUE : Cast.asInt(scope, minValue);
					final int iMax = maxValue == null ? Integer.MAX_VALUE : Cast.asInt(scope, maxValue);
					final int iStep = stepValue == null ? 1 : Cast.asInt(scope, stepValue);
					final int iVal = Cast.asInt(scope, value(scope));
					if (iVal >= iMin + iStep) { neighborValues.add(iVal - iStep); }
					if (iVal <= iMax - iStep) { neighborValues.add(iVal + iStep); }
					break;
				case IType.POINT:
					final IPoint pStep = stepValue == null ? GamaPointFactory.create(1, 1, 1)
							: GamaPointFactory.castToPoint(scope, stepValue);
					final IPoint pMin = minValue == null
							? GamaPointFactory.create(Double.MIN_VALUE, Double.MIN_VALUE, Double.MIN_VALUE)
							: GamaPointFactory.castToPoint(scope, minValue);
					final IPoint pMax = maxValue == null
							? GamaPointFactory.create(Double.MAX_VALUE, Double.MAX_VALUE, Double.MAX_VALUE)
							: GamaPointFactory.castToPoint(scope, maxValue);
					final IPoint pVal = GamaPointFactory.castToPoint(scope, value(scope));
					for (int i = -1; i <= 1; i++) {
						for (int j = -1; j <= 1; j++) {
							for (int k = -1; k <= 1; k++) {
								if (i == 0 && j == 0 && k == 0) { continue; }
								double x = pVal.getX() + i * pStep.getX();
								double y = pVal.getY() + j * pStep.getY();
								double z = pVal.getZ() + k * pStep.getZ();
								int reset = 0;
								if (x < pMin.getX() || x > pMax.getX()) {
									x = pVal.getX();
									reset++;
								}
								if (y < pMin.getY() || y > pMax.getY()) {
									y = pVal.getY();
									reset++;
								}
								if (z < pMin.getZ() || z > pMax.getZ()) {
									z = pVal.getZ();
									reset++;
								}
								if (reset < 3) { neighborValues.add(GamaPointFactory.create(x, y, z)); }
							}
						}
					}
					break;
				case IType.DATE:
					final double dStep = stepValue == null ? GamaDateType.DATES_TIME_STEP.getValue()
							: Cast.asFloat(scope, stepValue);
					final IDate dMin = minValue == null ? GamaDateFactory.createFromTemporal(LocalDateTime.now())
							.minus(Integer.MAX_VALUE, ChronoUnit.SECONDS) : GamaDateFactory.castToDate(scope, minValue);
					final IDate dMax = maxValue == null ? GamaDateFactory.createFromTemporal(LocalDateTime.now())
							.plus(Integer.MAX_VALUE, ChronoUnit.SECONDS) : GamaDateFactory.castToDate(scope, maxValue);
					Duration dd = Duration.of((long) dStep, ChronoUnit.SECONDS);
					final IDate dVal = GamaDateFactory.castToDate(scope, value(scope));
					if (dVal.isGreaterThan(dMin.plus(dd), false)) { neighborValues.add(dVal.minus(dd)); }
					if (dVal.isSmallerThan(dMax.minus(dd), false)) { neighborValues.add(dVal.plus(dd)); }
					break;
				default:
					final double fStep = stepValue == null ? 1.0 : Cast.asFloat(scope, stepValue);
					final double fMin = minValue == null ? Double.MIN_VALUE : Cast.asFloat(scope, minValue);
					final double fMax = maxValue == null ? Double.MAX_VALUE : Cast.asFloat(scope, maxValue);
					final double fVal = Cast.asFloat(scope, value(scope));
					final double removeZ = Math.max(100000.0, 1.0 / fStep);
					if (fVal >= fMin + fStep) {
						final double valLow = Math.round((fVal - fStep) * removeZ) / removeZ;
						neighborValues.add(valLow);
					}
					if (fVal <= fMax - fStep) {
						final double valHigh = Math.round((fVal + fStep) * removeZ) / removeZ;
						neighborValues.add(valHigh);
					}
			}

			return neighborValues;
		} finally {
			if (scope != null) { scope.pop(this); }
		}

	}

	@Override
	public String getTitle() { return title; }

	@Override
	public String getName() { return varName; }

	@Override
	public String getCategory() { return category == null ? IParameter.Batch.super.getCategory() : category; }

	@Override
	public void setCategory(final String cat) { category = cat; }

	@Override
	public Object value(final IScope scope) {
		return getValue(scope);
	}

	@Override
	public Object value() {
		return GAMA.run(this::getValue);

	}

	@Override
	public Object getInitialValue(final IScope scope) {
		return getValue(scope);
	}

	@Override
	public Comparable getMinValue(final IScope scope) {
		try {
			if (scope != null) { scope.push(this); }
			if (min == null) return null;
			Object minValue = type.cast(scope, evaluate(scope, min, false), null, false);
			if (!(minValue instanceof Comparable mc)) return null;
			return mc;
		} finally {
			if (scope != null) { scope.pop(this); }
		}
	}

	@Override
	public Comparable getMaxValue(final IScope scope) {
		try {
			if (scope != null) { scope.push(this); }
			if (max == null) return null;
			Object maxValue = type.cast(scope, evaluate(scope, max, false), null, false);
			if (!(maxValue instanceof Comparable mc)) return null;
			return mc;
		} finally {
			if (scope != null) { scope.pop(this); }
		}
	}

	@Override
	public List getAmongValue(final IScope scope) {
		try {
			if (scope != null) { scope.push(this); }
			if (among != null) return GamaListFactory.castToList(scope, evaluate(scope, among, false));
			return null;
		} finally {
			if (scope != null) { scope.pop(this); }
		}
	}

	@Override
	public Comparable getStepValue(final IScope scope) {
		try {
			if (scope != null) { scope.push(this); }
			return step == null ? null : (Comparable) evaluate(scope, step, false);
		} finally {
			if (scope != null) { scope.pop(this); }
		}
	}

	@Override
	public IType getType() { return type; }

	@Override
	public String serializeToGaml(final boolean includingBuiltIn) {
		return varName;
		// return GAMA.run(scope -> StringUtils.toGaml(getValue(scope), includingBuiltIn));
	}

	@Override
	public void setChildren(final Iterable<? extends ISymbol> commands) {
		final List<IStatement> statements = new ArrayList<>();
		for (final ISymbol c : commands) { if (c instanceof IStatement) { statements.add((IStatement) c); } }
		if (!statements.isEmpty()) {
			final IDescription d =
					GAML.getDescriptionFactory().create(IKeyword.ACTION, getDescription(), IKeyword.NAME, "inline");
			action = new ActionStatement(d);
			action.setChildren(statements);
			listeners.add((scope, v) -> {
				final ITopLevelAgent target = callbackTarget(scope);
				if (target != null) { target.executeAction(action); }
			});
		}
	}

	@Override
	public String toString() {
		return "Parameter '" + title + "' targets var " + varName;
	}

	/**
	 * Can be null.
	 *
	 * @return true, if successful
	 */
	public boolean canBeNull() {
		return canBeNull;
	}

	/**
	 * Whether this parameter is explicitly excluded from batch exploration with explore: false.
	 *
	 * @return true, if explore: false is declared
	 */
	public boolean isExcludedFromExploration() {
		final IExpression<?> explore = getFacet(EXPLORE);
		return explore != null && explore.isConst() && !Cast.asBool(null, explore.value(null));
	}

	@Override
	public boolean canBeExplored() {
		final IExpression<?> explore = getFacet(EXPLORE);
		if (explore != null && explore.isConst()) { return Cast.asBool(null, explore.value(null)); }
		return type == Types.BOOL || among != null || min != null && max != null;
	}

	@Override
	public String getUnitLabel(final IScope scope) {
		try {
			if (scope != null) { scope.push(this); }
			final DisplayUnit explicitUnit = getDisplayUnit(scope);
			if (explicitUnit != null) return explicitUnit.label();
			if (canBeExplored()) {
				final List l = getAmongValue(scope);
				if (l != null) return "among " + l;
				return "between " + getMinValue(scope) + " and " + getMaxValue(scope) + " every " + getStepValue(scope);
			}
			return unitLabel;
		} finally {
			if (scope != null) { scope.pop(this); }
		}
	}

	@Override
	public void setUnitLabel(final String label) {
		unitExpression = null;
		displayUnit = null;
		unitLabel = label;
	}

	@Override
	public DisplayUnit getDisplayUnit(final IScope scope) {
		try {
			if (scope != null) { scope.push(this); }
			if (unitLabel != null) return new DisplayUnit(unitLabel, 1d);
			if (displayUnit != null) return displayUnit;
			if (unitExpression == null) return null;
			if (unitExpression.getGamlType().id() == IType.STRING) {
				final String label = Cast.asString(scope, evaluate(scope, unitExpression, false));
				if (label == null) return null;
				if (!label.equals(parsedUnitLabel)) {
					// A failed numeric interpretation is an ordinary text label, not a model compilation error.
					// Only float values can be converted: other parameters always display string units as labels.
					final IExpression<?> expression = getType().id() != IType.FLOAT ? null
							: GAML.getExpressionFactory().createExpr(label, null, null);
					final Object factor = expression != null && expression.isConst() ? expression.value(scope) : null;
					if (factor instanceof Number number) {
						if (!Double.isFinite(number.doubleValue()) || number.doubleValue() <= 0)
							throw GamaRuntimeException.error("Invalid display unit: expected a positive finite factor.", scope);
						parsedUnit = new DisplayUnit(unitLabelOf(label), number.doubleValue());
					} else {
						parsedUnit = new DisplayUnit(label, 1d);
					}
					parsedUnitLabel = label;
				}
				return parsedUnit;
			}
			if (!unitExpression.isConst()
					|| !(unitExpression.value(scope) instanceof Number factor) || !Double.isFinite(factor.doubleValue())
					|| factor.doubleValue() <= 0)
				throw GamaRuntimeException.error("Invalid display unit: expected a constant numeric expression with a positive finite factor.",
						scope);
			return new DisplayUnit(unitExpressionLabel, factor.doubleValue());
		} finally {
			if (scope != null) { scope.pop(this); }
		}
	}

	/**
	 * The text written by the modeler (e.g. #s rather than its canonical name #sec), or its serialization otherwise.
	 */
	private static String sourceOf(final IDescription sd, final IExpressionDescription description) {
		final EObject facet = sd.getUnderlyingElement(IKeyword.UNIT, true);
		final String source = GAML.getSourceText(facet);
		if (source != null) {
			final String text = source.trim().replaceFirst("^" + IKeyword.UNIT + "\\s*:", "").trim();
			if (!text.isEmpty()) return text;
		}
		return description.cleanCopy().serializeToGaml(false);
	}

	private static String unitLabelOf(final String expression) {
		return expression.replaceAll("\\((#[\\p{L}\\p{N}_]+)\\)", "$1").replaceAll("#percent\\b", "%").replace("#", "");
	}

	/**
	 * Gets the value.
	 *
	 * @param scope
	 *            the scope
	 * @return the value
	 */
	protected Object getValue(final IScope scope) {
		try {
			if (scope != null) { scope.push(this); }
			if (value == UNDEFINED && init != null) {
				if (isExperiment || scope instanceof ParameterScope) {
					setValue(scope, evaluate(scope, init, true));
				} else {
					try (IScope configuration = new ParameterScope(configurationOwner(scope), scope.getExperiment())) {
						configuration.push(this);
						setValue(configuration, evaluate(configuration, init, true));
					}
				}
			}
			return value;
		} finally {
			if (scope != null) { scope.pop(this); }
		}
	}

	@Override
	public boolean acceptsSlider(final IScope scope) {
		try {
			if (scope != null) { scope.push(this); }
			if (slider == null) return true;
			return Cast.asBool(scope, evaluate(scope, slider, false));
		} finally {
			if (scope != null) { scope.pop(this); }
		}
	}

	@Override
	public String[] getEnablement() { return this.enables; }

	@Override
	public String[] getDisablement() { return this.disables; }

	@Override
	public boolean isDefinedInExperiment() { return isExperiment; }

	@Override
	public String[] getFileExtensions() { return extensions; }

	@Override
	public String[] getRefreshment() { return updates; }

	@Override
	public boolean isWorkspace() {
		if (inWorkspace == null) return false;
		if (!inWorkspace.isConst())
			throw GamaRuntimeException.error("Dynamic workspace restrictions require an explicit evaluation scope.", null);
		return Cast.asBool(null, inWorkspace.value(null));
	}

	@Override
	public boolean isWorkspace(final IScope scope) {
		return inWorkspace != null && Cast.asBool(scope, evaluate(scope, inWorkspace, false));
	}

	@Override
	public String[] getLabels(final IScope scope) {
		return labels;
	}

}
