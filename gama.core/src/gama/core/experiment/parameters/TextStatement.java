/*******************************************************************************************************
 *
 * TextStatement.java, in gama.core, is part of the source code of the GAMA modeling and simulation platform
 * (v.2025-03).
 *
 * (c) 2007-2026 UMI 209 UMMISCO IRD/SU & Partners (IRIT, MIAT, ESPACE-DEV, CTU)
 *
 * Visit https://github.com/gama-platform/gama for license information and contacts.
 *
 ********************************************************************************************************/
package gama.core.experiment.parameters;

import static gama.annotations.constants.IKeyword.FONT;

import gama.annotations.doc;
import gama.annotations.facet;
import gama.annotations.facets;
import gama.annotations.inside;
import gama.annotations.symbol;
import gama.annotations.constants.IKeyword;
import gama.annotations.support.IConcept;
import gama.annotations.support.ISymbolKind;
import gama.api.compilation.descriptions.IDescription;
import gama.api.exceptions.GamaRuntimeException;
import gama.api.gaml.expressions.IExpression;
import gama.api.gaml.statements.AbstractStatement;
import gama.api.gaml.types.Cast;
import gama.api.gaml.types.IType;
import gama.api.runtime.scope.IScope;
import gama.api.types.color.GamaColorFactory;
import gama.api.types.color.IColor;
import gama.api.types.font.GamaFontFactory;
import gama.api.types.font.IFont;
import gama.api.ui.IExperimentDisplayable;

/**
 * Written by drogoul Modified on 6 févr. 2010
 *
 * @todo Description
 *
 */

@symbol (
		name = IKeyword.TEXT,
		kind = ISymbolKind.SINGLE_STATEMENT,
		with_sequence = false,
		concept = { IConcept.GUI, IConcept.PARAMETER, IConcept.TEXT })
@inside (
		kinds = { ISymbolKind.EXPERIMENT })
@facets (
		value = { @facet (
				name = IKeyword.COLOR,
				type = IType.COLOR,
				optional = true,
				doc = @doc ("The color with wich the text will be displayed. Not used when HTML text is displayed.")),
				@facet (
						name = IKeyword.BACKGROUND,
						type = IType.COLOR,
						optional = true,
						doc = @doc ("The color of the background of the text. Not used when HTML text is displayed.")),
				@facet (
						name = FONT,
						type = { IType.FONT, IType.STRING },
						optional = true,
						doc = @doc ("The font used to draw the text, which can be built with the operator \"font\". ex : font:font(\"Helvetica\", 20 , #bold). Not used when HTML text is displayed.")),
				@facet (
						name = IKeyword.CATEGORY,
						type = IType.LABEL,
						optional = true,
						doc = @doc ("A category label, used to group parameters in the interface")),
				// @facet (
				// name = IKeyword.FORMAT,
				// type = IType.BOOL,
				// optional = true,
				// doc = @doc ("Whether or not to interpret the text as formatted using XML / hyperlinks.")),
				@facet (
						name = IKeyword.MESSAGE,
						type = IType.NONE,
						optional = false,
						doc = @doc ("""
								The text to display.
								If the text does not begin with < html >, the font, color, and background are controlled by the respective facets. A few formatting tags: < br/ > / < b > ... < /b > / < i > ... < /i > / < a href=".." > ... < /a > are supported. Others are ignored. Weblinks (http, https) are automatically detected. Beware that not closing the tags correctly will result in an error.
								If the text begins with < html >, it will instead be interpreted and displayed in a mini-browser. Most of the regular html tags can be used, including displaying images, and all links will be treated as external (i.e. opening a new browser).
								""")), },
		omissible = IKeyword.MESSAGE)
@doc (
		value = "The statement makes an experiment display formatted text in the parameters view.")
public class TextStatement extends AbstractStatement implements IExperimentDisplayable {

	/**
	 * Instantiates a new text statement.
	 *
	 * @param desc
	 *            the desc
	 */
	public TextStatement(final IDescription desc) {
		super(desc);
		// format = getFacet(IKeyword.FORMAT);
		message = getFacet(IKeyword.MESSAGE);
		color = getFacet(IKeyword.COLOR);
		category = getFacet(IKeyword.CATEGORY);
		font = getFacet(IKeyword.FONT);
		background = getFacet(IKeyword.BACKGROUND);
	}

	/** The message. */
	final IExpression<?> message;

	/** The color. */
	final IExpression<?> color, category, font, background;

	@Override
	public Object privateExecuteIn(final IScope scope) throws GamaRuntimeException {
		return null;
	}

	/**
	 * Gets the text.
	 *
	 * @param scope
	 *            the scope
	 * @return the text
	 */
	public String getText(final IScope scope) {
		return Cast.asString(scope, message.value(scope));
	}

	// /**
	// * Checks if is xml.
	// *
	// * @param scope
	// * the scope
	// * @return true, if is xml
	// */
	// public boolean isXML(final IScope scope) {
	// if (message == null) return false;
	// return Cast.asString(scope, message.value(scope))
	// if (format == null) return false;
	// return Cast.asBool(scope, format.value(scope));
	// }

	/**
	 * Gets the font.
	 *
	 * @param scope
	 *            the scope
	 * @return the font
	 */
	public IFont getFont(final IScope scope) {
		if (font == null) return null;
		return GamaFontFactory.castToFont(scope, font.value(scope), false);
	}

	@Override
	public IColor getColor(final IScope scope) {
		IColor rgb = null;
		if (color != null) { rgb = GamaColorFactory.castToColor(scope, color.value(scope)); }
		return rgb;
	}

	/**
	 * Gets the background.
	 *
	 * @param scope
	 *            the scope
	 * @return the background
	 */
	public IColor getBackground(final IScope scope) {
		IColor rgb = null;
		if (background != null) { rgb = GamaColorFactory.castToColor(scope, background.value(scope)); }
		return rgb;
	}

	@Override
	public String getTitle() { return ""; }

	@Override
	public String getUnitLabel(final IScope scope) {
		return "";
	}

	@Override
	public void setUnitLabel(final String label) {}

	@Override
	public boolean isDefinedInExperiment() { return true; }

	@Override
	public String getCategory() {
		if (category == null) return IExperimentDisplayable.super.getCategory();
		return category.literalValue();
	}

}
