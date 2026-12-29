/*******************************************************************************************************
 *
 * CreateStatement.java, in gama.api, is part of the source code of the GAMA modeling and simulation platform
 * (v.2025-03).
 *
 * (c) 2007-2026 UMI 209 UMMISCO IRD/SU & Partners (IRIT, MIAT, ESPACE-DEV, CTU)
 *
 * Visit https://github.com/gama-platform/gama for license information and contacts.
 *
 ********************************************************************************************************/
package gama.gaml.statements;

import static gama.annotations.constants.IKeyword.AS;
import static gama.annotations.constants.IKeyword.CREATE;
import static gama.annotations.constants.IKeyword.FROM;
import static gama.annotations.constants.IKeyword.HEADER;
import static gama.annotations.constants.IKeyword.NUMBER;
import static gama.annotations.constants.IKeyword.RETURNS;
import static gama.annotations.constants.IKeyword.SPECIES;
import static gama.annotations.constants.IKeyword.WITH;
import static gama.annotations.support.ISymbolKind.SEQUENCE_STATEMENT;

import java.util.Collections;
import java.util.List;
import java.util.Map;
import java.util.concurrent.atomic.AtomicReference;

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
import gama.annotations.support.ITypeProvider;
import gama.api.additions.delegates.ICreateDelegate;
import gama.api.additions.registries.GamaAdditionRegistry;
import gama.api.annotations.serializer;
import gama.api.annotations.validator;
import gama.api.compilation.descriptions.IDescription;
import gama.api.compilation.descriptions.IDescriptionValidator;
import gama.api.compilation.descriptions.IExperimentDescription;
import gama.api.compilation.descriptions.IModelDescription;
import gama.api.compilation.descriptions.ISpeciesDescription;
import gama.api.compilation.descriptions.IStatementDescription;
import gama.api.compilation.descriptions.ITypeDescription;
import gama.api.compilation.serialization.StatementSerializer;
import gama.api.exceptions.GamaRuntimeException;
import gama.api.gaml.expressions.IExpression;
import gama.api.gaml.expressions.IVarExpression;
import gama.api.gaml.statements.AbstractStatementSequence;
import gama.api.gaml.statements.IStatement;
import gama.api.gaml.symbols.Arguments;
import gama.api.gaml.symbols.ISymbol;
import gama.api.gaml.types.Cast;
import gama.api.gaml.types.IType;
import gama.api.gaml.types.Types;
import gama.api.kernel.agent.IAgent;
import gama.api.kernel.agent.IPopulation;
import gama.api.kernel.simulation.IExperimentAgent;
import gama.api.kernel.simulation.ISimulationAgent;
import gama.api.kernel.species.IExperimentSpecies;
import gama.api.kernel.species.ISpecies;
import gama.api.runtime.scope.IScope;
import gama.api.types.geometry.IShape;
import gama.api.types.list.GamaListFactory;
import gama.api.types.list.IList;
import gama.gaml.statements.CreateStatement.CreateSerializer;
import gama.gaml.statements.CreateStatement.CreateValidator;

/**
 * Implements the {@code create} statement, which instantiates one or more agents of a given species inside the current
 * simulation context.
 *
 * <p>
 * The species of the agents to create can be:
 * <ol>
 * <li>The same species as the invoking agent, or any peer species. The newly created agents will take the invoking
 * agent's macro-agent as their macro-agent.</li>
 * <li>A direct micro-species of the invoking agent's species. The newly created agents will take the invoking agent
 * itself as their macro-agent.</li>
 * <li>The direct macro-species of the invoking agent's species, or any peer of that macro-species. The newly created
 * agents will take the macro-agent of the invoking agent's macro-agent as their macro-agent.</li>
 * </ol>
 * </p>
 *
 * <p>
 * <b>Preferred syntax:</b> when the species is known at compile time, agents should be created using the functional
 * form {@code species_name(attribute: value, ...)}, which is more concise and avoids the deprecated {@code with:}
 * facet. Attribute initialisation inside a {@code create} block also uses the {@code (arg: value, ...)} notation
 * instead of the old {@code [arg::value, ...]} map literal.
 * </p>
 *
 * <p>
 * <b>Thread-safety:</b> the {@link #init} field, which carries the formal {@link Arguments} set by
 * {@link #setFormalArgs(Arguments)}, is held in an {@link java.util.concurrent.atomic.AtomicReference} so that
 * concurrent reads from {@link #fillWithUserInit} and {@link #privateExecuteIn} always observe a consistent reference,
 * even when multiple parallel simulations share the same statement instance.
 * </p>
 */
@symbol (
		name = CREATE,
		kind = SEQUENCE_STATEMENT,
		with_sequence = true,
		with_args = true,
		breakable = true,
		concept = { IConcept.SPECIES },
		remote_context = true)
@inside (
		kinds = { ISymbolKind.BEHAVIOR, SEQUENCE_STATEMENT })
@facets (
		value = { @facet (
				name = SPECIES,
				type = { IType.SPECIES, IType.AGENT },
				optional = true,
				doc = @doc ("the species of the agents to be created. In the case of simulations, the name 'simulation', which represents the current instance of simulation, can also be used as a proxy to their species")),
				@facet (
						name = RETURNS,
						declares_new_temp = true,
						type = IType.LIST,
						of = ITypeProvider.STATEMENT_TYPE,
						optional = true,
						doc = @doc ("an existing compatible variable or a new temporary variable name receiving the list of created agents (a list, even if only one agent has been created). A species name or an expression of type species<agent_type> both produce a list<agent_type>.")),
				@facet (
						name = FROM,
						type = IType.NONE,
						optional = true,
						doc = @doc ("a geometry, a container of geometries, a string (the path of a file), a file (shapefile, a .csv, a .asc or a OSM file), or a dataframe such as one returned by a database query. For a dataframe, initialization arguments name columns, rather than providing attribute values.")),
				@facet (
						name = NUMBER,
						type = IType.INT,
						optional = true,
						doc = @doc ("the number of agents to create")),
				@facet (
						name = AS,
						type = { IType.SPECIES },
						optional = true,
						internal = true,
						doc = @doc ("optionally indicates a species into which to cast the created agents.")),
				@facet (
						name = WITH,
						type = { IType.MAP },
						of = IType.NONE,
						index = IType.STRING,
						optional = true,
						doc = @doc ("an expression that evaluates to a map, for each pair the key is a species attribute and the value the assigned value")) },
		omissible = IKeyword.SPECIES)
@doc (
		value = "Allows an agent to create one or more agents of a given `species`. Agents can be created with explicit initial attribute values, from a file (shapefile, .csv, .asc, OSM), from a set of geometries, or from a database query result. "
				+ "When the species is known at compile time, the preferred form is the functional notation `species_name(attribute: value, ...)` rather than the `create` statement with a `with:` facet. "
				+ "From an experiment, agents belonging to a simulation must be created in an explicit simulation context, for example `ask simulation { create a_species; }`. Select a particular simulation if needed and ensure it exists. Known invalid creation is rejected during compilation; dynamic population access can fail at runtime. "
				+ "An experiment declared by an imported comodel can also be created inside an experiment of the model that imports it. This creates an experiment agent in the host experiment's comodel population and immediately initializes that agent and its initial simulation, using the host simulation's topology. The child is not a second top-level GAMA experiment: it does not replace the current experiment or launch an independent GAMA run. This permission applies only to experiments declared by a model directly imported by the host model; it does not grant access to experiments in unrelated models.",
		usages = { @usage (
				value = "Simple creation of `n` agents of a known species — the preferred functional form:",
				examples = @example (
						value = """
								create a_species number: n;           // creates n agents with default initialization
								a_species(location: {10, 20});        // functional form: creates 1 agent with a given location
								a_species(5, (location: {rnd(100), rnd(100)})); // creates 5 agents, each at a random location""",
						isExecutable = false)),
				@usage ("Without a `from:` source, a non-positive `number` creates no agents and assigns an empty list to `returns:`, if provided."),
				@usage (
						value = "Capturing created agents in a temporary variable with `returns:` — even a single agent is wrapped in a list:",
						examples = @example (
								value = """
										create a_species number: rnd(4) returns: children;
										ask children { /* ... */ }""",
								isExecutable = false)),
				@usage (
						value = "Creating agents from a shapefile: one agent is created per object in the file. "
								+ "Attribute values are read with `read('COLUMN_NAME')` and assigned using the `(key: value, ...)` notation:",
						examples = @example (
								value = """
										create a_species from: the_shapefile
										    with: (type: read('TYPE_OCC'), nature: read('NATURE'));""",
								isExecutable = false)),
				@usage (
						value = "Creating agents from a .csv file. Use `header: true` to address columns by name, or omit it to address them by index:",
						examples = @example (
								value = """
										create toto from: "toto.csv" header: true
										    with: (att1: read("NAME"), att2: read("TYPE"));
										create toto from: "toto.csv"
										    with: (att1: read(0), att2: read(1)); // read(int) uses column index""",
								isExecutable = false)),
				@usage (
						value = "Creating agents from a list of geometries: one agent per geometry is created and its `shape` is set to that geometry:",
						examples = { @example (
								value = """
										create species_of(self) from: [square(4), circle(4)]; // 2 agents created""",
								isExecutable = false),
								@example (
										value = "create species_of(self) from: [square(4), circle(4)] returns: new_agt;",
										isTestOnly = true),
								@example (
										value = "new_agt[0].shape",
										equals = "square(4)",
										returnType = "geometry",
										isTestOnly = true),
								@example (
										value = "new_agt[1].shape",
										equals = "circle(4)",
										returnType = "geometry",
										isTestOnly = true) }),
				@usage (
						value = "An optional initialization block (same semantics as `ask`) lets statements execute in each new agent's context. "
								+ "Assignments inside the block bypass the species' own `init` block:",
						examples = @example (
								value = """
										create species(self) number: rnd(4) returns: children {
										    location <- myself.location + {rnd(2), rnd(2)}; // position near parent
										    parent <- myself;                               // back-reference to creator
										}""",
								isExecutable = false)),
				@usage (
						value = "Creating an experiment defined by an imported comodel from the host experiment's `init`. The alias identifies the imported model, and `Simple` is the experiment declared in that model. Creation arguments such as `create exploration.Simple (preyinit: 20);` can initialize experiment attributes or model globals; globals are forwarded before the child simulation initializes. The optional creation block runs in the experiment's context before its simulation exists: access simulation populations only after `create` returns. `returns:` holds a list of created experiment agents (also a list when there is only one); use that reference to interact with them. Creation registers the child with the current experiment and immediately initializes its agent, initial simulation, and outputs. The child is not a separately loaded top-level experiment, and this does not allow creating an experiment from an unrelated model.",
						examples = @example (
								value = """
										model batchtests
										import "explorationBatches.gaml" as exploration

										experiment Batchtests mode: gui {
										    init {
										        create exploration.Simple returns: child_experiments;
										        ask child_experiments {
										            write "Created a comodel experiment";
										        }
										    }
										}""",
								isExecutable = false)), })
@validator (CreateValidator.class)
@serializer (CreateSerializer.class)
@SuppressWarnings ({ "unchecked", "rawtypes" })
public class CreateStatement extends AbstractStatementSequence implements IStatement.Create {

	/**
	 * The Class CreateValidator.
	 */
	public static class CreateValidator implements IDescriptionValidator<IStatementDescription> {

		/**
		 * Method validate()
		 *
		 * @see gama.api.compilation.descriptions.IDescriptionValidator#validate(gama.api.compilation.descriptions.IDescription)
		 */
		@Override
		public void validate(final IStatementDescription cd) {
			final IExpression<?> speciesExpr = cd.getFacetExpr(SPECIES);
			// If the species cannot be determined, issue an error and leave validation
			if (speciesExpr == null) {
				cd.error("The species to instantiate cannot be determined", UNKNOWN_SPECIES, SPECIES);
				return;
			}

			final ITypeDescription sd = speciesExpr.getGamlType().getDenotedSpecies();
			if (!(sd instanceof ISpeciesDescription spec)) {
				cd.error("The species to instantiate cannot be determined", UNKNOWN_SPECIES, SPECIES);
				return;
			}

			if (speciesExpr instanceof IExpression.Species) {
				final boolean abs = spec.isAbstract();
				final boolean mir = spec.isMirror();
				final boolean gri = spec.isGrid();
				if (abs || mir || gri) {
					final String p = abs ? "abstract" : mir ? "a mirror" : gri ? "a grid" : "";
					cd.error(spec.getName() + " is " + p + " and cannot be instantiated", WRONG_TYPE, SPECIES);
					return;
				}
			} else if (!(sd instanceof IModelDescription)) {
				cd.info("The actual species will be determined at runtime. This can lead to errors if it cannot be instantiated",
						WRONG_TYPE, SPECIES);
			}
			final ITypeDescription callerSpecies = cd.getTypeContext();
			if (sd instanceof IModelDescription && !(callerSpecies instanceof IExperimentDescription)) {
				cd.error("Simulations can only be created within experiments", WRONG_CONTEXT, SPECIES);
				return;
			}

			final ITypeDescription macro = spec.getMacroSpecies();
			if (macro == null && !(sd instanceof IModelDescription)) {
				cd.error("The macro-species of " + speciesExpr + " cannot be determined");
				return;
			}
			final boolean creatingModelFromModel =
					macro instanceof IModelDescription && callerSpecies instanceof IModelDescription;
			final boolean creatingSimulation = sd instanceof IModelDescription
					&& callerSpecies instanceof IExperimentDescription;
			final boolean creatingImportedExperiment = macro instanceof IModelDescription microModel
					&& callerSpecies instanceof IExperimentDescription hostExperiment
					&& hostExperiment.getModelDescription() != null
					&& hostExperiment.getModelDescription().getMicroModel(microModel.getMicroAlias()) == microModel;
			if (callerSpecies instanceof IExperimentDescription && macro instanceof IModelDescription
					&& !spec.isExperiment() && !creatingSimulation
					&& !creatingImportedExperiment && speciesExpr instanceof IExpression.Species) {
				cd.error("Agents of " + sd.getName() + " must be created in an explicit simulation context, "
						+ "for example ask simulation { ... }", WRONG_CONTEXT, SPECIES);
				return;
			}
			if (!creatingModelFromModel && !creatingSimulation && !creatingImportedExperiment
					&& macro instanceof ISpeciesDescription callerSd
					&& callerSpecies instanceof ISpeciesDescription callerSpeciesDesc && callerSpeciesDesc != macro
					&& !callerSpeciesDesc.hasMacroSpecies(callerSd) && !callerSpeciesDesc.hasParent(macro)) {
				cd.error("No instance of " + macro.getName() + " available for creating instances of " + sd.getName());
				return;
			}
			final IExpression<?> exp = cd.getFacetExpr(FROM);
			if (exp != null) {
				final IType type = exp.getGamlType();
				boolean found = false;
				for (final IType delegateType : GamaAdditionRegistry.getCreateDelegateTypes()) {
					found = delegateType.isAssignableFrom(type);
					if (found) { break; }
				}
				if (!found) {
					cd.warning("Facet 'from' expects an expression with one of the following types: "
							+ GamaAdditionRegistry.getCreateDelegateTypes(), WRONG_TYPE, FROM);
				}
			}
			final Arguments facets = cd.getPassedArgs();
			facets.forEachFacet((s, e) -> {
				boolean error = !spec.isExperiment() && !spec.hasAttribute(s);
				if (error) {
					cd.error("Attribute " + s + " is not defined in species " + speciesExpr.getName(), UNKNOWN_VAR);
				} else if (!spec.isExperiment() && spec.getAttribute(s).isReadOnly()) {
					// Read-only attributes are only written by the Java code of their skill (@variable(read_only))
					cd.error("Attribute " + s + " is read-only and cannot be initialized", NOT_CONST, s);
					error = true;
				}
				return !error;
			});

		}

	}

	/**
	 * The Class CreateSerializer.
	 */
	public static class CreateSerializer extends StatementSerializer {

		@Override
		protected void serializeArgs(final IDescription s, final StringBuilder sb, final boolean includingBuiltIn) {
			final IStatementDescription desc = (IStatementDescription) s;
			final Arguments args = desc.getPassedArgs();
			if (args == null || args.isEmpty()) return;
			sb.append("with: (");
			args.forEachFacet((name, exp) -> {
				sb.append(name).append(":").append(exp.serializeToGaml(false));
				sb.append(", ");
				return true;
			});
			sb.setLength(sb.length() - 2);
			sb.append(")");
		}
	}

	/**
	 * The init. Uses {@link AtomicReference} so that {@link #setFormalArgs(Arguments)} and
	 * {@link #fillWithUserInit(IScope, java.util.Map)} are safe when called from multiple threads simultaneously.
	 */
	private final AtomicReference<Arguments> init = new AtomicReference<>();

	/** The header. */
	private final IExpression<?> from, number, species, header;

	/** The returns. */
	private final IVarExpression<?> returns;

	/** The sequence. */
	private final RemoteSequence sequence;

	/**
	 * Instantiates a new creates the statement.
	 *
	 * @param desc
	 *            the desc
	 */
	public CreateStatement(final IDescription desc) {
		super(desc);
		returns = (IVarExpression<?>) getFacet(RETURNS);
		from = getFacet(FROM);
		number = getFacet(NUMBER);
		species = getFacet(SPECIES);
		header = getFacet(HEADER);
		sequence = new RemoteSequence(description);
		sequence.setName("commands of create ");
		setName("create");
	}

	@Override
	public void setChildren(final Iterable<? extends ISymbol> com) {
		sequence.setChildren(com);
	}

	@Override
	public Iterable<IStatement> getSubStatements() {
		return sequence.getSubStatements();
	}

	@Override
	public void enterScope(final IScope scope) {
		if (returns != null && !(returns instanceof IVarExpression.Agent<?>)
				&& !(returns instanceof IVarExpression.Persistent<?>) && scope.getExecutionContext() != null
				&& !scope.getExecutionContext().hasTempVar(returns.getName())) {
			scope.addVarWithValue(returns.getName(), null);
		}
		super.enterScope(scope);
	}

	/**
	 * Find population.
	 *
	 * @param scope
	 *            the scope
	 * @return the i population
	 */
	protected IPopulation findPopulation(final IScope scope) {
		final IAgent executor = scope.getAgent();
		if (species == null) return executor.getPopulationFor(description.getTypeContext().getName());
		ISpecies s = Cast.asSpecies(scope, species.value(scope));
		if (s == null) {// A last attempt in order to fix #2466
			final String potentialSpeciesName = species.getDenotedType().getSpeciesName();
			if (potentialSpeciesName != null) { s = scope.getModel().getSpecies(potentialSpeciesName); }
		}
		if (s == null) throw GamaRuntimeException.error("No population of " + species.serializeToGaml(false)
				+ " is accessible in the context of " + executor + ".", scope);
		IPopulation pop = executor.getPopulationFor(s);
		// hqnghi population of micro-model's experiment is not exist, we
		// must create the new one. Store on experiment agent instead of simulation.
		if (pop == null && s instanceof IExperimentSpecies ep && scope.getExperiment() != null) {
			pop = ep.createPopulation(scope);
			final IScope sc = ep.getExperimentScope();
			pop.initializeFor(sc);
			scope.getExperiment().addExternMicroPopulation(
					s.getDescription().getModelDescription().getMicroAlias() + "." + s.getName(), pop);
		}
		// end-hqnghi
		return pop;
	}

	@Override
	public IList<? extends IAgent> privateExecuteIn(final IScope scope) throws GamaRuntimeException {

		// First, we compute the number of agents to create
		final Integer max = number == null ? null : Cast.asInt(scope, number.value(scope));
		if (from == null && max != null && max <= 0) {
			final IList<? extends IAgent> agents = GamaListFactory.getEmptyList();
			if (returns != null) { returns.setVal(scope, agents, false); }
			return agents;
		}

		// Next, we compute the species to instantiate
		final IPopulation pop = findPopulation(scope);
		// A check is made in order to address issues #2621 and #2611
		if (pop == null || pop.getSpecies() == null)
			throw GamaRuntimeException.error("Impossible to determine the species of the agents to create", scope);
		checkPopulationValidity(pop, scope);

		final Object source = getSource(scope);
		IList<? extends IAgent> agents = null;
		if (source == null && init.get() == null) {
			final int count = max == null ? 1 : max;
			agents = createAgents(scope, pop, count, Collections.emptyList());
		} else {
			// We grab whatever initial values are defined (from CSV, GIS, or user)
			final List<Map<String, Object>> inits = GamaListFactory.create(Types.MAP, max == null ? 10 : max);
			for (final ICreateDelegate delegate : GamaAdditionRegistry.getCreateDelegates()) {
				if (delegate.acceptSource(scope, source)) {
					delegate.createFrom(scope, inits, max, source, init.get(), this);
					if (delegate.handlesCreation()) { agents = delegate.createAgents(scope, pop, inits, this, sequence); }
					break;
				}
			}
			// and we create and return the agent(s)
			if (agents == null) { agents = createAgents(scope, pop, inits); }
		}
		if (returns != null) { returns.setVal(scope, agents, false); }
		return agents;
	}

	/**
	 * A check made in order to address issues #2621 and #2611
	 *
	 * @param pop
	 * @param scope
	 * @throws GamaRuntimeException
	 */
	protected void checkPopulationValidity(final IPopulation pop, final IScope scope) throws GamaRuntimeException {
		if (pop instanceof IPopulation.Simulation && !(scope.getAgent() instanceof IExperimentAgent))
			throw GamaRuntimeException.error("Simulations can only be created within experiments", scope);
		final ISpeciesDescription sd = pop.getSpecies().getDescription();
		final String error =
				sd.isAbstract() ? "abstract" : sd.isMirror() ? "a mirror" : /** see #4 sd.isBuiltIn() ? "built-in" : **/
						sd.isGrid() ? "a grid" : null;
		if (error != null)
			throw GamaRuntimeException.error(sd.getName() + "is " + error + " and cannot be instantiated.", scope);
	}

	/**
	 * Gets the source.
	 *
	 * @param scope
	 *            the scope
	 * @return the source
	 */
	private Object getSource(final IScope scope) {
		Object source = from == null ? null : from.value(scope);
		// if (source instanceof String) {
		// source = Files.from(scope, (String) source);
		// } else
		if (source instanceof IShape) { source = GamaListFactory.wrap(Types.GEOMETRY, (IShape) source); }
		return source;
	}

	/**
	 * Creates the agents.
	 *
	 * @param scope
	 *            the scope
	 * @param population
	 *            the population
	 * @param inits
	 *            the inits
	 * @return the i list<? extends I agent>
	 */
	public IList<? extends IAgent> createAgents(final IScope scope, final IPopulation<? extends IAgent> population,
			final List<Map<String, Object>> inits) {
		return createAgents(scope, population, inits.size(), inits);
	}

	private IList<? extends IAgent> createAgents(final IScope scope, final IPopulation<? extends IAgent> population,
			final int count, final List<Map<String, Object>> inits) {
		if (population == null) return GamaListFactory.getEmptyList();
		// final boolean hasSequence = sequence != null && !sequence.isEmpty();
		boolean shouldBeScheduled = false;
		// If we create simulations within a single experiment, we must schedule
		// them
		if (population.getHost() instanceof IExperimentAgent) {
			final IExperimentAgent exp = (IExperimentAgent) population.getHost();
			if (exp.isScheduled()) { shouldBeScheduled = true; }
		}
		// As we are in the create statement, the agents are not restored
		final IList<? extends IAgent> list =
				population.createAgents(scope, count, inits, false, shouldBeScheduled, sequence);

		// hqnghi in case of creating experiment of micro-models, we must
		// implicitely initialize it and its simulation output
		if (population instanceof IPopulation.Experiment pop) {
			population.setHost(scope.getExperiment());
			for (final IExperimentAgent a : pop) {
				a._init_(scope);
				final ISimulationAgent sim = a.getSimulation();
				sim.adoptTopologyOf(scope.getSimulation());

				if (!sim.getScheduled()) { sim._init_(sim.getScope()); }
				if (sim.getOutputManager() != null) { sim.getOutputManager().init(sim.getScope()); }
			}
		}
		// end-hqnghi
		return list;
	}

	/**
	 * Fill with user init.
	 *
	 * @param scope
	 *            the scope
	 * @param values
	 *            the values
	 */
	// TODO Call it before calling the ICreateDelegate createFrom method !
	@Override
	public void fillWithUserInit(final IScope scope, final Map values) {
		final Arguments currentInit = init.get();
		if (currentInit == null) return;
		if (from == null) {
			for (final Map.Entry<String, gama.api.gaml.expressions.IExpressionDescription> entry : currentInit
					.entrySet()) {
				values.put(entry.getKey(), entry.getValue().getExpression().value(scope));
			}
			return;
		}
		scope.pushReadAttributes(values);
		try {
			for (final Map.Entry<String, gama.api.gaml.expressions.IExpressionDescription> entry : currentInit
					.entrySet()) {
				values.put(entry.getKey(), entry.getValue().getExpression().value(scope));
			}
		} finally {
			scope.popReadAttributes();
		}
	}

	@Override
	public void setFormalArgs(final Arguments args) {
		init.set(args);
	}

	@Override
	public void setRuntimeArgs(final IScope scope, final Arguments args) {}

	/**
	 * @return
	 */
	@Override
	public IExpression<?> getHeader() { return header; }

	/** Read-only facet getters used by the bytecode compiler's native {@code create} lowering. */
	public IExpression<?> getNumberExpr() { return number; }

	public IExpression<?> getSpeciesExpr() { return species; }

	public IVarExpression<?> getReturnsVar() { return returns; }

	public Arguments getInitArgs() { return init.get(); }

	public RemoteSequence getSequence() { return sequence; }

	@Override
	public void dispose() {
		final Arguments currentInit = init.getAndSet(null);
		if (currentInit != null) { currentInit.dispose(); }
		sequence.dispose();
		super.dispose();
	}

}