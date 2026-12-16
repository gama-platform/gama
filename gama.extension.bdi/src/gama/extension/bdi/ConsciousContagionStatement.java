/*******************************************************************************************************
 *
 * ConsciousContagionStatement.java, in gama.extension.bdi, is part of the source code of the
 * GAMA modeling and simulation platform .
 *
 * (c) 2007-2024 UMI 209 UMMISCO IRD/SU & Partners (IRIT, MIAT, TLU, CTU)
 *
 * Visit https://github.com/gama-platform/gama for license information and contacts.
 * 
 ********************************************************************************************************/
package gama.extension.bdi;

import gama.api.GAMA;
import gama.api.compilation.descriptions.IDescription;
import gama.api.exceptions.GamaRuntimeException;
import gama.api.gaml.expressions.IExpression;
import gama.api.gaml.statements.AbstractStatement;
import gama.api.gaml.types.Cast;
import gama.api.gaml.types.IType;
import gama.api.kernel.agent.IAgent;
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
 * The Class ConsciousContagionStatement.
 */
@symbol(name = ConsciousContagionStatement.CONSCIOUSCONTAGION, kind = ISymbolKind.SINGLE_STATEMENT, with_sequence = false, concept = {
		IConcept.BDI })
@inside(kinds = { ISymbolKind.BEHAVIOR, ISymbolKind.SEQUENCE_STATEMENT })
@facets(value = {
		@facet(name = IKeyword.NAME, type = IType.ID, optional = true, doc = @doc("the identifier of the unconscious contagion")),
		@facet(name = ConsciousContagionStatement.EMOTIONDETECTED, type = EmotionType.EMOTIONTYPE_ID, optional = false, doc = @doc("the emotion that will start the contagion")),
		@facet(name = ConsciousContagionStatement.EMOTIONCREATED, type = EmotionType.EMOTIONTYPE_ID, optional = false, doc = @doc("the emotion that will be created with the contagion")),
		@facet(name = ConsciousContagionStatement.CHARISMA, type = IType.FLOAT, optional = true, doc = @doc("The charisma value of the perceived agent (between 0 and 1)")),
		@facet(name = IKeyword.WHEN, type = IType.BOOL, optional = true, doc = @doc("A boolean value to get the emotion only with a certain condition")),
		@facet(name = ConsciousContagionStatement.THRESHOLD, type = IType.FLOAT, optional = true, doc = @doc("The threshold value to make the contagion")),
		@facet(name = Emotion.DECAY, type = IType.FLOAT, optional = true, doc = @doc("The decay value of the emotion added to the agent (between 0 and 1)")),
		@facet(name = IKeyword.INTENSITY, type = IType.FLOAT, optional = true, doc = @doc("The intensity value of the emotion added to the agent (between 0 and 1)")),
		@facet(name = ConsciousContagionStatement.RECEPTIVITY, type = IType.FLOAT, optional = true, doc = @doc("The receptivity value of the current agent (between 0 and 1)")) }, omissible = IKeyword.NAME)
@doc(value = "enables to directly add an emotion of a perceived species if the perceived agent gets a particular emotion.", examples = {
		@example("conscious_contagion emotion_detected:fear emotion_created:fearConfirmed;"),
		@example("conscious_contagion emotion_detected:fear emotion_created:fearConfirmed charisma: 0.5 receptivity: 0.5;") })

public class ConsciousContagionStatement extends AbstractStatement {

	/** The Constant CONSCIOUSCONTAGION. */
	public static final String CONSCIOUSCONTAGION = "conscious_contagion";
	
	/** The Constant EMOTIONDETECTED. */
	public static final String EMOTIONDETECTED = "emotion_detected";
	
	/** The Constant EMOTIONCREATED. */
	public static final String EMOTIONCREATED = "emotion_created";
	
	/** The Constant CHARISMA. */
	public static final String CHARISMA = "charisma";
	
	/** The Constant RECEPTIVITY. */
	public static final String RECEPTIVITY = "receptivity";
	
	/** The Constant THRESHOLD. */
	public static final String THRESHOLD = "threshold";
	

	/** The name expr. */
	final IExpression nameExpr;
	
	/** The emotion detected. */
	final IExpression emotionDetected;
	
	/** The emotion created. */
	final IExpression emotionCreated;
	
	/** The charisma. */
	final IExpression charisma;
	
	/** The when. */
	final IExpression when;
	
	/** The receptivity. */
	final IExpression receptivity;
	
	/** The threshold. */
	final IExpression threshold;
	
	/** The decay. */
	final IExpression decay;
	
	/** The intensity. */
	final IExpression intensity;

	/**
	 * Instantiates a new conscious contagion statement.
	 *
	 * @param desc the desc
	 */
	public ConsciousContagionStatement(final IDescription desc) {
		super(desc);
		nameExpr = getFacet(IKeyword.NAME);
		emotionDetected = getFacet(ConsciousContagionStatement.EMOTIONDETECTED);
		emotionCreated = getFacet(ConsciousContagionStatement.EMOTIONCREATED);
		charisma = getFacet(ConsciousContagionStatement.CHARISMA);
		when = getFacet(IKeyword.WHEN);
		receptivity = getFacet(ConsciousContagionStatement.RECEPTIVITY);
		threshold = getFacet(ConsciousContagionStatement.THRESHOLD);
		decay = getFacet(Emotion.DECAY);
		intensity = getFacet(IKeyword.INTENSITY);
	}

	@Override
	protected Object privateExecuteIn(final IScope scope) throws GamaRuntimeException {
		final IAgent[] stack = scope.getAgentsStack();
		final IAgent mySelfAgent = stack[stack.length - 2];
		Double charismaValue = 1.0;
		Double receptivityValue = 1.0;
		Double thresholdValue = 0.25;
		Double decayValue = 0.0;
		Double intensityValue = 0.0;
		IScope scopeMySelf = null;
		
		if (mySelfAgent == null) {
			return null;
		} 
		scopeMySelf = mySelfAgent.getScope().copy("of ConsciousContagionStatement");
		scopeMySelf.push(mySelfAgent);
		try {
			
			if (when == null || Cast.asBool(scopeMySelf, when.value(scopeMySelf))) {
				if (emotionDetected != null && emotionCreated != null) {
					if (BdiUtils.hasEmotion(scope, (Emotion) emotionDetected.value(scope))) {
						if (charisma != null) {
							charismaValue = BdiUtils.clamp((double) charisma.value(scope), 0,1);
						} else {
							charismaValue = scope.getAgent().getAttribute(SimpleBdiArchitecture.CHARISMA_KEY);
						}
						if (receptivity != null) {
							receptivityValue = BdiUtils.clamp((double)receptivity.value(scopeMySelf), 0,1);
						} else {
							receptivityValue = mySelfAgent.getAttribute(SimpleBdiArchitecture.RECEPTIVITY_KEY);
						}
						if (threshold != null) {
							thresholdValue = BdiUtils.clamp((double) threshold.value(scopeMySelf),0,1);
						}
						if (charismaValue * receptivityValue >= thresholdValue) {
							final Emotion tempEmo = (Emotion) emotionCreated.value(scope);
							tempEmo.setAgentCause(scope.getAgent());
							if(decay != null){
								decayValue = BdiUtils.clamp((double) decay.value(scopeMySelf), 0,1);
							}
							tempEmo.setDecay(decayValue);
							if(intensity != null){
								intensityValue = BdiUtils.clamp((double)intensity.value(scopeMySelf),0,1);
							}
							tempEmo.setIntensity(intensityValue);
							BdiUtils.addEmotion(scopeMySelf, tempEmo);
						}
					}
				}
			}
		} finally {
			GAMA.releaseScope(scopeMySelf);
		}
		return null;
	}
}
