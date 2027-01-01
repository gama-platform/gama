/*******************************************************************************************************
 *
 * AbstractEditor.java, in gama.ui.shared, is part of the source code of the GAMA modeling and simulation platform
 * (v.2025-03).
 *
 * (c) 2007-2026 UMI 209 UMMISCO IRD/SU & Partners (IRIT, MIAT, ESPACE-DEV, CTU)
 *
 * Visit https://github.com/gama-platform/gama for license information and contacts.
 *
 ********************************************************************************************************/
package gama.ui.shared.parameters;

import static gama.api.exceptions.GamaRuntimeException.create;

import java.util.Objects;

import org.eclipse.swt.SWT;
import org.eclipse.swt.events.ModifyEvent;
import org.eclipse.swt.events.ModifyListener;
import org.eclipse.swt.events.SelectionEvent;
import org.eclipse.swt.graphics.Color;
import org.eclipse.swt.graphics.Point;
import org.eclipse.swt.layout.GridData;
import org.eclipse.swt.layout.GridLayout;
import org.eclipse.swt.widgets.Composite;
import org.eclipse.swt.widgets.Control;

import com.google.common.primitives.Ints;

import gama.api.GAMA;
import gama.api.exceptions.GamaRuntimeException;
import gama.api.gaml.symbols.IParameter;
import gama.api.gaml.types.GamaStringType;
import gama.api.gaml.types.IType;
import gama.api.gaml.types.Types;
import gama.api.gaml.variables.AttributeDeclaration;
import gama.api.kernel.agent.IAgent;
import gama.api.kernel.simulation.IExperimentAgent;
import gama.api.kernel.simulation.ISimulationAgent;
import gama.api.runtime.scope.IScope;
import gama.api.utils.StringUtils;
import gama.api.utils.prefs.Pref;
import gama.core.experiment.parameters.ExperimentParameter;
import gama.ui.shared.interfaces.EditorListener;
import gama.ui.shared.interfaces.IParameterEditor;
import gama.ui.shared.resources.GamaColors;
import gama.ui.shared.utils.WorkbenchHelper;
import gama.ui.shared.views.toolbar.Selector;

/**
 * The Class AbstractEditor.
 *
 * @param <T>
 *            the generic type
 */
public abstract class AbstractEditor<T> implements Selector, ModifyListener, IParameterEditor<T> {

	/** The order. */
	private static int ORDER;

	/** The order. */
	private final int order = ORDER++;

	/** The listener. */
	private final EditorListener<T> listener;

	/** The agent. */
	private final IAgent agent;

	/** The scope. */
	private IScope scope;

	/** The name. */
	protected String name;

	/** The param. */
	protected final IParameter param;

	/** The different values. */
	// Values
	protected T originalValue, currentValue;

	/** The max, min and step values. */
	protected T minValue, stepValue, maxValue;

	/** The accept null. */
	// Properties
	protected boolean acceptNull = true;

	/** The is sub parameter. */
	protected /* almost final */ boolean isSubParameter;

	/** The internal modification. */
	protected volatile boolean internalModification;

	/** The expected type. */
	protected IType<?> expectedType = Types.NO_TYPE;

	/** The composite. */
	// UI Components
	protected Composite composite;

	/** The parent. */
	protected EditorsGroup parent;

	/** The editor toolbar. */
	@SuppressWarnings ("rawtypes") protected EditorToolbar editorToolbar;

	/** The editor label. */
	protected EditorLabel editorLabel;

	/** The editor control. */
	@SuppressWarnings ("rawtypes") protected EditorControl editorControl;

	/**
	 * Instantiates a new abstract editor.
	 *
	 * @param scope
	 *            the scope
	 * @param a
	 *            the a
	 * @param parameter
	 *            the parameter
	 * @param l
	 *            the l
	 */
	public AbstractEditor(final IAgent a, final IParameter parameter, final EditorListener<T> l) {
		param = parameter;
		agent = a;
		if (agent == null) throw GamaRuntimeException.error("The parameters view cannot be opened.", a.getScope());
		scope = agent.getScope().detachedCopy("in editor");
		name = param.getTitle();
		expectedType = param.getType();
		computeMaxMinAndStepValues();
		listener = l;
		try {
			currentValue = originalValue = retrieveValueOfParameter(false);
		} catch (final GamaRuntimeException e1) {
			e1.addContext("Impossible to obtain the value of " + name);
			GAMA.reportError(GAMA.getRuntimeScope(), e1, false);
		}
	}

	/**
	 * Compute max min and step values.
	 */
	protected void computeMaxMinAndStepValues() {
		Object o = param.getMinValue(getScope());
		if (o != null) { minValue = castValueToInnerType(o); }
		o = param.getMaxValue(getScope());
		if (o != null) { maxValue = castValueToInnerType(o); }
		o = param.getStepValue(getScope());
		if (o != null) { stepValue = castValueToInnerType(o); }
		if (getStepValue() == null) { stepValue = defaultStepValue(); }
	}

	/**
	 * Cast value to inner type.
	 *
	 * @param v
	 *            the v
	 * @return the t
	 */
	@SuppressWarnings ("unchecked")
	protected T castValueToInnerType(final Object v) {
		return (T) getExpectedType().cast(getScope(), v, null, false);
	}

	@Override
	public void isSubParameter(final boolean b) {
		isSubParameter = b;
	}

	/**
	 * Gets the tool items.
	 *
	 * @return the tool items
	 */
	protected abstract int[] getToolItems();

	protected String[] getValueLabelsForSizing() { return new String[0]; }

	/**
	 * Returns null by default as only some types can define a "step" value
	 *
	 * @return null
	 */
	protected T defaultStepValue() {
		return null;
	}

	@Override
	public IType<?> getExpectedType() { return expectedType; }

	@Override
	public IScope getScope() {
		if (param instanceof ExperimentParameter parameter && !parameter.isDefinedInExperiment()
				&& agent instanceof IExperimentAgent experiment) {
			final var selected = GAMA.getCurrentTopLevelAgent();
			final var owner = selected instanceof ISimulationAgent simulation && simulation.getExperiment() == experiment
					? simulation : experiment;
			if (scope.getRoot() != owner) {
				GAMA.releaseScope(scope);
				scope = owner.getScope().detachedCopy("in editor");
			}
		}
		return scope;

		//
		// if (noScope) return null;
		// if (scope != null) return scope;
		// if (agent != null) return agent.getScope();
		// return GAMA.getRuntimeScope();
	}

	@Override
	public void setActive(final Boolean active) {
		if (editorLabel != null) { editorLabel.setActive(active); }
		if (editorToolbar != null) { editorToolbar.setActive(active); }
		editorControl.setActive(active);
	}

	/**
	 * Retrieve value of parameter.
	 *
	 * @return the t
	 * @throws GamaRuntimeException
	 *             the gama runtime exception
	 */
	@SuppressWarnings ("unchecked")
	protected T retrieveValueOfParameter(final boolean retrieveVarValue) throws GamaRuntimeException {
		try {
			Object result;
			final IScope evaluation = getScope();
			if (param instanceof ExperimentParameter parameter) {
				final var target = parameter.isDefinedInExperiment() ? evaluation.getExperiment()
						: evaluation.getRoot() instanceof ISimulationAgent simulation
								? simulation : null;
				result = target == null ? param.value(evaluation) : readAgentVariable(evaluation, target, param.getName());
			} else if (getScope() != null /* && agent == null */ && retrieveVarValue
					|| agent.getSpecies().hasVar(param.getName())) {
				// We are in a case where this is an experiment/simulation
				// parameter and we want to retrieve the "deep"
				// value of it
				result = readAgentVariable(getScope(), getAgent(), param.getName());
			} else {
				result = param.value(getScope());
			}
			if (getExpectedType() == Types.STRING)
				return (T) StringUtils.toJavaString(GamaStringType.staticCast(getScope(), result, false));
			return (T) getExpectedType().cast(getScope(), result, null, false);
		} catch (Exception e) {
			throw create(e, getScope());
		}

	}

	/**
	 * Reads the value of a variable of an agent with the semantics of GAML. Keeps the behavior of the former
	 * scope-based access: {@code null} for a missing or dead agent, and names not declared by the species of the agent
	 * resolve to the variables of its host (e.g. experiment variables read through a simulation).
	 *
	 * @param scope
	 *            the scope used for the evaluation
	 * @param a
	 *            the agent
	 * @param name
	 *            the name of the variable
	 * @return the value, or null
	 */
	private static Object readAgentVariable(final IScope scope, final IAgent a, final String name) {
		if (a == null || a.dead()) return null;
		if (!a.getSpecies().hasVar(name)) {
			final IAgent host = a.getHost();
			if (host != null && host.getSpecies().hasVar(name)) return host.getAttribute(scope, name);
		}
		return a.getAttribute(scope, name);
	}

	/**
	 * Modify value of parameter with.
	 *
	 * @param newValue
	 *            the new value
	 * @throws GamaRuntimeException
	 *             the gama runtime exception
	 */
	private final void modifyValueOfParameterWith(final Object newValue) throws GamaRuntimeException {
		if (param instanceof ExperimentParameter parameter) {
			final IScope evaluation = getScope();
			if (parameter.isDefinedInExperiment() || evaluation.getRoot() instanceof ISimulationAgent) {
				parameter.setAgentValue(evaluation, newValue);
			} else {
				parameter.setValue(evaluation, newValue);
			}
			return;
		} else if (param instanceof AttributeDeclaration) {
			((AttributeDeclaration) param).setVal(getScope(), agent, newValue);
			return;
		}
		param.setValue(agent.getScope(), newValue);
	}

	/**
	 * Compare to.
	 *
	 * @param e
	 *            the e
	 * @return the int
	 */
	@Override
	public int compareTo(final IParameterEditor<T> e) {
		return Ints.compare(order, e.getOrder());
	}

	@Override
	public int getOrder() { return order; }

	/**
	 * Gets the label.
	 *
	 * @return the label
	 */
	public EditorLabel getLabel() { return editorLabel; }

	/**
	 * Gets the editor.
	 *
	 * @return the editor
	 */
	public Control getEditor() { return editorControl.getControl(); }

	/**
	 * Creates the controls.
	 *
	 * @param parent
	 *            the parent
	 */
	@Override
	public void createControls(final EditorsGroup parent) {
		this.parent = parent;
		internalModification = true;
		// Create the label of the value editor
		editorLabel = createEditorLabel();
		// Create the composite that will hold the value editor and the toolbar
		composite = createValueComposite();
		// Create and initialize the value editor
		editorControl = createEditorControl();
		// Create and initialize the toolbar associated with the value editor
		editorToolbar = createEditorToolbar();
		internalModification = false;
	}

	/** Upper bound on a value composite's unconstrained preferred width so long values do not crush labels. */
	private static final int MAX_VALUE_PREFERRED_WIDTH = 200;

	/**
	 * Creates the value composite.
	 *
	 * @return the composite
	 */
	Composite createValueComposite() {
		composite = new Composite(parent, SWT.NONE) {
			@Override
			public Point computeSize(final int wHint, final int hHint, final boolean changed) {
				final Point size = super.computeSize(wHint, hHint, changed);
				if (wHint == SWT.DEFAULT && size.x > MAX_VALUE_PREFERRED_WIDTH) { size.x = MAX_VALUE_PREFERRED_WIDTH; }
				return size;
			}
		};
		GamaColors.setBackground(parent.getBackground(), composite);
		final var data = new GridData(SWT.FILL, SWT.CENTER, true, false);
		data.minimumWidth = 100;
		composite.setLayoutData(data);
		// Important to keep two columns as AbstractStatementEditor relies on it
		final var layout = new GridLayout(2, false);
		composite.setLayout(layout);
		return composite;
	}

	/**
	 * Creates the editor label.
	 *
	 * @return the editor label
	 */
	EditorLabel createEditorLabel() {
		editorLabel = new EditorLabel(this, parent, name, isSubParameter);
		return editorLabel;
	}

	/**
	 * Gets the editor control background.
	 *
	 * @return the editor control background
	 */
	Color getEditorControlBackground() {
		return parent.getBackground(); // by default
	}

	/**
	 * Gets the editor control foreground.
	 *
	 * @return the editor control foreground
	 */
	Color getEditorControlForeground() {
		return GamaColors.getTextColorForBackground(getEditorControlBackground()).color(); // by
		// default
	}

	/**
	 * Creates the editor toolbar.
	 *
	 * @return the editor toolbar
	 */
	@SuppressWarnings ({ "unchecked", "rawtypes" })
	EditorToolbar createEditorToolbar() {
		editorToolbar = new EditorToolbar(this, parent);
		updateToolbar();
		return editorToolbar;
	}

	/**
	 * Creates the editor control.
	 *
	 * @return the editor control
	 */
	@SuppressWarnings ("rawtypes")
	EditorControl createEditorControl() {
		boolean isCombo = param.getAmongValue(getScope()) != null;
		boolean isEditable = param.isEditable(getScope());
		if (isEditable) {
			if (isCombo) {
				editorControl =
						new ComboEditorControl(this, composite, getExpectedType(), param.getAmongValue(getScope()));
			} else {
				editorControl = new EditorControl<>(this, createCustomParameterControl(composite));
			}
		} else {
			editorControl = new FixedValueEditorControl(this, composite);
		}
		editorControl.displayParameterValue();
		return editorControl;
	}

	/**
	 * Gets the min value.
	 *
	 * @return the min value
	 */
	protected T getMinValue() { return minValue; }

	/**
	 * Gets the max value.
	 *
	 * @return the max value
	 */
	protected T getMaxValue() { return maxValue; }

	/**
	 * Gets the step value.
	 *
	 * @return the step value
	 */
	protected T getStepValue() { return stepValue; }

	/**
	 * Gets the listener.
	 *
	 * @return the listener
	 */
	protected EditorListener<?> getListener() { return listener; }

	/**
	 * Sets the parameter value.
	 *
	 * @param val
	 *            the new parameter value
	 */
	protected void setParameterValue(final T val) {
		WorkbenchHelper.asyncRun(() -> {
			try {
				if (listener == null) {
					modifyValueOfParameterWith(val);
				} else {
					listener.valueModified(val);
				}
			} catch (final Exception e) {
				GamaRuntimeException ex = create(e, getScope());
				ex.addContext("Value of " + name + " cannot be modified");
				GAMA.reportError(getScope(), ex, false);
				return;
			}
		});
	}

	/**
	 * Gets the parameter grid data.
	 *
	 * @return the parameter grid data
	 */
	protected Object getEditorControlGridData() {
		final var d = new GridData(SWT.FILL, SWT.CENTER, true, false);
		d.minimumWidth = 50;
		return d;
	}

	/**
	 * Creates the custom parameter control.
	 *
	 * @param comp
	 *            the comp
	 * @return the control
	 * @throws GamaRuntimeException
	 *             the gama runtime exception
	 */
	protected abstract Control createCustomParameterControl(Composite comp) throws GamaRuntimeException;

	/**
	 * Display parameter value.
	 */
	protected abstract void displayParameterValue();

	@Override
	public boolean isValueModified() { return isValueDifferentFrom(getOriginalValue()); }

	/** Whether a preference can be restored to its compiled-in default. */
	protected boolean canRevertToDefault() {
		return param instanceof Pref<?> preference && isValueDifferentFrom(preference.getDefaultValue());
	}

	/**
	 * Checks if is value different from.
	 *
	 * @param newVal
	 *            the new val
	 * @return true, if is value different from
	 */
	public boolean isValueDifferentFrom(final Object newVal) {
		return !Objects.equals(currentValue, newVal);
	}

	@Override
	public void revertToDefaultValue() {
		modifyAndDisplayValue(getOriginalValue());
	}

	@Override
	public IParameter getParam() { return param; }

	/**
	 * Modify value.
	 *
	 * @param val
	 *            the val
	 * @return true, if successful
	 * @throws GamaRuntimeException
	 *             the gama runtime exception
	 */
	@SuppressWarnings ("unchecked")
	// Passes Object on purpose so that Float and Int editors can cast it.
	// Returns whether or not the modification is **accepted**
	protected boolean modifyValue(final Object val) throws GamaRuntimeException {
		if (!isValueDifferentFrom(val)) return true;
		currentValue = (T) val;
		editorLabel.signalChanged(isValueModified());
		if (!internalModification) { setParameterValue(currentValue); }
		return true;
	}

	@Override
	public void updateWithValueOfParameter(final boolean synchronously, final boolean retrieveVarValue) {
		try {
			final var newVal = retrieveValueOfParameter(retrieveVarValue);
			currentValue = newVal;
			Runnable run = () -> {
				internalModification = true;
				if (parent != null && !parent.isDisposed()) {
					editorControl.updateAmongValues(param.getAmongValue(getScope()));
					computeMaxMinAndStepValues();
					if (editorLabel != null) { editorLabel.signalChanged(isValueModified()); }
					editorControl.displayParameterValue();
					updateToolbar();
					composite.update();
				}
				internalModification = false;
			};
			if (synchronously) {
				WorkbenchHelper.run(run);
			} else {
				WorkbenchHelper.asyncRun(run);
			}

		} catch (final GamaRuntimeException e) {
			e.addContext("Unable to obtain the value of " + name);
			GAMA.reportError(GAMA.getRuntimeScope(), e, false);
			return;
		}
	}

	@Override
	public void displayValue(final T value) {
		WorkbenchHelper.run(() -> {
			if (parent == null || parent.isDisposed()) return;
			internalModification = true;
			currentValue = value;
			if (editorLabel != null) { editorLabel.signalChanged(isValueModified()); }
			editorControl.displayParameterValue();
			updateToolbar();
			composite.update();
			internalModification = false;
		});
	}

	/**
	 * Modify and display value.
	 *
	 * @param val
	 *            the val
	 */
	protected final void modifyAndDisplayValue(final T val) {
		modifyValue(val);
		WorkbenchHelper.asyncRun(() -> {
			editorControl.displayParameterValue();
			updateToolbar();
		});

	}

	/**
	 * Update toolbar. Redefined in subclasses
	 */
	protected void updateToolbar() {
		if (editorToolbar != null && !editorToolbar.isDisposed()) { editorToolbar.update(); }
	}

	/**
	 * Gets the agent.
	 *
	 * @return the agent
	 */
	protected IAgent getAgent() {
		/* if (agent != null) */return agent;
		// if (scope == null) return null;
		// return scope.getSimulation();
	}

	@Override
	public void modifyText(final ModifyEvent e) {}

	@Override
	public void widgetSelected(final SelectionEvent e) {}

	@Override
	public void widgetDefaultSelected(final SelectionEvent e) {}

	/**
	 * Gets the original value.
	 *
	 * @return the original value
	 */
	protected T getOriginalValue() { return originalValue; }

	@Override
	public T getCurrentValue() { return currentValue; }

	/**
	 * Sets the original value.
	 *
	 * @param originalValue
	 *            the new original value
	 */
	protected void setOriginalValue(final T originalValue) { this.originalValue = originalValue; }

	/**
	 * Apply plus.
	 *
	 * @return the t
	 */
	protected T applyPlus() {
		return null;
	}

	/**
	 * Apply minus.
	 *
	 * @return the t
	 */
	protected T applyMinus() {
		return null;
	}

	/**
	 * Apply revert.
	 *
	 * @return the t
	 */
	protected T applyRevert() {
		if (!isValueModified() && param instanceof Pref<?> preference) {
			return castValueToInnerType(preference.getDefaultValue());
		}
		return getOriginalValue();
	}

	/**
	 * Apply browse.
	 */
	protected void applyBrowse() {}

	/**
	 * Apply inspect.
	 */
	protected void applyInspect() {}

	/**
	 * Apply edit.
	 */
	protected void applyEdit() {}

	/**
	 * Apply change.
	 */
	protected void applyChange() {}

	/**
	 * Apply define.
	 */
	protected void applyDefine() {}

	/**
	 * Apply save.
	 */
	protected void applySave() {}

	/**
	 * Dispose.
	 */
	public void dispose() {
		if (editorLabel != null && !editorLabel.isDisposed()) {
			editorLabel.dispose();
			editorLabel = null;
		}
		if (editorControl != null && !editorControl.getControl().isDisposed()) {
			editorControl.getControl().dispose();
			editorControl = null;
		}
		if (composite != null && !composite.isDisposed()) {
			composite.dispose();
			composite = null;
		}
		GAMA.releaseScope(scope);
	}

	/**
	 * Checks if is disposed.
	 *
	 * @author Alexis Drogoul (alexis.drogoul@ird.fr)
	 * @return true, if is disposed
	 * @date 21 févr. 2024
	 */
	@Override
	public boolean isDisposed() {
		if (editorLabel != null && editorLabel.isDisposed() || editorControl != null && editorControl.isDisposed())
			return true;
		if (composite != null && composite.isDisposed()) return true;
		return false;
	}

}
