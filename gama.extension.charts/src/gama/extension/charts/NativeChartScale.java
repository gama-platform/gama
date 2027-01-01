/*******************************************************************************************************
 *
 * NativeChartScale.java, in gama.extension.charts, is part of the source code of the GAMA modeling and simulation
 * platform (v.2025-03).
 *
 * (c) 2007-2026 UMI 209 UMMISCO IRD/SU & Partners (IRIT, MIAT, ESPACE-DEV, CTU)
 *
 * Visit https://github.com/gama-platform/gama for license information and contacts.
 *
 ********************************************************************************************************/
package gama.extension.charts;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

/**
 * Axis coordinate transforms (linear and safe logarithmic), Jzy3d-inspired tick providers, number formatters, and
 * zero-allocation analytical geometric clippers for 2D chart plot regions.
 */
final class NativeChartScale {

	private static final double LOG10_INV = 1.0 / Math.log(10.0);

	private NativeChartScale() {}

	/** Single generated tick mark and formatted display label. */
	record Tick(double value, String label) {}

	/**
	 * Continuous 1D coordinate scale mapping domain/range data values onto a pixel interval {@code [pxStart, pxEnd]}.
	 * For vertical screen axes, {@code pxStart = plotBottom} and {@code pxEnd = plotTop}.
	 */
	static final class AxisScale {
		final double min;
		final double max;
		final boolean logScale;
		final float pxStart;
		final float pxEnd;
		private final boolean strictPositiveLog;
		private final double posLogFloor;
		private final double tMin;
		private final double invTSpan;

		AxisScale(final double min, final double max, final boolean logScale, final float pxStart, final float pxEnd) {
			this.min = min;
			this.max = max > min ? max : (logScale && min > 0.0 ? min * 10.0 : min + 1.0);
			this.logScale = logScale;
			this.strictPositiveLog = logScale && this.min > 0.0;
			this.posLogFloor = this.strictPositiveLog ? Math.max(Double.MIN_NORMAL, this.min * 1e-6) : 1.0;
			this.pxStart = pxStart;
			this.pxEnd = pxEnd;
			this.tMin = applyTransform(this.min);
			final double tMax = applyTransform(this.max);
			final double span = tMax - this.tMin;
			this.invTSpan = Math.abs(span) > 1e-15 ? 1.0 / span : 1.0;
		}

		float valueToPixel(final double v) {
			final double tv = applyTransform(v);
			final double u = (tv - tMin) * invTSpan;
			return (float) (pxStart + u * (pxEnd - pxStart));
		}

		double pixelToValue(final float px) {
			final float pSpan = pxEnd - pxStart;
			if (Math.abs(pSpan) < 1e-6f) return min;
			final double u = (px - pxStart) / pSpan;
			final double tv = tMin + u / invTSpan;
			return applyInverse(tv);
		}

		private double applyTransform(final double v) {
			if (!logScale) return v;
			if (strictPositiveLog) {
				return Math.log(Math.max(v, posLogFloor)) * LOG10_INV;
			}
			// Bi-symmetric log10 mapping around |v| <= 1.0 when zero or negative values exist on a log axis.
			if (v > 1.0) return 1.0 + Math.log(v) * LOG10_INV;
			if (v < -1.0) return -1.0 - Math.log(-v) * LOG10_INV;
			return v;
		}

		private double applyInverse(final double tv) {
			if (!logScale) return tv;
			if (strictPositiveLog) {
				return Math.pow(10.0, tv);
			}
			if (tv > 1.0) return Math.pow(10.0, tv - 1.0);
			if (tv < -1.0) return -Math.pow(10.0, -tv - 1.0);
			return tv;
		}
	}

	/**
	 * Computes resolved {@code [min, max]} bounds honoring explicit GAML range facets ({@code x_range}/{@code y_range},
	 * {@code x_min}/{@code x_max}, sliding interval windows), zero-baseline inclusion for bar/area/stack charts, and
	 * clean nice-number padding so live series axes remain visually stable.
	 */
	static double[] resolveAxisBounds(final double rawDataMin, final double rawDataMax, final boolean hasData,
			final ChartProperties.AxisRange rangeCfg, final boolean logScale, final boolean includeZero,
			final boolean snapToNiceBounds) {
		if (rangeCfg != null && rangeCfg.isUseMinMax()) {
			final double lo = rangeCfg.getMin();
			final double hi = rangeCfg.getMax();
			if (Double.isFinite(lo) && Double.isFinite(hi) && hi > lo) {
				return new double[] { lo, hi };
			}
		}

		double lo = hasData && Double.isFinite(rawDataMin) ? rawDataMin : (logScale ? 1.0 : 0.0);
		double hi = hasData && Double.isFinite(rawDataMax) ? rawDataMax : (logScale ? 10.0 : 1.0);

		if (includeZero && !logScale) {
			if (lo > 0.0) lo = 0.0;
			if (hi < 0.0) hi = 0.0;
		}

		// Sliding window interval mode (e.g. x_range: 100 -> shows [0, 100] initially, then [max - 100, max]).
		if (rangeCfg != null && rangeCfg.isUseInterval() && rangeCfg.getInterval() > 0.0
				&& Double.isFinite(rangeCfg.getInterval())) {
			final double interval = rangeCfg.getInterval();
			hi = Math.max(lo + interval, hi);
			lo = hi - interval;
		} else {
			if (hi <= lo) {
				if (logScale && lo > 0.0) {
					lo *= 0.5;
					hi = lo * 4.0;
				} else if (lo == 0.0) {
					hi = 1.0;
				} else {
					final double pad = Math.max(1e-6, Math.abs(lo) * 0.1);
					lo = (includeZero && !logScale && lo > 0.0) ? 0.0 : lo - pad;
					hi = hi + pad;
				}
			} else if (snapToNiceBounds && !logScale) {
				final double span = hi - lo;
				final double step = niceStep(span / 5.0);
				if (step > 0.0 && Double.isFinite(step)) {
					final boolean pinZeroLo = includeZero && lo >= 0.0;
					final boolean pinZeroHi = includeZero && hi <= 0.0;
					lo = pinZeroLo ? 0.0 : Math.floor(lo / step + 1e-9) * step;
					hi = pinZeroHi ? 0.0 : Math.ceil(hi / step - 1e-9) * step;
					if (hi <= lo) hi = lo + step;
				}
			}
		}

		if (rangeCfg != null) {
			if (rangeCfg.isUseMin() && Double.isFinite(rangeCfg.getBoundMin())) {
				lo = rangeCfg.getBoundMin();
				if (hi <= lo) hi = lo + 1.0;
			}
			if (rangeCfg.isUseMax() && Double.isFinite(rangeCfg.getBoundMax())) {
				hi = rangeCfg.getBoundMax();
				if (lo >= hi) lo = hi - 1.0;
			}
		}
		return new double[] { lo, hi };
	}

	/**
	 * Generates non-overlapping tick marks and labels for linear or logarithmic scales, honoring explicit
	 * {@code tickUnit} and custom {@code serie_labels} overrides when configured.
	 */
	static List<Tick> generateTicks(final double min, final double max, final boolean logScale,
			final double explicitTickUnit, final int maxTicksHint, final DoubleList customValues,
			final List<String> customLabels) {
		final List<Tick> ticks = new ArrayList<>(16);
		if (!Double.isFinite(min) || !Double.isFinite(max) || max <= min) return ticks;

		final int targetMax = Math.clamp(maxTicksHint, 2, 24);

		// 1. Direct custom serie_labels emission when no explicit numeric tick_unit was forced.
		if (customValues != null && customLabels != null && !customValues.isEmpty() && explicitTickUnit <= 0.0) {
			final int n = Math.min(customValues.size(), customLabels.size());
			final double eps = (max - min) * 1e-6 + 1e-12;
			for (int i = 0; i < n; i++) {
				final double v = customValues.get(i);
				final String s = customLabels.get(i);
				if (Double.isFinite(v) && v >= min - eps && v <= max + eps && s != null && !s.isEmpty()) {
					ticks.add(new Tick(v, s));
				}
			}
			if (ticks.size() > targetMax) {
				final int stride = Math.max(1, (ticks.size() + targetMax - 1) / targetMax);
				final List<Tick> decimated = new ArrayList<>((ticks.size() + stride - 1) / stride);
				for (int i = 0; i < ticks.size(); i += stride) {
					decimated.add(ticks.get(i));
				}
				return decimated;
			}
			if (!ticks.isEmpty()) return ticks;
		}

		// 2. Logarithmic tick generation (positive decades across all magnitudes, or signed symlog decades).
		if (logScale && explicitTickUnit <= 0.0) {
			if (min > 0.0) {
				final int expMin = (int) Math.floor(Math.log10(min));
				final int expMax = (int) Math.ceil(Math.log10(max));
				final double decadeSpan = Math.log10(max) - Math.log10(min);
				final double[] mults = decadeSpan <= 2.2 ? new double[] { 1.0, 2.0, 5.0 } : new double[] { 1.0 };
				final int expStride = mults.length == 1
						? Math.max(1, (expMax - expMin + targetMax - 1) / targetMax) : 1;
				for (int e = expMin; e <= expMax; e += expStride) {
					final double base = Math.pow(10.0, e);
					for (final double m : mults) {
						final double v = m * base;
						if (v >= min * (1.0 - 1e-9) && v <= max * (1.0 + 1e-9)) {
							if (ticks.isEmpty() || Math.abs(ticks.get(ticks.size() - 1).value - v) > v * 1e-9) {
								ticks.add(new Tick(v, formatTickLabel(v, v * 0.1, customValues, customLabels)));
							}
						}
					}
				}
				if (ticks.size() >= 2) return ticks;
				ticks.clear();
			} else if (max > 10.0 || min < -10.0) {
				if (min < -1.0) {
					final int negMaxExp = (int) Math.floor(Math.log10(-min));
					final int stride = Math.max(1, (negMaxExp + 1) / Math.max(1, targetMax / 2));
					for (int e = negMaxExp; e >= 0; e -= stride) {
						final double v = -Math.pow(10.0, e);
						if (v >= min * (1.0 + 1e-9) && v <= max) {
							ticks.add(new Tick(v, formatTickLabel(v, Math.abs(v) * 0.1, customValues, customLabels)));
						}
					}
				}
				if (min <= 0.0 && max >= 0.0) {
					ticks.add(new Tick(0.0, formatTickLabel(0.0, 1.0, customValues, customLabels)));
				}
				if (max > 1.0) {
					final int posMaxExp = (int) Math.floor(Math.log10(max));
					final int stride = Math.max(1, (posMaxExp + 1) / Math.max(1, targetMax / 2));
					for (int e = 0; e <= posMaxExp; e += stride) {
						final double v = Math.pow(10.0, e);
						if (v >= min && v <= max * (1.0 + 1e-9)) {
							ticks.add(new Tick(v, formatTickLabel(v, v * 0.1, customValues, customLabels)));
						}
					}
				}
				if (ticks.size() >= 2) return ticks;
				ticks.clear();
			}
		}

		double step;
		if (explicitTickUnit > 0.0 && Double.isFinite(explicitTickUnit)) {
			step = explicitTickUnit;
			final double rawCount = (max - min) / step;
			if (rawCount > targetMax * 1.6) {
				final int mult = (int) Math.ceil(rawCount / targetMax);
				step *= mult;
			}
		} else {
			step = niceStep((max - min) / targetMax);
		}
		if (step <= 0.0 || !Double.isFinite(step)) return ticks;

		final double eps = step * 1e-6;
		final long firstIdx = (long) Math.ceil((min - eps) / step);
		final long lastIdx = (long) Math.floor((max + eps) / step);
		final long count = lastIdx - firstIdx + 1;
		if (count <= 0 || count > 256) return ticks;

		for (long idx = firstIdx; idx <= lastIdx; idx++) {
			double v = idx * step;
			if (Math.abs(v) < step * 1e-9) v = 0.0;
			if (v < min - eps || v > max + eps) continue;
			final String lbl = formatTickLabel(v, step, customValues, customLabels);
			if (customValues != null && lbl.isEmpty()) continue;
			ticks.add(new Tick(v, lbl));
		}
		return ticks;
	}

	static double niceStep(final double roughStep) {
		if (!Double.isFinite(roughStep) || roughStep <= 0.0) return 1.0;
		final double exp = Math.floor(Math.log10(roughStep));
		final double pow = Math.pow(10.0, exp);
		final double frac = roughStep / pow;
		final double niceFrac;
		if (frac <= 1.0) niceFrac = 1.0;
		else if (frac <= 2.0) niceFrac = 2.0;
		else if (frac <= 2.5) niceFrac = 2.5;
		else if (frac <= 5.0) niceFrac = 5.0;
		else niceFrac = 10.0;
		return niceFrac * pow;
	}

	static String formatTickLabel(final double value, final double step, final DoubleList customValues,
			final List<String> customLabels) {
		if (customValues != null && customLabels != null) {
			final int n = Math.min(customValues.size(), customLabels.size());
			final double tol = Math.max(1e-6, Math.abs(step) * 1e-3);
			for (int i = 0; i < n; i++) {
				if (Math.abs(customValues.get(i) - value) <= tol) {
					final String s = customLabels.get(i);
					return s != null ? s : "";
				}
			}
			return "";
		}
		return formatNumber(value, step);
	}

	static String formatNumber(final double value, final double step) {
		if (!Double.isFinite(value)) return "";
		if (Math.abs(value) < 1e-12) return "0";
		final double abs = Math.abs(value);
		if (abs >= 1e7 || (abs > 0.0 && abs < 1e-4)) {
			return String.format(Locale.ROOT, "%.2e", value);
		}
		if (step >= 1.0 && Math.abs(value - Math.rint(value)) < 1e-6) {
			return Long.toString(Math.round(value));
		}
		final int decimals = step > 0.0 ? Math.clamp((int) Math.ceil(-Math.log10(step) + 1e-9), 0, 5) : 2;
		if (decimals == 0 && Math.abs(value - Math.rint(value)) < 1e-6) {
			return Long.toString(Math.round(value));
		}
		final String raw = String.format(Locale.ROOT, "%." + Math.max(1, decimals) + "f", value);
		// Trim trailing fractional zeros cleanly (e.g. "2.50" -> "2.5", "3.00" -> "3").
		int end = raw.length();
		if (raw.indexOf('.') >= 0) {
			while (end > 0 && raw.charAt(end - 1) == '0') end--;
			if (end > 0 && raw.charAt(end - 1) == '.') end--;
		}
		return end == raw.length() ? raw : raw.substring(0, end);
	}

	// -------------------------------------------------------------------------
	// Zero-allocation 2D analytical clippers against plotArea [minX..maxX, minY..maxY]
	// -------------------------------------------------------------------------

	/**
	 * Clips segment {@code (x0, y0) -> (x1, y1)} against {@code [minX, minY, maxX, maxY]} using Liang-Barsky. Writes the
	 * clipped endpoints into {@code out4[0..3]} and returns {@code true} if visible.
	 */
	static boolean clipSegment(final float x0, final float y0, final float x1, final float y1, final float minX,
			final float minY, final float maxX, final float maxY, final float[] out4) {
		final float dx = x1 - x0;
		final float dy = y1 - y0;
		float t0 = 0f;
		float t1 = 1f;

		// Left (-dx, x0 - minX)
		if (dx == 0f) {
			if (x0 < minX || x0 > maxX) return false;
		} else {
			final float invDx = 1f / dx;
			float tNear = (minX - x0) * invDx;
			float tFar = (maxX - x0) * invDx;
			if (tNear > tFar) { final float tmp = tNear; tNear = tFar; tFar = tmp; }
			if (tNear > t0) t0 = tNear;
			if (tFar < t1) t1 = tFar;
			if (t0 > t1) return false;
		}

		// Top/Bottom
		if (dy == 0f) {
			if (y0 < minY || y0 > maxY) return false;
		} else {
			final float invDy = 1f / dy;
			float tNear = (minY - y0) * invDy;
			float tFar = (maxY - y0) * invDy;
			if (tNear > tFar) { final float tmp = tNear; tNear = tFar; tFar = tmp; }
			if (tNear > t0) t0 = tNear;
			if (tFar < t1) t1 = tFar;
			if (t0 > t1) return false;
		}

		out4[0] = x0 + t0 * dx;
		out4[1] = y0 + t0 * dy;
		out4[2] = x0 + t1 * dx;
		out4[3] = y0 + t1 * dy;
		return true;
	}

	/**
	 * Clips a convex or simple polygon (interleaved {@code xyIn[0..2*count-1]}) against {@code [minX, minY, maxX, maxY]}
	 * via 4-edge Sutherland-Hodgman into {@code xyOut} (using {@code xyTmp} as intermediate buffer; both must hold at
	 * least {@code 2 * (count + 8)} floats). Returns the clipped vertex count ({@code < 3} if fully clipped).
	 */
	static int clipPolygonToRect(final float[] xyIn, final int count, final float minX, final float minY,
			final float maxX, final float maxY, final float[] xyTmp, final float[] xyOut) {
		if (count < 3) return 0;
		int n = clipEdge(xyIn, count, minX, 0, xyTmp);
		if (n < 3) return 0;
		n = clipEdge(xyTmp, n, maxX, 1, xyOut);
		if (n < 3) return 0;
		n = clipEdge(xyOut, n, minY, 2, xyTmp);
		if (n < 3) return 0;
		return clipEdge(xyTmp, n, maxY, 3, xyOut);
	}

	private static int clipEdge(final float[] in, final int n, final float bound, final int edge, final float[] out) {
		int outCount = 0;
		float sx = in[(n - 1) * 2];
		float sy = in[(n - 1) * 2 + 1];
		boolean sInside = isInside(sx, sy, bound, edge);

		for (int i = 0; i < n; i++) {
			final float ex = in[i * 2];
			final float ey = in[i * 2 + 1];
			final boolean eInside = isInside(ex, ey, bound, edge);

			if (eInside) {
				if (!sInside) {
					outCount = emitIntersection(sx, sy, ex, ey, bound, edge, out, outCount);
				}
				out[outCount * 2] = ex;
				out[outCount * 2 + 1] = ey;
				outCount++;
			} else if (sInside) {
				outCount = emitIntersection(sx, sy, ex, ey, bound, edge, out, outCount);
			}
			sx = ex;
			sy = ey;
			sInside = eInside;
		}
		return outCount;
	}

	private static boolean isInside(final float x, final float y, final float bound, final int edge) {
		return switch (edge) {
			case 0 -> x >= bound; // x >= minX
			case 1 -> x <= bound; // x <= maxX
			case 2 -> y >= bound; // y >= minY
			default -> y <= bound; // y <= maxY
		};
	}

	private static int emitIntersection(final float sx, final float sy, final float ex, final float ey,
			final float bound, final int edge, final float[] out, final int outCount) {
		final float ix;
		final float iy;
		if (edge <= 1) {
			final float dx = ex - sx;
			final float t = Math.abs(dx) > 1e-12f ? (bound - sx) / dx : 0f;
			ix = bound;
			iy = sy + t * (ey - sy);
		} else {
			final float dy = ey - sy;
			final float t = Math.abs(dy) > 1e-12f ? (bound - sy) / dy : 0f;
			ix = sx + t * (ex - sx);
			iy = bound;
		}
		out[outCount * 2] = ix;
		out[outCount * 2 + 1] = iy;
		return outCount + 1;
	}
}
