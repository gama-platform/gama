/*******************************************************************************************************
 *
 * SimulationPerspective.java, in gama.ui.experiment, is part of the source code of the GAMA modeling and simulation
 * platform (v.2025-03).
 *
 * (c) 2007-2025 UMI 209 UMMISCO IRD/SU & Partners (IRIT, MIAT, ESPACE-DEV, CTU)
 *
 * Visit https://github.com/gama-platform/gama for license information and contacts.
 *
 ********************************************************************************************************/
package gama.ui.experiment.perspective;

import org.eclipse.ui.IFolderLayout;
import org.eclipse.ui.IPageLayout;
import org.eclipse.ui.IPerspectiveFactory;
import org.eclipse.ui.IPlaceholderFolderLayout;

import gama.api.ui.IGui;
import gama.dev.FLAGS;
import gama.ui.application.workbench.PerspectiveHelper;

/**
 * The Class SimulationPerspective.
 */
public class SimulationPerspective implements IPerspectiveFactory {
	// possible layout perspective: horizontal (vertical ( #parameters::7000, #consoles:: 3000) :: 3000,horizontal(
	// #displays::7000, vertical(#inspectors::5000, #monitors::5000)::3000)::7000 )
	// displays:

	@Override
	public void createInitialLayout(final IPageLayout layout) {

		layout.setFixed(false);
		layout.setEditorAreaVisible(false);
		final String editor = layout.getEditorArea();

		final IFolderLayout navigAndParam = layout.createFolder("navigAndParam", IPageLayout.LEFT, 0.3f, editor);
		navigAndParam.addView(IGui.PARAMETER_VIEW_ID);

		if (!FLAGS.EXPORTED_RUNNER)
			navigAndParam.addView(IGui.NAVIGATOR_VIEW_ID);
		
		navigAndParam.addPlaceholder(IGui.ERROR_VIEW_ID);
		navigAndParam.addPlaceholder(IGui.TEST_VIEW_ID);

		final IFolderLayout consoleFolder = layout.createFolder("consoles", IPageLayout.BOTTOM, 0.70f, "navigAndParam");

		consoleFolder.addView(IGui.CONSOLE_VIEW_ID);
		consoleFolder.addView(IGui.INTERACTIVE_CONSOLE_VIEW_ID);
		if (FLAGS.EXPORTED_RUNNER || !PerspectiveHelper.showServerConsoleInSimulation()) {
			consoleFolder.addPlaceholder(IGui.SERVER_CONSOLE_VIEW_ID);
		} else {
			consoleFolder.addView(IGui.SERVER_CONSOLE_VIEW_ID);
		}

		final IPlaceholderFolderLayout displays =
				layout.createPlaceholderFolder("displays", IPageLayout.TOP, 0.7f, editor);
		displays.addPlaceholder(IGui.LAYER_VIEW_ID + ":*");
		displays.addPlaceholder(IGui.GL_LAYER_VIEW_ID + ":*");
		displays.addPlaceholder(IGui.GL_LAYER_VIEW_ID2 + ":*");
		displays.addPlaceholder(IGui.GL_LAYER_VIEW_ID3 + ":*");

		final IPlaceholderFolderLayout inspect =
				layout.createPlaceholderFolder("inspect", IPageLayout.RIGHT, 0.6f, "displays");
		inspect.addPlaceholder(IGui.AGENT_VIEW_ID);
		inspect.addPlaceholder(IGui.TABLE_VIEW_ID + ":*");

		final IPlaceholderFolderLayout monitor =
				layout.createPlaceholderFolder("monitor", IPageLayout.BOTTOM, 0.50f, "inspect");
		monitor.addPlaceholder(IGui.MONITOR_VIEW_ID);

		// Simulation perspectives are cloned with dynamic ids, so perspectiveExtensions targeting the base id do not
		// apply: shortcuts listed in "Show View..." must be declared here.
		layout.addShowViewShortcut(IGui.CONSOLE_VIEW_ID);
		layout.addShowViewShortcut(IGui.INTERACTIVE_CONSOLE_VIEW_ID);
		layout.addShowViewShortcut(IGui.SERVER_CONSOLE_VIEW_ID);

	}

}
