/*******************************************************************************************************
 *
 * CompoundSummary.java, in gama.core, is part of the source code of the GAMA modeling and simulation platform
 * (v.2025-03).
 *
 * (c) 2007-2026 UMI 209 UMMISCO IRD/SU & Partners (IRIT, MIAT, ESPACE-DEV, CTU)
 *
 * Visit https://github.com/gama-platform/gama for license information and contacts.
 *
 ********************************************************************************************************/
package gama.api.utils.tests;

import java.util.Collection;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;

import org.eclipse.emf.common.util.URI;

import com.google.common.base.Objects;

import one.util.streamex.StreamEx;

/**
 * A summary composed of other summaries (for instance, a TestStatement summary is composed of AsserStatement summaries)
 *
 * @author drogoul
 *
 * @param <S>
 *            the type of the statement represented by this summary
 *
 * @param <T>
 *            the type of the sub-summaries
 *
 */
public class CompoundSummary<T extends AbstractSummary<?>, S extends WithTestSummary<?>> extends AbstractSummary<S> {

	/** The summaries. */
	public final Map<String, T> summaries = Collections.synchronizedMap(new LinkedHashMap<>());

	/** The aborted. */
	public volatile boolean aborted;

	private volatile TestState terminationState;
	private volatile boolean empty;

	/**
	 * Instantiates a new compound summary.
	 *
	 * @param symbol
	 *            the symbol
	 */
	@SuppressWarnings ("unchecked")
	public CompoundSummary(final S symbol) {
		super(symbol);
		if (symbol != null) { symbol.getSubElements().forEach(a -> addSummary((T) a.getSummary())); }

	}

	/**
	 * Instantiates a new compound summary.
	 *
	 * @param summaries
	 *            the summaries
	 */
	public CompoundSummary(final Collection<T> summaries) {
		super(null);
		summaries.forEach(a -> addSummary(a));
	}

	// public CompoundSummary(final Collection<T> summaries) {
	// super(null);
	// summaries.forEach(a -> addSummary(a));
	// }

	/**
	 * Instantiates a new compound summary.
	 */
	public CompoundSummary() {
		this(Collections.EMPTY_LIST);
	}

	protected CompoundSummary(final String title, final URI uri) {
		super(title, uri);
	}

	/**
	 * Checks if is empty.
	 *
	 * @return true, if is empty
	 */
	public boolean isEmpty() { return summaries.isEmpty(); }

	@Override
	public long getTimeStamp() {
		return StreamEx.ofValues(getSummaries()).mapToLong(AbstractSummary::getTimeStamp).max().orElse(0);
	}

	@Override
	public int size() {
		return summaries.size();
	}

	@Override
	public void setState(final TestState s) {
		aborted = s == TestState.ABORTED;
		empty = s == TestState.EMPTY;
		terminationState = s == TestState.INTERRUPTED || s == TestState.TIMED_OUT ? s : null;
	}

	/** Returns an insertion-ordered snapshot so readers do not hold the map lock while traversing children. */
	@Override
	public Map<String, T> getSummaries() {
		synchronized (summaries) {
			return new LinkedHashMap<>(summaries);
		}
	}

	/**
	 * Adds the summary.
	 *
	 * @param summary
	 *            the summary
	 */
	public void addSummary(final T summary) {
		synchronized (summaries) {
			final String originalKey = summary.getTitle();
			String key = originalKey;
			int i = 2;
			while (summaries.containsKey(key)) { key = originalKey + "[" + i++ + "]"; }
			summaries.put(key, summary);
		}
	}

	/**
	 * Adds the summaries.
	 *
	 * @param sum
	 *            the sum
	 */
	public void addSummaries(final Collection<T> sum) {
		for (final T s : sum) { addSummary(s); }
	}

	@Override
	public void reset() {
		super.reset();
		getSummaries().values().forEach(AbstractSummary::reset);
		aborted = false;
		empty = false;
		terminationState = null;
	}

	@SuppressWarnings ("unchecked")
	@Override
	public boolean equals(final Object o) {
		if (!getClass().isInstance(o)) return false;
		return Objects.equal(((AbstractSummary<?>) o).getTitle(), getTitle());
	}

	@Override
	public int hashCode() {
		return Objects.hashCode(getTitle());
	}

	@Override
	public TestState getState() {
		if (terminationState != null) return terminationState;
		if (aborted) return TestState.ABORTED;
		if (empty) return TestState.EMPTY;
		TestState state = TestState.NOT_RUN;
		boolean hasUnreachedChild = false;
		boolean hasEmptyChild = false;
		for (final AbstractSummary<?> a : getSummaries().values()) {
			final TestState s = a.getState();
			switch (s) {
				case NOT_RUN:
					hasUnreachedChild = true;
					break;
				case EMPTY:
					hasEmptyChild = true;
					break;
				case FAILED:
					state = TestState.FAILED;
					break;
				case PASSED:
					if (TestState.NOT_RUN.equals(state) || TestState.EMPTY.equals(state)) {
						state = TestState.PASSED;
					}
					break;
				case WARNING:
					if (TestState.PASSED.equals(state) || TestState.NOT_RUN.equals(state)
							|| TestState.EMPTY.equals(state)) {
						state = TestState.WARNING;
					}
					break;
				case ABORTED:
					return TestState.ABORTED;
				case INTERRUPTED, TIMED_OUT:
					return s;
			}
		}
		if (state == TestState.NOT_RUN) {
			if (hasUnreachedChild) return TestState.NOT_RUN;
			if (hasEmptyChild) return TestState.EMPTY;
		}
		return state;

	}

	@Override
	public int countTestsWith(final TestState state) {
		return StreamEx.ofValues(getSummaries()).mapToInt(s -> s.countTestsWith(state)).sum();
	}

	/**
	 * Gets the sub summaries belonging to.
	 *
	 * @param fileURI
	 *            the file URI
	 * @param collector
	 *            the collector
	 * @return the sub summaries belonging to
	 */
	public void getSubSummariesBelongingTo(final URI fileURI, final List<AbstractSummary<?>> collector) {
		getSummaries().values().forEach(s -> {
			if (matches(s.getURI(), fileURI)) {
				collector.add(s);
			} else if (s instanceof CompoundSummary) {
				((CompoundSummary<?, ?>) s).getSubSummariesBelongingTo(fileURI, collector);
			}
		});
	}

	/**
	 * Matches.
	 *
	 * @param summary
	 *            the summary
	 * @param query
	 *            the query
	 * @return true, if successful
	 */
	private boolean matches(final URI summary, final URI query) {
		if (summary == null) return false;
		final String s = summary.toString();
		final String q = query.toString();
		return s.startsWith(q);

	}

	/**
	 * Gets the string summary.
	 *
	 * @return the string summary
	 */
	public String getStringSummary() {
		return createTestsSummary();
	}

	/**
	 * Creates the tests summary.
	 *
	 * @return the string
	 */
	protected String createTestsSummary() {
		final Map<TestState, Integer> map = new TreeMap<>();
		map.put(TestState.ABORTED, 0);
		map.put(TestState.FAILED, 0);
		map.put(TestState.NOT_RUN, 0);
		map.put(TestState.PASSED, 0);
		map.put(TestState.WARNING, 0);
		map.put(TestState.INTERRUPTED, 0);
		map.put(TestState.TIMED_OUT, 0);
		map.put(TestState.EMPTY, 0);
		final int[] size = { 0 };
		getSummaries().values().forEach(t -> {
			map.keySet().forEach(state -> map.put(state, map.get(state) + t.countTestsWith(state)));
			size[0] += t.size();
		});
		StringBuilder message = new StringBuilder("").append(size[0]).append(" tests");
		for (final TestState s : map.keySet()) {
			if (map.get(s) == 0) { continue; }
			message.append(", ").append(map.get(s)).append(" ").append(s);
		}
		return message.toString();
	}

}