/*******************************************************************************************************
 *
 * CurrentExperimentExpression.java, in gama.core, is part of the source code of the GAMA modeling and simulation
 * platform .
 *
 * (c) 2007-2024 UMI 209 UMMISCO IRD/SU & Partners (IRIT, MIAT, TLU, CTU)
 *
 * Visit https://github.com/gama-platform/gama for license information and contacts.
 *
 ********************************************************************************************************/
package gaml.compiler.expressions;

import gama.annotations.constants.IKeyword;
import gama.api.compilation.descriptions.IDescription;
import gama.api.compilation.descriptions.IExperimentDescription;
import gama.api.compilation.documentation.GamlConstantDocumentation;
import gama.api.compilation.documentation.IGamlDocumentation;
import gama.api.exceptions.GamaRuntimeException;
import gama.api.gaml.expressions.IExpression;
import gama.api.gaml.types.Types;
import gama.api.kernel.simulation.IExperimentAgent;
import gama.api.runtime.scope.IScope;
import gaml.compiler.descriptions.StatementRemoteWithChildrenDescription;

/**
 * The Class MyselfExpression.
 */
public class CurrentExperimentExpression extends VariableExpression<IExperimentAgent> {

	/** The instance. */
	static CurrentExperimentExpression INSTANCE;
	
	/**
	 * Instantiates a new myself expression.
	 *
	 * @param type
	 *            the type
	 * @param definitionDescription
	 *            the definition description
	 */
	public CurrentExperimentExpression() {
		super(IKeyword.EXPERIMENT, Types.get(IKeyword.EXPERIMENT), true, null);
	}

	private CurrentExperimentExpression(final IExperimentDescription experiment) {
		super(IKeyword.EXPERIMENT, experiment.getGamlType(), true, experiment);
	}

	@Override
	public IExpression<IExperimentAgent> resolveAgainst(final IScope scope) {
		return this;
	}

	@Override
	public void setVal(final IScope scope, final Object v, final boolean create) throws GamaRuntimeException {}

	@Override
	public String getTitle() { return "pseudo variable " + getName() + " of type " + getGamlType().getName(); }

	@Override
	public IGamlDocumentation getDocumentation() { return new GamlConstantDocumentation("Represents and gives acces to the current experiment"); }

	@Override
	protected IExperimentAgent _value(final IScope scope) {
		return scope == null ? null : scope.getExperiment();
	}

	/**
	* Creates the.
	*
	* @author Alexis Drogoul (alexis.drogoul@ird.fr)
	* @return the i expression
	* @date 25 janv. 2024
	*/
	public static IExpression<IExperimentAgent> create() {
	    if (INSTANCE == null) { INSTANCE = new CurrentExperimentExpression(); }
	    return INSTANCE;
	}

	/** Keeps the declaring experiment's type in simulation-facing outputs, parameters and inline callbacks. */
	public static IExpression<IExperimentAgent> create(final IDescription context) {
		for (IDescription current = context; current != null;) {
			if (current instanceof IExperimentDescription experiment)
				return new CurrentExperimentExpression(experiment);
			current = current instanceof StatementRemoteWithChildrenDescription remote
					? remote.getLexicalEnclosingDescription() : current.getEnclosingDescription();
		}
		return create();
	}
}