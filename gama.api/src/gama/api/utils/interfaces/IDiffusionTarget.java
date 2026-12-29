/*******************************************************************************************************
 *
 * IDiffusionTarget.java, in gama.core, is part of the source code of the GAMA modeling and simulation platform .
 *
 * (c) 2007-2024 UMI 209 UMMISCO IRD/SU & Partners (IRIT, MIAT, TLU, CTU)
 *
 * Visit https://github.com/gama-platform/gama for license information and contacts.
 *
 ********************************************************************************************************/
package gama.api.utils.interfaces;

import gama.api.runtime.scope.IScope;

/**
 * The Interface IDiffusionTarget.
 */
public interface IDiffusionTarget {

	/**
	 * Gets the cols.
	 *
	 * @param scope
	 *            the scope
	 * @return the cols
	 */
	int getCols(IScope scope);

	/**
	 * Gets the rows.
	 *
	 * @param scope
	 *            the scope
	 * @return the rows
	 */
	int getRows(IScope scope);

	/**
	 * Gets the nb neighbours.
	 *
	 * @return the nb neighbours
	 */
	int getNbNeighbours();

	/**
	 * Gets the value at index.
	 *
	 * @param scope
	 *            the scope
	 * @param i
	 *            the i
	 * @param var_diffu
	 *            the var diffu
	 * @return the value at index
	 */
	double getValueAtIndex(IScope scope, int i, String var_diffu);

	/**
	 * Sets the value at index.
	 *
	 * @param scope
	 *            the scope
	 * @param i
	 *            the i
	 * @param var_diffu
	 *            the var diffu
	 * @param valToPut
	 *            the val to put
	 */
	void setValueAtIndex(IScope scope, int i, String var_diffu, double valToPut);

	/**
	 * Gets the values into.
	 *
	 * @param scope
	 *            the scope
	 * @param varName
	 *            the var name
	 * @param minValue
	 *            the min value
	 * @param input
	 *            the input
	 * @return the values into
	 */
	void getValuesInto(IScope scope, String varName, double minValue, double[] input);

	/**
	 * Gets the values into.
	 *
	 * @param scope
	 *            the scope
	 * @param varName
	 *            the var name
	 * @param input
	 *            the input
	 * @return the values into
	 */
	void getValuesInto(IScope scope, String varName, double[] input);

	/**
	 * Bulk writeback of diffused values (mirroring {@link #getValuesInto}), allowing grid targets to write directly
	 * into primitive arrays or typed attribute slots without per-cell boxing or attribute lookups.
	 */
	default void setValuesFrom(final IScope scope, final String varName, final double[] output, final double[] input,
			final int length, final double minValue, final boolean isGradient) {
		for (int i = 0; i < length; i++) {
			double valToPut = output[i];
			if (valToPut == -Double.MAX_VALUE) { continue; }
			if (isGradient) {
				if (valToPut <= input[i]) { continue; }
				if (valToPut < minValue) { valToPut = 0; }
			} else {
				valToPut = Math.max(valToPut, minValue);
			}
			setValueAtIndex(scope, i, varName, valToPut);
		}
	}

}
