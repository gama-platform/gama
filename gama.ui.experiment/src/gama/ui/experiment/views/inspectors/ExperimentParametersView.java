/*******************************************************************************************************
 *
 * ExperimentParametersView.java, in gama.ui.experiment, is part of the source code of the GAMA modeling and simulation
 * platform (v.2025-03).
 *
 * (c) 2007-2026 UMI 209 UMMISCO IRD/SU & Partners (IRIT, MIAT, ESPACE-DEV, CTU)
 *
 * Visit https://github.com/gama-platform/gama for license information and contacts.
 *
 ********************************************************************************************************/
package gama.ui.experiment.views.inspectors;

import java.io.ByteArrayInputStream;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Collection;
import java.util.Collections;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

import org.apache.commons.lang3.StringUtils;
import org.eclipse.core.resources.IFile;
import org.eclipse.core.resources.IResource;
import org.eclipse.core.runtime.CoreException;
import org.eclipse.core.runtime.IProgressMonitor;
import org.eclipse.core.runtime.IStatus;
import org.eclipse.core.runtime.Path;
import org.eclipse.core.runtime.Status;
import org.eclipse.jface.dialogs.InputDialog;
import org.eclipse.jface.dialogs.MessageDialog;
import org.eclipse.jface.window.Window;
import org.eclipse.swt.SWT;
import org.eclipse.swt.layout.GridLayout;
import org.eclipse.swt.widgets.Composite;

import gama.api.GAMA;
import gama.api.gaml.symbols.IParameter;
import gama.api.kernel.simulation.IExperimentAgent;
import gama.api.kernel.simulation.ISimulationAgent;
import gama.api.kernel.simulation.ITopLevelAgent;
import gama.api.runtime.scope.IScope;
import gama.api.ui.IGamaView;
import gama.api.ui.IGui;
import gama.api.utils.files.FileUtils;
import gama.api.utils.interfaces.IGamlable;
import gama.api.utils.prefs.GamaPreferences;
import gama.core.outputs.MonitorOutput;
import gama.dev.COUNTER;
import gama.dev.DEBUG;
import gama.ui.shared.controls.ParameterExpandItem;
import gama.ui.shared.interfaces.IParameterEditor;
import gama.ui.shared.menus.GamaMenu;
import gama.ui.shared.parameters.EditorsGroup;
import gama.ui.shared.parameters.EditorsList;
import gama.ui.shared.parameters.ExperimentsParametersList;
import gama.ui.shared.parameters.MonitorDisplayer;
import gama.ui.shared.resources.GamaColors;
import gama.ui.shared.resources.GamaColors.GamaUIColor;
import gama.ui.shared.resources.GamaIcon;
import gama.ui.shared.resources.IGamaIcons;
import gama.ui.shared.utils.WorkbenchHelper;
import gama.ui.shared.views.toolbar.GamaCommand;
import gama.ui.shared.views.toolbar.GamaToolbar2;
import gama.ui.shared.views.toolbar.GamaToolbarSimple;

/**
 * The Class ExperimentParametersView.
 */
public class ExperimentParametersView extends AttributesEditorsView<String> implements IGamaView.Parameters {

	static {
		DEBUG.OFF();
	}

	/**
	 * Instantiates a new experiment parameters view.
	 *
	 * @author Alexis Drogoul (alexis.drogoul@ird.fr)
	 * @date 14 août 2023
	 */
	public ExperimentParametersView() {
		GAMA.registerTopLevelAgentChangeListener(this);
	}

	/** The Constant MONITOR_CATEGORY. */
	private static final String MONITOR_SECTION_NAME = "Monitors";

	/** The Constant ID. */
	public static final String ID = IGui.PARAMETER_VIEW_ID;

	/** The Constant REVERT. */
	public final static int REVERT = 0;

	/**
	 * 'agent' represents the "real" listening agent, which can be an experiment or a simulation
	 */
	ITopLevelAgent agent;

	/** The monitor section. */
	ParameterExpandItem monitorSection;

	@Override
	public void ownCreatePartControl(final Composite view) {
		final Composite intermediate = new Composite(view, SWT.NONE);
		final GridLayout parentLayout = new GridLayout(1, false);
		parentLayout.marginWidth = 0;
		parentLayout.marginHeight = 0;
		parentLayout.verticalSpacing = 5;
		intermediate.setLayout(parentLayout);
		setParentComposite(intermediate);
	}

	/**
	 * Gets the editors list.
	 *
	 * @return the editors list
	 */
	ExperimentsParametersList getEditorsList() { return (ExperimentsParametersList) editors; }

	@Override
	public List<String> getItems() {
		if (!(editors instanceof ExperimentsParametersList eds)) return Collections.EMPTY_LIST;
		return eds.getItems();
	}

	/**
	 * Display items.
	 */
	@Override
	public void displayItems() {
		WorkbenchHelper.run(() -> {
			super.displayItems();
			displayMonitors();
		});
		updateToolbar();
	}

	private void displayMonitors() {
		createMonitorSectionIfNeeded(getEditorsList().getItems().contains(MONITOR_SECTION_NAME));
		final Map<MonitorOutput, MonitorDisplayer> monitors = getEditorsList().getMonitors();
		monitors.forEach((mo, md) -> {
			md.createControls((EditorsGroup) monitorSection.getControl());
			md.setCloser(() -> deleteMonitor(md));
		});
		if (monitorSection != null && !monitors.isEmpty()) {
			monitorSection.setHeight(monitorSection.getControl().computeSize(SWT.DEFAULT, SWT.DEFAULT, true).y);
		}
	}

	private void refreshMonitors() {
		if (getEditorsList() == null || !getEditorsList().setMonitors(agent)) return;
		if (monitorSection != null && !monitorSection.isDisposed()) { monitorSection.dispose(); }
		monitorSection = null;
		displayMonitors();
		getParentComposite().requestLayout();
	}

	@Override
	public void reset() {
		WorkbenchHelper.run(() -> {
			if (getEditorsList() != null) { getEditorsList().disposeMonitors(); }
			super.reset();
			monitorSection = null;
		});
	}

	/**
	 * Update toolbar.
	 *
	 * @author Alexis Drogoul (alexis.drogoul@ird.fr)
	 * @date 13 août 2023
	 */
	private void updateToolbar() {
		ITopLevelAgent a = GAMA.getCurrentTopLevelAgent();
		if (a != null) {
			WorkbenchHelper.asyncRun(() -> {
				if (toolbar != null && !toolbar.isDisposed()) {
					toolbar.status(GamaIcon.ofColor(a.getColor()).getCode(),
							"Parameters for " + a.getFamilyName() + " " + a.getName());
				}
			});
		} else {
			WorkbenchHelper.asyncRun(
					() -> { if (toolbar != null && !toolbar.isDisposed()) { toolbar.wipe(SWT.LEFT, true); } });
		}
	}

	/**
	 * Delete monitor section if empty.
	 */
	private void deleteMonitorSectionIfEmpty() {
		if (monitorSection == null || getEditorsList().hasMonitors()
				|| getEditorsList().getItems().contains(MONITOR_SECTION_NAME))
			return;
		monitorSection.dispose();
		monitorSection = null;
	}

	/**
	 * Creates the monitor section if needed.
	 *
	 * @param aMonitorIsAboutToBeCreated
	 *            the a monitor is about to be created
	 */
	private void createMonitorSectionIfNeeded(final boolean aMonitorIsAboutToBeCreated) {
		if (monitorSection != null && monitorSection.isDisposed()) { monitorSection = null; }
		if (monitorSection != null || !GamaPreferences.Runtime.CORE_MONITOR_PARAMETERS.getValue()
				|| !aMonitorIsAboutToBeCreated && !getEditorsList().hasMonitors())
			return;
		final EditorsGroup compo = (EditorsGroup) createItemContentsFor(MONITOR_SECTION_NAME);
		Composite parent = getParentComposite();
		boolean isExpanded = editors.getItemExpanded(MONITOR_SECTION_NAME);
		GamaUIColor color = GamaColors.get(editors.getItemDisplayColor(MONITOR_SECTION_NAME));

		monitorSection =
				createItem(parent, MONITOR_SECTION_NAME, MONITOR_SECTION_NAME, compo, getViewer(), isExpanded, color);
	}

	/**
	 * Creates the new monitor.
	 */
	public void createNewMonitor() {
		if (getEditorsList() == null) {
			DEBUG.OUT("Cannot create monitor: no editors list (no experiment loaded?)");
			return;
		}
		createMonitorSectionIfNeeded(true);
		IScope scope = GAMA.getRuntimeScope();
		MonitorOutput m = new MonitorOutput(scope, "Monitor " + COUNTER.GET_UNIQUE(), null);
		MonitorDisplayer md = getEditorsList().addMonitor(GAMA.getCurrentTopLevelAgent().getScope(), m);
		md.createControls((EditorsGroup) monitorSection.getControl());
		monitorSection.setHeight(monitorSection.getControl().computeSize(SWT.DEFAULT, SWT.DEFAULT, true).y);
		md.setCloser(() -> deleteMonitor(md));
		getParentComposite().requestLayout();
	}

	/**
	 * Delete monitor.
	 *
	 * @param md
	 *            the md
	 */
	private void deleteMonitor(final MonitorDisplayer md) {
		MonitorOutput mo = md.getStatement();
		mo.close();
		getEditorsList().removeMonitor(mo);
		md.dispose();
		monitorSection.setHeight(monitorSection.getControl().computeSize(SWT.DEFAULT, SWT.DEFAULT, true).y);
		deleteMonitorSectionIfEmpty();
	}

	@SuppressWarnings ("unchecked")
	@Override
	protected Composite createItemContentsFor(final String cat) {
		final Map<String, IParameterEditor<?>> parameters = editors.getSections().get(cat);
		createViewer(getParentComposite());
		final EditorsGroup compo = new EditorsGroup(getViewer());
		if (parameters != null) {
			final List<IParameterEditor> list = new ArrayList<>(parameters.values());
			Collections.sort(list);
			for (final IParameterEditor<?> gpParam : list) {
				gpParam.createControls(compo);
				if (!editors.isEnabled(gpParam)) { gpParam.setActive(false); }
			}
		}

		return compo;
	}

	/**
	 * Sets the listening agent.
	 *
	 * @author Alexis Drogoul (alexis.drogoul@ird.fr)
	 * @param experiment
	 *            the experiment
	 * @param previous
	 *            the previous
	 * @param current
	 *            the current
	 * @date 14 août 2023
	 */
	@Override
	public void topLevelAgentChanged(final ITopLevelAgent newTopLevelAgent) {
		WorkbenchHelper.run(() -> updateTopLevelAgent(newTopLevelAgent));
	}

	private void updateTopLevelAgent(final ITopLevelAgent newTopLevelAgent) {
		if (newTopLevelAgent == null || newTopLevelAgent.isPlatform()) {
			agent = null;
			reset();
			updateToolbar();
			return;
		}

		if (newTopLevelAgent.isSimulation()) {
			ISimulationAgent newSimulation = (ISimulationAgent) newTopLevelAgent;
			if (agent == null || agent.isPlatform() || !agent.getExperiment().getSpecies().isBatch()) {
				// Platform ==> Simulation
				reset();
				agent = newSimulation;
				editors = new ExperimentsParametersList(newSimulation);
				getEditorsList().setItemValues(newSimulation.getExternalInits());
				DEBUG.OUT("Displaying simulation items");
				displayItems();
				return;
			}
			if (agent.isSimulation()) {
				// Simulation ==> Simulation
				saveParameterValuesForCurrentAgent();
				agent = newSimulation;
				getEditorsList().setItemValues(newSimulation.getExternalInits());
				refreshMonitors();
				getEditorsList().updateItemValues(false, false);
				updateToolbar();
				return;
			}
			if (agent.isExperiment()) {
				// Experiment ==> Simulation
				agent = newSimulation;
				refreshMonitors();
				getEditorsList().updateItemValues(false, false);
				updateToolbar();
				return;
			}
		}

		if (newTopLevelAgent.isExperiment()) {
			IExperimentAgent newExperiment = (IExperimentAgent) newTopLevelAgent;
			if (agent == newExperiment || !newExperiment.hasParametersOrUserCommands()) return;
			if (agent != null && agent.isSimulation()) {
				// Simulation ==> Experiment
				saveParameterValuesForCurrentAgent();
				agent = newExperiment;
				refreshMonitors();
				getEditorsList().updateItemValues(false, false);
				updateToolbar();
				return;
			}
			// Platform/Experiment ==> Experiment
			agent = newExperiment;
			reset();
			editors = new ExperimentsParametersList(newExperiment);
			final String expInfo = "Model " + newExperiment.getModel().getDescription().getTitle() + " / "
					+ StringUtils.capitalize(newExperiment.getSpecies().getDescription().getTitle());
			this.setPartName(expInfo);
			DEBUG.OUT("Displaying experiment items");
			displayItems();
		}

	}

	/**
	 * Save parameter values for current simulation.
	 *
	 * @author Alexis Drogoul (alexis.drogoul@ird.fr)
	 * @date 12 août 2023
	 */
	private void saveParameterValuesForCurrentAgent() {
		if (!(agent instanceof ISimulationAgent sim)) return;
		sim.setExternalInits(getEditorsList().getItemValues());
		// DEBUG.OUT("Saving " + sim.getName() + " " + sim.getExternalInits());
	}

	private record PresetParameter(String name, boolean experimentOwned, String value) {}

	private void saveAsExperimentPreset() {
		if (agent == null || agent.isPlatform() || agent.getExperiment() == null || getEditorsList() == null) return;
		final IExperimentAgent experiment = agent.getExperiment();
		final IFile sourceFile = getModelFile(experiment);
		if (sourceFile == null) {
			MessageDialog.openError(getParentComposite().getShell(), "Save Parameter Preset",
					"The model file is not available in the workspace. Open a writable workspace copy before saving a preset.");
			return;
		}

		final List<PresetParameter> parameters;
		try {
			parameters = collectPresetParameters();
		} catch (final IllegalArgumentException error) {
			MessageDialog.openError(getParentComposite().getShell(), "Save Parameter Preset", error.getMessage());
			return;
		}
		if (parameters.isEmpty()) {
			MessageDialog.openInformation(getParentComposite().getShell(), "Save Parameter Preset",
					"There are no editable parameters to save.");
			return;
		}

		final String parentName = experiment.getSpecies().getName();
		final Set<String> existingExperiments =
				new HashSet<>(experiment.getModel().getDescription().getExperimentNames());
		final String defaultName = defaultPresetName(parentName, existingExperiments);
		final InputDialog dialog = new InputDialog(getParentComposite().getShell(), "Save Parameter Preset",
				"Name the new standalone experiment:", defaultName, name -> {
					final String candidate = name == null ? "" : name.trim();
					if (candidate.isEmpty()) return "Enter an experiment name.";
					if (existingExperiments.contains(candidate)) return "An experiment with this name already exists.";
					final IFile presetFile = sourceFile.getParent().getFile(new Path(presetFileName(candidate)));
					if (presetFile.exists()) return "A file with this preset name already exists.";
					return null;
				});
		if (dialog.open() != Window.OK) return;

		final String presetName = dialog.getValue().trim();
		final IFile presetFile = sourceFile.getParent().getFile(new Path(presetFileName(presetName)));
		final String contents = presetSource(sourceFile, parentName, presetName, parameters);
		try {
			presetFile.create(new ByteArrayInputStream(contents.getBytes(StandardCharsets.UTF_8)), IResource.NONE, null);
			GAMA.getGui().getModelsManager().editModel(presetFile);
			MessageDialog.openInformation(getParentComposite().getShell(), "Parameter Preset Created",
					"Created " + presetFile.getName() + " beside the source model. The new experiment inherits "
							+ parentName + " and is ready to review in the editor.");
		} catch (final CoreException error) {
			MessageDialog.openError(getParentComposite().getShell(), "Save Parameter Preset",
					"Could not create " + presetFile.getFullPath() + ":\n" + error.getMessage());
		}
	}

	private static IFile getModelFile(final IExperimentAgent experiment) {
		final var model = experiment.getModel();
		if (model == null || model.getURI() == null) return null;
		IFile file = FileUtils.getWorkspaceFile(model.getURI());
		if (file == null && model.getURI().isFile()) {
			file = GAMA.getWorkspaceManager().getRoot().getFileForLocation(new Path(model.getURI().toFileString()));
		}
		return file != null && file.exists() ? file : null;
	}

	private List<PresetParameter> collectPresetParameters() {
		final Map<String, PresetParameter> result = new HashMap<>();
		for (final Map<String, IParameterEditor<?>> section : getEditorsList().getSections().values()) {
			for (final IParameterEditor<?> editor : section.values()) {
				final IParameter parameter = editor.getParam();
				if (parameter == null || editor.isDisposed() || !parameter.isEditable(agent.getScope())) continue;
				final Object value = editor.getCurrentValue();
				if (!isGamlValue(value)) {
					throw new IllegalArgumentException("The value of parameter '" + parameter.getName()
							+ "' cannot be saved as a GAML literal.");
				}
				final String key = (parameter.isDefinedInExperiment() ? "experiment:" : "simulation:")
						+ parameter.getName();
				result.put(key, new PresetParameter(parameter.getName(), parameter.isDefinedInExperiment(),
						gama.api.utils.StringUtils.toGaml(value, false)));
			}
		}
		final List<PresetParameter> parameters = new ArrayList<>(result.values());
		parameters.sort(Comparator.comparing(PresetParameter::experimentOwned).thenComparing(PresetParameter::name));
		return parameters;
	}

	private static boolean isGamlValue(final Object value) {
		return value == null || value instanceof IGamlable || value instanceof String || value instanceof Number
				|| value instanceof Boolean || value instanceof Collection<?> || value instanceof Map<?, ?>;
	}

	private static String defaultPresetName(final String parentName, final Set<String> existingExperiments) {
		final String base = parentName + " parameters";
		if (!existingExperiments.contains(base)) return base;
		for (int index = 2;; index++) {
			final String candidate = base + " " + index;
			if (!existingExperiments.contains(candidate)) return candidate;
		}
	}

	private static String presetFileName(final String name) {
		final String fileName = name.trim().replaceAll("[^A-Za-z0-9_-]+", "_").replaceAll("_+", "_");
		return "Parameter preset - " + (fileName.isEmpty() ? "default" : fileName) + ".gaml";
	}

	private static String presetSource(final IFile sourceFile, final String parentName, final String presetName,
			final List<PresetParameter> parameters) {
		final String modelName = "parameter_preset_"
				+ presetName.trim().replaceAll("[^A-Za-z0-9_]+", "_").replaceAll("_+", "_");
		final StringBuilder source = new StringBuilder("model ").append(modelName).append("\n\nimport ")
				.append(gama.api.utils.StringUtils.toGaml(sourceFile.getName(), false)).append("\n\nexperiment ")
				.append(gama.api.utils.StringUtils.toGaml(presetName, false)).append(" mode: gui parent: ")
				.append(gama.api.utils.StringUtils.toGaml(parentName, false)).append(" {\n");
		for (final PresetParameter parameter : parameters) {
			source.append("\tparameter var: ").append(parameter.name());
			if (parameter.experimentOwned()) { source.append(" of: experiment"); }
			source.append(" init: ").append(parameter.value()).append(";\n");
		}
		return source.append("}\n").toString();
	}

	@Override
	public void createToolItems(final GamaToolbar2 tb) {
		super.createToolItems(tb);
		if (GAMA.getExperiment() == null || GAMA.getExperiment().isBatch()) return;
		GamaToolbarSimple tbs = toolbar.getToolbar(SWT.RIGHT);
		tbs.button(IGamaIcons.PARAMETER_PRESET, "Save parameter preset",
				"Create a standalone experiment inheriting the current one with these parameter values",
				e -> saveAsExperimentPreset());
		tbs.button("editor/local.menu", "More...", "More options", e -> {

			final GamaMenu menu = new GamaMenu() {

				@Override
				protected void fillMenu() {
					GamaCommand.build(IGamaIcons.ACTION_REVERT, "Revert parameter values",
							"Revert parameters to their initial values", e -> {
								final EditorsList<?> eds = editors;
								if (eds != null) { eds.revertToDefaultValue(); }
							}).toItem(mainMenu);

					if (GamaPreferences.Runtime.CORE_MONITOR_PARAMETERS.getValue()) {
						GamaMenu.separate(mainMenu);
						GamaCommand.build(IGamaIcons.MENU_ADD_MONITOR, "Add new monitor", "Add new monitor",
								e -> createNewMonitor()).toItem(mainMenu);
					}
				}

			};
			menu.open(tbs, e, tbs.getSize().y, 0);
		});

	}

	@Override
	public boolean addItem(final String object) {
		if (GamaPreferences.Runtime.CORE_MONITOR_PARAMETERS.getValue()
				&& ExperimentParametersView.MONITOR_SECTION_NAME.equals(object)) {
			createMonitorSectionIfNeeded(true);
			return true;
		}
		createItem(getParentComposite(), object, editors.getItemExpanded(object),
				GamaColors.get(editors.getItemDisplayColor(object)));
		return true;
	}

	@Override
	protected ViewUpdateUIJob createUpdateJob() {
		ExperimentsParametersList editorsList = getEditorsList();
		if (editorsList != null && GamaPreferences.Runtime.CORE_MONITOR_PARAMETERS.getValue())
			return new ViewUpdateUIJob() {

				@Override
				protected UpdatePriority jobPriority() {
					return UpdatePriority.LOW;
				}

				@Override
				public IStatus runInUIThread(final IProgressMonitor monitor) {
					if (!isOpen) return Status.CANCEL_STATUS;
					refreshMonitors();
					if (getViewer() != null && !getViewer().isDisposed()) {
						getEditorsList().updateMonitors(GAMA.isSynchronized());
					}
					return Status.OK_STATUS;
				}
			};

		return null;
	}

	@Override
	protected boolean needsOutput() {
		return false;
	}

	@Override
	public void dispose() {
		GAMA.removeTopLevelAgentChangeListener(this);
		super.dispose();
	}

}
