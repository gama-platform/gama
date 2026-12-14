/*******************************************************************************************************
 *
 * BeliefFunctionCriterion.java, in gama.extension.stats, is part of the source code of the
 * GAMA modeling and simulation platform .
 *
 * (c) 2007-2024 UMI 209 UMMISCO IRD/SU & Partners (IRIT, MIAT, TLU, CTU)
 *
 * Visit https://github.com/gama-platform/gama for license information and contacts.
 * 
 ********************************************************************************************************/
package gama.extension.stats.multicriteria;

/**
 * Abstract base class for a criterion used in the Evidence Theory (Dempster–Shafer) multi-criteria
 * decision making method. Each concrete subclass encodes three <em>basic belief assignment</em>
 * (BBA) functions for a single criterion:
 * <ul>
 *   <li><b>in favor</b>: the degree of belief that the candidate <em>is</em> the best choice
 *       according to this criterion.</li>
 *   <li><b>against</b>: the degree of belief that the candidate is <em>not</em> the
 *       best choice according to this criterion.</li>
 *   <li><b>ignorance</b>: the degree of uncertainty, i.e. the residual mass that is neither
 *       committed to "for" nor to "against".</li>
 * </ul>
 *
 * <p>All three mass values must satisfy: {@code inFavor + against + ignorance ≤ 1}.
 *
 * <p>Subclasses are used by {@link EvidenceTheory} to fuse evidence across multiple criteria and
 * derive a ranking of {@link Candidate} objects.
 *
 * @author PTaillandier
 * @see EvidenceTheory
 * @see BasicBeliefCriterion
 */
public abstract class BeliefFunctionCriterion {

	/**
	 * The name of this criterion. It must match the key used in the {@link Candidate#getValCriteria()}
	 * map so that the correct numeric value can be looked up during belief mass computation.
	 */
	private String name;

	/**
	 * Constructs a new criterion with the given name.
	 *
	 * @param name
	 *            the unique name of this criterion; must correspond to a key present in every
	 *            {@link Candidate}'s criterion-value map
	 */
	protected BeliefFunctionCriterion(final String name) {
		this.name = name;
	}

	/**
	 * Returns the name of this criterion.
	 *
	 * @return the criterion name; never {@code null} after construction
	 */
	public String getName() {
		return name;
	}

	/**
	 * Sets the name of this criterion.
	 *
	 * @param name
	 *            the new criterion name; must remain consistent with the keys in each
	 *            {@link Candidate}'s criterion-value map
	 */
	public void setName(final String name) {
		this.name = name;
	}

	/**
	 * Returns the name of this criterion as its string representation.
	 *
	 * @return the criterion name
	 */
	@Override
	public String toString() {
		return name;
	}

	/**
	 * Computes a hash code based solely on the criterion name.
	 *
	 * @return the hash code for this criterion
	 */
	@Override
	public int hashCode() {
		final int PRIME = 31;
		int result = 1;
		result = PRIME * result + (name == null ? 0 : name.hashCode());
		return result;
	}

	/**
	 * Checks equality based on the criterion name. Two criteria are considered equal when they
	 * share the same name, regardless of their internal belief function parameters.
	 *
	 * @param obj
	 *            the object to compare with this criterion
	 * @return {@code true} if {@code obj} is a {@code BeliefFunctionCriterion} with the same
	 *         name; {@code false} otherwise
	 */
	@Override
	public boolean equals(final Object obj) {
		if ( this == obj ) { return true; }
		if ( obj == null ) { return false; }
		if ( getClass() != obj.getClass() ) { return false; }
		final BeliefFunctionCriterion other = (BeliefFunctionCriterion) obj;
		if ( name == null ) {
			if ( other.name != null ) { return false; }
		} else if ( !name.equals(other.name) ) { return false; }
		return true;
	}

	/**
	 * Computes the "for" belief mass for this criterion at the given criterion value. This mass
	 * represents the degree of evidence, according to this single criterion, that the candidate
	 * whose value is {@code a} <em>is</em> the best alternative.
	 *
	 * @param a
	 *            the current numeric value of this criterion for a given candidate
	 * @return a value in {@code [0, 1]} representing how strongly this criterion supports the
	 *         hypothesis that the candidate is the best choice
	 */
	public abstract double beliefMassInFavor(double a);

	/**
	 * Computes the "against" belief mass for this criterion at the given criterion value. This mass
	 * represents the degree of evidence, according to this single criterion, that the candidate
	 * whose value is {@code a} is <em>not</em> the best alternative.
	 *
	 * @param a
	 *            the current numeric value of this criterion for a given candidate
	 * @return a value in {@code [0, 1]} representing how strongly this criterion opposes the
	 *         hypothesis that the candidate is the best choice
	 */
	public abstract double beliefMassAgainst(double a);

	/**
	 * Computes the ignorance belief mass for this criterion at the given criterion value. The
	 * ignorance mass is the residual uncertainty that cannot be assigned to either "for" or
	 * "against", and is typically computed as {@code max(0, 1 - inFavor - against)}.
	 *
	 * @param a
	 *            the current numeric value of this criterion for a given candidate
	 * @return a value in {@code [0, 1]} representing the degree of uncertainty about whether this
	 *         candidate is the best choice
	 */
	public abstract double beliefMassIgnorance(double a);

}
