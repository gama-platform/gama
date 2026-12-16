/*******************************************************************************************************
 *
 * GamlClass.java, in gama.core, is part of the source code of the GAMA modeling and simulation platform (v.2025-03).
 *
 * (c) 2007-2025 UMI 209 UMMISCO IRD/SU & Partners (IRIT, MIAT, ESPACE-DEV, CTU)
 *
 * Visit https://github.com/gama-platform/gama for license information and contacts.
 *
 ********************************************************************************************************/
package gama.core.object;

import java.util.ArrayList;
import java.util.Collection;
import java.util.List;
import java.util.Map;

import gama.annotations.doc;
import gama.annotations.facet;
import gama.annotations.facets;
import gama.annotations.inside;
import gama.annotations.symbol;
import gama.annotations.constants.IKeyword;
import gama.annotations.support.IConcept;
import gama.annotations.support.ISymbolKind;
import gama.api.annotations.validator;
import gama.api.compilation.descriptions.IClassDescription;
import gama.api.compilation.descriptions.IDescription;
import gama.api.compilation.descriptions.IDescriptionValidator;
import gama.api.exceptions.GamaRuntimeException;
import gama.api.gaml.GAML;
import gama.api.gaml.statements.ActionStatement;
import gama.api.gaml.statements.IStatement;
import gama.api.gaml.statements.IStatement.WithArgs;
import gama.api.gaml.symbols.ISymbol;
import gama.api.gaml.symbols.IVariable;
import gama.api.gaml.symbols.Symbol;
import gama.api.gaml.types.IType;
import gama.api.kernel.object.IClass;
import gama.api.kernel.object.IObject;
import gama.api.kernel.object.IObjectConstructor;
import gama.api.kernel.GamaMetaModel;
import gama.api.kernel.species.IModelSpecies;
import gama.api.kernel.species.ISpecies;
import gama.api.runtime.scope.IScope;
import gama.api.types.list.IList;
import gama.api.types.map.GamaMapFactory;
import gama.api.utils.json.IJson;
import gama.api.utils.json.IJsonValue;
import gama.core.object.GamlClass.ClassValidator;

/**
 * The {@code GamlClass} serves as a base class for species-related classes in the GAMA platform. It encapsulates shared
 * variables, actions, and a reference to a parent class.
 */
@symbol (
		name = { IKeyword.CLASS },
		kind = ISymbolKind.CLASS,
		with_sequence = true,
		concept = { IConcept.SPECIES, IConcept.CLASS })
@inside (
		kinds = { ISymbolKind.MODEL })
@facets (
		value = {

				@facet (
						name = IKeyword.NAME,
						type = IType.ID,
						optional = false,
						doc = @doc ("the identifier of the class, which must be unique in the model. It is used to refer to the class in the model, and to create instances of it.")),
				@facet (
						name = IKeyword.PARENT,
						type = IType.TYPE,
						optional = true,
						doc = @doc ("the parent class (inheritance)")),
				@facet (
						name = IKeyword.VIRTUAL,
						type = IType.BOOL,
						optional = true,
						doc = @doc ("whether the class is virtual (cannot be instantiated, but only used as a parent) (false by default)")) },
		omissible = IKeyword.NAME)
@doc (
		value = "The class statement allows modelers to define new classes in the model. A class is a template for creating objects, and can be used to define the attributes and actions of objects in the model. Classes can inherit from other classes")
@validator (ClassValidator.class)
public class GamlClass extends Symbol implements IClass {

	/** A map containing the variables defined in this class. */
	protected final Map<String, IVariable> variables = GamaMapFactory.createOrdered();

	/** A map containing the actions defined in this class. */
	protected final Map<String, IStatement.Action> actions = GamaMapFactory.createOrdered();

	/** The parent class of this class, if any. */
	protected IClass parentClass;

	/** The parent species. */
	protected IModelSpecies macroSpecies;

	/** Lazily computed typed attribute slot layout shared by all instances of this class. */
	private volatile gama.api.kernel.object.AttributeLayout attributeLayout;

	/** Compiled forms owned by the execution accelerator, such as a generated instance class. */
	private final gama.api.compilation.acceleration.CompiledDelegate<Object> accelerationCache =
			new gama.api.compilation.acceleration.CompiledDelegate<>();

	/**
	 * The Class ClassValidator.
	 */
	public static class ClassValidator implements IDescriptionValidator<IDescription> {

		/**
		 * Method validate()
		 *
		 * @see gama.gaml.compilation.IDescriptionValidator#validate(gama.gaml.descriptions.IDescription)
		 */
		@Override
		public void validate(final IDescription desc) {
			final IClassDescription sd = (IClassDescription) desc;
			/** The name. */
			final String name = sd.getName();
			if (GAML.isUnaryOperator(name)) {
				sd.error("The name '" + name + "' cannot be used for naming this " + sd.getKeyword()
						+ ", as the derived casting operator (" + name
						+ "(...)) would conflict with an existing unary operator");
			}

		}

	}

	/**
	 * @param desc
	 */
	public GamlClass(final IDescription desc) {
		super(desc);
		setName(description.getName());
	}

	@Override
	public void setChildren(final Iterable<? extends ISymbol> children) {
		// Then we classify the children in their categories
		for (final ISymbol s : children) {
			if (s instanceof IVariable) {
				variables.put(s.getName(), (IVariable) s);
			} else if (s instanceof ActionStatement) {
				s.setEnclosing(this);
				actions.put(s.getName(), (ActionStatement) s);
			}
		}
		variables.forEach((n, v) -> v.setEnclosing(this));
	}

	/**
	 * Sets the parent class of this class.
	 *
	 * @param parentClass
	 *            the parent class to set
	 */
	public void setParentClass(final GamlClass parentClass) { this.parentClass = parentClass; }

	/**
	 * Retrieves the variables defined in this class.
	 *
	 * @return a map of variable names to their definitions
	 */
	public Map<String, IVariable> getVariables() { return variables; }

	/**
	 * Retrieves the actions defined in this class.
	 *
	 * @return a map of action names to their definitions
	 */
	@Override
	public Collection<IStatement.Action> getActions() { return actions.values(); }

	/**
	 * Gets the var.
	 *
	 * @param n
	 *            the n
	 * @return the var
	 */
	@Override
	public IVariable getVar(final String n) {
		return variables.get(n);
	}

	/**
	 * Checks for var.
	 *
	 * @param name
	 *            the name
	 * @return true, if successful
	 */
	@Override
	public boolean hasVar(final String name) {
		return variables.containsKey(name);
	}

	/**
	 * Gets the action.
	 *
	 * @param name
	 *            the name
	 * @return the action
	 */
	@Override
	public WithArgs getAction(final String name) {
		return actions.get(name);
	}

	/**
	 * Adds a variable to this class.
	 *
	 * @param name
	 *            the name of the variable
	 * @param variable
	 *            the variable to add
	 */
	public void addVariable(final String name, final IVariable variable) {
		variables.put(name, variable);
	}

	/**
	 * Adds an action to this class.
	 *
	 * @param name
	 *            the name of the action
	 * @param action
	 *            the action to add
	 */
	public void addAction(final String name, final ActionStatement action) {
		actions.put(name, action);
	}

	/**
	 * Serialize to json. This method serializes the class to a JSON object
	 *
	 * @param json
	 *            the json
	 * @return the json value
	 */
	@Override
	public IJsonValue serializeToJson(final IJson json) {
		return json.typedObject(getGamlType(), IKeyword.NAME, getName());
	}

	/**
	 */
	@Override
	public gama.api.compilation.acceleration.CompiledDelegate<Object> getAccelerationCache() {
		return accelerationCache;
	}

	@Override
	public boolean isBytecodeCompilationDisabled() {
		return macroSpecies != null && macroSpecies.isBytecodeCompilationDisabled();
	}

	@Override
	public void dispose() {
		if (getDescription().isBuiltIn()) return;
		attributeLayout = null;
		accelerationCache.clear();
		// Dispose of resources if necessary
		for (IVariable variable : variables.values()) { variable.dispose(); }
		for (IStatement.Action action : actions.values()) { action.dispose(); }
		variables.clear();
		actions.clear();
		macroSpecies = null;
		parentClass = null;
	}

	@Override
	public IType<?> getGamlType() { return getDescription().getTypeNamed(getName()); }

	@Override
	public Collection<String> getVarNames() { return getDescription().getAttributeNames(); }

	@Override
	public Collection<IVariable> getVars() { return variables.values(); }

	/**
	 * Checks if this species extends another species.
	 *
	 * @param s
	 *            the species to check against
	 * @return {@code true} if this species extends the given species, {@code false} otherwise
	 */
	@Override
	public boolean extendsClassOrSpecies(final IClass s) {
		final IClass parent = getParent();
		if (parent == null) return false;
		if (parent == s) return true;
		return parent.extendsClassOrSpecies(s);
	}

	@Override
	public IClassDescription getDescription() { return (IClassDescription) description; }

	@Override
	public IClass getParent() {
		if (parentClass == null) {
			final String name = getDescription().getParentName();
			IModelSpecies currentMacroSpec = this.getMacroSpecies(); // model species
			parentClass = currentMacroSpec == null ? GamaMetaModel.getClass(name)
					: currentMacroSpec.getClass(name);
		}
		return parentClass;
	}

	@Override
	public IList<? extends IClass> getSubSpecies(final IScope scope) {
		return null;
	}

	/**
	 * Sets the parent species.
	 *
	 * @param model
	 *            the new parent species
	 */
	@Override
	public void setMacroSpecies(final ISpecies model) { macroSpecies = (IModelSpecies) model; }

	/**
	 * Gets the parent species.
	 *
	 * @return the parent species
	 */
	public IModelSpecies getMacroSpecies() { return macroSpecies; }

	@Override
	public List<? extends IClass> getSelfWithParents() {
		final List<IClass> retVal = new ArrayList<>();
		retVal.add(this);
		IClass currentParent = this.getParent();
		while (currentParent != null) {
			retVal.add(currentParent);
			currentParent = currentParent.getParent();
		}

		return retVal;
	}

	@Override
	public IObject createInstance(final IScope scope, final Map<String, Object> args) {
		if (getDescription().isAbstract())
			throw GamaRuntimeException.error("Cannot instantiate abstract class " + getName(), scope);
		final var constructor = getDescription().getConstructor();
		if (constructor == null) {
			if (getDescription().getJavaBase() != IObject.class)
				throw GamaRuntimeException.error(
						"No Java instance constructor for class " + getName(), scope);
			final IObject generated =
					gama.api.compilation.acceleration.ExecutionAcceleration.get().createObject(scope, this, args);
			if (generated != null) return generated;
			return new GamlObject(scope, this, args);
		}
		if (!(constructor instanceof IObjectConstructor objectConstructor))
			throw GamaRuntimeException.error("Class " + getName() + " requires an object constructor", scope);
		final IObject object = objectConstructor.create(scope, this);
		if (object == null || object.getSpecies() != this)
			throw GamaRuntimeException.error(
					"Java constructor did not create an instance of " + getName(), scope);
		object.initializeAttributesWithOwner(scope, args);
		return object;
	}

	@Override
	public gama.api.kernel.object.AttributeLayout getAttributeLayout() {
		gama.api.kernel.object.AttributeLayout layout = attributeLayout;
		if (layout != null) return layout;
		synchronized (this) {
			layout = attributeLayout;
			if (layout != null) return layout;
			final IClass parent = getParent();
			final gama.api.kernel.object.AttributeLayout parentLayout =
					parent != null && parent != this ? parent.getAttributeLayout() : null;
			layout = gama.api.kernel.object.AttributeLayout.build(parentLayout, variables.values());
			attributeLayout = layout;
			return layout;
		}
	}

}