/*******************************************************************************************************
 *
 * CopingStatement.java, in gama.extension.bdi, is part of the source code of the
 * GAMA modeling and simulation platform .
 *
 * (c) 2007-2024 UMI 209 UMMISCO IRD/SU & Partners (IRIT, MIAT, TLU, CTU)
 *
 * Visit https://github.com/gama-platform/gama for license information and contacts.
 * 
 ********************************************************************************************************/


package gama.extension.bdi;

import java.util.List;

import gama.api.compilation.descriptions.IDescription;
import gama.api.exceptions.GamaRuntimeException;
import gama.api.gaml.expressions.IExpression;
import gama.api.gaml.statements.AbstractStatementSequence;
import gama.api.gaml.types.Cast;
import gama.api.gaml.types.IType;
import gama.api.runtime.scope.IScope;
import gama.annotations.doc;
import gama.annotations.example;
import gama.annotations.facet;
import gama.annotations.facets;
import gama.annotations.inside;
import gama.annotations.symbol;
import gama.annotations.constants.IKeyword;
import gama.annotations.support.IConcept;
import gama.annotations.support.ISymbolKind;

/**
 * The Class CopingStatement.
 */
@symbol (
		name = CopingStatement.COPING,
		kind = ISymbolKind.BEHAVIOR,
		with_sequence = true,
		concept = { IConcept.BDI })
@inside (
		symbols = { SimpleBdiArchitecture.SIMPLE_BDI, SimpleBdiArchitectureParallel.PARALLEL_BDI },
		kinds = { ISymbolKind.SPECIES, ISymbolKind.MODEL })
@facets (
		value = { @facet (
				name = CopingStatement.BELIEF,
				type = PredicateType.id,
				optional = true,
				doc = @doc ("The mandatory belief")),
				@facet (
						name = CopingStatement.DESIRE,
						type = PredicateType.id,
						optional = true,
						doc = @doc ("The mandatory desire")),
				@facet (
						name = CopingStatement.EMOTION,
						type = EmotionType.EMOTIONTYPE_ID,
						optional = true,
						doc = @doc ("The mandatory emotion")),
				@facet (
						name = CopingStatement.UNCERTAINTY,
						type = PredicateType.id,
						optional = true,
						doc = @doc ("The mandatory uncertainty")),
				@facet (
						name = CopingStatement.IDEAL,
						type = PredicateType.id,
						optional = true,
						doc = @doc ("The mandatory ideal")),
				@facet (
						name = CopingStatement.OBLIGATION,
						type = PredicateType.id,
						optional = true,
						doc = @doc ("The mandatory obligation")),
				@facet (
						name = CopingStatement.DESIRES,
						type = IType.LIST,
						of = PredicateType.id,
						optional = true,
						doc = @doc ("The mandatory desires")),
				@facet (
						name = CopingStatement.BELIEFS,
						type = IType.LIST,
						of = PredicateType.id,
						optional = true,
						doc = @doc ("The mandatory beliefs")),
				@facet (
						name = CopingStatement.EMOTIONS,
						type = IType.LIST,
						of = EmotionType.EMOTIONTYPE_ID,
						optional = true,
						doc = @doc ("The mandatory emotions")),
				@facet (
						name = CopingStatement.UNCERTAINTIES,
						type = IType.LIST,
						of = PredicateType.id,
						optional = true,
						doc = @doc ("The mandatory uncertainties")),
				@facet (
						name = CopingStatement.IDEALS,
						type = IType.LIST,
						of = PredicateType.id,
						optional = true,
						doc = @doc ("The mandatory ideals")),
				@facet (
						name = CopingStatement.OBLIGATIONS,
						type = IType.LIST,
						of = PredicateType.id,
						optional = true,
						doc = @doc ("The mandatory obligations")),
				@facet (
						name = CopingStatement.NEW_DESIRE,
						type = PredicateType.id,
						optional = true,
						doc = @doc ("The desire that will be added")),
				@facet (
						name = CopingStatement.NEW_BELIEF,
						type = PredicateType.id,
						optional = true,
						doc = @doc ("The belief that will be added")),
				@facet (
						name = CopingStatement.NEW_EMOTION,
						type = EmotionType.EMOTIONTYPE_ID,
						optional = true,
						doc = @doc ("The emotion that will be added")),
				@facet (
						name = CopingStatement.NEW_UNCERTAINTY,
						type = PredicateType.id,
						optional = true,
						doc = @doc ("The uncertainty that will be added")),
				@facet (
						name = CopingStatement.NEW_IDEAL,
						type = PredicateType.id,
						optional = true,
						doc = @doc ("The ideal that will be added")),
				@facet (
						name = CopingStatement.NEW_DESIRES,
						type = IType.LIST,
						of = PredicateType.id,
						optional = true,
						doc = @doc ("The desire that will be added")),
				@facet (
						name = CopingStatement.NEW_BELIEFS,
						type = IType.LIST,
						of = PredicateType.id,
						optional = true,
						doc = @doc ("The belief that will be added")),
				@facet (
						name = CopingStatement.NEW_EMOTIONS,
						type = IType.LIST,
						of = EmotionType.EMOTIONTYPE_ID,
						optional = true,
						doc = @doc ("The emotion that will be added")),
				@facet (
						name = CopingStatement.NEW_UNCERTAINTIES,
						type = IType.LIST,
						of = PredicateType.id,
						optional = true,
						doc = @doc ("The uncertainty that will be added")),
				@facet (
						name = CopingStatement.NEW_IDEALS,
						type = IType.LIST,
						of = PredicateType.id,
						optional = true,
						doc = @doc ("The ideals that will be added")),
				@facet (
						name = CopingStatement.REMOVE_BELIEFS,
						type = IType.LIST,
						of = PredicateType.id,
						optional = true,
						doc = @doc ("The belief that will be removed")),
				@facet (
						name = CopingStatement.REMOVE_DESIRES,
						type = IType.LIST,
						of = PredicateType.id,
						optional = true,
						doc = @doc ("The desire that will be removed")),
				@facet (
						name = CopingStatement.REMOVE_EMOTIONS,
						type = IType.LIST,
						of = EmotionType.EMOTIONTYPE_ID,
						optional = true,
						doc = @doc ("The emotion that will be removed")),
				@facet (
						name = CopingStatement.REMOVE_IDEALS,
						type = IType.LIST,
						of = PredicateType.id,
						optional = true,
						doc = @doc ("The ideals that will be removed")),
				@facet (
						name = CopingStatement.REMOVE_OBLIGATIONS,
						type = IType.LIST,
						of = PredicateType.id,
						optional = true,
						doc = @doc ("The obligation that will be removed")),
				@facet (
						name = CopingStatement.REMOVE_UNCERTAINTIES,
						type = IType.LIST,
						of = PredicateType.id,
						optional = true,
						doc = @doc ("The uncertainty that will be removed")),
				@facet (
						name = CopingStatement.REMOVE_BELIEF,
						type = PredicateType.id,
						optional = true,
						doc = @doc ("The belief that will be removed")),
				@facet (
						name = CopingStatement.REMOVE_IDEAL,
						type = PredicateType.id,
						optional = true,
						doc = @doc ("The ideal that will be removed")),
				@facet (
						name = CopingStatement.REMOVE_DESIRE,
						type = PredicateType.id,
						optional = true,
						doc = @doc ("The desire that will be removed")),
				@facet (
						name = CopingStatement.REMOVE_INTENTION,
						type = PredicateType.id,
						optional = true,
						doc = @doc ("The intention that will be removed")),
				@facet (
						name = CopingStatement.REMOVE_EMOTION,
						type = EmotionType.EMOTIONTYPE_ID,
						optional = true,
						doc = @doc ("The emotion that will be removed")),
				@facet (
						name = CopingStatement.REMOVE_UNCERTAINTY,
						type = PredicateType.id,
						optional = true,
						doc = @doc ("The uncertainty that will be removed")),
				@facet (
						name = CopingStatement.REMOVE_OBLIGATION,
						type = PredicateType.id,
						optional = true,
						doc = @doc ("The obligation that will be removed")),
				@facet (
						name = IKeyword.WHEN,
						type = IType.BOOL,
						optional = true,
						doc = @doc (" ")),
				@facet (
						name = CopingStatement.THRESHOLD,
						type = IType.FLOAT,
						optional = true,
						doc = @doc ("Threshold linked to the emotion.")),
				@facet (
						name = IKeyword.PARALLEL,
						type = { IType.BOOL, IType.INT },
						optional = true,
						doc = @doc ("setting this facet to 'true' allows 'perceive' to run concurrently with a parallel_bdi architecture; its splitting threshold follows the global thread-count preference. Setting it to an integer sets the splitting threshold, so populations at or below that size run sequentially. This facet is true by default.")),
				@facet (
						name = CopingStatement.STRENGTH,
						type = { IType.FLOAT, IType.INT },
						optional = true,
						doc = @doc ("The stregth of the mental state created")),
				@facet (
						name = "lifetime",
						type = IType.INT,
						optional = true,
						doc = @doc ("the lifetime value of the mental state created")),
				@facet (
						name = IKeyword.NAME,
						type = IType.ID,
						optional = true,
						doc = @doc ("The name of the rule")) },
		omissible = IKeyword.NAME)
@doc (
		value = "enables to add or remove mantal states depending on the emotions of the agent, after the emotional engine and before the cognitive or normative engine.",
		examples = {
				@example ("coping emotion: new_emotion(\"fear\") when: flip(0.5) new_desire: new_predicate(\"test\");") })

public class CopingStatement extends AbstractStatementSequence{
	
	/** The Constant COPING. */
	public static final String COPING = "coping";
	
	/** The Constant BELIEF. */
	public static final String BELIEF = "belief";
	
	/** The Constant DESIRE. */
	public static final String DESIRE = "desire";
	
	/** The Constant EMOTION. */
	public static final String EMOTION = "emotion";
	
	/** The Constant UNCERTAINTY. */
	public static final String UNCERTAINTY = "uncertainty";
	
	/** The Constant IDEAL. */
	public static final String IDEAL = "ideal";
	
	/** The Constant OBLIGATION. */
	public static final String OBLIGATION = "obligation";
	
	/** The Constant RULES. */
	public static final String RULES = "rules";
	
	/** The Constant BELIEFS. */
	public static final String BELIEFS = "beliefs";
	
	/** The Constant DESIRES. */
	public static final String DESIRES = "desires";
	
	/** The Constant EMOTIONS. */
	public static final String EMOTIONS = "emotions";
	
	/** The Constant UNCERTAINTIES. */
	public static final String UNCERTAINTIES = "uncertainties";
	
	/** The Constant IDEALS. */
	public static final String IDEALS = "ideals";
	
	/** The Constant OBLIGATIONS. */
	public static final String OBLIGATIONS = "obligations";
	
	/** The Constant NEW_DESIRE. */
	public static final String NEW_DESIRE = "new_desire";
	
	/** The Constant NEW_BELIEF. */
	public static final String NEW_BELIEF = "new_belief";
	
	/** The Constant NEW_EMOTION. */
	public static final String NEW_EMOTION = "new_emotion";
	
	/** The Constant NEW_UNCERTAINTY. */
	public static final String NEW_UNCERTAINTY = "new_uncertainty";
	
	/** The Constant NEW_IDEAL. */
	public static final String NEW_IDEAL = "new_ideal";
	
	/** The Constant REMOVE_BELIEF. */
	public static final String REMOVE_BELIEF = "remove_belief";
	
	/** The Constant REMOVE_DESIRE. */
	public static final String REMOVE_DESIRE = "remove_desire";
	
	/** The Constant REMOVE_INTENTION. */
	public static final String REMOVE_INTENTION = "remove_intention";
	
	/** The Constant REMOVE_EMOTION. */
	public static final String REMOVE_EMOTION = "remove_emotion";
	
	/** The Constant REMOVE_UNCERTAINTY. */
	public static final String REMOVE_UNCERTAINTY = "remove_uncertainty";
	
	/** The Constant REMOVE_IDEAL. */
	public static final String REMOVE_IDEAL = "remove_ideal";
	
	/** The Constant REMOVE_OBLIGATION. */
	public static final String REMOVE_OBLIGATION = "remove_obligation";
	
	/** The Constant NEW_DESIRES. */
	public static final String NEW_DESIRES = "new_desires";
	
	/** The Constant NEW_BELIEFS. */
	public static final String NEW_BELIEFS = "new_beliefs";
	
	/** The Constant NEW_EMOTIONS. */
	public static final String NEW_EMOTIONS = "new_emotions";
	
	/** The Constant NEW_UNCERTAINTIES. */
	public static final String NEW_UNCERTAINTIES = "new_uncertainties";
	
	/** The Constant NEW_IDEALS. */
	public static final String NEW_IDEALS = "new_ideals";
	
	/** The Constant REMOVE_BELIEFS. */
	public static final String REMOVE_BELIEFS = "remove_beliefs";
	
	/** The Constant REMOVE_DESIRES. */
	public static final String REMOVE_DESIRES = "remove_desires";
	
	/** The Constant REMOVE_EMOTIONS. */
	public static final String REMOVE_EMOTIONS = "remove_emotions";
	
	/** The Constant REMOVE_UNCERTAINTIES. */
	public static final String REMOVE_UNCERTAINTIES = "remove_uncertainties";
	
	/** The Constant REMOVE_IDEALS. */
	public static final String REMOVE_IDEALS = "remove_ideals";
	
	/** The Constant REMOVE_OBLIGATIONS. */
	public static final String REMOVE_OBLIGATIONS = "remove_obligations";
	
	/** The Constant STRENGTH. */
	public static final String STRENGTH = "strength";
	
	/** The Constant THRESHOLD. */
	public static final String THRESHOLD = "threshold";

	/** The when. */
	final IExpression<?> when;
	
	/** The parallel. */
	final IExpression<?> parallel;
	
	/** The belief. */
	final IExpression<?> belief;
	
	/** The desire. */
	final IExpression<?> desire;
	
	/** The emotion. */
	final IExpression<?> emotion;
	
	/** The uncertainty. */
	final IExpression<?> uncertainty;
	
	/** The ideal. */
	final IExpression<?> ideal;
	
	/** The obligation. */
	final IExpression<?> obligation;
	
	/** The beliefs. */
	final IExpression<?> beliefs;
	
	/** The desires. */
	final IExpression<?> desires;
	
	/** The emotions. */
	final IExpression<?> emotions;
	
	/** The uncertainties. */
	final IExpression<?> uncertainties;
	
	/** The ideals. */
	final IExpression<?> ideals;
	
	/** The obligations. */
	final IExpression<?> obligations;
	
	/** The new belief. */
	final IExpression<?> newBelief;
	
	/** The new desire. */
	final IExpression<?> newDesire;
	
	/** The new emotion. */
	final IExpression<?> newEmotion;
	
	/** The new uncertainty. */
	final IExpression<?> newUncertainty;
	
	/** The new ideal. */
	final IExpression<?> newIdeal;
	
	/** The remove belief. */
	final IExpression<?> removeBelief;
	
	/** The remove desire. */
	final IExpression<?> removeDesire;
	
	/** The remove intention. */
	final IExpression<?> removeIntention;
	
	/** The remove emotion. */
	final IExpression<?> removeEmotion;
	
	/** The remove uncertainty. */
	final IExpression<?> removeUncertainty;
	
	/** The remove ideal. */
	final IExpression<?> removeIdeal;
	
	/** The remove obligation. */
	final IExpression<?> removeObligation;
	
	/** The new beliefs. */
	final IExpression<?> newBeliefs;
	
	/** The new desires. */
	final IExpression<?> newDesires;
	
	/** The new emotions. */
	final IExpression<?> newEmotions;
	
	/** The new uncertainties. */
	final IExpression<?> newUncertainties;
	
	/** The new ideals. */
	final IExpression<?> newIdeals;
	
	/** The remove beliefs. */
	final IExpression<?> removeBeliefs;
	
	/** The remove desires. */
	final IExpression<?> removeDesires;
	
	/** The remove emotions. */
	final IExpression<?> removeEmotions;
	
	/** The remove uncertainties. */
	final IExpression<?> removeUncertainties;
	
	/** The remove ideals. */
	final IExpression<?> removeIdeals;
	
	/** The remove obligations. */
	final IExpression<?> removeObligations;
	
	/** The strength. */
	final IExpression<?> strength;
	
	/** The threshold. */
	final IExpression<?> threshold;
	
	/** The lifetime. */
	final IExpression<?> lifetime;

	private final BdiStatementSupport operations;
	
	/**
	 * Instantiates a new coping statement.
	 *
	 * @param desc the desc
	 */
	public CopingStatement(IDescription desc) {
		super(desc);
		when = getFacet(IKeyword.WHEN);
		belief = getFacet(CopingStatement.BELIEF);
		desire = getFacet(CopingStatement.DESIRE);
		emotion = getFacet(CopingStatement.EMOTION);
		uncertainty = getFacet(CopingStatement.UNCERTAINTY);
		ideal = getFacet(CopingStatement.IDEAL);
		obligation = getFacet(CopingStatement.OBLIGATION);
		beliefs = getFacet(CopingStatement.BELIEFS);
		desires = getFacet(CopingStatement.DESIRES);
		emotions = getFacet(CopingStatement.EMOTIONS);
		uncertainties = getFacet(CopingStatement.UNCERTAINTIES);
		ideals = getFacet(CopingStatement.IDEALS);
		obligations = getFacet(CopingStatement.OBLIGATIONS);
		newBelief = getFacet(CopingStatement.NEW_BELIEF);
		newDesire = getFacet(CopingStatement.NEW_DESIRE);
		newEmotion = getFacet(CopingStatement.NEW_EMOTION);
		newUncertainty = getFacet(CopingStatement.NEW_UNCERTAINTY);
		newIdeal = getFacet(CopingStatement.NEW_IDEAL);
		removeBelief = getFacet(CopingStatement.REMOVE_BELIEF);
		removeDesire = getFacet(CopingStatement.REMOVE_DESIRE);
		removeIntention = getFacet(CopingStatement.REMOVE_INTENTION);
		removeEmotion = getFacet(CopingStatement.REMOVE_EMOTION);
		removeUncertainty = getFacet(CopingStatement.REMOVE_UNCERTAINTY);
		removeIdeal = getFacet(CopingStatement.REMOVE_IDEAL);
		removeObligation = getFacet(CopingStatement.REMOVE_OBLIGATION);
		newBeliefs = getFacet(CopingStatement.NEW_BELIEFS);
		newDesires = getFacet(CopingStatement.NEW_DESIRES);
		newEmotions = getFacet(CopingStatement.NEW_EMOTIONS);
		newUncertainties = getFacet(CopingStatement.NEW_UNCERTAINTIES);
		newIdeals = getFacet(CopingStatement.NEW_IDEALS);
		removeBeliefs = getFacet(CopingStatement.REMOVE_BELIEFS);
		removeDesires = getFacet(CopingStatement.REMOVE_DESIRES);
		removeEmotions = getFacet(CopingStatement.REMOVE_EMOTIONS);
		removeUncertainties = getFacet(CopingStatement.REMOVE_UNCERTAINTIES);
		removeIdeals = getFacet(CopingStatement.REMOVE_IDEALS);
		removeObligations = getFacet(CopingStatement.REMOVE_OBLIGATIONS);
		strength = getFacet(CopingStatement.STRENGTH);
		threshold = getFacet(CopingStatement.THRESHOLD);
		lifetime = getFacet("lifetime");
		parallel = getFacet(IKeyword.PARALLEL);
		operations = new BdiStatementSupport(strength, lifetime);
	}

	@SuppressWarnings("unchecked")
	@Override
	public Object privateExecuteIn(IScope scope) throws GamaRuntimeException {
		if 			(newBelief == null && newDesire == null && newEmotion == null && newUncertainty == null
				&& removeBelief == null && removeDesire == null && removeIntention == null && removeEmotion == null
				&& removeUncertainty == null && newBeliefs == null && newDesires == null && newEmotions == null
				&& newUncertainties == null && removeBeliefs == null && removeDesires == null && removeEmotions == null
				&& removeUncertainties == null) {
			return null;
		}
		
		if(when != null && !Cast.asBool(scope, when.value(scope))) {
			return null;
		}


		if (!BdiStatementSupport.hasPredicate(scope, MentalStateKind.BELIEF, belief)
				|| !BdiStatementSupport.hasPredicate(scope, MentalStateKind.DESIRE, desire)
				|| !BdiStatementSupport.hasPredicate(scope, MentalStateKind.UNCERTAINTY, uncertainty)
				|| !BdiStatementSupport.hasPredicate(scope, MentalStateKind.IDEAL, ideal)
				|| !BdiStatementSupport.hasPredicate(scope, MentalStateKind.OBLIGATION, obligation)) {
			return super.privateExecuteIn(scope);
		}
		
		// here we make sure we have the proper conditions to add and remove the predicates asked by the user
		if (emotion != null && ! BdiUtils.hasEmotion(scope, (Emotion) emotion.value(scope))){
			return super.privateExecuteIn(scope);
		}
		if (!BdiStatementSupport.hasPredicates(scope, MentalStateKind.BELIEF, beliefs)) {
			return super.privateExecuteIn(scope);
		}
		if (!BdiStatementSupport.hasPredicates(scope, MentalStateKind.DESIRE, desires)) {
			return super.privateExecuteIn(scope);
		}
		if (!BdiStatementSupport.hasPredicates(scope, MentalStateKind.UNCERTAINTY, uncertainties)) {
			return super.privateExecuteIn(scope);
		}
		if (!BdiStatementSupport.hasPredicates(scope, MentalStateKind.IDEAL, ideals)) {
			return super.privateExecuteIn(scope);
		}
		// The plural obligation condition historically queries uncertainty, unlike the singular condition.
		if (!BdiStatementSupport.hasPredicates(scope, MentalStateKind.UNCERTAINTY, obligations)) {
			return super.privateExecuteIn(scope);
		}
		if (emotions != null && !BdiStatementSupport.hasEmotions(scope, (List<Emotion>) emotions.value(scope))) {
			return super.privateExecuteIn(scope);
		}
		if (threshold != null && (emotion == null || !BdiUtils.hasEmotion(scope, (Emotion) emotion.value(scope)) || BdiUtils.getEmotion(scope,(Emotion) emotion.value(scope)).intensity < (double) threshold.value(scope))) {
			return super.privateExecuteIn(scope);
		}
			
		addNewPredicates(scope);
		
		removePredicates(scope);
		
		addNewPredicateLists(scope);
		
		removePredicateLists(scope);
		
		return super.privateExecuteIn(scope);
	}
	
	/**
	 * Adds the lists of predicates described in variables new_desires, new_beliefs, new_emotions, new_uncertainties and new_ideals 
	 * into the SimpleBdiArchitecture's base
	 * @param scope
	 */
	private void addNewPredicateLists(IScope scope) {
		operations.addList(scope, MentalStateKind.DESIRE, newDesires, false);
		operations.addList(scope, MentalStateKind.BELIEF, newBeliefs, false);
		BdiStatementSupport.addEmotions(scope, newEmotions);
		operations.addList(scope, MentalStateKind.UNCERTAINTY, newUncertainties, false);
		operations.addList(scope, MentalStateKind.IDEAL, newIdeals, false);
	}	
	

	/**
	 * Adds the predicates described in variables new_desire, new_belief, new_emotion, new_uncertainty and new_ideal 
	 * into the SimpleBdiArchitecture's base
	 * @param scope
	 */
	private void addNewPredicates(IScope scope) {
		
		operations.add(scope, MentalStateKind.DESIRE, newDesire);
		operations.add(scope, MentalStateKind.BELIEF, newBelief);
		if (newEmotion != null) {
			BdiUtils.addEmotion(scope, (Emotion) newEmotion.value(scope));
		}
		operations.add(scope, MentalStateKind.UNCERTAINTY, newUncertainty);
		operations.add(scope, MentalStateKind.IDEAL, newIdeal);
	}
	

	/**
	 * Removes the predicates given in the variables: remove_belief, remove_desire, remove_emotion,
	 * remove_uncertaintie, remove_ideal and remove_obligation from the base in SimpleBdiArchitecture
	 * @param scope
	 */
	private void removePredicates(IScope scope) {

		BdiStatementSupport.remove(scope, MentalStateKind.BELIEF, removeBelief);
		BdiStatementSupport.remove(scope, MentalStateKind.DESIRE, removeDesire);
		BdiStatementSupport.remove(scope, MentalStateKind.INTENTION, removeIntention);
		if (removeEmotion != null) {
			final Emotion removeEmo = (Emotion) removeEmotion.value(scope);
			BdiUtils.removeEmotion(scope, removeEmo);
		}
		BdiStatementSupport.remove(scope, MentalStateKind.UNCERTAINTY, removeUncertainty);
		BdiStatementSupport.remove(scope, MentalStateKind.IDEAL, removeIdeal);
		BdiStatementSupport.remove(scope, MentalStateKind.OBLIGATION, removeObligation);
	}
	
	/**
	 * Removes the predicates given in the lists of predicates: remove_beliefs, remove_desires, remove_emotions,
	 * remove_uncertainties, remove_ideals and remove_obligations from the base in SimpleBdiArchitecture
	 * @param scope
	 */
	@SuppressWarnings ("unchecked")
	private void removePredicateLists(IScope scope) {
		BdiStatementSupport.removeList(scope, MentalStateKind.BELIEF, removeBeliefs);
		BdiStatementSupport.removeList(scope, MentalStateKind.DESIRE, removeDesires);
		BdiStatementSupport.removeEmotions(scope, removeEmotions);
		BdiStatementSupport.removeList(scope, MentalStateKind.UNCERTAINTY, removeUncertainties);
		BdiStatementSupport.removeList(scope, MentalStateKind.IDEAL, removeIdeals);
		// Preserve the legacy singular-facet guard, including its error when the plural facet is missing.
		if (removeObligation != null) {
			BdiStatementSupport.removeList(scope, MentalStateKind.OBLIGATION,
					(List<Predicate>) removeObligations.value(scope));
		}
	}
	
	
	/**
	 * Gets the parallel.
	 *
	 * @return the parallel
	 */
	public IExpression<?> getParallel() {
		return parallel;
	}
	
}
