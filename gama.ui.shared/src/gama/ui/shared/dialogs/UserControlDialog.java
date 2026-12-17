/*******************************************************************************************************
 *
 * UserControlDialog.java, in gama.ui.shared, is part of the source code of the GAMA modeling and simulation platform
 * (v.2025-03).
 *
 * (c) 2007-2026 UMI 209 UMMISCO IRD/SU & Partners (IRIT, MIAT, ESPACE-DEV, CTU)
 *
 * Visit https://github.com/gama-platform/gama for license information and contacts.
 *
 ********************************************************************************************************/
package gama.ui.shared.dialogs;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Map;

import org.eclipse.jface.dialogs.IDialogConstants;
import org.eclipse.swt.SWT;
import org.eclipse.swt.events.SelectionAdapter;
import org.eclipse.swt.events.SelectionEvent;
import org.eclipse.swt.graphics.Point;
import org.eclipse.swt.graphics.Rectangle;
import org.eclipse.swt.layout.FillLayout;
import org.eclipse.swt.layout.GridData;
import org.eclipse.swt.widgets.Button;
import org.eclipse.swt.widgets.Composite;
import org.eclipse.swt.widgets.Control;
import org.eclipse.swt.widgets.Label;
import org.eclipse.swt.widgets.Shell;

import gama.api.gaml.symbols.IVariable;
import gama.api.GAMA;
import gama.api.gaml.statements.IStatement;
import gama.api.kernel.agent.IAgent;
import gama.api.runtime.scope.IScope;
import gama.gaml.statements.UserCommandStatement;
import gama.gaml.statements.UserInputStatement;
import gama.ui.shared.interfaces.IParameterEditor;
import gama.ui.shared.parameters.AbstractEditor;
import gama.ui.shared.parameters.AgentAttributesEditorsList;
import gama.ui.shared.parameters.EditorFactory;
import gama.ui.shared.parameters.EditorsGroup;
import gama.ui.shared.resources.GamaIcon;
import gama.ui.shared.resources.IGamaIcons;

/**
 * The class EditorsDialog.
 *
 * @author drogoul
 * @since 10 mai 2012
 *
 */
public class UserControlDialog extends AbstractDetailsDialog {

	/**
	 * The Class PreviousDialog.
	 */
	public static class PreviousDialog {

		/** The location. */
		final Point location;

		/** The extent. */
		final Point extent;

		/** The toggled. */
		final boolean toggled;

		/** The name. */
		final String name;

		/**
		 * Instantiates a new previous dialog.
		 *
		 * @param d
		 *            the d
		 */
		PreviousDialog(final UserControlDialog d) {
			location = d.getShell().getLocation();
			extent = d.getShell().getSize();
			toggled = d.detailsArea != null;
			name = d.title;
		}

	}

	/** The current. */
	public static UserControlDialog current = null;

	/** The previous. */
	private static PreviousDialog previous = null;

	/** The user commands. */
	private final List<IStatement> userCommands;

	/** The scope. */
	final IScope scope;

	/**
	 * Instantiates a new user control dialog.
	 *
	 * @param scope
	 *            the scope
	 * @param panel
	 *            the panel
	 */
	public UserControlDialog(final IScope scope, final IStatement panel) {
		super((Shell) null, "[" + scope.getAgent().getName() + "] " + panel.getName(), null, null);
		setShellStyle(SWT.CLOSE | SWT.BORDER | SWT.TOOL | SWT.MODELESS | SWT.RESIZE);
		if (panel instanceof IStatement.UserPanel userPanel) {
			userCommands = userPanel.getUserCommands();
		} else {
			userCommands = Collections.emptyList();
		}
		this.scope = scope;
	}

	@Override
	public boolean close() {
		previous = new PreviousDialog(this);
		current = null;
		scope.setOnUserHold(false);
		return super.close();
	}

	@Override
	protected void configureShell(final Shell newShell) {
		super.configureShell(newShell);
		if (previous == null || !previous.name.equals(title)) return;
		newShell.setLocation(previous.location);
		newShell.setSize(previous.extent);

	}

	@Override
	public int open() {
		current = this;
		return super.open();
	}

	@Override
	protected Control createContents(final Composite parent) {
		final Composite composite = (Composite) super.createContents(parent);
		if (previous != null && previous.name.equals(title) && previous.toggled) {
			detailsArea = createDetailsArea(composite);
		}
		return composite;

	}

	@Override
	protected void createButtonsForButtonBar(final Composite parent) {
		createButton(parent, IDialogConstants.OK_ID, "Continue", true);
		detailsButton = createButton(parent, IDialogConstants.DETAILS_ID,
				"Inspect " + scope.getAgent().getName() + "...", false);
		detailsButton.setImage(GamaIcon.named(IGamaIcons.MENU_INSPECT).image());

	}

	@Override
	protected Control createDialogArea(final Composite parent) {
		final Composite above = (Composite) super.createDialogArea(parent);
		final EditorsGroup composite = new EditorsGroup(above);
		for (final IStatement c : userCommands) {
			if (c instanceof UserCommandStatement ucs) {
				final List<UserInputStatement> inputs = ucs.getInputs();
				final int nbLines = inputs.size() > 1 ? inputs.size() : 1;
				final int nbCol = inputs.size() > 0 ? 1 : 3;
				final Button b = new Button(composite, SWT.PUSH);
				b.setText(c.getName());
				b.setEnabled(ucs.isEnabled(scope));
				final GridData gd = new GridData(SWT.LEFT, SWT.TOP, true, true, nbCol, nbLines);
				b.setLayoutData(gd);
				b.addSelectionListener(new SelectionAdapter() {

					@Override
					public void widgetSelected(final SelectionEvent e) {
						scope.execute(c);
						GAMA.getExperiment().refreshAllOutputs();
					}

				});
				for (final UserInputStatement i : inputs) {
					i.value(scope);
					scope.execute(i);
					EditorFactory.create(scope, composite, i, newValue -> {
						i.setValue(scope, newValue);
						scope.execute(i);
					}, false);
				}

				final Label sep = new Label(composite, SWT.SEPARATOR | SWT.HORIZONTAL);
				final GridData data = new GridData(SWT.FILL, SWT.FILL, true, true, 3, 1);
				sep.setLayoutData(data);
			}
		}
		composite.layout();
		composite.pack();

		return composite;
	}

	@Override
	protected boolean isResizable() { return true; }

	@Override
	protected void toggleDetailsArea() {
		final Point oldWindowSize = getShell().getSize();
		Point newWindowSize = cachedWindowSize;
		cachedWindowSize = oldWindowSize;

		// Show the details area.
		if (detailsArea == null) {
			detailsArea = createDetailsArea((Composite) getContents());
		}

		// Hide the details area.
		else {
			detailsArea.dispose();
			detailsArea = null;
		}

		/*
		 * Must be sure to call getContents().computeSize(SWT.DEFAULT, SWT.DEFAULT) before calling
		 * getShell().setSize(newWindowSize) since controls have been added or removed.
		 */

		// Compute the new window size.
		final Point oldSize = getContents().getSize();
		final Point newSize = getContents().computeSize(SWT.DEFAULT, SWT.DEFAULT);
		if (newWindowSize == null) {
			newWindowSize = new Point(oldWindowSize.x + newSize.x - oldSize.x, oldWindowSize.y + newSize.y - oldSize.y);
		}

		// Crop new window size to screen.
		final Point windowLoc = getShell().getLocation();
		final Rectangle screenArea = getContents().getDisplay().getClientArea();
		if (newWindowSize.y > screenArea.height - (windowLoc.y - screenArea.y)) {
			newWindowSize.y = screenArea.height - (windowLoc.y - screenArea.y);
		}
		if (newWindowSize.x > screenArea.width - (windowLoc.x - screenArea.x)) {
			newWindowSize.x = screenArea.width - (windowLoc.x - screenArea.x);
		}
		getShell().setSize(newWindowSize);
		// ((Composite) getContents()).pack();
		((Composite) getContents()).layout();
	}

	@SuppressWarnings ({ "rawtypes", "unchecked" })
	@Override
	protected Control createDetailsArea(final Composite parent) {
		final EditorsGroup compo = new EditorsGroup(parent, SWT.BORDER | SWT.SHADOW_IN);
		// compo.setBackground(WorkbenchHelper.getDisplay().getSystemColor(SWT.COLOR_GRAY));
		final FillLayout layout = new FillLayout();
		compo.setLayout(layout);
		final IAgent agent = scope.getAgent();
		final AgentAttributesEditorsList editors = new AgentAttributesEditorsList();
		final List<IVariable> vars = new ArrayList<>();
		for (final IVariable v : agent.getSpecies().getVars()) { if (!v.isInternal()) { vars.add(v); } }
		editors.add(vars, agent);
		final Map<String, IParameterEditor<?>> parameters = editors.getSections().get(agent);
		if (parameters != null) {
			final List<AbstractEditor> list = new ArrayList(parameters.values());
			Collections.sort(list);
			for (final AbstractEditor gpParam : list) { gpParam.createControls(compo); }
		}
		return compo;

	}

}
