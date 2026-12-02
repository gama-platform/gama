/*******************************************************************************************************
 *
 * LayeredDisplayView.java, in gama.ui.experiment, is part of the source code of the GAMA modeling and simulation
 * platform (v.2025-03).
 *
 * (c) 2007-2026 UMI 209 UMMISCO IRD/SU & Partners (IRIT, MIAT, ESPACE-DEV, CTU)
 *
 * Visit https://github.com/gama-platform/gama for license information and contacts.
 *
 ********************************************************************************************************/
package gama.ui.experiment.views.displays;

import java.awt.EventQueue;

import org.eclipse.core.runtime.jobs.Job;
import org.eclipse.swt.SWT;
import org.eclipse.swt.events.ControlEvent;
import org.eclipse.swt.events.ControlListener;
import org.eclipse.swt.events.DisposeEvent;
import org.eclipse.swt.graphics.Point;
import org.eclipse.swt.graphics.Rectangle;
import org.eclipse.swt.layout.GridData;
import org.eclipse.swt.layout.GridLayout;
import org.eclipse.swt.widgets.Composite;
import org.eclipse.swt.widgets.Control;
import org.eclipse.swt.widgets.Layout;
import org.eclipse.swt.widgets.Monitor;
import org.eclipse.ui.IViewSite;
import org.eclipse.ui.PartInitException;

import gama.api.GAMA;
import gama.api.kernel.simulation.ITopLevelAgent;
import gama.api.runtime.GeneralSynchronizer;
import gama.api.runtime.scope.IScope;
import gama.api.types.geometry.IPoint;
import gama.api.ui.IGamaView;
import gama.api.ui.IOutput;
import gama.api.ui.IStatusMessage;
import gama.api.ui.displays.IDisplaySurface;
import gama.api.ui.layers.ILayerManager;
import gama.api.utils.interfaces.IDisposable;
import gama.api.utils.prefs.GamaPreferences;
import gama.core.outputs.LayeredDisplayOutput;
import gama.dev.DEBUG;
import gama.ui.shared.resources.GamaIcon;
import gama.ui.shared.utils.ViewsHelper;
import gama.ui.shared.utils.WorkbenchHelper;
import gama.ui.shared.views.GamaViewPart;
import gama.ui.shared.views.toolbar.GamaToolbar2;
import gama.ui.shared.views.toolbar.IToolbarDecoratedView;

/**
 * The Class LayeredDisplayView.
 */
public abstract class LayeredDisplayView extends GamaViewPart
		implements IToolbarDecoratedView.Pausable, IToolbarDecoratedView.Zoomable, IGamaView.Display {

	static {
		DEBUG.OFF();
	}

	/** The is hi DPI. */
	volatile boolean isHiDPI;

	/** The shell listener. */
	ControlListener shellListener;

	/** The real index. */
	protected int realIndex = -1;

	/** The surface composite. */
	public Composite surfaceComposite;

	/** The decorator. */
	public LayeredDisplayDecorator decorator;

	/** The disposed. */
	public volatile boolean disposed = false;

	/** The closing. */
	private volatile boolean closing = false;

	/** The central panel. */
	protected CentralPanel centralPanel;

	/**
	 * The display semaphore. Acquired when the view is updating, supposed to be released when the actual surface has
	 * been rendered
	 */
	protected GeneralSynchronizer syncSemaphore = GeneralSynchronizer.withInitialAndMaxPermits(0, 1);

	@Override
	public void setIndex(final int index) { realIndex = index; }

	@Override
	public int getIndex() { return realIndex; }

	/**
	 * Instantiates a new layered display view.
	 */
	public LayeredDisplayView() {

	}

	/**
	 * Gets the sash.
	 *
	 * @return the sash
	 */
	public Composite getCentralPanel() { return centralPanel; }

	@Override
	public boolean containsPoint(final int x, final int y) {
		if (super.containsPoint(x, y)) return true;
		final Point o = getSurfaceComposite().toDisplay(0, 0);
		final Point s = getSurfaceComposite().getSize();
		Rectangle r = new Rectangle(o.x, o.y, s.x, s.y);
		// DEBUG.OUT("Looking in surfaceComposite rectangle " + r);

		return r.contains(x, y);
	}

	@Override
	public void init(final IViewSite site) throws PartInitException {
		super.init(site);
		decorator = new LayeredDisplayDecorator(this);
		if (getOutput() != null) {
			getOutput().getData().addListener(decorator);
			setPartName(getOutput().getTitle());
		}
		shellListener = new ControlListener() {

			@Override
			public void controlResized(final ControlEvent e) {
				computeHiDPI();
			}

			@Override
			public void controlMoved(final ControlEvent e) {
				computeHiDPI();
			}
		};
		site.getShell().addControlListener(shellListener);
	}

	@Override
	public void addOutput(final IOutput out) {

		if (out == getOutput()) return; // Check if it is ok in terms of relaunch
		// DEBUG.OUT("Adding Output " + out.getName());
		super.addOutput(out);
		if (out instanceof LayeredDisplayOutput) {
			final IScope scope = out.getScope();
			if (scope != null && scope.getSimulation() != null) {
				final ITopLevelAgent root = scope.getRoot();
				this.setTitleImage(GamaIcon.ofColor(root.getColor()).image());
			}
		}

	}

	/**
	 * Checks if is open GL.
	 *
	 * @return true, if is open GL
	 */
	public boolean isOpenGL() { return false; }

	/**
	 * Gets the display manager.
	 *
	 * @return the display manager
	 */
	public ILayerManager getDisplayManager() { return getDisplaySurface().getManager(); }

	/**
	 * Gets the surface composite.
	 *
	 * @return the surface composite
	 */
	public Composite getSurfaceComposite() { return surfaceComposite; }

	/**
	 * The Class CentralPanel.
	 */

	public class CentralPanel extends Composite implements InnerComponent {

		/**
		 * Instantiates a new central panel.
		 *
		 * @param parent
		 *            the parent
		 * @param style
		 *            the style
		 */
		public CentralPanel(final Composite c) {
			super(c, GamaPreferences.Displays.CORE_DISPLAY_BORDER.getValue() ? SWT.BORDER : SWT.NONE);
			setLayout(emptyLayout());
			setLayoutData(fullData());
			setParentComposite(this);
		}

		/**
		 * Gets the view.
		 *
		 * @return the view
		 */
		@Override
		public LayeredDisplayView getView() { return LayeredDisplayView.this; }

	}

	@Override
	public void ownCreatePartControl(final Composite c) {
		if (getOutput() == null) return;
		c.setLayout(emptyLayout());
		centralPanel = new CentralPanel(c);
		createSurfaceComposite(centralPanel);
		surfaceComposite.setLayoutData(fullData());
		decorator.createDecorations();
		c.requestLayout();
	}

	/**
	 * Gets the multi listener.
	 *
	 * @return the multi listener
	 */
	public IDisposable getMultiListener() {
		return new SWTLayeredDisplayMultiListener(decorator, getDisplaySurface());
	}

	/**
	 * Empty layout.
	 *
	 * @return the grid layout
	 */
	Layout emptyLayout() {
		// return new FillLayout(SWT.VERTICAL);
		final GridLayout gl = new GridLayout(1, true);
		gl.horizontalSpacing = 0;
		gl.marginHeight = 0;
		gl.marginWidth = 0;
		gl.verticalSpacing = 0;
		return gl;
	}

	/**
	 * Full data.
	 *
	 * @return the grid data
	 */
	GridData fullData() {
		return new GridData(SWT.FILL, SWT.FILL, true, true);
	}

	/**
	 * Creates the surface composite.
	 *
	 * @param parent
	 *            the parent
	 * @return the composite
	 */
	protected abstract Composite createSurfaceComposite(Composite parent);

	@Override
	public LayeredDisplayOutput getOutput() { return (LayeredDisplayOutput) super.getOutput(); }

	@Override
	public IDisplaySurface getDisplaySurface() {
		final LayeredDisplayOutput out = getOutput();
		if (out != null) return out.getSurface();
		return null;
	}

	@Override
	public void widgetDisposed(final DisposeEvent e) {
		if (disposed) return;
		final LayeredDisplayOutput output = getOutput();
		if (output != null) {
			output.getData().getListeners().clear();
			final IDisplaySurface s = output.getSurface();
			if (isOpenGL() && s != null) {
				s.dispose();
				output.setSurface(null);
			}
			output.releaseView();
			output.setSurface(null);
		}

		disposed = true;
		if (surfaceComposite != null) {
			try {
				surfaceComposite.dispose();
			} catch (final RuntimeException ex) {

			}
		}
		if (decorator != null) { decorator.dispose(); }
		super.widgetDisposed(e);
	}

	@Override
	public void pauseChanged() {
		decorator.updateOverlay();
	}

	/**
	 * Force overlay visibility.
	 *
	 * @return true, if successful
	 */
	public boolean forceOverlayVisibility() {
		return false;
	}

	@Override
	public void zoomIn() {
		if (getDisplaySurface() != null) { getDisplaySurface().zoomIn(); }
	}

	@Override
	public void zoomOut() {
		if (getDisplaySurface() != null) { getDisplaySurface().zoomOut(); }
	}

	@Override
	public void zoomFit() {
		if (getDisplaySurface() != null) { getDisplaySurface().zoomFit(); }
	}

	@Override
	public void toggleLock() {
		if (getDisplaySurface() != null) { getDisplaySurface().toggleLock(); }
	}

	@Override
	public Control[] getZoomableControls() { return new Control[] { getParentComposite() }; }

	@Override
	protected Job createUpdateJob() {
		return null;
	}

	// Thread updateThread = Thread.ofPlatform().name("Update thread of " + this.getPartName()).unstarted(() -> {
	// while (getDisplaySurface() != null && !getDisplaySurface().isDisposed()) {
	// try {
	// getDisplaySurface().updateDisplay(false, syncSemaphore);
	// } catch (Exception e) {
	// DEBUG.OUT("Error when updating " + getTitle() + ": " + e.getMessage());
	// }
	// displaySemaphore.acquire();
	// }
	// });

	/**
	 * Update.
	 *
	 * @param output
	 *            the output
	 */
	@Override
	public void update(final IOutput output) {
		final long t0 = System.currentTimeMillis();
		// DEBUG.OUT("[LayeredDisplayView.update] START for " + getTitle() + " thread=" +
		// Thread.currentThread().getName()
		// + " isDisplayThread=" + WorkbenchHelper.isDisplayThread());
		final boolean waitForRendering =
				GAMA.isSynchronized() && !WorkbenchHelper.isDisplayThread() && !EventQueue.isDispatchThread();
		final IDisplaySurface surface = getDisplaySurface();
		if (surface != null && !surface.isDisposed()) {
			try {
				// Input actions refresh every output too. Neither UI thread may wait for a paint, or
				// signal the semaphore on behalf of the simulation thread that is waiting for one.
				surface.updateDisplay(false, waitForRendering ? syncSemaphore : null);
				GAMA.getGui().getStatus().informStatus("Updating " + this.getTitle(), IStatusMessage.VIEW_ICON);
			} catch (Exception e) {
				DEBUG.OUT("Error when updating " + getTitle() + ": " + e.getMessage());
			}
			// displaySemaphore.acquire();
		}
		// if (!updateThread.isAlive()) {
		// updateThread.start();
		// t.start();
		// final Job job = getUpdateJob();
		// job.schedule();
		// }
		if (waitForRendering && surface != null && !surface.isDisposed()) {
			final var graphicsScope = surface.getScope();
			final var graphics = graphicsScope == null ? null : graphicsScope.getGraphics();
			final var diagnostics = graphics == null ? null : graphics.getPreparationDiagnostics();
			final long waitStart = diagnostics == null ? 0 : diagnostics.startTimer();
			// Should we put a time out in case ?
			// syncSemaphore.tryAcquire(5, TimeUnit.SECONDS);
			// If interrupted, return early: the interrupt flag is already restored by acquire().
			// DEBUG.OUT("[LayeredDisplayView.update] waiting on syncSemaphore for " + getTitle());
			// final long t1 = System.currentTimeMillis();
			try {
				if (!syncSemaphore.acquire()) return;
			} finally {
				if (diagnostics != null) { diagnostics.renderWaitFinished(waitStart); }
			}
			// DEBUG.OUT("[LayeredDisplayView.update] acquired syncSemaphore for " + getTitle() + " waited="
			// + (System.currentTimeMillis() - t1) + "ms");
		}
		// displaySemaphore.release();
		updateSnapshot();
		// DEBUG.OUT("[LayeredDisplayView.update] END for " + getTitle() + " total=" + (System.currentTimeMillis() - t0)
		// + "ms");

	}

	/**
	 * Update snapshot.
	 */
	private void updateSnapshot() {
		if (disposed) return;
		final IDisplaySurface surface = getDisplaySurface();
		if (surface == null || surface.isDisposed()) return;
		if (surface.getScope().getClock().getCycle() > 0 && surface.getData().isAutosave()) {
			WorkbenchHelper.run(() -> takeSnapshot(surface.getData().getImageDimension()));
		}
	}

	@Override
	public boolean zoomWhenScrolling() {
		return true;
	}

	/**
	 * Removes the output.
	 *
	 * @param output
	 *            the output
	 */
	@Override
	public void removeOutput(final IOutput output) {
		if (output == null) return;
		if (output == getOutput() && isFullScreen()) { WorkbenchHelper.run(decorator::toggleFullScreen); }
		output.dispose();
		outputs.remove(output);
		if (outputs.isEmpty()) { close(GAMA.getRuntimeScope()); }
	}

	@Override
	public boolean isFullScreen() { return decorator.isFullScreen(); }

	@Override
	public boolean fullScreenEnteredRecently() {
		return decorator.fullScreenEnteredRecently();
	}

	@Override
	public void toggleOverlay() {
		decorator.toggleOverlay();
	}

	@Override
	public void toggleFullScreen() {
		decorator.toggleFullScreen();
	}

	@Override
	public void createToolItems(final GamaToolbar2 tb) {
		super.createToolItems(tb);
		decorator.createToolItems(tb);
	}

	@Override
	public void showOverlay(final boolean show) {
		decorator.overlay.setVisible(show);
	}

	@Override
	public void takeSnapshot(final IPoint customDimensions) {
		GAMA.getSnapshotMaker().takeAndSaveSnapshot(getDisplaySurface(), customDimensions);

	}

	/**
	 * Gets the interaction control.
	 *
	 * @return the interaction control
	 */
	public Control getInteractionControl() { return getZoomableControls()[0]; }

	@Override
	public void close(final IScope scope) {
		if (closing) return;
		closing = true;
		WorkbenchHelper.asyncRun(() -> {
			try {
				IDisplaySurface surface = getDisplaySurface();
				if (surface != null) { surface.dispose(); }
				ViewsHelper.hideView(this);
			} catch (final Exception e) {}
		});

	}

	@Override
	public void dispose() {
		syncSemaphore.release();
		// displaySemaphore.release();
		WorkbenchHelper.run(() -> {
			if (getSite() != null) { getSite().getShell().removeControlListener(shellListener); }
			super.dispose();
		});

	}

	@Override
	public boolean isVisible() {
		IDisplaySurface surface = getDisplaySurface();
		return surface != null && surface.isVisible() || isFullScreen();
	}

	/**
	 * Checks if is esc refefined.
	 *
	 * @return true, if is esc refefined
	 */
	@Override
	public boolean isEscRedefined() {
		IDisplaySurface surface = getDisplaySurface();
		return surface != null && surface.isEscRedefined();
	}

	/**
	 * Compute hi DPI.
	 *
	 * @return true, if successful
	 */
	public void computeHiDPI() {
		Monitor monitor = ViewsHelper.getMonitorOf(this);
		isHiDPI = monitor == null ? false : monitor.getZoom() > 100;
	}

	@Override
	public boolean isHiDPI() { return isHiDPI; }

	@Override
	public boolean largeZoomIcons() {
		return true;
	}

}
