/*******************************************************************************************************
 *
 * SaveOptions.java, in gama.api, is part of the source code of the GAMA modeling and simulation platform (v.2025-03).
 *
 * (c) 2007-2026 UMI 209 UMMISCO IRD/SU & Partners (IRIT, MIAT, ESPACE-DEV, CTU)
 *
 * Visit https://github.com/gama-platform/gama for license information and contacts.
 *
 ********************************************************************************************************/
package gama.api.utils.files;

import java.nio.charset.Charset;
import java.nio.charset.StandardCharsets;

import gama.api.gaml.expressions.IExpression;
import gama.api.utils.files.BufferingUtils.BufferingStrategies;

/**
 * The Class SaveOptions.
 */
public record SaveOptions(String code, boolean addHeader, String type, Object attributesToSave,
		BufferingStrategies bufferingStrategy, boolean rewrite, Double noData, Charset writeCharset, String separator,
		boolean async) {

	/**
	 * Retains the previous canonical constructor for source and binary compatibility.
	 */
	public SaveOptions(final String code, final boolean addHeader, final String type, final Object attributesToSave,
			final BufferingStrategies bufferingStrategy, final boolean rewrite, final Double noData,
			final Charset writeCharset, final String separator) {
		this(code, addHeader, type, attributesToSave, bufferingStrategy, rewrite, noData, writeCharset, separator,
				false);
	}

	/**
	 * Instantiates a new save options.
	 *
	 * @param code2
	 *            the code 2
	 * @param addHeader2
	 *            the add header 2
	 * @param type2
	 *            the type 2
	 * @param attributesFacet
	 *            the attributes facet
	 * @param strategy
	 *            the strategy
	 * @param rewrite2
	 *            the rewrite 2
	 */
	public SaveOptions(final String code2, final boolean addHeader2, final String type2,
			final IExpression<?> attributesFacet, final BufferingStrategies strategy, final boolean rewrite2) {
		this(code2, addHeader2, type2, attributesFacet, strategy, rewrite2, null, StandardCharsets.UTF_8, null, false);
	}

	/**
	 * Instantiates a new save options.
	 *
	 * @param code2
	 *            the code 2
	 * @param addHeader2
	 *            the add header 2
	 * @param type2
	 *            the type 2
	 * @param attributesFacet
	 *            the attributes facet
	 * @param strategy
	 *            the strategy
	 * @param rewrite2
	 *            the rewrite 2
	 * @param noData2
	 *            the optional no-data value to persist when supported by the target format
	 */
	public SaveOptions(final String code2, final boolean addHeader2, final String type2,
			final IExpression<?> attributesFacet, final BufferingStrategies strategy, final boolean rewrite2,
			final Double noData2) {
		this(code2, addHeader2, type2, attributesFacet, strategy, rewrite2, noData2, StandardCharsets.UTF_8, null,
				false);
	}

	/**
	 * With charset.
	 *
	 * @param c
	 *            the c
	 * @return the save options
	 */
	public SaveOptions withCharset(final Charset c) {
		return new SaveOptions(code, addHeader, type, attributesToSave, bufferingStrategy, rewrite, noData, c,
				separator, async);
	}

	/**
	 * With separator. Returns a copy of these options using the given column separator (used for CSV output).
	 *
	 * @param s
	 *            the separator
	 * @return the save options
	 */
	public SaveOptions withSeparator(final String s) {
		return new SaveOptions(code, addHeader, type, attributesToSave, bufferingStrategy, rewrite, noData, writeCharset,
				s, async);
	}

	/**
	 * With asynchronous image writing.
	 *
	 * @param value
	 *            whether image encoding and writing should happen asynchronously
	 * @return the save options
	 */
	public SaveOptions withAsync(final boolean value) {
		return new SaveOptions(code, addHeader, type, attributesToSave, bufferingStrategy, rewrite, noData, writeCharset,
				separator, value);
	}

}
