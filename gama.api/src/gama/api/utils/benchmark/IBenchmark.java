/*******************************************************************************************************
 *
 * IBenchmark.java, in gama.api, is part of the source code of the GAMA modeling and simulation platform .
 *
 * (c) 2007-2026 UMI 209 UMMISCO IRD/SU & Partners (IRIT, MIAT, TLU, CTU)
 *
 * Visit https://github.com/gama-platform/gama for license information and contacts.
 *
 ********************************************************************************************************/
package gama.api.utils.benchmark;

import gama.api.kernel.species.IExperimentSpecies;
import gama.api.runtime.scope.IScope;

/**
 * Records the time spent in the benchmarkable elements of an experiment. An implementation is contributed by the
 * platform core through {@link gama.api.GAMA#setBenchmarkFactory(java.util.function.Function)}.
 */
public interface IBenchmark {

	/**
	 * Starts recording the time spent executing the given element in the given scope.
	 *
	 * @param scope
	 *            the execution scope
	 * @param symbol
	 *            the element being executed
	 * @return a started stopwatch, to be closed when the execution of the element ends
	 */
	StopWatch record(IScope scope, IBenchmarkable symbol);

	/**
	 * Reports the recorded results for the given experiment and releases the resources held by this benchmark.
	 *
	 * @param experiment
	 *            the benchmarked experiment
	 */
	void saveAndDispose(IExperimentSpecies experiment);

}
