/*******************************************************************************************************
 *
 * ProbabilisticTasksArchitecture.java, in gama.extension.architectures, is part of the source code of the
 * GAMA modeling and simulation platform .
 *
 * (c) 2007-2024 UMI 209 UMMISCO IRD/SU & Partners (IRIT, MIAT, TLU, CTU)
 *
 * Visit https://github.com/gama-platform/gama for license information and contacts.
 * 
 ********************************************************************************************************/
package gama.extension.architectures.tasks;

import java.util.Arrays;

import gama.annotations.doc;
import gama.annotations.skill;
import gama.annotations.support.IConcept;
import gama.api.exceptions.GamaRuntimeException;
import gama.api.gaml.symbols.ISymbol;
import gama.api.runtime.scope.IScope;

/**
 * The class ProbabilisticTasksArchitecture. Contrary to its parent, this class uses the weights as a support for making
 * a weighted probabilistic choice among the different tasks. If all tasks have the same weight, one is randomly chosen
 * each step.
 * 
 * @author drogoul
 * @since 22 dec. 2011
 * 
 */
@skill (
		name = ProbabilisticTasksArchitecture.PT,
		concept = { IConcept.ARCHITECTURE, IConcept.BEHAVIOR, IConcept.TASK_BASED })
@doc ("A control architecture, based on the concept of tasks, which are executed with a probability depending on their weight. This skill extends WeightedTasksArchitecture skills and have all his actions and variables")
public class ProbabilisticTasksArchitecture extends WeightedTasksArchitecture {

	/** The Constant PT. */
	public final static String PT = "probabilistic_tasks";
	
	/** The weights. */
	double[] weights;

	@Override
	protected WeightedTaskStatement chooseTask(final IScope scope) throws GamaRuntimeException {
		Double sum = 0d;
		for (int i = 0; i < weights.length; i++) {
			final double weight = tasks.get(i).computeWeight(scope);
			sum += weight;
			weights[i] = weight;
		}
		final Double choice = scope.getRandom().between(0d, sum);
		sum = 0d;
		for (int i = 0; i < weights.length; i++) {
			final double weight = weights[i];
			if (choice > sum && choice <= sum + weight) { return tasks.get(i); }
			sum += weight;
		}
		return null;
	}

	@Override
	public void setChildren(final Iterable<? extends ISymbol> commands) {
		super.setChildren(commands);
		weights = new double[tasks.size()];
		Arrays.fill(weights, 0d);
	}

}
