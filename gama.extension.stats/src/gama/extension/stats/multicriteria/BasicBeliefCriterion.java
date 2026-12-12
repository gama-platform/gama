/*******************************************************************************************************
 *
 * BasicBeliefCriterion.java, in gama.extension.stats, is part of the source code of the
 * GAMA modeling and simulation platform .
 *
 * (c) 2007-2024 UMI 209 UMMISCO IRD/SU & Partners (IRIT, MIAT, TLU, CTU)
 *
 * Visit https://github.com/gama-platform/gama for license information and contacts.
 * 
 ********************************************************************************************************/
package gama.extension.stats.multicriteria;

/**
 * A concrete {@link BeliefFunctionCriterion} criterion whose three basic belief assignment (BBA)
 * functions—"for", "against", and "ignorance"—are modelled as piecewise-linear functions of the
 * criterion value. The shape of each function is defined by two anchor thresholds {@code s1} and
 * {@code s2} and the corresponding belief masses at those thresholds.
 *
 * <p>For a given criterion value {@code a}:
 * <ul>
 *   <li>If {@code a ≤ s1}: the belief mass equals the value specified at {@code s1}
 *       ({@code v1InFavor} or {@code v1Against}).</li>
 *   <li>If {@code a ≥ s2}: the belief mass equals the value specified at {@code s2}
 *       ({@code v2InFavor} or {@code v2Against}).</li>
 *   <li>Otherwise: the belief mass is linearly interpolated between the two anchor points.</li>
 * </ul>
 *
 * <p>The ignorance mass is computed as {@code max(0, 1 - massePour(a) - masseContre(a))},
 * ensuring that the three masses always sum to at most 1.
 *
 * <p>Example usage:
 * <pre>{@code
 * // Criterion "cost": belief for being the best rises from 0.8 to 0.1 as value goes from 0 to 1.
 * BasicBeliefCriterion c = new BasicBeliefCriterion(
 *     "cost",
 *     0.0,  // s1 – lower threshold
 *     0.1,  // v2InFavor – "for" belief at s2
 *     0.8,  // v1InFavor – "for" belief at s1
 *     0.1,  // v1Against – "against" belief at s1
 *     0.8,  // v2Against – "against" belief at s2
 *     1.0   // s2 – upper threshold
 * );
 * }</pre>
 *
 * @author PTaillandier
 * @see BeliefFunctionCriterion
 * @see EvidenceTheory
 */
public class BasicBeliefCriterion extends BeliefFunctionCriterion {

	/**
	 * Lower threshold of the piecewise-linear zone. At or below this value the belief masses are
	 * constant and equal to {@code v1InFavor} and {@code v1Against} respectively.
	 */
	private double s1;

	/**
	 * The "for" belief mass at the upper threshold {@code s2}. When the criterion value is at or
	 * above {@code s2} the "for" mass is clamped to this value.
	 */
	private double v2InFavor;

	/**
	 * The "for" belief mass at the lower threshold {@code s1}. When the criterion value is at or
	 * below {@code s1} the "for" mass is clamped to this value.
	 */
	private double v1InFavor;

	/**
	 * The "against" belief mass at the lower threshold {@code s1}. When the criterion value is at
	 * or below {@code s1} the "against" mass is clamped to this value.
	 */
	private double v1Against;

	/**
	 * The "against" belief mass at the upper threshold {@code s2}. When the criterion value is at
	 * or above {@code s2} the "against" mass is clamped to this value.
	 */
	private double v2Against;

	/**
	 * Upper threshold of the piecewise-linear zone. At or above this value the belief masses are
	 * constant and equal to {@code v2InFavor} and {@code v2Against} respectively.
	 */
	private double s2;

	/**
	 * Pre-computed slope of the linear segment for the "for" belief function:
	 * {@code (v1InFavor - v2InFavor) / (s1 - s2)}.
	 * Set to {@code 0} when {@code s1 == s2} to avoid division by zero.
	 */
	private final double cdInFavor;

	/**
	 * Pre-computed intercept of the linear segment for the "for" belief function:
	 * {@code v1InFavor - cdInFavor * s1}.
	 */
	private final double rInFavor;

	/**
	 * Pre-computed slope of the linear segment for the "against" belief function:
	 * {@code (v1Against - v2Against) / (s1 - s2)}.
	 * Set to {@code 0} when {@code s1 == s2} to avoid division by zero.
	 */
	private final double cdAgainst;

	/**
	 * Pre-computed intercept of the linear segment for the "against" belief function:
	 * {@code v1Against - cdAgainst * s1}.
	 */
	private final double rAgainst;

	/**
	 * Constructs a piecewise-linear belief criterion. The slopes and intercepts of the linear
	 * interpolation segments are pre-computed from the supplied threshold and mass values.
	 *
	 * @param name
	 *            the name of this criterion; must match the corresponding key in each
	 *            {@link Candidate}'s criterion-value map
	 * @param s1
	 *            the lower threshold below which the belief masses are constant
	 * @param v2Pour
	 *            the "for" belief mass when the criterion value is at or above {@code s2}
	 * @param v1Pour
	 *            the "for" belief mass when the criterion value is at or below {@code s1}
	 * @param v1Contre
	 *            the "against" belief mass when the criterion value is at or below {@code s1}
	 * @param v2Contre
	 *            the "against" belief mass when the criterion value is at or above {@code s2}
	 * @param s2
	 *            the upper threshold above which the belief masses are constant; should satisfy
	 *            {@code s2 > s1} for a meaningful linear zone
	 */
	public BasicBeliefCriterion(final String name, final double s1, final double v2InFavor, final double v1InFavor,
			final double v1Against, final double v2Against, final double s2) {
		super(name);
		this.s1 = s1;
		this.v2InFavor = v2InFavor;
		this.v1InFavor = v1InFavor;
		this.v1Against = v1Against;
		this.v2Against = v2Against;
		this.s2 = s2;
		cdInFavor = s1 == s2 ? 0 : (v1InFavor - v2InFavor) / (s1 - s2);
		rInFavor = v1InFavor - cdInFavor * s1;
		cdAgainst = s1 == s2 ? 0 : (v1Against - v2Against) / (s1 - s2);
		rAgainst = v1Against - cdAgainst * s1;
	}

	/**
	 * Returns the lower threshold {@code s1}.
	 *
	 * @return the lower boundary of the linear interpolation zone
	 */
	public double getS1() {
		return s1;
	}

	/**
	 * Sets the lower threshold {@code s1}. Note that changing this value does not recompute the
	 * pre-calculated slopes and intercepts; use a new instance for updated parameters.
	 *
	 * @param s1
	 *            the new lower boundary of the linear interpolation zone
	 */
	public void setS1(final double s1) {
		this.s1 = s1;
	}

	/**
	 * Returns the "for" belief mass at the upper threshold {@code s2}.
	 *
	 * @return the "for" mass at {@code s2}
	 */
	public double getV2InFavor() {
		return v2InFavor;
	}

	/**
	 * Sets the "for" belief mass at the upper threshold {@code s2}.
	 *
	 * @param v2Pour
	 *            the new "for" mass at {@code s2}
	 */
	public void setV2InFavor(final double v2InFavor) {
		this.v2InFavor = v2InFavor;
	}

	/**
	 * Returns the "for" belief mass at the lower threshold {@code s1}.
	 *
	 * @return the "for" mass at {@code s1}
	 */
	public double getV1InFavor() {
		return v1InFavor;
	}

	/**
	 * Sets the "for" belief mass at the lower threshold {@code s1}.
	 *
	 * @param v1Pour
	 *            the new "for" mass at {@code s1}
	 */
	public void setV1InFavor(final double v1InFavor) {
		this.v1InFavor = v1InFavor;
	}

	/**
	 * Returns the "against" belief mass at the lower threshold {@code s1}.
	 *
	 * @return the "against" mass at {@code s1}
	 */
	public double getV1Against() {
		return v1Against;
	}

	/**
	 * Sets the "against" belief mass at the lower threshold {@code s1}.
	 *
	 * @param v1Contre
	 *            the new "against" mass at {@code s1}
	 */
	public void setV1Against(final double v1Against) {
		this.v1Against = v1Against;
	}

	/**
	 * Returns the "against" belief mass at the upper threshold {@code s2}.
	 *
	 * @return the "against" mass at {@code s2}
	 */
	public double getV2Against() {
		return v2Against;
	}

	/**
	 * Sets the "against" belief mass at the upper threshold {@code s2}.
	 *
	 * @param v2Contre
	 *            the new "against" mass at {@code s2}
	 */
	public void setV2Against(final double v2Against) {
		this.v2Against = v2Against;
	}

	/**
	 * Returns the upper threshold {@code s2}.
	 *
	 * @return the upper boundary of the linear interpolation zone
	 */
	public double getS2() {
		return s2;
	}

	/**
	 * Sets the upper threshold {@code s2}. Note that changing this value does not recompute the
	 * pre-calculated slopes and intercepts; use a new instance for updated parameters.
	 *
	 * @param s2
	 *            the new upper boundary of the linear interpolation zone
	 */
	public void setS2(final double s2) {
		this.s2 = s2;
	}

	/**
	 * Computes the "against" belief mass for a candidate whose criterion value is {@code a}. The
	 * result is piecewise linear:
	 * <ul>
	 *   <li>{@code v1Against} when {@code a ≤ s1}</li>
	 *   <li>{@code v2Against} when {@code a ≥ s2}</li>
	 *   <li>{@code a * cdAgainst + rAgainst} otherwise (linear interpolation)</li>
	 * </ul>
	 * When {@code s1 == s2} the function degenerates to the constant {@code v1Against}.
	 *
	 * @param a
	 *            the current numeric value of this criterion for a given candidate
	 * @return the "against" belief mass in {@code [0, 1]}
	 */
	@Override
	public double beliefMassAgainst(final double a) {
		if (s2 - s1 == 0) { return v1Against; }
		if (a <= s1) { return v1Against; }
		if (a >= s2) { return v2Against; }
		return a * cdAgainst + rAgainst;
	}

	/**
	 * Computes the ignorance belief mass for a candidate whose criterion value is {@code a}.
	 * Ignorance is the residual uncertainty that can be assigned neither to "for" nor to
	 * "against": {@code max(0, 1 - massePour(a) - masseContre(a))}.
	 *
	 * @param a
	 *            the current numeric value of this criterion for a given candidate
	 * @return the ignorance belief mass in {@code [0, 1]}
	 */
	@Override
	public double beliefMassIgnorance(final double a) {
		return Math.max(0, 1 - (beliefMassInFavor(a) + beliefMassAgainst(a)));
	}

	/**
	 * Computes the "for" belief mass for a candidate whose criterion value is {@code a}. The
	 * result is piecewise linear:
	 * <ul>
	 *   <li>{@code v1InFavor} when {@code a ≤ s1}</li>
	 *   <li>{@code v2InFavor} when {@code a ≥ s2}</li>
	 *   <li>{@code a * cdInFavor + rInFavor} otherwise (linear interpolation)</li>
	 * </ul>
	 * When {@code s1 == s2} the function degenerates to the constant {@code v1InFavor}.
	 *
	 * @param a
	 *            the current numeric value of this criterion for a given candidate
	 * @return the "for" belief mass in {@code [0, 1]}
	 */
	@Override
	public double beliefMassInFavor(final double a) {
		if (s2 - s1 == 0) { return v1InFavor; }
		if (a <= s1) { return v1InFavor; }
		if (a >= s2) { return v2InFavor; }
		return a * cdInFavor + rInFavor;
	}

}
