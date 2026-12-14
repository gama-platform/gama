/*******************************************************************************************************
 *
 * SceneHelper.java, in gama.ui.display.opengl, is part of the source code of the GAMA modeling and simulation platform
 * (v.2025-03).
 *
 * (c) 2007-2026 UMI 209 UMMISCO IRD/SU & Partners (IRIT, MIAT, ESPACE-DEV, CTU)
 *
 * Visit https://github.com/gama-platform/gama for license information and contacts.
 *
 ********************************************************************************************************/
package gama.ui.display.opengl.renderer.helpers;

/*******************************************************************************************************
 *
 * SceneHelper.java, in gama.ui.display.opengl, is part of the source code of the GAMA modeling and simulation platform
 * (v.2025-03).
 *
 * (c) 2007-2026 UMI 209 UMMISCO IRD/SU & Partners (IRIT, MIAT, ESPACE-DEV, CTU)
 *
 * Visit https://github.com/gama-platform/gama for license information and contacts.
 *
 ********************************************************************************************************/
import java.util.Queue;
import java.util.concurrent.ConcurrentLinkedQueue;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.locks.ReentrantLock;

import gama.api.GAMA;
import gama.api.runtime.GeneralSynchronizer;
import gama.api.ui.layers.ILayer;
import gama.dev.DEBUG;
import gama.ui.display.opengl.IOpenGL;
import gama.ui.display.opengl.renderer.IOpenGLRenderer;
import gama.ui.display.opengl.scene.ModelScene;
import gama.ui.display.opengl.scene.layers.LayerObject;

/**
 * Class SceneHelper. Manages the interactions between the updating and the rendering tasks by keeping hold of three
 * different scenes: (1) A back scene, which is updated by the simulation - A front scene, which is displayed by the
 * renderer; (2) A static scene, which maintains the static layers shared by these two scenes. Makes the appropriate
 * switches between them when appropriate (beginning and end of udpate, mainly)
 *
 * @author drogoul
 * @since 8 avr. 2015
 *
 */
public class SceneHelper extends AbstractRendererHelper {

	static {
		DEBUG.OFF();
	}

	/** The back scene. */
	volatile ModelScene backScene;

	/** The static scene. */
	volatile ModelScene staticScene;

	/** The front scene. */
	volatile ModelScene frontScene;

	/** The garbage. */
	private final Queue<ModelScene> garbage = new ConcurrentLinkedQueue<>();
	private final Queue<ModelScene> recycledScenes = new ConcurrentLinkedQueue<>();

	private final Queue<LayerObject> retiredLayers = new ConcurrentLinkedQueue<>();

	/** Serializes scene updates with invalidation and forced redraws. */
	private final ReentrantLock sceneUpdateLock = new ReentrantLock();

	/** Updates skipped while a scene is being built or awaiting its first render. */
	private final AtomicBoolean pendingUpdate = new AtomicBoolean();
	private final AtomicBoolean pendingLayerRedraw = new AtomicBoolean();

	/**
	 * Instantiates a new scene helper.
	 *
	 * @param renderer
	 *            the renderer
	 */
	public SceneHelper(final IOpenGLRenderer renderer) {
		super(renderer);
		// DEBUG.OUT("Creating the SceneHelper");
	}

	@Override
	public void initialize() {}

	/**
	 * Begin drawing layer.
	 *
	 * @param layer
	 *            the layer
	 * @param currentLayerAlpha
	 *            the current layer alpha
	 */
	public void beginDrawingLayer(final ILayer layer, final Double currentLayerAlpha) {
		final ModelScene scene = getSceneToUpdate();
		if (scene != null) {
			final LayerObject replaced = scene.beginDrawingLayer(layer, currentLayerAlpha);
			if (replaced != null) { retiredLayers.add(replaced); }
		}
	}

	/**
	 * Begin updating scene.
	 *
	 * @return true, if successful
	 */
	public boolean beginUpdatingScene() {
		if (!sceneUpdateLock.tryLock()) {
			requestUpdate();
			return false;
		}
		boolean keepLock = false;
		try {
			// If we are syncrhonized with the simulation and a backScene exists, we
			// wait until it has been updated (put to null at the end of
			// endUpdatingScene)
			// TODO AD Is it still necessary ?
			// while (GAMA.isSynchronized() && backScene != null) {
			// if (!THREADS.WAIT(20, "Internal synchronisation of ModelScene")) return false;
			// }
			// If we are not synchronized (or if the wait is over), we verify that
			// backScene is null and create a new one
			if (backScene != null) {
				requestUpdate();
				return false;
			}
			pendingUpdate.set(false);
			if (pendingLayerRedraw.getAndSet(false)) { getSurface().getManager().forceRedrawingLayers(); }
			backScene = recycledScenes.poll();
			if (backScene == null) {
				backScene = createSceneFrom(staticScene);
			} else {
				backScene.reuseFrom(staticScene);
			}
			// We prepare it for drawing
			backScene.beginDrawingLayers();
			keepLock = true;
			return true;
		} finally {
			if (!keepLock) { sceneUpdateLock.unlock(); }
		}
	}

	/**
	 * Checks if is not ready to update.
	 *
	 * @return true, if is not ready to update
	 */
	public boolean isNotReadyToUpdate() {
		if (frontScene != null && !frontScene.rendered()) return true;
		return false;
	}

	/**
	 * Retains a refresh request until rendering has caught up, even if the simulation has since paused.
	 */
	public void requestUpdate() {
		pendingUpdate.set(true);
	}

	/**
	 * Retains a refresh request and unblocks any caller waiting on {@code synchronizer}, since this update was skipped.
	 */
	public void requestUpdate(final GeneralSynchronizer synchronizer) {
		requestUpdate();
		if (synchronizer != null) { synchronizer.release(); }
	}

	public boolean hasPendingUpdate() { return pendingUpdate.get(); }

	/**
	 * Coalesces missed updates into a refresh of the latest model state without waiting on the rendering thread.
	 */
	public void retryPendingUpdate(final Runnable update) {
		if (!isNotReadyToUpdate() && pendingUpdate.compareAndSet(true, false)) { update.run(); }
	}

	/**
	 * End updating scene.
	 */
	public void endUpdatingScene() {
		endUpdatingScene(null);
	}

	/**
	 * End updating scene and attach {@code synchronizer} to the resulting scene so it is released once rendered.
	 */
	public void endUpdatingScene(final GeneralSynchronizer synchronizer) {
		try {
			// If there is no scene to update, it means it has been cancelled by
			// another thread (hiding/showing layers, most probably) so we just skip
			// this step
			if (backScene == null) {
				if (synchronizer != null) { synchronizer.release(); }
				return;
			}
			// We ask the backScene to stop updating
			backScene.endDrawingLayers();
			// Newly visible static layers can be added after the first scene was created.
			if (hasStructurallyChanged()) { discardStaticScene(); }
			backScene.orderLayers();
			// Only rebuild staticScene when absent or invalidated; otherwise backScene reused staticScene unchanged.
			if (staticScene == null) { staticScene = createSceneFrom(backScene); }
			// If there is another frontScene, we discard it (will be disposed of
			// later)
			if (frontScene != null) {
				if (!frontScene.rendered() && !GAMA.isSynchronized() && synchronizer == null) {
					requestUpdate();
					garbage.add(backScene);
					backScene = null;
					return;
				}
				frontScene.releaseSynchronizer();
				garbage.add(frontScene);

			}
			backScene.setSynchronizer(synchronizer);
			// We switch the scenes
			frontScene = backScene;
			// ... and clear the backScene
			backScene = null;
		} finally {
			sceneUpdateLock.unlock();
		}
	}

	/** Apply forced invalidation only when a new scene can be built, never midway through an update. */
	public void forceRedrawingLayers() {
		pendingLayerRedraw.set(true);
		requestUpdate();
	}

	/**
	 * Checks for structurally changed.
	 *
	 * @return true, if successful
	 */
	protected boolean hasStructurallyChanged() {
		return getSurface().getManager().hasStructurallyChanged();
	}

	/**
	 * This method creates a new scene and copies to it the static layers from a given existing scene. If no existing
	 * scene is passed, a completely new scene is created
	 *
	 * @return a new scene
	 */
	protected ModelScene createSceneFrom(final ModelScene existing) {
		ModelScene newScene;
		if (existing == null) {
			newScene = new ModelScene(getRenderer(), true);
		} else {
			newScene = existing.copyStatic();
		}
		return newScene;
	}

	/**
	 * Returns the scene to be rendered by the renderer. Can be null.
	 *
	 * @return
	 */

	public ModelScene getSceneToRender() { return frontScene; }

	/**
	 * Returns the scene to update. Can be null
	 *
	 * @return
	 */

	public ModelScene getSceneToUpdate() { return backScene; }

	/**
	 * Performs the management and disposal of discarded scenes
	 *
	 * @param gl
	 */
	public void garbageCollect(final IOpenGL gl) {
		int size = garbage.size();
		for (int i = 0; i < size; i++) {
			final ModelScene scene = garbage.poll();
			if (scene == null) break;
			scene.wipe(gl);
			if (recycledScenes.size() < 2) {
				scene.recycle();
				recycledScenes.offer(scene);
			} else {
				scene.dispose();
			}
		}
		// A replaced layer can still be in the front scene until it has been rendered.
		if (!sceneUpdateLock.tryLock()) return;
		try {
			size = retiredLayers.size();
			for (int i = 0; i < size; i++) {
				final LayerObject layer = retiredLayers.poll();
				if (layer == null) break;
				if (containsLayer(frontScene, layer) || containsLayer(backScene, layer)
						|| containsLayer(staticScene, layer)) {
					retiredLayers.add(layer);
				} else {
					layer.clear(gl);
				}
			}
		} finally {
			sceneUpdateLock.unlock();
		}
	}

	private boolean containsLayer(final ModelScene scene, final LayerObject layer) {
		return scene != null && scene.containsLayerObject(layer);
	}

	/**
	 * Disposes the scene buffer by disposing the existing scenes (back, rendered and static).
	 */

	public void dispose() {
		for (final ModelScene scene : recycledScenes) { scene.dispose(); }
		recycledScenes.clear();
		if (frontScene != null) { frontScene.dispose(); }
		frontScene = null;
		if (backScene != null) { backScene.dispose(); }
		backScene = null;
		if (staticScene != null) { staticScene.dispose(); }
		staticScene = null;
	}

	/**
	 * Indication that the layers of the display have been changed in some way, by hiding/showing layers. The static
	 * scene (which may contain some of these layers) and the current back scene are discarded and their layers
	 * invalidated.
	 */
	public void layersChanged() {
		sceneUpdateLock.lock();
		try {
			discardStaticScene();
			if (backScene != null) {
				backScene.releaseSynchronizer();
				garbage.add(backScene);
				backScene = null;
			}
		} finally {
			sceneUpdateLock.unlock();
		}
	}

	/**
	 * Invalidates cached scenes after a size change so overlay and static layers are rebuilt with the new dimensions.
	 */
	public void reshape() {
		layersChanged();
	}

	/**
	 * Discard static scene.
	 */
	protected void discardStaticScene() {
		if (staticScene != null) {
			garbage.add(staticScene);
			// staticScene.invalidateLayers();
			staticScene = null;
		}
	}

	/**
	 * Draw.
	 */
	public void draw() {
		final IOpenGL gl = getOpenGL();

		// AD Fix: Check if scene is ready before attempting to draw to avoid NullPointerException
		if (!isReady()) return;

		// Do some garbage collecting in model scenes
		garbageCollect(gl);
		// if picking, we draw a first pass to pick the color
		final IPickingHelper picking = getRenderer().getPickingHelper();
		if (picking.isBeginningPicking()) {
			final long pickingStart = getRenderer().getDiagnostics().startTimer();
			// DEBUG.OUT("In SceneHelper.draw, beginning picking");
			try {
				picking.beginPicking();
				try {
					if (picking.shouldRenderPicking()) { getSceneToRender().draw(gl); }
				} finally {
					picking.endPicking();
				}
			} finally {
				getRenderer().getDiagnostics().pickingFinished(pickingStart);
			}
		}
		// we draw the scene on screen
		final long sceneStart = getRenderer().getDiagnostics().startTimer();
		try {
			getSceneToRender().draw(gl);
		} finally {
			getRenderer().getDiagnostics().sceneFinished(sceneStart);
		}
	}

	/**
	 * Checks if is ready.
	 *
	 * @return true, if is ready
	 */
	public boolean isReady() { return getSceneToRender() != null; }

}
