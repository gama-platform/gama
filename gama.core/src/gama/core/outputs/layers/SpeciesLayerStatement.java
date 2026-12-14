/*******************************************************************************************************
 *
 * SpeciesLayerStatement.java, in gama.core, is part of the source code of the GAMA modeling and simulation platform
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
import gama.api.annotations.serializer;
import gama.api.annotations.validator;
import gama.api.compilation.descriptions.IDescription;
import gama.api.compilation.descriptions.IDescriptionValidator;
import gama.api.compilation.descriptions.IExperimentDescription;
import gama.api.compilation.descriptions.ISpeciesDescription;
import gama.api.compilation.descriptions.IStatementDescription;
import gama.api.compilation.descriptions.ITypeDescription;
import gama.api.compilation.serialization.ISymbolSerializer;
import gama.api.constants.IGamlIssue;
import gama.api.exceptions.GamaRuntimeException;
import gama.api.gaml.GAML;
import gama.api.gaml.expressions.IExpressionDescription;
import gama.api.gaml.statements.IStatement;
import gama.api.gaml.symbols.ISymbol;
import gama.api.gaml.types.Cast;
import gama.api.gaml.types.IType;
import gama.api.kernel.species.ISpecies;
import gama.api.runtime.IExecutable;
import gama.api.runtime.scope.IScope;
import gama.api.ui.IOutput;
import gama.api.ui.layers.ILayer;
import gama.core.outputs.layers.SpeciesLayerStatement.SpeciesLayerSerializer;
import gama.core.outputs.layers.SpeciesLayerStatement.SpeciesLayerValidator;
import gama.gaml.statements.AspectStatement;

/**
 * Written by drogoul Modified on 9 nov. 2009
 *
 * @todo Description
 *
 */
@symbol (
		name = IKeyword.SPECIES_LAYER,
		kind = ISymbolKind.LAYER,
		with_sequence = true,
		remote_context = true,
		concept = { IConcept.DISPLAY, IConcept.SPECIES })
@inside (
		symbols = { IKeyword.DISPLAY, IKeyword.SPECIES_LAYER })
@facets (
		value = { @facet (
				name = LayerData.COORDINATES, type = IType.STRING,
				optional = true, doc = @doc (LayerData.COORDINATES_DOC)),
				@facet (
				name = IKeyword.POSITION,
				type = IType.POINT,
				optional = true,
				doc = @doc (LayerData.POSITION_DOC)),
				@facet (
						name = IKeyword.ROTATE,
						type = { IType.FLOAT },
						optional = true,
						doc = @doc ("Defines the angle of rotation of this layer, in degrees, around the z-axis.")),
				@facet (
						name = IKeyword.SELECTABLE,
						type = { IType.BOOL },
						optional = true,
						doc = @doc ("Indicates whether the agents present on this layer are selectable by the user. Default is true")),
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
						name = IKeyword.TRACE,
						type = { IType.BOOL, IType.INT },
						optional = true,
						doc = @doc ("Allows to aggregate the visualization of agents at each timestep on the display. Default is false. If set to an int value, only the last n-th steps will be visualized. If set to true, no limit of timesteps is applied. ")),
				@facet (
						name = IKeyword.FADING,
						type = { IType.BOOL },
						optional = true,
						doc = @doc ("Used in conjunction with 'trace:', allows to apply a fading effect to the previous traces. Default is false")),
				@facet (
						name = IKeyword.VISIBLE,
						type = IType.BOOL,
						optional = true,
						doc = @doc ("Defines whether this layer is visible or not")),
				@facet (
						name = IKeyword.SPECIES,
						type = IType.SPECIES,
						optional = false,
						doc = @doc ("the species to be displayed")),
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
		omissible = IKeyword.SPECIES)
@doc (
		value = "The `" + IKeyword.SPECIES_LAYER
				+ "` statement is using the `species` keyword. It allows modeler to display all the agent of a given species in the current display. In particular, modeler can choose the aspect used to display them. "
				+ "A top-level species layer uses a population owned by the output's agent: the simulation for output or output of: simulation, and the experiment for output of: experiment or permanent. "
				+ "Experiment outputs do not implicitly select the current simulation. Put layers of simulation populations in output of: simulation. "
				+ "Nested species layers display micro-populations of the agents drawn by their enclosing species layer.",
		usages = { @usage (
				value = "The general syntax is:",
				examples = { @example (
						value = "display my_display {",
						isExecutable = false),
						@example (
								value = "   species species_name [additional options];",
								isExecutable = false),
						@example (
								value = "}",
								isExecutable = false) }),
				@usage (
						value = "Species can be superposed on the same plan (be careful with the order, the last one will be above all the others):",
						examples = { @example (
								value = "display my_display {",
								isExecutable = false),
								@example (
										value = "   species agent1 aspect: base;",
										isExecutable = false),
								@example (
										value = "   species agent2 aspect: base;",
										isExecutable = false),
								@example (
										value = "   species agent3 aspect: base;",
										isExecutable = false),
								@example (
										value = "}",
										isExecutable = false) }),
				@usage (
						value = "Each species layer can be placed at a different z value using the opengl display. position:{0,0,0} means the layer will be placed on the ground and position:{0,0,1} means it will be placed at an height equal to the maximum size of the environment.",
						examples = { @example (
								value = "display my_display renderer: opengl {",
								isExecutable = false),
								@example (
										value = "   species agent1 aspect: base ;",
										isExecutable = false),
								@example (
										value = "   species agent2 aspect: base position:{0,0,0.5};",
										isExecutable = false),
								@example (
										value = "   species agent3 aspect: base position:{0,0,1};",
										isExecutable = false),
								@example (
										value = "}",
										isExecutable = false) }) },
		see = { IKeyword.DISPLAY, IKeyword.AGENTS, IKeyword.CHART, IKeyword.EVENT, "graphics", IKeyword.GRID_LAYER,
				IKeyword.IMAGE, IKeyword.OVERLAY })
@serializer (SpeciesLayerSerializer.class)
@validator (SpeciesLayerValidator.class)
public class SpeciesLayerStatement extends AgentLayerStatement {

	/**
	 * The Class SpeciesLayerSerializer.
	 */
	public static class SpeciesLayerSerializer implements ISymbolSerializer {

		@Override
		public void serializeKeyword(final IDescription desc, final StringBuilder sb, final boolean includingBuiltIn) {
			sb.append("species ");
		}

	}

	/**
	 * The Class SpeciesLayerValidator.
	 */
	public static class SpeciesLayerValidator implements IDescriptionValidator<IStatementDescription> {

		@Override
		public void validate(final IStatementDescription description) {
			validateCoordinates(description);
			ITypeDescription target = description.getGamlType().getDenotedSpecies();
			if (!(target instanceof ISpeciesDescription sd)) // Already caught by the type checking
				return;
			final ITypeDescription owner = description.getEnclosingDescription().getTypeContext();
			if (sd.getMacroSpecies() != null && !isPopulationAccessible(owner, sd)) {
				description.error("The population of species '" + sd.getName()
						+ "' is not owned by this experiment. Use output of: simulation for simulation populations.",
						IGamlIssue.WRONG_CONTEXT, IKeyword.SPECIES);
				return;
			}
			final IExpressionDescription ed = description.getFacet(ASPECT);
			if (ed != null) {
				final String a = description.getLitteral(ASPECT);
				if (sd.getAspect(a) != null) {
					ed.compileAsLabel();
				} else {
					description.error(a + " is not the name of an aspect of " + target.getName(), IGamlIssue.GENERAL,
							ed.getTarget());
				}

			}
		}

	}

	private static boolean isPopulationAccessible(final ITypeDescription owner, final ISpeciesDescription species) {
		return !(owner instanceof IExperimentDescription experiment)
				|| species == experiment.getModelDescription()
				|| experiment.getMicroSpecies(species.getName()) == species;
	}

	/** The aspect. */
	private IExecutable aspect;

	/** The host species. */
	protected ISpecies hostSpecies;

	/** The species. */
	protected ISpecies species;

	/** The micro species layers. */
	protected List<SpeciesLayerStatement> microSpeciesLayers;

	/**
	 * Instantiates a new species layer statement.
	 *
	 * @param desc
	 *            the desc
	 * @throws GamaRuntimeException
	 *             the gama runtime exception
	 */
	public SpeciesLayerStatement(final IDescription desc) throws GamaRuntimeException {
		super(desc);
		setName(getFacet(IKeyword.SPECIES).literalValue());
	}

	@Override
	public boolean _init(final IScope scope) throws GamaRuntimeException {
		if (hostSpecies == null && scope.getRoot() != null) { hostSpecies = scope.getRoot().getSpecies(); }
		species = Cast.asSpecies(scope, getFacet(IKeyword.SPECIES).value(scope));
		if (species == null && hostSpecies != null) { species = hostSpecies.getMicroSpecies(getName()); }
		if (species == null) throw GamaRuntimeException.error("not a suitable species to display: " + getName(), scope);
		if (hostSpecies != null && !isPopulationAccessible(hostSpecies.getDescription(), species.getDescription()))
			throw GamaRuntimeException.error("The population of species '" + species.getName()
					+ "' is not owned by this experiment. Use output of: simulation for simulation populations.", scope);
		if (super._init(scope) && microSpeciesLayers != null) {
			for (final SpeciesLayerStatement microLayer : microSpeciesLayers) {
				microLayer.hostSpecies = species;
				if (!scope.init(microLayer).passed()) return false;
			}
		}
		return true;
	}

	@Override
	public boolean _step(final IScope scope) throws GamaRuntimeException {
		return true;
	}

	@Override
	public LayerType getType(final IOutput output) {
		return LayerType.SPECIES;
	}

	@Override
	public ILayer createLayer(final IOutput.Display output) {
		return new SpeciesLayer(this);
	}

	/**
	 * Gets the aspects.
	 *
	 * @return the aspects
	 */
	public List<String> getAspects() { return species.getAspectNames(); }

	@Override
	public void setAspect(final String currentAspect) {
		super.setAspect(currentAspect);
		aspect = species.getAspect(constantAspectName);
	}

	@Override
	public void computeAspectName(final IScope sim) throws GamaRuntimeException {
		if (aspect != null) return;
		super.computeAspectName(sim);
		aspect = species.getAspect(constantAspectName);
	}

	@Override
	public IExecutable getAspect() { return aspect; }

	/**
	 * Gets the species.
	 *
	 * @return the species
	 */
	public ISpecies getSpecies() { return species; }

	@Override
	public void setChildren(final Iterable<? extends ISymbol> commands) {
		final List<IStatement> aspectStatements = new ArrayList<>();

		for (final ISymbol c : commands) {
			if (c instanceof SpeciesLayerStatement) {
				if (microSpeciesLayers == null) { microSpeciesLayers = new ArrayList<>(); }
				microSpeciesLayers.add((SpeciesLayerStatement) c);
			} else {
				aspectStatements.add((IStatement) c);
			}
		}
		if (!aspectStatements.isEmpty()) {
			constantAspectName = "inline";
			final IDescription d =
					GAML.getDescriptionFactory().create(IKeyword.ASPECT, getDescription(), IKeyword.NAME, "inline");
			aspect = new AspectStatement(d);
			((AspectStatement) aspect).setChildren(aspectStatements);
		}
	}

	/**
	 * Returns a list of micro-species layers declared as sub-layers.
	 *
	 * @return
	 */
	public List<SpeciesLayerStatement> getMicroSpeciesLayers() { return microSpeciesLayers; }

	@Override
	public String toString() {
		return "SpeciesDisplayLayer species: " + getName();
	}
}
