/*******************************************************************************************************
 *
 * attribute_key.java, in gama.annotations, is part of the source code of the GAMA modeling and simulation platform
 * (v.2025-03).
 *
 * (c) 2007-2026 UMI 209 UMMISCO IRD/SU & Partners (IRIT, MIAT, ESPACE-DEV, CTU)
 *
 * Visit https://github.com/gama-platform/gama for license information and contacts.
 *
 ********************************************************************************************************/
package gama.annotations;

import java.lang.annotation.ElementType;
import java.lang.annotation.Retention;
import java.lang.annotation.RetentionPolicy;
import java.lang.annotation.Target;

/**
 * Marks a {@code public static final} typed attribute key (an {@code AttributeKey} of {@code gama.api}) declared by a
 * skill or an architecture. Species using the skill reserve a slot for each such key in their attribute layout.
 *
 * <p>
 * The annotation repeats the key's name as a compile-time constant, so that the GAML processor can check it against
 * the declarations of the class: a key that is not {@link #hidden()} must correspond to a {@code @variable} of the
 * same name, declared in the class or one of its superclasses, whose type matches the kind of the key ({@code float}
 * for a float key, {@code int} for an int key, {@code bool} for a bool key, any other type for an object key). The
 * runtime also checks that the name and the hidden flag repeated here are those of the key.
 * </p>
 *
 * <pre>{@code
 * @attribute_key (IKeyword.SPEED) public static final FloatAttributeKey SPEED = new FloatAttributeKey(IKeyword.SPEED);
 *
 * @attribute_key (
 * 		value = "index_on_path",
 * 		hidden = true) public static final IntAttributeKey INDEX_ON_PATH = new IntAttributeKey("index_on_path", true);
 * }</pre>
 */
@Retention (RetentionPolicy.RUNTIME)
@Target (ElementType.FIELD)
public @interface attribute_key {

	/**
	 * The name of the key, identical to the name passed to its constructor.
	 *
	 * @return the name
	 */
	String value();

	/**
	 * Whether the key is internal storage, not visible as a GAML attribute; hidden keys need no {@code @variable}.
	 *
	 * @return true if hidden
	 */
	boolean hidden() default false;
}
