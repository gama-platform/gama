/*******************************************************************************************************
 *
 * FieldDiffuser.java, in gama.core, is part of the source code of the GAMA modeling and simulation platform
 * (v.2025-03).
 *
 * (c) 2007-2026 UMI 209 UMMISCO IRD/SU & Partners (IRIT, MIAT, ESPACE-DEV, CTU)
 *
 * Visit https://github.com/gama-platform/gama for license information and contacts.
 *
 ********************************************************************************************************/
package gama.core.topology.grid;

import jdk.incubator.vector.DoubleVector;
import jdk.incubator.vector.VectorMask;
import jdk.incubator.vector.VectorSpecies;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.concurrent.ExecutionException;

import com.google.common.cache.CacheBuilder;
import com.google.common.cache.CacheLoader;
import com.google.common.cache.LoadingCache;
import com.google.common.collect.ListMultimap;
import com.google.common.collect.MultimapBuilder;

import gama.api.exceptions.GamaRuntimeException;
import gama.api.kernel.simulation.ISimulationAgent;
import gama.api.runtime.scope.IScope;
import gama.api.utils.interfaces.IDiffusionTarget;
import gama.dev.DEBUG;

/**
 * The Class FieldDiffuser.
 */
public class FieldDiffuser {

	static {
		// DEBUG.OFF();
	}

	// static ThreadLocal<FieldDiffuser> CACHE = new ThreadLocal<>();

	/** The cache. */
	static LoadingCache<ISimulationAgent, FieldDiffuser> CACHE =
			CacheBuilder.newBuilder().build(new CacheLoader<ISimulationAgent, FieldDiffuser>() {

				@Override
				public FieldDiffuser load(final ISimulationAgent sim) {
					FieldDiffuser diffuser = new FieldDiffuser(sim.getScope());
					DEBUG.OUT("Field Diffuser created for " + sim);
					sim.postEndAction(s -> diffuser.diffuse());
					sim.postDisposeAction(s -> {
						CACHE.invalidate(sim);
						return null;
					});
					return diffuser;
				}
			});

	// static SimulationLocal<FieldDiffuser> CACHE = SimulationLocal.withInitial(s -> {
	// FieldDiffuser diffuser = new FieldDiffuser(s);
	// s.getSimulation().postEndAction(scope -> diffuser.diffuse());
	// return diffuser;
	// });

	/**
	 * Gets the diffuser.
	 *
	 * @param scope
	 *            the scope
	 * @return the diffuser
	 */
	public static FieldDiffuser getDiffuser(final IScope scope) {
		try {
			return CACHE.get(scope.getSimulation());
		} catch (ExecutionException e) {
			e.printStackTrace();
		}
		return null;
	}

	/** The diffusions map. */
	protected final ListMultimap<DiffusionContext, GridDiffusion> diffusionsMap =
			MultimapBuilder.hashKeys(10).arrayListValues().build();

	/** The context. */
	protected DiffusionContext context;

	/** The diffusion. */
	protected GridDiffusion diffusion;

	/** The proportion. */
	private float proportion; // in case of "avoid_mask"

	/** The scope. */
	final IScope scope;

	/** Reusable per-simulation scratch buffers (grow-on-demand to avoid per-step reallocations across grids). */
	double[] input, output;

	/** Reusable scratch array for vectorized convolution edge fallback. */
	private final double[] tempSum = new double[SPECIES.length()];

	/** Reusable scratch array for avoid-mask redistribution indices. */
	private int[] nonMaskedIndices;

	/**
	 * Ensures {@link #nonMaskedIndices} can hold at least {@code required} elements.
	 */
	private int[] ensureNonMaskedIndices(final int required) {
		if (nonMaskedIndices == null || nonMaskedIndices.length < required) { nonMaskedIndices = new int[required]; }
		return nonMaskedIndices;
	}

	/**
	 * The Class DiffusionContext.
	 */
	// Structure of the Key for the map of diffusions.
	private static class DiffusionContext {

		/** The nb rows. */
		int nbRows;

		/** The nb cols. */
		int nbCols;

		/** The is torus. */
		boolean isTorus;

		/** The target. */
		IDiffusionTarget target;

		/** The var name. */
		final String varName;

		/**
		 * Instantiates a new diffusion context.
		 *
		 * @param var_name
		 *            the var name
		 * @param pop
		 *            the pop
		 */
		public DiffusionContext(final IScope scope, final String var_name, final IDiffusionTarget pop) {
			varName = var_name;
			nbRows = pop.getRows(scope);
			nbCols = pop.getCols(scope);
			isTorus = scope.getSimulation().getTopology().isTorus();
			target = pop;
		}

		@Override
		public int hashCode() {
			return varName.hashCode() + target.hashCode();
		}

		@Override
		public boolean equals(final Object obj) {
			if (obj == this) return true;
			if (!(obj instanceof DiffusionContext otherGrid)) return false;
			return otherGrid.varName.equals(varName) && otherGrid.target.equals(target);
		}
	}

	/**
	 * The Class GridDiffusion.
	 */
	private static class GridDiffusion {

		/** The use convolution. */
		public boolean useConvolution = true;

		/** The is gradient. */
		public boolean isGradient;

		/** The diffusion matrix. */
		public double[][] mask, diffusionMatrix;

		/** The min value. */
		public double minValue;

		/** The avoid mask. */
		public boolean avoidMask;

		/**
		 * Instantiates a new grid diffusion.
		 *
		 * @param use_convolution
		 *            the use convolution
		 * @param is_gradient
		 *            the is gradient
		 * @param mat_diffu
		 *            the mat diffu
		 * @param mask
		 *            the mask
		 * @param min_value
		 *            the min value
		 * @param avoid_mask
		 *            the avoid mask
		 */
		public GridDiffusion(final boolean use_convolution, final boolean is_gradient, final double[][] mat_diffu,
				final double[][] mask, final double min_value, final boolean avoid_mask) {
			useConvolution = use_convolution;
			diffusionMatrix = mat_diffu;
			this.mask = mask;
			isGradient = is_gradient;
			minValue = min_value;
			avoidMask = avoid_mask;
		}
	}

	/**
	 * Compare arrays.
	 *
	 * @param array1
	 *            the array 1
	 * @param array2
	 *            the array 2
	 * @return true, if successful
	 */
	public boolean compareArrays(final double[][] array1, final double[][] array2) {
		if (array1 == null) return array2 == null;
		if (array2 == null || array1.length != array2.length) return false;
		for (int i = 0; i < array1.length; i++) { if (!Arrays.equals(array1[i], array2[i])) return false; }
		return true;
	}

	/**
	 * Adds the diffusion.
	 *
	 * @param varDiffu
	 *            the var diffu
	 * @param pop
	 *            the pop
	 * @param method_diffu
	 *            the method diffu
	 * @param isGradient
	 *            the is gradient
	 * @param matDiffu
	 *            the mat diffu
	 * @param theMask
	 *            the the mask
	 * @param minValue
	 *            the min value
	 * @param avoidMask
	 *            the avoid mask
	 */
	public void addDiffusion(final String varDiffu, final IDiffusionTarget pop, final boolean method_diffu,
			final boolean isGradient, final double[][] matDiffu, final double[][] theMask, final double minValue,
			final boolean avoidMask) {
		// DEBUG.OUT("Diffusion added for diffuser of " + this.scope.getSimulation() + " with scope of "
		// + scope.getSimulation() + " for var " + varDiffu);
		final GridDiffusion newGridDiff =
				new GridDiffusion(method_diffu, isGradient, matDiffu, theMask, minValue, avoidMask);
		final DiffusionContext keyValue = new DiffusionContext(scope, varDiffu, pop);
		if (diffusionsMap.containsKey(keyValue)) {
			final List<GridDiffusion> listWithSameVar = new ArrayList<>(diffusionsMap.get(keyValue));
			// try to mix diffusions if possible
			for (final GridDiffusion gridToAnalyze : listWithSameVar) {
				if (gridToAnalyze != newGridDiff && gridToAnalyze.useConvolution == newGridDiff.useConvolution
						&& compareArrays(gridToAnalyze.mask, newGridDiff.mask)
						&& gridToAnalyze.isGradient == newGridDiff.isGradient
						&& gridToAnalyze.avoidMask == newGridDiff.avoidMask) {
					// we can add the two diffusion matrix
					diffusionsMap.remove(keyValue, gridToAnalyze);
					int iiLength = gridToAnalyze.diffusionMatrix.length;
					int cellNbiiToAddToGridToAnalyze = 0;
					int cellNbiiToAddToNewGrid = 0;
					if (gridToAnalyze.diffusionMatrix.length < newGridDiff.diffusionMatrix.length) {
						iiLength = newGridDiff.diffusionMatrix.length;
						cellNbiiToAddToGridToAnalyze =
								(newGridDiff.diffusionMatrix.length - gridToAnalyze.diffusionMatrix.length) / 2;
					} else if (gridToAnalyze.diffusionMatrix.length > newGridDiff.diffusionMatrix.length) {
						iiLength = newGridDiff.diffusionMatrix.length;
						cellNbiiToAddToNewGrid =
								(gridToAnalyze.diffusionMatrix.length - newGridDiff.diffusionMatrix.length) / 2;
					}
					int jjLength = gridToAnalyze.diffusionMatrix[0].length;
					int cellNbjjToAddToGridToAnalyze = 0;
					int cellNbjjToAddToNewGrid = 0;
					if (gridToAnalyze.diffusionMatrix[0].length < newGridDiff.diffusionMatrix[0].length) {
						jjLength = newGridDiff.diffusionMatrix[0].length;
						cellNbjjToAddToGridToAnalyze =
								(newGridDiff.diffusionMatrix[0].length - gridToAnalyze.diffusionMatrix[0].length) / 2;
					} else if (gridToAnalyze.diffusionMatrix[0].length > newGridDiff.diffusionMatrix[0].length) {
						jjLength = gridToAnalyze.diffusionMatrix[0].length;
						cellNbjjToAddToNewGrid =
								(gridToAnalyze.diffusionMatrix[0].length - newGridDiff.diffusionMatrix[0].length) / 2;
					}
					final double[][] newMat = new double[iiLength][jjLength];
					for (int ii = 0; ii < iiLength; ii++) {
						for (int jj = 0; jj < jjLength; jj++) {
							double result = 0;
							final int indexiForGridToAnalyze =
									gridToAnalyze.diffusionMatrix.length - iiLength + ii + cellNbiiToAddToGridToAnalyze;
							final int indexjForGridToAnalyze = gridToAnalyze.diffusionMatrix[0].length - jjLength + jj
									+ cellNbjjToAddToGridToAnalyze;
							if (indexiForGridToAnalyze >= 0
									&& indexiForGridToAnalyze < gridToAnalyze.diffusionMatrix.length
									&& indexjForGridToAnalyze >= 0
									&& indexjForGridToAnalyze < gridToAnalyze.diffusionMatrix[0].length) {
								result += gridToAnalyze.diffusionMatrix[indexiForGridToAnalyze][indexjForGridToAnalyze];
							}
							final int indexiForNewGridDiff =
									newGridDiff.diffusionMatrix.length - iiLength + ii + cellNbiiToAddToNewGrid;
							final int indexjForNewGridDiff =
									newGridDiff.diffusionMatrix[0].length - jjLength + jj + cellNbjjToAddToNewGrid;
							if (indexiForNewGridDiff >= 0 && indexiForNewGridDiff < newGridDiff.diffusionMatrix.length
									&& indexjForNewGridDiff >= 0
									&& indexjForNewGridDiff < newGridDiff.diffusionMatrix[0].length) {
								result += newGridDiff.diffusionMatrix[indexiForNewGridDiff][indexjForNewGridDiff];
							}
							newMat[ii][jj] = result;
						}
					}
					newGridDiff.diffusionMatrix = newMat;
				}
			}

		}
		diffusionsMap.put(keyValue, newGridDiff);
	}

	/**
	 * Instantiates a new field diffuser.
	 *
	 * @param scope
	 *            the scope
	 */
	public FieldDiffuser(final IScope scope) {
		this.scope = scope;
	}

	/**
	 * Load grid properties.
	 *
	 * @param pairVarGrid
	 *            the pair var grid
	 */
	public void loadGridProperties(final DiffusionContext pairVarGrid) {
		context = pairVarGrid;
	}

	/**
	 * Load diff properties.
	 *
	 * @param gridDiff
	 *            the grid diff
	 * @return true, if successful
	 */
	public boolean loadDiffProperties(final GridDiffusion gridDiff) {
		diffusion = gridDiff;
		if (gridDiff.avoidMask) {
			// compute proportion
			proportion = 0;
			for (final double[] element : diffusion.diffusionMatrix) {
				for (int j = 0; j < diffusion.diffusionMatrix[0].length; j++) { proportion += element[j]; }
			}
		}

		context.target.getValuesInto(scope, context.varName, diffusion.minValue, input);
		return true;

	}

	private static final VectorSpecies<Double> SPECIES = DoubleVector.SPECIES_PREFERRED;

	private void fastDiffusionWithConvolution() {
		final double[][] matrix = diffusion.diffusionMatrix;
		final int kRows = matrix.length;
		final int kCols = matrix[0].length;
		final int kCenterX = kCols / 2;
		final int kCenterY = kRows / 2;
		final int nbCols = context.nbCols;
		final int nbRows = context.nbRows;
		final double[] in = input;
		final double[] out = output;
		final int vecLen = SPECIES.length();

		// Pre-flatten the reversed kernel once so inner loops never re-index a 2D array.
		final double[] kFlat = new double[kRows * kCols];
		for (int m = 0; m < kRows; ++m) {
			final double[] row = matrix[kRows - m - 1];
			final int off = m * kCols;
			for (int n = 0; n < kCols; ++n) { kFlat[off + n] = row[kCols - n - 1]; }
		}

		final int yStart = Math.min(kCenterY, nbRows);
		final int yEnd = Math.max(yStart, nbRows - (kRows - 1 - kCenterY));
		final int xStart = Math.min(kCenterX, nbCols);
		final int xEndRaw = Math.max(xStart, nbCols - (kCols - 1 - kCenterX));
		final int xVecEnd = xStart + ((xEndRaw - xStart) / vecLen) * vecLen;

		// Top border rows (scalar with bounds checks)
		for (int j = 0; j < yStart; ++j) {
			convolveBorderRow(j, 0, nbCols, nbCols, nbRows, kRows, kCols, kCenterX, kCenterY, kFlat, in, out);
		}

		// Interior rows: vectorized main span has zero bounds checks, zero tempSum fill, and zero lane() loop.
		for (int j = yStart; j < yEnd; ++j) {
			convolveBorderRow(j, 0, xStart, nbCols, nbRows, kRows, kCols, kCenterX, kCenterY, kFlat, in, out);

			final int outRowOffset = j * nbCols;
			final int baseRow = (j - kCenterY) * nbCols;
			for (int i = xStart; i < xVecEnd; i += vecLen) {
				DoubleVector sumVec = DoubleVector.zero(SPECIES);
				final int baseCol = i - kCenterX;
				int kIdx = 0;
				for (int m = 0; m < kRows; ++m) {
					final int inRowBase = baseRow + m * nbCols + baseCol;
					for (int n = 0; n < kCols; ++n) {
						final double w = kFlat[kIdx++];
						if (w != 0.0) {
							final DoubleVector inVec = DoubleVector.fromArray(SPECIES, in, inRowBase + n);
							sumVec = inVec.fma(DoubleVector.broadcast(SPECIES, w), sumVec);
						}
					}
				}
				final int outIdx = outRowOffset + i;
				final DoubleVector outVec = DoubleVector.fromArray(SPECIES, out, outIdx);
				final VectorMask<Double> uninit = outVec.eq(-Double.MAX_VALUE);
				outVec.add(sumVec).blend(sumVec, uninit).intoArray(out, outIdx);
			}

			convolveBorderRow(j, xVecEnd, nbCols, nbCols, nbRows, kRows, kCols, kCenterX, kCenterY, kFlat, in, out);
		}

		// Bottom border rows (scalar with bounds checks)
		for (int j = yEnd; j < nbRows; ++j) {
			convolveBorderRow(j, 0, nbCols, nbCols, nbRows, kRows, kCols, kCenterX, kCenterY, kFlat, in, out);
		}
	}

	private static void convolveBorderRow(final int j, final int iStart, final int iEnd, final int nbCols,
			final int nbRows, final int kRows, final int kCols, final int kCenterX, final int kCenterY,
			final double[] kFlat, final double[] in, final double[] out) {
		final int outRowOffset = j * nbCols;
		for (int i = iStart; i < iEnd; ++i) {
			double sum = 0.0;
			int kIdx = 0;
			for (int m = 0; m < kRows; ++m) {
				final int jj = j + m - kCenterY;
				if (jj < 0 || jj >= nbRows) {
					kIdx += kCols;
					continue;
				}
				final int inRowOffset = jj * nbCols;
				for (int n = 0; n < kCols; ++n) {
					final double w = kFlat[kIdx++];
					final int ii = i + n - kCenterX;
					if (w != 0.0 && ii >= 0 && ii < nbCols) { sum += in[inRowOffset + ii] * w; }
				}
			}
			final int outIdx = outRowOffset + i;
			if (out[outIdx] == -Double.MAX_VALUE) {
				out[outIdx] = sum;
			} else {
				out[outIdx] += sum;
			}
		}
	}

	/**
	 * Diffusion with convolution.
	 */
	public void diffusionWithConvolution() {
		if (!context.isTorus && !diffusion.isGradient && diffusion.mask == null && !diffusion.avoidMask) {
			fastDiffusionWithConvolution();
			return;
		}

		// default method : convolution (row-major traversal matches output[j * nbCols + i] layout)

		final double[][] matrix = diffusion.diffusionMatrix;
		final int kRows = matrix.length;
		final int kCols = matrix[0].length;
		final int kCenterX = kCols / 2;
		final int kCenterY = kRows / 2;
		final int nbCols = context.nbCols;
		final int nbRows = context.nbRows;
		final boolean isTorus = context.isTorus;
		final boolean isGradient = diffusion.isGradient;
		final boolean avoidMask = diffusion.avoidMask;
		final double[][] mask = diffusion.mask;
		final boolean hasMask = mask != null;
		final double[] in = input;
		final double[] out = output;
		final int[] nonMaskedIndices = avoidMask ? ensureNonMaskedIndices(kRows * kCols) : null;

		for (int j = 0; j < nbRows; ++j) // output rows (contiguous in memory)
		{
			final int outRowOffset = j * nbCols;
			for (int i = 0; i < nbCols; ++i) // output columns
			{
				final int outIdx = outRowOffset + i;
				final boolean outCellMasked = avoidMask && hasMask && mask[i][j] != 1;
				double outVal = out[outIdx];
				double value_to_redistribute = 0;
				int nonMaskedCount = 0;
				for (int m = 0; m < kRows; ++m) // kernel rows
				{
					int jj = j + m - kCenterY;
					if (isTorus) {
						if (jj < 0) {
							jj = nbCols + jj;
						} else if (jj >= nbCols) { jj = jj - nbCols; }
					}
					if (jj < 0 || jj >= nbRows) { continue; }
					final int inRowOffset = jj * nbCols;
					final double[] kRow = matrix[kRows - m - 1];
					for (int n = 0; n < kCols; ++n) // kernel columns
					{
						// index of input signal, used for checking boundary
						int ii = i + n - kCenterX;
						if (isTorus) {
							if (ii < 0) {
								ii = nbRows + ii;
							} else if (ii >= nbRows) { ii = ii - nbRows; }
						}
						if (ii < 0 || ii >= nbCols) { continue; }
						if (hasMask && mask[ii][jj] != 1) { continue; }
						final int inIdx = inRowOffset + ii;
						final double contrib = in[inIdx] * kRow[kCols - n - 1];
						final double value_before_change = outVal;
						if (outVal == -Double.MAX_VALUE) {
							outVal = contrib;
						} else if (isGradient) {
							if (outVal < contrib) { outVal = contrib; }
						} else {
							outVal += contrib;
						}
						// undo the changes if "avoid_mask" and if the output cell is masked.
						if (outCellMasked) {
							value_to_redistribute += outVal;
							outVal = value_before_change;
							nonMaskedIndices[nonMaskedCount++] = inIdx;
						}
					}
				}
				out[outIdx] = outVal;
				if (value_to_redistribute != 0) {
					final double value_to_add = value_to_redistribute * proportion / nonMaskedCount;
					for (int index = 0; index < nonMaskedCount; index++) {
						final int outputIndex = nonMaskedIndices[index];
						if (output[outputIndex] == -Double.MAX_VALUE) {
							output[outputIndex] = value_to_add;
						} else if (!diffusion.isGradient) {
							output[outputIndex] += value_to_add;
						}
					}
				}
			}
		}
	}

	private void fastDiffusionWithDotProduct() {
		final int kRows = diffusion.diffusionMatrix.length;
		final int kCols = diffusion.diffusionMatrix[0].length;
		final int kCenterX = kCols / 2;
		final int kCenterY = kRows / 2;

		for (int ii = 0; ii < context.nbRows; ++ii) { // input rows
			for (int jj = 0; jj < context.nbCols; ++jj) { // input columns
				for (int m = 0; m < kRows; ++m) { // kernel rows
					for (int n = 0; n < kCols; ++n) { // kernel columns
						int i = ii + n - kCenterX;
						int j = jj + m - kCenterY;
						if (i >= 0 && i < context.nbCols && j >= 0 && j < context.nbRows) {
							final int outputIndex = j * context.nbCols + i;
							final int inputIndex = jj * context.nbCols + ii;
							final double matrixValue = diffusion.diffusionMatrix[m][n];
							if (output[outputIndex] == -Double.MAX_VALUE) {
								output[outputIndex] = input[inputIndex] * matrixValue;
							} else {
								output[outputIndex] += input[inputIndex] * matrixValue;
							}
						}
					}
				}
			}
		}
	}

	/**
	 * Diffusion with dot product.
	 */
	public void diffusionWithDotProduct() {
		if (!context.isTorus && !diffusion.isGradient && diffusion.mask == null && !diffusion.avoidMask) {
			fastDiffusionWithDotProduct();
			return;
		}

		// dot product

		final int kRows = diffusion.diffusionMatrix.length;
		final int kCols = diffusion.diffusionMatrix[0].length;

		final int kCenterX = kCols / 2;
		final int kCenterY = kRows / 2;
		final int[] nonMaskedIndices = ensureNonMaskedIndices(kRows * kCols);

		for (int ii = 0; ii < context.nbRows; ++ii) // input rows
		{
			for (int jj = 0; jj < context.nbCols; ++jj) // input columns
			{
				if (diffusion.mask == null || diffusion.mask[ii][jj] == 1) {
					// diffuse only if the input is not masked
					double value_to_redistribute = 0;
					int nonMaskedCount = 0;
					for (int m = 0; m < kRows; ++m) // kernel rows
					{
						for (int n = 0; n < kCols; ++n) // kernel columns
						{
							// index of output signal, used for checking
							// boundary
							int i = ii + n - kCenterX;
							int j = jj + m - kCenterY;
							// ignore output samples which are out of bound
							if (context.isTorus) {
								if (i < 0) {
									i = context.nbRows + i;
								} else if (i >= context.nbRows) { i = i - context.nbRows; }

								if (j < 0) {
									j = context.nbCols + j;
								} else if (j >= context.nbCols) { j = j - context.nbCols; }
							}
							// diffuse if the output value is in the grid
							if (i >= 0 && i < context.nbCols && j >= 0 && j < context.nbRows) {
								final double value_before_change = output[j * context.nbCols + i];
								final int outputIndex = j * context.nbCols + i;
								final int inputIndex = jj * context.nbCols + ii;
								final double matrixValue = diffusion.diffusionMatrix[m][n];
								if (output[outputIndex] == -Double.MAX_VALUE) {
									output[outputIndex] = input[inputIndex] * matrixValue;
								} else if (diffusion.isGradient) {
									if (output[outputIndex] < input[inputIndex] * matrixValue) {
										output[outputIndex] = input[inputIndex] * matrixValue;
									}
								} else {
									output[outputIndex] += input[inputIndex] * matrixValue;
								}

								// undo the changes if "avoid_mask" and if the
								// output cell is masked.
								if (diffusion.avoidMask
										&& (diffusion.mask == null ? false : diffusion.mask[i][j] != 1)) {
									value_to_redistribute += output[outputIndex];
									output[outputIndex] = value_before_change;
									if (diffusion.mask[ii][jj] == 1) {
										// input cell not masked
										nonMaskedIndices[nonMaskedCount++] = jj * context.nbCols + ii;
									}
								}
							}
						}
					}
					if (value_to_redistribute != 0) {
						final double value_to_add = value_to_redistribute * proportion / nonMaskedCount;
						for (int index = 0; index < nonMaskedCount; index++) {
							final int outputIndex = nonMaskedIndices[index];
							if (output[outputIndex] == -Double.MAX_VALUE) {
								output[outputIndex] = value_to_add;
							} else if (!diffusion.isGradient) {
								output[outputIndex] += value_to_add;
							}
						}
					}
				}
			}
		}
	}

	/**
	 * Finish diffusion.
	 */
	public void finishDiffusion() {
		final int length = context.nbCols * context.nbRows;
		for (int i = 0; i < length; i++) {
			double valToPut = output[i];
			if (valToPut == -Double.MAX_VALUE) { continue; }
			if (diffusion.isGradient) {
				if (valToPut <= input[i]) { continue; }
				if (valToPut < diffusion.minValue) { valToPut = 0; }
			} else {
				valToPut = Math.max(valToPut, diffusion.minValue);
			}
			context.target.setValueAtIndex(scope, i, context.varName, valToPut);
		}
	}

	/**
	 * Diffuse.
	 *
	 * @return the object
	 * @throws GamaRuntimeException
	 *             the gama runtime exception
	 */
	public Object diffuse() throws GamaRuntimeException {
		if (scope == null || scope.interrupted()) return false;
		diffusionsMap.asMap().forEach((context, diffusions) -> {
			loadGridProperties(context);
			final int length = context.nbCols * context.nbRows;
			// Grow-on-demand so diffusing multiple grids/fields of different sizes does not reallocate every step.
			if (input == null || input.length < length) {
				input = new double[length];
				output = new double[length];
			} else {
				Arrays.fill(input, 0, length, 0);
			}
			Arrays.fill(output, 0, length, -Double.MAX_VALUE);

			diffusions.forEach(diffusion -> {
				loadDiffProperties(diffusion);
				if (!diffusion.useConvolution) {
					diffusionWithDotProduct();
				} else {
					diffusionWithConvolution();
				}
				finishDiffusion();
			});
		});

		diffusionsMap.clear();
		return null;
	}

}
