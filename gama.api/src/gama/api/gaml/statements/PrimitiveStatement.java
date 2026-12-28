/*******************************************************************************************************
 *
 * PrimitiveStatement.java, in gama.api, is part of the source code of the GAMA modeling and simulation platform
 * (v.2025-03).
 *
 * (c) 2007-2026 UMI 209 UMMISCO IRD/SU & Partners (IRIT, MIAT, ESPACE-DEV, CTU)
 *
 * Visit https://github.com/gama-platform/gama for license information and contacts.
 *
 ********************************************************************************************************/
package gama.api.gaml.statements;

import gama.annotations.doc;
import gama.annotations.facet;
import gama.annotations.facets;
import gama.annotations.inside;
import gama.annotations.symbol;
import gama.annotations.constants.IKeyword;
import gama.annotations.support.IConcept;
import gama.annotations.support.ISymbolKind;
import gama.api.additions.IGamaHelper;
import gama.api.annotations.validator;
import gama.api.compilation.descriptions.IActionDescription;
import gama.api.compilation.descriptions.IDescription;
import gama.api.compilation.descriptions.IDescriptionValidator.NullValidator;
import gama.api.exceptions.GamaRuntimeException;
import gama.api.gaml.symbols.Arguments;
import gama.api.gaml.symbols.ISymbol;
import gama.api.gaml.types.IType;
import gama.api.kernel.agent.IAgent;
import gama.api.kernel.object.IObject;
import gama.api.kernel.skill.ISkill;
import gama.api.kernel.species.ISpecies;
import gama.api.runtime.scope.IScope;
import gama.api.runtime.scope.Invocation;

/**
 * Implementation of primitive actions - actions defined in Java rather than GAML.
 * 
 * <p>
 * Primitive actions are built-in operations provided by GAMA's core or plugins. Unlike regular actions defined in
 * GAML, primitives are implemented in Java for performance and access to internal APIs. They are typically defined in
 * skills and can be invoked like regular actions.
 * </p>
 * 
 * <h2>Key Differences from Regular Actions</h2>
 * <ul>
 * <li>Implemented in Java using {@link IGamaHelper} instead of GAML statements</li>
 * <li>Can access low-level GAMA APIs not available in GAML</li>
 * <li>Generally faster due to native execution</li>
 * <li>Defined using Java annotations in skill classes</li>
 * <li>Don't require compilation validation (use NullValidator)</li>
 * </ul>
 * 
 * <h2>Example Java Implementation</h2>
 * <pre>
 * {@code
 * @action(name = "wander")
 * public Object primWander(IScope scope,
 *         @doc("the wandering amplitude") @optional final Integer amplitude) {
 *     // Java implementation
 *     return null;
 * }
 * }
 * </pre>
 * 
 * <h2>Example GAML Usage</h2>
 * <pre>
 * {@code
 * species animal skills: [moving] {
 *     reflex move {
 *         // 'wander' is a primitive action from the moving skill
 *         do wander(amplitude: 120);
 *     }
 * }
 * }
 * </pre>
 * 
 * <h2>Skill Association</h2>
 * <p>
 * Primitives are associated with skills. When executed, the primitive finds the appropriate skill instance from the
 * species hierarchy and uses it as the execution context.
 * </p>
 * 
 * @author Alexis Drogoul (alexis.drogoul@ird.fr)
 * @since GAMA 1.0
 * @see ActionStatement
 * @see ISkill
 * @see IGamaHelper
 */
@symbol (
		name = IKeyword.PRIMITIVE,
		kind = ISymbolKind.BEHAVIOR,
		with_sequence = true,
		with_args = true,
		internal = true,
		concept = { IConcept.ACTION, IConcept.SYSTEM })
@inside (
		kinds = { ISymbolKind.SPECIES, ISymbolKind.EXPERIMENT, ISymbolKind.MODEL, ISymbolKind.CLASS },
		symbols = IKeyword.CHART)
@facets (
		value = { @facet (
				name = IKeyword.NAME,
				type = IType.ID,
				optional = false,
				doc = { @doc ("The name of this primitive") }),
				@facet (
						name = IKeyword.VIRTUAL,
						type = IType.BOOL,
						optional = true,
						doc = { @doc ("Indicates if this primitive is virtual or not. A virtual primitive does not contain code and must be redefined in the species that implement the skill or extend the species that contain it") }),
				@facet (
						name = IKeyword.TYPE,
						type = IType.TYPE_ID,
						optional = true,
						doc = { @doc ("The type of the value returned by this primitive") }) },
		omissible = IKeyword.NAME)
// Necessary to avoid running the validator from ActionStatement
@validator (NullValidator.class)
@doc ("A primitve is an action written in Java (as opposed to GAML for regular actions")
@SuppressWarnings ({ "rawtypes" })
public class PrimitiveStatement extends ActionStatement {

	/** The skill instance that provides this primitive action (null if it's the agent itself). */
	private ISkill skill = null;

	/** Cached formal argument names in declaration order (empty array when none). */
	private static final String[] EMPTY_FORMAL_NAMES = {};
	private static final boolean[] EMPTY_OPTIONAL_FLAGS = {};
	private volatile String[] formalArgNames;
	private volatile boolean[] optionalArgFlags;

	/** Cached flag telling whether this primitive deduces its arguments from its Java method signature. */
	private volatile Boolean deducedSignature;

	/** The Java helper that implements the primitive's logic. */
	private final IGamaHelper helper;

	/**
	 * Constructs a new primitive statement.
	 * 
	 * <p>
	 * The helper is extracted from the description and will be used to execute the primitive's Java code.
	 * </p>
	 *
	 * @param desc
	 *            the primitive description
	 */
	public PrimitiveStatement(final IDescription desc) {
		super(desc);
		helper = getDescription().getHelper();
	}

	/**
	 * {@inheritDoc}
	 * 
	 * @return the action description with helper information
	 */
	@Override
	public IActionDescription getDescription() { return (IActionDescription) description; }

	/** Returns the backing Java {@link IGamaHelper} for direct invocation by compiled code. */
	public IGamaHelper getHelper() { return helper; }

	/** Returns the skill instance providing this primitive, or {@code null} for agent-level primitives. */
	public ISkill getSkill() { return skill; }

	/** Returns the cached formal argument names in declaration order (never {@code null}). */
	public String[] getFormalArgNames() {
		String[] cached = formalArgNames;
		if (cached == null) {
			initFormalArgCache();
			cached = formalArgNames;
		}
		return cached;
	}

	/** Returns the cached per-argument {@code optional} flags matching {@link #getFormalArgNames()}. */
	public boolean[] getOptionalArgFlags() {
		boolean[] cached = optionalArgFlags;
		if (cached == null) {
			initFormalArgCache();
			cached = optionalArgFlags;
		}
		return cached;
	}

	private void initFormalArgCache() {
		final IActionDescription d = getDescription();
		final Iterable<IDescription> formal = d == null ? null : d.getFormalArgs();
		if (formal == null) {
			optionalArgFlags = EMPTY_OPTIONAL_FLAGS;
			formalArgNames = EMPTY_FORMAL_NAMES;
			return;
		}
		int count = 0;
		for (final IDescription ignored : formal) { count++; }
		if (count == 0) {
			optionalArgFlags = EMPTY_OPTIONAL_FLAGS;
			formalArgNames = EMPTY_FORMAL_NAMES;
			return;
		}
		final String[] names = new String[count];
		final boolean[] opts = new boolean[count];
		int i = 0;
		for (final IDescription arg : formal) {
			names[i] = arg.getName();
			opts[i] = arg.hasFacet(IKeyword.OPTIONAL) && !arg.getFacet(IKeyword.OPTIONAL).equalsString(IKeyword.FALSE);
			i++;
		}
		optionalArgFlags = opts;
		formalArgNames = names;
	}

	/** Returns the backing Java {@link java.lang.reflect.Method} for direct MethodHandle linking, or {@code null}. */
	public java.lang.reflect.Method getJavaMethod() {
		final IActionDescription d = getDescription();
		return d == null ? null : d.getJavaMethod();
	}

	/** Returns the number of formal arguments declared by this primitive. */
	public int getFormalArgCount() { return getFormalArgNames().length; }

	/** Returns true when this primitive declares no formal arguments at all (e.g. {@code die}). */
	public boolean hasNoFormalArgs() { return getFormalArgNames().length == 0; }

	/**
	 * Returns true when this primitive deduces its arguments from its Java method signature (issue #1102) and
	 * therefore receives them positionally in {@code helper.run(..., values)} without reading {@code scope.getArg}.
	 */
	public boolean hasDeducedSignature() {
		Boolean cached = deducedSignature;
		if (cached == null) {
			final IActionDescription d = getDescription();
			cached = d != null && d.hasDeducedSignature();
			deducedSignature = cached;
		}
		return cached;
	}

	/**
	 * Builds a compile-time mapping from each call-site argument index to its formal parameter index in this
	 * primitive, or returns {@code null} if any call-site argument name is not declared on this primitive.
	 */
	public int[] buildFormalIndexMap(final String[] callArgNames) {
		if (callArgNames == null || callArgNames.length == 0) return new int[0];
		final String[] formal = getFormalArgNames();
		final int[] map = new int[callArgNames.length];
		for (int i = 0; i < callArgNames.length; i++) {
			final String name = callArgNames[i];
			int found = -1;
			for (int j = 0; j < formal.length; j++) {
				if (formal[j].equals(name)) {
					found = j;
					break;
				}
			}
			if (found < 0) return null;
			map[i] = found;
		}
		return map;
	}

	/**
	 * Executes the primitive by invoking its Java helper.
	 * 
	 * <p>
	 * The arguments of the call (handed by the scope, not complemented with the formal ones) are pushed onto the scope
	 * stack, then the helper is invoked with either the agent or the skill as
	 * context depending on whether a skill provides this primitive. The evaluated argument values are also passed to
	 * the helper (in formal-argument order), so that signature-deduced actions can receive them as typed parameters
	 * instead of reading them back from the scope.
	 * </p>
	 *
	 * @param scope
	 *            the execution scope
	 * @return the result of the helper execution
	 * @throws GamaRuntimeException
	 *             if execution fails
	 */
	@Override
	public Object privateExecuteIn(final IScope scope) throws GamaRuntimeException {
		final Invocation invocation = scope.takeInvocation(this);
		Object[] values = IGamaHelper.EMPTY_VALUES;
		final boolean deduced = hasDeducedSignature();
		if (invocation != null) {
			Arguments args = invocation.args();
			if (args != null && !args.isEmpty()) {
				// Evaluate the arguments in the caller's context before stacking them, so the very same values can be
				// handed to the helper; stackArguments then takes its already-evaluated fast path.
				if (!args.hasEvaluatedValues()) {
					final IObject caller = invocation.caller();
					final boolean pushed = caller != null && scope.push(caller);
					try {
						args = args.evaluateAgainst(scope);
					} finally {
						if (pushed) scope.pop(caller);
					}
				}
				values = valuesInFormalOrder(args.getEvaluatedKeys(), args.getEvaluatedValues());
			}
			// Signature-deduced actions receive every parameter positionally in values[]; skip populating scope locals.
			if (!deduced) { scope.stackArguments(args, invocation.caller()); }
		}
		final IAgent agent = scope.getAgent();
		return helper.run(scope, agent, skill == null ? scope.getCurrentObjectOrAgent() : skill, values);
	}

	/**
	 * Reorders evaluated argument values into formal-argument order using the cached {@link #getFormalArgNames()},
	 * so that the helper's generated lambda receives them positionally (signature-deduced actions). Arguments not
	 * supplied by the caller (optional ones) are {@code null}.
	 *
	 * @param names
	 *            the argument names as supplied by the caller (may be {@code null})
	 * @param values
	 *            the corresponding evaluated values (may be {@code null})
	 * @return the values in formal-argument order, or {@link IGamaHelper#EMPTY_VALUES} when the primitive declares no
	 *         formal arguments
	 */
	public Object[] valuesInFormalOrder(final String[] names, final Object[] values) {
		final String[] formal = getFormalArgNames();
		final int count = formal.length;
		if (count == 0) return IGamaHelper.EMPTY_VALUES;
		final Object[] result = new Object[count];
		if (names != null) {
			for (int k = 0; k < names.length; k++) {
				final String name = names[k];
				for (int i = 0; i < count; i++) {
					if (formal[i].equals(name)) {
						result[i] = values[k];
						break;
					}
				}
			}
		}
		return result;
	}

	/**
	 * Identifies and caches the skill instance that provides this primitive.
	 * 
	 * <p>
	 * When the enclosing symbol (species) is set, this method searches for the skill class that defines this primitive
	 * and caches its instance for use during execution.
	 * </p>
	 *
	 * @param enclosing
	 *            the enclosing species
	 */
	@Override
	public void setEnclosing(final ISymbol enclosing) {
		if (enclosing instanceof ISpecies spec) { skill = spec.getSkillInstanceFor(helper.getSkillClass()); }
	}

	/**
	 * Disposes of this primitive statement and clears the skill reference.
	 */
	@Override
	public void dispose() {
		skill = null;
		formalArgNames = null;
		optionalArgFlags = null;
		deducedSignature = null;
		super.dispose();
	}

}
