/**
 *
 */
package gama.annotations;

import java.lang.annotation.ElementType;
import java.lang.annotation.Retention;
import java.lang.annotation.RetentionPolicy;
import java.lang.annotation.Target;

/**
 * The class optional. Marks a parameter of an action as optional when the action's arguments are deduced from the
 * Java method signature (see {@link action}).
 *
 * <p>
 * A parameter without this annotation is required. An optional parameter must use a wrapper type ({@code Integer},
 * {@code Double}, {@code Boolean}) or any other reference type ({@code String}, {@code IList}, ...) so that "not
 * supplied" maps cleanly to {@code null}. Java primitives stay mandatory: {@code @optional} on a primitive parameter
 * is rejected by the annotation processor, since there is no {@code null} to represent an omitted argument.
 * </p>
 *
 * <p>
 * This is a marker annotation: it carries no attributes. It is not {@code @Inherited}, which has no meaning for
 * parameter targets.
 * </p>
 *
 * @author GAMA Development Team
 * @since GAMA 2027
 * @see action
 * @see arg
 */
@Retention (RetentionPolicy.RUNTIME)
@Target (ElementType.PARAMETER)
public @interface optional {

}