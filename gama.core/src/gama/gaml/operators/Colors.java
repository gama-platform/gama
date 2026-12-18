/*******************************************************************************************************
 *
 * Colors.java, in gama.core, is part of the source code of the GAMA modeling and simulation platform (v.2025-03).
 *
 * (c) 2007-2026 UMI 209 UMMISCO IRD/SU & Partners (IRIT, MIAT, ESPACE-DEV, CTU)
 *
 * Visit https://github.com/gama-platform/gama for license information and contacts.
 *
 ********************************************************************************************************/
package gama.gaml.operators;

import java.awt.Color;
import java.util.Arrays;
import java.util.Map;
import java.util.concurrent.ExecutionException;

import org.eclipse.emf.ecore.EObject;
import org.geotools.brewer.color.BrewerPalette;
import org.geotools.brewer.color.ColorBrewer;

import com.google.common.cache.CacheBuilder;
import com.google.common.cache.CacheLoader;
import com.google.common.cache.LoadingCache;

import gama.annotations.doc;
import gama.annotations.example;
import gama.annotations.no_test;
import gama.annotations.operator;
import gama.annotations.test;
import gama.annotations.tests;
import gama.annotations.usage;
import gama.annotations.constants.IKeyword;
import gama.annotations.support.IConcept;
import gama.annotations.support.IOperatorCategory;
import gama.api.GAMA;
import gama.api.annotations.validator;
import gama.api.compilation.descriptions.IDescription;
import gama.api.compilation.validation.IOperatorValidator;
import gama.api.constants.IGamlIssue;
import gama.api.exceptions.GamaRuntimeException;
import gama.api.gaml.expressions.IExpression;
import gama.api.gaml.types.Cast;
import gama.api.gaml.types.IType;
import gama.api.gaml.types.Types;
import gama.api.runtime.scope.IScope;
import gama.api.types.color.GamaColorFactory;
import gama.api.types.color.IColor;
import gama.api.types.list.GamaListFactory;
import gama.api.types.list.IList;
import gama.api.types.map.GamaMapFactory;
import gama.api.types.map.IMap;
import gama.api.utils.prefs.GamaPreferences;
import gama.api.utils.random.IRandom;
import gama.core.util.color.GamaGradient;
import gama.core.util.color.GamaPalette;
import gama.core.util.color.GamaScale;

/**
 * The {@code Colors} class exposes all color-related operators available in GAML.
 *
 * <h2>Arithmetic operators</h2>
 * <p>Colors can be combined with the four standard arithmetic operators. All operations are
 * applied component-by-component to the red, green and blue channels. <strong>Components are
 * NOT clamped</strong> automatically: values may exceed 255 or fall below 0.  The alpha of the
 * result is always taken from the <em>left</em> operand.</p>
 * <ul>
 *   <li>{@code color + color} – adds each RGB component</li>
 *   <li>{@code color + int}   – adds the integer to every RGB component</li>
 *   <li>{@code color - color} – subtracts each RGB component</li>
 *   <li>{@code color - int}   – subtracts the integer from every RGB component</li>
 *   <li>{@code color * int}   – multiplies every RGB component by the integer</li>
 *   <li>{@code color * float} – multiplies every RGB component by the float (truncated)</li>
 *   <li>{@code color / int}   – divides every RGB component by the integer</li>
 *   <li>{@code color / float} – divides every RGB component by the float (rounded)</li>
 * </ul>
 *
 * <h2>Construction operators</h2>
 * <ul>
 *   <li>{@code rgb(r, g, b)} – creates a fully opaque color from integer components in [0,255]</li>
 *   <li>{@code rgb(r, g, b, alpha)} – same with an explicit alpha (integer 0–255 or float 0.0–1.0)</li>
 *   <li>{@code rgb(name)} / {@code rgb(name, alpha)} – creates a color from a CSS/Java color name</li>
 *   <li>{@code rgb(color, alpha)} / {@code with_alpha(color, alpha)} – copies a color with new alpha</li>
 *   <li>{@code hsb(h, s, b)} – creates a color from hue/saturation/brightness values in [0.0,1.0]</li>
 *   <li>{@code hsb(h, s, b, alpha)} – same with an explicit alpha</li>
 *   <li>{@code to_hsb(color)} – converts an rgb color to a {@code list<float>} [h, s, b]</li>
 *   <li>{@code grayscale(color)} – converts a color to its grayscale equivalent</li>
 *   <li>{@code rnd_color(max)} / {@code rnd_color(min, max)} – random color within a component range</li>
 * </ul>
 *
 * <h2>Blending</h2>
 * <ul>
 *   <li>{@code blend(c1, c2)} – returns the even blend of two colors (ratio = 0.5)</li>
 *   <li>{@code blend(c1, c2, ratio)} – returns {@code c1 * ratio + c2 * (1-ratio)}; ratio in [0,1]</li>
 * </ul>
 *
 * <h2>Palette / gradient / scale operators</h2>
 * <ul>
 *   <li>{@code brewer_colors(name)} / {@code brewer_colors(name, n)} – ColorBrewer palette as a list</li>
 *   <li>{@code brewer_palettes(min)} / {@code brewer_palettes(min, max)} – available palette names</li>
 *   <li>{@code palette(list)} – wraps a color list as a {@link GamaPalette}</li>
 *   <li>{@code gradient(c1, c2)} / {@code gradient(c1, c2, ratio)} / {@code gradient(list)} /
 *       {@code gradient(map)} – builds a {@link GamaGradient} (color map)</li>
 *   <li>{@code scale(map)} / {@code scale(map, min, max)} – builds a {@link GamaScale}</li>
 * </ul>
 *
 * <h2>Component conventions</h2>
 * <ul>
 *   <li>RGB components are integers in the range [0, 255].</li>
 *   <li>HSB components are floats in the range [0.0, 1.0].</li>
 *   <li>Alpha can be supplied as an integer in [0, 255] or a float in [0.0, 1.0].</li>
 * </ul>
 *
 * @author Alexis Drogoul (alexis.drogoul@ird.fr)
 * @date 20 août 2023
 * @see IColor
 * @see GamaColorFactory
 */
public class Colors {

	private static IColor requireColor(final IColor color) {
		if (color == null)
			throw GamaRuntimeException.error("Color operands must not be nil", GAMA.getRuntimeScope());
		return color;
	}

	/**
	 * Adds the.
	 *
	 * @param c1
	 *            the c 1
	 * @param c2
	 *            the c 2
	 * @return the gama color
	 */
	@operator (
			value = IKeyword.PLUS,
			can_be_const = true,
			category = { IOperatorCategory.COLOR },
			concept = { IConcept.COLOR })
	@doc (
			value = "A new color resulting from the sum of the two operands, component by component. The alpha is the one of the left rgb color.",
			returns = "a new rgb color with summed R, G and B components. Alpha is taken from the left operand. Components are NOT clamped to [0,255].",
			special_cases = { "rgb([0,0,0]) + rgb([0,0,0]) = black.", "Adding black (rgb(0,0,0)) to any color is an identity operation." },
			usages = @usage (
					value = "if both operands are colors, returns a new color resulting from the sum of the two operands, component by component",
					examples = { @example (
							value = "rgb([255, 128, 32]) + rgb('red')",
							equals = "rgb([255,128,32])") }))
	@test ("rgb([255, 128, 32]) + rgb('red') = rgb([255,128,32])")
	@test ("rgb([0,0,0]) + rgb([0,0,0]) = rgb([0,0,0])")
	@test ("rgb([10,20,30]) + rgb([0,0,0]) = rgb([10,20,30])")
	public static IColor add(final IColor c1, final IColor c2) {
		requireColor(c1);
		requireColor(c2);
		return GamaColorFactory.createWithRGBA(c1.red() + c2.red(), c1.green() + c2.green(), c1.blue() + c2.blue(),
				c1.alpha());
	}

	/**
	 * Adds the.
	 *
	 * @param c
	 *            the c
	 * @param i
	 *            the i
	 * @return the gama color
	 */
	@operator (
			value = IKeyword.PLUS,
			can_be_const = true,
			category = { IOperatorCategory.COLOR },
			concept = {})
	@doc (
			value = "A new color resulting from the sum of each component of the color with the right int operand. This value is directly added to the 0-255 values of r, g and b. The alpha component remains untouched",
			returns = "a new rgb color with each R, G and B component increased by the integer operand. Alpha is unchanged. Components are NOT clamped to [0,255].",
			special_cases = { "Adding 0 returns an equivalent color with the same component values." },
			usages = @usage (
					value = "if one operand is a color and the other an integer, returns a new color resulting from the sum of each component of the color with the right operand",
					examples = { @example (
							value = "rgb([255, 128, 32]) + 3",
							equals = "rgb([255,131,35])") }))
	@test ("rgb([255, 128, 32]) + 3 = rgb([255,131,35]) ")
	@test ("rgb([10,20,30]) + 0 = rgb([10,20,30])")
	public static IColor add(final IColor c, final Integer i) {
		requireColor(c);
		if (i == null) throw GamaRuntimeException.error("Color operands must not be nil", GAMA.getRuntimeScope());
		return GamaColorFactory.createWithRGBA(c.red() + i, c.green() + i, c.blue() + i, c.alpha());
	}

	/**
	 * Subtract.
	 *
	 * @param c
	 *            the c
	 * @param i
	 *            the i
	 * @return the gama color
	 */
	@operator (
			value = IKeyword.MINUS,
			can_be_const = true,
			category = { IOperatorCategory.COLOR },
			concept = { IConcept.COLOR })
	@doc (
			value = "a new color resulting from the subtraction of each component of the color with the right operand",
			usages = @usage (
					value = "if one operand is a color and the other an integer, returns a new color resulting from the subtraction of each component of the color with the right operand",
					examples = { @example (
							value = "rgb([255, 128, 32]) - 3",
							equals = "rgb([252,125,29])") }))
	@test ("rgb([255, 128, 32]) - 3 = rgb([252,125,29]) ")
	public static IColor subtract(final IColor c, final Integer i) {
		requireColor(c);
		if (i == null) throw GamaRuntimeException.error("Color operands must not be nil", GAMA.getRuntimeScope());
		return GamaColorFactory.createWithRGBA(c.red() - i, c.green() - i, c.blue() - i, c.alpha());
	}

	/**
	 * Subtract.
	 *
	 * @param c1
	 *            the c 1
	 * @param c
	 *            the c
	 * @return the gama color
	 */
	@operator (
			value = IKeyword.MINUS,
			can_be_const = true,
			category = { IOperatorCategory.COLOR },
			concept = {})
	@doc (
			value = "a new color resulting from the subtraction of the two operands, component by component",
			returns = "a new rgb color with each R, G and B component equal to the difference of the two operands' components. Alpha is taken from the left operand. Components are NOT clamped to [0,255].",
			special_cases = { "Subtracting a color from itself yields rgb(0,0,0) (black)." },
			usages = @usage (
					value = "if both operands are colors, returns a new color resulting from the subtraction of the two operands, component by component",
					examples = { @example (
							value = "rgb([255, 128, 32]) - rgb('red')",
							equals = "rgb([0,128,32])") }))
	@test ("rgb([255, 128, 32]) - rgb('red') = rgb([0,128,32])")
	@test ("rgb([50,100,150]) - rgb([50,100,150]) = rgb([0,0,0])")
	@test ("rgb([10,20,30]) - rgb([0,0,0]) = rgb([10,20,30])")
	public static IColor subtract(final IColor c1, final IColor c) {
		requireColor(c1);
		requireColor(c);
		return GamaColorFactory.createWithRGBA(c1.red() - c.red(), c1.green() - c.green(), c1.blue() - c.blue(),
				c1.alpha());
	}

	/**
	 * Multiply.
	 *
	 * @param c
	 *            the c
	 * @param i
	 *            the i
	 * @return the gama color
	 */
	@operator (
			value = IKeyword.MULTIPLY,
			can_be_const = true,
			category = { IOperatorCategory.COLOR },
			concept = { IConcept.COLOR })
	@doc (
			value = "a new color resulting from the product of each component of the color with the right operand",
			returns = "a new rgb color with each R, G and B component multiplied by the integer operand. Alpha is unchanged. Components are NOT clamped to [0,255].",
			special_cases = { "Multiplying by 0 returns rgb(0,0,0) (black).", "Multiplying by 1 returns an equivalent color with the same component values." },
			usages = @usage (
					value = "if one operand is a color and the other an integer, returns a new color resulting from the product of each component of the color with the right operand (with a maximum value at 255)",
					examples = { @example (
							value = "rgb([255, 128, 32]) * 2",
							equals = "rgb([255,255,64])") }))
	@test ("rgb([255, 128, 32]) * 2 = rgb([255,255,64])")
	@test ("rgb([10,20,30]) * 1 = rgb([10,20,30])")
	public static IColor multiply(final IColor c, final Integer i) {
		requireColor(c);
		if (i == null) throw GamaRuntimeException.error("Color operands must not be nil", GAMA.getRuntimeScope());
		return GamaColorFactory.createWithRGBA(c.red() * i, c.green() * i, c.blue() * i, c.alpha());
	}

	/**
	 * Multiply.
	 *
	 * @param c
	 *            the c
	 * @param i
	 *            the i
	 * @return the gama color
	 */
	@operator (
			value = IKeyword.MULTIPLY,
			can_be_const = true,
			category = { IOperatorCategory.COLOR },
			concept = { IConcept.COLOR })
	@doc (
			value = "a new color resulting from the product of each component of the color with the right operand",
			usages = @usage (
					value = "if one operand is a color and the other a float, returns a new color resulting from the product of each component of the color with the right operand (with a maximum value at 255)",
					examples = { @example (
							value = "rgb([255, 128, 32]) * 2.0",
							equals = "rgb([255,255,64])") }))
	@test ("rgb([255, 128, 32]) * 2.0 = rgb([255,255,64])")
	public static IColor multiply(final IColor c, final Double i) {
		requireColor(c);
		if (i == null) throw GamaRuntimeException.error("Color operands must not be nil", GAMA.getRuntimeScope());
		return GamaColorFactory.createWithRGBA((int) (c.red() * i), (int) (c.green() * i), (int) (c.blue() * i),
				c.alpha());
	}

	/**
	 * Divide.
	 *
	 * @param c
	 *            the c
	 * @param i
	 *            the i
	 * @return the gama color
	 */
	@operator (
			value = IKeyword.DIVIDE,
			can_be_const = true,
			category = { IOperatorCategory.COLOR },
			concept = { IConcept.COLOR })
	@doc (
			value = "a new color resulting from the division of each component of the color by the right operand",
			returns = "a new rgb color with each R, G and B component divided (integer division) by the integer operand. Alpha is unchanged.",
			special_cases = { "Dividing by 1 returns an equivalent color with the same component values.", "Dividing by 2 halves every component (integer division)." },
			usages = @usage (
					value = "if one operand is a color and the other an integer, returns a new color resulting from the division of each component of the color by the right operand",
					examples = { @example (
							value = "rgb([255, 128, 32]) / 2",
							equals = "rgb([127,64,16])") }))
	@test ("rgb([255, 128, 32]) / 2 = rgb([127,64,16])")
	@test ("rgb([10,20,30]) / 1 = rgb([10,20,30])")
	public static IColor divide(final IColor c, final Integer i) {
		requireColor(c);
		if (i == null) throw GamaRuntimeException.error("Color operands must not be nil", GAMA.getRuntimeScope());
		if (i == 0) throw GamaRuntimeException.error("Cannot divide a color by zero", GAMA.getRuntimeScope());
		return GamaColorFactory.createWithRGBA(c.red() / i, c.green() / i, c.blue() / i, c.alpha());
	}

	/**
	 * Divide.
	 *
	 * @param c
	 *            the c
	 * @param i
	 *            the i
	 * @return the gama color
	 */
	@operator (
			value = IKeyword.DIVIDE,
			can_be_const = true,
			category = { IOperatorCategory.COLOR },
			concept = {})
	@doc (
			value = "a new color resulting from the division of each component of the color by the right operand. "
					+ "The result on each component is then truncated.",
			usages = @usage (
					value = "if one operand is a color and the other a double, returns a new color resulting "
							+ "from the division of each component of the color by the right operand. The result on each component is then truncated.",
					examples = { @example (
							value = "rgb([255, 128, 32]) / 2.5",
							equals = "rgb([102,51,13])") }))
	@test ("rgb([255, 128, 32]) / 2.5 = rgb([102,51,13])")
	public static IColor divide(final IColor c, final Double i) {
		requireColor(c);
		if (i == null) throw GamaRuntimeException.error("Color operands must not be nil", GAMA.getRuntimeScope());
		if (i == 0.0 || !Double.isFinite(i))
			throw GamaRuntimeException.error("Cannot divide a color by zero or a non-finite value",
					GAMA.getRuntimeScope());
		return GamaColorFactory.createWithRGBA(Maths.round(c.red() / i), Maths.round(c.green() / i),
				Maths.round(c.blue() / i), c.alpha());
	}

	/**
	 * Hsb.
	 *
	 * @param h
	 *            the h
	 * @param s
	 *            the s
	 * @param b
	 *            the b
	 * @return the gama color
	 */
	@operator (
			value = "hsb",
			can_be_const = true,
			category = { IOperatorCategory.COLOR },
			concept = { IConcept.COLOR })
	@doc (
			value = "Converts hsb (h=hue, s=saturation, b=brightness) value to Gama color",
			masterDoc = true,
			comment = "h,s and b components should be floating-point values between 0.0 and 1.0 and when used alpha should be an integer (between 0 and 255) or a float (between 0 and 1) . Examples: Red=(0.0,1.0,1.0), Yellow=(0.16,1.0,1.0), Green=(0.33,1.0,1.0), Cyan=(0.5,1.0,1.0), Blue=(0.66,1.0,1.0), Magenta=(0.83,1.0,1.0)",
			examples = @example (
					value = "hsb (0.0,1.0,1.0)",
					equals = "rgb(\"red\")"),
			see = "rgb")
	@tests ({
			@test ("hsb (0.0,1.0,1.0) = rgb('red') "),
			@test ("hsb(0.0, 1.0, 1.0) = #red"),
			@test ("hsb(0.5, 1.0, 1.0) = #cyan"),
			// no saturation gives a grey, no brightness gives black
			@test ("hsb(0.0, 0.0, 1.0) = #white"),
			@test ("hsb(0.3, 1.0, 0.0) = #black"),
			@test ("list<float> orange_hsb <- list<float>(to_hsb(#orange)); hsb(orange_hsb[0], orange_hsb[1], orange_hsb[2]) = #orange")
	})
	public static IColor hsb(final Double h, final Double s, final Double b) {
		return GamaColorFactory.createFromAWTColor(Color.getHSBColor(h.floatValue(), s.floatValue(), b.floatValue()));
	}

	/**
	 * Hsb.
	 *
	 * @param h
	 *            the h
	 * @param s
	 *            the s
	 * @param b
	 *            the b
	 * @param a
	 *            the a
	 * @return the gama color
	 */
	@operator (
			value = {"hsb", "from_hsb"},
			can_be_const = true,
			category = { IOperatorCategory.COLOR },
			concept = {})
	@doc (
			value = "Converts hsb (h=hue, s=saturation, b=brightness) value to Gama color (rgb). Each value should be beetween 0.0 and 1.0.",
			examples = @example (
					value = "hsb (0.5,1.0,1.0,0.0)",
					equals = "rgb(\"cyan\",0)"))
	@tests ({
			@test ("hsb (0.5,1.0,1.0,0.0) = rgb('cyan',0) "),
			@test ("hsb(0.0, 1.0, 1.0, 0.5).alpha = 127")
	})
	public static IColor hsb(final Double h, final Double s, final Double b, final Double a) {
		return GamaColorFactory.createWithAlpha(Color.getHSBColor(h.floatValue(), s.floatValue(), b.floatValue()), a);
	}

	/**
	 * To HSB.
	 *
	 * @author Alexis Drogoul (alexis.drogoul@ird.fr)
	 * @param c
	 *            the c
	 * @return the i list
	 * @date 20 août 2023
	 */
	@operator (
			value = "to_hsb",
			can_be_const = true,
			category = { IOperatorCategory.COLOR },
			concept = {})
	@doc (
			special_cases = "Raises a GAML error if the color is nil.",
			value = "Converts a Gama color to hsb (h=hue, s=saturation, b=brightness) value",
			examples = @example (
					value = "to_hsb (#cyan)",
					equals = "[0.5,1.0,1.0]"))
	@tests ({
			@test ("[0.5,1.0,1.0] = to_hsb(rgb('cyan',0)) "),
			@test ("to_hsb(#red) = [0.0, 1.0, 1.0]"),
			@test ("to_hsb(#white) = [0.0, 0.0, 1.0]"),
			@test ("to_hsb(#black) = [0.0, 0.0, 0.0]"),
			@test ("list<float> blue_hsb <- list<float>(to_hsb(#blue)); blue_hsb[0] with_precision 3 = 0.667")
	})
	public static IList<Double> toHSB(final IColor c) {
		if (c == null) throw GamaRuntimeException.error("to_hsb: the color must not be nil", GAMA.getRuntimeScope());
		IList<Double> hsb = GamaListFactory.create();
		float[] v = Color.RGBtoHSB(c.red(), c.green(), c.blue(), null);
		hsb.add(Float.valueOf(v[0]).doubleValue());
		hsb.add(Float.valueOf(v[1]).doubleValue());
		hsb.add(Float.valueOf(v[2]).doubleValue());
		return hsb;
	}

	/**
	 * Hsb.
	 *
	 * @param h
	 *            the h
	 * @param s
	 *            the s
	 * @param b
	 *            the b
	 * @param a
	 *            the a
	 * @return the gama color
	 */
	@operator (
			value = "hsb",
			can_be_const = true,
			category = { IOperatorCategory.COLOR },
			concept = {})
	@doc (
			value = "Converts hsb (h=hue, s=saturation, b=brightness) value to Gama color")
	@test ("int(hsb(200,40, 90)) = -526409")
	public static IColor hsb(final Double h, final Double s, final Double b, final Integer a) {
		return GamaColorFactory.createWithAlpha(Color.getHSBColor(h.floatValue(), s.floatValue(), b.floatValue()), a);
	}

	/**
	 * Rgb.
	 *
	 * @param r
	 *            the r
	 * @param g
	 *            the g
	 * @param b
	 *            the b
	 * @return the gama color
	 */
	@operator (
			value = "rgb",
			can_be_const = true,
			category = { IOperatorCategory.COLOR },
			concept = { IConcept.COLOR })
	@doc (
			value = "Returns a color defined by red, green, blue components and an alpha blending value.",
			masterDoc = true,
			usages = @usage ("It can be used with r=red, g=green, b=blue, each between 0 and 255"),
			special_cases = { "rgb(0,0,0) produces black (#black).", "rgb(255,255,255) produces white (#white).", "rgb(255,0,0) produces red (#red)." },
			examples = @example (
					value = "rgb (255,0,0)",
					equals = "#red"),
			see = "hsb")
	@tests ({
			@test ("rgb (255,0,0) = #red"),
			@test ("rgb(0,0,0) = #black"),
			@test ("rgb(255,255,255) = #white"),
			@test ("rgb([255, 0, 0]) = #red"),
			@test ("rgb([255, 0, 0, 100]) = rgb(255, 0, 0, 100)"),
			// components are clamped to [0, 255]
			@test ("rgb(300, -5, 0) = #red"),
			@test ("rgb(1, 2, 3).red = 1"),
			@test ("rgb(1, 2, 3).green = 2"),
			@test ("rgb(1, 2, 3).blue = 3"),
			// component by component
			@test ("rgb(255, 0, 0) + rgb(0, 255, 0) = #yellow"),
			@test ("rgb grey_100 <- rgb(100, 100, 100); grey_100 - rgb(50, 60, 70) = rgb(50, 40, 30)"),
			// with a number, applied to every component
			@test ("rgb grey_1002 <- rgb(100, 100, 100); grey_1002 + 50 = rgb(150, 150, 150)"),
			@test ("rgb grey_1003 <- rgb(100, 100, 100); grey_1003 - 50 = rgb(50, 50, 50)"),
			@test ("rgb grey_1004 <- rgb(100, 100, 100); grey_1004 * 2 = rgb(200, 200, 200)"),
			@test ("rgb grey_1005 <- rgb(100, 100, 100); grey_1005 / 2 = rgb(50, 50, 50)"),
			// the results are clamped
			@test ("rgb grey_1006 <- rgb(100, 100, 100); grey_1006 * 3 = #white"),
			@test ("rgb grey_1007 <- rgb(100, 100, 100); grey_1007 - 200 = #black"),
			@test ("rgb grey_1008 <- rgb(100, 100, 100); grey_1008.brighter = rgb(142, 142, 142)"),
			@test ("rgb grey_1009 <- rgb(100, 100, 100); grey_1009.darker = rgb(70, 70, 70)"),
			@test ("rgb c1 <- rgb(255, 0, 0); c1.red = 255"),
			@test ("rgb c12 <- rgb(255, 0, 0); c12.green = 0"),
			@test ("rgb c13 <- rgb(255, 0, 0); c13.blue = 0"),
			// default alpha
			@test ("rgb c14 <- rgb(255, 0, 0); c14.alpha = 255"),
			// Color grayscale conversion
			@test ("rgb(255, 0, 0).brighter.red = 255"),
			@test ("rgb(100, 100, 100).darker != rgb(100, 100, 100)"),
			// the named colours follow the CSS palette
			@test ("rgb(0, 128, 0) = #green"),
			@test ("rgb(0, 255, 0) = #lime"),
			@test ("rgb(0, 0, 255) = #blue"),
			@test ("rgb(-1, -1, -1) = #black"),
			@test ("rgb(256, 300, 1000) = #white")
	})
	public static IColor rgb(final int r, final int g, final int b) {
		return GamaColorFactory.createWithRGBA(r, g, b, 255);
	}

	@operator (
			value = "rgb",
			can_be_const = true,
			category = { IOperatorCategory.COLOR },
			concept = { IConcept.COLOR })
	public static IColor rgb(final IScope scope, final double r, final double g, final double b) {
		if (!Double.isFinite(r) || !Double.isFinite(g) || !Double.isFinite(b))
			throw GamaRuntimeException.error("rgb components must be finite numbers", scope);
		return GamaColorFactory.createWithRGBA((int) r, (int) g, (int) b, 255);
	}

	/**
	 * Rgb.
	 *
	 * @param r
	 *            the r
	 * @param g
	 *            the g
	 * @param b
	 *            the b
	 * @param alpha
	 *            the alpha
	 * @return the gama color
	 */
	@operator (
			value = "rgb",
			can_be_const = true,
			category = { IOperatorCategory.COLOR },
			concept = {})
	@doc (
			value = "rgb color",
			usages = @usage ("It can be used with r=red, g=green, b=blue (each between 0 and 255), a=alpha (between 0 and 255)"),
			examples = { @example (
					value = "rgb (255,0,0,125)",
					equals = "a light red color",
					test = false) },
			see = "hsb")
	@tests ({
			@test ("rgb (255,0,0,125).alpha = 125"),
			// a color can be cast to the list of its components
			@test ("list(rgb(1, 2, 3, 4)) = [1, 2, 3, 4]"),
			@test ("rgb(200, 100, 50, 128).alpha = 128"),
			@test ("rgb c2 <- rgb(0, 255, 0, 128); c2.alpha = 128"),
			@test ("rgb(0, 0, 0, -1).alpha = 0"),
			@test ("rgb(0, 0, 0, 999).alpha = 255")
	})
	public static IColor rgb(final int r, final int g, final int b, final int alpha) {
		return GamaColorFactory.createWithRGBA(r, g, b, alpha);
	}

	/**
	 * Rgb.
	 *
	 * @param r
	 *            the r
	 * @param g
	 *            the g
	 * @param b
	 *            the b
	 * @param alpha
	 *            the alpha
	 * @return the gama color
	 */
	@operator (
			value = "rgb",
			can_be_const = true,
			category = { IOperatorCategory.COLOR },
			concept = {})
	@doc (
			value = "rgb color",
			usages = @usage ("It can be used with r=red, g=green, b=blue (each between 0 and 255), a=alpha (between 0.0 and 1.0)"),
			examples = @example (
					value = "rgb (255,0,0,0.5)",
					equals = "a light red color",
					test = false),
			see = "hsb")
	@tests ({
			@test (" int(rgb (255,0,0,0.5)) = 2147418112"),
			@test ("rgb(0, 0, 0, 2.5).alpha = 255"),
			@test ("rgb(0, 0, 0, -0.5).alpha = 0")
	})
	public static IColor rgb(final int r, final int g, final int b, final double alpha) {
		return GamaColorFactory.createWithDoubleAlpha(r, g, b, alpha);
	}

	/**
	 * Rgb.
	 *
	 * @param scope
	 *            the scope
	 * @param s
	 *            the s
	 * @param a
	 *            the a
	 * @return the gama color
	 */
	@operator (
			value = "rgb",
			can_be_const = true,
			category = { IOperatorCategory.COLOR },
			concept = {})
	@doc (
			value = "rgb named color",
			usages = @usage ("It can be used with a name of color and alpha (between 0 and 255)"),
			examples = @example (
					value = "rgb (\"red\")",
					equals = "rgb(255,0,0)"),
			see = "hsb")
	@tests ({
			@test ("rgb ('red') = rgb(255,0,0) "),
			@test ("rgb(\"red\") = #red"),
			@test ("rgb(\"#FF0000\") = #red"),
			// an int alpha is in [0, 255], a float one in [0, 1]
			@test ("rgb(#red, 128).alpha = 128"),
			// two colors that differ by their alpha are different
			@test ("rgb(#red, 128) != #red")
	})
	public static IColor rgb(final IScope scope, final String s, final int a) {
		return GamaColorFactory.createWithAlpha(s, a);
	}

	/**
	 * Rgb.
	 *
	 * @param scope
	 *            the scope
	 * @param s
	 *            the s
	 * @param a
	 *            the a
	 * @return the gama color
	 */
	@operator (
			value = { "rgb", "with_alpha" },
			can_be_const = true,
			category = { IOperatorCategory.COLOR },
			concept = {})
	@doc (
			value = "rgb color",
			usages = @usage ("It can be used with a color and an alpha between 0 and 255"),
			examples = @example (
					value = "rgb(rgb(255,0,0),125)",
					equals = "a light red color",
					test = false),
			see = "hsb")
	@test ("int(rgb(rgb(255,0,0),125)) = 2113863680")
	public static IColor rgb(final IScope scope, final IColor s, final int a) {
		if (s == null) throw GamaRuntimeException.error("rgb/with_alpha: the color must not be nil", scope);
		return GamaColorFactory.createWithAlpha(s, a);
	}

	/**
	 * Rgb.
	 *
	 * @param scope
	 *            the scope
	 * @param s
	 *            the s
	 * @param a
	 *            the a
	 * @return the gama color
	 */
	@operator (
			value = { "rgb", "with_alpha" },
			can_be_const = true,
			category = { IOperatorCategory.COLOR },
			concept = {})
	@doc (
			value = "rgb color",
			usages = @usage ("It can be used with a color and an alpha between 0 and 1"),
			examples = @example (
					value = "rgb(rgb(255,0,0),0.5)",
					equals = "a light red color",
					test = false),
			see = "hsb")
	@tests ({
			@test ("int(rgb(rgb(255,0,0),0.5)) = 2147418112"),
			@test ("rgb(#red, 0.5).alpha = 127"),
			@test ("(#red with_alpha 0.5).alpha = 127"),
			@test ("(#red with_alpha 1.0).alpha = 255"),
			@test ("(#red with_alpha 0.0).alpha = 0"),
			// only the transparency changes
			@test ("(#red with_alpha 0.5).red = 255"),
			@test ("(#red with_alpha 5.0).alpha = 255"),
			@test ("(#red with_alpha -1.0).alpha = 0")
	})
	public static IColor rgb(final IScope scope, final IColor s, final double a) {
		if (s == null) throw GamaRuntimeException.error("rgb/with_alpha: the color must not be nil", scope);
		return GamaColorFactory.createWithAlpha(s, a);
	}

	/**
	 * Grayscale.
	 *
	 * @param c
	 *            the c
	 * @return the gama color
	 */
	@operator (
			value = "grayscale",
			can_be_const = true,
			category = { IOperatorCategory.COLOR },
			concept = { IConcept.COLOR })
	@doc (
			value = "Converts rgb color to grayscale value",
			special_cases = "Raises a GAML error if the color is nil.",
			comment = "r=red, g=green, b=blue. Between 0 and 255 and gray = 0.299 `*` red + 0.587 `*` green + 0.114 `*` blue (Photoshop value)",
			examples = { @example (
					value = "grayscale (rgb(255,0,0))",
					equals = "to a dark grey",
					isExecutable = false), },
			see = { "rgb", "hsb" })
	@tests ({
			@test ("int(grayscale (rgb(255,0,0))) = -11776948"),
			@test ("grayscale (rgb(255,0,0)) = rgb(76,76,76)"),
			@test ("rgb grey_red <- grayscale(#red); grey_red.red = grey_red.green and grey_red.green = grey_red.blue"),
			@test ("rgb grey_red2 <- grayscale(#red); grey_red2 = rgb(76, 76, 76)"),
			@test ("grayscale(#white) = #white"),
			@test ("grayscale(#black) = #black"),
			// greys are left untouched
			@test ("rgb grey_100 <- rgb(100, 100, 100); grayscale(grey_100) = grey_100")
	})
	public static IColor grayscale(final IColor c) {
		if (c == null) throw GamaRuntimeException.error("grayscale: the color must not be nil", GAMA.getRuntimeScope());
		final int grayValue = (int) (0.299 * c.red() + 0.587 * c.green() + 0.114 * c.blue());
		return GamaColorFactory.createWithRGBA(grayValue, grayValue, grayValue, c.alpha());
	}

	/**
	 * Random color.
	 *
	 * @param scope
	 *            the scope
	 * @param max
	 *            the max
	 * @return the gama color
	 */
	@operator (
			value = "rnd_color",
			category = { IOperatorCategory.COLOR },
			concept = { IConcept.COLOR, IConcept.RANDOM })
	@doc (
			value = "rgb color",
			comment = "Return a random color equivalent to rgb(rnd(operand),rnd(operand),rnd(operand))",
			examples = @example (
					value = "rnd_color(255)",
					equals = "a random color, equivalent to rgb(rnd(255),rnd(255),rnd(255))",
					test = false),
			see = { "rgb", "hsb" })
	@tests ({
			@test ("seed <- 1.0; int(rnd_color(255)) = -3749758"),
			@test ("rnd_color(0) = #black"),
			@test ("rnd_color(255).alpha = 255"),
			@test ("rnd_color(-5) = #black"),
			@test ("rgb bright <- rnd_color(1000); bright.red <= 255 and bright.green <= 255 and bright.blue <= 255")
	})
	public static IColor random_color(final IScope scope, final Integer max) {
		final IRandom r = scope.getRandom();
		final int realMax = Math.max(0, Math.min(max, 255));
		return GamaColorFactory.createWithRGBA(r.between(0, realMax), r.between(0, realMax), r.between(0, realMax),
				255);
	}

	/**
	 * Random color.
	 *
	 * @param scope
	 *            the scope
	 * @param min
	 *            the min
	 * @param max
	 *            the max
	 * @return the gama color
	 */
	@operator (
			value = "rnd_color",
			category = { IOperatorCategory.COLOR },
			concept = { IConcept.COLOR, IConcept.RANDOM })
	@doc (
			value = "Return a random color equivalent to rgb(rnd(first_op, last_op),rnd(first_op, last_op),rnd(first_op, last_op))",
			comment = "",
			examples = @example (
					value = "rnd_color(100, 200)",
					equals = "a random color, equivalent to rgb(rnd(100, 200),rnd(100, 200),rnd(100, 200))",
					test = false),
			see = { "rgb", "hsb" })
	@tests ({
			@test ("seed <- 1.0; int(rnd_color(100, 200)) = -5065833"),
			@test ("rgb bounded <- rnd_color(100, 200); bounded.red >= 100 and bounded.red <= 200"),
			@test ("rgb bounded2 <- rnd_color(100, 200); bounded2.green >= 100 and bounded2.green <= 200"),
			@test ("rgb bounded3 <- rnd_color(100, 200); bounded3.blue >= 100 and bounded3.blue <= 200"),
			@test ("rgb between_bounds <- rnd_color(200, 100); between_bounds.red >= 100 and between_bounds.red <= 200")
	})
	public static IColor random_color(final IScope scope, final Integer min, final Integer max) {
		final IRandom r = scope.getRandom();
		final int realMax = Math.max(0, Math.min(max, 255));
		final int realMin = Math.max(0, Math.min(min, realMax));
		return GamaColorFactory.createWithRGBA(r.between(realMin, realMax), r.between(realMin, realMax),
				r.between(realMin, realMax), 255);
	}

	/**
	 * Blend.
	 *
	 * @param c1
	 *            the c 1
	 * @param c2
	 *            the c 2
	 * @param r
	 *            the r
	 * @return the gama color
	 */
	@operator (
			value = "blend",
			can_be_const = true,
			category = { IOperatorCategory.COLOR },
			concept = { IConcept.COLOR })
	@doc (
			value = "Blend two colors with an optional ratio (c1 `*` r + c2 `*` (1 - r)) between 0 and 1",
			masterDoc = true,
			returns = "a new rgb color interpolated between c1 and c2 according to the ratio. ratio=0.0 returns c2; ratio=1.0 returns c1.",
			special_cases = { "A ratio of 0.0 returns the second color (c2) unchanged.", "A ratio of 1.0 returns the first color (c1) unchanged." },
			examples = { @example (
					value = "blend(#red, #blue, 0.3)",
					equals = "to a color between the purple and the blue",
					isExecutable = false) },
			see = { "rgb", "hsb" })
	@tests ({
			@test ("blend(#red, #blue, 0.3) = rgb(76,0,178)"),
			@test ("blend(#black, #white, 0.0) = #white"),
			@test ("blend(#black, #white, 1.0) = #black"),
			// the ratio is the weight of the first color
			@test ("blend(#red, #blue, 1.0) = #red"),
			@test ("blend(#red, #blue, 0.0) = #blue"),
			@test ("blend(#red, #blue, 0.25) = rgb(63, 0, 191)"),
			@test ("blend(#red, #red, 0.3) = #red"),
			// Blending (addition/subtraction of RGB usually not standard, let's use blend if available)
			@test ("blend(rgb(255, 0, 0), rgb(0, 0, 255), 0.5) = rgb(127, 0, 127)")
	})
	public static IColor blend(final IColor c1, final IColor c2, final double r) {
		if (c1 == null || c2 == null)
			throw GamaRuntimeException.error("blend: the colors must not be nil", GAMA.getRuntimeScope());
		if (!Double.isFinite(r))
			throw GamaRuntimeException.error("blend ratio must be a finite number", GAMA.getRuntimeScope());
		final double ratio = Math.max(0, Math.min(1, r));
		final double inverseRatio = 1.0 - ratio;
		return GamaColorFactory.createWithRGBA((int) (c1.red() * ratio + c2.red() * inverseRatio),
				(int) (c1.green() * ratio + c2.green() * inverseRatio),
				(int) (c1.blue() * ratio + c2.blue() * inverseRatio),
				(int) (c1.alpha() * ratio + c2.alpha() * inverseRatio));
	}

	/**
	 * Blend.
	 *
	 * @param color1
	 *            the color 1
	 * @param color2
	 *            the color 2
	 * @return the gama color
	 */
	@operator (
			value = "blend",
			can_be_const = true,
			category = { IOperatorCategory.COLOR },
			concept = {})
	@doc (
			value = "Blend two colors with an optional ratio (c1 `*` r + c2 `*` (1 - r)) between 0 and 1. If the ratio is omitted, an even blend is done",
			usages = @usage (
					value = "If the ratio is omitted, an even blend is done",
					examples = { @example (
							value = "blend(#red, #blue)",
							equals = "to a color very close to the purple",
							isExecutable = false) }),
			see = { "rgb", "hsb" })
	@test ("blend(#red, #blue) = rgb(127,0,127)")
	public static IColor blend(final IColor color1, final IColor color2) {
		return blend(color1, color2, 0.5);
	}

	/**
	 * The Class BrewerValidator.
	 */
	public static class BrewerValidator implements IOperatorValidator {

		@Override
		public boolean validate(final IDescription context, final EObject emfContext, final IExpression<?>... arguments) {
			if (arguments[0].isConst()) {
				final Object palette = arguments[0].getConstValue();
				if (palette instanceof final String p) {
					if (!BREWER.hasPalette(p)) {
						context.error("Palette " + p + " does not exist. Available palette names are: "
								+ Arrays.toString(BREWER.getPaletteNames()), UNKNOWN_ARGUMENT, emfContext);
						return false;
					}
					if (arguments.length > 1) {
						final IExpression<?> exp = arguments[1];
						if (exp.isConst()) {
							final Object number = exp.getConstValue();
							if (number instanceof Integer) {
								final BrewerPalette pal = BREWER.getPalette(p);
								if (pal.getCount() < (Integer) number) {
									context.warning("Palette " + p + " has only " + pal.getCount() + " colors.",
											IGamlIssue.WRONG_VALUE, emfContext, String.valueOf(pal.getCount()));
								}
							}
						}
					}
				}
			}
			return true;
		}
	}

	/** The Constant BREWER. */
	static final ColorBrewer BREWER = ColorBrewer.instance();

	/** The Constant BREWER_CACHE. */
	static final LoadingCache<String, GamaPalette> BREWER_CACHE =
			CacheBuilder.newBuilder().build(new CacheLoader<String, GamaPalette>() {

				@Override
				public GamaPalette load(final String name) throws Exception {
					IList<IColor> colors = GamaListFactory.create(Types.COLOR);
					BrewerPalette p = BREWER.getPalette(name);
					for (final Color col : p.getColors()) {
						if (col != null) { colors.add(GamaColorFactory.createFromAWTColor(col)); }
					}
					return new GamaPalette(colors);
				}
			});

	@operator (
			value = "vintage_colors",
			type = IType.LIST,
			content_type = IType.COLOR,
			can_be_const = false,
			category = { IOperatorCategory.COLOR },
			concept = { IConcept.COLOR })
	@doc (
			value = "Returns a fresh palette of eight categorical vintage inks. Names are case-sensitive: "
					+ "'Swiss' (scientific poster), 'Warm Amber' (ochre and terracotta), "
					+ "and 'Mineral' (slate and muted teal). These are not sequential or diverging data scales. "
					+ "Use a pale paper background for a vintage presentation. Unknown names raise an error.",
			examples = { @example (
					value = "list<rgb> inks <- vintage_colors('Swiss');",
					isExecutable = false) },
			see = { "brewer_colors", "palette" })
	@no_test
	public static GamaPalette vintageColors(final IScope scope, final String name) {
		if (name == null || !GamaPreferences.VINTAGE_PALETTES.containsKey(name))
			throw GamaRuntimeException.error("Unknown vintage palette '" + name
					+ "'. Available palettes: Swiss, Warm Amber, Mineral", scope);
		final IList<IColor> colors = GamaListFactory.create(Types.COLOR);
		for (final var ink : GamaPreferences.VINTAGE_PALETTES.get(name)) { colors.add(ink.get()); }
		return new GamaPalette(colors);
	}

	/**
	 * Brewer palette colors.
	 *
	 * @param scope
	 *            the scope
	 * @param type
	 *            the type
	 * @return the gama palette
	 */
	@validator (BrewerValidator.class)
	@operator (
			value = "brewer_colors",
			type = IType.LIST,
			content_type = IType.COLOR,
			can_be_const = false,
			category = { IOperatorCategory.COLOR },
			concept = { IConcept.COLOR })
	@doc (
			value = "Build a list of colors of a given type (see website http://colorbrewer2.org/). The list of palettes can be obtained by calling brewer_palettes. "
					+ "This list can be safely modified afterwards (adding or removing colors)",
			examples = { @example (
					value = "list<rgb> colors <- brewer_colors(\"OrRd\")",
					equals = "a list of 6 blue colors",
					isExecutable = false) },
			see = { "brewer_palettes" })
	@no_test
	@tests ({
			@test ("length(brewer_colors(\"Reds\")) >= 5")
	})
	public static GamaPalette brewerPaletteColors(final IScope scope, final String type) {
		if (!BREWER.hasPalette(type)) throw GamaRuntimeException.error(type + " does not exist", scope);
		try {
			return new GamaPalette(BREWER_CACHE.get(type));
		} catch (ExecutionException e) {
			throw GamaRuntimeException.error(type + " cannot be retrieved", scope);
		}
	}

	/**
	 * Brewer palette colors.
	 *
	 * @param scope
	 *            the scope
	 * @param type
	 *            the type
	 * @param nbClasses
	 *            the nb classes
	 * @return the gama palette
	 */
	@validator (BrewerValidator.class)
	@operator (
			value = "brewer_colors",
			can_be_const = false,
			type = IType.LIST,
			content_type = IType.COLOR,
			category = { IOperatorCategory.COLOR },
			concept = {})
	@doc (
			value = "Build a list of colors of a given type (see website http://colorbrewer2.org/) with a given number of classes",
			examples = { @example (
					value = "list<rgb> colors <- brewer_colors(\"Pastel1\", 5)",
					equals = "a list of 5 sequential colors in the palette named 'Pastel1'. The list of palettes can be obtained by calling brewer_palettes",
					isExecutable = false) },
			see = { "brewer_palettes" })
	@no_test
	@tests ({
			@test ("list<rgb> reds <- brewer_colors(\"Reds\", 5); length(reds) = 5"),
			@test ("list<rgb> reds2 <- brewer_colors(\"Reds\", 5); reds2[0] = rgb(255, 245, 240)"),
			// sequential palettes go from light to dark
			@test ("list<rgb> reds3 <- brewer_colors(\"Reds\", 5); reds3[0].green > reds3[4].green")
	})
	public static GamaPalette brewerPaletteColors(final IScope scope, final String type, final int nbClasses) {
		final GamaPalette cols = brewerPaletteColors(scope, type);
		if (cols.size() < nbClasses)
			throw GamaRuntimeException.error(type + " has less than " + nbClasses + " colors", scope);
		final IList<IColor> colors = GamaListFactory.create(Types.COLOR);
		for (int i = 0; i < nbClasses; i++) { colors.add(cols.get(i)); }
		return new GamaPalette(colors);
	}

	/**
	 * Brewer palette names.
	 *
	 * @param min
	 *            the min
	 * @param max
	 *            the max
	 * @return the i list
	 */
	@operator (
			value = "brewer_palettes",
			can_be_const = false,
			content_type = IType.COLOR,
			category = { IOperatorCategory.COLOR },
			concept = { IConcept.COLOR })
	@doc (
			value = "Returns the list of palettes with a given min number of classes and max number of classes)",
			examples = { @example (
					value = "list<string> palettes <- brewer_palettes(5,10)",
					equals = "a list of palettes that are composed of a min of 5 colors and a max of 10 colors",
					isExecutable = false) },
			see = { "brewer_colors" })
	@no_test
	public static IList<String> brewerPaletteNames(final int min, final int max) {
		final IList<String> palettes = GamaListFactory.create(Types.STRING);
		for (final BrewerPalette p : BREWER.getPalettes()) {
			if (p.getCount() >= min && p.getCount() <= max) { palettes.add(p.getName()); }
		}
		return palettes;
	}

	/**
	 * Brewer palette names.
	 *
	 * @param min
	 *            the min
	 * @return the i list
	 */
	@operator (
			value = "brewer_palettes",
			can_be_const = false,
			content_type = IType.STRING,
			category = { IOperatorCategory.COLOR },
			concept = {})
	@doc (
			value = "Returns the list of palettes with a given min number of classes)",
			examples = { @example (
					value = "list<string> palettes <- brewer_palettes(3)",
					equals = "a list of palettes that are composed of a min of 3 colors",
					isExecutable = false) },
			see = { "brewer_colors" })
	@no_test
	@tests ({
			@test ("list<string> names <- brewer_palettes(3); not empty(names)"),
			@test ("list<string> names2 <- brewer_palettes(3); names2 contains \"Reds\"")
	})
	public static IList<String> brewerPaletteNames(final int min) {
		final IList<String> palettes = GamaListFactory.create(Types.STRING);
		for (final BrewerPalette p : BREWER.getPalettes()) { if (p.getCount() >= min) { palettes.add(p.getName()); } }
		return palettes;
	}

	/**
	 * Gradient.
	 *
	 * @param start
	 *            the start
	 * @param stop
	 *            the stop
	 * @return the gama gradient
	 */
	@operator (
			value = "gradient",
			can_be_const = true,
			type = IType.MAP,
			content_type = IType.FLOAT,
			index_type = IType.COLOR,
			category = { IOperatorCategory.COLOR },
			concept = {})
	@doc (
			value = "returns the definition of a linear gradient between two colors, represented internally as a color map [start::0.0,stop::1.0]")
	@no_test
	public static GamaGradient gradient(final IColor start, final IColor stop) {
		GamaGradient cm = new GamaGradient();
		cm.put(start, 0d);
		cm.put(stop, 1d);
		return cm;
	}

	/**
	 * Gradient.
	 *
	 * @param start
	 *            the start
	 * @param stop
	 *            the stop
	 * @param r
	 *            the r
	 * @return the gama gradient
	 */
	@operator (
			value = "gradient",
			can_be_const = true,
			type = IType.MAP,
			content_type = IType.FLOAT,
			index_type = IType.COLOR,
			category = { IOperatorCategory.COLOR },
			concept = {})
	@doc (
			value = "returns the definition of a linear gradient between two colors, with a ratio (between 0 and 1, otherwise clamped) represented internally as a color map [start::0.0,(start*r+stop*(1-r))::r, stop::1.0]")
	@no_test
	public static GamaGradient gradient(final IColor start, final IColor stop, final Double r) {
		double val = r < 0 ? 0 : r > 1 ? 1 : r;
		GamaGradient cm = new GamaGradient();
		cm.put(start, 0d);
		cm.put(blend(start, stop, val), val);
		cm.put(stop, 1d);
		return cm;
	}

	/**
	 * Gradient.
	 *
	 * @param colors
	 *            the colors
	 * @return the gama gradient
	 */
	@operator (
			value = "gradient",
			can_be_const = true,
			type = IType.MAP,
			content_type = IType.FLOAT,
			index_type = IType.COLOR,
			category = { IOperatorCategory.COLOR },
			concept = {})
	@doc (
			value = "returns the definition of a linear gradient between n colors, represented internally as a color map [c1::0,c2::1/n-1, ... cn::n-1/n-1]")
	@no_test
	public static GamaGradient gradient(final IScope scope, final IList<IColor> colors) {
		GamaGradient cm = new GamaGradient();
		if (colors.size() < 2) throw GamaRuntimeException.error("A gradient must at least propose 2 colors", scope);
		int nb = colors.size();
		int i = 1;
		for (IColor c : colors) { cm.put(c, i++ - 1d / nb - 1); }
		return cm;
	}

	/**
	 * Gradient.
	 *
	 * @param colors
	 *            the colors
	 * @return the gama gradient
	 */
	@operator (
			value = "gradient",
			can_be_const = true,
			type = IType.MAP,
			expected_content_type = IType.FLOAT,
			content_type = IType.FLOAT,
			index_type = IType.COLOR,
			category = { IOperatorCategory.COLOR },
			concept = {})
	@doc (
			value = "returns the definition of a linear gradient between n colors provided with their positions on a scale between 0 and 1. "
					+ "A similar color map is returned, in the same color order, with all the positions normalized (so that they are shifted and scaled to fit between 0 and 1). Throws an error if the number of colors is less than 2 or if the positions are not strictly ordered")
	@no_test
	public static GamaGradient gradient(final IScope scope, final IMap<IColor, Number> colors) {
		if (colors.size() < 2) throw GamaRuntimeException.error("A gradient must at least propose 2 colors", scope);

		GamaGradient cm = new GamaGradient();
		Double min = Double.MAX_VALUE;
		Double max = Double.MIN_VALUE;
		double previous = -Double.MIN_VALUE;
		for (Number n : colors.values()) {
			double v = n.doubleValue();
			if (v <= previous) throw GamaRuntimeException.error(
					"The positions of the colors in the gradient must be provided in a stricly increasing order",
					scope);
			if (v < min) {
				min = v;
			} else if (v > max) { max = v; }
		}
		double low = min;
		double div = max - min;
		colors.forEach((c, f) -> cm.put(c, (f.doubleValue() + low) / div));
		return cm;
	}

	/**
	 * Scale.
	 *
	 * @param scope
	 *            the scope
	 * @param colors
	 *            the colors
	 * @return the gama scale
	 */
	@operator (
			value = "scale",
			can_be_const = true,
			type = IType.MAP,
			content_type = IType.FLOAT,
			index_type = IType.COLOR,
			category = { IOperatorCategory.COLOR },
			concept = {})
	@doc (
			see = "gradient",
			value = """
					Similar to gradient(map<rgb, float>) but reorders the colors based on their weight and does not normalize them, so as to effectively represent a color scale (i.e. a correspondance between a range of value and a color that implicitly begins with the lowest value). \
					For instance scale([#red::10, #green::0, #blue::30]) would produce the reverse map and associate #green to the interval 0-10, #red to 10-30, and #blue above 30. The main difference in usages is that, for instance in the definition of a \
					mesh to display, a gradient will produce interpolated colors to accomodate for the intermediary values, while a scale will stick to the colors defined.""")
	@no_test
	@tests ({
			@test ("map<float, rgb> color_scale <- map<float, rgb>(scale([#red::0.0, #blue::1.0])); color_scale[0.0] = #red"),
			@test ("map<float, rgb> color_scale2 <- map<float, rgb>(scale([#red::0.0, #blue::1.0])); color_scale2[1.0] = #blue")
	})
	public static GamaScale scale(final IScope scope, final IMap<IColor, Object> colors) {
		IMap<Double, IColor> map = GamaMapFactory.createOrdered();
		colors.forEach((c, f) -> map.put(Cast.asFloat(scope, f), c));
		return new GamaScale(scope, map);
	}

	/**
	 * Scale.
	 *
	 * @param scope
	 *            the scope
	 * @param colors
	 *            the colors
	 * @param min
	 *            the min
	 * @param max
	 *            the max
	 * @return the gama scale
	 */
	@operator (
			value = "scale",
			can_be_const = true,

			type = IType.MAP,
			content_type = IType.COLOR,
			index_type = IType.FLOAT,
			category = { IOperatorCategory.COLOR },
			concept = { IConcept.COLOR })
	@doc (
			see = "gradient",
			value = "Expects a gradient, i.e. a map<rgb,float>, where values represent the different stops of the colors. "
					+ "First normalizes the passed gradient, and then applies the resulting weights to the interval represented by min and max, so as to return a scale (i.e. absolute values instead of the stops)")
	@no_test
	public static GamaScale scale(final IScope scope, final IMap<IColor, Object> colors, final double min,
			final double max) {
		double sum = 0d;
		for (Map.Entry<IColor, Object> entry : colors.entrySet()) {
			// To make sure ?
			double d = Cast.asFloat(scope, entry.getValue());
			entry.setValue(d);
			sum += d;
		}
		double div = sum;
		IMap<Double, IColor> map = GamaMapFactory.createOrdered();
		colors.forEach((c, f) -> map.put(min + (max - min) * Cast.asFloat(scope, f) / div, c));
		return new GamaScale(scope, map);
	}

	// /**
	// * Palette.
	// *
	// * @param scope
	// * the scope
	// * @param colors
	// * the colors
	// * @param nb
	// * the nb
	// * @return the gama palette
	// */
	// @operator (
	// value = "palette",
	// can_be_const = true,
	// type = IType.LIST,
	// content_type = IType.COLOR,
	// category = { IOperatorCategory.COLOR },
	// concept = {})
	// @doc (
	// value = "returns a list of n colors chosen in the gradient (map<rgb,float>) provided. Colors are chosen by
	// interpolating the stops of the gradient (the colors and their position between 0 and 1), in the order described
	// in the gradient")
	// @no_test
	// public static GamaPalette palette(final IScope scope, final IMap<GamaColor, Number> colors, final int nb) {
	//
	// }

	/**
	 * Palette.
	 *
	 * @param scope
	 *            the scope
	 * @param colors
	 *            the colors
	 * @return the gama palette
	 */
	@operator (
			value = "palette",
			can_be_const = true,
			type = IType.LIST,
			expected_content_type = IType.COLOR,
			content_type = IType.COLOR,
			category = { IOperatorCategory.COLOR },
			concept = { IConcept.COLOR })
	@doc (
			value = "transforms a list of n colors into a palette (necessary for some layers)")
	@no_test
	@tests ({
			@test ("length(palette([#red, #green, #blue])) = 3"),
			@test ("palette([#red, #blue])[0] = #red")
	})
	public static GamaPalette palette(final IScope scope, final IList<IColor> colors) {
		return new GamaPalette(colors);
	}

}
