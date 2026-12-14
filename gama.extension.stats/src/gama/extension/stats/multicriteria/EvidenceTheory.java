/*******************************************************************************************************
 *
 * EvidenceTheory.java, in gama.extension.stats, is part of the source code of the
 * GAMA modeling and simulation platform .
 *
 * (c) 2007-2024 UMI 209 UMMISCO IRD/SU & Partners (IRIT, MIAT, TLU, CTU)
 *
 * Visit https://github.com/gama-platform/gama for license information and contacts.
 * 
 ********************************************************************************************************/
package gama.extension.stats.multicriteria;

import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.LinkedList;
import java.util.List;
import java.util.Map;

/**
 * Implementation of the <b>Dempster–Shafer Evidence Theory</b> (also called the theory of belief
 * functions) for multi-criteria decision making. Given a set of {@link Candidate} objects and a
 * list of {@link BeliefFunctionCriterion} criteria, this class fuses the basic belief
 * assignments (BBAs) produced by each criterion across all candidates and selects the best
 * alternative by maximising the <em>pignistic probability</em>.
 *
 * <p>The algorithm proceeds in three main phases:
 * <ol>
 *   <li><b>Local fusion per candidate</b>: for each candidate, the BBAs produced by every
 *       criterion are combined using the Dempster combination rule ({@code mergeLocalMasses})
 *       to yield a single aggregated BBA for that candidate.</li>
 *   <li><b>Hypothesis fusion</b>: the aggregated BBAs of all candidates are combined across
 *       the hypothesis space, building a {@code Propositions} object that holds a disjunctive
 *       set of propositions with their associated belief masses.</li>
 *   <li><b>Candidate selection</b>: the pignistic probability (BetP) is computed for each
 *       candidate from the fused propositions and the candidate with the highest BetP is
 *       returned as the best choice.</li>
 * </ol>
 *
 * <p>Two modes are available via the {@code simple} flag of {@link #decision}:
 * <ul>
 *   <li><b>Simple mode</b>: each candidate is treated independently; the BBAs are not fused
 *       across candidates (faster but less accurate for large sets).</li>
 *   <li><b>Full mode</b>: full Dempster combination across all candidates (default behaviour).</li>
 * </ul>
 *
 * <p>Example usage:
 * <pre>{@code
 * LinkedList<BeliefFunctionCriterion> criteria = new LinkedList<>();
 * criteria.add(new BasicBeliefCriterion("cost", 0.0, 0.1, 0.8, 0.1, 0.8, 1.0));
 * criteria.add(new BasicBeliefCriterion("quality", 0.0, 0.8, 0.1, 0.8, 0.1, 1.0));
 *
 * LinkedList<Candidate> candidates = new LinkedList<>();
 * // ... populate candidates ...
 *
 * EvidenceTheory et = new EvidenceTheory();
 * Candidate best = et.decision(criteria, candidates, false);
 * }</pre>
 *
 * @author PTaillandier
 * @see BeliefFunctionCriterion
 * @see BasicBeliefCriterion
 * @see Candidate
 */
public class EvidenceTheory {

	/**
	 * Combines the BBAs of two independent evidence sources using Dempster's combination rule.
	 * The resulting masses are computed as:
	 * <ul>
	 *   <li>{@code inFavor12 = m1.inFavor*m2.inFavor + m1.inFavor*m2.ign + m1.ign*m2.inFavor}</li>
	 *   <li>{@code against12 = m1.against*m2.against + m1.against*m2.ign + m1.ign*m2.against}</li>
	 *   <li>{@code ign12 = m1.ign * m2.ign}</li>
	 *   <li>{@code conflict12 = m1.inFavor*m2.against + m1.against*m2.inFavor + ...}</li>
	 * </ul>
	 *
	 * @param m1
	 *            the BBA of the first evidence source; must not be {@code null}
	 * @param m2
	 *            the BBA of the second evidence source; must not be {@code null}
	 * @return a new {@code BeliefMasses} representing the Dempster combination of {@code m1}
	 *         and {@code m2}
	 */
	private BeliefMasses mergeTwoLocalMasses(final BeliefMasses m1, final BeliefMasses m2) {
		// Create new belief masses corresponding to the merging of m1 and m2
		final BeliefMasses fusion = new BeliefMasses();
		// Update the values of these belief masses
		fusion.setInFavor(m1.inFavor * m2.inFavor + m1.inFavor * m2.ignorance + m1.ignorance * m2.inFavor);
		fusion.setAgainst(m1.against * m2.against + m1.against * m2.ignorance + m1.ignorance * m2.against);
		fusion.setIgnorance(m1.ignorance * m2.ignorance);
		fusion.setConflict(m1.inFavor * m2.against + m1.against * m2.inFavor
				+ m1.conflict * (m2.inFavor + m2.against + m2.ignorance + m2.conflict)
				+ m2.conflict * (m1.inFavor + m1.against + m1.ignorance));
		return fusion;
	}

	/**
	 * Sequentially combines a list of BBAs by applying the two-source Dempster rule
	 * ({@link #mergeTwoLocalMasses}) pairwise from left to right. The result is the
	 * Dempster combination of all sources in the list.
	 *
	 * @param masses
	 *            a non-empty linked list of {@code BeliefMasses} to fuse; must not be
	 *            {@code null}
	 * @return the combined {@code BeliefMasses}, or {@code null} if {@code masses} is empty
	 */
	private BeliefMasses mergeLocalMasses(final LinkedList<BeliefMasses> masses) {
		BeliefMasses fusion = null;
		// Iterate over all the belief masses
		for (final BeliefMasses mc : masses) {
			// If these are not the first belief masses of the set, merge them with the previous ones
			if (fusion != null) {
				fusion = mergeTwoLocalMasses(fusion, mc);
			} else {
				fusion = mc;
			}
		}
		return fusion;
	}

	/**
	 * Builds the full proposition space by fusing the per-candidate BBAs using Dempster's rule
	 * across the candidate hypothesis space.
	 *
	 * @param candidateMasses
	 *            a map from each {@link Candidate} (hypothesis) to its aggregated
	 *            {@code BeliefMasses}; must not be {@code null}
	 * @return a {@code Propositions} object containing the fused propositions and their belief
	 *         masses
	 */
	private Propositions mergeHypotheses(final Map<Candidate, BeliefMasses> candidateMasses) {
		final Propositions fusion = new Propositions(candidateMasses);
		return fusion;
	}

	/**
	 * Builds the proposition space in simple mode, where each candidate's BBA is treated as an
	 * independent, non-fused proposition without cross-candidate combination.
	 *
	 * @param candidateMasses
	 *            a map from each {@link Candidate} to its aggregated {@code BeliefMasses};
	 *            must not be {@code null}
	 * @return a {@code Propositions} object built from the individual candidate BBAs without
	 *         cross-candidate Dempster fusion
	 */
	private Propositions buildPropositions(final Map<Candidate, BeliefMasses> candidateMasses) {
		return new Propositions(candidateMasses, true);
	}

	/**
	 * Fuses the BBAs produced by all criteria for a single candidate into one aggregated BBA. For
	 * each criterion the three masses ({@code inFavor}, {@code against}, {@code ignorance}) are read
	 * from the criterion using the candidate's criterion value, assembled into a
	 * {@code BeliefMasses}, and then all criteria masses are combined sequentially with
	 * Dempster's rule.
	 *
	 * @param criteria
	 *            the ordered list of criteria whose BBAs are to be combined; must not be
	 *            {@code null}
	 * @param currentValues
	 *            the map from criterion name to numeric value for the current candidate; must
	 *            contain an entry for every criterion in {@code criteria}
	 * @return the aggregated {@code BeliefMasses} for this candidate after fusing all criteria
	 */
	private BeliefMasses mergeCriteria(final LinkedList<BeliefFunctionCriterion> criteria,
			final Map<String, Double> currentValues) {
		final LinkedList<BeliefMasses> masses = new LinkedList<>();
		// Iterate over the criteria
		for (final BeliefFunctionCriterion cfc : criteria) {
			final double valC = currentValues.get(cfc.getName()).doubleValue();

			// For each criterion, create and initialise a BeliefMasses object
			final BeliefMasses mc = new BeliefMasses(cfc.beliefMassInFavor(valC), cfc.beliefMassAgainst(valC),
					cfc.beliefMassIgnorance(valC), 0);
			masses.add(mc);
		}
		// Return the belief masses obtained after merging the criteria
		return mergeLocalMasses(masses);
	}

	/**
	 * Selects the best {@link Candidate} from the supplied list by applying Evidence Theory
	 * multi-criteria decision making. First, per-candidate BBAs are computed by fusing all
	 * criteria masses ({@link #mergeCriteria}). Then the propositions are built (either in simple
	 * or full hypothesis-fusion mode). Finally, the candidate that maximises the pignistic
	 * probability is returned.
	 *
	 * @param criteria
	 *            the list of criteria with their belief functions; must not be {@code null}
	 * @param cands
	 *            the list of candidates to evaluate; must not be {@code null} or empty
	 * @param simple
	 *            {@code true} to use the simplified (independent-BBAs) proposition building mode;
	 *            {@code false} to perform full Dempster cross-candidate fusion
	 * @return the candidate with the highest pignistic probability, or {@code null} if
	 *         {@code cands} is empty
	 */
	public Candidate decision(final LinkedList<BeliefFunctionCriterion> criteria, final LinkedList<Candidate> cands,
			final boolean simple) {
		// Iterate over all the possible candidates
		final Map<Candidate, BeliefMasses> candidateMasses = new HashMap<>();
		for (final Candidate cand : cands) {
			// For each candidate, compute the belief masses obtained after merging the criteria
			candidateMasses.put(cand, mergeCriteria(criteria, cand.getValCriteria()));
		}

		// Merge the hypotheses together
		Propositions propositions = null;
		if (simple) {
			propositions = buildPropositions(candidateMasses);
		} else {
			propositions = mergeHypotheses(candidateMasses);
		}

		// Choose the best candidate (the best interval): the one that maximises the pignistic
		// probability
		return chooseCandidate(propositions, cands);
	}

	/**
	 * Iterates over all candidates and returns the one with the highest pignistic probability
	 * ({@link #probaPignistic}). In case of a tie the first maximising candidate in iteration
	 * order is returned.
	 *
	 * @param propositions
	 *            the set of fused propositions with their belief masses; must not be {@code null}
	 * @param candidates
	 *            the ordered list of candidates to compare; must not be {@code null}
	 * @return the candidate with the highest pignistic probability, or {@code null} if
	 *         {@code candidates} is empty
	 */
	private Candidate chooseCandidate(final Propositions propositions, final LinkedList<Candidate> candidates) {
		// Iterate over all the candidates
		Candidate bestCand = null;
		double probaMax = -1;
		for (final Candidate cand : candidates) {
			// Compute, for each one, the pignistic probability that this candidate is the right one
			final double proba = probaPignistic(cand, propositions);
			if (proba > probaMax) {
				probaMax = proba;
				bestCand = cand;
			}
		}
		// Return the candidate that maximises the pignistic probability
		return bestCand;
	}

	/**
	 * Computes the pignistic probability (BetP) that the given candidate is the best choice,
	 * based on the fused propositions. The pignistic transformation distributes each proposition's
	 * belief mass equally among the hypotheses (candidates) it contains, and then normalises by
	 * the conflict coefficient:
	 * <pre>{@code
	 * BetP(cand) = coeffNorm * Σ { m(A) / |A| : cand ∈ A }
	 * }</pre>
	 * where {@code coeffNorm = 1 / (1 - m(∅))} handles the conflict mass.
	 *
	 * @param cand
	 *            the candidate for which the pignistic probability is computed; must not be
	 *            {@code null}
	 * @param propositions
	 *            the set of fused propositions; must not be {@code null}
	 * @return the pignistic probability that {@code cand} is the best choice, in {@code [0, 1]}
	 */
	private double probaPignistic(final Candidate cand, final Propositions propositions) {
		// Compute the normalisation coefficient
		final double coeffNorm = propositions.getCoeffNorm();
		// Iterate over the list of propositions
		double proba = 0;
		for (final Proposition prop : propositions.propositions) {
			// If the proposition states that this candidate may be the right one, take it into account
			// in the computation of the pignistic probability
			if (prop.getHypothesis().contains(cand)) {
				proba += prop.getBeliefMass() / prop.getHypothesis().size();
			}
		}
		// Normalise the probability
		return proba * coeffNorm;
	}

	// -----------------------------------------------------------------------------------------
	// Inner classes
	// -----------------------------------------------------------------------------------------

	/**
	 * Holds the four basic belief assignment (BBA) masses for a single source (criterion or
	 * aggregation of criteria) in the Dempster–Shafer framework:
	 * <ul>
	 *   <li>{@code inFavor} ("for"): belief that the candidate <em>is</em> the best choice.</li>
	 *   <li>{@code against} ("against"): belief that the candidate is <em>not</em> the best
	 *       choice.</li>
	 *   <li>{@code ignorance}: residual uncertainty uncommitted to either hypothesis.</li>
	 *   <li>{@code conflict}: mass arising from contradictions between sources during Dempster
	 *       combination; used for the normalisation coefficient.</li>
	 * </ul>
	 * The four values should sum to {@code 1} after a complete combination step.
	 *
	 * @author PTaillandier
	 */
	private class BeliefMasses {

		/**
		 * Belief mass representing the evidence in favour of the hypothesis "this candidate is the
		 * best choice". Must be in {@code [0, 1]}.
		 */
		double inFavor;

		/**
		 * Belief mass representing the evidence against the hypothesis "this candidate is the best
		 * choice" (equivalently, evidence that some other candidate is better). Must be in
		 * {@code [0, 1]}.
		 */
		double against;

		/**
		 * Belief mass representing the uncertainty: the source does not know whether the candidate
		 * is the best or not. Must be in {@code [0, 1]}.
		 */
		double ignorance;

		/**
		 * Belief mass representing the conflict accumulated during Dempster combination when two
		 * sources assign mass to mutually exclusive propositions. Must be in {@code [0, 1]}.
		 */
		double conflict;

		/**
		 * Constructs a fully initialised {@code BeliefMasses} with the four specified masses.
		 *
		 * @param inFavor
		 *            the "for" belief mass; must be in {@code [0, 1]}
		 * @param against
		 *            the "against" belief mass; must be in {@code [0, 1]}
		 * @param ignorance
		 *            the ignorance mass; must be in {@code [0, 1]}
		 * @param conflict
		 *            the conflict mass arising from Dempster combination; must be in {@code [0, 1]}
		 */
		public BeliefMasses(final double inFavor, final double against, final double ignorance, final double conflict) {
			super();
			this.inFavor = inFavor;
			this.against = against;
			this.ignorance = ignorance;
			this.conflict = conflict;
		}

		/**
		 * Constructs a {@code BeliefMasses} with all masses initialised to zero. Fields should
		 * be set via the individual setters before use.
		 */
		public BeliefMasses() {}

		/**
		 * Returns a string representation showing the four mass values.
		 *
		 * @return a human-readable description of this BBA
		 */
		@Override
		public String toString() {
			return "in favor: " + inFavor + " - against: " + against + " - ignorance: " + ignorance + " - conflict: "
					+ conflict;
		}

		/**
		 * Sets the "against" belief mass.
		 *
		 * @param against
		 *            the new "against" mass; must be in {@code [0, 1]}
		 */
		public void setAgainst(final double against) {
			this.against = against;
		}

		/**
		 * Sets the ignorance belief mass.
		 *
		 * @param ignorance
		 *            the new ignorance mass; must be in {@code [0, 1]}
		 */
		public void setIgnorance(final double ignorance) {
			this.ignorance = ignorance;
		}

		/**
		 * Sets the "for" belief mass.
		 *
		 * @param inFavor
		 *            the new "for" mass; must be in {@code [0, 1]}
		 */
		public void setInFavor(final double inFavor) {
			this.inFavor = inFavor;
		}

		/**
		 * Sets the conflict belief mass.
		 *
		 * @param conflict
		 *            the new conflict mass; must be in {@code [0, 1]}
		 */
		public void setConflict(final double conflict) {
			this.conflict = conflict;
		}
	}

	/**
	 * Represents a single disjunctive <em>proposition</em> in the Dempster–Shafer frame of
	 * discernment. A proposition is characterised by:
	 * <ul>
	 *   <li>A <em>hypothesis set</em> ({@code hypothesis}): the subset of {@link Candidate}
	 *       objects that are considered compatible with this proposition.</li>
	 *   <li>A <em>belief mass</em> ({@code beliefMass}): the amount of evidence committed to
	 *       this proposition; the empty set carries the conflict mass.</li>
	 *   <li>A stable numeric identifier ({@code id}) derived from the sorted indices of the
	 *       candidates in the hypothesis set, used for fast equality checks and map look-ups.</li>
	 * </ul>
	 *
	 * @author PTaillandier
	 */
	private class Proposition {

		/**
		 * The set of candidates (hypotheses) that are asserted to potentially be the best choice
		 * by this proposition. An empty list represents the conflict proposition (empty set in
		 * the frame of discernment).
		 */
		final LinkedList<Candidate> hypothesis;

		/**
		 * The basic belief mass assigned to this proposition, in {@code [0, 1]}. It is
		 * accumulated across fusions when multiple propositions with the same {@code id} are merged
		 * by {@link Propositions#addProposition}.
		 */
		double beliefMass;

		/**
		 * A stable integer identifier for this proposition, computed as the hash code of the
		 * sorted list of candidate indices in the hypothesis set. Used for fast equality checks
		 * and as a map key in {@link Propositions#addProposition}.
		 */
		final int id;

		/**
		 * Constructs a {@code Proposition} with the given hypothesis set and initial belief mass.
		 * The {@link #id} is computed from the sorted indices of all candidates in
		 * {@code hypothesis}.
		 *
		 * @param hypothese
		 *            the list of candidates that constitute the hypothesis; an empty list denotes
		 *            the conflict (empty-set) proposition
		 * @param masseCroyance
		 *            the initial belief mass assigned to this proposition; must be in {@code [0, 1]}
		 */
		public Proposition(final LinkedList<Candidate> hypothesis, final double beliefMass) {
			super();
			this.hypothesis = hypothesis;
			this.beliefMass = beliefMass;
			final List<Integer> cands = new ArrayList<>();
			for (final Candidate cand : hypothesis) {
				cands.add(cand.getIndex());
			}
			Collections.sort(cands);
			id = cands.hashCode();
		}

		/**
		 * Returns a human-readable representation showing the hypothesis set and its belief mass.
		 *
		 * @return a string of the form {@code "[candidate, ...] : mass"}
		 */
		@Override
		public String toString() {
			return this.hypothesis.toString() + " : " + beliefMass;
		}

		/**
		 * Returns the belief mass currently assigned to this proposition.
		 *
		 * @return the belief mass in {@code [0, 1]}
		 */
		public double getBeliefMass() {
			return beliefMass;
		}

		/**
		 * Returns the list of candidates that constitute the hypothesis of this proposition.
		 *
		 * @return the hypothesis set; an empty list denotes the conflict proposition
		 */
		public LinkedList<Candidate> getHypothesis() {
			return hypothesis;
		}

		/**
		 * Computes a hash code based on the enclosing {@link EvidenceTheory} instance and the
		 * proposition's {@link #id}.
		 *
		 * @return the hash code for this proposition
		 */
		@Override
		public int hashCode() {
			final int prime = 31;
			int result = 1;
			result = prime * result + getOuterType().hashCode();
			result = prime * result + id;
			return result;
		}

		/**
		 * Two propositions are equal when they belong to the same {@link EvidenceTheory} instance
		 * and have the same {@link #id} (i.e. the same set of candidate indices in their
		 * hypothesis).
		 *
		 * @param obj
		 *            the object to compare
		 * @return {@code true} if {@code obj} is a {@code Proposition} with the same outer
		 *         instance and the same {@code id}; {@code false} otherwise
		 */
		@Override
		public boolean equals(final Object obj) {
			if (this == obj) { return true; }
			if (obj == null) { return false; }
			if (getClass() != obj.getClass()) { return false; }
			final Proposition other = (Proposition) obj;
			if (!getOuterType().equals(other.getOuterType())) { return false; }
			if (id != other.id) { return false; }
			return true;
		}

		/**
		 * Returns the enclosing {@link EvidenceTheory} instance. Required for correct
		 * {@link #hashCode()} and {@link #equals(Object)} behaviour of this non-static inner class.
		 *
		 * @return the enclosing {@code EvidenceTheory} instance
		 */
		private EvidenceTheory getOuterType() {
			return EvidenceTheory.this;
		}

	}

	/**
	 * Manages the complete set of {@link Proposition} objects that result from combining the
	 * per-candidate BBAs across the entire candidate hypothesis space. It also maintains the
	 * normalisation coefficient {@code coeffNorm = 1 / (1 - m(∅))} used in the pignistic
	 * probability transform to redistribute the conflict mass.
	 *
	 * <p>Two construction modes are provided:
	 * <ul>
	 *   <li>{@link #Propositions(Map)}: full Dempster cross-candidate fusion.</li>
	 *   <li>{@link #Propositions(Map, boolean)}: if {@code simple=true}, each candidate's BBA is
	 *       added independently without cross-fusion.</li>
	 * </ul>
	 *
	 * @author PTaillandier
	 */
	private class Propositions {

		/**
		 * The complete list of disjunctive propositions after combining all candidate BBAs. Each
		 * element carries a subset of candidates as its hypothesis and an associated belief mass.
		 * The empty-hypothesis proposition (conflict mass) is also stored here.
		 */
		LinkedList<Proposition> propositions;

		/**
		 * The normalisation coefficient used in the pignistic probability transform:
		 * {@code 1 / (1 - m(∅))}, where {@code m(∅)} is the conflict mass. Equals {@code 1} when
		 * there is no conflict.
		 */
		private double coeffNorm;

		/**
		 * Constructs a {@code Propositions} object by performing full Dempster cross-candidate
		 * fusion. All candidate BBAs are iteratively combined so that every disjunctive subset
		 * of candidates gets a fused belief mass.
		 *
		 * @param candidateMasses
		 *            a map from each {@link Candidate} to its aggregated {@code BeliefMasses};
		 *            must not be {@code null}
		 */
		public Propositions(final Map<Candidate, BeliefMasses> candidateMasses) {
			this.propositions = new LinkedList<>();
			coeffNorm = 1;
			init(candidateMasses, false);
		}

		/**
		 * Constructs a {@code Propositions} object with a selectable combination mode.
		 *
		 * @param candidateMasses
		 *            a map from each {@link Candidate} to its aggregated {@code BeliefMasses};
		 *            must not be {@code null}
		 * @param simple
		 *            when {@code true} each candidate's BBA is added independently (no
		 *            cross-candidate Dempster fusion); when {@code false} full cross-candidate
		 *            fusion is performed (equivalent to calling {@link #Propositions(Map)})
		 */
		public Propositions(final Map<Candidate, BeliefMasses> candidateMasses, final boolean simple) {
			this.propositions = new LinkedList<>();
			coeffNorm = 1;
			init(candidateMasses, simple);
		}

		/**
		 * Initialises the proposition set from the per-candidate BBAs. In simple mode every
		 * candidate is initialised independently via {@link #initPropositions}. In full mode the
		 * first candidate initialises the set and each subsequent candidate's propositions are
		 * fused with the existing set using {@link #mergePropositions}.
		 *
		 * @param candidateMasses
		 *            the map from candidate to its aggregated BBA; must not be {@code null}
		 * @param simple
		 *            {@code true} for independent initialisation, {@code false} for full fusion
		 */
		private void init(final Map<Candidate, BeliefMasses> candidateMasses, final boolean simple) {
			for (final Candidate cand : candidateMasses.keySet()) {
				final BeliefMasses mc1 = candidateMasses.get(cand);
				if (simple) {
					initPropositions(cand, mc1, candidateMasses);
				} else {
					// If this is the first candidate processed, initialise the propositions with it
					if (propositions.isEmpty()) {
						initPropositions(cand, mc1, candidateMasses);
					} else {
						// Some candidates have already been processed: merge the propositions obtained
						// previously with these new propositions

						// Initialise the "in favor" proposition: the current value vector must be
						// matched with this interval
						final LinkedList<Candidate> inFavorSet = new LinkedList<>();
						inFavorSet.add(cand);
						final Proposition propp = new Proposition(inFavorSet, mc1.inFavor);

						// Initialise the "against" proposition: the current value vector must not be
						// matched with this interval
						final LinkedList<Candidate> againstSet = new LinkedList<>();
						final LinkedList<Candidate> ignoSet = new LinkedList<>();
						for (final Candidate cand2 : candidateMasses.keySet()) {
							ignoSet.add(cand2);
							if (cand == cand2) {
								continue;
							}
							againstSet.add(cand2);
						}
						final Proposition propc = new Proposition(againstSet, mc1.against);
						final Proposition propi = new Proposition(ignoSet, mc1.ignorance);

						// Initialise the "conflict" proposition (two criteria giving contradictory
						// indications)
						final Proposition propConflict = new Proposition(new LinkedList<Candidate>(), mc1.conflict);

						final Map<Integer, Proposition> propositionsTmp = new HashMap<>();
						// Merge these new propositions with those already present in the set of
						// propositions
						for (final Proposition prop : propositions) {
							final Proposition mergedProp1 = mergePropositions(propp, prop);
							addProposition(propositionsTmp, mergedProp1);
							final Proposition mergedProp2 = mergePropositions(propc, prop);
							addProposition(propositionsTmp, mergedProp2);
							final Proposition mergedProp3 = mergePropositions(propi, prop);
							addProposition(propositionsTmp, mergedProp3);
							final Proposition mergedProp4 = mergePropositions(propConflict, prop);
							addProposition(propositionsTmp, mergedProp4);
						}
						propositions = new LinkedList<>();
						propositions.addAll(propositionsTmp.values());
					}
				}
				computeCoeffNorm();
			}
		}

		/**
		 * Adds a proposition to the accumulation map, merging its belief mass with any
		 * existing proposition that has the same {@link Proposition#id}. If no such proposition
		 * exists yet the new one is inserted directly.
		 *
		 * @param propositionsTmp
		 *            the working map from proposition identifier to proposition object; must not
		 *            be {@code null}
		 * @param mergedProp
		 *            the proposition to add or merge; must not be {@code null}
		 */
		public void addProposition(final Map<Integer, Proposition> propositionsTmp, final Proposition mergedProp) {
			// If a similar proposition (with the same id) is already in propositionsTmp, retrieve it
			final Proposition propExists = propositionsTmp.get(mergedProp.id);
			// Otherwise, add the new proposition directly
			if (propExists == null) {
				propositionsTmp.put(mergedProp.id, mergedProp);
			} else {
				propExists.beliefMass += mergedProp.beliefMass;
				propositionsTmp.put(propExists.id, propExists);
			}
		}

		/**
		 * Produces the Dempster combination of two propositions. The hypothesis set of the
		 * resulting proposition is the <em>intersection</em> of the two input hypothesis sets, and
		 * its belief mass is the product of the two input masses.
		 *
		 * @param prop1
		 *            the first proposition; must not be {@code null}
		 * @param prop2
		 *            the second proposition; must not be {@code null}
		 * @return a new {@code Proposition} whose hypothesis is the intersection of the two input
		 *         hypothesis sets and whose mass is {@code prop1.mass * prop2.mass}
		 */
		public Proposition mergePropositions(final Proposition prop1, final Proposition prop2) {
			Proposition mergedProp = null;
			final LinkedList<Candidate> mergedSet = new LinkedList<>();
			// The set of hypotheses of the merged proposition is the intersection of the sets of
			// hypotheses of prop1 and prop2
			for (final Candidate hyp : prop1.getHypothesis()) {
				if (prop2.getHypothesis().contains(hyp)) {
					mergedSet.add(hyp);
				}
			}
			// Create this new proposition with the corresponding belief mass
			mergedProp = new Proposition(mergedSet, prop1.getBeliefMass() * prop2.getBeliefMass());
			return mergedProp;
		}

		/**
		 * Initialises the proposition list for the given candidate by creating four base
		 * propositions:
		 * <ol>
		 *   <li><b>in favor</b>: hypothesis = {cand}, mass = {@code mc1.inFavor}</li>
		 *   <li><b>against</b>: hypothesis = all other candidates, mass = {@code mc1.against}</li>
		 *   <li><b>ignorance</b>: hypothesis = all candidates, mass = {@code mc1.ignorance}</li>
		 *   <li><b>conflict</b>: hypothesis = {} (empty), mass = {@code mc1.conflict}</li>
		 * </ol>
		 * The four propositions are added directly to {@link #propositions}.
		 *
		 * @param cand
		 *            the candidate being initialised as a hypothesis
		 * @param mc1
		 *            the aggregated BBA for {@code cand}
		 * @param candidateMasses
		 *            the full candidate map, used to build the "against" and "ignorance" hypothesis
		 *            sets; must not be {@code null}
		 */
		public void initPropositions(final Candidate cand, final BeliefMasses mc1,
				final Map<Candidate, BeliefMasses> candidateMasses) {
			// Initialise the "in favor" proposition: this candidate is the best
			final LinkedList<Candidate> inFavorSet = new LinkedList<>();
			inFavorSet.add(cand);

			final Proposition propp = new Proposition(inFavorSet, mc1.inFavor);
			propositions.add(propp);

			// Initialise the "against" proposition: this candidate is not the best, i.e. one of the
			// other candidates is better. Initialise the "ignorance" proposition: one of the candidates
			// is the best
			final LinkedList<Candidate> againstSet = new LinkedList<>();
			final LinkedList<Candidate> ignoSet = new LinkedList<>();
			for (final Candidate c : candidateMasses.keySet()) {
				ignoSet.add(c);
				if (c != cand) {
					againstSet.add(c);
				}
			}

			final Proposition propc = new Proposition(againstSet, mc1.against);
			propositions.add(propc);
			final Proposition propi = new Proposition(ignoSet, mc1.ignorance);
			propositions.add(propi);

			// Initialise the "conflict" proposition (two criteria giving contradictory indications)
			final Proposition propConflict = new Proposition(new LinkedList<Candidate>(), mc1.conflict);
			propositions.add(propConflict);
		}

		/**
		 * Scans the current proposition list to locate the conflict proposition (the one with an
		 * empty hypothesis set) and updates {@link #coeffNorm} accordingly:
		 * {@code coeffNorm = 1 / (1 - m(∅))} when {@code m(∅) < 1}, or {@code 1} when
		 * {@code m(∅) == 1} (total conflict).
		 */
		public void computeCoeffNorm() {
			for (final Proposition prop : propositions) {
				if (prop.hypothesis.isEmpty()) {
					coeffNorm = 1.0 == prop.beliefMass ? 1.0 : 1.0 / (1.0 - prop.beliefMass);
					return;
				}
			}
		}

		/**
		 * Returns the normalisation coefficient used in the pignistic probability transform.
		 *
		 * @return {@code 1 / (1 - m(∅))}, or {@code 1} when the conflict mass is {@code 1}
		 */
		public double getCoeffNorm() {
			return coeffNorm;
		}

		/**
		 * Returns a human-readable representation of all propositions.
		 *
		 * @return a string of the form {@code "propositions : [prop1, prop2, ...]"}
		 */
		@Override
		public String toString() {
			return "propositions : " + propositions;
		}

	}

}
