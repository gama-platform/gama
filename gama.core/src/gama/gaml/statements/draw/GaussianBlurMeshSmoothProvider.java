/*******************************************************************************************************
 *
 * GaussianBlurMeshSmoothProvider.java, in gama.core, is part of the source code of the GAMA modeling and simulation
 * platform.
 *
 * (c) 2007-2024 UMI 209 UMMISCO IRD/SU & Partners (IRIT, MIAT, TLU, CTU)
 *
 * Visit https://github.com/gama-platform/gama for license information and contacts.
 *
 ********************************************************************************************************/
package gama.gaml.statements.draw;

import java.lang.ref.SoftReference;

import gama.api.ui.layers.IMeshSmoothProvider;

/**
 * The Class GaussianBlurMeshSmoothProvider. A "smoothing" algorithm based on an efficient approximation of a Gaussian
 * Blur. See http://blog.ivank.net/fastest-gaussian-blur.html *
 */
public class GaussianBlurMeshSmoothProvider implements IMeshSmoothProvider {

	/** Per-thread reusable scratch buffer for intermediate horizontal blur passes (never escapes {@link #smooth}). */
	private static final ThreadLocal<SoftReference<double[]>> SCRATCH = new ThreadLocal<>();

	private static double[] borrowScratch(final int length) {
		final SoftReference<double[]> ref = SCRATCH.get();
		double[] buf = ref == null ? null : ref.get();
		if (buf == null || buf.length < length) {
			buf = new double[length];
			SCRATCH.set(new SoftReference<>(buf));
		}
		return buf;
	}

	@Override
	public double[] smooth(final int cols, final int rows, final double[] data, final double noData, final int passes) {
		final int len = data.length;
		if (passes <= 0 || len == 0) return data.clone();
		final int nbBoxes = 3;
		final double wIdeal = Math.sqrt(12 * passes * passes / nbBoxes + 1); // Ideal averaging filter width
		double wl = Math.floor(wIdeal);
		if (wl % 2 == 0) { wl--; }
		final double wu = wl + 2;
		final double mIdeal = (12 * passes * passes - nbBoxes * wl * wl - 4 * nbBoxes * wl - 3 * nbBoxes) / (-4 * wl - 4);
		final long m = Math.round(mIdeal);
		final int r0 = (int) Math.round(((0 < m ? wl : wu) - 1) / 2);
		final int r1 = (int) Math.round(((1 < m ? wl : wu) - 1) / 2);
		final int r2 = (int) Math.round(((2 < m ? wl : wu) - 1) / 2);
		final int halfCols = cols / 2;
		final int halfRows = rows / 2;
		final boolean p0 = r0 <= halfCols && r0 <= halfRows;
		final boolean p1 = r1 <= halfCols && r1 <= halfRows;
		final boolean p2 = r2 <= halfCols && r2 <= halfRows;
		if (!p0 && !p1 && !p2) return data.clone();
		// Read pass 0 directly from data into a reusable thread-local scratch buffer, then write back into the single
		// returned output array (boxBlurHorizontal and boxBlurVertical operate on disjoint src/dst arrays).
		final double[] scratch = borrowScratch(len);
		final double[] output = new double[len];
		double[] src = data;
		if (p0) {
			boxBlurHorizontal(cols, rows, src, scratch, r0);
			boxBlurVertical(cols, rows, scratch, output, r0);
			src = output;
		}
		if (p1) {
			boxBlurHorizontal(cols, rows, src, scratch, r1);
			boxBlurVertical(cols, rows, scratch, output, r1);
			src = output;
		}
		if (p2) {
			boxBlurHorizontal(cols, rows, src, scratch, r2);
			boxBlurVertical(cols, rows, scratch, output, r2);
		}
		return output;
	}

	/**
	 * Box blur operating vertically
	 */
	void boxBlurVertical(final int cols, final int rows, final double[] src, final double[] dst, final int r) {
		double iarr = 1d / (r + r + 1);
		for (var i = 0; i < rows; i++) {
			var ti = i * cols;
			var li = ti;
			var ri = ti + r;
			var fv = src[ti];
			var lv = src[ti + cols - 1];
			var val = (r + 1) * fv;
			for (var j = 0; j < r; j++) { val += src[ti + j]; }
			for (var j = 0; j <= r; j++) {
				val += src[ri++] - fv;
				dst[ti++] = val * iarr;
			}
			for (var j = r + 1; j < cols - r; j++) {
				val += src[ri++] - src[li++];
				dst[ti++] = val * iarr;
			}
			for (var j = cols - r; j < cols; j++) {
				val += lv - src[li++];
				dst[ti++] = val * iarr;
			}
		}
	}

	/**
	 * Box blur operating horizontally
	 *
	 * @return the function
	 */
	void boxBlurHorizontal(final int cols, final int rows, final double[] src, final double[] dst, final int r) {
		double iarr = 1d / (r + r + 1);
		for (var i = 0; i < cols; i++) {
			var ti = i;
			var li = ti;
			var ri = ti + r * cols;
			var fv = src[ti];
			var lv = src[ti + cols * (rows - 1)];
			var val = (r + 1) * fv;
			for (var j = 0; j < r; j++) { val += src[ti + j * cols]; }
			for (var j = 0; j <= r; j++) {
				val += src[ri] - fv;
				dst[ti] = val * iarr;
				ri += cols;
				ti += cols;
			}
			for (var j = r + 1; j < rows - r; j++) {
				val += src[ri] - src[li];
				dst[ti] = val * iarr;
				li += cols;
				ri += cols;
				ti += cols;
			}
			for (var j = rows - r; j < rows; j++) {
				val += lv - src[li];
				dst[ti] = val * iarr;
				li += cols;
				ti += cols;
			}
		}
	}

}
