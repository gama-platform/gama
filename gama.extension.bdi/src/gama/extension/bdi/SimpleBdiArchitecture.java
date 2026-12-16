/*******************************************************************************************************
 *
 * SimpleBdiArchitecture.java, in gama.extension.bdi, is part of the source code of the GAMA modeling and simulation
 * platform .
 *
 * (c) 2007-2024 UMI 209 UMMISCO IRD/SU & Partners (IRIT, MIAT, TLU, CTU)
 *
 * Visit https://github.com/gama-platform/gama for license information and contacts.
 * 
 ********************************************************************************************************/
package gama.extension.bdi;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.function.Function;

import gama.annotations.attribute_key;
import gama.api.exceptions.GamaRuntimeException;
import gama.api.gaml.statements.IStatement;
import gama.api.gaml.symbols.ISymbol;
import gama.api.gaml.types.Cast;
import gama.api.gaml.types.IType;
import gama.api.gaml.types.Types;
import gama.api.kernel.agent.IAgent;
import gama.api.kernel.object.AttributeKey;
import gama.api.kernel.object.AttributeSlot;
import gama.api.kernel.object.BoolAttributeKey;
import gama.api.kernel.object.FloatAttributeKey;
import gama.api.kernel.object.IntAttributeKey;
import gama.api.kernel.species.ISpecies;
import gama.api.runtime.scope.IScope;
import gama.api.types.list.GamaListFactory;
import gama.api.types.list.IList;
import gama.annotations.action;
import gama.annotations.arg;
import gama.annotations.doc;
import gama.annotations.example;
import gama.annotations.setter;
import gama.annotations.skill;
import gama.annotations.variable;
import gama.annotations.vars;
import gama.annotations.constants.IKeyword;
import gama.annotations.support.IConcept;
import gama.gaml.architecture.reflex.ReflexArchitecture;
import gama.gaml.operators.Maths;
import gama.gaml.operators.Random;

/**
 * The Class SimpleBdiArchitecture.
 */
@vars ({ @variable (
		name = SimpleBdiArchitecture.PERSISTENCE_COEFFICIENT_PLANS,
		type = IType.FLOAT,
		init = "1.0",
		doc = @doc ("plan persistence probability, conventionally in [0, 1]; defaults to 1. "
				+ "No range validation is performed on this variable.")),
		@variable (
				name = SimpleBdiArchitecture.PERSISTENCE_COEFFICIENT_INTENTIONS,
				type = IType.FLOAT,
				init = "1.0",
				doc = @doc ("intention persistence probability, conventionally in [0, 1]; defaults to 1. "
						+ "No range validation is performed on this variable.")),
		@variable (
				name = SimpleBdiArchitecture.PROBABILISTIC_CHOICE,
				type = IType.BOOL,
				init = "false",
				doc = @doc ("indicates if the choice is deterministic or probabilistic")),
		@variable (
				name = SimpleBdiArchitecture.USE_EMOTIONS_ARCHITECTURE,
				type = IType.BOOL,
				init = "false",
				doc = @doc ("indicates if emotions are automaticaly computed")),
		@variable (
				name = SimpleBdiArchitecture.USE_SOCIAL_ARCHITECTURE,
				type = IType.BOOL,
				init = "false",
				doc = @doc ("indicates if social relations are automaticaly computed")),
		@variable (
				name = SimpleBdiArchitecture.USE_PERSONALITY,
				type = IType.BOOL,
				init = "false",
				doc = @doc ("indicates if the personnality is used")),
		@variable (
				name = SimpleBdiArchitecture.USE_PERSISTENCE,
				type = IType.BOOL,
				init = "false",
				doc = @doc ("indicates if the persistence coefficient is computed with personality (false) or with the value given by the modeler")),
		@variable (
				name = SimpleBdiArchitecture.OBEDIENCE,
				type = IType.FLOAT,
				init = "1.0",
				doc = @doc ("an obedience value, conventionally in [0, 1]; defaults to 1. Computed from "
						+ "conscientiousness and agreeableness when personality is enabled. No range validation is performed.")),
		@variable (
				name = SimpleBdiArchitecture.CHARISMA,
				type = IType.FLOAT,
				init = "1.0",
				doc = @doc ("a charisma value, conventionally in [0, 1]; defaults to 1. Set to extraversion "
						+ "when personality is enabled. No range validation is performed.")),
		@variable (
				name = SimpleBdiArchitecture.RECEPTIVITY,
				type = IType.FLOAT,
				init = "1.0",
				doc = @doc ("a receptivity value, conventionally in [0, 1]; defaults to 1. Set to 1 - neurotism "
						+ "when personality is enabled. No range validation is performed.")),
		@variable (
				name = SimpleBdiArchitecture.OPENNESS,
				type = IType.FLOAT,
				init = "0.5",
				doc = @doc ("an openness value for the personality, conventionally in [0, 1]; defaults to 0.5. "
						+ "No range validation is performed.")),
		@variable (
				name = SimpleBdiArchitecture.CONSCIENTIOUSNESS,
				type = IType.FLOAT,
				init = "0.5",
				doc = @doc ("a conscientiousness value for the personality, conventionally in [0, 1]; defaults to 0.5. "
						+ "No range validation is performed.")),
		@variable (
				name = SimpleBdiArchitecture.EXTRAVERSION,
				type = IType.FLOAT,
				init = "0.5",
				doc = @doc ("an extraversion value for the personality, conventionally in [0, 1]; defaults to 0.5. "
						+ "No range validation is performed.")),
		@variable (
				name = SimpleBdiArchitecture.AGREEABLENESS,
				type = IType.FLOAT,
				init = "0.5",
				doc = @doc ("an agreeableness value for the personality, conventionally in [0, 1]; defaults to 0.5. "
						+ "No range validation is performed.")),
		@variable (
				name = SimpleBdiArchitecture.NEUROTISM,
				type = IType.FLOAT,
				init = "0.5",
				doc = @doc ("a neurotism value for the personality, conventionally in [0, 1]; defaults to 0.5. "
						+ "No range validation is performed.")),
		@variable (
				name = SimpleBdiArchitecture.BELIEF_BASE,
				type = IType.LIST,
				of = MentalStateType.id,
				init = "[]",
				doc = @doc ("the belief base of the agent")),
		@variable (
				name = SimpleBdiArchitecture.LAST_THOUGHTS,
				type = IType.LIST,
				init = "[]",
				doc = @doc ("The most recent thoughts of the agent, newest first. Automatic recording retains at most "
						+ "thinking_capacity entries (5 by default), replacing the list on each update.")),
		@variable (
				name = SimpleBdiArchitecture.THINKING_CAPACITY,
				type = IType.INT,
				init = "5",
				doc = @doc ("Maximum number of thoughts retained per agent in thinking; defaults to 5. "
						+ "0 clears and disables automatic thought history; negative values raise an error. "
						+ "Reducing the capacity immediately discards the oldest excess entries; increasing it does not "
						+ "restore discarded thoughts. For example: int thinking_capacity <- 10;")),
		@variable (
				name = SimpleBdiArchitecture.INTENTION_BASE,
				type = IType.LIST,
				of = MentalStateType.id,
				init = "[]",
				doc = @doc ("the intention base of the agent")),
		@variable (
				name = SimpleBdiArchitecture.EMOTION_BASE,
				type = IType.LIST,
				of = EmotionType.EMOTIONTYPE_ID,
				init = "[]",
				doc = @doc ("the emotion base of the agent")),
		@variable (
				name = SimpleBdiArchitecture.DESIRE_BASE,
				type = IType.LIST,
				of = MentalStateType.id,
				init = "[]",
				doc = @doc ("the desire base of the agent")),
		@variable (
				name = SimpleBdiArchitecture.OBLIGATION_BASE,
				type = IType.LIST,
				of = MentalStateType.id,
				init = "[]",
				doc = @doc ("the obligation base of the agent")),
		@variable (
				name = SimpleBdiArchitecture.UNCERTAINTY_BASE,
				type = IType.LIST,
				of = MentalStateType.id,
				init = "[]",
				doc = @doc ("the uncertainty base of the agent")),
		@variable (
				name = SimpleBdiArchitecture.IDEAL_BASE,
				type = IType.LIST,
				of = MentalStateType.id,
				init = "[]",
				doc = @doc ("the ideal base of the agent")),
		@variable (
				name = SimpleBdiArchitecture.LAW_BASE,
				type = IType.LIST,
				of = IType.NONE,
				init = "[]",
				doc = @doc ("the law base of the agent")),
		@variable (
				name = SimpleBdiArchitecture.PLAN_BASE,
				type = IType.LIST,
				of = BDIPlanType.TYPE_ID,
				init = "[]",
				doc = @doc ("the plan base of the agent")),
		@variable (
				name = SimpleBdiArchitecture.NORM_BASE,
				type = IType.LIST,
				of = NormType.id,
				init = "[]",
				doc = @doc ("the norm base of the agent")),
		@variable (
				name = SimpleBdiArchitecture.SANCTION_BASE,
				type = IType.LIST,
				of = SanctionType.id,
				init = "[]",
				doc = @doc ("the sanction base of the agent")),
		@variable (
				name = SimpleBdiArchitecture.SOCIALLINK_BASE,
				type = IType.LIST,
				of = SocialLinkType.id,
				init = "[]",
				doc = @doc ("the social link base of the agent")),
		@variable (
				name = SimpleBdiArchitecture.CURRENT_PLAN,
				type = IType.NONE/* BDIPlanType.id */,
				doc = @doc ("thecurrent plan of the agent")),
		@variable (
				name = SimpleBdiArchitecture.CURRENT_NORM,
				type = IType.NONE/* NormType.id */,
				doc = @doc ("the current norm of the agent")) })
@skill (
		name = SimpleBdiArchitecture.SIMPLE_BDI,
		concept = { IConcept.BDI, IConcept.ARCHITECTURE })
@doc ("this architecture enables to define a behaviour using BDI. It is an implementation of the BEN architecture (Behaviour with Emotions and Norms)")
@SuppressWarnings ({ "unchecked", "rawtypes" })
public class SimpleBdiArchitecture extends ReflexArchitecture {

	/** The Constant SIMPLE_BDI. */
	public static final String SIMPLE_BDI = "simple_bdi";

	/** The Constant PLAN. */
	public static final String PLAN = "plan";

	/** The Constant PRIORITY. */
	public static final String PRIORITY = "priority";

	/** The Constant FINISHEDWHEN. */
	public static final String FINISHEDWHEN = "finished_when";

	/** The Constant PERSISTENCE_COEFFICIENT_PLANS. */
	public static final String PERSISTENCE_COEFFICIENT_PLANS = "plan_persistence";

	/** The Constant PERSISTENCE_COEFFICIENT_INTENTIONS. */
	public static final String PERSISTENCE_COEFFICIENT_INTENTIONS = "intention_persistence";

	/** The Constant USE_EMOTIONS_ARCHITECTURE. */
	public static final String USE_EMOTIONS_ARCHITECTURE = "use_emotions_architecture";

	/** The Constant USE_SOCIAL_ARCHITECTURE. */
	public static final String USE_SOCIAL_ARCHITECTURE = "use_social_architecture";

	/** The Constant USE_PERSONALITY. */
	public static final String USE_PERSONALITY = "use_personality";

	/** The Constant USE_PERSISTENCE. */
	public static final String USE_PERSISTENCE = "use_persistence";

	/** The Constant OBEDIENCE. */
	public static final String OBEDIENCE = "obedience";

	/** The Constant CHARISMA. */
	public static final String CHARISMA = "charisma";

	/** The Constant RECEPTIVITY. */
	public static final String RECEPTIVITY = "receptivity";

	/** The Constant OPENNESS. */
	public static final String OPENNESS = "openness";

	/** The Constant CONSCIENTIOUSNESS. */
	public static final String CONSCIENTIOUSNESS = "conscientiousness";

	/** The Constant EXTRAVERSION. */
	public static final String EXTRAVERSION = "extroversion";

	/** The Constant AGREEABLENESS. */
	public static final String AGREEABLENESS = "agreeableness";

	/** The Constant NEUROTISM. */
	public static final String NEUROTISM = "neurotism";

	/** The Constant PROBABILISTIC_CHOICE. */
	public static final String PROBABILISTIC_CHOICE = "probabilistic_choice";

	/** The Constant INSTANTANEAOUS. */
	public static final String INSTANTANEOUS = "instantaneous";

	/** The Constant LAST_THOUGHTS. */
	// INFORMATION THAT CAN BE DISPLAYED
	public static final String LAST_THOUGHTS = "thinking";

	/** Per-agent thought-history limit. */
	public static final String THINKING_CAPACITY = "thinking_capacity";

	/** Default thought-history capacity, retained for Java API compatibility. */
	public static final Integer LAST_THOUGHTS_SIZE = 5;

	/** The Constant EMOTION. */
	public static final String EMOTION = "emotion";

	/** The Constant SOCIALLINK. */
	public static final String SOCIALLINK = "social_link";

	/** The Constant PREDICATE. */
	public static final String PREDICATE = "predicate";

	/** The Constant PREDICATE_NAME. */
	public static final String PREDICATE_NAME = IKeyword.NAME;

	/** The Constant PREDICATE_VALUE. */
	public static final String PREDICATE_VALUE = "value";

	/** The Constant PREDICATE_PRIORITY. */
	public static final String PREDICATE_PRIORITY = "priority";

	/** The Constant PREDICATE_PARAMETERS. */
	public static final String PREDICATE_PARAMETERS = "parameters"; 

	/** The Constant PREDICATE_ONHOLD. */
	public static final String ON_HOLD_UNTIL = "on_hold_until";

	/** The Constant SIMPLE_BDI. */
	public static final String AGENT_CAUSE = "cause";

	/** The Constant AGREEABLENESS. */
	public static final String MENTAL_STATE = "mental_state"; 

	/** The Constant PREDICATE_TODO. */
	public static final String PREDICATE_TODO = "todo";

	/** The Constant PREDICATE_SUBINTENTIONS. */
	public static final String PREDICATE_SUBINTENTION = "subintention";

	/** The Constant PREDICATE_SUBINTENTIONS. */
	public static final String SUBINTENTIONS = "subintentions";

	/** The Constant PREDICATE_SUBINTENTIONS. */
	public static final String SUPERINTENTION = "super_intention";

	/** The Constant PREDICATE_DATE. */
	public static final String PREDICATE_DATE = "date";

	/** The Constant BELIEF_BASE. */
	public static final String BELIEF_BASE = "belief_base";

	/** The Constant IDEAL_BASE. */
	public static final String IDEAL_BASE = "ideal_base";

	/** The Constant REMOVE_DESIRE_AND_INTENTION. */
	public static final String REMOVE_DESIRE_AND_INTENTION = "desire_also";

	/** The Constant DESIRE_BASE. */
	public static final String DESIRE_BASE = "desire_base";

	/** The Constant OBLIGATION_BASE. */
	public static final String OBLIGATION_BASE = "obligation_base";

	/** The Constant INTENTION_BASE. */
	public static final String INTENTION_BASE = "intention_base";

	/** The Constant EMOTION_BASE. */
	public static final String EMOTION_BASE = "emotion_base";

	/** The Constant SOCIALLINK_BASE. */
	public static final String SOCIALLINK_BASE = "social_link_base";

	/** The Constant EVERY_VALUE. */
	public static final String EVERY_VALUE = "every_possible_value";

	/** The Constant PLAN_BASE. */
	public static final String PLAN_BASE = "plan_base";

	/** The Constant NORM_BASE. */
	public static final String NORM_BASE = "norm_base";

	/** The Constant SANCTION_BASE. */
	public static final String SANCTION_BASE = "sanction_base";

	/** The Constant CURRENT_PLAN. */
	public static final String CURRENT_PLAN = "current_plan";

	/** The Constant CURRENT_NORM. */
	public static final String CURRENT_NORM = "current_norm";

	/** The Constant UNCERTAINTY_BASE. */
	public static final String UNCERTAINTY_BASE = "uncertainty_base";

	/** The Constant LAW_BASE. */
	public static final String LAW_BASE = "law_base";

	public static final String OWNER = "owner";

	/** Typed key of {@code plan_persistence}. */
	@attribute_key (PERSISTENCE_COEFFICIENT_PLANS) public static final FloatAttributeKey PERSISTENCE_COEFFICIENT_PLANS_KEY =
			new FloatAttributeKey(PERSISTENCE_COEFFICIENT_PLANS);

	/** Typed key of {@code intention_persistence}. */
	@attribute_key (PERSISTENCE_COEFFICIENT_INTENTIONS) public static final FloatAttributeKey PERSISTENCE_COEFFICIENT_INTENTIONS_KEY =
			new FloatAttributeKey(PERSISTENCE_COEFFICIENT_INTENTIONS);

	/** Typed key of {@code obedience}. */
	@attribute_key (OBEDIENCE) public static final FloatAttributeKey OBEDIENCE_KEY = new FloatAttributeKey(OBEDIENCE);

	/** Typed key of {@code charisma}. */
	@attribute_key (CHARISMA) public static final FloatAttributeKey CHARISMA_KEY = new FloatAttributeKey(CHARISMA);

	/** Typed key of {@code receptivity}. */
	@attribute_key (RECEPTIVITY) public static final FloatAttributeKey RECEPTIVITY_KEY =
			new FloatAttributeKey(RECEPTIVITY);

	/** Typed key of {@code openness}. */
	@attribute_key (OPENNESS) public static final FloatAttributeKey OPENNESS_KEY = new FloatAttributeKey(OPENNESS);

	/** Typed key of {@code conscientiousness}. */
	@attribute_key (CONSCIENTIOUSNESS) public static final FloatAttributeKey CONSCIENTIOUSNESS_KEY =
			new FloatAttributeKey(CONSCIENTIOUSNESS);

	/** Typed key of {@code extroversion}. */
	@attribute_key (EXTRAVERSION) public static final FloatAttributeKey EXTRAVERSION_KEY =
			new FloatAttributeKey(EXTRAVERSION);

	/** Typed key of {@code agreeableness}. */
	@attribute_key (AGREEABLENESS) public static final FloatAttributeKey AGREEABLENESS_KEY =
			new FloatAttributeKey(AGREEABLENESS);

	/** Typed key of {@code neurotism}. */
	@attribute_key (NEUROTISM) public static final FloatAttributeKey NEUROTISM_KEY = new FloatAttributeKey(NEUROTISM);

	/** Typed key of {@code probabilistic_choice}. */
	@attribute_key (PROBABILISTIC_CHOICE) public static final BoolAttributeKey PROBABILISTIC_CHOICE_KEY =
			new BoolAttributeKey(PROBABILISTIC_CHOICE);

	/** Typed key of {@code use_emotions_architecture}. */
	@attribute_key (USE_EMOTIONS_ARCHITECTURE) public static final BoolAttributeKey USE_EMOTIONS_ARCHITECTURE_KEY =
			new BoolAttributeKey(USE_EMOTIONS_ARCHITECTURE);

	/** Typed key of {@code use_social_architecture}. */
	@attribute_key (USE_SOCIAL_ARCHITECTURE) public static final BoolAttributeKey USE_SOCIAL_ARCHITECTURE_KEY =
			new BoolAttributeKey(USE_SOCIAL_ARCHITECTURE);

	/** Typed key of {@code use_personality}. */
	@attribute_key (USE_PERSONALITY) public static final BoolAttributeKey USE_PERSONALITY_KEY =
			new BoolAttributeKey(USE_PERSONALITY);

	/** Typed key of {@code use_persistence}. */
	@attribute_key (USE_PERSISTENCE) public static final BoolAttributeKey USE_PERSISTENCE_KEY =
			new BoolAttributeKey(USE_PERSISTENCE);

	/** Typed key of {@code thinking_capacity}. */
	@attribute_key (THINKING_CAPACITY) public static final IntAttributeKey THINKING_CAPACITY_KEY =
			new IntAttributeKey(THINKING_CAPACITY);

	/** Typed key of {@code belief_base}. */
	@attribute_key (BELIEF_BASE) public static final AttributeKey<List> BELIEF_BASE_KEY =
			new AttributeKey<>(BELIEF_BASE);

	/** Typed key of {@code thinking}. */
	@attribute_key (LAST_THOUGHTS) public static final AttributeKey<List> LAST_THOUGHTS_KEY =
			new AttributeKey<>(LAST_THOUGHTS);

	/** Typed key of {@code intention_base}. */
	@attribute_key (INTENTION_BASE) public static final AttributeKey<List> INTENTION_BASE_KEY =
			new AttributeKey<>(INTENTION_BASE);

	/** Typed key of {@code emotion_base}. */
	@attribute_key (EMOTION_BASE) public static final AttributeKey<List> EMOTION_BASE_KEY =
			new AttributeKey<>(EMOTION_BASE);

	/** Typed key of {@code desire_base}. */
	@attribute_key (DESIRE_BASE) public static final AttributeKey<List> DESIRE_BASE_KEY =
			new AttributeKey<>(DESIRE_BASE);

	/** Typed key of {@code obligation_base}. */
	@attribute_key (OBLIGATION_BASE) public static final AttributeKey<List> OBLIGATION_BASE_KEY =
			new AttributeKey<>(OBLIGATION_BASE);

	/** Typed key of {@code uncertainty_base}. */
	@attribute_key (UNCERTAINTY_BASE) public static final AttributeKey<List> UNCERTAINTY_BASE_KEY =
			new AttributeKey<>(UNCERTAINTY_BASE);

	/** Typed key of {@code ideal_base}. */
	@attribute_key (IDEAL_BASE) public static final AttributeKey<List> IDEAL_BASE_KEY = new AttributeKey<>(IDEAL_BASE);

	/** Typed key of {@code law_base}. */
	@attribute_key (LAW_BASE) public static final AttributeKey<List> LAW_BASE_KEY = new AttributeKey<>(LAW_BASE);

	/** Typed key of {@code plan_base}. */
	@attribute_key (PLAN_BASE) public static final AttributeKey<List> PLAN_BASE_KEY = new AttributeKey<>(PLAN_BASE);

	/** Typed key of {@code norm_base}. */
	@attribute_key (NORM_BASE) public static final AttributeKey<List> NORM_BASE_KEY = new AttributeKey<>(NORM_BASE);

	/** Typed key of {@code sanction_base}. */
	@attribute_key (SANCTION_BASE) public static final AttributeKey<List> SANCTION_BASE_KEY =
			new AttributeKey<>(SANCTION_BASE);

	/** Typed key of {@code social_link_base}. */
	@attribute_key (SOCIALLINK_BASE) public static final AttributeKey<List> SOCIALLINK_BASE_KEY =
			new AttributeKey<>(SOCIALLINK_BASE);

	/** Typed key of {@code current_plan}. */
	@attribute_key (CURRENT_PLAN) public static final AttributeKey<BDIPlan> CURRENT_PLAN_KEY =
			new AttributeKey<>(CURRENT_PLAN);

	/** Typed key of {@code current_norm}. */
	@attribute_key (CURRENT_NORM) public static final AttributeKey<Norm> CURRENT_NORM_KEY =
			new AttributeKey<>(CURRENT_NORM);

	protected final AttributeSlot<Double> persistenceCoefficientPlansSlot =
			attributeSlot(PERSISTENCE_COEFFICIENT_PLANS_KEY);
	protected final AttributeSlot<Double> persistenceCoefficientIntentionsSlot =
			attributeSlot(PERSISTENCE_COEFFICIENT_INTENTIONS_KEY);
	protected final AttributeSlot<Double> obedienceSlot = attributeSlot(OBEDIENCE_KEY);
	protected final AttributeSlot<Double> charismaSlot = attributeSlot(CHARISMA_KEY);
	protected final AttributeSlot<Double> receptivitySlot = attributeSlot(RECEPTIVITY_KEY);
	protected final AttributeSlot<Double> conscientiousnessSlot = attributeSlot(CONSCIENTIOUSNESS_KEY);
	protected final AttributeSlot<Double> extraversionSlot = attributeSlot(EXTRAVERSION_KEY);
	protected final AttributeSlot<Double> agreeablenessSlot = attributeSlot(AGREEABLENESS_KEY);
	protected final AttributeSlot<Double> neurotismSlot = attributeSlot(NEUROTISM_KEY);
	private final AttributeSlot<Boolean> probabilisticChoiceSlot = attributeSlot(PROBABILISTIC_CHOICE_KEY);
	private final AttributeSlot<Boolean> useEmotionsArchitectureSlot = attributeSlot(USE_EMOTIONS_ARCHITECTURE_KEY);
	private final AttributeSlot<Boolean> useSocialArchitectureSlot = attributeSlot(USE_SOCIAL_ARCHITECTURE_KEY);
	protected final AttributeSlot<Boolean> usePersonalitySlot = attributeSlot(USE_PERSONALITY_KEY);
	private final AttributeSlot<Boolean> usePersistenceSlot = attributeSlot(USE_PERSISTENCE_KEY);
	private final AttributeSlot<Integer> thinkingCapacitySlot = attributeSlot(THINKING_CAPACITY_KEY);
	private final AttributeSlot<List> lastThoughtsSlot = attributeSlot(LAST_THOUGHTS_KEY);
	private final AttributeSlot<List> intentionBaseSlot = attributeSlot(INTENTION_BASE_KEY);
	private final AttributeSlot<List> lawBaseSlot = attributeSlot(LAW_BASE_KEY);
	private final AttributeSlot<List> planBaseSlot = attributeSlot(PLAN_BASE_KEY);
	private final AttributeSlot<List> normBaseSlot = attributeSlot(NORM_BASE_KEY);
	private final AttributeSlot<List> sanctionBaseSlot = attributeSlot(SANCTION_BASE_KEY);
	private final AttributeSlot<BDIPlan> currentPlanSlot = attributeSlot(CURRENT_PLAN_KEY);
	private final AttributeSlot<Norm> currentNormSlot = attributeSlot(CURRENT_NORM_KEY);

	// WARNING
	// AD: These values depend on the scope (i.e. the agent)
	// An architecture should be stateless and stock the scope dependent values
	// in the agent(s).
	/** The plans. */
	protected final List<BDIPlan> _plans = new ArrayList<>();

	/** The perceptions. */
	protected final List<PerceiveStatement> _perceptions = new ArrayList<>();

	/** The rules. */
	protected final List<RuleStatement> _rules = new ArrayList<>();

	/** The coping. */
	protected final List<CopingStatement> _coping = new ArrayList<>();

	/** The laws. */
	protected final List<LawStatement> _laws = new ArrayList<>();

	/** The norms. */
	protected final List<Norm> _norms = new ArrayList<>();

	/** The sanctions. */
	protected final List<Sanction> _sanctions = new ArrayList<>();

	/** The plans number. */
	protected int _plansNumber = 0;

	/** The perception number. */
	protected int _perceptionNumber = 0;

	/** The iscurrentplaninstantaneous. */
	protected boolean iscurrentplaninstantaneous = false;

	/** The laws number. */
	protected int _lawsNumber = 0;

	/** The rules number. */
	protected int _rulesNumber = 0;

	/** The coping number. */
	protected int _copingNumber = 0;

	/** The norm number. */
	protected int _normNumber = 0;

	/** The sanction number. */
	protected int _sanctionNumber = 0;

	@Override
	protected void clearBehaviors() {
		super.clearBehaviors();
		_plans.clear();
		_rules.clear();
		_coping.clear();
		_perceptions.clear();
		_laws.clear();
		_norms.clear();
		_sanctions.clear();
	}

	@Override
	public void setChildren(final Iterable<? extends ISymbol> children) {
		clearBehaviors();
		for (final ISymbol c : children) { addBehavior((IStatement) c); }
	}

	@Override
	public void addBehavior(final IStatement c) {
		if (c instanceof SimpleBdiPlanStatement) {
			// final String statementKeyword = c.getDescription().getKeyword();
			_plans.add(new BDIPlan((SimpleBdiPlanStatement) c));
			_plansNumber++;
		} else if (c instanceof PerceiveStatement) {
			// final String statementKeyword = c.getDescription().getKeyword();
			_perceptions.add((PerceiveStatement) c);
			_perceptionNumber++;
		} else if (c instanceof RuleStatement) {
			// final String statementKeyword = c.getDescription().getKeyword();
			_rules.add((RuleStatement) c);
			_rulesNumber++;
		} else if (c instanceof CopingStatement) {
			// final String statementKeyword = c.getDescription().getKeyword();
			_coping.add((CopingStatement) c);
			_copingNumber++;
		} else if (c instanceof LawStatement) {
			// final String statementKeyword = c.getDescription().getKeyword();
			_laws.add((LawStatement) c);
			_lawsNumber++;
		} else if (c instanceof NormStatement) {
			// final String statementKeyword = c.getDescription().getKeyword();
			_norms.add(new Norm((NormStatement) c));
			_normNumber++;
		} else if (c instanceof SanctionStatement) {
			// final String statementKeyword = c.getDescription().getKeyword();
			_sanctions.add(new Sanction((SanctionStatement) c));
			_sanctionNumber++;
		} else {
			super.addBehavior(c);
		}
	}

	@Override
	public Object executeOn(final IScope scope) throws GamaRuntimeException {
		super.executeOn(scope);
		final IAgent agent = scope.getAgent();
		if (agent.dead()) { return null; }
		final Boolean use_personality = scope.hasArg(USE_PERSONALITY) ? scope.getBoolArg(USE_PERSONALITY)
				: usePersonalitySlot.get(scope.getAgent());
		if (use_personality) {
			final Double expressivity = extraversionSlot.get(scope.getAgent());
			final Double neurotisme = neurotismSlot.get(scope.getAgent());
			final Double conscience = conscientiousnessSlot.get(scope.getAgent());
			final Double agreeableness = agreeablenessSlot.get(scope.getAgent());
			charismaSlot.set(scope.getAgent(), expressivity);
			receptivitySlot.setFloat(scope.getAgent(), 1 - neurotisme);
			persistenceCoefficientPlansSlot.set(scope.getAgent(), Maths.sqrt(scope, conscience));
			persistenceCoefficientIntentionsSlot.set(scope.getAgent(), Maths.sqrt(scope, conscience));
			obedienceSlot.set(scope.getAgent(), Maths.sqrt(scope, (conscience + agreeableness) * 0.5));
		}
		if (_sanctionNumber > 0) { sanctionBaseSlot.set(scope.getAgent(), _sanctions); }
		if (_perceptionNumber > 0) {
			for (int i = 0; i < _perceptionNumber; i++) {
				_perceptions.get(i).executeOn(scope);
				if (agent.dead()) { return null; }
			}
		}
		if (_rulesNumber > 0) {
			for (int i = 0; i < _rulesNumber; i++) {
				_rules.get(i).executeOn(scope);
				if (agent.dead()) { return null; }
			}
		}
		// cleanObligation(scope);
		if (_lawsNumber > 0) {
			for (int i = 0; i < _lawsNumber; i++) {
				_laws.get(i).executeOn(scope);
				if (agent.dead()) { return null; }
			}
		}
		// computeEmotions(scope);
		updateSocialLinks(scope);
		if (_copingNumber > 0) {
			for (int i = 0; i < _copingNumber; i++) {
				_coping.get(i).executeOn(scope);
				if (agent.dead()) { return null; }
			}
		}
		final Object result = executePlans(scope);
		if (!scope.getAgent().dead()) {
			// Activer la violation des normes
			updateNormViolation(scope);
			// Mettre à jour le temps de vie des normes
			updateNormLifetime(scope);

			// if (!agent.dead()) {
			// Part that manage the lifetime of predicates
			// if (result != null) {
			updateLifeTimePredicates(scope);
			updateEmotionsIntensity(scope);
			// }
		}
		return result;
	}

	/**
	 * Execute plans.
	 *
	 * @param scope
	 *            the scope
	 * @return the object
	 */
	protected final Object executePlans(final IScope scope) {
		Object result = null;
		if (_plansNumber <= 0 && _normNumber <= 0) { return result; }
		boolean loop_instantaneous_plans = true;
		while (loop_instantaneous_plans) {
			loop_instantaneous_plans = false;
			final IAgent agent = getCurrentAgent(scope);
			if (agent.dead()) { return null; }
			lawBaseSlot.set(agent, _laws);
			planBaseSlot.set(agent, _plans);
			normBaseSlot.set(agent, _norms);
			sanctionBaseSlot.set(agent, _sanctions);
			final Boolean usingPersistence = usePersistenceSlot.get(agent);
			final IList<MentalState> intentionBase = scope.hasArg(INTENTION_BASE) ? scope.getListArg(INTENTION_BASE)
					: (IList<MentalState>) intentionBaseSlot.get(agent);
			Double persistenceCoefficientPlans = 1.0;
			Double persistenceCoefficientintention = 1.0;
			if (usingPersistence) {
				persistenceCoefficientPlans =
						scope.hasArg(PERSISTENCE_COEFFICIENT_PLANS) ? scope.getFloatArg(PERSISTENCE_COEFFICIENT_PLANS)
								: persistenceCoefficientPlansSlot.get(agent);
				persistenceCoefficientintention = scope.hasArg(PERSISTENCE_COEFFICIENT_INTENTIONS)
						? scope.getFloatArg(PERSISTENCE_COEFFICIENT_INTENTIONS)
						: persistenceCoefficientIntentionsSlot.get(agent);

			}
			BDIPlan _persistentTask = currentPlanSlot.get(agent);
			Norm _persistentNorm = currentNormSlot.get(agent);
			// RANDOMLY REMOVE (last)INTENTION
			Boolean flipResultintention = gama.gaml.operators.Random.opFlip(scope, persistenceCoefficientintention);
			while (!flipResultintention && intentionBase.size() > 0) {
				flipResultintention = gama.gaml.operators.Random.opFlip(scope, persistenceCoefficientintention);
				if (intentionBase.size() > 0) {
					final int toremove = intentionBase.size() - 1;
					final Predicate previousint = intentionBase.get(toremove).getPredicate();
					intentionBase.remove(toremove);
					final String think = "check what happens if I remove: " + previousint;
					addThoughts(scope, think);
					_persistentTask = null;
					currentPlanSlot.set(agent, _persistentTask);
					_persistentNorm = null;
					currentNormSlot.set(agent, _persistentNorm);
				}
			}
			// If current intention has no plan/norm or is on hold, choose a new
			// Desire/Obligation
			MentalState intentionTemp;
			if (currentIntention(scope) != null) {
				intentionTemp = currentIntention(scope);
			} else {
				intentionTemp = MentalStateKind.INTENTION.create(currentIntention(scope));
			}
			if (testOnHold(scope, intentionTemp) || currentIntention(scope) == null
					|| currentIntention(scope).getPredicate() == null
					|| listExecutablePlans(scope).isEmpty() && listExecutableNorms(scope).isEmpty()) {
				if (!selectObligationWithHighestPriority(scope)) { selectDesireWithHighestPriority(scope); }
				_persistentTask = null;
				currentPlanSlot.set(agent, _persistentTask);
				_persistentNorm = null;
				currentNormSlot.set(agent, _persistentNorm);
			}

			_persistentTask = currentPlanSlot.get(agent);
			_persistentNorm = currentNormSlot.get(agent);
			final Boolean flipResult = gama.gaml.operators.Random.opFlip(scope, persistenceCoefficientPlans);

			if (!flipResult) {
				if (_persistentTask != null) {
					addThoughts(scope, "check what happens if I stop: " + _persistentTask.getName());
				}
				_persistentTask = selectExecutablePlanWithHighestPriority(scope);
				currentPlanSlot.set(agent, _persistentTask);

				if (_persistentTask != null) { addThoughts(scope, "lets do instead " + _persistentTask.getName()); }

			}
			if (currentIntention(scope) == null) {
				addThoughts(scope, "I want nothing...");
				// update the lifetime of beliefs
				// updateLifeTimePredicates(scope);
				// updateEmotionsIntensity(scope);
				return null;
			}
			// check and choose a norm to apply to the current intention
			if (_persistentNorm == null && currentIntention(scope) != null
					&& currentIntention(scope).getPredicate() == null) {
				if (!selectObligationWithHighestPriority(scope)) { selectDesireWithHighestPriority(scope); }
				if (currentIntention(scope) != null && currentIntention(scope).getPredicate() == null) {
					addThoughts(scope, "I want nothing...");
					// update the lifetime of beliefs
					// updateLifeTimePredicates(scope);
					// updateEmotionsIntensity(scope);
					return null;
				}
				_persistentNorm = selectExecutableNormWithHighestPriority(scope);
				currentNormSlot.set(agent, _persistentNorm);
				if (currentIntention(scope) != null && _persistentTask != null) {
					addThoughts(scope, "ok, new intention: " + currentIntention(scope).getPredicate() + " with norm "
							+ _persistentNorm.getName());
				}
			}
			// choose a plan for the current intention
			if (_persistentNorm == null && _persistentTask == null && currentIntention(scope) != null
					&& currentIntention(scope).getPredicate() == null) {
				selectDesireWithHighestPriority(scope);
				if (currentIntention(scope) != null && currentIntention(scope).getPredicate() == null) {
					addThoughts(scope, "I want nothing...");
					// update the lifetime of beliefs
					// updateLifeTimePredicates(scope);
					// updateEmotionsIntensity(scope);
					return null;
				}
				_persistentTask = selectExecutablePlanWithHighestPriority(scope);
				currentPlanSlot.set(agent, _persistentTask);
				if (currentIntention(scope) != null && _persistentTask != null) {
					addThoughts(scope, "ok, new intention: " + currentIntention(scope).getPredicate() + " with plan "
							+ _persistentTask.getName());
				}
			}
			if (currentIntention(scope) != null && _persistentTask == null
					&& currentIntention(scope).getPredicate() != null) {
				_persistentNorm = selectExecutableNormWithHighestPriority(scope);
				currentNormSlot.set(agent, _persistentNorm);
				if (_persistentNorm == null) {
					_persistentTask = selectExecutablePlanWithHighestPriority(scope);
					currentPlanSlot.set(agent, _persistentTask);
				} else {
					currentPlanSlot.set(agent, _persistentTask);
				}
				if (_persistentNorm != null) { addThoughts(scope, "use norm : " + _persistentNorm.getName()); }
				if (_persistentTask != null) { addThoughts(scope, "use plan : " + _persistentTask.getName()); }
			}
			if (_persistentNorm != null) {
				if (!agent.dead()) {
					result = _persistentNorm.getNormStatement().executeOn(scope);
					boolean isExecuted = false;
					if (_persistentNorm.getNormStatement().getExecutedExpression() != null) {
						isExecuted = Cast.asBool(scope,
								_persistentNorm.getNormStatement().getExecutedExpression().value(scope));
					}
					if (this.iscurrentplaninstantaneous) { loop_instantaneous_plans = true; }
					if (isExecuted) {
						_persistentNorm = null;
						currentNormSlot.set(agent, _persistentNorm);

					}
				}
			}
			if (_persistentTask != null) {
				if (!agent.dead()) {
					result = _persistentTask.getPlanStatement().executeOn(scope);
					boolean isExecuted = false;
					if (_persistentTask.getPlanStatement().getExecutedExpression() != null) {
						isExecuted = Cast.asBool(scope,
								_persistentTask.getPlanStatement().getExecutedExpression().value(scope));
					}
					if (this.iscurrentplaninstantaneous) { loop_instantaneous_plans = true; }
					if (isExecuted) {
						_persistentTask = null;
						currentPlanSlot.set(agent, _persistentTask);

					}
				}
			}
		}
		return result;

	}

	/**
	 * Select desire with highest priority.
	 *
	 * @param scope
	 *            the scope
	 * @return the boolean
	 */
	protected final boolean selectMentalStateWithHighestPriority(final IScope scope, final String base,
			boolean testListPlans, Function<NormStatement, Predicate> getExpression) {
		final IAgent agent = getCurrentAgent(scope);
		final Boolean is_probabilistic_choice =
				scope.getBoolArgIfExists(PROBABILISTIC_CHOICE, probabilisticChoiceSlot.get(agent));

		final List<BDIPlan> listPlans = getPlans(scope) == null ? Collections.emptyList() : getPlans(scope);
		final List<Norm> listNorm = BdiUtils.getNorms(scope);

		if (listNorm == null) { return false; }

		final List<MentalState> listMentalStatesTest = GamaListFactory.create();
		final IList<MentalState> mentalStateBase = BdiUtils.getBase(scope, base);
		final IList<MentalState> intentionBase = BdiUtils.getBase(scope, MentalStateKind.INTENTION);

		if (is_probabilistic_choice) {

			if (mentalStateBase.isEmpty()) { return false; }

			for (final MentalState tempMentalState : mentalStateBase) {
				final Predicate predicate = tempMentalState.getPredicate();
				// TODO: this code looks a lot like addMentalStatesWithMatchingIntentions but a bit less strict,
				// probably an error somewhere
				// TODO: This code adds tempMentalState as many times as there are matching plans and norms, which seems
				// weird but that's how it was written initialy
				if (testListPlans) {
					listPlans.stream()
							.filter(p -> ((Predicate) p.getPlanStatement().getIntentionExpression().value(scope))
									.equalsIntentionPlan(predicate))
							.forEach(i -> listMentalStatesTest.add(tempMentalState));
				}
				listNorm.stream().filter(p -> getExpression.apply(p.getNormStatement()).equalsIntentionPlan(predicate))
						.forEach(i -> listMentalStatesTest.add(tempMentalState));
			}
			MentalState newIntention = mentalStateBase.firstValue(scope);
			double newIntStrength;

			final double priority_list[] = listMentalStatesTest.stream().mapToDouble(s -> s.getStrength()).toArray();

			final IList priorities = GamaListFactory.create(scope, Types.FLOAT, priority_list);
			final int index_choice = Random.opRndChoice(scope, priorities);
			newIntention = listMentalStatesTest.get(index_choice);
			newIntStrength = listMentalStatesTest.get(index_choice).getStrength();
			if (listMentalStatesTest.size() > intentionBase.size()) {
				while (intentionBase.contains(newIntention)) {
					final int index_choice2 = Random.opRndChoice(scope, priorities);
					newIntention = listMentalStatesTest.get(index_choice2);
					newIntStrength = listMentalStatesTest.get(index_choice2).getStrength();
				}
			}
			return addInMentalStateBase(scope, newIntention, newIntStrength, base);
		} else {

			scope.getRandom().shuffleInPlace(mentalStateBase);// TODO:why ?
			addMentalStatesWithMatchingIntentions(scope, mentalStateBase, listMentalStatesTest, testListPlans);

			double maxpriority = Double.MIN_VALUE;
			if (listMentalStatesTest.isEmpty() || intentionBase == null) { return false; }

			MentalState newIntention = null;
			for (final MentalState state : listMentalStatesTest) {

				if (state.getStrength() > maxpriority && !intentionBase.contains(state)) {
					maxpriority = state.getStrength();
					newIntention = state;
				}
			}
			if (newIntention == null) { return false; }

			return addInMentalStateBase(scope, newIntention, maxpriority, base);
		}

	}

	private void addMentalStatesWithMatchingIntentions(final IScope scope, final IList<MentalState> mentalStateBase,
			List<MentalState> listMentalStatesTest, boolean testListPlans) {

		final List<BDIPlan> listPlans = getPlans(scope) == null ? Collections.emptyList() : getPlans(scope);
		final List<Norm> listNorm = BdiUtils.getNorms(scope);
		for (final MentalState tempMentalState : mentalStateBase) {
			// TODO: this is just rewriting the old method but it feels like this should be refactored and it was
			// probably partially wrong
			// TODO: could an item in the lists really be null ? probably useless conditions
			// TODO: This code adds tempMentalState as many times as there are matching plans and norms, which seems
			// weird but that's how it was written initialy
			if (testListPlans) {
				listPlans.stream().filter(p -> p != null && p.getPlanStatement() != null)
						.map(p -> p.getPlanStatement().getIntentionExpression())
						.filter(i -> i == null || i.value(scope) == null
								|| ((Predicate) i.value(scope)).equalsIntentionPlan(tempMentalState.getPredicate()))
						.forEach(i -> listMentalStatesTest.add(tempMentalState));
			}
			listNorm.stream().filter(n -> n != null && n.getNormStatement() != null).map(n -> n.getNormStatement())
					.filter(s -> s.getIntentionExpression() == null || s.getIntentionExpression().value(scope) == null
							|| (s.getObligationExpression() != null
									&& ((Predicate) s.getObligationExpression().value(scope))
											.equalsIntentionPlan(tempMentalState)))
					.forEach(s -> listMentalStatesTest.add(tempMentalState));
		}
	}

	private boolean addInMentalStateBase(final IScope scope, MentalState newIntention, double maxpriority,
			String base) {
		MentalState newIntentionState = null;
		var intentionBase = BdiUtils.getBase(scope, MentalStateKind.INTENTION);
		var mentalStateBase = BdiUtils.getBase(scope, base);
		final Predicate predicate = newIntention.getPredicate();
		int lifetime = newIntention.getLifeTime();
		if (predicate != null) {
			newIntentionState = new MentalState(MentalStateKind.INTENTION.modality(), predicate, maxpriority, lifetime,
					scope.getAgent());
		}
		if (newIntention.getMentalState() != null) {
			newIntentionState = new MentalState(MentalStateKind.INTENTION.modality(), newIntention.getMentalState(),
					maxpriority, lifetime, scope.getAgent());
		}
		if (predicate != null) {
			if (predicate.getSubintentions() == null && !intentionBase.contains(newIntentionState)) {
				intentionBase.addValue(scope, newIntentionState);
				return true;
			}
			// add into the base all the mentalstates that were subintentions of the predicate but not in the base yet
			predicate.getSubintentions().stream().filter(s -> !mentalStateBase.contains(s))
					.forEach(i -> mentalStateBase.addValue(scope, i));

			predicate.setOnHoldUntil(predicate.getSubintentions());
			if (!intentionBase.contains(newIntentionState)) {
				intentionBase.addValue(scope, newIntentionState);
				return true;
			}
		}
		return false;
	}

	/**
	 * Select desire with highest priority.
	 *
	 * @param scope
	 *            the scope
	 * @return the boolean
	 */
	protected final boolean selectDesireWithHighestPriority(final IScope scope) {
		// Réduire la liste des désires potentiellement intentionable en fonction des valeurs des plans
		return selectMentalStateWithHighestPriority(scope, DESIRE_BASE, true,
				n -> (Predicate) n.getIntentionExpression().value(scope));
	}

	/**
	 * Select obligation with highest priority.
	 *
	 * @param scope
	 *            the scope
	 * @return the boolean
	 */
	protected final boolean selectObligationWithHighestPriority(final IScope scope) {
		return selectMentalStateWithHighestPriority(scope, DESIRE_BASE, false,
				n -> (Predicate) n.getObligationExpression().value(scope));
	}

	/**
	 * Select executable plan with highest priority.
	 *
	 * @param scope
	 *            the scope
	 * @return the BDI plan
	 */
	// Faire la même chose pour choisir la norme à appliquer, en l'appelant avant.
	protected final BDIPlan selectExecutablePlanWithHighestPriority(final IScope scope) {
		final IAgent agent = getCurrentAgent(scope);
		final Boolean is_probabilistic_choice = scope.hasArg(PROBABILISTIC_CHOICE)
				? scope.getBoolArg(PROBABILISTIC_CHOICE) : probabilisticChoiceSlot.get(agent);

		BDIPlan resultStatement = null;

		double highestPriority = Double.MIN_VALUE;
		final List<BDIPlan> temp_plan = new ArrayList<>();
		final IList priorities = GamaListFactory.create(Types.FLOAT);
		final List<BDIPlan> plansCopy = new ArrayList(_plans);
		scope.getRandom().shuffleInPlace(plansCopy);
		for (final BDIPlan BDIPlanstatement : plansCopy) {
			final SimpleBdiPlanStatement statement = BDIPlanstatement.getPlanStatement();
			final boolean isContextConditionSatisfied = statement.getContextExpression() == null
					|| Cast.asBool(scope, statement.getContextExpression().value(scope));
			final boolean isIntentionConditionSatisfied = statement.getIntentionExpression() == null
					|| statement.getIntentionExpression().value(scope) == null
					|| ((Predicate) statement.getIntentionExpression().value(scope))
							.equalsIntentionPlan(currentIntention(scope).getPredicate());
			final boolean isEmotionConditionSatisfied = statement.getEmotionExpression() == null || BdiUtils
					.getEmotionBase(scope, EMOTION_BASE).contains(statement.getEmotionExpression().value(scope));
			final boolean thresholdSatisfied = statement.getThreshold() == null
					|| statement.getEmotionExpression() != null && BdiUtils.getEmotion(scope,
							(Emotion) statement.getEmotionExpression().value(scope)).intensity >= (double) statement
									.getThreshold().value(scope);
			if (isContextConditionSatisfied && isIntentionConditionSatisfied && isEmotionConditionSatisfied
					&& thresholdSatisfied) {
				if (is_probabilistic_choice) {
					temp_plan.add(BDIPlanstatement);
				} else {
					double currentPriority = 1.0;
					if (statement.getFacet(SimpleBdiArchitecture.PRIORITY) != null) {
						currentPriority = Cast.asFloat(scope, statement.getPriorityExpression().value(scope));
					}

					if (highestPriority < currentPriority) {
						highestPriority = currentPriority;
						resultStatement = BDIPlanstatement;
					}
				}
			}
		}
		if (is_probabilistic_choice && !temp_plan.isEmpty()) {
			for (final BDIPlan statement : temp_plan) {
				if (statement.getPlanStatement().hasFacet(PRIORITY)) {
					priorities.add(
							Cast.asFloat(scope, statement.getPlanStatement().getPriorityExpression().value(scope)));
				} else {
					priorities.add(1.0);
				}
			}
			final int index_plan = gama.gaml.operators.Random.opRndChoice(scope, priorities);
			resultStatement = temp_plan.get(index_plan);
		}

		iscurrentplaninstantaneous = false;
		if (resultStatement != null
				&& resultStatement.getPlanStatement().getFacet(SimpleBdiArchitecture.INSTANTANEOUS) != null) {
			iscurrentplaninstantaneous =
					Cast.asBool(scope, resultStatement.getPlanStatement().getInstantaneousExpression().value(scope));
		}

		return resultStatement;
	}

	/**
	 * Select executable norm with highest priority.
	 *
	 * @param scope
	 *            the scope
	 * @return the norm
	 */
	protected final Norm selectExecutableNormWithHighestPriority(final IScope scope) {
		// Doit sélectionner une norme sociale ou une norme obligatoire
		final IAgent agent = getCurrentAgent(scope);
		final Double obedienceValue = obedienceSlot.get(scope.getAgent());
		final Boolean is_probabilistic_choice = scope.getTypedArgIfExists(PROBABILISTIC_CHOICE, IType.BOOL,
				probabilisticChoiceSlot.get(agent));

		Norm resultStatement = null;

		double highestPriority = Double.MIN_VALUE;
		final List<Norm> temp_norm = new ArrayList<>();
		final IList priorities = GamaListFactory.create(Types.FLOAT);
		for (final Norm tempNorm : BdiUtils.getNorms(scope)) { tempNorm.setSanctioned(false); }
		final List<Norm> normsCopy = new ArrayList(_norms);
		scope.getRandom().shuffleInPlace(normsCopy);
		for (final Norm norm : normsCopy) {
			final NormStatement statement = norm.getNormStatement();
			final boolean isContextConditionSatisfied = statement.getContextExpression() == null
					|| Cast.asBool(scope, statement.getContextExpression().value(scope));
			boolean isIntentionConditionSatisfied = false;
			if (statement.getIntentionExpression() != null && statement.getIntentionExpression().value(scope) != null) {
				isIntentionConditionSatisfied = ((Predicate) statement.getIntentionExpression().value(scope))
						.equalsIntentionPlan(currentIntention(scope).getPredicate());
			}
			boolean isObligationConditionSatisfied = false;
			if (statement.getObligationExpression() != null && statement.getObligationExpression().value(scope) != null
					&& BdiUtils.hasObligation(scope, MentalStateKind.OBLIGATION.create(							(Predicate) statement.getObligationExpression().value(scope)))) {
				isObligationConditionSatisfied = ((Predicate) statement.getObligationExpression().value(scope))
						.equalsIntentionPlan(currentIntention(scope).getPredicate());
			}
			final boolean thresholdSatisfied = statement.getThreshold() == null
					|| obedienceValue >= (Double) statement.getThreshold().value(scope);

			// TODO: those two if blocks are suspiciously similar
			if (isContextConditionSatisfied && isObligationConditionSatisfied && thresholdSatisfied) {
				if (is_probabilistic_choice) {
					temp_norm.add(norm);
				} else {
					double currentPriority = 1.0;
					if (statement.getFacet(SimpleBdiArchitecture.PRIORITY) != null) {
						currentPriority = Cast.asFloat(scope, statement.getPriorityExpression().value(scope));
					}

					if (highestPriority < currentPriority) {
						highestPriority = currentPriority;
						resultStatement = norm;
					}
				}
			}

			if (isContextConditionSatisfied && isIntentionConditionSatisfied && thresholdSatisfied) {
				if (is_probabilistic_choice) {
					temp_norm.add(norm);
				} else {
					double currentPriority = 1.0;
					if (statement.getFacet(SimpleBdiArchitecture.PRIORITY) != null) {
						currentPriority = Cast.asFloat(scope, statement.getPriorityExpression().value(scope));
					}

					if (highestPriority < currentPriority) {
						highestPriority = currentPriority;
						resultStatement = norm;
					}
				}
			}
		}
		if (is_probabilistic_choice && !temp_norm.isEmpty()) {
			for (final Norm statement : temp_norm) {
				if (statement.getNormStatement().hasFacet(PRIORITY)) {
					priorities.add(
							Cast.asFloat(scope, statement.getNormStatement().getPriorityExpression().value(scope)));
				} else {
					priorities.add(1.0);
				}
			}
			final int index_plan = Random.opRndChoice(scope, priorities);
			resultStatement = temp_norm.get(index_plan);
		}

		iscurrentplaninstantaneous = false;
		if (resultStatement != null
				&& resultStatement.getNormStatement().getFacet(SimpleBdiArchitecture.INSTANTANEOUS) != null) {
			iscurrentplaninstantaneous =
					Cast.asBool(scope, resultStatement.getNormStatement().getInstantaneousExpression().value(scope));
		}

		return resultStatement;
	}

	/**
	 * Update life time predicates.
	 *
	 * @param scope
	 *            the scope
	 */
	protected void updateLifeTimePredicates(final IScope scope) {
		for (final MentalState mental : BdiUtils.getBase(scope, MentalStateKind.BELIEF)) { mental.isUpdated = false; }
		for (final MentalState mental : BdiUtils.getBase(scope, MentalStateKind.DESIRE)) { mental.isUpdated = false; }
		for (final MentalState mental : BdiUtils.getBase(scope, MentalStateKind.INTENTION)) { mental.isUpdated = false; }
		for (final MentalState mental : BdiUtils.getBase(scope, MentalStateKind.UNCERTAINTY)) { mental.isUpdated = false; }
		for (final MentalState mental : BdiUtils.getBase(scope, MentalStateKind.OBLIGATION)) { mental.isUpdated = false; }
		for (final MentalState mental : BdiUtils.getBase(scope, MentalStateKind.BELIEF)) { mental.updateLifetime(); }
		for (final MentalState mental : listBeliefsLifeTimeNull(scope)) { BdiUtils.removeBelief(scope, mental); }
		for (final MentalState mental : BdiUtils.getBase(scope, MentalStateKind.DESIRE)) { mental.updateLifetime(); }
		for (final MentalState mental : listDesiresLifeTimeNull(scope)) { BdiUtils.removeDesire(scope, mental); }
		for (final MentalState mental : BdiUtils.getBase(scope, MentalStateKind.INTENTION)) { mental.updateLifetime(); }
		for (final MentalState mental : listIntentionsLifeTimeNull(scope)) { BdiUtils.removeIntention(scope, mental); }
		for (final MentalState mental : BdiUtils.getBase(scope, MentalStateKind.UNCERTAINTY)) { mental.updateLifetime(); }
		for (final MentalState mental : listUncertaintyLifeTimeNull(scope)) {
			BdiUtils.removeUncertainty(scope, mental);
		}
		for (final MentalState mental : BdiUtils.getBase(scope, MentalStateKind.OBLIGATION)) { mental.updateLifetime(); }
		for (final MentalState mental : listObligationLifeTimeNull(scope)) { BdiUtils.removeObligation(scope, mental); }
	}

	/**
	 * List beliefs life time null.
	 *
	 * @param scope
	 *            the scope
	 * @return the list
	 */
	private List<MentalState> listBeliefsLifeTimeNull(final IScope scope) {
		final List<MentalState> tempPred = new ArrayList<>();
		for (final MentalState mental : BdiUtils.getBase(scope, MentalStateKind.BELIEF)) {
			if (mental.getLifeTime() == 0) { tempPred.add(mental); }
		}
		return tempPred;
	}

	/**
	 * List desires life time null.
	 *
	 * @param scope
	 *            the scope
	 * @return the list
	 */
	private List<MentalState> listDesiresLifeTimeNull(final IScope scope) {
		final List<MentalState> tempPred = new ArrayList<>();
		for (final MentalState mental : BdiUtils.getBase(scope, MentalStateKind.DESIRE)) {
			if (mental.getLifeTime() == 0) { tempPred.add(mental); }
		}
		return tempPred;
	}

	/**
	 * List intentions life time null.
	 *
	 * @param scope
	 *            the scope
	 * @return the list
	 */
	private List<MentalState> listIntentionsLifeTimeNull(final IScope scope) {
		final List<MentalState> tempPred = new ArrayList<>();
		for (final MentalState mental : BdiUtils.getBase(scope, MentalStateKind.INTENTION)) {
			if (mental.getLifeTime() == 0) { tempPred.add(mental); }
		}
		return tempPred;
	}

	/**
	 * List uncertainty life time null.
	 *
	 * @param scope
	 *            the scope
	 * @return the list
	 */
	private List<MentalState> listUncertaintyLifeTimeNull(final IScope scope) {
		final List<MentalState> tempPred = new ArrayList<>();
		for (final MentalState mental : BdiUtils.getBase(scope, MentalStateKind.UNCERTAINTY)) {
			if (mental.getLifeTime() == 0) { tempPred.add(mental); }
		}
		return tempPred;
	}

	/**
	 * List obligation life time null.
	 *
	 * @param scope
	 *            the scope
	 * @return the list
	 */
	private List<MentalState> listObligationLifeTimeNull(final IScope scope) {
		final List<MentalState> tempPred = new ArrayList<>();
		for (final MentalState mental : BdiUtils.getBase(scope, MentalStateKind.OBLIGATION)) {
			if (mental.getLifeTime() == 0) { tempPred.add(mental); }
		}
		return tempPred;
	}

	/**
	 * List executable plans.
	 *
	 * @param scope
	 *            the scope
	 * @return the list
	 */
	protected final List<SimpleBdiPlanStatement> listExecutablePlans(final IScope scope) {
		final List<SimpleBdiPlanStatement> plans = new ArrayList<>();
		final List<BDIPlan> plansCopy = new ArrayList(_plans);
		scope.getRandom().shuffleInPlace(plansCopy);
		for (final BDIPlan BDIPlanstatement : plansCopy) {
			final SimpleBdiPlanStatement statement = BDIPlanstatement.getPlanStatement();

			if (statement.getContextExpression() != null
					&& !Cast.asBool(scope, statement.getContextExpression().value(scope))) {
				continue;
			}
			if (currentIntention(scope) != null) {
				if (statement.getIntentionExpression() == null
						|| (Predicate) statement.getIntentionExpression().value(scope) == null
						|| ((Predicate) statement.getIntentionExpression().value(scope))
								.equalsIntentionPlan(currentIntention(scope).getPredicate())) {
					plans.add(statement);
				}
			}
		}
		return plans;
	}

	/**
	 * List executable norms.
	 *
	 * @param scope
	 *            the scope
	 * @return the list
	 */
	protected final List<NormStatement> listExecutableNorms(final IScope scope) {
		final List<NormStatement> norms = new ArrayList<>();
		final List<Norm> normsCopy = new ArrayList(_norms);
		scope.getRandom().shuffleInPlace(normsCopy);
		for (final Norm Normstatement : normsCopy) {
			final NormStatement statement = Normstatement.getNormStatement();

			if (statement.getContextExpression() != null
					&& !Cast.asBool(scope, statement.getContextExpression().value(scope))) {
				continue;
			}
			if (currentIntention(scope) != null) {
				if (statement.getIntentionExpression() != null
						&& statement.getIntentionExpression().value(scope) != null
						&& ((Predicate) statement.getIntentionExpression().value(scope))
								.equalsIntentionPlan(currentIntention(scope).getPredicate())) {
					norms.add(statement);
				}
				if (statement.getObligationExpression() != null
						&& statement.getObligationExpression().value(scope) != null
						&& ((Predicate) statement.getObligationExpression().value(scope))
								.equalsIntentionPlan(currentIntention(scope).getPredicate())) {
					norms.add(statement);
				}
			}
		}

		return norms;
	}

	/**
	 * Gets the thoughts.
	 *
	 * @param scope
	 *            the scope
	 * @return the thoughts
	 */
	public IList<String> getThoughts(final IScope scope) {
		final IAgent agent = getCurrentAgent(scope);
		final IList<String> thoughts = (IList<String>) lastThoughtsSlot.get(agent);
		return thoughts;
	}

	@setter (THINKING_CAPACITY)
	public void setThinkingCapacity(final IScope scope, final IAgent agent, final Integer capacity) {
		validateThinkingCapacity(scope, capacity);
		final IList<String> thoughts = (IList<String>) lastThoughtsSlot.get(agent);
		if (capacity == 0 || thoughts != null && thoughts.size() > capacity) {
			final IList<String> retained = GamaListFactory.create(Types.STRING);
			if (capacity > 0) retained.addAll(thoughts.subList(0, capacity));
			lastThoughtsSlot.set(agent, retained);
		}
		thinkingCapacitySlot.set(agent, capacity);
	}

	private static void validateThinkingCapacity(final IScope scope, final Integer capacity) {
		if (capacity == null || capacity < 0) {
			throw GamaRuntimeException.error("thinking_capacity must be a non-negative integer", scope);
		}
	}

	/**
	 * Adds the thoughts.
	 *
	 * @param scope
	 *            the scope
	 * @param think
	 *            the think
	 * @return the i list
	 */
	public IList<String> addThoughts(final IScope scope, final String think) {
		final IAgent agent = getCurrentAgent(scope);
		final Integer capacity = thinkingCapacitySlot.get(agent);
		validateThinkingCapacity(scope, capacity);
		final IList<String> thoughts = (IList<String>) lastThoughtsSlot.get(agent);
		final IList<String> newthoughts = GamaListFactory.create(Types.STRING);
		if (capacity > 0) {
			newthoughts.add(think);
			if (thoughts != null && !thoughts.isEmpty()) {
				newthoughts.addAll(thoughts.subList(0, Math.min(capacity - 1, thoughts.size())));
			}
		}
		lastThoughtsSlot.set(agent, newthoughts);
		return newthoughts;
	}

	private void removeIntention(final IScope scope, MentalState intention, boolean shouldRemoveFromIntentionBase) {
		final IList desbase = BdiUtils.getBase(scope, MentalStateKind.DESIRE);
		final IList intentionbase = BdiUtils.getBase(scope, MentalStateKind.INTENTION);
		desbase.remove(intention);
		intentionbase.remove(intention);
		if (shouldRemoveFromIntentionBase) {
			for (final MentalState statement : BdiUtils.getBase(scope, MentalStateKind.INTENTION)) {
				final List<MentalState> statementSubintention = statement.getPredicate().getSubintentions();
				if (statementSubintention != null && statementSubintention.contains(intention)) {
					statementSubintention.remove(intention);
				}
				final List<MentalState> statementOnHoldUntil = statement.getPredicate().getOnHoldUntil();
				if (statementOnHoldUntil != null && statementOnHoldUntil.contains(intention)) {
					statementOnHoldUntil.remove(intention);
				}
			}
		}
	}

	/**
	 * Test on hold.
	 *
	 * @param scope
	 *            the scope
	 * @param intention
	 *            the intention
	 * @return true, if successful
	 */
	public boolean testOnHold(final IScope scope, final MentalState intention) {

		if (intention == null) { return false; }
		if (intention.getPredicate() == null) { return false; }
		if (intention.onHoldUntil == null) { return false; }

		final IList desbase = BdiUtils.getBase(scope, MentalStateKind.DESIRE);

		final List<MentalState> onHoldPredicate = intention.getPredicate().onHoldUntil;
		if (intention.getPredicate().getValues() != null && onHoldPredicate != null) {
			if (intention.getPredicate().getValues().containsKey("and")) {
				if (onHoldPredicate.size() == 0) {
					removeIntention(scope, intention, true);
					return false;
				} else {
					return true;
				}
			}
			if (intention.getPredicate().getValues().containsKey("or")) {
				if (onHoldPredicate.size() <= 1) {
					if (desbase.contains(onHoldPredicate.get(0))) { desbase.remove(onHoldPredicate.get(0)); }
					removeIntention(scope, intention, onHoldPredicate.size() == 1);
					return false;
				} else {
					return true;
				}
			}
		}
		final List<MentalState> onHoldIntention = intention.onHoldUntil;
		if (!(onHoldIntention instanceof ArrayList)) { return false; }
		if (desbase.isEmpty()) { return false; }
		for (final MentalState subintention : onHoldIntention) { if (desbase.contains(subintention)) { return true; } }
		addThoughts(scope, "no more subintention for" + intention);
		/* Must remove the current plan to change for a new one */
		final IAgent agent = getCurrentAgent(scope);
		BDIPlan _persistentTask = currentPlanSlot.get(agent);
		_persistentTask = null;
		currentPlanSlot.set(agent, _persistentTask);
		return false;

	}

	/**
	 * Gets the plans.
	 *
	 * @param scope
	 *            the scope
	 * @return the plans
	 */
	@action (
			name = "get_plans",
			doc = @doc (
					value = "get the list of plans.",
					returns = "the list of BDI plans.",
					examples = { @example ("get_plans()") }))
	public IList<BDIPlan> getPlans(final IScope scope) {
		return GamaListFactory.wrap(Types.get(BDIPlanType.BDIPLANTYPE_ID), _plans);
	}

	/**
	 * Gets the plan.
	 *
	 * @param scope
	 *            the scope
	 * @return the plan
	 */
	@action (
			name = "get_plan",
			args = { @arg (
					name = "plan_name",
					type = IType.STRING,
					optional = false,
					doc = @doc ("the name of the plan to get")) },
			doc = @doc (
					value = "get the first plan with the given name",
					returns = "a BDIPlan",
					examples = { @example ("get_plan(name)") }))
	public BDIPlan getPlan(final IScope scope) {
		final String namePlan = scope.getTypedArgIfExists("plan_name", IType.STRING);
		for (final BDIPlan tempPlan : _plans) {
			if (tempPlan.getPlanStatement().getName().equals(namePlan)) { return tempPlan; }
		}
		return null;
	}

	/**
	 * Checks if is current plan.
	 *
	 * @param scope
	 *            the scope
	 * @return the boolean
	 */
	@action (
			name = "is_current_plan",
			args = { @arg (
					name = "plan_name",
					type = IType.STRING,
					optional = false,
					doc = @doc ("the name of the plan to test")) },
			doc = @doc (
					value = "tell if the current plan has the same name as tested",
					returns = "true if the current plan has the same name",
					examples = { @example ("is_current_plan(name)") }))
	public Boolean isCurrentPlan(final IScope scope) {
		final String namePlan = scope.getTypedArgIfExists("plan_name", IType.STRING);
		for (final BDIPlan tempPlan : _plans) {
			if (tempPlan.getPlanStatement().getName().equals(namePlan)) { return true; }
		}
		return false;
	}

	/**
	 * Gets the current plans.
	 *
	 * @param scope
	 *            the scope
	 * @return the current plans
	 */
	@action (
			name = "get_current_plan",
			doc = @doc (
					value = "get the current plan.",
					returns = "the current plans.",
					examples = { @example ("get_current_plan()") }))
	public BDIPlan getCurrentPlans(final IScope scope) {
		final IAgent agent = getCurrentAgent(scope);
		final BDIPlan result = currentPlanSlot.get(agent);
		return result;
	}

	/**
	 * Prim add belief.
	 *
	 * @param scope
	 *            the scope
	 * @return the boolean
	 * @throws GamaRuntimeException
	 *             the gama runtime exception
	 */
	@action (
			name = "add_belief",
			args = { @arg (
					name = PREDICATE,
					type = PredicateType.id,
					optional = true,
					doc = @doc ("predicate to add as a belief")),
					@arg (
							name = MentalState.STRENGTH,
							type = IType.FLOAT,
							optional = true,
							doc = @doc ("the stregth of the belief")),
					@arg (
							name = "lifetime",
							type = IType.INT,
							optional = true,
							doc = @doc ("the lifetime of the belief")) },
			doc = @doc (
					value = "add the predicate in the belief base.",
					returns = "true if it is added in the base.",
					examples = { @example ("") }))
	public Boolean primAddBelief(final IScope scope) throws GamaRuntimeException {
		final Predicate predicateDirect = scope.getTypedArgIfExists(PREDICATE, PredicateType.id);
		final Double stre = scope.getTypedArgIfExists(MentalState.STRENGTH, IType.FLOAT);
		final int life = scope.getTypedArgIfExists("lifetime", IType.INT, -1);
		MentalState tempState;
		if (predicateDirect != null) {
			tempState = MentalStateKind.BELIEF.create(predicateDirect);
		} else {
			tempState = MentalStateKind.BELIEF.create();
		}
		if (life > 0) { tempState.setLifeTime(life); }
		if (stre != null) { tempState.setStrength(stre); }
		tempState.setOwner(scope.getAgent());
		return BdiUtils.addBelief(scope, tempState);

	}

	/**
	 * Prim add directly belief.
	 *
	 * @param scope
	 *            the scope
	 * @return the boolean
	 * @throws GamaRuntimeException
	 *             the gama runtime exception
	 */
	@action (
			name = "add_directly_belief",
			args = { @arg (
					name = "belief",
					type = MentalStateType.id,
					optional = true,
					doc = @doc ("belief to add in th belief base")) },
			doc = @doc (
					value = "add the belief in the belief base.",
					returns = "true if it is added in the base.",
					examples = { @example ("") }))
	public Boolean primAddDirectlyBelief(final IScope scope) throws GamaRuntimeException {
		final MentalState predicateDirect = scope.getTypedArgIfExists("belief", MentalStateType.id);
		if (predicateDirect != null && MentalStateKind.BELIEF.matches(predicateDirect)) {
			predicateDirect.setOwner(scope.getAgent());
			return BdiUtils.addBelief(scope, predicateDirect);
		}
		return false;

	}

	/**
	 * Prim add belief mental state.
	 *
	 * @param scope
	 *            the scope
	 * @return the boolean
	 * @throws GamaRuntimeException
	 *             the gama runtime exception
	 */
	@action (
			name = "add_belief_mental_state",
			args = { @arg (
					name = SimpleBdiArchitecture.MENTAL_STATE,
					type = MentalStateType.id,
					optional = true,
					doc = @doc ("predicate to add as a belief")),
					@arg (
							name = MentalState.STRENGTH,
							type = IType.FLOAT,
							optional = true,
							doc = @doc ("the stregth of the belief")),
					@arg (
							name = "lifetime",
							type = IType.INT,
							optional = true,
							doc = @doc ("the lifetime of the belief")) },
			doc = @doc (
					value = "add the predicate in the belief base.",
					returns = "true if it is added in the base.",
					examples = { @example ("") }))
	public Boolean primAddBeliefMentalState(final IScope scope) throws GamaRuntimeException {
		final MentalState stateDirect =
				scope.getTypedArgIfExists(SimpleBdiArchitecture.MENTAL_STATE, MentalStateType.id);
		final Double stre = scope.getTypedArgIfExists(MentalState.STRENGTH, IType.FLOAT);
		final Integer life = scope.getTypedArgIfExists("lifetime", IType.INT);

		MentalState tempState = MentalStateKind.BELIEF.create(stateDirect);

		if (stre != null) { tempState.setStrength(stre); }
		if (life != null) { tempState.setLifeTime(life); }
		tempState.setOwner(scope.getAgent());
		return BdiUtils.addBelief(scope, tempState);

	}

	/**
	 * Prim add belief emotion.
	 *
	 * @param scope
	 *            the scope
	 * @return the boolean
	 * @throws GamaRuntimeException
	 *             the gama runtime exception
	 */
	// va déclencher les émotions happy_for, sorry_for, resentment et gloating
	@action (
			name = "add_belief_emotion",
			args = { @arg (
					name = "emotion",
					type = EmotionType.EMOTIONTYPE_ID,
					optional = true,
					doc = @doc ("emotion to add as a belief")),
					@arg (
							name = "strength",
							type = IType.FLOAT,
							optional = true,
							doc = @doc ("the stregth of the belief")),
					@arg (
							name = "lifetime",
							type = IType.INT,
							optional = true,
							doc = @doc ("the lifetime of the belief")) },
			doc = @doc (
					value = "add the belief about an emotion in the belief base.",
					returns = "true if it is added in the base.",
					examples = { @example ("") }))
	public Boolean primAddBeliefEmotion(final IScope scope) throws GamaRuntimeException {
		final Emotion stateDirect =
				(Emotion) (scope.hasArg("emotion") ? scope.getArg("emotion", EmotionType.EMOTIONTYPE_ID) : null);
		final Double stre = (Double) (scope.hasArg("strength") ? scope.getArg("strength", IType.FLOAT) : null);
		final int life = (int) (scope.hasArg("lifetime") ? scope.getArg("lifetime", IType.INT) : -1);
		MentalState tempState;
		if (stateDirect != null) {
			tempState = MentalStateKind.BELIEF.create(stateDirect);
		} else {
			tempState = MentalStateKind.BELIEF.create();
		}
		if (life > 0) { tempState.setLifeTime(life); }
		if (stre != null) { tempState.setStrength(stre); }
		tempState.setOwner(scope.getAgent());
		return BdiUtils.addBelief(scope, tempState);

	}

	/**
	 * Prim test belief.
	 *
	 * @param scope
	 *            the scope
	 * @return the boolean
	 * @throws GamaRuntimeException
	 *             the gama runtime exception
	 */
	@action (
			name = "has_belief",
			args = { @arg (
					name = PREDICATE,
					type = PredicateType.id,
					optional = true,
					doc = @doc ("predicate to check")) },
			doc = @doc (
					value = "check if the predicates is in the belief base.",
					returns = "true if it is in the base.",
					examples = { @example ("") }))
	public Boolean primTestBelief(final IScope scope) throws GamaRuntimeException {
		final Predicate predicateDirect =
				(Predicate) (scope.hasArg(PREDICATE) ? scope.getArg(PREDICATE, PredicateType.id) : null);
		final MentalState tempState = MentalStateKind.BELIEF.create(predicateDirect);
		if (predicateDirect != null) { return BdiUtils.hasBelief(scope, tempState); }
		return false;
	}

	/**
	 * Checks for belief name.
	 *
	 * @param scope
	 *            the scope
	 * @return the boolean
	 * @throws GamaRuntimeException
	 *             the gama runtime exception
	 */
	@action (
			name = "has_belief_with_name",
			args = { @arg (
					name = "belief_name",
					type = IType.STRING,
					optional = false,
					doc = @doc ("name of the predicate to check")) },
			doc = @doc (
					value = "check if the predicate is in the belief base.",
					returns = "true if it is in the base.",
					examples = { @example ("has_belief_with_name(\"has_water\")") }))
	public Boolean hasBeliefName(final IScope scope) throws GamaRuntimeException {
		final String predicateName = scope.getTypedArgIfExists(IKeyword.NAME, IType.STRING);
		if (predicateName != null) {
			final MentalState tempState = MentalStateKind.BELIEF.create(new Predicate(predicateName));
			return BdiUtils.hasBelief(scope, tempState);
		}
		return null;
	}

	/**
	 * Prim test belief mental state.
	 *
	 * @param scope
	 *            the scope
	 * @return the boolean
	 * @throws GamaRuntimeException
	 *             the gama runtime exception
	 */
	@action (
			name = "has_belief_mental_state",
			args = { @arg (
					name = SimpleBdiArchitecture.MENTAL_STATE,
					type = MentalStateType.id,
					optional = true,
					doc = @doc ("mental state to check")) },
			doc = @doc (
					value = "check if the mental state is in the belief base.",
					returns = "true if it is in the base.",
					examples = { @example ("") }))
	public Boolean primTestBeliefMentalState(final IScope scope) throws GamaRuntimeException {
		final MentalState predicateDirect =
				scope.<MentalState> getTypedArgIfExists(SimpleBdiArchitecture.MENTAL_STATE, MentalStateType.id);
		final MentalState tempState = MentalStateKind.BELIEF.create(predicateDirect);
		if (predicateDirect != null) { return BdiUtils.hasBelief(scope, tempState); }
		return false;
	}

	/**
	 * Gets the belief.
	 *
	 * @param scope
	 *            the scope
	 * @return the belief
	 * @throws GamaRuntimeException
	 *             the gama runtime exception
	 */
	@action (
			name = "get_belief",
			args = { @arg (
					name = PREDICATE,
					type = PredicateType.id,
					optional = false,
					doc = @doc ("predicate to get")) },
			doc = @doc (
					value = "return the belief about the predicate in the belief base (if several, returns the first one).",
					returns = "the belief about the predicate if it is in the base.",
					examples = { @example ("get_belief(new_predicate(\"has_water\", true))") }))
	public MentalState getBelief(final IScope scope) throws GamaRuntimeException {
		final Predicate predicateDirect = scope.getTypedArgIfExists(PREDICATE, PredicateType.id);
		if (predicateDirect == null) { return null; }
		for (final MentalState mental : BdiUtils.getBase(scope, MentalStateKind.BELIEF)) {
			if (mental.getPredicate() != null) {
				if (predicateDirect.equals(mental.getPredicate())) { return mental; }
				if (predicateDirect.equalsButNotTruth(mental.getPredicate())) { return mental; }
			}
		}
		return null;

	}

	/**
	 * Gets the belief mental state.
	 *
	 * @param scope
	 *            the scope
	 * @return the belief mental state
	 * @throws GamaRuntimeException
	 *             the gama runtime exception
	 */
	@action (
			name = "get_belief_mental_state",
			args = { @arg (
					name = SimpleBdiArchitecture.MENTAL_STATE,
					type = MentalStateType.id,
					optional = false,
					doc = @doc ("mental state to get")) },
			doc = @doc (
					value = "return the belief about the mental state in the belief base (if several, returns the first one).",
					returns = "the belief about the mental state if it is in the base.",
					examples = { @example ("get_belief(new_mental_state(\"Desire\", predicate1))") }))
	public MentalState getBeliefMentalState(final IScope scope) throws GamaRuntimeException {
		final MentalState predicateDirect =
				scope.getTypedArgIfExists(SimpleBdiArchitecture.MENTAL_STATE, MentalStateType.id);
		return BdiUtils.getBeliefMentalStateFromBase(scope, predicateDirect);
	}

	/**
	 * Gets the belief emotion.
	 *
	 * @param scope
	 *            the scope
	 * @return the belief emotion
	 * @throws GamaRuntimeException
	 *             the gama runtime exception
	 */
	@action (
			name = "get_belief_emotion",
			args = { @arg (
					name = SimpleBdiArchitecture.EMOTION,
					type = EmotionType.EMOTIONTYPE_ID,
					optional = false,
					doc = @doc ("emotion about which the belief to get is")) },
			doc = @doc (
					value = "return the belief about the emotion in the belief base (if several, returns the first one).",
					returns = "the belief about the emotion if it is in the base.",
					examples = { @example ("get_belief(new_mental_state(\"Desire\", predicate1))") }))
	public MentalState getBeliefEmotion(final IScope scope) throws GamaRuntimeException {
		final Emotion predicateDirect =
				scope.getTypedArgIfExists(SimpleBdiArchitecture.EMOTION, EmotionType.EMOTIONTYPE_ID);
		if (predicateDirect != null) {
			for (final MentalState mental : BdiUtils.getBase(scope, MentalStateKind.BELIEF)) {
				if (mental.getMentalState() != null) {
					if (predicateDirect.equals(mental.getEmotion())) { return mental; }
				}
			}

		}
		return null;

	}

	/**
	 * Gets the belief name.
	 *
	 * @param scope
	 *            the scope
	 * @return the belief name
	 * @throws GamaRuntimeException
	 *             the gama runtime exception
	 */
	@action (
			name = "get_belief_with_name",
			args = { @arg (
					name = "belief_name",
					type = IType.STRING,
					optional = false,
					doc = @doc ("name of the predicate to check")) },
			doc = @doc (
					value = "get the predicate in the belief base (if several, returns the first one).",
					returns = "the predicate if it is in the base.",
					examples = { @example ("get_belief_with_name(\"has_water\")") }))
	public MentalState getBeliefName(final IScope scope) throws GamaRuntimeException {
		final String predicateName = scope.<String> getTypedArg("belief_name", IType.STRING);
		return BdiUtils.findByName(scope, MentalStateKind.BELIEF, predicateName);
	}

	/**
	 * Gets the beliefs name.
	 *
	 * @param scope
	 *            the scope
	 * @return the beliefs name
	 * @throws GamaRuntimeException
	 *             the gama runtime exception
	 */
	@action (
			name = "get_beliefs_with_name",
			args = { @arg (
					name = "belief_name",
					type = IType.STRING,
					optional = false,
					doc = @doc ("name of the predicates to check")) },
			doc = @doc (
					value = "get the list of predicates in the belief base with the given name.",
					returns = "the list of beliefs (mental state).",
					examples = { @example ("get_belief(\"has_water\")") }))
	public IList<MentalState> getBeliefsName(final IScope scope) throws GamaRuntimeException {
		final String predicateName = scope.<String> getTypedArgIfExists("belief_name", IType.STRING);
		final IList<MentalState> predicates = GamaListFactory.create();
		if (predicateName != null) {
			for (final MentalState mental : BdiUtils.getBase(scope, MentalStateKind.BELIEF)) {
				if (mental.getPredicate() != null && predicateName.equals(mental.getPredicate().getName())) {
					predicates.add(mental);
				}
			}
		}
		return predicates;
	}

	/**
	 * Gets the beliefs.
	 *
	 * @param scope
	 *            the scope
	 * @return the beliefs
	 * @throws GamaRuntimeException
	 *             the gama runtime exception
	 */
	@action (
			name = "get_beliefs",
			args = { @arg (
					name = PREDICATE,
					type = PredicateType.id,
					optional = false,
					doc = @doc ("predicate to check")) },
			doc = @doc (
					value = "get the list of predicates in the belief base",
					returns = "the list of beliefs (mental state).",
					examples = { @example ("get_beliefs(\"has_water\")") }))
	public IList<MentalState> getBeliefs(final IScope scope) throws GamaRuntimeException {
		final Predicate predicateDirect = scope.<Predicate> getTypedArgIfExists(PREDICATE, PredicateType.id);
		final IList<MentalState> predicates = GamaListFactory.create();
		if (predicateDirect != null) {
			for (final MentalState mental : BdiUtils.getBase(scope, MentalStateKind.BELIEF)) {
				if (mental.getPredicate() != null) {
					if (predicateDirect.equals(mental.getPredicate())) { predicates.add(mental); }
					if (predicateDirect.equalsButNotTruth(mental.getPredicate())) { predicates.add(mental); }
				}
			}
		}
		return predicates;
	}

	/**
	 * Gets the beliefs mental state.
	 *
	 * @param scope
	 *            the scope
	 * @return the beliefs mental state
	 * @throws GamaRuntimeException
	 *             the gama runtime exception
	 */
	@action (
			name = "get_beliefs_metal_state",
			args = { @arg (
					name = SimpleBdiArchitecture.MENTAL_STATE,
					type = MentalStateType.id,
					optional = false,
					doc = @doc ("mental state to check")) },
			doc = @doc (
					value = "get the list of bliefs in the belief base containing the mental state",
					returns = "the list of beliefs (mental state).",
					examples = { @example ("get_beliefs_mental_state(\"has_water\")") }))
	public IList<MentalState> getBeliefsMentalState(final IScope scope) throws GamaRuntimeException {
		final MentalState predicateDirect =
				scope.<MentalState> getTypedArgIfExists(SimpleBdiArchitecture.MENTAL_STATE, MentalStateType.id);
		final IList<MentalState> predicates = GamaListFactory.create();
		if (predicateDirect != null) {
			for (final MentalState mental : BdiUtils.getBase(scope, MentalStateKind.BELIEF)) {
				if (mental.getMentalState() != null) {
					if (predicateDirect.equals(mental.getMentalState())) { predicates.add(mental); }
				}
			}
		}
		return predicates;
	}

	/**
	 * Iscurrent intention.
	 *
	 * @param scope
	 *            the scope
	 * @return the boolean
	 * @throws GamaRuntimeException
	 *             the gama runtime exception
	 */
	@action (
			name = "is_current_intention",
			args = { @arg (
					name = PREDICATE,
					type = PredicateType.id,
					optional = false,
					doc = @doc ("predicate to check")) },
			doc = @doc (
					value = "check if the predicates is the current intention (last entry of intention base).",
					returns = "true if it is in the base.",
					examples = { @example ("") }))
	public Boolean iscurrentIntention(final IScope scope) throws GamaRuntimeException {
		final Predicate predicateDirect = scope.<Predicate> getTypedArgIfExists(PREDICATE, PredicateType.id);
		final Predicate currentIntention;
		if (currentIntention(scope) != null) {
			currentIntention = currentIntention(scope).getPredicate();
		} else {
			currentIntention = null;
		}

		if (predicateDirect != null && currentIntention != null) { return predicateDirect.equals(currentIntention); }

		return false;
	}

	/**
	 * Iscurrent intention mental state.
	 *
	 * @param scope
	 *            the scope
	 * @return the boolean
	 * @throws GamaRuntimeException
	 *             the gama runtime exception
	 */
	@action (
			name = "is_current_intention_mental_state",
			args = { @arg (
					name = SimpleBdiArchitecture.MENTAL_STATE,
					type = MentalStateType.id,
					optional = false,
					doc = @doc ("mental state to check")) },
			doc = @doc (
					value = "check if the mental state is the current intention (last entry of intention base).",
					returns = "true if it is in the base.",
					examples = { @example ("") }))
	public Boolean iscurrentIntentionMentalState(final IScope scope) throws GamaRuntimeException {
		final MentalState predicateDirect =
				scope.<MentalState> getTypedArgIfExists(SimpleBdiArchitecture.MENTAL_STATE, MentalStateType.id);
		final MentalState currentIntention = currentIntention(scope).getMentalState();

		if (predicateDirect != null && currentIntention != null) { return predicateDirect.equals(currentIntention); }

		return false;
	}

	/**
	 * Current intention.
	 *
	 * @param scope
	 *            the scope
	 * @return the mental state
	 * @throws GamaRuntimeException
	 *             the gama runtime exception
	 */
	@action (
			name = "get_current_intention",
			doc = @doc (
					value = "returns the current intention (last entry of intention base).",
					returns = "the current intention",
					examples = { @example ("") }))
	public MentalState currentIntention(final IScope scope) throws GamaRuntimeException {
		final IList<MentalState> intentionBase = BdiUtils.getBase(scope, MentalStateKind.INTENTION);
		if (intentionBase == null) { return null; }
		if (!intentionBase.isEmpty()) { return intentionBase.lastValue(scope); }
		return null;
	}

	/**
	 * Prim test desire.
	 *
	 * @param scope
	 *            the scope
	 * @return the boolean
	 * @throws GamaRuntimeException
	 *             the gama runtime exception
	 */
	@action (
			name = "has_desire",
			args = { @arg (
					name = PREDICATE,
					type = PredicateType.id,
					optional = true,
					doc = @doc ("predicate to check")) },
			doc = @doc (
					value = "check if the predicates is in the desire base.",
					returns = "true if it is in the base.",
					examples = { @example ("") }))
	public Boolean primTestDesire(final IScope scope) throws GamaRuntimeException {
		final Predicate predicateDirect = scope.<Predicate> getTypedArgIfExists(PREDICATE, PredicateType.id);
		if (predicateDirect != null) {
			final MentalState temp = MentalStateKind.DESIRE.create(predicateDirect);
			return BdiUtils.getBase(scope, MentalStateKind.DESIRE).contains(temp);
		}
		return false;
	}

	/**
	 * Checks for desire name.
	 *
	 * @param scope
	 *            the scope
	 * @return the boolean
	 * @throws GamaRuntimeException
	 *             the gama runtime exception
	 */
	@action (
			name = "has_desire_with_name",
			args = { @arg (
					name = "desire_name",
					type = IType.STRING,
					optional = false,
					doc = @doc ("name of the predicate to check")) },
			doc = @doc (
					value = "check if the prediate is in the desire base.",
					returns = "true if it is in the base.",
					examples = { @example ("has_desire_with_name(\"has_water\")") }))
	public Boolean hasDesireName(final IScope scope) throws GamaRuntimeException {
		final String predicateName = scope.<String> getTypedArgIfExists("desire_name", IType.STRING);
		if (predicateName != null) {
			final MentalState tempState = MentalStateKind.DESIRE.create(new Predicate(predicateName));
			return BdiUtils.hasDesire(scope, tempState);
		}
		return null;
	}

	/**
	 * Prim test desire mental state.
	 *
	 * @param scope
	 *            the scope
	 * @return the boolean
	 * @throws GamaRuntimeException
	 *             the gama runtime exception
	 */
	@action (
			name = "has_desire_mental_state",
			args = { @arg (
					name = SimpleBdiArchitecture.MENTAL_STATE,
					type = MentalStateType.id,
					optional = true,
					doc = @doc ("mental state to check")) },
			doc = @doc (
					value = "check if the mental state is in the desire base.",
					returns = "true if it is in the base.",
					examples = { @example ("") }))
	public Boolean primTestDesireMentalState(final IScope scope) throws GamaRuntimeException {
		final MentalState predicateDirect =
				scope.<MentalState> getTypedArgIfExists(SimpleBdiArchitecture.MENTAL_STATE, MentalStateType.id);
		if (predicateDirect != null) {
			final MentalState temp = MentalStateKind.DESIRE.create(predicateDirect);
			return BdiUtils.getBase(scope, MentalStateKind.DESIRE).contains(temp);
		}
		return false;
	}

	/**
	 * Prim on hold intention.
	 *
	 * @param scope
	 *            the scope
	 * @return the boolean
	 * @throws GamaRuntimeException
	 *             the gama runtime exception
	 */
	@action (
			name = "current_intention_on_hold",
			args = { @arg (
					name = "until",
					type = IType.NONE,
					optional = true,
					doc = @doc ("the current intention is put on hold (fited plan are not considered) until specific condition is reached. Can be an expression (which will be tested), a list (of subintentions), or nil (by default the condition will be the current list of subintentions of the intention)")) },

			doc = @doc (
					value = "puts the current intention on hold until the specified condition is reached or all subintentions are reached (not in desire base anymore).",
					returns = "true if it is in the base.",
					examples = { @example ("") }))
	public Boolean primOnHoldIntention(final IScope scope) throws GamaRuntimeException {
		MentalState predicate = null;
		if (currentIntention(scope) != null) { predicate = currentIntention(scope); }
		if (predicate != null) {
			final Predicate until = scope.getTypedArgIfExists("until", PredicateType.id);
			if (until == null) {
				final List<MentalState> subintention = predicate.subintentions;
				if (subintention != null && !subintention.isEmpty()) { predicate.onHoldUntil = subintention; }
			} else {
				if (predicate.onHoldUntil == null) {
					predicate.onHoldUntil = GamaListFactory.create(Types.get(MentalStateType.id));
				}
				if (predicate.getSubintentions() == null) {
					predicate.subintentions = GamaListFactory.create(Types.get(MentalStateType.id));
				}
				final MentalState tempState = MentalStateKind.INTENTION.create(predicate.getPredicate());
				final MentalState tempUntil = MentalStateKind.DESIRE.create(until);
				tempUntil.setSuperIntention(tempState);
				predicate.onHoldUntil.add(tempUntil);
				predicate.getSubintentions().add(tempUntil);
				BdiUtils.addToBase(scope, tempUntil, DESIRE_BASE);
			}
		}
		return true;
	}

	/**
	 * Adds the sub intention.
	 *
	 * @param scope
	 *            the scope
	 * @return the boolean
	 * @throws GamaRuntimeException
	 *             the gama runtime exception
	 */
	@action (
			name = "add_subintention",
			args = { @arg (
					name = PREDICATE,
					type = MentalStateType.id,
					optional = false,
					doc = @doc ("the intention that receives the sub_intention")),
					@arg (
							name = PREDICATE_SUBINTENTION,
							type = PredicateType.id,
							optional = false,
							doc = @doc ("the predicate to add as a subintention to the intention")),
					@arg (
							name = "add_as_desire",
							type = IType.BOOL,
							optional = true,
							doc = @doc ("add the subintention as a desire as well (by default, false) ")) },
			doc = @doc (
					value = "adds the predicates in the desire base.",
					returns = "true if it is in the base.",
					examples = { @example ("") }))
	public Boolean addSubIntention(final IScope scope) throws GamaRuntimeException {
		final MentalState predicate = scope.<MentalState> getTypedArgIfExists(PREDICATE, MentalStateType.id);
		final Predicate subpredicate = scope.<Predicate> getTypedArgIfExists(PREDICATE_SUBINTENTION, PredicateType.id);

		if (predicate == null || subpredicate == null) { return false; }
		final boolean addAsDesire = scope.<Boolean> getTypedArgIfExists("add_as_desire", IType.BOOL, false);
		MentalState superState = null;
		for (final MentalState mental : BdiUtils.getBase(scope, MentalStateKind.INTENTION)) {
			if (mental != null && predicate.equals(mental)) {
				superState = mental;
				break;
			}
		}
		if (superState == null) { return false; }

		if (predicate.getSubintentions() == null) {
			predicate.subintentions = GamaListFactory.create(Types.get(MentalStateType.id));
		}
		final MentalState subState = MentalStateKind.DESIRE.create(subpredicate);
		subpredicate.setSuperIntention(superState);
		predicate.getSubintentions().add(subState);
		subState.strength = superState.strength;
		if (addAsDesire) { BdiUtils.addToBase(scope, subState, DESIRE_BASE); }
		return true;
	}

	/**
	 * Prim add desire.
	 *
	 * @param scope
	 *            the scope
	 * @return the boolean
	 * @throws GamaRuntimeException
	 *             the gama runtime exception
	 */
	@action (
			name = "add_desire",
			args = { @arg (
					name = PREDICATE,
					type = PredicateType.id,
					optional = true,
					doc = @doc ("predicate to add as a desire")),
					@arg (
							name = MentalState.STRENGTH,
							type = IType.FLOAT,
							optional = true,
							doc = @doc ("the stregth of the belief")),
					@arg (
							name = "lifetime",
							type = IType.INT,
							optional = true,
							doc = @doc ("the lifetime of the belief")),
					@arg (
							name = PREDICATE_TODO,
							type = PredicateType.id,
							optional = true,
							doc = @doc ("add the desire as a subintention of this parameter")), },
			doc = @doc (
					value = "adds the predicates is in the desire base.",
					returns = "true if it is in the base.",
					examples = { @example ("") }))
	public Boolean primAddDesire(final IScope scope) throws GamaRuntimeException {
		final Predicate predicateDirect = scope.<Predicate> getTypedArgIfExists(PREDICATE, PredicateType.id);
		final Double stre = scope.<Double> getTypedArgIfExists(MentalState.STRENGTH, IType.FLOAT);
		final int life = scope.<Integer> getTypedArgIfExists("lifetime", IType.INT, -1);
		if (predicateDirect != null) {
			final Predicate superpredicate = scope.<Predicate> getTypedArgIfExists(PREDICATE_TODO, PredicateType.id);
			final MentalState tempPred = MentalStateKind.DESIRE.create(predicateDirect);
			final MentalState tempSuper = MentalStateKind.INTENTION.create(superpredicate);
			if (stre != null) { tempPred.setStrength(stre); }
			if (life > 0) { tempPred.setLifeTime(life); }
			tempPred.setOwner(scope.getAgent());
			return BdiUtils.addDesire(scope, tempSuper, tempPred);
		}
		return false;
	}

	/**
	 * Prim add directly desire.
	 *
	 * @param scope
	 *            the scope
	 * @return the boolean
	 * @throws GamaRuntimeException
	 *             the gama runtime exception
	 */
	@action (
			name = "add_directly_desire",
			args = { @arg (
					name = "desire",
					type = MentalStateType.id,
					optional = true,
					doc = @doc ("desire to add in th belief base")) },
			doc = @doc (
					value = "add the desire in the desire base.",
					returns = "true if it is added in the base.",
					examples = { @example ("") }))
	public Boolean primAddDirectlyDesire(final IScope scope) throws GamaRuntimeException {
		final MentalState predicateDirect = scope.<MentalState> getTypedArgIfExists("desire", MentalStateType.id);
		if (predicateDirect != null && MentalStateKind.DESIRE.matches(predicateDirect)) {
			predicateDirect.setOwner(scope.getAgent());
			return BdiUtils.addDesire(scope, null, predicateDirect);
		}
		return false;

	}

	/**
	 * Prim add desire mental state.
	 *
	 * @param scope
	 *            the scope
	 * @return the boolean
	 * @throws GamaRuntimeException
	 *             the gama runtime exception
	 */
	@action (
			name = "add_desire_mental_state",
			args = { @arg (
					name = SimpleBdiArchitecture.MENTAL_STATE,
					type = MentalStateType.id,
					optional = true,
					doc = @doc ("mental_state to add as a desire")),
					@arg (
							name = MentalState.STRENGTH,
							type = IType.FLOAT,
							optional = true,
							doc = @doc ("the stregth of the desire")),
					@arg (
							name = "lifetime",
							type = IType.INT,
							optional = true,
							doc = @doc ("the lifetime of the desire")),
					@arg (
							name = PREDICATE_TODO,
							type = PredicateType.id,
							optional = true,
							doc = @doc ("add the desire as a subintention of this parameter")), },
			doc = @doc (
					value = "adds the mental state is in the desire base.",
					returns = "true if it is in the base.",
					examples = { @example ("") }))
	public Boolean primAddDesireMentalState(final IScope scope) throws GamaRuntimeException {
		final MentalState stateDirect =
				scope.<MentalState> getTypedArgIfExists(SimpleBdiArchitecture.MENTAL_STATE, MentalStateType.id);
		final Double stre = scope.<Double> getTypedArgIfExists(MentalState.STRENGTH, IType.FLOAT);
		final int life = scope.<Integer> getTypedArgIfExists("lifetime", IType.INT, -1);
		if (stateDirect != null) {
			final Predicate superpredicate = scope.<Predicate> getTypedArgIfExists(PREDICATE_TODO, PredicateType.id);
			final MentalState tempPred = MentalStateKind.DESIRE.create(stateDirect);
			final MentalState tempSuper = MentalStateKind.INTENTION.create(superpredicate);
			if (stre != null) { tempPred.setStrength(stre); }
			if (life > 0) { tempPred.setLifeTime(life); }
			tempPred.setOwner(scope.getAgent());
			return BdiUtils.addDesire(scope, tempSuper, tempPred);
		}

		return false;
	}

	/**
	 * Prim add desire emotion.
	 *
	 * @param scope
	 *            the scope
	 * @return the boolean
	 * @throws GamaRuntimeException
	 *             the gama runtime exception
	 */
	@action (
			name = "add_desire_emotion",
			args = { @arg (
					name = SimpleBdiArchitecture.EMOTION,
					type = EmotionType.EMOTIONTYPE_ID,
					optional = true,
					doc = @doc ("emotion to add as a desire")),
					@arg (
							name = MentalState.STRENGTH,
							type = IType.FLOAT,
							optional = true,
							doc = @doc ("the stregth of the desire")),
					@arg (
							name = "lifetime",
							type = IType.INT,
							optional = true,
							doc = @doc ("the lifetime of the desire")),
					@arg (
							name = PREDICATE_TODO,
							type = PredicateType.id,
							optional = true,
							doc = @doc ("add the desire as a subintention of this parameter")), },
			doc = @doc (
					value = "adds the emotion in the desire base.",
					returns = "true if it is in the base.",
					examples = { @example ("") }))
	public Boolean primAddDesireEmotion(final IScope scope) throws GamaRuntimeException {
		final Emotion stateDirect = scope.getTypedArgIfExists("emotion", EmotionType.EMOTIONTYPE_ID);
		final Double stre = scope.getTypedArgIfExists(MentalState.STRENGTH, IType.FLOAT);
		final int life = scope.<Integer> getTypedArgIfExists("lifetime", IType.INT, -1);
		if (stateDirect != null) {
			final Predicate superpredicate = scope.getTypedArgIfExists(PREDICATE_TODO, PredicateType.id);
			final MentalState tempPred = MentalStateKind.DESIRE.create(stateDirect);
			final MentalState tempSuper = MentalStateKind.INTENTION.create(superpredicate);
			if (stre != null) { tempPred.setStrength(stre); }
			if (life > 0) { tempPred.setLifeTime(life); }
			tempPred.setOwner(scope.getAgent());
			return BdiUtils.addDesire(scope, tempSuper, tempPred);
		}

		return false;
	}

	/**
	 * Gets the desire.
	 *
	 * @param scope
	 *            the scope
	 * @return the desire
	 * @throws GamaRuntimeException
	 *             the gama runtime exception
	 */
	@action (
			name = "get_desire",
			args = { @arg (
					name = PREDICATE,
					type = PredicateType.id,
					optional = false,
					doc = @doc ("predicate to check")) },
			doc = @doc (
					value = "get the predicates is in the desire base (if several, returns the first one).",
					returns = "the predicate if it is in the base.",
					examples = { @example ("get_desire(new_predicate(\"has_water\", true))") }))
	public MentalState getDesire(final IScope scope) throws GamaRuntimeException {
		final Predicate predicateDirect = scope.getTypedArgIfExists(PREDICATE, PredicateType.id);
		return BdiUtils.findByPredicate(scope, MentalStateKind.DESIRE, predicateDirect);
	}

	/**
	 * Gets the desire mental state.
	 *
	 * @param scope
	 *            the scope
	 * @return the desire mental state
	 * @throws GamaRuntimeException
	 *             the gama runtime exception
	 */
	@action (
			name = "get_desire_mental_state",
			args = { @arg (
					name = SimpleBdiArchitecture.MENTAL_STATE,
					type = MentalStateType.id,
					optional = false,
					doc = @doc ("mental state to check")) },
			doc = @doc (
					value = "get the mental state is in the desire base (if several, returns the first one).",
					returns = "the predicate if it is in the base.",
					examples = { @example ("get_desire(new_predicate(\"has_water\", true))") }))
	public MentalState getDesireMentalState(final IScope scope) throws GamaRuntimeException {
		final MentalState predicateDirect =
				scope.getTypedArgIfExists(SimpleBdiArchitecture.MENTAL_STATE, MentalStateType.id);
		if (predicateDirect != null) {
			for (final MentalState mental : BdiUtils.getBase(scope, MentalStateKind.DESIRE)) {
				if (mental.getMentalState() != null && predicateDirect.equals(mental.getMentalState())) {
					return mental;
				}
			}
		}
		return null;
	}

	/**
	 * Gets the desires.
	 *
	 * @param scope
	 *            the scope
	 * @return the desires
	 * @throws GamaRuntimeException
	 *             the gama runtime exception
	 */
	@action (
			name = "get_desires",
			args = { @arg (
					name = PREDICATE,
					type = PredicateType.id,
					optional = false,
					doc = @doc ("name of the predicates to check")) },
			doc = @doc (
					value = "get the list of predicates is in the desire base",
					returns = "the list of deires.",
					examples = { @example ("get_desires(\"has_water\")") }))
	public IList<MentalState> getDesires(final IScope scope) throws GamaRuntimeException {
		final Predicate predicateDirect = scope.getTypedArgIfExists(PREDICATE, PredicateType.id);
		final IList<MentalState> predicates = GamaListFactory.create();
		if (predicateDirect != null) {
			for (final MentalState mental : BdiUtils.getBase(scope, MentalStateKind.DESIRE)) {
				if (mental.getPredicate() != null && predicateDirect.equals(mental.getPredicate())) {
					predicates.add(mental);
				}
			}
		}
		return predicates;
	}

	/**
	 * Gets the desires mental state.
	 *
	 * @param scope
	 *            the scope
	 * @return the desires mental state
	 * @throws GamaRuntimeException
	 *             the gama runtime exception
	 */
	@action (
			name = "get_desires_mental_state",
			args = { @arg (
					name = SimpleBdiArchitecture.MENTAL_STATE,
					type = MentalStateType.id,
					optional = false,
					doc = @doc ("name of the mental states to check")) },
			doc = @doc (
					value = "get the list of mental states is in the desire base",
					returns = "the list of mental states.",
					examples = { @example ("get_desires_mental_state(\"Belief\",predicte1)") }))
	public IList<MentalState> getDesiresMentalState(final IScope scope) throws GamaRuntimeException {
		final MentalState predicateDirect =
				scope.getTypedArgIfExists(SimpleBdiArchitecture.MENTAL_STATE, MentalStateType.id);
		final IList<MentalState> predicates = GamaListFactory.create();
		if (predicateDirect != null) {
			for (final MentalState mental : BdiUtils.getBase(scope, MentalStateKind.DESIRE)) {
				if (mental.getMentalState() != null && predicateDirect.equals(mental.getMentalState())) {
					predicates.add(mental);
				}
			}
		}
		return predicates;
	}

	/**
	 * Gets the desire name.
	 *
	 * @param scope
	 *            the scope
	 * @return the desire name
	 * @throws GamaRuntimeException
	 *             the gama runtime exception
	 */
	@action (
			name = "get_desire_with_name",
			args = { @arg (
					name = "desire_name",
					type = IType.STRING,
					optional = false,
					doc = @doc ("name of the predicate to check")) },
			doc = @doc (
					value = "get the predicates is in the belief base (if several, returns the first one).",
					returns = "the predicate if it is in the base.",
					examples = { @example ("get_desire_with_name(\"has_water\")") }))
	public MentalState getDesireName(final IScope scope) throws GamaRuntimeException {
		final String predicateName = scope.getTypedArgIfExists("desire_name", IType.STRING);
		return BdiUtils.findByName(scope, MentalStateKind.DESIRE, predicateName);
	}

	/**
	 * Gets the desires name.
	 *
	 * @param scope
	 *            the scope
	 * @return the desires name
	 * @throws GamaRuntimeException
	 *             the gama runtime exception
	 */
	@action (
			name = "get_desires_with_name",
			args = { @arg (
					name = "desire_name",
					type = IType.STRING,
					optional = false,
					doc = @doc ("name of the predicates to check")) },
			doc = @doc (
					value = "get the list of predicates is in the belief base with the given name.",
					returns = "the list of predicates.",
					examples = { @example ("get_belief(\"has_water\")") }))
	public List<MentalState> getDesiresName(final IScope scope) throws GamaRuntimeException {
		final String predicateName = scope.getTypedArgIfExists("desire_name", IType.STRING);
		final List<MentalState> predicates = GamaListFactory.create();
		if (predicateName != null) {
			for (final MentalState mental : BdiUtils.getBase(scope, MentalStateKind.DESIRE)) {
				if (mental.getPredicate() != null && predicateName.equals(mental.getPredicate().getName())) {
					predicates.add(mental);
				}
			}
		}
		return predicates;
	}

	/**
	 * Prim remove belief.
	 *
	 * @param scope
	 *            the scope
	 * @return the boolean
	 * @throws GamaRuntimeException
	 *             the gama runtime exception
	 */
	@action (
			name = "remove_belief",
			args = { @arg (
					name = PREDICATE,
					type = PredicateType.id,
					optional = true,
					doc = @doc ("predicate to remove")) },
			doc = @doc (
					value = "removes the predicate from the belief base.",
					returns = "true if it is in the base.",
					examples = { @example ("") }))
	public Boolean primRemoveBelief(final IScope scope) throws GamaRuntimeException {
		final Predicate predicateDirect =
				(Predicate) (scope.hasArg(PREDICATE) ? scope.getArg(PREDICATE, PredicateType.id) : null);
		if (predicateDirect != null) {
			final MentalState temp = MentalStateKind.BELIEF.create(predicateDirect);
			return BdiUtils.removeBelief(scope, temp);
		}
		return false;
	}

	/**
	 * Prim remove belief mental state.
	 *
	 * @param scope
	 *            the scope
	 * @return the boolean
	 * @throws GamaRuntimeException
	 *             the gama runtime exception
	 */
	@action (
			name = "remove_belief_mental_state",
			args = { @arg (
					name = SimpleBdiArchitecture.MENTAL_STATE,
					type = MentalStateType.id,
					optional = true,
					doc = @doc ("mental state to remove")) },
			doc = @doc (
					value = "removes the mental state from the belief base.",
					returns = "true if it is in the base.",
					examples = { @example ("") }))
	public Boolean primRemoveBeliefMentalState(final IScope scope) throws GamaRuntimeException {
		final MentalState predicateDirect =
				scope.getTypedArgIfExists(SimpleBdiArchitecture.MENTAL_STATE, MentalStateType.id);
		if (predicateDirect != null) {
			final MentalState temp = MentalStateKind.BELIEF.create(predicateDirect);
			return BdiUtils.removeBelief(scope, temp);
		}
		return false;
	}

	/**
	 * Prim place belief.
	 *
	 * @param scope
	 *            the scope
	 * @return the boolean
	 * @throws GamaRuntimeException
	 *             the gama runtime exception
	 */
	@action (
			name = "replace_belief",
			args = { @arg (
					name = "old_predicate",
					type = PredicateType.id,
					optional = false,
					doc = @doc ("predicate to remove")),
					@arg (
							name = PREDICATE,
							type = PredicateType.id,
							optional = false,
							doc = @doc ("predicate to add")) },
			doc = @doc (
					value = "replace the old predicate by the new one.",
					returns = "true if the old predicate is in the base.",
					examples = { @example ("") }))
	public Boolean primPlaceBelief(final IScope scope) throws GamaRuntimeException {
		final Predicate oldPredicate = scope.getTypedArgIfExists("old_predicate", PredicateType.id);
		boolean ok = true;
		if (oldPredicate != null) {
			ok = BdiUtils.getBase(scope, MentalStateKind.BELIEF).remove(MentalStateKind.BELIEF.create(oldPredicate));
		} else {
			ok = false;
		}
		final Predicate newPredicate = scope.getTypedArgIfExists(PREDICATE, PredicateType.id);
		if (newPredicate == null) { return ok; }

		final MentalState temp = MentalStateKind.BELIEF.create(newPredicate);
		// Predicate current_intention = currentIntention(scope);
		if (BdiUtils.getBase(scope, MentalStateKind.INTENTION)
				.contains(MentalStateKind.INTENTION.create(newPredicate))) {
			BdiUtils.removeFromBase(scope, temp, DESIRE_BASE);
			BdiUtils.removeFromBase(scope, temp, INTENTION_BASE);
		}
		if (BdiUtils.getBase(scope, MentalStateKind.DESIRE)
				.contains(MentalStateKind.DESIRE.create(newPredicate))) {
			BdiUtils.removeFromBase(scope, temp, DESIRE_BASE);
		}
		for (final MentalState statement : BdiUtils.getBase(scope, MentalStateKind.INTENTION)) {
			if (statement.getPredicate() != null) {
				final List<MentalState> statementSubintention = statement.getPredicate().getSubintentions();
				if (statementSubintention != null) {
					if (statementSubintention.contains(temp)) { statementSubintention.remove(temp); }
				}
				final List<MentalState> statementOnHoldUntil = statement.getPredicate().getOnHoldUntil();
				if (statementOnHoldUntil != null) {
					if (statementOnHoldUntil.contains(temp)) { statementOnHoldUntil.remove(temp); }
				}
			}
		}
		return BdiUtils.addToBase(scope, temp, BELIEF_BASE);
	}

	/**
	 * Prim remove desire.
	 *
	 * @param scope
	 *            the scope
	 * @return the boolean
	 * @throws GamaRuntimeException
	 *             the gama runtime exception
	 */
	@action (
			name = "remove_desire",
			args = { @arg (
					name = PREDICATE,
					type = PredicateType.id,
					optional = true,
					doc = @doc ("predicate to remove from desire base")) },
			doc = @doc (
					value = "removes the predicates from the desire base.",
					returns = "true if it is in the base.",
					examples = { @example ("") }))
	public Boolean primRemoveDesire(final IScope scope) throws GamaRuntimeException {
		final Predicate predicateDirect =
				(Predicate) (scope.hasArg(PREDICATE) ? scope.getArg(PREDICATE, PredicateType.id) : null);
		if (predicateDirect != null) {
			final MentalState temp = MentalStateKind.DESIRE.create(predicateDirect);
			return BdiUtils.removeDesire(scope, temp);
		}
		return false;
	}

	/**
	 * Prim remove desire mental state.
	 *
	 * @param scope
	 *            the scope
	 * @return the boolean
	 * @throws GamaRuntimeException
	 *             the gama runtime exception
	 */
	@action (
			name = "remove_desire_mental_state",
			args = { @arg (
					name = SimpleBdiArchitecture.MENTAL_STATE,
					type = MentalStateType.id,
					optional = true,
					doc = @doc ("mental state to remove from desire base")) },
			doc = @doc (
					value = "removes the mental state from the desire base.",
					returns = "true if it is in the base.",
					examples = { @example ("") }))
	public Boolean primRemoveDesireMentalState(final IScope scope) throws GamaRuntimeException {
		final MentalState predicateDirect =
				scope.getTypedArgIfExists(SimpleBdiArchitecture.MENTAL_STATE, MentalStateType.id);
		if (predicateDirect != null) {
			final MentalState temp = MentalStateKind.DESIRE.create(predicateDirect);
			return BdiUtils.removeDesire(scope, temp);
		}
		return false;
	}

	/**
	 * Prim add intention.
	 *
	 * @param scope
	 *            the scope
	 * @return the boolean
	 * @throws GamaRuntimeException
	 *             the gama runtime exception
	 */
	@action (
			name = "add_intention",
			args = { @arg (
					name = PREDICATE,
					type = PredicateType.id,
					optional = true,
					doc = @doc ("predicate to check")),
					@arg (
							name = "strength",
							type = IType.FLOAT,
							optional = true,
							doc = @doc ("the stregth of the belief")),
					@arg (
							name = "lifetime",
							type = IType.INT,
							optional = true,
							doc = @doc ("the lifetime of the belief")) },
			doc = @doc (
					value = "check if the predicates is in the desire base.",
					returns = "true if it is in the base.",
					examples = { @example ("") }))
	public Boolean primAddIntention(final IScope scope) throws GamaRuntimeException {
		final Predicate predicateDirect =
				(Predicate) (scope.hasArg(PREDICATE) ? scope.getArg(PREDICATE, PredicateType.id) : null);
		final Double stre = (Double) (scope.hasArg("strength") ? scope.getArg("strength", IType.FLOAT) : null);
		final int life = (int) (scope.hasArg("lifetime") ? scope.getArg("lifetime", IType.INT) : -1);
		MentalState temp;
		if (predicateDirect != null) {
			temp = MentalStateKind.INTENTION.create(predicateDirect);
		} else {
			temp = MentalStateKind.INTENTION.create();
		}
		if (stre != null) { temp.setStrength(stre); }
		if (life > 0) { temp.setLifeTime(life); }
		temp.setOwner(scope.getAgent());
		return BdiUtils.addToBase(scope, temp, INTENTION_BASE);

	}

	/**
	 * Prim add intention mental state.
	 *
	 * @param scope
	 *            the scope
	 * @return the boolean
	 * @throws GamaRuntimeException
	 *             the gama runtime exception
	 */
	@action (
			name = "add_intention_mental_state",
			args = { @arg (
					name = SimpleBdiArchitecture.MENTAL_STATE,
					type = MentalStateType.id,
					optional = true,
					doc = @doc ("predicate to add as an intention")),
					@arg (
							name = "strength",
							type = IType.FLOAT,
							optional = true,
							doc = @doc ("the stregth of the belief")),
					@arg (
							name = "lifetime",
							type = IType.INT,
							optional = true,
							doc = @doc ("the lifetime of the belief")) },
			doc = @doc (
					value = "check if the predicates is in the desire base.",
					returns = "true if it is in the base.",
					examples = { @example ("") }))
	public Boolean primAddIntentionMentalState(final IScope scope) throws GamaRuntimeException {
		final MentalState stateDirect =
				scope.getTypedArgIfExists(SimpleBdiArchitecture.MENTAL_STATE, MentalStateType.id);
		final Double stre = scope.getTypedArgIfExists(MentalState.STRENGTH, IType.FLOAT);
		final int life = scope.getTypedArgIfExists("lifetime", IType.INT, -1);
		MentalState temp;
		if (stateDirect != null) {
			temp = MentalStateKind.INTENTION.create(stateDirect);
		} else {
			temp = MentalStateKind.INTENTION.create();
		}
		if (stre != null) { temp.setStrength(stre); }
		if (life > 0) { temp.setLifeTime(life); }
		temp.setOwner(scope.getAgent());
		return BdiUtils.addToBase(scope, temp, INTENTION_BASE);

	}

	/**
	 * Prim add intention emotion.
	 *
	 * @param scope
	 *            the scope
	 * @return the boolean
	 * @throws GamaRuntimeException
	 *             the gama runtime exception
	 */
	@action (
			name = "add_intention_emotion",
			args = { @arg (
					name = SimpleBdiArchitecture.EMOTION,
					type = EmotionType.EMOTIONTYPE_ID,
					optional = true,
					doc = @doc ("emotion to add as an intention")),
					@arg (
							name = MentalState.STRENGTH,
							type = IType.FLOAT,
							optional = true,
							doc = @doc ("the stregth of the belief")),
					@arg (
							name = "lifetime",
							type = IType.INT,
							optional = true,
							doc = @doc ("the lifetime of the belief")) },
			doc = @doc (
					value = "check if the predicates is in the desire base.",
					returns = "true if it is in the base.",
					examples = { @example ("") }))
	public Boolean primAddIntentionEmotion(final IScope scope) throws GamaRuntimeException {
		final Emotion stateDirect =
				scope.getTypedArgIfExists(SimpleBdiArchitecture.EMOTION, EmotionType.EMOTIONTYPE_ID);
		final Double stre = scope.getTypedArgIfExists(MentalState.STRENGTH, IType.FLOAT);
		final int life = scope.getTypedArgIfExists("lifetime", IType.INT, -1);
		MentalState temp;
		if (stateDirect != null) {
			temp = MentalStateKind.INTENTION.create(stateDirect);
		} else {
			temp = MentalStateKind.INTENTION.create();
		}
		if (stre != null) { temp.setStrength(stre); }
		if (life > 0) { temp.setLifeTime(life); }
		temp.setOwner(scope.getAgent());
		return BdiUtils.addToBase(scope, temp, INTENTION_BASE);

	}

	/**
	 * Gets the intention.
	 *
	 * @param scope
	 *            the scope
	 * @return the intention
	 * @throws GamaRuntimeException
	 *             the gama runtime exception
	 */
	@action (
			name = "get_intention",
			args = { @arg (
					name = PREDICATE,
					type = PredicateType.id,
					optional = false,
					doc = @doc ("predicate to check")) },
			doc = @doc (
					value = "get the predicates in the intention base (if several, returns the first one).",
					returns = "the mental state if it is in the base.",
					examples = { @example ("get_intention(new_predicate(\"has_water\", true))") }))
	public MentalState getIntention(final IScope scope) throws GamaRuntimeException {
		final Predicate predicateDirect =
				(Predicate) (scope.hasArg(PREDICATE) ? scope.getArg(PREDICATE, PredicateType.id) : null);
		return BdiUtils.findByPredicate(scope, MentalStateKind.INTENTION, predicateDirect);
	}

	/**
	 * Gets the intention mental state.
	 *
	 * @param scope
	 *            the scope
	 * @return the intention mental state
	 * @throws GamaRuntimeException
	 *             the gama runtime exception
	 */
	@action (
			name = "get_intention_mental_state",
			args = { @arg (
					name = SimpleBdiArchitecture.MENTAL_STATE,
					type = MentalStateType.id,
					optional = false,
					doc = @doc ("mental state to check")) },
			doc = @doc (
					value = "get the mental state is in the intention base (if several, returns the first one).",
					returns = "the mental state if it is in the base.",
					examples = { @example ("get_belief(new_predicate(\"has_water\", true))") }))
	public MentalState getIntentionMentalState(final IScope scope) throws GamaRuntimeException {
		final MentalState predicateDirect =
				scope.getTypedArgIfExists(SimpleBdiArchitecture.MENTAL_STATE, MentalStateType.id);
		if (predicateDirect != null) {
			for (final MentalState mental : BdiUtils.getBase(scope, MentalStateKind.INTENTION)) {
				if (mental.getMentalState() != null && predicateDirect.equals(mental.getMentalState())) {
					return mental;
				}
			}
		}
		return null;
	}

	/**
	 * Gets the intentions.
	 *
	 * @param scope
	 *            the scope
	 * @return the intentions
	 * @throws GamaRuntimeException
	 *             the gama runtime exception
	 */
	@action (
			name = "get_intentions",
			args = { @arg (
					name = PREDICATE,
					type = PredicateType.id,
					optional = false,
					doc = @doc ("name of the predicates to check")) },
			doc = @doc (
					value = "get the list of predicates is in the intention base",
					returns = "the list of intentions.",
					examples = { @example ("get_intentions(\"has_water\")") }))
	public IList<MentalState> getIntentions(final IScope scope) throws GamaRuntimeException {
		final Predicate predicateDirect =
				(Predicate) (scope.hasArg(PREDICATE) ? scope.getArg(PREDICATE, PredicateType.id) : null);
		final IList<MentalState> predicates = GamaListFactory.create();
		if (predicateDirect != null) {
			for (final MentalState mental : BdiUtils.getBase(scope, MentalStateKind.INTENTION)) {
				if (mental.getPredicate() != null && predicateDirect.equals(mental.getPredicate())) {
					predicates.add(mental);
				}
			}
		}
		return predicates;
	}

	/**
	 * Gets the intentions mental state.
	 *
	 * @param scope
	 *            the scope
	 * @return the intentions mental state
	 * @throws GamaRuntimeException
	 *             the gama runtime exception
	 */
	@action (
			name = "get_intentions_mental_state",
			args = { @arg (
					name = SimpleBdiArchitecture.MENTAL_STATE,
					type = MentalStateType.id,
					optional = false,
					doc = @doc ("mental state to check")) },
			doc = @doc (
					value = "get the list of mental state is in the intention base",
					returns = "the list of intentions.",
					examples = { @example ("get_intentions_mental_state(\"Desire\",predicate1)") }))
	public IList<MentalState> getIntentionsMentalState(final IScope scope) throws GamaRuntimeException {
		final MentalState predicateDirect =
				scope.getTypedArgIfExists(SimpleBdiArchitecture.MENTAL_STATE, MentalStateType.id);
		final IList<MentalState> predicates = GamaListFactory.create();
		if (predicateDirect != null) {
			for (final MentalState mental : BdiUtils.getBase(scope, MentalStateKind.INTENTION)) {
				if (mental.getMentalState() != null && predicateDirect.equals(mental.getMentalState())) {
					predicates.add(mental);
				}
			}
		}
		return predicates;
	}

	/**
	 * Gets the intention name.
	 *
	 * @param scope
	 *            the scope
	 * @return the intention name
	 * @throws GamaRuntimeException
	 *             the gama runtime exception
	 */
	@action (
			name = "get_intention_with_name",
			args = { @arg (
					name = "intention_name",
					type = IType.STRING,
					optional = false,
					doc = @doc ("name of the predicate to check")) },
			doc = @doc (
					value = "get the predicates is in the belief base (if several, returns the first one).",
					returns = "the predicate if it is in the base.",
					examples = { @example ("get_intention_with_name(\"has_water\")") }))
	public MentalState getIntentionName(final IScope scope) throws GamaRuntimeException {
		final String predicateName = scope.getTypedArgIfExists("intention_name", IType.STRING);
		return BdiUtils.findByName(scope, MentalStateKind.INTENTION, predicateName);
	}

	/**
	 * Gets the intentions name.
	 *
	 * @param scope
	 *            the scope
	 * @return the intentions name
	 * @throws GamaRuntimeException
	 *             the gama runtime exception
	 */
	@action (
			name = "get_intentions_with_name",
			args = { @arg (
					name = "intention_name",
					type = IType.STRING,
					optional = false,
					doc = @doc ("name of the predicates to check")) },
			doc = @doc (
					value = "get the list of predicates is in the belief base with the given name.",
					returns = "the list of predicates.",
					examples = { @example ("get_belief(\"has_water\")") }))
	public List<MentalState> getIntentionsName(final IScope scope) throws GamaRuntimeException {
		final String predicateName = scope.getTypedArgIfExists("intention_name", IType.STRING);
		final List<MentalState> predicates = GamaListFactory.create();
		if (predicateName != null) {
			for (final MentalState mental : BdiUtils.getBase(scope, MentalStateKind.INTENTION)) {
				if (mental.getPredicate() != null && predicateName.equals(mental.getPredicate().getName())) {
					predicates.add(mental);
				}
			}
		}
		return predicates;
	}

	/**
	 * Prim remove intention.
	 *
	 * @param scope
	 *            the scope
	 * @return the boolean
	 * @throws GamaRuntimeException
	 *             the gama runtime exception
	 */
	@action (
			name = "remove_intention",
			args = { @arg (
					name = PREDICATE,
					type = PredicateType.id,
					optional = false,
					doc = @doc ("intention's predicate to remove")),
					@arg (
							name = REMOVE_DESIRE_AND_INTENTION,
							type = IType.BOOL,
							optional = true,
							doc = @doc ("removes also desire")) },
			doc = @doc (
					value = "removes the predicates from the intention base.",
					returns = "true if it is removed from the base.",
					examples = { @example ("") }))
	public Boolean primRemoveIntention(final IScope scope) throws GamaRuntimeException {

		final Predicate predicateDirect =
				(Predicate) (scope.hasArg(PREDICATE) ? scope.getArg(PREDICATE, PredicateType.id) : null);
		final MentalState temp = MentalStateKind.INTENTION.create(predicateDirect);
		if (predicateDirect == null) { return false; }
		final Boolean dodesire = scope.getBoolArgIfExists(REMOVE_DESIRE_AND_INTENTION, false);
		if (dodesire) {
			BdiUtils.getBase(scope, MentalStateKind.DESIRE).remove(temp);
			BdiUtils.getBase(scope, MentalStateKind.OBLIGATION).remove(temp);
		}
		if (currentIntention(scope) != null && predicateDirect.equals(currentIntention(scope).getPredicate())) {
			currentPlanSlot.set(scope.getAgent(), null);
			currentNormSlot.set(scope.getAgent(), null);
		}
		for (final MentalState statement : BdiUtils.getBase(scope, MentalStateKind.INTENTION)) {
			if (statement.getPredicate() != null) {
				final List<MentalState> statementSubintention = statement.getPredicate().getSubintentions();
				if (statementSubintention != null) {
					if (statementSubintention.contains(temp)) { statementSubintention.remove(temp); }
				}
				final List<MentalState> statementOnHoldUntil = statement.getPredicate().getOnHoldUntil();
				if (statementOnHoldUntil != null) {
					if (statementOnHoldUntil.contains(temp)) { statementOnHoldUntil.remove(temp); }
				}
			}
		}
		BdiUtils.getBase(scope, MentalStateKind.INTENTION).remove(temp);

		return true;
	}

	/**
	 * Prim remove intention mental state.
	 *
	 * @param scope
	 *            the scope
	 * @return the boolean
	 * @throws GamaRuntimeException
	 *             the gama runtime exception
	 */
	@action (
			name = "remove_intention_mental_state",
			args = { @arg (
					name = SimpleBdiArchitecture.MENTAL_STATE,
					type = MentalStateType.id,
					optional = true,
					doc = @doc ("intention's mental state to remove")),
					@arg (
							name = REMOVE_DESIRE_AND_INTENTION,
							type = IType.BOOL,
							optional = false,
							doc = @doc ("removes also desire")) },
			doc = @doc (
					value = "removes the mental state from the intention base.",
					returns = "true if it is removed from the base.",
					examples = { @example ("") }))
	public Boolean primRemoveIntentionMentalState(final IScope scope) throws GamaRuntimeException {

		final MentalState predicateDirect =
				scope.getTypedArgIfExists(SimpleBdiArchitecture.MENTAL_STATE, MentalStateType.id);
		final MentalState temp = MentalStateKind.INTENTION.create(predicateDirect);
		if (predicateDirect != null) {
			final Boolean dodesire =
					scope.hasArg(REMOVE_DESIRE_AND_INTENTION) ? scope.getBoolArg(REMOVE_DESIRE_AND_INTENTION) : false;
			BdiUtils.getBase(scope, MentalStateKind.INTENTION).remove(temp);
			if (dodesire) { BdiUtils.getBase(scope, MentalStateKind.DESIRE).remove(temp); }

			return true;
		}

		return false;
	}

	/**
	 * Prim clear belief.
	 *
	 * @param scope
	 *            the scope
	 * @return the boolean
	 */
	@action (
			name = "clear_beliefs",
			doc = @doc (
					value = "clear the belief base",
					returns = "true if the base is cleared correctly",
					examples = { @example ("") }))
	public Boolean primClearBelief(final IScope scope) {
		BdiUtils.getBase(scope, MentalStateKind.BELIEF).clear();
		return true;
	}

	/**
	 * Prim clear desire.
	 *
	 * @param scope
	 *            the scope
	 * @return the boolean
	 */
	@action (
			name = "clear_desires",
			doc = @doc (
					value = "clear the desire base",
					returns = "true if the base is cleared correctly",
					examples = { @example ("") }))
	public Boolean primClearDesire(final IScope scope) {
		BdiUtils.getBase(scope, MentalStateKind.DESIRE).clear();
		return true;
	}

	/**
	 * Prim clear intention.
	 *
	 * @param scope
	 *            the scope
	 * @return the boolean
	 */
	@action (
			name = "clear_intentions",
			doc = @doc (
					value = "clear the intention base",
					returns = "true if the base is cleared correctly",
					examples = { @example ("") }))
	public Boolean primClearIntention(final IScope scope) {
		BdiUtils.getBase(scope, MentalStateKind.INTENTION).clear();
		currentPlanSlot.set(scope.getAgent(), null);
		return true;
	}

	/**
	 * Prim remove all belief.
	 *
	 * @param scope
	 *            the scope
	 * @return the boolean
	 * @throws GamaRuntimeException
	 *             the gama runtime exception
	 */
	@action (
			name = "remove_all_beliefs",
			args = { @arg (
					name = PREDICATE,
					type = PredicateType.id,
					optional = true,
					doc = @doc ("predicate to remove")) },
			doc = @doc (
					value = "removes the predicates from the belief base.",
					returns = "true if it is in the base.",
					examples = { @example ("") }))
	public Boolean primRemoveAllBelief(final IScope scope) throws GamaRuntimeException {
		final Predicate predicateDirect =
				(Predicate) (scope.hasArg(PREDICATE) ? scope.getArg(PREDICATE, PredicateType.id) : null);
		if (predicateDirect != null) {
			final MentalState temp = MentalStateKind.BELIEF.create(predicateDirect);
			BdiUtils.getBase(scope, MentalStateKind.BELIEF).removeAllOccurrencesOfValue(scope, temp);
			return true;
		}
		return false;
	}

	/**
	 * Prim clear emotion.
	 *
	 * @param scope
	 *            the scope
	 * @return the boolean
	 */
	@action (
			name = "clear_emotions",
			doc = @doc (
					value = "clear the emotion base",
					returns = "true if the base is cleared correctly",
					examples = { @example ("") }))
	public Boolean primClearEmotion(final IScope scope) {
		BdiUtils.getEmotionBase(scope, EMOTION_BASE).clear();
		return true;
	}

	/**
	 * Update emotions intensity.
	 *
	 * @param scope
	 *            the scope
	 */
	protected void updateEmotionsIntensity(final IScope scope) {
		for (final Emotion emo : BdiUtils.getEmotionBase(scope, SimpleBdiArchitecture.EMOTION_BASE)) {
			emo.decayIntensity();
		}
		for (final Emotion emo : listEmotionsNull(scope)) {
			BdiUtils.removeFromBase(scope, emo, SimpleBdiArchitecture.EMOTION_BASE);
		}
	}

	/**
	 * Compute emotions.
	 *
	 * @param scope
	 *            the scope
	 */
	protected void computeEmotions(final IScope scope) {
		// Etape 0, demander à l'utilisateur s'il veut ou non utiliser cette
		// architecture
		// Etape 1, créer les émotions par rapport à la cognition (modèle thèse
		// de Carole). Cette étape va être dissociée d'ici.
		final IAgent agent = getCurrentAgent(scope);
		final Boolean use_emotion_architecture = scope.hasArg(USE_EMOTIONS_ARCHITECTURE)
				? scope.getBoolArg(USE_EMOTIONS_ARCHITECTURE) : useEmotionsArchitectureSlot.get(agent);
		if (use_emotion_architecture) { BdiUtils.createEmotionsRelatedToOthers(scope); }
	}

	/**
	 * List emotions null.
	 *
	 * @param scope
	 *            the scope
	 * @return the list
	 */
	private List<Emotion> listEmotionsNull(final IScope scope) {
		final List<Emotion> tempPred = new ArrayList<>();
		for (final Emotion pred : BdiUtils.getEmotionBase(scope, SimpleBdiArchitecture.EMOTION_BASE)) {
			if (pred.getIntensity() <= 0 && pred.getIntensity() != Emotion.UNSPECIFIED_INTENSITY) { tempPred.add(pred); }
		}
		return tempPred;
	}

	/**
	 * Prim add emotion.
	 *
	 * @param scope
	 *            the scope
	 * @return the boolean
	 * @throws GamaRuntimeException
	 *             the gama runtime exception
	 */
	@action (
			name = "add_emotion",
			args = { @arg (
					name = EMOTION,
					type = EmotionType.EMOTIONTYPE_ID,
					optional = true,
					doc = @doc ("emotion to add to the base")) },
			doc = @doc (
					value = "add the emotion to the emotion base.",
					returns = "true if it is added in the base.",
					examples = { @example ("") }))
	public Boolean primAddEmotion(final IScope scope) throws GamaRuntimeException {
		final Emotion emotionDirect = scope.getTypedArgIfExists(EMOTION, EmotionType.EMOTIONTYPE_ID);
		return BdiUtils.addEmotion(scope, emotionDirect);
	}

	/**
	 * Prim test emotion.
	 *
	 * @param scope
	 *            the scope
	 * @return the boolean
	 * @throws GamaRuntimeException
	 *             the gama runtime exception
	 */
	@action (
			name = "has_emotion",
			args = { @arg (
					name = EMOTION,
					type = EmotionType.EMOTIONTYPE_ID,
					optional = true,
					doc = @doc ("emotion to check")) },
			doc = @doc (
					value = "check if the emotion is in the belief base.",
					returns = "true if it is in the base.",
					examples = { @example ("") }))
	public Boolean primTestEmotion(final IScope scope) throws GamaRuntimeException {
		final Emotion emotionDirect =
				(Emotion) (scope.hasArg(EMOTION) ? scope.getArg(EMOTION, EmotionType.EMOTIONTYPE_ID) : null);
		if (emotionDirect != null) { return BdiUtils.hasEmotion(scope, emotionDirect); }
		return false;
	}

	/**
	 * Checks for emotion name.
	 *
	 * @param scope
	 *            the scope
	 * @return the boolean
	 * @throws GamaRuntimeException
	 *             the gama runtime exception
	 */
	@action (
			name = "has_emotion_with_name",
			args = { @arg (
					name = "emotion_name",
					type = IType.STRING,
					optional = false,
					doc = @doc ("name of the emotion to check")) },
			doc = @doc (
					value = "check if the emotion is in the emotion base.",
					returns = "true if it is in the base.",
					examples = { @example ("has_belief_with_name(\"has_water\")") }))
	public Boolean hasEmotionName(final IScope scope) throws GamaRuntimeException {
		final String predicateName = scope.getTypedArgIfExists("emotion_name", IType.STRING);
		if (predicateName != null) {
			final Emotion tempEmo = new Emotion(predicateName);
			return BdiUtils.hasEmotion(scope, tempEmo);
		}
		return null;
	}

	/**
	 * Gets the emotion.
	 *
	 * @param scope
	 *            the scope
	 * @return the emotion
	 * @throws GamaRuntimeException
	 *             the gama runtime exception
	 */
	@action (
			name = "get_emotion",
			args = { @arg (
					name = EMOTION,
					type = EmotionType.EMOTIONTYPE_ID,
					optional = false,
					doc = @doc ("emotion to get")) },
			doc = @doc (
					value = "get the emotion in the emotion base (if several, returns the first one).",
					returns = "the emotion if it is in the base.",
					examples = { @example ("get_belief(new_predicate(\"has_water\", true))") }))
	public Emotion getEmotion(final IScope scope) throws GamaRuntimeException {
		final Emotion emotionDirect =
				(Emotion) (scope.hasArg(EMOTION) ? scope.getArg(EMOTION, EmotionType.EMOTIONTYPE_ID) : null);
		if (emotionDirect != null) {
			for (final Emotion emo : BdiUtils.getEmotionBase(scope, EMOTION_BASE)) {
				if (emotionDirect.equals(emo)) { return emo; }
			}
		}
		return null;
	}

	/**
	 * Gets the emotion name.
	 *
	 * @param scope
	 *            the scope
	 * @return the emotion name
	 * @throws GamaRuntimeException
	 *             the gama runtime exception
	 */
	@action (
			name = "get_emotion_with_name",
			args = { @arg (
					name = "emotion_name",
					type = IType.STRING,
					optional = false,
					doc = @doc ("name of the emotion to check")) },
			doc = @doc (
					value = "get the emotion is in the emotion base (if several, returns the first one).",
					returns = "the emotion if it is in the base.",
					examples = { @example ("get_emotion_with_name(\"fear\")") }))
	public Emotion getEmotionName(final IScope scope) throws GamaRuntimeException {
		final String emotionName = scope.getTypedArgIfExists("emotion_name", IType.STRING);
		if (emotionName != null) {
			for (final Emotion emo : BdiUtils.getEmotionBase(scope, EMOTION_BASE)) {
				if (emotionName.equals(emo.getName())) { return emo; }
			}
		}
		return null;
	}

	/**
	 * Prim remove emotion.
	 *
	 * @param scope
	 *            the scope
	 * @return the boolean
	 * @throws GamaRuntimeException
	 *             the gama runtime exception
	 */
	@action (
			name = "remove_emotion",
			args = { @arg (
					name = EMOTION,
					type = EmotionType.EMOTIONTYPE_ID,
					optional = true,
					doc = @doc ("emotion to remove")) },
			doc = @doc (
					value = "removes the emotion from the emotion base.",
					returns = "true if it is in the base.",
					examples = { @example ("") }))
	public Boolean primRemoveEmotion(final IScope scope) throws GamaRuntimeException {
		final Emotion emotionDirect =
				(Emotion) (scope.hasArg(EMOTION) ? scope.getArg(EMOTION, EmotionType.EMOTIONTYPE_ID) : null);
		if (emotionDirect != null) { return BdiUtils.removeEmotion(scope, emotionDirect); }
		return false;
	}

	/**
	 * Prim add uncertainty.
	 *
	 * @param scope
	 *            the scope
	 * @return the boolean
	 * @throws GamaRuntimeException
	 *             the gama runtime exception
	 */
	@action (
			name = "add_uncertainty",
			args = { @arg (
					name = PREDICATE,
					type = PredicateType.id,
					optional = true,
					doc = @doc ("predicate to add")),
					@arg (
							name = "strength",
							type = IType.FLOAT,
							optional = true,
							doc = @doc ("the stregth of the belief")),
					@arg (
							name = "lifetime",
							type = IType.INT,
							optional = true,
							doc = @doc ("the lifetime of the belief")) },
			doc = @doc (
					value = "add a predicate in the uncertainty base.",
					returns = "true it works.",
					examples = { @example ("") }))
	public Boolean primAddUncertainty(final IScope scope) throws GamaRuntimeException {
		final Predicate predicateDirect =
				(Predicate) (scope.hasArg(PREDICATE) ? scope.getArg(PREDICATE, PredicateType.id) : null);
		final Double stre = (Double) (scope.hasArg("strength") ? scope.getArg("strength", IType.FLOAT) : null);
		final int life = (int) (scope.hasArg("lifetime") ? scope.getArg("lifetime", IType.INT) : -1);
		MentalState temp;
		if (predicateDirect != null) {
			temp = MentalStateKind.UNCERTAINTY.create(predicateDirect);
		} else {
			temp = MentalStateKind.UNCERTAINTY.create();
		}
		if (stre != null) { temp.setStrength(stre); }
		if (life > 0) { temp.setLifeTime(life); }
		temp.setOwner(scope.getAgent());
		return BdiUtils.addUncertainty(scope, temp);

	}

	/**
	 * Prim add directly uncertainty.
	 *
	 * @param scope
	 *            the scope
	 * @return the boolean
	 * @throws GamaRuntimeException
	 *             the gama runtime exception
	 */
	@action (
			name = "add_directly_uncertainty",
			args = { @arg (
					name = "uncertainty",
					type = MentalStateType.id,
					optional = true,
					doc = @doc ("uncertainty to add in the uncertainty base")) },
			doc = @doc (
					value = "add the uncertainty in the uncertainty base.",
					returns = "true if it is added in the base.",
					examples = { @example ("") }))
	public Boolean primAddDirectlyUncertainty(final IScope scope) throws GamaRuntimeException {
		final MentalState predicateDirect = scope.getTypedArgIfExists("uncertainty", MentalStateType.id);
		if (predicateDirect != null && MentalStateKind.UNCERTAINTY.matches(predicateDirect)) {
			predicateDirect.setOwner(scope.getAgent());
			return BdiUtils.addUncertainty(scope, predicateDirect);
		}
		return false;

	}

	/**
	 * Prim add uncertainty mental state.
	 *
	 * @param scope
	 *            the scope
	 * @return the boolean
	 * @throws GamaRuntimeException
	 *             the gama runtime exception
	 */
	@action (
			name = "add_uncertainty_mental_state",
			args = { @arg (
					name = SimpleBdiArchitecture.MENTAL_STATE,
					type = MentalStateType.id,
					optional = true,
					doc = @doc ("mental state to add as an uncertainty")),
					@arg (
							name = MentalState.STRENGTH,
							type = IType.FLOAT,
							optional = true,
							doc = @doc ("the stregth of the belief")),
					@arg (
							name = "lifetime",
							type = IType.INT,
							optional = true,
							doc = @doc ("the lifetime of the belief")) },
			doc = @doc (
					value = "add a predicate in the uncertainty base.",
					returns = "true it works.",
					examples = { @example ("") }))
	public Boolean primAddUncertaintyMentalState(final IScope scope) throws GamaRuntimeException {
		final MentalState stateDirect =
				scope.getTypedArgIfExists(SimpleBdiArchitecture.MENTAL_STATE, MentalStateType.id);
		final Double stre = scope.getTypedArgIfExists(MentalState.STRENGTH, IType.FLOAT);
		final int life = scope.getTypedArgIfExists("lifetime", IType.INT, -1);
		MentalState temp;
		if (stateDirect != null) {
			temp = MentalStateKind.UNCERTAINTY.create(stateDirect);
		} else {
			temp = MentalStateKind.UNCERTAINTY.create();
		}
		if (stre != null) { temp.setStrength(stre); }
		if (life > 0) { temp.setLifeTime(life); }
		temp.setOwner(scope.getAgent());
		return BdiUtils.addUncertainty(scope, temp);

	}

	/**
	 * Prim add uncertainty emotion.
	 *
	 * @param scope
	 *            the scope
	 * @return the boolean
	 * @throws GamaRuntimeException
	 *             the gama runtime exception
	 */
	@action (
			name = "add_uncertainty_emotion",
			args = { @arg (
					name = SimpleBdiArchitecture.EMOTION,
					type = EmotionType.EMOTIONTYPE_ID,
					optional = true,
					doc = @doc ("emotion to add as an uncertainty")),
					@arg (
							name = MentalState.STRENGTH,
							type = IType.FLOAT,
							optional = true,
							doc = @doc ("the stregth of the belief")),
					@arg (
							name = "lifetime",
							type = IType.INT,
							optional = true,
							doc = @doc ("the lifetime of the belief")) },
			doc = @doc (
					value = "add a predicate in the uncertainty base.",
					returns = "true it works.",
					examples = { @example ("") }))
	public Boolean primAddUncertaintyEmotion(final IScope scope) throws GamaRuntimeException {
		final Emotion stateDirect =
				scope.getTypedArgIfExists(SimpleBdiArchitecture.EMOTION, EmotionType.EMOTIONTYPE_ID);
		final Double stre = scope.getTypedArgIfExists(MentalState.STRENGTH, IType.FLOAT);
		final int life = scope.getTypedArgIfExists("lifetime", IType.INT, -1);
		MentalState temp;
		if (stateDirect != null) {
			temp = MentalStateKind.UNCERTAINTY.create(stateDirect);
		} else {
			temp = MentalStateKind.UNCERTAINTY.create();
		}
		if (stre != null) { temp.setStrength(stre); }
		if (life > 0) { temp.setLifeTime(life); }
		temp.setOwner(scope.getAgent());
		return BdiUtils.addUncertainty(scope, temp);

	}

	/**
	 * Gets the uncertainty.
	 *
	 * @param scope
	 *            the scope
	 * @return the uncertainty
	 * @throws GamaRuntimeException
	 *             the gama runtime exception
	 */
	@action (
			name = "get_uncertainty",
			args = { @arg (
					name = PREDICATE,
					type = PredicateType.id,
					optional = false,
					doc = @doc ("predicate to return")) },
			doc = @doc (
					value = "get the predicates is in the uncertainty base (if several, returns the first one).",
					returns = "the uncertainty (mental state) if it is in the base.",
					examples = { @example ("get_uncertainty(new_predicate(\"has_water\", true))") }))
	public MentalState getUncertainty(final IScope scope) throws GamaRuntimeException {
		final Predicate predicateDirect =
				(Predicate) (scope.hasArg(PREDICATE) ? scope.getArg(PREDICATE, PredicateType.id) : null);
		return BdiUtils.findByPredicate(scope, MentalStateKind.UNCERTAINTY, predicateDirect);
	}

	/**
	 * Gets the uncertainty mental state.
	 *
	 * @param scope
	 *            the scope
	 * @return the uncertainty mental state
	 * @throws GamaRuntimeException
	 *             the gama runtime exception
	 */
	@action (
			name = "get_uncertainty_mental_state",
			args = { @arg (
					name = SimpleBdiArchitecture.MENTAL_STATE,
					type = MentalStateType.id,
					optional = false,
					doc = @doc ("mental state to return")) },
			doc = @doc (
					value = "get the mental state is in the uncertainty base (if several, returns the first one).",
					returns = "the mental state if it is in the base.",
					examples = { @example ("get_uncertainty(new_predicate(\"has_water\", true))") }))
	public MentalState getUncertaintyMentalState(final IScope scope) throws GamaRuntimeException {
		final MentalState predicateDirect =
				scope.getTypedArgIfExists(SimpleBdiArchitecture.MENTAL_STATE, MentalStateType.id);
		if (predicateDirect != null) {
			for (final MentalState pred : BdiUtils.getBase(scope, MentalStateKind.UNCERTAINTY)) {
				if (pred.getMentalState() != null && predicateDirect.equals(pred.getMentalState())) { return pred; }
			}
		}
		return null;
	}

	/**
	 * Prim test uncertainty.
	 *
	 * @param scope
	 *            the scope
	 * @return the boolean
	 * @throws GamaRuntimeException
	 *             the gama runtime exception
	 */
	@action (
			name = "has_uncertainty",
			args = { @arg (
					name = PREDICATE,
					type = PredicateType.id,
					optional = true,
					doc = @doc ("predicate to check")) },
			doc = @doc (
					value = "check if the predicates is in the uncertainty base.",
					returns = "true if it is in the base.",
					examples = { @example ("") }))
	public Boolean primTestUncertainty(final IScope scope) throws GamaRuntimeException {
		final Predicate predicateDirect =
				(Predicate) (scope.hasArg(PREDICATE) ? scope.getArg(PREDICATE, PredicateType.id) : null);
		final MentalState temp = MentalStateKind.UNCERTAINTY.create(predicateDirect);
		if (predicateDirect != null) { return BdiUtils.hasUncertainty(scope, temp); }
		return false;
	}

	/**
	 * Checks for uncertainty name.
	 *
	 * @param scope
	 *            the scope
	 * @return the boolean
	 * @throws GamaRuntimeException
	 *             the gama runtime exception
	 */
	@action (
			name = "has_uncertainty_with_name",
			args = { @arg (
					name = "uncertainty_name",
					type = IType.STRING,
					optional = false,
					doc = @doc ("name of the uncertainty to check")) },
			doc = @doc (
					value = "check if the predicate is in the uncertainty base.",
					returns = "true if it is in the base.",
					examples = { @example ("has_uncertainty_with_name(\"has_water\")") }))
	public Boolean hasUncertaintyName(final IScope scope) throws GamaRuntimeException {
		final String predicateName = scope.getTypedArgIfExists("uncertainty_name", IType.STRING);
		if (predicateName != null) {
			final MentalState tempState = MentalStateKind.UNCERTAINTY.create(new Predicate(predicateName));
			return BdiUtils.hasUncertainty(scope, tempState);
		}
		return null;
	}

	/**
	 * Prim test uncertainty mental state.
	 *
	 * @param scope
	 *            the scope
	 * @return the boolean
	 * @throws GamaRuntimeException
	 *             the gama runtime exception
	 */
	@action (
			name = "has_uncertainty_mental_state",
			args = { @arg (
					name = SimpleBdiArchitecture.MENTAL_STATE,
					type = MentalStateType.id,
					optional = true,
					doc = @doc ("mental state to check")) },
			doc = @doc (
					value = "check if the mental state is in the uncertainty base.",
					returns = "true if it is in the base.",
					examples = { @example ("") }))
	public Boolean primTestUncertaintyMentalState(final IScope scope) throws GamaRuntimeException {
		final MentalState predicateDirect =
				scope.getTypedArgIfExists(SimpleBdiArchitecture.MENTAL_STATE, MentalStateType.id);
		final MentalState temp = MentalStateKind.UNCERTAINTY.create(predicateDirect);
		if (predicateDirect != null) { return BdiUtils.hasUncertainty(scope, temp); }
		return false;
	}

	/**
	 * Prim remove uncertainty.
	 *
	 * @param scope
	 *            the scope
	 * @return the boolean
	 * @throws GamaRuntimeException
	 *             the gama runtime exception
	 */
	@action (
			name = "remove_uncertainty",
			args = { @arg (
					name = PREDICATE,
					type = PredicateType.id,
					optional = true,
					doc = @doc ("predicate to remove")) },
			doc = @doc (
					value = "removes the predicates from the uncertainty base.",
					returns = "true if it is in the base.",
					examples = { @example ("") }))
	public Boolean primRemoveUncertainty(final IScope scope) throws GamaRuntimeException {
		final Predicate predicateDirect =
				(Predicate) (scope.hasArg(PREDICATE) ? scope.getArg(PREDICATE, PredicateType.id) : null);
		final MentalState temp = MentalStateKind.UNCERTAINTY.create(predicateDirect);
		if (predicateDirect != null) { return BdiUtils.removeUncertainty(scope, temp); }
		return false;
	}

	/**
	 * Prim remove uncertainty mental state.
	 *
	 * @param scope
	 *            the scope
	 * @return the boolean
	 * @throws GamaRuntimeException
	 *             the gama runtime exception
	 */
	@action (
			name = "remove_uncertainty_mental_state",
			args = { @arg (
					name = MENTAL_STATE,
					type = MentalStateType.id,
					optional = true,
					doc = @doc ("mental state to remove")) },
			doc = @doc (
					value = "removes the mental state from the uncertainty base.",
					returns = "true if it is in the base.",
					examples = { @example ("") }))
	public Boolean primRemoveUncertaintyMentalState(final IScope scope) throws GamaRuntimeException {
		final MentalState predicateDirect = scope.<MentalState> getTypedArgIfExists(MENTAL_STATE, MentalStateType.id);
		final MentalState temp = MentalStateKind.UNCERTAINTY.create(predicateDirect);
		if (predicateDirect != null) { return BdiUtils.removeUncertainty(scope, temp); }
		return false;
	}

	// Peut-être mettre plus tard un replace Uncertainty

	/**
	 * Prim clear uncertainty.
	 *
	 * @param scope
	 *            the scope
	 * @return the boolean
	 */
	@action (
			name = "clear_uncertainties",
			doc = @doc (
					value = "clear the uncertainty base",
					returns = "true if the base is cleared correctly",
					examples = { @example ("") }))
	public Boolean primClearUncertainty(final IScope scope) {
		BdiUtils.getBase(scope, MentalStateKind.UNCERTAINTY).clear();
		return true;
	}

	/**
	 * Prim add ideal.
	 *
	 * @param scope
	 *            the scope
	 * @return the boolean
	 * @throws GamaRuntimeException
	 *             the gama runtime exception
	 */
	@action (
			name = "add_ideal",
			args = { @arg (
					name = PREDICATE,
					type = PredicateType.id,
					optional = true,
					doc = @doc ("predicate to add as an ideal")),
					@arg (
							name = "praiseworthiness",
							type = IType.FLOAT,
							optional = true,
							doc = @doc ("the praiseworthiness value of the ideal")),
					@arg (
							name = "lifetime",
							type = IType.INT,
							optional = true,
							doc = @doc ("the lifetime of the ideal")) },
			doc = @doc (
					value = "add a predicate in the ideal base.",
					returns = "true it works.",
					examples = { @example ("") }))
	public Boolean primAddIdeal(final IScope scope) throws GamaRuntimeException {
		final Predicate predicateDirect =
				(Predicate) (scope.hasArg(PREDICATE) ? scope.getArg(PREDICATE, PredicateType.id) : null);
		final Double stre =
				(Double) (scope.hasArg("praiseworthiness") ? scope.getArg("praiseworthiness", IType.FLOAT) : null);
		final int life = (int) (scope.hasArg("lifetime") ? scope.getArg("lifetime", IType.INT) : -1);
		MentalState temp;
		if (predicateDirect != null) {
			temp = MentalStateKind.IDEAL.create(predicateDirect);
		} else {
			temp = new MentalState();
		}
		if (stre != null) { temp.setStrength(stre); }
		if (life > 0) { temp.setLifeTime(life); }
		temp.setOwner(scope.getAgent());
		return BdiUtils.addIdeal(scope, temp);
	}

	/**
	 * Prim add directly ideal.
	 *
	 * @param scope
	 *            the scope
	 * @return the boolean
	 * @throws GamaRuntimeException
	 *             the gama runtime exception
	 */
	@action (
			name = "add_directly_ideal",
			args = { @arg (
					name = "ideal",
					type = MentalStateType.id,
					optional = true,
					doc = @doc ("ideal to add in the ideal base")) },
			doc = @doc (
					value = "add the ideal in the ideal base.",
					returns = "true if it is added in the base.",
					examples = { @example ("") }))
	public Boolean primAddDirectlyIdeal(final IScope scope) throws GamaRuntimeException {
		final MentalState predicateDirect = scope.getTypedArgIfExists("ideal", MentalStateType.id);
		if (predicateDirect != null && MentalStateKind.IDEAL.matches(predicateDirect)) {
			predicateDirect.setOwner(scope.getAgent());
			return BdiUtils.addIdeal(scope, predicateDirect);
		}
		return false;

	}

	/**
	 * Prim add ideal mental state.
	 *
	 * @param scope
	 *            the scope
	 * @return the boolean
	 * @throws GamaRuntimeException
	 *             the gama runtime exception
	 */
	@action (
			name = "add_ideal_mental_state",
			args = { @arg (
					name = SimpleBdiArchitecture.MENTAL_STATE,
					type = MentalStateType.id,
					optional = true,
					doc = @doc ("mental state to add as an ideal")),
					@arg (
							name = "praiseworthiness",
							type = IType.FLOAT,
							optional = true,
							doc = @doc ("the praiseworthiness value of the ideal")),
					@arg (
							name = "lifetime",
							type = IType.INT,
							optional = true,
							doc = @doc ("the lifetime of the ideal")) },
			doc = @doc (
					value = "add a predicate in the ideal base.",
					returns = "true it works.",
					examples = { @example ("") }))
	public Boolean primAddIdealMentalState(final IScope scope) throws GamaRuntimeException {
		final MentalState stateDirect = scope.getTypedArgIfExists(MENTAL_STATE, MentalStateType.id);
		final Double stre = scope.getTypedArgIfExists("praiseworthiness", IType.FLOAT);
		final int life = scope.getTypedArgIfExists("lifetime", IType.INT, -1);
		MentalState temp;
		if (stateDirect != null) {
			temp = MentalStateKind.IDEAL.create(stateDirect);
		} else {
			temp = new MentalState();
		}
		if (stre != null) { temp.setStrength(stre); }
		if (life > 0) { temp.setLifeTime(life); }
		temp.setOwner(scope.getAgent());
		return BdiUtils.addIdeal(scope, temp);
	}

	/**
	 * Prim add ideal emotion.
	 *
	 * @param scope
	 *            the scope
	 * @return the boolean
	 * @throws GamaRuntimeException
	 *             the gama runtime exception
	 */
	@action (
			name = "add_ideal_emotion",
			args = { @arg (
					name = SimpleBdiArchitecture.EMOTION,
					type = EmotionType.EMOTIONTYPE_ID,
					optional = true,
					doc = @doc ("emotion to add as an ideal")),
					@arg (
							name = "praiseworthiness",
							type = IType.FLOAT,
							optional = true,
							doc = @doc ("the praiseworthiness value of the ideal")),
					@arg (
							name = "lifetime",
							type = IType.INT,
							optional = true,
							doc = @doc ("the lifetime of the ideal")) },
			doc = @doc (
					value = "add a predicate in the ideal base.",
					returns = "true it works.",
					examples = { @example ("") }))
	public Boolean primAddIdealEmotion(final IScope scope) throws GamaRuntimeException {
		final Emotion stateDirect =
				scope.getTypedArgIfExists(SimpleBdiArchitecture.EMOTION, EmotionType.EMOTIONTYPE_ID);
		final Double stre = scope.getTypedArgIfExists("praiseworthiness", IType.FLOAT);
		final int life = scope.getTypedArgIfExists("lifetime", IType.INT, -1);
		MentalState temp;
		if (stateDirect != null) {
			temp = MentalStateKind.IDEAL.create(stateDirect);
		} else {
			temp = new MentalState();
		}
		if (stre != null) { temp.setStrength(stre); }
		if (life > 0) { temp.setLifeTime(life); }
		temp.setOwner(scope.getAgent());
		return BdiUtils.addIdeal(scope, temp);
	}

	/**
	 * Gets the ideal.
	 *
	 * @param scope
	 *            the scope
	 * @return the ideal
	 * @throws GamaRuntimeException
	 *             the gama runtime exception
	 */
	@action (
			name = "get_ideal",
			args = { @arg (
					name = PREDICATE,
					type = PredicateType.id,
					optional = false,
					doc = @doc ("predicate to check ad an ideal")) },
			doc = @doc (
					value = "get the ideal about the predicate in the ideal base (if several, returns the first one).",
					returns = "the ideal if it is in the base.",
					examples = { @example ("get_ideal(new_predicate(\"has_water\", true))") }))
	public MentalState getIdeal(final IScope scope) throws GamaRuntimeException {
		final Predicate predicateDirect =
				(Predicate) (scope.hasArg(PREDICATE) ? scope.getArg(PREDICATE, PredicateType.id) : null);
		return BdiUtils.findByPredicate(scope, MentalStateKind.IDEAL, predicateDirect);
	}

	/**
	 * Gets the ideal mental state.
	 *
	 * @param scope
	 *            the scope
	 * @return the ideal mental state
	 * @throws GamaRuntimeException
	 *             the gama runtime exception
	 */
	@action (
			name = "get_ideal_mental_state",
			args = { @arg (
					name = SimpleBdiArchitecture.MENTAL_STATE,
					type = MentalStateType.id,
					optional = false,
					doc = @doc ("mental state to return")) },
			doc = @doc (
					value = "get the mental state in the ideal base (if several, returns the first one).",
					returns = "the ideal (mental state) if it is in the base.",
					examples = { @example ("get_ideal(new_predicate(\"has_water\", true))") }))
	public MentalState getIdealMentalState(final IScope scope) throws GamaRuntimeException {
		final MentalState predicateDirect =
				scope.getTypedArgIfExists(SimpleBdiArchitecture.MENTAL_STATE, MentalStateType.id);
		if (predicateDirect != null) {
			for (final MentalState pred : BdiUtils.getBase(scope, MentalStateKind.IDEAL)) {
				if (pred.getMentalState() != null && predicateDirect.equals(pred.getMentalState())) { return pred; }
			}
		}
		return null;
	}

	/**
	 * Prim test ideal.
	 *
	 * @param scope
	 *            the scope
	 * @return the boolean
	 * @throws GamaRuntimeException
	 *             the gama runtime exception
	 */
	@action (
			name = "has_ideal",
			args = { @arg (
					name = PREDICATE,
					type = PredicateType.id,
					optional = true,
					doc = @doc ("predicate to check")) },
			doc = @doc (
					value = "check if the predicates is in the ideal base.",
					returns = "true if it is in the base.",
					examples = { @example ("") }))
	public Boolean primTestIdeal(final IScope scope) throws GamaRuntimeException {
		final Predicate predicateDirect =
				(Predicate) (scope.hasArg(PREDICATE) ? scope.getArg(PREDICATE, PredicateType.id) : null);
		final MentalState temp = MentalStateKind.IDEAL.create(predicateDirect);
		if (predicateDirect != null) { return BdiUtils.hasIdeal(scope, temp); }
		return false;
	}

	/**
	 * Checks for ideal name.
	 *
	 * @param scope
	 *            the scope
	 * @return the boolean
	 * @throws GamaRuntimeException
	 *             the gama runtime exception
	 */
	@action (
			name = "has_ideal_with_name",
			args = { @arg (
					name = "ideal_name",
					type = IType.STRING,
					optional = false,
					doc = @doc ("name of the predicate to check")) },
			doc = @doc (
					value = "check if the predicate is in the ideal base.",
					returns = "true if it is in the base.",
					examples = { @example ("has_belief_with_name(\"has_water\")") }))
	public Boolean hasIdealName(final IScope scope) throws GamaRuntimeException {
		final String predicateName = scope.getTypedArgIfExists("ideal_name", IType.STRING);
		if (predicateName != null) {
			final MentalState tempState = MentalStateKind.IDEAL.create(new Predicate(predicateName));
			return BdiUtils.hasIdeal(scope, tempState);
		}
		return null;
	}

	/**
	 * Prim test ideal mental state.
	 *
	 * @param scope
	 *            the scope
	 * @return the boolean
	 * @throws GamaRuntimeException
	 *             the gama runtime exception
	 */
	@action (
			name = "has_ideal_mental_state",
			args = { @arg (
					name = SimpleBdiArchitecture.MENTAL_STATE,
					type = MentalStateType.id,
					optional = true,
					doc = @doc ("mental state to check")) },
			doc = @doc (
					value = "check if the mental state is in the ideal base.",
					returns = "true if it is in the base.",
					examples = { @example ("") }))
	public Boolean primTestIdealMentalState(final IScope scope) throws GamaRuntimeException {
		final MentalState predicateDirect =
				scope.getTypedArgIfExists(SimpleBdiArchitecture.MENTAL_STATE, MentalStateType.id);
		final MentalState temp = MentalStateKind.IDEAL.create(predicateDirect);
		if (predicateDirect != null) { return BdiUtils.hasIdeal(scope, temp); }
		return false;
	}

	/**
	 * Prim remove ideal.
	 *
	 * @param scope
	 *            the scope
	 * @return the boolean
	 * @throws GamaRuntimeException
	 *             the gama runtime exception
	 */
	@action (
			name = "remove_ideal",
			args = { @arg (
					name = PREDICATE,
					type = PredicateType.id,
					optional = true,
					doc = @doc ("predicate to remove")) },
			doc = @doc (
					value = "removes the predicates from the ideal base.",
					returns = "true if it is in the base.",
					examples = { @example ("") }))
	public Boolean primRemoveIdeal(final IScope scope) throws GamaRuntimeException {
		final Predicate predicateDirect =
				(Predicate) (scope.hasArg(PREDICATE) ? scope.getArg(PREDICATE, PredicateType.id) : null);
		final MentalState temp = MentalStateKind.IDEAL.create(predicateDirect);
		if (predicateDirect != null) { return BdiUtils.removeIdeal(scope, temp); }
		return false;
	}

	/**
	 * Prim remove ideal mental state.
	 *
	 * @param scope
	 *            the scope
	 * @return the boolean
	 * @throws GamaRuntimeException
	 *             the gama runtime exception
	 */
	@action (
			name = "remove_ideal_mental_state",
			args = { @arg (
					name = SimpleBdiArchitecture.MENTAL_STATE,
					type = MentalStateType.id,
					optional = true,
					doc = @doc ("metal state to remove")) },
			doc = @doc (
					value = "removes the mental state from the ideal base.",
					returns = "true if it is in the base.",
					examples = { @example ("") }))
	public Boolean primRemoveIdealMentalState(final IScope scope) throws GamaRuntimeException {
		final MentalState predicateDirect =
				scope.getTypedArgIfExists(SimpleBdiArchitecture.MENTAL_STATE, MentalStateType.id);
		final MentalState temp = MentalStateKind.IDEAL.create(predicateDirect);
		if (predicateDirect != null) { return BdiUtils.removeIdeal(scope, temp); }
		return false;
	}

	/**
	 * Prim clear ideal.
	 *
	 * @param scope
	 *            the scope
	 * @return the boolean
	 */
	@action (
			name = "clear_ideals",
			doc = @doc (
					value = "clear the ideal base",
					returns = "true if the base is cleared correctly",
					examples = { @example ("") }))
	public Boolean primClearIdeal(final IScope scope) {
		BdiUtils.getBase(scope, MentalStateKind.IDEAL).clear();
		return true;
	}

	/**
	 * Prim add obligation.
	 *
	 * @param scope
	 *            the scope
	 * @return the boolean
	 * @throws GamaRuntimeException
	 *             the gama runtime exception
	 */
	@action (
			name = "add_obligation",
			args = { @arg (
					name = PREDICATE,
					type = PredicateType.id,
					optional = true,
					doc = @doc ("predicate to add as an obligation")),
					@arg (
							name = "strength",
							type = IType.FLOAT,
							optional = true,
							doc = @doc ("the strength value of the obligation")),
					@arg (
							name = "lifetime",
							type = IType.INT,
							optional = true,
							doc = @doc ("the lifetime of the obligation")) },
			doc = @doc (
					value = "add a predicate in the ideal base.",
					returns = "true it works.",
					examples = { @example ("") }))
	public Boolean primAddObligation(final IScope scope) throws GamaRuntimeException {
		final Predicate predicateDirect =
				(Predicate) (scope.hasArg(PREDICATE) ? scope.getArg(PREDICATE, PredicateType.id) : null);
		final Double stre = (Double) (scope.hasArg("strength") ? scope.getArg("strength", IType.FLOAT) : null);
		final int life = (int) (scope.hasArg("lifetime") ? scope.getArg("lifetime", IType.INT) : -1);
		MentalState temp;
		if (predicateDirect != null) {
			temp = MentalStateKind.OBLIGATION.create(predicateDirect);
		} else {
			temp = new MentalState();
		}
		if (stre != null) { temp.setStrength(stre); }
		if (life > 0) { temp.setLifeTime(life); }
		temp.setOwner(scope.getAgent());
		return BdiUtils.addObligation(scope, temp);
	}

	/**
	 * Gets the obligation.
	 *
	 * @param scope
	 *            the scope
	 * @return the obligation
	 * @throws GamaRuntimeException
	 *             the gama runtime exception
	 */
	@action (
			name = "get_obligation",
			args = { @arg (
					name = PREDICATE,
					type = PredicateType.id,
					optional = false,
					doc = @doc ("predicate to return")) },
			doc = @doc (
					value = "get the predicates in the obligation base (if several, returns the first one).",
					returns = "the obligation (mental state) if it is in the base.",
					examples = { @example ("get_obligation(new_predicate(\"has_water\", true))") }))
	public MentalState getObligation(final IScope scope) throws GamaRuntimeException {
		final Predicate predicateDirect =
				(Predicate) (scope.hasArg(PREDICATE) ? scope.getArg(PREDICATE, PredicateType.id) : null);
		return BdiUtils.findByPredicate(scope, MentalStateKind.OBLIGATION, predicateDirect);
	}

	/**
	 * Prim test obligation.
	 *
	 * @param scope
	 *            the scope
	 * @return the boolean
	 * @throws GamaRuntimeException
	 *             the gama runtime exception
	 */
	@action (
			name = "has_obligation",
			args = { @arg (
					name = PREDICATE,
					type = PredicateType.id,
					optional = true,
					doc = @doc ("predicate to check")) },
			doc = @doc (
					value = "check if the predicates is in the obligation base.",
					returns = "true if it is in the base.",
					examples = { @example ("") }))
	public Boolean primTestObligation(final IScope scope) throws GamaRuntimeException {
		final Predicate predicateDirect =
				(Predicate) (scope.hasArg(PREDICATE) ? scope.getArg(PREDICATE, PredicateType.id) : null);
		final MentalState temp = MentalStateKind.OBLIGATION.create(predicateDirect);
		if (predicateDirect != null) { return BdiUtils.hasObligation(scope, temp); }
		return false;
	}

	/**
	 * Prim remove obligation.
	 *
	 * @param scope
	 *            the scope
	 * @return the boolean
	 * @throws GamaRuntimeException
	 *             the gama runtime exception
	 */
	@action (
			name = "remove_obligation",
			args = { @arg (
					name = PREDICATE,
					type = PredicateType.id,
					optional = true,
					doc = @doc ("predicate to remove")) },
			doc = @doc (
					value = "removes the predicates from the obligation base.",
					returns = "true if it is in the base.",
					examples = { @example ("") }))
	public Boolean primRemoveObligation(final IScope scope) throws GamaRuntimeException {
		final Predicate predicateDirect =
				(Predicate) (scope.hasArg(PREDICATE) ? scope.getArg(PREDICATE, PredicateType.id) : null);
		final MentalState temp = MentalStateKind.OBLIGATION.create(predicateDirect);
		if (predicateDirect != null) { return BdiUtils.removeObligation(scope, temp); }
		return false;
	}

	/**
	 * Prim clear obligation.
	 *
	 * @param scope
	 *            the scope
	 * @return the boolean
	 */
	@action (
			name = "clear_obligations",
			doc = @doc (
					value = "clear the obligation base",
					returns = "true if the base is cleared correctly",
					examples = { @example ("") }))
	public Boolean primClearObligation(final IScope scope) {
		BdiUtils.getBase(scope, MentalStateKind.OBLIGATION).clear();
		return true;
	}

	/**
	 * Prim add social link.
	 *
	 * @param scope
	 *            the scope
	 * @return the boolean
	 * @throws GamaRuntimeException
	 *             the gama runtime exception
	 */
	@action (
			name = "add_social_link",
			args = { @arg (
					name = SOCIALLINK,
					type = SocialLinkType.id,
					optional = true,
					doc = @doc ("social link to add to the base")) },
			doc = @doc (
					value = "add the social link to the social link base.",
					returns = "true if it is added in the base.",
					examples = { @example ("") }))
	public Boolean primAddSocialLink(final IScope scope) throws GamaRuntimeException {
		final SocialLink social = scope.getTypedArgIfExists(SOCIALLINK, SocialLinkType.id);
		return BdiUtils.addSocialLink(scope, social);
	}

	/**
	 * Gets the social link.
	 *
	 * @param scope
	 *            the scope
	 * @return the social link
	 * @throws GamaRuntimeException
	 *             the gama runtime exception
	 */
	@action (
			name = "get_social_link",
			args = { @arg (
					name = SOCIALLINK,
					type = SocialLinkType.id,
					optional = false,
					doc = @doc ("social link to check")) },
			doc = @doc (
					value = "get the social link (if several, returns the first one).",
					returns = "the social link if it is in the base.",
					examples = { @example ("get_social_link(new_social_link(agentA))") }))
	public SocialLink getSocialLink(final IScope scope) throws GamaRuntimeException {
		final SocialLink socialDirect =
				(SocialLink) (scope.hasArg(SOCIALLINK) ? scope.getArg(SOCIALLINK, SocialLinkType.id) : null);
		if (socialDirect != null) { return BdiUtils.getSocialLink(scope, socialDirect); }
		return null;
	}

	/**
	 * Gets the social link with agent.
	 *
	 * @param scope
	 *            the scope
	 * @return the social link with agent
	 * @throws GamaRuntimeException
	 *             the gama runtime exception
	 */
	@action (
			name = "get_social_link_with_agent",
			args = { @arg (
					name = "agent",
					type = IType.AGENT,
					optional = false,
					doc = @doc ("an agent with who I get a social link")) },
			doc = @doc (
					value = "get the social link with the agent concerned (if several, returns the first one).",
					returns = "the social link if it is in the base.",
					examples = { @example ("get_social_link_with_agent(agentA)") }))
	public SocialLink getSocialLinkWithAgent(final IScope scope) throws GamaRuntimeException {
		final IAgent agentDirect = (IAgent) (scope.hasArg("agent") ? scope.getArg("agent", IType.AGENT) : null);
		if (agentDirect != null) { return BdiUtils.getSocialLink(scope, new SocialLink(agentDirect)); }
		return null;
	}

	/**
	 * Prim test social with agent.
	 *
	 * @param scope
	 *            the scope
	 * @return the boolean
	 * @throws GamaRuntimeException
	 *             the gama runtime exception
	 */
	@action (
			name = "has_social_link",
			args = { @arg (
					name = SOCIALLINK,
					type = SocialLinkType.id,
					optional = true,
					doc = @doc ("social link to check")) },
			doc = @doc (
					value = "check if the social link base.",
					returns = "true if it is in the base.",
					examples = { @example ("") }))
	public Boolean primTestSocialWithAgent(final IScope scope) throws GamaRuntimeException {
		final SocialLink socialDirect =
				(SocialLink) (scope.hasArg(SOCIALLINK) ? scope.getArg(SOCIALLINK, SocialLinkType.id) : null);
		if (socialDirect != null) { return BdiUtils.hasSocialLink(scope, socialDirect); }
		return false;
	}

	/**
	 * Prim test social.
	 *
	 * @param scope
	 *            the scope
	 * @return the boolean
	 * @throws GamaRuntimeException
	 *             the gama runtime exception
	 */
	@action (
			name = "has_social_link_with_agent",
			args = { @arg (
					name = "agent",
					type = IType.AGENT,
					optional = true,
					doc = @doc ("an agent with who I want to check if I have a social link")) },
			doc = @doc (
					value = "check if the social link base.",
					returns = "true if it is in the base.",
					examples = { @example ("") }))
	public Boolean primTestSocial(final IScope scope) throws GamaRuntimeException {
		final IAgent agentDirect = (IAgent) (scope.hasArg("agent") ? scope.getArg("agent", IType.AGENT) : null);
		if (agentDirect != null) { return BdiUtils.hasSocialLink(scope, new SocialLink(agentDirect)); }
		return false;
	}

	/**
	 * Prim remove social link with agent.
	 *
	 * @param scope
	 *            the scope
	 * @return the boolean
	 * @throws GamaRuntimeException
	 *             the gama runtime exception
	 */
	@action (
			name = "remove_social_link",
			args = { @arg (
					name = SOCIALLINK,
					type = SocialLinkType.id,
					optional = true,
					doc = @doc ("social link to remove")) },
			doc = @doc (
					value = "removes the social link from the social relation base.",
					returns = "true if it is in the base.",
					examples = { @example ("") }))
	public Boolean primRemoveSocialLinkWithAgent(final IScope scope) throws GamaRuntimeException {
		final SocialLink socialDirect =
				(SocialLink) (scope.hasArg(SOCIALLINK) ? scope.getArg(SOCIALLINK, SocialLinkType.id) : null);
		if (socialDirect != null) { return BdiUtils.removeSocialLink(scope, socialDirect); }
		return false;
	}

	/**
	 * Prim remove social link.
	 *
	 * @param scope
	 *            the scope
	 * @return the boolean
	 * @throws GamaRuntimeException
	 *             the gama runtime exception
	 */
	@action (
			name = "remove_social_link_with_agent",
			args = { @arg (
					name = "agent",
					type = IType.AGENT,
					optional = true,
					doc = @doc ("an agent with who I get the social link to remove")) },
			doc = @doc (
					value = "removes the social link from the social relation base.",
					returns = "true if it is in the base.",
					examples = { @example ("") }))
	public Boolean primRemoveSocialLink(final IScope scope) throws GamaRuntimeException {
		final IAgent agentDirect = (IAgent) (scope.hasArg("agent") ? scope.getArg("agent", IType.AGENT) : null);
		if (agentDirect != null) { return BdiUtils.removeSocialLink(scope, new SocialLink(agentDirect)); }
		return false;
	}

	/**
	 * Prim clear social links.
	 *
	 * @param scope
	 *            the scope
	 * @return the boolean
	 */
	@action (
			name = "clear_social_links",
			doc = @doc (
					value = "clear the intention base",
					returns = "true if the base is cleared correctly",
					examples = { @example ("") }))
	public Boolean primClearSocialLinks(final IScope scope) {
		BdiUtils.getSocialBase(scope, SOCIALLINK_BASE).clear();
		return true;
	}

	/**
	 * Prim change liking.
	 *
	 * @param scope
	 *            the scope
	 * @return the boolean
	 * @throws GamaRuntimeException
	 *             the gama runtime exception
	 */
	@action (
			name = "change_liking",
			args = { @arg (
					name = "agent",
					type = IType.AGENT,
					optional = true,
					doc = @doc ("an agent with who I get a social link")),
					@arg (
							name = "liking",
							type = IType.FLOAT,
							optional = true,
							doc = @doc ("a value to change the liking value")) },
			doc = @doc (
					value = "changes the liking value of the social relation with the agent specified.",
					returns = "true if it worked.",
					examples = { @example ("") }))
	public Boolean primChangeLiking(final IScope scope) throws GamaRuntimeException {
		final IAgent agentDirect = (IAgent) (scope.hasArg("agent") ? scope.getArg("agent", IType.AGENT) : null);
		final Double likingDirect = (Double) (scope.hasArg("liking") ? scope.getArg("liking", IType.FLOAT) : 0.0);
		if (agentDirect != null) {
			final SocialLink tempSocial = BdiUtils.getSocialLink(scope, new SocialLink(agentDirect));
			if (tempSocial != null) {
				tempSocial.setLiking(tempSocial.getLiking() + likingDirect);
				if (tempSocial.getLiking() > 1.0) { tempSocial.setLiking(1.0); }
				if (tempSocial.getLiking() < -1.0) { tempSocial.setLiking(-1.0); }
				return true;
			}
		}
		return false;
	}

	/**
	 * Prim change dominance.
	 *
	 * @param scope
	 *            the scope
	 * @return the boolean
	 * @throws GamaRuntimeException
	 *             the gama runtime exception
	 */
	@action (
			name = "change_dominance",
			args = { @arg (
					name = "agent",
					type = IType.AGENT,
					optional = true,
					doc = @doc ("an agent with who I get a social link")),
					@arg (
							name = "dominance",
							type = IType.FLOAT,
							optional = true,
							doc = @doc ("a value to change the dominance value")) },
			doc = @doc (
					value = "changes the dominance value of the social relation with the agent specified.",
					returns = "true if it worked.",
					examples = { @example ("") }))
	public Boolean primChangeDominance(final IScope scope) throws GamaRuntimeException {
		final IAgent agentDirect = (IAgent) (scope.hasArg("agent") ? scope.getArg("agent", IType.AGENT) : null);
		final Double dominanceDirect =
				(Double) (scope.hasArg("dominance") ? scope.getArg("dominance", IType.FLOAT) : 0.0);
		if (agentDirect != null) {
			final SocialLink tempSocial = BdiUtils.getSocialLink(scope, new SocialLink(agentDirect));
			if (tempSocial != null) {
				tempSocial.setDominance(tempSocial.getDominance() + dominanceDirect);
				if (tempSocial.getDominance() > 1.0) { tempSocial.setDominance(1.0); }
				if (tempSocial.getDominance() < -1.0) { tempSocial.setDominance(-1.0); }
				return true;
			}
		}
		return false;
	}

	/**
	 * Prim change solidarity.
	 *
	 * @param scope
	 *            the scope
	 * @return the boolean
	 * @throws GamaRuntimeException
	 *             the gama runtime exception
	 */
	@action (
			name = "change_solidarity",
			args = { @arg (
					name = "agent",
					type = IType.AGENT,
					optional = true,
					doc = @doc ("an agent with who I get a social link")),
					@arg (
							name = "solidarity",
							type = IType.FLOAT,
							optional = true,
							doc = @doc ("a value to change the solidarity value")) },
			doc = @doc (
					value = "changes the solidarity value of the social relation with the agent specified.",
					returns = "true if it worked.",
					examples = { @example ("") }))
	public Boolean primChangeSolidarity(final IScope scope) throws GamaRuntimeException {
		final IAgent agentDirect = (IAgent) (scope.hasArg("agent") ? scope.getArg("agent", IType.AGENT) : null);
		final Double solidarityDirect =
				(Double) (scope.hasArg("solidarity") ? scope.getArg("solidarity", IType.FLOAT) : 0.0);
		if (agentDirect != null) {
			final SocialLink tempSocial = BdiUtils.getSocialLink(scope, new SocialLink(agentDirect));
			if (tempSocial != null) {
				tempSocial.setSolidarity(tempSocial.getSolidarity() + solidarityDirect);
				if (tempSocial.getSolidarity() > 1.0) { tempSocial.setSolidarity(1.0); }
				if (tempSocial.getSolidarity() < 0.0) { tempSocial.setSolidarity(-1.0); }
				return true;
			}
		}
		return false;
	}

	/**
	 * Prim change familiarity.
	 *
	 * @param scope
	 *            the scope
	 * @return the boolean
	 * @throws GamaRuntimeException
	 *             the gama runtime exception
	 */
	@action (
			name = "change_familiarity",
			args = { @arg (
					name = "agent",
					type = IType.AGENT,
					optional = true,
					doc = @doc ("an agent with who I get a social link")),
					@arg (
							name = "familiarity",
							type = IType.FLOAT,
							optional = true,
							doc = @doc ("a value to change the familiarity value")) },
			doc = @doc (
					value = "changes the familiarity value of the social relation with the agent specified.",
					returns = "true if it worked.",
					examples = { @example ("") }))
	public Boolean primChangeFamiliarity(final IScope scope) throws GamaRuntimeException {
		final IAgent agentDirect = (IAgent) (scope.hasArg("agent") ? scope.getArg("agent", IType.AGENT) : null);
		final Double familiarityDirect =
				(Double) (scope.hasArg("familiarity") ? scope.getArg("familiarity", IType.FLOAT) : 0.0);
		if (agentDirect != null) {
			final SocialLink tempSocial = BdiUtils.getSocialLink(scope, new SocialLink(agentDirect));
			if (tempSocial != null) {
				tempSocial.setFamiliarity(tempSocial.getFamiliarity() + familiarityDirect);
				if (tempSocial.getFamiliarity() > 1.0) { tempSocial.setFamiliarity(1.0); }
				if (tempSocial.getFamiliarity() < 0.0) { tempSocial.setFamiliarity(0.0); }
				return true;
			}
		}
		return false;
	}

	/**
	 * Prim change trust.
	 *
	 * @param scope
	 *            the scope
	 * @return the boolean
	 * @throws GamaRuntimeException
	 *             the gama runtime exception
	 */
	@action (
			name = "change_trust",
			args = { @arg (
					name = "agent",
					type = IType.AGENT,
					optional = true,
					doc = @doc ("an agent with who I get a social link")),
					@arg (
							name = "trust",
							type = IType.FLOAT,
							optional = true,
							doc = @doc ("a value to change the trust value")) },
			doc = @doc (
					value = "changes the trust value of the social relation with the agent specified.",
					returns = "true if it worked.",
					examples = { @example ("") }))
	public Boolean primChangeTrust(final IScope scope) throws GamaRuntimeException {
		final IAgent agentDirect = (IAgent) (scope.hasArg("agent") ? scope.getArg("agent", IType.AGENT) : null);
		final Double trustDirect = (Double) (scope.hasArg("trust") ? scope.getArg("trust", IType.FLOAT) : 0.0);
		if (agentDirect != null) {
			final SocialLink tempSocial = BdiUtils.getSocialLink(scope, new SocialLink(agentDirect));
			if (tempSocial != null) {
				double trust = Math.min(1.0, Math.max(-1.0, tempSocial.getTrust() + trustDirect));
				tempSocial.setTrust(trust);
				return true;
			}
		}
		return false;
	}

	/**
	 * List social agent dead.
	 *
	 * @param scope
	 *            the scope
	 * @return the list
	 */
	private List<SocialLink> listSocialAgentDead(final IScope scope) {
		final List<SocialLink> tempPred = new ArrayList<>();
		for (final SocialLink pred : BdiUtils.getSocialBase(scope, SimpleBdiArchitecture.SOCIALLINK_BASE)) {
			if (pred.getAgent().dead()) { tempPred.add(pred); }
		}
		return tempPred;
	}

	/**
	 * Update social links.
	 *
	 * @param scope
	 *            the scope
	 */
	protected void updateSocialLinks(final IScope scope) {
		final IAgent agent = getCurrentAgent(scope);
		final Boolean use_social_architecture = scope.hasArg(USE_SOCIAL_ARCHITECTURE)
				? scope.getBoolArg(USE_SOCIAL_ARCHITECTURE) : useSocialArchitectureSlot.get(agent);
		if (use_social_architecture) {
			for (final SocialLink tempLink : listSocialAgentDead(scope)) {
				BdiUtils.removeFromBase(scope, tempLink, SimpleBdiArchitecture.SOCIALLINK_BASE);
			}
		}
	}

	/**
	 * Update norm violation.
	 *
	 * @param scope
	 *            the scope
	 */
	public void updateNormViolation(final IScope scope) {
		final IAgent agent = getCurrentAgent(scope);
		final Norm _persistentNorm = currentNormSlot.get(agent);
		// Double obedienceValue = (Double) scope.getAgent().getAttribute("obedience");

		for (final Norm tempNorm : BdiUtils.getNorms(scope)) {
			// si la norme est activable mais n'est pas activée, alors elle est violée (non prise en compte des
			// obligations)
			final NormStatement statement = tempNorm.getNormStatement();
			if (statement != null) {
				final boolean isContextConditionSatisfied = statement.getContextExpression() == null
						|| Cast.asBool(scope, statement.getContextExpression().value(scope));
				boolean isIntentionConditionSatisfied = false;
				if (currentIntention(scope) == null || statement.getIntentionExpression() == null
						|| statement.getIntentionExpression().value(scope) == null
						|| ((Predicate) statement.getIntentionExpression().value(scope))
								.equalsIntentionPlan(currentIntention(scope).getPredicate())) {
					isIntentionConditionSatisfied = true;
				}
				boolean isObligationConditionSatisfied = false;
				if (currentIntention(scope) != null && statement.getObligationExpression() != null
						&& statement.getObligationExpression().value(scope) != null) {
					isObligationConditionSatisfied = ((Predicate) statement.getObligationExpression().value(scope))
							.equalsIntentionPlan(currentIntention(scope).getPredicate());
				}
				// final boolean thresholdSatisfied = statement.getThreshold() == null
				// || obedienceValue >= (Double) statement.getThreshold().value(scope);
				if (isContextConditionSatisfied && isIntentionConditionSatisfied
						|| isContextConditionSatisfied && isObligationConditionSatisfied /* && thresholdSatisfied */) {
					if (_persistentNorm == null || !statement.equals(_persistentNorm.getNormStatement())) {
						tempNorm.violated(scope);
					} else if (statement.equals(_persistentNorm.getNormStatement())) { tempNorm.applied(scope); }
				}
			}
		}
	}

	/**
	 * Update norm lifetime.
	 *
	 * @param scope
	 *            the scope
	 */
	public void updateNormLifetime(final IScope scope) {
		for (final Norm tempNorm : BdiUtils.getNorms(scope)) { if (tempNorm != null) { tempNorm.updateLifeime(); } }
	}

	@Override
	public boolean init(final IScope scope) throws GamaRuntimeException {
		super.init(scope);
		// _consideringScope = scope;
		return true;
	}

	@Override
	public void verifyBehaviors(final ISpecies context) {}

}
