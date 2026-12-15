/*******************************************************************************************************
 *
 * AgentLayerStatement.java, in gama.core, is part of the source code of the GAMA modeling and simulation platform
 * (v.2025-03).
 *
 * (c) 2007-2026 UMI 209 UMMISCO IRD/SU & Partners (IRIT, MIAT, ESPACE-DEV, CTU)
 *
 * Visit https://github.com/gama-platform/gama for license information and contacts.
 *
 ********************************************************************************************************/
package gama.core.outputs.layers;

import java.util.ArrayList;
import java.util.List;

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
import gama.api.annotations.validator;
import gama.api.compilation.descriptions.IDescription;
import gama.api.compilation.descriptions.IDescriptionValidator;
import gama.api.compilation.descriptions.IStatementDescription;
import gama.api.compilation.descriptions.ISpeciesDescription;
import gama.api.compilation.descriptions.ITypeDescription;
import gama.api.constants.IGamlIssue;
import gama.api.exceptions.GamaRuntimeException;
import gama.api.gaml.GAML;
import gama.api.gaml.expressions.IExpression;
import gama.api.gaml.expressions.IExpressionDescription;
import gama.api.gaml.statements.IStatement;
import gama.api.gaml.symbols.ISymbol;
import gama.api.gaml.types.Cast;
import gama.api.gaml.types.IType;
import gama.api.runtime.IExecutable;
import gama.api.runtime.scope.IScope;
import gama.api.ui.IOutput;
import gama.api.ui.layers.ILayer;
import gama.core.outputs.layers.AgentLayerStatement.AgentLayerValidator;
import gama.gaml.statements.AspectStatement;

/**
 * Written by drogoul Modified on 9 nov. 2009
 *
 * @todo Description
 *
 */
@symbol (
		name = IKeyword.AGENTS,
		kind = ISymbolKind.LAYER,
		with_sequence = true,
		remote_context = true,
		concept = { IConcept.SPECIES, IConcept.DISPLAY })
@inside (
		symbols = IKeyword.DISPLAY)
@facets (
		value = { @facet (
				name = LayerData.COORDINATES, type = IType.STRING,
				optional = true, doc = @doc (LayerData.COORDINATES_DOC)),
				@facet (
				name = IKeyword.VALUE,
				type = IType.CONTAINER,
				of = IType.AGENT,
				optional = false,
				doc = @doc ("the set of agents to display")),
				@facet (
						name = IKeyword.ROTATE,
						type = { IType.FLOAT },
						optional = true,
						doc = @doc ("Defines the angle of rotation of this layer, in degrees, around the z-axis.")),
				@facet (
						name = IKeyword.TRACE,
						type = { IType.BOOL, IType.INT },
						optional = true,
						doc = @doc ("Allows to aggregate the visualization of agents at each timestep on the display. Default is false. If set to an int value, only the last n-th steps will be visualized. If set to true, no limit of timesteps is applied. ")),
				@facet (
						name = IKeyword.SELECTABLE,
						type = { IType.BOOL },
						optional = true,
						doc = @doc ("Indicates whether the agents present on this layer are selectable by the user. Default is true")),
				@facet (
						name = IKeyword.FADING,
						type = { IType.BOOL },
						optional = true,
						doc = @doc ("Used in conjunction with 'trace:', allows to apply a fading effect to the previous traces. Default is false")),
				@facet (
						name = IKeyword.POSITION,
						type = IType.POINT,
						optional = true,
						doc = @doc (LayerData.POSITION_DOC)),
				@facet (
						name = IKeyword.SIZE,
						type = IType.POINT,
						optional = true,
						doc = @doc (LayerData.SIZE_DOC)),
				@facet (
						name = IKeyword.TRANSPARENCY,
						type = IType.FLOAT,
						optional = true,
						doc = @doc ("the transparency level of the layer (between 0 -- opaque -- and 1 -- fully transparent)")),
				@facet (
						name = IKeyword.VISIBLE,
						type = IType.BOOL,
						optional = true,
						doc = @doc ("Defines whether this layer is visible or not")),
				@facet (
						name = IKeyword.NAME,
						type = IType.LABEL,
						optional = true,
						doc = @doc ("Human readable title of the layer")),
				// @facet (
				// name = IKeyword.FOCUS,
				// type = IType.AGENT,
				// optional = true,
				// doc = @doc ("the agent on which the camera will be focused (it is dynamically computed)")),
				@facet (
						name = IKeyword.ASPECT,
						type = IType.ID,
						optional = true,
						doc = @doc ("the name of the aspect that should be used to display the species")),
				@facet (
						name = IKeyword.REFRESH,
						type = IType.BOOL,
						optional = true,
						doc = @doc (LayerData.REFRESH_DOC + " Defaults to true.")) },
		omissible = IKeyword.NAME)
@validator (AgentLayerValidator.class)
@doc (
		value = "`" + IKeyword.AGENTS
				+ "` allows the modeler to display only the agents that fulfill a given condition.",
		usages = { @usage (
				value = "The general syntax is:",
				examples = { @example (
						value = "display my_display {",
						isExecutable = false),
						@example (
								value = "   agents layer_name value: expression [additional options];",
								isExecutable = false),
						@example (
								value = "}",
								isExecutable = false) }),
				@usage (
						value = "For instance, in a segregation model, `agents` will only display unhappy agents:",
						examples = { @example (
								value = "display Segregation {",
								isExecutable = false),
								@example (
										value = "   agents agentDisappear value: people as list where (each.is_happy = false) aspect: with_group_color;",
										isExecutable = false),
								@example (
										value = "}",
										isExecutable = false) }) },
		see = { IKeyword.DISPLAY, IKeyword.CHART, IKeyword.EVENT, "graphics", IKeyword.GRID_LAYER, IKeyword.IMAGE_LAYER,
				IKeyword.OVERLAY, IKeyword.SPECIES_LAYER })
public class AgentLayerStatement extends AbstractLayerStatement {

	/**
	 * The Class AgentLayerValidator.
	 */
	public static class AgentLayerValidator implements IDescriptionValidator<IStatementDescription> {

		/**
		 * Method validate()
		 *
		 * @see gama.api.compilation.descriptions.IDescriptionValidator#validate(gama.api.compilation.descriptions.IDescription)
		 */
		@Override
		public void validate(final IStatementDescription description) {
			validateCoordinates(description);
			// Should be broken down in subclasses
			IExpressionDescription ed = description.getFacet(VALUE);
			if (ed == null || ed.getExpression() == null) return;
			ITypeDescription target = ed.getExpression().getGamlType().getContentType().getSpecies();
			if (!(target instanceof ISpeciesDescription sd)) // Already caught by the type checking
				return;
			ed = description.getFacet(ASPECT);
			if (ed != null) {
				final String a = description.getLitteral(ASPECT);
				if (sd.getAspect(a) != null) {
					ed.compileAsLabel();
				} else if (a != null && !DEFAULT.equals(a)) {
					description.error(a + " is not the name of an aspect of " + sd.getName(), IGamlIssue.GENERAL,
							description.getFacet(ASPECT).getTarget());
				}

			}
		}

	}

	/** The agents expr. */
	private IExpression agentsExpr;

	/** Lazily compiled bytecode evaluator for {@link #agentsExpr}. */
	private static final gama.api.compilation.bytecode.CompiledExpression NO_COMPILED_AGENTS = (s, o) -> null;
	private volatile gama.api.compilation.bytecode.CompiledExpression compiledAgentsExpr;

	/** The constant aspect name. */
	protected String constantAspectName = null;

	/** The aspect expr. */
	protected IExpression aspectExpr;

	/** The aspect. */
	private IExecutable aspect = null;

	/**
	 * Instantiates a new agent layer statement.
	 *
	 * @param desc
	 *            the desc
	 * @throws GamaRuntimeException
	 *             the gama runtime exception
	 */
	public AgentLayerStatement(final IDescription desc) throws GamaRuntimeException {
		super(desc);
		setAgentsExpr(getFacet(IKeyword.VALUE));
		if (name == null && agentsExpr != null) { setName(agentsExpr.serializeToGaml(false)); }
		aspectExpr = getFacet(IKeyword.ASPECT);
		if (aspectExpr != null && aspectExpr.isConst()) { constantAspectName = aspectExpr.literalValue(); }
	}

	@Override
	public boolean _step(final IScope scope) {
		return true;
	}

	@Override
	public boolean _init(final IScope scope) {
		computeAspectName(scope);
		return true;
	}

	@Override
	public LayerType getType(final IOutput o) {
		return LayerType.AGENTS;
	}

	@Override
	public ILayer createLayer(final IOutput.Display output) {
		return new AgentLayer(this);
	}

	/**
	 * Compute aspect name.
	 *
	 * @param scope
	 *            the scope
	 * @throws GamaRuntimeException
	 *             the gama runtime exception
	 */
	public void computeAspectName(final IScope scope) throws GamaRuntimeException {
		final String aspectName = constantAspectName == null
				? aspectExpr == null ? IKeyword.DEFAULT : Cast.asString(scope, aspectExpr.value(scope))
				: constantAspectName;
		setAspect(aspectName);
	}

	/**
	 * Sets the aspect.
	 *
	 * @param currentAspect
	 *            the new aspect
	 */
	public void setAspect(final String currentAspect) { this.constantAspectName = currentAspect; }

	/**
	 * Gets the aspect name.
	 *
	 * @return the aspect name
	 */
	public String getAspectName() { return constantAspectName; }

	/**
	 * Sets the agents expr.
	 *
	 * @param setOfAgents
	 *            the new agents expr
	 */
	public void setAgentsExpr(final IExpression setOfAgents) {
		this.agentsExpr = setOfAgents;
		this.compiledAgentsExpr = null;
	}

	/**
	 * Gets the agents expr.
	 *
	 * @return the agents expr
	 */
	IExpression getAgentsExpr() { return agentsExpr; }

	/** Evaluates {@link #agentsExpr}, using compiled bytecode when enabled. */
	Object evaluateAgents(final IScope scope) throws GamaRuntimeException {
		final IExpression expr = agentsExpr;
		if (expr == null) return null;
		final gama.api.kernel.object.IObject self = scope.getCurrentObjectOrAgent();
		final gama.api.kernel.object.IClass owner = self == null ? null : self.getSpecies();
		if (gama.api.compilation.bytecode.BytecodeRuntime.isEnabled(owner, scope.getModel())
				&& !gama.api.GAMA.isBenchmarking() && !scope.isTracing()) {
			gama.api.compilation.bytecode.CompiledExpression ce = compiledAgentsExpr;
			if (ce == null) {
				final gama.api.compilation.bytecode.CompiledExpression built =
						gama.api.compilation.bytecode.GamlBytecodeCompiler.compileExpression(expr, owner,
								scope.getModel());
				ce = built == null ? NO_COMPILED_AGENTS : built;
				compiledAgentsExpr = ce;
			}
			if (ce != NO_COMPILED_AGENTS) return ce.eval(scope, self);
		}
		return expr.value(scope);
	}

	@Override
	public void dispose() {
		compiledAgentsExpr = null;
		super.dispose();
	}

	/**
	 * Gets the aspect.
	 *
	 * @return the aspect
	 */
	public IExecutable getAspect() { return aspect; }

	@Override
	public void setChildren(final Iterable<? extends ISymbol> commands) {
		final List<IStatement> aspectStatements = new ArrayList<>();
		for (final ISymbol c : commands) { if (c instanceof IStatement) { aspectStatements.add((IStatement) c); } }
		if (!aspectStatements.isEmpty()) {
			constantAspectName = "inline";
			final IDescription d =
					GAML.getDescriptionFactory().create(IKeyword.ASPECT, getDescription(), IKeyword.NAME, "inline");
			aspect = new AspectStatement(d);
			((AspectStatement) aspect).setChildren(aspectStatements);
		}
	}

}
