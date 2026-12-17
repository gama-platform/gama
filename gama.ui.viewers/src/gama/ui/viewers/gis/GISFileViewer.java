/*******************************************************************************************************
 *
 * GISFileViewer.java, in gama.ui.viewers, is part of the source code of the GAMA modeling and simulation platform
 * (v.2025-03).
 *
 * (c) 2007-2026 UMI 209 UMMISCO IRD/SU & Partners (IRIT, MIAT, ESPACE-DEV, CTU)
 *
 * Visit https://github.com/gama-platform/gama for license information and contacts.
 *
 ********************************************************************************************************/
package gama.ui.viewers.gis;

import java.io.File;
import java.io.FileWriter;
import java.io.IOException;
import java.util.List;

import org.eclipse.core.resources.IFile;
import org.eclipse.core.runtime.IProgressMonitor;
import org.eclipse.swt.SWT;
import org.eclipse.swt.widgets.Composite;
import org.eclipse.swt.widgets.Control;
import org.eclipse.ui.part.EditorPart;
import org.geotools.api.data.SimpleFeatureSource;
import org.geotools.api.feature.simple.SimpleFeature;
import org.geotools.api.style.Style;
import org.geotools.geometry.jts.ReferencedEnvelope;
import org.geotools.map.Layer;
import org.geotools.map.MapContent;
import org.geotools.renderer.lite.StreamingRenderer;

import gama.api.GAMA;
import gama.api.runtime.scope.IScope;
import gama.api.types.geometry.IShape;
import gama.api.utils.StringUtils;
import gama.ui.shared.menus.GamaMenu;
import gama.ui.shared.resources.GamaColors;
import gama.ui.shared.resources.IGamaIcons;
import gama.ui.shared.views.toolbar.BackgroundChooser;
import gama.ui.shared.views.toolbar.GamaCommand;
import gama.ui.shared.views.toolbar.GamaToolbar2;
import gama.ui.shared.views.toolbar.GamaToolbarFactory;
import gama.ui.shared.views.toolbar.GamaToolbarSimple;
import gama.ui.shared.views.toolbar.IToolbarDecoratedView;

/**
 * The Class GISFileViewer.
 */
public abstract class GISFileViewer extends EditorPart implements IToolbarDecoratedView.Zoomable,
		IToolbarDecoratedView.CSVExportable, IToolbarDecoratedView.Colorizable {

	/** The pane. */
	SwtMapPane pane;

	/** The content. */
	MapContent content;

	/** The toolbar. */
	GamaToolbar2 toolbar;

	/** The file. */
	IFile file;

	/** The feature source. */
	SimpleFeatureSource featureSource;

	/** The no CRS. */
	boolean noCRS = false;

	/** The style. */
	Style style;

	/** The layer. */
	Layer layer;

	/** The path str. */
	String pathStr;

	/** Variable used to specify if the zoom/drag of the view is locked. */
	boolean locked = false;

	@Override
	public void doSave(final IProgressMonitor monitor) {}

	@Override
	public void doSaveAs() {}

	@Override
	public boolean isDirty() { return false; }

	@Override
	public boolean isSaveAsAllowed() { return false; }

	@Override
	public void createPartControl(final Composite composite) {
		final Composite parent = GamaToolbarFactory.createToolbars(this, composite);
		displayInfoString();
		pane = new SwtMapPane(parent, SWT.NO_BACKGROUND, new StreamingRenderer(), content);
		pane.setBackground(GamaColors.system(SWT.COLOR_WHITE));
		pane.redraw();
	}

	/**
	 * Display info string.
	 */
	protected abstract void displayInfoString();

	@Override
	public void setFocus() {
		pane.setFocus();
	}

	@Override
	public void dispose() {
		super.dispose();
		if (content != null) {
			content.dispose();
			content = null;
		}
	}

	@Override
	public void zoomIn() {
		if (!locked) {
			final ReferencedEnvelope env = pane.getDisplayArea();
			env.expandBy(-env.getWidth() / 10, -env.getHeight() / 10);
			pane.setDisplayArea(env);
		}
	}

	@Override
	public void zoomOut() {
		if (!locked) {
			final ReferencedEnvelope env = pane.getDisplayArea();
			env.expandBy(env.getWidth() / 10, env.getHeight() / 10);
			pane.setDisplayArea(env);
		}
	}

	@Override
	public void zoomFit() {
		pane.reset();
	}

	@Override
	public void toggleLock() {
		locked = !locked;
		pane.toggleLock();
	}

	@Override
	public boolean isCameraLocked() { return locked; }

	@Override
	public boolean isCameraDynamic() { return false; }

	/**
	 * Gets the map composite.
	 *
	 * @return the map composite
	 */
	public Control getMapComposite() { return pane; }

	@Override
	public Control[] getZoomableControls() { return new Control[] { pane }; }

	/**
	 * Method createToolItem()
	 *
	 * @see gama.ui.shared.views.toolbar.IToolbarDecoratedView#createToolItem(int,
	 *      gama.ui.shared.views.toolbar.GamaToolbar2)
	 */
	@Override
	public void createToolItems(final GamaToolbar2 tb) {
		this.toolbar = tb;
		GamaToolbarSimple tbs = toolbar.getToolbar(SWT.RIGHT);
		tbs.button("editor/local.menu", "More...", "More options", e -> {

			final GamaMenu menu = new GamaMenu() {

				@Override
				protected void fillMenu() {
					GamaCommand.build(IGamaIcons.DISPLAY_TOOLBAR_CSVEXPORT, "Export as CSV...", "CSV Export",
							e -> saveAsCSV()).toItem(mainMenu);
					GamaMenu.separate(mainMenu);
					BackgroundChooser.install(GISFileViewer.this, mainMenu);
				}

			};
			menu.open(tbs, e, tbs.getSize().y, 0);
		});

	}

	/**
	 * Method zoomWhenScrolling()
	 *
	 * @see gama.ui.shared.views.toolbar.IToolbarDecoratedView.Zoomable#zoomWhenScrolling()
	 */
	@Override
	public boolean zoomWhenScrolling() {
		return true;
	}

	/**
	 * Save as CSV.
	 *
	 * @param attributes
	 *            the attributes
	 * @param geoms
	 *            the geoms
	 * @param name
	 *            the name
	 */
	public void saveAsCSV(final List<String> attributes, final List<IShape> geoms, final String name) {
		StringBuilder path = new StringBuilder();
		final String[] decomp = pathStr.split("\\.");
		for (int i = 0; i < decomp.length - 1; i++) { path.append(decomp[i]).append(i < decomp.length - 2 ? "." : ""); }
		if (name != null) {
			path.append(name).append(".");
		} else {
			path.append(".");
		}
		path.append("csv");
		final File fcsv = new File(path.toString());
		try (FileWriter fw = new FileWriter(fcsv, false)) {
			fw.write("id");
			for (final String att : attributes) { fw.write(";" + att); }
			fw.write(StringUtils.LN);
			if (geoms != null) {
				// Geometries read from a file are plain shapes: any scope gives the same attribute access
				final IScope scope = GAMA.getRuntimeScope();
				int cpt = 0;
				for (final IShape obj : geoms) {
					fw.write(cpt + "");
					cpt++;
					for (final String v : attributes) {
						final String val = obj.hasAttribute(scope, v) ? obj.getAttribute(scope, v).toString().replace(';', ',') : "-";
						fw.write(";" + val);
					}
					fw.write(StringUtils.LN);
				}
			} else {
				for (final Object obj : layer.getFeatureSource().getFeatures().toArray()) {
					final SimpleFeature feature = (SimpleFeature) obj;
					fw.write(feature.getID());
					for (final String v : attributes) {
						fw.write(";" + feature.getAttribute(v).toString().replace(';', ','));
					}
					fw.write(StringUtils.LN);
				}
			}

		} catch (final IOException e) {
			e.printStackTrace();
		}
	}

}
